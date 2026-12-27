package com.silencelen.huginn

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.HuginnClient.Left
import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.SideQuestion
import com.silencelen.huginn.ui.SendQueue
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * A line sent from the Screen tab, where the person sees what reads it. The server takes no text together with its Enter where
 * only a shell is left in the pane, as a message for Claude would run there: from that tab the text goes alone then, and the
 * Enter after it, if a shell is what the person saw when they pressed Send.
 */
class SendAtShellTest {
    /** What the server was asked. Two requests can come at once, each on a thread of its own, and none of them may get lost here. */
    private val requests = MutableStateFlow(emptyList<String>())
    private val asked: List<String> get() = requests.value
    private val refusal = """{"error":"claude is not running in this session","reason":"shell"}"""
    private val sent = """{"ok":true,"delivered":true}"""
    private val waits = """{"ok":true,"queued":1,"position":2,"delivered":false}"""

    /** How often somebody has looked at the pane. */
    private val looked = MutableStateFlow(0)
    private val looks: Int get() = looked.value

    /** A server, by what it answers to what is typed into one of its sessions, and what the pane [shows] to whoever looks at it. */
    private fun server(shows: () -> Screen = { shell }, answer: suspend (name: String, body: String) -> Pair<HttpStatusCode, String>) = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
        transport = mockTransport("t") { r ->
            if (r.url.encodedPath.endsWith("/screen")) {
                looked.update { it + 1 }
                return@mockTransport respond(Json.encodeToString(Screen.serializer(), shows()), HttpStatusCode.OK)
            }
            val name = r.url.encodedPath.removePrefix("/v1/sessions/").removeSuffix("/keys")
            val (code, body) = answer(name, r.body.toByteArray().decodeToString())
            respond(body, code)
        },
    )

    /** The server's answers in turn; null: what was asked has arrived there, and no answer comes. */
    private fun client(vararg answers: Pair<HttpStatusCode, String>?, shows: () -> Screen = { shell }, first: suspend () -> Unit = {}): HuginnClient {
        val left = answers.toMutableList()
        return server(shows) { name, body ->
            assertEquals("build", name)
            requests.update { it + body }
            first()
            left.removeAt(0) ?: throw IOException("connection reset")
        }
    }

    /** What the tab showed at the press: the shell, and over it what was said to Claude Code before it ended. */
    private val shell = Screen(lines = listOf("\u001b[2m❯ Reply with exactly: pong\u001b[0m", "● pong", "", "\u001b[32m$\u001b[0m"), cursorX = 2, cursorY = 3)

    private val whole = """{"text":"ls -la","keys":["Enter"]}"""
    private val alone = """{"text":"ls -la"}"""
    private val enter = """{"keys":["Enter"]}"""

    @Test
    fun `at Claude's prompt it is one request, as ever`() = runTest {
        assertTrue(client(HttpStatusCode.OK to sent).sendLine("build", "ls -la", shell).delivered)
        assertEquals(listOf(whole), asked)
    }

    @Test
    fun `at a shell the text goes alone and then its Enter`() = runTest {
        assertTrue(client(HttpStatusCode.Conflict to refusal, HttpStatusCode.OK to sent, HttpStatusCode.OK to sent).sendLine("build", "ls -la", shell).delivered)
        assertEquals(listOf(whole, alone, enter), asked)
    }

    @Test
    fun `once, and for that reason only`() = runTest {
        val others = listOf(
            HttpStatusCode.Conflict to """{"error":"claude is not running in this session any more, so the message was not typed."}""",
            HttpStatusCode.Conflict to """{"error":"this session's prompt is in shell mode","reason":"mode"}""",
            HttpStatusCode.BadRequest to """{"error":"no","reason":"shell"}""",
            // Claude Code ended after this was typed: it stands at the shell's prompt, and must not stand there twice.
            HttpStatusCode.Conflict to """{"error":"claude stopped running in this session while the message was being typed","reason":"shell","typed":true}""",
        )
        for (other in others) {
            requests.value = emptyList()
            val why = assertFailsWith<HuginnClient.HuginnException>(other.second) { client(other).sendLine("build", "ls -la", shell) }
            assertEquals(listOf(whole), asked, other.second)
            assertTrue(why.message.isNotEmpty() && why.message in other.second, "the server's own sentence: ${why.message}")
        }
        // Refused again with the text alone, it is over: nobody tries a third time.
        requests.value = emptyList()
        assertFailsWith<HuginnClient.HuginnException> { client(HttpStatusCode.Conflict to refusal, HttpStatusCode.Conflict to refusal).sendLine("build", "ls -la", shell) }
        assertEquals(listOf(whole, alone), asked)
    }

    // ------------------------------------------------------------ what is a shell

    private suspend fun sentAt(seen: Screen?, what: String) {
        requests.value = emptyList()
        client(HttpStatusCode.Conflict to refusal, HttpStatusCode.OK to sent, HttpStatusCode.OK to sent).sendLine("build", "ls -la", seen)
        assertEquals(listOf(whole, alone, enter), asked, what)
    }

    private suspend fun refusedAt(seen: Screen?, what: String) {
        requests.value = emptyList()
        val why = assertFailsWith<HuginnClient.HuginnException>(what) {
            client(HttpStatusCode.Conflict to refusal, HttpStatusCode.OK to sent, HttpStatusCode.OK to sent).sendLine("build", "ls -la", seen)
        }
        assertEquals(listOf(whole), asked, what)
        assertEquals("claude is not running in this session", why.message, what)
    }

    /** [rows] as somebody sees them who types at the end of the last one. */
    private fun typedAt(vararg rows: String, alt: Boolean = false, side: SideQuestion? = null) =
        Screen(lines = rows.toList(), cursorX = rows.last().length + 1, cursorY = rows.lastIndex, altScreen = alt, side = side)

    /** It ended in the moment of the press, and what was typed under its prompt was meant for it. Its mark has a no-break space behind it. */
    @Test
    fun `where Claude Code's own prompt was on the screen the refusal stands`() = runTest {
        val rule = "\u001b[38;5;244m" + "─".repeat(40)
        for (box in listOf("\u001b[39m❯\u00a0", "\u001b[39m❯\u00a0\u001b[2mrun the tests\u001b[0m", "\u001b[38;5;204m!\u00a0\u001b[39mls")) {
            refusedAt(Screen(lines = listOf("● pong", rule, box, rule, "  ? for shortcuts"), cursorX = 2, cursorY = 2), box)
        }
        // A question of its stands in the place of that box.
        val question = typedAt(" Do you want to go on?", " ❯ 1. Yes", "   2. No", "Esc to cancel")
        refusedAt(question.copy(prompt = PanePrompt(question = "Do you want to go on?")), "a question")
    }

    /** What it opens over its box: the box is gone then, and this app knows no question in it. */
    @Test
    fun `what else Claude Code has open is no shell`() = runTest {
        val aside = SideQuestion(id = "s1", question = "what is a rule?", answer = "Two lines.")
        refusedAt(typedAt("● pong", "  /btw what is a rule?", "    Two lines.", "  Esc to dismiss", side = aside), "a question on the side")
        val models = listOf("● pong", "─".repeat(40), "  Select model", "  ❯ 1. Default (recommended)", "    2. Sonnet", "  Enter to confirm · Esc to exit")
        for ((x, y) in listOf(0 to 0, 2 to 3, 0 to models.size)) refusedAt(Screen(lines = models, cursorX = x, cursorY = y), "the choice of a model, the cursor at $x,$y")
    }

    /** It cannot give the ordinary screen back when it is killed, so the shell goes on under its picture. */
    @Test
    fun `the shell that a killed Claude Code leaves in its fullscreen view is a shell`() = runTest {
        val rule = "─".repeat(40)
        sentAt(typedAt("● pong", "", rule, "❯\u00a0", rule, "  ? for shortcuts", "alex@example:~/demo$", alt = true), "killed")
        refusedAt(Screen(lines = listOf("● pong", "", rule, "❯\u00a0", rule, "  ? for shortcuts"), cursorX = 2, cursorY = 3, altScreen = true), "it is there")
    }

    @Test
    fun `another program in the pane is no shell, nor is one that asks for a password`() = runTest {
        refusedAt(typedAt("commit 1f2e3d", "    a line", ":", alt = true), "a pager")
        refusedAt(typedAt("some text", "~", "~", ":wq", alt = true), "an editor's own line")
        refusedAt(typedAt("❯ run the tests", "> a quote", "$", alt = true), "what looks like a prompt in one of them")
        refusedAt(Screen(lines = listOf("some text", "~", "~", "-- INSERT --"), cursorX = 4, cursorY = 0), "an editor")
        refusedAt(Screen(lines = listOf("$ sleep 60"), cursorX = 0, cursorY = 1), "a command that runs")
        for (secret in listOf("[sudo] password for alex: ", "Password: ", "Password for 'https://alex@example.com': ", "Enter passphrase for key '/home/alex/.ssh/id': ")) {
            refusedAt(typedAt("$ sudo true", secret), secret)
        }
        // The same words in what a command has said are no question.
        sentAt(typedAt("Enter passphrase for key '/home/alex/.ssh/id':", "Password changed.", "$"), "a shell that comes after one")
    }

    @Test
    fun `where nothing has come yet no shell was seen`() = runTest {
        for (seen in listOf(null, Screen(), Screen(lines = listOf("", "\u001b[0m  ")))) refusedAt(seen, "$seen")
    }

    @Test
    fun `a shell is a shell, whatever its prompt looks like`() = runTest {
        for (prompt in listOf("$", "❯", "\u001b[35m❯\u001b[0m", "~/build ❯", " ~/build  main ", ">", "!", "$ ls")) {
            val width = prompt.replace(Regex("\u001b\\[[0-9;]*m"), "").length
            sentAt(shell.copy(lines = shell.lines.dropLast(1) + prompt + "" + "", cursorX = width + 1), "at '$prompt'")
        }
        sentAt(Screen(lines = listOf("$"), cursorX = 2, cursorY = 0), "on a screen that was cleared")
    }

    /** Outside its fullscreen view Claude Code's last picture stays when it ends, box and all, and the shell is under it. */
    @Test
    fun `a box that Claude Code has left behind is not its prompt any more`() = runTest {
        val rule = "─".repeat(40)
        val picture = listOf("● pong", rule, "❯\u00a0/exit", rule, "  ❯ /exit      Exit the CLI", "    /context   Show what fills the context")
        val ended = picture + listOf("", "Resume this session with:", "claude --resume 2249e4f5-977f-49a6-abe1-54cbddeb3619")
        val question = PanePrompt(question = "Background work is running")
        for (prompt in listOf("$", "❯", "alex@example:~/demo$")) for (asks in listOf(null, question)) {
            sentAt(Screen(lines = ended + "\u001b[32m$prompt\u001b[0m" + "", cursorX = prompt.length + 1, cursorY = ended.size, prompt = asks), "at '$prompt', ${asks?.question}")
        }
        // While it still ends no shell has shown itself, and in its box the cursor is Claude Code's.
        refusedAt(Screen(lines = ended + "", cursorX = 0, cursorY = ended.size), "it is ending")
        refusedAt(Screen(lines = picture, cursorX = 7, cursorY = 2), "its box")
        refusedAt(Screen(lines = picture, cursorX = 4, cursorY = picture.lastIndex), "a row of its own under the box")
        refusedAt(Screen(lines = picture.take(3), cursorX = 7, cursorY = 2), "its box, with nothing under it yet")
    }

    // ------------------------------------------------------------ where the text is, when it is not through

    /** The text stands at the prompt now. Whoever hears of it as a send that failed puts it there once more. */
    @Test
    fun `an Enter that fails says that the text is there already`() = runTest {
        // Refused, or with no answer: then the command may have run.
        for ((failure, how) in listOf((HttpStatusCode.InternalServerError to """{"error":"tmux: no server"}""") to Left.WITHOUT_ENTER, null to Left.MAYBE_RUN)) {
            requests.value = emptyList()
            val left = assertFailsWith<HuginnClient.LeftAtPromptException> {
                client(HttpStatusCode.Conflict to refusal, HttpStatusCode.OK to sent, failure).sendLine("build", "ls -la", shell)
            }
            assertEquals(listOf(whole, alone, enter), asked)
            assertEquals(how, left.how)
            assertTrue(left.message.contains(if (failure == null) "connection reset" else "tmux: no server"), left.message)
        }
    }

    /** It can be there though nobody has heard so, and an Enter would run it without anybody knowing what it runs. */
    @Test
    fun `a text whose answer is lost may be there already, and has no Enter`() = runTest {
        val left = assertFailsWith<HuginnClient.LeftAtPromptException> { client(HttpStatusCode.Conflict to refusal, null).sendLine("build", "ls -la", shell) }
        assertEquals(Left.MAYBE, left.how)
        assertEquals(listOf(whole, alone), asked)
    }

    /** Nothing of it was on its way when the line went down: it is a send that failed, or an Enter that did. */
    @Test
    fun `what never left is not there`() = runTest {
        for (part in 2..3) {
            var n = 0
            val gone = HuginnClient(
                baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
                transport = mockTransport("t") { r ->
                    if (++n == part) throw IOException("failed to connect")
                    r.body.toByteArray()
                    respond(if (n == 1) refusal else sent, if (n == 1) HttpStatusCode.Conflict else HttpStatusCode.OK)
                },
            )
            val why = assertFailsWith<Exception> { gone.sendLine("build", "ls -la", shell) }
            if (part == 2) assertTrue(why is IOException, "$why") else assertEquals(Left.WITHOUT_ENTER, (why as? HuginnClient.LeftAtPromptException)?.how, "$why")
        }
    }

    @Test
    fun `where the text is and what became of its Enter is said in one line`() {
        val line = "rm -r build"
        assertEquals("The text is at the shell's prompt, but its Enter failed: “rm -r build” (tmux: no server)", SendQueue.leftAtPrompt(Left.WITHOUT_ENTER, line, "tmux: no server"))
        assertEquals("The text is at the shell's prompt, but its Enter failed: “rm -r build”", SendQueue.leftAtPrompt(Left.WITHOUT_ENTER, line, " "))
        assertEquals("The text may be at the shell's prompt already: “rm -r build” (connection reset)", SendQueue.leftAtPrompt(Left.MAYBE, line, "connection reset"))
        assertEquals("The text is at the shell's prompt, or has run already: “rm -r build” (connection reset)", SendQueue.leftAtPrompt(Left.MAYBE_RUN, " $line\n", "connection reset"))
    }

    /** Held back for now, as behind a dialog: an Enter would go past it and press whatever is there. */
    @Test
    fun `no Enter for a text that waits`() = runTest {
        val held = client(HttpStatusCode.Conflict to refusal, HttpStatusCode.OK to """{"ok":true,"queued":1,"position":1,"delivered":false,"blockedBy":"modal"}""")
            .sendLine("build", "ls -la", shell)
        assertFalse(held.landed)
        assertEquals(listOf(whole, alone), asked)
    }

    // ------------------------------------------------------------ one thing after the other

    /**
     * A pane with a shell in it: what comes in stands at its prompt, and an Enter runs it. Each request takes a while. [loses]: what
     * becomes of the first line, whose text is there. [arrives]: or it is not, as the line goes down before it gets there. [lateMs]:
     * the server types it only so long after the app was told that it failed, and what comes before that waits in its queue.
     */
    private inner class Pane(private var loses: Left? = null, private val arrives: Boolean = true, private val lateMs: Int = 0) {
        private var prompt = ""
        private var coming: Pair<TimeMark, String>? = null
        private fun types() { coming?.let { (since, text) -> if (since.elapsedNow() >= lateMs.milliseconds) { prompt += text; coming = null } } }
        private val commands = MutableStateFlow(emptyList<String>())
        val ran: List<String> get() = commands.value
        val client = server({ types(); Screen(lines = listOf("", "$ $prompt"), cursorX = 2 + prompt.length, cursorY = 1) }) { _, body ->
            requests.update { it + body }
            types()
            if (coming != null) return@server HttpStatusCode.OK to waits
            delay(60)
            val o = Json.parseToJsonElement(body).jsonObject
            val text = o["text"]?.jsonPrimitive?.content
            val keys = o["keys"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
            val lost = loses?.takeIf { if (it == Left.MAYBE) text != null && keys.isEmpty() else text == null }
            if (text != null && keys.isNotEmpty()) HttpStatusCode.Conflict to refusal
            else if (lost != null) {
                loses = null
                if (text != null && arrives) coming = TimeSource.Monotonic.markNow() to text
                types()
                if (lost == Left.WITHOUT_ENTER) HttpStatusCode.InternalServerError to """{"error":"tmux: no server"}""" else throw IOException("connection reset")
            } else {
                if (text != null) prompt += text
                for (key in keys) if (key == "Enter") { val line = prompt; commands.update { it + line }; prompt = "" } else if (key == "C-c") prompt = "" else prompt += "<$key>"
                HttpStatusCode.OK to sent
            }
        }
    }

    /** All of [presses] at once, in this order: how each of them ended. */
    private suspend fun CoroutineScope.pressed(vararg presses: suspend () -> Any?): List<Throwable?> =
        presses.map<_, Deferred<Throwable?>> { press -> async(start = CoroutineStart.UNDISPATCHED) { runCatching { press() }.exceptionOrNull() } }.awaitAll()

    @Test
    fun `two lines one after the other are two commands`() = runTest {
        val pane = Pane()
        assertEquals(listOf(null, null), pressed({ pane.client.sendLine("build", "rm -r build", shell) }, { pane.client.sendLine("build", "ls", shell) }))
        assertEquals(listOf("rm -r build", "ls"), pane.ran)
        assertEquals(0, looks, "it is asked for the pane, though all is well")
    }

    /** The keys of the Screen tab, what is typed there live, and a paste. */
    @Test
    fun `nothing that is typed gets between a text and its Enter`() = runTest {
        val pane = Pane()
        val over = pressed(
            { pane.client.sendLine("build", "rm -r build", shell) },
            { pane.client.sendKeys("build", keys = listOf("Up")) },
            { pane.client.sendKeys("build", text = "pwd") },
            { pane.client.sendKeys("build", keys = listOf("Enter")) },
            { pane.client.sendLine("build", "ls", shell) },
        )
        assertEquals(List(5) { null }, over)
        assertEquals(listOf("rm -r build", "<Up>pwd", "ls"), pane.ran)
    }

    @Test
    fun `a message for Claude and another session do not wait for it`() = runTest {
        val stuck = CompletableDeferred<Unit>()
        val client = server { name, body ->
            requests.update { it + "$name $body" }
            if (name == "build" && body == whole) stuck.await()
            HttpStatusCode.OK to sent
        }
        val line = async(start = CoroutineStart.UNDISPATCHED) { client.sendLine("build", "ls -la", shell) }
        client.sendKeys("build", text = "and the tests", keys = listOf("Enter"))
        client.sendLine("docs", "ls -la", shell)
        assertFalse(line.isCompleted)
        stuck.complete(Unit)
        line.await()
        assertEquals(3, asked.size, "$asked")
    }

    /** That is how a run is stopped, and what hangs can do so for half a minute. What becomes of that does not keep it back either. */
    @Test
    fun `Esc does not wait for what hangs, nor for what has failed`() = runBlocking {
        val hangs = CompletableDeferred<Unit>()
        val client = server { _, body ->
            requests.update { it + body }
            if (body == whole) { hangs.await(); throw IOException("connection reset") }
            HttpStatusCode.OK to sent
        }
        val line = async(Dispatchers.Default) { runCatching { client.sendLine("build", "ls -la", shell) } }
        withTimeout(10_000) { while (asked.isEmpty()) delay(5) }
        val esc = async(Dispatchers.Default) { client.sendKeys("build", keys = listOf("Escape")) }
        val went = withTimeoutOrNull(3_000) { esc.await() }
        hangs.complete(Unit)
        assertTrue(line.await().isFailure)
        assertNotNull(went, "it waits: $asked")
        assertEquals(listOf(whole, """{"keys":["Escape"]}"""), asked)
    }

    /** Before the Enter it would make another key of that, and the command would not run. */
    @Test
    fun `but it does not get between a text and its Enter`() = runBlocking {
        val there = CompletableDeferred<Unit>(); val pressed = CompletableDeferred<Unit>()
        val client = server { _, body ->
            requests.update { it + body }
            if (body == alone) { there.complete(Unit); pressed.await(); delay(100) }
            if (body == whole) HttpStatusCode.Conflict to refusal else HttpStatusCode.OK to sent
        }
        val line = async(Dispatchers.Default) { client.sendLine("build", "ls -la", shell) }
        there.await()
        val esc = async(start = CoroutineStart.UNDISPATCHED) { client.sendKeys("build", keys = listOf("Escape")) }
        pressed.complete(Unit)
        line.await(); esc.await()
        assertEquals(listOf(whole, alone, enter, """{"keys":["Escape"]}"""), asked)
    }

    /** Behind a text that may stand there it would be part of that command, and behind one that failed it was mostly meant to follow it. */
    @Test
    fun `what waited behind a line that failed is not typed`() = runTest {
        val shellLeft = """{"error":"claude stopped running in this session while the message was being typed","reason":"shell","typed":true}"""
        val there = "Not sent: the line before it may still be at the shell's prompt."
        val not = "Not sent: what was sent before it did not go through."
        val failures = listOf(
            listOf(HttpStatusCode.Conflict to refusal, null) to there,
            listOf(HttpStatusCode.Conflict to refusal, HttpStatusCode.OK to sent, null) to there,
            listOf(HttpStatusCode.Conflict to refusal, HttpStatusCode.OK to sent, HttpStatusCode.InternalServerError to """{"error":"tmux: no server"}""") to there,
            listOf(HttpStatusCode.Conflict to shellLeft) to there,
            listOf(null) to not,
            listOf(HttpStatusCode.Conflict to refusal, HttpStatusCode.Conflict to refusal) to not,
        )
        for ((answers, words) in failures) {
            requests.value = emptyList()
            // Nothing is answered before all of them are pressed, however busy this machine is.
            val pressed = CompletableDeferred<Unit>()
            val client = client(*answers.toTypedArray(), HttpStatusCode.OK to sent, first = { pressed.await() })
            val over = pressed(
                { client.sendLine("build", "ls -la", shell) }, { client.sendLine("build", "make", shell) }, { client.sendKeys("build", keys = listOf("Enter")) },
                { pressed.complete(Unit) },
            ).take(3)
            assertNotNull(over[0], words)
            assertEquals(listOf(words, words), over.drop(1).map { it?.message }, "$answers")
            assertEquals(listOf(whole, alone, enter).take(answers.size), asked, "$answers")
            // Sent after that, with nothing at the prompt, it is a line like any other.
            client.sendLine("build", "make", shell)
            assertEquals("""{"text":"make","keys":["Enter"]}""", asked.last())
        }
    }

    /**
     * Whoever sends it then can have seen nothing yet of what became of the last one. The pane knows whether that still stands there,
     * once the server has refused the next line, which it does in the order of the calls.
     */
    @Test
    fun `nor is one that is sent when that has failed, as long as the text stands at the prompt`() = runTest {
        for (how in Left.entries) {
            val pane = Pane(loses = how)
            assertEquals(how, assertFailsWith<HuginnClient.LeftAtPromptException> { pane.client.sendLine("build", "rm -r build", shell) }.how)
            requests.value = emptyList()
            val next = """{"text":"ls","keys":["Enter"]}"""
            repeat(2) {
                val why = runCatching { pane.client.sendLine("build", "ls", shell) }.exceptionOrNull()
                assertEquals("Not sent: the line before it may still be at the shell's prompt.", why?.message, "$how, time ${it + 1}")
            }
            assertEquals(listOf(next, next) to emptyList<String>(), asked to pane.ran, "$how")
            // Somebody takes it away there.
            pane.client.sendKeys("build", keys = listOf("C-c"))
            pane.client.sendLine("build", "ls", shell)
            assertEquals(listOf("ls"), pane.ran, "$how")
        }
    }

    /** The app is told of a broken line at once, and the text can still be on its way into the pane then. */
    @Test
    fun `a text that is typed a moment after it has failed is not overlooked`() = runBlocking {
        for (gap in listOf(0L, 60, 120)) {
            val pane = Pane(loses = Left.MAYBE, lateMs = 150)
            assertFailsWith<HuginnClient.LeftAtPromptException> { pane.client.sendLine("build", "rm -r build", shell) }
            delay(gap)
            val why = runCatching { pane.client.sendLine("build", "ls", shell) }
            assertEquals("Not sent: the line before it may still be at the shell's prompt.", why.exceptionOrNull()?.message, "after $gap ms: $why")
            assertEquals(emptyList<String>(), pane.ran)
        }
    }

    @Test
    fun `a line that Claude Code takes again needs no look at the pane`() = runTest {
        val client = client(HttpStatusCode.Conflict to refusal, null, HttpStatusCode.OK to sent, HttpStatusCode.Conflict to refusal, HttpStatusCode.OK to sent, HttpStatusCode.OK to sent)
        assertFailsWith<HuginnClient.LeftAtPromptException> { client.sendLine("build", "ls -la", shell) }
        // It has taken that, so nothing is left of the first one when it ends once more.
        repeat(2) { client.sendLine("build", "ls -la", shell) }
        assertEquals(0 to listOf(whole, alone, whole, whole, alone, enter), looks to asked)
    }

    @Test
    fun `one that never got there holds up nothing`() = runTest {
        val pane = Pane(loses = Left.MAYBE, arrives = false)
        assertFailsWith<HuginnClient.LeftAtPromptException> { pane.client.sendLine("build", "rm -r build", shell) }
        repeat(2) { pane.client.sendLine("build", "ls", shell) }
        assertEquals(listOf("ls", "ls"), pane.ran)
        assertEquals(1, looks, "once it is known, nobody looks again")
    }

    /** Whether the next line is typed when [left] may stand at the prompt, and the pane shows [rows], with the cursor in the last of them. */
    private suspend fun goes(left: String, vararg rows: String, cursorX: Int = rows.last().length, width: Int = 80): Boolean {
        requests.value = emptyList()
        val shown = Screen(lines = rows.toList(), width = width, cursorX = cursorX, cursorY = rows.lastIndex)
        val client = client(HttpStatusCode.Conflict to refusal, null, HttpStatusCode.Conflict to refusal, HttpStatusCode.OK to sent, HttpStatusCode.OK to sent, shows = { shown })
        assertFailsWith<HuginnClient.LeftAtPromptException> { client.sendLine("build", left, shell) }
        return runCatching { client.sendLine("build", "make", shell) }.isSuccess.also { assertEquals(if (it) 5 else 3, asked.size, "$asked") }
    }

    @Test
    fun `whether it stands there is read off the pane`() = runTest {
        val line = "rm -r build"
        assertFalse(goes(line, "● pong", "\u001b[32m$\u001b[0m rm -r build", cursorX = 13), "it stands there")
        assertFalse(goes(line, "$ rm -r build/node_modules", cursorX = 13), "what the shell suggests behind it is not typed")
        assertFalse(goes(line, "~/a/long/way/here $ rm -r", "build"), "over two rows, and the blank between them is not drawn")
        assertFalse(goes("cat a-name-that-is-long", "$ cat a-na", "me-that-is", "-long"), "over three")
        assertFalse(goes("cd /srv\nmake all\n", "$ cd /srv", "> make all"), "the last one of several lines")
        assertTrue(goes(line, "$ "), "it is gone")
        assertTrue(goes(line, "$ rm -r build", "$ "), "it has run")
        assertTrue(goes("ls", "tools $ "), "the prompt has the same letters")
        assertTrue(goes("ls", "$ ls", "a.txt  tools", "$ "), "so has what a command says")
        assertFalse(goes("ls", "~/tools"), "where nobody can tell the two apart, it may stand there")
        assertTrue(goes(line, "● rm -r build", "❯\u00a0", cursorX = 2), "Claude Code is there again")
    }

    /** The cursor is told in columns, and a character can be none of them, one or two, and one or two in the text as well. */
    @Test
    fun `where the cursor is goes by the columns`() = runTest {
        val line = "echo LEFT"
        assertFalse(goes(line, "x \uDB82\uDCC7 $line", cursorX = 4 + line.length), "a prompt's picture that is two in the text")
        assertFalse(goes("echo cafe\u0301 LEFT", "$ echo cafe\u0301 LEFT", cursorX = 16), "an accent of its own")
        assertFalse(goes("echo 日本", "$ echo 日本 --help", cursorX = 11), "wide ones, and a suggestion behind them")
        assertTrue(goes(line, "$ $line", "\uDB82\uDCC7 $ ", cursorX = 4), "it has run")
    }

    /** `sleep 5`: it is on the row above, and the cursor waits under it. That is where it would be behind a text that fills the row, too. */
    @Test
    fun `a command that runs does not stand at the prompt any more`() = runTest {
        assertTrue(goes("sleep 5", "$ sleep 5", "", cursorX = 0))
        val fills = "echo " + "a".repeat(73)
        assertFalse(goes(fills, "$ $fills", "", cursorX = 0), "it goes on in the next row")
    }

    /** Nobody knows what stands there then. */
    @Test
    fun `a pane that cannot be looked at gets no line`() = runTest {
        var gone = true
        val client = client(
            HttpStatusCode.Conflict to refusal, null, HttpStatusCode.Conflict to refusal, HttpStatusCode.Conflict to refusal, HttpStatusCode.OK to sent, HttpStatusCode.OK to sent,
            shows = { if (gone) throw IOException("no route") else shell },
        )
        assertFailsWith<HuginnClient.LeftAtPromptException> { client.sendLine("build", "ls -la", shell) }
        assertEquals("no route", runCatching { client.sendLine("build", "make", shell) }.exceptionOrNull()?.message)
        val make = """{"text":"make","keys":["Enter"]}"""
        assertEquals(listOf(whole, alone, make), asked)
        gone = false
        client.sendLine("build", "make", shell)
        assertEquals(listOf(make, """{"text":"make"}""", enter), asked.drop(3))
    }

    // ------------------------------------------------------------ beside it

    @Test
    fun `a message is never sent so`() = runTest {
        assertFailsWith<HuginnClient.HuginnException> { client(HttpStatusCode.Conflict to refusal).sendKeys("build", text = "ls -la", keys = listOf("Enter")) }
        assertEquals(listOf(whole), asked)
    }

    @Test
    fun `the refusal keeps what the server says for a program`() = runTest {
        suspend fun refused(body: String) = assertFailsWith<HuginnClient.HuginnException> { client(HttpStatusCode.Conflict to body).sendKeys("build", text = "x") }
        assertEquals("shell" to false, refused(refusal).let { it.reason to it.typed })
        assertEquals("shell" to true, refused("""{"error":"no","reason":"shell","typed":true}""").let { it.reason to it.typed })
        for (older in listOf("""{"error":"no"}""", "no json at all", """{"error":"no","reason":{"a":1}}""")) refused(older).let {
            assertNull(it.reason, older)
            assertFalse(it.typed, older)
        }
        // A reason in another shape does not cost the sentence.
        assertEquals("no", refused("""{"error":"no","reason":{"a":1}}""").message)
    }
}
