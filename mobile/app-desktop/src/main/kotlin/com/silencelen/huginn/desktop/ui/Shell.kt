package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.desktop.ui.common.forText
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.MutableState
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.silencelen.huginn.ui.LinkWords
import com.silencelen.huginn.ui.StartDirRules
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Nature
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.silencelen.huginn.ui.WithCause
import com.silencelen.huginn.ui.buddy.beside
import com.silencelen.huginn.ui.theme.DarkGround
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.App
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.ui.ProjectRules
import com.silencelen.huginn.data.DraftBook
import com.silencelen.huginn.data.NotSentWords
import com.silencelen.huginn.data.Device
import com.silencelen.huginn.data.Round
import com.silencelen.huginn.data.Scratchpad
import com.silencelen.huginn.data.ArchivedSession
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.NEW_SESSION
import com.silencelen.huginn.ui.ArchiveRules
import com.silencelen.huginn.ui.ArchivedTranscriptView
import com.silencelen.huginn.ui.ChatListScroll
import com.silencelen.huginn.ui.ConfirmTitle
import com.silencelen.huginn.ui.EndVerbs
import com.silencelen.huginn.desktop.Responsive
import com.silencelen.huginn.desktop.Splitter
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.ui.common.DeskType
import com.silencelen.huginn.desktop.ui.common.Frame
import com.silencelen.huginn.desktop.ui.common.NothingOpen
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.besides
import com.silencelen.huginn.desktop.ui.common.noChatOpenCopy
import com.silencelen.huginn.desktop.ui.common.SessionEndedCard
import com.silencelen.huginn.desktop.ui.common.archiveFor
import com.silencelen.huginn.desktop.ui.common.noSessionOpenCopy
import com.silencelen.huginn.desktop.ui.common.sessionEndedCopy
import com.silencelen.huginn.desktop.ui.common.RestartWords
import com.silencelen.huginn.desktop.share.ShareStrip
import com.silencelen.huginn.desktop.ui.common.sessionMenu
import com.silencelen.huginn.desktop.ui.common.Space
import com.silencelen.huginn.desktop.update.UpdateState
import com.silencelen.huginn.desktop.update.installThenQuit
import com.silencelen.huginn.ui.UpdateNoticeCard
import com.silencelen.huginn.ui.theme.StateSign
import com.silencelen.huginn.update.UpdateReminder
import com.silencelen.huginn.desktop.ui.common.Tints
import com.silencelen.huginn.desktop.ui.common.Tip
import com.silencelen.huginn.desktop.setup.SetupHost
import com.silencelen.huginn.desktop.ui.common.WithHuginnMenus
import com.silencelen.huginn.desktop.ui.setup.SetupOverlay
import com.silencelen.huginn.settings.SetupStep
import com.silencelen.huginn.desktop.ui.common.connectionTip
import com.silencelen.huginn.desktop.ui.common.railCountTip
import com.silencelen.huginn.ui.SessionNameRules
import com.silencelen.huginn.ui.SessionNeeds
import com.silencelen.huginn.ui.SessionUsageFill
import com.silencelen.huginn.ui.UsageFill
import com.silencelen.huginn.ui.UsageFillLine
import com.silencelen.huginn.ui.groupByMachine
import com.silencelen.huginn.ui.statusHeadroomOf
import kotlinx.coroutines.launch
import java.awt.Cursor
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import com.silencelen.huginn.ui.system.focusMark
import androidx.compose.ui.focus.focusProperties
import com.silencelen.huginn.ui.system.takesKeyboard
import com.silencelen.huginn.ui.system.enterDoes
import com.silencelen.huginn.ui.InterruptWords
import androidx.compose.ui.window.DialogProperties

/**
 * The desktop frame: nav rail | list pane | detail pane, over a status line.
 *
 * Desktop is always wide, so there is no fold/rotate gymnastics — just panes and a
 * seam the user can drag. Status and Settings have no list, so they span both
 * columns and the splitter is not drawn: a handle on an edge that is not there is
 * a handle that does nothing.
 *
 * WHAT MAKES IT A FRAME RATHER THAN A SCREEN. Three things, and all three are
 * ordinary on a desktop and impossible on a phone:
 *
 *   1. **A status line.** It is the only surface that answers "what is this client
 *      doing right now" without navigating anywhere — route, watch stream, what is
 *      working, what is waiting on a human. It also absorbed the error banner,
 *      which used to appear ABOVE the content and shove the whole detail pane down
 *      by 26px whenever the network hiccuped. Two controls reporting the app's
 *      condition became one, which is the house rule.
 *   2. **A seam that is remembered.** Width persists, double-click resets it, and
 *      Ctrl+[ / Ctrl+] move it from the keyboard. A pane you have to re-drag on
 *      every launch is a pane you stop dragging — and the same argument is why the
 *      notch's collapse persists too. The notch is the one control that straddles:
 *      a drawer pull on the seam, pointing at what it would do.
 *   3. **Right-click, everywhere.** [WithHuginnMenus] installs the app's own menu
 *      look once, here, so a menu over a list row and a menu over selected
 *      transcript text are the same object rather than two lookalikes.
 */
@Composable
fun Shell(store: AppStore) {
    // ⚠ FIRST RUN TAKES THE WHOLE WINDOW, and returns before the frame is built.
    //
    // Not a card and not a dialog. A fresh install is a working window with an
    // empty address, an empty token and `NO_ROUTE` in the status line — desktop
    // 1.2.0's own doing, so that a first run is distinguishable from an upgrade
    // — and a flow floating over that would invite somebody to dismiss the only
    // thing that can make the list behind it non-empty. The controller decides
    // WHETHER (empty route book, never finished, or an installer left answers);
    // this only draws it.
    //
    // The flow lives outside the composition, so leaving this branch does not
    // cancel a probe: coming back resumes where it was rather than restarting.
    val setupVisible by remember {
        SetupHost.controller?.visible ?: kotlinx.coroutines.flow.MutableStateFlow(false)
    }.collectAsState()
    if (setupVisible) {
        LaunchedEffect(Unit) { store.asking.nothing() }
        WithHuginnMenus {
            Column(Modifier.fillMaxSize()) {
                ShareStrip(store.shares)
                Box(Modifier.weight(1f)) { SetupOverlay(store) }
            }
        }
        return
    }

    // ⚠ NO CORE, NO APP (owner rule 2026-10-15). The desktop is a layer on top
    // of huginn core, which includes the CLI; while the core does not answer,
    // the window is the one screen that fixes that. First run stays above this
    // (pairing is the app's), and an update's core restart keeps the window for
    // CoreDevice.GATE_GRACE_MS.
    LaunchedEffect(Unit) { store.coreDevice.start() }
    val coreGate by store.coreDevice.gate.collectAsState()
    if (coreGate != com.silencelen.huginn.desktop.core.CoreGate.READY) {
        LaunchedEffect(Unit) { store.asking.nothing() }
        // The share banner stays on this screen too: a share accepted here is
        // still open while the core restarts, and its Stop must stay in reach.
        WithHuginnMenus {
            Column(Modifier.fillMaxSize()) {
                ShareStrip(store.shares)
                Box(Modifier.weight(1f)) { CoreGateView(store, coreGate) }
            }
        }
        return
    }

    val view by store.view.collectAsState()
    val chats by store.chats.collectAsState()
    val sessions by store.sessions.collectAsState()
    val archives by store.archives.collectAsState()
    val archiveAvailable by store.archiveAvailable.collectAsState()
    val rounds by store.rounds.collectAsState()
    val devices by store.devices.collectAsState()
    val pads by store.pads.collectAsState()
    // Null until the probe answers; false hides the rail item outright, because a
    // destination that 404s is worse than one that is not offered.
    val padsAvailable by store.padsAvailable.collectAsState()
    val projects by store.projects.collectAsState()
    val appList by store.apps.collectAsState()
    // The same probe contract as pages, and the same reading of null: not yet
    // answered hides the door, because an icon that appears and then vanishes
    // moves every icon under it while somebody is reaching for one.
    val projectsAvailable by store.projectsAvailable.collectAsState()
    val projectMembers by store.projectMembers.collectAsState()
    // ⚠ PROJECT SESSIONS ARE NOT ON THE SESSIONS PAGE (owner rule, 2026-09-19).
    // They live in Projects; the list, its rail badge and its count line show
    // only the rest, plus one line saying how many are inside — see
    // ProjectRules.splitByProject. The palette still knows every session.
    val sessionSplit = remember(sessions, projects, projectMembers) {
        ProjectRules.splitByProject(sessions, projects, projectMembers)
    }
    val listedSessions = sessionSplit.outside
    val appsAvailable by store.appsAvailable.collectAsState()
    val loaded by store.listsLoaded.collectAsState()
    // Its OWN flag. The sessions list used to be told "loaded" by the chats fetch
    // returning, so a start where chats answered and sessions did not drew "No
    // sessions" — a confident claim about a list nothing had read yet.
    val sessionsLoaded by store.sessionsLoaded.collectAsState()
    val chatId by store.chatId.collectAsState()
    val sessionName by store.sessionName.collectAsState()
    // The detail half's other occupant: one archived conversation, read only.
    val archiveRead by store.archiveRead.collectAsState()
    val sessionEnded by store.sessionEnded.collectAsState()
    val watchConnected by store.watchConnected.collectAsState()
    val error by store.error.collectAsState()
    val notSent by store.notSent.all.collectAsState()
    val route by store.route.collectAsState()
    val routeBook by store.routeBook.collectAsState()
    val status by store.status.collectAsState()
    val headroom by store.headroom.collectAsState()
    val plan by store.plan.collectAsState()
    val usage by store.usage.collectAsState()
    val listWidth by store.settings.listWidth.collectAsState()
    val listCollapsed by store.settings.listCollapsed.collectAsState()
    val notifyEnabled by store.settings.notifyEnabled.collectAsState(true)
    // A verified update: the card on the lists, and the quieter rail dot. Two
    // flows because Later takes the card and not the dot (UpdateReminder).
    val updateNotice by store.updateNotice.collectAsState()
    val updateMark by store.updateMark.collectAsState()
    val scope = rememberCoroutineScope()

    // THE CHAT LIST LANDS ON THE LATEST CHAT WHEN YOU ARRIVE FROM ANOTHER RAIL
    // ITEM. Held here rather than in ChatsList because the rail's `when (view)`
    // disposes that pane — so a position kept inside it is not kept at all — and
    // because only the shell knows where the reader came FROM, which is the whole
    // question. Opening a chat does not change the view on this client (the id
    // beside the list does), so drilling into a conversation never reaches the
    // rule and never moves the list, which is the behaviour the phone spells out
    // explicitly. See ChatListScroll.
    val chatRows = rememberLazyListState()
    var cameFrom by remember { mutableStateOf(viewKey(view)) }
    LaunchedEffect(view) {
        val to = viewKey(view)
        if (ChatListScroll.shouldSnap(cameFrom, to)) chatRows.scrollToItem(0)
        cameFrom = to
    }

    // Multi-select, one per list. Held HERE rather than inside the list so it
    // survives switching to Status and back — a selection that evaporates because
    // you glanced at the host's disk usage is a selection nobody trusts.
    var chatSel by store.selections::chats
    var sessionSel by store.selections::sessions
    LaunchedEffect(chatId) { chatSel = chatSel.besides(chatId) }
    LaunchedEffect(sessionName) { sessionSel = sessionSel.besides(sessionName) }
    // The lists re-poll every 5s. A selected chat that has since been deleted must
    // not stay in a set that a later "Delete 3 chats" would send to the daemon.
    LaunchedEffect(chats) { chatSel = chatSel.retaining(chats.map { it.id }) }
    // Nor a session that ended and whose name another one has by now: nobody selected that one.
    var began by remember { mutableStateOf(emptyMap<String, Long>()) }
    LaunchedEffect(sessions) {
        val now = sessions.associate { it.name to it.createdAt }
        sessionSel = sessionSel.retaining(now.filter { (name, at) -> began[name].let { it == null || it == at } }.keys)
        began = now
    }

    // The two prompts the verbs need. Nullable state rather than a boolean plus a
    // subject, so "which one are we renaming" cannot get out of step with "is the
    // dialog up".
    // They are the store's, for the header over a conversation and the palette ask the same.
    val asking = store.asking
    var renaming by asking::renaming
    var namingSession by asking::namingSession
    var confirming by asking::confirming

    // Named `act` rather than `run`: a local function called `run` shadows
    // `kotlin.run` for the whole of this composable, which is exactly the kind of
    // quiet trap that makes a later edit behave differently than it reads.
    // The app's scope: what was said yes to goes on, and is told, when this page gives way to the one without a server.
    fun act(block: suspend () -> Unit) = store.scope.launch {
        runCatching { block() }.onFailure { store.noteError(it) }
    }

    /** Whether the clipboard has it: another program can have that open. */
    fun copy(text: String): Boolean =
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }.isSuccess

    val verbs = rememberRowVerbs(store, store.scope)
    val chatVerbs = verbs.chats
    val sessionVerbs = verbs.sessions
    // The menu of an open session is its row's own. One that has only just begun has no row yet.
    fun menuOfSession(name: String) =
        sessionMenu(sessions.firstOrNull { it.name == name } ?: Session(name = name), emptySet(), sessionVerbs)
    val restartHolds by store.restartHolds.collectAsState()

    // Pages get the list-plus-detail shape too: the list IS the navigation, and an
    // editor with no way to reach the other pages is a page, not a notebook. The
    // answer comes from [Splitter] rather than from an expression here, because
    // the window's key handler has to ask the same question — see its KDoc.
    val showsList = Splitter.showsList(view)

    // Settings' two panes share one of these: which drawer is open (written
    // through to the settings file), what is typed in the search field, and the
    // row a search hit marked on arrival. It belongs to the STORE rather than to
    // a remember here — the list pane, the detail pane and the command palette's
    // per-drawer rows are three call sites, and the third is not in this frame.
    val settingsPane = store.settingsPane

    // The rail and the footer count MACHINES, not credentials: a box serving
    // local AI beside its claude enrolment is one device to the person reading
    // a badge, exactly as it is one card in the list. Rows still exist under
    // the fold; nothing here may count them separately again.
    val machines = groupByMachine(devices)

    // ONE answer about what this host offers, read by the rail, the palette and
    // the window's key handler. See [railViews] for why null hides.
    val gardenOffered by store.gardenOffered.collectAsState()
    val offered = railViews(padsAvailable, projectsAvailable, appsAvailable, gardenOffered)

    WithHuginnMenus {
        // ⚠⚠ THE FRAME HAD NO IDEA HOW WIDE IT WAS, which is the root under most
        // of what the 2026-09-15 design audit found. Rail | list | detail were laid
        // out from persisted numbers alone, so a window snapped to half a screen
        // gave 320dp of its 420 to the list and left the detail pane FORTY dp: one
        // letter per line down the whole window, a clipped tab strip with Overview
        // unreachable, and a composer text field measured at 35px between two
        // buttons that would not yield. Ctrl+B made it all usable — the app simply
        // never did it itself.
        //
        // One BoxWithConstraints, at the root, asking the question the phone has
        // asked since the foldable layout shipped. The arithmetic is [Responsive], kept out of
        // the composition and asserted, because a frame that is wrong does not
        // throw — it draws, and it looks deliberate.
        BoxWithConstraints(Modifier.fillMaxSize().buddyWatches(store.buddyWalk)) {
            val frameWidth = maxWidth
            val text = LocalDensity.current.fontScale
            val compact = Responsive.compact(frameWidth.value, listWidth, text)

            // Back OUT of the composition, because the window's key handler binds
            // Ctrl+B and the page panel measures its own fit, and neither of those
            // is a composable. One number, three readers.
            LaunchedEffect(frameWidth, text) { store.noteFrameWidth(frameWidth.value, text) }
            LaunchedEffect(listWidth) { store.noteListWidth(listWidth) }

            // The pane FOLDS rather than being told to stay shut: nothing is
            // written, so widening the window hands the remembered answer straight
            // back — and the notch still works meanwhile. See [AppStore.toggleList].
            val listRevealed by store.listRevealed.collectAsState()
            val listShut = Responsive.listCollapsed(listCollapsed, compact, listRevealed)

            // And the seam gets a ceiling expressed in the WINDOW rather than in the
            // pane. Splitter's own bounds are a readability decision and bound what
            // a person DRAGS; neither has any idea how big the window is.
            val paneWidth = Responsive.listWidth(listWidth, frameWidth.value)

            // THE FRACTION, not the width. Animating the width itself would put a
            // 150ms lag on every frame of a DRAG — the seam would trail the pointer
            // like wet paint. This is 1 while the pane is open and 0 while it is
            // shut, so a drag moves the pane instantly and only the collapse is
            // animated. It reads [listShut] rather than the persisted flag, which
            // is what makes the auto-fold SLIDE shut exactly like a pressed notch
            // instead of the pane vanishing between two frames of a window drag.
            val openFraction by animateFloatAsState(
                targetValue = if (listShut) 0f else 1f,
                animationSpec = tween(durationMillis = 150),
                label = "list pane",
            )
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).beside(store.buddyRise).beside(store.buddyRound)) {
                // Screen sharing, above every view: the banner with Stop for as long
                // as a share is accepted or live, and the consent cards.
                ShareStrip(store.shares)
                NotConnectedStrip(store)
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    NavRail(
                        current = view,
                        chats = chats.size,
                        chatsRunning = chats.count { it.running },
                        sessions = listedSessions.size,
                        sessionsWaiting = listedSessions.count { it.state == "attention" },
                        rounds = rounds.size,
                        roundsWanting = rounds.count { it.lastRun?.status == "action" },
                        roundsRunning = rounds.count { it.running },
                        devices = machines.size,
                        devicesOnline = machines.count { it.online },
                        devicesBusy = machines.count { g -> g.rows.any { it.running } },
                        pads = if (padsAvailable == true) pads else null,
                        offered = offered,
                        projects = projects.size,
                        // ⚠ THE DAEMON'S OWN ROLLUP, AND IT EXCLUDES EVERY LEAD.
                        // `waiting` and `busy` count members only — a lead is
                        // always there, and counting it would make every project
                        // read as one session busier than it is.
                        projectsWaiting = projects.sumOf { it.waiting },
                        projectsBusy = projects.sumOf { it.busy },
                        apps = appList.apps.size,
                        // Only a real `false`. A row nobody has probed is `null`,
                        // and after a daemon restart that is every row. A row that
                        // answers here but not where your devices are counts too:
                        // it is a door the reader cannot walk through.
                        appsDown = appList.apps.count {
                            it.up == false || it.reachable.ok == false
                        },
                        // The 5-hour session window, under the Status icon. Computed
                        // here because this is where both halves already are; the rail
                        // draws whatever it is handed and nothing when that is null.
                        sessionUsage = SessionUsageFill.of(headroom, statusHeadroomOf(headroom) ?: status?.headroom),
                        // The dot on Settings while a verified update waits there.
                        updateReady = updateMark?.version,
                        onSelect = { store.openView(it) },
                    )
                    VerticalDivider(color = LocalHuginnColors.current.outlineHairline)

                    if (showsList) {
                        // TWO BOXES, and the inner one is the reason it slides rather
                        // than squashes. The outer is what the Row measures, so it is
                        // what narrows to nothing; the inner holds the list at its real
                        // width throughout and the clip eats the difference.
                        //
                        // ⚠⚠ `requiredWidth`, NEVER `width`, AND IT SHIPPED WRONG ONCE.
                        // `Modifier.width` is a PREFERENCE: it is coerced into whatever
                        // constraints arrive, so an inner box asking for 320dp inside an
                        // outer that has animated down to 90 measures 90 — and the whole
                        // list re-lays-out on every frame of the slide. The list header's
                        // "+ Ask" stacked vertically and every title re-truncated, sixty
                        // times a second, to say "gone". `requiredWidth` ignores the
                        // incoming constraints, which is exactly what a thing being
                        // clipped rather than resized needs. It is the same trap the
                        // notch below documents and solves with `requiredSize`.
                        //
                        // ⚠⚠ AND THE FIX FOR THAT ONE BROUGHT ITS OWN, WHICH ALIGNMENT
                        // CANNOT REACH. A `requiredWidth` child VIOLATES its parent's
                        // max width, and Compose does not simply let the overflow hang
                        // off the end: `Placeable` coerces the reported width back into
                        // the constraints and then places the real content at
                        // `apparentToRealOffset` — `(coerced - measured) / 2` — so an
                        // oversized child is silently CENTRED. The measured shift was
                        // exactly `(320 - W) / 2` at every width. `contentAlignment`
                        // does not help and reading it as the pin is the mistake: it
                        // only chooses between positions the constraints can satisfy,
                        // and this child's size is not one of them. So the pane ate its
                        // names FIRST — "…ons 2", "…ress Huginn development notes" —
                        // which is the opposite of the intent.
                        //
                        // `wrapContentWidth(Start, unbounded = true)` is the mechanism
                        // that actually pins it: measure the child with NO width bound
                        // (so nothing is violated and nothing re-wraps), report the
                        // parent's width (so nothing is centred), and place the child's
                        // start edge at zero. The overflow then hangs off the end where
                        // the outer box's clip eats it, and the pane closes toward the
                        // RAIL with the names — the left-hand column of every list here
                        // — the last thing to go.
                        Box(
                            Modifier.width((paneWidth * openFraction).dp).fillMaxHeight()
                                .clipToBounds(),
                        ) {
                            Box(
                                Modifier
                                    .wrapContentWidth(align = Alignment.Start, unbounded = true)
                                    .requiredWidth(paneWidth.dp)
                                    .fillMaxHeight(),
                            ) {
                                Column(Modifier.fillMaxSize()) {
                                    // A verified update, ONCE, above whichever list is open —
                                    // chats, sessions, projects or pages. It was drawn inside the
                                    // chat and session branches only, so a window that reopened on
                                    // Projects or Pages showed no notice at all (owner, 2026-11-01).
                                    // Above the first-run offer below in the same slot and shape: the
                                    // one card a reader sees first is the one about to restart the app.
                                    if (view in UPDATE_NOTICE_VIEWS) {
                                        updateNotice?.let { ready -> UpdateNotice(store, ready) { copy(it) } }
                                    }
                                    BuddyHome(store, Modifier.weight(1f)) {
                                        when (view) {
                                            View.CHATS -> Column(Modifier.fillMaxSize()) {
                                                // First-launch offer, once and dismissible: the
                                                // machine may be able to SERVE, and the only
                                                // door was a Settings section nobody is told
                                                // about. Gone forever on either button, and
                                                // never shown once anything already serves.
                                                //
                                                // ⚠ "Set up" NOW DEEP-LINKS INTO THE FLOW at
                                                // its local-AI step, rather than dropping the
                                                // reader at the top of Settings and leaving
                                                // them to find the section — which is what it
                                                // did, and is why this card was the closest
                                                // thing to a first-run flow that never became
                                                // one. Two doors onto one flow, not two paths.
                                                val offerSeen by store.settings.localOfferSeen.collectAsState(initial = true)
                                                if (!offerSeen && devices.none { it.scope == "generate" }) {
                                                    Surface(
                                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                                                    ) {
                                                        Column(Modifier.padding(12.dp)) {
                                                            Text("Local AI on this computer", style = MaterialTheme.typography.labelLarge)
                                                            Text(
                                                                "This computer may be able to run small AI models of its own, for " +
                                                                "your chats. You see what would be downloaded before it is.",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            )
                                                            Row(
                                                                horizontalArrangement = Arrangement.End,
                                                                modifier = Modifier.fillMaxWidth(),
                                                            ) {
                                                                TextButton(onClick = {
                                                                    act { store.settings.setLocalOfferSeen() }
                                                                    SetupHost.ifReady { it.openAt(SetupStep.LOCAL_AI) }
                                                                }) { Text("Set up") }
                                                                TextButton(onClick = {
                                                                    act { store.settings.setLocalOfferSeen() }
                                                                }) { Text("Not now") }
                                                            }
                                                        }
                                                    }
                                                }
                                                Box(Modifier.weight(1f)) {
                                                    ChatsList(
                                                        chats = chats,
                                                        loaded = loaded,
                                                        activeId = chatId,
                                                        selection = chatSel,
                                                        onSelect = { chatSel = it },
                                                        onOpen = { store.openChat(it) },
                                                        onNew = { mode ->
                                                            val early = store.keyboard.ahead.begins()
                                                            act {
                                                                store.openNewChat(early) { store.client.createChat(mode) }
                                                                store.refreshChats()
                                                            }
                                                        },
                                                        onNewLocal = if (devices.any { it.scope == "generate" && it.online }) {
                                                            { store.keyboard.ahead.begins().let { early -> act { store.startLocalChat(early) } } }
                                                        } else {
                                                            null
                                                        },
                                                        verbs = chatVerbs,
                                                        rows = chatRows,
                                                    )
                                                }
                                            }
                                            View.SCRATCHPADS -> ScratchpadsList(store)
                                            View.PROJECTS -> ProjectsList(store)
                                            View.SETTINGS -> SettingsNavPane(store, settingsPane)
                                            View.SESSIONS -> Column(Modifier.fillMaxSize()) {
                                                Box(Modifier.weight(1f)) {
                                                    SessionsList(
                                                        asks = { store.client.sessionQuestions(it) },
                                                        sessions = listedSessions,
                                                        inProjects = sessionSplit.inProjects.size,
                                                        projectCount = projects.size,
                                                        onOpenProjects = if (View.PROJECTS in offered) ({ store.openView(View.PROJECTS) }) else null,
                                                        loaded = sessionsLoaded,
                                                        activeName = sessionName,
                                                        selection = sessionSel,
                                                        onSelect = { sessionSel = it },
                                                        onOpen = { if (sessionAddressable(it)) store.openSession(it) },
                                                        onNew = { store.keyboard.ahead.opens(); namingSession = true },
                                                        verbs = sessionVerbs,
                                                        archives = if (archiveAvailable == true) archives else emptyList(),
                                                        archiveAvailable = archiveAvailable,
                                                        onRevive = { row -> act { store.reviveArchive(row) } },
                                                        onCopyResume = { row -> ArchiveRules.resumeCommandOf(row)?.let { copy(it) } },
                                                        onForgetArchive = { confirming = ConfirmTarget.ForgetArchive(it) },
                                                        // READ it without bringing it back: the
                                                        // detail pane, read only, no decision made.
                                                        onViewArchive = { store.openArchive(it) },
                                                        restartHolds = restartHolds,
                                                    )
                                                }
                                            }
                                            else -> Unit
                                        }
                                    }
                                }
                            }
                        }
                        Seam(
                            collapsed = listShut,
                            onDrag = { store.settings.nudgeListWidth(it) },
                            // A reset on a SHUT seam has to include being on screen at
                            // all: "put it back the way it was meant to be" cannot
                            // sanely mean resizing something nobody can see. Expanding
                            // and resetting together is the only reading of a
                            // double-click here that leaves anything to look at.
                            onReset = {
                                store.revealList()
                                store.settings.resetListWidth()
                            },
                            // ONE verb with the window's key handler, which is the
                            // only way the notch and Ctrl+B can keep meaning the
                            // same thing on a narrow window.
                            onToggle = { store.toggleList() },
                        )
                    }

                    Column(Modifier.fillMaxSize()) {
                        when (view) {
                            View.CHATS -> {
                                val open = chatId
                                if (open != null) {
                                    ChatView(store.client, open)
                                } else {
                                    // The copy knows whether the list it points at is
                                    // on screen — see [noChatOpenCopy].
                                    val copy = noChatOpenCopy(listShut)
                                    NothingOpen("No chat open", copy.sentence, copy.routes)
                                }
                            }

                            View.SESSIONS -> {
                                // Hoisted rather than `sessionName!!`: a `by`-delegated
                                // value is not smart-cast across the read, and `!!` on
                                // the owner's daily driver is a crash waiting for a race.
                                val open = sessionName
                                val archive = archiveRead
                                if (open != null) {
                                    SessionView(store, open, onRestart = sessionVerbs.restart) { menuOfSession(open) }
                                } else if (archive != null) {
                                    // ⚠⚠ NO COMPOSER, AND THE SHELL IS WHERE THAT IS
                                    // DECIDED. `SessionView` above builds a composer,
                                    // a send queue, a Screen tab and a menu of verbs,
                                    // every one of which addresses a tmux session BY
                                    // NAME — and an archive's session is gone, its name
                                    // reused on this host within hours. So this branch
                                    // draws the shared read-only view and nothing else.
                                    // `ArchivedTranscriptViewTest` greps it for exactly
                                    // that. Reviving stays on the archived row, beside
                                    // the warning about a swept transcript.
                                    // Centred (owner, 10-01) — the left-snap was Status's alone.
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                                        ArchivedTranscriptView(
                                            events = archive.page?.events.orEmpty(),
                                            title = archive.title,
                                            truncated = archive.page?.transcriptTruncated == true,
                                            onCopy = { copy(it) },
                                            note = archive.note,
                                            // ⚠ D-24, AND ON THE WHOLE VIEW rather than on its
                                            // rows. An archived conversation is a conversation
                                            // and was running to the window edge at 2196px like
                                            // the live one; but this view owns its own
                                            // `LazyColumn` in `:ui`, so the shell cannot reach
                                            // the rows — the cap goes on what the shell CAN
                                            // reach, which makes the whole read-only pane one
                                            // capped, left-snapped column. Cap before fill.
                                            modifier = Modifier
                                                .widthIn(max = Frame.transcript)
                                                .fillMaxWidth(),
                                        )
                                    }
                                } else if (sessionEnded != null) {
                                    // ⚠⚠ THE PANE OWES AN ACCOUNT OF WHERE THE
                                    // CONVERSATION WENT. A session that wraps up
                                    // under the reader used to drop straight to the
                                    // first-run empty state — "No session open /
                                    // Every tmux session on the host is on the
                                    // left…" — over a transcript being read a
                                    // second earlier, and because a wrapped-up
                                    // session is not archived it was then not
                                    // reachable from anywhere in the UI.
                                    //
                                    // What the card can offer depends on what the
                                    // host kept, and that answer can still ARRIVE:
                                    // a graceful archive lands its row seconds
                                    // later, `archives` is polled, and the card
                                    // upgrades itself in place. Matched by name AND
                                    // time, because a tmux name is reused within
                                    // hours — see [archiveFor].
                                    val ended = sessionEnded!!
                                    val row = archiveFor(archives, ended.name, ended.atMs)
                                    SessionEndedCard(
                                        copy = sessionEndedCopy(ended.name, ended.title, row),
                                        onOpenArchive = { id ->
                                            archives.firstOrNull { it.id == id }?.let { store.openArchive(it) }
                                        },
                                        onCopyResume = { copy(it) },
                                        typed = ended.typed,
                                        onDismiss = { store.clearSessionEnded() },
                                        waiting = ended.waiting,
                                        onCopyWaiting = { copy(ended.waiting.joinToString("\n\n")) },
                                    )
                                } else {
                                    val copy = noSessionOpenCopy(listShut)
                                    NothingOpen("No session open", copy.sentence, copy.routes)
                                }
                            }

                            View.SCRATCHPADS -> ScratchpadsDetail(store)

                            // Full width, like Status: a Round row already carries its
                            // report, so there is no detail half to split off.
                            View.PROJECTS -> ProjectsDetail(store)

                            View.ROUNDS -> RoundsPane(store)
                            View.DEVICES -> DevicesPane(store)
                            // Both columns, like Devices: an app row already
                            // carries everything there is to say about a URL.
                            View.APPS -> AppsPane(store)

                            View.STATUS -> StatusView(status, plan, usage, route, watchConnected)
                            View.GARDEN -> DarkGround { Surface(color = MaterialTheme.colorScheme.background) { GardenPane(store) } }
                            // The whole store: each category page takes a different
                            // corner of it — accounts, headroom, the device runner,
                            // the updater, the diagnostics report.
                            View.SETTINGS -> SettingsView(store, settingsPane)
                        }
                    }
                }

                StatusLine(
                    view = view,
                    route = route,
                    routeName = routeBook.activeName,
                    watchConnected = watchConnected,
                    notifyEnabled = notifyEnabled,
                    chats = chats,
                    sessions = listedSessions,
                    rounds = rounds,
                    devices = devices,
                    pads = pads,
                    projects = projects,
                    apps = appList.apps,
                    selected = if (view == View.SESSIONS) sessionSel.size else chatSel.size,
                    error = error,
                    onDismissError = { store.clearError() },
                    onOpenSession = { store.openSession(it) },
                    onClearSelection = { if (view == View.SESSIONS) sessionSel = Selection() else chatSel = Selection() },
                    notSent = notSent.firstOrNull(),
                    onCopyWords = { store.notSent.read(it, ::copy) },
                    onReadWords = { store.notSent.read(it) },
                )
            }
            BuddyOutside(store)
            BuddyBirths(store)
            BuddyRulesOnTop(store)

            if (namingSession) {
                // The recents for the directory dropdown, read when the dialog
                // opens. A daemon without the route (older than 3.17) 404s: no
                // dropdown, the field still works.
                var recent by remember { mutableStateOf<com.silencelen.huginn.data.RecentDirs?>(null) }
                var createError by remember { mutableStateOf<String?>(null) }
                var creating by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { recent = runCatching { store.client.recentDirs() }.getOrNull() }
                NewSessionDialog(
                    taken = sessions.map { it.name }.toSet(),
                    recent = recent,
                    serverError = createError,
                    busy = creating,
                    onDismiss = { namingSession = false; store.keyboard.ahead.leaves() },
                    kept = store.drafts.drafts.collectAsState().value[NEW_SESSION],
                    onConfirm = { name, cwd -> if (!creating) {
                        val early = store.keyboard.ahead.claims()
                        creating = true
                        createError = null
                        scope.launch {
                            // Open what tmux CALLED it. The host reads the name back
                            // rather than echoing the request, because tmux rewrites
                            // a '.' to '_' and still succeeds — opening the requested
                            // name would 404 on everything after it.
                            //
                            // THE DIALOG STAYS UP ON A REFUSAL: a directory that is
                            // not on the server comes back 400 with the reason, and
                            // the person fixes the path rather than retyping the name.
                            // It is opened before the list is read again: the first message is being typed.
                            runCatching { store.openNewSession(early) { store.client.createSession(name, cwd) } }
                                .onSuccess {
                                    namingSession = false
                                    store.refreshSessions()
                                }
                                .onFailure { createError = LinkWords.of(it, "The session could not be created.") }
                            creating = false
                        }
                    } },
                )
            }

            renaming?.let { target ->
                (target as? RenameTarget.OfSession)?.let { WhileThere(store, it.since) { renaming = null } }
                RenameDialog(
                    target = target,
                    onDismiss = { renaming = null },
                    onConfirm = { next ->
                        renaming = null
                        when (target) {
                            is RenameTarget.OfChat -> act {
                                store.client.renameChat(target.id, next)
                                store.refreshChats()
                            }
                            is RenameTarget.OfSession -> if (store.toldStillThere(listOf(target.id), target.since).isNotEmpty()) act {
                                // What stands in the new name's box already was for another one, which is over.
                                val old = store.drafts[DraftBook.sessionKey(next)]
                                store.renames(target.id) {
                                    store.client.renameSession(target.id, next, target.since[target.id])
                                    // At one go, and on the window's thread: a letter that is typed
                                    // in between, or a message that comes back, would be in the draft
                                    // of a name that nothing reads any more.
                                    store.inTurn {
                                        store.keysFirst()
                                        store.underWay.renamed(target.id, next)
                                        // MOVED, not dropped. A session's draft is keyed by
                                        // name, so a rename orphans it under a key nothing
                                        // will ever read again — and half a typed instruction
                                        // is worth keeping across a rename. The phone has done
                                        // this since sessions became renameable.
                                        store.drafts.move(
                                            DraftBook.sessionKey(target.id),
                                            DraftBook.sessionKey(next),
                                            old,
                                        )
                                        store.sentHistory.move(
                                            DraftBook.sessionKey(target.id),
                                            DraftBook.sessionKey(next),
                                        )
                                        store.queuedDrafts.move(target.id, next)
                                        store.calls(target.id, next)
                                        // The open session is addressed by name, so a rename
                                        // that did not follow leaves the detail pane polling a
                                        // session that no longer exists.
                                        if (store.sessionName.value == target.id) store.openSession(next)
                                    }
                                }
                                store.refreshSessions()
                            }
                        }
                    },
                )
            }

            // Of a project, asked from the palette. Both halves of that page have their own.
            ProjectQuestions(store, asking.projects, projects, store.scope)

            confirming?.let { asked ->
                if (asked is ConfirmTarget.OfSessions) WhileThere(store, asked.since) { there -> confirming = asked.of(there) }
                ConfirmDialog(
                    target = asked,
                    names = when (asked) {
                        is ConfirmTarget.DeleteChats -> asked.ids.map { id -> chats.firstOrNull { it.id == id }?.title?.ifBlank { null } ?: "Chat ${id.take(8)}" }
                        is ConfirmTarget.OfSessions -> asked.names
                        else -> emptyList()
                    },
                    onDismiss = { confirming = null },
                    instead = (asked as? ConfirmTarget.InterruptAsking)?.let { Instead(InterruptWords.SHOW) { store.showsQuestion(it.name) } },
                    onConfirm = {
                        confirming = null
                        // Once more, and only those that were asked about: the list may have come between the question and the yes.
                        val target = if (asked is ConfirmTarget.OfSessions) asked.of(store.toldStillThere(asked.names, asked.since)) else asked
                        when (target) {
                            null -> Unit
                            // The drafts go with the targets. The detail views already
                            // clear the OPEN one when it vanishes underneath them, but
                            // a multi-select delete from the list never opens the other
                            // rows — and the draft map is rewritten whole on every
                            // save, so an orphan is paid for on every keystroke in
                            // every other target, forever.
                            is ConfirmTarget.DeleteChats -> act {
                                // Per chat, each with its own cleanup: one refusal (a
                                // run in flight) must not abort the loop mid-way and
                                // leave already-deleted chats' drafts orphaned — the
                                // exact cost the comment above says this exists to
                                // prevent. The refusals that do happen are collected
                                // and NAMED, not reported as one anonymous 409.
                                val refused = mutableListOf<String>()
                                target.ids.forEach { id ->
                                    runCatching { store.client.deleteChat(id) }
                                        .onSuccess {
                                            store.underWay.deleted(DraftBook.chatKey(id))
                                            store.drafts.clear(DraftBook.chatKey(id))
                                            store.sentHistory.clear(DraftBook.chatKey(id))
                                            if (store.chatId.value == id) store.openChat(null)
                                        }
                                        .onFailure { e ->
                                            val name = chats.firstOrNull { c -> c.id == id }?.title ?: id.take(8)
                                            refused += "$name (${LinkWords.of(e, "refused")})"
                                        }
                                }
                                chatSel = Selection()
                                store.refreshChats()
                                check(refused.isEmpty()) { "not deleted: ${refused.joinToString("; ")}" }
                            }
                            // Per session, like the chats above: one refusal must not
                            // leave the rest running. The store names the refusals.
                            is ConfirmTarget.KillSessions -> act {
                                sessionSel = Selection()
                                store.killSessions(target.names, target.since)
                            }
                            // A soft end SENDS a message; the session lives on and may
                            // even stay (a wrap-up question cancels the auto-end) — so
                            // drafts and history are deliberately NOT cleared there.
                            is ConfirmTarget.SoftEndSessions -> act { store.softEndSessions(target.names, target.since) }
                            // The one place `force` is ever sent: the reader was
                            // told somebody is attached and said go ahead.
                            is ConfirmTarget.RestartAttached -> act { store.restartSession(target.name, force = true, createdAt = target.since[target.name]) }
                            is ConfirmTarget.InterruptAsking -> act { store.client.sendKeys(target.name, keys = listOf("Escape"), createdAt = target.since[target.name]) }
                            // Drafts and history ARE cleared, unlike a wrap-up:
                            // this session is going, and the text typed at it is
                            // not coming with it. The store re-throws a refusal so
                            // the daemon's own sentence ("answer the waiting
                            // question first…") reaches the status line intact.
                            is ConfirmTarget.ArchiveSessions -> act {
                                store.archiveSessions(target.names, since = target.since)
                                if (store.sessionName.value in target.names) store.openSession(null)
                                sessionSel = Selection()
                            }
                            is ConfirmTarget.ForgetArchive -> act { store.deleteArchive(target.row) }
                        }
                    },
                )
            }
        }
    }
}

// -------------------------------------------------------------------- rail

/**
 * WHAT THE RAIL OFFERS, in the order it draws it — and the one answer the palette
 * and the keyboard ask too.
 *
 * ⚠⚠ A FEATURE PROBE HIDES THREE DOORS, NOT ONE. Pages, Projects and Apps
 * each exist only on a daemon that answers their route, and each has a rail icon,
 * a palette row and (for two of them) a chord. Deciding that three times gave the
 * page panel its own bug once already — a flag that said "open" against a daemon
 * with no pages, and an Escape that closed something nobody could see. One list,
 * three readers.
 *
 * ⚠ NULL HIDES, exactly as `false` does, and that is the interesting half. Null
 * means the probe has not answered yet — a rail that guessed optimistically would
 * draw an item for a second and then take it away, moving every icon under it
 * while somebody was reaching for one. Appearing a second late is invisible;
 * disappearing under the pointer is not.
 *
 * The five unconditional views are here as well, even though nothing can hide
 * them, so this list IS the rail rather than the exceptions to it.
 *
 * The garden is the last one: whatever hides it moves no other.
 */
fun railViews(
    padsAvailable: Boolean?,
    projectsAvailable: Boolean?,
    appsAvailable: Boolean?,
    garden: Boolean = false,
): List<View> = buildList {
    add(View.CHATS)
    add(View.SESSIONS)
    // Projects sits under Sessions because a project IS a set of sessions; the
    // reader walking down the rail meets the sessions, then the clusters of them.
    if (projectsAvailable == true) add(View.PROJECTS)
    add(View.ROUNDS)
    add(View.DEVICES)
    if (appsAvailable == true) add(View.APPS)
    if (padsAvailable == true) add(View.SCRATCHPADS)
    add(View.STATUS)
    if (garden) add(View.GARDEN)
    add(View.SETTINGS)
}

/**
 * Whether this pass of the poll should ask `GET /v1/apps` again.
 *
 * ⚠⚠ UNTIL IT HAS ANSWERED, NOT ONCE. The old condition was `tick == 0 ||
 * view == APPS`, and on a fresh install tick 0 lands while the setup flow is
 * still open and no token has been saved: the call comes back 401, which is an
 * answer about the BEARER and not about the feature. Nothing asked again — and
 * the one place that would have, the Apps pane, is behind the rail item
 * [railViews] had just hidden. The page was therefore unreachable for the whole
 * first session while the daemon served four rows the entire time; Projects and
 * Pages survived the identical 401 only because they are refreshed every tick.
 *
 * So: null is "no answer yet" and gets asked again, `true`/`false` are answers
 * and stop the probing, and the pane in front of the reader keeps its own poll
 * either way because the ROWS move even when the feature question is settled.
 */
fun shouldProbeApps(available: Boolean?, view: View): Boolean =
    available == null || view == View.APPS

@Composable
private fun NavRail(
    current: View,
    chats: Int,
    chatsRunning: Int,
    sessions: Int,
    sessionsWaiting: Int,
    rounds: Int,
    roundsWanting: Int,
    roundsRunning: Int,
    devices: Int,
    devicesOnline: Int,
    devicesBusy: Int,
    /** Null when this daemon has no scratchpads, which removes the item entirely. */
    pads: List<Scratchpad>?,
    /**
     * What this host offers — [railViews]. An item whose view is not in here is
     * not drawn at all, which is what a 404 on a feature probe has to mean.
     */
    offered: List<View>,
    projects: Int,
    projectsWaiting: Int,
    projectsBusy: Int,
    apps: Int,
    /** Apps the reader cannot reach — down, or answering only on the host. Null verdicts are NOT counted. */
    appsDown: Int,
    /** The 5-hour session window under the Status icon; null draws no line. */
    sessionUsage: UsageFill?,
    /** A verified update's version, for the dot on Settings; null for none. */
    updateReady: String? = null,
    onSelect: (View) -> Unit,
) {
    Column(
        Modifier.width(Frame.railWidth).fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(vertical = Space.unit),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // ICONS with counts; the words live on hover. The rail used to SAY
        // "Chats / Sessions / Status" beside a list pane whose own header says
        // the same word — the same fact twice in adjacent columns (owner,
        // 2026-08-12). The icon carries the destination, the tooltip and the
        // icon's contentDescription carry the word, and the two facts the rail
        // was already the right place for stay: a count is the cheapest true
        // fact about a list, and the attention mark beside the terminal is the
        // same dot the row uses, because a second vocabulary for the same
        // state is how a legend becomes necessary.
        RailItem(
            icon = Icons.Outlined.Chat,
            label = "Chats",
            count = chats,
            active = current == View.CHATS,
            tip = railCountTip(nounFor(chats, "chat"), chats, chatsRunning, "running"),
            mark = if (chatsRunning > 0) MaterialTheme.colorScheme.primary else null,
        ) { onSelect(View.CHATS) }
        // ⚠ OBSERVED ONCE, 2026-08-27, AND NOT REPRODUCED: this row read 7 with
        // two sessions live — 7 being also the number of rail items when the
        // pages one is present. Looked into and NOT found to be positional state:
        // every count here is a PARAMETER (`sessions.size`, computed in Shell),
        // no RailItem remembers one, and Compose keys these by CALL SITE rather
        // than by ordinal — so the conditional `pads?.let` slot below cannot
        // shift a count between items the way an unkeyed `items()` loop would.
        // The likeliest reading is that it was simply right: this counts every
        // tmux session the daemon lists, not the ones actively working, so seven
        // sessions with two of them live is an ordinary Tuesday. If it recurs,
        // capture `sessions.map { it.name }` beside the badge before assuming a
        // rendering fault.
        RailItem(
            icon = Icons.Outlined.Terminal,
            label = "Sessions",
            count = sessions,
            active = current == View.SESSIONS,
            tip = railCountTip(nounFor(sessions, "session"), sessions, sessionsWaiting, needYou(sessionsWaiting)),
            mark = if (sessionsWaiting > 0) LocalHuginnColors.current.stateAttention else null,
        ) { onSelect(View.SESSIONS) }
        if (View.PROJECTS in offered) {
            RailItem(
                icon = Icons.Outlined.AccountTree,
                label = "Projects",
                count = projects,
                active = current == View.PROJECTS,
                tip = railCountTip(nounFor(projects, "project"), projects, projectsWaiting, needYou(projectsWaiting)),
                // ⚠ THE COUNTS EXCLUDE EVERY LEAD, because the daemon's rollup
                // does: a lead is always there, and counting it would make every
                // project on the rail read as one session busier than it is.
                // Same two colours as the rows, for the same reason a third
                // would need a legend.
                mark = when {
                    projectsWaiting > 0 -> LocalHuginnColors.current.stateAttention
                    projectsBusy > 0 -> MaterialTheme.colorScheme.primary
                    else -> null
                },
            ) { onSelect(View.PROJECTS) }
        }
        RailItem(
            icon = Icons.Outlined.Schedule,
            label = "Rounds",
            count = rounds,
            active = current == View.ROUNDS,
            tip = railCountTip(nounFor(rounds, "round"), rounds, roundsWanting, "needing you"),
            // The same two-colour vocabulary the rows above use, for the same
            // reason: a third meaning for a dot would need a legend.
            mark = when {
                roundsWanting > 0 -> LocalHuginnColors.current.stateAttention
                roundsRunning > 0 -> MaterialTheme.colorScheme.primary
                else -> null
            },
        ) { onSelect(View.ROUNDS) }
        RailItem(
            icon = Icons.Outlined.Computer,
            label = "Devices",
            count = devices,
            active = current == View.DEVICES,
            tip = railCountTip(nounFor(devices, "device"), devices, devicesOnline, "reachable"),
            // Busy is the only state worth a mark here. "Offline" is the normal
            // condition of a laptop and marking it would leave the rail permanently
            // lit for something nobody needs to do anything about.
            mark = if (devicesBusy > 0) MaterialTheme.colorScheme.primary else null,
        ) { onSelect(View.DEVICES) }
        if (View.APPS in offered) {
            RailItem(
                icon = Icons.Outlined.Dashboard,
                label = "Apps",
                count = apps,
                active = current == View.APPS,
                tip = railCountTip(nounFor(apps, "app"), apps, appsDown, "you cannot reach"),
                // ⚠ ONLY A REAL `false` MARKS. An app the host has not probed yet
                // is `null`, and after a daemon restart that is EVERY row — probe
                // state lives in memory. A rail that lit red for those would send
                // somebody to restart four healthy services.
                mark = if (appsDown > 0) MaterialTheme.colorScheme.error else null,
                failed = true,
            ) { onSelect(View.APPS) }
        }
        pads?.let { list ->
            RailItem(
                icon = Icons.Outlined.EditNote,
                // PAGES, which is what the palette, the panel, the list header and
                // the phone all call them. The rail was the last surface still
                // saying "Scratchpads" — the internal name — so the one word that
                // has to match across four surfaces matched on three.
                label = "Pages",
                count = list.size,
                active = current == View.SCRATCHPADS,
                // Short enough to land on one line of a 320dp card. The long
                // version read as a dangling half-sentence for as long as a
                // tooltip's text was being clipped rather than wrapped.
                tip = "Pages · your notes, and the one a message carries",
                // No mark. A page is only ever changed by the person reading this
                // rail, so there is nothing here that could need them — and a dot
                // that never means anything is a dot nobody reads.
                mark = null,
            ) { onSelect(View.SCRATCHPADS) }
        }
        RailItem(
            icon = Icons.Outlined.Speed,
            label = "Status",
            count = 0,
            active = current == View.STATUS,
            tip = "Status · your server, your plan and what is used",
            mark = null,
            // The ONE rail item that carries a reading as well as a destination:
            // this is where the usage lives, so the cheapest possible preview of
            // it belongs on the way in. Every other item passes null.
            fill = sessionUsage,
        ) { onSelect(View.STATUS) }
        if (View.GARDEN in offered) {
            RailItem(
                icon = Icons.Outlined.Nature,
                label = "Garden",
                count = 0,
                active = current == View.GARDEN,
                tip = "Garden · the buddy's family, and what it has made",
                mark = null,
            ) { onSelect(View.GARDEN) }
        }

        Spacer(Modifier.weight(1f))
        RailItem(
            icon = Icons.Outlined.Settings,
            label = "Settings",
            count = 0,
            active = current == View.SETTINGS,
            tip = "Settings · server, accounts, notifications, diagnostics" +
                (updateReady?.let { " · update $it is ready to install" } ?: ""),
            // The rail's "waiting on you" dot, the same one the Sessions item
            // uses: a verified update is a decision parked behind this icon, and
            // a third colour for it would need a legend. Later leaves it; Don't
            // remind me and the Settings switch take it down (UpdateReminder.mark).
            mark = if (updateReady != null) LocalHuginnColors.current.stateAttention else null,
        ) { onSelect(View.SETTINGS) }
    }
}

/** The list views that announce a parked update with [UpdateNotice]: every list a window can reopen on. */
internal val UPDATE_NOTICE_VIEWS: Set<View> = setOf(View.CHATS, View.SESSIONS, View.PROJECTS, View.SCRATCHPADS)

/**
 * The shared [UpdateNoticeCard] wired to this app: Install hands the parked file
 * to the updater and quits the way the Updates page does ([installThenQuit]), so
 * the installer can replace files this process holds open; a launch that did not
 * take leaves the window up and opens the Updates page, where the reason is. Copy
 * command takes the manual-install command for a kind this client cannot apply.
 * Later is this run's ([AppStore.updateLater]); Don't remind me is this version's
 * ([AppStore.updateSilence]).
 */
@Composable
private fun UpdateNotice(store: AppStore, ready: UpdateState.Ready, copy: (String) -> Unit) {
    val command = UpdateReminder.commandOf(ready.hint)
    UpdateNoticeCard(
        version = ready.version,
        line = UpdateReminder.firstLine(ready.notes),
        installable = ready.installable,
        hint = ready.hint,
        command = command,
        onInstall = { store.installUpdate() },
        onCopyCommand = { command?.let(copy) },
        onLater = { store.updateLater(ready.version) },
        onSilence = { store.updateSilence(ready.version) },
    )
}

/**
 * A rail item: the icon says where, the count says how much, the dot says "needs
 * you" — and the WORD lives in the tooltip and the icon's contentDescription,
 * because on the rail it only ever repeated the header of the pane it opened.
 * Selection is a surface tint and ink weight, NOT a left accent bar — house rule,
 * and the reason is that an accent bar is the single most legible tell of a
 * generated interface.
 */
@Composable
private fun RailItem(
    icon: ImageVector,
    label: String,
    count: Int,
    active: Boolean,
    tip: String,
    mark: Color?,
    /** The mark says that something has failed, not that somebody is waited for: it has another shape. */
    failed: Boolean = false,
    /** A hairline under the icon, for an item that also carries a reading. */
    fill: UsageFill? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Tip(tip) {
        Column(
            Modifier.fillMaxWidth()
                // The SAME "where you are" wash the open list row uses: one mark
                // with one meaning across the whole frame, rather than a grey here
                // and a different grey there.
                .background(
                    when {
                        active -> Tints.here
                        hovered -> Tints.hover
                        else -> Color.Transparent
                    }
                )
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon(Cursor(Cursor.HAND_CURSOR)))
                .focusMark(inset = 2.dp)
                .semantics { selected = active }
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
                .padding(vertical = Space.unit),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box {
                Icon(
                    icon,
                    contentDescription = label,
                    modifier = Modifier.size(20.dp),
                    tint = if (active) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // The mark rides the icon's shoulder rather than taking a row of
                // its own: same dot, same meaning, no second line to pay for.
                mark?.let {
                    StateSign(it, failed, Modifier.align(Alignment.TopEnd).offset(x = Space.hair, y = -Space.hair), Frame.markDot)
                }
            }
            // UNDER the icon and above the count: it belongs to the icon, and a
            // line below a number would read as underlining the number.
            fill?.let {
                Spacer(Modifier.height(Space.hair))
                UsageFillLine(it, Modifier.width(20.dp))
            }
            if (count > 0) {
                Spacer(Modifier.height(Space.hair))
                Text(
                    "$count",
                    style = DeskType.rowMeta,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// -------------------------------------------------------------------- seam

/**
 * The draggable seam and the notch on top of it: a 1px line inside an 8px hit
 * area, which is what a pointer needs and a thumb never had to care about. (It was
 * 5dp, sized to look right rather than to be grabbed.)
 *
 * Named `Seam` rather than `Splitter` because [com.silencelen.huginn.desktop.Splitter]
 * — the object holding the bounds, the reopen threshold and the width arithmetic —
 * is now called from inside it, and a composable sharing a name with the object it
 * consults is a line that reads two ways.
 *
 * WHAT EACH GESTURE MEANS depends on one thing only: whether the pane is there.
 *
 *   * **Open** — drag resizes, double-click resets the width, single-click does
 *     nothing on purpose so a stray click is inert rather than surprising.
 *     `combinedClickable` and `draggable` coexist deliberately: the drag consumes
 *     movement, the click consumes taps.
 *   * **Shut** — there is no width to change, so a drag OUTWARD past
 *     [Splitter.REOPEN_PULL] brings the pane back instead, and a double-click does
 *     the same. The way back is exactly where the way out was, which is the whole
 *     argument for keeping the seam at full size with nothing beside it.
 *
 * The notch is a separate hit target sitting on top, and the box that holds them
 * both carries NO pointer modifiers of its own. That is load-bearing: the notch is
 * wider than the seam and overhangs it, and a parent that handled pointers itself
 * would be asked about a point outside its own bounds and answer for its children.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Seam(
    collapsed: Boolean,
    onDrag: (Float) -> Unit,
    onReset: () -> Unit,
    onToggle: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    // The gesture in progress, reset by `onDragStarted` rather than keyed on
    // `collapsed`: the pull that reopens FLIPS `collapsed` halfway through
    // itself, so a key on that state would clear the very "already fired" mark
    // that has to outlive it.
    var pull by remember { mutableStateOf(Splitter.NO_PULL) }
    Box(Modifier.width(Frame.splitterHit).fillMaxHeight()) {
        Box(
            Modifier.fillMaxSize()
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
                // Not a stop for the keyboard: a press of it does nothing. Ctrl [ ] and \ move the seam, and the notch is a stop of its own.
                .focusProperties { canFocus = false }
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    onDoubleClick = onReset,
                    onClick = {},
                )
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        when {
                            // Whatever is left of the pull that reopened the pane.
                            // The `collapsed` read has already flipped by now, so
                            // without this the tail of the gesture lands on the
                            // resize branch and nudges the width the reopen just
                            // restored — momentum arriving as intent.
                            pull.spent -> Unit
                            !collapsed -> onDrag(delta)
                            else -> {
                                val next = Splitter.pull(pull, delta)
                                if (Splitter.fired(pull, next)) onToggle()
                                pull = next
                            }
                        }
                    },
                    // A gesture is the unit here, so the accumulator belongs to
                    // one: the next drag starts clean and resizes normally.
                    onDragStarted = { pull = Splitter.NO_PULL },
                ),
            contentAlignment = Alignment.Center,
        ) {
            // ONE RULE, NOT TWO. With the pane shut the seam sits against the
            // rail's own VerticalDivider — two hairlines 5px apart, which reads as
            // a double rule somebody forgot to clean up rather than as a seam. So
            // the seam draws nothing while collapsed: the rail's divider is the
            // line, the notch sits on it, and the 8dp strip goes on being the drag
            // and double-click target while drawing no ink at all. The notch is
            // what marks where it is, which is the whole reason a hidden target is
            // findable.
            //
            // Expanded, unchanged: the line thickens on hover rather than lighting
            // up, because the seam should say "grabbable", not "selected".
            if (!collapsed) {
                Box(
                    Modifier.width(if (hovered) 2.dp else 1.dp).fillMaxHeight()
                        .background(
                            if (hovered) MaterialTheme.colorScheme.outline
                            else MaterialTheme.colorScheme.outlineVariant
                        )
                )
            }
        }
        SeamNotch(collapsed = collapsed, onToggle = onToggle)
    }
}

/**
 * The notch: a drawer pull on the top of the seam, and the only element in the
 * frame that straddles rather than sits beside.
 *
 * `requiredSize` rather than `size` because it has to be WIDER than the 8dp column
 * it lives in — 3dp of overhang each side is what makes it read as a tab attached
 * to a line rather than a button parked next to one. A plain `size` would be
 * clamped to the parent's 8dp and the whole shape would collapse into the seam.
 *
 * QUIET AT REST, PRESSABLE ON HOVER, NEVER SELECTED. Same doctrine as the seam's
 * own hover-thicken and the same two colours: [outlineVariant] and muted ink until
 * the pointer arrives, [outline] and full ink once it has. No tint, no accent fill,
 * no shadow — a lit-up pull would claim to be the state of the pane rather than a
 * way to change it, and an accent fill is the house's most legible tell of a
 * generated interface.
 *
 * The chevron points at what the click DOES, not at where the pane is: ‹ while the
 * list is open ("this shuts it"), › while it is shut ("this brings it back").
 *
 * ⚠ AND IT FOLLOWS THE LINE IT STRADDLES, WHICH MOVES. Centred in the 8dp strip
 * the notch lands on the seam's own rule for free — but only while the seam draws
 * one. Shut, the seam is blank and the rail's divider just outside the strip is
 * the only rule left, so the notch has to step out to meet it or the line comes
 * out through its left edge and the tab reads as hanging off the divider rather
 * than riding it. [Frame.notchCollapsedShift] is that step; the offset is a
 * layout one, so the click target goes with it.
 */
@Composable
private fun BoxScope.SeamNotch(collapsed: Boolean, onToggle: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Frame.notchCorner)
    val what = if (collapsed) "Show list" else "Hide list"
    Tip(
        what,
        Modifier.align(Alignment.TopCenter)
            .offset(x = if (collapsed) -Frame.notchCollapsedShift else 0.dp)
            .padding(top = Frame.notchInset)
            .requiredSize(width = Frame.notchWidth, height = Frame.notchHeight),
    ) {
        Box(
            Modifier.fillMaxSize()
                .clip(shape)
                // surfaceVariant is the rail's own ground: the notch is a piece of
                // frame, raised just enough to be a thing rather than a gap.
                .background(scheme.surfaceVariant)
                .border(1.dp, if (hovered) scheme.outline else scheme.outlineVariant, shape)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon(Cursor(Cursor.HAND_CURSOR)))
                .focusMark(shape).clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (collapsed) Icons.Outlined.ChevronRight else Icons.Outlined.ChevronLeft,
                contentDescription = what,
                modifier = Modifier.size(Frame.notchChevron),
                tint = if (hovered) scheme.onSurface else scheme.onSurfaceVariant,
            )
        }
    }
}

// ------------------------------------------------------------- status line

/** The keyboard's line round bare words of the status line: outside them, or it goes through the first and the last letter. */
private val ROUND_WORDS = (-4).dp

/**
 * The foot of the window: route, stream, work, selection, error.
 *
 * NOT A TOAST AND NOT A BANNER. Both of those are events; this is a condition, and
 * a condition belongs somewhere that does not move. It also replaces the error
 * banner that used to push the detail pane down 26px on every transient network
 * error — the same information, in the place already reserved for it, with the
 * full text on hover and a click to dismiss.
 */
@Composable
internal fun StatusLine(
    view: View,
    route: String,
    /** The owner's name for the active pin. Empty when nothing is pinned yet. */
    routeName: String,
    watchConnected: Boolean,
    notifyEnabled: Boolean,
    chats: List<Chat>,
    sessions: List<Session>,
    rounds: List<Round>,
    devices: List<Device>,
    pads: List<Scratchpad>,
    projects: List<ProjectRow>,
    apps: List<App>,
    selected: Int,
    error: String?,
    onDismissError: () -> Unit,
    onOpenSession: (String) -> Unit,
    onClearSelection: () -> Unit,
    /** Words that no box has any more. They stand before everything else here until somebody has read them: a click beside the one that is meant would lose them. */
    notSent: NotSentWords.One? = null,
    onCopyWords: (NotSentWords.One) -> Unit = {},
    onReadWords: (NotSentWords.One) -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    // Those that ask something first, as in the tray's menu: a click opens the first of them.
    val waiting = sessions.filter { it.state == "attention" }.sortedBy { SessionNeeds.stopped(it.state, it.needs) }
    val working = sessions.count { it.state == "running" } + chats.count { it.running }

    HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
    Row(
        Modifier.fillMaxWidth().height(Frame.statusHeight.forText)
            .background(if (error != null || notSent != null) scheme.error.copy(alpha = 0.12f) else scheme.surfaceVariant)
            .padding(horizontal = Space.wide),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.wide),
    ) {
        if (notSent != null) {
            Tip(notSent.line, Modifier.weight(1f)) {
                Text(notSent.line, style = DeskType.status, color = scheme.error, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            for ((what, does) in listOf("Copy" to onCopyWords, "Dismiss" to onReadWords)) Text(
                what, style = DeskType.status, color = scheme.primary,
                modifier = Modifier.pointerHoverIcon(PointerIcon(Cursor(Cursor.HAND_CURSOR)))
                    .focusMark(inset = ROUND_WORDS).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button) { does(notSent) },
            )
        } else if (error != null) {
            Tip(
                "${LinkWords.causeOf(error) ?: error}\n\nClick to dismiss. Huginn goes on trying by itself.",
                Modifier.weight(1f),
            ) {
                Text(
                    LinkWords.plain(error),
                    style = DeskType.status,
                    color = scheme.error,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier
                        .pointerHoverIcon(PointerIcon(Cursor(Cursor.HAND_CURSOR)))
                        .focusMark(inset = ROUND_WORDS).clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = onDismissError,
                        ),
                )
            }
        } else {
            // What is happening, in the order it matters. "Waiting on you" first,
            // because it is the only item that is about the reader.
            // It can be a whole sentence, so what stands beside it has its room first.
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.wide),
            ) {
                if (waiting.isNotEmpty()) {
                    val one = waiting.singleOrNull()?.let { SessionNeeds.line(it.name, it.state, it.needs) }
                    Tip(
                        (one ?: waiting.joinToString(", ") { it.name }) + "\n\nClick to open the first one.",
                        Modifier.weight(1f, fill = false),
                    ) {
                        Row(
                            Modifier
                                .pointerHoverIcon(PointerIcon(Cursor(Cursor.HAND_CURSOR)))
                                .focusMark(inset = ROUND_WORDS).clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null, role = Role.Button) { onOpenSession(waiting.first().name) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(Frame.markDot).clip(CircleShape).background(LocalHuginnColors.current.stateAttention))
                            Spacer(Modifier.width(Space.tight))
                            Text(
                                one ?: "${waiting.size} sessions need you",
                                style = DeskType.status,
                                color = LocalHuginnColors.current.stateAttention,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (working > 0) {
                    Tip("Sessions and chats that are working right now") {
                        Text("$working working", style = DeskType.status, color = scheme.onSurfaceVariant)
                    }
                }
                if (waiting.isEmpty() && working == 0) {
                    Text("Idle", style = DeskType.status, color = scheme.onSurfaceVariant)
                }
            }
            // NO HEADROOM PILL. It sat here from 3.0.0 and said a third time what
            // the Status pane and the fill under the rail's Status icon already say
            // — and this is the one of the three nothing navigates to on purpose.
            if (selected > 1) {
                Tip("Click to clear the selection") {
                    Text(
                        "$selected selected",
                        style = DeskType.status,
                        color = scheme.primary,
                        modifier = Modifier
                            .pointerHoverIcon(PointerIcon(Cursor(Cursor.HAND_CURSOR)))
                            .focusMark(inset = ROUND_WORDS).clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = onClearSelection,
                            ),
                    )
                }
            }
            Text(
                when (view) {
                    View.CHATS -> countWords(chats.size, "chat")
                    View.SESSIONS -> countWords(sessions.size, "session")
                    View.ROUNDS -> countWords(rounds.size, "round")
                    // Machines, not credential rows — same count as the rail badge.
                    View.DEVICES -> countWords(groupByMachine(devices).size, "device")
                    View.SCRATCHPADS -> countWords(pads.size, "page")
                    View.PROJECTS -> countWords(projects.size, "project")
                    View.APPS -> countWords(apps.size, "app")
                    View.STATUS -> "status"
                    View.SETTINGS -> "settings"
                    View.GARDEN -> "garden"
                },
                style = DeskType.status,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }

        // The connection, always last and always in the same place: it is the one
        // mark whose meaning is about something other than what is on screen.
        Tip(connectionTip(watchConnected, route, notifyEnabled, routeName)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StateSign(if (watchConnected) scheme.primary else scheme.error, failed = !watchConnected, size = Frame.markDot)
                Spacer(Modifier.width(Space.tight))
                // ⚠ ONE LINE, ALWAYS. This Row is `height(Frame.statusHeight)` —
                // 26dp — and an unbounded route wrapped to two lines inside it at
                // 420dp of window: the second line was clipped away mid-port
                // ("127.0.0.1:8 / 787") and the connection dot came down on top of
                // the count beside it. A status line that lies about the address it
                // is connected to is worse than one that ellipsises it.
                //
                // THE NAME when there is one, because that is the shorter and more
                // useful of the two here — the address is a click away in the tip,
                // which prints both. A pin nobody named IS its address, so this
                // falls back to it rather than to a blank.
                Text(
                    routeName.ifBlank { route.removePrefix("https://").removePrefix("http://").trimEnd('/') },
                    style = DeskType.status,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ counting

/**
 * The noun for a count, and the count with it.
 *
 * The status line printed "1 rounds", "1 chats", "1 devices" — every pane, every
 * time the frame held exactly one of something, which on this fleet is most days.
 * It is the smallest possible tell that a sentence was assembled rather than
 * written, and the rail's own tooltip shares the fix so the two never disagree
 * about the same number. Every noun in the frame is regular; the day one is not,
 * this takes a second parameter rather than a special case at a call site.
 */
private fun nounFor(n: Int, singular: String) = if (n == 1) singular else "${singular}s"

private fun countWords(n: Int, singular: String) = "$n ${nounFor(n, singular)}"

// ----------------------------------------------------------------- dialogs

sealed interface RenameTarget {
    val id: String
    val current: String

    data class OfChat(override val id: String, override val current: String) : RenameTarget
    data class OfSession(override val id: String, override val current: String, val since: Map<String, Long> = emptyMap()) : RenameTarget
}

sealed interface ConfirmTarget {
    data class DeleteChats(val ids: List<String>) : ConfirmTarget

    /**
     * What is asked about sessions, and which ones they are: [since] is when each began. The next one that is called the same is not meant
     * ([AppStore.stillThere]).
     */
    sealed interface OfSessions : ConfirmTarget {
        val names: List<String>
        val since: Map<String, Long>

        /** The same question about [names] alone, or none where there is nobody left. */
        fun of(names: List<String>): ConfirmTarget? = when {
            names.isEmpty() -> null
            names == this.names -> this
            this is KillSessions -> copy(names = names, since = since.filterKeys { it in names })
            this is SoftEndSessions -> copy(names = names, since = since.filterKeys { it in names })
            this is ArchiveSessions -> copy(names = names, since = since.filterKeys { it in names })
            else -> this
        }
    }

    data class KillSessions(override val names: List<String>, override val since: Map<String, Long> = emptyMap()) : OfSessions
    /** A wrap-up request, not a destruction: the session ends only after it settles. */
    data class SoftEndSessions(override val names: List<String>, override val since: Map<String, Long> = emptyMap()) : OfSessions

    /** End for good, keeping the way back. A wrap-up that leaves a row behind. */
    data class ArchiveSessions(override val names: List<String>, override val since: Map<String, Long> = emptyMap()) : OfSessions

    /** Forget an archived row AND the copy of the conversation it was keeping. */
    data class ForgetArchive(val row: ArchivedSession) : ConfirmTarget

    /**
     * Restart a session's Claude Code while somebody is attached to its tmux
     * window — the one restart that sends `force`, and only after this.
     */
    data class RestartAttached(val name: String, override val since: Map<String, Long> = emptyMap()) : OfSessions {
        override val names get() = listOf(name)
    }

    /** Esc at a question that waits: it is an answer, and says no. */
    data class InterruptAsking(val name: String, override val since: Map<String, Long> = emptyMap()) : OfSessions {
        override val names get() = listOf(name)
    }
}

/**
 * Names a new tmux session.
 *
 * The desktop could list, open and kill sessions but never make one — the empty
 * state said so out loud ("this client watches, it does not create them") while
 * the phone had created them all along, so the only way to start a session from
 * a desk was to SSH in.
 *
 * [taken] is checked here so an existing name is refused while it is being typed,
 * rather than after a round trip that comes back 409.
 */
@Composable
internal fun NewSessionDialog(
    taken: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (name: String, cwd: String?) -> Unit,
    /** The recents for the directory dropdown; null draws the field alone. */
    recent: com.silencelen.huginn.data.RecentDirs? = null,
    /** The daemon's refusal (a 400: the directory is not on the server), verbatim. */
    serverError: String? = null,
    busy: Boolean = false,
    /** What was typed for a session that the server then refused. */
    kept: String? = null,
) {
    val keyboard = LocalKeyboardWish.current
    var text by remember { mutableStateOf("") }
    var dir by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var fieldWidth by remember { mutableStateOf(0) }
    val canon = text.trim().lowercase()
    val wellFormed = canon.matches(SESSION_NAME)
    val clash = wellFormed && canon in taken
    // The directory rule is `:core`'s (StartDirRules): blank is the server
    // default, anything else must be absolute. Whether it EXISTS is the daemon's
    // fact and arrives as [serverError].
    val dirProblem = StartDirRules.cwdProblem(dir)
    val ok = wellFormed && !clash && dirProblem == null && !busy
    val choices = StartDirRules.choices(recent, dir)
    // What the fields hold as it is pressed, which can be more than they held when this was drawn.
    val create = {
        val name = text.trim().lowercase()
        if (name.matches(SESSION_NAME) && name !in taken && StartDirRules.cwdProblem(dir) == null && !busy) {
            // From here on it is the session that is typed to, and neither this field nor whatever pressed “New”.
            keyboard?.ahead?.begins(keepsFocus = true)
            onConfirm(name, StartDirRules.cwdOrNull(dir))
        }
    }
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            // A click beside it is no answer to what has been typed. Cancel and Escape are.
            properties = DialogProperties(dismissOnClickOutside = text.isBlank() && dir.isBlank()),
            title = { Text("New session", style = MaterialTheme.typography.titleSmall) },
            text = {
                Column {
                    DialogField(
                        value = text,
                        ok = (wellFormed && !clash) || text.isEmpty(),
                        label = "Session name",
                        placeholder = "e.g. jotter",
                        modifier = Modifier.takesKeyboard().enterDoes(create),
                    ) { text = it }
                    Text(
                        when {
                            clash -> "There is already a session called $canon."
                            else -> "$SESSION_NAME_HELP Claude Code starts in it automatically."
                        },
                        style = DeskType.rowMeta,
                        color = if (clash) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Space.unit),
                    )
                    Spacer(Modifier.height(Space.unit * 2))
                    // Measured so the Recent list can be as wide as the field it drops
                    // from: the room a long path gets is the room the field has.
                    Box(Modifier.onSizeChanged { fieldWidth = it.width }) {
                        OutlinedTextField(
                            value = dir,
                            onValueChange = { dir = it },
                            singleLine = true,
                            isError = dirProblem != null || serverError != null,
                            label = { Text(StartDirRules.LABEL, style = DeskType.rowMeta) },
                            placeholder = { Text(recent?.default ?: "/path/on/the/server", style = MaterialTheme.typography.bodyMedium) },
                            textStyle = MaterialTheme.typography.bodyMedium,
                            trailingIcon = if (choices.isEmpty()) null else ({
                                TextButton(onClick = { picking = true }) { Text("Recent", style = DeskType.rowMeta) }
                            }),
                            modifier = Modifier.fillMaxWidth().enterDoes(create).testTag("newsession.dir"),
                        )
                        // Cut in the MIDDLE, the whole path on hover: two recents under
                        // one project differ only at their ends (RecentDirsMenu).
                        RecentDirsMenu(
                            expanded = picking,
                            dirs = choices,
                            anchorWidthPx = fieldWidth,
                            onDismiss = { picking = false },
                            onPick = { dir = it },
                        )
                    }
                    WithCause(serverError, Modifier.padding(top = Space.unit)) {
                        Text(
                            serverError ?: dirProblem ?: StartDirRules.hint(recent),
                            style = DeskType.rowMeta,
                            color = if (serverError != null || dirProblem != null) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("newsession.dir.hint"),
                        )
                    }
                    if (!kept.isNullOrBlank()) Text(
                        "Kept as this session's first message: “$kept”",
                        style = DeskType.rowMeta,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = Space.unit),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = ok, onClick = create) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RenameDialog(
    target: RenameTarget,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(target) { mutableStateOf(target.current) }
    val session = target is RenameTarget.OfSession
    // The daemon's own NAME_RE, so the dialog refuses what the host would refuse
    // rather than sending it and reporting a 400 afterwards.
    fun fits() = if (session) text.trim().lowercase().matches(SESSION_NAME) else text.isNotBlank()
    val ok = fits()
    val rename = { if (fits()) onConfirm(if (session) text.trim().lowercase() else text.trim()) }
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(dismissOnClickOutside = text == target.current),
            title = { Text(if (session) "Rename session" else "Rename chat", style = MaterialTheme.typography.titleSmall) },
            text = {
                Column {
                    DialogField(
                        value = text,
                        ok = ok,
                        label = if (session) "Session name" else "Chat title",
                        placeholder = if (session) "e.g. jotter" else "What it is about",
                        modifier = Modifier.takesKeyboard().enterDoes(rename),
                    ) { text = it }
                    Text(
                        if (session) SESSION_NAME_HELP
                        else "Only the title changes; the chat keeps its history.",
                        style = DeskType.rowMeta,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Space.unit),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = ok, onClick = rename) {
                    Text("Rename")
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}

/**
 * What a field holds that is given [value]. All of it is marked to begin with: a name that is there gives way to the first letter, for nobody
 * has clicked to say where the new one goes.
 */
@Composable
internal fun rememberMarked(value: String): MutableState<TextFieldValue> {
    val field = remember { mutableStateOf(TextFieldValue(value, TextRange(0, value.length))) }
    if (field.value.text != value) field.value = TextFieldValue(value, TextRange(value.length))
    return field
}

/**
 * The one field a dialog has, and for a while it was INVISIBLE.
 *
 * It was a bare `Box` tinted `surfaceContainerHigh` — which is the same tone an
 * `AlertDialog` paints its own container — with no border, no label and no
 * placeholder. On screen that is a dialog with a title, a sentence of help, two
 * buttons, and a hundred-odd pixels of nothing where the thing you are supposed
 * to type into is. Not width-dependent: wrong at 1440 and wrong at 420.
 *
 * `OutlinedTextField` rather than a border on the Box, because the tinted-Box
 * version also had no focus state, no error state and no label — four decisions
 * Material has already made, and re-making them by hand is how the first one got
 * lost. The invalid state stays in the OUTLINE (`isError`) rather than in the
 * text colour: red letters as you type a name that is only half typed reads as a
 * rejection of what you have written rather than of what you have written SO FAR.
 */
@Composable
internal fun DialogField(
    value: String,
    ok: Boolean,
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
) {
    var field by rememberMarked(value)
    OutlinedTextField(
        value = field,
        onValueChange = { field = it; if (it.text != value) onChange(it.text) },
        singleLine = true,
        isError = !ok,
        label = { Text(label, style = DeskType.rowMeta) },
        placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyMedium) },
        textStyle = MaterialTheme.typography.bodyMedium,
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * What a confirm dialog says: a quiet lead, the NAME of the one thing being acted
 * on (or null when it is several), the explanation and the button.
 *
 * ⚠ THE SPLIT IS P-02. A single-line "Kill rv-desktop-1?" puts the verb and the
 * target in one sentence at one size, which is the shape the eye skims — and the
 * list re-sorts under the finger, so this dialog is the last thing between a
 * mis-targeted tap and an ended session. [ConfirmTitle] draws the name as the
 * largest text on screen; a multi-target dialog has no single name to enlarge and
 * keeps the plain title.
 */
private data class ConfirmWords(val lead: String, val target: String?, val body: String, val verb: String)

@Composable
private fun ConfirmDialog(target: ConfirmTarget, onDismiss: () -> Unit, instead: Instead? = null, names: List<String> = emptyList(), onConfirm: () -> Unit) {
    val words = when (target) {
        is ConfirmTarget.DeleteChats ->
            // The same sentence as ChatTopBar's dialog, deliberately: the audit
            // caught the two confirms CONTRADICTING each other about data loss
            // for one and the same DELETE. This is the true one — huginn's
            // record goes, the Claude session transcript on the host stays.
            if (target.ids.size == 1) {
                ConfirmWords("Delete this chat?", null, "It is gone from Huginn then. The file with the conversation stays on the server.", "Delete")
            } else {
                ConfirmWords(
                    "Delete ${target.ids.size} chats?",
                    null,
                    "They are gone from Huginn then. The files with the conversations stay on the server.",
                    "Delete ${target.ids.size}",
                )
            }
        is ConfirmTarget.KillSessions ->
            if (target.names.size == 1) {
                ConfirmWords(
                    EndVerbs.HARD,
                    target.names.first(),
                    "It stops at once, with everything running in it. Unsaved work is lost.",
                    EndVerbs.hard(1),
                )
            } else {
                ConfirmWords(
                    "Kill ${target.names.size} sessions?",
                    null,
                    "They stop at once, with everything running in them. Unsaved work is lost.",
                    "Kill ${target.names.size}",
                )
            }
        is ConfirmTarget.ArchiveSessions ->
            if (target.names.size == 1) {
                ConfirmWords(
                    "Archive",
                    target.names.first(),
                    "Claude is asked to wrap up, then the session ends. You find it under Archived with a copy of its " +
                    "conversation, and can bring it back from there.",
                    "Archive",
                )
            } else {
                ConfirmWords(
                    "Archive ${target.names.size} sessions?",
                    null,
                    "Each is asked to wrap up and then ends. You find them under Archived with a copy of their conversations, and " +
                    "can bring them back from there.",
                    "Archive ${target.names.size}",
                )
            }
        is ConfirmTarget.ForgetArchive ->
            ConfirmWords(
                "Forget",
                ArchiveRules.label(target.row),
                // Named for what is actually lost. "Delete" against a row that
                // looks like a list entry reads as tidying; the kept copy of the
                // conversation going with it is the part worth a sentence.
                "Its place in this list and the kept copy of its conversation are deleted. This cannot be undone.",
                "Forget",
            )
        is ConfirmTarget.SoftEndSessions ->
            if (target.names.size == 1) {
                ConfirmWords(
                    EndVerbs.SOFT,
                    target.names.first(),
                    "Claude is asked to finish, commit its work and get ready to end. If the server is set to end sessions by " +
                    "itself, this one ends then, unless Claude asks something.",
                    "Ask to wrap up",
                )
            } else {
                ConfirmWords(
                    "${EndVerbs.SOFT} ${target.names.size} sessions?",
                    null,
                    "Each is asked to finish, commit its work and get ready to end. If the server is set to end sessions by itself, each ends then, unless Claude asks something.",
                    "Ask to wrap up",
                )
            }
        is ConfirmTarget.RestartAttached ->
            ConfirmWords("Restart", target.name, RestartWords.ATTACHED_BODY, RestartWords.ATTACHED_VERB)
        is ConfirmTarget.InterruptAsking -> ConfirmWords(InterruptWords.TITLE, target.name, INTERRUPT_ASKS, INTERRUPT_VERB)
    }
    // A wrap-up sends a message, an archive keeps everything it ends and a
    // restart resumes the conversation in place; only the verbs that actually
    // lose something are red. (The MENU rows differ: the wrap-up is a lighter
    // red there, because it sits beside the kill and has to read as its pair. A
    // confirm button has no such neighbour.)
    val destructive = target !is ConfirmTarget.SoftEndSessions && target !is ConfirmTarget.ArchiveSessions &&
        target !is ConfirmTarget.RestartAttached && target !is ConfirmTarget.InterruptAsking
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                // ⚠ P-02: the NAME is the headline when there is one name. See
                // `ConfirmTitle` and `ConfirmTitleTest`.
                val one = words.target
                if (one != null) ConfirmTitle(words.lead, one)
                else Text(words.lead, style = MaterialTheme.typography.titleSmall)
            },
            text = {
                Column {
                    // Of one the name is the headline.
                    if (names.size > 1) Column(Modifier.padding(bottom = 10.dp)) {
                        for (name in namesAsked(names)) Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        words.body,
                        style = DeskType.rowMeta,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onConfirm) {
                    Text(
                        words.verb,
                        color = if (destructive) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary,
                    )
                }
            },
            dismissButton = { TextButton(onClick = { onDismiss(); instead?.does?.invoke() }) { Text(instead?.words ?: "Cancel") } },
        )
    }
}

/** So many names a question about several has room for, in the smallest window too. */
private const val NAMES_ASKED = 7

/** Who is meant, one under the other, and how many more there are. For one more than fit that line would be as long as the name. */
internal fun namesAsked(names: List<String>): List<String> =
    if (names.size <= NAMES_ASKED) names else names.take(NAMES_ASKED - 1) + "and ${names.size - NAMES_ASKED + 1} more"

/** What somebody can do in place of what they are asked about, where that is more than leaving it. */
internal class Instead(val words: String, val does: () -> Unit)

/**
 * A destination's name, as [ChatListScroll] knows it.
 *
 * Derived rather than spelled out so the rule and this client cannot disagree
 * about the one key that matters: `View.CHATS.name.lowercase()` happens to equal
 * [ChatListScroll.CHATS] today, and a rename of the enum constant would silently
 * turn the snap off rather than failing anything.
 */
internal fun viewKey(v: View): String =
    if (v == View.CHATS) ChatListScroll.CHATS else v.name.lowercase()

/**
 * What the daemon will route to; kept in step with the phone's copy of it.
 *
 * ⚠ NO DOT, and that is the whole point of this line. tmux rewrites '.' to '_'
 * in a session name and exits 0 about it, so a name this field accepted with a
 * dot in it never existed: the create route reported `api.v2` back while tmux
 * held `api_v2`, and a rename moved the open pane, its draft and its sent
 * history to a name every route then 404s. The pane closes as if the session
 * had ended and the draft that was just moved there is deleted with the key.
 * '.' was the ONLY character this field allowed that tmux rewrites — '-' and
 * '_' survive it untouched — so banning it here removes the failure rather
 * than reporting it, and matches the rule the daemon, the phone and the CLI
 * all hold.
 */
internal val SESSION_NAME = Regex("^[a-z0-9_][a-z0-9_-]{0,49}$")

/**
 * The one sentence both name fields explain themselves with — and both SHELLS.
 *
 * ⚠ IT USED TO BE THE DESKTOP'S OWN WORDING ("Letters, digits, _ and - ; starts
 * with a letter or digit."), which was a third account of one daemon rule: it
 * named the characters as symbols rather than as words and said nothing about
 * the 50-character limit `NAME_RE` really does enforce. The phone moved onto
 * [SessionNameRules.HINT] in the round-three pass for the same reason — a hint
 * that does not match the host is one people work around and then stop reading.
 */
internal const val SESSION_NAME_HELP = SessionNameRules.HINT

/** After a number: `1 needs you`, `3 need you`. */
internal fun needYou(many: Int): String = if (many == 1) "needs you" else "need you"
