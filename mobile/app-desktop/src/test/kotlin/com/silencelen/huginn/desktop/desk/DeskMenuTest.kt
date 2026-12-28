package com.silencelen.huginn.desktop.desk

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.buddy.Bubble
import com.silencelen.huginn.ui.buddy.BubblesAlone
import com.silencelen.huginn.ui.buddy.BuddyOwn
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.awt.Rectangle
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import javax.accessibility.AccessibleRole
import javax.accessibility.AccessibleState
import javax.swing.SwingUtilities
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler

/** What can be done with the buddy on the desktop, round it: where its bubbles are, what is behind them, and what a press does. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class DeskMenuTest {
    private val picked = mutableListOf<String>()
    private val rows = listOf(BuddyOwn(DeskWords.OPEN, DeskWords.OPEN, "next") { picked += "open" }, BuddyOwn(DeskWords.HOME, "Send home", "home") { picked += "home" }, BuddyOwn(DeskWords.KEEP, "Off the desk", "away") { picked += "keep" })
    private fun glass(wide: Int, tall: Int, scale: Double, left: Int = 0, top: Int = 0) = Glass.of("one", Rectangle(left, top, wide, tall), scale, corner = false)

    /** On every screen there may be, wherever it can stand on that. */
    private fun everywhere(look: (what: String, glass: Glass, ring: DeskRing) -> Unit) {
        val glasses = listOf(1.0, 1.25, 1.5, 2.0).flatMap { scale -> listOf(glass(1600, 900, scale), glass(800, 600, scale), glass(1280, 1024, scale, left = -1280), glass(2560, 1440, scale, left = 1600, top = -200)) }
        for (glass in glasses) for (part in listOf(0f, 0.02f, 0.1f, 0.5f, 0.9f, 1f)) for (down in listOf(97f, 150f, 230f, 400f, glass.box.bottom - glass.box.top - 48, glass.box.bottom - glass.box.top)) {
            val at = BuddySpot(glass.box.left + (glass.box.right - glass.box.left) * part, glass.box.top + down)
            look("at $at of ${glass.box}, ${glass.scale}", glass, DeskRing(glass, at, rows.size))
        }
    }
    private fun BubbleBox.over(other: BubbleBox, by: Int) = left + by < other.right && other.left + by < right && top + by < other.bottom && other.top + by < bottom

    @Test
    fun `all of them are on the screen, round it, and over nothing of it or of each other`() = everywhere { what, glass, ring ->
        assertEquals(rows.size, ring.places.size)
        assertTrue(ring.box.x >= glass.box.left && ring.box.y >= glass.box.top && ring.box.x + ring.box.width <= glass.box.right && ring.box.y + ring.box.height <= glass.box.bottom, "$what: ${ring.box}")
        for ((n, it) in ring.places.withIndex()) {
            assertTrue(it.left >= 0 && it.top >= 0 && it.right <= ring.wide && it.bottom <= ring.tall, "$what: $it in ${ring.wide} x ${ring.tall}")
            assertFalse(it.over(ring.body, by = (6 * ring.scale).toInt()), "$what: $it over the buddy at ${ring.body}")
            for (k in 0 until n) assertFalse(it.over(ring.places[k], by = 1), "$what: $it over ${ring.places[k]}")
            assertTrue(hypot((it.x - ring.body.x).toFloat(), ((it.top + it.bottom - ring.body.top - ring.body.bottom) / 2).toFloat()) < 260 * ring.scale, "$what: $it is far from ${ring.body}")
        }
    }

    @Test
    fun `where they need a ground all of them and the buddy are on that, and else a press beside them is no press on them`() = everywhere { what, _, ring ->
        val (ground, alone) = ring.shape(ground = true) to ring.shape(ground = false)
        fun inUnits(it: BubbleBox, by: Float = 0f) = Rectangle2D.Float(it.left / ring.scale + by, it.top / ring.scale + by, it.wide / ring.scale - 2 * by, it.tall / ring.scale - 2 * by)
        assertTrue(ground.bounds2D.let { it.width <= ring.box.width + 0.5 && it.height <= ring.box.height + 0.5 })
        for (it in ring.places) {
            val ball = inUnits(it).let { all -> Rectangle2D.Float(all.x + all.width / 2 - 30, all.y, 60f, 60f) }
            // The ball itself, and not the corners of the square round it.
            for ((x, y) in listOf(0.5 to 0.02, 0.02 to 0.5, 0.98 to 0.5, 0.15 to 0.15, 0.85 to 0.15)) ball.let { b -> (b.x + b.width * x to b.y + b.height * y).let { (x, y) -> assertTrue(ground.contains(x, y) && alone.contains(x, y), "$what: $x, $y of $it") } }
            val name = inUnits(it).let { all -> Rectangle2D.Float(all.x + 1, all.y + 61, all.width - 2, all.height - 62) }
            assertTrue(ground.contains(name) && alone.contains(name), "$what: the name in $it")
        }
        // As much of it as is on this screen.
        assertTrue(ground.contains(inUnits(ring.body.copy(left = maxOf(ring.body.left, 0), right = minOf(ring.body.right, ring.wide)), by = 2f)), "$what: the buddy")
        // It hears a press itself, and so does whatever is between them.
        assertFalse(alone.contains(ring.body.x / ring.scale.toDouble(), (ring.body.bottom - 20 * ring.scale) / ring.scale.toDouble()), what)
        assertFalse(alone.contains(ground.bounds2D.width - 1, ground.bounds2D.height - 1), what)
    }

    /** The time in the picture. All that goes on in it goes on in this thread, as this moves on, and nothing by the clock on the wall. */
    private var time = TestCoroutineScheduler()

    /** Draws them so many milliseconds after they have come. False: that is as they were. */
    private fun DeskBubbles.drawsAt(ms: Long): Boolean { time.advanceTimeBy(ms - time.currentTime); time.runCurrent(); return draws(ms * 1_000_000) }

    private fun drawn(ground: Boolean, still: Boolean = true, scale: Double = 1.0, look: (DeskBubbles, DeskRing) -> Unit) {
        val ring = DeskRing(glass(1600, 900, scale), BuddySpot(700f, 860f), rows.size)
        time = TestCoroutineScheduler()
        val bubbles = DeskBubbles(rows, ring, MutableStateFlow(null), still, ground, StandardTestDispatcher(time)) { it() }
        try { bubbles.draws(0, first = true); look(bubbles, ring) } finally { bubbles.close() }
    }
    private fun DeskBubbles.alpha(x: Int, y: Int) = picture.getRGB(x, y) ushr 24

    @Test
    fun `where a window can be seen through there is nothing between them, and else the ground is whole`() {
        drawn(ground = false) { bubbles, ring ->
            assertEquals(0, bubbles.alpha(2, 2))
            assertEquals(0, bubbles.alpha(ring.body.x, ring.body.top + 30))
            for (it in ring.places) assertTrue(bubbles.alpha(it.x, it.top + 30) > 0 && (it.left until it.right).any { x -> bubbles.alpha(x, it.top + 68) == 255 }, "$it and its name")
        }
        drawn(ground = true) { bubbles, ring ->
            for (y in 0 until ring.tall step 7) for (x in 0 until ring.wide step 7) if (ring.shape(ground = true).contains(x.toDouble(), y.toDouble())) assertEquals(255, bubbles.alpha(x, y), "$x, $y")
        }
    }

    @Test
    fun `a press on one does what that says, once, and one beside them nothing`() {
        for (scale in listOf(1.0, 1.5)) drawn(ground = false, scale = scale) { bubbles, ring ->
            picked.clear()
            fun press(x: Int, y: Int) {
                bubbles.hand(PointerEventType.Move, x, y)
                bubbles.hand(PointerEventType.Press, x, y, pressed = true)
                bubbles.hand(PointerEventType.Release, x, y)
                time.runCurrent()
            }
            press(ring.body.x, ring.body.top + 20)
            press(1, 1)
            assertEquals(emptyList(), picked)
            for (it in ring.places) press(it.x, it.top + (30 * scale).toInt())
            assertEquals(setOf("open", "home", "keep"), picked.toSet())
            assertEquals(3, picked.size)
            for (it in ring.places) assertTrue(bubbles.at(it.x, it.top + 5))
            assertFalse(bubbles.at(ring.body.x, ring.body.top + 20))
        }
    }

    @Test
    fun `they float, and where nothing is to move they are drawn once`() {
        drawn(ground = false, still = true) { bubbles, _ ->
            // Until all of them is there.
            for (n in 1..60) bubbles.drawsAt(n * 16L)
            assertFalse((61..200).any { bubbles.drawsAt(it * 16L) })
        }
        drawn(ground = false, still = false) { bubbles, _ -> assertTrue((1..200).count { bubbles.drawsAt(it * 16L) } > 10) }
    }

    @Test
    fun `for whoever has the screen read out each of them is a button in its place, and the mouse finds none of those`() {
        for (scale in listOf(1.0, 1.5)) {
            picked.clear()
            val ring = DeskRing(glass(1600, 900, scale), BuddySpot(700f, 860f), rows.size)
            val pane = DeskPane(rows, ring, BufferedImage(ring.wide, ring.tall, BufferedImage.TYPE_INT_ARGB_PRE)) { it() }.apply { setBounds(0, 0, ring.box.width, ring.box.height) }
            val said = pane.accessibleContext
            assertEquals(DeskWords.BUBBLES to rows.size, said.accessibleName to said.accessibleChildrenCount)
            val all = (0 until rows.size).map { said.getAccessibleChild(it).accessibleContext }
            assertEquals(rows.map { it.words }, all.map { it.accessibleName })
            for ((it, at) in all.zip(ring.places)) {
                assertEquals(AccessibleRole.PUSH_BUTTON, it.accessibleRole)
                assertTrue(it.accessibleStateSet.run { contains(AccessibleState.ENABLED) && contains(AccessibleState.VISIBLE) }, "${it.accessibleName}: ${it.accessibleStateSet}")
                val (x, y) = (at.x / scale).toInt() to ((at.top + at.bottom) / 2 / scale).toInt()
                assertTrue(it.accessibleComponent.bounds.contains(x, y), "$scale: ${it.accessibleComponent.bounds} and $at")
                val below = SwingUtilities.getDeepestComponentAt(pane, x, y)
                assertEquals(0, below.mouseListeners.size + below.mouseMotionListeners.size)
                assertEquals(1, it.accessibleAction.accessibleActionCount)
                assertTrue(it.accessibleAction.doAccessibleAction(0))
            }
            SwingUtilities.invokeAndWait { }
            assertEquals(listOf("open", "home", "keep"), picked)
        }
    }

    @Test
    fun `there is room for the name of each, and whoever has them read out hears all of it`() = runComposeUiTest {
        val ring = DeskRing(glass(1600, 900, 1.0), BuddySpot(700f, 860f), rows.size)
        setContent { HuginnTheme(darkTheme = true) { Box(Modifier.size(ring.wide.dp, ring.tall.dp)) { BubblesAlone(rows.mapIndexed { n, it -> Bubble("desk.$n", it.name, it.picture, it.words) { it.press() } }, ring.places, null, still = true, dark = false) } } }
        for (row in rows) {
            val laid = mutableListOf<TextLayoutResult>()
            onNodeWithText(row.name, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(laid)
            assertEquals(row.name.length to 1, laid.single().run { getLineEnd(lineCount - 1) to lineCount }, row.name)
            onNodeWithContentDescription(row.words, useUnmergedTree = true).performClick()
        }
        assertEquals(listOf("open", "home", "keep"), picked)
    }
}
