package com.silencelen.huginn.desktop.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.AlertDialog
import com.silencelen.huginn.ui.LinkWords
import com.silencelen.huginn.ui.system.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.silencelen.huginn.ui.system.RadioButton
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.silencelen.huginn.desktop.TerminalLaunch
import com.silencelen.huginn.ui.system.LocalRowMetrics
import com.silencelen.huginn.ui.system.Scale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Account
import com.silencelen.huginn.data.HuginnSettings
import com.silencelen.huginn.data.Autoswitch
import com.silencelen.huginn.data.HeadroomSettings
import com.silencelen.huginn.data.LoginSession
import com.silencelen.huginn.data.LoginState
import com.silencelen.huginn.data.ModelChoice
import com.silencelen.huginn.data.SavedAccount
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.core.CoreSetup
import com.silencelen.huginn.desktop.desk.DeskAble
import com.silencelen.huginn.desktop.desk.DeskWords
import androidx.compose.ui.window.isTraySupported
import com.silencelen.huginn.desktop.diag.AppLog
import com.silencelen.huginn.desktop.notify.Notifiers
import com.silencelen.huginn.desktop.notify.SchemeRegistrar
import com.silencelen.huginn.desktop.ui.Muted
import com.silencelen.huginn.desktop.ui.common.openInBrowser
import com.silencelen.huginn.desktop.update.UpdateState
import com.silencelen.huginn.desktop.update.installThenQuit
import com.silencelen.huginn.settings.SettingScope
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.Surface as SettingsSurface
import com.silencelen.huginn.settings.scopeOn
import com.silencelen.huginn.ui.BuddyNow
import com.silencelen.huginn.ui.BuddyRuleWords
import com.silencelen.huginn.ui.BuddyTownSearch
import com.silencelen.huginn.ui.HeadroomSettingsSection
import com.silencelen.huginn.ui.buddy.BuddyRule
import com.silencelen.huginn.ui.buddy.BuddyRuleScope
import com.silencelen.huginn.ui.buddy.BuddyRulesPaper
import com.silencelen.huginn.ui.buddy.BuddyTownDialog
import com.silencelen.huginn.ui.buddy.BuddyTownRow
import com.silencelen.huginn.desktop.look.AppLook
import com.silencelen.huginn.ui.settings.TEXT_SIZE_ROW_ID
import com.silencelen.huginn.ui.settings.THEME_ROW_ID
import com.silencelen.huginn.ui.settings.TextSizeRow
import com.silencelen.huginn.ui.settings.ThemeRow
import com.silencelen.huginn.ui.settings.AccountsEditor
import com.silencelen.huginn.ui.settings.AccountsIo
import com.silencelen.huginn.ui.settings.QuickActionsEditor
import com.silencelen.huginn.ui.settings.SettingsActionRow
import com.silencelen.huginn.ui.settings.choiceRow
import com.silencelen.huginn.ui.settings.controlSize
import com.silencelen.huginn.ui.settings.SettingsFieldRow
import com.silencelen.huginn.ui.settings.SettingsNavRow
import com.silencelen.huginn.ui.settings.RouteListActions
import com.silencelen.huginn.ui.settings.SettingsReadOnlyRow
import com.silencelen.huginn.ui.settings.SettingsRouteListRow
import com.silencelen.huginn.ui.settings.SettingsScopeLabel
import com.silencelen.huginn.ui.settings.SettingsToggleRow
import com.silencelen.huginn.ui.settings.SettingsRowStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One page per category — the ten drawers of the redesigned Settings, each
 * holding only what it holds.
 *
 * WHY TEN FUNCTIONS AND NOT ONE SCREEN. The screen this replaces was 1200 lines
 * of flat scroll under eleven headers, and its defining property was that adding
 * a twelfth cost nothing: no file said what Settings contained, so nothing could
 * say it was getting crowded. The catalog in `:core` now says it, and this file
 * is the other half — each page takes only the corner of the store it needs, so
 * a row cannot quietly acquire a dependency on the whole app the way the old
 * screen's single `SettingsView(store)` did.
 *
 * EVERY ROW CARRIES ITS CATALOG ID. That id is what search hits on, what the
 * arrival mark names, and what the redesign's regression test counts — a row
 * drawn with an id the catalog does not know is invisible to all three, which is
 * exactly the state the redesign was called in to fix.
 *
 * ⚠ NOTHING HERE CHANGES WHAT A CONTROL DOES. The headroom form, the accounts
 * editor, the quick-actions editor, both device forms and the updater are the
 * same code with the same calls and the same refusals; this file decides only
 * which page they are drawn on and in what order.
 */

/**
 * The scope heading over the rows that follow ([SettingsScopeLabel]): on huginn
 * for every app, huginn core on this computer, or this app alone.
 *
 * It names a ROW, not a scope: the words are the catalog's answer for
 * [firstId], so a page cannot file a row under a scope the catalog does not give
 * it. `SettingsPagesTest` renders every page and checks each row it finds
 * against the nearest heading above it.
 *
 * @param heading how it looks, for rows that lie on a paper of their own
 */
@Composable
internal fun ScopeOf(firstId: String, store: AppStore, heading: @Composable (SettingScope) -> Unit = { SettingsScopeLabel(it, SettingsSurface.DESKTOP) }) {
    val item = SettingsCatalog.item(firstId) ?: return
    heading(item.scopeOn(SettingsSurface.DESKTOP, store.viaCore != null))
}

// ------------------------------------------------------------ host & sign-in

/**
 * Where huginn is and which Claude login serves it.
 *
 * ⚠ AN ADDRESS IS REFUSED rather than saved and failed later: the bearer token
 * follows the base URL on every request, so an arbitrary address is a one-field
 * path to handing a root-equivalent daemon token to a stranger. The rule now
 * lives in `:core` as [com.silencelen.huginn.data.RouteGuard] rather than as
 * this client's own four-host list — it had to stop being a list once the owner
 * could add routes, and moving it put the PHONE behind the same guard for the
 * first time. The refusal is that guard's sentence, shown verbatim.
 *
 * WHAT USED TO BE HERE: a read-only row printing `known routes: Tailscale
 * http://… Yggdrasil http://…` as a flat string, and a Base URL box with its own
 * Save. One could not be changed and the other could not be named.
 *
 * ⚠ THROUGH HUGINN CORE THIS PAGE STOPPED AFTER THE ROUTES (2026-10-23 audit).
 * It returned as soon as the core's route book was drawn, so on the standard
 * path the saved logins, adding a login and Run setup again were never drawn —
 * all three found by search, and the first two the desktop's only way to manage
 * the host's Claude logins. The LINK is the core's; the rest of the page is not.
 */
@Composable
fun ColumnScope.HostPage(store: AppStore, mark: String?) {
    val via = store.viaCore
    ScopeOf("host.route", store)
    if (via != null) {
        // Through huginn core, the link is the core's: its route book, and its
        // token, which this app never holds — said here, where it is looked for.
        CoreHostSection(store, via, mark)
        SettingsReadOnlyRow(
            id = "host.token",
            title = "Token",
            value = "kept by huginn core",
            summary = "huginn core, the background service on this computer, keeps it; this app never sees it. To put in another one, " +
                "run huginn core pair in a terminal.",
            highlighted = SettingsRowStyle.isHighlighted("host.token", mark),
            modifier = revealMark("host.token"),
        )
    } else {
        OwnLinkRows(store, mark)
    }

    // The saved logins and the three-step add, from `:ui`. `showAutoswitch =
    // false`: account switching now has ONE rendering, in Usage & headroom,
    // where its threshold and margin are also editable. They live on huginn,
    // whichever link reaches it.
    ScopeOf("host.saved-logins", store)
    AccountsEditor(
        io = remember(store) { DesktopAccountsIo(store) },
        openLink = ::openInBrowser,
        showAutoswitch = false,
        // Section-accurate, like the usage form: the editor draws both rows and
        // takes no mark of its own.
        modifier = revealSection { it == "host.saved-logins" || it == "host.sign-in" }.padding(top = 10.dp),
    )
    // A phone joins huginn with a one-time code the core asks huginn for: kept
    // on huginn, so it sits under the same heading as the logins. Through huginn
    // core only — the old direct link has no core to ask.
    PairPhoneRow(store, mark)

    // The door back into the first-run flow. It lives HERE, under the address
    // and the token, because those two are the steps somebody comes to this
    // page to fix — and re-checking them is what the flow does first.
    ScopeOf("host.run-setup", store)
    RunSetupAgainRow(mark)
}

/**
 * This app's OWN link: the route list and the token field. Only a run that huginn
 * core does not carry draws these — an install from before the core, or
 * `HUGINN_DESKTOP_DIRECT=1` — and only then are they this app's to keep.
 */
@Composable
private fun ColumnScope.OwnLinkRows(store: AppStore, mark: String?) {
    val settings = store.settings
    val scope = rememberCoroutineScope()
    val book by store.routeBook.collectAsState()
    val health by store.routeHealth.collectAsState()
    val resolving by store.resolvingRoute.collectAsState()
    val routeNote by store.routeNote.collectAsState()
    val routeCandidate by store.routeCandidate.collectAsState()

    var token by remember { mutableStateOf(settings.tokenNow()) }
    var message by remember { mutableStateOf<String?>(null) }

    SettingsRouteListRow(
        book = book,
        actions = remember(store) {
            RouteListActions(
                activate = { store.activateRoute(it) },
                rename = { id, name -> store.renameRoute(id, name) },
                setUrl = { id, url -> store.setRouteUrl(id, url) },
                move = { id, delta -> store.moveRoute(id, delta) },
                remove = { store.removeRoute(it) },
                add = { name, url -> store.addRoute(name, url) },
                setAutoSwitch = { store.setAutoSwitch(it) },
                findLive = { store.findLiveRoute() },
                // One Save, one book operation, and a refusal that stays on the form (edge #64/#81).
                editBoth = { id, name, url -> store.editRoute(id, name, url) },
                clearNote = { store.clearRouteNote() },
                useCandidate = { store.useRouteCandidate(it) },
            )
        },
        health = health,
        nowMs = System.currentTimeMillis(),
        summary = "Where this app reaches your server, tried in this order.",
        highlighted = SettingsRowStyle.isHighlighted("host.route", mark),
        modifier = revealMark("host.route"),
        finding = resolving,
        note = routeNote,
        suggestedUrl = HuginnSettings.ROUTE_URL_PLACEHOLDER,
        candidate = routeCandidate,
    )
    SettingsFieldRow(
        id = "host.token",
        title = "Token",
        value = token,
        onValueChange = { token = it },
        secret = true,
        summary = "The key to your server. On the server, sudo cat /etc/huginn-appd/token shows it. huginn core, the background service " +
            "on this computer, keeps it; this app does not.",
        highlighted = SettingsRowStyle.isHighlighted("host.token", mark),
        modifier = revealMark("host.token"),
        trailing = {
            Button(onClick = {
                scope.launch {
                    message = store.connectThroughCore(token, atBoot = com.silencelen.huginn.desktop.setup.SetupDrafts.atBoot).fold({ it }, { "Not connected. ${LinkWords.of(it, "Nothing says why.")}" })
                }
            }) { Text("Connect") }
        },
    )
    com.silencelen.huginn.desktop.ui.setup.CoreAtBootOffer(store)
    message?.let {
        Text(
            it,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp, start = 8.dp),
        )
    }
}

/** [AccountsIo] over this client's daemon connection. Nothing but forwarding. */
private class DesktopAccountsIo(private val store: AppStore) : AccountsIo {
    override suspend fun account(): Account = store.client.account()

    // plan=1: the weekly headroom per saved login is the only number that makes
    // the list worth reading — it is what says which one to switch to.
    override suspend fun savedAccounts(): List<SavedAccount> = store.client.savedAccountsNow(System.currentTimeMillis())
    override suspend fun autoswitch(): Autoswitch = store.client.autoswitch()
    override suspend fun refreshAccount(slug: String): String = store.client.refreshAccount(slug)
    override suspend fun activateAccount(slug: String) { store.client.activateAccount(slug) }
    override suspend fun forgetAccount(slug: String) { store.client.forgetAccount(slug) }
    override suspend fun startLogin(email: String?): LoginSession = store.client.startLogin(email)
    override suspend fun submitLoginCode(code: String): LoginState = store.client.submitLoginCode(code)
}

// --------------------------------------------------------- usage & headroom

/**
 * When huginn warns, when it moves a session down the ladder, and whether it
 * picks one back up.
 *
 * The form itself is `:ui`'s — both clients get the same fields and the same
 * refusals — and everything this adds is the frame: what to load it from, what to
 * do with a Save, and how to report a 400 the daemon raised that the form did not.
 */
@Composable
fun ColumnScope.UsagePage(store: AppStore, mark: String?) {
    val scope = rememberCoroutineScope()
    val headroom by store.headroom.collectAsState()
    var models by remember { mutableStateOf<List<ModelChoice>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        // The pane may be opened before the 30s poll has run once.
        store.refreshHeadroom()
        runCatching { store.client.models() }.onSuccess { models = it }
    }

    // Every rule on this page is kept on huginn: one heading for all of it.
    ScopeOf("usage.plan", store)
    // The numbers themselves live on Status — this page is where the RULES are,
    // and a reader who wants the figure should be sent rather than shown a copy
    // that is as old as the last visit to the other pane.
    SettingsNavRow(
        id = "usage.plan",
        title = "Plan usage and tokens",
        onOpen = { store.openView(View.STATUS) },
        summary = "Your Claude plan and how much of it is used.",
        highlighted = SettingsRowStyle.isHighlighted("usage.plan", mark),
        modifier = revealMark("usage.plan"),
        trailingText = "Status",
    )

    val h = headroom
    if (h == null) {
        // Belt and braces: the category is HIDDEN against a daemon with no
        // headroom, so this only shows if /v1/headroom died between the list
        // being drawn and this page being opened.
        Muted("This server has no such settings yet. They come with Huginn 3.0 or newer on the server.", maxLines = 2)
        return
    }
    Muted(
        "These hold for every device that uses this server.",
        Modifier.padding(top = 10.dp),
        maxLines = 3,
    )
    HeadroomSettingsSection(
        settings = h.settings,
        models = models,
        busy = busy,
        note = note,
        // ⚠ D-23, THE SECTION RATHER THAN THE ROW. Seventeen catalog rows are
        // drawn in here and its signature has nowhere to put "and mark this one",
        // so a hit on any of them — `usage.keep-awake` is the one the review
        // searched for — reveals the FORM. That is section-accurate rather than
        // row-accurate and says so; making it exact means giving the shared
        // section a mark, which is the phone's screen too.
        modifier = revealSection { it != "usage.plan" }.padding(top = 8.dp),
        onSave = { edited ->
            scope.launch {
                busy = true
                note = null
                runCatching { store.client.setHeadroomSettings(patchOf(edited)) }
                    .fold(
                        onSuccess = { note = "saved" },
                        // The daemon's 400 NAMES the rule it refused. Shown as it
                        // came: a form that says "invalid" about a sentence the
                        // host already explained is throwing away the answer.
                        onFailure = { note = LinkWords.of(it, "Not saved.") },
                    )
                store.refreshHeadroom()
                busy = false
            }
        },
    )
}

/**
 * The whole settings object as a PATCH body.
 *
 * Whole rather than a diff, deliberately: the route is a PATCH so that two open
 * forms cannot clobber each other's UNTOUCHED fields, and this form edits every
 * field it can see. Sending what is on screen is therefore exactly what the
 * reader asked for, and computing a diff would only add a second place for the
 * two to disagree about what changed.
 */
private fun patchOf(s: HeadroomSettings): JsonObject = buildJsonObject {
    put("headsUpPct", JsonPrimitive(s.headsUpPct))
    put("ladderPct", JsonPrimitive(s.ladderPct))
    put("ladderUpBelowPct", JsonPrimitive(s.ladderUpBelowPct))
    put("stopPct", JsonPrimitive(s.stopPct))
    put("stopFablePct", JsonPrimitive(s.stopFablePct))
    put("clearBelowPct", JsonPrimitive(s.clearBelowPct))
    put("cooldownMs", JsonPrimitive(s.cooldownMs))
    put("ladder", JsonArray(s.ladder.map { JsonPrimitive(it) }))
    put("defaultModel", JsonPrimitive(s.defaultModel))
    put("autoResume", JsonPrimitive(s.autoResume))
    put("resumePhrase", JsonPrimitive(s.resumePhrase))
    put("headsUpText", JsonPrimitive(s.headsUpText))
    put("accountSwitch", buildJsonObject {
        put("enabled", JsonPrimitive(s.accountSwitch.enabled))
        put("threshold", JsonPrimitive(s.accountSwitch.threshold))
        put("margin", JsonPrimitive(s.accountSwitch.margin))
    })
    put("keepAwake", JsonPrimitive(s.keepAwake))
    put("keepAwakeModel", JsonPrimitive(s.keepAwakeModel))
    // null, not omitted: "no quiet hours" is a value the form has to be able to
    // SEND, and a key left out of a PATCH means "leave it alone" — so clearing
    // the field would silently keep the old span.
    put("keepAwakeQuietHours", s.keepAwakeQuietHours?.let { JsonPrimitive(it) } ?: JsonNull)
}

// ----------------------------------------------------------- chats & sessions

/**
 * The wording each right-click verb puts in the composer, and the phrase a soft
 * end types into a session.
 *
 * EDITED HERE BECAUSE IT LIVES ON THE HOST, which is the whole point of the
 * feature: one copy of the phrasing, so the phone and this window stage the same
 * text and neither can drift. The REFUSALS are the daemon's — `{selection}`
 * exactly once, never in the quote lead-in, 400 characters each — and this
 * reports its words rather than growing a second copy of the rules.
 */
@Composable
fun ColumnScope.ChatsPage(store: AppStore, mark: String?) {
    val scope = rememberCoroutineScope()
    val status by store.status.collectAsState()
    val actions = status?.quickActions
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val projectsAvailable by store.projectsAvailable.collectAsState()
    val appsAvailable by store.appsAvailable.collectAsState()
    val projects by store.projects.collectAsState()
    val apps by store.apps.collectAsState()
    val claudeSettings by store.claudeSettings.collectAsState()
    val claudeSettingsAvailable by store.claudeSettingsAvailable.collectAsState()

    // All of it is kept on huginn: the wording, the phrase, the pages it hosts.
    ScopeOf("chats.quick-actions", store)
    if (actions != null) {
        QuickActionsEditor(
            // Tagged and revealed as a whole: the editor draws the four
            // wordings and takes no mark of its own.
            modifier = Modifier.testTag("chats.quick-actions").then(revealMark("chats.quick-actions")),
            actions = actions,
            busy = busy,
            note = note,
            onSave = { edited ->
                scope.launch {
                    busy = true
                    note = runCatching {
                        store.client.setQuickActions(
                            explain = edited.explain,
                            execute = edited.execute,
                            askInNewChat = edited.askInNewChat,
                            quote = edited.quote,
                            rev = edited.rev,
                        )
                    }.fold(
                        { store.refreshStatusShelf(); "Saved. The app on the phone uses these words too." },
                        { LinkWords.of(it, "Not saved.") },
                    )
                    busy = false
                }
            },
        )
    }

    // READ-ONLY, and honestly so: the phrase and the auto-end flag are on the
    // wire (`Status.softEndPhrase`/`softEndAuto`) with no editor on either
    // client. Showing what the host will type is the half that is true today;
    // a field that wrote nowhere would be the half that lies.
    SettingsReadOnlyRow(
        id = "chats.soft-end",
        title = "Wrap up",
        value = if (status?.softEndAuto == true) "ends itself" else "stays open",
        summary = status?.softEndPhrase?.takeIf { it.isNotBlank() }
            ?: "What Huginn writes to a session you ask to wrap up, and whether it ends by itself then. Set on the server.",
        highlighted = SettingsRowStyle.isHighlighted("chats.soft-end", mark),
        modifier = revealMark("chats.soft-end").padding(top = 10.dp),
    )

    // ⚠ THE TWO ROWS SEARCH OFFERED AND THIS PAGE NEVER HAD (2026-10-23 audit):
    // "Projects" and "Apps" were catalog rows of this drawer on both shells and
    // drawn only by the phone, so on the desktop the hit opened Chats & sessions
    // onto neither. The phone's doors, in the same place and on the same
    // condition the rail uses for its own items.
    if (projectsAvailable == true) {
        SettingsNavRow(
            id = "chats.projects",
            title = "Projects",
            onOpen = { store.openView(View.PROJECTS) },
            summary = "Several sessions that work on one thing: a lead plans the work and proposes who joins, and nothing starts until " +
                "you approve it.",
            highlighted = SettingsRowStyle.isHighlighted("chats.projects", mark),
            modifier = revealMark("chats.projects").padding(top = 10.dp),
            trailingText = if (projects.isEmpty()) "none" else "${projects.size}",
        )
    }
    if (appsAvailable == true) {
        SettingsNavRow(
            id = "chats.apps",
            title = "Apps",
            onOpen = { store.openView(View.APPS) },
            summary = "The pages Huginn made and serves itself: whether each one answers, and whether your devices can open it.",
            highlighted = SettingsRowStyle.isHighlighted("chats.apps", mark),
            modifier = revealMark("chats.apps").padding(top = 10.dp),
            trailingText = if (apps.apps.isEmpty()) "none" else "${apps.apps.size}",
        )
    }

    // The one Claude Code setting the daemon writes for the sessions account
    // (appd 3.14.0). Drawn only where the route answers — the same fact the
    // catalog gates the row on — and written straight through: the value shown
    // is the daemon's answer, never a local flip.
    if (claudeSettingsAvailable == true) {
        val fastDefault = claudeSettings?.fastModeDefault == true
        SettingsToggleRow(
            id = "chats.fast-default",
            title = "Fast mode by default for new sessions",
            checked = fastDefault,
            onCheckedChange = { on -> scope.launch { store.setFastModeDefault(on) } },
            summary = "New sessions start in Claude Code's fast mode. You can still turn it on or off in each session.",
            highlighted = SettingsRowStyle.isHighlighted("chats.fast-default", mark),
            modifier = revealMark("chats.fast-default").padding(top = 10.dp),
        )
    }
}

// ------------------------------------------------------------- notifications

/**
 * Whether this window is the one huginn reaches you through.
 *
 * The reader has to be able to see WHY the claim is off, because "off" is also
 * what a bug looks like — and the two reasons it can be off (turned off here,
 * or this window is not being watched) want different answers.
 */
@Composable
fun ColumnScope.NotifyPage(store: AppStore, mark: String?) {
    val scope = rememberCoroutineScope()
    val settings = store.settings
    val notifyEnabled by settings.notifyEnabled.collectAsState(initial = true)
    val present by store.presence.present.collectAsState()
    // Whether a huginn:// link (a notification click) reaches this app, as the
    // registrar proved it at launch. Read live: the row is the one place the
    // contract's line is shown, and it must not say "fine" from a stale value.
    val link by SchemeRegistrar.linkStatus.collectAsState()

    ScopeOf("notify.claim-route", store)
    SettingsToggleRow(
        id = "notify.claim-route",
        title = "Notify me here while I use Huginn",
        checked = notifyEnabled,
        onCheckedChange = { scope.launch { settings.setNotifyEnabled(it) } },
        // ⚠ D-31. TOLD THE SAME FACT AS THE ROW UNDER IT. "claiming: this window
        // has been attended recently" sat directly above "How notifications reach
        // this computer — none". See [Notifiers.claimWords].
        summary = Notifiers.claimWords(notifyEnabled, present, AppLog.notifierName),
        highlighted = SettingsRowStyle.isHighlighted("notify.claim-route", mark),
        modifier = revealMark("notify.claim-route"),
    )
    // ⚠ THE FACT THIS PAGE WAS PROMISED AND DID NOT CARRY. The notification setup
    // step's failure text says "Notifications in Settings shows which path this
    // computer is using", and it did not — a machine with no tray and no
    // libnotify saw the claim toggle above and nothing else, while the startup
    // log and `Copy diagnostics` both already knew. Read-only because it is not a
    // choice: nothing in this app installs a notification daemon.
    val buddy by store.coreDevice.tells.collectAsState()
    SettingsReadOnlyRow(
        id = Notifiers.PATH_ROW_ID,
        title = "How notifications reach this computer",
        value = if (buddy) DeskWords.TELLS else Notifiers.pathWords(AppLog.notifierName),
        // The click path too: a notification that arrives and then opens a blank
        // browser tab is this row's fact as much as the posting path is.
        summary = if (buddy) DeskWords.telling(Notifiers.pathWords(AppLog.notifierName)) else Notifiers.pathSummary(AppLog.notifierName, link),
        highlighted = SettingsRowStyle.isHighlighted(Notifiers.PATH_ROW_ID, mark),
        modifier = revealMark(Notifiers.PATH_ROW_ID),
    )
}

// ------------------------------------------------------------------ buddy

/**
 * How the buddy lives with somebody at this computer: one sheet of paper ([BuddyRulesPaper]), the same on this page and over the window
 * in the buddy's own world.
 *
 * What is pressed is kept on the app's scope: the first of these takes the sheet away with the buddy.
 *
 * @param away puts it away. Null: it lies on this page.
 */
@Composable
fun HowItLives(store: AppStore, mark: String?, away: (() -> Unit)? = null) {
    val settings = store.settings
    val now = buddyNow(store)
    val walks by settings.buddyWalks.collectAsState()
    val able = store.deskBuddy.able
    val desk = settings.buddyDesk.collectAsState().value == true && able == DeskAble.YES
    val tells by settings.buddyTells.collectAsState()
    val talks by settings.buddyTalks.collectAsState()
    val sounds by settings.buddySounds.collectAsState()
    val buddy by store.buddy.state.collectAsState()
    val town = remember(store) { BuddyTownSearch(store.buddy, store.scope) }
    DisposableEffect(town) { onDispose(town::close) }
    @Composable
    fun Rule(id: String, name: String, line: String, on: Boolean, whyNot: String? = BuddyRuleWords.whyNot(now), set: suspend DesktopSettings.(Boolean) -> Unit) =
        BuddyRule(id, name, line, on, { store.scope.launch { settings.set(it) } }, now.still, revealMark(id), whyNot, SettingsRowStyle.isHighlighted(id, mark))
    BuddyRulesPaper(now.still, away = away) {
        ScopeOf("buddy.shown", store) { BuddyRuleScope(it, SettingsSurface.DESKTOP) }
        Rule("buddy.shown", BuddyRuleWords.IN_WINDOW, BuddyRuleWords.inWindow(now.shown), now.shown, whyNot = null) { setBuddyShown(it) }
        Rule("buddy.walks", BuddyRuleWords.WALKS, BuddyRuleWords.walks(walks), walks, BuddyRuleWords.whyNoWalks(now)) { setBuddyWalks(it) }
        Rule("buddy.desk", BuddyRuleWords.DESK, DeskWords.setting(desk, now.still), desk, DeskWords.whyNever(able) ?: BuddyRuleWords.whyNoDesk(now)) { setBuddyDesk(it) }
        val unheard = unheard(store, tells && BuddyRuleWords.whyTellsNot(now, desk, can = true) == null)
        Rule("buddy.tells", BuddyRuleWords.TELLS, BuddyRuleWords.tells(tells), tells, BuddyRuleWords.whyTellsNot(now, desk, can = !unheard)) { setBuddyTells(it) }
        Rule("buddy.words", BuddyRuleWords.TALKS, BuddyRuleWords.talks(talks), talks) { setBuddyTalks(it) }
        Rule("buddy.sounds", BuddyRuleWords.SOUNDS, BuddyRuleWords.sounds(sounds, phone = false), sounds) { setBuddySounds(it) }
        // The one of these that is not this app's own: the garden is the same in every app, and so is its town.
        if (buddy.takesTown != false) {
            ScopeOf("buddy.town", store) { BuddyRuleScope(it, SettingsSurface.DESKTOP) }
            BuddyTownRow("buddy.town", buddy, town::open, revealMark("buddy.town"), SettingsRowStyle.isHighlighted("buddy.town", mark))
        }
    }
    BuddyTownDialog(town, buddy)
}

/** How it is with the buddy at this computer. */
@Composable
internal fun buddyNow(store: AppStore) = BuddyNow(
    shown = store.settings.buddyShown.collectAsState().value,
    egg = store.buddy.state.collectAsState().value.inEgg == true,
    still = store.still.collectAsState().value,
    notified = store.settings.notifyEnabled.collectAsState(initial = true).value,
)

/** Whether it is to tell them who waits as far as this app goes ([tells]), and huginn core has not let it. Its answer takes a moment, in which nothing is said of that. */
@Composable
private fun unheard(store: AppStore, tells: Boolean): Boolean {
    val waits = tells && !store.coreDevice.tells.collectAsState().value
    var long by remember { mutableStateOf(waits) }
    LaunchedEffect(waits) { if (waits) delay(HEARD_MS); long = waits }
    return waits && long
}
private const val HEARD_MS = 1_500L

// ------------------------------------------------------------------ devices

/** This machine's own enrolment and serving, then the way to everything else. */
@Composable
fun ColumnScope.DevicesPage(store: AppStore, mark: String?) {
    val devices by store.devices.collectAsState()

    // The fleet is huginn's list; everything under the second heading is this
    // machine's, kept by the huginn core that runs its work and serves its models.
    ScopeOf("devices.fleet", store)
    SettingsNavRow(
        id = "devices.fleet",
        title = "All devices",
        onOpen = { store.openView(View.DEVICES) },
        summary = "All your computers that work for Huginn, and what each may do.",
        highlighted = SettingsRowStyle.isHighlighted("devices.fleet", mark),
        modifier = revealMark("devices.fleet"),
        trailingText = devices.takeIf { it.isNotEmpty() }?.let { SettingsSummaries.of("devices", SettingsFacts(devices = it)) },
    )

    ScopeOf("devices.this-machine", store)
    DeviceSection(store, mark = mark)
    LocalServeSection(store)
}

// -------------------------------------------------------- privacy & security

/**
 * The two irreversible LOCAL things: taking this computer back out, and what the
 * token it holds can do.
 *
 * QUIET ON PURPOSE — no red, no warning triangle, no capitals. Nothing here is
 * destructive to anything that matters: the chats, sessions and Rounds live on
 * huginn and are untouched. What goes is this computer's ACCESS. Dressing that up
 * as danger would teach the reader to fear a button that is the polite
 * alternative to uninstalling.
 */
@Composable
fun ColumnScope.PrivacyPage(store: AppStore, mark: String?) {
    var confirming by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<String?>(null) }

    // Both rows are about the access this computer holds — huginn core's,
    // through the core; this app's own on the old direct link.
    ScopeOf("privacy.token", store)
    SettingsReadOnlyRow(
        id = "privacy.token",
        title = "What the token is",
        value = when {
            store.viaCore != null -> "kept by huginn core, not by this app"
            store.settings.tokenNow().isNotBlank() -> "saved on this computer"
            else -> "not set"
        },
        // Run 4: "kept by huginn core" beside a summary naming this app's
        // settings file as where the token lives.
        summary = if (store.viaCore != null) {
            "The key to your server. Whoever has it can do there what Huginn can: read every conversation, write to every " +
            "session, start work on your computers. huginn core keeps it for you on this computer; this app never sees it."
        } else {
            "The key to your server. Whoever has it can do there what Huginn can: read every conversation, write to every " +
            "session, start work on your computers. It is kept in ${store.settings.path}, which only your account can read, and " +
            "is sent only to the addresses you entered."
        },
        highlighted = SettingsRowStyle.isHighlighted("privacy.token", mark),
        modifier = revealMark("privacy.token"),
    )

    SettingsActionRow(
        id = "privacy.remove-this-computer",
        title = "Remove this computer's access",
        actionLabel = "Remove",
        onAction = { confirming = true },
        enabled = !busy,
        destructive = true,
        summary = if (store.viaCore != null) {
            "Takes this computer off your server, and huginn core forgets the token. Your chats and sessions stay on the server."
        } else {
            "Takes this computer off your server and forgets the token here. Your chats and sessions stay on the server."
        },
        highlighted = SettingsRowStyle.isHighlighted("privacy.remove-this-computer", mark),
        modifier = revealMark("privacy.remove-this-computer"),
    )
    outcome?.let {
        Text(
            it,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp, start = 8.dp),
        )
    }

    if (confirming) {
        DisableSelection {
            AlertDialog(
                onDismissRequest = { confirming = false },
                title = { Text("Remove this computer's access?") },
                text = {
                    Text(
                        "The server is asked first to take this computer off its list: for sessions, and for local AI if it runs " +
                        "any. Then this app forgets its token and any half-written messages, and asks for an address and a token " +
                        "again.\n\nNothing on the server is deleted: your chats, sessions and rounds stay. If the server cannot " +
                        "be reached, nothing changes here either. Try again when it answers.",
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            confirming = false
                            busy = true
                            outcome = null
                            // The APP's scope, not the composition's: navigating away
                            // from Settings must not cancel a flow that is halfway
                            // through retiring rows at the daemon.
                            store.scope.launch {
                                store.removeThisComputer()
                                    .onSuccess {
                                        outcome = when (it) {
                                            0 -> "Removed. This computer was not on the server's list; the token here is " +
                                                "forgotten."
                                            1 -> "Removed. This computer is off the server's list, and the token here is forgotten."
                                            else -> "Removed. This computer is off the server's list, and the token here is forgotten."
                                        }
                                    }
                                    .onFailure {
                                        // The core's own sentence when it is the core that did
                                        // not confirm: "could not reach huginn" would send the
                                        // owner after the wrong machine.
                                        outcome = it.message?.takeIf { m -> m.startsWith("huginn core") }
                                            ?: "Nothing has changed here. ${LinkWords.of(it, "Your server did not answer. Try again when it does.")}"
                                    }
                                busy = false
                            }
                        },
                    ) { Text("Remove") }
                },
                dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
            )
        }
    }
}

// ----------------------------------------------------- appearance & behaviour

/**
 * What closing the window does on a computer that has a tray. Who notifies then: this app while it runs, and huginn core through its own icon when it does not. So with
 * the core's icon there nothing is missed when the app quits, and with that icon hidden nobody is left to say anything.
 */
internal fun closeToTrayWords(closeToTray: Boolean, coreInstalled: Boolean, coreTray: Boolean, works: Boolean): String = when {
    coreInstalled && !coreTray ->
        "The tray icon is hidden, so closing the window quits Huginn, and nothing notifies you here until you open it again. " +
            (if (works) "This computer goes on working for Huginn. " else "") + "Show the icon below to close to it instead."
    closeToTray -> "When you close the window, Huginn goes on in the tray." + if (coreTray) " The tray icon's menu has this switch too." else ""
    coreTray -> "Closing the window quits this app. huginn core goes on in the tray and still notifies you here."
    else -> "Closing the window quits Huginn, and nothing notifies you here until you open it again."
}

/**
 * How it looks, then how it behaves.
 *
 * ⚠ CLOSE TO TRAY LIVED IN THE TRAY MENU — a persisted setting reachable only by
 * right-clicking an icon, which the inventory found alongside five other
 * settings-shaped controls outside Settings. The tray checkbox stays where it is
 * (it is where you are when you decide the window should not have closed) and
 * both write the same flow, so neither can go stale.
 */
@Composable
fun ColumnScope.AppearancePage(store: AppStore, mark: String?) {
    val closeToTray by store.settings.closeToTray.collectAsState()
    val coreTray by store.coreDevice.coreTray.collectAsState()
    val device by store.coreDevice.status.collectAsState()
    val coreInstalled = remember(coreTray) { com.silencelen.huginn.desktop.core.CoreSetup.installedBinary() != null }
    // Where huginn core is installed its icon is the only one (Main.kt), so a
    // hidden icon means no tray to close to.
    val trayHere = coreTray || (isTraySupported && !coreInstalled)
    val scope = rememberCoroutineScope()
    var trayNote by remember { mutableStateOf<String?>(null) }
    var trayBusy by remember { mutableStateOf(false) }

    // ⚠ GROUPED BY WHERE EACH ONE IS KEPT (2026-10-23): this app's own, then
    // huginn core's icon. Close to tray's "Show the icon below" still holds.
    ScopeOf(THEME_ROW_ID, store)
    ThemeRow(
        store.settings.theme.collectAsState().value, "computer",
        when (AppLook.system.collectAsState().value) {
            true -> "The computer is dark now."
            false -> "The computer is light now."
            null -> "This computer does not say what it is, so Huginn is dark."
        },
        store.settings::setTheme, revealMark(THEME_ROW_ID),
        summary = "Light or dark. The Screen tab and the garden stay dark.", highlighted = SettingsRowStyle.isHighlighted(THEME_ROW_ID, mark),
    )
    TextSizeRow(
        store.settings.textSize.collectAsState().value, store.settings::setTextSize,
        revealMark(TEXT_SIZE_ROW_ID), SettingsRowStyle.isHighlighted(TEXT_SIZE_ROW_ID, mark),
    )
    SettingsToggleRow(
        id = "appearance.close-to-tray",
        title = "Close to tray",
        checked = closeToTray,
        onCheckedChange = { store.settings.setCloseToTray(it) },
        // ⚠ THE COPY FOLLOWS THE MACHINE, NOT THE TOGGLE. `Main.kt` quits when
        // there is no tray whatever this is set to, and the row used to promise
        // "leaves huginn running in the tray" on a box where closing the window
        // ends the process — verified, it was gone.
        summary = if (!isTraySupported && !coreInstalled && !coreTray) {
            "There is no system tray on this computer, so closing the window quits Huginn, and nothing notifies you here until you open it again."
        } else {
            closeToTrayWords(closeToTray, coreInstalled, coreTray, works = device.enabled)
        },
        highlighted = SettingsRowStyle.isHighlighted("appearance.close-to-tray", mark),
        modifier = revealMark("appearance.close-to-tray"),
        // ⚠ D-21. THE COPY FOLLOWED THE MACHINE AND THE SWITCH DID NOT. The row
        // said "there is no system tray on this computer" and left a live, ON
        // toggle under it — a control whose only possible effect is to persist a
        // preference that `Main.kt` will ignore for the life of this install. A
        // setting that cannot do anything is read as a setting that is broken, so
        // it greys out and the summary above says why. The VALUE is untouched: a
        // laptop that gains a tray (a different desktop session, a Windows
        // install) gets back exactly the answer its owner last gave.
        enabled = trayHere,
    )
    // Beside close-to-tray on purpose: the two of them are the whole answer to
    // "is this thing running when I am not looking at it".
    StartupRow(store, mark)
    SettingsNavRow(
        id = "appearance.shortcuts",
        title = "Keyboard shortcuts",
        onOpen = { store.openCheatsheet() },
        summary = "All keys you can use in this window.",
        highlighted = SettingsRowStyle.isHighlighted("appearance.shortcuts", mark),
        modifier = revealMark("appearance.shortcuts"),
        trailingText = "F1",
    )
    // Which terminal "Open in terminal" starts. Under the same fact the probe
    // reads (`SettingsFacts.terminalChoice`), so search never offers it where it
    // is not drawn — macOS, where there is the one Terminal.
    if (TerminalLaunch.offersChoice()) TerminalRow(store, mark)
    // The way back after "Hide this icon" (owner, 2026-10-17), and the way to
    // hide it from here. Only where huginn core is installed: elsewhere this
    // app's own icon follows Close to tray.
    if (coreInstalled) {
        // The core's own icon, not this app's: kept where the core keeps it.
        ScopeOf("appearance.tray-icon", store)
        SettingsToggleRow(
            id = "appearance.tray-icon",
            title = "Tray icon",
            checked = coreTray,
            enabled = !trayBusy,
            onCheckedChange = { on ->
                trayBusy = true
                trayNote = null
                scope.launch {
                    store.coreDevice.setTrayIcon(on).onFailure { trayNote = LinkWords.of(it, "Not changed.") }
                    trayBusy = false
                }
            },
            summary = trayNote ?: if (coreTray) {
                "Huginn's icon in the notification area: open Huginn, see what needs you, or quit."
            } else {
                "Hidden. It comes back at your next sign-in, or when you turn this on."
            },
            highlighted = SettingsRowStyle.isHighlighted("appearance.tray-icon", mark),
            modifier = revealMark("appearance.tray-icon"),
        )
    }
}

/**
 * The Terminal setting: Auto, then every terminal this machine has
 * ([TerminalLaunch.candidates]), as the radio form the Devices page uses for a
 * choice. Auto is the launcher's own order, said in the blurb so the person
 * choosing knows what they are choosing instead of.
 *
 * A chosen terminal that has since gone is still listed, so it can be changed:
 * a setting that names something absent and offers no way off it is a setting
 * that is broken. `TerminalLaunch` skips it and says so at open time.
 */
@Composable
private fun TerminalRow(store: AppStore, mark: String?) {
    val choice by store.settings.terminal.collectAsState()
    // Asked of the machine once per page: a PATH walk per frame would be a poll.
    val candidates = remember { TerminalLaunch.candidates() }
    val highlighted = SettingsRowStyle.isHighlighted("appearance.terminal", mark)
    val metrics = LocalRowMetrics.current
    val windows = TerminalLaunch.os == TerminalLaunch.Os.WINDOWS
    val autoBlurb = if (windows) {
        "Windows Terminal when it is installed, then PowerShell 7, then Windows PowerShell."
    } else {
        "\$TERMINAL when it is set, then xdg-terminal-exec, then the first terminal found on this computer."
    }
    val shown = buildList {
        add(TerminalLaunch.Candidate("", "Auto"))
        addAll(candidates)
        if (choice.isNotBlank() && candidates.none { it.id == choice }) add(TerminalLaunch.Candidate(choice, choice))
    }
    // Framed like the shared field row: cap before fill, the arrival target is
    // the Low surface tier plus a SemiBold title and nothing else.
    Column(
        Modifier
            .testTag("appearance.terminal")
            .then(revealMark("appearance.terminal"))
            .widthIn(max = SettingsRowStyle.ROW_MAX_WIDTH)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Scale.radiusCard))
            .background(if (highlighted) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent)
            .padding(horizontal = metrics.inset, vertical = metrics.vertical),
    ) {
        Text(
            "Terminal",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
        )
        Text(
            "Which terminal “Open in terminal” uses for a session.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for (c in shown) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 2.dp).choiceRow(choice == c.id, { store.settings.setTerminal(c.id) }),
            ) {
                RadioButton(selected = choice == c.id, onClick = null, modifier = Modifier.controlSize())
                Column(Modifier.padding(start = 6.dp)) {
                    Text(c.title, style = MaterialTheme.typography.bodyMedium)
                    when {
                        c.id.isEmpty() -> Muted(autoBlurb, maxLines = 2)
                        candidates.none { it.id == c.id } -> Muted("not found on this computer; Auto is used until it is back", maxLines = 2)
                    }
                }
            }
        }
    }
}

// ----------------------------------------------------- updates & diagnostics

/**
 * What the self-updater knows, and the paste-a-blob button.
 *
 * The updater downloads and VERIFIES on its own; installing is a button, never a
 * background decision, because these builds are unsigned and an update that runs
 * itself is an update nobody chose. The report carries the app version, the
 * connection, the watch stream, the claim state, the update state, the platform
 * and the recent log; it carries NO token, and that is a property of
 * `Diagnostics.Input` having no field for one rather than of anybody remembering.
 */
@Composable
fun ColumnScope.UpdatesPage(store: AppStore, mark: String?) {
    val scope = rememberCoroutineScope()
    val state by store.updater.state.collectAsState()
    val clipboard = LocalClipboardManager.current
    var note by remember { mutableStateOf<String?>(null) }
    // The two answers that quiet the notice outside this page (UpdateReminder).
    val silenced by store.settings.updateSilencedVersion.collectAsState()
    val notify by store.settings.updateNotify.collectAsState()

    ScopeOf("updates.check", store)
    // ⚠ A ROW, WITH ITS CATALOG ID (2026-10-23 audit). The check was a bare
    // sentence and a button, so a search for "update" opened this page with
    // nothing marked and nothing to scroll to; the phone has drawn it as the
    // `updates.check` row all along. Same words, same button, same refusals.
    SettingsActionRow(
        id = "updates.check",
        title = "Check for updates",
        actionLabel = "Check now",
        onAction = { scope.launch { store.updater.check() } },
        enabled = state !is UpdateState.Checking && state !is UpdateState.Downloading,
        summary = when (val s = state) {
            UpdateState.Idle -> "${store.updater.installedVersion} is installed. Not checked yet."
            UpdateState.Checking -> "checking…"
            is UpdateState.UpToDate -> "You have the newest version, ${s.version}."
            is UpdateState.Downloading -> "downloading ${s.version}…"
            is UpdateState.Ready -> "${s.version} is ready to install" +
                if (silenced == s.version) " · reminders off" else ""
            // Said under the row in the error colour, as it always was.
            is UpdateState.Error -> null
        },
        highlighted = SettingsRowStyle.isHighlighted("updates.check", mark),
        modifier = revealMark("updates.check"),
    )
    (state as? UpdateState.Error)?.let { e ->
        Text(
            "Could not check for updates: ${e.message}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    (state as? UpdateState.Downloading)?.fraction?.let { f ->
        LinearProgressIndicator(progress = { f }, modifier = Modifier.padding(top = 6.dp, start = 8.dp).width(280.dp))
    }
    (state as? UpdateState.Ready)?.let { ready ->
        if (ready.notes.isNotBlank()) Muted(ready.notes, Modifier.padding(top = 4.dp, start = 8.dp), maxLines = 4)
    }
    (state as? UpdateState.Ready)?.let { ready ->
        Row(Modifier.padding(top = 8.dp, start = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // And restart, which until now it only claimed: the installer cannot
            // replace files this process holds open, and it closes this client
            // itself if we do not — killing the process TREE it is standing in,
            // since it is a child of this JVM. So we leave, it installs, and its
            // finish page brings the app back. [installThenQuit] holds the rule
            // that this only happens when the launch really took.
            val installing by store.updater.installing.collectAsState()
            Button(
                enabled = ready.installable && installing == null,
                onClick = { store.installUpdate(openUpdatesOnFailure = false) },
            ) { Text("Install and restart") }
        }
    }
    (state as? UpdateState.Ready)?.takeIf { !it.installable }?.let {
        Muted(
            it.hint.ifBlank { "Downloaded to ${it.file.absolutePath}. Install it from there." },
            Modifier.padding(top = 4.dp, start = 8.dp),
            maxLines = 3,
        )
    }
    // "Don't remind me" was answered for a version: said here, where the parked
    // update is, with the one way back. Shown whenever it is set, not only while
    // that version is the one parked — a stored answer the page hid would be a
    // card that never comes back for no reason anybody can see.
    silenced?.let { v ->
        Row(Modifier.padding(top = 4.dp, start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Muted("Reminders off for $v")
            TextButton(onClick = { store.updateUnsilence() }, modifier = Modifier.testTag("updates.check.remind")) {
                Text("Remind me")
            }
        }
    }
    SettingsToggleRow(
        id = "updates.notify",
        title = "Tell me when an update is ready",
        checked = notify,
        onCheckedChange = { store.settings.setUpdateNotify(it) },
        summary = if (notify) {
            "You see it above your sessions and chats, at Settings and in the tray menu, until you install it or say not to."
        } else {
            "Updates are still downloaded, but only this page says when one is ready."
        },
        highlighted = SettingsRowStyle.isHighlighted("updates.notify", mark),
        modifier = revealMark("updates.notify"),
    )

    SettingsActionRow(
        id = "updates.copy-diagnostics",
        title = "Copy diagnostics",
        actionLabel = "Copy",
        onAction = {
            scope.launch {
                // Refreshed FIRST: the status snapshot is only fetched while the
                // Status view is open, so a report copied from here otherwise said
                // "appd version unknown" — which is the one line that says whether
                // the client and the daemon are even the same generation.
                runCatching { store.refreshStatus() }
                val text = AppLog.diagnostics(store)
                // Compose's clipboard, not AWT's. The Electron release that denied every
                // permission also denied clipboard writes and broke every copy in the app
                // silently for a whole release; the carry-over list names it.
                clipboard.setText(AnnotatedString(text))
                note = "Copied. Paste it into a chat or a message."
            }
        },
        summary = note ?: "This app's version, connection and latest log, to send when something is wrong. The token is not in it.",
        highlighted = SettingsRowStyle.isHighlighted("updates.copy-diagnostics", mark),
        modifier = revealMark("updates.copy-diagnostics").padding(top = 12.dp),
    )
    // ⚠ A PATH IS IDENTIFIED BY ITS END. This row ellipsised a long log path at
    // 320dp and offered nothing else — no wrap, no copy, no way to widen it —
    // while "This install" directly beneath it wrapped in full, so the one line
    // somebody wants when they are about to go and read the file was the one
    // line they could not have. Four lines and a Copy.
    SettingsReadOnlyRow(
        id = "updates.log-path",
        title = "Log file",
        value = AppLog.path ?: "memory only",
        summary = if (AppLog.path == null) "The log file could not be opened, so the log is kept only until Huginn quits." else null,
        highlighted = SettingsRowStyle.isHighlighted("updates.log-path", mark),
        modifier = revealMark("updates.log-path"),
        maxLines = 4,
        onCopy = AppLog.path?.let { path -> { clipboard.setText(AnnotatedString(path)) } },
    )
    SettingsReadOnlyRow(
        id = "updates.install-path",
        title = "This install",
        value = if (DesktopSettings.isPackaged()) "installed" else "running from source",
        summary = store.settings.path,
        highlighted = SettingsRowStyle.isHighlighted("updates.install-path", mark),
        modifier = revealMark("updates.install-path"),
    )
    SettingsReadOnlyRow(
        id = "updates.client-id",
        title = "Client id",
        value = store.settings.clientIdNow(),
        summary = "The name under which the server knows this copy of the app.",
        highlighted = SettingsRowStyle.isHighlighted("updates.client-id", mark),
        modifier = revealMark("updates.client-id"),
    )

    ScopeOf("updates.core", store)
    CoreRow(store, mark)

    // The host's upkeep beside this computer's: one row, one sub-page.
    ScopeOf("updates.server-storage", store)
    SettingsNavRow(
        id = "updates.server-storage",
        title = "Server storage",
        onOpen = { store.openStorage() },
        summary = "How full the server's disk is, what Huginn cleaned by itself, and what you can delete.",
        highlighted = SettingsRowStyle.isHighlighted("updates.server-storage", mark),
        modifier = revealMark("updates.server-storage").padding(top = 10.dp),
    )
}

/**
 * huginn core as this computer has it: the version carrying this app, and
 * whether it starts at boot. It answers what the retired "CLI sync" row did —
 * the core now lays the huginn command down and keeps it current.
 *
 * Read-only: the core is set up from Devices or `huginn core`, and updated with
 * everything else by `huginn update`.
 */
@Composable
private fun CoreRow(store: AppStore, mark: String?) {
    val via = store.viaCore
    val coreTray by store.coreDevice.coreTray.collectAsState()
    val installed = remember(coreTray) { CoreSetup.installedBinary() != null }
    var atBoot by remember { mutableStateOf<Boolean?>(null) }
    // Off the UI thread: on Windows the question is a `schtasks` call.
    LaunchedEffect(coreTray) { atBoot = withContext(Dispatchers.IO) { CoreSetup.serviceInstalled() } }
    SettingsReadOnlyRow(
        id = "updates.core",
        title = "huginn core",
        value = when {
            via != null -> via.coreVersion
            installed -> "not used by this app"
            else -> "not installed"
        },
        summary = "The background service on this computer: it keeps the connection to your server and does its work here. The huginn command uses it too." +
            when (atBoot) {
                true -> " It starts with the computer."
                false -> " It does not start with the computer."
                null -> ""
            },
        highlighted = SettingsRowStyle.isHighlighted("updates.core", mark),
        modifier = revealMark("updates.core"),
    )
}

// -------------------------------------------------------------------- about

/** Four facts, none of them a control. */
@Composable
fun ColumnScope.AboutPage(store: AppStore, mark: String?) {
    val status by store.status.collectAsState()

    // This app's three facts, then the one about huginn: grouped by where
    // each comes from, as every other page now is.
    ScopeOf("about.version", store)
    SettingsReadOnlyRow(
        id = "about.version",
        title = "Version",
        value = store.updater.installedVersion,
        summary = "This app.",
        highlighted = SettingsRowStyle.isHighlighted("about.version", mark),
        modifier = revealMark("about.version"),
    )
    SettingsReadOnlyRow(
        id = "about.repo",
        title = "Source",
        value = "github.com/${store.updater.sourceRepo}",
        // ⚠ NEVER A SETTING. Where an installer may come from is a compile-time
        // constant on both clients by explicit security decision — a Settings
        // typo must not be able to move it.
        summary = "Where this app and its updates come from.",
        highlighted = SettingsRowStyle.isHighlighted("about.repo", mark),
        modifier = revealMark("about.repo"),
    )
    SettingsReadOnlyRow(
        id = "about.what-this-is",
        title = "What Huginn is",
        summary = "Your Claude Code sessions, which run on your own server, from any of your devices.",
        highlighted = SettingsRowStyle.isHighlighted("about.what-this-is", mark),
        modifier = revealMark("about.what-this-is"),
    )
    ScopeOf("about.host-version", store)
    SettingsReadOnlyRow(
        id = "about.host-version",
        title = "Huginn server",
        value = status?.appdVersion ?: "not answering",
        summary = "The version on your server. Its numbers are not the app's.",
        highlighted = SettingsRowStyle.isHighlighted("about.host-version", mark),
        modifier = revealMark("about.host-version"),
    )
}
