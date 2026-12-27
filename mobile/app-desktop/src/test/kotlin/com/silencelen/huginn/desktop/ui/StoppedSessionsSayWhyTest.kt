package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.PaneLeaseHolder
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.SessionController
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.tray.TrayModel
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.desktop.ui.common.sessionStateTip
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.TranscriptMetrics
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Wherever the desktop puts a session's state into words, one that stopped over its account says that it did, and why. */
@OptIn(ExperimentalTestApi::class)
class StoppedSessionsSayWhyTest {
    private val why = "stopped: it could not go on with its sign-in"
    private val json = Json { ignoreUnknownKeys = true }

    private fun row(name: String, more: String = "", title: String? = "Fixing the parser"): Session =
        json.decodeFromString(Session.serializer(), """{"name":"$name","state":"attention","contextPercent":42${title?.let { ""","title":"$it"""" }.orEmpty()}$more}""")

    private fun ComposeUiTest.count(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().size
    /** The line itself: a row that can be clicked is one node with all of its lines, and answers for the first of them. */
    private fun ComposeUiTest.line(text: String) = onAllNodesWithText(text, useUnmergedTree = true)[0]
    private fun ComposeUiTest.drawn(text: String): TextLayoutResult = mutableListOf<TextLayoutResult>().also { found ->
        line(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(found) }
    }.single()

    /** What [text] is drawn in, off the pixel that differs most from what is behind it: a layout knows only the colour of the style. */
    private fun ComposeUiTest.ink(text: String): Color {
        val pixels = line(text).captureToImage().toPixelMap()
        val behind = pixels[0, 0]
        return (0 until pixels.width * pixels.height).map { pixels[it % pixels.width, it / pixels.width] }.maxBy { apart(it, behind) }
    }
    private fun apart(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)
    /** Without how bright it is: thin letters do not cover a pixel whole. */
    private fun hue(c: Color) = maxOf(c.red, c.green, c.blue, 0.01f).let { Color(c.red / it, c.green / it, c.blue / it) }

    // ------------------------------------------------------------- the list

    private fun list(width: Int, vararg rows: Session, look: ComposeUiTest.(needsYou: Color) -> Unit) = runSkikoComposeUiTest(Size(width.toFloat(), 700f), Density(1f)) {
        val verbs = SessionVerbs(open = {}, rename = {}, interrupt = {}, copyName = {}, compact = {}, softEnd = {}, archive = {}, kill = {})
        var needsYou = Color.Unspecified
        setContent {
            HuginnTheme(darkTheme = true, rowMetrics = DesktopRowMetrics, monoStyle = MonoStyleDesktop, rootSurface = true) {
                needsYou = LocalHuginnColors.current.stateAttention
                Column(Modifier.width(width.dp).height(680.dp)) { SessionsList(rows.toList(), true, null, Selection(), {}, {}, {}, verbs) }
            }
        }
        waitForIdle()
        look(needsYou)
    }

    @Test
    fun `its row says why, whole, at every width of the list`() {
        for (width in listOf(220, 260, 320, 560)) list(width, row("build", ""","needs":"account"""")) { needsYou ->
            assertEquals(1, count(why), "at $width")
            val text = drawn(why)
            assertTrue(apart(hue(ink(why)), hue(needsYou)) < 0.15f, "in ${ink(why)} and not in the colour of what needs you, $needsYou")
            assertTrue(apart(hue(ink("Fixing the parser")), hue(needsYou)) > 0.15f, "the row's other words have that colour as well")
            assertTrue(text.multiParagraph.width < width, "it is drawn in ${text.multiParagraph.width}, and the list has $width")
            // Skiko's isLineEllipsized answers false even for a cut line, and hasVisualOverflow true for a short one.
            assertFalse(text.multiParagraph.didExceedMaxLines, "cut off at $width")
            assertEquals(1 to 1, count("Fixing the parser") to count("ctx 42%"), "what else the row says stays")
        }
    }

    @Test
    fun `any other row is as it was`() = list(320, row("asks"), row("newer", ""","needs":"a newer word"""")) {
        assertEquals(0, count(why))
        assertEquals(2, count("Fixing the parser"))
    }

    // ------------------------------------------------------------- the tip and the tray

    @Test
    fun `the tip over its dot says it`() {
        assertEquals("Needs you · $why · for 5m", sessionStateTip("attention", 999_700, 1_000_000, "account"))
        assertEquals("Needs you · $why", sessionStateTip("attention", null, 1_000_000, "account"))
        assertEquals("Needs you · for 5m", sessionStateTip("attention", 999_700, 1_000_000, "a newer word"))
        assertEquals("Working · for 5m", sessionStateTip("running", 999_700, 1_000_000, "account"))
    }

    @Test
    fun `the tray's menu says it`() {
        fun summary(state: String, word: String) = TrayModel.summarize(
            json.decodeFromString(
                Watch.serializer(),
                """{"hash":"h","sessions":{"build":"$state","docs":"attention","web":"running"},"needs":{"build":"$word"}}""",
            ),
        )
        // The digest leaves it the word its hook said last; an earlier server said "attention" there as well.
        for (state in listOf("idle", "running", "attention")) {
            val stopped = summary(state, "account")
            assertEquals(setOf("build $why", "docs needs you"), stopped.attention.map { TrayModel.attentionLabel(stopped, it) }.toSet(), state)
            assertEquals("Huginn — 2 need you · 1 working", stopped.tooltip, state)
            val newer = summary(state, "a newer word")
            assertEquals(listOf("build needs you", "docs needs you"), newer.attention.map { TrayModel.attentionLabel(newer, it) }, state)
        }
    }

    /** The menu has room for six. */
    @Test
    fun `the tray's menu has a question before those that stopped`() {
        val names = (1..9).map { "s$it" }
        fun all(word: String) = names.joinToString(",") { """"$it":"$word"""" }
        val summary = TrayModel.summarize(
            json.decodeFromString(Watch.serializer(), """{"hash":"h","sessions":{${all("idle")},"docs":"attention"},"needs":{${all("account")}}}"""),
        )
        assertEquals("docs needs you", TrayModel.attentionLabel(summary, summary.attention.first()))
        assertEquals(TrayModel.MENU_ATTENTION_CAP, summary.attention.size)
        assertEquals("Huginn — 10 need you", summary.tooltip)
    }

    // ------------------------------------------------------------- the foot of the window

    private fun foot(width: Int, vararg rows: Session, open: (String) -> Unit = {}, look: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(Size(width.toFloat(), 60f), Density(1f)) {
        setContent {
            HuginnTheme(darkTheme = true, rowMetrics = DesktopRowMetrics, monoStyle = MonoStyleDesktop, rootSurface = true) {
                Column(Modifier.width(width.dp)) {
                    StatusLine(
                        view = View.SESSIONS, route = "https://appd.test", routeName = "Home", watchConnected = true, notifyEnabled = true,
                        chats = emptyList(), sessions = rows.toList(),
                        rounds = emptyList(), devices = emptyList(), pads = emptyList(), projects = emptyList(), apps = emptyList(),
                        selected = 0, error = null, onDismissError = {}, onOpenSession = open, onClearSelection = {},
                    )
                }
            }
        }
        waitForIdle()
        look()
    }

    /** It is one line high: what wraps there is cut through, and what takes all of it pushes the connection out. */
    @Test
    fun `the foot of the window says it in one line, and leaves the rest of that line its room`() {
        for (width in listOf(420, 760, 1280)) foot(width, row("build", ""","needs":"account""""), row("web").copy(state = "running")) {
            assertEquals(1, count("build $why"), "at $width")
            val said = drawn("build $why")
            assertEquals(1, said.lineCount, "it wraps at $width")
            assertFalse(width > 420 && said.multiParagraph.didExceedMaxLines, "cut off at $width")
            for (beside in listOf("1 working", "2 sessions", "Home")) drawn(beside).let {
                assertTrue(it.lineCount == 1 && !it.multiParagraph.didExceedMaxLines && it.size.width > 0, "no room for '$beside' at $width")
            }
            val end = onAllNodesWithText("Home")[0].fetchSemanticsNode().boundsInRoot.right
            assertTrue(end > width - 30, "the connection is not at the end of the line but at $end of $width")
        }
    }

    /** A click there opens one of them: the one that can be answered now. */
    @Test
    fun `the foot of the window leads to a question before those that stopped`() {
        val opened = mutableListOf<String>()
        foot(900, row("build", ""","needs":"account""""), row("web", ""","needs":"account""""), row("docs"), open = { opened += it }) {
            onNodeWithText("3 sessions need you").performClick()
            waitForIdle()
        }
        assertEquals(listOf("docs"), opened)
    }

    // ------------------------------------------------------------- the head of the conversation

    /** @param tabs where the tabs begin is where the head ends: on the Screen tab every pixel of it is taken from the pane */
    private class Head(val said: Int, val cut: Boolean, val room: Int, val titleCut: Boolean, val titleRoom: Int, val tabs: Float)

    private fun head(width: Int, more: String, title: String = "Fixing the parser of the release notes and everything that hangs on it"): Head {
        val dir = Files.createTempDirectory("huginn-stopped-head").toFile()
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), storeScope)
            @Suppress("UNCHECKED_CAST")
            (AppStore::class.java.getDeclaredField("_sessions").apply { isAccessible = true }.get(store) as MutableStateFlow<List<Session>>).value =
                listOf(row("build", more, title = title))
            val client = HuginnClient(
                baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
                transport = mockTransport { respond("""{"error":"nope"}""", HttpStatusCode.NotFound, headersOf("Content-Type", listOf("application/json"))) },
            )
            val c = SessionController(
                client, "build", Presence().apply { setVisible(true) }, PaneLeaseHolder(client, scope),
                SessionMetaSaver(scope, { _, _, _ -> SessionMeta() }), scope, sessions = store.sessions,
            )
            lateinit var seen: Head
            runSkikoComposeUiTest(Size(width.toFloat(), 700f), Density(1f)) {
                // The full view animates every frame: never waitForIdle, step by hand.
                mainClock.autoAdvance = false
                setContent {
                    HuginnTheme(darkTheme = true, rowMetrics = DesktopRowMetrics, monoStyle = MonoStyleDesktop, rootSurface = true) {
                        CompositionLocalProvider(
                            LocalTranscriptMetrics provides TranscriptMetrics(userBubbleFraction = 1f, userBubbleMaxWidth = 640.dp, rowSpacing = 6.dp, rowPadding = 4.dp),
                        ) { SessionView(store, "build", newController = { c }) }
                    }
                }
                repeat(12) { mainClock.advanceTimeByFrame() }
                val reason = if (count(why) > 0) drawn(why) else null
                val name = drawn(title)
                seen = Head(
                    said = count(why), cut = reason?.multiParagraph?.didExceedMaxLines == true, room = reason?.size?.width ?: 0,
                    titleCut = name.multiParagraph.didExceedMaxLines, titleRoom = name.size.width,
                    tabs = onAllNodesWithText("Conversation")[0].fetchSemanticsNode().positionInRoot.y,
                )
            }
            return seen
        } finally {
            scope.cancel(); storeScope.cancel(); dir.deleteRecursively()
        }
    }

    @Test
    fun `the head of its conversation says it, on the line that is there already`() {
        for (width in listOf(520, 760, 1280)) {
            val question = head(width, "")
            val stopped = head(width, ""","needs":"account"""")
            assertEquals(0 to 1, question.said to stopped.said, "at $width")
            assertEquals(question.tabs, stopped.tabs, "the head has another height at $width")
            assertFalse(stopped.cut && width >= 1000, "cut off where there is room")
            assertTrue(minOf(stopped.room, stopped.titleRoom) >= 80, "at $width one pushes the other out: ${stopped.room} and ${stopped.titleRoom}")
        }
    }

    /** A title is mostly shorter than half of that line, and the reason is not. */
    @Test
    fun `what the title leaves of the head's line is the reason's`() {
        for (width in listOf(850, 900)) {
            val head = head(width, ""","needs":"account"""", title = "Fixing the parser")
            assertFalse(head.cut, "cut off at $width beside empty room")
            assertFalse(head.titleCut, "the title gives way at $width, and both have room")
        }
    }
}
