package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyHush
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.DeskAsk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val DAY = 24 * 60 * 60_000L

/** When the buddy asks whether it may go out onto the desktop. */
class DeskAskTest {
    private val now = 100 * DAY
    private val calm = BuddyState(
        available = true, sheet = BuddySheet(key = "k"),
        view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", 1, "grown", bornAt = now - DAY, mood = BuddyMood(pose = "idle", stroll = true))),
    )

    private fun BuddyState.buddy(change: (Buddy) -> Buddy) = copy(view = view!!.copy(buddy = change(view!!.buddy!!)))
    private fun asks(state: BuddyState = calm, answer: Boolean? = null, able: Boolean = true, here: Boolean = true) = DeskAsk.begins(state, answer, able, here, now)

    @Test
    fun `it asks as somebody who lives in a little world of its own`() {
        assertEquals("May I climb out of this window while you work elsewhere?", DeskAsk.WORDS)
        for (ours in listOf("desktop", "screen", "computer", "app", "huginn", "taskbar", "program")) assertFalse(Regex("\\b$ours\\b", RegexOption.IGNORE_CASE) in DeskAsk.WORDS, ours)
    }

    @Test
    fun `it asks when it has lived here for a day, and its person is here`() {
        assertTrue(asks())
        assertFalse(asks(here = false))
        assertFalse(asks(calm.buddy { it.copy(bornAt = now - DAY + 1) }))
        assertTrue(asks(calm.buddy { it.copy(bornAt = now - 30 * DAY) }))
        assertFalse(asks(calm.buddy { it.copy(bornAt = 0) }), "nobody knows since when")
    }

    @Test
    fun `answered it does not ask again, whatever the answer was`() {
        assertFalse(asks(answer = true))
        assertFalse(asks(answer = false))
    }

    @Test
    fun `where it could not go it does not ask`() = assertFalse(asks(able = false))

    @Test
    fun `it asks when it would like to go, which an older server never says`() {
        assertFalse(asks(calm.buddy { it.copy(mood = BuddyMood(pose = "idle")) }))
        assertFalse(asks(calm.buddy { it.copy(mood = null) }))
    }

    @Test
    fun `it does not ask over anything else`() {
        val view = calm.view!!
        for ((what, state) in listOf(
            "an idea" to calm.copy(view = view.copy(idea = BuddyIdea(seq = 1, text = "A bench?"))),
            "quiet" to calm.copy(view = view.copy(hush = BuddyHush(until = now + 5))),
            "an egg to hatch" to calm.copy(view = view.copy(canHatch = true)),
            "something it has just said" to calm.copy(view = view.copy(lines = listOf(BuddyLine(1, now - 1_000, "Hello.")))),
            "a pet" to calm.copy(act = BuddyAct(1, BuddyClips.PETTED, calm.sheet!!)),
            "asleep" to calm.buddy { it.copy(mood = BuddyMood(pose = "asleep", stroll = true)) },
            "on a journey" to calm.buddy { it.copy(mood = BuddyMood(pose = "away", stroll = true)) },
            "server away" to calm.copy(away = true),
            "no buddy" to calm.copy(view = view.copy(buddy = null)),
            "nothing yet" to BuddyState(),
        )) assertFalse(asks(state), what)
        assertTrue(asks(calm.copy(view = view.copy(lines = listOf(BuddyLine(1, now - DAY / 2, "Hello."))))), "what it said this morning is over")
    }
}
