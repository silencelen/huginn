package com.silencelen.huginn

import com.silencelen.huginn.data.Message
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.Written
import kotlin.test.Test
import kotlin.test.assertEquals

class WrittenTest {
    private fun rows(vararg of: Pair<String, String>) = of.mapIndexed { i, (kind, text) -> TranscriptEvent(seq = i + 1, kind = kind, ts = 100L + i, text = text) }
    private val asked = "user" to "When are they ripe?"
    private val look = "I look at the trees."
    private fun Written.says() = parts.joinToString(" | ")

    @Test fun a_part_stays_until_the_conversation_has_it() {
        val w = Written() + look + "In August.\n"
        assertEquals("$look | In August.", w.says())
        assertEquals(w, w.landed(rows(asked), w), "a page that does not have them")
        assertEquals("In August.", w.landed(rows(asked, "assistant" to look, "tool" to ""), w).says())
        assertEquals("", w.landed(rows(asked, "assistant" to look, "assistant" to "In August."), w).says())
        assertEquals("In August.", w.without(rows(asked, "assistant" to look)).says(), "and the screen does not show it twice, whichever comes first")
    }

    /** It is further up than the page goes. */
    @Test fun with_one_those_before_it_are_there_as_well() { val w = Written() + look + "In August."; assertEquals("", w.landed(rows("tool" to "", "assistant" to "In August."), w).says()) }

    @Test fun what_was_said_in_an_answer_before_is_another() {
        val w = Written() + "Done."
        assertEquals("Done.", w.landed(rows("user" to "Water them.", "assistant" to "Done.", "user" to "And again."), w).says())
        val waits = TranscriptEvent(seq = 3, kind = "user", text = "And the pears.", queued = true)
        assertEquals("", w.landed(rows("user" to "And again.", "assistant" to "Done.") + waits, w).says(), "a message that waits is none of the next answer")
    }

    @Test fun a_page_takes_nothing_that_was_finished_after_it_was_asked_for() {
        val first = Written() + "Eight."; val both = first + "Eight."
        assertEquals("Eight.", both.landed(rows(asked, "assistant" to "Eight."), first).says())
        assertEquals("Eight. | Eight.", both.landed(rows(asked, "assistant" to "Eight."), Written()).says())
    }

    /** A page that has the first of them does not have the second. */
    @Test fun the_same_words_may_be_said_again() {
        val runs = "assistant" to "It still runs."; val call = "tool" to ""
        val once = (Written() + "It still runs.").let { it.landed(rows(asked, runs), it) }; assertEquals("", once.says())
        val twice = once + "It still runs."
        assertEquals("It still runs.", twice.landed(rows(asked, runs, call), twice).says())
        assertEquals("", twice.landed(rows(asked, runs, call, runs), twice).says())
        assertEquals("", twice.landed(rows(call, runs), twice).says(), "a page that begins in the middle of the answer")
        assertEquals("It still runs.", twice.ended().without(rows(asked, runs, call)).says(), "the last one of all")
        assertEquals("It still runs.", (Written() + "It still runs." + "It still runs.").ended().without(rows(asked, runs, call)).says(), "the last two")
        val next = twice.ended() + "It still runs."
        assertEquals("", next.landed(rows(asked, runs, call, runs, "user" to "And now?", runs), next).says(), "in the next answer it is the first")
    }

    /** The next answer begins at once where a message waited, and nobody says here that the one before is over. */
    @Test fun what_the_answer_before_said_does_not_count_in_this_one() {
        val first = (Written() + look).let { it.landed(rows(asked, "assistant" to look), it) } + look
        assertEquals(look, first.landed(rows(asked, "assistant" to look, "user" to "And the pears?"), first).says(), "it is not there yet")
        assertEquals("", first.landed(rows(asked, "assistant" to look, "user" to "And the pears?", "assistant" to look), first).says())
        val twice = first.landed(rows(asked, "assistant" to look, "user" to "And the pears?", "assistant" to look), first) + look
        assertEquals(look, twice.without(rows(asked, "assistant" to look, "user" to "And the pears?", "assistant" to look)).says(), "said again in that one, it is the second")
    }

    /** The link went away in the middle of a part, and is back. */
    @Test fun half_of_a_part_goes_on_or_is_finished() {
        val w = Written() + look
        assertEquals(w, w.again("", "In Aug", next = false)); assertEquals(w, w.again("In Aug", "In August, mos", next = false), "the same one goes on")
        for (now in listOf("", "And the pears")) {
            val back = w.again("In Aug", now, next = false); assertEquals("$look | In Aug", back.says())
            assertEquals("", back.without(rows(asked, "assistant" to look, "assistant" to "In August.")).says(), "the page has the whole of it")
            assertEquals("", back.landed(rows(asked, "assistant" to look), back).says(), "the one that was asked for then is believed")
            val again = back.landed(rows(asked), back) + look
            assertEquals("", again.without(rows(asked, "assistant" to look)).says(), "what was never there does not count as said")
        }
    }

    /** A message waited, and its run began while the link was away. */
    @Test fun what_the_run_before_had_finished_does_not_stand_under_the_next_question() {
        val before = rows(asked); val page = rows(asked, "assistant" to look, "user" to "And the pears?")
        val w = (Written() + look).again("", "", next = true); assertEquals(look, w.without(before).says(), "until the page is there")
        assertEquals("", w.landed(page, w).says())
        assertEquals("", (Written() + look).again("In Aug", "And the pears", next = true).let { it.landed(page, it) }.says())
        // It was sent from here, and the page does not have it yet: the record does.
        assertEquals(Written(), Written().again("In Aug", "In August, mos", next = true), "the answer that has begun goes on")
        fun record(vararg at: Long) = at.map { Message(type = "user", text = "x", ts = it) }
        assertEquals(listOf(false, false, true, false, false), listOf(Written.nextBegan(before, record(100)), Written.nextBegan(before, record(98)), Written.nextBegan(before, record(99, 103)), Written.nextBegan(emptyList(), record(103)), Written.nextBegan(before, emptyList())))
        val waits = TranscriptEvent(seq = 9, kind = "user", ts = 102, text = "And the pears?", queued = true)
        assertEquals(listOf(true, false), listOf(Written.nextBegan(before + waits, record(103)), Written.nextBegan(before + waits, record(100))), "one that waits is not asked yet")
    }

    /** The link was gone for so long that nobody tried any more, and is back. */
    @Test fun one_that_was_given_up_goes_on_where_it_was() {
        val w = Written() + look; val asked = rows(asked)
        for (up in listOf(w.givenUp("In Aug"), w.givenUp("In Aug").givenUp(""))) {
            assertEquals("$look | In Aug", up.says()); assertEquals("", up.landed(asked, up).says(), "nobody found that it goes on, and the page tells of it")
            assertEquals(w, up.again("", "In August, mos", next = false), "the half is being written again, and the one before is not in the page yet")
            assertEquals("", up.again("", "", next = false).let { it.landed(asked, it) }.says(), "the half is finished, and the page is believed")
            assertEquals("", up.again("", "", next = true).let { it.landed(asked, it) }.says(), "the next one runs")
        }
        // Nothing was begun: what comes now may be the call after it.
        assertEquals(w, w.givenUp("").again("", "", next = false)); assertEquals(w, w.givenUp("").again("", "And the pears", next = false))
        assertEquals("", w.givenUp("").again("", "", next = true).let { it.landed(asked, it) }.says())
        // A page has landed, or another run has begun: that one is over.
        val later = w.givenUp("In Aug").let { it.landed(asked, it) }; assertEquals("", later.again("", "", next = false).says())
        assertEquals(look, (w.givenUp("").ended() + look).let { it.landed(asked, w.ended()) }.again("", "", next = false).says())
    }

    /** Stopped, for one: Claude Code never writes that message down. */
    @Test fun of_a_run_that_is_over_nothing_more_comes() {
        val w = (Written() + look).ended()
        assertEquals(look, w.without(rows(asked)).says(), "until the page is there that was asked for after it")
        assertEquals("", w.landed(rows(asked), w).says())
        assertEquals("And the pears in September.", (w + "And the pears in September.").landed(rows(asked), w).says(), "this one is of the run after it")
        assertEquals(look, w.landed(rows(asked), Written() + look).says(), "that page was asked for while it ran")
    }

    /** The link broke off in the middle of one. And what the app makes of a stop has all of them in one. */
    @Test fun half_of_one_and_several_in_one() {
        assertEquals("", (Written() + "In Aug").ended().without(rows(asked, "assistant" to "In August.")).says())
        assertEquals("In Aug", (Written() + "In Aug").without(rows(asked, "assistant" to "In August.")).says(), "one that is finished is not the beginning of another")
        val stopped = rows(asked) + TranscriptEvent(seq = -1_000, kind = "assistant", text = "$look\n\nIn Aug")
        assertEquals("", (Written() + look + "In Aug").without(stopped).says())
    }

    @Test fun what_a_helper_says_and_what_has_no_words_is_none() {
        assertEquals(Written(), Written() + "" + " \n")
        assertEquals("Done.", (Written() + "Done.").without(rows(asked) + TranscriptEvent(seq = 2, kind = "assistant", text = "Done.", sidechain = true)).says())
    }

    /** The list's rows are known by these: none gets the number of another. */
    @Test fun each_keeps_its_number() {
        val w = Written() + look + "In August."; val later = w.landed(rows(asked, "assistant" to look), w) + "And the pears in September."
        assertEquals(listOf(1, 2), later.parts.indices.map { later.gone + it })
        assertEquals(3 to emptyList(), later.ended().let { it.landed(emptyList(), it) }.let { it.gone to it.parts })
    }
}
