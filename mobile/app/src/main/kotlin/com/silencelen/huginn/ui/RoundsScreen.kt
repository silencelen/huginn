package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.silencelen.huginn.data.Round

/**
 * The Rounds tab: what this host does on a schedule, and what it last found.
 *
 * Its own destination rather than a band above the chat list. A Round is not a
 * conversation — it has a cadence, a goal and a verdict — and sharing a screen
 * made each of them read as the other's preamble.
 *
 * No header of its own: the tab is already called Rounds, and repeating the word
 * at the top of the screen it opened is the same fact twice.
 */
@Composable
fun RoundsScreen(
    rounds: List<Round>,
    nowMs: Long,
    standing: ListStanding,
    loading: Boolean,
    onTryAgain: () -> Unit,
    onOpenRound: (Round) -> Unit,
    onRunRound: (Round) -> Unit,
    onSetRoundEnabled: (Round, Boolean) -> Unit,
    onEditRound: (Round) -> Unit,
    /** "I have read this and dealt with it." Null hides the control. */
    onAcknowledgeRound: ((Round, Boolean) -> Unit)? = null,
    onOpenSettings: () -> Unit,
    onNewRound: () -> Unit,
    onStartPolling: () -> Unit = {},
    onStopPolling: () -> Unit = {},
) {
    // Tied to the screen, not to the app: nothing polls Rounds while you are
    // reading a chat, and the list is live while you are looking at it. Nor does
    // anything once you have left the app on this page: its process may go on.
    LifecycleStartEffect(Unit) {
        onStartPolling()
        onStopOrDispose { onStopPolling() }
    }

    Box(Modifier.fillMaxSize()) {
        if (rounds.isEmpty()) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                if (!standing.loaded) {
                    ListNotLoaded("rounds", standing, Modifier.padding(bottom = LIST_FAB_CLEARANCE), trying = loading, onTryAgain = onTryAgain, onOpenSettings = onOpenSettings)
                } else {
                    EmptyState(
                        "No rounds yet",
                        "A round is work Huginn does at set times and then reports on: a weekly look at the alerts, a nightly " +
                        "check. Each run stays here to read.",
                    )
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 6.dp, bottom = LIST_FAB_CLEARANCE),
            ) {
                item(key = "rounds") {
                    RoundsSection(
                        rounds = rounds,
                        nowMs = nowMs,
                        header = null,
                        onOpenRound = onOpenRound,
                        onRunNow = onRunRound,
                        onSetEnabled = onSetRoundEnabled,
                        onEdit = onEditRound,
                        onAcknowledge = onAcknowledgeRound,
                    )
                }
            }
        }

        // The whole point of this release: until now a Round could only be made
        // with curl, so the feature was real and unreachable.
        ExtendedFloatingActionButton(
            onClick = onNewRound,
            // The token, not a copy of the number the clearance is derived
            // from — see [LIST_FAB_CLEARANCE].
            modifier = Modifier.align(Alignment.BottomEnd).padding(FAB_INSET),
            icon = { Icon(Icons.Filled.Add, contentDescription = "New round") },
            text = { Text("New round") },
        )
    }
}
