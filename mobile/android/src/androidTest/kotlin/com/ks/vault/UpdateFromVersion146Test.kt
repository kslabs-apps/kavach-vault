package com.ks.vault

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.utility.applock.LockoutStatus
import com.ks.vault.auth.VaultSession
import com.ks.vault.auth.VaultSession.TryResult
import com.ks.vault.crypto.FileCipher
import com.ks.vault.crypto.KeystoreWrapper
import com.ks.vault.crypto.SecretKind
import com.ks.vault.crypto.VaultKeys
import com.ks.vault.crypto.wipe
import com.ks.vault.data.Item
import com.ks.vault.data.ItemKind
import com.ks.vault.data.VaultDatabase
import com.ks.vault.data.VaultRepository
import com.ks.vault.version146.PatternChars
import com.ks.vault.version146.Version146Lock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A vault from version 1.4.6, made by that version's own code (`version146/`), is opened by the app with the
 * shared app lock: the same password or pattern, the same entries, the count of wrong tries, its wait and
 * the biometric setting. The key file, the database and the attachments are written by the classes the
 * app still has, which this change did not touch.
 */
@RunWith(AndroidJUnit4::class)
class UpdateFromVersion146Test {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as VaultApp
    private val sessions = mutableListOf<VaultSession>()

    @Before @After fun noVault() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { sessions.forEach { it.lock() } }
        sessions.clear()
        File(context.noBackupFilesDir, "vault.key").delete()
        File(context.noBackupFilesDir, "vault.bio").delete()
        File(context.noBackupFilesDir, "vault.pattern").delete()
        File(context.noBackupFilesDir, "vault.key.new").delete()
        File(context.noBackupFilesDir, "attachments").deleteRecursively()
        context.deleteDatabase(VaultDatabase.NAME)
        for (name in listOf("lockout", "session")) context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
    }

    /** The vault as version 1.4.6 left it: a key file for [secret], one note, and the lock's settings. */
    private fun oldVault(secret: CharArray, kind: SecretKind, failures: Int = 0, earlierBoot: Boolean = false, biometric: Boolean = false) = runBlocking {
        val key = VaultKeys(File(context.noBackupFilesDir, "vault.key"), KeystoreWrapper()).create(secret, kind)
        val repo = VaultRepository(VaultDatabase.open(context, key), FileCipher(File(context.noBackupFilesDir, "attachments")))
        repo.save(Item(kind = ItemKind.NOTE, title = "Locker code", notes = "Left locker, 4471"))
        repo.close()
        key.wipe()
        val old = Version146Lock(context)
        if (earlierBoot) old.rightSecretInEarlierBoot() else old.rightSecret()
        repeat(failures) { old.lockout.recordFailure() }
        if (biometric) File(context.noBackupFilesDir, "vault.bio").writeBytes(ByteArray(60) { it.toByte() })
    }

    /** The first start after the update: a session that has not seen the vault before. */
    private fun updatedApp() = VaultSession(app, app.settings).also { sessions += it }

    private fun status(s: VaultSession) = runBlocking { s.lockout.status() }
    private fun unlock(s: VaultSession, secret: String) = runBlocking { s.unlock(secret.toCharArray()) }

    private fun assertOpen(s: VaultSession) {
        val open = s.state.value as VaultSession.State.Unlocked
        assertEquals(1, runBlocking { open.vault.itemCount() })
    }

    @Test fun aPasswordVaultOpensWithTheSamePasswordAndKeepsItsEntries() {
        oldVault("vault-pass".toCharArray(), SecretKind.PASSWORD)
        val s = updatedApp()
        assertEquals(VaultSession.State.Locked(SecretKind.PASSWORD), s.state.value)
        assertEquals(LockoutStatus.Open(5), status(s))
        assertEquals(TryResult.WRONG, unlock(s, "vault-pasS"))
        assertEquals(TryResult.RIGHT, unlock(s, "vault-pass"))
        assertOpen(s)
    }

    @Test fun aPatternVaultOpensWithTheSameDots() {
        // The dots a drawing through 0, 2, 8, 6 and 4 gave: the passed-over 1, 5 and 7 are included.
        val dots = PatternChars.drawn(listOf(0, 2, 8, 6, 4))
        assertEquals(listOf(0, 1, 2, 5, 8, 7, 6, 4), dots)
        oldVault(PatternChars.of(dots), SecretKind.PATTERN)
        val s = updatedApp()
        assertEquals(VaultSession.State.Locked(SecretKind.PATTERN), s.state.value)
        assertEquals(TryResult.WRONG, unlock(s, "1236987"))
        assertEquals(TryResult.RIGHT, unlock(s, String(PatternChars.of(dots))))
        assertOpen(s)
    }

    @Test fun theCountOfWrongTriesIsKept() {
        oldVault("vault-pass".toCharArray(), SecretKind.PASSWORD, failures = 3)
        val s = updatedApp()
        assertEquals(LockoutStatus.Open(2), status(s))
        assertEquals(TryResult.WRONG, unlock(s, "wrong-1"))
        assertEquals(TryResult.WRONG, unlock(s, "wrong-2"))
        assertEquals(LockoutStatus.Open(0), status(s))
        assertEquals(TryResult.WRONG, unlock(s, "wrong-3"))
        assertTrue(status(s) is LockoutStatus.Wait)
        assertEquals(TryResult.REFUSED, unlock(s, "vault-pass"))
    }

    @Test fun aRunningWaitIsKeptAndTheRightSecretIsNotCheckedDuringIt() {
        for ((failures, full) in mapOf(6 to 30_000L, 8 to 300_000L, 12 to 3_600_000L)) {
            noVault()
            oldVault("vault-pass".toCharArray(), SecretKind.PASSWORD, failures = failures)
            val s = updatedApp()
            val wait = (status(s) as LockoutStatus.Wait).waitMillis
            assertTrue("$failures: $wait", wait in full - 10_000..full)
            assertEquals(TryResult.REFUSED, unlock(s, "vault-pass"))
            assertEquals(VaultSession.State.Locked(SecretKind.PASSWORD), s.state.value)
        }
    }

    @Test fun theSameCountIsSeenWhenTheAppEndsAfterTheFirstStart() {
        oldVault("vault-pass".toCharArray(), SecretKind.PASSWORD, failures = 5)
        assertEquals(LockoutStatus.Open(0), status(updatedApp()))
        assertEquals(TryResult.WRONG, unlock(updatedApp(), "wrong-1")) // a start, a wrong try, the app ends
        assertTrue(status(updatedApp()) is LockoutStatus.Wait)
        assertTrue(status(updatedApp()) is LockoutStatus.Wait)
    }

    @Test fun theBiometricSettingIsKeptOnlyAfterARightSecretInThisBoot() {
        oldVault("vault-pass".toCharArray(), SecretKind.PASSWORD, biometric = true)
        val same = updatedApp()
        assertTrue(same.biometricEnabled)
        assertTrue(runBlocking { same.biometricOffered() })

        noVault()
        oldVault("vault-pass".toCharArray(), SecretKind.PASSWORD, earlierBoot = true, biometric = true)
        val earlier = updatedApp()
        assertTrue(earlier.biometricEnabled)
        assertFalse(runBlocking { earlier.biometricOffered() })
        assertEquals(TryResult.RIGHT, unlock(earlier, "vault-pass"))
        assertTrue(runBlocking { earlier.biometricOffered() })

        noVault()
        oldVault("vault-pass".toCharArray(), SecretKind.PASSWORD, failures = 6, biometric = true)
        assertFalse(runBlocking { updatedApp().biometricOffered() })
    }

    @Test fun aChangedSecretAfterTheUpdateOpensTheSameVault() {
        oldVault("vault-pass".toCharArray(), SecretKind.PASSWORD)
        val s = updatedApp()
        assertEquals(TryResult.RIGHT, unlock(s, "vault-pass"))
        assertEquals(TryResult.RIGHT, runBlocking { s.changeSecret("vault-pass".toCharArray(), "14789".toCharArray(), SecretKind.PATTERN) })
        InstrumentationRegistry.getInstrumentation().runOnMainSync { s.lock() }
        assertEquals(TryResult.RIGHT, unlock(updatedApp(), "14789"))
    }

    // ---- Patterns from earlier versions keep working after the update ----------------------------

    private val full = "12369875"                       // a drawing through 0, 2, 8, 6, 4
    private val formA = full.drop(1)                  // the forms an earlier version stored of it
    private val formB = full.drop(2)
    private val keyFile get() = File(context.noBackupFilesDir, "vault.key")
    private val mark get() = File(context.noBackupFilesDir, "vault.pattern")
    private fun keys() = VaultKeys(keyFile, KeystoreWrapper())
    private fun opensWith(secret: String) = keys().unlock(secret.toCharArray())?.also { it.wipe() } != null

    @Test fun anEarlierPatternOpensAndIsSavedAsDrawn() {
        for (stored in listOf(formA, formB)) {
            noVault()
            oldVault(stored.toCharArray(), SecretKind.PATTERN)
            val s = updatedApp()
            assertEquals(LockoutStatus.Open(5), status(s))
            assertTrue(mark.exists())
            assertEquals(TryResult.RIGHT, unlock(s, full))
            assertOpen(s)
            assertEquals(LockoutStatus.Open(5), status(s))
            assertFalse(mark.exists())
            assertTrue(opensWith(full))
            assertFalse(opensWith(stored))
            InstrumentationRegistry.getInstrumentation().runOnMainSync { s.lock() }
            // The next start: the drawing opens it, the earlier form no longer does, and that try counts once.
            val next = updatedApp()
            assertEquals(TryResult.WRONG, unlock(next, stored))
            assertEquals(LockoutStatus.Open(4), status(next))
            assertEquals(TryResult.RIGHT, unlock(next, full))
            assertOpen(next)
        }
    }

    @Test fun aWrongDrawingCountsOnceAndChangesNothing() {
        oldVault(formA.toCharArray(), SecretKind.PATTERN)
        val s = updatedApp()
        val before = keyFile.readBytes()
        assertEquals(TryResult.WRONG, unlock(s, "123698751"))
        assertEquals(LockoutStatus.Open(4), status(s))
        assertTrue(keyFile.readBytes().contentEquals(before))
        assertTrue(mark.exists())
        assertEquals(TryResult.RIGHT, unlock(s, full))
        assertEquals(LockoutStatus.Open(5), status(s))
    }

    @Test fun aWaitStillTriesNothing() {
        oldVault(formA.toCharArray(), SecretKind.PATTERN, failures = 6)
        val s = updatedApp()
        val before = keyFile.readBytes()
        assertEquals(TryResult.REFUSED, unlock(s, full))
        assertEquals(TryResult.REFUSED, runBlocking { s.check(full.toCharArray()) })
        assertTrue(keyFile.readBytes().contentEquals(before))
        assertTrue(mark.exists())
        assertTrue(status(s) is LockoutStatus.Wait)
    }

    @Test fun theEarlierFormIsOnlyTriedWhereAnEarlierVersionCouldHaveStoredIt() {
        oldVault("234".toCharArray(), SecretKind.PATTERN) // under 4 dots: never stored by an earlier version
        val s = updatedApp()
        assertEquals(TryResult.WRONG, unlock(s, "1234"))
        noVault()
        oldVault("2345".toCharArray(), SecretKind.PATTERN)
        assertEquals(TryResult.RIGHT, unlock(updatedApp(), "12345"))
        assertTrue(opensWith("12345"))
        // Two leading dots go only where the second lies between the first and the third.
        noVault()
        oldVault("3456".toCharArray(), SecretKind.PATTERN)
        assertEquals(TryResult.WRONG, unlock(updatedApp(), "193456"))
        assertEquals(TryResult.RIGHT, unlock(updatedApp(), "123456"))
    }

    @Test fun aRightDrawingRetiresTheEarlierForm() {
        oldVault(full.toCharArray(), SecretKind.PATTERN)
        val s = updatedApp()
        status(s)
        assertTrue(mark.exists())
        assertEquals(TryResult.RIGHT, unlock(s, full))
        assertFalse(mark.exists())
        // A drawing that has the vault's pattern after one more dot is not the pattern any more.
        assertEquals(TryResult.WRONG, unlock(updatedApp(), "9$full"))
        // The same vault before it was retired would have opened with it.
        noVault()
        oldVault(full.toCharArray(), SecretKind.PATTERN)
        assertEquals(TryResult.RIGHT, unlock(updatedApp(), "9$full"))
    }

    @Test fun passwordsNewVaultsAndChangedPatternsNeverHaveIt() {
        oldVault("vault-pass".toCharArray(), SecretKind.PASSWORD)
        val p = updatedApp()
        assertEquals(LockoutStatus.Open(5), status(p))
        assertFalse(mark.exists())
        assertEquals(TryResult.WRONG, unlock(p, "xvault-pass"))

        noVault()
        val fresh = updatedApp()
        assertTrue(runBlocking { fresh.setUp(full.toCharArray(), SecretKind.PATTERN) })
        assertFalse(mark.exists())
        InstrumentationRegistry.getInstrumentation().runOnMainSync { fresh.lock() }
        assertEquals(TryResult.WRONG, unlock(updatedApp(), "9$full"))
        assertEquals(TryResult.RIGHT, unlock(updatedApp(), full))

        noVault()
        oldVault(formA.toCharArray(), SecretKind.PATTERN)
        val c = updatedApp()
        assertEquals(TryResult.RIGHT, runBlocking { c.changeSecret(full.toCharArray(), "14789".toCharArray(), SecretKind.PATTERN) })
        assertFalse(mark.exists())
        assertEquals(TryResult.WRONG, unlock(updatedApp(), "914789"))
        assertEquals(TryResult.RIGHT, unlock(updatedApp(), "14789"))
    }

    @Test fun theOtherChecksOfTheSecretAcceptTheDrawingToo() {
        oldVault(formA.toCharArray(), SecretKind.PATTERN)
        val s = updatedApp()
        assertEquals(TryResult.RIGHT, runBlocking { s.check(full.toCharArray()) })
        assertTrue(opensWith(full))
        assertEquals(LockoutStatus.Open(5), status(s))
    }

    @Test fun aCrashAtAnyPointLeavesTheOldFormOrTheNew() {
        // The mark was made, the count not yet moved.
        oldVault(formA.toCharArray(), SecretKind.PATTERN)
        mark.createNewFile()
        assertEquals(TryResult.RIGHT, unlock(updatedApp(), full))
        assertTrue(opensWith(full))

        // The new key file was being written: only the copy beside it exists, and it is not read.
        noVault()
        oldVault(formA.toCharArray(), SecretKind.PATTERN)
        File(context.noBackupFilesDir, "vault.key.new").writeBytes(ByteArray(40) { 7 })
        val old = keyFile.readBytes()
        assertEquals(TryResult.WRONG, unlock(updatedApp(), "123698750"))
        assertTrue(keyFile.readBytes().contentEquals(old))
        assertEquals(TryResult.RIGHT, unlock(updatedApp(), full))
        assertTrue(opensWith(full))

        // The new key file is in place, the mark not yet removed: the drawing opens it, the earlier form does not.
        noVault()
        oldVault(formA.toCharArray(), SecretKind.PATTERN)
        assertTrue(keys().change(formA.toCharArray(), full.toCharArray(), SecretKind.PATTERN))
        assertTrue(mark.exists() || run { mark.createNewFile(); true })
        val s = updatedApp()
        assertEquals(TryResult.WRONG, unlock(s, formA))
        assertEquals(TryResult.RIGHT, unlock(s, full))
        assertFalse(mark.exists())
        assertOpen(s)
    }

    @Test fun fingerprintUnlockSurvivesTheSaving() {
        oldVault(formA.toCharArray(), SecretKind.PATTERN, biometric = true)
        val box = File(context.noBackupFilesDir, "vault.bio").readBytes()
        val s = updatedApp()
        assertTrue(runBlocking { s.biometricOffered() })
        assertEquals(TryResult.RIGHT, unlock(s, full))
        assertTrue(File(context.noBackupFilesDir, "vault.bio").readBytes().contentEquals(box))
        assertTrue(runBlocking { s.biometricOffered() })
        assertOpen(s)
    }
}
