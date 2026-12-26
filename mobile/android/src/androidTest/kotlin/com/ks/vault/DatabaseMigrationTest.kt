package com.ks.vault

import androidx.test.platform.app.InstrumentationRegistry
import com.ks.vault.data.VaultDatabase
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.util.UUID

/** A version 1 SQLCipher vault, opened by this version: Room runs the migration and accepts the result. */
class DatabaseMigrationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "migration-test.db"
    private val key = ByteArray(32) { it.toByte() }

    @After fun remove() {
        context.deleteDatabase(name)
    }

    @Test fun aVersion1VaultOpensAndKeepsItsEntries() = runBlocking<Unit> {
        System.loadLibrary("sqlcipher")
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name).also { it.parentFile!!.mkdirs() }
        val passphrase = "x'${key.joinToString("") { "%02x".format(it) }}'"
        SQLiteDatabase.openOrCreateDatabase(file, passphrase, null, null).use { db ->
            VERSION_1.forEach(db::execSQL)
            repeat(2) { db.execSQL("INSERT INTO items (kind,title,notes,pinned,createdAt,updatedAt) VALUES ('NOTE','n$it','',0,1,2)") }
            db.version = 1
        }
        val vault = VaultDatabase.open(context, key, name)
        try {
            val items = vault.dao().allItems()
            assertEquals(listOf("n0", "n1"), items.map { it.title })
            assertNotEquals(items[0].syncId, items[1].syncId)
            UUID.fromString(items[0].syncId)
        } finally {
            vault.close()
        }
    }

    private companion object {
        /** The schema of version 1 (schemas/…/1.json). */
        val VERSION_1 = listOf(
            "CREATE TABLE IF NOT EXISTS `items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, `notes` TEXT NOT NULL, `pinned` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `idType` TEXT, `idNumber` TEXT, `idName` TEXT, `idIssued` INTEGER, `idExpires` INTEGER, `ticketType` TEXT, `fromPlace` TEXT, `toPlace` TEXT, `travelDate` INTEGER, `travelTime` TEXT, `bookingRef` TEXT, `seat` TEXT)",
            "CREATE INDEX IF NOT EXISTS `index_items_kind` ON `items` (`kind`)",
            "CREATE INDEX IF NOT EXISTS `index_items_updatedAt` ON `items` (`updatedAt`)",
            "CREATE TABLE IF NOT EXISTS `attachments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `itemId` INTEGER NOT NULL, `parentId` INTEGER, `page` INTEGER NOT NULL, `name` TEXT NOT NULL, `mime` TEXT NOT NULL, `size` INTEGER NOT NULL, `fileName` TEXT NOT NULL, `fileKey` BLOB NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`itemId`) REFERENCES `items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`parentId`) REFERENCES `attachments`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_attachments_itemId` ON `attachments` (`itemId`)",
            "CREATE INDEX IF NOT EXISTS `index_attachments_parentId` ON `attachments` (`parentId`)",
        )
    }
}
