package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.Shares
import java.awt.Image
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import java.awt.image.MultiResolutionImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** High-DPI capture: the largest variant is the frame's source, and a failure never means no frame. */
class ScreenCaptureVariantTest {

    private fun img(w: Int, h: Int) = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)

    private class Fake(private val v: List<Image>) : MultiResolutionImage {
        override fun getResolutionVariant(w: Double, h: Double): Image = v.first()
        override fun getResolutionVariants(): List<Image> = v
    }

    @Test
    fun `the largest variant is used`() {
        val small = img(1152, 720)
        val big = img(2880, 1800)
        assertSame(big, ScreenCapture.largest(Fake(listOf(small, big))))
        assertSame(big, ScreenCapture.largest(Fake(listOf(big, small))))
        assertSame(big, ScreenCapture.largest(BaseMultiResolutionImage(small, big)))
    }

    @Test
    fun `a single variant is that variant`() {
        val one = img(1920, 1080)
        assertSame(one, ScreenCapture.largest(Fake(listOf(one))))
    }

    @Test
    fun `a plain image is returned as it is`() {
        val one = img(800, 600)
        assertSame(one, ScreenCapture.largest(one))
    }

    @Test
    fun `no variants gives no image, so the caller falls back`() {
        assertEquals(null, ScreenCapture.largest(Fake(emptyList())))
        assertEquals(null, ScreenCapture.largest(null))
    }

    @Test
    fun `a failure to get variants falls back to the old capture, never to no frame`() {
        val old = img(1152, 720)
        assertSame(old, ScreenCapture.grab({ throw IllegalStateException("no") }, { old }))
        assertSame(old, ScreenCapture.grab({ null }, { old }))
        assertSame(old, ScreenCapture.grab({ Fake(emptyList()) }, { old }))
        val big = img(2880, 1800)
        assertSame(big, ScreenCapture.grab({ Fake(listOf(old, big)) }, { error("not asked") }))
    }

    @Test
    fun `a high-DPI capture is cut to a long edge of at most 1568`() {
        val f = assertNotNull(ScreenFrames.encode(img(2880, 1800), Shares.LONG_EDGE, Shares.MAX_BYTES))
        assertEquals(1568, f.width)
        assertEquals(980, f.height)
    }

    @Test
    fun `the hash and the downscale of a 2880 x 1800 capture stay well inside a second`() {
        val big = img(2880, 1800)
        repeat(2) { ScreenFrames.thumbHash(big); ScreenFrames.encode(big, Shares.LONG_EDGE, Shares.MAX_BYTES) }
        val t0 = System.nanoTime()
        ScreenFrames.thumbHash(big)
        val hashMs = (System.nanoTime() - t0) / 1_000_000
        val t1 = System.nanoTime()
        ScreenFrames.encode(big, Shares.LONG_EDGE, Shares.MAX_BYTES)
        val encMs = (System.nanoTime() - t1) / 1_000_000
        println("2880x1800: hash $hashMs ms, downscale+encode $encMs ms")
        assertTrue(hashMs + encMs < 600, "hash $hashMs ms + encode $encMs ms")
    }
}
