package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.core.CoreGate
import com.silencelen.huginn.desktop.setup.LocalAiOutcome
import com.silencelen.huginn.desktop.setup.SetupController
import com.silencelen.huginn.desktop.setup.SetupHost
import com.silencelen.huginn.desktop.setup.SetupProbes
import com.silencelen.huginn.desktop.ui.common.projectMenu
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** A verb reaches the session somebody saw it beside, and no other that has its name by then; whatever cannot be undone asks; what the server says is told. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class WhichSessionTest {
    private val at = ServedWindow()
    private fun row(name: String, since: Long = 1, state: String = "running", more: String = "") = ServedWindow.Row(name, since, state, more)

    @Test
    fun `each verb tells the server when the session began that was meant`() = with(at) {
        val runtime = ""","runtime":{"stale":true}"""
        for ((verb, asks) in listOf("Interrupt (Esc)" to null, "Compact context" to null, "Restart to pick up updates" to null, "Wrap up" to "Ask to wrap up", "Kill session" to "Kill session")) {
            sessions = listOf(row("orchard", since = 41, more = runtime), row("meadow", since = 42)); asked.clear()
            open {
                menuOf(this, "orchard"); inMenu(this, verb)
                if (asks != null) { assertEquals(emptyList(), did(this), "$verb asks first"); inDialog(this, asks) }
                val of = did(this)
                assertEquals(1, of.size, "$verb: $of"); assertTrue("/orchard" in of[0] && "createdAt=41" in of[0], "$verb: $of")
            }
        }
    }

    @Test
    fun `a session that waits for an answer is asked about before Esc says no to it`() = with(at) {
        sessions = listOf(row("orchard", 7, "attention"), row("meadow"))
        for (by in listOf("menu", "header", "Ctrl K")) open {
            when (by) {
                "menu" -> { menuOf(this, "orchard"); inMenu(this, "Interrupt (Esc)") }
                "header" -> { test.runOnUiThread { store.openSession("orchard") }; frames(20); presses(this, hasContentDescription("More for this session")); inMenu(this, "Interrupt (Esc)") }
                else -> { finds(this, "stop orchard"); key(this, Key.Enter) }
            }
            assertEquals(emptyList(), did(this), "by $by")
            assertTrue(question(this) && INTERRUPT_ASKS in screen(this), "$by: ${screen(this)}")
            inDialog(this, INTERRUPT_VERB)
            assertEquals(listOf("""POST /v1/sessions/orchard/keys?createdAt=7 {"keys":["Escape"]}"""), did(this), "by $by")
        }
    }

    /** The list is some seconds old. The server looks once more, and an older one that does not know the word presses as ever. */
    @Test
    fun `a question that has only just come up is asked about, too`() = with(at) {
        sessions = listOf(row("orchard", 7), row("meadow"))
        no = """{"reason":"asking","error":"'orchard' waits for an answer. Nothing was pressed."}"""
        open {
            menuOf(this, "orchard"); inMenu(this, "Interrupt (Esc)")
            assertEquals(listOf("""POST /v1/sessions/orchard/keys?createdAt=7 {"keys":["Escape"],"unlessAsking":true}"""), did(this))
            assertTrue(question(this), screen(this))
            no = null
            inDialog(this, INTERRUPT_VERB)
            assertEquals("""POST /v1/sessions/orchard/keys?createdAt=7 {"keys":["Escape"]}""", did(this).last())
        }
    }

    @Test
    fun `what the server says when another one has the name is told`() = with(at) {
        no = """{"reason":"replaced","error":"'orchard' has ended, and another session is called that now. Nothing was done to that one."}"""
        open {
            menuOf(this, "orchard"); inMenu(this, "Compact context"); did(this)
            assertTrue("another session is called that now" in store.error.value.orEmpty(), "${store.error.value}")
        }
    }

    @Test
    fun `every question about a session closes when that one has ended, and says so`() = with(at) {
        for ((verb, more) in listOf("Kill session" to "", "Wrap up" to "", "Rename…" to "", "Restart to pick up updates" to ""","attachedClients":1,"runtime":{"stale":true}""")) for (then in listOf("another", "none")) {
            sessions = listOf(row("orchard", 1, more = more), row("meadow"))
            open {
                menuOf(this, "orchard"); inMenu(this, verb); assertTrue(question(this), "$verb: ${screen(this)}")
                sessions = if (then == "none") listOf(row("meadow")) else listOf(row("orchard", 2, more = more), row("meadow")); news(this)
                assertTrue(!question(this), "$verb, then $then: ${screen(this)}")
                assertEquals("orchard is not there any more. Nothing was done.", store.error.value, "$verb, then $then")
                assertEquals(emptyList(), did(this))
            }
        }
    }

    @Test
    fun `of several that were chosen only those that are there still are asked about and ended`() = with(at) {
        sessions = listOf("almond", "orchard", "meadow", "pear").map { row(it) }
        open {
            test.runOnUiThread { store.asking.confirming = ConfirmTarget.KillSessions(listOf("almond", "orchard", "meadow"), mapOf("almond" to 1L, "orchard" to 1L, "meadow" to 1L)) }; frames(8)
            assertTrue("Kill 3 sessions?" in screen(this), screen(this))
            sessions = listOf(row("almond"), row("orchard", 2), row("meadow"), row("pear")); news(this)
            assertTrue("Kill 2 sessions?" in screen(this), screen(this))
            inDialog(this, "Kill 2")
            assertEquals(listOf("DELETE /v1/sessions/almond?createdAt=1", "DELETE /v1/sessions/meadow?createdAt=1"), did(this))
        }
    }

    // ------------------------------------------------------------ members of a project

    private val project = ProjectRow(id = "p1", name = "Orchard", slug = "orchard", status = "active")
    private fun verbsOf(store: com.silencelen.huginn.desktop.AppStore, asks: ProjectAsking) =
        projectVerbsOf(store, store.scope, asks.members, {}, null, { asks.renaming = it }, { asks.deleting = it }, { p, m -> asks.messaging = p to m })
    private val member = ProjectLive(role = "pears", name = "orchard-pears", present = true, alive = true)

    @Test
    fun `a member's verbs are for the session it had then`() = with(at) {
        sessions = listOf(row("orchard-pears", 5), row("meadow"))
        open {
            val asks = ProjectAsking()
            val verbs = verbsOf(store, asks)
            fun menu(word: String) = projectMenu(project, member, verbs).single { it.label == word }
            for (verb in listOf("Kill session", "Ask to wrap up", "Interrupt (Esc)", "Compact context", "Message…", "New task…")) {
                sessions = listOf(row("orchard-pears", 5), row("meadow")); news(this); asked.clear()
                val then = menu(verb)
                sessions = listOf(row("orchard-pears", 6), row("meadow")); news(this)
                test.runOnUiThread { then.onClick() }
                assertEquals(emptyList(), did(this), verb)
                assertEquals(listOf(null, null, null), listOf(asks.members.ending, asks.messaging, asks.members.tasking), verb)
                assertEquals("orchard-pears is not there any more. Nothing was done.", store.error.value, verb)
            }
        }
    }

    @Test
    fun `what somebody writes to a member stays when that one has ended, and is sent to nobody`() = with(at) {
        for (verb in listOf("New task…", "Message…")) {
            sessions = listOf(row("orchard-pears", 5), row("meadow"))
            open {
                val asks = store.asking.projects
                test.runOnUiThread { projectMenu(project, member, verbsOf(store, asks)).single { it.label == verb }.onClick() }; frames(8)
                test.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("Water them"); frames(6)
                sessions = listOf(row("orchard-pears", 6), row("meadow")); news(this)
                assertTrue("Water them" in test.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
                assertTrue("this goes to nobody" in screen(this), screen(this))
                val send = if (verb == "Message…") "Send" else "Send the new task"
                assertTrue(test.onAllNodes(hasText(send) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().single().config.getOrNull(SemanticsProperties.Disabled) != null, verb)
            }
        }
    }

    /** A page that goes, or the server that does, takes back nothing that was said yes to. */
    @Test
    fun `what was asked of the server goes on when the page has gone`() = with(at) {
        open {
            menuOf(this, "orchard"); inMenu(this, "Kill session")
            presses(this, hasText("Kill session") and hasClickAction() and hasAnyAncestor(isDialog()))
            test.runOnUiThread { gate.value = CoreGate.entries.first { it != CoreGate.READY } }
            assertEquals(listOf("DELETE /v1/sessions/orchard?createdAt=1"), did(this))
        }
    }

    // ------------------------------------------------------------ another server

    /** Two servers have a session called the same, and each began when it did. */
    @Test
    fun `a change to another server closes what is open about a session of the first`() = with(at) {
        open {
            menuOf(this, "orchard"); inMenu(this, "Kill session"); assertTrue(question(this))
            sessions = listOf(row("orchard", 900), row("barn", 901)); news(this)
            assertTrue(!question(this), screen(this))
            finds(this, "interrupt orchard")
            sessions = listOf(row("orchard", 1), row("meadow", 1)); news(this)
            key(this, Key.Enter)
            assertEquals(emptyList(), did(this))
            key(this, Key.Escape)
            menuOf(this, "orchard")
            sessions = listOf(row("orchard", 900), row("barn", 901)); news(this)
            if (test.onAllNodes(hasText("Interrupt (Esc)") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) inMenu(this, "Interrupt (Esc)")
            assertEquals(emptyList(), did(this))
        }
    }

    @Test
    fun `whoever goes from one conversation to another reads what they type there`() = with(at) {
        chats = """{"chats":[{"id":"c1","title":"Pears","updatedAt":2},{"id":"c2","title":"Plums","updatedAt":1}]}"""
        fun WindowRig.field() = test.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).fetchSemanticsNodes().map { it.config[SemanticsProperties.EditableText].text }
        for ((page, first, second) in listOf(Triple(View.SESSIONS, "meadow", "orchard"), Triple(View.CHATS, "Pears", "Plums"))) open(page) {
            if (page == View.CHATS) { runBlocking { store.refreshChats() }; frames(8) }
            for ((name, words) in listOf(first to "water", second to "the pears", first to " them")) {
                test.onAllNodes(hasText(name)).onFirst().performMouseInput { click() }; frames(20)
                says(this, words)
                assertTrue(field().any { it.endsWith(words) }, "$page, $name: ${field()}, and the drafts are ${store.drafts.drafts.value}")
            }
            assertEquals(setOf("water them", "the pears"), store.drafts.drafts.value.values.toSet())
        }
    }

    @Test
    fun `the first steps have nothing of a session before them, and nothing comes back after them`() = with(at) {
        val host = SetupHost::class.java.getDeclaredField("controller").apply { isAccessible = true }
        val none = Result.failure<String>(Exception("nobody asks"))
        val setup = SetupController(DesktopSettings(java.io.File(kotlin.io.path.createTempDirectory("setup").toFile().apply { deleteOnExit() }, "settings.json").apply { deleteOnExit() }), object : SetupProbes {
            override suspend fun route() = none
            override suspend fun token() = none
            override suspend fun claude() = none
            override suspend fun device() = none
            override suspend fun localAi(): LocalAiOutcome = error("nobody asks")
            override suspend fun postTestNotification() = none
            override suspend fun clearTestNotification() = Unit
            override suspend fun autostart(on: Boolean) = none
        }, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined))
        @Suppress("UNCHECKED_CAST") val shown = SetupController::class.java.getDeclaredField("_visible").apply { isAccessible = true }.get(setup) as kotlinx.coroutines.flow.MutableStateFlow<Boolean>
        SetupHost.install(setup)
        try {
            open {
                menuOf(this, "orchard"); inMenu(this, "Kill session"); assertTrue(question(this))
                shown.value = true; frames(20); assertTrue(!question(this), "the question lies over the first steps")
                shown.value = false; frames(20); assertTrue(!question(this), "minutes later it is there again")
                key(this, Key.K, ctrl = true); assertTrue(keys.palette.value)
                shown.value = true; frames(20); assertTrue(!keys.palette.value)
                key(this, Key.K, ctrl = true); frames(8); assertTrue(!keys.palette.value, "Ctrl K over the first steps")
                shown.value = false; frames(20); assertTrue(!keys.palette.value); assertEquals(emptyList(), did(this))
            }
        } finally { host.set(SetupHost, null) }
    }
}
