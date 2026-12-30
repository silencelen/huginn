package com.silencelen.huginn.desktop.ui.settings

import androidx.compose.foundation.layout.ColumnScope
import com.silencelen.huginn.ui.LinkWords
import com.silencelen.huginn.ui.system.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.core.CoreBoot
import com.silencelen.huginn.desktop.core.CoreClient
import com.silencelen.huginn.desktop.core.CoreRoute
import com.silencelen.huginn.desktop.core.CoreRoutes
import com.silencelen.huginn.ui.settings.SettingsActionRow
import com.silencelen.huginn.ui.settings.SettingsFieldRow
import com.silencelen.huginn.ui.settings.SettingsReadOnlyRow
import com.silencelen.huginn.ui.settings.SettingsRowStyle
import com.silencelen.huginn.ui.settings.SettingsToggleRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/**
 * Settings > Host while huginn core carries this app (docs/design/desktop-via-core.md):
 * the link is the core's, so this page shows the core's route book - the
 * addresses it reaches huginn on, which one is in use, how each last went - and
 * edits it there (`/core/routes`, the same book `huginn core route` shows).
 * There is no token here to show or type: the core holds it.
 */
@Composable
internal fun ColumnScope.CoreHostSection(store: AppStore, via: CoreBoot.Outcome.ViaCore, mark: String? = null) {
    val core = remember(via.socket) { CoreClient(via.socket) }
    val scope = rememberCoroutineScope()
    var book by remember { mutableStateOf<CoreRoutes?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf("") }

    suspend fun refresh() {
        book = runCatching { core.routes() }.onFailure { message = LinkWords.CORE_AWAY }.getOrNull() ?: book
    }
    fun act(what: suspend () -> CoreRoutes) {
        scope.launch {
            runCatching { what() }.onSuccess { book = it; message = null }
                // What the core says of the server is a sentence; when it says nothing, it is the core that is not there.
                .onFailure { message = if (it is CoreClient.CoreError) LinkWords.of(it, "Not changed.") else LinkWords.CORE_AWAY }
        }
    }
    LaunchedEffect(via.socket) {
        while (true) {
            refresh()
            delay(10_000) // health changes as requests come and go
        }
    }

    // The head of the core's route book, so it answers to the catalog's
    // `host.route`: a search for "routes" or "address" lands here, marked. (It
    // was `host.link`, an id the catalog never had — nothing could arrive at it.)
    SettingsReadOnlyRow(
        id = "host.route",
        title = "Connection",
        value = "through huginn core ${via.coreVersion}",
        summary = "huginn core, the background service on this computer, keeps the token, makes sure that it talks to your server and " +
            "no other, and passes on everything this app sends." + (via.note?.let { " At this start: $it." } ?: ""),
        highlighted = SettingsRowStyle.isHighlighted("host.route", mark),
        modifier = revealMark("host.route"),
    )
    val routes = book?.routes.orEmpty()
    for (r in routes) {
        // Pinning picks one address over the others: with one address there is
        // nothing to pick (run 3 showed a lone "Always use"). A pin left from before
        // stays undoable.
        if (routes.size > 1 || r.pinned) {
            SettingsActionRow(
                id = "host.core-route.${r.url}",
                title = r.url + tags(r),
                summary = health(r),
                actionLabel = if (r.pinned) "Let it switch" else "Always use",
                onAction = { act { core.patchRoutes(pinned = if (r.pinned) "" else r.url) } },
            )
        } else {
            SettingsReadOnlyRow(id = "host.core-route.${r.url}", title = r.url + tags(r), summary = health(r))
        }
        if (!r.preferred) {
            SettingsActionRow(
                id = "host.core-route-remove.${r.url}",
                // The address, never the name: a route named "huginn" read
                // "Remove huginn", like uninstalling it (run 4).
                title = "Remove ${r.url.removePrefix("https://")}",
                actionLabel = "Remove",
                destructive = true,
                onAction = { act { core.removeRoute(r.url) } },
            )
        }
    }
    book?.takeIf { routes.size > 1 }?.let { b ->
        SettingsToggleRow(
            id = "host.core-autoswitch",
            title = "Switch automatically",
            checked = b.autoSwitch,
            onCheckedChange = { on -> act { core.patchRoutes(autoSwitch = on) } },
            summary = "When the address in use does not answer, the next one is tried. As soon as the first one answers again, it is " +
                "used again.",
        )
    }
    SettingsFieldRow(
        id = "host.core-route-add",
        title = "Add an address",
        value = adding,
        onValueChange = { adding = it },
        summary = "Another address of the same server, for example the one at home: https://192.0.2.10:8787",
        trailing = {
            Button(onClick = { val u = adding.trim(); if (u.isNotEmpty()) act { core.addRoute(u).also { adding = "" } } }) { Text("Add") }
        },
    )
    message?.let { SettingsReadOnlyRow(id = "host.core-note", title = "huginn core", value = it) }
}

private fun tags(r: CoreRoute): String {
    val t = buildList {
        if (r.name.isNotBlank()) add(r.name)
        if (r.kind.isNotBlank()) add(r.kind)
        if (r.active) add("in use")
        if (r.preferred) add("first used")
        if (r.pinned) add("pinned")
    }
    return if (t.isEmpty()) "" else "  (" + t.joinToString(", ") + ")"
}

private fun health(r: CoreRoute): String {
    val seen = r.lastSeenAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val fail = r.lastFailAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
    return when {
        fail != null && (seen == null || fail.isAfter(seen)) -> "has not answered since ${ago(fail)}: ${r.lastError}"
        seen != null -> "answered ${ago(seen)}"
        else -> "not tried yet"
    }
}

private fun ago(t: Instant): String {
    val s = Duration.between(t, Instant.now()).seconds.coerceAtLeast(0)
    return when {
        s < 60 -> "$s s ago"
        s < 3600 -> "${s / 60} min ago"
        else -> "${s / 3600} h ago"
    }
}
