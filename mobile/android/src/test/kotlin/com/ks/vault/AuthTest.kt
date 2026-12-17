package com.ks.vault

import com.ks.vault.auth.EarlierPattern
import com.ks.vault.auth.Passwords
import com.ks.vault.auth.movedRecord
import com.ks.vault.data.Search
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthTest {
    @Test fun passwordMinimum() {
        assertFalse(Passwords.longEnough("12345".toCharArray()))
        assertTrue(Passwords.longEnough("123456".toCharArray()))
    }

    /** The text is the shared app lock's format 1; PrefsLockoutStorageTest gives it to the real lock on a device. */
    @Test fun theOldCountBecomesTheSharedLocksText() {
        assertEquals("1;0;12;5000;12", movedRecord(failures = 0, bootCount = 12, uptime = 5_000, secretBoot = 12))
        assertEquals("1;8;12;5000;11", movedRecord(failures = 8, bootCount = 12, uptime = 5_000, secretBoot = 11))
        assertEquals("1;6;-;5000;-", movedRecord(failures = 6, bootCount = null, uptime = 5_000, secretBoot = null))
        assertEquals("1;999999999;-;1;-", movedRecord(failures = Int.MAX_VALUE, bootCount = -1, uptime = 1, secretBoot = -1))
    }

    private fun forms(p: String) = EarlierPattern.formsOf(p.toCharArray()).map { String(it) }

    @Test fun patternsFromEarlierVersionsAreTriedInTheFormsTheyStored() {
        assertEquals(listOf("2369875", "369875"), forms("12369875"))
        assertEquals(listOf("93456"), forms("193456")) // 9 does not lie between 1 and 3
        assertEquals(listOf("2345"), forms("12345"))
        assertEquals(emptyList<String>(), forms("1234")) // under 4 dots was never stored
        assertEquals(emptyList<String>(), forms(""))
    }

    @Test fun searchPattern() {
        assertNull(Search.likePattern("  "))
        assertEquals("%pnr%", Search.likePattern(" pnr "))
        assertEquals("%50\\%\\_off\\\\%", Search.likePattern("50%_off\\"))
    }
}
