package com.silencelen.huginn.desktop.ui.session

import com.silencelen.huginn.desktop.ui.common.forText
import com.silencelen.huginn.desktop.ui.common.conversationColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.PromptGate
import com.silencelen.huginn.ui.WorkSummary
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.ui.work.PulseDot
import com.silencelen.huginn.ui.work.SettledDot
import kotlinx.coroutines.delay

/**
 * The line's height, in dp: one line of `labelMedium` with its dot, and the hairline
 * over it. Fixed so nothing about its text can change the layout, and it is also the
 * room the conversation keeps below its last row while the line shows (`STATUS_ROOM`, F5d).
 */
val STATUS_BAR_HEIGHT: Dp = 24.dp

const val STATUS_BAR_TAG = "status-bar"

/** The clock the line lingers by: the wall clock, or one a test can move. */
val LocalWorkClock = staticCompositionLocalOf<() -> Long> { System::currentTimeMillis }

/** What the status line says: ONE sentence, and whether its dot is live. */
data class StatusLine(val sentence: String, val live: Boolean)

/**
 * The status line: a dot and one sentence, laid OVER the conversation's bottom edge.
 *
 * ⚠ NOT A SLOT (2026-12-06). It was a line of fixed height reserved in the column
 * between the conversation and the suggestion chips, and while the session was idle
 * that reserved line drew as an empty band above the chips. Now nothing at all is
 * drawn while there is nothing to say, and the conversation keeps the line's height
 * as room at the end of its list only while the line shows (F5d, 12-06: "margin only
 * while it shows"): at the end it never covers the last row (the end is kept as it
 * comes), and higher up it moves no row and rows scroll under it (it is opaque).
 *
 * Not a control: no click target, no detail, no hover mark. The session's
 * subsessions are in the strip of pills, and this line must not repeat them.
 *
 * @param sentence null draws nothing.
 */
@Composable
fun StatusBar(sentence: String?, live: Boolean, modifier: Modifier = Modifier) {
    if (sentence == null) return
    Column(
        modifier.fillMaxWidth()
            .height(STATUS_BAR_HEIGHT.forText)
            .background(MaterialTheme.colorScheme.background)
            .testTag(STATUS_BAR_TAG),
    ) {
        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
        Row(
            Modifier.weight(1f).conversationColumn(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (live) PulseDot(MaterialTheme.colorScheme.primary) else SettledDot()
            Spacer(Modifier.width(9.dp))
            Text(
                sentence,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * What the status line says now, with the state that decides when it says anything:
 * null while there is nothing to say, and then nothing is drawn.
 *
 * Remembered on EVERY tab, drawn only over the conversation (ConversationTab). Being
 * composed out with the tab would reset how long ago work was last seen, so glancing
 * at the pane mid-run and coming back would lose the line. Never drawn on the Screen
 * tab: that tab measures its box into the real tmux window's rows, and the pane
 * already shows its own status lines.
 *
 * @param working the session's hook state, not a guess from the screen.
 */
@Composable
fun rememberStatusLine(
    page: TranscriptPage?,
    screen: Screen?,
    working: Boolean,
    name: String,
    now: () -> Long = LocalWorkClock.current,
): StatusLine? {
    val bgWork = page?.tasks?.isNotEmpty() == true || (page?.bgAgents ?: 0) > 0

    // WHEN WORK WAS LAST SEEN, which is what the line lingers from. An agent's
    // conclusion becomes readable at almost exactly the moment the fan-out settles
    // — a line keyed strictly on "is it working" vanishes on that same frame.
    var lastWorkAt by remember(name) { mutableStateOf<Long?>(null) }
    var clock by remember(name) { mutableStateOf(now()) }

    // One ticker, and it has to TICK rather than fire on an edge: stamping only
    // when `working` flips measures the linger from when the work STARTED. It
    // returns as soon as there is nothing left to expire, so an idle session pays
    // for none of this.
    LaunchedEffect(name, working, bgWork) {
        while (true) {
            if (working || bgWork) lastWorkAt = now()
            clock = now()
            if (!working && !bgWork && !WorkSummary.visible(false, false, lastWorkAt, clock)) {
                return@LaunchedEffect
            }
            delay(LINGER_TICK_MS)
        }
    }

    if (!WorkSummary.visible(working, bgWork, lastWorkAt, clock)) return null
    val asks = screen != null && PromptGate.hasQuestion(screen.prompt, screen.ask, screen.planPending, screen.questions)
    val live = !asks && (working || bgWork)
    val sentence = WorkSummary.sentence(
        asks = asks,
        spinner = if (working) screen?.spinner else null,
        working = working,
        tasks = page?.tasks ?: emptyList(),
        bgAgents = page?.bgAgents ?: 0,
        live = live,
    )
    return StatusLine(sentence, live)
}

/** Coarse: the only question it answers is whether three minutes have passed. */
private const val LINGER_TICK_MS = 10_000L
