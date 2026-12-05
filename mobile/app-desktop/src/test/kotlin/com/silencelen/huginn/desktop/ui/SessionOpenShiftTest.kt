package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.PaneLeaseHolder
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.SessionController
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.EARLIER_LOADING_TAG
import com.silencelen.huginn.ui.EarlierLoad
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.TranscriptMetrics
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Opening a session never moves the conversation (E20).
 *
 * THE REPORT (desktop 2.18.1): "flickering/ui shifting when navigating to a
 * session ... since we added the loading bar at the top. we should have the
 * loading bar live inside the top predefined header, so whether it's there or not
 * it doesn't affect the chat."
 *
 * Measured on the REAL [SessionView] over a mock daemon whose first answers are
 * held, so the session opens through its phases one at a time: the pane, the
 * first page, the earlier page auto-loading, the ruler's index, the agents list,
 * the earlier page landing. EVERY FRAME is read: the tabs' top, the conversation
 * area's top, the first row on screen (which, its top and its left edge) and the
 * history loading bar. The reader does nothing, so any move is a shift.
 *
 * Rules held: the conversation area's top and the tabs never move; from the
 * first page on, the first row on screen is the same row at the same place in
 * every frame; the loading bar, while it shows, lies in the header above the
 * conversation.
 *
 * Frames are stepped by hand (auto-advance off): the open session's spinner and
 * loading bar animate forever, which an auto-advancing clock waits out for good.
 */
@OptIn(ExperimentalTestApi::class)
class SessionOpenShiftTest {

    @Test
    fun `a session with agents opens without a shift, wide`() = opens(1280, 800, withAgents = true)

    @Test
    fun `a session with agents opens without a shift, narrow`() = opens(760, 900, withAgents = true)

    @Test
    fun `a session without agents opens without a shift, wide`() = opens(1280, 800, withAgents = false)

    @Test
    fun `a session without agents opens without a shift, narrow`() = opens(760, 900, withAgents = false)

    // ------------------------------------------------------------------ rig

    /** A daemon whose first answers are HELD until the test lets each one go. */
    private class Daemon(val withAgents: Boolean) {
        val pane = CompletableDeferred<Unit>()
        val page = CompletableDeferred<Unit>()
        val index = CompletableDeferred<Unit>()
        val agents = CompletableDeferred<Unit>()
        val earlier = CompletableDeferred<Unit>()
        @Volatile var agentsAnswered = false

        fun releaseAll() = listOf(pane, page, index, agents, earlier).forEach { it.complete(Unit) }

        suspend fun answer(p: String): Pair<HttpStatusCode, String> = when {
            "/transcript/index" in p -> { index.await(); HttpStatusCode.OK to INDEX }
            "/agents/" in p -> HttpStatusCode.NotFound to NOPE
            "/agents" in p -> {
                agents.await()
                agentsAnswered = true
                HttpStatusCode.OK to if (withAgents) AGENTS else """{"agents":[]}"""
            }
            "/transcript" in p && "until=" in p -> { earlier.await(); HttpStatusCode.OK to EARLIER }
            // The tail polled again: nothing new, a long while from now.
            "/transcript" in p && "offset=" in p -> { delay(60_000); HttpStatusCode.OK to TAIL_QUIET }
            "/transcript" in p -> { page.await(); HttpStatusCode.OK to PAGE }
            "/screen" in p && "hash=" in p -> { delay(60_000); HttpStatusCode.OK to """{"unchanged":true,"hash":"h1"}""" }
            "/screen" in p -> { pane.await(); HttpStatusCode.OK to SCREEN }
            "/graph" in p -> HttpStatusCode.OK to """{"name":"s1","cursor":{"size":10,"agentBytes":0}}"""
            "/overview" in p -> HttpStatusCode.OK to """{"name":"s1"}"""
            else -> HttpStatusCode.NotFound to NOPE
        }
    }

    /** One frame as the reader sees it. */
    private data class Look(
        val phase: String,
        val tabsTop: Float,
        val viewTop: Float,
        val first: String?,
        val firstTop: Float?,
        val firstLeft: Float?,
        val bar: Rect?,
    ) {
        override fun toString(): String =
            "%-15s tabs %6.1f  view %6.1f  first %-11s top %7s left %6s  bar %s".format(
                phase, tabsTop, viewTop, first ?: "-", firstTop?.let { "%.1f".format(it) } ?: "-",
                firstLeft?.let { "%.1f".format(it) } ?: "-", bar?.let { "%.1f..%.1f".format(it.top, it.bottom) } ?: "-",
            )
    }

    /**
     * Where a node really is. NOT `boundsInRoot`, which is clipped by every parent:
     * a row half under the list's top edge read as starting exactly at that edge,
     * however far it had moved.
     */
    private val SemanticsNode.unclipped: Rect
        get() = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

    /**
     * The 2 dp line a progress indicator draws, from its semantics box: Material
     * pads that box by 10 dp above and below for a screen reader's touch target,
     * so the line is its middle.
     */
    private fun drawnLine(semantics: Rect): Rect {
        val mid = (semantics.top + semantics.bottom) / 2
        return Rect(semantics.left, mid - 1f, semantics.right, mid + 1f)
    }

    /** One read of the whole tree, which renders one frame. */
    private fun ComposeUiTest.look(phase: String): Look {
        var view: Rect? = null
        var tabs: Rect? = null
        var bar: Rect? = null
        val rows = mutableListOf<Pair<String, Rect>>()
        fun walk(n: SemanticsNode) {
            val tag = n.config.getOrNull(SemanticsProperties.TestTag)
            if (tag == SESSION_CONVERSATION_TAG) view = n.unclipped
            if (tag == EARLIER_LOADING_TAG) bar = drawnLine(n.unclipped)
            val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
            if (text == "Conversation") tabs = n.unclipped
            // Placed rows only: a row the list composed ahead of a scroll is not on screen.
            if (text != null && text.startsWith(ROW_HEAD) && n.layoutInfo.isPlaced) rows += text.substringBefore('.') to n.unclipped
            n.children.forEach { walk(it) }
        }
        walk(onRoot(useUnmergedTree = true).fetchSemanticsNode())
        val v = checkNotNull(view) { "no conversation area on screen at $phase" }
        val first = rows.filter { (_, b) -> b.bottom > v.top && b.top < v.bottom }.minByOrNull { (_, b) -> b.top }
        return Look(phase, checkNotNull(tabs) { "no tabs at $phase" }.top, v.top, first?.first, first?.second?.top, first?.second?.left, bar)
    }

    private fun opens(width: Int, height: Int, withAgents: Boolean) {
        val dir = Files.createTempDirectory("huginn-open-shift").toFile()
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val d = Daemon(withAgents)
        val frames = mutableListOf<Look>()
        val phases = mutableListOf<Look>()
        try {
            val store = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), storeScope)
            // The row the list already holds when the session is clicked.
            store.seed(
                "_sessions",
                listOf(
                    Session(
                        name = "s1", title = "Fixing the parser", state = "idle", contextPercent = 42,
                        liveModel = "claude-opus-4-5", permissionMode = "default", hasTranscript = true,
                    ),
                ),
            )
            val client = HuginnClient(
                baseUrlProvider = { BASE },
                tokenProvider = { "t" },
                transport = mockTransport { request ->
                    val (code, body) = d.answer(request.url.toString().removePrefix(BASE))
                    respond(body, code, headersOf("Content-Type", listOf("application/json")))
                },
            )
            val presence = Presence().apply { setVisible(true) }
            val c = SessionController(
                client, "s1", presence, PaneLeaseHolder(client, scope),
                SessionMetaSaver(scope, { _, _, _ -> SessionMeta() }), scope,
                sessions = store.sessions,
            )
            runSkikoComposeUiTest(Size(width.toFloat(), height.toFloat()), Density(1f)) {
                mainClock.autoAdvance = false
                setContent {
                    HuginnTheme(darkTheme = true, rowMetrics = DesktopRowMetrics, monoStyle = MonoStyleDesktop, rootSurface = true) {
                        CompositionLocalProvider(
                            LocalTranscriptMetrics provides TranscriptMetrics(
                                userBubbleFraction = 1f, userBubbleMaxWidth = 640.dp, rowSpacing = 6.dp, rowPadding = 4.dp,
                            ),
                        ) {
                            SessionView(store, "s1", newController = { c })
                        }
                    }
                }
                fun until(cond: () -> Boolean) = waitUntil(timeoutMillis = WAIT_MS) {
                    mainClock.advanceTimeByFrame()
                    cond()
                }
                // A phase's frames, each one read, then the frame it settled on.
                fun phase(name: String) {
                    repeat(SETTLE_FRAMES) {
                        mainClock.advanceTimeByFrame()
                        frames += look(name)
                    }
                    phases += frames.last()
                }

                phase("opened")

                d.pane.complete(Unit)
                until { c.screen.value != null }
                phase("pane answered")

                d.page.complete(Unit)
                until { c.page.value != null }
                phase("first page")

                // Near the top of what is loaded, the earlier page is asked for by itself.
                until { c.historyLoad.value == EarlierLoad.LOADING }
                phase("earlier asked")

                d.index.complete(Unit)
                until { c.personIndex.value != null }
                phase("ruler")

                d.agents.complete(Unit)
                until { d.agentsAnswered && (!withAgents || c.agents.value.isNotEmpty()) }
                phase(if (withAgents) "agents listed" else "no agents")

                d.earlier.complete(Unit)
                until { c.historyLoad.value == EarlierLoad.IDLE && c.page.value?.windowStart == 0L }
                phase("earlier landed")
            }
        } finally {
            d.releaseAll()
            scope.cancel()
            storeScope.cancel()
            dir.deleteRecursively()
        }

        val table = "${width}x$height, ${if (withAgents) "with" else "without"} agents, each phase as it settled:\n" +
            phases.joinToString("\n")
        println("OPEN-SHIFT $table")
        val shifts = linkedSetOf<String>()
        val start = frames.first()
        frames.forEach { l ->
            if (abs(l.tabsTop - start.tabsTop) > SLACK) shifts += "${l.phase}: the tabs moved ${start.tabsTop} -> ${l.tabsTop}"
            if (abs(l.viewTop - start.viewTop) > SLACK) shifts += "${l.phase}: the conversation's top moved ${start.viewTop} -> ${l.viewTop}"
        }
        val base = phases.first { it.phase == "first page" }
        assertTrue(base.first != null, "no row on screen after the first page:\n$table")
        frames.dropWhile { it.phase != "first page" }.dropWhile { it.phase == "first page" }.forEach { l ->
            when {
                l.first != base.first ->
                    shifts += "${l.phase}: the first row on screen changed ${base.first} -> ${l.first}"
                abs((l.firstTop ?: 0f) - (base.firstTop ?: 0f)) > SLACK ->
                    shifts += "${l.phase}: ${l.first} moved down ${base.firstTop} -> ${l.firstTop}"
                abs((l.firstLeft ?: 0f) - (base.firstLeft ?: 0f)) > SLACK ->
                    shifts += "${l.phase}: ${l.first} moved across ${base.firstLeft} -> ${l.firstLeft}"
            }
        }
        val barred = frames.filter { it.bar != null }
        assertTrue(barred.isNotEmpty(), "the history loading bar never showed while the earlier page was held:\n$table")
        barred.forEach { l ->
            val bar = l.bar!!
            if (bar.bottom > l.viewTop + SLACK) shifts += "${l.phase}: the loading bar lies over the conversation (${bar.top}..${bar.bottom}, conversation from ${l.viewTop})"
        }
        assertTrue(shifts.isEmpty(), "opening the session shifted it:\n" + shifts.joinToString("\n") + "\n\n$table")
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> AppStore.seed(field: String, value: T) {
        val f = AppStore::class.java.getDeclaredField(field).apply { isAccessible = true }
        (f.get(this) as MutableStateFlow<T>).value = value
    }

    private companion object {
        const val BASE = "http://appd.test"
        const val WAIT_MS = 15_000L
        const val SETTLE_FRAMES = 12
        const val SLACK = 0.5f
        const val ROW_HEAD = "Message "
        const val NOPE = """{"error":"nope"}"""
        const val FILLER = "The parser keeps the offsets it was given and walks the records in order, " +
            "so a page that lands above never renumbers the rows below it."

        /** Rows 0..15 are the earlier page, [0, 6400); rows 16..39 the first page, [6400, 16000). */
        fun event(i: Int): String =
            """{"seq":${i + 1},"kind":"${if (i % 2 == 0) "user" else "assistant"}","at":${i * 400},"text":"$ROW_HEAD$i. $FILLER"}"""

        val PAGE = """{"events":[${(16 until 40).joinToString(",") { event(it) }}],"nextOffset":16000,"windowStart":6400,""" +
            """"title":"Fixing the parser","claudeSessionId":"cs-1","state":"idle","lastActivityTs":1700000000,""" +
            """"model":"claude-opus-4-5","effort":"high","gitBranch":"main"}"""
        val EARLIER = """{"events":[${(0 until 16).joinToString(",") { event(it) }}],"nextOffset":6400,"windowStart":0,""" +
            """"claudeSessionId":"cs-1"}"""
        const val TAIL_QUIET = """{"events":[],"nextOffset":16000,"windowStart":6400,"claudeSessionId":"cs-1"}"""
        val INDEX = """{"messages":[${(0 until 40 step 2).joinToString(",") { """{"at":${it * 400},"ts":1,"text":"ask $it"}""" }}],""" +
            """"size":16000,"claudeSessionId":"cs-1"}"""
        const val AGENTS = """{"agents":[""" +
            """{"id":"a1b2c3d4e5","description":"Read the parser tests","active":true,"updatedAt":1700000000,"startedAt":1699999900,"bytes":2048},""" +
            """{"id":"f6a7b8c9d0","description":"Check the offsets","active":false,"updatedAt":1699999000,"startedAt":1699998000,"bytes":4096}""" +
            """],"active":1,"serverTime":1700000000}"""
        const val SCREEN = """{"hash":"h1","lines":["$ "],"contextPercent":42,"liveModel":"claude-opus-4-5","liveMode":"default",""" +
            """"fast":{"on":false,"available":true},"width":120,"height":40}"""
    }
}
