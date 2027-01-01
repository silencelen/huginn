package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.Splitter
import com.silencelen.huginn.desktop.TerminalLaunch
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.ui.common.Frame
import com.silencelen.huginn.desktop.ui.common.IsOpen
import com.silencelen.huginn.desktop.ui.common.openInBrowser
import com.silencelen.huginn.desktop.ui.common.rememberTerminalVerb
import androidx.compose.runtime.remember
import com.silencelen.huginn.desktop.ui.settings.desktopProbe
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.Surface as SettingsSurface
import com.silencelen.huginn.settings.TextSize
import com.silencelen.huginn.ui.AppRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What the app's window does with its keys. ⚠ THE WINDOW AND THE TESTS TAKE IT FROM HERE, and what the window shows from [AppWindow]: a
 * test that puts those together by itself says nothing of how the app has them.
 */
class WindowKeys(private val store: AppStore, internal val scope: CoroutineScope, private val windowWidth: () -> Float) {
    private companion object { const val LEAVES_NS = 2_000_000_000L }

    // The two keyboard-only surfaces. Held here because the key handler has to
    // know one is up: an overlay that lets shortcuts through navigates the app
    // behind it while you are trying to type into it.
    internal val palette = mutableStateOf(false)
    internal val cheats = mutableStateOf(false)

    /** Hides the window to the tray, where there is one. */
    var hides: () -> Unit = {}

    /** The key that is down, and since when it was said last. Held down it comes again and again, and one press makes one chat. */
    private var held: Key? = null
    private var heldAt = 0L
    private var again = false

    /**
     * Ctrl K or the sheet of keys as it goes, and what has been pressed since. ⚠ It is in front until the window has been drawn without it, and
     * no key gets past it: a page that was asked for straight after Escape did not come, and what was typed then was typed for nobody.
     */
    private var leaving: Any? = null
    private var leftAt = 0L
    private var looks = 0
    private val kept = ArrayList<KeyEvent>()

    /** Whoever is in Ctrl K or the sheet of keys closes it. Keys are from now on for what is behind that. */
    internal fun closes() {
        leaving = store.open.front(); leftAt = System.nanoTime(); looks = 0
        palette.value = false; cheats.value = false
    }

    init { store.open.looked = { looks++; if (leaving != null && isGone()) store.keyboard.ahead.turn { if (isGone()) goesOn() } } }
    init { store.keyboard.drawn.goes = ::goes }
    // Whatever is still there after these drawings has not been closed, and gets no key by this.
    init { store.keyboard.drawn.kept = ::doesKept }
    private fun doesKept(): Boolean {
        if (kept.isEmpty() || leaving == null) return false
        var n = 0
        while (!isGone() && n++ < 3) if (!store.keyboard.drawn.shows()) return false
        return isGone().also { if (it) goesOn() }
    }

    /** The way of any key. */
    private fun goes(e: KeyEvent) { if (!first(e) && !store.open.send(e)) then(e) }

    private fun isGone() = palette.value || cheats.value || store.open.front() !== leaving

    /** All that was kept goes the way of any key, in the order in which it came. One of them may open Ctrl K again, or close it. */
    private fun goesOn() {
        if (leaving == null) return
        leaving = null
        val all = kept.toList(); kept.clear()
        all.forEach(::goes)
    }

    /**
     * Whether [e] waits until it is gone. Not what is left of the key that closed it: its letter, its way up, and what comes of holding it down.
     * If the window has been drawn since and there is still something in front, that is something else, and nothing waits for it.
     */
    private fun keeps(e: KeyEvent): Boolean {
        if (looks > 0 && System.nanoTime() - leftAt > LEAVES_NS) goesOn()
        if (leaving != null && kept.isEmpty() && again && e.type == KeyEventType.KeyDown) return true
        if (leaving == null || e.type != KeyEventType.KeyDown && kept.none { it.key == e.key || e.type != KeyEventType.KeyUp }) return false
        if (kept.isEmpty()) store.keyboard.drawn.hurries()
        return kept.add(e)
    }

    internal fun newChat(mode: String) {
        val early = store.keyboard.ahead.begins()
        scope.launch {
            runCatching { store.openNewChat(early) { store.client.createChat(mode) } }
                .onSuccess { store.refreshChats() }
                // The shortcut and the palette must not fail SILENTLY while
                // the list pane's "+ Ask" reports the same refusal — a key
                // that does nothing teaches people the key is broken.
                .onFailure { store.noteError(it) }
        }
    }

    /**
     * The pane the page panel would come out of. The rail and the list are
     * already spoken for, so the window's own width is the wrong number —
     * this is the same box the two conversation views measure with their own
     * `BoxWithConstraints`, arrived at from the outside.
     *
     * The arithmetic itself is [Splitter.detailWidth], because a COLLAPSED list
     * takes none of it and subtracting its stored width anyway is how a window
     * with room to spare gets told it is 320dp too narrow for the page panel.
     */
    fun detailWidthDp(): Float = Splitter.detailWidth(
        windowWidth = windowWidth(),
        railWidth = Frame.railWidth.value,
        // THE DRAWN width and the DRAWN collapse, not the persisted ones. A
        // narrow window folds its list away without writing anything, so
        // reading the settings file here would tell a one-pane window it is
        // still paying 320dp for a pane that is not on screen.
        listWidth = store.listWidthNow(),
        collapsed = store.listCollapsedNow(),
    )

    /** Is the page panel actually on screen — the only thing Esc may close. */
    fun padPanelOnScreen(): Boolean = padPanelShowing(
        open = store.padPanel.value,
        view = store.view.value,
        chatOpen = store.chatId.value != null,
        sessionOpen = store.sessionName.value != null,
        padsAvailable = store.padsAvailable.value,
        detailWidthDp = detailWidthDp(),
    )

    /** Is there anywhere to put it — which is what the toggle needs to know. */
    fun padPanelReachable(): Boolean =
        padPanelHasHome(
            view = store.view.value,
            chatOpen = store.chatId.value != null,
            sessionOpen = store.sessionName.value != null,
            padsAvailable = store.padsAvailable.value,
        ) && padPanelFits(detailWidthDp())

    /** The size of the text, from anywhere: it only changes how that looks, also of what is in front. */
    private fun sizes(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        val now = store.settings.textSize.value
        val to = when (keyName(e.key, e.utf16CodePoint)?.let { match(e.isCtrlPressed, e.isShiftPressed, e.isAltPressed, it) }) {
            Shortcut.TEXT_LARGER -> TextSize.larger(now)
            Shortcut.TEXT_SMALLER -> TextSize.smaller(now)
            Shortcut.TEXT_USUAL -> TextSize.USUAL
            else -> return false
        }
        store.settings.setTextSize(to)
        return true
    }

    /** Before whatever has the keyboard. */
    fun first(e: KeyEvent): Boolean {
        if (sizes(e)) return true
        if (kept.isNotEmpty() && keeps(e)) return true
        if (e.type == KeyEventType.KeyDown) {
            val at = System.nanoTime()
            again = held == e.key && at - heldAt < 1_000_000_000
            held = e.key; heldAt = at
        } else if (e.type == KeyEventType.KeyUp) held = null
        // PREVIEW, before the focused field — which is the only place this can
        // be caught. A Ctrl chord's printable character arrives as its own
        // later event (KEY_TYPED on X11/AWT), so consuming the key press below
        // does nothing about it: Ctrl+1 switched views AND typed "1" into the
        // page editor, where the autosave then committed it. See [isChordDebris].
        // A certificate that comes by itself waits until they have stopped, and then has Escape for itself.
        if (e.type == KeyEventType.KeyDown && store.births.typed(e.key)) return true
        if (e.type != KeyEventType.KeyDown && e.type != KeyEventType.KeyUp && isChordDebris(e.isCtrlPressed, e.isAltPressed, e.utf16CodePoint)) return true
        if (palette.value && e.type == KeyEventType.KeyDown && e.key == Key.Escape && store.keyboard.ahead.givesUp()) { closes(); return true }
        if (store.keyboard.ahead.hears(e)) return true
        // It comes here once more, and is still the first time that it is pressed.
        if (keeps(e)) { if (kept.isNotEmpty()) held = null; return true }
        return store.keyboard.drawn.holds(e).also { if (it) held = null }
    }

    /** What nothing that has the keyboard has taken. */
    fun then(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        // The table lives in ui/Shortcuts.kt so it can be tested; this
        // only maps its answer to an action. An overlay swallows
        // everything but its own dismissal — a palette that navigates
        // the shell underneath it is a palette you cannot type in.
        // The same for a dialog or a menu: what it does not take itself is
        // for nobody. Ctrl+N opened a new chat behind an open dialog.
        // ⚠ And it is there this very moment: that one has gone is heard of only
        // after the drawing, and a key that waited for Ctrl K to go comes before
        // that. Ctrl+2 right after Escape did nothing.
        val overlay = palette.value || cheats.value || store.open.inFront && store.open.front() != null
        // `typing` is left at its default: this shell has no focus signal
        // to give it — Compose puts the whole window in ONE AWT component,
        // so nothing out here can see which composable has the caret, and
        // the only honest way to learn it is for the fields themselves to
        // say so. The one chord that made that dangerous — Ctrl+digit
        // leaking its character into a text field — is stopped at the
        // source in the preview handler above rather than inferred here.
        val shortcut = keyName(e.key, e.utf16CodePoint)?.let {
            match(e.isCtrlPressed, e.isShiftPressed, e.isAltPressed, it)
        }
        return when {
            // The cheatsheet installs no key handler of its own (the
            // palette does, which is why it already closes on Esc), so its
            // dismissal keys reach this Window handler. Honour the caption's
            // promise — "Esc or F1 closes this" — BEFORE the overlay branch
            // swallows every key. Esc (BACK) closes; F1 (CHEATSHEET) toggles.
            cheats.value && (shortcut == Shortcut.BACK || shortcut == Shortcut.CHEATSHEET) -> {
                closes(); true
            }
            overlay -> false
            shortcut == null -> false
            // Ctrl+Shift+H hides to tray. NOT a global hotkey — see the
            // note at the foot of this file; it fires only while the
            // window has focus, which makes it a hide and not a summon.
            shortcut == Shortcut.HIDE_TO_TRAY -> {
                hides()
                true
            }
            shortcut == Shortcut.PALETTE -> { store.keyboard.ahead.opens(); palette.value = true; true }
            shortcut == Shortcut.CHEATSHEET -> { cheats.value = true; true }
            shortcut == Shortcut.VIEW_CHATS -> { store.openView(View.CHATS); true }
            shortcut == Shortcut.VIEW_SESSIONS -> { store.openView(View.SESSIONS); true }
            shortcut == Shortcut.VIEW_STATUS -> { store.openView(View.STATUS); true }
            shortcut == Shortcut.VIEW_SETTINGS -> { store.openView(View.SETTINGS); true }
            shortcut == Shortcut.VIEW_SCRATCHPADS -> { store.openView(View.SCRATCHPADS); true }
            // ⚠ GATED ON THE PROBE, exactly as the rail item is. A chord
            // that navigated to a pane the rail refuses to offer would be
            // the one way in to a screen that can only 404 — and it is
            // SWALLOWED either way, because a key that sometimes reaches
            // the field behind it is worse than one that does nothing.
            shortcut == Shortcut.VIEW_PROJECTS -> {
                if (store.projectsAvailable.value == true) store.openView(View.PROJECTS)
                true
            }
            shortcut == Shortcut.VIEW_APPS -> {
                if (store.appsAvailable.value == true) store.openView(View.APPS)
                true
            }
            shortcut == Shortcut.VIEW_GARDEN -> {
                if (store.gardenOffered.value) store.openView(View.GARDEN)
                true
            }
            // Beside the conversation where there is room, and else on a page
            // of its own, as the palette's row does: at 1280 wide the chord
            // did nothing and said nothing.
            shortcut == Shortcut.TOGGLE_PAD_PANEL -> {
                if (padPanelReachable()) store.togglePadPanel()
                else if (store.padsAvailable.value == true) store.openView(View.SCRATCHPADS)
                true
            }
            shortcut == Shortcut.NEW_ASK -> { if (!again) newChat("ask"); true }
            shortcut == Shortcut.NEW_ACT -> { if (!again) newChat("act"); true }
            // Esc closes the PANEL first — but only when the panel is
            // really there. It used to consult the FLAG alone, which is
            // true in places the panel is never drawn (Settings, a narrow
            // window, a daemon with no pages), so Escape silently did
            // nothing instead of leaving the conversation.
            shortcut == Shortcut.BACK -> {
                if (padPanelOnScreen()) store.setPadPanel(false) else store.back()
                true
            }
            shortcut == Shortcut.LIST_PREV -> { store.stepList(-1); true }
            shortcut == Shortcut.LIST_NEXT -> { store.stepList(1); true }
            // The seam, from the keyboard. Clamping lives in the settings
            // store so a drag, a key press and a restored file all pass
            // through one set of bounds.
            shortcut == Shortcut.SPLIT_NARROWER -> { store.settings.narrowList(); true }
            shortcut == Shortcut.SPLIT_WIDER -> { store.settings.widenList(); true }
            shortcut == Shortcut.SPLIT_RESET -> { store.settings.resetListWidth(); true }
            // Only where there is a list to hide. The same gate as the page
            // panel and for the same reason: this writes a persisted flag,
            // and flipping it from Status — where no seam is drawn — would
            // be a key press with nothing on screen to show for it, then a
            // pane that turns out to be missing three views later.
            shortcut == Shortcut.TOGGLE_LIST -> {
                // Through the store, which is where "is this window narrow
                // enough that the pane folded itself" is known. On a wide
                // window this is still exactly the persisted flag.
                if (Splitter.showsList(store.view.value)) store.toggleList()
                true
            }
            else -> false
        }
    }
}

/** All that the window shows. */
@Composable
fun AppWindow(store: AppStore, keys: WindowKeys) {
    WindowSurround(store) {
        // The same verb the row menus carry, for the palette's
        // "Open <session> in terminal" on the session that is open.
        val terminalVerb = rememberTerminalVerb(store)
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
            Shell(store)
            // Over everything, the core gate included, until the app quits.
            val installing by store.updater.installing.collectAsState()
            com.silencelen.huginn.desktop.ui.InstallingOverlay(installing)
            if (installing != null) IsOpen(store.open)
        }

        // Not over the page that says the server is gone, nor over the first steps: there is nothing behind it to find, and what it asked would
        // only show minutes later.
        val gate by store.coreDevice.gate.collectAsState()
        val setup by androidx.compose.runtime.remember {
            com.silencelen.huginn.desktop.setup.SetupHost.controller?.visible ?: kotlinx.coroutines.flow.MutableStateFlow(false)
        }.collectAsState()
        val app = gate == com.silencelen.huginn.desktop.core.CoreGate.READY && !setup
        if (!app && keys.palette.value) androidx.compose.runtime.LaunchedEffect(Unit) { keys.palette.value = false }
        if (keys.palette.value && app) {
            IsOpen(store.open)
            val rounds by store.rounds.collectAsState()
            val view by store.view.collectAsState()
            val openSession by store.sessionName.collectAsState()
            val openChat by store.chatId.collectAsState()
            val openProject by store.projectId.collectAsState()
            val openMember by store.projectMember.collectAsState()
            // What is on the screen, and not what is open behind another page: a verb without a name is for that.
            val shows = when (view) {
                View.CHATS -> openChat?.let { PaletteItem.OpenChat(it, "", "").key }
                View.SESSIONS -> openSession?.let { PaletteItem.OpenSession(it, "", "").key }
                View.PROJECTS -> openMember?.let { PaletteItem.OpenSession(it, "", "").key } ?: openProject?.let { PaletteItem.OpenProject(it, "", "").key }
                else -> null
            }
            // The rows' own menus, with what they ask ([paletteActs]).
            val verbs = rememberRowVerbs(store, keys.scope)
            val projectVerbs = projectVerbs(store, keys.scope, store.asking.projects)
            val sessions by store.sessions.collectAsState()
            val chats by store.chats.collectAsState()
            val projects by store.projects.collectAsState()
            val members by store.projectMembers.collectAsState()
            val acts = remember(sessions, chats, projects, members, rounds, verbs, openSession) {
                paletteActs(
                    sessions, chats, projects, members, rounds, verbs,
                    projectVerbs.takeIf { store.projectsAvailable.value == true },
                    RoundVerbs({ r -> keys.scope.launch { store.runRound(r.id) } }, { r, on -> keys.scope.launch { store.setRoundEnabled(r.id, on) } }),
                    terminalOf = openSession,
                )
            }
            // What Settings itself draws now, and nothing else.
            val probe = desktopProbe(settingsFacts(store, store.settingsPane))
            val pages = SettingsCatalog.visibleCategories(probe, SettingsSurface.DESKTOP)
            CommandPalette(
                chats = store.chats.collectAsState().value,
                sessions = store.sessions.collectAsState().value,
                pads = if (store.padsAvailable.collectAsState().value == true) {
                    store.pads.collectAsState().value
                } else {
                    emptyList()
                },
                // The drawers this host actually has, so the palette
                // cannot offer one the Settings list does not show.
                settings = pages,
                settingRows = pages.associate { it.id to SettingsCatalog.itemsOf(it.id, probe, SettingsSurface.DESKTOP) },
                projects = store.projects.collectAsState().value,
                apps = store.apps.collectAsState().value.apps,
                // The SAME list the rail is drawn from: a palette row
                // onto a feature this daemon does not have is the one
                // door a reader who cannot find something walks into.
                offered = com.silencelen.huginn.desktop.ui.railViews(
                    store.padsAvailable.collectAsState().value,
                    store.projectsAvailable.collectAsState().value,
                    store.appsAvailable.collectAsState().value,
                    store.gardenOffered.collectAsState().value,
                ),
                // "Open <session> in terminal", for the session that is
                // open — and only one the CLI can open as named, the
                // same gate the row menu applies.
                terminal = store.sessionName.collectAsState().value
                    ?.takeIf { TerminalLaunch.problem(it) == null }
                    ?.let { name ->
                        val title = store.sessions.collectAsState().value.firstOrNull { it.name == name }?.title
                        com.silencelen.huginn.desktop.ui.TerminalTarget(name, title, terminalVerb.label)
                    },
                rounds = rounds,
                archives = store.archives.collectAsState().value,
                acts = acts,
                open = shows,
                onDismiss = keys::closes,
                onPick = { item ->
                    keys.closes()
                    when (item) {
                        is PaletteItem.OpenChat -> store.openChat(item.id)
                        is PaletteItem.OpenSession -> store.openSession(item.name)
                        is PaletteItem.OpenArchive -> store.archives.value.firstOrNull { it.id == item.id }?.let { store.openArchive(it) }
                        is PaletteItem.Act -> item.run()
                        // As a press on its card: the report, or else the page it is on.
                        is PaletteItem.OpenRound -> rounds.firstOrNull { it.id == item.id }?.lastRun?.chatId.let { if (it != null) store.openChat(it) else store.openView(View.ROUNDS) }
                        is PaletteItem.OpenTerminal -> terminalVerb.open(item.name)
                        is PaletteItem.OpenSettings -> store.openSettings(item.categoryId)
                        is PaletteItem.OpenSetting -> store.openSetting(item.itemId)
                        is PaletteItem.OpenScratchpad -> {
                            store.openView(View.SCRATCHPADS)
                            keys.scope.launch { store.openPad(item.id) }
                        }
                        is PaletteItem.OpenProject -> store.openProject(item.id)
                        // Straight to the browser, not to the pane:
                        // the row's whole purpose is the address, and
                        // a palette hit that landed on a list the
                        // reader then has to search again is a step
                        // backwards. A URL that will not open is
                        // copied instead of silently doing nothing.
                        // The palette only lists openable rows; the
                        // address is judged again here, as the
                        // link handler judges every link twice.
                        is PaletteItem.OpenApp ->
                            if (AppRules.urlProblem(item.url) != null || !openInBrowser(item.url)) {
                                store.openView(View.APPS)
                            }
                        is PaletteItem.Verb -> when (item.shortcut) {
                            Shortcut.NEW_ASK -> keys.newChat("ask")
                            Shortcut.NEW_ACT -> keys.newChat("act")
                            Shortcut.NEW_LOCAL -> store.keyboard.ahead.begins().let { early -> keys.scope.launch {
                                runCatching { store.startLocalChat(early) }
                                    .onFailure { store.noteError(it) }
                            } }
                            Shortcut.NEW_SESSION -> { store.keyboard.ahead.opens(); store.asking.namingSession = true }
                            Shortcut.CHEATSHEET -> keys.cheats.value = true
                            Shortcut.VIEW_CHATS -> store.openView(View.CHATS)
                            Shortcut.VIEW_SESSIONS -> store.openView(View.SESSIONS)
                            Shortcut.VIEW_ROUNDS -> store.openView(View.ROUNDS)
                            Shortcut.VIEW_DEVICES -> store.openView(View.DEVICES)
                            Shortcut.VIEW_STATUS -> store.openView(View.STATUS)
                            Shortcut.VIEW_GARDEN -> store.openView(View.GARDEN)
                            Shortcut.VIEW_SETTINGS -> store.openView(View.SETTINGS)
                            Shortcut.VIEW_SCRATCHPADS -> store.openView(View.SCRATCHPADS)
                            Shortcut.VIEW_PROJECTS -> store.openView(View.PROJECTS)
                            Shortcut.VIEW_APPS -> store.openView(View.APPS)
                            // Same gate as the chord: the verb is
                            // offered from everywhere, and it can
                            // only do anything in a conversation.
                            Shortcut.TOGGLE_PAD_PANEL ->
                                if (keys.padPanelReachable()) store.togglePadPanel() else store.openView(View.SCRATCHPADS)
                            // Same gate as the chord: a seam that is
                            // not drawn has nothing to toggle.
                            Shortcut.TOGGLE_LIST ->
                                if (Splitter.showsList(store.view.value)) store.toggleList()
                            else -> Unit
                        }
                    }
                },
            )
        }
        // F1, or the Appearance & behaviour row that asks for the same
        // sheet — one overlay either way, because the key handler has
        // to know when one is up.
        val cheatsFromSettings by store.cheatsheet.collectAsState()
        if (keys.cheats.value || cheatsFromSettings) {
            IsOpen(store.open)
            Cheatsheet {
                keys.closes()
                store.closeCheatsheet()
            }
        }
    }
}
