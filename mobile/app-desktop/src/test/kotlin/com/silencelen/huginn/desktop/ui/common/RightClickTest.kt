package com.silencelen.huginn.desktop.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLocalization
import androidx.compose.ui.platform.PlatformLocalization
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.settings.SettingsFieldRow
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A right-click with all that the app's window has around its content: its own menus, which open at the pointer, and the count of what is open.
 *
 * ⚠ Both of them, always. In 2.24.0 each was right by itself, and together any right-click that opens a menu ended the app: the count had
 * put a scene of its own in the place of Compose's, and a menu at the pointer casts that to a class of Compose's.
 */
@OptIn(ExperimentalTestApi::class)
class RightClickTest {
    private val things = OpenThings()
    private lateinit var words: PlatformLocalization

    private fun window(content: @Composable () -> Unit, test: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(Size(900f, 700f)) {
        mainClock.autoAdvance = false
        setContent {
            SeesWhatOpens(things)
            HuginnTheme(darkTheme = true, rowMetrics = DesktopRowMetrics, monoStyle = MonoStyleDesktop, rootSurface = true) {
                WithHuginnMenus {
                    words = LocalLocalization.current
                    Column(Modifier.fillMaxSize().padding(20.dp)) { content() }
                }
            }
        }
        frames()
        assertFalse(things.any, "nothing is open yet")
        test()
    }

    private fun ComposeUiTest.frames(n: Int = 40) = repeat(n) { mainClock.advanceTimeByFrame() }

    /** Right-clicks it: the menu with [item] opens, is known while it is open, and is gone after a click beside it. */
    private fun ComposeUiTest.opens(at: SemanticsNodeInteraction, item: String) {
        at.performMouseInput { rightClick() }
        frames()
        onNodeWithText(item).assertExists()
        assertTrue(things.any, "the menu is open")
        onNodeWithTag(FAR, useUnmergedTree = true).performMouseInput { click() }
        frames()
        onNodeWithText(item).assertDoesNotExist()
        assertFalse(things.any, "the menu is closed")
    }

    @Composable
    private fun Far() = Text("somewhere else", Modifier.padding(top = 300.dp, start = 500.dp).testTag(FAR))

    @Test
    fun `on a row its menu opens, and does what is chosen`() {
        var renamed = 0
        window({ RowMenu({ listOf(HuginnMenuItem("Rename…") { renamed++ }, HuginnMenuItem("Kill session") {}) }) { Text("a session") }; Far() }) {
            opens(onNodeWithText("a session"), "Kill session")
            onNodeWithText("a session").performMouseInput { rightClick() }
            frames()
            onNodeWithText("Rename…").performClick()
            frames()
            assertEquals(1, renamed)
            assertFalse(things.any)
        }
    }

    @Test
    fun `in the address field of the first setup the menu to paste with opens`() = window({
        var address by remember { mutableStateOf("huginn.example.net") }
        SettingsFieldRow("host.address", "Address", address, { address = it })
        Far()
    }) { opens(onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("host.address"))), words.selectAll) }

    @Test
    fun `in the message box its menu opens`() = window({
        var draft by remember { mutableStateOf(TextFieldValue("words of mine")) }
        ComposerFrame(draft, { draft = it }, { "Send" }, {}, "Interrupt", false, {}, true, {}, Modifier.testTag("field"))
        Far()
    }) { opens(onNodeWithTag("field"), words.selectAll) }

    @Test
    fun `on chosen words of a conversation its menu opens`() = window({
        WithTranscriptSelectionMenu(remember { SelectionVerbs({}, {}, {}, {}) }, null) { SelectionContainer { Text("something it said") } }
        Far()
    }) {
        onNodeWithText("something it said").performMouseInput { doubleClick() }
        frames()
        opens(onNodeWithText("something it said"), words.copy)
    }

    @Test
    fun `in a field of a dialog its menu opens over it, and the dialog is still known after that`() {
        var asks by mutableStateOf(false)
        window({ if (asks) AlertDialog({ asks = false }, confirmButton = {}, text = { SettingsFieldRow("name", "Name", "orchard", {}) }) }) {
            asks = true
            frames()
            assertTrue(things.any, "the dialog")
            onNode(hasSetTextAction()).performMouseInput { rightClick() }
            frames()
            assertTrue(things.any, "the menu over the dialog")
            onNodeWithText(words.selectAll).performClick()
            frames()
            onNodeWithText(words.selectAll).assertDoesNotExist()
            assertTrue(things.any, "the dialog is there still")
            asks = false
            frames()
            assertFalse(things.any, "the dialog is closed")
        }
    }

    @Test
    fun `a tip at the pointer comes, and is nothing that is open`() = window({ Tip("what it is") { Text("a mark") }; Far() }) {
        onNodeWithText("a mark").performMouseInput { moveTo(Offset(2f, 2f)); moveBy(Offset(1f, 1f)) }
        frames(60)
        onNodeWithText("what it is").assertExists()
        assertFalse(things.any)
        onNodeWithText("a mark").performMouseInput { rightClick() }
        frames()
        assertFalse(things.any)
    }

    private companion object { const val FAR = "far" }
}
