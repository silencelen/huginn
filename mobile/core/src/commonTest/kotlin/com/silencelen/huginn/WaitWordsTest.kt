package com.silencelen.huginn

import com.silencelen.huginn.data.AlwaysAllowed
import com.silencelen.huginn.data.AnswerResult
import com.silencelen.huginn.data.QuestionOver
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionAsks
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.AlwaysAllow
import com.silencelen.huginn.ui.PlanPages
import com.silencelen.huginn.ui.PromptGate
import com.silencelen.huginn.ui.QuestionEnd
import com.silencelen.huginn.ui.QuestionEnds
import com.silencelen.huginn.ui.TimeFormat
import com.silencelen.huginn.ui.WaitWords
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WaitWordsTest {
    private val fmt = TimeFormat(0, hour24 = true)
    /** 14:32 on some day. */
    private val until = 20_000L * 86_400_000 + (14 * 60 + 32) * 60_000L

    @Test fun theLine() {
        fun at(left: Long) = WaitWords.line(until, until - left, fmt)
        assertEquals("Waits until 14:32 · 2 min left", at(120_000))
        assertEquals("Waits until 14:32 · 1 min 50 s left", at(119_999))
        assertEquals("Waits until 14:32 · 1 min left", at(60_000))
        assertEquals("Waits until 14:32 · 50 s left", at(59_000))
        assertEquals("Waits until 14:32 · seconds left", at(3_000))
        assertEquals(WaitWords.OVER_BUT, at(0))
        assertEquals(WaitWords.OPEN, WaitWords.line(null, until, fmt))
        assertEquals("Waits until 2:32 pm · 3 h left", WaitWords.line(until, until - 3 * 3_600_000 - 5, TimeFormat(0, hour24 = false)))
    }

    /** It never says that there is more time than there is, wakes only where the words change, and a screen reader hears two sentences in all. */
    @Test fun allTheWayDown() {
        var now = until - 7_300_000
        val said = mutableListOf<String>()
        val spoken = mutableListOf<String>()
        while (true) {
            said += WaitWords.line(until, now, fmt)
            spoken += WaitWords.spoken(until, now, fmt)
            val next = WaitWords.nextIn(until, now) ?: break
            assertEquals(said.last(), WaitWords.line(until, now + next - 1 - (if (next <= 20) next - 1 else 0), fmt))
            now += next
        }
        assertEquals(WaitWords.OVER_BUT, said.last())
        assertEquals(said.distinct(), said)
        assertTrue(said.size < 80, "${said.size}")
        assertEquals(listOf("Waits until 14:32", WaitWords.OVER_BUT), spoken.distinct())
        assertTrue(said.all { line -> WaitWords.all(fmt).any { it.length >= line.length } })
    }

    private fun bash(id: String, until: Long?) = SessionQuestion(id = id, kind = "permission", toolName = "Bash", fingerprint = "f$id", bound = true, waitsUntil = until,
        input = buildJsonObject { put("command", JsonPrimitive("rm $id")) })

    @Test fun aQuestionThatEndsByItself() {
        val q = bash("a", until)
        // It still stood there when its time was up.
        val on = QuestionEnds().sees(q, until - 60_000).sees(q, until)
        assertEquals(QuestionEnd("a:fa", "Bash: rm a", until, QuestionEnd.How.UNANSWERED), on.sees(null, until + 400).end)
        assertEquals("Nobody answered by 14:32. Claude Code blocked it: it did not run.", WaitWords.ended(on.sees(null, until + 400).end!!, fmt))
        // Somebody answered it, here or on another device, while there was time.
        assertNull(QuestionEnds().sees(q, until - 60_000).sees(null, until - 20_000).end)
        assertNull(on.answered(q).sees(null, until).end)
        // Nobody looked at its end, be that for a second or for an hour: it may have been answered elsewhere.
        for (later in listOf(1_000L, 14_000L, 3_600_000L)) assertEquals("This question is over. It waited until 14:32.",
            WaitWords.ended(QuestionEnds().sees(q, until - 5_000).sees(null, until + later).end!!, fmt))
        assertNull(on.sees(null, until + 3_600_001).end, "no news any more")
        // One without an end says nothing of the kind.
        assertNull(QuestionEnds().sees(bash("b", null), 0).sees(null, until).end)
        // The next question takes its place, and once closed it stays away.
        val over = on.sees(null, until)
        assertNull(over.sees(bash("c", null), until + 1).end)
        assertNull(over.closed().sees(null, until + 5_000).end)
        assertEquals(over, over.sees(null, until + 9_000))
    }

    @Test fun anAnswerThatCameTooLate() {
        val q = bash("a", until)
        val late = QuestionEnds().sees(q, until + 100).refused(q, until + 300)!!
        assertEquals("Your answer came too late. Claude Code had blocked it at 14:32: it did not run.", WaitWords.ended(late.end!!, fmt))
        // Not seen at its end: that it was over is all that is known.
        assertEquals("Your answer did not count. This question was over: it waited until 14:32.", WaitWords.ended(QuestionEnds().sees(q, until - 5_000).refused(q, until + 300)!!.end!!, fmt))
        assertEquals(late.end, late.sees(q, until + 500).sees(null, until + 700).end)
        // Refused in good time: somebody else was faster, and that is said as before.
        assertNull(QuestionEnds().refused(q, until - 60_000))
        assertNull(QuestionEnds().refused(bash("b", null), until))
    }

    /** The countdown comes a moment after the question: the very same one is not another. */
    @Test fun theTimeIsKnownLater() {
        val e = QuestionEnds().sees(bash("a", null), until - 100_000).sees(bash("a", until), until - 90_000)
        assertEquals(QuestionEnd.How.UNANSWERED, e.sees(bash("a", until), until).sees(null, until + 1).end?.how)
    }

    /** The dialog is gone a moment before its question is off the list, and the time with it. Gone earlier, a key has stopped the clock. */
    @Test fun theTimeIsGoneBeforeTheQuestion() {
        val on = QuestionEnds().sees(bash("a", until), until - 60_000)
        assertEquals(QuestionEnd.How.UNANSWERED, on.sees(bash("a", null), until + 200).sees(null, until + 1_500).end?.how)
        val stopped = on.sees(bash("a", null), until - 40_000).sees(bash("a", null), until + 200)
        assertNull(stopped.sees(null, until + 1_500).end, "it waited without an end")
        assertNull(stopped.refused(bash("a", null), until + 1_500))
    }

    /** What the server says of its end counts, whatever was seen or not here. */
    @Test fun theServersWordComesFirst() {
        fun over(how: String) = listOf(QuestionOver("other", "answered", 1), QuestionOver("a", how, until + 40))
        val (missed, stood) = QuestionEnds().sees(bash("a", until), until - 9_000).let { it to it.sees(bash("a", until), until) }
        for (on in listOf(missed, stood)) {
            assertEquals(QuestionEnd.How.UNANSWERED, on.sees(null, until + 900, over("blocked")).end?.how)
            assertNull(on.sees(null, until + 900, over("answered")).end)
            assertNull(on.sees(null, until + 900, over("refused")).end)
            assertEquals(QuestionEnd.How.OVER, on.sees(null, until + 900, over("vanished")).end?.how, "a word from later on")
            // It comes one answer later.
            assertEquals(QuestionEnd.How.UNANSWERED, on.sees(null, until + 900).sees(null, until + 1_800, over("blocked")).end?.how)
        }
        assertNull(missed.sees(null, until + 900).sees(null, until + 1_800, over("answered")).end)
        assertNull(missed.closed().sees(null, until + 900).closed().sees(null, until + 1_800, over("blocked")).end, "closed is closed")
        // That of an answer: the same. The time was up by the clock, and still somebody else had been faster.
        fun said(ended: String?, error: String = "that question is no longer waiting") = AnswerResult(reason = "gone", ended = ended, error = error)
        val q = bash("a", until)
        assertEquals(QuestionEnd.How.LATE, missed.refused(q, until - 200, said("blocked"))?.end?.how)
        for (on in listOf(missed, stood)) for (r in listOf(said("answered"), said("refused"), said(null, "that question has already been answered"))) assertNull(on.refused(q, until + 900, r))
        // One without a known time that was blocked all the same.
        assertEquals(QuestionEnd("b:fb", "Bash: rm b", until + 40, QuestionEnd.How.UNANSWERED),
            QuestionEnds().sees(bash("b", null), until - 9_000).sees(null, until + 900, listOf(QuestionOver("b", "blocked", until + 40))).end)
    }

    /**
     * The dialog stood there past its end, somebody answered it at the keyboard, and it ran. A server that says how questions end does so a
     * moment after the question is gone: until then nobody knows, and "it did not run" would be wrong.
     */
    @Test fun aServerThatSaysHowTheyEndIsWaitedFor() {
        fun over(how: String) = listOf(QuestionOver("a", how, until + 9_000))
        val stood = QuestionEnds().sees(bash("a", until), until - 9_000, emptyList()).sees(bash("a", until), until + 8_000, emptyList())
        val gone = stood.sees(null, until + 9_000, emptyList())
        assertEquals(QuestionEnd.How.OVER, gone.end?.how)
        assertNull(gone.sees(null, until + 10_000, over("answered")).end)
        assertEquals(QuestionEnd.How.UNANSWERED, gone.sees(null, until + 10_000, over("blocked")).end?.how)
        // Its word is heard as well while the next question is on the card, and once that one has gone.
        val b = bash("b", null)
        val next = stood.sees(b, until + 9_000, emptyList())
        assertEquals("a:fa" to QuestionEnd.How.OVER, next.end?.let { it.key to it.how })
        assertEquals(QuestionEnd.How.UNANSWERED to b, next.sees(b, until + 10_000, over("blocked")).let { it.end?.how to it.on })
        assertNull(next.sees(b, until + 10_000, over("answered")).end)
        assertNull(next.sees(null, until + 10_000, over("answered")).end)
        // What was read off the dialog, with a server that said nothing of it, goes as well once one says otherwise. A late answer stays one.
        val read = QuestionEnds().sees(bash("a", until), until + 8_000).sees(null, until + 9_000)
        assertEquals(QuestionEnd.How.UNANSWERED, read.end?.how)
        assertNull(read.sees(null, until + 10_000, over("answered")).end)
        val late = stood.refused(bash("a", until), until + 9_000, AnswerResult(reason = "gone", ended = "blocked"))
        assertEquals(QuestionEnd.How.LATE, late?.sees(null, until + 10_000, over("blocked"))?.end?.how)
        // Refused, and why it was over the server says only later.
        val missed = stood.refused(bash("a", until), until + 9_000)!!.sees(null, until + 9_100, emptyList())
        assertEquals(QuestionEnd.How.MISSED, missed.end?.how)
        assertEquals(QuestionEnd.How.LATE, missed.sees(null, until + 10_000, over("blocked")).end?.how)
        assertEquals(QuestionEnd.How.MISSED, missed.sees(null, until + 10_000, over("answered")).end?.how)
    }

    /** Only the permission says that it is blocked. Of another kind that waits only so long it is known that it is over. */
    @Test fun anotherKindOfQuestionIsOverAndNoMore() {
        val q = bash("a", until).copy(kind = "plan")
        val on = QuestionEnds().sees(q, until + 100)
        assertEquals(QuestionEnd.How.OVER, on.sees(null, until + 900).end?.how)
        assertEquals(QuestionEnd.How.MISSED, on.refused(q, until + 900)?.end?.how)
    }

    @Test fun twoThatWait() {
        val (a, b) = bash("a", until) to bash("b", null)
        val on = QuestionEnds().sees(a, until - 9_000, all = listOf(a, b)).sees(a, until + 10, all = listOf(a, b))
        // Another one is on the card now, and the first still waits.
        assertNull(on.sees(b, until + 500, all = listOf(b, a)).end)
        val told = on.sees(b, until + 500, all = listOf(b))
        assertEquals("a:fa" to b, told.end?.key to told.on)
        assertEquals(told, told.sees(b, until + 9_000, all = listOf(b)))
        assertEquals("a:fa", told.sees(null, until + 20_000).end?.key, "b was answered, and nobody has closed what is said of a")
        assertNull(told.sees(null, until + 20_000).sees(bash("c", null), until + 30_000).end, "the next one takes its place")
    }

    @Test fun whatANoticeSaysOfARefusal() {
        fun said(ended: String? = null, reason: String = "gone", error: String = "x") = AnswerResult(reason = reason, ended = ended, error = error)
        assertEquals("Your answer came too late. Claude Code had blocked it at 14:32: it did not run.", WaitWords.late(until, until + 5, fmt, said("blocked")))
        assertEquals("Your answer came too late. Claude Code had blocked it: it did not run.", WaitWords.late(null, until + 5, fmt, said("blocked")))
        assertEquals("Your answer did not count. This question was over: it waited until 14:32.", WaitWords.late(until, until + 5, fmt, said()))
        // The server's words: it was in time, somebody was faster, or it was refused for another reason.
        for (r in listOf(said("answered"), said("refused"), said(error = "that question has already been answered"), said(reason = "unsupported"))) assertNull(WaitWords.late(until, until + 5, fmt, r))
        assertNull(WaitWords.late(until, until - 1, fmt, said()))
        assertNull(WaitWords.late(null, until, fmt, said()))
    }

    @Test fun theRow() {
        val s = Session(name = "alex", state = "attention", asks = SessionAsks("Wants to run a command:\n\u202Enpm  test", until - 240_000))
        assertEquals("Wants to run a command: ⟨U+202E⟩npm test", PromptGate.rowAsk(s))
        assertEquals("since 14:28", PromptGate.rowSince(s, until, fmt))
        assertEquals("for 2 days", PromptGate.rowSince(s, until + 2 * 86_400_000, fmt))
        assertEquals("until 14:32", PromptGate.rowSince(s.copy(asks = s.asks!!.copy(waitsUntil = until)), until - 1_000, fmt))
        assertEquals("since 14:28", PromptGate.rowSince(s.copy(asks = s.asks!!.copy(waitsUntil = until)), until, fmt))
        assertNull(PromptGate.rowAsk(s.copy(state = "running")))
        assertNull(PromptGate.rowAsk(s.copy(needs = "account")))
        assertNull(PromptGate.rowAsk(s.copy(asks = null)))
        assertNull(PromptGate.rowSince(s.copy(asks = null), until, fmt))
    }

    @Test fun howLongAPlanIs() {
        assertEquals(listOf("about 12 pages", "about 1 page", "less than a page", "about 1,200 pages"), listOf(23_456, 2_100, 900, 2_400_000).map(PlanPages::words))
    }

    @Test fun whatAlwaysAllowAllowsInTheServersWords() {
        val offered = listOf(buildJsonObject { put("type", JsonPrimitive("somethingNew")) })
        val q = bash("a", null).copy(suggestions = offered)
        // An older server says nothing of it: the app's own words, which do not know this one.
        assertEquals(AlwaysAllow(listOf("""{"type":"somethingNew"}"""), false, AlwaysAllow.UNKNOWN), AlwaysAllow.of(q))
        assertEquals(AlwaysAllow(listOf("npm test, until this session ends"), true, "It also allows:"),
            AlwaysAllow.of(q.copy(always = AlwaysAllowed(true, "It also allows:", listOf("npm test, until this session ends")))))
        // Not known, or nothing in it: it says so and never looks like something that is.
        val unknown = AlwaysAllow.of(q.copy(always = AlwaysAllowed(false, "", listOf("{…}"))))!!
        assertEquals(listOf(false, AlwaysAllow.UNKNOWN), listOf(unknown.known, unknown.lead))
        assertEquals(listOf(offered[0].toString()), AlwaysAllow.of(q.copy(always = AlwaysAllowed(true, "It allows:", emptyList())))!!.lines)
        assertNotEquals(true, AlwaysAllow.of(q.copy(always = AlwaysAllowed(true, "It allows:", emptyList())))!!.known)
        assertNull(AlwaysAllow.of(bash("a", null)))
    }
}
