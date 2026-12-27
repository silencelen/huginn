package com.silencelen.huginn.desktop.desk

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals

/** The buddy's menu on the desktop: where it opens, and its rows. */
@OptIn(ExperimentalTestApi::class)
class DeskMenuTest {
    private val screen = Rectangle(0, 0, 1600, 900)

    @Test
    fun `it opens over the buddy's head, and all of it is on the screen`() {
        assertEquals(Rectangle(700, 864 - 62 - 94, 240, 94), menuAt(BuddySpot(700f, 864f), 240, 94, screen))
        assertEquals(Rectangle(1360, 864 - 62 - 94, 240, 94), menuAt(BuddySpot(1512f, 864f), 240, 94, screen))
        // The screen to the left of the first one.
        assertEquals(Rectangle(-1280, 708, 240, 94), menuAt(BuddySpot(-1290f, 864f), 240, 94, Rectangle(-1280, 0, 1280, 1024)))
    }

    @Test
    fun `it opens under its feet where there is no room over it`() {
        assertEquals(Rectangle(700, 120, 240, 94), menuAt(BuddySpot(700f, 120f), 240, 94, screen))
        assertEquals(Rectangle(700, 6, 240, 94), menuAt(BuddySpot(700f, 80f), 240, 94, Rectangle(0, 0, 1600, 100)))
    }

    @Test
    fun `there is room for the words of every row, and each does what it says`() = runComposeUiTest {
        val picked = mutableListOf<String>()
        val rows = listOf(DeskWords.OPEN, DeskWords.HOME, DeskWords.KEEP).map { it to { picked += it } }
        setContent { HuginnTheme(darkTheme = true) { Box(Modifier.size(DESK_MENU_WIDE.dp, (rows.size * DESK_MENU_ROW + 2 * DESK_MENU_EDGE).dp)) { DeskMenuRows(rows) { press -> press() } } } }
        for ((words, _) in rows) {
            val laid = mutableListOf<TextLayoutResult>()
            onNodeWithText(words).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(laid)
            assertEquals(words.length, laid.single().getLineEnd(0), words)
            onNodeWithText(words).performClick()
        }
        assertEquals(rows.map { it.first }, picked)
    }
}
