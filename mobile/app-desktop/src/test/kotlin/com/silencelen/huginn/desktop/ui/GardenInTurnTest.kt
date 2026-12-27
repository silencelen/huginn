package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.GardenSaid
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The rockets, what an old one tells, a visit of Huginn's and the buddy's own story, where there is more than one of them on the same evening: one after the other. */
@OptIn(ExperimentalTestApi::class)
class GardenInTurnTest : GardenRig() {
    private val told get() = asked.count { it == "/v1/garden/telling" }
    private fun ComposeUiTest.guests() = listOf(1, 2).filter { there("guest$it") }
    private val onCard get() = (visit.card as? GardenCard.Telling)?.telling?.day == itsTelling.day

    private fun evening() {
        night = true
        telling = itsTelling
    }

    /** Whether Huginn is there as it sits, with nothing before it. */
    private fun ComposeUiTest.sitsThere(): Boolean {
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        val inks = listOf(SITS, LISTENS, SAYS).map { Color(0xFF000000 or it.drop(1).toLong(16)) }
        return (68..89 step 3).all { y -> (216..236 step 4).all { x -> spot(x, y).let { all[it.x.toInt(), it.y.toInt()] } in inks } }
    }

    @Test
    fun `the rockets are over before it begins and Huginn sits there all the while`() = runComposeUiTest {
        evening()
        // All of them open right behind where it sits.
        rockets = itsRockets.let { it.copy(opens = it.opens.map { one -> one.copy(at = listOf(226, 78)) }) }
        huginn = comesBy.copy(now = false)
        atHome = tells
        show()
        val seen = ArrayList<String>()
        var n = 0
        watch(90_000, "both are over", look = {
            val now = when {
                there("rockets.now") || there("rockets.lit") || there("bursts") -> "rockets"
                guests().isNotEmpty() || there("tells") -> "tells"
                else -> null
            }
            assertFalse(now == "rockets" && (guests().isNotEmpty() || there("tells")), "one after the other")
            if (now != null && seen.lastOrNull() != now) seen += now
            if (now != null) assertFalse(listOf(GardenSaid.HUGINN, GardenSaid.BUDDY).any { who -> listOf("rain", "book").any { there("said.$who.$it") } }, "nobody says anything else meanwhile")
            // As they see it, and where they do.
            if (n++ % 30 == 0 && spot(214, 0).x >= 0 && spot(238, 0).x < WIDE && visit.card == null) assertTrue(sitsThere(), "with nothing before it")
        }) { onCard && guests().isEmpty() }
        assertEquals(listOf("rockets", "tells"), seen)
        assertEquals(1 to 1, told to asked.count { it == "/v1/garden/rockets" })
        assertTrue(there("huginn.sits"))
        tap("card.close")
        // And now the two have their evening.
        watch(20_000, "they tell each other about the day", look = { Thread.sleep(1) }) { there("said.huginn.rain") }
    }

    @Test
    fun `Huginn comes only when all of that is over`() = runComposeUiTest {
        evening()
        huginn = comesBy
        show()
        watch(40_000, "its words", look = { assertFalse(there("huginn.flies") || there("huginn.far") || there("huginn.sits")) }) { onCard }
        watch(30_000, "they are up there again", look = { assertFalse(there("huginn.flies") || there("huginn.far") || there("huginn.sits")) }) { guests().isEmpty() }
        pass(3_000)
        assertFalse(there("huginn.flies"), "not while they read")
        tap("card.close")
        watch(9_000, "it comes") { there("huginn.flies") }
        assertTrue(there("elder1") && there("elder2"))
    }

    @Test
    fun `its own story waits for the day and nobody tells that meanwhile`() = runComposeUiTest {
        story = itsStory
        evening()
        show()
        watch(20_000, "a cloud") { there("tells") }
        assertEquals(98f, column("tells"), 2f)
        assertFalse(visit.card is GardenCard.Story)
        watch(8_000, "its words") { onCard }
        until("the server is told") { told == 1 }
        assertEquals(0, asked.count { it.startsWith("/v1/garden/stories") })
    }
}
