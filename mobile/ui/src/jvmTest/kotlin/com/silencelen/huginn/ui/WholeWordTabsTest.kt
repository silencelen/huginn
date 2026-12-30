package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.system.WordsOnScreen.nameless
import com.silencelen.huginn.ui.system.WordsOnScreen.show
import com.silencelen.huginn.ui.system.WordsOnScreen.word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** "Conversatio / n" on half an open foldable, "Conversat / ion" with larger text: a tab's word is read whole. */
@OptIn(ExperimentalTestApi::class)
class WholeWordTabsTest {
    private val tabs = listOf("Conversation", "Screen", "Overview")

    @Test
    fun `no word breaks at any width and any size of text, and every tab can be reached`() {
        for (width in listOf(280, 330, 412, 730)) for (scale in listOf(1f, 1.5f, 2f)) runComposeUiTest {
            val pressed = mutableListOf<Int>()
            show(width.dp, scale) { WholeWordTabs(tabs, 0, { pressed += it }) }
            for (t in tabs) assertTrue(word(t).whole && word(t).lines.size == 1, "$width at $scale: ${word(t).lines}")
            for (t in tabs) { onNodeWithText(t).performScrollTo(); waitForIdle(); onNodeWithText(t).performClick() }
            assertEquals(listOf(0, 1, 2), pressed)
            assertEquals(emptyList(), nameless())
        }
    }

    @Test
    fun `whoever scrolls the tabs by hand is left alone while the width stays`() = runComposeUiTest {
        var mark by mutableStateOf(false)
        show(280.dp, 2f) { WholeWordTabs(tabs, 0, {}, marked = 1, mark = if (mark) ({ Box(Modifier.size(6.dp)) }) else null) }
        onNodeWithText("Overview").performScrollTo(); waitForIdle()
        val at = word("Overview").at.left
        mark = true; waitForIdle()
        assertEquals(at, word("Overview").at.left)
        assertTrue(word("Conversation").at.left < 0f, "control: the tabs are scrolled")
    }

    @Test
    fun `the tabs are alike while the words allow it, then each has what its word needs`() {
        assertEquals(listOf(200f, 200f, 200f), tabWidths(listOf(90f, 50f, 60f), 600f, 32f, 20f, 90f))
        val tight = tabWidths(listOf(90f, 50f, 60f), 330f, 32f, 20f, 90f)
        assertEquals(330f, tight.sum(), 0.01f)
        assertTrue(tight[0] >= 110f && tight.all { it >= 90f }, "$tight")
        assertTrue(tabWidths(listOf(180f, 100f, 130f), 412f, 32f, 20f, 90f).sum() > 412f, "too much for the width: it scrolls")
        assertEquals(emptyList(), tabWidths(emptyList(), 412f, 32f, 20f, 90f))
    }
}
