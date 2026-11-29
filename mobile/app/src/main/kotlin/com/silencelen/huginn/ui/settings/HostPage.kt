package com.silencelen.huginn.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HuginnSettings
import com.silencelen.huginn.data.RouteBook
import com.silencelen.huginn.data.RouteHealth

/**
 * Which huginn this phone talks to, and which Claude login serves it.
 *
 * The connection half is now the SHARED route list: the phone's named chips —
 * two of them, spelling "Tailscale" and "Yggdrasil" into the interface — and its
 * Base URL field are gone, replaced by pins the owner names and orders. Android
 * still runs one VPN at a time and the route is still the setting that most
 * often explains a dead app, which is exactly why the list has to be able to
 * hold a third address. The accounts half is likewise the SHARED editor: the phone's
 * old `SavedAccountRow` and its sign-in/sign-out row pair are gone, replaced by
 * `AccountsEditor`, which already carried the discipline the phone's copy did
 * not — the state dot rather than a row tint, the freshness word only when it is
 * not `fresh`, and the daemon's own sentence about a duplicate or a mismatch
 * rather than a hopeful one.
 *
 * ⚠ `showAutoswitch = false`. Account switching was rendered three times in
 * three vocabularies — a phone toggle, a desktop sentence, and the field in the
 * headroom form that is the only place its threshold and margin are also
 * editable. It is now rendered once, in *Usage & headroom*, and this page must
 * not grow a second opinion.
 */
@Composable
fun HostPage(
    routeBook: RouteBook,
    routeHealth: Map<String, RouteHealth>,
    routeNote: String?,
    /** The route the resolver found and will not adopt on its own. See [SettingsRouteListRow]. */
    routeCandidate: com.silencelen.huginn.data.PinnedRoute?,
    nowMs: Long,
    token: String,
    connected: Boolean?,
    resolvingRoute: Boolean,
    routeActions: RouteListActions,
    onSave: (String) -> Unit,
    accountsIo: AccountsIo,
    openLink: (String) -> Boolean,
    signedIn: Boolean,
    onSignOut: () -> Unit,
    /** Opens the phone's first run again ([com.silencelen.huginn.settings.PhoneSetupFlow.rerun]). */
    onRunSetup: () -> Unit,
    highlight: String?,
    /**
     * "Pair with QR": the same Scan / Paste pair the first run's CONNECT step draws
     * (`PairEntry`). A slot because it needs the view model and this page does not.
     */
    pairEntry: @Composable () -> Unit = {},
) {
    var tok by remember(token) { mutableStateOf(token) }
    var confirmSignOut by remember { mutableStateOf(false) }

    // This phone's own way in: its routes, its token. (Captioned "Connection"
    // until every page said where its settings are kept — see ScopeOf.)
    ScopeOf("host.route")

    SettingsRouteListRow(
        book = routeBook,
        actions = routeActions,
        health = routeHealth,
        nowMs = nowMs,
        summary = HOST_ROUTE_SUMMARY,
        highlighted = SettingsRowStyle.isHighlighted("host.route", highlight),
        finding = resolvingRoute,
        note = routeNote,
        // A placeholder, never a pre-filled value (D24): the old default was a real
        // tailnet address compiled into a public repo.
        suggestedUrl = HuginnSettings.ROUTE_URL_PLACEHOLDER,
        candidate = routeCandidate,
    )

    // A QR from `huginn pair-phone` or the desktop's Settings, or its link pasted:
    // the confirm card, then the same routes and token the fields below hold.
    val pairLit = SettingsRowStyle.isHighlighted("host.pair-qr", highlight)
    Column(
        Modifier.padding(top = 12.dp)
            .background(
                MaterialTheme.colorScheme.primary.copy(alpha = SettingsRowStyle.tintAlpha(pairLit)),
                androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            )
            .padding(start = 8.dp)
            .testTag("host.pair-qr"),
    ) {
        Text(com.silencelen.huginn.data.PairWords.PAIR_WITH_QR, style = MaterialTheme.typography.titleSmall)
        Text(
            HOST_PAIR_SUMMARY,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        pairEntry()
    }

    // The same field the first run's CONNECT step draws (HostConnect.kt).
    HostTokenField(
        id = "host.token",
        value = tok,
        onValueChange = { tok = it },
        highlighted = SettingsRowStyle.isHighlighted("host.token", highlight),
    )
    // The outcome is the summary rather than a fourth line below it: "did it
    // work" is what the button is asking. The address is NOT here — editing a
    // pin's URL in the list above is how an address is typed now.
    SettingsActionRow(
        id = "host.connect",
        title = "Save and connect",
        summary = when (connected) {
            true -> "Connected on ${routeBook.activeName.ifBlank { "this route" }}."
            false -> "Not connected. Check the token, and that a route on this list is reachable."
            null -> "Stores the token and reconnects on the route in use."
        },
        actionLabel = "Save",
        onAction = { onSave(tok) },
        enabled = tok.isNotBlank(),
        highlighted = SettingsRowStyle.isHighlighted("host.connect", highlight),
    )

    // This phone's setup, walked again: every step re-read against the phone and
    // the server, and nothing that already works asked again.
    SettingsActionRow(
        id = "host.run-setup-phone",
        title = "Run setup again",
        summary = "Connecting, Claude on the server, notifications, background and microphone, " +
            "each showing how it stands now.",
        actionLabel = "Run",
        onAction = onRunSetup,
        highlighted = SettingsRowStyle.isHighlighted("host.run-setup-phone", highlight),
    )

    // The logins are huginn's, shared by every app: the editor's own first line
    // still names them. (Captioned "Claude logins" until the same change.)
    ScopeOf("host.saved-logins")
    // The whole accounts product in one call: the list, the freshness, Use,
    // Refresh, Forget, the three-step add-login and every refusal the daemon
    // answers with. Nothing of it is duplicated here.
    Column(Modifier.padding(start = 8.dp)) {
        AccountsEditor(
            io = accountsIo,
            openLink = openLink,
            showAutoswitch = false,
        )
    }

    // Sign out is HERE, beside the account it signs out of, and not in Privacy:
    // same verb, one control. It is the host-wide one, so it asks — and the
    // question says what actually stops, which is not only this app.
    if (signedIn) {
        SettingsActionRow(
            id = "host.sign-out",
            title = "Sign out",
            summary = "Signs huginn out of the Claude login that is serving now.",
            actionLabel = "Sign out",
            onAction = { confirmSignOut = true },
            destructive = true,
            highlighted = SettingsRowStyle.isHighlighted("host.sign-out", highlight),
            modifier = Modifier.padding(top = 12.dp),
        )
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out of Claude on huginn?") },
            text = {
                Text(
                    "This signs out the whole host, not just this app. Every running session " +
                        "stops working, and so do the scheduled jobs (briefings, escalation, " +
                        "status-page investigation) until someone signs back in.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmSignOut = false; onSignOut() }) { Text("Sign out") }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}
