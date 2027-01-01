package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.AgentRun
import com.silencelen.huginn.data.Backoff
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.PaneLease
import com.silencelen.huginn.data.OverviewAsks
import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.ScreenQueueFeed
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.MapShelf
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMap
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.data.IntoDraft
import com.silencelen.huginn.data.SendKeysResult
import com.silencelen.huginn.data.SentTo
// The shared send-queue vocabulary. This file has its own `SendQueue` (the
// desktop's sentences, which are not the phone's), so the ONE thing that must
// not exist twice — the word a duplicate is carried under and the sentence it
// renders as — is imported from :core under an alias rather than retyped.
import com.silencelen.huginn.ui.LinkWords
import com.silencelen.huginn.ui.SendQueue as SharedQueue
import com.silencelen.huginn.data.SessionOverview
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.data.ServerClock
import com.silencelen.huginn.data.TypingState
import com.silencelen.huginn.ui.QuestionEnds
import com.silencelen.huginn.ui.LiveInput
import com.silencelen.huginn.ui.LocalEcho
import com.silencelen.huginn.ui.PromptGate
import com.silencelen.huginn.ui.QuestionDraft
import com.silencelen.huginn.ui.QuestionDraftBook
import com.silencelen.huginn.ui.SessionFace
import com.silencelen.huginn.ui.StreamPicker
import com.silencelen.huginn.ui.isTranscriptRestart
import com.silencelen.huginn.ui.EarlierLoad
import com.silencelen.huginn.ui.EarlierPager
import com.silencelen.huginn.ui.HistoryWindow
import com.silencelen.huginn.ui.MAX_WINDOW_EVENTS
import com.silencelen.huginn.ui.TranscriptWindow
import kotlinx.coroutines.channels.Channel
import com.silencelen.huginn.ui.PersonIndexFeed
import com.silencelen.huginn.ui.Reveal
import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.ui.mergeTranscriptPage
import com.silencelen.huginn.ui.StreamWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.silencelen.huginn.ui.OverviewCadence

/** Which face of one session is on screen. All stay alive; only one is selected. */
enum class SessionTab { CONVERSATION, SCREEN, OVERVIEW }

/**
 * The same thing in the form `:core` reasons about, so a rule that has to hold on
 * BOTH clients is written once against [SessionFace] rather than once here and
 * once against the phone's tab index. This mapping is the whole of what is
 * desktop-specific about it.
 */
val SessionTab.face: SessionFace
    get() = when (this) {
        SessionTab.CONVERSATION -> SessionFace.CONVERSATION
        SessionTab.SCREEN -> SessionFace.SCREEN
        SessionTab.OVERVIEW -> SessionFace.OVERVIEW
    }

/**
 * One open session: its Claude transcript, its live pane, and the tmux size lease
 * that watching the pane takes out.
 *
 * Created per open session and closed when it goes away, like [ChatController] —
 * a view onto a session has a lifecycle and [AppStore] does not.
 *
 * THE LEASE IS THE REASON THIS IS CAREFUL. `?live=1` makes the daemon hold that
 * tmux window at this window's shape for 90 seconds, renewed by the polling
 * itself, and the owner works in these sessions from a terminal at the same time.
 * So geometry is reported only while the window is VISIBLE and the SCREEN tab is
 * selected — and it is CLAIMED only while the live keyboard mode is on top of
 * that (owner decision 52: watching a pane is not a reason to reshape somebody's
 * terminal, and two clients watching one session flapped it 152x44 <-> 107x44
 * three times in ninety seconds). [PaneLeaseHolder] is reconciled release-first
 * before every request, and the conversation view — which wants the pane's
 * question, not its shape — polls with no geometry at all.
 */
class SessionController(
    private val client: HuginnClient,
    val name: String,
    private val presence: Presence,
    private val lease: PaneLeaseHolder,
    /**
     * The goals-and-notes autosave. Owned by [AppStore], not by this controller,
     * for the reason the whole class exists: the flush that matters happens as
     * this controller is being closed, and a saver on this scope would be
     * cancelled at exactly that moment.
     */
    private val meta: SessionMetaSaver,
    appScope: CoroutineScope,
    /** The strip's poll while it can move ([agentListLoop]); a test shortens it. */
    private val agentsPollMs: Long = AGENTS_POLL_MS,
    /**
     * Half-answered question cards. Owned by [AppStore] for the same reason as
     * [meta]: a draft must outlive this controller, which goes when the reader
     * switches to another session. A test that builds a bare controller gets its own.
     */
    private val questionDraftBook: QuestionDraftBook = QuestionDraftBook(),
    /** The messages that wait: which of them the server holds is known by what was sent from here. The app store's too: they outlive the view. */
    private val queued: com.silencelen.huginn.ui.QueuedDraftBook = com.silencelen.huginn.ui.QueuedDraftBook(),
    /**
     * The app's sessions list ([AppStore.sessions]), read for THIS session's row:
     * whether Claude Code is up in the pane decides how soon a transcript that is
     * not there yet is asked for again ([TranscriptRetry]). A test that builds a
     * bare controller gets an empty list, which is the ladder as before.
     */
    private val sessions: StateFlow<List<Session>> = MutableStateFlow(emptyList()),
    /** The map's wait once the open is done, before its first fetch behind the tab; a test shortens it. */
    private val overviewSettleMs: Long = OverviewCadence.SETTLE_MS,
    /** The map's pace behind the other tabs; a test shortens it. */
    private val overviewBackgroundMs: Long = OverviewCadence.BACKGROUND_MS,
    /** The maps of the sessions that were open before this one ([AppStore] has one for all): coming back asks for what is new only. */
    mapShelf: MapShelf = MapShelf(),
    /** Where something is said that this session's own lines would show to nobody: it is not open any more. */
    private val saysAway: (String) -> Unit = {},
) {
    /** The view drew the conversation's first answer ([conversationDrawn]). */
    private val drawn = MutableStateFlow(false)

    /** The strip's first list has answered, or failed ([agentListLoop]). */
    private val agentsAnswered = MutableStateFlow(false)

    /** Whether the map's first fetch behind another tab has waited its turn ([overviewSupervisor]). */
    @Volatile private var overviewOpened = false

    /**
     * The view drew the conversation's first answer: the first page, or the
     * sentence in its place. Said on the frame after it, and again for later
     * pages. This controller is one session's, so no page it holds is another
     * open's; the history's own answer is still waited for in [awaitOpened].
     */
    fun conversationDrawn() {
        drawn.value = true
    }

    /**
     * ⚠ OPENING IS DONE (12-05): the conversation's first answer on screen and
     * the open's own first loads answered, the history, the strip's list and the
     * ruler's index. The map's first fetch behind the other tabs waits for this
     * and then [overviewSettleMs].
     */
    private suspend fun awaitOpened() {
        // A ceiling: an open that is never done (a page never drawn, a load the
        // host never answers) must not keep the map from ever starting.
        withTimeoutOrNull(OverviewCadence.OPEN_CEILING_MS) {
            historyAnswered.first { it }
            drawn.first { it }
            agentsAnswered.first { it }
            indexFeed.awaitIdle()
        }
    }

    /**
     * This controller's OWN scope, a child of the app's.
     *
     * Every loop here — the tail poll, the screen supervisor, the key drainer —
     * runs forever by construction, so they have to die with the view. Launching
     * them straight onto the app scope leaked one of each per session ever opened,
     * and the leaked screen supervisor would go on RE-ACQUIRING the size lease for
     * a session nobody is looking at, which is the exact harm this file is about.
     * The release itself does not run here; it runs on the app scope, because this
     * one is cancelled at the moment the release is needed.
     */
    private val job = SupervisorJob(appScope.coroutineContext[Job])
    private val scope = CoroutineScope(job + Dispatchers.Default)

    // ------------------------------------------------------------------ state

    private val _tab = MutableStateFlow(SessionTab.CONVERSATION)
    val tab: StateFlow<SessionTab> = _tab.asStateFlow()

    /**
     * Live keyboard mode on the Screen tab. Hoisted here (it used to be local to
     * the tab composable) so the composer — which sits OUTSIDE the tabs — can
     * suppress its Up/Down history recall while every keystroke belongs to the
     * pane. Per-visit, never persisted: it is a way of leaning in, not a
     * configuration; a fresh controller (per session) starts with it off.
     */
    private val _live = MutableStateFlow(false)
    val live: StateFlow<Boolean> = _live.asStateFlow()
    fun setLive(value: Boolean) { _live.value = value }

    private val _page = MutableStateFlow<TranscriptPage?>(null)
    val page: StateFlow<TranscriptPage?> = _page.asStateFlow()

    private val _transcriptError = MutableStateFlow<String?>(null)
    val transcriptError: StateFlow<String?> = _transcriptError.asStateFlow()

    /**
     * Which stream the Conversation body is showing: null is the session's own
     * transcript, anything else is an agent id.
     */
    private val _selectedStream = MutableStateFlow<String?>(null)
    val selectedStream: StateFlow<String?> = _selectedStream.asStateFlow()

    /** The agents this session has spawned, for the picker strip. */
    private val _agents = MutableStateFlow<List<AgentRun>>(emptyList())
    val agents: StateFlow<List<AgentRun>> = _agents.asStateFlow()

    /**
     * Whether the strip's `…` pill is unfolded.
     *
     * Per open session and NOT remembered: a reader who went digging through
     * yesterday's finished agents does not want the next session they open to
     * greet them with forty settled chips. This controller is built per session,
     * so leaving one is what resets it.
     */
    private val _streamsExpanded = MutableStateFlow(false)
    val streamsExpanded: StateFlow<Boolean> = _streamsExpanded.asStateFlow()

    fun toggleStreamsExpanded() {
        _streamsExpanded.value = !_streamsExpanded.value
    }

    /**
     * The picker strip, built HERE rather than in the composable.
     *
     * The strip's rule needs three things the view does not own together — the
     * agent list, which stream is being read, and whether the pill is open — and
     * getting that pairing wrong is invisible until the moment it matters: read
     * an agent, watch it finish, and the transcript under you is replaced by
     * nothing. One caller, under test, is the whole point.
     *
     * @param nowSec the daemon's clock off the page, not this machine's.
     */
    fun streamItems(nowSec: Long): List<StreamPicker.Item> =
        StreamPicker.items(_agents.value, nowSec, _selectedStream.value, _streamsExpanded.value)

    /**
     * The PICKED agent's transcript, kept entirely apart from [_page].
     *
     * A SEPARATE page rather than a filter on the main one, and that is the whole
     * design: the two describe different files, so the parent's byte offsets say
     * nothing about the agent's, and merging them would hand `mergeTranscriptPage`
     * two sequences of `seq` numbers that both start at 1. The main page goes on
     * ticking while this one is on screen — switching streams must not cost the
     * reader the tail they came back to.
     */
    private val _agentPage = MutableStateFlow<TranscriptPage?>(null)
    val agentPage: StateFlow<TranscriptPage?> = _agentPage.asStateFlow()

    /**
     * Why the picker is disabled, or null when it is not.
     *
     * The one expected value is "This needs Huginn 3.0 or newer on the server.": a daemon older than 3.0.0 404s
     * the agent-transcript route entirely. The chips stay on screen saying so
     * rather than vanishing, because a control that is absent is indistinguishable
     * from a session that never spawned anything.
     */
    private val _streamNote = MutableStateFlow<String?>(null)
    val streamNote: StateFlow<String?> = _streamNote.asStateFlow()

    /** False once the host has proven it cannot serve an agent transcript. */
    private val _streamsSupported = MutableStateFlow(true)
    val streamsSupported: StateFlow<Boolean> = _streamsSupported.asStateFlow()

    /**
     * The daemon's 404/409 for a session that has no transcript. Not a failure —
     * a session that has never prompted Claude has nothing to show, and rendering
     * that as an error made a brand-new session look broken.
     */
    private val _neverRan = MutableStateFlow(false)
    val neverRan: StateFlow<Boolean> = _neverRan.asStateFlow()

    /**
     * Whether the history's first read has answered: a page or a failure.
     *
     * ⚠ THE HISTORY GOES FIRST. Opening a session started the strip's
     * `agents?all=1` and the map beside the transcript read, and a daemon that
     * answers `agents?all=1` in one synchronous pass (2.9 s for a session that
     * had run ~160 subagents) answered the history only after it: the reader
     * looked at an empty conversation for the length of a list nobody had asked
     * to see yet. The strip ([agentListLoop]) and the map ([overviewSupervisor])
     * wait for this; the pane, which carries the question, does not.
     */
    private val historyAnswered = MutableStateFlow(false)

    private val sessionMap = SessionMap(mapShelf, nowMs = { System.currentTimeMillis() })
    private val overviewAsks = OverviewAsks(sessionMap, meta)
    val overview: StateFlow<SessionOverview?> = sessionMap.overview
    val graph: StateFlow<SessionGraph?> = sessionMap.graph
    val mapLayout: StateFlow<com.silencelen.huginn.ui.GraphLayout.Result> = sessionMap.layout

    /** Whether those numbers are current, and why there are none ([SessionMap]). */
    val mapStanding: StateFlow<MapStanding> = sessionMap.standing
    val mapOlder: StateFlow<Boolean> = sessionMap.older

    private val _screen = MutableStateFlow<Screen?>(null)
    val screen: StateFlow<Screen?> = _screen.asStateFlow()

    private val _screenError = MutableStateFlow<String?>(null)
    val screenError: StateFlow<String?> = _screenError.asStateFlow()

    /** The session ended under the viewer. The shell navigates back off this. */
    private val _gone = MutableStateFlow(false)
    val gone: StateFlow<Boolean> = _gone.asStateFlow()

    private val _scrollback = MutableStateFlow<List<String>?>(null)
    val scrollback: StateFlow<List<String>?> = _scrollback.asStateFlow()

    private val _loadingScrollback = MutableStateFlow(false)
    val loadingScrollback: StateFlow<Boolean> = _loadingScrollback.asStateFlow()

    private val _echo = MutableStateFlow(LocalEcho.Echo())
    val echo: StateFlow<LocalEcho.Echo> = _echo.asStateFlow()

    /** Whatever the last answer attempt has to say. Never a retry, only a report. */
    private val _answerNote = MutableStateFlow<String?>(null)
    val answerNote: StateFlow<String?> = _answerNote.asStateFlow()

    private val _answering = MutableStateFlow(false)
    val answering: StateFlow<Boolean> = _answering.asStateFlow()

    // The compact card's working state, keyed by request id and dropped once the
    // question is answered. Held in [questionDraftBook], which the app store owns:
    // this controller lives only as long as the session view shows this session,
    // so a draft kept here died on a switch to another session and back.
    val questionDrafts: StateFlow<Map<String, QuestionDraft>> = questionDraftBook.drafts
    fun setQuestionDraft(id: String, draft: QuestionDraft) = questionDraftBook.set(id, draft)
    private fun clearQuestionDraft(id: String) = questionDraftBook.clear(id)

    /**
     * True while this client holds the window at its own size, for the header to say.
     *
     * ⚠ THE DAEMON GETS THE LAST WORD. Asking for the lease is not having it: one
     * holder per session now, so a second live client is answered with the
     * holder's name and its own geometry is not applied. Reading only the local
     * flag would draw "leased here" over somebody else's claim — a diagnostics
     * line that lies is worse than no diagnostics line.
     */
    val leasedHere: Boolean
        get() {
            if (lease.heldSession != name) return false
            val holder = _screen.value?.leaseHeldBy ?: return true
            return holder == client.clientId
        }

    // ------------------------------------------------------------- poll inputs

    /**
     * Everything a change of which restarts the screen poll. A parked long poll
     * cannot notice a resize, so the restart IS the delivery mechanism.
     *
     * `force` is deliberately NOT here. It is one-shot and cleared on success, and
     * an observed field that clears itself restarts the loop that just cleared it,
     * forever. [restartTick] is what a force-fit bumps instead.
     */
    private data class PollKey(
        val visible: Boolean,
        val grid: Boolean,
        /**
         * The live keyboard mode — the surface that sends keys. Here because it
         * decides whether this poll claims the tmux window, and a parked long poll
         * cannot notice a change of mind: the restart IS the delivery mechanism.
         */
        val live: Boolean,
        val cols: Int?,
        val rows: Int?,
        val tick: Int,
    )

    private val geometry = MutableStateFlow<Pair<Int, Int>?>(null)
    private val restartTick = MutableStateFlow(0)

    @Volatile
    private var forceResize = false

    private var geometryJob: Job? = null
    private var transcriptOffset: Long? = null

    /**
     * THE SECOND CURSOR PAIR, and it exists because there is no such thing as one
     * cursor for two files.
     *
     * [transcriptOffset]/[window] are byte positions in the session's own
     * `.jsonl`; [agentStream]'s are byte positions in one agent's. Reusing the
     * first pair for both would tail an agent from an offset measured in the
     * parent — a number that is meaningless there and, on a long session, past the
     * end of the file. It is cleared together with [_agentPage] on every stream
     * switch. The agent's window is kept by the conversation's rules
     * ([StreamWindow]: pages both ways, no row trimmed under a reader who is not
     * following), and changed only under [agentLock]: the agent poll and its pages
     * land on different threads.
     */
    private val agentStream = StreamWindow()
    private val agentLock = Any()
    private val agentWake = Channel<Unit>(Channel.CONFLATED)

    /**
     * The loaded part of the conversation and its edges (D3b, [HistoryWindow]):
     * its start is the handle for reading further back, null until a page has
     * landed and 0 once the whole conversation is in view. At most
     * [MAX_WINDOW_EVENTS] events plus one page on its way. Changed only under
     * [windowLock]: the tail poll and the pages land on different threads.
     */
    @Volatile private var window = TranscriptWindow()
    private val windowLock = Any()

    private val _detachedAt = MutableStateFlow<Long?>(null)

    /** Where the window stops once it no longer reaches the live tail (the pill reads "Jump to latest"); null while it does. */
    val historyDetachedAt: StateFlow<Long?> = _detachedAt.asStateFlow()

    /** The reader is not following the tail: the rows they read are never trimmed under them. */
    @Volatile private var reading = false

    /** "Jump to latest" asked for: the next tail read is a cold one that replaces the window. */
    @Volatile private var cold = false
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private fun publish(change: (TranscriptWindow) -> TranscriptWindow) = synchronized(windowLock) {
        window = change(window)
        _page.value = window.page
        _detachedAt.value = window.end
    }

    /** Whether the reader is reading history rather than following the tail; the list reports it. */
    fun setReading(on: Boolean) {
        reading = on
    }

    /** The pill while detached: reads the tail afresh, at once, in place of the window. */
    fun backToLatest() {
        if (!window.detached) return
        cold = true
        wake.trySend(Unit)
    }

    /**
     * The person's own messages over the whole session transcript, for the scroll
     * ruler (D3b): asked once the history has answered, again when the tail brings
     * a new message of the person's, forgotten on a restart; null from a daemon
     * older than the index.
     */
    private val indexFeed = PersonIndexFeed(scope) { client.sessionTranscriptIndex(name) }
    val personIndex: StateFlow<PersonIndex?> = indexFeed.index

    /**
     * The walk back from the oldest page on screen: one page at a time, a failure
     * stops it until Retry (the list's retry row), and a restart drops the page in
     * flight. See [EarlierPager].
     *
     * The tail is all a cold open gets, and on a long session that is a sliver of
     * it — measured at 51 events out of 3452 on a real transcript. Walking back
     * one page at a time keeps each request small; the pages abut because a
     * windowStart is a record boundary, so this neither duplicates nor skips.
     */
    private val earlier = EarlierPager(
        scope = scope,
        start = { window.start ?: window.page?.windowStart },
        read = { until -> client.sessionTranscript(name, until = until) },
        put = { older -> publish { HistoryWindow.prepend(it, older) } },
        index = { indexFeed.index.value },
        // A tick far back: a window around it, not every page between (D3b).
        far = { at ->
            synchronized(windowLock) { if (HistoryWindow.isFar(window, at)) HistoryWindow.farEnd(indexFeed.index.value, at) else null }
        },
        around = { pages, end -> publish { HistoryWindow.around(it, pages, end) } },
        // The page lands under the window's lock, with the generation checked there:
        // a restart on the poll's thread between the check and the put would weld
        // the old transcript's page onto the new session.
        guard = { block -> synchronized(windowLock) { block() } },
        // Below a window that no longer reaches the tail: the next newer page as the
        // reader nears its bottom, and the tail again once it gets there.
        below = EarlierPager.Below(
            end = { window.end },
            until = { synchronized(windowLock) { HistoryWindow.nextBelow(window, indexFeed.index.value, transcriptOffset) } },
            read = { from, until -> client.sessionTranscript(name, offset = from, until = until) },
            put = { pages, end -> publish { HistoryWindow.append(it, pages, end, transcriptOffset) } },
        ),
    )
    val historyLoad: StateFlow<EarlierLoad> = earlier.load

    /** The bottom of a detached window: a page below on its way, or the quiet retry row after one failed. */
    val historyLater: StateFlow<EarlierLoad> = earlier.later

    /** Reads the page after the newest one on screen, for a window that no longer reaches the tail. */
    fun loadLater(retry: Boolean = false) {
        earlier.loadLater(retry)
    }

    /** The row [loadUntil] asks the transcript list to show; handed back by [historyRevealed]. */
    val historyReveal: StateFlow<Reveal?> = earlier.reveal

    /**
     * The picked agent's own pages, the conversation's rules; every stream switch
     * resets it. A page lands under [agentLock] with the generation checked there,
     * as the conversation's do under [windowLock].
     */
    private val agentEarlier = agentStream.pager(
        scope = scope,
        read = { offset, until ->
            client.agentTranscript(name, _selectedStream.value ?: error("no agent picked"), offset = offset, until = until)
        },
        // A daemon with the person's index ends a forward read at the last whole record.
        cuts = { indexFeed.index.value != null },
        guard = { block -> synchronized(agentLock) { block() } },
        changed = { publishAgent() },
    )
    val agentHistoryLoad: StateFlow<EarlierLoad> = agentEarlier.load

    /** The bottom of a detached agent window: a page below on its way, or the quiet retry row after one failed. */
    val agentHistoryLater: StateFlow<EarlierLoad> = agentEarlier.later

    private val _agentDetachedAt = MutableStateFlow<Long?>(null)

    /** Where the picked agent's window stops once it no longer reaches the agent's tail; null while it does. */
    val agentDetachedAt: StateFlow<Long?> = _agentDetachedAt.asStateFlow()

    /** The agent's window to the flows the view reads. Under [agentLock]. */
    private fun publishAgent() {
        _agentPage.value = agentStream.window.page
        _agentDetachedAt.value = agentStream.window.end
    }

    /** Reads the page after the newest one of a detached agent window, the same shape as [loadLater]. */
    fun loadLaterAgent(retry: Boolean = false) {
        if (_selectedStream.value != null) agentEarlier.loadLater(retry)
    }

    /** Whether the reader is following the picked agent's tail; the list reports it. */
    fun setAgentReading(on: Boolean) {
        agentStream.reading = on
    }

    /** The pill on a detached agent window: the agent's tail read afresh, at once. */
    fun agentBackToLatest() {
        if (agentStream.backToLatest()) agentWake.trySend(Unit)
    }

    /** True while there is still conversation above what is on screen. */
    val hasEarlier: StateFlow<Boolean> = _page
        .map { (it?.windowStart ?: 0L) > 0L }
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** Reads the page before the oldest one on screen and prepends it: the list asks near the top, its retry row with [retry]. */
    fun loadEarlier(retry: Boolean = false) {
        earlier.loadEarlier(retry)
    }

    /**
     * Loads pages until the index entry at [at] is on screen, then asks the list
     * to show its row ([historyReveal]): a tick of the ruler. See [EarlierPager.loadUntil].
     */
    suspend fun loadUntil(at: Long): Boolean {
        // A jump is reading history: the tail must not trim the rows it is loading.
        // A jump that fails leaves the reader where they were, following or not.
        val was = reading
        reading = true
        return earlier.loadUntil(at).also { if (!it) reading = was }
    }

    fun historyRevealed(r: Reveal) = earlier.revealed(r)

    /** The list could not find a jump's row: the quiet line says so ([historyMissed]). */
    fun historyNotShown(r: Reveal) = earlier.notShown(r)

    /** The last ruler jump that did not show its row, for the quiet line over the list. */
    val historyMissed: StateFlow<Reveal?> = earlier.missed

    private var prevCursor: Pair<Int, Int>? = null
    private var lastPromptFingerprint: String? = null

    // ------------------------------------------------------------- lifecycle

    fun start() {
        scope.launch { agentRequestLoop() }
        scope.launch { transcriptLoop() }
        scope.launch { agentLoop() }
        scope.launch { agentListLoop() }
        scope.launch { screenSupervisor() }
        scope.launch { overviewSupervisor() }
        scope.launch { keyDrainer() }
    }

    /**
     * Points the Conversation body at a stream.
     *
     * @param agentId null for the session's own transcript.
     *
     * The cursors and the page are dropped TOGETHER and before anything is
     * fetched: a page left behind from the previous agent would be merged with the
     * next one's first read, which is two agents' work in one conversation with no
     * mark to say where one ended.
     */
    fun selectStream(agentId: String?) {
        val next = agentId?.trim()?.takeIf { it.isNotEmpty() }
        if (next == _selectedStream.value) return
        _selectedStream.value = next
        // A jump of the conversation still landing would wait for a list that is not on
        // screen, and hold up what the agent's list reports while it waits.
        earlier.dropJump()
        synchronized(agentLock) {
            agentEarlier.reset()
            agentStream.clear()
            publishAgent()
        }
        // The note belonged to the stream that is being left. A 404 for one agent
        // says nothing about the next.
        if (_streamsSupported.value) _streamNote.value = null
    }


    /**
     * The map, polled ONLY while its tab is the one being looked at.
     *
     * Same shape as [screenSupervisor] and for a sharper reason: reading this
     * costs the daemon a walk of the whole transcript, which reaches thirty
     * megabytes on a long run. Behind another tab it would be a poll nobody can
     * see paid for by everybody.
     *
     * The FIRST pass fetches the header on its own — cheap on the wire, and the
     * first thing somebody arriving reads — then the loop takes over with the
     * cursor, which answers "unchanged" in two numbers while nothing is moving.
     */
    private suspend fun overviewSupervisor() {
        // ⚠ THE SESSION OWNS THIS LOOP, NOT THE TAB (owner, 10-01). It used to run
        // only while Overview was showing, so every visit started from a stale map
        // and a header fetch. Now: from the moment the session opens, slow behind
        // the other tabs and fast on its own, with an immediate refresh on arrival
        // (OverviewCadence). Window presence still stops it entirely.
        combine(presence.visible, _tab) { visible, tab -> visible to (tab == SessionTab.OVERVIEW) }
            .collectLatest { (visible, onTab) ->
                // Leaving the tab — or the window — is when the sentence still in
                // the air has to land.
                if (!onTab) meta.flush()
                if (!visible) return@collectLatest
                // The window was away, perhaps for hours: what it shows is from then, until the first answer.
                sessionMap.look()
                if (onTab) overviewAsks.openMeta(name)
                // ⚠ Behind another tab the map waits until OPENING IS DONE (12-05):
                // [awaitOpened], then the settle, once per open. It used to wait for
                // the history's first answer only and then went beside the rest of
                // the open. On its own tab the map is what is on screen: at once.
                if (!onTab && !overviewOpened) {
                    awaitOpened()
                    delay(overviewSettleMs)
                    overviewOpened = true
                }
                // Once: what is held after that is the server's word, which is newer than the list's.
                if (sessionMap.name == null) sessionMap.open(name, sessions.value.firstOrNull { it.name == name }?.let { it.claudeSessionId.orEmpty() })
                var first = true
                while (scope.isActive) {
                    overviewAsks.pass(name, onTab, first, header = { client.sessionOverview(name) }, graph = { client.sessionGraph(name, it) })
                    first = false
                    delay(if (onTab) OverviewCadence.intervalMs(true) else overviewBackgroundMs)
                }
            }
    }

    /**
     * The Overview's own view state, held here so a tab switch does not rebuild
     * it from nothing: where the list was scrolled to, the density chosen, and
     * what of it is open.
     */
    val overviewList = androidx.compose.foundation.lazy.LazyListState()
    private val _overviewDensity = MutableStateFlow(com.silencelen.huginn.ui.OverviewDensity.COMPACT)
    val overviewDensity: StateFlow<com.silencelen.huginn.ui.OverviewDensity> = _overviewDensity.asStateFlow()
    fun setOverviewDensity(d: com.silencelen.huginn.ui.OverviewDensity) { _overviewDensity.value = d }
    val overviewOpen = com.silencelen.huginn.ui.OverviewOpen()

    /**
     * Teardown. RELEASES THE LEASE, and does it on the app scope rather than the
     * caller's: this runs from a composition that is being disposed, so a
     * coroutine launched on the view's own scope would be cancelled before it
     * reached the socket — which is a release that never happens and a window left
     * at this one's shape.
     */
    fun close() {
        closed = true
        job.cancel()
        lease.releaseAsync()
    }

    /**
     * Both tabs stay alive; this only selects one. Leaving the grid stops WANTING
     * geometry, which the supervisor turns into a release on the same frame —
     * that is why the tab is one of the supervisor's inputs rather than a flag the
     * poll reads.
     */
    fun openTab(t: SessionTab) {
        // THE NOTE BELONGS TO THE CARD, so it goes where the card goes. It is the
        // card's own red line ("the question is over", the daemon's refusal), and
        // on a face that draws no card it has no surface at all — it would simply
        // sit in the state until the reader came BACK to the conversation, where a
        // complaint about an answer attempt from before they were steered away is
        // stale and, if they then answered in the terminal, wrong. The steering
        // card's whole point is to move you to the pane; nothing of it should be
        // waiting when you return.
        if (!PromptGate.visible(hasQuestion = true, face = t.face)) _answerNote.value = null
        _tab.value = t
    }

    /**
     * The measured grid, in cells.
     *
     * DEBOUNCED, unlike the phone's, and the difference is real: a phone changes
     * geometry on rotation, a desktop window changes it on every frame of a drag.
     * Each distinct size would otherwise restart the poll and issue a tmux resize,
     * so dragging a window edge would walk the owner's pane through fifty shapes.
     * The first measurement is applied at once — waiting a beat to draw anything is
     * a blank pane on open.
     */
    fun setGeometry(cols: Int, rows: Int) {
        val next = PaneLease.clampCols(cols) to PaneLease.clampRows(rows)
        if (geometry.value == next) return
        if (geometry.value == null) {
            geometry.value = next
            return
        }
        geometryJob?.cancel()
        geometryJob = scope.launch {
            delay(GEOMETRY_DEBOUNCE_MS)
            geometry.value = next
        }
    }

    /**
     * Resize even though another client is attached. USER-DRIVEN ONLY: the daemon
     * refuses by default because the resize would shrink somebody's real terminal,
     * and forcing it silently is deciding that on their behalf.
     */
    fun fitAnyway() {
        forceResize = true
        restartTick.value += 1
    }

    // ------------------------------------------------------------ transcript

    /**
     * Tails the session's Claude transcript.
     *
     * The offset is a CONTROLLER field, not a loop local, precisely because this
     * loop restarts when the window is hidden and shown: restarting from null
     * re-reads the tail window, and the merge would append it to the events already
     * on screen — the same paragraphs twice.
     */
    private suspend fun transcriptLoop() {
        presence.visible.collectLatest { visible ->
            if (!visible) return@collectLatest
            var failures = 0
            while (currentCoroutineContext().isActive) {
                failures = if (pollMainOnce()) 0 else failures + 1
                awaitNextRead(failures)
            }
        }
    }

    /** The HTTP status the last failed read was answered with; null after one that landed. */
    @Volatile
    private var lastReadCode: Int? = null

    private fun ownRow(): Session? = sessions.value.firstOrNull { it.name == name }

    /**
     * The wait between two reads of the tail.
     *
     * A plain shell 409s forever, and at the flat tick that is ~24 daemon errors
     * a minute for as long as this view stays open — this client hammering its own
     * host — so a failing read climbs [Backoff.transcript]'s ladder. ⚠ BUT A NEW
     * SESSION 409s TOO, until its first prompt, and on the ladder its conversation
     * appeared about 70 s after the daemon had it (2026-11-03). [TranscriptRetry]
     * tells the two apart from the sessions list: a session whose Claude is up is
     * asked again at the healthy tick, and a laddered wait ends the moment the list
     * says Claude has come up.
     */
    private suspend fun awaitNextRead(failures: Int) {
        val row = ownRow()
        val wait = TranscriptRetry.delayMs(failures, lastReadCode, row)
        if (wait <= Backoff.TRANSCRIPT_MS) {
            // "Jump to latest" cuts the healthy tick short (backToLatest).
            withTimeoutOrNull(wait) { wake.receive() }
            return
        }
        withTimeoutOrNull(wait) {
            sessions.map { rows -> rows.firstOrNull { it.name == name } }
                .first { TranscriptRetry.wakes(row, it) }
        }
    }

    /**
     * ONE read of the session's own transcript, merged into [_page].
     *
     * The loop body is its own function so the merge and cursor rules can be
     * driven a step at a time by a test — they are the part with the failures in
     * them, and `delay` and `collectLatest` are not.
     *
     * @return true when the read landed.
     */
    internal suspend fun pollMainOnce(): Boolean {
        var ok = false
        val coldRead = cold
        val read = runCatching { client.sessionTranscript(name, if (coldRead) null else transcriptOffset) }
        lastReadCode = (read.exceptionOrNull() as? HuginnClient.HuginnException)?.code
        read
            .onSuccess { page ->
                ok = true
                // Same tmux name, different Claude session: both handles
                // into the old transcript are void (the offset is a byte
                // position in a file this session never wrote), so drop
                // them and let the next poll read the new tail.
                val restart = isTranscriptRestart(_page.value, page)
                val first = !restart && window.start == null
                if (restart) {
                    transcriptOffset = null
                    cold = false
                    earlier.reset()
                    indexFeed.reset()
                    publish { HistoryWindow.tail(it, page, reading) }
                } else if (coldRead) {
                    // "Jump to latest": the tail read afresh replaces the detached
                    // window, and a page on its way for the old one is dropped.
                    cold = false
                    transcriptOffset = page.nextOffset
                    earlier.reset()
                    publish { HistoryWindow.reattach(it, page) }
                } else {
                    transcriptOffset = page.nextOffset
                    // :core's window, shared with the phone: past the ceiling it gives
                    // up its far end, never the rows being read, never with a gap.
                    publish { HistoryWindow.tail(it, page, reading) }
                }
                // The ruler's index: whole once the history is on screen, then
                // carried on with what the tail brings.
                if (!restart) indexFeed.page(page, start = first)
                _transcriptError.value = null
                _neverRan.value = false
            }
            .onFailure { e ->
                // Only while nothing has ever landed. Once a page is on
                // screen a blip must leave it there rather than replacing
                // a session's whole history with an error sentence.
                if (_page.value == null) {
                    val code = (e as? HuginnClient.HuginnException)?.code
                    _neverRan.value = code == 404 || code == 409
                    _transcriptError.value = LinkWords.of(e, "The conversation could not be loaded.")
                }
            }
        // A read cut short (the window was hidden) has answered nothing.
        if (read.exceptionOrNull() !is kotlinx.coroutines.CancellationException) historyAnswered.value = true
        return ok
    }

    // -------------------------------------------------------- agent streams

    /**
     * Tails the PICKED agent's transcript, and only while one is picked.
     *
     * A second loop rather than a branch inside [transcriptLoop], for the reason
     * [_agentPage] is a second page: the main tail must keep running underneath.
     * Reading an agent stream is a way of looking more closely at a session that
     * is still going, not a way of leaving it.
     */
    private suspend fun agentLoop() {
        combine(presence.visible, _selectedStream) { visible, stream -> visible to stream }
            .collectLatest { (visible, stream) ->
                if (!visible || stream == null) return@collectLatest
                var failures = 0
                while (currentCoroutineContext().isActive) {
                    failures = if (pollAgentOnce(stream)) 0 else failures + 1
                    // "Jump to latest" cuts the wait short (agentBackToLatest).
                    withTimeoutOrNull(Backoff.transcript(failures)) { agentWake.receive() }
                }
            }
    }

    /**
     * ONE read of one agent's transcript, merged into [_agentPage].
     *
     * TWO failures, and only one of them is about the feature.
     *
     * A **404** without the daemon's own [StreamPicker.AGENT_GONE] sentence has
     * exactly one expected cause: a daemon older than 3.0.0 has no such route at
     * all. Saying so and disabling the strip is the documented compat answer — an
     * empty body under a working picker would read as "this agent did nothing".
     *
     * A **404 that says "no such agent"** is about this one id: the route
     * answered, and the id is not in the session's agents directory. In practice
     * the session's state file named a different transcript between the list and
     * this read (a nested `claude -p` in the pane rewrote it, 2026-10-04), so the
     * chip came from another session's agent set. The strip stays, the sentence
     * goes on it, and the list is asked for again at once so the chip goes.
     *
     * **ANYTHING ELSE** is about this one agent, so the strip stays alive and the
     * daemon's own sentence goes on it. A 400 used to fall through here into the
     * `_agentPage == null` branch, which showed the error only while nothing had
     * ever loaded and never once turned the strip off — the reader got a chip
     * that silently did nothing. It must NOT flip [streamsSupported]: a daemon
     * that answers 400 has the route, and taking the picker away because one id
     * was rejected loses every other chip with it.
     *
     * @return true when the read landed.
     */
    internal suspend fun pollAgentOnce(agentId: String): Boolean {
        var ok = false
        var refreshList = false
        val coldRead = agentStream.cold
        runCatching { client.agentTranscript(name, agentId, agentStream.tailFrom()) }
            .onSuccess { page ->
                ok = true
                // The conversation's rules ([StreamWindow]), under the agent's lock: a
                // page of the pager's lands before or after this, never in between, and a
                // restart or a cold read drops the one in flight for the old window.
                synchronized(agentLock) {
                    // Read for an agent the reader has since left: the window is the next one's.
                    if (_selectedStream.value != agentId) return@synchronized
                    if (agentStream.land(page, coldRead)) agentEarlier.reset()
                    publishAgent()
                }
                _streamNote.value = null
            }
            .onFailure { e ->
                val code = (e as? HuginnClient.HuginnException)?.code
                if (code == 404 && e.message == StreamPicker.AGENT_GONE) {
                    _streamNote.value = e.message
                    refreshList = true
                } else if (code == 404) {
                    _streamsSupported.value = false
                    _streamNote.value = STREAMS_UNSUPPORTED
                } else {
                    // Verbatim, and whether or not a page is already on screen:
                    // the note sits on the STRIP, not in the conversation, so it
                    // costs the reader nothing and it is the only place the
                    // daemon's reason ever appears.
                    _streamNote.value = LinkWords.of(e, "This helper's conversation could not be loaded.")
                }
            }
        if (refreshList) pollAgentListOnce()
        return ok
    }

    /**
     * The agents themselves, for the strip.
     *
     * `all = true`, and that is load-bearing now rather than habit: the strip
     * shows only what is running, but the `…` pill exists to get BACK into a
     * transcript that settled, and the route's default 45-minute window would
     * hide exactly the older runs somebody unfolds the pill to reach — while the
     * count on the pill went on claiming they were there.
     */
    private suspend fun agentListLoop() {
        presence.visible.collectLatest { visible ->
            if (!visible) return@collectLatest
            historyAnswered.first { it }
            while (currentCoroutineContext().isActive) {
                pollAgentListOnce()
                // A failure is an answer too: a strip that cannot load holds no map.
                agentsAnswered.value = true
                if (stripCanMove()) {
                    delay(agentsPollMs)
                } else {
                    // ⚠ AN IDLE STRIP IS NOT POLLED EVERY TEN SECONDS. Nothing on it
                    // is live and nothing is working, so the next poll would answer
                    // the same rows - and `agents?all=1` is the most expensive read a
                    // session has (it reads the tail of every agent the session ever
                    // ran; 2.9 s, in one synchronous pass, for ~160 of them). The
                    // history's own poll says when the session works again, which is
                    // when agents start; a slow poll catches anything else.
                    withTimeoutOrNull(AGENTS_IDLE_POLL_MS) { _page.first { it.working() } }
                }
            }
        }
    }

    /**
     * Whether the strip can change before the next poll: an agent on it is live,
     * or the session is working (or has background agents), which is when agents
     * start. The clock is the one the view uses for the same chips.
     */
    private fun stripCanMove(): Boolean {
        val page = _page.value
        if (page.working()) return true
        val nowSec = page?.lastActivityTs?.takeIf { it > 0 } ?: 0L
        return StreamPicker.items(_agents.value, nowSec).any { it.running }
    }

    private fun TranscriptPage?.working(): Boolean =
        this != null && (state == "running" || running || bgAgents > 0 || (activity?.subagents ?: 0) > 0)

    /** One pass of [agentListLoop]; the loop above is delay and presence only. */
    internal suspend fun pollAgentListOnce() {
        runCatching { client.sessionAgents(name, all = true) }
            .onSuccess { _agents.value = it.agents }
    }

    /** The picked agent's own history walk, the same shape as [loadEarlier]. */
    fun loadEarlierAgent(retry: Boolean = false) {
        if (_selectedStream.value != null) agentEarlier.loadEarlier(retry)
    }

    // ---------------------------------------------------------------- screen

    /**
     * Owns the lease across every restart of the screen poll.
     *
     * `collectLatest` cancels the running poll on any change, so the reconcile
     * below runs on EVERY transition including becoming hidden — which is the
     * transition that matters, because a hidden window that keeps its lease is the
     * failure this whole design is shaped around.
     */
    private suspend fun screenSupervisor() {
        combine(presence.visible, _tab, geometry, restartTick, _live) { visible, tab, geom, tick, live ->
            PollKey(visible, tab == SessionTab.SCREEN, live, geom?.first, geom?.second, tick)
        }.collectLatest { key ->
            // TWO DIFFERENT QUESTIONS, and conflating them is what flapped the
            // owner's pane. `report` is what this window can draw and travels on
            // every poll; `want` is a CLAIM over their tmux window, and only the
            // live keyboard mode makes one (owner decision 52).
            val report = PaneLease.reported(name, key.visible, key.grid, key.cols, key.rows)
            val want = PaneLease.wanted(name, key.visible, key.grid, key.live, key.cols, key.rows)
            // Release-first, before a single byte of the new geometry goes out.
            lease.reconcile(want)
            // Not visible: no poll at all. The poll is what renews the lease, so
            // this line and the release above are the same safety property twice.
            if (!key.visible) return@collectLatest
            screenLoop(report, live = want != null, drawn = key.grid)
        }
    }

    /**
     * @param report the geometry to DESCRIBE — what this window can draw.
     * @param live   whether this poll also CLAIMS the tmux window at that size.
     *   The two are separate on purpose: the pane is captured as it is, so a
     *   client can say how big it is without reshaping anybody's terminal.
     * @param drawn  the Screen tab is showing the pane. Behind it (Conversation,
     *   Overview) the poll is there for the question, the header and the work
     *   strip, and waits [SCREEN_BEHIND_MS] after each new frame before asking
     *   for the next one.
     *
     * ⚠ A BUSY PANE CHANGES ON EVERY TICK. The long poll answers as soon as the
     * hash differs, and Claude Code's spinner and timer redraw several times a
     * second, so a working session's poll came back every ~280 ms and asked
     * again at once: 3.6 captures a second for as long as the conversation was
     * open, nobody looking at the pane. An idle pane still parks for the whole
     * window, and the Screen tab still follows every frame.
     */
    private suspend fun screenLoop(report: PaneLease.Want?, live: Boolean = false, drawn: Boolean = true) {
        var known: String? = _screen.value?.hash
        // The queue this poll holds (appd 3.29): echoed as `qheld`, so a frame
        // carries the queued items only when they changed.
        val queueFeed = ScreenQueueFeed()
        var failures = 0
        while (currentCoroutineContext().isActive) {
            val useForce = forceResize
            runCatching {
                client.screen(
                    name = name,
                    cols = report?.cols,
                    rows = report?.rows,
                    // Reporting a size is not claiming the window; this is.
                    live = live,
                    knownHash = known,
                    // The first request of a loop asks for the frame outright; a
                    // parked poll on a screen we have never seen is a blank pane
                    // for up to 25 seconds.
                    waitMs = if (known == null) 0 else SCREEN_WAIT_MS,
                    force = useForce,
                    queueHash = queueFeed.echo(),
                )
            }.onSuccess { answer ->
                val s = queueFeed.take(answer)
                failures = 0
                _screenError.value = null
                // ONE SHOT. A force that stuck would renew the lease forcibly on
                // every later poll, so its expiry could never fire.
                if (useForce) forceResize = false
                if (s.unchanged) {
                    // No repaint, but the flags moved: whether somebody attached,
                    // whether the size is still leased, whether a resize is being
                    // refused. Copying only those preserves `hash`, which is what
                    // keeps the echo from re-consuming on a no-change timeout.
                    known = s.hash
                    looked(_screen.value)
                    _screen.value = _screen.value?.copy(
                        attachedClients = s.attachedClients,
                        sizeLeased = s.sizeLeased,
                        leaseHeldBy = s.leaseHeldBy,
                        resizeBlocked = s.resizeBlocked,
                    )
                } else {
                    known = s.hash
                    looked(s)
                    _screen.value = s
                    onFrame(s)
                    if (!drawn) delay(SCREEN_BEHIND_MS)
                }
            }.onFailure { e ->
                if ((e as? HuginnClient.HuginnException)?.code == 404) {
                    // The session ended under the viewer. Looping on a 404 forever
                    // is the one failure mode worse than showing a stale pane.
                    _gone.value = true
                    return
                }
                failures += 1
                if (_screen.value == null) _screenError.value = LinkWords.of(e, "The screen could not be loaded.")
                // Never null the screen already on display: a network blip must not
                // blank a pane the reader is using.
                delay(Backoff.screen(failures))
            }
        }
    }

    /** An authoritative frame. It settles the optimistic echo and the prompt note. */
    private fun onFrame(s: Screen) {
        val cur = s.cursorX to s.cursorY
        _echo.value = LocalEcho.frame(_echo.value, prevCursor, cur)
        prevCursor = cur
        // The card's question when the registry has one, else the pane's prompt.
        val fp = PromptGate.cardQuestion(s.questions)?.fingerprint ?: s.prompt?.fingerprint
        // A different question is a different answer: whatever the last one had to
        // say about a refusal does not apply to this one.
        if (fp != lastPromptFingerprint) {
            lastPromptFingerprint = fp
            _answerNote.value = null
        }
    }

    /**
     * Scrollback, on demand and ONCE. Tens of kilobytes that do not change while
     * they are read, so folding them into the poll would pay for them every second
     * for nothing. Carries no geometry, so it takes no lease.
     */
    fun loadScrollback() {
        if (_loadingScrollback.value || _scrollback.value != null) return
        _loadingScrollback.value = true
        scope.launch {
            runCatching { client.screen(name, history = HISTORY_LINES) }
                .onSuccess { _scrollback.value = it.scrollback }
                .onFailure { _screenError.value = LinkWords.of(it, "What is further up could not be loaded.") }
            _loadingScrollback.value = false
        }
    }

    // ---------------------------------- a background agent's requests (appd 3.20)
    //
    // No dialog on the pane, so neither the screen poll nor the registry carries
    // them: their own small route, read every few seconds while the view is open.
    // They never make the session "need you" and never hold a send.

    private val _agentRequests = MutableStateFlow<List<com.silencelen.huginn.data.AgentRequest>>(emptyList())
    val agentRequests: StateFlow<List<com.silencelen.huginn.data.AgentRequest>> = _agentRequests.asStateFlow()
    private val _agentRequestNotes = MutableStateFlow<Map<String, String>>(emptyMap())
    val agentRequestNotes: StateFlow<Map<String, String>> = _agentRequestNotes.asStateFlow()
    private val _agentRequestAnswering = MutableStateFlow<Set<String>>(emptySet())
    val agentRequestAnswering: StateFlow<Set<String>> = _agentRequestAnswering.asStateFlow()

    private suspend fun agentRequestLoop() {
        while (true) {
            runCatching { client.agentRequests(name) }.onSuccess { list ->
                _agentRequests.value = list
                val ids = list.map { it.id }.toSet()
                _agentRequestNotes.value = _agentRequestNotes.value.filterKeys { it in ids }
            }
            kotlinx.coroutines.delay(AGENT_REQUEST_POLL_MS)
        }
    }

    /** Allow or deny one background agent's request; a gone one drops quietly. */
    fun answerAgentRequest(r: com.silencelen.huginn.data.AgentRequest, allow: Boolean) {
        if (r.id in _agentRequestAnswering.value) return
        _agentRequestAnswering.value = _agentRequestAnswering.value + r.id
        scope.launch {
            runCatching { client.answerAgentRequest(name, r.id, allow, r.digest) }
                .onSuccess { result ->
                    when (result) {
                        com.silencelen.huginn.data.AgentRequestAnswer.OK,
                        com.silencelen.huginn.data.AgentRequestAnswer.GONE -> {
                            _agentRequests.value = _agentRequests.value.filterNot { it.id == r.id }
                            _agentRequestNotes.value = _agentRequestNotes.value - r.id
                        }
                        com.silencelen.huginn.data.AgentRequestAnswer.ON_PANE ->
                            _agentRequestNotes.value = _agentRequestNotes.value +
                                (r.id to com.silencelen.huginn.ui.AgentRequestLabels.ON_PANE)
                        com.silencelen.huginn.data.AgentRequestAnswer.CHANGED ->
                            _agentRequestNotes.value = _agentRequestNotes.value +
                                (r.id to com.silencelen.huginn.ui.AgentRequestLabels.CHANGED)
                    }
                }
                .onFailure { e ->
                    _agentRequestNotes.value = _agentRequestNotes.value + (r.id to (LinkWords.of(e, "Could not answer")))
                }
            _agentRequestAnswering.value = _agentRequestAnswering.value - r.id
        }
    }

    // --------------------------------------------------------------- answering
    //
    // Two routes. `answerQuestion` is the card's (since 2026-10-23): it answers a
    // REQUEST from the daemon's registry by id, through Claude Code's own hook —
    // every question of an ask at once, a permission with "always allow", a plan
    // with feedback. The three below are the older client half of `POST /answer`
    // (a pane row by number): no card calls them since decision 23, but the
    // `huginn://` notification links still do, and they keep the fingerprint
    // rule and the 409 vocabulary in one place.

    private val _questionEnds = MutableStateFlow(QuestionEnds())

    /** What became of the questions that ended by themselves. */
    val questionEnds: StateFlow<QuestionEnds> = _questionEnds.asStateFlow()

    /** The card shows [question] now, or none. For every answer of the server, also one without news: that it still stands is one. */
    fun seesQuestion(question: com.silencelen.huginn.data.SessionQuestion?, screen: Screen? = null) {
        _questionEnds.update { it.sees(question, ServerClock.app.nowMs(), screen?.questionsOver, screen?.questions ?: listOfNotNull(question)) }
    }
    private fun looked(s: Screen?) { if (s != null) seesQuestion(PromptGate.cardQuestion(s.questions), s) }

    fun closeQuestionEnd() { _questionEnds.update { it.closed() } }

    suspend fun wholePlan(q: com.silencelen.huginn.data.SessionQuestion) = client.wholePlan(name, q.id)

    /**
     * Answers a registry question. [body] comes from `QuestionAnswers`; the
     * question's own fingerprint goes with it, REQUIRED, so the daemon can refuse
     * an answer meant for a request that has since changed. `unbound` (the hook
     * did not take it and the keys cannot say it) steers to the Screen tab, where
     * the dialog can still be answered by hand; `gone` and `changed` are the
     * card's own red line.
     */
    fun answerQuestion(q: com.silencelen.huginn.data.SessionQuestion, body: kotlinx.serialization.json.JsonObject) {
        val fp = q.fingerprint
        if (fp.isNullOrEmpty()) {
            _answerNote.value = "This question cannot be answered safely from here. Answer it on the Screen tab."
            return
        }
        if (_answering.value) return
        _answering.value = true
        _answerNote.value = null
        scope.launch {
            runCatching { client.answerQuestion(name, q.id, body, fp) }
                .onSuccess { r ->
                    if (r.ok) {
                        clearQuestionDraft(q.id)                 // answered — drop the draft
                        _questionEnds.update { it.answered(q) }
                    } else {
                        if (r.over) clearQuestionDraft(q.id)
                        val late = if (r.over) _questionEnds.value.refused(q, ServerClock.app.nowMs(), r) else null
                        if (late != null) _questionEnds.value = late
                        else if (r.reason == "unbound") openTab(SessionTab.SCREEN)
                        else _answerNote.value = r.error ?: "The question is over."
                    }
                }
                .onFailure { e -> _answerNote.value = LinkWords.of(e, "Could not answer.") }
            _answering.value = false
        }
    }

    /**
     * Answers the question on the pane.
     *
     * THE FINGERPRINT IS MANDATORY. It identifies which question is being answered
     * and the host refuses an answer whose pane has moved on — without it, a digit
     * lands in whatever is on screen now, on a root-equivalent agent host. The
     * daemon publishes one with every prompt, so the refusal below cannot fire in
     * practice; it exists so that a daemon which stops publishing one degrades to
     * "cannot answer" instead of "answers blind".
     */
    fun answer(option: Int) = submitAnswer(_screen.value?.prompt?.fingerprint) { fp ->
        client.answerPrompt(name, option, fp)
    }

    /**
     * Multi-select. Sends the full DESIRED set; the host diffs it against the
     * dialog's current checkboxes and presses only the digits that differ, because
     * the owner may have half-answered in tmux and pressing every desired digit
     * would un-check exactly those.
     */
    fun answerMulti(options: List<Int>) = submitAnswer(_screen.value?.prompt?.fingerprint) { fp ->
        client.answerPromptMulti(name, options.sorted(), fp)
    }

    /**
     * An answer to the DEGRADED card — the hook knows the question but the pane
     * scrape could not read the dialog. The host re-checks the live pane; if the
     * run has become readable the fingerprints agree and the digit lands, else it
     * refuses with reason=undetected and the Screen tab is where answering has to
     * happen — so that refusal steers there.
     */
    fun answerDegraded(option: Int) = submitAnswer(_screen.value?.ask?.fingerprint) { fp ->
        client.answerPrompt(name, option, fp)
    }

    private fun submitAnswer(
        fingerprint: String?,
        call: suspend (String) -> com.silencelen.huginn.data.AnswerResult,
    ) {
        if (fingerprint.isNullOrEmpty()) {
            _answerNote.value = "This question cannot be answered safely from here. Answer it on the Screen tab."
            return
        }
        if (_answering.value) return
        _answering.value = true
        _answerNote.value = null
        scope.launch {
            runCatching { call(fingerprint) }
                .onSuccess { r ->
                    if (!r.ok) {
                        // The dialog is on screen but unreadable to the scrape:
                        // the Screen tab is the one place it CAN be answered, so
                        // the refusal STEERS there instead of explaining itself.
                        // The note is not also set for this case, because the
                        // Screen face draws no card to put it in — it would only
                        // surface later, back on the conversation, as a complaint
                        // about an attempt the reader has since answered by hand.
                        // Through openTab so both routes to the pane behave alike.
                        if (r.reason == "undetected") openTab(SessionTab.SCREEN)
                        else _answerNote.value = r.error ?: "The question is over."
                    }
                }
                // A 409 arrives here, carrying the daemon's own sentence. It is an
                // ORDINARY outcome — the click was right when it was offered — so
                // it is reported and never retried.
                .onFailure { e -> _answerNote.value = LinkWords.of(e, "Could not answer.") }
            _answering.value = false
        }
    }

    // ------------------------------------------------------------- live input

    private val ops = Channel<LiveInput.Op>(Channel.UNLIMITED)

    /** Typed text: echoed optimistically, then delivered. */
    fun typeText(text: String) {
        if (text.isEmpty()) return
        _echo.value = LocalEcho.typed(_echo.value, text)
        ops.trySend(LiveInput.Op.Text(text))
    }

    /**
     * Named tmux keys. Only an all-backspace batch is predictable; anything else —
     * Enter, arrows, Tab, a control key — mutes the echo until a real frame
     * settles what it did, because a wrong prediction is a ghost character
     * floating in a live pane.
     */
    fun sendKeys(keys: List<String>) {
        if (keys.isEmpty()) return
        _echo.value =
            if (keys.all { it == "BSpace" }) keys.fold(_echo.value) { acc, _ -> LocalEcho.backspace(acc) }
            else LocalEcho.otherKey(_echo.value)
        ops.trySend(LiveInput.Op.Key(keys))
    }

    /** Esc goes to the pane by another way than [sendKeys]: what was foretold of it is not to be relied on until it has been drawn. */
    fun paneChanges() { _echo.value = LocalEcho.otherKey(_echo.value) }

    /**
     * A composed line: text and Enter in ONE request, so nothing can interleave.
     *
     * A [scratchpadId] reaches the pane as a PATH the daemon writes beside its
     * store — a page holds more than a pane accepts in one paste, and a run with
     * the file can re-read it as it changes.
     */
    fun sendLine(text: String, thenEnter: Boolean = true, scratchpadId: String? = null, shell: Boolean = false) {
        scope.launch { sendLineNow(text, thenEnter, scratchpadId, shell) }
    }

    /** Deletes one queued message by its id (appd 3.22.0); the rules are `:ui`'s QueuedMessageController. */
    suspend fun deleteQueued(id: String) = client.deleteQueued(name, id)

    /** Dismiss on the side-question card: appd closes that `/btw` overlay, or says why it sent nothing. */
    suspend fun dismissSide(id: String) = client.dismissSide(name, id)

    /** Rewords one queued message by its id; empty text deletes (the daemon's rule). */
    suspend fun editQueued(id: String, text: String) = client.editQueued(name, id, text)

    /** The same for one the server holds: not where another device has changed it since it said [was]. */
    suspend fun changeHeld(id: String, text: String, was: String) = client.editQueued(name, id, text, was)

    /** All that a message the server holds says. */
    suspend fun heldText(id: String): String = client.heldMessage(name, id).text

    @Volatile private var closed = false

    /**
     * The same send, but the caller learns whether it LANDED. The composer path
     * needs the answer: its field was emptied on press, and a network refusal
     * with no answer left the text (and the attached page) existing nowhere.
     */
    suspend fun sendLineNow(
        text: String,
        thenEnter: Boolean = true,
        scratchpadId: String? = null,
        /**
         * A Claude Code shell-mode (`!`) command, decided by `ShellMode` at the
         * composer: the daemon types the `!`, the command and Enter itself (appd
         * 3.17). Its 400 (a multi-line command) and the 409 a bare `!` message
         * gets without the flag both land in [screenError], in the daemon's words.
         */
        shell: Boolean = false,
        /**
         * What the Screen tab showed when this was sent there: a line for the shell in it goes to it ([HuginnClient.sendLine]).
         * Null for one sent elsewhere. A page and a `!` command are for Claude, wherever they are sent.
         */
        seen: Screen? = null,
        /** The session that it is for: that may have got another name while this waited for its files. */
        to: SentTo = SentTo(name, null),
        /** Whether it had to wait before it came here. */
        waited: Boolean = false,
        /** How the lines before it stood as Send was pressed, where it had to wait since then: see [HuginnClient.linesNow]. */
        pressed: HuginnClient.LinesThen? = null,
        /** Is given why it did not go, before anything is said of that here, and answers whether it has said that itself, with the words. */
        failed: suspend (Throwable) -> Boolean = { false },
    ): Boolean {
        _echo.value = LocalEcho.otherKey(_echo.value)
        return runCatching {
            to.sends(client, waited) { to, since ->
                if (seen != null && thenEnter && scratchpadId == null && !shell) client.sendLine(to, text, seen, since, pressed)
                else client.sendKeys(
                    to,
                    text = text,
                    keys = if (thenEnter) listOf("Enter") else emptyList(),
                    scratchpadId = scratchpadId,
                    shell = shell,
                    createdAt = since,
                )
            }
        }
            .onSuccess { noteSend(it, text) }
            .fold(
                onSuccess = { true },
                onFailure = {
                    // Its words are said then, with the session that they were for: this one may be the next with its name.
                    if (it !is HuginnClient.LeftAtPromptException && failed(it)) return false
                    // Whoever has gone on to something else took it for sent. (One that was given up with this session's view has no answer to tell.)
                    if (closed && it !is kotlinx.coroutines.CancellationException) saysAway("“${to.name}”: " + if (it is HuginnClient.LeftAtPromptException) SharedQueue.leftAtPrompt(it.how, text, it.message) else HuginnClient.notSent(it))
                    // The text is in the pane already, or may be, so the box must not get it back. The line over the box says
                    // so, and stays: the next frame of the pane takes [screenError] away.
                    if (it is HuginnClient.LeftAtPromptException) _draftNotice.value = SharedQueue.leftAtPrompt(it.how, text, it.message)
                    // The text goes back into the box, and this has to be read before it is sent again: it stays, too.
                    else if (HuginnClient.arrivalUnknown(it)) _draftNotice.value = it.message
                    else {
                        val said = LinkWords.of(it, "Not sent.")
                        _screenError.value = said
                        // Only the Screen tab draws that line. On the others the text came back into the box without a word.
                        if (tab.value != SessionTab.SCREEN && _draftNotice.value == null) _draftNotice.value = HuginnClient.notSent(it)
                    }
                    it is HuginnClient.LeftAtPromptException
                },
            )
    }

    // ------------------------------------------------------------ the send queue
    //
    // ⚠ THE MESSAGE THAT "JUST DISAPPEARS" (owner, P1). A send into a session that
    // is mid-turn is HELD by the daemon until the turn ends — `keys` answers
    // `{ok, queued, position, delivered:false}` and the text lands minutes later.
    // The desktop threw that answer away: the composer emptied, the transcript
    // showed nothing, and there was no way to tell a queued message from a lost
    // one. Which is the same screen as a bug, so it was read as one.
    //
    // The queue is the DAEMON'S, not this client's: two clients can have the same
    // session open and the send outlives the socket, so this is a poll of
    // `/typing` rather than anything remembered here. It is cheap (an in-memory
    // queue and a cached gate result, no transcript) and it stops the moment the
    // queue drains.

    private val _sendQueue = MutableStateFlow(TypingState())

    /** What the daemon is still holding for this session. Empty means nothing. */
    val sendQueue: StateFlow<TypingState> = _sendQueue.asStateFlow()

    private var queueWatch: Job? = null

    private val _draftNotice = MutableStateFlow<String?>(null)

    /**
     * ⚠⚠ D-7 / DECISION 59. "Your message was sent into text someone was still
     * typing" — null almost always.
     *
     * The draft hold has a ceiling (60 s after the last live-view keystroke) and
     * when it is reached the message goes in on top of the draft and both are
     * submitted as one prompt. This client watched `draft in progress` and
     * `say OK2` leave as `draft in progresssay OK2` and said nothing at all: the
     * queued line simply disappeared. The daemon now reports it, on the send's
     * own answer when the delivery was synchronous and on `/typing` otherwise,
     * and this is where the reader is told.
     *
     * Cleared by [dismissDraftNotice] or by the next send — a notice about the
     * message before last is noise about something already dealt with.
     *
     * The same line says it when a text went to a shell and is not through there ([sendLineNow]).
     */
    val draftNotice: StateFlow<String?> = _draftNotice.asStateFlow()

    /**
     * The `at` already reported, so the SAME merge is not raised again on every
     * poll. The daemon keeps `intoDraft` for an hour on purpose (a parked client
     * must still see it), which means it is read repeatedly by design.
     */
    private var draftNoticeAt: Long = 0

    fun dismissDraftNotice() { _draftNotice.value = null }

    /** Raises the notice for a merge this controller has not reported yet. */
    private fun noteIntoDraft(into: IntoDraft?) {
        val at = into?.at ?: return
        if (at <= 0 || at == draftNoticeAt) return
        val words = SharedQueue.draftNotice(into) ?: return
        draftNoticeAt = at
        _draftNotice.value = words
    }

    /**
     * What a send just did, folded in.
     *
     * [SendKeysResult.landed] rather than `delivered`, because an OLD daemon
     * answers a bare `{"ok":true}` — which decodes to `delivered = false` with
     * nothing queued. Reading `delivered` alone would put a permanent "Queued"
     * line under the composer of every pre-queue host.
     */
    fun noteSend(result: SendKeysResult, text: String? = null) {
        if (text != null) queued.sent(name, text, result, System.currentTimeMillis())
        // A new send supersedes the last notice: what the reader needs to know is
        // where THIS message went, and a strip about the previous one on top of
        // that is two claims about one composer.
        _draftNotice.value = null
        // ⚠ BEFORE THE `landed` RETURN. A delivery that went into somebody's
        // draft is `delivered:true` — it landed, on top of something — so a check
        // after the early return would never fire for the synchronous case, which
        // is the one the sender is standing there watching.
        noteIntoDraft(result.intoDraft)
        // ⚠ BEFORE THE `landed` RETURN, WHICH A DUPLICATE ALWAYS SATISFIES. The
        // daemon recognised this text as one it already holds (or delivered
        // seconds ago) and did not take it twice — nothing is queued, so the
        // early return above fired and the composer emptied with no word at all,
        // on the one send whose fate a reader most wants explained. SendQueue
        // owns the sentence; both clients say it.
        if (result.duplicate) {
            _sendQueue.value = TypingState(
                queued = result.queued,
                delivering = false,
                blockedBy = SharedQueue.DUPLICATE_REASON,
            )
            // Still watched: the next /typing answer is the daemon's own account
            // of what is actually pending, and it replaces this seed — which is
            // how the line clears itself once the original has landed.
            watchQueue()
            return
        }
        if (result.landed) return
        // ⚠ AND `blockedBy`, WHICH THIS USED TO THROW AWAY. The composer line is
        // drawn from this state until the first `/typing` poll answers, and with
        // only a count in it the line fell through to "will send when Claude
        // finishes its turn" — a turn that, on a session created a second ago, has
        // not begun. Two seconds of the wrong sentence on the most common wait
        // there is, then a silent correction. appd 3.1.2 says the word on the
        // send's own answer; null from an older daemon keeps the old line.
        _sendQueue.value = TypingState(
            queued = result.queued,
            delivering = false,
            blockedBy = result.blockedBy,
            view = result.view,
        )
        watchQueue()
    }

    /**
     * One reading of the daemon's queue. Returns whether anything is still held.
     *
     * Separate from the loop so it can be driven directly in a test — the loop
     * itself is a `delay` on a real dispatcher, which is not where the mistakes
     * live and is exactly where a suite becomes a race.
     *
     * A failed poll leaves the last known state ALONE rather than clearing it: a
     * network blip is not evidence that a held message was delivered, and saying
     * so is the very claim this exists to stop making.
     */
    suspend fun pollQueueOnce(): Boolean {
        val asked = System.currentTimeMillis()
        val state = runCatching { client.typingStatus(name) }.getOrNull() ?: return true
        _sendQueue.value = state
        queued.holds(name, state, asked)
        // ⚠ ONCE THE QUEUE IS EMPTY, and not before: `intoDraft` outlives the
        // queue, so while a LATER message is still waiting it describes a
        // delivery whose result the reader has not seen yet. SharedQueue owns
        // that rule so both clients obey the same one.
        if (SharedQueue.draftNoticeReady(state)) noteIntoDraft(state.intoDraft)
        return state.queued > 0
    }

    /** The server holds something for this session, whoever sent it and whenever: the line under the conversation says so, as after a send from here. */
    fun watchHeld() = watchQueue()

    private fun watchQueue() {
        if (queueWatch?.isActive == true) return
        queueWatch = scope.launch {
            while (currentCoroutineContext().isActive) {
                delay(QUEUE_POLL_MS)
                if (!pollQueueOnce()) break
            }
        }
    }

    /**
     * ONE drainer, sending sequentially.
     *
     * The version this replaces on the phone launched a coroutine per keystroke,
     * and independent requests are not ordered — type `ls` fast enough and the pane
     * received `sl`. A single drainer sending merged ops in turn makes ordering a
     * property of the design rather than of network luck. The beat before draining
     * is what lets a burst coalesce into one request.
     */
    private suspend fun keyDrainer() {
        while (currentCoroutineContext().isActive) {
            val first = ops.receive()
            delay(BURST_MS)
            val batch = ArrayList<LiveInput.Op>()
            batch.add(first)
            while (true) {
                val more = ops.tryReceive().getOrNull() ?: break
                batch.add(more)
            }
            for (op in LiveInput.merge(batch)) {
                runCatching {
                    when (op) {
                        is LiveInput.Op.Text -> client.sendKeys(name, text = op.text)
                        is LiveInput.Op.Key -> client.sendKeys(name, keys = op.keys)
                    }
                }.onFailure { _screenError.value = LinkWords.of(it, "The keys did not arrive.") }
            }
        }
    }

    val prompt: PanePrompt? get() = _screen.value?.prompt

    companion object {
        /** Long-poll window. The daemon caps `wait` at 30s; this leaves it room. */
        const val SCREEN_WAIT_MS: Int = 25_000

        /**
         * How long the pane poll waits after a new frame while the Screen tab is
         * not showing (see screenLoop). A second: the work strip's timer moves in
         * seconds, and a question lands on the card within one.
         */
        const val SCREEN_BEHIND_MS: Long = 1_000

        /** A drag changes geometry every frame; a tmux resize per frame is absurd. */
        const val GEOMETRY_DEBOUNCE_MS: Long = 250

        /** Let a burst of keystrokes accumulate into one request. */
        const val BURST_MS: Long = 15

        /**
         * How often to ask what is still held. Two seconds: the thing being waited
         * on is a Claude turn, which is measured in tens of seconds at best, and
         * the route is cheap but not free.
         */
        const val QUEUE_POLL_MS: Long = 2_000

        /** Scrollback depth; the daemon clamps to 2000. */
        const val HISTORY_LINES: Int = 2_000

        /** How often the map asks whether anything happened. Its cursor makes that cheap. */
        /** The Overview tab's pace. Behind it, [OverviewCadence.BACKGROUND_MS]. */
        const val OVERVIEW_POLL_MS: Long = OverviewCadence.FOREGROUND_MS

        /**
         * How often the agent LIST is re-read. Slower than the transcript tail: a
         * new subagent is a rarer event than a new line from one, and `?all=1`
         * lifts the recency filter so the answer grows rather than churning.
         */
        const val AGENTS_POLL_MS: Long = 10_000

        /** The idle strip's poll: nothing on it live, the session not working. */
        const val AGENTS_IDLE_POLL_MS: Long = 60_000

        /**
         * The one expected reason the strip is disabled — the daemon is older than
         * 3.0.0 and has no agent-transcript route. A literal, because the test
         * asserts the sentence a reader will actually see.
         */
        const val STREAMS_UNSUPPORTED: String = "This needs Huginn 3.0 or newer on the server."
    }
}

/**
 * What to say under the composer about a message the daemon is holding.
 *
 * ⚠ THE WHOLE POINT IS THAT SILENCE IS A LIE HERE. A send into a busy session is
 * accepted, queued and delivered when the turn ends — but the composer empties on
 * press, so with nothing said the screen is identical to a message that was
 * dropped. The owner reported it as exactly that: it "just disappears".
 *
 * A pure function of the daemon's own answer, so the sentence can be asserted
 * without a composition — and so the two ways it can be wrong are both testable:
 * a line that never appears (the bug) and a line that never CLEARS (worse, since
 * it would claim a delivered message is still waiting).
 */
object SendQueue {

    /**
     * The one line, or null for "say nothing".
     *
     * Errors win over the count and are shown VERBATIM: the daemon knows why it
     * could not deliver (a dead pane, a refused write) and any paraphrase here
     * would be this client guessing about the other end of a queue it does not own.
     */
    /**
     * The notice for a delivery that went into somebody's draft, or null.
     *
     * A thin arm onto `:core`'s `SendQueue`, kept here so the desktop's own suite
     * reaches it by the same name as every other sentence on this screen — the
     * wording itself must not fork, which is why the string lives in `:core`.
     */
    fun draftLine(state: TypingState): String? =
        if (SharedQueue.draftNoticeReady(state)) SharedQueue.draftNotice(state.intoDraft) else null

    fun line(state: TypingState): String? {
        state.lastError?.takeIf { it.isNotBlank() }?.let { return "Not sent — $it" }
        // ⚠ BEFORE THE COUNT, because a duplicate has none. The daemon already
        // holds this text (appd 3.5.1) so nothing was queued for this press, and
        // `queued <= 0 -> null` is precisely the silence this object exists to
        // stop. Sentence from :core so the two clients cannot drift on it.
        if (state.blockedBy == SharedQueue.DUPLICATE_REASON) return SharedQueue.DUPLICATE
        if (state.queued <= 0) return null
        val waiting = if (state.queued == 1) "1 waiting" else "${state.queued} waiting"
        return when (state.blockedBy) {
            // A question in the pane blocks the queue as surely as a turn does,
            // and it is the one the reader can DO something about.
            // `trust`: whether to trust a folder, which is one of them.
            "modal", "trust" -> "Queued · ${SharedQueue.openView(state.view)?.let { "$it in the pane" } ?: "waiting on a question in the pane"} ($waiting)"
            // A just-created session whose Claude has not drawn its composer yet
            // (appd 3.0.7). Clears itself in about two seconds; a turn has not begun.
            "starting" -> "Queued · waiting for Claude to start ($waiting)"
            // A question waiting on the screen holds a human send too (appd 3.4.0).
            "attention" -> "Queued · waiting on a question in the pane ($waiting)"
            // Unsent text in the live view holds a send too (appd 3.5.0): it is the reader's own draft.
            "draft" -> "Queued · unsent text in the live view ($waiting)"
            else -> "Queued · will send when Claude finishes its turn ($waiting)"
        }
    }
}

/** How often an open session view re-reads its background agents' waiting requests. */
private const val AGENT_REQUEST_POLL_MS = 5_000L
