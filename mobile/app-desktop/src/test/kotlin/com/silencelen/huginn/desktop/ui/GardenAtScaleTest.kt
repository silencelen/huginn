package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenClose
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What somebody does in the garden is the same from close by and from far away: what they press is where they see it, and what falls comes down on the grass. */
@OptIn(ExperimentalTestApi::class)
class GardenAtScaleTest : GardenRig() {
    /** All of the land, further away than usual, and closer. */
    private val some = listOf(0f, 2f, 5f, 7f)
    private fun at(close: Float, test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        toys = true
        played.clear()
        visit = visits(close = GardenClose.here(close))
        show()
        until("its ball") { there("ball.it") && keeper.state.value.run { bush != null && lifted != null } }
        test()
    }
    private fun ComposeUiTest.lies() = column("ball.it")
    private fun ComposeUiTest.row(what: String): Float = 100 + (middle(what).y - node(what = "silo").fetchSemanticsNode().positionInRoot.y) / pixel()

    @Test
    fun `its ball flies and comes back`() = some.forEach { close ->
        at(close) {
            val (lay, row) = lies() to row("ball.it")
            assertEquals(ball.first.toFloat(), lay, 1.5f)
            var high = row
            node("ball").performClick()
            watch(3_000, "it flies, at $close", { high = minOf(high, row("ball.it")) }) { abs(lies() - lay) > 30 }
            assertTrue(row - high in 15f..60f, "as high at $close: ${row - high}")
            watch(20_000, "the end of it") { played.isNotEmpty() }
            pass(4_000)
            assertEquals(lay, lies(), 1f)
            assertEquals(row, row("ball.it"), 1f)
        }
    }

    @Test
    fun `it is picked up, is where the hand is, and falls onto the grass under that`() = some.forEach { close ->
        at(close) {
            val (from, row) = middle("it") to row("it")
            val px = pixel()
            onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(from); press(); moveTo(from + Offset(0f, -20f)); moveTo(from + Offset(-8 * px, -20 * px)) }
            pass(400)
            assertEquals(150f - 8, column("it"), 2f, "at $close")
            assertTrue(row - row("it") > 12, "in the air at $close: $row ${row("it")}")
            onNodeWithTag(GARDEN_TAG).performMouseInput { release() }
            watch(20_000, "the end of it") { played.isNotEmpty() }
            pass(4_000)
            assertEquals(listOf(GardenGame.Kind.LIFT), played.toList())
            assertEquals(row, row("it"), 8f)
        }
    }

    @Test
    fun `it stays in the hand that has it while they go closer`() = at(3f) {
        val from = middle("it")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(from); press(); moveTo(from + Offset(20f, -20f)); moveTo(from + Offset(0f, -40f)) }
        pass(400)
        val at = middle("it")
        onNodeWithTag(GARDEN_TAG).performKeyInput { keyDown(Key.CtrlLeft) }
        onNodeWithTag(GARDEN_TAG).performMouseInput { scroll(-2f) }
        pass(1_200)
        onNodeWithTag(GARDEN_TAG).performKeyInput { keyUp(Key.CtrlLeft) }
        assertTrue(pixel() > 3f)
        assertTrue((middle("it") - at).getDistance() < 6 * pixel(), "$at ${middle("it")}")
        onNodeWithTag(GARDEN_TAG).performMouseInput { release() }
        watch(20_000, "the end of it") { played.isNotEmpty() }
    }

    @Test
    fun `it hides behind the bushes, and is found where they are seen`() = listOf(2f, 3f).forEach { close ->
        at(close) {
            runOnUiThread { visit.play(GardenGame.Kind.HIDE) }
            watch(20_000, "it hides") { there("bush0") }
            pass(6_000)
            var looks = 0
            while (there("bush0")) { check(looks < 4) { "it is behind none of them at $close" }; tap("bush${looks++}") }
            watch(10_000, "the end of it") { played.isNotEmpty() }
        }
    }

    @Test
    fun `all of the window has something in it, whatever its size`() {
        for (close in listOf(0f, 1f, null)) at(close ?: 4f) {
            if (close == null) visit = visits(close = GardenClose.here())
            val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
            for (x in listOf(2, 200, WIDE - 3)) for (y in 0 until TALL step 6) assertTrue(all[x, y].alpha == 1f && all[x, y] != Color(0xFF000000), "at $close nothing at $x, $y")
        }
    }
}
