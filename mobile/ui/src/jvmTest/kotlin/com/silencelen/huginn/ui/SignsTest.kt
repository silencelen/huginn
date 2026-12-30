package com.silencelen.huginn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.App
import com.silencelen.huginn.ui.settings.SettingsStateDot
import com.silencelen.huginn.ui.settings.SetupRailEntry
import com.silencelen.huginn.ui.settings.SetupRailRows
import com.silencelen.huginn.ui.settings.SetupTone
import com.silencelen.huginn.ui.theme.FAILED_SIGN_TAG
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.StateDot
import com.silencelen.huginn.ui.theme.StateKind
import com.silencelen.huginn.ui.theme.StateSign
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a sign that stands alone says, for whoever sees all of its colours as one. */
@OptIn(ExperimentalTestApi::class)
class SignsTest {
    /** How much of that dot is ink, 0 to 1, in black on white and with one dot of the screen to a dp: no finer screen draws it worse. */
    private fun ComposeUiTest.inks(failed: Boolean, size: Int): Array<FloatArray> {
        setContent { Box(Modifier.testTag("sign").background(Color.White).padding(2.dp)) { StateSign(Color.Black, failed, size = size.dp) } }
        val it: ImageBitmap = onNodeWithTag("sign").captureToImage()
        val map = it.toPixelMap()
        return Array(map.height) { y -> FloatArray(map.width) { x -> 1 - map[x, y].red } }
    }

    private fun crossed(size: Int) = runComposeUiTest {
        val it = inks(failed = true, size)
        val mid = it.size / 2
        // The middles of the four sides are empty and the corners of its 8 dp are not; a dot has it the other way round.
        val sides = listOf(it[mid - 4][mid], it[mid + 3][mid], it[mid][mid - 4], it[mid][mid + 3])
        val corners = listOf(it[mid - 3][mid - 3], it[mid - 3][mid + 2], it[mid + 2][mid - 3], it[mid + 2][mid + 2])
        assertTrue(sides.all { s -> s < 0.1f }, "$size dp, sides: $sides")
        assertTrue(corners.all { c -> c > 0.6f }, "$size dp, corners: $corners")
        assertTrue(it[mid][mid] > 0.9f, "$size dp, the middle")
    }

    @Test
    fun `failed is a cross at the size of the rail`() = crossed(6)

    @Test
    fun `failed is a cross at the size of a list`() = crossed(8)

    @Test
    fun `everything else is a dot`() = runComposeUiTest {
        val it = inks(failed = false, 8)
        val mid = it.size / 2
        assertTrue(listOf(it[mid - 4][mid], it[mid + 3][mid], it[mid][mid - 4], it[mid][mid + 3]).all { s -> s > 0.6f })
        assertTrue(listOf(it[mid - 4][mid - 4], it[mid + 3][mid + 3]).all { c -> c < 0.1f })
    }

    /** Every place where one of a list says by a sign alone that it has failed. */
    @Test
    fun `each list draws it so`() = runComposeUiTest {
        setContent {
            HuginnTheme(darkTheme = false) {
                Box(Modifier.testTag("states")) { StateKind.entries.forEach { StateDot(it) } }
                Box(Modifier.testTag("route")) { SettingsStateDot(Color.Red, failed = true); SettingsStateDot(Color.Green) }
                Box(Modifier.testTag("setup").size(400.dp)) { SetupRailRows(SetupTone.entries.map { SetupRailEntry(it.name, 1, it.name, "words", it, here = false) }, onOpen = {}) }
                Box(Modifier.testTag("apps").size(400.dp)) { AppsStatusCard(listOf(app("a", up = true), app("b", up = false), app("c", up = null)), nowMs = 0, onOpen = {}) }
            }
        }
        waitForIdle()
        for (where in listOf("states", "route", "setup", "apps")) assertEquals(1, onAllNodesWithTag(FAILED_SIGN_TAG, useUnmergedTree = true).fetchSemanticsNodes().count { n -> generateSequence(n.parent) { it.parent }.any { p -> p.config.any { (k, v) -> k.name == "TestTag" && v == where } } }, where)
    }

    private fun app(id: String, up: Boolean?) = App(id = id, name = id, up = up)
}
