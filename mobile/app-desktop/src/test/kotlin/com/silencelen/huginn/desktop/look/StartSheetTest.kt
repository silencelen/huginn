package com.silencelen.huginn.desktop.look

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.StartSheet
import com.silencelen.huginn.settings.ThemeChoice
import com.silencelen.huginn.ui.theme.DarkLook
import com.silencelen.huginn.ui.theme.PaperLook
import java.io.File
import javax.swing.JLabel
import javax.swing.JProgressBar
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The window there is before the app's own one: no Compose in it, and the same light. */
class StartSheetTest {
    private val dir = createTempDirectory("huginn-look").toFile()

    @AfterTest
    fun away() { dir.deleteRecursively(); AppLook.remember(settings(ThemeChoice.DARK)) }

    private fun settings(choice: ThemeChoice, computer: Boolean = true) = DesktopSettings(File(dir, "${choice.word}-$computer.json")).also { it.setTheme(choice); it.setSystemDark(computer) }

    private fun ratio(a: java.awt.Color, b: java.awt.Color): Float {
        val (x, y) = listOf(a, b).map { Color(it.rgb).luminance() + 0.05f }
        return maxOf(x, y) / minOf(x, y)
    }

    @Test
    fun `it is as the app's own window, before anybody has asked the computer`() {
        AppLook.remember(settings(ThemeChoice.LIGHT))
        assertEquals(PaperLook, AppLook.look)
        AppLook.remember(settings(ThemeChoice.DARK, computer = false))
        assertEquals(DarkLook, AppLook.look)
        AppLook.remember(settings(ThemeChoice.SYSTEM, computer = false))
        assertEquals(PaperLook, AppLook.look, "as it was the last time")
        AppLook.remember(settings(ThemeChoice.SYSTEM, computer = true))
        assertEquals(DarkLook, AppLook.look)
    }

    @Test
    fun `it is read in both, and changes while it stands there`() {
        val sheet = StartSheet("Starting Huginn…", "Waiting for the server")
        for (look in listOf(DarkLook, PaperLook, DarkLook)) {
            sheet.dress(look)
            assertEquals(look.scheme.background, Color(sheet.background.rgb), look.name)
            val words = sheet.components.filterIsInstance<JLabel>()
            assertEquals(2, words.size)
            for (w in words) assertTrue(ratio(w.foreground, sheet.background) >= 4.5f, "${look.name}: ${w.text} ${ratio(w.foreground, sheet.background)}")
            val bar = sheet.components.filterIsInstance<JProgressBar>().single()
            assertTrue(ratio(bar.foreground, sheet.background) >= 3f && ratio(bar.foreground, bar.background) >= 3f, look.name)
        }
    }
}
