package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.silencelen.huginn.ui.system.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.Shares
import com.silencelen.huginn.ui.system.Scale

/**
 * A session asks to see the screen: the person's consent, on every client
 * that can capture, until one Accept wins (docs/design/screen-share.md).
 *
 * ⚠ THE REASON IS THE SESSION'S WORDS, drawn as a labelled line of plain text
 * ([Shares.reasonLine]): never markdown, never inside quote marks of ours,
 * never huginn's own sentence, so nothing in it can pose as the card.
 *
 * [refusal] is why THIS machine cannot share (a Wayland desktop): the card says
 * so and Accept cannot be pressed; the share stays offered for a client that
 * can. [note] is the outcome of a press that did not go through (taken, ended).
 * [extra] is the shell's own row under the reason (the desktop's screen picker).
 * [pending]: this client's Accept is on its way; both buttons are held until
 * its answer (a press made meanwhile is still honoured by the shell).
 *
 * The session's words are drawn CLIPPED to their own lines (maxLines plus a
 * clip): marks stacked on a letter never paint over the rest of the card.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareConsentCard(
    share: Share,
    refusal: String?,
    note: String?,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
    extra: (@Composable () -> Unit)? = null,
    pending: Boolean = false,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp).testTag(SHARE_CARD_TAG),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                Shares.cardTitle(share.session),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clipToBounds(),
            )
            Text(
                Shares.reasonLine(share.reason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp).clipToBounds(),
            )
            Text(
                if (share.kind == "screenshot") "One screenshot of your screen." else "A live view of your screen, until you stop it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            extra?.invoke()
            for (line in listOfNotNull(refusal?.let { "This computer cannot share: $it." }, note)) {
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Scale.s4, Alignment.End),
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            ) {
                TextButton(onClick = onDecline, enabled = !pending, modifier = Modifier.testTag("$SHARE_CARD_TAG.decline")) {
                    Text("Decline", maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = onAccept,
                    enabled = refusal == null && !pending,
                    modifier = Modifier.testTag("$SHARE_CARD_TAG.accept"),
                ) {
                    Text("Accept", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/**
 * The sharing banner: on every screen of the app for as long as a share is
 * accepted or live, with Stop. A Stop is the person's, from any client: the
 * share ends and no frame the session was not handed yet is handed over.
 */
@Composable
fun SharingBanner(line: String, onStop: () -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.fillMaxWidth().testTag(SHARE_BANNER_TAG),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (compact) 1.dp else 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                line,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).clipToBounds(),
            )
            // compact (the desktop share bar): a 32 dp Stop, not the 48 dp touch target.
            TextButton(
                onClick = onStop,
                modifier = (if (compact) Modifier.height(COMPACT_STOP_DP.dp) else Modifier).testTag("$SHARE_BANNER_TAG.stop"),
                contentPadding = if (compact) PaddingValues(horizontal = 12.dp, vertical = 0.dp) else ButtonDefaults.TextButtonContentPadding,
            ) {
                Text("Stop", maxLines = 1, softWrap = false)
            }
        }
    }
}

const val SHARE_CARD_TAG: String = "share.card"

const val SHARE_BANNER_TAG: String = "share.banner"

/** The compact banner's Stop height, in dp. */
const val COMPACT_STOP_DP: Int = 32
