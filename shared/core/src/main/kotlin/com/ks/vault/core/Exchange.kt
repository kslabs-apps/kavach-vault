@file:OptIn(com.ks.vault.core.json.KsUtilityInternal::class)

package com.ks.vault.core

import com.ks.vault.core.json.Json
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** The file is not one this app can read. */
class ImportException(message: String) : Exception(message)

/**
 * The plain CSV and JSON files (specs/import-export.md). They hold passwords unencrypted and no
 * attachments or earlier passwords; the encrypted backup stays the full copy.
 */
object Exchange {
    private const val APP = "kavach-vault"

    private class Column(val name: String, val get: (VaultRecord) -> String?)

    private val columns = listOf(
        Column("kind") { it.kind },
        Column("title") { it.title },
        Column("site") { it.site },
        Column("username") { it.username },
        Column("password") { it.password },
        Column("notes") { it.notes },
        Column("idType") { it.idType },
        Column("idNumber") { it.idNumber },
        Column("idName") { it.idName },
        Column("idIssued") { it.idIssued?.let(::day) },
        Column("idExpires") { it.idExpires?.let(::day) },
        Column("ticketType") { it.ticketType },
        Column("from") { it.fromPlace },
        Column("to") { it.toPlace },
        Column("travelDate") { it.travelDate?.let(::day) },
        Column("travelTime") { it.travelTime },
        Column("bookingRef") { it.bookingRef },
        Column("seat") { it.seat },
        Column("pinned") { if (it.pinned) "true" else null },
        Column("sync_id") { it.syncId },
    )

    /** Headers other password managers and browsers write, by our name. */
    private val aliases = mapOf(
        "title" to listOf("name"),
        "site" to listOf("url", "website", "login_uri", "web site"),
        "username" to listOf("login_username", "user name", "login"),
        "password" to listOf("login_password"),
        "notes" to listOf("note", "extra", "comments"),
    )

    private fun day(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).toString()

    fun toCsv(records: List<VaultRecord>): String = Csv.write(
        listOf(columns.map { it.name }) + records.map { r -> columns.map { Csv.guard(it.get(r).orEmpty()) } },
    )

    fun toJson(records: List<VaultRecord>): String = buildString {
        append("{\"app\":\"").append(APP).append("\",\"version\":1,\"items\":[")
        records.forEachIndexed { i, r ->
            if (i > 0) append(',')
            append("\n{")
            val fields = columns.mapNotNull { c -> c.get(r)?.takeIf { it.isNotEmpty() }?.let { c.name to it } } +
                listOf("createdAt" to r.createdAt.toString(), "updatedAt" to r.updatedAt.toString())
            fields.joinTo(this, ",") { (k, v) -> "${quote(k)}:${quote(v)}" }
            append('}')
        }
        append("\n]}\n")
    }

    private fun quote(s: String): String = buildString {
        append('"')
        for (c in s) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    /** Reads either format, told apart by the first character. */
    fun read(text: String): List<VaultRecord> =
        if (text.removePrefix("\uFEFF").trimStart().startsWith("{")) fromJson(text) else fromCsv(text)

    fun fromJson(text: String): List<VaultRecord> {
        val root = Json.parse(text.removePrefix("\uFEFF")) as? Map<*, *> ?: throw ImportException("Not JSON")
        if (root["app"] != APP) throw ImportException("Not a Kavach Vault export")
        val items = root["items"] as? List<*> ?: throw ImportException("No items")
        return items.mapNotNull { entry ->
            val map = entry as? Map<*, *> ?: throw ImportException("Bad item")
            record { name ->
                when (val v = map[name]) {
                    is String -> v
                    is Json.JsonNumber -> v.text
                    is Boolean -> v.toString()
                    else -> null
                }
            }
        }
    }

    fun fromCsv(text: String): List<VaultRecord> {
        val rows = Csv.read(text)
        if (rows.isEmpty()) throw ImportException("The file is empty")
        val header = rows.first().map { it.trim().lowercase() }
        val ours = "kind" in header && "sync_id" in header
        val index = columns.mapNotNull { c ->
            val names = listOf(c.name.lowercase()) + aliases[c.name].orEmpty()
            val at = names.firstNotNullOfOrNull { n -> header.indexOf(n).takeIf { it >= 0 } }
            at?.let { c.name to it }
        }.toMap()
        if ("title" !in index && "site" !in index && "password" !in index) throw ImportException("No known column")
        return rows.drop(1).mapNotNull { row ->
            record { name ->
                val cell = index[name]?.let(row::getOrNull)
                if (ours) cell?.let(Csv::unguard) else cell
            }
        }
    }

    /** One record from named texts; null for an empty row. A value that cannot be read is kept in the notes. */
    private fun record(value: (String) -> String?): VaultRecord? {
        fun get(name: String) = value(name)?.takeIf { it.isNotBlank() }
        val unread = mutableListOf<String>()
        fun date(name: String): Long? = get(name)?.let {
            try {
                LocalDate.parse(it.trim()).toEpochDay()
            } catch (_: DateTimeParseException) {
                unread += "$name: $it"
                null
            }
        }
        fun choice(name: String, choices: List<String>): String? = get(name)?.let { raw ->
            raw.trim().uppercase().replace(' ', '_').takeIf { it in choices } ?: "OTHER".also { unread += "$name: $raw" }
        }

        val site = get("site")
        val username = get("username")
        val password = get("password")
        val kind = get("kind")?.trim()?.uppercase()?.takeIf { it in VaultRecord.KINDS }
            ?: if (site != null || username != null || password != null) VaultRecord.LOGIN else "NOTE"
        val idType = choice("idType", VaultRecord.ID_TYPES)
        val ticketType = choice("ticketType", VaultRecord.TICKET_TYPES)
        val idIssued = date("idIssued")
        val idExpires = date("idExpires")
        val travelDate = date("travelDate")
        val notes = (listOfNotNull(get("notes")) + unread).joinToString("\n")
        val title = get("title")
        if (title == null && site == null && username == null && password == null && notes.isEmpty() &&
            get("idNumber") == null && get("bookingRef") == null
        ) {
            return null
        }
        return VaultRecord(
            kind = kind,
            title = title ?: siteKey(site).ifEmpty { username ?: notes.lineSequence().first().take(60).ifBlank { kind.lowercase() } },
            notes = notes,
            site = site,
            username = username,
            password = password,
            idType = idType,
            idNumber = get("idNumber"),
            idName = get("idName"),
            idIssued = idIssued,
            idExpires = idExpires,
            ticketType = ticketType,
            fromPlace = get("from"),
            toPlace = get("to"),
            travelDate = travelDate,
            travelTime = get("travelTime"),
            bookingRef = get("bookingRef"),
            seat = get("seat"),
            pinned = get("pinned") == "true",
            syncId = get("sync_id")?.trim().orEmpty(),
            createdAt = get("createdAt")?.toLongOrNull() ?: 0,
            updatedAt = get("updatedAt")?.toLongOrNull() ?: 0,
        )
    }
}
