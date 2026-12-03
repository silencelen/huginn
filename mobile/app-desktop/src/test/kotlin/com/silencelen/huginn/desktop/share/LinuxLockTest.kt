package com.silencelen.huginn.desktop.share

import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Linux X11 (M6): `loginctl show-session <id> -p LockedHint --value`, and
 * `org.freedesktop.ScreenSaver.GetActive` on the session bus (gdbus, else
 * dbus-send). Locked when either says so; unknown when neither answers. Every
 * call is bounded; a program that is not there is asked once, never again.
 */
class LinuxLockTest {

    /** The programs this computer has, each answering as the test says; every call recorded. */
    private class Programs(val answers: MutableMap<String, () -> ProcessEnd>) {
        val calls: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
        val timeouts: MutableList<Long> = Collections.synchronizedList(mutableListOf())

        fun run(cmd: List<String>, timeoutMs: Long): ProcessEnd {
            calls += cmd
            timeouts += timeoutMs
            return answers[cmd.first()]?.invoke() ?: ProcessEnd.Missing("${cmd.first()}: not found")
        }

        fun count(program: String) = calls.count { it.first() == program }
    }

    private val env = mapOf("XDG_SESSION_ID" to "c2", "DBUS_SESSION_BUS_ADDRESS" to "unix:path=/run/user/1000/bus")

    private fun out(s: String): () -> ProcessEnd = { ProcessEnd.Exited(0, s) }

    private fun progs(vararg p: Pair<String, () -> ProcessEnd>): MutableMap<String, () -> ProcessEnd> = mutableMapOf(*p)

    private fun probe(p: Programs, env: Map<String, String> = this.env) = LinuxLockProbe(env = env, run = p::run)

    @Test
    fun `loginctl asks this session's LockedHint, by XDG_SESSION_ID, else self`() {
        val p = Programs(progs("loginctl" to out("no\n"), "gdbus" to out("(false,)\n")))
        probe(p)()
        val asked = p.calls.first { it.first() == "loginctl" }
        assertEquals(listOf("show-session", "c2", "-p", "LockedHint", "--value"), asked.filter { it != "--no-pager" }.drop(1))

        val q = Programs(progs("loginctl" to out("no\n")))
        probe(q, env = mapOf("DBUS_SESSION_BUS_ADDRESS" to "unix:path=/run/user/1000/bus"))()
        assertTrue("self" in q.calls.first { it.first() == "loginctl" }, "no XDG_SESSION_ID: not asked for self: ${q.calls}")
    }

    @Test
    fun `a session id that is not one is never passed on`() {
        for (bad in listOf("", "  ", "c2 --help", "-p", "../x", "a;b", "x".repeat(200))) {
            val p = Programs(progs("loginctl" to out("no\n")))
            probe(p, env = mapOf("XDG_SESSION_ID" to bad))()
            val asked = p.calls.first { it.first() == "loginctl" }
            // The session is the word after show-session ("-p" itself is loginctl's own option, later on).
            assertEquals("self", asked[asked.indexOf("show-session") + 1], "'$bad' was passed to loginctl: $asked")
            assertEquals(1, asked.count { it == "-p" }, "'$bad' added an option: $asked")
        }
    }

    @Test
    fun `the screensaver asks GetActive on the session bus`() {
        val p = Programs(progs("loginctl" to out("no\n"), "gdbus" to out("(false,)\n")))
        probe(p)()
        val g = p.calls.first { it.first() == "gdbus" }
        assertTrue("--session" in g && "org.freedesktop.ScreenSaver" in g && "/org/freedesktop/ScreenSaver" in g, "$g")
        assertTrue("org.freedesktop.ScreenSaver.GetActive" in g, "$g")
    }

    @Test
    fun `loginctl saying yes is locked, without asking the screensaver`() {
        val p = Programs(progs("loginctl" to out("yes\n"), "gdbus" to out("(false,)\n")))
        assertEquals(LockState.LOCKED, probe(p)().state)
        assertEquals(0, p.count("gdbus"), "the screensaver was asked although loginctl said locked")
    }

    @Test
    fun `the screensaver saying active is locked although loginctl says no`() {
        val p = Programs(progs("loginctl" to out("no\n"), "gdbus" to out("(true,)\n")))
        assertEquals(LockState.LOCKED, probe(p)().state)
    }

    @Test
    fun `both saying no is unlocked`() {
        val p = Programs(progs("loginctl" to out("no\n"), "gdbus" to out("(false,)\n")))
        assertEquals(LockState.UNLOCKED, probe(p)().state)
    }

    @Test
    fun `one answer is enough when the other cannot give one`() {
        val cases = listOf(
            progs("gdbus" to out("(false,)\n")) to LockState.UNLOCKED, // no loginctl at all
            progs("loginctl" to { ProcessEnd.TimedOut }, "gdbus" to out("(false,)\n")) to LockState.UNLOCKED,
            progs("loginctl" to { ProcessEnd.Exited(1, "Could not get properties") }, "gdbus" to out("(true,)\n")) to LockState.LOCKED,
            progs("loginctl" to out("no\n"), "gdbus" to { ProcessEnd.Exited(1, "Error: GDBus.Error:org.freedesktop.DBus.Error.ServiceUnknown") }) to LockState.UNLOCKED,
            progs("loginctl" to out("no\n")) to LockState.UNLOCKED, // no gdbus, no dbus-send
        )
        for ((programs, want) in cases) {
            assertEquals(want, probe(Programs(programs))().state, "${programs.keys}")
        }
    }

    @Test
    fun `neither answering is unknown, never a guess`() {
        val cases = listOf(
            progs(),
            progs("loginctl" to { ProcessEnd.TimedOut }, "gdbus" to { ProcessEnd.TimedOut }),
            progs("loginctl" to { ProcessEnd.Exited(1, "") }, "gdbus" to { ProcessEnd.Exited(1, "") }),
            progs("loginctl" to out(""), "gdbus" to out("")),
            progs("loginctl" to out("maybe\n"), "gdbus" to out("(\"yes\",)\n")),
            progs("loginctl" to out("yes yes\n"), "gdbus" to out("(true, false)\n")),
            progs("loginctl" to { ProcessEnd.Failed("pipe") }, "gdbus" to { ProcessEnd.Failed("pipe") }),
            // An answer with a failing exit code is not an answer.
            progs("loginctl" to { ProcessEnd.Exited(1, "yes\n") }, "gdbus" to { ProcessEnd.Exited(1, "(true,)\n") }),
        )
        for (programs in cases) {
            val r = probe(Programs(programs))()
            assertEquals(LockState.UNKNOWN, r.state, "${programs.keys}: $r")
            assertTrue(r.why.isNotBlank(), "an unknown says why: $r")
        }
    }

    @Test
    fun `no gdbus - dbus-send asks the screensaver instead`() {
        val p = Programs(progs("loginctl" to out("no\n"), "dbus-send" to out("   boolean true\n")))
        assertEquals(LockState.LOCKED, probe(p)().state)
        val d = p.calls.first { it.first() == "dbus-send" }
        assertTrue("--session" in d && "org.freedesktop.ScreenSaver.GetActive" in d, "$d")
        p.answers["dbus-send"] = out("   boolean false\n")
        assertEquals(LockState.UNLOCKED, probe(p)().state)
    }

    /** "A missing loginctl/gdbus is unknown, not an error loop": a program that is not there is asked ONCE. */
    @Test
    fun `a program that is not there is asked once, never again`() {
        val p = Programs(progs())
        val probe = probe(p)
        repeat(30) { assertEquals(LockState.UNKNOWN, probe().state) }
        assertEquals(1, p.count("loginctl"), "${p.calls}")
        assertEquals(1, p.count("gdbus"), "${p.calls}")
        assertEquals(1, p.count("dbus-send"), "${p.calls}")
    }

    @Test
    fun `a program that fails is asked again on the next probe`() {
        val p = Programs(progs("loginctl" to { ProcessEnd.TimedOut }, "gdbus" to { ProcessEnd.Exited(1, "") }))
        val probe = probe(p)
        repeat(3) { probe() }
        assertEquals(3, p.count("loginctl"))
        assertEquals(3, p.count("gdbus"))
    }

    /** With no session bus, a D-Bus client would try to autolaunch one: never asked then. */
    @Test
    fun `no session bus - the screensaver is never asked`() {
        val p = Programs(progs("loginctl" to out("no\n"), "gdbus" to out("(true,)\n"), "dbus-send" to out("   boolean true\n")))
        val r = LinuxLockProbe(env = mapOf("XDG_SESSION_ID" to "c2"), run = p::run, busPresent = false)()
        assertEquals(LockState.UNLOCKED, r.state)
        assertEquals(0, p.count("gdbus") + p.count("dbus-send"), "${p.calls}")
    }

    @Test
    fun `every call is bounded by the short timeout`() {
        val p = Programs(progs("loginctl" to out("no\n"), "gdbus" to out("(false,)\n")))
        probe(p)()
        assertTrue(p.timeouts.isNotEmpty())
        assertTrue(p.timeouts.all { it in 1..LinuxLockProbe.CALL_MS }, "${p.timeouts}")
        assertTrue(LinuxLockProbe.CALL_MS <= 1_000, "the call timeout is not short: ${LinuxLockProbe.CALL_MS}")
    }

    @Test
    fun `the session bus is there when its address is set or its socket exists`() {
        assertTrue(LinuxLockProbe.sessionBus(mapOf("DBUS_SESSION_BUS_ADDRESS" to "unix:path=/run/user/1000/bus")))
        assertFalse(LinuxLockProbe.sessionBus(emptyMap()))
        val dir = kotlin.io.path.createTempDirectory("lock-bus").toFile()
        try {
            assertFalse(LinuxLockProbe.sessionBus(mapOf("XDG_RUNTIME_DIR" to dir.path)))
            java.io.File(dir, "bus").writeText("")
            assertTrue(LinuxLockProbe.sessionBus(mapOf("XDG_RUNTIME_DIR" to dir.path)))
        } finally {
            dir.deleteRecursively()
        }
    }
}
