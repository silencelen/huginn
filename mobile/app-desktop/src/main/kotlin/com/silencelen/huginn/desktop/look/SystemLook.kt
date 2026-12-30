package com.silencelen.huginn.desktop.look

import com.silencelen.huginn.desktop.share.BoundedProcess
import com.silencelen.huginn.desktop.share.LinuxLockProbe
import com.silencelen.huginn.desktop.share.ProcessEnd
import com.sun.jna.platform.win32.Advapi32
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinReg
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Whether this computer is set to dark, and when that changes. */
internal interface LookSource {
    /** True: dark. False: light. Null: it does not say. May take as long as a few processes take. */
    fun ask(): Boolean?

    /** Calls [changed] whenever it may be another now, for as long as it can hear of that; then it comes back. */
    fun hear(changed: () -> Unit)
}

/** A colour scheme's name says it: Adwaita-dark, Breeze-Dark, Arc-Dark-solid, Adwaita:dark, Yaru-viridian-dark. */
internal fun darkByName(theme: String): Boolean = Regex("(^|[^a-z])dark([^a-z]|$)", RegexOption.IGNORE_CASE).containsMatchIn(theme)

/**
 * Linux: the portal's `org.freedesktop.appearance color-scheme` first (GNOME, KDE and most others set it), then what GTK is set to.
 *
 * ⚠ "NO PREFERENCE" IS LIGHT ON GNOME. Its switch has two positions, dark and "default", so a computer that is set to light answers 0: that
 * alone says nothing yet, and what the theme is called decides.
 *
 * @param property one of AWT's desktop properties. `gnome.Net/ThemeName` is the theme as XFCE, Cinnamon and MATE tell it to every window.
 */
internal class LinuxLook(
    private val env: Map<String, String> = System.getenv(),
    private val home: File = File(System.getProperty("user.home")),
    private val run: (List<String>, Long) -> ProcessEnd = { cmd, ms -> BoundedProcess.run(cmd, ms) },
    private val property: (String) -> Any? = ::desktopProperty,
    private val bus: Boolean = LinuxLockProbe.sessionBus(env),
    private val listen: (List<String>, (String) -> Unit) -> Boolean = ::lines,
    private val pauseMs: Long = 30_000,
) : LookSource {

    override fun ask(): Boolean? {
        when (portal()) {
            1 -> { told = true; return true }
            2 -> { told = true; return false }
            0 -> told = false
        }
        env["GTK_THEME"]?.takeIf { it.isNotBlank() }?.let { return darkByName(it) }
        (property("gnome.Net/ThemeName") as? String)?.takeIf { it.isNotBlank() }?.let { if (darkByName(it)) return true }
        when (gsettings("color-scheme")) {
            "prefer-dark" -> return true
            "prefer-light" -> return false
        }
        // KDE's theme is called Breeze by day and by night, and what it writes for GTK says which.
        val files = files()
        if (files.any { it.first }) return true
        // Its portal has told this app before, and does not answer now: no answer is better than what the name of a theme seems to say.
        if (told) return null
        // The names are asked after what is a setting of its own: a light theme's name says no more than that it is not a dark one.
        return (listOfNotNull(property("gnome.Net/ThemeName") as? String, gsettings("gtk-theme")) + files.mapNotNull { it.second }).firstOrNull { it.isNotBlank() }?.let(::darkByName)
    }

    /** The portal has said dark or light to this app. */
    @Volatile
    private var told = false

    /** 1: dark, 2: light, 0: no preference. Null: no portal, or it does not know the setting. */
    private fun portal(): Int? {
        if (!bus) return null
        val said = said(GDBUS) ?: said(DBUS_SEND) ?: return null
        return Regex("uint32 (\\d+)").find(said)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun gsettings(key: String): String? = said(listOf("gsettings", "get", "org.gnome.desktop.interface", key))?.trim()?.trim('\'')

    private fun said(cmd: List<String>): String? = (run(cmd, CALL_MS) as? ProcessEnd.Exited)?.takeIf { it.code == 0 }?.out

    /** GTK's own files, the newer one first: whether each asks for dark, and the name of its theme. */
    private fun files(): List<Pair<Boolean, String?>> {
        val config = env["XDG_CONFIG_HOME"]?.takeIf { it.startsWith("/") }?.let(::File) ?: File(home, ".config")
        return listOf("gtk-4.0", "gtk-3.0").mapNotNull { version ->
            val set = runCatching { File(config, "$version/settings.ini").readLines() }.getOrNull() ?: return@mapNotNull null
            fun of(key: String) = set.map { it.trim() }.lastOrNull { it.substringBefore('=').trim() == key }?.substringAfter('=')?.trim()
            of("gtk-application-prefer-dark-theme").let { it == "1" || it.equals("true", ignoreCase = true) } to of("gtk-theme-name")?.takeIf { it.isNotBlank() }
        }
    }

    /** The portal says it to everybody who listens. It may end (its program is started anew after an update): then it is listened to again. */
    override fun hear(changed: () -> Unit) {
        if (!bus) return
        while (listen(MONITOR) { if ("color-scheme" in it || "gtk-theme" in it) changed() }) {
            Thread.sleep(pauseMs)
            changed()
        }
    }

    companion object {
        const val CALL_MS: Long = 1_000
        private const val PORTAL = "org.freedesktop.portal.Desktop"
        private const val PATH = "/org/freedesktop/portal/desktop"
        val GDBUS: List<String> = listOf("gdbus", "call", "--session", "--timeout", "1", "--dest", PORTAL, "--object-path", PATH, "--method", "org.freedesktop.portal.Settings.Read", "org.freedesktop.appearance", "color-scheme")
        val DBUS_SEND: List<String> = listOf("dbus-send", "--session", "--print-reply=literal", "--reply-timeout=1000", "--dest=$PORTAL", PATH, "org.freedesktop.portal.Settings.Read", "string:org.freedesktop.appearance", "string:color-scheme")
        val MONITOR: List<String> = listOf("gdbus", "monitor", "--session", "--dest", PORTAL, "--object-path", PATH)
    }
}

/** Reads what [cmd] says, line by line, until it ends. False: there is no such program. */
private fun lines(cmd: List<String>, each: (String) -> Unit): Boolean {
    val p = runCatching { ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start() }.getOrElse { return false }
    val ends = Thread { p.destroy() }
    runCatching { Runtime.getRuntime().addShutdownHook(ends) }
    try {
        p.outputStream.close()
        p.inputStream.bufferedReader().forEachLine(each)
    } catch (_: java.io.IOException) {
    } finally {
        p.destroy()
        runCatching { Runtime.getRuntime().removeShutdownHook(ends) }
    }
    return true
}

/** ⚠ Compose's own settings come first: how large the screen's dots are is read once, with the first call to the toolkit. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal val toolkit: java.awt.Toolkit? by lazy {
    runCatching {
        if (java.awt.GraphicsEnvironment.isHeadless()) null
        else { androidx.compose.ui.configureSwingGlobalsForCompose(); java.awt.Toolkit.getDefaultToolkit() }
    }.getOrNull()
}

private fun desktopProperty(name: String): Any? = runCatching { toolkit?.getDesktopProperty(name) }.getOrNull()

/**
 * Windows: Settings > Personalisation > Colours, what apps are set to. With a high contrast theme on, that switch says nothing about what is
 * on the screen: the theme's own window colour does.
 *
 * @param setting `AppsUseLightTheme`: 0 dark, 1 light, null where there is none (an old Windows)
 * ⚠ ONE PRESS IN ITS SETTINGS WRITES TWO VALUES there, the taskbar's and the apps', one after the other. The answer to the first may still be the
 * old one, and the second must not go by: the key stays open between two waits ([ThemeKey]), and it is asked a few times more.
 *
 * @param waits comes back when something in that key has changed; false: it cannot be waited for
 */
internal class WindowsLook(
    private val setting: () -> Int? = ::appsUseLight,
    private val property: (String) -> Any? = ::desktopProperty,
    private val waits: () -> Boolean = ThemeKey()::changed,
    private val againMs: List<Long> = listOf(300, 1_000, 3_000),
) : LookSource {
    override fun ask(): Boolean? {
        if (property("win.highContrast.on") == true) (property("win.frame.backgroundColor") as? java.awt.Color)?.let { return it.red * 299 + it.green * 587 + it.blue * 114 < 128_000 }
        return setting()?.let { it == 0 }
    }

    override fun hear(changed: () -> Unit) {
        var asks = askAgain(changed)
        while (waits()) {
            changed()
            asks.interrupt()
            asks = askAgain(changed)
        }
    }

    private fun askAgain(changed: () -> Unit) = Thread({
        try { for (ms in againMs) { Thread.sleep(ms); changed() } } catch (_: InterruptedException) {}
    }, "huginn-look-after").apply { isDaemon = true; start() }

    private companion object {
        const val KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"

        fun appsUseLight(): Int? = runCatching {
            if (!Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, "AppsUseLightTheme")) null
            else Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, KEY, "AppsUseLightTheme")
        }.getOrNull()
    }

    /**
     * The key, open for as long as this app runs: Windows remembers for an open key that it has changed since the last wait, and the next one comes back
     * at once. A key that is closed in between forgets it.
     */
    private class ThemeKey {
        private var open: WinReg.HKEYByReference? = null

        fun changed(): Boolean = wait() || wait()

        /** False: it could not be waited for. The key is closed then, as it may have been deleted and made anew, and opened again by the next call. */
        private fun wait(): Boolean = runCatching {
            val key = open ?: Advapi32Util.registryGetKey(WinReg.HKEY_CURRENT_USER, KEY, WinNT.KEY_NOTIFY or WinNT.KEY_READ).also { open = it }
            (Advapi32.INSTANCE.RegNotifyChangeKeyValue(key.value, false, WinNT.REG_NOTIFY_CHANGE_LAST_SET, null, false) == WinError.ERROR_SUCCESS)
                .also { if (!it) { open = null; Advapi32.INSTANCE.RegCloseKey(key.value) } }
        }.getOrDefault(false)
    }
}

/** Where nobody can be asked. */
internal object NoLook : LookSource {
    override fun ask(): Boolean? = null
    override fun hear(changed: () -> Unit) = Unit
}

/** A Mac says "Dark" while it is dark, and does not know the word while it is light. There it is asked again when the window is looked at. */
internal class MacLook(private val run: (List<String>, Long) -> ProcessEnd = { cmd, ms -> BoundedProcess.run(cmd, ms) }) : LookSource {
    override fun ask(): Boolean? = when (val it = run(listOf("defaults", "read", "-g", "AppleInterfaceStyle"), LinuxLook.CALL_MS)) {
        is ProcessEnd.Exited -> it.code == 0 && it.out.trim().equals("dark", ignoreCase = true)
        else -> null
    }

    override fun hear(changed: () -> Unit) = Unit
}

/**
 * Asks [source] on a thread of its own and tells [tell] what it said, each time it has been asked. One question at a time; what is asked meanwhile is
 * asked once more after that.
 *
 * ⚠ ONE THAT HAS ANSWERED BEFORE AND NOW DOES NOT IS ASKED AGAIN, [MORE] times, [pauseMs] apart. A busy computer says that it has changed and is then too
 * slow to say what to, and nothing else would ask: the window stayed light by night until somebody came back to it.
 */
internal class LookWatch(private val source: LookSource, private val pauseMs: Long = 2_000, private val tell: (Boolean?) -> Unit) {
    private val first = CountDownLatch(1)
    private val wanted = AtomicBoolean(false)
    private val asking = Object()
    private var answered = false

    fun start() {
        thread("huginn-look") {
            ask()
            runCatching { source.hear(::again) }
        }
    }

    /** What the computer is may have changed: when its window is looked at again, or AWT says that its colours have. */
    fun again() {
        if (wanted.compareAndSet(false, true)) thread("huginn-look-again") { ask() }
    }

    /** Waits for the first answer, no longer than [ms]. */
    fun await(ms: Long): Boolean = first.await(ms, TimeUnit.MILLISECONDS)

    private fun ask(more: Int = MORE) {
        val late = synchronized(asking) {
            wanted.set(false)
            val said = runCatching { source.ask() }.getOrNull()
            tell(said)
            first.countDown()
            if (said != null) answered = true
            said == null && answered
        }
        if (late && more > 0) thread("huginn-look-later") { Thread.sleep(pauseMs); ask(more - 1) }
    }

    private fun thread(name: String, what: () -> Unit) = Thread(what, name).apply { isDaemon = true }.start()

    companion object {
        const val MORE = 5
    }
}

internal fun lookSourceHere(os: String = System.getProperty("os.name").orEmpty()): LookSource = when {
    os.startsWith("Windows", ignoreCase = true) -> WindowsLook()
    os.startsWith("Mac", ignoreCase = true) -> MacLook()
    os.contains("linux", ignoreCase = true) -> LinuxLook()
    else -> NoLook
}
