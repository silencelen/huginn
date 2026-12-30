package com.silencelen.huginn.desktop.look

import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.share.ProcessEnd
import com.silencelen.huginn.settings.ThemeChoice
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** What a computer that does not answer, or not yet, does to the look. */
class LookAnswersTest {
    private val home = Files.createTempDirectory("look-answers").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @AfterTest
    fun over() { scope.cancel(); home.deleteRecursively() }

    private fun until(what: () -> Boolean): Boolean {
        val end = System.nanoTime() + 10_000_000_000
        while (!what()) { if (System.nanoTime() > end) return false; Thread.sleep(2) }
        return true
    }

    private class Says(@Volatile var dark: Boolean?) : LookSource {
        val asked = AtomicInteger()
        override fun ask(): Boolean? = dark.also { asked.incrementAndGet() }
        override fun hear(changed: () -> Unit) = Unit
    }

    @Test
    fun `a computer that says nothing all day is what it was yesterday, and the day after`() {
        val file = File(home, "settings.json")
        DesktopSettings(file).setSystemDark(false)
        val it = DesktopSettings(file)
        val computer = Says(null)
        AppLook.follow(it, scope, computer, 10_000)
        assertEquals(false, AppLook.dark.value)
        // One question at a time: once the third is put, all is done that the answer to the second does.
        for (n in 2..3) { AppLook.again(); assertTrue(until { computer.asked.get() == n }) }
        assertEquals(false, AppLook.dark.value)
        assertEquals(false, DesktopSettings(file).systemDarkNow(), "and it is kept so")
        // It answers after all.
        computer.dark = true
        AppLook.again()
        assertTrue(until { AppLook.dark.value })
        assertTrue(until { DesktopSettings(file).systemDarkNow() })
    }

    /** Nobody can write that file: it is on a full disk, or it is somebody else's. What is chosen holds until the app is closed. */
    @Test
    fun `settings that cannot be written still turn the windows`() {
        // A folder where the file should be: no user, root neither, can write a file over that.
        val file = File(home, "settings.json").apply { mkdirs() }
        File(file, "in the way").writeText("")
        val it = DesktopSettings(file)
        val computer = Says(false)
        AppLook.follow(it, scope, computer, 10_000)
        assertEquals(false, AppLook.dark.value)
        it.setTheme(ThemeChoice.DARK)
        assertTrue(AppLook.dark.value)
        it.setTextSize(150)
        assertEquals(1.5f, AppLook.textScale.value)
        it.setTheme(ThemeChoice.SYSTEM)
        assertEquals(false, AppLook.dark.value)
        computer.dark = true
        AppLook.again()
        assertTrue(until { AppLook.dark.value })
        it.setTextSize(100)
    }

    /** KDE again: what its portal has once said is worth more than what a theme's name seems to say while it does not answer. */
    @Test
    fun `a portal that has answered before and hangs now is no light computer`() {
        var portal: ProcessEnd = ProcessEnd.Exited(0, "(<<uint32 1>>,)")
        val it = LinuxLook(emptyMap(), home, run = { cmd, _ -> if (cmd.first() == "gsettings") ProcessEnd.Missing("gsettings") else portal }, property = { "Breeze" }, bus = true)
        assertEquals(true, it.ask())
        portal = ProcessEnd.TimedOut
        assertNull(it.ask(), "it is still what it was")
        portal = ProcessEnd.Exited(0, "(<<uint32 0>>,)")
        assertEquals(false, it.ask(), "no preference: now the name says it")
        portal = ProcessEnd.TimedOut
        assertEquals(false, it.ask())
    }

    @Test
    fun `what KDE writes for GTK is read from either file`() {
        fun kde(vararg files: Pair<String, String>) = Files.createTempDirectory(home.toPath(), "kde").toFile().let { h ->
            for ((v, text) in files) File(h, ".config/$v/settings.ini").apply { parentFile.mkdirs() }.writeText("[Settings]\n$text\n")
            LinuxLook(emptyMap(), h, run = { _, _ -> ProcessEnd.TimedOut }, property = { "Breeze" }, bus = true).ask()
        }
        assertEquals(true, kde("gtk-3.0" to "gtk-application-prefer-dark-theme=1"))
        assertEquals(true, kde("gtk-4.0" to "gtk-theme-name=Breeze", "gtk-3.0" to "gtk-application-prefer-dark-theme = true"))
        assertEquals(false, kde("gtk-4.0" to "gtk-application-prefer-dark-theme=false", "gtk-3.0" to "gtk-application-prefer-dark-theme=0"))
        assertEquals(false, kde())
    }

    /** A computer that cannot tell of a change at all (no such key): it is asked a few times and that is all, and nothing runs on. */
    @Test
    fun `a wait that fails ends the listening`() {
        val asks = AtomicInteger()
        val it = WindowsLook(setting = { 1 }, property = { null }, waits = { false }, againMs = listOf(1, 1))
        it.hear { asks.incrementAndGet() }
        assertTrue(until { asks.get() == 2 })
        Thread.sleep(50)
        assertEquals(2, asks.get())
    }

    /** A theme that is being drawn from a folder of pictures writes there every few minutes; each time it is asked again, and only one looks after it. */
    @Test
    fun `many changes at once leave one asking`() {
        val waits = AtomicInteger()
        val asks = AtomicInteger()
        val still = CountDownLatch(1)
        val it = WindowsLook(setting = { 1 }, property = { null }, waits = { if (waits.incrementAndGet() <= 500) true else { still.await(); false } }, againMs = listOf(200))
        val t = Thread { it.hear { asks.incrementAndGet() } }.apply { isDaemon = true; start() }
        assertTrue(until { asks.get() >= 501 })
        Thread.sleep(300)
        assertEquals(501, asks.get(), "each change, and once after the last")
        still.countDown()
        t.join()
    }
}
