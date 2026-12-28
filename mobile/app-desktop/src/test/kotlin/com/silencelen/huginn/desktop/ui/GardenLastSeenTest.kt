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
import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** While the next picture of the garden is being painted the last one is seen, with who and what is out there in the light of that: also by whoever comes back to it. */
@OptIn(ExperimentalTestApi::class)
class GardenLastSeenTest : GardenRig() {
    private companion object {
        const val DAY = "#90c0e0"
        const val NIGHT = "#101840"
        const val DARK = "#38305a"
    }

    private fun plain(colour: String, wide: Int, tall: Int) = GardenPicture(wide = wide, tall = tall, palette = mapOf("a" to colour), rows = List(tall) { "a".repeat(wide) })

    /** With a hill that is as large as a picture can be, which nobody sees much of: that takes a while to paint. */
    private var large = false
    private fun layered(p: GardenPicture) = p.copy(
        crown = 0, sky = List(p.wide) { 100 }, rows = p.rows.mapIndexed { y, row -> if (y < 100) row.replace('s', '.') else row },
        behind = GardenBehind(
            sky = plain(if (p.night) NIGHT else DAY, 4, 140),
            far = if (large) listOf(GardenFar(from = -100, top = 120, rests = 150, covers = listOf(0, p.wide), seen = listOf(0, 1, 0), wide = 4000, tall = 1000, palette = mapOf("h" to THING), rows = List(1000) { "h".repeat(4000) })) else emptyList(),
        ),
    )

    private fun ink(hex: String) = Color(0xFF000000 or hex.drop(1).toLong(16))
    private fun ComposeUiTest.shot() = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
    private fun PixelMap.has(hex: String) = ink(hex).let { it -> (0 until height).any { y -> (0 until width).any { x -> this[x, y] == it } } }
    /** The colour of the sky where nothing stands before it. */
    private fun ComposeUiTest.sky(): Color = shot()[10 * PX, (spot(0, 0).y + 55 * PX).toInt()]

    private fun ComposeUiTest.gets(dark: Boolean) { night = dark; late = false; learns(if (dark) "the night" else "the day") { keeper.state.value.land?.night == dark }; pass(100) }
    /** In a house, with nothing of the garden before them any more. */
    private fun ComposeUiTest.inThere() { intoLibrary(); pass(200); assertFalse(there("silo")) }
    /** So long the app has had time to paint, whether it does or not. */
    private fun ComposeUiTest.meanwhile() { val then = System.nanoTime() + 1_000_000_000; until("a second") { System.nanoTime() > then }; pass(100) }

    /** Nothing gets painted meanwhile: all who could do that wait. */
    private fun unpainted(what: () -> Unit) {
        val go = CountDownLatch(1)
        val all = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
        val wait = CountDownLatch(all)
        repeat(all) { scope.launch { wait.countDown(); go.await() } }
        try { assertTrue(wait.await(10, TimeUnit.SECONDS)); what() } finally { go.countDown() }
    }

    /** From the first frame on after this the garden is there as it was, and then as it is. */
    private fun ComposeUiTest.showsTheLastUntilTheNext(after: () -> Unit) {
        unpainted {
            after()
            mainClock.advanceTimeByFrame()
            assertTrue(there("silo"), "there is nothing before them")
            assertEquals(ink(DAY), sky())
        }
        val end = System.nanoTime() + 10_000_000_000
        while (true) {
            val now = sky()
            if (now == ink(NIGHT)) return
            assertEquals(ink(DAY), now)
            check(System.nanoTime() < end) { "it stays day" }
            Thread.sleep(2)
            mainClock.advanceTimeByFrame()
        }
    }

    private fun onBlack() { inLayers = ::layered; under = { Box(Modifier.size(size).background(Color.Black)) } }

    @Test
    fun `who comes out of a house once it is dark sees the garden as it was until it is painted anew`() = runComposeUiTest {
        onBlack()
        show(moves = false)
        inThere()
        gets(dark = true)
        showsTheLastUntilTheNext { visit.leave() }
    }

    @Test
    fun `and so does who has looked at something else meanwhile`() = runComposeUiTest {
        onBlack()
        show()
        open = false
        pass(200)
        gets(dark = true)
        showsTheLastUntilTheNext { open = true }
    }

    @Test
    fun `the garden of another family is never shown as this one`() = runComposeUiTest {
        onBlack()
        show(moves = false)
        open = false
        pass(200)
        buddy.value = there.copy(view = there.view!!.copy(family = "another"))
        gets(dark = true)
        open = true
        val end = System.nanoTime() + 10_000_000_000
        while (true) {
            mainClock.advanceTimeByFrame()
            if (there("silo")) { assertEquals(ink(NIGHT), sky()); break }
            check(System.nanoTime() < end) { "it does not come" }
            Thread.sleep(2)
        }
    }

    @Test
    fun `the first land is painted while they are in a house still and what comes after that when it is seen`() = runComposeUiTest {
        onBlack()
        show(moves = false)
        inThere()
        // The page is made anew while they are in there, and has it dark from the beginning.
        open = false
        pass(200)
        gets(dark = true)
        open = true
        until("the room") { there("room") }
        meanwhile()
        visit.leave()
        mainClock.advanceTimeByFrame()
        assertEquals(ink(NIGHT), sky(), "it has been painted meanwhile")
        inThere()
        night = false
        season = "autumn"
        learns("the autumn") { keeper.state.value.land?.season == "autumn" }
        meanwhile()
        unpainted {
            visit.leave()
            mainClock.advanceTimeByFrame()
            assertEquals(ink(NIGHT), sky(), "nobody has seen that one yet")
        }
        until("the day") { sky() == ink(DAY) }
    }

    @Test
    fun `the old ones and its ball get dark with the garden and not before that`() = runComposeUiTest {
        inTheDark = DARK
        large = true
        toys = true
        onBlack()
        show(moves = false)
        until("all of it") { keeper.state.value.let { it.elders.size == 2 && it.ball != null } }
        assertEquals(listOf(true, true), shot().let { listOf(it.has(BALL), !it.has(DARK)) })
        night = true; late = false
        keeper.look()
        val end = System.nanoTime() + 20_000_000_000
        // All of them are here before a frame has gone by, and so before anybody has begun to paint the garden.
        while (keeper.state.value.let { it.ball?.key?.endsWith("night") != true || it.elders.values.any { on -> !on.key.endsWith("night") } }) {
            check(System.nanoTime() < end) { "they do not come" }
            Thread.sleep(2)
        }
        unpainted {
            repeat(3) { mainClock.advanceTimeByFrame() }
            assertFalse(shot().has(DARK), "they are dark before it is")
            assertEquals(ink(DAY), sky())
        }
        while (true) {
            // First what is seen, then what the sky is by then: what comes between the two is not held against it.
            val all = shot()
            if (sky() == ink(DAY)) assertFalse(all.has(DARK), "they are dark before it is") else if (all.has(DARK) && !all.has(BALL)) break
            check(System.nanoTime() < end) { "it stays day" }
            Thread.sleep(2)
            mainClock.advanceTimeByFrame()
        }
    }
}
