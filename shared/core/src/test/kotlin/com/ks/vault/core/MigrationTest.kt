@file:OptIn(com.ks.vault.core.json.KsUtilityInternal::class)

package com.ks.vault.core

import com.ks.vault.core.json.Json
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

/** The migration's SQL on a real SQLite, from the schema Room exported before to the one it expects now. */
class MigrationTest {
    private val schemas = File(System.getProperty("vault.schemas"), "com.ks.vault.data.VaultDatabase")

    private fun sqlite(db: File, sql: String): List<String> {
        val process = ProcessBuilder("sqlite3", "-batch", "-bail", db.path).redirectErrorStream(true).start()
        process.outputStream.use { it.write(sql.toByteArray()) }
        val out = process.inputStream.readBytes().decodeToString()
        check(process.waitFor() == 0) { out }
        return out.lines().filter { it.isNotEmpty() }
    }

    private fun entities(version: Int): List<Map<*, *>> {
        val root = Json.parse(File(schemas, "$version.json").readText()) as Map<*, *>
        return ((root["database"] as Map<*, *>)["entities"] as List<*>).map { it as Map<*, *> }
    }

    private fun create(db: File, version: Int) = sqlite(
        db,
        entities(version).flatMap { entity ->
            val indices = (entity["indices"] as List<*>?).orEmpty().map { (it as Map<*, *>)["createSql"] as String }
            (listOf(entity["createSql"] as String) + indices)
                .map { it.replace("\${TABLE_NAME}", entity["tableName"] as String) + ";" }
        }.joinToString("\n"),
    )

    /** What Room checks after a migration: columns, indices and foreign keys, in any column order. */
    private fun shape(db: File, table: String): List<String> =
        sqlite(db, "SELECT name, type, \"notnull\", pk FROM pragma_table_info('$table') ORDER BY name;") +
            sqlite(
                db,
                "SELECT l.name, l.\"unique\", group_concat(i.name) FROM pragma_index_list('$table') l, pragma_index_info(l.name) i " +
                    "GROUP BY l.name ORDER BY l.name;",
            ) +
            sqlite(db, "SELECT \"table\", \"from\", \"to\", on_delete, on_update FROM pragma_foreign_key_list('$table') ORDER BY \"from\";")

    @Test fun version1BecomesVersion2AndKeepsItsRows() {
        val dir = Files.createTempDirectory("migration").toFile()
        val old = File(dir, "old.db")
        create(old, 1)
        sqlite(
            old,
            (1..50).joinToString("\n") {
                "INSERT INTO items (kind,title,notes,pinned,createdAt,updatedAt) VALUES ('NOTE','n$it','text',0,1,2);"
            } + "\nINSERT INTO attachments (itemId,page,name,mime,size,fileName,fileKey,createdAt) VALUES (1,0,'a','image/png',1,'f',x'00',1);",
        )
        sqlite(old, Migrations.V1_TO_2.joinToString("") { "$it;\n" })

        val fresh = File(dir, "new.db")
        create(fresh, 2)
        for (entity in entities(2)) {
            val table = entity["tableName"] as String
            assertEquals(table, shape(fresh, table), shape(old, table))
        }

        val ids = sqlite(old, "SELECT sync_id FROM items UNION ALL SELECT sync_id FROM attachments;")
        assertEquals(51, ids.toSet().size)
        for (id in ids) {
            assertEquals(id, UUID.fromString(id).toString())
            assertEquals(4, UUID.fromString(id).version())
            assertEquals(2, UUID.fromString(id).variant())
        }
        assertEquals(listOf("n1|text|2"), sqlite(old, "SELECT title, notes, updatedAt FROM items WHERE id = 1;"))

        // INSERT OR IGNORE: a change that arrives twice is one row.
        val op = "INSERT OR IGNORE INTO ops (op_id,sync_id,type,at) VALUES ('op','s','PUT',1);"
        assertEquals(listOf("1"), sqlite(old, "$op\n$op\nSELECT COUNT(*) FROM ops;"))
        dir.deleteRecursively()
    }
}
