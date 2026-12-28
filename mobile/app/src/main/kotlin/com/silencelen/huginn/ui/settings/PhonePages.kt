package com.silencelen.huginn.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.silencelen.huginn.buddy.BuddyMay
import com.silencelen.huginn.buddy.PhoneBuddy
import com.silencelen.huginn.buddy.animationsOff
import com.silencelen.huginn.data.Alerts
import com.silencelen.huginn.data.ClientsInfo
import com.silencelen.huginn.data.ClaudeSettings
import com.silencelen.huginn.data.HeadroomSettings
import com.silencelen.huginn.data.ModelChoice
import com.silencelen.huginn.data.PushStatus
import com.silencelen.huginn.data.QuickActions
import com.silencelen.huginn.notify.BuddyCaller
import com.silencelen.huginn.notify.DeliveryCopy
import com.silencelen.huginn.ui.BuddyNow
import com.silencelen.huginn.ui.BuddyRuleWords
import com.silencelen.huginn.ui.HeadroomSettingsSection
import com.silencelen.huginn.ui.HuginnViewModel
import com.silencelen.huginn.ui.agoWordsMs
import com.silencelen.huginn.ui.buddy.BuddyRule
import com.silencelen.huginn.ui.buddy.BuddyRuleScope
import com.silencelen.huginn.ui.buddy.BuddyRulesPaper
import com.silencelen.huginn.ui.buddy.BuddyTownRow
import com.silencelen.huginn.ui.buddy.BuddyTownSheet
import com.silencelen.huginn.settings.SettingScope
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.Surface as SettingsSurface
import com.silencelen.huginn.settings.scopeOn
import kotlin.math.roundToInt

/**
 * The seven smaller drawers, and the two pieces of furniture every drawer is
 * built from.
 *
 * Each page takes only what it needs — that is the point of the exercise. The
 * screen these replace was one 911-line composable behind a 41-parameter
 * signature, and the reason nobody could see it was getting crowded is that
 * there was nowhere for a new setting to be crowded OUT of.
 *
 * ⚠ NO INLINE `titleMedium` HEADERS. The nine the old screen drew are deleted;
 * the drawer's own title is the heading. The one small label a page has says
 * where the rows under it are KEPT ([ScopeOf]).
 */

/**
 * Where the rows that follow are kept — on huginn for every app, or on this
 * phone alone — as the muted caption under which every phone page groups them.
 *
 * ⚠ IT NAMES A ROW, NOT A SCOPE (2026-10-23, the desktop's rule brought here).
 * The words are the catalog's ([SettingScope.heading] on the phone) for the
 * catalog's answer about [firstId], so a page cannot file a row under a scope
 * the catalog does not give it, and the two clients use the same words. It
 * replaced the captions this file used to write by hand: "From huginn" and
 * "From this phone" on Notifications, "Connection" and "Claude logins" on Host
 * & sign-in, which drew the same line in the same place. `PhoneScopeHeadingsTest`
 * walks the pages and checks every row against the caption above it.
 *
 * @param heading how it looks, for rows that lie on a paper of their own
 */
@Composable
fun ScopeOf(firstId: String, heading: @Composable (SettingScope) -> Unit = { SettingsScopeLabel(it, SettingsSurface.PHONE) }) {
    val item = SettingsCatalog.item(firstId) ?: return
    heading(item.scopeOn(SettingsSurface.PHONE))
}

/** The muted meta line. The same weight as the summaries, so it reads as one. */
@Composable
fun SettingsNote(text: String, modifier: Modifier = Modifier, maxLines: Int = 3) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

// ------------------------------------------------------------------- usage

/**
 * The arbiter's whole form, plus the one row that says where the NUMBERS are.
 *
 * The form itself is `:ui`'s and is dropped in verbatim — both clients offer the
 * same fields and refuse the same values, and the host validates them again and
 * answers in its own words. What this page owns is where it sits and that
 * account switching is rendered HERE and nowhere else.
 */
@Composable
fun UsagePage(
    settings: HeadroomSettings?,
    models: List<ModelChoice>,
    busy: Boolean,
    note: String?,
    onSave: (HeadroomSettings) -> Unit,
    onOpenStatus: () -> Unit,
    highlight: String?,
) {
    // Every rule here is kept on huginn: one caption for all of it.
    ScopeOf("usage.plan")
    SettingsNavRow(
        id = "usage.plan",
        title = "Plan usage",
        summary = "The live percentages, the windows and when they reset.",
        trailingText = "Status",
        onOpen = onOpenStatus,
        highlighted = SettingsRowStyle.isHighlighted("usage.plan", highlight),
    )
    Column(Modifier.padding(top = 8.dp)) {
        HeadroomSettingsSection(
            settings = settings,
            models = models,
            onSave = onSave,
            busy = busy,
            note = note,
        )
    }
}

// ------------------------------------------------------------------- chats

/**
 * What huginn types for you: the composer templates, and the wrap-up phrase.
 *
 * NEW ON THE PHONE. The templates are host-owned and this client has consumed
 * them since 3.0.1 without being able to change them — `w2-surface.md:583`
 * promised the editor and it was never built. The editor is the desktop's,
 * moved to `:ui` unchanged, so both clients now edit one set of words.
 *
 * Soft end is READ-ONLY on purpose: the phrase and the auto-end flag are the
 * host's, there is no route to write them, and a field whose Save can only 404
 * is worse than a fact.
 */
@Composable
fun ChatsPage(
    quickActions: QuickActions?,
    busy: Boolean,
    note: String?,
    onSaveQuickActions: (QuickActions) -> Unit,
    softEndPhrase: String?,
    softEndAuto: Boolean,
    highlight: String?,
    /**
     * The second door into Projects (delta §4: the bottom bar stays at four).
     * Null against a daemon with no projects route — a row whose only outcome is
     * a 404 is worse than no row.
     */
    onOpenProjects: (() -> Unit)? = null,
    projectCount: Int = 0,
    /**
     * The second door into Apps. Null against a daemon with neither `/v1/apps`
     * nor `/v1/consoles` — a row whose only outcome is a 404 is worse than no row.
     */
    onOpenApps: (() -> Unit)? = null,
    appCount: Int = 0,
    /**
     * The sessions account's Claude Code settings (appd 3.14.0). Null against a
     * daemon with no `/v1/settings/claude` — the row is gone, not greyed.
     */
    claudeSettings: ClaudeSettings? = null,
    onFastModeDefault: (Boolean) -> Unit = {},
) {
    // The wording, the phrase and the pages huginn hosts: all kept on huginn.
    ScopeOf("chats.soft-end")
    if (quickActions != null) {
        // NO SUMMARY. The editor immediately below carries the one blurb
        // (QUICK_ACTIONS_BLURB in `:ui`, shared with the desktop); a paraphrase of
        // it here printed the same sentence twice, two lines apart.
        SettingsReadOnlyRow(
            id = "chats.quick-actions",
            title = "Quick actions",
            highlighted = SettingsRowStyle.isHighlighted("chats.quick-actions", highlight),
        )
        Column(Modifier.padding(start = 8.dp)) {
            QuickActionsEditor(
                actions = quickActions,
                busy = busy,
                note = note,
                onSave = onSaveQuickActions,
            )
        }
    }
    SettingsReadOnlyRow(
        id = "chats.soft-end",
        title = "Soft end",
        value = if (softEndAuto) "ends itself" else "stays open",
        summary = softEndPhrase?.takeIf { it.isNotBlank() }
            ?: "The phrase huginn types to wind a session down. Held on the host.",
        highlighted = SettingsRowStyle.isHighlighted("chats.soft-end", highlight),
        modifier = Modifier.padding(top = 10.dp),
    )
    // HERE rather than under Devices: a project is a cluster of SESSIONS, and
    // this drawer is "Chats & sessions". Devices is about machines, which a
    // project has nothing to say about.
    onOpenProjects?.let { open ->
        SettingsNavRow(
            id = "chats.projects",
            title = "Projects",
            summary = "A cluster of sessions with roles: a lead sizes the work, proposes the " +
                "members, and you approve them before anything is started.",
            trailingText = if (projectCount == 0) "none" else "$projectCount",
            onOpen = open,
            highlighted = SettingsRowStyle.isHighlighted("chats.projects", highlight),
            modifier = Modifier.padding(top = 10.dp),
        )
    }
    // HERE for the same reason Projects is: an app is a thing the HOST serves,
    // and Devices is about machines. The card on Status is the other door; this
    // one exists so search can find the page at all — including by the word it
    // used to be called.
    onOpenApps?.let { open ->
        SettingsNavRow(
            id = "chats.apps",
            title = "Apps",
            summary = "The pages huginn hosts itself — whether each one answers, and whether " +
                "this phone can reach it.",
            trailingText = if (appCount == 0) "none" else "$appCount",
            onOpen = open,
            highlighted = SettingsRowStyle.isHighlighted("chats.apps", highlight),
            modifier = Modifier.padding(top = 10.dp),
        )
    }
    // The one Claude Code setting the daemon writes for the sessions account.
    // Written straight through: the switch shows the daemon's answer, never a
    // local flip, so two phones cannot disagree about it.
    claudeSettings?.let { cs ->
        SettingsToggleRow(
            id = "chats.fast-default",
            title = "Fast mode by default for new sessions",
            checked = cs.fastModeDefault,
            onCheckedChange = onFastModeDefault,
            summary = "Whether a session starts in Claude Code's fast mode. A session can still turn it on or off for itself.",
            highlighted = SettingsRowStyle.isHighlighted("chats.fast-default", highlight),
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

// ------------------------------------------------------------------ notify

/**
 * What "Message me when a session needs me" will actually use, in words: push
 * when huginn holds a push credential, its alert relay when it has one, both,
 * or neither (and then the switch is off-limits, with the reason).
 */
internal fun hostAlertsSummary(al: Alerts): String {
    val relay = al.channel != "none"
    val how = when {
        al.pushConfigured && relay -> "as a push notification, and over huginn's alert relay when push does not get through"
        al.pushConfigured -> "as a push notification"
        relay -> "over huginn's alert relay"
        else -> return "huginn has no way to reach this phone with the app closed: push is not set up on " +
            "huginn, and it has no alert relay."
    }
    return "Sent by huginn $how, so it reaches you with this app closed. Also tells you when a long " +
        "chat finishes." + (if (al.delivered > 0) " ${al.delivered} sent so far." else "")
}

/**
 * Two mechanisms, named as two groups, because they were two switches one word
 * apart with nothing saying they were different things.
 *
 * Under "On huginn" is the host reaching you — by push, and over its alert relay
 * when one is set up — with this app closed, which is most of the time, so it is
 * listed first; it is set on huginn, so every app sees the same switch. Under
 * "This phone" is this client's own notifications, which need Android's
 * permission, an exemption from Doze, and either a push or a background check to
 * carry them. The two captions were "From huginn" and "From this phone" until
 * every page said where its settings are kept ([ScopeOf]); the split is the same.
 */
@Composable
fun NotifyPage(
    alerts: Alerts?,
    onAlertsEnabled: (Boolean) -> Unit,
    onAlertsMode: (String) -> Unit,
    notifyEnabled: Boolean,
    onNotifyEnabled: (Boolean) -> Unit,
    watchEnabled: Boolean,
    onWatchEnabled: (Boolean) -> Unit,
    health: HuginnViewModel.DeliveryHealth,
    push: PushStatus?,
    clients: ClientsInfo?,
    nowMs: Long,
    onRequestDozeExemption: () -> Unit,
    onRefreshDelivery: () -> Unit,
    notificationsAllowed: Boolean,
    onRequestNotifications: () -> Unit,
    onOpenSystemNotificationSettings: () -> Unit,
    highlight: String?,
) {
    alerts?.let { al ->
        ScopeOf("notify.host-alerts")
        SettingsToggleRow(
            id = "notify.host-alerts",
            title = "Message me when a session needs me",
            summary = hostAlertsSummary(al),
            checked = al.enabled,
            onCheckedChange = onAlertsEnabled,
            enabled = al.pushConfigured || al.channel != "none",
            highlighted = SettingsRowStyle.isHighlighted("notify.host-alerts", highlight),
        )
        if (al.enabled && al.channel != "none") {
            // Fallback is the default and the recommendation: both channels firing
            // for one event teaches you to dismiss without reading, and then the
            // one that mattered is gone too.
            SettingsToggleRow(
                id = "notify.host-alerts-mode",
                title = "Only when the app is out of contact",
                summary = when {
                    al.mode == "always" ->
                        "Off, so every alert arrives twice — once in the app and once over huginn's alert relay."
                    al.appOnline ->
                        "On. huginn can see this phone checking in, so the relay stays quiet and " +
                            "the app notifies you."
                    else ->
                        "On. huginn has not heard from this phone recently, so its alert relay is " +
                            "carrying alerts."
                },
                checked = al.mode != "always",
                onCheckedChange = { onAlertsMode(if (it) "fallback" else "always") },
                highlighted = SettingsRowStyle.isHighlighted("notify.host-alerts-mode", highlight),
            )
        }
    }

    ScopeOf("notify.device-watch")
    SettingsToggleRow(
        id = "notify.device-watch",
        title = "Tell me when a session needs me",
        summary = "Checks huginn on a schedule, including while the phone is asleep, and notifies " +
            "when a session starts waiting for an answer. The cadence and when it last ran are " +
            "under Delivery below.",
        checked = notifyEnabled,
        onCheckedChange = onNotifyEnabled,
        highlighted = SettingsRowStyle.isHighlighted("notify.device-watch", highlight),
    )
    if (!notifyEnabled) return

    // The SAME catalog id as the row above it: the catalog holds one item for
    // both controls (inventory 19 and 20) because they are one setting with a
    // coarse and a fine step, and a shell must not draw an id the catalog does
    // not own. The highlight stays on the parent so an arrival marks one row.
    SettingsToggleRow(
        id = "notify.device-watch",
        title = "Watch continuously",
        summary = if (watchEnabled)
            "Alerts arrive within seconds while the phone is awake. Android requires a quiet " +
                "ongoing notification, and it shows what huginn is doing."
        else
            "Off, so alerts wait for the 10-minute check rather than arriving at once. " +
                "Nothing is missed either way.",
        checked = watchEnabled,
        onCheckedChange = onWatchEnabled,
    )

    // The part that decides whether any of the above works while the phone
    // sleeps, and the part that used to be invisible: without the allowlist entry
    // Android suspends this app's network during Doze, so the check still fires
    // and reaches nothing — a failure indistinguishable from no check at all.
    if (!health.dozeExempt) {
        SettingsActionRow(
            id = "notify.background",
            title = "Allow background use",
            summary = "Android is allowed to put this app to sleep. When it does, the checks still " +
                "run but cannot reach huginn — this is the usual reason notifications stop " +
                "arriving overnight.",
            actionLabel = "Allow",
            onAction = onRequestDozeExemption,
            highlighted = SettingsRowStyle.isHighlighted("notify.background", highlight),
        )
    } else {
        SettingsReadOnlyRow(
            id = "notify.background",
            title = "Background use",
            value = "allowed",
            summary = "Exempt from battery optimisation, so checks keep working while the phone is asleep.",
            highlighted = SettingsRowStyle.isHighlighted("notify.background", highlight),
        )
    }

    if (!notificationsAllowed) {
        SettingsReadOnlyRow(
            id = "notify.permission",
            title = "Android permission",
            value = "blocked",
            summary = "Android is blocking notifications for this app, so none will arrive.",
            highlighted = SettingsRowStyle.isHighlighted("notify.permission", highlight),
        )
        Row(
            Modifier.padding(start = 8.dp, top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(onClick = onRequestNotifications) { Text("Allow") }
            OutlinedButton(onClick = onOpenSystemNotificationSettings) { Text("System settings") }
        }
    } else {
        SettingsReadOnlyRow(
            id = "notify.permission",
            title = "Android permission",
            value = "allowed",
            highlighted = SettingsRowStyle.isHighlighted("notify.permission", highlight),
        )
    }

    // Push before the counts, because when it is working the numbers stop
    // mattering much: FCM reaches a sleeping phone in seconds where the alarm
    // below takes up to ten minutes.
    push?.let { ps ->
        val registered = ps.devices.isNotEmpty()
        SettingsReadOnlyRow(
            id = "notify.delivery",
            title = "Delivery",
            value = when {
                ps.configured && registered -> "push"
                ps.configured -> "not registered"
                else -> "check only"
            },
            summary = when {
                ps.configured && registered ->
                    "huginn sends straight to this phone through Google, which arrives in seconds " +
                        "even while it is asleep."
                ps.configured ->
                    "huginn can push, but this phone has not registered yet. It registers itself " +
                        "on start — check the token in Host & sign-in."
                else ->
                    "Push is not set up on huginn, so alerts arrive on the 10-minute check, or " +
                        "over huginn's alert relay if it has one."
            },
            highlighted = SettingsRowStyle.isHighlighted("notify.delivery", highlight),
        )
    }
    Column(Modifier.padding(start = 8.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        push?.let { ps ->
            // ⚠ ONE SENTENCE PAIR, AND THE WORDS LIVE IN :core. This was three
            // notes — a bare host lifetime, the tally, and a re-baseline remark
            // below both — so the two unlabelled totals invited a subtraction
            // that says a perfect delivery path dropped 404 pushes. See
            // [DeliveryCopy.pushCounts]. ARRIVED, not received: PushTally clamps
            // the stored tally so this can never read "1274 of 916".
            DeliveryCopy.pushCounts(
                arrived = health.pushesArrived,
                sent = health.pushesSent,
                missing = health.pushesMissing,
                lifetime = ps.pushed.toLong(),
                rebaselined = health.pushRebaselined,
            ).forEach { SettingsNote(it) }
        }
        // Two witnesses. The app's own record can only be written while the app is
        // alive, so it cannot testify about the hours that matter; huginn's was
        // taken by a machine that never slept.
        SettingsNote("This app last reached huginn ${witnessWords(health.lastContactAt, nowMs)}")
        // ONE SENTENCE for the schedule AND the last run. They used to be two,
        // several lines apart — "Checks huginn about every 10 minutes" above
        // "Background check last ran 7h ago" — and printed together they read as
        // one of the two lying, with no way to tell which. Both are true: Android
        // defers the alarm, which DeliveryCopy.cadence now says out loud.
        SettingsNote(DeliveryCopy.cadence(health.heartbeatIntervalMs, health.lastAlarmAt, nowMs))
        clients?.clients?.firstOrNull()?.let { c ->
            SettingsNote(
                "huginn last heard from this phone " +
                    (agoWordsMs(nowMs - c.ageSeconds * 1000L, nowMs).ifBlank { "just now" }) +
                    (c.kind?.let { " ($it)" } ?: "") + " · ${c.checkIns} check-ins",
            )
        }
        if (health.lastError.isNotBlank()) {
            // ⚠ THE DAEMON'S ADDRESS NEVER REACHES THIS SCREEN. The raw Ktor
            // message carried it — "[url=http://…:8787/v1/watch]" — onto a page
            // that gets screenshotted. DeliveryCopy.trouble maps the failure to
            // household words and scrubs anything address-shaped out of what is
            // left.
            SettingsNote(
                "Last failure ${witnessWords(health.lastErrorAt, nowMs)}: " +
                    DeliveryCopy.trouble(health.lastError),
            )
        }
        OutlinedButton(onClick = onRefreshDelivery, modifier = Modifier.padding(top = 6.dp)) {
            Text("Refresh")
        }
    }
}

/** "4 minutes ago", or "never" for a zero — a 0 stamp means it has not happened. */
internal fun witnessWords(atMs: Long, nowMs: Long): String =
    if (atMs <= 0L) "never" else agoWordsMs(atMs, nowMs).ifBlank { "just now" }

// ----------------------------------------------------------------- devices

/**
 * One row, and that is the finding.
 *
 * Everything else the desktop keeps here — enrolment, scope, the work folder,
 * the claude path, local-AI serving — is a MACHINE's decision about itself, and
 * this phone is not one of those machines. What it has is the way in.
 */
@Composable
fun DevicesPage(deviceCount: Int, servingCount: Int, onOpenFleet: () -> Unit, highlight: String?) {
    ScopeOf("devices.fleet")
    SettingsNavRow(
        id = "devices.fleet",
        title = "Machines",
        summary = "Your PC, a server, a build box. A machine offers ITSELF and decides what it " +
            "will allow — this phone can see them, start work on one, and withdraw an enrolment.",
        trailingText = when {
            deviceCount == 0 && servingCount == 0 -> "none"
            servingCount > 0 -> "$deviceCount · $servingCount serving"
            else -> "$deviceCount"
        },
        onOpen = onOpenFleet,
        highlighted = SettingsRowStyle.isHighlighted("devices.fleet", highlight),
    )
}

// ----------------------------------------------------------------- privacy

/**
 * The two irreversible local things, and the sentence nobody can find when they
 * want it.
 *
 * Sign out is NOT here — it is beside the account it signs out of, in *Host &
 * sign-in*, which is the same-verb-one-control rule.
 */
@Composable
fun PrivacyPage(
    appLock: Boolean,
    appLockAvailable: Boolean,
    onAppLock: (Boolean) -> Unit,
    onLockNow: () -> Unit,
    highlight: String?,
) {
    ScopeOf("privacy.app-lock")
    SettingsToggleRow(
        id = "privacy.app-lock",
        title = "Lock the app",
        summary = if (!appLockAvailable)
            "Needs a screen lock on this phone first — there is nothing to unlock with."
        else
            "Ask for fingerprint, face or the device PIN when opening the app after it has been " +
                "away for a minute, and keep huginn out of the recents preview. This app is a " +
                "hand on huginn; an unlocked phone passed to someone should not include it.",
        checked = appLock,
        onCheckedChange = onAppLock,
        enabled = appLockAvailable,
        highlighted = SettingsRowStyle.isHighlighted("privacy.app-lock", highlight),
    )
    // Proof on demand. The lock's normal trigger is time away, which makes "is it
    // even on?" unanswerable by looking — the first version's silent failure sat
    // unnoticed behind exactly that.
    if (appLock && appLockAvailable) {
        SettingsActionRow(
            id = "privacy.lock-now",
            title = "Lock now",
            summary = "Locks huginn immediately instead of waiting for the next time it is opened.",
            actionLabel = "Lock",
            onAction = onLockNow,
            highlighted = SettingsRowStyle.isHighlighted("privacy.lock-now", highlight),
        )
    }
    SettingsReadOnlyRow(
        id = "privacy.token",
        title = "What the token is",
        summary = "The bearer is kept in this app's own storage, which no other app can read. " +
            "Anyone holding it can do everything this app can do — read every transcript, type " +
            "into every session, start work on every enrolled machine. It is not a password for " +
            "an account; it is the key to the host.",
        highlighted = SettingsRowStyle.isHighlighted("privacy.token", highlight),
    )
}

// ------------------------------------------------------------------- buddy

/** From this height of the screen on, in dp, the search for a town has its title. A phone on its side needs the room for the towns. */
private const val TITLED_FROM = 480

/**
 * How the buddy lives with somebody on this phone: one sheet of paper ([BuddyRulesPaper]), the same on this page and over the app in the
 * buddy's own world.
 *
 * @param away puts it away. Null: it lies on this page.
 */
@Composable
fun HowItLives(buddy: PhoneBuddy, may: BuddyMay, highlight: String?, away: (() -> Unit)? = null) {
    val state by buddy.keeper.state.collectAsState()
    val now = buddyNow(buddy)
    val looksOut by buddy.looksOut.collectAsState()
    val calls by buddy.calls.collectAsState()
    val sounds by buddy.sounds.collectAsState()
    @Composable
    fun Rule(id: String, name: String, line: String, on: Boolean, whyNot: String? = BuddyRuleWords.whyNot(now), onChange: (Boolean) -> Unit) =
        BuddyRule(id, name, line, on, onChange, now.still, whyNot = whyNot, sought = SettingsRowStyle.isHighlighted(id, highlight))
    BuddyRulesPaper(now.still, away = away) {
        ScopeOf("buddy.shown") { BuddyRuleScope(it, SettingsSurface.PHONE) }
        Rule(id = "buddy.shown", BuddyRuleWords.IN_APP, BuddyRuleWords.inApp(now.shown), now.shown, whyNot = null, onChange = may.show)
        Rule(id = "buddy.looks-out", BuddyRuleWords.LOOKS_OUT, BuddyRuleWords.looksOut(looksOut), looksOut, BuddyRuleWords.whyNoLooks(now), may.lookOut)
        Rule(id = "buddy.calls", BuddyRuleWords.CALLS, BuddyRuleWords.calls(calls), calls, BuddyRuleWords.whyNoCalls(now), may.call)
        Rule(id = "buddy.sounds", BuddyRuleWords.SOUNDS, BuddyRuleWords.sounds(sounds, phone = true), sounds, onChange = may.sound)
        // The one of these that is not this phone's own: the garden is the same in every app, and so is its town.
        if (state.takesTown != false) {
            ScopeOf("buddy.town") { BuddyRuleScope(it, SettingsSurface.PHONE) }
            BuddyTownRow(id = "buddy.town", state, onOpen = buddy.town::open, highlighted = SettingsRowStyle.isHighlighted("buddy.town", highlight))
        }
    }
    // Its search is the app's, and comes up where it has been called for: from the sheet that lies over this page, if there is one.
    if (state.takesTown != false && (away != null || !buddy.rules.open)) {
        BuddyTownSheet(buddy.town, state, titled = LocalConfiguration.current.screenHeightDp >= TITLED_FROM)
    }
}

/** How it is with the buddy on this phone. */
@Composable
internal fun buddyNow(buddy: PhoneBuddy): BuddyNow {
    val context = LocalContext.current
    // Both are said in the settings of Android, and nobody tells the app of that: it is asked for whenever somebody comes back.
    var calls by remember { mutableStateOf(BuddyCaller.canCall(context)) }
    var still by remember { mutableStateOf(animationsOff(context)) }
    LifecycleResumeEffect(context) {
        calls = BuddyCaller.canCall(context)
        still = animationsOff(context)
        onPauseOrDispose { }
    }
    return BuddyNow(
        shown = buddy.shown.collectAsState().value != false, egg = buddy.keeper.state.collectAsState().value.inEgg == true, still = still,
        notified = buddy.notified.collectAsState().value && calls,
    )
}

// -------------------------------------------------------------- appearance

/**
 * Nearly empty, and that is the finding rather than a gap to fill.
 *
 * Terminal text size finally gets a home: it has been editable only by pinching
 * the live pane, which is a gesture nobody discovers and cannot be used at all
 * on a session you are not looking at. NO THEME PICKER — the theme is hardcoded
 * in both shells and a picker is a feature, not a reorganisation.
 */
@Composable
fun AppearancePage(
    fontScale: Float,
    onFontScale: (Float) -> Unit,
    highlight: String?,
) {
    var live by remember(fontScale) { mutableFloatStateOf(fontScale) }
    ScopeOf("appearance.terminal-text-size")
    SettingsReadOnlyRow(
        id = "appearance.terminal-text-size",
        title = "Terminal text size",
        value = "${live.roundToInt()} sp",
        summary = "How big the session pane's text is. Pinching the pane changes the same setting.",
        highlighted = SettingsRowStyle.isHighlighted("appearance.terminal-text-size", highlight),
    )
    Row(
        Modifier.widthIn(max = SettingsRowStyle.ROW_MAX_WIDTH).fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Slider(
            value = live,
            // The same bounds the pinch gesture is clamped to, so the two cannot
            // disagree about what is legal.
            valueRange = 5.5f..22f,
            onValueChange = { live = it },
            onValueChangeFinished = { onFontScale(live) },
            modifier = Modifier.weight(1f),
        )
        Text(
            "${live.roundToInt()} sp",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ------------------------------------------------------------------- about

@Composable
fun AboutPage(appVersion: String, appdVersion: String?, repo: String, highlight: String?) {
    // This phone's three facts, then the one about huginn: grouped by where each
    // comes from, as every other page is.
    ScopeOf("about.version")
    SettingsReadOnlyRow(
        id = "about.version",
        title = "Version",
        value = appVersion.ifBlank { "—" },
        // The app and the daemon version INDEPENDENTLY — "app 3.1.0 beside appd
        // 3.0.5" is a correct, ordinary state, and a screen showing only one
        // number reads as the other's to anyone who has not internalised that.
        summary = "This app.",
        highlighted = SettingsRowStyle.isHighlighted("about.version", highlight),
    )
    SettingsReadOnlyRow(
        id = "about.repo",
        title = "Source",
        value = "github.com/$repo",
        summary = "Where this app's source and its releases live.",
        highlighted = SettingsRowStyle.isHighlighted("about.repo", highlight),
    )
    SettingsReadOnlyRow(
        id = "about.what-this-is",
        title = "What huginn is",
        summary = "A front end for Claude Code sessions running on your own machine. Chats are " +
            "headless turns in huginn's working directory; sessions are the real tmux sessions, " +
            "so one you open here is the same one your laptop attaches to.",
        highlighted = SettingsRowStyle.isHighlighted("about.what-this-is", highlight),
    )
    ScopeOf("about.host-version")
    SettingsReadOnlyRow(
        id = "about.host-version",
        title = "Host version",
        value = appdVersion?.takeIf { it.isNotBlank() } ?: "not answering",
        summary = "The huginn daemon this app is talking to. It versions separately from the app.",
        highlighted = SettingsRowStyle.isHighlighted("about.host-version", highlight),
    )
}
