package com.ks.vault

import android.content.Context
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.utility.applock.LockoutStatus
import com.ks.utility.applock.PhoneLock
import com.ks.utility.applock.RecoveryNotice
import com.ks.utility.applock.RecoveryState
import com.ks.utility.applock.phoneLock
import com.ks.vault.auth.VaultSession
import com.ks.vault.auth.VaultSession.State
import com.ks.vault.auth.VaultSession.TryResult
import com.ks.vault.crypto.SecretKind
import com.ks.vault.data.Item
import com.ks.vault.data.ItemKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** "Forgot PIN?" through the phone's own lock, with the real Keystore and Android's real question (Android 11+). */
@RunWith(AndroidJUnit4::class)
class ForgotPinTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as VaultApp
    private val session get() = app.session
    private val keyFile = File(app.noBackupFilesDir, "vault.key")

    private fun <T> onMain(block: suspend () -> T): T = runBlocking(Dispatchers.Main) { block() }
    private fun status() = runBlocking { session.lockout.status() }
    private fun shown(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun waitForTag(tag: String) = rule.waitUntil(30_000) { shown(tag) }
    private fun waitForText(id: Int) = rule.waitUntil(30_000) { rule.onAllNodes(hasText(rule.activity.getString(id))).fetchSemanticsNodes().isNotEmpty() }
    private fun enter(pin: String) = pin.forEach { rule.onNodeWithTag("pin$it").performScrollTo().performClick() }

    @Before fun fresh() {
        PhonePin.onlyOnAnEmulatorWithoutALock(phoneLock(app) != PhoneLock.NONE)
        onMain { session.eraseEverything() }
        PhonePin.set("1234")
    }

    @After fun nothingLeft() {
        PhonePin.clear()
        onMain { session.eraseEverything() }
    }

    /** A locked vault with one note. [withRecovery] null: as version 1.7.0 left it, nobody has decided. */
    private fun vault(secret: String, kind: SecretKind, withRecovery: Boolean? = true) {
        onMain {
            assertTrue(session.setUp(secret.toCharArray(), kind, withRecovery == true))
            (session.state.value as State.Unlocked).vault.save(Item(kind = ItemKind.NOTE, title = "Locker code", notes = "4471"))
        }
        lock()
        if (withRecovery == null) app.getSharedPreferences("recovery", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun lock() {
        onMain { session.lock() }
        Thread.sleep(800) // the database closes a moment later
    }

    private fun forgot(right: Boolean = true) {
        waitForTag("forgot")
        rule.onNodeWithTag("forgot").performScrollTo().performClick()
        PhonePin.answer(right)
    }

    private fun assertTheNoteIsThere() = assertEquals(1, runBlocking { (session.state.value as State.Unlocked).vault.itemCount() })

    @Test fun aForgottenPinIsReplacedAndNothingIsLost() {
        vault("2580", SecretKind.PIN_4)
        forgot()
        waitForTag("kind_PIN_6")
        rule.onNodeWithTag("kind_PIN_6").performClick()
        enter("135790")
        waitForText(R.string.lock_enter_again)
        enter("135790")
        rule.waitUntil(30_000) { session.state.value is State.Unlocked }
        assertTheNoteIsThere()
        lock()
        assertEquals(TryResult.WRONG, onMain { session.unlock("2580".toCharArray()) })
        // The next start of the app knows the new kind, and the recovery still works.
        assertEquals(State.Locked(SecretKind.PIN_6), VaultSession(app, app.settings).state.value)
        assertEquals(TryResult.RIGHT, onMain { session.unlock("135790".toCharArray()) })
        lock()
        forgot()
        waitForTag("kind_PIN_6")
    }

    @Test fun backingOutChangesNothingAndAWaitGoesOn() {
        vault("14789", SecretKind.PATTERN)
        val bytes = keyFile.readBytes()
        while (status() is LockoutStatus.Open) onMain { session.unlock("14586".toCharArray()) }
        // Closed at the phone's question.
        forgot(right = false)
        waitForText(R.string.forgot_closed)
        assertFalse("trying again is enough", shown("erase"))
        assertEquals(State.Locked(SecretKind.PATTERN), session.state.value)
        // Confirmed, then back.
        forgot()
        rule.waitUntil(30_000) { session.state.value is State.NewLock }
        rule.onNodeWithText(rule.activity.getString(R.string.common_cancel)).performScrollTo().performClick()
        rule.waitUntil(5_000) { session.state.value == State.Locked(SecretKind.PATTERN) }
        assertTrue(status() is LockoutStatus.Wait)
        assertArrayEquals(bytes, keyFile.readBytes())
        assertFalse(onMain { session.setNewLock("2580".toCharArray(), SecretKind.PIN_4) })
        // The new lock, once it is set, ends the wait.
        forgot()
        rule.waitUntil(30_000) { session.state.value is State.NewLock }
        assertTrue(status() is LockoutStatus.Wait)
        assertTrue(onMain { session.setNewLock("2580".toCharArray(), SecretKind.PIN_4) })
        assertEquals(LockoutStatus.Open(5), status())
        assertTheNoteIsThere()
    }

    @Test fun turningThePhoneKeepsTheNewLockScreenAndLeavingTheAppEndsIt() {
        vault("2580", SecretKind.PIN_4)
        val bytes = keyFile.readBytes()
        forgot()
        rule.waitUntil(30_000) { session.state.value is State.NewLock }
        rule.activityRule.scenario.recreate()
        waitForTag("kind_PIN_4")
        assertTrue(session.state.value is State.NewLock)
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        rule.waitUntil(10_000) { session.state.value == State.Locked(SecretKind.PIN_4) } // Android tells it after 700 ms
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        assertEquals(State.Locked(SecretKind.PIN_4), session.state.value)
        assertFalse(onMain { session.setNewLock("1111".toCharArray(), SecretKind.PIN_4) })
        assertArrayEquals(bytes, keyFile.readBytes())
        assertEquals(TryResult.RIGHT, onMain { session.unlock("2580".toCharArray()) })
    }

    @Test fun aVaultFromBeforeIsReadyAfterTheNextUnlockAndNotBefore() {
        vault("vault-pass", SecretKind.PASSWORD, withRecovery = null)
        val bytes = keyFile.readBytes()
        waitForTag("forgot")
        rule.onNodeWithTag("forgot").performClick()
        waitForText(R.string.forgot_off)
        assertTrue(shown("erase"))
        assertEquals(TryResult.RIGHT, onMain { session.unlock("vault-pass".toCharArray()) })
        rule.waitUntil(30_000) { session.recovery.state.value == RecoveryState(on = true, RecoveryNotice.PREPARED) }
        waitForTag("recoveryNotice")
        rule.onNodeWithTag("recoveryNoticeOk").performClick()
        rule.waitUntil(10_000) { !shown("recoveryNotice") }
        assertArrayEquals("only the recovery was added", bytes, keyFile.readBytes())
        lock()
        forgot()
        rule.waitUntil(30_000) { session.state.value is State.NewLock }
    }

    @Test fun aChangedPhonePinStillOpensItAndARemovedOneSwitchesItOff() {
        vault("2580", SecretKind.PIN_4)
        PhonePin.set("567890")
        forgot()
        rule.waitUntil(30_000) { session.state.value is State.NewLock }
        lock()

        PhonePin.clear()
        waitForTag("forgot")
        rule.onNodeWithTag("forgot").performScrollTo().performClick()
        waitForText(R.string.forgot_no_phone_lock)
        assertEquals(TryResult.RIGHT, onMain { session.unlock("2580".toCharArray()) })
        rule.waitUntil(30_000) { session.recovery.state.value == RecoveryState(on = false, RecoveryNotice.PHONE_LOCK_REMOVED) }
        assertTheNoteIsThere()
        waitForTag("recoveryNotice")
    }

    @Test fun aCopyThatDoesNotOpenNowOffersNoErasing() {
        vault("2580", SecretKind.PIN_4)
        val prefs = app.getSharedPreferences("recovery", Context.MODE_PRIVATE)
        val parts = prefs.getString("record", null)!!.split(';').toMutableList()
        val box = java.util.Base64.getDecoder().decode(parts[1])
        box[box.size - 1] = (box[box.size - 1].toInt() xor 1).toByte()
        parts[1] = java.util.Base64.getEncoder().encodeToString(box)
        prefs.edit().putString("record", parts.joinToString(";")).commit()
        forgot()
        waitForText(R.string.forgot_not_now)
        assertFalse(shown("erase"))
        assertEquals(TryResult.RIGHT, onMain { session.unlock("2580".toCharArray()) })
        assertTheNoteIsThere()
    }

    @Test fun aRecoveryThatFailedAtTheSetupIsTriedAgainOnlyIfItWasWanted() {
        for (wanted in listOf(true, false)) {
            PhonePin.clear() // so it cannot be switched on during the setup
            vault("2580", SecretKind.PIN_4, withRecovery = wanted)
            assertFalse(session.recovery.state.value.on)
            PhonePin.set("1234")
            assertEquals(TryResult.RIGHT, onMain { session.unlock("2580".toCharArray()) })
            if (wanted) {
                rule.waitUntil(30_000) { session.recovery.state.value == RecoveryState(on = true, RecoveryNotice.PREPARED) }
            } else {
                Thread.sleep(3_000)
                assertEquals(RecoveryState(on = false, null), session.recovery.state.value)
            }
            onMain { session.eraseEverything() }
        }
    }

    @Test fun switchedOffMeansItsKeyIsGone() {
        vault("2580", SecretKind.PIN_4)
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertTrue(store.containsAlias("ks_vault_recovery_v1"))
        assertEquals(TryResult.WRONG, onMain { session.changeRecovery("0000".toCharArray(), on = false) })
        assertTrue(session.recovery.state.value.on)
        assertEquals(TryResult.RIGHT, onMain { session.changeRecovery("2580".toCharArray(), on = false) })
        assertFalse(store.containsAlias("ks_vault_recovery_v1"))
        assertEquals(TryResult.RIGHT, onMain { session.unlock("2580".toCharArray()) })
        assertEquals(RecoveryState(on = false, null), session.recovery.state.value)
        assertNull(VaultSession(app, app.settings).recovery.state.value.notice)
    }
}
