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

/** Keys that are typed too early, through all that the app has between the keyboard and a message box: [WindowKeys], [AppWindow], and a server. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KeysWiringTest {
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

    @Test
    fun `a message typed right after New chat is sent to that chat, once, and makes one chat`() {
        for (by in listOf("Ctrl N", "a click")) for (ms in listOf(0L, 400L)) {
            asked.clear(); late = ms
            inApp(View.CHATS) {
                if (by == "a click") test.onAllNodesWithText("+ Ask").onFirst().performClick() else key(Key.N, ctrl = true)
                says("how do the pears grow"); key(Key.Enter); says("and when")
                comes("the first message, by $by after $ms ms") { asked.any { "how do the pears grow" in it } }
                comes("the rest of it") { store.drafts["chat:c1"] == "and when" }
                comes("the keyboard") { field() == "and when" }
                assertEquals(1, makes("chats"), "$asked"); assertEquals(1, asked.count { "how do the pears grow" in it }, "$asked")
            }
        }
    }

    @Test
    fun `an early message that is refused is back in the box, and what was typed after it is a line below`() {
        asked.clear(); late = 200; deaf = true
        inApp(View.CHATS) {
            key(Key.N, ctrl = true); says("how do the pears grow"); key(Key.Enter); says("and when")
            comes("both") { store.drafts["chat:c1"].let { "how do the pears grow" in it && "and when" in it } }
            frames(20)
            assertEquals("how do the pears grow\nand when", store.drafts["chat:c1"].replace("\n\n", "\n"), how())
            assertEquals(1, asked.count { "how do the pears grow" in it }, "$asked")
        }
    }

    @Test
    fun `a message typed right after a new session's name is that session's, and makes no other`() {
        // The name as well, before there is a field for it. And all of it.
        for (drawn in listOf(1, 0)) { asked.clear(); late = 400; inApp(View.SESSIONS) {
            test.onAllNodesWithText("+ New").onFirst().performClick()
            says("meadow", drawn = 0); if (drawn > 0) frames()
            key(Key.Enter); says("please go on", drawn); key(Key.Enter); says("then this", drawn)
            comes("its message") { asked.any { "please go on" in it } }
            comes("the rest of it") { store.drafts["sess:meadow"] == "then this" }
            assertEquals("meadow", store.sessionName.value)
            assertEquals(listOf("""POST /v1/sessions {"name":"meadow"}"""), asked.filter { it.startsWith("POST /v1/sessions ") })
        } }
    }

    @Test
    fun `Escape before the dialog is there closes it, and takes nothing back that came before`() {
        asked.clear(); late = 300
        inApp(View.SESSIONS) {
            test.onAllNodesWithText("+ New").onFirst().performClick()
            says("meadow", 0); key(Key.Enter); says("please go on", 0); key(Key.Escape)
            comes("its words") { store.drafts["sess:meadow"] == "please go on" }
            assertEquals(1, makes("sessions"), "$asked")
            assertTrue("New session" !in how().substringAfter("on screen"), how())
        }
    }

    @Test
    fun `a name that is there gives way to the first letter of the new one`() = inWindow(content = { store ->
        androidx.compose.runtime.remember { WindowKeys(store, store.scope) { 900f }.also { keys = it } }
        var name by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("release-notes") }
        DialogField(name, true, "Session name", "", androidx.compose.ui.Modifier.takesKeyboard()) { name = it }
    }) {
        frames(); says("orchard"); frames()
        assertEquals("orchard", field())
    }

    @Test
    fun `what is typed for a session that ends at once is on the card that says so, all of it, and in no other session`() {
        asked.clear(); late = 200
        inApp(View.SESSIONS) {
            test.onAllNodesWithText("+ New").onFirst().performClick()
            says("meadow"); key(Key.Enter)
            // On and on, until some time after it has gone, which is what its view says then.
            val words = "water the pears before the sun is up and the apples when it is down, twice a week from the first of May to the middle of September"
            for ((n, c) in words.withIndex()) {
                if (n == 60) { comes("the session") { store.sessionName.value == "meadow" }; store.noteSessionEnded("meadow", null) }
                says("$c"); Thread.sleep(5)
            }
            comes("the card with all of it") { store.sessionEnded.value?.typed == words }
            frames(); test.onNodeWithText(words).assertExists(); test.onNodeWithText("Copy what you typed").assertExists()
            assertEquals(listOf("", ""), listOf("sess:meadow", NEW_SESSION).map { store.drafts[it] }); assertEquals(1, makes("sessions"), "$asked")
        }
    }

    @Test
    fun `what is typed for a chat that is refused is in the next one, and Return held down asks for one`() {
        asked.clear(); late = 100; refuses = true
        inApp(View.CHATS) {
            key(Key.N, ctrl = true)
            says("water the pears")
            repeat(30) { key(Key.Enter); frames(1); Thread.sleep(10) }
            says(" soon")
            comes("the draft of what could not be made") { "water the pears" in store.drafts[NEW_CHAT] && "soon" in store.drafts[NEW_CHAT] }
            assertEquals(1, makes("chats"))
            refuses = false
            key(Key.N, ctrl = true)
            comes("the next one") { store.chatId.value != null && "water the pears" in store.drafts["chat:${store.chatId.value}"] }
            assertEquals("", store.drafts[NEW_CHAT])
            assertEquals(2, makes("chats"))
        }
    }

    @Test
    fun `the palette has every letter that came after Ctrl K, drawn or not`() {
        for (drawn in listOf(0, 1)) inApp(View.CHATS) {
            key(Key.K, ctrl = true)
            says("where are the pears", drawn); frames()
            assertEquals("where are the pears", field(), "with $drawn drawings between two letters")
            key(Key.Escape); frames()
        }
    }

    @Test
    fun `whoever goes away in the middle of a word finds it in one piece`() = inApp(View.CHATS) {
        val key = "sess:orchard"; store.drafts.set(key, "what was there"); val ahead = store.keyboard.ahead
        ahead.begins(key); ahead.types('w'.code)
        store.drafts.set(key, store.drafts[key] + "\n" + ahead.takes(key))
        "ater".forEach { ahead.types(it.code) }; ahead.clicks()
        assertEquals("what was there\nwater", store.drafts[key])
        ahead.begins(key); "pears".forEach { ahead.types(it.code) }; ahead.clicks()
        assertEquals("what was there\nwater\npears", store.drafts[key])
    }

    /** The box is drawn, and drawn again, as the rest of the chat comes in, while somebody goes on typing. */
    @Test
    fun `every letter is in the new chat, however unevenly the rest of it comes`() {
        val words = "water the pears before the sun is up"
        try {
            for ((n, pace) in listOf(listOf(0L, 90, 10, 250), listOf(300L, 0, 40), listOf(5L, 500), listOf(120L), listOf(700L, 20, 0, 60, 330)).withIndex()) {
                asked.clear(); late = 60L * n; slow = pace; reads.set(0)
                inApp(View.CHATS) {
                    for (i in 1..4) {
                        key(Key.N, ctrl = true)
                        for ((at, c) in words.withIndex()) { says("$c", if (at % 7 == i) 3 else 0); Thread.sleep(8L + 9 * (at % 3)) }
                        comes("every letter in chat $i at pace $pace") { store.drafts["chat:c$i"] == words }
                        key(Key.Escape); frames(4)
                    }
                }
            }
        } finally { slow = listOf(0L) }
    }

    /** Fast fingers have the next key down before Return is up. */
    @Test
    fun `what comes before Return is up again is for what it began, and Return presses nothing more`() {
        asked.clear(); late = 300
        inApp(View.SESSIONS) {
            fun enterAnd(words: String) { test.runOnUiThread { down(Key.Enter) }; says(words); test.runOnUiThread { up(Key.Enter) } }
            test.onAllNodesWithText("+ New").onFirst().performClick(); frames()
            says("meadow"); enterAnd("please"); says(" go on")
            comes("all of it in the session") { store.drafts["sess:meadow"] == "please go on" }
            frames(20)
            assertEquals(listOf("""POST /v1/sessions {"name":"meadow"}"""), asked.filter { it.startsWith("POST /v1/sessions ") })
            key(Key.K, ctrl = true); frames(); says("orchard"); enterAnd("water"); says(" it")
            comes("all of it in the other") { store.drafts["sess:orchard"] == "water it" }
            assertEquals("orchard", store.sessionName.value); assertEquals("please go on", store.drafts["sess:meadow"])
        }
    }

    @Test
    fun `at 150 percent as well a new chat, a new session and the palette have what was typed for them`() {
        asked.clear(); late = 300
        inApp(View.CHATS, 1.5f) {
            key(Key.N, ctrl = true); says("water the pears", 0)
            comes("the words in the chat") { store.drafts["chat:c1"] == "water the pears" }
            key(Key.K, ctrl = true); says("where", 0); frames(4); assertEquals("where", field()); key(Key.Escape); frames(4)
            store.openView(View.SESSIONS); frames()
            test.onAllNodesWithText("+ New").onFirst().performClick(); says("meadow", 0); key(Key.Enter); says("please go on")
            comes("the words in the session") { store.drafts["sess:meadow"] == "please go on" }
            assertEquals(listOf(1, 1), listOf("chats", "sessions").map(::makes)); assertEquals("water the pears", store.drafts["chat:c1"])
        }
    }

    /** A computer with much to do draws nothing for some seconds, and then the palette and all at once. */
    @Test
    fun `the palette has every letter also when the window stands still for three seconds`() = inApp(View.CHATS) {
        key(Key.K, ctrl = true)
        says("where are", 0); Thread.sleep(3_000); says(" the pears", 0); frames(4)
        assertEquals("where are the pears", field())
    }

    @Test
    fun `whoever goes to a session while a chat is made writes there, and each has its own words`() {
        asked.clear(); late = 600
        inApp(View.CHATS) {
            key(Key.N, ctrl = true); says("for the chat")
            test.runOnUiThread { store.openSession("orchard") }
            says("for the session")
            comes("the chat") { store.drafts["chat:c1"].isNotEmpty() }
            frames(20); says(", all of it"); frames(5)
            assertEquals("for the chat" to "for the session, all of it", store.drafts["chat:c1"] to store.drafts["sess:orchard"])
            assertEquals("orchard", store.sessionName.value); assertEquals(View.SESSIONS, store.view.value)
        }
    }

    /** The box takes the keyboard by itself now, so nobody clicks where they want to go on. */
    @Test
    fun `whoever opens a conversation with a draft goes on at its end`() = inApp(View.SESSIONS) {
        store.drafts.set("sess:orchard", "Water the pears")
        test.runOnUiThread { store.openSession("orchard") }
        comes("the keyboard") { field() == "Water the pears" }
        says(" and the apples"); frames(3)
        assertEquals("Water the pears and the apples", store.drafts["sess:orchard"])
    }

    /** "Rename…" is in the menu of a row. The menu goes and the dialog comes in the same moment. */
    @Test
    fun `what is typed right after Rename in a row's menu is in its field`() {
        for (drawn in listOf(0, 1)) inWindow(content = { store ->
            var asks by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            androidx.compose.runtime.remember { WindowKeys(store, store.scope) { 900f }.also { keys = it } }
            com.silencelen.huginn.desktop.ui.common.RowMenu({ listOf(com.silencelen.huginn.desktop.ui.common.HuginnMenuItem("Rename…") { store.keyboard.ahead.opens(); asks = true }) }) {
                com.silencelen.huginn.ui.system.TextButton({}) { androidx.compose.material3.Text("a row") }
            }
            if (asks) NewSessionDialog(emptySet(), { asks = false }, { _, _ -> asks = false })
        }) {
            test.onNodeWithText("a row").performMouseInput { rightClick() }; frames()
            test.onNodeWithText("Rename…").performMouseInput { click() }
            says("meadow-two", drawn); frames()
            assertEquals("meadow-two", field(), "with $drawn drawings between two letters")
        }
    }
}
