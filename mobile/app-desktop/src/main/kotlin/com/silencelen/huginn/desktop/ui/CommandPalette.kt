package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameNanos
import com.silencelen.huginn.ui.theme.Faint
import com.silencelen.huginn.ui.system.LocalTypesAhead
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.Responsive
import com.silencelen.huginn.desktop.ui.common.DeskType
import com.silencelen.huginn.desktop.ui.common.Space
import com.silencelen.huginn.desktop.ui.common.forText
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

/**
 * Ctrl+K over everything: every chat, every session, and the handful of verbs
 * worth reaching without hunting.
 *
 * The thing a desktop has that a phone does not is a keyboard, and the palette is
 * what that buys — on a phone the list IS the navigation, but here the list is
 * 300px of a 1400px window and scrolling to a session by eye is the slow path.
 *
 * Ranking and filtering live in [filterPalette] so they can be asserted; this
 * file is the frame around them.
 */
@Composable
fun CommandPalette(
    chats: List<Chat>,
    sessions: List<Session>,
    pads: List<com.silencelen.huginn.data.Scratchpad> = emptyList(),
    settings: List<com.silencelen.huginn.settings.SettingsCategory> = emptyList(),
    settingRows: Map<String, List<com.silencelen.huginn.settings.SettingsItem>> = emptyMap(),
    projects: List<com.silencelen.huginn.data.ProjectRow> = emptyList(),
    apps: List<com.silencelen.huginn.data.App> = emptyList(),
    /** What this host offers — `railViews`, so the box and the rail agree. */
    offered: List<com.silencelen.huginn.desktop.View> = emptyList(),
    /** The open session a terminal row would attach to, or null for no row ([paletteItems]). */
    terminal: TerminalTarget? = null,
    rounds: List<com.silencelen.huginn.data.Round> = emptyList(),
    archives: List<com.silencelen.huginn.data.ArchivedSession> = emptyList(),
    acts: List<PaletteItem.Act> = emptyList(),
    /** The [PaletteItem.key] of what the window shows: a verb alone is about that first. */
    open: String? = null,
    onPick: (PaletteItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val all = remember(chats, sessions, pads, settings, settingRows, projects, apps, offered, terminal, rounds, archives, acts) {
        paletteItems(
            chats = chats,
            sessions = sessions,
            pads = pads,
            settings = settings,
            settingRows = settingRows,
            projects = projects,
            apps = apps,
            offered = offered,
            terminal = terminal,
            rounds = rounds,
            archives = archives,
            acts = acts,
        )
    }
    val state = remember { PaletteState(all, open) }
    LaunchedEffect(all, open) { state.news(all, open) }
    val shown = state.lines
    val selected = state.at
    val focus = remember { FocusRequester() }
    val listState = rememberLazyListState()

    // Not to the line the pointer is on: it is in sight, and the list would go from under it.
    LaunchedEffect(selected, state.query) { if (selected in shown.indices && !state.pointed) listState.animateScrollToItem(selected) }

    // Enter picks as it comes up again: what is picked can close this and give the keyboard back to a button, which would take that for a press.
    val enter = remember { arrayOfNulls<PaletteLine>(1) }
    val takes = { line: PaletteLine -> if (line.can) onPick(line.item) }
    InFront(onDismiss, closes = { it.isCtrlPressed && it.key == Key.K }) { BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f))
            // A click anywhere off the card dismisses; the card itself swallows
            // clicks so selecting text inside does not close it.
            .pressed(onDismiss),
        contentAlignment = Alignment.TopCenter,
    ) {
        // SIZED FROM THE WINDOW, both ways. A flat `width(620.dp)` is wider than a
        // 600px window: the card bled off both edges, lost its corners and set its
        // text flush against the frame. A flat `heightIn(max = 360.dp)` clipped the
        // last row mid-glyph at EVERY shape, including a 1400px window with 880px
        // going unused. Both numbers are [Responsive]'s now, and both are asserted.
        val cardWidth = Responsive.paletteWidth(maxWidth.value).dp
        val listHeight = Responsive.paletteListHeight(maxHeight.value).dp
        Surface(
            Modifier.padding(top = Responsive.PALETTE_TOP_DP.dp).width(cardWidth)
                .pressed {},
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 8.dp,
        ) {
            Column {
                // In here, for a layer in front is made after what is behind it: asked for from out there, the field was not there yet.
                val ahead = LocalTypesAhead.current
                LaunchedEffect(Unit) { focus.requestFocus(); withFrameNanos { }; ahead?.arrives() }
                BasicTextField(
                    value = state.query,
                    onValueChange = state::type,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().padding(Space.gutter)
                        .focusRequester(focus)
                        .onPreviewKeyEvent { e ->
                            val isEnter = e.key == Key.Enter || e.key == Key.NumPadEnter
                            // Or as the next key goes down: that one is for what is picked.
                            val next = e.type == KeyEventType.KeyDown && !isEnter
                            val line = enter[0]
                            if ((e.type == KeyEventType.KeyUp && isEnter || next) && line != null) {
                                enter[0] = null
                                // The line that was there when it went down, as it is by now.
                                val still = state.lines.firstOrNull { it.key == line.key && it.can }
                                if (still != null) takes(still)
                                // Nothing was picked: the next key is one more in this field.
                                else if (next) return@onPreviewKeyEvent false
                                if (next) ahead?.goesOn(e, Key.Enter)
                                return@onPreviewKeyEvent true
                            }
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (e.key) {
                                Key.DirectionDown -> { state.step(1); true }
                                Key.DirectionUp -> { state.step(-1); true }
                                Key.PageDown -> { state.page(PAGE); true }
                                Key.PageUp -> { state.page(-PAGE); true }
                                // Held down it comes again and again, and is still one press. [PaletteState] knows each letter that was typed before it.
                                Key.Enter, Key.NumPadEnter -> { if (enter[0] == null) enter[0] = state.lines.getOrNull(state.at); true }
                                Key.Escape -> { onDismiss(); true }
                                else -> false
                            }
                        },
                    decorationBox = { inner ->
                        if (state.query.isEmpty()) {
                            Text(paletteHint(acts), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        inner()
                    },
                )

                if (shown.isEmpty() || state.closest) {
                    Muted(
                        if (shown.isEmpty()) "Nothing is called \u2068${state.query.trim()}\u2069." else "Nothing is called \u2068${state.query.trim()}\u2069. This comes closest:",
                        Modifier.padding(horizontal = Space.gutter, vertical = Space.wide), maxLines = 2,
                    )
                }
                if (selected < 0 && shown.isNotEmpty() && !state.closest) {
                    Muted("Enter does nothing yet: first choose a line, with ↓ or the mouse.", Modifier.padding(horizontal = Space.gutter, vertical = Space.wide), maxLines = 2)
                }
                if (shown.isNotEmpty()) LazyColumn(state = listState, modifier = Modifier.heightIn(max = listHeight).pointed(state, listState), contentPadding = PaddingValues(bottom = Space.tight)) {
                    itemsIndexed(shown, key = { _, line -> line.key }) { i, line -> PaletteRow(line, i == selected) { takes(line) } }
                }
            }
        }
    }
    }
}

@Composable
private fun PaletteRow(line: PaletteLine, active: Boolean, onClick: () -> Unit) {
    val item = line.item
    val keys = (item as? PaletteItem.Verb)?.let { keysOf(it.shortcut) }
    val said = DeskType.rowTitle.copy(textDirection = TextDirection.Content, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (line.can) 1f else Faint.NOT_NOW))
    Row(
        Modifier.fillMaxWidth()
            // Selection is a surface tint, never a left accent bar.
            .background(
                if (active) MaterialTheme.colorScheme.surfaceContainerHighest
                else MaterialTheme.colorScheme.surfaceContainerHigh,
            )
            // The arrows go through them, and the field keeps the keyboard meanwhile.
            // One line is lit, the one that Enter takes: the pointer chooses it ([pointed]) and has no tint of its own.
            .focusProperties { canFocus = false }.semantics { selected = active }
            .clickable(remember { MutableInteractionSource() }, indication = null, enabled = line.can, role = Role.Button, onClick = onClick)
            // 16/4 rather than 16/8: the palette is a list you arrow through, so
            // more rows in the same 360dp is strictly better, and the row is a
            // single line of text.
            .padding(horizontal = Space.gutter, vertical = Space.tight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // ⚠ BOTH HALVES ARE WEIGHTED, and that is the fix. The label had the only
        // weight and the detail had none, so the detail measured at its full
        // intrinsic width and the label was handed whatever was left — which for
        // the Settings rows ("Settings · Host & sign-in" against a whole blurb)
        // was nothing at all: one palette row rendered with an EMPTY label column
        // and two more were indistinguishable from each other. Half the row is the
        // label's, and the detail and its keys share the other: so both begin at
        // the same place in every row, whether it has keys or not.
        if (item is PaletteItem.Act) ActWords(item, said, Modifier.weight(1f))
        else Text(item.label, style = said, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(Space.wide))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Muted(if (line.gone) "not there any more" else item.detail, Modifier.weight(1f), maxLines = 1)
            if (keys != null) {
                Spacer(Modifier.width(Space.wide))
                Text(keys, style = DeskType.rowMeta, color = MaterialTheme.colorScheme.primary, maxLines = 1, softWrap = false)
            }
        }
    }
}

/**
 * A verb and whose it is. The names of the sessions of one project begin alike and end differently, and cut at the end they were all the same:
 * where the two have no room beside each other the name has lines of its own, and as many as it needs.
 */
@Composable
private fun ActWords(act: PaletteItem.Act, style: TextStyle, modifier: Modifier) = BoxWithConstraints(modifier) {
    // The name by itself, or a right-to-left one takes the dot and its neighbours along.
    val name = "\u2068${act.name}\u2069"
    val measure = rememberTextMeasurer(cacheSize = 1)
    val room = constraints.maxWidth
    val fits = remember(act.verb, name, room, style, LocalDensity.current) { measure.measure("${act.verb} · $name", style, softWrap = false, maxLines = 1).size.width <= room }
    if (fits) Text("${act.verb} · $name", style = style, maxLines = 1)
    else Column {
        Text(act.verb, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(name, style = style)
    }
}

/** What stands in the empty field: only what there is to be done here. */
internal fun paletteHint(acts: List<PaletteItem.Act>): String {
    val can = listOf("rename", "archive", "restart").filter { word -> acts.any { word in it.own } }.take(2) + "new session"
    return "Find anything, or say what to do: ${can.joinToString(", ")}"
}

/**
 * The line under the pointer becomes the chosen one, once the pointer has moved. Compose also says where it is whenever something under it
 * changes, and one that only lies there chose a line by that, against the keys.
 */
@Composable
private fun Modifier.pointed(state: PaletteState, rows: LazyListState): Modifier = pointerInput(state, rows) {
    val far = 4.dp.toPx()
    awaitPointerEventScope {
        var from: Offset? = null
        var typed = state.keyed
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type == PointerEventType.Exit) { from = null; continue }
            if (e.type != PointerEventType.Move && e.type != PointerEventType.Enter) continue
            val now = e.changes.first().position
            // Since the last key it has to move anew.
            if (typed != state.keyed) { typed = state.keyed; from = null }
            val was = from
            if (was == null) { from = now; continue }
            if (!state.pointed && (now - was).getDistance() < far) continue
            val info = rows.layoutInfo
            val y = now.y + info.viewportStartOffset
            info.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }?.let { state.point(it.index) }
        }
    }
}

/** So many rows further with Page Up and Page Down. */
private const val PAGE = 8

/**
 * Over the whole window, with the keyboard to itself, as a dialog has it: no key and no Tab gets to what is behind, Escape closes this and
 * nothing else, and then the keyboard is again where it was.
 */
@Composable
private fun InFront(onDismiss: () -> Unit, closes: (KeyEvent) -> Boolean, content: @Composable () -> Unit) = Popup(
    onDismissRequest = onDismiss,
    properties = PopupProperties(focusable = true),
    onKeyEvent = { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.Escape || closes(e))) onDismiss(); true },
    content = content,
)

/** The mouse on what is no button: a screen reader and Tab do not stop there. */
@Composable
private fun Modifier.pressed(does: () -> Unit): Modifier {
    val now by rememberUpdatedState(does)
    return pointerInput(Unit) { detectTapGestures { now() } }
}

/**
 * The input model, shown rather than remembered — BOTH halves of it.
 *
 * It used to list keys only, which quietly said the pointer was for clicking rows.
 * On this client the pointer now carries the whole verb surface (right-click), the
 * whole state legend (hover) and multi-select (Ctrl, Shift), and none of that is
 * discoverable if nothing ever mentions it. Two columns, because they are two
 * different hands.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Cheatsheet(onDismiss: () -> Unit) = InFront(onDismiss, closes = { it.key == Key.F1 || it.isCtrlPressed && it.key == Key.Slash }) {
    Box(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f))
            .pressed(onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 8.dp,
            modifier = Modifier.pressed {},
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.section)) {
                // One above the other in a narrow window or with large text, where the second had room for its keys only.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.section), verticalArrangement = Arrangement.spacedBy(Space.section)) {
                    // Per-machine, because Ctrl+Shift+H is inert without a tray
                    // and a sheet that promised it anyway would be the one place
                    // the app still claimed the behaviour.
                    HelpColumn("Keyboard", shortcutHelp(isTraySupported), keyWidth = 118.dp.forText)
                    HelpColumn("Pointer", POINTER_HELP, keyWidth = 118.dp.forText)
                }
                Muted("Esc or F1 closes this.", Modifier.padding(top = Space.gutter))
            }
        }
    }
}

@Composable
private fun HelpColumn(title: String, rows: List<Pair<String, String>>, keyWidth: Dp) {
    Column {
        Text(title, style = DeskType.paneTitle, color = MaterialTheme.colorScheme.onSurface)
        rows.forEach { (keys, what) ->
            Row(Modifier.padding(top = Space.unit)) {
                Text(
                    keys,
                    style = DeskType.rowMeta,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(keyWidth),
                )
                Muted(what)
            }
        }
    }
}
