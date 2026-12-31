package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.silencelen.huginn.data.Device
import com.silencelen.huginn.data.PolishResult
import com.silencelen.huginn.data.Round

/** A Round's form as Android can keep it: its fields in their order. Null, and nothing kept, while nobody has changed any. */
internal val RoundDraftSaver = Saver<RoundDraft?, ArrayList<Any?>>(
    save = { d -> d?.run { arrayListOf(title, prompt, goal, kind, at, ArrayList(days), ArrayList(dates), everyMinutes, tz, mode, notifyWhen, host) } },
    restore = { f ->
        fun text(i: Int) = f[i] as String
        fun numbers(i: Int) = (f[i] as List<*>).filterIsInstance<Int>().toSet()
        RoundDraft(text(0), text(1), text(2), text(3), text(4), numbers(5), numbers(6), text(7), f[8] as String?, text(9), text(10), text(11))
    },
)

/**
 * Writing or editing a Round, full screen.
 *
 * Full screen rather than a dialog because this is a form with seven decisions in
 * it, and a sheet that covers half a phone turns the last two into scrolling
 * inside scrolling. The form itself is [RoundEditor], shared with the desktop.
 */
@Composable
fun RoundEditScreen(
    /** The Round this form was opened for; null for a new one. */
    id: String?,
    existing: Round?,
    devices: List<Device>,
    /** Seeds a NEW round's clock. An existing one keeps its own — see RoundDraft.tz. */
    deviceTz: String?,
    onCreate: (RoundDraft, (String?) -> Unit) -> Unit,
    onSave: (String, RoundDraft, (String?) -> Unit) -> Unit,
    onDelete: (String, (String?) -> Unit) -> Unit,
    onDone: () -> Unit,
    /** Rewrites one field and hands the answer back. Nothing is saved — see [RoundEditor]. */
    onPolish: ((RoundDraft, String, (PolishResult) -> Unit) -> Unit)? = null,
) {
    // What they have changed, and until then the Round as it is. Keyed on the id
    // it was opened for, so a different one starts from ITS values rather than
    // the last one's, and a poll landing mid-edit does not reset the form under
    // somebody's hands: not one that no longer has this Round either.
    //
    // ⚠ SAVED, as this form is left for a while too (the settings, a notification)
    // and folded over: it came back empty. By a name of its own, since folded and
    // unfolded it stands at two places in the shell, and is another's at each.
    var written by rememberSaveable(id, stateSaver = RoundDraftSaver, key = "round.form") { mutableStateOf<RoundDraft?>(null) }
    val draft = written ?: existing?.toDraft() ?: RoundDraft(tz = deviceTz)
    var saving by remember(id) { mutableStateOf(false) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    // Its last row is its buttons, and over them are fields to write in.
    Box(Modifier.fillMaxSize().imeAndSystemNavPadding()) {
        RoundEditor(
            draft = draft,
            onDraft = {
                written = it
                // Cleared on the next keystroke: a server error about the value
                // you have just changed is stale, and leaving it there makes a
                // fixed form look broken.
                error = null
            },
            devices = devices,
            saving = saving,
            error = error,
            editing = existing != null,
            onSave = {
                saving = true
                val done: (String?) -> Unit = { err ->
                    saving = false
                    error = err
                    if (err == null) onDone()
                }
                if (existing == null) onCreate(draft, done) else onSave(existing.id, draft, done)
            },
            onCancel = onDone,
            onDelete = existing?.let { { confirmDelete = true } },
            onPolish = onPolish,
        )
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${existing.title}?") },
            // The distinction that matters: the schedule stops, the history stays.
            // Somebody deleting a Round is stopping a job, not asking to lose the
            // reports it already wrote.
            text = { Text("It does not run again. The reports it has written stay, as chats.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    saving = true
                    onDelete(existing.id) { err ->
                        saving = false
                        error = err
                        if (err == null) onDone()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
