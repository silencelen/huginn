package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.GardenAir
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlin.test.Test
import kotlin.test.assertFalse

/** What is in the air is unpacked on other threads and comes a moment after the land: a garden in which nothing moves is looked at for longer than that. */
@OptIn(ExperimentalTestApi::class)
class GardenStillAirTest : GardenRig() {
    @Test
    fun `where nothing moves nothing falls, not even a moment later`() = runComposeUiTest {
        air = listOf(GardenAir(wide = 20, tall = 20, palette = mapOf("d" to "#ffff00"), rows = List(20) { "d...".repeat(5) }, by = listOf(5.0, 10.0)))
        weather = "storm"
        show(moves = false)
        val end = System.nanoTime() + 1_000_000_000
        while (System.nanoTime() < end) { Thread.sleep(3); mainClock.advanceTimeByFrame(); assertFalse(there("air")) }
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        assertFalse((0 until all.height).any { y -> (0 until all.width).any { x -> all[x, y] == Color.Yellow } })
    }
}
