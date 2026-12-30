package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.ui.common.Frame
import com.silencelen.huginn.desktop.ui.common.ReadingPane
import com.silencelen.huginn.ui.DevicesSection
import kotlinx.coroutines.launch
import com.silencelen.huginn.ui.system.HouseDialog

/**
 * The machines that have offered themselves to huginn.
 *
 * The rows are [DevicesSection], shared with the phone, so a device does not read
 * as one thing here and another in a pocket. What stays here is the frame: the
 * empty state names the toggle that lives in THIS app's Settings, which is not
 * advice a phone can give.
 */
@Composable
fun DevicesPane(store: AppStore) {
    val devices by store.devices.collectAsState()
    val scope = rememberCoroutineScope()
    // ⚠ ASKS FIRST, as the phone already did. Forget sat directly beside "Ask
    // here" and "Act here" in the shared row and fired immediately — and what it
    // does is easy to misread: the machine comes back with the SAME id under a
    // minute later, because a runner that is still running simply re-enrols. So
    // the button looked like it had done nothing, when what it had actually done
    // was kill whatever that device was running.
    // The target is the MACHINE — every credential the box holds. The audit
    // caught per-row callbacks racing this single-slot dialog, keeping only
    // the last row.
    var forgetTarget by remember { mutableStateOf<com.silencelen.huginn.ui.MachineGroup?>(null) }

    if (devices.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("No other computers yet", style = MaterialTheme.typography.titleMedium)
            Text(
                "Another computer can work for Huginn with its own files and programs. On that computer, turn on “Let Huginn work " +
                "here” in Settings, Devices, or run huginn device on in a terminal. It appears here then.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                // CAPPED, like the detail pane's own empty state. Four sentences
                // run across the full width of a 1400px window are one line of
                // type under a centred heading, which reads as a caption rather
                // than as the paragraph it is.
                modifier = Modifier.widthIn(max = Frame.prose).padding(top = 8.dp),
            )
        }
        return
    }

    // A reading pane: capped, centred, scrollbarred. The cards used to fillMaxWidth
    // with no cap — ~600px of content beside ~600px of nothing at 1440, verbs
    // pinned to the far edge — and with no horizontal inset at all they ran past
    // the right edge of a 600px window.
    ReadingPane(padding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)) {
        DevicesSection(
            devices = devices,
            onStart = { d, mode -> store.keyboard.ahead.begins().let { early -> scope.launch { store.startChatOn(d.id, mode, early) } } },
            onForget = { g -> forgetTarget = g },
            header = null,
            // The machine this window is running on, keyed the way the daemon
            // keys machines — its card says "(this device)".
            thisMachine = com.silencelen.huginn.desktop.core.CoreDevice.machineKey(
                com.silencelen.huginn.desktop.core.CoreDevice.defaultName(),
            ),
            // Sampled per composition rather than ticked — the same reasoning as
            // the phone's Devices screen: the list repolls while it is open and
            // "last seen" is measured in hours and days.
            nowMs = System.currentTimeMillis(),
        )
    }

    forgetTarget?.let { g ->
        HouseDialog(
            title = null,
            titleContent = { Text("Forget ${g.head.name}?") },
            onDismiss = { forgetTarget = null },
            confirmLabel = "Forget",
            destructive = true,
            onConfirm = {
                val t = g; forgetTarget = null
                scope.launch { t.rows.forEach { store.forgetDevice(it.id) } }
            },
            // The same words as the phone, deliberately: two dialogs describing
            // one action differently is how people learn to distrust both.
            text = {
                Text(
                    if (g.serving.isEmpty()) {
                        "It gets no more work. If Huginn still runs on ${g.head.name}, it comes back by itself: run huginn device " +
                        "off there to keep it away."
                    } else {
                        "It gets no more work, and its local models are not offered. If Huginn still runs on ${g.head.name}, it " +
                        "comes back by itself: run huginn device off and huginn local off there to keep it away."
                    },
                )
            },
        )
    }
}
