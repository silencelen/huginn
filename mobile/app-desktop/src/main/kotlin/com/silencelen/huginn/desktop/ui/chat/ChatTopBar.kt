package com.silencelen.huginn.desktop.ui.chat

import com.silencelen.huginn.desktop.ui.rememberMarked
import com.silencelen.huginn.ui.VerbTone
import com.silencelen.huginn.ui.system.HouseMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalDensity
import com.silencelen.huginn.desktop.ui.common.HeaderLine
import com.silencelen.huginn.desktop.ui.common.LocalConversation
import com.silencelen.huginn.desktop.ui.common.HeaderName
import com.silencelen.huginn.desktop.ui.common.HeaderPiece
import com.silencelen.huginn.desktop.ui.common.Tip
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import com.silencelen.huginn.ui.system.DropdownMenuItem
import androidx.compose.material3.Icon
import com.silencelen.huginn.ui.system.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.ChatFast
import com.silencelen.huginn.data.ModelChoice
import com.silencelen.huginn.desktop.ui.Muted
import com.silencelen.huginn.desktop.ui.StateDot
import com.silencelen.huginn.ui.system.takesKeyboard
import com.silencelen.huginn.ui.system.enterDoes

/**
 * The chat's own bar: what it is called, what it is doing, what the next turn
 * will run with, and the two things that can be done TO it.
 *
 * One row rather than the phone's two, because the pane is wide and a second bar
 * of chrome on a 1280pt window is chrome for its own sake. Everything in it is
 * either the chat's name or a control — the state marks are a small dot and a
 * muted word, not badges over it. In a narrow window what has no room there is in
 * its menu ([HeaderLine]): its name, what it is doing, Ask or Act and the menu
 * always stay.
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
    val of = LocalConversation.current
    var renaming by remember(of) { mutableStateOf(false) }
    val ahead = com.silencelen.huginn.ui.system.LocalTypesAhead.current
    var confirmDelete by remember(of) { mutableStateOf(false) }

    HeaderLine(
        // Every one of them is a control or says what the chat is doing: see [chatOptions] for what goes first where there is no room.
        pieces = listOfNotNull(
            // In words, too: the dot alone would tell it by a colour. Always as wide, whatever the word is: with each tool the other
            // controls went into the menu and came back. Where the name has no room beside it, it is cut first: the dot is there, too.
            (activity ?: "working".takeIf { running })?.let { doing ->
                HeaderPiece("doing", rank = 0, least = 0.dp) {
                    Box(Modifier.width(DOING * LocalDensity.current.fontScale), contentAlignment = Alignment.CenterEnd) { Muted("$doing…") }
                }
            },
        ) + chatOptions(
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
        ) + listOfNotNull(
            // After the options, because it is a control for the WINDOW rather than for the chat: what is on screen beside this
            // conversation, not what the next turn runs with.
            onTogglePadPanel?.let { toggle ->
                val words = if (padPanelOpen) "Hide pages" else "Show pages"
                HeaderPiece("pages", rank = 1, inMenu = { HouseMenuItem(words, onClick = toggle) }) {
                    Tip(words) {
                        IconButton(onClick = toggle, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Outlined.EditNote,
                                contentDescription = words,
                                modifier = Modifier.size(18.dp),
                                tint = if (padPanelOpen) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
        ),
        menuName = "Chat actions",
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verbs = buildList {
            // Only a LOCAL chat can escalate — the conversation goes to a
            // NEW Claude chat as a DRAFT the person sends themselves.
            if (onEscalate != null) add(HouseMenuItem("Escalate to Claude", onClick = onEscalate))
            add(HouseMenuItem("Rename") { ahead?.opens(); renaming = true })
            add(HouseMenuItem("Delete", tone = VerbTone.DESTRUCTIVE) { confirmDelete = true })
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (running) StateDot(MaterialTheme.colorScheme.primary)
            HeaderName(title)
        }
    }

    if (renaming) {
        var text by remember { mutableStateOf(title) }
        var field by rememberMarked(text)
        DisableSelection {
            AlertDialog(
                onDismissRequest = { renaming = false },
                title = { Text("Rename chat") },
                text = {
                    OutlinedTextField(
                        value = field,
                        onValueChange = { field = it; text = it.text },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.takesKeyboard().enterDoes { renaming = false; onRename(text) },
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
                text = { Text("It is gone from Huginn then. The file with the conversation stays on the server.") },
                confirmButton = {
                    TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            )
        }
    }
}

/** What a chat is doing is a word or two, or the name of a tool, which can be any length: so much of it is shown. */
private val DOING = 96.dp
