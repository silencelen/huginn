package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.PaneLeaseHolder
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.SessionController
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.TranscriptMetrics
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow

/** A whole session as it stands in panes of every width: its name and what can be set, and one column for all of it. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class SessionLayoutTest {

    private val long = "a question that is long enough to fill the whole of a message's own measure, so that its right edge is the column's right edge, too, in every window there is"

    private fun WindowRig.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        // What a reader is not told is not there: a control that has no room in the line stands in its menu.
        fun walk(n: SemanticsNode) { out += n; if (!n.config.isClearingSemantics) n.children.forEach(::walk) }
        test.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
        return out
    }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty() + config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("").orEmpty()
    private fun WindowRig.place(words: String, whole: Boolean = false): Rect? = nodes().firstOrNull { if (whole) it.words() == words else words in it.words() }?.let { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    private fun session(title: String, widths: List<Pair<Int, Float>>, test: WindowRig.(set: (Int, Float) -> Unit) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val wide = mutableStateOf(widths.first().first); val text = mutableStateOf(widths.first().second)
        try {
            val events = """{"seq":1,"kind":"user","ts":100,"text":"$long"},{"seq":2,"kind":"assistant","ts":101,"text":"An answer."}"""
            val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
                val path = request.url.encodedPath
                // Asked again it has nothing new, as a server has: said once more, the conversation grew with every look and slid under the header.
                if (path.endsWith("/transcript") && request.url.parameters["offset"] != null) awaitCancellation()
                if (path.endsWith("/transcript")) respond("""{"title":"$title","events":[$events],"nextOffset":40,"windowStart":0,"gitBranch":"main"}""", HttpStatusCode.OK, headersOf("Content-Type", listOf("application/json")))
                else respond("""{"error":"nope"}""", HttpStatusCode.NotFound, headersOf("Content-Type", listOf("application/json")))
            })
            var made: SessionController? = null
            inWindow(Size(widths.maxOf { it.first }.toFloat(), 760f), content = { app ->
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, text.value),
                    LocalTranscriptMetrics provides TranscriptMetrics(userBubbleFraction = 1f, userBubbleMaxWidth = 640.dp, rowSpacing = 6.dp, rowPadding = 4.dp),
                ) {
                    // The window's ground hands its own width down as the least; the outer one takes that.
                    Box { Box(Modifier.width(wide.value.dp)) {
                        SessionView(app, "s1", newController = {
                            @Suppress("UNCHECKED_CAST")
                            (AppStore::class.java.getDeclaredField("_sessions").apply { isAccessible = true }.get(app) as MutableStateFlow<List<Session>>).value =
                                listOf(Session(name = "s1", title = title, state = "running", contextPercent = 42, liveModel = "claude-opus-5-6", permissionMode = "default", hasTranscript = true))
                            made ?: SessionController(
                                client, "s1", Presence().apply { setVisible(true) }, PaneLeaseHolder(client, scope), SessionMetaSaver(scope, { _, _, _ -> SessionMeta() }), scope, sessions = app.sessions,
                            ).also { made = it }
                        })
                    } }
                }
            }) { test { w, t -> this.test.runOnUiThread { wide.value = w; text.value = t }; frames(8) } }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `at every width and text size its name is there, and what has no room is in the menu`() {
        val bad = mutableListOf<String>()
        val sizes = listOf(0.85f, 1f, 1.5f).flatMap { t -> listOf(480, 560, 640, 848, 1280, 3440).map { it to t } }
        for (title in listOf("Fixing the parser", "n".repeat(200), "שיחה על החממה ועל הצמחים שבה ".repeat(7).trim())) session(title, sizes) { set ->
            until("the session") { place("An answer.") != null }
            for ((width, text) in sizes) {
                set(width, text)
                val here = "$width at $text, ${title.take(12)}"
                val name = place(title.take(8))
                val menu = place("More for this session")
                if (name == null || name.width < 60f) bad += "$here: the name has ${name?.width}"
                if (place("Opus 5.6") == null && menu == null) bad += "$here: the model is neither there nor in a menu"
                if (place("Effort") == null && menu == null) bad += "$here: the effort is neither there nor in a menu"
                val line = nodes().filter { n -> n.words().isNotEmpty() && n.positionInRoot.y < 46f && n.size.width > 0 && n.positionInRoot.x < 100_000f }
                    .map { it.words() to Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }.sortedBy { it.second.left }
                line.forEach { (words, at) -> if (at.right > width + 1f) bad += "$here: ${words.take(20)} ends at ${at.right}" }
                line.zipWithNext { a, b -> if (a.second.right > b.second.left + 1f && a.first != b.first) bad += "$here: ${a.first.take(20)} ${a.second} lies over ${b.first.take(20)} ${b.second}" }
            }
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    @Test
    fun `the message box stands under the conversation at every width`() {
        val bad = mutableListOf<String>()
        val sizes = listOf(560, 848, 1228, 1868, 3388).map { it to 1f }
        session("t", sizes) { set ->
            until("the session") { place("An answer.") != null }
            for ((width, _) in sizes) {
                set(width, 1f)
                val answer = place("An answer.")!!
                val question = place(long.take(20))!!
                val clip = place("Attach")!!
                val send = place("Send", whole = true)!!
                if (abs(clip.left - answer.left) > 16f) bad += "$width: the box begins at ${clip.left}, the answer at ${answer.left}"
                if (abs(send.right - question.right) > 24f) bad += "$width: the box ends at ${send.right}, the question at ${question.right}"
            }
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    @Test
    fun `a window made narrow and wide again while somebody types keeps the words, the place in them and the keyboard`() = session("Fixing the parser", listOf(1700 to 1f)) { set ->
        until("the session") { place("An answer.") != null }
        test.onNode(hasSetTextAction()).performClick()
        frames(6)
        type("one three")
        press(Key.DirectionLeft, times = 5)
        for (width in listOf(1700, 1200, 900, 700, 560, 480, 640, 1000, 1700)) { set(width, 1f); type("x") }
        fun field() = test.onNode(hasSetTextAction()).fetchSemanticsNode()
        assertEquals("one " + "x".repeat(9) + "three", field().config[SemanticsProperties.EditableText].text)
        assertTrue(field().config[SemanticsProperties.Focused])
        // What is marked stays marked.
        press(Key.DirectionRight, shift = true, times = 2)
        val marked = field().config[SemanticsProperties.TextSelectionRange]
        set(560, 1.5f)
        assertEquals(marked, field().config[SemanticsProperties.TextSelectionRange])
    }
}
