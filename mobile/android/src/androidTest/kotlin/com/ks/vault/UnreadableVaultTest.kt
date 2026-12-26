package com.ks.vault

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.vault.auth.VaultSession
import com.ks.vault.auth.VaultSession.TryResult
import com.ks.vault.crypto.SecretKind
import com.ks.vault.data.VaultDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** A vault whose key file cannot be read, or is missing, is never set up anew: that would lose its data for good. */
@RunWith(AndroidJUnit4::class)
class UnreadableVaultTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as VaultApp
    private val keyFile = File(app.noBackupFilesDir, "vault.key")
    private val database = app.getDatabasePath(VaultDatabase.NAME)

    /** A start of the app. */
    private fun start() = VaultSession(app, app.settings)
    private fun <T> onMain(block: suspend () -> T): T = runBlocking(kotlinx.coroutines.Dispatchers.Main) { block() }

    @Before @After fun nothingLeft() = onMain { app.session.eraseEverything() }

    /** A vault with its database, locked. */
    private fun vault() = onMain {
        val session = start()
        assertTrue(session.setUp("vault-pass".toCharArray(), SecretKind.PASSWORD))
        session.lock()
        kotlinx.coroutines.delay(1_000)
    }

    @Test fun aKeyFileThatCannotBeReadIsNotSetUpOver() {
        vault()
        val whole = keyFile.readBytes()
        val data = database.readBytes()
        // A kind this version does not know, a cut file, an empty one.
        for (bytes in listOf(whole.copyOf().also { it[5] = 9 }, whole.copyOf(10), ByteArray(0))) {
            keyFile.writeBytes(bytes)
            val session = start()
            assertEquals(VaultSession.State.Unreadable, session.state.value)
            assertFalse(onMain { session.setUp("other-pass".toCharArray(), SecretKind.PASSWORD) })
            assertArrayEquals(bytes, keyFile.readBytes())
            assertArrayEquals(data, database.readBytes())
        }
        // The file is whole again, and so is the vault.
        val session = start()
        keyFile.writeBytes(whole)
        session.readAgain()
        assertEquals(TryResult.RIGHT, onMain { session.unlock("vault-pass".toCharArray()) })
        onMain { session.lock(); kotlinx.coroutines.delay(1_000) }
    }

    @Test fun aDatabaseWithoutItsKeyFileIsNotSetUpOver() {
        vault()
        val data = database.readBytes()
        assertTrue(keyFile.delete())
        val session = start()
        assertEquals(VaultSession.State.Unreadable, session.state.value)
        assertFalse(onMain { session.setUp("other-pass".toCharArray(), SecretKind.PASSWORD) })
        assertFalse(keyFile.exists())
        assertArrayEquals(data, database.readBytes())
    }

    @Test fun afterDeletingEverythingAVaultCanBeSetUp() {
        vault()
        keyFile.writeBytes(ByteArray(3))
        onMain { start().eraseEverything() }
        val session = start()
        assertEquals(VaultSession.State.NeedsSetup, session.state.value)
        assertTrue(onMain { session.setUp("other-pass".toCharArray(), SecretKind.PASSWORD) })
        onMain { session.lock(); kotlinx.coroutines.delay(1_000) }
        assertEquals(TryResult.RIGHT, onMain { start().unlock("other-pass".toCharArray()) })
    }

    @Test fun whatCouldNotBeErasedIsNotTakenForAnEmptyPhone() {
        assertTrue(File(database, "in-the-way").mkdirs())
        try {
            onMain { app.session.eraseEverything() }
            assertEquals(VaultSession.State.Unreadable, app.session.state.value)
        } finally {
            database.deleteRecursively()
        }
        onMain { app.session.readAgain() }
        assertEquals(VaultSession.State.NeedsSetup, app.session.state.value)
    }
}
