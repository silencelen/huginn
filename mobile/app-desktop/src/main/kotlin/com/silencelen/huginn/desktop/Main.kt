package com.silencelen.huginn.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.collectAsState
import com.silencelen.huginn.desktop.ui.settings.SettingsFacts
import com.silencelen.huginn.desktop.ui.settings.desktopProbe
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.Surface as SettingsSurface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.TrayState
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.desktop.diag.AppLog
import com.silencelen.huginn.desktop.core.CoreBoot
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import com.silencelen.huginn.data.TlsPins
import com.silencelen.huginn.desktop.notify.ActivationNonces
import com.silencelen.huginn.desktop.notify.ActivationStep
import com.silencelen.huginn.desktop.notify.Activations
import com.silencelen.huginn.desktop.notify.DeskNotifier
import com.silencelen.huginn.desktop.notify.NavTarget
import com.silencelen.huginn.desktop.notify.NoNotifier
import com.silencelen.huginn.desktop.notify.canDeliver
import com.silencelen.huginn.desktop.notify.Notifier
import com.silencelen.huginn.desktop.notify.NotifyRequest
import com.silencelen.huginn.desktop.notify.NotifyRouter
import com.silencelen.huginn.desktop.notify.Notifiers
import com.silencelen.huginn.desktop.notify.SchemeRegistrar
import com.silencelen.huginn.desktop.notify.SingleInstance
import com.silencelen.huginn.desktop.setup.Autostart
import com.silencelen.huginn.desktop.setup.FirstRun
import com.silencelen.huginn.desktop.setup.SetupController
import com.silencelen.huginn.desktop.setup.SetupHost
import com.silencelen.huginn.desktop.ui.setup.DesktopSetupProbes
import com.silencelen.huginn.desktop.notify.TargetKind
import com.silencelen.huginn.desktop.tray.RavenMark
import com.silencelen.huginn.desktop.tray.TrayIcons
import com.silencelen.huginn.desktop.tray.TrayModel
import com.silencelen.huginn.desktop.ui.Shell
import com.silencelen.huginn.ui.AppRules
import com.silencelen.huginn.ui.HeadroomRules
import com.silencelen.huginn.ui.LocalAttachmentImages
import com.silencelen.huginn.ui.LocalLinkPeek
import com.silencelen.huginn.desktop.ui.common.DesktopLinkPeek
import com.silencelen.huginn.desktop.ui.common.IsOpen
import com.silencelen.huginn.desktop.ui.common.SeesWhatOpens
import com.silencelen.huginn.desktop.ui.common.openInBrowser
import com.silencelen.huginn.desktop.ui.common.rememberLinkUriHandler
import androidx.compose.ui.platform.LocalUriHandler
import com.silencelen.huginn.desktop.ui.common.DesktopRowTime
import com.silencelen.huginn.desktop.ui.common.rememberTerminalVerb
import com.silencelen.huginn.ui.LocalRowTime
import com.silencelen.huginn.ui.LocalWrapUpPhrase
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.TranscriptMetrics
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import com.silencelen.huginn.ui.buddy.LocalBirthPapers
import com.silencelen.huginn.ui.buddy.LocalBuddyVoice
import com.silencelen.huginn.ui.buddy.LocalGardenSounds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.utf16CodePoint
import com.silencelen.huginn.desktop.ui.Cheatsheet
import com.silencelen.huginn.desktop.ui.CommandPalette
import com.silencelen.huginn.desktop.ui.PaletteItem
import com.silencelen.huginn.desktop.ui.Shortcut
import com.silencelen.huginn.desktop.ui.common.Frame
import com.silencelen.huginn.desktop.ui.isChordDebris
import com.silencelen.huginn.desktop.ui.keyName
import com.silencelen.huginn.desktop.ui.match
import com.silencelen.huginn.desktop.ui.padPanelFits
import com.silencelen.huginn.desktop.ui.padPanelHasHome
import com.silencelen.huginn.desktop.ui.padPanelShowing
import com.silencelen.huginn.desktop.update.BuildInfo
import com.silencelen.huginn.ui.buddy.LocalBuddyRules

/**
 * The Compose Multiplatform desktop client for huginn-appd.
 *
 * Everything it knows about the daemon comes from `:core` — the same Kotlin the
 * phone runs. This file owns the process: the single-instance guard, the tray, the
 * notification router, `huginn://` activation, and one window whose visibility
 * drives [Presence].
 *
 * The ALWAYS-ON shape is deliberate and is the reason so much lives outside the
 * composition. The window is a view onto a client that keeps running: closing it
 * (with close-to-tray on) hides it, and the watch stream, the notification claim
 * and the tray summary carry on. Anything that must survive the window being gone
 * is built here, before `application {}`, and merely READ from the composition.
 */
fun main(args: Array<String>) {
    // The renderer, chosen before anything draws: HUGINN_RENDER_API=OPENGL
    // (or SOFTWARE_FAST, DIRECT3D) for this app only. Skiko reads
    // SKIKO_RENDER_API too, but that is every Compose app on the machine.
    // For telling a Direct3D fault from ours (garbled first frames, 2.6.1).
    System.getenv("HUGINN_RENDER_API")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let {
        System.setProperty("skiko.renderApi", it)
    }
    val settings = DesktopSettings()
    // The Terminal setting, for every "Open in terminal" — the row menus, the
    // palette and the session header's name menu all open through TerminalLaunch
    // without a settings object in reach.
    TerminalLaunch.preferred = { settings.terminalNow() }
    val configDir = File(settings.path).parentFile ?: File(System.getProperty("user.home"), ".config")

    // FIRST, before anything opens a socket or claims a lease. A protocol
    // activation launches a whole new process with the URL in argv, so without
    // this every toast button click would start a second client: two watch
    // streams, two notification claims, two clients fighting over the tmux size
    // lease. Null means an instance was already running and has taken delivery.
    val instance = SingleInstance.claimOrForward(configDir, Activations.urlFromArgv(args))
        ?: return
    // Logged because a second window is otherwise unexplained: an app from
    // before the listener's proof, or another account's listener on the port.
    if (instance.handoff == SingleInstance.Handoff.UNPROVEN) {
        AppLog.warn("instance", "the recorded instance did not prove itself and take the link; this launch took over")
    }

    val presence = Presence()
    // SupervisorJob: one loop failing (a watch stream against an unreachable
    // route) must not take the poll loop and the UI's coroutines down with it.
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // Through huginn core, or this app's own link, for this whole run - decided
    // before the one client is built (docs/design/desktop-via-core.md). An app that
    // still holds its own token hands it to the core here, once.
    val link = CoreBoot.decide(
        CoreBoot.OwnLink(
            baseUrl = settings.baseUrlNow(),
            token = settings.tokenNow(),
            routes = settings.routeBookNow().routes,
            pins = TlsPins.decode(settings.tlsPinsNow()).pins,
        ),
        clearOwnCredentials = settings::clearOwnCredentials,
    )
    AppLog.info("link", when (link) {
        is CoreBoot.Outcome.ViaCore -> "through huginn core ${link.coreVersion} (${link.url})" + (link.note?.let { " - $it" } ?: "")
        is CoreBoot.Outcome.Direct -> "this app's own (${link.why})"
    })
    val store = AppStore(settings, presence, scope, link)

    // The tray icon is also the fallback notification surface, so its state is
    // built before the notifier that may need it.
    val trayState = TrayState()
    val notifier = Notifiers.choose(configDir, DesktopSettings.isPackaged(), trayState)
    println("[huginn] ${Notifiers.describe(notifier)}")
    // ALSO to AppLog, not only to a stdout nobody on Windows ever sees: the
    // packaged launcher is a GUI binary with no console attached, so for six
    // weeks this line reported a half-finished registration into the void while
    // toast buttons answered "don't know how to open the link huginn". In the log
    // ring it rides along in "Copy diagnostics", which is where the next person
    // to ask "why did that button do nothing" will look.
    // And PROVEN, not reported (SchemeRegistrar.LinuxScheme): the Omarchy field
    // report had a registered handler xdg-open could not run, and the old line
    // here said "registered" over it. A link that will not open the app is a
    // warning, and the same sentence is on Settings → Notifications.
    val schemeStatus = SchemeRegistrar.register()
    println("[huginn] ${schemeStatus.sentence}")
    if (schemeStatus.ok || !schemeStatus.relevant) AppLog.info("notify", schemeStatus.sentence)
    else AppLog.warn("notify", schemeStatus.sentence)

    // Named in the diagnostics report, because which path a notification took is
    // the first thing worth knowing when one did not arrive. Null for NoNotifier,
    // which is not a path but the absence of one, and the report says so.
    AppLog.notifierName = notifier.name.takeIf { notifier !== NoNotifier }

    // The claim's missing third input: this desktop only tells the daemon it is a
    // notification route when the chosen notifier can actually render one. Read
    // live (a FallbackNotifier's health can change), so a backend going dark
    // releases the claim and the Telegram fallback resumes.
    // While the core's tray is attached the CORE claims notifications (D14);
    // this window claiming too would hold back appd's Telegram fallback for a
    // second notifier that is standing down.
    store.canDeliver = { !store.coreDevice.coreTray.value && notifier.canDeliver() }

    // ------------------------------------------------------------ first run
    //
    // BUILT HERE, before `application {}`, for the same reason the notifier and
    // the single-instance guard are: a probe in flight — an enrolment, a
    // local-AI install, a shortcut write — must survive the window being hidden
    // to the tray. `LocalServeSection` learned that the hard way and this flow
    // has strictly more to lose.
    //
    // The installer's answers are CONSUMED here, once: `first-run.json` sits
    // beside `settings.json` because the NSIS uninstaller already has to find
    // that directory, and because it is the one channel that survives a second
    // launch and the silent self-update path. A missing or unreadable file means
    // no pre-answers, which is exactly what the `.deb` produces — Linux meets
    // the same flow, it simply arrives with nothing already ticked.
    val setup = SetupController(settings, DesktopSetupProbes(store) { notifier })
    // A status on screen is re-read when the truth behind it moves (owner,
    // 2026-10-16): the app moving onto huginn core, the device enrolling.
    scope.launch { store.viaCoreState.drop(1).collect { setup.recheck() } }
    scope.launch { store.coreDevice.status.map { it.enrolled }.distinctUntilChanged().drop(1).collect { setup.recheck() } }
    SetupHost.install(setup)
    setup.adopt(FirstRun.consume(configDir))
    // Makes the disk agree with the flag. The startup entry can go without this
    // app being told — an upgrade that replaced the launcher, a restored
    // profile, the desktop's own Startup editor — and the flag is what the owner
    // actually chose, so the flag wins. Off the launch path: on Windows it can
    // spawn a PowerShell, and nothing about a shortcut is worth delaying a window.
    scope.launch {
        runCatching { Autostart.handOverToCoreTray(settings) }
        runCatching { Autostart.reconcile(settings) }.getOrNull()?.onFailure {
            // Said somewhere a person can find it: the Settings toggle reads the
            // disk now, and this is the line that explains why it disagrees with
            // the flag.
            AppLog.warn("autostart", "could not make the startup entry match the setting: ${it.message}")
        }
    }
    // ⚠ EMPTINESS IS THE SIGNAL, not a version number or a sentinel. Desktop
    // 1.2.0 made a fresh install an empty route book plus `NO_ROUTE` precisely
    // so a first run is distinguishable from an upgrade; an install that has
    // finished the flow once is never raised again, however empty its book.
    // ⚠ AND A DESKTOP THAT HUGINN CORE CARRIES IS CONNECTED, whatever its own
    // book says: the core holds the addresses now, so this app's book stays
    // empty, and setup came back on every launch until all seven steps were
    // done (2.5.9).
    setup.open(routeBookEmpty = SetupController.neverConnected(
        routeBookEmpty = settings.routeBookNow().routes.isEmpty(),
        viaCore = link is com.silencelen.huginn.desktop.core.CoreBoot.Outcome.ViaCore,
    ))

    // Window control, held OUTSIDE the composition because the tray, an
    // activation and a second launch all have to reach it — and two of those can
    // happen while the window is hidden.
    val windowVisible = MutableStateFlow(true)
    val summonTick = MutableStateFlow(0L)
    val windowFocused = MutableStateFlow(false)
    val traySummary = MutableStateFlow(TrayModel.EMPTY)

    fun summon() {
        windowVisible.value = true
        summonTick.value += 1
    }

    /** What the window is showing, focused or not. */
    fun selectedTarget(): NavTarget? = FocusKey.target(store.view.value, store.chatId.value, store.sessionName.value)

    /**
     * What the reader is looking at, or null when they are not looking at this
     * window at all. The router suppresses a notification for exactly this target:
     * its question is already on screen in front of them.
     */
    fun focusedTarget(): NavTarget? = if (!windowFocused.value) null else selectedTarget()

    // The nonces this run's toasts carry. In memory only, on purpose: a
    // `huginn://answer` or `huginn://undo` acts only when its nonce is in here,
    // so a forged link, or one from a toast an earlier run posted, opens the
    // session instead; and an `ack`, or the acknowledgement an `open` brings,
    // takes a notification down only with one (see Activations.resolve).
    val nonces = ActivationNonces()

    // What this app has to say goes to the buddy, where that says it on the desktop. While the core's tray is attached the core says it, unless
    // that has been left to the buddy.
    val desk = DeskNotifier(notifier, store.deskBuddy.calls, store.coreDevice.tells, store.deskBuddy.telling, nonces, store.deskBuddy.keeps)
    fun told(): Notifier = if (store.coreDevice.coreTray.value && !store.coreDevice.tells.value) desk.leaves else desk
    // Of the same huginn, and with a way of its own to notify: one that needs a tray icon has none while the core's is there.
    val able = flow { while (true) { emit(notifier.canDeliver() && !notifier.through.byTray); delay(5_000) } }
    scope.launch { store.coreDevice.followTells(store.buddyTells, combine(store.viaCoreState, able) { via, able -> via != null && able }) }
    scope.launch { desk.live() }

    val router = NotifyRouter(
        scope = scope,
        notifier = ::told,
        // One-shot, no long poll: this runs on the notification path and a parked
        // request would hold the enrichment open past the moment it is worth.
        fetchPrompt = { name -> runCatching { store.client.screen(name, body = true).prompt }.getOrNull() },
        enabled = { settings.notifyEnabledNow() },
        focusedTarget = ::focusedTarget,
        nonces = nonces,
    )
    scope.launch { desk.unread.collect { router.read(it) } }
    scope.launch { desk.looksAgain(router::looksAgain) }

    // A share request through this app's OWN notifier: held while the window is
    // in front (focused and visible, FocusKey.inFront: the rule huginn core holds
    // by too) and posted when it no longer is, never where the core's tray is
    // attached (the core posts it then), withdrawn when no longer offered and at 120 s. A click
    // opens the session, where the card is; the notice itself never accepts.
    val shareNotices = com.silencelen.huginn.desktop.share.ShareNotices(
        post = { key, title, body, session ->
            told().post(
                router.stamped(
                    told(),
                    NotifyRequest(key = key, title = title, body = body, urgent = true, target = NavTarget(TargetKind.SESSIONS, session), ends = true),
                )
            )
        },
        withdraw = { told().withdraw(it) },
    )
    scope.launch {
        // The tick takes an expired request down when nothing else changes.
        val tick = kotlinx.coroutines.flow.flow { while (true) { emit(Unit); delay(5_000) } }
        combine(store.shares.offers, windowFocused, presence.visible, combine(store.coreDevice.coreTray, store.coreDevice.tells) { tray, own -> tray && !own }, tick) { offers, focused, shown, coreTray, _ ->
            Triple(offers, FocusKey.inFront(focused, shown), coreTray)
        }.collect { (offers, inFront, coreTray) ->
            shareNotices.update(offers, inFront, coreTray, settings.notifyEnabledNow(), System.currentTimeMillis())
        }
    }

    // The core suppresses a toast for what this window is showing (its rules
    // take the focused key), so it is told the moment that changes: focus,
    // the window hiding or minimizing, another chat or session opening. See
    // CoreDevice.followPresence for why the old 20 s timer alone lost alerts.
    // In front with no chat or session selected it says "app" (FocusKey), so the
    // core can tell that apart from "" (not in front) and hold a share request.
    scope.launch {
        store.coreDevice.followPresence(
            FocusKey.follow(windowFocused, presence.visible, store.view, store.chatId, store.sessionName),
        )
    }

    store.onDigest = { watch ->
        router.onDigest(watch)
        traySummary.value = TrayModel.summarize(watch)
    }

    /**
     * Bring the window up on [target].
     *
     * [acknowledge]: whether arriving takes its notification down, as opening a
     * target does from inside the app (like the phone). True for this app's own
     * tray and for a toast link carrying that toast's nonce; false for every other
     * link, which anything on the machine can fire — it opens, and the "needs you"
     * stays up.
     */
    fun navigate(target: NavTarget, acknowledge: Boolean) {
        summon()
        if (target == NavTarget.SETUP_TEST) return
        // Also where that is what this window shows already.
        store.clearsWindow()
        if (target == NavTarget.SESSION_LIST) {
            // Whatever session is open there comes on screen with the list. No arrival, where the link proved nothing.
            val open = store.sessionName.value
            if (!acknowledge && open != null && store.view.value != View.SESSIONS) {
                router.arrivedUnproven(NavTarget(TargetKind.SESSIONS, open))
            }
            store.openSessionList()
            if (acknowledge) { router.acknowledge(target); desk.seen() }
            return
        }
        // Before the selection moves, so the ACKNOWLEDGEMENT effect below skips the
        // arrival this causes; and only if it will move, or there is none to skip.
        if (!acknowledge && selectedTarget() != target) router.arrivedUnproven(target)
        when (target.kind) {
            TargetKind.CHATS -> store.openChat(target.id)
            TargetKind.SESSIONS -> store.openSession(target.id)
        }
        if (acknowledge) router.acknowledge(target)
    }

    // A press on the buddy on the desktop, while something waits: that comes up.
    store.deskBuddy.onOpen = { session -> if (session == null) summon() else navigate(NavTarget(TargetKind.SESSIONS, session), acknowledge = true) }

    /** Only ever reached through [Activations.resolve], with a nonce this run issued. */
    fun answerFromActivation(a: ActivationStep.Answer, buddy: Boolean) {
        if (!buddy) desk.pressed(NavTarget(TargetKind.SESSIONS, a.session).key, a.fingerprint)
        scope.launch {
            var went = false
            val outcome = runCatching { store.client.answerPrompt(a.session, a.option, a.fingerprint) }
                .fold(
                    onSuccess = { r -> went = r.ok; if (r.ok) "option ${a.option}" else (r.error ?: "the question moved on") },
                    // A 409 lands here carrying the daemon's own sentence. ORDINARY:
                    // the click was right when it was offered, so it is reported and
                    // never retried.
                    onFailure = { e -> (e as? HuginnClient.HuginnException)?.message ?: "could not answer" },
                )
            router.answered(a.session)
            // Reported rather than swallowed — a button that may or may not have
            // worked is worse than one that says which. The buddy jumps for joy
            // where it was told: only what did not work is news there.
            if (!buddy || !went) desk.post(
                router.stamped(
                    desk,
                    NotifyRequest(
                        key = "answer:${a.session}",
                        title = a.session,
                        body = outcome,
                        urgent = false,
                        target = NavTarget(TargetKind.SESSIONS, a.session),
                    ),
                )
            )
        }
    }

    /**
     * Put a laddered session back on its own model.
     *
     * Reported rather than swallowed, like the answer path: an Undo that may or
     * may not have landed is worse than one that says which, and the session is
     * still sitting on whatever model it is sitting on either way. The notice is
     * posted under the SAME key as the downgrade it reverses, so the toast that
     * offered the button is replaced by its own outcome.
     *
     * ⚠ AND "landed" IS NOT "ok". A session mid-turn has its undo held to the
     * next turn boundary; the route still answers `ok:true`, and this used to
     * report it as done. [HeadroomRules.undoWords] is the one place those two
     * outcomes are told apart.
     */
    fun undoFromActivation(a: ActivationStep.Undo) {
        scope.launch {
            val outcome = runCatching { store.client.undoLadder(a.session) }
                .fold(
                    onSuccess = { HeadroomRules.undoWords(it) },
                    onFailure = { e -> (e as? HuginnClient.HuginnException)?.message ?: "could not undo" },
                )
            store.refreshHeadroom()
            desk.post(
                router.stamped(
                    desk,
                    NotifyRequest(
                        key = "ladder:${a.session}",
                        title = a.session,
                        body = outcome,
                        urgent = false,
                        target = NavTarget(TargetKind.SESSIONS, a.session),
                    ),
                )
            )
        }
    }

    /** @param buddy it was the buddy on the desktop that was told this */
    fun handle(url: String?, buddy: Boolean = false) {
        when (val step = Activations.resolve(url, nonces)) {
            // A URL that was refused outright. Bringing the window up is the
            // right response: nothing was typed on the reader's behalf.
            ActivationStep.Summon -> summon()
            // Includes every `answer` and `undo` that was NOT acted on: no nonce,
            // a nonce this run never issued (a forged link, or a toast from before
            // a restart), one already used, or one past its TTL. The window comes
            // up on the session, the reader sees the question and clicks there.
            // Acknowledging only with a good nonce: otherwise the notification
            // stays up, since nobody can say the owner saw anything.
            is ActivationStep.Navigate -> {
                // The name came from whoever built the link: bounded, and no
                // control characters, so it cannot write lines of its own.
                step.refused?.let {
                    val who = step.target.id.take(40).map { c -> if (c.isISOControl()) '?' else c }.joinToString("")
                    AppLog.info("notify", "$who: $it")
                }
                navigate(step.target, acknowledge = step.acknowledge)
            }
            is ActivationStep.Answer -> { if (buddy) store.deskBuddy.walk.answered(); answerFromActivation(step, buddy) }
            is ActivationStep.Undo -> undoFromActivation(step)
            // Dismissal, and nothing else: no window, no navigation. "OK" on a
            // downgrade means "I have read that" — moving the reader somewhere is
            // a different verb wearing the same word. Its Undo goes with it.
            // Reached only with that toast's nonce.
            is ActivationStep.Dismiss -> {
                nonces.revoke(step.key)
                desk.withdraw(step.key)
            }
            // An `ack` without its toast's nonce: anything can fire one, and a
            // "needs you" that vanished unseen is the worst way to lose one.
            is ActivationStep.Ignore -> AppLog.info("notify", step.why)
        }
    }

    store.deskBuddy.onAnswer = { call, answer -> desk.link(call, answer)?.let { handle(it, buddy = true) } }

    // An updater or the installer asking the app to quit (SingleInstance.QUIT):
    // handed to the Compose side, where quit() lives.
    val quitAsked = kotlinx.coroutines.flow.MutableStateFlow(false)
    instance.listen(onUrl = { url -> handle(url) }, onQuit = { quitAsked.value = true })

    // RESUME FROM SLEEP. A suspend black-holes every socket at once; nothing
    // errors on wake, the connection simply hangs until an idle timeout fires —
    // up to three minutes of a client that looks attached and is not. There is no
    // powerMonitor in a plain JVM, so this infers it from two clocks disagreeing.
    scope.launch {
        val detector = SleepDetector(intervalMs = RESUME_TICK_MS)
        while (isActive) {
            delay(RESUME_TICK_MS)
            if (detector.tick(System.currentTimeMillis(), System.nanoTime())) {
                println("[huginn] resumed from sleep — re-opening streams")
                presence.noteResume()
            }
        }
    }

    // THE LAST-CHANCE RELEASE. Registered once, and deliberately not the only one:
    // the ordinary paths (leaving the view, hiding the window, closing it) each
    // release for themselves, and this is what covers everything that never
    // reaches them — SIGTERM, a kill from a session manager, an exception on the
    // way out. Without it a force-quit leaves the owner's tmux window pinned at
    // this window's shape until the daemon's 90-second lease lapses.
    Runtime.getRuntime().addShutdownHook(
        Thread {
            // A capture this computer runs ends with its share: one stop each,
            // 2 s in all. After quit() it finds nothing left to stop.
            store.shares.endAll()
            store.paneLease.releaseBlocking()
            // Same argument as the lease: the debounced position writer is still
            // counting when a SIGTERM arrives, so without this the last thing the
            // owner opened is exactly what a force-quit forgets.
            store.flushLanding()
            instance.close()
        }
    )

    // A URL that arrived on OUR argv, once there is something for it to act on.
    val startupUrl = Activations.urlFromArgv(args)

    application {
        // WHERE IT WAS LAST TIME, sanity-checked against the screen it is opening
        // on now. `WindowLayout.restore` is pure and tested because the failure it
        // prevents is indistinguishable from a crash: a window restored onto a
        // monitor that has since been unplugged simply never appears, and the
        // process is running the whole time.
        val restored = remember { WindowLayout.restore(settings.windowLayout.value, screens()) }
        val windowState = rememberWindowState(
            size = DpSize(restored.w.dp, restored.h.dp),
            position = if (restored.placed) {
                WindowPosition(restored.x.dp, restored.y.dp)
            } else {
                WindowPosition(Alignment.Center)
            },
            placement = if (restored.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
        )

        // Written back on a 700ms trailing edge. A resize is one change per FRAME,
        // and this file also holds the daemon token — rewriting it sixty times a
        // second through a rename is the one way that token gets truncated.
        LaunchedEffect(Unit) {
            snapshotFlow {
                val p = windowState.position
                WindowLayout(
                    x = if (p.isSpecified) p.x.value.toInt() else WindowLayout.UNPLACED,
                    y = if (p.isSpecified) p.y.value.toInt() else WindowLayout.UNPLACED,
                    w = windowState.size.width.value.toInt(),
                    h = windowState.size.height.value.toInt(),
                    maximized = windowState.placement == WindowPlacement.Maximized,
                )
            }.debounce(700).collect { settings.setWindowLayout(it) }
        }

        val visible by windowVisible.collectAsState()
        val summary by traySummary.collectAsState()
        val closeToTray by settings.closeToTray.collectAsState()

        // The two keyboard-only surfaces. Held here rather than in the shell
        // because the window's key handler has to know one is up: an overlay
        // that lets shortcuts through navigates the app behind it while you
        // are trying to type into it.
        val paletteOpen = remember { mutableStateOf(false) }
        val cheatsOpen = remember { mutableStateOf(false) }

        fun newChat(mode: String) {
            scope.launch {
                runCatching { store.client.createChat(mode) }
                    .onSuccess { store.openChat(it.id); store.refreshChats() }
                    // The shortcut and the palette must not fail SILENTLY while
                    // the list pane's "+ Ask" reports the same refusal — a key
                    // that does nothing teaches people the key is broken.
                    .onFailure { store.noteError(it) }
            }
        }

        /**
         * The pane the page panel would come out of. The rail and the list are
         * already spoken for, so the window's own width is the wrong number —
         * this is the same box the two conversation views measure with their own
         * `BoxWithConstraints`, arrived at from the outside.
         *
         * The arithmetic itself is [Splitter.detailWidth], because a COLLAPSED list
         * takes none of it and subtracting its stored width anyway is how a window
         * with room to spare gets told it is 320dp too narrow for the page panel.
         */
        fun detailWidthDp(): Float = Splitter.detailWidth(
            windowWidth = windowState.size.width.value,
            railWidth = Frame.railWidth.value,
            // THE DRAWN width and the DRAWN collapse, not the persisted ones. A
            // narrow window folds its list away without writing anything, so
            // reading the settings file here would tell a one-pane window it is
            // still paying 320dp for a pane that is not on screen.
            listWidth = store.listWidthNow(),
            collapsed = store.listCollapsedNow(),
        )

        /** Is the page panel actually on screen — the only thing Esc may close. */
        fun padPanelOnScreen(): Boolean = padPanelShowing(
            open = store.padPanel.value,
            view = store.view.value,
            chatOpen = store.chatId.value != null,
            sessionOpen = store.sessionName.value != null,
            padsAvailable = store.padsAvailable.value,
            detailWidthDp = detailWidthDp(),
        )

        /** Is there anywhere to put it — which is what the toggle needs to know. */
        fun padPanelReachable(): Boolean =
            padPanelHasHome(
                view = store.view.value,
                chatOpen = store.chatId.value != null,
                sessionOpen = store.sessionName.value != null,
                padsAvailable = store.padsAvailable.value,
            ) && padPanelFits(detailWidthDp())

        fun quit() {
            // Every share this computer captures is stopped first (the update's
            // install comes through here too): ONE stop each, bounded to 2 s in
            // all, so a quit with appd unreachable still quits.
            store.shares.endAll()
            // Before the process starts unwinding, while the client is certainly
            // still usable. Doing it twice is free: the holder clears what it holds
            // before the call, so the shutdown hook finds nothing left to do.
            store.paneLease.releaseBlocking()
            store.flushLanding()
            instance.close()
            notifier.close()
            exitApplication()
        }

        LaunchedEffect(Unit) {
            quitAsked.first { it }
            quit()
        }

        // The core tray's menu acting on this app (owner rule 2026-10-17: one
        // icon, one menu): Open Huginn, its "needs you" rows, Close to tray and
        // Quit Huginn arrive here through the core.
        LaunchedEffect(Unit) {
            store.coreDevice.guiCommands.collect { c ->
                when (c) {
                    is com.silencelen.huginn.desktop.core.CoreDevice.GuiCommand.Open -> handle(c.url)
                    com.silencelen.huginn.desktop.core.CoreDevice.GuiCommand.Quit -> quit()
                    is com.silencelen.huginn.desktop.core.CoreDevice.GuiCommand.CloseToTray -> settings.setCloseToTray(c.on)
                }
            }
        }

        // The one way a screen can ask to be quit, and the only reason one does:
        // Settings' "Install and restart" has handed the machine to an installer
        // that has to replace files this process holds open. Collected here
        // because `quit` above is the only exit that releases the lease and
        // flushes the landing position — a view calling exitProcess would skip
        // both. The flow is a latch, so arriving late still sees it.
        LaunchedEffect(Unit) {
            store.quitRequested.collect { if (it) quit() }
        }

        // VISIBILITY, from the window's real state rather than assumed. BOTH
        // minimized and hidden-to-tray count as invisible: a window that keeps
        // polling while nobody can see it renews the tmux size lease, pinning
        // someone else's session to this window's geometry for as long as it
        // stays away.
        LaunchedEffect(Unit) {
            combine(snapshotFlow { windowState.isMinimized }, windowVisible) { minimized, shown ->
                shown && !minimized
            }.collect { presence.setVisible(it) }
        }

        val coreTray by store.coreDevice.coreTray.collectAsState()
        // A verified update, for the tray row below (UpdateReminder.mark: the
        // switch and Don't remind me take it down, Later does not).
        val updateReady by store.updateMark.collectAsState()
        // ⚠ ONE ICON (owner, 2026-10-17). Where huginn core is installed, its
        // icon is the only one: hiding it ("Hide this icon") used to bring this
        // app's own older icon up in its place, with no clear way back. The way
        // back is Settings > Appearance > Tray icon. This app's own icon is for a
        // machine with no core.
        val coreInstalled = remember(coreTray) { com.silencelen.huginn.desktop.core.CoreSetup.installedBinary() != null }
        val ownTray = isTraySupported && !coreTray && !coreInstalled
        // A window hidden behind a tray must not be stranded when that tray
        // goes and nothing else can bring it back.
        LaunchedEffect(coreTray, ownTray) {
            if (!coreTray && !ownTray && !windowVisible.value) windowVisible.value = true
        }
        // The shares this computer captures: the share bar, and the head of this
        // app's own tray (huginn core's tray carries its own).
        val captured by store.shares.captures.collectAsState()
        com.silencelen.huginn.desktop.share.ShareBarWindow(store.shares)
        if (ownTray) {
            Tray(
                icon = TrayIcons.painter(summary.state),
                state = trayState,
                // While capturing, the tooltip begins "Sharing your screen with …".
                tooltip = com.silencelen.huginn.desktop.share.ShareBarModel.trayTooltip(captured, summary.tooltip),
                onAction = { summon() },
            ) {
                // The person's Stop for each share captured here, first in the menu.
                val stops = com.silencelen.huginn.desktop.share.ShareBarModel.trayStops(captured)
                for (s in stops) Item(s.label, onClick = { store.shares.stop(s.id) })
                if (stops.isNotEmpty()) Separator()
                Item("Open Huginn", onClick = { summon() })

                // A verified update, one click from the page that installs it.
                // The core's tray cannot carry this row without a change on its
                // side (its menu is fixed in Go: Open, the needs-you rows, Close
                // to tray, Quit, Hide), so it is this app's tray alone.
                updateReady?.let { ready ->
                    Separator()
                    Item("Update ready: ${ready.version}", onClick = { summon(); store.openSettings("updates") })
                }

                if (summary.attention.isNotEmpty()) {
                    Separator()
                    // The sessions blocked on a human, by name and one click away.
                    // This is the tray earning its place: it is the only surface
                    // that answers "what is waiting on me" without opening
                    // anything.
                    for (name in summary.attention) {
                        Item(TrayModel.attentionLabel(summary, name), onClick = { navigate(NavTarget(TargetKind.SESSIONS, name), acknowledge = true) })
                    }
                }

                if (summary.working > 0) {
                    Separator()
                    Item(workingLabel(summary.working, summary.workingChats), enabled = false, onClick = {})
                }

                Separator()
                // MIRRORS the Appearance & behaviour row rather than duplicating
                // it: one persisted flow, two places to reach it, and the tray is
                // where you are standing when you decide the window should not
                // have closed. (The row is the discoverable half — this checkbox
                // was the setting's ONLY home until the redesign.)
                CheckboxItem(
                    "Close to tray",
                    checked = closeToTray,
                    onCheckedChange = { settings.setCloseToTray(it) },
                )
                Separator()
                Item("Quit Huginn", onClick = { quit() })
            }
        }

        Window(
            onCloseRequest = {
                // Close-to-tray: the watch stream, the notification router and the
                // tray summary all live on. With it off, closing the window really
                // does mean quitting — an app that goes on running headless after
                // its window is gone is one nothing can get rid of.
                // With the core's tray attached the window hides too (owner rule
                // 2026-10-17, which retires D6's "closing quits"): that tray's menu
                // carries this app's Close to tray and Quit Huginn, and its Open
                // Huginn brings the window back.
                if (closeToTray && (coreTray || ownTray)) windowVisible.value = false else quit()
            },
            state = windowState,
            visible = visible,
            title = "Huginn",
            // The taskbar/window-switcher identity. The installed .ico/.png only
            // covers shortcuts; the running window shows what the process hands
            // AWT, which without this is Java's coffee cup.
            icon = RavenMark.windowIcon(),
            // PREVIEW, before the focused field — which is the only place this can
            // be caught. A Ctrl chord's printable character arrives as its own
            // later event (KEY_TYPED on X11/AWT), so consuming the key press below
            // does nothing about it: Ctrl+1 switched views AND typed "1" into the
            // page editor, where the autosave then committed it. See [isChordDebris].
            onPreviewKeyEvent = { e ->
                // A certificate that comes by itself waits until they have stopped, and then has Escape for itself.
                if (e.type == KeyEventType.KeyDown) store.births.typed(e.key)
                else e.type != KeyEventType.KeyUp && isChordDebris(e.isCtrlPressed, e.isAltPressed, e.utf16CodePoint)
            },
            onKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown) return@Window false
                // The table lives in ui/Shortcuts.kt so it can be tested; this
                // only maps its answer to an action. An overlay swallows
                // everything but its own dismissal — a palette that navigates
                // the shell underneath it is a palette you cannot type in.
                val overlay = paletteOpen.value || cheatsOpen.value
                // `typing` is left at its default: this shell has no focus signal
                // to give it — Compose puts the whole window in ONE AWT component,
                // so nothing out here can see which composable has the caret, and
                // the only honest way to learn it is for the fields themselves to
                // say so. The one chord that made that dangerous — Ctrl+digit
                // leaking its character into a text field — is stopped at the
                // source in the preview handler above rather than inferred here.
                val shortcut = keyName(e.key)?.let {
                    match(e.isCtrlPressed, e.isShiftPressed, e.isAltPressed, it)
                }
                when {
                    // The cheatsheet installs no key handler of its own (the
                    // palette does, which is why it already closes on Esc), so its
                    // dismissal keys reach this Window handler. Honour the caption's
                    // promise — "Esc or F1 closes this" — BEFORE the overlay branch
                    // swallows every key. Esc (BACK) closes; F1 (CHEATSHEET) toggles.
                    cheatsOpen.value && (shortcut == Shortcut.BACK || shortcut == Shortcut.CHEATSHEET) -> {
                        cheatsOpen.value = false; true
                    }
                    overlay -> false
                    shortcut == null -> false
                    // Ctrl+Shift+H hides to tray. NOT a global hotkey — see the
                    // note at the foot of this file; it fires only while the
                    // window has focus, which makes it a hide and not a summon.
                    shortcut == Shortcut.HIDE_TO_TRAY -> {
                        if (coreTray || ownTray) windowVisible.value = false
                        true
                    }
                    shortcut == Shortcut.PALETTE -> { paletteOpen.value = true; true }
                    shortcut == Shortcut.CHEATSHEET -> { cheatsOpen.value = true; true }
                    shortcut == Shortcut.VIEW_CHATS -> { store.openView(View.CHATS); true }
                    shortcut == Shortcut.VIEW_SESSIONS -> { store.openView(View.SESSIONS); true }
                    shortcut == Shortcut.VIEW_STATUS -> { store.openView(View.STATUS); true }
                    shortcut == Shortcut.VIEW_SETTINGS -> { store.openView(View.SETTINGS); true }
                    shortcut == Shortcut.VIEW_SCRATCHPADS -> { store.openView(View.SCRATCHPADS); true }
                    // ⚠ GATED ON THE PROBE, exactly as the rail item is. A chord
                    // that navigated to a pane the rail refuses to offer would be
                    // the one way in to a screen that can only 404 — and it is
                    // SWALLOWED either way, because a key that sometimes reaches
                    // the field behind it is worse than one that does nothing.
                    shortcut == Shortcut.VIEW_PROJECTS -> {
                        if (store.projectsAvailable.value == true) store.openView(View.PROJECTS)
                        true
                    }
                    shortcut == Shortcut.VIEW_APPS -> {
                        if (store.appsAvailable.value == true) store.openView(View.APPS)
                        true
                    }
                    shortcut == Shortcut.VIEW_GARDEN -> {
                        if (store.gardenOffered.value) store.openView(View.GARDEN)
                        true
                    }
                    // Only where it can actually appear: toggling a panel into a
                    // window with no room for it, or into Settings, is a key that
                    // does nothing and teaches the reader the key is broken.
                    shortcut == Shortcut.TOGGLE_PAD_PANEL -> { if (padPanelReachable()) store.togglePadPanel(); true }
                    shortcut == Shortcut.NEW_ASK -> { newChat("ask"); true }
                    shortcut == Shortcut.NEW_ACT -> { newChat("act"); true }
                    // Esc closes the PANEL first — but only when the panel is
                    // really there. It used to consult the FLAG alone, which is
                    // true in places the panel is never drawn (Settings, a narrow
                    // window, a daemon with no pages), so Escape silently did
                    // nothing instead of leaving the conversation.
                    shortcut == Shortcut.BACK -> {
                        if (padPanelOnScreen()) store.setPadPanel(false) else store.back()
                        true
                    }
                    shortcut == Shortcut.LIST_PREV -> { store.stepList(-1); true }
                    shortcut == Shortcut.LIST_NEXT -> { store.stepList(1); true }
                    // The seam, from the keyboard. Clamping lives in the settings
                    // store so a drag, a key press and a restored file all pass
                    // through one set of bounds.
                    shortcut == Shortcut.SPLIT_NARROWER -> { settings.narrowList(); true }
                    shortcut == Shortcut.SPLIT_WIDER -> { settings.widenList(); true }
                    shortcut == Shortcut.SPLIT_RESET -> { settings.resetListWidth(); true }
                    // Only where there is a list to hide. The same gate as the page
                    // panel and for the same reason: this writes a persisted flag,
                    // and flipping it from Status — where no seam is drawn — would
                    // be a key press with nothing on screen to show for it, then a
                    // pane that turns out to be missing three views later.
                    shortcut == Shortcut.TOGGLE_LIST -> {
                        // Through the store, which is where "is this window narrow
                        // enough that the pane folded itself" is known. On a wide
                        // window this is still exactly the persisted flag.
                        if (Splitter.showsList(store.view.value)) store.toggleList()
                        true
                    }
                    else -> false
                }
            },
        ) {
            // PRESENCE, from window focus. This is what the notification claim
            // rides on, so it must reflect the desk rather than the process being
            // alive.
            // ⚠ THE FLOOR, ENFORCED. `WindowLayout.MIN_W/MIN_H` had only ever been
            // applied when RESTORING a saved rectangle, so every shape below it was
            // one drag of a corner away — and the shapes below it were where the
            // frame fell apart (a 40dp detail pane at 420 wide). AWT owns the
            // resize, so AWT is where the floor has to be set; a Compose-side clamp
            // would fight the window manager for a size it had already granted.
            //
            // Raw ints rather than a density conversion, deliberately consistent
            // with `restore` above, which compares the SAME numbers against
            // `Toolkit.screenSize`. One unit or the other, never half of each.
            LaunchedEffect(Unit) {
                window.minimumSize = java.awt.Dimension(WindowLayout.MIN_W, WindowLayout.MIN_H)
            }

            // ⚠ GARBLED FIRST FRAMES: see [FirstFrames]. The renderer and scale are
            // logged on every launch, so a report says which path drew it
            // (HUGINN_RENDER_API overrides the renderer).
            LaunchedEffect(Unit) {
                // A fallback (Direct3D refused, OpenGL tried) is said when it happens.
                window.onRenderApiChanged { AppLog.info("render", "renderer is now ${window.renderApi}") }
                val api = runCatching { window.renderApi.toString() }.getOrDefault("?")
                val scale = runCatching { window.graphicsConfiguration.defaultTransform.scaleX }.getOrDefault(1.0)
                AppLog.info(
                    "render",
                    "api=$api scale=$scale bounds=${window.bounds.width}x${window.bounds.height} " +
                        "maximized=${window.extendedState and java.awt.Frame.MAXIMIZED_BOTH == java.awt.Frame.MAXIMIZED_BOTH}",
                )
                val build = FirstFrames.build(BuildInfo.VERSION, FirstFrames.launcherModifiedMs())
                if (FirstFrames.needsSettle(settings.lastLaunchBuildNow(), build)) {
                    delay(FirstFrames.SETTLE_AFTER_MS)
                    // What the person did by hand: out of maximized and back in, or
                    // for a floating window one pixel wider and back. Either is a real
                    // resize, which a repaint is not.
                    if (windowState.placement == WindowPlacement.Maximized) {
                        windowState.placement = WindowPlacement.Floating
                        delay(200)
                        windowState.placement = WindowPlacement.Maximized
                    } else {
                        val size = windowState.size
                        windowState.size = DpSize(size.width + 1.dp, size.height)
                        delay(200)
                        windowState.size = size
                    }
                    AppLog.info("render", "first launch of ${BuildInfo.VERSION}: resized once to settle the surface")
                }
                settings.setLastLaunchBuild(build)
            }

            // The buddy leaves for the desktop from its place in this window.
            DisposableEffect(window) {
                store.deskBuddy.frame = window
                onDispose { store.deskBuddy.frame = null }
            }

            val windowInfo = LocalWindowInfo.current
            LaunchedEffect(Unit) {
                snapshotFlow { windowInfo.isWindowFocused }.collect {
                    windowFocused.value = it
                    presence.setFocused(it)
                    if (it) store.readMotion()
                }
            }

            // Bringing the window back: un-minimize, raise, take focus. Guarded on
            // a non-zero tick so opening the app does not fight the window manager
            // for focus it already has.
            val tick by summonTick.collectAsState()
            LaunchedEffect(tick) {
                if (tick > 0L) {
                    windowState.isMinimized = false
                    window.toFront()
                    window.requestFocus()
                }
            }

            // ACKNOWLEDGEMENT. Arriving at a target takes its notification down,
            // wherever the navigation came from — the tray, a toast, or the reader
            // simply clicking the row — except the one arrival an outside link with
            // no good nonce caused (`router.arrivedUnproven`, set by `navigate`).
            LaunchedEffect(Unit) {
                combine(store.view, store.chatId, store.sessionName) { view, chat, session ->
                    when (view) {
                        View.CHATS -> chat?.let { NavTarget(TargetKind.CHATS, it) }
                        View.SESSIONS -> session?.let { NavTarget(TargetKind.SESSIONS, it) }
                        else -> null
                    }
                }.collect { target -> target?.let { router.onViewed(it) } }
            }

            LaunchedEffect(Unit) { store.start() }

            // An activation that started the process, replayed once there is a
            // window and a store to act on.
            LaunchedEffect(Unit) { startupUrl?.let { handle(it) } }

            // Above all that can open something.
            SeesWhatOpens(store.open)

            // The SAME theme the phone applies, told three things about this window:
            // dark outright (a light scheme nobody has asked for is a scheme nobody
            // has checked), mono two points larger (arm's length, not reading
            // distance), and a root Surface — which is load-bearing and silent when
            // missing, because `LocalContentColor` defaults to BLACK and only a
            // Surface provides it. The phone's root is a Scaffold and needs none.
            HuginnTheme(darkTheme = true, rowMetrics = com.silencelen.huginn.ui.system.DesktopRowMetrics, monoStyle = MonoStyleDesktop, rootSurface = true) {
                // The one thing the shared transcript rows cannot work out for
                // themselves: a bubble sized as 90% of a phone is a bubble; 90% of a
                // 1280pt window is a bar. Full width with a reading-measure cap, set
                // once here so every surface that renders transcript rows — chat now,
                // the session view in 3c — gets the same answer.
                CompositionLocalProvider(
                    LocalTranscriptMetrics provides TranscriptMetrics(
                        userBubbleFraction = 1f,
                        userBubbleMaxWidth = 640.dp,
                        // Tighter than the phone's 9/8. The same rhythm that
                        // reads as comfortable under a thumb reads as loose
                        // under a mouse, where the eye travels further per
                        // screen and the reader is scanning rather than
                        // dwelling. The phone keeps its own numbers by default.
                        rowSpacing = 6.dp,
                        rowPadding = 4.dp,
                    ),
                    // Photo attachments render as real thumbnails; without this
                    // (or against an old daemon) the rows fall back to the pill.
                    LocalAttachmentImages provides store.attachmentImages,
                    LocalBuddyVoice provides store.buddyVoice,
                    LocalBirthPapers provides store.births,
                    LocalBuddyRules provides store.buddyRules,
                    LocalGardenSounds provides store.gardenSounds,
                    com.silencelen.huginn.ui.LocalSentFiles provides store.sentFiles,
                    // A link in an answer opens in the browser — http(s) ONLY, and
                    // never this app's own `huginn://`, which is fingerprint-gated
                    // precisely because it is reachable from outside. What cannot
                    // be opened is copied instead of failing silently.
                    LocalUriHandler provides rememberLinkUriHandler { url ->
                        runCatching {
                            java.awt.Toolkit.getDefaultToolkit().systemClipboard
                                .setContents(java.awt.datatransfer.StringSelection(url), null)
                        }
                    },
                    // Where a link goes, on hover, in a tooltip — a pointer can ask
                    // a question of a thing without doing anything to it.
                    LocalLinkPeek provides DesktopLinkPeek,
                    // Hover a message, see when it was written. The phone leaves
                    // this at its no-op default and reveals times on long-press.
                    LocalRowTime provides DesktopRowTime,
                    // The host's wrap-up wording, so a phrase the DAEMON typed
                    // into the pane is drawn as a system row rather than as
                    // something the reader wrote (D-28). Null against a daemon
                    // that does not publish one, which is the old behaviour.
                    LocalWrapUpPhrase provides store.status.collectAsState().value?.softEndPhrase,
                ) {
                    // The same verb the row menus carry, for the palette's
                    // "Open <session> in terminal" on the session that is open.
                    val terminalVerb = rememberTerminalVerb(store)
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                        Shell(store)
                        // Over everything, the core gate included, until the app quits.
                        val installing by store.updater.installing.collectAsState()
                        com.silencelen.huginn.desktop.ui.InstallingOverlay(installing)
                        if (installing != null) IsOpen(store.open)
                    }

                    if (paletteOpen.value) {
                        IsOpen(store.open)
                        CommandPalette(
                            chats = store.chats.collectAsState().value,
                            sessions = store.sessions.collectAsState().value,
                            pads = if (store.padsAvailable.collectAsState().value == true) {
                                store.pads.collectAsState().value
                            } else {
                                emptyList()
                            },
                            // The drawers this host actually has, so the palette
                            // cannot offer one the Settings list does not show.
                            settings = SettingsCatalog.visibleCategories(
                                desktopProbe(
                                    SettingsFacts(
                                        status = store.status.collectAsState().value,
                                        headroom = store.headroom.collectAsState().value,
                                    ),
                                ),
                                SettingsSurface.DESKTOP,
                            ),
                            projects = store.projects.collectAsState().value,
                            apps = store.apps.collectAsState().value.apps,
                            // The SAME list the rail is drawn from: a palette row
                            // onto a feature this daemon does not have is the one
                            // door a reader who cannot find something walks into.
                            offered = com.silencelen.huginn.desktop.ui.railViews(
                                store.padsAvailable.collectAsState().value,
                                store.projectsAvailable.collectAsState().value,
                                store.appsAvailable.collectAsState().value,
                                store.gardenOffered.collectAsState().value,
                            ),
                            // "Open <session> in terminal", for the session that is
                            // open — and only one the CLI can open as named, the
                            // same gate the row menu applies.
                            terminal = store.sessionName.collectAsState().value
                                ?.takeIf { TerminalLaunch.problem(it) == null }
                                ?.let { name ->
                                    val title = store.sessions.collectAsState().value.firstOrNull { it.name == name }?.title
                                    com.silencelen.huginn.desktop.ui.TerminalTarget(name, title, terminalVerb.label)
                                },
                            onDismiss = { paletteOpen.value = false },
                            onPick = { item ->
                                paletteOpen.value = false
                                when (item) {
                                    is PaletteItem.OpenChat -> store.openChat(item.id)
                                    is PaletteItem.OpenSession -> store.openSession(item.name)
                                    is PaletteItem.OpenTerminal -> terminalVerb.open(item.name)
                                    is PaletteItem.OpenSettings -> store.openSettings(item.categoryId)
                                    is PaletteItem.OpenScratchpad -> {
                                        store.openView(View.SCRATCHPADS)
                                        scope.launch { store.openPad(item.id) }
                                    }
                                    is PaletteItem.OpenProject -> store.openProject(item.id)
                                    // Straight to the browser, not to the pane:
                                    // the row's whole purpose is the address, and
                                    // a palette hit that landed on a list the
                                    // reader then has to search again is a step
                                    // backwards. A URL that will not open is
                                    // copied instead of silently doing nothing.
                                    // The palette only lists openable rows; the
                                    // address is judged again here, as the
                                    // link handler judges every link twice.
                                    is PaletteItem.OpenApp ->
                                        if (AppRules.urlProblem(item.url) != null || !openInBrowser(item.url)) {
                                            store.openView(View.APPS)
                                        }
                                    is PaletteItem.Verb -> when (item.shortcut) {
                                        Shortcut.NEW_ASK -> newChat("ask")
                                        Shortcut.NEW_ACT -> newChat("act")
                                        Shortcut.NEW_LOCAL -> scope.launch {
                                            runCatching { store.startLocalChat() }
                                                .onFailure { store.noteError(it) }
                                        }
                                        Shortcut.VIEW_STATUS -> store.openView(View.STATUS)
                                        Shortcut.VIEW_GARDEN -> store.openView(View.GARDEN)
                                        Shortcut.VIEW_SETTINGS -> store.openView(View.SETTINGS)
                                        Shortcut.VIEW_SCRATCHPADS -> store.openView(View.SCRATCHPADS)
                                        Shortcut.VIEW_PROJECTS -> store.openView(View.PROJECTS)
                                        Shortcut.VIEW_APPS -> store.openView(View.APPS)
                                        // Same gate as the chord: the verb is
                                        // offered from everywhere, and it can
                                        // only do anything in a conversation.
                                        Shortcut.TOGGLE_PAD_PANEL ->
                                            if (padPanelReachable()) store.togglePadPanel() else store.openView(View.SCRATCHPADS)
                                        // Same gate as the chord: a seam that is
                                        // not drawn has nothing to toggle.
                                        Shortcut.TOGGLE_LIST ->
                                            if (Splitter.showsList(store.view.value)) store.toggleList()
                                        else -> Unit
                                    }
                                }
                            },
                        )
                    }
                    // F1, or the Appearance & behaviour row that asks for the same
                    // sheet — one overlay either way, because the key handler has
                    // to know when one is up.
                    val cheatsFromSettings by store.cheatsheet.collectAsState()
                    if (cheatsOpen.value || cheatsFromSettings) {
                        IsOpen(store.open)
                        Cheatsheet {
                            cheatsOpen.value = false
                            store.closeCheatsheet()
                        }
                    }
                }
            }
        }
    }
}

/**
 * EVERY display attached to this desk, in the virtual desktop's own coordinates.
 *
 * `Toolkit.screenSize` used to answer this, and on Windows it reports the PRIMARY
 * monitor rather than the virtual desktop — so a window left on a second screen
 * was judged off-screen at every launch, recentred, and its real position
 * overwritten by the debounced writer. `GraphicsEnvironment` is the only API that
 * knows there is more than one, and each device's `defaultConfiguration.bounds`
 * carries the signed origin the position has to be compared against.
 *
 * Empty on a failure or a headless run, which [WindowLayout.restore] reads as
 * "unknown" and answers by keeping the size and dropping the position.
 */
private fun screens(): List<Screen> = runCatching {
    val env = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
    val tk = java.awt.Toolkit.getDefaultToolkit()
    // The default screen first: an unplaced window opens on it. And each one's
    // WORK AREA - less the taskbar - since a window as tall as the whole screen
    // has its bottom under the taskbar or its title bar off the top (run 4).
    val devices = listOf(env.defaultScreenDevice) + env.screenDevices.filter { it != env.defaultScreenDevice }
    devices.map {
        val gc = it.defaultConfiguration
        val b = gc.bounds
        val i = runCatching { tk.getScreenInsets(gc) }.getOrNull() ?: java.awt.Insets(0, 0, 0, 0)
        Screen(b.x + i.left, b.y + i.top, b.width - i.left - i.right, b.height - i.top - i.bottom)
    }
}.getOrElse {
    runCatching {
        val s = java.awt.Toolkit.getDefaultToolkit().screenSize
        listOf(Screen(0, 0, s.width, s.height))
    }.getOrDefault(emptyList())
}

private fun workingLabel(working: Int, chats: Int): String =
    "$working working" + if (chats > 0) " ($chats chat${if (chats == 1) "" else "s"})" else ""

/** How often the resume detector looks at the two clocks. */
private const val RESUME_TICK_MS: Long = 15_000

// A GLOBAL hotkey — one that summons the window from ANOTHER application — is NOT
// achievable from a plain JVM. Windows needs RegisterHotKey, X11 needs XGrabKey,
// Wayland needs a compositor portal, and the JDK exposes none of the three; every
// library that does it (JNativeHook, JIntellitype) ships native code, which an
// unsigned build on the owner's daily driver has no business loading.
//
// What exists instead, and covers the same need without a native blob in this
// process: the tray icon summons on click, and `huginn://open` summons from
// anywhere — so a desktop-level shortcut bound by the OS itself to run
// `xdg-open huginn://open?view=sessions&id=<name>` (or the Windows equivalent)
// does the job with the OS's own key grabbing. Ctrl+Shift+H below is the HIDE
// half only, and is honest about being in-window.
