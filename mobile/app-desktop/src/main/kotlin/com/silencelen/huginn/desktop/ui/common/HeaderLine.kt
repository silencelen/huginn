package com.silencelen.huginn.desktop.ui.common

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.ui.chat.OptionPickerChip
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.system.IconButton

/**
 * One thing in the line over a conversation.
 *
 * @param rank which goes first where there is no room: the highest. 0 never goes.
 * @param inMenu its row in the line's menu while it has no place in the line; null where it is a mark that is written down elsewhere, too.
 * @param least where it stays and there is still too little room, it is cut down to this. Null for one that is never cut.
 */
class HeaderPiece(
    val key: String,
    val rank: Int,
    val inMenu: ((open: (HeaderPicker) -> Unit) -> HouseMenuItem)? = null,
    val least: Dp? = null,
    val content: @Composable () -> Unit,
)

/** Something to choose from: a chip in the line, or a row in its menu that opens the same choices. */
class HeaderPicker(
    /** What it is, for the row in the menu: the chip shows the choice alone. */
    val what: String,
    val label: String,
    val options: List<Pair<String, String>>,
    /** The option in force now, where one can say which that is. */
    val current: String? = null,
    val enabled: Boolean = true,
    /** Greyed under the others, and never to be picked. */
    val disabled: List<String> = emptyList(),
    val onPick: (String) -> Unit,
) {
    fun piece(rank: Int, key: String = what): HeaderPiece = HeaderPiece(
        key, rank,
        inMenu = { open -> HouseMenuItem(if (label == what) "$what…" else "$what: ${label.removeSuffix(" ${what.lowercase()}")}", enabled = enabled) { open(this) } },
    ) { OptionPickerChip(label = label, options = options, enabled = enabled, disabled = disabled, onPick = onPick) }

    internal fun rows(): List<HouseMenuItem> =
        options.map { (value, text) -> HouseMenuItem(text, selected = value == current, icon = if (value == current) Icons.Filled.Check else null) { onPick(value) } } +
            disabled.mapIndexed { n, text -> HouseMenuItem(text, enabled = false, dividerBefore = n == 0) {} }
}

/** Which pieces have a place, by their widths: the rule of [HeaderLine], for itself. */
object HeaderRoom {
    /**
     * @param room what the name and the pieces have together, @param name what the name is never made narrower than
     * @param menu the width of the menu's button, which takes its place with the first piece that goes where it does not stand there always
     * @return the places of those that stay in the line
     */
    fun stay(room: Int, name: Int, widths: List<Int>, ranks: List<Int>, menu: Int, menuAlways: Boolean): Set<Int> {
        val stay = widths.indices.filterTo(LinkedHashSet()) { widths[it] > 0 }
        var used = name + (if (menuAlways) menu else 0) + stay.sumOf { widths[it] }
        var gone = false
        for (i in widths.indices.sortedByDescending { ranks[it] }) {
            if (used <= room || ranks[i] <= 0) break
            if (!stay.remove(i)) continue
            used -= widths[i]
            if (!gone && !menuAlways) used += menu
            gone = true
        }
        return stay
    }
}

/**
 * The line over a conversation: its name, and what can be set and done there.
 *
 * ⚠ THE NAME WAS WHAT GAVE WAY (2026-12-28). It had what the chips left, and in half of a full-HD screen they left nothing: a chat had no
 * name there, and Ask or Act and the menu lay outside the window. So the name keeps [nameMin], and what has no room goes into the menu, one
 * after the other by [HeaderPiece.rank]. All of it is measured, not looked up in a table of widths: with larger text the same window has
 * room for less.
 *
 * @param verbs what the menu holds besides that. Without any it is there only while something has gone into it.
 */
@Composable
fun HeaderLine(
    pieces: List<HeaderPiece>,
    menuName: String,
    modifier: Modifier = Modifier,
    nameMin: Dp = HEADER_NAME,
    verbs: List<HouseMenuItem> = emptyList(),
    name: @Composable () -> Unit,
) {
    val line = remember { LineState() }
    val slots: List<@Composable () -> Unit> = listOf<@Composable () -> Unit>(
        name,
        { Box(if (verbs.isEmpty() && line.gone.isEmpty()) GONE else Modifier) { LineMenu(menuName, verbs, pieces, line) } },
    ) + pieces.map { piece -> { Box(if (piece.key in line.gone) GONE else Modifier) { piece.content() } } }
    Layout(contents = slots, modifier = modifier) { measurables, constraints ->
        val free = Constraints(maxHeight = constraints.maxHeight)
        val room = constraints.maxWidth
        val gap = GAP.roundToPx()
        val menu = measurables[1].map { it.measure(free) }
        val menuWide = menu.maxOfOrNull { it.width } ?: 0
        // One that can be cut is measured last, once it is known how much room there is for it.
        val measured = measurables.drop(2).mapIndexed { i, of -> if (pieces[i].least == null) of.map { it.measure(free) } else null }
        fun Int?.withGap() = this?.takeIf { it > 0 }?.plus(gap) ?: 0
        val wants = measured.mapIndexed { i, of ->
            (if (of != null) of.maxOfOrNull { it.width } else measurables[i + 2].maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) }).withGap()
        }
        val nameWide = (nameMin.toPx() * fontScale).toInt() + gap
        val stay = HeaderRoom.stay(room, nameWide, wants, pieces.map { it.rank }, menuWide, verbs.isNotEmpty())
        val menuThere = verbs.isNotEmpty() || pieces.indices.any { it !in stay && wants[it] > 0 && pieces[it].inMenu != null }
        var over = nameWide + (if (menuThere) menuWide else 0) + stay.sumOf { wants[it] } - room
        val all = measured.mapIndexed { i, of ->
            of ?: run {
                val least = ((pieces[i].least ?: 0.dp).toPx() * fontScale).toInt()
                val limit = (wants[i] - gap - over.coerceAtLeast(0)).coerceIn(minOf(least, wants[i] - gap).coerceAtLeast(0), maxOf(0, wants[i] - gap))
                if (i in stay) over -= wants[i] - gap - limit
                measurables[i + 2].map { it.measure(Constraints(maxWidth = limit, maxHeight = constraints.maxHeight)) }
            }
        }
        val wide = all.map { of -> of.maxOfOrNull { it.width }.withGap() }
        val gone = pieces.indices.filter { it !in stay && wide[it] > 0 }.mapTo(LinkedHashSet()) { pieces[it].key }
        // The menu's button is wanted for what can be chosen there; a mark that is gone is written down elsewhere.
        val withMenu = verbs.isNotEmpty() || pieces.any { it.key in gone && it.inMenu != null }
        if (line.gone != gone) line.gone = gone
        val right = stay.sumOf { wide[it] } + if (withMenu) menuWide else 0
        val names = measurables[0].map { it.measure(Constraints(maxWidth = (room - right - gap).coerceAtLeast(0), maxHeight = constraints.maxHeight)) }
        val shown = names + (if (withMenu) menu else emptyList()) + stay.flatMap { all[it] }
        // As high with all of it as with some: a piece that comes or goes moves nothing under the line.
        val height = (shown + all.flatten() + menu).maxOfOrNull { it.height }?.coerceIn(constraints.minHeight, constraints.maxHeight) ?: constraints.minHeight
        layout(room, height) {
            fun Int.middle() = Alignment.CenterVertically.align(this, height)
            names.forEach { it.placeRelative(0, it.height.middle()) }
            var x = room - right
            stay.sorted().forEach { i -> all[i].forEach { it.placeRelative(x + gap, it.height.middle()) }; x += wide[i] }
            if (withMenu) menu.forEach { it.placeRelative(x, it.height.middle()) }
        }
    }
}

/**
 * Which conversation is shown. What is open over it, a menu or a question, is remembered by this, so that it is closed as soon as another one is
 * there: a verb is for the conversation it was opened over.
 *
 * ⚠ And no `key` round the whole header, which would say the same: in the pages of a session and a chat that left the message box below with the
 * draft it had, and what somebody typed after a change of conversation was not to be seen.
 */
internal val LocalConversation = compositionLocalOf<Any?> { null }

/** What a conversation is called. Cut where the line is short of room, and then a pointer on it shows the whole of it. */
@Composable
fun RowScope.HeaderName(title: String) {
    var cut by remember { mutableStateOf(false) }
    Tip(title, Modifier.weight(1f, fill = false), wanted = cut) {
        Text(
            title,
            // By its own direction, or a Hebrew name is cut at the end and has its dots at the beginning.
            style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { cut = it.hasVisualOverflow },
        )
    }
}

/** The name's own share: a word or two of it, and its mark. More where there is more. */
val HEADER_NAME = 132.dp
private val GAP = 6.dp

/** For a piece without a place: nothing is read out of it, and Tab goes past it. */
private val GONE = Modifier.focusProperties { canFocus = false }.clearAndSetSemantics { }

private class LineState {
    var gone: Set<String> by mutableStateOf(emptySet())
}

@Composable
private fun LineMenu(name: String, verbs: List<HouseMenuItem>, pieces: List<HeaderPiece>, line: LineState) {
    val of = LocalConversation.current
    var open by remember(of) { mutableStateOf(false) }
    var picking by remember(of) { mutableStateOf<HeaderPicker?>(null) }
    // Once all of it is in the line again it is closed, and does not come back by itself when the window gets narrow another time.
    val nothing = verbs.isEmpty() && pieces.none { it.key in line.gone && it.inMenu != null }
    LaunchedEffect(nothing) { if (nothing) { open = false; picking = null } }
    Box {
        Tip(name) {
            IconButton(onClick = { open = true }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Filled.MoreVert, contentDescription = name, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (open && !nothing) {
            fun row(piece: HeaderPiece) = piece.inMenu?.invoke { picker -> picking = picker }?.let { MenuLine(piece.key, it) }
            val folded = pieces.filter { it.key in line.gone }.mapNotNull(::row)
            val own = verbs.mapIndexed { n, v ->
                if (n > 0 || folded.isEmpty()) v
                else HouseMenuItem(v.label, v.icon, v.tone, v.enabled, v.selected, dividerBefore = true, header = v.header, why = v.why, onClick = v.onClick)
            }.asLines()
            // What has room in the line again can still be chosen here.
            val can = (pieces.mapNotNull(::row) + own).filter { it.item.enabled }.mapTo(HashSet()) { it.key }
            OpenMenu(folded + own, AtButton(), byKey = true, close = { open = false }, can = can)
        }
        picking?.takeIf { !nothing }?.let { key(it) { OpenMenu(it.rows().asLines(), AtButton(), byKey = true, close = { picking = null }) } }
    }
}
