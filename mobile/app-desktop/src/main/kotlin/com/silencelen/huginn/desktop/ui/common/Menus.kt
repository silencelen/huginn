package com.silencelen.huginn.desktop.ui.common

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuRepresentation
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.background
import androidx.compose.foundation.text.LocalTextContextMenu
import androidx.compose.foundation.text.TextContextMenu
import androidx.compose.foundation.text.TextContextMenuArea
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.focusable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import com.silencelen.huginn.ui.system.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLocalization
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.rememberCursorPositionProvider
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.ProjectMemberState
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.data.QuickActions
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.TerminalLaunch
import com.silencelen.huginn.ui.EndVerbs
import com.silencelen.huginn.ui.ProjectRules
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.silencelen.huginn.ui.QuickActionRules
import com.silencelen.huginn.ui.SelectionAction
import com.silencelen.huginn.ui.VerbTone
import com.silencelen.huginn.ui.theme.Faint
import com.silencelen.huginn.ui.theme.verbInk
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.system.MenuSectionTitle
import com.silencelen.huginn.ui.PROJECT_END_VERB
import com.silencelen.huginn.ui.memberLabel
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.PlatformLocalization
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import com.silencelen.huginn.ui.system.focusMark
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Right-click menus.
 *
 * THE VERB SURFACE A DESKTOP ALREADY HAS. Before this, a chat could not be
 * renamed or deleted from this client at all, and the fix was never going to be a
 * row of icons: a hover control in the list and a header button in the detail pane
 * are two controls doing one verb, which is the house rule this violates most
 * often. Right-click is one place for all of them, it costs no pixels, and it is
 * where a mouse looks first.
 *
 * BUILT ON THE TOOLKIT'S OWN [ContextMenuArea] rather than a hand-rolled popup:
 * it already owns the parts that are tedious and easy to get subtly wrong — the
 * secondary-click detector, dismissal on outside click and on window blur, and the
 * cursor-anchored position provider that keeps a menu opened near the bottom edge
 * on screen. What is ours is the LOOK ([HuginnMenuLook]) and the CONTENT (the
 * builders at the foot of this file, which are pure and asserted).
 *
 * A menu row is [HuginnMenuItem]: it SUBCLASSES the toolkit's `ContextMenuItem`
 * rather than replacing it, so `ContextMenuArea` still accepts it while the look
 * can ask the one extra question the base class cannot answer — how hard this
 * row lands.
 *
 * ⚠ THE DESTRUCTIVE-VERB RULE, which used to be a boolean and is now three
 * tones ([VerbTone]):
 *
 *  * [VerbTone.DESTRUCTIVE] — the full `error` red. Work can be lost: the
 *    deletes, and `Kill session`.
 *  * [VerbTone.SOFT] — a LIGHTER red (`error` at [SOFT_VERB_ALPHA], one token in
 *    `:ui`'s theme so the phone's menu and this one cannot drift apart).
 *    `Wrap up` and nothing else: it ends the session, and it loses nothing,
 *    and drawing it as an ordinary row left the menu's two ending verbs looking
 *    like unrelated things.
 *  * [VerbTone.PLAIN] — everything else, INCLUDING `Archive…`, which ends a
 *    session and keeps every part of it. Red there would claim a verb does
 *    something it does not.
 */
class HuginnMenuItem(
    label: String,
    val tone: VerbTone = VerbTone.PLAIN,
    /** Why it cannot be done now, in a few words: it stands under the label, and the row takes no press. */
    val why: String? = null,
    /**
     * What people call this verb, for the palette: it finds the row by these, and by the label's words. One that ends, archives or deletes
     * something is only ever the first line there for one of these, written out ([filterPalette]).
     */
    val words: List<String> = emptyList(),
    onClick: () -> Unit,
) : ContextMenuItem(label, { if (why == null) onClick() }) {
    /** Whether it asks before it does anything: a box to fill in, or a question. What does not is never what Enter takes in the palette unless it was named. */
    val asks: Boolean get() = tone != VerbTone.PLAIN || label.endsWith("…")
}

/**
 * A SECTION TITLE, not a verb: the name of what the rows under it act on. The
 * detail header's one ⋮ holds a member's verbs and its project's, and each half
 * is headed by its name so "Rename…" and "Kill session" say what they reach.
 * Both renderings — [MenuButton]'s house menu and the right-click look — draw it
 * with `MenuSectionTitle`: quiet, never pressable, and its click does nothing.
 */
class MenuSection(label: String) : ContextMenuItem(label, {})

// ------------------------------------------------------------------ adapter
//
// ONE MODEL, TWO RENDERINGS. `:ui`'s [HouseMenuItem] is the platform-neutral row
// the phone's ⋮ menus and this file's [MenuButton] draw; [HuginnMenuItem] is the
// same row in the shape the toolkit's `ContextMenuArea` accepts. The two
// converters below are the only bridge, so a field added to one has exactly one
// place to be carried across — the drift this exists to stop.

/** A context-menu row as a house row. A plain toolkit item is a PLAIN verb. */
fun ContextMenuItem.toHouseMenuItem(): HouseMenuItem =
    if (this is MenuSection) {
        HouseMenuItem(label, header = true, onClick = {})
    } else {
        val why = (this as? HuginnMenuItem)?.why
        HouseMenuItem(label, tone = (this as? HuginnMenuItem)?.tone ?: VerbTone.PLAIN, enabled = why == null, why = why, onClick = onClick)
    }

/**
 * A house row as a context-menu row. The toolkit's item has no disabled state,
 * so a disabled house row keeps its label and does nothing when pressed; use
 * [toHuginnMenu] to drop such rows from a list instead.
 */
fun HouseMenuItem.toHuginnMenuItem(): HuginnMenuItem {
    val house = this
    return HuginnMenuItem(label, tone, why = why) { if (house.enabled) house.onClick() }
}

/** A context menu has no dead rows: what cannot be done says why, or is dropped. */
fun List<HouseMenuItem>.toHuginnMenu(): List<HuginnMenuItem> = filter { it.enabled || it.why != null }.map { it.toHuginnMenuItem() }

/**
 * The menu, drawn in the app's palette instead of the toolkit's default grey.
 *
 * A context menu is the one surface a user is certain came from the operating
 * system unless it says otherwise, and the default representation genuinely does
 * look like a different program — light chrome over a near-black window.
 */
private object HuginnMenuLook : ContextMenuRepresentation {
    @Composable
    override fun Representation(state: ContextMenuState, items: () -> List<ContextMenuItem>) {
        val open = state.status as? ContextMenuState.Status.Open ?: return
        val list = items()
        if (StillAsking in list) return
        val close = { state.status = ContextMenuState.Status.Closed }
        // Nothing to choose: nothing is drawn, and nothing counts as open.
        if (list.all { it is MenuSection }) {
            LaunchedEffect(open) { if (state.status === open) close() }
            return
        }
        key(open) {
            val byKey = !open.rect.isEmpty
            // The row's button begins somewhere in the row; the row itself begins at 0.
            val at = if (!byKey) rememberCursorPositionProvider(offset = DpOffset(2.dp, 2.dp)) else if (open.rect.left > 0f) AtButton(open.rect) else AtItsRow
            OpenMenu(list.map { it.toHouseMenuItem() }.asLines(), at, byKey, close)
        }
    }
}

/** A row of an open menu, and which one it is: "Context window: 40% used" is still that row when it is 41. */
internal class MenuLine(val key: String, val item: HouseMenuItem)

internal fun List<HouseMenuItem>.asLines(): List<MenuLine> {
    var section = 0
    val times = HashMap<String, Int>()
    return map {
        if (it.header) section++
        val key = "$section ${it.label}"
        MenuLine("$key ${times.merge(key, 1, Int::plus)}", it)
    }
}

/**
 * THE MENU, whichever way it was opened: over a row, by its button, or by the one in a header.
 *
 * ⚠ IT STAYS AS IT WAS WHEN IT OPENED. The lists behind it come anew every few seconds, and with each a verb can be there that was not, or be
 * gone: the rows moved, and the finger that was on "Copy chat id" was on "Delete". So no row moves. One that cannot be done any more stays
 * where it is, grey, and does nothing; what is new is there the next time. Whoever uses this puts it into the composition when it opens and
 * takes it out when it closes.
 *
 * @param can the [MenuLine.key]s of what can be done now
 * @param byKey whether the first row has the keyboard at once
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun OpenMenu(
    now: List<MenuLine>,
    at: PopupPositionProvider,
    byKey: Boolean,
    close: () -> Unit,
    can: Set<String> = now.filter { it.item.enabled }.mapTo(HashSet()) { it.key },
) {
    val lines = remember { now }
    // Those that cannot be done, too: the keyboard and a screen reader get to the reason.
    val keys = remember { MenuKeys(lines.indices.filter { !lines[it].item.header }) }
    val scheme = MaterialTheme.colorScheme
    Popup(
        popupPositionProvider = at,
        onDismissRequest = close,
        properties = PopupProperties(focusable = true),
        // Escape closes, and no key gets to what is behind an open menu.
        onKeyEvent = { e ->
            if (e.type == KeyEventType.KeyDown) {
                if (e.key == Key.Escape || e.key == Key.Tab) close() else keys.goes(e.key)
            }
            true
        },
    ) {
        // ⚠ A MENU ROW IS NOT SELECTABLE TEXT. One of these opens over the transcript's own selection, inside its `SelectionContainer`, whose
        // registrar this content would otherwise inherit across a layout-root boundary. See OverlaysDisableSelectionTest for what that costs.
        DisableSelection {
            keys.input = LocalInputModeManager.current
            if (byKey) LaunchedEffect(Unit) { keys.goes(Key.MoveHome) }
            Surface(
                color = scheme.surfaceContainerHigh,
                shape = RoundedCornerShape(6.dp),
                tonalElevation = 8.dp,
                // Wider with larger letters, or the longest verb is cut.
                modifier = Modifier.widthIn(min = 168.dp, max = 320.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).border(1.dp, scheme.outline, RoundedCornerShape(6.dp)),
            ) {
                // IntrinsicSize.Max, and it is what stops a four-item menu from opening 320dp wide. The rows `fillMaxWidth` so the hover
                // highlight spans the menu; inside a Surface whose only other constraint is a `widthIn` MAX, that fill resolves to the max.
                // Measuring the column first makes the fill relative to the content again.
                Column(Modifier.width(IntrinsicSize.Max).verticalScroll(rememberScrollState()).padding(vertical = Space.tight)) {
                    lines.forEachIndexed { index, line ->
                        val item = line.item
                        // A section after the first is set apart by a hairline.
                        if (item.dividerBefore || item.header && index > 0) HorizontalDivider(Modifier.padding(vertical = Space.tight), color = scheme.outline)
                        if (item.header) MenuSectionTitle(item.label, Modifier.padding(horizontal = Space.wide, vertical = Space.tight))
                        else MenuRow(item, gone = item.enabled && line.key !in can, keys, index, close)
                    }
                }
            }
        }
    }
}

/** @param gone it could be done when the menu opened, and cannot any more */
@Composable
private fun MenuRow(item: HouseMenuItem, gone: Boolean, keys: MenuKeys, index: Int, close: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    // `hoverable` + the interaction source rather than the desktop-only `onPointerEvent`: it is stable API, it is the same source the click
    // already needs, and hover is what a pointer expects a menu to answer.
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val blocked by rememberUpdatedState(gone)
    // One row is lit: the pointer's, once it is on one, and the keyboard's from the next key on.
    LaunchedEffect(hovered) { if (hovered) keys.byPointer = true }
    // "Wrap up" is as black as the others: one that is quieter than its neighbours reads as one that cannot be pressed.
    val lit = if (keys.byPointer) hovered else focused
    val ink = when {
        // What cannot be done now is no warning: that red made as faint as this was not to be read.
        item.tone != VerbTone.DESTRUCTIVE || !item.enabled || gone -> scheme.onSurface
        // The ground of a lit row comes nearer to that red.
        lit -> scheme.onErrorContainer
        else -> verbInk(item.tone, scheme)
    }.let { if (item.enabled && !gone) it else it.copy(alpha = Faint.NOT_NOW) }
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = Space.tight)
            .clip(RoundedCornerShape(4.dp))
            .background(if (lit) scheme.surfaceContainerHighest else androidx.compose.ui.graphics.Color.Transparent)
            .hoverable(interaction)
            .focusRequester(keys.of(index))
            .onFocusChanged { if (it.isFocused) keys.at = index }
            .focusMark(RoundedCornerShape(4.dp))
            // One that has gone keeps the keyboard, which is on this row.
            .then(
                if (item.enabled) Modifier.semantics { if (gone) { disabled(); stateDescription = GONE_NOW } }
                    .clickable(interactionSource = interaction, indication = null, role = Role.Button) { if (!blocked) { close(); item.onClick() } }
                else Modifier.focusable(interactionSource = interaction).semantics(mergeDescendants = true) { role = Role.Button; disabled() },
            )
            .padding(horizontal = Space.wide, vertical = Space.tight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.wide),
    ) {
        item.icon?.let { Icon(it, contentDescription = null, modifier = Modifier.size(MENU_GLYPH_DP), tint = ink) }
        Column {
            Text(
                item.label,
                style = DeskType.rowTitle,
                color = ink,
                fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            item.why?.let { Text(it, style = DeskType.rowMeta, color = scheme.onSurfaceVariant) }
        }
    }
}

private const val GONE_NOW = "Not possible any more"

/** What the arrow keys, Home and End do in a menu whose [rows] can be chosen: round and round, past what is only a title. */
@OptIn(ExperimentalComposeUiApi::class)
private class MenuKeys(private val rows: List<Int>) {
    private val all = HashMap<Int, FocusRequester>()
    fun of(row: Int): FocusRequester = all.getOrPut(row) { FocusRequester() }
    var at = -1
    var byPointer by mutableStateOf(false)

    /** A menu is a window of its own to Compose, and where the mouse was used last no button takes the keyboard. */
    var input: InputModeManager? = null

    fun goes(key: Key) {
        val here = rows.indexOf(at)
        val to = when (key) {
            Key.DirectionDown -> (here + 1) % rows.size
            Key.DirectionUp -> if (here <= 0) rows.lastIndex else here - 1
            Key.MoveHome, Key.PageUp -> 0
            Key.MoveEnd, Key.PageDown -> rows.lastIndex
            else -> return
        }
        byPointer = false
        input?.requestInputMode(InputMode.Keyboard)
        runCatching { of(rows[to]).requestFocus() }
    }
}

/** Where the menu of a row goes that the keyboard has opened: under the row it is about, or over it where there is no room, and within the window. */
private object AtItsRow : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val into = anchorBounds.height / 3
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left + into else anchorBounds.right - into - popupContentSize.width
        val under = anchorBounds.bottom - into
        val y = if (under + popupContentSize.height <= windowSize.height) under else anchorBounds.top + into - popupContentSize.height
        return within(IntOffset(x, y), windowSize, popupContentSize)
    }
}

/**
 * Where the menu of a button goes: under it, or over it where there is no room, and it ends where the button does. Where it fits neither way
 * it goes beside the button and never over it: whoever presses the button a second time, to close the menu, had pressed a verb.
 *
 * @param from the button within what the menu hangs on; all of that where it is null
 */
internal class AtButton(private val from: Rect? = null) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val left = anchorBounds.left + (from?.left?.toInt() ?: 0)
        val right = if (from != null) anchorBounds.left + from.right.toInt() else anchorBounds.right
        val top = anchorBounds.top + (from?.top?.toInt() ?: 0)
        val bottom = if (from != null) anchorBounds.top + from.bottom.toInt() else anchorBounds.bottom
        val x = right - popupContentSize.width
        val at = when {
            bottom + popupContentSize.height <= windowSize.height -> IntOffset(x, bottom)
            popupContentSize.height <= top -> IntOffset(x, top - popupContentSize.height)
            right + popupContentSize.width <= windowSize.width -> IntOffset(right, top)
            popupContentSize.width <= left -> IntOffset(left - popupContentSize.width, top)
            else -> IntOffset(x, bottom)
        }
        return within(at, windowSize, popupContentSize)
    }
}

private fun within(at: IntOffset, window: IntSize, menu: IntSize) =
    IntOffset(at.x.coerceIn(0, (window.width - menu.width).coerceAtLeast(0)), at.y.coerceIn(0, (window.height - menu.height).coerceAtLeast(0)))

/** In a menu's list: what belongs in it is still being asked for, so it is not drawn yet. */
private object StillAsking : ContextMenuItem("", {})

/**
 * Installs the app's menu look for everything below. Applied once, at the shell's
 * root, so a menu opened from a list row and a menu opened from selected text in
 * the transcript are the same object.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WithHuginnMenus(content: @Composable () -> Unit) {
    val localization = LocalLocalization.current
    val fields = remember(localization) { TextMenu(localization) }
    CompositionLocalProvider(LocalContextMenuRepresentation provides HuginnMenuLook, LocalTextContextMenu provides fields, content = content)
}

/** How long the menu of a field waits for the clipboard. Another program can hold that, and then the menu comes without "Paste". */
private const val CLIPBOARD_WAIT_MS = 150L

/**
 * The menu of text: of a field, and of what is selected in a conversation.
 *
 * ⚠ ITS LIST IS MADE ANEW EACH TIME IT OPENS. The toolkit keeps the first list it was given for as long as it gets the same lambda, and
 * with its own menu of a field that was for good: opened once over an empty field, it had no Cut, Copy or Paste from then on.
 *
 * ⚠ THE CLIPBOARD IS NEVER READ ON THE DRAWING THREAD to find out whether there is something to paste. The program that owns it has to
 * answer for that, and one that hangs would hold up the whole window.
 *
 * @param first what stands above the toolkit's own rows
 * @param copy in place of the toolkit's own Copy
 */
@OptIn(ExperimentalFoundationApi::class)
private class TextMenu(
    private val words: PlatformLocalization,
    private val copy: ((TextContextMenu.TextManager) -> Unit)? = null,
    private val first: (TextContextMenu.TextManager) -> List<ContextMenuItem> = { emptyList() },
) : TextContextMenu {
    @Composable
    override fun Area(textManager: TextContextMenu.TextManager, state: ContextMenuState, content: @Composable () -> Unit) {
        val scope = rememberCoroutineScope()
        val open = state.status as? ContextMenuState.Status.Open
        // For which opening the clipboard has answered, and what: null is nothing to paste.
        var answer by remember(textManager) { mutableStateOf<Pair<ContextMenuState.Status.Open, (() -> Unit)?>?>(null) }
        LaunchedEffect(open, textManager) {
            if (open == null) { answer = null; return@LaunchedEffect }
            val asked = scope.async(Dispatchers.IO) { runCatching { textManager.paste }.getOrNull() }
            // By the real clock, whatever the window's own does.
            answer = open to withContext(Dispatchers.Default) { withTimeoutOrNull(CLIPBOARD_WAIT_MS) { asked.await() } }
        }
        val known = answer?.takeIf { it.first === open }
        val items = remember(open, known, textManager) {
            {
                if (known == null) listOf(StillAsking) else first(textManager) + listOfNotNull(
                    textManager.cut?.let { ContextMenuItem(words.cut, it) },
                    textManager.copy?.let { ContextMenuItem(words.copy) { if (copy == null) it() else copy.invoke(textManager) } },
                    known.second?.let {
                        ContextMenuItem(words.paste) {
                            // Asked once more, for it may be another program's by now, and only then read by the field itself.
                            scope.launch(Dispatchers.IO) {
                                val paste = runCatching { textManager.paste }.getOrNull() ?: return@launch
                                SwingUtilities.invokeLater { paste() }
                            }
                        }
                    },
                    textManager.selectAll?.let { ContextMenuItem(words.selectAll, it) },
                )
            }
        }
        TextContextMenuArea(textManager, items, state, content)
    }
}

/**
 * Wraps a row so secondary-click opens [items] over it.
 *
 * ⚠ [onOpenChange] EXISTS BECAUSE THE LIST MOVES (P-02). `SessionsList` sorts by
 * `activityAt` and re-renders on every poll, so a menu opened on one row can be
 * pressed against another — the desktop walker wound down the phone walker's
 * project lead exactly that way. The list freezes its order while any row menu is
 * open, and the only thing that can tell it one is open is this.
 *
 * The state is hoisted rather than observed after the fact: `ContextMenuState`
 * carries the open/closed status and `ContextMenuArea` accepts one, so this reads
 * the real thing instead of guessing from clicks.
 */
@Composable
fun RowMenu(
    items: () -> List<ContextMenuItem>,
    onOpenChange: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val state = remember { ContextMenuState() }
    val open = state.status is ContextMenuState.Status.Open
    val told by rememberUpdatedState(onOpenChange)
    // Told of what changes, and also when the row goes while its menu is open: a list that heard only of the opening held its order for good.
    DisposableEffect(open) {
        if (open) told(true)
        onDispose { if (open) told(false) }
    }
    // A new lambda for each opening: the toolkit keeps the list of one it knows.
    val fresh = remember(state.status, items) { { items() } }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val door = remember(state) { RowMenuDoor(state) }
    ContextMenuArea(items = fresh, state = state) {
        Box(
            Modifier.onSizeChanged { size = it }.onGloballyPositioned { door.row = it }.onKeyEvent { e ->
                val menu = e.key == MENU_KEY || e.key == Key.F10 && e.isShiftPressed
                if (menu && e.type == KeyEventType.KeyDown) {
                    state.status = ContextMenuState.Status.Open(Rect(0f, 0f, size.width.toFloat().coerceAtLeast(1f), size.height.toFloat().coerceAtLeast(1f)))
                }
                val aside = door.has && !door.atButton && e.key == Key.DirectionRight && !(e.isShiftPressed || e.isCtrlPressed || e.isAltPressed)
                if (aside && e.type == KeyEventType.KeyDown) door.toButton()
                menu || aside
            },
            propagateMinConstraints = true,
        ) { CompositionLocalProvider(LocalRowMenu provides door, content = content) }
    }
}

/** The menu of the row somebody is in, for the button on that row ([RowMenuButton]). */
internal class RowMenuDoor(private val state: ContextMenuState) {
    val open: Boolean get() = state.status is ContextMenuState.Status.Open
    var row: LayoutCoordinates? = null

    /** Whether the row has a button, and what gives it the keyboard. */
    var has = false
    val button = FocusRequester()
    var atButton by mutableStateOf(false)
    var had = false
    fun toButton() { atButton = true; runCatching { button.requestFocus() } }

    fun opens(button: LayoutCoordinates?) {
        val at = row?.takeIf { it.isAttached }?.let { r -> button?.takeIf { it.isAttached }?.let { r.localBoundingBoxOf(it) } }
        state.status = ContextMenuState.Status.Open(at ?: Rect(0f, 0f, 1f, 1f))
    }
}

internal val LocalRowMenu = compositionLocalOf<RowMenuDoor?> { null }

/** How much of a row's width is its menu button's, whether that is to be seen or not. The scrollbar has the last 8 of it. */
private val ROW_MENU_WIDE = 19.dp
private val ROW_MENU_HIGH = 24.dp

/** What the last words of a row stay away from that button, where they end right before it. A name that needs all of the row goes up to it. */
val BESIDE_ROW_MENU = 4.dp

/**
 * The button of a row's menu: three dots, inside a [RowMenu], and what it opens IS that row's right-click menu, the same list in the same
 * window. Nothing on screen said that a right-click does something.
 *
 * ⚠ ITS PLACE IS ALWAYS KEPT. A button that comes with the pointer and takes its room from the row's words moves them under the pointer.
 *
 * ⚠ TAB DOES NOT STOP HERE: a list is one stop ([ListWalk]). From its row the right arrow goes to it and the left one back, and the menu key
 * opens the menu without it.
 *
 * @param of what the row is about, for a screen reader, which finds the button whether it is [shown] or not
 * @param shown the pointer or the keyboard is on the row, or the row is the open one: a finger has no pointer to rest on a row
 */
@OptIn(ExperimentalComposeUiApi::class) // The way out of the button to its row.
@Composable
fun RowMenuButton(of: String, shown: Boolean, modifier: Modifier = Modifier) {
    val door = LocalRowMenu.current ?: return
    val words = "Actions for $of"
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val focus = LocalFocusManager.current
    val opens = { door.opens(place[0]) }
    // Behind its open menu it is still the one with the keyboard, and has it again afterwards.
    LaunchedEffect(door.open) { if (!door.open && door.atButton) runCatching { door.button.requestFocus() } }
    DisposableEffect(door) { door.has = true; onDispose { door.has = false; door.atButton = false } }
    Box(modifier.size(ROW_MENU_WIDE, ROW_MENU_HIGH), contentAlignment = Alignment.CenterEnd) {
        // A little wider than its place, over the gap beside it: it is small.
        val zone = Modifier.wrapContentWidth(Alignment.End, unbounded = true).size(22.dp, ROW_MENU_HIGH).onGloballyPositioned { place[0] = it }
        if (shown || door.open || door.atButton) {
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            Box(
                zone.focusRequester(door.button)
                    .onFocusChanged { if (!it.isFocused && !door.open && door.had) door.atButton = false; door.had = it.isFocused }
                    .focusProperties { canFocus = door.atButton }
                    .onKeyEvent { e -> (e.key == Key.DirectionLeft).also { if (it && e.type == KeyEventType.KeyDown) focus.moveFocus(FocusDirection.Exit) } }
                    // Round its own place only: the row's last word ends where that begins.
                    .focusMark(RoundedCornerShape(6.dp), drawn = DpSize(16.dp, ROW_MENU_HIGH - 2.dp))
                    .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = opens)
                    .semantics { contentDescription = words },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    Modifier.padding(end = 7.dp).size(13.dp, 22.dp).clip(RoundedCornerShape(5.dp))
                        .background(if (hovered || door.open) MaterialTheme.colorScheme.surfaceContainerHighest else androidx.compose.ui.graphics.Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null, modifier = Modifier.requiredSize(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            // Not to be seen, and a press goes to the row.
            Box(zone.semantics(mergeDescendants = true) { contentDescription = words; role = Role.Button; onClick { opens(); true } })
        }
    }
}

/** The key beside the right Ctrl that opens a menu. Compose has a name for it and no key behind that. */
internal val MENU_KEY = Key(java.awt.event.KeyEvent.VK_CONTEXT_MENU)

/**
 * THE SAME MENU, WITH SOMETHING TO PRESS.
 *
 * ⚠⚠ A RIGHT-CLICK IS NOT AN AFFORDANCE. Rename / Pause / Archive / Delete on a
 * project existed only behind a secondary click on the project's TITLE in the
 * detail header: no chevron, no ⋮, no hover mark, and a right-click on the
 * project row in the list offered nothing at all. The verbs themselves are good
 * — the three-way delete dialog is the best destructive dialog in the product —
 * and they were unreachable without guessing.
 *
 * So the same `List<ContextMenuItem>` gets a visible door. The list is built by
 * the same pure `…Menu()` function the right-click uses, which is what keeps the
 * two from offering different verbs about one object: the trap here is a second
 * hand-written copy of the items, which drifts the first time a verb is added.
 *
 * And it is the same menu to look at and to use ([OpenMenu]).
 */
@Composable
fun MenuButton(
    items: () -> List<ContextMenuItem>,
    description: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Filled.MoreVert,
    /** What the menu is about, where another one can come to stand there: an open one is closed then. */
    of: Any? = LocalConversation.current,
) {
    var open by remember(of) { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Box(modifier) {
        IconButton(onClick = { open = true }, modifier = Modifier.size(MENU_BUTTON_DP)) {
            Icon(
                icon,
                contentDescription = description,
                modifier = Modifier.size(MENU_GLYPH_DP),
                tint = scheme.onSurfaceVariant,
            )
        }
        if (open) OpenMenu(items().map { it.toHouseMenuItem() }.asLines(), AtButton(), byKey = true, close = { open = false })
    }
}

/** The ⋮ button's square and its glyph — the size every icon in a header bar is. */
private val MENU_BUTTON_DP = 28.dp

private val MENU_GLYPH_DP = 18.dp

// ------------------------------------------------------------------ content
//
// PURE, so the menus can be asserted. What a menu offers is a decision — a chat
// that is running offers "Stop", one that is not does not; a multi-row selection
// offers one delete rather than N — and a decision expressed only inside a
// composable lambda is a decision nobody can test.

/** The handlers a chat row's menu needs. Named so a call site cannot swap two. */
class ChatVerbs(
    val open: (String) -> Unit,
    val rename: (Chat) -> Unit,
    val stop: (String) -> Unit,
    val copyId: (String) -> Unit,
    val delete: (List<String>) -> Unit,
)

/**
 * @param selection every chat id currently selected. When the clicked row is one
 *   of several, the destructive verb addresses the whole selection and SAYS so —
 *   a menu that reads "Delete" and removes four things is the worst possible
 *   version of this feature.
 */
fun chatMenu(chat: Chat, selection: Set<String>, verbs: ChatVerbs): List<ContextMenuItem> {
    val multi = selection.size > 1 && chat.id in selection
    if (multi) {
        val ids = selection.toList()
        return listOf(
            HuginnMenuItem("Delete ${selection.size} chats", VerbTone.DESTRUCTIVE) { verbs.delete(ids) },
        )
    }
    val items = mutableListOf<ContextMenuItem>(
        HuginnMenuItem("Open") { verbs.open(chat.id) },
        HuginnMenuItem("Rename…", words = RENAME) { verbs.rename(chat) },
    )
    // Only while there is something to stop. A verb that is always present and
    // usually inert teaches people to ignore the menu.
    if (chat.running) items += HuginnMenuItem("Stop this run", words = listOf("stop", "cancel", "interrupt")) { verbs.stop(chat.id) }
    items += HuginnMenuItem("Copy chat id", words = listOf("copy", "id")) { verbs.copyId(chat.id) }
    // The server deletes no chat while it runs.
    items += HuginnMenuItem("Delete", VerbTone.DESTRUCTIVE, why = "Stop this run first.".takeIf { chat.running }, words = DELETE) { verbs.delete(listOf(chat.id)) }
    return items
}

/**
 * "Open in terminal": a real terminal attached to a tmux session through the
 * huginn CLI (`TerminalLaunch`). [label] is the launcher's own word for what will
 * open — Windows says "Open in PowerShell" only when PowerShell is the terminal
 * that will start — and [open] takes the tmux NAME, which is what the CLI
 * attaches to. Built once per Terminal setting by `rememberTerminalVerb`.
 */
class TerminalVerb(val label: String, val open: (String) -> Unit)

/** The handlers a session row's menu needs. */
class SessionVerbs(
    val open: (String) -> Unit,
    val rename: (Session) -> Unit,
    val interrupt: (String) -> Unit,
    val copyName: (String) -> Unit,
    /** Compact the session's context (types "/compact"). Not destructive. */
    val compact: (String) -> Unit,
    /** Ask Claude to wrap up (and, host willing, end on settle). The SOFT end. */
    val softEnd: (List<String>) -> Unit,
    /**
     * End for good AND keep the way back — the cwd, a copy of the conversation
     * and the exact resume command.
     *
     * NULL on a daemon without the feature, which is what keeps the item out of
     * the menu: a verb whose only outcome is a 404 is worse than no verb.
     */
    val archive: ((List<String>) -> Unit)? = null,
    val kill: (List<String>) -> Unit,
    /**
     * A terminal on this session, right after Open. Null where nothing wires a
     * launcher (a test), which keeps the item out rather than inert.
     */
    val openTerminal: TerminalVerb? = null,
    /**
     * Restart the session's Claude Code so it loads what a launch loads now
     * ([RestartWords]). Offered only where [RestartWords.offered] says the
     * daemon speaks runtime and is not already cycling the row; null keeps it
     * out (a test).
     */
    val restart: ((Session) -> Unit)? = null,
    /**
     * "Share screen": this computer's own share with the session, accepted at
     * once (the press is the consent). Null on a daemon without screen shares,
     * which keeps the item out.
     */
    val shareScreen: ((String) -> Unit)? = null,
    /**
     * The same verbs for the sessions somebody saw, by when each of them began: a name goes to the next session that is called so. Each looks
     * once more, and does nothing to another one. Null where nothing is known of that (a test).
     */
    val seen: ((Map<String, Long>) -> SessionVerbs)? = null,
)

/**
 * Whether a row may offer "Open in terminal" on [name]: the daemon routes to it,
 * and the CLI can open the name as it is. A name the CLI would fold (`Foo`) or
 * refuse (`a.b`) is not offered an open that reaches a different session or
 * none — the header's name menu applies the same gate (`TerminalLaunch.offer`)
 * and offers a copy instead; a row has "Copy session name" for that.
 */
private fun terminalOffered(name: String, addressable: Boolean): Boolean =
    addressable && TerminalLaunch.problem(name) == null

/** @param selected the rows of [selection], for a menu over several */
fun sessionMenu(session: Session, selection: Set<String>, verbs: SessionVerbs, selected: List<Session> = emptyList()): List<ContextMenuItem> {
    @Suppress("NAME_SHADOWING")
    val verbs = verbs.seen?.invoke((selected + session).associate { it.name to it.createdAt }) ?: verbs
    val multi = selection.size > 1 && session.name in selection
    if (multi) {
        val names = selection.toList()
        return buildList {
            add(HuginnMenuItem(EndVerbs.soft(selection.size), VerbTone.SOFT) { verbs.softEnd(names) })
            verbs.archive?.let { a -> add(HuginnMenuItem("Archive ${selection.size} sessions…") { a(names) }) }
            add(HuginnMenuItem(EndVerbs.hard(selection.size), VerbTone.DESTRUCTIVE) { verbs.kill(names) })
        }
    }
    // Every route of the daemon refuses such a name, and a menu full of lines that do nothing says nothing.
    val lost = "Huginn cannot work with this name. Rename it in tmux.".takeIf { !session.addressable || !com.silencelen.huginn.desktop.ui.sessionAddressable(session.name) }
    // The daemon types none of these at a question, and says no.
    val asks = lost ?: "It waits for an answer. Answer it first.".takeIf { session.state == "attention" }
    return buildList {
        add(HuginnMenuItem("Open", why = lost) { verbs.open(session.name) })
        // A terminal IS a way of opening, so it sits with Open rather than among
        // the verbs that act on the session. Single rows only: a terminal
        // attaches to one session, and a multi-selection is verbs about all of them.
        verbs.openTerminal?.takeIf { terminalOffered(session.name, session.addressable) }?.let { t ->
            add(HuginnMenuItem(t.label, words = TERMINAL) { t.open(session.name) })
        }
        // The server refuses it for a member of a project: the others reach it by that name.
        val member = "Its project gives it this name. Rename it in the project.".takeIf { session.project != null }
        add(HuginnMenuItem("Rename…", why = lost ?: member, words = RENAME) { verbs.rename(session) })
        // Esc into the pane. Named for the key so the menu teaches the keyboard
        // rather than competing with it.
        add(HuginnMenuItem("Interrupt (Esc)", why = lost, words = INTERRUPT) { verbs.interrupt(session.name) })
        add(HuginnMenuItem("Copy session name", words = COPY_NAME) { verbs.copyName(session.name) })
        // Single rows only: a share is one session's, and starts capturing at once.
        verbs.shareScreen?.let { share -> add(HuginnMenuItem("Share screen", why = lost, words = listOf("share")) { share(session.name) }) }
        // The context manager: types "/compact" so the owner can reclaim context
        // without opening the pane. Host guards a plain shell / waiting question.
        add(HuginnMenuItem("Compact context", why = asks ?: "It is compacting now.".takeIf { session.compacting }, words = COMPACT) { verbs.compact(session.name) })
        // Beside the other maintenance verb, and only on a daemon that has the
        // route (the runtime cell and the route ship together): a restart is a
        // send-queue job that resumes the conversation in place, so it is PLAIN,
        // not a red. Not offered while the daemon is already cycling the row.
        verbs.restart?.takeIf { RestartWords.offered(session) }?.let { r ->
            add(HuginnMenuItem(RestartWords.MENU, why = lost, words = RESTART) { r(session) })
        }
        // The graceful sibling of "Kill session": sends the wrap-up phrase, and the
        // host (auto-end on) ends the session once it settles. A LIGHTER red than
        // the kill — it ends the session and loses nothing — and the two are a
        // pair, which is what the old "Wind down" / "End session" pairing failed
        // to say. Both words are EndVerbs'; the phone draws the same two.
        add(HuginnMenuItem(EndVerbs.soft(1), VerbTone.SOFT, why = asks, words = WRAP_UP) { verbs.softEnd(listOf(session.name)) })
        // BETWEEN the wrap-up and the kill, because that is what it is: a wrap-up
        // that leaves something behind. PLAIN, not either red — ending a session
        // you can bring back is the least destructive of the three.
        verbs.archive?.let { a -> add(HuginnMenuItem("Archive…", why = asks, words = listOf(ARCHIVE_WORD)) { a(listOf(session.name)) }) }
        add(HuginnMenuItem(EndVerbs.hard(1), VerbTone.DESTRUCTIVE, why = lost, words = KILL) { verbs.kill(listOf(session.name)) })
    }
}

// What people call these verbs, for the palette: see [HuginnMenuItem.words].
private val RENAME = listOf("rename", "name")
private val TERMINAL = listOf("terminal", "shell", "powershell", "open")
private val INTERRUPT = listOf("interrupt", "stop", "esc", "escape", "cancel")
private val COPY_NAME = listOf("copy", "name")
private val COMPACT = listOf("compact")
private val RESTART = listOf("restart")
private val WRAP_UP = listOf("wrap", "end", "finish")
private val KILL = listOf("kill", "end")
private val DELETE = listOf("delete", "remove")
/** Archive is no red verb, but it ends what it is about. */
internal const val ARCHIVE_WORD = "archive"

/**
 * The handlers a project row's menu needs, and the two a MEMBER row's does.
 *
 * One class for both because they are one menu with two shapes — the project and
 * the sessions inside it — and splitting them would let a call site wire the
 * member's End to the project's Delete without anything noticing.
 */
class ProjectVerbs(
    val open: (ProjectRow) -> Unit,
    val rename: (ProjectRow) -> Unit,
    /** Pause, or resume. Which one is decided by the row's status, not by the caller. */
    val setStatus: (ProjectRow, String) -> Unit,
    val delete: (ProjectRow) -> Unit,
    /** Open one member's session detail, without leaving Projects. */
    val openMember: (ProjectRow, ProjectMemberState) -> Unit,
    /** Type a line into that member, from the lead. Rides the send queue. */
    val message: (ProjectRow, ProjectMemberState) -> Unit,
    /** KILL that member's tmux session ("Kill session"). The project keeps the membership row. */
    val endMember: (ProjectRow, ProjectMemberState) -> Unit,
    /** A terminal on a member's session, as on a session row. Null where nothing wires a launcher. */
    val openTerminal: TerminalVerb? = null,
    /** "Rename…": the member's DISPLAY NAME (its `label`), never its tmux or peer name. */
    val renameMember: (ProjectRow, ProjectMemberState) -> Unit,
    /** Esc into the member's pane, by tmux name — the session row's interrupt. */
    val interrupt: (String) -> Unit,
    /** The member's tmux name onto the clipboard. */
    val copyName: (String) -> Unit,
    /** Types "/compact" into the member, by tmux name — the session row's verb. */
    val compact: (String) -> Unit,
    /**
     * Restart the member's Claude Code, as on a session row. Null keeps it out (a
     * test, or nothing wired); offered only where [sessionOf] finds the member's
     * session and [RestartWords.offered] says so.
     */
    val restart: ((Session) -> Unit)? = null,
    /** "New task…": the dashboard's re-role (`PATCH …/members/:role {description}`). */
    val newTask: (ProjectRow, ProjectMemberState) -> Unit,
    /** "Ask to wrap up": the dashboard's SOFT end (`DELETE …/members/:role?end=1`). */
    val wrapUp: (ProjectRow, ProjectMemberState) -> Unit,
    /** The member's row in the Sessions list, by tmux name; it carries the runtime Restart is gated on. */
    val sessionOf: (String) -> Session? = { null },
    /** As [SessionVerbs.seen], for the members' sessions. */
    val seen: ((Map<String, Long>) -> ProjectVerbs)? = null,
)

/**
 * What to offer over a PROJECT row.
 *
 * Pause and Resume are one slot, and which word it carries is
 * [ProjectRules.canTransition]'s answer rather than this file's opinion — the
 * daemon owns the transition table, and a menu that offered "Resume" on a project
 * that cannot be resumed would be a 409 with a friendly label on it. A project
 * with neither move available (an archived one) gets neither row.
 */
fun projectMenu(project: ProjectRow, verbs: ProjectVerbs): List<ContextMenuItem> = buildList {
    add(HuginnMenuItem("Open") { verbs.open(project) })
    // ⚠ THE PROJECT RENAMES, THE SLUG DOES NOT. `slug` is the tmux and peer
    // namespace every member is named in and it never moves; this changes the
    // display name and nothing else. A MEMBER's Rename… is the same rule one
    // level down — its display name moves, its session names never do (below).
    add(HuginnMenuItem("Rename…", words = RENAME) { verbs.rename(project) })
    // ⚠ `canTransition` ANSWERS TRUE FOR A MOVE TO WHERE YOU ALREADY ARE, which
    // is right for a save that changes nothing and wrong for a menu: asked alone
    // it puts "Resume" on a running project and "Pause" on a paused one. So the
    // WORD comes from the status this project is in, and the rules say whether
    // that word is a move the daemon will take.
    val status = ProjectRules.statusWord(project.status)
    if (status == "active" && ProjectRules.canTransition(status, "paused")) {
        add(HuginnMenuItem("Pause", words = listOf("pause", "stop")) { verbs.setStatus(project, "paused") })
    }
    if (status == "paused" && ProjectRules.canTransition(status, "active")) {
        add(HuginnMenuItem("Resume", words = listOf("resume", "continue")) { verbs.setStatus(project, "active") })
    }
    if (status != "archived" && ProjectRules.canTransition(status, "archived")) {
        add(HuginnMenuItem("Archive", words = listOf(ARCHIVE_WORD)) { verbs.setStatus(project, "archived") })
    }
    // Destructive because it forgets the record. Whether it also ENDS the sessions
    // is the dialog's question and the daemon's default is "nothing" — a delete
    // that silently killed twelve live sessions is not a delete anybody meant.
    add(HuginnMenuItem("Delete…", VerbTone.DESTRUCTIVE, words = DELETE) { verbs.delete(project) })
}

/**
 * What to offer over a MEMBER — its row in the project tree (right-click and its
 * ⋮) and the member's section of the detail header's one menu. ONE list for all
 * three, so they cannot offer different verbs about one member.
 *
 * A member is a session, so this is the session row's menu, in its order, with
 * the project's own verbs slotted in: Open, the terminal, Rename…, Message…,
 * Interrupt (Esc), Copy session name, Compact context, Restart, New task…, Ask
 * to wrap up, Kill session.
 *
 * ⚠⚠ RENAME… SETS THE DISPLAY NAME, NEVER THE SESSION'S NAME. A member's tmux
 * name is `<slug>-<role>` and its peer name `<slug>/<role>`; the daemon, the lead
 * and every sibling address it by them, and the session rename route refuses a
 * project member with a 409. So this Rename… is [ProjectVerbs.renameMember] —
 * the member's `label`, shown by the apps — and the session row's rename must
 * never be wired here.
 *
 * WHAT STILL APPLIES:
 *  * An ENDED member: Open while its session still exists, Rename…, Copy session
 *    name. Nothing that types into it or stops it.
 *  * An ABSENT member (not ended, no tmux session seen just now): the verbs the
 *    daemon carries (Message…, New task…, Ask to wrap up) stay, so a join that
 *    missed a session for a moment does not strip the menu; the verbs that act
 *    on the pane (the terminal, Interrupt, Compact, Restart, Kill) go.
 *  * The LEAD: no New task… (the daemon refuses re-roling the lead) and no Ask to
 *    wrap up (the lead is the project) — [ProjectRules.canDrop], as on the dashboard.
 */
fun projectMenu(
    project: ProjectRow,
    member: ProjectMemberState,
    verbs: ProjectVerbs,
): List<ContextMenuItem> = buildList {
    @Suppress("NAME_SHADOWING")
    val verbs = verbs.sessionOf(member.name)?.let { verbs.seen?.invoke(mapOf(it.name to it.createdAt)) } ?: verbs
    val ended = ProjectRules.ended(member)
    // Its pane is there to act on: present, and never once ended (an ended
    // member's tmux name is reused on this host within hours — a terminal or a
    // kill on it would reach somebody else's work).
    // Spawned at all: a member not spawned yet has no session name, and every verb
    // that reaches a session (open, copy, message, a new task, a wrap-up) could only fail.
    val spawned = member.name.isNotEmpty()
    // ...nor a pane, whatever a poll says of it: Kill, Interrupt and Compact would reach "".
    val pane = !ended && member.present && spawned
    if (ProjectRules.opensSession(member)) add(HuginnMenuItem("Open") { verbs.openMember(project, member) })
    verbs.openTerminal
        ?.takeIf { pane && terminalOffered(member.name, addressable = true) }
        ?.let { t -> add(HuginnMenuItem(t.label, words = TERMINAL) { t.open(member.name) }) }
    // Not on an ended row: the route names the member by its ROLE, and a role re-added
    // since belongs to the live member beside it, which the rename would then reach.
    if (!ended) add(HuginnMenuItem("Rename…", words = RENAME) { verbs.renameMember(project, member) })
    // ⚠ THE DAEMON TYPES THIS; the sessions' own `SendMessage` does not come
    // through here at all. Named "Message" rather than "Send" because it lands in
    // a composer through the send queue and its gates, which is a message being
    // delivered rather than a key being pressed.
    if (!ended && spawned) add(HuginnMenuItem("Message…", words = listOf("message", "send")) { verbs.message(project, member) })
    if (pane) add(HuginnMenuItem("Interrupt (Esc)", words = INTERRUPT) { verbs.interrupt(member.name) })
    if (spawned) add(HuginnMenuItem("Copy session name", words = COPY_NAME) { verbs.copyName(member.name) })
    if (pane) add(HuginnMenuItem("Compact context", words = COMPACT) { verbs.compact(member.name) })
    verbs.restart
        ?.takeIf { pane }
        ?.let { r -> verbs.sessionOf(member.name)?.takeIf { RestartWords.offered(it) }?.let { s -> r to s } }
        ?.let { (r, s) -> add(HuginnMenuItem(RestartWords.MENU, words = RESTART) { r(s) }) }
    if (!ended && spawned && ProjectRules.canDrop(member)) {
        add(HuginnMenuItem("New task…", words = listOf("task")) { verbs.newTask(project, member) })
        // The soft end, in the session row's lighter red: it ends the member and
        // loses nothing. The dashboard's own word for it.
        add(HuginnMenuItem(PROJECT_END_VERB, VerbTone.SOFT, words = WRAP_UP) { verbs.wrapUp(project, member) })
    }
    if (pane) add(HuginnMenuItem(EndVerbs.hard(1), VerbTone.DESTRUCTIVE, words = KILL) { verbs.endMember(project, member) })
}

/**
 * The detail header's ONE menu (owner, 12-08: "one menu, two sections").
 *
 * With a member open: a section headed with the member's name (its display name,
 * else its role) holding [projectMenu] for the member, then a section headed with
 * the project's name holding [projectMenu] for the project — the SAME lists the
 * right-click on each half of the crumb builds, so every item says what it acts
 * on. Two identical ⋮ side by side opening two different menus was the bug.
 * With no member open: the project's menu as it always was.
 */
fun projectHeaderMenu(
    project: ProjectRow,
    member: ProjectMemberState?,
    verbs: ProjectVerbs,
): List<ContextMenuItem> {
    if (member == null) return projectMenu(project, verbs)
    return buildList {
        add(MenuSection(memberLabel(member)))
        addAll(projectMenu(project, member, verbs))
        add(MenuSection(ProjectRules.label(project)))
        addAll(projectMenu(project, verbs))
    }
}

/** Labels only — what a test asserts, and what a screenshot should show. */
fun labelsOf(items: List<ContextMenuItem>): List<String> = items.map { it.label }

// -------------------------------------------------------- selected text
//
// The verb surface a transcript already has: exactly one, the toolkit's Copy.
// These four join it — Explain, Execute, Quote, Ask in a new chat — and every one
// of them STAGES TEXT IN A COMPOSER. None of them sends. That is what makes
// right-click safe to put over a conversation at all: the worst outcome of a
// mis-click is text to delete.

/**
 * The handlers the selection menu needs. Named, so a call site cannot swap two —
 * and swapping Explain for Execute here would be a mis-fire nobody could see in
 * the menu, only in what appeared in the box.
 */
class SelectionVerbs(
    val explain: (String) -> Unit,
    val execute: (String) -> Unit,
    val quote: (String) -> Unit,
    val askInNewChat: (String) -> Unit,
)

/**
 * What to offer over selected transcript text.
 *
 * Pure, and the decision it carries is [QuickActionRules.offered]'s — shared with
 * the phone's action bar so the two clients never disagree about which verbs a
 * selection deserves. An EMPTY list is the right answer more often than it looks:
 * these items are PREPENDED to the toolkit's own, so returning nothing leaves
 * Copy exactly as it was.
 *
 * ⚠⚠ [selection] IS A FUNCTION, AND THAT IS THE WHOLE POINT. It is called TWICE
 * and the two calls answer different questions: once now, to decide which verbs
 * this selection deserves, and again INSIDE the click, to read the text that is
 * actually staged. A captured `String` was the 1.1.0 bug — see the header of
 * [WithTranscriptSelectionMenu] for why the list a menu was built from can be
 * older than the selection the reader is looking at.
 *
 * @param actions the host's wording, or null on a daemon older than 3.0.1 — which
 *   narrows this to Quote, the one verb whose text this client writes itself.
 */
fun selectionMenu(
    selection: () -> String,
    actions: QuickActions?,
    verbs: SelectionVerbs,
): List<ContextMenuItem> = QuickActionRules.offered(selection(), actions).map { action ->
    // Not destructive, any of them: red would be claiming a verb does something
    // that cannot be undone, and staging text in a composer is undone by Delete.
    HuginnMenuItem(action.label) {
        // READ AT CLICK TIME, never at build time. Every verb goes through this
        // one line, so Explain, Execute and Ask in a new chat cannot drift from
        // Quote — they were all staging the same stale string.
        val text = selection()
        when (action) {
            SelectionAction.EXPLAIN -> verbs.explain(text)
            SelectionAction.EXECUTE -> verbs.execute(text)
            SelectionAction.QUOTE -> verbs.quote(text)
            SelectionAction.ASK_IN_NEW_CHAT -> verbs.askInNewChat(text)
        }
    }
}

/**
 * The same menu for a selection that cannot change under it — a fixed string.
 *
 * For callers (and assertions) that hold the text outright rather than a live
 * manager. It is a convenience, NOT the path the transcript takes: anything
 * reading a real selection must pass the function so the click can re-read it.
 */
fun selectionMenu(
    selection: String,
    actions: QuickActions?,
    verbs: SelectionVerbs,
): List<ContextMenuItem> = selectionMenu({ selection }, actions, verbs)

/**
 * Installs [selectionMenu] over the text selection inside [content].
 *
 * ⚠⚠ THIS IS [LocalTextContextMenu], NOT the [LocalContextMenuRepresentation]
 * that [WithHuginnMenus] provides at the shell root. Two different composition
 * locals, trivially conflated, and they answer different questions: the
 * representation is the LOOK (drawn once, for every menu in the app), this is the
 * CONTENT of the menu the toolkit opens over selected text. Providing the wrong
 * one gets you a correctly-styled menu with no new entries in it and looks for
 * all the world like the feature silently failed.
 *
 * Provided TIGHTLY, around the transcript's `SelectionContainer` and nothing
 * else. Every `TextField` in the app reads the same local ([WithHuginnMenus] gives
 * them the plain one), so providing this any higher would put "Explain" in the right-click menu of the composer the text is
 * being staged into.
 *
 * Our items are PREPENDED to the toolkit's own — Copy, and whatever else the
 * selection manager offers — rather than replacing them, which is why this
 * rebuilds the default's item list (from [LocalLocalization], so the wording
 * stays the platform's) instead of calling `TextContextMenu.Default`: the default
 * builds the area itself and there is no seam to add to.
 *
 * ⚠⚠ THE ITEM LIST IS CACHED BY THE TOOLKIT, ONCE, FOR THE LIFE OF ONE
 * `ContextMenuData`, so [TextMenu] hands it a new lambda each time the menu
 * opens. In 1.1.0 the list built on the FIRST right-click of a session was the
 * list every later one used, with the first selection's text frozen inside every
 * verb: Quote staged text the reader had highlighted minutes earlier.
 *
 * And [selectionMenu] takes a FUNCTION, so the text a verb stages is read inside
 * the click rather than captured when the row was built. The list is cheap to
 * get wrong again; the text no longer depends on it being right.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WithTranscriptSelectionMenu(
    verbs: SelectionVerbs,
    actions: QuickActions?,
    content: @Composable () -> Unit,
) {
    val localization = LocalLocalization.current
    val clipboard = LocalClipboardManager.current
    val menu = remember(verbs, actions, localization, clipboard) {
        TextMenu(
            localization,
            // ⚠⚠ OUR COPY, NOT THE TOOLKIT'S (D-5). A table is drawn cell by cell inside the SelectionContainer, so the platform hands back
            // every cell run together: `PlanetMoonsEarthThe Moon…`. `TableGrid` draws invisible row/cell marks and
            // `QuickActionRules.copyText` turns them back into markdown rows — which the toolkit's own Copy cannot do, and which would
            // otherwise put the zero-width marks on the clipboard verbatim.
            copy = { text ->
                val copied = QuickActionRules.copyText(text.selectedText.text)
                if (copied.isNotEmpty()) clipboard.setText(AnnotatedString(copied))
            },
            first = { text -> selectionMenu({ text.selectedText.text }, actions, verbs) },
        )
    }
    CompositionLocalProvider(LocalTextContextMenu provides menu, content = content)
}
