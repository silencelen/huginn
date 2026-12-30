package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.ui.common.ChatVerbs
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.desktop.ui.common.WithHuginnMenus
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The three dots on a row: when they are to be seen, that they move nothing, and that they open the menu a right-click opens. */
@OptIn(ExperimentalTestApi::class)
class RowMenuButtonTest {
    private val did = mutableListOf<String>()
    private val verbs = SessionVerbs({ did += "open $it" }, { did += "rename ${it.name}" }, {}, {}, {}, { did += "wrap up $it" }, { did += "archive $it" }, { did += "kill $it" })
    private val chatVerbs = ChatVerbs({ did += "open $it" }, {}, {}, {}, {})
    private fun session(name: String) = Session(name = name, state = "running", title = "Seeds for the spring", activityAt = System.currentTimeMillis() / 1000 - 720)

    private fun ComposeUiTest.pane(width: Int = 260, height: Int = 600, content: @Composable () -> Unit) {
        // With the window's ground: without one each frame is drawn over the last, and what has gone is still in the picture.
        setContent { HuginnTheme(darkTheme = true) { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { WithHuginnMenus { Box(Modifier.width(width.dp).height(height.dp)) { content() } } } } }
        waitForIdle()
    }

    private fun ComposeUiTest.list(sessions: () -> List<Session>, active: () -> String? = { null }, width: Int = 260, height: Int = 600) =
        pane(width, height) { SessionsList(sessions(), true, active(), Selection(), {}, { did += "open $it" }, {}, verbs) }

    /** Whether something is drawn in the button's place, between the row's words, which it reaches a little over, and the scrollbar. */
    private fun ComposeUiTest.dots(of: String): Boolean {
        val p = onNodeWithContentDescription("Actions for $of").captureToImage().toPixelMap()
        return (4 until p.width - 8).flatMap { x -> (0 until p.height).map { y -> p[x, y] } }.toSet().size > 3
    }

    private fun ComposeUiTest.menu(): List<String> = onAllNodes(hasAnyAncestor(isPopup()) and hasClickAction()).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }

    private fun ComposeUiTest.places() = onAllNodes(hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        .map { (it.config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: "") to Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    @Test
    fun `it comes with the pointer, moves nothing, and opens what a right-click opens`() = runComposeUiTest {
        list({ listOf("orchard", "meadow", "n".repeat(60)).map(::session) })
        assertTrue(!dots("orchard") && !dots("meadow"), "without a pointer no row has it")
        val before = places()
        onNodeWithText("orchard").performMouseInput { moveTo(center) }; waitForIdle()
        assertTrue(dots("orchard") && !dots("meadow"))
        assertEquals(before, places(), "nothing has moved, and nothing is cut")
        onNodeWithContentDescription("Actions for orchard").performMouseInput { click() }; waitForIdle()
        val byButton = menu()
        assertEquals(emptyList(), did, "the press was the button's, and not the row's")
        onNodeWithText("Rename…").performMouseInput { click() }; waitForIdle()
        assertEquals(listOf("rename orchard"), did)
        onNodeWithText("orchard").performMouseInput { rightClick() }; waitForIdle()
        assertEquals(menu(), byButton)
        assertTrue("Archive…" in byButton && byButton.last() == "Kill session", "$byButton")
    }

    @Test
    fun `with the keyboard it is right of its row, and the arrows go on from it`() = runComposeUiTest {
        list({ listOf("orchard", "meadow").map(::session) })
        onNodeWithText("orchard").performMouseInput { click() }; waitForIdle(); did.clear()
        onNodeWithText("orchard").performMouseInput { moveTo(Offset(20f, 400f)) }; waitForIdle()
        fun key(k: Key) { onAllNodes(isRoot())[0].performKeyInput { pressKey(k) }; waitForIdle() }
        assertTrue(dots("orchard"), "the row has the keyboard")
        key(Key.DirectionRight)
        // The keyboard's line goes round the dots and not over the end of the row's words, which the button reaches a little over.
        onNodeWithContentDescription("Actions for orchard").captureToImage().toPixelMap().let { p ->
            val line = p[p.width / 2, 1]
            assertTrue((0..2).none { x -> (0 until p.height).any { y -> p[x, y] == line } }, "over the row's words")
        }
        key(Key.Enter)
        assertTrue("Rename…" in menu(), "right, Enter: ${menu()}")
        onAllNodes(isRoot())[1].performKeyInput { pressKey(Key.Escape) }; waitForIdle()
        assertEquals(emptyList(), menu())
        key(Key.DirectionDown)
        assertTrue(dots("meadow") && !dots("orchard"), "the arrows go on from the button")
        key(Key.DirectionRight); key(Key.DirectionLeft); key(Key.Enter)
        assertEquals(listOf("open meadow"), did, "and back to its row"); did.clear()
        onAllNodes(isRoot())[0].performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F10) } }; waitForIdle()
        assertTrue("Rename…" in menu())
    }

    @Test
    fun `the open row has it for a finger, and where it is not to be seen a tap is the row's`() = runComposeUiTest {
        list({ listOf("orchard", "meadow").map(::session) }, active = { "orchard" })
        assertTrue(dots("orchard") && !dots("meadow"))
        onNodeWithContentDescription("Actions for meadow").performTouchInput { click() }; waitForIdle()
        assertEquals(listOf("open meadow"), did)
        onNodeWithContentDescription("Actions for orchard").performTouchInput { click() }; waitForIdle()
        assertTrue("Rename…" in menu())
    }

    @Test
    fun `the last row's menu is within the window, and one whose session ends goes`() = runComposeUiTest {
        var there by mutableStateOf((1..11).map { session("s$it") })
        list({ there }, height = 640)
        onNodeWithText("s11").performMouseInput { moveTo(center) }; waitForIdle()
        onNodeWithContentDescription("Actions for s11").performMouseInput { click() }; waitForIdle()
        val at = onNodeWithText("Kill session").fetchSemanticsNode().let { it.positionOnScreen.y + it.size.height }
        assertTrue(menu().size > 5)
        assertTrue(at <= 768f, "it ends at $at")
        there = there.dropLast(1); waitForIdle()
        assertEquals(emptyList(), menu(), "a menu without its row")
        assertEquals(emptyList(), did)
    }

    @Test
    fun `it can be pressed over its whole width, up to the scrollbar where there is one`() = runComposeUiTest {
        var many by mutableStateOf(3)
        list({ (1..many).map { session("s$it") } })
        for ((n, until) in listOf(3 to 21f, 60 to 13f)) {
            many = n; waitForIdle()
            for (x in listOf(1f, 7f, until)) {
                onNodeWithText("s2").performMouseInput { moveTo(center) }; waitForIdle()
                onNodeWithContentDescription("Actions for s2").performMouseInput { click(Offset(x, 12f)) }; waitForIdle()
                assertTrue("Rename…" in menu() && did.isEmpty(), "of $n, at $x: ${menu()} $did")
                onAllNodes(isRoot())[1].performKeyInput { pressKey(Key.Escape) }; waitForIdle()
            }
        }
    }

    @Test
    fun `under a wheel the dots go to the row that comes under the pointer`() = runComposeUiTest {
        list({ (1..300).map { session("s$it") } })
        val pane = onNode(hasScrollToIndexAction())
        pane.performMouseInput { moveTo(Offset(60f, 80f)) }; waitForIdle()
        fun shown() = (1..300).filter { n -> onAllNodesWithContentDescription("Actions for s$n").fetchSemanticsNodes().isNotEmpty() && runCatching { dots("s$n") }.getOrDefault(false) }
        val first = shown()
        pane.performMouseInput { scroll(9f); moveBy(Offset(0f, 1f)) }; waitForIdle()
        val then = shown()
        assertTrue(first.size == 1 && then.size == 1 && first != then, "$first, then $then")
    }

    @Test
    fun `chats have it, too, and names of every kind`() {
        for (name in listOf("end", "שיחה על החממה ועל הצמחים", "n".repeat(200), "50% (new) ·")) runComposeUiTest {
            pane { ChatsList(listOf(Chat(id = "c1", title = name)), true, null, Selection(), {}, {}, {}, verbs = chatVerbs) }
            onNodeWithText(name).performMouseInput { moveTo(center) }; waitForIdle()
            assertTrue(dots(name), name.take(12))
            onNodeWithContentDescription("Actions for $name").performMouseInput { click() }; waitForIdle()
            assertEquals(listOf("Open", "Rename…", "Copy chat id", "Delete"), menu())
        }
    }

    @Test
    fun `what cannot be done now stands there with the reason and takes no press`() = runComposeUiTest {
        list({ listOf(session("orchard").copy(state = "attention")) })
        onNodeWithText("orchard").performMouseInput { rightClick() }; waitForIdle()
        onNodeWithText("Archive…").performMouseInput { click() }; waitForIdle()
        assertEquals(emptyList(), did)
        assertTrue(onAllNodes(hasText("Answer it first", substring = true)).fetchSemanticsNodes().isNotEmpty())
        onNodeWithText("Rename…").performMouseInput { click() }; waitForIdle()
        assertEquals(listOf("rename orchard"), did)
    }
}
