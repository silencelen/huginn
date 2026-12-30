package com.silencelen.huginn.desktop.look

import com.silencelen.huginn.desktop.share.ProcessEnd
import java.awt.Color
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a computer says of itself, and what this app takes that to mean. */
class SystemLookTest {

    private val home: File = Files.createTempDirectory("look").toFile().apply { deleteOnExit() }

    /** A Linux whose programs answer [says] (by the last word of the call, or by the program); all others are not installed. */
    private fun linux(says: Map<String, String> = emptyMap(), env: Map<String, String> = emptyMap(), bus: Boolean = true, theme: Any? = null) = LinuxLook(
        env, home, run = { cmd, _ ->
            (says[cmd.first() + " " + cmd.last()] ?: says[cmd.first()])?.let { ProcessEnd.Exited(0, it) } ?: ProcessEnd.Missing(cmd.first())
        },
        property = { if (it == "gnome.Net/ThemeName") theme else null }, bus = bus,
    )

    @Test
    fun `the portal's word counts`() {
        assertEquals(true, linux(mapOf("gdbus" to "(<<uint32 1>>,)\n")).ask())
        assertEquals(false, linux(mapOf("gdbus" to "(<<uint32 2>>,)\n"), theme = "Adwaita-dark").ask(), "it is a setting of its own, and the theme's name only a sign")
        assertEquals(true, linux(mapOf("dbus-send" to "   variant       variant          uint32 1\n")).ask(), "without gdbus")
    }

    /** GNOME's switch has two positions, and the light one is called "default". */
    @Test
    fun `no preference is what GTK is set to`() {
        val none = "gdbus" to "(<<uint32 0>>,)\n"
        assertEquals(false, linux(mapOf(none, "gsettings color-scheme" to "'default'\n", "gsettings gtk-theme" to "'Adwaita'\n")).ask())
        assertEquals(true, linux(mapOf(none, "gsettings color-scheme" to "'default'\n", "gsettings gtk-theme" to "'Yaru-viridian-dark'\n")).ask())
        assertEquals(true, linux(mapOf(none, "gsettings color-scheme" to "'prefer-dark'\n", "gsettings gtk-theme" to "'Adwaita'\n")).ask())
        assertEquals(true, linux(mapOf(none, "gsettings gtk-theme" to "'Adwaita'\n"), theme = "Greybird-dark").ask(), "what the desktop tells its windows comes before a setting nobody there uses")
        assertEquals(true, linux(mapOf(none), env = mapOf("GTK_THEME" to "Adwaita:dark")).ask())
    }

    @Test
    fun `with no portal GTK's own files are read`() {
        assertNull(linux().ask(), "nothing answers")
        assertNull(linux(bus = false).ask())
        val ini = File(home, ".config/gtk-3.0/settings.ini").apply { parentFile.mkdirs() }
        ini.writeText("[Settings]\ngtk-theme-name = Arc\n")
        assertEquals(false, linux(bus = false).ask())
        ini.writeText("[Settings]\ngtk-theme-name=Arc\ngtk-application-prefer-dark-theme=1\n")
        assertEquals(true, linux(bus = false).ask())
        ini.writeText("")
        assertNull(linux(bus = false).ask())
    }

    @Test
    fun `an answer that is none is none`() {
        assertNull(linux(mapOf("gdbus" to "", "gsettings" to "")).ask())
        assertNull(linux(mapOf("gdbus" to "(<<'dark'>>,)")).ask())
        val broken = LinuxLook(emptyMap(), home, run = { _, _ -> ProcessEnd.TimedOut }, property = { null }, bus = true)
        assertNull(broken.ask())
    }

    @Test
    fun `dark is a word of a theme's name, not a part of one`() {
        for (it in listOf("Adwaita-dark", "Breeze-Dark", "Arc-Dark-solid", "Adwaita:dark", "Mint-Y-Dark-Aqua", "dark")) assertTrue(darkByName(it), it)
        for (it in listOf("Adwaita", "Darkness2", "Arc-Darker", "", "Yaru")) assertEquals(false, darkByName(it), it)
    }

    @Test
    fun `Linux is listened to, and once more when that has ended`() {
        val times = AtomicInteger()
        val heard = AtomicInteger()
        LinuxLook(
            emptyMap(), home, run = { _, _ -> ProcessEnd.TimedOut }, property = { null }, bus = true, pauseMs = 1,
            listen = { _, line ->
                if (times.incrementAndGet() > 2) false else {
                    line("The name org.freedesktop.portal.Desktop is owned by :1.21")
                    line("/org/freedesktop/portal/desktop: org.freedesktop.portal.Settings.SettingChanged ('org.gnome.desktop.interface', 'font-name', <'Cantarell 11'>)")
                    line("/org/freedesktop/portal/desktop: org.freedesktop.portal.Settings.SettingChanged ('org.freedesktop.appearance', 'color-scheme', <uint32 1>)")
                    true
                }
            },
        ).hear { heard.incrementAndGet() }
        assertEquals(4, heard.get(), "once for each change, and once after each end, when one may have been missed")
    }

    @Test
    fun `Windows says it in its registry, and in high contrast by its colours`() {
        fun windows(setting: Int?, vararg shown: Pair<String, Any>) = WindowsLook({ setting }, { shown.toMap()[it] }, { false }).ask()
        assertEquals(true, windows(0))
        assertEquals(false, windows(1))
        assertNull(windows(null))
        val on = "win.highContrast.on" to true
        assertEquals(true, windows(1, on, "win.frame.backgroundColor" to Color.BLACK))
        assertEquals(false, windows(0, on, "win.frame.backgroundColor" to Color.WHITE))
        assertEquals(true, windows(0, "win.highContrast.on" to false, "win.frame.backgroundColor" to Color.WHITE))
    }

    /** Twice at once: the last thing told is what the computer is at the end, however slow the answers are. */
    @Test
    fun `what is asked while it is being asked is asked once more`() {
        val dark = AtomicInteger(0)
        val asked = AtomicInteger()
        val held = CountDownLatch(1)
        val told = CopyOnWriteArrayList<Boolean?>()
        val watch = LookWatch(object : LookSource {
            override fun ask(): Boolean? = (dark.get() == 1).also { if (asked.incrementAndGet() == 1) held.await(10, TimeUnit.SECONDS) }
            override fun hear(changed: () -> Unit) = Unit
        }) { told += it }
        watch.start()
        assertEquals(false, watch.await(50), "it has not answered yet, and nobody waits for longer than they said")
        while (asked.get() < 1) Thread.sleep(1)
        dark.set(1)
        repeat(20) { watch.again() }
        held.countDown()
        assertTrue(watch.await(10_000))
        val until = System.nanoTime() + 10_000_000_000
        while (told.lastOrNull() != true && System.nanoTime() < until) Thread.sleep(2)
        assertEquals(listOf<Boolean?>(false, true), told.toList())
    }

    /** A busy computer says that it has changed, and then is too slow to say what to. Nobody asks for another reason, so it is asked again. */
    @Test
    fun `a computer that has answered before and now does not is asked again`() {
        val answers = listOf(true, null, null, false)
        val asked = AtomicInteger()
        val told = CopyOnWriteArrayList<Boolean?>()
        val watch = LookWatch(object : LookSource {
            override fun ask(): Boolean? = answers.getOrElse(asked.getAndIncrement()) { false }
            override fun hear(changed: () -> Unit) = changed()
        }, pauseMs = 1) { told += it }
        watch.start()
        val until = System.nanoTime() + 10_000_000_000
        while (told.lastOrNull() != false && System.nanoTime() < until) Thread.sleep(2)
        assertEquals(answers, told.toList())
    }

    /** One that never says it is not asked for ever, and one that has stopped to is left alone after a while. */
    @Test
    fun `a computer that does not say is left alone`() {
        fun asks(answers: List<Boolean?>, times: Int) {
            val asked = AtomicInteger()
            val watch = LookWatch(object : LookSource {
                override fun ask(): Boolean? = answers.getOrNull(asked.getAndIncrement())
                override fun hear(changed: () -> Unit) = changed()
            }, pauseMs = 1) { }
            watch.start()
            val until = System.nanoTime() + 10_000_000_000
            while (asked.get() < times && System.nanoTime() < until) Thread.sleep(2)
            // And no more than that.
            Thread.sleep(200)
            assertEquals(times, asked.get(), "$answers")
        }
        asks(emptyList(), times = 2)
        asks(listOf(true), times = 2 + LookWatch.MORE)
    }
}
