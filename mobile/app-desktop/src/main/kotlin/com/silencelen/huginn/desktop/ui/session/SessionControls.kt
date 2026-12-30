package com.silencelen.huginn.desktop.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.ModelChoice
import com.silencelen.huginn.desktop.ui.chat.OptionActionChip

/**
 * A mark that acts rather than opens: permission mode has no slash command that
 * sets it directly, so clicking it sends the Shift+Tab that cycles it.
 *
 * It and the header's pickers for model and effort drive a session the only way they can be from outside the process: by typing what a person
 * would, so the values are read back from its transcript and pane and not tracked here. They ARE the header's state marks rather than a
 * second bar under them, which would cost height, and on the Screen tab height is somebody's real terminal being resized.
 */
@Composable
fun ControlAction(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OptionActionChip(label = label, modifier = modifier, onClick = onClick)
}

/**
 * The host's model list, fetched when the open session changes and every few
 * minutes while it stays open.
 *
 * ⚠ IT WAS KEYED ON THE CLIENT ALONE, so it was fetched once per app run: the
 * view stays composed across session switches, and a model the host gained
 * later (a Claude Code update) never reached the menu until a restart. The
 * fetch is cheap — the daemon caches discovery per installed CLI.
 *
 * Empty until it lands, which [com.silencelen.huginn.ui.ModelLabels] turns into
 * the built-in fallback list — a picker that is briefly incomplete beats a picker
 * that is briefly absent, and a failure here must not cost the reader the control.
 * A switch keeps the previous list until the new one lands, for the same reason.
 */
@Composable
fun rememberModels(client: HuginnClient, session: String? = null): List<ModelChoice> {
    var models by remember(client) { mutableStateOf<List<ModelChoice>>(emptyList()) }
    LaunchedEffect(client, session) {
        while (true) {
            runCatching { client.models() }.onSuccess { models = it }
            kotlinx.coroutines.delay(MODELS_REFRESH_MS)
        }
    }
    return models
}

private const val MODELS_REFRESH_MS = 5 * 60_000L
