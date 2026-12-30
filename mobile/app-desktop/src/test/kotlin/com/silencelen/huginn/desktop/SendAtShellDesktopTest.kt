package com.silencelen.huginn.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.desktop.ui.SessionView
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.TranscriptMetrics
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.SkikoComposeUiTest

/**
 * The box under a session is there on every tab. Where only a shell is left in the pane the server refuses a text with its
 * Enter: on the Screen tab, where the person sees that shell, it goes there all the same; anywhere else, and while the tab
 * still shows Claude Code's own prompt, it was a message for Claude, and stays in the box.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class SendAtShellDesktopTest {
    private val whole = """{"text":"ls -la","keys":["Enter"]}"""
    private val alone = """{"text":"ls -la"}"""
    private val enter = """{"keys":["Enter"]}"""

    /** What the pane shows once Claude Code has ended, and what it showed before that. */
    private val atShell = listOf("❯ Reply with exactly: pong", "● pong", "", "$")
    private val atClaude = listOf("● pong", "─".repeat(40), "\u001b[39m❯\u00a0", "─".repeat(40), "  ? for shortcuts")

    /** The pane with its cursor, which is in Claude Code's box, or else behind the shell's prompt. */
    private fun pane(lines: List<String>): Screen {
        val box = lines.indexOfFirst { "❯\u00a0" in it }
        return Screen(lines = lines, cursorX = if (box >= 0) 2 else lines.last().length + 1, cursorY = if (box >= 0) box else lines.lastIndex)
    }

    /**
     * A server whose session has only a shell left.
     *
     * @param enterFails the Enter that comes alone finds the pane gone
     * @param shows what has reached the Screen tab when Send is pressed; null: nothing yet
     * @param then what it shows by the time the server refuses
     * @param textLost the text that comes alone is typed, and its sender never hears so
     * @param trip how long each request is on its way, there and back
     */
    private inner class Rig(
        private val enterFails: Boolean = false, val shows: List<String>? = atShell, private val then: List<String>? = null,
        private val textLost: Boolean = false, private val trip: Long = 0,
    ) : AutoCloseable {
        val asked = CopyOnWriteArrayList<String>()
        /** What the shell has run. */
        val ran = CopyOnWriteArrayList<String>()
        @Volatile private var prompt = ""
        private val pane = MutableStateFlow(shows)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
            transport = mockTransport { r ->
                if (r.url.encodedPath.endsWith("/screen")) {
                    // What the app has not got yet, and else nothing until the pane changes. (A 404 would say that the session has ended.)
                    val known = r.url.parameters["hash"]
                    val shown = pane.filterNotNull().first { "${it.size}" != known }
                    // Whoever only looks at it finds what stands at the prompt, too.
                    val lines = if (known == null && prompt.isNotEmpty()) shown.dropLast(1) + "${shown.last()} $prompt" else shown
                    val at = pane(lines)
                    return@mockTransport respond(
                        """{"hash":"${lines.size}","width":80,"height":24,"cursorX":${at.cursorX},"cursorY":${at.cursorY},"lines":${JsonArray(lines.map(::JsonPrimitive))}}""", HttpStatusCode.OK,
                    )
                }
                if (!r.url.encodedPath.endsWith("/keys")) return@mockTransport respond("""{"error":"nope"}""", HttpStatusCode.NotFound)
                val body = r.body.toByteArray().decodeToString().also { asked += it }
                delay(trip / 2)
                val text = Regex("\"text\":\"([^\"]*)\"").find(body)?.groupValues?.get(1)
                if (text != null && "Enter" !in body) prompt += text
                if (text == null && !enterFails) { ran += prompt; prompt = "" }
                delay(trip / 2)
                when {
                    "\"text\"" in body && "Enter" in body -> {
                        if (then != null) { pane.value = then; while (shown()?.lines != then) delay(5) }
                        respond("""{"error":"claude is not running in this session","reason":"shell"}""", HttpStatusCode.Conflict)
                    }
                    textLost && "\"text\"" in body -> throw IOException("connection reset")
                    enterFails && "\"text\"" !in body -> respond("""{"error":"tmux: no such pane"}""", HttpStatusCode.InternalServerError)
                    else -> respond("""{"ok":true,"delivered":true}""", HttpStatusCode.OK)
                }
            },
        )
        val c = SessionController(
            client, "build", Presence().apply { setVisible(true) }, PaneLeaseHolder(client, scope),
            SessionMetaSaver(scope, { _, _, _ -> SessionMeta() }), scope,
            sessions = MutableStateFlow(listOf(Session(name = "build", state = null))),
        )
        fun shown(): Screen? = c.screen.value
        override fun close() = scope.cancel()
    }

    @Test
    fun `from the Screen tab the text goes alone and then its Enter`() = Rig().use { rig ->
        assertTrue(runBlocking { rig.c.sendLineNow("ls -la", seen = pane(atShell)) })
        assertEquals(listOf(whole, alone, enter), rig.asked)
        assertEquals(null, rig.c.screenError.value)
    }

    @Test
    fun `anywhere else it is refused, and what carries more than what was typed is meant for Claude`() = Rig().use { rig ->
        assertFalse(runBlocking { rig.c.sendLineNow("ls -la") })
        assertEquals(listOf(whole), rig.asked)
        assertEquals("claude is not running in this session", rig.c.screenError.value)
        rig.asked.clear()
        assertFalse(runBlocking { rig.c.sendLineNow("ls -la", scratchpadId = "p1", seen = pane(atShell)) })
        assertFalse(runBlocking { rig.c.sendLineNow("!ls", shell = true, seen = pane(atShell)) })
        assertEquals(2, rig.asked.size, "${rig.asked}")
    }

    /** A paste, dictation, a text expander and fast fingers are all faster than a frame. */
    @Test
    fun `Enter sends what stands in the box, also what has not been drawn yet, and what follows at once is a message of its own`() {
        val keys = java.awt.Canvas()
        val (asked, left) = fromTheBox(SessionTab.CONVERSATION, Rig(trip = 1500), "the word finish", typed = { line ->
            fun key(key: Key, letter: Char? = null, shift: Boolean = false) {
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, isShiftPressed = shift))
                letter?.let { scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = it.code, nativeEvent = java.awt.event.KeyEvent(keys, java.awt.event.KeyEvent.KEY_TYPED, 0, 0, 0, it))) }
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
            }
            runOnUiThread { line.forEach { key(Key.A, it) }; key(Key.Enter); key(Key.Enter); "next".forEach { key(Key.A, it) }; key(Key.Enter, shift = true); key(Key.A, 'x') }
        })
        assertEquals(1, asked.count { "the word finish" in it }, "$asked")
        assertTrue(asked.none { "next" in it }, "$asked")
        // This stand-in refuses it, so it comes back: before what was typed since, and not in its place.
        assertEquals("the word finish\n\nnext\nx", left)
    }

    /** It stands at the prompt: back in the box, the next Send would put it there twice. */
    @Test
    fun `an Enter that fails leaves the text at the prompt, and says so`() = Rig(enterFails = true).use { rig ->
        assertTrue(runBlocking { rig.c.sendLineNow("ls -la", seen = pane(atShell)) }, "the box would take it back")
        assertEquals(listOf(whole, alone, enter), rig.asked)
        // On the line over the box, which stays until it is read: the next look at the pane takes the other one away.
        assertEquals("The text is at the shell's prompt, but its Enter failed: “ls -la” (tmux: no such pane)", rig.c.draftNotice.value)
        assertEquals(null, rig.c.screenError.value)
    }

    /** What the box itself does, typed into and sent with the Enter key, on each tab. [lines]: one sent after the other, without a wait. */
    private fun fromTheBox(tab: SessionTab, with: Rig = Rig(), vararg lines: String = arrayOf("ls -la"), typed: (SkikoComposeUiTest.(String) -> Unit)? = null): Pair<List<String>, String> {
        val dir = Files.createTempDirectory("huginn-send-at-shell").toFile()
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var left = ""
        return try {
            with.use { rig ->
                val store = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), storeScope)
                rig.c.openTab(tab)
                runSkikoComposeUiTest(Size(900f, 700f), Density(1f)) {
                    // The full view animates every frame: never waitForIdle, step by hand.
                    mainClock.autoAdvance = false
                    fun frames(n: Int = 12) = repeat(n) { mainClock.advanceTimeByFrame() }
                    setContent {
                        HuginnTheme(darkTheme = true, rowMetrics = DesktopRowMetrics, monoStyle = MonoStyleDesktop, rootSurface = true) {
                            CompositionLocalProvider(
                                LocalTranscriptMetrics provides TranscriptMetrics(userBubbleFraction = 1f, userBubbleMaxWidth = 640.dp, rowSpacing = 6.dp, rowPadding = 4.dp),
                            ) { SessionView(store, "build", newController = { rig.c }) }
                        }
                    }
                    frames()
                    val there = System.currentTimeMillis() + 10_000
                    while (System.currentTimeMillis() < there && rig.shown()?.lines != rig.shows) { frames(2); Thread.sleep(20) }
                    assertEquals(rig.shows, rig.shown()?.lines, "what the Screen tab shows at the press")
                    val box = onNode(hasSetTextAction())
                    box.performClick()
                    for (line in lines) {
                        if (typed != null) { frames(); typed(line); frames(); continue }
                        box.performTextInput(line)
                        frames()
                        box.performKeyInput { pressKey(Key.Enter) }
                        frames()
                    }
                    val until = System.currentTimeMillis() + 5_000
                    fun back() = store.drafts.drafts.value.values.any { if (typed == null) it.isNotEmpty() else lines.first() in it }
                    fun over() = if (typed != null) back() else rig.ran.size >= lines.size || back() || (lines.size == 1 && rig.c.draftNotice.value != null)
                    while (System.currentTimeMillis() < until && !(rig.asked.isNotEmpty() && over())) { frames(2); Thread.sleep(20) }
                    frames()
                    left = store.drafts.drafts.value.values.joinToString("|")
                }
                rig.asked.toList() to left
            }
        } finally {
            storeScope.cancel(); dir.deleteRecursively()
        }
    }

    @Test
    fun `the box knows on which tab it was sent`() {
        assertEquals(listOf(whole, alone, enter) to "", fromTheBox(SessionTab.SCREEN))
        assertEquals(listOf(whole) to "ls -la", fromTheBox(SessionTab.CONVERSATION))
    }

    /** Claude Code can end in the moment of the press: what was typed under its prompt is not for the shell that it leaves. */
    @Test
    fun `the box knows what the Screen tab showed when it was sent`() {
        val goes = listOf(whole, alone, enter) to ""
        val stays = listOf(whole) to "ls -la"
        assertEquals(goes, fromTheBox(SessionTab.SCREEN, Rig(shows = listOf("~/build", "❯"))), "a shell that has the same mark")
        assertEquals(stays, fromTheBox(SessionTab.SCREEN, Rig(shows = atClaude)), "Claude Code's own prompt")
        assertEquals(stays, fromTheBox(SessionTab.SCREEN, Rig(shows = atClaude, then = atShell)), "the shell came after the press")
        assertEquals(stays, fromTheBox(SessionTab.SCREEN, Rig(shows = null)), "nothing had come yet")
    }

    /** The second one is sent while the first is still under way: its text must not come between that one's text and its Enter. */
    @Test
    fun `two lines sent one after the other are two commands`() {
        val rig = Rig(trip = 200)
        val (asked, left) = fromTheBox(SessionTab.SCREEN, rig, "rm -r build", "ls")
        assertEquals(listOf("rm -r build", "ls"), rig.ran, "$asked")
        assertEquals("", left)
    }

    /** It may stand at the prompt: back in the box, the next Send would put it there twice. */
    @Test
    fun `a text whose answer is lost is not put back into the box`() {
        val rig = Rig(textLost = true)
        assertEquals(listOf(whole, alone) to "", fromTheBox(SessionTab.SCREEN, rig))
        assertEquals("The text may be at the shell's prompt already: “ls -la” (connection reset)", rig.c.draftNotice.value)
    }

    /** Behind that text it would be part of the same command. Its own text is in no danger to be there, and comes back. */
    @Test
    fun `a line behind one that may stand at the prompt is not typed, and comes back`() {
        // Long enough that the second line is sent while the first is still on its way, on a busy machine too.
        val rig = Rig(textLost = true, trip = 1_200)
        val (asked, left) = fromTheBox(SessionTab.SCREEN, rig, "rm -r build", "ls")
        assertEquals(listOf("""{"text":"rm -r build","keys":["Enter"]}""", """{"text":"rm -r build"}"""), asked)
        assertEquals("ls", left)
        assertEquals(emptyList(), rig.ran)
        assertEquals("The text may be at the shell's prompt already: “rm -r build” (connection reset)", rig.c.draftNotice.value, "what became of the first is said, too")
    }

    /** Sent a moment after that one failed, before anybody can have read so, it would be part of the same command as well. */
    @Test
    fun `nor is one that is sent when that has failed already`() = Rig(textLost = true).use { rig ->
        assertTrue(runBlocking { rig.c.sendLineNow("rm -r build", seen = pane(atShell)) })
        assertFalse(runBlocking { rig.c.sendLineNow("ls", seen = pane(atShell)) }, "it is typed, or the box does not get it back")
        assertEquals("Not sent: the line before it may still be at the shell's prompt.", rig.c.screenError.value)
        assertEquals(3 to 0, rig.asked.size to rig.ran.size, "${rig.asked}")
    }
}
