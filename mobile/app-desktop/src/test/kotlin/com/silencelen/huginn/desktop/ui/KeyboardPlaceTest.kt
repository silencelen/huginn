package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import com.silencelen.huginn.ui.settings.SetupScaffoldRules
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.data.SessionQuestions
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.setup.LocalAiOutcome
import com.silencelen.huginn.desktop.setup.SetupController
import com.silencelen.huginn.desktop.setup.SetupHost
import com.silencelen.huginn.desktop.setup.SetupProbes
import com.silencelen.huginn.settings.SetupStep
import com.silencelen.huginn.ui.QuestionCard
import com.silencelen.huginn.ui.QuestionDraft
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Where the keyboard is after something has opened, closed or gone, and what Escape does then. */
@OptIn(ExperimentalTestApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class KeyboardPlaceTest {
    private val at = ServedWindow()

    /** What the field with the keyboard holds, or null where no field has it. */
    private fun WindowRig.field(): String? = test.onAllNodes(isFocused()).fetchSemanticsNodes().firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }
    private fun WindowRig.click(what: String) = test.onAllNodes(hasText(what) and hasClickAction()).onFirst().performMouseInput { click() }
    private fun WindowRig.ctrlClick(row: String) = test.runOnUiThread {
        val node = test.onAllNodesWithText(row).fetchSemanticsNodes().first(); val where = node.positionInRoot + androidx.compose.ui.geometry.Offset(4f, 4f)
        for (type in listOf(androidx.compose.ui.input.pointer.PointerEventType.Move, androidx.compose.ui.input.pointer.PointerEventType.Press, androidx.compose.ui.input.pointer.PointerEventType.Release)) test.scene.sendPointerEvent(
            type, where, keyboardModifiers = androidx.compose.ui.input.pointer.PointerKeyboardModifiers(isCtrlPressed = true),
            buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = type == androidx.compose.ui.input.pointer.PointerEventType.Press),
            button = androidx.compose.ui.input.pointer.PointerButton.Primary.takeIf { type != androidx.compose.ui.input.pointer.PointerEventType.Move },
        )
    }.also { frames(8) }

    // ------------------------------------------------------------ a round

    @Test
    fun `Escape out of a new round keeps what was written, and leads to the rounds`() = with(at) {
        open(View.ROUNDS) {
            click("New round"); says(this, "pears"); frames(6)
            assertEquals("pears", field(), "typed at once")
            key(this, Key.Tab); says(this, "count them"); frames(4)
            key(this, Key.Escape)
            assertEquals(View.ROUNDS, store.view.value)
            assertTrue("No rounds yet" in screen(this), screen(this))
            key(this, Key.Escape)
            assertEquals(View.CHATS, store.view.value)
            store.openView(View.ROUNDS); frames(8)
            click("New round"); frames(8)
            assertEquals("pears", field())
            assertTrue(test.onAllNodesWithText("count them").fetchSemanticsNodes().isNotEmpty())
            says(this, " too"); frames(4)
            assertEquals("pears too", field(), "one goes on where one was")
        }
    }

    @Test
    fun `a round that is being written is there still after a look at another page, and Cancel throws it away`() = with(at) {
        open(View.ROUNDS, Size(1300f, 1500f)) {
            click("New round"); says(this, "pears"); frames(6)
            store.openView(View.STATUS); frames(8); store.openView(View.ROUNDS); frames(8)
            assertEquals("pears", field())
            click("Cancel"); frames(8)
            click("New round"); frames(8)
            assertEquals("", field())
        }
    }

    @Test
    fun `what was changed in a round is kept beside what has become of the round since`() = with(at) {
        fun round(at: String) = """{"rounds":[{"id":"r1","title":"Pears","prompt":"count them","schedule":{"kind":"daily","at":"$at"},"mode":"ask"}]}"""
        more["GET /v1/rounds"] = round("09:00")
        open(View.ROUNDS) {
            runBlocking { store.refreshRounds() }; frames(8)
            presses(this, hasText("Edit") and hasClickAction()); key(this, Key.MoveEnd); says(this, " and plums"); frames(4)
            assertEquals("Pears and plums", field())
            key(this, Key.Escape)
            more["GET /v1/rounds"] = round("10:30"); runBlocking { store.refreshRounds() }; frames(8)
            presses(this, hasText("Edit") and hasClickAction()); frames(8)
            assertEquals("Pears and plums", field())
            assertTrue(test.onAllNodesWithText("10:30").fetchSemanticsNodes().isNotEmpty(), "it would be put back to the time it had before")
        }
    }

    // ------------------------------------------------------------ what is selected

    @Test
    fun `a session that was opened and closed again is not selected any more`() = with(at) {
        sessions = listOf("almond", "orchard", "meadow").map { ServedWindow.Row(it) }
        open {
            click("almond"); frames(8); assertEquals("almond", store.sessionName.value)
            key(this, Key.Escape); assertEquals(null, store.sessionName.value)
            ctrlClick("orchard"); ctrlClick("meadow")
            assertTrue("2 selected" in screen(this), screen(this))
        }
    }

    @Test
    fun `Escape lets go of what is selected before it closes anything`() = with(at) {
        sessions = listOf("almond", "orchard", "meadow").map { ServedWindow.Row(it) }
        open {
            click("almond"); frames(8); ctrlClick("orchard"); ctrlClick("meadow")
            assertTrue("3 selected" in screen(this), screen(this))
            key(this, Key.Escape)
            assertTrue("selected" !in screen(this), screen(this))
            assertEquals("almond", store.sessionName.value)
            key(this, Key.Escape)
            assertEquals(null, store.sessionName.value)
        }
    }

    @Test
    fun `whoever is asked about several is told which`() = with(at) {
        val names = (1..9).map { "tree-$it" }
        sessions = names.map { ServedWindow.Row(it) }
        open {
            fun asks(n: Int) = test.runOnUiThread { store.asking.confirming = ConfirmTarget.KillSessions(names.take(n), names.take(n).associateWith { 1L }) }.also { frames(8) }
            fun said() = test.onAllNodes(androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString("") }.joinToString("\n")
            asks(2)
            assertTrue("Kill 2 sessions?" in said() && "tree-1" in said() && "tree-2" in said() && "more" !in said(), said())
            asks(9)
            assertTrue("tree-6" in said() && "tree-7" !in said() && "and 3 more" in said(), said())
            asks(7)
            assertTrue("tree-7" in said() && "more" !in said(), said())
        }
    }

    // ------------------------------------------------------------ fields that open

    @Test
    fun `the name of an app is typed at once`() = with(at) {
        open(View.APPS) {
            click("Add an app"); says(this, "pears"); frames(8)
            assertEquals("pears", field())
        }
    }

    private val asks: SessionQuestion = Json { ignoreUnknownKeys = true }.decodeFromString<SessionQuestions>(
        """{"questions":[{"id":"q1","kind":"ask","toolName":"AskUserQuestion","input":{"questions":[{"question":"Which tree?","options":[{"label":"Pear"},{"label":"Plum"}]}]},"fingerprint":"f","since":1000,"bound":true,"expiresAt":4600000}]}""",
    ).questions[0]

    /** The card over a message box that has the keyboard, as in a conversation. */
    private fun asked(does: WindowRig.(keys: ServedWindow, sent: List<JsonObject>, box: () -> String) -> Unit) {
        val sent = mutableListOf<JsonObject>(); var box by mutableStateOf("")
        inWindow(Size(900f, 700f), content = { store ->
            at.keys = remember { WindowKeys(store, store.scope) { 900f } }
            var draft by remember { mutableStateOf(QuestionDraft.of(asks)) }
            Column {
                QuestionCard(question = asks, draft = draft, onDraft = { draft = it }, onAnswer = { sent += it }, nowMs = 1_000_000)
                OutlinedTextField(box, { box = it }, Modifier.testTag("box"))
            }
        }) {
            test.onNodeWithTag("box").performMouseInput { click() }; frames(4)
            does(at, sent) { box }
        }
    }

    @Test
    fun `Other opens with the keyboard in it, and Enter answers`() = asked { keys, sent, box ->
        test.onAllNodes(hasText("Other…") and hasClickAction()).onFirst().performMouseInput { click() }
        keys.says(this, "quince"); frames(4)
        assertEquals("quince", field()); assertEquals("", box())
        test.runOnUiThread { for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) keys.goes(this, KeyEvent(Key.Enter, type, isShiftPressed = true)) }; frames(4)
        keys.says(this, "or two"); frames(4)
        assertEquals("quince\nor two", field()); assertEquals(0, sent.size)
        keys.key(this, Key.Enter); frames(4)
        assertEquals(1, sent.size, "Enter is the answer"); assertTrue("quince\\nor two" in sent[0].toString(), sent[0].toString()); assertEquals("", box())
    }

    @Test
    fun `Enter in an empty Other answers nothing, and Escape and Other again has the keyboard and the words`() = asked { keys, sent, box ->
        val other = { test.onAllNodes(hasText("Other…") and hasClickAction()).onFirst().performMouseInput { click() } }
        other(); frames(4); keys.key(this, Key.Enter); frames(4)
        assertEquals(0, sent.size); assertEquals("", field())
        keys.says(this, "qu"); keys.key(this, Key.Escape); frames(4); assertEquals(null, field())
        // The card has moved, and takes no press for a moment after that.
        until("the field") { if (field() == null) { other(); frames(4) }; field() != null }
        keys.says(this, "ince"); frames(6); assertEquals("quince", field())
    }

    // ------------------------------------------------------------ the message box

    @Test
    fun `after a page is attached Enter sends`() = with(at) {
        more["GET /v1/scratchpads"] = """{"pads":[{"id":"main","name":"Main","main":true},{"id":"p1","name":"Orchard plan"}]}"""
        open {
            runBlocking { store.refreshPads() }; click("orchard"); frames(20)
            presses(this, hasContentDescription("Attach") and hasClickAction()); inMenu(this, "Notes page"); inMenu(this, "Orchard plan"); frames(8)
            says(this, "water them"); frames(4)
            assertEquals("water them", field())
            key(this, Key.Enter); frames(8)
            assertTrue(did(this).any { it.startsWith("POST /v1/sessions/orchard/keys") && "water them" in it }, asked.toString())
        }
    }

    // ------------------------------------------------------------ the first steps

    @Test
    fun `Enter presses the main button on a step without a field, once for each time it is pressed`() = with(at) {
        val host = SetupHost::class.java.getDeclaredField("controller").apply { isAccessible = true }
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        fun fine(what: String) = Result.success("fine").also { asked += what }
        val setup = SetupController(DesktopSettings(java.io.File(kotlin.io.path.createTempDirectory("setup").toFile().apply { deleteOnExit() }, "settings.json").apply { deleteOnExit() }), object : SetupProbes {
            override suspend fun route() = fine("route")
            override suspend fun token() = fine("token")
            override suspend fun claude() = fine("claude")
            override suspend fun device() = fine("device")
            override suspend fun localAi(): LocalAiOutcome = LocalAiOutcome.Refused("not here").also { asked += "localAi" }
            override suspend fun postTestNotification() = fine("notify")
            override suspend fun clearTestNotification() = Unit
            override suspend fun autostart(on: Boolean) = fine("autostart")
        }, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined))
        SetupHost.install(setup)
        try {
            open {
                setup.openAt(SetupStep.CLAUDE); frames(40)
                key(this, Key.Enter); frames(8)
                assertEquals(listOf("claude"), asked.toList()); assertEquals(SetupStep.CLAUDE, setup.state.value.current)
                // Held down it is one press.
                test.runOnUiThread { repeat(5) { goes(this, KeyEvent(Key.Enter, KeyEventType.KeyDown)) }; goes(this, KeyEvent(Key.Enter, KeyEventType.KeyUp)) }; frames(8)
                val then = setup.state.value.current; assertTrue(then != SetupStep.CLAUDE); assertEquals(listOf("claude"), asked.toList())
                // A quick second one is still for the step before: this one has not been read yet.
                key(this, Key.Enter); frames(8); assertEquals(then, setup.state.value.current); assertEquals(listOf("claude"), asked.toList())
                // Once it has stood there for a moment it is this one's.
                frames(40); key(this, Key.Enter); frames(8); assertTrue(asked.size == 2 || setup.state.value.current != then)
                // A button with the keyboard is what Enter presses, and once that is gone the keyboard is not lost.
                presses(this, hasText("Back") and hasClickAction()); frames(8); key(this, Key.Enter); frames(8)
                presses(this, hasText("Close setup") and hasClickAction()); frames(8)
                val before = asked.size; key(this, Key.Enter); frames(8); assertEquals(before, asked.size, "behind the setup")
                // Whether one has seen it is a question with two answers: Enter is neither, and does not send it again.
                asked.clear(); setup.openAt(SetupStep.NOTIFY); frames(40); key(this, Key.Enter); frames(40); key(this, Key.Enter); frames(8)
                assertEquals(1, asked.count { it == "notify" }); assertTrue(setup.awaitingAnswer.value)
                key(this, Key.Escape); frames(8); assertTrue(!setup.visible.value)
                // With the keyboard on the main button it is the same: that stays where it is from one step to the next.
                asked.clear(); setup.openAt(SetupStep.CLAUDE); setup.edited(); frames(40)
                test.onNode(hasText(SetupScaffoldRules.primaryLabel(setup.state.value)) and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus); frames(8)
                key(this, Key.Enter); frames(8); assertEquals(listOf("claude"), asked.toList())
                key(this, Key.Enter); frames(8); val next = setup.state.value.current; assertTrue(next != SetupStep.CLAUDE)
                key(this, Key.Enter); frames(8); assertEquals(next, setup.state.value.current); assertEquals(listOf("claude"), asked.toList())
                // What comes after the last step is read as well before it goes.
                setup.openAt(SetupStep.AUTOSTART); frames(40); key(this, Key.Enter); frames(8); key(this, Key.Enter); frames(8)
                assertTrue(setup.state.value.finished); key(this, Key.Enter); frames(8); assertTrue(setup.visible.value, "what was set up is gone unread")
                frames(40); key(this, Key.Enter); frames(8); assertTrue(!setup.visible.value)
            }
        } finally { host.set(SetupHost, null) }
    }

    // ------------------------------------------------------------ the garden

    @Test
    fun `Escape in the garden leads back to where one came from`() = with(at) {
        open {
            for (from in listOf(View.SESSIONS, View.SETTINGS, View.STATUS, View.CHATS)) {
                store.openView(from); frames(4); store.openView(View.GARDEN); store.openView(View.GARDEN); store.back(); frames(4)
                assertEquals(from, store.view.value)
            }
        }
    }
}
