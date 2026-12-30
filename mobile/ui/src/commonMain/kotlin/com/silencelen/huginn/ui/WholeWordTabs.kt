package com.silencelen.huginn.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import com.silencelen.huginn.ui.system.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The room beside a tab's word: as Material draws it, and the least it needs where three of them share a narrow pane. */
private val TAB_PAD: Dp = 32.dp
private val TAB_PAD_LEAST: Dp = 20.dp

/** A scrolling row of tabs draws none narrower than this. */
private val TAB_LEAST: Dp = 90.dp
private val MARK_ROOM: Dp = 14.dp

/**
 * How wide each tab is, so that no word breaks inside. All are alike while the longest word fits a tab like that ("Conversation"
 * did not, in half an open foldable); then each goes by its own word, and what is left is shared out. Where [room] is not enough
 * even so, the widths are more than [room] together, and the row scrolls.
 */
internal fun tabWidths(words: List<Float>, room: Float, pad: Float, padLeast: Float, least: Float): List<Float> {
    if (words.isEmpty()) return emptyList()
    val alike = room / words.size
    if (words.all { maxOf(it + pad, least) <= alike }) return words.map { alike }
    val own = words.map { maxOf(it + padLeast, least) }
    val left = maxOf(0f, room - own.sum()) / words.size
    return own.map { it + left }
}

/**
 * Tabs whose words are read whole at any width and any size of text.
 *
 * @param marked the tab that may carry [mark] beside its word. Its room is kept whether or not the mark is there, so the tabs
 *   do not move when it comes.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WholeWordTabs(
    words: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    marked: Int = -1,
    mark: (@Composable () -> Unit)? = null,
) {
    val face = MaterialTheme.typography.titleSmall
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val widths = remember(words, face, density, measurer, maxWidth, marked) {
            with(density) {
                tabWidths(
                    words.mapIndexed { i, w ->
                        measurer.measure(w, face, softWrap = false, maxLines = 1).size.width + if (i == marked) MARK_ROOM.toPx() else 0f
                    },
                    maxWidth.toPx(), TAB_PAD.toPx(), TAB_PAD_LEAST.toPx(), TAB_LEAST.toPx(),
                ).map { it.toInt().toDp() }
            }
        }
        // The row brings a tab into sight when it is chosen, and not when its own width changes: beside a list that slides in, the
        // chosen tab was left outside. Whoever has scrolled the tabs by hand is left alone while the width stays.
        val chosen = remember { BringIntoViewRequester() }
        LaunchedEffect(widths, maxWidth) {
            // The tabs stand where they belong only once the new widths have been laid out.
            withFrameNanos { }
            chosen.bringIntoView()
        }
        ScrollableTabRow(selectedTabIndex = selected, edgePadding = 0.dp) {
            words.forEachIndexed { i, word ->
                val here = if (i == selected) Modifier.bringIntoViewRequester(chosen) else Modifier
                Tab(selected = selected == i, onClick = { onSelect(i) }, modifier = Modifier.width(widths[i]).then(here)) {
                    Row(
                        Modifier.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(word, style = face, maxLines = 1, softWrap = false)
                        if (i == marked && mark != null) {
                            Spacer(Modifier.width(6.dp))
                            mark()
                        }
                    }
                }
            }
        }
    }
}
