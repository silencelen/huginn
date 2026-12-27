package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.GardenRockets
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What it would like to make it asks after its rockets: but not after some that nobody lights here, nor after some that are nowhere in the garden, nor an hour later. */
@OptIn(ExperimentalTestApi::class)
class GardenRocketsWaitTest : GardenRig() {
    private val told get() = asked.count { it == "/v1/garden/rockets" }
    private val wish = GardenCard.Idea(7)
    private fun ComposeUiTest.looksAt() = 140 + (size.width.value / 2f - left("silo")) / PX

    private fun wishes() { buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack"))) }
    private fun evening(on: GardenRockets) {
        night = true
        rockets = on
        wishes()
    }

    @Test
    fun `where nothing moves it asks while they stand there and a press on them does what it does`() = runComposeUiTest {
        evening(itsRockets)
        show(moves = false)
        watch(5_000, "it asks") { visit.card == wish }
        settle()
        assertTrue(there("rockets.now") && inView("rockets.now"))
        assertTrue(feet("rockets") <= node("card").fetchSemanticsNode().positionInRoot.y, "they can be seen over that")
        assertEquals(0, told)
        tap("rockets")
        assertEquals("2025-12-22", (visit.card as? GardenCard.Rockets)?.rockets?.day)
        until("the server is told") { told == 1 }
        assertFalse(there("rockets.now"))
    }

    @Test
    fun `where nothing moves it asks as well when it thinks of that while they stand there`() = runComposeUiTest {
        night = true
        show(moves = false)
        rockets = itsRockets
        keeper.look()
        until("they are there") { there("rockets.now") }
        pass(1_000)
        assertNull(visit.card)
        wishes()
        watch(5_000, "it asks") { visit.card == wish }
        assertEquals(0, told)
    }

    /** All of it so far away from where they are else. */
    private fun GardenRockets.by(columns: Int) = copy(
        at = at.let { (x, y) -> listOf(x + columns, y) }, from = from.let { (x, y) -> listOf(x + columns, y) }, stand = stand.let { (x, y) -> listOf(x + columns, y) },
        opens = opens.map { it.copy(at = it.at.let { (x, y) -> listOf(x + columns, y) }) },
    )

    private fun nowhere(columns: Int) = runComposeUiTest {
        evening(itsRockets.by(columns))
        show()
        val at = looksAt()
        watch(8_000, "it asks") { visit.card == wish }
        repeat(20) { pass(200); assertFalse(there("rockets.now") || there("rockets") || there("rockets.lit") || there("bursts") || visit.watches) }
        assertEquals(at, looksAt(), 1f, "nor has anybody been taken to where they are said to be")
        assertTrue(inView("it"))
        assertEquals(0, told)
    }

    @Test
    fun `some that are said to be far to the left of the garden are as good as none`() = nowhere(-680)

    @Test
    fun `and so are some far to the right`() = nowhere(4_820)

    @Test
    fun `however late the last of them is to go up it does within half a minute and then it asks`() = runComposeUiTest {
        evening(itsRockets.run { copy(opens = opens.mapIndexed { i, it -> if (i == 2) it.copy(after = 3_600_000) else it }) })
        show()
        watch(6_000, "it lights them") { there("rockets.lit") }
        val from = mainClock.currentTime
        // The last of them opens in this colour, high over the hills.
        val blue = Color(0xFF7ACBFF)
        var opened = 0L
        var n = 0
        fun opens() {
            if (opened > 0 || n++ % 12 != 0) return
            val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
            val (first, last) = spot(0, 36).y.toInt().coerceAtLeast(0) to spot(0, 94).y.toInt()
            if ((first until last step PX).any { y -> (1 until all.width step PX).any { x -> all[x, y] == blue } }) opened = mainClock.currentTime - from
        }
        watch(45_000, "the server is told", look = { assertNull(visit.card); opens() }) { told == 1 }
        assertTrue(opened in 30_000L..32_000L, "the last of them opened after $opened ms")
        watch(20_000, "and then it asks") { visit.card == wish }
    }
}
