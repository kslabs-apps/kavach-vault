package com.ks.vault.data

import androidx.room.withTransaction
import com.ks.vault.backup.BackupAttachment
import com.ks.vault.backup.BackupReader
import com.ks.vault.backup.BackupWriter
import com.ks.vault.core.BackupExtras
import com.ks.vault.core.Decision
import com.ks.vault.core.DedupPlanner
import com.ks.vault.core.ImportCounts
import com.ks.vault.core.OpType
import com.ks.vault.core.VaultRecord
import com.ks.vault.core.loginKey
import com.ks.vault.core.newId
import com.ks.vault.crypto.FileCipher
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Everything the screens read and change in an unlocked vault. */
class VaultRepository(private val db: VaultDatabase, private val files: FileCipher, private val now: () -> Long = System::currentTimeMillis) {
    private val dao = db.dao()

    fun items(kind: ItemKind?, query: String): Flow<List<Item>> = dao.items(kind, Search.likePattern(query))

    fun item(id: Long): Flow<Item?> = dao.item(id)

    fun attachments(itemId: Long): Flow<List<Attachment>> = dao.attachments(itemId)

    /** Saves a new item (id 0) or changes an existing one. Returns its id. */
    suspend fun save(item: Item): Long = db.withTransaction {
        val t = now()
        if (item.id == 0L) {
            val id = dao.insert(item.copy(createdAt = t, updatedAt = t))
            log(item.syncId, OpType.PUT)
            id
        } else {
            val old = dao.itemNow(item.id)
            if (old != null) keepPassword(old, item.password)
            dao.update(item.copy(updatedAt = t, syncId = old?.syncId ?: item.syncId))
            log(old?.syncId ?: item.syncId, OpType.PUT)
            item.id
        }
    }

    /** The saved login for this site and user name, if any: what "Update existing entry" changes. */
    suspend fun matchingLogin(draft: Item): Item? {
        val key = loginKey(draft.toRecord()) ?: return null
        return dao.logins().firstOrNull { it.id != draft.id && loginKey(it.toRecord()) == key }
    }

    /** Puts the new password (and notes, when typed) into [existing] instead of making a second entry. */
    suspend fun updateLogin(existing: Item, draft: Item): Long = save(
        existing.copy(
            password = draft.password?.takeIf { it.isNotEmpty() } ?: existing.password,
            notes = draft.notes.ifBlank { existing.notes },
        ),
    )

    fun passwordHistory(itemId: Long): Flow<List<PasswordHistory>> = dao.passwordHistory(itemId)

    private suspend fun keepPassword(old: Item, new: String?) {
        val previous = old.password
        if (old.kind == ItemKind.LOGIN && !previous.isNullOrEmpty() && previous != new) {
            dao.insert(PasswordHistory(itemId = old.id, password = previous, changedAt = now()))
        }
    }

    private suspend fun log(syncId: String, type: OpType) {
        dao.insert(Op(syncId = syncId, type = type.name, at = now()))
    }

    suspend fun setPinned(id: Long, pinned: Boolean) = dao.setPinned(id, pinned)

    suspend fun delete(item: Item) = withContext(Dispatchers.IO) {
        val attached = dao.allAttachmentsOf(item.id)
        db.withTransaction {
            val stored = dao.itemNow(item.id)
            dao.delete(item)
            if (stored != null) log(stored.syncId, OpType.DELETE)
        }
        attached.forEach { files.delete(it.fileName) }
    }

    /**
     * Adds a file to an item: [bytes] is encrypted into its own file, and for a PDF each of [pages]
     * (JPEG images of its pages) too.
     */
    suspend fun addAttachment(itemId: Long, name: String, mime: String, bytes: ByteArray, pages: List<ByteArray> = emptyList()): Long =
        withContext(Dispatchers.IO) {
            val t = now()
            val stored = files.write(bytes)
            val id = dao.insert(
                Attachment(itemId = itemId, name = name, mime = mime, size = bytes.size.toLong(), fileName = stored.fileName, fileKey = stored.key, createdAt = t),
            )
            pages.forEachIndexed { i, page ->
                val p = files.write(page)
                dao.insert(
                    Attachment(
                        itemId = itemId, parentId = id, page = i, name = "$name #${i + 1}", mime = "image/jpeg",
                        size = page.size.toLong(), fileName = p.fileName, fileKey = p.key, createdAt = t,
                    ),
                )
            }
            id
        }

    suspend fun attachment(id: Long): Attachment? = dao.attachment(id)

    suspend fun pages(pdf: Attachment): List<Attachment> = dao.pages(pdf.id)

    /** The plain bytes, in memory only. */
    suspend fun read(attachment: Attachment): ByteArray = withContext(Dispatchers.IO) {
        files.read(attachment.fileName, attachment.fileKey)
    }

    suspend fun deleteAttachment(attachment: Attachment) = withContext(Dispatchers.IO) {
        val all = dao.attachmentWithPages(attachment.id)
        dao.deleteAttachment(attachment.id)
        all.forEach { files.delete(it.fileName) }
    }

    /** Removes encrypted files that no attachment refers to (left behind if the app was killed while saving). */
    suspend fun removeStrayFiles() = withContext(Dispatchers.IO) {
        files.deleteAllExcept(dao.allFileNames().toSet())
    }

    /** Writes every item and attachment to [out] as a backup file sealed with [password]. Returns the item count. */
    suspend fun backup(out: OutputStream, password: CharArray): Int = withContext(Dispatchers.IO) {
        val items = dao.allItems()
        BackupWriter(out, password).use { w ->
            val attachments = dao.allAttachments()
            w.extras(
                BackupExtras(
                    itemIds = items.associate { it.id to it.syncId },
                    logins = items.filter { it.kind == ItemKind.LOGIN }
                        .associate { it.id to BackupExtras.Login(it.site, it.username, it.password, it.notes) },
                    attachmentIds = attachments.associate { it.id to it.syncId },
                    history = dao.allPasswordHistory()
                        .map { BackupExtras.Earlier(it.itemId, it.syncId, it.password, it.changedAt) },
                ),
            )
            items.forEach(w::item)
            attachments.forEach { a ->
                val bytes = files.read(a.fileName, a.fileKey)
                w.attachment(BackupAttachment(a.id, a.itemId, a.parentId, a.page, a.name, a.mime, a.createdAt), bytes)
                bytes.fill(0)
            }
        }
        items.size
    }

    /**
     * Restores a backup: adds its items to the vault, or first removes everything ([replace]). Entries
     * already there are not added again; a login with another password is updated only with
     * [updateExisting]. It all happens in one transaction: if the password is wrong or the file is
     * damaged, nothing changes. Returns the number of items added.
     */
    suspend fun restore(input: InputStream, password: CharArray, replace: Boolean, updateExisting: Boolean = false): Int =
        readBackup(input, password, replace, updateExisting, write = true).new

    /** What adding this backup would do. Reads and checks the whole file and changes nothing. */
    suspend fun previewRestore(input: InputStream, password: CharArray): ImportCounts =
        readBackup(input, password, replace = false, updateExisting = false, write = false)

    private suspend fun readBackup(
        input: InputStream,
        password: CharArray,
        replace: Boolean,
        updateExisting: Boolean,
        write: Boolean,
    ): ImportCounts = withContext(Dispatchers.IO) {
        val reader = BackupReader(input, password)
        val oldFiles = if (replace) dao.allFileNames() else emptyList()
        val newFiles = mutableListOf<String>()
        var counts = ImportCounts()
        try {
            db.withTransaction {
                if (replace) dao.deleteAllItems()
                val merge = Merge(if (replace) emptyList() else dao.allItems(), updateExisting, write)
                // The file's ids to the vault's, for the entries this restore writes to.
                val itemIds = HashMap<Long, Long>()
                val attachmentIds = HashMap<Long, Long>()
                val skipped = HashSet<Long>()
                val present = HashMap<Long, List<Attachment>>()
                reader.read(
                    onItem = { item ->
                        val (decision, id) = merge.add(item)
                        counts = counts.plus(decision)
                        // A duplicate still takes the files it lacks; a kept conflict is left alone.
                        if (write && (decision !is Decision.Conflict || updateExisting)) itemIds[item.id] = id
                    },
                    onAttachment = { a, bytes ->
                        val itemId = itemIds[a.itemId]
                        if (itemId == null || a.parentId in skipped) {
                            skipped += a.id
                            return@read
                        }
                        val have = present.getOrPut(itemId) { dao.allAttachmentsOf(itemId) }
                        val same = have.any {
                            (a.syncId.isNotEmpty() && it.syncId == a.syncId) ||
                                (it.name == a.name && it.mime == a.mime && it.size == bytes.size.toLong())
                        }
                        if (same) {
                            skipped += a.id
                            return@read
                        }
                        val stored = files.write(bytes)
                        newFiles += stored.fileName
                        attachmentIds[a.id] = dao.insert(
                            Attachment(
                                itemId = itemId, parentId = a.parentId?.let { attachmentIds[it] }, page = a.page, name = a.name,
                                mime = a.mime, size = bytes.size.toLong(), fileName = stored.fileName, fileKey = stored.key, createdAt = a.createdAt,
                                syncId = a.syncId.ifEmpty { newId() },
                            ),
                        )
                    },
                    onHistory = { h ->
                        val itemId = itemIds[h.itemId] ?: return@read
                        dao.insert(PasswordHistory(syncId = h.syncId.ifEmpty { newId() }, itemId = itemId, password = h.password, changedAt = h.changedAt))
                    },
                )
            }
        } catch (e: Throwable) {
            newFiles.forEach(files::delete)
            throw e
        } finally {
            reader.close()
        }
        oldFiles.forEach(files::delete)
        counts
    }

    /** Every entry, for the plain CSV and JSON files. */
    suspend fun exportRecords(): List<VaultRecord> = dao.allItems().map { it.toRecord() }

    /** What importing [records] would do. Changes nothing. */
    suspend fun previewImport(records: List<VaultRecord>): ImportCounts = importRecords(records, updateExisting = false, write = false)

    /** Adds the entries that are not in the vault yet; see [restore] for [updateExisting]. */
    suspend fun importRecords(records: List<VaultRecord>, updateExisting: Boolean, write: Boolean = true): ImportCounts =
        db.withTransaction {
            val merge = Merge(dao.allItems(), updateExisting, write)
            records.fold(ImportCounts()) { counts, record -> counts.plus(merge.add(record.toItem()).first) }
        }

    /** One import or restore inside a transaction: decides about each entry and, with [write], does it. */
    private inner class Merge(existing: List<Item>, private val updateExisting: Boolean, private val write: Boolean) {
        private val planner = DedupPlanner(existing.map { it.toRecord() })
        private val ids = existing.mapTo(mutableListOf()) { it.id }

        /** The decision, and the id of the vault entry the incoming one became or matched. */
        suspend fun add(item: Item): Pair<Decision, Long> {
            val record = item.toRecord()
            val decision = planner.add(record)
            val id = when (decision) {
                Decision.New -> {
                    var id = 0L
                    if (write) {
                        val t = now()
                        val fresh = item.copy(
                            id = 0,
                            syncId = item.syncId.ifEmpty { newId() },
                            createdAt = item.createdAt.takeIf { it > 0 } ?: t,
                            updatedAt = item.updatedAt.takeIf { it > 0 } ?: t,
                        )
                        id = dao.insert(fresh)
                        log(fresh.syncId, OpType.PUT)
                    }
                    ids += id
                    id
                }
                is Decision.Duplicate -> ids[decision.target]
                is Decision.Conflict -> {
                    val id = ids[decision.target]
                    if (write && updateExisting) {
                        dao.itemNow(id)?.let { updateLogin(it, item) }
                        planner.updated(decision.target, item.password.orEmpty())
                    }
                    id
                }
            }
            return decision to id
        }
    }

    suspend fun itemCount(): Int = dao.itemCount()

    suspend fun hasLogins(): Boolean = dao.allItems().any { it.kind == ItemKind.LOGIN }

    /** The expiry dates of every ID card, as they change. */
    fun expiryDays(): Flow<List<Long>> = dao.expiryDays()

    fun close() = db.close()
}
