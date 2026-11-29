package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.ui.LocalQueuedMessages
import com.silencelen.huginn.ui.QueuedEditNotes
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
import com.silencelen.huginn.ui.system.Scale
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.silencelen.huginn.desktop.ui.common.ComposerAction
import com.silencelen.huginn.desktop.ui.common.PaneScrollbar
import com.silencelen.huginn.desktop.ui.common.TranscriptColumn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextAlign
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
import com.silencelen.huginn.desktop.attach.rememberAttachmentController
import com.silencelen.huginn.ui.AttachChipRow
import com.silencelen.huginn.ui.composeMessage
import com.silencelen.huginn.desktop.ui.chat.ChatTopBar
import com.silencelen.huginn.desktop.ui.common.WithTranscriptSelectionMenu
import com.silencelen.huginn.desktop.ui.common.rememberSelectionVerbs
import com.silencelen.huginn.ui.HistoryWalk
import com.silencelen.huginn.ui.handleHistoryKey
import com.silencelen.huginn.ui.exitRecallIfDiverged
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.FollowNewest
import com.silencelen.huginn.ui.MarkdownText
import com.silencelen.huginn.ui.BackToBottomPill
import com.silencelen.huginn.ui.onScrollInput
import com.silencelen.huginn.ui.Suggest
import com.silencelen.huginn.ui.SuggestionChips
import com.silencelen.huginn.ui.TranscriptEventItem
import com.silencelen.huginn.ui.TranscriptGroups
import com.silencelen.huginn.ui.TranscriptRowItem
import com.silencelen.huginn.ui.scrollToNewest
import com.silencelen.huginn.ui.tailRevision
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import com.silencelen.huginn.ui.theme.LocalHuginnColors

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
    val controller = remember(chatId) {
        ChatController(client, chatId, scope, questionDraftBook = store?.questionDrafts ?: com.silencelen.huginn.ui.QuestionDraftBook(),
            onSessionStarted = { store?.let { st -> scope.launch { st.refreshSessions() } } },
            onRefusedSend = { text ->
            // A refused send costs nothing typed: the message returns to the
            // composer it was cleared from a moment earlier.
            store?.drafts?.set(DraftBook.chatKey(chatId), text)
        })
    }
    // Keyed on the chat: switching chats must not carry a half-uploaded screenshot
    // into somebody else's conversation, and the old controller's upload is
    // cancelled with it.
    val attachments = rememberAttachmentController(client, scope, chatId)
    val drafts = store?.drafts
    val draftKey = DraftBook.chatKey(chatId)

    DisposableEffect(chatId) {
        controller.start()
        onDispose {
            controller.close()
            // Leaving the chat is exactly when a debounced write is still in the
            // air, and the composition scope that would have run it is being
            // cancelled. The book belongs to the app for this reason.
            drafts?.flush()
        }
    }

    val detail by controller.detail.collectAsState()
    val page by controller.page.collectAsState()
    val partial by controller.partial.collectAsState()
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
            drafts?.clear(DraftBook.chatKey(chatId))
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

    // The draft, from the app's book when there is one. The fallback keeps this
    // view usable when it is built without a store (nothing in the app does, but
    // a composable that silently stops accepting typing is not a good failure).
    val fallback = remember { MutableStateFlow(emptyMap<String, String>()) }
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
    // A send that never went out must not take the typing with it. The composer
    // is emptied the instant Send is pressed — a box that stays full for the
    // length of a 128 MB upload gets pressed a second time — so a send that is
    // cancelled before it posts has to put the text back. Folded in rather than
    // assigned: the composer stayed live and may have taken more typing since.
    // Never for a chat that was deleted out from under the send, though: the
    // delete path clears this draft on purpose, and a key whose chat can never be
    // opened again is rewritten on every keystroke in every other chat, forever.
    val restoreDraft: (String) -> Unit = { text ->
        if (!controller.deleted.value) {
            val typedSince = drafts?.get(draftKey) ?: fallback.value[draftKey].orEmpty()
            setDraft(appendDropped(text, typedSince))
        }
    }

    // The host's quick-action wording, and the verbs bound to THIS chat's
    // composer. Null wording is the 3.0.x probe: the menu narrows to Quote.
    val status by (store?.status ?: remember { MutableStateFlow<Status?>(null) }).collectAsState()
    val quickActions = status?.quickActions
    // Whether this daemon stores a chat's fast-mode choice (appd 3.14.0): the
    // same probe the Settings row reads, so the option exists exactly where it works.
    val fastSupported by (store?.claudeSettingsAvailable ?: remember { MutableStateFlow<Boolean?>(null) }).collectAsState()
    val selectionVerbs = rememberSelectionVerbs(store, draftKey, detail?.mode, quickActions)

    val events = page?.events ?: emptyList()
    val rows = remember(events) { TranscriptGroups.group(events) }
    val rowKeys = remember(rows) { TranscriptGroups.keys(rows) }
    val streaming = partial.isNotEmpty() || activity != null
    val busy = running || streaming || pendingSend != null
    val itemCount = rows.size + (if (pendingSend != null) 1 else 0) + (if (streaming) 1 else 0)

    val listState = rememberLazyListState()
    // The wheel is this client's finger. Without a count of real scroll input the
    // follow latch has nothing a mouse can break — see FollowNewest — and reading
    // back through a live conversation is impossible: every token yanks the view
    // to the tail again.
    val scrolls = remember(chatId) { mutableStateOf(0) }
    // And so is the scrollbar's thumb, which moves the list without the list
    // seeing an event: shared with PaneScrollbar below.
    val thumb = remember(chatId) { MutableInteractionSource() }
    // partial.length is what makes a live answer follow: the item count does not
    // change while tokens arrive into the same block.
    val follow = FollowNewest(
        listState = listState,
        itemCount = itemCount,
        revision = tailRevision(page?.nextOffset, events.size, partial.length, activity, pendingSend),
        key = chatId,
        scrolls = scrolls,
        scrollbar = thumb,
    )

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
        ChatTopBar(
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
        )
        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)

        notice?.let {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { controller.dismissNotice() }) { Text("dismiss") }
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
        Box(Modifier.weight(1f)) {
            when {
                // NOT the empty state. A conversation that failed to load looks
                // identical to one that has never run, and drawing history's
                // absence when the history is merely unread reads as data loss.
                loadError != null && !streaming -> LoadFailed(loadError) { controller.retry() }

                page == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                }

                events.isEmpty() && !streaming && pendingSend == null ->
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
                    // Edit / Delete on the queued bubbles, by pendingId; the
                    // transcript is read again after every answer, since that is
                    // where a chat's queued messages live.
                    val pendingEdits = rememberQueuedMessages(
                        chatId, chat = true,
                        onDelete = { pid -> client.deleteChatPending(chatId, pid) },
                        onEdit = { pid, text -> client.editChatPending(chatId, pid, text) },
                        onAnswered = { controller.loadTranscript() },
                    )
                    SelectionContainer {
                      CompositionLocalProvider(LocalQueuedMessages provides pendingEdits) {
                        // The rows are the phone's rows and carry no outer margin of
                        // their own, so the gap between them belongs to whoever lists
                        // them — and that gap is a density decision the shell owns,
                        // not a property of a transcript row.
                        val metrics = LocalTranscriptMetrics.current
                        LazyColumn(
                            Modifier.fillMaxSize().padding(horizontal = 16.dp)
                                .onScrollInput { scrolls.value++ },
                            state = listState,
                            contentPadding = PaddingValues(vertical = metrics.rowPadding),
                            verticalArrangement = Arrangement.spacedBy(metrics.rowSpacing),
                        ) {
                            // ⚠ D-24. Every row the conversation is made of goes
                            // through the same reading measure — the answer, the
                            // message still going out, and the turn arriving —
                            // or the column would change width as a reply lands.
                            items(rows.size, key = { rowKeys[it] }) { i ->
                                TranscriptColumn {
                                    TranscriptRowItem(rows[i], onCopy = rememberCopy())
                                }
                            }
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
                            item("queued-notes") { TranscriptColumn { QueuedEditNotes(pendingEdits, rememberCopy()) } }
                            if (streaming) {
                                item("streaming") { TranscriptColumn { StreamingBlock(partial, activity) } }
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
            SuggestionChips(suggestions, onPick = setDraft)
        }

        // Claude asked for a NEW SESSION (appd 3.17). A chat has no pane to steer
        // to, so the compact card is the answerable surface, pinned above the
        // composer like a session's. The clock is for the expiry line.
        val questions by controller.questions.collectAsState()
        val cardQuestion = PromptGate.cardQuestion(questions)
        if (cardQuestion != null) {
            val answering by controller.answering.collectAsState()
            val answerNote by controller.answerNote.collectAsState()
            val questionDrafts by controller.questionDrafts.collectAsState()
            BoxWithConstraints(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                QuestionCard(
                    question = cardQuestion,
                    answering = answering,
                    note = answerNote,
                    maxHeight = this@BoxWithConstraints.maxHeight * 0.7f,
                    draft = questionDrafts[cardQuestion.id] ?: QuestionDraft.of(cardQuestion),
                    onDraft = { controller.setQuestionDraft(cardQuestion.id, it) },
                    onAnswer = { body -> controller.answerQuestion(cardQuestion, body) },
                    nowMs = System.currentTimeMillis(),
                )
            }
        }

        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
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
            onSent = clearDraft,
            onRestore = restoreDraft,
            history = history,
            onRecord = { store?.sentHistory?.record(draftKey, it) },
            attachments = attachments,
            scope = scope,
            running = running,
            onStop = { controller.cancel() },
            pads = if (padsAvailable == true) pads else emptyList(),
            padRefId = padRefs[padRefKey],
            onPadRef = { store?.setPadRef(padRefKey, it) },
            onSend = { text, padId ->
                controller.send(text, scratchpadId = padId)
                // The reference rides ONE message, like a staged photo.
                store?.setPadRef(padRefKey, null)
            },
        )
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
 * [onRestore] is the other half of that: clearing first is only safe when the
 * work cannot be cancelled, and this work waits on an upload inside a scope that
 * dies with the view.
 */
@Composable
private fun Composer(
    sealedRun: Boolean = false,
    /** The way out of a finished Round; null when there is nothing to carry on. */
    onContinueRound: (() -> Unit)? = null,
    draft: String,
    onDraft: (String) -> Unit,
    onSent: () -> Unit,
    onRestore: (String) -> Unit,
    history: List<String>,
    onRecord: (String) -> Unit,
    attachments: AttachmentController,
    scope: kotlinx.coroutines.CoroutineScope,
    running: Boolean,
    onStop: () -> Unit,
    pads: List<com.silencelen.huginn.data.Scratchpad> = emptyList(),
    padRefId: String? = null,
    onPadRef: (String?) -> Unit = {},
    /** The message, and the page riding with it — the daemon composes the frame. */
    onSend: (String, String?) -> Unit,
) {
    if (sealedRun) {
        SealedNote(Modifier.fillMaxWidth(), onContinue = onContinueRound)
        return
    }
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
    val canSend = draft.isNotBlank() || pending.any { it.status != AttachStatus.FAILED }

    // Up/Down recalls previously sent messages, like a shell. The reducer is in
    // :core (HistoryWalk); this holds only the active walk. The composer is
    // recreated per chat, so a plain remember resets it per conversation.
    val recall = remember { mutableStateOf<HistoryWalk.Cursor?>(null) }

    val submit: () -> Unit = {
        if (canSend) {
            val body = draft
            if (body.isNotBlank()) onRecord(body)      // recorded BEFORE the send can fail
            recall.value = null
            onSent()
            var posted = false
            scope.launch {
                try {
                    val taken = attachments.take()
                    val full = composeMessage(body, taken.markers)
                    // Cancellation is cooperative, so a scope killed while take()
                    // was returning would otherwise let this through to a launch
                    // that never runs, and count as sent.
                    ensureActive()
                    if (full.isNotEmpty()) onSend(full, padRefId)
                    posted = true
                } finally {
                    // take() parks for the whole upload — up to 20s — on a scope
                    // that dies with this view, so switching chats or closing the
                    // chat mid-upload cancels the send. The draft is already
                    // cleared by then: without this the message is simply gone,
                    // with no error and nothing left to retry from.
                    if (!posted) onRestore(body)
                }
            }
        }
    }

    AttachFilePicker(picking) { files ->
        picking = false
        if (files.isNotEmpty()) attachments.attachFiles(files)
    }

    Column(
        Modifier.fillMaxWidth()
            .attachmentDropTarget(
                controller = attachments,
                onText = { onDraft(appendDropped(draft, it)) },
                onDragOver = { dragOver = it },
            )
            .background(
                if (dragOver) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.background
            )
            .padding(12.dp),
    ) {
        // ONLY when one is set. The empty-state invitation moved into the attach
        // button's chooser; what stays is the mark that a whole page is riding
        // out with this message — beside the file chip on ONE wrapping line, so
        // two attachments cost one band rather than two.
        val chosenPad = pads.firstOrNull { it.id == padRefId }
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
                TextButton(onClick = { attachments.dismissFailure() }) { Text("dismiss") }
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
        var field by remember { mutableStateOf(TextFieldValue(draft)) }
        if (field.text != draft) {
            field = TextFieldValue(draft, TextRange(draft.length))
        }
        // The shape is [ComposerFrame], shared with the session composer: below
        // ~560dp of composer the field takes the whole width and Attach, Stop and
        // Send become their own icons on a line beneath it. Nothing about the
        // keyboard moves — see the block below, which is unchanged.
        ComposerFrame(
            attach = { layout ->
                AttachButton(
                    layout = layout,
                    pads = pads,
                    padRefId = padRefId,
                    onPadRef = onPadRef,
                    onPickFile = { picking = true },
                )
            },
            actions = { layout ->
                if (running) {
                    ComposerAction(layout, "Stop", Icons.Outlined.Stop, onStop)
                }
                // ONE send button whatever the state. A separate "Queue" verb was a
                // second control for the same act — the message goes to the same
                // place, and the transcript says it is waiting.
                ComposerAction(
                    layout,
                    "Send",
                    Icons.AutoMirrored.Outlined.Send,
                    submit,
                    enabled = canSend,
                    prominent = true,
                )
            },
        ) { fieldModifier, layout ->
            OutlinedTextField(
                value = field,
                onValueChange = { field = it; onDraft(it.text); exitRecallIfDiverged(recall, it.text) },
                modifier = fieldModifier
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
                        when {
                            e.type != KeyEventType.KeyDown -> false
                            e.key == Key.Enter && e.isShiftPressed -> {
                                val next = newlineIn(field)
                                field = next
                                onDraft(next.text)
                                true
                            }
                            e.key == Key.Enter -> { submit(); true }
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
                            e.isCtrlPressed && e.key == Key.V -> AwtTransfer.consumeClipboard(attachments)
                            bareArrowOrEsc -> handleHistoryKey(
                                e.key, field, recall, history, suppressed = false,
                                setField = { field = it }, onDraft = onDraft,
                            )
                            else -> false
                        }
                    },
                // ONE LINE, ALWAYS. The keyboard lesson is worth carrying, but an
                // unbounded placeholder is what made an EMPTY composer 145px tall
                // at 900 wide and five lines tall at 420 — the box grew to fit a
                // sentence about the box. Ellipsised at desk widths, and dropped
                // whole under the breakpoint (half a sentence about Shift+Enter
                // teaches nothing; F1 still carries all of it).
                placeholder = {
                    Text(
                        if (running) {
                            "Send anyway — it will queue behind this turn"
                        } else {
                            Composer.placeholder(
                                "Message…",
                                "Enter to send · Shift+Enter for a new line · paste, drop or clip a file",
                                layout,
                            )
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                textStyle = MaterialTheme.typography.bodyMedium,
                // The house field (ui/system/Composer.kt): the 20 dp outlined box.
                shape = RoundedCornerShape(Scale.s20),
            )
        }
    }
}

/** The turn currently arriving: markdown as it lands, then what it is doing. */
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
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
