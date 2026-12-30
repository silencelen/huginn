package com.silencelen.huginn.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.SideDismiss
import com.silencelen.huginn.data.SideQuestion
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.silencelen.huginn.ui.system.focusMark

const val SIDE_CARD_TAG: String = "side-question"

/**
 * A side question (`/btw`) open on the session's pane, at the bottom of the
 * Conversation tab: the label, the question, the answer as far as the terminal
 * shows it, and Dismiss. Claude Code draws it in an overlay only, never in the
 * transcript, so this card lives exactly as long as appd reads that overlay on
 * the pane ([side] non-null) and keeps nothing after it closes.
 *
 * Dismiss calls [onDismiss] with the card's id; appd sends Esc only when a read
 * of the pane right before the send still shows that overlay ([SideCard]).
 * Nothing is drawn for a null [side], which is all an older appd sends.
 *
 * @param key the session, so one session's dismissal never hides another's card
 */
@Composable
fun SideQuestionCard(
    side: SideQuestion?,
    onDismiss: suspend (String) -> SideDismiss,
    onOpenScreen: () -> Unit,
    modifier: Modifier = Modifier,
    key: String = "",
) {
    var dismissedId by remember(key) { mutableStateOf<String?>(null) }
    var busyId by remember(key) { mutableStateOf<String?>(null) }
    var note by remember(key) { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(key, side?.id) { dismissedId = SideCard.keepHidden(dismissedId, side) }
    val shown = SideCard.shown(side, dismissedId) ?: return
    val scope = rememberCoroutineScope()
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(8.dp),
        modifier = modifier.fillMaxWidth().testTag(SIDE_CARD_TAG),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    SideCard.LABEL,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = busyId != shown.id,
                    modifier = Modifier.testTag("$SIDE_CARD_TAG.dismiss"),
                    onClick = {
                        val id = shown.id
                        busyId = id
                        scope.launch {
                            try {
                                val r = onDismiss(id)
                                if (SideCard.hides(r)) dismissedId = id
                                note = SideCard.note(r)?.let { id to it }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                note = id to (e.message?.takeIf { it.isNotBlank() } ?: SideCard.FAILED)
                            } finally {
                                if (busyId == id) busyId = null
                            }
                        }
                    },
                ) { Text(SideCard.DISMISS) }
            }
            Column(Modifier.padding(end = 8.dp)) {
                Text(shown.question, style = MaterialTheme.typography.bodyMedium)
                if (shown.answering) {
                    Text(
                        SideCard.ANSWERING,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp).testTag("$SIDE_CARD_TAG.answering"),
                    )
                } else {
                    // A long answer scrolls inside the card, so the composer under it stays put.
                    Box(Modifier.padding(top = 4.dp).heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                        Text(shown.answer, style = LocalMonoStyle.current, modifier = Modifier.testTag("$SIDE_CARD_TAG.answer"))
                    }
                }
                if (shown.cut) {
                    Text(
                        SideCard.REST_ON_SCREEN,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp).focusMark().clickable(role = Role.Button, onClick = onOpenScreen)
                            .testTag("$SIDE_CARD_TAG.screen"),
                    )
                }
                note?.takeIf { it.first == shown.id }?.let { (_, line) ->
                    Text(
                        line,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp).testTag("$SIDE_CARD_TAG.note"),
                    )
                }
            }
        }
    }
}
