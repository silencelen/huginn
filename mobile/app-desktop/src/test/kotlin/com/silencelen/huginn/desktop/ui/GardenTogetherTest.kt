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
import com.silencelen.huginn.data.GardenAir
import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The sky, what is far off, the land and what falls over it are of one piece: they come together, and one gives way to the next in one frame. */
@OptIn(ExperimentalTestApi::class)
class GardenTogetherTest : GardenRig() {
    /** What a garden is painted in. */
    private data class Look(val sky: String, val hill: String, val grass: String, val falls: String)

    private companion object {
        val DAY = Look("#90c0e0", "#e0e0ff", "#40a040", "#f0f000")
        val DARK = Look("#101840", "#303880", "#104010", "#e000e0")
        /** Rows of the garden where the sky, the hill and the grass are, and columns of the view with nobody before them. */
        val ROWS = listOf(60, 90, 165)
        val COLUMNS = 20 until 40
        /** So large is what falls that it takes a while to unpack it. */
        const val LARGE = 500
    }

    private fun plain(colour: String, wide: Int, tall: Int) = GardenPicture(wide = wide, tall = tall, palette = mapOf("a" to colour), rows = List(tall) { "a".repeat(wide) })

    /** The garden in the [look] of that light. What falls stands still here: a stripe of its colour, then as much of nothing. */
    private fun painted(p: GardenPicture) = (if (p.night) DARK else DAY).let { look ->
        p.copy(
            crown = 0, sky = List(p.wide) { 100 }, palette = p.palette + ("g" to look.grass),
            rows = p.rows.mapIndexed { y, row -> if (y < 100) row.replace('s', '.') else if (y >= 156) "g".repeat(p.wide) else row },
            air = List(8) { GardenAir(wide = LARGE, tall = LARGE, palette = mapOf("f" to look.falls), rows = List(LARGE) { ("f".repeat(10) + ".".repeat(10)).repeat(LARGE / 20) }, by = listOf(0.0, 0.0)) },
            behind = GardenBehind(sky = plain(look.sky, 4, 140), far = listOf(GardenFar(
                from = -100, top = 70, rests = 150, lags = 0.33f, covers = listOf(0, p.wide), seen = listOf(0, p.wide, 0), wide = p.wide + 200, tall = 40,
                palette = mapOf("h" to look.hill), rows = List(40) { "h".repeat(p.wide + 200) },
            ))),
        )
    }

    private fun ink(hex: String) = Color(0xFF000000 or hex.drop(1).toLong(16))

    /** The colours of each of the [ROWS] in one frame. */
    private fun ComposeUiTest.colours(): List<Set<Color>> = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap().let { all ->
        val top = spot(0, 0).y
        ROWS.map { row -> COLUMNS.mapTo(HashSet()) { all[it * PX + 1, (top + row * PX).toInt()] } }
    }

    private val names = listOf("day" to DAY, "dark" to DARK).flatMap { (n, it) -> listOf(ink(it.sky) to "$n sky", ink(it.hill) to "$n hill", ink(it.grass) to "$n grass", ink(it.falls) to "$n falls") }.toMap()
    /** The same by their names. */
    private fun ComposeUiTest.rows(): List<Set<String>> = colours().map { row -> row.mapTo(sortedSetOf()) { names[it] ?: "$it" } }
    private fun all(n: String) = listOf("sky", "hill", "grass").map { setOf("$n falls", "$n $it") }

    private fun onBlack() { under = { Box(Modifier.size(size).background(Color.Black)) } }

    private fun ComposeUiTest.frames(what: String, look: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (true) { mainClock.advanceTimeByFrame(); if (look()) return; check(System.nanoTime() < end) { what }; Thread.sleep(2) }
    }

    @Test
    fun `as it gets dark all of it changes in one frame`() = runComposeUiTest {
        inLayers = ::painted
        show()
        assertEquals(all("day"), rows())
        night = true; late = false
        keeper.look()
        frames("it stays day") { rows().let { if (it != all("day")) assertEquals(all("dark"), it); it == all("dark") } }
        repeat(20) { mainClock.advanceTimeByFrame(); assertEquals(all("dark"), rows()) }
    }

    @Test
    fun `whoever comes out of a house finds it falling`() = runComposeUiTest {
        inLayers = ::painted
        show()
        intoLibrary()
        assertTrue(!there("silo") && !there("air"))
        visit.leave()
        frames("nobody comes out") { there("silo").also { if (it) assertTrue(there("air"), "nothing falls yet") } }
    }

    @Test
    fun `it comes in with the rest`() = runComposeUiTest {
        inLayers = ::painted
        onBlack()
        show()
        open = false
        pass(200)
        visit = visits()
        open = true
        var much = 0f
        frames("nothing comes") {
            if (!there("silo")) return@frames false
            assertTrue(there("air"), "nothing falls yet")
            // Over black each colour is as light as it is there: that of what falls as well as that of the land beside it.
            val (sky, falls) = colours().first().sortedBy { it.blue }.let { all -> (all.last().blue / ink(DAY.sky).blue) to (all.first().red / ink(DAY.falls).red) }
            assertTrue(sky < 0.05f || kotlin.math.abs(sky - falls) < 0.08f, "the sky is there by $sky, what falls by $falls")
            much = sky
            sky > 0.99f
        }
        assertTrue(much > 0.99f)
    }
}
