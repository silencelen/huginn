package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.window.isTraySupported
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.TerminalLaunch
import com.silencelen.huginn.desktop.core.CoreSetup
import com.silencelen.huginn.desktop.desk.DeskAble
import com.silencelen.huginn.desktop.ui.common.PaneScrollbar
import com.silencelen.huginn.desktop.ui.settings.AboutPage
import com.silencelen.huginn.desktop.ui.settings.AppearancePage
import com.silencelen.huginn.desktop.ui.settings.ChatsPage
import com.silencelen.huginn.desktop.ui.settings.DevicesPage
import com.silencelen.huginn.desktop.ui.settings.HostPage
import com.silencelen.huginn.desktop.ui.settings.HowItLives
import com.silencelen.huginn.desktop.ui.settings.NotifyPage
import com.silencelen.huginn.desktop.ui.settings.PrivacyPage
import com.silencelen.huginn.desktop.ui.settings.LocalSettingsReveal
import com.silencelen.huginn.desktop.ui.settings.SettingsFacts
import com.silencelen.huginn.desktop.ui.settings.SettingsPaneState
import com.silencelen.huginn.desktop.ui.settings.SettingsSummaries
import com.silencelen.huginn.desktop.ui.settings.UpdatesPage
import com.silencelen.huginn.desktop.ui.settings.UsagePage
import com.silencelen.huginn.desktop.ui.settings.buddyNow
import com.silencelen.huginn.desktop.ui.settings.desktopProbe
import com.silencelen.huginn.desktop.ui.settings.rememberSettingsReveal
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.Surface as SettingsSurface
import com.silencelen.huginn.ui.BuddyRuleWords
import com.silencelen.huginn.ui.settings.SettingsCategoryPage
import com.silencelen.huginn.ui.settings.SettingsListPane
import com.silencelen.huginn.ui.settings.SettingsScaffoldRules
import com.silencelen.huginn.ui.settings.SettingsSearchField

/**
 * Settings, as the app's own list-plus-detail: ten drawers on the left, one page
 * at a time on the right.
 *
 * WHAT THIS REPLACED. One 1200-line composable drawing eleven `SectionHeader`
 * bands down a single scroll — 82 interactive controls and ~54 read-only rows
 * between the two clients, with account switching rendered three times in three
 * vocabularies and six settings-shaped controls living outside Settings
 * altogether. The owner's words: *"we keep adding different options / sections
 * and now it not only is crowded but the UI is hard to navigate."* A flat screen
 * cannot be told it is getting crowded; a catalog can, and `:core` holds it.
 *
 * WHY TWO ENTRY POINTS RATHER THAN ONE TWO-PANE COMPOSABLE. `:ui`'s
 * [com.silencelen.huginn.ui.settings.SettingsScaffold] can draw both halves and
 * the phone uses it that way. This shell does not, because its list pane is not a
 * column in a Row — it is the animated, clipped pane behind the seam, with the
 * notch, `Ctrl+B`, the persisted width and the under-700dp fold all hanging off
 * it. Drawing a SECOND two-pane idiom inside the first would mean Settings had a
 * seam that did nothing and a notch that hid the wrong thing. So [SettingsNavPane]
 * goes where every other list goes, [SettingsView] goes where every other detail
 * goes, [Splitter.showsList] says Settings has a list, and the narrow-window
 * collapse to list→detail arrives for free.
 *
 * WHAT THEY SHARE is [SettingsPaneState], held by the shell above both: the
 * selected drawer (written through to the settings file), the search query, and
 * the arrival mark a search hit leaves on one row.
 */

/**
 * The detail pane: one category's page.
 *
 * Also the pane that LOADS — it is composed for `View.SETTINGS` at every window
 * width, while the list is not (a narrow window folds it away), so an effect
 * living in the list would never run for the reader who most needs the summary.
 */
@Composable
fun SettingsView(store: AppStore, state: SettingsPaneState) {
    LaunchedEffect(store) {
        // `/v1/status` ALONE, not [AppStore.refreshStatus]: this only wants the
        // shelf that says whether the host has quick actions, a soft-end phrase
        // and which appd it is, and the full refresh drags `/v1/usage` behind it,
        // which walks every transcript on the host.
        store.refreshStatusShelf()
        state.loadAccounts(store)
    }
    // Hidden on this computer the buddy is not followed, nor in a window with no room for it. Its town is here all the same.
    val connected by store.watchConnected.collectAsState()
    val unseen = store.buddy.state.collectAsState().value.view == null
    LaunchedEffect(store, connected, unseen) { store.buddy.glance() }

    val facts = settingsFacts(store, state)
    val shown = SettingsScaffoldRules.shown(desktopProbe(facts), SettingsSurface.DESKTOP, state.query)
    // The remembered drawer, unless it stopped existing — a daemon that answered
    // /v1/headroom on Monday and 404s on Tuesday must not strand the pane on an
    // empty page.
    val landing = SettingsScaffoldRules.landing(shown, state.selected)
    val category = landing?.let { SettingsCatalog.category(it) } ?: return

    val storageOpen by store.storageOpen.collectAsState()
    val scroll = rememberPlace(state, if (category.id == "updates" && storageOpen) "storage" else category.id)
    DisposableEffect(state) { onDispose { state.closed() } }
    // ⚠ D-23. THE MARK IS HOISTED so the reveal can be keyed on it. A search hit
    // already decides which row matched and already tells this page to mark it;
    // what nothing did was move the pane to it. See [SettingsReveal].
    val mark = state.markFor(category.id)
    val reveal = rememberSettingsReveal(mark, state.arrival, scroll)
    Box(
        Modifier.fillMaxSize()
            // The scrolling pane's own top, which is the other half of the sum:
            // the row reports where it landed, this says where "the top of the
            // page" is, and the difference is how far to scroll.
            .onGloballyPositioned { reveal.anchorPane(it.positionInRoot().y) },
    ) {
        CompositionLocalProvider(LocalSettingsReveal provides reveal) {
            // Leaving the Updates drawer closes its sub-page, so coming back lands on the drawer.
            LaunchedEffect(category.id) { if (category.id != "updates") store.openStorage(false) }
            if (category.id == "updates" && storageOpen) {
                val scope = rememberCoroutineScope()
                SettingsCategoryPage(
                    title = com.silencelen.huginn.ui.CleanupWords.TITLE,
                    blurb = "What fills the server's disk, what it cleaned on its own, and what waits for your approval.",
                    scroll = scroll,
                ) {
                    TextButton(onClick = { store.openStorage(false) }) { Text("Back to ${category.title}") }
                    com.silencelen.huginn.ui.ServerStoragePage(
                        controller = store.cleanup,
                        nowMs = System.currentTimeMillis(),
                        onReview = { scope.launch { store.reviewStorageWithClaude() } },
                    )
                }
            } else SettingsCategoryPage(title = category.title, blurb = category.blurb, scroll = scroll) {
                when (category.id) {
                    "host" -> HostPage(store, mark)
                    "usage" -> UsagePage(store, mark)
                    "chats" -> ChatsPage(store, mark)
                    "notify" -> NotifyPage(store, mark)
                    "buddy" -> HowItLives(store, mark)
                    "devices" -> DevicesPage(store, mark)
                    "privacy" -> PrivacyPage(store, mark)
                    "appearance" -> AppearancePage(store, mark)
                    "updates" -> UpdatesPage(store, mark)
                    "about" -> AboutPage(store, mark)
                }
            }
        }
        // The pane whose content most often runs off the bottom with nothing
        // saying so — now on the page's own scroll state rather than a second one.
        PaneScrollbar(scroll)
    }
}

/**
 * The scroll of one page of the settings, where it was when somebody left it: another page has another place, and none of them is lost by
 * a look at a conversation.
 *
 * What a page shows comes in bit by bit, so at first it can be too short for that place: they are taken there as soon as it is long enough,
 * unless they have scrolled by then.
 */
@Composable
private fun rememberPlace(state: SettingsPaneState, page: String): ScrollState {
    val was = remember(page) { state.placeOf(page) }
    val scroll = remember(page) { ScrollState(was) }
    val there = remember(page) { booleanArrayOf(was == 0) }
    LaunchedEffect(page) {
        if (there[0]) return@LaunchedEffect
        val moved = snapshotFlow { (scroll.maxValue.takeIf { it < Int.MAX_VALUE } ?: 0) to scroll.isScrollInProgress }.first { (end, moves) -> moves || end >= was }.second
        if (!moved) scroll.scrollTo(was)
        there[0] = true
    }
    DisposableEffect(page) { onDispose { state.leftAt(page, if (there[0]) scroll.value else was) } }
    return scroll
}

/**
 * The list pane: the search field, then the drawers — or, once something is
 * typed, the matches across all of them.
 */
@Composable
fun SettingsNavPane(store: AppStore, state: SettingsPaneState) {
    val facts = settingsFacts(store, state)
    val shown = SettingsScaffoldRules.shown(desktopProbe(facts), SettingsSurface.DESKTOP, state.query)

    Column(Modifier.fillMaxSize()) {
        SettingsSearchField(state.query, { state.query = it })
        SettingsListPane(
            shown = shown,
            selected = SettingsScaffoldRules.landing(shown, state.selected),
            summaryOf = { SettingsSummaries.of(it.id, facts) },
            onOpenCategory = state::open,
            onOpenHit = state::openHit,
        )
    }
}

/**
 * Everything the list needs to know about the live world, collected once per
 * pane from flows the store already keeps.
 *
 * The two that are NOT already kept — the signed-in account and the saved logins
 * — are fetched once into [SettingsPaneState] rather than re-fetched here, so
 * the two panes cannot ask the daemon the same question twice per frame.
 */
@Composable
internal fun settingsFacts(store: AppStore, state: SettingsPaneState): SettingsFacts {
    val status by store.status.collectAsState()
    val headroom by store.headroom.collectAsState()
    val devices by store.devices.collectAsState()
    val route by store.route.collectAsState()
    val token by store.settings.tokenState.collectAsState()
    val present by store.presence.present.collectAsState()
    val notifyEnabled by store.settings.notifyEnabled.collectAsState(initial = true)
    val closeToTray by store.settings.closeToTray.collectAsState()
    val deviceEnabled by store.settings.deviceEnabled.collectAsState()
    val deviceScope by store.settings.deviceScope.collectAsState()
    val update by store.updater.state.collectAsState()
    val via by store.viaCoreState.collectAsState()
    val apps by store.appsAvailable.collectAsState()
    val projects by store.projectsAvailable.collectAsState()
    val claudeSettings by store.claudeSettingsAvailable.collectAsState()
    val buddyOffered by store.buddyOffered.collectAsState()
    val buddy by store.buddy.state.collectAsState()
    val buddyNow = buddyNow(store)
    // Where nothing moves it goes out onto the desktop only to tell something.
    val buddyComes = !buddyNow.still || store.settings.buddyTells.collectAsState().value
    // Asked of the disk when the core's tray comes or goes, as the Appearance
    // page itself asks it: the same answer behind the row and behind the hit.
    val coreTray by store.coreDevice.coreTray.collectAsState()
    val coreInstalled = remember(coreTray) { CoreSetup.installedBinary() != null }

    return SettingsFacts(
        account = state.account,
        savedAccounts = state.savedAccounts,
        status = status,
        headroom = headroom,
        devices = devices,
        route = route,
        tokenSet = token.isNotBlank(),
        viaCore = via != null,
        present = present,
        notifyEnabled = notifyEnabled,
        closeToTray = closeToTray,
        theme = store.settings.theme.collectAsState().value,
        textSize = store.settings.textSize.collectAsState().value,
        traySupported = isTraySupported,
        deviceEnabled = deviceEnabled,
        update = update,
        installedVersion = store.updater.installedVersion,
        deviceScope = deviceScope,
        coreInstalled = coreInstalled,
        appsAvailable = apps == true,
        projectsAvailable = projects == true,
        terminalChoice = TerminalLaunch.offersChoice(),
        claudeSettingsAvailable = claudeSettings == true,
        buddyOffered = buddyOffered,
        buddyTown = buddy.takesTown,
        buddyShown = buddyNow.shown,
        buddyWalks = store.settings.buddyWalks.collectAsState().value && BuddyRuleWords.whyNoWalks(buddyNow) == null,
        buddyDesk = store.settings.buddyDesk.collectAsState().value == true && store.deskBuddy.able == DeskAble.YES && BuddyRuleWords.whyNoDesk(buddyNow) == null && buddyComes,
        buddySounds = store.settings.buddySounds.collectAsState().value,
    )
}
