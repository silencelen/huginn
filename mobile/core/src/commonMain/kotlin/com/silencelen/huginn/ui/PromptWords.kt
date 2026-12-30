package com.silencelen.huginn.ui

import com.silencelen.huginn.data.PanePrompt

/**
 * A question in words, for whoever is shown it somewhere else than on its session's screen: [asks] is what is asked, and [about] what
 * that is about, in the rows in which the screen has it. "Do you want to proceed?" says nothing without the command over it, nor "Clean" or
 * "Keep" without what each of them means, which comes with the question where its session says that.
 *
 * @param whole whether these are all of it. Where they are not, nobody can be offered a yes beside them: only a look at the screen.
 */
data class PromptWords(val about: String, val asks: String, val whole: Boolean) {
    /**
     * In one, for a notification that has room for [room] letters. What is asked is there to its end before what it is about is.
     *
     * ⚠ A ROW OF THE SCREEN STAYS A ROW. Two of them in one say something else: a command in the row under a remark would read as a part of
     * that, and somebody would say yes to it.
     */
    fun inOne(room: Int): String {
        val all = about.lines().map { it.trimEnd() }
        val rows = all.filterIndexed { n, row -> row.isNotEmpty() || n > 0 && all[n - 1].isNotEmpty() }.joinToString("\n").trim('\n')
        if (rows.isEmpty() || asks.length + SHORTEST > room) return if (asks.length <= room) asks else asks.take(room - 1).trimEnd() + "…"
        val left = room - if (asks.isEmpty()) 0 else asks.length + 1
        return listOf(if (rows.length <= left) rows else rows.take(left - 1).trimEnd() + "…", asks).filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** The same without the rows on which nothing stands, for a notification that has room for a few rows only. */
    fun closer(): PromptWords = copy(about = about.lines().filter { it.isNotBlank() }.joinToString("\n"))

    /** Whether all of it is there in [room] letters, and in [rows] rows of [row] letters each. */
    fun fitsIn(room: Int, rows: Int = Int.MAX_VALUE, row: Int = Int.MAX_VALUE): Boolean =
        inOne(Int.MAX_VALUE).let { all -> all == inOne(room) && all.lines().sumOf { ((it.length.toLong() + row - 1) / row).coerceAtLeast(1) } <= rows }

    companion object {
        /** Under what a question is about, where that goes on. */
        const val MORE = "… and more"

        /** The rows of [words] where there is one for all of them, so that each can still be told from the next. */
        fun oneRow(words: String): String = words.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")

        fun of(prompt: PanePrompt): PromptWords {
            val asks = prompt.question.trim()
            // Its time is said beside the words, and by this device's clock.
            val said = prompt.body?.trimEnd().orEmpty().lines()
            val rows = if (prompt.waitsUntil == null) said else said.indexOfLast { WAITS.matches(it.trim()) }.let { at -> said.filterIndexed { n, _ -> n != at } }
            // No digest: there is nothing but the question. With one there is more, and an older server cannot say what.
            val rowsOf = { all: List<String> -> all.joinToString("\n").trim('\n').let { if (prompt.bodyCut) "$it\n$MORE".trim('\n') else it } }
            val whole = !prompt.bodyCut && (prompt.body != null || prompt.bodyDigest == null && asks.isNotEmpty()) && asks.length < QUESTION_MOST && prompt.options.none { it.label.length >= LABEL_MOST }
            return when {
                rows.all { it.isBlank() } -> PromptWords("", (listOf(asks) + meant(prompt)).filter { it.isNotEmpty() }.joinToString("\n"), whole)
                rows.last().trim() == asks -> PromptWords(rowsOf(rows.dropLast(1)), asks, whole)
                // It stands somewhere among them, and is read there.
                rows.any { it.trim() == asks } -> PromptWords(rowsOf(rows), "", whole)
                else -> PromptWords(rowsOf(rows), asks, whole)
            }
        }

        /** What each of the answers means, where that was asked with them. Else it is among the rows of the screen. */
        private fun meant(prompt: PanePrompt): List<String> =
            prompt.options.filter { !it.extra && !it.description.isNullOrBlank() }.map { "${it.label}: ${it.description.orEmpty().trim().lines().joinToString(" ") { row -> row.trim() }}" }

        /** The server's row for it. One of a command's own that says the same stands behind a mark. */
        private val WAITS = Regex("""It waits until \d{1,2}:\d{2}\.""")

        /** The server cuts what is longer than these. */
        private const val QUESTION_MOST = 240
        private const val LABEL_MOST = 120

        /** With less room than this beside the question it is not worth beginning. */
        private const val SHORTEST = 24
    }
}
