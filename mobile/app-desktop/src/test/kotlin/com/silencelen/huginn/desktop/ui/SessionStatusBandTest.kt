package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.DraftBook
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.data.SideQuestion
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.PaneLeaseHolder
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.SessionController
import com.silencelen.huginn.desktop.ui.session.LocalWorkClock
import com.silencelen.huginn.desktop.ui.session.STATUS_BAR_HEIGHT
import com.silencelen.huginn.desktop.ui.session.STATUS_BAR_TAG
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.BACK_TO_BOTTOM
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyGround
import com.silencelen.huginn.ui.BuddyOut
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.TranscriptMetrics
import com.silencelen.huginn.ui.WorkSummary
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The status line and the conversation's end, on the REAL [SessionView] over a mock daemon.
 *
 * Two reports from a 2.19.1 test build, an idle session: an empty band between the
 * conversation and the suggestion chips (the line's slot, reserved and blank), and the
 * conversation's last line cut off with "Back to bottom" showing although the reader was
 * at the end. The line is laid over the conversation's bottom edge now, nothing at all
 * while it has nothing to say, and the list keeps the line's height as room at its end
 * ONLY WHILE THE LINE SHOWS (F5d, 12-06: "margin only while it shows"): idle, the last
 * line sits right above the chips. A reader at the end stays at the end whatever changes
 * the viewport or the room; a reader scrolled up sees nothing move.
 *
 * The test clock never advances by itself (a live dot and a whole SessionView never go
 * idle under autoAdvance): every frame is stepped by hand.
 */
@OptIn(ExperimentalTestApi::class)
class SessionStatusBandTest {

    @Test
    fun `idle with chips leaves no band and keeps the last line, 1280x800`() = idleWithChips(1280, 800)

    @Test
    fun `idle with chips leaves no band and keeps the last line, 1920x1040`() = idleWithChips(1920, 1040)

    private fun idleWithChips(width: Int, height: Int) = open(width, height) { k ->
        k.chipsCome()
        until { look().chip != null }
        settle()
        val l = look()
        println("STATUS-BAND idle with chips ${width}x$height: $l")
        val last = l.row(LAST) ?: fail("the last row is not on screen: $l")
        val chip = checkNotNull(l.chip)
        val gap = chip.top - last.bottom
        // Every property at once, so a red run says which of them failed.
        // F5d: no room is kept while there is no line. RED on 56fdf921 (the fixed 24 px room).
        val wrong = listOfNotNull(
            "an empty band of $gap px between the last line and the chips (at most 8 + the row spacing $ROW_SPACING)"
                .takeIf { gap > 8f + ROW_SPACING + SLACK },
            "the last line is cut at the conversation's bottom".takeIf { last.bottom > l.list.bottom + SLACK },
            "Back to bottom shows at the end".takeIf { l.pill },
        )
        assertTrue(wrong.isEmpty(), "${wrong.joinToString("; ")}: $l")
    }

    @Test
    fun `at the end every change of the viewport keeps the last line in view`() = open(1280, 800) { k ->
        val log = mutableListOf<String>()
        fun step(name: String, act: () -> Unit) {
            act()
            settle()
            val l = look()
            log += "$name: $l"
            val all = log.joinToString("\n")
            val last = l.row(LAST) ?: fail("$name: the last row left the screen\n$all")
            val floor = l.line?.top ?: l.list.bottom
            assertTrue(last.bottom <= floor + SLACK, "$name: the last line is cut (bottom ${last.bottom}, visible to $floor)\n$all")
            assertTrue(!l.pill, "$name: Back to bottom shows at the end\n$all")
        }
        step("opened") {}
        step("a wheel tick down at the end") { wheel(3f) }
        step("the chips came") {
            k.chipsCome()
            until { look().chip != null }
        }
        step("the composer grew to 3 lines") { k.draft("one\ntwo\nthree") }
        step("the composer grew to 12 lines") { k.draft((1..12).joinToString("\n") { "line $it" }) }
        step("the composer emptied, the chips came back") { k.draft("") }
        step("a card above the composer") {
            k.screen { it.copy(side = SideQuestion(id = "q1", question = "Why walk twice?", answer = "It checks the offsets first.")) }
        }
        for ((name, out) in listOf("the buddy came out of its place" to true, "the buddy went home" to false)) step(name) {
            k.buddyIsOut(out)
            // Its room opens and closes over many frames, and the last line is whole in each, on a slow screen too.
            for (ms in listOf(48L, 16L)) {
                k.buddyIsOut(out)
                val cut = mutableListOf<String>()
                repeat(SETTLE_FRAMES) {
                    mainClock.advanceTimeBy(ms, ignoreFrameDuration = true)
                    val l = look()
                    if ((l.row(LAST)?.bottom ?: Float.MAX_VALUE) > l.list.bottom + SLACK) cut += "$it: $l"
                }
                assertTrue(cut.isEmpty(), "$name: the last line is cut in ${cut.size} frames of $ms ms:\n${cut.joinToString("\n")}")
                k.buddyIsOut(!out)
                settle()
                settle()
            }
            k.buddyIsOut(out)
            settle()
        }
        step("the window 200 px shorter") { k.height.value -= 200f }
        step("the line came") { k.working(true) }
        step("the line went") { k.idleLongAgo() }
        println("STATUS-BAND at the end:\n" + log.joinToString("\n"))
    }

    @Test
    fun `scrolled up the row being read stays put`() = open(1280, 800) { k ->
        toMiddle()
        val start = look()
        val base = start.first ?: fail("no row on screen: $start")
        val log = mutableListOf("reading: $start")
        fun step(name: String, act: () -> Unit) {
            act()
            settle()
            val l = look()
            log += "$name: $l"
            val f = l.first
            assertTrue(
                f != null && f.first == base.first && abs(f.second.top - base.second.top) <= SLACK,
                "$name: the row being read moved (${base.first} @ ${base.second.top} -> ${f?.first} @ ${f?.second?.top})\n" +
                    log.joinToString("\n"),
            )
        }
        step("the chips came") {
            k.chipsCome()
            until { look().chip != null }
        }
        step("the composer grew to 3 lines") { k.draft("one\ntwo\nthree") }
        step("the composer grew to 12 lines") { k.draft((1..12).joinToString("\n") { "line $it" }) }
        step("the composer emptied") { k.draft("") }
        step("the buddy came out of its place") { k.buddyIsOut(true) }
        step("the buddy went home") { k.buddyIsOut(false) }
        step("the line came") { k.working(true) }
        step("the line went") { k.idleLongAgo() }
        assertTrue(look().pill, "a reader in the middle has no way back: ${look()}")
        println("STATUS-BAND scrolled up:\n" + log.joinToString("\n"))
    }

    /**
     * F5d (12-06, "margin only while it shows"): at the end the last line sits right above
     * the conversation's bottom while there is no line, and right above the line while it
     * shows; the line coming may move it by the line's height, the line going puts it
     * back. Never cut, never "Back to bottom". RED on 56fdf921: idle, the fixed room left
     * a line's gap under the last line. (Scrolled up, nothing moves: the test above.)
     */
    @Test
    fun `at the end the last line sits right above the line while it shows and right above the end without it`() =
        open(1280, 800) { k ->
            val log = mutableListOf<String>()
            fun step(name: String, shows: Boolean, act: () -> Unit): Rect {
                act()
                settle()
                val l = look()
                log += "$name: $l"
                val all = log.joinToString("\n")
                assertTrue((l.line != null) == shows, "$name: the line is ${if (shows) "missing" else "still drawn"}\n$all")
                val last = l.row(LAST) ?: fail("$name: the last row left the screen\n$all")
                val floor = l.line?.top ?: l.list.bottom
                assertTrue(last.bottom <= floor + SLACK, "$name: the last line is cut (bottom ${last.bottom}, visible to $floor)\n$all")
                assertTrue(
                    floor - last.bottom <= 8f + ROW_SPACING + SLACK,
                    "$name: an empty band of ${floor - last.bottom} px under the last line (bottom ${last.bottom}, floor $floor)\n$all",
                )
                assertTrue(!l.pill, "$name: Back to bottom shows at the end\n$all")
                return last
            }
            val idle = step("idle at the end", shows = false) {}
            val on = step("the line came", shows = true) { k.working(true) }
            val off = step("the line went", shows = false) { k.idleLongAgo() }
            val again = step("the line came again", shows = true) { k.working(true) }
            println("STATUS-BAND line at the end:\n" + log.joinToString("\n"))
            assertTrue(abs(on.top - idle.top) <= STATUS_BAR_HEIGHT.value + SLACK, "the line coming moved the last line more than a line\n$log")
            assertTrue(abs(off.top - idle.top) <= SLACK, "the line going left the last line at ${off.top}, not ${idle.top}\n$log")
            assertTrue(abs(again.top - on.top) <= SLACK, "the line coming again put the last line at ${again.top}, not ${on.top}\n$log")
        }

    @Test
    fun `the line lies over the conversation's bottom edge, one line, not a control`() = open(1280, 800) { k ->
        k.screen { it.copy(spinner = LONG) }
        k.working(true)
        settle()
        val l = look()
        println("STATUS-BAND long line: $l")
        val line = l.line ?: fail("no line while working: $l")
        assertTrue(
            line.top >= l.list.top && line.top < l.list.bottom - SLACK && line.bottom <= l.list.bottom + SLACK,
            "the line is not over the conversation (line ${line.top}..${line.bottom}, conversation ${l.list.top}..${l.list.bottom})",
        )
        assertTrue(abs(line.height - STATUS_BAR_HEIGHT.value) <= SLACK, "the line is ${line.height} px, not one line")
        onNodeWithTag(STATUS_BAR_TAG).assertHasNoClickAction()
        onNodeWithText("detail").assertDoesNotExist()
        onNodeWithText("hide").assertDoesNotExist()
    }

    /**
     * Following is not the same as being at the end: a reader who opens the last block reads
     * it from its head, and has scrolled nothing. Whatever takes height from the conversation
     * then, or gives it back, leaves them their place.
     */
    @Test
    fun `a block opened at the end is read in peace, whatever comes and goes under it`() = open(1280, 800) { k ->
        val said = (1..60).joinToString("\n") { "Thought $it: the offsets first, then the rows." }
        k.page { p -> p.copy(events = p.events.dropLast(1) + TranscriptEvent(seq = 100, kind = "thinking", at = 15_500, text = said) + p.events.last()) }
        fun head(): Float? = onNodeWithText("thinking", useUnmergedTree = true).fetchSemanticsNode().takeIf { it.layoutInfo.isPlaced }?.unclipped?.top
        // Long after anything that is still laying out.
        repeat(LONG_FRAMES) { mainClock.advanceTimeByFrame() }
        val end = look()
        onNodeWithText("thinking", useUnmergedTree = true).performMouseInput { click() }
        repeat(LONG_FRAMES) { mainClock.advanceTimeByFrame() }
        val read = head()
        assertTrue(read != null && read > end.list.top && look().row(LAST) == null, "the block is not open under its head at $read: ${look()}")
        val log = mutableListOf<String>()
        fun step(name: String, act: () -> Unit) {
            act()
            settle()
            settle()
            log += "$name: its head at ${head()}, ${look()}"
            assertTrue(head()?.let { abs(it - read) <= SLACK } == true, "$name: what is being read went from $read to ${head()}\n${log.joinToString("\n")}")
        }
        step("the buddy came out of its place") { k.buddyIsOut(true) }
        step("the buddy went home") { k.buddyIsOut(false) }
        step("a message of twelve lines") { k.draft((1..12).joinToString("\n") { "line $it" }) }
        step("the message is gone") { k.draft("") }
        step("the window 100 px shorter") { k.height.value -= 100f }
        step("the window full height again") { k.height.value += 100f }
        step("the line came") { k.working(true) }
        step("the line went") { k.idleLongAgo() }
        // Closed again they are at the end, and are kept there.
        onNodeWithText("thinking", useUnmergedTree = true).performMouseInput { click() }
        repeat(LONG_FRAMES) { mainClock.advanceTimeByFrame() }
        k.draft("one\ntwo\nthree")
        settle()
        val l = look()
        assertTrue(l.row(LAST)?.let { it.bottom <= l.list.bottom + SLACK } == true, "at the end again, and the last line is cut: $l")
    }

    /** The same while something is still moving under it: a block opens slowly, and its first frames look like the end still. */
    @Test
    fun `a block opened while the buddy's room opens or closes is read from its head`() = open(1280, 800) { k ->
        val said = (1..60).joinToString("\n") { "Thought $it: the offsets first, then the rows." }
        k.page { p -> p.copy(events = p.events.dropLast(1) + TranscriptEvent(seq = 100, kind = "thinking", at = 15_500, text = said) + p.events.last()) }
        fun head(): Float? = onNodeWithText("thinking", useUnmergedTree = true).fetchSemanticsNode().takeIf { it.layoutInfo.isPlaced }?.unclipped?.top
        fun press() = onNodeWithText("thinking", useUnmergedTree = true).performMouseInput { click() }
        repeat(LONG_FRAMES) { mainClock.advanceTimeByFrame() }
        // Right at the beginning of it, and near its end.
        for (frame in listOf(1, 12)) for (out in listOf(true, false)) {
            k.buddyIsOut(out)
            repeat(frame) { mainClock.advanceTimeByFrame() }
            val (from, edge) = head() to look().list.bottom
            press()
            settle()
            settle()
            val (to, l) = head() to look()
            assertTrue(l.row(LAST) == null, "the block is not open: $l")
            val went = "the buddy ${if (out) "comes" else "goes"}, opened in frame $frame: the head of the block went from $from to $to, the end of the conversation from $edge to ${l.list.bottom}"
            assertTrue(from != null && to != null && to >= l.list.top && to < l.list.bottom - SLACK, "$went: it is out of sight")
            // It goes with the end of the conversation and no further. Later on it can be brought up to the top: what has
            // the keyboard is shown as far as there is room by the list itself.
            if (frame == 1) assertTrue(abs(to - from) <= abs(l.list.bottom - edge) + SLACK, went)
            press()
            repeat(LONG_FRAMES) { mainClock.advanceTimeByFrame() }
        }
    }

    @Test
    fun `the buddy's room is the conversation's alone, and the wheel over it still turns that`() = open(1400, 1000) { k ->
        fun box() = onNodeWithTag("composer.box", useUnmergedTree = true).fetchSemanticsNode().unclipped
        fun allows(): List<Float> {
            val at = mutableListOf<Float>()
            fun walk(n: SemanticsNode) {
                if (n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }?.startsWith("Allow") == true && n.layoutInfo.isPlaced) at += n.unclipped.top
                n.children.forEach { walk(it) }
            }
            walk(onRoot(useUnmergedTree = true).fetchSemanticsNode())
            return at
        }
        // What is over the message box keeps its height, a card with buttons and a long message.
        for ((what, cards) in listOf({ k.draft((1..60).joinToString("\n") { "line $it" }) } to 0, { k.draft("") } to 2)) {
            what()
            k.d.requests = cards
            until { allows().size == cards }
            settle()
            val (message, buttons) = box() to allows()
            k.buddyIsOut(true)
            settle()
            assertTrue(box() == message && allows() == buttons, "the message box went from $message to ${box()}, the buttons from $buttons to ${allows()}")
            k.buddyIsOut(false)
            settle()
            settle()
        }
        k.d.requests = 0
        until { allows().isEmpty() }
        settle()
        val before = look()
        k.buddyIsOut(true)
        settle()
        val out = look()
        assertTrue(before.list.bottom - out.list.bottom > 60 && !out.pill && out.row(LAST) != null, "its room did not open under a reader at the end: $before, $out")
        onRoot().performMouseInput {
            moveTo(Offset(out.list.center.x, (before.list.bottom + out.list.bottom) / 2))
            scroll(-4f)
        }
        settle()
        val turned = look()
        assertTrue(turned.pill && turned.first != out.first, "the wheel does nothing there: $out, $turned")
        // It was the reader's own: the next line does not take them back.
        k.page { p -> p.copy(nextOffset = p.nextOffset + 40, events = p.events + TranscriptEvent(seq = 200, kind = "assistant", at = 16_100, text = "One more line.")) }
        settle()
        assertTrue(look().first?.let { it.first == turned.first?.first && abs(it.second.top - turned.first!!.second.top) <= SLACK } == true, "taken back to the end: $turned, ${look()}")
    }

    // ------------------------------------------------------------------ rig

    /**
     * A daemon that answers at once. The suggestions are empty until [chipsOn]: the
     * cue asks once per transcript offset (and a held answer would time out), so chips
     * arrive as they really do, with the next turn boundary ([Ctl.chipsCome]).
     */
    private class Daemon {
        @Volatile var chipsOn = false
        /** How many background agents wait for an answer: asked for again every few seconds. */
        @Volatile var requests = 0

        suspend fun answer(p: String): Pair<HttpStatusCode, String> = when {
            "/agent-requests" in p -> HttpStatusCode.OK to """{"requests":[${(1..requests).joinToString(",") {
                """{"id":"r$it","agentId":"a$it","agentType":"general-purpose","tool":"Bash","command":"${"git log | ".repeat(150)}","askedAt":1699999940000,"expiresAt":1700003600000,"digest":"d$it"}"""
            }}]}"""
            "/suggestions" in p -> HttpStatusCode.OK to if (chipsOn) SUGGESTIONS else """{"suggestions":[]}"""
            "/transcript/index" in p -> HttpStatusCode.OK to INDEX
            "/agents/" in p -> HttpStatusCode.NotFound to NOPE
            "/agents" in p -> HttpStatusCode.OK to """{"agents":[]}"""
            // The tail polled again: nothing new, a long while from now. ⚠ Longer than any test takes: its answer puts back what a test has
            // written into the page itself, and on a busy machine one minute was over in the middle of one.
            "/transcript" in p && ("offset=" in p || "until=" in p) -> { delay(3_600_000); HttpStatusCode.OK to TAIL_QUIET }
            "/transcript" in p -> HttpStatusCode.OK to PAGE
            "/screen" in p && "hash=" in p -> { delay(60_000); HttpStatusCode.OK to """{"unchanged":true,"hash":"h1"}""" }
            "/screen" in p -> HttpStatusCode.OK to SCREEN
            "/graph" in p -> HttpStatusCode.OK to """{"name":"s1","cursor":{"size":10,"agentBytes":0}}"""
            "/overview" in p -> HttpStatusCode.OK to """{"name":"s1"}"""
            else -> HttpStatusCode.NotFound to NOPE
        }
    }

    /** The test's hands: the session's state, the composer, the window, the line's clock. */
    private class Ctl(val c: SessionController, val store: AppStore, val d: Daemon) {
        val height = mutableStateOf(0f)
        @Volatile var now: Long = 1_700_000_000_000L

        fun page(edit: (TranscriptPage) -> TranscriptPage) {
            val f = c.flow<TranscriptPage?>("_page")
            f.value = edit(checkNotNull(f.value))
        }

        fun screen(edit: (Screen) -> Screen) {
            val f = c.flow<Screen?>("_screen")
            f.value = edit(checkNotNull(f.value))
        }

        fun working(on: Boolean) = page { it.copy(state = if (on) "running" else "idle") }

        /** A turn ends with suggestions: the transcript moves on while idle, and the cue asks. */
        fun chipsCome() {
            d.chipsOn = true
            page { it.copy(nextOffset = it.nextOffset + 1, state = "idle") }
        }

        fun draft(text: String) = store.drafts.set(DraftBook.sessionKey("s1"), text)

        /** The conversation ends higher while the buddy is on the edge of the message box (BuddyRoom). */
        fun buddyIsOut(out: Boolean) {
            val picture = BuddySheet(size = 32, palette = mapOf("a" to "#445566"), frames = listOf(List(32) { "a".repeat(32) }), clips = mapOf("now" to listOf(listOf(0.0, 500.0))))
            store.buddy.flow<BuddyState>("_state").value = BuddyState(available = true, sheet = picture)
            // In the air to there, or from there: its room opens and closes meanwhile.
            store.buddyWalk.flow<BuddyOut?>("_out").value = BuddyOut(BuddySpot(0f, 0f), BuddyClips.NOW, on = BuddyGround.AIR)
            store.buddyWalk.flow<Boolean>("_room").value = out
        }

        /** The run ended longer ago than the line lingers. */
        fun idleLongAgo() {
            now += WorkSummary.LINGER_MS + 1_000L
            working(false)
        }
    }

    /** One read of the whole tree. */
    private class Look(
        val list: Rect,
        val rows: List<Pair<String, Rect>>,
        val line: Rect?,
        val chip: Rect?,
        val pill: Boolean,
    ) {
        fun row(id: String): Rect? = rows.firstOrNull { it.first == id }?.second

        /** The topmost row on screen: what the reader is reading. */
        val first: Pair<String, Rect>?
            get() = rows.filter { (_, b) -> b.bottom > list.top && b.top < list.bottom }.minByOrNull { it.second.top }

        override fun toString(): String =
            "list ${list.top}..${list.bottom}  line ${line?.let { "${it.top}..${it.bottom}" } ?: "-"}  " +
                "chip ${chip?.top ?: "-"}  last ${row(LAST)?.let { "${it.top}..${it.bottom}" } ?: "-"}  " +
                "first ${first?.let { "${it.first} @ ${it.second.top}" } ?: "-"}  pill $pill"
    }

    /** Where a node really is, not clipped by its parents. */
    private val SemanticsNode.unclipped: Rect
        get() = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

    private fun ComposeUiTest.look(): Look {
        var list: Rect? = null
        var line: Rect? = null
        var chip: Rect? = null
        var pill = false
        val rows = mutableListOf<Pair<String, Rect>>()
        fun walk(n: SemanticsNode) {
            val tag = n.config.getOrNull(SemanticsProperties.TestTag)
            if (tag == SESSION_CONVERSATION_TAG) list = n.unclipped
            if (tag == STATUS_BAR_TAG) line = n.unclipped
            val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
            // Placed rows only: a row the list composed ahead of a scroll is not on screen.
            if (text != null && text.startsWith(ROW_HEAD) && n.layoutInfo.isPlaced) rows += text.substringBefore('.') to n.unclipped
            if (text == CHIP) {
                var c: SemanticsNode? = n
                while (c != null && !c.config.contains(SemanticsActions.OnClick)) c = c.parent
                chip = (c ?: n).unclipped
            }
            if (text == BACK_TO_BOTTOM) pill = true
            n.children.forEach { walk(it) }
        }
        walk(onRoot(useUnmergedTree = true).fetchSemanticsNode())
        return Look(checkNotNull(list) { "no conversation on screen" }, rows, line, chip, pill)
    }

    /**
     * Steps frames until [cond] holds. NOT `waitUntil`: with the clock held, it hung in
     * `Object.wait()` with no timeout once its condition read the semantics tree (twice),
     * so this is a plain frame loop with a short real pause for the mock daemon's threads.
     */
    private fun ComposeUiTest.until(cond: () -> Boolean) {
        repeat(WAIT_FRAMES) {
            mainClock.advanceTimeByFrame()
            if (cond()) return
            Thread.sleep(10)
        }
        fail("gave up after $WAIT_FRAMES frames: ${look()}")
    }

    private fun ComposeUiTest.settle() = repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }

    /** The reader's own wheel over the conversation: negative is up. */
    private fun ComposeUiTest.wheel(clicks: Float) {
        onNodeWithTag(SESSION_CONVERSATION_TAG).performMouseInput {
            moveTo(center)
            scroll(clicks)
        }
        settle()
    }

    /** Wheels up until the end is off screen and the way back shows: reading the middle. */
    private fun ComposeUiTest.toMiddle() {
        repeat(12) {
            val l = look()
            if (l.row(LAST) == null && l.pill) return
            wheel(-4f)
        }
        fail("could not scroll away from the end: ${look()}")
    }

    private fun open(width: Int, height: Int, body: ComposeUiTest.(Ctl) -> Unit) {
        val dir = Files.createTempDirectory("huginn-status-band").toFile()
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val d = Daemon()
        try {
            val store = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), storeScope)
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
            // The chips are fetched through the STORE's client (SessionView's SuggestionCue),
            // which is built from settings with no daemon in them: every fetch failed in
            // silence and no chip ever came. The store talks to the same mock daemon.
            store.replace("client", client)
            val presence = Presence().apply { setVisible(true) }
            val c = SessionController(
                client, "s1", presence, PaneLeaseHolder(client, scope),
                SessionMetaSaver(scope, { _, _, _ -> SessionMeta() }), scope,
                sessions = store.sessions,
            )
            val k = Ctl(c, store, d)
            k.height.value = height.toFloat()
            runSkikoComposeUiTest(Size(width.toFloat(), height.toFloat()), Density(1f)) {
                mainClock.autoAdvance = false
                setContent {
                    HuginnTheme(darkTheme = true, rowMetrics = DesktopRowMetrics, monoStyle = MonoStyleDesktop, rootSurface = true) {
                        CompositionLocalProvider(
                            LocalTranscriptMetrics provides TranscriptMetrics(
                                userBubbleFraction = 1f, userBubbleMaxWidth = 640.dp, rowSpacing = ROW_SPACING.dp, rowPadding = 4.dp,
                            ),
                            LocalWorkClock provides { k.now },
                        ) {
                            Box(Modifier.fillMaxWidth().height(k.height.value.dp)) {
                                SessionView(store, "s1", newController = { c })
                            }
                        }
                    }
                }
                until { c.page.value != null && c.screen.value != null && look().row(LAST) != null }
                settle()
                body(k)
            }
        } finally {
            scope.cancel()
            storeScope.cancel()
            dir.deleteRecursively()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> AppStore.seed(field: String, value: T) {
        val f = AppStore::class.java.getDeclaredField(field).apply { isAccessible = true }
        (f.get(this) as MutableStateFlow<T>).value = value
    }

    private fun AppStore.replace(field: String, value: Any) {
        AppStore::class.java.getDeclaredField(field).apply { isAccessible = true }.set(this, value)
    }

    private companion object {
        const val BASE = "http://appd.test"
        const val WAIT_FRAMES = 600
        const val SETTLE_FRAMES = 40
        /** More than three seconds of them. */
        const val LONG_FRAMES = 200
        const val SLACK = 0.5f
        /** The gap between rows, as the rig's metrics set it. */
        const val ROW_SPACING = 6f
        const val ROW_HEAD = "Message "
        const val LAST = "Message 39"
        const val CHIP = "Run the parser tests"
        const val NOPE = """{"error":"nope"}"""
        const val LONG = "Waiting for 24 background agents to finish and then for every one of them to write its " +
            "report, which is far more than one line of this window can hold at any width"
        const val FILLER = "The parser keeps the offsets it was given and walks the records in order, " +
            "so a page that lands above never renumbers the rows below it."

        fun event(i: Int): String =
            """{"seq":${i + 1},"kind":"${if (i % 2 == 0) "user" else "assistant"}","at":${i * 400},"text":"$ROW_HEAD$i. $FILLER"}"""

        val PAGE = """{"events":[${(0 until 40).joinToString(",") { event(it) }}],"nextOffset":16000,"windowStart":0,""" +
            """"title":"Fixing the parser","claudeSessionId":"cs-1","state":"idle","lastActivityTs":1700000000,""" +
            """"model":"claude-opus-4-5","effort":"high","gitBranch":"main"}"""
        const val TAIL_QUIET = """{"events":[],"nextOffset":16000,"windowStart":0,"claudeSessionId":"cs-1"}"""
        val INDEX = """{"messages":[${(0 until 40 step 2).joinToString(",") { """{"at":${it * 400},"ts":1,"text":"ask $it"}""" }}],""" +
            """"size":16000,"claudeSessionId":"cs-1"}"""
        val SUGGESTIONS = """{"suggestions":["$CHIP","Commit the change"],"forSize":16000}"""
        const val SCREEN = """{"hash":"h1","lines":["$ "],"contextPercent":42,"liveModel":"claude-opus-4-5","liveMode":"default",""" +
            """"fast":{"on":false,"available":true},"width":120,"height":40}"""
    }
}

@Suppress("UNCHECKED_CAST")
private fun <T> Any.flow(field: String): MutableStateFlow<T> =
    javaClass.getDeclaredField(field).apply { isAccessible = true }.get(this) as MutableStateFlow<T>
