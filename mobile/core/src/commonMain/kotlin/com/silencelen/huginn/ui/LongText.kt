package com.silencelen.huginn.ui

/**
 * A long command on a card: its start AND its end, and how much lies between them.
 *
 * The permission card drew a command as one row that could be pushed sideways, with nothing to say so: of
 * `npm run build && rsync … /srv/orchard/www` one saw the first half and said yes to all of it. A box that scrolls down hides the end
 * just as well. So what does not fit is taken out of the MIDDLE, the card says how much that is in words of its own (never inside the
 * command's box, where the command could say the same), and a press shows all of it.
 *
 * Counted in cells of a monospace font, so that one line of 20,000 letters is long, too. Pure: the card brings the width.
 */
object LongText {
    /**
     * [head] and [tail] of a text, and what is not shown between them. [lines] are whole lines; 0 where it is a part of one line.
     *
     * @property headTorn the head ends within a line, and [tailTorn] the tail begins within one: "rm" can be the end of "charm".
     */
    data class Fold(val head: String, val tail: String, val lines: Int, val characters: Int, val headTorn: Boolean = false, val tailTorn: Boolean = false)

    /**
     * The first [head] and the last [tail] rows of [text] at [columns] cells a row, or null where all of it fits into as many rows and
     * one more: a line that says "1 line not shown" takes the room of that line.
     */
    fun fold(text: String, columns: Int, head: Int, tail: Int): Fold? {
        val wide = columns.coerceAtLeast(1)
        val body = text.trimEnd('\n')
        val from = after(body, wide, head)
        if (from >= body.length) return null
        val to = before(body, wide, tail)
        if (to <= from) return null
        val hidden = body.substring(from, to)
        if (rows(hidden.trim('\n'), wide) <= 1) return null
        val lines = hidden.trim('\n').count { it == '\n' } + 1
        // A cut within a line is no whole line less.
        val headTorn = from > 0 && body[from - 1] != '\n' && body[from] != '\n'
        val tailTorn = to < body.length && body[to - 1] != '\n' && body[to] != '\n'
        val whole = !headTorn && !tailTorn
        return Fold(
            body.substring(0, from).trimEnd('\n'), body.substring(to).trimStart('\n'),
            if (whole) lines else (lines - 1).coerceAtLeast(0), hidden.count { !it.isLowSurrogate() }, headTorn, tailTorn,
        )
    }

    /** "391 lines", or "19,480 characters" where it is hardly more than one line, or both where the lines are long: "2 lines" can be a whole page. */
    fun size(fold: Fold): String = when {
        fold.lines <= 1 -> "${count(fold.characters)} characters"
        fold.characters > fold.lines * LONG_LINE -> "${count(fold.lines)} lines with ${count(fold.characters)} characters"
        else -> "${count(fold.lines)} lines"
    }

    private const val LONG_LINE = 160

    /** "19,480": a number one can read. */
    fun count(n: Int): String = n.toString().reversed().chunked(3).joinToString(",").reversed()

    /** Rows [text] takes at [columns] cells. */
    fun rows(text: String, columns: Int): Int = text.split('\n').sumOf { ((cells(it) + columns - 1) / columns).coerceAtLeast(1) }

    private fun cells(line: String): Int { var n = 0; var i = 0; while (i < line.length) { n += cell(line, i); i += step(line, i) }; return n }

    /** Where the first [rows] rows end. */
    private fun after(text: String, columns: Int, rows: Int): Int {
        if (rows <= 0) return 0
        var row = 1
        var at = 0
        var i = 0
        while (i < text.length) {
            if (text[i] == '\n') { if (++row > rows) return i; at = 0; i++; continue }
            val w = cell(text, i)
            if (at + w > columns && at > 0) { if (++row > rows) return i; at = 0 }
            at += w
            i += step(text, i)
        }
        return text.length
    }

    /** Where the last [rows] rows begin, or a few more, for a line to be whole. Of one that is longer than that, its last cells. */
    private fun before(text: String, columns: Int, rows: Int): Int {
        if (rows <= 0) return text.length
        var left = rows
        var end = text.length
        while (true) {
            val begin = text.lastIndexOf('\n', end - 1).let { if (end == 0) 0 else it + 1 }
            val takes = rows(text.substring(begin, end), columns)
            if (takes > left && takes - left <= MORE_ROWS) return begin
            if (takes > left) {
                var room = left * columns
                var i = end
                while (i > begin) {
                    val prev = if (i - 2 >= begin && text[i - 1].isLowSurrogate() && text[i - 2].isHighSurrogate()) i - 2 else i - 1
                    room -= cell(text, prev)
                    if (room < 0) break
                    i = prev
                }
                return i
            }
            left -= takes
            if (begin == 0 || left == 0) return begin
            end = begin - 1
        }
    }

    private const val MORE_ROWS = 2

    private fun step(text: String, i: Int): Int = if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) 2 else 1

    /** Two cells for what such a font draws twice as wide: East Asian letters and signs beyond the first plane. */
    private fun cell(text: String, i: Int): Int {
        val c = text[i].code
        return if (step(text, i) == 2 || c in 0x1100..0x115F || c in 0x2E80..0xA4CF || c in 0xAC00..0xD7A3 || c in 0xF900..0xFAFF || c in 0xFE30..0xFE6F || c in 0xFF00..0xFF60) 2 else 1
    }
}
