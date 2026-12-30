package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import com.silencelen.huginn.desktop.NEW_CHAT
import com.silencelen.huginn.desktop.NEW_SESSION
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.core.CoreBoot
import com.silencelen.huginn.desktop.core.CoreGate
import com.silencelen.huginn.ui.system.takesKeyboard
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

/** What is typed while a message comes back refused, whenever that happens to be. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KeysFinalReviewTest {
    /** What the server was asked to make, or to do. */
    private val asked = CopyOnWriteArrayList<String>()
    private val chats = CopyOnWriteArrayList<String>()
    private val sessions = CopyOnWriteArrayList<String>()
    @Volatile private var late = 0L
    @Volatile private var refuses = false
    /** A session that it has made is gone when somebody looks. */
    /** So many milliseconds each answer takes that is only read, one after the other and round again. */
    @Volatile private var slow = listOf(0L)
    private val reads = java.util.concurrent.atomic.AtomicInteger()
    /** It makes a chat, and takes no message for it. */
    @Volatile private var deaf = false
    /** Held closed, the refusal of a message is on its way. */
    @Volatile private var gate = java.util.concurrent.CountDownLatch(0)
    private lateinit var keys: WindowKeys
    private val nowhere = java.awt.Canvas()

    private fun inApp(view: View, scale: Float = 1f, test: WindowRig.() -> Unit) {
        chats.clear(); sessions.clear(); sessions += "orchard"
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); val hands = Executors.newCachedThreadPool()
        server.executor = hands
        server.createContext("/") { x ->
            val body = x.requestBody.readBytes().decodeToString(); val what = "${x.requestMethod} ${x.requestURI.path.removePrefix("/appd")}"
            val made = when (what) { "POST /v1/chats" -> """{"id":"c${asked.count { it.startsWith(what) } + 1}"}"""; "POST /v1/sessions" -> """{"name":"meadow"}"""; else -> null }
            if (x.requestMethod == "GET") Thread.sleep(slow[reads.getAndIncrement() % slow.size])
            if (x.requestMethod != "GET") asked += "$what $body"
            if (made != null) { Thread.sleep(late); if (!refuses) if (what.endsWith("chats")) chats += made.substringAfter(":\"").substringBefore("\"") else sessions += "meadow" }
            val held = when {
                what == "GET /v1/chats" -> """{"chats":[${chats.joinToString { chat(it) }}]}"""
                what.removePrefix("GET /v1/chats/") in chats -> chat(what.substringAfterLast("/"), ""","messages":[],"questions":[]""")
                sessions.any { what == "GET /v1/sessions/$it/screen" } -> """{"width":80,"height":24,"lines":[]}"""
                what == "GET /v1/sessions" -> """{"sessions":[${sessions.joinToString { """{"name":"$it","addressable":true,"windows":1,"cols":80,"rows":24}""" }}]}"""
                sessions.any { what == "GET /v1/sessions/$it/transcript" } -> """{"events":[]}"""
                what.startsWith("POST /v1/chats/") -> "event: done\ndata: {}\n\n"
                what.startsWith("POST /v1/sessions/") -> """{"ok":true}"""
                else -> null
            }
            val (code, says) = if (held != null) 200 to held else if (made != null && refuses) 503 to """{"error":"the server is busy"}""" else if (made != null) 200 to made else 404 to """{"error":"no such session"}"""
            if (what.endsWith("/messages") && deaf) gate.await()
            if (what.endsWith("/messages") && deaf) return@createContext runCatching { x.sendResponseHeaders(503, -1); x.close() }.let { }
            runCatching { x.responseHeaders.add("Content-Type", if (what.endsWith("/messages")) "text/event-stream" else "application/json"); x.sendResponseHeaders(code, says.length.toLong()); x.responseBody.use { it.write(says.toByteArray()) } }
        }
        server.start()
        val dir = Files.createTempDirectory("core"); val core = asCore(dir.resolve("s"), server.address.port, hands)
        try {
            inWindow(Size(1300f, 800f), settings = """{"setupDone":true,"localOfferSeen":true}""", link = CoreBoot.Outcome.ViaCore(dir.resolve("s"), "9.9.9", "http://127.0.0.1"), scale = scale, content = { store ->
                AppWindow(store, androidx.compose.runtime.remember {
                    // The core is there and stays: nobody looks for one of this machine.
                    fun of(field: String) = store.coreDevice.javaClass.getDeclaredField(field).apply { isAccessible = true }
                    of("job").set(store.coreDevice, Job())
                    @Suppress("UNCHECKED_CAST")
                    (of("_gate").get(store.coreDevice) as MutableStateFlow<CoreGate>).value = CoreGate.READY
                    WindowKeys(store, store.scope) { 1300f }.also { keys = it }
                })
            }) {
                store.openView(view); frames()
                test()
            }
        } finally { core.close(); server.stop(0); hands.shutdownNow(); dir.toFile().deleteRecursively() }
    }

    /** The link through the core: a socket of this machine, which needs no TLS and no token. What comes there goes on to [port]. */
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

    private fun chat(id: String, more: String = "") = """{"id":"$id","title":null,"mode":"ask","host":"local","createdAt":1,"updatedAt":1,"turns":0,"running":false,"pending":0$more}"""

    /** As the window has it: first the app, then whatever has the keyboard, then the app again. */
    private fun WindowRig.goes(e: KeyEvent) { if (!keys.first(e) && !test.scene.sendKeyEvent(e)) keys.then(e) }
    private fun WindowRig.key(key: Key, letter: Char? = null, ctrl: Boolean = false) = test.runOnUiThread {
        goes(KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl))
        if (letter != null) goes(KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = letter.code, nativeEvent = AwtKeyEvent(nowhere, AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, letter)))
        goes(KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl))
    }
    private fun WindowRig.says(words: String, drawn: Int = 1) = words.forEach { key(Key(AwtKeyEvent.getExtendedKeyCodeForChar(it.code)), it); if (drawn > 0) frames(drawn) }
    private fun WindowRig.field() = test.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()?.config?.takeIf { it.getOrNull(SemanticsActions.SetText) != null }?.getOrNull(SemanticsProperties.EditableText)?.text
    private fun WindowRig.how() = "${store.view.value}, ${store.chatId.value}, ${store.sessionName.value}; field ${field()}; drafts ${listOf(NEW_CHAT, "chat:c1", "sess:meadow", "sess:orchard").map { store.drafts[it] }}; $asked; on screen ${test.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().joinToString(" | ") { it.config[SemanticsProperties.Text].joinToString("") }.take(700)}"
    private fun WindowRig.comes(what: String, so: () -> Boolean) = try { until(what, so) } catch (e: IllegalStateException) { throw AssertionError("${e.message}: ${how()}") }
    private fun makes(what: String) = asked.count { it.startsWith("POST /v1/$what ") }

    /** The refusal comes when somebody has typed [before] of what goes on after it, and [after] is typed then. */
    private fun comesBack(before: String, after: String): String {
        asked.clear(); late = 0; deaf = true; gate = java.util.concurrent.CountDownLatch(1); var got = ""
        inApp(View.CHATS) {
            key(Key.N, ctrl = true); says("how do the pears grow"); key(Key.Enter)
            comes("the message at the server") { asked.any { "how do the pears grow" in it } }
            comes("the empty box") { field() == "" }
            says(before)
            comes("what was typed since") { field() == before }
            gate.countDown()
            comes("the message, back") { "how do the pears grow" in store.drafts["chat:c1"] }
            frames(20)
            says(after); frames(5)
            got = store.drafts["chat:c1"]
        }
        return got
    }

    @Test
    fun `a message that comes back between two words does not join them`() =
        assertEquals("how do the pears grow\n\nand when", comesBack("and ", "when"))

    @Test
    fun `a message that comes back in the middle of a word leaves it whole`() =
        assertEquals("how do the pears grow\n\nand when", comesBack("and wh", "en"))

    @Test
    fun `a message that comes back after a new line leaves that line`() =
        assertEquals("the message\n\nfirst\nsecond", com.silencelen.huginn.desktop.attach.appendDropped("the message", "first\n") + "second")

    /** A new chat with [first] in its box, then [then] without a drawing between the keys. */
    private fun fast(first: String, then: WindowRig.() -> Unit): String? {
        asked.clear(); late = 0; deaf = false; var got: String? = null
        inApp(View.CHATS) {
            key(Key.N, ctrl = true); says(first)
            comes("the words in the box") { field() == first }
            frames(10); then(); frames(10)
            got = field()
        }
        return got
    }

    @Test
    fun `letters typed just before an arrow stay in the message box`() =
        assertEquals("pears and", fast("pears") { says(" and", drawn = 0); key(Key.DirectionLeft) })

    @Test
    fun `letters typed just before Home stay, and one after it goes to the start`() =
        assertEquals("Xpears and", fast("pears") { says(" and", drawn = 0); key(Key.MoveHome); says("X", drawn = 0) })

    @Test
    fun `letters typed just before Enter are in the message that goes`() {
        asked.clear(); late = 0; deaf = false
        inApp(View.CHATS) {
            key(Key.N, ctrl = true); says("pears"); comes("the words") { field() == "pears" }; frames(10)
            says(" and", drawn = 0); key(Key.Enter)
            comes("a message") { asked.any { "/messages" in it } }
            frames(20)
            assertEquals(1, asked.count { "/messages" in it }, how())
            assertEquals(true, asked.any { "pears and" in it }, how())
            assertEquals("", field(), how())
        }
    }
}
