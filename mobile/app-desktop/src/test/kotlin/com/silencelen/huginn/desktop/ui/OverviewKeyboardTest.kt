package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.ui.OverviewDensity
import com.silencelen.huginn.ui.SessionOverviewView
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A phone's keyboard makes the page's room smaller, step by step. Turned there are 49 dp left, less than a field is tall. */
@OptIn(ExperimentalTestApi::class, ExperimentalFoundationApi::class)
class OverviewKeyboardTest {
    private var tall by mutableStateOf(900)
    private var goals by mutableStateOf("")
    private var notes by mutableStateOf("")
    private val list = LazyListState()

    /** The phone's own rule: 56 under the field where there is room for it, and by the nearer edge where the field is too tall. */
    private val phone = object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
            val end = offset + size
            if (size > containerSize) return when {
                offset < 0f && end > containerSize || offset >= 0f && end <= containerSize -> 0f
                abs(offset) < abs(end - containerSize) -> offset
                else -> end - containerSize
            }
            val with = minOf(end + 56f, offset + containerSize)
            return if (offset < 0f) offset else maxOf(0f, with - containerSize)
        }
    }

    private fun drawn(rule: BringIntoViewSpec? = phone, look: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalBringIntoViewSpec provides (rule ?: LocalBringIntoViewSpec.current)) {
                HuginnTheme {
                    Box(Modifier.size(430.dp, tall.dp)) {
                        SessionOverviewView(null, null, null, 1_798_502_400_000L, goals, notes, SessionMetaSaver.State.IDLE, OverviewDensity.COMPACT, { goals = it }, { notes = it }, {}, listState = list)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(500)
        look()
    }

    private fun ComposeUiTest.field(which: Int) = onAllNodes(hasSetTextAction())[which]

    /** The field is seen, and a finger goes into it. */
    private fun ComposeUiTest.write(which: Int, cursor: Int? = null) {
        tall = 240
        mainClock.advanceTimeBy(100)
        // Down to the field: a page this low has not even made it before.
        for (i in 0 until 100) {
            val at = onAllNodes(hasSetTextAction()).fetchSemanticsNodes().getOrNull(which)?.positionInRoot?.y ?: Float.MAX_VALUE
            if (at <= 100f || runOnUiThread { list.dispatchRawDelta(minOf(40f, at - 100f)) } == 0f) break
            mainClock.advanceTimeBy(32)
        }
        mainClock.advanceTimeBy(100)
        field(which).performTouchInput { click(Offset(40f, 30f)) }
        mainClock.advanceTimeBy(500)
        field(which).assertIsFocused()
        cursor?.let { field(which).performTextInputSelection(TextRange(it)) }
        mainClock.advanceTimeBy(500)
    }

    private fun ComposeUiTest.keyboard(from: Int = 240, to: Int = 49, step: Int = 12, rest: Boolean = true) {
        var now = from
        while (now != to) {
            now = if (to < now) maxOf(to, now - step) else minOf(to, now + step)
            tall = now
            mainClock.advanceTimeBy(16)
        }
        if (!rest) return
        // In steps: in one leap of the clock nobody hears that the page has come to rest.
        repeat(24) { mainClock.advanceTimeBy(64) }
    }

    /** Where the line with the cursor is on the page: its top and its end. */
    private fun ComposeUiTest.line(which: Int): Pair<Float, Float> {
        val node = field(which).fetchSemanticsNode()
        val said = mutableListOf<TextLayoutResult>().also { node.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.first()
        val at = said.getCursorRect(node.config[SemanticsProperties.TextSelectionRange].end)
        val top = node.positionInRoot.y + 16f + at.top
        return top to top + at.height
    }

    private fun ComposeUiTest.seen(which: Int, what: String) {
        val (top, end) = line(which)
        assertTrue(top >= -0.5f && end <= tall + 0.5f, "$what: the line one writes on is at $top to $end of $tall")
    }

    @Test
    fun `a note one begins stays in sight when the keyboard comes, turned too`() = drawn {
        write(1)
        keyboard()
        seen(1, "an empty note")
        field(1).performTextInput("sort")
        mainClock.advanceTimeBy(500)
        seen(1, "after the first word")
        keyboard(49, 240)
        seen(1, "with the keyboard gone")
        assertEquals("sort", notes)
    }

    @Test
    fun `and a goal does`() = drawn {
        write(0)
        keyboard()
        seen(0, "a goal")
    }

    @Test
    fun `and a goal does after a note, and stays there`() = drawn {
        write(1)
        keyboard()
        keyboard(49, 240)
        field(0).performTouchInput { click(Offset(40f, 30f)) }
        mainClock.advanceTimeBy(500)
        field(0).assertIsFocused()
        for (step in listOf(12, 400)) {
            keyboard(step = step)
            seen(0, "a goal after a note, by $step")
            repeat(40) { mainClock.advanceTimeBy(64) }
            seen(0, "and a while later, by $step")
            keyboard(49, 240)
        }
    }

    @Test
    fun `in a long note it is the line with the cursor, at its start, in its middle and at its end`() {
        val long = (1..20).joinToString("\n") { "line $it" }
        for (rule in listOf(phone, null)) for (at in listOf(0, long.indexOf("line 4\n"), long.indexOf("line 11"), long.length)) for (step in listOf(12, 400)) {
            notes = long
            tall = 900
            drawn(rule) {
                write(1, at)
                assertEquals(at, field(1).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange].end)
                keyboard(step = step)
                seen(1, "at $at of ${long.length}, ${if (rule == null) "the platform's" else "the phone's"} rule, by $step")
            }
        }
    }

    @Test
    fun `a finger that takes the page away while the keyboard comes has its way, and the next keyboard finds the line again`() = drawn {
        write(1)
        keyboard(to = 120, rest = false)
        onRoot().performTouchInput { down(Offset(200f, 60f)) }
        for (i in 1..6) { onRoot().performTouchInput { moveBy(Offset(0f, 15f)) }; mainClock.advanceTimeBy(16) }
        onRoot().performTouchInput { up() }
        keyboard(120, 240)
        keyboard()
        seen(1, "with the second keyboard")
    }

    @Test
    fun `what comes from another device is shown, and the cursor stays in the text`() = drawn {
        notes = "a longer note than the next one"
        write(1, notes.length)
        notes = "short"
        mainClock.advanceTimeBy(300)
        keyboard()
        seen(1, "a note that was changed elsewhere")
        field(1).performTextInput("er")
        mainClock.advanceTimeBy(300)
        assertEquals("shorter", notes)
    }

    @Test
    fun `nobody is moved while nothing is written`() = drawn {
        tall = 240
        mainClock.advanceTimeBy(100)
        val was = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        keyboard()
        assertEquals(was, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
    }
}
