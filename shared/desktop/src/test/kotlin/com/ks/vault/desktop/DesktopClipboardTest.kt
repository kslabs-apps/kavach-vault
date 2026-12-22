package com.ks.vault.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopClipboardTest {
    private class FakeClipboard : ClipboardAccess {
        var value: String? = null
        override fun getText(): String? = value
        override fun setText(text: String) {
            value = text
        }
    }

    @Test
    fun clearsCopiedSecretAfterDelay() {
        val fake = FakeClipboard()
        val clipboard = DesktopClipboard(fake, clearAfterMillis = 60)
        clipboard.copySensitive("my-secret")
        assertEquals("my-secret", fake.value)
        Thread.sleep(160)
        assertEquals("", fake.value)
    }

    @Test
    fun doesNotClearNewerUserCopy() {
        val fake = FakeClipboard()
        val clipboard = DesktopClipboard(fake, clearAfterMillis = 60)
        clipboard.copySensitive("my-secret")
        fake.value = "user-copied-later"
        Thread.sleep(160)
        assertEquals("user-copied-later", fake.value)
    }
}
