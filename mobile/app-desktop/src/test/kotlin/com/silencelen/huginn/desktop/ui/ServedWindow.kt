package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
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
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.attach.LocalFileChooser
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** The app's whole window with a server behind it whose sessions come and go, for tests about what is done to which session. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
internal class ServedWindow {
    /** One session of the server's. [since] is when it began: another one of the same name began at another time. */
    class Row(val name: String, val since: Long = 1, val state: String = "idle", val more: String = "")

    /** What was asked of the server, but for what only reads: the method, the path and its query, and the body. */
    val asked = CopyOnWriteArrayList<String>()
    @Volatile var sessions = listOf(Row("orchard"), Row("meadow"))
    @Volatile var projects = """{"projects":[]}"""
    @Volatile var members = """{"members":[]}"""
    @Volatile var chats = """{"chats":[]}"""
    @Volatile var archives = """{"archives":[]}"""
    /** What the server says no with: the answer to everything that is asked of a session, or null. */
    @Volatile var no: String? = null
    /** How long it takes for the answer to a message, in ms. It has the message by then. */
    @Volatile var late = 0L
    /** What somebody chooses when they are asked for files, what each waits for before it is up, and what the server says to it when it does not want it. */
    @Volatile var chosen = listOf<java.io.File>()
    @Volatile var fileHeld: java.util.concurrent.CountDownLatch? = null
    @Volatile var noFile: String? = null
    /** What asks for files here, where a test needs its own. */
    @Volatile var chooser: @Composable ((List<java.io.File>) -> Unit) -> Unit = { done -> LaunchedEffect(Unit) { done(chosen) } }
    /** What it answers before all else, or null: to the method and the path, the query and the body. */
    @Volatile var answers: (String, String, String) -> Pair<Int, String>? = { _, _, _ -> null }
    /** What else it answers, by the method and the path. What it changes under a test it changes from another thread. */
    val more: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()
    /** What every session's pane shows, where a test needs one. */
    @Volatile var pane: String? = null
    lateinit var keys: WindowKeys
    lateinit var gate: MutableStateFlow<CoreGate>
    private val nowhere = java.awt.Canvas()

    fun open(view: View = View.SESSIONS, size: Size = Size(1300f, 800f), text: Float = 1f, test: WindowRig.() -> Unit) {
        asked.clear()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); val hands = Executors.newCachedThreadPool()
        server.executor = hands
        server.createContext("/") { x ->
            val body = x.requestBody.readBytes().decodeToString(); val path = x.requestURI.path.removePrefix("/appd"); val what = "${x.requestMethod} $path"
            if (x.requestMethod != "GET") asked += "$what${x.requestURI.query?.let { "?$it" }.orEmpty()} $body".trim()
            if (late > 0 && x.requestMethod == "POST" && (path.endsWith("/keys") || path.endsWith("/messages"))) Thread.sleep(late)
            val file = what == "POST /v1/uploads"; if (file) fileHeld?.await()
            val now = sessions
            val refused = if (file) noFile else no?.takeIf { x.requestMethod != "GET" && "/v1/sessions/" in what }
            val held = when {
                what in more -> more[what]
                file -> """{"ok":true,"path":"/up/${x.requestURI.query.orEmpty().substringAfter("name=")}","bytes":${body.length},"readable":true}"""
                what == "GET /v1/chats" -> chats
                what == "GET /v1/archive" -> archives
                what == "GET /v1/projects" -> projects
                path.startsWith("/v1/projects/") && x.requestMethod == "GET" -> members
                what == "GET /v1/sessions" -> """{"sessions":[${now.joinToString { """{"name":"${it.name}","addressable":true,"createdAt":${it.since},"state":"${it.state}","windows":1,"cols":80,"rows":24${it.more}}""" }}]}"""
                now.any { what == "GET /v1/sessions/${it.name}/transcript" } -> """{"events":[]}"""
                pane != null && now.any { what == "GET /v1/sessions/${it.name}/screen" } -> pane
                now.any { what == "DELETE /v1/sessions/${it.name}" } -> { sessions = now.filter { "DELETE /v1/sessions/${it.name}" != what }; """{"ok":true}""" }
                now.any { what.startsWith("POST /v1/sessions/${it.name}/") } -> """{"ok":true}"""
                else -> null
            }
            val (code, answer) = answers(what, x.requestURI.query.orEmpty(), body) ?: if (refused != null) 409 to refused else if (held != null) 200 to held else 404 to """{"error":"no such session"}"""
            runCatching { val out = answer.toByteArray(); x.responseHeaders.add("Content-Type", "application/json"); x.sendResponseHeaders(code, out.size.toLong()); x.responseBody.use { it.write(out) } }
        }
        server.start()
        val dir = Files.createTempDirectory("core"); val core = asCore(dir.resolve("s"), server.address.port, hands)
        try {
            inWindow(size, settings = """{"setupDone":true,"localOfferSeen":true}""", link = CoreBoot.Outcome.ViaCore(dir.resolve("s"), "9.9.9", "http://127.0.0.1"), content = { store ->
                CompositionLocalProvider(LocalDensity provides Density(1f, text), LocalFileChooser provides chooser) { AppWindow(store, androidx.compose.runtime.remember {
                    fun of(field: String) = store.coreDevice.javaClass.getDeclaredField(field).apply { isAccessible = true }
                    of("job").set(store.coreDevice, Job())
                    @Suppress("UNCHECKED_CAST")
                    gate = of("_gate").get(store.coreDevice) as MutableStateFlow<CoreGate>
                    gate.value = CoreGate.READY
                    WindowKeys(store, store.scope) { size.width }.also { keys = it }
                }) }
            }) {
                store.openView(view); news(this); frames()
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

    /** The lists as the server has them by now. */
    fun news(of: WindowRig) { runBlocking { of.store.refreshSessions() }; of.frames(8) }
    fun goes(of: WindowRig, e: KeyEvent) { if (!keys.first(e) && !of.test.scene.sendKeyEvent(e)) keys.then(e) }
    fun key(of: WindowRig, key: Key, letter: Char? = null, ctrl: Boolean = false, drawn: Int = 6) {
        of.test.runOnUiThread {
            goes(of, KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl))
            if (letter != null) goes(of, KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = letter.code, nativeEvent = AwtKeyEvent(nowhere, AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, letter)))
            goes(of, KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl))
        }
        if (drawn > 0) of.frames(drawn)
    }
    fun says(of: WindowRig, words: String) = words.forEach { key(of, Key(AwtKeyEvent.getExtendedKeyCodeForChar(it.code)), it, drawn = 1) }
    fun finds(of: WindowRig, words: String) { key(of, Key.K, ctrl = true); says(of, words); of.frames(6) }
    fun screen(of: WindowRig) = of.test.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().joinToString(" | ") { n -> n.config[SemanticsProperties.Text].joinToString("") }
    fun question(of: WindowRig) = of.test.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()
    fun presses(of: WindowRig, what: SemanticsMatcher) { of.test.onAllNodes(what).onFirst().performMouseInput { click() }; of.frames(8) }
    fun inMenu(of: WindowRig, word: String) = presses(of, hasText(word) and hasClickAction() and hasAnyAncestor(isPopup()))
    fun inDialog(of: WindowRig, word: String) = presses(of, hasText(word) and hasClickAction() and hasAnyAncestor(isDialog()))
    fun menuOf(of: WindowRig, name: String) {
        of.test.onAllNodes(hasText(name)).onFirst().performMouseInput { moveTo(center) }; of.frames(4)
        presses(of, hasContentDescription("Actions for $name"))
    }
    /** What was asked of the server about sessions and members, once it has had the time to come. */
    fun did(of: WindowRig): List<String> { repeat(20) { of.frames(2); Thread.sleep(10) }; return asked.filter { "/v1/sessions/" in it || "/v1/projects/" in it } }
}
