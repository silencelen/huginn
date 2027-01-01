package com.silencelen.huginn.desktop

import androidx.compose.runtime.snapshotFlow
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.COLD_REFRESH_LIMIT
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.ClaudeSettings
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.runBounded
import com.silencelen.huginn.data.App
import com.silencelen.huginn.data.AppCreate
import com.silencelen.huginn.data.AppForm
import com.silencelen.huginn.data.AppList
import com.silencelen.huginn.data.Device
import com.silencelen.huginn.data.Round
import com.silencelen.huginn.data.ArchivedSession
import com.silencelen.huginn.data.Scratchpad
import com.silencelen.huginn.data.ScratchpadSaver
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.SettingsSearch
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddyStirs
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.LinkWords
import com.silencelen.huginn.ui.RoundDraft
import com.silencelen.huginn.ui.ARCHIVE_TRANSCRIPT_GONE
import com.silencelen.huginn.ui.ArchiveRules
import com.silencelen.huginn.ui.ModelLabels
import com.silencelen.huginn.ui.WrapUpWatch
import com.silencelen.huginn.ui.ScratchpadRules
import com.silencelen.huginn.ui.ProjectRules
import com.silencelen.huginn.ui.buddy.BirthPapers
import com.silencelen.huginn.ui.buddy.BuddyRise
import com.silencelen.huginn.ui.buddy.BuddyRules
import com.silencelen.huginn.ui.buddy.BuddyVoice
import com.silencelen.huginn.ui.buddy.GardenClose
import com.silencelen.huginn.ui.buddy.GardenVisit
import com.silencelen.huginn.ui.toSchedule
import com.silencelen.huginn.desktop.core.CoreDevice
import com.silencelen.huginn.desktop.core.CoreBoot
import com.silencelen.huginn.desktop.core.CoreDaemonTransport
import com.silencelen.huginn.desktop.desk.DeskAble
import com.silencelen.huginn.desktop.desk.deskBuddyOf
import com.silencelen.huginn.desktop.notify.NavTarget
import com.silencelen.huginn.desktop.ui.common.OpenThings
import com.silencelen.huginn.desktop.ui.shouldProbeApps
import com.silencelen.huginn.desktop.update.BuildInfo
import com.silencelen.huginn.data.DraftBook
import com.silencelen.huginn.data.cleanupApi
import com.silencelen.huginn.data.SentHistory
import com.silencelen.huginn.data.SentTo
import com.silencelen.huginn.ui.AttachmentImageLoader
import com.silencelen.huginn.ui.SkiaImageBytesDecoder
import com.silencelen.huginn.ui.SoundLevels
import com.silencelen.huginn.data.Headroom
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Plan
import com.silencelen.huginn.data.Project
import com.silencelen.huginn.data.ProjectCreated
import com.silencelen.huginn.data.ProjectDashboard
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectManifest
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.data.SpawnOutcome
import com.silencelen.huginn.data.PolishResult
import com.silencelen.huginn.data.RouteBook
import com.silencelen.huginn.data.RouteFailures
import com.silencelen.huginn.data.RouteGuard
import com.silencelen.huginn.data.RouteHealth
import com.silencelen.huginn.data.RouteResolver
import com.silencelen.huginn.data.RestartResult
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.Status
import com.silencelen.huginn.ui.QuickActionRules
import com.silencelen.huginn.data.Usage
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.data.WatchEvent
import com.silencelen.huginn.notify.Fleet
import com.silencelen.huginn.desktop.update.DesktopUpdater
import com.silencelen.huginn.data.OkHttpDaemonTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import com.silencelen.huginn.desktop.update.UpdateState
import com.silencelen.huginn.update.UpdateReminder
import com.silencelen.huginn.ui.DashboardBook
import com.silencelen.huginn.ui.FileDashboardShelf
import java.io.File
import java.time.LocalTime
import com.silencelen.huginn.desktop.update.parkedThrough
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.silencelen.huginn.ui.AppRules
import com.silencelen.huginn.ui.buddy.GardenSounds
import com.silencelen.huginn.ui.system.RowsLit
import kotlinx.coroutines.withTimeoutOrNull

/** Which of the destinations the window is showing. */
enum class View {
    CHATS,
    SESSIONS,
    ROUNDS,
    DEVICES,
    SCRATCHPADS,

    /**
     * Clusters of sessions with roles. Between Sessions and Rounds in the rail's
     * reading, and HIDDEN OUTRIGHT on a daemon that has never heard of them —
     * see [AppStore.projectsAvailable] and `railViews`.
     */
    PROJECTS,

    /** The things huginn makes and hosts itself. Hidden on the same terms. */
    APPS,
    STATUS,

    /** Where the buddy's family lives. Hidden on the same terms, and with the buddy on this computer. */
    GARDEN,
    SETTINGS,
}

/**
 * Whether a freshly-fetched project dashboard is worth putting on screen.
 *
 * ⚠ THE CLOCK IS `generatedAt`, AND IT IS THE ONLY HONEST ONE. It is when the
 * daemon answered this poll — not when the project changed — so two answers
 * carrying the same stamp are the same rollup, re-sent. Adopting one anyway
 * costs a recomposition of a twelve-row table every five seconds for nothing.
 *
 * Three cases are NOT skips and each has cost somebody a frozen screen somewhere:
 *
 *  * NOTHING HELD — the first answer always lands, or the pane never fills.
 *  * A DIFFERENT PROJECT — stamps are per-answer, not per-cluster, so comparing
 *    them across two projects is comparing nothing. Walking from a cluster
 *    answered at T to one whose last answer was also T would show the first
 *    one's numbers under the second one's name.
 *  * NO STAMP AT ALL (`0`) — a daemon that does not send one cannot be skipped
 *    on it, and a client that skipped anyway would draw the first answer forever.
 *
 * And it never goes BACKWARDS: an answer older than the one on screen is a poll
 * that overtook its predecessor, not news.
 */
fun dashboardMoved(held: ProjectDashboard?, fresh: ProjectDashboard): Boolean = DashboardBook.moved(held, fresh)

/**
 * App-level state: navigation, the two lists, the status snapshot, and the watch
 * connection. Detail state (an open chat's live run) lives in [ChatController],
 * which has a lifecycle; this does not.
 *
 * Deliberately not a ViewModel and not a DI graph — one object, constructed once
 * in [main], holding StateFlows the composition reads. The Electron client's
 * equivalent is a zustand store of the same shape, and the phone's is a
 * ViewModel; all three are the same three lists and the same 5s poll, which is
 * the argument for phase 3b lifting the shape itself into `:ui`.
 */
class AppStore(
    val settings: DesktopSettings,
    val presence: Presence,
    val scope: CoroutineScope,
    /**
     * Through huginn core, or this app's own link, for this run (core/CoreBoot.kt).
     * Through the core, the client below holds no token and pins nothing: the core's
     * transport carries every call to the core's /appd proxy, and the core keeps the
     * route book (Settings > Host shows it).
     */
    val link: CoreBoot.Outcome = CoreBoot.Outcome.Direct("not decided (a test)"),
    /**
     * The self-updater. Deliberately NOT handed [settings]' base URL: it pulls
     * from the pinned public GitHub repo (GithubReleases.REPO), because these
     * builds are unsigned and whoever controls the feed controls what runs on
     * this machine — so the source is a compile-time constant, never a setting.
     * It downloads and verifies (sha256); INSTALLING is a button, never a
     * background decision. A parameter only so a test can drive its state.
     */
    val updater: DesktopUpdater = DesktopUpdater(),
) {
    /**
     * The core carries the traffic - from the start (the link above), or from the
     * moment setup paired it ([connectThroughCore]): the client reads this per
     * request, so the move needs no restart.
     */
    private val _viaCore = kotlinx.coroutines.flow.MutableStateFlow(link as? CoreBoot.Outcome.ViaCore)
    val viaCoreState: kotlinx.coroutines.flow.StateFlow<CoreBoot.Outcome.ViaCore?> = _viaCore
    val viaCore: CoreBoot.Outcome.ViaCore? get() = _viaCore.value

    /** Where huginn core listens on this machine (it may not be running). */
    private val coreSocket: java.nio.file.Path? = (link as? CoreBoot.Outcome.ViaCore)?.socket
        ?: com.silencelen.huginn.desktop.core.CorePaths.socket()

    /**
     * Setup's token step (owner rule 2026-10-16: the desktop's enroller configures
     * the CORE): pair huginn core with this app's address and [token] - the core
     * proves them and keeps the token in its own store - give it this app's other
     * addresses, prove a request through it, and move this run onto it. Only then
     * is this app's own copy of anything cleared.
     */
    suspend fun connectThroughCore(token: String, atBoot: Boolean = true): Result<String> = runCatching {
        val socket = checkNotNull(coreSocket) { "huginn core cannot run here: this system has no place for its socket." }
        val core = com.silencelen.huginn.desktop.core.CoreClient(socket)
        // Not answering is something to FIX here, not a place to send anyone:
        // the "first screen" this used to point at sits under the setup window.
        val setup = com.silencelen.huginn.desktop.core.CoreSetup
        val st = setup.bringUp(setup.steps(core, atBoot)).getOrThrow()
        check(!com.silencelen.huginn.update.Semver.isNewer(CoreBoot.MIN_CORE, st.version)) {
            "huginn core ${st.version} is older than ${CoreBoot.MIN_CORE}. In a terminal, huginn update brings it up to date."
        }
        val book = settings.routeBookNow()
        val url = book.activeUrl.ifBlank { settings.baseUrlNow() }
        check(url.isNotBlank()) { HuginnClient.NO_ROUTE }
        check(token.isNotBlank()) { "No token yet. Paste the one from your server into the box above." }
        // Another token is another server: nothing asked of one server's buddy is asked of the next one's, nor told to its garden.
        buddy.leave()
        garden.leave()
        core.pair(url, token.trim())
        for (r in book.routes) {
            if (r.url != url) runCatching { core.addRoute(r.url, r.name, r.kind.name.lowercase().let { if (it == "local") "custom" else it }) }
        }
        check(core.appdThroughCore()) { "huginn core has the token now, but your server has not answered through it yet. Try again in a moment." }
        val now = core.status()
        settings.clearOwnCredentials()
        _viaCore.value = CoreBoot.Outcome.ViaCore(socket, now.version, now.url, "paired in setup")
        buddy.forget()
        queuedDrafts.clear()
        roundEdits.clear()
        "Connected to your server at ${now.url}. huginn core keeps the token."
    }

    /** Whether [connectThroughCore] would set huginn core up as a service: one that answers already is left as it is. */
    suspend fun connectWouldSetUpService(): Boolean = withContext(Dispatchers.IO) {
        val setup = com.silencelen.huginn.desktop.core.CoreSetup
        setup.wouldSetUpService() && coreSocket?.let { s -> runCatching { com.silencelen.huginn.desktop.core.CoreClient(s).status() }.isSuccess } != true
    }

    /**
     * A run that began while no core answered, and with no token of its own, has no link; when the core comes up it is this run's from
     * then on. Without this the screen that starts the core led to an app with "no token set" until it was started again.
     */
    private suspend fun joinCoreWhenItComes() {
        coreDevice.gate.collect { gate ->
            if (gate != com.silencelen.huginn.desktop.core.CoreGate.READY || viaCore != null || settings.tokenNow().isNotBlank()) return@collect
            if (System.getenv("HUGINN_DESKTOP_DIRECT") == "1") return@collect
            val found = runCatching { CoreBoot.join(CoreBoot.opsFor(coreSocket ?: return@collect)) }.getOrNull() ?: return@collect
            if (viaCore == null) _viaCore.value = found
        }
    }

    /** No core carries this run and it has no token: nothing here can work until setup's second step is done. */
    val notConnected: Flow<Boolean> = combine(_viaCore, settings.token) { via, token -> via == null && token.isBlank() }



    /**
     * Whether this desktop can ACTUALLY deliver a notification right now — set from
     * [main] once the notifier has been chosen (it does not exist at construction).
     * Default true so the claim is never accidentally suppressed before it is wired;
     * Main narrows it to `notifier.canDeliver()`.
     *
     * This is the third half of the claim that used to be missing: the presence and
     * the setting were consulted, but never whether a real [Notifier] backs them. A
     * machine that resolved to `NoNotifier` (no tray, no libnotify) still claimed the
     * route while every "needs you" fell on the floor and the Telegram fallback stayed
     * held back.
     */
    var canDeliver: () -> Boolean = { true }

    /**
     * ONE client for the whole app. The notify claim rides on a request header,
     * so it is read per-request from [Presence] rather than fixed at construction
     * — that is the only way an answer given now can reflect a desk that emptied
     * five minutes ago.
     *
     * `notifyEnabled && present && canDeliver`, and all three halves matter:
     * notifications turned off means this client is not a route no matter who is
     * sitting here, a claim made while nobody is looking suppresses the Telegram
     * fallback that would have reached the owner, and a claim made when nothing can
     * render suppresses it just as silently.
     */
    val client = HuginnClient(
        baseUrlProvider = { if (viaCore != null) CoreDaemonTransport.APPD_BASE else settings.baseUrlNow() },
        tokenProvider = { if (viaCore != null) "" else settings.tokenNow() },
        clientIdProvider = { settings.clientIdNow() },
        canNotifyProvider = { settings.notifyEnabledNow() && presence.present.value && canDeliver() },
        // ⚠⚠ THE ROUTE WITNESS IS STAMPED HERE, NOT BY THE CALLERS. See
        // [RouteWitness] for the measurement: every ordinary poll went through
        // this route and the row still aged, because `noteRouteReached()` was
        // reachable only from the success branch of `/v1/status`, which nothing
        // outside the Status pane ever asks for. The OkHttp engine is the one
        // place every response passes, so the rule is applied once instead of at
        // each of a dozen call sites — which is the shape that produced the bug.
        //
        // An APPLICATION interceptor, not a network one: it must also see the
        // responses that came from a cached or re-used connection, and it must
        // see a streamed body's headers the moment they land rather than when the
        // watch stream finally ends. It reads the response and returns it
        // untouched.
        //
        // ⚠ THROUGH THE TRANSPORT, NOT AS AN ENGINE (docs/dev/protocol-tls.md). This used to
        // be a bare `OkHttp.create { … }` — an engine trusting the system CAs and
        // nothing about huginn, which since 3.11 would carry the bearer to any
        // certificate. The transport's hook runs before it installs the pinning
        // trust manager, so the interceptor rides along without being able to
        // weaken it.
        // Through the core: the core picks the address and proves it, so there is
        // no route of this app's own to witness.
        coreTransport = coreSocket?.let { CoreDaemonTransport(it) },
        useCore = { _viaCore.value != null },
        note = { com.silencelen.huginn.desktop.diag.AppLog.warn("link", it) },
        transport = OkHttpDaemonTransport {
            addInterceptor { chain ->
                val response = chain.proceed(chain.request())
                noteRouteReached(chain.request().url.toString(), response.code)
                response
            }
        },
    )

    // ------------------------------------------------------------ update notice
    //
    // The updater parks a verified file and stops; these decide who is TOLD.
    // The rule is `UpdateReminder` in :core; this is its inputs: the parked
    // state, "Later" (this run only, so it lives here and nowhere on disk),
    // and the two persisted answers in DesktopSettings.

    private val _updateLater = MutableStateFlow<String?>(null)

    /** The version put off with Later, this run only: a relaunch clears it, which is what Later means. */
    val updateLater: StateFlow<String?> = _updateLater.asStateFlow()

    fun updateLater(version: String) { _updateLater.value = version }

    /** "Don't remind me": that version stays quiet everywhere until a newer one lands. */
    fun updateSilence(version: String) = settings.setUpdateSilencedVersion(version)

    /** Settings > Updates: reminders back on for whatever is parked. */
    fun updateUnsilence() = settings.setUpdateSilencedVersion(null)

    /**
     * The parked update as the announcing surfaces see it: the last
     * [UpdateState.Ready], KEPT THROUGH A RE-CHECK ([parkedThrough]).
     *
     * ⚠ THE UPDATER READS `Checking` EVERY FOUR HOURS, and for as long as GitHub
     * takes to answer. Read straight off `updater.state`, the card and the rail
     * dot vanished on every tick and came back when the pass settled — a notice
     * that blinks out is one the reader learns to doubt (owner, 2026-11-01). The
     * pass itself keeps the parked file (`DesktopUpdater.check` re-settles it),
     * so the surfaces keep the version until the pass says otherwise.
     */
    private val updateParked: StateFlow<UpdateState.Ready?> = updater.state
        .runningFold(null as UpdateState.Ready?) { held, state -> parkedThrough(held, state) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** The verified update the lists announce with a card (UpdateReminder.show), or null. */
    val updateNotice: StateFlow<UpdateState.Ready?> = combine(
        updateParked, _updateLater, settings.updateSilencedVersion, settings.updateNotify,
    ) { parked, later, silenced, notify ->
        parked?.takeIf { UpdateReminder.show(it.version, later, silenced, notify) }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * The verified update the quiet marks name — the rail dot and the tray row
     * (UpdateReminder.mark): Later leaves them, the switch and Don't remind me
     * take them down.
     */
    val updateMark: StateFlow<UpdateState.Ready?> = combine(
        updateParked, settings.updateSilencedVersion, settings.updateNotify,
    ) { parked, silenced, notify ->
        parked?.takeIf { UpdateReminder.mark(it.version, silenced, notify) }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * "Quit, when you can" — asked for from a view, which cannot do it itself.
     *
     * Only the application scope ends this process properly: Main's `quit`
     * releases the tmux size lease, flushes the landing position and closes the
     * notifier and the single-instance socket, and none of those are reachable
     * from a screen. The self-updater's "Install and restart" needs exactly
     * that, because the installer it has just started cannot replace files this
     * process holds open.
     *
     * A latch and not an event: it is one-way and terminal, so a collector that
     * arrives a frame late must still see it rather than miss the only emission.
     */
    private val _quitRequested = MutableStateFlow(false)
    val quitRequested: StateFlow<Boolean> = _quitRequested.asStateFlow()

    fun requestQuit() { _quitRequested.value = true }

    /**
     * "Install and restart", OFF the window's thread. It used to run in the click
     * handler, and a portable install unpacks the whole app before it returns: the
     * window froze with no sign of life, and a second click queued a second install
     * (2026-10-31). Now the click returns at once, [DesktopUpdater.installing]
     * draws the overlay while the work runs, and the app quits when the install
     * took - or, when it did not, opens the Updates page, where the reason is.
     */
    fun installUpdate(openUpdatesOnFailure: Boolean = true) {
        if (updater.installing.value != null) return
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val quit = com.silencelen.huginn.desktop.update.installThenQuit(install = updater::install, quit = ::requestQuit)
            if (!quit && openUpdatesOnFailure) openSettings("updates")
        }
    }

    /**
     * The keyboard cheat sheet, asked for from somewhere other than F1.
     *
     * Settings' *Appearance & behaviour* has a row into it, and the sheet is an
     * overlay the WINDOW owns (the key handler has to know one is up, or
     * shortcuts navigate the app behind it). A flag here is how a pane deep in
     * the frame asks for it without the window handing a callback down six
     * levels — the same shape `quitRequested` already uses.
     */
    private val _cheatsheet = MutableStateFlow(false)
    val cheatsheet: StateFlow<Boolean> = _cheatsheet.asStateFlow()

    fun openCheatsheet() { _cheatsheet.value = true }
    fun closeCheatsheet() { _cheatsheet.value = false }

    /**
     * The tmux size lease, held at APP level because its release paths do not
     * share a lifetime: leaving a session view is a composition event, minimizing
     * is a window event, and being killed is neither. A per-view owner could only
     * ever answer the first of those.
     */
    val paneLease = PaneLeaseHolder(client, scope)

    /**
     * Unsent composer text, for every target at once.
     *
     * APP level, and for the same reason as the lease: the flush that matters
     * happens as a view is torn down, so a book owned by that view would be
     * cancelled at the exact moment it had work to do.
     */
    val drafts = DraftBook(settings, scope)

    /** What has been sent from here and is not with the server yet, whatever is open by then. */
    val underWay = UnderWay { _sessions.value.takeIf { _sessionsLoaded.value } }

    /** The conversation that was opened last has the keyboard in its message box, once that is there. */
    val keyboard = KeyboardWish()

    /** What the verbs of rows, headers and the palette ask before they do something. The window draws it ([Shell]). */
    val asking = com.silencelen.huginn.desktop.ui.Asking()

    /** Sent-message history per target, for the composers' Up/Down recall. */
    val sentHistory = SentHistory(settings, scope)

    /**
     * Thumbnails for photo attachments in chat history, AND for image files an
     * answer names. App level so decoded bitmaps survive scrolling and view
     * switches; provided to the shared transcript renderer via
     * [com.silencelen.huginn.ui.LocalAttachmentImages].
     *
     * Two fetchers because they are two routes with two different keys — see
     * `AttachmentImageLoader.loadPath`. Against a daemon with no
     * `/v1/files/image` the second one simply 404s into the negative cache.
     */
    val attachmentImages = AttachmentImageLoader(
        fetch = { client.uploadBytes(it) },
        decoder = SkiaImageBytesDecoder(),
        fetchPath = { path, session -> client.imageBytes(path, session) },
        // And a third: an app's favicon, keyed on its id and version. Against a
        // daemon with no icon route it 404s into the negative cache and the row
        // draws its initial-letter tile.
        fetchIcon = { id -> client.appIconBytes(id) },
        // And a fourth: an image Claude sent (send_file), by outbox id.
        fetchOutbox = { id -> client.outboxBytes(id) },
    )

    /** Download and Open for a file Claude sent; provided to the transcript as LocalSentFiles. */
    val sentFiles = DesktopSentFiles({ client })

    init {
        current = this
    }

    // ------------------------------------------------------------ navigation

    /**
     * WHERE THE LAST SESSION LEFT OFF, read synchronously — [DesktopSettings]
     * parses its file in its own constructor, so there is nothing to await and the
     * first composition draws the right view rather than snapping to it a frame
     * later. First run lands on Sessions; see [Landing] for why that is the
     * default and why Status and Settings are not remembered.
     */
    private val _view = MutableStateFlow(settings.lastViewNow())
    val view: StateFlow<View> = _view.asStateFlow()

    private val _chatId = MutableStateFlow<String?>(null)
    val chatId: StateFlow<String?> = _chatId.asStateFlow()

    private val _sessionName = MutableStateFlow<String?>(null)
    val sessionName: StateFlow<String?> = _sessionName.asStateFlow()

    /**
     * The conversation this pane was showing when it ended, for the card that
     * says so. Null once the reader has moved on. See [noteSessionEnded].
     */
    /** [waiting]: messages Claude had not got; [typed]: what stood in the box and was not sent. */
    data class EndedSession(val name: String, val title: String?, val atMs: Long, val waiting: List<String> = emptyList(), val typed: String = "")

    private val _sessionEnded = MutableStateFlow<EndedSession?>(null)
    val sessionEnded: StateFlow<EndedSession?> = _sessionEnded.asStateFlow()

    /** Settings, at one of its rows, with that marked. The page about the server's storage is put away: it stands where the rows are. */
    fun openSetting(itemId: String) {
        val category = SettingsCatalog.categoryOf(itemId)
        category?.items?.firstOrNull { it.id == itemId }?.let {
            openStorage(false)
            settingsPane.openHit(SettingsSearch.Hit(it, category, 0))
        }
        openView(View.SETTINGS)
    }

    /** Settings, at a named drawer — the palette's door, and the only one. */
    fun openSettings(categoryId: String) {
        settingsPane.open(categoryId)
        openView(View.SETTINGS)
    }

    /** Settings, at how the buddy lives here, with the first of that marked. */
    fun openBuddySettings() = openSetting(BUDDY_ROW)

    /** ⚠ Before something else is opened: keys that wait are for what is open now. A notification opens a session, too, and is no click in the window. */
    fun keysFirst() { if (java.awt.EventQueue.isDispatchThread()) keyboard.drawn.settles() }

    /** Does [what] on the window's thread, in a turn of its own. ⚠ In the middle of Compose's round of tasks, where a coroutine of a view is, no key can be done first. */
    suspend fun inTurn(what: () -> Unit) = suspendCancellableCoroutine<Unit> { done -> keyboard.ahead.turn { done.resumeWith(runCatching(what)) } }

    fun openView(v: View) {
        keysFirst()
        // A SEARCH IS A WAY IN, NOT A STATE OF THE APP. Leaving Settings with
        // "token" still in the field would bring the reader back to a filtered
        // list next time and read as ten drawers having gone missing.
        if (_view.value == View.SETTINGS && v != View.SETTINGS) settingsPane.query = ""
        if (_view.value != v) keyboard.asks(null)
        if (v == View.GARDEN && _view.value != v) beforeGarden = _view.value
        _view.value = v
        // Status is the one view the 5s list poll does not already feed, so
        // arriving on it would otherwise show an empty screen for up to five
        // seconds — indistinguishable from a daemon that is not answering.
        if (v == View.STATUS) scope.launch { refreshStatus() }
        // The same argument for the two Wave 3 panes, whose per-project and
        // per-host calls are deliberately NOT in the list poll: arriving on a
        // folded-open tree or an apps list that fills five seconds later looks
        // exactly like a feature that is not working.
        if (v == View.PROJECTS) scope.launch { refreshProjectMembers(); refreshProjectDashboard() }
        if (v == View.APPS) scope.launch { refreshApps() }
    }
    /**
     * Settings' own navigation: which drawer is open, what is typed in its search
     * field, and the row a hit marked on arrival.
     *
     * HELD HERE, beside [view] and [chatId], because it is the same kind of thing
     * — where the reader is — and because three call sites need it: the list
     * pane, the detail pane, and the command palette's "Settings · Usage &
     * headroom" rows, which are not inside the frame at all. A `remember` in the
     * shell would have been invisible to the third.
     */
    val settingsPane by lazy {
        com.silencelen.huginn.desktop.ui.settings.SettingsPaneState(
            settings.settingsSectionNow(),
            settings::setSettingsSection,
        )
    }

    fun openChat(id: String?) { keysFirst(); _view.value = View.CHATS; showChat(id) }

    /**
     * Has [make] a chat, and opens it: unless whoever asked for it is at something else by then, for nobody is taken away from what they are
     * writing. What was typed for it ([early]) is in its message box, or in its draft. ⚠ Whoever hears the key or the click calls
     * [KeyboardWish.ahead]`.begins()` there and then: by the time this runs, somewhere else, two letters may have been typed.
     */
    suspend fun openNewChat(early: Early = keyboard.ahead.claims(), make: suspend () -> Chat): Chat =
        opensNew(early, NEW_CHAT, make, { DraftBook.chatKey(it.id) }) { openChat(it.id) }

    /** The same for a session: [make] answers with the name that it has. */
    suspend fun openNewSession(early: Early = keyboard.ahead.claims(), make: suspend () -> String): String =
        opensNew(early, NEW_SESSION, make, DraftBook::sessionKey) { openSession(it) }

    private suspend fun <T> opensNew(early: Early, kept: String, make: suspend () -> T, key: (T) -> String, open: (T) -> Unit): T {
        early.claimed = true
        val made = try { make() } catch (t: Throwable) {
            refused[kept] = LinkWords.of(t, "The server did not answer")
            keyboard.ahead.lingers(early, kept)
            throw t
        }
        // What was typed for one that could not be made was meant for the next.
        drafts[kept].takeIf { it.isNotEmpty() }?.let { drafts.clear(kept); leaves(key(made), it) }
        val waits = keyboard.waitsFor(early)
        if (!waits) keyboard.ahead.over(early)
        keyboard.ahead.binds(early, key(made))
        if (waits) open(made)
        return made
    }

    private val refused = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** What was written for something that is not there any more, until somebody has read that. */
    val notSent get() = drafts.notSent

    /** Words that found no message box: at the end of the draft of what they were typed for. */
    private fun leaves(key: String, words: String, goesOn: Boolean = false) {
        if (key.startsWith(ENDED)) {
            val name = key.removePrefix(ENDED); val card = _sessionEnded.value
            // ⚠ Only while somebody can see it: it goes with the next thing that is opened there, and nobody had read the words.
            if (card?.name == name && _view.value == View.SESSIONS && _sessionName.value == null) _sessionEnded.value = card.copy(typed = card.typed + words)
            else saysEnded(name, words)
            return
        }
        val had = drafts[key]
        drafts.set(key, if (goesOn || had.isEmpty() || had.last().isWhitespace()) had + words else "$had\n$words")
        // The dialog for a new session shows it itself.
        val next = when { key == NEW_CHAT -> "chat"; key == NEW_SESSION && keyboard.ahead.front() == null -> "session"; else -> return }
        noteAction("${refused[key]?.trimEnd('.') ?: "The $next could not be made"}. What you typed is kept for the next new $next: “${words.take(60)}${if (words.length > 60) "…" else ""}”")
    }

    /**
     * The session [name] has ended, and nobody can see a draft of it any more. What was in its box is on the card that says so, and so is what
     * somebody is typing just now, up to their next pause. It is for no other session. The answer puts it there, once the card is.
     */
    private fun keepsWords(name: String): () -> Unit {
        val key = DraftBook.sessionKey(name)
        val typing = keyboard.ahead.typesFor(key)
        // With what no box has shown yet.
        val words = drafts[key] + keyboard.drawn.ends(key) + if (typing) keyboard.ahead.ends() else ""
        drafts.clear(key); keyboard.forgets(key)
        return {
            if (words.isNotBlank()) leaves(ENDED + name, words)
            if (typing) keyboard.ahead.run { lingers(begins(), ENDED + name) }
        }
    }

    /** [words] were for the session [name], which is over. They are said until somebody has read them. */
    fun saysEnded(name: String, words: String) = notSent.says("“$name” has ended. What you typed for it was not sent:", words)

    /**
     * [words] were sent from [desk] to the session [to], and did not go, for the reason [why]. They are in its box again, or in its draft. Where there is no such session any more nobody would
     * see them there, and where the next one has its name they are not for that: they are said instead.
     *
     * @return whether its box has them
     */
    suspend fun cameBack(desk: Desk, words: String, to: SentTo, why: Throwable): Boolean {
        if (desk.deleted) return false
        // The list decides. But not before the words are in the box that somebody is looking at, where nothing says that it is not there any more.
        if (desk.open && to.name == desk.name && !SentTo.notThere(why) && !to.nameTaken(_sessions.value)) { desk.back(words); return true }
        var list: List<Session>? = null
        refreshSessions { client.sessions(preview = true).also { list = it } }
        // Where it is known that the next one has its name, that one has the words only if it is seen to be the same after all.
        val next = desk.past || SentTo.replaced(why)
        val now = if (next && (to.born == null || list == null)) null else to.nameIn(list ?: _sessions.value)
        if (now == desk.name) { desk.back(words); return true }
        if (now == null) saysEnded(desk.name, words) else notSent.says("“${desk.name}” is called “$now” now. What you typed for it was not sent:", words)
        return false
    }

    /** The names that this app gives just now, by the old one: true once the server has given it and everything has gone along, false where it has not. */
    private val renames = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    /** Does [what], which gives the session [name] another name and has what belongs to it go along. */
    suspend fun renames(name: String, what: suspend () -> Unit) {
        val done = CompletableDeferred<Boolean>().also { renames[name] = it }
        try { what(); done.complete(true) } finally { renames.remove(name, done); done.complete(false) }
    }

    /**
     * The server knows no session [name] any more, which is open here. ⚠ THAT DOES NOT SAY THAT [it] IS OVER: this app may have given it another name just now, and hear that it has it only
     * after this, or another device may have. Then it is open under that one, and what somebody has written there is in its box. Somebody may open another one while the server is asked: then
     * that stays open, and what was written for this one goes along all the same, or is said.
     *
     * @return false where it is over
     */
    suspend fun goesOn(name: String, it: SentTo?): Boolean {
        if (renames[name]?.await() == true) return true
        // Nobody gives a project's own sessions another name.
        if (it?.born == null || _sessionName.value != name || _projectMember.value == name) return false
        val had = drafts.drafts.value
        // ⚠ Not in the scope of its view, which ends with that.
        return scope.async {
            val now = runCatching { client.sessions(preview = true) }.getOrNull()?.let(it::nameIn)?.takeIf { it != name }
            inTurn {
                if (now == null) { if (_sessionName.value != name) keepsWords(name)(); return@inTurn }
                // As when it is renamed here (Shell.kt). What stood under that name before is of an older one.
                keysFirst(); underWay.renamed(name, now)
                val from = DraftBook.sessionKey(name); val to = DraftBook.sessionKey(now)
                drafts.move(from, to, old = had[to].orEmpty()); sentHistory.move(from, to); queuedDrafts.move(name, now); calls(name, now)
                if (_sessionName.value == name) openSession(now)
            }
            now != null
        }.await()
    }

    /** The same for a chat, whose draft has them by then: where it was deleted on another device meanwhile, nobody can open that. */
    suspend fun cameBackTo(desk: Desk) {
        fun seen() = desk.open || desk.deleted
        if (seen() || (runCatching { client.chat(desk.name) }.exceptionOrNull() as? HuginnClient.HuginnException)?.code != 404) return
        // ⚠ On the desk's thread: the next message may come back there just now, and would go with a draft that was read before it.
        withContext(desk.thread) {
            val words = if (seen()) "" else drafts[desk.key].also { drafts.clear(desk.key) }
            if (words.isNotBlank()) notSent.says("“${desk.title}” has been deleted. What you typed for it was not sent:", words)
        }
    }

    init {
        keyboard.ahead.leave = ::leaves
        keyboard.drawn.leave = { key, words -> leaves(key, words, goesOn = true) }
        keyboard.ahead.later = { ms, does -> scope.launch { delay(ms); does() } }
    }

    /** The list of sessions itself, on screen also where the window folds it away. What is open beside it stays open. */
    fun openSessionList() {
        openView(View.SESSIONS)
        if (listCollapsedNow()) revealList()
    }

    /**
     * Put [id] in the chat pane, and let go of the one that was there.
     *
     * Every move off a chat comes through here — another chat, Escape, the
     * Alt+arrow walk — so this is the one place that can see a chat being LEFT,
     * and a chat left empty is deleted rather than kept as a blank row in the
     * list. [ChatRules.leftEmpty] decides from the list's row and the draft;
     * the daemon checks the message log again before deleting anything.
     */
    private fun showChat(id: String?) {
        val leaving = _chatId.value
        _chatId.value = id
        keyboard.asks(id?.let(DraftBook::chatKey))
        if (leaving == null || leaving == id) return
        // Its first message waits for a file, or has not got there yet: it is not empty, and would be deleted under that.
        if (DraftBook.chatKey(leaving) in underWay) return
        val row = _chats.value.firstOrNull { it.id == leaving }
        if (!com.silencelen.huginn.ui.ChatRules.leftEmpty(row, drafts[DraftBook.chatKey(leaving)])) return
        scope.launch {
            // A refusal (409: something arrived in it) or a 404 (already gone)
            // leaves the list as the next poll finds it; neither is the
            // reader's problem, so neither is reported.
            runCatching { client.deleteChatIfEmpty(leaving) }
            refreshChats()
        }
    }
    fun openSession(name: String?) {
        keysFirst()
        _view.value = View.SESSIONS
        // ⚠ THE ARCHIVE LETS GO. Both take the same detail half, and a live
        // session opened while an archive was up would otherwise be drawn
        // underneath a read-only conversation that is still claiming the pane.
        _archiveRead.value = null
        // And so does the ended card, which is about the LAST conversation this
        // pane held. Navigating anywhere is the reader having moved on; only
        // [noteSessionEnded] puts it back, and it does so after this call.
        _sessionEnded.value = null
        _sessionName.value = name
        keyboard.asks(name?.let(DraftBook::sessionKey))
    }

    /** The session whose question somebody wants to see, until its view shows it. */
    private val _questionWanted = MutableStateFlow<String?>(null)
    val questionWanted: StateFlow<String?> = _questionWanted.asStateFlow()

    /** Leads to the question that waits in session [name]: opens that where it is not open yet, on the tab that has it. */
    fun showsQuestion(name: String) {
        _questionWanted.value = name
        val open = if (_view.value == View.PROJECTS) projectMember.value else _sessionName.value.takeIf { _view.value == View.SESSIONS }
        if (open != name) openSession(name)
    }
    fun questionShown(name: String) { _questionWanted.compareAndSet(name, null) }

    /**
     * The session the reader was READING has ended.
     *
     * ⚠⚠ IT USED TO JUST VANISH. `SessionView` closed itself on `gone` and the
     * detail pane fell back to the first-run empty state — "No session open /
     * Every tmux session on the host is on the left…" plus the keyboard hints —
     * on top of a transcript somebody was in the middle of reading. Nothing said
     * the session had ended, and a wrapped-up session is not archived (only
     * `Archive…` writes a row), so the conversation was not reachable from the
     * UI at all afterwards. A pane that was showing a conversation owes an
     * account of where it went.
     *
     * The moment is stamped because the answer is not final yet: a graceful
     * archive lands its row a few seconds later, and the card upgrades itself to
     * carry the transcript and the resume command when it does. See
     * [com.silencelen.huginn.desktop.ui.common.archiveFor].
     */
    fun noteSessionEnded(name: String, title: String?, waiting: List<String> = emptyList()) {
        val keeps = keepsWords(name)
        // ⚠ A PROJECT MEMBER'S SESSION CLOSES ONTO ITS PROJECT (2026-12-05). Left
        // set, the member was mounted again on every return to Projects: a 404,
        // thrown to Sessions, and again. That was the loop. The dashboard row
        // says "ended", and when.
        if (_projectMember.value == name) {
            _projectMember.value = null
            if (_view.value == View.PROJECTS) return keeps()
        }
        openSession(null)
        _sessionEnded.value = EndedSession(name, title, System.currentTimeMillis(), waiting)
        keeps()
    }

    /** The reader has read it. */
    fun clearSessionEnded() { _sessionEnded.value = null }

    /** The page the garden was opened from. */
    private var beforeGarden = View.CHATS
    private fun isOffered(v: View) = when (v) {
        View.PROJECTS -> projectsAvailable.value == true
        View.APPS -> appsAvailable.value == true
        View.SCRATCHPADS -> padsAvailable.value == true
        else -> true
    }

    /** Escape: let go of what is selected, then close the open item, or fall back to the chats list. */
    fun back() {
        if (buddyRound.back() || buddyRise.back()) return
        keyboard.ahead.leaves()
        if (selections.letsGo(_view.value)) return
        when (_view.value) {
            View.CHATS -> if (_chatId.value != null) showChat(null)
            View.SESSIONS -> if (_sessionName.value != null) { keyboard.asks(null); _sessionName.value = null }
            // TWO STEPS OUT, in the order they were taken in: a member's session
            // first, then the project. Escape from a member landing back on the
            // tree would skip the dashboard the reader came through.
            View.PROJECTS -> when {
                _projectMember.value != null -> _projectMember.value = null
                _projectId.value != null -> openProject(null)
                else -> _view.value = View.CHATS
            }
            // The card at its foot, then the room, then the garden, and then back to where they came from.
            View.GARDEN -> if (!gardenVisit.back()) openView(beforeGarden.takeIf(::isOffered) ?: View.CHATS)
            View.ROUNDS -> if (!roundEdits.leaves()) _view.value = View.CHATS
            else -> _view.value = View.CHATS
        }
    }

    /**
     * Move through the list the current view is showing. Bound to Alt+arrow
     * rather than the bare arrows precisely so it keeps working while the
     * composer has focus — walking chats without first clicking out of what you
     * were typing is the whole point.
     */
    fun stepList(delta: Int) {
        when (_view.value) {
            View.CHATS -> {
                val list = _chats.value
                val i = com.silencelen.huginn.desktop.ui.stepIndex(
                    list.indexOfFirst { it.id == _chatId.value },
                    list.size,
                    delta,
                )
                list.getOrNull(i)?.let { showChat(it.id) }
            }
            View.SESSIONS -> {
                val list = _sessions.value
                val i = com.silencelen.huginn.desktop.ui.stepIndex(
                    list.indexOfFirst { it.name == _sessionName.value },
                    list.size,
                    delta,
                )
                list.getOrNull(i)?.let { _sessionName.value = it.name; _sessionEnded.value = null; keyboard.asks(DraftBook.sessionKey(it.name)) }
            }
            else -> Unit
        }
    }

    // ------------------------------------------------------ the window's width

    /**
     * How wide the frame turned out to be, in dp, as the shell's own
     * `BoxWithConstraints` measured it.
     *
     * HELD HERE RATHER THAN IN [settings] because it is not a setting: nothing
     * about it is remembered, and it changes sixty times a second while a window
     * is being dragged. It lives in the store because THREE places have to agree
     * about it — the shell that draws the panes, the window's key handler (Ctrl+B
     * must mean the same thing the notch means), and the page panel's fit check.
     * Two of those are outside the composition, which is why the number has to
     * come back out of it.
     */
    private val _frameWidthDp = MutableStateFlow(WindowLayout.DEFAULT_W.toFloat())
    val frameWidthDp: StateFlow<Float> = _frameWidthDp.asStateFlow()

    /**
     * "Show me the list anyway, on this narrow window."
     *
     * In memory, never written to the settings file, and dropped the moment the
     * window is wide enough to have its own opinion again — see [noteFrameWidth].
     * Persisting it would be the auto-collapse quietly overwriting the very
     * preference it exists to leave alone.
     */
    private val _listRevealed = MutableStateFlow(false)
    val listRevealed: StateFlow<Boolean> = _listRevealed.asStateFlow()

    /** How large the frame's text is, 1 as it was designed: the list folds sooner beside larger text ([Responsive.foldBelow]). */
    private val _frameText = MutableStateFlow(1f)

    private fun compactNow(list: Float = settings.listWidth.value) = Responsive.compact(_frameWidthDp.value, list, _frameText.value)

    /** Called by the frame on every measured width, and when its text gets another size. */
    fun noteFrameWidth(dp: Float, text: Float = _frameText.value) {
        if (dp == _frameWidthDp.value && text == _frameText.value) return
        val wasCompact = compactNow()
        _frameWidthDp.value = dp
        _frameText.value = text
        // Leaving compact hands the persisted answer back, so the reveal must not
        // survive the trip: a window widened to 1440 would otherwise be showing a
        // list its own settings say is shut, and the notch would need TWO presses
        // to agree with what is on screen.
        _listRevealed.value = Responsive.keepReveal(
            _listRevealed.value, wasCompact, compactNow(),
        )
    }

    private var lastListWidth: Float? = null

    /**
     * Called by the frame when the persisted list width changes: the fold
     * threshold moves with it, so a reveal made under the old threshold must
     * be judged against both, exactly as a width change is.
     */
    fun noteListWidth(dp: Float) {
        val before = lastListWidth ?: dp
        lastListWidth = dp
        if (before == dp) return
        _listRevealed.value = Responsive.keepReveal(
            _listRevealed.value, compactNow(before), compactNow(dp),
        )
    }

    /**
     * The notch, and Ctrl+B. ONE verb, because the two must not diverge.
     *
     * On a window wide enough to hold both panes this is the persisted flag it
     * always was. On a narrow one it flips the in-memory reveal instead — the
     * reader gets their list, and the remembered preference is untouched.
     */
    fun toggleList() {
        if (compactNow()) _listRevealed.value = !_listRevealed.value
        else settings.toggleListCollapsed()
    }

    /** Put the pane back on screen, wherever it is being hidden from. */
    fun revealList() {
        settings.setListCollapsed(false)
        _listRevealed.value = true
    }

    /** Is the list pane shut right now, by any of the three things that shut it. */
    fun listCollapsedNow(): Boolean = Responsive.listCollapsed(
        persisted = settings.listCollapsedNow(),
        compact = compactNow(),
        revealed = _listRevealed.value,
    )

    /** What the list pane is really drawn at, window included. */
    fun listWidthNow(): Float = Responsive.listWidth(settings.listWidth.value, _frameWidthDp.value)

    // ---------------------------------------------------------------- data

    private val _chats = MutableStateFlow<List<Chat>>(emptyList())
    val chats: StateFlow<List<Chat>> = _chats.asStateFlow()

    /** The host's scheduled work. Polled with the lists, because the rail shows its count. */
    private val _rounds = MutableStateFlow<List<Round>>(emptyList())
    val rounds: StateFlow<List<Round>> = _rounds.asStateFlow()

    /** Machines enrolled with the daemon, including this one once it is offered. */
    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    /**
     * This machine's device, as `huginn core` runs it. The app no longer runs
     * work itself (docs/design/core.md P1): the core is a per-user service
     * that starts at boot, and this is the door to it.
     */
    val coreDevice: CoreDevice by lazy { CoreDevice(scope, settings) }

    /** Kept under its old name for the call sites: makes sure the door is open. */
    fun syncDeviceRunner() = coreDevice.start()

    // ------------------------------------------------------------ scratchpads

    private val _pads = MutableStateFlow<List<Scratchpad>>(emptyList())
    val pads: StateFlow<List<Scratchpad>> = _pads.asStateFlow()

    /**
     * Whether this daemon HAS scratchpads. Null until the first probe answers.
     *
     * FEATURE DETECTION, not version parsing: a 404 is the route itself saying it
     * is not there, while a version string is a claim about what a build contains.
     * False hides the rail item, the panel toggle, the composer chip and the
     * palette verbs — a door that leads to an error is worse than no door.
     */
    private val _padsAvailable = MutableStateFlow<Boolean?>(null)
    val padsAvailable: StateFlow<Boolean?> = _padsAvailable.asStateFlow()

    /**
     * The open page and its autosave. APP level, like [drafts] and the pane lease:
     * the flush that matters happens as the panel closes, which is the exact
     * moment a scope owned by that panel would be cancelled.
     */
    val padSaver = ScratchpadSaver(scope, { id, rev, name, content ->
        client.saveScratchpad(id, rev, name = name, content = content)
    })

    /** The maps of the sessions that were open last, for the Overview of one that is opened again. */
    val mapShelf = com.silencelen.huginn.data.MapShelf()

    /**
     * The goals and notes beside a session, and their autosave. APP level for the
     * same reason as [padSaver]: the flush happens as the Overview tab is torn
     * down, which is the exact moment a scope owned by that tab is cancelled.
     */
    val metaSaver = SessionMetaSaver(scope, { name, goals, notes ->
        client.saveSessionMeta(name, goals, notes)
    })

    /**
     * Half-answered question cards, by request id. APP level because the session
     * view builds a controller per session it shows: kept there, a draft lived
     * through a Screen-tab flip but died on a switch to another session and back.
     */
    val questionDrafts = com.silencelen.huginn.ui.QuestionDraftBook()

    /** What somebody is writing in messages that wait their turn: at app level for the same reason. */
    val queuedDrafts = com.silencelen.huginn.ui.QueuedDraftBook()

    /** The rounds somebody is writing, for the same reason. */
    val roundEdits = RoundEdits()

    /** What is selected in the lists. It outlives a look at another page, and Escape lets go of it. */
    val selections = com.silencelen.huginn.desktop.ui.common.Selections()

    /**
     * The fast state each session's queued toggle asked for, by session name, until
     * the session reports it (the chip then calls [settleFast]). App level so the
     * mark survives a switch to another session while the toggle is still queued.
     */
    private val _fastAsked = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val fastAsked: StateFlow<Map<String, Boolean>> = _fastAsked.asStateFlow()
    fun askFast(name: String, on: Boolean) { _fastAsked.value = _fastAsked.value + (name to on) }
    fun settleFast(name: String) {
        if (_fastAsked.value.containsKey(name)) _fastAsked.value = _fastAsked.value - name
    }

    /** The server's buddy as this window shows it. A read is a visit to it only while its person is at the desk. */
    val buddy = BuddyKeeper(client, "desktop", peeks = true, present = { presence.present.value }, note = settings.buddyNewborn, now = System::currentTimeMillis)

    /** Where the buddy is to be seen here, when it is: at home under the list, or in its garden. Null: nowhere. */
    private enum class BuddyAt { HOME, GARDEN }

    private val buddyAt: StateFlow<BuddyAt?> = combine(
        presence.visible, settings.buddyShown, _view,
        combine(settings.listCollapsed, _frameWidthDp, settings.listWidth, _listRevealed, _frameText) { collapsed, frame, list, revealed, text ->
            Responsive.listCollapsed(collapsed, Responsive.compact(frame, list, text), revealed)
        },
    ) { visible, shown, view, folded ->
        when {
            !visible || !shown -> null
            view == View.GARDEN -> BuddyAt.GARDEN
            Splitter.showsList(view) && !folded -> BuddyAt.HOME
            else -> null
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * Whether the buddy is on screen here: the window can be seen, the buddy is not hidden
     * on this computer, and the list it lives under is open, or its garden. It is followed, and moves, only then.
     */
    val buddyOnScreen: StateFlow<Boolean> = buddyAt.map { it != null }.stateIn(scope, SharingStarted.Eagerly, false)

    /** Whether somebody can see it at home here. Under a list that is folded away it goes on being drawn. */
    val buddyAtHome: StateFlow<Boolean> = buddyAt.map { it == BuddyAt.HOME }.stateIn(scope, SharingStarted.Eagerly, false)

    /** Whether somebody can see its garden here. A window that is minimised, or gone to the tray, goes on drawing it. */
    val gardenOnScreen: StateFlow<Boolean> = buddyAt.map { it == BuddyAt.GARDEN }.stateIn(scope, SharingStarted.Eagerly, false)

    private val _still = MutableStateFlow(false)
    /** This computer is to keep still: nothing in the garden goes anywhere by itself. */
    val still: StateFlow<Boolean> = _still.asStateFlow()

    /** Asks whether this computer is to keep still ([MotionSetting]): at the start, each time somebody turns to the window, and for the buddy's outings on the desktop. */
    fun readMotion() = scope.launch(Dispatchers.IO) { _still.value = MotionSetting.isOff() }

    /** Whether the buddy's pictures move: while it can be seen, on a computer that is not to keep still. */
    val buddyMoves: StateFlow<Boolean> =
        combine(buddyOnScreen, _still) { seen, still -> seen && !still }.stateIn(scope, SharingStarted.Eagerly, false)

    /** When it next goes for a walk, in this window or on the desktop. */
    private val buddyClock = BuddyClock()

    /** Its outings in this window. They belong here, so that it knows what it has come out for when the window is closed and opened. */
    val buddyWalk = BuddyWalk(now = { System.nanoTime() / 1_000_000 }, clock = buddyClock)

    /** What it does at its place in this window to be looked at, as it tells something there. */
    val buddyStirs = BuddyStirs(now = { System.nanoTime() / 1_000_000 }, home = buddyWalk.home)

    /** And whose row has been lit for that. */
    val rowsLit = RowsLit()

    /** Lets it out while it is at home on screen, unless it is to stay there on this computer. For the window's own thread. */
    internal suspend fun walkBuddy(keeper: BuddyKeeper = buddy): Unit =
        combine(buddyMoves, buddyAt, settings.buddyWalks, deskBuddy.turn) { moves, at, walks, desk -> moves && walks && at == BuddyAt.HOME && !desk }
            .distinctUntilChanged().collectLatest { if (it) buddyWalk.follow(keeper.state) }

    /** Its garden as this window shows it, and where in it somebody is. */
    val garden = GardenKeeper(client, buddy.state)

    /** The bubbles that rise from it over the list of this window. */
    val buddyRise = BuddyRise()

    /** And those that go round it while it is out in this window, over the conversation. */
    val buddyRound = BuddyRise(round = true)
    val gardenVisit = GardenVisit({ System.nanoTime() / 1_000_000 }, DeskTunes(), GardenClose(settings.gardenClose) { scope.launch { settings.setGardenClose(it) } })

    /** The birth certificates of its family, and which of them is open. */
    val births = BirthPapers(buddy, scope)

    /** The sheet of how it lives with somebody, over this window. */
    val buddyRules = BuddyRules(buddy)

    /** Whether somebody has something open before them in the window: nothing comes by itself then. */
    val open = OpenThings()

    /**
     * Somebody goes somewhere else in this window: to another list, another chat or another session. Where one has only ended, or the last
     * one is found again as the app starts, nobody has gone anywhere.
     */
    internal val leaves: Flow<Unit> = flow {
        var was: Pair<View, NavTarget?>? = null
        combine(view, chatId, sessionName) { view, chat, session -> view to FocusKey.target(view, chat, session) }.distinctUntilChanged().collect { now ->
            val before = was
            was = now
            if (before != null && (now.first != before.first || before.second != null && now.second != null)) emit(Unit)
        }
    }

    /** Puts away what of the buddy's lies over the whole window: somebody has come for something else, as from a notification. */
    fun clearsWindow() {
        births.close()
        buddyRules.close()
    }

    /** What is to be heard in its garden, for as long as that is on the screen and somebody is there, and of what somebody does to it anywhere. */
    val gardenSounds = GardenSounds(DeskAir(), DeskSmall(), night = { SoundLevels.isNight(LocalTime.now().hour) })

    /** What it does when it is petted. It is not heard over a tune in its garden. */
    val buddyVoice = BuddyVoice(gardenSounds.touches) { settings.buddySounds.value && gardenVisit.tunes?.on == null }

    /** Whether the garden has its place on the rail: where there is a buddy that is not hidden on this computer. The last word stands until there is another. */
    val gardenOffered: StateFlow<Boolean> =
        combine(buddy.state, settings.buddyShown) { state, shown -> if (shown) state.available else false }
            .runningFold(false) { last, now -> now ?: last }
            .stateIn(scope, SharingStarted.Eagerly, false)

    /** Follows the buddy while it is on screen, and its garden with it, and looks again as soon as a server that was away is back. */
    internal suspend fun followBuddy(keeper: BuddyKeeper = buddy, garden: GardenKeeper = this.garden): Unit = coroutineScope {
        val seen = combine(buddyOnScreen, deskBuddy.outside) { here, desk -> here || desk }.distinctUntilChanged()
        launch { watchConnected.collect { if (it) { keeper.onReconnect(); garden.look() } } }
        // Nobody may have looked at it yet, as when this app has begun without its window, and it is to tell what there is all the same.
        launch { combine(watchConnected, settings.buddyDesk, settings.buddyShown) { on, may, shown -> on && may == true && shown }.collect { if (it && keeper.state.value.view == null) keeper.glance() } }
        launch { garden.followWhile(gardenOnScreen) }
        launch { seen.collectLatest { if (it) buddyVoice.follow(keeper.state) } }
        // An egg can hatch by somebody else's hand, and Huginn comes when it likes: in an empty room nothing of that is heard.
        launch {
            gardenSounds.along(keeper.state, combine(seen, presence.present, settings.buddySounds, snapshotFlow { gardenVisit.tunes?.on == null }) { here, there, may, quiet -> here && there && may && quiet }) { !_still.value }
        }
        launch {
            // Never over one of its tunes.
            gardenSounds.follow(combine(gardenOnScreen, presence.present, settings.buddySounds, snapshotFlow { gardenVisit.tunes?.on == null }) { seen, there, may, quiet -> seen && there && may && quiet })
        }
        // Hidden while somebody was in it, or on a server without one: there is no such place here any more.
        launch { gardenOffered.collect { if (!it && _view.value == View.GARDEN) _view.value = View.CHATS } }
        keeper.followWhile(seen)
    }

    /** Whether it says on the desktop of this computer what there is to say, in the place of the computer's own notifications. */
    internal val buddyTells: Flow<Boolean> = combine(settings.buddyDesk, settings.buddyTells, settings.buddyShown, settings.notifyEnabled, buddy.state) { may, tells, shown, on, state ->
        may == true && tells && shown && on && state.view?.let { it.hatched && it.buddy != null } == true && deskBuddy.able == DeskAble.YES
    }.distinctUntilChanged()

    /**
     * Whether Settings has a buddy to show or hide. Hidden, it is not followed, so hidden
     * counts as yes: the switch that hides it is also the way back. And until the server has
     * answered the last word stands, or the switch would be gone the moment it is turned on.
     */
    val buddyOffered: StateFlow<Boolean> =
        combine(buddy.state, settings.buddyShown) { state, shown -> if (shown) state.available else true }
            .runningFold(false) { last, now -> now ?: last }
            .stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * Whether the side panel is open beside the conversation.
     *
     * ONE flag for both the chat and the session view, because it is one panel as
     * far as the person is concerned: opening it in a chat and then walking to a
     * session should not close it, and a second flag would make that a coin flip.
     */
    private val _padPanel = MutableStateFlow(false)
    val padPanel: StateFlow<Boolean> = _padPanel.asStateFlow()

    fun togglePadPanel() = setPadPanel(!_padPanel.value)

    fun setPadPanel(open: Boolean) {
        _padPanel.value = open
        if (!open) padSaver.flush() else scope.launch { openDefaultPad() }
    }

    /** Which page each composer will attach, by [com.silencelen.huginn.ui.ScratchpadRules] key. */
    private val _padRefs = MutableStateFlow<Map<String, String>>(emptyMap())
    val padRefs: StateFlow<Map<String, String>> = _padRefs.asStateFlow()

    fun setPadRef(key: String, id: String?) {
        _padRefs.value = _padRefs.value.toMutableMap().apply {
            if (id == null) remove(key) else put(key, id)
        }
    }

    /** The reference a send should carry, dropped if it names a page since deleted. */
    fun padRefFor(key: String): String? =
        _padRefs.value[key]?.takeIf { id -> _pads.value.any { it.id == id } }

    /**
     * Silent on failure, and only a 404 is recorded — the same shape as
     * refreshRounds. A status bar that permanently reports a missing feature as a
     * fault is how a reader learns to stop reading it.
     */
    suspend fun refreshPads() {
        runCatching { client.scratchpads() }
            // Ordered HERE, once, for every surface that lists pages — the rail
            // view, the switcher, the composer chip and the palette all read this
            // one flow. See ScratchpadRules.ordered for why it is not the order
            // the daemon happens to send.
            .onSuccess { _pads.value = ScratchpadRules.ordered(it); _padsAvailable.value = true }
            .onFailure {
                if (it is HuginnClient.HuginnException && it.code == 404) {
                    _padsAvailable.value = false
                    // A panel that can never be drawn must not stay "open" in the
                    // flag: Esc consults it, and a flag nothing can render is the
                    // definition of an ambush.
                    _padPanel.value = false
                }
            }
    }

    /**
     * Opens a page's TEXT. The list is polled; content is fetched here and never
     * polled — a poll that replaced the text under a cursor would be an editor
     * that types back at you.
     */
    suspend fun openPad(id: String) {
        // Captured BEFORE the fetch. What comes back is the page as the daemon
        // read it, and a write of ours can land in between — see the saver's
        // invariant 1. Capturing after would prove nothing.
        val at = padSaver.generation()
        runCatching { client.scratchpad(id) }
            .onSuccess { padSaver.open(it, at) }
            .onFailure { note(Faults.ACTION, it) }
    }

    /** Main, or whatever is already open. What the panel shows when it is opened. */
    private suspend fun openDefaultPad() {
        if (padSaver.pad.value != null) return
        if (_pads.value.isEmpty()) refreshPads()
        val wanted = _pads.value.firstOrNull { it.main } ?: _pads.value.firstOrNull() ?: return
        openPad(wanted.id)
    }

    suspend fun createPad(name: String) {
        runCatching { client.createScratchpad(name) }
            .onSuccess { made -> refreshPads(); padSaver.open(made) }
            .onFailure { note(Faults.ACTION, it) }
    }

    /**
     * THROUGH THE SAVER, not straight at the wire. A rename and an autosave PATCH
     * the same row with the same rev, so a rename fired while a save was in the
     * air made one of them lose: the save losing put the server's older text back
     * over live typing, the rename losing simply did not happen. The saver's chain
     * makes them a queue.
     */
    suspend fun renamePad(id: String, name: String) {
        val rev = padSaver.pad.value?.takeIf { it.id == id }?.rev
            ?: _pads.value.firstOrNull { it.id == id }?.rev ?: return
        padSaver.rename(id, name, rev)
            .onSuccess { refreshPads() }
            .onFailure { if (it !is CancellationException) note(Faults.ACTION, it) }
    }

    suspend fun deletePad(id: String) {
        runCatching { client.deleteScratchpad(id) }
            .onSuccess {
                // forget(), not close(): a pending write for a page that has just
                // been deleted would recreate it out of a timer.
                if (padSaver.pad.value?.id == id) padSaver.forget()
                _padRefs.value = _padRefs.value.filterValues { it != id }
                refreshPads()
            }
            .onFailure { note(Faults.ACTION, it) }
    }

    /**
     * Stages text into a target's composer: APPENDED, never sent, and never
     * clobbering — a half-typed draft outranks anything arriving into it.
     *
     * Was `stagePadInDraft`, when a page was the only thing that arrived this way.
     * A selection quick action stages under exactly the same contract, so this is
     * one method with one rule ([QuickActionRules.appendToDraft], shared with the
     * phone) rather than two that drift. The separator widened from one newline to
     * a blank line with it: what lands here is a block — a page, or a quote — and
     * a blank line is how a person would have typed it.
     */
    fun appendToDraft(key: String, text: String) {
        drafts.set(key, QuickActionRules.appendToDraft(drafts[key], text))
    }

    // -------------------------------------------------------- server storage

    /**
     * Settings → Updates & diagnostics → Server storage is a sub-page of that
     * drawer, not a drawer of its own (which there are is a signed-off decision): open
     * while this is true and the Updates drawer is the one selected.
     */
    private val _storageOpen = MutableStateFlow(false)
    val storageOpen: StateFlow<Boolean> = _storageOpen.asStateFlow()

    fun openStorage(open: Boolean = true) {
        _storageOpen.value = open
    }

    /** The page's state machine (`:core`), made once; its polling stops when the page leaves. */
    val cleanup: com.silencelen.huginn.ui.CleanupController by lazy {
        com.silencelen.huginn.ui.CleanupController(client.cleanupApi(), scope)
    }

    /**
     * "Review with Claude": a NEW session, with the review prompt staged in its
     * composer and the session opened. Staged, never sent — the same contract
     * as [askInNewChat]: the reader sends it. Claude proposes only; deleting
     * still goes through the page's approval.
     */
    suspend fun reviewStorageWithClaude(nowMs: Long = System.currentTimeMillis()) {
        runCatching { client.createSession(com.silencelen.huginn.ui.CleanupWords.reviewSessionName(nowMs)) }
            .onSuccess { made ->
                appendToDraft(DraftBook.sessionKey(made), com.silencelen.huginn.ui.CleanupWords.REVIEW_PROMPT)
                refreshSessions()
                openSession(made)
            }
            .onFailure { note(Faults.ACTION, it) }
    }

    /**
     * "Ask in new chat": makes a chat, stages [text] in ITS composer, goes there.
     *
     * CREATES AND STAGES; NEVER SENDS — the same contract as [escalateWithDraft],
     * which this is the selection-shaped sibling of. The text is a starting point
     * to be read and edited, and a client that sent it would be answering a
     * question nobody finished asking.
     *
     * A creation that fails does not lose the text: it goes into [fallbackKey],
     * which is the composer the reader is actually looking at, with a line saying
     * why it is there. Dropping it would be the worst outcome — they selected it.
     *
     * @param create the chat-making call, seamed so the rule this method exists
     *   for (which draft the text lands in) is assertable without a daemon.
     */
    suspend fun askInNewChat(
        text: String,
        mode: String?,
        fallbackKey: String,
        create: suspend () -> Chat = { client.createChat(mode ?: "ask") },
    ) {
        runCatching { create() }
            .onSuccess { made ->
                appendToDraft(DraftBook.chatKey(made.id), text)
                openChat(made.id)
                openView(View.CHATS)
                refreshChats()
            }
            .onFailure { t ->
                appendToDraft(fallbackKey, text + NEW_CHAT_FAILED + LinkWords.of(t, "no reason given") + ")")
                // Faults.ACTION, not CHATS: a hand action's refusal belongs to the
                // source no poll clears, or the next 5s chats poll erases the
                // reason before anybody reads it.
                note(Faults.ACTION, t)
            }
    }

    // -------------------------------------------------------------- projects
    //
    // A PROJECT is a cluster of tmux sessions with roles — a lead that sizes the
    // work and members that do it. Three things are held here and they are fetched
    // on three different clocks, which is the whole of this section's design:
    //
    //   * the ROWS (`GET /v1/projects`) are a list poll like chats and sessions;
    //   * the MEMBERS are a PER-PROJECT call (`GET /v1/projects/:id`) made only for
    //     the projects the reader has folded open — the list route carries counts
    //     and no membership, deliberately, so twelve rows cost one request;
    //   * the DASHBOARD is a rollup that walks every member's transcript on the
    //     host, so it is polled only while it is on screen and only adopted when
    //     its `generatedAt` has actually moved.

    private val _projects = MutableStateFlow<List<ProjectRow>>(emptyList())

    /**
     * The rows, in the daemon's own order.
     *
     * NOT ordered here, unlike [pads] — `ProjectsListView` does it with
     * [ProjectRules.orderedProjects] because the tree is the only surface whose
     * order is a decision (needs-you first, archived last). Ordering here as well
     * would be the same rule in two places, and the one that drifts is always the
     * one the reader is looking at.
     */
    val projects: StateFlow<List<ProjectRow>> = _projects.asStateFlow()

    /**
     * Whether this daemon HAS projects. Null until the first probe answers.
     *
     * FEATURE DETECTION, not version parsing — the scratchpads precedent, and the
     * client hands it over as a null rather than a throw ([HuginnClient.projects]
     * turns the 404 into one). False hides the rail item, the palette rows and the
     * Ctrl+Shift+J chord: a door that leads to an error is worse than no door.
     *
     * ⚠ NULL HIDES TOO. A rail that drew the item optimistically and took it away
     * a second later would move every icon under it while somebody was reaching
     * for one. See `railViews`.
     */
    private val _projectsAvailable = MutableStateFlow<Boolean?>(null)
    val projectsAvailable: StateFlow<Boolean?> = _projectsAvailable.asStateFlow()
    /** Where the daemon makes a project's folder when none is named; null on an older daemon. */
    private val _projectsDir = MutableStateFlow<String?>(null)
    val projectsDir: StateFlow<String?> = _projectsDir.asStateFlow()

    /**
     * The live members of the projects this window has actually asked for, by
     * project id.
     *
     * ⚠ A MISSING ENTRY IS "NOT LOADED YET", WHICH IS NOT "NO MEMBERS". The tree
     * draws those two differently, so they must not collapse into one empty list
     * on the way here.
     */
    private val _projectMembers = MutableStateFlow<Map<String, List<ProjectLive>>>(emptyMap())
    val projectMembers: StateFlow<Map<String, List<ProjectLive>>> = _projectMembers.asStateFlow()

    /** The project rows folded open in the tree. Held here so it survives navigation. */
    private val _projectsExpanded = MutableStateFlow<Set<String>>(emptySet())
    val projectsExpanded: StateFlow<Set<String>> = _projectsExpanded.asStateFlow()

    /** The project the detail pane is showing, by id. */
    private val _projectId = MutableStateFlow<String?>(null)
    val projectId: StateFlow<String?> = _projectId.asStateFlow()

    /**
     * The member whose session the detail pane is showing, by TMUX name.
     *
     * ⚠ THE TMUX NAME, NEVER THE PEER NAME. `SessionView` and every session route
     * address a session as `<slug>-<role>`; `<slug>/<role>` is what a peer's
     * `SendMessage` uses and is not a tmux name at all.
     */
    private val _projectMember = MutableStateFlow<String?>(null)
    val projectMember: StateFlow<String?> = _projectMember.asStateFlow()

    init {
        // ⚠ AN OPEN MEMBER WHOSE ROW NO LONGER OPENS IS LET GO (2026-12-05). The
        // members poll can see the open member ended and gone before the view's
        // own read 404s: the view stops drawing it and nothing calls
        // noteSessionEnded. Left set, Escape did nothing visible and a later live
        // session of that name mounted without a click. Every write of the
        // membership (the poll, a fold, a project leaving) is checked here.
        scope.launch { _projectMembers.collect { letGoUnopenableMember(it) } }
    }

    /** Clears the open member when the open project's loaded rows have no openable row of its name. */
    private fun letGoUnopenableMember(members: Map<String, List<ProjectLive>>) {
        val name = _projectMember.value ?: return
        val rows = members[_projectId.value ?: return] ?: return   // not loaded yet: nothing to judge by
        if (rows.none { it.name == name && com.silencelen.huginn.ui.ProjectRules.opensSession(it) }) {
            _projectMember.value = null
        }
    }

    /** The open project's whole record — what the manifest card is drawn from. */
    private val _project = MutableStateFlow<Project?>(null)
    val project: StateFlow<Project?> = _project.asStateFlow()

    /**
     * The rollup drawn in the detail pane: the open project's, from [dashboards].
     *
     * Null only for a project that has never answered. A walk into a project
     * draws what it last said at once and the refetch replaces it when it lands —
     * it used to be nulled on every walk and the pane read "Nothing to show yet."
     * until the next five-second tick (owner, 2026-11-01).
     */
    private val _projectDashboard = MutableStateFlow<ProjectDashboard?>(null)
    val projectDashboard: StateFlow<ProjectDashboard?> = _projectDashboard.asStateFlow()

    /**
     * The last rollup each project answered with — see [DashboardBook] — shelved
     * beside the settings file, so the first open after a relaunch draws what
     * the project last said (with its own "as of") instead of "Nothing to show
     * yet." until the daemon's first rollup lands. Tests isolate it for free:
     * their settings file is in a temp dir, so the shelf is too.
     */
    private val dashboards = DashboardBook(
        FileDashboardShelf(File(File(settings.path).absoluteFile.parentFile ?: File("."), "dashboards")),
    )

    /** Set by [start]: the one place a walk may ask the daemon at once (tests never start). */
    @Volatile private var started = false

    /**
     * The daemon's last refusal about the open project, shown VERBATIM.
     *
     * Its own flow rather than the error bar: the two that matter — an untrusted
     * working directory and the headroom arbiter's STOP sentinel — are STATES OF
     * THE HOUSE with a fix in them, and they belong under the control that was
     * pressed rather than in a line at the foot of the window that ages out.
     */
    private val _projectRefusal = MutableStateFlow<String?>(null)
    val projectRefusal: StateFlow<String?> = _projectRefusal.asStateFlow()

    fun clearProjectRefusal() { _projectRefusal.value = null }

    fun openProjects() = openView(View.PROJECTS)

    /** Open a project's dashboard. Clears any member the pane was showing. */
    fun openProject(id: String?) {
        keysFirst()
        keyboard.asks(null)
        _view.value = View.PROJECTS
        val moved = _projectId.value != id
        if (moved) {
            // The rollup on screen belongs to the project that is leaving. What
            // the NEW one last said is drawn in its place at once — null only
            // when it has never answered — rather than nothing for a whole poll.
            _projectDashboard.value = dashboards.held(id)
            _project.value = null
            _projectRefusal.value = null
        }
        _projectId.value = id
        _projectMember.value = null
        // And asked NOW, not at the next tick: the poll is five seconds apart
        // and a reader who clicked is looking at the pane during all of them.
        if (moved && id != null && started) {
            scope.launch {
                refreshProjectMembers()
                refreshProjectDashboard()
            }
        }
    }

    /** Show one member's ordinary session detail, without leaving Projects. */
    fun openProjectMember(tmuxName: String?) {
        keysFirst()
        keyboard.asks(null)
        // ⚠ NEVER A SESSION THAT IS GONE (2026-12-05). An ended member whose
        // session has exited has no session view to show: mounting one 404'd and
        // threw the reader out of Projects. Its row is static; this holds the
        // same line for every other way in (the menus, the dashboard).
        // The OPEN project's rows decide (every caller opens the project first): a
        // folded project's cached "ended and gone" row of the same tmux name must
        // not refuse a live member here. Its rows not loaded yet, any cached row of
        // that name that opens is enough; only rows that all read gone refuse.
        if (tmuxName != null) {
            val all = _projectMembers.value
            val own = _projectId.value?.let { all[it] }?.filter { it.name == tmuxName }.orEmpty()
            val rows = own.ifEmpty { all.values.flatten().filter { it.name == tmuxName } }
            if (rows.isNotEmpty() && rows.none { com.silencelen.huginn.ui.ProjectRules.opensSession(it) }) return
        }
        _view.value = View.PROJECTS
        _projectMember.value = tmuxName
    }

    fun toggleProject(id: String) {
        val open = _projectsExpanded.value
        _projectsExpanded.value = if (id in open) open - id else open + id
    }

    /**
     * The rows, and the flag that says whether this daemon has them at all.
     *
     * Silent on failure and NOT a fault — the refreshRounds shape. The 404 does
     * not arrive as a failure here: [HuginnClient.projects] answers null for it,
     * because "this daemon has no projects" is an answer rather than an error.
     */
    suspend fun refreshProjects() {
        runCatching { client.projects() }
            .onSuccess { list ->
                if (list == null) {
                    _projectsAvailable.value = false
                    return@onSuccess
                }
                _projectsAvailable.value = true
                _projectsDir.value = list.dir
                _projects.value = list.projects
                // A project that is gone takes its membership with it: a stale
                // entry would keep a deleted cluster's rows under a disclosure
                // that can never be refreshed.
                val alive = list.projects.map { it.id }.toSet()
                _projectsExpanded.value = _projectsExpanded.value.filterTo(mutableSetOf()) { it in alive }
                _projectMembers.value = _projectMembers.value.filterKeys { it in alive }
                dashboards.retain(alive)
                if (_projectId.value != null && _projectId.value !in alive) openProject(null)
            }
    }

    /**
     * The members of the projects that are FOLDED OPEN, plus the one the detail
     * pane is showing.
     *
     * One GET per open disclosure, and none at all while Projects is off screen —
     * which is the argument for the list route carrying counts rather than
     * membership in the first place. A reader with every row folded open is
     * asking for exactly the requests they get.
     */
    suspend fun refreshProjectMembers() {
        val wanted = ProjectRules.membersWanted(_projectsExpanded.value, _projectId.value)
        if (wanted.isEmpty()) return
        val fetched = mutableMapOf<String, List<ProjectLive>>()
        for (id in wanted) {
            runCatching { client.project(id) }
                .onSuccess { detail ->
                    fetched[id] = detail.live
                    if (id == _projectId.value) _project.value = detail.project
                }
        }
        if (fetched.isEmpty()) return
        // MERGED, not replaced: a project whose fetch failed this pass keeps the
        // membership it had rather than collapsing to "not loaded yet" and
        // redrawing the disclosure as empty.
        _projectMembers.value = _projectMembers.value + fetched
    }

    /**
     * The rollup for the open project. Adopted only when it has actually moved,
     * and only while that project is still the open one.
     *
     * ⚠ RE-CHECKED AFTER THE FETCH, as [refreshProjectMembers] does. The rollup
     * walks every member's transcript and can take seconds; a reader who clicked
     * another project meanwhile got the old one's totals and member rows drawn
     * under the new one's name — and a Drop pressed on one of those rows removed
     * the NEW project's member with that role.
     */
    suspend fun refreshProjectDashboard(fetch: suspend (String) -> ProjectDashboard = { client.projectDashboard(it) }) {
        val id = _projectId.value ?: return
        runCatching { fetch(id) }.onSuccess { d ->
            if ((d.project?.id ?: id) != id) return@onSuccess
            // Kept for the project it is ABOUT even when the reader has walked
            // on: that is what the walk back draws at once.
            val taken = dashboards.adopt(id, d)
            if (taken && id == _projectId.value) _projectDashboard.value = d
        }
    }

    /**
     * Take a freshly-fetched rollup, or keep the one on screen.
     *
     * ⚠ THE POINT IS THE SCREEN, NOT THE REQUEST. The fetch has already happened;
     * what this skips is REPLACING the state — and with it every member row's
     * disclosure, the scroll position of a twelve-row table and a recomposition
     * of the header, five seconds apart, for a rollup the daemon has told us is
     * the same one it sent last time.
     *
     * @return whether the screen took it.
     */
    internal fun adoptDashboard(fresh: ProjectDashboard): Boolean {
        val id = _projectId.value ?: fresh.project?.id ?: return false
        if (!dashboards.adopt(id, fresh)) return false
        _projectDashboard.value = fresh
        return true
    }

    /**
     * Start a project: the daemon launches its lead and types the brief into it.
     *
     * ⚠ THE 409 IS AN ANSWER AND IT LANDS IN [projectRefusal], not on the error
     * bar. The commonest one is a working directory Claude Code has not been
     * trusted in, and the daemon's sentence about it IS the fix — so it is shown
     * under the sheet's own fields with everything the person typed still in them.
     *
     * @return whether a project was made, so the sheet knows whether to close.
     */
    suspend fun createProject(name: String, kind: String, brief: String, cwd: String?): Boolean {
        _projectRefusal.value = null
        val made: ProjectCreated = runCatching { client.createProject(name, kind, brief, cwd) }
            .getOrElse { note(Faults.ACTION, it); return false }
        if (!made.ok) {
            _projectRefusal.value = made.refusal
            return false
        }
        refreshProjects()
        made.project?.id?.let { openProject(it) }
        refreshProjectMembers()
        return true
    }

    /**
     * Create the members the owner approved.
     *
     * ⚠⚠ A 200 IS NOT A VERDICT. Spawning is a loop over tmux, so the ordinary
     * partial outcome is `ok:false` with both lists inside a 200 — the answer is
     * handed back whole for the card to draw per role. The refusal (the STOP
     * sentinel, or a manifest that moved under the card) goes to [projectRefusal]
     * verbatim for the same reason a create's does.
     */
    suspend fun spawnProject(id: String, manifestRev: Int): SpawnOutcome? {
        _projectRefusal.value = null
        val outcome = runCatching { client.spawnProject(id, manifestRev) }
            .getOrElse { note(Faults.ACTION, it); return null }
        if (!outcome.ok) _projectRefusal.value = outcome.refusal
        refreshProjects()
        refreshProjectMembers()
        refreshSessions()
        return outcome
    }

    /**
     * ADOPT a session that is already running into this project.
     *
     * ⚠ IT LAUNCHES NOTHING. The record gains a row and the session carries on
     * exactly as it was. A 409 is an ANSWER — the session already belongs to
     * another cluster and the daemon NAMES it, which is the whole fix — and it
     * goes to [projectRefusal] verbatim, like a create's and a spawn's. The other
     * refusals (400 a role taken / "lead" / not a name, 404 no such session, 503
     * tmux not answering) are the daemon's sentences too, so they land in the
     * same place rather than in the fault bar where the form cannot see them.
     */
    suspend fun adoptMember(id: String, role: String, name: String) {
        _projectRefusal.value = null
        runCatching { client.adoptMember(id, role, name) }
            .onSuccess { outcome ->
                if (outcome.refusal != null) _projectRefusal.value = outcome.refusal
                refreshProjects()
                refreshProjectMembers()
                refreshProjectDashboard()
            }
            .onFailure { _projectRefusal.value = refusalTextFor(it) }
    }

    /** DROP a member. ⚠ THE SESSION KEEPS RUNNING — nothing is ended. */
    suspend fun dropMember(id: String, role: String) {
        _projectRefusal.value = null
        runCatching { client.dropMember(id, role) }
            .onSuccess { outcome ->
                if (outcome.refusal != null) _projectRefusal.value = outcome.refusal
                refreshProjects()
                refreshProjectMembers()
                refreshProjectDashboard()
            }
            .onFailure { _projectRefusal.value = refusalTextFor(it) }
    }

    /**
     * A thrown refusal as a SENTENCE, for a form to print under itself.
     *
     * The daemon's own words where there are any: every membership refusal is
     * also the instruction ("drop it from the project first, then rename it"),
     * and a summary of ours would lose the half that says what to do.
     */
    private fun refusalTextFor(t: Throwable): String =
        LinkWords.of(t, "The server did not accept this change.")

    /**
     * Carry out the lead's ROSTER CHANGE (appd 3.17). THE REV AND THE TOKEN, NOT
     * THE PLAN: a stale rev or a token that is not the change on offer answers
     * 409 with the current project, and the row is redrawn from it so the card
     * shows the change actually on offer. The refusal goes to [projectRefusal]
     * verbatim, like a spawn's.
     */
    suspend fun approveChange(id: String, rev: Int, token: String) {
        _projectRefusal.value = null
        runCatching { client.approveChange(id, rev, token) }
            .onSuccess { outcome ->
                if (!outcome.ok) _projectRefusal.value = outcome.refusal
                outcome.project?.let { adoptRow(it) }
                refreshProjects()
                refreshProjectMembers()
                refreshProjectDashboard()
                refreshSessions()
            }
            .onFailure { _projectRefusal.value = refusalTextFor(it) }
    }

    /** Drop the pending roster change (the one the card shows, by token) and tell the lead. */
    suspend fun declineChange(id: String, token: String) {
        _projectRefusal.value = null
        runCatching { client.declineChange(id, token.takeIf { it.isNotBlank() }) }
            .onSuccess { refreshProjects() }
            .onFailure { _projectRefusal.value = refusalTextFor(it) }
    }

    /** A project row the daemon handed back (a stale approve's 409), put in the tree's place for it. */
    private fun adoptRow(row: ProjectRow) {
        if (row.id.isEmpty()) return
        _projects.value = _projects.value.map { if (it.id == row.id) row else it }
    }

    /**
     * Create a NEW member in a running project (`POST …/members {spawn: true}`).
     * The 409s (the cap, the headroom STOP) are answers and land in
     * [projectRefusal]; so do the thrown 400s, in the daemon's words.
     */
    suspend fun addMember(id: String, role: String, description: String, model: String?, effort: String?, cwd: String?) {
        _projectRefusal.value = null
        runCatching { client.addMember(id, role, description, model, effort, cwd) }
            .onSuccess { outcome ->
                if (outcome.refusal != null) _projectRefusal.value = outcome.refusal
                refreshProjects()
                refreshProjectMembers()
                refreshProjectDashboard()
                refreshSessions()
            }
            .onFailure { _projectRefusal.value = refusalTextFor(it) }
    }

    /**
     * Set a member's DISPLAY NAME (`PATCH …/members/:role {label}`; null clears
     * it). Answers the daemon's refusal word for word — the rename dialog stays
     * open and shows it — or null once the name is set and the views refreshed.
     */
    suspend fun labelMember(id: String, role: String, label: String?): String? {
        val outcome = runCatching { client.labelMember(id, role, label) }.getOrElse { return refusalTextFor(it) }
        if (outcome.refusal != null) return outcome.refusal
        refreshProjectMembers()
        refreshProjectDashboard()
        return null
    }

    /** Give a member a new task (`PATCH …/members/:role {description}`). */
    suspend fun reroleMember(id: String, role: String, description: String, createdAt: Long? = null) {
        _projectRefusal.value = null
        runCatching { client.reroleMember(id, role, description, createdAt) }
            .onSuccess { outcome ->
                if (outcome.refusal != null) _projectRefusal.value = outcome.refusal
                refreshProjectMembers()
                refreshProjectDashboard()
            }
            .onFailure { _projectRefusal.value = refusalTextFor(it) }
    }

    /** ASK a member to wrap up and end (`DELETE …/members/:role?end=1`): the soft-end, never a kill. */
    suspend fun endMember(id: String, role: String, createdAt: Long? = null) {
        _projectRefusal.value = null
        runCatching { client.endMember(id, role, createdAt) }
            .onSuccess { outcome ->
                if (outcome.refusal != null) _projectRefusal.value = outcome.refusal
                refreshProjects()
                refreshProjectMembers()
                refreshProjectDashboard()
            }
            .onFailure { _projectRefusal.value = refusalTextFor(it) }
    }

    /** Turn the proposal down. The manifest is kept at its rev; only the status moves. */
    suspend fun discardProposal(id: String) {
        runCatching { client.discardProposal(id) }
            .onSuccess { _project.value = it; refreshProjects() }
            .onFailure { note(Faults.ACTION, it) }
    }

    /**
     * Rename, pause, resume or archive a project.
     *
     * ⚠ THE 409 HAS TWO SHAPES and only one is a conflict. A stale rev comes back
     * as the CURRENT project to adopt; an illegal status move ("an active project
     * cannot become proposed") comes back as a refusal. Both are answers, so both
     * are handled rather than thrown — the adopt is silent, the refusal is shown.
     */
    suspend fun saveProject(
        id: String,
        rev: Int,
        name: String? = null,
        status: String? = null,
        manifest: ProjectManifest? = null,
    ) {
        val saved = runCatching { client.saveProject(id, rev, name = name, status = status, manifest = manifest) }
            .getOrElse { note(Faults.ACTION, it); return }
        saved.project?.let { _project.value = it }
        if (saved.refusal != null) _projectRefusal.value = saved.refusal
        refreshProjects()
    }

    /**
     * Forget a project, and optionally end its sessions.
     *
     * @param end null ends NOTHING (the default the daemon takes, and the only
     *   safe reading of a button labelled Delete), `graceful` winds the sessions
     *   down, `now` kills them.
     */
    suspend fun deleteProject(id: String, end: String? = null) {
        runCatching { client.deleteProject(id, end) }
            .onSuccess { done ->
                if (_projectId.value == id) openProject(null)
                // ⚠ SAID WHEN SOMETHING WAS NOT WOUND DOWN, and only then. A
                // member on a permission or folder-trust dialog cannot be typed
                // at, so the daemon skips it and removes the record anyway —
                // those sessions are alive with no project behind them. This pane
                // is the only one that knows, so it is the only one that can say.
                if (done.refused.isNotEmpty()) _projectRefusal.value = ProjectRules.deletedWords(done)
                refreshProjects()
                refreshSessions()
            }
            .onFailure { note(Faults.ACTION, it) }
    }

    /**
     * Type a line into one member, from another.
     *
     * ⚠ THIS IS NOT HOW THE SESSIONS TALK. A peer `SendMessage` goes process to
     * process and starts a turn with no keypress; this route is the daemon TYPING
     * into a pane, so it rides the send queue and its gates.
     */
    suspend fun messageProject(id: String, from: String, to: String, text: String) {
        runCatching { client.messageProject(id, from, to, text) }
            .onFailure { note(Faults.ACTION, it) }
    }

    // ------------------------------------------------------------------ apps

    private val _apps = MutableStateFlow(AppList())
    val apps: StateFlow<AppList> = _apps.asStateFlow()

    /**
     * Whether this daemon HAS apps. Same probe contract as [projectsAvailable] —
     * and the client asks BOTH `/v1/apps` and `/v1/consoles` before answering
     * false, because a daemon older than the 3.6 rename only serves the old one.
     */
    private val _appsAvailable = MutableStateFlow<Boolean?>(null)
    val appsAvailable: StateFlow<Boolean?> = _appsAvailable.asStateFlow()

    /**
     * The sessions account's Claude Code settings the daemon exposes (appd
     * 3.14.0), and whether this daemon HAS the route — the same probe contract
     * as [appsAvailable]: null until it has answered, false on a 404, and a
     * failure that says nothing about the feature leaves it null to be asked
     * again next tick. The Settings row and the chats' fast option are drawn
     * only on true.
     */
    private val _claudeSettings = MutableStateFlow<ClaudeSettings?>(null)
    val claudeSettings: StateFlow<ClaudeSettings?> = _claudeSettings.asStateFlow()
    private val _claudeSettingsAvailable = MutableStateFlow<Boolean?>(null)
    val claudeSettingsAvailable: StateFlow<Boolean?> = _claudeSettingsAvailable.asStateFlow()

    suspend fun refreshClaudeSettings() {
        runCatching { client.claudeSettings() }
            .onSuccess { s ->
                if (s == null) {
                    _claudeSettingsAvailable.value = false
                    return@onSuccess
                }
                _claudeSettingsAvailable.value = true
                _claudeSettings.value = s
            }
            .onFailure {
                if (it is HuginnClient.HuginnException && it.code == 404) _claudeSettingsAvailable.value = false
            }
    }

    /** Writes the default for new sessions and adopts the daemon's answer; the refusal is the note. */
    suspend fun setFastModeDefault(on: Boolean) {
        runCatching { client.setClaudeSettings(fastModeDefault = on) }
            .onSuccess { _claudeSettings.value = it }
            .onFailure { noteError(it) }
    }

    /**
     * The daemon's answer to the last add, or null.
     *
     * ⚠⚠ IT HOLDS A REFUSAL, NOT JUST A SUCCESS (decision 54). A 422 says the app
     * does not answer on the addresses this window's devices arrive from and
     * carries the lines that would fix it; the dialog stays open on it with every
     * typed field intact. A fault note would have dropped both.
     */
    private val _appAdd = MutableStateFlow<AppCreate?>(null)
    val appAdd: StateFlow<AppCreate?> = _appAdd.asStateFlow()

    fun clearAppAdd() { _appAdd.value = null }

    suspend fun refreshApps() {
        runCatching { client.apps() }
            .onSuccess { list ->
                if (list == null) {
                    _appsAvailable.value = false
                    return@onSuccess
                }
                _appsAvailable.value = true
                _apps.value = list
            }
            // ⚠⚠ A THROW IS NOT AN ANSWER, AND TREATING IT AS ONE HID THE FEATURE
            // FOR A WHOLE SESSION. This had no `onFailure` at all, which reads as
            // "leave it unknown" and was the right instinct — but the probe only
            // ran once, so unknown was final. `probeGet` already turns the
            // feature's own 404 into a null LIST above; everything that lands here
            // is a 401 during setup, a dead route or a timeout, none of which say
            // anything about whether this daemon has apps. So the flag is left
            // null and `shouldProbeApps` asks again next tick.
            .onFailure {
                if (it is HuginnClient.HuginnException && it.code == 404) _appsAvailable.value = false
            }
    }

    /** Probe one app now and adopt the refreshed row. */
    suspend fun probeApp(id: String) {
        runCatching { client.probeApp(id) }
            .onSuccess { row -> _apps.value = _apps.value.let { l -> l.copy(apps = l.apps.map { if (it.id == row.id) row else it }) } }
            .onFailure { note(Faults.ACTION, it) }
    }

    /**
     * Forget a failing route devices saved, then check the red rows again, so the
     * page turns green now rather than at the daemon's next sweep.
     */
    suspend fun forgetRoute(addr: String) {
        runCatching { client.forgetRoute(addr) }
            .onSuccess { _apps.value.apps.filter { it.reachable.ok == false }.forEach { probeApp(it.id) } }
            .onFailure { note(Faults.ACTION, it) }
    }

    /**
     * Add an app.
     *
     * ⚠⚠ THE 422 IS PUBLISHED, NOT NOTED (decision 54). It is the daemon saying
     * the prerequisite failed and handing over the lines that would clear it; the
     * dialog draws them under the fields it still holds.
     */
    /**
     * The "Also check from" list to send, or null to leave the key out: null when
     * it is empty and this daemon does not keep the field (appd < 3.9), where `[]`
     * bumped the row's version for nothing. A non-empty list is always sent, so a
     * daemon that drops it is caught doing so (2026-10-02).
     */
    private fun sentAddresses(form: AppForm): List<String>? =
        AppRules.splitAddresses(form.alsoCheck).takeIf { it.isNotEmpty() || AppRules.supportsRowAddresses(_apps.value) }

    suspend fun addApp(form: AppForm) {
        runCatching {
            client.createApp(
                name = form.name.trim(),
                url = form.url.trim(),
                kind = form.kind?.trim()?.ifBlank { null },
                notes = form.notes.trim().ifBlank { null },
                unit = form.unit.trim().ifBlank { null },
                addresses = sentAddresses(form),
            )
        }
            .onSuccess { answer ->
                _appAdd.value = answer
                answer.app?.let { row ->
                    if (AppRules.addressesDropped(sentAddresses(form).orEmpty(), row)) faults.fail(Faults.ACTION, AppRules.ADDRESSES_DROPPED)
                }
                if (answer.ok) refreshApps()
            }
            .onFailure { note(Faults.ACTION, it) }
    }

    /**
     * Edit one app.
     *
     * ⚠ THE 409 IS AN ANSWER, carrying the row as the host now holds it — the
     * saveScratchpad shape. The other client having saved first is the ordinary
     * outcome of two devices on one registry, so the current row is adopted
     * rather than thrown at the reader.
     */
    suspend fun saveApp(id: String, version: Int, form: AppForm) {
        runCatching {
            client.saveApp(
                id,
                version,
                name = form.name.trim(),
                url = form.url.trim(),
                kind = form.kind?.trim()?.ifBlank { null },
                notes = form.notes.trim(),
                unit = form.unit.trim(),
                addresses = sentAddresses(form),
            )
        }
            .onSuccess { saved ->
                if (!saved.conflict && AppRules.addressesDropped(sentAddresses(form).orEmpty(), saved.app)) {
                    faults.fail(Faults.ACTION, AppRules.ADDRESSES_DROPPED)
                }
                _apps.value = _apps.value.let { l ->
                    l.copy(apps = l.apps.map { if (it.id == saved.app.id) saved.app else it })
                }
                if (saved.conflict) refreshApps()
            }
            .onFailure { note(Faults.ACTION, it) }
    }

    suspend fun deleteApp(id: String) {
        runCatching { client.deleteApp(id) }
            .onSuccess { refreshApps() }
            .onFailure { note(Faults.ACTION, it) }
    }

    private val _sessions = MutableStateFlow<List<Session>>(emptyList())
    val sessions: StateFlow<List<Session>> = _sessions.asStateFlow()

    /** Sessions ended on purpose, kept with the command that brings them back. */
    private val _archives = MutableStateFlow<List<ArchivedSession>>(emptyList())
    val archives: StateFlow<List<ArchivedSession>> = _archives.asStateFlow()

    /**
     * Whether this daemon HAS archive. Null until the first probe answers.
     *
     * FEATURE DETECTION, not version parsing — the scratchpads precedent. False
     * hides the Archived section AND the right-click verb, because a menu entry
     * whose only outcome is a 404 is worse than no entry.
     */
    private val _archiveAvailable = MutableStateFlow<Boolean?>(null)
    val archiveAvailable: StateFlow<Boolean?> = _archiveAvailable.asStateFlow()

    /** Null until the first fetch settles, so a cold start never claims "no chats". */
    private val _listsLoaded = MutableStateFlow(false)
    val listsLoaded: StateFlow<Boolean> = _listsLoaded.asStateFlow()

    /**
     * The same, for sessions, and it is a SECOND flag rather than the same one:
     * the sessions list was being told "loaded" by the chats fetch returning, so a
     * cold start where chats answered and sessions did not drew "No sessions" —
     * a confident claim about a list nothing had read yet.
     */
    private val _sessionsLoaded = MutableStateFlow(false)
    val sessionsLoaded: StateFlow<Boolean> = _sessionsLoaded.asStateFlow()

    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status.asStateFlow()

    private val _plan = MutableStateFlow<Plan?>(null)
    val plan: StateFlow<Plan?> = _plan.asStateFlow()

    private val _usage = MutableStateFlow<Usage?>(null)
    val usage: StateFlow<Usage?> = _usage.asStateFlow()

    /**
     * Headroom, polled WHEREVER THE READER IS. Null until the first answer, and
     * null forever on a daemon older than 3.0.0.
     *
     * Everything else about usage on this client is gated on the Status pane being
     * open ([refreshStatus] is called only there, and `/v1/usage` behind it walks
     * every transcript). That gate is right for those two and wrong for this one:
     * headroom is the number that decides whether tonight's run finishes, the
     * daemon serves it from a file it already keeps, and a number nobody sees
     * until they go looking for it is the exact failure this wave exists to fix.
     */
    private val _headroom = MutableStateFlow<Headroom?>(null)
    val headroom: StateFlow<Headroom?> = _headroom.asStateFlow()

    /**
     * What the client is failing at NOW. See [Faults] — the single nullable string
     * this replaced was written on every failure and cleared only by a click, so
     * one 401 pinned "unauthorized" to the status line for the rest of the run.
     */
    private val faults = Faults()
    val error: StateFlow<String?> = faults.current

    /** The click on the status line. Hides that message; a different one still shows. */
    fun clearError() = faults.dismiss()

    /** Whether the watch stream is currently attached. The one honest liveness mark. */
    private val _watchConnected = MutableStateFlow(false)
    val watchConnected: StateFlow<Boolean> = _watchConnected.asStateFlow()

    /**
     * Screen sharing: the cards, the banners, and the capture of what the person
     * accepted on this computer. Frames go up through [client], so through the
     * core: this app never holds the daemon token. Fed every digest by
     * [watchLoop]; while the stream is down a capture confirms its share first.
     */
    val shares = com.silencelen.huginn.desktop.share.DesktopShares(
        scope = scope,
        calls = client,
        clientId = { settings.clientIdNow() },
        clientName = { deviceName() },
        watchLive = { _watchConnected.value },
        // Locking this computer ends every share it captures, as on Android.
        // Asked only while a capture runs; nothing is loaded or run before that.
        lock = com.silencelen.huginn.desktop.share.SessionLocks.forThisComputer(),
    )

    /** Its outings on this computer's desktop, while another program is in use. */
    val deskBuddy = deskBuddyOf(this, buddyClock)

    /** Bumped every time the digest changes, so views can re-read without polling. */
    private val _watchTick = MutableStateFlow(0L)
    val watchTick: StateFlow<Long> = _watchTick.asStateFlow()

    private val _route = MutableStateFlow(settings.baseUrlNow())
    val route: StateFlow<String> = _route.asStateFlow()

    // ------------------------------------------------------ pinned routes

    private val _routeBook = MutableStateFlow(settings.routeBookNow())
    val routeBook: StateFlow<RouteBook> = _routeBook.asStateFlow()

    /**
     * The state dots and "last reached" words. Never an input to selection.
     *
     * ⚠ SEEDED FROM THE STORE, not empty. An empty map makes every launch skip
     * the hysteresis and take the first address that answers in the owner's
     * order — see [com.silencelen.huginn.data.HuginnSettings.routeHealth].
     */
    private val _routeHealth = MutableStateFlow(settings.routeHealthNow())
    val routeHealth: StateFlow<Map<String, RouteHealth>> = _routeHealth.asStateFlow()

    /**
     * A route that answered and that this client WILL NOT ADOPT BY ITSELF — see
     * [RouteResolver.Choice.Stay.Candidate]. Offered under the list, null otherwise.
     */
    private val _routeCandidate = MutableStateFlow<com.silencelen.huginn.data.PinnedRoute?>(null)
    val routeCandidate: StateFlow<com.silencelen.huginn.data.PinnedRoute?> = _routeCandidate.asStateFlow()

    /**
     * Marks the active route as having just worked, from REAL traffic.
     *
     * ⚠ ITS OWN DOC COMMENT USED TO SAY THIS AND IT WAS NOT TRUE. Both callers
     * were the success branch of `/v1/status`, which is polled only while the
     * Status pane is open — so the row aged through 42 `/v1/chats`, 42
     * `/v1/sessions` and an attached watch stream on the very route serving them.
     * The client's own response path calls this now ([RouteWitness]); the two
     * status polls still do as well, and are harmless because `touch` is
     * idempotent within a millisecond.
     *
     * See [RouteResolver.touch]: it writes `lastSeenAt`, never `lastOkAt`, so
     * the three-failures re-probe still sweeps rather than finding the dead
     * route "fresh" seconds after its last success.
     */
    /**
     * Tell the daemon which routes this desk USES — when a route answers, and again
     * whenever that set changes. They become addresses every app is REQUIRED to be
     * at (appd 3.9). An older daemon 404s; that is the end of it until next launch.
     *
     * ⚠ WHENEVER IT CHANGES, NOT ONCE (2026-10-02). A report replaces this desk's
     * earlier one on appd 3.9.1, so a route deleted from the book has to reach the
     * daemon or it stays required of every app. Only the routes this desk uses go
     * up ([AppRules.routeHosts]); a host the daemon would refuse is held back and
     * said on the Apps page ([appsRouteNotice]) instead of vanishing.
     */
    private val routesLock = Any()
    private var routesReportedAs: List<String>? = null
    private var routesUnsupported = false
    private var routesReporting = false
    private val _appsRouteNotice = MutableStateFlow<String?>(null)
    val appsRouteNotice: StateFlow<String?> = _appsRouteNotice.asStateFlow()
    /** This computer's name, which the Apps page shows beside a route it saved. */
    private fun deviceName(): String? =
        (System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME"))?.trim()?.takeIf { it.isNotEmpty() }
            ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull()

    private fun reportRoutesOnce() {
        val report = AppRules.routeReport(_routeBook.value, _routeHealth.value)
        synchronized(routesLock) {
            if (routesUnsupported || routesReporting || report.hosts == routesReportedAs) return
            routesReporting = true
        }
        scope.launch {
            try {
                runCatching { client.reportRoutes(report.hosts, deviceName()) }
                    .onSuccess { answer ->
                        synchronized(routesLock) {
                            if (!answer.supported) routesUnsupported = true else routesReportedAs = report.hosts
                        }
                        _appsRouteNotice.value = AppRules.routeNotice(report.refused + answer.refused)
                    }
            } finally {
                synchronized(routesLock) { routesReporting = false }
            }
        }
    }

    private fun noteRouteReached(fromUrl: String? = null, status: Int = 200) {
        val active = _routeBook.value.active ?: return
        reportRoutesOnce()
        val now = System.currentTimeMillis()
        // Called with no URL by the two status polls, which already know the call
        // succeeded on the active route; called with one from the HTTP layer,
        // where neither is known and both have to be asked. A probe of a CANDIDATE
        // address goes through the same engine, so "it came back 200" is not on
        // its own evidence about the route this client is pinned to.
        if (fromUrl != null && !RouteWitness.stamps(status, fromUrl, active.url, _routeHealth.value[active.id], now)) {
            return
        }
        val next = RouteResolver.touch(_routeHealth.value, active.id, now)
        if (next == _routeHealth.value) return
        saveHealth(next)
    }

    /** The health cache and its persisted copy, together. */
    private fun saveHealth(health: Map<String, RouteHealth>) {
        _routeHealth.value = health
        scope.launch { runCatching { settings.setRouteHealth(health, System.currentTimeMillis()) } }
    }

    private val _resolvingRoute = MutableStateFlow(false)
    val resolvingRoute: StateFlow<Boolean> = _resolvingRoute.asStateFlow()

    /** A refusal or an outcome, shown under the list rather than swallowed. */
    private val _routeNote = MutableStateFlow<String?>(null)
    val routeNote: StateFlow<String?> = _routeNote.asStateFlow()

    /**
     * ⚠ A 401 DOES NOT COUNT. An answering daemon that rejects the token proves
     * the route works, and re-resolving on it would answer a token problem with
     * a network search.
     */
    private val routeFailures = RouteFailures()


    /** The name the connection indicator and the diagnostics report say. */
    val routeName: String get() = _routeBook.value.activeName

    /** Forgets the note under the route list — a form opening or being cancelled. */
    fun clearRouteNote() { _routeNote.value = null }

    /**
     * Pin this route — and SAY that pinning turned the search off.
     *
     * ⚠ D-22. "USE" HAD A SECOND EFFECT NOBODY ANNOUNCED. Pressing it on a route
     * row silently wrote `autoSwitch = false`; the toggle 190px below flipped and
     * rewrote its own summary, which is the whole of the notice a reader got —
     * and only if they happened to be looking at it rather than at the row they
     * had just pressed. The pairing is CORRECT (choosing a route by hand and
     * having the resolver move off it again is the bug the pin exists to prevent),
     * so what was missing was the sentence, not the behaviour.
     *
     * Said only when it actually changed something: a book that was already
     * pinned gets no note, because nothing happened to report.
     */
    fun activateRoute(id: String) {
        scope.launch {
            val wasAuto = _routeBook.value.autoSwitch
            if (!editRoutesNow { it.activate(id).withAutoSwitch(false) }) return@launch
            // AFTER the edit: `editRoutesNow` clears the note on every success, so
            // a note set before it would be the one thing this call did not do.
            if (wasAuto) _routeNote.value = autoSwitchOffNote(_routeBook.value.activeName)
        }
    }

    /**
     * Adopt the offered route — the person saying so that [RouteResolver] waits
     * for before it will send a bearer over a plain-http address nobody typed.
     */
    fun useRouteCandidate(id: String) {
        _routeCandidate.value = null
        activateRoute(id)
    }

    fun addRoute(name: String, url: String) = editRoutes { it.add(name, url, System.currentTimeMillis()) }

    /**
     * Setup's address step: ONE address, typed once (owner, 2026-10-16: the full
     * route-list editor took twenty clicks on a first run). Sets the address in
     * use as one book edit: an address already in the book becomes the active
     * one; a new one REPLACES the active address, because the field shows that
     * address and editing it means "this one instead". It used to be added
     * beside it, so a mistyped address the step then refused stayed in the book,
     * was handed to huginn core with the rest, and sat in its route book as a
     * second address (run 4: 192.166.2.117). Adds only into an empty book.
     * Null on success; otherwise the guard's own sentence.
     */
    suspend fun useAddress(url: String): String? {
        if (url.isBlank()) return "Enter your server's address first."
        val typed = withHuginnPort(url)
        val ok = editRoutesNow { book -> addressEdit(book, typed, System.currentTimeMillis()) }
        return if (ok) null else _routeNote.value ?: "The server did not accept this address."
    }

    fun renameRoute(id: String, name: String) = editRoutes { it.rename(id, name) }

    fun setRouteUrl(id: String, url: String) = editRoutes { it.setUrl(id, url) }

    /**
     * A name and an address saved together, as ONE book operation — which is
     * what the route form's Save is. See [routeEdits].
     */
    fun editRoute(id: String, name: String, url: String) =
        editRoutes { it.rename(id, name).setUrl(id, url) }

    fun moveRoute(id: String, delta: Int) = editRoutes { it.move(id, delta) }

    fun removeRoute(id: String) = editRoutes { it.remove(id) }

    /**
     * ⚠ PERSIST, THEN PROBE. Both halves used to be launched independently, so
     * the probe read the book with autoSwitch still false, `RouteResolver.resolve`
     * short-circuited on the pin, and turning the setting ON answered "pinned to
     * <name> — switch automatically to move". force=true as well: on a fresh
     * health map an unforced resolve answers Stay and probes nothing.
     */
    fun setAutoSwitch(on: Boolean) {
        scope.launch {
            editRoutesNow { it.withAutoSwitch(on) }
            if (on) resolveRoute(force = true)
        }
    }

    /**
     * THE MANUAL RE-PROBE THIS CLIENT NEVER HAD. Until routes, the desktop
     * resolved exactly once — from [start] — and then never again: no button, no
     * failure-driven retry. A laptop that moved between the tailnet and the mesh
     * after launch simply stayed broken until it was restarted.
     */
    fun findLiveRoute() {
        scope.launch { resolveRoute(force = true) }
    }

    /**
     * ⚠ ONE EDIT AT A TIME. Every mutation here is read-modify-write across a
     * SUSPENSION and `_routeBook` is only republished afterwards, so two edits
     * launched from one gesture — the route form's Save used to send a rename and
     * an address change as two — both read the pre-edit book and whichever wrote
     * last silently discarded the other. On this client the coroutines run on the
     * Default pool, which made the casualty random rather than merely wrong.
     */
    private val routeEdits = Mutex()

    /**
     * Every list edit runs through here, so a refusal from the guard or the
     * eight-pin cap is REPORTED rather than swallowed.
     */
    private fun editRoutes(edit: (RouteBook) -> RouteBook) {
        scope.launch { editRoutesNow(edit) }
    }

    /** [editRoutes], awaited — for a caller that must act on the SETTLED book. */
    private suspend fun editRoutesNow(edit: (RouteBook) -> RouteBook): Boolean =
        routeEdits.withLock {
            val next = runCatching { edit(_routeBook.value) }
                .onFailure { _routeNote.value = LinkWords.of(it, RouteGuard.REFUSED) }
                .getOrNull() ?: return@withLock false
            _routeNote.value = null
            applyBook(next)
            true
        }

    private suspend fun applyBook(book: RouteBook) {
        val settled = book.normalized()
        settings.setRouteBook(settled)
        _routeBook.value = settled
        if (settled.activeUrl == _route.value) return
        _route.value = settled.activeUrl
        routeFailures.ok()
        buddy.rerouted()
        garden.rerouted()
        // ⚠ RECONNECT NOW, not on the next poll tick. Adding the first route on a
        // fresh install is the case that made this obvious: the list said the pin
        // was in use while the status bar still carried "No route yet" and every
        // dot was grey, because the poll is gated on window visibility and the
        // last error is only cleared by a call that succeeds.
        if (settled.activeUrl.isNotBlank()) {
            refreshStatus()
            refreshChats()
            refreshSessions()
        }
    }

    /**
     * Counts a failed call against the active route and looks for another one
     * after three in a row. Called from the poll loop's own error path, which is
     * the one place that sees every ordinary request fail.
     */
    private fun noteRouteFailure(t: Throwable) {
        if (t is HuginnClient.HuginnException) { routeFailures.ok(); return }
        if (routeFailures.fail()) scope.launch { resolveRoute() }
    }

    /**
     * Every watch digest, handed to the always-on layer (the notification router
     * and the tray) on the watch loop's own coroutine.
     *
     * A callback rather than a StateFlow deliberately: a StateFlow CONFLATES equal
     * values, so two consecutive digests that happened to compare equal would
     * silently become one — and on this path a dropped digest is a notification
     * that never fires.
     */
    var onDigest: ((Watch) -> Unit)? = null

    // -------------------------------------------------------------- loading

    suspend fun refreshChats() {
        runCatching { client.chats() }
            // THE SUCCESS CLEARS THE FAULT. This line is the whole of the stale
            // status bar fix: without it the bar accumulates rather than reports.
            .onSuccess { _chats.value = it; _listsLoaded.value = true; faults.ok(Faults.CHATS) }
            .onFailure { note(Faults.CHATS, it) }
    }

    /**
     * Deliberately does NOT raise a fault on failure. A daemon older than Rounds
     * 404s here forever, and a status bar that permanently reports a missing
     * feature as a fault is how a reader learns to stop reading it.
     */
    suspend fun refreshRounds() {
        runCatching { client.rounds() }.onSuccess { _rounds.value = it }
    }

    /** Silent on failure for the same reason as rounds: an older daemon 404s here. */
    suspend fun refreshDevices() {
        runCatching { client.devices() }.onSuccess { _devices.value = it }
    }

    /**
     * Opens a chat that runs on [deviceId].
     *
     * The daemon refuses here if the machine is asleep or too narrowly scoped, and
     * that refusal is the useful moment to hear it — so the error surfaces as a
     * fault rather than being swallowed.
     */
    /**
     * A chat on whichever machine is serving, in one act. The first available
     * local row is the door — an unstarted chat can still be re-pointed at
     * another machine from its model menu (daemon 2.77.0). Throws so callers
     * report through their own channel, like every other create here.
     */
    suspend fun startLocalChat(early: Early = keyboard.ahead.claims()) {
        openNewChat(early) {
        // ⚠ NOT MERELY THE FIRST LOCAL ROW (P-21). The serving catalog carries
        // `nomic-embed` beside the chat models, and an embedder answers a vector
        // — "the first available" would open a chat that cannot work.
        val local = client.models().firstOrNull {
            it.family == "local" && it.available && !ModelLabels.isEmbedding(it)
        } ?: throw IllegalStateException("No computer offers a local model right now.")
            client.createChat("ask", model = local.id)
        }
        refreshChats()
    }

    /**
     * A NEW Claude chat carrying an escalation handoff in its DRAFT — the
     * user-driven half of the conduits. Nothing is sent: the person reads,
     * edits and sends. The local chat is untouched.
     */
    suspend fun escalateWithDraft(draft: String) {
        runCatching {
            val made = client.createChat("ask")
            drafts.set(com.silencelen.huginn.data.DraftBook.chatKey(made.id), draft)
            openChat(made.id)
            openView(View.CHATS)
            refreshChats()
        }.onFailure { note(Faults.ACTION, it) }
    }

    suspend fun startChatOn(deviceId: String, mode: String, early: Early = keyboard.ahead.claims()) {
        // Faults.ACTION, not CHATS: the audit caught these refusals filed
        // under the polled source, which the next successful 5s chats poll
        // CLEARS - the reason vanished before anyone read it. A hand action's
        // outcome belongs to the source no poll ever touches.
        runCatching { openNewChat(early) { client.createChat(mode, host = deviceId) } }
            .onSuccess { refreshChats() }
            .onFailure { note(Faults.ACTION, it) }
    }

    suspend fun forgetDevice(id: String) {
        runCatching { client.deleteDevice(id) }
            .onSuccess { refreshDevices() }
            .onFailure { note(Faults.ACTION, it) }
    }

    /**
     * Takes this computer back out of huginn entirely: every row the daemon holds
     * for this machine, then the token, the enrolment handle and the drafts here.
     *
     * SERVER FIRST, and that ordering is the whole design. The token is what
     * authorises the DELETE, so a local wipe that ran first would leave rows
     * nobody could retire — the exact failure the CLI's `off` verb was fixed for.
     * On any failure NOTHING local changes, so the action is safe to press again
     * once the daemon is reachable.
     *
     * The MACHINE, not the row: a box that also serves local models holds two
     * enrolments on purpose, and "remove this computer's access" that left the
     * serving credential behind would be a lie about what it did. Same grouping
     * as the human-facing Forget button — filter by the daemon's machine key.
     *
     * Idempotent by construction: a machine with no rows left (a previous attempt
     * that deleted them and then lost the window) is success, not an error, so
     * pressing it again finishes the job.
     */
    suspend fun removeThisComputer(): Result<Int> {
        val key = CoreDevice.machineKey(CoreDevice.defaultName())
        // Listing is part of the server half: if this cannot be asked, nothing is
        // known about what is out there and nothing local may be touched.
        val all = runCatching { client.devices() }
            .onFailure { note(Faults.ACTION, it) }
            .getOrElse { return Result.failure(it) }

        // The machine key finds the whole box; the stored enrolment id is the
        // belt to its braces. They are not the same net: a row enrolled before
        // machine keys existed, or one whose key this build cannot compute (an
        // unresolvable hostname), would be missed by grouping alone — and missing
        // it is the one outcome that matters, because the token about to be
        // cleared is the only thing that could ever have retired it.
        val myId = settings.deviceIdNow().takeIf { it.isNotBlank() }
        val mine = all.filter { (key != null && it.machine == key) || (myId != null && it.id == myId) }
        for (d in mine) {
            val r = runCatching { client.deleteDevice(d.id) }
            if (r.isFailure) {
                val e = r.exceptionOrNull()!!
                note(Faults.ACTION, e)
                refreshDevices()
                return Result.failure(e)
            }
        }

        // ⚠ THE CORE HOLDS ITS OWN COPY OF THE TOKEN, and a core that did not
        // unpair keeps it, stays enabled, and enrols again at its next start —
        // on a machine the owner was just told is removed. So a core that is installed but does not confirm is a
        // FAILED removal: nothing local is cleared, the desktop keeps its token,
        // and pressing Remove again finishes the job (the rows are already gone,
        // so the retry is just this step). A machine with no core is unaffected.
        coreDevice.unpair().onFailure {
            note(Faults.ACTION, it)
            return Result.failure(it)
        }
        settings.clearForRemoval()
        _devices.value = emptyList()
        return Result.success(mine.size)
    }

    suspend fun runRound(id: String) {
        runCatching { client.runRound(id) }
            .onSuccess { refreshRounds() }
            .onFailure { note(Faults.ACTION, it) }
    }

    /**
     * This machine's IANA zone, sent when a Round is written here.
     *
     * The shared editor is multiplatform and has no calendar, so it never names a
     * zone; without this the daemon falls back to the HOST's, which is usually the
     * same and quietly is not when it isn't.
     */
    fun deviceZone(): String? =
        runCatching { java.util.TimeZone.getDefault().id?.takeIf { it.isNotBlank() } }.getOrNull()

    /** @return null on success, otherwise the daemon's reason — not ours. */
    suspend fun createRound(draft: RoundDraft): String? =
        runCatching {
            client.createRound(
                title = draft.title.trim(),
                prompt = draft.prompt.trim(),
                schedule = draft.toSchedule(deviceZone()),
                goal = draft.goal.trim(),
                mode = draft.mode,
                notifyWhen = draft.notifyWhen,
                host = draft.host.takeIf { it != "local" },
            )
        }.fold({ refreshRounds(); null }, { LinkWords.of(it, "Not created.") })

    suspend fun saveRound(id: String, draft: RoundDraft): String? =
        runCatching {
            client.updateRound(
                id = id,
                title = draft.title.trim(),
                prompt = draft.prompt.trim(),
                schedule = draft.toSchedule(deviceZone()),
                // Sent even when blank: clearing a goal is a real edit.
                goal = draft.goal.trim(),
                mode = draft.mode,
                notifyWhen = draft.notifyWhen,
                host = draft.host,
            )
        }.fold({ refreshRounds(); null }, { LinkWords.of(it, "Not saved.") })

    /**
     * Carries on from a finished Round, in a fresh chat on the same machine.
     * The report lands as a draft, never a sent message — see the phone's twin.
     */
    suspend fun continueRound(round: Round): String? {
        // The refusal is SHOWN, not swallowed: the audit caught "Carry on"
        // doing nothing with no message when the daemon said no (machine gone,
        // scope narrowed) — a button that silently does nothing is a broken
        // button as far as the person pressing it can tell.
        val c = runCatching {
            client.createChat(mode = round.mode, model = round.model, effort = round.effort,
                host = round.host.takeIf { it != "local" })
        }.onFailure { note(Faults.ACTION, it) }.getOrNull() ?: return null
        drafts.set(com.silencelen.huginn.data.DraftBook.chatKey(c.id), com.silencelen.huginn.ui.followUpDraft(round))
        refreshChats()
        openChat(c.id)
        return c.id
    }

    /**
     * Asks the host to rewrite one field of a Round being drafted.
     *
     * Nothing is saved and no list is refreshed: this is a PROPOSAL the editor
     * shows, and the Round — if it exists at all yet — is untouched until Save.
     * A thrown failure becomes an error IN the result rather than a fault banner;
     * the editor has a quiet line for it, and "the model was busy" is not a fault.
     */
    suspend fun polishRound(draft: RoundDraft, field: String): PolishResult =
        runCatching {
            client.polishRound(
                field = field,
                title = draft.title.trim(),
                prompt = draft.prompt.trim(),
                goal = draft.goal.trim(),
                mode = draft.mode,
            )
        }.getOrElse { PolishResult(error = LinkWords.of(it, "Polish cannot help right now.")) }

    /** The schedule goes; the reports it already wrote are chats and stay. */
    suspend fun deleteRound(id: String): String? =
        runCatching { client.deleteRound(id) }
            .fold({ refreshRounds(); null }, { LinkWords.of(it, "Not deleted.") })

    /** "I have read this and dealt with it", or Undo. Optimistic, then corrected. */
    suspend fun acknowledgeRound(id: String, acknowledged: Boolean) {
        val stamp = if (acknowledged) System.currentTimeMillis() / 1000 else null
        _rounds.value = _rounds.value.map { r ->
            // ⚠ A local val, not `r.lastRun` twice: it is a public property of
            // another module, so Kotlin will not smart-cast it after the null
            // check — the compiler cannot prove :core did not change it in
            // between. The same shape fails identically in the desktop store.
            val run = r.lastRun
            if (r.id == id && run != null) r.copy(lastRun = run.copy(acknowledgedAt = stamp)) else r
        }
        runCatching { client.ackRound(id, acknowledged) }
            .onSuccess { updated -> _rounds.value = _rounds.value.map { if (it.id == id) updated else it } }
            .onFailure { note(Faults.CHATS, it); refreshRounds() }
    }

    suspend fun setRoundEnabled(id: String, enabled: Boolean) {
        // Optimistic, then corrected by the server's own answer.
        _rounds.value = _rounds.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        runCatching { client.updateRound(id, enabled = enabled) }
            .onSuccess { updated -> _rounds.value = _rounds.value.map { if (it.id == id) updated else it } }
            .onFailure { note(Faults.CHATS, it); refreshRounds() }
    }

    /** The session [from] is called [to] from now on, also before the next list says so: what is open over it goes by its row. Where the list has it already, [from] is the next one with that name. */
    fun calls(from: String, to: String) = _sessions.update { all -> if (all.any { it.name == to }) all else all.map { if (it.name == from) it.copy(name = to) else it } }

    suspend fun refreshSessions(fetch: suspend () -> List<Session> = { client.sessions(preview = true) }) {
        // preview=1: the list rows show what each session is doing, which is the
        // only thing that makes the list worth reading at a glance.
        runCatching { fetch() }
            .onSuccess { landSessions(it); _sessionsLoaded.value = true; faults.ok(Faults.SESSIONS) }
            .onFailure { note(Faults.SESSIONS, it) }
    }

    // ------------------------------------------------------ restart to update

    /**
     * Restarts the daemon is HOLDING, by session, from each request's own answer
     * ([RestartResult]): what it waits on, or that one was already under way.
     * Drawn on the row the way a queued send is, so a reader who asked and
     * walked away can see the restart is still owed. Swept in [landSessions]:
     * the row reporting the cycle (`runtime.restarting`), a stale row coming
     * back fresh, the session going, or [RESTART_HOLD_MS] passing (a daemon
     * that dropped the job without a word) all end it.
     */
    private val _restartHolds = MutableStateFlow<Map<String, RestartHold>>(emptyMap())
    val restartHolds: StateFlow<Map<String, RestartHold>> = _restartHolds.asStateFlow()

    /**
     * Ask the daemon to restart [name]'s Claude Code so it loads what a launch
     * loads now (R5). A send-queue JOB on the host: 202 queues it and the answer
     * names what holds it; a 409 `restarting` is one already under way, which is
     * the outcome asked for. Any other refusal is the daemon's own sentence on
     * the status line, like [reviveArchive]'s. [force] skips the `attached` hold
     * only — sent only after the row's confirm, never by default.
     *
     * No refresh here: the hold is the immediate feedback, and the list poll
     * brings the row's `runtime` round within its tick.
     */
    suspend fun restartSession(
        name: String,
        force: Boolean = false,
        createdAt: Long? = null,
        restart: suspend (String, Boolean) -> RestartResult = { n, f -> client.restartSession(n, f, createdAt) },
    ) {
        val wasStale = _sessions.value.firstOrNull { it.name == name }?.runtime?.stale == true
        runCatching { restart(name, force) }
            .onSuccess { r ->
                _restartHolds.value = _restartHolds.value +
                    (name to RestartHold(r.blockedBy, r.alreadyQueued, wasStale, System.currentTimeMillis()))
            }
            .onFailure { note(Faults.ACTION, it) }
    }

    /** [landSessions]' half of [restartHolds]: which holds the new rows end. */
    private fun sweepRestartHolds(rows: List<Session>, now: Long = System.currentTimeMillis()) {
        val holds = _restartHolds.value
        if (holds.isEmpty()) return
        _restartHolds.value = holds.filter { (name, hold) ->
            val rt = rows.firstOrNull { it.name == name }?.runtime ?: return@filter false
            // Cycling now, or a stale row that came back fresh: the restart happened.
            if (rt.restarting) return@filter false
            if (hold.wasStale && !rt.stale) return@filter false
            now - hold.at < RESTART_HOLD_MS
        }
    }

    /**
     * The sessions list, with the one thing the wire does not say read out of it.
     *
     * ⚠⚠ P-19. `lib/softend.js` abandons an auto-end when the session asks a
     * question, and the daemon reports that by DELETING the pending record — so
     * all `/v1/sessions` says is `softEnding` going false, which is also what a
     * wrap-up that worked looks like. The difference is whether the session is
     * still in the list and asking something. `WrapUpWatch` owns the rule and is
     * asserted in :core; it needs the previous reading, so the list has one
     * writer.
     */
    private fun landSessions(rows: List<Session>) {
        val cancelled = WrapUpWatch.cancelled(windingDown, rows)
        windingDown = WrapUpWatch.winding(rows)
        _sessions.value = rows
        queuedDrafts.follow(rows.associate { it.name to it.createdAt })
        sweepRestartHolds(rows)
        if (cancelled.isNotEmpty()) {
            _wrapUpNotices.value = _wrapUpNotices.value + cancelled.associateWith { name -> WrapUpWatch.notice(rows.firstOrNull { it.name == name }) }
        }
    }

    /** Which sessions were winding down at the last reading. See [landSessions]. */
    private var windingDown: Set<String> = emptySet()

    private val _wrapUpNotices = MutableStateFlow<Map<String, String>>(emptyMap())

    /** "Wrap-up held — it asked a question", per session. Empty almost always. */
    val wrapUpNotices: StateFlow<Map<String, String>> = _wrapUpNotices.asStateFlow()

    fun dismissWrapUpNotice(name: String) {
        if (name !in _wrapUpNotices.value) return
        _wrapUpNotices.value = _wrapUpNotices.value - name
    }

    /** A fresh wrap-up supersedes the last one's verdict. */
    fun notingSoftEnd(name: String) = dismissWrapUpNotice(name)

    /**
     * The archived list, and the flag that says whether this daemon has them.
     *
     * Silent on failure and only a 404 is recorded — the same shape as
     * [refreshPads] and refreshRounds. A status bar that permanently reports a
     * missing feature as a fault is a status bar people stop reading.
     */
    suspend fun refreshArchives() {
        runCatching { client.archives() }
            .onSuccess { _archives.value = ArchiveRules.ordered(it); _archiveAvailable.value = true }
            .onFailure {
                if (it is HuginnClient.HuginnException && it.code == 404) _archiveAvailable.value = false
            }
    }

    /**
     * Archive sessions: end them for good, keeping the way back into each.
     *
     * Graceful, like the wind-down it is built on — so this returns while they
     * are still on screen winding down, and the rows appear when they settle.
     *
     * ⚠ THE REFUSAL IS RE-THROWN, not swallowed. "answer the waiting question
     * first, then archive the session" is the most useful thing this action ever
     * says, and [act]'s note surfaces the daemon's own sentence; a caught-and-
     * summarised failure here would turn it into "could not archive".
     */
    suspend fun archiveSessions(names: List<String>, now: Boolean = false, since: Map<String, Long> = emptyMap()) {
        val refused = mutableListOf<String>()
        for (n in names) {
            runCatching { client.archiveSession(n, now = now, createdAt = since[n]) }
                .onSuccess {
                    drafts.clear(DraftBook.sessionKey(n))
                    sentHistory.clear(DraftBook.sessionKey(n))
                    queuedDrafts.drop(n)
                }
                .onFailure { refused += "$n: ${LinkWords.of(it, "refused")}" }
        }
        refreshSessions()
        refreshArchives()
        check(refused.isEmpty()) { refused.joinToString("; ") }
    }

    /**
     * Kill sessions, each on its own, with its draft and history going with it.
     *
     * ⚠ ONE REFUSAL DOES NOT STOP THE REST. This was a plain loop: a session
     * that ended while the confirm dialog was open answered 404, the loop threw
     * there, and every session after it kept running while even the ones
     * already killed kept their drafts. Refusals are NAMED, as in
     * [archiveSessions]: the daemon's bare sentence did not say which session.
     */
    suspend fun killSessions(names: List<String>, since: Map<String, Long> = emptyMap(), kill: suspend (String) -> Unit = { client.killSession(it, since[it]) }) {
        val refused = mutableListOf<String>()
        for (n in names) {
            runCatching { kill(n) }
                .onSuccess {
                    underWay.deleted(DraftBook.sessionKey(n))
                    drafts.clear(DraftBook.sessionKey(n))
                    sentHistory.clear(DraftBook.sessionKey(n))
                    queuedDrafts.drop(n)
                    if (_sessionName.value == n) openSession(null)
                }
                .onFailure { refused += "$n: ${LinkWords.of(it, "refused")}" }
        }
        refreshSessions()
        check(refused.isEmpty()) { "Not killed: ${refused.joinToString("; ")}" }
    }

    /**
     * Wrap sessions up, each on its own: a session waiting on a question (or a
     * plain shell) answers 409, and that must not keep the wrap-up from the
     * rest — the same loop as [killSessions]. A soft end SENDS a message and the
     * session lives on (a wrap-up question cancels the auto-end), so drafts and
     * history are deliberately NOT cleared here.
     */
    suspend fun softEndSessions(names: List<String>, since: Map<String, Long> = emptyMap(), end: suspend (String) -> Unit = { client.softEndSession(it, createdAt = since[it]) }) {
        val refused = mutableListOf<String>()
        for (n in names) {
            notingSoftEnd(n)
            runCatching { end(n) }.onFailure { refused += "$n: ${LinkWords.of(it, "refused")}" }
        }
        refreshSessions()
        check(refused.isEmpty()) { "Not wrapped up: ${refused.joinToString("; ")}" }
    }

    /**
     * Bring one back and open it.
     *
     * The name comes from the HOST, never from the row: the old one is taken when
     * free and numbered when not, so opening `row.tmuxName` would show a session
     * that does not exist — or a stranger that reused the name.
     */
    suspend fun reviveArchive(row: ArchivedSession) {
        runCatching { client.reviveArchive(row.id) }
            .onSuccess { r ->
                refreshSessions()
                refreshArchives()
                openSession(r.name)
            }
            .onFailure { note(Faults.ACTION, it) }
    }

    suspend fun deleteArchive(row: ArchivedSession) {
        runCatching { client.deleteArchive(row.id) }
            .onSuccess {
                // The pane cannot outlive the row it is reading.
                if (_archiveRead.value?.id == row.id) _archiveRead.value = null
                refreshArchives()
            }
            .onFailure { note(Faults.ACTION, it) }
    }

    // ------------------------------------------ one archive, read only

    /**
     * The conversation of ONE archived session, as the detail pane draws it.
     *
     * ⚠ NOT A SESSION, AND NOT POLLED. Every other detail this store holds is
     * keyed on a tmux NAME and followed; this is keyed on the Claude session
     * uuid, read once from a copy on disk, and has nothing behind it to poll or
     * type at. It shares the detail half with [SessionView], so exactly one of
     * the two may be set — see [openSession].
     */
    data class ArchiveRead(
        val id: String,
        val title: String?,
        val page: TranscriptPage? = null,
        val loading: Boolean = true,
        /** Why there is nothing to show: the copy is gone, or the read failed. */
        val note: String? = null,
    )

    private val _archiveRead = MutableStateFlow<ArchiveRead?>(null)
    val archiveRead: StateFlow<ArchiveRead?> = _archiveRead.asStateFlow()

    /** Open one archive in the detail pane, read only. */
    fun openArchive(row: ArchivedSession) {
        keyboard.asks(null)
        _view.value = View.SESSIONS
        // The live session lets go of the pane, for the same reason the archive
        // does in [openSession]: one detail half, one occupant. And so does the
        // ended card — reading the archive IS the thing it was offering.
        _sessionName.value = null
        _sessionEnded.value = null
        if (_archiveRead.value?.id == row.id && _archiveRead.value?.loading == false) return
        _archiveRead.value = ArchiveRead(id = row.id, title = ArchiveRules.label(row), loading = true)
        scope.launch {
            val outcome = runCatching { client.archiveTranscript(row.id) }
            val current = _archiveRead.value
            // A late answer must not paint itself over whatever the reader opened
            // while it was in flight.
            if (current?.id != row.id) return@launch
            _archiveRead.value = outcome.fold(
                onSuccess = { page ->
                    // ⚠ NULL IS THE 404 — "no such archive" AND "this daemon has
                    // no such route" at once. Either way there is nothing to read.
                    current.copy(
                        page = page,
                        loading = false,
                        note = if (page == null) ARCHIVE_TRANSCRIPT_GONE else null,
                    )
                },
                // The 409 carries the daemon's own sentence about which copies
                // went, which beats any summary of ours.
                onFailure = { t ->
                    current.copy(
                        loading = false,
                        note = LinkWords.of(t, ARCHIVE_TRANSCRIPT_GONE),
                    )
                },
            )
        }
    }

    fun closeArchive() { _archiveRead.value = null }

    /**
     * One read of `/v1/headroom`.
     *
     * A failure is left to the fault sweeper rather than raised: the ONLY
     * expected failure is a 404 from a daemon that has no headroom subsystem, and
     * putting "not found" in the status line of every client talking to an older
     * host would be a permanent error about a feature that host never had. The
     * pill simply stays hidden, which is the documented compat answer.
     */
    suspend fun refreshHeadroom() {
        runCatching { client.headroom() }.onSuccess { _headroom.value = it }
    }

    suspend fun refreshStatus() {
        runCatching { client.status() }
            .onSuccess { _status.value = it; faults.ok(Faults.STATUS); routeFailures.ok(); noteRouteReached() }
            .onFailure { note(Faults.STATUS, it) }
        runCatching { client.plan() }.onSuccess { _plan.value = it }
        runCatching { client.usage() }.onSuccess { _usage.value = it }
    }

    /**
     * `/v1/status` ALONE — the shelf, not the whole Status pane.
     *
     * Settings asks three things of it (does this host hold quick actions, what
     * is its soft-end phrase, which appd is it) and a reader who opens Settings
     * has not asked for `/v1/usage`, which walks every transcript on the host to
     * answer. Separated rather than made a parameter so no future caller can get
     * the expensive one by forgetting an argument.
     */
    suspend fun refreshStatusShelf() {
        runCatching { client.status() }
            .onSuccess { _status.value = it; faults.ok(Faults.STATUS); routeFailures.ok(); noteRouteReached() }
            .onFailure { note(Faults.STATUS, it) }
    }

    private fun note(source: String, t: Throwable) {
        // A CANCELLATION IS NOT A FAULT. `pollLoop` and `watchLoop` both hang off
        // `collectLatest`, which cancels the in-flight refresh every time presence
        // flips — so walking away from the desk and back reliably put
        // "Child of the scoped flow was cancelled" on screen, where it said nothing
        // to the reader and sat on top of any real error underneath it. Caught here
        // rather than at each call site because every one of them uses
        // `runCatching`, which does not spare CancellationException either.
        //
        // A cancellation is also NOT a success: it neither raises a fault nor
        // clears one, so a refresh cut short by a presence flip leaves whatever was
        // true before it exactly as it was.
        if (t is kotlinx.coroutines.CancellationException) return
        // Three network failures in a row on the active route and this client
        // goes looking for another one. ⚠ THE DESKTOP NEVER DID THIS: it
        // resolved once from start() and then stayed wherever it was, so a
        // laptop that moved networks was broken until it was restarted.
        noteRouteFailure(t)
        faults.fail(source, LinkWords.of(t, "Something went wrong, and nothing says what."))
    }

    /**
     * The same reporting path, for calls the SHELL makes rather than the poll loop:
     * rename, delete, interrupt, end a session. Those go straight to the client
     * from a context-menu item, and without this a failed one does nothing at all —
     * the row stays, the reason is swallowed, and the reader is left to guess
     * whether the click even registered.
     */
    fun noteError(t: Throwable) = note(Faults.ACTION, t)

    /**
     * An action that failed on THIS machine, in its own words — opening a
     * terminal, say. Not through [note]: that counts the failure against the
     * active route, and a missing terminal is no reason to go looking for
     * another address.
     */
    fun noteAction(message: String) = faults.fail(Faults.ACTION, message)

    /**
     * Those of [names] that are there still. A name is not a session: one ends, and the next is called the same. [since] is when each began, as
     * its row said it when somebody chose the verb; one that is not in it goes by its name.
     */
    fun stillThere(names: List<String>, since: Map<String, Long>): List<String> {
        val now = _sessions.value.associate { it.name to it.createdAt }
        return names.filter { n -> (since[n] ?: 0L).let { it <= 0 || now[n] == it } }
    }

    /** The same, and what is not there any more is told: nothing was done to it, nor to what is called that now. */
    fun toldStillThere(names: List<String>, since: Map<String, Long>): List<String> {
        val there = stillThere(names, since)
        val gone = names - there.toSet()
        if (gone.isNotEmpty()) noteAction(com.silencelen.huginn.desktop.ui.goneWords(gone))
        return there
    }

    // ------------------------------------------------------------- lifecycle

    /**
     * Starts the three long-lived loops. Called once, from the window's
     * composition; each loop lives as long as [scope].
     */
    fun start() {
        started = true
        scope.launch { drafts.load() }
        scope.launch { sentHistory.load() }
        scope.launch { resolveRoute() }
        scope.launch { joinCoreWhenItComes() }
        scope.launch { pollLoop() }
        scope.launch { watchLoop() }
        scope.launch { presenceTicker() }
        scope.launch { followBuddy() }
        scope.launch { deskBuddy.live() }
        readMotion()
        scope.launch { restoreLanding() }
        scope.launch { rememberLanding() }
        // Not left to the poll loop alone: that loop is gated on the window being
        // VISIBLE, and an app relaunched straight into the tray would then neither
        // offer this machine nor pay off a pending unenrol until somebody happened
        // to open the window. Idempotent, so the poll's own call still costs nothing.
        syncDeviceRunner()
        updater.start(scope)
        // Records stream connects/drops, update outcomes and uncaught errors into
        // the ring buffer the Settings screen copies. Derived entirely from state
        // this store already publishes — no second source of truth, no new poll.
        com.silencelen.huginn.desktop.diag.AppLog.attach(this)
    }

    /**
     * Picks the first healthy route IN THE OWNER'S ORDER. Skipped when a route
     * was pinned by hand — auto-resolution moving off a deliberately chosen
     * route is the bug the pin exists to prevent.
     *
     * Nothing answering leaves the setting alone rather than blanking it, so a
     * laptop opened off-network still knows where home is.
     */
    private suspend fun resolveRoute(force: Boolean = false) {
        // Through the core, the core's route book does this (appd/routes.go).
        if (viaCore != null) return
        _resolvingRoute.value = true
        val outcome = RouteResolver.resolveProving(
            book = _routeBook.value,
            health = _routeHealth.value,
            now = System.currentTimeMillis(),
            force = force,
        ) { client.probeProof(it.url) }
        _resolvingRoute.value = false
        saveHealth(outcome.health)
        // Cleared on EVERY resolution before it is set again: an offer describes
        // the sweep that just ran, and a stale one invites a person to hand the
        // bearer to a host that has since gone quiet.
        _routeCandidate.value = (outcome.choice as? RouteResolver.Choice.Stay.Candidate)?.candidate
        _routeNote.value = when (val choice = outcome.choice) {
            is RouteResolver.Choice.Empty -> null
            is RouteResolver.Choice.Pinned -> "This app stays on ${choice.route.name}: “Switch automatically” is off."
            is RouteResolver.Choice.NoRoute ->
                // Every address is asked to prove that it knows the token: without one none can, whatever the network does.
                if (settings.tokenNow().isBlank()) "There is no token yet, so no address can be checked. Run setup again to enter it."
                else "No address answered. Check your network or VPN."
            is RouteResolver.Choice.Stay -> "Still on ${choice.route.name}."
            is RouteResolver.Choice.Switched -> {
                editRoutesNow { it.activate(choice.route.id) }
                "Now on ${choice.route.name}."
            }
        }
    }

    /**
     * Reopens the chat or session that was open last time — ONLY if it is still
     * there.
     *
     * The view itself was restored synchronously at construction; this is the
     * target, and it has to wait because "still there" is a question only the
     * first list fetch can answer. A chat deleted from the phone overnight, or a
     * session that ended, must not reopen into a pane addressing something the
     * daemon does not have: both detail views recover from a target vanishing
     * underneath them, but recovering from a state we chose to enter is a flash of
     * a broken pane on every launch.
     *
     * It sets the id WITHOUT touching the view, so a reader who has already
     * navigated somewhere in the second this took is not yanked back — and it
     * gives up entirely if something is already open, which is what an activation
     * (`huginn://open?...`) on the command line does before this can run.
     */
    private suspend fun restoreLanding() {
        val chat = settings.lastChatIdNow()
        val session = settings.lastSessionNameNow()
        if (chat == null && session == null) return
        // Bounded: an unreachable daemon must not leave this coroutine parked for
        // the life of the app waiting for a list that is never coming.
        val ready = kotlinx.coroutines.withTimeoutOrNull(LANDING_WAIT_MS) {
            _listsLoaded.first { it }
            _sessionsLoaded.first { it }
            true
        }
        if (ready != true) return
        if (chat != null && _chatId.value == null && _chats.value.any { it.id == chat }) {
            _chatId.value = chat
        }
        if (session != null && _sessionName.value == null && _sessions.value.any { it.name == session }) {
            _sessionName.value = session
        }
    }

    /**
     * Writes the position back, on a trailing edge.
     *
     * Debounced because Alt+↓ down a list is one of these per key repeat and this
     * file also holds the token — the same argument as the window geometry watcher
     * in `main`. Collected from the flows rather than written by `openChat` and
     * friends so that every path arrives here: the keyboard walk mutates the ids
     * directly, and a notification activation does not go through the shell at all.
     */
    private suspend fun rememberLanding() {
        kotlinx.coroutines.flow.combine(_view, _chatId, _sessionName) { v, c, s -> Triple(v, c, s) }
            .debounce(LANDING_WRITE_DEBOUNCE_MS)
            .collect { (v, c, s) -> settings.setLanding(v, c, s) }
    }

    /**
     * Writes the position NOW, without waiting out the debounce.
     *
     * A trailing-edge writer always loses whatever happened inside its last
     * window, and the change most likely to land there is the last one you make —
     * open a session and quit straight away and the debounce is still counting
     * when the process goes. The next launch then reopens the position from
     * BEFORE the thing you were most recently looking at, which reads as the
     * feature not working at all.
     *
     * Synchronous on purpose: both callers are exit paths, and a coroutine
     * launched there would be racing the process. Safe to call twice — the
     * shutdown hook runs after `quit()` on the ordinary path — because
     * `setLanding` compares before it writes.
     */
    fun flushLanding() {
        settings.setLanding(_view.value, _chatId.value, _sessionName.value)
    }

    /**
     * The same for what somebody has written. What was sent and still waits for its files does not go any more, and is in its box when the app is there again: it was in
     * none, and nobody would have said that it did not go.
     */
    fun flushWords() {
        underWay.drops()
        kotlinx.coroutines.runBlocking { drafts.land() }
    }

    /**
     * The 5s list poll, GATED ON VISIBILITY.
     *
     * A hidden window that keeps polling is not just wasted traffic: the pane poll
     * renews the tmux size lease, so a minimized desktop can hold another
     * operator's session at this window's geometry for as long as it stays
     * minimized. Coming back from hidden refreshes at once rather than waiting out
     * the interval, because a five-second-stale list on the frame you look at it
     * is the whole impression of the app being alive.
     */
    private suspend fun pollLoop() {
        // collectLatest, not a bare loop reading `visible.value`: becoming visible
        // has to refresh on the frame it happens, not up to five seconds later.
        presence.visible.collectLatest { visible ->
            if (!visible) return@collectLatest
            // Zero on every resume, so coming back from hidden reads headroom on
            // the first pass rather than up to thirty seconds later.
            var tick = 0
            while (scope.isActive) {
                // Before the fetches, so a fault raised by a source that has no
                // poll behind it (a rename that 400'd) ages out on the app's own
                // clock rather than waiting for a click that may never come.
                faults.sweep()
                if (tick == 0) {
                    // ⚠ THE FIRST PASS ASKS FOR THE SESSION LIST FIRST AND BESIDE THE
                    // REST, not behind chats. It used to be the serial chain below,
                    // eleven calls through the core, so the list the window waits for
                    // started after a chat list and its own handshake. The calls run
                    // side by side, at most COLD_REFRESH_LIMIT at once, the list
                    // first; each handles its own failure as it does in the chain.
                    // The same conditions as the later passes gate the probes, and
                    // the status read (the host's quick-action wording) and the
                    // headroom read, which the later passes make at the tail, are
                    // in this run, so they are not made twice. A reader already on
                    // Projects gets the members and the rollup after the run, as
                    // they follow the rows below.
                    runBounded(COLD_REFRESH_LIMIT, buildList {
                        add { refreshSessions() }
                        add { refreshChats() }
                        add { refreshRounds() }
                        add { refreshDevices() }
                        add { refreshPads() }
                        add { refreshProjects() }
                        if (shouldProbeApps(_appsAvailable.value, _view.value)) add { refreshApps() }
                        if (_claudeSettingsAvailable.value == null || _view.value == View.SETTINGS) add { refreshClaudeSettings() }
                        add { refreshArchives() }
                        add { refreshStatus() }
                        add { refreshHeadroom() }
                    })
                    if (_view.value == View.PROJECTS) {
                        refreshProjectMembers()
                        refreshProjectDashboard()
                    }
                } else {
                refreshChats()
                refreshSessions()
                refreshRounds()
                refreshDevices()
                // The pages LIST only. Their text is fetched when one is opened,
                // for the same reason the transcript is not in this loop: a poll
                // that overwrote what somebody is typing is not a refresh.
                refreshPads()
                // The project ROWS only, and they are one request whatever the
                // cluster size: `GET /v1/projects` carries summed counts and no
                // membership, which is what makes a twelve-member project cost
                // the list poll nothing.
                refreshProjects()
                // The members and the rollup are the expensive halves, so they
                // are gated on the pane being the one in front of the reader.
                // A dashboard walks every member's transcript on the host — see
                // `dashboardMoved` for what stops it redrawing when it has not
                // moved — and the members are one GET per folded-open row.
                if (_view.value == View.PROJECTS) {
                    refreshProjectMembers()
                    refreshProjectDashboard()
                }
                // UNTIL IT ANSWERS, as well as while Apps is open. It used
                // to be `tick == 0`, and the comment here predicted the failure it
                // then had — a probe that only ran on the pane nobody can reach
                // hides the door to itself — while missing the trigger: the 401 a
                // fresh install's first tick gets while setup is still open is not
                // an answer about the feature. See `shouldProbeApps`.
                if (shouldProbeApps(_appsAvailable.value, _view.value)) refreshApps()
                // Until it answers, and again whenever Settings is open: the one
                // row it feeds is written from any app, so the value on this
                // page must not be a memory of the last time it was read.
                if (_claudeSettingsAvailable.value == null || _view.value == View.SETTINGS) refreshClaudeSettings()
                // ⚠ THE TWO SESSION LISTS MOVE TOGETHER. A graceful archive leaves
                // the session on screen for as long as its turn runs and then
                // moves it — so a Sessions poll that did not also fetch the
                // archive would show a row vanish with nothing appearing anywhere.
                // Every fourth pass, not every one: an archive changes when
                // somebody presses something, while the sessions list changes on
                // its own.
                if (tick % 4 == 0) refreshArchives()
                }
                // Cheap, because start() returns immediately when the runner is
                // already going. This way it survives a settings file edited
                // underneath the app as well as a toggle in the UI.
                syncDeviceRunner()
                // ⚠ ONCE PER RESUME as well as while Status is open. `/v1/status`
                // is where the host's quick-action wording lives, and the thing
                // that needs it is the right-click menu over a TRANSCRIPT —
                // nowhere near the Status pane. Fetched only on that pane, every
                // selection menu in the app offered Quote alone forever, which
                // looks exactly like the other three verbs not being built. The
                // per-view poll stays for the figures that actually move.
                if (tick != 0 && _view.value == View.STATUS) refreshStatus()  // tick 0 read it in the run above
                // Every sixth pass, which is thirty seconds — the rate the design
                // costed. Counted rather than given its own loop so it cannot
                // outlive the visibility gate the rest of the polling obeys.
                if (tick != 0 && tick % HEADROOM_EVERY == 0) refreshHeadroom()
                tick += 1
                delay(POLL_MS)
            }
        }
    }

    private suspend fun presenceTicker() {
        while (scope.isActive) {
            presence.tick()
            // The poll stops while the window is hidden; this does not. A stale
            // fault must not be waiting on screen when the window comes back.
            faults.sweep()
            delay(30_000)
        }
    }

    /**
     * The watch stream, reconnecting for as long as the app lives.
     *
     * `collectLatest` over the presence flow is the reconnect mechanism, not a
     * convenience: the notify claim is stamped on the request when the socket
     * OPENS and a parked SSE re-sends that same header on every keepalive, so
     * walking away from the desk leaves the daemon believing this client is a
     * delivery route until the 30-minute rotation. Dropping and re-opening the
     * stream when presence flips is what makes the claim true.
     *
     * Collected over [Presence.streamKey] rather than `present` itself, which
     * carries that same presence flip AND the resume-from-sleep bump — sockets are
     * black-holed by a suspend and hang until an idle timeout rather than failing.
     * One counter, because the remedy for both is identical. The claim's other
     * two halves re-open it too: see [watchKey].
     */
    private suspend fun watchLoop() {
        watchKey().collectLatest {
            var backoffMs = MIN_BACKOFF_MS
            var hash: String? = null
            while (scope.isActive) {
                var sawAnything = false
                var rotated = false
                // ⚠ CLEARED ON A CONNECT, because the reason is PERSISTED and
                // nothing else ever untrue-d it: a client reconnected hours ago
                // still reported `last watch err unauthorized at …` beside `watch
                // stream connected`, which is the pair that makes a healthy
                // client look broken in a bug report.
                var cleared = false
                suspend fun connected() {
                    _watchConnected.value = true
                    if (!cleared) { cleared = true; settings.clearWatchError() }
                }
                client.watchStream(hash).collect { ev ->
                    when (ev) {
                        is WatchEvent.State -> {
                            sawAnything = true
                            connected()
                            hash = ev.watch.hash
                            _watchTick.value = _watchTick.value + 1
                            // First: a share that ended must stop being captured
                            // before anything slower runs on this coroutine.
                            shares.onDigest(ev.watch.shares)
                            buddy.onDigest(ev.watch.buddy, waits = ev.watch.sessions.values.count { it == Fleet.ATTENTION })
                            deskBuddy.onDigest(ev.watch)
                            // The digest says only THAT something changed; the
                            // lists carry more than it does, so re-fetch them.
                            refreshChats()
                            refreshSessions()
                            onDigest?.invoke(ev.watch)
                        }
                        WatchEvent.Alive -> { sawAnything = true; connected() }
                        WatchEvent.Rotated -> { sawAnything = true; rotated = true }
                        is WatchEvent.Failure -> {
                            _watchConnected.value = false
                            cleared = false
                            settings.noteWatchError(ev.message, System.currentTimeMillis())
                        }
                    }
                }
                if (sawAnything) backoffMs = MIN_BACKOFF_MS
                // A clean server-side rotation, not a fault: reconnect with NO
                // delay at all. Treating it as a failure would leave the client
                // unwatched for a second every half hour for no reason, and the
                // gap is exactly when a notification would be missed.
                if (rotated) continue
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
        }
    }

    /**
     * What the watch stream is dropped and re-opened on: presence or a resume
     * ([Presence.streamKey]), the run moving onto huginn core (setup paired it),
     * and the claim's two halves that are not presence — the Notifications
     * switch, and whether this machine can show a notification at all.
     *
     * ⚠ ALL OF THE CLAIM, NOT ONLY PRESENCE. The `X-Huginn-Notify` header is read
     * once, when the stream opens, and appd re-reads it from that same request on
     * every keepalive. Keyed on presence alone, a switch turned off at the desk, a
     * notifier whose posts started failing or a core tray that took notifications
     * over left the daemon counting this window as a delivery route, and holding
     * Telegram back, until presence flipped or the stream rotated half an hour
     * later. Every "needs you" in between was lost everywhere.
     *
     * The notifier's health is read on a timer as well as on each change that is
     * announced: a post that fails says so to nobody.
     */
    internal fun watchKey(recheckMs: Long = CLAIM_RECHECK_MS): Flow<Triple<Long, Boolean, Boolean>> {
        val ticks = flow { while (true) { emit(Unit); delay(recheckMs) } }
        val claim = combine(settings.notifyEnabled, coreDevice.coreTray, ticks) { on, _, _ -> on && canDeliver() }
            .distinctUntilChanged()
        return combine(presence.streamKey, _viaCore, claim) { k, v, c -> Triple(k, v != null, c) }
    }

    companion object {

        /** Appended below the text when "Ask in new chat" could not make one. */
        const val NEW_CHAT_FAILED: String = "\n\n(could not open a new chat, so this is here instead: "

        /**
         * What "Use" says about the setting it just turned off (D-22).
         *
         * It NAMES the toggle rather than describing the rule, and points at the
         * one on screen rather than offering a second control: the switch is
         * already below the list, and a note with its own button would be two
         * places to turn one thing back on. Pure, so the sentence is asserted
         * rather than read off a screenshot.
         */
        fun autoSwitchOffNote(name: String): String =
            "Now using ${name.ifBlank { "this address" }}. “Switch automatically” is off now, so this app stays on it even when it does not " +
                "answer. The switch below turns it on again."
        const val POLL_MS: Long = 5_000

        /** Passes of the 5s poll between headroom reads: 6 × 5s = 30s. */
        const val HEADROOM_EVERY: Int = 6
        const val MIN_BACKOFF_MS: Long = 1_000
        const val MAX_BACKOFF_MS: Long = 30_000

        /** How often [watchKey] re-reads whether this machine can still show a notification. Huginn core's own claim uses the same. */
        const val CLAIM_RECHECK_MS: Long = 15_000

        /** How long the landing restore waits for the first lists before giving up. */
        const val LANDING_WAIT_MS: Long = 15_000

        /** Trailing edge for writing the position back. One key repeat is not a decision. */
        const val LANDING_WRITE_DEBOUNCE_MS: Long = 800

        /**
         * The one store, for the one surface the shell still builds from a bare
         * client.
         *
         * NOT a service locator, and it should not grow a second reader: `Shell`
         * hands the store to every other view, and `ChatView` — which now needs
         * the draft book and a way to close a chat it has just deleted — takes it
         * as a defaulted parameter until that call site says `store` instead of
         * `store.client`. One line there deletes this.
         */
        @Volatile
        var current: AppStore? = null
            private set
    }
}

/**
 * What the setup field says of itself: "https:// and the port are added for you". A name or an IP address alone means huginn's own port
 * there, not 443, where nothing of huginn answers. An address with https:// is taken at its word: a proxy may well stand on 443.
 */
internal fun withHuginnPort(typed: String): String {
    val t = typed.trim().trimEnd('/')
    val hasPort = if (t.startsWith("[")) "]:" in t else ':' in t
    return if (hasPort || "://" in t) t else "$t:8787"
}

/** [AppStore.useAddress]'s book edit, pure so the rule can be tested. */
internal fun addressEdit(book: com.silencelen.huginn.data.RouteBook, typed: String, now: Long): com.silencelen.huginn.data.RouteBook {
    val clean = com.silencelen.huginn.data.RouteGuard.require(typed)
    val existing = book.routes.firstOrNull { it.url.equals(clean, ignoreCase = true) }
    val active = book.active
    return when {
        existing != null -> book.activate(existing.id)
        active != null -> book.setUrl(active.id, clean)
        else -> book.add("huginn", clean, now).let { b -> b.routes.lastOrNull()?.let { b.activate(it.id) } ?: b }
    }
}

/**
 * A restart the daemon is holding for one session — see [AppStore.restartHolds].
 *
 * @property blockedBy what the daemon waits on (`running` · `dialog` · `draft` ·
 *   `background` · `attached` · `load`), null when it was due at once.
 * @property alreadyQueued the daemon answered 409 `restarting`: one was already
 *   queued or running, nothing new was asked.
 * @property wasStale whether the row read stale when the restart was asked, so a
 *   row coming back fresh can be read as the restart having happened.
 * @property at when it was asked, for the age-out.
 */
data class RestartHold(
    val blockedBy: String?,
    val alreadyQueued: Boolean,
    val wasStale: Boolean,
    val at: Long,
)

/** How long a hold is shown when the row never reports the cycle: a daemon that dropped the job. */
internal const val RESTART_HOLD_MS: Long = 10 * 60 * 1000L

/** The first of the rows about the buddy in Settings. */
private const val BUDDY_ROW = "buddy.shown"

/** How long keys wait for the message box of a new chat. It is there in a few frames, or it does not come. */
/** The drafts of what could not be made: no id and no name of a session looks like that. */
internal const val NEW_CHAT = "new:chat"
internal const val NEW_SESSION = "new:session"
/** Before the name of a session that has ended: what was typed for it. */
private const val ENDED = "ended:"
