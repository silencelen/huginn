package com.silencelen.huginn.desktop.desk

import androidx.compose.ui.input.pointer.PointerEventType
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.look.AppLook
import com.silencelen.huginn.desktop.look.LookSource
import com.silencelen.huginn.settings.ThemeChoice
import com.silencelen.huginn.ui.buddy.BuddyOwn
import com.silencelen.huginn.ui.BuddySpot
import java.awt.Rectangle
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler

/** The buddy's bubbles stand on the desktop, over whatever is there, and the computer turns dark or light meanwhile. */
class DeskLookTest {
    private object Nobody : LookSource {
        override fun ask(): Boolean? = null
        override fun hear(changed: () -> Unit) = Unit
    }

    @Test
    fun `the bubbles are the same by day and by night, and one that is open goes on`() {
        val home = Files.createTempDirectory("desk-look").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val settings = DesktopSettings(java.io.File(home, "settings.json"))
        var picked = ""
        val rows = listOf("Open huginn", "Send home", "Off the desk").map { BuddyOwn(it, it, "next") { picked = it } }
        for (ground in listOf(false, true)) {
            settings.setTheme(ThemeChoice.DARK)
            AppLook.follow(settings, scope, Nobody, 5_000)
            val ring = DeskRing(Glass.of("one", Rectangle(0, 0, 1600, 900), 1.0, corner = false), BuddySpot(700f, 860f), rows.size)
            val time = TestCoroutineScheduler()
            val bubbles = DeskBubbles(rows, ring, MutableStateFlow(null), still = true, ground, StandardTestDispatcher(time)) { it() }
            fun at(ms: Long): IntArray {
                time.advanceTimeBy(ms - time.currentTime); time.runCurrent()
                bubbles.draws(ms * 1_000_000, first = ms == 0L)
                return bubbles.picture.run { getRGB(0, 0, width, height, null, 0, width) }
            }
            try {
                for (ms in 0L..3_000L step 100) at(ms)
                val dark = at(3_100)
                assertTrue(dark.any { it ushr 24 == 255 }, "they have come")
                settings.setTheme(ThemeChoice.LIGHT)
                for (ms in 3_200L..3_600L step 100) at(ms)
                // They bring their paper and their ink with them: neither may come from the window's theme.
                assertContentEquals(dark, at(3_700), "ground $ground")
                val it = ring.places.first()
                for (what in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) bubbles.hand(what, it.x, it.top + 30, pressed = what == PointerEventType.Press)
                at(3_800)
                assertEquals("Open huginn", picked)
                picked = ""
            } finally { bubbles.close() }
        }
        settings.setTheme(ThemeChoice.DARK)
        scope.cancel()
        home.deleteRecursively()
    }
}
