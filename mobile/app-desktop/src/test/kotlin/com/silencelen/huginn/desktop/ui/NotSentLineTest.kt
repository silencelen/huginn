package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.Density
import com.silencelen.huginn.data.NotSentWords
import com.silencelen.huginn.desktop.View
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Words that no box has any more, on the line at the foot of the window. They are nowhere else, so they stay there until somebody has read them or has taken them along. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class NotSentLineTest {
    private var at = 0L
    private val waiting = NotSentWords(now = { at })
    private val copied = ArrayList<String>()

    /** The window's foot, with what waits there. The clipboard takes it or, as another program has it open, does not. */
    private fun foot(size: Size = Size(900f, 200f), text: Float = 1f, error: String? = null, takes: Boolean = true, test: WindowRig.() -> Unit) = inWindow(size, content = {
        CompositionLocalProvider(LocalDensity provides Density(1f, text)) {
            val all by waiting.all.collectAsState()
            Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.weight(1f))
                Box(Modifier.fillMaxWidth()) { StatusLine(
                    view = View.SESSIONS, route = "", routeName = "", watchConnected = false, notifyEnabled = false, chats = emptyList(), sessions = emptyList(), rounds = emptyList(),
                    devices = emptyList(), pads = emptyList(), projects = emptyList(), apps = emptyList(), selected = 0, error = error, onDismissError = {}, onOpenSession = {}, onClearSelection = {},
                    notSent = all.firstOrNull(), onCopyWords = { one -> waiting.read(one) { copied += it; takes } }, onReadWords = { waiting.read(it) },
                ) }
            }
        }
    }) { frames(); test() }
    private fun WindowRig.screen() = test.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().filter { n -> n.config[SemanticsProperties.Text].any { it.isNotBlank() } }.joinToString(" | ") { n -> n.config[SemanticsProperties.Text].joinToString("") }
    private fun WindowRig.presses(what: String) { at += 1_000; test.onNode(hasText(what) and hasClickAction()).performMouseInput { click() }; frames(8) }

    @Test
    fun `it stays until it is dismissed or copied, and then the next one is there`() {
        waiting.says("“orchard” has ended. Not sent:", "prune the pears"); waiting.says("“a talk” has been deleted. Not sent:", "pick the plums")
        foot(error = "Huginn could not be reached.") {
            assertEquals("“orchard” has ended. Not sent: “prune the pears” | Copy | Dismiss", screen(), "before anything else that is said there")
            presses("Copy"); assertEquals("[prune the pears] “a talk” has been deleted. Not sent: “pick the plums” | Copy | Dismiss", "$copied ${screen()}")
            presses("Dismiss"); assertTrue("Huginn could not be reached." in screen() && "plums" !in screen(), screen()); assertEquals(1, copied.size)
        }
    }

    /** Sent twice to a session that has ended. The second was the first to Compose, and after that no press did anything any more. */
    @Test
    fun `the same words twice go with two presses`() {
        for (second in listOf("Dismiss", "Copy")) {
            repeat(2) { waiting.says("“orchard” has ended. Not sent:", "continue") }; copied.clear()
            foot { presses("Dismiss"); assertEquals(1, waiting.all.value.size); presses(second); assertEquals("${if (second == "Copy") listOf("continue") else emptyList()} 0", "$copied ${waiting.all.value.size}") }
        }
    }

    @Test
    fun `it stays where the clipboard did not take it`() {
        waiting.says("“orchard” has ended. Not sent:", "prune the pears")
        foot(takes = false) { presses("Copy"); assertEquals("[prune the pears] “orchard” has ended. Not sent: “prune the pears” | Copy | Dismiss", "$copied ${screen()}") }
    }

    /** All of them go to the clipboard, and the two buttons have their room however little there is. */
    @Test
    fun `long words leave room for the buttons`() {
        val words = "prune the pears, and the plums as well. ".repeat(20) + "\n/up/plan.txt"
        for ((wide, text) in listOf(560f to 1f, 560f to 1.5f, 1300f to 1f)) {
            waiting.says("“orchard” has ended. What you typed for it was not sent:", words)
            foot(Size(wide, 200f), text) {
                for (button in listOf("Copy", "Dismiss")) test.onNode(hasText(button) and hasClickAction()).fetchSemanticsNode().boundsInRoot.let {
                    assertTrue(it.width > 20 && it.left > wide / 3 && it.right <= wide, "$button at $it of $wide, text $text")
                }
                presses("Copy"); assertEquals(words.trim(), copied.last())
            }
        }
    }

    @Test
    fun `it can be read with the keyboard alone`() {
        waiting.says("“orchard” has ended. Not sent:", "prune the pears")
        foot { for (i in 0..8) { at += 1_000; press(Key.Tab); press(Key.Enter); if (waiting.all.value.isEmpty()) break }; assertEquals(0, waiting.all.value.size) }
    }
}
