package com.ks.vault.desktop

import com.ks.vault.core.Exchange
import com.ks.vault.core.ImportCounts
import com.ks.vault.core.VaultRecord
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultStoreTest {
    private val dir = Files.createTempDirectory("vault-store")
    private val file = dir.resolve("data.db")
    private val key = ByteArray(32) { 11 }
    private var clock = 1_000L
    private fun open() = VaultStore(RecordDatabase(file, AesGcmRecordCipher(key))) { clock++ }

    @Test
    fun loginCrudHistorySearchExcludesPasswordAndZeroPlaintextOnDisk() {
        open().use { store ->
            val created = store.save(
                VaultRecord(
                    kind = VaultRecord.LOGIN,
                    title = "Mail",
                    site = "https://www.mail.example/login",
                    username = "asha",
                    password = "SUPER-SECRET-OLD-PASS",
                    notes = "personal inbox",
                ),
            )
            assertTrue(created.syncId.isNotEmpty())
            assertEquals(listOf(created.syncId), store.search("mail.example").map { it.syncId })
            assertEquals(listOf(created.syncId), store.search("asha").map { it.syncId })
            // Search must NEVER match passwords.
            assertTrue(store.search("SUPER-SECRET").isEmpty())

            // Updating the password archives the previous one in earlier passwords.
            val updated = store.save(created.copy(password = "SUPER-SECRET-NEW-PASS"))
            assertEquals(listOf("SUPER-SECRET-OLD-PASS"), store.historyOf(updated.syncId).map { it.password })
            assertTrue(store.search("NEW-PASS").isEmpty())

            // Layer 3 manual-entry duplicate login detection normalizes site/www/path.
            val dup = store.findDuplicateLogin(
                VaultRecord(kind = VaultRecord.LOGIN, title = "Mail 2", site = "mail.example", username = "ASHA"),
            )
            assertNotNull(dup)
            assertEquals(updated.syncId, dup?.syncId)

            // Verify raw SQLite bytes contain zero plaintext sensitive strings.
            val markers = listOf("mail.example", "asha", "SUPER-SECRET-OLD-PASS", "SUPER-SECRET-NEW-PASS", "personal inbox")
            for (each in Files.list(dir).use { it.toList() }.filter { Files.isRegularFile(it) }) {
                val raw = Files.readAllBytes(each)
                for (marker in markers) {
                    assertFalse("Leaked $marker in ${each.fileName}", raw.containsBytes(marker.toByteArray(Charsets.UTF_8)))
                }
            }
        }
    }

    @Test
    fun dedupImportAndCsvJsonRoundTrip() {
        open().use { store ->
            store.save(VaultRecord(kind = "NOTE", title = "Passport note", notes = "kept"))
            store.save(
                VaultRecord(
                    kind = VaultRecord.LOGIN,
                    title = "Bank",
                    site = "bank.example",
                    username = "sumit",
                    password = "old-bank-password",
                ),
            )
            val incoming = listOf(
                VaultRecord(kind = "NOTE", title = "Passport note", notes = "kept"),
                VaultRecord(kind = VaultRecord.LOGIN, title = "Bank", site = "https://www.bank.example/in", username = "sumit", password = "new-bank-password"),
                VaultRecord(kind = "ID_CARD", title = "PAN", idType = "PAN", idNumber = "ABCDE1234F"),
            )
            assertEquals(ImportCounts(new = 1, duplicates = 1, conflicts = 1), store.previewImport(incoming))
            assertEquals(ImportCounts(new = 1, duplicates = 1, conflicts = 1), store.importRecords(incoming, updateExisting = true))
            val bank = store.search("bank.example").single()
            assertEquals("new-bank-password", bank.password)
            assertEquals(listOf("old-bank-password"), store.historyOf(bank.syncId).map { it.password })

            // Re-importing exported CSV and JSON adds zero entries.
            val csv = store.exportCsv()
            val json = store.exportJson()
            assertEquals(0, store.previewImport(Exchange.read(csv)).new)
            assertEquals(0, store.previewImport(Exchange.read(json)).new)
        }
    }

    @Test
    fun ksvaultBackupRoundTripAndWrongPassword() = runBlocking {
        val backupBytes = open().use { store ->
            val login = store.save(
                VaultRecord(kind = VaultRecord.LOGIN, title = "Git", site = "git.example", username = "dev", password = "pw1"),
            )
            store.save(login.copy(password = "pw2"))
            store.save(VaultRecord(kind = "NOTE", title = "हिंदी नोट", notes = "सुरक्षित"))
            ByteArrayOutputStream().also {
                VaultBackup.write(it, store.exportBackupData(), "strong-pass".toCharArray(), iterations = 210_000)
            }.toByteArray()
        }
        assertFalse(backupBytes.containsBytes("pw2".toByteArray(Charsets.UTF_8)))
        assertFalse(backupBytes.containsBytes("git.example".toByteArray(Charsets.UTF_8)))
        val wrongFailed = try {
            VaultBackup.read(ByteArrayInputStream(backupBytes), "wrong-pass".toCharArray())
            false
        } catch (_: WrongBackupPasswordException) {
            true
        }
        assertTrue(wrongFailed)
        val restored = VaultBackup.read(ByteArrayInputStream(backupBytes), "strong-pass".toCharArray())
        assertEquals(2, restored.records.size)
        val login = restored.records.first { it.kind == VaultRecord.LOGIN }
        assertEquals("pw2", login.password)
        assertEquals(listOf("pw1"), restored.historyBySyncId[login.syncId]?.map { it.password })
    }

    private fun ByteArray.containsBytes(needle: ByteArray): Boolean {
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }
}
