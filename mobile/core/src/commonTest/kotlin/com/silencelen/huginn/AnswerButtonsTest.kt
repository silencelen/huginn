package com.silencelen.huginn

import com.silencelen.huginn.notify.AnswerButtons
import com.silencelen.huginn.notify.Ask
import com.silencelen.huginn.notify.AskTurns
import kotlin.test.Test
import kotlin.test.assertEquals

/** The buttons under a question in a notice, in a row with room for some letters. */
class AnswerButtonsTest {
    /** Each has three letters' room around its words. */
    private fun of(vararg labels: String, room: Int = 48) = AnswerButtons.of(labels.mapIndexed { n, says -> Ask.Answer(n + 1, says) }, room) { it.length + 3 }.map { it.label }

    @Test
    fun `what the row has room for is there whole and numbered as in the session`() {
        assertEquals(listOf("1. Yes", "2. No"), of("Yes", "No"))
        assertEquals(listOf("1. Yes, push them (Recommended)", "2. No"), of("Yes, push them (Recommended)", "No"))
        assertEquals(listOf("1. Yes", "2. Yes, and don't ask again", "3. No"), of("Yes", "Yes, and don't ask again", "No"))
        assertEquals(listOf(), of())
    }

    /** "Yes, and don't ask again for" was a button, and a press on it gave leave for whatever stood behind that. */
    @Test
    fun `what does not fit is not there and more says so`() {
        assertEquals(listOf("1. Yes", "3. No", "More…"), of("Yes", "Yes, and don't ask again for: npm test:*", "No"))
        assertEquals(listOf("1. Yes", "More…"), of("Yes", "No, and tell Claude what to do differently (esc)"))
        assertEquals(listOf("3. No, keep planning", "More…"), of("Yes, and auto-accept edits", "Yes, manually approve edits", "No, keep planning", room = 39))
        assertEquals(listOf("1. Red", "2. Green", "More…"), of("Red", "Green", "Blue", "None of them"), "of four, two and the way to all")
    }

    /** The mark is no part of the answer, and goes before an answer does. */
    @Test
    fun `what is advised gives its mark for the room that another needs`() {
        assertEquals(listOf("1. Yes, push them", "2. No, leave them"), of("Yes, push them (Recommended)", "No, leave them"))
        assertEquals(listOf("1. Ship now, skip the scan", "2. Wait"), of("Ship now, skip the scan (Recommended)", "Wait"))
        assertEquals(listOf("1. Yes, dismiss all three", "More…"), of("Yes, dismiss all three (Recommended)", "No, leave them", room = 40))
    }

    /** Its rest is in the row under it in the terminal, or was never sent. */
    @Test
    fun `where only the beginning of an answer is known it is on no button however much room there is`() {
        assertEquals(listOf("1. Yes", "3. No", "More…"), of("Yes", "Yes, and don't ask again for: ", "No", room = 1_000))
        val under = listOf(Ask.Answer(1, "Yes"), Ask.Answer(2, "Yes, and allow", goesOn = true), Ask.Answer(3, "No"))
        assertEquals(listOf("1. Yes", "3. No", "More…"), AnswerButtons.of(under, 1_000) { it.length }.map { it.label })
    }

    /** A press sends the number, and the way to the session is none of them. */
    @Test
    fun `each keeps its number and the way to the rest is known as that`() {
        assertEquals(listOf(1, 3), AnswerButtons.of(listOf("Yes", "Yes, and always allow access to orchard/", "No").mapIndexed { n, it -> Ask.Answer(n + 1, it) }, 48) { it.length + 3 }.filter { it != AskTurns.MORE }.map { it.number })
        assertEquals(listOf(), of("Yes, and always allow access to orchard/", room = 30), "with no answer beside it the notice itself is the way")
    }
}
