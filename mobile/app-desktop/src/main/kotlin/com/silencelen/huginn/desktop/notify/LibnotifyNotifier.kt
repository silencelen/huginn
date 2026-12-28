package com.silencelen.huginn.desktop.notify

import java.util.concurrent.TimeUnit

/**
 * Linux desktop notifications through libnotify's `notify-send`, which is what
 * every Linux desktop already routes its own alerts through.
 *
 * Chosen over the AWT balloon on Linux for one reason that matters: it can TAKE A
 * NOTIFICATION DOWN. `notify-send --print-id` hands back the daemon's id and
 * `org.freedesktop.Notifications.CloseNotification` closes it, so a question
 * answered in tmux stops nagging from the shade — the withdraw rule the router is
 * built around is real here and fictional on the AWT path.
 *
 * What it does NOT get:
 *
 * - **No buttons.** `notify-send --action` needs `--wait`, which parks a process
 *   per live notification for as long as it is on screen, and the reply arrives
 *   on stdout of that process. That is a real design, and it is not this one: it
 *   is unverifiable from this dev box (no notification daemon here), and an
 *   unverified process-per-notification path in the always-on layer is a worse
 *   trade than a toast the reader clicks through to the app.
 * - **No click routing**, for the same reason.
 *
 * Availability is probed once, not assumed: a headless box, a container, or a
 * session with no notification daemon all have to fall through to the next
 * backend rather than swallow every alert.
 */
class LibnotifyNotifier internal constructor(
    private val canClose: Boolean,
    /**
     * Absolute path of the brand raven (BRAND.md section 7: "the brand raven as
     * the libnotify icon on Linux"), or null to fall back to the stock
     * dialog-warning / dialog-information names. Injected so a test pins it;
     * declared BEFORE [send] so the tests' trailing-lambda calls still bind there.
     */
    private val ravenIcon: String? = ravenIconPath(),
    /** How a command is actually run. Injected so the failure path is testable. */
    private val send: (List<String>, Long) -> String? = { cmd, ms -> runQuiet(cmd, ms) },
) : Notifier {

    override val name: String = if (canClose) "libnotify" else "libnotify(no-close)"

    override val supportsWithdraw: Boolean get() = canClose

    override val healthy: Boolean get() = !failed

    /**
     * Set the first time a post fails, exactly as [WindowsToastNotifier] does.
     *
     * ⚠ THIS CLASS PROBED THE BINARY AND CALLED IT A ROUTE. `createOrNull`
     * checks for `notify-send` on PATH and a DISPLAY/WAYLAND_DISPLAY, neither of
     * which says anything about a notification daemon being on the session bus —
     * and on a desk where nothing answers it, every post failed silently while
     * `healthy` (which was never overridden) stayed true forever. AppStore kept
     * stamping `X-Huginn-Notify: 1`, the daemon counted this desktop as a live
     * delivery route, and each "needs you" was lost on screen AND held back from
     * the Telegram fallback. A held alert consumes the transition edge, so that
     * is one permanent loss per event.
     */
    @Volatile
    var failed: Boolean = false
        private set

    /** key → the daemon's notification id, so a replace or a close can find it. */
    private val live = HashMap<String, Long>()

    override fun post(request: NotifyRequest) {
        val cmd = ArrayList<String>()
        cmd += NOTIFY_SEND
        cmd += "--app-name=Huginn"
        cmd += "--print-id"
        // Replacing rather than stacking: a session whose question changes should
        // update its notification in place, not leave a queue of stale ones the
        // reader has to dismiss individually.
        synchronized(live) { live[request.key] }?.let { cmd += "--replace-id=$it" }
        if (request.urgent) {
            // critical is what makes a "needs you" persist rather than time out —
            // the question does not go away on a timer, so neither should the
            // notification. Most daemons also play a sound for it.
            cmd += "--urgency=critical"
            cmd += "--expire-time=0"
            cmd += "--icon=${ravenIcon ?: "dialog-warning"}"
            cmd += if (request.quiet) "--hint=string:suppress-sound:true" else "--hint=string:sound-name:message-new-instant"
        } else {
            cmd += "--urgency=low"
            cmd += "--expire-time=8000"
            cmd += "--icon=${ravenIcon ?: "dialog-information"}"
            cmd += "--hint=string:suppress-sound:true"
        }
        // "--" so a title that starts with a dash is a title and not a flag.
        cmd += "--"
        cmd += request.title.take(120)
        cmd += asItIs(request.body.take(400))

        // null means it could not be run, timed out, or exited non-zero — the
        // three ways this path is broken. A zero exit whose stdout does not parse
        // is NOT a failure: --print-id is a convenience, and the notification was
        // still shown.
        val out = send(cmd, TIMEOUT_MS)
        if (out == null) {
            failed = true
            return
        }
        out.trim().toLongOrNull()?.let { id -> synchronized(live) { live[request.key] = id } }
    }

    override fun withdraw(key: String) {
        val id = synchronized(live) { live.remove(key) } ?: return
        if (!canClose) return
        send(
            listOf(
                GDBUS, "call", "--session",
                "--dest", "org.freedesktop.Notifications",
                "--object-path", "/org/freedesktop/Notifications",
                "--method", "org.freedesktop.Notifications.CloseNotification",
                id.toString(),
            ),
            TIMEOUT_MS,
        )
    }

    companion object {
        /**
         * [body] so that it is shown letter by letter: a command may have `&&`, `<` or `\n` in it. notify-send
         * takes a backslash for the beginning of something else, and what draws the notification takes the
         * rest for markup.
         */
        internal fun asItIs(body: String): String = body.replace("\\", "\\\\").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        private const val NOTIFY_SEND = "notify-send"
        private const val GDBUS = "gdbus"
        private const val TIMEOUT_MS = 4_000L

        /** The file name in the packaged app-resources dir; see app-desktop/build.gradle.kts. */
        internal const val RAVEN_ICON = "raven-notify.png"

        /**
         * The raven PNG (96 px, rendered from assets/brand/raven-inverse.svg into
         * app-desktop/packaging/) as the installed app ships it: Compose's
         * `appResourcesRootDir` puts it in the directory the launcher names in
         * `compose.application.resources.dir`, which `run` sets too. Null when the
         * property or the file is missing (a bare jar, a test), which keeps the
         * stock icon rather than handing notify-send a path that does not exist.
         */
        internal fun ravenIconPath(): String? = runCatching {
            System.getProperty("compose.application.resources.dir")
                ?.let { java.io.File(it, RAVEN_ICON) }
                ?.takeIf { it.isFile }
                ?.absolutePath
        }.getOrNull()

        /**
         * Null when this desktop cannot be reached this way — no `notify-send`, no
         * DISPLAY/WAYLAND_DISPLAY, or the binary is there but refuses to talk to a
         * bus that is not.
         */
        fun createOrNull(): LibnotifyNotifier? {
            if (!System.getProperty("os.name").orEmpty().lowercase().contains("linux")) return null
            if (System.getenv("DISPLAY").isNullOrBlank() &&
                System.getenv("WAYLAND_DISPLAY").isNullOrBlank()
            ) return null
            if (!onPath(NOTIFY_SEND)) return null
            return LibnotifyNotifier(canClose = onPath(GDBUS))
        }

        private fun onPath(binary: String): Boolean =
            runQuiet(listOf("sh", "-c", "command -v ${shellQuote(binary)}"), 2_000L) != null

        private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

        /**
         * Runs a command and returns its stdout, or null if it could not be run,
         * timed out, or exited non-zero. Everything here is best-effort: a
         * notification that fails must never be able to take the app with it.
         */
        internal fun runQuiet(cmd: List<String>, timeoutMs: Long): String? = runCatching {
            val p = ProcessBuilder(cmd)
                .redirectErrorStream(false)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            p.outputStream.close()
            // ⚠ THE READ IS PART OF THE DEADLINE. `readBytes()` blocks until the
            // child's stdout reaches EOF, so it ran BEFORE the bounded `waitFor`
            // and the timeout could never be reached — a hung notify-send cost 12
            // seconds per post, measured, on the notification path of a live app.
            // Reading on a side thread puts the same one deadline over both
            // halves.
            val deadline = System.nanoTime() + timeoutMs * 1_000_000
            val reader = java.util.concurrent.FutureTask { p.inputStream.readBytes().decodeToString() }
            Thread(reader, "libnotify-read").apply { isDaemon = true }.start()
            fun leftMs(): Long = ((deadline - System.nanoTime()) / 1_000_000).coerceAtLeast(0)
            if (!p.waitFor(leftMs(), TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                reader.cancel(true)
                return null
            }
            val out = runCatching { reader.get(leftMs(), TimeUnit.MILLISECONDS) }.getOrElse {
                // The process ended but something still holds the pipe open — an
                // inherited descriptor in a grandchild. Nothing to trust here.
                reader.cancel(true)
                return null
            }
            if (p.exitValue() != 0) null else out
        }.getOrNull()
    }
}
