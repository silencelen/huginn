package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt

/**
 * THE CARDS PINNED ABOVE A COMPOSER (a background agent's requests, the question
 * card, the side question) STACKED INSIDE THE ROOM THE HOST LEAVES THEM, each
 * able to scroll to its own buttons.
 *
 * ⚠ A COLUMN IS NOT ENOUGH (2026-12-04). The phone's card slot was a plain
 * Column: it handed its first card all of the room and each card after it what
 * was left. A background agent's request for a long command had no height cap of
 * its own, so it was cut at the room's bottom edge with Allow and Deny under it,
 * and no drag reached them: only the command's own fold could move. A second
 * request, or the question card under it, got no room at all.
 *
 * Here EVERY card is measured with the WHOLE room as its height limit, so a card
 * that caps itself at the height it is handed ([AgentRequestCard], the question
 * card through its host's `BoxWithConstraints`) scrolls inside the room, and the
 * stack scrolls when the cards together are taller than it. A drag goes to the
 * innermost thing that can still move (a command's fold, then its card, then the
 * stack: Compose's nested scrolling), so an ordinary drag anywhere reaches every
 * button, and a lone card that fits draws exactly as before.
 *
 * [share] is the part of the height handed in that the stack may take: the
 * phone's `ComposerStack` has already measured the composer and hands over the
 * card room whole (1); the desktop's column hands over everything still left
 * above its composer, and the cards take 0.7 of it. An unbounded host caps
 * nothing and nothing scrolls.
 */
@Composable
fun PinnedCards(modifier: Modifier = Modifier, share: Float = 1f, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier) {
        val bounded = constraints.hasBoundedHeight
        // In px, once: the viewport and every card's limit are the same number.
        val room = if (bounded) (constraints.maxHeight * share).roundToInt() else Constraints.Infinity
        val scroll = rememberScrollState()                   // unconditional: Compose call-site rule
        val viewport = if (!bounded) Modifier
        else Modifier.heightIn(max = with(LocalDensity.current) { room.toDp() }).verticalScroll(scroll)
        Layout({ CompositionLocalProvider(LocalCardScroll provides scroll.takeIf { bounded }, content) }, viewport) { cards, outer ->
            val each = outer.copy(minHeight = 0, maxHeight = room)
            val placed = cards.map { it.measure(each) }
            val width = (placed.maxOfOrNull { it.width } ?: 0).coerceIn(outer.minWidth, outer.maxWidth)
            layout(width, placed.sumOf { it.height }) {
                var y = 0
                for (p in placed) {
                    p.placeRelative(0, y)
                    y += p.height
                }
            }
        }
    }
}
