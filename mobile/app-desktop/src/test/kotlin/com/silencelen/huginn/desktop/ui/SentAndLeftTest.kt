package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import com.silencelen.huginn.data.DraftBook
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.ui.ScratchpadRules
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A message with a file is sent, and whoever sent it goes on to something else before the file is up, and comes back. The server does as huginn-appd does. Without the view it was
 * typed in it was a message of nobody's: the chat that was open again knew nothing of it, and what was done there got in its way.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class SentAndLeftTest {
    private fun file(name: String) = Files.createTempDirectory("huginn-files").resolve(name).toFile().apply { writeText("prune the pears"); deleteOnExit() }
    private fun chat(id: String, name: String, turns: Int = 1, running: Boolean = false) = """{"id":"$id","title":"$name","mode":"ask","host":"local","createdAt":1,"updatedAt":1,"turns":$turns,"running":$running,"pending":0,"claudeSessionId":"s-$id"}"""
    private fun lines(all: List<String>) = """{"events":[${all.mapIndexed { i, l -> """{"seq":${i + 1},"ts":${100 + i},$l}""" }.joinToString()}],"nextOffset":${40 + all.size},"windowStart":0}"""
    private val at = ServedWindow().apply {
        chosen = listOf(file("plan.txt"))
        chats = """{"chats":[${chat("c1", "orchard talk")},${chat("c2", "meadow talk")}]}"""
        for (c in listOf("c1", "c2")) { more["GET /v1/chats/$c"] = chat(c, "a talk"); more["GET /v1/chats/$c/transcript"] = lines(listOf(""""kind":"user","text":"good morning $c"""")); more["POST /v1/chats/$c/messages"] = "event: started\ndata: {}\n\n" }
    }

    /** The first chat on the server: one message runs, what comes while it does waits, and Stop drops that. */
    private inner class Talk {
        private val said = CopyOnWriteArrayList(listOf(""""kind":"user","text":"good morning c1""""))
        @Volatile var waits: String? = null; private set
        @Volatile private var runs = false; private val over = CountDownLatch(1)
        fun ends(answer: String?) { if (waits != null) { waits = null; said += """"kind":"system","noteId":"n1","text":"Stopped: 1 message that was waiting was not sent"""" }; if (answer != null) said += """"kind":"assistant","text":"$answer""""; runs = false; over.countDown() }
        fun begins(words: String) { said += """"kind":"user","text":"$words""""; runs = true }
        init {
            at.answers = { what, query, body -> when (what) {
                "POST /v1/chats/c1/messages" -> words(body).let { w ->
                    if (runs) { waits = w; 202 to """{"ok":true,"queued":true,"position":1,"pendingId":"0123456789ab"}""" }
                    else { begins(w); if ("stream=1" in query) 200 to "event: started\ndata: {}\n\n" else 202 to """{"ok":true,"running":true}""" }
                }
                "POST /v1/chats/c1/cancel" -> { ends(null); 200 to """{"ok":true}""" }
                "GET /v1/chats/c1" -> 200 to chat("c1", "orchard talk", running = runs)
                "GET /v1/chats/c1/stream" -> { over.await(30, TimeUnit.SECONDS); 200 to "event: done\ndata: {}\n\n" }
                "GET /v1/chats/c1/transcript" -> 200 to lines(said + listOfNotNull(waits?.let { """"kind":"user","text":"$it","queued":true,"pendingId":"0123456789ab"""" }))
                else -> null
            } }
        }
    }

    private fun words(body: String) = Regex("\"(?:text|message|content)\":\"(.*?)\"").find(body)?.groupValues?.get(1).orEmpty().substringBefore("[").replace("\\n", "").trim()
    /** What was said to whom, with the files that went with it. */
    private fun sent() = at.asked.filter { "/keys" in it || "/messages" in it }.map { a ->
        "${a.substringAfter("/v1/").substringAfter("/").substringBefore("/")}: ${words(a)}${Regex("/up/(\\w+)\\.txt").findAll(a).joinToString("") { "+" + it.groupValues[1] }}"
    }
    private fun WindowRig.ui(what: () -> Unit) { test.runOnUiThread { what() } }
    private fun WindowRig.fast(ps: List<LastPress>) = ui { ps.forEach { p -> eventsOf(p).forEach { at.goes(this, it) } } }
    private fun WindowRig.says(words: String) { fast(lastWords(words) + LastPress(Key.Enter)); frames(6) }
    private fun WindowRig.shows(what: String, words: String) = until(what) { frames(2); words in at.screen(this) }
    /** All of these are on the screen, or it is said what is there instead. */
    private fun WindowRig.seen(vararg words: String) {
        val end = System.nanoTime() + 20_000_000_000
        while (words.any { it !in at.screen(this) }) { check(System.nanoTime() < end) { "never: ${words.toList()}. There is: ${at.screen(this)}. Said: ${lost()}. Boxes: ${store.drafts.drafts.value}" }; frames(4); Thread.sleep(2) }
    }

    /** [words] and a file are sent in what is open. The file waits for what this gives back. */
    private fun WindowRig.withFile(words: String = "pears"): CountDownLatch {
        frames(40); val up = CountDownLatch(1).also { at.fileHeld = it }; val before = sent(); val asked = at.asked.count { "/v1/uploads" in it }
        at.presses(this, hasContentDescription("Attach files")); until("the file is on its way") { at.asked.count { "/v1/uploads" in it } > asked }
        says(words); assertEquals(before, sent(), "it waits for its file")
        return up
    }
    private val roads = listOf<Pair<String, (WindowRig.() -> Unit)?>>("not left" to null, "another view and back" to { store.openView(View.SESSIONS) }, "another chat and back" to { store.openChat("c2") })
    /** For each road: the first chat is open, [first] is done there, it is left and opened again, and [then]. */
    private fun <T> eachRoad(first: WindowRig.() -> T, then: WindowRig.(String, T) -> Unit) { for ((name, leaves) in roads) at.open(View.CHATS) {
        runBlocking { store.refreshChats() }; ui { store.openChat("c1") }; shows("it is open", "good morning c1"); val had = first()
        if (leaves != null) { ui { leaves() }; frames(20); ui { store.openChat("c1") }; frames(40); shows("it is open again", "good morning c1") }
        then(name, had)
    } }

    @Test
    fun `a new chat is not deleted under its first message`() {
        val new = """{"id":"c1","title":"","mode":"ask","host":"local","createdAt":1,"updatedAt":1,"turns":0,"running":false,"pending":0}"""
        val there = ConcurrentHashMap(mapOf("c1" to new, "c2" to chat("c2", "meadow talk")))
        at.answers = { what, query, _ -> when {
            what == "DELETE /v1/chats/c1" && query == "ifEmpty=1" -> { there.remove("c1"); 200 to """{"ok":true}""" }
            "/v1/chats/c1" in what && !there.containsKey("c1") -> 404 to """{"error":"no such chat"}"""
            what == "GET /v1/chats" -> 200 to """{"chats":[${there.values.joinToString()}]}"""
            what == "GET /v1/chats/c1" -> 200 to new
            what == "GET /v1/chats/c1/transcript" -> 409 to """{"error":"this chat has not run yet"}"""
            else -> null
        } }
        at.open(View.CHATS) {
            runBlocking { store.refreshChats() }; ui { store.openChat("c1") }; val up = withFile()
            ui { store.openChat("c2") }; frames(20); Thread.sleep(300); runBlocking { store.refreshChats() }
            assertEquals("[c1, c2]", "${store.chats.value.map { it.id }.sorted()}")
            up.countDown(); until("it is sent") { sent().isNotEmpty() }
            assertEquals("[c1: pears+plan]", "${sent()}")
        }
    }

    @Test
    fun `what becomes of it is seen where the chat is open again`() {
        lateinit var talk: Talk
        eachRoad(first = { talk = Talk(); withFile() }) { road, up ->
            up.countDown(); shows("the message ($road)", "pears"); talk.ends("They are pruned"); shows("the answer ($road)", "They are pruned")
            assertEquals("[c1: pears+plan]", "${sent()}", road)
        }
    }

    /** The server has it by then, and its run has begun. */
    @Test
    fun `and where it is opened again later`() = at.open(View.CHATS) {
        val talk = Talk(); ui { store.openChat("c1") }; val up = withFile()
        ui { store.openView(View.SESSIONS) }; frames(20); up.countDown(); until("the server has it") { sent().isNotEmpty() }; Thread.sleep(200)
        ui { store.openChat("c1") }; shows("the message", "pears"); talk.ends("They are pruned"); shows("the answer", "They are pruned")
    }

    /** One that nobody saw waiting was written a second time, or stood in the box again while it ran. */
    @Test
    fun `the next message goes once, and after it`() {
        lateinit var talk: Talk
        eachRoad(first = { talk = Talk(); withFile() }) { road, up ->
            says("plums"); Thread.sleep(300); assertEquals("[]", "${sent()}", road)
            up.countDown(); until("both are with the server ($road)") { talk.waits != null }; frames(40)
            assertEquals("[c1: pears+plan, c1: plums], []", "${sent()}, [${store.drafts["chat:c1"]}]", road); assertEquals("plums", talk.waits)
            talk.ends("They are pruned")
        }
    }

    @Test
    fun `one that waits at the server is seen, and offered again when that is stopped`() {
        lateinit var talk: Talk
        eachRoad(first = { talk = Talk().apply { begins("figs") }; ui { store.openView(View.SESSIONS) }; frames(20); ui { store.openChat("c1") }; frames(20); shows("it is at work", "figs"); withFile() }) { road, up ->
            up.countDown(); until("the server has it ($road)") { talk.waits == "pears" }; shows("it is seen ($road)", "pears")
            at.presses(this, hasText("Stop") and hasClickAction()); until("it is stopped ($road)") { talk.waits == null }; shows("it is offered ($road)", "Put it back in the message box")
        }
    }

    @Test
    fun `one that is refused is in its box again, whatever is typed there meanwhile`() {
        at.answers = { what, _, _ -> if (what == "POST /v1/chats/c1/messages") 409 to """{"error":"this machine is asleep"}""" else null }
        eachRoad(first = { withFile() }) { road, up ->
            fast(lastWords("so")); frames(20); up.countDown(); until("it is back ($road)") { "pears" in store.drafts["chat:c1"] }
            fast(lastWords("on")); frames(20)                                           // not drawn in between
            assertEquals("pears with its file, soon", store.drafts["chat:c1"].let { "${words("\"text\":\"${it.replace("\n", "")}\"")} ${if ("/up/plan.txt" in it) "with its file" else "alone"}, ${it.substringAfterLast("\n")}" }, road)
        }
    }

    @Test
    fun `and so is a session's`() {
        for (left in listOf(false, true)) at.open {
            at.no = """{"error":"not now"}"""; ui { store.openSession("orchard") }; val up = withFile()
            if (left) { ui { store.openSession("meadow") }; frames(20); ui { store.openSession("orchard") }; frames(40) }
            fast(lastWords("so")); frames(20); up.countDown(); until("it is back") { "pears" in store.drafts["sess:orchard"] }; fast(lastWords("on")); frames(20)
            val now = store.drafts["sess:orchard"]; assertEquals("true true true, []", "${now.startsWith("pears")} ${"/up/plan.txt" in now} ${now.endsWith("soon")}, [${store.drafts["sess:meadow"]}]")
        }
    }

    /** A page that was chosen for the next one while the first still waited went with that, or was taken away as that went. */
    @Test
    fun `the page of the next message stays`() {
        val key = ScratchpadRules.chatRefKey("c1")
        eachRoad(first = { withFile() }) { road, up ->
            ui { store.setPadRef(key, "p2") }; frames(6); up.countDown(); until("it is sent") { sent().isNotEmpty() }; frames(20)
            assertEquals("p2, false", "${store.padRefs.value[key]}, ${at.asked.any { "p2" in it }}", road)
        }
    }

    @Test
    fun `each goes where it was typed`() = at.open(View.CHATS) {
        runBlocking { store.refreshChats() }; val all = ArrayList<CountDownLatch>()
        for ((open, words) in listOf<Pair<() -> Unit, String>>({ store.openChat("c1") } to "pears", { store.openChat("c2") } to "plums", { store.openSession("orchard") } to "figs", { store.openSession("meadow") } to "nuts")) {
            at.chosen = listOf(file("$words.txt")); ui { open() }; all += withFile(words)
        }
        ui { store.openView(View.STATUS) }; frames(20); all.reversed().forEach { it.countDown() }; until("all are sent") { sent().size > 3 }; Thread.sleep(300)
        assertEquals("[c1: pears+pears, c2: plums+plums, meadow: nuts+nuts, orchard: figs+figs]", "${sent().sorted()}"); assertEquals(emptyMap(), store.drafts.drafts.value.filterValues { it.isNotEmpty() })
    }

    @Test
    fun `a session that has another name by then gets it`() = at.open {
        at.answers = { what, _, _ -> if (what == "POST /v1/sessions/orchard/rename") { at.sessions = listOf(ServedWindow.Row("grove"), ServedWindow.Row("meadow")); 200 to """{"ok":true,"name":"grove"}""" } else null }
        ui { store.openSession("orchard") }; val up = withFile()
        at.menuOf(this, "orchard"); at.inMenu(this, "Rename…"); frames(20)
        fast(listOf(LastPress(Key.A, ctrl = true)) + lastWords("grove") + LastPress(Key.Enter)); until("it is called that") { frames(4); store.sessionName.value == "grove" }
        up.countDown(); until("it is sent") { sent().isNotEmpty() }
        assertEquals("[grove: pears+plan]", "${sent()}")
    }

    /** As the server does it with a message that says when its session began, where another one is called that. */
    private fun replaced(what: String, query: String): Pair<Int, String>? {
        val name = what.removePrefix("POST /v1/sessions/").removeSuffix("/keys"); val since = Regex("createdAt=(\\d+)").find(query)?.groupValues?.get(1) ?: return null
        return if (at.sessions.any { it.name == name && "${it.since}" != since }) 409 to """{"error":"'$name' has ended, and another session is called that now. Nothing was done to that one.","reason":"replaced"}""" else null
    }

    /** Renamed here, and the server's answer is still on its way, or renamed on another device. It was said to have ended, and nobody had the words. */
    @Test
    fun `and so it does where the app does not know of that name yet`() {
        for (here in listOf(true, false)) for (left in listOf(false, true)) for (asleep in listOf(false, true)) at.open {
            val name = "renamed here $here, left $left, asleep $asleep"; val answer = CountDownLatch(1); val before = ServedWindow.Row("orchard", since = 7); at.sessions = listOf(before, ServedWindow.Row("meadow")); at.news(this)
            fun renames() { at.sessions = listOf(ServedWindow.Row("grove", since = 7), ServedWindow.Row("meadow")) }
            at.answers = { what, query, _ -> when {
                what == "POST /v1/sessions/orchard/rename" -> { renames(); answer.await(20, TimeUnit.SECONDS); 200 to """{"ok":true,"name":"grove"}""" }
                asleep && what == "POST /v1/sessions/grove/keys" -> 409 to """{"error":"that machine is asleep"}"""
                else -> replaced(what, query)
            } }
            ui { store.openSession("orchard") }; val up = withFile()
            if (here) { at.menuOf(this, "orchard"); at.inMenu(this, "Rename…"); frames(20); fast(listOf(LastPress(Key.A, ctrl = true)) + lastWords("grove") + LastPress(Key.Enter)); until("the server has renamed it ($name)") { frames(2); before !in at.sessions } } else renames()
            if (left) { ui { store.openSession("meadow") }; frames(20) }
            up.countDown(); until("it has an end ($name): ${sent()}, ${store.drafts.drafts.value}") { frames(4); if (asleep) lost().isNotEmpty() else sent().any { it.startsWith("grove") } }
            answer.countDown(); if (here) until("its name is known ($name)") { frames(4); store.sessions.value.any { it.name == "grove" } }; frames(20)
            val said = if (asleep) "“orchard” is called “grove” now. What you typed for it was not sent: “pears" else ""
            assertEquals("[orchard: pears+plan, grove: pears+plan], [], true", "${sent()}, ${store.drafts.drafts.value.values.filter { it.isNotEmpty() }}, ${lost().startsWith(said) && lost().isEmpty() != asleep}", "$name: ${lost()}")
        }
    }

    /**
     * What is typed before the answer to the rename is here was for a name that nothing read any more by then. And the list can have the new one sooner: somebody has opened that and typed there.
     * The box of the old name says once more what it holds as it goes: the next session with that name had it in its box.
     */
    @Test
    fun `half a thought goes along with its session`() {
        for (there in listOf("", "and one there")) at.open {
            at.sessions = listOf(ServedWindow.Row("orchard"), ServedWindow.Row("meadow")); at.news(this)
            val answer = CountDownLatch(1); at.answers = { what, _, _ -> if (what == "POST /v1/sessions/orchard/rename") { at.sessions = listOf(ServedWindow.Row("grove"), ServedWindow.Row("meadow")); answer.await(20, TimeUnit.SECONDS); 200 to """{"ok":true,"name":"grove"}""" } else null }
            ui { store.openSession("orchard") }; frames(40)
            at.menuOf(this, "orchard"); at.inMenu(this, "Rename…"); frames(20); fast(listOf(LastPress(Key.A, ctrl = true)) + lastWords("grove") + LastPress(Key.Enter)); until("the server has renamed it") { frames(2); at.sessions.any { it.name == "grove" } }
            frames(20); fast(lastWords("half a")); store.drafts.set("sess:grove", there); if (there.isEmpty()) answer.countDown(); fast(lastWords(" thought")); answer.countDown(); until("its name is known") { frames(1); store.sessionName.value == "grove" }
            frames(20); if (there.isEmpty()) fast(lastWords(" and more")); frames(20)
            assertEquals("[], [half a thought${if (there.isEmpty()) " and more" else "|$there"}]", "[${store.drafts["sess:orchard"]}], [${store.drafts["sess:grove"].replace("\n", "|")}]")
        }
    }

    /** It is on the card that says so, and the next session with the name does not find it in its box. */
    @Test
    fun `half a thought for a session that has ended is in no box`() = at.open {
        ui { store.openSession("orchard") }; frames(40); fast(lastWords("half a thought")); frames(10)
        at.sessions = listOf(ServedWindow.Row("meadow")); at.news(this); ui { store.noteSessionEnded("orchard", "orchard") }; frames(40)
        assertEquals("[], half a thought", "[${store.drafts["sess:orchard"]}], ${store.sessionEnded.value?.typed}")
    }

    /** Renamed, and the next one begins with the old name before the answer is here. Two rows of one name are an error of the list's own. */
    @Test
    fun `another one begins with the old name at once`() = at.open {
        val answer = CountDownLatch(1); at.sessions = listOf(ServedWindow.Row("orchard", since = 7), ServedWindow.Row("meadow")); at.news(this)
        val now = listOf(ServedWindow.Row("grove", since = 7), ServedWindow.Row("orchard", since = 9), ServedWindow.Row("meadow"))
        at.answers = { what, _, _ -> if (what == "POST /v1/sessions/orchard/rename") { at.sessions = now; answer.await(20, TimeUnit.SECONDS); 200 to """{"ok":true,"name":"grove"}""" } else null }
        ui { store.openSession("orchard") }; frames(40)
        at.menuOf(this, "orchard"); at.inMenu(this, "Rename…"); frames(20); fast(listOf(LastPress(Key.A, ctrl = true)) + lastWords("grove") + LastPress(Key.Enter)); until("the server has renamed it") { frames(2); at.sessions === now }
        at.news(this); answer.countDown(); until("its name is known") { frames(1); store.sessionName.value == "grove" }; frames(20)
        assertEquals("[grove 7, orchard 9, meadow 1]", "${store.sessions.value.map { "${it.name} ${it.createdAt}" }}")
    }

    /** The session has ended, and the next one has its name and is open. What is sent there waited for the file of the one before, and had that one's words in its box. */
    @Test
    fun `the next session waits for nothing of the one before`() {
        for (quits in listOf(false, true)) at.open {
            at.sessions = listOf(ServedWindow.Row("orchard", since = 1), ServedWindow.Row("meadow")); at.news(this); at.answers = { what, query, _ -> replaced(what, query) }
            ui { store.openSession("orchard") }; val up = withFile(); ui { store.openSession("meadow") }; frames(20)
            at.sessions = listOf(ServedWindow.Row("orchard", since = 2), ServedWindow.Row("meadow")); at.news(this); ui { store.openSession("orchard") }; frames(20)
            says("plums"); until("it goes at once") { frames(2); sent().isNotEmpty() }; assertEquals("[orchard: plums]", "${sent()}")
            // Quit before its answer is there, the app keeps it as well.
            until("its answer is there") { frames(2); "sess:orchard" !in store.underWay }
            if (quits) ui { store.underWay.drops() } else up.countDown()
            seen("“orchard” has ended", "pears"); assertEquals("[], 1", "[${store.drafts["sess:orchard"]}], ${store.notSent.all.value.size}", "the app is quit $quits")
        }
    }

    /** They did not go, for another reason than that, and the next one has its name by then, in front of whoever sent them: they were in that one's box, or in its draft as the app was quit. */
    @Test
    fun `whatever the reason is, the next session does not get the words`() {
        for (quits in listOf(false, true)) at.open {
            at.sessions = listOf(ServedWindow.Row("orchard", since = 1), ServedWindow.Row("meadow")); at.news(this)
            at.answers = { what, _, _ -> if (what == "POST /v1/sessions/orchard/keys") 409 to """{"error":"that machine is asleep"}""" else null }
            ui { store.openSession("orchard") }; val up = withFile()
            at.sessions = listOf(ServedWindow.Row("orchard", since = 2), ServedWindow.Row("meadow")); at.news(this); frames(20)
            if (quits) ui { store.underWay.drops() } else up.countDown()
            seen("“orchard” has ended", "pears"); assertEquals("[], 1", "[${store.drafts["sess:orchard"]}], ${store.notSent.all.value.size}", "the app is quit $quits")
        }
    }

    /** Its card is there, and the person has gone on to something else. Put onto that, the words went with it as the next session was opened, and nobody had read them. */
    @Test
    fun `what comes back to a card that nobody looks at is said`() = at.open {
        ui { store.openSession("orchard") }; val up = withFile(); says("plums")
        at.sessions = listOf(ServedWindow.Row("meadow")); at.news(this); ui { store.noteSessionEnded("orchard", "orchard") }; frames(20); ui { store.openView(View.CHATS) }; frames(20)
        up.countDown(); until("both are said: ${lost()}") { frames(4); store.notSent.all.value.size == 2 }; ui { store.openSession("meadow") }; frames(20); seen("“orchard” has ended", "pears")
        assertEquals("[pears, plums]", "${store.drafts.notSent.with(emptyMap()).values.map { it.take(5) }}", "and the next start has them")
    }

    /** What is said of words that no box has any more. */
    private fun WindowRig.lost() = store.notSent.all.value.joinToString(" | ") { it.line }

    /** There is nobody to get it, and no box to put it back into. The words stand where it is said that the session has ended, or are said. */
    @Test
    fun `one for a session that has ended is not lost`() {
        for (known in listOf(true, false)) for (left in listOf(false, true)) at.open {
            at.sessions = listOf(ServedWindow.Row("orchard"), ServedWindow.Row("meadow")); at.news(this)
            ui { store.openSession("orchard") }; val up = withFile(); if (left) { ui { store.openSession("meadow") }; frames(20) }
            // What its view says once the server knows of no such session any more.
            fun noticed() { if (!left) ui { store.noteSessionEnded("orchard", "orchard") }; frames(20) }
            at.sessions = listOf(ServedWindow.Row("meadow")); at.news(this); if (known) noticed()
            up.countDown(); until("the server was asked") { sent().isNotEmpty() }
            if (!known) { until("it is back") { left || "pears" in lost() }; noticed() }
            until("its words are seen (known $known, left $left): ${lost()} ${store.sessionEnded.value}") { frames(4); "pears" in at.screen(this) }
            assertEquals("[orchard: pears+plan], []", "${sent()}, [${store.drafts["sess:orchard"]}]", "known $known, left $left")
        }
    }

    /** It ends while the message waits for its file, and another one is called the same by the time that is up. */
    @Test
    fun `the next session of that name gets nothing of it`() {
        for (here in listOf(true, false)) at.open {
            val typed = CopyOnWriteArrayList<String>(); at.sessions = listOf(ServedWindow.Row("orchard", since = 1), ServedWindow.Row("meadow")); at.news(this)
            at.answers = { what, query, body -> if (what != "POST /v1/sessions/orchard/keys") null else if ("createdAt" in query && at.sessions.none { it.name == "orchard" && "createdAt=${it.since}" in query })
                409 to """{"error":"'orchard' has ended, and another session is called that now. Nothing was done to that one.","reason":"replaced"}""" else { typed += "$query ${words(body)}"; null } }
            ui { store.openSession("orchard") }; frames(20); says("plums"); until("it is typed") { typed.isNotEmpty() }
            assertEquals("[ plums]", "$typed", "what goes at once goes as ever")
            val up = withFile(); ui { store.openSession("meadow") }; frames(20)
            if (here) runBlocking { store.killSessions(listOf("orchard"), mapOf("orchard" to 1L)) }
            at.sessions = listOf(ServedWindow.Row("orchard", since = 2), ServedWindow.Row("meadow")); at.news(this); up.countDown()
            if (here) { Thread.sleep(1_000); frames(20); assertEquals(1, sent().size, "whoever ends it means what waits for it as well") }
            else until("its words are seen: ${lost()}") { frames(4); "pears" in at.screen(this) }
            assertEquals("[ plums], []", "$typed, [${store.drafts["sess:orchard"]}]", "ended here $here")
        }
    }

    /** Nobody can open its box any more. */
    @Test
    fun `one for a chat that was deleted on another device is said`() = at.open(View.CHATS) {
        runBlocking { store.refreshChats() }; ui { store.openChat("c1") }; val up = withFile(); ui { store.openChat("c2") }; frames(20)
        at.answers = { what, _, _ -> if ("/v1/chats/c1" in what) 404 to """{"error":"no such chat"}""" else null }; up.countDown()
        until("its words are seen: ${lost()}") { frames(4); "pears" in at.screen(this) }
        assertEquals("[c1: pears+plan], []", "${sent()}, [${store.drafts["chat:c1"]}]")
    }

    /** Two of them: what was said of the second took the place of the first one's words, and nothing else had those. Each stays until somebody has read it. */
    @Test
    fun `what no box has any more stays until it is read, one after the other`() = at.open(View.CHATS) {
        runBlocking { store.refreshChats() }; ui { store.openChat("c1") }; val up = withFile("pears"); says("plums"); ui { store.openChat("c2") }; frames(20)
        at.answers = { what, _, _ -> if ("/v1/chats/c1" in what) 404 to """{"error":"no such chat"}""" else null }; up.countDown()
        // Where both were in the box again before the server was asked, they are said in one.
        fun all() = store.notSent.all.value
        until("both are said") { frames(4); all().flatMap { it.words.lines() }.count { it == "pears" || it == "plums" } == 2 }; frames(20)
        val two = all().size == 2; assertEquals("true ${!two}", "${"pears" in at.screen(this)} ${"plums" in at.screen(this)}"); ui { store.noteAction("Something else went wrong.") }; frames(20); assertEquals(true, "pears" in at.screen(this), "and nothing takes its place")
        assertEquals("pears true", store.notSent.all.value[0].words.let { "${it.substringBefore("\n")} ${"/up/plan.txt" in it}" }, "with its file")
        if (two) { at.presses(this, hasText("Dismiss") and hasClickAction()); frames(20); assertEquals("false true", "${"pears" in at.screen(this)} ${"plums" in at.screen(this)}", "the next one is there then"); Thread.sleep(510) }
        at.presses(this, hasText("Dismiss") and hasClickAction()); frames(20); assertEquals("false 0", "${"plums" in at.screen(this)} ${store.notSent.all.value.size}")
    }

    /** The session ended, and another one is called the same. Nothing of the first is for that, its page neither, also where it is open by then: one Enter would send it there. */
    @Test
    fun `the next session does not get the page of the one before`() {
        for (open in listOf(true, false)) at.open {
            at.sessions = listOf(ServedWindow.Row("orchard", since = 1), ServedWindow.Row("meadow")); at.news(this); val key = ScratchpadRules.sessionRefKey("orchard")
            at.answers = { what, query, _ -> replaced(what, query) }
            ui { store.openSession("orchard"); store.setPadRef(key, "p1") }; val up = withFile(); ui { store.openSession("meadow") }; frames(20)
            at.sessions = listOf(ServedWindow.Row("orchard", since = 2), ServedWindow.Row("meadow")); at.news(this); if (open) { ui { store.openSession("orchard") }; frames(40) }
            up.countDown(); seen("has ended"); frames(20)
            assertEquals("false, null, 1", "${"pears" in store.drafts["sess:orchard"]}, ${store.padRefs.value[key]}, ${store.notSent.all.value.size}", "the next one open $open")
        }
    }

    /** It closes with its view, and says "no files" as it does. What was typed in the next box by then went back into the one before, and on Enter was sent there. */
    @Test
    fun `the window for choosing files closes with its view, and takes nothing from the next one`() {
        for (chats in listOf(true, false)) for (drawn in listOf(0, 20)) {
            var closes: (() -> Unit)? = null
            at.chooser = { done -> val now by rememberUpdatedState(done); DisposableEffect(Unit) { closes = { now(emptyList()) }; onDispose { } } }
            at.open(if (chats) View.CHATS else View.SESSIONS) {
                ui { if (chats) store.openChat("c1") else store.openSession("orchard") }; frames(40)
                at.presses(this, hasContentDescription("Attach files")); check(closes != null) { "nobody asked for files" }
                ui { if (chats) store.openChat("c2") else store.openSession("meadow") }; frames(1 + drawn); ui { closes!!() }
                frames(20); says("plums"); until("it is sent") { frames(2); sent().isNotEmpty() }
                assertEquals("[${if (chats) "c2" else "meadow"}: plums], []", "${sent()}, ${store.drafts.drafts.value.values.filter { it.isNotEmpty() }}", "drawn $drawn")
            }
        }
    }

    /** It carries nothing but itself, and the file was thrown away as it went. */
    @Test
    fun `a file that was chosen beside a shell command is for the next message`() = at.open {
        ui { store.openSession("orchard") }; frames(40); val up = CountDownLatch(1).also { at.fileHeld = it }
        at.presses(this, hasContentDescription("Attach files")); until("the file is on its way") { at.asked.any { "/v1/uploads" in it } }
        fast(listOf(LastPress(Key.One, '!')) + lastWords("ls") + LastPress(Key.Enter)); until("the command is sent, and waits for nothing") { frames(2); sent().isNotEmpty() }
        up.countDown(); frames(20); says("pears"); until("the message is sent") { sent().size > 1 }
        assertEquals("[orchard: ls, orchard: pears+plan]", "${sent()}".replace("!ls", "ls"))
    }

    /** It stood nowhere: the box was empty, and the server had not got it. */
    @Test
    fun `what has not gone when the app is quit is in its box the next time`() = at.open(View.CHATS) {
        ui { store.openChat("c1") }; val up = withFile(); ui { store.openSession("orchard") }; frames(20); says("figs"); until("figs are sent, and the app knows it") { sent().isNotEmpty() && "sess:orchard" !in store.underWay }
        fast(lastWords("half")); store.flushWords()
        val next = DraftBook(store.settings, store.scope).also { runBlocking { it.load() } }
        assertEquals(mapOf("chat:c1" to "pears", "sess:orchard" to "half"), next.drafts.value.filterValues { it.isNotEmpty() })
        up.countDown(); Thread.sleep(500); assertEquals("[orchard: figs]", "${sent()}", "and it does not go as well")
    }
}
