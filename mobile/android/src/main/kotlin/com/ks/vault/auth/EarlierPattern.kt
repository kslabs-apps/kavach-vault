package com.ks.vault.auth

import java.io.File
import java.io.IOException

/**
 * Patterns from earlier versions keep working after the update.
 *
 * A vault whose pattern was made by an earlier version is marked by a file when the update first starts
 * (before its count is moved to the new form; vaults and passwords made since are never marked). While the
 * mark is there, a drawing that does not open the vault is also tried in the forms those versions stored
 * ([formsOf]), inside the same counted try. When one of them opens it, the vault is saved with the drawing
 * itself as its pattern and the mark is removed; so is it by a right drawing, a new secret or an erase.
 * A crash at any moment leaves the old key file or the new one, and the mark does no harm.
 */
internal class EarlierPattern(noBackupDir: File) {
    private val mark = File(noBackupDir, "vault.pattern")

    fun pending(): Boolean = mark.isFile

    /** Idempotent; throws when the mark cannot be made. */
    fun mark() {
        mark.parentFile?.mkdirs()
        if (!mark.exists() && !mark.createNewFile()) throw IOException("Could not mark the vault")
    }

    fun retire() {
        mark.delete()
    }

    companion object {
        /** Earlier versions stored at least this many dots. */
        private const val MIN_DOTS = 4

        /**
         * The other forms of the drawn [pattern] to try, only where an earlier version could have stored them. The caller wipes them.
         */
        fun formsOf(pattern: CharArray): List<CharArray> {
            val forms = mutableListOf<CharArray>()
            if (pattern.size - 1 >= MIN_DOTS) forms += pattern.copyOfRange(1, pattern.size)
            if (pattern.size - 2 >= MIN_DOTS && passedOver(pattern[0], pattern[1], pattern[2])) forms += pattern.copyOfRange(2, pattern.size)
            return forms
        }

        /** Whether [b] lies on the straight line between dots [a] and [c] of the 3 x 3 pad. */
        private fun passedOver(a: Char, b: Char, c: Char): Boolean {
            val (x, y, z) = listOf(a, b, c).map { it - '1' }
            if (x !in 0..8 || y !in 0..8 || z !in 0..8) return false
            return (x / 3 + z / 3) % 2 == 0 && (x % 3 + z % 3) % 2 == 0 && (x / 3 + z / 3) / 2 * 3 + (x % 3 + z % 3) / 2 == y && y != x && y != z
        }
    }
}
