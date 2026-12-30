package com.silencelen.huginn.ui.system

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toSize

/** What stands on the screen, as a reader and as a screen reader meet it. */
@OptIn(ExperimentalTestApi::class)
internal object WordsOnScreen {

    /** [content] in a column [width] wide, one pixel to the dp, with the text [fontScale] times as large. */
    fun ComposeUiTest.show(width: Dp, fontScale: Float = 1f, content: @Composable () -> Unit) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                MaterialTheme { Box(Modifier.width(width)) { content() } }
            }
        }
        waitForIdle()
    }

    private fun under(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::under)

    fun ComposeUiTest.nodes(merged: Boolean = false): List<SemanticsNode> =
        onAllNodes(isRoot(), useUnmergedTree = !merged).fetchSemanticsNodes().flatMap(::under)

    /** One text as it was laid out: where it stands, and how its lines were broken. */
    class Word(val text: String, val at: Rect, val layout: TextLayoutResult) {
        /** Every letter of it is to be read. */
        val whole: Boolean get() = layout.lineCount > 0 && layout.getLineEnd(layout.lineCount - 1) == text.length &&
            (0 until layout.lineCount).none { layout.isLineEllipsized(it) || layout.getLineRight(it) - layout.getLineLeft(it) > at.width + 1f }
        val lines: List<String> get() = (0 until layout.lineCount).map { text.substring(layout.getLineStart(it), layout.getLineEnd(it)) }
        /** A line ends in the middle of a word. */
        val broken: Boolean get() = lines.dropLast(1).any { it.isNotEmpty() && !it.last().isWhitespace() && it.last() !in "-/·:.," }
    }

    fun ComposeUiTest.words(): List<Word> = nodes().mapNotNull { n ->
        val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } ?: return@mapNotNull null
        val got = mutableListOf<TextLayoutResult>()
        n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(got)
        // Where it was laid out, also when a scrolling row shows only a part of it.
        got.firstOrNull()?.let { Word(text, Rect(n.positionInRoot, n.size.toSize()), it) }
    }

    fun ComposeUiTest.word(text: String): Word =
        words().firstOrNull { it.text == text } ?: error("\"$text\" is nowhere; there is: ${words().map { it.text }}")

    /**
     * The controls a screen reader stops at without a word to say: something that can be pressed or switched, and neither it nor
     * anything read with it has a text or a description. A slider is one of them.
     */
    fun ComposeUiTest.nameless(): List<String> = nodes(merged = true).filter { n ->
        val c = n.config
        (c.contains(SemanticsActions.OnClick) || c.contains(SemanticsProperties.ToggleableState) || c.contains(SemanticsActions.SetProgress)) &&
            c.getOrNull(SemanticsProperties.Text).orEmpty().none { it.text.isNotBlank() } &&
            c.getOrNull(SemanticsProperties.ContentDescription).orEmpty().none { it.isNotBlank() } &&
            c.getOrNull(SemanticsProperties.EditableText) == null
    }.map { n -> "${n.config.getOrNull(SemanticsProperties.Role) ?: "control"} at ${n.boundsInRoot}" }
}
