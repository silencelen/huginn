package com.silencelen.huginn.desktop.look

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.ui.Cheatsheet
import com.silencelen.huginn.desktop.ui.POINTER_HELP
import com.silencelen.huginn.desktop.ui.common.HuginnMenuItem
import com.silencelen.huginn.desktop.ui.common.RestartWords
import com.silencelen.huginn.desktop.ui.common.RowMenu
import com.silencelen.huginn.desktop.ui.common.WithHuginnMenus
import com.silencelen.huginn.settings.TextSize
import kotlin.test.Test
import kotlin.test.assertTrue

/** The largest text in a window half a screen wide. */
@OptIn(ExperimentalTestApi::class)
class LargeTextFitsTest {
    @Test
    fun `the sheet of keys says all of what the pointer does`() = runComposeUiTest {
        setContent {
            DesktopTheme(textScale = TextSize.MOST / 100f) { Box(Modifier.size(900.dp, 700.dp)) { Cheatsheet {} } }
        }
        for ((_, what) in POINTER_HELP) {
            // The sheet is one thing to press, and so one node with all of its words, unless it is asked for them one by one.
            val row = onNodeWithText(what, useUnmergedTree = true)
            val at = row.getUnclippedBoundsInRoot()
            assertTrue(at.left >= 0.dp && at.right <= 900.dp, "$what: $at")
            val drawn = mutableListOf<TextLayoutResult>()
            row.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(drawn)
            val (wide, needs) = drawn.single().run { size.width to multiParagraph.intrinsics.maxIntrinsicWidth }
            assertTrue(needs <= wide, "$what is cut: it needs $needs and has $wide")
        }
    }

    @Test
    fun `a right click's menu says all of its longest verb`() = runComposeUiTest {
        setContent {
            DesktopTheme(textScale = TextSize.MOST / 100f) {
                WithHuginnMenus { Box(Modifier.size(900.dp, 600.dp)) { RowMenu({ listOf(HuginnMenuItem(RestartWords.MENU) {}) }) { Text("a row") } } }
            }
        }
        onNodeWithText("a row").performMouseInput { rightClick() }
        val drawn = mutableListOf<TextLayoutResult>()
        onNodeWithText(RestartWords.MENU, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(drawn)
        drawn.single().run { assertTrue(multiParagraph.intrinsics.maxIntrinsicWidth <= size.width, "it needs ${multiParagraph.intrinsics.maxIntrinsicWidth} and has ${size.width}") }
    }
}
