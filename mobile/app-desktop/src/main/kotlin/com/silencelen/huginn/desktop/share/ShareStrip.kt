package com.silencelen.huginn.desktop.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.silencelen.huginn.ui.system.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Shares
import com.silencelen.huginn.ui.ShareConsentCard
import com.silencelen.huginn.ui.SharingBanner
import com.silencelen.huginn.ui.theme.huginnFilterChipColors

/**
 * The screen-share strip, at the top of every screen of the app: a banner with
 * Stop for each accepted or live share (any client's), a consent card for each
 * offer, and the line of a press that did not go through.
 */
@Composable
fun ShareStrip(shares: DesktopShares) {
    val offers by shares.offers.collectAsState()
    val banners by shares.banners.collectAsState()
    val notes by shares.notes.collectAsState()
    val accepting by shares.accepting.collectAsState()
    if (offers.isEmpty() && banners.isEmpty() && notes.isEmpty()) return
    val me = shares.me()
    Column(Modifier.fillMaxWidth()) {
        for (s in banners) {
            SharingBanner(Shares.bannerLine(s, me), onStop = { shares.stop(s.id) })
        }
        if (offers.isNotEmpty()) {
            val refusal = shares.refusal
            // One look at the screens per set of cards, not per frame of the
            // composition. Each chip holds its screen's pin as it showed it: an
            // Accept captures that screen or nothing, never one in its place.
            val choices = remember(offers.map { it.id }) { if (refusal == null) shares.screenChoices() else emptyList() }
            for (s in offers) {
                // Null until a chip is picked: Accept then pins the screen the window
                // is on AT THE PRESS (not when the card first showed). The chip shown
                // as picked meanwhile is that screen as of this composition.
                var picked by remember(s.id) { mutableStateOf<ScreenPin?>(null) }
                val shown = picked ?: if (choices.size < 2) null else shares.defaultPin()
                ShareConsentCard(
                    share = s,
                    refusal = refusal,
                    note = notes[s.id],
                    onAccept = { shares.accept(s.id, picked) },
                    onDecline = { shares.decline(s.id) },
                    pending = s.id in accepting,
                    extra = if (choices.size < 2) null else ({
                        Row(
                            Modifier.padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (c in choices) {
                                FilterChip(
                                    selected = shown == c.pin,
                                    onClick = { picked = c.pin },
                                    label = { Text(c.label, maxLines = 1, softWrap = false) },
                                    colors = huginnFilterChipColors(),
                                )
                            }
                        }
                    }),
                )
            }
        }
        for ((key, line) in notes) {
            if (offers.any { it.id == key }) continue
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { shares.dismissNote(key) }) { Text("Dismiss", maxLines = 1, softWrap = false) }
            }
        }
    }
}
