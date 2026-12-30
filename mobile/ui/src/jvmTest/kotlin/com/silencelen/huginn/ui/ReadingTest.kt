package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The line somebody reads stays at the top, in an answer of code and of long paragraphs: with another width only the paragraphs get more lines. */
@OptIn(ExperimentalTestApi::class)
class ReadingTest {
    private var scale by mutableStateOf(1f)
    private var wide by mutableStateOf<Dp>(700.dp)
    private var tall by mutableStateOf<Dp>(500.dp)
    private var follow = Follow.State()
    private var tail by mutableStateOf("The end.")
    private var rows = 6
    private val list = LazyListState()
    private val reading = Reading(list)
    /** How much of the answer was above the list's edge, each time the list was drawn: as the list says, and where it really stood. */
    private val drawn = mutableListOf<Pair<Int, Int>>()
    private var stands: LayoutCoordinates? = null

    /** Words that are numbered through, so that each can be found again. */
    private fun words(from: Int, n: Int) = (from until from + n).joinToString(" ") { "word$it" }
    private val answer = buildString {
        append(words(0, 300)).append("\n\n```\n").append((0 until 60).joinToString("\n") { "code$it" }).append("\n```\n\n")
        for (p in 0 until 6) append(words(1000 * (p + 1), 250)).append("\n\n")
        append("```\n").append((100 until 160).joinToString("\n") { "code$it" }).append("\n```\n\n").append(words(9000, 200))
    }

    private var said = answer

    private fun ComposeUiTest.conversation() {
        setContent {
            HuginnTheme(darkTheme = true, textScale = scale) {
                Box(Modifier.size(wide, tall)) {
                    follow = FollowNewest(list, itemCount = rows, revision = tail, key = 0, reading = reading)
                    LazyColumn(
                        Modifier.fillMaxSize().testTag("list").keepsReading(reading).drawWithContent { drawContent(); drawn += list.firstVisibleItemScrollOffset to (12 * density - (stands?.positionInRoot()?.y ?: 0f)).roundToInt() },
                        list, contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) { items(rows, key = { it }) { i -> Box((if (i == 2) Modifier.onPlaced { stands = it } else Modifier).padding(vertical = 7.dp)) { MarkdownText(when (i) { 2 -> said; 5 -> tail; else -> "Hello, number $i." }) } } }
                }
            }
        }
        waitForIdle()
    }

    /** The word at the list's upper edge, or the line of code. */
    private fun ComposeUiTest.top(): String {
        fun all(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::all)
        val nodes = onAllNodes(hasText("word", substring = true) or hasText("code", substring = true), useUnmergedTree = true).fetchSemanticsNodes().filter { it.config.getOrNull(SemanticsProperties.Text) != null }
        val edge = onNodeWithTag("list").fetchSemanticsNode().positionInRoot.y + 12 * density.density
        for (n in nodes.sortedBy { it.layoutInfo.coordinates.positionInRoot().y }) {
            val y = edge - n.layoutInfo.coordinates.positionInRoot().y
            if (y > n.size.height) continue
            val text = n.config[SemanticsProperties.Text].first().text
            val laid = mutableListOf<TextLayoutResult>().also { n.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.first()
            val at = laid.getLineStart(laid.getLineForVerticalPosition(maxOf(0f, y)))
            return Regex("\\w+").find(text, at)!!.value
        }
        error("nothing at the edge")
    }

    private fun number(word: String) = word.filter { it.isDigit() }.toInt()

    /** The same line, or for a paragraph that has other lines now, one that is not further than two of them from it. */
    private fun near(was: String, now: String, what: String) {
        assertEquals(was.takeWhile { it.isLetter() }, now.takeWhile { it.isLetter() }, "$what: $was was at the top, now $now")
        val far = if (was.startsWith("code")) 1 else 24
        assertTrue(kotlin.math.abs(number(was) - number(now)) <= far, "$what: $was was at the top, now $now")
    }

    private fun ComposeUiTest.go(to: Double) {
        runOnIdle { runBlocking { list.scrollToItem(2, 0) } }
        waitForIdle()
        val high = list.layoutInfo.visibleItemsInfo.first { it.index == 2 }.size
        runOnIdle { runBlocking { list.scrollToItem(2, (high * to).toInt()) } }
        waitForIdle()
    }

    @Test
    fun `with another size of the text`() = runComposeUiTest {
        conversation()
        for (at in listOf(0.05, 0.2, 0.4, 0.6, 0.85)) {
            go(at)
            val was = top()
            for (to in listOf(1.5f, 1.1f, .85f, 1.25f)) { scale = to; waitForIdle(); near(was, top(), "$at at $to") }
            scale = 1f
            waitForIdle()
            assertEquals(was, top(), "$at, and back")
        }
    }

    @Test
    fun `with another width of the window`() = runComposeUiTest {
        conversation()
        for (at in listOf(0.05, 0.2, 0.4, 0.6, 0.85)) {
            go(at)
            val was = top()
            // As a window is dragged: a little at a time.
            for (to in (690 downTo 330 step 30) + (330..900 step 45)) { wide = to.dp; waitForIdle(); near(was, top(), "$at at $to") }
            wide = 700.dp
            waitForIdle()
            assertEquals(was, top(), "$at, and back")
        }
    }

    /** What is drawn is right at once: a window that is dragged would shake otherwise, by as much as all that is above has grown. */
    @Test
    fun `no picture in between is of another place`() = runComposeUiTest {
        conversation()
        go(0.6)
        wide = 500.dp; waitForIdle()
        val was = top()
        listOf({ wide = 420.dp }, { scale = 1.5f }, { scale = 1f }, { wide = 800.dp }).forEachIndexed { n, change ->
            drawn.clear()
            change()
            waitForIdle()
            assertEquals(1, drawn.flatMap { listOf(it.first, it.second) }.distinct().size, "change $n: $drawn")
            near(was, top(), "change $n: $drawn")
        }
    }

    @Test
    fun `whoever scrolls in between is asked anew`() = runComposeUiTest {
        conversation()
        go(0.5)
        scale = 1.5f; waitForIdle()
        onNodeWithTag("list").performTouchInput { swipe(Offset(200f, 60f), Offset(200f, 440f), 300) }
        waitForIdle()
        val was = top()
        scale = 1f; waitForIdle()
        near(was, top(), "after a scroll")
        // And at once: the wheel's last step and the key in one frame.
        runOnIdle { list.dispatchRawDelta(-900f) }
        val then = top()
        scale = 1.25f; waitForIdle()
        near(then, top(), "scrolled in the same moment")
    }

    /** All at once smaller and wider: more goes out at the top than the row is high, and the end comes into view. The way back ends where it began. */
    @Test
    fun `there and back over the end`() = runComposeUiTest {
        scale = 1.5f; wide = 330.dp; tall = 300.dp
        conversation()
        go(0.93)
        assertFalse(list.isAtTail())
        val was = top()
        scale = .85f; wide = 1000.dp; tall = 900.dp
        waitForIdle()
        assertTrue(list.isAtTail(), "there is no more than that")
        scale = 1.5f; wide = 330.dp; tall = 300.dp
        waitForIdle()
        near(was, top(), "back")
        // They are not at the newest any more, and a new line does not take them there.
        tail += " And one more."
        waitForIdle()
        near(was, top(), "with something new")
        assertTrue(follow.unseen || !follow.following)
    }

    /**
     * An answer that was scrolled away and back is the one it was, and its blocks are still known. And below it there are others, which longer
     * paragraphs push out: in that very layout they still say that they stand where they stood, which is inside the answer now. In code after long
     * paragraphs the same share of the answer is another line altogether.
     */
    @Test
    fun `an answer somebody came back to, with others below it`() = runComposeUiTest {
        rows = 40
        said = (1..6).joinToString("\n\n") { words(1000 * it, 250) } + "\n\n```\n" + (100 until 160).joinToString("\n") { "code$it" } + "\n```"
        conversation()
        runOnIdle { runBlocking { list.scrollToItem(3) } }
        waitForIdle()
        runOnIdle { list.dispatchRawDelta(-300f) }
        waitForIdle()
        val was = top()
        assertTrue(was.startsWith("code") && list.layoutInfo.visibleItemsInfo.size > 4, "the end of the answer and some more: $was")
        for (to in listOf(330, 700, 420, 900, 700)) { wide = to.dp; waitForIdle(); near(was, top(), "at $to wide") }
        for (to in listOf(1.5f, 1f, 1.25f, .85f, 1f)) { scale = to; waitForIdle(); near(was, top(), "at $to") }
        assertEquals(was, top(), "and back")
    }

    @Test
    fun `whoever has the newest keeps it through both`() = runComposeUiTest {
        conversation()
        for (change in listOf({ wide = 400.dp }, { scale = 1.5f }, { wide = 900.dp }, { scale = .85f }, { tall = 200.dp }, { wide = 330.dp; scale = 1.5f })) {
            change()
            waitForIdle()
            assertTrue(list.isAtTail() && follow.following)
        }
    }

    /** A phone that is unfolded, or whose letters become larger, ends this window and makes another from what it kept. */
    @Test
    fun `a window made anew is on the line of the one before`() = runComposeUiTest {
        var open by mutableStateOf(true)
        var before = false
        var kept: Map<String, List<Any?>>? = null
        lateinit var registry: SaveableStateRegistry
        lateinit var state: LazyListState
        setContent {
            // The same place in the code, or nothing that was kept is found again.
            if (open) {
                registry = remember { SaveableStateRegistry(kept) { it !is Reading } }
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    HuginnTheme(darkTheme = true, textScale = scale) {
                        Box(Modifier.size(wide, tall)) {
                            state = rememberLazyListState()
                            val here = rememberReading(state, "a")
                            FollowNewest(state, itemCount = 6, revision = 0, key = "a", reading = here, stays = before)
                            LazyColumn(Modifier.fillMaxSize().testTag("list").keepsReading(here), state, contentPadding = PaddingValues(vertical = 12.dp)) { items(6, key = { it }) { i -> MarkdownText(if (i == 2) answer else "Hello, number $i.") } }
                        }
                    }
                }
            }
        }
        waitForIdle()
        runOnIdle { runBlocking { state.scrollToItem(2, 0) } }
        waitForIdle()
        val high = state.layoutInfo.visibleItemsInfo.first { it.index == 2 }.size
        runOnIdle { runBlocking { state.scrollToItem(2, high * 2 / 3) } }
        waitForIdle()
        val was = top()
        for (change in listOf({ wide = 1000.dp }, { wide = 380.dp }, { scale = 1.5f }, { wide = 700.dp; scale = 1f })) {
            runOnIdle { kept = registry.performSave(); before = true; open = false }
            waitForIdle()
            change()
            open = true
            waitForIdle()
            near(was, top(), "the next window, $wide at $scale")
        }
        assertEquals(was, top(), "and as it was at the first")
    }

    /** A conversation without rows, one with a single one, and a list that is gone. */
    @Test
    fun `nothing to keep`() = runComposeUiTest {
        var shown by mutableStateOf(true)
        var n by mutableStateOf(0)
        setContent {
            HuginnTheme(darkTheme = true, textScale = scale) {
                Box(Modifier.size(wide, tall)) {
                    FollowNewest(list, itemCount = n, revision = 0, key = 0, reading = reading)
                    if (shown) LazyColumn(Modifier.fillMaxSize().keepsReading(reading), list) { items(n) { MarkdownText("Hello.") } }
                }
            }
        }
        for (step in listOf({ scale = 1.5f }, { wide = 300.dp }, { n = 1 }, { scale = 1f }, { shown = false }, { wide = 600.dp }, { scale = 1.2f }, { shown = true }, { n = 0; scale = .9f })) { step(); waitForIdle() }
    }
}
