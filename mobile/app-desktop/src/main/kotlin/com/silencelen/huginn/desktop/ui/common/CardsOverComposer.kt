package com.silencelen.huginn.desktop.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable

/**
 * THE CARDS ABOVE A COMPOSER, AND THE COMPOSER, MEASURED COMPOSER FIRST (2026-12-05).
 *
 * Both were plain children of the view's column, and a column measures its
 * children in order: the cards took up to 0.7 of the height left under the tab
 * body, the composer was handed what they left, and [ComposerFrame] caps its
 * field at 0.4 of the height it is handed. So with a card showing, the cap fell
 * to about 0.12 of the pane, a line and a little at a 720 dp window, and a draft
 * that went past it kept the box the same size and could only be read with the
 * arrow keys.
 *
 * Here [composer] is measured FIRST, with the very height it is handed when no
 * card shows, so it grows the same with cards as without them, up to the same
 * cap. [cards] are then handed what is left under it: the desktop's stack takes
 * 0.7 of that and scrolls inside it (see [com.silencelen.huginn.ui.PinnedCards]),
 * so every card's buttons stay reachable. Drawn top to bottom: the cards, then
 * the composer. With no card showing the cards' slot measures 0 tall and this
 * is the old column exactly.
 *
 * Each slot may emit several children; they stack as a column stacks them, each
 * handed what is still left, from 0.
 */
@Composable
fun CardsOverComposer(
    cards: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    composer: @Composable () -> Unit,
) {
    Layout(contents = listOf(cards, composer), modifier = modifier) { (above, below), constraints ->
        val bounded = constraints.hasBoundedHeight
        var left = constraints.maxHeight
        fun stack(children: List<Measurable>): List<Placeable> = children.map { child ->
            child.measure(constraints.copy(minHeight = 0, maxHeight = left)).also {
                if (bounded) left = (left - it.height).coerceAtLeast(0)
            }
        }
        val composerPlaced = stack(below)          // first: the height no card can take from it
        val cardsPlaced = stack(above)
        val drawn = cardsPlaced + composerPlaced
        val width = (drawn.maxOfOrNull { it.width } ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = drawn.sumOf { it.height }.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var y = 0
            for (p in drawn) {
                p.placeRelative(0, y)
                y += p.height
            }
        }
    }
}
