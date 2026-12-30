package com.silencelen.huginn.ui.system

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp

/**
 * THE ONE ROW (UI-AUDIT.md section 3, "Row"): a leading dot or icon, a title
 * (mono where it is a name), one meta line, and a trailing time or state word.
 * Insets from [LocalRowMetrics]. Selected is `surfaceContainerLow` plus
 * SemiBold, nothing else. Sessions, chats, projects, members, apps, devices and
 * archived items all read this; a row that needs more is a card, not a row.
 */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    meta: String? = null,
    titleMono: Boolean = false,
    /**
     * The title's face and size outright, when a shell's own row type must win (the
     * desktop's session-name type on a project member row). Null keeps [titleMono]'s.
     */
    titleStyle: TextStyle? = null,
    titleColor: Color = Color.Unspecified,
    metaColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    metaMaxLines: Int = 1,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    /** Lines below the meta line, for the few rows (sessions, chats) that carry detail. */
    detail: (@Composable ColumnScope.() -> Unit)? = null,
    /** The title wraps in place of being cut: a setting's title is a sentence, a session's name is not. */
    titleWraps: Boolean = false,
    /** In the meta line's place, for a line that does more than say something (a settings explanation with its "More"). */
    metaLine: (@Composable () -> Unit)? = null,
    /** Beside the title while the title fits whole, under it otherwise (a state word, a host chip): see [NameLine]. */
    titleSuffix: (@Composable RowScope.() -> Unit)? = null,
    /**
     * At the end of the title line, before [trailing], by the same rule: a time, a context mark, a value. Unlike [trailing]
     * these make room for the title.
     */
    marks: (@Composable RowScope.() -> Unit)? = null,
    /**
     * The widest words that may come into [titleSuffix] and into [marks]. The row's lines are divided by the room for these, so its
     * height goes by its title and its width alone, and the rows below stay where they are when a word or an age changes. Empty for
     * something that does not change.
     */
    suffixRoom: String = NameRoom.STATE,
    marksRoom: String = NameRoom.MARKS,
    /** How many lines [marks] may have. */
    marksLines: Int = 1,
    /** Under the title [marks] begin where the title does: a value that belongs to it, not a column of times. */
    marksUnderTitle: Boolean = false,
    /**
     * The trailing is TEXT that may be long (a member's status), so it shares the
     * line with the title — up to half of it, ellipsized — instead of being
     * measured first and taking what it wants. Off for buttons and short marks.
     */
    trailingShares: Boolean = false,
) {
    val m = LocalRowMetrics.current
    val base = modifier.fillMaxWidth()
        .let { if (selected) it.background(MaterialTheme.colorScheme.surfaceContainerLow) else it }
        .let { if (onClick != null) it.focusMark().clickable(onClick = onClick) else it }
        .padding(horizontal = m.inset, vertical = m.vertical)
    // A row with detail lines aligns its dot and its trailing on the TITLE line,
    // top-left and top-right like the desktop, not on the row's middle (owner,
    // 2026-10-13). A one-line row stays centred.
    val topAligned = detail != null
    val titleLine = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
    val anchor: Modifier = if (topAligned) Modifier.height(titleLine) else Modifier
    // Half the row, for a sharing trailing: it takes what it needs up to that and
    // stays right-aligned (a weight split the line in two and left a gap).
    var shareCap by remember { mutableStateOf(Dp.Unspecified) }
    val density = LocalDensity.current
    Row(
        if (trailingShares) base.onSizeChanged { shareCap = with(density) { (it.width / 2).toDp() } } else base,
        verticalAlignment = if (topAligned) Alignment.Top else Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Box(anchor, contentAlignment = Alignment.Center) { leading() }
            Spacer(Modifier.width(Scale.s12))
        }
        Column(Modifier.weight(1f)) {
            val face = titleStyle
                ?: if (titleMono) LocalMonoStyle.current.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize)
                else MaterialTheme.typography.bodyMedium
            val weight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            val words = MaterialTheme.typography.labelSmall
            // A setting's value stands still, and has the line it needs.
            val room = if (marksUnderTitle || (titleSuffix == null && marks == null)) null else rememberNameRoom(
                words, suffixRoom, marksRoom, Scale.s8,
                // The open row's title is bolder: it must not need another line for that. In the mono face it is as wide as before.
                name = title.takeIf { !selected && !titleMono && !titleWraps }, nameStyle = face.copy(fontWeight = FontWeight.SemiBold),
                endLines = marksLines,
            )
            val below: (@Composable () -> Unit)? = if (meta.isNullOrBlank()) null else ({
                Text(
                    meta,
                    style = words,
                    color = metaColor,
                    maxLines = metaMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            })
            val hangs = room != null && marks != null && metaLine == null
            NameLine(
                name = {
                    if (titleWraps) Text(title, style = face, fontWeight = weight, color = titleColor)
                    else Text(title, style = face, fontWeight = weight, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                beside = titleSuffix,
                end = marks,
                endAtStart = marksUnderTitle,
                room = room,
                under = if (hangs) below else null,
            )
            metaLine?.invoke()
            if (!hangs) below?.invoke()
            detail?.invoke(this)
        }
        if (trailing != null) {
            // A menu button after the marks has its own room at its edges.
            if (marks == null || marksUnderTitle) Spacer(Modifier.width(Scale.s12))
            Row(
                if (trailingShares) anchor.widthIn(max = shareCap) else anchor,
                verticalAlignment = Alignment.CenterVertically,
            ) { trailing() }
        }
    }
}
