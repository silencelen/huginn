package com.silencelen.huginn.ui

import com.silencelen.huginn.data.AnswerRefused
import com.silencelen.huginn.data.AnswerResult
import com.silencelen.huginn.data.QuestionOver
import com.silencelen.huginn.data.SessionQuestion

/** How long a question waits, and what became of one that has ended by itself. Every "now" in here is the server's ([com.silencelen.huginn.data.ServerClock]). */
object WaitWords {
    /** One that no end is known of. */
    const val OPEN: String = "Waits for your answer"
    const val OVER: String = "Time is up"
    /** What a press does then: the server may take it, or it is over already. */
    const val OVER_BUT: String = "$OVER. An answer may come too late."
    private const val SHORT_OPEN = "Waits for you"
    private const val OVER_SHORT = "May be too late now"

    fun until(untilMs: Long, fmt: TimeFormat): String = "Waits until ${TimeWords.atClock(untilMs, fmt)}"

    /** `Waits until 14:32 · 2 min left`. */
    fun line(untilMs: Long?, nowMs: Long, fmt: TimeFormat): String = when {
        untilMs == null -> OPEN
        nowMs >= untilMs -> OVER_BUT
        else -> "${until(untilMs, fmt)} · ${left(untilMs - nowMs)}"
    }

    /** [line] where there is no room for it beside large letters: the time left is what counts. */
    fun short(untilMs: Long?, nowMs: Long): String = if (untilMs == null) SHORT_OPEN else if (nowMs >= untilMs) OVER_SHORT else left(untilMs - nowMs)

    /** The same for a screen reader, which reads what changes: not the time left, or it would never be silent. */
    fun spoken(untilMs: Long?, nowMs: Long, fmt: TimeFormat): String = when {
        untilMs == null -> OPEN
        nowMs >= untilMs -> OVER_BUT
        else -> until(untilMs, fmt)
    }

    /** Never more than there is, and in steps one can read. */
    fun left(ms: Long): String {
        val s = ms / 1000
        return when {
            s >= 3600 -> "${s / 3600} h left"
            s >= 120 -> "${s / 60} min left"
            s >= 60 -> "1 min" + (s % 60 / 10 * 10).let { if (it > 0) " $it s" else "" } + " left"
            s >= 10 -> "${s / 10 * 10} s left"
            else -> "seconds left"
        }
    }

    /** In so many ms [line] says something else, or null where it does not any more. */
    fun nextIn(untilMs: Long?, nowMs: Long): Long? {
        val ms = (untilMs ?: return null) - nowMs
        if (ms <= 0) return null
        val step = when { ms >= 3_601_000 -> 3_600_000L; ms >= 121_000 -> 60_000L; ms >= 11_000 -> 10_000L; else -> return ms }
        // It reads "2 min" down to the last ms of the second minute.
        return (ms % step + 1).coerceAtLeast(20)
    }

    /** The longest that [line] can say, for the room it takes: it may not make the card higher or lower while it counts, nor once the end is known. */
    fun all(fmt: TimeFormat): List<String> = (if (fmt.hour24) "00:00" else "12:00 pm").let { at ->
        listOf(OPEN, OVER_BUT, "Waits until $at · 1 min 50 s left", "Waits until $at · seconds left")
    }

    /** As [all], of [short]. */
    val allShort: List<String> = listOf(SHORT_OPEN, OVER_SHORT, "1 min 50 s left", "seconds left")

    /**
     * What became of a question, and never more than is known of it. "It did not run" is said only of one that Claude Code has blocked by itself:
     * its dialog says that it will, and the server or the last look at it that nobody came before that.
     */
    fun ended(end: QuestionEnd, fmt: TimeFormat): String {
        val at = TimeWords.atClock(end.untilMs, fmt)
        return when (end.how) {
            QuestionEnd.How.LATE -> "Your answer came too late. Claude Code had blocked it at $at: it did not run."
            QuestionEnd.How.UNANSWERED -> "Nobody answered by $at. Claude Code blocked it: it did not run."
            QuestionEnd.How.MISSED -> "Your answer did not count. This question was over: it waited until $at."
            QuestionEnd.How.OVER -> "This question is over. It waited until $at."
        }
    }

    /**
     * For an answer that was refused, from a notice that knew only until when its question waited: null where that was not because the time was
     * up, or somebody else was faster. Then the server's own words say it.
     */
    fun late(untilMs: Long?, nowMs: Long, fmt: TimeFormat, said: AnswerRefused): String? {
        if (!said.over) return null
        val how = when (said.how) {
            QuestionOver.BLOCKED -> QuestionEnd.How.LATE
            null -> QuestionEnd.How.MISSED.takeIf { untilMs != null && nowMs >= untilMs }
            else -> null
        } ?: return null
        return if (untilMs == null) "Your answer came too late. Claude Code had blocked it: it did not run." else ended(QuestionEnd("", "", untilMs, how), fmt)
    }

    /** The row of a notice that says it: `It waits until 14:32.` */
    fun notice(untilMs: Long, fmt: TimeFormat): String = "It waits until ${TimeWords.atClock(untilMs, fmt)}."
}

/**
 * A question that waited only so long, and is over.
 *
 * @property asked what it was, in one row.
 */
data class QuestionEnd(val key: String, val asked: String, val untilMs: Long, val how: How) {
    /**
     * [UNANSWERED]: Claude Code has blocked it, and [LATE]: an answer came after that. [OVER], and [MISSED] for one with an answer: it is not
     * there any more, and nobody here knows how it ended.
     */
    enum class How { LATE, UNANSWERED, OVER, MISSED }
}

/**
 * What becomes of the questions of one session that end by themselves. A server that says so ([QuestionOver]) is believed, and waited for:
 * it takes the question off its list first. An older one says no more than that. Then it has run out only if it still stood there when its
 * time was up: gone before, it may have been answered on another device or in the terminal.
 *
 * @property stood [on] was there at its end.
 * @property says the server is one that says how questions end.
 */
data class QuestionEnds(val on: SessionQuestion? = null, val answered: Set<String> = emptySet(), val end: QuestionEnd? = null, val stood: Boolean = false, val says: Boolean = false) {
    /**
     * The session asks [question] now, or nothing: of [all] that wait there it is the one on the card. [over]: what the server says of those
     * that are gone, or null from one that never says it.
     */
    fun sees(question: SessionQuestion?, nowMs: Long, over: List<QuestionOver>? = null, all: List<SessionQuestion> = listOfNotNull(question)): QuestionEnds {
        // Refused as too late, it may still be on the list for a moment.
        if (question != null && end?.key == question.cardKey) return this
        val was = on
        if (question != null && was?.cardKey == question.cardKey) {
            // Its dialog is gone a moment before it is off the list, and the time with it. Gone long before that, a key has stopped the clock.
            val until = question.waitsUntil ?: was.waitsUntil?.takeIf { nowMs >= it - SOON_MS }
            val on = if (until == question.waitsUntil) question else question.copy(waitsUntil = until)
            return copy(on = on, end = heard(over), stood = stood || until != null && nowMs >= until, says = over != null)
        }
        val told = was?.takeIf { one -> all.none { it.cardKey == one.cardKey } }?.let { goes(it, nowMs, over) }
        val still = when { told != null -> told; question == null || was != null && was.waitsUntil == null -> heard(over); else -> null }
        return copy(on = question, end = still, stood = question?.waitsUntil?.let { nowMs >= it } == true, says = over != null)
    }

    private class Word(val end: QuestionEnd?)
    private fun word(it: QuestionOver, end: QuestionEnd): Word? =
        if (it.how == QuestionOver.BLOCKED) Word(end.copy(how = QuestionEnd.How.UNANSWERED)) else if (it.answered) Word(null) else null

    /** What is told of the last one that is over, after what the server says a moment later. That an answer from here did not count stays true. */
    private fun heard(over: List<QuestionOver>?): QuestionEnd? {
        val told = end ?: return null
        val word = over?.firstOrNull { told.key.startsWith("${it.id}:") }?.let { word(it, told) } ?: return told
        return if (told.how != QuestionEnd.How.LATE && told.how != QuestionEnd.How.MISSED) word.end else if (word.end != null) told.copy(how = QuestionEnd.How.LATE) else told
    }

    /** What is told of [was], which is not asked any more. A server that says how questions end is waited for; of an older one only the dialog's own words are there. */
    private fun goes(was: SessionQuestion, nowMs: Long, over: List<QuestionOver>?): QuestionEnd? {
        val word = over?.firstOrNull { it.id == was.id }
        val until = was.waitsUntil ?: word?.takeIf { it.how == QuestionOver.BLOCKED }?.at?.takeIf { it > 0 } ?: return null
        // Nor is it news after that long, and the time of day would be another day's.
        if (was.cardKey in answered || nowMs < until - SOON_MS || nowMs > until + NEWS_MS) return null
        val end = was.ends(until, if (over == null && stood && was.kind == ENDS) QuestionEnd.How.UNANSWERED else QuestionEnd.How.OVER)
        return if (word == null) end else (word(word, end) ?: return end).end
    }

    fun answered(question: SessionQuestion): QuestionEnds = copy(answered = answered + question.cardKey)

    /**
     * The server refused an answer to [question] because it is over ([said]). Null: it was not too late for it, and the server's own words
     * say what was. Of a second press nothing is told: the first one was taken.
     */
    fun refused(question: SessionQuestion, nowMs: Long, said: AnswerRefused = AnswerResult(reason = "gone")): QuestionEnds? {
        if (question.cardKey in answered) return this
        if (said.how != null && said.how != QuestionOver.BLOCKED) return null
        val until = question.waitsUntil ?: on?.takeIf { it.cardKey == question.cardKey }?.waitsUntil
        val how = when {
            said.how == QuestionOver.BLOCKED -> QuestionEnd.How.LATE
            until == null || nowMs < until -> return null
            question.kind == ENDS && !says && stood && on?.cardKey == question.cardKey -> QuestionEnd.How.LATE
            else -> QuestionEnd.How.MISSED
        }
        return copy(on = null, answered = answered + question.cardKey, end = question.ends(until ?: nowMs, how), stood = false)
    }

    fun closed(): QuestionEnds = copy(end = null)

    private fun SessionQuestion.ends(until: Long, how: QuestionEnd.How) = QuestionEnd(cardKey, PromptGate.rowLine(listOf(this)).orEmpty(), until, how)

    companion object {
        /** So exact is what we know of the server's clock, and what it reads from the terminal. */
        const val SOON_MS: Long = 3_000
        /** After that it is no news any more. */
        const val NEWS_MS: Long = 3_600_000
        /** The only kind of question that says it ends, and how: "Claude Code will automatically block this request". */
        private const val ENDS = "permission"
    }
}
