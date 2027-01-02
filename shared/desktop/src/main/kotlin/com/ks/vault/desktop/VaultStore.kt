package com.ks.vault.desktop

import com.ks.vault.core.DedupPlanner
import com.ks.vault.core.Decision
import com.ks.vault.core.Exchange
import com.ks.vault.core.ImportCounts
import com.ks.vault.core.VaultRecord
import com.ks.vault.core.loginKey
import com.ks.vault.core.newId

/** One earlier password kept when a Login entry's password changes. */
data class EarlierPassword(val syncId: String, val password: String, val changedAt: Long)

/**
 * Desktop vault storage on top of [RecordDatabase]. Every entry is serialized as JSON and sealed with
 * AES-256-GCM before SQLite sees it; password history is stored sealed alongside its entry under the
 * same random `sync_id` so neither record kinds nor secrets ever touch disk in the clear.
 */
class VaultStore(
    private val db: RecordDatabase,
    private val now: () -> Long = System::currentTimeMillis,
) : AutoCloseable {

    private data class StoredEntry(val record: VaultRecord, val history: List<EarlierPassword>)

    fun list(): List<VaultRecord> = loadAll().values
        .map { it.record }
        .sortedWith(compareByDescending<VaultRecord> { it.pinned }.thenByDescending { it.updatedAt }.thenBy { it.title.lowercase() })

    fun get(syncId: String): VaultRecord? = loadAll()[syncId]?.record

    fun historyOf(syncId: String): List<EarlierPassword> = loadAll()[syncId]?.history.orEmpty()
        .sortedByDescending { it.changedAt }

    /**
     * Searches visible fields (title, notes, site, username, ID and ticket fields).
     * Never searches passwords.
     */
    fun search(query: String, kind: String? = null): List<VaultRecord> {
        val q = query.trim().lowercase()
        return list().filter { r ->
            (kind == null || r.kind == kind) && (q.isEmpty() || matchesQuery(r, q))
        }
    }

    /** Layer 3 check for manual entry: returns an existing Login for the same site and username. */
    fun findDuplicateLogin(record: VaultRecord, excludeSyncId: String? = null): VaultRecord? {
        val key = loginKey(record) ?: return null
        return list().firstOrNull { it.syncId != excludeSyncId && loginKey(it) == key }
    }

    /**
     * Inserts or updates [record]. When a Login's password changes, the previous password is kept in
     * earlier passwords so an update never loses a secret.
     */
    fun save(record: VaultRecord, existingHistory: List<EarlierPassword>? = null): VaultRecord {
        val ts = now()
        val existing = record.syncId.takeIf { it.isNotEmpty() }?.let { loadAll()[it] }
        val syncId = record.syncId.ifEmpty { newId() }
        val history = (existingHistory ?: existing?.history.orEmpty()).toMutableList()
        if (existing != null && record.kind == VaultRecord.LOGIN && existing.record.kind == VaultRecord.LOGIN) {
            val oldPw = existing.record.password.orEmpty()
            val newPw = record.password.orEmpty()
            if (oldPw.isNotEmpty() && oldPw != newPw) {
                history += EarlierPassword(newId(), oldPw, ts)
            }
        }
        val stored = record.copy(
            syncId = syncId,
            createdAt = if (existing != null) existing.record.createdAt else record.createdAt.takeIf { it > 0 } ?: ts,
            updatedAt = ts,
        )
        db.put(syncId, newId(), encodeEntry(StoredEntry(stored, history)), ts)
        return stored
    }

    fun delete(syncId: String) {
        db.delete(syncId, newId(), now())
    }

    /** Layer 2 preview: counts what an import would add, skip, or mark as a login conflict. */
    fun previewImport(incoming: List<VaultRecord>): ImportCounts {
        val planner = DedupPlanner(list())
        var counts = ImportCounts()
        for (record in incoming) {
            counts = counts.plus(planner.add(record))
        }
        return counts
    }

    /**
     * Layer 2 import using [DedupPlanner]: adds new records, skips duplicates, and for login
     * conflicts updates the existing entry (archiving the old password) only when [updateExisting].
     */
    fun importRecords(incoming: List<VaultRecord>, updateExisting: Boolean): ImportCounts {
        val current = list().toMutableList()
        val planner = DedupPlanner(current)
        var counts = ImportCounts()
        for (record in incoming) {
            when (val decision = planner.add(record)) {
                Decision.New -> {
                    val saved = save(record.copy(syncId = record.syncId.ifEmpty { newId() }))
                    current += saved
                    counts = counts.plus(decision)
                }
                is Decision.Duplicate -> counts = counts.plus(decision)
                is Decision.Conflict -> {
                    counts = counts.plus(decision)
                    if (updateExisting) {
                        val old = current[decision.target]
                        val newPw = record.password.orEmpty()
                        val updated = save(old.copy(password = newPw))
                        current[decision.target] = updated
                        planner.updated(decision.target, newPw)
                    }
                }
            }
        }
        return counts
    }

    /** Restores records and earlier passwords from a `.ksvault` backup (adds using dedup rules, or replaces all atomically). */
    fun restoreBackup(backup: VaultBackupData, replace: Boolean, updateExisting: Boolean = false): ImportCounts {
        if (replace) {
            val planner = DedupPlanner(emptyList())
            val planned = mutableListOf<VaultRecord>()
            var counts = ImportCounts()
            for (record in backup.records) {
                val decision = planner.add(record)
                counts = counts.plus(decision)
                when (decision) {
                    Decision.New -> {
                        val ts = now()
                        planned += record.copy(
                            syncId = record.syncId.ifEmpty { newId() },
                            createdAt = record.createdAt.takeIf { it > 0 } ?: ts,
                            updatedAt = ts,
                        )
                    }
                    is Decision.Duplicate -> Unit
                    is Decision.Conflict -> if (updateExisting) {
                        val ts = now()
                        val old = planned[decision.target]
                        val newPw = record.password.orEmpty()
                        planned[decision.target] = old.copy(password = newPw, updatedAt = ts)
                        planner.updated(decision.target, newPw)
                    }
                }
            }
            val prepared = planned.map { rec ->
                val history = backup.historyBySyncId[rec.syncId].orEmpty()
                    .distinctBy { it.syncId.ifEmpty { null } ?: it }
                    .map { if (it.syncId.isEmpty()) it.copy(syncId = newId()) else it }
                Triple(rec.syncId, newId(), encodeEntry(StoredEntry(rec, history)))
            }
            db.replaceAll(prepared, now())
            return counts
        }
        val counts = importRecords(backup.records, updateExisting)
        // Attach any earlier passwords from the backup whose parent sync_id is present.
        val all = loadAll()
        val bySyncId = backup.historyBySyncId
        for ((syncId, incomingHistory) in bySyncId) {
            val entry = all[syncId] ?: continue
            val knownIds = entry.history.map { it.syncId }.toSet()
            val merged = entry.history + incomingHistory.filter { it.syncId.isEmpty() || it.syncId !in knownIds }
                .map { if (it.syncId.isEmpty()) it.copy(syncId = newId()) else it }
            if (merged.size != entry.history.size) {
                db.put(syncId, newId(), encodeEntry(entry.copy(history = merged)), now())
            }
        }
        return counts
    }

    fun exportBackupData(): VaultBackupData {
        val entries = loadAll().values.toList()
        return VaultBackupData(
            records = entries.map { it.record },
            historyBySyncId = entries.associate { it.record.syncId to it.history }.filterValues { it.isNotEmpty() },
        )
    }

    fun exportCsv(): String = Exchange.toCsv(list())

    fun exportJson(): String = Exchange.toJson(list())

    override fun close() = db.close()

    private fun loadAll(): Map<String, StoredEntry> = db.all().mapValues { (syncId, bytes) ->
        decodeEntry(syncId, bytes)
    }

    private fun matchesQuery(r: VaultRecord, q: String): Boolean = listOfNotNull(
        r.title, r.notes, r.site, r.username,
        r.idType, r.idNumber, r.idName,
        r.ticketType, r.fromPlace, r.toPlace, r.bookingRef, r.seat,
    ).any { it.lowercase().contains(q) }

    private fun encodeEntry(entry: StoredEntry): ByteArray {
        val recordJson = Exchange.toJson(listOf(entry.record))
        val historyLines = entry.history.joinToString("\n") { h ->
            "${h.syncId}\t${h.changedAt}\t${java.util.Base64.getEncoder().encodeToString(h.password.toByteArray())}"
        }
        val payload = if (historyLines.isEmpty()) recordJson else "$recordJson$HISTORY_MARKER$historyLines"
        return payload.toByteArray(Charsets.UTF_8)
    }

    private fun decodeEntry(syncId: String, bytes: ByteArray): StoredEntry {
        val text = bytes.toString(Charsets.UTF_8)
        val markerAt = text.indexOf(HISTORY_MARKER)
        val jsonPart = if (markerAt >= 0) text.substring(0, markerAt) else text
        val record = Exchange.fromJson(jsonPart).single().copy(syncId = syncId)
        val history = if (markerAt < 0) {
            emptyList()
        } else {
            text.substring(markerAt + HISTORY_MARKER.length).lineSequence()
                .filter { it.isNotBlank() }
                .map { line ->
                    val parts = line.split('\t', limit = 3)
                    EarlierPassword(
                        syncId = parts[0],
                        changedAt = parts[1].toLong(),
                        password = java.util.Base64.getDecoder().decode(parts[2]).toString(Charsets.UTF_8),
                    )
                }.toList()
        }
        return StoredEntry(record, history)
    }

    private companion object {
        const val HISTORY_MARKER = "\n---KS-VAULT-HISTORY---\n"
    }
}
