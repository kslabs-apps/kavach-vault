@file:OptIn(com.ks.vault.core.json.KsUtilityInternal::class)

package com.ks.vault.core

import com.ks.vault.core.json.Json

/**
 * What a backup holds beyond what version 1.6.0 knows: sync ids, logins and earlier passwords, as
 * one JSON document (specs/backup.md). Only ever add keys: a reader ignores the ones it does not know.
 */
data class BackupExtras(
    /** Item id in the file to its permanent id. */
    val itemIds: Map<Long, String> = emptyMap(),
    val logins: Map<Long, Login> = emptyMap(),
    val attachmentIds: Map<Long, String> = emptyMap(),
    val history: List<Earlier> = emptyList(),
) {
    data class Login(val site: String?, val username: String?, val password: String?, val notes: String)

    data class Earlier(val itemId: Long, val syncId: String, val password: String, val changedAt: Long)

    fun encode(): String = json(
        mapOf(
            "items" to itemIds.map { (id, syncId) ->
                val login = logins[id]
                mapOf(
                    "id" to id, "syncId" to syncId,
                    "login" to login?.let {
                        mapOf("site" to it.site, "username" to it.username, "password" to it.password, "notes" to it.notes)
                    },
                )
            },
            "attachments" to attachmentIds.map { (id, syncId) -> mapOf("id" to id, "syncId" to syncId) },
            "history" to history.map {
                mapOf("itemId" to it.itemId, "syncId" to it.syncId, "password" to it.password, "changedAt" to it.changedAt)
            },
        ),
    )

    private fun json(value: Any?): String = when (value) {
        null -> "null"
        is Number -> value.toString()
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { json(it.key.toString()) + ":" + json(it.value) }
        is List<*> -> value.joinToString(",", "[", "]") { json(it) }
        else -> buildString {
            append('"')
            for (c in value.toString()) {
                if (c == '"' || c == '\\') append('\\').append(c) else if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
            append('"')
        }
    }

    companion object {
        /** Throws [ImportException] for a document that is not this. */
        fun decode(text: String): BackupExtras {
            val root = runCatching { Json.parse(text) as Map<*, *> }.getOrElse { throw ImportException("Bad backup extras") }
            fun list(key: String) = (root[key] as? List<*>).orEmpty().map { it as Map<*, *> }
            fun Map<*, *>.text(key: String) = this[key] as? String
            fun Map<*, *>.long(key: String) =
                (this[key] as? Json.JsonNumber)?.text?.toLongOrNull() ?: throw ImportException("Bad backup extras")
            val items = list("items")
            return BackupExtras(
                itemIds = items.associate { it.long("id") to it.text("syncId").orEmpty() },
                logins = items.mapNotNull { item ->
                    (item["login"] as? Map<*, *>)?.let {
                        item.long("id") to Login(it.text("site"), it.text("username"), it.text("password"), it.text("notes").orEmpty())
                    }
                }.toMap(),
                attachmentIds = list("attachments").associate { it.long("id") to it.text("syncId").orEmpty() },
                history = list("history").map {
                    Earlier(it.long("itemId"), it.text("syncId").orEmpty(), it.text("password").orEmpty(), it.long("changedAt"))
                },
            )
        }
    }
}
