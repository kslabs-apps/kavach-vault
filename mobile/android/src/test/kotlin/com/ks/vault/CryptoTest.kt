package com.ks.vault

import com.ks.vault.crypto.Aead
import com.ks.vault.crypto.FileCipher
import com.ks.vault.crypto.Kdf
import com.ks.vault.crypto.KeyWrapper
import com.ks.vault.crypto.SecretKind
import com.ks.vault.crypto.VaultKeys
import com.ks.vault.crypto.VaultUnreadableException
import com.ks.vault.released.SecretKind170
import com.ks.vault.released.VaultKeys170
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import javax.crypto.AEADBadTagException

/** A stand-in for the Android Keystore: a plain AES key in memory. */
open class FakeWrapper : KeyWrapper {
    private var key: ByteArray? = Aead.randomKey()
    override fun prepare() { if (key == null) key = Aead.randomKey() }
    override fun wrap(plain: ByteArray) = Aead.seal(key ?: error("destroyed"), plain)
    override fun unwrap(wrapped: ByteArray) = Aead.open(key ?: error("destroyed"), wrapped)
    override fun destroy() { key = null }
}

class CryptoTest {
    @get:Rule val tmp = TemporaryFolder()

    private val fast = 1_000 // rounds for tests; the app uses Kdf.ITERATIONS

    @Test fun pbkdf2MatchesTheRfc7914Vector() {
        // RFC 7914, section 11: PBKDF2-HMAC-SHA256, P = "passwd", S = "salt", c = 1, dkLen = 64.
        val key = Kdf.derive("passwd".toCharArray(), "salt".toByteArray(), iterations = 1, bytes = 64)
        assertEquals(
            "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc" +
                "49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783",
            key.joinToString("") { "%02x".format(it) },
        )
    }

    @Test fun appUsesAtLeastTheMinimumRounds() {
        assertTrue(Kdf.ITERATIONS >= 310_000)
    }

    @Test fun aeadRoundTripAndTamper() {
        val key = Aead.randomKey()
        val box = Aead.seal(key, "hello".toByteArray(), "aad".toByteArray())
        assertArrayEquals("hello".toByteArray(), Aead.open(key, box, "aad".toByteArray()))
        expectBadTag { Aead.open(Aead.randomKey(), box, "aad".toByteArray()) }
        expectBadTag { Aead.open(key, box, "other".toByteArray()) }
        expectBadTag { Aead.open(key, box.copyOf().also { it[it.size - 1] = (it.last() + 1).toByte() }, "aad".toByteArray()) }
    }

    @Test fun eachSealUsesANewNonce() {
        val key = Aead.randomKey()
        assertFalse(Aead.seal(key, byteArrayOf(1)).contentEquals(Aead.seal(key, byteArrayOf(1))))
    }

    @Test fun createThenUnlockGivesTheSameKey() {
        val keys = VaultKeys(File(tmp.root, "vault.key"), FakeWrapper(), fast)
        assertFalse(keys.exists())
        val created = keys.create("secret1".toCharArray(), SecretKind.PASSWORD)
        assertEquals(SecretKind.PASSWORD, keys.kind())
        assertArrayEquals(created, keys.unlock("secret1".toCharArray()))
        assertNull(keys.unlock("secret2".toCharArray()))
    }

    @Test fun theKeyFileHoldsNoSecretAndNoVaultKey() {
        val file = File(tmp.root, "vault.key")
        val keys = VaultKeys(file, FakeWrapper(), fast)
        val vaultKey = keys.create("hunter22".toCharArray(), SecretKind.PASSWORD)
        val bytes = file.readBytes()
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("hunter22"))
        assertFalse(bytes.toList().windowed(vaultKey.size).any { it.toByteArray().contentEquals(vaultKey) })
    }

    @Test fun changeKeepsTheVaultKeyAndDropsTheOldSecret() {
        val keys = VaultKeys(File(tmp.root, "vault.key"), FakeWrapper(), fast)
        val vaultKey = keys.create("old-secret".toCharArray(), SecretKind.PASSWORD)
        assertFalse(keys.change("wrong".toCharArray(), "1235".toCharArray(), SecretKind.PATTERN))
        assertTrue(keys.change("old-secret".toCharArray(), "1235".toCharArray(), SecretKind.PATTERN))
        assertEquals(SecretKind.PATTERN, keys.kind())
        assertNull(keys.unlock("old-secret".toCharArray()))
        assertArrayEquals(vaultKey, keys.unlock("1235".toCharArray()))
    }

    @Test fun anotherPhoneCannotOpenTheKeyFile() {
        val file = File(tmp.root, "vault.key")
        VaultKeys(file, FakeWrapper(), fast).create("secret1".toCharArray(), SecretKind.PASSWORD)
        // Same file and secret, but not this phone's Keystore key.
        try {
            VaultKeys(file, FakeWrapper(), fast).unlock("secret1".toCharArray())
            fail("expected VaultUnreadableException")
        } catch (_: VaultUnreadableException) {
        }
    }

    @Test fun eraseMakesTheVaultUnopenable() {
        val file = File(tmp.root, "vault.key")
        val keys = VaultKeys(file, FakeWrapper(), fast)
        keys.create("secret1".toCharArray(), SecretKind.PASSWORD)
        keys.erase()
        assertFalse(keys.exists())
        assertNull(keys.kind())
    }

    @Test fun aChangedHeaderIsRejected() {
        val file = File(tmp.root, "vault.key")
        val keys = VaultKeys(file, FakeWrapper(), fast)
        keys.create("secret1".toCharArray(), SecretKind.PASSWORD)
        val bytes = file.readBytes()
        bytes[5] = SecretKind.PATTERN.ordinal.toByte() // the kind byte, after "KSVK" and the format
        file.writeBytes(bytes)
        assertNull(keys.unlock("secret1".toCharArray()))
    }

    @Test fun aVaultIsNeverSetUpOverAnother() {
        val file = File(tmp.root, "vault.key")
        val keys = VaultKeys(file, FakeWrapper(), fast)
        keys.create("secret1".toCharArray(), SecretKind.PASSWORD)
        val whole = file.readBytes()
        val damaged = listOf(whole, whole.copyOf().also { it[5] = 9 }, whole.copyOf(10), ByteArray(0))
        for (bytes in damaged) {
            file.writeBytes(bytes)
            assertTrue(keys.exists())
            try {
                keys.create("secret2".toCharArray(), SecretKind.PASSWORD)
                fail("set up over a vault")
            } catch (_: IOException) {
            }
            assertArrayEquals(bytes, file.readBytes())
        }
    }

    // ---- Files of released versions, PINs, and a new lock for the same vault key ----------------------

    @Test fun keyFilesOfReleasedVersionsOpenAndAreNotRewritten() {
        for (old in SecretKind170.entries) {
            val file = File(tmp.root, "${old.name}.key")
            val phone = FakeWrapper()
            val vaultKey = VaultKeys170(file, phone, fast).create("14789a".toCharArray(), old)
            val bytes = file.readBytes()
            val now = VaultKeys(file, phone, fast)
            assertEquals(old.name, now.kind()?.name)
            assertArrayEquals(vaultKey, now.unlock("14789a".toCharArray()))
            assertNull(now.unlock("14789b".toCharArray()))
            assertArrayEquals(bytes, file.readBytes())
        }
    }

    /** The key file holds the place in the list. */
    @Test fun theKindsKeepTheirPlaces() {
        assertEquals(listOf("PASSWORD", "PATTERN", "PIN_4", "PIN_6"), SecretKind.entries.map { it.name })
    }

    @Test fun everyKindChangesIntoEveryOtherAndTheNextStartKnowsIt() {
        val file = File(tmp.root, "vault.key")
        val phone = FakeWrapper()
        val secrets = mapOf(SecretKind.PASSWORD to "secret1", SecretKind.PATTERN to "14789", SecretKind.PIN_4 to "2580", SecretKind.PIN_6 to "135790")
        var current = secrets.getValue(SecretKind.PASSWORD)
        val vaultKey = VaultKeys(file, phone, fast).create(current.toCharArray(), SecretKind.PASSWORD)
        for (from in SecretKind.entries) for (to in SecretKind.entries) for (kind in listOf(from, to)) {
            val next = secrets.getValue(kind)
            assertTrue(VaultKeys(file, phone, fast).change(current.toCharArray(), next.toCharArray(), kind))
            current = next
            val started = VaultKeys(file, phone, fast)
            assertEquals(kind, started.kind())
            started.kind()?.pinLength?.let { assertEquals(next.length, it) }
            assertArrayEquals(vaultKey, started.unlock(next.toCharArray()))
        }
    }

    @Test fun aNewLockForTheSameVaultKey() {
        val keys = VaultKeys(File(tmp.root, "vault.key"), FakeWrapper(), fast)
        val vaultKey = keys.create("old-secret".toCharArray(), SecretKind.PASSWORD)
        keys.reseal(vaultKey, "2580".toCharArray(), SecretKind.PIN_4)
        assertNull(keys.unlock("old-secret".toCharArray()))
        assertArrayEquals(vaultKey, keys.unlock("2580".toCharArray()))
    }

    @Test fun aFailureAtAnyStepLeavesTheOldLockWorking() {
        var step = ""
        val phone = object : FakeWrapper() {
            override fun wrap(plain: ByteArray) = when (step) {
                "the Keystore fails while sealing" -> error("Keystore")
                "what it sealed is damaged" -> super.wrap(plain).also { it[20] = (it[20] + 1).toByte() }
                "something else was sealed" -> super.wrap(ByteArray(plain.size))
                else -> super.wrap(plain)
            }
            override fun unwrap(wrapped: ByteArray) = if (step == "the Keystore fails while reading back") error("Keystore") else super.unwrap(wrapped)
        }
        val file = File(tmp.root, "vault.key")
        val keys = VaultKeys(file, phone, fast)
        val vaultKey = keys.create("old-secret".toCharArray(), SecretKind.PASSWORD)
        val bytes = file.readBytes()
        for (s in listOf("the Keystore fails while sealing", "what it sealed is damaged", "something else was sealed", "the Keystore fails while reading back")) {
            step = s
            try {
                keys.reseal(vaultKey, "2580".toCharArray(), SecretKind.PIN_4)
                fail(s)
            } catch (_: IOException) {
            }
            step = ""
            assertArrayEquals(s, bytes, file.readBytes())
            assertArrayEquals(s, vaultKey, keys.unlock("old-secret".toCharArray()))
        }
        // The app ended while the new file was being written: what lies beside the old one is never read.
        File(file.path + ".new").writeBytes(ByteArray(40) { 7 })
        assertArrayEquals(vaultKey, keys.unlock("old-secret".toCharArray()))
    }

    @Test fun fileCipherRoundTripAndNoPlainBytesOnDisk() {
        val dir = File(tmp.root, "attachments")
        val files = FileCipher(dir)
        val plain = ByteArray(10_000) { (it % 251).toByte() }
        val stored = files.write(plain)
        assertArrayEquals(plain, files.read(stored.fileName, stored.key))
        val onDisk = File(dir, stored.fileName).readBytes()
        assertFalse(onDisk.toList().windowed(64).any { it.toByteArray().contentEquals(plain.copyOfRange(0, 64)) })
        expectBadTag { files.read(stored.fileName, Aead.randomKey()) }
    }

    @Test fun fileCipherSwappedFilesFail() {
        val dir = File(tmp.root, "attachments")
        val files = FileCipher(dir)
        val a = files.write(byteArrayOf(1, 2, 3))
        val b = files.write(byteArrayOf(4, 5, 6))
        File(dir, a.fileName).writeBytes(File(dir, b.fileName).readBytes())
        expectBadTag { files.read(a.fileName, b.key) }
    }

    @Test fun fileCipherRejectsOtherNames() {
        val files = FileCipher(tmp.root)
        try {
            files.read("../vault.key", Aead.randomKey())
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun deleteAllExceptKeepsListedFiles() {
        val dir = File(tmp.root, "attachments")
        val files = FileCipher(dir)
        val keep = files.write(byteArrayOf(1))
        val stray = files.write(byteArrayOf(2))
        files.deleteAllExcept(setOf(keep.fileName))
        assertTrue(File(dir, keep.fileName).exists())
        assertFalse(File(dir, stray.fileName).exists())
        assertNotNull(files.read(keep.fileName, keep.key))
    }

    private fun expectBadTag(block: () -> Unit) {
        try {
            block()
            fail("expected AEADBadTagException")
        } catch (_: AEADBadTagException) {
        }
    }
}
