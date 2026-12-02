package com.silencelen.huginn.desktop.share

import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertNotEquals

/**
 * Checker (C2 fix round 1, H6): the box filter averages each 60x60 cell, but the
 * average is then cut to 16 levels (`grey shr 4`). A line of 16 px text moves a
 * cell's average by only a few grey levels, so it is seen only when that cell's
 * average happens to sit just under a multiple of 16. The earlier checker's dark
 * terminal (grey 30, two levels under 32) is such a lucky case; the same line on
 * a white page or a black terminal is not seen, and a watch sends nothing.
 */
class ScreenFramesHashTest {

    private val line = "error: build failed in ShareStrip.kt line 42 - 3 tests red, see the log above"

    private fun screen(bg: Color, ink: Color? = null): BufferedImage =
        BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB).apply {
            val g: Graphics2D = createGraphics()
            g.color = bg
            g.fillRect(0, 0, width, height)
            if (ink != null) {
                g.color = ink
                g.font = Font(Font.MONOSPACED, Font.PLAIN, 16)
                g.drawString(line, 40, 120)
            }
            g.dispose()
        }

    @Test
    fun `a new line of text on a white page is a change`() {
        assertNotEquals(
            ScreenFrames.thumbHash(screen(Color.WHITE)),
            ScreenFrames.thumbHash(screen(Color.WHITE, Color(30, 30, 30))),
            "a new line of dark text on a white page was not seen as a change",
        )
    }

    @Test
    fun `a new line of text in a black terminal is a change`() {
        assertNotEquals(
            ScreenFrames.thumbHash(screen(Color.BLACK)),
            ScreenFrames.thumbHash(screen(Color.BLACK, Color(220, 220, 220))),
            "a new line of light text in a black terminal was not seen as a change",
        )
    }
}
