package com.silencelen.huginn.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import com.silencelen.huginn.data.TranscriptEvent

/**
 * What somebody has opened in one conversation by hand: outputs, thoughts, notes. Held above its list and its tabs, so it stays as they left
 * it while they scroll away, look at another tab and come back, and while the page is read anew.
 *
 * By what a row is ([openMark]) and not by its number: a chat's page is numbered from its own first row, so once the conversation is longer
 * than a page every new row gives all of them other numbers, and another command's output would lie open.
 */
@Stable
class OpenedRows {
    private val open = mutableStateMapOf<String, Unit>()
    fun isOpen(row: String): Boolean = row in open
    fun set(row: String, value: Boolean) { if (value) open[row] = Unit else open.remove(row) }
}

/** The opened rows of the conversation on screen; null where nobody holds them, and each row then keeps its own. */
val LocalOpenedRows = staticCompositionLocalOf<OpenedRows?> { null }

internal fun TranscriptEvent.openMark(): String =
    "$kind $ts ${name.orEmpty()} ${(text ?: input ?: result.takeIf { kind == "tool_result" }).hashCode()}" + if (twin > 0) " $twin" else ""

/** Whether [row] is open, which is closed until somebody opens it. */
@Composable
internal fun rememberOpened(row: String): MutableState<Boolean> {
    val held = LocalOpenedRows.current ?: return rememberSaveable(row) { mutableStateOf(false) }
    return remember(held, row) {
        object : MutableState<Boolean> {
            override var value: Boolean
                get() = held.isOpen(row)
                set(now) = held.set(row, now)
            override fun component1() = value
            override fun component2(): (Boolean) -> Unit = { value = it }
        }
    }
}
