package com.silencelen.huginn.desktop.ui.settings

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.silencelen.huginn.settings.TextSize
import com.silencelen.huginn.settings.ThemeChoice
import com.silencelen.huginn.data.Account
import com.silencelen.huginn.data.Device
import com.silencelen.huginn.data.Headroom
import com.silencelen.huginn.data.SavedAccount
import com.silencelen.huginn.data.Status
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.update.UpdateState
import com.silencelen.huginn.settings.SettingsProbe
import com.silencelen.huginn.settings.SettingsSearch
import com.silencelen.huginn.ui.BuddyRuleWords
import com.silencelen.huginn.ui.HeadroomRules
import com.silencelen.huginn.ui.groupByMachine

/**
 * What the Settings list pane knows about the live world — the answers behind
 * every category's one-line summary, and behind the question "does this drawer
 * exist on this host at all".
 *
 * A PLAIN DATA CLASS, filled by the shell from flows it already collects, so the
 * two decisions that used to be made inline in a 1200-line scroll are now
 * functions with inputs: [desktopProbe] decides what is REACHABLE and
 * [SettingsSummaries] decides what each drawer SAYS. Both are pure and both are
 * asserted, which is the only way a summary line that quietly reads the wrong
 * number gets caught — it is drawn at 11sp under a title, where nobody proofreads
 * it, and "2 saved accounts" over one account never throws.
 */
data class SettingsFacts(
    val account: Account? = null,
    val savedAccounts: List<SavedAccount> = emptyList(),
    val status: Status? = null,
    val headroom: Headroom? = null,
    val devices: List<Device> = emptyList(),
    val route: String = "",
    val tokenSet: Boolean = false,
    /** huginn core carries this app's link and holds the token (docs/design/desktop-via-core.md). */
    val viaCore: Boolean = false,
    /** This window has been attended recently — the other half of "claiming". */
    val present: Boolean = false,
    val notifyEnabled: Boolean = true,
    val closeToTray: Boolean = true,
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val textSize: Int = TextSize.USUAL,
    /**
     * Whether this machine HAS a system tray. `Main.kt` has always consulted it
     * (`if (closeToTray && isTraySupported) hide else quit()`); the summary and
     * the row copy did not, so a box with no tray read "close to tray on" over a
     * window that quits when you close it.
     */
    val traySupported: Boolean = true,
    val deviceEnabled: Boolean = false,
    val update: UpdateState = UpdateState.Idle,
    val installedVersion: String = "",
    /** The scope this machine takes work in (`look` | `work` | `own`): Work alone has a folder. */
    val deviceScope: String = "",
    /** huginn core is installed here, so its tray icon has a switch. */
    val coreInstalled: Boolean = false,
    /** The host serves its Apps page — the rail's own answer, `AppStore.appsAvailable`. */
    val appsAvailable: Boolean = false,
    /** The host serves projects — `AppStore.projectsAvailable`. */
    val projectsAvailable: Boolean = false,
    /** This OS has more than one terminal to open a session in (`TerminalLaunch.offersChoice`). */
    val terminalChoice: Boolean = false,
    /** The host serves `/v1/settings/claude` (appd 3.14.0) — `AppStore.claudeSettingsAvailable`. */
    val claudeSettingsAvailable: Boolean = false,
    /** There is a buddy to show or hide — `AppStore.buddyOffered`. */
    val buddyOffered: Boolean = false,
    /** Its garden can have a town — `BuddyState.takesTown`. Null: the host has not said yet. */
    val buddyTown: Boolean? = null,
    /** How it lives in this window and out of it, as that is in effect. */
    val buddyShown: Boolean = true,
    val buddyWalks: Boolean = true,
    val buddyDesk: Boolean = false,
    val buddySounds: Boolean = true,
)

/**
 * What this shell can reach, asked of the live world.
 *
 * ⚠ THE DAEMON IS THE GATE FOR MOST OF IT, and deliberately: quick actions, the
 * headroom tier, the fleet and the local-serve enrolment are all things the HOST
 * holds, so a client that drew their rows against a dead or pre-3.0 daemon would
 * be offering controls whose Save can only 404 — the "category that opens onto an
 * apology" the redesign exists to prevent.
 *
 * ⚠ AND THE LOCAL DRAWERS ARE NOT GATED ON IT, which is the honest half. Close to
 * tray, the keyboard sheet, the log path, `Copy diagnostics` and the updater are
 * facts about THIS computer, and the moment they matter most is the moment the
 * daemon is the thing that is broken. So an unreachable host leaves five drawers
 * — host, privacy, appearance, updates, about — rather than the catalog's
 * all-false three, because an all-false probe is not the same thing as this
 * shell's probe against a dead daemon.
 */
fun desktopProbe(f: SettingsFacts): SettingsProbe {
    // ONE question behind four fields: has this host answered at all. A client
    // that asked four different ways would show three quarters of a drawer while
    // the fourth quarter 404s.
    val hostAnswers = f.status != null
    return SettingsProbe(
        headroom = f.headroom != null,
        quickActions = f.status?.quickActions != null,
        alerts = hostAnswers,
        // The local-AI door enrols this machine AT the daemon (`LocalServe.enable`
        // takes the base URL and the token), so there is nothing to set up
        // against a host that is not there.
        localServe = hostAnswers,
        // App lock is the phone's device credential. There is no desktop half and
        // inventing one is a feature, not a reorganisation.
        appLockAvailable = false,
        enrolable = hostAnswers,
        savedAccounts = f.savedAccounts.size,
        diagnostics = true,
        selfUpdate = true,
        // The saved switch, for the same reason as the phone's: the shared form
        // draws the model picker and quiet hours only `if (draft.keepAwake)`.
        keepAwake = f.headroom?.settings?.keepAwake == true,
        // ⚠ EACH OF THESE IS A CONDITION A PAGE DRAWS A ROW UNDER (2026-10-23
        // audit): the same fact, read from the same place the page reads it, so
        // a search hit can never open onto a page that has hidden its row.
        accountSwitchOn = f.headroom?.settings?.let { it.accountSwitch.enabled } == true,
        deviceOn = f.deviceEnabled,
        workScope = f.deviceScope == "work",
        coreInstalled = f.coreInstalled,
        // The Host page draws Pair a phone only through huginn core.
        viaCore = f.viaCore,
        apps = f.appsAvailable,
        projects = f.projectsAvailable,
        // The Appearance page draws the Terminal row under the same fact.
        terminalChoice = f.terminalChoice,
        claudeSettings = f.claudeSettingsAvailable,
        // The page itself tells a daemon older than 3.23.0 apart; the row needs a host that answers.
        serverStorage = hostAnswers,
        buddy = f.buddyOffered,
        buddyTown = f.buddyTown,
    )
}

/**
 * The live one-liner under each category title.
 *
 * WHY THE SHELL OWNS THESE and the catalog does not: the catalog says which
 * drawers exist, and the shell is where the account, the percentage and the
 * machine count actually are. Null means "say nothing" — an empty line under a
 * title is worse than none, and a zero invented to fill it is worse than either.
 */
object SettingsSummaries {

    /**
     * Past this many characters an address is cut to its local part.
     *
     * A 280dp list row ellipsises from the END, which eats the DOMAIN — the half
     * that says which household this is. `alex@…` keeps the half that identifies.
     */
    const val SHORT_EMAIL_MAX: Int = 18

    /** `alex@example-household.org` in a 280dp list row: `alex@…`. */
    fun shortEmail(email: String?): String? {
        val raw = email?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.length <= SHORT_EMAIL_MAX) return raw
        val at = raw.indexOf('@')
        if (at <= 0) return raw.take(SHORT_EMAIL_MAX) + "…"
        return raw.take(at + 1) + "…"
    }

    fun of(categoryId: String, f: SettingsFacts): String? = when (categoryId) {
        "host" -> join(
            shortEmail(f.account?.email?.takeIf { f.account.loggedIn }),
            countWords(f.savedAccounts.size, "saved account"),
        )

        "usage" -> {
            val h = f.headroom ?: return null
            val worst = h.worst?.let {
                HeadroomRules.windowWords(it.label) + " " + HeadroomRules.percentWords(it.percent)
            }
            // A ladder of one family has nothing to step DOWN to, which is the
            // whole point of the row — so it reads as absent rather than as set.
            val ladder = h.settings?.let { if (it.ladder.size >= 2) "order of models set" else "no order of models" }
            join(worst, ladder)
        }

        "chats" -> {
            val q = f.status?.quickActions ?: return null
            val set = listOf(q.explain, q.execute, q.askInNewChat, q.quote).count { it.isNotBlank() }
            countWords(set, "quick action")
        }

        // Why the claim is off is the half a reader needs: "off" is also what a
        // bug looks like, and the two reasons it can be off are different facts.
        "notify" -> when {
            !f.notifyEnabled -> "off · your other devices are notified"
            f.present -> "on · you are notified here"
            else -> "on · your other devices are notified now"
        }

        "buddy" -> BuddyRuleWords.inShort(f.buddyShown, BuddyRuleWords.goes(f.buddyWalks, f.buddyDesk), f.buddySounds)

        "devices" -> {
            // MACHINES, not credential rows: a box that both runs work and serves
            // local models holds two enrolments and is one device to the person
            // reading this line. Same count as the rail badge.
            val groups = groupByMachine(f.devices)
            if (groups.isEmpty()) "no computers yet"
            else join(
                countWords(groups.size, "computer"),
                groups.count { it.serving.isNotEmpty() }.takeIf { it > 0 }?.let { "$it with local AI" },
            )
        }

        "privacy" -> when {
            // Run 3 read "no token saved" on a working link: the core keeps it.
            f.viaCore -> "token kept by huginn core"
            f.tokenSet -> "token saved here"
            else -> "no token saved"
        }

        // ⚠ THE SETTING IS NOT THE BEHAVIOUR. With no tray there is nothing to
        // close TO, whatever the toggle says, and the app already behaves that way
        // — only this line and the row beneath it claimed otherwise.
        // Of the look only what they chose themselves.
        "appearance" -> join(
            when (f.theme) { ThemeChoice.SYSTEM -> null; ThemeChoice.LIGHT -> "light"; ThemeChoice.DARK -> "dark" },
            f.textSize.takeIf { it != TextSize.USUAL }?.let { "text $it %" },
            when {
                !f.traySupported -> "closing quits, no tray here"
                f.closeToTray -> "close to tray on"
                else -> "closing quits"
            },
        )

        "updates" -> join(f.installedVersion.takeIf { it.isNotBlank() }, updateWords(f.update))

        "about" -> join(
            f.installedVersion.takeIf { it.isNotBlank() },
            f.status?.appdVersion?.takeIf { it.isNotBlank() }?.let { "Huginn server $it" },
        )

        else -> null
    }

    /** The updater's state in three or four words, never its whole sentence. */
    private fun updateWords(state: UpdateState): String = when (state) {
        UpdateState.Idle -> "not checked"
        UpdateState.Checking -> "checking…"
        is UpdateState.UpToDate -> "up to date"
        is UpdateState.Downloading -> "downloading ${state.version}…"
        is UpdateState.Ready -> "${state.version} ready to install"
        is UpdateState.Error -> "check failed"
    }

    /** `2 saved accounts`, `1 saved account`, and nothing at all for none. */
    private fun countWords(n: Int, noun: String): String? =
        if (n <= 0) null else "$n $noun${if (n == 1) "" else "s"}"

    /** The list's own separator, dropping whatever there is nothing to say about. */
    private fun join(vararg parts: String?): String? =
        parts.filterNot { it.isNullOrBlank() }.joinToString(" · ").takeIf { it.isNotEmpty() }
}

/**
 * The two Settings panes' shared answer to "which drawer, and what is marked".
 *
 * IT LIVES ABOVE BOTH PANES because on this shell they are two separate call
 * sites in the frame — the list rides the animated, clipped pane behind the seam,
 * the page rides the detail column — and a selection held in either one would be
 * a selection the other could not see.
 *
 * The selected category is written through to
 * [com.silencelen.huginn.desktop.DesktopSettings] so it survives a restart; the
 * ARRIVAL MARK is not, because it is a property of how a drawer was reached
 * rather than of the drawer, and a highlight restored from disk would mark a row
 * nobody searched for.
 */
@Stable
class SettingsPaneState(initial: String?, private val persist: (String) -> Unit) {

    var selected: String? by mutableStateOf(initial?.takeIf { it.isNotBlank() })
        private set

    /** What is typed in the search field. Not persisted: a query is not a setting. */
    var query: String by mutableStateOf("")

    private var highlight: String? by mutableStateOf(null)
    private var highlightFor: String? by mutableStateOf(null)

    /**
     * How many search hits have been opened. NOT a fact about any row — it is
     * how the page tells two arrivals at the SAME row apart (D-23).
     *
     * `SettingsReveal` moves the pane once per arrival and then latches, so
     * without this, searching for a row, scrolling away and searching for the
     * same row again would find a reveal that had already spent itself: the
     * second journey would open the drawer and not move.
     */
    var arrival: Int by mutableStateOf(0)
        private set

    /**
     * The two facts the list needs that nothing else in this app already
     * collects: who is signed in, and how many logins the host has saved.
     *
     * Held here rather than fetched per pane because the list and the page are
     * two compositions of the same screen, and asking the daemon the same
     * question twice per frame is how a summary line becomes a poll.
     */
    var account: Account? by mutableStateOf(null)
        private set
    var savedAccounts: List<SavedAccount> by mutableStateOf(emptyList())
        private set

    /**
     * Asks once, when Settings opens. FAILURE IS SILENT AND SEPARATE per call:
     * a host that cannot answer `/v1/account` leaves the summary shorter, which
     * is the correct outcome — the connection fields on the *Host* page are
     * where an unreachable daemon is reported, and a second red line under a
     * category title would be noise on the screen you go to in order to fix it.
     */
    suspend fun loadAccounts(store: AppStore) {
        runCatching { store.client.account() }.onSuccess { account = it }
        // Without the plan figure: this is a COUNT, and `withPlan` makes the
        // daemon read every saved profile's usage to answer it.
        runCatching { store.client.savedAccounts() }.onSuccess { savedAccounts = it }
    }

    /** A drawer opened from the list. Clears any arrival mark. */
    fun open(categoryId: String) {
        highlight = null
        highlightFor = null
        select(categoryId)
    }

    /**
     * A drawer opened from a search hit, with the row that matched marked.
     *
     * The pair comes from [com.silencelen.huginn.ui.settings.SettingsScaffoldRules.open]
     * rather than from two reads here, so marking a row in a category that does
     * not hold it stays unrepresentable.
     */
    fun openHit(hit: SettingsSearch.Hit) {
        highlight = hit.item.id
        highlightFor = hit.category.id
        arrival++
        select(hit.category.id)
    }

    private val places = HashMap<String, Int>()

    /** How far down somebody was on a page when they left it, to have them there again when they come back. */
    fun placeOf(page: String): Int = places[page] ?: 0
    fun leftAt(page: String, place: Int) { places[page] = place }

    /** Settings are closed: a row that was searched for has been found, and coming back is no second search for it. */
    fun closed() { highlight = null; highlightFor = null }

    /** The row to mark in [categoryId], or null when this is not the arrival. */
    fun markFor(categoryId: String): String? =
        if (highlightFor != null && highlightFor == categoryId) highlight else null

    private fun select(categoryId: String) {
        selected = categoryId
        persist(categoryId)
    }
}
