package com.silencelen.huginn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The lock screen's title must be readable in both themes, whatever the window behind it.
 *
 * It replaces the whole app tree, scaffold included, so on the phone it sits straight on the
 * window: black in the dark theme. Read on 12-04 as "black on black almost". The check draws it
 * over the window colour each theme really has, captures the title, and measures the contrast
 * between the title's ink and what is behind it (WCAG: 4.5 for body text).
 */
@OptIn(ExperimentalTestApi::class)
class LockedScreenContrastTest {

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** The best contrast between any pixel of the title and the colour behind it (its most common pixel). */
    private fun titleContrast(dark: Boolean, window: Color): Double {
        var best = 0.0
        runComposeUiTest {
            setContent {
                Box(Modifier.fillMaxSize().background(window)) {
                    HuginnTheme(darkTheme = dark) { LockedScreen(error = null, onUnlock = {}) }
                }
            }
            val pixels = onNodeWithText(LOCKED_TITLE).captureToImage().toPixelMap()
            val counts = HashMap<Color, Int>()
            for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                val c = pixels[x, y]
                counts[c] = (counts[c] ?: 0) + 1
            }
            val behind = counts.maxByOrNull { it.value }!!.key
            for (c in counts.keys) best = max(best, contrast(c, behind))
        }
        return best
    }

    @Test
    fun `the title reads on a dark window in the dark theme`() {
        val c = titleContrast(dark = true, window = Color.Black)
        assertTrue(c >= 4.5, "dark theme: the title's contrast is $c, under 4.5")
    }

    @Test
    fun `the title reads on a light window in the light theme`() {
        val c = titleContrast(dark = false, window = Color.White)
        assertTrue(c >= 4.5, "light theme: the title's contrast is $c, under 4.5")
    }

    @Test
    fun `the title reads whatever window colour the platform left behind it`() {
        for (dark in listOf(true, false)) for (window in listOf(Color.Black, Color.White, Color(0xFF808080))) {
            val c = titleContrast(dark, window)
            assertTrue(c >= 4.5, "dark=$dark window=$window: the title's contrast is $c, under 4.5")
        }
    }
}
