package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.PaneLeaseHolder
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.SessionController
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.TranscriptMetrics
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow

/** The line over a session in the narrowest panes there are, with the longest mode and a filling context. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class SessionNarrowTest {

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
                // Nothing has come since: with the same rows at every poll the conversation grows, and one that scrolls under the line has its place there.
                val rows = if (request.url.parameters["offset"] == null) events else ""
                if (path.endsWith("/transcript")) respond("""{"title":"$title","events":[$rows],"nextOffset":40,"windowStart":0,"gitBranch":"main"}""", HttpStatusCode.OK, headersOf("Content-Type", listOf("application/json")))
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
                                listOf(Session(name = "s1", title = title, state = "running", contextPercent = 42, liveModel = "claude-opus-5-6", permissionMode = "bypassPermissions", hasTranscript = true))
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
    fun `beside the list in the smallest window the name and the mode have their places`() {
        val bad = mutableListOf<String>()
        // 480 is the least width a window has, 52 of it are the rail and 42 of a hundred the list.
        val sizes = listOf(1f, 1.25f, 1.5f).flatMap { t -> listOf(226, 268, 319, 360, 428, 480).map { it to t } }
        session("Fixing the parser", sizes) { set ->
            until("the session") { place("An answer.") != null }
            for ((width, text) in sizes) {
                set(width, text)
                val name = place("Fixing the parser"); val mode = place("Bypass permissions"); val menu = place("More for this session")
                if (name == null || name.width < 40f) bad += "$width at $text: the name has ${name?.width}"
                if (mode == null || mode.left < 0f || mode.right > width) bad += "$width at $text: the mode is at $mode"
                if (menu == null || menu.right > width || menu.left < 0) bad += "$width at $text: the menu is at $menu"
                val line = nodes().filter { n -> n.words().isNotEmpty() && n.positionInRoot.y < 46f && n.size.width > 0 && n.positionInRoot.x < 100_000f }
                    .map { it.words() to Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }.sortedBy { it.second.left }
                line.zipWithNext { a, b -> if (a.second.right > b.second.left + 1f && a.first != b.first) bad += "$width at $text: ${a.first.take(20)} ${a.second} lies over ${b.first.take(20)} ${b.second}" }
            }
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }
}
