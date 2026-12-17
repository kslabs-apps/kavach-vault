package com.ks.vault

import com.ks.vault.documents.ShareTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A DEV build is another app than the released one; the released one keeps every id it is found by. */
class DevVariantTest {
    private fun text(path: String) = File(path).readText()

    @Test fun `a test build never has the id of the released app`() {
        assertEquals("com.ks.vault.dev", BuildConfig.APPLICATION_ID)
        assertEquals("com.ks.vault.dev.share", ShareTokens.AUTHORITY)
    }

    @Test fun `the released app keeps its id`() {
        val build = text("build.gradle.kts")
        assertTrue("applicationId = \"com.ks.vault\"" in build)
        assertTrue("if (devVariant) dev()" in build)
    }

    @Test fun `the manifest names no id that two installed builds would share`() {
        val manifest = text("src/main/AndroidManifest.xml")
        assertTrue("android:authorities=\"\${applicationId}.share\"" in manifest)
        assertFalse(Regex("android:(authorities|process|sharedUserId|taskAffinity)=\"com\\.").containsMatchIn(manifest))
    }

    @Test fun `the shortcut opens the app it belongs to and is otherwise the same`() {
        fun shortcut(set: String) = text("src/$set/res/xml/shortcuts.xml").substringAfter("<shortcuts")
        val released = shortcut("main")
        assertTrue("android:targetPackage=\"com.ks.vault\"" in released)
        assertEquals(released.replace("targetPackage=\"com.ks.vault\"", "targetPackage=\"com.ks.vault.dev\""), shortcut("dev"))
    }
}
