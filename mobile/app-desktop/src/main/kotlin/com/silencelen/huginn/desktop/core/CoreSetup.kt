package com.silencelen.huginn.desktop.core

import com.silencelen.huginn.desktop.update.BuildInfo
import com.silencelen.huginn.update.Semver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

/**
 * Getting `huginn core` onto this machine from the app (D9: a GUI install always
 * brings its core).
 *
 * Two steps, and only the second is a decision the person makes:
 *  1. [ensureInstalled] — copy the core that SHIPS INSIDE this app into the
 *     per-user layout (the core's own `self-install`; no admin, no prompt). The
 *     app does this by itself at launch, because a GUI without its core is the
 *     state this whole design exists to make impossible.
 *  2. [installService] — "Set up huginn core": start it at boot, as this user,
 *     with nobody signed in. On Windows that registers a scheduled task, which
 *     needs ONE UAC prompt; on Linux it is a systemd user unit + linger.
 *
 * The paths MUST match core/internal/install (Layout.Binary()).
 */
internal object CoreSetup {
    private val windows = (System.getProperty("os.name") ?: "").startsWith("Windows")

    /** The installed core, or null. */
    fun installedBinary(): Path? {
        val p = if (windows) {
            System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let { Path.of(it, "huginn", "bin", "huginn.exe") }
        } else {
            Path.of(System.getProperty("user.home"), ".local", "bin", "huginn")
        }
        return p?.takeIf { Files.isRegularFile(it) }
    }

    /**
     * The core that shipped inside this app: Linux packages carry it in the
     * Compose app-resources directory, the Windows installer in `<app>\core\`.
     * Null for a from-source run.
     */
    fun bundledBinary(): Path? {
        val candidates = buildList {
            System.getProperty("compose.application.resources.dir")?.let { add(Path.of(it, if (windows) "huginn.exe" else "huginn")) }
            System.getProperty("jpackage.app-path")?.let { add(Path.of(it).parent.resolve("core").resolve(if (windows) "huginn.exe" else "huginn")) }
        }
        return candidates.firstOrNull { Files.isRegularFile(it) }
    }

    data class Ran(val exit: Int, val output: String)

    private fun run(cmd: List<String>, timeoutS: Long = 120): Ran {
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        // The core installs under $HOME; this side looks under user.home. They
        // are the same in practice — said explicitly so they can never disagree.
        if (!windows) pb.environment()["HOME"] = System.getProperty("user.home")
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(timeoutS, TimeUnit.SECONDS)) { p.destroyForcibly(); return Ran(-1, out + "\n(timed out)") }
        return Ran(p.exitValue(), out.trim())
    }

    /**
     * Settings' "Tray icon" switch, turned on: `huginn core tray show` starts
     * the core's icon now, detached, and returns.
     */
    suspend fun showTray(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val bin = installedBinary() ?: error("huginn core is not installed")
            val r = run(listOf(bin.toString(), "core", "tray", "show"), timeoutS = 30)
            check(r.exit == 0) { r.output.lines().lastOrNull { it.isNotBlank() } ?: "could not start the tray icon (exit ${r.exit})" }
        }
    }

    /** The version an installed core reports (`huginn version`), or null. */
    fun installedVersion(bin: Path): String? =
        runCatching { VERSION_LINE.find(run(listOf(bin.toString(), "version"), timeoutS = 15).output)?.groupValues?.get(1) }.getOrNull()

    private val VERSION_LINE = Regex("^\\(o> huginn (\\S+) ", RegexOption.MULTILINE)

    /**
     * Whether the bundled core (this app's own version: lockstep, D10) should
     * replace an installed core reporting [have]. Unreadable keeps what is there.
     */
    fun bundledIsNewer(have: String?, bundled: String = BuildInfo.VERSION): Boolean =
        have != null && Semver.isNewer(bundled, have)

    /**
     * The installed core, installing the bundled one first when there is none
     * or the bundled one is newer: an app update brings its core, and the
     * core's self-install restarts the running core onto it and starts the tray.
     *
     * ⚠ RUN FROM A TEMP COPY, not in place: the Linux packager does not keep the
     * executable bit on app-resources (measured: 0644 inside the app image), and
     * a file in an app bundle is the wrong thing to make executable anyway.
     */
    suspend fun ensureInstalled(onInstalling: (String) -> Unit = {}): Result<Path> = oneAtATime.withLock { withContext(Dispatchers.IO) {
        runCatching {
            val found = bundledBinary()
            installedBinary()?.let { inst ->
                if (found == null || !bundledIsNewer(installedVersion(inst))) return@runCatching inst
            }
            val bundled = found ?: error("this build carries no huginn core — install it with `huginn core install`")
            // Said BEFORE the self-install, which restarts a running core and waits
            // for it: the window shows "Finishing the update" for that time rather
            // than an unexplained "Connecting…" (2026-10-31).
            onInstalling(BuildInfo.VERSION)
            val tmp = Files.createTempFile("huginn-core-", if (windows) ".exe" else "")
            try {
                Files.copy(bundled, tmp, StandardCopyOption.REPLACE_EXISTING)
                tmp.toFile().setExecutable(true, true)
                val r = run(listOf(tmp.toString(), "core", "self-install"))
                check(r.exit == 0) { "self-install failed: ${r.output.takeLast(300)}" }
            } finally {
                Files.deleteIfExists(tmp)
            }
            installedBinary() ?: error("self-install reported success but no core is at the install path")
        }
    } }

    /** The app puts its core in place at start, and Connect may ask for the same meanwhile. */
    private val oneAtATime = Mutex()

    /** What [bringUp] does to this computer, so that its order can be tested without one. */
    class Steps(
        val status: suspend () -> CoreStatus?,
        val putInPlace: suspend () -> Result<*>,
        val serviceInstalled: () -> Boolean,
        /** Sets the core up to start with the computer, which starts it, too. Null where that needs a prompt the person did not ask for. */
        val setUpService: (suspend () -> Result<*>)?,
        val start: suspend () -> Result<*>,
    )

    /** Whether Connect would set the core up to start with this computer: the person is told before, and can say no ([AT_BOOT]). */
    fun wouldSetUpService(): Boolean = !windows && !serviceInstalled()

    const val AT_BOOT_TITLE: String = "Start huginn core with this computer"

    /** All that `huginn core install` does, before it does it, and the way back. */
    const val AT_BOOT: String =
        "On: Connect also sets up a background service that starts with this computer, signed in or not, with a tray icon; huginn " +
        "core uninstall takes both away. Off: it starts when you open Huginn."

    /** @param atBoot whether it may be set up to start with the computer. */
    fun steps(core: CoreClient, atBoot: Boolean = true) = Steps(
        status = { runCatching { core.status() }.getOrNull() },
        putInPlace = { ensureInstalled() },
        serviceInstalled = ::serviceInstalled,
        setUpService = if (windows || !atBoot) null else ({ installService() }),
        start = ::startService,
    )

    /**
     * A core that answers, whatever this computer has of it: not in place, in place and not set up, or not running.
     *
     * ⚠ THE PACKAGE ALONE BRINGS A CORE AND NO SERVICE. Connect only ever started one, waited 30 s for it, and named a command that
     * failed as well: from a fresh .deb nobody got past setup's second step without the install script.
     *
     * Its failure is a sentence that says why, as soon as that is known.
     */
    suspend fun bringUp(s: Steps, waitMs: Long = 20_000, pollMs: Long = 500): Result<CoreStatus> = runCatching {
        s.status()?.let { return@runCatching it }
        s.putInPlace().onFailure { error("huginn core could not be put in place: ${it.message}") }
        s.status()?.let { return@runCatching it }
        // No user services here is no reason to stop: then it is started without one, below.
        if (s.setUpService != null && !s.serviceInstalled() && s.setUpService.invoke().isSuccess) {
            until(s, waitMs, pollMs)?.let { return@runCatching it }
        }
        s.start().onFailure { error("huginn core did not start: ${it.message}") }
        until(s, waitMs, pollMs) ?: error("huginn core was started and does not answer. Restart this computer, then press Connect again.")
    }

    private suspend fun until(s: Steps, waitMs: Long, pollMs: Long): CoreStatus? = withTimeoutOrNull(waitMs) {
        while (true) {
            s.status()?.let { return@withTimeoutOrNull it }
            delay(pollMs)
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    /**
     * The core's boot service is registered for this user (the path and the
     * task name are core/internal/service's: UnitPath() and TaskName).
     */
    fun serviceInstalled(): Boolean = if (windows) {
        runCatching { run(listOf("schtasks", "/Query", "/TN", "Huginn Core"), timeoutS = 15).exit == 0 }.getOrDefault(false)
    } else {
        Files.isRegularFile(unit())
    }

    private fun unit(): Path = Path.of(
        System.getenv("XDG_CONFIG_HOME")?.takeIf { it.startsWith("/") } ?: (System.getProperty("user.home") + "/.config"),
        "systemd", "user", "huginn-core.service",
    )

    /** What a start does about a core that does not answer. */
    fun absent() = CoreBoot.Absent(
        comesBack = { if (windows) serviceInstalled() else Files.exists(unit().resolveSibling("default.target.wants").resolve(unit().fileName), LinkOption.NOFOLLOW_LINKS) },
        hasServed = { hasServed(CorePaths.config()) },
        start = ::startService,
    )

    /**
     * Whether the core that [config] (core.json) belongs to has been paired, and nobody has taken it away since: `huginn core uninstall`
     * leaves a file beside it, and what a person took away is not brought back by a start of this app. Theirs is the button for it.
     */
    internal fun hasServed(config: Path?): Boolean = runCatching {
        !Files.exists(config!!.resolveSibling("core-off")) && PAIRED.containsMatchIn(Files.readString(config))
    }.getOrDefault(false)

    /** core.json's `appd.url`: the one it was paired with. */
    private val PAIRED = Regex("\"appd\"\\s*:\\s*\\{[^}]*\"url\"\\s*:\\s*\"[^\"]")

    /**
     * Starts an installed core that is not running: `huginn core start`, which
     * uses the boot service and, on Windows, starts the core directly when Task
     * Scheduler holds the task back (Energy Saver on battery queued every start
     * on PC01, 2026-10-16). No prompt on either platform.
     */
    suspend fun startService(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val bin = installedBinary() ?: error("huginn core is not installed")
            val r = run(listOf(bin.toString(), "core", "start"), timeoutS = 60)
            check(r.exit == 0) { r.output.lines().lastOrNull { it.isNotBlank() } ?: "could not start huginn core (exit ${r.exit})" }
        }
    }

    /** "Set up huginn core": install it to start at boot. Returns the core's own report. */
    suspend fun installService(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bin = ensureInstalled().getOrThrow()
            val r = if (windows) {
                // One UAC prompt, for the task registration only; the elevated
                // child is this same user, so the task runs as them. Its output
                // cannot cross the elevation boundary, so the exit code is the answer
                // and `core status` (unelevated) is what the person then reads.
                val ps = "\$p = Start-Process -FilePath '${bin.toString().replace("'", "''")}' " +
                    "-ArgumentList 'core','install' -Verb RunAs -WindowStyle Hidden -Wait -PassThru; exit \$p.ExitCode"
                run(listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", ps), timeoutS = 300)
            } else {
                run(listOf(bin.toString(), "core", "install"), timeoutS = 180)
            }
            check(r.exit == 0) { r.output.lines().lastOrNull { it.isNotBlank() } ?: "huginn core install failed (exit ${r.exit})" }
            // The elevated step never starts the tray (it would run as
            // administrator); this unelevated self-install does, once the task's
            // core answers.
            if (windows) run(listOf(bin.toString(), "core", "self-install"), timeoutS = 120)
            r.output.ifBlank { "huginn core installed" }
        }
    }
}
