package com.silencelen.huginn.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.silencelen.huginn.appVersion
import com.silencelen.huginn.data.SendingMessage
import com.silencelen.huginn.data.ChatArrival
import com.silencelen.huginn.data.ServerClock
import com.silencelen.huginn.data.Account
import com.silencelen.huginn.data.cleanupApi
import com.silencelen.huginn.data.ArchivedSession
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.App
import com.silencelen.huginn.data.AppCreate
import com.silencelen.huginn.data.AppForm
import com.silencelen.huginn.data.AppList
import com.silencelen.huginn.data.ChatDetail
import com.silencelen.huginn.data.ChatEvent
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.notify.DeliveryCopy
import com.silencelen.huginn.data.ModelChoice
import com.silencelen.huginn.data.PolishResult
import com.silencelen.huginn.data.Project
import com.silencelen.huginn.data.ProjectDashboard
import com.silencelen.huginn.data.ProjectDetail
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectManifest
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.ui.ModelLabels
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.ScreenQueueFeed
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SentTo
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.data.Status
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.data.Plan
import com.silencelen.huginn.data.SavedAccount
import com.silencelen.huginn.data.Usage
import com.silencelen.huginn.data.Autoswitch
import com.silencelen.huginn.data.Alerts
import com.silencelen.huginn.data.ClientsInfo
import com.silencelen.huginn.data.Device
import com.silencelen.huginn.data.PushStatus
import com.silencelen.huginn.data.Round
import com.silencelen.huginn.data.Scratchpad
import com.silencelen.huginn.data.ScratchpadSaver
import com.silencelen.huginn.data.MapShelf
import com.silencelen.huginn.data.OverviewAsks
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMap
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.data.SessionOverview
import com.silencelen.huginn.data.LoginSession
import com.silencelen.huginn.data.LoginState
import com.silencelen.huginn.data.RouteBook
import com.silencelen.huginn.data.RouteFailures
import com.silencelen.huginn.data.RouteGuard
import com.silencelen.huginn.data.PinnedRoute
import com.silencelen.huginn.data.RouteHealth
import com.silencelen.huginn.data.RouteResolver
import com.silencelen.huginn.data.UriByteStream
import com.silencelen.huginn.data.Watchers
import com.silencelen.huginn.data.Written
import com.silencelen.huginn.notify.SessionWatchWorker
import com.silencelen.huginn.data.PaneLease
import com.silencelen.huginn.ui.LiveInput
import com.silencelen.huginn.notify.AppLock
import com.silencelen.huginn.notify.Heartbeat
import com.silencelen.huginn.notify.PushTally
import com.silencelen.huginn.notify.HuginnMessagingService
import com.silencelen.huginn.notify.WatchNotifier
import com.silencelen.huginn.notify.WatchService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.silencelen.huginn.ui.AppRules
import com.silencelen.huginn.ui.OverviewCadence
import kotlinx.coroutines.flow.collectLatest

// `mergeTranscript` moved to :core in phase 3c — same package, so every call site
// here is unchanged. The desktop client needs the identical row-identity rule, and
// two implementations of "which row is this" is the divergence this migration
// exists to stop.

/** What to show and where to resume when reattaching to a running chat. */
internal data class Reattach(val seed: String, val since: Long)

/**
 * How to pick a running chat back up, or null when there is nothing to follow.
 *
 * The seed (`partialText`) and the replay are two accounts of the SAME text, so the
 * subscription has to start where the seed ends. Subscribing from 0 replays the
 * deltas the seed already contains and renders the answer twice — for as long as
 * the block keeps streaming, since live deltas then append to a doubled base.
 *
 * A daemon older than 2.48.0 reports no position. Then the replay alone is the only
 * non-doubling choice, and it is also the more complete one: the seed is merely an
 * accumulation the server kept, while the replay is the same event stream that
 * drives live rendering.
 */
internal fun reattachPlan(meta: ChatDetail?): Reattach? {
    if (meta?.running != true) return null
    val seq = meta.seq ?: return Reattach(seed = "", since = 0)
    return Reattach(seed = meta.partialText ?: "", since = seq)
}

/**
 * ⚠ WHAT A SESSION NAME IS, on this client. One rule, shared by create and
 * rename, matching the daemon's own and the other three clients' (contract 1 of
 * the 2026-09-17 edge hunt).
 *
 * DOTS ARE BANNED. tmux silently rewrites `.` to `_` in a session name and
 * reports the rewritten one nowhere the old readbacks looked, so a session
 * created or renamed with a dot existed under a name nothing could route to:
 * every subsequent call 404ed. Dashes survive tmux untouched and are ordinary
 * in names typed at a keyboard, so they are allowed — the phone used to refuse
 * them on create and accept dots on rename, which was exactly backwards.
 */
internal val SESSION_NAME = Regex("^[a-z0-9_][a-z0-9_-]{0,49}$")

internal const val SESSION_NAME_HELP: String =
    "Start with a letter, digit or _; letters, digits, _ and - after that"

/**
 * What to say when the pane poll 404s.
 *
 * ⚠ A NAME STILL IN THE SESSION LIST DID NOT END. The daemon lists it and then
 * cannot address it — the dotted-name case above, from before the rule was
 * enforced — and "Session x ended" about a session the reader can still see in
 * the list is a lie that sends them looking for the wrong problem. (The Android
 * half of the desktop's #85.)
 */
internal fun sessionGoneWords(name: String, known: List<String>): String =
    if (known.contains(name)) "Huginn cannot open a session called “$name”. Rename it in its terminal."
    else "Session $name ended"

/**
 * Whether a chat screen's teardown is still tearing down the CURRENT chat.
 *
 * Pure for the same reason [pageStillWanted] is: the check was simply absent.
 * A null [disposingChat] is an unconditional detach — leaving the chat surface
 * rather than hopping between two of them.
 */
internal fun detachWanted(disposingChat: String?, openNow: String?): Boolean =
    disposingChat == null || disposingChat == openNow

/**
 * Whether a chat screen arriving on [screenChat] still has to load it.
 *
 * The other half of [detachWanted]. Every tap that navigates to a chat opens it
 * first, so a screen reached that way finds it already open; one that arrives
 * any other way does not. A screen restored after the system killed the
 * process meets a NEW view model that has opened nothing, and a fold or rotate
 * detaches the chat on the way out and rebuilds onto it. Both drew the spinner
 * forever, under the default mode and model, with a running answer never
 * reattached.
 */
internal fun chatOpenWanted(screenChat: String, openNow: String?): Boolean = screenChat != openNow

/**
 * Whether a history page that has just arrived still belongs on the screen.
 *
 * Pure and top-level beside [reattachPlan] and [applyAutoSwitch], because the
 * thing it decides is an identity check that was simply absent: "load earlier"
 * launched an untracked coroutine, the view model outlives the session screen,
 * and `TranscriptPage` carries no session of its own — so a page fetched for
 * session A landed in whichever session was open when it came back, welded
 * permanently above B's tail with none of the restart guards firing (the merge
 * keeps the CURRENT page's claudeSessionId, so `isTranscriptRestart` stays
 * false from then on). The request can be in flight for tens of seconds.
 *
 * Null [openNow] — the reader left the session list entirely — wants nothing.
 */
internal fun pageStillWanted(requestedFor: String, openNow: String?): Boolean =
    openNow != null && openNow == requestedFor

/**
 * Turning "switch automatically" on is TWO steps, and their ORDER is the whole
 * rule: persist first, then probe.
 *
 * Pure and top-level for the same reason [reattachPlan] is — the mistake it
 * prevents is arithmetic on sequencing, which no screen shows. Both steps used
 * to be launched independently: the persist suspends inside DataStore before
 * `_routeBook` is republished, so the probe read the OLD book with autoSwitch
 * still false, `RouteResolver.resolve` short-circuited, and the reader who had
 * just enabled auto-switching was told "Route is pinned — unpin to switch
 * automatically" while nothing was probed at all.
 *
 * ⚠ AND `force`. Once the book is right, an unforced resolve on a fresh health
 * map answers Stay and still probes nothing; the desktop already passed force
 * on this path and the phone did not.
 */
internal suspend fun applyAutoSwitch(
    on: Boolean,
    persist: suspend (Boolean) -> Unit,
    resolve: suspend (force: Boolean) -> Unit,
) {
    persist(on)
    if (on) resolve(true)
}

/**
 * What the reader is told when a request fails.
 *
 * A top-level function rather than a method so the rule can be tested without an
 * Application — and it is a rule, not a formatting detail. A 401 is the one code
 * whose own text ("Unauthorized") tells nobody what to do, so it is replaced. **Every
 * other code keeps the daemon's own sentence, verbatim.** That matters most for the
 * 409 an account switch raises: the host answers "<email> cannot be switched to: its
 * login expired on <date> — sign in again", which is the entire answer to the
 * question the reader pressed the button to ask. The desktop replaced that with
 * "could not switch" and threw it away; this client must never learn to.
 *
 * ⚠ ANYTHING THAT IS NOT THE DAEMON goes through [DeliveryCopy.trouble]. A
 * transport exception is not huginn speaking — it is Ktor/OkHttp, and its
 * message carries the daemon's address ("Connect timeout has expired
 * [url=http://<host>:<port>/v1/status…]", "Failed to connect to /<host>:<port>",
 * the hostname on a DNS failure). That went verbatim to the Status tab's red
 * banner and to every toast. `trouble` is the household sentence for the same
 * failure, with the address scrubbed; it was written for exactly this and was
 * wired into one settings page only. Sentence-cased here because a banner is a
 * sentence, not a clause.
 *
 * ⚠ TWO 401s, AND ONLY ONE OF THEM IS HUGINN'S. With no token the client refuses
 * to send anything and raises its own 401 ([HuginnClient.NO_TOKEN]); "Rejected
 * by huginn" said the daemon had turned down a token nobody had sent it, and sent
 * the reader to check one that was not there.
 */
internal fun errorTextFor(e: Throwable): String = when (e) {
    is HuginnClient.HuginnException -> when {
        e.code == 401 && e.message == HuginnClient.NO_TOKEN -> "No token yet. Add it in Settings."
        e.code == 401 -> "Your server does not accept the token. Check it in Settings."
        else -> e.message
    }
    else -> {
        val raw = e.message ?: e::class.java.simpleName
        DeliveryCopy.trouble(raw)
            .replaceFirstChar { it.uppercaseChar() }
            .ifBlank { "Your server cannot be reached." }
    }
}

/**
 * The headroom settings as a PATCH body.
 *
 * Pure and top-level for the same reason [reattachPlan] is: it is the shape of a
 * request, and a request's shape is worth a test.
 */
internal fun headroomPatch(s: com.silencelen.huginn.data.HeadroomSettings): kotlinx.serialization.json.JsonObject =
    kotlinx.serialization.json.buildJsonObject {
        put("headsUpPct", kotlinx.serialization.json.JsonPrimitive(s.headsUpPct))
        put("ladderPct", kotlinx.serialization.json.JsonPrimitive(s.ladderPct))
        put("ladderUpBelowPct", kotlinx.serialization.json.JsonPrimitive(s.ladderUpBelowPct))
        put("stopPct", kotlinx.serialization.json.JsonPrimitive(s.stopPct))
        put("stopFablePct", kotlinx.serialization.json.JsonPrimitive(s.stopFablePct))
        put("clearBelowPct", kotlinx.serialization.json.JsonPrimitive(s.clearBelowPct))
        put("cooldownMs", kotlinx.serialization.json.JsonPrimitive(s.cooldownMs))
        put("ladder", kotlinx.serialization.json.JsonArray(s.ladder.map { kotlinx.serialization.json.JsonPrimitive(it) }))
        put("defaultModel", kotlinx.serialization.json.JsonPrimitive(s.defaultModel))
        put("autoResume", kotlinx.serialization.json.JsonPrimitive(s.autoResume))
        put("resumePhrase", kotlinx.serialization.json.JsonPrimitive(s.resumePhrase))
        put("headsUpText", kotlinx.serialization.json.JsonPrimitive(s.headsUpText))
        put("accountSwitch", kotlinx.serialization.json.buildJsonObject {
            put("enabled", kotlinx.serialization.json.JsonPrimitive(s.accountSwitch.enabled))
            put("threshold", kotlinx.serialization.json.JsonPrimitive(s.accountSwitch.threshold))
            put("margin", kotlinx.serialization.json.JsonPrimitive(s.accountSwitch.margin))
        })
        put("keepAwake", kotlinx.serialization.json.JsonPrimitive(s.keepAwake))
        put("keepAwakeModel", kotlinx.serialization.json.JsonPrimitive(s.keepAwakeModel))
        // null, not omitted: "no quiet hours" is a value the form has to be able
        // to SEND, and a key left out of a PATCH means "leave it alone" — so
        // clearing the field would silently keep the old span.
        put(
            "keepAwakeQuietHours",
            s.keepAwakeQuietHours?.let { kotlinx.serialization.json.JsonPrimitive(it) }
                ?: kotlinx.serialization.json.JsonNull,
        )
    }

/**
 * THE SECOND CURSOR PAIR, and everything that has to move with it.
 *
 * There is no such thing as one cursor for two files. The offset and
 * `historyStart` in [SessionLoads] are byte positions in the SESSION's own
 * `.jsonl`; these are byte positions in one agent's. Reusing the first pair for
 * both would tail an agent from an offset measured in the parent — meaningless
 * there and, on a long session, past the end of the file.
 *
 * A class rather than four more fields on a 2500-line view model, because this is
 * the part with the failures in it and the view model cannot be built without an
 * Application. Pure Kotlin: the state machine is testable, and `delay` and the
 * HTTP call around it are not the part worth testing.
 */
/**
 * The view model's client: every request it makes waits until [ready] says the
 * settings have been read, then reads the address and token they hold.
 *
 * A function of its own, and `internal`, so the GATE is what a test builds: the
 * view model cannot be built without an Application, and this is the one place
 * the wiring that keeps a cold or restored open from failing can be held to. See
 * `HuginnClient`'s `settingsLoaded` for what it holds back and what still fails.
 */
internal fun gatedClient(
    baseUrl: () -> String,
    token: () -> String,
    clientId: () -> String,
    ready: StateFlow<Boolean>,
    transport: com.silencelen.huginn.data.DaemonTransport = com.silencelen.huginn.data.huginnTransport(),
    pins: com.silencelen.huginn.data.PinBook = com.silencelen.huginn.data.PinBook.process,
    workDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default,
): HuginnClient = HuginnClient(
    baseUrlProvider = baseUrl,
    tokenProvider = token,
    clientIdProvider = clientId,
    transport = transport,
    pins = pins,
    settingsLoaded = { if (!ready.value) ready.first { it } },
    workDispatcher = workDispatcher,
)

/**
 * The stream strip's agent list.
 *
 * A function of its own, and `internal`, for one reason: the ARGUMENT is the
 * behaviour. `all = true` is load-bearing rather than habit — the strip shows
 * only what is running, but the `…` pill exists to get BACK into a transcript
 * that settled, and the route's default 45-minute window would hide exactly the
 * older runs somebody unfolds the pill to reach while the pill's count went on
 * claiming they were there. The view model cannot be built without an
 * Application, so this is the only place that choice can be held to.
 */
internal suspend fun fetchStreamAgents(
    client: HuginnClient,
    name: String,
): List<com.silencelen.huginn.data.AgentRun> = client.sessionAgents(name, all = true).agents

/**
 * The composer templates, saved.
 *
 * A function of its own, `internal`, for the same reason [fetchStreamAgents] is:
 * the ARGUMENTS are the behaviour, and the view model cannot be built without an
 * Application, so this is the only place they can be held to.
 *
 * ⚠ THE `rev` IS THE POINT. It is the copy the editor was opened on, and the
 * daemon 409s a stale one rather than silently taking the older text — two
 * clients editing the same four templates is the ordinary case here, not the
 * exotic one, and without the guard the second Save wins by being second. All
 * four fields go every time because the editor holds all four: sending only what
 * changed would need this to know what "changed" means, and the editor already
 * reloaded itself from the answer.
 */
internal suspend fun saveQuickActions(
    client: HuginnClient,
    edited: com.silencelen.huginn.data.QuickActions,
): com.silencelen.huginn.data.QuickActions = client.setQuickActions(
    explain = edited.explain,
    execute = edited.execute,
    askInNewChat = edited.askInNewChat,
    quote = edited.quote,
    rev = edited.rev,
)

internal class AgentStream {

    /** The picked agent id, or null for the session's own transcript. */
    var selected: String? = null
        private set

    /**
     * The picked agent's window, kept by the conversation's rules ([StreamWindow]):
     * pages load both ways, and no row is trimmed under a reader who is not following.
     */
    val history = StreamWindow()

    val page: TranscriptPage? get() = history.window.page

    /** Where the next tail read goes on from. */
    val offset: Long? get() = history.offset

    /** Where the loaded part of the agent's stream begins: the handle for reading further back. */
    val historyStart: Long? get() = history.window.start

    /** Why the strip is disabled, or null when it is not. */
    var note: String? = null
        private set

    /** False once the host has proven it cannot serve an agent transcript at all. */
    var supported: Boolean = true
        private set

    /**
     * Points at a stream.
     *
     * The cursors and the page are dropped TOGETHER and before anything is
     * fetched: a page left behind from the previous agent would be merged into
     * the next one's first read, which is two agents' work in one conversation
     * with no mark to say where one ended.
     *
     * @return true when the selection actually moved.
     */
    fun select(agentId: String?): Boolean {
        val next = agentId?.trim()?.takeIf { it.isNotEmpty() && it != StreamPicker.MAIN_KEY }
        if (next == selected) return false
        selected = next
        history.clear()
        // The note belonged to the stream being left. A failure reading one agent
        // says nothing about the next — unless the whole ROUTE is missing, which
        // is a fact about the host and outlives any selection.
        if (supported) note = null
        return true
    }

    /**
     * One tail page landed, read cold when [coldRead] ("Jump to latest"). The
     * first page defines where history begins; later tail reads land BELOW it.
     *
     * @return true when what the pager has in flight is for a window that is gone.
     */
    fun land(fresh: TranscriptPage, coldRead: Boolean = false): Boolean {
        note = null
        return history.land(fresh, coldRead)
    }

    /**
     * Whether the strip's `…` pill is unfolded.
     *
     * Per open session and NOT remembered: a reader who went digging through
     * yesterday's finished agents does not want the next session they open to
     * greet them with forty settled chips. [reset] is the session boundary.
     */
    var expanded: Boolean = false
        private set

    fun toggleExpanded() {
        expanded = !expanded
    }

    /** Leaving the session: the pick and the fold both go with it. */
    fun reset() {
        select(null)
        expanded = false
    }

    /**
     * The picker strip for this session.
     *
     * Here, on the thing that OWNS the selection and the fold, because the strip
     * keeps the agent being read even once it has finished — a rule that needs
     * the rows, the pick and the fold together, and that is silently wrong if a
     * render site pairs them itself and forgets an argument. The screen would
     * then replace a transcript somebody is scrolling with nothing.
     *
     * @param nowSec the daemon's clock off the transcript, not the phone's.
     */
    fun items(
        agents: List<com.silencelen.huginn.data.AgentRun>,
        nowSec: Long,
    ): List<StreamPicker.Item> = StreamPicker.items(agents, nowSec, selected, expanded)

    /**
     * A read failed.
     *
     * A 404 here, unless it carries the daemon's own [StreamPicker.AGENT_GONE]
     * sentence, has exactly one expected cause: a daemon older than 3.0.0 has no
     * such route. Saying so and disabling the strip is the documented compat
     * answer — an empty body under a working picker would read as "this agent
     * did nothing".
     *
     * A 404 that says "no such agent" is about this one id — the route answered
     * and the id is not in the session's agents directory, because the state
     * file named another transcript between the list and the read (a nested
     * `claude -p` in the pane, 2026-10-04). The strip stays; the next list poll
     * drops the chip, and a page already read stays on screen.
     */
    fun fail(code: Int?, message: String?) {
        if (code == 404 && message != StreamPicker.AGENT_GONE) {
            supported = false
            note = HuginnViewModel.STREAMS_UNSUPPORTED
        } else if (page == null) {
            note = message ?: "This helper's conversation could not be loaded."
        }
    }
}

class HuginnViewModel(app: Application) : AndroidViewModel(app) {

    private val settings = SettingsStore(app)

    // ⚠ EMPTY UNTIL THE STORE ANSWERS, not the tailnet address. This is what
    // every call built before `init` finishes would dial, and on a fresh install
    // — which now pins nothing — a hardcoded seed would have the app quietly
    // talking to an address nobody had chosen.
    private var baseUrlNow = ""
    private var tokenNow = ""

    /**
     * Settings have been read off disk, so `tokenNow`/`baseUrlNow` mean something.
     *
     * Every public refresh waits on this. `init` loads credentials asynchronously,
     * but the UI starts calling the moment it composes — the sessions screen's
     * lifecycle effect fires immediately — so those calls used to go out with an
     * empty bearer and come back 401. Measured on the live daemon: 63 rejected
     * `GET /v1/sessions` in one day, one per cold start and screen resume, each
     * one flashing an error toast and leaving the list briefly empty.
     *
     * A gate rather than another one-off await (the share path already grew one)
     * so the rule holds for every caller, including ones added later.
     *
     * ⚠⚠ AND THE CLIENT HOLDS IT NOW, not each caller ([gatedClient]). The
     * per-caller awaits below never reached the session and chat loaders, which
     * a notification tap or a restore after a process kill starts on the first
     * frame: they asked with no token ("Rejected by huginn: check the token in
     * Settings") or no address ("No route yet"), for seconds, on a session that
     * was fine. Every request now waits here, whoever makes it. [awaitReady] is
     * still what VIEW-MODEL state read off the store waits on: the route book
     * before a route is resolved or edited.
     */
    private val ready = MutableStateFlow(false)

    /** [ready], for the one screen that must not decide before the store answers: the first run. */
    val settingsReady: StateFlow<Boolean> = ready.asStateFlow()

    private suspend fun awaitReady() {
        if (!ready.value) ready.first { it }
    }

    private var clientIdNow = ""

    private val client = gatedClient(
        baseUrl = { baseUrlNow },
        token = { tokenNow },
        // ⚠ THE LEASE IS KEYED ON THIS. One pane-size lease per session now, and
        // the daemon decides "is this the holder asking?" by the install id on the
        // request. With none, this phone and every other anonymous client are the
        // same client as far as the lease is concerned, and the flap comes back.
        clientId = { clientIdNow },
        ready = ready,
    )

    /**
     * Thumbnails for photo attachments in chat history. Built here (the client is
     * private, so nothing outside can) and provided to the shared transcript
     * renderer; app-scoped so decoded bitmaps survive scrolling and recomposition.
     */
    val attachmentImages: com.silencelen.huginn.ui.AttachmentImageLoader =
        com.silencelen.huginn.ui.AttachmentImageLoader(
            fetch = { client.uploadBytes(it) },
            decoder = com.silencelen.huginn.ui.AndroidImageBytesDecoder(),
            // Image files an answer NAMES, through the daemon's own containment
            // check. Against a daemon with no such route this 404s into the
            // negative cache and the placeholder renders.
            fetchPath = { path, session -> client.imageBytes(path, session) },
            // An image Claude sent (send_file), by outbox id.
            fetchOutbox = { id -> client.outboxBytes(id) },
        )

    /** Download and Open for a file Claude sent; provided to the shared transcript as [com.silencelen.huginn.ui.LocalSentFiles]. */
    val sentFiles: com.silencelen.huginn.ui.SentFileHost = AndroidSentFiles(app) { client }

    /**
     * Finds a newer release in the public GitHub repo, and installs nothing: the
     * hand-off is the store app, or the release page — see
     * [com.silencelen.huginn.update.UpdateHandoff].
     */
    private val updater = com.silencelen.huginn.update.PhoneUpdater.forApp(getApplication())
    val updateState: StateFlow<com.silencelen.huginn.update.AppUpdateState> = updater.state
    val installedVersion: String get() = updater.installedVersion
    val updateSourceRepo: String get() = updater.sourceRepo

    fun checkForUpdate() { viewModelScope.launch { updater.check() } }

    /** Whether the store app is on this phone: decides the hand-off's words and where it goes. */
    fun updateStoreInstalled(): Boolean =
        com.silencelen.huginn.update.UpdateHandoff.storeInstalled(getApplication())

    /** A found release's one action: the store app, or the release page in a browser. */
    fun openUpdate(handoff: com.silencelen.huginn.update.UpdateHandoff) {
        if (com.silencelen.huginn.update.UpdateHandoff.open(getApplication(), handoff)) return
        _toast.value = when (handoff) {
            com.silencelen.huginn.update.UpdateHandoff.Store -> "Could not open devstore"
            is com.silencelen.huginn.update.UpdateHandoff.ReleasePage -> "Could not open a browser"
        }
    }

    // ------------------------------------------------------------ update notice
    //
    // The card at the top of the chats list. The rule is `UpdateReminder` in
    // :core, read through `phoneUpdateNotice`; these are its inputs: the updater's
    // state, "Later" (this run only, so it lives here and nowhere on disk), the
    // persisted "Don't remind me" version, and whether the store app is here —
    // asked only when there is a card to build. The check itself is made ONCE at
    // launch (`UpdateLaunchCheck`, below in init).

    private val launchCheck = com.silencelen.huginn.update.UpdateLaunchCheck()
    private val _updateLater = MutableStateFlow<String?>(null)
    private val _updateSilenced = MutableStateFlow<String?>(null)

    /** What the chats list announces, or null — see [com.silencelen.huginn.update.phoneUpdateNotice]. */
    val updateNotice: StateFlow<com.silencelen.huginn.update.PhoneUpdateNotice?> = combine(
        updater.state, _updateLater, _updateSilenced,
    ) { state, later, silenced ->
        com.silencelen.huginn.update.phoneUpdateNotice(state, later, silenced, storeInstalled = ::updateStoreInstalled)
    }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** "Later": this version stays off the card until the app is next launched. */
    fun updateLater(version: String) { _updateLater.value = version }

    /** "Don't remind me": this version stays off the card until a newer one is found. */
    fun updateSilence(version: String) {
        _updateSilenced.value = version
        viewModelScope.launch { settings.setUpdateSilencedVersion(version) }
    }

    // ---- shared UI state

    private val _baseUrl = MutableStateFlow("")
    val baseUrl: StateFlow<String> = _baseUrl.asStateFlow()

    private val _token = MutableStateFlow("")
    val token: StateFlow<String> = _token.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()
    fun toastShown() { _toast.value = null }

    /** What was sent to something that is not there any more: no box has those words. Whoever changes it writes the drafts after that. */
    val notSent = (app as? com.silencelen.huginn.HuginnApplication)?.notSent ?: com.silencelen.huginn.data.NotSentWords()
    fun readNotSent(one: com.silencelen.huginn.data.NotSentWords.One, takes: (String) -> Boolean = { true }) { notSent.read(one, takes); keepDrafts() }
    fun showToast(text: String) { _toast.value = text }

    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status.asStateFlow()

    private val _statusError = MutableStateFlow<String?>(null)
    val statusError: StateFlow<String?> = _statusError.asStateFlow()

    private val _sessions = MutableStateFlow<List<Session>>(emptyList())
    val sessions: StateFlow<List<Session>> = _sessions.asStateFlow()

    private val _chats = MutableStateFlow<List<Chat>>(emptyList())
    val chats: StateFlow<List<Chat>> = _chats.asStateFlow()

    // The compact question card's working state, lifted out of the card's own
    // `remember` and keyed by request id, so a half-answered question survives the
    // card leaving the tree — switching to the Screen tab, or to another chat and
    // back (owner, 2026-10-26). The view model outlives every one of those.
    private val questionDraftBook = com.silencelen.huginn.ui.QuestionDraftBook()
    val questionDrafts: StateFlow<Map<String, com.silencelen.huginn.ui.QuestionDraft>> = questionDraftBook.drafts

    /** The card reports its evolving draft here; held until the question is answered. */
    fun setQuestionDraft(id: String, draft: com.silencelen.huginn.ui.QuestionDraft) = questionDraftBook.set(id, draft)
    private fun clearQuestionDraft(id: String) = questionDraftBook.clear(id)

    /** What somebody is writing in messages that wait their turn: here for the same reason, and for a phone that is turned or locked. */
    val queuedDrafts = com.silencelen.huginn.ui.QueuedDraftBook()

    /** Sessions ended on purpose, kept with the command that brings them back. */
    private val _archives = MutableStateFlow<List<ArchivedSession>>(emptyList())
    val archives: StateFlow<List<ArchivedSession>> = _archives.asStateFlow()

    /**
     * Whether this daemon HAS archive. Null until the first probe answers.
     *
     * FEATURE DETECTION, not version parsing — the scratchpads precedent. False
     * hides the Archived section AND the row action, because a control whose only
     * outcome is a 404 is worse than no control.
     */
    private val _archiveAvailable = MutableStateFlow<Boolean?>(null)
    val archiveAvailable: StateFlow<Boolean?> = _archiveAvailable.asStateFlow()

    private val _archiveAnswers = MutableStateFlow(0)
    /** The same for the archive. See [padAnswers]. */
    val archiveAnswers: StateFlow<Int> = _archiveAnswers.asStateFlow()

    private val _archiveError = MutableStateFlow<String?>(null)
    /** Why the archive could not be read the last time it was asked for. Null once it has answered. */
    val archiveError: StateFlow<String?> = _archiveError.asStateFlow()

    /**
     * The host's scheduled work. Refreshed alongside chats rather than on its own
     * timer: a Round changes at most every few minutes, and a second poll would
     * buy nothing but battery.
     */
    private val _rounds = MutableStateFlow<List<Round>>(emptyList())
    val rounds: StateFlow<List<Round>> = _rounds.asStateFlow()

    /**
     * Machines that have offered themselves to huginn.
     *
     * Refreshed with the lists rather than on its own timer: a device changes
     * state at human speed, and a second poll would buy nothing but battery.
     */
    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val lists = ListStandings()

    /** Whether a server has said what is in each list, and else what kept it: an empty one is only called empty when it has. */
    val listStandings: StateFlow<Map<String, ListStanding>> = lists.of

    private fun landChats(rows: List<Chat>) { _chats.value = rows; lists.came(ListStandings.CHATS) }

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _connected = MutableStateFlow<Boolean?>(null)
    val connected: StateFlow<Boolean?> = _connected.asStateFlow()

    private val _fontScale = MutableStateFlow(SettingsStore.DEFAULT_FONT_SCALE)
    val fontScale: StateFlow<Float> = _fontScale.asStateFlow()

    /** The server's buddy, as this phone shows it. After [_connected], which it reads as it is made. */
    val buddy = com.silencelen.huginn.buddy.PhoneBuddy(
        client, settings.buddyShown, settings.buddyLooksOut, _connected, viewModelScope,
        now = android.os.SystemClock::elapsedRealtime, met = settings.buddyMet, onMet = settings::setBuddyMet,
        tunes = com.silencelen.huginn.buddy.PhoneTunes(app), calls = settings.buddyCalls, notified = settings.notifyEnabled,
        purrs = com.silencelen.huginn.buddy.PhoneVoice(app), sounds = settings.buddySounds, air = com.silencelen.huginn.buddy.PhoneAir(app), note = settings.buddyNewborn,
        close = settings.gardenClose, keepClose = settings::setGardenClose,
    )
    fun setBuddyShown(on: Boolean) { viewModelScope.launch { WatchNotifier.buddyShown(getApplication(), settings, on) } }
    fun setBuddyLooksOut(on: Boolean) { viewModelScope.launch { settings.setBuddyLooksOut(on) } }
    fun setBuddyCalls(on: Boolean) { viewModelScope.launch { settings.setBuddyCalls(on) } }
    fun setBuddySounds(on: Boolean) { viewModelScope.launch { settings.setBuddySounds(on) } }

    private val _notifyEnabled = MutableStateFlow(true)
    val notifyEnabled: StateFlow<Boolean> = _notifyEnabled.asStateFlow()

    private val _watchEnabled = MutableStateFlow(false)
    val watchEnabled: StateFlow<Boolean> = _watchEnabled.asStateFlow()

    /**
     * Alerts sent by the HOST, which is the only kind that arrives when the app is
     * not running. Its state lives on the server, not here, because the server is
     * what does the sending.
     */
    private val _alerts = MutableStateFlow<Alerts?>(null)
    val alerts: StateFlow<Alerts?> = _alerts.asStateFlow()

    /**
     * What the host has seen of this phone — the evidence that background delivery
     * is working, gathered by a machine that was awake while the phone was not.
     */
    private val _clients = MutableStateFlow<ClientsInfo?>(null)
    val clients: StateFlow<ClientsInfo?> = _clients.asStateFlow()

    fun setTheme(value: com.silencelen.huginn.settings.ThemeChoice) {
        viewModelScope.launch { PhoneLook.choose(getApplication(), value) }
    }

    /**
     * The app-lock toggle. The cached copy in [AppLock] is what the activity's
     * ON_START decision reads, because that decision cannot wait on DataStore.
     */
    private val _appLock = MutableStateFlow(false)
    val appLock: StateFlow<Boolean> = _appLock.asStateFlow()

    fun setAppLock(on: Boolean) {
        _appLock.value = on
        AppLock.enabledCache = on
        viewModelScope.launch { settings.setAppLock(on) }
    }

    /**
     * The wide layout's list pane, hidden (foldable inner screen and the like) —
     * the desktop's "Hide list" notch, carried over (owner, 2026-10-01). Flipped
     * in memory first, like the lock, so the notch answers the tap before
     * DataStore does.
     */
    private val _listCollapsed = MutableStateFlow(false)
    val listCollapsed: StateFlow<Boolean> = _listCollapsed.asStateFlow()

    fun toggleListCollapsed() {
        val next = !_listCollapsed.value
        _listCollapsed.value = next
        viewModelScope.launch { settings.setListCollapsed(next) }
    }

    /** The list back on screen, for somebody who was sent to the list itself. Read off the store first, on a cold start. */
    fun revealList() {
        viewModelScope.launch { awaitReady(); if (_listCollapsed.value) toggleListCollapsed() }
    }

    /** Whether the host can push, and whether THIS phone has registered to receive it. */
    private val _push = MutableStateFlow<PushStatus?>(null)
    val push: StateFlow<PushStatus?> = _push.asStateFlow()

    fun refreshDelivery() {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.alerts() }.onSuccess { _alerts.value = it }
            runCatching { client.clients() }.onSuccess { _clients.value = it }
            runCatching { client.push() }.onSuccess { _push.value = it }
            _health.value = readHealth()
        }
    }

    /** The app's own side of the story: when it last reached huginn, and how. */
    data class DeliveryHealth(
        val lastContactAt: Long = 0,
        val lastAlarmAt: Long = 0,
        val lastError: String = "",
        val lastErrorAt: Long = 0,
        val dozeExempt: Boolean = false,
        /**
         * The two counts the wake-up cadence is decided from. Surfaced because the
         * decision was otherwise invisible: the alarm quietly chose hourly or
         * ten-minutely and nothing said which, or why — so the one bug it has
         * already had could only be found by reading a night of server logs.
         */
        val pushesSent: Long = 0,
        val pushesReceived: Long = 0,
        /** The tally has been re-based at least once against a host restart. */
        val pushRebaselined: Boolean = false,
    ) {
        /**
         * What actually arrived, as the page is allowed to print it.
         *
         * ⚠ NEVER MORE THAN WERE SENT. Reconciliation happens when a watch
         * response lands ([com.silencelen.huginn.notify.PushTally]); this screen
         * can be opened before the first one does, and "1274 of 916 pushes
         * arrived" must not be reachable by being quick.
         */
        val pushesArrived: Long get() = PushTally.arrived(pushesReceived, pushesSent)

        /** What the alarm will do next, in the same terms the rule is written in. */
        val relaxed: Boolean get() = Heartbeat.intervalFor(pushesSent, pushesArrived) ==
            Heartbeat.RELAXED_INTERVAL_MS

        /** The interval the alarm is actually armed at, for the cadence line. */
        val heartbeatIntervalMs: Long get() = Heartbeat.intervalFor(pushesSent, pushesArrived)

        val pushesMissing: Long get() = PushTally.missing(pushesReceived, pushesSent)
    }

    private val _health = MutableStateFlow(DeliveryHealth())
    val health: StateFlow<DeliveryHealth> = _health.asStateFlow()

    private suspend fun readHealth() = DeliveryHealth(
        lastContactAt = settings.lastContactAt.first(),
        lastAlarmAt = settings.lastAlarmAt.first(),
        lastError = settings.lastWatchError.first(),
        lastErrorAt = settings.lastWatchErrorAt.first(),
        dozeExempt = Heartbeat.isExemptFromDoze(getApplication()),
        pushesSent = settings.pushesSent.first(),
        pushesReceived = settings.pushesReceived.first(),
        pushRebaselined = settings.pushRebaselined.first(),
    )

    /**
     * Opens the system dialogue for the Doze allowlist. Nothing to persist: the
     * answer lives with the system, and is re-read every time the screen is shown so
     * a revoked exemption cannot keep reading as granted.
     */
    fun requestDozeExemption() {
        Heartbeat.requestDozeExemption(getApplication())
    }

    /** `fallback` (only when the phone is out of contact) or `always`. */
    fun setAlertsMode(mode: String) {
        viewModelScope.launch {
            runCatching { client.setAlerts(mode = mode) }
                .onSuccess {
                    _alerts.value = _alerts.value?.copy(mode = it.mode) ?: it
                    _toast.value = if (it.mode == "always")
                        "The server sends its own alert every time."
                    else "The server sends its own alert only when this app cannot be reached."
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    fun setAlertsEnabled(on: Boolean) {
        viewModelScope.launch {
            runCatching { client.setAlerts(enabled = on) }
                .onSuccess {
                    _alerts.value = _alerts.value?.copy(enabled = it.enabled) ?: it
                    _toast.value = if (it.enabled)
                        "You are notified when a session needs you."
                    else "The server no longer notifies you."
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * The instant path, on top of the background ones.
     *
     * These used to be mutually exclusive — the service cancelled the worker —
     * because two watchers racing on the same transition would notify twice. They
     * can now coexist, and should: the comparison baseline moved into storage, so
     * whichever mechanism sees a transition first consumes it and the others find
     * nothing to announce. That matters because they fail in different conditions,
     * and the one that survives a sleeping phone is not the fast one.
     */
    fun setWatchEnabled(on: Boolean) {
        _watchEnabled.value = on
        val app = getApplication<Application>()
        viewModelScope.launch {
            settings.setWatchEnabled(on)
            if (on) WatchService.start(app) else WatchService.stop(app)
        }
    }

    /** Discovered on the host, so a `claude update` changes the menu, not the app. */
    private val _models = MutableStateFlow<List<ModelChoice>>(emptyList())
    val models: StateFlow<List<ModelChoice>> = _models.asStateFlow()

    private var modelsAt = 0L

    /**
     * One `GET /v1/models` at a time. A chat opened on a cold start asked for the
     * menu twice at once — `init` and the chat's own open both found it empty —
     * and the second copy rode in front of nothing but cost the daemon the same.
     */
    private val modelsInFlight = com.silencelen.huginn.data.InFlight<List<ModelChoice>>(viewModelScope)

    fun refreshModels() {
        // Local rows carry a time-dependent `available` the daemon computes per
        // request and deliberately never caches; one fetch per PROCESS froze
        // every machine in whatever state the app launched into — the audit's
        // highest phone finding. Refetched when stale instead; called on every
        // chat open, so the menu tracks reality within a minute.
        if (_models.value.isNotEmpty() && System.currentTimeMillis() - modelsAt < 60_000) return
        viewModelScope.launch {
            awaitReady()
            runCatching { modelsInFlight.get { client.models() } }.onSuccess {
                _models.value = it
                modelsAt = System.currentTimeMillis()
            }
        }
    }

    /**
     * Unsent composer text per target. Held here rather than in the composable so
     * it survives navigating away, and written through to storage (debounced) so
     * it survives the process being killed.
     */
    /**
     * What is staged for the open composer's next message.
     *
     * A LIST, not a slot. It was a slot, and the comment here defended that:
     * "the message marker carries one path, the composer shows one chip, and
     * 'which of my three photos did it answer about' is not a question this UI
     * should ever pose." The first half was simply wrong — `humanizeUserText`
     * has replaced markers globally since the daemon was written — and the
     * second is answered by order: markers ride in attach order, which is chip
     * order, which is the order they were picked in.
     *
     * The rules live in [AttachmentSlots], outside the view model, because this
     * is an `AndroidViewModel` and nothing that needs an `Application` can be
     * tested on this host.
     */
    private val slots = AttachmentSlots()

    /** One press of Send at a time per composer, the box emptied at the tap. */
    private val presses = SendPresses(slots)

    /** Everything staged, for every composer; each item names its own owner. */
    val attachments: StateFlow<List<PendingAttachment>> = slots.items

    /** Clears a composer's staged attachments — everyone's when [owner] is null. */
    fun clearAttachment(owner: String? = null) = slots.clear(owner)

    /** Drops one chip, by the id the chip row hands back. */
    fun removeAttachment(id: String) = slots.remove(id)

    /**
     * A non-image document from the file picker. Images that arrive this way are
     * routed through the photo pipeline (transcode, EXIF); everything else is
     * uploaded as-is and stands or falls on the server's type allowlist — a
     * refused docx fails HERE with the server's own words, not later as a chat
     * shrugging at unreadable bytes.
     */
    fun attachFile(uri: android.net.Uri, owner: String) {
        // Staged on the CALLING thread so a batch keeps its order and the chip
        // appears at once — with a provisional label, because the real display
        // name is a content-provider query and every one of those (getType,
        // query, openAssetFileDescriptor) is a binder call that can block on a
        // cloud-backed DocumentsProvider. They belong on IO, which is where the
        // single-slot version ran them and where they stay.
        val provisional = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "file"
        val id = slots.stage(owner, provisional, image = false)
            ?: run { _toast.value = AttachBatch.refusedNote(slots.countFor(owner), 1); return }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // The WHOLE body is caught: an uncaught throw in viewModelScope kills
            // the process, and a picker that sometimes crashes the app is worse
            // than one that says why it failed. Anything thrown becomes a chip.
            runCatching {
                val cr = getApplication<Application>().contentResolver
                val mime = runCatching { cr.getType(uri) }.getOrNull() ?: "application/octet-stream"
                if (mime.startsWith("image/")) {
                    // Images go through the photo pipeline (transcode, EXIF)
                    // wherever they came from. The same chip: its message may have
                    // been sent by now, and it goes with that one.
                    slots.isPhoto(id)
                    sendImage(id, uri)
                    return@launch
                }
                val name = runCatching {
                    cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull()
                // Size read from the provider rather than by loading the file: a
                // backup is tens of megabytes and reading it into a ByteArray to
                // hand to the uploader would hold it twice on a phone. It is also
                // what the chip shows.
                val size = runCatching {
                    cr.openAssetFileDescriptor(uri, "r")?.use { it.length }
                }.getOrNull() ?: -1L
                slots.describe(id, name ?: provisional, size.takeIf { it >= 0 })
                // The HOST owns the size limit now, and says so in its own words —
                // one place to change it, and no stale number here quietly
                // refusing what the daemon would have accepted.
                val out = client.uploadStream(mime, name, UriByteStream(cr, uri, size))
                slots.ready(id, out.path, name = name, image = false, readable = out.readable, bytes = out.bytes)
            }.onFailure { slots.fail(id, errText(it)) }
        }
    }

    /** Several documents from one pick, in the order the picker handed them over. */
    fun attachFiles(uris: List<android.net.Uri>, owner: String) =
        acceptBatch(uris, owner) { attachFile(it, owner) }

    /** Transcodes to JPEG off the main thread, uploads, and stages the path. */
    fun attachImage(uri: android.net.Uri, owner: String) {
        val id = slots.stage(owner, "Photo", image = true)
            ?: run { _toast.value = AttachBatch.refusedNote(slots.countFor(owner), 1); return }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { sendImage(id, uri) }
    }

    private suspend fun sendImage(id: String, uri: android.net.Uri) {
        val bytes = Attachments.toJpeg(getApplication(), uri)
        if (bytes == null) { slots.fail(id, "Could not read that image"); return }
        runCatching { client.upload(bytes, Attachments.MIME) }
            .onSuccess { slots.ready(id, it.path, name = null, image = true, readable = true, bytes = it.bytes) }
            .onFailure { slots.fail(id, errText(it)) }
    }

    /** Several photos from one pick, in pick order. */
    fun attachImages(uris: List<android.net.Uri>, owner: String) =
        acceptBatch(uris, owner) { attachImage(it, owner) }

    /**
     * An image off the system clipboard — the "paste a screenshot" path.
     *
     * Behind [ImageClipboard] so the rule (nothing there / no room / go) is a
     * pure function this project can assert, and so the Android half is one
     * class that can be swapped in a test. It lands in the SAME
     * [Attachments.toJpeg] pipeline as the picker and the camera, which is what
     * makes HEIC safe: this phone shoots HEIC by default, Read cannot open it,
     * and the transcode is the only reason an attached photo works at all.
     */
    fun pasteImage(owner: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val clip = runCatching { clipboardImages.takeImage() }.getOrNull()
            when (val plan = pastePlan(clip, slots.countFor(owner))) {
                is PasteOutcome.Refused -> _toast.value = plan.why
                is PasteOutcome.Attach -> {
                    val id = slots.stage(owner, plan.name, image = true, bytes = plan.jpeg.size.toLong())
                        ?: return@launch
                    runCatching { client.upload(plan.jpeg, Attachments.MIME, plan.name) }
                        .onSuccess { slots.ready(id, it.path, name = null, image = true, readable = true, bytes = it.bytes) }
                        .onFailure { slots.fail(id, errText(it)) }
                }
            }
        }
    }

    // ------------------------------------------------- images in a page note

    /**
     * Uploads started from the page editor. Same route and limits as a chat
     * attachment (`POST /v1/uploads` through [client]); the difference is the
     * outcome — a finished upload becomes a reference line at the editor's cursor
     * rather than a chip waiting for a send.
     */
    val noteUploads = NoteUploads(viewModelScope) { padSaver.pad.value?.id }

    /** Photos or files picked for the open page. Only what the person picked is uploaded. */
    fun attachToNote(uris: List<android.net.Uri>) {
        val pad = padSaver.pad.value?.id ?: return
        val cr = getApplication<Application>().contentResolver
        AttachBatch.refusedNote(noteUploads.pending.value.size, uris.size)?.let { _toast.value = it }
        AttachBatch.accept(noteUploads.pending.value.size, uris).forEach { uri ->
            // The label is the picked item's own display name, which is a content
            // provider query (a binder call), so it is asked for on IO and the
            // upload only starts once it is known: the reference and the failure
            // line then carry the same, real name.
            viewModelScope.launch(Dispatchers.IO) {
                val mime = runCatching { cr.getType(uri) }.getOrNull() ?: "application/octet-stream"
                val name = runCatching {
                    cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull()?.takeIf { it.isNotBlank() }
                val isImage = mime.startsWith("image/")
                val label = name ?: if (isImage) "image" else "file"
                noteUploads.start(pad, label, image = isImage) {
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        if (isImage) {
                            val jpeg = Attachments.toJpeg(getApplication(), uri) ?: error("could not read that image")
                            client.upload(jpeg, Attachments.MIME, name?.let { jpegNameOf(it) })
                        } else {
                            val size = runCatching { cr.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
                            client.uploadStream(mime, name, UriByteStream(cr, uri, size))
                        }
                    }
                }
            }
        }
    }

    /** An image off the system clipboard, into the open page. Says so when there is none. */
    fun pasteImageIntoNote() {
        val pad = padSaver.pad.value?.id ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val clip = runCatching { clipboardImages.takeImage() }.getOrNull()
            when (val plan = pastePlan(clip, noteUploads.pending.value.size)) {
                is PasteOutcome.Refused -> _toast.value = plan.why
                is PasteOutcome.Attach -> noteUploads.start(pad, plan.name, image = true) {
                    client.upload(plan.jpeg, Attachments.MIME, plan.name)
                }
            }
        }
    }

    private fun jpegNameOf(raw: String): String =
        raw.substringBeforeLast('.').ifBlank { "photo" } + ".jpg"

    /** The system clipboard, read lazily — constructing it needs a Context. */
    private val clipboardImages: ImageClipboard by lazy { AndroidImageClipboard(getApplication()) }

    /** Takes what fits and says so when it had to leave some behind. */
    private fun acceptBatch(uris: List<android.net.Uri>, owner: String, one: (android.net.Uri) -> Unit) {
        val pending = slots.countFor(owner)
        AttachBatch.refusedNote(pending, uris.size)?.let { _toast.value = it }
        AttachBatch.accept(pending, uris).forEach(one)
    }

    /**
     * A share handed in from another app: a new chat, pre-staged. Text becomes
     * the draft (editable before sending, like every share target worth using);
     * an image starts uploading immediately so the chip is usually Ready by the
     * time a first word is typed.
     */
    /** Stages shared content into an EXISTING chat: draft appended, photo owned. */
    fun stageShareInChat(id: String, text: String?, image: android.net.Uri?) {
        val key = chatDraftKey(id)
        // Appended, never clobbered: a half-typed draft outranks a share.
        if (!text.isNullOrBlank()) appendToDraft(key, text)
        if (image != null) attachImage(image, key)
    }

    /** The same, into a session's conversation composer. */
    fun stageShareInSession(name: String, text: String?, image: android.net.Uri?) {
        val key = sessionDraftKey(name)
        if (!text.isNullOrBlank()) appendToDraft(key, text)
        if (image != null) attachImage(image, key)
    }

    /** Settings → Updates & diagnostics → Server storage: the shared page's state machine. */
    val cleanup: com.silencelen.huginn.ui.CleanupController by lazy {
        com.silencelen.huginn.ui.CleanupController(client.cleanupApi(), viewModelScope)
    }

    /**
     * "Review with Claude": a NEW session with the review prompt staged in its
     * composer — staged, never sent, like a share. Claude proposes only; the
     * deleting still goes through the page's approval.
     */
    fun reviewStorage(onOpened: (String) -> Unit) {
        createSession(
            com.silencelen.huginn.ui.CleanupWords.reviewSessionName(System.currentTimeMillis()), null,
            onCreated = { made ->
                stageShareInSession(made, com.silencelen.huginn.ui.CleanupWords.REVIEW_PROMPT, null)
                onOpened(made)
            },
            onFailed = { _toast.value = it },
        )
    }

    fun newChatForShare(text: String?, image: android.net.Uri?, onOpened: (String) -> Unit) {
        viewModelScope.launch {
            // A share often arrives in a BRAND NEW activity with a brand new view
            // model, and this used to fire on first composition — racing the
            // settings load, so createChat left with a blank bearer and 401'd
            // (measured: the share reached the daemon as POST /v1/chats 401 and
            // died silently on the Sessions screen). Wait for the token first;
            // the timeout means a genuinely unconfigured app still fails visibly
            // in newChat rather than hanging the share forever.
            kotlinx.coroutines.withTimeoutOrNull(5_000) { token.first { it.isNotBlank() } }
            newChat(_chatMode.value) { id ->
                openChat(id)
                if (!text.isNullOrBlank()) setDraft(chatDraftKey(id), text)
                if (image != null) attachImage(image, chatDraftKey(id))
                onOpened(id)
            }
        }
    }

    private val _drafts = MutableStateFlow<Map<String, String>>(emptyMap())
    val drafts: StateFlow<Map<String, String>> = _drafts.asStateFlow()

    /**
     * The session that is open now, "" where none is — see
     * [com.silencelen.huginn.data.HuginnSettings.lastOpenSession]. Null until the shell has said it once.
     *
     * ⚠ NEVER READ FROM THE STORE HERE. What it held from the last time is asked for before the first frame, where a
     * start is decided (MainActivity's readStart): read here as well, the slower of the two decided it.
     */
    private val _lastOpenSession = MutableStateFlow<String?>(null)
    val lastOpenSession: StateFlow<String?> = _lastOpenSession.asStateFlow()

    /**
     * Remember where the reader is, so a cold start can come back to it.
     *
     * ⚠ A SESSION ONLY, and the list is a real answer. Leaving the session for
     * the list is a choice, and coming back to a session the reader deliberately
     * left would be this feature overriding them.
     */
    fun rememberOpenSession(name: String?) {
        val next = name.orEmpty()
        if (_lastOpenSession.value == next) return
        _lastOpenSession.value = next
        viewModelScope.launch { runCatching { settings.setLastOpenSession(next) } }
    }

    /** The whole place now, for the next cold start (KeptPlace). In memory at once: the next activity may be in this process. */
    fun keepPlace(text: String) {
        com.silencelen.huginn.LastPlace.text = text
        viewModelScope.launch { runCatching { settings.setPlace(text) } }
    }

    /** [dest] was behind what is on the screen, and nobody can go back to it any more: what its own screen left for that goes. */
    internal fun leftForGood(dest: com.silencelen.huginn.Dest) {
        when (dest) {
            is com.silencelen.huginn.Dest.SessionView -> { clearAttachment(sessionDraftKey(dest.name)); sessionLoads.forget(dest.name) }
            is com.silencelen.huginn.Dest.Chat -> { clearAttachment(chatDraftKey(dest.id)); dropChatIfLeftEmpty(dest.id) }
            else -> Unit
        }
    }

    private val _serverMoves = MutableStateFlow(0)
    /** Counts the times the app has gone over to another server. */
    val serverMoves: StateFlow<Int> = _serverMoves.asStateFlow()

    private val _chatMissing = MutableStateFlow<String?>(null)
    /** The chat that was asked for and is not on the server any more. */
    val chatMissing: StateFlow<String?> = _chatMissing.asStateFlow()
    fun chatMissingHandled() { _chatMissing.value = null }

    /** This session is on the screen now: what it asks is read, and the notice that it has stopped. */
    fun stopRead(name: String) {
        viewModelScope.launch { runCatching { WatchNotifier.stopRead(getApplication<Application>(), settings, name) } }
    }

    private var draftSaveJob: Job? = null

    fun setDraft(key: String, text: String) {
        _drafts.value = _drafts.value.toMutableMap().apply {
            if (text.isEmpty()) remove(key) else put(key, text)
        }
        // Debounced: a write per keystroke would be a lot of disk for nothing.
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(400)
            writeDrafts()
        }
    }

    private fun clearDraft(key: String) {
        if (_drafts.value.containsKey(key)) setDraft(key, "")
    }

    /**
     * Puts a refused message back in its composer. Appended, never clobbered:
     * the box was emptied at the press, and anything typed since outranks the
     * restore.
     */
    private fun restoreDraft(key: String, text: String) {
        setDraft(key, foldBack(_drafts.value[key].orEmpty(), text))
    }

    /**
     * Messages that have left their box but that the host has not taken yet.
     * ⚠ KEPT IN THE STORED DRAFTS until it does, so nothing typed is lost to an
     * app closed out mid-send: see [UnsettledSends].
     */
    private val unsettled = UnsettledSends()

    /**
     * Every write of the drafts goes through here: the boxes as they are, with
     * every unsettled message folded in. One at a time, each reading the state
     * as it is when it runs, so the last write is always the latest state.
     */
    private val draftWrites = Mutex()

    private suspend fun writeDrafts() = draftWrites.withLock {
        settings.setDrafts(unsettled.persisted(notSent.with(_drafts.value)))
    }

    /**
     * The drafts, written NOW and on a scope this model's end does not cancel:
     * what a send writes when its message leaves the box, is composed or
     * settles. The tap that empties the box is often the last thing before
     * the app is closed out.
     */
    private val draftKeeper = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )

    private fun keepDrafts() {
        draftKeeper.launch { runCatching { writeDrafts() } }
    }

    /** The host took the message, or a refusal has put it back in the box. */
    private fun settleSend(ticket: Long) {
        unsettled.settle(ticket)
        keepDrafts()
    }

    /** Nothing of this message goes, nor does it come back into a box. The page that was chosen for it stays in [ref]'s. */
    private fun dropSend(ticket: Long, ref: String, padId: String?) {
        settleSend(ticket)
        restorePadRef(ref, padId)
    }

    /** Takes a held shade reply into the drafts; registered once they are loaded. */
    private val heldReplySink: (String, String) -> Unit = { key, draft ->
        viewModelScope.launch { setDraft(key, draft) }
    }

    override fun onCleared() {
        // Nothing may wait in the note queue once there is no editor for it.
        noteUploads.close()
        // A cleared model is not where a held reply should go (nor kept alive by it).
        if (com.silencelen.huginn.notify.HeldReplies.sink === heldReplySink) {
            com.silencelen.huginn.notify.HeldReplies.sink = null
        }
        super.onCleared()
    }

    /**
     * The long-press verbs, bound to a target's composer.
     *
     * A PLAIN CLASS holds the rules ([SelectionStaging]) because this is an
     * `AndroidViewModel` and nothing inside one can be asserted on a host with no
     * device and no `/dev/kvm`. Everything below is delegation.
     */
    val staging: SelectionStaging = SelectionStaging(
        draftOf = { key -> _drafts.value[key].orEmpty() },
        setDraft = { key, text -> setDraft(key, text) },
        chatKeyOf = { id -> chatDraftKey(id) },
    )

    /**
     * Stages text in a composer: APPENDED, never clobbered, never sent.
     *
     * ONE METHOD WITH ONE RULE ([QuickActionRules.appendToDraft], shared with the
     * desktop) rather than the four hand-written copies this file used to hold —
     * share-into-chat, share-into-session, page-into-chat, page-into-session, each
     * with its own `if (cur.isBlank())`. The separator widens from one newline to
     * a blank line with it: what lands here is a BLOCK — a page, a quote, a
     * template — and a blank line is how a person would have typed it.
     */
    fun appendToDraft(key: String, text: String) = staging.append(key, text)

    /**
     * Runs one selection verb. Explain / Execute / Quote stage into [draftKey];
     * "Ask in new chat" makes a chat, stages into ITS draft and reports the new id
     * for the shell to navigate to.
     *
     * ⚠ VIEWMODEL SCOPE, not a composition's. "Ask in new chat" navigates, which
     * tears down the composition that launched it — the same lesson the desktop's
     * `rememberSelectionVerbs` carries in its header. A `rememberCoroutineScope`
     * there is cancelled at its first suspension point, and the chat gets created,
     * or not, depending on timing, with the staging never running.
     */
    fun runSelectionAction(
        action: SelectionAction,
        selection: String,
        draftKey: String,
        actions: com.silencelen.huginn.data.QuickActions?,
        mode: String? = null,
        onOpened: (String) -> Unit = {},
    ) {
        if (action != SelectionAction.ASK_IN_NEW_CHAT) {
            staging.stage(action, selection, actions, draftKey)
            return
        }
        viewModelScope.launch {
            awaitReady()
            staging.askInNewChat(
                selection = selection,
                actions = actions,
                fallbackKey = draftKey,
                create = { client.createChat(mode ?: _chatMode.value) },
                onOpened = { id -> refreshChats(); onOpened(id) },
                onFailure = { _toast.value = errText(it) },
            )
        }
    }

    init {
        // ⚠ POSTED, EACH OF THESE (`Dispatchers.Main`), OR THE APP CAN DIE AS IT STARTS. This scope begins at once, on the thread
        // that is still making the model, and settings that were read before answer without a wait: it would go on to a field that
        // stands further down in this class and is not there yet.
        //
        // A project push re-reads the project the page has open (ProjectPushes):
        // a roster change that lands while the page is up has to appear on it.
        viewModelScope.launch(Dispatchers.Main) {
            com.silencelen.huginn.notify.ProjectPushes.changed.collect { id -> onProjectPushed(id) }
        }
        viewModelScope.launch(Dispatchers.Main) { com.silencelen.huginn.widget.BuddyWidget.follow(app, buddy.keeper.state, settings) }
        viewModelScope.launch(Dispatchers.Main) { com.silencelen.huginn.wall.LandWallpaper.follow(app, buddy.keeper.state) }
        viewModelScope.launch(Dispatchers.Main) {
            baseUrlNow = settings.baseUrl.first()
            tokenNow = settings.token.first()
            clientIdNow = settings.clientId()
            _baseUrl.value = baseUrlNow
            _token.value = tokenNow
            _fontScale.value = settings.fontScale.first()
            _notifyEnabled.value = settings.notifyEnabled.first()
            _watchEnabled.value = settings.watchEnabled.first()
            _drafts.value = notSent.from(settings.drafts.first())
            // A shade reply the app lock held back is written to the store this
            // model has just read, and this model writes its own drafts back over
            // the store. So it is handed over here as well (ReplyReceiver).
            com.silencelen.huginn.notify.HeldReplies.sink = heldReplySink
            _health.value = readHealth()
            _appLock.value = settings.appLock.first()
            _listCollapsed.value = settings.listCollapsed.first()
            _updateSilenced.value = settings.updateSilencedVersion.first()
            _routeBook.value = settings.routeBook.first()
            // ⚠ BEFORE THE FIRST resolveRoute BELOW. With an empty map every cold
            // start skips the hysteresis and takes the first address that answers
            // in the owner's order — which is how a stranger on a route pinned
            // above the real daemon wins on every launch. See HuginnSettings.routeHealth.
            _routeHealth.value = settings.routeHealth.first()
            AppLock.enabledCache = _appLock.value
            // ⚠ BEFORE [ready]: whether the first run shows is decided the moment
            // ready opens, and deciding it over an unread "" would put an existing
            // install through it.
            _phoneSetupRaw.value = runCatching { settings.phoneSetup.first() }.getOrDefault("")
            // Opened even when no token is configured: a caller must unblock and
            // get a real "not configured" failure rather than hang forever.
            ready.value = true
            if (tokenNow.isNotBlank()) {
                // Only one VPN can hold the tunnel slot, so which pinned route is
                // reachable changes when the owner switches tunnels. Re-pick
                // before the first fan-out of calls.
                resolveRoute(silent = true)
                refreshAll()
                refreshModels()
                if (_notifyEnabled.value) ensureBackgroundDelivery()
                // Handed over on every start, not just when Firebase issues a new one:
                // a token minted before the server URL was configured, or while huginn
                // was unreachable, would otherwise never arrive — and push would look
                // set up while nothing could actually be delivered.
                HuginnMessagingService.syncToken(getApplication())
                if (_watchEnabled.value) WatchService.start(getApplication())
            }
            // Once, check only: a found release shows on the chats list, and the
            // tap goes to the store app or the release page. Not gated on a
            // token — the release feed is GitHub, not the daemon.
            launch { launchCheck.runOnce { updater.check() } }
            // What the self-updater of earlier releases left in the cache: a
            // downloaded APK waiting for an install this app no longer makes.
            launch(Dispatchers.IO) {
                com.silencelen.huginn.update.StaleDownloads.sweep(getApplication<Application>().cacheDir)
            }
        }
    }

    /** See [errorTextFor] — the rule lives out there so it can be tested. */
    private fun errText(e: Throwable): String = errorTextFor(e)

    fun copy(text: String, label: String = "huginn") {
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        _toast.value = "Copied"
    }

    // ------------------------------------------------------ pinned routes

    private val _routeBook = MutableStateFlow(RouteBook())
    val routeBook: StateFlow<RouteBook> = _routeBook.asStateFlow()

    /** The state dots and "last reached" words. Never an input to selection. */
    private val _routeHealth = MutableStateFlow<Map<String, RouteHealth>>(emptyMap())
    val routeHealth: StateFlow<Map<String, RouteHealth>> = _routeHealth.asStateFlow()

    private val _resolvingRoute = MutableStateFlow(false)
    val resolvingRoute: StateFlow<Boolean> = _resolvingRoute.asStateFlow()

    /** A refusal or an outcome, shown under the list rather than as a toast. */
    private val _routeNote = MutableStateFlow<String?>(null)
    val routeNote: StateFlow<String?> = _routeNote.asStateFlow()

    /**
     * A route that answered and that this client WILL NOT ADOPT BY ITSELF — see
     * [RouteResolver.Choice.Stay.Candidate]. Offered under the list; null the
     * rest of the time, which is almost always.
     */
    private val _routeCandidate = MutableStateFlow<PinnedRoute?>(null)
    val routeCandidate: StateFlow<PinnedRoute?> = _routeCandidate.asStateFlow()

    /**
     * Consecutive network failures on the active route. ⚠ A 401 does not count:
     * an answering daemon that rejects the token proves the ROUTE is fine, and
     * re-resolving on it would go looking for a network problem that is not
     * there.
     */
    private val routeFailures = RouteFailures()

    /**
     * Moves to the first healthy route IN THE OWNER'S ORDER. Leaves the current
     * setting alone when nothing answers — blanking it would turn "the network
     * is down" into "the app is misconfigured".
     */
    fun resolveRoute(silent: Boolean = false, force: Boolean = false) {
        viewModelScope.launch {
            // The BOOK is view-model state read off the store, which the client's
            // gate does not cover: resolved before it has loaded, an empty book
            // answers "No routes yet" about a phone with eight of them.
            awaitReady()
            _resolvingRoute.value = true
            val outcome = RouteResolver.resolveProving(
                book = _routeBook.value,
                health = _routeHealth.value,
                now = System.currentTimeMillis(),
                force = force,
            ) { client.probeProof(it.url) }
            _resolvingRoute.value = false
            saveHealth(outcome.health)
            // Cleared on EVERY resolution before it is set again: an offer is a
            // fact about the sweep that just ran, and one left standing from five
            // minutes ago invites a person to hand the bearer to a host that has
            // since gone quiet.
            _routeCandidate.value = (outcome.choice as? RouteResolver.Choice.Stay.Candidate)?.candidate
            // ⚠⚠ THE SWEEP REPORTS WHERE IT WAS ASKED FROM (P-30). "Find live
            // route" lives on the Settings route list, and its only answer was a
            // toast raised by the screen UNDERNEATH Settings — so on the phone
            // the button produced no spinner, no message and no change that
            // anybody could see, on a control whose whole job is to tell you
            // whether a network still works. The note lands on the route list
            // itself, which is the desktop's behaviour already; the toast stays
            // for the times this runs from somewhere else.
            val words = when (val choice = outcome.choice) {
                is RouteResolver.Choice.Empty -> "No address yet. Add your server's."
                is RouteResolver.Choice.Pinned -> "This app stays on this address: “Switch automatically” is off."
                is RouteResolver.Choice.NoRoute -> "No address answered. Check your network or VPN."
                is RouteResolver.Choice.Stay -> "Still on ${choice.route.name}"
                is RouteResolver.Choice.Switched -> {
                    editRoutesNow { it.activate(choice.route.id) }
                    "Switched to ${choice.route.name}"
                }
            }
            // A SWITCH is news wherever the reader is, so it is said either way —
            // that was already the rule and it is kept.
            if (!silent || outcome.choice is RouteResolver.Choice.Switched) _toast.value = words
            if (!silent) _routeNote.value = words
        }
    }

    /**
     * Adopt the offered route: the person saying so that [RouteResolver] waits
     * for. Pinned, exactly as a Use on any other row is — the reader has just
     * chosen an address, and auto-switching away from it on the next sweep would
     * make the choice look like it did not take.
     */
    fun useRouteCandidate(id: String) {
        _routeCandidate.value = null
        activateRoute(id)
    }

    /** The health cache and its persisted copy, together. */
    private suspend fun saveHealth(health: Map<String, RouteHealth>) {
        _routeHealth.value = health
        runCatching { settings.setRouteHealth(health, System.currentTimeMillis()) }
    }

    /**
     * Marks the active route as having just worked, from REAL traffic.
     *
     * See [RouteResolver.touch]: it writes `lastSeenAt`, never `lastOkAt`, so the
     * three-failures re-probe still sweeps rather than finding the dead route
     * "fresh" seconds after its last success.
     */
    private fun noteRouteReached() {
        val next = RouteResolver.touch(
            _routeHealth.value,
            _routeBook.value.active?.id,
            System.currentTimeMillis(),
        )
        if (next == _routeHealth.value) return
        _routeHealth.value = next
        // Persisted too, and this is the witness that matters most on a phone:
        // ordinary traffic proves the route far more often than a probe does, and
        // a restart that forgot it would sweep the whole book on next launch.
        viewModelScope.launch { runCatching { settings.setRouteHealth(next, System.currentTimeMillis()) } }
    }

    /**
     * Forgets the note under the route list. Opening or cancelling a route form
     * is the moment it stops being true, and on this client nothing else ever
     * cleared it — a refusal from ten minutes ago sat under the list for the
     * life of the screen.
     */
    fun clearRouteNote() { _routeNote.value = null }

    /** Manual pin from the list: this route, and stay on it until unpinned. */
    fun activateRoute(id: String) = editRoutes { it.activate(id).withAutoSwitch(false) }

    fun addRoute(name: String, url: String) = editRoutes { it.add(name, url, System.currentTimeMillis()) }

    fun renameRoute(id: String, name: String) = editRoutes { it.rename(id, name) }

    fun setRouteUrl(id: String, url: String) = editRoutes { it.setUrl(id, url) }

    /**
     * A name and an address saved together, as ONE book operation.
     *
     * The route form's Save changes both fields at once whenever a pin is
     * re-pointed, and two separate mutations for one gesture is a race whichever
     * way it is dispatched — see [routeEdits].
     */
    fun editRoute(id: String, name: String, url: String) =
        editRoutes { it.rename(id, name).setUrl(id, url) }

    fun moveRoute(id: String, delta: Int) = editRoutes { it.move(id, delta) }

    fun removeRoute(id: String) = editRoutes { it.remove(id) }

    fun setAutoSwitch(on: Boolean) {
        viewModelScope.launch {
            applyAutoSwitch(
                on = on,
                persist = { editRoutesNow { b -> b.withAutoSwitch(it) } },
                resolve = { force -> resolveRoute(force = force) },
            )
        }
    }

    /**
     * ⚠ ONE EDIT AT A TIME. Every mutation here is read-modify-write across a
     * SUSPENSION — `settings.setRouteBook` is a DataStore write — and `_routeBook`
     * is only republished after it. Two edits launched from one gesture (the
     * route form's Save used to send a rename and an address change as two) both
     * read the pre-edit book, and whichever wrote last silently discarded the
     * other: the address landed, the new name did not, in memory and on disk.
     */
    private val routeEdits = Mutex()

    /**
     * Every list edit runs through here, so a refusal from [RouteGuard] or the
     * eight-pin cap is REPORTED rather than swallowed — a setting that silently
     * does not take is worse than one that says no.
     */
    private fun editRoutes(edit: (RouteBook) -> RouteBook) {
        viewModelScope.launch { editRoutesNow(edit) }
    }

    /** [editRoutes], awaited — for a caller that must act on the SETTLED book. */
    private suspend fun editRoutesNow(edit: (RouteBook) -> RouteBook): Boolean =
        routeEdits.withLock {
            // ⚠ AN EDIT OF THE BOOK BEFORE IT HAS LOADED WOULD BE SAVED OVER IT:
            // the edit applies to whatever `_routeBook` holds, which is empty
            // until the store answers, and applyBook persists the result.
            awaitReady()
            val next = runCatching { edit(_routeBook.value) }
                .onFailure { _routeNote.value = it.message ?: RouteGuard.REFUSED }
                .getOrNull() ?: return@withLock false
            _routeNote.value = null
            applyBook(next)
            true
        }

    /**
     * Persists the book and reconnects on the address it derives. ⚠ The store
     * writes `base_url` through in the same edit, so the watch service and the
     * notification receivers move with it.
     */
    private suspend fun applyBook(book: RouteBook) {
        val settled = book.normalized()
        settings.setRouteBook(settled)
        _routeBook.value = settled
        val moved = settled.activeUrl != baseUrlNow
        baseUrlNow = settled.activeUrl
        _baseUrl.value = baseUrlNow
        if (moved) {
            routeFailures.ok()
            _connected.value = null
            lists.asksElsewhere()
            buddy.rerouted()
            refreshAll()
        }
    }

    /** Takes [tok] for the token from here on. Another one is another server's, with another buddy. */
    private fun useToken(tok: String) {
        val other = tok != tokenNow
        if (other) buddy.leaves()
        tokenNow = tok
        _token.value = tok
        if (other) { buddy.moved(); queuedDrafts.clear(); lists.forget(); _serverMoves.value++ }
    }

    // ---------------------------------------------------------- settings

    /**
     * The bearer, and a reconnect with it. The ADDRESS is not here any more: it
     * belongs to whichever route is active, which is the whole point of pinning
     * them.
     */
    fun saveSettings(tok: String) {
        viewModelScope.launch {
            settings.setToken(tok)
            // A token registered against the previous host means nothing to the new one.
            HuginnMessagingService.syncToken(getApplication())
            useToken(tok.trim())
            _connected.value = null
            testConnection()
        }
    }

    fun setFontScale(v: Float) {
        _fontScale.value = v.coerceIn(5.5f, 22f)
        viewModelScope.launch { settings.setFontScale(v) }
    }

    fun setNotifyEnabled(on: Boolean) {
        _notifyEnabled.value = on
        val app = getApplication<Application>()
        viewModelScope.launch {
            settings.setNotifyEnabled(on)
            if (on) {
                ensureBackgroundDelivery()
            } else {
                Heartbeat.cancel(app)
                SessionWatchWorker.cancel(app)
                WatchService.stop(app)
            }
        }
    }

    /**
     * Arms both background paths. Idempotent, and called on every app start rather
     * than only when the switch is flipped: an app update cancels pending alarms, so
     * a heartbeat armed once at install time would not survive the next release.
     */
    private fun ensureBackgroundDelivery() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            // At the cadence push health has earned, so a restart does not reset a
            // relaxed alarm back to waking the device every ten minutes.
            Heartbeat.arm(app, Heartbeat.nextIn(settings, System.currentTimeMillis()))
        }
        // Created up front, not on first use: a channel Android has never seen does
        // not appear in the app's notification settings, so the two kinds could only
        // be tuned separately AFTER each had already interrupted you once.
        SessionWatchWorker.ensureChannels(app)
        SessionWatchWorker.schedule(app)
    }

    private fun testConnection() {
        viewModelScope.launch {
            runCatching { client.ping() }
                .onSuccess {
                    _connected.value = it.ok
                    reportRoutesOnce()
                    // Both numbers, labelled: they version independently, and a bare
                    // "appd 2.33.0" reads as this app's version to anyone who has
                    // not internalised that phone and host are separate lines.
                    _toast.value = "Connected to ${it.host ?: "huginn"} — " +
                        "app ${appVersion(getApplication())}, Huginn server ${it.version ?: "?"}"
                    refreshAll()
                }
                .onFailure {
                    _connected.value = false
                    _toast.value = errText(it)
                }
        }
    }

    // -------------------------------------------------- first run (phone)

    private val _phoneSetupRaw = MutableStateFlow("")

    /** The first run's stored progress ([com.silencelen.huginn.settings.PhoneSetupFlow.encode]); "" = never ran. */
    val phoneSetupRaw: StateFlow<String> = _phoneSetupRaw.asStateFlow()

    fun savePhoneSetup(raw: String) {
        if (_phoneSetupRaw.value == raw) return
        _phoneSetupRaw.value = raw
        viewModelScope.launch { settings.setPhoneSetup(raw) }
    }

    /**
     * The CONNECT step's proof: the token saved, then an AUTHENTICATED call.
     *
     * Not [saveSettings]'s ping — `/v1/ping` needs no token, so a wrong one
     * "connected". Success is the daemon's own name and version; failure is the
     * same sentence every other refused call shows ([errText]).
     */
    suspend fun setupConnect(tok: String): Result<String> {
        awaitReady()
        if (baseUrlNow.isBlank()) return Result.failure(IllegalStateException("Add your server's address first."))
        if (tok.isBlank()) return Result.failure(IllegalStateException("Paste your server's token first."))
        settings.setToken(tok)
        HuginnMessagingService.syncToken(getApplication())
        useToken(tok.trim())
        _connected.value = null
        // An authenticated answer is the route working, so the witness records it
        // as the status poll does (RouteWitnessTest).
        return runCatching { client.status().also { noteRouteReached() } }.fold(
            onSuccess = { st ->
                _connected.value = true
                _status.value = st
                reportRoutesOnce()
                refreshAll()
                Result.success(
                    "connected to ${st.host ?: "huginn"}" + (st.appdVersion?.let { ", Huginn server $it" } ?: ""),
                )
            },
            onFailure = {
                _connected.value = false
                Result.failure(IllegalStateException(errText(it)))
            },
        )
    }

    // ------------------------------------------------------------ QR pairing

    /**
     * A pairing link from a scan, a paste or a `huginn://pair` deep link (PAIR-CONTRACT).
     * The controller holds the confirm card's state; nothing is sent until [connectPair].
     */
    private val pairing = com.silencelen.huginn.data.PairController(
        settings = settings,
        now = { System.currentTimeMillis() },
    )

    /** The confirm card, or null. Drawn by `PairConfirmDialog`. */
    val pairOffer: StateFlow<com.silencelen.huginn.data.PairOffer?> = pairing.offer

    /**
     * Offers [text] on the confirm card. Null when it is a link (the card opens), otherwise
     * the sentence saying why not.
     *
     * ⚠ "IS A SERVER CONFIGURED" WAITS FOR THE STORE: a deep link can arrive on the first
     * frame of a cold start, when the token still reads "" — deciding then would skip
     * "Replace your current server?" for a phone that has one.
     */
    fun offerPairText(text: String): String? {
        val parsed = com.silencelen.huginn.data.PairLink.parse(text)
        if (parsed is com.silencelen.huginn.data.PairLink.Parsed.Refused) {
            return com.silencelen.huginn.data.PairWords.refusal(parsed.error)
        }
        val link = (parsed as com.silencelen.huginn.data.PairLink.Parsed.Ok).link
        viewModelScope.launch {
            awaitReady()
            pairing.offer(
                link,
                serverConfigured = com.silencelen.huginn.ui.setup.PhoneSetupGlue.serverConfigured(
                    tokenNow, _routeBook.value.activeUrl,
                ),
            )
        }
        return null
    }

    fun replacePair() = pairing.replace()

    fun cancelPair() = pairing.cancel()

    /**
     * Connect tapped on the confirm card: redeem (pinned to the link's fingerprint), prove,
     * and only then store — the controller does all three. On success this model adopts the
     * new token and route book the way [setupConnect] and [applyBook] do.
     */
    fun connectPair() {
        viewModelScope.launch {
            awaitReady()
            // Under the route-edit lock: the controller writes the book, and an edit
            // racing it would be saved over it (see [routeEdits]).
            val out = routeEdits.withLock { pairing.connect() } ?: return@launch
            if (out !is com.silencelen.huginn.data.PairOutcome.Paired) return@launch
            useToken(out.token)
            HuginnMessagingService.syncToken(getApplication())
            routeEdits.withLock {
                _routeNote.value = null
                applyBook(settings.routeBook.first())
            }
            _connected.value = null
            routeFailures.ok()
            refreshAll()
        }
    }

    /**
     * The CLAUDE step: what the daemon reports, never a probe of this phone.
     * A daemon that does not answer is a problem for the server, like the rest.
     */
    suspend fun setupClaude(): com.silencelen.huginn.settings.PhoneStepStatus {
        awaitReady()
        return runCatching {
            val st = client.status()
            val acct = runCatching { client.account() }.getOrNull()
            acct?.let { _account.value = it }
            com.silencelen.huginn.settings.PhoneSetupFlow.claudeVerdict(st.claude, acct)
        }.getOrElse { com.silencelen.huginn.settings.PhoneStepStatus.Problem(errText(it)) }
    }

    // -------------------------------------------------- account + usage

    private val _account = MutableStateFlow<Account?>(null)
    val account: StateFlow<Account?> = _account.asStateFlow()

    private val _usage = MutableStateFlow<Usage?>(null)
    val usage: StateFlow<Usage?> = _usage.asStateFlow()

    private val _plan = MutableStateFlow<Plan?>(null)
    val plan: StateFlow<Plan?> = _plan.asStateFlow()

    private var usagePollJob: Job? = null

    fun refreshPlan() {
        viewModelScope.launch {
            runCatching { client.plan() }
                .onSuccess { _plan.value = it }
                .onFailure { /* the settings screen shows its own empty state */ }
        }
    }

    // --------------------------------------------------------------- headroom

    /**
     * The whole headroom picture, polled WHEREVER THE READER IS.
     *
     * Everything else about usage on this client is a destination: the plan and
     * the token tally are fetched only from the Status screen, and `/v1/usage`
     * behind the second one walks every transcript on the host. That gate is
     * right for those and wrong for this one — headroom is the number that
     * decides whether tonight's run finishes, the daemon serves it from a file it
     * already keeps, and a number nobody sees until they go looking for it is the
     * exact failure this wave exists to fix.
     *
     * Null until the first answer, and null forever against a daemon older than
     * 3.0.0, which has no such route. Null draws no pill: a pill at 0 % would
     * claim somebody looked and found plenty.
     */
    private val _headroom = MutableStateFlow<com.silencelen.huginn.data.Headroom?>(null)
    val headroom: StateFlow<com.silencelen.huginn.data.Headroom?> = _headroom.asStateFlow()

    private var headroomJob: Job? = null

    /**
     * The pill's input, preferring the FULL answer over the summary.
     *
     * Both are on the wire and they age differently: `status.headroom` rides a
     * poll that only runs on demand, while `/v1/headroom` is the one this screen
     * keeps current. Folded into one shape by `:ui` so neither client builds a
     * second opinion about the same reading.
     */
    val headroomPill: StateFlow<com.silencelen.huginn.data.StatusHeadroom?> =
        kotlinx.coroutines.flow.combine(_headroom, _status) { h, s ->
            statusHeadroomOf(h) ?: s?.headroom
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * The fill line under the Status destination's icon.
     *
     * A DIFFERENT NUMBER FROM THE PILL and computed from the same two flows: the
     * pill reports the worst window anywhere (usually the Fable week), this
     * reports the live account's 5-hour session window, which is the one that
     * decides whether the next hour of work finishes. `:core` decides which is
     * which; this only hands it both halves.
     */
    val sessionUsage: StateFlow<UsageFill?> =
        kotlinx.coroutines.flow.combine(_headroom, _status) { h, s ->
            SessionUsageFill.of(h, statusHeadroomOf(h) ?: s?.headroom)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Starts the headroom poll. LIFECYCLE-SCOPED by its caller, never a
     * background poll: a backgrounded app that keeps asking is a battery cost for
     * a chip nobody can see, and the notifications — which are what matters while
     * the phone is in a pocket — come from the watch cycle and FCM instead.
     */
    fun startHeadroomPolling() {
        headroomJob?.cancel()
        headroomJob = viewModelScope.launch {
            awaitReady()
            while (isActive) {
                refreshHeadroomOnce()
                // The Claude-settings probe rides the one foreground-wide tick,
                // as it rides the desktop's poll: UNTIL IT ANSWERS. A transient
                // non-404 failure at connect used to leave the answer null for
                // the whole connection — no Settings row, no chat fast option. A
                // 404 is final for the connection (that is the feature probe).
                if (_claudeSettingsAvailable.value == null) landClaudeSettings()
                delay(HEADROOM_POLL_MS)
            }
        }
    }

    fun stopHeadroomPolling() {
        headroomJob?.cancel()
        headroomJob = null
    }

    /**
     * One read.
     *
     * A failure is swallowed rather than toasted: the only expected failure is a
     * 404 from a daemon with no headroom subsystem, and an error message on every
     * screen about a feature that host never had would be permanent noise.
     */
    private suspend fun refreshHeadroomOnce() {
        runCatching { client.headroom() }.onSuccess { _headroom.value = it }
    }

    /** For a screen that has just opened and cannot wait 30 s for the poll. */
    fun refreshHeadroom() {
        viewModelScope.launch { awaitReady(); refreshHeadroomOnce() }
    }

    private val _headroomSaving = MutableStateFlow(false)
    val headroomSaving: StateFlow<Boolean> = _headroomSaving.asStateFlow()

    private val _headroomNote = MutableStateFlow<String?>(null)
    val headroomNote: StateFlow<String?> = _headroomNote.asStateFlow()

    /**
     * Saves the whole settings object as a PATCH body.
     *
     * Whole rather than a diff, deliberately: the route is a PATCH so two open
     * forms cannot clobber each other's UNTOUCHED fields, and this form edits
     * every field it can see. Computing a diff would only add a second place for
     * the two to disagree about what changed.
     */
    fun saveHeadroomSettings(edited: com.silencelen.huginn.data.HeadroomSettings) {
        if (_headroomSaving.value) return
        _headroomSaving.value = true
        _headroomNote.value = null
        viewModelScope.launch {
            awaitReady()
            runCatching { client.setHeadroomSettings(headroomPatch(edited)) }
                .fold(
                    // The daemon's 400 NAMES the rule it refused. Shown as it
                    // came: a form that says "invalid" about a sentence the host
                    // already explained is throwing the answer away.
                    onSuccess = { _headroomNote.value = "saved" },
                    onFailure = { _headroomNote.value = errText(it) },
                )
            refreshHeadroomOnce()
            _headroomSaving.value = false
        }
    }

    /** Per-session auto-resume, straight onto the session's meta record. */
    fun setSessionAutoResume(name: String, value: Boolean?) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.setSessionAutoResume(name, value) }
                .onSuccess { refreshSessions(); refreshHeadroomOnce() }
                .onFailure { _toast.value = errText(it) }
        }
    }

    private val _savedAccounts = MutableStateFlow<List<SavedAccount>>(emptyList())
    val savedAccounts: StateFlow<List<SavedAccount>> = _savedAccounts.asStateFlow()

    private val _switching = MutableStateFlow(false)
    val switching: StateFlow<Boolean> = _switching.asStateFlow()

    /** @param withPlan also read each saved account's headroom (a call per account). */
    fun refreshSavedAccounts(withPlan: Boolean = true) {
        viewModelScope.launch {
            runCatching { client.savedAccounts(withPlan) }
                .onSuccess { _savedAccounts.value = it }
                .onFailure { /* settings shows its own empty state */ }
        }
    }

    fun activateAccount(slug: String) {
        if (_switching.value) return
        _switching.value = true
        viewModelScope.launch {
            runCatching { client.activateAccount(slug) }
                .onSuccess {
                    _account.value = it
                    _plan.value = null
                    refreshPlan()
                    refreshSavedAccounts()
                    _toast.value = AccountNotes.switched(it.email)
                }
                .onFailure { _toast.value = errText(it) }
            _switching.value = false
        }
    }

    /**
     * Refreshes ONE saved profile's token in the background, now.
     *
     * A token that has expired but whose refresh token has not is one request
     * away from working, and until now the only way to find that out was to press
     * Use and read the failure. The daemon answers with a STATUS WORD rather than
     * a boolean — `invalid_grant` means only a re-login helps, `lock_busy` means
     * try again in a moment, a transport word means the network — so it is shown
     * verbatim, because a bare "failed" said the same thing to all three.
     */
    fun refreshSavedAccount(slug: String) {
        if (_switching.value) return
        _switching.value = true
        viewModelScope.launch {
            awaitReady()
            runCatching { client.refreshAccount(slug) }
                .fold(
                    onSuccess = { word -> _toast.value = "$slug: $word" },
                    onFailure = { _toast.value = errText(it) },
                )
            refreshSavedAccounts()
            _switching.value = false
        }
    }

    fun forgetAccount(slug: String) {
        viewModelScope.launch {
            runCatching { client.forgetAccount(slug) }
                .onSuccess { refreshSavedAccounts() }
                .onFailure { _toast.value = errText(it) }
        }
    }

    fun refreshAccount() {
        viewModelScope.launch {
            runCatching { client.account() }
                .onSuccess { _account.value = it; refreshSavedAccounts() }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Usage is computed by walking every transcript on the host and takes ~30 s,
     * so the server serves a cache and recomputes in the background. Poll while
     * it is refreshing so the number appears when it is ready.
     */
    fun refreshUsage() {
        usagePollJob?.cancel()
        usagePollJob = viewModelScope.launch {
            repeat(30) {
                val r = runCatching { client.usage() }.getOrNull()
                if (r != null) _usage.value = r
                if (r != null && !r.refreshing) return@launch
                delay(4000)
            }
        }
    }

    fun stopUsagePolling() {
        usagePollJob?.cancel()
        usagePollJob = null
    }

    /** Non-null while a sign-in is being run from inside the app. */
    private val _login = MutableStateFlow<LoginState?>(null)
    val login: StateFlow<LoginState?> = _login.asStateFlow()

    private val _loginBusy = MutableStateFlow(false)
    val loginBusy: StateFlow<Boolean> = _loginBusy.asStateFlow()

    fun dismissLogin() {
        _login.value = null
        _loginBusy.value = false
    }

    /**
     * Hands the pasted code to the waiting sign-in. Kept in the app because
     * sending somebody into a terminal to paste a code is not a flow, it is an
     * apology for not having one.
     */
    fun submitLoginCode(code: String) {
        if (_loginBusy.value) return
        _loginBusy.value = true
        viewModelScope.launch {
            runCatching { client.submitLoginCode(code.trim()) }
                .onSuccess { st ->
                    _login.value = st
                    if (st.done) {
                        refreshAccount()
                        refreshSavedAccounts()
                        // A duplicate or a mismatch is the whole point of asking, so
                        // the dialog stays up to say what happened. Only a clean
                        // result closes it.
                        if (!st.duplicate && !st.mismatch) {
                            _toast.value = "Signed in as ${st.email ?: "the new account"}"
                            _login.value = null
                        }
                    }
                }
                .onFailure { _toast.value = errText(it) }
            _loginBusy.value = false
        }
    }

    fun refreshLoginState() {
        viewModelScope.launch {
            runCatching { client.loginState() }.onSuccess { if (it.running) _login.value = it }
        }
    }

    /**
     * Opens an interactive `claude auth login` in a session and hands back both
     * the session (so the Screen tab can take the pasted code) and the sign-in
     * URL, which the pane hard-wraps and a phone cannot copy.
     */
    /**
     * Starts sign-in and stays in the app: the URL goes to the browser, and the
     * code comes back into a field here rather than into a tmux pane.
     */
    /** Opens the "which account?" step; nothing happens on the host yet. */
    fun beginAddAccount() {
        _login.value = LoginState(running = false, message = null)
    }

    fun startLogin(email: String?) {
        if (_loginBusy.value) return
        _loginBusy.value = true
        _login.value = LoginState(running = true, intendedEmail = email, message = "Starting sign-in…")
        viewModelScope.launch {
            runCatching { client.startLogin(email) }
                .onSuccess {
                    // The URL is NOT opened here: the dialog offers it as a button,
                    // http(s) only, and the owner taps it. See SignInDialog.
                    _login.value = LoginState(
                        running = true, awaitingCode = true, url = it.url,
                        intendedEmail = email,
                        message = "Paste the code from your browser",
                    )
                    refreshSessions()
                }
                .onFailure { _toast.value = errText(it); _login.value = null }
            _loginBusy.value = false
        }
    }

    // ------------------------------------------------- the shared editors' IO
    //
    // `AccountsEditor` is `:ui`'s and reaches the daemon through its own small
    // interface; these are the phone's side of it. SUSPEND AND THROWING, on
    // purpose: the editor's whole value is that it reads the daemon's own
    // refusal — a duplicate, a mismatch, a 409 naming the expired login — and a
    // forwarder that swallowed the exception into a toast would leave it with a
    // blank where the sentence should be.
    //
    // They still go through the view model rather than handing the editor a
    // client, so a switch made in the editor invalidates the caches every other
    // switch does and the rest of the app hears about it.

    suspend fun fetchAccount(): Account =
        client.account().also { _account.value = it }

    /** withPlan: the weekly figure is what says which login to switch TO. */
    suspend fun fetchSavedAccounts(): List<SavedAccount> =
        client.savedAccountsNow(System.currentTimeMillis()).also { _savedAccounts.value = it }

    suspend fun fetchAutoswitch(): Autoswitch =
        client.autoswitch().also { _autoswitch.value = it }

    /** Answers a STATUS WORD, not a boolean — `invalid_grant`, `lock_busy`, … */
    suspend fun refreshAccountToken(slug: String): String =
        client.refreshAccount(slug).also { runCatching { fetchSavedAccounts() } }

    suspend fun activateAccountNow(slug: String) {
        _account.value = client.activateAccount(slug)
        // The plan figure belongs to the account that just stopped serving.
        _plan.value = null
        refreshPlan()
        runCatching { fetchSavedAccounts() }
    }

    suspend fun forgetAccountNow(slug: String) {
        client.forgetAccount(slug)
        runCatching { fetchSavedAccounts() }
    }

    /** The URL goes to the editor, which opens it; this app never pastes it. */
    suspend fun startLoginNow(email: String?): LoginSession = client.startLogin(email)

    suspend fun submitLoginCodeNow(code: String): LoginState =
        client.submitLoginCode(code.trim()).also { st ->
            if (st.done) {
                runCatching { fetchAccount() }
                runCatching { fetchSavedAccounts() }
            }
        }

    // -------------------------------------------------------- quick actions

    private val _quickActionsSaving = MutableStateFlow(false)
    val quickActionsSaving: StateFlow<Boolean> = _quickActionsSaving.asStateFlow()

    /** The daemon's own words about the last save. Null until there has been one. */
    private val _quickActionsNote = MutableStateFlow<String?>(null)
    val quickActionsNote: StateFlow<String?> = _quickActionsNote.asStateFlow()

    /**
     * Saves the composer templates the host owns.
     *
     * ⚠ THE REFUSALS ARE THE DAEMON'S. `{selection}` exactly once, never in the
     * quote lead-in, 400 characters each, and a `rev` guard that 409s a stale
     * copy rather than silently taking the older text. None of those rules are
     * re-implemented here: a second copy would eventually disagree with the one
     * that decides, and then the app would refuse something the host accepts.
     * What comes back is written straight into `status` so every composer on
     * this phone stages the new wording immediately.
     */
    fun setQuickActions(edited: com.silencelen.huginn.data.QuickActions) {
        if (_quickActionsSaving.value) return
        _quickActionsSaving.value = true
        _quickActionsNote.value = null
        viewModelScope.launch {
            runCatching { saveQuickActions(client, edited) }
                .onSuccess { saved ->
                    _status.value = _status.value?.copy(quickActions = saved)
                    _quickActionsNote.value = "Saved."
                }
                .onFailure { _quickActionsNote.value = errText(it) }
            _quickActionsSaving.value = false
        }
    }

    fun logout() {
        viewModelScope.launch {
            runCatching { client.logout() }
                .onSuccess {
                    _account.value = it
                    _toast.value = "Signed out. What needs Claude on the server does not work until somebody signs in again."
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    // ------------------------------------------------------------- data

    fun refreshAll() {
        viewModelScope.launch {
            awaitReady()
            _loading.value = true
            // ⚠ THE LIST IS ASKED FOR FIRST AND BESIDE STATUS, NOT BEHIND IT.
            // This was one serial chain, and on a cold daemon `status` took
            // 600 ms, so the list the screen waits for started that late. The
            // steps now run side by side, at most COLD_REFRESH_LIMIT at once
            // (OkHttp allows five per host), the list first. Each step keeps
            // its own failure rule exactly as it had in the chain, and none
            // reads a value another step sets: the route witness comes from
            // `status` alone, the open project's row follows the projects
            // inside one step. `_loading` ends when every step has.
            com.silencelen.huginn.data.runBounded(com.silencelen.huginn.data.COLD_REFRESH_LIMIT, listOf(
            { runCatching { fetchSessions() }.onSuccess { landSessions(it) }.onFailure { lists.failed(ListStandings.SESSIONS, it) } },
            {
            runCatching { client.status() }
                .onSuccess {
                    _status.value = it; _statusError.value = null; _connected.value = true
                    reportRoutesOnce()
                    routeFailures.ok()
                    // ⚠ ORDINARY TRAFFIC IS A WITNESS AND NOTHING ELSE WAS ONE.
                    // Only `RouteResolver.resolve()` ever wrote the health map, so
                    // a route this app had been talking to all day still read
                    // "never reached" on the Settings list until somebody pressed
                    // Find live route. `touch` records it as `lastSeenAt`, which
                    // the rows read and the hysteresis deliberately does not.
                    noteRouteReached()
                }
                .onFailure {
                    _statusError.value = errText(it)
                    if (it is HuginnClient.HuginnException && it.code == 401) _connected.value = false
                    // ⚠ ONLY A NETWORK FAILURE COUNTS. A daemon that answered and
                    // said 401 is proof the route works; looking for another one
                    // would be answering a token problem with a network search.
                    else if (it !is HuginnClient.HuginnException && routeFailures.fail()) {
                        resolveRoute(silent = true)
                    }
                }
            },
            { runCatching { client.chats() }.onSuccess { landChats(it) }.onFailure { lists.failed(ListStandings.CHATS, it) } },
            // Silent on failure like the two above: a daemon too old to know about
            // Rounds 404s here, and that must leave the rest of the screen working
            // rather than raising an error about a feature the user never asked for.
            { fetchRounds() },
            { fetchDevices() },
            // The scratchpad probe rides the app-wide refresh: it is the one place
            // that runs once per connection, which is exactly the cadence feature
            // detection wants. A 404 here turns every scratchpad control off.
            {
            runCatching { client.scratchpads() }
                .onSuccess { landPads(it) }
                .onFailure { if (it is HuginnClient.HuginnException && it.code == 404) _scratchpadsAvailable.value = false }
            },
            // The archive probe rides the same once-per-connection refresh, which
            // is exactly the cadence feature detection wants. Silent on every
            // other failure, like rounds and pages beside it: a status bar that
            // permanently reports a missing feature as a fault is a status bar
            // people stop reading.
            { landArchives() },
            // The projects and apps probes ride the same once-per-connection
            // refresh, for the reason the two above do: it is the one place that
            // runs once per connection, which is exactly the cadence feature
            // detection wants. A 404 at either turns every way in off.
            {
            landProjects()
            // ...and the project page's own row, when one is open: Refresh there
            // has to bring up a roster change that arrived after it opened.
            dashboardId?.let { landOpenProject(it) }
            },
            { landApps() },
            // The Claude-settings probe rides the same once-per-connection refresh
            // (appd 3.14.0); a 404 turns the one row and the chats' fast option off.
            { landClaudeSettings() },
            ))
            _loading.value = false
        }
    }

    private var sessionsPollJob: Job? = null

    /**
     * One `GET /v1/sessions` on the wire at a time, shared by everything that asks
     * for the list ([InFlight][com.silencelen.huginn.data.InFlight]). Coming back
     * from a session ran the screen's refresh and the list's poll starting up,
     * and a cold start the app-wide refresh and the poll: two copies of the
     * daemon's second-dearest read at once, with whatever was opened next queued
     * behind both. Each caller still lands the rows and reports a failure its own
     * way. [fresh]: not one that is on its way already, which can be from before
     * what this caller knows of.
     */
    private val sessionsInFlight = com.silencelen.huginn.data.InFlight<List<Session>>(viewModelScope)

    private suspend fun fetchSessions(fresh: Boolean = false): List<Session> {
        if (fresh) sessionsInFlight.settles()
        return sessionsInFlight.get { client.sessions(preview = true) }
    }

    /** Keeps the sessions list live while it is on screen. */
    fun startSessionsPolling() {
        sessionsPollJob?.cancel()
        sessionsPollJob = viewModelScope.launch {
            // The poller starts the instant the sessions screen composes, which on
            // a cold start is before credentials have loaded — its first tick was
            // the one remaining 401.
            awaitReady()
            var tick = 0
            while (isActive) {
                runCatching { fetchSessions() }.onSuccess { landSessions(it) }.onFailure { lists.failed(ListStandings.SESSIONS, it) }
                // ⚠ THE TWO LISTS MOVE TOGETHER AND MUST BE REFRESHED TOGETHER. A
                // graceful archive leaves the session on screen for as long as its
                // turn runs and then moves it — so a Sessions poll that did not
                // also fetch the archive would show the row vanish with nothing
                // appearing anywhere. Every fourth tick, not every one: an
                // archive changes when somebody presses something, and this list
                // is 64 rows of JSON rather than two.
                if (tick % 4 == 0) landArchives()
                tick++
                delay(5000)
            }
        }
    }

    fun stopSessionsPolling() {
        sessionsPollJob?.cancel()
        sessionsPollJob = null
    }

    /**
     * Every path that replaces the sessions list goes through here.
     *
     * ⚠⚠ P-19. A CANCELLED AUTO-END IS INVISIBLE ON THE WIRE. `lib/softend.js`
     * abandons the auto-end when the session asks a question and the daemon just
     * deletes the pending record — so all `/v1/sessions` reports is `softEnding`
     * going false, which is also what a wrap-up that WORKED looks like. The
     * difference is whether the session is still there and asking; `WrapUpWatch`
     * owns that rule and is asserted in :core. It needs the previous reading,
     * which is why every writer funnels through one function.
     */
    private fun landSessions(rows: List<com.silencelen.huginn.data.Session>) {
        val cancelled = WrapUpWatch.cancelled(windingDown, rows)
        windingDown = WrapUpWatch.winding(rows)
        _sessions.value = rows
        lists.came(ListStandings.SESSIONS)
        queuedDrafts.follow(rows.associate { it.name to it.createdAt })
        if (cancelled.isEmpty()) return
        _wrapUpNotices.value = _wrapUpNotices.value + cancelled.associateWith { name -> WrapUpWatch.notice(rows.firstOrNull { it.name == name }) }
    }

    /** Which sessions were winding down at the last reading. See [landSessions]. */
    private var windingDown: Set<String> = emptySet()

    private val _wrapUpNotices = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * "Wrap-up held — it asked a question" per session (P-19). Empty almost
     * always; cleared by the reader, and by a fresh wrap-up on that session.
     */
    val wrapUpNotices: StateFlow<Map<String, String>> = _wrapUpNotices.asStateFlow()

    fun dismissWrapUpNotice(name: String) {
        if (name !in _wrapUpNotices.value) return
        _wrapUpNotices.value = _wrapUpNotices.value - name
    }

    fun refreshSessions() {
        viewModelScope.launch {
            awaitReady()
            runCatching { fetchSessions() }
                .onSuccess { landSessions(it) }
                .onFailure { lists.failed(ListStandings.SESSIONS, it); _toast.value = errText(it) }
        }
    }

    fun refreshChats() {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.chats() }
                .onSuccess { landChats(it) }
                .onFailure { lists.failed(ListStandings.CHATS, it); _toast.value = errText(it) }
        }
    }

    // ------------------------------------------------------------ rounds

    fun refreshRounds() {
        viewModelScope.launch {
            awaitReady()
            fetchRounds()
        }
    }

    private suspend fun fetchRounds() {
        runCatching { client.rounds() }.onSuccess { _rounds.value = it; lists.came(ListStandings.ROUNDS) }
            .onFailure { lists.failed(ListStandings.ROUNDS, it, absent = true) }
    }

    private var roundsPollJob: Job? = null

    /**
     * Polls only while the Rounds tab is on screen, the same shape as the sessions
     * poller — the app-wide refresh runs on resume, which meant tapping Run now
     * left the row showing last week's verdict until you pulled to refresh.
     *
     * Ten seconds, not five: a Round changes at human speed and the row's own
     * times are rounded to minutes, so anything faster redraws identical text.
     */
    fun startRoundsPolling() {
        roundsPollJob?.cancel()
        roundsPollJob = viewModelScope.launch {
            awaitReady()
            while (isActive) {
                fetchRounds()
                delay(10_000)
            }
        }
    }

    fun stopRoundsPolling() {
        roundsPollJob?.cancel()
        roundsPollJob = null
    }

    // -------------------------------------------------- the session overview

    /** Two maps at most, this one and the last: a phone has little room for what nobody looks at. */
    private val sessionMap = SessionMap(MapShelf(most = 2), nowMs = { System.currentTimeMillis() })
    val overview: StateFlow<SessionOverview?> = sessionMap.overview
    val sessionGraph: StateFlow<SessionGraph?> = sessionMap.graph
    val mapLayout: StateFlow<GraphLayout.Result> = sessionMap.layout

    /** Whether those numbers are current, and why there are none ([SessionMap]). */
    val mapStanding: StateFlow<MapStanding> = sessionMap.standing
    val mapOlder: StateFlow<Boolean> = sessionMap.older

    /**
     * The goals and notes beside a run, and their autosave. APP-SCOPED for the
     * same reason [padSaver] is: the flush that matters happens as the tab is torn
     * down, and a scope owned by that tab is cancelled at exactly that moment.
     */
    val metaSaver = SessionMetaSaver(viewModelScope, { name, goals, notes ->
        client.saveSessionMeta(name, goals, notes)
    })

    private val overviewAsks = OverviewAsks(sessionMap, metaSaver, ::savesData)
    private var overviewJob: Job? = null
    /** Which session [overview] and [sessionGraph] describe. */
    private val overviewFor: String? get() = sessionMap.name
    /** Whether the Overview TAB is on screen. Drives the cadence, not the loop's life. */
    private val overviewOnTab = MutableStateFlow(false)


    /**
     * Runs for as long as the SESSION is open and the app is started — not only
     * while its Overview tab is up (owner, 10-01; see [OverviewCadence]). Behind
     * the other tabs it keeps the map current with the cheap cursor poll; arriving
     * on the tab refreshes at once and polls faster. What is already here for this
     * session is never blanked to do it.
     */
    fun startOverviewPolling(name: String) {
        overviewJob?.cancel()
        // The same name can be another conversation by now: ended and begun anew, or cleared.
        val conversation = _sessions.value.firstOrNull { it.name == name }?.let { it.claudeSessionId.orEmpty() }
        if (!OverviewCadence.keepCache(overviewFor, name) || !sessionMap.holds(conversation)) sessionMap.open(name, conversation)
        // Back in the app after hours: what is on the screen is from then, until the first answer.
        sessionMap.look()
        overviewAsks.openMeta(name)
        overviewJob = viewModelScope.launch {
            awaitReady()
            // Whether this open's first fetch behind another tab has waited its turn.
            var opened = false
            // collectLatest: a change of tab cancels the wait in progress, so
            // arriving on Overview is a refresh NOW, not at the end of 30 s.
            overviewOnTab.collectLatest { onTab ->
                if (onTab) sessionMap.look()
                // ⚠ Behind another tab the map waits until OPENING IS DONE (12-05):
                // the conversation's first page on screen and the open's own first
                // loads answered (SessionLoads), then a settle. The header and the
                // map are a whole-transcript walk on the host, and they used to be
                // answered beside the open. Once per open. On its own tab the map
                // IS what is on screen, so it does not wait.
                if (!onTab && !opened) {
                    sessionLoads.awaitOpened(name)
                    delay(OverviewCadence.SETTLE_MS)
                    opened = true
                }
                var first = true
                while (isActive) {
                    overviewAsks.pass(name, onTab, first, header = { client.sessionOverview(name) }, graph = { client.sessionGraph(name, it) })
                    first = false
                    delay(OverviewCadence.intervalMs(onTab))
                }
            }
        }
    }

    /** The Overview tab came on screen ([shown]) or went away. */
    fun overviewTabShown(shown: Boolean) {
        overviewOnTab.value = shown
        // The tab is gone; the sentence that was still in the air is not.
        if (!shown) metaSaver.flush()
    }

    /**
     * The session screen drew [name]'s conversation's first answer: the map's wait
     * behind the other tabs may end ([SessionLoads.drawn]).
     */
    fun conversationDrawn(name: String) = sessionLoads.drawn(name)

    fun stopOverviewPolling() {
        overviewJob?.cancel()
        overviewJob = null
        metaSaver.flush()
    }

    /** The person has Android save mobile data, and has not made an exception for this app. */
    private fun savesData(): Boolean = runCatching {
        val net = getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java)
        net.isActiveNetworkMetered && net.restrictBackgroundStatus == android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
    }.getOrDefault(false)

    // ------------------------------------------------------- scratchpads

    private val _scratchpads = MutableStateFlow<List<Scratchpad>>(emptyList())
    val scratchpads: StateFlow<List<Scratchpad>> = _scratchpads.asStateFlow()

    /**
     * Whether this daemon HAS scratchpads. Null until the first probe answers.
     *
     * A 404 hides every scratchpad control — the top-bar icon, the composer chip,
     * the destinations. FEATURE DETECTION rather than version parsing, and the
     * distinction is the point: a version string is a claim about what a build
     * contains, while a 404 is the route itself answering. Same silent-404 shape
     * as refreshRounds, which is the house precedent.
     */
    private val _scratchpadsAvailable = MutableStateFlow<Boolean?>(null)
    val scratchpadsAvailable: StateFlow<Boolean?> = _scratchpadsAvailable.asStateFlow()

    private val _padAnswers = MutableStateFlow(0)
    /** Counts the times the server has said which pages there are. The same ones again are an answer too, and change nothing else. */
    val padAnswers: StateFlow<Int> = _padAnswers.asStateFlow()

    /**
     * The open page and its autosave. APP-SCOPED, like the draft book and for the
     * same reason: the flush that matters happens as the editor is torn down, and
     * a scope owned by that editor is cancelled at the exact moment it has work.
     */
    val padSaver = ScratchpadSaver(viewModelScope, { id, rev, name, content ->
        client.saveScratchpad(id, rev, name = name, content = content)
    })

    /**
     * Which page each composer will attach, by [ScratchpadRules] key.
     *
     * In memory only. A reference is a decision about the message being written
     * right now, and one restored from disk days later would silently put a page
     * into the next thing typed.
     */
    private val _padRefs = MutableStateFlow<Map<String, String>>(emptyMap())
    val padRefs: StateFlow<Map<String, String>> = _padRefs.asStateFlow()

    fun setPadRef(key: String, id: String?) {
        _padRefs.value = _padRefs.value.toMutableMap().apply {
            if (id == null) remove(key) else put(key, id)
        }
    }

    /** The reference a send should carry, dropped if it names a page since deleted. */
    private fun padRefFor(key: String): String? =
        _padRefs.value[key]?.takeIf { id -> _scratchpads.value.any { it.id == id } }

    /** The same, taken at the press: the one that is chosen after it is for the next message. */
    private fun takePadRef(key: String): String? = padRefFor(key).also { setPadRef(key, null) }

    /** A message did not go, and its page is in the box again with it, unless there is a newer one. */
    private fun restorePadRef(key: String, id: String?) { if (id != null && padRefFor(key) == null) setPadRef(key, id) }

    fun refreshScratchpads() {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.scratchpads() }
                .onSuccess { landPads(it) }
                .onFailure { if (it is HuginnClient.HuginnException && it.code == 404) _scratchpadsAvailable.value = false }
        }
    }

    /**
     * Ordered HERE, once, for every surface that lists pages — the list, the
     * switcher, the composer chip. See ScratchpadRules.ordered for why it is not
     * the order the daemon happens to send.
     */
    private fun landPads(pads: List<Scratchpad>) {
        _scratchpads.value = ScratchpadRules.ordered(pads)
        _scratchpadsAvailable.value = true
        _padAnswers.value++
    }

    private var padsPollJob: Job? = null

    /**
     * Which surfaces are watching the pages list.
     *
     * ⚠ A SET, not a boolean, because two of them share the poll on a wide
     * screen: the list and the editor sit side by side, and closing the editor
     * used to stop the poll the LIST was still reading from — after which it sat
     * frozen with nothing on screen looking wrong. See [Watchers].
     */
    private val padWatchers = Watchers()

    /**
     * Live only while a scratchpad surface is on screen. Ten seconds, like Rounds:
     * a page changes at human speed, and the row's own line is rounded to minutes.
     *
     * @param surface which one is asking — "list" or "editor". Balanced by
     *   [stopScratchpadsPolling] with the same name.
     */
    fun startScratchpadsPolling(surface: String = "list") {
        // The job is checked as well as the count: a loop that ended on its own
        // (a throw out of awaitReady) would otherwise stay dead for as long as
        // anybody was still nominally watching it.
        if (!padWatchers.enter(surface) && padsPollJob?.isActive == true) return
        padsPollJob?.cancel()
        padsPollJob = viewModelScope.launch {
            awaitReady()
            while (isActive) {
                runCatching { client.scratchpads() }
                    .onSuccess { landPads(it) }
                    .onFailure { if (it is HuginnClient.HuginnException && it.code == 404) _scratchpadsAvailable.value = false }
                delay(10_000)
            }
        }
    }

    fun stopScratchpadsPolling(surface: String = "list") {
        if (!padWatchers.leave(surface)) return
        padsPollJob?.cancel()
        padsPollJob = null
    }

    /**
     * Fetches a page's TEXT and opens it. The list is polled; content is not —
     * a poll that replaced the text under a cursor would be an editor that types
     * back at you.
     */
    fun openScratchpad(id: String) {
        viewModelScope.launch {
            awaitReady()
            // Captured BEFORE the fetch: what comes back is the page as the daemon
            // read it, and a write of ours can land in between. See the saver's
            // invariant 1 — capturing after would prove nothing.
            val at = padSaver.generation()
            runCatching { client.scratchpad(id) }
                .onSuccess { padSaver.open(it, at) }
                .onFailure { _toast.value = errText(it) }
        }
    }

    fun closeScratchpad() = padSaver.close()

    fun createScratchpad(name: String, onCreated: (String) -> Unit = {}) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.createScratchpad(name) }
                .onSuccess { made ->
                    landPads(_scratchpads.value + made)
                    refreshScratchpads()
                    padSaver.open(made)
                    onCreated(made.id)
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * THROUGH THE SAVER, not straight at the wire. A rename and an autosave PATCH
     * the same row with the same rev, so a rename fired while a save was in the
     * air made one of them lose: the save losing put the server's older text back
     * over live typing, the rename losing simply did not happen. The saver's chain
     * makes them a queue.
     */
    fun renameScratchpad(id: String, name: String) {
        viewModelScope.launch {
            awaitReady()
            val rev = padSaver.pad.value?.takeIf { it.id == id }?.rev
                ?: _scratchpads.value.firstOrNull { it.id == id }?.rev ?: return@launch
            padSaver.rename(id, name, rev)
                .onSuccess { refreshScratchpads() }
                .onFailure { if (it !is CancellationException) _toast.value = errText(it) }
        }
    }

    fun deleteScratchpad(id: String) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.deleteScratchpad(id) }
                .onSuccess {
                    // forget(), not close(): a pending write for a page that has
                    // just been deleted would recreate it out of a timer.
                    if (padSaver.pad.value?.id == id) padSaver.forget()
                    _padRefs.value = _padRefs.value.filterValues { it != id }
                    refreshScratchpads()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Stages a page's text into a target's composer: APPENDED, never sent.
     *
     * The share contract, and the same rule as [stageShareInChat] — a half-typed
     * draft outranks anything arriving into it, and nothing is sent on the
     * person's behalf.
     */
    fun stagePadInChat(id: String, text: String) = appendToDraft(chatDraftKey(id), text)

    fun stagePadInSession(name: String, text: String) = appendToDraft(sessionDraftKey(name), text)

    // ----------------------------------------------------- projects & apps

    private val _projects = MutableStateFlow<List<ProjectRow>>(emptyList())
    val projects: StateFlow<List<ProjectRow>> = _projects.asStateFlow()

    /**
     * Whether this daemon HAS projects. Null until the first probe answers.
     *
     * FEATURE DETECTION rather than version parsing — the scratchpads precedent,
     * and `HuginnClient.projects()` already turns the 404 into a null rather than
     * a throw. False hides EVERY way in at once: see [projectEntries].
     */
    private val _projectsAvailable = MutableStateFlow<Boolean?>(null)
    val projectsAvailable: StateFlow<Boolean?> = _projectsAvailable.asStateFlow()

    private val _projectAnswers = MutableStateFlow(0)
    /** The same for the projects. See [padAnswers]. */
    val projectAnswers: StateFlow<Int> = _projectAnswers.asStateFlow()
    /** Where the daemon makes a project's folder when none is named; null on an older daemon. */
    private val _projectsDir = MutableStateFlow<String?>(null)
    val projectsDir: StateFlow<String?> = _projectsDir.asStateFlow()

    /**
     * Each project's live members, by project id.
     *
     * ⚠ THE LIST ROUTE DOES NOT CARRY MEMBERS, AND THAT IS NOT AN OMISSION. A row
     * carries the daemon's own rolled-up counts; who those members ARE comes from
     * the per-project GET, one request each. So this map fills in lazily — when a
     * disclosure opens, and for whichever project the sessions list is grouping —
     * and a missing entry means "not fetched", which the tree draws as
     * `PROJECT_MEMBERS_LOADING` rather than as an empty cluster.
     */
    private val _projectMembers = MutableStateFlow<Map<String, List<ProjectLive>>>(emptyMap())
    val projectMembers: StateFlow<Map<String, List<ProjectLive>>> = _projectMembers.asStateFlow()

    private val _projectDetail = MutableStateFlow<ProjectDetail?>(null)
    val projectDetail: StateFlow<ProjectDetail?> = _projectDetail.asStateFlow()

    /**
     * The rollup the dashboard screen draws: the open project's, from [dashboards].
     * Null only for a project that has never answered — a walk back into one
     * draws what it last said at once, and the refetch replaces it when it lands.
     * It used to be nulled on every open and the screen read "Nothing to show
     * yet." until the next five-second tick (owner, 2026-11-01).
     */
    private val _projectDashboard = MutableStateFlow<ProjectDashboard?>(null)
    val projectDashboard: StateFlow<ProjectDashboard?> = _projectDashboard.asStateFlow()

    /**
     * The last rollup each project answered with — see [DashboardBook] — shelved
     * under the app's cache directory ([com.silencelen.huginn.ui.FileDashboardShelf],
     * the same files the desktop keeps), so the first open after a process
     * death draws what the project last said, with its own "as of", instead of
     * "Nothing to show yet." until the daemon's first rollup lands.
     *
     * The shelf is read ONCE, on the book's first use, under its lock. That
     * first use is warmed on IO below rather than left to the page's first
     * `held()` on the main thread: a page opened before the warm-up finishes
     * waits on the lock for the few small files, not for the network.
     */
    private val dashboards = DashboardBook(
        com.silencelen.huginn.ui.FileDashboardShelf(java.io.File(getApplication<Application>().cacheDir, "dashboards")),
    ).also { book -> viewModelScope.launch(Dispatchers.IO) { book.held(null) } }

    /** The project the dashboard screen is showing, by id; what the list tick also fetches members for. */
    private var dashboardId: String? = null

    /**
     * The project rows folded open in the list. Held HERE, not in the screen,
     * because the list poll re-fetches the members of every open one each tick
     * ([refreshProjectMembers]): the rows' counts and the member rows under them
     * used to be read at different moments — members once, on open; counts every
     * ten seconds — and disagreed (owner, 2026-11-01).
     */
    private val _projectsExpanded = MutableStateFlow<Set<String>>(emptySet())
    val projectsExpanded: StateFlow<Set<String>> = _projectsExpanded.asStateFlow()

    /** Fold a row open or shut; opening fetches its members at once. */
    fun toggleProject(id: String) {
        val open = _projectsExpanded.value
        val opening = id !in open
        _projectsExpanded.value = if (opening) open + id else open - id
        if (opening) fetchProjectMembers(id)
    }

    /**
     * The daemon's last refusal about a project, VERBATIM.
     *
     * ⚠ NOT A TOAST. The three that matter — a working directory Claude Code has
     * not been trusted in, a slug already taken, and the headroom arbiter's STOP
     * sentinel — are each a sentence whose whole value is the fix it names, and a
     * toast takes it away after four seconds from a person who is mid-form. It
     * lands under the sheet's fields and on the manifest card instead, with
     * everything typed still in place.
     */
    private val _projectRefusal = MutableStateFlow<String?>(null)
    val projectRefusal: StateFlow<String?> = _projectRefusal.asStateFlow()
    fun clearProjectRefusal() { _projectRefusal.value = null }

    /** A create or a spawn is in the air, so the control cannot be pressed twice. */
    private val _projectBusy = MutableStateFlow(false)
    val projectBusy: StateFlow<Boolean> = _projectBusy.asStateFlow()

    private val _apps = MutableStateFlow(AppList())
    val apps: StateFlow<AppList> = _apps.asStateFlow()

    /**
     * Whether this daemon HAS apps. Same probe contract as projects — and the
     * client asks BOTH names before answering false, because a daemon older than
     * the 3.6 rename only serves `/v1/consoles`.
     */
    private val _appsAvailable = MutableStateFlow<Boolean?>(null)
    val appsAvailable: StateFlow<Boolean?> = _appsAvailable.asStateFlow()

    /**
     * The daemon's answer to the last add, or null.
     *
     * ⚠⚠ IT HOLDS A REFUSAL, NOT JUST A SUCCESS (decision 54). A 422 says the app
     * is not reachable from this phone's addresses yet and carries the lines that
     * would fix it; the screen keeps its form open on it. A toast would have
     * dropped both the lines and the typed address.
     */
    private val _appAdd = MutableStateFlow<AppCreate?>(null)
    val appAdd: StateFlow<AppCreate?> = _appAdd.asStateFlow()

    fun clearAppAdd() { _appAdd.value = null }

    /**
     * The project list and the apps registry, fetched once per connection.
     *
     * Both are the FEATURE PROBE, which is why they ride the app-wide refresh: it
     * is the one thing that runs once per connection, which is exactly the cadence
     * feature detection wants.
     */
    private suspend fun landProjects() {
        runCatching { client.projects() }
            .onSuccess { list ->
                if (list == null) { _projectsAvailable.value = false; return@onSuccess }
                _projectsAvailable.value = true
                _projects.value = ProjectRules.orderedProjects(list.projects)
                _projectAnswers.value++
                _projectsDir.value = list.dir
                // Membership for projects that are GONE goes with them: a map that
                // kept them would group a session under a heading the tree no
                // longer draws.
                val live = list.projects.map { it.id }.toSet()
                _projectMembers.value = _projectMembers.value.filterKeys { it in live }
                _projectsExpanded.value = _projectsExpanded.value.filterTo(mutableSetOf()) { it in live }
                // The book takes its shelf with it: a project that is gone must
                // not come back as a shelved page in the next process.
                dashboards.retain(live)
            }
    }

    /**
     * The members of the projects folded open, plus the one whose dashboard is
     * on screen — the desktop's `refreshProjectMembers`, same set
     * ([ProjectRules.membersWanted]). One GET each, every list tick, so the
     * member rows move with the counts over them.
     */
    private suspend fun refreshProjectMembers() {
        val wanted = ProjectRules.membersWanted(_projectsExpanded.value, dashboardId)
        if (wanted.isEmpty()) return
        val fetched = mutableMapOf<String, List<ProjectLive>>()
        for (id in wanted) {
            runCatching { client.project(id) }.onSuccess { d ->
                fetched[id] = d.live
                if (_projectDetail.value?.project?.id == id) _projectDetail.value = d
            }
        }
        // MERGED, not replaced: a project whose fetch failed this pass keeps the
        // membership it had rather than collapsing to "not loaded yet".
        if (fetched.isNotEmpty()) _projectMembers.value = _projectMembers.value + fetched
    }

    private suspend fun landApps() {
        runCatching { client.apps() }
            .onSuccess { list ->
                if (list == null) { _appsAvailable.value = false; return@onSuccess }
                _appsAvailable.value = true
                _apps.value = list
            }
    }

    fun refreshProjects() {
        viewModelScope.launch { awaitReady(); landProjects() }
    }

    fun refreshApps() {
        viewModelScope.launch { awaitReady(); landApps() }
    }

    private var projectsPollJob: Job? = null

    /** Live while the Projects list is on screen. Ten seconds: a cluster changes at
     *  the speed somebody presses something, and the rollups are the daemon's. */
    fun startProjectsPolling() {
        projectsPollJob?.cancel()
        projectsPollJob = viewModelScope.launch {
            awaitReady()
            while (isActive) {
                landProjects()
                refreshProjectMembers()
                delay(10_000)
            }
        }
    }

    fun stopProjectsPolling() {
        projectsPollJob?.cancel()
        projectsPollJob = null
    }

    /**
     * One project's record, row and live members.
     *
     * Feeds three surfaces from one request: the dashboard's header, the manifest
     * card, and the `live[]` the sessions list groups by. A second route for the
     * membership alone would be a second thing to keep in step.
     */
    fun openProject(id: String) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.project(id) }
                .onSuccess { landDetail(it) }
                .onFailure { if (it !is HuginnClient.HuginnException || it.code != 404) _toast.value = errText(it) }
        }
    }

    private fun landDetail(detail: ProjectDetail) {
        _projectDetail.value = detail
        _projectMembers.value = _projectMembers.value + (detail.project.id to detail.live)
        detail.row?.let { row ->
            _projects.value = ProjectRules.orderedProjects(
                _projects.value.map { if (it.id == row.id) row else it }
                    .let { if (it.none { p -> p.id == row.id }) it + row else it },
            )
        }
    }

    /** The members of one project, without disturbing whichever project is open. */
    fun fetchProjectMembers(id: String) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.project(id) }
                .onSuccess { d ->
                    _projectMembers.value = _projectMembers.value + (id to d.live)
                    if (_projectDetail.value?.project?.id == id) _projectDetail.value = d
                }
        }
    }

    /**
     * Re-read the OPEN project's record and row — what its roster-change card is
     * drawn from — and land it only if the page is still on that project.
     *
     * ⚠⚠ THE DASHBOARD ROUTE DOES NOT CARRY THE ROSTER CHANGE. The page polled
     * only that route, and the card is read off the project's ROW, which nothing
     * re-read while the page was up: a change the lead proposed with the page
     * open never appeared on it (Fold, 2026-11-03). Called from the page's poll,
     * from Refresh and from a project push ([onProjectPushed]). The flows dedupe
     * by equality, so an unchanged answer redraws nothing.
     */
    private suspend fun landOpenProject(id: String) {
        runCatching { client.project(id) }
            .onSuccess { d -> if (dashboardId == id && d.project.id == id) landDetail(d) }
    }

    /** A push said project [id] changed: the open page re-reads it now, not on its next visit. */
    private fun onProjectPushed(id: String) {
        if (dashboardId != id) return
        viewModelScope.launch {
            awaitReady()
            landOpenProject(id)
            landProjects()
        }
    }

    private var dashboardJob: Job? = null

    /**
     * The dashboard, while it is on screen — and the project's own row with it
     * ([landOpenProject]), which is where a roster change arrives.
     *
     * ⚠ THE ANSWER IS ONLY PUBLISHED WHEN IT IS NEW. The daemon sums up to twelve
     * session overviews per tick and stamps the answer with `generatedAt`; an
     * answer carrying the stamp already on screen is the same answer, and pushing
     * it into the flow would redraw a table of twelve rows of identical numbers
     * every five seconds for as long as anybody reads it. See [DashboardCursor].
     *
     * ⚠⚠ THE LAST DASHBOARD IS DRAWN BEFORE THE FIRST READ, FROM THE SHELF IF
     * NEED BE (owner, 2026-11-07: "seems to have no cache, and just shows
     * 'nothing to show yet' for 5ish seconds"). The book covers a walk back
     * within the process; after a process death — which on a phone is the
     * ordinary way to arrive here, from a notification tap or a restore — the
     * book used to be empty and the page waited on the store load, the pinned
     * handshake and the daemon's one-at-a-time queue behind the cold start's
     * own fan-out before it drew anything. The shelf-backed book answers
     * `held(id)` with what the project last said in ANY run, and the poll
     * replaces it when it lands. Read BEFORE [awaitReady], on the way in: the
     * shelf needs no token and no route, and the gate must not stand between a
     * reader and a page the app already has.
     *
     * ⚠ AND A FAILED READ IS RETRIED SOON, NOT NEXT TICK. The first read is the
     * one most likely to fail (a route still being re-resolved, a handshake that
     * timed out), and it used to wait the whole five seconds in silence — see
     * [DashboardPoll.delayAfter].
     */
    fun startDashboardPolling(id: String) {
        dashboardJob?.cancel()
        dashboardId = id
        // What this project last said — in this process or, from the shelf, in
        // an earlier one — drawn at once; null only when it never has.
        _projectDashboard.value = dashboards.held(id)
        dashboardJob = viewModelScope.launch {
            awaitReady()
            var failures = 0
            while (isActive) {
                runCatching { client.projectDashboard(id) }
                    .onSuccess { d ->
                        failures = 0
                        // The book shelves what it adopts, so the next process opens on it.
                        if ((d.project?.id ?: id) == id && dashboards.adopt(id, d) && dashboardId == id) {
                            _projectDashboard.value = d
                        }
                    }
                    .onFailure { e ->
                        if (e is CancellationException) throw e
                        failures++
                    }
                landOpenProject(id)
                delay(DashboardPoll.delayAfter(failures))
            }
        }
    }

    fun stopDashboardPolling() {
        dashboardJob?.cancel()
        dashboardJob = null
        dashboardId = null
    }

    /**
     * Starts a project: the daemon launches its lead and types the brief into it.
     *
     * ⚠ THE 409 IS AN ANSWER AND IT IS KEPT WHOLE. An untrusted `cwd` comes back
     * as the daemon's own sentence naming the fix, and it belongs under the field
     * that caused it — not in a toast and not summarised.
     */
    fun createProject(name: String, kind: String, brief: String, cwd: String?, onCreated: (Project) -> Unit = {}) {
        viewModelScope.launch {
            awaitReady()
            _projectBusy.value = true
            _projectRefusal.value = null
            runCatching { client.createProject(name, kind, brief, cwd) }
                .onSuccess { made ->
                    val p = made.project
                    if (p == null) { _projectRefusal.value = made.refusal; return@onSuccess }
                    refreshProjects()
                    onCreated(p)
                }
                .onFailure { _toast.value = errText(it) }
            _projectBusy.value = false
        }
    }

    /**
     * Creates the members the owner approved.
     *
     * ⚠⚠ HTTP 200 IS NOT THE VERDICT. Spawning is a loop over tmux: the second of
     * three roles failing does not un-spawn the first, so the daemon carries on
     * and answers with both lists. `ok:false` here is the ORDINARY partial case
     * and it is reported per role, in the daemon's own words — a client that
     * collapsed it to "failed" would lose which role to retry.
     */
    fun spawnProject(id: String, manifestRev: Int) {
        viewModelScope.launch {
            awaitReady()
            _projectBusy.value = true
            _projectRefusal.value = null
            runCatching { client.spawnProject(id, manifestRev) }
                .onSuccess { outcome ->
                    if (outcome.refusal != null) {
                        // The STOP sentinel and the stale rev both arrive here,
                        // and both are states of the house rather than faults.
                        _projectRefusal.value = outcome.refusal
                    } else outcome.result?.let { r ->
                        _toast.value = (listOf(ProjectRules.spawnWords(r)) + ProjectRules.spawnFailures(r))
                            .joinToString(" · ")
                    }
                    openProject(id)
                    refreshProjects()
                }
                .onFailure { _toast.value = errText(it) }
            _projectBusy.value = false
        }
    }

    fun discardProposal(id: String) {
        viewModelScope.launch {
            awaitReady()
            _projectRefusal.value = null
            runCatching { client.discardProposal(id) }
                .onSuccess { openProject(id); refreshProjects() }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Saves an edited proposal.
     *
     * Rev-guarded like every other edit on this daemon, and a conflict is ADOPTED
     * rather than raised: the other client having saved first is the ordinary
     * outcome of two devices on one host, and it arrives carrying the project as
     * it now stands.
     */
    fun saveProjectManifest(id: String, rev: Int, manifest: ProjectManifest) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.saveProject(id, rev, manifest = manifest) }
                .onSuccess { saved ->
                    if (saved.conflict) _toast.value = "The proposal has changed. This is the new one."
                    saved.refusal?.let { _projectRefusal.value = it }
                    openProject(id)
                    refreshProjects()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Forgets a project, and ends its sessions only when asked.
     *
     * [end] is `graceful`, `now`, or null for neither. Null is the default at the
     * wire too: a delete that silently killed twelve live sessions is not a delete
     * anybody meant.
     */
    fun deleteProject(id: String, end: String? = null) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.deleteProject(id, end) }
                .onSuccess { done ->
                    if (_projectDetail.value?.project?.id == id) _projectDetail.value = null
                    _projectMembers.value = _projectMembers.value - id
                    // ⚠ INCLUDING WHAT WAS NOT WOUND DOWN. A member sitting on a
                    // dialog cannot be typed at, so the daemon skips it and
                    // deletes the record anyway — those sessions are alive with
                    // no project behind them, and "Project removed" alone gives a
                    // reader no reason to go and find them.
                    _toast.value = ProjectRules.deletedWords(done)
                    refreshProjects()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    // ------------------------------------------ membership, edited by hand

    /**
     * ADOPT a session that is already running into this project.
     *
     * ⚠ IT LAUNCHES NOTHING — the record gains a row and the session carries on
     * exactly as it was. The 409 is an ANSWER and it is the interesting one: the
     * session already belongs to another cluster, and the daemon NAMES it.
     */
    fun adoptMember(id: String, role: String, name: String) {
        viewModelScope.launch {
            awaitReady()
            _projectBusy.value = true
            _projectRefusal.value = null
            runCatching { client.adoptMember(id, role, name) }
                .onSuccess { outcome ->
                    if (outcome.refusal != null) _projectRefusal.value = outcome.refusal
                    else _toast.value = "$name joined as $role"
                    openProject(id)
                    refreshProjects()
                }
                // 400 (a role that is taken, is "lead", or is not a name), 404
                // (no such session), 503 (tmux not answering) — every one of
                // them arrives as the daemon's own sentence, which is also the fix.
                .onFailure { _projectRefusal.value = errText(it) }
            _projectBusy.value = false
        }
    }

    /**
     * Carry out the lead's ROSTER CHANGE (appd 3.17). THE REV AND THE TOKEN, NOT
     * THE PLAN: a stale rev or a token that is not the change on offer answers
     * 409 with the current project, and the row is redrawn from it. The refusal
     * lands on the card verbatim, like a spawn's.
     */
    fun approveChange(id: String, rev: Int, token: String) {
        viewModelScope.launch {
            awaitReady()
            _projectBusy.value = true
            _projectRefusal.value = null
            runCatching { client.approveChange(id, rev, token) }
                .onSuccess { outcome ->
                    if (!outcome.ok) _projectRefusal.value = outcome.refusal
                    else _toast.value = "Roster change approved"
                    outcome.project?.let { row ->
                        _projects.value = _projects.value.map { if (it.id == row.id) row else it }
                    }
                    openProject(id)
                    refreshProjects()
                    refreshSessions()
                }
                .onFailure { _projectRefusal.value = errText(it) }
            _projectBusy.value = false
        }
    }

    /** Drop the pending roster change (the one the card shows, by token) and tell the lead. */
    fun declineChange(id: String, token: String) {
        viewModelScope.launch {
            awaitReady()
            _projectBusy.value = true
            _projectRefusal.value = null
            runCatching { client.declineChange(id, token.takeIf { it.isNotBlank() }) }
                .onSuccess { _toast.value = "Roster change declined"; openProject(id); refreshProjects() }
                .onFailure { _projectRefusal.value = errText(it) }
            _projectBusy.value = false
        }
    }

    /** Create a NEW member in a running project (`POST …/members {spawn: true}`). */
    fun addMember(id: String, role: String, description: String, model: String?, effort: String?, cwd: String?) {
        viewModelScope.launch {
            awaitReady()
            _projectBusy.value = true
            _projectRefusal.value = null
            runCatching { client.addMember(id, role, description, model, effort, cwd) }
                .onSuccess { outcome ->
                    if (outcome.refusal != null) _projectRefusal.value = outcome.refusal
                    else _toast.value = "Started $role"
                    openProject(id)
                    refreshProjects()
                    refreshSessions()
                }
                .onFailure { _projectRefusal.value = errText(it) }
            _projectBusy.value = false
        }
    }

    /** Give a member a new task (`PATCH …/members/:role {description}`). */
    fun reroleMember(id: String, role: String, description: String) {
        viewModelScope.launch {
            awaitReady()
            _projectBusy.value = true
            _projectRefusal.value = null
            runCatching { client.reroleMember(id, role, description) }
                .onSuccess { outcome ->
                    if (outcome.refusal != null) _projectRefusal.value = outcome.refusal
                    else _toast.value = "$role has its new task"
                    openProject(id)
                }
                .onFailure { _projectRefusal.value = errText(it) }
            _projectBusy.value = false
        }
    }

    /** ASK a member to wrap up and end (`DELETE …/members/:role?end=1`): the soft-end, never a kill. */
    fun endMember(id: String, role: String) {
        viewModelScope.launch {
            awaitReady()
            _projectBusy.value = true
            _projectRefusal.value = null
            runCatching { client.endMember(id, role) }
                .onSuccess { outcome ->
                    if (outcome.refusal != null) _projectRefusal.value = outcome.refusal
                    else _toast.value = "$role was asked to wrap up"
                    openProject(id)
                    refreshProjects()
                }
                .onFailure { _projectRefusal.value = errText(it) }
            _projectBusy.value = false
        }
    }

    /** DROP a member. ⚠ THE SESSION KEEPS RUNNING — see the client. */
    fun dropMember(id: String, role: String) {
        viewModelScope.launch {
            awaitReady()
            _projectBusy.value = true
            _projectRefusal.value = null
            runCatching { client.dropMember(id, role) }
                .onSuccess { outcome ->
                    if (outcome.refusal != null) _projectRefusal.value = outcome.refusal
                    // Said out loud, because "drop" and "end" are one keystroke
                    // apart and the reader has just pressed one of them.
                    else _toast.value = "$role is no longer in the project. Its session still runs."
                    openProject(id)
                    refreshProjects()
                }
                .onFailure { _projectRefusal.value = errText(it) }
            _projectBusy.value = false
        }
    }

    /** Types a line into one member, from another. NOT peer messaging — see the client. */
    fun messageProject(id: String, from: String, to: String, text: String) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.messageProject(id, from, to, text) }
                .onSuccess { r ->
                    _toast.value = when {
                        r.dropped != null -> "Not delivered: ${r.dropped}"
                        r.delivered -> "Sent to ${r.to}"
                        else -> "Queued for ${r.to}"
                    }
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    private var appsPollJob: Job? = null

    /** Live while an apps surface is on screen. The probe itself is the host's,
     *  memoised there, so this is only how often the verdict is collected. */
    fun startAppsPolling() {
        appsPollJob?.cancel()
        appsPollJob = viewModelScope.launch {
            awaitReady()
            while (isActive) {
                landApps()
                delay(15_000)
            }
        }
    }

    fun stopAppsPolling() {
        appsPollJob?.cancel()
        appsPollJob = null
    }

    /** Probes one app now and lands the refreshed row. */
    fun probeApp(id: String) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.probeApp(id) }
                .onSuccess { row -> landAppRow(row) }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Forget a failing route devices saved, then check the red rows again, so the
     * page turns green now rather than at the daemon's next sweep.
     */
    fun forgetRoute(addr: String) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.forgetRoute(addr) }
                .onSuccess {
                    _toast.value = "Forgot $addr"
                    _apps.value.apps.filter { it.reachable.ok == false }.forEach { probeApp(it.id) }
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    private fun landAppRow(row: App) {
        _apps.value = _apps.value.let { list ->
            list.copy(apps = list.apps.map { if (it.id == row.id) row else it })
        }
    }

    /**
     * Adds an app.
     *
     * ⚠⚠ THE 422 IS PUBLISHED, NOT TOASTED (decision 54). The daemon refused
     * because the app does not answer on the addresses this phone arrives from,
     * and it sent back the lines that would fix it; the screen keeps its form
     * open on that answer. Everything else — a bad address, a name already taken
     * — is a refusal of the request and says so once, in a toast.
     */
    /**
     * Tell the daemon which routes this phone USES — after an answer, and again
     * whenever that set changes. They become addresses every app is REQUIRED to
     * be at (appd 3.9). An older daemon 404s; that is the end of it until next
     * launch.
     *
     * ⚠ WHENEVER IT CHANGES, NOT ONCE (2026-10-02). A report replaces this phone's
     * earlier one on appd 3.9.1, so deleting a dead route from the book has to
     * reach the daemon or it stays required of every app. Called on every status
     * answer; it costs a comparison when nothing moved. Only the routes this phone
     * uses go up — see [AppRules.routeHosts] — and a host the daemon would refuse
     * is held back and said on the Apps page ([appsRouteNotice]) instead.
     */
    private var routesReportedAs: List<String>? = null
    private var routesUnsupported = false
    private var routesReporting = false
    private val _appsRouteNotice = MutableStateFlow<String?>(null)
    val appsRouteNotice: StateFlow<String?> = _appsRouteNotice.asStateFlow()
    private fun reportRoutesOnce() {
        if (routesUnsupported || routesReporting) return
        val report = AppRules.routeReport(_routeBook.value, _routeHealth.value)
        if (report.hosts == routesReportedAs) return
        routesReporting = true
        viewModelScope.launch {
            // The phone's model, shown beside a route it saved on the Apps page.
            runCatching { client.reportRoutes(report.hosts, android.os.Build.MODEL) }
                .onSuccess { answer ->
                    if (!answer.supported) routesUnsupported = true
                    else routesReportedAs = report.hosts
                    _appsRouteNotice.value = AppRules.routeNotice(report.refused + answer.refused)
                }
            routesReporting = false
        }
    }

    /**
     * The "Also check from" list to send, or null to leave the key out.
     *
     * Null when it is empty and this daemon does not keep the field (appd < 3.9):
     * sending `[]` there bumped the row's version for nothing. A non-empty list is
     * always sent, so a daemon that drops it can be caught doing so (2026-10-02).
     */
    private fun sentAddresses(form: AppForm): List<String>? =
        AppRules.splitAddresses(form.alsoCheck).takeIf { it.isNotEmpty() || AppRules.supportsRowAddresses(_apps.value) }

    fun addApp(form: AppForm) {
        viewModelScope.launch {
            awaitReady()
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
                    answer.app?.let { row -> if (AppRules.addressesDropped(sentAddresses(form).orEmpty(), row)) _toast.value = AppRules.ADDRESSES_DROPPED }
                    if (answer.ok) refreshApps()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Edits one app.
     *
     * A version conflict is adopted, like every other rev-guarded edit here; a
     * refused ADDRESS is a refusal of the request and says so.
     */
    fun saveApp(id: String, version: Int, form: AppForm) {
        viewModelScope.launch {
            awaitReady()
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
                    if (saved.conflict) {
                        _toast.value = saved.refusal ?: "The app has changed. This is how it is now."
                    } else if (AppRules.addressesDropped(sentAddresses(form).orEmpty(), saved.app)) {
                        _toast.value = AppRules.ADDRESSES_DROPPED
                    }
                    refreshApps()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    fun deleteApp(id: String) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.deleteApp(id) }
                .onSuccess {
                    _apps.value = _apps.value.let { l -> l.copy(apps = l.apps.filterNot { it.id == id }) }
                    refreshApps()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /** Read once when the new-chat dialog opens, so a machine enrolled since the
     *  last app-wide refresh is actually offerable. */
    fun refreshDevices() {
        viewModelScope.launch {
            awaitReady()
            fetchDevices()
        }
    }

    private suspend fun fetchDevices() {
        runCatching { client.devices() }.onSuccess { _devices.value = it; lists.came(ListStandings.DEVICES) }
            .onFailure { lists.failed(ListStandings.DEVICES, it, absent = true) }
    }

    private var devicesPollJob: Job? = null

    /**
     * Live while the Devices screen is open, and only then.
     *
     * Slower than the Rounds tick because it is watching for a different kind of
     * change: a machine going quiet is a three-minute judgement at the daemon
     * anyway, so polling faster would only redraw the same answer. Whether a
     * device is RUNNING moves quickly, which is why it polls at all.
     */
    fun startDevicesPolling() {
        devicesPollJob?.cancel()
        devicesPollJob = viewModelScope.launch {
            awaitReady()
            while (isActive) {
                fetchDevices()
                delay(15_000)
            }
        }
    }

    fun stopDevicesPolling() {
        devicesPollJob?.cancel()
        devicesPollJob = null
    }

    /**
     * Stops offering a machine work.
     *
     * Deliberately not called "remove": nothing here reaches onto that machine and
     * nothing can. A runner still running on the far side will enrol again within
     * the minute, which is correct — the machine grants its own access — and the
     * confirmation on the way in says so.
     */
    fun forgetDevice(id: String) {
        val name = _devices.value.firstOrNull { it.id == id }?.name ?: "that device"
        _devices.value = _devices.value.filterNot { it.id == id }
        viewModelScope.launch {
            awaitReady()
            runCatching { client.deleteDevice(id) }
                .onSuccess { _toast.value = "$name gets no more work"; refreshDevices() }
                .onFailure { _toast.value = errText(it); refreshDevices() }
        }
    }

    /**
     * This phone's IANA zone, handed to the daemon when a Round is written here.
     *
     * The shared editor is multiplatform and has no calendar, so it never names a
     * zone itself; without this the daemon falls back to the HOST's, which is
     * usually the same and quietly is not when it isn't. Sent from the platform
     * layer, which is the only place that knows.
     */
    fun deviceZone(): String? =
        runCatching { java.util.TimeZone.getDefault().id?.takeIf { it.isNotBlank() } }.getOrNull()

    /**
     * @param onResult null on success, otherwise the reason — the daemon's words,
     *   not ours. It validates the same schedule this form does, and when the two
     *   disagree its answer is the real one.
     */
    fun createRound(draft: RoundDraft, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            awaitReady()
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
            }.onSuccess { refreshRounds(); onResult(null) }
                .onFailure { onResult(errText(it)) }
        }
    }

    fun saveRound(id: String, draft: RoundDraft, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            awaitReady()
            runCatching {
                client.updateRound(
                    id = id,
                    title = draft.title.trim(),
                    prompt = draft.prompt.trim(),
                    schedule = draft.toSchedule(deviceZone()),
                    // Sent even when blank: clearing a goal is a real edit, and
                    // omitting it would make "this no longer has a finish line"
                    // impossible to say.
                    goal = draft.goal.trim(),
                    mode = draft.mode,
                    notifyWhen = draft.notifyWhen,
                    host = draft.host,
                )
            }.onSuccess { refreshRounds(); onResult(null) }
                .onFailure { onResult(errText(it)) }
        }
    }

    /**
     * Asks the host to rewrite one field of a Round being drafted.
     *
     * Nothing is saved and nothing is refreshed: this is a PROPOSAL for the editor
     * to show, and the Round on the host — if it even exists yet — is untouched
     * until somebody presses Save.
     *
     * A thrown failure becomes a [PolishResult] with an error rather than a toast:
     * the editor already has a quiet line for it, and a toast for "the model was
     * busy" is a notification about nothing.
     */
    fun polishRound(draft: RoundDraft, field: String, onResult: (PolishResult) -> Unit) {
        viewModelScope.launch {
            awaitReady()
            runCatching {
                client.polishRound(
                    field = field,
                    title = draft.title.trim(),
                    prompt = draft.prompt.trim(),
                    goal = draft.goal.trim(),
                    mode = draft.mode,
                )
            }.onSuccess { onResult(it) }
                .onFailure { onResult(PolishResult(error = errText(it))) }
        }
    }

    fun deleteRound(id: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.deleteRound(id) }
                .onSuccess {
                    // The schedule goes; its past runs are ordinary chats and are
                    // left alone, so deleting a Round never destroys the reports it
                    // already produced.
                    _toast.value = "Round deleted"
                    refreshRounds()
                    onResult(null)
                }
                .onFailure { onResult(errText(it)) }
        }
    }

    /**
     * Fires a Round now. The report arrives exactly as a scheduled one does — as a
     * notification and a row on this screen — so there is nothing to navigate to
     * and nothing to wait on here.
     */
    fun runRound(id: String) {
        viewModelScope.launch {
            awaitReady()
            runCatching { client.runRound(id) }
                .onSuccess { _toast.value = "Running now"; refreshRounds() }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * "I have read this and dealt with it", or Undo.
     *
     * Optimistic like the pause switch, for the same reason: the point of the
     * control is that the red goes away, and a control that waits for a round
     * trip to do the one thing it exists for feels broken.
     */
    fun acknowledgeRound(id: String, acknowledged: Boolean) {
        val stamp = if (acknowledged) System.currentTimeMillis() / 1000 else null
        _rounds.value = _rounds.value.map { r ->
            // ⚠ A local val, not `r.lastRun` twice: it is a public property of
            // another module, so Kotlin will not smart-cast it after the null
            // check — the compiler cannot prove :core did not change it in
            // between. The same shape fails identically in the desktop store.
            val run = r.lastRun
            if (r.id == id && run != null) r.copy(lastRun = run.copy(acknowledgedAt = stamp)) else r
        }
        viewModelScope.launch {
            awaitReady()
            runCatching { client.ackRound(id, acknowledged) }
                .onSuccess { updated -> _rounds.value = _rounds.value.map { if (it.id == id) updated else it } }
                .onFailure { _toast.value = errText(it); refreshRounds() }
        }
    }

    fun setRoundEnabled(id: String, enabled: Boolean) {
        // Optimistic, because a switch that waits for a round trip feels broken on
        // a phone. The refresh below is what makes it true; a failure puts the
        // server's answer back and says why.
        _rounds.value = _rounds.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        viewModelScope.launch {
            awaitReady()
            runCatching { client.updateRound(id, enabled = enabled) }
                .onSuccess { updated -> _rounds.value = _rounds.value.map { if (it.id == id) updated else it } }
                .onFailure { _toast.value = errText(it); refreshRounds() }
        }
    }

    // ---------------------------------------------------------- sessions

    fun createSession(name: String, onCreated: (String) -> Unit) =
        createSession(name, cwd = null, onCreated = onCreated, onFailed = { _toast.value = it })

    /**
     * Create a session, in [cwd] when one is given (appd 3.17) or the server
     * default. A refusal — the directory is not on the server — goes to
     * [onFailed] in the daemon's words, so the dialog can show it in place
     * rather than closing and toasting.
     */
    fun createSession(name: String, cwd: String?, onCreated: (String) -> Unit, onFailed: (String) -> Unit) {
        val canon = name.trim().lowercase()
        if (!canon.matches(SESSION_NAME)) {
            onFailed(SESSION_NAME_HELP)
            return
        }
        viewModelScope.launch {
            runCatching { client.createSession(canon, cwd) }
                // Open what tmux CALLED it, not what was asked for. The two can
                // differ and the host now reports which; opening the requested
                // name would 404 on everything done after it.
                .onSuccess { made -> refreshSessions(); onCreated(made.ifBlank { canon }) }
                .onFailure { onFailed(errText(it)) }
        }
    }

    /** The recents for the New session dialog's directory dropdown; null on a daemon without the route. */
    private val _recentDirs = MutableStateFlow<com.silencelen.huginn.data.RecentDirs?>(null)
    val recentDirs: StateFlow<com.silencelen.huginn.data.RecentDirs?> = _recentDirs.asStateFlow()

    fun loadRecentDirs() {
        viewModelScope.launch {
            _recentDirs.value = runCatching { client.recentDirs() }.getOrNull()
        }
    }

    fun killSession(name: String) {
        viewModelScope.launch {
            runCatching { client.killSession(name) }
                .onSuccess {
                    // Whoever ends it means what waits for it as well.
                    waited.forEach { if (it.name == name) it.ended = true }
                    presses.ended(sessionDraftKey(name))
                    clearDraft(sessionDraftKey(name))
                    clearAttachment(sessionDraftKey(name))
                    queuedDrafts.drop(name)
                    _toast.value = "Ended $name"; refreshSessions()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Soft end: ask Claude to wrap up (and, with auto-end on, let the host end the
     * session once it settles). The session lives on — a wrap-up question keeps it
     * open — so drafts are deliberately NOT cleared. Reports what was sent.
     */
    fun softEndSession(name: String) {
        // A fresh wrap-up supersedes the last one's verdict: the notice is about
        // the attempt that has just been replaced.
        dismissWrapUpNotice(name)
        viewModelScope.launch {
            runCatching { client.softEndSession(name) }
                .onSuccess { r ->
                    _toast.value = if (r.auto) "$name is asked to wrap up, then it ends"
                    else "$name is asked to wrap up"
                    refreshSessions()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Archive: end the session for good and keep the way back into it.
     *
     * GRACEFUL, like the wind-down it is built on — Claude is asked to wrap up
     * and the host ends the session once it settles, so the row appears a little
     * later rather than at once. Drafts are cleared like a kill and unlike a
     * wind-down: this session is going, and the text typed at it is not.
     *
     * ⚠ THE 409 IS SHOWN VERBATIM. "answer the waiting question first, then
     * archive the session" tells somebody exactly what to do, and errText already
     * carries the daemon's own sentence through — replacing it with "Could not
     * archive" is how a refusal becomes a mystery.
     */
    fun archiveSession(name: String, now: Boolean = false) {
        viewModelScope.launch {
            runCatching { client.archiveSession(name, now = now) }
                .onSuccess { r ->
                    clearDraft(sessionDraftKey(name))
                    clearAttachment(sessionDraftKey(name))
                    queuedDrafts.drop(name)
                    _toast.value = when {
                        r.archived -> "Archived $name"
                        r.queued -> "$name is archived when Claude has finished"
                        else -> "$name is asked to wrap up, then it is archived"
                    }
                    refreshSessions()
                    landArchives()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Bring an archived session back and open it.
     *
     * The name is the HOST's answer, not the row's: the old name is taken when
     * free and numbered when not, so navigating to `row.tmuxName` would open a
     * session that does not exist (or, worse, a stranger's that reused the name).
     */
    fun reviveArchive(row: ArchivedSession, onOpened: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { client.reviveArchive(row.id) }
                .onSuccess { r ->
                    // Said out loud when the conversation did NOT come back. That
                    // is the failure this feature exists to prevent, and it is
                    // invisible from the session that opens.
                    _toast.value = if (r.resumed) "Revived as ${r.name}"
                    else "Started ${r.name} anew: its old conversation is gone"
                    refreshSessions()
                    landArchives()
                    onOpened(r.name)
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    fun deleteArchive(row: ArchivedSession) {
        viewModelScope.launch {
            runCatching { client.deleteArchive(row.id) }
                .onSuccess { _toast.value = "Forgotten"; landArchives() }
                .onFailure { _toast.value = errText(it) }
        }
    }

    // ------------------------------------------- one archive, read only

    /**
     * The conversation of ONE archived session, as the read-only view draws it.
     *
     * ⚠ A SEPARATE PAGE FROM EVERY OTHER TRANSCRIPT IN THIS CLASS, on purpose.
     * The live ones are keyed on a tmux NAME, polled, followed, and sent to; this
     * one is keyed on the Claude session uuid, read once from a copy on disk, and
     * has nothing behind it to poll or type at.
     */
    data class ArchiveRead(
        val id: String,
        val title: String?,
        val page: TranscriptPage? = null,
        val loading: Boolean = true,
        /** Why there is nothing to show: the copy is gone, or the read failed. */
        val note: String? = null,
        /** It is the read that failed: asked again, it may answer. */
        val failed: Boolean = false,
    )

    private val _archiveRead = MutableStateFlow<ArchiveRead?>(null)
    val archiveRead: StateFlow<ArchiveRead?> = _archiveRead.asStateFlow()

    /**
     * Reads one archive's conversation. Idempotent for the id already shown, so
     * a recomposition of the destination does not re-fetch.
     */
    fun openArchiveTranscript(row: ArchivedSession) {
        val was = _archiveRead.value?.takeIf { it.id == row.id }
        if (was != null && (was.loading || !was.failed)) return
        val label = ArchiveRules.label(row)
        // What was said the last time stays until there is an answer.
        _archiveRead.value = ArchiveRead(id = row.id, title = label, loading = true, note = was?.note, failed = was != null)
        viewModelScope.launch {
            val outcome = runCatching { client.archiveTranscript(row.id) }
            val current = _archiveRead.value
            // The reader may have left while this was in flight; a late answer
            // must not paint itself over the archive they opened instead.
            if (current?.id != row.id) return@launch
            _archiveRead.value = outcome.fold(
                onSuccess = { page ->
                    // ⚠ NULL IS THE 404, WHICH IS BOTH "no such archive" AND "this
                    // daemon has no such route". Either way there is nothing to
                    // read, and the view says so rather than showing an error.
                    current.copy(
                        page = page,
                        loading = false,
                        note = if (page == null) ARCHIVE_TRANSCRIPT_GONE else null,
                        failed = false,
                    )
                },
                // The 409 carries the daemon's own sentence about which copies
                // went, and it is better than any summary of ours.
                onFailure = { current.copy(loading = false, note = notLoaded(it), failed = true) },
            )
        }
    }

    /** In a chat's words. A 409 is a sentence of the server's own, about this very archive. */
    private fun notLoaded(e: Throwable): String =
        if (e is HuginnClient.HuginnException && e.code == 409) errText(e) else "Could not load this conversation. ${errText(e)}"

    private var archiveWaitJob: Job? = null

    /**
     * The archive [id] is on the screen and there was no answer yet: asked again every few seconds. After a start the list
     * has to say first that there is such a one, and the list of a screen that shows it alone is polled by nobody.
     */
    fun startArchiveWait(id: String) {
        archiveWaitJob?.cancel()
        archiveWaitJob = viewModelScope.launch {
            awaitReady()
            while (isActive) {
                delay(5_000)
                _archives.value.firstOrNull { it.id == id }?.let { openArchiveTranscript(it) } ?: landArchives()
            }
        }
    }

    fun stopArchiveWait() {
        archiveWaitJob?.cancel()
        archiveWaitJob = null
    }

    /** Leaving the view. Keeps nothing: the next open is a fresh read. */
    fun closeArchiveTranscript() { _archiveRead.value = null }

    /** The one place the list and its feature flag are written. */
    private suspend fun landArchives() {
        runCatching { client.archives() }
            .onSuccess {
                _archives.value = ArchiveRules.ordered(it); _archiveAvailable.value = true
                _archiveAnswers.value++; _archiveError.value = null
            }
            .onFailure {
                if (it is CancellationException) return
                if (it is HuginnClient.HuginnException && it.code == 404) {
                    _archiveAvailable.value = false
                    _archiveAnswers.value++; _archiveError.value = null
                } else _archiveError.value = notLoaded(it)
            }
    }

    /**
     * Compact the session's context (the "context manager" action): types
     * "/compact" into the pane. 409s when a question is waiting or the pane has no
     * recorded Claude state (a plain shell would run "/compact" as a command).
     */
    // ---- the context card and fast mode (appd 3.14.0)

    /** The card's two calls, handed to `:ui`'s ContextMeterCard so it holds no client of its own. */
    suspend fun sessionContext(name: String): com.silencelen.huginn.data.SessionContext = client.sessionContext(name)

    // Queue edits (appd 3.22.0): the shared controller in `:ui` owns the rules,
    // these only reach the client. See QueuedEdits.
    suspend fun deleteQueued(name: String, id: String) = client.deleteQueued(name, id)

    /** Dismiss on the side-question card: appd closes that `/btw` overlay, or says why it sent nothing. */
    suspend fun dismissSide(name: String, id: String) = client.dismissSide(name, id)
    /** The words of a message that was taken out of the queue again: into the session's text field, whatever is on the screen by now. */
    fun takenBack(name: String, words: String) {
        val key = sessionDraftKey(name)
        setDraft(key, QueuedEdits.intoField(words, drafts.value[key]))
    }

    suspend fun editQueued(name: String, id: String, text: String) = client.editQueued(name, id, text)

    /** The same for one the server holds: not where another device has changed it since it said [was]. */
    suspend fun changeHeld(name: String, id: String, text: String, was: String) = client.editQueued(name, id, text, was)

    /** All that a message the server holds says. */
    suspend fun heldText(name: String, id: String): String = client.heldMessage(name, id).text
    suspend fun deleteChatPending(chatId: String, pendingId: String) = client.deleteChatPending(chatId, pendingId)
    suspend fun editChatPending(chatId: String, pendingId: String, text: String) =
        client.editChatPending(chatId, pendingId, text)

    /** The chat's transcript read again, after a queue edit changed what is pending. */
    fun reloadChatTranscript(id: String) { if (openChatId == id) loadChatTranscript(id) }
    suspend fun refreshSessionContext(name: String): com.silencelen.huginn.data.Queued = client.refreshSessionContext(name)

    /**
     * Fast mode for one session: queued like /compact, typed by the daemon at
     * the next turn boundary. A 409 is the daemon saying why it cannot, and
     * that sentence is the toast.
     */
    fun setSessionFast(name: String, on: Boolean) {
        viewModelScope.launch {
            runCatching { client.setSessionFast(name, on) }
                .onSuccess { q ->
                    if (q.queued) _fastAsked.value = _fastAsked.value + (name to on)
                    _toast.value = if (q.queued) com.silencelen.huginn.ui.fastQueuedWords(on)
                    else com.silencelen.huginn.ui.ContextFormat.refreshNote(q)
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    // The fast state each session's queued toggle asked for, by session name, until
    // the session reports it (the chip then calls [settleFast]). Here and not in the
    // chip, which leaves the tree on every tab flip and chat switch.
    private val _fastAsked = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val fastAsked: StateFlow<Map<String, Boolean>> = _fastAsked.asStateFlow()
    fun settleFast(name: String) {
        if (_fastAsked.value.containsKey(name)) _fastAsked.value = _fastAsked.value - name
    }

    /**
     * The sessions account's Claude Code settings the daemon exposes (appd
     * 3.14.0), and whether this daemon has the route at all — the same probe
     * shape as scratchpads and projects: null until it answers, false on a 404.
     * The Settings row and the chats' fast option exist only on true.
     */
    private val _claudeSettings = MutableStateFlow<com.silencelen.huginn.data.ClaudeSettings?>(null)
    val claudeSettings: StateFlow<com.silencelen.huginn.data.ClaudeSettings?> = _claudeSettings.asStateFlow()
    private val _claudeSettingsAvailable = MutableStateFlow<Boolean?>(null)
    val claudeSettingsAvailable: StateFlow<Boolean?> = _claudeSettingsAvailable.asStateFlow()

    private suspend fun landClaudeSettings() {
        runCatching { client.claudeSettings() }
            .onSuccess { s ->
                if (s == null) {
                    _claudeSettingsAvailable.value = false
                } else {
                    _claudeSettingsAvailable.value = true
                    _claudeSettings.value = s
                }
            }
            .onFailure { if (it is HuginnClient.HuginnException && it.code == 404) _claudeSettingsAvailable.value = false }
    }

    private var claudeSettingsPollJob: Job? = null

    /**
     * Keeps the Claude-settings block live while Settings is on screen, as the
     * desktop re-asks on every tick of its poll while its Settings view is open:
     * the one row it feeds is written from any app, so the value on this page
     * must not be a memory of the last time it was read.
     */
    fun startClaudeSettingsPolling() {
        claudeSettingsPollJob?.cancel()
        claudeSettingsPollJob = viewModelScope.launch {
            awaitReady()
            while (isActive) {
                landClaudeSettings()
                delay(5000)
            }
        }
    }

    fun stopClaudeSettingsPolling() {
        claudeSettingsPollJob?.cancel()
        claudeSettingsPollJob = null
    }

    /** Writes the default for new sessions; the value shown is the daemon's answer, never a local flip. */
    fun setFastModeDefault(on: Boolean) {
        viewModelScope.launch {
            runCatching { client.setClaudeSettings(fastModeDefault = on) }
                .onSuccess { _claudeSettings.value = it }
                .onFailure { _toast.value = errText(it) }
        }
    }

    fun compactSession(name: String) {
        viewModelScope.launch {
            runCatching { client.compactSession(name) }
                .onSuccess { r ->
                    _toast.value = if (r.queued) "Compacting $name when Claude has finished" else "Compacting $name…"
                    refreshSessions()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Restart the session's Claude Code so it picks up what a launch loads at
     * start (MCP servers, hooks, settings, the `claude` binary), resuming the same
     * conversation in the same tmux session — a send-queue JOB on the daemon
     * (appd 3.19), so the answer is "due now", "held, and why", or "already
     * under way", and the toast says which ([SessionRestart.words]). A 409
     * `restarting` is the outcome asked for, not a failure (the client folds it
     * into the result); every other refusal is the daemon's own sentence, shown
     * verbatim like every verb here.
     *
     * [force] skips the `attached` hold only, and is sent only after the one
     * question the menu asks ([SessionRestart.needsConfirm]).
     */
    fun restartSession(name: String, force: Boolean = false) {
        viewModelScope.launch {
            runCatching { client.restartSession(name, force = force) }
                .onSuccess { r ->
                    _toast.value = SessionRestart.words(name, r)
                    refreshSessions()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /** @param onRenamed with the name it has now, once it has it and its half-written message has gone along */
    fun renameSession(from: String, to: String, onRenamed: (String) -> Unit = {}) {
        val canon = to.trim().lowercase()
        if (!canon.matches(SESSION_NAME)) {
            _toast.value = SESSION_NAME_HELP
            return
        }
        val born = SentTo.of(from, _sessions.value).born
        viewModelScope.launch { renames(from, canon, born, onRenamed) { client.renameSession(from, canon) } }
    }

    /** The names that this app gives just now, by the old one: true once the server has given it and everything has gone along, false where it has not. */
    private val renames = HashMap<String, CompletableDeferred<Boolean>>()

    /** The names that it has given, by the old one: the new one, when that session began, and what stood in its box once its words had gone along. */
    private val given = HashMap<String, Triple<String, Long?, String>>()

    /** [from], which [born] is the beginning of, is called [canon] once [gives] has come back: what belongs to it goes along. */
    private suspend fun renames(from: String, canon: String, born: Long?, onRenamed: (String) -> Unit, had: Map<String, String> = drafts.value, gives: suspend () -> Unit) {
        // What stood in the new name's box already was for another one, or for this one while it was called so once before.
        val old = had[sessionDraftKey(canon)].orEmpty()
        val done = CompletableDeferred<Boolean>().also { renames[from] = it }
        try {
            runCatching { gives() }
                .onSuccess {
                    // MOVED, not dropped: half a typed message is worth keeping
                    // across a rename, and the old key would never be read again.
                    // The list can have the new name a moment sooner, and somebody type in its box there: that stands behind it.
                    val carried = drafts.value[sessionDraftKey(from)].orEmpty()
                    if (old.isNotBlank() && drafts.value[sessionDraftKey(canon)] == old) notSent.saysEarlier(canon, old)
                    clearDraft(sessionDraftKey(from))
                    val there = drafts.value[sessionDraftKey(canon)].orEmpty().takeIf { it != old }.orEmpty()
                    setDraft(sessionDraftKey(canon), if (carried.isBlank()) there else if (there.isBlank()) carried else foldBack(carried, there))
                    queuedDrafts.move(from, canon)
                    waited.forEach { if (it.name == from) it.name = canon }
                    presses.renamed(sessionDraftKey(from), sessionDraftKey(canon))
                    // And into the store: with an empty box nothing else writes it, and the next start would look for the old name.
                    unsettled.move(sessionDraftKey(from), sessionDraftKey(canon)); keepDrafts()
                    given[from] = Triple(canon, born, drafts.value[sessionDraftKey(canon)].orEmpty()); onRenamed(canon); done.complete(true)
                    _toast.value = "Renamed to $canon"; refreshSessions()
                }
                .onFailure { _toast.value = errText(it) }
        } finally { renames.remove(from, done); done.complete(false) }
    }

    /**
     * The server knows no session [name] any more, which is open here. ⚠ THAT DOES NOT SAY THAT [it] IS OVER: this app may have given it another name just now, and hear that it has it only
     * after this, or another device may have. Then its page goes along, and what somebody has written there, also where they have opened another one while the server is asked.
     *
     * @return false where it is over
     */
    private suspend fun goesOn(name: String, it: SentTo): Boolean {
        if (renames[name]?.await() == true) return true
        val had = drafts.value
        // ⚠ Not in the job of its page, which ends with that.
        return viewModelScope.async {
            // Landed as well: whether it has ended or cannot be reached is said by it, and nothing else reads it while a session is open.
            val now = runCatching { fetchSessions(fresh = true) }.getOrNull()?.also(::landSessions)?.let(it::nameIn)?.takeIf { it != name } ?: return@async false
            // Where this app gave it that name, and the page had not gone along yet: its words have, and are what stands in that box.
            val own = given[name] == Triple(now, it.born, had[sessionDraftKey(now)].orEmpty())
            renames(name, now, it.born, onRenamed = { _sessionRenamed.value = name to it }, if (own) had - sessionDraftKey(now) else had) {}
            true
        }.await()
    }

    // ------------------------------------------------------ session view

    private val _screen = MutableStateFlow<Screen?>(null)
    val screen: StateFlow<Screen?> = _screen.asStateFlow()

    /**
     * Pane history above the live screen. Fetched on request rather than with
     * every poll: it is tens of kilobytes and does not change while you read it,
     * so putting it in the poll would pay for it once a second for nothing.
     */
    private val _scrollback = MutableStateFlow<List<String>>(emptyList())
    val scrollback: StateFlow<List<String>> = _scrollback.asStateFlow()

    private val _loadingScrollback = MutableStateFlow(false)
    val loadingScrollback: StateFlow<Boolean> = _loadingScrollback.asStateFlow()

    fun loadScrollback(name: String, lines: Int = 400) {
        if (_loadingScrollback.value) return
        _loadingScrollback.value = true
        viewModelScope.launch {
            runCatching { client.screen(name, history = lines) }
                .onSuccess { _scrollback.value = it.scrollback }
                .onFailure { _toast.value = errText(it) }
            _loadingScrollback.value = false
        }
    }

    /**
     * The open session's history and the strip's agents, and the rule that the
     * history goes out first. See [SessionLoads].
     */
    private val sessionLoads = SessionLoads(
        scope = viewModelScope,
        client = client,
        errText = ::errText,
        maxEvents = MAX_EVENTS,
    )

    val transcript: StateFlow<TranscriptPage?> = sessionLoads.history

    val transcriptError: StateFlow<String?> = sessionLoads.historyError

    /** Which open of the transcript this is (SessionLoads.opens): the screen's drawn signal is keyed on it. */
    val transcriptOpens: StateFlow<Long> = sessionLoads.opens

    private var screenJob: Job? = null


    /** Geometry the phone can actually display, reported so tmux can match it. */
    private var wantCols: Int? = null
    private var wantRows: Int? = null
    private var forceResize = false

    /**
     * The Screen tab's LIVE TYPING mode: the soft keyboard is going straight into
     * the pane, keystroke by keystroke.
     *
     * ⚠ THE ONLY THING THAT MAY LEASE THE OWNER'S TMUX WINDOW (owner decision 52).
     * Reporting `?cols=&rows=` used to take that lease on every poll the Screen
     * tab made, so a phone with the tab merely on display and a desktop doing the
     * same thing walked the owner's real pane 152x44 <-> 107x44 three times in
     * ninety seconds with nobody typing. Watching is not a claim; typing is.
     */
    private var liveView = false

    /**
     * The session whose tmux window this phone has actually CLAIMED, or null.
     *
     * ⚠ NOT THE SAME AS "a session is open", and that gap was a real bug: the
     * phone sent `DELETE /v1/sessions/<name>/size` every time a session view
     * closed — including the overwhelming majority where the Screen tab was never
     * opened and this phone had leased nothing. Against the pre-52 daemon that
     * DELETE released whoever actually held the window, so simply leaving a
     * conversation could unpin somebody else's live pane. Releases are now driven
     * by [PaneLease.toRelease] off this field, so the phone hands back exactly
     * what it took and nothing else.
     */
    private var leasedName: String? = null

    fun setGeometry(cols: Int, rows: Int) {
        val changed = wantCols != cols || wantRows != rows
        wantCols = cols
        wantRows = rows
        // Re-poll immediately so the resize lands now rather than after the
        // current long poll times out.
        if (changed) screenJob?.let { restartScreenPolling() }
    }

    fun forceFit() {
        forceResize = true
        restartScreenPolling()
    }

    /**
     * Entering or leaving live typing on the Screen tab.
     *
     * Leaving RELEASES rather than waiting for the lease to lapse: the reader is
     * still on the tab, still polling, and a ninety-second wait is ninety seconds
     * of the owner's terminal held at phone width by somebody who has stopped
     * typing. The restart is how a parked long poll learns about either.
     */
    fun setLiveView(value: Boolean) {
        if (liveView == value) return
        liveView = value
        if (!value) releaseLease()
        if (screenJob != null) restartScreenPolling()
    }

    /**
     * Hand back whatever this phone claimed, if anything.
     *
     * The rule is [PaneLease.toRelease] — the same one the desktop's holder runs —
     * so "release what is held, never what is merely open" is written once.
     * Cleared BEFORE the call: a release that fails must still count as "we are no
     * longer asking", or a failed release becomes a permanent belief we hold it.
     */
    private fun releaseLease() {
        val owed = PaneLease.toRelease(leasedName, null) ?: return
        leasedName = null
        viewModelScope.launch { runCatching { client.releaseSize(owed) } }
    }

    private var currentSession: String? = null

    /**
     * Whether the Screen TAB is on screen. Sets the pane poll's pace after each
     * new frame ([PanePace]), not whether it runs: the question bar and the
     * header read the pane from the other tabs too.
     */
    private val screenOnTab = MutableStateFlow(false)

    /** The Screen tab came on screen ([shown]) or went away. */
    fun screenTabShown(shown: Boolean) {
        screenOnTab.value = shown
    }

    private fun restartScreenPolling() {
        val name = currentSession ?: return
        startScreenPolling(name)
    }

    /** The session that Back or a new start led to, until it has answered: where it has ended since, its end is no news. */
    private var cameBackTo: String? = null

    /**
     * Long-polls the pane. The server holds the request until the screen actually
     * differs, so an idle session costs one parked connection instead of a capture
     * every second, and a busy one updates as fast as it changes.
     */
    fun startScreenPolling(name: String, cameBack: Boolean = false) {
        if (cameBack) cameBackTo = name else if (cameBackTo != name) cameBackTo = null
        // Keyed on the name: geometry restarts the pane poll, not this one.
        if (agentRequestsFor != name) startAgentRequestPolling(name)
        currentSession = name
        screenJob?.cancel()
        screenJob = viewModelScope.launch {
            var known: String? = _screen.value?.hash
            // The queue this poll holds (appd 3.29): echoed as `qheld`, so a frame
            // carries the queued items only when they changed.
            val queueFeed = ScreenQueueFeed()
            var backoff = 1000L
            // Which one it is, also once the list has it under another name or not at all.
            var whom = SentTo.of(name, _sessions.value)
            while (isActive) {
                val useForce = forceResize
                // The geometry travels either way; `live` is the separate claim.
                val ask = PaneLease.poll(wantCols, wantRows, liveView)
                // Sending `live=1` IS the claim, so the record of owing a release
                // is made here rather than on the answer: a request that goes out
                // and whose reply is lost still moved the owner's window.
                if (ask.live) leasedName = name
                val r = runCatching {
                    client.screen(
                        name = name,
                        cols = ask.cols,
                        rows = ask.rows,
                        live = ask.live,
                        knownHash = known,
                        waitMs = if (known == null) 0 else 25_000,
                        force = useForce,
                        queueHash = queueFeed.echo(),
                    )
                }
                r.onSuccess { answer ->
                    cameBackTo = null
                    SentTo.of(name, _sessions.value).let { if (it.born != null) whom = it }
                    val s = queueFeed.take(answer)
                    backoff = 1000L
                    // One shot: a forced resize must not keep renewing the lease
                    // on every subsequent poll, or its expiry can never fire.
                    if (useForce) forceResize = false
                    if (s.unchanged) {
                        known = s.hash
                        looked(name, _screen.value)
                        // Keep the size/attachment flags fresh even with no repaint.
                        _screen.value = _screen.value?.copy(
                            attachedClients = s.attachedClients,
                            sizeLeased = s.sizeLeased,
                            resizeBlocked = s.resizeBlocked,
                        )
                    } else {
                        looked(name, s)
                        _screen.value = s
                        known = s.hash
                        // Behind the Screen tab, a second per frame (PanePace).
                        PanePace.afterNewFrame(screenOnTab)
                    }
                }.onFailure { e ->
                    if (e is HuginnClient.HuginnException && e.code == 404) {
                        if (goesOn(name, whom)) return@launch
                        // The session died under the viewer — or the daemon cannot
                        // ADDRESS it, which is a different sentence and must not be
                        // reported as an ending. The UI collects this and navigates
                        // back either way; a screen it cannot fetch is no screen.
                        if (cameBackTo != name) _toast.value = sessionGoneWords(name, _sessions.value.map { it.name })
                        _sessionGone.value = name
                        return@launch
                    }
                    // Network blips are expected on a phone; back off instead of
                    // spinning, and never drop the screen already on display.
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(15_000)
                }
            }
        }
    }

    // ---- a background agent's permission requests (appd 3.20) -----------------
    //
    // No dialog on the pane, so they ride neither the screen poll nor the
    // registry's questions: their own small route, read every few seconds while a
    // session is open. They never make the session "need you" or hold a send.

    private val _agentRequests = MutableStateFlow<List<com.silencelen.huginn.data.AgentRequest>>(emptyList())
    val agentRequests: StateFlow<List<com.silencelen.huginn.data.AgentRequest>> = _agentRequests.asStateFlow()
    /** The daemon's word on an answer that did not land, by request id. */
    private val _agentRequestNotes = MutableStateFlow<Map<String, String>>(emptyMap())
    val agentRequestNotes: StateFlow<Map<String, String>> = _agentRequestNotes.asStateFlow()
    private val _agentRequestAnswering = MutableStateFlow<Set<String>>(emptySet())
    val agentRequestAnswering: StateFlow<Set<String>> = _agentRequestAnswering.asStateFlow()
    private var agentRequestJob: Job? = null
    private var agentRequestsFor: String? = null

    private fun startAgentRequestPolling(name: String) {
        agentRequestJob?.cancel()
        agentRequestsFor = name
        _agentRequests.value = emptyList()
        _agentRequestNotes.value = emptyMap()
        agentRequestJob = viewModelScope.launch {
            while (isActive) {
                awaitReady()
                runCatching { client.agentRequests(name) }.onSuccess { list ->
                    _agentRequests.value = list
                    val ids = list.map { it.id }.toSet()
                    _agentRequestNotes.value = _agentRequestNotes.value.filterKeys { it in ids }
                }
                delay(AGENT_REQUEST_POLL_MS)
            }
        }
    }

    private fun stopAgentRequestPolling() {
        agentRequestJob?.cancel()
        agentRequestJob = null
        agentRequestsFor = null
        _agentRequests.value = emptyList()
        _agentRequestNotes.value = emptyMap()
    }

    /** Allow or deny one background agent's request; a gone one drops quietly. */
    fun answerAgentRequest(name: String, r: com.silencelen.huginn.data.AgentRequest, allow: Boolean) {
        if (r.id in _agentRequestAnswering.value) return
        _agentRequestAnswering.value = _agentRequestAnswering.value + r.id
        viewModelScope.launch {
            runCatching { client.answerAgentRequest(name, r.id, allow, r.digest) }
                .onSuccess { result ->
                    when (result) {
                        com.silencelen.huginn.data.AgentRequestAnswer.OK,
                        com.silencelen.huginn.data.AgentRequestAnswer.GONE -> {
                            _agentRequests.value = _agentRequests.value.filterNot { it.id == r.id }
                            _agentRequestNotes.value = _agentRequestNotes.value - r.id
                        }
                        com.silencelen.huginn.data.AgentRequestAnswer.ON_PANE ->
                            _agentRequestNotes.value = _agentRequestNotes.value + (r.id to AgentRequestLabels.ON_PANE)
                        com.silencelen.huginn.data.AgentRequestAnswer.CHANGED ->
                            _agentRequestNotes.value = _agentRequestNotes.value + (r.id to AgentRequestLabels.CHANGED)
                    }
                }
                .onFailure { e ->
                    _agentRequestNotes.value = _agentRequestNotes.value + (r.id to LinkWords.of(e, "Could not answer"))
                }
            _agentRequestAnswering.value = _agentRequestAnswering.value - r.id
        }
    }

    fun stopScreenPolling(comesBack: Boolean = false) {
        stopAgentRequestPolling()
        screenJob?.cancel()
        screenJob = null
        currentSession = null
        forceResize = false
        // Live typing belongs to the visit, not to the app. A stale `true` here
        // would make the NEXT session's first poll claim its window unasked.
        liveView = false
        // Geometry belongs to the Screen tab of ONE session. Leaving it set
        // meant the next session opened was resized to the previous one's
        // grid even if its Screen tab was never opened.
        wantCols = null
        wantRows = null
        _screen.value = null
        // The history and its handles belong to the session being left.
        sessionLoads.stopHistory(comesBack)
        // Hand the pane size back so an attached laptop re-fits immediately
        // instead of waiting out the server-side lease — but ONLY if this phone
        // took it. Closing a session it merely read must put nothing on the wire.
        releaseLease()
    }

    /** Where the walk back through the session's history stands: the loading line, or the retry row. */
    val historyLoad: StateFlow<EarlierLoad> = sessionLoads.earlierLoad

    /**
     * The person's own messages over the whole session transcript, for the scroll
     * ruler (D3b); null until it lands and from a daemon older than the index.
     */
    val personIndex: StateFlow<com.silencelen.huginn.data.PersonIndex?> = sessionLoads.index

    /** The row [loadTranscriptUntil] asks the transcript list to show; handed back by [historyRevealed]. */
    val historyReveal: StateFlow<Reveal?> = sessionLoads.reveal

    /**
     * Loads the session's history until the index entry at [at] is on screen and
     * then shows its row (a tick of the ruler). See [EarlierPager.loadUntil].
     */
    fun loadTranscriptUntil(name: String, at: Long) {
        viewModelScope.launch { sessionLoads.loadUntil(name, at) }
    }

    fun historyRevealed(r: Reveal) = sessionLoads.revealed(r)

    /** The list could not find a jump's row: the quiet line says so ([historyMissed]). */
    fun historyNotShown(r: Reveal) = sessionLoads.notShown(r)

    /** The last ruler jump that did not show its row, for the quiet line over the list. */
    val historyMissed: StateFlow<Reveal?> = sessionLoads.missed

    /** The bottom of a detached window: a page below on its way, or the quiet retry row after one failed. */
    val historyLater: StateFlow<EarlierLoad> = sessionLoads.laterLoad

    /** Reads the page after the newest one on screen, for a window that no longer reaches the tail. */
    fun loadLaterTranscript(name: String, retry: Boolean = false) = sessionLoads.loadLater(name, retry)

    /** Where the session's window stops once it no longer reaches the live tail (D3b); null while it does. */
    val historyDetachedAt: StateFlow<Long?> = sessionLoads.detachedAt

    /** The list reports whether the reader is reading history rather than following the tail. */
    fun setTranscriptReading(on: Boolean) = sessionLoads.setReading(on)

    /** The pill while the window is detached: the tail read afresh in place of it. */
    fun transcriptBackToLatest() = sessionLoads.backToLatest()

    /** True while there is still conversation above what is on screen. */
    val hasEarlier: StateFlow<Boolean> = sessionLoads.history
        .map { (it?.windowStart ?: 0L) > 0L }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Reads the page before the oldest one on screen and puts it in front. See [SessionLoads.loadEarlier]. */
    fun loadEarlierTranscript(name: String, retry: Boolean = false) = sessionLoads.loadEarlier(name, retry)

    /** Whether [name] is still the session on screen — see [loadEarlierAgent]. */
    private fun stillReading(name: String): Boolean = pageStillWanted(name, currentSession)

    /** The conversation is back as it was left, further up than its newest: its list stays where it stood. */
    val historyStays: StateFlow<Boolean> = sessionLoads.stays

    /** Tails the session's Claude transcript: the structured conversation view. See [SessionLoads]. */
    fun startTranscriptPolling(name: String) = sessionLoads.startHistory(name)

    // --------------------------------------------------------- agent streams

    /**
     * The picked stream and its own cursors. See [AgentStream].
     *
     * The state machine is a plain object so it can be driven a step at a time by
     * a test; these flows are only what Compose reads off it. They are pushed
     * rather than derived because [AgentStream] is deliberately not observable —
     * it is a cursor pair, and making it a flow of itself would invite somebody to
     * treat a cursor as UI state.
     */
    private val stream = AgentStream()

    private val _selectedStream = MutableStateFlow<String?>(null)
    val selectedStream: StateFlow<String?> = _selectedStream.asStateFlow()

    /**
     * The PICKED agent's transcript, kept entirely apart from [transcript].
     *
     * A separate page rather than a filter on the main one, and that is the whole
     * design: the two describe different files, so the parent's byte offsets say
     * nothing about the agent's, and merging them would hand `mergeTranscriptPage`
     * two sequences of `seq` numbers that both start at 1. The MAIN page goes on
     * ticking while this one is on screen — reading an agent is looking more
     * closely at a session that is still going, not leaving it.
     */
    private val _agentPage = MutableStateFlow<TranscriptPage?>(null)
    val agentPage: StateFlow<TranscriptPage?> = _agentPage.asStateFlow()

    private val _streamNote = MutableStateFlow<String?>(null)
    val streamNote: StateFlow<String?> = _streamNote.asStateFlow()

    private val _streamsSupported = MutableStateFlow(true)
    val streamsSupported: StateFlow<Boolean> = _streamsSupported.asStateFlow()

    /** Every agent this session has spawned, for the picker strip. */
    val streamAgents: StateFlow<List<com.silencelen.huginn.data.AgentRun>> = sessionLoads.agents

    /** Whether the strip's `…` pill is unfolded. @see AgentStream.expanded */
    private val _streamsExpanded = MutableStateFlow(false)
    val streamsExpanded: StateFlow<Boolean> = _streamsExpanded.asStateFlow()

    private var agentStreamJob: Job? = null

    private fun publishStream() {
        _selectedStream.value = stream.selected
        _agentPage.value = stream.page
        _agentDetachedAt.value = stream.history.window.end
        _streamNote.value = stream.note
        _streamsSupported.value = stream.supported
        _streamsExpanded.value = stream.expanded
    }

    /** @param agentId null (or "main") for the session's own transcript. */
    fun selectStream(name: String, agentId: String?) {
        if (!stream.select(agentId)) return
        agentEarlier.reset()
        // A jump of the conversation still landing would wait for a list that is not on
        // screen, and hold up what the agent's list reports while it waits.
        sessionLoads.dropJump()
        publishStream()
        startAgentStreamPolling(name)
    }

    /**
     * Tails the picked agent, and only while one is picked.
     *
     * A SECOND loop rather than a branch inside [startTranscriptPolling], for the
     * reason [_agentPage] is a second page: the main tail must keep running
     * underneath it.
     */
    private fun startAgentStreamPolling(name: String) {
        agentStreamJob?.cancel()
        val picked = stream.selected ?: return
        agentStreamJob = viewModelScope.launch {
            awaitReady()
            while (isActive) {
                val coldRead = stream.history.cold
                runCatching { client.agentTranscript(name, picked, stream.history.tailFrom()) }
                    .onSuccess { if (stream.land(it, coldRead)) agentEarlier.reset() }
                    .onFailure { e ->
                        stream.fail((e as? HuginnClient.HuginnException)?.code, LinkWords.of(e, "This helper's conversation could not be loaded."))
                    }
                publishStream()
                // "Jump to latest" cuts the wait short (agentBackToLatest).
                withTimeoutOrNull(2500) { agentWake.receive() }
            }
        }
    }

    /**
     * The agents themselves, for the strip, once the history has answered.
     *
     * See [fetchStreamAgents] for why this is `all = true`, and [SessionLoads]
     * for why it waits.
     */
    fun startStreamAgentsPolling(name: String) = sessionLoads.startAgents(name)

    /** The strip, from what has landed, what is picked, and whether the pill is open. */
    fun streamItems(nowSec: Long): List<StreamPicker.Item> =
        stream.items(sessionLoads.agents.value, nowSec)

    fun toggleStreamsExpanded() {
        stream.toggleExpanded()
        publishStream()
    }

    /** Leaving the session: every stream handle goes with it. */
    fun stopStreamPolling() {
        agentStreamJob?.cancel(); agentStreamJob = null
        sessionLoads.stopAgents()
        stream.reset()
        agentEarlier.reset()
        publishStream()
    }

    /**
     * The picked agent's own history walk, the same rules as the session's
     * ([EarlierPager]): this page belongs to the session AND the agent that asked
     * for it, so every switch resets it and drops the page in flight.
     */
    private val agentEarlier = stream.history.pager(
        scope = viewModelScope,
        read = { offset, until ->
            client.agentTranscript(
                currentSession ?: error("no session open"),
                stream.selected ?: error("no agent picked"),
                offset = offset,
                until = until,
            )
        },
        // A daemon with the person's index ends a forward read at the last whole record.
        cuts = { sessionLoads.index.value != null },
        changed = { publishStream() },
    )
    val agentHistoryLoad: StateFlow<EarlierLoad> = agentEarlier.load

    /** The bottom of a detached agent window: a page below on its way, or the quiet retry row after one failed. */
    val agentHistoryLater: StateFlow<EarlierLoad> = agentEarlier.later

    private val _agentDetachedAt = MutableStateFlow<Long?>(null)

    /** Where the picked agent's window stops once it no longer reaches the agent's tail; null while it does. */
    val agentDetachedAt: StateFlow<Long?> = _agentDetachedAt.asStateFlow()

    private val agentWake = Channel<Unit>(Channel.CONFLATED)

    /** Reads the page after the newest one of a detached agent window, the same shape as [loadLaterTranscript]. */
    fun loadLaterAgent(name: String, retry: Boolean = false) {
        if (stream.selected == null || !stillReading(name)) return
        agentEarlier.loadLater(retry)
    }

    /** The list reports whether the reader is following the picked agent's tail. */
    fun setAgentReading(on: Boolean) {
        stream.history.reading = on
    }

    /** The pill on a detached agent window: the agent's tail read afresh, at once. */
    fun agentBackToLatest() {
        if (stream.history.backToLatest()) agentWake.trySend(Unit)
    }

    /** The picked agent's own history walk, the same shape as [loadEarlierTranscript]. */
    fun loadEarlierAgent(name: String, retry: Boolean = false) {
        if (stream.selected == null || !stillReading(name)) return
        agentEarlier.loadEarlier(retry)
    }

    /** The session a message goes to, by the name it has by then: it may be renamed here while the message waits. */
    private class Recipient(val to: SentTo, /** The message does not go at once. */ var waits: Boolean, val lines: HuginnClient.LinesThen) {
        var name by to::name
        /** Ended from here meanwhile. */
        var ended = false
    }

    /** Whom something is on its way to, until it has an answer. */
    private val waited = ArrayList<Recipient>()
    private fun recipient(name: String): Recipient {
        val to = SentTo.of(name, _sessions.value)
        val before = waited.filter { it.name == name && !it.ended }
        // Those are for one that had the name before it: it waits for none of them.
        val first = before.none { it.to.born == to.born || it.to.born == null || to.born == null }
        if (first && before.isNotEmpty()) presses.ended(sessionDraftKey(name))
        return Recipient(to, waits = !first, client.linesNow(name)).also { waited += it }
    }

    /**
     * Whether the session that [to] means is not there any more, by the answer [e] to what was sent there. The list says it: a page that is gone is a 404 as well, and so is one that only has
     * another name by now. Where this app knows already that the next one has its name, it does not matter what the answer is: that one's box is not for it.
     */
    private suspend fun hasEnded(to: Recipient, e: Throwable, padId: String?): Boolean {
        val known = _sessions.value.takeIf { to.to.nameTaken(it) }
        if (known == null && !SentTo.notThere(e)) return false
        val list = runCatching { fetchSessions(fresh = true) }.getOrNull() ?: known ?: return SentTo.replaced(e) || padId == null
        val now = if (SentTo.replaced(e) && to.to.born == null) null else to.to.nameIn(list)
        now?.let { to.name = it }
        return now == null
    }

    /** [text] was for the session [name], which has ended: no box has it back, and it stands in [notSent] instead. */
    private fun saysEnded(ticket: Long, name: String, text: String) {
        notSent.says("“$name” has ended. Not sent:", text)
        settleSend(ticket)
    }

    /** A message to the session [name] did not go, and that one is not on the screen: nobody sees its box there, nor the line over that. */
    private fun saysAway(name: String, e: Throwable) {
        _toast.value = if (e is HuginnClient.LeftAtPromptException || HuginnClient.arrivalUnknown(e)) "“$name”: ${_draftNotices.value[name]}" else "“$name”: ${HuginnClient.notSent(errText(e))}"
    }

    /** @param atScreen sent on the Screen tab, where the person sees what reads the pane, as it is now: see [sendTextNow]. */
    fun sendText(name: String, text: String, thenEnter: Boolean, atScreen: Boolean = false) {
        // ⚠ THE BOX EMPTIES NOW, NOT AFTER THE UPLOADS. Waiting with the text
        // still in it let a second tap send the same words again. See [SendPresses].
        // ⚠ AND THE STORED DRAFTS KEEP IT until the host takes it, written before
        // anything waits: see [UnsettledSends].
        val key = sessionDraftKey(name)
        val ticket = unsettled.open(key, text)
        val seen = if (atScreen) _screen.value else null
        // What is chosen beside a `!command` is for the next message: that one carries nothing but itself.
        val shell = com.silencelen.huginn.ui.ShellMode.isShellCommand(text)
        val padId = if (shell) null else takePadRef(ScratchpadRules.sessionRefKey(name))
        val to = recipient(name)
        presses.press(viewModelScope, key, clearDraft = { clearDraft(key); keepDrafts() }, withFiles = !shell) { files ->
            if (files.isNotEmpty()) to.waits = true
            val answered = Job()
            sendTextNow(to, text, thenEnter, ticket, seen, padId, slots.take(key, files), answered)
            // One after the other, as in [send].
            answered.join()
            waited -= to
        }
    }

    /** @param answered is completed when the server has the message, or the box has it back */
    private fun sendTextNow(to: Recipient, text: String, thenEnter: Boolean, ticket: Long, seen: Screen?, padId: String?, files: TakeResult, answered: CompletableJob) {
        val name = to.name
        // The staged attachments ride this message, same contract as a chat send:
        // consumed here (and only if staged for THIS session) so they cannot ride
        // twice or cross surfaces. Claude in the pane reads the paths like any file.
        //
        // composeMessage is :core's — the same join the desktop makes. It used to
        // be a hand-rolled "\n\n" here and again in sendNow, which is how the
        // marker join came to have three implementations and one separator rule.
        // A `!command` runs in the pane's shell (`:core` ShellMode): it carries
        // nothing but itself — no attachment markers, no page — and the send
        // flags it so the daemon types the `!` itself (appd 3.17).
        val shell = com.silencelen.huginn.ui.ShellMode.isShellCommand(text)
        val taken = if (shell) TakeResult(emptyList()) else files
        @Suppress("NAME_SHADOWING") val text = if (shell) text else composeMessage(text, taken.markers)
        // Sent WITHOUT the ones that failed, and they are named: refusing to send
        // because one upload of five failed costs the typed message too.
        AttachBatch.failureLine(taken.failed, taken.markers.size + taken.failed.size)
            ?.let { _toast.value = if (name == currentSession) it else "“$name”: $it" }
        if (text.isBlank() || to.ended) { dropSend(ticket, ScratchpadRules.sessionRefKey(name), padId.takeIf { !to.ended }); answered.complete(); return }
        // Kept as composed from here on, markers and all, as a refusal restores it.
        unsettled.update(ticket, text)
        keepDrafts()
        // The attached page, taken at the press so it rides ONE message. The daemon
        // composes the reference itself — the pane gets a path, not the page.
        // The box was emptied at the press. Clearing it again here wiped whatever
        // was typed while the uploads settled, without sending it.
        // From the Screen tab a line goes to the shell that was seen there, too ([HuginnClient.sendLine]). A `!` command, a
        // page and files are for Claude, wherever they are sent.
        val forThePane = seen != null && thenEnter && !shell && padId == null && taken.markers.isEmpty()
        viewModelScope.launch {
            runCatching {
                // Another session can have its name by the time something that had to wait goes, and it another one.
                to.to.sends(client, to.waits) { name, since ->
                    if (forThePane && !to.waits && since == null) client.sendLine(name, text, seen)
                    else if (forThePane) client.sendLine(name, text, seen, since, to.lines)
                    else client.sendKeys(
                        name,
                        text = text,
                        keys = if (thenEnter) listOf("Enter") else emptyList(),
                        scratchpadId = if (shell) null else padId,
                        shell = shell,
                        createdAt = since,
                    )
                }
            }.onSuccess { result ->
                @Suppress("NAME_SHADOWING") val name = to.name
                // A send into a BUSY session is queued and delivered at the next
                // turn boundary. Seeded from the send's own answer rather than
                // waited for from the first poll: two seconds of a composer that
                // emptied with no explanation is the whole complaint.
                settleSend(ticket)
                queuedDrafts.sent(name, text, result, System.currentTimeMillis())
                noteSend(name, result)
            }.onFailure {
                if (to.ended) return@onFailure dropSend(ticket, ScratchpadRules.sessionRefKey(to.name), null)
                // In its box the words, and the page, would be the next one's with that name.
                if (it !is HuginnClient.LeftAtPromptException && hasEnded(to, it, padId)) return@onFailure saysEnded(ticket, to.name, text)
                @Suppress("NAME_SHADOWING") val name = to.name
                // At a shell the text can be in the pane already: back in the box it would go twice. Said over the box, where it
                // stays: a toast about the next line would take its place at once.
                val left = it as? HuginnClient.LeftAtPromptException
                if (left != null) _draftNotices.value = _draftNotices.value + (name to SendQueue.leftAtPrompt(left.how, text, errText(it.cause ?: it)))
                // It is back in the box, and this has to be read before it is sent again: a toast is gone by then.
                else if (HuginnClient.arrivalUnknown(it)) _draftNotices.value = _draftNotices.value + (name to it.message.orEmpty())
                else if (name == currentSession) _toast.value = errText(it)
                if (name != currentSession) saysAway(name, it)
                // A refused send hands everything back: the composer was emptied
                // on press, so without this the text and the attached page existed
                // nowhere but a toast. Appended, never clobbered — newer typing
                // outranks the restore, same as the chat path.
                if (left == null) restoreDraft(sessionDraftKey(name), text)
                settleSend(ticket)
                restorePadRef(ScratchpadRules.sessionRefKey(name), padId)
            }
        }.invokeOnCompletion { answered.complete() }
    }

    // ------------------------------------------------------- the send queue
    //
    // The daemon holds a session send until the turn it would land in has ended.
    // Everything here is about SAYING SO: the facts were already on the wire and
    // no client read any of them, so a queued message read as a lost one.

    private val _typing = MutableStateFlow<Map<String, com.silencelen.huginn.data.TypingState>>(emptyMap())

    /** What the daemon is holding, per session. Absent means nothing is waiting. */
    val typing: StateFlow<Map<String, com.silencelen.huginn.data.TypingState>> = _typing.asStateFlow()

    /** The composer's one-line status for a session, or null. */
    fun queueNote(name: String): String? = SendQueue.note(_typing.value[name])

    private val _draftNotices = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * ⚠⚠ D-7 / DECISION 59, per session. "Your message was sent into text someone
     * was still typing" — absent almost always.
     *
     * The draft hold has a ceiling (60 s after the last live-view keystroke) and
     * when it is reached the queued message is pasted in front of the draft and
     * both are submitted as one prompt. Every client's account of that used to be
     * the queued line quietly disappearing. The daemon reports it now — on the
     * send's own answer when the delivery was synchronous, on `/typing`
     * otherwise — and this is where the reader is told.
     *
     * The same line says it when a text went to a shell and is not through there ([sendTextNow]).
     *
     * Cleared by [dismissDraftNotice] or by the next send into that session.
     */
    val draftNotices: StateFlow<Map<String, String>> = _draftNotices.asStateFlow()

    fun draftNotice(name: String): String? = _draftNotices.value[name]

    fun dismissDraftNotice(name: String) {
        if (name !in _draftNotices.value) return
        _draftNotices.value = _draftNotices.value - name
    }

    /**
     * The merge instants already reported, so the SAME one is not raised again on
     * every poll — the daemon keeps `intoDraft` for an hour on purpose, so that a
     * phone which was asleep still sees it, which means it is read repeatedly by
     * design.
     */
    private val draftNoticeAt = mutableMapOf<String, Long>()

    private fun noteIntoDraft(name: String, into: com.silencelen.huginn.data.IntoDraft?) {
        val at = into?.at ?: return
        if (at <= 0 || draftNoticeAt[name] == at) return
        val words = SendQueue.draftNotice(into) ?: return
        draftNoticeAt[name] = at
        _draftNotices.value = _draftNotices.value + (name to words)
    }

    private fun setTyping(name: String, state: com.silencelen.huginn.data.TypingState?) {
        _typing.value = _typing.value.toMutableMap().apply {
            if (state == null) remove(name) else put(name, state)
        }
    }

    private fun noteSend(name: String, result: com.silencelen.huginn.data.SendKeysResult) {
        // A new send supersedes the last notice: what the reader needs is where
        // THIS message went, not a standing strip about the previous one.
        dismissDraftNotice(name)
        setTyping(name, SendQueue.seed(result))
        // ⚠ NOT GATED ON `landed`. A delivery that went into somebody's draft IS
        // delivered — on top of something — so the synchronous case, which is the
        // one the sender is standing there watching, has nothing queued at all.
        noteIntoDraft(name, result.intoDraft)
    }

    private var typingJob: Job? = null

    /**
     * Follows the queue until it drains. LIFECYCLE-SCOPED by its caller.
     *
     * The REQUEST is made only while something is actually waiting — an idle
     * session must not cost a round trip every two seconds for an answer that is
     * always zero — but the loop itself keeps ticking, because the next send can
     * queue at any moment and a poll that stopped for good would never notice.
     */
    fun startTypingPolling(name: String) {
        typingJob?.cancel()
        typingJob = viewModelScope.launch {
            awaitReady()
            // Once in any case: one the server is not sure of counts nowhere.
            var first = true
            while (isActive) {
                // What the row says waits was sent before this, or from somewhere else.
                if (first || (_typing.value[name]?.queued ?: 0) > 0 || (sessions.value.firstOrNull { it.name == name }?.pendingSends ?: 0) > 0 || queuedDrafts.waits(name)) {
                    val asked = System.currentTimeMillis()
                    runCatching { client.typingStatus(name) }
                        .onSuccess { st ->
                            first = false
                            queuedDrafts.holds(name, st, asked)
                            // DRAINED CLEARS IT. A state with nothing queued and no
                            // error is the absence of a queue, not a queue of zero,
                            // and keeping the row would leave "(0 waiting)" under a
                            // composer that is working perfectly.
                            // ⚠ BEFORE THE STATE IS DROPPED. A drained queue is
                            // cleared below, and `intoDraft` rides on exactly that
                            // answer — reading it after would read it off nothing.
                            if (SendQueue.draftNoticeReady(st)) noteIntoDraft(name, st.intoDraft)
                            setTyping(name, st.takeIf { SendQueue.note(it) != null })
                        }
                }
                delay(2_000)
            }
        }
    }

    fun stopTypingPolling() {
        typingJob?.cancel()
        typingJob = null
    }

    // ------------------------------------------------ live typing (ordered)
    //
    // One queue, one drainer. viewModelScope runs on the main dispatcher, so
    // enqueue and drain never race; the drainer merges bursts into single
    // requests and sends them SEQUENTIALLY — the per-keystroke launch it
    // replaces could reorder characters in flight.
    /**
     * Queued keystrokes, each tagged with the session it was typed into.
     *
     * The tag is the whole point. The drainer used to capture `name` from
     * whichever call happened to start it, while later calls enqueued into this
     * same deque and returned early because a drainer was already running — so
     * typing in session A, switching to B, and typing again sent B's keystrokes
     * into A's pane. Arbitrary text into the wrong live Claude Code session,
     * which can answer a prompt or run something the reader never saw.
     */
    private val liveOps = ArrayDeque<Pair<String, LiveInput.Op>>()
    private var liveDrainer: Job? = null

    /**
     * Set when the session being viewed stops existing, so the UI can close its
     * view instead of leaving the reader on a dead screen.
     */
    private val _sessionGone = MutableStateFlow<String?>(null)
    val sessionGone: StateFlow<String?> = _sessionGone.asStateFlow()
    fun sessionGoneHandled() { _sessionGone.value = null }

    /** The open session has another name, which this app has not given it: the one it had, and the one it has. */
    private val _sessionRenamed = MutableStateFlow<Pair<String, String>?>(null)
    val sessionRenamed: StateFlow<Pair<String, String>?> = _sessionRenamed.asStateFlow()
    fun sessionRenamedHandled() { _sessionRenamed.value = null }

    /**
     * Suggested next messages for the open session. Fetched when a turn ends —
     * detected as the transcript growing while the session is not running — and
     * cleared the moment a new turn starts, because suggestions for the previous
     * reply are stale the instant there is a newer one coming.
     */
    private val _suggestions = MutableStateFlow<List<String>>(emptyList())
    val suggestions: StateFlow<List<String>> = _suggestions.asStateFlow()
    private var suggestedForOffset = -1L
    private var suggestJob: Job? = null

    fun maybeSuggest(name: String, page: TranscriptPage?, working: Boolean) {
        if (working) {
            if (_suggestions.value.isNotEmpty()) _suggestions.value = emptyList()
            return
        }
        val offset = page?.nextOffset ?: return
        if (offset == suggestedForOffset || suggestJob?.isActive == true) return
        suggestedForOffset = offset
        suggestJob = viewModelScope.launch {
            runCatching { client.sessionSuggestions(name) }
                .onSuccess { _suggestions.value = it.suggestions }
                .onFailure { /* suggestions are a nicety; silence is the right failure */ }
        }
    }

    /** The chat-side twin of [maybeSuggest]; same flow, same rules. */
    fun maybeSuggestChat(id: String, page: TranscriptPage?, busy: Boolean) {
        if (busy) {
            if (_suggestions.value.isNotEmpty()) _suggestions.value = emptyList()
            return
        }
        val offset = page?.nextOffset ?: return
        if (offset == suggestedForOffset || suggestJob?.isActive == true) return
        suggestedForOffset = offset
        suggestJob = viewModelScope.launch {
            runCatching { client.chatSuggestions(id) }
                .onSuccess { _suggestions.value = it.suggestions }
                .onFailure { /* suggestions are a nicety; silence is the right failure */ }
        }
    }

    fun renameChat(id: String, title: String) {
        viewModelScope.launch {
            runCatching { client.renameChat(id, title.trim()) }
                .onSuccess { refreshChats(); openChat(id) }
                .onFailure { _toast.value = errText(it) }
        }
    }

    fun clearSuggestions() {
        suggestJob?.cancel()
        _suggestions.value = emptyList()
        suggestedForOffset = -1L
    }

    /** Host-side automatic account rotation. */
    private val _autoswitch = MutableStateFlow<Autoswitch?>(null)
    val autoswitch: StateFlow<Autoswitch?> = _autoswitch.asStateFlow()

    fun refreshAutoswitch() {
        viewModelScope.launch {
            runCatching { client.autoswitch() }.onSuccess { _autoswitch.value = it }
        }
    }

    fun setAutoswitch(on: Boolean) {
        viewModelScope.launch {
            runCatching { client.setAutoswitch(on) }
                .onSuccess {
                    _autoswitch.value = (_autoswitch.value ?: Autoswitch()).copy(enabled = it.enabled)
                    _toast.value = if (it.enabled)
                        "Huginn switches accounts when one is nearly used up"
                    else "Automatic switching off"
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    fun sendLive(name: String, op: LiveInput.Op) {
        liveOps.addLast(name to op)
        if (liveDrainer?.isActive == true) return
        liveDrainer = viewModelScope.launch {
            // A beat for the burst to accumulate: keystrokes arrive faster than
            // round trips complete, and merging them is the point.
            delay(15)
            while (liveOps.isNotEmpty()) {
                val batch = liveOps.toList()
                liveOps.clear()
                // Split into runs of consecutive ops for the SAME session, then
                // merge within each run. Merging across the boundary would fuse
                // two sessions' keystrokes into one string; sending the whole
                // batch to one name would deliver them to the wrong pane.
                var i = 0
                while (i < batch.size) {
                    val target = batch[i].first
                    var j = i
                    while (j < batch.size && batch[j].first == target) j++
                    val ops = LiveInput.merge(batch.subList(i, j).map { it.second })
                    for (m in ops) {
                        runCatching {
                            when (m) {
                                is LiveInput.Op.Text -> client.sendKeys(target, text = m.text)
                                is LiveInput.Op.Key -> client.sendKeys(target, keys = m.keys)
                            }
                        }.onFailure { _toast.value = errText(it) }
                    }
                    i = j
                }
            }
        }
    }

    fun sendKeys(name: String, keys: List<String>) {
        viewModelScope.launch {
            runCatching { client.sendKeys(name, keys = keys) }
                .onFailure { _toast.value = errText(it) }
        }
    }

    private val _questionEnds = MutableStateFlow<Map<String, QuestionEnds>>(emptyMap())

    /** What became of each session's questions that ended by themselves. */
    val questionEnds: StateFlow<Map<String, QuestionEnds>> = _questionEnds.asStateFlow()

    private fun questionEnds(name: String, what: (QuestionEnds) -> QuestionEnds) = _questionEnds.update { all ->
        val was = all[name] ?: QuestionEnds()
        what(was).let { if (it == was) all else all + (name to it) }
    }

    /** What the server says of [name]'s questions now. For every answer of it, also one without news: that a question still stands is one. */
    private fun looked(name: String, s: Screen?) {
        if (s != null) questionEnds(name) { it.sees(PromptGate.cardQuestion(s.questions), ServerClock.app.nowMs(), s.questionsOver, s.questions) }
    }

    /** The sessions to one of whose questions an answer is on its way. */
    private val _questionsAnswering = MutableStateFlow<Set<String>>(emptySet())
    val questionsAnswering: StateFlow<Set<String>> = _questionsAnswering.asStateFlow()

    fun closeQuestionEnd(name: String) = questionEnds(name) { it.closed() }

    suspend fun wholePlan(name: String, q: com.silencelen.huginn.data.SessionQuestion) = client.wholePlan(name, q.id)

    /**
     * Answers a registry question from the compact card (2026-10-23, decision 23
     * re-opened): one request by id, through Claude Code's own hook, with the
     * question's fingerprint so the host refuses an answer for a request that has
     * since changed. A refusal is a sentence in the toast; `unbound` names the
     * Screen tab, which is where the dialog can still be answered by hand.
     */
    fun answerQuestion(name: String, q: com.silencelen.huginn.data.SessionQuestion, body: kotlinx.serialization.json.JsonObject) {
        val fp = q.fingerprint
        if (fp.isNullOrEmpty()) { _toast.value = "This question cannot be answered safely from here. Answer it on the Screen tab."; return }
        // One at a time, as on the desktop: a second press is an answer to what the first one has answered.
        if (name in _questionsAnswering.value) return
        _questionsAnswering.update { it + name }
        viewModelScope.launch {
            runCatching { client.answerQuestion(name, q.id, body, fp) }
                .onSuccess { r ->
                    if (r.ok) {
                        clearQuestionDraft(q.id)                 // answered — drop the draft
                        questionEnds(name) { it.answered(q) }
                    } else {
                        if (r.over) clearQuestionDraft(q.id)
                        val late = if (r.over) (_questionEnds.value[name] ?: QuestionEnds()).refused(q, ServerClock.app.nowMs(), r) else null
                        if (late != null) questionEnds(name) { late }
                        else _toast.value = if (r.reason == "unbound") "Answer it on the Screen tab — ${r.error ?: "the hook did not take it"}"
                        else r.error ?: "The question is over. Look at the session."
                    }
                }
                .onFailure { _toast.value = errText(it) }
            _questionsAnswering.update { it - name }
        }
    }

    /**
     * The older client half of `POST /answer` (a pane row by number). No card
     * calls this or [answerPrompt] since decision 23 — the compact card answers
     * through [answerQuestion] — but the lock-screen notification buttons still
     * answer through their OWN client in `AnswerReceiver` (a broadcast receiver
     * has no view model), and these keep the fingerprint rule, the 409
     * vocabulary and the toast wording in one place.
     */
    fun answerPromptMulti(name: String, options: List<Int>, fingerprint: String?) {
        viewModelScope.launch {
            runCatching { client.answerPromptMulti(name, options, fingerprint) }
                .onSuccess { r ->
                    _toast.value = if (r.ok) "Answered: ${r.labels?.joinToString(", ") ?: options.joinToString(", ")}"
                    else r.error ?: "Could not answer"
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Answers a detected choice prompt through the GUARDED endpoint.
     *
     * This used to type the bare digit with sendKeys — no fingerprint, no check —
     * while the lock-screen notification used the guarded path. Exactly backwards:
     * the host refuses a stale answer precisely because the pane can move on
     * between being read and being typed into, and the in-app card is the MOST
     * exposed to that, since it renders a polled screen that may be seconds old.
     * A digit landing in a prompt the reader never saw can accept something they
     * never agreed to, which is the whole reason the guard exists.
     */
    fun answerPrompt(name: String, number: Int, fingerprint: String? = null) {
        viewModelScope.launch {
            runCatching { client.answerPrompt(name, number, fingerprint) }
                .onSuccess { r ->
                    // 409 arrives as a failure; a false `ok` is the host declining
                    // for its own reason. Either way the reader is told, rather
                    // than left believing a tap landed.
                    if (!r.ok) _toast.value = r.error ?: "The question is over. Look at the session."
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    // --------------------------------------------------------------- chat

    private val _chatPage = MutableStateFlow<TranscriptPage?>(null)
    val chatPage: StateFlow<TranscriptPage?> = _chatPage.asStateFlow()

    private val _chatMode = MutableStateFlow("ask")
    val chatMode: StateFlow<String> = _chatMode.asStateFlow()

    /**
     * Whether this chat HAS HISTORY — the daemon's pin condition, and what
     * decides which model rows its menu may offer. Optimistically true once a
     * send is in flight; staying true a moment too long only narrows a menu,
     * where the opposite offers rows the daemon will 409.
     */
    private val _chatStarted = MutableStateFlow(false)
    val chatStarted: StateFlow<Boolean> = _chatStarted.asStateFlow()

    /**
     * A LOCAL chat's pre-first-token cue: the silence is the model LOADING —
     * up to ~30s cold — not a hang. Set at send, cleared by the first token.
     */
    private val _chatWaking = MutableStateFlow(false)
    val chatWaking: StateFlow<Boolean> = _chatWaking.asStateFlow()

    /**
     * Whether the open chat is a finished Round run.
     *
     * Read from the chat's own meta, NOT from the chats list: a Round's runs are
     * deliberately absent from that list, so looking them up there would find
     * nothing and every sealed run would render as still open.
     */
    private val _chatSealed = MutableStateFlow(false)
    val chatSealed: StateFlow<Boolean> = _chatSealed.asStateFlow()

    private val _chatModel = MutableStateFlow<String?>(null)
    val chatModel: StateFlow<String?> = _chatModel.asStateFlow()

    private val _chatEffort = MutableStateFlow<String?>(null)
    val chatEffort: StateFlow<String?> = _chatEffort.asStateFlow()

    /** The open chat's fast-mode choice: null is the host default (appd 3.14.0). */
    private val _chatFast = MutableStateFlow<Boolean?>(null)
    val chatFast: StateFlow<Boolean?> = _chatFast.asStateFlow()

    private val _chatTitle = MutableStateFlow<String?>(null)
    val chatTitle: StateFlow<String?> = _chatTitle.asStateFlow()

    private val _streamingText = MutableStateFlow<String?>(null)
    val streamingText: StateFlow<String?> = _streamingText.asStateFlow()

    private val _written = MutableStateFlow(Written())
    /** What is finished of the open chat's answer, and not in its page yet. */
    val written: StateFlow<Written> = _written.asStateFlow()

    private val _activeTool = MutableStateFlow<String?>(null)
    val activeTool: StateFlow<String?> = _activeTool.asStateFlow()

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    /**
     * Why the chat transcript could not be loaded, when it could not.
     *
     * Every failure used to render the pristine "Ask mode / Act mode" empty state,
     * so a timeout on a chat with months of history looked exactly like a chat that
     * had never run — the worst possible confusion, because it reads as data loss.
     */
    private val _chatError = MutableStateFlow<String?>(null)
    val chatError: StateFlow<String?> = _chatError.asStateFlow()

    /**
     * The daemon has no transcript for a chat that HAS run: Claude Code swept it.
     *
     * A separate fact from [chatError], because it is not a failure and there is
     * nothing to retry — and a separate fact from an empty page, because a chat
     * that never ran is empty too and means the opposite thing. See [chatEmptyCopy].
     */
    private val _chatGone = MutableStateFlow(false)
    val chatGone: StateFlow<Boolean> = _chatGone.asStateFlow()

    /** The open chat's own record, read when it is opened and whenever a run of it ends: its page does not say where somebody stopped it. */
    private val _chatRecord = MutableStateFlow<ChatDetail?>(null)
    val chatRecord: StateFlow<ChatDetail?> = _chatRecord.asStateFlow()

    private var streamJob: Job? = null
    private var chatPollJob: Job? = null

    /**
     * The chat this view model is addressing. Set SYNCHRONOUSLY at the top of
     * [openChat], before its first suspension, so a teardown arriving from the
     * outgoing screen's recomposition can tell whether it is still the one on
     * screen — see [detachStream].
     */
    private var openChatId: String? = null

    /**
     * What the open chat's Claude is asking (appd 3.17): `session` requests,
     * seeded from the chat's record, kept current by the stream's `questions`
     * frames and re-read when a run ends.
     */
    private val _chatQuestions = MutableStateFlow<List<com.silencelen.huginn.data.SessionQuestion>>(emptyList())
    val chatQuestions: StateFlow<List<com.silencelen.huginn.data.SessionQuestion>> = _chatQuestions.asStateFlow()
    private val _chatQuestionNote = MutableStateFlow<String?>(null)
    val chatQuestionNote: StateFlow<String?> = _chatQuestionNote.asStateFlow()
    private val _chatQuestionAnswering = MutableStateFlow(false)
    val chatQuestionAnswering: StateFlow<Boolean> = _chatQuestionAnswering.asStateFlow()

    /**
     * Answers one of the chat's questions through `POST /v1/chats/:id/questions/:qid`
     * with its fingerprint. A session request's create refusal comes back with
     * the question still waiting: the card stays, the note says why, the name
     * can be changed and Start pressed again. On a start, the sessions list is
     * refreshed so the new session shows at once.
     */
    fun answerChatQuestion(id: String, q: com.silencelen.huginn.data.SessionQuestion, body: kotlinx.serialization.json.JsonObject) {
        val fp = q.fingerprint
        if (fp.isNullOrEmpty()) { _toast.value = "This cannot be answered safely from here. Open the chat again and look once more."; return }
        if (_chatQuestionAnswering.value) return
        _chatQuestionAnswering.value = true
        _chatQuestionNote.value = null
        viewModelScope.launch {
            runCatching { client.answerChatQuestion(id, q.id, body, fp) }
                .onSuccess { r ->
                    val waiting = r.question
                    when {
                        r.ok -> {
                            clearQuestionDraft(q.id)
                            _chatQuestions.value = _chatQuestions.value.filterNot { it.id == q.id }
                            if (r.started == true) { refreshSessions(); _toast.value = "Started ${r.name ?: "the session"}" }
                        }
                        waiting != null -> {
                            _chatQuestions.value = _chatQuestions.value.map { if (it.id == q.id) waiting else it }
                            _chatQuestionNote.value = r.error ?: "The session could not be created."
                        }
                        else -> {
                            if (r.reason == "gone" || r.reason == "changed") {
                                clearQuestionDraft(q.id)
                                _chatQuestions.value = _chatQuestions.value.filterNot { it.id == q.id }
                            }
                            _chatQuestionNote.value = r.error ?: "It was answered or withdrawn in the meantime."
                        }
                    }
                }
                .onFailure { _chatQuestionNote.value = errText(it) }
            _chatQuestionAnswering.value = false
        }
    }

    fun openChat(id: String) {
        if (id != openChatId) {
            // ⚠ The one before may be at work: followed on, its answer was written into this one.
            letGo()
            underWay[id]?.let { streamJob = it.job; _chatSending.value = it.message; _sending.value = true }
        }
        openChatId = id
        _chatPage.value = null
        _chatQuestions.value = emptyList()
        _chatQuestionNote.value = null
        _streamingText.value = null
        _written.value = Written()
        _activeTool.value = null
        _chatError.value = null
        _chatGone.value = false
        _chatRecord.value = null
        // The model menu must reflect which machines serve RIGHT NOW.
        refreshModels()
        readChat(id)
    }

    /**
     * The meta and the history TOGETHER, shown meta first: see openChatReads.
     *
     * @param unread it is open already, and its meta cannot be read just now: what is known of it stays
     */
    private fun readChat(id: String, unread: (() -> Unit)? = null) {
        chatPollJob?.cancel()
        var asked = _written.value
        chatPollJob = viewModelScope.openChatReads(
            client = client,
            id = id,
            applyMeta = read@{ meta ->
                if (meta == null && unread != null) return@read unread()
                if (openChatId == id) _chatRecord.value = meta
                cameOf(id, meta)
                // Another one may be on the screen by now, and this is not its mode, its name or its run.
                if (openChatId == id) {
                    _chatMode.value = meta?.mode ?: "ask"
                    _chatModel.value = meta?.model
                    _chatStarted.value = (meta?.turns ?: 0) > 0 || meta?.claudeSessionId != null
                    _chatEffort.value = meta?.effort
                    _chatFast.value = meta?.fast
                    _chatTitle.value = meta?.title
                    _chatSealed.value = meta?.closed == true
                    _chatQuestions.value = meta?.questions.orEmpty()
                    // It may have been given up while the link was gone.
                    reattachPlan(meta)?.let { plan ->
                        _written.value = _written.value.again("", plan.seed, next = Written.nextBegan(_chatPage.value?.events.orEmpty(), meta?.messages.orEmpty()))
                        asked = _written.value
                    }
                    attachIfRunning(id, meta)
                }
            },
            // A chat that has never run has no transcript yet; that is not an error.
            applyPage = { landChatPage(it, asked) },
        )
    }

    /**
     * Opens [id] unless this view model already addresses it: what a chat screen
     * calls on entry, so it loads however it was reached. See [chatOpenWanted].
     */
    fun ensureChatOpen(id: String) {
        if (chatOpenWanted(id, openChatId)) openChat(id)
    }

    /**
     * Looks every few seconds, and at once, whether the chat [id] has gone on on another device: nothing else tells of that. It asks only for what came after its page.
     * For as long as it can be seen: whoever starts this ends it.
     */
    fun looksAfterChat(id: String): Job = viewModelScope.launch {
        // Somebody is back: the connection may have died while the phone slept, and that is found out only after a minute.
        followAfresh(id)
        var read: Pair<TranscriptPage, Any>? = null
        var unread = false
        var over: Job? = null
        while (true) {
            val page = _chatPage.value
            if (page != null && openChatId == id) {
                fun followed() = _sending.value || streamJob?.isActive == true
                val now = runCatching { client.chatTranscript(id, offset = page.nextOffset) }.getOrNull()
                // The same where it is found to be over a second time, and what follows it has not said so.
                over = streamJob?.takeIf { now?.running == false && it.isActive }.also { if (it != null && it === over) followAfresh(id) }
                // What was read or sent in the meantime is newer than that.
                if (now != null && openChatId == id && _chatPage.value === page && (unread || ChatWentOn.since(page, now, followed()))) {
                    val why = Triple(now.nextOffset, now.running, ChatWentOn.waiting(now.events))
                    // It was read for that already, and there is nothing more to it.
                    if (unread || read?.let { (of, what) -> of !== page && what == why } != true) {
                        read = page to why; unread = false
                        if (followed()) loadChatTranscript(id) else readChat(id) { unread = true }
                    }
                }
            }
            delay(CHAT_LOOK_MS)
        }
    }

    /** Follows the run of the chat [id] over another connection, where it is followed. What carries a message goes on. */
    private fun followAfresh(id: String) {
        val job = streamJob?.takeIf { openChatId == id && it.isActive && underWay[id]?.job !== it } ?: return
        job.cancel()
        streamJob = viewModelScope.launch { resumeIfStillRunning(id) }
    }

    /** Follows an in-flight run, seeding the bubble with what it has already said. */
    private fun attachIfRunning(id: String, meta: ChatDetail?) {
        val plan = reattachPlan(meta) ?: return
        _streamingText.value = plan.seed
        _sending.value = true
        collect(id, client.streamChat(id, since = plan.since))
    }

    /** Reads the page of [id] again, where that is the one on the screen. */
    private fun loadChatTranscript(id: String) {
        if (id != openChatId) return
        chatPollJob?.cancel()
        chatPollJob = viewModelScope.launch { val asked = _written.value; landChatPage(runCatching { client.chatTranscript(id) }, asked) }
    }

    /** What was sent last, until the chat's page has it. */
    private val _chatSending = MutableStateFlow<SendingMessage?>(null)
    val chatSending: StateFlow<SendingMessage?> = _chatSending.asStateFlow()

    private class UnderWay(val job: Job, val message: SendingMessage)

    /**
     * What carries a message that the server has not answered yet, by its chat. ⚠ IT GOES ON, whatever is open by then: given up with the screen, the message was
     * neither sent nor in any box. Its chat opened again, it is what is followed there.
     */
    private val underWay = HashMap<String, UnderWay>()

    /** Nothing is followed any more on the screen. */
    private fun letGo() {
        streamJob?.let { job -> if (underWay.values.none { it.job === job }) job.cancel() }
        streamJob = null
        _sending.value = false
        _chatWaking.value = false
        _streamingText.value = null
        _written.value = Written()
        _activeTool.value = null
    }

    /**
     * [words] about the chat [id], with its name where another one is on the screen, or none. Of a message that is [back] in its box there
     * they say that it was not sent, as nobody sees that.
     */
    private fun saidOf(id: String, words: String, back: Boolean = false): String =
        if (id == openChatId) words
        else "“${titleOf(id) ?: "Chat"}”: ${if (back) HuginnClient.notSent(words) else words}"

    private fun titleOf(id: String): String? = _chats.value.firstOrNull { it.id == id }?.title?.takeIf { it.isNotBlank() }

    /** The open chat's page has been read. */
    private fun sentIs(page: TranscriptPage) { _chatSending.value?.let { if (it.chatId == openChatId) _chatSending.value = it.after(page, running = _sending.value) } }

    /** The record of the chat [id] was read. Where it says what came of the message on its way, that one is not on its way any more. */
    private fun cameOf(id: String, meta: ChatDetail?) {
        // While the server has not answered, the same words in there are of an earlier one.
        if (underWay.containsKey(id)) return
        _chatSending.value?.let { if (it.chatId == id && ChatStops.over(meta?.messages.orEmpty(), it.text)) _chatSending.value = null }
    }

    /** A history read's outcome, onto the open chat: the page, or what its absence means. @param asked what was finished of the answer as it was asked for */
    private fun landChatPage(read: Result<TranscriptPage>, asked: Written = Written()) {
        read.onSuccess { page ->
            // The list keeps its place by the rows' numbers, and a page begins with 1 wherever its first row stands in the chat.
            _chatGone.value = false; _chatPage.value = page.copy(events = PageNumbers.goOn(_chatPage.value?.events.orEmpty(), page.events)); _chatError.value = null
            _written.value = _written.value.landed(page.events, asked)
            sentIs(page)
        }
            .onFailure { e ->
                // A cancellation is this job being replaced or the screen
                // going away, not a chat that would not load. Drawn as one,
                // it opened a perfectly good chat under "Could not load this
                // conversation / StandaloneCoroutine was cancelled".
                if (e is CancellationException) return@onFailure
                // 409 is the only failure that means the daemon has nothing to
                // GIVE. Anything else is a failure to read history that exists,
                // and must not be drawn as its absence.
                //
                // ⚠ AND 409 IS TWO FACTS. The route answers it both for
                // "chat has not run yet" and for "transcript not found for this
                // chat" — the second being Claude Code having swept its own
                // JSONL, which is what a 53-day-old chat hits. Whether this is
                // an absence or a loss is decided by whether the chat ever ran.
                val refused = e is HuginnClient.HuginnException && e.code == 409
                if (_chatPage.value == null) {
                    if (refused) {
                        _chatPage.value = TranscriptPage()
                        _chatGone.value = chatMessagesGone(_chatStarted.value, true)
                    } else {
                        _chatError.value = errText(e)
                        if (e is HuginnClient.HuginnException && e.code == 404) _chatMissing.value = openChatId
                    }
                }
            }
    }

    /** Retries the transcript load after a failure the user can see. */
    fun retryChatTranscript(id: String) {
        _chatError.value = null
        _chatGone.value = false
        loadChatTranscript(id)
    }

    fun setChatOptions(
        id: String,
        model: String? = null,
        effort: String? = null,
        mode: String? = null,
        fast: com.silencelen.huginn.data.ChatFast? = null,
    ) {
        viewModelScope.launch {
            runCatching { client.updateChat(id, model = model, effort = effort, mode = mode, fast = fast) }
                .onSuccess {
                    _chatMode.value = it.mode
                    _chatModel.value = it.model
                    _chatEffort.value = it.effort
                    _chatFast.value = it.fast
                    refreshChats()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * @param host a device id, or null for this host.
     *
     * The daemon refuses at CREATION if that machine is asleep or too narrowly
     * scoped, and its refusal names which — so it is surfaced as-is rather than
     * being rewritten into something vaguer here.
     */
    /**
     * Carries on from a finished Round, in a fresh chat.
     *
     * Same mode, same machine, same model as the Round, because acting on its
     * report means doing the thing it was watching — on the box it was watching.
     * The report lands as a DRAFT, never a sent message: a Round can be `act`, and
     * sending on a tap meant to read something would start unattended work.
     */
    fun continueRound(round: com.silencelen.huginn.data.Round, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            awaitReady()
            runCatching {
                client.createChat(
                    mode = round.mode,
                    model = round.model,
                    effort = round.effort,
                    host = round.host.takeIf { it != "local" },
                )
            }.onSuccess { c ->
                setDraft(chatDraftKey(c.id), followUpDraft(round))
                refreshChats()
                onCreated(c.id)
            }.onFailure { _toast.value = errText(it) }
        }
    }

    fun newChat(mode: String, host: String? = null, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { client.createChat(mode, host = host) }
                .onSuccess { refreshChats(); onCreated(it.id) }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * A chat on a serving machine, in one tap: the model row IS the machine
     * choice, and the daemon forces ask. The refusal (machine just went
     * offline) surfaces as-is — it names the machine since appd 2.78.0.
     */
    /**
     * The user-driven half of the conduits: the local conversation lands as a
     * DRAFT in a NEW Claude chat, for the person to read, edit and send. The
     * local chat is untouched — its transcript lives on its machine.
     */
    fun escalateLocalChat(onOpened: (String) -> Unit) {
        val label = ModelLabels.model(_chatModel.value, _models.value)
        val turns = (_chatPage.value?.events ?: emptyList())
            .filter { (it.kind == "user" || it.kind == "assistant") && !it.sidechain }
            .mapNotNull { e -> e.text?.let { t -> (if (e.kind == "user") "User" else "Assistant") to t } }
        viewModelScope.launch {
            runCatching { client.createChat("ask") }
                .onSuccess {
                    setDraft(chatDraftKey(it.id), com.silencelen.huginn.ui.Escalation.draft(label, turns))
                    refreshChats()
                    onOpened(it.id)
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    fun newLocalChat(modelId: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { client.createChat("ask", model = modelId) }
                .onSuccess { refreshChats(); onCreated(it.id) }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /** Deleted from here. What was still on its way there does not come back into a box. */
    private val deletedChats = HashSet<String>()

    /** What was sent to the chat [id] is in its box again. Where that was deleted on another device meanwhile nobody can open it, and the words are said instead. */
    private fun cameBackTo(id: String) {
        if (id == openChatId || id in deletedChats) return
        viewModelScope.launch {
            val e = runCatching { client.chat(id) }.exceptionOrNull() as? HuginnClient.HuginnException
            if (e?.code != 404 || id == openChatId) return@launch
            val words = _drafts.value[chatDraftKey(id)].orEmpty()
            clearDraft(chatDraftKey(id))
            if (words.isNotBlank()) { notSent.says("${titleOf(id)?.let { "“$it”" } ?: "A chat"} has been deleted. Not sent:", words); keepDrafts() }
        }
    }

    fun deleteChat(id: String) {
        viewModelScope.launch {
            runCatching { client.deleteChat(id) }
                .onSuccess {
                    deletedChats += id
                    // The draft outlives nothing: the persisted map is rewritten
                    // whole on every keystroke, so orphans are paid for forever.
                    clearDraft(chatDraftKey(id))
                    clearAttachment(chatDraftKey(id))
                    _toast.value = "Chat deleted"; refreshChats()
                }
                .onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Sends, or queues if a run is already going: the server holds it and
     * delivers when that run ends, so the composer never dead-ends the way it
     * used to when a chat was busy.
     */
    fun send(id: String, text: String) {
        // ⚠ THE BOX EMPTIES NOW, NOT AFTER THE UPLOADS. Waiting with the text
        // still in it let a second tap send the same words again, as a queued
        // second turn once the first had started. See [SendPresses].
        // ⚠ AND THE STORED DRAFTS KEEP IT until the host takes it, written before
        // anything waits: see [UnsettledSends].
        val key = chatDraftKey(id)
        val ticket = unsettled.open(key, text)
        val padId = takePadRef(ScratchpadRules.chatRefKey(id))
        val said = timesBefore(id, text)
        presses.press(viewModelScope, key, clearDraft = { clearDraft(key); keepDrafts() }) { files ->
            val answered = Job()
            sendNow(id, text, ticket, padId, slots.take(key, files), said, answered)
            // One after the other: the next press on this composer waits for that.
            answered.join()
        }
    }

    /**
     * ⚠ The chat may not be on the screen any more: another one is by now, or none, and nothing of this may be written there.
     *
     * @param said how often [text] stood in the chat as Send was pressed, see [timesBefore]
     * @param answered is completed when the server has the message, or the box has it back
     */
    private fun sendNow(id: String, text: String, ticket: Long, padId: String?, taken: TakeResult, said: Int?, answered: CompletableJob) {
        // The staged attachments ride this message — but only if they were staged
        // for THIS chat and this message. Consumed by now, whichever path the send
        // takes (stream or queue), so they cannot ride two messages. The join is
        // :core's, shared with the desktop.
        @Suppress("NAME_SHADOWING") val text = composeMessage(text, taken.markers)
        AttachBatch.failureLine(taken.failed, taken.markers.size + taken.failed.size)
            ?.let { _toast.value = saidOf(id, it) }
        if (text.isBlank()) { dropSend(ticket, ScratchpadRules.chatRefKey(id), padId); answered.complete(); return }
        // Kept as composed from here on, markers and all, as a refusal restores it.
        unsettled.update(ticket, text)
        keepDrafts()
        val mid = ChatArrival.newId()
        // The attached page. Named, never pasted: the daemon composes the frame so
        // a queued message is a snapshot of what the page said when Send was
        // pressed rather than what it says when the queue drains.
        val here = id == openChatId
        if (here && _sending.value) {
            viewModelScope.launch {
                // A refused send must not cost the typed message — the audit
                // caught a 409 destroying it with nothing left but a transient
                // snackbar. The box was emptied at the press, so a refusal puts
                // the message back, and it is the COMPOSED message: the photos
                // were taken off the composer above, and their markers are what
                // carries them to a retry. The page reference comes back with it,
                // for the same reason.
                val before = timesBefore(id, text)
                runCatching { client.queueMessage(id, text, scratchpadId = padId, mid = mid) }
                    .recoverCatching {
                        // The link broke before the answer: only what the chat says itself decides whether it goes back into the box.
                        if (!HuginnClient.arrivalUnknown(it) || !ChatArrival.look(client, id, text, wasRunning = true, before, mid)) throw it
                        _toast.value = HuginnClient.ARRIVED
                    }
                    .onSuccess {
                        settleSend(ticket)
                        loadChatTranscript(id); refreshChats()
                    }
                    .onFailure {
                        if (id !in deletedChats) {
                            _toast.value = saidOf(id, errText(it), back = true)
                            restoreDraft(chatDraftKey(id), text)
                        }
                        settleSend(ticket)
                        restorePadRef(ScratchpadRules.chatRefKey(id), padId)
                        cameBackTo(id)
                    }
            }.invokeOnCompletion { answered.complete() }
            return
        }
        // The box was emptied at the press; see [send].
        if (here) {
            _chatSending.value = SendingMessage.of(id, text, _chatPage.value)
            _sending.value = true
            _chatStarted.value = true
            _chatWaking.value = ModelLabels.isLocal(_chatModel.value, _models.value)
            _streamingText.value = ""
            _activeTool.value = null
        }
        // The page reference travels with the text on the way back too: a refused
        // send that restores the words but forgets the page is a message that
        // silently loses its attachment, and the second attempt sends without it.
        collect(
            id,
            client.sendMessage(id, text, scratchpadId = padId, mid = mid),
            sentText = text,
            mid = mid,
            sentPadId = padId,
            ticket = ticket,
            // What a file goes with has never stood there before: its path is new.
            said = if (taken.markers.isNotEmpty()) 0 else if (here) timesBefore(id, text) else said,
            answered = answered,
        )
    }

    /** How often [text] stands in the open chat [id] now. Null: nobody knows, for its page has not been read, and the list does not say that it is a new one. */
    private fun timesBefore(id: String, text: String): Int? =
        ChatArrival.before(_chatPage.value, text, new = com.silencelen.huginn.ui.ChatRules.leftEmpty(_chats.value.firstOrNull { it.id == id }, draft = ""))

    /** From the message box and from the menu. Not at a question: see [Interrupts]. */
    fun interruptSession(name: String) = interrupts.presses(name)

    val interrupts = Interrupts(
        viewModelScope, { client },
        asks = { name ->
            val open = name == currentSession
            Interrupts.known(_sessions.value.firstOrNull { it.name == name }, transcript.value.takeIf { open }, _screen.value.takeIf { open })
        },
        tells = { _toast.value = it }, refused = { _toast.value = errText(it) },
    )

    fun cancel(id: String) {
        viewModelScope.launch {
            runCatching { client.cancelChat(id) }.onFailure { _toast.value = errText(it) }
        }
    }

    /**
     * Detaches the stream WITHOUT cancelling the server-side run.
     *
     * ⚠ PASS THE CHAT BEING TORN DOWN. Every chat-to-chat hop calls openChat(new)
     * and then moves the destination in one callback, while the recomposition
     * that disposes the OUTGOING DisposableEffect(id) waits for the next vsync —
     * 8-16 ms, and a warm daemon GET measures 1-2 ms. So the new chat had already
     * loaded when the old screen's onDispose fired and wiped _chatPage, _sending
     * and _streamingText, leaving an indefinite spinner with no "Try again"; if
     * the target was mid-run its reattach went too. A teardown keyed to no chat
     * cannot tell that it is tearing down someone else's.
     *
     * Null [chat] means "no chat at all" — leaving the chat surface entirely.
     */
    /**
     * The reader LEFT [id] — not a rotate or a fold, which rebuild the screen
     * onto the same chat — and a chat left empty is deleted rather than kept as
     * a blank row in the list. [com.silencelen.huginn.ui.ChatRules.leftEmpty]
     * decides from the list's row and the draft; the daemon checks the message
     * log again before deleting anything.
     */
    fun dropChatIfLeftEmpty(id: String) {
        // Its first message waits for a file, or has not got there yet: it is not empty, and would be deleted under that.
        if (unsettled.holds(chatDraftKey(id))) return
        val row = _chats.value.firstOrNull { it.id == id }
        if (!com.silencelen.huginn.ui.ChatRules.leftEmpty(row, _drafts.value[chatDraftKey(id)].orEmpty())) return
        viewModelScope.launch {
            // A 409 (something arrived in it) or a 404 (already gone) leaves the
            // list as the refresh finds it; neither is the reader's problem.
            runCatching { client.deleteChatIfEmpty(id) }
            refreshChats()
        }
    }

    fun detachStream(chat: String? = null) {
        if (!detachWanted(chat, openChatId)) return
        openChatId = null
        letGo()
        chatPollJob?.cancel()
        chatPollJob = null
        _chatPage.value = null
        _chatRecord.value = null
    }

    /**
     * Follows [flow] in the chat [id], as long as that is on the screen and nothing else is followed instead. One that carries a message ([sentText]) goes on without
     * that until the server has answered it.
     *
     * @param said how often [sentText] stood in the chat before, or null where nobody knows
     * @param mid the name that it went with
     * @param answered is completed when it is known what became of it
     */
    private fun collect(
        id: String,
        flow: kotlinx.coroutines.flow.Flow<ChatEvent>,
        sentText: String? = null,
        sentPadId: String? = null,
        ticket: Long? = null,
        said: Int? = 0,
        mid: String? = null,
        answered: CompletableJob? = null,
    ) {
        lateinit var job: Job
        // ⚠ WHAT IS WRITTEN BELOW IS WHAT IS ON THE SCREEN, and this may have been let go by now: see [letGo].
        fun followed() = streamJob === job
        fun over() { answered?.complete(); if (underWay[id]?.job === job) underWay.remove(id) }
        job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            // A Failure as the VERY FIRST event is an HTTP refusal — the daemon
            // said no before any run existed — and gets its own honest handling.
            var sawStream = false
            // The message this stream carries, while the host has not taken it.
            var keeping = ticket
            flow.transformWhile { emit(it); followed() || !sawStream }.collect { ev ->
                if (ev !is ChatEvent.Failure) sawStream = true
                // Anything but a refusal coming back means the host took the
                // message: from here the run holds it, not the stored drafts. A
                // stream cut off before any word came back leaves it kept, since
                // whether it arrived is not known. See [UnsettledSends].
                if (sawStream) keeping?.let { settleSend(it); keeping = null }
                if (sawStream) over()
                // It is there. Its chat may be open again, with another run of it followed: the page has the message.
                if (sawStream && !followed()) { loadChatTranscript(id); refreshChats(); return@collect }
                when (ev) {
                    is ChatEvent.Started -> _written.value = _written.value.ended()
                    // It waits in the chat, and the run it waits for is picked up below. The page has it from now on, and it is shown as being on its way until that is read.
                    ChatEvent.Queued -> { _chatWaking.value = false; loadChatTranscript(id) }
                    is ChatEvent.Delta -> {
                        _chatWaking.value = false
                        _streamingText.value = (_streamingText.value ?: "") + ev.text
                    }
                    is ChatEvent.Assistant -> {
                        // The block is complete, and the transcript is the richer source:
                        // reload, and keep this until that has it (see [Written]).
                        if (!_streamingText.value.isNullOrBlank()) _written.value += ev.text.ifBlank { _streamingText.value.orEmpty() }
                        _streamingText.value = ""
                        _activeTool.value = null
                        loadChatTranscript(id)
                    }
                    is ChatEvent.ToolStart -> _activeTool.value = ev.name
                    is ChatEvent.Tool -> {
                        _activeTool.value = null
                        loadChatTranscript(id)
                    }
                    is ChatEvent.Questions -> _chatQuestions.value = ev.questions
                    is ChatEvent.Result -> {
                        _written.value += _streamingText.value.orEmpty()
                        _streamingText.value = null
                        loadChatTranscript(id)
                    }
                    is ChatEvent.Failure -> {
                        if (followed()) _chatWaking.value = false
                        // Its link broke before a word came back: a look says whether huginn has the message. If it has, this is no
                        // refusal, and the run is picked up below, as after any stream that ended early.
                        val has = !sawStream && sentText != null && when (ev.sent) {
                            ChatEvent.Sent.NO -> false
                            ChatEvent.Sent.YES -> true
                            ChatEvent.Sent.MAYBE -> ChatArrival.look(client, id, sentText, wasRunning = false, said, mid)
                        }
                        if (id !in deletedChats) _toast.value = saidOf(id, if (has) HuginnClient.ARRIVED else ev.text, back = !has && !sawStream && sentText != null)
                        if (followed()) {
                            // What was written of it stands there until the chat's record is read, below.
                            if (!sawStream || _streamingText.value.isNullOrBlank()) _streamingText.value = null
                            // The tool is not running for US any more, whatever it is
                            // doing on huginn. Left set, `streaming` stayed true and the
                            // view showed a spinner for a tool that had long finished.
                            _activeTool.value = null
                        }
                        if (has) {
                            keeping?.let { settleSend(it); keeping = null }
                            loadChatTranscript(id)
                        } else if (!sawStream) {
                            // Refused at the door: no run exists, nothing will
                            // land. The typed message goes back to the composer
                            // it was cleared from a moment earlier — and so does
                            // the page it was carrying, which is part of the
                            // message as far as the person who attached it is
                            // concerned. Folded in, not assigned: the box was
                            // emptied at the press and may hold newer typing.
                            if (followed()) _sending.value = false
                            if (_chatSending.value?.chatId == id) _chatSending.value = null
                            sentText?.takeIf { id !in deletedChats }?.let { restoreDraft(chatDraftKey(id), it) }
                            keeping?.let { settleSend(it); keeping = null }
                            restorePadRef(ScratchpadRules.chatRefKey(id), sentPadId)
                            if (sentText != null) cameBackTo(id)
                        }
                    }
                    ChatEvent.Done -> {
                        _chatWaking.value = false
                        _sending.value = false
                        // Of one that was stopped the chat's record has what was written, and it stands there until that is read, below.
                        if (_streamingText.value.isNullOrBlank()) _streamingText.value = null
                        _activeTool.value = null
                        loadChatTranscript(id)
                        refreshChats()
                        // A request parked at the very end of a run has no stream
                        // frame left to ride; the chat's own list is the truth.
                        launch { runCatching { client.chatQuestions(id) }.onSuccess { _chatQuestions.value = it } }
                    }
                }
            }
            // The flow ended. `done` is the ordinary reason; a dropped socket is the
            // other, and nothing else polls a chat, so the answer would finish
            // server-side while the screen sat frozen until the user navigated out
            // and back in. Ask the server whether the run is still going and pick it
            // back up if it is — the same path a cold open takes, so there is one
            // reattach to keep correct.
            over()
            if (followed()) resumeIfStillRunning(id)
        }
        job.invokeOnCompletion { over() }
        if (sentText != null) underWay[id] = UnderWay(job, _chatSending.value?.takeIf { it.chatId == id } ?: SendingMessage.of(id, sentText, null))
        if (id == openChatId) {
            val before = streamJob
            streamJob = job
            if (before != null && underWay.values.none { it.job === before }) before.cancel()
        }
        job.start()
    }

    /**
     * Reattaches after a stream ends with the run unfinished, backing off between
     * attempts.
     *
     * Bounded, because a chat whose server-side run is wedged must not turn the
     * phone into a reconnect loop; after the last try `sending` is released so the
     * composer works again, which is the state the user can act from.
     */
    private suspend fun resumeIfStillRunning(id: String) {
        var wait = 1_000L
        repeat(CHAT_REATTACH_TRIES) {
            val meta = runCatching { client.chat(id) }.getOrNull()
            if (meta == null) {
                delay(wait); wait = (wait * 2).coerceAtMost(8_000L)
                return@repeat
            }
            if (openChatId == id) _chatRecord.value = meta
            if (openChatId == id) _chatQuestions.value = meta.questions
            cameOf(id, meta)
            if (meta.running != true) {
                wroteAll()
                _sending.value = false
                loadChatTranscript(id)
                return
            }
            // This one goes on, or the next one has begun already. What was finished while nobody followed is in the page, and nothing more is told of it.
            _activeTool.value = null
            _written.value = _written.value.again(_streamingText.value.orEmpty(), reattachPlan(meta)?.seed.orEmpty(),
                next = !_sending.value || Written.nextBegan(_chatPage.value?.events.orEmpty(), meta.messages))
            loadChatTranscript(id)
            attachIfRunning(id, meta)      // replaces streamJob; this coroutine ends
            return
        }
        wroteAll(givenUp = true)
        _sending.value = false
    }

    /** The run is over. Half of a part, where the link went away in the middle of it, stands there until the page has the whole. */
    private fun wroteAll(givenUp: Boolean = false) {
        val half = _streamingText.value.orEmpty()
        _written.value = if (givenUp) _written.value.givenUp(half) else (_written.value + half).ended()
        _streamingText.value = null
        _activeTool.value = null
    }

    companion object {
        /** Newest events kept in memory for one session view. Shared with the desktop. */
        private const val MAX_EVENTS = MAX_TRANSCRIPT_EVENTS

        /** How often an open chat is looked at, for what is done in it on another device. */
        private const val CHAT_LOOK_MS = 5_000L

        /** Reattach attempts after a chat stream drops with the run still going. */
        private const val CHAT_REATTACH_TRIES = 4

        /**
         * How often headroom is re-read while the app is in front of somebody.
         *
         * Thirty seconds, the rate the design costed: the daemon serves it from a
         * file it already keeps, and a usage window does not move faster than
         * this. The sessions list ticks at five because a session appearing is a
         * thing you watch for; a percentage is not.
         */
        const val HEADROOM_POLL_MS: Long = 30_000

        /**
         * How often the agent LIST behind the stream picker is re-read.
         *
         * Slower than the transcript tail: a new subagent is a rarer event than a
         * new line from one, and `?all=1` lifts the recency filter, so the answer
         * grows rather than churning.
         */
        const val AGENTS_POLL_MS: Long = 10_000

        /**
         * The one expected reason the stream strip is disabled — the daemon is
         * older than 3.0.0 and has no agent-transcript route at all. A literal,
         * because the test asserts the sentence a reader will actually see.
         */
        const val STREAMS_UNSUPPORTED: String = "This needs Huginn 3.0 or newer on the server."

        fun sessionDraftKey(name: String) = "sess:$name"
        fun chatDraftKey(id: String) = "chat:$id"

        val Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(
                modelClass: Class<T>,
                extras: androidx.lifecycle.viewmodel.CreationExtras,
            ): T {
                val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!
                return HuginnViewModel(app) as T
            }
        }
    }
}

// --------------------------------------------------------------- attachments

/**
 * One thing staged for a composer's next message.
 *
 * @param owner WHOSE it is — a chat's draft key or a session's. The slots are one
 *   global list, and before ownership existed a photo staged on one screen could
 *   ride a send from another: stage in chat A, hop to chat B before A's dispose
 *   ran, send — B's message carried A's photo. Every read names the surface
 *   asking, and a mismatch reads as absent.
 * @param path where the daemon put it; non-null only once it is [AttachChipState.READY],
 *   because a marker for bytes that did not land is worse than no attachment.
 */
data class PendingAttachment(
    val id: String,
    val owner: String,
    val label: String,
    val image: Boolean,
    val state: AttachChipState,
    val bytes: Long? = null,
    val path: String? = null,
    /** Original filename, for the chip and the marker; null for photos. */
    val name: String? = null,
    /** Host's verdict on whether Read can open it; drives the marker. */
    val readable: Boolean = true,
    val detail: String? = null,
    /** It goes with a message that has been sent and waits for it ([AttachmentSlots.claim]): not with the next one. */
    val sent: Boolean = false,
)

/** The marker line this attachment contributes, or null while it has no path. */
fun PendingAttachment.marker(): String? = path?.let {
    if (image) AttachmentText.marker(it) else AttachmentText.fileMarker(it, name, readable)
}

/** What one composer draws, in attach order. */
fun chipsFor(items: List<PendingAttachment>, owner: String): List<AttachChipItem> =
    items.filter { it.owner == owner }.map {
        AttachChipItem(it.id, it.label, it.image, it.state, it.bytes, it.detail)
    }

/**
 * The phone's staged attachments: ordered, owned, capped — and testable.
 *
 * Deliberately a plain class rather than view-model methods. `HuginnViewModel` is
 * an `AndroidViewModel` and this host has no device and no `/dev/kvm`, so
 * anything that needs an `Application` cannot be asserted at all; the slot logic
 * that shipped before this (`takeAttachment`, `whenAttachmentSettled`, the owner
 * guard) had ZERO tests for exactly that reason.
 */
class AttachmentSlots {

    private val _items = MutableStateFlow<List<PendingAttachment>>(emptyList())
    val items: StateFlow<List<PendingAttachment>> = _items.asStateFlow()

    /**
     * Every mutation here is read-modify-write on one list, and the writers are
     * a composer on the main thread and N uploads finishing on IO. Without this
     * two uploads settling at once can each publish a copy of the list taken
     * before the other's edit, and one chip silently reverts to UPLOADING.
     */
    private val lock = Any()

    /** How many [owner] has for the next message. */
    fun countFor(owner: String): Int = _items.value.count { it.owner == owner && !it.sent }

    /**
     * Stages a new item and returns its id — or null when this composer is full.
     * The cap is [AttachBatch.MAX_ITEMS], the same number on both shells.
     */
    fun stage(owner: String, label: String, image: Boolean, bytes: Long? = null): String? = synchronized(lock) {
        if (AttachBatch.room(countFor(owner)) <= 0) return null
        val id = "a-" + (nextId++).toString(16)
        _items.value = _items.value + PendingAttachment(
            id = id, owner = owner, label = label, image = image,
            state = AttachChipState.UPLOADING, bytes = bytes,
        )
        return id
    }

    /** What came as a file is a photo. */
    fun isPhoto(id: String) = update(id) { it.copy(label = "Photo", image = true) }

    /** The real name and size, once a provider query has answered for them. */
    fun describe(id: String, label: String, bytes: Long?) = update(id) {
        it.copy(label = label, bytes = bytes ?: it.bytes)
    }

    fun ready(id: String, path: String, name: String?, image: Boolean, readable: Boolean, bytes: Long?) =
        update(id) {
            it.copy(
                state = AttachChipState.READY,
                path = path,
                name = name ?: it.name,
                image = image,
                readable = readable,
                bytes = bytes?.takeIf { b -> b > 0 } ?: it.bytes,
                detail = if (readable) null else "binary — Claude will need act mode to inspect it",
            )
        }

    fun fail(id: String, why: String) = update(id) {
        it.copy(state = AttachChipState.FAILED, detail = why)
    }

    fun remove(id: String) = synchronized(lock) {
        _items.value = _items.value.filterNot { it.id == id }
    }

    /** Clears one composer's, or everyone's when [owner] is null. Not what a message that was sent waits for. */
    fun clear(owner: String?) = synchronized(lock) {
        _items.value = _items.value.filterNot { (owner == null || it.owner == owner) && !it.sent }
    }

    /** What [owner] has staged by now goes with the message that is being sent, and with no other: what [settle] and [take] are to be given for it. */
    fun claim(owner: String): Set<String> = synchronized(lock) {
        val its = _items.value.filter { it.owner == owner && !it.sent }.mapTo(LinkedHashSet()) { it.id }
        _items.value = _items.value.map { if (it.id in its) it.copy(sent = true) else it }
        its
    }

    /**
     * Everything [owner] staged, or [its] alone, consumed atomically.
     *
     * READY markers come back IN ATTACH ORDER and everything else comes back as a
     * label, so the composer can send what landed and name what did not. The slot
     * version could only return the one Ready item and left a failed one staged,
     * which is how a failed photo used to ride the NEXT message.
     */
    fun take(owner: String, its: Set<String>? = null): TakeResult = synchronized(lock) {
        val (mine, others) = _items.value.partition { it.owner == owner && (its == null || it.id in its) }
        _items.value = others
        return TakeResult(
            markers = mine.filter { it.state == AttachChipState.READY }.mapNotNull { it.marker() },
            failed = mine.filter { it.state != AttachChipState.READY }.map { it.label },
        )
    }

    /**
     * Suspends until nothing of [owner]'s is still in flight, or of [its] alone.
     *
     * Sending while a chip still said "Uploading…" used to drop the photo
     * silently. Attaching something is a statement of intent about THIS message,
     * so the send waits for it — under ONE budget for the whole batch, not
     * [budgetMs] per item: ten files settled one at a time could hold the composer
     * for three minutes, which is the wedged-socket case the timeout exists to
     * prevent. Past it the message goes as text, which is at least visible and
     * recoverable.
     */
    suspend fun settle(owner: String, budgetMs: Long = SETTLE_TIMEOUT_MS, its: Set<String>? = null) {
        if (!inFlight(owner, its)) return
        kotlinx.coroutines.withTimeoutOrNull(budgetMs) {
            items.first { !inFlight(owner, its) }
        }
    }

    private fun inFlight(owner: String, its: Set<String>?): Boolean = _items.value.any {
        it.owner == owner && (its == null || it.id in its) &&
            (it.state == AttachChipState.UPLOADING || it.state == AttachChipState.QUEUED)
    }

    private fun update(id: String, edit: (PendingAttachment) -> PendingAttachment) = synchronized(lock) {
        _items.value = _items.value.map { if (it.id == id) edit(it) else it }
    }

    private var nextId: Long = 1

    companion object {
        /** The whole-batch wait a send will do for uploads still in flight. */
        const val SETTLE_TIMEOUT_MS: Long = 20_000
    }
}

/** How often an open session re-reads its background agents' waiting requests. */
private const val AGENT_REQUEST_POLL_MS = 5_000L
