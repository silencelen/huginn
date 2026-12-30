package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.silencelen.huginn.data.Device

/**
 * The Devices screen: other machines that can run work in their own context.
 *
 * Reached from Settings rather than the bottom bar, and that is a judgement about
 * how often it is wanted, not about how important it is. Chats, Sessions, Rounds
 * and Status are the daily loop; how many machines are enrolled is something you
 * look at when you are changing it. Giving Devices a bar slot would have cost one
 * of the four a place it earns every day.
 *
 * The phone can see every machine, start work on one, and withdraw an enrolment.
 * It cannot widen what a machine will do — that decision lives on the machine.
 */
@Composable
fun DevicesScreen(
    devices: List<Device>,
    standing: ListStanding,
    loading: Boolean,
    onTryAgain: () -> Unit,
    onStart: (Device, String) -> Unit,
    onForget: (Device) -> Unit,
    onOpenSettings: () -> Unit,
    onStartPolling: () -> Unit = {},
    onStopPolling: () -> Unit = {},
) {
    // Tied to the screen, exactly like Rounds: nothing polls the device list while
    // you are reading a chat or have left the app, and the list is live while you
    // are looking at it.
    LifecycleStartEffect(Unit) {
        onStartPolling()
        onStopOrDispose { onStopPolling() }
    }

    // A phone is a pocketful of mis-taps and Forget sits beside two buttons you
    // press often, so it asks. The target is the MACHINE — every credential the
    // box holds — because the audit caught per-row callbacks racing this
    // single-slot dialog, which silently kept only the last row.
    var forgetTarget by remember { mutableStateOf<MachineGroup?>(null) }

    // ⚠ A PUSHED DESTINATION WITH NOTHING UNDER IT. The list ended on a
    // hand-written `bottom = 24.dp`, which is not the system navigation bar and
    // was never going to be: the last machine's row sat under it. See Insets.kt.
    Box(Modifier.fillMaxSize().systemNavPadding()) {
        if (devices.isEmpty()) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                if (!standing.loaded) {
                    ListNotLoaded("devices", standing, trying = loading, onTryAgain = onTryAgain, onOpenSettings = onOpenSettings)
                } else {
                    EmptyState(
                        "No other computers yet",
                        "Another computer can work for Huginn with its own files and programs. On that computer, turn " +
                            "on “Let Huginn work here” in the desktop app under Settings, Devices, or run huginn device on in a " +
                            "terminal. It appears here then.",
                    )
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 6.dp, bottom = 12.dp),
            ) {
                item(key = "devices") {
                    DevicesSection(
                        devices = devices,
                        onStart = onStart,
                        onForget = { forgetTarget = it },
                        header = null,
                        // Sampled per composition rather than ticked: this list
                        // repolls while the screen is open, and "last seen" is
                        // measured in hours and days — a second clock running
                        // beside that one would buy nothing a reader could see.
                        nowMs = System.currentTimeMillis(),
                    )
                }
            }
        }
    }

    forgetTarget?.let { g ->
        AlertDialog(
            onDismissRequest = { forgetTarget = null },
            title = { Text("Forget ${g.head.name}?") },
            // Said precisely, because "remove" would be a lie: nothing here reaches
            // onto that machine, and its always-on services simply re-enrol.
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
            confirmButton = {
                TextButton(onClick = {
                    val t = g; forgetTarget = null
                    t.rows.forEach(onForget)
                }) { Text("Forget") }
            },
            dismissButton = { TextButton(onClick = { forgetTarget = null }) { Text("Cancel") } },
        )
    }
}
