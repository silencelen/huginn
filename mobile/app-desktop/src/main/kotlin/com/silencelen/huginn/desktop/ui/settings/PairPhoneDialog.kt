package com.silencelen.huginn.desktop.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.core.CoreClient
import com.silencelen.huginn.desktop.pair.PairPhoneFlow
import com.silencelen.huginn.ui.pair.QrPlate
import com.silencelen.huginn.ui.settings.SettingsActionRow
import com.silencelen.huginn.ui.settings.SettingsRowStyle
import kotlinx.coroutines.delay
import java.nio.file.Path

/**
 * Settings → Host → "Pair a phone": the row, drawn only through huginn core
 * (the catalog's `host.pair-phone` is gated on the same fact).
 */
@Composable
internal fun ColumnScope.PairPhoneRow(store: AppStore, mark: String?) {
    val via = store.viaCore ?: return
    var open by remember { mutableStateOf(false) }
    SettingsActionRow(
        id = "host.pair-phone",
        title = "Pair a phone",
        actionLabel = "Pair a phone",
        onAction = { open = true },
        summary = "Shows a one-time QR code for the Huginn app on a phone: it connects the phone to this " +
            "huginn. Each code lasts ten minutes and pairs one phone.",
        highlighted = SettingsRowStyle.isHighlighted("host.pair-phone", mark),
        modifier = revealMark("host.pair-phone"),
    )
    if (open) PairPhoneDialog(via.socket, onClose = { open = false })
}

/** The finish card's button (setup's last screen): the same dialog. */
@Composable
internal fun PairPhoneButton(store: AppStore) {
    val via = store.viaCore ?: return
    var open by remember { mutableStateOf(false) }
    Button(onClick = { open = true }, modifier = Modifier.padding(top = 12.dp)) { Text("Pair a phone") }
    if (open) PairPhoneDialog(via.socket, onClose = { open = false })
}

/**
 * The QR, the grouped code, the hosts, the fingerprint's short form and the
 * countdown, minted on open. Closing does not revoke the code (appd keeps no
 * way to); it dies on its own at the end of its ten minutes.
 */
@Composable
internal fun PairPhoneDialog(socket: Path, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val flow = remember(socket) {
        val core = CoreClient(socket)
        PairPhoneFlow(scope) { core.pairPhone() }
    }
    var second by remember { mutableStateOf(0L) }
    LaunchedEffect(flow) {
        flow.newCode()
        while (true) {
            delay(1_000)
            flow.tick()
            second++
        }
    }
    val state by flow.state.collectAsState()
    DisableSelection {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text("Pair a phone") },
            text = {
                Column(Modifier.testTag("pair-phone"), horizontalAlignment = Alignment.CenterHorizontally) {
                    when (val s = state) {
                        PairPhoneFlow.State.Idle, PairPhoneFlow.State.Minting -> Text("Making a code…")
                        is PairPhoneFlow.State.Showing -> {
                            Text(
                                "In the Huginn app on the phone, scan this code.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            QrPlate(s.qr, Modifier.padding(top = 12.dp))
                            Text(
                                s.groupedCode,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                            if (s.hosts.isNotEmpty()) {
                                Text(
                                    s.hosts.joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                            Text(
                                "Server ${s.fpShort}",
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                            // `second` is read so this line is redrawn each tick.
                            Text(
                                remember(s, second) { flow.countdown().orEmpty() },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        PairPhoneFlow.State.Expired -> Text("This code expired")
                        is PairPhoneFlow.State.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
            dismissButton = {
                TextButton(onClick = { flow.newCode() }, enabled = state != PairPhoneFlow.State.Minting) { Text("New code") }
            },
        )
    }
}
