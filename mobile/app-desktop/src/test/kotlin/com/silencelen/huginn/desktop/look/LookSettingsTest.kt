package com.silencelen.huginn.desktop.look

import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.settings.ThemeChoice
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** What is kept of the look, in files of this version, of an older one and of a newer one; and what the windows are told. */
class LookSettingsTest {

    private val file = File(Files.createTempDirectory("look-settings").toFile(), "settings.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @AfterTest
    fun over() = scope.cancel()

    private class Says(@Volatile var dark: Boolean?, val first: CountDownLatch? = null) : LookSource {
        override fun ask(): Boolean? { first?.await(); return dark }
        override fun hear(changed: () -> Unit) = Unit
    }

    @Test
    fun `a file of the version before has the computer's look and the usual size`() {
        file.writeText("""{"baseUrl":"http://192.0.2.7:8787","token":"kept","closeToTray":false}""")
        val it = DesktopSettings(file)
        assertEquals(ThemeChoice.SYSTEM, it.theme.value)
        assertEquals(100, it.textSize.value)
        assertTrue(it.systemDarkNow(), "until the computer has been asked it is dark, as it always was")
        it.setTheme(ThemeChoice.LIGHT)
        it.setTextSize(125)
        val again = DesktopSettings(file)
        assertEquals(ThemeChoice.LIGHT, again.theme.value)
        assertEquals(125, again.textSize.value)
        assertEquals("kept", again.tokenNow())
        assertFalse(again.closeToTrayNow())
    }

    @Test
    fun `a newer version's look and size are read as what comes nearest`() {
        file.writeText("""{"token":"kept","theme":"sepia","textSize":400,"accent":"rose"}""")
        val it = DesktopSettings(file)
        assertEquals(ThemeChoice.SYSTEM, it.theme.value)
        assertEquals(150, it.textSize.value)
        assertEquals("kept", it.tokenNow())
        // Something else is changed here, and the newer version finds its own word again.
        it.setCloseToTray(false)
        assertTrue("\"sepia\"" in file.readText(), file.readText())
    }

    @Test
    fun `a size that stays as it is writes nothing`() {
        val it = DesktopSettings(file)
        it.setTextSize(150)
        val at = file.lastModified().also { _ -> file.setLastModified(1_000_000) }
        repeat(5) { _ -> it.setTextSize(155) }
        assertEquals(1_000_000, file.lastModified(), "written at $at and again")
    }

    @Test
    fun `the windows are as the computer is, and as chosen once something is chosen`() {
        val it = DesktopSettings(file)
        val computer = Says(false)
        AppLook.follow(it, scope, computer, waitMs = 10_000)
        try {
            assertFalse(AppLook.dark.value)
            assertFalse(it.systemDarkNow(), "for the next start")
            computer.dark = true
            AppLook.again()
            until { AppLook.dark.value }
            it.setTheme(ThemeChoice.LIGHT)
            assertFalse(AppLook.dark.value)
            it.setTheme(ThemeChoice.DARK)
            assertTrue(AppLook.dark.value)
            it.setTextSize(150)
            assertEquals(1.5f, AppLook.textScale.value)
            computer.dark = null
            it.setTheme(ThemeChoice.SYSTEM)
            AppLook.again()
            until { AppLook.system.value == null && AppLook.dark.value }
        } finally { it.setTheme(ThemeChoice.DARK); it.setTextSize(100) }
    }

    /** No flash: the window opens on the ground it had the last time, and does not wait for a computer that is slow to say. */
    @Test
    fun `a computer that is slow to answer is what it was the last time`() {
        val it = DesktopSettings(file)
        it.setSystemDark(false)
        val answers = CountDownLatch(1)
        AppLook.follow(it, scope, Says(true, answers), waitMs = 20)
        try {
            assertFalse(AppLook.dark.value)
            answers.countDown()
            until { AppLook.dark.value }
        } finally { answers.countDown(); it.setTheme(ThemeChoice.DARK) }
    }

    private fun until(what: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!what()) { check(System.nanoTime() < end) { "never" }; Thread.sleep(2) }
    }
}
