package com.silencelen.huginn.desktop.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.RecomposerInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.PaneLeaseHolder
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.SessionController
import com.silencelen.huginn.desktop.SessionTab
import com.silencelen.huginn.mockTransport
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.jvm.internal.CoroutineStackFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An open session view goes idle when nothing changes (F2).
 *
 * THE REPORT (Train E, E20): with the clock auto-advancing, `waitForIdle` on the
 * open session view never returned, "the scene kept redrawing every frame". A
 * view that recomposes or redraws every frame while nothing on it changes costs
 * CPU and battery and slows the rest of a laptop or phone.
 *
 * Measured on the REAL [SessionView] over a mock daemon that answers at once and
 * then holds its polls (nothing new), frames stepped by hand. The session opens
 * as a person's does (the first page, the earlier page loading by itself, the
 * ruler's index, the agents) and settles; then one second of frames is counted.
 * A frame is BUSY when after it something waits for the next frame (a
 * `withFrameNanos` loop, an animation in flight, an invalidated composition), or
 * when it recomposed or changed snapshot state. That is the frame a real window
 * draws: a scene asks its window for a frame exactly when its frame clock has a
 * waiter or a state change invalidated it. With auto-advance off the harness lets
 * infinite animations run, so they count too.
 *
 * WHAT E20 SAW is the harness, not the window: skiko's `waitForIdle` treats a
 * composition effect sleeping in `delay` as pending work, and this view keeps
 * coarse clocks that sleep (the header's 30 s countdown clock, the model list's
 * 5-minute refresh). Each case reports that too ("harness busy", and where each
 * such effect sleeps), so the difference stays visible. The guard `the count tells
 * a frame loop from a sleeping timer` holds the count itself to that line.
 *
 * Idle: no busy frame. Working: only the breathing dot's steps ([WORKING_ALLOWED]),
 * nothing recomposed, and nothing but the dot waits for a frame. A new pane frame
 * (one a second behind a working session): one recomposition, no state written
 * while composing.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class SessionIdleFramesTest {

    @Test
    fun `an idle session's open conversation asks for no frames`() = session(working = false)

    @Test
    fun `an idle session's Screen tab asks for no frames`() = session(working = false, tab = SessionTab.SCREEN)

    @Test
    fun `an idle session's Overview asks for no frames`() = session(working = false, tab = SessionTab.OVERVIEW)

    @Test
    fun `a working session's open conversation asks for frames only for its breathing dot`() = session(working = true)

    /**
     * Behind a working session's conversation a new pane frame lands about once a
     * second, each with a new `ccQueue` from the daemon. Each recomposes the view
     * once, and nothing writes state while it composes: the shells wrote the
     * polled queue in, which composed the conversation a second time per frame.
     */
    @Test
    fun `a new pane frame recomposes the open conversation once`() = session(working = false, panes = true)

    /**
     * GUARD (green by construction, it checks the instrument): the count above
     * sees a `withFrameNanos` loop, an infinite animation and a timer that writes
     * state, and does NOT count a timer that only sleeps — which the harness's own
     * idle check does, and the window's redraw flag does not.
     */
    @Test
    fun `the count tells a frame loop from a sleeping timer`() {
        fun tallyOf(content: @Composable () -> Unit): Tally {
            val already = Recomposer.runningRecomposers.value
            lateinit var t: Tally
            runSkikoComposeUiTest(Size(200f, 200f), Density(1f)) {
                mainClock.autoAdvance = false
                setContent(content)
                repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
                t = count(Recomposer.runningRecomposers.value - already)
            }
            return t
        }
        val still = tallyOf { Box(Modifier.size(10.dp)) }
        val loop = tallyOf {
            LaunchedEffect(Unit) { while (true) withFrameNanos { } }
            Box(Modifier.size(10.dp))
        }
        val infinite = tallyOf {
            val a by rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(500)))
            Box(Modifier.size(10.dp).graphicsLayer { alpha = a })
        }
        val ticking = tallyOf {
            var n by remember { mutableIntStateOf(0) }
            LaunchedEffect(Unit) { while (true) { delay(100); n++ } }
            Text("$n")
        }
        val sleeping = tallyOf {
            LaunchedEffect(Unit) { while (true) delay(30_000) }
            Box(Modifier.size(10.dp))
        }
        val all = "still: $still\nloop: $loop\ninfinite: $infinite\nticking: $ticking\nsleeping: $sleeping"
        println("IDLE-FRAMES guard\n$all")
        assertEquals(0, still.busy, all)
        assertEquals(WINDOW_FRAMES, loop.busy, all)
        assertTrue(loop.waiters.keys.any { "SessionIdleFramesTest" in it }, "the loop was not named where it waits:\n$all")
        assertEquals(WINDOW_FRAMES, infinite.busy, all)
        assertTrue(ticking.busy in 8..12 && ticking.recompositions in 8..12, "a 100 ms timer is ten frames a second:\n$all")
        assertEquals(0, sleeping.busy, all)
        assertEquals(WINDOW_FRAMES, sleeping.harnessBusy, "the harness counts a sleeping effect as work:\n$all")
        assertTrue(sleeping.sleeping.keys.any { "SessionIdleFramesTest" in it }, "the sleeping effect was not named:\n$all")
        // The window's own redraw flag agrees: a frame loop draws every frame, a
        // sleeping timer none (E20's hang was the harness, not the window).
        assertEquals(listOf(0, WINDOW_FRAMES, 0), listOf(still, loop, sleeping).map { it.windowDraws }, all)
        assertEquals(0, listOf(still, loop, infinite, ticking, sleeping).sumOf { it.windowUnread }, "the window's flag went unread:\n$all")
    }

    // ------------------------------------------------------------------ rig

    /** A daemon that answers at once, then holds every poll: nothing new arrives. */
    private class Daemon(val working: Boolean) {
        @Volatile var agentsAnswered = false

        suspend fun answer(p: String): Pair<HttpStatusCode, String> = when {
            "/transcript/index" in p -> HttpStatusCode.OK to INDEX
            "/agents/" in p -> HttpStatusCode.NotFound to NOPE
            "/agents" in p -> {
                agentsAnswered = true
                HttpStatusCode.OK to if (working) AGENTS_WORKING else AGENTS_IDLE
            }
            "/transcript" in p && "until=" in p -> HttpStatusCode.OK to EARLIER
            // The tail polled again: nothing new, a long while from now.
            "/transcript" in p && "offset=" in p -> { delay(60_000); HttpStatusCode.OK to TAIL_QUIET }
            "/transcript" in p -> HttpStatusCode.OK to page(working)
            "/screen" in p && "hash=" in p -> { delay(60_000); HttpStatusCode.OK to """{"unchanged":true,"hash":"h1"}""" }
            "/screen" in p -> HttpStatusCode.OK to SCREEN
            "/graph" in p -> HttpStatusCode.OK to """{"name":"s1","cursor":{"size":10,"agentBytes":0}}"""
            "/overview" in p -> HttpStatusCode.OK to """{"name":"s1"}"""
            else -> HttpStatusCode.NotFound to NOPE
        }
    }

    /** What a view asked of the frame clock over the counted frames. */
    private class Tally {
        var busy = 0
        var recompositions = 0L
        var harnessBusy = 0
        var windowDraws = 0
        var windowUnread = 0
        val pattern = StringBuilder()
        val waiters = linkedMapOf<String, Int>()
        val sleeping = linkedMapOf<String, Int>()
        val written: MutableMap<String, Int> = ConcurrentHashMap()
        val composed: MutableMap<String, Int> = ConcurrentHashMap()
        val writes = AtomicInteger()

        override fun toString(): String =
            "busy $busy of $WINDOW_FRAMES frames, $recompositions recompositions, ${writes.get()} state changes; " +
                "the window would draw after $windowDraws" + (if (windowUnread > 0) " ($windowUnread unread)" else "") +
                "; harness busy after $harnessBusy\n" +
                "  frames: $pattern\n" +
                "  waiting for a frame: " + waiters.entries.joinToString { "${it.key} x${it.value}" }.ifEmpty { "nothing" } + "\n" +
                "  state changed: " + written.entries.sortedByDescending { it.value }.take(12)
                    .joinToString { "${it.key} x${it.value}" }.ifEmpty { "nothing" } + "\n" +
                "  written while composing: " + composed.entries.joinToString { "${it.key} x${it.value}" }.ifEmpty { "nothing" } + "\n" +
                "  sleeping (what keeps the harness from idling): " + sleeping.keys.joinToString().ifEmpty { "nothing" }
    }

    /**
     * One second of frames, each one counted. A frame is busy when it did work:
     * something was waiting for it (a frame waiter, an invalidated composition),
     * or it recomposed, or it changed state. [beforeFrame] runs on the test
     * thread before each frame, for a case that delivers something mid-count.
     */
    private fun SkikoComposeUiTest.count(recomposers: Set<RecomposerInfo>, beforeFrame: (Int) -> Unit = {}): Tally {
        check(recomposers.isNotEmpty()) { "the scene's recomposer is not running" }
        val t = Tally()
        val observer = Snapshot.registerApplyObserver { changed, snapshot ->
            // Applied from a composition's own snapshot, not the global one: state
            // written while composing.
            val composing = snapshot.javaClass.simpleName != "GlobalSnapshot"
            changed.forEach { o ->
                t.writes.incrementAndGet()
                t.written.merge(describe(o), 1, Int::plus)
                if (composing) t.composed.merge(describe(o), 1, Int::plus)
            }
        }
        var waited = recomposers.any { it.hasPendingWork }
        try {
            repeat(WINDOW_FRAMES) { i ->
                beforeFrame(i)
                val changes = recomposers.sumOf { it.changeCount }
                val writes = t.writes.get()
                mainClock.advanceTimeByFrame()
                val recomposed = recomposers.sumOf { it.changeCount } - changes
                val asks = recomposers.any { it.hasPendingWork }
                if (asks) {
                    recomposers.flatMap { it.frameWaiters() }
                        .ifEmpty { listOf(INVALIDATED + recomposers.flatMap { it.invalidated() }.joinToString(prefix = ": ")) }
                        .forEach { t.waiters.merge(it, 1, Int::plus) }
                }
                when (windowWouldDraw()) {
                    true -> t.windowDraws++
                    null -> t.windowUnread++
                    false -> Unit
                }
                if (scene.hasInvalidations()) t.harnessBusy++
                sleepingEffects().forEach { t.sleeping.merge(it, 1, Int::plus) }
                val busy = waited || recomposed > 0 || t.writes.get() != writes
                waited = asks
                if (busy) t.busy++
                t.recompositions += recomposed
                t.pattern.append(if (busy) '#' else '.')
            }
        } finally {
            observer.dispose()
        }
        return t
    }

    private fun session(working: Boolean, tab: SessionTab = SessionTab.CONVERSATION, panes: Boolean = false) {
        val dir = Files.createTempDirectory("huginn-idle-frames").toFile()
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val d = Daemon(working)
        val already = Recomposer.runningRecomposers.value
        lateinit var tally: Tally
        try {
            val store = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), storeScope)
            store.seed(
                "_sessions",
                listOf(
                    Session(
                        name = "s1", title = "Fixing the parser", state = if (working) "running" else "idle", contextPercent = 42,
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
            runSkikoComposeUiTest(Size(1280f, 800f), Density(1f)) {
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
                // Opened as a person opens it: the first page, the earlier page by
                // itself as the top of what is loaded shows, the index, the agents.
                waitUntil(timeoutMillis = WAIT_MS) {
                    mainClock.advanceTimeByFrame()
                    c.page.value?.windowStart == 0L && c.historyLoad.value == EarlierLoad.IDLE &&
                        c.personIndex.value != null && c.screen.value != null && d.agentsAnswered &&
                        c.agents.value.isNotEmpty()
                }
                if (tab != SessionTab.CONVERSATION) {
                    c.openTab(tab)
                    waitUntil(timeoutMillis = WAIT_MS) { mainClock.advanceTimeByFrame(); c.tab.value == tab }
                }
                // Settled: whatever the arrival started has had its time.
                repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
                tally = count(Recomposer.runningRecomposers.value - already) { i ->
                    // A new pane frame, as the poll hands it on: a new Screen with
                    // the daemon's new (here empty) ccQueue.
                    if (panes && i in PANE_FRAMES) {
                        val s = checkNotNull(c.screen.value)
                        c.seed("_screen", s.copy(hash = "p$i", ccQueue = CcQueue(certain = true, items = emptyList())))
                    }
                }
            }
        } finally {
            scope.cancel()
            storeScope.cancel()
            dir.deleteRecursively()
        }

        val what = (if (working) "working" else "idle") + " session, $tab" + if (panes) ", ${PANE_FRAMES.size} new pane frames" else ""
        println("IDLE-FRAMES $what, one second after it settled: $tally")
        if (panes) {
            assertTrue(tally.composed.isEmpty(), "the view wrote state while composing a new pane frame:\n$tally")
            assertTrue(tally.recompositions <= PANE_FRAMES.size, "a new pane frame recomposed the view more than once:\n$tally")
            return
        }
        val allowed = if (working) WORKING_ALLOWED else 0
        assertTrue(tally.busy <= allowed, "the open view of an $what kept the frame clock busy (allowed $allowed of $WINDOW_FRAMES):\n$tally")
        assertEquals(0L, tally.recompositions, "the open view of an $what recomposed while nothing changed:\n$tally")
        val others = tally.waiters.keys.filterNot { it.startsWith("WorkViewsKt") }
        assertTrue(others.isEmpty(), "the open view of an $what waits for frames for more than its breathing dot: $others\n$tally")
    }

    /**
     * Whether the scene would ask its window for another frame now: its frame
     * clock has a waiter, or a state change invalidated it (`hasPendingDraws`,
     * which drives the desktop window's redraw). Read reflectively; null when
     * unreadable (a Compose update moved it).
     */
    private fun SkikoComposeUiTest.windowWouldDraw(): Boolean? = runCatching {
        baseScene().getDeclaredField("hasPendingDraws").apply { isAccessible = true }.getBoolean(scene)
    }.getOrNull()

    /**
     * Where each composition effect now sleeping in `delay` sleeps. Not a frame:
     * the harness's idle check counts these (its effect dispatcher's delayed
     * tasks), the window does not. A diagnosis only, read reflectively.
     */
    private fun SkikoComposeUiTest.sleepingEffects(): List<String> = runCatching {
        val recomposer = baseScene().getDeclaredField("recomposer").apply { isAccessible = true }.get(scene)
        val effects = recomposer.javaClass.getDeclaredField("effectDispatcher").apply { isAccessible = true }.get(recomposer)
        val delayed = effects.javaClass.getDeclaredField("delayedTasks").apply { isAccessible = true }.get(effects) as Collection<*>
        delayed.toList().map { task ->
            val k = task!!.javaClass.declaredFields.firstOrNull { "continuation" in it.name }?.apply { isAccessible = true }?.get(task)
            whereSuspended(k)
        }
    }.getOrElse { listOf("(the harness's delayed tasks could not be read: $it)") }

    private fun SkikoComposeUiTest.baseScene(): Class<*> {
        var k: Class<*>? = scene.javaClass
        while (k != null && k.simpleName != "BaseComposeScene") k = k.superclass
        return checkNotNull(k) { "no BaseComposeScene above ${scene.javaClass}" }
    }

    /**
     * Where each coroutine now waiting for a frame on this recomposer is
     * suspended: the first frame of ours on its coroutine stack. A diagnosis
     * only, read reflectively; the count never depends on it.
     */
    private fun RecomposerInfo.frameWaiters(): List<String> = runCatching {
        val recomposer = javaClass.getDeclaredField("this$0").apply { isAccessible = true }.get(this)
        val clock = Recomposer::class.java.getDeclaredField("broadcastFrameClock").apply { isAccessible = true }.get(recomposer)
        val awaiters = BroadcastFrameClock::class.java.getDeclaredField("awaiters").apply { isAccessible = true }.get(clock) as List<*>
        awaiters.toList().map { a -> whereSuspended(a!!.javaClass.getDeclaredField("continuation").apply { isAccessible = true }.get(a)) }
    }.getOrElse { listOf("(the frame clock's waiters could not be read: $it)") }

    /**
     * What this recomposer will compose next when no frame waiter explains its
     * pending work: the state changes it has not yet handled, and each invalidated
     * scope by its composable (its restart lambda's class). A diagnosis only.
     */
    private fun RecomposerInfo.invalidated(): List<String> = runCatching {
        fun Any.field(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)
        val recomposer = checkNotNull(field("this$0"))
        val out = mutableListOf<String>()
        val changed = Recomposer::class.java.getDeclaredField("snapshotInvalidations").apply { isAccessible = true }.get(recomposer)
        (changed.javaClass.getMethod("asSet").invoke(changed) as Set<*>).forEach { out += "unhandled ${describe(it!!)}" }
        val compositions = Recomposer::class.java.getDeclaredField("compositionInvalidations").apply { isAccessible = true }.get(recomposer)
        val size = compositions.javaClass.getDeclaredField("size").apply { isAccessible = true }.getInt(compositions)
        (compositions.field("content") as Array<*>).take(size).forEach { composition ->
            val scopes = checkNotNull(composition!!.field("invalidations"))
            (scopes.javaClass.getMethod("asMap").invoke(scopes) as Map<*, *>).forEach { (scope, by) ->
                val composable = scope!!.field("block")?.javaClass?.name?.substringAfterLast('.') ?: "?"
                out += "$composable by " + (by as? Set<*>).orEmpty().joinToString { describe(it!!) }
            }
        }
        out
    }.getOrElse { listOf("(could not read: $it)") }

    private fun whereSuspended(k: Any?): String {
        val frames = mutableListOf<StackTraceElement>()
        var f = k as? CoroutineStackFrame
        while (f != null && frames.size < 64) {
            f.getStackTraceElement()?.let(frames::add)
            f = f.callerFrame
        }
        val at = frames.firstOrNull { it.className.startsWith("com.silencelen.") } ?: frames.firstOrNull()
        return at?.let { "${it.className.substringAfterLast('.')}(${it.fileName}:${it.lineNumber})" } ?: k.toString().take(120)
    }

    private fun describe(o: Any): String = o.toString().replace(Regex("@[0-9a-f]+$"), "").take(80)

    /** Sets one of [this] object's private state flows, as its own poll would. */
    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.seed(field: String, value: T) {
        val f = javaClass.getDeclaredField(field).apply { isAccessible = true }
        (f.get(this) as MutableStateFlow<T>).value = value
    }

    private companion object {
        const val BASE = "http://appd.test"
        /** Something waits for the next frame and it is no frame waiter: a composition invalidated. */
        const val INVALIDATED = "(an invalidated composition)"
        /** The counted frames before which a new pane frame lands. */
        val PANE_FRAMES = setOf(10, 30, 50)
        const val WAIT_MS = 15_000L
        /** Four seconds of frames after the session's answers are in. */
        const val SETTLE_FRAMES = 240
        /** One second of frames, counted. */
        const val WINDOW_FRAMES = 60
        /** The breathing dot steps every 160 ms: six or seven steps a second. */
        const val WORKING_ALLOWED = 8
        const val NOPE = """{"error":"nope"}"""
        const val ROW_HEAD = "Message "
        const val FILLER = "The parser keeps the offsets it was given and walks the records in order, " +
            "so a page that lands above never renumbers the rows below it."

        fun event(i: Int): String =
            """{"seq":${i + 1},"kind":"${if (i % 2 == 0) "user" else "assistant"}","at":${i * 400},"text":"$ROW_HEAD$i. $FILLER"}"""

        /** Rows 16..39, [6400, 16000); the earlier page holds rows 0..15. */
        fun page(working: Boolean): String =
            """{"events":[${(16 until 40).joinToString(",") { event(it) }}],"nextOffset":16000,"windowStart":6400,""" +
                """"title":"Fixing the parser","claudeSessionId":"cs-1","state":"${if (working) "running" else "idle"}",""" +
                """"lastActivityTs":1700000000,"model":"claude-opus-4-5","effort":"high","gitBranch":"main"}"""

        val EARLIER = """{"events":[${(0 until 16).joinToString(",") { event(it) }}],"nextOffset":6400,"windowStart":0,""" +
            """"claudeSessionId":"cs-1"}"""
        const val TAIL_QUIET = """{"events":[],"nextOffset":16000,"windowStart":6400,"claudeSessionId":"cs-1"}"""
        val INDEX = """{"messages":[${(0 until 40 step 2).joinToString(",") { """{"at":${it * 400},"ts":1,"text":"ask $it"}""" }}],""" +
            """"size":16000,"claudeSessionId":"cs-1"}"""
        const val AGENTS_IDLE = """{"agents":[""" +
            """{"id":"f6a7b8c9d0","description":"Check the offsets","active":false,"updatedAt":1699999000,"startedAt":1699998000,"bytes":4096}""" +
            """],"active":0,"serverTime":1700000000}"""
        const val AGENTS_WORKING = """{"agents":[""" +
            """{"id":"a1b2c3d4e5","description":"Read the parser tests","active":true,"updatedAt":1700000000,"startedAt":1699999900,"bytes":2048},""" +
            """{"id":"f6a7b8c9d0","description":"Check the offsets","active":false,"updatedAt":1699999000,"startedAt":1699998000,"bytes":4096}""" +
            """],"active":1,"serverTime":1700000000}"""
        /** As the daemon sends a pane: with the session's ccQueue, empty here. */
        const val SCREEN = """{"hash":"h1","lines":["$ "],"contextPercent":42,"liveModel":"claude-opus-4-5","liveMode":"default",""" +
            """"fast":{"on":false,"available":true},"width":120,"height":40,"ccQueue":{"certain":true,"items":[]}}"""
    }
}
