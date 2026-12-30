package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** A table in a conversation, with the letters as large as the person has set them. There is room for all of it beside itself. */
@OptIn(ExperimentalTestApi::class)
class TableFinalReviewTest {
    private val table = "| Bed | Litres | Days |\n|---|---|---|\n| Apples | 18 | Tuesday |\n| Greenhouse | 6 | Friday |"

    /** The cells that are drawn in more than one line, though each of them is one word. */
    private fun broken(scale: Float): List<String> {
        val broken = mutableListOf<String>()
        runComposeUiTest {
            setContent { HuginnTheme(textScale = scale) { Box(Modifier.width(1000.dp)) { MarkdownText(table) } } }
            fun tall(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().size.height
            val one = tall(onNodeWithText("18", substring = true))
            for (word in listOf("Bed", "Litres", "Days", "Apples", "Tuesday", "Greenhouse", "Friday"))
                if (tall(onNodeWithText(word, substring = true)) > one) broken += word
        }
        return broken
    }

    @Test
    fun `no word of a table is broken at the usual size`() = assertEquals(emptyList(), broken(1f))

    @Test
    fun `no word of a table is broken at 125 percent`() = assertEquals(emptyList(), broken(1.25f))

    @Test
    fun `no word of a table is broken at 150 percent`() = assertEquals(emptyList(), broken(1.5f))
}
