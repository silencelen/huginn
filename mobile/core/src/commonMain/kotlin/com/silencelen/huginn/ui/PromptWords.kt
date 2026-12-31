package com.silencelen.huginn.ui

import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.SessionQuestion
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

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

        /**
         * Whether [words] ask for a yes and say nothing of what it is for. An older server sends of some permissions no more than what stands at
         * the end of their dialog, and until when they wait: nobody can say yes to that without a look at the session.
         */
        fun isBare(words: String): Boolean = words.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("It waits until ") }.let { rows -> rows.isNotEmpty() && rows.all { it in BARE } }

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

        /**
         * The same for a phone's notice, where whoever says yes sees a few rows: of a permission, what is wanted and the whole command, or
         * what else its dialog is about. Without the dialog's title and its "Do you want to proceed?", which say no more than that, without
         * Claude's own description of the command, and without the answers that go on under themselves ([goingOn]): those are not on a button.
         *
         * ⚠ NOTHING GOES THAT IS NOT KNOWN: a row that is none of these stays, as a warning of the dialog does. Where not all of the question
         * is there it stays as it is, for then nobody answers it here.
         *
         * @param request what the server knows of it. Null: it does not send that, or there are several
         */
        fun short(prompt: PanePrompt, request: SessionQuestion? = null): PromptWords {
            val all = of(prompt)
            val asks = prompt.question.trim()
            val rows = prompt.body.orEmpty().lines().map { it.trimEnd() }
            val at = rows.indexOfLast { it.trim() == asks }
            if (!all.whole || at < 0) return all
            val wants = WANTS.firstNotNullOfOrNull { (title, words) -> words.takeIf { title.matches(rows.first()) } }?.takeIf { asks == PROCEED }
            if (wants == null && request?.isPermission != true) return all
            val under = rows.drop(at + 1).filter { it.isNotBlank() }
            val left = answersUnder(prompt, under).second
            // The server's row for its time is the last one that says it, as in [of].
            val time = if (prompt.waitsUntil == null) -1 else rows.indexOfLast { WAITS.matches(it.trim()) }
            val over = rows.take(at).filterIndexed { n, row -> row.isNotBlank() && n != time }
            val about = if (wants == null) over else listOf(wants) + commandFirst(over.drop(1), request)
            return PromptWords((about + left).joinToString("\n"), if (wants == null) asks else "", true)
        }

        /** The numbers of those answers to a permission that go on in the row under them: their label is only the beginning. */
        fun goingOn(prompt: PanePrompt): Set<Int> {
            val rows = prompt.body.orEmpty().lines().map { it.trimEnd() }
            val at = rows.indexOfLast { it.trim() == prompt.question.trim() }
            return if (at < 0) emptySet() else answersUnder(prompt, rows.drop(at + 1).filter { it.isNotBlank() }).first
        }

        /** Of the rows [under] a question: the yes and no that go on there, and what is none of theirs. */
        private fun answersUnder(prompt: PanePrompt, under: List<String>): Pair<Set<Int>, List<String>> {
            val numbers = mutableSetOf<Int>()
            val rest = mutableListOf<String>()
            var inOne = false
            for (row in under) {
                val said = ANSWER.matchEntire(row)
                val option = said?.let { s -> prompt.options.firstOrNull { it.number == s.groupValues[1].toIntOrNull() && YES_OR_NO.containsMatchIn(it.label) && s.groupValues[2].trim().startsWith(it.label.trim()) } }
                if (option != null) numbers += option.number
                inOne = option != null || inOne && row.startsWith("   ")
                if (!inOne) rest += row
            }
            return numbers to rest
        }

        /**
         * [rows] with the command of [request] before all others, behind a `$` as the server's notice has it, and without its description.
         * As they are where that command does not stand there row by row: nobody knows then which of them is what.
         */
        private fun commandFirst(rows: List<String>, request: SessionQuestion?): List<String> {
            fun given(name: String) = (request?.input?.get(name) as? JsonPrimitive)?.contentOrNull?.let(::squash).orEmpty()
            val command = given("command")
            fun block(of: List<String>, what: String): IntRange? = of.indices.firstNotNullOfOrNull { from ->
                var read = ""
                (from until of.size).firstOrNull { to -> read += squash(of[to]); read.length >= what.length }?.takeIf { read == what }?.let { from..it }
            }
            val at = command.takeIf { it.isNotEmpty() }?.let { block(rows, it) } ?: return rows
            val others = rows.filterIndexed { n, _ -> n !in at }
            val described = given("description").takeIf { it.isNotEmpty() }?.let { block(others, it) }
            return rows.slice(at).mapIndexed { n, row -> (if (n == 0) "$ " else "  ") + row } + others.filterIndexed { n, _ -> described == null || n !in described }
        }

        private fun squash(s: String) = s.filterNot { it.isWhitespace() }

        /** The title of Claude Code's dialog for a command, or what the server has put in its place, and what is wanted. */
        private val WANTS = listOf(
            Regex("""Bash command""") to "Wants to run a command",
            Regex("""Bash command\s·\s.*""") to "A helper wants to run a command",
            Regex("""Wants to run a command that deletes files""") to "Wants to run a command that deletes files",
            Regex("""A helper wants to run a command that deletes files""") to "A helper wants to run a command that deletes files",
            Regex("""Wants to run a command""") to "Wants to run a command",
            Regex("""A helper wants to run a command""") to "A helper wants to run a command",
        )
        private const val PROCEED = "Do you want to proceed?"

        /** Which permission it is each of these leaves to what stands over it. */
        private val BARE = setOf(PROCEED, "Would you like to proceed?", "Do you want to allow Claude to fetch this content?", "Exit plan mode?")
        private val ANSWER = Regex("""(\d{1,2})\. (.+)""")
        private val YES_OR_NO = Regex("""^\s*(?:yes|no)\b""", RegexOption.IGNORE_CASE)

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
