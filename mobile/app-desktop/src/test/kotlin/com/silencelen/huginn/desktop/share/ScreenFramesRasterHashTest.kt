package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.Shares
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * R4: the desktop hashes with the one shared function ([Shares.thumbHash]),
 * reading Robot's int rasters where they lie and any other image through
 * getRGB. Both ways give the same hash for the same pixels, a sub-image too.
 */
class ScreenFramesRasterHashTest {

    private fun paint(img: BufferedImage, x0: Int = 0, y0: Int = 0, w: Int = img.width, h: Int = img.height): BufferedImage {
        val g = img.createGraphics()
        g.color = Color.WHITE
        g.fillRect(x0, y0, w, h)
        g.color = Color(30, 30, 30)
        g.font = Font(Font.MONOSPACED, Font.PLAIN, 16)
        g.drawString("error: build failed, see the log", x0 + 40, y0 + 120)
        g.dispose()
        return img
    }

    @Test
    fun `an int raster and a byte image of the same pixels hash the same, and as the shared function does`() {
        val ints = paint(BufferedImage(800, 450, BufferedImage.TYPE_INT_RGB))
        val bytes = BufferedImage(800, 450, BufferedImage.TYPE_3BYTE_BGR).also { it.createGraphics().apply { drawImage(ints, 0, 0, null); dispose() } }
        assertEquals(ScreenFrames.thumbHash(ints), ScreenFrames.thumbHash(bytes))
        assertEquals(Shares.thumbHash(ints.getRGB(0, 0, 800, 450, null, 0, 800), 800, 450), ScreenFrames.thumbHash(ints))
    }

    @Test
    fun `a sub-image is hashed from its own pixels`() {
        val canvas = BufferedImage(1000, 600, BufferedImage.TYPE_INT_RGB)
        val g = canvas.createGraphics()
        g.color = Color.BLACK
        g.fillRect(0, 0, 1000, 600)
        g.dispose()
        paint(canvas, 100, 50, 800, 450)
        val sub = canvas.getSubimage(100, 50, 800, 450)
        val alone = paint(BufferedImage(800, 450, BufferedImage.TYPE_INT_RGB))
        assertEquals(ScreenFrames.thumbHash(alone), ScreenFrames.thumbHash(sub))
        val g2 = canvas.createGraphics()
        g2.color = Color.RED
        g2.fillRect(0, 0, 100, 600)
        g2.dispose()
        assertEquals(ScreenFrames.thumbHash(alone), ScreenFrames.thumbHash(sub), "the pixels around a sub-image are never read")
        canvas.setRGB(450, 300, 0x123456)
        assertNotEquals(ScreenFrames.thumbHash(alone), ScreenFrames.thumbHash(sub))
    }
}
