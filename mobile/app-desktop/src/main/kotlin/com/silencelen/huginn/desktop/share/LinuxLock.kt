package com.silencelen.huginn.desktop.share

import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** How one bounded process call ended. */
sealed interface ProcessEnd {
    /** It ran to its end: its exit code, and its standard output (cut at [BoundedProcess.MAX_OUT]). */
    data class Exited(val code: Int, val out: String) : ProcessEnd

    /** The program is not there (ENOENT): asking again cannot change that. */
    data class Missing(val why: String) : ProcessEnd

    /** Still running at the deadline: killed. */
    data object TimedOut : ProcessEnd

    /** Anything else: its output never ended (a child kept it open), or the read broke. */
    data class Failed(val why: String) : ProcessEnd
}

/**
 * A process call with ONE deadline over all of it, the read of its output
 * included. A read made before a bounded wait blocks until the output ends, so
 * a hung program would hold the caller for as long as it liked
 * (LibnotifyNotifier measured 12 s): the output is read on a side thread, under
 * the same deadline. Standard input is closed at once, standard error is
 * discarded, and the program is killed at the deadline.
 */
object BoundedProcess {
    /** What is kept of a program's output: every answer read here is a word. */
    const val MAX_OUT: Int = 4_096

    fun run(cmd: List<String>, timeoutMs: Long, launch: (ProcessBuilder) -> Process = ProcessBuilder::start): ProcessEnd {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        val p = try {
            launch(
                ProcessBuilder(cmd)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .also { it.environment()["LC_ALL"] = "C" },
            )
        } catch (e: IOException) {
            // Only "no such program" (ENOENT) is final. Too many open files, out of memory, EAGAIN
            // are this moment's: the program may be there next time.
            val why = "${cmd.first()}: ${e.message}"
            return if (NOT_FOUND.containsMatchIn(e.message.orEmpty())) ProcessEnd.Missing(why) else ProcessEnd.Failed(why)
        }
        runCatching { p.outputStream.close() }
        val reader = FutureTask { p.inputStream.readNBytes(MAX_OUT).decodeToString() }
        Thread(reader, "huginn-lock-read").apply { isDaemon = true }.start()
        fun leftMs(): Long = ((deadline - System.nanoTime()) / 1_000_000).coerceAtLeast(0)
        try {
            if (!p.waitFor(leftMs(), TimeUnit.MILLISECONDS)) {
                p.destroyForcibly().waitFor(KILL_WAIT_MS, TimeUnit.MILLISECONDS)
                reader.cancel(true)
                return ProcessEnd.TimedOut
            }
            val out = try {
                reader.get(leftMs(), TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                // It ended, yet something it started still holds its output open: nothing to trust.
                // (Only while the reader was already blocked in its read. Had the program ended first,
                // the JDK's reaper drained the pipe and closed it, and the read above returned what the
                // program wrote before it ended. Either way the deadline holds.)
                reader.cancel(true)
                return ProcessEnd.Failed("its output did not end")
            } catch (e: ExecutionException) {
                return ProcessEnd.Failed("its output could not be read: ${e.cause?.message}")
            }
            return ProcessEnd.Exited(p.exitValue(), out)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            p.destroyForcibly()
            reader.cancel(true)
            return ProcessEnd.Failed("interrupted")
        }
    }

    /** After the kill, how long to wait for the program to be gone before returning. */
    private const val KILL_WAIT_MS: Long = 200

    /** The JDK's start failure for a program that is not there: "error=2, No such file or directory". */
    private val NOT_FOUND = Regex("error=2\\b")
}

/**
 * Whether this X11 session is locked, by two sources (docs/design/screen-share.md):
 * - `loginctl show-session <session> -p LockedHint --value` ("yes"/"no": what logind
 *   was told by the screen locker). The session is XDG_SESSION_ID when it is set and
 *   valid; else `self`, then `auto`; else, for an app the desktop started outside the
 *   login session (GNOME 3.38 and later on Xorg runs apps under `systemd --user`
 *   without XDG_SESSION_ID, so `self` has none), the user's graphical session found in
 *   `loginctl list-sessions`, as huginn core does (core/internal/lock/lock.go);
 * - `org.freedesktop.ScreenSaver.GetActive` on the session bus, through gdbus,
 *   else dbus-send (the lockers that never tell logind).
 *
 * Locked when either says so; unlocked when one answers and neither says
 * locked; unknown when neither answers. Each call is bounded by [timeoutMs]
 * ([BoundedProcess]); [LockWatch] runs this off the UI thread, every 2 s at
 * most, and only while a capture runs. A program that is not there is asked
 * ONCE and never again (no error loop); one that fails is asked again at the
 * next probe. With no session bus the screen saver is never asked: a D-Bus
 * client there would try to start a bus of its own.
 */
class LinuxLockProbe(
    env: Map<String, String> = System.getenv(),
    private val run: (List<String>, Long) -> ProcessEnd = { cmd, ms -> BoundedProcess.run(cmd, ms) },
    private val timeoutMs: Long = CALL_MS,
    private val busPresent: Boolean = sessionBus(env),
    private val uid: Int = ownUid(),
) : () -> LockReading {

    /** The session logind is asked about first: XDG_SESSION_ID when valid, else "self". */
    private val firstSession: String = sessionOf(env)
    private val hasEnvSession: Boolean = firstSession != "self"

    /** logind's word on this session. */
    val loginctl: List<String> = hintCmd(firstSession)

    /** True once only the session list found this app's session: `self` and `auto` are then not asked again. */
    @Volatile private var viaList = false

    /** The screen saver's word, through gdbus: "(true,)" or "(false,)". */
    val gdbus: List<String> = listOf("gdbus", "call", "--session", "--dest", SAVER, "--object-path", SAVER_PATH, "--method", "$SAVER.GetActive")

    /** The same, through dbus-send when there is no gdbus: "boolean true" or "boolean false". */
    val dbusSend: List<String> =
        listOf("dbus-send", "--session", "--print-reply=literal", "--reply-timeout=$timeoutMs", "--dest=$SAVER", SAVER_PATH, "$SAVER.GetActive")

    /** The programs found not to be there: never run again. */
    private val missing = ConcurrentHashMap.newKeySet<String>()

    override fun invoke(): LockReading {
        val why = ArrayList<String>(3)
        val hint = logindHint(why)
        if (hint == LockState.LOCKED) return LockReading(LockState.LOCKED)
        val saver = if (busPresent) screenSaver(why) else null.also { why += "no session bus" }
        if (saver == LockState.LOCKED) return LockReading(LockState.LOCKED)
        if (hint == LockState.UNLOCKED || saver == LockState.UNLOCKED) return LockReading(LockState.UNLOCKED)
        return LockReading(LockState.UNKNOWN, why.joinToString("; "))
    }

    private fun hintCmd(session: String) = listOf("loginctl", "--no-pager", "show-session", session, "-p", "LockedHint", "--value")

    private fun hintOf(out: String): LockState? = if (out == "yes") LockState.LOCKED else if (out == "no") LockState.UNLOCKED else null

    /**
     * What logind says. A call that cannot be run, times out or breaks ends it here (asked again at the next
     * probe); only a call that RAN and failed (no such session) goes on to the next way of finding the session.
     */
    private fun logindHint(why: MutableList<String>): LockState? {
        if (hasEnvSession) return ask(loginctl, why, ::hintOf)
        if (!viaList) {
            for (session in listOf("self", "auto")) {
                val r = exec(hintCmd(session), why) ?: return null
                if (r.code == 0) {
                    val s = hintOf(r.out.trim())
                    if (s == null) why += "loginctl said '${r.out.trim().take(40)}'"
                    return s
                }
                why += "loginctl show-session $session exited ${r.code}"
            }
        }
        return graphicalSession(why)
    }

    /**
     * The user's graphical session, from the session list (core's rule): this uid, class user, type x11 or
     * wayland or mir, not remote; active ones first, then online. Any unlocked one means somebody is there;
     * all locked is locked; a session that does not report the hint is unknown.
     */
    private fun graphicalSession(why: MutableList<String>): LockState? {
        val list = exec(listOf("loginctl", "--no-pager", "list-sessions", "--no-legend"), why) ?: return null
        if (list.code != 0) {
            why += "loginctl list-sessions exited ${list.code}"
            return null
        }
        val ids = list.out.lines().mapNotNull { line ->
            val f = line.trim().split(Regex("\\s+"))
            if (f.size >= 3 && f[1].toIntOrNull() == uid && SESSION_ID.matches(f[0])) f[0] else null
        }.distinct()
        val tiers = HashMap<String, MutableList<String>>() // state -> LockedHint ("" = not reported)
        for (id in ids) {
            val cmd = listOf("loginctl", "--no-pager", "show-session", id, "-p", "Type", "-p", "Class", "-p", "State", "-p", "Remote", "-p", "LockedHint")
            val r = exec(cmd, why) ?: return null
            if (r.code != 0) continue
            val kv = r.out.lines().mapNotNull { l -> l.trim().split("=", limit = 2).takeIf { it.size == 2 } }.associate { it[0] to it[1].trim().lowercase() }
            if (kv["Class"] != "user" || kv["Type"] !in GRAPHICAL || kv["Remote"] == "yes") continue
            tiers.getOrPut(kv["State"].orEmpty()) { ArrayList() } += kv["LockedHint"].orEmpty()
        }
        for (state in listOf("active", "online")) {
            val hints = tiers[state] ?: continue
            viaList = true
            return when {
                "no" in hints -> LockState.UNLOCKED
                "yes" in hints -> LockState.LOCKED
                else -> null.also { why += "the graphical session did not report LockedHint" }
            }
        }
        why += "no graphical session for this user"
        return null
    }

    /** gdbus when it is there (its answer, or none, stands); dbus-send only when it is not. */
    private fun screenSaver(why: MutableList<String>): LockState? {
        val g = gdbus.first()
        if (g !in missing) {
            val s = ask(gdbus, why) { out -> if (out == "(true,)") LockState.LOCKED else if (out == "(false,)") LockState.UNLOCKED else null }
            if (g !in missing) return s
        }
        return ask(dbusSend, why) { out ->
            if (out == "boolean true") LockState.LOCKED else if (out == "boolean false") LockState.UNLOCKED else null
        }
    }

    /** One program's answer (its trimmed output read by [answer]), or null with the reason added to [why]. */
    private fun ask(cmd: List<String>, why: MutableList<String>, answer: (String) -> LockState?): LockState? {
        val r = exec(cmd, why) ?: return null
        val out = r.out.trim()
        val s = if (r.code == 0) answer(out) else null
        if (s == null) why += if (r.code != 0) "${cmd.first()} exited ${r.code}" else "${cmd.first()} said '${out.take(40)}'"
        return s
    }

    /** The call, when it ran to its end; null (the reason added to [why]) when it did not or the program is not there. */
    private fun exec(cmd: List<String>, why: MutableList<String>): ProcessEnd.Exited? {
        val name = cmd.first()
        if (name in missing) {
            why += "no $name"
            return null
        }
        return when (val r = run(cmd, timeoutMs)) {
            is ProcessEnd.Exited -> r
            is ProcessEnd.Missing -> {
                missing += name
                why += "no $name"
                null
            }
            ProcessEnd.TimedOut -> {
                why += "$name timed out"
                null
            }
            is ProcessEnd.Failed -> {
                why += "$name: ${r.why}"
                null
            }
        }
    }

    companion object {
        /** Each process call's bound. */
        const val CALL_MS: Long = 1_000

        private const val SAVER = "org.freedesktop.ScreenSaver"
        private const val SAVER_PATH = "/org/freedesktop/ScreenSaver"

        /** logind session ids are short and alphanumeric; anything else (a leading '-' would be an option) is "self". */
        private val SESSION_ID = Regex("[A-Za-z0-9]{1,64}")

        private val GRAPHICAL = setOf("x11", "wayland", "mir")

        /** This process's uid, from the owner of /proc/self; -1 when it cannot be read (no session then matches). */
        fun ownUid(): Int = runCatching { java.nio.file.Files.getAttribute(java.nio.file.Path.of("/proc/self"), "unix:uid") as Int }.getOrDefault(-1)

        fun sessionOf(env: Map<String, String>): String = env["XDG_SESSION_ID"]?.takeIf { SESSION_ID.matches(it) } ?: "self"

        /** A session bus to ask: its address is set, or its socket is in the runtime dir. */
        fun sessionBus(env: Map<String, String>): Boolean =
            !env["DBUS_SESSION_BUS_ADDRESS"].isNullOrBlank() ||
                env["XDG_RUNTIME_DIR"]?.takeIf { it.isNotBlank() }?.let { runCatching { File(it, "bus").exists() }.getOrDefault(false) } == true
    }
}
