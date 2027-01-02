package com.ks.vault

import com.ks.vault.ui.Clipboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ClipboardAndIntentTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "ks-suite.json").exists() }

    // issue: VT-001
    @Test fun mainActivityGuardsInitialReceiveShareWithSavedInstanceState() {
        val mainActivity = File(root, "mobile/android/src/main/kotlin/com/ks/vault/MainActivity.kt").readText()
        assertTrue(
            "MainActivity.onCreate must guard receiveShare(intent) with savedInstanceState == null",
            "if (savedInstanceState == null) receiveShare(intent)" in mainActivity,
        )
    }

    // issue: VT-002
    @Test fun clipboardTagsSensitiveExtraAndUniqueLabel() {
        assertEquals("android.content.extra.IS_SENSITIVE", Clipboard.EXTRA_IS_SENSITIVE_KEY)
        val first = Clipboard.makeClipLabel(token = 1L, timestampMs = 1_000L)
        val second = Clipboard.makeClipLabel(token = 2L, timestampMs = 1_000L)
        val later = Clipboard.makeClipLabel(token = 1L, timestampMs = 2_000L)
        assertTrue(first.startsWith("Kavach Vault"))
        assertNotEquals(first, second)
        assertNotEquals(first, later)
    }

    // issue: VT-002
    @Test fun clipboardClearSkipsNonMatchingClipLabelFromAnotherApp() {
        val mine = Clipboard.makeClipLabel(token = 7L, timestampMs = 5_000L)
        assertTrue(Clipboard.shouldClearClipboard(generationMatches = true, expectedLabel = mine, descriptionAvailable = true, currentLabel = mine))
        assertFalse(Clipboard.shouldClearClipboard(generationMatches = true, expectedLabel = mine, descriptionAvailable = true, currentLabel = "Other App"))
        assertFalse(Clipboard.shouldClearClipboard(generationMatches = true, expectedLabel = mine, descriptionAvailable = true, currentLabel = ""))
        assertFalse(Clipboard.shouldClearClipboard(generationMatches = true, expectedLabel = mine, descriptionAvailable = true, currentLabel = null))
        // When another copy already invalidated the generation, never clear.
        assertFalse(Clipboard.shouldClearClipboard(generationMatches = false, expectedLabel = mine, descriptionAvailable = true, currentLabel = mine))
        assertFalse(Clipboard.shouldClearClipboard(generationMatches = false, expectedLabel = mine, descriptionAvailable = false, currentLabel = null))
        // When description is unavailable (Android background restriction), fall back to generation match.
        assertTrue(Clipboard.shouldClearClipboard(generationMatches = true, expectedLabel = mine, descriptionAvailable = false, currentLabel = null))
    }
}
