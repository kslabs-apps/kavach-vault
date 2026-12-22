package com.ks.vault.core

/**
 * One vault entry as import, export and duplicate detection see it, on every platform. Kinds are
 * the stored names (`NOTE`, `ID_CARD`, `TICKET`, `LOGIN`); dates are days since 1970-01-01.
 */
data class VaultRecord(
    val kind: String,
    val title: String,
    val notes: String = "",
    val site: String? = null,
    val username: String? = null,
    val password: String? = null,
    val idType: String? = null,
    val idNumber: String? = null,
    val idName: String? = null,
    val idIssued: Long? = null,
    val idExpires: Long? = null,
    val ticketType: String? = null,
    val fromPlace: String? = null,
    val toPlace: String? = null,
    val travelDate: Long? = null,
    val travelTime: String? = null,
    val bookingRef: String? = null,
    val seat: String? = null,
    val pinned: Boolean = false,
    val syncId: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
) {
    companion object {
        const val LOGIN = "LOGIN"
        val KINDS = listOf("NOTE", "ID_CARD", "TICKET", LOGIN)
        val ID_TYPES = listOf("AADHAAR", "PAN", "PASSPORT", "DRIVING_LICENCE", "VOTER_ID", "OTHER")
        val TICKET_TYPES = listOf("TRAIN", "FLIGHT", "BUS", "EVENT", "OTHER")
    }
}

private fun text(value: String?) = value.orEmpty().replace("\r\n", "\n").trim()

/** `https://www.Example.com/login?x` and `example.com` are one site. */
fun siteKey(site: String?): String = text(site).lowercase()
    .substringAfter("://")
    .substringBefore('/').substringBefore('?').substringBefore('#')
    .removePrefix("www.")

/**
 * What makes two logins the same account: the site (the title when there is none) and the user name.
 * Null when there is nothing to tell accounts apart by.
 */
fun loginKey(r: VaultRecord): Pair<String, String>? {
    if (r.kind != VaultRecord.LOGIN) return null
    val site = siteKey(r.site).ifEmpty { text(r.title).lowercase() }
    val user = text(r.username).lowercase()
    return if (siteKey(r.site).isEmpty() && user.isEmpty()) null else site to user
}

/** Everything the user typed, so only a true copy of an entry counts as a duplicate. */
fun fingerprint(r: VaultRecord): List<String> = listOf(
    r.kind, text(r.title), text(r.notes), text(r.site), text(r.username), r.password.orEmpty(),
    r.idType.orEmpty(), text(r.idNumber), text(r.idName), r.idIssued?.toString().orEmpty(), r.idExpires?.toString().orEmpty(),
    r.ticketType.orEmpty(), text(r.fromPlace), text(r.toPlace), r.travelDate?.toString().orEmpty(), text(r.travelTime),
    text(r.bookingRef), text(r.seat),
)

/** What importing one record would do. [target] is the position of the entry it matched, in [DedupPlanner] order. */
sealed interface Decision {
    data object New : Decision
    data class Duplicate(val target: Int) : Decision

    /** The same account with another password: the user chooses "Update existing" or "Keep existing". */
    data class Conflict(val target: Int) : Decision
}

/** The counts an import shows before anything is written. */
data class ImportCounts(val new: Int = 0, val duplicates: Int = 0, val conflicts: Int = 0) {
    fun plus(d: Decision) = when (d) {
        Decision.New -> copy(new = new + 1)
        is Decision.Duplicate -> copy(duplicates = duplicates + 1)
        is Decision.Conflict -> copy(conflicts = conflicts + 1)
    }
}

/**
 * Decides, one record at a time, what an import does. It starts with the vault's entries and learns
 * each new one, so two copies inside one file are also one entry. A record matches by sync_id, then
 * by account (logins), then by content.
 */
class DedupPlanner(existing: List<VaultRecord>) {
    private val known = mutableListOf<VaultRecord>()
    private val bySyncId = HashMap<String, Int>()
    private val byLogin = HashMap<Pair<String, String>, Int>()
    private val byContent = HashMap<List<String>, Int>()

    init {
        existing.forEach(::learn)
    }

    fun add(record: VaultRecord): Decision {
        val sameId = record.syncId.takeIf { it.isNotEmpty() }?.let(bySyncId::get)
        val target = sameId ?: byContent[fingerprint(record)] ?: loginKey(record)?.let(byLogin::get)
        if (target == null) {
            learn(record)
            return Decision.New
        }
        val old = known[target]
        val password = record.password.orEmpty()
        val differs = record.kind == VaultRecord.LOGIN && old.kind == VaultRecord.LOGIN &&
            password.isNotEmpty() && password != old.password.orEmpty()
        return if (differs) Decision.Conflict(target) else Decision.Duplicate(target)
    }

    /** After "Update existing": later copies in the same file compare with the new password. */
    fun updated(target: Int, password: String) {
        known[target] = known[target].copy(password = password)
    }

    private fun learn(record: VaultRecord) {
        val at = known.size
        known += record
        if (record.syncId.isNotEmpty()) bySyncId.putIfAbsent(record.syncId, at)
        loginKey(record)?.let { byLogin.putIfAbsent(it, at) }
        byContent.putIfAbsent(fingerprint(record), at)
    }
}
