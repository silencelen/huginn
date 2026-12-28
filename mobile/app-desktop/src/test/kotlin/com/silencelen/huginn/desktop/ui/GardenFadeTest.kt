package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What there is to be seen of the garden comes in together, quietly and quickly, once all of it is painted. */
@OptIn(ExperimentalTestApi::class)
class GardenFadeTest : GardenRig() {
    private companion object {
        const val AIR = "#90c0e0"
        const val HILL = "#e0e0ff"
        /** In the sky, on the hill and on the grass, by columns of the view and rows of the garden, where nothing stands before them. */
        val PLACES = listOf(AIR to (10 to 60), HILL to (35 to 85), GRASS to (10 to 165))
    }

    private fun plain(colour: String, wide: Int, tall: Int) = GardenPicture(wide = wide, tall = tall, palette = mapOf("a" to colour), rows = List(tall) { "a".repeat(wide) })
    private fun layered(p: GardenPicture) = p.copy(
        crown = 0, sky = List(p.wide) { 100 }, rows = p.rows.mapIndexed { y, row -> if (y < 100) row.replace('s', '.') else row },
        behind = GardenBehind(sky = plain(AIR, 4, 140), far = listOf(GardenFar(from = -100, top = 70, rests = 150, lags = 0.33f, covers = listOf(0, p.wide), seen = listOf(0, p.wide, 0), wide = p.wide + 200, tall = 40, palette = mapOf("h" to HILL), rows = List(40) { "h".repeat(p.wide + 200) }))),
    )

    private fun ink(hex: String) = Color(0xFF000000 or hex.drop(1).toLong(16))
    private fun ComposeUiTest.shot() = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()

    private fun Color.light() = red + green + blue

    /** How much of each of the [PLACES] is seen in one frame, over the black it lies on. */
    private fun ComposeUiTest.seen(): List<Float> = shot().let { all ->
        val top = spot(0, 0).y
        PLACES.map { (colour, at) -> all[at.first * PX, (top + at.second * PX).toInt()].light() / ink(colour).light() }
    }

    private fun onBlack() { under = { Box(Modifier.size(size).background(Color.Black)) } }

    /** Every frame from the first in which the page is there on, for so long: how much is seen of the garden in it. */
    private fun ComposeUiTest.comes(moves: Boolean = true): List<List<Float>> {
        onBlack()
        show(moves)
        // Whoever comes back finds nothing painted: too much has been since.
        open = false
        pass(200)
        visit = visits()
        open = true
        val all = ArrayList<List<Float>>()
        val end = System.nanoTime() + 10_000_000_000
        while (all.size < FRAMES) {
            check(System.nanoTime() < end) { "nothing comes" }
            mainClock.advanceTimeByFrame()
            if (!there("silo")) { Thread.sleep(3); continue }
            all += seen()
        }
        return all
    }

    @Test
    fun `all of it comes in together and in about a quarter of a second`() = runComposeUiTest {
        inLayers = ::layered
        val all = comes()
        for (now in all) assertTrue(now.max() - now.min() < 0.06f, "not together: $now")
        val much = all.map { it.average() }
        assertTrue(much.first() < 0.15 && much.zipWithNext().all { (a, b) -> b >= a - 0.02 }, "$much")
        val done = much.indexOfFirst { it > 0.99 }
        assertTrue(done in 200 / FRAME..320 / FRAME, "it takes ${done * FRAME} ms: $much")
    }

    @Test
    fun `a garden in one picture comes in as well`() = runComposeUiTest {
        val all = comes().map { it.last() }
        assertTrue(all.first() < 0.15 && all.count { it in 0.1f..0.9f } > 5, "$all")
    }

    @Test
    fun `it is there at once where nothing moves`() = runComposeUiTest {
        inLayers = ::layered
        assertTrue(comes(moves = false).all { now -> now.all { it > 0.99f } })
    }

    @Test
    fun `what is painted already is there at once`() = runComposeUiTest {
        inLayers = ::layered
        onBlack()
        show()
        open = false
        pass(300)
        open = true
        mainClock.advanceTimeByFrame()
        assertTrue(there("silo"))
        assertTrue(seen().all { it > 0.99f })
    }

    @Test
    fun `it does not go and come again as it gets dark`() = runComposeUiTest {
        inLayers = { p -> layered(p).let { if (p.night) it.copy(palette = it.palette + ("g" to HILL)) else it } }
        show()
        night = true; late = false
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        val (day, dark) = ink(GRASS) to ink(HILL)
        fun grass() = shot().let { all -> all[10 * PX, (spot(0, 0).y + 160 * PX).toInt()] }
        while (true) {
            val now = grass()
            if (now == dark) break
            check(System.nanoTime() < end) { "it stays day" }
            assertEquals(day, now)
            Thread.sleep(2)
            mainClock.advanceTimeByFrame()
        }
        repeat(20) { mainClock.advanceTimeByFrame(); assertEquals(dark, grass()) }
    }
}

private const val FRAME = 16
private const val FRAMES = 40
