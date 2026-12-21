package com.ks.vault.core

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** A new permanent id: `sync_id` of a record, `op_id` of a change. */
fun newId(): String = UUID.randomUUID().toString()

/** What a change did, as stored in the `ops` table. */
enum class OpType { PUT, DELETE }

/*
 * The seam for the shared sync (D73, ks-sync, built in ks-utility): every record has a permanent
 * sync_id and every change is written to the `ops` table under its own op_id, both UNIQUE, so a
 * change that arrives twice is ignored. Nothing here sends or receives anything.
 */

/** Lets one save through until it is released, so a double tap saves once. */
class SaveLock {
    private val held = AtomicBoolean(false)

    fun tryLock(): Boolean = held.compareAndSet(false, true)

    fun release() = held.set(false)
}
