package com.silencelen.huginn.desktop.ui.common

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A list that the keyboard walks through: the arrows go from row to row, Page Up and Page Down by what is in sight, Home and End to its
 * ends. To Tab all of it is ONE stop, at the row where somebody was last, or the one that is open: past two hundred sessions with Tab
 * alone nobody gets to the conversation.
 *
 * Its rows are the first items of the lazy list, in this order and with these keys.
 */
class ListWalk internal constructor(private val rows: LazyListState, private val scope: CoroutineScope) {
    internal var order: List<Any> = emptyList()
    internal var active: Any? = null
    private val all = HashMap<Any, FocusRequester>()
    private var last: Any? = null

    /** The row with the keyboard, and where it stood: should it go, its neighbour takes over. */
    private var here: Any? = null
    private var index = 0

    /** The row that has the keyboard now. While another one is being made it is still this, and without it no key would arrive. */
    private var has: Any? = null
    private var going: Job? = null

    /** Where Tab stops. Only what is in sight can be stopped at. */
    private fun stop(): Any? {
        val seen = rows.layoutInfo.visibleItemsInfo.filter { it.index < order.size }.map { it.key }
        return listOf(here, last, active).firstOrNull { it != null && it in seen } ?: seen.firstOrNull() ?: order.firstOrNull()
    }

    /** Somebody pressed this row. */
    fun pressed(key: Any) { last = key }

    /** What makes a row one of these. It belongs before the row's `clickable`. */
    fun row(key: Any): Modifier = Modifier.focusRequester(all.getOrPut(key) { FocusRequester() })
        .onFocusChanged {
            // Its menu's button is a part of it: from there, too, the arrows go to the next row.
            if (it.hasFocus) { has = key; here = key; last = key; index = order.indexOf(key) }
            else { if (has == key) has = null; if (here == key && key in order) here = null }
        }
        .focusProperties { canFocus = has == key || stop() == key }

    internal fun hears(e: KeyEvent): Boolean {
        val at = order.indexOf(here ?: return false).takeIf { it >= 0 } ?: return false
        if (e.isAltPressed || e.isCtrlPressed || e.isMetaPressed || e.isShiftPressed) return false
        val page = (rows.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
        val to = when (e.key) {
            Key.DirectionDown -> at + 1
            Key.DirectionUp -> at - 1
            Key.PageDown -> at + page
            Key.PageUp -> at - page
            Key.MoveHome -> 0
            Key.MoveEnd -> order.lastIndex
            else -> return false
        }
        if (e.type == KeyEventType.KeyDown) go(to.coerceIn(order.indices))
        return true
    }

    private fun go(to: Int, another: Boolean = false) {
        val key = order.getOrNull(to) ?: return
        // At once: a key that is held down comes again before the row is there.
        here = key; last = key; index = to
        going?.cancel()
        going = scope.launch {
            // The list is another one, and is not laid out yet: what is in sight is still the old one, and so is where Tab stops.
            if (another) withFrameNanos { }
            val place = rows.layoutInfo.visibleItemsInfo.firstOrNull { it.index == to }
            // One that is cut off at an edge brings itself into sight. One that is not there has to be made first.
            if (place == null) { rows.scrollToItem(to); withFrameNanos { } }
            runCatching { all[key]?.requestFocus() }
        }
    }

    /** The list is another one now. */
    internal fun changed() {
        all.keys.retainAll(order.toSet())
        val was = here ?: return
        if (was in order) return
        if (order.isEmpty()) here = null else go(index.coerceIn(order.indices), another = true)
    }
}

@Composable
fun rememberListWalk(rows: LazyListState, order: List<Any>, active: Any?): ListWalk {
    val scope = rememberCoroutineScope()
    val walk = remember(rows) { ListWalk(rows, scope) }
    walk.order = order
    walk.active = active
    LaunchedEffect(walk, order) { walk.changed() }
    return walk
}

/** It belongs on the lazy list itself. Before the list hears of a key, for that one scrolls by Page Up and leaves the keyboard behind. */
fun Modifier.walks(walk: ListWalk): Modifier = onPreviewKeyEvent(walk::hears)
