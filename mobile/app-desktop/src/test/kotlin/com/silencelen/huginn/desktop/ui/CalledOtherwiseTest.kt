package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import com.silencelen.huginn.desktop.ui.ServedWindow.Row
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

/** "No such session" is said of a name. The one that had it may have another name now, or be over, and the next one may have its name. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class CalledOtherwiseTest {
    private val at = ServedWindow().apply { chosen = listOf(Files.createTempDirectory("huginn-files").resolve("plan.txt").toFile().apply { writeText("prune the pears"); deleteOnExit() }) }
    private fun WindowRig.ui(what: () -> Unit) { test.runOnUiThread { what() } }
    private fun WindowRig.fast(ps: List<LastPress>) = ui { ps.forEach { p -> eventsOf(p).forEach { at.goes(this, it) } } }
    private fun WindowRig.there(vararg them: Pair<String, Long>, told: Boolean = true) { at.sessions = them.map { (name, since) -> Row(name, since = since) } + Row("meadow"); if (told) at.news(this) }
    private fun WindowRig.named(next: String) { at.menuOf(this, "orchard"); at.inMenu(this, "Rename…"); frames(20); fast(listOf(LastPress(Key.A, ctrl = true)) + lastWords(next) + LastPress(Key.Enter)) }
    private fun WindowRig.texts() = store.drafts.drafts.value.filterValues { it.isNotEmpty() }
    private fun WindowRig.said() = store.notSent.all.value.map { it.line }
    private fun said(name: String, words: String) = listOf("“$name” has ended. What you typed for it was not sent: “$words”")
    private fun earlier(name: String, words: String) = listOf("What you typed earlier for “$name” was not sent: “$words”")

    private val heard = CountDownLatch(1)
    /** The screen of each session that there is, and for no other. A rename is answered by [rename], and the screen is asked for only where the window can be seen. */
    private fun WindowRig.seen(rename: () -> Pair<Int, String>) {
        at.answers = { what, _, _ -> when {
            what.endsWith("/rename") -> rename()
            !what.endsWith("/screen") -> null
            at.sessions.any { what == "GET /v1/sessions/${it.name}/screen" } -> { Thread.sleep(60); 200 to """{"hash":"1","width":80,"height":24,"cursorX":2,"cursorY":1,"lines":["ready","> "]}""" }
            else -> { heard.countDown(); 404 to """{"error":"no such session"}""" }
        } }
        there("orchard" to 7); ui { store.presence.setVisible(true); store.openSession("orchard") }; frames(40)
        fast(lastWords("half a thought")); frames(10)
    }
    /** What is open, with what stands in its box, and the card of one that has ended. */
    private fun WindowRig.open(): String {
        until("something else is open") { frames(2); store.sessionName.value != "orchard" }; frames(30)
        return store.sessionName.value?.let { "$it: ${store.drafts["sess:$it"]}" } ?: store.sessionEnded.value?.let { "${it.name} has ended: ${it.typed}" }.toString()
    }

    /** ⚠ Its screen is asked for all the time, and that can hear of the new name before the app is told that the rename went through. It was said to have ended, with half a message on the card. */
    @Test
    fun `it stays open where its screen hears first that it is renamed`() = at.open {
        seen { at.sessions = listOf(Row("grove", since = 7), Row("meadow")); check(heard.await(20, TimeUnit.SECONDS)); Thread.sleep(300); 200 to """{"ok":true,"name":"grove"}""" }
        named("grove"); assertEquals("grove: half a thought", open()); assertEquals(mapOf("sess:grove" to "half a thought"), texts())
        fast(listOf(LastPress(Key.Enter))); until("it is sent") { frames(2); at.asked.any { "/keys" in it } }
        assertEquals(listOf("grove"), at.asked.filter { "/keys" in it }.map { it.substringAfter("/v1/sessions/").substringBefore("/") })
    }

    @Test
    fun `and where another device has renamed it, whether the list knows that yet or not`() {
        for (told in listOf(false, true)) at.open {
            seen { 500 to "{}" }; store.drafts.set("sess:grove", "for an older grove")
            there("grove" to 7, told = told); assertEquals("grove: half a thought", open(), "told $told"); assertEquals(mapOf("sess:grove" to "half a thought"), texts()); assertEquals(earlier("grove", "for an older grove"), said())
        }
    }

    @Test
    fun `one that is over has ended, also where it was to get another name just then`() {
        for (renames in listOf(false, true)) at.open {
            seen { at.sessions = listOf(Row("meadow")); heard.await(20, TimeUnit.SECONDS); Thread.sleep(300); 404 to """{"error":"no such session"}""" }
            if (renames) named("grove") else there()
            assertEquals("orchard has ended: half a thought", open(), "renames $renames"); assertEquals(emptyMap(), texts())
        }
    }

    /** What was written for a session that had the new name before, and is over, went along into the next message. */
    @Test
    fun `its box has nothing of one that had that name before`() = at.open {
        seen { at.sessions = listOf(Row("grove", since = 7), Row("meadow")); 200 to """{"ok":true,"name":"grove"}""" }; store.drafts.set("sess:grove", "end the old one")
        named("grove"); assertEquals("grove: half a thought", open()); assertEquals(earlier("grove", "end the old one"), said())
    }
    @Test
    fun `nor where nothing is written in it, whoever gives it that name`() {
        for (here in listOf(true, false)) at.open {
            seen { at.sessions = listOf(Row("grove", since = 7), Row("meadow")); 200 to """{"ok":true,"name":"grove"}""" }; fast(listOf(LastPress(Key.A, ctrl = true), LastPress(Key.Backspace))); frames(10)
            assertEquals(emptyMap(), texts()); store.drafts.set("sess:grove", "end the old one"); if (here) named("grove") else there("grove" to 7)
            assertEquals("grove: ", open(), "here $here"); assertEquals(emptyMap(), texts()); assertEquals(earlier("grove", "end the old one"), said())
        }
    }

    /** Another device gives it another name, and then its old one again. What stands under that one is for it, and looks like words for an older one: it was gone. */
    @Test
    fun `one that gets its old name back loses no word`() = at.open {
        seen { 500 to "{}" }; ui { store.openSession("meadow") }; frames(20); there("grove" to 7); ui { store.openSession("grove") }; frames(40)
        assertEquals(mapOf("sess:orchard" to "half a thought"), texts()); there("orchard" to 7); until("it is open under its old name") { frames(2); store.sessionName.value == "orchard" }; frames(30)
        assertEquals(emptyMap(), texts()); assertEquals(earlier("orchard", "half a thought"), said())
    }

    /** Its screen has said that there is no such session, and while the app asks for the list, which then has [them], somebody opens [opens] and types there. What is open at the end, each box, and what is said. */
    private fun WindowRig.meanwhile(vararg them: Pair<String, Long>, opens: String?, types: String = ""): String {
        val gone = CountDownLatch(1); val asks = CountDownLatch(1); val list = CountDownLatch(1); seen { 500 to "{}" }; val says = at.answers
        at.answers = { what, body, more -> when {
            gone.count == 0L && Regex("GET /v1/sessions(\\?.*)?").matches(what) -> { asks.countDown(); list.await(20, TimeUnit.SECONDS); null }
            else -> says(what, body, more).also { if (it?.first == 404) gone.countDown() }
        } }
        there(*them, told = false); until("the list is asked for") { frames(2); asks.count == 0L }; frames(4)
        ui { store.openSession(opens) }; frames(20); fast(lastWords(types)); frames(6); list.countDown()
        until("what was typed for it is somewhere") { frames(2); "sess:orchard" !in texts() }; frames(40); return "${store.sessionName.value} ${texts()} ${said()}"
    }

    /** ⚠ The one that was opened meanwhile was closed again, with a card for the other one. */
    @Test
    fun `whoever opens another one while the app asks what it is called stays there, and what was typed for it goes along or is said`() {
        val over = said("orchard", "half a thought")
        at.open { assertEquals("meadow {sess:meadow=rake} $over", meanwhile(opens = "meadow", types = "rake")) }
        at.open { assertEquals("null {} $over", meanwhile(opens = null)) }
        at.open { assertEquals("meadow {sess:grove=half a thought} []", meanwhile("grove" to 7, opens = "meadow")) }
        at.open { assertEquals("grove {sess:grove=half a thought\nand pears} []", meanwhile("grove" to 7, opens = "grove", types = "and pears")) }
    }

    private fun WindowRig.waits(words: String): CountDownLatch {
        there("orchard" to 7); ui { store.openSession("orchard") }; frames(40)
        val up = CountDownLatch(1).also { at.fileHeld = it }; val asked = at.asked.count { "/v1/uploads" in it }
        at.presses(this, hasContentDescription("Attach files")); until("the file is on its way") { at.asked.count { "/v1/uploads" in it } > asked }
        fast(lastWords(words) + LastPress(Key.Enter)); frames(6); return up
    }

    /** ⚠ The app is quit while a message waits for its file, and its list says by then that the name is another one's, or nobody's. Nobody was told, and the next one had it in its box. */
    @Test
    fun `quitting leaves no words to the next session of that name`() {
        for ((has, where) in listOf(arrayOf("grove" to 7L) to "grove", arrayOf("orchard" to 99L) to null, arrayOf<Pair<String, Long>>() to null, arrayOf("orchard" to 7L) to "orchard")) at.open {
            val up = waits("pears"); ui { store.openSession("meadow") }; frames(20); there(*has)
            ui { store.flushWords() }; val kept = "${texts()} ${said()}"; up.countDown(); frames(20)
            assertEquals(if (where != null) "{sess:$where=pears} []" else "{} ${said("orchard", "pears")}", kept, "there is ${has.toList()}")
        }
    }

    /** It had to wait on the server, and its session ended before it was typed: that says so in its own words, without a reason. The next one has the name, and its view is the one that is open. */
    @Test
    fun `the server's word that it is over is understood`() = at.open {
        there("orchard" to 7)
        at.answers = { what, _, _ -> if (!what.endsWith("/orchard/keys")) null else { at.sessions = listOf(Row("orchard", since = 99), Row("meadow")); 410 to """{"error":"the session it was sent to has ended, so it was not delivered"}""" } }
        ui { store.openSession("orchard") }; frames(40); fast(lastWords("pears") + LastPress(Key.Enter))
        until("it is somewhere") { frames(2); texts().isNotEmpty() || said().isNotEmpty() }; frames(20)
        assertEquals("{} ${said("orchard", "pears")}", "${texts()} ${said()}"); assertEquals(1, at.asked.count { "/keys" in it }, "once")
    }
}
