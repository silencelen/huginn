package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenClouds
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenStars
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is behind the land is drawn once. As somebody goes along, and as the clouds go on, that is only moved, and the land with all that stands in it is not drawn anew either. */
@OptIn(ExperimentalTestApi::class)
class GardenDrawnTest {
    private fun one(colour: String, wide: Int, tall: Int, foot: List<Int> = emptyList()) = GardenPicture(wide = wide, tall = tall, foot = foot, palette = mapOf("a" to colour), rows = List(tall) { "a".repeat(wide) })
    private val land = GardenPicture(
        key = "land", wide = 900, tall = 200, line = 140, seen = listOf(40, 170), night = true, palette = mapOf("g" to "#208040"), rows = List(200) { y -> (if (y < 120) "." else "g").repeat(900) },
        behind = GardenBehind(
            sky = one("#203050", 4, 140), stars = GardenStars(300, mapOf("#ffffff" to listOf(20, 60, 70, 65))), moon = one("#fffbe8", 22, 22, listOf(11, 11)),
            clouds = GardenClouds(900, 1.2f, 0.94f, listOf(one("#8090b0", 40, 20, listOf(20, 19))), List(12) { listOf(0, 75 * it, 40 + it * 7 % 60) }),
            far = listOf(-100 to 0, 300 to 400).map { (from, seen) -> GardenFar(from = from, top = 90, rests = from + 400, lags = 0.33f, covers = listOf(maxOf(from, 0), from + 500), seen = listOf(seen, 900, 100), wide = 800, tall = 50, palette = mapOf("h" to "#405070"), rows = List(50) { "h".repeat(800) }) },
        ),
    )
    private val back = runBlocking { painted(land.behind!!) }
    private var lands = 0
    private lateinit var view: GardenView

    private fun ComposeUiTest.opens() {
        mainClock.autoAdvance = false
        val drift = Drift()
        val playing = MutableStateFlow(true)
        setContent {
            GardenScene(land, land.wide, 0..land.wide, middle = { null }, onMiddle = {}, openAt = { 200f }, keys = GardenKeys(), still = false) {
                view = this
                Canvas(Modifier.fillMaxSize()) { lands++ }
                Sky(land, back)
                Clouds(land, back, drift, playing)
                Far(land, back)
            }
        }
        repeat(5) { frame() }
    }
    private fun ComposeUiTest.frame() { mainClock.advanceTimeByFrame(); onRoot().captureToImage() }

    /** How often anything of what is behind the land, and the land itself, is drawn meanwhile. */
    private fun ComposeUiTest.drawn(what: () -> Unit): Pair<Int, Int> { val (was, its) = back.drawn to lands; what(); return back.drawn - was to lands - its }

    @Test
    fun `as somebody goes along`() = runDesktopComposeUiTest(360, 480) {
        opens()
        assertTrue(back.drawn > 0 && lands > 0)
        val from = view.scroll.value
        val drawn = drawn { repeat(FRAMES) { runOnUiThread { view.scroll.dispatchRawDelta(7f) }; frame() } }
        assertTrue(view.scroll.value - from > 6 * FRAMES)
        println("while somebody goes along for $FRAMES frames: ${drawn.first} times something behind the land, and ${drawn.second} times the land")
        assertEquals(0, drawn.first)
    }

    @Test
    fun `as nobody does anything and the clouds go on`() = runDesktopComposeUiTest(360, 480) {
        opens()
        val drawn = drawn { repeat(10_000 / 16) { mainClock.advanceTimeByFrame(); if (it % 5 == 0) onRoot().captureToImage() } }
        println("in ten seconds: ${drawn.first} times something behind the land, and ${drawn.second} times the land")
        assertEquals(0, drawn.first)
    }

    /** The clouds leave the place where the sun goes down, and are not back there before the land is dark. */
    @Test
    fun `as nobody says any more that the sun goes down the clouds stay where they are`() = runDesktopComposeUiTest(360, 480) {
        val dusk = land.copy(night = false, dusk = true, behind = land.behind!!.copy(moon = null, stars = null))
        val evening = runBlocking { painted(dusk.behind!!) }
        val sets = mutableStateOf<Int?>(null)
        setContent {
            GardenScene(dusk, dusk.wide, 0..dusk.wide, middle = { null }, onMiddle = {}, openAt = { 200f }, keys = GardenKeys(), still = true) {
                Clouds(dusk, evening, remember { Drift() }, MutableStateFlow(true), sets.value)
            }
        }
        fun screen() = onRoot().captureToImage().toPixelMap().run { (0 until height).flatMap { y -> (0 until width).map { x -> this[x, y] } } }
        val (none, first) = screen() to evening.drawn
        sets.value = 70
        waitForIdle()
        val down = screen()
        assertTrue(none != down && evening.drawn > first, "they make room for it")
        sets.value = null
        waitForIdle()
        assertEquals(down, screen())
    }

    private companion object { const val FRAMES = 60 }
}
