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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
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
    /** What has to be answered first. */
    private var asked by mutableStateOf<BuddyConfirm?>(null)
    private fun verbs() = BuddyVerbs(
        hatch = { did += "hatch" }, poke = { did += "poke" }, treat = { did += "treat $it" }, hush = { did += "hush $it" }, dress = { did += "dress $it" },
        idea = { did += "idea $it" }, play = { it: GardenGame.Kind -> did += "play $it"; Unit }.takeIf { plays }, question = asked,
    )
    private var wrong by mutableStateOf<String?>(null)
    /** Whether there is a garden here to go to. */
    private var garden by mutableStateOf(true)
    private var things by mutableStateOf(emptyList<Bubble>())
    private var letters by mutableStateOf(1f)
    private var still by mutableStateOf(false)
    private lateinit var rise: BuddyRise

    private fun onPage(tallest: Dp = Dp.Infinity, height: Dp = 800.dp, wide: Dp = 411.dp, test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        rise = BuddyRise(round = true)
        setContent { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, letters)) {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                // The root surface hands its child the whole window; the outer box lets the page be itself.
                Box { Phone {
                    Box(Modifier.size(wide, height)) {
                        BuddyPage(
                            state, t, minutesLeftToday = 300, playing, verbs(), onPet = { did += "pet" }, onActed = { acted += it },
                            here = listOf(BuddyOwn("Hide the buddy", "Hide it", "away") { did += "hide" }), onNotNow = { did += "not now" },
                            tallest = tallest, still = still, wrong = wrong, onGarden = { did += "garden"; Unit }.takeIf { garden }, things = things, rise = rise,
                        )
                    }
                } }
            }
        } }
        pass(100)
        test()
    }

    private fun ComposeUiTest.press(words: String) { onNodeWithText(words, useUnmergedTree = true).performClick(); pass(400) }
    private fun ComposeUiTest.has(words: String) = onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** What is up round it now, in their order, and a press on one of them. */
    private fun ComposeUiTest.round(): List<String> = onAllNodes(SemanticsMatcher("a bubble") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$BUBBLE_TAG.") == true }).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix("$BUBBLE_TAG.") }
    private fun ComposeUiTest.bubble(id: String) { onNodeWithTag("$BUBBLE_TAG.$id").performClick(); pass(600) }
    /** All of them, as they have come up round it. */
    private fun ComposeUiTest.call() { onNodeWithTag("$PAGE_TAG.it").performClick(); pass(700); did.clear() }
    private fun ComposeUiTest.saysOf(id: String): String? = onNodeWithTag("$BUBBLE_TAG.$id").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    @Test
    fun `it stands in its meadow, and a tap pets it`() = onPage {
        val it = bounds("$PAGE_TAG.it")
        // Three dp to a pixel: the meadow is as high as its 96 rows, and its feet are on row 84.
        assertEquals(84f * 3, it.bottom)
        // On either side of it there is room for what comes up round it.
        assertTrue(it.center.x in 160f..251f, "$it")
        val sky = onRoot().captureToImage().toPixelMap()
        assertEquals(Color(0xFF8FD3EF), sky[4, 30])
        assertEquals(sky[4, 30], sky[5, 31], "its pixels are three by three")
        onNodeWithTag("$PAGE_TAG.it").assert(hasContentDescription("Skaii, calm"))
        onNodeWithTag("$PAGE_TAG.it").performClick()
        pass(100)
        assertEquals(listOf("pet"), did)
        onNodeWithTag("$PAGE_TAG.state").assertTextEquals("calm · 64%")
        onNodeWithTag("$PAGE_TAG.last").assertTextEquals("3h ago: “Two green runs before noon. I counted them twice.”")
        shot("meadow")
    }

    @Test
    fun `with that all that can be done with it comes up round it in the picture, and goes again`() {
        val touch = listOf(Triple(411, 800, 1f), Triple(360, 640, 1f), Triple(320, 568, 1.3f), Triple(411, 860, 2f), Triple(673, 841, 1f), Triple(860, 411, 1f), Triple(640, 360, 1.3f))
        for ((wide, high, large) in touch) for (many in listOf(false, true)) {
            letters = large
            plays = true
            things = if (many) listOf(birthBubble { did += "birth" }) else emptyList()
            state = if (many) there.copy(view = view.copy(buddy = view.buddy!!.copy(wardrobe = listOf("bow", "scarf", "hat", "cap", "spectacles", "cloak", "heirloom", "circlet")))) else there
            onPage(tallest = (high * 0.6f).dp, wide = wide.dp, height = high.dp) {
                val what = "$wide by $high, letters $large, many $many"
                assertEquals(emptyList(), round(), what)
                assertTrue(has("Tap it to see what you can do."), what)
                val body = bounds("$PAGE_TAG.it")
                val words = bounds("$PAGE_TAG.name")
                val whole = onNodeWithTag(PAGE_TAG).fetchSemanticsNode().size
                call()
                assertEquals(listOf("play", "treat", "clothes", "things", "more", "garden"), round(), what)
                // A sheet is as high as what is in it: one line less, and all of the picture would jump.
                if (bounds("$BUBBLE_TAG.play").bottom < words.top) assertEquals(words to whole, bounds("$PAGE_TAG.name") to onNodeWithTag(PAGE_TAG).fetchSemanticsNode().size, what)
                else assertTrue(high < 500, what)
                assertFalse(has("Tap it to see what you can do."), what)
                shot("ring-$wide-$high-$large-$many")
                for (part in listOf("play", "treat", "clothes", "more")) {
                    val first = round()
                    for (id in first) allOfIt(id, body, what)
                    bubble(part)
                    assertEquals("back", round().first(), "$what: $part")
                    for (id in round()) allOfIt(id, body, "$what: $part")
                    shot("ring-$wide-$high-$large-$many-$part")
                    bubble("back")
                    assertEquals(first, round(), what)
                }
                assertEquals(emptyList(), did, what)
                // One more tap on it pets it, and one beside them puts them away.
                onNodeWithTag("$PAGE_TAG.it").performClick()
                pass(600)
                assertEquals(listOf("pet") to 6, did.toList() to round().size, what)
                onNodeWithTag(PAGE_TAG).performTouchInput { down(Offset(3f, 3f)); up() }
                pass(600)
                assertEquals(emptyList(), round(), what)
            }
        }
    }

    /** It is on the page with all of its name, can be pressed wherever that is, and is not before the buddy. */
    private fun ComposeUiTest.allOfIt(id: String, body: Rect, what: String) {
        val node = onNodeWithTag("$BUBBLE_TAG.$id").fetchSemanticsNode()
        val all = Rect(node.positionInRoot, Size(node.size.width.toFloat(), node.size.height.toFloat()))
        assertTrue(all.left >= 0 && all.right <= onNodeWithTag(PAGE_TAG).fetchSemanticsNode().size.width && all.top >= 0, "$what: $id at $all")
        // Its head, and not the air round that.
        assertFalse(all.overlaps(Rect(body.center.x - 20, body.center.y - 10, body.center.x + 20, body.bottom - 4)), "$what: $id at $all is before it at $body")
        val others = round().filter { it != id }.map { onNodeWithTag("$BUBBLE_TAG.$it").fetchSemanticsNode().run { Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat())) } }
        // They float, each by a little.
        assertTrue(others.none { it.deflate(4f).overlaps(all) }, "$what: $id at $all, the others at $others")
        val laid = mutableListOf<TextLayoutResult>()
        onAllNodes(SemanticsMatcher("its name") { it.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null && generateSequence(it.parent) { up -> up.parent }.any { up -> up.id == node.id } }, useUnmergedTree = true)
            .fetchSemanticsNodes().forEach { it.config[SemanticsActions.GetTextLayoutResult].action!!(laid) }
        for (it in laid) assertTrue(!it.didOverflowHeight && (0 until it.lineCount).none(it::isLineEllipsized), "$what: the name of $id is cut")
    }

    @Test
    fun `its page says why it feels like that, where the server does`() = onPage {
        assertFalse(there("$PAGE_TAG.why"), "an old one does not")
        state = there.copy(view = view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(pose = "worried", mood = "worried", energy = 64, why = "context-full"))))
        pass(400)
        assertTrue(has("A session is almost full."))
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
            // What it has said since stands under it, and that is over its head still.
            state = there.copy(view = view.copy(idea = idea, lines = view.lines + BuddyLine(9, t, idea.text) + BuddyLine(10, t, "All green.")))
            pass(50)
            assertTrue(has("just now: “All green.”") && has(idea.text))
            assertTrue(bounds("$BUDDY_ASKS_TAG").bottom <= bounds("$PAGE_TAG.it").center.y, "over its head")
        }
    }

    @Test
    fun `what waits for them in the garden is on its page, where there is a garden to go to`() {
        state = there.copy(view = view.copy(waits = BuddyView.PARTY))
        onPage {
            // A bubble beside it leads there.
            assertTrue(has("There is a party in the garden"))
            press("Its garden")
            assertEquals(listOf("garden"), did)
            state = there.copy(view = view.copy(waits = BuddyView.GOODBYE))
            pass(50)
            assertTrue(has("An old one waits in the garden to say goodbye"))
            press("Its garden")
            assertEquals(2, did.size)
            shot("waits")
            garden = false
            pass(50)
            assertFalse(has("An old one waits in the garden to say goodbye"))
            assertFalse(has("Its garden"))
        }
    }

    @Test
    fun `round it are its treats, its clothes, its things and some quiet`() = onPage {
        things = listOf(birthBubble { did += "birth"; rise.close() })
        pass(50)
        call()
        bubble("treat")
        bubble("meal")
        assertEquals("play", round().first(), "those again it has begun with")
        bubble("clothes")
        // What it wears is there with the others, and says so.
        assertEquals(listOf("back", "wear.bow", "wear.hat"), round())
        assertEquals("It is wearing this" to null, saysOf("wear.hat") to saysOf("wear.bow"))
        bubble("wear.bow")
        bubble("wear.hat")
        bubble("back")
        bubble("things")
        bubble("birth")
        call0("more")
        bubble("quiet")
        call0("more")
        // More than once, and it is seen what comes of that.
        bubble("poke")
        assertEquals("back", round().first())
        assertTrue(has("Hide it"))
        bubble("here.0")
        assertEquals(emptyList(), round())
        assertEquals(listOf("treat meal", "dress bow", "dress null", "birth", "hush 60", "poke", "hide"), did.filter { it != "pet" })
    }
    /** They are put up once more, and what is there under one of them. */
    private fun ComposeUiTest.call0(part: String) {
        if (round().isEmpty()) { onNodeWithTag("$PAGE_TAG.it").performClick(); pass(700) }
        bubble(part)
    }

    @Test
    fun `what can be played with it is the first of them, and what cannot be says why`() = onPage {
        call()
        // Nothing moves here.
        bubble("play")
        onNodeWithTag("$PAGE_TAG.told").assertTextEquals("Nothing moves here, so it cannot play.")
        assertEquals("Nothing moves here, so it cannot play.", saysOf("play"))
        plays = true
        pass(50)
        assertFalse(there("$PAGE_TAG.told"), "that is over")
        bubble("play")
        for (it in listOf("ball", "hide", "lift")) assertTrue(it in round(), "$it: ${round()}")
        bubble("hide")
        assertEquals(listOf("play HIDE") to emptyList(), did to round())
        shot("play")
        // Nobody plays with one that sleeps, or is not there.
        for ((pose, why) in listOf("asleep" to "It is asleep.", "away" to "It is on a trip.")) {
            state = there.copy(view = view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(pose = pose, mood = "content", energy = 64))))
            pass(50)
            call()
            bubble("play")
            assertFalse("hide" in round(), pose)
            onNodeWithTag("$PAGE_TAG.told").assertTextEquals(why)
            assertEquals(emptyList(), did)
            onNodeWithTag("$PAGE_TAG.it").performClick()
            pass(600)
        }
        garden = false
        plays = false
        state = there
        pass(50)
        call()
        assertEquals("There is no garden to play in.", saysOf("play"))
    }

    @Test
    fun `on its trip there are the games of that place, and not those at home`() = onPage {
        plays = true
        val (home, away) = listOf("ball", "hide", "lift") to listOf("kite", "roast", "stones", "treasure")
        fun on(phase: String, vararg games: String) { state = there.copy(view = view.copy(outing = BuddyOuting(1, "woods", phase, "look", plays = games.toList()))) }
        on("there", "roast", "treasure", "chess")
        pass(50)
        call()
        bubble("play")
        assertEquals(emptyList<String>() to listOf("roast", "treasure"), home.filter { it in round() } to away.filter { it in round() })
        bubble("treasure")
        assertEquals(listOf("play TREASURE"), did)
        // About to go it is at home still, and what there will be to play is no matter yet.
        on("packed", "kite")
        pass(50)
        call()
        bubble("play")
        assertEquals(home to emptyList<String>(), home.filter { it in round() } to away.filter { it in round() })
        bubble("lift")
        // In its hut there is none.
        on("there")
        pass(50)
        call()
        bubble("play")
        assertTrue((home + away).none { it in round() } && did.isEmpty(), "$did")
    }

    @Test
    fun `what cannot be done now waits, and says why`() {
        state = there.copy(view = view.copy(treat = BuddyTreat(1, "meal", "cooking", t), hush = BuddyHush(t + 60_000), buddy = view.buddy!!.copy(wardrobe = emptyList(), dressed = null)))
        onPage {
            call()
            onNodeWithTag("$PAGE_TAG.state").assertTextEquals("making something…")
            for ((id, why) in listOf("treat" to "It is still at its meal.", "clothes" to "It has no clothes yet.", "things" to "It has nothing to show yet.")) {
                assertEquals(why, saysOf(id))
                bubble(id)
                onNodeWithTag("$PAGE_TAG.told").assertTextEquals(why)
            }
            bubble("more")
            assertFalse("quiet" in round())
            bubble("talk")
            assertEquals(listOf("hush null"), did)
            // Its words have no way to come: it takes no treat, and says so.
            state = there.copy(view = view.copy(ready = false))
            pass(50)
            call()
            assertEquals("It cannot make anything now.", saysOf("treat"))
            wrong = "This server did not answer"
            pass(50)
            onNodeWithTag("$PAGE_TAG.wrong").assertTextEquals("This server did not answer")
        }
    }

    @Test
    fun `what a treat costs is asked over its head, and whatever is no yes is a no`() = onPage {
        fun asks() { asked = BuddyConfirm("Give Skaii a feast?", "This feast uses Opus time.", "Give it", "Not now", "feast", onYes = { did += "yes"; asked = null }, onNo = { did += "no"; asked = null }) }
        val ways = listOf<Pair<String, ComposeUiTest.() -> Unit>>(
            "the no" to { press("Not now") }, "a press beside it" to { onNodeWithTag("$PAGE_TAG.name").performTouchInput { down(center); up() } }, "a step back" to { runOnUiThread { assertTrue(rise.goesBack && rise.back()) } },
            "Escape" to { onNodeWithText("Not now", useUnmergedTree = true).performKeyInput { pressKey(Key.Escape) } }, "leaving" to { runOnUiThread { rise.leaves() } },
        )
        for ((way, turn) in ways) {
            call()
            bubble("treat")
            runOnUiThread { asks() }
            pass(700)
            // Alone there, and over its head.
            assertEquals(emptyList(), round(), way)
            assertTrue(has("Give Skaii a feast?") && has("This feast uses Opus time."), way)
            assertTrue(bounds("$BUDDY_SECTION_TAG.asked").bottom <= bounds("$PAGE_TAG.it").center.y, way)
            shot("asked")
            turn()
            pass(700)
            assertEquals(listOf("no"), did, way)
            assertFalse(has("Give Skaii a feast?"), way)
            // The treats are there again: somebody may have meant another one.
            if (rise.up) runOnUiThread { rise.close() }
            pass(400)
        }
        call()
        runOnUiThread { asks() }
        pass(700)
        press("Give it")
        assertEquals(listOf("yes"), did)
    }

    @Test
    fun `a step back leads from the treats to the first of them, and from there to its page`() = onPage {
        assertFalse(rise.goesBack)
        call()
        bubble("treat")
        runOnUiThread { assertTrue(rise.goesBack && rise.back()) }
        pass(600)
        assertEquals("play", round().first())
        runOnUiThread { assertTrue(rise.goesBack && rise.back()) }
        pass(600)
        assertEquals(emptyList(), round())
        assertFalse(rise.goesBack)
        runOnUiThread { assertFalse(rise.back()) }
    }

    @Test
    fun `what it says is over its head for as long as that is new, and then under it`() {
        val now = BuddyLine(9, t - 1_000, "All green.")
        state = there.copy(view = view.copy(lines = view.lines + now))
        onPage {
            assertTrue(has("All green."))
            assertFalse(there("$PAGE_TAG.last"), "not twice")
            assertTrue(bounds("$PAGE_TAG.said").bottom <= bounds("$PAGE_TAG.it").center.y, "over its head: ${bounds("$PAGE_TAG.said")}")
            shot("says")
            // While something can be done with it that has the place.
            call()
            assertFalse(there("$PAGE_TAG.said"))
            state = there.copy(view = view.copy(lines = listOf(now.copy(at = t - 30 * 3_600_000L))))
            pass(100)
            assertFalse(there("$PAGE_TAG.last"), "that was yesterday")
        }
    }

    @Test
    fun `an egg in the meadow is hatched, or not now`() {
        state = egg
        onPage {
            assertTrue(has("An egg is waiting"))
            onNodeWithTag("$PAGE_TAG.it").performClick()
            pass(600)
            // They are there by themselves: there is nothing else to be done with an egg.
            assertEquals(listOf("hatch", "notNow"), round())
            bubble("hatch")
            bubble("notNow")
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
            assertEquals(listOf("hatch"), did)
            assertTrue(has("Hatch it"), "and that is written under it")
            shot("meadow-old")
            // Without a garden it is among all that can be done as well.
            garden = false
            pass(50)
            call()
            bubble("hatch")
            assertEquals(listOf("hatch"), did)
        }
    }

    @Test
    fun `a press on the words under its egg is one on the egg`() {
        state = there.copy(view = view.copy(canHatch = true, egg = BuddyEgg(t)), egg = sheet("egg"))
        onPage {
            val young = bounds("$PAGE_TAG.egg")
            for (down in listOf(8f, 16f)) onRoot().performTouchInput { click(Offset(young.center.x, young.bottom + down)) }
            pass(100)
            assertEquals(listOf("hatch", "hatch"), did)
            // Beside them there is only grass.
            onRoot().performTouchInput { click(Offset(young.center.x - 80, young.bottom + 12)) }
            pass(100)
            assertEquals(2, did.size)
        }
    }

    @Test
    fun `that it is to be quiet can be seen on its page, and a press on that leads to what ends it`() {
        state = there.copy(view = view.copy(hush = BuddyHush(t + 3_600_000)))
        onPage {
            val sign = onNodeWithTag("$PAGE_TAG.quiet").fetchSemanticsNode()
            assertTrue(sign.config[SemanticsProperties.ContentDescription].single().startsWith("It is quiet until "))
            val (itself, body) = sign.boundsInRoot to bounds("$PAGE_TAG.it")
            assertFalse(itself.overlaps(body), "$itself $body")
            shot("quiet")
            onNodeWithTag("$PAGE_TAG.quiet").performClick()
            pass(700)
            assertTrue("talk" in round(), "${round()}")
            assertFalse(there("$PAGE_TAG.quiet"), "one thing at a time in its picture")
            bubble("talk")
            assertEquals(listOf("hush null"), did)
            state = there
            runOnUiThread { rise.close() }
            pass(700)
            assertFalse(there("$PAGE_TAG.quiet"))
        }
    }

    @Test
    fun `on a low screen its picture leaves room for the words, and the page can be moved`() = onPage(tallest = 150.dp, height = 300.dp) {
        // Fifty rows of the meadow, those from under the sky to the grass before it.
        val it = bounds("$PAGE_TAG.it")
        assertEquals(150f - 12 * 3, it.bottom)
        assertTrue(it.top >= 0)
        // There is no room round it: they come up under its picture, and the page goes up until all of them can be seen.
        call()
        for (id in round()) assertTrue(onNodeWithTag("$BUBBLE_TAG.$id").fetchSemanticsNode().run { positionInRoot.y >= bounds("$PAGE_TAG.it").bottom && positionInRoot.y + size.height <= 300 }, id)
        onRoot().performTouchInput { down(Offset(200f, 280f)); repeat(10) { moveBy(Offset(0f, -40f)) }; up() }
        pass(1_000)
        bubble("more")
        assertTrue("quiet" in round())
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

    /** Its page in a sheet over a list, as on a phone, with the questions its verbs ask. [turn] makes all of that anew, as a phone does that is turned. */
    @OptIn(ExperimentalMaterial3Api::class)
    private fun inSheet(about: BuddyState, test: ComposeUiTest.(turn: () -> Unit) -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        val questions = BuddyQuestions()
        var made by mutableStateOf(0)
        open = true
        setContent {
            key(made) {
                Phone {
                    Box(Modifier.fillMaxSize())
                    val verbs = buddyVerbs(BuddyKeeper(HuginnClient({ "" }, { "" }), "android") { 0 }, about.view!!, { did += "asked" }, questions, dialogs = !open)
                    if (open) ModalBottomSheet({ open = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), dragHandle = null) {
                        BuddyPage(
                            about, t, minutesLeftToday = 300, playing, verbs, onPet = {}, onActed = {}, here = emptyList(), onNotNow = {}, tallest = 400.dp,
                            onGarden = {}, rise = remember { BuddyRise(round = true).also { rise = it } },
                        )
                    }
                }
            }
        }
        pass(1_000)
        test { made++; pass(1_000) }
    }
    private var open by mutableStateOf(true)

    /** All that can be asked on its page, what leads to that, and what is asked. */
    private val asks = listOf<Triple<String, BuddyState, ComposeUiTest.() -> Unit>>(
        Triple("Give Skaii a feast?", there.copy(view = view.copy(warnings = mapOf("feast" to "This feast uses Opus time.")))) { call(); bubble("treat"); bubble("feast") },
        Triple("Shall it go on?", there.copy(view = view.copy(idea = BuddyIdea(7, t, "I would like to paint the whole family.", "feast"), warnings = mapOf("feast" to "This feast uses Opus time.")))) { pass(1_000); press("Go on") },
        Triple("Hatch the egg?", there.copy(view = view.copy(canHatch = true, egg = BuddyEgg(t)), egg = sheet("egg"))) { onNodeWithTag("$PAGE_TAG.egg").performClick(); pass(700) },
    )

    @Test
    fun `whoever closes its sheet has said no to what is asked there`() {
        for ((title, about, leads) in asks) inSheet(about) {
            leads()
            assertTrue(has(title), title)
            // Beside the sheet, on what is over it.
            onAllNodes(isRoot()).onLast().performTouchInput { click(Offset(200f, 20f)) }
            pass(1_500)
            assertFalse(open, "$title: it is closed")
            assertFalse(has(title), "$title: and that is asked nowhere else")
            open = true
            pass(1_500)
            assertFalse(has(title), "$title: nor the next time")
            assertEquals(emptyList(), did)
        }
    }

    @Test
    fun `what is asked in its sheet is asked there still once the phone has been turned`() {
        for ((title, about, leads) in asks) inSheet(about) { turn ->
            leads()
            assertTrue(has(title), title)
            turn()
            assertTrue(has(title), title)
            assertTrue(there("$BUDDY_SECTION_TAG.asked"), "$title: over its head")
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
        onPage { assertTrue(abs(bounds("$PAGE_TAG.it").center.x - 160) < 12, "on its shade: ${bounds("$PAGE_TAG.it")}") }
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
