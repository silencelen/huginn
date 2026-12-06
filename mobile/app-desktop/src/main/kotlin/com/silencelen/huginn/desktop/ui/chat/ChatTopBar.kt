package com.silencelen.huginn.desktop.ui.chat

import com.silencelen.huginn.ui.VerbTone
import com.silencelen.huginn.ui.system.HouseMenu
import com.silencelen.huginn.ui.system.HouseMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.ChatFast
import com.silencelen.huginn.data.ModelChoice
import com.silencelen.huginn.desktop.ui.Muted
import com.silencelen.huginn.desktop.ui.StateDot

/**
 * The chat's own bar: what it is called, what it is doing, what the next turn
 * will run with, and the two things that can be done TO it.
 *
 * One row rather than the phone's two, because the pane is wide and a second bar
 * of chrome on a 1280pt window is chrome for its own sake. Everything in it is
 * either the chat's name or a control — the state marks are a small dot and a
 * muted suffix in the title's own line, not badges over it.
 */
@Composable
fun ChatTopBar(
    title: String,
    running: Boolean,
    activity: String?,
    mode: String?,
    model: String?,
    effort: String?,
    models: List<ModelChoice>,
    optionsEnabled: Boolean,
    started: Boolean,
    /** Present only on a LOCAL chat: hand this conversation to Claude, as a draft. */
    onEscalate: (() -> Unit)? = null,
    /**
     * The scratchpad panel's toggle. Null when this daemon has no pages, or when
     * the window is too narrow to give one 360dp and still leave a conversation.
     */
    padPanelOpen: Boolean = false,
    onTogglePadPanel: (() -> Unit)? = null,
    onModel: (String) -> Unit,
    onEffort: (String) -> Unit,
    onMode: (String) -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    fast: Boolean? = null,
    fastSupported: Boolean = false,
    onFast: (ChatFast) -> Unit = {},
) {
    var menuOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (running) StateDot(MaterialTheme.colorScheme.primary)
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            activity?.let { Muted("  $it…", Modifier.padding(start = 4.dp)) }
        }
        Spacer(Modifier.width(10.dp))
        ChatOptionsRow(
            mode = mode,
            model = model,
            effort = effort,
            models = models,
            enabled = optionsEnabled,
            started = started,
            onModel = onModel,
            onEffort = onEffort,
            onMode = onMode,
            fast = fast,
            fastSupported = fastSupported,
            onFast = onFast,
        )
        // Between the options and the overflow, because it is a control for the
        // WINDOW rather than for the chat: what is on screen beside this
        // conversation, not what the next turn runs with.
        onTogglePadPanel?.let { toggle ->
            IconButton(onClick = toggle, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Outlined.EditNote,
                    contentDescription = if (padPanelOpen) "Hide pages" else "Show pages",
                    modifier = Modifier.size(18.dp),
                    tint = if (padPanelOpen) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = "Chat actions",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HouseMenu(
                expanded = menuOpen,
                onDismiss = { menuOpen = false },
                items = buildList {
                    // Only a LOCAL chat can escalate — the conversation goes to a
                    // NEW Claude chat as a DRAFT the person sends themselves.
                    if (onEscalate != null) add(HouseMenuItem("Escalate to Claude", onClick = onEscalate))
                    add(HouseMenuItem("Rename") { renaming = true })
                    add(HouseMenuItem("Delete", tone = VerbTone.DESTRUCTIVE) { confirmDelete = true })
                },
            )
        }
    }

    if (renaming) {
        var text by remember { mutableStateOf(title) }
        DisableSelection {
            AlertDialog(
                onDismissRequest = { renaming = false },
                title = { Text("Rename chat") },
                text = {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                    )
                },
                confirmButton = {
                    TextButton(onClick = { renaming = false; onRename(text) }) { Text("Rename") }
                },
                dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
            )
        }
    }

    if (confirmDelete) {
        DisableSelection {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("Delete this chat?") },
                // The honest sentence, and the second half matters: people hesitate
                // over a delete because they cannot tell what else goes with it.
                text = { Text("Removes it from huginn. The underlying transcript file stays on the host.") },
                confirmButton = {
                    TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            )
        }
    }
}
