package com.silencelen.huginn.desktop.share

import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertNotEquals

/**
 * Checker (C2, E3 "send only a CHANGED frame"): the thumbnail behind
 * [ScreenFrames.thumbHash] is drawn with a bilinear drawImage, which on a
 * 60:1 shrink reads only the 2x2 source pixels under each thumbnail pixel
 * (rows and columns 29-30, 89-90, 149-150, ... of a 1920x1080 screen). A change
 * that falls between those rows is invisible to it, so a watch sends nothing.
 */
class ScreenFramesChangeTest {

    private fun screen(draw: (Graphics2D) -> Unit = {}): BufferedImage =
        BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB).apply {
            val g = createGraphics()
            g.color = Color(30, 30, 30) // a dark terminal
            g.fillRect(0, 0, width, height)
            draw(g)
            g.dispose()
        }

    @Test
    fun `a new line of text in a terminal is a change`() {
        val after = screen { g ->
            g.color = Color(220, 220, 220)
            g.font = Font(Font.MONOSPACED, Font.PLAIN, 16)
            g.drawString("error: build failed in ShareStrip.kt line 42 - 3 tests red, see the log above", 40, 120)
        }
        assertNotEquals(ScreenFrames.thumbHash(screen()), ScreenFrames.thumbHash(after), "a new line of text was not seen as a change")
    }

    @Test
    fun `a 300x50 white notification on a dark screen is a change`() {
        val after = screen { g -> g.color = Color.WHITE; g.fillRect(1560, 95, 300, 50) }
        assertNotEquals(ScreenFrames.thumbHash(screen()), ScreenFrames.thumbHash(after), "a white 300x50 box was not seen as a change")
    }
}
