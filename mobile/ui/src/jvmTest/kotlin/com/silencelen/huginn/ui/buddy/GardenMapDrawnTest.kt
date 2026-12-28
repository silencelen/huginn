package com.silencelen.huginn.ui.buddy

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenNews
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenStars
import com.silencelen.huginn.data.GardenState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The map of a garden that has all six of its places, as it is drawn. */
@OptIn(ExperimentalTestApi::class)
class GardenMapDrawnTest {
    private companion object {
        const val AIR = "#203050"
        const val GRASS = "#208040"
        const val HILL = "#405070"
        const val MOON = "#fffbe8"
        const val SUN = "#ffc080"
        const val STAR = "#ff00ff"
        const val BOW = "#00ffff"
        const val WAY = "#ffff00"
        val STOPS = listOf("home", "houses", "patch", "woods", "mountains", "sea")
    }

    private fun one(colour: String, wide: Int, tall: Int, foot: List<Int> = emptyList()) = GardenPicture(wide = wide, tall = tall, foot = foot, palette = mapOf("a" to colour), rows = List(tall) { "a".repeat(wide) })
    private fun place(of: String, x: Int, wide: Int, house: String = "", shelter: String = "", build: String = "") = GardenPlace(of = of, x = x, y = 150, wide = wide, tall = 60, house = house, shelter = shelter, build = build)

    /** There is something in its sky at any hour: the moon and stars, the sun and a rainbow, or the sun as it goes down. */
    private fun land(night: Boolean = false, dusk: Boolean = false) = GardenPicture(
        key = "land $night $dusk", wide = 2645, tall = 300, line = 210, seen = listOf(57, 258), stand = listOf(286, 240), night = night, dusk = dusk, palette = mapOf("g" to GRASS),
        rows = List(300) { y -> (if (y < 215) "." else "g").repeat(2645) },
        places = listOf(
            place(GardenPlace.SILO, 299, 43), place(GardenPlace.HOUSE, 360, 82, house = "library"), place(GardenPlace.HOUSE, 454, 96, house = "art-museum"), place(GardenPlace.HOUSE, 562, 80, house = "music-hall"),
            place(GardenPlace.BUILD, 761, 124, build = "patch"), place(GardenPlace.SHELTER, 1233, 102, shelter = "tent"), place(GardenPlace.SHELTER, 1710, 96, shelter = "cabin"), place(GardenPlace.SHELTER, 2298, 86, shelter = "hut"),
        ),
        behind = GardenBehind(
            sky = one(AIR, 4, 210), stars = GardenStars(300, mapOf(STAR to (0 until 210 step 7).flatMap { listOf(it * 11 % 300, it) })).takeIf { night },
            moon = one(MOON, 22, 22, listOf(11, 11)).takeIf { night }, sun = one(SUN, 22, 22, listOf(11, 11)).takeIf { !night }, bow = one(BOW, 60, 40, listOf(30, 39)).takeIf { !night && !dusk },
            way = one(WAY, 30, 40, listOf(15, 0)),
            far = listOf(GardenFar(from = 0, top = 181, rests = 1300, lags = 0f, covers = listOf(0, 2645), seen = listOf(0, 2645, 181), wide = 2645, tall = 34, water = List(2645) { 185 }, palette = mapOf("h" to HILL), rows = List(34) { "h".repeat(2645) })),
        ),
    )

    private val lens = GardenLens()
    private val keys = GardenKeys()

    private fun ComposeUiTest.opens(land: GardenPicture, letters: Float = 1f) {
        val visit = GardenVisit({ 0 })
        val garden = GardenState(garden = Garden(news = listOf(GardenNews("w1", "art-museum"))), land = land)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, letters)) {
                GardenMap(visit, garden, lens, buddy = null, window = null, playing = MutableStateFlow(true), keys = keys, still = true, within = { true }, back = {})
            }
        }
        runOnUiThread { visit.map = true }
        waitUntil(timeoutMillis = 20_000) { runOnUiThread { visit.paint[land.key] != null } }
        waitForIdle()
    }
    private fun ComposeUiTest.screen(): PixelMap = onRoot().captureToImage().toPixelMap()
    private fun ComposeUiTest.all(tag: String): List<Rect> = onAllNodesWithTag("$GARDEN_TAG.$tag", useUnmergedTree = true).fetchSemanticsNodes().sortedBy { it.boundsInRoot.center.x }.map(SemanticsNode::boundsInRoot)
    private fun ink(hex: String) = Color(0xFF000000 or hex.drop(1).toLong(16))
    private fun PixelMap.many(of: Color, within: Rect): Int =
        (within.top.toInt() until within.bottom.toInt()).sumOf { y -> (within.left.toInt() until within.right.toInt()).count { x -> this[x, y] == of } }

    @Test
    fun `none of its pictures has a moon or a sun in its sky, or anything else, at any hour`() {
        for ((night, dusk) in listOf(true to false, false to false, false to true)) runDesktopComposeUiTest(1400, 760) {
            opens(land(night, dusk))
            val screen = screen()
            val pictures = all("map.land")
            assertEquals(6, pictures.size)
            for ((n, one) in pictures.withIndex()) {
                for ((what, colour) in listOf("a moon" to MOON, "a sun" to SUN, "a star" to STAR, "a rainbow" to BOW, "light on the water" to WAY)) assertEquals(0, screen.many(ink(colour), one), "$what over ${STOPS[n]}, by night $night, as the sun goes down $dusk")
                assertTrue(screen.many(ink(AIR), one) > one.width * one.height / 5, "there is a sky over ${STOPS[n]}")
                assertTrue(screen.many(ink(GRASS), one) > 100, "and grass under it")
            }
        }
    }

    @Test
    fun `its pictures are as large as the paper has room for, and nothing touches anything else`() {
        for ((wide, tall) in listOf(1400 to 760, 2500 to 1250, 700 to 560, 390 to 720, 830 to 330, 730 to 780)) for (letters in listOf(1f, 2f)) runDesktopComposeUiTest(wide, tall) {
            opens(land(), letters)
            val at = "$wide x $tall, letters $letters"
            val paper = all("map").single()
            val (pictures, names) = all("map.land") to all("map.name")
            assertEquals(6 to 6, pictures.size to names.size)
            val face = pictures[0].width
            // In a window that is low there is less room.
            if (tall > 500 && wide > 650) assertTrue(face / paper.width in 0.14f..0.151f, "$at: $face of ${paper.width}")
            if (letters == 1f) assertTrue(face >= min(paper.width / 8, paper.height / 5).coerceIn(46f, 92f) - 1, "$at: $face is less than there was")
            for ((n, one) in (pictures + names).withIndex()) {
                assertTrue(one.left > paper.left + 4 && one.right < paper.right - 4 && one.top > paper.top + 4 && one.bottom < paper.bottom - 4, "$at: $one is not on $paper")
                for ((m, other) in (pictures + names).withIndex()) if (n < m) assertFalse(one.overlaps(other), "$at: $n $one and $m $other")
            }
            assertTrue(names[0].top - pictures[0].bottom <= 14, "$at: a name belongs to its picture")
        }
    }

    @Test
    fun `whoever is there by the keyboard sees all of the ring round it, with something new there too`() {
        for ((wide, tall) in listOf(1400 to 760, 390 to 720)) for (stop in listOf("woods", "houses")) runDesktopComposeUiTest(wide, tall) {
            opens(land())
            val one = all("map.land")[STOPS.indexOf(stop)]
            val was = screen()
            onNodeWithTag("$GARDEN_TAG.map.$stop").requestFocus()
            waitForIdle()
            val now = screen()
            // Between its picture and its name, which is as dark.
            fun PixelMap.dark(turn: Int): Boolean = (turn * PI / 36).let { to -> (8..17).any { half -> (one.width / 2 + half / 2f).let { far -> this[(one.center.x + far * cos(to)).toInt(), (one.center.y + far * sin(to)).toInt()].near(Color(0xFF4B3420)) } } }
            assertTrue((0 until 72).none { was.dark(it) }, "$wide x $tall, $stop: there is one already")
            for (turn in 0 until 72) assertTrue(now.dark(turn), "$wide x $tall, $stop: there is a gap in it at ${turn * 5} degrees")
            if (stop == "houses") {
                val new = all("map.new").single()
                assertTrue(now.many(Color(0xFFFF5A4F), new) > 80, "the red dot is there")
                assertTrue((new.center - one.center).getDistance() < one.width / 2, "at the edge of its picture")
            }
        }
    }
    private fun Color.near(other: Color) = abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue) < 0.5f
}
