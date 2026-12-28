package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.GardenAir
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What falls over a picture, while it is still being unpacked: that takes a phone as long as many frames. */
@OptIn(ExperimentalTestApi::class)
class GardenAirTest {
    /** The threads the rows of any of them were read on. */
    private val readOn: MutableSet<Thread> = Collections.synchronizedSet(mutableSetOf())
    /** Those the window is put together on. */
    private val window: MutableSet<Thread> = Collections.synchronizedSet(mutableSetOf())

    /** Rows that take until [ready] to read, but for whoever would have the window wait for them. */
    private inner class Rows(private val letters: String, private val ready: CountDownLatch) : AbstractList<String>() {
        override val size = 20
        override fun get(index: Int): String {
            readOn += Thread.currentThread()
            if (Thread.currentThread() !in window) check(ready.await(20, TimeUnit.SECONDS)) { "nobody let them come" }
            return letters.repeat(5)
        }
    }

    private fun falling(colour: String, ready: CountDownLatch) = listOf(GardenAir(wide = 20, tall = 20, palette = mapOf("d" to colour), rows = Rows("d...", ready), by = listOf(0.0, 10.0)))
    private var sky by mutableStateOf(emptyList<GardenAir>())
    private var frames = 0

    private fun ComposeUiTest.show() {
        mainClock.autoAdvance = false
        setContent {
            window += Thread.currentThread()
            LaunchedEffect(Unit) { while (true) withFrameNanos { frames++ } }
            Box(Modifier.size(60.dp).background(Color.Black).testTag("picture")) { Air(sky, { 1f }, 0, emptyList(), playing, Modifier.fillMaxSize(), corner = { IntOffset.Zero }) }
        }
    }
    private val playing = MutableStateFlow(true)
    private fun ComposeUiTest.there() = onAllNodesWithTag("$GARDEN_TAG.air", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.colours(): Set<Color> = onNodeWithTag("picture").captureToImage().toPixelMap().let { all -> (0 until all.height).flatMap { y -> (0 until all.width).map { x -> all[x, y] } }.toSet() }
    private fun ComposeUiTest.untilThere() {
        val end = System.nanoTime() + 10_000_000_000
        while (!there()) { check(System.nanoTime() < end) { "nothing falls" }; Thread.sleep(3); mainClock.advanceTimeByFrame() }
        mainClock.advanceTimeByFrame()
    }

    @Test
    fun `the window goes on while what falls is unpacked`() = runComposeUiTest {
        val ready = CountDownLatch(1)
        sky = falling("#ffff00", ready)
        show()
        val before = frames
        repeat(20) { mainClock.advanceTimeByFrame(); assertFalse(there(), "it is not ready") }
        assertTrue(frames - before >= 19, "$frames after $before")
        ready.countDown()
        untilThere()
        assertTrue(Color(0xFFFFFF00) in colours(), "it falls")
        assertTrue(readOn.isNotEmpty() && readOn.none { it in window }, "read on $readOn")
    }

    @Test
    fun `under a new sky nothing falls that was there under the one before`() = runComposeUiTest {
        val (yellow, red) = Color(0xFFFFFF00) to Color(0xFFFF0000)
        sky = falling("#ffff00", CountDownLatch(0))
        show()
        untilThere()
        assertTrue(yellow in colours())
        val ready = CountDownLatch(1)
        runOnUiThread { sky = falling("#ff0000", ready) }
        repeat(20) { mainClock.advanceTimeByFrame(); assertFalse(there() || yellow in colours(), "that was before") }
        ready.countDown()
        untilThere()
        assertEquals(listOf(false, true), listOf(yellow, red).map { it in colours() })
        // And under none there is nothing.
        runOnUiThread { sky = emptyList() }
        mainClock.advanceTimeByFrame()
        assertFalse(there())
    }
}
