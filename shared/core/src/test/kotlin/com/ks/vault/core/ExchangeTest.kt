package com.ks.vault.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExchangeTest {
    private val records = listOf(
        VaultRecord(
            "LOGIN", "Bank", notes = "line 1\nline \"2\", हिंदी", site = "https://bank.example/login", username = "asha",
            password = "=1+2,\"x\"", syncId = "s1", createdAt = 5, updatedAt = 6,
        ),
        VaultRecord("ID_CARD", "PAN", idType = "PAN", idNumber = "ABCDE1234F", idExpires = 20_000, pinned = true, syncId = "s2"),
        VaultRecord("TICKET", "-5 offer", ticketType = "TRAIN", fromPlace = "+91", toPlace = "'=quoted", travelDate = 20_100, seat = "@B4", syncId = "s3"),
        VaultRecord("NOTE", "'plain apostrophe", notes = "\tindented", syncId = "s4"),
    )

    @Test fun csvComesBackAsItWentOut() {
        assertEquals(records.map { it.copy(createdAt = 0, updatedAt = 0) }, Exchange.read(Exchange.toCsv(records)))
    }

    @Test fun jsonComesBackAsItWentOut() {
        assertEquals(records, Exchange.read(Exchange.toJson(records)))
    }

    @Test fun noCsvCellStartsAFormula() {
        val cells = Csv.read(Exchange.toCsv(records)).flatten()
        assertTrue(cells.none { it.isNotEmpty() && it[0] in "=+-@\t\r" })
        for (cell in listOf("=a", "'=a", "''+a", "'a", "a=b", "")) assertEquals(cell, Csv.unguard(Csv.guard(cell)))
    }

    @Test fun aBrowsersPasswordFileBecomesLogins() {
        val read = Exchange.read("\uFEFFname,url,username,password,note\r\nMail,https://mail.example,me@example.com,'=keep,hi\r\n,,,,\r\n")
        assertEquals(
            listOf(VaultRecord("LOGIN", "Mail", "hi", "https://mail.example", "me@example.com", "'=keep")),
            read,
        )
    }

    @Test fun unreadableValuesAreKeptInTheNotes() {
        val read = Exchange.read("kind,title,idExpires,idType\nID_CARD,Card,31/12/2030,Ration card\n").single()
        assertEquals("OTHER", read.idType)
        assertEquals("idType: Ration card\nidExpires: 31/12/2030", read.notes)
    }

    @Test(expected = ImportException::class) fun anotherJsonIsRefused() {
        Exchange.read("{\"app\":\"other\",\"items\":[]}")
    }

    @Test(expected = ImportException::class) fun aCutCsvIsRefused() {
        Exchange.read("title,password\n\"open,1")
    }
}
