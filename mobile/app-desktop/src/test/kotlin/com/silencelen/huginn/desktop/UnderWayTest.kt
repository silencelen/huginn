package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.BoxText
import com.silencelen.huginn.ui.composeMessage
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/**
 * A conversation that is left while a message of it is under way, and opened again. It was given up with its view: the message was neither sent nor in any box, or it went
 * without its files, and nobody said so.
 */
class UnderWayTest {
    /** The app with one chat in it, and a server. What the window's one thread does is done by [ui]. */
    private class Rig(running: Boolean) {
        private val window = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        val under = UnderWay()
        /** What the server says to a message, once it says something: for each one, and for all others. */
        val says = CompletableDeferred<suspend MockRequestHandleScope.() -> HttpResponseData>()
        val run = ByteChannel()
        val drafts = ConcurrentHashMap<String, String>()
        val got = CopyOnWriteArrayList<String>(); val said = CopyOnWriteArrayList<String>()
        @Volatile var streams = 0
        /** Whether the chat has it, and is at work; on what, in which mode, and how far its answer has come. */
        @Volatile var has = false
        @Volatile var works = running
        @Volatile var on = "pay the bill"
        @Volatile var mode = "ask"
        @Volatile var half = ""
        @Volatile var answer = ""
        /** What the chat has said before, as its record and its page have it, where that is not "good morning". */
        @Volatile var before = ""
        /** What the server says when it is asked for a message by its name. Null: it does not know of names. */
        @Volatile var gots: Boolean? = null
        /** Holds the chat's record, or the link is away when it is asked for. */
        @Volatile var record: CompletableDeferred<Unit>? = null
        /** Holds its page, and how often that was asked for meanwhile. */
        @Volatile var page: CompletableDeferred<Unit>? = null
        @Volatile var pages = 0
        @Volatile var away = false
        /** The link breaks as a run is to be followed. */
        @Volatile var cut = false
        /** What each file waits for, and what became of it. */
        val held = ConcurrentHashMap<String, CompletableDeferred<Unit>>(); val files = ConcurrentHashMap<String, String>()
        private val json = headersOf("Content-Type", listOf("application/json"))
        /** The name that each message goes with. */
        private val named = Regex(",\"mid\":\"[0-9a-f]{24}\"")
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { r ->
            val path = r.url.encodedPath
            if (path.endsWith("/uploads")) {
                val name = r.url.parameters["name"]!!; files[name] = "on its way"
                try { held[name]?.await() } catch (e: CancellationException) { files[name] = "given up"; throw e }
                files[name] = "up"
                return@mockTransport respond("""{"ok":true,"path":"/up/$name","bytes":1,"readable":true}""", HttpStatusCode.OK, json)
            }
            if (r.method == HttpMethod.Post) { got += "${path.substringAfterLast("/")}?${r.url.encodedQuery} ${r.body.toByteArray().decodeToString().replace(named, "")}"; return@mockTransport says.await()() }
            if (path.endsWith("/stream")) { streams++; if (away || cut) throw IOException("the link is away"); awaitCancellation() }
            if (path == "/v1/chats/c1") { record?.await(); if (away) throw IOException("the link is away") }
            if (path.endsWith("/transcript")) page?.let { pages++; it.await() }
            if (before.isNotEmpty() && !has) return@mockTransport respond(if (path.endsWith("/transcript")) """{"events":[{"seq":1,"kind":"user","ts":90,"text":"$before"},{"seq":2,"kind":"assistant","ts":91,"text":"Done."}]}"""
                else """{"id":"c1","title":"Budget","mode":"$mode","turns":1,"running":$works,"messages":[{"type":"user","text":"$before","ts":90},{"type":"assistant","text":"Done.","ts":91},{"type":"result","ts":92}]${if (gots != null && r.url.parameters["mid"] != null) ""","got":$gots""" else ""}}""", HttpStatusCode.OK, json)
            respond(when {
                path.endsWith("/transcript") -> """{"events":[{"seq":1,"kind":"user","ts":90,"text":"good morning"}${if (has) """,{"seq":2,"kind":"user","ts":100,"text":"pay the bill"}""" else ""}${if (answer.isNotEmpty()) """,{"seq":3,"kind":"assistant","ts":110,"text":"$answer"}""" else ""}],"nextOffset":${if (has) 9 else 0},"windowStart":0}"""
                path == "/v1/chats/c1" -> """{"id":"c1","title":"Budget","mode":"$mode","turns":1,"running":$works,"messages":[{"type":"user","text":"${if (works) on else "good morning"}"}]${if (works && half.isNotEmpty()) ""","seq":7,"partialText":"$half"""" else ""}}"""
                else -> """{"models":[]}"""
            }, HttpStatusCode.OK, json)
        })
        fun <T> ui(what: () -> T): T = runBlocking(window.coroutineContext) { what() }
        fun until(what: String, so: () -> Boolean) {
            val end = System.nanoTime() + 20_000_000_000
            while (!so()) { check(System.nanoTime() < end) { "never: $what ($got, drafts $drafts, said $said)" }; Thread.sleep(2) }
        }

        /** As the chat's view does it. */
        fun opens(key: String = "chat:c1", read: Boolean = true): Desk = ui {
            under.desk(key) { ended ->
                Desk(key.substringAfter(":"), key, client, window.coroutineContext, says = { said += it }, ended = ended,
                    toDraft = { k, puts -> drafts[k] = puts(drafts[k].orEmpty()) })
            }.also { desk ->
                if (key.startsWith("chat:") && desk.chat == null) desk.chat = ChatController(client, "c1", desk.scope, onRefusedSend = desk::back, saysAway = desk::saysAway)
                desk.opens(); desk.chat?.start()
            }
        }.also { desk -> desk.chat?.let { c -> until("the chat") { (c.detail.value != null || !read) && c.page.value != null } } }
        fun leaves(desk: Desk) = ui { desk.leaves() }
        /** Its run is over, and what is shown is the whole answer and nothing beside it. */
        fun ends(desk: Desk) = desk.chat!!.let { c ->
            until("its end is seen") { c.page.value?.events?.any { it.text == "It is paid." } == true && "[${c.partial.value}] ${c.activity.value} ${c.running.value} ${c.pendingSend.value}" == "[] null false null" }
        }
        fun sends(desk: Desk, words: String) = ui {
            desk.sends(words) { it.words = composeMessage(words, it.taken.markers); if (desk.chat != null) desk.chat!!.send(it.words).await() else { got += "${desk.name}: ${it.words}"; says.await() } }
        }
        fun attaches(desk: Desk, vararg names: String) { for (n in names) held[n] = CompletableDeferred(); ui { desk.files.attachFiles(names.map { File(dir, it).apply { writeText("x") } }) }; until("they are on their way") { names.all { files[it] != null } } }
        private val dir = Files.createTempDirectory("under-way").toFile()
        fun over() { window.cancel(); held.values.forEach { it.complete(Unit) }; dir.deleteRecursively() }

        val holds: suspend MockRequestHandleScope.() -> HttpResponseData = { respond("""{"ok":true,"queued":true,"position":1,"pendingId":"0123456789ab"}""", HttpStatusCode.Accepted, json) }
        val refuses: suspend MockRequestHandleScope.() -> HttpResponseData = { respond("""{"error":"this machine is asleep"}""", HttpStatusCode.Conflict, json) }
        val runs: suspend MockRequestHandleScope.() -> HttpResponseData = { has = true; works = true; respond(run, HttpStatusCode.OK, headersOf("Content-Type", listOf("text/event-stream"))) }
        val breaks: suspend MockRequestHandleScope.() -> HttpResponseData = { throw IOException("unexpected end of stream on http://localhost/...") }
        fun event(name: String, data: String = "{}") = runBlocking { run.writeStringUtf8("event: $name\ndata: $data\n\n"); run.flush() }
        /** What the server has got, what is in the draft, and what was said. */
        fun state() = "$got, [${drafts["chat:c1"].orEmpty().replace("\n", "|")}], $said"
    }
    private fun rig(running: Boolean = false, test: Rig.() -> Unit) = Rig(running).run { try { test() } finally { over() } }
    private val pays = """messages?stream=1 {"text":"pay the bill"}"""

    @Test
    fun `it goes on when its chat is left, and nothing of it stays`() = rig {
        val desk = opens(); sends(desk, "pay the bill"); until("it is with the server") { got.isNotEmpty() }
        leaves(desk); assertEquals(true, "chat:c1" in under)
        says.complete(runs); event("started")
        until("the link is given back") { run.isClosedForWrite && "chat:c1" !in under }
        assertEquals("[$pays], [], []", state())
        assertNotSame(desk, opens(), "it is over, and this is a new one")
    }

    /** What a chat only follows is given up with its view, as ever. */
    @Test
    fun `an answer that has begun is not followed any more`() = rig {
        val desk = opens(); sends(desk, "pay the bill"); says.complete(runs); event("started"); until("it has begun") { "chat:c1" !in under && desk.chat!!.activity.value == "thinking" }
        leaves(desk); until("the link is given back") { run.isClosedForWrite }
        assertEquals("[$pays], [], []", state())
    }

    @Test
    fun `one that is refused then is in the draft again, and that is said`() = rig {
        val desk = opens(); sends(desk, "pay the bill"); until("it is with the server") { got.isNotEmpty() }
        leaves(desk); drafts["chat:c1"] = "and then"; says.complete(refuses); until("it is back") { said.isNotEmpty() }
        assertEquals("[$pays], [pay the bill||and then], [“Budget”: Not sent: this machine is asleep]", state())
    }

    /** Its link breaks then: whether the server has it is looked up, as in a chat that is open. */
    @Test
    fun `one whose link breaks is in the draft again only if the server has not got it`() {
        for (arrived in listOf(true, false)) rig {
            val desk = opens(); sends(desk, "pay the bill"); until("it is with the server") { got.isNotEmpty() }
            leaves(desk); has = arrived; says.complete(breaks); until("it was looked up") { "chat:c1" !in under }
            assertEquals(if (arrived) "[$pays], [], []" else "[$pays], [pay the bill], [“Budget”: ${desk.chat!!.notice.value}]", state())
        }
    }

    @Test
    fun `one for a chat that is at work goes on as well`() = rig(running = true) {
        val desk = opens(); until("it runs") { desk.chat!!.running.value }
        sends(desk, "pay the bill"); until("it is with the server") { got.isNotEmpty() }
        leaves(desk); says.complete(refuses); until("it is back") { said.isNotEmpty() }
        assertEquals("""[messages? {"text":"pay the bill"}], [pay the bill], [“Budget”: Not sent: this machine is asleep]""", state())
    }

    /** It waits for its file as the chat is left. Its answer is followed where the chat is open again by then. */
    @Test
    fun `opened again it is the same one, and shows what becomes of the message`() = rig {
        val desk = opens(); attaches(desk, "plan.txt"); sends(desk, "pay the bill"); leaves(desk)
        val again = opens(); assertSame(desk, again)
        held.getValue("plan.txt").complete(Unit); until("it is with the server") { got.isNotEmpty() }
        assertEquals(true, "/up/plan.txt" in got[0])
        says.complete(runs); event("started"); event("delta", """{"text":"It is"}""")
        until("its answer is there") { again.chat!!.partial.value == "It is" && again.chat!!.running.value }
        answer = "It is paid."; works = false; event("done"); ends(again)
    }

    @Test
    fun `what comes back is in the box that is on the screen by then`() = rig {
        val desk = opens(); sends(desk, "pay the bill"); until("it is with the server") { got.isNotEmpty() }
        leaves(desk); val box = CopyOnWriteArrayList<String>(); ui { opensBox(desk, box) }
        says.complete(refuses); until("it is back") { box.isNotEmpty() }
        assertEquals("[pay the bill] $pays, [pay the bill], []", "$box ${state().removePrefix("[").replaceFirst("]", "")}", "nobody has to be told: the chat shows it")
    }
    private fun Rig.opensBox(desk: Desk, box: MutableList<String>) { assertSame(desk, under.desk("chat:c1") { error("a new one") }); desk.opens(); desk.box = { box += it("") } }

    /** They were sent as one after the other, and the first has a file to wait for. */
    @Test
    fun `two messages go as they were sent`() = rig {
        val desk = opens(); attaches(desk, "plan.txt"); sends(desk, "pay the bill"); leaves(desk)
        val again = opens(); sends(again, "and tell me"); Thread.sleep(200); assertEquals("[]", "$got")
        held.getValue("plan.txt").complete(Unit); until("the first is with the server") { got.isNotEmpty() }; Thread.sleep(200)
        assertEquals(1, got.size, "the second one waits for the answer to the first")
        says.complete(refuses); until("both are") { got.size == 2 }
        assertEquals("true true", "${"pay the bill" in got[0]} ${"and tell me" in got[1]}")
    }

    /** Each came back in front of the one before it: whoever had written three while the link was away found them the wrong way round. The last one is still on its way as the app is quit. */
    @Test
    fun `several that come back stand as they were sent, in front of what was typed since`() {
        for (quits in listOf(false, true)) rig {
            val desk = opens("sess:orchard"); attaches(desk, "plan.txt"); var box = ""; ui { desk.box = { puts -> box = puts(box) } }; val waits = CompletableDeferred<Unit>()
            fun say(words: String) = ui { desk.sends(words) { if (quits && words == "third") waits.await(); desk.back(words) } }
            listOf("first", "second", "third").forEach(::say); ui { box = "typed since"; drafts["sess:orchard"] = box }
            held.getValue("plan.txt").complete(Unit); until("they are back") { (if (quits) "second" else "third") in drafts.getValue("sess:orchard") }; ui { }
            if (quits) ui { under.drops() } else assertEquals(box, drafts["sess:orchard"]); waits.complete(Unit)
            assertEquals("first\n\nsecond\n\nthird\n\ntyped since", drafts["sess:orchard"], "quits $quits")
            // Sent again, they are not there any more, and the next one that comes back is the first.
            if (!quits) { ui { box = ""; drafts["sess:orchard"] = "" }; say("fourth"); until("it is back") { "fourth" in drafts.getValue("sess:orchard") }; assertEquals("fourth", drafts["sess:orchard"]) }
        }
    }

    /** A file that nobody has sent is given up with the box, whatever a message waits for. */
    @Test
    fun `what was not sent is given up, and does not go with the message`() = rig {
        val desk = opens("sess:orchard"); attaches(desk, "a.txt"); sends(desk, "pay the bill"); attaches(desk, "b.txt"); leaves(desk)
        until("it is given up") { files["b.txt"] == "given up" }; assertEquals("on its way", files["a.txt"])
        held.getValue("a.txt").complete(Unit); until("it is sent") { got.isNotEmpty() }
        assertEquals("true false", "${"/up/a.txt" in got[0]} ${"b.txt" in got[0]}")
    }

    @Test
    fun `a session's message goes to it by its new name`() = rig {
        val desk = opens("sess:orchard"); attaches(desk, "plan.txt"); sends(desk, "pay the bill"); leaves(desk)
        ui { under.renamed("orchard", "grove"); under.renamed("meadow", "field") }
        assertEquals("false true", "${"sess:orchard" in under} ${"sess:grove" in under}")
        assertSame(desk, opens("sess:grove")); held.getValue("plan.txt").complete(Unit); until("it is sent") { got.isNotEmpty() }
        assertEquals("grove", got[0].substringBefore(":"))
        ui { desk.back("pay the bill") }; assertEquals(mapOf("sess:grove" to "pay the bill"), drafts.toMap())
    }

    /** Whoever deletes a chat means what is on its way there, too: it does not go, and nothing of it is left behind. */
    @Test
    fun `nothing comes back from a chat that was deleted`() = rig {
        val desk = opens(); attaches(desk, "plan.txt"); sends(desk, "pay the bill"); leaves(desk)
        ui { under.deleted("chat:c1") }; assertEquals(false, "chat:c1" in under, "another one that is called the same has a desk of its own")
        held.getValue("plan.txt").complete(Unit); until("it is over") { !desk.sending }
        assertEquals("[], [], []", state())
        val other = opens(); assertNotSame(desk, other); sends(other, "pay the bill"); until("it is with the server") { got.isNotEmpty() }
        ui { under.deleted("chat:c1") }; leaves(other); says.complete(refuses); until("it is over") { !other.sending }
        assertEquals("[$pays], [], []", state())
    }

    /** The app is quit while the server is out of reach: nobody knows whether it gets there. It is kept once, with its file, and not written a second time by what is still running. */
    @Test
    fun `what is on its way at the end is given back as well`() = rig {
        val desk = opens(); attaches(desk, "plan.txt"); sends(desk, "pay the bill"); sends(desk, "and tell me")
        held.getValue("plan.txt").complete(Unit); until("the first is on its way") { got.isNotEmpty() }
        ui { under.drops() }; val kept = drafts.getValue("chat:c1")
        assertEquals("pay the bill, true, and tell me", "${kept.substringBefore("\n")}, ${"/up/plan.txt" in kept}, ${kept.substringAfterLast("\n")}")
        says.complete(refuses); until("it is over") { !desk.sending }; ui { under.drops() }
        assertEquals("1, [$kept]", "${got.size}, ${drafts.values}")
    }

    /** The app is quit. What waits does not go any more, or it would be there twice once it is written down. */
    @Test
    fun `what has not gone by the end is given back, and does not go`() = rig {
        val desk = opens("sess:orchard"); attaches(desk, "plan.txt"); sends(desk, "first"); sends(desk, "second")
        repeat(2) { ui { under.drops() }; assertEquals(mapOf("sess:orchard" to "first\n\nsecond"), drafts.toMap(), "once") }
        held.getValue("plan.txt").complete(Unit); until("it is over") { "sess:orchard" !in under }
        assertEquals("[]", "$got")
    }

    /** The link breaks in the middle of an answer, and the run is over before it can be followed again. Half of it stood there as if more were to come. */
    @Test
    fun `an answer that ends while the link is broken is read`() = rig {
        val desk = opens(); sends(desk, "pay the bill"); says.complete(runs); event("started"); event("delta", """{"text":"It is"}""")
        until("half of it is there") { desk.chat!!.partial.value == "It is" }
        answer = "It is paid."; works = false; run.close()
        ends(desk)
    }

    /**
     * Another device has begun a run by then: the server holds the message until that is over, and says so instead of streaming. The conversation has it, and until that was
     * read it stands there as being on its way: it was gone in between.
     */
    @Test
    fun `one that the server holds is not on its way any more`() = rig {
        val desk = opens(); sends(desk, "pay the bill"); val read = CompletableDeferred<Unit>(); page = read
        has = true; works = true; says.complete(holds)
        until("its page is asked for") { pages > 0 }
        assertEquals("pay the bill", desk.chat!!.pendingSend.value)
        read.complete(Unit)
        until("the chat has it") { "chat:c1" !in under && desk.chat!!.pendingSend.value == null && desk.chat!!.page.value?.events?.any { it.text == "pay the bill" } == true }
        until("the run it waits for is followed") { desk.chat!!.running.value }
        assertEquals("[$pays], [], []", state()); assertEquals(null, desk.chat!!.notice.value)
    }

    /**
     * Enter comes before the chat's record is read, which says then that it is at work. The run was followed at once, and what carried the message was cut off for it: it was
     * neither at the server nor in the box, and nobody said so.
     */
    @Test
    fun `one that is sent before the chat's record is read is not cut off by it`() {
        for (there in listOf(true, false)) rig(running = true) {
            on = "an older thing"; half = "half an answer"; record = CompletableDeferred(); val desk = opens(read = false)
            sends(desk, "pay the bill"); until("it is on its way") { got.isNotEmpty() }
            record!!.complete(Unit); until("the record is read") { desk.chat!!.detail.value != null }; Thread.sleep(200)
            assertEquals("true 0", "${desk.sending} $streams", "it is still on its way, and nothing is followed instead")
            has = there; says.complete(if (there) holds else refuses); until("it has an answer") { !desk.sending }
            if (!there) assertEquals("pay the bill this machine is asleep", "${drafts["chat:c1"]} ${desk.chat!!.notice.value}") else assertEquals("[$pays], [], []", state())
            until("the run is followed") { desk.chat!!.partial.value == "half an answer" }
        }
    }

    /** Another device puts the chat to work, in another mode, while a message from here waits for its file. */
    @Test
    fun `one that is opened again shows what the chat is by then`() {
        for (waits in listOf(false, true)) rig {
            val desk = opens(); if (waits) { attaches(desk, "plan.txt"); sends(desk, "pay the bill") }
            leaves(desk); works = true; on = "an older thing"; mode = "act"; half = "half an answer"
            val again = opens(); assertEquals(waits, desk === again)
            until("its run is seen, waiting $waits") { again.chat!!.partial.value == "half an answer" }
            assertEquals("true act", "${again.chat!!.running.value} ${again.chat!!.detail.value?.mode}")
        }
    }

    /** The server holds it, and the link is away for a moment just then: the chat was at work for ever, as nobody asked again. */
    @Test
    fun `a record that could not be read is no answer`() = rig {
        val desk = opens(); sends(desk, "pay the bill"); until("it is with the server") { got.isNotEmpty() }
        away = true; has = true; says.complete(holds); until("it has an answer") { !desk.sending }
        until("it was asked for in vain") { desk.chat!!.notice.value != null }; assertEquals(true, desk.chat!!.running.value)
        away = false; answer = "It is paid."
        ends(desk); assertEquals(1, got.size)
    }

    /** The link breaks once the run has begun, and once more as it is to be followed again. The message was put back into the box although the server has it. */
    @Test
    fun `a run that cannot be followed again at once is no refused message`() = rig {
        val desk = opens(); sends(desk, "pay the bill"); until("it is with the server") { got.isNotEmpty() }
        // Its page does not show it yet, so it still stands below that as being on its way.
        says.complete { works = true; respond(run, HttpStatusCode.OK, headersOf("Content-Type", listOf("text/event-stream"))) }; event("started"); until("it has begun") { desk.chat!!.activity.value == "thinking" }
        cut = true; run.close(); until("it was to be followed") { streams == 1 }; Thread.sleep(300)
        assertEquals("[$pays], [], []", state()); assertEquals("true pay the bill", "${desk.chat!!.running.value} ${desk.chat!!.pendingSend.value}")
        cut = false; until("it is followed") { streams == 2 }
        assertEquals("[$pays], [], []", state())
    }

    /**
     * The same words were said before, and answered. That they stand in the chat's record was taken for the answer to this one, and it was given up for it: it was neither at the
     * server nor in the box, and nobody said so.
     */
    @Test
    fun `the same words once more are not taken for the ones that were answered`() {
        for (read in listOf("before", "again", "while it is on its way")) for (knows in listOf(true, false)) for (how in listOf("refused", "broke")) rig {
            before = "pay the bill"; if (knows) gots = false; if (read == "while it is on its way") record = CompletableDeferred()
            var desk = opens(read = record == null); sends(desk, "pay the bill"); until("it is with the server") { got.isNotEmpty() }
            if (read == "again") { leaves(desk); desk = opens() }
            record?.let { it.complete(Unit); until("the record is read") { desk.chat!!.detail.value != null } }; Thread.sleep(200)
            val name = "$how, its record read $read, names known $knows"; assertEquals("true pay the bill", "${desk.sending} ${desk.chat!!.pendingSend.value}", name)
            says.complete(if (how == "refused") refuses else breaks); until("it is back ($name)") { !desk.sending }
            assertEquals("[$pays], [pay the bill], []", state(), name)
        }
    }

    /** The first one is stuck for longer than anybody waits for it. Each measured from its own Enter, so the third one went before the second had its answer. */
    @Test
    fun `the third one waits for the second, however long the first takes`() = runTest {
        val order = ArrayList<String>()
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { error("nothing is asked for") })
        val desk = Desk("orchard", "sess:orchard", client, StandardTestDispatcher(testScheduler), toDraft = { _, _ -> }, says = {}, ended = {})
        desk.opens()
        desk.sends("one") { order += "one goes"; delay(1_000_000); order += "one is over" }
        advanceTimeBy(500); desk.sends("two") { order += "two goes"; delay(8_000); order += "two is over" }
        advanceTimeBy(500); desk.sends("three") { order += "three goes"; delay(100); order += "three is over" }
        advanceUntilIdle()
        assertEquals("one goes, two goes, two is over, three goes, three is over, one is over", order.joinToString())
    }
}
