package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyEgg
import com.silencelen.huginn.data.BuddyHush
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyMeadow
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyTreat
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.BuddyWay
import com.silencelen.huginn.ui.FollowNewest
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.extent
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json

private const val PAGE_TAG = BUDDY_PAGE_TAG
private const val ROWS = 60

/**
 * The buddy on a phone: over the bar of tabs, over the message box, and in its meadow, painted from what the
 * server really drew (`resources/buddy`). One dp is one pixel here.
 *
 * Set `BUDDY_SHOTS=<dir>` to also write each picture as a PNG, for looking at.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class BuddyPhoneTest {
    private val t = 1_800_000_000_000L
    private val shots = System.getenv("BUDDY_SHOTS")?.let(::File)
    private val json = Json { ignoreUnknownKeys = true }
    private fun read(name: String) = javaClass.getResource("/buddy/$name.json")!!.readText()
    private fun sheet(name: String): BuddySheet = json.decodeFromString(read(name))

    private val view = BuddyView(
        hatched = true, lines = listOf(BuddyLine(1, t - 3 * 3_600_000, "Two green runs before noon. I counted them twice.")),
        buddy = Buddy(name = "Skaii", stage = "grown", mood = BuddyMood(pose = "idle", mood = "content", energy = 64), wardrobe = listOf("bow", "hat"), dressed = "hat"),
    )
    private val there = BuddyState(available = true, view = view, sheet = sheet("idle"), peek = sheet("peek"), meadow = json.decodeFromString<BuddyMeadow>(read("meadow")))
    private val egg = BuddyState(available = true, view = BuddyView(canHatch = true), egg = sheet("egg"), meadow = there.meadow)
    private val playing = MutableStateFlow(true)

    private var state by mutableStateOf(there)
    private var shown by mutableStateOf(true)
    private var opened = 0
    private val acted = mutableListOf<Long>()
    private var fromTheRight by mutableStateOf(false)
    private var touched by mutableStateOf(false)
    private val input = object : InputModeManager {
        override val inputMode get() = if (touched) InputMode.Touch else InputMode.Keyboard
        override fun requestInputMode(inputMode: InputMode) = false
    }

    /** As on a phone in a language that is read from the left, or from the right, with a keyboard at hand or not. */
    @Composable
    private fun Phone(content: @Composable () -> Unit) = HuginnTheme(darkTheme = true) {
        CompositionLocalProvider(
            LocalLayoutDirection provides if (fromTheRight) LayoutDirection.Rtl else LayoutDirection.Ltr,
            LocalInputModeManager provides input, content = content,
        )
    }

    private fun ComposeUiTest.shot(name: String) {
        shots?.let { it.mkdirs(); ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "$name.png")) }
    }

    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun ComposeUiTest.there(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** How many pixels in [part] of the window are not black. */
    private fun ComposeUiTest.drawnIn(part: Rect): Int {
        val map = onRoot().captureToImage().toPixelMap()
        var n = 0
        for (y in part.top.toInt() until part.bottom.toInt()) for (x in part.left.toInt() until part.right.toInt()) {
            if (map[x, y].let { it.red + it.green + it.blue } > 0.02f) n++
        }
        return n
    }

    private fun ComposeUiTest.pass(ms: Long, watch: () -> Unit = {}) {
        val end = mainClock.currentTime + ms
        while (mainClock.currentTime < end) { mainClock.advanceTimeByFrame(); watch() }
    }

    // ------------------------------------------------------- over the bar of tabs

    /** A list with rows that can be pressed, and the bar of tabs under it, black on black. */
    private fun onList(test: ComposeUiTest.(rows: () -> Int) -> Unit) = runComposeUiTest {
        var rows = 0
        mainClock.autoAdvance = false
        setContent {
            Phone {
                Column(Modifier.size(411.dp, 700.dp).background(Color.Black)) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Box(Modifier.fillMaxSize().clickable { rows++ })
                        BuddyOnEdge(state, shown, playing, onOpen = { opened++ }, onActed = { acted += it }, Modifier.align(Alignment.BottomStart))
                    }
                    Box(Modifier.fillMaxWidth().height(80.dp))
                }
            }
        }
        test { rows }
    }

    private val list = Rect(0f, 0f, 411f, 620f)
    private val bar = Rect(0f, 620f, 411f, 700f)

    @Test
    fun `it comes up over the bar of tabs, and stands there with its chin on it`() = onList { _ ->
        assertEquals(0, drawnIn(list), "it is behind the edge at first")
        val drawn = mutableListOf<Int>()
        repeat(6) { pass(100); drawn += drawnIn(list) }
        // Over the edge it closes its eyes now and then, which is a few pixels less.
        assertTrue(drawn.take(4).zipWithNext().all { (a, b) -> a < b }, "it only comes up: $drawn")
        assertTrue(drawn.last() > 300, "a head, ears and paws: $drawn")
        assertEquals(0, drawnIn(bar), "nothing of it hangs over the tabs")
        val at = bounds(BUDDY_PEEK_TAG)
        assertEquals(620f, at.bottom)
        assertTrue(abs(at.center.x - BuddyWalk.RISE_AT) < 6, "$at")
        shot("over-tabs")
        // The same as long as nothing changes.
        pass(20_000)
        assertEquals(at, bounds(BUDDY_PEEK_TAG))
        onNodeWithTag(BUDDY_PEEK_TAG).assert(hasContentDescription("Skaii, calm"))
    }

    @Test
    fun `a tap on it opens its meadow, one beside it is the list's`() = onList { rows ->
        pass(700)
        val at = bounds(BUDDY_PEEK_TAG)
        onNodeWithTag(BUDDY_PEEK_TAG).performClick()
        pass(100)
        assertEquals(1 to 0, opened to rows())
        onRoot().performTouchInput { click(Offset(at.right + 40, at.center.y)) }
        pass(100)
        assertEquals(1 to 1, opened to rows())
        onRoot().performTouchInput { click(Offset(at.center.x, at.top - 40)) }
        pass(100)
        assertEquals(1 to 2, opened to rows())
    }

    @Test
    fun `a keyboard finds it, sees that it has, and opens its meadow`() = onList { _ ->
        pass(700)
        val alone = drawnIn(list)
        onNodeWithTag(BUDDY_PEEK_TAG).requestFocus()
        pass(100)
        assertTrue(drawnIn(list) > alone + 60, "there is a frame around it: $alone, ${drawnIn(list)}")
        onNodeWithTag(BUDDY_PEEK_TAG).performKeyInput { pressKey(Key.Enter) }
        pass(100)
        assertEquals(1, opened)
        assertEquals(0, drawnIn(bar))
        // While the glass is being touched there is no keyboard, and a page that opens gives its focus to nobody.
        touched = true
        pass(100)
        assertTrue(drawnIn(list) <= alone + 30, "the frame is gone: $alone, ${drawnIn(list)}")
        onNodeWithTag(BUDDY_PEEK_TAG).assertIsNotFocused()
    }

    @Test
    fun `it is not in two places, and comes up again when it is back`() = onList { _ ->
        pass(700)
        shown = false
        pass(100)
        assertTrue(drawnIn(list) > 0, "it goes down, and does not vanish")
        pass(600)
        assertFalse(there(BUDDY_PEEK_TAG))
        assertEquals(0, drawnIn(list))
        shown = true
        pass(100)
        assertTrue(drawnIn(list) in 1..1000)
        pass(600)
        assertEquals(620f, bounds(BUDDY_PEEK_TAG).bottom)
    }

    @Test
    fun `another mood is another picture in the same place`() = onList { _ ->
        pass(700)
        state = there.copy(peek = sheet("peek").copy(key = "other"), view = view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(mood = "sleeping"))))
        pass(17)
        assertEquals(620f, bounds(BUDDY_PEEK_TAG).bottom)
        onNodeWithTag(BUDDY_PEEK_TAG).assert(hasContentDescription("Skaii, asleep"))
        // No picture of it over an edge: it is not there, and the edge is.
        state = there.copy(peek = null)
        pass(700)
        assertFalse(there(BUDDY_PEEK_TAG))
        assertEquals(0, drawnIn(list))
    }

    @Test
    fun `an egg stands on the edge, and opens there when it is hatched somewhere else`() {
        state = egg
        onList { _ ->
            pass(700)
            onNodeWithTag(BUDDY_PEEK_TAG).assert(hasContentDescription("An egg"))
            assertEquals(620f, bounds(BUDDY_PEEK_TAG).bottom)
            assertTrue(drawnIn(list) > 150)
            shot("egg-over-tabs")
            onNodeWithTag(BUDDY_PEEK_TAG).performClick()
            pass(100)
            assertEquals(1, opened)
            state = there.copy(act = BuddyAct(7, BuddyClips.HATCHING, egg.egg!!), acts = 7)
            pass(100)
            onNodeWithTag(BUDDY_PEEK_TAG).assert(hasContentDescription("It is hatching…"))
            assertEquals(emptyList(), acted)
            pass(20_000)
            assertEquals(listOf(7L), acted)
            // Being petted in its meadow is nothing to see out here.
            state = there.copy(act = BuddyAct(8, BuddyClips.PETTED, there.sheet!!), acts = 8)
            pass(5_000)
            assertEquals(listOf(7L), acted)
            onNodeWithTag(BUDDY_PEEK_TAG).assert(hasContentDescription("Skaii, calm"))
        }
    }

    // ------------------------------------------------------ over the message box

    private val talk = LazyListState()
    private var free by mutableStateOf(true)
    private lateinit var walk: BuddyWalk

    private var elsewhere by mutableStateOf(false)
    /** Its room is in a box of its own, as in a session. */
    private var boxed = false

    /** A conversation over a message box, both of them black, and [state] as the walk sees it. */
    private fun inConversation(high: Dp = 700.dp, test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        walk = BuddyWalk(now = { mainClock.currentTime }, chance = { 0f }, way = BuddyWay.RISE, pixel = 2f)
        val flow = MutableStateFlow(state)
        val drags = MutableInteractionSource()
        setContent {
            Phone {
                flow.value = state
                LaunchedEffect(Unit) { walk.follow(flow) }
                Column(Modifier.size(411.dp, high).background(Color.Black)) {
                    Box(Modifier.weight(1f).fillMaxWidth().testTag("talk")) {
                        FollowNewest(talk, itemCount = ROWS, revision = 0, key = 0, scrollbar = drags)
                        LazyColumn(Modifier.fillMaxSize(), talk) { items(ROWS) { Box(Modifier.fillMaxWidth().height(30.dp).testTag("row$it")) } }
                    }
                    val it = @Composable { BuddyUnderConversation(state, walk, talk, drags, free, playing, onOpen = { opened++ }, onActed = { acted += it }, elsewhere = elsewhere) }
                    if (boxed) Box { it() } else it()
                    Box(Modifier.fillMaxWidth().height(60.dp).testTag("box"))
                }
            }
        }
        pass(500)
        test()
    }

    private fun ComposeUiTest.lastRowIsWhole() = talk.layoutInfo.run { visibleItemsInfo.any { it.index == ROWS - 1 && it.offset + it.size <= viewportEndOffset } }
    private val waits get() = there.copy(view = view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(mood = "waiting", sign = 1, popOut = true))))

    @Test
    fun `it comes up over the message box, the conversation ends above it, and nothing is covered`() {
        state = waits
        inConversation {
            assertEquals(640f, bounds("talk").bottom)
            var most = 0f
            pass(9_000) {
                assertTrue(lastRowIsWhole(), "the newest line is cut at ${mainClock.currentTime}")
                if (there(BUDDY_PEEK_TAG)) most = maxOf(most, bounds(BUDDY_PEEK_TAG).center.x)
            }
            val at = bounds(BUDDY_PEEK_TAG)
            assertEquals(640f, at.bottom, "it stands on the message box")
            val end = bounds("talk").bottom
            assertTrue(at.top >= end, "the conversation ends above it: $end, $at")
            assertTrue(640f - end in 30f..64f, "and gives it no more room than it needs: $end")
            assertEquals(0, drawnIn(Rect(0f, 0f, 411f, end)))
            assertEquals(0, drawnIn(Rect(0f, 640f, 411f, 700f)))
            assertTrue(abs(at.center.x - 411 * 5 / 8) < 12 && most < 280, "it went to where it is in full view: $at")
            shot("over-message")
        }
    }

    @Test
    fun `it comes up wherever its room is, and only under a conversation that is high enough`() {
        state = waits
        for (inBox in listOf(false, true)) for ((high, comes) in listOf(700.dp to true, 330.dp to true, 310.dp to false)) {
            boxed = inBox
            inConversation(high) {
                pass(9_000)
                assertEquals(comes, there(BUDDY_PEEK_TAG), "in $high${if (inBox) ", in a box" else ""}")
            }
        }
    }

    @Test
    fun `a tap opens its meadow and sends it home, and the conversation has its room back`() {
        state = waits
        inConversation {
            pass(5_000)
            onNodeWithTag(BUDDY_PEEK_TAG).performClick()
            pass(50)
            assertEquals(1, opened)
            var last = bounds("talk").bottom
            var steps = 0
            pass(1_500) {
                val end = bounds("talk").bottom
                assertTrue(end >= last, "it only grows back")
                assertTrue(end - last < 12, "a little at a time: $last to $end")
                assertTrue(lastRowIsWhole())
                if (end != last) steps++
                last = end
            }
            assertEquals(640f, last)
            assertTrue(steps > 5)
            assertFalse(there(BUDDY_PEEK_TAG))
        }
    }

    @Test
    fun `somebody who reads further up sees nothing move`() {
        inConversation {
            onNodeWithTag("talk").performTouchInput { down(Offset(200f, 200f)); moveBy(Offset(0f, 100f)); moveBy(Offset(0f, 100f)); moveBy(Offset(0f, 60f)); up() }
            pass(2_000)
            assertFalse(lastRowIsWhole())
            val row = talk.layoutInfo.visibleItemsInfo.first().let { it.index to it.offset }
            state = waits
            pass(6_000) { assertEquals(row, talk.layoutInfo.visibleItemsInfo.first().let { it.index to it.offset }) }
            assertTrue(there(BUDDY_PEEK_TAG))
        }
    }

    @Test
    fun `while something else is in that place it does not come, and is gone at once`() {
        state = waits
        free = false
        inConversation {
            pass(60_000)
            assertFalse(there(BUDDY_PEEK_TAG))
            free = true
            pass(4_000)
            assertTrue(there(BUDDY_PEEK_TAG))
            free = false
            pass(BuddyWalk.LOST_MS + 100)
            assertFalse(there(BUDDY_PEEK_TAG))
            assertEquals(640f, bounds("talk").bottom)
            assertTrue(lastRowIsWhole())
        }
    }

    @Test
    fun `a finger that begins beside it turns the conversation`() {
        state = waits
        inConversation {
            pass(9_000)
            val y = (bounds("talk").bottom + 640) / 2
            onRoot().performTouchInput { down(Offset(30f, y)); repeat(10) { moveBy(Offset(0f, 20f)) }; up() }
            pass(1_000)
            assertFalse(lastRowIsWhole(), "it was dragged down")
            assertEquals(0, opened)
            // And it stays where it was dragged to, as after any other drag.
            val row = talk.layoutInfo.visibleItemsInfo.first().index
            pass(5_000)
            assertEquals(row, talk.layoutInfo.visibleItemsInfo.first().index)
        }
    }

    @Test
    fun `an egg that opens while somebody reads is over at once, unless it can be seen elsewhere`() {
        state = there.copy(act = BuddyAct(3, BuddyClips.HATCHING, egg.egg!!), acts = 3)
        elsewhere = true
        inConversation {
            pass(5_000)
            assertEquals(emptyList(), acted, "it opens in its meadow, or at the edge of the list beside this")
            assertFalse(there(BUDDY_PEEK_TAG))
            elsewhere = false
            pass(100)
            assertEquals(listOf(3L), acted)
        }
    }

    // ----------------------------------------------------------- in its meadow

    private val did = mutableListOf<String>()
    /** Whether anything moves here: else there is nothing to play. */
    private var plays by mutableStateOf(false)
    private fun verbs() = BuddyVerbs(
        hatch = { did += "hatch" }, poke = { did += "poke" }, treat = { did += "treat $it" }, hush = { did += "hush $it" }, dress = { did += "dress $it" },
        idea = { did += "idea $it" }, play = { it: GardenGame.Kind -> did += "play $it"; Unit }.takeIf { plays },
    )
    private var wrong by mutableStateOf<String?>(null)
    /** Whether there is a garden here to go to. */
    private var garden by mutableStateOf(true)

    private fun onPage(tallest: Dp = Dp.Infinity, height: Dp = 800.dp, wide: Dp = 411.dp, letters: Float = 1f, test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, letters)) {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                // The root surface hands its child the whole window; the outer box lets the page be itself.
                Box { Phone {
                    Box(Modifier.size(wide, height)) {
                        BuddyPage(
                            state, t, minutesLeftToday = 300, playing, verbs(), onPet = { did += "pet" }, onActed = { acted += it },
                            here = listOf(HouseMenuItem("This phone", header = true) {}, HouseMenuItem("Hide the buddy") { did += "hide" }),
                            onNotNow = { did += "not now" }, tallest = tallest, wrong = wrong, onGarden = { did += "garden"; Unit }.takeIf { garden },
                        )
                    }
                } }
            }
        } }
        pass(100)
        test()
    }

    private fun ComposeUiTest.press(words: String) { onNodeWithText(words).performClick(); pass(400) }
    private fun ComposeUiTest.has(words: String) = onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `it stands in its meadow, and a tap pets it`() = onPage {
        val it = bounds("$PAGE_TAG.it")
        // Three dp to a pixel: the meadow is as high as its 96 rows, and its feet are on row 84.
        assertEquals(84f * 3, it.bottom)
        assertTrue(abs(it.center.x - 49 * 3) < 12, "$it")
        val sky = onRoot().captureToImage().toPixelMap()
        assertEquals(Color(0xFF8FD3EF), sky[4, 30])
        assertEquals(sky[4, 30], sky[5, 31], "its pixels are three by three")
        onNodeWithTag("$PAGE_TAG.it").assert(hasContentDescription("Skaii, calm"))
        onNodeWithTag("$PAGE_TAG.it").performClick()
        pass(100)
        assertEquals(listOf("pet"), did)
        onNodeWithTag("$PAGE_TAG.state").assertTextEquals("calm · 64%")
        onNodeWithTag("$PAGE_TAG.said").assertTextEquals("Two green runs before noon. I counted them twice.")
        assertTrue(has("3h ago"), "what it said is old, and says so")
        shot("meadow")
    }

    @Test
    fun `on a trip it stands where the server says it stands right for that, and looks there`() {
        // The same meadow with more of the ground under it.
        val meadow = there.meadow!!.run { copy(key = "sea", tall = tall + 20, feet = turf + 23, rows = rows + List(20) { rows.last() }) }
        state = there.copy(meadow = meadow, view = view.copy(outing = BuddyOuting(seq = 1, to = "sea", phase = "there", does = "fire", right = true)))
        onPage {
            assertEquals((61 + 23) * 3f, bounds("$PAGE_TAG.it").bottom)
            onNodeWithTag("$PAGE_TAG.state").assertTextEquals("by the sea, sitting by the fire · 64%")
            fun look() = onRoot().captureToImage().toPixelMap() to bounds("$PAGE_TAG.it").center
            val (mirrored, there1) = look()
            shot("trip")
            state = state.copy(view = view.copy(outing = state.view!!.outing!!.copy(right = false)))
            pass(20)
            val (plain, there2) = look()
            // Its body is a little to one side of its picture, and to the other one when it is the other way round.
            val (x, y) = ((there1.x + there2.x) / 2).roundToInt() to there1.y.toInt()
            // The colours of its head, and nothing where there is grass behind it.
            val its = there.sheet!!.palette.values.map { Color(argbOf(it)) }.toSet()
            fun face(all: PixelMap) = List(12) { r -> List(32) { c -> all[x - 48 + c * 3 + 1, y - 48 + (r + 8) * 3 + 1].takeIf { it in its } } }
            val (right, left) = face(mirrored) to face(plain)
            assertEquals(right.map { it.reversed() }, left, "the other way round")
            assertNotEquals(right, left)
            // With a sign in its hands it is as it was drawn: what is written there would be back to front.
            state = state.copy(view = view.copy(outing = state.view!!.outing!!.copy(right = true), buddy = view.buddy!!.run { copy(mood = mood!!.copy(sign = 2)) }))
            pass(20)
            assertEquals(left, face(look().first))
        }
    }

    @Test
    fun `what it would like to make is on its page once, with two answers`() {
        val idea = BuddyIdea(7, t, "I would like to paint our house by night.", "snack")
        state = there.copy(view = view.copy(idea = idea, lines = view.lines + BuddyLine(9, t, idea.text)))
        onPage {
            assertEquals(1, onAllNodesWithText(idea.text).fetchSemanticsNodes().size)
            pass(600)
            press("Go on")
            press("Not now")
            assertEquals(listOf("idea true", "idea false"), did)
            // What it has said since stands over that.
            state = there.copy(view = view.copy(idea = idea, lines = view.lines + BuddyLine(9, t, idea.text) + BuddyLine(10, t, "All green.")))
            pass(50)
            assertTrue(has("All green.") && has(idea.text))
        }
    }

    @Test
    fun `what waits for them in the garden is on its page, where there is a garden to go to`() {
        state = there.copy(view = view.copy(waits = BuddyView.PARTY))
        onPage {
            press("There is a party in the garden")
            assertEquals(listOf("garden"), did)
            state = there.copy(view = view.copy(waits = BuddyView.GOODBYE))
            pass(50)
            press("An old one waits in the garden to say goodbye")
            assertEquals(2, did.size)
            shot("waits")
            garden = false
            pass(50)
            assertFalse(has("An old one waits in the garden to say goodbye"))
        }
    }

    @Test
    fun `under its buttons are its treats, its clothes and some quiet`() = onPage {
        press("Give a treat")
        press("Give a meal")
        assertFalse(has("Give a snack"), "the menu has closed")
        press("Clothes")
        press("Wear the bow")
        press("Clothes")
        press("Take off the hat")
        press("Quiet")
        press("Quiet for an hour")
        onNodeWithContentDescription("More for Skaii").performClick()
        pass(400)
        press("Poke")
        onNodeWithContentDescription("More for Skaii").performClick()
        pass(400)
        assertTrue(has("This phone"))
        press("Hide the buddy")
        assertEquals(listOf("treat meal", "dress bow", "dress null", "hush 60", "poke", "hide"), did)
    }

    @Test
    fun `what can be played with it is the first of four buttons, two and two`() = onPage {
        assertFalse(has("Play"))
        plays = true
        pass(50)
        val (play, treat, clothes, quiet) = listOf("Play", "Give a treat", "Clothes", "Quiet").map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        assertEquals(play.top to clothes.top, treat.top to quiet.top)
        assertTrue(clothes.top >= play.bottom && play.right < treat.left && clothes.right < quiet.left, "$play $treat $clothes $quiet")
        press("Play")
        for (it in listOf("Throw it the ball", "Hide and seek", "Pick it up")) assertTrue(has(it), it)
        press("Hide and seek")
        assertEquals(listOf("play HIDE"), did)
        shot("play")
        // Nobody plays with one that sleeps, or is not there: the button waits.
        for (pose in listOf("asleep", "away")) {
            state = there.copy(view = view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(pose = pose, mood = "content", energy = 64))))
            pass(50)
            did.clear()
            press("Play")
            assertFalse(has("Hide and seek"), pose)
            assertTrue(did.isEmpty(), "$did")
        }
    }

    @Test
    fun `on its trip there are the games of that place, and not those at home`() = onPage {
        plays = true
        val (home, away) = listOf("Throw it the ball", "Hide and seek", "Pick it up") to listOf("Fly its kite", "Roast something sweet", "Skip stones", "Look for treasure")
        fun on(phase: String, vararg games: String) { state = there.copy(view = view.copy(outing = BuddyOuting(1, "woods", phase, "look", plays = games.toList()))) }
        on("there", "roast", "treasure", "chess")
        pass(50)
        press("Play")
        assertEquals(emptyList<String>() to listOf("Roast something sweet", "Look for treasure"), home.filter { has(it) } to away.filter { has(it) })
        press("Look for treasure")
        assertEquals(listOf("play TREASURE"), did)
        // About to go it is at home still, and what there will be to play is no matter yet.
        on("packed", "kite")
        pass(50)
        press("Play")
        assertEquals(home to emptyList<String>(), home.filter { has(it) } to away.filter { has(it) })
        press("Pick it up")
        // In its hut there is none.
        on("there")
        pass(50)
        did.clear()
        press("Play")
        assertTrue((home + away).none { has(it) } && did.isEmpty(), "$did")
    }

    @Test
    fun `no word is broken on a button, however large the letters are`() {
        plays = true
        // Three of them, as in the garden, and all four.
        for ((ready, words) in listOf(false to listOf("Play", "Clothes", "Quiet"), true to listOf("Play", "Give a treat", "Clothes", "Quiet"))) {
            state = there.copy(view = view.copy(ready = ready))
            for ((wide, letters, rows) in listOf(Triple(411, 1f, if (ready) 2 else 1), Triple(320, 1f, if (ready) 2 else 1), Triple(320, 1.5f, 2), Triple(320, 2f, if (ready) 4 else 2), Triple(600, 1f, 1))) onPage(wide = wide.dp, letters = letters) {
                val at = words.map { one -> onNodeWithText(one, useUnmergedTree = true).fetchSemanticsNode() }
                for ((one, node) in words zip at) {
                    val laid = mutableListOf<TextLayoutResult>()
                    node.config[SemanticsActions.GetTextLayoutResult].action!!(laid)
                    assertEquals(1, laid.single().lineCount, "$one, $wide wide, letters $letters")
                }
                assertEquals(rows, at.map { it.positionInRoot.y }.distinct().size, "$wide wide, letters $letters, ${words.size} of them")
            }
        }
    }

    @Test
    fun `a button waits while it cannot be used, and goes where there is nothing under it`() {
        state = there.copy(view = view.copy(treat = BuddyTreat(1, "meal", "cooking", t), hush = BuddyHush(t + 60_000), buddy = view.buddy!!.copy(wardrobe = emptyList(), dressed = null)))
        onPage {
            onNodeWithText("Give a treat").assertIsNotEnabled()
            onNodeWithTag("$PAGE_TAG.state").assertTextEquals("making something…")
            assertFalse(has("Clothes"))
            assertFalse(has("Quiet"))
            onNodeWithText("Let it talk").assertIsEnabled()
            press("Let it talk")
            assertEquals(listOf("hush null"), did)
            // Its words have no way to come: it takes no treat, and nothing there says it would.
            state = there.copy(view = view.copy(ready = false))
            pass(50)
            assertFalse(has("Give a treat"))
            wrong = "This server did not answer"
            pass(50)
            onNodeWithTag("$PAGE_TAG.wrong").assertTextEquals("This server did not answer")
        }
    }

    @Test
    fun `an egg in the meadow is hatched, or not now`() {
        state = egg
        onPage {
            assertTrue(has("An egg is waiting"))
            onNodeWithTag("$PAGE_TAG.it").performClick()
            pass(100)
            press("Hatch it")
            press("Not now")
            assertEquals(listOf("hatch", "hatch", "not now"), did)
            shot("meadow-egg")
            // It opens, and then there it is.
            state = there.copy(act = BuddyAct(2, BuddyClips.HATCHING, egg.egg!!), acts = 2)
            pass(100)
            assertTrue(has("It is hatching…"))
            assertFalse(has("Hatch it"))
            onNodeWithTag("$PAGE_TAG.it").performClick()
            pass(20_000)
            assertEquals(listOf(2L), acted)
            assertEquals(3, did.size, "nobody pets an egg that opens")
        }
    }

    @Test
    fun `an old one's egg stands beside it`() {
        state = there.copy(view = view.copy(canHatch = true, egg = BuddyEgg(t)), egg = sheet("egg"))
        onPage {
            val (old, young) = bounds("$PAGE_TAG.it") to bounds("$PAGE_TAG.egg")
            assertTrue(young.left >= old.center.x && young.right < 411f, "$old $young")
            assertEquals(old.bottom, young.bottom)
            onNodeWithTag("$PAGE_TAG.egg").performClick()
            pass(100)
            press("Hatch it")
            assertEquals(listOf("hatch", "hatch"), did)
            shot("meadow-old")
        }
    }

    @Test
    fun `on a low screen its picture leaves room for the words, and the page can be moved`() = onPage(tallest = 150.dp, height = 300.dp) {
        // Fifty rows of the meadow, those from under the sky to the grass before it.
        val it = bounds("$PAGE_TAG.it")
        assertEquals(150f - 12 * 3, it.bottom)
        assertTrue(it.top >= 0)
        onRoot().performTouchInput { down(Offset(200f, 250f)); repeat(10) { moveBy(Offset(0f, -40f)) }; up() }
        pass(1_000)
        onNodeWithText("Quiet").performClick()
        pass(400)
        assertTrue(has("Quiet for an hour"))
    }

    @Test
    fun `what went wrong is seen on a low screen too, wherever the page is`() = onPage(tallest = 150.dp, height = 300.dp) {
        for (end in listOf(false, true)) {
            wrong = null
            pass(100)
            if (end) onNodeWithTag(PAGE_TAG).performTouchInput { swipeUp() }
            pass(1_000)
            wrong = "This server did not answer"
            pass(100)
            val line = onNodeWithTag("$PAGE_TAG.wrong").fetchSemanticsNode()
            assertTrue(line.positionInRoot.y >= 0 && line.positionInRoot.y + line.size.height <= 300, "it is at ${line.positionInRoot.y}, end $end")
        }
    }

    /** [test] is given a way to have the screen made anew, as a phone does that is turned, with another view of the buddy. */
    private fun asking(asked: BuddyQuestions, about: BuddyView, first: BuddyVerbs.() -> Unit = { treat("feast") }, test: ComposeUiTest.(turned: (BuddyView) -> Unit) -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        var made by mutableStateOf(0 to about)
        setContent {
            key(made.first) { Phone { itsVerbs = buddyVerbs(BuddyKeeper(HuginnClient({ "" }, { "" }), "android") { 0 }, made.second, { did += "asked" }, asked) } }
        }
        pass(100)
        runOnUiThread { itsVerbs.first() }
        pass(400)
        test { made = made.first + 1 to it; pass(400) }
    }
    private lateinit var itsVerbs: BuddyVerbs

    @Test
    fun `what an idea takes is asked about before it goes on with that, and each is answered once`() {
        val costly = view.copy(idea = BuddyIdea(7, t, "I would like to paint the whole family.", "feast"), warnings = mapOf("feast" to "This feast uses Opus time."))
        asking(BuddyQuestions(), costly, first = { idea(true) }) { turned ->
            assertTrue(has("Shall it go on?") && has("This feast uses Opus time."))
            // Whoever does not want that for now has not said no to the idea.
            press("Back")
            assertFalse(has("Shall it go on?"))
            runOnUiThread { itsVerbs.idea(true) }
            pass(400)
            assertTrue(has("Shall it go on?"))
            // Somebody else has answered it meanwhile.
            turned(costly.copy(idea = null))
            assertFalse(has("Shall it go on?"))
            assertEquals(emptyList(), did)
        }
        asking(BuddyQuestions(), costly, first = { idea(true) }) { _ ->
            press("Go on")
            assertFalse(has("Shall it go on?"))
            assertEquals(listOf("asked"), did)
            // That is on its way to the server.
            runOnUiThread { itsVerbs.idea(false) }
            assertEquals(listOf("asked"), did)
        }
        did.clear()
        asking(BuddyQuestions(), costly, first = { idea(false) }) { _ ->
            assertFalse(has("Shall it go on?"))
            assertEquals(listOf("asked"), did, "a no costs nothing")
        }
    }

    @Test
    fun `a phone that is turned goes on asking, about the same buddy and until nobody is there`() {
        val costly = view.copy(warnings = mapOf("feast" to "This feast uses Opus time."))
        val asked = BuddyQuestions()
        asking(asked, costly) { turned ->
            assertTrue(has("Give Skaii a feast?"))
            turned(costly)
            assertTrue(has("Give Skaii a feast?") && has("This feast uses Opus time."))
            asked.drop()
            pass(400)
            assertFalse(has("Give Skaii a feast?"))
            turned(costly)
            assertFalse(has("Give Skaii a feast?"))
        }
        for ((other, whose) in listOf(costly.copy(family = "another") to "another server's buddy", costly.copy(buddy = costly.buddy!!.copy(generation = 9)) to "its child")) asking(asked, costly) { turned ->
            assertTrue(has("Give Skaii a feast?"))
            turned(other)
            assertFalse(has("Give Skaii a feast?"), "that is $whose")
            turned(costly)
            assertFalse(has("Give Skaii a feast?"), "nor once $whose has been here")
        }
    }

    @Test
    fun `until its meadow is here it stands in the same place, on nothing`() {
        state = there.copy(meadow = null)
        onPage {
            assertEquals(84f * 3, bounds("$PAGE_TAG.it").bottom)
            onNodeWithTag("$PAGE_TAG.it").performClick()
            pass(100)
            assertEquals(listOf("pet"), did)
        }
    }

    @Test
    fun `for somebody who reads from the right it is at the other end of a list, and a scene is no other way round`() {
        fromTheRight = true
        onList { _ ->
            pass(700)
            // The app's own button is at this end now.
            assertTrue(abs(bounds(BUDDY_PEEK_TAG).center.x - (411 - BuddyWalk.RISE_AT)) < 6, "${bounds(BUDDY_PEEK_TAG)}")
        }
        onPage { assertTrue(abs(bounds("$PAGE_TAG.it").center.x - 49 * 3) < 12, "on its shade: ${bounds("$PAGE_TAG.it")}") }
        state = waits
        inConversation {
            pass(9_000)
            assertTrue(abs(bounds(BUDDY_PEEK_TAG).center.x - 411 * 5 / 8) < 12, "it went where it looked: ${bounds(BUDDY_PEEK_TAG)}")
        }
    }

    @Test
    fun `what is drawn over an edge reaches up to its ears, and no higher than its room`() {
        val peek = sheet("peek")
        val body = peek.extent(BuddyClips.NOW, BuddyClips.WALK)!!
        assertTrue(body.top > 0 && peek.ground() - body.top in 12..28, "$body")
        assertTrue(body.bottom <= peek.ground(), "nothing below the edge: $body")
    }
}
