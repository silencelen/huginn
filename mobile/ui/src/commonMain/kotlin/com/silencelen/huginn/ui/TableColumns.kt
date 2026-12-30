package com.silencelen.huginn.ui

import androidx.compose.ui.text.AnnotatedString

/**
 * How wide the columns of a table are, in pixels.
 *
 * Each is as wide as what is in it, up to [most]; beyond that its text wraps, between two words. So it is never narrower than its longest
 * word, not even past [most]: the table scrolls sideways. Where the room holds more than that, the columns that wrap share what is left,
 * the narrowest first.
 *
 * @param want each column in one line
 * @param word the longest word of each, which is not to be broken
 * @param room what is seen of the table at once; 0 where that is not known
 * @param last no column is wider than this, whatever is in it
 */
internal fun tableWidths(want: IntArray, word: IntArray, room: Int, least: Int, most: Int, last: Int): IntArray {
    val wide = IntArray(want.size) { minOf(want[it], maxOf(most, word[it])).coerceIn(least, maxOf(least, last)) }
    var left = room - wide.sum()
    val short = wide.indices.filter { wide[it] < want[it] }.sortedBy { want[it] - wide[it] }
    short.forEachIndexed { n, c ->
        if (left <= 0) return wide
        val more = minOf(left / (short.size - n), want[c] - wide[c], last - wide[c]).coerceAtLeast(0)
        wide[c] += more
        left -= more
    }
    return wide
}

/** A word of so many letters is a path, or a name made of others: it may go on in another line, after one of its parts. */
internal const val LONG_WORD: Int = 30

/** And what has no parts and is longer than this is a checksum or the like, which nobody reads: it goes on in another line anywhere. */
private const val WHOLE_AT_MOST = 48
private const val PART_AT_MOST = 24

/**
 * [cell] with each of its words on a line of its own, and each part of a very long one ([placesIn]): what is to be measured to know how wide the
 * column has to be at least. It is never drawn: the text goes on in another line at those places by itself.
 *
 * ⚠ The text's own answer to that question is another one on each system. Skia looks for spaces alone, and that was the whole of a path,
 * although it does end a line after a slash. Android counts the dot as well, and had the "kt" of a file's name in the next line.
 */
internal fun wordByWord(cell: AnnotatedString): AnnotatedString {
    val text = cell.text
    val at = placesIn(text)
    val out = StringBuilder(text.length + at.size)
    var next = 0
    for (i in text.indices) {
        if (next < at.size && at[next] == i) { out.append('\n'); next++ }
        out.append(if (text[i].isWhitespace()) '\n' else text[i])
    }
    // The places before a mark, and so how far it has moved.
    fun moved(n: Int) = if (at.isEmpty()) n else n + at.count { it < n }
    return AnnotatedString(out.toString(), cell.spanStyles.map { it.copy(start = moved(it.start), end = moved(it.end)) })
}

/** How many letters the longest word of [text] has. */
internal fun longestWord(text: String): Int {
    var longest = 0
    var from = 0
    for (i in 0..text.length) if (i == text.length || text[i].isWhitespace()) { longest = maxOf(longest, i - from); from = i + 1 }
    return longest
}

/** The places in [text] where a line may end within a very long word: after a slash or a dash that a letter follows, and beside a Chinese or Japanese sign. */
internal fun placesIn(text: String): List<Int> {
    if (text.length < LONG_WORD) return emptyList()
    val out = mutableListOf<Int>()
    var i = 0
    while (i < text.length) {
        if (text[i].isWhitespace()) { i++; continue }
        var end = i
        while (end < text.length && !text[end].isWhitespace()) end++
        if (end - i >= LONG_WORD) {
            val parts = (i + 1 until end).filter { n -> text[n - 1] in "/-" && text[n].isLetter() || text[n - 1] in SIGNS || text[n] in SIGNS }
            for ((a, b) in (listOf(i) + parts).zip(parts + end)) {
                if (a > i) out += a
                if (b - a > WHOLE_AT_MOST) out += (a + PART_AT_MOST until b step PART_AT_MOST).filter { !text[it].isLowSurrogate() }
            }
        }
        i = end
    }
    return out
}

private val SIGNS = '\u2E80'..'\u9FFF'
