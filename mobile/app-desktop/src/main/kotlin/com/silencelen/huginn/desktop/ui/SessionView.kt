package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.desktop.ui.common.forText
import com.silencelen.huginn.ui.ContextCardOver
import com.silencelen.huginn.desktop.ui.common.conversationColumn
import com.silencelen.huginn.desktop.ui.common.HeaderLine
import com.silencelen.huginn.desktop.ui.common.LocalConversation
import com.silencelen.huginn.desktop.ui.common.HeaderName
import com.silencelen.huginn.desktop.ui.common.HeaderPicker
import com.silencelen.huginn.desktop.ui.common.HeaderPiece
import com.silencelen.huginn.desktop.ui.common.HEADER_NAME
import com.silencelen.huginn.ui.FastOnDialog
import com.silencelen.huginn.ui.LinkWords
import com.silencelen.huginn.ui.WithCause
import com.silencelen.huginn.ui.fastPending
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.OpenedRows
import com.silencelen.huginn.ui.LocalOpenedRows
import androidx.compose.ui.semantics.Role
import com.silencelen.huginn.ui.OpenCards
import com.silencelen.huginn.ui.LocalOpenCards
import com.silencelen.huginn.ui.LocalPlanOnCard
import com.silencelen.huginn.ui.ShellMode
import com.silencelen.huginn.ui.keepsReading
import com.silencelen.huginn.ui.system.ShellModeHint
import com.silencelen.huginn.ui.system.shellFieldColors
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.RoundedCornerShape
import com.silencelen.huginn.ui.system.Scale
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import com.silencelen.huginn.ui.system.Button
import com.silencelen.huginn.ui.system.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import com.silencelen.huginn.ui.theme.DarkGround
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.ui.system.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.rememberCoroutineScope
import com.silencelen.huginn.data.DraftBook
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.QuickActions
import com.silencelen.huginn.desktop.Composer
import com.silencelen.huginn.desktop.Desk
import com.silencelen.huginn.desktop.SendQueue
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.SessionController
import com.silencelen.huginn.desktop.SessionTab
import com.silencelen.huginn.desktop.face
import com.silencelen.huginn.desktop.attach.AttachButton
import com.silencelen.huginn.desktop.attach.AttachFilePicker
import com.silencelen.huginn.desktop.attach.AttachStatus
import com.silencelen.huginn.desktop.attach.AwtTransfer
import com.silencelen.huginn.desktop.attach.chip
import com.silencelen.huginn.desktop.attach.appendDropped
import com.silencelen.huginn.desktop.attach.attachmentDropTarget
import com.silencelen.huginn.ui.AttachChipRow
import com.silencelen.huginn.ui.PANE_SEPARATOR
import com.silencelen.huginn.ui.composeMessage
import com.silencelen.huginn.desktop.ui.common.CardsOverComposer
import com.silencelen.huginn.desktop.ui.common.ComposerFrame
import com.silencelen.huginn.desktop.ui.common.DeskType
import com.silencelen.huginn.desktop.ui.common.PaneScrollbar
import com.silencelen.huginn.desktop.ui.common.SelectionVerbs
import com.silencelen.huginn.desktop.ui.common.TranscriptColumn
import com.silencelen.huginn.desktop.ui.common.WithTranscriptSelectionMenu
import com.silencelen.huginn.desktop.ui.common.rememberSelectionVerbs
import com.silencelen.huginn.desktop.ui.common.Space
import com.silencelen.huginn.desktop.ui.common.Tip
import com.silencelen.huginn.desktop.ui.session.ControlAction
import com.silencelen.huginn.desktop.ui.session.STATUS_BAR_HEIGHT
import com.silencelen.huginn.desktop.ui.session.StatusBar
import com.silencelen.huginn.desktop.ui.session.StatusLine
import com.silencelen.huginn.desktop.ui.session.rememberStatusLine
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import com.silencelen.huginn.desktop.ui.session.rememberModels
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import com.silencelen.huginn.data.ModelChoice
import com.silencelen.huginn.data.SessionHeadroom
import com.silencelen.huginn.data.SentTo
import com.silencelen.huginn.data.StatusHeadroom
import com.silencelen.huginn.ui.AutoResumeChip
import com.silencelen.huginn.ui.CompactingChip
import com.silencelen.huginn.ui.fastQueuedWords
import com.silencelen.huginn.ui.SessionNeeds
import com.silencelen.huginn.ui.SessionStateMark
import com.silencelen.huginn.ui.StreamPicker
import com.silencelen.huginn.ui.StreamPickerRow
import com.silencelen.huginn.ui.statusHeadroomOf
import com.silencelen.huginn.ui.OverviewDensity
import com.silencelen.huginn.desktop.ui.common.RestartWords
import com.silencelen.huginn.ui.SessionOverviewView
import com.silencelen.huginn.data.FastMode
import com.silencelen.huginn.ui.ContextCardFacts
import com.silencelen.huginn.ui.ContextCardPresentation
import com.silencelen.huginn.ui.ContextFormat
import com.silencelen.huginn.ui.ContextMeter
import com.silencelen.huginn.ui.ContextMeterCard
import com.silencelen.huginn.ui.ContextSource
import com.silencelen.huginn.ui.FastChip
import com.silencelen.huginn.ui.QuestionLinkBar
import com.silencelen.huginn.ui.BoxText
import com.silencelen.huginn.ui.HistoryWalk
import com.silencelen.huginn.ui.exitRecallIfDiverged
import com.silencelen.huginn.ui.handleHistoryKey
import androidx.compose.runtime.CompositionLocalProvider
import com.silencelen.huginn.ui.LocalImageSession
import com.silencelen.huginn.ui.EdgeFadeRow
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.FollowNewest
import com.silencelen.huginn.ui.ConversationRuler
import com.silencelen.huginn.ui.RULER_DESK_WIDTH
import com.silencelen.huginn.ui.RulerMarks
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.silencelen.huginn.ui.EarlierHistory
import com.silencelen.huginn.ui.EarlierLoad
import com.silencelen.huginn.ui.EarlierLoadingLine
import com.silencelen.huginn.ui.earlierLead
import com.silencelen.huginn.ui.earlierRetryRow
import com.silencelen.huginn.ui.laterRetryRow
import com.silencelen.huginn.ui.LaterLoadingLine
import com.silencelen.huginn.ui.JumpMissedLine
import com.silencelen.huginn.ui.ModelLabels
import com.silencelen.huginn.ui.BackToBottomPill
import com.silencelen.huginn.ui.onScrollInput
import com.silencelen.huginn.ui.rememberReading
import com.silencelen.huginn.ui.PromptGate
import com.silencelen.huginn.ui.PromptPlacement
import com.silencelen.huginn.ui.PromptSurface
import com.silencelen.huginn.ui.TabAttentionDot
import com.silencelen.huginn.ui.asMultiPartSteer
import com.silencelen.huginn.ui.ScratchpadRefBadge
import com.silencelen.huginn.ui.ScratchpadRules
import com.silencelen.huginn.ui.SkiaCellPainter
import com.silencelen.huginn.ui.Suggest
import com.silencelen.huginn.ui.SuggestionChips
import com.silencelen.huginn.ui.SuggestionCue
import com.silencelen.huginn.ui.TerminalCanvas
import com.silencelen.huginn.ui.TerminalGrid
import com.silencelen.huginn.ui.TranscriptGroups
import com.silencelen.huginn.ui.LocalQueuedMessages
import com.silencelen.huginn.ui.QueuedEditNotes
import com.silencelen.huginn.ui.QueuedEdits
import com.silencelen.huginn.ui.rememberPolledQueue
import com.silencelen.huginn.ui.rememberQueuedMessages
import com.silencelen.huginn.ui.TranscriptRowItem
import com.silencelen.huginn.ui.cardOpenedSince
import com.silencelen.huginn.ui.scrollToNewest
import com.silencelen.huginn.ui.tailRevision
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import com.silencelen.huginn.desktop.TerminalLaunch
import com.silencelen.huginn.desktop.ui.common.HuginnMenuItem
import com.silencelen.huginn.desktop.ui.common.RowMenu
import com.silencelen.huginn.desktop.ui.common.toHouseMenuItem
import androidx.compose.material3.ButtonDefaults
import com.silencelen.huginn.ui.system.focusMark
import com.silencelen.huginn.desktop.KeyboardWish
import androidx.compose.runtime.SideEffect

/**
 * One open session: the conversation Claude is having, and the pane it is having
 * it in.
 *
 * Two tabs over ONE controller rather than two screens, because the expensive
 * state is shared — the transcript tail, the pane poll and the size lease all
 * belong to the session, not to whichever face of it is showing. Flipping tabs
 * therefore costs nothing and, critically, does not churn the tmux size lease.
 */
@Composable
fun SessionView(
    store: AppStore,
    name: String,
    onRestart: ((com.silencelen.huginn.data.Session) -> Unit)? = null,
    /**
     * Builds this view's controller; null builds the real one over [store]'s client.
     * A test's seam: a controller over a mock daemon opens the session through its
     * real phases (SessionOpenShiftTest).
     */
    newController: (() -> SessionController)? = null,
    /** What a right-click on this session's row offers ([sessionMenu]), for the menu over the conversation. */
    menu: (() -> List<androidx.compose.foundation.ContextMenuItem>)? = null,
) {
    val controller = remember(name) {
        newController?.invoke() ?: SessionController(
            store.client, name, store.presence, store.paneLease, store.metaSaver, store.scope,
            questionDraftBook = store.questionDrafts,
            mapShelf = store.mapShelf,
            queued = store.queuedDrafts,
            // This session's row says whether its Claude is up, which is what
            // tells "no transcript yet" from "a plain shell" (TranscriptRetry).
            sessions = store.sessions,
            saysAway = store::noteAction,
        )
    }
    val draftKey = DraftBook.sessionKey(name)
    DisposableEffect(name) {
        controller.start()
        // Disposal is one of the four ways the lease ends. The release itself is
        // launched on the APP scope inside close(), not on this composition's —
        // a coroutine started here would be cancelled before it reached the wire.
        onDispose {
            controller.close()
            // Leaving is exactly when a debounced draft write is still in the air
            // and this composition's scope is being cancelled. The book belongs to
            // the app for that reason; this is the call that lands it.
            store.drafts.flush()
        }
    }

    val tab by controller.tab.collectAsState()
    val page by controller.page.collectAsState()
    // ⚠ The map behind the other tabs waits for this (12-05): the frame after the
    // conversation's first answer, a page or the sentence in its place, was
    // drawn. Said for later pages too; the controller counts only the first.
    val firstError by controller.transcriptError.collectAsState()
    LaunchedEffect(page, firstError) {
        if (page != null || firstError != null) {
            androidx.compose.runtime.withFrameNanos { }
            controller.conversationDrawn()
        }
    }
    val screen by controller.screen.collectAsState()
    val fastAsked by store.fastAsked.collectAsState()
    val gone by controller.gone.collectAsState()
    val sessions by store.sessions.collectAsState()
    // ⚠ READ BEFORE THE `gone` EFFECT, which needs the title this row carries: by
    // the time that effect runs the row is on its way out of the list, and the
    // snapshot the composition already has is the last honest copy of it.
    val row = sessions.firstOrNull { it.name == name }
    val which = whichSession(name, row?.createdAt ?: 0)
    // Which one it is, also once the list has it under another name or not at all.
    val whom = remember(name) { arrayOfNulls<SentTo>(1) }
    if (row != null) SideEffect { whom[0] = SentTo.of(name, sessions) }

    // The session ended under the viewer. Nothing here can be true any more, so
    // leave rather than showing a pane that no longer exists. Its draft is on the
    // card that says so (AppStore.noteSessionEnded).
    LaunchedEffect(gone) {
        if (gone && !store.goesOn(name, whom[0])) {
            // ⚠ SAID, NOT JUST CLOSED. `openSession(null)` alone dropped the pane
            // to the generic "No session open" state on top of a transcript
            // somebody was reading, with nothing to say what had happened — and a
            // wrapped-up session is not archived, so the conversation was then
            // unreachable from the UI. The title goes with it because the name is
            // a tmux handle and the title is what the reader was reading.
            store.noteSessionEnded(name, page?.title ?: row?.title, store.queuedDrafts.waiting(name))
        }
    }

    val hostHeadroom by store.headroom.collectAsState()

    // The state mark counts down to a reset, and this header can sit open all
    // day. Thirty seconds, because its finest unit is a minute.
    var headerNowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(name) {
        while (true) {
            headerNowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(30_000)
        }
    }

    // WORKING, from the hook state rather than from anything on the screen. The
    // TRANSCRIPT first and the sessions list only as a fallback: the list is polled
    // by the shell and the transcript by this view, so the transcript is the live
    // source in exactly the case the list has gone stale. On the phone a frozen
    // answer here drove the wrong composer control — a Stop button on a finished
    // session — and mis-timed the suggestions.
    val working = (page?.state ?: row?.state) == "running"
    // ⚠ NOT ONLY AFTER A SEND FROM THIS VIEW. A message that a question holds up was on nobody's screen once the session had been closed
    // and opened again, or where another device had sent it.
    val heldThere = (row?.pendingSends ?: 0) > 0
    // And once in any case: one the server is not sure of counts nowhere.
    LaunchedEffect(controller, heldThere) { controller.watchHeld() }

    // THE COMPOSER'S TEXT COMES FROM THE APP'S DRAFT BOOK, not from a `remember`.
    //
    // It used to be `remember(name) { mutableStateOf("") }`, and that was the
    // owner's "drafts get deleted between session or chat navigations": a
    // composition-local value is discarded the moment this view leaves the
    // composition — which is every switch to another session, and every click on
    // Chats, Status or Settings. It never reached disk either, so the phone's
    // session drafts and this client's were not the same drafts at all despite
    // [DraftBook.sessionKey] existing in :core precisely to make them one.
    //
    // Three surfaces still share the value, which is why it is read here rather
    // than inside the composer: the composer types it, a suggestion chip fills it,
    // and the interrupt control appears only while it is empty.
    // The host's quick-action wording, and the verbs bound to THIS session's
    // composer. Null wording is the 3.0.x probe: the menu narrows to Quote.
    val status by store.status.collectAsState()
    val quickActions = status?.quickActions
    // Mode NULL, not the session's `liveMode`: that is a Claude Code permission
    // mode ("plan", "acceptEdits") and a chat's mode is a different vocabulary —
    // handing one to the other creates a chat the daemon refuses. A session has no
    // chat mode, so "Ask in new chat" from one opens the default.
    val selectionVerbs = rememberSelectionVerbs(store, draftKey, null, quickActions)

    val draftMap by store.drafts.drafts.collectAsState()
    val draft = draftMap[draftKey].orEmpty()
    val setDraft: (String) -> Unit = { store.drafts.set(draftKey, it) }
    val historyMap by store.sentHistory.entries.collectAsState()
    val history = historyMap[draftKey].orEmpty()
    val viewScope = rememberCoroutineScope()

    val pads by store.pads.collectAsState()
    val padsAvailable by store.padsAvailable.collectAsState()
    val padPanel by store.padPanel.collectAsState()
    val padRefs by store.padRefs.collectAsState()
    val wrapUpNotices by store.wrapUpNotices.collectAsState()
    val padRefKey = ScratchpadRules.sessionRefKey(name)

    // Which session's folder the host may search when an answer names an image by
    // a relative path (appd 3.3.0 `?session=`). Around the whole view: the transcript
    // and the chat partial both draw through MarkdownText.
    CompositionLocalProvider(LocalImageSession provides name, LocalConversation provides (name to which)) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
    // A panel that leaves no pane worth reading beside it is not a panel. The
    // Screen tab measures the column it sits in into real tmux rows and columns,
    // which is the other half of the reason this has a floor at all.
    val panelFits = maxWidth >= PANEL_MIN_WINDOW_DP.dp
    val showPanel = padPanel && panelFits && padsAvailable == true
    Row(Modifier.fillMaxSize()) {
    Column(Modifier.weight(1f).fillMaxHeight()) {
        SessionHeader(
            title = page?.title ?: row?.title ?: name,
            name = name,
            // The pane reports the CURRENT model and mode; the transcript only
            // knows what the last completed turn used, so a just-issued /model
            // change would otherwise leave the mark showing the old value. Both of
            // these carry a version; neither is a bare family name.
            model = screen?.liveModel ?: page?.modelDisplay ?: page?.model ?: row?.liveModel,
            effort = page?.effort,
            mode = screen?.liveMode ?: page?.permissionMode ?: row?.permissionMode,
            state = row?.state,
            needs = row?.needs,
            branch = page?.gitBranch,
            // Live pane first (it moves every poll); the list row is the fallback
            // for the instant before the first screen arrives.
            contextPercent = screen?.contextPercent ?: row?.contextPercent,
            // The status line's readings (appd 3.14.0), for the card behind the
            // meter; each null on an older daemon, where the percent above is all
            // there is.
            contextFacts = ContextCardFacts(
                usage = screen?.context ?: row?.context,
                contextPercent = screen?.contextPercent ?: row?.contextPercent,
                model = screen?.model ?: row?.model ?: screen?.liveModel ?: page?.modelDisplay,
                effort = screen?.effort ?: row?.effort ?: page?.effort,
                fast = screen?.fast ?: row?.fast,
            ),
            contextSource = remember(name) {
                ContextSource(
                    load = { store.client.sessionContext(name) },
                    refresh = { store.client.refreshSessionContext(name) },
                )
            },
            fast = screen?.fast ?: row?.fast,
            // Queued, like /compact: the daemon types /fast at the next turn
            // boundary, and a 409 says why it cannot — which is the message.
            onFast = { on ->
                viewScope.launch {
                    runCatching { store.client.setSessionFast(name, on) }
                        .onSuccess { q ->
                            if (q.queued) {
                                store.askFast(name, on)
                                store.noteAction(fastQueuedWords(on))
                            } else store.noteAction(ContextFormat.refreshNote(q))
                        }
                        .onFailure { store.noteError(it) }
                }
            },
            fastAsked = fastAsked[name],
            onFastSettled = { store.settleFast(name) },
            compacting = screen?.compacting ?: row?.compacting ?: false,
            leased = controller.leasedHere && screen?.sizeLeased == true,
            cols = screen?.width,
            rows = screen?.height,
            models = rememberModels(store.client, name),
            headroom = row?.headroom,
            hostHeadroom = statusHeadroomOf(hostHeadroom),
            // The STALL RECORD, from the host's own headroom read. The list row
            // says only that the session is stalled; this is where the clock
            // Claude Code printed and the daemon's reason for not resuming live.
            stall = hostHeadroom?.sessions?.firstOrNull { it.name == name }?.stall,
            nowMs = headerNowMs,
            // Slash commands go in as a submitted line, exactly as typed by hand.
            onCommand = { controller.sendLine(it) },
            onCycleMode = { controller.sendKeys(listOf("BTab")) },
            // Optimism has no place here: the value shown is the list row's, and
            // the list is re-read by the shell's poll. A local flip would show the
            // new state for five seconds whether or not the host accepted it.
            onAutoResume = { want ->
                viewScope.launch {
                    runCatching { store.client.setSessionAutoResume(name, want) }
                        .onSuccess { store.refreshSessions() }
                        .onFailure { store.noteError(it) }
                }
            },
            onTerminalFailed = { store.noteAction(it) },
            menu = menu,
        )
        val paneClipboard = LocalClipboardManager.current
        val paneCopy: (String) -> Unit = remember(paneClipboard) {
            { t -> paneClipboard.setText(AnnotatedString(t)) }
        }
        // Resolved BEFORE the strip because the strip needs it: the Screen tab
        // carries a dot while a question is waiting elsewhere, which is the other
        // half of the link bar below. A bar can scroll out of view; a tab cannot.
        //
        // A pane-only MULTI-question prompt (no fused sidecar) counts as a
        // question but is never tap-answerable — a single digit there answers
        // question 1 AND confirms question 2's default — so it is re-presented as
        // the steer, exactly like a genuine degraded ask.
        val rawPrompt = screen?.prompt
        val prompt = rawPrompt?.takeUnless { PromptGate.paneOnlyMultiQuestion(it) }
        val ask = screen?.ask ?: rawPrompt?.takeIf { PromptGate.paneOnlyMultiQuestion(it) }?.asMultiPartSteer()
        val planPending = screen?.planPending
        // The registry's bound request, when there is one: the compact card's
        // question. Null keeps the link bar (an older daemon, a dialog with no
        // hook behind it, `fallback: "screen"`).
        val cardQuestion = PromptGate.cardQuestion(screen?.questions.orEmpty())
        val questionEnd = controller.questionEnds.collectAsState().value.end
        val hasQuestion = PromptGate.hasQuestion(prompt, ask, planPending, screen?.questions.orEmpty())
        // ⚠ THE HISTORY LOADING LINE LIVES IN THE HEADER (E20, 2026-12-04):
        // "we should have the loading bar live inside the top predefined header, so
        // whether its there or not it doesnt effect the chat." It is drawn over the
        // header's own bottom edge (the tabs' last pixel and the hairline under
        // them), so the header is the same height with it or without it; over the
        // list it covered the rows the reader had just opened onto. The Conversation
        // face's load only: the stream on screen, the session's or a picked agent's.
        val shownStream by controller.selectedStream.collectAsState()
        val mainHistoryLoad by controller.historyLoad.collectAsState()
        val agentHistoryLoad by controller.agentHistoryLoad.collectAsState()
        val historyLoad = when {
            tab != SessionTab.CONVERSATION -> EarlierLoad.IDLE
            shownStream != null -> agentHistoryLoad
            else -> mainHistoryLoad
        }
        Box(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
        TabStrip(
            tab,
            { controller.openTab(it) },
            screenDot = PromptGate.screenTabDot(hasQuestion, tab.face, bound = cardQuestion != null),
        ) {
            // Only on the Screen tab, and only when the pane holds something. The
            // conversation has its own selection and needs none of this.
            if (tab == SessionTab.SCREEN && com.silencelen.huginn.ui.hasCopyableText(screen)) {
                val paneLinks = com.silencelen.huginn.ui.linksOn(screen)
                when {
                    paneLinks.size == 1 ->
                        TextButton(onClick = { paneCopy(paneLinks[0]) }) { Text("Copy link") }
                    paneLinks.size > 1 ->
                        TextButton(onClick = { paneCopy(paneLinks.joinToString("\n")) }) {
                            Text("Copy ${paneLinks.size} links")
                        }
                }
                TextButton(onClick = { paneCopy(com.silencelen.huginn.ui.screenText(screen)) }) { Text("Copy screen") }
            }
            // The panel toggle lives HERE for the same reason the copy buttons do:
            // this row is above the weighted box the Screen tab measures into tmux
            // rows, and anything drawn inside that box resizes somebody's terminal.
            if (padsAvailable == true && panelFits) {
                TextButton(onClick = { store.togglePadPanel() }) {
                    Text(if (padPanel) "Hide pages" else "Pages")
                }
            }
        }
        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
        }
        EarlierLoadingLine(historyLoad, Alignment.BottomCenter)
        }

        // Weight on a plain Box, never on the scrolling container itself: handing
        // it straight to a SelectionContainer let the scroll area take the whole
        // remaining height and the composer was laid out past the bottom edge and
        // clipped away — a session with no way to type into it, and nothing logged.
        //
        // The status line's state is remembered here, on every tab (see
        // rememberStatusLine); the line itself is drawn by the Conversation tab, OVER
        // its list's bottom edge, and takes no height from this column at all.
        val statusLine = rememberStatusLine(page = page, screen = screen, working = working, name = name)
        // What somebody has opened by hand stays open while this session is, whatever they look at meanwhile: another tab, or an agent's stream.
        // The subagent cards are held by their events (`:ui` OpenCards), so one that merges with a page landing above, or loses its first
        // events, stays open under the reader.
        val openedRows = remember(name) { OpenedRows() }
        val openCards = rememberSaveable(name, saver = OpenCards.Saver) { OpenCards() }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                SessionTab.CONVERSATION -> ConversationTab(controller, store, selectionVerbs, quickActions, statusLine, openedRows, openCards)
                SessionTab.SCREEN -> DarkGround { Surface(color = MaterialTheme.colorScheme.background) { ScreenTab(controller) } }
                SessionTab.OVERVIEW -> OverviewTab(controller, store, row, onRestart)
            }
        }

        // Somebody wants to see what it asks. The Screen tab shows that itself.
        val wanted by store.questionWanted.collectAsState()
        LaunchedEffect(wanted, controller) {
            if (wanted == name) { if (tab != SessionTab.SCREEN) controller.openTab(SessionTab.CONVERSATION); store.questionShown(name) }
        }

        // THE CONVERSATION TAB'S OWN SURFACES, and deliberately not drawn on the
        // Screen tab even though the phone's equivalents are one-tab only for
        // reasons of thumb reach. Here it is arithmetic: everything below the
        // weighted Box takes height from it, the Screen tab MEASURES that box into
        // rows and columns, and reporting a new geometry resizes the owner's real
        // tmux window. A work strip that appeared and vanished every turn would walk
        // their pane through two shapes a turn. The pane also already shows its own
        // status lines, which is most of what the strip says.
        //
        // The suggestions are CALLED on either tab and draw nothing on the Screen
        // tab, rather than being composed conditionally: their state is what makes
        // them work (which turn was already asked about), and taking them out of the
        // composition throws it away. The status line's state is kept the same way,
        // above the weighted Box, and the line is laid over the conversation.
        val onConversation = tab == SessionTab.CONVERSATION

        // Suggested next messages, at the turn boundary only. Asked for when the
        // transcript grows while nothing is running; a live prompt outranks them,
        // typing dismisses them, and picking one FILLS the composer.
        val cue = remember(name) {
            SuggestionCue(viewScope) { store.client.sessionSuggestions(name).suggestions }
        }
        DisposableEffect(name) { onDispose { cue.clear() } }
        val suggestions by cue.suggestions.collectAsState()
        LaunchedEffect(page?.nextOffset, working) { cue.onTurnBoundary(page?.nextOffset, working) }
        if (onConversation && screen?.prompt == null && cardQuestion == null && Suggest.visible(suggestions, working, draft)) {
            // ⚠ NO TOUCH MARGIN ON A POINTER'S SCREEN (2026-12-06). Each 32 dp chip sat in
            // a 48 dp touch target, which drew 8 dp of nothing above the chips: the
            // bottom of the blank band between the conversation and them. A mouse
            // needs no margin round a chip it can see.
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                SuggestionChips(suggestions, onPick = setDraft, Modifier.conversationColumn(RULER_DESK_WIDTH), ends = 0.dp)
            }
        }
        // A SIDE QUESTION (`/btw`) open on the pane, on the Conversation face only:
        // Claude Code shows it in an overlay and nowhere else, and the Screen face
        // IS that overlay. The card goes when the overlay does (appd's `side`).
        if (onConversation) {
            com.silencelen.huginn.ui.SideQuestionCard(
                side = screen?.side,
                onDismiss = { id -> controller.dismissSide(id) },
                onOpenScreen = { controller.openTab(SessionTab.SCREEN) },
                modifier = Modifier.conversationColumn(RULER_DESK_WIDTH).padding(vertical = 4.dp),
                key = name,
            )
        }

        // THE QUESTION IS A LINE NOW, not a card. (Owner decision 23, 2026-09-15.)
        //
        // What was here: the full answerable card, below the tab body, on every
        // face but the Screen. It worked, and it cost too much — 290-330dp for a
        // five-option question (uncapped `CardShell`, five full-width
        // `AnswerButton`s, the "Type something" button), which at a 768x1024
        // window left about 250dp of transcript. And it only ever handled SOME
        // prompt types; the pane handles all of them. So the card's job splits:
        // the bar says a question is waiting, the Screen tab answers it.
        //
        // NOT ON THE SCREEN FACE, unchanged and for the original reason: there the
        // tab switch has already happened and the terminal below IS the dialog,
        // drawn by Claude Code itself. A steer drawn over its own destination was
        // the bug [PromptGate] was written for.
        //
        // WHAT DID NOT CHANGE: the answer path. `controller.answer`,
        // `answerDegraded` and `answerMulti` still call the daemon's `/answer`
        // route from the Screen tab's own controls, and the phone's lock-screen
        // notification buttons are untouched. This is where a question is
        // PRESENTED, not how it is answered.
        //
        // AND THE CARD IS BACK, FOR A BOUND REQUEST (2026-10-23, decision 23
        // re-opened): Claude Code 2.1.306 answers a parked request whole through
        // its own hook, so the compact card can finish every shape the daemon's
        // registry binds. The link bar stays for everything it does not.
        // A BACKGROUND AGENT's waiting requests (appd 3.20). They have no dialog
        // on the pane, so no tab can answer them but this: drawn on every face,
        // above the question card, and never a reason to hold a send.
        val agentRequests by controller.agentRequests.collectAsState()
        // ⚠ ONE STACK FOR EVERY CARD ABOVE THE COMPOSER, 0.7 OF WHAT IS LEFT
        // (2026-12-04). Each card was its own child of this column, measured
        // before the composer: a long request took the height first, a second
        // one or the question card under it got the rest, and at a short window
        // the composer was squeezed to nothing. PinnedCards hands each card the
        // stack's whole room (a tall one scrolls inside it) and scrolls the stack
        // when they are taller together.
        //
        // ⚠ AND THE COMPOSER IS MEASURED BEFORE THEM (2026-12-05). Measured after
        // the stack, the composer was handed the 0.3 it left, and its field's cap
        // (0.4 of that) fell to one line at a short window, so a draft past it
        // stayed the same size. [CardsOverComposer] measures the composer first,
        // with the height it has when no card shows; the stack takes 0.7 of what
        // is left under it.
        CardsOverComposer(cards = {
        // The tag is for tests; a Box hands the stack the very height it is handed.
        Box(Modifier.testTag("session.cards")) {
        com.silencelen.huginn.ui.PinnedCards(share = 0.7f) {
        if (agentRequests.isNotEmpty()) {
            val agentNotes by controller.agentRequestNotes.collectAsState()
            val agentAnswering by controller.agentRequestAnswering.collectAsState()
            val agentNow = com.silencelen.huginn.ui.rememberCardClock(agentRequests)
            agentRequests.forEach { r ->
                com.silencelen.huginn.ui.AgentRequestCard(
                    request = r,
                    answering = r.id in agentAnswering,
                    note = agentNotes[r.id],
                    nowMs = agentNow,
                    modifier = Modifier.conversationColumn(RULER_DESK_WIDTH).padding(vertical = 4.dp),
                    onAnswer = { allow -> controller.answerAgentRequest(r, allow) },
                )
            }
        }
        val over = questionEnd?.takeIf { onConversation }
        over?.let { Box(Modifier.conversationColumn(RULER_DESK_WIDTH).padding(vertical = 6.dp)) { com.silencelen.huginn.ui.QuestionEndCard(it) { controller.closeQuestionEnd() } } }
        // Another question can stand beside it, one that waited behind it or that only the terminal has; the card of the one that is over cannot.
        if (PromptGate.visible(hasQuestion = hasQuestion, face = tab.face) && (over == null || cardQuestion?.cardKey != over.key)) {
            val placement = PromptPlacement.of(tab.face, PromptSurface.SESSION, bound = cardQuestion != null)
            BoxWithConstraints(Modifier.conversationColumn(RULER_DESK_WIDTH).padding(vertical = 6.dp)) {
                if (placement == PromptPlacement.INLINE_COMPACT && cardQuestion != null) {
                    val answering by controller.answering.collectAsState()
                    val answerNote by controller.answerNote.collectAsState()
                    val questionDrafts by controller.questionDrafts.collectAsState()
                    com.silencelen.huginn.ui.QuestionCard(
                        question = cardQuestion,
                        answering = answering,
                        note = answerNote,
                        // A tall question scrolls inside the card instead of
                        // stranding its answer buttons below the fold. The stack
                        // around it already took 0.7: the card may fill its slot.
                        maxHeight = if (constraints.hasBoundedHeight) this@BoxWithConstraints.maxHeight
                        else androidx.compose.ui.unit.Dp.Unspecified,
                        // Hoisted like the phone's, so a half answer survives a tab flip.
                        draft = questionDrafts[cardQuestion.cardKey] ?: com.silencelen.huginn.ui.QuestionDraft.of(cardQuestion),
                        onDraft = { controller.setQuestionDraft(cardQuestion.cardKey, it) },
                        onAnswer = { body -> controller.answerQuestion(cardQuestion, body) },
                        nowMs = com.silencelen.huginn.ui.rememberCardClock(cardQuestion.cardKey),
                        planOpen = true,
                        wholePlan = controller::wholePlan,
                        onOpenScreen = { controller.openTab(SessionTab.SCREEN) },
                    )
                } else {
                    QuestionLinkBar(
                        // A plan approval carries no question text of its own, and the
                        // bar's own sentence is the whole fact for it. BLANK, not null:
                        // null means nothing is pending at all.
                        question = prompt?.question ?: ask?.question ?: "",
                        onOpenScreen = { controller.openTab(SessionTab.SCREEN) },
                        placement = placement,
                    )
                }
            }
        }
        }
        }
        }) {
        // ⚠ ITS OWN BOX: Ctrl Z, a message fetched back and the caret are of what somebody wrote here, and took the draft of the next one away.
        key(draftKey) {
        // What is sent from here goes on without this view, see [com.silencelen.huginn.desktop.UnderWay].
        val desk = remember {
            store.underWay.desk(draftKey, row?.createdAt?.takeIf { it > 0 }) { ended ->
                Desk(name, draftKey, store.client, viewScope.coroutineContext, says = store::noteAction, ended = ended, toDraft = { key, puts -> store.drafts.set(key, puts(store.drafts[key])) }, lost = store::saysEnded)
            }
        }
        // The next one can have its name while this view is open.
        SideEffect { row?.createdAt?.takeIf { it > 0 }?.let { desk.since = it } }
        Composer(
            controller = controller,
            desk = desk,
            draft = draft,
            onDraft = setDraft,
            // Separate from `onDraft("")` on purpose: emptying the box is a
            // keystroke and is DEBOUNCED, so a send that only did that would leave
            // a timer in the air carrying the text just sent — and it would land
            // afterwards and put the message back in the composer as a draft. That
            // is a bug the Electron client actually shipped.
            onSent = { store.drafts.clear(draftKey) },
            onBack = store::cameBack,
            meant = { SentTo.of(name, store.sessions.value) },
            wish = store.keyboard,
            wishKey = draftKey,
            history = history,
            onRecord = { store.sentHistory.record(draftKey, it) },
            working = working,
            // By the way of the menus: this button is there while it works, and a question may have come up since the last look.
            onInterrupt = {
                controller.paneChanges()
                val since = row?.createdAt?.takeIf { it > 0 }
                fun act(does: suspend () -> Unit) { store.scope.launch { runCatching { does() }.onFailure { store.noteError(it) } } }
                store.interrupts(name, since, ::act, seen = hasQuestion) {
                    store.asking.confirming = ConfirmTarget.InterruptAsking(name, since?.let { mapOf(name to it) }.orEmpty())
                }
            },
            pads = if (padsAvailable == true) pads else emptyList(),
            padRefId = padRefs[padRefKey],
            onPadRef = { store.setPadRef(padRefKey, it); store.keyboard.asks(draftKey) },
            onSent2 = { store.setPadRef(padRefKey, null) },
            onPadRefRestore = { id ->
                if (store.padRefs.value[padRefKey] == null) store.setPadRef(padRefKey, id)
            },
            wrapUpNotice = wrapUpNotices[name],
            onDismissWrapUpNotice = { store.dismissWrapUpNotice(name) },
        )
        }
        }
    }
    if (showPanel) ScratchpadSidePanel(store, PadTarget.Session(name))
    }
    }
    }
}

// ------------------------------------------------------------------- chrome

/**
 * What this session IS, and — for the three facts that can be changed — the way
 * to change them.
 *
 * The model, effort and mode marks are the controls. Displaying a value beside a
 * separate control that sets it is the same verb twice, and a second bar of chips
 * under the header would also cost height, which on the Screen tab is measured
 * into rows and pushed to a real tmux window.
 *
 * IT SURVIVES THE SQUEEZE, which is the whole reason it is measured. Opening the
 * pages panel takes 360dp out of this column with no warning, and the row this
 * replaces answered that by WRAPPING: the model picker folded onto a second line
 * and the session name ran into the context meter, because a `Text` with no bound
 * is measured before its siblings and simply takes its whole intrinsic width.
 * Nothing here is allowed to wrap. The title ellipses, and under real pressure the
 * facts that are also written down somewhere else give way — in that order.
 */
@Composable
private fun SessionHeader(
    title: String,
    name: String,
    model: String?,
    effort: String?,
    mode: String?,
    state: String?,
    /** Why it needs somebody, where that is no question: see [SessionNeeds]. */
    needs: String?,
    branch: String?,
    contextPercent: Int?,
    /** What the card behind the meter shows, and how it reads the breakdown. */
    contextFacts: ContextCardFacts = ContextCardFacts(contextPercent = contextPercent),
    contextSource: ContextSource? = null,
    /** Fast mode as the status line reports it; null hides the chip (older daemon). */
    fast: FastMode? = null,
    onFast: (Boolean) -> Unit = {},
    /** The fast state a queued toggle asked for, until the session reports it. */
    fastAsked: Boolean? = null,
    onFastSettled: () -> Unit = {},
    compacting: Boolean,
    leased: Boolean,
    cols: Int?,
    rows: Int?,
    models: List<ModelChoice>,
    /** This session's headroom cell, or null on a daemon older than 3.0.0. */
    headroom: SessionHeadroom?,
    /** Its stall record, when `/v1/headroom` has one for it. */
    stall: com.silencelen.huginn.data.HeadroomStall? = null,
    /** The host's worst window, for the percentage a laddered session moved for. */
    hostHeadroom: StatusHeadroom?,
    nowMs: Long,
    onCommand: (String) -> Unit,
    onCycleMode: () -> Unit,
    onAutoResume: (Boolean) -> Unit,
    /** "Open in terminal" did not open: one sentence for the status line. */
    onTerminalFailed: (String) -> Unit = {},
    menu: (() -> List<androidx.compose.foundation.ContextMenuItem>)? = null,
) {
    var askFast by remember(LocalConversation.current) { mutableStateOf(false) }
    var contextFromMenu by remember(name) { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (contextFromMenu && contextSource != null) Box(Modifier.align(Alignment.BottomEnd)) {
            ContextCardOver(name, contextSource, contextFacts, nowMs, onDismiss = { contextFromMenu = false })
        }
        val tight = maxWidth < HEADER_TIGHT * LocalDensity.current.fontScale
        HeaderLine(
            // In the order they stand in. What has no room goes by its rank: first what is written down somewhere else as well, then the
            // controls that are usually left where the host put them, and those can be set in the menu then.
            pieces = listOfNotNull(
                HeaderPiece("compacting", rank = 1) { CompactingChip() }.takeIf { compacting },
                // "Context window used" — the readout Claude auto-compacts against; sits
                // with the other status marks, only when the host reported a percentage.
                // Clicking it opens the card: the table behind the figure (appd 3.14.0).
                HeaderPiece("context", rank = 2, inMenu = {
                    val percent = contextFacts.usage?.let { ContextFormat.percentOf(it) } ?: contextPercent
                    HouseMenuItem("Context window: $percent% used", enabled = contextSource != null) { contextFromMenu = true }
                }) {
                    Tip("Context window used") {
                        if (contextSource != null) {
                            ContextMeterCard(
                                name = name,
                                source = contextSource,
                                facts = contextFacts,
                                nowMs = nowMs,
                                presentation = ContextCardPresentation.POPUP,
                            )
                        } else {
                            ContextMeter(contextPercent)
                        }
                    }
                }.takeIf { contextPercent != null || contextFacts.usage != null },
                // Geometry only matters while WE are holding the window to our shape —
                // saying so is the honest way to show that this window is doing something
                // to somebody else's terminal.
                HeaderPiece("fitted", rank = 10) { Muted("fitted ${cols}×${rows}") }.takeIf { leased && cols != null && rows != null },
                branch?.let { HeaderPiece("branch", rank = 9) { Muted(it) } },
                // WHAT THE LIMIT HAS DONE TO THIS SESSION, next to the control that
                // would otherwise be the only sign of it: a session laddered to opus
                // shows a model nobody here chose, and without the mark there is
                // nothing on screen to say who chose it or why.
                HeaderPiece("limit", rank = 3) { SessionStateMark(headroom, hostHeadroom, nowMs, stall = stall) },
                // And whether anything will pick it back up. Only when the host has a
                // headroom subsystem at all — a toggle for a feature that does not
                // exist would report a setting it cannot keep.
                headroom?.let { h ->
                    HeaderPiece("resume", rank = 8, inMenu = {
                        HouseMenuItem(if (h.autoResume) "Stay stopped after a limit" else "Go on after a limit") { onAutoResume(!h.autoResume) }
                    }) {
                        Tip("Whether this session goes on by itself when its limit resets") {
                            AutoResumeChip(h.autoResume, onAutoResume)
                        }
                    }
                },
                // Fast mode, beside the pickers it belongs with: a per-session fact
                // the status line reports (appd 3.14.0). Absent on an older daemon;
                // disabled with Claude Code's own reason when it says unavailable.
                fast?.let { f ->
                    HeaderPiece("fast", rank = 7, inMenu = {
                        val on = fastPending(f, fastAsked) ?: f.on
                        HouseMenuItem(
                            if (!f.available) "Fast mode is not available" else if (on) "Turn fast mode off" else "Turn fast mode on",
                            enabled = f.available,
                        ) { if (on) onFast(false) else askFast = true }
                    }) {
                        Tip(
                            if (!f.available) f.reason ?: "Fast mode is not available for this session"
                            else "Fast mode for this session",
                        ) { FastChip(f, onToggle = onFast, asked = fastAsked, onSettled = onFastSettled) }
                    }
                },
                // Permission mode has no slash command that sets it; Shift+Tab cycles it,
                // which is exactly what the key bar sends. It says what Claude may do unasked, and so it never goes: it is cut.
                HeaderPiece("mode", rank = 0, least = MODE_LEAST) {
                    ControlAction(com.silencelen.huginn.ui.ModelLabels.permissionMode(mode) ?: "Mode", onClick = onCycleMode)
                },
                // Effort is the first PICKER to go: it is the one that is usually left where the host put it.
                HeaderPicker("Effort", ModelLabels.effort(effort), ModelLabels.effortOptions()) { onCommand("/effort $it") }.piece(rank = 6),
                // SESSION site: Claude rows only — this control types /model into a live
                // pane, where a local row could never work.
                HeaderPicker(
                    "Model",
                    ModelLabels.model(model),
                    ModelLabels.options(models, ModelLabels.PickerSite.SESSION),
                    // Models the host's Claude Code predates: shown, greyed, never pickable.
                    disabled = ModelLabels.pendingRows(models),
                ) { onCommand("/model $it") }.piece(rank = 4),
            ),
            menuName = "More for this session",
            // What a right-click on its row offers. It is open already.
            verbs = menu?.invoke().orEmpty().filterNot { it.label == "Open" }.map { it.toHouseMenuItem() },
            // 4 rather than 10 of vertical padding: the pickers are chips now (PR 4),
            // and a chip already carries its own touch margin. The header is
            // measured on the Screen tab, so its height is not free.
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            // Why it needs somebody stands beside the name, and takes its part of that.
            nameMin = if (SessionNeeds.why(state, needs) != null) NAME_AND_WHY else HEADER_NAME,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (state) {
                    "running" -> StateDot(MaterialTheme.colorScheme.primary)
                    "attention" -> StateDot(LocalHuginnColors.current.stateAttention)
                }
                HeaderName(title)
                // The tmux name, and only when the title is something else — the
                // same rule the list row uses, because two identical strings side
                // by side is the header spending width to say one thing twice.
                if (!tight && name != title) {
                    // Right-click the NAME, not the title: the name is the tmux
                    // session, and the one thing this window cannot do with it is
                    // be a terminal. `TerminalLaunch` opens one through the CLI; when
                    // it cannot, the line to type lands on the clipboard instead.
                    //
                    // ⚠ A NAME THE CLI CANNOT OPEN IS NOT OFFERED AS AN OPEN
                    // (desktop breaker, 2026-10-02): `Foo`, `a.b` or a 51-character
                    // name (made outside appd) used to open a window that refused
                    // it or opened a DIFFERENT session, and the menu said nothing.
                    // The menu now names what it will do — copy the raw tmux line —
                    // and the tooltip says why.
                    val clipboard = LocalClipboardManager.current
                    val offer = remember(name) { TerminalLaunch.offer(name) }
                    RowMenu(items = {
                        when {
                            offer.opens && menu != null -> menu().filterNot { it.label == "Open" }
                            offer.opens -> listOf(HuginnMenuItem(offer.label) {
                                TerminalLaunch.open(name)?.let { why ->
                                    System.err.println("huginn: $why")
                                    clipboard.setText(AnnotatedString(TerminalLaunch.shellLine(name)))
                                    // ⚠ SAID ON SCREEN, NOT ONLY ON STDERR. An app
                                    // started from a menu has no terminal to print to,
                                    // so a failed open was a click that did nothing.
                                    onTerminalFailed(TerminalLaunch.failureNote(name, why))
                                }
                            })
                            offer.copy != null -> listOf(HuginnMenuItem(offer.label) {
                                clipboard.setText(AnnotatedString(offer.copy))
                            }) + menu?.invoke().orEmpty().filterNot { it.label == "Open" }
                            else -> menu?.invoke().orEmpty().filterNot { it.label == "Open" }
                        }
                    }) {
                        Tip(
                            if (offer.opens) (if (menu != null) "Right-click, or ⋮: all that can be done to it" else "Right-click: ${offer.label.lowercase()}")
                            else "This name cannot be opened in a terminal: ${offer.why}" +
                                (if (offer.copy != null) ". Right-click copies the command for it." else "."),
                        ) {
                            Muted(name, Modifier.padding(start = 10.dp).widthIn(max = NAME_MAX))
                        }
                    }
                }
                // On this line and none of its own: the height of this header is taken from the pane. What the title leaves is
                // the reason's. Beside a long title it has the larger part of the line where that is enough for the whole of
                // it, and else half; the tip has it whole.
                SessionNeeds.why(state, needs)?.let { why ->
                    val titleWants = rememberTextMeasurer().measure(title, MaterialTheme.typography.titleSmall, maxLines = 1).size.width
                    Tip(
                        why,
                        // Measured before the title, which is weighted and so has the rest.
                        Modifier.layout { reason, limits ->
                            val larger = limits.maxWidth * 3 / 5
                            val share = if (reason.maxIntrinsicWidth(limits.maxHeight) <= larger) larger else limits.maxWidth / 2
                            val line = reason.measure(limits.copy(minWidth = 0, maxWidth = maxOf(limits.maxWidth - titleWants, share)))
                            layout(line.width, line.height) { line.placeRelative(0, 0) }
                        },
                    ) {
                        Text(
                            why,
                            style = DeskType.rowMeta,
                            color = LocalHuginnColors.current.stateAttention,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 10.dp),
                        )
                    }
                }
            }
        }
    }
    if (askFast) FastOnDialog(onDismiss = { askFast = false }) { askFast = false; onFast(true) }
}

// THE DESKTOP'S OWN EDGE FADE IS GONE, and what replaced it is shared.
//
// `rememberEdgeFade` washed the trailing edge of the suggestion strip with the
// window BACKGROUND colour, unconditionally and on one side. Three things were
// wrong with it once the same complaint arrived from the phone (P-27/D-17):
// the ground under that strip is a half-alpha surface rather than `background`,
// so the wash was a tint; it faded a row whose chips all FIT, which is the very
// appearance it existed to prevent; and it existed on one shell, so the phone's
// identical rows had nothing. [com.silencelen.huginn.ui.EdgeFade] masks the
// content with `BlendMode.DstIn` instead — correct over any ground, on both
// edges, and only when there is something past them — and both shells' chip
// rows and key pads now draw through it.

/**
 * Under this width the tmux name goes from beside the title: it is written down elsewhere (the list row). It is where the pages panel lands a
 * maximised window. What else has no room is measured ([HeaderLine]).
 */
private val HEADER_TIGHT = 900.dp

/** So much of the permission mode is there in the narrowest pane: "Bypass", and that there is more to it. */
private val MODE_LEAST = 60.dp

/** What the title and the words beside it that say why it needs somebody are never made narrower than, together. */
private val NAME_AND_WHY = 220.dp

/** A tmux name is at most 50 characters, and none of them earn a third of the row. */
private val NAME_MAX = 150.dp

/**
 * The resting place: what this session has spent, where the pace lands, the
 * person's own notes, and the map of what it did.
 *
 * Thin by construction — the controller polls (only while this tab is selected),
 * [AppStore] owns the autosave, and the whole surface is the shared composable
 * the phone draws too.
 */
@Composable
private fun OverviewTab(
    controller: SessionController,
    store: AppStore,
    session: com.silencelen.huginn.data.Session?,
    onRestart: ((com.silencelen.huginn.data.Session) -> Unit)?,
) {
    val restartHolds by store.restartHolds.collectAsState()
    val overview by controller.overview.collectAsState()
    val graph by controller.graph.collectAsState()
    val standing by controller.mapStanding.collectAsState()
    val olderServer by controller.mapOlder.collectAsState()
    val mapLayout by controller.mapLayout.collectAsState()
    val plan by store.plan.collectAsState()
    val goals by store.metaSaver.goals.collectAsState()
    val notes by store.metaSaver.notes.collectAsState()
    val saveState by store.metaSaver.state.collectAsState()
    val saveNote by store.metaSaver.note.collectAsState()
    // Held on the controller, so leaving the tab and coming back keeps both.
    val density by controller.overviewDensity.collectAsState()
    // The countdowns are live, so the clock has to move on its own; the map's own
    // numbers are refreshed by the poll.
    var nowMs by remember { mutableStateOf(com.silencelen.huginn.data.ServerClock.app.nowMs()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = com.silencelen.huginn.data.ServerClock.app.nowMs()
            kotlinx.coroutines.delay(30_000)
        }
    }
    LaunchedEffect(Unit) { store.refreshStatus() }
    SessionOverviewView(
        overview = overview,
        graph = graph,
        plan = plan,
        nowMs = nowMs,
        goals = goals,
        notes = notes,
        saveState = saveState,
        density = density,
        onGoals = { store.metaSaver.setGoals(it) },
        onNotes = { store.metaSaver.setNotes(it) },
        onDensity = { controller.setOverviewDensity(it) },
        unavailable = if (overview == null && graph == null) standing.note else null,
        standing = standing,
        olderServer = olderServer,
        layout = mapLayout,
        session = session,
        note = saveNote,
        onDismissNote = { store.metaSaver.clearNote() },
        listState = controller.overviewList,
        unfolded = controller.overviewOpen,
        runtime = session?.runtime,
        onRestartNow = { session?.let { onRestart?.invoke(it) } },
        // The daemon's answer to the press, where the person pressed it (the Sessions list draws
        // the same hold on the row, which a project member never has).
        restartOutcome = session?.let { s -> restartHolds[s.name]?.let { RestartWords.holdTip(it.blockedBy, it.alreadyQueued) } },
    )
}

@Composable
private fun TabStrip(
    current: SessionTab,
    onSelect: (SessionTab) -> Unit,
    /** A question is waiting and this is where it gets answered. */
    screenDot: Boolean = false,
    /**
     * Actions for the tab in view. HERE and not in the tab's own content, because
     * this row sits ABOVE the weighted box that the Screen tab measures into tmux
     * rows — anything drawn inside that box's column resizes the owner's terminal.
     */
    trailing: @Composable () -> Unit = {},
) {
    // HEIGHT PINNED. A TextButton is 40.dp and a TabItem is ~36.dp, so a trailing
    // action appearing would grow this row by 4.dp — and everything below it is the
    // box that measures itself into tmux rows, so even that much is a real resize
    // of somebody's terminal. Pinned, the trailing slot is free.
    Row(
        Modifier.fillMaxWidth().height(40.dp.forText).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TabItem("Conversation", current == SessionTab.CONVERSATION) { onSelect(SessionTab.CONVERSATION) }
        TabItem("Screen", current == SessionTab.SCREEN, dot = screenDot) { onSelect(SessionTab.SCREEN) }
        TabItem("Overview", current == SessionTab.OVERVIEW) { onSelect(SessionTab.OVERVIEW) }
        Box(Modifier.weight(1f))
        // ⚠ A ROW, NOT A BOX. The slot takes MORE THAN ONE child — "Copy link"/
        // "Copy N links" and "Copy screen" on the Screen tab, plus "Pages"/"Hide
        // pages" whenever the panel fits — and a Box stacks its children on top of
        // one another. At 1600px with pages available they painted in the same
        // place: overlaid glyphs, and the click went to whichever won the hit test,
        // so "Copy screen" could not be pressed at all. It only reproduced on a
        // wide window, which is why it survived a narrow walk.
        //
        // Out of the focus order: the Screen tab holds keyboard focus so live keys
        // reach the pane, and a button that took focus on click would silently stop
        // typing from working until the reader clicked the pane again.
        Row(
            Modifier.focusProperties { canFocus = false },
            horizontalArrangement = Arrangement.spacedBy(Space.hair),
            verticalAlignment = Alignment.CenterVertically,
        ) { trailing() }
    }
}

/** Selection is weight and a surface tint. No accent bar — house rule. */
@Composable
private fun TabItem(label: String, active: Boolean, dot: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .background(if (active) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .focusMark().clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // The SAME dot the rail and the session rows use — and the same one the
        // link bar carries, so the two marks read as one fact in two places.
        if (dot) {
            Spacer(Modifier.width(6.dp))
            TabAttentionDot(true)
        }
    }
}

// ------------------------------------------------------------- conversation

/**
 * The structured conversation, rendered by `:ui`'s transcript rows — the same code
 * that draws the phone's session view and this client's chat view. Thinking, tool
 * cards, question cards and folded subagent runs all arrive for free; this file
 * has no opinion about how any of them look.
 */
@Composable
private fun ConversationTab(
    controller: SessionController,
    store: AppStore,
    selectionVerbs: SelectionVerbs,
    quickActions: QuickActions?,
    statusLine: StatusLine?,
    openedRows: OpenedRows,
    openCards: OpenCards,
) {
    val page by controller.page.collectAsState()
    val agentPage by controller.agentPage.collectAsState()
    // The screen is read every few seconds: only another plan is news to the rows.
    val seen = controller.screen.collectAsState()
    val planOnCard by remember(seen) { derivedStateOf { PromptGate.cardQuestion(seen.value?.questions.orEmpty())?.planShownWhole(ask = true) } }
    val stream by controller.selectedStream.collectAsState()
    val agents by controller.agents.collectAsState()
    val streamsSupported by controller.streamsSupported.collectAsState()
    val streamNote by controller.streamNote.collectAsState()
    val streamsExpanded by controller.streamsExpanded.collectAsState()
    val error by controller.transcriptError.collectAsState()
    val neverRan by controller.neverRan.collectAsState()
    val clipboard = LocalClipboardManager.current
    val onCopy: (String) -> Unit = remember(clipboard) { { t -> clipboard.setText(AnnotatedString(t)) } }

    // The strip is ABOVE everything else in this tab, including the empty states:
    // a reader who picked an agent that turns out to have written nothing still
    // needs the chip that takes them back to Main.
    //
    // The clock is the daemon's, carried on the page, because the rows'
    // timestamps are the host's — a device clock a few minutes out would show
    // every running agent as settled. Zero when no page has landed, which
    // [StreamPicker.items] reads as "no clock, trust the flags".
    //
    // The list itself is the controller's, which is also what holds the picked
    // stream: the strip keeps the agent being READ even once it has finished,
    // and that judgment needs both facts at once.
    val nowSec = page?.lastActivityTs?.takeIf { it > 0 } ?: 0L
    val items: List<StreamPicker.Item> =
        remember(agents, nowSec, stream, streamsExpanded) { controller.streamItems(nowSec) }

    @Composable
    fun Picker() {
        StreamPickerRow(
            items = items,
            selected = stream,
            onPick = { controller.selectStream(it) },
            enabled = streamsSupported,
            note = streamNote,
            expanded = streamsExpanded,
            onToggleExpanded = { controller.toggleStreamsExpanded() },
        )
    }

    // ⚠ LAID OVER THE CONVERSATION, NEVER ABOVE IT (E20). The strip comes with the
    // agents list, which is asked for only once the history has answered
    // (SessionHistoryFirstTest): in a row ABOVE the list it arrived under a reader
    // who was already reading and pushed every row down by its height, the
    // "layout shifting" of 2.18.1 (SessionOpenShiftTest). Over the list's top edge,
    // on the view's own ground, it moves nothing; the list keeps [STRIP_ROOM] above
    // its first row at all times, so at the very top of a conversation the strip
    // never covers a row. The refresh banner goes over the list the same way: it
    // comes and goes with a failure.
    @Composable
    fun BoxScope.Over(banner: String?) {
        Column(Modifier.align(Alignment.TopStart).fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).conversationColumn()) { Picker() }
            if (banner != null) {
                // As many lines as it takes: that somebody may be in between is said last.
                WithCause(banner, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).conversationColumn().padding(vertical = 5.dp)) {
                    Muted("Not up to date. ${LinkWords.plain(banner)}", maxLines = 4)
                }
            }
        }
    }

    // Which stream this body is actually showing.
    val onAgent = stream != null
    val current = if (onAgent) agentPage else page
    // Hoisted, because a `by`-delegated value is not smart-cast: the idiom
    // `if (error != null) { use error }` reads a property twice across a module
    // boundary and does not compile, and `!!` in code the owner runs daily is not
    // the fix.
    val note = if (onAgent) streamNote else error
    if (current == null) {
        ConversationOverBuddy(store, list = null, Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().testTag(SESSION_CONVERSATION_TAG).padding(24.dp), contentAlignment = Alignment.Center) {
                when {
                    // A session that has never prompted Claude has no transcript. That
                    // is a fact about the session, not a failure of this client, and
                    // rendering it as an error made every new session look broken.
                    neverRan && !onAgent -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No conversation yet", style = MaterialTheme.typography.titleSmall)
                        Muted(note ?: "Nothing has been sent to Claude here.", Modifier.padding(top = 6.dp), maxLines = 3)
                    }
                    note != null -> WithCause(note) { Muted(note, maxLines = 6) }
                    else -> CircularProgressIndicator(strokeWidth = 2.dp)
                }
            }
            Over(null)
        }
        return
    }

    // INSIDE a picked agent's stream every event is that agent's, so the sidechain
    // indent and its "subagent" marker say nothing — exactly as the folded card
    // already does when it is opened. Flattened here rather than in `:ui` because
    // it is a property of WHICH stream is on screen, not of the row.
    // The session's queued messages laid over the transcript, ONE bubble each
    // (QueuedEdits.withQueued: the transcript already draws a waiting message,
    // the queue lends it its id); never on an agent's stream.
    // The polled queue is READ from the pane's state, never written in while this
    // composes (F2: that composed this whole tab twice for every pane frame), and
    // this tab reads the queue alone, not the pane.
    val queuedMessages = rememberQueuedMessages(
        controller.name, chat = false,
        onDelete = { id -> controller.deleteQueued(id) },
        onEdit = { id, text -> controller.editQueued(id, text) },
        polled = rememberPolledQueue(controller.screen.collectAsState()),
        book = store.queuedDrafts,
        onTakeBack = { session, words ->
            val key = DraftBook.sessionKey(session)
            store.drafts.set(key, QueuedEdits.intoField(words, store.drafts[key]))
        },
        onChange = controller::changeHeld,
        onWhole = controller::heldText,
    )
    val shownQueue = queuedMessages.queue
    val events = remember(current.events, onAgent, shownQueue) {
        if (onAgent) current.events.map { if (it.sidechain) it.copy(sidechain = false) else it }
        else QueuedEdits.withQueued(current.events, shownQueue)
    }
    val rows = remember(events, current.cut) { TranscriptGroups.group(events, current.cut) }
    val keys = remember(rows) { TranscriptGroups.keys(rows) }
    val listState = rememberLazyListState()

    val scope = rememberCoroutineScope()

    // Follow the tail — as a LATCH, not as "scroll on every change". Keyed on
    // nextOffset (bytes read, which strictly increases) rather than on the event
    // count, because the retained window is capped and the count freezes on a long
    // session. What this replaces scrolled to the last item on every revision, so a
    // reader who scrolled up to read something older was dragged back to the bottom
    // on the next poll tick — a conversation that cannot be read while it is live.
    val mainHasEarlier by controller.hasEarlier.collectAsState()
    val mainLoad by controller.historyLoad.collectAsState()
    val agentLoad by controller.agentHistoryLoad.collectAsState()
    val historyReveal by controller.historyReveal.collectAsState()
    val personIndex by controller.personIndex.collectAsState()
    val detachedAt by controller.historyDetachedAt.collectAsState()
    val mainLater by controller.historyLater.collectAsState()
    val agentLater by controller.agentHistoryLater.collectAsState()
    val agentDetachedAt by controller.agentDetachedAt.collectAsState()
    val historyMissed by controller.historyMissed.collectAsState()
    // Below a detached window the next newer page loads as the reader nears its bottom.
    // An agent's stream is a window like the conversation's: pages below a detached
    // one, its own retry rows, and "Jump to latest" for its own tail.
    val later = if (onAgent) agentLater else mainLater
    val detachedShown = if (onAgent) agentDetachedAt else detachedAt
    val hasEarlier = if (onAgent) (current.windowStart > 0L) else mainHasEarlier
    val earlierLoad = if (onAgent) agentLoad else mainLoad
    // The one item above the rows: the quiet retry row, only after a failure.
    val lead = earlierLead(earlierLoad)
    val itemCount = rows.size + lead
    val revision = tailRevision(current.nextOffset, rows.size, current.events.lastOrNull()?.text?.length, QueuedEdits.followMark(events), queuedMessages.says)
    // A wheel tick is the reader taking the list, exactly as a drag is — and it
    // emits no DragInteraction, so without this the latch could never be broken
    // on a desktop: scrolling up to read something in a live session snapped back
    // to the tail on the next token.
    // KEYED ON THE STREAM as well as the session: the follow latch and the scroll
    // counter both describe one conversation, and carrying them across a switch
    // would land the reader mid-way down a transcript they have never seen.
    val followKey = controller.name + (stream?.let { ":$it" } ?: "")
    val scrolls = remember(followKey) { mutableStateOf(0) }
    // The scrollbar's thumb moves the list without the list seeing an event, so
    // the latch is handed its drags too (shared with PaneScrollbar below).
    val thumb = remember(followKey) { MutableInteractionSource() }
    // `prepends` is the window's start: a move BACK is an earlier page landing above
    // the reader, history and not news (Follow.arrived, bug 6); a move forward is the
    // followed tail trimming its oldest rows, which is news (Follow.prepended).
    // `appends` is a detached window's end: a page landing below is not news either.
    val reading = rememberReading(listState, followKey)
    val follow = FollowNewest(
        listState, itemCount, revision, key = followKey, scrolls = scrolls, scrollbar = thumb, reading = reading,
        prepends = current.windowStart,
        appends = detachedShown,
        writing = queuedMessages.writing(rows, keys, lead),
    )
    // ⚠ THE END STAYS THE END (2026-12-06). The chips arriving as a turn ends, the
    // composer growing, a card above it or a smaller window all take height from
    // this list's viewport, and a LazyColumn keeps its TOP where it was: the last
    // line went under the fold, with "Back to bottom" up, for a reader who had not
    // moved. FollowNewest scrolls on such a change only while its latch says
    // following; this keeps the end for any reader who WAS at the end.
    KeepEnd(listState, followKey, itemCount, holds = follow.open)
    // Earlier history loads BY ITSELF as the reader nears the top, keeping their
    // place (`:ui` EarlierHistory); a row the ruler asks for is scrolled to.
    EarlierHistory(
        listState = listState,
        key = followKey,
        rows = rows,
        lead = lead,
        windowStart = current.windowStart,
        hasEarlier = hasEarlier,
        load = earlierLoad,
        onLoad = { if (onAgent) controller.loadEarlierAgent() else controller.loadEarlier() },
        reveal = if (onAgent) null else historyReveal,
        onRevealed = controller::historyRevealed,
        onMissed = controller::historyNotShown,
        scrolls = scrolls,
        hasLater = detachedShown != null,
        later = later,
        onLoadLater = { if (onAgent) controller.loadLaterAgent() else controller.loadLater() },
    )
    // While the reader is not following the tail, the rows they read are never
    // trimmed under them (D3b, HistoryWindow); an agent's stream is another window.
    // Reported again once a ruler jump's row is shown: the jump counted as reading.
    // Only the conversation's list takes that row; an agent's reports never wait for it.
    val revealing = !onAgent && historyReveal != null
    LaunchedEffect(follow.following, onAgent, revealing) {
        if (!revealing) {
            controller.setReading(!onAgent && !follow.following)
            controller.setAgentReading(onAgent && !follow.following)
        }
    }
    val detachedNow by rememberUpdatedState(detachedShown)
    val itemCountNow by rememberUpdatedState(itemCount)

    // A refresh that started failing after a page landed is a banner, not a
    // replacement: the transcript already on screen is still the best thing known.
    // It and the strip are laid over the list ([Over]), not stacked above it.
    ConversationOverBuddy(store, listState, Modifier.fillMaxSize(), onScroll = { scrolls.value++ }) {
        // The ruler (D3b): a tick per message of the person over the whole
        // conversation, where its scroll bar was; none from an older daemon.
        val rulerIndex = personIndex?.takeIf { RulerMarks.shows(it, onAgent) }
        ConversationEdge(
            listState = listState,
            thumb = thumb,
            // Its lane is the conversation's from the first frame (E20): the index
            // lands after the first page, and a lane that opened then narrowed the
            // list under the reader and moved every centred row across. An agent's
            // stream has no ruler and keeps the lane as well, or its rows would stand
            // beside the message box's column instead of over it.
            rulerRoom = true,
            ruler = rulerIndex?.let { idx ->
                {
                    ConversationRuler(
                        index = idx,
                        rows = rows,
                        lead = lead,
                        start = current.windowStart,
                        end = detachedAt ?: current.nextOffset,
                        listState = listState,
                        touch = false,
                        onJump = { mark -> scope.launch { controller.loadUntil(mark.at) } },
                        following = follow.following,
                        // A dragged band moves the list as the thumb did: the latch hears of it.
                        bandDrags = thumb,
                    )
                }
            },
            modifier = Modifier.fillMaxSize().testTag(SESSION_CONVERSATION_TAG),
        ) {
            // The gap between rows is a density decision the shell owns, not a
            // property of a transcript row — same seam the chat view reads.
            val metrics = LocalTranscriptMetrics.current
            // ⚠ THE END'S ROOM ONLY WHILE THE LINE SHOWS (F5d, 12-06: "margin only while
            // it shows"). Kept at all times, the line's room was a line of empty gap above
            // the chips whenever the session was idle; idle, the last line now sits right
            // above them. At the end the line coming takes its height from the end and the
            // end is kept (FollowNewest, KeepEnd), so the last lines move up by about a
            // line, and the line going gives it back. A reader higher up keeps the row
            // they read: the list keeps its first visible row, nothing moves.
            val statusRoom = if (statusLine != null) STATUS_ROOM.forText else 0.dp
            // The four selection verbs, over the transcript and NOWHERE else: this
            // provides LocalTextContextMenu, which every TextField reads, so wrapping
            // any higher would put "Explain" in the right-click menu of the composer
            // the text is being staged into — and on the Screen tab, which is a live
            // terminal whose copy path is ScreenCopy.
            WithTranscriptSelectionMenu(selectionVerbs, quickActions) {
                SelectionContainer {
                  // Edit / Delete on the queued bubbles (QueuedEdits decides when).
                  CompositionLocalProvider(LocalQueuedMessages provides queuedMessages, LocalOpenCards provides openCards, LocalOpenedRows provides openedRows, LocalPlanOnCard provides planOnCard) {
                    LazyColumn(
                        Modifier.fillMaxSize().padding(horizontal = 16.dp).onScrollInput { scrolls.value++ }.keepsReading(reading),
                        state = listState,
                        // STRIP_ROOM above the first row whether or not a strip is
                        // shown: that room never changes, so nothing moves (E20). The
                        // status line's below the last only while the line shows (F5d).
                        // At the end, the bottom room is the list's end margin.
                        contentPadding = PaddingValues(top = metrics.rowPadding + STRIP_ROOM, bottom = statusRoom),
                        verticalArrangement = Arrangement.spacedBy(metrics.rowSpacing),
                    ) {
                        // The conversation IS the history, and it pages back by
                        // itself as the reader nears the top; this row shows only
                        // after a page failed (EarlierHistory).
                        earlierRetryRow(earlierLoad) {
                            if (onAgent) controller.loadEarlierAgent(retry = true) else controller.loadEarlier(retry = true)
                        }
                        // KEYED on the group's own identity, not on position. The
                        // retained window drops events off the front, which shifts every
                        // index — and a LazyColumn anchors scroll by position, so the
                        // content slid under a reader who was scrolled up looking at
                        // something. `TranscriptGroups.keys` also guarantees the keys
                        // are distinct, because a duplicate key THROWS and takes the
                        // whole conversation view with it.
                        // ⚠ D-24. Held to the conversation's reading measure, the
                        // same one the chat pane uses — assistant prose had no
                        // cap at all while the user's own bubble did.
                        items(count = rows.size, key = { keys[it] }) { i ->
                            TranscriptColumn { TranscriptRowItem(rows[i], onCopy) }
                        }
                        laterRetryRow(later) {
                            if (onAgent) controller.loadLaterAgent(retry = true) else controller.loadLater(retry = true)
                        }
                        if (!onAgent) item("queued-notes") { TranscriptColumn { QueuedEditNotes(queuedMessages, onCopy) } }
                    }
                  }
                }
            }
            // ⚠ THE STATUS LINE LIES OVER THE LIST'S BOTTOM EDGE (2026-12-06), as the
            // strip lies over its top. As a slot under the list it drew an empty band
            // above the chips whenever there was nothing to say; now nothing is drawn
            // then, and the list's end makes room for it (statusRoom) only while it is
            // drawn. First of the
            // overlays, so the later page's line and the pill are drawn over it.
            StatusBar(statusLine?.sentence, statusLine?.live == true, Modifier.align(Alignment.BottomStart))
            // The EARLIER page's line is in the session's header (E20); the later
            // page's stays over the bottom of the list, which moves nothing either.
            LaterLoadingLine(later)
            Over(note)
            JumpMissedLine(if (onAgent) null else historyMissed)
            // Scrolling back to read something older must not look like the app has
            // stopped following: without this the reader cannot tell "nothing new"
            // from "not following". Floating over the list rather than a row under
            // it, and landing with the SAME scroll the follower uses, or the latch
            // never re-arms and the pill sticks.
            // Detached (a ruler jump far back, or history read past the window's
            // ceiling), the pill reads "Jump to latest" and the tail is read afresh
            // before the same landing as the latch.
            val detached = detachedShown != null
            // Above the status line's room while the line shows, so the two never meet.
            BackToBottomPill(follow.away, follow.unseen, Modifier.padding(bottom = statusRoom), detached = detached && !follow.open) {
                if (detached) { if (onAgent) controller.agentBackToLatest() else controller.backToLatest() }
                scope.launch {
                    if (detached) withTimeoutOrNull(BACK_TO_LATEST_WAIT_MS) { snapshotFlow { detachedNow }.first { it == null } }
                    withFrameNanos { }
                    listState.scrollToNewest(itemCountNow, animate = !detached)
                }
            }
        }
    }
}

/**
 * The conversation and its right edge: the [ruler] where there is one, and the
 * default scroll bar only where there is not. The ruler is the conversation's
 * scroll control there; a bar beside it was one control too many (owner, D3c).
 * An older daemon (no index) or an agent's stream keeps the bar.
 *
 * The bar rides over the transcript, beside its SelectionContainer rather than
 * inside it, on the same `listState` the follower drives, so the wheel, the
 * keyboard and every scrollToNewest work exactly as they did; the follower is told
 * when the thumb moves it ([thumb]).
 */
@Composable
internal fun ConversationEdge(
    listState: LazyListState,
    thumb: MutableInteractionSource,
    ruler: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    /**
     * The ruler's lane is kept while there is no ruler yet (E20): the index lands
     * after the first page, and a lane opened then took its width out of the list
     * under the reader. The bar sits in the kept lane meanwhile, at the same edge.
     */
    rulerRoom: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    Row(modifier) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            content()
            if (ruler == null && !rulerRoom) PaneScrollbar(listState, thumb, Modifier.testTag(CONVERSATION_SCROLLBAR_TAG))
        }
        when {
            ruler != null -> ruler()
            rulerRoom -> Box(Modifier.width(RULER_DESK_WIDTH).fillMaxHeight()) {
                PaneScrollbar(listState, thumb, Modifier.testTag(CONVERSATION_SCROLLBAR_TAG))
            }
        }
    }
}

/**
 * The room the conversation keeps above its first row for the subsession strip,
 * which is laid over the list's top edge (E20): one chip row, the strip's whole
 * height under its one-row rule (E14). Kept whether or not a strip is shown.
 */
internal val STRIP_ROOM = 34.dp

/**
 * The room the conversation keeps below its last row for the status line, which is
 * laid over the list's bottom edge: the line's whole height, ONLY WHILE THE LINE SHOWS
 * (F5d, 12-06: "margin only while it shows"; kept at all times, it was a line of empty
 * gap above the chips whenever the session was idle). So the line never covers the
 * last row at the end (the end is kept as it comes: FollowNewest, [KeepEnd]), and
 * higher up rows scroll under it.
 */
internal val STATUS_ROOM: Dp = STATUS_BAR_HEIGHT

/**
 * Keeps a reader who was at the end of [listState] at the end when its viewport
 * changes height (chips, the composer, a card, the window) or the room at its end
 * does (the status line coming, F5d). Judged by the measure
 * just BEFORE the change, whatever the follow latch says: there, the last row ended
 * inside the viewport. A reader higher up is left exactly where they were (the list
 * keeps its top), and a scroll already under way is left to land: the reader's own,
 * or the follower's, which ends at the end by itself. And so is somebody who opens a
 * card at the end just then: they read it from its head ([cardOpenedSince]).
 */
@Composable
private fun KeepEnd(listState: LazyListState, key: Any?, itemCount: Int, holds: Boolean) {
    val count by rememberUpdatedState(itemCount)
    val held by rememberUpdatedState(holds)
    LaunchedEffect(key, listState) {
        var before: LazyListLayoutInfo? = null
        snapshotFlow { listState.layoutInfo }.collect { after ->
            val prev = before
            before = after
            if (prev == null) return@collect
            if (prev.viewportSize.height == after.viewportSize.height && prev.afterContentPadding == after.afterContentPadding) {
                return@collect
            }
            if (!prev.endInView() || listState.isScrollInProgress || held || after.cardOpenedSince(prev)) return@collect
            // Out of the layout pass first: a scroll from inside it is a re-entrant measure.
            withFrameNanos { }
            if (!listState.canScrollForward || listState.isScrollInProgress || held || listState.layoutInfo.cardOpenedSince(after)) return@collect
            try {
                listState.scrollToNewest(count, animate = false)
            } catch (e: CancellationException) {
                // Another scroll took the list; that is not this collector ending.
                currentCoroutineContext().ensureActive()
            }
        }
    }
}

/** The last row ends inside the viewport: the reader is at the end. */
private fun LazyListLayoutInfo.endInView(): Boolean {
    if (totalItemsCount == 0) return true
    val last = visibleItemsInfo.lastOrNull() ?: return true
    return last.index == totalItemsCount - 1 && last.offset + last.size <= viewportEndOffset
}

internal const val CONVERSATION_SCROLLBAR_TAG = "conversationScrollbar"

/** The session's conversation area: the list, or the spinner before its first page. */
internal const val SESSION_CONVERSATION_TAG = "sessionConversation"

// -------------------------------------------------------------------- screen

/**
 * The live pane as a true character grid.
 *
 * The grid WALK and the glyph blit both come from `:ui` — `TerminalCanvas` plus
 * `SkiaCellPainter`, the same run coalescing, wide-glyph centring, cursor and echo
 * clipping the phone draws with. What is left here is the desktop frame: measuring
 * the box into cells, reporting that geometry (which is what takes the lease), and
 * a keyboard.
 */
@Composable
private fun ScreenTab(controller: SessionController) {
    val screen by controller.screen.collectAsState()
    val error by controller.screenError.collectAsState()
    val scrollback by controller.scrollback.collectAsState()
    val loadingScrollback by controller.loadingScrollback.collectAsState()
    val echo by controller.echo.collectAsState()
    // Hoisted to the controller (was a local var) so the composer — outside the
    // tabs — can suppress its Up/Down history recall while live mode owns the
    // keys. Per-session reset is preserved: the controller instance is per-name.
    val live by controller.live.collectAsState()

    val density = LocalDensity.current
    val fg = MaterialTheme.colorScheme.onSurface
    val bg = MaterialTheme.colorScheme.background
    val monoPx = with(density) { LocalMonoStyle.current.fontSize.toPx() }
    val painter = remember(monoPx) { SkiaCellPainter(monoPx) }
    val focus = remember { FocusRequester() }

    // Take focus AFTER the click that turned live on has settled, not during it.
    // Asking inside the button's own onClick raced the button acquiring focus from
    // that very same click, and what lost the race was the first keystroke:
    // enabling live and typing "ls" put "s" into the pane.
    LaunchedEffect(live) { if (live) focus.requestFocus() }

    // ⚠ NOTHING MAY BE ADDED TO THIS COLUMN ABOVE THE PANE. The BoxWithConstraints
    // below takes weight(1f) from it and MEASURES ITS OWN HEIGHT INTO TMUX ROWS,
    // so a strip here shrinks the owner's real terminal — and a strip that comes
    // and goes with the content walks it between two shapes, resizing every client
    // attached to that session, phone included. The copy actions shipped here in
    // 0.8.6 and did exactly that; they now live in the TabStrip, which is above
    // this whole column and outside the measured box.
    Column(Modifier.fillMaxSize()) {
        // "Blocked" means a resize is NEEDED and refused, not merely that somebody
        // is attached — so this banner cannot come back after it has been dealt
        // with. Forcing is offered, never taken: the resize would shrink a terminal
        // somebody is really looking at, and deciding that silently is not ours.
        if (screen?.resizeBlocked == true) {
            Row(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Muted(
                    "This session is open somewhere else too, so it keeps the size it has there. Fitting it here changes it there " +
                    "as well.",
                    Modifier.weight(1f),
                )
                TextButton(onClick = { controller.fitAnyway() }) { Text("Fit anyway") }
            }
        }
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().background(bg)
                .focusRequester(focus)
                .focusable()
                // ⚠⚠ A CLICK IN THE PANE IS HOW YOU COME BACK TO IT. `focusable()`
                // makes this box a focus TARGET; it does not make a press move the
                // ring, and nothing else here did either. So the first click on the
                // desktop composer took the keyboard away permanently: every
                // keystroke after it — including twenty BackSpaces aimed at the
                // pane's own draft — went into the composer, no `/keys` was posted
                // at all, and the only way back was toggling Live off and on, which
                // is a control whose label says nothing about focus.
                //
                // On the INITIAL pass and without consuming: the press still starts
                // a selection, still lands on whatever is under it. Gated on `live`
                // because with live off this box has no use for the keyboard and
                // stealing it from the composer would be the same bug pointing the
                // other way.
                .pointerInput(live) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (live) focus.requestFocus()
                    }
                }
                // Raw keys go straight to the pane, in order, through the same
                // ordered queue and the same optimistic echo the phone uses. Only
                // while LIVE is on: a stray keystroke into a running Claude session
                // is not a typo, it is an instruction.
                .onPreviewKeyEvent { e ->
                    if (!live || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (val press = TermKeys.of(e)) {
                        is TermKeys.Press.Text -> { controller.typeText(press.text); true }
                        is TermKeys.Press.Named -> { controller.sendKeys(listOf(press.name)); true }
                        null -> false
                    }
                },
        ) {
            // Measured from the box, not from the window, and BEFORE the first
            // frame arrives: the geometry rides the very first request, so the pane
            // is drawn at this window's shape from the first paint instead of
            // showing one frame of a laptop-shaped layout and then reflowing.
            //
            // Reporting this is what takes the lease. Debounced in the controller,
            // because a desktop window changes size on every frame of a drag and
            // each distinct size is a real tmux resize on someone's terminal.
            // ⚠⚠ A PROMPT MAY TAKE LAYOUT SPACE. IT MAY NOT CHANGE THE REPORTED
            // GEOMETRY. Two different things, and conflating them cost two
            // releases: as a plain sibling the prompt card resized the owner's real
            // terminal twice per question, and as an overlay it stopped resizing
            // anything but covered the terminal and the controls instead.
            //
            // It is now drawn in neither form on this face — [PromptGate] withholds
            // it here entirely, so nothing question-shaped takes height any more
            // and the viewport no longer shrinks when a question arrives. THE HOLD
            // BELOW STAYS ANYWAY, on the reason that outlived the card: this is the
            // face a reader is sent to in order to ANSWER, and reporting a new
            // geometry re-wraps the live dialog under them mid-answer. It is only
            // ever a pause — a window resized while a question is up is reported
            // the moment the question is gone.
            val cols = with(density) { (maxWidth.toPx() / painter.cellWidth).toInt() }
            val rows = with(density) { (maxHeight.toPx() / painter.cellHeight).toInt() }
            val promptUp = screen?.prompt != null || screen?.ask != null
            LaunchedEffect(cols, rows, promptUp) { if (!promptUp) controller.setGeometry(cols, rows) }

            // Overlaid rather than stacked above, for the same reason as the prompt
            // card: the controller clears this on every SUCCESSFUL poll, so as a
            // sibling one failed keystroke resized the terminal down and the next
            // poll a moment later resized it back — two real tmux resizes out of a
            // transient hiccup.
            error?.let {
                WithCause(
                    it,
                    Modifier.align(Alignment.TopCenter).fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 16.dp, vertical = 5.dp),
                ) { Muted(it, maxLines = 4) }
            }

            val s = screen
            if (s == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                }
            } else {
                val grid = remember(s.lines, s.width, fg, bg) {
                    TerminalGrid.parse(s.lines, s.width, fg, bg)
                }
                val history = scrollback
                val historyGrid = remember(history, s.width, fg, bg) {
                    if (history.isNullOrEmpty()) null else TerminalGrid.parse(history, s.width, fg, bg)
                }
                val vScroll = rememberScrollState()
                val hScroll = rememberScrollState()
                // Loading history grows the content ABOVE the viewport, which would
                // leave the reader staring at old output. Land them back on the
                // live screen and let them scroll up into it.
                LaunchedEffect(historyGrid) { if (historyGrid != null) vScroll.scrollTo(vScroll.maxValue) }

                Column(Modifier.fillMaxSize().verticalScroll(vScroll).horizontalScroll(hScroll)) {
                    if (historyGrid == null) {
                        // Claude Code runs on the terminal's ALTERNATE screen, which
                        // keeps no scrollback at all — every Claude pane reports
                        // historySize 0 while a shell pane reports hundreds. So this
                        // offers nothing rather than a button that does nothing, and
                        // says where the history actually is.
                        if (s.historySize > 0) {
                            TextButton(
                                onClick = { controller.loadScrollback() },
                                enabled = !loadingScrollback,
                            ) {
                                Text(
                                    if (loadingScrollback) "Loading…"
                                    else "Load earlier output (${s.historySize} lines)",
                                )
                            }
                        } else {
                            Muted(
                                if (s.altScreen)
                                    "There is nothing further up here. The Conversation tab has the whole session."
                                else "Nothing further up yet.",
                                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                maxLines = 3,
                            )
                        }
                    } else {
                        TerminalCanvas(
                            grid = historyGrid,
                            painter = painter,
                            cursor = null,
                            cursorColor = MaterialTheme.colorScheme.primary,
                        )
                        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
                    }
                    TerminalCanvas(
                        grid = grid,
                        painter = painter,
                        cursor = s.cursorX to s.cursorY,
                        cursorColor = MaterialTheme.colorScheme.primary,
                        echo = if (live && echo.visible) echo.text else "",
                    )
                }
            }
        }

        KeyBar(controller, live) { controller.setLive(!live) }
    }
}

/**
 * The keys a TUI needs that a composer cannot express, plus the live toggle.
 *
 * The toggle is FIRST because it changes what the whole keyboard means, and it is
 * per-visit rather than persisted: it is a way of leaning in, not a configuration.
 */
@Composable
private fun KeyBar(controller: SessionController, live: Boolean, onToggleLive: () -> Unit) {
    // ⚠ THE KEY PAD RUNS PAST THE RIGHT EDGE (D-17/P-27). It scrolls — with
    // shift+scroll, which nobody tries on a row that merely looks clipped — and
    // `PgUp` was sliced in half with nothing to say why. See [EdgeFade].
    EdgeFadeRow(
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (live) {
            // An outlined toggle like the pickers beside it; filled is for Send alone.
            OutlinedButton(
                onClick = onToggleLive,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            ) {
                Text("Live", style = LocalMonoStyle.current)
            }
        } else {
            OutlinedButton(onClick = onToggleLive, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text("Live", style = LocalMonoStyle.current)
            }
        }
        // Every key label in the house mono (LocalMonoStyle; UI-AUDIT.md section 3,
        // "Composer"): these are keys, and the pad reads as a keyboard.
        // The phone's set, less the ones a desktop keyboard already sends itself
        // while live. Shift+Tab is BTab and it is what cycles Claude Code's
        // permission mode — leaving it out means the owner can only cycle forwards.
        listOf(
            "Esc" to "Escape", "Tab" to "Tab", "⇧Tab" to "BTab", "↑" to "Up", "↓" to "Down",
            "←" to "Left", "→" to "Right", "⏎" to "Enter",
            "^C" to "C-c", "^D" to "C-d", "^L" to "C-l", "^R" to "C-r",
            "PgUp" to "PPage", "PgDn" to "NPage",
        ).forEach { (label, keyName) ->
            OutlinedButton(
                onClick = { controller.sendKeys(listOf(keyName)) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) { Text(label, style = LocalMonoStyle.current) }
        }
        if (live) Muted("what you type goes straight to the session", Modifier.padding(start = 6.dp))
    }
}

// ------------------------------------------------------------------ composer

/**
 * A whole line at a time. Text and Enter travel in ONE request so nothing can
 * interleave between them, which is the difference between sending a message and
 * sending half a message and then a newline into whatever the pane became.
 *
 * Attachments work here too, and they are arguably more useful than in a chat: a
 * session is where the long-running work happens. The marker is joined with a
 * SPACE rather than a paragraph break — this text is TYPED into a pane, where a
 * newline is the submit key, so a blank line would send the message and leave the
 * marker on the next prompt.
 *
 * The draft is HOISTED into the app's [com.silencelen.huginn.data.DraftBook]: a
 * suggestion chip fills it, the interrupt control appears only while it is empty,
 * and — the reason it is not a `remember` — it has to survive this view leaving
 * the composition, which is what every navigation away from the session does.
 */
@Composable
private fun Composer(
    controller: SessionController,
    /** Its files, and what goes from it: also when this box has gone. */
    desk: Desk,
    draft: String,
    onDraft: (String) -> Unit,
    onSent: () -> Unit,
    /** Puts the text back when a send could not be delivered, and answers whether its box has it: that of a session that has ended has not. See [submit]. */
    onBack: suspend (Desk, String, SentTo, Throwable) -> Boolean,
    history: List<String>,
    onRecord: (String) -> Unit,
    working: Boolean,
    onInterrupt: () -> Unit,
    /** The session that this is the box of, as the list has it now. */
    meant: () -> SentTo,
    pads: List<com.silencelen.huginn.data.Scratchpad> = emptyList(),
    padRefId: String? = null,
    onPadRef: (String?) -> Unit = {},
    /** Whose message box is to have the keyboard, and by which key this one is known there. */
    wish: KeyboardWish? = null,
    wishKey: String = "",
    /** The reference rides ONE message, like a staged photo. */
    onSent2: () -> Unit = {},
    /** A refused send hands the reference back — unless a newer one was set. */
    onPadRefRestore: (String) -> Unit = {},
    /**
     * ⚠ P-19. "Wrap-up held — it asked a question." Passed in rather than read
     * off a store here: this composable takes a controller and a client, not the
     * whole app.
     */
    wrapUpNotice: String? = null,
    onDismissWrapUpNotice: () -> Unit = {},
) {
    val attachments = desk.files
    val pending by attachments.items.collectAsState()
    val failure by attachments.failure.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var dragOver by remember { mutableStateOf(false) }
    // Tab's destination. Read here rather than inside the key handler because a
    // composition local is not readable from a lambda that is not composable.
    val focusManager = LocalFocusManager.current

    // Per item: four uploads and one refusal still have three things to say.
    // A page goes alone as well.
    val chosenPad = pads.firstOrNull { it.id == padRefId }
    val withFiles = pending.any { !it.sent && it.status != AttachStatus.FAILED }
    val canSend = draft.isNotBlank() || withFiles || chosenPad != null
    // A `!command` runs in the pane's shell, not in Claude (`:core` ShellMode):
    // the field takes the attention tint, a line says so, and the send carries
    // `shell: true` so the daemon types the `!` itself. Decided once, here.
    val shell = ShellMode.isShellCommand(draft)

    // Sent-history recall. Suppressed while the Screen tab has live keyboard on:
    // there every keystroke, arrows included, belongs to the pane. The composer
    // is click-refocusable even then, so the guard is still required.
    val recall = remember { wish?.walk(wishKey) ?: mutableStateOf<HistoryWalk.Cursor?>(null) }
    val tab by controller.tab.collectAsState()
    val live by controller.live.collectAsState()
    val historySuppressed = tab == SessionTab.SCREEN && live

    // What the field holds, and not the draft as it was drawn last: Enter comes sooner than the next frame after fast typing or a paste.
    // At its end: the box takes the keyboard by itself, and what somebody types goes on from there.
    var field by remember { mutableStateOf(TextFieldValue(draft, TextRange(draft.length))) }
    if (field.text != draft) field = BoxText.follows(field, draft)
    val copy = remember { FieldsCopy(field) }
    SideEffect { copy.drawn(field) }

    DisposableEffect(desk) {
        desk.opens()
        desk.session = controller
        desk.box = { puts -> field = BoxText.follows(field, puts(field.text)) }
        onDispose { desk.box = null; desk.leaves() }
    }

    val submit: () -> Unit = {
        val body = field.text
        if (body.isNotBlank() || withFiles || chosenPad != null) {
            field = TextFieldValue("")
            if (body.isNotBlank()) onRecord(body)
            recall.value = null
            // Of what is sent, and not of what the line above the field says by now.
            val shell = ShellMode.isShellCommand(body)
            // Captured before the composer is emptied: the reference belongs to
            // the message being sent, not to whatever is typed next. What is chosen
            // beside a shell command is for the next one: that carries nothing but itself.
            val padId = padRefId.takeIf { !shell }
            // And so does what the pane shows: whoever sends from there means what is in it now.
            val seen = if (tab == SessionTab.SCREEN) controller.screen.value else null
            val to = meant()
            onSent()
            if (!shell) onSent2()
            desk.sends(body, withFiles = !shell, to = to) {
                // PANE_SEPARATOR between the markers TOO, not only between the
                // text and the first one: this line is typed into a pane where
                // a newline is the submit key.
                // A shell command carries nothing but itself: no attachment
                // markers, no page — the daemon refuses a scratchpad with
                // `shell`, and a file path appended to `!ls` is not a command.
                val markers = it.taken.markers
                val full = if (shell) body else composeMessage(body, markers, PANE_SEPARATOR)
                it.words = full
                // Awaited, not fired-and-forgotten: the box was emptied on
                // press, so a refusal with no answer left the text (and the
                // attached page) existing nowhere.
                // With files it is a message for Claude, wherever it is sent.
                to.name = desk.name
                if (full.isNotEmpty() || chosenPad != null) (desk.session ?: controller).sendLineNow(
                    full, scratchpadId = padId, shell = shell, seen = seen.takeIf { markers.isEmpty() }, to = to, waited = it.waited, pressed = it.lines,
                ) { why ->
                    // The box was emptied the moment it was pressed. What did not go is in
                    // this session's draft then, whatever is open by now, its files with it.
                    val there = onBack(desk, full, to, why)
                    if (there && padId != null) onPadRefRestore(padId)
                    !there
                }
            }
        }
    }

    AttachFilePicker(picking) { files ->
        // Not where this box has gone: the window for choosing closes with it, and says so afterwards. What is typed then is for what is open instead.
        if (desk.box != null) {
            picking = false
            if (files.isNotEmpty()) attachments.attachFiles(files)
            // The clip had the keyboard, where Enter opens this once more.
            wish?.asks(wishKey)
        }
    }

    HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
    Column(
        Modifier.fillMaxWidth()
            .attachmentDropTarget(
                controller = attachments,
                // Of what the field holds by now, which may not have been drawn yet.
                onText = { said -> field = BoxText.follows(field, appendDropped(field.text, said)); onDraft(field.text) },
                onDragOver = { dragOver = it },
                onDrops = { wish?.drawn?.settles() },
            )
            .background(
                if (dragOver) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.background
            )
            .padding(vertical = 12.dp).conversationColumn(RULER_DESK_WIDTH),
    ) {
        // ONLY when one is set. The empty-state invitation moved into the attach
        // button's chooser; what stays is the mark that a whole page is riding
        // out with this message — beside the file chip on ONE wrapping line, so
        // two attachments cost one band rather than two.
        AttachChipRow(
            pending.map { it.chip() },
            attachments::remove,
            Modifier.fillMaxWidth().padding(bottom = 6.dp),
            leading = chosenPad?.let { pad ->
                { ScratchpadRefBadge(pad = pad, pads = pads, onSelect = onPadRef) }
            },
        )
        failure?.let {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { attachments.dismissFailure() }) { Text("Dismiss") }
            }
        }
        // Same TextFieldValue as the chat composer, for the same reason: Shift+Enter
        // has to insert the newline itself, and appending to the String is silently
        // discarded by the field's own editing buffer. See ChatView for the detail.
        // What the daemon is still holding for this session, if anything. The poll
        // that feeds it starts on a queued send and stops when the queue drains —
        // see [SessionController.noteSend].
        val queueState by controller.sendQueue.collectAsState()
        val draftNotice by controller.draftNotice.collectAsState()

        // ONE NOTICE LINE (PR 4), above the field, where three bands below it used
        // to be. Most consequential first, and dismissing one uncovers the next:
        //
        // ⚠⚠ D-7 / DECISION 59. The draft hold has a ceiling, and when it is
        // reached the message goes in ON TOP of text somebody was still typing —
        // both submitted as one prompt. It stays until dismissed or the next send,
        // because a reader who put the laptop down must still find it.
        // ⚠ P-19. The daemon abandons an auto-end when the session asks a question
        // and reports it only by dropping `softEnding` — which is also what a
        // wrap-up that WORKED looks like.
        // ⚠ WHAT HAPPENED TO THE MESSAGE. A send into a busy session is HELD by the
        // daemon until the turn ends, and this composer empties on press — so with
        // nothing said here the screen is identical to a message that was dropped.
        // The sentence is [SendQueue.line], a pure function of the daemon's own
        // answer, and it clears itself when the queue drains.
        //
        // In onSurfaceVariant whatever it says: the error ink is for failures, and
        // none of these is one (UI-AUDIT.md section 3, "Accent").
        val noticeText: String? = draftNotice ?: wrapUpNotice ?: SendQueue.line(queueState)
        val noticeDismiss: (() -> Unit)? = when {
            draftNotice != null -> controller::dismissDraftNotice
            wrapUpNotice != null -> onDismissWrapUpNotice
            else -> null
        }
        if (shell) ShellModeHint(Modifier.padding(bottom = 6.dp))
        noticeText?.let { text ->
            val dismiss = noticeDismiss
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WithCause(text, Modifier.weight(1f)) {
                    Text(
                        text,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (dismiss != null) {
                    TextButton(onClick = dismiss) {
                        Text("Dismiss", style = DeskType.rowMeta)
                    }
                }
            }
        }
        // The shape is [ComposerFrame], shared with the chat composer — including
        // the cap-before-fill that used to live on the line below, which is now one
        // decision for both boxes instead of two that had already disagreed.
        ComposerFrame(
            wish = wish,
            wishKey = wishKey,
            held = { field.text },
            puts = { text -> field = TextFieldValue(text, TextRange(text.length)); onDraft(text) },
            onPaste = { AwtTransfer.consumeClipboard(attachments) },
            value = field,
            // ⚠ Only what has changed. As its view goes the field says once more what it holds, and the draft may be another name's by then, or nobody's.
            onValueChange = { said -> val had = field.text; copy.after(said, field).let { field = it; if (it.text != had) onDraft(it.text); exitRecallIfDiverged(recall, it.text) } },
            placeholder = { layout ->
                Composer.placeholder(
                    "Write to this session…",
                    "Enter to send · Shift+Enter for a new line",
                    layout,
                )
            },
            attach = {
                AttachButton(
                    pads = pads,
                    padRefId = padRefId,
                    onPadRef = onPadRef,
                    onPickFile = { picking = true },
                )
            },
            interruptLabel = "Interrupt",
            // Esc is how you stop Claude at the keyboard, so with nothing typed
            // that is the action this composer should offer — and only then,
            // since an Interrupt sitting beside half a written instruction is a
            // keystroke away from throwing the instruction away.
            showInterrupt = Composer.sessionInterrupt(working, draft.isBlank()),
            onInterrupt = onInterrupt,
            canSend = canSend,
            onSend = submit,
            // The shell tint: Material's error slot, painted from StateColors.
            isError = shell,
            fieldModifier = Modifier
                    // ENTER SENDS, Shift+Enter is the newline — the same binding as
                    // the chat composer, because two boxes in one app where Enter
                    // means opposite things is worse than either choice. Ctrl+Enter
                    // still sends, so the older habit keeps working. The newline is
                    // inserted here because Compose maps nothing to Shift+Enter —
                    // see the same block in ChatView for why it appends.
                    //
                    // This one does send into a LIVE agent session, which is the
                    // argument the previous binding was making; it is answered by
                    // the pane showing what arrived, and by Enter being what every
                    // other composer in reach already does.
                    .onPreviewKeyEvent { e ->
                        val bareArrowOrEsc = !e.isCtrlPressed && !e.isAltPressed &&
                            !e.isMetaPressed && !e.isShiftPressed &&
                            (e.key == Key.DirectionUp || e.key == Key.DirectionDown || e.key == Key.Escape)
                        val enter = e.key == Key.Enter || e.key == Key.NumPadEnter
                        when {
                            e.type != KeyEventType.KeyDown -> false
                            // It ends what an input method has begun, and is that one's.
                            enter && field.composition != null -> true
                            enter && e.isShiftPressed -> {
                                val next = newlineIn(field)
                                field = next
                                onDraft(next.text)
                                true
                            }
                            enter -> { submit(); true }
                            // ⚠ TAB IS FOCUS, NOT A CHARACTER. See [tabMove]: it
                            // typed a tab and the ring never left this box, so
                            // Send, the clip and the chips had no keyboard route
                            // at all. Ctrl+Tab keeps the literal; Alt/Meta are the
                            // window manager's and are not ours to swallow.
                            e.key == Key.Tab -> when (
                                tabMove(e.isCtrlPressed, e.isShiftPressed, e.isAltPressed, e.isMetaPressed)
                            ) {
                                TabMove.LITERAL -> {
                                    val next = tabIn(field)
                                    field = next
                                    onDraft(next.text)
                                    true
                                }
                                TabMove.NEXT -> { focusManager.moveFocus(FocusDirection.Next); true }
                                TabMove.PREVIOUS -> { focusManager.moveFocus(FocusDirection.Previous); true }
                                TabMove.NONE -> false
                            }
                            e.isCtrlPressed && !e.isAltPressed && e.key == Key.V -> AwtTransfer.consumeClipboard(attachments)
                            bareArrowOrEsc -> handleHistoryKey(
                                e.key, field, recall, history, suppressed = historySuppressed,
                                setField = { field = it }, onDraft = onDraft,
                            )
                            else -> false
                        }
                    },
        )
    }
}



/** How long the pill waits for the tail read afresh before landing anyway. */
private const val BACK_TO_LATEST_WAIT_MS: Long = 10_000
