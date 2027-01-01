package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import com.silencelen.huginn.desktop.View
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals

/** What becomes of a message with a file while somebody goes on to something else before the file is up. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class FilesUnderWayTest {
    private val at = ServedWindow().apply {
        chosen = listOf(Files.createTempDirectory("huginn-files").resolve("plan.txt").toFile().apply { writeText("prune the pears"); deleteOnExit() })
        chats = """{"chats":[${chat("c1", "orchard talk")},${chat("c2", "meadow talk")}]}"""
        for ((c, said) in listOf("c1" to """{"seq":1,"kind":"user","ts":100,"text":"good morning"}""", "c2" to "")) {
            more["GET /v1/chats/$c"] = chat(c, "a talk"); more["POST /v1/chats/$c/messages"] = ""
            more["GET /v1/chats/$c/transcript"] = """{"events":[$said],"nextOffset":40,"windowStart":0}"""
        }
    }
    private fun chat(id: String, name: String) = """{"id":"$id","title":"$name","mode":"ask","host":"local","createdAt":1,"updatedAt":1,"turns":1,"running":false,"pending":0}"""
    private fun WindowRig.fast(ps: List<LastPress>) = test.runOnUiThread { ps.forEach { p -> eventsOf(p).forEach { at.goes(this, it) } } }

    /** What was said to whom, "+" for the file with it. */
    private fun sent() = at.asked.filter { "/keys" in it || "/messages" in it }.map { a ->
        val words = Regex("\"(?:text|message|content)\":\"(.*?)\"").find(a)?.groupValues?.get(1).orEmpty()
        "${a.substringAfter("/v1/").substringAfter("/").substringBefore("/")}: ${words.substringBefore("[").replace("\\n", "").trim()}${if ("/up/plan.txt" in words) "+" else ""}"
    }

    /** What is said of [name] where everything is seen. (Other views ask this server for what it has not got.) */
    private fun WindowRig.said(name: String) = store.error.value.orEmpty().takeIf { it.startsWith("“$name”") }.orEmpty()

    /** "pears" and a file are sent, and [then] comes before the file is up. */
    private fun WindowRig.goes(then: () -> Unit) {
        frames(40); val up = CountDownLatch(1).also { at.fileHeld = it }
        at.presses(this, hasContentDescription("Attach files")); until("the file is on its way") { at.asked.any { "/v1/uploads" in it } }
        fast(lastWords("pears") + LastPress(Key.Enter)); frames(6)
        assertEquals(emptyList(), sent(), "it waits for its file")
        test.runOnUiThread { then() }; frames(20); up.countDown()
    }

    /** The words went without the file when another session was opened, and into the box again, without it, when another view was. */
    @Test
    fun `it goes to its session with the file, whatever is open by then`() {
        for (then in listOf<WindowRig.() -> Unit>({ }, { store.openSession("meadow") }, { store.openView(View.CHATS) }, { store.openView(View.STATUS) }, { store.openChat("c1") })) at.open {
            test.runOnUiThread { store.openSession("orchard") }
            goes { then() }
            until("it is sent") { sent().isNotEmpty() }; Thread.sleep(200); frames(20)
            assertEquals("[orchard: pears+], [] and [], ", "${sent()}, [${store.drafts["sess:orchard"]}] and [${store.drafts["sess:meadow"]}], ${said("orchard")}")
        }
    }

    /** Enter opened the choice of files again: the clip had the keyboard. */
    @Test
    fun `a file that was chosen goes with Enter`() {
        for (chat in listOf(false, true)) at.open(if (chat) View.CHATS else View.SESSIONS) {
            test.runOnUiThread { if (chat) store.openChat("c1") else store.openSession("orchard") }; frames(40); at.fileHeld = null
            at.presses(this, hasContentDescription("Attach files")); until("the file is up") { at.asked.any { "/v1/uploads" in it } }; frames(20)
            fast(listOf(LastPress(Key.Enter)))
            until("it is sent") { sent().isNotEmpty() }
            assertEquals("[${if (chat) "c1" else "orchard"}: +], files: 1", "${sent()}, files: ${at.asked.count { "/v1/uploads" in it }}")
        }
    }

    /** As ever without a file that the server does not want. Whoever has gone on is told. */
    @Test
    fun `a file that is refused meanwhile is told of`() = at.open {
        at.noFile = """{"error":"that type is not allowed"}"""
        test.runOnUiThread { store.openSession("orchard") }
        goes { store.openSession("meadow") }
        until("it is sent") { sent().isNotEmpty() }; frames(20)
        assertEquals("[orchard: pears], “orchard”: 1 of 1 attachments did not upload: plan.txt — sent without it", "${sent()}, ${store.error.value}")
    }

    /** What nobody has sent is given up with its box, as before. */
    @Test
    fun `a file that was not sent goes with its box`() = at.open {
        test.runOnUiThread { store.openSession("orchard") }; frames(40); val up = CountDownLatch(1).also { at.fileHeld = it }
        at.presses(this, hasContentDescription("Attach files")); until("the file is on its way") { at.asked.any { "/v1/uploads" in it } }
        test.runOnUiThread { store.openSession("meadow") }; frames(20)
        test.runOnUiThread { store.openSession("orchard") }; frames(20); up.countDown(); Thread.sleep(200); frames(20)
        assertEquals("[], plan.txt: false", "${sent()}, plan.txt: ${"plan.txt" in at.screen(this)}")
    }

    /** Another chat: without its file. Another view: not at all, and it stood in no box. */
    @Test
    fun `it goes to its chat with the file, whatever is open by then`() {
        for (then in listOf<WindowRig.() -> Unit>({ }, { store.openChat("c2") }, { store.openView(View.SESSIONS) }, { store.openView(View.ROUNDS) }, { store.openSession("orchard") })) at.open(View.CHATS) {
            test.runOnUiThread { store.openChat("c1") }
            goes { then() }
            until("it is sent") { sent().isNotEmpty() }; Thread.sleep(200); frames(20)
            assertEquals("[c1: pears+], [] and [], ", "${sent()}, [${store.drafts["chat:c1"]}] and [${store.drafts["chat:c2"]}], ${said("a talk")}")
        }
    }

    @Test
    fun `and what became of it is told of in a chat, too`() = at.open(View.CHATS) {
        at.noFile = """{"error":"that type is not allowed"}"""; at.more.remove("POST /v1/chats/c1/messages")      // 404
        test.runOnUiThread { store.openChat("c1") }; frames(40)
        goes { store.openView(View.SESSIONS) }
        until("it has come back") { store.drafts["chat:c1"].isNotEmpty() }; frames(20)
        assertEquals("[c1: pears], [pears], “a talk”: Not sent: no such session", "${sent()}, [${store.drafts["chat:c1"]}], ${store.error.value}")
    }

    /** Left in the same moment, or a little later: the server has not answered by then. */
    @Test
    fun `a chat's message without a file is sent once, and is in no box`() {
        for (drawn in listOf(0, 6)) at.open(View.CHATS) {
            val then = { store.openView(View.SESSIONS) }
            test.runOnUiThread { store.openChat("c1") }; until("it is open") { "good morning" in at.screen(this) }; frames(40); at.late = 500
            test.runOnUiThread { (lastWords("pears") + LastPress(Key.Enter)).forEach { p -> eventsOf(p).forEach { at.goes(this, it) } }; if (drawn == 0) then() }
            if (drawn > 0) { frames(drawn); test.runOnUiThread { then() } }
            until("it is sent") { sent().isNotEmpty() }; Thread.sleep(700); frames(20)
            assertEquals("[c1: pears], [] and [], ", "${sent()}, [${store.drafts["chat:c1"]}] and [${store.drafts["chat:c2"]}], ${said("a talk")}")
        }
    }
}
