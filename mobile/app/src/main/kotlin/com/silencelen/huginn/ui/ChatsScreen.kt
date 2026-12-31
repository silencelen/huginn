package com.silencelen.huginn.ui

import com.silencelen.huginn.ui.system.HouseMenu
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.system.HouseMenuButton
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.Device
import com.silencelen.huginn.data.ModelChoice
import com.silencelen.huginn.ui.settings.choiceRow
import com.silencelen.huginn.ui.settings.controlSize
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import androidx.compose.material.icons.automirrored.outlined.Chat
import com.silencelen.huginn.ui.system.ListRow
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.theme.StateDot
import com.silencelen.huginn.ui.theme.StateKind

/**
 * Home surface: every headless conversation with huginn, newest first. "Ask" runs
 * read-only with memory (the CLI's `huginn -p`); "Act" gets tools (`huginn -y`).
 * Both are offered at creation because the choice changes what the turn may do,
 * and it is not something to bury in a settings screen.
 */
@Composable
fun ChatsScreen(
    chats: List<Chat>,
    /** Machines a chat can be started on. Empty is the ordinary case. */
    devices: List<Device> = emptyList(),
    /** Whether a server has said that there are none, and else what kept it. */
    standing: ListStanding,
    /** Everything is being asked for again just now, and the way to have it so. */
    loading: Boolean,
    onTryAgain: () -> Unit,
    selectedId: String? = null,
    onOpen: (String) -> Unit,
    /** (mode, host) — host is null for this machine. */
    onNew: (String, String?) -> Unit,
    /** The catalog, for the dialog's LOCAL AI rows. Empty hides the section. */
    models: List<ModelChoice> = emptyList(),
    /** One tap on a local model row makes the chat — no mode to choose, ask is forced. */
    onNewLocal: (String) -> Unit = {},
    /** The dialog is opening: a good moment to find out what machines exist. */
    onOpenNewChat: () -> Unit = {},
    /** Somebody wants it deleted. Whoever has this asks first. */
    onDelete: (Chat) -> Unit,
    onOpenSettings: () -> Unit,
    /**
     * The home-screen widget's quick chat: a value that CHANGED asks this screen
     * to open the new-chat question, exactly as tapping the button would. A seq
     * rather than a flag so a second widget tap re-asks after the first was
     * dismissed; 0 means nobody asked.
     */
    newChatRequest: Int = 0,
    /**
     * The list's scroll position, HOISTED into the shell.
     *
     * Not a detail of this screen, because the question it answers is asked
     * across destinations: leaving Chats disposes this composable, so a position
     * remembered in here is a position that cannot survive the round trip out to
     * a chat and back — which is exactly the trip the reader wants kept. The
     * shell owns it, and [ChatListScroll] decides when it is thrown away.
     */
    listState: LazyListState = rememberLazyListState(),
    /**
     * Drawn above the list (and above the empty state): the update notice card.
     * A slot rather than the card itself so this screen knows nothing about
     * updaters; null draws nothing.
     */
    header: (@Composable () -> Unit)? = null,
) {
    var showNew by remember { mutableStateOf(false) }
    // Null = this host. Reset whenever the dialog opens, so a machine picked once
    // does not silently become the default for every chat afterwards.
    var newHost by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(newChatRequest) { if (newChatRequest > 0) showNew = true }
    LaunchedEffect(showNew) { if (showNew) { newHost = null; onOpenNewChat() } }

    Column(Modifier.fillMaxSize()) {
        header?.invoke()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (chats.isEmpty()) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                    if (standing.loaded) EmptyState("No chats yet", "Start one, and Claude answers from your server.")
                    else ListNotLoaded("chats", standing, Modifier.padding(bottom = LIST_FAB_CLEARANCE), trying = loading, onTryAgain = onTryAgain, onOpenSettings = onOpenSettings)
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = LIST_FAB_CLEARANCE),
                ) {
                    items(chats, key = { it.id }) { chat ->
                        ChatRow(
                            chat,
                            selected = chat.id == selectedId,
                            onOpen = { onOpen(chat.id) },
                            onDelete = { onDelete(chat) },
                        )
                        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
                    }
                }
            }

            ExtendedFloatingActionButton(
                onClick = { showNew = true },
                // ⚠ THE TOKEN, NOT A THIRD COPY OF THE NUMBER (P-37). The list's
                // bottom clearance is DERIVED from this inset; a hand-written 16 here
                // is the shape the clearance bug had in the first place.
                modifier = Modifier.align(Alignment.BottomEnd).padding(FAB_INSET),
                icon = { Icon(Icons.Filled.Add, contentDescription = "New chat") },
                text = { Text("New chat") },
            )
        }
    }

    if (showNew) {
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("New chat") },
            text = {
                // ⚠⚠ P-03. IT DID NOT SCROLL. Eleven radios, ten labels, and the
                // eleventh option sat under the Ask / Act row where no gesture
                // reached it — so RIG's three local models, including the only
                // 30B in the fleet, could not be chosen at all. An AlertDialog
                // caps its own height and does NOT scroll its text slot for you.
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "Ask: reads files and the web, and changes nothing. Act: also edits files and runs commands.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // Only when there is a choice to make. With nothing enrolled,
                    // "where" is not a question and asking it would be noise on
                    // the one dialog every chat goes through.
                    if (devices.isNotEmpty()) {
                        Text(
                            "Where it runs",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                        HostChoice(
                            label = "Your server",
                            detail = "huginn",
                            selected = newHost == null,
                            enabled = true,
                            onClick = { newHost = null },
                        )
                        // Serving rows are NOT places a claude run can live —
                        // their machines are reached through LOCAL AI below.
                        // Absent, not disabled: a selectable host the daemon
                        // always refuses is a trap, and its "-llm" credential
                        // name is shown nowhere else.
                        //
                        // ⚠ REACHABLE FIRST (P-03). The picker scrolls now, but a
                        // list that puts three dead machines above the live one is
                        // still hiding the answer. `ModelLabels.chatHosts` owns
                        // the rule and the order is asserted in :core.
                        ModelLabels.chatHosts(devices).forEach { (d, reachable) ->
                            HostChoice(
                                label = d.name,
                                // The reason it cannot be picked, not just that it
                                // cannot: "asleep" and "read-only" need different
                                // actions from whoever is reading.
                                detail = when {
                                    !reachable -> "not reachable"
                                    d.locked -> "locked, so only Ask"
                                    else -> "${d.platform} \u00b7 ${d.effectiveScope}"
                                },
                                selected = newHost == d.id,
                                enabled = reachable,
                                onClick = { newHost = d.id },
                            )
                        }
                        // One tap makes the chat: a local row IS the machine
                        // choice and ask is forced, so there is no second
                        // question to ask.
                        //
                        // ⚠⚠ P-21. THE MACHINE AND ITS MODELS MUST AGREE. This
                        // used to filter on the model row's own `available`,
                        // which reflects the SERVING credential alone — so
                        // DESKPC was greyed as "not reachable" four
                        // millimetres above its own models drawn live and
                        // pickable. And an EMBEDDING model was offered as
                        // something to have a conversation with. Both rules are
                        // `ModelLabels.localChatRows`, tested in :core.
                        val localRows = ModelLabels.localChatRows(models, devices)
                        if (localRows.isNotEmpty()) {
                            Text(
                                "LOCAL AI",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 10.dp),
                            )
                            localRows.forEach { (m, reachable) ->
                                HostChoice(
                                    label = m.display,
                                    detail = if (reachable) "local model · only answers (Ask) · runs on its computer"
                                    else "not reachable",
                                    selected = false,
                                    enabled = reachable,
                                    onClick = { showNew = false; onNewLocal(m.id) },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                // Act is disabled for a machine that will only Look. The daemon
                // would refuse anyway; refusing here means the answer arrives
                // before the tap rather than after it.
                val actOk = newHost == null ||
                    devices.firstOrNull { it.id == newHost }?.effectiveScope != "look"
                TextButton(
                    onClick = { showNew = false; onNew("act", newHost) },
                    enabled = actOk,
                ) {
                    Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Act")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNew = false; onNew("ask", newHost) }) {
                    Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Ask")
                }
            },
        )
    }
}


/**
 * One machine in the new-chat dialog.
 *
 * A radio rather than a dropdown: the list is short, and where something runs is
 * worth seeing all of at once rather than behind a tap. Unreachable machines stay
 * VISIBLE but unselectable, with the reason — hiding them would leave the reader
 * wondering whether a device they enrolled had disappeared.
 */
@Composable
private fun HostChoice(
    label: String,
    detail: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .choiceRow(selected, onClick, enabled = enabled)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled, modifier = Modifier.controlSize())
        Column(Modifier.padding(start = 4.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * One chat's state, as a colour a glance can read: working (pulsing), waiting
 * with queued messages (amber), or settled (quiet). The word next to the dot
 * carries the same fact for anyone who does not carry the colour code around.
 */
@Composable
private fun ChatRow(chat: Chat, selected: Boolean, onOpen: () -> Unit, onDelete: () -> Unit) {
    // THE HOUSE ROW (UI-AUDIT section 3): dot · title · the last snippet · the
    // state word or age trailing, with the ⋮ last. Frame, inset and selection
    // are ListRow's; nothing here pads itself.
    ListRow(
        title = chat.title ?: "Untitled",
        // MARKERS OFF. This row is drawn in ONE style, so `**` or `#` can only
        // ever be noise at the front of the one line a reader scans the list by —
        // and the front is exactly where an answer that opens with a bold
        // headline or a heading puts them.
        meta = chat.lastSnippet?.let { WrappedText.markdownSnippet(it) }?.takeIf { it.isNotBlank() }
            ?: "No messages yet",
        metaMaxLines = 2,
        // Where a chat runs does not change under the reader; the end is "working", an age, or how many messages wait.
        suffixRoom = "",
        marksRoom = "+99 queued",
        marksLines = 2,
        selected = selected,
        onClick = onOpen,
        leading = {
            // One dot column for every row, so the titles line up: working
            // pulses in the accent, queued messages wait on the quiet dot, and
            // a settled chat keeps the slot empty.
            Box(Modifier.size(Scale.dot), contentAlignment = Alignment.Center) {
                if (chat.running) {
                    PulsingDot(MaterialTheme.colorScheme.primary)
                } else if (chat.pending > 0) {
                    StateDot(StateKind.WAITING)
                }
            }
        },
        // Where it runs, when that is not here, and whether it holds tools, ride
        // on the title line so the trailing column is only the time and the menu
        // (a wide trailing column starved the title on the open Fold).
        titleSuffix = {
            val elsewhere = chat.host != null && chat.host != "local"
            if (elsewhere) HostBadge(chat.host, chat.hostName)
            if (chat.mode == "act") {
                if (elsewhere) Spacer(Modifier.width(Scale.s4))
                Icon(
                    Icons.Filled.Bolt,
                    contentDescription = "Act",
                    modifier = Modifier.size(Scale.icon),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        marks = {
            Column(horizontalAlignment = Alignment.End) {
                when {
                    chat.running -> {
                        Text(
                            "working",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                        )
                        if (chat.pending > 0) {
                            Text(
                                "+${chat.pending} queued",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    chat.pending > 0 -> Text(
                        "+${chat.pending} queued",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    else -> Text(
                        relTime(chat.updatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        },
        trailing = {
            HouseMenuButton(
                contentDescription = "Chat actions",
                items = listOf(
                    HouseMenuItem("Delete…", icon = Icons.Filled.Delete, tone = VerbTone.DESTRUCTIVE, onClick = onDelete),
                ),
            )
        },
    )
}
