package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.BuddyWay
import com.silencelen.huginn.ui.FollowNewest
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json

private const val ROWS = 60

/**
 * The buddy on an unfolded phone, with a list on the left and a conversation on the right: one of it, wherever it is on its way.
 * One dp is one pixel here, and all of it is black but the buddy.
 *
 * Set `BUDDY_SHOTS=<dir>` to also write pictures of its way as PNGs, for looking at.
 */
@OptIn(ExperimentalTestApi::class)
class BuddyAcrossHalvesTest {
    private val shots = System.getenv("BUDDY_SHOTS")?.let(::File)
    private val json = Json { ignoreUnknownKeys = true }
    private fun sheet(name: String): BuddySheet = json.decodeFromString(javaClass.getResource("/buddy/$name.json")!!.readText())

    private val view = BuddyView(hatched = true, buddy = Buddy(name = "Skaii", stage = "grown", mood = BuddyMood(pose = "idle", mood = "content", energy = 64)))
    private val there = BuddyState(available = true, view = view, sheet = sheet("idle"), peek = sheet("peek"))
    private val waits = there.copy(view = view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(mood = "waiting", popOut = true))))
    private val playing = MutableStateFlow(true)

    private var state by mutableStateOf(waits)
    /** Neither its meadow nor its garden has it. */
    private var shown by mutableStateOf(true)
    private var usable by mutableStateOf(true)
    /** Whether a conversation is open beside the list. */
    private var open by mutableStateOf(true)
    private var listed by mutableStateOf(true)
    private var opened = 0
    /** What of the list can be pressed, from here to there along its foot, and what of that has been. */
    private var under = mapOf<String, IntRange>()
    private val pressed = mutableListOf<String>()
    /** So far the list has been drawn, down the screen. */
    private var drawn = 0f
    private val acted = mutableListOf<Long>()
    private val talk = LazyListState()
    private val drags = MutableInteractionSource()
    private lateinit var walk: BuddyWalk

    private fun unfolded(way: LayoutDirection = LayoutDirection.Ltr, test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        walk = BuddyWalk(now = { mainClock.currentTime }, chance = { 0f }, way = BuddyWay.RISE, pixel = 2f)
        val flow = MutableStateFlow(state)
        setContent {
            HuginnTheme(darkTheme = true) { CompositionLocalProvider(LocalLayoutDirection provides way) {
                flow.value = state
                LaunchedEffect(Unit) { walk.follow(flow) }
                Row(Modifier.size(700.dp, 700.dp).background(Color.Black)) {
                    if (listed) Box(Modifier.width(292.dp).fillMaxHeight()) {
                        Box(Modifier.fillMaxSize().draggable(rememberDraggableState { drawn += it }, Orientation.Vertical)) {
                            for ((what, at) in under) Box(Modifier.align(Alignment.BottomStart).offset(x = at.first.dp).size((at.last - at.first).dp, 72.dp).clickable(onClickLabel = what) { pressed += what })
                        }
                        BuddyOnEdge(state, shown, playing, onOpen = { opened++ }, onActed = { acted += it }, Modifier.align(Alignment.BottomStart), walk = walk)
                    }
                    Box(Modifier.width(24.dp).fillMaxHeight())
                    Column(Modifier.weight(1f).fillMaxHeight()) { if (open) {
                        Box(Modifier.weight(1f).fillMaxWidth().testTag("talk")) {
                            FollowNewest(talk, itemCount = ROWS, revision = 0, key = 0, scrollbar = drags)
                            LazyColumn(Modifier.fillMaxSize(), talk) { items(ROWS) { Box(Modifier.fillMaxWidth().height(30.dp)) } }
                        }
                        BuddyUnderConversation(state, walk, talk, drags, usable, playing, onOpen = { opened++ }, onActed = { acted += it }, elsewhere = !shown, beside = listed)
                        Box(Modifier.fillMaxWidth().height(80.dp))
                    } }
                }
            } }
        }
        pass(700)
        test()
    }

    private fun ComposeUiTest.pass(ms: Long, watch: () -> Unit = {}) {
        val end = mainClock.currentTime + ms
        while (mainClock.currentTime < end) { mainClock.advanceTimeByFrame(); watch() }
    }
    private fun ComposeUiTest.until(ms: Long, watch: () -> Unit = {}, done: () -> Boolean) {
        val end = mainClock.currentTime + ms
        while (!done()) { check(mainClock.currentTime < end) { "not within $ms ms: ${walk.out.value}" }; mainClock.advanceTimeByFrame(); watch() }
    }
    private fun ComposeUiTest.shot(name: String) {
        shots?.let { it.mkdirs(); ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "$name.png")) }
    }
    /** Where it is, as far as it can be seen. */
    private fun ComposeUiTest.its(): List<Rect> = onAllNodesWithTag(BUDDY_PEEK_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 && it.height > 0 }
    private fun ComposeUiTest.drawnIn(part: Rect): Int {
        val map = onRoot().captureToImage().toPixelMap()
        var n = 0
        for (y in part.top.toInt() until part.bottom.toInt()) for (x in part.left.toInt() until part.right.toInt()) if (map[x, y].let { it.red + it.green + it.blue } > 0.02f) n++
        return n
    }

    private val list = Rect(0f, 0f, 292f, 700f)
    private val seam = Rect(292f, 0f, 316f, 700f)
    private val beside = Rect(316f, 0f, 700f, 620f)
    private val box = Rect(316f, 620f, 700f, 700f)

    @Test
    fun `there is one of it all the way over and back, on the foot of the list and then on the message box`() {
        for (way in LayoutDirection.entries) unfolded(way) {
            val home = its().single()
            assertEquals(700f, home.bottom)
            assertTrue(abs((if (way == LayoutDirection.Ltr) home.center.x else 700 - home.center.x) - BuddyWalk.RISE_AT) < 6, "$home")
            var none = 0
            var most = 0
            val stood = mutableSetOf<Float>()
            fun look() {
                val now = its()
                assertTrue(now.size <= 1, "two of it: $now at ${walk.out.value}")
                if (now.isEmpty()) none++ else { most = maxOf(most, none); none = 0; stood += now.single().bottom }
            }
            pass(3_000, ::look)
            assertEquals(700f, its().single().bottom)
            assertTrue(abs(its().single().center.x - home.center.x) > 20, "it is on its way")
            assertTrue(drawnIn(Rect(0f, 0f, 700f, 700f)) > 300)
            shot("across-$way-foot")
            pass(9_000, ::look)
            val there = its().single()
            assertEquals(620f, there.bottom, "it stands on the message box")
            assertTrue(if (way == LayoutDirection.Ltr) there.left > 316 else there.right < 384, "$there")
            shot("across-$way-over")
            if (way == LayoutDirection.Ltr) {
                assertEquals(listOf(0, 0, 0), listOf(list, seam, box).map { drawnIn(it) }, "nothing of it is anywhere else")
                assertTrue(drawnIn(beside) > 300)
            }
            walk.call()
            pass(12_000, ::look)
            assertEquals(home, its().single(), "it is back where it was")
            assertEquals(setOf(700f, 620f), stood)
            assertTrue(most in 1..45, "behind the seam for $most frames")
            assertFalse(walk.room.value)
        }
    }

    @Test
    fun `with the list shut it comes up over the message box as on a phone that is folded`() {
        listed = false
        unfolded {
            assertEquals(emptyList(), its())
            pass(2_000)
            assertEquals(620f, its().single().bottom)
            // The list is there again, and has it.
            listed = true
            pass(700)
            assertEquals(700f, its().single().bottom)
        }
    }

    @Test
    fun `a tap on it opens its meadow wherever it is, and there is none of it left out here`() {
        for (ms in listOf(100L, 3_000L, 9_000L)) unfolded {
            opened = 0
            shown = true
            pass(ms)
            onNodeWithTag(BUDDY_PEEK_TAG).performClick()
            pass(50)
            assertEquals(1, opened, "after $ms ms")
            shown = false
            pass(600)
            assertEquals(emptyList(), its(), "after $ms ms")
            pass(5_000) { assertEquals(emptyList(), its()) }
            // The meadow is closed, and it comes up in its place.
            shown = true
            pass(700)
            assertEquals(700f to true, its().single().let { it.bottom to (abs(it.center.x - BuddyWalk.RISE_AT) < 6) })
        }
    }

    /** A finger on [at], never quite still, and up again. */
    private fun ComposeUiTest.press(at: Offset) {
        onRoot().performTouchInput { down(at); for (n in 1..4) { advanceEventTime(16); moveBy(Offset(0f, 0.5f)) }; advanceEventTime(16); up() }
        pass(50)
    }

    /** Whether the box it goes along in says that what lies beside that hears of a finger too: a phone asks this box, which a desktop does not. */
    private fun ComposeUiTest.sharing() =
        onNodeWithTag(BUDDY_EDGE_TAG).fetchSemanticsNode().layoutInfo.getModifierInfo().indexOfFirst { it.modifier::class.simpleName == "LetsThrough" } > 0

    @Test
    fun `on its way along the foot of the list whatever it is in front of is pressed, and not it`() {
        under = mapOf("a chat" to 40..130, "a new one" to 190..276)
        for (way in LayoutDirection.entries) unfolded(way) {
            opened = 0
            pressed.clear()
            fun along(at: Float) = if (way == LayoutDirection.Ltr) at else 700 - at
            // In its place it is what is pressed there.
            assertFalse(sharing())
            press(its().single().center)
            assertEquals(listOf<String>() to 1, pressed.toList() to opened)
            until(12_000) { its().singleOrNull()?.let { along(it.center.x) > 115 } == true }
            assertTrue(sharing())
            press(its().single().center)
            assertEquals(listOf("a chat") to 1, pressed.toList() to opened)
            // Where there is nothing it is.
            until(12_000) { its().singleOrNull()?.let { along(it.center.x) > 160 } == true }
            press(its().single().center)
            assertEquals(listOf("a chat") to 2, pressed.toList() to opened)
            // And a finger that draws the list draws it from there as well.
            drawn = 0f
            val from = its().single().center
            onRoot().performTouchInput { down(from); repeat(10) { advanceEventTime(16); moveBy(Offset(0f, -10f)) }; advanceEventTime(16); up() }
            pass(50)
            assertTrue(drawn < -50f, "$drawn")
            assertEquals(listOf("a chat") to 2, pressed.toList() to opened)
            until(12_000) { its().singleOrNull()?.let { along(it.center.x) > 230 } == true }
            press(its().single().center)
            assertEquals(listOf("a chat", "a new one") to 2, pressed.toList() to opened)
            // Beside it nothing has changed.
            press(Offset(along(60f), 690f))
            assertEquals(listOf("a chat", "a new one", "a chat") to 2, pressed.toList() to opened)
        }
    }

    /** What a finger at [at] has read out, by what a press there does: a tag is nothing to a reader, and a list is what is found where nothing else is. */
    private fun ComposeUiTest.readAt(at: Offset): List<String> {
        val says = SemanticsMatcher("it says something") { node -> node.boundsInRoot.contains(at) && SemanticsActions.ScrollBy !in node.config && node.config.any { it.key != SemanticsProperties.TestTag } }
        return onAllNodes(says, useUnmergedTree = true).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsActions.OnClick)?.label ?: "${it.config}" }
    }

    @Test
    fun `a finger that has things read out finds it in its place, and on its way whatever it is in front of`() {
        val home = "Go to its meadow"
        under = mapOf("a chat" to 40..130)
        for (way in LayoutDirection.entries) unfolded(way) {
            fun along(at: Float) = if (way == LayoutDirection.Ltr) at else 700 - at
            assertEquals(listOf("a chat", home), readAt(its().single().center))
            until(12_000) { its().singleOrNull()?.let { along(it.center.x) > 115 } == true }
            assertEquals(listOf("a chat"), readAt(its().single().center))
            until(12_000) { its().singleOrNull()?.let { along(it.center.x) > 160 } == true }
            assertEquals(listOf(), readAt(its().single().center))
            until(12_000) { its().singleOrNull()?.bottom == 620f }
            repeat(20) { pass(200); assertEquals(listOf(), readAt(its().single().center), "over the message box") }
            walk.call()
            until(12_000) { walk.out.value == null }
            pass(100)
            assertEquals(listOf("a chat", home), readAt(its().single().center), "it is back")
        }
        // With the list shut its place is over the message box.
        listed = false
        unfolded {
            pass(2_000)
            assertEquals(listOf(home), readAt(its().single().center))
        }
    }

    @Test
    fun `while something else has its place over there it stays under the list, and runs home from there`() {
        usable = false
        unfolded {
            pass(20_000) { assertEquals(700f, its().single().bottom) }
            usable = true
            pass(10_000)
            assertEquals(620f, its().single().bottom)
            usable = false
            // It is seen to go, and is not there for longer than it takes to look up.
            pass(100)
            assertEquals(1, its().size)
            until(1_300) { walk.out.value == null }
            assertEquals(700f, its().single().bottom)
            assertTrue(abs(its().single().center.x - BuddyWalk.RISE_AT) < 6)
            assertEquals(0, drawnIn(beside))
        }
    }

    @Test
    fun `whatever it was over there on is gone, and it comes up under the list`() = unfolded {
        pass(10_000)
        assertEquals(620f, its().single().bottom)
        open = false
        pass(BuddyWalk.LOST_MS + 100)
        assertTrue(its().all { it.bottom == 700f && it.height < 40 }, "it comes up, and does not stand there all at once: ${its()}")
        pass(700)
        assertEquals(700f, its().single().bottom)
        // Somebody opens nothing, and its garden comes: it goes down for that.
        shown = false
        pass(700)
        assertEquals(emptyList(), its())
    }

    @Test
    fun `an egg opens under the list, and the conversation beside that does not take it for seen`() {
        state = there.copy(act = BuddyAct(3, BuddyClips.HATCHING, sheet("egg")), acts = 3)
        unfolded {
            assertEquals(700f, its().single().bottom)
            assertEquals(emptyList(), acted, "it is to be seen to the end")
        }
    }
}
