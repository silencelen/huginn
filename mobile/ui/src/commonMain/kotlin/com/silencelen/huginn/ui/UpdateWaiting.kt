package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.SessionRuntime

/**
 * The one quiet line a session's Overview tab shows when its Claude Code runs
 * what a launch would not load now (`runtime.stale`). The sessions list says
 * nothing about it: the daemon restarts such a session by itself at a safe
 * point, soon after it goes idle, and Claude Code updates so often that a mark
 * on every row was noise.
 *
 * The line promises an automatic update only when the daemon says it will
 * happen (`runtime.auto`); with cycling off, a terminal attached or the daemon
 * given up it says the update waits for "Restart now", and from a daemon older
 * than the field it makes no promise.
 *
 * Absent is not stale: a daemon that sends no runtime cell gets no line, and a
 * session the daemon is already cycling gets none either (the restart is the
 * answer). A failed or impossible restart is not this line's to say; those keep
 * their own words where they were.
 */
object UpdateWaiting {
    const val LINE: String = "An update is waiting. It is applied on its own when this session is idle."

    /** The daemon says it will not restart this session by itself (cycling off, a terminal attached, given up). */
    const val LINE_MANUAL: String = "An update is waiting. It is applied when you press Restart now."

    /** A daemon older than the `auto` field: no promise either way. */
    const val LINE_UNSURE: String = "An update is waiting. Restart now applies it."
    const val BUTTON: String = "Restart now"

    /** The line to show for [runtime], or null when there is nothing to say. */
    fun line(runtime: SessionRuntime?): String? = when {
        runtime == null || !runtime.stale || runtime.restarting -> null
        // The automatic update is promised only when the daemon says it will happen.
        runtime.auto == true -> LINE
        runtime.auto == false -> LINE_MANUAL
        else -> LINE_UNSURE
    }
}

/** [UpdateWaiting.line] with its button; draws nothing when there is no line. */
@Composable
fun UpdateWaitingLine(
    runtime: SessionRuntime?,
    onRestartNow: () -> Unit,
    modifier: Modifier = Modifier,
    /** What came of the last "Restart now" (queued, held, already under way), shown under the line. */
    outcome: String? = null,
) {
    val line = UpdateWaiting.line(runtime) ?: return
    Column(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            line,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRestartNow) { Text(UpdateWaiting.BUTTON) }
    }
    if (outcome != null) {
        Text(
            outcome,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    }
}
