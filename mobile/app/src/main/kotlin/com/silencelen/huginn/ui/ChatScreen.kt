package com.silencelen.huginn.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.ModelChoice
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.system.SENT_LATER
import kotlinx.coroutines.launch
import com.silencelen.huginn.data.TranscriptPage
import androidx.compose.foundation.border

/**
 * A chat. The history is the session's real Claude Code transcript, rendered by
 * the same code as a tmux session's conversation, so a chat shows thinking, tool
 * results and subagent output rather than the flat digest v1 kept. The live SSE
 * stream is still used while a turn is in flight, because the transcript is only
 * written as blocks complete and a phone should see tokens as they arrive.
 */
@Composable
fun ChatScreen(
    /**
     * The way out of a finished Round. Null when there is nothing to carry
     * forward — an all-clear round needs no door, and an offer on every sealed
     * run is an offer that means nothing on the ones that do.
     */
    onContinueRound: (() -> Unit)? = null,
    page: TranscriptPage?,
    /** Why the transcript could not be read, when it could not. */
    error: String?,
    /**
     * The chat ran, and the host no longer has its messages — Claude Code sweeps
     * its own transcripts. NOT an error and nothing to retry, but it must not be
     * drawn as the empty state of a chat that never ran. See [chatEmptyCopy].
     */
    messagesGone: Boolean = false,
    /** What was sent last, until [page] has it. */
    justSent: com.silencelen.huginn.data.SendingMessage? = null,
    /** What the server has written down of the chat itself: where somebody stopped it, and what became of a first message. See [ChatStops]. */
    record: com.silencelen.huginn.data.ChatDetail? = null,
    onRetry: () -> Unit,
    /** What is finished of the answer, until [page] has it. */
    finished: com.silencelen.huginn.data.Written = com.silencelen.huginn.data.Written(),
    streamingText: String?,
    activeTool: String?,
    sending: Boolean,
    mode: String,
    model: String?,
    effort: String?,
    models: List<ModelChoice>,
    /** The daemon's pin condition — history exists — which shapes the model menu. */
    started: Boolean,
    /** A local chat between send and first token: the model is loading, say so. */
    waking: Boolean = false,
    onSetOptions: (String?, String?) -> Unit,
    onMode: (String) -> Unit,
    onEscalate: (() -> Unit)? = null,
    /** The chat's fast-mode choice and whether this daemon stores one (appd 3.14.0). */
    fast: Boolean? = null,
    fastSupported: Boolean = false,
    onFast: (com.silencelen.huginn.data.ChatFast) -> Unit = {},
    chatId: String,
    /** Delete / reword one queued message by its pendingId (appd 3.22.0); see QueuedEdits. */
    onDeletePending: suspend (String) -> com.silencelen.huginn.data.QueueEditResult =
        { com.silencelen.huginn.data.QueueEditResult.unsupported() },
    onEditPending: suspend (String, String) -> com.silencelen.huginn.data.QueueEditResult =
        { _, _ -> com.silencelen.huginn.data.QueueEditResult.unsupported() },
    /** After any answer: the queued events live in the transcript, so it is read again. */
    onPendingAnswered: () -> Unit = {},
    suggestions: List<String>,
    voiceReady: Boolean,
    onVoicePermission: () -> Unit,
    draft: String,
    /** A finished Round run: readable, but closed to new messages. */
    sealedRun: Boolean = false,
    onDraft: (String) -> Unit,
    onSend: (String) -> Unit,
    onCancel: () -> Unit,
    onCopy: (String) -> Unit,
    attachments: List<AttachChipItem> = emptyList(),
    onAttach: (List<android.net.Uri>) -> Unit = {},
    onAttachFile: (List<android.net.Uri>) -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onPasteImage: () -> Unit = {},
    /** Empty against a daemon with no scratchpads, which hides the control. */
    pads: List<com.silencelen.huginn.data.Scratchpad> = emptyList(),
    padRefId: String? = null,
    onPadRef: (String?) -> Unit = {},
    // ------------------------------------------------- selection (3.0.2)
    /** The host's quick-action wording; null narrows the bar to Quote. */
    quickActions: com.silencelen.huginn.data.QuickActions? = null,
    /** What this chat's Claude is asking (appd 3.17: `session` requests). */
    questions: List<com.silencelen.huginn.data.SessionQuestion> = emptyList(),
    questionDrafts: Map<String, QuestionDraft> = emptyMap(),
    queuedDrafts: QueuedDraftBook? = null,
    onQuestionDraft: (String, QuestionDraft) -> Unit = { _, _ -> },
    onAnswerQuestion: (com.silencelen.huginn.data.SessionQuestion, kotlinx.serialization.json.JsonObject) -> Unit = { _, _ -> },
    /** The daemon's refusal of the last answer, drawn under the card. */
    questionNote: String? = null,
    questionAnswering: Boolean = false,
    /** A long-press verb was picked, with the row's whole text. */
    onSelectionAction: (SelectionAction, String) -> Unit = { _, _ -> },
    /** Something of its own right above the message box, as on a session ([SessionScreen]). */
    overMessage: @Composable (LazyListState, MutableInteractionSource, free: Boolean) -> Unit = { _, _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var voiceOpen by remember { mutableStateOf(false) }
    // Hoisted, keyed on the chat: switching chats must not carry a selection into
    // a transcript the selected text is not in.
    var selection by remember(chatId) { mutableStateOf(SelectionMode.NONE) }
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
    val onItsWay = justSent?.takeIf { it.chatId == chatId && !it.arrived(page) }?.text
    val events = remember(page, record, messagesGone, onItsWay) { ChatStops.conversation(page, record, messagesGone, onItsWay) }
    val rows = remember(events, page?.cut) { TranscriptGroups.group(events, page?.cut == true) }
    val rowKeys = remember(rows) { TranscriptGroups.keys(rows) }
    // What waits stands at the end, under the answer that it waits for, as on the computer. The server has it at the end of the page already.
    val waiting = remember(rows) { rows.size - rows.takeLastWhile { (it as? TranscriptGroups.Row.Single)?.event?.queued == true }.size }
    val streaming = streamingText != null || activeTool != null
    val written = remember(finished, events) { finished.without(events) }
    val atWork = (if (onItsWay != null) 1 else 0) + written.parts.size + (if (streaming) 1 else 0)
    val itemCount = rows.size + atWork

    // streamingText.length is what makes a live answer follow: the item count does
    // not change while tokens arrive into the same block.
    //
    // ⚠ THE SHARED LATCH (`:ui` Follow.kt), not a copy of it. The phone had its own
    // (`AutoScrollToNewest`), which scrolled only when content changed: the
    // suggestion chips arriving under the list after a turn, or the keyboard
    // opening, took their height out of the viewport and left the newest message
    // below the fold. The desktop's fix for exactly that lives in the shared one,
    // and so do its tests.
    val drags = remember(chatId) { MutableInteractionSource() }
    val pendingEdits = rememberQueuedMessages(
        chatId, chat = true,
        onDelete = onDeletePending, onEdit = onEditPending, onAnswered = onPendingAnswered, book = queuedDrafts,
    )
    // Left while reading further up, for something this is still behind: they come back to where they read.
    var readingUp by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val stays = remember { readingUp }
    val reading = rememberReading(listState, chatId)
    val follow = FollowNewest(
        listState = listState,
        reading = reading,
        itemCount = itemCount,
        revision = tailRevision(page?.nextOffset, events.size, written, streamingText?.length, onItsWay, activeTool, pendingEdits.says),
        key = chatId,
        scrollbar = drags,
        writing = pendingEdits.writing(rows, rowKeys),
        stays = stays,
        // An answer that is being written stands over what waits for its end.
        above = atWork,
    )
    LaunchedEffect(follow.following) { readingUp = !follow.following }

    if (voiceOpen) {
        VoiceSheet(
            micGranted = voiceReady,
            onRequestMic = onVoicePermission,
            sending = sending,
            streamingText = streamingText,
            lastAnswer = remember(events) {
                events.lastOrNull { it.kind == "assistant" && !it.sidechain }?.text
            },
            onSend = { onSend(it) },
            onDismiss = { voiceOpen = false },
        )
    }

    // ⚠⚠ THE COLUMN PAYS THE KEYBOARD, not the composer row (2026-11-03): paid
    // on the row, a session-request card capped from the column's full height
    // and the keyboard's padding overflowed it together, and "Decline, and tell
    // Claude" was laid out under the keyboard, where a tap typed a letter
    // instead. See `keyboardPadding` and ComposerStack.
    Column(Modifier.fillMaxSize().keyboardPadding()) {
        // Model and effort apply to the next turn; a run already in flight keeps
        // what it started with, because the flags are fixed when it spawns.
        if (!typingInLowWindow()) ChatOptionsBar(
            mode = mode,
            model = model,
            effort = effort,
            models = models,
            enabled = !sending,
            started = started,
            onModel = { onSetOptions(it, null) },
            onEffort = { onSetOptions(null, it) },
            onMode = onMode,
            onEscalate = onEscalate,
            fast = fast,
            fastSupported = fastSupported,
            onFast = onFast,
        )
        if (error != null && !streaming) {
            // NOT the empty state. A chat that failed to load looks identical to a
            // chat that has never run, and drawing history's absence when the
            // history is merely unread reads as data loss. Nothing polls a chat, so
            // the way back has to be offered rather than waited for.
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
            ) {
                EmptyState("Could not load this conversation", error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    TextButton(onClick = onRetry) { Text("Try again") }
                }
            }
        } else if (page == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp)
            }
        } else if (events.isEmpty() && written.parts.isEmpty() && !streaming) {
            // ⚠ TWO DIFFERENT NOTHINGS. A chat that has never run introduces its
            // mode; a chat whose messages the host has swept says THAT, because
            // the list row the reader just came from still quotes its last answer.
            val empty = chatEmptyCopy(messagesGone, mode)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState(empty.title, empty.body)
            }
        } else {
            // ⚠ THE WEIGHT LIVES ON THE PLAIN BOX, never on the SelectionContainer.
            // Handed it directly, the scroll area takes the whole remaining height
            // and the composer is laid out past the bottom edge and clipped away —
            // a chat with no way to type into it, and nothing in the logs. Proven
            // on the desktop at ChatView.kt:314; inherited here rather than
            // rediscovered.
            Box(Modifier.weight(1f).fillMaxWidth()) {
              // ⚠⚠ OUTSIDE the SelectionContainer, not among its children:
              // SelectionContainer reads `LocalTextToolbar.current` in its own
              // composition scope, so the gate this file provided INSIDE it from
              // 3.1.1 to 3.5.0 was never the toolbar the selection used. See
              // GatedTextToolbar, and SessionScreen, which had the same seam.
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
                    // Around the transcript ONLY: the composer is not a row.
                    LocalTranscriptSelection provides TranscriptSelectionHost { text, at ->
                        selection = SelectionMode.begin(text, rowTimeWords(at))
                    },
                    // Edit / Delete on the queued bubbles, by pendingId.
                    LocalQueuedMessages provides pendingEdits,
                    LocalPlanOnCard provides PromptGate.cardQuestion(questions)?.planShownWhole(ask = false),
                ) {
                  LazyColumn(
                      state = listState,
                      modifier = Modifier.fillMaxSize().keepsReading(reading),
                      contentPadding = androidx.compose.foundation.layout.PaddingValues(
                          start = 14.dp, end = 14.dp, top = 8.dp, bottom = 10.dp,
                      ),
                      verticalArrangement = Arrangement.spacedBy(9.dp),
                  ) {
                      fun said(from: Int, to: Int) = items(to - from, key = { rowKeys[from + it] }) { i -> TranscriptRowItem(rows[from + i], onCopy) }
                      said(0, waiting)
                      onItsWay?.let { text -> item(key = "sending") { TranscriptEventItem(TranscriptEvent(seq = -1, kind = "user", text = text), onCopy = onCopy) } }
                      // As the conversation draws them, which has them in a moment.
                      items(written.parts.size, key = { "written ${written.gone + it}" }) { i ->
                          TranscriptEventItem(TranscriptEvent(seq = -3 - i, kind = "assistant", text = written.parts[i]), onCopy = onCopy)
                      }
                      if (streaming) {
                          item(key = "streaming") { StreamingItem(streamingText, activeTool, waking, onCopy) }
                      }
                      said(waiting, rows.size)
                      item(key = "queued-notes") { QueuedEditNotes(pendingEdits, onCopy) }
                  }
                }
              }
              }
              }
              // The shared pill, floating over the list's bottom edge (`:ui`
              // Follow.kt): "Back to bottom" while scrolled up, "New messages"
              // once something landed below. It lands with the same
              // scrollToNewest the latch uses, or the latch never re-arms.
              BackToBottomPill(follow.away, follow.unseen) {
                  scope.launch { listState.scrollToNewest(itemCount, animate = true) }
              }
            }
        }

        // Same contract as the session chips: a suggestion FILLS the composer,
        // yields to typing, and clears when a new turn starts.
        // The shared row — same cap, same contract, one implementation. See
        // SuggestionChips: a chip inside a horizontal scroll has no width to
        // ellipsise against unless it is given one.
        if (suggestions.isNotEmpty() && !streaming && !sending && draft.isBlank()) {
            SuggestionChips(suggestions, onPick = onDraft)
        }

        // Claude asked for a NEW SESSION. A chat has no pane to steer to, so the
        // compact card is the answerable surface, pinned above the composer like
        // a session's and scrolling inside a cap for the same reason.
        val cardQuestion = PromptGate.cardQuestion(questions)
        overMessage(listState, drags, cardQuestion == null && !selection.active)
        // ⚠⚠ MEASURED FROM THE BOTTOM UP (ComposerStack), as on a session: the
        // composer first, then the verbs bar, then the card inside what is left.
        ComposerStack(
            card = {
                if (cardQuestion != null) {
                    // The stack hands this box the card's whole cap (CardRoom).
                    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                        // "Tell Claude why" comes into view with "Decline, and
                        // tell Claude" under it (FieldInView).
                        RoomBelowFocused {
                            QuestionCard(
                                question = cardQuestion,
                                answering = questionAnswering,
                                note = questionNote,
                                maxHeight = if (constraints.hasBoundedHeight) this@BoxWithConstraints.maxHeight
                                else androidx.compose.ui.unit.Dp.Unspecified,
                                draft = questionDrafts[cardQuestion.cardKey] ?: QuestionDraft.of(cardQuestion),
                                onDraft = { onQuestionDraft(cardQuestion.cardKey, it) },
                                onAnswer = { body -> onAnswerQuestion(cardQuestion, body) },
                                nowMs = com.silencelen.huginn.data.ServerClock.app.nowMs(),
                            )
                        }
                    }
                }
            },
            // The long-press verbs, ABOVE the composer so the text stays visible while
            // the verb is chosen. Nothing here sends — every one of them stages.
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
                Composer(
                    sealedRun = sealedRun,
                    onContinueRound = onContinueRound,
                    pads = pads,
                    padRefId = padRefId,
                    onPadRef = onPadRef,
                    draft = draft,
                    onDraft = onDraft,
                    sending = sending,
                    mode = mode,
                    micGranted = voiceReady,
                    onRequestMic = onVoicePermission,
                    onVoiceOpen = { voiceOpen = true },
                    attachments = attachments,
                    onAttach = onAttach,
                    onAttachFile = onAttachFile,
                    onRemoveAttachment = onRemoveAttachment,
                    onPasteImage = onPasteImage,
                    onSend = {
                        val t = draft.trim()
                        // A photo alone is a complete message: "what is this?" is implied
                        // by having attached it, and the send path builds the marker text.
                        if (t.isNotEmpty() || attachments.any { it.state != AttachChipState.FAILED }) onSend(t)
                    },
                    onCancel = onCancel,
                )
            },
        )
    }
}

/**
 * The turn currently arriving. Rendered as markdown like a finished answer so the
 * text does not visibly reflow when the block completes and the transcript
 * replaces it.
 */
@Composable
private fun StreamingItem(text: String?, activeTool: String?, waking: Boolean, onCopy: (String) -> Unit) {
    Column {
        if (!text.isNullOrEmpty()) {
            MarkdownText(text, onCopy)
        }
        if (activeTool != null) {
            Spacer(Modifier.size(6.dp))
            TranscriptEventItem(
                TranscriptEvent(kind = "tool", name = activeTool, input = "running"),
                onCopy,
            )
        } else if (text.isNullOrEmpty() && waking) {
            // A cold local model takes up to ~30s to load; a generic thinking
            // shimmer over that silence reads as a hang. Name what is happening.
            Text(
                "starting the local model…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (text.isNullOrEmpty()) {
            ThinkingLine()
        }
    }
}

/** A slow pulse rather than a spinner: this waits on a model, not on a network. */
@Composable
private fun ThinkingLine() {
    val transition = rememberInfiniteTransition(label = "thinking")
    val a by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "alpha",
    )
    Text(
        "thinking",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.alpha(a),
    )
}

@Composable
private fun Composer(
    sealedRun: Boolean = false,
    /** The way out of a finished Round; null when there is nothing to carry on. */
    onContinueRound: (() -> Unit)? = null,
    pads: List<com.silencelen.huginn.data.Scratchpad> = emptyList(),
    padRefId: String? = null,
    onPadRef: (String?) -> Unit = {},
    draft: String,
    onDraft: (String) -> Unit,
    sending: Boolean,
    mode: String,
    micGranted: Boolean,
    onRequestMic: () -> Unit,
    onVoiceOpen: () -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    attachments: List<AttachChipItem> = emptyList(),
    onAttach: (List<android.net.Uri>) -> Unit = {},
    onAttachFile: (List<android.net.Uri>) -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onPasteImage: () -> Unit = {},
) {
    // REPLACED, not disabled beside a note. The daemon refuses a send to a sealed
    // run with 409, and offering an input that cannot deliver is the kind of small
    // dishonesty that makes a working feature feel broken. Returning early here
    // rather than at the call site keeps the decision in one place, and the scope
    // of the `return` unambiguous.
    if (sealedRun) {
        // the navigation inset, like the Surface below it: the Scaffold sets
        // contentWindowInsets to zero precisely because every composer owns its own
        // inset, so a replacement that forgot it would sit under the system bar.
        SealedNote(Modifier.fillMaxWidth().systemNavPadding(), onContinue = onContinueRound)
        return
    }
    // A photo alone is a complete message; a FAILED one is not.
    val canSend = draft.isNotBlank() || attachments.any { it.state != AttachChipState.FAILED }
    // THE SHARED COMPOSER (ui/system/Composer.kt): the outlined field, attach and
    // mic as plain icons, Send as the one filled circle, Stop as a plain outlined
    // one. What sends and when is unchanged: Stop still replaces Send exactly when
    // a turn is running and nothing is typed.
    com.silencelen.huginn.ui.system.Composer(
        value = draft,
        onValueChange = onDraft,
        onSend = onSend,
        placeholder = if (sending) SENT_LATER.first()
        else if (mode == "act") "Ask huginn to do something"
        else "Ask huginn",
        placeholderShorter = if (sending) SENT_LATER.drop(1) else emptyList(),
        canSend = canSend,
        // Nothing typed: the useful action on a running turn is to stop it.
        stopInstead = sending && draft.isBlank(),
        onStop = onCancel,
        // The NAVIGATION BAR only: the chat's column pays the keyboard
        // (keyboardPadding), and its inset covers the bar while it is up.
        rowModifier = Modifier.systemNavPadding(),
        header = {
            // Above the box rather than inside the row: the reference is a fact about
            // the message being written, and the row below is already four controls
            // deep on a phone. ONLY when one is set — the invitation to attach moved
            // into the attach button's chooser, which is where "attach" already lives.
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
        trailing = {
            // Voice MODE, distinct from dictation: a hands-free loop that listens,
            // sends, reads the answer aloud, and listens again.
            IconButton(
                // ALWAYS opens the sheet. The permission ask happens inside it,
                // visibly — a tap that can silently do nothing is a broken button,
                // and on some builds a permission request IS silently denied.
                onClick = onVoiceOpen,
                modifier = Modifier.size(46.dp),
            ) {
                Icon(
                    Icons.Outlined.GraphicEq,
                    contentDescription = "Voice conversation",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}
