package com.silencelen.huginn.share

import com.silencelen.huginn.data.Shares
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's frames (F3): long edge at most 1568, JPEG, at most 1.5 MiB, re-encoded smaller when not. */
class FrameFitTest {

    @Test
    fun `the long edge is capped, the shape kept, never enlarged`() {
        assertEquals(1568 to 723, FrameFit.size(2340, 1080, Shares.LONG_EDGE))
        assertEquals(723 to 1568, FrameFit.size(1080, 2340, Shares.LONG_EDGE))
        assertEquals(800 to 600, FrameFit.size(800, 600, Shares.LONG_EDGE))
        assertEquals(1 to 1, FrameFit.size(1, 1, 1))
        for ((w, h) in listOf(3200 to 1440, 1440 to 3200, 1568 to 1568, 4000 to 3)) {
            val (a, b) = FrameFit.size(w, h, Shares.LONG_EDGE)
            assertTrue("$w x $h -> $a x $b", maxOf(a, b) <= Shares.LONG_EDGE && a >= 1 && b >= 1)
        }
    }

    @Test
    fun `a frame is JPEG at 0_8 first`() {
        val asked = mutableListOf<Triple<Int, Int, Float>>()
        val f = FrameFit.fit(2340, 1080, Shares.LONG_EDGE, Shares.MAX_BYTES) { w, h, q -> asked += Triple(w, h, q); ByteArray(1000) }!!
        assertEquals(listOf(Triple(1568, 723, 0.8f)), asked)
        assertEquals("image/jpeg", f.mime)
        assertEquals(1568 to 723, f.width to f.height)
    }

    @Test
    fun `a frame over 1_5 MiB is made again smaller until it fits, and never sent over`() {
        val asked = mutableListOf<Triple<Int, Int, Float>>()
        val f = FrameFit.fit(2340, 1080, Shares.LONG_EDGE, Shares.MAX_BYTES) { w, h, q ->
            asked += Triple(w, h, q)
            ByteArray(if (w * h * q > 600_000) Shares.MAX_BYTES + 1 else 900_000)
        }!!
        assertTrue(f.bytes.size <= Shares.MAX_BYTES)
        assertTrue("it tried smaller each time: $asked", asked.zipWithNext().all { (a, b) -> b.first * b.second * b.third < a.first * a.second * a.third })
        assertTrue(asked.size >= 2)
    }

    @Test
    fun `nothing fits - no frame at all`() {
        assertNull(FrameFit.fit(2340, 1080, Shares.LONG_EDGE, Shares.MAX_BYTES) { _, _, _ -> ByteArray(Shares.MAX_BYTES + 1) })
        assertNull(FrameFit.fit(2340, 1080, Shares.LONG_EDGE, Shares.MAX_BYTES) { _, _, _ -> null })
    }

    /** The phone's change hash is the shared one now (ShareThumbTest has the phone's own path). */
    @Test
    fun `the change hash changes with the picture and only with it`() {
        val a = IntArray(64) { it }
        val b = IntArray(64) { it }.also { it[40] = 99 }
        assertEquals(Shares.thumbHash(a, 8, 8), Shares.thumbHash(a.copyOf(), 8, 8))
        assertNotEquals(Shares.thumbHash(a, 8, 8), Shares.thumbHash(b, 8, 8))
    }
}
