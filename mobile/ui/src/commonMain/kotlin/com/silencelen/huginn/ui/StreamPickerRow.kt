package com.silencelen.huginn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import com.silencelen.huginn.ui.system.focusMark

/**
 * The strip above a session's conversation that chooses WHICH stream is being
 * read: the session's own transcript, or one subagent's.
 *
 * Until now a fan-out arrived as a single folded card keyed on nothing but the
 * `sidechain` flag, so two concurrent agents were one undifferentiated block of
 * interleaved work. Per-agent identity existed — in the work cards and on the
 * overview map — everywhere except the place the reader was actually reading.
 *
 * The ORDER is [StreamPicker] in `:core`, under test, because it is the whole
 * feature: a strip that lists agents in directory order buries the running one.
 * This file is the pixels only.
 */

/**
 * Whether a row is the one being read.
 *
 * `null` means Main, which is also [StreamPicker.MAIN_KEY]'s row, so the two
 * spellings of "the session itself" have to agree here rather than at each call
 * site. A workflow HEADER is never selected: it labels a group and picking it
 * would open a transcript that does not exist, and neither is the `…` PILL — it
 * has no agent id, and without this it would inherit Main's mark and leave two
 * chips claiming the body.
 */
/**
 * What a chip kept open only because it is being read says about itself.
 *
 * A word, not an icon: the reader is looking at a transcript that has stopped
 * growing and the only question they have is whether that is the agent or the
 * client.
 */
const val STREAM_FINISHED_HINT: String = "finished"

/**
 * How much of the surface's own text colour a settled chip keeps.
 *
 * DIMMED BUT READABLE. The strip's job while folded open is to let somebody find
 * a transcript they remember; text they have to lean in to read is a list they
 * scroll past. 0.6 over `onSurfaceVariant` — which is already the muted role —
 * compounded to something close to 40 % of the body text on the owner's phone.
 */
const val STREAM_DIM_ALPHA: Float = 0.7f

/** Disabled is the one state that should be hard to read: the chip cannot be used. */
const val STREAM_DISABLED_ALPHA: Float = 0.5f

/**
 * The opacity a chip's label is drawn at — the one place the three states are
 * compared, so "dimmed" cannot quietly drift under "disabled" again.
 */
fun streamChipTextAlpha(finished: Boolean, enabled: Boolean): Float = when {
    !enabled -> STREAM_DISABLED_ALPHA
    finished -> STREAM_DIM_ALPHA
    else -> 1f
}

fun streamChipSelected(item: StreamPicker.Item, selected: String?): Boolean {
    if (item.header || item.overflow) return false
    if (item.agentId == null) return selected == null || selected == StreamPicker.MAIN_KEY
    return selected == item.agentId
}

/**
 * Whether a chip of the strip drawn BY RUN is the one being read.
 *
 * A run's chip is, when the stream on screen is one of the members it stands
 * for: the run is where the reader's agent went, and a strip with nothing marked
 * reads as if Main were on screen. Any other chip is marked as [streamChipSelected]
 * says.
 */
fun streamRunSelected(chip: StreamPicker.StripChip, selected: String?): Boolean =
    if (chip.isRun) chip.members.any { streamChipSelected(it, selected) } else streamChipSelected(chip.item, selected)

/** The search box's label in one run's own list: what it searches. */
fun streamRunFilterLabel(run: StreamPicker.Item): String = "Filter " + run.fullLabel.ifBlank { run.label }

/** The strip's padding and the gap between two chips: the measuring and the drawing share them. */
private val STREAM_STRIP_PAD_H = 16.dp
private val STREAM_STRIP_PAD_V = 6.dp
private val STREAM_CHIP_GAP = 6.dp

/**
 * The chip row: ONE ROW, ALWAYS, on the phone and the desktop alike.
 *
 * ⚠⚠ IT WAS A FLOW THAT WRAPPED, and a fan-out wrapped it to three, five, eight
 * rows: on a phone, the top third of the screen before the conversation started.
 * Now, decided by [StreamPicker.fit] from the chips' MEASURED widths in the same
 * layout pass that draws them:
 *
 * 1. every stream's own chip while they all fit ([StreamPicker.Fit.ALL]);
 * 2. one chip per run when they do not — "Run 9030-31f · 5 running", which opens
 *    that run's own list; a lone agent keeps its own chip ([StreamPicker.Fit.BY_RUN]);
 * 3. and when even that does not fit, the same row scrolls sideways with the edge
 *    fade ([StreamPicker.Fit.BY_RUN_SCROLLS]). Main stays pinned first and the pill
 *    pinned last, so neither the way back nor the finished list is a scroll away.
 *
 * A desktop window mostly shows (1) and a phone mostly (2), because of their
 * widths — not because of which client it is.
 *
 * @param selected the picked agent id, or null for the session's own transcript.
 * @param onPick called with the agent id, or null for Main.
 * @param enabled false when the host cannot serve an agent transcript at all —
 *   a daemon older than 3.0.0 404s that route. The chips stay VISIBLE and say
 *   why rather than vanishing: an absent control is indistinguishable from a
 *   session that never spawned anything.
 * @param note the reason they are disabled, shown once at the end of the strip.
 * @param expanded whether the `…` pill is open. The pill itself is always drawn
 *   when the session has settled agents; this only says which way it points.
 * @param onToggleExpanded the pill was tapped.
 */
@Composable
fun StreamPickerRow(
    items: List<StreamPicker.Item>,
    selected: String?,
    onPick: (String?) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    note: String? = null,
    expanded: Boolean = false,
    onToggleExpanded: () -> Unit = {},
) {
    // One row is the Main chip on its own, which is the state every session
    // without subagents is in. Nothing to pick between, so nothing to draw.
    if (items.size <= 1 && note == null) return

    // ⚠ THE STRIP IS ALWAYS A STRIP. Everything up to and including the `…` pill
    // is the row above the transcript; everything after it is what the pill
    // stands for, and that goes in an OVERLAY rather than in the row. See
    // [StreamOverflowSheet].
    val strip = remember(items) { StreamPicker.strip(items) }
    // Which run's own list is open, by its chip's key.
    var openRun by remember { mutableStateOf<String?>(null) }

    SubcomposeLayout(modifier) { constraints ->
        val padH = STREAM_STRIP_PAD_H.roundToPx()
        val gap = STREAM_CHIP_GAP.roundToPx()
        // Each piece measured at the width it wants, by the same composable that
        // draws it — a font weight or a "finished" hint is width, and a second
        // opinion about a chip's width is a row that wraps by a pixel. Never placed.
        fun widths(slot: String, pieces: @Composable () -> Unit): List<Int> =
            subcompose(slot, pieces).map { it.measure(Constraints()).width }

        val main = widths("measure:main") {
            Measured { StreamChip(strip.main, streamChipSelected(strip.main, selected), enabled = false) {} }
        }.sum()
        val all = widths("measure:all") {
            strip.all.forEach { Measured { StreamChip(it, streamChipSelected(it, selected), enabled = false) {} } }
        }
        val byRun = widths("measure:byRun") {
            strip.byRun.forEach { Measured { StreamChip(it.item, streamRunSelected(it, selected), enabled = false) {} } }
        }
        val tail = widths("measure:tail") {
            strip.pill?.let { Measured { OverflowPill(it, expanded) {} } }
            note?.let { Measured { StripNote(it) } }
        }
        val room = if (constraints.hasBoundedWidth) (constraints.maxWidth - 2 * padH).coerceAtLeast(0) else Int.MAX_VALUE
        val fit = StreamPicker.fit(main, all, byRun, tail, gap, room)

        val row = subcompose("row") {
            StripRow(
                strip = strip,
                fit = fit,
                selected = selected,
                onPick = onPick,
                enabled = enabled,
                note = note,
                expanded = expanded,
                onToggleExpanded = onToggleExpanded,
                openRun = openRun,
                onOpenRun = { openRun = it },
                bounded = constraints.hasBoundedWidth,
            )
        }.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val w = (row.maxOfOrNull { it.width } ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
        val h = (row.maxOfOrNull { it.height } ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(w, h) { row.forEach { it.place(0, 0) } }
    }
}

/**
 * A piece composed only to be measured. It has NO SEMANTICS: it is never placed,
 * and a screen reader or a test that found every chip twice would be reading a
 * strip that is not on screen.
 */
@Composable
private fun Measured(content: @Composable () -> Unit) {
    Box(Modifier.clearAndSetSemantics { }) { content() }
}

/** The row [StreamPickerRow] decided on: Main, the chips the [fit] says, the pill. */
@Composable
private fun StripRow(
    strip: StreamPicker.Strip,
    fit: StreamPicker.Fit,
    selected: String?,
    onPick: (String?) -> Unit,
    enabled: Boolean,
    note: String?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    openRun: String?,
    onOpenRun: (String?) -> Unit,
    bounded: Boolean = true,
) {
    val pillGuard = remember { DismissGuard() }
    val chips = if (fit == StreamPicker.Fit.ALL) strip.all.map { StreamPicker.StripChip(it) } else strip.byRun
    // A run's list whose chip is gone — the run settled, or the strip widened to
    // every chip — closes with it, rather than springing open again the next time
    // that chip comes back.
    if (openRun != null && chips.none { it.isRun && it.item.key == openRun }) SideEffect { onOpenRun(null) }

    Row(
        Modifier.padding(horizontal = STREAM_STRIP_PAD_H, vertical = STREAM_STRIP_PAD_V),
        horizontalArrangement = Arrangement.spacedBy(STREAM_CHIP_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // PINNED FIRST, and always pickable: getting BACK to the session's own
        // transcript must never be a scroll away, nor depend on a route the host
        // may not have.
        StreamChip(strip.main, streamChipSelected(strip.main, selected), enabled = true) { onPick(strip.main.agentId) }
        if (chips.isNotEmpty() || note != null) {
            val scroll = rememberScrollState()
            // Its own width while the row fits, so the pill sits right after the last
            // chip. Only when it does not is it held to what Main and the pill leave,
            // and scrolls: a weight in a row that fits would hang the chips' width on
            // the parent's bound, and on an unbounded parent squeeze them to nothing.
            val share = if (fit == StreamPicker.Fit.BY_RUN_SCROLLS) Modifier.weight(1f, fill = false) else Modifier
            Row(
                // ⚠ The fade goes BEFORE the scroll, where the viewport is (EdgeFadeRow.kt).
                // No scroll under a parent with no width limit: a scrollable cannot be measured
                // at infinity, and a row that fit "everywhere" has nothing to scroll anyway.
                if (bounded) share.horizontalEdgeFade(scroll).horizontalScroll(scroll) else share,
                horizontalArrangement = Arrangement.spacedBy(STREAM_CHIP_GAP),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                chips.forEach { chip -> key(chip.item.key) {
                    if (chip.isRun) {
                        RunChip(
                            chip = chip,
                            selected = selected,
                            enabled = enabled,
                            open = openRun == chip.item.key,
                            onOpen = { open -> onOpenRun(if (open) chip.item.key else null) },
                            onPick = onPick,
                        )
                    } else {
                        StreamChip(
                            item = chip.item,
                            selected = streamChipSelected(chip.item, selected),
                            enabled = enabled || chip.item.agentId == null,
                            onPick = { onPick(chip.item.agentId) },
                        )
                    }
                } }
                if (note != null) StripNote(note)
            }
        }
        val pill = strip.pill
        if (pill != null) {
            // The pill is the ANCHOR as well as the control: the sheet opens over
            // it, where the reader's pointer or thumb already is.
            Box {
                OverflowPill(pill, expanded) { if (!pillGuard.recentlyDismissed()) onToggleExpanded() }
                StreamOverflowSheet(
                    rows = strip.folded,
                    expanded = expanded,
                    selected = selected,
                    enabled = enabled,
                    onDismiss = { pillGuard.dismissed(); onToggleExpanded() },
                    onPick = { id -> onToggleExpanded(); onPick(id) },
                )
            }
        }
    }
}

/**
 * A whole run as ONE chip: "Run 9030-31f · 5 running".
 *
 * It opens that run's own list — the members it stands for, running first, with
 * the search box — anchored on itself, where the thumb already is. Marked when
 * the stream on screen is one of its members ([streamRunSelected]).
 */
@Composable
private fun RunChip(
    chip: StreamPicker.StripChip,
    selected: String?,
    enabled: Boolean,
    open: Boolean,
    onOpen: (Boolean) -> Unit,
    onPick: (String?) -> Unit,
) {
    val guard = remember { DismissGuard() }
    Box {
        StreamChip(chip.item, streamRunSelected(chip, selected), enabled = true, role = Role.Button) {
            if (!guard.recentlyDismissed()) onOpen(!open)
        }
        StreamOverflowSheet(
            rows = chip.members,
            expanded = open,
            selected = selected,
            enabled = enabled,
            onDismiss = { guard.dismissed(); onOpen(false) },
            onPick = { id -> onOpen(false); onPick(id) },
            filterLabel = streamRunFilterLabel(chip.item),
        )
    }
}

/**
 * A tap on the chip that owns an open list reaches the list first as "outside":
 * it dismisses, and then the same tap lands on the chip, which would open it
 * again. The chip ignores a tap that follows its own list's dismissal by a
 * moment, so a second tap closes and stays closed.
 */
private class DismissGuard {
    private var mark: TimeMark? = null
    fun dismissed() { mark = TimeSource.Monotonic.markNow() }
    fun recentlyDismissed(): Boolean = mark?.let { it.elapsedNow() < DISMISS_TAP_WINDOW } == true
}

private val DISMISS_TAP_WINDOW = 250.milliseconds

/** Why the chips are disabled, said once at the end of the strip: one line, never a second row. */
@Composable
private fun StripNote(note: String) {
    WithCause(note, Modifier.padding(horizontal = 4.dp, vertical = 3.dp)) {
        Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
    }
}

/**
 * EVERYTHING THIS SESSION HAS FINISHED, AS AN OVERLAY WITH A SEARCH BOX.
 *
 * ⚠⚠ IT USED TO UNFOLD IN PLACE, and at the size real sessions reach that was
 * unusable in three separate ways. A day-long session settles hundreds; the
 * panel pushed the transcript down the screen to make room; every row read
 * `[Workflow harnes… · a85dfc1f` because a CHIP is 28 characters wide by layout
 * necessity, so dozens of rows were identical but for an opaque hex tail; and
 * there was no way to search 198 of them. The overlay fixes all three — it is
 * drawn over the conversation instead of shoving it, it has the width to say the
 * whole title, and the filter is the only honest way through a list that long.
 *
 * ⚠ THE CAP ENDS ON A WHOLE ROW. It was a flat 240dp over rows of whatever
 * height the text happened to make, so the list sliced its top and bottom rows
 * in half and read as a torn edge with nothing saying it scrolled. The height is
 * now [STREAM_SHEET_ROWS] × [STREAM_SHEET_ROW_HEIGHT] and every row is pinned to
 * that height, so a partly-visible row is unrepresentable and the boundary
 * itself says "there is more".
 *
 * ⚠⚠ THE CONTENT IS ONE `DisableSelection` BLOCK. A menu composes in its own
 * layout root while inheriting this one's composition locals — including the
 * transcript's `LocalSelectionRegistrar` — so a `Text` in here would register as
 * a selectable of a selection in another hierarchy, and the next press-drag
 * throws "layouts are not part of the same hierarchy". Same rule as `Tip` and
 * the link peek; see `OverlaysDisableSelectionTest`.
 */
@Composable
private fun StreamOverflowSheet(
    rows: List<StreamPicker.Item>,
    expanded: Boolean,
    selected: String?,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onPick: (String?) -> Unit,
    filterLabel: String = STREAM_SHEET_FILTER_LABEL,
) {
    // Cleared every time the sheet opens: a filter left over from last time is a
    // list that looks empty for no reason anybody can see.
    var query by remember(expanded) { mutableStateOf("") }
    val shown = remember(rows, query) { rows.filter { it.header || StreamPicker.matchesFilter(it, query) } }
    // Closed is NOT composed: a menu left to fade out is still on screen (and still
    // answers a search) for frames after the tap that closed it.
    if (!expanded) return

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(min = STREAM_SHEET_MIN_WIDTH, max = STREAM_SHEET_MAX_WIDTH),
    ) {
        DisableSelection {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(filterLabel) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                )
                HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
                if (shown.none { !it.header }) {
                    Text(
                        "Nothing matches.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.height(STREAM_SHEET_ROW_HEIGHT)
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                    return@Column
                }
                Column(
                    Modifier
                        .heightIn(max = STREAM_SHEET_MAX_HEIGHT)
                        .verticalScroll(rememberScrollState()),
                ) {
                    shown.forEach { item ->
                        if (item.header) SheetRunHeader(item) else {
                            SheetRow(
                                item = item,
                                selected = streamChipSelected(item, selected),
                                enabled = enabled,
                                onPick = { onPick(item.agentId) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * One stream in a list, at the width a chip never had: a finished one under the
 * pill, or a member of a run under its chip.
 */
@Composable
private fun SheetRow(
    item: StreamPicker.Item,
    selected: Boolean,
    enabled: Boolean,
    onPick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            // PINNED, so the cap above can only ever cut between rows.
            .height(STREAM_SHEET_ROW_HEIGHT)
            .background(if (selected) scheme.surfaceContainerHigh else scheme.surface)
            .focusMark().clickable(enabled = enabled, role = Role.Button, onClick = onPick)
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A run's list holds RUNNING members: the live dot and full strength, as on
        // the strip. Only a finished row is dimmed, which every row under the pill is.
        if (item.running) {
            Spacer(Modifier.size(5.dp).clip(CircleShape).background(scheme.primary))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            StreamPicker.sheetLabel(item),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = scheme.onSurface.copy(
                alpha = streamChipTextAlpha(finished = item.finished && !selected, enabled = enabled),
            ),
            maxLines = 1,
            // Ellipsised at the OVERLAY's width rather than at a chip's 28
            // characters — which is the whole difference between a list you can
            // read and dozens of rows of the same clipped prefix.
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A run's name inside the sheet. Labels the rows under it; never pickable. */
@Composable
private fun SheetRunHeader(item: StreamPicker.Item) {
    Row(
        Modifier.fillMaxWidth().height(STREAM_SHEET_ROW_HEIGHT).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            item.fullLabel.ifBlank { item.label },
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The search box's own label, named so a test can hold the sheet to it. */
const val STREAM_SHEET_FILTER_LABEL: String = "Filter finished streams"

/**
 * One row of the fold, pinned.
 *
 * ⚠ THE CAP HAS TO BE A MULTIPLE OF THIS. A flat ceiling over rows of whatever
 * height the text made sliced the first and last rows in half, and a torn edge
 * with no fade and no scrollbar reads as a rendering fault rather than as "there
 * is more below".
 */
val STREAM_SHEET_ROW_HEIGHT = 34.dp

/** How many whole rows the fold shows before it scrolls inside itself. */
const val STREAM_SHEET_ROWS: Int = 7

/**
 * How tall the unfolded list is allowed to get before it scrolls.
 *
 * The cap is the point: the fold exists so a session that fanned out two hundred
 * times does not own the screen, and an unfold with no ceiling gives it away
 * again. Derived rather than typed, so it can only ever end on a whole row.
 */
val STREAM_SHEET_MAX_HEIGHT = STREAM_SHEET_ROW_HEIGHT * STREAM_SHEET_ROWS

/** Wide enough for a real title, capped so it does not become the window. */
private val STREAM_SHEET_MIN_WIDTH = 320.dp
private val STREAM_SHEET_MAX_WIDTH = 560.dp

/**
 * The `…` pill: everything this session has finished, folded into one row.
 *
 * It carries the COUNT because a bare ellipsis asks the reader to guess whether
 * unfolding it is worth the tap — and because the count is the only thing on the
 * strip that still says how much work this session actually did once the live
 * chips have drained away.
 */
@Composable
private fun OverflowPill(item: StreamPicker.Item, expanded: Boolean, onToggle: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (expanded) scheme.surfaceContainerHigh
                else scheme.surfaceContainerHighest,
            )
            .focusMark().clickable(role = Role.Button, onClick = onToggle)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            item.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (expanded) FontWeight.SemiBold else FontWeight.Normal,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
        )
        if (item.count > 0) {
            Spacer(Modifier.width(5.dp))
            Text(
                item.count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/**
 * Selection is weight and a surface tint — the same vernacular as the tab strip.
 *
 * A [StreamPicker.Item.finished] chip is one the strip is not offering as live
 * work: an agent that has ended, either unfolded from the `…` pill or held open
 * because its transcript is the one on screen. It is drawn DIMMED and says so,
 * because a chip that looks live while nothing more will ever arrive on it is
 * the strip lying about its own body — the same failure as marking the wrong
 * chip.
 */
@Composable
private fun StreamChip(
    item: StreamPicker.Item,
    selected: Boolean,
    enabled: Boolean,
    role: Role = Role.Tab,
    onPick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dim = item.finished
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    dim -> scheme.surfaceContainerLow
                    selected -> scheme.surfaceContainerHigh
                    else -> scheme.surfaceContainerHighest
                },
            )
            .focusMark().clickable(enabled = enabled, role = role, onClick = onPick)
            // Said to the semantics tree as well as in weight and tint, so a screen
            // reader — and a test — can tell which stream is on screen.
            .semantics { this.selected = selected }
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The live dot, and only for a running agent: it is what makes the strip
        // worth scanning at all during a fan-out.
        if (item.running) {
            Spacer(Modifier.size(5.dp).clip(CircleShape).background(scheme.primary))
            Spacer(Modifier.width(5.dp))
        }
        Text(
            item.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected && !dim) FontWeight.SemiBold else FontWeight.Normal,
            color = when {
                selected && enabled && !dim -> scheme.onSurface
                // Dimmed over onSURFACE, not onSurfaceVariant: the muted role was
                // already the dim one, so dimming it again was dimming twice.
                dim && enabled -> scheme.onSurface.copy(alpha = streamChipTextAlpha(true, true))
                else -> scheme.onSurfaceVariant.copy(alpha = streamChipTextAlpha(dim, enabled))
            },
            maxLines = 1,
        )
        if (dim) {
            Spacer(Modifier.width(5.dp))
            Text(
                STREAM_FINISHED_HINT,
                style = MaterialTheme.typography.labelSmall,
                // The muted ink is as faint as words may be.
                color = scheme.onSurfaceVariant.copy(alpha = streamChipTextAlpha(false, enabled)),
                maxLines = 1,
            )
        }
    }
}
