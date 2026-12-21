package com.ks.vault.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.ks.vault.core.VaultRecord
import java.nio.file.Files
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class RenderTest {
    private val dir = Files.createTempDirectory("render")
    private val lock = DesktopLock(dir.resolve("lock"), DeviceKey(FakeStore(), dir.resolve("ref")), iterations = 210_000)
    private val settings = DesktopSettings(dir.resolve("settings")).apply { language = "en" }

    @Test
    fun settingUpAPinOpensTheApp() = runComposeUiTest {
        setContent { DesktopRoot(lock, settings) }
        onNodeWithText("Protect your vault").assertIsDisplayed()
        repeat(2) {
            onNodeWithTag("secret").performTextInput("2468")
            onNodeWithTag("submit").performClick()
        }
        waitUntil(timeoutMillis = 10_000) { lock.isSetUp }
        waitForIdle()
        onNodeWithText("Lock now").performClick()
        onNodeWithTag("secret").assertIsDisplayed()
    }

    @Test
    fun theLanguageAndThemeDropDownsChangeAtOnce() = runComposeUiTest {
        setContent { DesktopRoot(lock, settings) }
        onNodeWithText("Settings").performClick()
        onNodeWithTag("theme").performClick()
        onNodeWithText("Dark").performClick()
        onNodeWithTag("language").performClick()
        onNodeWithText("हिंदी").performClick()
        onNodeWithText("सेटिंग").assertIsDisplayed()
        check(settings.language == "hi" && settings.theme.storedValue == "dark")
    }

    @Test
    fun loginPasswordIsMaskedByDefaultAndRevealsOnShow() = runComposeUiTest {
        val dbFile = dir.resolve("vault.db")
        val key = ByteArray(32) { 5 }
        val store = VaultStore(RecordDatabase(dbFile, AesGcmRecordCipher(key)))
        try {
            val login = store.save(
                VaultRecord(kind = VaultRecord.LOGIN, title = "Email", site = "mail.example", username = "asha", password = "hidden-value"),
            )
            setContent {
                VaultHome(store, lock, Texts.translator("en"))
            }
            onNodeWithTag("item_${login.syncId}").performClick()
            onNodeWithText("••••••••").assertIsDisplayed()
            onNodeWithTag("togglePassword").performClick()
            onNodeWithText("hidden-value").assertIsDisplayed()
        } finally {
            store.close()
        }
    }
}
