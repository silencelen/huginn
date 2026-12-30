package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The columns of a table: no word is broken in the middle, whatever its letters, its face or the size of the text. */
@OptIn(ExperimentalTestApi::class)
class TableWidthsTest {
    private fun wide(want: List<Int>, word: List<Int> = want.map { 0 }, room: Int = 0) =
        tableWidths(want.toIntArray(), word.toIntArray(), room, least = 44, most = 210, last = 640)

    @Test
    fun `a column is as wide as what is in it and wraps where that is too much`() {
        assertContentEquals(intArrayOf(44, 120, 210), wide(listOf(5, 120, 900)))
        assertContentEquals(intArrayOf(44, 260), wide(listOf(5, 900), word = listOf(5, 260)), "its longest word is not broken")
        assertContentEquals(intArrayOf(640), wide(listOf(90_000), word = listOf(90_000)), "and nothing makes it endless")
        assertEquals(0, wide(emptyList()).size)
    }

    @Test
    fun `free room goes to the columns that wrap`() {
        assertContentEquals(intArrayOf(60, 340), wide(listOf(60, 900), room = 400))
        assertContentEquals(intArrayOf(230, 370), wide(listOf(230, 900), room = 600), "who needs little gets it first")
        assertContentEquals(intArrayOf(60, 100), wide(listOf(60, 100), room = 400), "what fits takes no more than it needs")
        assertContentEquals(intArrayOf(210, 210), wide(listOf(900, 900), room = 300), "with no room left the table scrolls")
        assertContentEquals(intArrayOf(640), wide(listOf(9_000), room = 2_000))
    }

    @Test
    fun `a very long word may go on in another line after one of its parts only`() {
        fun parts(text: String) = placesIn(text).let { at -> (listOf(0) + at).zip(at + text.length).map { (a, b) -> text.substring(a, b) } }
        assertEquals(listOf("mobile/", "ui/", "src/", "commonMain/", "MarkdownText.kt"), parts("mobile/ui/src/commonMain/MarkdownText.kt"))
        assertEquals(listOf("see ", "the ", "mobile/").joinToString(""), parts("see the mobile/ui/src/commonMain/MarkdownText.kt").first())
        assertEquals(listOf("a".repeat(24), "a".repeat(24), "a".repeat(16)), parts("a".repeat(64)))
        assertEquals(40, parts("\u4F60\u597D".repeat(20)).size)
        for (whole in listOf("", "internationalization_of_it", "word ".repeat(40), "WateringScheduleOfTheWholeGreenhouse.kt", "0123456789".repeat(4), "orchard/2026/12/28/2026/12/28/2026")) assertEquals(listOf(whole), parts(whole))
        // A sign of two halves stays one.
        assertTrue(placesIn("\uD83D\uDC69x".repeat(60)).none { "\uD83D\uDC69x".repeat(60)[it].isLowSurrogate() })
    }

    @Test
    fun `what is bold is measured bold`() {
        val cell = buildAnnotatedString {
            append("see ")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("com/example/orchard/watering/Can") }
            append(".")
        }
        val out = wordByWord(cell)
        assertEquals("see\ncom/\nexample/\norchard/\nwatering/\nCan.", out.text)
        assertEquals("com/\nexample/\norchard/\nwatering/\nCan", out.spanStyles.single().let { out.text.substring(it.start, it.end) })
        assertEquals("and/or", wordByWord(AnnotatedString("and/or")).text)
        assertEquals(listOf(0, 0, 3, 5), listOf("", " \n ", "a bcd", "water a").map(::longestWord))
    }

    @Test
    fun `nothing is put into the text that is drawn and copied`() {
        val path = "mobile/ui/src/commonMain/kotlin/com/example/orchard/MarkdownText.kt"
        drawn("| What | Where |\n|---|---|\n| File | $path |", 1f, 387) {
            val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }
            assertTrue(path + TableMarks.ROW in texts, "$texts")
        }
    }

    /** Each cell with the lines it is drawn in. */
    private fun ComposeUiTest.lines(): Map<String, List<String>> {
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
        return texts.associate { n: SemanticsNode ->
            val drawn = mutableListOf<TextLayoutResult>().also { n.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.first()
            val all = n.config.getOrNull(SemanticsProperties.Text)!!.single().text
            TableMarks.strip(all) to (0 until drawn.lineCount).map { TableMarks.strip(all.substring(drawn.getLineStart(it), drawn.getLineEnd(it))) }
        }
    }

    private fun drawn(table: String, scale: Float, room: Int, look: ComposeUiTest.(Map<String, List<String>>) -> Unit) = runComposeUiTest {
        setContent { HuginnTheme(textScale = scale) { Box(Modifier.width(room.dp)) { SelectionContainer { MarkdownText(table) } } } }
        look(lines())
    }

    /** Wide letters, code, bold, a header longer than its column, and sentences: on a phone and in a window, with small and with large letters. */
    @Test
    fun `no word is broken at any size`() {
        val table = "| Watering schedule | WWWWMMMMWWWWMMMM | What |\n|---|---|---|\n" +
            "| `orchard.watering.Can` | **Greenhouse** | It waters the greenhouse and `RouteGuardReachTest.kt` says when |\n" +
            "| Straßenbahnhaltestelle | 18 l/m | 你好 and a sentence that is long enough to go on in another line of the table |"
        for (scale in listOf(0.8f, 1f, 1.25f, 1.5f, 2f)) for (room in listOf(200, 387, 700, 1_400)) drawn(table, scale, room) { cells ->
            assertEquals(9, cells.size)
            for ((cell, lines) in cells) for ((a, b) in lines.zipWithNext())
                assertTrue(a.last().isWhitespace() || a.last() in "/-", "\"$cell\" at $scale in $room dp is broken: $a|$b")
        }
    }

    @Test
    fun `a path breaks after a slash and a checksum anywhere, and neither makes the table endless`() {
        val path = "mobile/ui/src/commonMain/kotlin/com/example/orchard/ui/WateringScheduleOfTheGreenhouse.kt"
        val sum = "0123456789abcdef".repeat(4)
        for (scale in listOf(1f, 2f)) drawn("| What | Where |\n|---|---|\n| File | $path |\n| Sum | $sum |\n| Long | ${"x".repeat(5_000)} |", scale, 387) { cells ->
            val lines = cells.getValue(path)
            assertTrue(lines.size > 1)
            for (line in lines.dropLast(1)) assertTrue(line.endsWith("/"), "$lines")
            assertTrue(cells.getValue(sum).size in 2..6, "${cells[sum]}")
        }
    }

    @Test
    fun `a table with odd rows is drawn`() {
        for (table in listOf("| a | b |\n|---|---|", "| a |\n| b |", "|  |  |\n|---|---|\n|  |  |", "| a | b | c |\n|---|---|---|\n| only one |", "| a\n|---\n| b"))
            drawn(table, 1f, 300) { }
    }
}
