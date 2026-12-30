package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.desktop.PaneLeaseHolder
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.SessionController
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.desktop.ui.common.sessionMenu
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.theme.HuginnTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** The verbs of a session where one looks for them: over the open conversation, and in Ctrl+K as it stands in the window. */
@OptIn(ExperimentalTestApi::class)
class HeaderMenuTest {
    private val did = mutableListOf<String>()
    private val verbs = SessionVerbs({}, { did += "rename ${it.name}" }, {}, {}, {}, {}, { did += "archive $it" }, { did += "kill $it" })

    @Test
    fun `the open session's header has its row's menu, in a narrow window and in large text too`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            for ((wide, text) in listOf(1280 to 1f, 420 to 1f, 420 to 1.5f)) {
                did.clear()
                val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport {
                    respond("""{"error":"nope"}""", HttpStatusCode.NotFound, headersOf("Content-Type", listOf("application/json")))
                })
                var made: SessionController? = null
                val row = Session(name = "s1", title = "Fixing the parser", state = "running")
                inWindow(Size(wide.toFloat(), 700f), content = { app ->
                    CompositionLocalProvider(LocalDensity provides Density(1f, text)) {
                        Box(Modifier.width(wide.dp)) {
                            SessionView(app, "s1", menu = { sessionMenu(row, emptySet(), verbs) }, newController = {
                                made ?: SessionController(client, "s1", Presence().apply { setVisible(true) }, PaneLeaseHolder(client, scope), SessionMetaSaver(scope, { _, _, _ -> SessionMeta() }), scope, sessions = app.sessions).also { made = it }
                            })
                        }
                    }
                }) {
                    frames(8)
                    test.onNodeWithContentDescription("More for this session").performMouseInput { click() }; frames(8)
                    val rows = test.onAllNodes(hasAnyAncestor(isPopup()) and hasClickAction()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }
                    assertEquals(sessionMenu(row, emptySet(), verbs).map { it.label } - "Open", rows.takeLast(7), "$wide at $text")
                    test.onNodeWithText("Archive…").performMouseInput { click() }; frames(4)
                    assertEquals(listOf("archive [s1]"), did, "$wide at $text")
                }
            }
        } finally { scope.cancel() }
    }

    private fun palette(sessions: List<Session>) = paletteActs(sessions, emptyList(), emptyList(), emptyMap(), emptyList(), RowVerbs(com.silencelen.huginn.desktop.ui.common.ChatVerbs({}, {}, {}, {}, {}), verbs), null, null)

    @Test
    fun `what the lines say stands in one column, with a key beside it and without, and in large text`() = runComposeUiTest {
        val text = mutableStateOf(1f)
        setContent { HuginnTheme(darkTheme = true) { CompositionLocalProvider(LocalDensity provides Density(1f, text.value)) { CommandPalette(emptyList(), emptyList(), acts = emptyList(), onPick = {}, onDismiss = {}) } } }
        for (large in listOf(1f, 1.5f)) {
            text.value = large; waitForIdle()
            val left = paletteItems(emptyList(), emptyList()).filterIsInstance<PaletteItem.Verb>().take(8)
                .associate { it.label to onNodeWithText(it.detail, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left }
            assertTrue(left.size > 4 && left.values.toSet().size == 1, "at $large: $left")
        }
    }

    @Test
    fun `in the window Enter takes the line that was seen, once, with news all the time`() = runComposeUiTest {
        fun s(n: String) = Session(name = n, state = "running")
        var now by mutableStateOf(listOf("orchard", "orchid", "meadow").map(::s))
        val picked = mutableListOf<PaletteItem>()
        setContent { HuginnTheme(darkTheme = true) { CommandPalette(emptyList(), now, acts = palette(now), open = "session:meadow", onPick = { picked += it }, onDismiss = {}) } }
        val field = onNode(hasSetTextAction())
        for (letter in "orch") { field.performTextInput("$letter"); now = listOf(s("orch-$letter")) + now.shuffled(); waitForIdle() }
        onNodeWithText("orchard").assertExists()
        fun marked() = onAllNodes(hasClickAction()).fetchSemanticsNodes().first { it.config.getOrNull(SemanticsProperties.Selected) == true }.config[SemanticsProperties.Text].first().text
        val seen = marked()
        // Pressed, news, and held: the line is still the one that was seen, and it is taken once.
        field.performKeyInput { keyDown(Key.Enter) }; now = listOf(s("orc"), s("orch")) + now.reversed(); waitForIdle()
        field.performKeyInput { advanceEventTime(900) }; assertEquals(emptyList(), picked)
        assertEquals(seen, marked())
        field.performKeyInput { keyUp(Key.Enter) }; waitForIdle()
        assertEquals(listOf(seen), picked.map { it.label })
        // The one that was seen ends before Enter: nothing slides under it, and nothing is done.
        now = now.filter { it.name != seen }; waitForIdle()
        // Itself, and what could be done with it.
        val gone = onAllNodes(hasText("not there any more")).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].first().text }
        assertTrue(gone.isNotEmpty() && gone.all { seen in it }, "$gone")
        field.performKeyInput { pressKey(Key.Enter) }; waitForIdle()
        assertEquals(1, picked.size)
        // What is asked for by a verb is about what is open.
        field.performTextInput("zzzzqq"); waitForIdle()
        assertTrue(onAllNodes(hasText("Nothing is called", substring = true)).fetchSemanticsNodes().isNotEmpty())
        field.performKeyInput { pressKey(Key.Enter) }; waitForIdle()
        assertEquals(1, picked.size, "of what comes closest none is taken unasked")
        assertEquals(emptyList(), did)
    }
}
