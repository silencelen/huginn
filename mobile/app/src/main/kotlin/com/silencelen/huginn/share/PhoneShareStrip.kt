package com.silencelen.huginn.share

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.silencelen.huginn.data.Shares
import com.silencelen.huginn.ui.ShareConsentCard
import com.silencelen.huginn.ui.SharingBanner

/**
 * The screen-share strip above every screen of the app: a banner with Stop for
 * each accepted or live share (any client's), a consent card for each offer,
 * and the line of a press that did not go through. While the app is on screen
 * it keeps the share digest coming ([ShareRuntime.hold]).
 *
 * The card's Accept opens Android's own dialog and nothing else; its buttons are
 * held while this phone's Accept is on its way.
 */
@Composable
fun WithShareStrip(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val shares = ShareRuntime.get(context)
    LifecycleStartEffect(Unit) {
        ShareRuntime.hold(context)
        onStopOrDispose { ShareRuntime.release() }
    }
    val offers by shares.offers.collectAsState()
    val banners by shares.banners.collectAsState()
    val notes by shares.notes.collectAsState()
    val accepting by shares.accepting.collectAsState()
    val shown = offers.isNotEmpty() || banners.isNotEmpty() || notes.isNotEmpty()
    Column(Modifier.fillMaxSize()) {
        if (shown) {
            Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)) {
                val me = shares.me()
                for (s in banners) SharingBanner(Shares.bannerLine(s, me), onStop = { shares.stop(s.id) })
                for (s in offers) {
                    val note = notes[s.id]
                    val blocked = note == PhoneShares.NOTIFICATIONS
                    ShareConsentCard(
                        share = s,
                        refusal = null,
                        note = note.takeUnless { blocked },
                        onAccept = { shares.accept(s.id) },
                        onDecline = { shares.decline(s.id) },
                        // The notifications line, with the settings page that can turn them on.
                        extra = if (blocked) ({ NotificationsLine(onOpen = { shares.openNotificationSettings() }) }) else null,
                        pending = s.id in accepting,
                    )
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
                        if (line == PhoneShares.NOTIFICATIONS) {
                            TextButton(onClick = { shares.openNotificationSettings() }) { Text("Open settings", maxLines = 1, softWrap = false) }
                        }
                        TextButton(onClick = { shares.dismissNote(key) }) { Text("Dismiss", maxLines = 1, softWrap = false) }
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().then(if (shown) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
            content()
        }
    }
}

/** A card's line [PhoneShares.NOTIFICATIONS] with "Open settings": the app's notification settings, or the share channel's. */
@Composable
private fun NotificationsLine(onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            PhoneShares.NOTIFICATIONS,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onOpen) { Text("Open settings", maxLines = 1, softWrap = false) }
    }
}
