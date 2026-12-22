package com.ks.vault.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DedupTest {
    private val login = VaultRecord("LOGIN", "Mail", site = "https://www.Mail.example/in", username = "Me", password = "old", syncId = "a")

    @Test fun aCopyIsSkippedAndAChangedPasswordIsAsked() {
        val plan = DedupPlanner(listOf(login))
        assertEquals(Decision.Duplicate(0), plan.add(login))
        assertEquals(Decision.Duplicate(0), plan.add(login.copy(syncId = "", title = "Other name")))
        assertEquals(Decision.Conflict(0), plan.add(login.copy(syncId = "", site = "mail.example", username = "me ", password = "new")))
        assertEquals(Decision.Duplicate(0), plan.add(login.copy(syncId = "", password = null)))
        plan.updated(0, "new")
        assertEquals(Decision.Duplicate(0), plan.add(login.copy(syncId = "", password = "new")))
    }

    @Test fun twoCopiesInOneFileAreOneEntry() {
        val plan = DedupPlanner(emptyList())
        val note = VaultRecord("NOTE", "Codes", notes = "a\r\nb")
        assertEquals(Decision.New, plan.add(note))
        assertEquals(Decision.Duplicate(0), plan.add(note.copy(notes = "a\nb ")))
        assertEquals(Decision.New, plan.add(note.copy(notes = "c")))
    }

    @Test fun theSameRecordEditedSinceIsKept() {
        val note = VaultRecord("NOTE", "Codes", notes = "new text", syncId = "n")
        assertEquals(Decision.Duplicate(0), DedupPlanner(listOf(note)).add(note.copy(notes = "old text")))
    }

    @Test fun otherAccountsOnASiteStaySeparate() {
        val plan = DedupPlanner(listOf(login))
        assertEquals(Decision.New, plan.add(login.copy(syncId = "", username = "you")))
    }

    @Test fun countsAndSaveLock() {
        val counts = listOf(Decision.New, Decision.Duplicate(0), Decision.Conflict(0), Decision.New)
            .fold(ImportCounts()) { c, d -> c.plus(d) }
        assertEquals(ImportCounts(new = 2, duplicates = 1, conflicts = 1), counts)
        val lock = SaveLock()
        assertTrue(lock.tryLock())
        assertFalse(lock.tryLock())
        lock.release()
        assertTrue(lock.tryLock())
    }
}
