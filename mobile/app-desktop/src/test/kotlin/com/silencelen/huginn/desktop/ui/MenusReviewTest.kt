package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.core.CoreBoot
import com.silencelen.huginn.desktop.core.CoreGate
import com.sun.net.httpserver.HttpServer
import java.awt.event.KeyEvent as AwtKeyEvent
import java.net.InetSocketAddress
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ReadableByteChannel
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** The menus and Ctrl+K in the app's whole window, with a server behind it whose sessions come and go: which session is it that something is done to? */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class MenusReviewTest {
    /** One session of the server's. [since] is when it began: another one of the same name began at another time. */
    private class Row(val name: String, val since: Long = 1, val state: String = "idle", val more: String = "")

    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var sessions = listOf(Row("orchard"), Row("meadow"))
    /** What is asked of a session is answered with this no, a moment later. */
    @Volatile private var says: String? = null
    private lateinit var keys: WindowKeys
    private lateinit var gate: MutableStateFlow<CoreGate>
    private val nowhere = java.awt.Canvas()

    private fun inApp(view: View = View.SESSIONS, size: Size = Size(1300f, 800f), test: WindowRig.() -> Unit) {
        asked.clear()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); val hands = Executors.newCachedThreadPool()
        server.executor = hands
        server.createContext("/") { x ->
            val body = x.requestBody.readBytes().decodeToString(); val what = "${x.requestMethod} ${x.requestURI.path.removePrefix("/appd")}"
            if (x.requestMethod != "GET") asked += "$what $body"
            val now = sessions
            val no = says?.takeIf { x.requestMethod == "POST" && "/v1/sessions/" in what }
            if (no != null) Thread.sleep(80)
            val held = when {
                what == "GET /v1/chats" -> """{"chats":[]}"""
                what == "GET /v1/archive" -> """{"archives":[]}"""
                what == "GET /v1/sessions" -> """{"sessions":[${now.joinToString { """{"name":"${it.name}","addressable":true,"createdAt":${it.since},"state":"${it.state}","windows":1,"cols":80,"rows":24${it.more}}""" }}]}"""
                now.any { what == "GET /v1/sessions/${it.name}/transcript" } -> """{"events":[]}"""
                now.any { what == "DELETE /v1/sessions/${it.name}" } -> { sessions = now.filter { "DELETE /v1/sessions/${it.name}" != what }; """{"ok":true}""" }
                now.any { what.startsWith("POST /v1/sessions/${it.name}/") } -> """{"ok":true}"""
                else -> null
            }
            val (code, answer) = if (no != null) 409 to """{"error":"$no"}""" else if (held != null) 200 to held else 404 to """{"error":"no such session"}"""
            runCatching { x.responseHeaders.add("Content-Type", "application/json"); x.sendResponseHeaders(code, answer.length.toLong()); x.responseBody.use { it.write(answer.toByteArray()) } }
        }
        server.start()
        val dir = Files.createTempDirectory("core"); val core = asCore(dir.resolve("s"), server.address.port, hands)
        try {
            inWindow(size, settings = """{"setupDone":true,"localOfferSeen":true}""", link = CoreBoot.Outcome.ViaCore(dir.resolve("s"), "9.9.9", "http://127.0.0.1"), content = { store ->
                AppWindow(store, androidx.compose.runtime.remember {
                    fun of(field: String) = store.coreDevice.javaClass.getDeclaredField(field).apply { isAccessible = true }
                    of("job").set(store.coreDevice, Job())
                    @Suppress("UNCHECKED_CAST")
                    gate = of("_gate").get(store.coreDevice) as MutableStateFlow<CoreGate>
                    gate.value = CoreGate.READY
                    WindowKeys(store, store.scope) { size.width }.also { keys = it }
                })
            }) {
                store.openView(view); news(); frames()
                test()
            }
        } finally { core.close(); server.stop(0); hands.shutdownNow(); dir.toFile().deleteRecursively() }
    }

    private fun asCore(at: Path, port: Int, hands: ExecutorService): ServerSocketChannel {
        val door = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(at))
        fun flows(from: ReadableByteChannel, to: SocketChannel) = runCatching {
            val some = ByteBuffer.allocate(8192)
            while (from.read(some) >= 0) { some.flip(); while (some.hasRemaining()) to.write(some); some.clear() }
        }.also { runCatching { to.shutdownOutput() } }
        hands.execute { runCatching { while (true) {
            val here = door.accept(); val there = SocketChannel.open(InetSocketAddress("127.0.0.1", port))
            hands.execute { flows(here, there) }; hands.execute { flows(there, here); here.close(); there.close() }
        } } }
        return door
    }

    /** The list as the server has it by now. */
    private fun WindowRig.news() { runBlocking { store.refreshSessions() }; frames(8) }
    private fun WindowRig.goes(e: KeyEvent) { if (!keys.first(e) && !test.scene.sendKeyEvent(e)) keys.then(e) }
    private fun WindowRig.key(key: Key, letter: Char? = null, ctrl: Boolean = false, drawn: Int = 6) {
        test.runOnUiThread {
            goes(KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl))
            if (letter != null) goes(KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = letter.code, nativeEvent = AwtKeyEvent(nowhere, AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, letter)))
            goes(KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl))
        }
        if (drawn > 0) frames(drawn)
    }
    private fun WindowRig.says(words: String) = words.forEach { key(Key(AwtKeyEvent.getExtendedKeyCodeForChar(it.code)), it, drawn = 1) }
    private fun WindowRig.finds(words: String) { key(Key.K, ctrl = true); says(words); frames(6) }
    private fun WindowRig.screen() = test.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().joinToString(" | ") { it.config[SemanticsProperties.Text].joinToString("") }.take(900)
    private fun WindowRig.inDialog(word: String) = test.onAllNodes(hasText(word) and hasClickAction() and hasAnyAncestor(isDialog()))
    private fun WindowRig.question() = test.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()
    private fun WindowRig.presses(what: SemanticsMatcher) { test.onAllNodes(what).onFirst().performMouseInput { click() }; frames(8) }
    private fun WindowRig.inMenu(word: String) = presses(hasText(word) and hasClickAction() and hasAnyAncestor(isPopup()))
    private fun WindowRig.menuOf(name: String) {
        test.onAllNodes(hasText(name)).onFirst().performMouseInput { moveTo(center) }; frames(4)
        presses(hasContentDescription("Actions for $name"))
    }
    /** What was asked of the server about sessions, once it has had the time to come. */
    private fun WindowRig.did(): List<String> { repeat(20) { frames(2); Thread.sleep(10) }; return asked.filter { "/v1/sessions/" in it }.map { it.substringBefore(" {").trim() } }
    private fun WindowRig.has() = test.onAllNodes(isFocused()).fetchSemanticsNodes().map { n ->
        n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: n.config.getOrNull(SemanticsProperties.EditableText)?.text?.let { "field \"$it\"" } ?: n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text ?: "something" }.lastOrNull()

    // ------------------------------------------------------------ which one is it

    @Test
    fun `the question about a session is not answered for another one of the same name`() = inApp {
        menuOf("orchard"); inMenu("Kill session")
        assertTrue(question(), screen())
        // It ends by itself, and somebody begins another one that is called the same.
        sessions = listOf(Row("orchard", since = 2, state = "running"), Row("meadow")); news()
        if (question()) presses(hasText("Kill session") and hasClickAction() and hasAnyAncestor(isDialog()))
        assertEquals(emptyList(), did(), "the new orchard, about which nobody was asked")
    }

    @Test
    fun `a line of Ctrl K is not taken for another session of the same name`() = inApp {
        finds("interrupt orchard")
        sessions = listOf(Row("orchard", since = 2, state = "running"), Row("meadow")); news()
        key(Key.Enter)
        assertEquals(emptyList(), did(), "the new orchard is interrupted at its work")
    }

    @Test
    fun `the menu over a conversation is about that conversation, whatever comes there while it is open`() = inApp {
        test.runOnUiThread { store.openSession("orchard") }; frames(20)
        presses(hasContentDescription("More for this session"))
        // A notification is clicked, or a link from outside: the window shows another one.
        test.runOnUiThread { store.openSession("meadow") }; frames(20)
        val open = test.onAllNodes(hasText("Interrupt (Esc)") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        if (open) inMenu("Interrupt (Esc)")
        assertEquals(emptyList(), did(), "opened over orchard")
    }

    // ------------------------------------------------------------ typed fast

    @Test
    fun `a verb alone does nothing at once to a session that is behind another page`() = inApp {
        test.runOnUiThread { store.openSession("orchard"); store.openView(View.STATUS) }; frames(20)
        finds("stop"); key(Key.Enter)
        assertEquals(emptyList(), did(), "the page is Status")
    }

    @Test
    fun `Enter pressed twice after a verb that ends something ends nothing and sends nothing`() {
        for (drawn in listOf(0, 1, 3, 12)) inApp {
            test.runOnUiThread { store.openSession("orchard") }; frames(20)
            store.drafts.set("sess:orchard", "Not finished yet"); frames(10)
            finds("kill orchard"); key(Key.Enter, drawn = drawn); key(Key.Enter); key(Key.Enter)
            assertEquals(emptyList(), did(), "with $drawn drawings between the two: ${screen()}")
            assertEquals("Not finished yet", store.drafts["sess:orchard"], "with $drawn drawings between")
        }
    }

    // ------------------------------------------------------------ the server goes away

    @Test
    fun `a question goes with the page it was asked on`() = inApp {
        menuOf("orchard"); inMenu("Kill session"); assertTrue(question(), screen())
        test.runOnUiThread { gate.value = CoreGate.entries.first { it != CoreGate.READY } }; frames(20)
        assertTrue(!question(), "it stands over the page that says the server does not answer")
        test.runOnUiThread { gate.value = CoreGate.READY }; frames(20)
        assertTrue(!question(), "minutes later it is there again: ${screen()}")
    }

    @Test
    fun `Ctrl K over the page without a server asks nothing that only shows once the server is back`() = inApp {
        test.runOnUiThread { gate.value = CoreGate.entries.first { it != CoreGate.READY } }; frames(20)
        finds("kill orchard"); key(Key.Enter); frames(20)
        val then = question()
        test.runOnUiThread { gate.value = CoreGate.READY }; frames(20)
        assertEquals(then, question(), "asked then: $then, and now: ${screen()}")
    }

    @Test
    fun `an open Ctrl K does not cover the page that says the server is gone`() = inApp {
        finds("orch")
        test.runOnUiThread { gate.value = CoreGate.entries.first { it != CoreGate.READY } }; frames(20)
        assertEquals(false, keys.palette.value)
    }

    // ------------------------------------------------------------ back to where one was

    @Test
    fun `from the row to the verb and back by the keyboard alone`() = inApp {
        test.onAllNodes(hasText("orchard")).onFirst().performMouseInput { click() }; frames(20)
        val row = generateSequence { key(Key.Tab); has() }.take(40).firstOrNull { it == "orchard" || it?.startsWith("orchard") == true }
        assertEquals("orchard", row?.take(7), screen())
        key(Key.DirectionRight); assertEquals("Actions for orchard", has())
        key(Key.Enter); key(Key.MoveEnd); assertEquals("Kill session", has())
        key(Key.Enter); assertTrue(question(), screen())
        key(Key.Escape); assertTrue(!question())
        assertEquals("Actions for orchard", has(), "after the question")
        key(Key.DirectionLeft); assertEquals("orchard", has()?.take(7))
        key(Key.DirectionDown); assertEquals("meadow", has()?.take(6))
        key(Key.F10); assertEquals(emptyList(), did())
    }

    /** The palette goes as soon as a line is taken. What it has asked for may not go with it. */
    @Test
    fun `what the server says to a verb of Ctrl K is told, as it is from the row's menu`() {
        val runtime = ""","runtime":{"stale":true}"""
        for ((words, verb) in listOf("interrupt orchard" to "Interrupt (Esc)", "compact orchard" to "Compact context", "restart orchard" to "Restart to pick up updates")) for (by in listOf("menu", "Ctrl K")) inApp {
            sessions = listOf(Row("orchard", state = "running", more = runtime), Row("meadow")); news()
            says = "it is a plain shell"
            try {
                if (by == "menu") { menuOf("orchard"); inMenu(verb) } else { finds(words); key(Key.Enter) }
                val end = System.nanoTime() + 3_000_000_000
                while (store.error.value == null && System.nanoTime() < end) { frames(2); Thread.sleep(5) }
                assertTrue("plain shell" in store.error.value.orEmpty(), "$verb by $by: the server refused, and the window says ${store.error.value}; it was asked $asked")
            } finally { says = null }
        }
    }

    @Test
    fun `when the session of the row with the keyboard is ended the next row has it`() = inApp {
        sessions = listOf(Row("almond"), Row("orchard"), Row("meadow")); news()
        test.onAllNodes(hasText("almond")).onFirst().performMouseInput { click() }; frames(20)
        generateSequence { key(Key.Tab); has() }.take(40).firstOrNull { it?.startsWith("almond") == true }
        key(Key.DirectionDown); key(Key.DirectionRight); assertEquals("Actions for orchard", has())
        key(Key.Enter); key(Key.MoveEnd); key(Key.Enter)
        generateSequence { key(Key.Tab); has() }.take(6).first { it == "Kill session" }
        key(Key.Enter); assertEquals(listOf("DELETE /v1/sessions/orchard"), did()); news(); frames(20)
        assertTrue(has().let { it != null && (it.startsWith("meadow") || it.startsWith("almond")) }, "the keyboard: ${has()}")
    }

    @Test
    fun `after Open in a row's menu the message box has the keys, and after Escape whatever had them`() = inApp {
        test.runOnUiThread { store.openSession("meadow") }; frames(30)
        says("water"); assertEquals("water", store.drafts["sess:meadow"], "${has()}")
        menuOf("orchard"); key(Key.Escape); says(" the pears")
        assertEquals("water the pears", store.drafts["sess:meadow"], "a look into another row's menu, and on with the message; ${has()}")
        // By the keyboard: right, Enter, Enter on Open.
        test.onAllNodes(hasText("orchard")).onFirst().performMouseInput { click() }; frames(20)
        generateSequence { key(Key.Tab); has() }.take(40).firstOrNull { it?.startsWith("orchard") == true }
        key(Key.DirectionRight); key(Key.Enter); assertEquals("Open", has())
        key(Key.Enter); frames(30); says("yes")
        assertEquals("yes", store.drafts["sess:orchard"], "the keyboard: ${has()}")
        assertTrue(!question()); assertEquals(emptyList(), did())
    }
}
