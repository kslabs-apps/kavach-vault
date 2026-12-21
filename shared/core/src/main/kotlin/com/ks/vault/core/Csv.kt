package com.ks.vault.core

/** RFC 4180 CSV. */
object Csv {
    fun write(rows: List<List<String>>): String = buildString {
        for (row in rows) {
            row.forEachIndexed { i, cell ->
                if (i > 0) append(',')
                if (cell.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
                    append('"').append(cell.replace("\"", "\"\"")).append('"')
                } else {
                    append(cell)
                }
            }
            append("\r\n")
        }
    }

    /** Throws [ImportException] for a quote that is never closed. Empty lines are left out. */
    fun read(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = if (text.startsWith('\uFEFF')) 1 else 0
        fun endCell() {
            row.add(cell.toString())
            cell.clear()
        }
        fun endRow() {
            endCell()
            if (row.size > 1 || row[0].isNotEmpty()) rows.add(row)
            row = mutableListOf()
        }
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                quoted && c == '"' -> quoted = false
                quoted -> cell.append(c)
                c == '"' && cell.isEmpty() -> quoted = true
                c == ',' -> endCell()
                c == '\n' -> endRow()
                c == '\r' && text.getOrNull(i + 1) == '\n' -> Unit
                c == '\r' -> endRow()
                else -> cell.append(c)
            }
            i++
        }
        if (quoted) throw ImportException("A quote is never closed")
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }

    private val FORMULA = Regex("^'*[=+\\-@\t\r]")
    private val GUARDED = Regex("^'+[=+\\-@\t\r]")

    /** A spreadsheet must show a cell, never run it: an apostrophe goes before what looks like a formula. */
    fun guard(cell: String): String = if (FORMULA.containsMatchIn(cell)) "'$cell" else cell

    /** Takes off exactly what [guard] added. */
    fun unguard(cell: String): String = if (GUARDED.containsMatchIn(cell)) cell.drop(1) else cell
}
