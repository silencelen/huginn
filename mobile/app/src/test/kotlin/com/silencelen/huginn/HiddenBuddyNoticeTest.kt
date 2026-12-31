package com.silencelen.huginn

import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.PromptHeader
import com.silencelen.huginn.data.PromptOption
import com.silencelen.huginn.notify.answerButtonsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What stands on the buttons of a question's notice is chosen in one place ([com.silencelen.huginn.notify.AnswerButtons]), whoever the notice is from. */
class HiddenBuddyNoticeTest {
    @Test
    fun `no notice has a button that says a part of what it gives leave for`() {
        val post = AppSource.read("notify/SessionWatchWorker.kt")
        assertTrue("NoticeRoom(context, face = builder.wears()).takeIf { it.holds(title, text) }" in post)
        assertTrue("for (a in AnswerButtons.of(answers.map { Ask.Answer(it.number, it.label, it.goesOn) }, room.row, room::wide)) {" in post)
        assertTrue("if (a == AskTurns.MORE) { under += a.label to pending; continue }" in post)
        // The buddy's face goes in first where there is one: it takes its part of the room.
        val dressed = post.indexOf("dress?.invoke(builder)")
        assertTrue(dressed >= 0 && dressed < post.indexOf("NoticeRoom(context, face = builder.wears())"))
        // The buddy is hidden while a question stands, and this notice takes its place.
        val hides = AppSource.slice(AppSource.read("notify/WatchNotifier.kt"), "suspend fun buddyShown(", "else if (settings.buddyMet")
        assertTrue("AnswerOption(it.number, it.label, it.goesOn)" in hides)
    }

    /** A yes stood under a bare "Do you want to proceed?". What it says, and when there is an answer to that, is in the core's PermissionNoticeWordsTest. */
    @Test
    fun `a notice that this phone makes by itself says what is asked for and has an answer only under all of that`() {
        val post = AppSource.slice(AppSource.read("notify/WatchNotifier.kt"), "WatchCycle.needsYouTitle(name, projects[name])", "posted++")
        assertTrue("                ask.text,\n" in post)
        assertTrue("answerButtonsFor(prompt).takeIf { ask.answers.isNotEmpty() }.orEmpty()" in post)
    }

    @Test
    fun `an answer that goes on under itself is known as one and a row of Claude Code's own is none`() {
        val body = "Bash command\n\nrm build/a.o\n\nDo you want to proceed?\n2. Yes, and allow:\n   rm *"
        val options = listOf(PromptOption(1, "Yes"), PromptOption(2, "Yes, and allow:"), PromptOption(3, "No"), PromptOption(4, "Type something.", extra = true))
        val prompt = PanePrompt(question = "Do you want to proceed?", body = body, fingerprint = "fp", options = options)
        assertEquals(listOf(1 to false, 2 to true, 3 to false), answerButtonsFor(prompt).map { it.number to it.goesOn })
    }

    /** A tap would give the next question an answer as well. */
    @Test
    fun `several questions in one have no buttons`() {
        val prompt = PanePrompt(question = "Which one?", fingerprint = "fp", options = listOf(PromptOption(1, "Red"), PromptOption(2, "Blue")), headers = listOf(PromptHeader("Colour"), PromptHeader("Size")))
        assertTrue(answerButtonsFor(prompt).isEmpty())
    }
}
