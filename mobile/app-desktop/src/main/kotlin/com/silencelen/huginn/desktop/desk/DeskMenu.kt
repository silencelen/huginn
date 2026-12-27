package com.silencelen.huginn.desktop.desk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.ui.common.Space
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.awt.GraphicsConfiguration
import java.awt.Rectangle
import java.awt.Window
import javax.swing.JWindow

const val DESK_MENU_TAG = "desk.menu"

/** How wide the menu is, how high one of its rows, and what is over the first and under the last, in dp. */
internal const val DESK_MENU_WIDE = 240
internal const val DESK_MENU_ROW = 28
internal const val DESK_MENU_EDGE = 5

/** The rows of the buddy's menu on the desktop, in the look the menus in huginn's window have. */
@Composable
internal fun DeskMenuRows(rows: List<Pair<String, () -> Unit>>, onPick: (() -> Unit) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(scheme.surfaceContainerHigh).border(1.dp, scheme.outline).padding(vertical = DESK_MENU_EDGE.dp).testTag(DESK_MENU_TAG)) {
        for ((words, press) in rows) {
            val pointer = remember { MutableInteractionSource() }
            val on by pointer.collectIsHoveredAsState()
            Box(
                Modifier.fillMaxWidth().height(DESK_MENU_ROW.dp).padding(horizontal = Space.tight).clip(RoundedCornerShape(4.dp))
                    .background(if (on) scheme.surfaceContainerHighest else Color.Transparent)
                    .hoverable(pointer).clickable(pointer, indication = null) { onPick(press) }.padding(horizontal = Space.wide),
                contentAlignment = Alignment.CenterStart,
            ) { Text(words, style = MaterialTheme.typography.labelMedium, color = scheme.onSurface, maxLines = 1) }
        }
    }
}

/** Where a menu of this size goes for the buddy that stands at [at]: over its head, or under its feet where there is no room for that, and all of it on the screen. */
internal fun menuAt(at: BuddySpot, wide: Int, tall: Int, screen: Rectangle): Rectangle {
    val x = at.x.toInt().coerceAtMost(screen.x + screen.width - wide).coerceAtLeast(screen.x)
    val above = (at.y - DeskWalk.TALL).toInt() - tall
    return Rectangle(x, if (above >= screen.y) above else at.y.toInt().coerceAtMost(screen.y + screen.height - tall), wide, tall)
}

/**
 * The buddy's menu on the desktop, in a window of its own that takes the keyboard from nobody. That is why nothing
 * tells it that somebody has pressed elsewhere: it goes when the pointer has left it, or has not come to it. For the UI
 * thread.
 */
internal class DeskMenu(rows: List<Pair<String, () -> Unit>>, at: BuddySpot, where: GraphicsConfiguration, type: Window.Type, onPick: (() -> Unit) -> Unit) {
    private val window = JWindow(null, where).apply {
        this.type = type
        focusableWindowState = false
        isAutoRequestFocus = false
        val box = menuAt(at, DESK_MENU_WIDE, rows.size * DESK_MENU_ROW + 2 * DESK_MENU_EDGE, where.bounds)
        contentPane.add(ComposePanel().apply {
            preferredSize = Dimension(box.width, box.height)
            setContent { HuginnTheme(darkTheme = true) { DeskMenuRows(rows, onPick) } }
        })
        bounds = box
        stayOnTop()
        isVisible = true
    }

    /** Returns when it has been left alone for long enough. */
    suspend fun left(hand: () -> BuddySpot?) {
        var been = false
        var waits = 0
        while (waits < if (been) GONE_LOOKS else COMES_LOOKS) {
            delay(LOOK_MS)
            val on = hand()?.let { window.bounds.apply { grow(AROUND, AROUND) }.contains(it.x.toInt(), it.y.toInt()) } == true
            been = been || on
            waits = if (on) 0 else waits + 1
        }
    }

    fun close() = window.dispose()

    private companion object {
        const val LOOK_MS = 150L
        const val GONE_LOOKS = 5
        const val COMES_LOOKS = 25
        const val AROUND = 16
    }
}
