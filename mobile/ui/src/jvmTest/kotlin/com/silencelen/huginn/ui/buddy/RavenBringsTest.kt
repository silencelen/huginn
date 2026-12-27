package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyBrings
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.RavenComes
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json

/**
 * Huginn brings the first egg: under the list on a computer, and over the bar of tabs on a phone. Painted from sheets the
 * server really drew (`resources/buddy`). One dp is one pixel here.
 *
 * Set `BUDDY_SHOTS=<dir>` to also write pictures of the way, for looking at.
 */
@OptIn(ExperimentalTestApi::class)
class RavenBringsTest {
    private val shots = System.getenv("BUDDY_SHOTS")?.let(::File)
    private fun sheet(name: String): BuddySheet = Json { ignoreUnknownKeys = true }.decodeFromString(javaClass.getResource("/buddy/$name.json")!!.readText())

    private val brings = BuddyBrings(sheet("raven"), sheet("cloth"))
    private val alone = BuddyState(available = true, view = BuddyView(hatched = false, canHatch = true), egg = sheet("egg"))
    private var state by mutableStateOf(alone.copy(brings = brings))
    private val playing = MutableStateFlow(true)
    private var still by mutableStateOf(false)
    private var fromTheRight by mutableStateOf(false)
    private var here by mutableStateOf(true)
    private var attended by mutableStateOf(true)
    private var came = 0
    private var over = 0
    private var rows = 0
    private var hatched = 0
    private var opened = 0
    private val ends = brings.way(0, 0).ends

    private fun brought() { over++; state = state.copy(brings = null) }

    /** The list, black on black, and under it [foot]. */
    private fun shown(wide: Int, high: Int, bar: Int, foot: @Composable (Modifier) -> Unit, test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                CompositionLocalProvider(LocalLayoutDirection provides if (fromTheRight) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Column(Modifier.size(wide.dp, high.dp).clipToBounds().background(Color.Black)) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            Box(Modifier.fillMaxSize().clickable { rows++ })
                            if (here) foot(Modifier.align(Alignment.BottomStart))
                        }
                        Box(Modifier.fillMaxWidth().height(bar.dp))
                    }
                }
            }
        }
        mainClock.advanceTimeByFrame()
        test()
    }

    private fun section(sees: Boolean = true, test: ComposeUiTest.() -> Unit) = shown(320, 620, 0, { place ->
        remember { playing.value = sees }
        Box(place) { BuddySection(state, 1_800_000_000_000L, playing, onPet = {}, onHatch = { hatched++ }, onActed = {}, still = still, attended = attended, onCame = { came++ }, onBrought = ::brought) }
    }, test)

    private fun edge(test: ComposeUiTest.() -> Unit) = shown(411, 700, 80, { place ->
        BuddyOnEdge(state, true, playing, onOpen = { opened++ }, onActed = {}, place, still = still, onCame = { came++ }, onBrought = ::brought)
    }, test)

    private fun ComposeUiTest.pass(ms: Long, watch: () -> Unit = {}) {
        val end = mainClock.currentTime + ms
        while (mainClock.currentTime < end) { mainClock.advanceTimeByFrame(); watch() }
    }
    private fun ComposeUiTest.has(words: String) = onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.isBrought() = onAllNodesWithContentDescription(BuddyWords.BRINGS).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.there(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Every column and row of the window with something in it, and what colour that is. */
    private fun ComposeUiTest.drawn(): Map<Pair<Int, Int>, Color> {
        val map = onRoot().captureToImage().toPixelMap()
        val all = LinkedHashMap<Pair<Int, Int>, Color>()
        for (y in 0 until minOf(map.height, 700)) for (x in 0 until minOf(map.width, 411)) map[x, y].let { if (it.red + it.green + it.blue > 0.05f) all[x to y] = it }
        return all
    }
    private val Map<Pair<Int, Int>, Color>.columns get() = keys.minOf { it.first }..keys.maxOf { it.first }
    private val Map<Pair<Int, Int>, Color>.rows get() = keys.minOf { it.second }..keys.maxOf { it.second }

    private fun ComposeUiTest.look(name: String) {
        shots?.let { it.mkdirs(); ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "$name.png")) }
    }

    /** From its first moment to its last, with a picture of it every so often. */
    private fun ComposeUiTest.watched(name: String) {
        for (ms in listOf(400L, 1000, 1600, 2500, 3100, 3500, 4400, 6000, 7700, 8300, 8900, 9500)) {
            pass(ms - (mainClock.currentTime - 32).coerceAtLeast(0))
            look("$name-${"%05d".format(ms)}")
        }
    }

    @Test
    fun `under the list it flies in, sets the egg down, and nothing is said until it has gone`() = section {
        assertEquals(emptyMap(), drawn(), "nobody is there yet")
        assertTrue(isBrought(), "but whoever does not see it hears of it")
        pass(RavenComes.DOWN_MS - 200)
        assertEquals(0, came)
        assertTrue(drawn().size > 5_000)
        assertTrue(!has(BuddyWords.EGG_WAITS) && !has("Hatch it"))
        pass(400)
        assertEquals(1, came)
        assertEquals(0, over)
        assertTrue(!has("Hatch it"))
        pass(ends - RavenComes.DOWN_MS)
        assertEquals(1 to 1, came to over)
        assertTrue(!isBrought() && has(BuddyWords.EGG_WAITS))
        onNodeWithText("Hatch it").performClick()
        assertEquals(1, hatched)
        pass(20_000)
        assertEquals(1 to 1, came to over)
    }

    @Test
    fun `it waits until somebody sits at this screen, and then goes on whatever they do`() {
        attended = false
        section {
            pass(20_000)
            assertEquals(emptyMap(), drawn())
            assertTrue(!isBrought() && !has(BuddyWords.EGG_WAITS) && !has("Hatch it"), "and nothing is said of an egg that is not there")
            attended = true
            pass(1_000)
            assertTrue(isBrought() && drawn().isNotEmpty())
            attended = false
            pass(ends)
            assertEquals(1 to 1, came to over)
            assertTrue(has(BuddyWords.EGG_WAITS))
        }
    }

    @Test
    fun `where nothing moves the egg is there, and the server hears of it once somebody is`() {
        still = true
        attended = false
        section {
            pass(5_000)
            assertTrue(has(BuddyWords.EGG_WAITS))
            assertEquals(0, came)
            attended = true
            pass(100)
            assertEquals(1, came)
        }
    }

    @Test
    fun `the egg stays where it has been set down`() = section {
        pass(ends - 40)
        val was = drawn().filterKeys { it.first < 110 }
        assertTrue(was.size > 1_000)
        assertEquals(0, over)
        pass(80)
        assertEquals(1, over)
        assertEquals(was, drawn().filterKeys { it.first < 110 }, "not one of its pixels has changed")
    }

    @Test
    fun `it comes in by the near edge with its feet over the ground, and leaves over the list by the other one`() = section {
        val all = mutableListOf<Map<Pair<Int, Int>, Color>>()
        while (over == 0) { pass(100); drawn().takeIf { it.isNotEmpty() }?.let(all::add) }
        assertTrue(all.first().columns.let { it.first == 0 && it.last < 100 }, "in from the left: ${all.first().columns}")
        assertTrue(all.any { it.columns.last == 319 }, "out to the right")
        assertTrue(all.minOf { it.rows.first } < 330, "over the list: ${all.minOf { it.rows.first }}")
        val ground = all.last().rows.last
        assertTrue(all.all { it.rows.last <= ground }, "and never under the egg's foot, which is at $ground: ${all.maxOf { it.rows.last }}")
    }

    @Test
    fun `its face is in view as it sets the egg down, and all of it while it stands there`() = section {
        pass(RavenComes.DOWN_MS - 40)
        assertTrue(drawn().columns.last in 180..310, "its beak: ${drawn().columns}")
        pass(RavenComes.BOWS_MS - RavenComes.DOWN_MS - 100)
        assertTrue(drawn().columns.let { it.first > 0 && it.last in 300..318 }, "to the end of its tail: ${drawn().columns}")
    }

    @Test
    fun `while nobody can see it it waits where it is`() = section(sees = false) {
        pass(60_000)
        assertEquals(emptyMap(), drawn())
        assertEquals(0 to 0, came to over)
        playing.value = true
        pass(1_500)
        playing.value = false
        pass(50)
        val was = drawn()
        pass(60_000)
        assertEquals(was, drawn())
        assertEquals(0, came)
        playing.value = true
        pass(ends)
        assertEquals(1 to 1, came to over)
    }

    @Test
    fun `where nothing moves the egg is simply there`() {
        still = true
        section {
            pass(50)
            assertEquals(1 to 1, came to over)
            assertTrue(has("Hatch it") && !isBrought())
        }
    }

    @Test
    fun `whoever saw it set down and goes elsewhere finds the egg there after that, and else it comes once more`() = section {
        pass(1_000)
        here = false
        pass(100)
        assertEquals(0 to 0, came to over)
        here = true
        pass(RavenComes.DOWN_MS + 200)
        assertEquals(1 to 0, came to over)
        here = false
        pass(100)
        assertEquals(1 to 1, came to over)
        here = true
        pass(100)
        assertTrue(has("Hatch it") && !isBrought())
    }

    @Test
    fun `on a phone it is set down on the bar of tabs, and what is under it can be used meanwhile`() = edge {
        pass(RavenComes.LANDS_MS + 200)
        assertTrue(!there(BUDDY_PEEK_TAG), "it is no button yet")
        val all = drawn()
        assertEquals(619, all.rows.last, "on the edge")
        onRoot().performTouchInput { click(Offset(60f, 580f)) }
        assertEquals(1 to 0, rows to opened)
        pass(ends - RavenComes.LANDS_MS - 240)
        val was = drawn().filterKeys { it.first < 140 }
        assertTrue(was.size > 400)
        while (over == 0) pass(16)
        pass(16)
        assertEquals(1 to 1, came to over)
        assertEquals(was, drawn(), "it alone is there, and does not come up from under the edge again")
        onNodeWithTag(BUDDY_PEEK_TAG).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `for somebody who reads from the right all of that is the other way round`() {
        val moments = listOf(700L, 1_900, RavenComes.LANDS_MS - 60, RavenComes.BOWS_MS, ends - 900, ends + 200)
        fun way(): List<IntRange> {
            val all = mutableListOf<IntRange>()
            state = alone.copy(brings = brings)
            edge { for (ms in moments) { pass(ms - mainClock.currentTime.coerceAtMost(ms)); all += drawn().columns } }
            return all
        }
        val them = way()
        fromTheRight = true
        val us = way()
        assertEquals(moments.size, us.size)
        us.zip(them).forEach { (we, they) -> assertTrue(abs(we.first + they.last - 410) <= 2 && abs(we.last + they.first - 410) <= 2, "$us and $them") }
        assertTrue(us.first().last == 410 && us.first().first > 250, "in from the right: ${us.first()}")
        assertTrue(us.last().first > 280, "and there is only the egg then: ${us.last()}")
    }

    @Test
    fun `pictures of the way`() {
        if (shots == null) return
        section { watched("pane") }
        state = alone.copy(brings = brings)
        edge { watched("phone") }
    }
}
