package com.silencelen.huginn.ui

import com.silencelen.huginn.data.ChatDetail
import com.silencelen.huginn.data.Message
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage

/**
 * Where somebody stopped a chat, said in its conversation and quietly: a Stop does what it was pressed for, and is no error.
 *
 * Claude Code writes the end of a stopped run into its transcript or does not, as it happens to be killed, and never what it had written of
 * an answer by then. The server's own record of the chat ([Message]) has both: the unfinished answer (`partial`) and an `error` that says
 * `cancelled`. [withStops] puts them where they belong, so that they stand there while one looks and after the chat is opened again.
 */
object ChatStops {

    const val YOU: String = "You stopped this"

    /** A run of a Round ends at its time limit by the same road, and there nobody has stopped anything. */
    const val SOMETHING: String = "This run was stopped"

    /** The server's word for a stop, in its record and on its stream. */
    private const val WORD = "cancelled"

    fun isStop(text: String?): Boolean = text?.trim() == WORD

    /** What Claude Code writes as if the person had said it, when they press Esc or Stop. */
    private val INTERRUPTED = setOf("[Request interrupted by user]", "[Request interrupted by user for tool use]")

    fun isInterruption(ev: TranscriptEvent): Boolean = ev.kind == "user" && ev.text?.trim() in INTERRUPTED

    /**
     * An open chat as both apps draw it: its [page], and what only its record ([chat]) says.
     *
     * @param gone the page is empty because Claude Code has deleted the transcript: nothing is made up for it.
     * @param sending see [withStops].
     */
    fun conversation(page: TranscriptPage?, chat: ChatDetail?, gone: Boolean, sending: String? = null): List<TranscriptEvent> = withStops(
        page?.events ?: emptyList(), chat?.messages ?: emptyList(), round = chat?.roundId != null,
        whole = page != null && page.windowStart == 0L && !gone, sending = sending,
    )

    /**
     * [events] with every stop in [record] at its time. Of a stop before the first of them nothing is said: it is on an earlier page.
     *
     * An answer whose words the transcript has as well stands there once: the run can have been stopped in the moment it was through. And a
     * message that was stopped before Claude Code had written anything down stands there as the server has it, or its words would be gone.
     * So does one whose run failed before that, with the reason, and what a run had written of an answer that failed. Of any other failure nothing is added.
     *
     * @param whole there is no earlier page: [events] begin where the chat does. Then a stop before the first of them is said as well, and of
     *   a chat Claude Code has written nothing of yet, the record is what there is ([fromRecord]), and what waits comes after it.
     * @param sending a message on its way, which the view shows by itself.
     */
    fun withStops(events: List<TranscriptEvent>, record: List<Message>, round: Boolean = false, whole: Boolean = false, sending: String? = null): List<TranscriptEvent> {
        val note = if (round) SOMETHING else YOU
        val page = inWords(if (whole && events.all { it.queued }) fromRecord(record, sending) + events else events, note)
        if (page.isEmpty() || record.none { it.type == "error" }) return page
        var out = page
        val added = HashSet<Int>()
        record.forEachIndexed { n, m ->
            if (m.type != "error" || m.ts <= 0) return@forEachIndexed
            val why = if (isStop(m.text)) note else m.text
            // It is on the page already, where that is the record itself.
            if (out.any { it.kind == "system" && it.text == why && it.ts == m.ts && it.seq !in added }) return@forEachIndexed
            val next = record.subList(n + 1, record.size).firstOrNull { it.type == "user" }?.takeIf { it.ts == m.ts }?.text?.trim()
            val end = out.indexOfFirst { ev ->
                val ts = ev.ts
                ev.queued || ts != null && (ts > m.ts || ts == m.ts && ev.seq !in added && (ev.kind == "system" || ev.kind == "user" && next != null && ev.text?.trim() == next))
            }.let { if (it < 0) out.size else it }
            if (end == 0 && !whole) return@forEachIndexed
            val asked = record.subList(0, n).lastOrNull { it.type == "user" || it.type == "result" || it.type == "error" }
                ?.takeIf { it.type == "user" && !it.text.isNullOrBlank() && it.ts > 0 && out.none { ev -> ev.seq !in added && leftBy(it, m, ev) } }
            val question = out.subList(0, end).indexOfLast { it.kind == "user" && !it.sidechain && !isInterruption(it) }
            val turn = if (asked != null) emptyList() else out.subList(question + 1, end)
            // Where the page begins in the middle of the answer, what was finished before its first row is further up, and not missing.
            val from = (if (asked != null || question >= 0 || whole) null else page.firstNotNullOfOrNull { it.ts }) ?: -1
            // What had been written by then: a message goes into the transcript once the whole of it is there, so that can lack what was finished before the last as well.
            val begun = record.subList(0, n).takeLastWhile { it.type == "assistant" || it.type == "tool" }
                .filter { it.type == "assistant" && (it.partial || it.ts > from) }.mapNotNull { it.text?.trim()?.ifEmpty { null } }
                .takeLastWhile { words -> turn.none { it.kind == "assistant" && !it.sidechain && it.text.orEmpty().contains(words) } }.joinToString("\n\n").ifEmpty { null }
            if (asked == null && begun == null && !isStop(m.text)) return@forEachIndexed
            val said = turn.any(::isInterruption)
            val more = listOfNotNull(
                asked?.let { TranscriptEvent(seq = seqOf(m.ts, 2), kind = "user", ts = it.ts, text = it.text) },
                begun?.let { TranscriptEvent(seq = seqOf(m.ts, 0), kind = "assistant", ts = m.ts, text = it) },
                if (said) null else TranscriptEvent(seq = seqOf(m.ts, 1), kind = "system", ts = m.ts, text = why),
            )
            // Before the line that says so, where Claude Code wrote one.
            val at = if (said) out.subList(0, end).indexOfLast(::isInterruption) else end
            if (more.isNotEmpty()) out = out.subList(0, at) + more + out.subList(at, out.size)
            more.mapTo(added) { it.seq }
        }
        return out
    }

    /**
     * Its stops said in words. A chat on another computer, and one whose session has no name yet, have the record itself for their page, and
     * that may be here before the record is.
     */
    private fun inWords(page: List<TranscriptEvent>, note: String): List<TranscriptEvent> =
        if (page.none { it.kind == "system" && isStop(it.text) }) page else page.map { if (it.kind == "system" && isStop(it.text)) it.copy(text = note) else it }

    /** Whether [ev] is something the run of [asked], which ended with [stop], left in the transcript: its question, or whatever came after it. */
    private fun leftBy(asked: Message, stop: Message, ev: TranscriptEvent): Boolean {
        val ts = ev.ts ?: return ev.kind == "user" && ev.text?.trim() == asked.text?.trim()
        if (ev.queued || ts > stop.ts || ts == stop.ts && ev.kind == "system") return false
        return ts > asked.ts || ts == asked.ts && ev.kind == "user"
    }

    /**
     * A chat as the server has written it down itself: all there is while Claude Code has no session for it yet, and all there ever will be
     * when its first run is stopped, or fails, before that. The message in [sending] is left out until something has come of it. What the
     * server says itself is in there, too, such as what it did not send because of a stop, with the words of it.
     */
    private fun fromRecord(record: List<Message>, sending: String?): List<TranscriptEvent> {
        val from = if (sending != null && record.lastOrNull()?.let { it.type == "user" && ScratchpadRules.says(it.text, sending) } == true) record.dropLast(1) else record
        return from.mapIndexedNotNull { n, m ->
            val kind = when (m.type) { "user", "assistant", "tool", "system" -> m.type; "error" -> "system"; else -> null }
            kind?.let { TranscriptEvent(seq = -MADE - n, kind = it, ts = m.ts.takeIf { ts -> ts > 0 }, text = m.text.takeIf { _ -> m.type != "tool" }, name = m.name, input = m.input, ok = m.ok) }
        }
    }

    /** Whether something has come of [text], the last message in [record] that says that: it was stopped, or it failed. */
    fun over(record: List<Message>, text: String): Boolean {
        val at = record.indexOfLast { it.type == "user" }
        return at >= 0 && ScratchpadRules.says(record[at].text, text) && record.subList(at + 1, record.size).any { it.type == "error" || it.type == "result" }
    }

    /** The same from one page to the next, and none that a page has: those count up from 1, and what an app adds has small negative ones. */
    private fun seqOf(ts: Long, which: Int): Int = -((ts % 500_000_000L) * 4 + which + 1_000).toInt()

    /** Below what an app adds by itself, and above those of [seqOf]. */
    private const val MADE = 100
}
