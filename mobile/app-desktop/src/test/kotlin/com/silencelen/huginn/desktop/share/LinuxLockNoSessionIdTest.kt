package com.silencelen.huginn.desktop.share

import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An app with no XDG_SESSION_ID: `loginctl show-session self` names the session
 * the CALLING process belongs to. A systemd-managed desktop (GNOME 3.38 and later
 * on Xorg) runs its shell as a `systemd --user` service and starts apps in scopes
 * under the user manager, outside the login session, and gnome-session drops
 * XDG_SESSION_ID from the activation environment. Such an app has no
 * XDG_SESSION_ID and no "self" (systemd: "Caller does not belong to any known
 * session"). GNOME's org.freedesktop.ScreenSaver is gsd-screensaver-proxy, which
 * answers Inhibit/UnInhibit only: GetActive fails. So the probe must find the
 * user's graphical session itself, as huginn core's probe does
 * (core/internal/lock/lock.go): `auto` where this systemd has it, else the user's
 * active x11/wayland session in `loginctl list-sessions`.
 */
class LinuxLockNoSessionIdTest {

    private val calls: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())

    private val env = mapOf("DBUS_SESSION_BUS_ADDRESS" to "unix:path=/run/user/1000/bus", "XDG_RUNTIME_DIR" to "/run/user/1000")

    private fun session(cmd: List<String>) = cmd[cmd.indexOf("show-session") + 1]

    /** A desktop as systemd answers it: "self" fails; [auto] says whether `auto` works; the list holds [sessions]. */
    private fun desktop(
        auto: Boolean,
        sessions: String = "2 1000 user seat0 tty2\n",
        props: Map<String, String> = mapOf("2" to "Type=x11\nClass=user\nState=active\nRemote=no\nLockedHint=yes\n"),
        hint: String = "yes\n",
    ): (List<String>, Long) -> ProcessEnd = { cmd, _ ->
        calls += cmd
        when (cmd.first()) {
            "loginctl" -> when {
                "list-sessions" in cmd -> ProcessEnd.Exited(0, sessions)
                "show-session" in cmd && session(cmd) == "self" -> ProcessEnd.Exited(1, "")
                "show-session" in cmd && session(cmd) == "auto" -> if (auto) ProcessEnd.Exited(0, hint) else ProcessEnd.Exited(1, "")
                "show-session" in cmd -> props[session(cmd)]?.let { ProcessEnd.Exited(0, it) } ?: ProcessEnd.Exited(1, "")
                else -> ProcessEnd.Exited(1, "")
            }
            // gsd-screensaver-proxy: GetActive is NotSupported.
            "gdbus", "dbus-send" -> ProcessEnd.Exited(1, "")
            else -> ProcessEnd.Missing("${cmd.first()}: not found")
        }
    }

    private fun probe(run: (List<String>, Long) -> ProcessEnd) = LinuxLockProbe(env = env, run = run, uid = 1000)

    @Test
    fun `no session id - the session logind finds for the user by auto is read`() {
        val r = probe(desktop(auto = true))()
        assertEquals(LockState.LOCKED, r.state, "the probe read ${r.state} (${r.why}); it asked only $calls")
        assertTrue(calls.any { it.first() == "loginctl" && "show-session" in it && session(it) == "auto" }, "$calls")
        assertEquals(0, calls.count { "list-sessions" in it }, "the list was read although auto answered: $calls")
    }

    @Test
    fun `no session id and no auto - the user's graphical session is found in the list`() {
        val r = probe(desktop(auto = false))()
        assertEquals(LockState.LOCKED, r.state, "the probe read ${r.state} (${r.why}); it asked only $calls")
        assertTrue(calls.any { "show-session" in it && session(it) == "2" }, "session 2 was never read: $calls")
    }

    @Test
    fun `the list is used only for this user's graphical, local, user-class sessions`() {
        val sessions = "1 1001 other seat0 tty1\n2 1000 user seat0 tty2\n3 1000 user - pts/0\n4 1000 user seat0 -\n5 1000 user seat0 tty3\n"
        val props = mapOf(
            "2" to "Type=tty\nClass=user\nState=active\nRemote=no\nLockedHint=no\n", // a text console: not it
            "3" to "Type=x11\nClass=user\nState=active\nRemote=yes\nLockedHint=no\n", // remote: not it
            "4" to "Type=x11\nClass=greeter\nState=active\nRemote=no\nLockedHint=no\n", // greeter: not it
            "5" to "Type=wayland\nClass=user\nState=active\nRemote=no\nLockedHint=yes\n",
        )
        val r = probe(desktop(auto = false, sessions = sessions, props = props))()
        assertEquals(LockState.LOCKED, r.state, "${r.why}; $calls")
        assertTrue(calls.none { "show-session" in it && session(it) == "1" }, "another user's session was read: $calls")
    }

    @Test
    fun `an unlocked graphical session is unlocked`() {
        val props = mapOf("2" to "Type=x11\nClass=user\nState=active\nRemote=no\nLockedHint=no\n")
        assertEquals(LockState.UNLOCKED, probe(desktop(auto = false, props = props))().state)
    }

    @Test
    fun `no graphical session, or one that does not report the hint, is unknown`() {
        val none = probe(desktop(auto = false, sessions = "1 1001 other seat0 tty1\n"))()
        assertEquals(LockState.UNKNOWN, none.state, none.why)
        val silent = mapOf("2" to "Type=x11\nClass=user\nState=active\nRemote=no\nLockedHint=\n")
        val r = probe(desktop(auto = false, props = silent))()
        assertEquals(LockState.UNKNOWN, r.state, r.why)
        assertTrue(r.why.isNotBlank())
    }

    @Test
    fun `a timeout on self ends the probe without trying the rest, to be asked again`() {
        var n = 0
        val p = probe { cmd, _ -> if (cmd.first() == "loginctl") { n++; ProcessEnd.TimedOut } else ProcessEnd.Missing("x") }
        assertEquals(LockState.UNKNOWN, p().state)
        assertEquals(1, n, "a timed-out call was followed by more loginctl calls")
    }
}
