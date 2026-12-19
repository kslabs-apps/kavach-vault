package com.ks.vault

import android.app.Instrumentation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.utility.appupdate.ui.UpdateTags
import com.ks.vault.auth.VaultSession
import com.ks.vault.crypto.SecretKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** D67: the app looks for nothing itself; "Check for updates" opens its place on the KS Labs page in the browser. */
@RunWith(AndroidJUnit4::class)
class UpdatesTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as VaultApp

    @Before fun openVault() = runBlocking {
        if (app.session.state.value !is VaultSession.State.NeedsSetup) app.session.eraseEverything()
        assertTrue(app.session.setUp("vault-pass".toCharArray(), SecretKind.PASSWORD))
    }

    @Test fun checkForUpdatesOpensTheStorePageAndNothingElse() {
        val browser = OpenedPage()
        instrumentation.addMonitor(browser)
        try {
            val settings = rule.activity.getString(R.string.common_settings)
            rule.waitUntil(60_000) { rule.onAllNodes(hasContentDescription(settings)).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithContentDescription(settings).performClick()
            rule.onNodeWithTag(UpdateTags.CHECK).performScrollTo().assertIsDisplayed().performClick()
            rule.waitUntil(10_000) { browser.url != null }
            assertEquals("https://kslabs-apps.github.io/#kavach-vault", browser.url)
            assertEquals("no automatic check", 0, rule.onAllNodes(hasTestTag(UpdateTags.AUTOMATIC)).fetchSemanticsNodes().size)
        } finally {
            instrumentation.removeMonitor(browser)
        }
    }

    @Test fun theAppStillAsksForNoNetwork() {
        val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertEquals(emptyList<String>(), asked.filter { "INTERNET" in it || "NETWORK" in it || "WIFI" in it || "INSTALL" in it })
    }
}

/** Catches the page the app opens in the browser, so the test never leaves the app. */
private class OpenedPage : Instrumentation.ActivityMonitor() {
    @Volatile var url: String? = null
        private set

    override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
        if (intent.action != Intent.ACTION_VIEW) return null
        url = intent.dataString
        return Instrumentation.ActivityResult(0, null)
    }
}
