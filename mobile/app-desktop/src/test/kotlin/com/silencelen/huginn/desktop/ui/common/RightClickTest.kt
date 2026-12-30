package com.silencelen.huginn.desktop.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLocalization
import androidx.compose.ui.platform.PlatformLocalization
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.ui.SomebodysClipboard
import com.silencelen.huginn.desktop.ui.WindowRig
import com.silencelen.huginn.desktop.ui.inWindow
import com.silencelen.huginn.ui.settings.SettingsFieldRow
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A right-click with all that the app's window has around its content, taken from where the window takes it.
 *
 * ⚠ All of it, always. In 2.24.0 its menus and the count of what is open were each right by themselves, and together any right-click that
 * opens a menu ended the app: the count had put a scene of its own in the place of Compose's, and a menu at the pointer casts that to a
 * class of Compose's.
 */
@OptIn(ExperimentalTestApi::class)
class RightClickTest {
    private lateinit var words: PlatformLocalization
    private val clipboard = SomebodysClipboard()

    private fun window(content: @Composable () -> Unit, test: WindowRig.() -> Unit) = inWindow(clipboard = clipboard, content = {
        words = LocalLocalization.current
        Column(Modifier.fillMaxSize().padding(20.dp)) { content() }
    }) {
        assertFalse(store.open.any, "nothing is open yet")
        test()
    }

    /** A right-click there offers just [these]. The menu is known while it is open, and gone after a click beside it. Nothing to offer: nothing opens. */
    private fun WindowRig.offers(at: SemanticsNodeInteraction, vararg these: String, why: String = "") {
        at.performMouseInput { rightClick() }
        // The clipboard is asked by a thread of its own, for as long as TextMenu waits at most.
        if (these.isNotEmpty()) until("a menu $why") { store.open.any } else repeat(40) { frames(1); Thread.sleep(10) }
        frames()
        assertEquals(these.toList(), all.filter { test.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }, why)
        assertEquals(these.isNotEmpty(), store.open.any, why)
        if (these.isNotEmpty()) closes()
    }

    private fun WindowRig.closes() {
        test.onNodeWithTag(FAR, useUnmergedTree = true).performMouseInput { click() }
        frames()
        assertFalse(store.open.any, "the menu is closed")
        assertEquals(0, test.onAllNodesWithText(words.selectAll).fetchSemanticsNodes().size)
    }

    @Composable
    private fun Far() = Text("somewhere else", Modifier.padding(top = 300.dp, start = 500.dp).testTag(FAR))

    private fun WindowRig.field(name: String = "field") = test.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetSelection) and (hasTestTag(name) or hasAnyAncestor(hasTestTag(name))))
    private fun WindowRig.select(name: String, from: Int, to: Int) {
        field(name).performClick(); frames(3)
        field(name).performSemanticsAction(SemanticsActions.SetSelection) { it(from, to, false) }
        frames(3)
    }

    @Test
    fun `on a row its menu opens, and does what is chosen`() {
        var renamed = 0
        window({ RowMenu({ listOf(HuginnMenuItem("Rename…") { renamed++ }, HuginnMenuItem("Kill session") {}) }) { Text("a session") }; Far() }) {
            test.onNodeWithText("a session").performMouseInput { rightClick() }
            frames()
            test.onNodeWithText("Kill session").assertExists()
            assertTrue(store.open.any, "the menu is open")
            closes()
            test.onNodeWithText("Kill session").assertDoesNotExist()
            test.onNodeWithText("a session").performMouseInput { rightClick() }
            frames()
            test.onNodeWithText("Rename…").performClick()
            frames()
            assertEquals(1, renamed)
            assertFalse(store.open.any)
        }
    }

    /** ⚠ The first menu is over an empty field. Compose kept that one's list, so there was no Cut, Copy or Paste from then on. */
    @Test
    fun `a field offers what fits it each time, whatever its menu held before`() {
        var mine by mutableStateOf("")
        window({ OutlinedTextField(mine, { mine = it }, Modifier.testTag("field")); Far() }) {
            offers(field(), why = "empty, and nothing to paste")
            clipboard.holds = "from elsewhere"
            offers(field(), words.paste)
            mine = "words of mine"
            frames()
            select("field", 0, 5)
            offers(field(), *all.toTypedArray(), why = "with a selection")
            clipboard.holds = null
            select("field", 0, 5)
            offers(field(), words.cut, words.copy, words.selectAll, why = "nothing to paste any more")
            mine = ""
            frames()
            offers(field(), why = "empty again")
        }
    }
    private val all get() = listOf(words.cut, words.copy, words.paste, words.selectAll)

    @Test
    fun `what is chosen there is done, and Paste takes what the clipboard holds by then`() {
        var mine by mutableStateOf("words of mine")
        window({ OutlinedTextField(mine, { mine = it }, Modifier.testTag("field")); Far() }) {
            fun choose(what: String) {
                field().performMouseInput { rightClick() }
                until(what) { test.onAllNodesWithText(what).fetchSemanticsNodes().isNotEmpty() }
                test.onNodeWithText(what).performClick()
                frames()
                assertFalse(store.open.any)
            }
            select("field", 0, 5)
            choose(words.cut)
            assertEquals(" of mine" to "words", mine to clipboard.holds)
            choose(words.selectAll)
            clipboard.askedBy.clear()
            field().performMouseInput { rightClick() }
            until("Paste") { test.onAllNodesWithText(words.paste).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(clipboard.askedBy.isNotEmpty() && clipboard.askedBy.none { it == Thread.currentThread().name.substringBefore(" @") || it.startsWith("AWT") }, "asked by ${clipboard.askedBy}")
            clipboard.holds = "newer"
            test.onNodeWithText(words.paste).performClick()
            until("the paste") { mine == "newer" }
        }
    }

    /** Another program can hold the clipboard. The window goes on, and its menu comes without Paste. */
    @Test
    fun `a clipboard that does not answer holds nothing up`() {
        val answers = CountDownLatch(1)
        clipboard.holds = "late"
        clipboard.waits = { answers.await() }
        try {
            window({ OutlinedTextField("words of mine", {}, Modifier.testTag("field")); Far() }) {
                field().performMouseInput { rightClick() }
                until("the menu") { test.onAllNodesWithText(words.selectAll).fetchSemanticsNodes().isNotEmpty() }
                answers.countDown()
                frames()
                test.onNodeWithText(words.paste).assertDoesNotExist()
                closes()
            }
        } finally { answers.countDown() }
    }

    @Test
    fun `a field that is only read offers Copy and no change`() {
        clipboard.holds = "from elsewhere"
        window({ OutlinedTextField("to be read", {}, Modifier.testTag("field"), readOnly = true); Far() }) {
            select("field", 0, 5)
            offers(field(), words.copy, words.selectAll)
        }
    }

    @Test
    fun `a password can be pasted, and neither cut nor copied`() {
        clipboard.holds = "from elsewhere"
        window({ OutlinedTextField("secret", {}, Modifier.testTag("field"), visualTransformation = PasswordVisualTransformation()); Far() }) {
            select("field", 0, 6)
            offers(field(), words.paste)
        }
    }

    @Test
    fun `in the address field of the first setup the menu to paste with opens`() = window({
        var address by remember { mutableStateOf("huginn.example.net") }
        SettingsFieldRow("host.address", "Address", address, { address = it })
        Far()
    }) {
        clipboard.holds = "192.0.2.7"
        offers(field("host.address"), words.paste, words.selectAll)
    }

    @Test
    fun `in the message box its menu opens`() = window({
        var draft by remember { mutableStateOf(TextFieldValue("words of mine", TextRange(0, 5))) }
        ComposerFrame(draft, { draft = it }, { "Send" }, {}, "Interrupt", false, {}, true, {}, Modifier.testTag("field"))
        Far()
    }) { offers(field(), words.cut, words.copy, words.selectAll) }

    @Test
    fun `on chosen words of a conversation its menu opens`() = window({
        WithTranscriptSelectionMenu(remember { SelectionVerbs({}, {}, {}, {}) }, null) { SelectionContainer { Text("something it said") } }
        Far()
    }) {
        test.onNodeWithText("something it said").performMouseInput { doubleClick() }
        frames()
        clipboard.holds = "from elsewhere"
        offers(test.onNodeWithText("something it said"), words.copy)
    }

    @Test
    fun `in a field of a dialog its menu opens over it, and the dialog is still known after that`() {
        var asks by mutableStateOf(false)
        window({ if (asks) AlertDialog({ asks = false }, confirmButton = {}, text = { SettingsFieldRow("name", "Name", "orchard", {}) }) }) {
            asks = true
            frames()
            assertTrue(store.open.any, "the dialog")
            test.onNode(hasSetTextAction()).performMouseInput { rightClick() }
            until("its menu") { test.onAllNodesWithText(words.selectAll).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(store.open.any, "the menu over the dialog")
            press(Key.Escape)
            test.onNodeWithText(words.selectAll).assertDoesNotExist()
            assertTrue(asks && store.open.any, "Escape closes the menu, and the dialog is there still")
            press(Key.Escape)
            assertFalse(asks, "the next one closes the dialog")
            frames()
            assertFalse(store.open.any, "the dialog is closed")
        }
    }

    @Test
    fun `a tip at the pointer comes, and is nothing that is open`() = window({ Tip("what it is") { Text("a mark") }; Far() }) {
        test.onNodeWithText("a mark").performMouseInput { moveTo(Offset(2f, 2f)); moveBy(Offset(1f, 1f)) }
        frames(60)
        test.onNodeWithText("what it is").assertExists()
        assertFalse(store.open.any)
        test.onNodeWithText("a mark").performMouseInput { rightClick() }
        frames()
        assertFalse(store.open.any)
    }

    private companion object { const val FAR = "far" }
}
