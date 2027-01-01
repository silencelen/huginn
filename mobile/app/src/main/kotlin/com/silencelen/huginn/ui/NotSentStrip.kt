package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.NotSentWords

/**
 * Words that no box has any more ([NotSentWords]), under the title of whatever is open, until somebody has read them. In the page and not over it: what stands at
 * the foot for that long covers the message box, and the keyboard covers it.
 */
@Composable
internal fun NotSentStrip(one: NotSentWords.One, onCopy: () -> Unit, onDismiss: () -> Unit) {
    val window = LocalConfiguration.current
    // Held sideways there is hardly any height, and with the keyboard up even less.
    val low = window.screenHeightDp < LOW_WINDOW_DP
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth()) {
        val words: @Composable (Modifier) -> Unit = {
            Text(
                one.line, it.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium, maxLines = if (low) 2 else 6, overflow = TextOverflow.Ellipsis,
            )
        }
        val buttons = @Composable {
            TextButton(onClick = onCopy) { Text("Copy", maxLines = 1, softWrap = false) }
            TextButton(onClick = onDismiss) { Text("Dismiss", maxLines = 1, softWrap = false) }
        }
        val edges = Modifier.fillMaxWidth().windowInsetsPadding(sideNavInsets())
        if (low || window.screenWidthDp >= 600) Row(edges.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            words(Modifier.weight(1f).padding(vertical = 8.dp)); buttons()
        } else Column(edges.padding(start = 16.dp, end = 4.dp, top = 10.dp)) {
            words(Modifier.padding(end = 12.dp)); Row(Modifier.align(Alignment.End)) { buttons() }
        }
    }
}
