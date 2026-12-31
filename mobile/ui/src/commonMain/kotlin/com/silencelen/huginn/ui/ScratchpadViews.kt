package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.silencelen.huginn.ui.system.focusMark
import com.silencelen.huginn.ui.system.HouseMenu
import com.silencelen.huginn.ui.system.HouseMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import com.silencelen.huginn.ui.system.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.silencelen.huginn.ui.system.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Scratchpad
import com.silencelen.huginn.data.ScratchpadSaver
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.ui.system.ListHeader
import com.silencelen.huginn.ui.system.ListRow
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.system.takesKeyboard
import com.silencelen.huginn.ui.system.LocalTypesAhead
import com.silencelen.huginn.ui.system.enterDoes

/**
 * The user's own pages: the list of them, the editor, and the composer control
 * that attaches one to a message.
 *
 * All three are shared because a page is the same object under a thumb and under
 * a mouse — plain text, one field, saved as you type. The only thing the shells
 * own is WHERE these are put: the phone gives the editor a whole screen, the
 * desktop gives it a 360dp panel beside the conversation and a full view of its
 * own, and both hand it the same composables.
 *
 * Plain text, deliberately, and there is no markdown preview toggle. A page is
 * somewhere to put a thought mid-sentence; a rendered view of one is a second
 * mode to be in, and the thing being written is usually not a document.
 */

/** The pages, most recently edited first, with Main pinned at the top. */
@Composable
fun ScratchpadListView(
    pads: List<Scratchpad>,
    selectedId: String?,
    nowMs: Long,
    onOpen: (Scratchpad) -> Unit,
    onCreate: (String) -> Unit,
    onDelete: (Scratchpad) -> Unit,
    modifier: Modifier = Modifier,
) {
    var naming by remember { mutableStateOf(false) }
    val ahead = LocalTypesAhead.current
    var deleting by remember { mutableStateOf<Scratchpad?>(null) }

    Column(modifier.fillMaxSize()) {
        // The house header: Title Case, its count, the list's one verb, a hairline.
        ListHeader("Pages", count = pads.size, verb = {
            TextButton(onClick = { ahead?.opens(); naming = true }) { Text("New page") }
        })
        if (pads.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No pages yet",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(pads, key = { it.id }) { pad ->
                PadRow(
                    pad = pad,
                    selected = pad.id == selectedId,
                    nowMs = nowMs,
                    onOpen = { onOpen(pad) },
                    // Main has no delete. It is what a reference falls back to, and
                    // an offer that always refuses is worse than no offer.
                    onDelete = if (pad.main) null else ({ deleting = pad }),
                )
            }
        }
    }

    if (naming) {
        NewPadDialog(
            taken = pads.map { it.name },
            onDismiss = { naming = false },
            onConfirm = { name -> naming = false; onCreate(name) },
        )
    }
    deleting?.let { pad ->
        DisableSelection {
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text("Delete \"${pad.name}\"?") },
                text = { Text("The page and everything written on it go. Nothing else is affected.") },
                confirmButton = {
                    // ⚠ THE DESTRUCTIVE VERB IS RED. Every other confirm in this
                    // product reddens the verb that loses something (`ConfirmDialog`
                    // in the desktop shell does it for End, Delete and Forget), and
                    // this one drew "Delete" in the same accent as "Cancel" — two
                    // buttons that look alike over an irreversible choice, on the one
                    // dialog where the reader is being asked to be sure.
                    TextButton(onClick = { deleting = null; onDelete(pad) }) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
            )
        }
    }
}

@Composable
private fun PadRow(
    pad: Scratchpad,
    selected: Boolean,
    nowMs: Long,
    onOpen: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    // THE HOUSE ROW (UI-AUDIT section 3): icon · name · size and age · the
    // verb trailing. Selection is ListRow's surface wash plus SemiBold, never
    // a left accent bar — house rule.
    ListRow(
        title = pad.name,
        meta = padSubtitle(pad, ageNow(nowMs, pad.updatedAt * 1000L)),
        selected = selected,
        onClick = onOpen,
        leading = {
            Icon(
                Icons.Outlined.EditNote,
                contentDescription = null,
                modifier = Modifier.size(Scale.iconLarge),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailing = if (onDelete == null) null else {
            // An icon, not the word: "Delete" on every row took ~70 dp from each
            // name, and at the pane's narrowest the name and its size line both
            // went to an ellipsis (2026-10-30). The confirm dialog still says it.
            {
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = "Delete ${pad.name}",
                        modifier = Modifier.size(Scale.iconLarge),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

/**
 * The one line under a page's name.
 *
 * An EMPTY page says so rather than saying "0 characters": whether there is
 * anything on it is the question a picker is actually being asked, and a count of
 * nothing answers it in the least direct way available.
 */
fun padSubtitle(pad: Scratchpad, nowMs: Long): String {
    val size = if (pad.size <= 0) "empty" else "${pad.size} characters"
    val ago = agoWords(pad.updatedAt, nowMs)
    return listOf(size, ago).filter { it.isNotBlank() }.joinToString(" · ")
}

@Composable
private fun NewPadDialog(taken: List<String>, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    // Checked as you type rather than on submit: the daemon decides, but hearing
    // "There is a page with this name already." before pressing anything is the
    // difference between a form and a round trip.
    val problem = if (name.isBlank()) null else ScratchpadRules.nameProblem(name, taken)
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("New page") },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        isError = problem != null,
                        placeholder = { Text("What is it for") },
                        modifier = Modifier.takesKeyboard().enterDoes { if (name.isNotBlank() && problem == null) onConfirm(name.trim()) },
                    )
                    problem?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { onConfirm(name.trim()) },
                    enabled = name.isNotBlank() && problem == null,
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}

// ------------------------------------------------------------------- editor

/**
 * One page, filling whatever it is given.
 *
 * @param onSendHere the direct send, when the surface already knows where — the
 *   desktop's side panel sits beside one conversation, so asking it which one is
 *   a question with a known answer. Null everywhere else.
 * @param onSendElsewhere opens the destination picker. Both are offered where
 *   both make sense; the general one is the overflow, because the specific one is
 *   right nearly every time the panel is open.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScratchpadEditorView(
    pad: Scratchpad?,
    pads: List<Scratchpad>,
    state: ScratchpadSaver.State,
    note: String?,
    onEdit: (String) -> Unit,
    onSwitch: (Scratchpad) -> Unit,
    onDismissNote: () -> Unit,
    modifier: Modifier = Modifier,
    sendHereLabel: String = "Send here",
    onSendHere: (() -> Unit)? = null,
    onSendElsewhere: (() -> Unit)? = null,
    onRename: ((String) -> Unit)? = null,
    images: NoteImageSlot? = null,
) {
    if (pad == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "No page open",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    var renaming by remember(pad.id) { mutableStateOf(false) }
    val ahead = LocalTypesAhead.current

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PadSwitcher(pads = pads, current = pad, onSwitch = onSwitch, modifier = Modifier.weight(1f))
            // Main cannot be renamed — it is the name every client calls the
            // fallback by — so the control is absent rather than refusing.
            if (onRename != null && !pad.main) {
                TextButton(onClick = { ahead?.opens(); renaming = true }) { Text("Rename") }
            }
        }
        // The field holds a selection as well as text, because a reference to an
        // uploaded image goes in AT THE CURSOR. The TEXT is always the page's own
        // (the saver publishes it synchronously, so it never lags a keystroke);
        // only the selection and the composing region live here.
        var field by remember(pad.id) { mutableStateOf(TextFieldValue(pad.content, TextRange(pad.content.length))) }
        val shown = if (field.text == pad.content) field else TextFieldValue(
            pad.content,
            TextRange(field.selection.min.coerceAtMost(pad.content.length), field.selection.max.coerceAtMost(pad.content.length)),
        )
        if (images != null) {
            val landed by images.uploads.landed.collectAsState()
            LaunchedEffect(landed, pad.id) {
                val items = images.uploads.take(pad.id)
                if (items.isNotEmpty()) {
                    // Folded through one running text and cursor: `shown` is a value
                    // captured at composition, so building each insert from it would
                    // let the second of two landed items overwrite the first.
                    val r = NoteImages.applyLanded(shown.text, shown.selection.max, items)
                    r.rejected.forEach { (item, why) -> images.uploads.reject(item.label, why) }
                    if (r.text != shown.text) {
                        field = TextFieldValue(r.text, TextRange(r.cursor))
                        onEdit(r.text)
                    }
                }
            }
        }
        val pasteKey = remember { IntArray(1) }
        // Tab types a tab here, as in any editor of text. So Escape comes first, and the next Tab goes on.
        val focus = LocalFocusManager.current
        val leaving = remember { booleanArrayOf(false) }
        // ⚠ EVERY PAGE HAS ITS OWN FIELD, for Ctrl Z is the field's: it put the words of the page before into this one, and they were saved there.
        // Whoever was writing in that one goes on in this.
        val writes = remember { booleanArrayOf(false) }
        key(pad.id) {
        val at = remember { FocusRequester() }
        val goesOn = remember { writes[0] }
        LaunchedEffect(Unit) { if (goesOn) at.requestFocus() }
        OutlinedTextField(
            value = shown,
            onValueChange = { next -> field = next; if (next.text != pad.content) onEdit(next.text) },
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp).focusRequester(at).onFocusChanged { writes[0] = it.isFocused }
                // Ctrl/Cmd+V with an image on the clipboard is the shell's to take;
                // anything else (text, an empty clipboard) falls through to the
                // field's own paste, so a text paste stays a text paste.
                // Ctrl/Cmd+Shift+V is a plain-text paste and is left alone. Holding
                // the key repeats KeyDown with no flag to tell it, so the first
                // KeyDown decides (1 = taken by us, 2 = left to the field) until
                // the matching KeyUp: one paste per press.
                .semantics { stateDescription = "Escape and then Tab leaves this page's text" }
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key !in SHIFTS) {
                        val leaves = leaving[0] && e.key == Key.Tab
                        // The first Escape is for this. The second is for whatever the page is in.
                        val asks = e.key == Key.Escape && !leaving[0]
                        leaving[0] = asks
                        if (leaves) focus.moveFocus(if (e.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                        if (leaves || asks) return@onPreviewKeyEvent true
                    }
                    if (e.key != Key.V) return@onPreviewKeyEvent false
                    when (e.type) {
                        KeyEventType.KeyUp -> { pasteKey[0] = 0; false }
                        KeyEventType.KeyDown -> when {
                            pasteKey[0] == 1 -> true
                            pasteKey[0] == 2 -> false
                            (e.isCtrlPressed || e.isMetaPressed) && !e.isShiftPressed -> {
                                val took = images?.onPaste?.invoke() == true
                                pasteKey[0] = if (took) 1 else 2
                                took
                            }
                            else -> false
                        }
                        else -> false
                    }
                },
            placeholder = { Text("Anything worth keeping") },
            textStyle = MaterialTheme.typography.bodyMedium,
        )
        }
        // The buttons take another line where one has no room for all of it: in the panel beside a conversation they left the words before them
        // so little that "Saved" stood there with one letter on each line.
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                saveWords(state),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).widthIn(min = 96.dp).align(Alignment.CenterVertically),
            )
            images?.attachButton?.let { Box(Modifier.align(Alignment.CenterVertically)) { it() } }
            onSendElsewhere?.let { TextButton(onClick = it) { Text("Send to…") } }
            onSendHere?.let { TextButton(onClick = it) { Text(sendHereLabel) } }
        }
        if (images != null) NoteImageLines(images.uploads)
        note?.let {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismissNote) { Text("ok") }
            }
        }
    }

    if (renaming && onRename != null) {
        RenamePadDialog(
            current = pad.name,
            taken = pads.filter { it.id != pad.id }.map { it.name },
            onDismiss = { renaming = false },
            onConfirm = { next -> renaming = false; onRename(next) },
        )
    }
}

/**
 * What a page editor offers for images: where uploads are tracked, the shell's own
 * attach control, and (desktop) the Ctrl/Cmd+V hook.
 *
 * @param onPaste called on Ctrl/Cmd+V; true means an image or file on the clipboard
 *   was taken (and is uploading), false lets the field paste text as it always did.
 */
class NoteImageSlot(
    val uploads: NoteUploads,
    val attachButton: @Composable () -> Unit,
    val onPaste: (() -> Boolean)? = null,
)

/** What is uploading, and why the last one failed — one quiet line each, under the editor. */
@Composable
private fun NoteImageLines(uploads: NoteUploads) {
    val pending by uploads.pending.collectAsState()
    val failure by uploads.failure.collectAsState()
    pending.forEach { p ->
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Uploading ${p.label}…",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { uploads.cancel(p.id) }) { Text("Cancel") }
        }
    }
    failure?.let {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                it,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { uploads.dismissFailure() }) { Text("ok") }
        }
    }
}

/**
 * The state line under the editor.
 *
 * Quiet by design and never a spinner: this is the only feedback there is, and
 * the whole point of an autosave is that the person can stop thinking about it.
 * IDLE says nothing at all — a page just opened has nothing to report, and
 * "Saved" over text nobody has touched is a claim about work that never happened.
 */
fun saveWords(state: ScratchpadSaver.State): String = when (state) {
    ScratchpadSaver.State.IDLE -> ""
    ScratchpadSaver.State.PENDING -> "Editing…"
    ScratchpadSaver.State.SAVING -> "Saving…"
    ScratchpadSaver.State.SAVED -> "Saved"
    ScratchpadSaver.State.FAILED -> "Not saved"
}

@Composable
private fun PadSwitcher(
    pads: List<Scratchpad>,
    current: Scratchpad,
    onSwitch: (Scratchpad) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.focusMark().clickable { open = true }.padding(vertical = 6.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.EditNote,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                current.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HouseMenu(
            expanded = open,
            onDismiss = { open = false },
            items = pads.map { p ->
                HouseMenuItem(p.name, selected = p.id == current.id) { if (p.id != current.id) onSwitch(p) }
            },
        )
    }
}

@Composable
private fun RenamePadDialog(
    current: String,
    taken: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var written by remember { mutableStateOf(TextFieldValue(current, TextRange(current.length))) }
    val name = written.text
    val problem = if (name == current) null else ScratchpadRules.nameProblem(name, taken)
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Rename page") },
            text = {
                Column {
                    OutlinedTextField(
                        value = written,
                        onValueChange = { written = it },
                        singleLine = true,
                        isError = problem != null,
                        modifier = Modifier.takesKeyboard(onPhoneToo = true).enterDoes { if (name.isNotBlank() && problem == null && name != current) onConfirm(name.trim()) },
                    )
                    problem?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { onConfirm(name.trim()) },
                    enabled = name.isNotBlank() && problem == null && name != current,
                ) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}

// -------------------------------------------------------------- the composer

/**
 * WHICH page is attached — and nothing at all when none is.
 *
 * This used to be one control doing two jobs: empty it read "Attach a page", set
 * it named the page. The invitation is gone, because a standing offer above every
 * composer is a row of chrome for a feature used occasionally, and the attach
 * button already means "attach"; that is where the choice lives now (see
 * [AttachChooser]). What is left is the half that cannot go: a whole page riding
 * out with the next message has to be VISIBLE, or the message carries something
 * its sender cannot see.
 *
 * Still tappable, and for the same reason it still exists — the page it names is
 * the page being sent, so changing it is a fact about this message, not a new
 * attachment. ✕ sends without one.
 *
 * Quiet on purpose: this sits above a text field somebody is writing in, and the
 * message is the thing on that screen worth looking at. A tonal fill and
 * full-strength ink, both of which the surface already owns: no accent, no badge.
 */
@Composable
fun ScratchpadRefBadge(
    pad: Scratchpad,
    pads: List<Scratchpad>,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(8.dp),
        ) {
            Row(
                Modifier.focusMark().clickable { open = true }.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.EditNote,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    pad.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // A long page name must not push Send off a narrow composer.
                    modifier = Modifier.widthIn(max = 132.dp),
                )
                IconButton(
                    onClick = { onSelect(null) },
                    modifier = Modifier.size(22.dp),
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "Send without a page",
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        HouseMenu(
            expanded = open,
            onDismiss = { open = false },
            items = scratchpadPickerItems(pads, pad.id, onSelect),
        )
    }
}

/**
 * The page picker's rows: every page, and — once one is attached — the way back
 * to none.
 *
 * Rows rather than a menu, so the two places that ask "which page" can put them
 * in their own framing: the badge hangs them off itself, and each composer's
 * attach chooser hangs them off the clip button under "Notes page". Same list,
 * same order, same bold-for-current, wherever it is asked from. Drawn by the
 * house menu ([HouseMenu]), which closes itself before running the row.
 *
 * [onPick] is handed null for "No page".
 */
fun scratchpadPickerItems(
    pads: List<Scratchpad>,
    selectedId: String?,
    onPick: (String?) -> Unit,
): List<HouseMenuItem> = buildList {
    if (pads.isEmpty()) add(HouseMenuItem("No pages yet", enabled = false) {})
    pads.forEach { p -> add(HouseMenuItem(p.name, selected = p.id == selectedId) { onPick(p.id) }) }
    if (pads.any { it.id == selectedId }) {
        add(HouseMenuItem("No page", dividerBefore = true) { onPick(null) })
    }
}

private val SHIFTS = setOf(Key.ShiftLeft, Key.ShiftRight)
