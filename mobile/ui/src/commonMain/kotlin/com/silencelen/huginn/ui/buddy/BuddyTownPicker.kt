package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyCredit
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.ui.BuddyTownSearch
import com.silencelen.huginn.ui.BuddyTownWords
import com.silencelen.huginn.ui.LinkableText
import com.silencelen.huginn.ui.settings.SettingsRowStyle
import com.silencelen.huginn.ui.system.ListRow
import com.silencelen.huginn.ui.system.LocalRowMetrics
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The town of the buddy's garden, in the settings of both apps: the row that says which it is, and the search a press on
 * that opens. A thumb gets the search as a sheet and a pointer as a dialog; what is in it is the same.
 */

/** The test tags of the field, of a town in the list by its place in that, of the row that takes the town away, and of whose data that is. */
const val TOWN_FIELD_TAG: String = "buddy.town.field"
const val TOWN_ROW_TAG: String = "buddy.town.row."
const val TOWN_NONE_TAG: String = "buddy.town.none"
const val TOWN_CREDIT_TAG: String = "buddy.town.credit"

/** A row a thumb can hit. */
private val THUMB = 48.dp

/** The room for the towns in a dialog: always the same, so that this does not change its size while somebody types. */
private val LIST_TALL = 264.dp

/** For so long the field waits for its window to have the keyboard. */
private const val WINDOW_MS = 500L

/**
 * The row of the town in the settings, and beside it whose data its light and its weather are.
 *
 * @param id its id in the settings catalog
 */
@Composable
fun BuddyTownRow(id: String, buddy: BuddyState, onOpen: () -> Unit, modifier: Modifier = Modifier, highlighted: Boolean = false) {
    val view = buddy.view
    val place = view?.settings?.place
    val metrics = LocalRowMetrics.current
    Column(Modifier.widthIn(max = SettingsRowStyle.ROW_MAX_WIDTH).fillMaxWidth()) {
        ListRow(
            title = BuddyTownWords.TITLE,
            meta = if (view == null) BuddyTownWords.WHAT else if (place == null) BuddyTownWords.WITHOUT else BuddyTownWords.WITH,
            // In large letters it takes as many lines as it takes.
            metaMaxLines = Int.MAX_VALUE,
            selected = highlighted,
            onClick = onOpen,
            modifier = modifier.testTag(id).clip(RoundedCornerShape(Scale.radiusCard)),
            trailingShares = true,
            trailing = {
                if (view != null) {
                    Text(
                        place?.let(BuddyTownWords::where) ?: BuddyTownWords.NOT_SET,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Icon(
                    Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = Scale.s8).size(Scale.iconLarge),
                )
            },
        )
        if (place != null) {
            BuddyCredits(view?.town?.credit.orEmpty(), Modifier.padding(start = metrics.inset, end = metrics.inset, top = Scale.s4, bottom = metrics.vertical), after = BuddyTownWords.DRAWN)
        }
    }
}

/**
 * Whose data something is made from, in small letters, each a link to them. They ask for that wherever it is shown.
 *
 * @param after what the app says of it itself
 */
@Composable
fun BuddyCredits(credit: List<BuddyCredit>, modifier: Modifier = Modifier, after: String? = null) {
    if (credit.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val words = remember(credit, after, scheme) {
        val link = SpanStyle(color = scheme.primary, textDecoration = TextDecoration.Underline)
        val pointed = link.copy(background = scheme.primary.copy(alpha = 0.10f))
        val styles = TextLinkStyles(style = link, focusedStyle = pointed, hoveredStyle = pointed)
        buildAnnotatedString {
            credit.forEachIndexed { i, one ->
                if (i > 0) append(" · ")
                withLink(LinkAnnotation.Url(one.url, styles)) { append(one.text) }
            }
            if (after != null) append(". $after")
        }
    }
    LinkableText(words, MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, modifier = modifier.testTag(TOWN_CREDIT_TAG))
}

/** The search in a dialog, for a keyboard and a mouse. Nothing while nobody is looking for a town. */
@Composable
fun BuddyTownDialog(search: BuddyTownSearch, buddy: BuddyState) {
    val state = search.state.collectAsState().value ?: return
    // A dialog has a way to the browser of its own, which is not the app's.
    val browser = LocalUriHandler.current
    DisableSelection {
        AlertDialog(
            onDismissRequest = search::close,
            shape = RoundedCornerShape(Scale.radiusSheet),
            title = { Text(BuddyTownWords.TITLE, style = MaterialTheme.typography.titleSmall) },
            text = { CompositionLocalProvider(LocalUriHandler provides browser) { TownSearch(search, state, buddy, sheet = false) } },
            confirmButton = { TextButton(onClick = search::close) { Text("Close") } },
        )
    }
}

/**
 * The search in a sheet over all of the screen, for a thumb: what is found stands between the field and the keyboard.
 * Nothing while nobody is looking for a town.
 *
 * @param titled false on a phone on its side, where a title takes the place of the towns
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuddyTownSheet(search: BuddyTownSearch, buddy: BuddyState, titled: Boolean = true) {
    val state = search.state.collectAsState().value ?: return
    val browser = LocalUriHandler.current
    DisableSelection {
        ModalBottomSheet(
            onDismissRequest = search::close,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            // As tall as the screen it would have its handle under the clock.
            contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical) },
        ) {
            CompositionLocalProvider(LocalUriHandler provides browser) {
                Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = Scale.s16)) {
                    if (titled) {
                        Text(
                            BuddyTownWords.TITLE,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = LocalRowMetrics.current.inset).padding(bottom = Scale.s8),
                        )
                    }
                    TownSearch(search, state, buddy, sheet = true)
                }
            }
        }
    }
}

/**
 * The field, what has come of it, the towns, and what is told to whom.
 *
 * The keyboard does all of it: the arrows go from the field to the towns and back, and Enter goes to the first one or picks
 * the one it is on. What it is on is read aloud, which is why the focus itself goes there, and no mark beside it.
 *
 * @param sheet all of it goes up and down together there. In a dialog only the towns do
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TownSearch(search: BuddyTownSearch, state: BuddyTownSearch.State, buddy: BuddyState, sheet: Boolean) {
    val places = state.places.orEmpty()
    val set = buddy.view?.settings?.place != null
    val count = places.size + if (set) 1 else 0
    val field = remember { FocusRequester() }
    val rows = remember(count) { List(count) { FocusRequester() } }
    val walk = remember { Walk() }
    val keys = LocalSoftwareKeyboardController.current
    val modes = LocalInputModeManager.current

    // A window has the keyboard a moment after it is there, and a field that asks for it before that gets none on a phone.
    val window = LocalWindowInfo.current
    LaunchedEffect(Unit) {
        withTimeoutOrNull(WINDOW_MS) { snapshotFlow { window.isWindowFocused }.first { it } }
        // The field itself hears that it has the focus only once it has been there for a frame.
        withFrameNanos { }
        field.requestFocus()
    }
    LaunchedEffect(state.of, state.places) {
        val goes = walk.goes && state.current
        if (goes) walk.goes = false
        if (goes && walk.at == FIELD && places.isNotEmpty()) rows[0].requestFocus()
        // Others stand there now than the town it was on: nobody picks one they have not looked at.
        else if (walk.at != FIELD) field.requestFocus()
    }

    /** On to the first town of what stands in the field: at once, or as soon as there is one, unless somebody types on. */
    fun first() {
        if (!state.current) { walk.goes = true; search.now() } else if (places.isNotEmpty()) rows[0].requestFocus()
    }

    /** The arrows and Enter, in the field ([FIELD]) or on one of the rows under it. */
    fun Modifier.steps(from: Int) = onFocusChanged { if (it.isFocused) walk.at = from }.onPreviewKeyEvent { e ->
        val step = when (e.key) { Key.DirectionDown -> 1; Key.DirectionUp -> -1; else -> 0 }
        if (step == 0 && e.key !in PRESSES) return@onPreviewKeyEvent false
        // After a press of the mouse no row takes the focus, until somebody uses a key.
        if (e.type == KeyEventType.KeyDown) modes.requestInputMode(InputMode.Keyboard)
        if (step == 0) return@onPreviewKeyEvent walk.strays(e, from)
        val to = from + step
        val waits = from == FIELD && to > from && state.due
        if (!waits && to !in FIELD until count) return@onPreviewKeyEvent from != FIELD
        if (e.type == KeyEventType.KeyDown) { if (waits) first() else (if (to == FIELD) field else rows[to]).requestFocus() }
        true
    }

    // Kept here as it is typed: what comes back from the search is a moment late for a field.
    var typed by remember { mutableStateOf(TextFieldValue(state.typed, TextRange(state.typed.length))) }
    val inset = if (sheet) LocalRowMetrics.current.inset else 0.dp
    // The line between rows is not to be seen on a dialog.
    val stroke = if (sheet) LocalHuginnColors.current.outlineHairline else MaterialTheme.colorScheme.outlineVariant
    Column {
        OutlinedTextField(
            value = typed,
            onValueChange = {
                val line = BuddyTownSearch.line(it.text)
                val now = if (line == it.text) it else it.copy(text = line)
                if (now.text != typed.text) { walk.goes = false; search.type(now.text) }
                typed = now
            },
            singleLine = true,
            label = { Text(BuddyTownWords.FIELD) },
            // It has its place always, or the words would move.
            trailingIcon = {
                Box(Modifier.size(Scale.iconLarge), contentAlignment = Alignment.Center) {
                    if (state.asks || state.sets) CircularProgressIndicator(Modifier.size(Scale.icon), strokeWidth = 2.dp)
                }
            },
            // Names of places are not in a phone's list of words, and it would put others in their place.
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keys?.hide(); first() }),
            modifier = Modifier.padding(horizontal = inset).fillMaxWidth().testTag(TOWN_FIELD_TAG).focusRequester(field).steps(FIELD),
        )
        Outcome(state, again = { field.requestFocus(); first() }, Modifier.padding(horizontal = inset))
        val list: @Composable () -> Unit = {
            Column {
                places.forEachIndexed { i, place ->
                    Town(place.name, BuddyTownWords.beside(place), Modifier.testTag("$TOWN_ROW_TAG$i").focusRequester(rows[i]).steps(i)) { search.pick(place) }
                }
                if (set) {
                    if (places.isNotEmpty()) HorizontalDivider(color = stroke)
                    Town(BuddyTownWords.NO_TOWN, BuddyTownWords.CLOCK, Modifier.testTag(TOWN_NONE_TAG).focusRequester(rows[count - 1]).steps(count - 1)) { search.pick(null) }
                }
            }
        }
        if (sheet) list() else {
            val scroll = rememberScrollState()
            Edge(stroke) { scroll.canScrollBackward }
            Box(Modifier.weight(1f, fill = false).height(LIST_TALL).verticalScroll(scroll)) { list() }
            Edge(stroke) { scroll.canScrollForward }
        }
        Text(
            BuddyTownWords.TOLD,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = inset).padding(top = Scale.s12),
        )
        // Its line is there before there is anything in it, or a dialog would grow with the first towns, and the field go up.
        val line = with(LocalDensity.current) { MaterialTheme.typography.labelSmall.lineHeight.toDp() }
        Box(Modifier.padding(horizontal = inset).padding(top = Scale.s8).heightIn(min = line)) {
            if (state.places != null) BuddyCredits(state.credit)
        }
    }
}

/** The field, where the rows under it are counted from 0. */
private const val FIELD = -1

/** The keys that press what has the focus. */
private val PRESSES = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

/** Where the keyboard was last in the search ([at]), and whether it goes on to the first town once that is there. */
private class Walk(var at: Int = FIELD, var goes: Boolean = false) {
    private var down: Key? = null
    private var began = FIELD

    /**
     * Whether [e] is about a key that went down elsewhere. Enter takes the keyboard from the field to a town while it is still
     * down: that it is held there, or comes up again, is no press of that town.
     */
    fun strays(e: KeyEvent, here: Int): Boolean {
        if (e.type == KeyEventType.KeyDown && e.key != down) { down = e.key; began = here }
        if (e.type == KeyEventType.KeyUp) down = null
        return began != here
    }
}

/** The edge of a list, with a line while it goes on there. It is as tall without one. */
@Composable
private fun Edge(line: Color, goesOn: () -> Boolean) = Box(Modifier.fillMaxWidth().height(1.dp).drawBehind { if (goesOn()) drawRect(line) })

/** What has come of it: how many towns there are, or why there are none. It is as tall while there is nothing to say, so that nothing moves. */
@Composable
private fun Outcome(state: BuddyTownSearch.State, again: () -> Unit, modifier: Modifier) {
    val wrong = state.wrong
    Row(modifier.heightIn(min = THUMB), verticalAlignment = Alignment.CenterVertically) {
        Text(
            wrong ?: state.places?.let { BuddyTownWords.many(it.size) }.orEmpty(),
            style = MaterialTheme.typography.labelSmall,
            color = if (wrong != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (wrong != null && state.places == null) TextButton(onClick = again) { Text(BuddyTownWords.AGAIN) }
    }
}

/** One of the rows to pick from, its second line in smaller letters. */
@Composable
private fun Town(name: String, beside: String, modifier: Modifier, onPick: () -> Unit) {
    var here by remember { mutableStateOf(false) }
    ListRow(
        title = name,
        meta = beside,
        metaMaxLines = 3,
        titleColor = MaterialTheme.colorScheme.onSurface,
        onClick = onPick,
        modifier = modifier
            .onFocusChanged { here = it.isFocused }
            .heightIn(min = THUMB)
            .clip(RoundedCornerShape(Scale.radiusCard))
            .background(if (here) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent),
    )
}
