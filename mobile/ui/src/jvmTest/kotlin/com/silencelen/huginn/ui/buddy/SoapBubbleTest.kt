package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.File
import javax.imageio.ImageIO
import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertTrue

/** What a soap bubble looks like on whatever is behind it. Set `BUDDY_SHOTS=<dir>` to also write the pictures. */
@OptIn(ExperimentalTestApi::class)
class SoapBubbleTest {
    private fun contrast(a: Float, b: Float) = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)

    /** One that is possible and one that is not, with the same name, on [ground]: that picture, and where the first one is and the second. */
    private fun both(ground: Color): Triple<PixelMap, Rect, Rect> {
        lateinit var out: Triple<PixelMap, Rect, Rect>
        runDesktopComposeUiTest(width = 260, height = 110) {
            setContent {
                HuginnTheme(darkTheme = true) {
                    Box(Modifier.size(260.dp, 110.dp).background(ground)) {
                        SoapBubble(Bubble("yes", "Treat", "cookie") {}, Modifier.offset(20.dp, 10.dp), still = true)
                        SoapBubble(Bubble("no", "Treat", "cookie", whyNot = "It is making something.") {}, Modifier.offset(140.dp, 10.dp), still = true)
                    }
                }
            }
            val all = onRoot().captureToImage()
            System.getenv("BUDDY_SHOTS")?.let { ImageIO.write(all.toAwtImage(), "png", File(File(it).apply { mkdirs() }, "names-${ground.value.toString(16).take(8)}.png")) }
            val (yes, no) = listOf("yes", "no").map { onNodeWithTag("$BUBBLE_TAG.$it").fetchSemanticsNode().boundsInRoot }
            out = Triple(all.toPixelMap(), yes, no)
        }
        return out
    }

    @Test
    fun `the name of one that is not possible now can be read on anything, and is dimmed`() {
        // On a colour that is in neither: what is white there are its letters, and what is dark their edge, which goes beyond the room they take.
        val (on, yes, no) = both(Color(0xFFFF00FF))
        val apart = (no.left - yes.left).toInt()
        val under = yes.top.toInt() + 61 until yes.bottom.toInt() + 3
        val across = yes.left.toInt() - 3 until yes.right.toInt() + 3
        fun where(what: (Color) -> Boolean) = under.flatMap { y -> across.filter { x -> what(on[x, y]) }.map { x -> x to y } }
        val letters = where { it.red > 0.97f && it.green > 0.97f && it.blue > 0.97f }
        val edge = where { it.luminance() < 0.05f }
        assertTrue(letters.size > 20 && edge.size > 60, "${letters.size} ${edge.size}")
        for ((name, ground) in listOf("snow" to 0xFFEAF2FA, "a light sheet" to 0xFFFFFFFF, "a dark one" to 0xFF1C1F1E, "the night" to 0xFF16203C, "wood" to 0xFF6B4A3A, "grass" to 0xFF7FB069)) {
            val map = both(Color(ground)).first
            val (light, dark) = letters.map { (x, y) -> map[x + apart, y].luminance() } to edge.map { (x, y) -> map[x + apart, y].luminance() }
            val (its, round) = light.average().toFloat() to dark.average().toFloat()
            assertTrue(contrast(its, round) >= 4.5f, "on $name its letters stand out ${contrast(its, round)} times from their edge")
            // None of that edge is cut off.
            assertTrue(dark.count { abs(it - round) > 0.15f } <= edge.size / 20, "on $name ${dark.count { abs(it - round) > 0.15f }} of ${edge.size} are no edge")
            val lit = letters.map { (x, y) -> map[x, y].luminance() }.average().toFloat()
            assertTrue(contrast(lit, its) >= 1.4f, "on $name it is ${contrast(lit, its)} times as dim as one that is possible")
        }
    }
}
