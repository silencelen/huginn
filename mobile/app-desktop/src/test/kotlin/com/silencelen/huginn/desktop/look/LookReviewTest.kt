package com.silencelen.huginn.desktop.look

import androidx.compose.ui.input.key.Key
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.share.ProcessEnd
import com.silencelen.huginn.desktop.ui.Shortcut
import com.silencelen.huginn.desktop.ui.keyName
import com.silencelen.huginn.desktop.ui.match
import com.silencelen.huginn.settings.ThemeChoice
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class LookReviewTest {
    private fun until(what: () -> Boolean): Boolean {
        val end = System.nanoTime() + 5_000_000_000
        while (!what()) { if (System.nanoTime() > end) return false; Thread.sleep(2) }
        return true
    }

    /** A light computer whose portal hangs once (after sleep, while it is updated), where nobody else can be asked. */
    @Test
    fun `a computer that does not answer once is still what it was`() {
        val asked = AtomicInteger()
        var says: Boolean? = false
        val source = object : LookSource {
            override fun ask(): Boolean? = says.also { asked.incrementAndGet() }
            override fun hear(changed: () -> Unit) = Unit
        }
        val file = File(Files.createTempDirectory("look-review").toFile(), "settings.json").apply { writeText("{}") }
        val settings = DesktopSettings(file)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            AppLook.follow(settings, scope, source, 5_000)
            assertEquals(false, AppLook.dark.value, "light, as the computer said")
            says = null
            AppLook.again()
            assertTrue(until { asked.get() == 2 })
            Thread.sleep(50)
            assertEquals(false, AppLook.dark.value, "the whole app turned dark for one answer that did not come")
        } finally { settings.setTheme(ThemeChoice.DARK); scope.cancel() } // The look is the whole app's, and the next test's too.
    }

    /** KDE: the look is a colour scheme there and the theme is called Breeze by day and by night. Its GTK file says which. */
    @Test
    fun `a dark KDE whose portal is late is dark`() {
        val home = Files.createTempDirectory("look-kde").toFile()
        File(home, ".config/gtk-3.0/settings.ini").apply { parentFile.mkdirs() }.writeText("[Settings]\ngtk-application-prefer-dark-theme=true\ngtk-theme-name=Breeze\n")
        val it = LinuxLook(emptyMap(), home, run = { cmd, _ -> if (cmd.first() == "gsettings") ProcessEnd.Missing("gsettings") else ProcessEnd.TimedOut }, property = { "Breeze" }, bus = true)
        assertEquals(true, it.ask())
    }

    /** Windows writes two values for one press (the taskbar's and the apps'). The second may come between two waits. */
    @Test
    fun `a change of the registry between two waits is not lost`() {
        val light = AtomicInteger(1)
        val read = CountDownLatch(2)
        val waits = AtomicInteger()
        val source = WindowsLook(
            setting = { light.get().also { read.countDown() } }, property = { null },
            waits = {
                if (waits.incrementAndGet() == 1) true // SystemUsesLightTheme
                else { read.await(5, TimeUnit.SECONDS); light.set(0); CountDownLatch(1).await(); false } // AppsUseLightTheme, before this wait has begun
            },
        )
        var told: Boolean? = null
        LookWatch(source) { told = it }.start()
        assertTrue(until { told == true }, "Windows is dark, and this app is told ${if (told == false) "light" else "$told"}")
    }

    private fun press(key: Key, char: Char, shift: Boolean) = keyName(key, char.code)?.let { match(ctrl = true, shift = shift, alt = false, key = it) }

    @Test
    fun `larger, where the plus is on a digit`() {
        assertEquals(Shortcut.TEXT_LARGER, press(Key.One, '+', shift = true), "a Swiss keyboard")
        assertEquals(Shortcut.TEXT_LARGER, press(Key.Three, '+', shift = true), "a Hungarian one")
        assertEquals(Shortcut.TEXT_LARGER, press(Key.One, '+', shift = false), "a Czech one, and it goes to the chats")
    }

    /** As X11 gives them: the key under the zero has a letter's name, and only the written character says 0. */
    @Test
    fun `back to the usual size, where the zero needs Shift`() {
        assertEquals(Shortcut.TEXT_USUAL, press(Key.Unknown, '0', shift = true), "a French or a Czech keyboard")
    }
}
