package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import com.silencelen.huginn.ui.system.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.core.CoreGate

/**
 * The whole window while huginn core is not answering (owner rule 2026-10-15:
 * the desktop is a layer on top of the core, which includes the CLI, and does
 * not work without it). One action, the one that fixes it.
 */
@Composable
fun CoreGateView(store: AppStore, gate: CoreGate) {
    val setup by store.coreDevice.setup.collectAsState()
    val installingCore by store.coreDevice.installingCore.collectAsState()
    val windows = (System.getProperty("os.name") ?: "").startsWith("Windows")
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (gate) {
                CoreGate.CHECKING, CoreGate.READY -> {
                    // ⚠ AN UPDATE'S FIRST START (2026-10-31): the new app puts its
                    // own core in place, which restarts the core it talks through
                    // and waits for it - several seconds a bare "Connecting…" left
                    // unexplained, and the owner closed the window mid-way.
                    val v = installingCore
                    Text(
                        if (v != null) "Finishing the update" else "Connecting to huginn core…",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (v != null) {
                        Text(
                            "Changing to version $v. This takes a few seconds, and the window opens by itself.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    LinearProgressIndicator(Modifier.fillMaxWidth().testTag(CORE_GATE_PROGRESS_TAG))
                }
                CoreGate.NOT_SET_UP -> {
                    Text("Set up huginn core", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Huginn needs huginn core, the background service on this computer, which also brings the huginn command. " +
                        "It is installed, but not set up to start with the computer yet." + if (windows) " Windows asks for administrator approval once." else "",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = { store.coreDevice.setUp() }) { Text("Set up huginn core") }
                }
                CoreGate.NOT_RUNNING -> {
                    Text("huginn core is not running", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Huginn needs huginn core, the background service on this computer. It is set up here but does not answer.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = { store.coreDevice.startCore() }) { Text("Start huginn core") }
                }
            }
            setup?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (gate == CoreGate.NOT_RUNNING || gate == CoreGate.NOT_SET_UP) {
                Text(
                    "In a terminal, huginn core status says what is wrong, and huginn core install sets it up anew.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Setup was closed before this computer was connected: every list then says that it is loading, and nothing ever comes. This says why,
 * and leads back.
 */
@Composable
fun NotConnectedStrip(store: AppStore) {
    val setup = com.silencelen.huginn.desktop.setup.SetupHost.controller ?: return
    val notConnected by store.notConnected.collectAsState(false)
    if (!notConnected) return
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(NOT_CONNECTED, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Button(onClick = { setup.resume() }) { Text("Continue setup") }
    }
}

const val NOT_CONNECTED: String = "This computer is not connected to Huginn yet."

const val CORE_GATE_PROGRESS_TAG: String = "coreGate.progress"
