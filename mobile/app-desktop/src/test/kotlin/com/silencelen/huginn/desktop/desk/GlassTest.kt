package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskBox
import java.awt.Rectangle
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** From the pixels an operating system speaks of to the units windows are placed in, and back. */
class GlassTest {
    @Test
    fun `where nothing is scaled the two are the same`() {
        for (corner in listOf(true, false)) {
            val g = Glass.of("a", Rectangle(1920, 40, 1280, 1024), 1.0, corner)
            assertEquals(Pane(1920, 40, 3200, 1064), g.pane)
            assertEquals(DeskBox(1950f, 50f, 2050f, 150f), g.box(Pane(1950, 50, 2050, 150)))
            assertEquals(1950 to 50, g.pixel(BuddySpot(1950f, 50f)))
        }
    }

    @Test
    fun `on X11 one scaling goes for all screens, and for where they begin`() {
        val left = Glass.of("a", Rectangle(0, 0, 960, 540), 2.0, corner = false)
        val right = Glass.of("b", Rectangle(960, 0, 640, 512), 2.0, corner = false)
        assertEquals(Pane(0, 0, 1920, 1080), left.pane)
        assertEquals(Pane(1920, 0, 3200, 1024), right.pane)
        assertEquals(DeskBox(100f, 50f, 300f, 250f), left.box(Pane(200, 100, 600, 500)))
        assertEquals(DeskBox(1000f, 50f, 1200f, 250f), right.box(Pane(2000, 100, 2400, 500)))
        assertEquals(2000 to 100, right.pixel(BuddySpot(1000f, 50f)))
    }

    @Test
    fun `on Windows each has its own, and begins where it begins in pixels`() {
        val main = Glass.of("a", Rectangle(0, 0, 1280, 720), 1.5, corner = true)
        val second = Glass.of("b", Rectangle(1920, 0, 2560, 1440), 1.0, corner = true)
        val third = Glass.of("c", Rectangle(-1920, 100, 1536, 864), 1.25, corner = true)
        assertEquals(Pane(0, 0, 1920, 1080), main.pane)
        assertEquals(Pane(1920, 0, 4480, 1440), second.pane)
        assertEquals(Pane(-1920, 100, 0, 1180), third.pane)
        // The lower edge of a window that is as large as the screen over a taskbar of 72 pixels.
        assertEquals(672f, main.y(1008))
        assertEquals(DeskBox(1920f, 0f, 2920f, 500f), second.box(Pane(1920, 0, 2920, 500)))
        assertEquals(DeskBox(-1920f, 100f, -1120f, 500f), third.box(Pane(-1920, 100, -920, 600)))
        for (g in listOf(main, second, third)) for (x in g.pane.left until g.pane.right step 37) {
            val (backX, backY) = g.pixel(BuddySpot(g.x(x), g.y(g.pane.top + 500)))
            assertTrue(abs(backX - x) <= 0 && backY == g.pane.top + 500, "$x came back as $backX")
        }
    }

    @Test
    fun `another scaling makes another screen of it`() {
        val a = Glass.of("a", Rectangle(0, 0, 1280, 720), 1.5, corner = true)
        assertTrue(a.screen != Glass.of("a", Rectangle(0, 0, 1920, 1080), 1.0, corner = true).screen)
        assertEquals(a.screen, Glass.of("a", Rectangle(0, 0, 1280, 720), 1.5, corner = true).screen)
    }

    @Test
    fun `what two have in common`() {
        assertEquals(Pane(10, 10, 20, 30), Pane(0, 0, 20, 30).meets(Pane(10, 10, 50, 50)))
        assertNull(Pane(0, 0, 10, 10).meets(Pane(10, 0, 20, 10)), "side by side")
        assertTrue(Pane(0, 0, 10, 10).covers(Pane(0, 0, 10, 10)) && !Pane(0, 0, 10, 10).covers(Pane(0, 0, 10, 11)))
    }
}
