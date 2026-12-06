package com.silencelen.huginn.desktop.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.WorkSummary
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.ui.work.PulseDot
import com.silencelen.huginn.ui.work.SettledDot
import kotlinx.coroutines.delay

/** The bar's ONE line, in dp. Fixed so nothing about its text can change the layout. */
val STATUS_BAR_HEIGHT: Dp = 30.dp

const val STATUS_BAR_TAG = "status-bar"

/**
 * The status bar: a dot and one sentence, in a slot of fixed height.
 *
 * Not a control: no click target, no detail, no hover mark. The session's
 * subsessions are in the strip of pills, and this bar must not repeat them.
 *
 * @param sentence null reserves the line and draws nothing in it, so the bar
 *   appearing and going away never pushes the conversation.
 */
@Composable
fun StatusBar(sentence: String?, live: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().height(STATUS_BAR_HEIGHT).testTag(STATUS_BAR_TAG),
    ) {
        if (sentence != null) {
            Column(Modifier.fillMaxWidth()) {
                HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
                Row(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Start,
                ) {
                    Spacer(Modifier.width(14.dp))
                    if (live) PulseDot(MaterialTheme.colorScheme.primary) else SettledDot()
                    Spacer(Modifier.width(9.dp))
                    Text(
                        sentence,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 14.dp),
                    )
                }
            }
        }
    }
}

/**
 * The status bar above the composer, with the state that decides when it shows.
 *
 * Drawn only on the Conversation tab, and not only because that is where the
 * phone puts it: this bar sits OUTSIDE the box the Screen tab measures itself
 * from, so on that tab its appearing and disappearing would change the measured
 * row count and walk the real tmux window through two shapes every turn.
 *
 * On the Conversation tab its line is ALWAYS reserved, shown or not, so nothing
 * about it moves the conversation.
 *
 * @param working the session's hook state, not a guess from the screen.
 * @param draw false emits NOTHING but keeps every piece of state alive. Being
 *   composed out instead would reset how long ago work was last seen, so glancing
 *   at the pane mid-run and coming back would lose the bar.
 */
@Composable
fun WorkPanel(
    page: TranscriptPage?,
    screen: Screen?,
    working: Boolean,
    name: String,
    draw: Boolean = true,
    now: () -> Long = System::currentTimeMillis,
) {
    val bgWork = page?.tasks?.isNotEmpty() == true || (page?.bgAgents ?: 0) > 0

    // WHEN WORK WAS LAST SEEN, which is what the bar lingers from. An agent's
    // conclusion becomes readable at almost exactly the moment the fan-out settles
    // — a bar keyed strictly on "is it working" vanishes on that same frame.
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

    if (!draw) return
    val visible = WorkSummary.visible(working, bgWork, lastWorkAt, clock)
    val live = working || bgWork
    val sentence = if (visible) {
        WorkSummary.sentence(
            spinner = if (working) screen?.spinner else null,
            working = working,
            tasks = page?.tasks ?: emptyList(),
            bgAgents = page?.bgAgents ?: 0,
            live = live,
        )
    } else {
        null
    }
    StatusBar(sentence, live)
}

/** Coarse: the only question it answers is whether three minutes have passed. */
private const val LINGER_TICK_MS = 10_000L
