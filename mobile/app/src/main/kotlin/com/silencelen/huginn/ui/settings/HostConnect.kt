package com.silencelen.huginn.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.HuginnViewModel

/**
 * The pieces of "which huginn this phone talks to" that two screens draw:
 * Settings > Host & sign-in, and the first run's CONNECT step. Moved here so the
 * first run hosts the SAME controls rather than a copy of them — the rule the
 * setup frame's header states (one composable per control).
 */

/** The route list's caption, said the same way wherever the list is drawn. */
const val HOST_ROUTE_SUMMARY: String =
    "Where this app reaches your server, tried in this order. Android runs one VPN at a time, so which one answers can change."

/** "Pair with QR"'s line, on the Host page and in the first run's CONNECT step. */
const val HOST_PAIR_SUMMARY: String =
    "Scan the QR code from the desktop app's Settings, or from huginn pair-phone in a terminal, or paste its link. You confirm " +
    "the server before anything is sent."

/**
 * The bearer field, with its show/hide and the one line that says where to find it.
 *
 * [id] is the catalog row it is drawn as (`host.token`), passed by the caller so
 * the page that draws it still names its own rows.
 */
@Composable
fun HostTokenField(
    id: String,
    value: String,
    onValueChange: (String) -> Unit,
    highlighted: Boolean = false,
) {
    var reveal by remember { mutableStateOf(false) }
    SettingsFieldRow(
        id = id,
        title = "Token",
        value = value,
        onValueChange = onValueChange,
        summary = "The key that lets this app in to your server.",
        secret = !reveal,
        highlighted = highlighted,
        trailing = {
            IconButton(onClick = { reveal = !reveal }) {
                Icon(
                    if (reveal) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (reveal) "Hide token" else "Show token",
                )
            }
        },
    )
    Text(
        "On the server: sudo cat /etc/huginn-appd/token",
        style = MaterialTheme.typography.bodySmall,
        fontFamily = com.silencelen.huginn.ui.theme.LocalMonoStyle.current.fontFamily,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 2.dp),
    )
}

/**
 * The route list's verbs, bound to the view model once.
 *
 * One bundle rather than eight lambdas threaded through HostPage, and
 * remembered on the view model so the list does not rebuild its callbacks on
 * every recomposition of a page it is not even on.
 */
@Composable
fun rememberRouteListActions(vm: HuginnViewModel): RouteListActions = remember(vm) {
    RouteListActions(
        activate = { vm.activateRoute(it) },
        rename = { id, name -> vm.renameRoute(id, name) },
        setUrl = { id, url -> vm.setRouteUrl(id, url) },
        move = { id, delta -> vm.moveRoute(id, delta) },
        remove = { vm.removeRoute(it) },
        add = { name, url -> vm.addRoute(name, url) },
        setAutoSwitch = { vm.setAutoSwitch(it) },
        findLive = { vm.resolveRoute(force = true) },
        // One Save, one book operation, and a refusal that stays on the form (edge #64/#81).
        editBoth = { id, name, url -> vm.editRoute(id, name, url) },
        clearNote = { vm.clearRouteNote() },
        useCandidate = { vm.useRouteCandidate(it) },
    )
}
