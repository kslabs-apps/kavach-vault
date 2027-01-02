package com.ks.vault.desktop

import com.ks.utility.applock.Kdf
import com.ks.vault.core.Exchange
import com.ks.vault.core.ImportCounts
import com.ks.vault.core.VaultRecord
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultStoreTest {
    private val dir = Files.createTempDirectory("vault-store")
    private val file = dir.resolve("data.db")
    private val key = ByteArray(32) { 11 }
    private var clock = 1_000L
    private fun open() = VaultStore(RecordDatabase(file, AesGcmRecordCipher(key))) { clock++ }

    @Test
    fun loginCrudHistorySearchExcludesPasswordAndZeroPlaintextOnDisk() {
        open().use { store ->
            val created = store.save(
                VaultRecord(
                    kind = VaultRecord.LOGIN,
                    title = "Mail",
                    site = "https://www.mail.example/login",
                    username = "asha",
                    password = "SUPER-SECRET-OLD-PASS",
                    notes = "personal inbox",
                ),
            )
            assertTrue(created.syncId.isNotEmpty())
            assertEquals(listOf(created.syncId), store.search("mail.example").map { it.syncId })
            assertEquals(listOf(created.syncId), store.search("asha").map { it.syncId })
            // Search must NEVER match passwords.
            assertTrue(store.search("SUPER-SECRET").isEmpty())

            // Updating the password archives the previous one in earlier passwords.
            val updated = store.save(created.copy(password = "SUPER-SECRET-NEW-PASS"))
            assertEquals(listOf("SUPER-SECRET-OLD-PASS"), store.historyOf(updated.syncId).map { it.password })
            assertTrue(store.search("NEW-PASS").isEmpty())

            // Layer 3 manual-entry duplicate login detection normalizes site/www/path.
            val dup = store.findDuplicateLogin(
                VaultRecord(kind = VaultRecord.LOGIN, title = "Mail 2", site = "mail.example", username = "ASHA"),
            )
            assertNotNull(dup)
            assertEquals(updated.syncId, dup?.syncId)

            // Verify raw SQLite bytes contain zero plaintext sensitive strings.
            val markers = listOf("mail.example", "asha", "SUPER-SECRET-OLD-PASS", "SUPER-SECRET-NEW-PASS", "personal inbox")
            for (each in Files.list(dir).use { it.toList() }.filter { Files.isRegularFile(it) }) {
                val raw = Files.readAllBytes(each)
                for (marker in markers) {
                    assertFalse("Leaked $marker in ${each.fileName}", raw.containsBytes(marker.toByteArray(Charsets.UTF_8)))
                }
            }
        }
    }

    @Test
    fun dedupImportAndCsvJsonRoundTrip() {
        open().use { store ->
            store.save(VaultRecord(kind = "NOTE", title = "Passport note", notes = "kept"))
            store.save(
                VaultRecord(
                    kind = VaultRecord.LOGIN,
                    title = "Bank",
                    site = "bank.example",
                    username = "sumit",
                    password = "old-bank-password",
                ),
            )
            val incoming = listOf(
                VaultRecord(kind = "NOTE", title = "Passport note", notes = "kept"),
                VaultRecord(kind = VaultRecord.LOGIN, title = "Bank", site = "https://www.bank.example/in", username = "sumit", password = "new-bank-password"),
                VaultRecord(kind = "ID_CARD", title = "PAN", idType = "PAN", idNumber = "ABCDE1234F"),
            )
            assertEquals(ImportCounts(new = 1, duplicates = 1, conflicts = 1), store.previewImport(incoming))
            assertEquals(ImportCounts(new = 1, duplicates = 1, conflicts = 1), store.importRecords(incoming, updateExisting = true))
            val bank = store.search("bank.example").single()
            assertEquals("new-bank-password", bank.password)
            assertEquals(listOf("old-bank-password"), store.historyOf(bank.syncId).map { it.password })

            // Re-importing exported CSV and JSON adds zero entries.
            val csv = store.exportCsv()
            val json = store.exportJson()
            assertEquals(0, store.previewImport(Exchange.read(csv)).new)
            assertEquals(0, store.previewImport(Exchange.read(json)).new)
        }
    }

    @Test
    fun ksvaultBackupRoundTripAndWrongPassword() = runBlocking {
        val backupBytes = open().use { store ->
            val login = store.save(
                VaultRecord(kind = VaultRecord.LOGIN, title = "Git", site = "git.example", username = "dev", password = "pw1"),
            )
            store.save(login.copy(password = "pw2"))
            store.save(VaultRecord(kind = "NOTE", title = "हिंदी नोट", notes = "सुरक्षित"))
            ByteArrayOutputStream().also {
                VaultBackup.write(it, store.exportBackupData(), "strong-pass".toCharArray(), iterations = 210_000)
            }.toByteArray()
        }
        assertFalse(backupBytes.containsBytes("pw2".toByteArray(Charsets.UTF_8)))
        assertFalse(backupBytes.containsBytes("git.example".toByteArray(Charsets.UTF_8)))
        val wrongFailed = try {
            VaultBackup.read(ByteArrayInputStream(backupBytes), "wrong-pass".toCharArray())
            false
        } catch (_: WrongBackupPasswordException) {
            true
        }
        assertTrue(wrongFailed)
        val restored = VaultBackup.read(ByteArrayInputStream(backupBytes), "strong-pass".toCharArray())
        assertEquals(2, restored.records.size)
        val login = restored.records.first { it.kind == VaultRecord.LOGIN }
        assertEquals("pw2", login.password)
        assertEquals(listOf("pw1"), restored.historyBySyncId[login.syncId]?.map { it.password })
        assertEquals(0, restored.skippedAttachments)
    }

    // issue: VT-003
    @Test
    fun replaceAllBackupRollsBackOnMidwayFailure() {
        var failOnSeal = Int.MAX_VALUE
        var sealCalls = 0
        val delegate = AesGcmRecordCipher(key)
        val flakyCipher = object : RecordCipher {
            override fun seal(id: String, plain: ByteArray): ByteArray {
                sealCalls++
                if (sealCalls >= failOnSeal) throw IllegalStateException("simulated midway failure")
                return delegate.seal(id, plain)
            }

            override fun open(id: String, sealed: ByteArray): ByteArray = delegate.open(id, sealed)
        }
        VaultStore(RecordDatabase(file, flakyCipher)) { clock++ }.use { store ->
            val original = store.save(
                VaultRecord(kind = VaultRecord.LOGIN, title = "Keep Me", site = "keep.example", username = "u", password = "p1"),
            )
            store.save(original.copy(password = "p2"))
            val originalNote = store.save(VaultRecord(kind = "NOTE", title = "Original Note", notes = "untouched"))
            assertEquals(2, store.list().size)

            val incoming = VaultBackupData(
                records = listOf(
                    VaultRecord(kind = "NOTE", title = "Incoming 1", notes = "one", syncId = "inc-1"),
                    VaultRecord(kind = "NOTE", title = "Incoming 2", notes = "two", syncId = "inc-2"),
                ),
            )
            // Allow the first incoming entry to seal, then fail on the second incoming entry.
            failOnSeal = sealCalls + 2
            assertThrows(IllegalStateException::class.java) {
                store.restoreBackup(incoming, replace = true)
            }

            // Entire replace must have rolled back: both originals and password history remain intact.
            val remaining = store.list()
            assertEquals(2, remaining.size)
            assertEquals(setOf(original.syncId, originalNote.syncId), remaining.map { it.syncId }.toSet())
            assertEquals("p2", store.get(original.syncId)?.password)
            assertEquals(listOf("p1"), store.historyOf(original.syncId).map { it.password })
        }
    }

    // issue: VT-003
    @Test
    fun replaceAllBackupReplacesEntriesAndHistoriesAtomically() {
        open().use { store ->
            store.save(VaultRecord(kind = "NOTE", title = "Old Note", notes = "gone"))
            val incoming = VaultBackupData(
                records = listOf(
                    VaultRecord(kind = VaultRecord.LOGIN, title = "New Login", site = "new.example", username = "a", password = "new-pw", syncId = "new-login"),
                    VaultRecord(kind = "NOTE", title = "New Note", notes = "fresh", syncId = "new-note"),
                ),
                historyBySyncId = mapOf("new-login" to listOf(EarlierPassword("h1", "old-pw", 500L))),
            )
            val counts = store.restoreBackup(incoming, replace = true)
            assertEquals(ImportCounts(new = 2, duplicates = 0, conflicts = 0), counts)
            assertEquals(setOf("new-login", "new-note"), store.list().map { it.syncId }.toSet())
            assertEquals(listOf("old-pw"), store.historyOf("new-login").map { it.password })
        }
    }

    // issue: VT-003
    @Test
    fun backupReadCountsSkippedAttachments() = runBlocking {
        val password = "strong-pass".toCharArray()
        val salt = ByteArray(16) { it.toByte() }
        val iterations = 210_000
        val header = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use { d ->
                d.write("KSVB".toByteArray(Charsets.US_ASCII))
                d.writeByte(1)
                d.writeInt(iterations)
                d.write(salt)
            }
        }.toByteArray()
        val keyBytes = Kdf.derive(password, salt, iterations)
        val plain = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use { d ->
                // 1 item
                d.writeByte(1)
                d.writeLong(1L)
                writeStr(d, "NOTE")
                writeStr(d, "With Files")
                writeStr(d, "Has two attachments")
                d.writeBoolean(false)
                d.writeLong(100L)
                d.writeLong(200L)
                repeat(12) { d.writeBoolean(false) } // optional fields
                // 2 non-extras attachments that desktop skips
                for (attId in 1L..2L) {
                    d.writeByte(2)
                    d.writeLong(attId)
                    d.writeLong(1L) // itemId == 1 (real attachment, not extras)
                    d.writeBoolean(false) // parentId
                    d.writeInt(0) // page
                    writeStr(d, "doc-$attId.pdf")
                    writeStr(d, "application/pdf")
                    d.writeLong(300L)
                    val bytes = byteArrayOf(1, 2, 3, 4)
                    d.writeInt(bytes.size)
                    d.write(bytes)
                }
                d.writeByte(0) // END
            }
        }.toByteArray()
        val backupBytes = ByteArrayOutputStream().also { out ->
            out.write(header)
            val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonce))
                updateAAD(ByteBuffer.allocate(header.size + 9).put(header).putLong(0L).put(1).array())
            }
            val sealed = nonce + cipher.doFinal(plain)
            val d = DataOutputStream(out)
            d.writeByte(1) // last chunk
            d.writeInt(sealed.size)
            d.write(sealed)
        }.toByteArray()
        val restored = VaultBackup.read(ByteArrayInputStream(backupBytes), password)
        assertEquals(1, restored.records.size)
        assertEquals(2, restored.skippedAttachments)
    }

    private fun writeStr(d: DataOutputStream, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        d.writeInt(b.size)
        d.write(b)
    }

    private fun ByteArray.containsBytes(needle: ByteArray): Boolean {
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }
}
