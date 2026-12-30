package com.silencelen.huginn.ui.system

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The room a [NameLine] keeps for what may come to stand on it, in pixels: a session works, then it needs you, and a minute ends.
 * Its lines are divided by this room and not by the words of the moment, so the rows under it stay where they are.
 */
@Immutable
data class NameRoom(
    /** The widest there may be beside the name; 0 for something that does not change. */
    val beside: Int,
    /** The widest there may be at the end. */
    val end: Int,
    /** One line of either. */
    val line: Int,
    /** The name as wide as it gets: the open row's is bolder. */
    val name: Int = 0,
    /** How many lines there may be at the end. */
    val endLines: Int = 1,
) {
    companion object {
        /** The widest of a session's state words. */
        const val STATE: String = "background work"
        /** A full context and an age of a year. */
        const val MARKS: String = "ctx 100%365d"
        /** The widest age alone. */
        const val AGE: String = "365d"
    }
}

/** The room for the widest words, [beside] and [end], in [style]. [gap] stands between the marks at the end. */
@Composable
fun rememberNameRoom(style: TextStyle, beside: String, end: String, gap: Dp, name: String? = null, nameStyle: TextStyle = style, endLines: Int = 1): NameRoom {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    return remember(measurer, density, style, beside, end, gap, name, nameStyle, endLines) {
        fun wide(text: String, face: TextStyle) = if (text.isEmpty()) 0 else measurer.measure(text, face, softWrap = false, maxLines = 1).size.width
        val bold = style.copy(fontWeight = FontWeight.SemiBold)
        NameRoom(
            beside = wide(beside, bold),
            end = wide(end, bold) + if (end.isEmpty()) 0 else with(density) { gap.roundToPx() },
            line = measurer.measure("0", style, softWrap = false, maxLines = 1).size.height,
            name = if (name == null) 0 else wide(name, nameStyle),
            endLines = endLines,
        )
    }
}

/**
 * A name and what is said beside it, and THE NAME WINS.
 *
 * On an open foldable a session with "background work" beside its name had 5 px left for the name: the words were measured
 * first and the name got the rest. Here everything stands on one line only while the name fits whole; otherwise the words go
 * to a line of their own under it, and the name has the whole width before it is cut.
 *
 * Each part is measured once, with the full width, so a list of forty of these costs what it did as plain Rows.
 *
 * @param beside right after the name: a state word, a host chip.
 * @param end at the end of the line: a time, a few buttons. It stays on the first line as long as the name still fits whole.
 * @param endAtStart what goes under the name begins where the name does, for a value that belongs to it. A time keeps its column.
 * @param inset how far the lines under the name are moved in, where a dot stands before it.
 * @param room for words that change by themselves: see [NameRoom]. Without it the words are taken as they are.
 * @param under the text below. An end that has no room beside the name stands at the right of this text's first line, and a second
 *   line of the end ("+1 queued" under "working") hangs beside this text, which gives way to it: neither makes the whole higher.
 *   Only with a [room].
 */
@Composable
fun NameLine(
    name: @Composable () -> Unit,
    beside: (@Composable RowScope.() -> Unit)?,
    end: (@Composable RowScope.() -> Unit)?,
    modifier: Modifier = Modifier,
    endAtStart: Boolean = false,
    inset: Dp = 0.dp,
    room: NameRoom? = null,
    under: (@Composable () -> Unit)? = null,
) {
    if (beside == null && end == null && under == null) {
        name()
        return
    }
    Layout(
        content = {
            name()
            Row(verticalAlignment = Alignment.CenterVertically) { beside?.invoke(this) }
            Row(verticalAlignment = Alignment.CenterVertically) { end?.invoke(this) }
            under?.invoke()
        },
        modifier = modifier,
    ) { parts, limits ->
        val free = Constraints(maxWidth = limits.maxWidth)
        val n = parts[0].measure(free)
        val b = parts[1].measure(free)
        val e = parts[2].measure(free)
        val gap = Scale.s8.roundToPx()
        val inward = inset.roundToPx()
        // Nothing to say takes no gap either: a chat on this server has no chip.
        fun gapped(wide: Int) = if (wide == 0) 0 else gap + wide
        val bw = gapped(maxOf(b.width, if (beside == null) 0 else room?.beside ?: 0))
        val ew = gapped(maxOf(e.width, if (end == null) 0 else room?.end ?: 0))
        val nw = maxOf(n.width, room?.name ?: 0)
        val line = room?.line ?: 0
        val wide = limits.maxWidth
        val boundless = wide == Constraints.Infinity
        val endUp = boundless || nw + ew <= wide
        val besideUp = boundless || nw + bw + (if (endUp) ew else 0) <= wide
        // With the end below, the words keep it company there, if both fit.
        val fitBelow = inward + bw - gap + ew <= wide
        val besideDown = bw > 0 && (!besideUp || (!endUp && fitBelow))
        val together = besideDown && !endUp && fitBelow
        // With a text below, an end that has no room on the line stands beside that text's first line, not on a line of its own.
        val besideText = room != null && under != null && !endUp && !together
        // What the end is over one line hangs beside the text below; without such a text the line is as high as it is.
        val eh = if (room != null && under != null) minOf(e.height, line) else e.height
        val first = maxOf(n.height, if (besideDown) 0 else b.height, if (endUp) eh else 0)
        val second = maxOf(if (besideDown) maxOf(b.height, line) else 0, if (!endUp && !besideText && (together || !besideDown)) maxOf(eh, line) else 0)
        val third = if (!endUp && !besideText && besideDown && !together) maxOf(eh, line) else 0
        val lines = first + second + third
        val ey = when {
            endUp -> (first - eh) / 2
            besideText -> lines
            together || !besideDown -> first + (second - eh) / 2
            else -> first + second
        }
        val hangs = !besideText && ey + e.height > lines
        val t = parts.getOrNull(3)
        // Beside a second line at the end the text below keeps the height it has with the full width.
        val th = if (t != null && hangs) t.maxIntrinsicHeight(wide) else 0
        val u = when {
            t == null -> null
            besideText -> t.measure(Constraints(maxWidth = (wide - ew).coerceAtLeast(0)))
            hangs -> t.measure(Constraints(maxWidth = (wide - gap - e.width).coerceAtLeast(0), maxHeight = th))
            else -> t.measure(free)
        }
        val high = lines + when {
            u == null -> 0
            besideText -> maxOf(u.height, line * (room?.endLines ?: 1))
            hangs -> th
            else -> u.height
        }
        val across = when {
            boundless -> maxOf(n.width + gapped(b.width) + gapped(e.width), u?.width ?: 0)
            ew > 0 || u != null -> wide
            else -> maxOf(n.width + if (besideDown) 0 else gapped(b.width), if (besideDown) inward + b.width else 0)
        }
        layout(across.coerceAtLeast(limits.minWidth), maxOf(high, ey + e.height, limits.minHeight)) {
            n.placeRelative(0, (first - n.height) / 2)
            if (besideDown) b.placeRelative(inward, first + (second - b.height) / 2)
            else b.placeRelative(n.width + gap, (first - b.height) / 2)
            val ex = if (!endUp && endAtStart && !together) inward else (across - e.width).coerceAtLeast(0)
            e.placeRelative(ex, ey)
            u?.placeRelative(0, lines)
        }
    }
}
