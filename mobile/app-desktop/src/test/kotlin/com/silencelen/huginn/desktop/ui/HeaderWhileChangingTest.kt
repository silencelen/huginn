package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.ui.chat.ChatTopBar
import com.silencelen.huginn.desktop.ui.common.HeaderLine
import com.silencelen.huginn.desktop.ui.common.HeaderName
import com.silencelen.huginn.desktop.ui.common.HeaderPicker
import com.silencelen.huginn.desktop.ui.common.HeaderPiece
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The line over a conversation while its window changes with a menu of it open, and while a chat is at work. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class HeaderWhileChangingTest {
    private fun WindowRig.nodes(): List<Pair<SemanticsNode, Int>> {
        val out = mutableListOf<Pair<SemanticsNode, Int>>()
        fun walk(n: SemanticsNode, root: Int) { out += n to root; if (!n.config.isClearingSemantics) n.children.forEach { walk(it, root) } }
        test.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEachIndexed { i, n -> walk(n, i) }
        return out
    }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty() + config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("").orEmpty()
    private fun SemanticsNode.at() = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))
    private fun WindowRig.place(words: String): Rect? = nodes().firstOrNull { it.first.words() == words }?.first?.at()
    private fun WindowRig.click(at: Offset) {
        test.runOnUiThread {
            for (type in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release))
                test.scene.sendPointerEvent(type, at, buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press), button = PointerButton.Primary.takeIf { type != PointerEventType.Move })
        }
        frames(12)
    }
    private fun WindowRig.roots() = test.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()

    private fun line(first: Int, picked: MutableList<String>, test: WindowRig.(set: (Int) -> Unit) -> Unit) {
        val wide = mutableStateOf(first)
        inWindow(Size(1000f, 500f), content = {
            Box { Box(Modifier.width(wide.value.dp)) {
                HeaderLine(
                    listOf(
                        HeaderPiece("mode", rank = 0) { Text("Default mode") },
                        HeaderPicker("Effort", "High", listOf("low" to "Low", "max" to "Max")) { picked += "effort $it" }.piece(rank = 4),
                        HeaderPicker("Model", "Opus", listOf("o" to "Opus one", "s" to "Sonnet one")) { picked += "model $it" }.piece(rank = 2),
                    ), "More for this session", Modifier.fillMaxWidth(),
                ) { Row { HeaderName("Fixing the parser") } }
            } }
        }) { frames(8); test { w -> this.test.runOnUiThread { wide.value = w }; frames(20) } }
    }

    @Test
    fun `a menu that is open while its window gets wide is not left with nothing in it`() {
        line(300, mutableListOf()) { set ->
            click(place("More for this session")!!.center)
            assertTrue(place("Effort: High") != null, "the menu is open")
            set(900)
            val open = roots().drop(1)
            assertTrue(open.isEmpty() || nodes().any { it.second > 0 && it.first.words().isNotEmpty() }, "an empty menu is left: ${open.map { r -> r.children.map { it.at() } }}")
        }
    }

    @Test
    fun `what a chat is doing moves none of its controls in and out of the line`() {
        val wide = mutableStateOf(900); val doing = mutableStateOf<String?>(null)
        val moves = mutableListOf<String>()
        inWindow(Size(1000f, 500f), content = {
            Box { Box(Modifier.width(wide.value.dp)) {
                ChatTopBar(title = "A chat about the greenhouse", running = true, activity = doing.value, mode = "act", model = null, effort = null, models = emptyList(), optionsEnabled = false, started = true, onMode = {}, onModel = {}, onEffort = {}, onRename = {}, onDelete = {})
            } }
        }) {
            for (w in 420..900 step 4) {
                val seen = LinkedHashMap<String, Set<String>>()
                for (d in listOf(null, "Bash", "thinking", "mcp__browser__take_screenshot")) {
                    test.runOnUiThread { wide.value = w; doing.value = d }; frames(4)
                    seen["$d"] = listOf("Default model", "Default effort").filterTo(sortedSetOf()) { place(it) != null }
                }
                if (seen.values.toSet().size > 1) moves += "$w: $seen"
            }
            assertTrue(moves.isEmpty(), "at ${moves.size} of 121 widths, first ${moves.firstOrNull()}")
        }
    }
}
