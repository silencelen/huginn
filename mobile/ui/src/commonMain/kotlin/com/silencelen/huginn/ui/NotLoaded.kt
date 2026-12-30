package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.system.EmptyState
import com.silencelen.huginn.ui.system.LocalRowMetrics
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.system.TextButton

/**
 * In a list's place while no server has said that it is empty: that it is still on its way, or what kept it and what one can do about it. [list] is
 * the list's name in the middle of a sentence ("sessions"). What went wrong scrolls where it has no room, as with the largest text on a narrow
 * phone, so nothing around it may scroll as well.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListNotLoaded(
    list: String,
    standing: ListStanding,
    modifier: Modifier = Modifier,
    /** The server is being asked again just now. */
    trying: Boolean = false,
    onTryAgain: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val m = LocalRowMetrics.current
    val trouble = standing.trouble
    if (trouble == null) {
        Row(
            modifier.fillMaxWidth().padding(horizontal = m.inset, vertical = Scale.s24).testTag("list.loading"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Scale.s8),
        ) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Loading $list…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    var why by rememberSaveable(standing.cause) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("list.not-loaded")) {
        EmptyState("The $list could not be loaded", trouble)
        FlowRow(Modifier.padding(horizontal = m.inset), horizontalArrangement = Arrangement.spacedBy(Scale.s16)) {
            if (standing.inSettings) TextButton(onClick = onOpenSettings, contentPadding = PaddingValues(0.dp)) { Text("Open Settings") }
            else if (!standing.refused) {
                TextButton(onClick = onTryAgain, enabled = !trying, contentPadding = PaddingValues(0.dp)) { Text(if (trying) "Trying…" else "Try again") }
            }
            if (standing.cause != null) {
                TextButton(onClick = { why = !why }, contentPadding = PaddingValues(0.dp)) { Text(if (why) "Hide what went wrong" else "What went wrong") }
            }
        }
        if (why) standing.cause?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = m.inset).testTag("list.cause"),
            )
        }
    }
}
