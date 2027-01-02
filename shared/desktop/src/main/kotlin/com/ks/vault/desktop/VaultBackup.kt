package com.ks.vault.desktop

import com.ks.utility.applock.Kdf
import com.ks.utility.applock.wipe
import com.ks.vault.core.BackupExtras
import com.ks.vault.core.ImportException
import com.ks.vault.core.VaultRecord
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class VaultBackupData(
    val records: List<VaultRecord>,
    val historyBySyncId: Map<String, List<EarlierPassword>> = emptyMap(),
    val skippedAttachments: Int = 0,
)

class WrongBackupPasswordException : Exception("Wrong backup password")
class DamagedBackupException(message: String) : IOException(message)

/**
 * Desktop reader/writer for the encrypted `.ksvault` format 1 backup (specs/backup.md).
 * Byte-compatible with released Kavach Vault 1.6.0: logins travel in the `extras` attachment and are
 * written as placeholder notes for older readers.
 */
object VaultBackup {
    private val MAGIC = "KSVB".toByteArray(Charsets.US_ASCII)
    private const val FORMAT = 1
    private const val ITEM = 1
    private const val ATTACHMENT = 2
    private const val END = 0
    private const val EXTRAS_ITEM = -1L
    private const val EXTRAS_MIME = "application/vnd.ks-vault.extras+json"
    private const val CHUNK = 64 * 1024
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val SALT_BYTES = 16
    const val MIN_PASSWORD = 8
    const val LOGIN_PLACEHOLDER =
        "This login needs a newer version of Kavach Vault. Update the app and restore this backup again.\n" +
            "इस लॉगिन के लिए कवच वॉल्ट का नया वर्ज़न चाहिए। ऐप अपडेट करके यह बैकअप फिर से रिस्टोर करें।"

    suspend fun write(out: OutputStream, data: VaultBackupData, password: CharArray, iterations: Int = Kdf.ITERATIONS) {
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val header = headerBytes(iterations, salt)
        out.write(header)
        val key = Kdf.derive(password, salt, iterations)
        try {
            val itemIds = LinkedHashMap<Long, String>()
            val logins = LinkedHashMap<Long, BackupExtras.Login>()
            val history = mutableListOf<BackupExtras.Earlier>()
            data.records.forEachIndexed { idx, r ->
                val id = (idx + 1).toLong()
                itemIds[id] = r.syncId
                if (r.kind == VaultRecord.LOGIN) {
                    logins[id] = BackupExtras.Login(r.site, r.username, r.password, r.notes)
                }
                data.historyBySyncId[r.syncId].orEmpty().forEach { h ->
                    history += BackupExtras.Earlier(id, h.syncId, h.password, h.changedAt)
                }
            }
            val extrasBytes = BackupExtras(itemIds = itemIds, logins = logins, history = history).encode().toByteArray(Charsets.UTF_8)
            ChunkWriter(out, key, header).use { stream ->
                val d = DataOutputStream(stream)
                // Extras attachment first (skipped by 1.6.0 because itemId == -1).
                d.writeByte(ATTACHMENT)
                d.writeLong(0L)
                d.writeLong(EXTRAS_ITEM)
                d.optLong(null)
                d.writeInt(0)
                d.str("extras")
                d.str(EXTRAS_MIME)
                d.writeLong(0L)
                d.writeInt(extrasBytes.size)
                d.write(extrasBytes)
                extrasBytes.fill(0)

                data.records.forEachIndexed { idx, r ->
                    val id = (idx + 1).toLong()
                    val isLogin = r.kind == VaultRecord.LOGIN
                    d.writeByte(ITEM)
                    d.writeLong(id)
                    d.str(if (isLogin) "NOTE" else r.kind)
                    d.str(r.title)
                    d.str(if (isLogin) LOGIN_PLACEHOLDER else r.notes)
                    d.writeBoolean(r.pinned)
                    d.writeLong(r.createdAt)
                    d.writeLong(r.updatedAt)
                    d.optStr(r.idType)
                    d.optStr(r.idNumber)
                    d.optStr(r.idName)
                    d.optLong(r.idIssued)
                    d.optLong(r.idExpires)
                    d.optStr(r.ticketType)
                    d.optStr(r.fromPlace)
                    d.optStr(r.toPlace)
                    d.optLong(r.travelDate)
                    d.optStr(r.travelTime)
                    d.optStr(r.bookingRef)
                    d.optStr(r.seat)
                }
                d.writeByte(END)
            }
        } finally {
            key.wipe()
        }
    }

    suspend fun read(input: InputStream, password: CharArray): VaultBackupData {
        val head = DataInputStream(input)
        val magic = ByteArray(4)
        try {
            head.readFully(magic)
            if (!magic.contentEquals(MAGIC)) throw DamagedBackupException("Not a Kavach Vault backup")
            if (head.readByte().toInt() != FORMAT) throw DamagedBackupException("Unsupported backup format")
        } catch (_: EOFException) {
            throw DamagedBackupException("Not a Kavach Vault backup")
        }
        val iterations = head.readInt()
        if (iterations !in 1..10_000_000) throw DamagedBackupException("Invalid KDF rounds")
        val salt = ByteArray(SALT_BYTES).also(head::readFully)
        val header = headerBytes(iterations, salt)
        val key = Kdf.derive(password, salt, iterations)
        var firstRecord = true
        val result: VaultBackupData = try {
            DataInputStream(ChunkReader(head, key, header).buffered()).use { d ->
                var extras = BackupExtras()
                var skippedAttachments = 0
                val rawItems = mutableListOf<Pair<Long, VaultRecord>>()
                while (true) {
                    when (d.readByte().toInt()) {
                        END -> {
                            if (d.read() != -1) throw DamagedBackupException("Data after end of backup")
                            val historyBySyncId = mutableMapOf<String, MutableList<EarlierPassword>>()
                            extras.history.forEach { h ->
                                val syncId = extras.itemIds[h.itemId].orEmpty()
                                if (syncId.isNotEmpty()) {
                                    historyBySyncId.getOrPut(syncId) { mutableListOf() } +=
                                        EarlierPassword(h.syncId, h.password, h.changedAt)
                                }
                            }
                            return@use VaultBackupData(
                                records = rawItems.map { it.second },
                                historyBySyncId = historyBySyncId,
                                skippedAttachments = skippedAttachments,
                            )
                        }
                        ITEM -> {
                            firstRecord = false
                            val id = d.readLong()
                            val kind = d.str()
                            val title = d.str()
                            val notes = d.str()
                            val pinned = d.readBoolean()
                            val createdAt = d.readLong()
                            val updatedAt = d.readLong()
                            val idType = d.optStr()
                            val idNumber = d.optStr()
                            val idName = d.optStr()
                            val idIssued = d.optLong()
                            val idExpires = d.optLong()
                            val ticketType = d.optStr()
                            val fromPlace = d.optStr()
                            val toPlace = d.optStr()
                            val travelDate = d.optLong()
                            val travelTime = d.optStr()
                            val bookingRef = d.optStr()
                            val seat = d.optStr()
                            val login = extras.logins[id]
                            rawItems += id to VaultRecord(
                                kind = if (login != null) VaultRecord.LOGIN else kind,
                                title = title,
                                notes = login?.notes ?: notes,
                                site = login?.site,
                                username = login?.username,
                                password = login?.password,
                                idType = idType,
                                idNumber = idNumber,
                                idName = idName,
                                idIssued = idIssued,
                                idExpires = idExpires,
                                ticketType = ticketType,
                                fromPlace = fromPlace,
                                toPlace = toPlace,
                                travelDate = travelDate,
                                travelTime = travelTime,
                                bookingRef = bookingRef,
                                seat = seat,
                                pinned = pinned,
                                syncId = extras.itemIds[id].orEmpty(),
                                createdAt = createdAt,
                                updatedAt = updatedAt,
                            )
                        }
                        ATTACHMENT -> {
                            d.readLong() // id
                            val itemId = d.readLong()
                            d.optLong() // parentId
                            d.readInt() // page
                            d.str() // name
                            val mime = d.str()
                            d.readLong() // createdAt
                            val size = d.readInt()
                            if (size < 0 || size > 64 * 1024 * 1024) throw DamagedBackupException("Bad attachment size")
                            val bytes = ByteArray(size).also(d::readFully)
                            if (itemId == EXTRAS_ITEM && mime == EXTRAS_MIME) {
                                extras = try {
                                    BackupExtras.decode(bytes.decodeToString())
                                } catch (_: ImportException) {
                                    throw DamagedBackupException("Corrupted backup extras")
                                }
                            } else {
                                skippedAttachments++
                            }
                            bytes.fill(0)
                        }
                        else -> throw DamagedBackupException("Unknown backup record")
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                error("Unreachable")
            }
        } catch (_: AEADBadTagException) {
            throw if (firstRecord) WrongBackupPasswordException() else DamagedBackupException("Backup was tampered with")
        } catch (_: EOFException) {
            throw DamagedBackupException("Backup is truncated")
        } finally {
            key.wipe()
        }
        return result
    }

    private fun headerBytes(iterations: Int, salt: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        DataOutputStream(out).use { d ->
            d.write(MAGIC)
            d.writeByte(FORMAT)
            d.writeInt(iterations)
            d.write(salt)
        }
    }.toByteArray()

    private fun chunkAad(header: ByteArray, index: Long, last: Boolean): ByteArray =
        ByteBuffer.allocate(header.size + 9).put(header).putLong(index).put(if (last) 1 else 0).array()

    private fun DataOutputStream.str(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        writeInt(b.size)
        write(b)
    }

    private fun DataOutputStream.optStr(s: String?) {
        writeBoolean(s != null)
        if (s != null) str(s)
    }

    private fun DataOutputStream.optLong(v: Long?) {
        writeBoolean(v != null)
        if (v != null) writeLong(v)
    }

    private fun DataInputStream.str(): String {
        val n = readInt()
        if (n < 0 || n > 16 * 1024 * 1024) throw DamagedBackupException("Bad text length")
        return ByteArray(n).also(::readFully).toString(Charsets.UTF_8)
    }

    private fun DataInputStream.optStr(): String? = if (readBoolean()) str() else null
    private fun DataInputStream.optLong(): Long? = if (readBoolean()) readLong() else null

    private class ChunkWriter(out: OutputStream, private val key: ByteArray, private val header: ByteArray) : OutputStream() {
        private val out = DataOutputStream(out)
        private val buf = ByteArray(CHUNK)
        private var n = 0
        private var index = 0L
        private var closed = false
        private val random = SecureRandom()

        override fun write(b: Int) {
            if (n == CHUNK) flushChunk(false)
            buf[n++] = b.toByte()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off
            var left = len
            while (left > 0) {
                if (n == CHUNK) flushChunk(false)
                val take = minOf(left, CHUNK - n)
                System.arraycopy(b, o, buf, n, take)
                n += take
                o += take
                left -= take
            }
        }

        private fun flushChunk(last: Boolean) {
            val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
                updateAAD(chunkAad(header, index, last))
            }
            val sealed = nonce + cipher.doFinal(buf, 0, n)
            out.writeByte(if (last) 1 else 0)
            out.writeInt(sealed.size)
            out.write(sealed)
            buf.fill(0, 0, n)
            n = 0
            index++
        }

        override fun close() {
            if (closed) return
            closed = true
            flushChunk(true)
            out.close()
        }
    }

    private class ChunkReader(input: InputStream, private val key: ByteArray, private val header: ByteArray) : InputStream() {
        private val input = DataInputStream(input)
        private var chunk = ByteArray(0)
        private var pos = 0
        private var index = 0L
        private var sawLast = false

        private fun next(): Boolean {
            if (sawLast) {
                if (input.read() != -1) throw DamagedBackupException("Data after end")
                return false
            }
            val flag = try {
                input.readByte().toInt()
            } catch (_: EOFException) {
                throw DamagedBackupException("Backup is truncated")
            }
            if (flag != 0 && flag != 1) throw DamagedBackupException("Invalid chunk flag")
            val len = input.readInt()
            if (len < 28 || len > CHUNK + 28) throw DamagedBackupException("Invalid chunk length")
            val sealed = ByteArray(len).also(input::readFully)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES))
                updateAAD(chunkAad(header, index, flag == 1))
            }
            chunk.fill(0)
            chunk = cipher.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
            pos = 0
            index++
            sawLast = flag == 1
            return true
        }

        override fun read(): Int {
            while (pos >= chunk.size) if (!next()) return -1
            return chunk[pos++].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (pos >= chunk.size) if (!next()) return -1
            val take = minOf(len, chunk.size - pos)
            System.arraycopy(chunk, pos, b, off, take)
            pos += take
            return take
        }

        override fun close() {
            chunk.fill(0)
            input.close()
        }
    }
}
