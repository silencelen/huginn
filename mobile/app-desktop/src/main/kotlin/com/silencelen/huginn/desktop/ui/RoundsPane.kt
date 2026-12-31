package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.ui.system.LocalTypesAhead
import com.silencelen.huginn.desktop.RoundEdits
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import com.silencelen.huginn.ui.system.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Round
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.ui.common.DeskType
import com.silencelen.huginn.desktop.ui.common.Frame
import com.silencelen.huginn.desktop.ui.common.ReadingPane
import com.silencelen.huginn.ui.RoundEditor
import com.silencelen.huginn.ui.RoundsSection
import kotlinx.coroutines.launch
import com.silencelen.huginn.ui.system.OutlinedButton
import com.silencelen.huginn.ui.system.HouseDialog

/**
 * The Rounds destination: every scheduled job, what it last found, and now the
 * ability to write one — until this release a Round could only be made with curl.
 *
 * Full width rather than list-and-detail, because a Round row already carries its
 * whole report. Opening one means reading the run behind it, which is a chat, so
 * it hands off to the Chats destination instead of growing a second reader here.
 * The editor REPLACES the list rather than floating over it: it is a form with
 * seven decisions in it, and a dialog would put half of them behind a scrollbar
 * inside a scrollbar.
 */
@Composable
fun RoundsPane(store: AppStore) {
    val rounds by store.rounds.collectAsState()
    val devices by store.devices.collectAsState()
    val scope = rememberCoroutineScope()

    // Null is the list. The app keeps what is being written: Escape and another page lose nothing of it.
    val edits = store.roundEdits
    val ahead = LocalTypesAhead.current
    val writes = { round: Round? -> ahead?.opens(); edits.opens(round, store.deviceZone()) }

    edits.open?.let { edit ->
        key(edit) { RoundEditorPane(store, edit, devices) }
        return
    }

    // The times in the rows go on by themselves (`ageNow`).
    val nowMs = remember(rounds) { paneClockSeed() }

    if (rounds.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("No rounds yet", style = MaterialTheme.typography.titleMedium)
            Text(
                "A round is work Huginn does at set times and then reports on: a weekly look at the alerts, a nightly check.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                // CAPPED, like the detail pane's own empty state. Centred under a
                // centred heading, a sentence set across 1400px of window is one
                // line of type the eye has to track back across; the measure is
                // what makes it read as a paragraph.
                modifier = Modifier.widthIn(max = Frame.prose).padding(top = 8.dp, bottom = 12.dp),
            )
            OutlinedButton(onClick = { writes(null) }) { Text("New round") }
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        // The same band Sessions, Pages and Status carry. This pane used to open
        // as a lone right-aligned button floating in black — no title, no count,
        // nothing saying which destination you had arrived at.
        ListHeader("Rounds", rounds.size, selected = 0) {
            TextButton(onClick = { writes(null) }) { Text("+ New round", style = DeskType.rail) }
        }
        // Weight rather than fillMaxSize: inside a Column a child that fills the
        // height takes the WHOLE column's, band included, and lays its last row
        // out past the bottom edge.
        // A reading pane: capped, centred, scrollbarred. `Frame.prose` was applied
        // to the EMPTY state only, so the one card this pane usually holds
        // stretched to 1370px over 610px of content with 680px of pane beside it.
        ReadingPane(
            modifier = Modifier.weight(1f),
            padding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
        ) {
            RoundsSection(
                rounds = rounds,
                nowMs = nowMs,
                // The band above already says "Rounds"; the shared section would
                // say it a second time, in the same column, a few dp lower.
                header = null,
                onOpenRound = { r ->
                    // The report if there is one; otherwise the Round itself, so a
                    // schedule that has not fired yet does not swallow the click.
                    val chat = r.lastRun?.chatId
                    if (chat != null) store.openChat(chat) else writes(r)
                },
                onRunNow = { r -> scope.launch { store.runRound(r.id) } },
                onSetEnabled = { r, on -> scope.launch { store.setRoundEnabled(r.id, on) } },
                onAcknowledge = { r, ack -> scope.launch { store.acknowledgeRound(r.id, ack) } },
                // Same reason as the phone: the editor needs a device list to draw
                // where-it-runs, and a stale empty one hides it for every Round.
                onEdit = { r -> scope.launch { store.refreshDevices() }; writes(r) },
            )
        }
    }
}

@Composable
private fun RoundEditorPane(store: AppStore, edit: RoundEdits.Edit, devices: List<com.silencelen.huginn.data.Device>) {
    val scope = rememberCoroutineScope()
    val edits = store.roundEdits
    val existing = edit.round
    var confirmDelete by remember { mutableStateOf(false) }

    /** ⚠ It is seen through by the app and not by this page: left meanwhile, nobody would hear whether there is such a round now. */
    fun asks(what: suspend () -> String?) {
        if (edit.saving) return
        edit.saving = true
        store.scope.launch {
            val err = what()
            edit.saving = false
            edit.error = err
            if (err == null) edits.ends(edit) else if (edits.open !== edit) store.noteError(IllegalStateException(err))
        }
    }

    RoundEditor(
        draft = edit.draft,
        // Cleared on the next keystroke: a server error about the value you have
        // just changed is stale, and leaving it makes a fixed form look broken.
        onDraft = { edit.draft = it; edit.error = null },
        devices = devices,
        saving = edit.saving,
        error = edit.error,
        editing = existing != null,
        onSave = { asks { if (existing == null) store.createRound(edit.draft) else store.saveRound(existing.id, edit.draft) } },
        onCancel = { edits.ends(edit) },
        onDelete = existing?.let { { confirmDelete = true } },
        // The shared editor is callback-shaped so it can be used from a plain
        // composable; the store's side is suspend. The launch is the whole
        // adaptation, exactly as onSave does it above.
        onPolish = { d, f, done -> scope.launch { done(store.polishRound(d, f)) } },
    )

    if (confirmDelete && existing != null) {
        HouseDialog(
            title = "Delete ${existing.title}?",
            onDismiss = { confirmDelete = false },
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = { confirmDelete = false; asks { store.deleteRound(existing.id) } },
            text = { Text("It does not run again. The reports it has written stay, as chats.") },
        )
    }
}

/**
 * What a pane's relative-time clock starts at.
 *
 * ⚠ NOT ZERO, and the ticker is not enough on its own. The clock was seeded at
 * 0 and written from a `LaunchedEffect`, and compose flushes effects BEFORE the
 * composition that reads them — so the FIRST painted frame of the Rounds list,
 * on every entry to the destination including a return from the editor, drew
 * every row against 1970: a round due tomorrow read "in 20715 days" and a run
 * from days ago read "just now" (TimeWords.agoMs clamps a negative delta rather
 * than branching on it). It corrected two frames later, which is exactly long
 * enough to land in a screenshot.
 *
 * Hoisted out of the composable so the seed itself can be asserted; this module
 * has no composition harness to paint a first frame in.
 */
internal fun paneClockSeed(): Long = System.currentTimeMillis()
