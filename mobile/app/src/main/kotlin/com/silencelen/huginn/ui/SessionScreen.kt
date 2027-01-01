package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.silencelen.huginn.data.ModelChoice
import com.silencelen.huginn.data.Screen
import kotlinx.coroutines.launch
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.theme.LocalHuginnColors

private val SESSION_TABS = listOf("Conversation", "Screen", "Overview")

/**
 * One tmux session, three ways of looking at it.
 *
 * **Conversation** is the default and is read from the session's Claude Code
 * transcript: real structured events (thinking, tool calls with their results,
 * subagent output, workflow runs) rather than anything scraped off the screen.
 * **Screen** is the live pane, for the things only the pane can do: answering a
 * prompt, watching a spinner, typing. **Overview** is the other end of the same
 * material — the whole run rather than the last few minutes of it: what it has
 * spent, where the pace lands, and a map of what it did while nobody watched.
 */
@Composable
fun SessionScreen(
    name: String,
    transcript: TranscriptPage?,
    transcriptError: String?,
    screen: Screen?,
    /**
     * The pane's ccQueue as a state ([rememberPolledQueue]): the conversation reads
     * it from there, so nothing writes it in while the conversation composes.
     */
    polledQueue: State<com.silencelen.huginn.data.CcQueue?>? = null,
    scrollback: List<String>,
    loadingScrollback: Boolean,
    onLoadScrollback: () -> Unit,
    tab: Int,
    onTab: (Int) -> Unit,
    fontScale: Float,
    onFontScale: (Float) -> Unit,
    onGeometry: (Int, Int) -> Unit,
    models: List<ModelChoice>,
    draft: String,
    onDraft: (String) -> Unit,
    onSendText: (String, Boolean) -> Unit,
    /** The same from the Screen tab, where it is for whatever reads the pane, and not only for Claude. */
    onSendAtScreen: (String, Boolean) -> Unit = onSendText,
    onSendKeys: (List<String>) -> Unit,
    onLive: (LiveInput.Op) -> Unit,
    /** Live typing turned on or off — see TerminalScreen; the lease rides on it. */
    onLiveMode: (Boolean) -> Unit = {},
    /** The Screen tab came on screen or went away: the pane poll's pace (PanePace). */
    onScreenTab: (Boolean) -> Unit = {},
    suggestions: List<String>,
    micGranted: Boolean,
    onRequestMic: () -> Unit,
    onForceResize: () -> Unit,
    onInterrupt: () -> Unit,
    onCopy: (String) -> Unit,
    /** Delete / reword one queued message by its id (appd 3.22.0); see QueuedEdits. */
    onDeleteQueued: suspend (String) -> com.silencelen.huginn.data.QueueEditResult =
        { com.silencelen.huginn.data.QueueEditResult.unsupported() },
    onEditQueued: suspend (String, String) -> com.silencelen.huginn.data.QueueEditResult =
        { _, _ -> com.silencelen.huginn.data.QueueEditResult.unsupported() },
    /** Dismiss on the side-question card (`/btw`); see [com.silencelen.huginn.ui.SideQuestionCard]. */
    onDismissSide: suspend (String) -> com.silencelen.huginn.data.SideDismiss =
        { com.silencelen.huginn.data.SideDismiss(reason = "unsupported") },
    /** The card behind the context meter and the fast chip (appd 3.14.0); each absent on an older daemon. */
    contextSource: ContextSource? = null,
    onFast: (Boolean) -> Unit = {},
    /** The fast state a queued toggle asked for, until the session reports it. */
    fastAsked: Boolean? = null,
    onFastSettled: () -> Unit = {},
    hasEarlier: Boolean = false,
    historyLoad: EarlierLoad = EarlierLoad.IDLE,
    onLoadEarlier: (retry: Boolean) -> Unit = {},
    historyReveal: Reveal? = null,
    /** Back where it was left, further up than its newest. */
    historyStays: Boolean = false,
    onHistoryRevealed: (Reveal) -> Unit = {},
    historyMissed: Reveal? = null,
    onHistoryNotShown: (Reveal) -> Unit = {},
    personIndex: com.silencelen.huginn.data.PersonIndex? = null,
    historyDetachedAt: Long? = null,
    onJumpTo: (Long) -> Unit = {},
    onReading: (Boolean) -> Unit = {},
    onBackToLatest: () -> Unit = {},
    historyLater: EarlierLoad = EarlierLoad.IDLE,
    onLoadLater: (retry: Boolean) -> Unit = {},
    working: Boolean,
    attachments: List<AttachChipItem> = emptyList(),
    onAttach: (List<android.net.Uri>) -> Unit = {},
    onAttachFile: (List<android.net.Uri>) -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onPasteImage: () -> Unit = {},
    /** Empty against a daemon with no scratchpads, which hides the control. */
    pads: List<com.silencelen.huginn.data.Scratchpad> = emptyList(),
    padRefId: String? = null,
    onPadRef: (String?) -> Unit = {},
    /**
     * The Overview tab's content. A slot rather than a dozen more parameters:
     * this screen is a frame, and everything that surface needs — the graph, the
     * plan, the autosaving editors — is already assembled where the view model
     * lives.
     */
    overviewPane: @Composable () -> Unit = {},
    // --------------------------------------------------------- headroom (3.0)
    /**
     * The stream strip's rows, already built.
     *
     * Rows and not the raw agent list, because the strip keeps the agent being
     * READ after it finishes and drops every other finished one — a rule that
     * needs the selection as well as the rows, and that belongs where the
     * selection lives rather than in a screen that happens to receive both.
     */
    streamItems: List<StreamPicker.Item> = emptyList(),
    /** The picked agent id, or null for the session's own transcript. */
    selectedStream: String? = null,
    onSelectStream: (String?) -> Unit = {},
    /** Whether the strip's `…` pill is unfolded. */
    streamsExpanded: Boolean = false,
    onToggleStreamsExpanded: () -> Unit = {},
    /** The picked agent's transcript. Kept apart from [transcript] — see AgentStream. */
    agentPage: TranscriptPage? = null,
    agentHistoryLoad: EarlierLoad = EarlierLoad.IDLE,
    onLoadEarlierAgent: (retry: Boolean) -> Unit = {},
    agentDetachedAt: Long? = null,
    agentHistoryLater: EarlierLoad = EarlierLoad.IDLE,
    onLoadLaterAgent: (retry: Boolean) -> Unit = {},
    onAgentReading: (Boolean) -> Unit = {},
    onAgentBackToLatest: () -> Unit = {},
    streamsSupported: Boolean = true,
    streamNote: String? = null,
    /** This session's headroom row, for the state mark and the limit rows. */
    sessionHeadroom: com.silencelen.huginn.data.SessionHeadroom? = null,
    /** The worst window across the host, for the reset clock in the state mark. */
    headroom: com.silencelen.huginn.data.StatusHeadroom? = null,
    nowMs: Long = 0L,
    onAutoResume: (Boolean) -> Unit = {},
    // ------------------------------------------------- selection (3.0.2)
    /** The host's quick-action wording; null narrows the bar to Quote. */
    quickActions: com.silencelen.huginn.data.QuickActions? = null,
    /** A long-press verb was picked, with the row's whole text. */
    onSelectionAction: (SelectionAction, String) -> Unit = { _, _ -> },
    /**
     * The composer's send-queue line, or null when nothing is waiting.
     *
     * A message typed into a busy session is held by the daemon until the turn
     * ends. That was correct and INVISIBLE — the composer emptied, the transcript
     * did not grow, and the message read as lost. This is the sentence that says
     * otherwise; [com.silencelen.huginn.ui.SendQueue] writes it.
     */
    queueNote: String? = null,
    /**
     * ⚠⚠ D-7 / DECISION 59. "Your message was sent into text someone was still
     * typing: …" — null almost always.
     *
     * The daemon's draft hold has a ceiling, and past it the queued message is
     * pasted in front of somebody's unsent text and both are submitted as one
     * prompt. The client's whole account of that used to be the queued line
     * disappearing. Stays until [onDismissDraftNotice] or the next send.
     */
    draftNotice: String? = null,
    onDismissDraftNotice: () -> Unit = {},
    /**
     * ⚠ P-19. "Wrap-up held — it asked a question." The daemon abandons an
     * auto-end when the session asks something and reports it only by dropping
     * `softEnding`, which is also what a wrap-up that WORKED looks like — so a
     * person who tapped Wrap up and put the phone down believed the session had
     * ended. `WrapUpWatch` tells the two apart.
     */
    wrapUpNotice: String? = null,
    onDismissWrapUpNotice: () -> Unit = {},
    /** The compact card's answer: a registry question and the body `QuestionAnswers` built. */
    onAnswerQuestion: (com.silencelen.huginn.data.SessionQuestion, kotlinx.serialization.json.JsonObject) -> Unit = { _, _ -> },
    questionEnd: QuestionEnd? = null,
    onCloseEnd: () -> Unit = {},
    wholePlan: (suspend (com.silencelen.huginn.data.SessionQuestion) -> com.silencelen.huginn.data.WholePlan)? = null,
    onChangeHeld: (suspend (String, String, String) -> com.silencelen.huginn.data.QueueEditResult)? = null,
    onHeldText: (suspend (String) -> String)? = null,
    answeringQuestion: Boolean = false,
    /** The hoisted question-card drafts and setter — persistence across tabs/chats. */
    questionDrafts: Map<String, QuestionDraft> = emptyMap(),
    queuedDrafts: QueuedDraftBook? = null,
    /** Puts the words of a message that is taken back into the session's text field. */
    onTakeBack: ((String, String) -> Unit)? = null,
    onQuestionDraft: (String, QuestionDraft) -> Unit = { _, _ -> },
    /** A background agent's waiting permission requests (appd 3.20), drawn as cards above the composer. */
    agentRequests: List<com.silencelen.huginn.data.AgentRequest> = emptyList(),
    agentRequestNotes: Map<String, String> = emptyMap(),
    agentRequestAnswering: Set<String> = emptySet(),
    onAnswerAgentRequest: (com.silencelen.huginn.data.AgentRequest, Boolean) -> Unit = { _, _ -> },
    /** Drawn right above the message box of the conversation: the buddy, while it looks over that. See [SessionConversation]. */
    overMessage: @Composable (LazyListState, MutableInteractionSource, free: Boolean) -> Unit = { _, _, _ -> },
) {
    // The tab index in the form the shared rules reason about, so "which face is
    // showing" is answered the same way here as it is on the desktop rather than
    // by a `tab == 1` written out per render site.
    val face = SessionFace.ofTabIndex(tab)
    Column(Modifier.fillMaxSize()) {
        // Resolved BEFORE the strip, because the strip needs it: the Screen tab
        // carries a dot while a question is waiting on another face. That is the
        // other half of the link bar below — a bar scrolls out of view, a tab
        // never does.
        val rawPrompt = screen?.prompt
        val readablePrompt = rawPrompt?.takeUnless { PromptGate.paneOnlyMultiQuestion(it) }
        val degradedAsk = screen?.ask
            ?: rawPrompt?.takeIf { PromptGate.paneOnlyMultiQuestion(it) }?.asMultiPartSteer()
        val planPending = screen?.planPending
        // The registry's bound request, when there is one: the compact card's
        // question (2026-10-23). Null keeps the link bar.
        val cardQuestion = PromptGate.cardQuestion(screen?.questions.orEmpty())
        val hasQuestion = PromptGate.hasQuestion(readablePrompt, degradedAsk, planPending, screen?.questions.orEmpty())
        // ⚠ THE HISTORY LOADING LINE LIVES IN THE HEADER (F3, the desktop's E20):
        // "we should have the loading bar live inside the top predefined header, so
        // whether its there or not it doesnt effect the chat." Drawn over the
        // header's own bottom edge, the context strip's last pixels, so the header
        // is the same height with it or without it; over the list it covered the
        // rows the reader had just opened onto. The Conversation face's load only:
        // the stream on screen, the session's or a picked agent's.
        val headerLoad = when {
            tab != 0 -> EarlierLoad.IDLE
            selectedStream != null -> agentHistoryLoad
            else -> historyLoad
        }
        if (!typingInLowWindow()) SessionHeaderFrame(headerLoad) {
        WholeWordTabs(
            words = SESSION_TABS,
            selected = tab,
            onSelect = onTab,
            marked = 1,
            mark = if (PromptGate.screenTabDot(hasQuestion, face, bound = cardQuestion != null)) ({ TabAttentionDot(true) }) else null,
        )
        SessionControls(
            // The pane reports the CURRENT model and mode; the transcript only
            // knows what the last completed turn used, so a just-issued /model
            // change would otherwise leave the control showing the old value.
            // Both of these carry a version; neither is a bare family name.
            model = screen?.liveModel ?: transcript?.modelDisplay,
            effort = transcript?.effort,
            permissionMode = screen?.liveMode ?: transcript?.permissionMode,
            models = models,
            // Slash commands go in as a submitted line, exactly as typed by hand.
            onCommand = { onSendText(it, true) },
            onCycleMode = { onSendKeys(listOf("BTab")) },
            sessionName = name,
            contextPercent = screen?.contextPercent,
            // The status line's readings (appd 3.14.0) for the card behind the
            // meter; each null on an older daemon, where the percent is all there is.
            contextFacts = ContextCardFacts(
                usage = screen?.context,
                contextPercent = screen?.contextPercent,
                model = screen?.model ?: screen?.liveModel ?: transcript?.modelDisplay,
                effort = screen?.effort ?: transcript?.effort,
                fast = screen?.fast,
            ),
            contextSource = contextSource,
            fast = screen?.fast,
            onFast = onFast,
            fastAsked = fastAsked,
            onFastSettled = onFastSettled,
            compacting = screen?.compacting ?: false,
            // What the limit has already done to this session, and what it will
            // do when the window resets. Both read as facts about THIS session
            // rather than as settings, which is why they sit beside the model
            // chip: a session laddered to opus is showing a model nobody chose,
            // and without the mark there is nothing on screen to say who did.
            sessionHeadroom = sessionHeadroom,
            headroom = headroom,
            nowMs = nowMs,
            onAutoResume = onAutoResume,
        )
        }
        Box(Modifier.weight(1f)) {
            if (tab == 2) {
                overviewPane()
            } else if (tab == 0) {
                // The question surface, gated like the desktop's and — since the
                // owner's decision 23 — a ONE-LINE BAR rather than a card. The
                // cards were 290-330dp for a five-option question and only some
                // prompt types could be answered from them; the pane answers all
                // of them, so the bar steers there instead.
                val questionVisible = PromptGate.visible(hasQuestion = hasQuestion, face = face)
                SessionConversation(
                    name = name,
                    page = transcript,
                    error = transcriptError,
                    streamItems = streamItems,
                    selectedStream = selectedStream,
                    onSelectStream = onSelectStream,
                    streamsExpanded = streamsExpanded,
                    onToggleStreamsExpanded = onToggleStreamsExpanded,
                    agentPage = agentPage,
                    streamsSupported = streamsSupported,
                    streamNote = streamNote,
                    agentHistoryLoad = agentHistoryLoad,
                    onLoadEarlierAgent = onLoadEarlierAgent,
                    agentDetachedAt = agentDetachedAt,
                    agentHistoryLater = agentHistoryLater,
                    onLoadLaterAgent = onLoadLaterAgent,
                    onAgentReading = onAgentReading,
                    onAgentBackToLatest = onAgentBackToLatest,
                    sessionHeadroom = sessionHeadroom,
                    // Through the gate rather than straight from the pane: this
                    // face draws the bar, the Screen face does not, and the rule
                    // that decides is the one the desktop reads too. A plan
                    // approval carries no question text of its own, so it reaches
                    // the bar as BLANK — which is a pending question with nothing
                    // readable, not the absence of one.
                    questionText = if (!questionVisible) null
                    else readablePrompt?.question ?: degradedAsk?.question ?: "",
                    // The compact card's question, when the registry binds one and
                    // this face may draw it; the bar is drawn instead otherwise.
                    cardQuestion = if (questionVisible) cardQuestion else null,
                    onAnswerQuestion = onAnswerQuestion,
                    questionEnd = questionEnd, answeringQuestion = answeringQuestion,
                    onCloseEnd = onCloseEnd,
                    wholePlan = wholePlan,
                    onChangeHeld = onChangeHeld,
                    onHeldText = onHeldText,
                    questionDrafts = questionDrafts,
                    queuedDrafts = queuedDrafts,
                    onTakeBack = onTakeBack,
                    onQuestionDraft = onQuestionDraft,
                    agentRequests = agentRequests,
                    agentRequestNotes = agentRequestNotes,
                    agentRequestAnswering = agentRequestAnswering,
                    onAnswerAgentRequest = onAnswerAgentRequest,
                    onOpenScreen = { onTab(1) },
                    quickActions = quickActions,
                    onSelectionAction = onSelectionAction,
                    queueNote = queueNote,
                    draftNotice = draftNotice,
                    onDismissDraftNotice = onDismissDraftNotice,
                    wrapUpNotice = wrapUpNotice,
                    onDismissWrapUpNotice = onDismissWrapUpNotice,
                    polledQueue = polledQueue,
                    onDeleteQueued = onDeleteQueued,
                    onEditQueued = onEditQueued,
                    side = screen?.side,
                    onDismissSide = onDismissSide,
                    spinner = screen?.spinner,
                    suggestions = suggestions,
                    micGranted = micGranted,
                    onRequestMic = onRequestMic,
                    draft = draft,
                    onDraft = onDraft,
                    onSendText = onSendText,
                    onInterrupt = onInterrupt,
                    working = working,
                    onCopy = onCopy,
                    hasEarlier = hasEarlier,
                    historyLoad = historyLoad,
                    onLoadEarlier = onLoadEarlier,
                    historyReveal = historyReveal,
                    historyStays = historyStays,
                    onHistoryRevealed = onHistoryRevealed,
                    historyMissed = historyMissed,
                    onHistoryNotShown = onHistoryNotShown,
                    personIndex = personIndex,
                    historyDetachedAt = historyDetachedAt,
                    onJumpTo = onJumpTo,
                    onReading = onReading,
                    onBackToLatest = onBackToLatest,
                    historyLater = historyLater,
                    onLoadLater = onLoadLater,
                attachments = attachments,
                onAttach = onAttach,
                onAttachFile = onAttachFile,
                onRemoveAttachment = onRemoveAttachment,
            onPasteImage = onPasteImage,
                pads = pads,
                padRefId = padRefId,
                onPadRef = onPadRef,
                overMessage = overMessage,
            )
            } else {
                // On this tab the pane poll follows every frame; behind it, a second
                // per frame (PanePace). Lifecycle-gated like the Overview's report.
                LifecycleStartEffect(name) {
                    onScreenTab(true)
                    onStopOrDispose { onScreenTab(false) }
                }
                TerminalScreen(
                    session = name,
                    screen = screen,
                    scrollback = scrollback,
                    loadingScrollback = loadingScrollback,
                    onLoadScrollback = onLoadScrollback,
                    draft = draft,
                    onDraft = onDraft,
                    fontScale = fontScale,
                    onFontScale = onFontScale,
                    onGeometry = onGeometry,
                    onSendText = onSendAtScreen,
                    draftNotice = draftNotice,
                    onDismissDraftNotice = onDismissDraftNotice,
                    onSendKeys = onSendKeys,
                    onLive = onLive,
                    onLiveMode = onLiveMode,
                    micGranted = micGranted,
                    onRequestMic = onRequestMic,
                    onForceResize = onForceResize,
                )
            }
        }
    }
}

@Composable
private fun SessionConversation(
    name: String,
    page: TranscriptPage?,
    error: String?,
    streamItems: List<StreamPicker.Item> = emptyList(),
    selectedStream: String? = null,
    onSelectStream: (String?) -> Unit = {},
    streamsExpanded: Boolean = false,
    onToggleStreamsExpanded: () -> Unit = {},
    agentPage: TranscriptPage? = null,
    streamsSupported: Boolean = true,
    streamNote: String? = null,
    agentHistoryLoad: EarlierLoad = EarlierLoad.IDLE,
    onLoadEarlierAgent: (retry: Boolean) -> Unit = {},
    agentDetachedAt: Long? = null,
    agentHistoryLater: EarlierLoad = EarlierLoad.IDLE,
    onLoadLaterAgent: (retry: Boolean) -> Unit = {},
    onAgentReading: (Boolean) -> Unit = {},
    onAgentBackToLatest: () -> Unit = {},
    sessionHeadroom: com.silencelen.huginn.data.SessionHeadroom? = null,
    /**
     * The pending question's text, or null when nothing is pending.
     *
     * BLANK IS A DIFFERENT ANSWER FROM NULL and both are real: a plan approval and
     * an unreadable degraded ask are pending with no text to preview, and they
     * still need the bar.
     */
    questionText: String?,
    /** The registry's bound request this face draws as the compact card; null draws the bar. */
    cardQuestion: com.silencelen.huginn.data.SessionQuestion? = null,
    onTakeBack: ((String, String) -> Unit)? = null,
    onAnswerQuestion: (com.silencelen.huginn.data.SessionQuestion, kotlinx.serialization.json.JsonObject) -> Unit = { _, _ -> },
    questionEnd: QuestionEnd? = null,
    answeringQuestion: Boolean = false,
    onCloseEnd: () -> Unit = {},
    wholePlan: (suspend (com.silencelen.huginn.data.SessionQuestion) -> com.silencelen.huginn.data.WholePlan)? = null,
    onChangeHeld: (suspend (String, String, String) -> com.silencelen.huginn.data.QueueEditResult)? = null,
    onHeldText: (suspend (String) -> String)? = null,
    questionDrafts: Map<String, QuestionDraft> = emptyMap(),
    queuedDrafts: QueuedDraftBook? = null,
    onQuestionDraft: (String, QuestionDraft) -> Unit = { _, _ -> },
    /** A background agent's waiting permission requests (appd 3.20), drawn as cards above the composer. */
    agentRequests: List<com.silencelen.huginn.data.AgentRequest> = emptyList(),
    agentRequestNotes: Map<String, String> = emptyMap(),
    agentRequestAnswering: Set<String> = emptySet(),
    onAnswerAgentRequest: (com.silencelen.huginn.data.AgentRequest, Boolean) -> Unit = { _, _ -> },
    /** Claude Code's own input queue (the /screen poll's), drawn after the transcript. */
    polledQueue: State<com.silencelen.huginn.data.CcQueue?>? = null,
    onDeleteQueued: suspend (String) -> com.silencelen.huginn.data.QueueEditResult =
        { com.silencelen.huginn.data.QueueEditResult.unsupported() },
    onEditQueued: suspend (String, String) -> com.silencelen.huginn.data.QueueEditResult =
        { _, _ -> com.silencelen.huginn.data.QueueEditResult.unsupported() },
    /** Dismiss on the side-question card (`/btw`); see [com.silencelen.huginn.ui.SideQuestionCard]. */
    onDismissSide: suspend (String) -> com.silencelen.huginn.data.SideDismiss =
        { com.silencelen.huginn.data.SideDismiss(reason = "unsupported") },
    /** A side question (`/btw`) open on the pane (the /screen poll's `side`), drawn as a card above the composer. */
    side: com.silencelen.huginn.data.SideQuestion? = null,
    spinner: String?,
    suggestions: List<String>,
    draft: String,
    onDraft: (String) -> Unit,
    onSendText: (String, Boolean) -> Unit,
    micGranted: Boolean,
    onRequestMic: () -> Unit,
    onOpenScreen: () -> Unit = {},
    quickActions: com.silencelen.huginn.data.QuickActions? = null,
    onSelectionAction: (SelectionAction, String) -> Unit = { _, _ -> },
    queueNote: String? = null,
    draftNotice: String? = null,
    onDismissDraftNotice: () -> Unit = {},
    wrapUpNotice: String? = null,
    onDismissWrapUpNotice: () -> Unit = {},
    onInterrupt: () -> Unit,
    working: Boolean,
    onCopy: (String) -> Unit,
    hasEarlier: Boolean = false,
    historyLoad: EarlierLoad = EarlierLoad.IDLE,
    onLoadEarlier: (retry: Boolean) -> Unit = {},
    historyReveal: Reveal? = null,
    /** Back where it was left, further up than its newest. */
    historyStays: Boolean = false,
    onHistoryRevealed: (Reveal) -> Unit = {},
    historyMissed: Reveal? = null,
    onHistoryNotShown: (Reveal) -> Unit = {},
    personIndex: com.silencelen.huginn.data.PersonIndex? = null,
    historyDetachedAt: Long? = null,
    onJumpTo: (Long) -> Unit = {},
    onReading: (Boolean) -> Unit = {},
    onBackToLatest: () -> Unit = {},
    historyLater: EarlierLoad = EarlierLoad.IDLE,
    onLoadLater: (retry: Boolean) -> Unit = {},
    attachments: List<AttachChipItem> = emptyList(),
    onAttach: (List<android.net.Uri>) -> Unit = {},
    onAttachFile: (List<android.net.Uri>) -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onPasteImage: () -> Unit = {},
    pads: List<com.silencelen.huginn.data.Scratchpad> = emptyList(),
    padRefId: String? = null,
    onPadRef: (String?) -> Unit = {},
    /**
     * Something of its own right above the message box, given the list over it, where its own drags of that
     * list are told, and whether that place is free: with a card, a verb bar or a question there it is not.
     */
    overMessage: @Composable (LazyListState, MutableInteractionSource, free: Boolean) -> Unit = { _, _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    // WHAT IS SELECTED, hoisted out of the gesture so the rule "which verbs does
    // this selection deserve" is `:core`'s ([SelectionMode.actions]) and asserted,
    // rather than living inside a lambda where nothing can reach it.
    var selection by remember(name) { mutableStateOf(SelectionMode.NONE) }
    // Back exits the selection before it leaves the session — the same contract as
    // every other transient surface on this phone.
    androidx.activity.compose.BackHandler(enabled = selection.active) {
        selection = SelectionMode.NONE
    }

    // ⚠ P-06 / P-07. What the PLATFORM has selected, recorded by the gated
    // toolbar as it changes — the only handle an Android client has on a
    // `SelectionContainer`'s text, since the registrar and manager are internal.
    // See `NativeSelection`, which also explains why reading it costs a clipboard
    // round trip.
    val nativeSelection = remember { NativeSelection() }
    val selectionReset = rememberSelectionReset()
    val textToolbarGate = rememberGatedTextToolbar(selection.active, nativeSelection)
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val clipRead: () -> String? = { clipboard.getText()?.text }
    val clipWrite: (String) -> Unit = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(it)) }

    // WHICH STREAM this body is showing. The main page goes on ticking
    // underneath either way: reading an agent is looking more closely at a
    // session that is still going, not leaving it.
    val onAgent = selectedStream != null
    val shown = if (onAgent) agentPage else page
    val shownError = if (onAgent) streamNote else error

    // INSIDE a picked agent's stream every event is that agent's, so the
    // sidechain indent and its "subagent" marker say nothing — exactly as the
    // folded card already does once it is opened. Flattened here rather than in
    // `:ui` because it is a property of WHICH stream is on screen, not of the row.
    // The session's queued messages laid over the transcript, ONE bubble each
    // (QueuedEdits.withQueued: the transcript already draws a waiting message,
    // the queue lends it its id); never on an agent's stream.
    // The polled queue is READ from the shell's state, never written in while this
    // composes (F2: that composed the conversation twice for every pane frame).
    val queuedMessages = rememberQueuedMessages(
        name, chat = false, onDelete = onDeleteQueued, onEdit = onEditQueued, polled = polledQueue, book = queuedDrafts,
        onTakeBack = onTakeBack, onChange = onChangeHeld, onWhole = onHeldText,
    )
    val shownQueue = queuedMessages.queue
    val events = remember(shown?.events, onAgent, shownQueue) {
        val raw = shown?.events ?: emptyList()
        if (onAgent) raw.map { if (it.sidechain) it.copy(sidechain = false) else it }
        else QueuedEdits.withQueued(raw, shownQueue)
    }
    // Grouped so a fan-out reads as delegated units instead of drowning the
    // main thread; recomputed only when the events actually change.
    val rows = remember(events, shown?.cut) { TranscriptGroups.group(events, shown?.cut == true) }
    val rowKeys = remember(rows) { TranscriptGroups.keys(rows) }
    // The top of the list pages back BY ITSELF (`:ui` EarlierHistory): no button,
    // a slim line over the list while a page loads, and a quiet retry row only
    // after a failure — the one item above the rows.
    val stripHasEarlier = if (onAgent) (shown?.windowStart ?: 0L) > 0L else hasEarlier
    val stripLoad = if (onAgent) agentHistoryLoad else historyLoad
    // An agent's stream is a window like the conversation's: pages below a detached
    // one, its own retry rows, and "Jump to latest" for its own tail.
    val laterLoad = if (onAgent) agentHistoryLater else historyLater
    val detachedAtShown = if (onAgent) agentDetachedAt else historyDetachedAt
    val onLoadOlder = if (onAgent) onLoadEarlierAgent else onLoadEarlier
    val onLoadNewer = if (onAgent) onLoadLaterAgent else onLoadLater
    val headerItems = earlierLead(stripLoad)
    val followKey = if (onAgent) "$name/$selectedStream" else name
    // Which subagent cards are open, held by their events above the list (OpenCards), so a card that
    // merges with a page landing above, or loses its first events, stays open under the reader.
    // Per SESSION, not per stream: a visit to an agent's tab (which has no cards) keeps them.
    val openCards = androidx.compose.runtime.saveable.rememberSaveable(name, saver = OpenCards.Saver) { OpenCards() }
    // A row the ruler asked for is the reader taking the list, as a drag is.
    val followScrolls = remember(followKey) { mutableStateOf(0) }

    // Revision keys on nextOffset, which strictly increases as transcript bytes
    // arrive. Event COUNT is useless here: the retained window is capped, so on a
    // long session it stops changing and following would silently stop with it.
    //
    // ⚠ THE SHARED LATCH (`:ui` Follow.kt), not the phone's old copy: the work
    // strip above the list, and the suggestions and question bar below it, come
    // and go after the jump to the newest, and only the shared one keeps the
    // newest message in view when they do. See ChatScreen.
    // A mouse on Android can drag the ruler's band, which moves the list with no
    // list event: the latch is handed those drags too.
    val bandDrags = remember(followKey) { androidx.compose.foundation.interaction.MutableInteractionSource() }
    // They read further up as this was left for something it is behind, and the list is back where it stood. Another tab
    // of the session leaves without that: the list begins anew then, and at its beginning is the oldest of it.
    var readingUp by androidx.compose.runtime.saveable.rememberSaveable(followKey) { mutableStateOf(false) }
    val listIsBack = remember(followKey) { readingUp }
    val reading = rememberReading(listState, followKey)
    val follow = FollowNewest(
        listState = listState,
        reading = reading,
        itemCount = rows.size + headerItems,
        revision = tailRevision(shown?.nextOffset, events.size, events.lastOrNull()?.text?.length, QueuedEdits.followMark(events), queuedMessages.says),
        // Keyed by STREAM as well as session: switching streams is a different
        // conversation arriving, and following the old one's tail position into
        // it would land wherever the byte counts happened to line up.
        key = followKey,
        scrolls = followScrolls,
        // The window's start moving BACK is an earlier page landing above the
        // reader: that growth is history, not news (Follow.arrived, bug 6). Moving
        // forward it is the followed tail trimming its oldest rows: news
        // (Follow.prepended). A page landing below a detached window moves its end.
        prepends = shown?.windowStart,
        appends = detachedAtShown,
        scrollbar = bandDrags,
        writing = queuedMessages.writing(rows, rowKeys, headerItems),
        stays = listIsBack && !onAgent && historyStays,
    )
    LaunchedEffect(follow.following) { readingUp = !follow.following }
    EarlierHistory(
        listState = listState,
        key = followKey,
        rows = rows,
        lead = headerItems,
        windowStart = shown?.windowStart,
        hasEarlier = stripHasEarlier,
        load = stripLoad,
        onLoad = { onLoadOlder(false) },
        reveal = if (onAgent) null else historyReveal,
        onRevealed = onHistoryRevealed,
        onMissed = onHistoryNotShown,
        scrolls = followScrolls,
        // Below a detached window the next newer page loads as the reader nears its bottom.
        hasLater = detachedAtShown != null,
        later = laterLoad,
        onLoadLater = { onLoadNewer(false) },
    )
    // While the reader is not following the tail, the rows they read are never
    // trimmed under them (D3b, HistoryWindow); an agent's stream is another window
    // with the same rule, and the stream not on screen follows its tail.
    // Reported again once a ruler jump's row is shown: the jump counted as reading.
    // Only the conversation's list takes that row; an agent's reports never wait for it.
    val revealing = !onAgent && historyReveal != null
    LaunchedEffect(follow.following, onAgent, revealing) {
        if (!revealing) {
            onReading(!onAgent && !follow.following)
            onAgentReading(onAgent && !follow.following)
        }
    }
    val detachedNow by rememberUpdatedState(detachedAtShown)
    val itemCountNow by rememberUpdatedState(rows.size + headerItems)

    // ⚠⚠ THE COLUMN PAYS THE KEYBOARD, not the composer row (2026-11-03). Paid
    // on the row, the card above was capped from the column's full height and
    // the two overflowed it: with an "Other…" field focused, the field, its
    // Answer button and the composer were all laid out under the keyboard and
    // typing went in blind. See `keyboardPadding` and ComposerStack below.
    Column(Modifier.fillMaxSize().keyboardPadding()) {
        // What the session is doing RIGHT NOW, as ONE sentence above the input box. The
        // transcript stays silent until whole blocks complete, so without this the
        // conversation looked dead exactly when the most was happening — right
        // after sending a message. Shown while the turn runs, and ALSO while
        // background work continues after it — a session blocked on a
        // twenty-minute build used to read as stalled from here.
        //
        // ⚠ ONE SENTENCE, NOT A CONTROL (12-05): "the status bar should only show
        // the main sentence line like 'waiting for 4 background agents to finish'
        // 'crafting response, etc.'" The agents, shells and "x of x agents" rows
        // it used to carry, and the sheet it opened, repeated the pills above it,
        // and its growing with them was part of the shift on open.
        //
        // The pane's spinner is trusted only while the session is actually
        // working: the TUI keeps rows in its persistent footer after a run ends,
        // and the hook state knows better.
        val paneSpinner = if (working) spinner else null
        val bgWork = page?.tasks?.isNotEmpty() == true || (page?.bgAgents ?: 0) > 0
        val showWorkStrip = working || bgWork
        // THE SECONDARY ROW (PR 4): the stream picker, a band under the context
        // strip that exists only when there are streams to pick between. The work
        // line has its own place since F3c, over the list's bottom edge (below).
        //
        // OVER everything else in this tab, including the empty states: a picked
        // agent that has written nothing yet must still offer the way back to
        // Main, and a strip that disappears with the content is a trap.
        val showStreams = streamItems.size > 1 || (!streamsSupported && streamNote != null)
        // ⚠ LAID OVER THE CONVERSATION, NEVER ABOVE IT (F3, the desktop's E20). The
        // pills come with the agents list, which is asked for only once the history
        // has answered: in a row ABOVE the list they arrived under a reader already
        // reading and pushed every row down, and the work line pushed again each
        // time a turn started or ended. Over the list's top edge they move
        // nothing; the list keeps [conversationBandRoom] above its first row at all
        // times, so at the very top of a conversation the band never covers a row.
        //
        // ⚠ THE WORK LINE SITS ABOVE THE INPUT BOX (F3c, 12-06: "lets also move the
        // status line on mobile back to above the chat input box like it is on
        // desktop"): over the list's BOTTOM edge, just above the chips and the
        // composer, as the desktop's since F5b; nothing is drawn while there is
        // nothing to say. The list keeps [workLineRoom] below its last row ONLY
        // WHILE THE LINE IS DRAWN (F5d, 12-06: "margin only while it shows"): idle,
        // the last row sits right above the chips. A change of the list's height
        // (the chips, the composer growing, the keyboard) or of that room is the
        // shared latch's: while the reader follows, FollowNewest puts the end back
        // in view (the last lines move by about a line as the line comes); a reader
        // higher up keeps the row they read.
        val bandRoom = conversationBandRoom()
        val lineHeight = workLineRoom()
        val lineRoom = if (showWorkStrip) lineHeight else 0.dp
        // The ruler (D3b): a tick per message of the person over the whole
        // conversation, a finger's strip to scrub; none from an older daemon.
        // The phone draws no scroll bar of its own beside it.
        val rulerIndex = personIndex?.takeIf { RulerMarks.shows(it, onAgent) }
        val ruler: (@Composable () -> Unit)? = if (shown == null || rulerIndex == null) null else {
                {
                    ConversationRuler(
                        index = rulerIndex,
                        rows = rows,
                        lead = headerItems,
                        start = shown.windowStart,
                        end = historyDetachedAt ?: shown.nextOffset,
                        listState = listState,
                        touch = true,
                        onJump = { onJumpTo(it.at) },
                        following = follow.following,
                        bandDrags = bandDrags,
                        // The strip sits in Android's right-edge back gesture: a drag along
                        // it is the ruler's, not a Back (API 29+; nothing below that).
                        modifier = Modifier.systemGestureExclusion(),
                    )
                }
            }

        // ⚠ THE WEIGHT LIVES ON THE PLAIN FRAME, never on the SelectionContainer.
        // Handed it directly, the scroll area takes the whole remaining height
        // and the composer is laid out past the bottom edge and clipped away —
        // a screen with no way to type into it, and nothing in the logs. The
        // desktop learned this at ChatView.kt:314 and SessionView.kt:278; the
        // phone's first SelectionContainer inherits it rather than rediscovers.
        //
        // The ruler's lane is the conversation's from the first frame (F3): the
        // index lands after the first page, and a lane that opened then narrowed
        // the list under the reader and re-wrapped every row.
        ConversationFrame(
            ruler = ruler,
            rulerRoom = if (onAgent) 0.dp else RULER_TOUCH_WIDTH,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
        when {
            shownError != null && shown == null ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        if (onAgent) "Nothing from this helper yet" else "No conversation yet",
                        // The mapping is written by a hook that fires on the first
                        // prompt, so a brand-new session genuinely has nothing here.
                        shownError,
                    )
                }
            shown == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp)
            }
            else -> Box(Modifier.fillMaxSize()) {
              // ⚠⚠ THE GATED TOOLBAR IS PROVIDED **OUTSIDE** THE SelectionContainer.
              // It was inside for 3.1.1 through 3.5.0 and did nothing at all:
              // SelectionContainer reads `LocalTextToolbar.current` in its OWN
              // composition scope — `manager.textToolbar = LocalTextToolbar.current`,
              // before it ever invokes its content lambda — so a value provided
              // among its children is provided to nobody. The walk on the owner's
              // Fold caught the result: one long press, Android's Copy / Select all
              // floating over the conversation AND the app's five verbs below it.
              // Transcript only: the composer below is a text field and keeps its
              // own toolbar, which is the only one it has.
              androidx.compose.runtime.CompositionLocalProvider(
                  androidx.compose.ui.platform.LocalTextToolbar provides textToolbarGate,
              ) {
              // ⚠⚠ THE ONLY WAY TO DROP A SELECTION (P-06). `SelectionContainer`'s
              // public overload takes a modifier and its content and nothing
              // else; the one that carries the selection and an
              // `onSelectionChange` is internal, and so is the registrar. Keying
              // the container disposes its manager and composes a fresh one,
              // which is a selection that no longer exists. The list state is
              // hoisted outside, so the scroll survives, and this only fires on a
              // deliberate dismissal.
              androidx.compose.runtime.key(selectionReset.value) {
              androidx.compose.foundation.text.selection.SelectionContainer {
                androidx.compose.runtime.CompositionLocalProvider(
                    // Which session's folder the host may search when an answer
                    // names an image by a relative path (appd 3.3.0 `?session=`).
                    LocalImageSession provides name,
                    // The long-press seam. Provided AROUND THE TRANSCRIPT ONLY —
                    // the composer and the controls above are not rows and must
                    // not grow a gesture that selects them.
                    LocalTranscriptSelection provides TranscriptSelectionHost { text, at ->
                        selection = SelectionMode.begin(text, rowTimeWords(at))
                    },
                    // Edit / Delete on the queued bubbles (QueuedEdits decides when).
                    LocalQueuedMessages provides queuedMessages,
                    // Open subagent cards, held by their events: one stays open when a page merges with it.
                    LocalOpenCards provides openCards,
                    LocalPlanOnCard provides cardQuestion?.planShownWhole(ask = wholePlan != null),
                ) {
              LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().keepsReading(reading),
                // The band's room above the first row whether or not it is shown
                // (it never changes, so nothing moves: F3), and the work line's
                // below the last only while the line is (F5d).
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 14.dp, end = 14.dp, top = 8.dp + bandRoom, bottom = 4.dp + lineRoom,
                ),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                // The conversation IS the history, and it pages back by itself
                // as the reader nears the top; this row shows only after a page
                // failed (see EarlierHistory).
                earlierRetryRow(stripLoad) { onLoadOlder(true) }
                items(rows.size, key = { rowKeys[it] }) { i ->
                    // PROVIDED AT THE ROW, not around the screen. The LimitNotice
                    // row is the only thing that reads it, TranscriptEventItem is
                    // called from four places across two shells, and threading a
                    // nullable through all of them to reach one row that most
                    // transcripts never contain is the trade the composition local
                    // exists to avoid.
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalSessionHeadroom provides sessionHeadroom,
                    ) {
                        TranscriptRowItem(rows[i], onCopy)
                    }
                }
                laterRetryRow(laterLoad) { onLoadNewer(true) }
                if (!onAgent) item(key = "queued-notes") { QueuedEditNotes(queuedMessages, onCopy) }
              }
                }
              }
              }
              }
              // The EARLIER page's line is in the session's header (F3); the later
              // page's stays over the bottom of the list, which moves nothing either.
              LaterLoadingLine(laterLoad)
            }
        }
        if (showStreams) {
            ConversationBand {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth()) {
                        StreamPickerRow(
                            items = streamItems,
                            selected = selectedStream,
                            onPick = onSelectStream,
                            enabled = streamsSupported,
                            note = streamNote.takeIf { !streamsSupported },
                            expanded = streamsExpanded,
                            onToggleExpanded = onToggleStreamsExpanded,
                        )
                    }
                }
            }
        }
        // Over the list's bottom edge, just above the chips and the input box (F3c).
        if (showWorkStrip) {
            ConversationFoot {
                WorkLine(
                    // The spinner's words while a turn runs; else the
                    // background sentence (the desktop's status bar's one).
                    WorkSummary.sentence(
                        spinner = paneSpinner,
                        working = working,
                        tasks = page?.tasks ?: emptyList(),
                        bgAgents = page?.bgAgents ?: 0,
                        live = working || bgWork,
                        asks = questionText != null || cardQuestion != null,
                    ),
                    // Background work alone gets the quiet dot, not the pulse.
                    live = working && questionText == null && cardQuestion == null,
                )
            }
        }
        if (shown != null) {
              JumpMissedLine(if (onAgent) null else historyMissed)
              // The shared pill, floating over the list's bottom edge (`:ui`
              // Follow.kt): "Back to bottom" while scrolled up, "New messages"
              // once something landed below. Same scrollToNewest as the latch.
              // Detached (a ruler jump far back, or history read past the window's
              // ceiling), the pill reads "Jump to latest" and the tail is read afresh
              // before the same landing as the latch.
              val detached = detachedAtShown != null
              // Lifted by the work line's room, so it never lies over the line (F3c).
              BackToBottomPill(follow.away, follow.unseen, modifier = Modifier.padding(bottom = lineRoom), detached = detached && !follow.open) {
                  if (detached) { if (onAgent) onAgentBackToLatest() else onBackToLatest() }
                  scope.launch {
                      if (detached) withTimeoutOrNull(BACK_TO_LATEST_WAIT_MS) { snapshotFlow { detachedNow }.first { it == null } }
                      withFrameNanos { }
                      listState.scrollToNewest(itemCountNow, animate = !detached)
                  }
              }
        }
        }

        // Suggested next messages, at the turn boundary only. A live prompt's
        // buttons outrank them, typing dismisses them, and tapping one FILLS the
        // composer rather than sending — a suggestion is a draft, not a decision.
        // ⚠ THE SHARED ROW, not a fourth hand-written copy of it. This one was
        // its own Row with no width cap, which inside a horizontal scroll means
        // no cap at all: the second suggestion started 102 px from the right edge
        // of the owner's 1080 px screen. SuggestionChips is what both desktop
        // surfaces already draw, and the cap lives there once.
        if (suggestions.isNotEmpty() && questionText == null && cardQuestion == null && !working && draft.isBlank()) {
            SuggestionChips(suggestions, onPick = onDraft)
        }
        Box(Modifier.reaching(LINK_BAR_GAP * 2)) {
            overMessage(
                listState, bandDrags,
                agentRequests.isEmpty() && cardQuestion == null && questionText == null && (onAgent || side == null) && !selection.active,
            )
        }

        // THE QUESTION IS A LINE NOW (owner decision 23, 2026-09-15), where three
        // full cards used to stack: the prompt card, the degraded ask and the plan
        // approval. On a 360dp phone a five-option question filled the screen, and
        // the buttons only ever handled some prompt types. The Screen tab handles
        // all of them, so the bar hands the reader over — and the Screen tab's dot
        // says so from the strip while this scrolls.
        //
        // WHAT DID NOT CHANGE: `vm.answerPrompt` / `answerPromptMulti` and the
        // daemon's `/answer` route, and the lock-screen notification buttons that
        // call them for a single bounded question. This is presentation.
        //
        // AND THE CARD IS BACK FOR A BOUND REQUEST (2026-10-23, decision 23
        // re-opened): Claude Code 2.1.306 answers a parked request whole through
        // its own hook, so the compact card finishes every shape the daemon's
        // registry binds — on this face only, never over the Screen tab.
        //
        // A photo alone is a complete message here too; the send path builds the
        // marker text when the draft is blank.
        val canSend = draft.isNotBlank() || attachments.any { it.state != AttachChipState.FAILED }
        // ⚠⚠ MEASURED FROM THE BOTTOM UP (ComposerStack): the composer first,
        // then the verbs bar, then the card inside what is left above them. The
        // card used to take 0.7 of the column before the composer was measured,
        // and the composer got the remainder — a sliver with the keyboard up.
        ComposerStack(
            card = {
              // ⚠ STACKED, NEVER A PLAIN COLUMN (2026-12-04): a Column gave the first
              // card all of the room and cut an agent request's long command at its
              // bottom edge, Allow and Deny under it and nothing to scroll. PinnedCards
              // hands every card the whole room (each scrolls inside it) and scrolls
              // the stack when they are taller together.
              PinnedCards {
                // A BACKGROUND AGENT's requests first: they have no dialog on the
                // pane, so nothing else on screen can answer them (appd 3.20).
                if (agentRequests.isNotEmpty()) {
                    var nowMs by remember { mutableLongStateOf(com.silencelen.huginn.data.ServerClock.app.nowMs()) }
                    LaunchedEffect(agentRequests) {
                        while (true) { nowMs = com.silencelen.huginn.data.ServerClock.app.nowMs(); delay(15_000) }
                    }
                    agentRequests.forEach { r ->
                        AgentRequestCard(
                            request = r,
                            answering = r.id in agentRequestAnswering,
                            note = agentRequestNotes[r.id],
                            nowMs = nowMs,
                            onAnswer = { allow -> onAnswerAgentRequest(r, allow) },
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                // Another question can stand beside it, one that waited behind it or that only the terminal has; the one that is over cannot.
                questionEnd?.let { Box(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) { QuestionEndCard(it, onClose = onCloseEnd) } }
                if (cardQuestion != null && cardQuestion.cardKey == questionEnd?.key) Unit
                else if (cardQuestion != null) {
                    // The card scrolls inside a height cap so a tall question's
                    // lower options and its OWN answer buttons stay reachable
                    // (owner, 2026-10-26). The stack hands this box the card's
                    // whole cap (CardRoom), so the card fills it rather than
                    // taking a share of it again.
                    BoxWithConstraints(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                        // A focused "Other…" field comes into view with its
                        // Answer button under it, here and when the keyboard
                        // shrinks the card (FieldInView).
                        RoomBelowFocused {
                            QuestionCard(
                                question = cardQuestion,
                                answering = answeringQuestion,
                                maxHeight = if (constraints.hasBoundedHeight) this@BoxWithConstraints.maxHeight
                                else androidx.compose.ui.unit.Dp.Unspecified,
                                draft = questionDrafts[cardQuestion.cardKey] ?: QuestionDraft.of(cardQuestion),
                                onDraft = { onQuestionDraft(cardQuestion.cardKey, it) },
                                onAnswer = { body -> onAnswerQuestion(cardQuestion, body) },
                                nowMs = rememberCardClock(cardQuestion.cardKey),
                                onOpenScreen = onOpenScreen,
                                wholePlan = wholePlan,
                            )
                        }
                    }
                } else {
                    QuestionLinkBar(
                        question = questionText,
                        onOpenScreen = onOpenScreen,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = LINK_BAR_GAP),
                    )
                }
                // A SIDE QUESTION (`/btw`) open on the pane, last, right above the
                // composer: Claude Code shows it in an overlay only, so this card is
                // the Conversation tab's only view of it, and it goes when the
                // overlay does (appd's `side`).
                com.silencelen.huginn.ui.SideQuestionCard(
                    side = if (onAgent) null else side,
                    onDismiss = onDismissSide,
                    onOpenScreen = onOpenScreen,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    key = name,
                )
              }
            },
            // The long-press verbs, ABOVE the composer and below everything else, so
            // the text being acted on stays visible while the verb is chosen.
            bar = {
                SelectionActionBar(
                    mode = selection,
                    actions = quickActions,
                    // ⚠⚠ P-07. THE VERB ACTS ON WHAT IS HIGHLIGHTED. A long press lights
                    // one word and handed the bar the WHOLE row, so `pong-` lit and
                    // `> pong-one` staged; on a paragraph, one word lit and the whole
                    // block quoted. When the platform is holding a selection its text
                    // wins; with none — the plain long-press — the row is still the scope.
                    onAct = { action, text ->
                        onSelectionAction(action, nativeSelection.read(clipRead, clipWrite, keepOnClipboard = false) ?: text)
                        selection = SelectionMode.NONE
                        selectionReset.bump()
                    },
                    onCopy = {
                        onCopy(nativeSelection.read(clipRead, clipWrite, keepOnClipboard = true) ?: it)
                        selection = SelectionMode.NONE
                        selectionReset.bump()
                    },
                    // ⚠⚠ P-06. THE X NOW CANCELS EVERYTHING THE PRESS STARTED. It used to
                    // take the app's bar down and leave the word highlighted, both amber
                    // handles on screen and Android's own Copy / Select all popup floating
                    // over the conversation; only tapping empty space cleared it.
                    // `cancelled()` takes down the popup, and the bump re-keys the
                    // SelectionContainer, which is the only way a caller can drop a
                    // selection Compose keeps in an internal manager.
                    onDismiss = {
                        selection = SelectionMode.NONE
                        textToolbarGate.cancelled()
                        selectionReset.bump()
                    },
                )
            },
            composer = {
                // THE SHARED COMPOSER (ui/system/Composer.kt). The send contract is the one
                // this screen always had: Send submits the draft with Enter, Interrupt is
                // Esc and is offered only while working with nothing typed — and a staged
                // attachment keeps Send reachable beside it.
                com.silencelen.huginn.ui.system.Composer(
                    value = draft,
                    onValueChange = onDraft,
                    onSend = { if (canSend) onSendText(draft, true) },
                    placeholder = "Reply in $name",
                    canSend = canSend,
                    // A `!command` runs in the pane's shell, not in Claude (`:core`
                    // ShellMode): the field takes the attention tint and a line says so.
                    // The view model sends the flag from the same rule.
                    shellMode = ShellMode.isShellCommand(draft),
                    // Esc is how you stop Claude at the keyboard; with nothing typed that is
                    // the action this composer should offer.
                    stopInstead = working && draft.isBlank(),
                    onStop = onInterrupt,
                    stopLabel = "Interrupt with Esc",
                    sendAlongsideStop = true,
                    // ONE notice line, above the input row because the row owns the
                    // navigation inset — anything after it is laid out under the bar.
                    // Most consequential first: the message that went in on top of
                    // somebody's draft (D-7), then the held wrap-up (P-19), then the send
                    // queue. None is a failure, so none is in the error ink; dismissing one
                    // uncovers the next.
                    notice = com.silencelen.huginn.ui.system.firstNotice(
                        draftNotice?.let { com.silencelen.huginn.ui.system.ComposerNotice(it, onDismissDraftNotice) },
                        wrapUpNotice?.let { com.silencelen.huginn.ui.system.ComposerNotice(it, onDismissWrapUpNotice) },
                        queueNote?.let { com.silencelen.huginn.ui.system.ComposerNotice(it) },
                    ),
                    // The NAVIGATION BAR only: the column above pays the keyboard
                    // (keyboardPadding), and its inset covers the bar while it is up.
                    rowModifier = Modifier.systemNavPadding(),
                    header = {
                        // The page a session's Claude will be pointed at. It reaches the pane
                        // as a PATH — a page holds more than a pane accepts in one paste — so
                        // the run reads it rather than being handed it.
                        // ONLY when one is set — the invitation to attach moved into the
                        // attach button's chooser, which is where "attach" already lives.
                        pads.firstOrNull { it.id == padRefId }?.let { chosen ->
                            ScratchpadRefBadge(
                                pad = chosen,
                                pads = pads,
                                onSelect = onPadRef,
                                modifier = Modifier.padding(start = 8.dp, top = 4.dp),
                            )
                        }
                        AttachChipRow(
                            attachments,
                            onRemoveAttachment,
                            Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp),
                        )
                    },
                    leading = {
                        AttachButton(
                            onPickImages = onAttach,
                            onPickFiles = onAttachFile,
                            onPasteImage = onPasteImage,
                            pads = pads,
                            padRefId = padRefId,
                            onPadRef = onPadRef,
                        )
                        DictationMicButton(
                            micGranted = micGranted,
                            onRequestMic = onRequestMic,
                            onText = { heard -> onDraft(appendDictation(draft, heard)) },
                        )
                    },
                )
            },
        )
    }
}

/** How high the app bar has to be for what stands in it. See [growingBar]. */
class BarHeight { internal var title by mutableIntStateOf(0) }

/** The bar's own height with ordinary letters, and more where what [growingBar] measures needs that: a bar of one height cut its second line. */
@Composable
fun BarHeight.high(least: Dp): Dp = maxOf(least, with(LocalDensity.current) { title.toDp() } + 8.dp)

/** Tells the bar how high this would be with all its lines, whatever room it gets there. */
fun Modifier.growingBar(bar: BarHeight): Modifier = layout { it, limits ->
    bar.title = it.maxIntrinsicHeight(limits.maxWidth)
    it.measure(limits).run { layout(width, height) { placeRelative(0, 0) } }
}

/** Header line shown in the app bar subtitle for a session. */
@Composable
fun SessionSubtitle(page: TranscriptPage?, screen: Screen?) {
    // Why it needs somebody, where that is no question, comes before the four facts: those are on the Overview tab as well.
    val why = SessionNeeds.why(page?.state, page?.needs)
    val bits = if (why != null) listOf(why) else buildList {
        // The readable form, which keeps the version: "Opus 4.8", not "opus".
        (page?.modelDisplay ?: page?.model)?.let { add(it) }
        page?.gitBranch?.let { add(it) }
        page?.permissionMode?.let { add("$it mode") }
        screen?.let { add("${it.width}x${it.height}") }
    }
    if (bits.isEmpty()) return
    Text(
        bits.joinToString("  ·  "),
        style = MaterialTheme.typography.labelSmall,
        color = if (why != null) LocalHuginnColors.current.stateAttention else MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.Normal,
        // ONE LINE. Four facts joined with a wide separator wrap on a phone, and
        // the second line grew UNDER the bar's action slot — "auto mode · 77x50"
        // reading out from behind an icon. The bar is a place for a title and a
        // hint, not for a table; what does not fit is on the Overview tab.
        // The reason stands nowhere else on this page, so it may take a second
        // line. The bar grows for it where the letters are set larger ([growingBar]).
        maxLines = if (why != null) 2 else 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
    )
}


/** How long the pill waits for the tail read afresh before landing anyway. */
private const val BACK_TO_LATEST_WAIT_MS: Long = 10_000

/** The air over and under the bar that names a question. The bar keeps it when there is none. */
private val LINK_BAR_GAP = 4.dp

/** Lets what is here go on for [by] over the empty edge of what follows: the buddy looks over the message box itself. */
private fun Modifier.reaching(by: Dp): Modifier = layout { it, limits ->
    val room = it.measure(limits)
    layout(room.width, (room.height - by.roundToPx()).coerceAtLeast(0)) { room.place(0, 0) }
}
