package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.center
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMeadow
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** What it is at at home, in the small meadow of a phone and in the panel of a wide window. One dp is one pixel here. */
@OptIn(ExperimentalTestApi::class)
class BuddyBusyMeadowTest {
    private val t = 1_800_000_000_000L
    private val json = Json { ignoreUnknownKeys = true }
    private fun read(name: String) = javaClass.getResource("/buddy/$name.json")!!.readText()

    private val view = BuddyView(hatched = true, buddy = Buddy(name = "Skaii", stage = "grown", mood = BuddyMood(pose = "idle", mood = "content", energy = 64)))
    private var state by mutableStateOf(BuddyState(available = true, view = view, sheet = json.decodeFromString<BuddySheet>(read("idle")), meadow = json.decodeFromString<BuddyMeadow>(read("meadow"))))
    private val still = MutableStateFlow(false)

    private fun ComposeUiTest.now(busy: BuddyBusy?, sign: Int? = null) {
        state = state.copy(view = view.copy(busy = busy, buddy = view.buddy!!.run { copy(mood = mood!!.copy(sign = sign)) }))
        mainClock.advanceTimeByFrame()
    }

    @Test
    fun `in the small meadow it looks to where it does that`() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) { Box { Box(Modifier.size(411.dp, 800.dp)) { BuddyPage(state, t, minutesLeftToday = 300, still, BuddyVerbs({}, {}, {}, {}, {}, {}), onPet = {}, onActed = {}, here = emptyList(), onNotNow = {}) } } }
        }
        mainClock.advanceTimeByFrame()
        fun look() = onRoot().captureToImage().toPixelMap() to onNodeWithTag("$BUDDY_PAGE_TAG.it").getUnclippedBoundsInRoot().let { (it.left + it.right).value / 2 to (it.top + it.bottom).value / 2 }

        now(null)
        onNodeWithTag("$BUDDY_PAGE_TAG.state").assertTextEquals("calm · 64%")
        val (plain, there1) = look()
        now(BuddyBusy("waters", right = true))
        onNodeWithTag("$BUDDY_PAGE_TAG.state").assertTextEquals("at its vegetable patch, watering · 64%")
        onNodeWithTag("$BUDDY_PAGE_TAG.it").assert(hasContentDescription("Skaii, at its vegetable patch, watering"))
        val (mirrored, there2) = look()
        // Its body is a little to one side of its picture, and to the other one when it is the other way round.
        val (x, y) = ((there1.first + there2.first) / 2).roundToInt() to there1.second.toInt()
        // The colours of its head, and nothing where there is grass behind it.
        val its = state.sheet!!.palette.values.map { Color(argbOf(it)) }.toSet()
        fun face(all: PixelMap) = List(12) { r -> List(32) { c -> all[x - 48 + c * 3 + 1, y - 48 + (r + 8) * 3 + 1].takeIf { it in its } } }
        val (left, right) = face(plain) to face(mirrored)
        assertEquals(right.map { it.reversed() }, left, "the other way round")
        assertNotEquals(right, left)
        now(BuddyBusy("waters", right = false))
        assertEquals(left, face(look().first))
        // With a sign in its hands it is as it was drawn: what is written there would be back to front.
        now(BuddyBusy("waters", right = true), sign = 2)
        assertEquals(left, face(look().first))
    }

    @Test
    fun `the panel says it in the room it has, and how it is to whoever points at it`() = runComposeUiTest {
        mainClock.autoAdvance = false
        var wide by mutableStateOf(200)
        setContent { HuginnTheme(darkTheme = true, rootSurface = true) { Box { Box(Modifier.width(wide.dp).testTag("pane")) { BuddySection(state, t, still, onPet = {}, onHatch = {}, onNotNow = null, onActed = {}) } } } }
        mainClock.advanceTimeByFrame()
        val all = listOf(BuddyBusy("stars", right = true) to "on its lookout, looking at the stars", BuddyBusy("builds") to "building something", BuddyBusy("knits") to null, null to null)
        fun isIn(what: String) {
            val (pane, line) = listOf("pane", "$BUDDY_SECTION_TAG.$what").map { onNodeWithTag(it).getUnclippedBoundsInRoot() }
            assertTrue(line.left >= pane.left && line.right <= pane.right, "$line in $pane")
        }
        for ((busy, words) in all) {
            now(busy)
            onNodeWithTag("$BUDDY_SECTION_TAG.name").assertTextEquals("Skaii")
            if (words == null) onAllNodesWithTag("$BUDDY_SECTION_TAG.state").assertCountEquals(0) else { onNodeWithTag("$BUDDY_SECTION_TAG.state").assertTextEquals(words); isIn("state") }
        }
        onNodeWithTag("pane").performMouseInput { moveTo(center) }
        // Where there is no room for all of that it is what it feels like.
        now(all.first().first)
        mainClock.advanceTimeByFrame()
        onNodeWithTag("$BUDDY_SECTION_TAG.name").assertTextEquals("Skaii is calm")
        isIn("name")
        wide = 320
        mainClock.advanceTimeByFrame()
        for ((busy, words) in all) {
            now(busy)
            mainClock.advanceTimeByFrame()
            onNodeWithTag("$BUDDY_SECTION_TAG.name").assertTextEquals("Skaii is ${words ?: "calm"}")
            onNodeWithTag("$BUDDY_SECTION_TAG.state").assertTextEquals("64% of the plan is left.")
            isIn("name")
            isIn("state")
        }
    }
}
