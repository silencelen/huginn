package com.silencelen.huginn.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The long-session ruler's geometry (D3c, variant A of the mockup): how many of
 * the person's messages a stretch shows, where a tick stands in it, and where the
 * stretch goes when the conversation scrolls.
 */
class RulerStretchTest {

    @Test
    fun `a stretch shows as many messages as fit a slot apart, at least 4, at most all`() {
        // A 900 dp desktop pane, 14 dp a message, 8 dp at each end: 884 / 14 = 63.
        assertEquals(63, RulerStretch.size(900f, 8f, 14f, 420))
        // A phone's conversation of about 620 dp, 20 dp a message: 604 / 20 = 30.
        assertEquals(30, RulerStretch.size(620f, 8f, 20f, 420))
        assertEquals(4, RulerStretch.size(40f, 8f, 14f, 420), "a tiny ruler still shows 4")
        assertEquals(12, RulerStretch.size(900f, 8f, 14f, 12), "a short session shows all of it")
    }

    @Test
    fun `order runs message by message and bytes map back to it`() {
        val r = RulerStretch(listOf(0L, 100L, 1_000L), total = 2_000)
        assertEquals(0.0, r.orderOf(0.0))
        assertEquals(1.0, r.orderOf(100.0))
        assertEquals(1.5, r.orderOf(550.0))
        assertEquals(2.5, r.orderOf(1_500.0))
        assertEquals(3.0, r.orderOf(2_000.0))
        assertEquals(550.0, r.byteOf(1.5))
        assertEquals(2_000.0, r.byteOf(3.0))
        // Before the first message (a session whose first ask is not at byte 0): order 0.
        assertEquals(0.0, RulerStretch(listOf(500L, 900L), total = 1_000).orderOf(200.0))
    }

    @Test
    fun `a burst of messages keeps at least half a slot between its ticks`() {
        // Long gaps, then ten messages a few bytes apart, then more gaps.
        val at = (0 until 10).map { it * 10_000L } + (0 until 10).map { 100_000L + it * 3 } + (0 until 10).map { 110_000L + it * 10_000L }
        val r = RulerStretch(at, total = 210_000)
        val height = 900f
        val pad = 8f
        val n = RulerStretch.size(height, pad, 14f, at.size)
        assertEquals(30, n)
        val ys = at.map { r.y(it.toDouble(), 0.0, n, height, pad) }
        val slot = (height - 2 * pad) / n
        ys.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= slot / 2 - 0.01f, "ticks ${b - a} apart, half a slot is ${slot / 2}") }
        // And a long gap still reads as one: wider than a slot.
        assertTrue(ys[1] - ys[0] > slot, "a gap of 10000 bytes is wider than a slot")
        assertEquals(pad, r.y(0.0, 0.0, n, height, pad), 0.01f)
        assertEquals(height - pad, r.y(210_000.0, 0.0, n, height, pad), 0.01f)
    }

    @Test
    fun `a tick beyond the stretch stands beyond the ruler`() {
        val r = RulerStretch((0 until 100).map { it * 1_000L }, total = 100_000)
        val s = 40.0
        val n = 20
        assertTrue(r.y(30_000.0, s, n, 400f, 8f) < 0f)
        assertTrue(r.y(70_000.0, s, n, 400f, 8f) > 400f)
        assertEquals(8f, r.y(40_000.0, s, n, 400f, 8f), 0.01f)
        assertEquals(39..61, r.range(s, n))
    }

    @Test
    fun `the stretch follows the rows on screen and leaves them a few messages from its ends`() {
        val n = 27
        val max = 173.0
        // Already inside, away from the ends: it stays.
        assertEquals(100.0, RulerStretch.follow(100.0, 110.0, 115.0, n, max))
        // Above it: the top of the rows goes three messages below the top.
        assertEquals(47.0, RulerStretch.follow(100.0, 50.0, 55.0, n, max))
        // Below it: the bottom three above the end.
        assertEquals(131.0, RulerStretch.follow(100.0, 150.0, 155.0, n, max))
        // Rows taller than the stretch keep their top.
        assertEquals(57.0, RulerStretch.follow(100.0, 60.0, 90.0, n, max))
        // Never past either end of the conversation.
        assertEquals(0.0, RulerStretch.follow(100.0, 1.0, 3.0, n, max))
        assertEquals(max, RulerStretch.follow(0.0, 198.0, 200.0, n, max))
        // A small stretch keeps a fifth of itself, not three.
        assertEquals(9.2, RulerStretch.follow(20.0, 10.0, 11.0, 4, 50.0), 1e-9)
    }

    @Test
    fun `a finger held at an end rolls the stretch, faster nearer the edge`() {
        assertEquals(-1f, RulerStretch.edgeSpeed(0f, 400f, 36f))
        assertEquals(-0.5f, RulerStretch.edgeSpeed(18f, 400f, 36f))
        assertEquals(0f, RulerStretch.edgeSpeed(200f, 400f, 36f))
        assertEquals(0.5f, RulerStretch.edgeSpeed(382f, 400f, 36f))
        assertEquals(1f, RulerStretch.edgeSpeed(400f, 400f, 36f))
    }
}
