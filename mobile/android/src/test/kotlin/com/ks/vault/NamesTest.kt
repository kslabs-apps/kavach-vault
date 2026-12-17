package com.ks.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The app is called Kavach Vault; everything an installed copy, its vault and its files are found by keeps the
 * name it began with (specs/overview.md, "Names"), so the new version installs over KS Vault and opens its vault.
 */
class NamesTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "ks-suite.json").exists() }
    private fun text(path: String) = File(root, path).readText()
    private fun assertHas(part: String, path: String) = assertTrue("$path: $part", part in text(path))

    @Test fun `people see the new name`() {
        assertHas("\"app.name\": \"Kavach Vault\"", "$APP/src/main/lang/en.json")
        assertHas("\"app.name\": \"कवच वॉल्ट\"", "$APP/src/main/lang/hi.json")
        assertHas("[\"appLabel\"] = \"Kavach Vault DEV\"", "$APP/build.gradle.kts")
        assertHas("\"name\": \"Kavach Vault\"", "ks-suite.json")
        assertHas("\n      display-name: Kavach Vault\n", ".github/workflows/release.yml")
        val shown = listOf("$APP/src/main/lang", "$APP/play/listing").flatMap { dir ->
            File(root, dir).walkTopDown().filter { it.extension == "json" || it.extension == "txt" }
        }
        assertTrue("the language files and the store texts are read: ${shown.size}", shown.size >= 8)
        for (file in shown + File(root, "PRIVACY.md")) assertFalse("$file still has the old name", "KS Vault" in file.readText())
        assertEquals("Kavach Vault", text("$APP/play/listing/en-US/title.txt").trim())
        assertEquals("कवच वॉल्ट", text("$APP/play/listing/hi-IN/title.txt").trim())
    }

    @Test fun `an installed copy keeps its vault and is updated by the new version`() {
        assertHas("applicationId = \"com.ks.vault\"", "$APP/build.gradle.kts")
        val code = "$APP/src/main/kotlin/com/ks/vault"
        assertHas("ALIAS = \"ks_vault_outer_v1\"", "$code/crypto/KeystoreWrapper.kt")
        assertHas("\"KS-Vault-", "$code/settings/BackupScreens.kt")
        assertHas("MAGIC = \"KSVB\"", "$code/backup/BackupFormat.kt")
        assertHas("\n      app-name: ks-vault\n", ".github/workflows/release.yml")
        assertHas("\n      renamed-from: \"KS Vault\"", ".github/workflows/release.yml")
    }

    private companion object {
        const val APP = "mobile/android"
    }
}
