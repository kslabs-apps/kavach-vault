package com.ks.vault

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ks.utility.applock.Attempt
import com.ks.utility.applock.Lockout
import com.ks.utility.applock.LockoutStatus
import com.ks.vault.auth.PrefsLockoutStorage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** A vault from before the shared app lock keeps its count of wrong tries, its wait and its biometric setting. */
@RunWith(AndroidJUnit4::class)
class PrefsLockoutStorageTest {
    /** The app's own context with other file names, so the test never touches the vault on this device. */
    private class TestContext(base: Context, private val prefix: String) : ContextWrapper(base) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences(prefix + name, mode)
        override fun deleteSharedPreferences(name: String): Boolean = super.deleteSharedPreferences(prefix + name)
        fun file(name: String) = File(dataDir, "shared_prefs/$prefix$name.xml").also { it.parentFile?.mkdirs() }
    }

    private val base: Context = ApplicationProvider.getApplicationContext()
    private val used = mutableListOf<String>()
    private val boot = Settings.Global.getInt(base.contentResolver, Settings.Global.BOOT_COUNT)

    /** New names each time: Android keeps opened settings in memory, so a file must be written before its first use. */
    private fun fresh() = TestContext(base, "test-${UUID.randomUUID()}-").also { used += it.file("lockout").name.removeSuffix("lockout.xml") }

    @After fun cleanUp() {
        File(base.dataDir, "shared_prefs").listFiles()?.filter { f -> used.any { f.name.startsWith(it) } }?.forEach { it.delete() }
    }

    private fun old(failures: Int) =
        "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <int name=\"failures\" value=\"$failures\" />\n" +
            "    <long name=\"lastFailureAt\" value=\"1700000000000\" />\n</map>\n"

    private fun oldVault(failures: Int, secretBoot: Int? = boot) = fresh().also { c ->
        c.file("lockout").writeText(old(failures))
        if (secretBoot != null) {
            c.file("session").writeText("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <int name=\"bootCountAtSecretUnlock\" value=\"$secretBoot\" />\n</map>\n")
        }
    }

    private fun lockout(c: Context) = Lockout(PrefsLockoutStorage(c), base)
    private fun wait(c: Context) = runBlocking { (lockout(c).status() as LockoutStatus.Wait).waitMillis }

    @Test fun theCountIsKept() = runBlocking {
        for (failures in 0..5) {
            assertEquals(LockoutStatus.Open(5 - failures), lockout(oldVault(failures)).status())
        }
        val c = oldVault(3)
        assertEquals(Attempt.Wrong(0, 1), lockout(c).attempt { null })
        assertEquals(LockoutStatus.Open(1), lockout(c).status())
    }

    @Test fun aWaitIsKeptAndGoesOnCounting() {
        for ((failures, full) in mapOf(6 to 30_000L, 7 to 60_000L, 8 to 300_000L, 9 to 900_000L, 10 to 3_600_000L, 40 to 3_600_000L)) {
            val c = oldVault(failures)
            val first = wait(c)
            assertTrue("$failures: $first", first in full - 5_000..full)
            assertTrue(runBlocking { lockout(c).attempt { "key" } } is Attempt.Wait)
        }
        val c = oldVault(6)
        val first = wait(c)
        Thread.sleep(1_200)
        assertTrue(wait(c) <= first - 1_000)
    }

    @Test fun biometricsStayAllowedOnlyInTheSameBoot() = runBlocking {
        assertTrue(lockout(oldVault(0)).biometricAllowed())
        assertFalse(lockout(oldVault(0, secretBoot = boot - 1)).biometricAllowed())
        assertFalse(lockout(oldVault(0, secretBoot = null)).biometricAllowed())
        assertFalse(lockout(oldVault(6)).biometricAllowed())
    }

    @Test fun theOldValuesGoInTheSaveThatWritesTheNewOne() {
        val c = oldVault(7)
        wait(c)
        val text = c.file("lockout").readText()
        assertTrue(text, text.contains("1;7;$boot;"))
        assertFalse(text, text.contains("failures"))
        assertFalse(text, text.contains("lastFailureAt"))
        assertFalse(c.file("session").exists())
    }

    /** The app ended in the middle of the save: Android goes back to its copy of the old file. */
    @Test fun aSaveThatWasCutOffStartsFromTheOldValuesAgain() {
        val c = fresh()
        File(c.file("lockout").path + ".bak").writeText(old(7))
        c.file("lockout").writeText("<?xml version='1.0' enc")
        assertTrue(wait(c) in 55_000L..60_000L)
        assertTrue(c.file("lockout").readText().contains("1;7;$boot;"))
    }

    /** The app ended after the save, before the old boot count was removed: the new text counts. */
    @Test fun afterTheSaveTheOldFilesAreNotReadAgain() {
        val c = oldVault(0)
        c.file("lockout").writeText("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <string name=\"record\">1;10;$boot;${android.os.SystemClock.elapsedRealtime()};-</string>\n</map>\n")
        assertTrue(wait(c) > 3_590_000)
        assertFalse(runBlocking { lockout(c).biometricAllowed() })
    }

    @Test fun nothingAndDamagedValuesAreNoFreshStart() {
        assertNull(PrefsLockoutStorage(fresh()).read())
        val damaged = listOf(old(-1), old(3).replace("<int", "<long"), "not xml")
        for (text in damaged) {
            val c = fresh()
            c.file("lockout").writeText(text)
            assertTrue(text, wait(c) > 3_590_000)
        }
    }
}
