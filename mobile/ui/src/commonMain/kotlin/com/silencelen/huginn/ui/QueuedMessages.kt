package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.TranscriptEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What a queued bubble may do, provided by the shell that holds the client.
 * Absent (the default, an archived transcript, a test) means no actions at all.
 */
interface QueuedMessageHost {
    fun actions(ev: TranscriptEvent): QueuedEdits.Actions
    fun delete(ev: TranscriptEvent)
    fun edit(ev: TranscriptEvent, text: String)
}

val LocalQueuedMessages = staticCompositionLocalOf<QueuedMessageHost?> { null }

/**
 * The edits of one session or chat: the [QueuedEdits.State], the requests, and
 * the queue to draw. Shared by both shells so the rules cannot drift; the shell
 * hands in the client calls and what to refresh after an answer.
 *
 * [chat] picks the gate: a chat bubble acts by its pendingId, a session bubble
 * by the item of [queue] it was drawn from.
 */
class QueuedMessageController internal constructor(
    private val scope: CoroutineScope,
    private val chat: Boolean,
) : QueuedMessageHost {

    var state: QueuedEdits.State by mutableStateOf(QueuedEdits.State())
        internal set

    /**
     * The session's polled queue. By IDENTITY: a new poll is a new instance, and
     * that is what retires the answer's queue ([QueuedEdits.State.queue]).
     *
     * ⚠ READ FROM THE SHELL'S OWN STATE ([rememberPolledQueue]), NEVER WRITTEN
     * HERE WHILE THE SHELL COMPOSES (F2). It was a state the shell set on every
     * composition, and every pane frame brings a new `ccQueue` from the daemon
     * (one a second behind a working session), so each frame composed the
     * conversation twice: once for the frame, then again because composing it
     * had written this.
     */
    val polled: CcQueue? get() = polledFrom?.value

    /** Where [polled] is read from: null for a chat, which has no polled queue. */
    internal var polledFrom: State<CcQueue?>? = null

    internal var onDelete: suspend (String) -> QueueEditResult = { QueueEditResult.unsupported() }
    internal var onEdit: suspend (String, String) -> QueueEditResult = { _, _ -> QueueEditResult.unsupported() }
    internal var onAnswered: () -> Unit = {}

    /** The queue a session draws: the last answer's, until a newer poll arrives. */
    val queue: CcQueue? get() = state.queue(polled)

    override fun actions(ev: TranscriptEvent): QueuedEdits.Actions =
        if (chat) QueuedEdits.chatActions(ev, state) else QueuedEdits.sessionActions(ev.pendingId, queue, state)

    override fun delete(ev: TranscriptEvent) = run(ev) { id -> onDelete(id) }

    override fun edit(ev: TranscriptEvent, text: String) = run(ev) { id -> onEdit(id, text) }

    fun dismiss() { state = state.dismiss() }

    private fun run(ev: TranscriptEvent, call: suspend (String) -> QueueEditResult) {
        val id = ev.pendingId ?: return
        if (!actions(ev).enabled) return
        val next = state.begin(id) ?: return
        state = next
        val against = polled
        scope.launch {
            state = try {
                state.finish(id, call(id), ev.text, against)
            } catch (c: CancellationException) {
                state = state.copy(inFlight = null)
                throw c
            } catch (e: Exception) {
                state.failed(id, e.message)
            }
            onAnswered()
        }
    }
}

/**
 * One controller per [key] (a session name, a chat id). [onAnswered] runs after
 * every answer — a chat reloads its transcript there; a session's fresh queue is
 * already applied through [QueuedMessageController.queue].
 *
 * @param polled a session's polled queue, as a state the shell already holds
 *   ([rememberPolledQueue] over its pane); none for a chat.
 */
@Composable
fun rememberQueuedMessages(
    key: String,
    chat: Boolean,
    onDelete: suspend (String) -> QueueEditResult,
    onEdit: suspend (String, String) -> QueueEditResult,
    onAnswered: () -> Unit = {},
    polled: State<CcQueue?>? = null,
): QueuedMessageController {
    val scope = rememberCoroutineScope()
    val c = remember(key, chat) { QueuedMessageController(scope, chat) }
    val del by rememberUpdatedState(onDelete)
    val ed by rememberUpdatedState(onEdit)
    val after by rememberUpdatedState(onAnswered)
    c.onDelete = { id -> del(id) }
    c.onEdit = { id, text -> ed(id, text) }
    c.onAnswered = { after() }
    // Where to read it, not the value: no snapshot write while composing.
    c.polledFrom = polled
    return c
}

/**
 * A session's polled queue out of its pane's state, for [rememberQueuedMessages]:
 * by the queue's own IDENTITY, so whatever reads it recomposes for a new queue
 * and not for every other change to the pane.
 */
@Composable
fun rememberPolledQueue(screen: State<Screen?>): State<CcQueue?> =
    remember(screen) { derivedStateOf(referentialEqualityPolicy()) { screen.value?.ccQueue } }

/**
 * The quiet line under a queued bubble: `queued`, then Edit and Delete when the
 * host offers them. Edit opens the words in place; Save with nothing left asks
 * before deleting; Delete always asks once. Nothing here is error-coloured.
 */
@Composable
internal fun QueuedBubbleFooter(ev: TranscriptEvent, editing: String?, onEditing: (String?) -> Unit) {
    val host = LocalQueuedMessages.current
    val actions = host?.actions(ev) ?: QueuedEdits.Actions.NONE
    var asking by remember(ev.pendingId) { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (editing != null && actions.edit) {
        OutlinedTextField(
            value = editing,
            onValueChange = { onEditing(it) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            textStyle = MaterialTheme.typography.bodyMedium,
            enabled = actions.enabled,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { onEditing(null) }, contentPadding = QUIET_PAD) {
                Text("Cancel", style = MaterialTheme.typography.labelMedium)
            }
            TextButton(
                enabled = actions.enabled,
                contentPadding = QUIET_PAD,
                onClick = {
                    if (editing.isBlank()) asking = true
                    else { host?.edit(ev, editing); onEditing(null) }
                },
            ) { Text("Save", style = MaterialTheme.typography.labelMedium) }
        }
    } else {
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("queued", style = MaterialTheme.typography.labelSmall, color = muted)
            if (actions.edit) {
                TextButton(
                    enabled = actions.enabled,
                    onClick = { onEditing(ev.text.orEmpty()) },
                    contentPadding = QUIET_PAD,
                    modifier = Modifier.heightIn(min = 32.dp),
                ) { Text("Edit", style = MaterialTheme.typography.labelSmall) }
            }
            if (actions.delete) {
                TextButton(
                    enabled = actions.enabled,
                    onClick = { asking = true },
                    contentPadding = QUIET_PAD,
                    modifier = Modifier.heightIn(min = 32.dp),
                ) { Text("Delete", style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
    if (asking) {
        // ⚠⚠ DisableSelection, AND IT IS WHAT STOPS THE DESKTOP CRASHING. This
        // footer is drawn inside the conversation's SelectionContainer (both
        // shells), and a dialog is a SEPARATE LAYOUT ROOT that inherits the
        // caller's composition locals — the selection registrar among them. The
        // dialog's words joined the conversation's selection, and the first mouse
        // press on them (the confirm's own label) started a selection that maps
        // every selectable into the container: "layouts are not part of the same
        // hierarchy", and the desktop closed (2026-12-06; in every desktop since
        // 2.14.0). AROUND THE CALL, so every slot — the question and both buttons
        // — is covered. QueuedBubbleTest presses it with a mouse; the rule for
        // every overlay is OverlaysDisableSelectionTest.
        DisableSelection {
            AlertDialog(
                onDismissRequest = { asking = false },
                text = {
                    Text(
                        if (editing != null) QueuedEdits.EMPTY_ASK else QueuedEdits.DELETE_ASK,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        asking = false
                        host?.delete(ev)
                        onEditing(null)
                    }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
            )
        }
    }
}

private val QUIET_PAD = PaddingValues(horizontal = 8.dp, vertical = 0.dp)

/**
 * What the last answer left to say, as the list's last row: one plain line, and
 * — when a retype stopped part-way — the words that could not be put back, with
 * Copy, so nobody loses them. Draws nothing when there is nothing to say.
 */
@Composable
fun QueuedEditNotes(controller: QueuedMessageController, onCopy: (String) -> Unit) {
    val st = controller.state
    if (st.note == null && st.unsent.isEmpty()) return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalAlignment = Alignment.End) {
        st.note?.let { Text(it.text, style = MaterialTheme.typography.labelMedium, color = muted) }
        if (st.unsent.isNotEmpty()) {
            Text(QueuedEdits.UNSENT_LEAD, style = MaterialTheme.typography.labelMedium, color = muted)
            st.unsent.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Row {
            if (st.unsent.isNotEmpty()) {
                TextButton(onClick = { onCopy(st.unsent.joinToString("\n\n")) }, contentPadding = QUIET_PAD) {
                    Text("Copy", style = MaterialTheme.typography.labelSmall)
                }
            }
            TextButton(onClick = { controller.dismiss() }, contentPadding = QUIET_PAD) {
                Text("Dismiss", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
