package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionRuntime
import com.silencelen.huginn.desktop.ui.common.ChatVerbs
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.desktop.ui.common.WithHuginnMenus
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A menu or Ctrl+K that stands open while the list behind it goes on, and what can be told apart in them. */
@OptIn(ExperimentalTestApi::class)
class MenuWhileOpenReviewTest {
    private val did = mutableListOf<String>()
    private val verbs = SessionVerbs(
        { did += "open $it" }, { did += "rename ${it.name}" }, { did += "interrupt $it" }, { did += "copy $it" }, { did += "compact $it" }, { did += "wrap up $it" }, { did += "archive $it" }, { did += "kill $it" },
        restart = { did += "restart ${it.name}" },
    )
    private val chatVerbs = ChatVerbs({ did += "open $it" }, { did += "rename ${it.id}" }, { did += "stop $it" }, { did += "copy $it" }, { did += "delete $it" })

    private fun ComposeUiTest.pane(text: Float = 1f, height: Int = 600, content: @Composable () -> Unit) {
        setContent { HuginnTheme(darkTheme = true) { CompositionLocalProvider(LocalDensity provides Density(1f, text)) { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { WithHuginnMenus { Box(Modifier.width(300.dp).height(height.dp)) { content() } } } } } }
        waitForIdle()
    }
    private fun word(n: SemanticsNode?) = n?.config?.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
    private fun ComposeUiTest.focused() = word(onAllNodes(isFocused() and hasAnyAncestor(isPopup())).fetchSemanticsNodes().lastOrNull())
    private fun ComposeUiTest.inMenu(k: Key) { onAllNodes(isRoot())[1].performKeyInput { pressKey(k) }; waitForIdle() }

    @Test
    fun `the verb under the keyboard is still that verb when the chat begins to run`() = runComposeUiTest {
        var chat by mutableStateOf(Chat(id = "c1", title = "Seeds", running = false))
        pane { ChatsList(listOf(chat), true, null, Selection(), {}, {}, {}, verbs = chatVerbs) }
        onNodeWithText("Seeds").performMouseInput { moveTo(center) }; waitForIdle()
        onNodeWithContentDescription("Actions for Seeds").performMouseInput { click() }; waitForIdle()
        inMenu(Key.DirectionDown); inMenu(Key.DirectionDown)
        assertEquals("Copy chat id", focused())
        chat = chat.copy(running = true); waitForIdle()
        inMenu(Key.Enter)
        assertEquals(listOf("copy c1"), did, "the keyboard stood on Copy chat id")
    }

    @Test
    fun `the verb under the pointer is still that verb when the session has a verb less or more`() = runComposeUiTest {
        var session by mutableStateOf(Session(name = "orchard", state = "running", runtime = SessionRuntime()))
        pane { SessionsList(listOf(session), true, null, Selection(), {}, {}, {}, verbs) }
        onNodeWithText("orchard").performMouseInput { moveTo(center) }; waitForIdle()
        onNodeWithContentDescription("Actions for orchard").performMouseInput { click() }; waitForIdle()
        fun at(w: String) = onAllNodes(hasText(w) and hasClickAction() and hasAnyAncestor(isPopup())).fetchSemanticsNodes().single().positionInRoot
        val was = listOf("Wrap up", "Archive…", "Kill session").associateWith(::at)
        session = session.copy(runtime = SessionRuntime(restarting = true)); waitForIdle()
        assertEquals(was, was.mapValues { (w, _) -> at(w) }, "what is under the pointer is another verb now")
    }

    @Test
    fun `a second press on the button does nothing to the session, in a low window and in large text too`() {
        val at = mutableMapOf<String, List<String>>()
        for ((high, text) in listOf(700 to 1f, 460 to 1f, 500 to 1.5f, 600 to 2f, 700 to 2f)) for (row in 2..6) runDesktopComposeUiTest(900, high) {
            did.clear()
            pane(text, high) { SessionsList((1..9).map { Session(name = "s$it", state = "running", runtime = SessionRuntime()) }, true, null, Selection(), {}, { did += "row $it" }, {}, verbs) }
            val rows = onAllNodes(hasText("s$row")).fetchSemanticsNodes()
            if (rows.isEmpty() || rows.first().let { it.positionInRoot.y + it.size.height > high }) return@runDesktopComposeUiTest
            onNodeWithText("s$row").performMouseInput { moveTo(center) }; waitForIdle()
            val button = onNodeWithContentDescription("Actions for s$row").fetchSemanticsNode().let { it.positionInRoot + Offset(it.size.width / 2f, it.size.height / 2f) }
            onNodeWithContentDescription("Actions for s$row").performMouseInput { click() }; waitForIdle()
            val roots = onAllNodes(isRoot())
            if (roots.fetchSemanticsNodes().size > 1) roots[1].performMouseInput { click(button - roots.fetchSemanticsNodes()[1].positionOnScreen) }
            waitForIdle()
            if (did.isNotEmpty()) at["$high high, text $text, row $row"] = did.toList()
        }
        assertEquals(emptyMap(), at)
    }

    // ------------------------------------------------------------ Ctrl K

    private fun acts(of: List<Session>) = paletteActs(of, emptyList(), emptyList(), emptyMap(), emptyList(), RowVerbs(chatVerbs, verbs), null, null)
    private fun ComposeUiTest.palette(sessions: List<Session>, text: Float = 1f) = setContent {
        HuginnTheme(darkTheme = true) { CompositionLocalProvider(LocalDensity provides Density(1f, text)) { CommandPalette(emptyList(), sessions, acts = acts(sessions), onPick = { (it as? PaletteItem.Act)?.run?.invoke() }, onDismiss = {}) } }
    }

    @Test
    fun `whose verb it is can be read where names are long, also in large text and a window of 700`() {
        val alike = mutableListOf<String>()
        for (text in listOf(1f, 1.5f, 2f)) for (verb in listOf("interrupt", "restart", "compact", "kill")) runDesktopComposeUiTest(700, 700) {
            val names = listOf("orchard-watering-one", "orchard-watering-two")
            palette(names.map { Session(name = it, state = "running", runtime = SessionRuntime()) }, text)
            onNode(hasSetTextAction()).performTextInput("$verb orchard"); waitForIdle()
            for (n in names) {
                val row = onAllNodes(hasText("· \u2068$n\u2069", substring = true), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull() ?: continue
                val got = mutableListOf<TextLayoutResult>(); row.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(got)
                val r = got.first(); val said = r.layoutInput.text.text; val end = r.getLineEnd(0, visibleEnd = true)
                if (end < said.trimEnd('\u2069').length) alike += "$verb at $text: ${said.take(end)}…"
            }
        }
        assertEquals(emptyList(), alike)
    }

    @Test
    fun `one line of Ctrl K is lit, and it is the one that Enter takes`() = runComposeUiTest {
        palette(listOf("orchard", "orchid", "orca").map { Session(name = it, state = "running") })
        onNode(hasSetTextAction()).performTextInput("or"); waitForIdle()
        fun ground(w: String) = onAllNodes(hasText(w) and hasClickAction())[0].captureToImage().toPixelMap().let { it[it.width / 2 - 20, 1] }
        val plain = ground("orchid"); val names = listOf("orchard", "orchid", "orca")
        onAllNodes(hasText("orchid") and hasClickAction())[0].performMouseInput { moveTo(center) }; waitForIdle(); mainClock.advanceTimeBy(400); waitForIdle()
        val marked = word(onAllNodes(hasClickAction()).fetchSemanticsNodes().first { it.config.getOrNull(SemanticsProperties.Selected) == true })
        val lit = names.filter { ground(it) != (if (it == "orchid") plain else ground("orca").takeIf { _ -> marked != "orca" } ?: plain) }
        assertEquals(listOf(marked), lit)
    }
}
