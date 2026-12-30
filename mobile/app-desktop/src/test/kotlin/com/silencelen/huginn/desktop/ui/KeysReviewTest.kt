package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.DraftBook
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.ui.common.ComposerFrame
import com.silencelen.huginn.ui.system.TextButton
import com.silencelen.huginn.ui.system.takesKeyboard
import java.awt.event.KeyEvent as AwtKeyEvent
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

/** Words that are typed while the server is still making a chat, and somebody does something else meanwhile. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KeysReviewTest {
    private val nowhere = java.awt.Canvas()

    /** One key as the window has it: what is typed ahead hears of it first, and then whatever has the keyboard. The way up goes there at once. */
    private fun WindowRig.tap(key: Key, letter: Char? = null, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false) = test.runOnUiThread {
        fun goes(e: KeyEvent) { if (e.type == KeyEventType.KeyUp || !store.keyboard.ahead.hears(e)) test.scene.sendKeyEvent(e) }
        goes(KeyEvent(key, KeyEventType.KeyDown, codePoint = letter?.code ?: 0, isCtrlPressed = ctrl, isAltPressed = alt, isShiftPressed = shift))
        if (letter != null) goes(KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = letter.code, isCtrlPressed = ctrl, isAltPressed = alt, nativeEvent = AwtKeyEvent(nowhere, AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, letter)))
        goes(KeyEvent(key, KeyEventType.KeyUp, codePoint = letter?.code ?: 0, isCtrlPressed = ctrl, isAltPressed = alt, isShiftPressed = shift))
    }
    private fun WindowRig.says(words: String) { words.forEach { tap(Key(AwtKeyEvent.getExtendedKeyCodeForChar(it.code)), it); frames(1) }; frames(3) }

    /** A server that is slow, or gone: the chat comes when [made] does. */
    private fun WindowRig.newChat(made: CompletableDeferred<Chat>) {
        store.keyboard.ahead.begins()
        store.scope.launch { runCatching { store.openNewChat { made.await() } } }
    }

    @Test
    fun `a token that is typed into a dialog while a chat is being made stays in the dialog`() {
        val made = CompletableDeferred<Chat>(); var asks by mutableStateOf(false); var token by mutableStateOf("")
        inWindow(content = {
            if (asks) AlertDialog({ asks = false }, confirmButton = {}, text = {
                OutlinedTextField(token, { token = it }, Modifier.takesKeyboard(), visualTransformation = PasswordVisualTransformation(), singleLine = true)
            })
        }) {
            newChat(made)
            asks = true; frames()
            assertTrue(store.open.inFront)
            says("s3cret")
            made.complete(Chat(id = "c1"))
            until("the end of it") { !store.keyboard.ahead.waits }
            assertEquals("", store.drafts["chat:c1"], "a token is in the message of a chat")
            assertEquals("s3cret", token)
        }
    }

    @Test
    fun `what was typed for a chat that could not be made is not thrown away`() {
        val made = CompletableDeferred<Chat>(); var before by mutableStateOf("")
        inWindow(content = { OutlinedTextField(before, { before = it }, Modifier.testTag("before")) }) {
            test.onNodeWithTag("before").performClick(); frames(3)
            newChat(made)
            says("a long question that took a minute to write")
            made.completeExceptionally(IllegalStateException("the server is busy"))
            until("the end of it") { !store.keyboard.ahead.waits }
            frames()
            val kept = store.drafts.drafts.value.values + before
            assertTrue(kept.any { "a long question" in it }, "it is nowhere: $kept")
        }
    }

    /** The message box of whatever conversation is open, with its draft where the app has it. */
    @Composable
    private fun Box(store: AppStore) {
        val session by store.sessionName.collectAsState(); val chat by store.chatId.collectAsState(); val view by store.view.collectAsState()
        val of = if (view == View.CHATS) chat?.let(DraftBook::chatKey) else session?.let(DraftBook::sessionKey)
        if (of != null) key(of) {
            val all by store.drafts.drafts.collectAsState()
            val draft = all[of].orEmpty()
            var field by remember { mutableStateOf(TextFieldValue(draft)) }
            if (field.text != draft) field = TextFieldValue(draft, TextRange(draft.length))
            val copy = remember { FieldsCopy(field) }
            SideEffect { copy.drawn(field) }
            ComposerFrame(field, { said -> copy.after(said, field).let { field = it; store.drafts.set(of, it.text) } }, { "Send" }, {}, "Interrupt", false, {}, true, {}, wish = store.keyboard, wishKey = of)
        }
    }

    @Test
    fun `what was typed for a new chat is not put into the session that is opened before there is one`() {
        val made = CompletableDeferred<Chat>()
        inWindow(content = { Box(it) }) {
            newChat(made)
            says("delete the old backups")
            // The server takes its time. They look into a session meanwhile.
            store.openSession("orchard"); frames()
            assertEquals("", store.drafts[DraftBook.sessionKey("orchard")], "typed for a new chat, and one Enter away from being told to a session")
        }
    }

    @Test
    fun `a chat that is ready late does not take the keyboard from whoever writes in a session by then`() {
        val made = CompletableDeferred<Chat>()
        inWindow(content = { Box(it) }) {
            newChat(made)
            store.openSession("orchard"); frames()
            says("yes, go")
            made.complete(Chat(id = "c1")); frames(10)
            says(" on")
            assertEquals("yes, go on" to "", store.drafts[DraftBook.sessionKey("orchard")] to store.drafts["chat:c1"])
        }
    }

    /** "+ Ask" pressed from the keyboard, or clicked: it has the keyboard then, and Space and Enter are what presses it. */
    @Test
    fun `the words of a new message do not press New chat again`() {
        for (by in listOf("Enter", "a click")) {
            val asked = AtomicInteger(); val made = CompletableDeferred<Chat>()
            inWindow(content = { TextButton({ asked.incrementAndGet(); }, Modifier.testTag("new")) { Text("+ Ask") } }) {
                if (by == "Enter") { press(Key.Tab); tap(Key.Enter) } else test.onNodeWithTag("new").performClick()
                frames(3)
                assertEquals(1, asked.get())
                newChat(made)
                says("what waters the pears")
                tap(Key.Enter); frames(3)
                assertEquals(1, asked.get(), "by $by: it was pressed again by the message")
                made.complete(Chat(id = "c1"))
            }
        }
    }

    @Test
    fun `two new chats one after the other, and each word is in the one it was typed for or in the next`() {
        val first = CompletableDeferred<Chat>(); val second = CompletableDeferred<Chat>()
        inWindow(content = { Box(it) }) {
            newChat(first); says("one")
            newChat(second); says("two")
            first.complete(Chat(id = "c1")); frames(20)
            says("three")
            second.complete(Chat(id = "c2")); frames(20)
            says("four"); frames(20)
            val c1 = store.drafts["chat:c1"]; val c2 = store.drafts["chat:c2"]
            assertEquals("onetwothreefour", c1 + c2, "nothing is lost: “$c1” and “$c2”")
            assertTrue("two" !in c1 && "three" !in c1, "typed for the second, and in the first: “$c1” and “$c2”")
        }
    }

    @Test
    fun `whoever clicks into another field while a chat is being made types there`() {
        val made = CompletableDeferred<Chat>(); var name by mutableStateOf("")
        inWindow(content = { Column { OutlinedTextField(name, { name = it }, Modifier.testTag("settings")) } }) {
            newChat(made)
            frames(100)
            test.onNodeWithTag("settings").performClick(); frames(3)
            says("alex")
            assertEquals("alex", name)
        }
    }

    // --------------------------------------------------------- a new session

    /** "+ New", a name, Enter, and the first message at once. The dialog closes before the session is opened: the list is asked for in between. */
    @Test
    fun `the first message to a new session does not ask for another session`() {
        val made = mutableListOf<String>(); var open by mutableStateOf(false)
        inWindow(content = {
            TextButton({ open = true }, Modifier.testTag("new")) { Text("+ New") }
            if (open) NewSessionDialog(emptySet(), { open = false }, { name, _ -> made += name; open = false })
        }) {
            test.onNodeWithTag("new").performClick(); frames()
            says("meadow"); tap(Key.Enter); frames()
            assertEquals(listOf("meadow"), made)
            says("please continue"); tap(Key.Enter); frames()
            assertEquals(listOf("meadow"), made, "a message has made a session")
        }
    }

    // --------------------------------------------------------- what is no key

    /** é by a dead key, and all of Japanese, come from the input method. They are no keys, and go to the field that has the keyboard. */
    @Test
    fun `what an input method writes while a chat is being made is not put into the conversation before`() {
        val made = CompletableDeferred<Chat>()
        inWindow(content = { Box(it) }) {
            store.openChat("old"); frames()
            newChat(made)
            says("caf")
            // As Compose hands it on: to whatever field is being typed into.
            val field = test.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()?.config?.getOrNull(SemanticsActions.InsertTextAtCursor)
            test.runOnUiThread { field?.action?.invoke(AnnotatedString("é")) }; frames(3)
            made.complete(Chat(id = "c1")); frames(20)
            assertEquals("", store.drafts["chat:old"], "in the conversation before")
        }
    }

    @Test
    fun `a picture that is pasted before the new message box is there is not lost without a word`() {
        val ahead = com.silencelen.huginn.desktop.TypedAhead { null }
        ahead.begins()
        // The clipboard holds no words. Whoever says that it has taken the key has to have done something with it.
        assertEquals(false, ahead.hears(KeyEvent(Key.V, KeyEventType.KeyDown, isCtrlPressed = true)), "taken, and nothing kept of it")
    }

    // --------------------------------------------------------- layouts

    /** Windows says AltGr as Ctrl and Alt. In Polish ą ć ź ż come with it, in German @ € { } and in French the same on other keys. */
    @Test
    fun `what AltGr types comes into a field as it is typed, and changes nothing else in it`() {
        for ((key, letter) in listOf(Key.A to 'ą', Key.C to 'ć', Key.X to 'ź', Key.Z to 'ż', Key.V to '@', Key.L to 'ł', Key.Y to 'ü', Key.Q to '@', Key.E to '€', Key.Seven to '{')) {
            var text by mutableStateOf(TextFieldValue("words", TextRange(5)))
            val clipboard = SomebodysClipboard("from elsewhere")
            inWindow(clipboard = clipboard, content = { ComposerFrame(text, { text = it }, { "Send" }, {}, "Interrupt", false, {}, true, {}, Modifier.testTag("box"), wish = it.keyboard, wishKey = "chat:a") }) {
                store.keyboard.asks("chat:a"); frames()
                tap(key, letter, ctrl = true, alt = true); frames(3)
                assertEquals("words$letter", text.text, "AltGr and ${key}")
                assertEquals("from elsewhere", clipboard.holds)
            }
        }
    }
}
