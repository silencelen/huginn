package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenClouds
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenMoving
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What is before what behind the land, and how it goes along: the clouds and the moon, the boats and the sea, and a view that is very wide. */
@OptIn(ExperimentalTestApi::class)
class GardenSkySeenTest : GardenRig() {
    private companion object {
        const val AIR = "#203050"
        const val MOON = "#fffbe8"
        const val CLOUD = "#8090b0"
        const val SEA = "#4060a0"
        const val MARK = "#ff00ff"
        const val EMPTY = "#00ff00"
        /** Of the rig: what moves out there. */
        const val BOAT = CUT
    }

    private fun one(colour: String, wide: Int, tall: Int, foot: List<Int> = emptyList()) = GardenPicture(wide = wide, tall = tall, foot = foot, palette = mapOf("a" to colour), rows = List(tall) { "a".repeat(wide) })

    private var clouds: GardenClouds? = null
    /** The sea is behind the grass between these columns, from row 90 on, and has a mark in it. */
    private var sea: IntRange? = null
    private var carries = emptyList<String>()

    private fun layered(p: GardenPicture): GardenPicture = p.copy(
        crown = 0, sky = List(p.wide) { 100 },
        rows = p.rows.mapIndexed { y, row -> if (y < 100) row.replace('s', '.') else sea?.takeIf { y < 140 }?.let { row.mapIndexed { x, c -> if (x in it && c == 's') '.' else c }.joinToString("") } ?: row },
        behind = GardenBehind(
            sky = one(AIR, 4, 140), moon = one(MOON, 22, 22, listOf(11, 11)).takeIf { p.night }, clouds = clouds,
            // Its mark is beside the silo, on the left.
            far = sea?.let { listOf(GardenFar(from = it.first - 200, top = 90, rests = it.first, lags = 0.33f, covers = listOf(it.first, it.last), seen = listOf(it.first, it.last, 95), carries = carries, wide = 1200, tall = 50,
                palette = mapOf("w" to SEA, "m" to MARK), rows = List(50) { y -> if (y in 20..24) "w".repeat(190) + "m".repeat(5) + "w".repeat(1005) else "w".repeat(1200) })) }.orEmpty(),
        ),
    )

    private fun ComposeUiTest.screen() = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
    private fun ink(hex: String) = Color(0xFF000000 or hex.drop(1).toLong(16))
    private fun PixelMap.places(hex: String) = ink(hex).let { it -> (0 until height).flatMap { y -> (0 until width).filter { x -> this[x, y] == it }.map { x -> x to y } } }
    private fun PixelMap.first(hex: String) = places(hex).minOfOrNull { it.first }

    /** As many of them as there is room for, in rows from the uppermost to the lowest. */
    private fun crowded(wide: Int) = GardenClouds(wide, 2f, 0.94f, listOf(one(CLOUD, 40, 24, listOf(20, 23))), (0 until wide / 60).map { listOf(0, it * 60, 30 + it * 17 % 60) })

    @Test
    fun `as the garden opens no cloud is before the moon and later never more than about a third of it is hidden`() {
        for (at in listOf(DpSize(WIDE.dp, TALL.dp), DpSize(640.dp, 420.dp), DpSize(300.dp, 560.dp))) runComposeUiTest {
            inLayers = ::layered
            far = true; night = true; late = false
            clouds = crowded(900)
            size = at
            visit = visits()
            show()
            // In a narrow window the bubbles in the corner have a little of its edge under them.
            val all = screen().places(MOON).size
            assertTrue(all > 22 * 22 * PX * PX * 9 / 10, "$at: $all")
            val seen = List(60) { pass(4_000); screen().places(MOON).size }
            assertEquals(all, seen.max(), "$at: there is never more of it to be seen")
            val least = seen.min()
            assertTrue(least in all * 62 / 100 until all, "$at: $least of $all, and there were clouds before it")
        }
    }

    @Test
    fun `a boat goes along with the sea and is behind what stands on the land`() = runComposeUiTest {
        inLayers = ::layered
        far = true
        sea = 120..880
        carries = listOf("boat-0")
        mover = mover.copy(clips = mapOf("now" to listOf(listOf(0.0, 1_000.0, 0.0, 0.0))))
        // Behind the silo it is hidden, and beside that it is on the water.
        moving = listOf(GardenMoving("boat-0", "now", listOf(152, 120), "mover"))
        show(moves = false)
        until("the boat") { keeper.state.value.moving.size == 1 }
        settle()
        val (there, all) = spot(0, 116) to screen()
        for (column in 142..162) assertEquals(ink(THING), all[(there.x + column * PX).toInt(), there.y.toInt()], "it is before the silo")
        moving = listOf(GardenMoving("boat-0", "now", listOf(172, 120), "mover"))
        keeper.look()
        until("the other place") { keeper.state.value.garden?.moving?.singleOrNull()?.at == listOf(172, 120) }
        pull(20)
        settle()
        val (was, then) = screen() to left("silo")
        pull(15)
        settle()
        val now = screen()
        val (boat, mark) = listOf(BOAT, MARK).map { assertNotNull(was.first(it), "$it") - assertNotNull(now.first(it), "$it") }
        assertTrue(then - left("silo") > 40)
        assertTrue(abs(boat - mark) <= PX && boat < (then - left("silo")) * 0.75f, "the land goes ${then - left("silo")}, the sea $mark, and the boat $boat")
    }

    @Test
    fun `in a window that is very wide and low there is sky and sea from the one end to the other`() {
        // 1,280 columns, and more than those.
        for (wide in listOf(3840, 5120)) runDesktopComposeUiTest(wide, 460) {
            inLayers = ::layered
            far = true; night = true; late = false
            long = 2_100
            sea = 300..2_090
            clouds = crowded(2_100)
            size = DpSize(wide.dp, 460.dp)
            visit = visits()
            under = { Box(Modifier.size(size).background(ink(EMPTY))) }
            show(moves = false)
            repeat(4) {
                val all = screen()
                assertEquals(wide to 460, all.width to all.height)
                assertEquals(emptyList(), all.places(EMPTY).take(3), "$wide: nothing is there")
                val moon = all.places(MOON).map { it.first }
                assertTrue(moon.max() - moon.min() < 22 * PX, "one moon")
                // One piece of water, whatever stands before it.
                val mark = all.places(MARK).map { it.first }
                if (mark.isNotEmpty()) assertTrue(mark.max() - mark.min() < 5 * PX, "one sea")
                pull(90)
                settle()
            }
        }
    }
}
