package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

/** A list's numbers in a phone's width, with the text as large as people set it. */
@OptIn(ExperimentalTestApi::class)
class ListNumbersInLargeTextTest {
    @Test
    fun `a number stands on one line`() = runComposeUiTest {
        val text = mutableStateOf(1f)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, text.value)) {
                Box(Modifier.width(320.dp)) { MarkdownText("1. one\n10. ten") }
            }
        }
        val broken = mutableListOf<String>()
        for (size in listOf(1f, 1.25f, 1.5f, 2f)) {
            text.value = size
            waitForIdle()
            for ((number, words) in listOf("1." to "one", "10." to "ten")) {
                val high = onNodeWithText(number).fetchSemanticsNode().size.height
                val line = onNodeWithText(words).fetchSemanticsNode().size.height
                if (high > line * 3 / 2) broken += "$number at $size is $high high, its line $line"
            }
        }
        assertTrue(broken.isEmpty(), broken.joinToString("\n"))
    }
}
