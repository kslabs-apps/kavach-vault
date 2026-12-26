package com.ks.vault.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import javax.crypto.AEADBadTagException

/**
 * How the vault is locked. The secret's characters are the password, the PIN, or the pattern's dots as digits
 * 1 to 9. The key file holds the place in this list: only ever add at the end.
 */
enum class SecretKind(val pinLength: Int? = null) { PASSWORD, PATTERN, PIN_4(4), PIN_6(6) }

/** The key file cannot be used now: the Keystore did not answer or its key is gone, or the file is damaged. */
class VaultUnreadableException(cause: Throwable) : Exception(cause)

/**
 * The vault key and its two layers (specs/plan.md, "Security design"):
 *
 * ```
 * file = header || wrapper.wrap( AES-GCM(PBKDF2(secret, salt), vault key, aad = header) )
 * ```
 *
 * No secret and no hash of it is stored. A wrong secret fails the inner GCM tag check. The header
 * (kind, rounds, salt) is the inner layer's associated data, so it cannot be changed unnoticed.
 */
class VaultKeys(
    private val file: File,
    private val wrapper: KeyWrapper,
    private val iterations: Int = Kdf.ITERATIONS,
) {
    private class Header(val kind: SecretKind, val iterations: Int, val salt: ByteArray) {
        fun bytes(): ByteArray = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use {
                it.write(MAGIC)
                it.writeByte(FORMAT)
                it.writeByte(kind.ordinal)
                it.writeInt(iterations)
                it.writeByte(salt.size)
                it.write(salt)
            }
        }.toByteArray()
    }

    fun exists(): Boolean = file.isFile

    /** The kind of secret the vault was set up with, or null before setup and while the file cannot be read ([exists] tells which). */
    fun kind(): SecretKind? = if (exists()) runCatching { read().first.kind }.getOrNull() else null

    /** Sets up a new vault, never over another one: a new random vault key, sealed with [secret]. Returns the vault key; the caller wipes it. */
    fun create(secret: CharArray, kind: SecretKind): ByteArray {
        if (exists()) throw IOException("There is a vault already")
        try {
            wrapper.prepare()
        } catch (e: Exception) {
            throw IOException(e)
        }
        val vaultKey = Aead.randomKey()
        write(secret, kind, vaultKey)
        return vaultKey
    }

    /** The vault key, or null when [secret] is wrong. The caller wipes it. */
    fun unlock(secret: CharArray): ByteArray? {
        val (header, wrapped) = read()
        val inner = try {
            wrapper.unwrap(wrapped)
        } catch (e: Exception) {
            throw VaultUnreadableException(e)
        }
        val secretKey = Kdf.derive(secret, header.salt, header.iterations)
        return try {
            Aead.open(secretKey, inner, header.bytes())
        } catch (_: AEADBadTagException) {
            null
        } finally {
            secretKey.wipe()
            inner.wipe()
        }
    }

    /** Replaces the secret (and maybe its kind). The vault key stays the same, so no data is re-encrypted. */
    fun change(current: CharArray, newSecret: CharArray, newKind: SecretKind): Boolean {
        val vaultKey = unlock(current) ?: return false
        try {
            write(newSecret, newKind, vaultKey)
        } finally {
            vaultKey.wipe()
        }
        return true
    }

    /**
     * A new secret for the vault key that the phone's own lock gave back. The file on disk is the old one or the
     * new one, never neither. Returns only after the file in its place gave [vaultKey] for [newSecret].
     */
    fun reseal(vaultKey: ByteArray, newSecret: CharArray, newKind: SecretKind) {
        if (!exists()) throw IOException("There is no vault")
        write(newSecret, newKind, vaultKey)
        val opened = try { unlock(newSecret) } catch (e: VaultUnreadableException) { throw IOException(e) }
        val same = opened.contentEquals(vaultKey)
        opened?.wipe()
        if (!same) throw IOException("The saved key file does not open")
    }

    /** Deletes the key file and the Keystore key: the vault can never be opened again. */
    fun erase() {
        file.delete()
        wrapper.destroy()
    }

    /**
     * The new file is written beside the old one, read back and opened, and only then renamed over it. So a
     * crash or a failure at any point leaves the old file, whole. Fails only with [IOException].
     */
    private fun write(secret: CharArray, kind: SecretKind, vaultKey: ByteArray) {
        val header = Header(kind, iterations, Aead.randomBytes(Kdf.SALT_BYTES))
        val headerBytes = header.bytes()
        val secretKey = Kdf.derive(secret, header.salt, header.iterations)
        val tmp = File(file.path + ".new")
        try {
            val inner = Aead.seal(secretKey, vaultKey, headerBytes)
            val wrapped = wrapper.wrap(inner)
            inner.wipe()
            file.parentFile?.mkdirs()
            tmp.outputStream().use { out ->
                out.write(headerBytes)
                DataOutputStream(out).apply {
                    writeInt(wrapped.size)
                    write(wrapped)
                    flush()
                }
                out.fd.sync()
            }
            if (!opens(tmp, headerBytes, secretKey, vaultKey)) throw IOException("The new key file does not open")
            if (!tmp.renameTo(file)) throw IOException("Could not save the key file")
        } catch (e: Exception) {
            tmp.delete()
            throw e as? IOException ?: IOException(e) // the Keystore's failures too
        } finally {
            secretKey.wipe()
        }
    }

    private fun opens(from: File, headerBytes: ByteArray, secretKey: ByteArray, vaultKey: ByteArray): Boolean {
        val (header, wrapped) = read(from)
        if (!header.bytes().contentEquals(headerBytes)) return false
        val inner = wrapper.unwrap(wrapped)
        val opened = Aead.open(secretKey, inner, headerBytes)
        return opened.contentEquals(vaultKey).also {
            opened.wipe()
            inner.wipe()
        }
    }

    private fun read(from: File = file): Pair<Header, ByteArray> = try {
        DataInputStream(ByteArrayInputStream(from.readBytes())).use { input ->
            val magic = ByteArray(MAGIC.size).also(input::readFully)
            require(magic.contentEquals(MAGIC) && input.readByte().toInt() == FORMAT) { "Not a KS Vault key file" }
            val kind = SecretKind.entries[input.readByte().toInt()]
            val rounds = input.readInt()
            val salt = ByteArray(input.readByte().toInt()).also(input::readFully)
            val wrapped = ByteArray(input.readInt()).also(input::readFully)
            Header(kind, rounds, salt) to wrapped
        }
    } catch (e: Exception) {
        throw VaultUnreadableException(e)
    }

    private companion object {
        val MAGIC = "KSVK".toByteArray()
        const val FORMAT = 1
    }
}
