package com.silencelen.huginn.desktop.ui

import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.clip
import com.silencelen.huginn.desktop.ui.common.LocalConversation
import com.silencelen.huginn.desktop.ui.common.conversationColumn
import com.silencelen.huginn.ui.ChatStops
import com.silencelen.huginn.ui.OpenedRows
import com.silencelen.huginn.ui.OpenCards
import com.silencelen.huginn.ui.LocalOpenedRows
import com.silencelen.huginn.ui.LocalOpenCards
import com.silencelen.huginn.ui.LocalPlanOnCard
import com.silencelen.huginn.ui.LocalQueuedMessages
import com.silencelen.huginn.ui.QueuedEditNotes
import com.silencelen.huginn.ui.WithCause
import com.silencelen.huginn.ui.keepsReading
import com.silencelen.huginn.ui.rememberQueuedMessages
import com.silencelen.huginn.ui.PromptGate
import com.silencelen.huginn.ui.QuestionCard
import com.silencelen.huginn.ui.QuestionDraft
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.RoundedCornerShape
import com.silencelen.huginn.ui.system.SENT_LATER
import com.silencelen.huginn.ui.system.Scale
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.ChatEmptyCopy
import com.silencelen.huginn.ui.chatEmptyCopy
import com.silencelen.huginn.ui.ChatRules
import com.silencelen.huginn.data.DraftBook
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Status
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.Escalation
import com.silencelen.huginn.ui.ScratchpadRefBadge
import com.silencelen.huginn.ui.ScratchpadRules
import com.silencelen.huginn.ui.ModelLabels
import com.silencelen.huginn.ui.SealedNote
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.ChatController
import com.silencelen.huginn.desktop.Composer
import com.silencelen.huginn.desktop.ui.common.PaneScrollbar
import com.silencelen.huginn.desktop.ui.common.TranscriptColumn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextAlign
import com.silencelen.huginn.desktop.ui.common.CardsOverComposer
import com.silencelen.huginn.desktop.ui.common.ComposerFrame
import com.silencelen.huginn.desktop.ui.common.Frame
import com.silencelen.huginn.desktop.attach.AttachButton
import com.silencelen.huginn.desktop.attach.AttachFilePicker
import com.silencelen.huginn.desktop.attach.AttachStatus
import com.silencelen.huginn.desktop.attach.AttachmentController
import com.silencelen.huginn.desktop.attach.AwtTransfer
import com.silencelen.huginn.desktop.attach.appendDropped
import com.silencelen.huginn.desktop.attach.attachmentDropTarget
import com.silencelen.huginn.desktop.attach.chip
import com.silencelen.huginn.ui.AttachChipRow
import com.silencelen.huginn.ui.composeMessage
import com.silencelen.huginn.desktop.ui.chat.ChatTopBar
import com.silencelen.huginn.desktop.ui.common.WithTranscriptSelectionMenu
import com.silencelen.huginn.desktop.ui.common.rememberSelectionVerbs
import com.silencelen.huginn.ui.BoxText
import com.silencelen.huginn.ui.HistoryWalk
import com.silencelen.huginn.ui.handleHistoryKey
import com.silencelen.huginn.ui.exitRecallIfDiverged
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.FollowNewest
import com.silencelen.huginn.ui.MarkdownText
import com.silencelen.huginn.ui.BackToBottomPill
import com.silencelen.huginn.ui.onScrollInput
import com.silencelen.huginn.ui.rememberReading
import com.silencelen.huginn.ui.Suggest
import com.silencelen.huginn.ui.SuggestionChips
import com.silencelen.huginn.ui.TranscriptEventItem
import com.silencelen.huginn.ui.TranscriptGroups
import com.silencelen.huginn.ui.TranscriptRowItem
import com.silencelen.huginn.ui.scrollToNewest
import com.silencelen.huginn.ui.tailRevision
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.desktop.Desk
import com.silencelen.huginn.desktop.KeyboardWish
import com.silencelen.huginn.desktop.UnderWay
import androidx.compose.runtime.SideEffect

/**
 * One chat: the session's real Claude Code transcript, plus whatever the live run
 * has streamed on top of it.
 *
 * The history is rendered by the same code as a tmux session's conversation, so a
 * chat shows thinking, tool results and subagent output rather than the flat
 * digest this view used to draw. That was not a styling difference: the digest
 * has no thinking records and no tool results in it at all, so no amount of
 * rendering could have shown them.
 *
 * The partial answer is its OWN trailing block rather than being merged into the
 * transcript. Merging is where the double-render bug lives: the transcript gains
 * the finished text at the same moment the stream stops producing it, and any
 * overlap between the two shows up as a paragraph written twice.
 *
 * @param store the app store, which owns the draft book and the navigation this
 *   view needs when a chat is deleted underneath it. Defaulted rather than
 *   required because `Shell` still constructs this from a bare client; passing
 *   `store` there instead of `store.client` retires the default and the holder
 *   behind it.
 */
@Composable
fun ChatView(
    client: HuginnClient,
    chatId: String,
    store: AppStore? = AppStore.current,
) {
    val scope = rememberCoroutineScope()
    val drafts = store?.drafts
    val draftKey = DraftBook.chatKey(chatId)
    // The draft's place where there is no app's book: this view stays usable when it is built without a store (nothing in the app does that, but
    // a composable that silently stops accepting typing is not a good failure).
    val fallback = remember { MutableStateFlow(emptyMap<String, String>()) }
    // What is sent from here goes on without this view, see [UnderWay]. Keyed on the chat: switching chats must not carry a half-uploaded screenshot
    // into somebody else's conversation, and an upload that nobody has sent is cancelled with it.
    val underWay = store?.underWay ?: remember { UnderWay() }
    val desk = remember(chatId) {
        underWay.desk(draftKey) { ended ->
            Desk(chatId, draftKey, client, scope.coroutineContext, says = { store?.noteAction(it) }, ended = ended, toDraft = { key, puts ->
                if (drafts != null) drafts.set(key, puts(drafts[key])) else fallback.value = fallback.value + (key to puts(fallback.value[key].orEmpty()))
            })
        }
    }
    val controller = remember(chatId) {
        desk.chat ?: ChatController(client, chatId, desk.scope, questionDraftBook = store?.questionDrafts ?: com.silencelen.huginn.ui.QuestionDraftBook(),
            onSessionStarted = { store?.let { st -> desk.scope.launch { st.refreshSessions() } } },
            // A refused send costs nothing typed: the message returns to the
            // composer it was cleared from a moment earlier, in front of what
            // has been typed since.
            onRefusedSend = desk::back,
            saysAway = desk::saysAway,
        ).also { desk.chat = it }
    }

    DisposableEffect(chatId) {
        desk.opens()
        controller.start()
        onDispose {
            desk.leaves()
            // Leaving the chat is exactly when a debounced write is still in the
            // air, and the composition scope that would have run it is being
            // cancelled. The book belongs to the app for this reason.
            drafts?.flush()
        }
    }

    // Nothing else tells of what is done in this chat on another device.
    LaunchedEffect(controller) { store?.chats?.collect { all -> all.firstOrNull { it.id == chatId }?.let(controller::heard) } }
    LaunchedEffect(controller) { store?.presence?.streamKey?.drop(1)?.collect { controller.afresh() } }

    val detail by controller.detail.collectAsState()
    val page by controller.page.collectAsState()
    val partial by controller.partial.collectAsState()
    val finished by controller.written.collectAsState()
    val running by controller.running.collectAsState()
    val activity by controller.activity.collectAsState()
    val error by controller.error.collectAsState()
    val notice by controller.notice.collectAsState()
    val deleted by controller.deleted.collectAsState()
    val models by controller.models.collectAsState()
    val suggestions by controller.suggestions.collectAsState()
    val pendingSend by controller.pendingSend.collectAsState()
    // Which of the transcript route's two 409s this chat got. See ChatController.
    val messagesGone by controller.messagesGone.collectAsState()

    // A deleted chat must not stay on screen: the pane would be showing a
    // conversation the daemon no longer has, and every action on it would 404.
    // Its draft goes with it — the map is rewritten whole on every save, so an
    // orphan is paid for on every keystroke in every other chat, forever.
    LaunchedEffect(deleted) {
        if (deleted) {
            underWay.deleted(draftKey)
            drafts?.clear(draftKey)
            // The refresh runs on the APP's scope, not this effect's. Closing the
            // view is the same frame that cancels the effect, so a refresh
            // launched here dies at its first suspension point — and the store's
            // runCatching then reports the cancellation as an error, which put
            // "The coroutine scope left the composition" in the status bar every
            // time a chat was deleted.
            store?.let { s ->
                s.scope.launch { s.refreshChats() }
                s.openChat(null)
            }
        }
    }

    // The draft, from the app's book when there is one.
    val draftMap by (drafts?.drafts ?: fallback).collectAsState()
    val draft = draftMap[draftKey].orEmpty()
    val setDraft: (String) -> Unit = { text ->
        if (drafts != null) drafts.set(draftKey, text)
        else fallback.value = fallback.value + (draftKey to text)
    }
    val clearDraft: () -> Unit = {
        if (drafts != null) drafts.clear(draftKey)
        else fallback.value = fallback.value - draftKey
    }
    val historyMap by (store?.sentHistory?.entries ?: remember { MutableStateFlow(emptyMap<String, List<String>>()) })
        .collectAsState()
    val history = historyMap[draftKey].orEmpty()
    // The host's quick-action wording, and the verbs bound to THIS chat's
    // composer. Null wording is the 3.0.x probe: the menu narrows to Quote.
    val status by (store?.status ?: remember { MutableStateFlow<Status?>(null) }).collectAsState()
    val quickActions = status?.quickActions
    // Whether this daemon stores a chat's fast-mode choice (appd 3.14.0): the
    // same probe the Settings row reads, so the option exists exactly where it works.
    val fastSupported by (store?.claudeSettingsAvailable ?: remember { MutableStateFlow<Boolean?>(null) }).collectAsState()
    val selectionVerbs = rememberSelectionVerbs(store, draftKey, detail?.mode, quickActions)

    // Where somebody stopped it, the conversation says so, with what was written by then: the chat's record has both, the transcript often neither.
    val events = remember(page, detail, messagesGone, pendingSend) { ChatStops.conversation(page, detail, messagesGone, pendingSend) }
    val rows = remember(events, page?.cut) { TranscriptGroups.group(events, page?.cut == true) }
    val rowKeys = remember(rows) { TranscriptGroups.keys(rows) }
    // ⚠ WHAT WAITS STANDS AT THE END (2026-12-28), under the answer it waits for and not between that and its question. The server has it at the
    // end of the page already; what is being written now comes before it.
    val waiting = remember(rows) { rows.size - rows.takeLastWhile { (it as? TranscriptGroups.Row.Single)?.event?.queued == true }.size }
    val unsent by controller.unsent.collectAsState()
    val streaming = partial.isNotEmpty() || activity != null
    val busy = running || streaming || pendingSend != null
    val written = remember(finished, events) { finished.without(events) }
    val atWork = (if (pendingSend != null) 1 else 0) + written.parts.size + (if (streaming) 1 else 0)
    val itemCount = rows.size + atWork

    // What somebody has opened stays open while this chat is.
    val openedRows = remember(chatId) { OpenedRows() }
    val openCards = remember(chatId) { OpenCards() }
    val planOnCard = PromptGate.cardQuestion(controller.questions.collectAsState().value)?.planShownWhole(ask = false)
    val listState = rememberLazyListState()
    // The wheel is this client's finger. Without a count of real scroll input the
    // follow latch has nothing a mouse can break — see FollowNewest — and reading
    // back through a live conversation is impossible: every token yanks the view
    // to the tail again.
    val scrolls = remember(chatId) { mutableStateOf(0) }
    // And so is the scrollbar's thumb, which moves the list without the list
    // seeing an event: shared with PaneScrollbar below.
    val thumb = remember(chatId) { MutableInteractionSource() }
    // Edit / Delete on the queued bubbles, by pendingId; the transcript is read
    // again after every answer, since that is where a chat's queued messages live.
    val pendingEdits = rememberQueuedMessages(
        chatId, chat = true,
        onDelete = { pid -> client.deleteChatPending(chatId, pid) },
        onEdit = { pid, text -> client.editChatPending(chatId, pid, text) },
        onAnswered = { controller.loadTranscript() },
        book = store?.queuedDrafts,
    )
    // partial.length is what makes a live answer follow: the item count does not
    // change while tokens arrive into the same block.
    val reading = rememberReading(listState, chatId)
    val follow = FollowNewest(
        listState = listState,
        reading = reading,
        itemCount = itemCount,
        revision = tailRevision(page?.nextOffset, events.size, written, partial.length, activity, pendingSend, pendingEdits.says, unsent),
        key = chatId,
        scrolls = scrolls,
        scrollbar = thumb,
        writing = pendingEdits.writing(rows, rowKeys, lead = atWork),
    )
    // What was not sent is given back by a row at the very end, and whoever has pressed Stop is told where they look, also a little further up.
    // Not once they have scrolled since: they are reading.
    LaunchedEffect(chatId, unsent) {
        if (unsent.isEmpty()) return@LaunchedEffect
        val then = scrolls.value
        withFrameNanos { }
        snapshotFlow { listState.isScrollInProgress }.first { !it }
        if (listState.canScrollForward && scrolls.value == then) listState.scrollToNewest(listState.layoutInfo.totalItemsCount, animate = false)
    }

    // Suggestions are asked for by the CONTROLLER, at the turn boundary it can
    // see (the transcript settled, nothing in flight) rather than from an effect
    // here. A view that fetches on its own recomposition asks again every time
    // the window regains focus, for an answer the daemon has already cached.

    // The scratchpad state, with an inert stand-in for the store-less call — the
    // `remember` is UNCONDITIONAL because a remember behind an `if` changes the
    // slot table's shape, and this view already has one nullable dependency too
    // many.
    val noPads = remember { NoScratchpads() }
    val pads by (store?.pads ?: noPads.pads).collectAsState()
    val padsAvailable by (store?.padsAvailable ?: noPads.available).collectAsState()
    val padPanel by (store?.padPanel ?: noPads.panel).collectAsState()
    val padRefs by (store?.padRefs ?: noPads.refs).collectAsState()
    val padRefKey = ScratchpadRules.chatRefKey(chatId)

    BoxWithConstraints(Modifier.fillMaxSize()) {
    // A 360dp panel is only worth taking out of a window that still has a
    // conversation left afterwards; below this it would be two columns of nothing.
    val panelFits = maxWidth >= PANEL_MIN_WINDOW_DP.dp
    val showPanel = padPanel && panelFits && padsAvailable == true
    Row(Modifier.fillMaxSize()) {
    Column(Modifier.weight(1f).fillMaxHeight()) {
        CompositionLocalProvider(LocalConversation provides chatId) { ChatTopBar(
            title = ChatRules.title(detail?.title) ?: "Untitled",
            running = running,
            activity = activity,
            mode = detail?.mode,
            model = detail?.model,
            effort = detail?.effort,
            models = models,
            // Model, effort and mode are fixed when a run spawns, so offering to
            // change them mid-turn would be offering something that cannot happen.
            optionsEnabled = !busy,
            // Started = the daemon's pin condition: history exists (or is being
            // written right now). It decides which model rows are even offered.
            started = (detail?.turns ?: 0) > 0 || detail?.claudeSessionId != null || running,
            onEscalate = if (ModelLabels.isLocal(detail?.model, models)) ({
                // The handoff is built HERE, where the transcript is loaded,
                // and lands as a DRAFT in a new Claude chat — user-driven,
                // never auto-sent. The local chat is untouched.
                val turns = (page?.events ?: emptyList())
                    .filter { (it.kind == "user" || it.kind == "assistant") && !it.sidechain }
                    .mapNotNull { e -> e.text?.let { t -> (if (e.kind == "user") "User" else "Assistant") to t } }
                val draft = Escalation.draft(ModelLabels.model(detail?.model, models), turns)
                scope.launch { store?.escalateWithDraft(draft) }
            }) else null,
            onModel = { controller.setOptions(model = it) },
            onEffort = { controller.setOptions(effort = it) },
            onMode = { controller.setOptions(mode = it) },
            fast = detail?.fast,
            fastSupported = fastSupported == true,
            onFast = { controller.setOptions(fast = it) },
            onRename = { controller.rename(it) },
            onDelete = { controller.delete() },
            padPanelOpen = padPanel,
            // Absent, not disabled, when the window cannot hold the panel: a
            // control that does nothing reads as a broken control.
            onTogglePadPanel = store?.takeIf { padsAvailable == true && panelFits }
                ?.let { s -> { s.togglePadPanel() } },
        ) }
        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)

        notice?.let {
            Row(
                Modifier.conversationColumn().padding(top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WithCause(it, Modifier.weight(1f)) {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = { controller.dismissNotice() }) { Text("Dismiss") }
            }
        }

        // The weight lives on a plain Box, NOT on the SelectionContainer. Handing
        // the weight straight to SelectionContainer left the composer measured
        // after the scroll area had already taken the remaining height, so it was
        // laid out past the bottom edge and clipped away entirely — a window with
        // no way to type in it, and nothing in the logs.
        // Bound to a local: `error` is a delegated property, which does not smart
        // cast, and `!!` on the owner's daily driver is a crash waiting for a race.
        val loadError = error
        ConversationOverBuddy(store, listState, Modifier.weight(1f).fillMaxWidth(), onScroll = { scrolls.value++ }) {
            when {
                // NOT the empty state. A conversation that failed to load looks
                // identical to one that has never run, and drawing history's
                // absence when the history is merely unread reads as data loss.
                loadError != null && !streaming -> LoadFailed(loadError) { controller.retry() }

                page == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                }

                events.isEmpty() && atWork == 0 ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        // ⚠ TWO DIFFERENT THINGS WEARING ONE FACE. An empty
                        // transcript is either a chat nobody has written in yet or
                        // one whose messages the host no longer has — and the
                        // daemon says both with a 409. See `chatMessagesGone`.
                        EmptyChatState(chatEmptyCopy(messagesGone, detail?.mode ?: "ask"))
                    }

                // The four selection verbs, over the transcript and NOWHERE else:
                // this provides LocalTextContextMenu, which every TextField reads,
                // so wrapping any higher would put "Explain" in the right-click
                // menu of the composer the text is being staged into.
                else -> WithTranscriptSelectionMenu(selectionVerbs, quickActions) {
                    SelectionContainer {
                      CompositionLocalProvider(LocalQueuedMessages provides pendingEdits, LocalOpenedRows provides openedRows, LocalOpenCards provides openCards, LocalPlanOnCard provides planOnCard) {
                        // The rows are the phone's rows and carry no outer margin of
                        // their own, so the gap between them belongs to whoever lists
                        // them — and that gap is a density decision the shell owns,
                        // not a property of a transcript row.
                        val metrics = LocalTranscriptMetrics.current
                        LazyColumn(
                            Modifier.fillMaxSize().padding(horizontal = 16.dp)
                                .onScrollInput { scrolls.value++ }.keepsReading(reading),
                            state = listState,
                            contentPadding = PaddingValues(vertical = metrics.rowPadding),
                            verticalArrangement = Arrangement.spacedBy(metrics.rowSpacing),
                        ) {
                            // ⚠ D-24. Every row the conversation is made of goes
                            // through the same reading measure — the answer, the
                            // message still going out, and the turn arriving —
                            // or the column would change width as a reply lands.
                            fun said(from: Int, to: Int) = items(to - from, key = { rowKeys[from + it] }) { i ->
                                TranscriptColumn {
                                    TranscriptRowItem(rows[from + i], onCopy = rememberCopy())
                                }
                            }
                            said(0, waiting)
                            pendingSend?.let { text ->
                                item("pending") {
                                    TranscriptColumn {
                                        TranscriptEventItem(
                                            TranscriptEvent(seq = -1, kind = "user", text = text),
                                            onCopy = rememberCopy(),
                                        )
                                    }
                                }
                            }
                            // As the conversation draws them, which has them in a moment.
                            items(written.parts.size, key = { "written ${written.gone + it}" }) { i ->
                                TranscriptColumn {
                                    TranscriptEventItem(TranscriptEvent(seq = -3 - i, kind = "assistant", text = written.parts[i]), onCopy = rememberCopy())
                                }
                            }
                            if (streaming) {
                                item("streaming") { TranscriptColumn { StreamingBlock(partial, activity) } }
                            }
                            said(waiting, rows.size)
                            item("queued-notes") {
                                TranscriptColumn {
                                    Column {
                                        QueuedEditNotes(pendingEdits, rememberCopy())
                                        if (unsent.isNotEmpty()) UnsentAfterStop(
                                            unsent.size,
                                            onBack = { desk.back(unsent.joinToString("\n\n")); controller.dismissUnsent(); store?.keyboard?.asks(draftKey) },
                                            onDismiss = { controller.dismissUnsent() },
                                        )
                                    }
                                }
                            }
                        }
                      }
                    }
                }
            }
            // Over the transcript, not inside it: a sibling of the `when` so the
            // bar is there whichever branch drew (and hides itself when the
            // content fits, which is every loading and empty state). It reads the
            // SAME `listState` the follow-the-tail effects drive, so nothing about
            // scrolling changes — this is a second hand on one wheel, and the
            // follow latch is told when it moves (`thumb`).
            PaneScrollbar(listState, thumb)
            // Floating over the list's bottom edge, not a row under it: a row took
            // its height out of the viewport as it appeared. "Back to bottom" while
            // scrolled up, "New messages" once something landed below.
            BackToBottomPill(follow.away, follow.unseen) {
                scope.launch { listState.scrollToNewest(itemCount, animate = true) }
            }
        }

        // A suggestion FILLS the composer; it does not send. It yields to typing,
        // to a live prompt and to a running turn — Suggest.visible is that rule,
        // shared with the phone.
        if (Suggest.visible(suggestions, busy, draft)) {
            // The strip ends in a wash rather than a hard cut: same reason as the
            // session pane's, and the pages panel narrows this column too.
            // The affordance is inside SuggestionChips now — see EdgeFade.
            SuggestionChips(suggestions, onPick = setDraft, Modifier.conversationColumn(), ends = 0.dp)
        }

        // Claude asked for a NEW SESSION (appd 3.17). A chat has no pane to steer
        // to, so the compact card is the answerable surface, pinned above the
        // composer like a session's. The clock is for the expiry line.
        val questions by controller.questions.collectAsState()
        val cardQuestion = PromptGate.cardQuestion(questions)
        // The composer is measured BEFORE the card (see [CardsOverComposer]): after
        // it, the composer had the 0.3 the card left, and its field's cap fell to a
        // line. The card's 0.7 is of what is left under the composer.
        CardsOverComposer(cards = {
        if (cardQuestion != null) {
            val answering by controller.answering.collectAsState()
            val answerNote by controller.answerNote.collectAsState()
            val questionDrafts by controller.questionDrafts.collectAsState()
            BoxWithConstraints(Modifier.conversationColumn().padding(vertical = 6.dp)) {
                QuestionCard(
                    question = cardQuestion,
                    answering = answering,
                    note = answerNote,
                    maxHeight = this@BoxWithConstraints.maxHeight * 0.7f,
                    draft = questionDrafts[cardQuestion.cardKey] ?: QuestionDraft.of(cardQuestion),
                    onDraft = { controller.setQuestionDraft(cardQuestion.cardKey, it) },
                    onAnswer = { body -> controller.answerQuestion(cardQuestion, body) },
                    nowMs = com.silencelen.huginn.data.ServerClock.app.nowMs(),
                )
            }
        }
        }) {
        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
        // ⚠ Its own box, as for a session: Ctrl Z in it is for what was written in it.
        key(draftKey) {
        Composer(
            // Same rule as the phone, read off the detail this view already holds.
            sealedRun = detail?.closed == true,
            // The Round this chat is the run of, found by the run itself rather
            // than by a field on the chat — the same lookup the Rounds list does
            // to open it, so the two cannot disagree about which is which.
            onContinueRound = store?.let { st ->
                st.rounds.value.firstOrNull { it.lastRun?.chatId == chatId }
                    ?.takeIf { com.silencelen.huginn.ui.worthContinuing(it) }
                    ?.let { r -> { scope.launch { st.continueRound(r) } } }
            },
            draft = draft,
            onDraft = setDraft,
            onSent = {
                clearDraft()
                // The reference rides ONE message, like a staged photo, and the next one may be chosen before it has gone.
                store?.setPadRef(padRefKey, null)
            },
            desk = desk,
            wish = store?.keyboard,
            wishKey = draftKey,
            history = history,
            onRecord = { store?.sentHistory?.record(draftKey, it) },
            running = running,
            onStop = { controller.cancel() },
            pads = if (padsAvailable == true) pads else emptyList(),
            padRefId = padRefs[padRefKey],
            onPadRef = { store?.setPadRef(padRefKey, it); store?.keyboard?.asks(draftKey) },
            onSend = { text, padId ->
                if (!controller.send(text, scratchpadId = padId).await()) {
                    // Not sent, its page is in the box again as well, unless there is a newer one.
                    if (padId != null && store?.padRefs?.value?.get(padRefKey) == null) store?.setPadRef(padRefKey, padId)
                    // The next message does not wait for this look.
                    store?.let { it.scope.launch { it.cameBackTo(desk) } }
                }
            },
        )
        }
        }
    }
    // `store` is what publishes padsAvailable, so a true there already proves it
    // is present — but the panel needs the object, not the flag.
    store?.takeIf { showPanel }?.let { ScratchpadSidePanel(it, PadTarget.Chat(chatId)) }
    }
    }
}

/**
 * The composer, shared in shape with the session pane's: a chip for whatever is
 * attached, a clip button, the box itself, and Send.
 *
 * A SEND WAITS FOR AN IN-FLIGHT UPLOAD. Posting the moment the button is pressed
 * sends a message whose marker names a path the daemon has not finished writing,
 * and Claude's Read comes back "no such file" — the failure looks like the model
 * being unhelpful rather than like a race. [AttachmentController.take] is what
 * makes the wait a property of sending rather than of typing speed.
 *
 * [onSent] is separate from `onDraft("")` on purpose. Emptying the box is a
 * keystroke and is debounced; SENDING must cancel that pending write, or it
 * lands afterwards carrying the text that was just sent and the message
 * reappears as a draft. That is a bug the Electron client actually shipped.
 *
 * The box is emptied the instant Send is pressed — one that stays full for the
 * length of a 128 MB upload gets pressed a second time. What did not go comes
 * back into it, by its [desk], in front of what has been typed since.
 */
@Composable
private fun Composer(
    sealedRun: Boolean = false,
    /** The way out of a finished Round; null when there is nothing to carry on. */
    onContinueRound: (() -> Unit)? = null,
    draft: String,
    onDraft: (String) -> Unit,
    onSent: () -> Unit,
    /** Its files, and what goes from it: also when this box has gone. */
    desk: Desk,
    history: List<String>,
    onRecord: (String) -> Unit,
    running: Boolean,
    onStop: () -> Unit,
    pads: List<com.silencelen.huginn.data.Scratchpad> = emptyList(),
    padRefId: String? = null,
    onPadRef: (String?) -> Unit = {},
    /** Whose message box is to have the keyboard, and by which key this one is known there. */
    wish: KeyboardWish? = null,
    wishKey: String = "",
    /** The message, and the page riding with it — the daemon composes the frame. It comes back when the server has it, or this box. */
    onSend: suspend (String, String?) -> Unit,
) {
    if (sealedRun) {
        SealedNote(Modifier.padding(vertical = 8.dp).conversationColumn().clip(RoundedCornerShape(10.dp)), onContinue = onContinueRound)
        return
    }
    val attachments = desk.files
    val pending by attachments.items.collectAsState()
    val failure by attachments.failure.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var dragOver by remember { mutableStateOf(false) }
    // Tab's destination. Read here rather than inside the key handler because a
    // composition local is not readable from a lambda that is not composable.
    val focusManager = LocalFocusManager.current

    // Hoisted so the enabled rule and the submit path agree: an attachment that
    // FAILED is not something to send a message about, so it does not enable Send
    // on its own — exactly the Electron rule. With several of them the rule is
    // per-item: four uploads and one refusal still have three things to say.
    // A page goes alone as well.
    val chosenPad = pads.firstOrNull { it.id == padRefId }
    val withFiles = pending.any { !it.sent && it.status != AttachStatus.FAILED }
    val canSend = draft.isNotBlank() || withFiles || chosenPad != null

    // Up/Down recalls previously sent messages, like a shell. The reducer is in
    // :core (HistoryWalk); the active walk is kept for each conversation.
    val recall = remember { wish?.walk(wishKey) ?: mutableStateOf<HistoryWalk.Cursor?>(null) }

    // What the field holds, and not the draft as it was drawn last: Enter comes sooner than the next frame after fast typing or a paste.
    // At its end: the box takes the keyboard by itself, and what somebody types goes on from there.
    var field by remember { mutableStateOf(TextFieldValue(draft, TextRange(draft.length))) }
    if (field.text != draft) field = BoxText.follows(field, draft)
    val copy = remember { FieldsCopy(field) }
    SideEffect { copy.drawn(field) }

    DisposableEffect(desk) {
        desk.box = { puts -> field = BoxText.follows(field, puts(field.text)) }
        onDispose { desk.box = null }
    }

    val submit: () -> Unit = {
        val body = field.text
        if (body.isNotBlank() || withFiles || chosenPad != null) {
            field = TextFieldValue("")
            if (body.isNotBlank()) onRecord(body)      // recorded BEFORE the send can fail
            recall.value = null
            onSent()
            desk.sends(body) {
                it.words = composeMessage(body, it.taken.markers).ifEmpty { if (chosenPad != null) ScratchpadRules.PAGE_ALONE else "" }
                if (it.words.isNotEmpty()) onSend(it.words, padRefId)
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
            .padding(vertical = 12.dp).conversationColumn(),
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
        // The binary warning, once, however many binaries are riding out: the
        // sentence is about act mode rather than about a particular file.
        pending.firstOrNull { it.status == AttachStatus.READY && it.detail != null }?.detail?.let { note ->
            Muted(note, Modifier.padding(bottom = 6.dp), maxLines = 2)
        }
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
    // The field owns a TextFieldValue rather than a bare String, because it has
    // to insert a newline AT THE CURSOR when Shift+Enter is pressed: Compose maps
    // Enter to a newline but nothing to Shift+Enter, so once Enter is taken for
    // send there is no newline left unless this puts one in.
    //
    // Appending to the String instead does NOT work, and fails in a way worth
    // recording: OutlinedTextField(value: String) keeps its own editing buffer,
    // so the next keystroke emits that buffer plus the new character and quietly
    // discards the newline written behind its back. Measured — the message
    // arrived as "AAABBBCCC" with every separator gone.
    //
    // The draft itself still lives in the drafts book, which restore-after-a-
    // cancelled-send, dropped text and suggestion chips all write to; when one of
    // them changes it underneath, this adopts the new text and puts the caret at
    // the end.
        // The shape is [ComposerFrame], shared with the session composer: below
        // ~560dp of composer the field takes the whole width and Attach, Stop and
        // Send become their own icons on a line beneath it. Nothing about the
        // keyboard moves — see the block below, which is unchanged.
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
                if (running) {
                    SENT_LATER.first()
                } else {
                    Composer.placeholder(
                        "Message…",
                        "Enter to send · Shift+Enter for a new line · paste, drop or clip a file",
                        layout,
                    )
                }
            },
            attach = {
                AttachButton(
                    pads = pads,
                    padRefId = padRefId,
                    onPadRef = onPadRef,
                    onPickFile = { picking = true },
                )
            },
            interruptLabel = "Stop",
            showInterrupt = running,
            onInterrupt = onStop,
            // ONE send button whatever the state: the message goes to the same
            // place, and the transcript says it is waiting.
            canSend = canSend,
            onSend = submit,
            fieldModifier = Modifier
                    // ENTER SENDS. Shift+Enter is the newline, which is what every
                    // chat this sits beside does — and the reverse binding, which
                    // this had, reads as a broken send rather than as a deliberate
                    // guard against half-written messages. Ctrl+Enter still sends,
                    // so the older habit keeps working.
                    //
                    // The newline is inserted HERE rather than left to the field:
                    // Compose maps Enter to a newline but nothing to Shift+Enter,
                    // so once Enter is taken for send there is no newline left. It
                    // APPENDS rather than splitting at the cursor, because the
                    // value is a plain String owned by the drafts book — which
                    // restore-after-a-cancelled-send and drag-dropped text also
                    // write to. Holding a TextFieldValue to get the cursor means
                    // keeping it in sync with those writers, and stale-snapshot
                    // syncs are a bug this project has paid for more than once.
                    //
                    // Ctrl+V is intercepted only when the clipboard holds an image
                    // or a file: returning false lets the text field's own paste
                    // run, and swallowing it would make Ctrl+V insert nothing.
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
                                e.key, field, recall, history, suppressed = false,
                                setField = { field = it }, onDraft = onDraft,
                            )
                            else -> false
                        }
                    },
        )
    }
}

/** The turn currently arriving: markdown as it lands, then what it is doing. */
/** What waited when somebody pressed Stop was not sent, as the line above says. Their words are not lost by that, and one press has them back. */
@Composable
private fun UnsentAfterStop(count: Int, onBack: () -> Unit, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onBack) { Text(if (count == 1) "Put it back in the message box" else "Put them back in the message box") }
        TextButton(onClick = onDismiss) { Text("Dismiss") }
    }
}

@Composable
private fun StreamingBlock(partial: String, activity: String?) {
    Column(Modifier.fillMaxWidth()) {
        if (partial.isNotEmpty()) {
            MarkdownText(partial, onCopy = rememberCopy())
            Text(
                "▍",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        when {
            // The run has started and said nothing yet. A slow pulse rather than a
            // spinner: this is waiting on a model, not on a network.
            activity == THINKING -> {
                Spacer(Modifier.size(6.dp))
                ThinkingLine()
            }
            activity != null -> {
                Spacer(Modifier.size(6.dp))
                TranscriptEventItem(
                    TranscriptEvent(seq = -2, kind = "tool", name = activity, input = "running"),
                    onCopy = rememberCopy(),
                )
            }
        }
    }
}

/** What the controller calls the gap between a run starting and its first token. */
private const val THINKING = "thinking"

@Composable
private fun ThinkingLine() {
    val transition = rememberInfiniteTransition(label = "thinking")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "alpha",
    )
    Text(
        "thinking",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.alpha(alpha),
    )
}

/** A chat that has never run. Says what this kind of chat can do, and nothing else. */
@Composable
private fun EmptyChatState(copy: ChatEmptyCopy) {
    Column(
        Modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(copy.title, style = MaterialTheme.typography.titleMedium)
        Text(
            copy.body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = Frame.prose),
        )
    }
}

/** History that exists and could not be read. Nothing polls a chat, so offer the way back. */
@Composable
private fun LoadFailed(message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Could not load this conversation", style = MaterialTheme.typography.titleMedium)
        WithCause(message) {
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onRetry) { Text("Try again") }
    }
}

/**
 * Copy, for the code cards inside a rendered answer. Compose's own clipboard, not
 * AWT's: the Electron client's release that denied every permission also denied
 * clipboard writes, and every copy in the app failed silently for a whole
 * release — the carry-over list names it as a requirement.
 */
@Composable
private fun rememberCopy(): (String) -> Unit {
    val clipboard = LocalClipboardManager.current
    return remember(clipboard) { { text: String -> clipboard.setText(AnnotatedString(text)) } }
}

/**
 * The scratchpad state a ChatView built WITHOUT a store sees: none of it, and
 * never changing.
 *
 * Nothing in the app constructs that view — `Shell` passes the store — but the
 * parameter is defaulted, and a composable that silently stops rendering its
 * composer because one dependency is null is not a good failure. Held as one
 * object so the flows are remembered together and unconditionally.
 */
private class NoScratchpads {
    val pads = MutableStateFlow(emptyList<com.silencelen.huginn.data.Scratchpad>())
    val available = MutableStateFlow<Boolean?>(false)
    val panel = MutableStateFlow(false)
    val refs = MutableStateFlow(emptyMap<String, String>())
}
