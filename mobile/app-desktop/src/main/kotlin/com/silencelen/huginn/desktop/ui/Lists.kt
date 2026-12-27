package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.ChatListScroll
import com.silencelen.huginn.ui.ChatRules
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.ui.HostBadge
import com.silencelen.huginn.ui.OrderLock
import com.silencelen.huginn.ui.PanePreview
import com.silencelen.huginn.ui.ProjectRules
import com.silencelen.huginn.ui.SessionNeeds
import com.silencelen.huginn.data.ArchivedSession
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.ui.common.ChatVerbs
import com.silencelen.huginn.desktop.ui.common.DeskType
import com.silencelen.huginn.desktop.ui.common.EmptyBlock
import com.silencelen.huginn.desktop.ui.common.Frame
import com.silencelen.huginn.desktop.ui.common.LoadingBlock
import com.silencelen.huginn.desktop.ui.common.PaneScrollbar
import com.silencelen.huginn.desktop.RestartHold
import com.silencelen.huginn.desktop.ui.common.RestartWords
import com.silencelen.huginn.desktop.ui.common.RowMenu
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.ui.ArchivedSessionsSection
import com.silencelen.huginn.ui.CompactingChip
import com.silencelen.huginn.ui.ContextBadge
import com.silencelen.huginn.desktop.ui.common.Space
import com.silencelen.huginn.desktop.ui.common.Tints
import com.silencelen.huginn.desktop.ui.common.Tip
import com.silencelen.huginn.desktop.ui.common.bgWorkTip
import com.silencelen.huginn.desktop.ui.common.chatMenu
import com.silencelen.huginn.desktop.ui.common.chatStateTip
import com.silencelen.huginn.desktop.ui.common.clickSelection
import com.silencelen.huginn.desktop.ui.common.opensOnClick
import com.silencelen.huginn.desktop.ui.common.sessionMenu
import com.silencelen.huginn.desktop.ui.common.sessionStateTip
import com.silencelen.huginn.desktop.ui.common.timeTip
import com.silencelen.huginn.ui.TimeWords
import com.silencelen.huginn.ui.system.LocalRowMetrics
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import com.silencelen.huginn.ui.theme.StateKind
import androidx.compose.ui.text.font.FontWeight
import java.awt.Cursor
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.graphics.vector.ImageVector
import com.silencelen.huginn.desktop.ui.common.HuginnMenuItem
import com.silencelen.huginn.desktop.ui.common.MenuButton

/**
 * The list pane, both flavours.
 *
 * ROW SHAPE, and it is a house rule rather than a preference: no left accent bar
 * on a row or a card. Selection is a surface tint, state is a small dot in the
 * text flow, and a count is a muted suffix — marks that live in the row's own
 * vernacular rather than a badge shouting over it.
 *
 * WHAT A MOUSE ADDS, and it is most of what changed here:
 *
 *   - **Right-click.** Every verb this client has for a chat or a session lives in
 *     one menu ([chatMenu], [sessionMenu]) rather than as hover icons in the list
 *     and buttons in a header. The house rule about one control per verb is easy
 *     to keep when the control costs nothing to add.
 *   - **Hover.** The 7px state dot and the muted counts now answer for themselves
 *     ([Tip]), which is what lets them stay 7px. A legend would have cost a row of
 *     chrome on every list forever to say the same thing worse.
 *   - **Modifiers.** Ctrl and Shift build a selection the menu then addresses as a
 *     whole. A phone answers this with a long-press mode and a second app bar; a
 *     pointer answers it with no chrome at all.
 *
 * DENSITY. These rows were the phone's, and a phone's row is sized for a thumb —
 * 14sp on a 20sp line inside 8dp of padding, 55dp of pitch. On a 1400px window
 * that is not generous, it is a phone screenshot at desktop scale. The numbers now
 * come from [Space] and [DeskType]: 13/17 titles, 4dp of padding, ~44dp of pitch,
 * everything on the 2/4/8 grid.
 */
@Composable
fun ChatsList(
    chats: List<Chat>,
    loaded: Boolean,
    activeId: String?,
    selection: Selection,
    onSelect: (Selection) -> Unit,
    onOpen: (String) -> Unit,
    onNew: (String) -> Unit,
    /** Present only while a machine is serving — a door onto a 409 is a fake control. */
    onNewLocal: (() -> Unit)? = null,
    verbs: ChatVerbs,
    /**
     * The scroll position, HOISTED into the shell.
     *
     * The rail's `when (view)` disposes this pane, so a state remembered in here
     * is a state that means nothing the moment the reader looks at Sessions — and
     * "where the list was" is a question the SHELL has to answer, because only it
     * knows where the reader came from. See [ChatListScroll].
     */
    rows: LazyListState = rememberLazyListState(),
) {
    Column(Modifier.fillMaxSize()) {
        // The header's width is the LIST PANE's, and the pane goes down to 220 dp.
        // Three worded buttons need ~200 dp on their own, so when they do not fit
        // the verbs become icons, and below what three icons need, one `+` with a
        // menu. "Fit" is measured against what the header's LEFT side leaves —
        // see NewChatVerbs for why the pane width alone was the wrong number.
        ListHeader("Chats", chats.size, selection.size) {
            NewChatVerbs(onNew, onNewLocal)
        }
        // Loading and empty are DIFFERENT SENTENCES. `loaded` is false only until
        // the first fetch settles, and a cold start that says "No chats yet" is a
        // client asserting something it has not been told.
        if (chats.isEmpty()) {
            if (loaded) {
                EmptyBlock(
                    "No chats yet",
                    "Ask answers questions and reads; Act can run commands and change files on the host.",
                )
            } else {
                LoadingBlock("chats")
            }
            return@Column
        }
        val order = remember(chats) { chats.map { it.id } }
        // The bar over the list: a desktop list pane with nothing saying how far
        // down it is is a phone screenshot in a window. The state it reads is the
        // shell's now — see the parameter.
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), state = rows) {
                itemsIndexed(chats, key = { _, it -> it.id }) { i, chat ->
                    RowMenu({ chatMenu(chat, selection.ids, verbs) }) {
                        ChatRow(
                            chat = chat,
                            active = chat.id == activeId,
                            selected = chat.id in selection && selection.size > 1,
                            onClick = { ctrl, shift ->
                                onSelect(clickSelection(selection, chat.id, order, ctrl, shift))
                                if (opensOnClick(ctrl, shift)) onOpen(chat.id)
                            },
                        )
                    }
                    // Between rows only. A rule under the LAST row draws a line across
                    // empty space and is the clearest tell that a list was laid out for
                    // a screen that always scrolls.
                    if (i < chats.lastIndex) RowRule()
                }
            }
            PaneScrollbar(rows)
        }
    }
}

@Composable
private fun ChatRow(
    chat: Chat,
    active: Boolean,
    selected: Boolean,
    onClick: (ctrl: Boolean, shift: Boolean) -> Unit,
) {
    val now = remember(chat) { System.currentTimeMillis() / 1000 }
    // THE HOUSE ROW (UI-AUDIT section 3), at the desktop's 12/6: dot · title ·
    // one meta line · the time trailing. The frame keeps its hover and its
    // multi-select; everything inside is on the Scale.
    RowFrame(active = active, selected = selected, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The dot is the whole state mark, and hover is what makes that
            // affordable: "running" plus how long, plus what is queued behind it.
            // Working is the live 8 dp accent; queued messages wait on the quiet
            // 6 dp dot; a settled chat keeps the column empty.
            Tip(chatStateTip(chat.running, chat.pending, chat.turns, chat.updatedAt, now)) {
                DotColumn {
                    when {
                        chat.running -> com.silencelen.huginn.ui.theme.StateDot(StateKind.WORKING)
                        chat.pending > 0 -> com.silencelen.huginn.ui.theme.StateDot(StateKind.WAITING)
                        else -> {}
                    }
                }
            }
            Text(
                ChatRules.listLabel(chat),
                style = DeskType.rowTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // Where it runs, when that is not here. Ahead of the act mark, because
            // which MACHINE a chat is changing matters more than that it can.
            if (chat.host != null && chat.host != "local") {
                Tip("This chat runs on ${chat.hostName ?: "another machine"}, not on huginn") {
                    HostBadge(chat.host, chat.hostName, Modifier.padding(start = Scale.s4))
                }
            }
            if (chat.mode == "act") {
                Tip("Act mode — this chat can run commands and change files on the host") {
                    Muted("act", Modifier.padding(start = Scale.s4))
                }
            }
            Tip(timeTip("Last activity", chat.updatedAt, now)) {
                Muted(TimeWords.short(chat.updatedAt, now * 1000L), Modifier.padding(start = Scale.s8))
            }
        }
        val snippet = chat.lastSnippet
        if (chat.pending > 0 || !snippet.isNullOrBlank()) {
            Row(
                Modifier.padding(start = TEXT_INDENT),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (chat.pending > 0) Muted("+${chat.pending} queued", Modifier.padding(end = Scale.s8))
                if (!snippet.isNullOrBlank()) {
                    Muted(snippet.replace('\n', ' '), Modifier.weight(1f), maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun SessionsList(
    sessions: List<Session>,
    loaded: Boolean,
    activeName: String?,
    selection: Selection,
    onSelect: (Selection) -> Unit,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    verbs: SessionVerbs,
    /** Sessions ended on purpose, kept with the way back. */
    archives: List<ArchivedSession> = emptyList(),
    /** Null until the probe answers; false hides the section entirely. */
    archiveAvailable: Boolean? = null,
    onRevive: (ArchivedSession) -> Unit = {},
    onCopyResume: (ArchivedSession) -> Unit = {},
    onForgetArchive: (ArchivedSession) -> Unit = {},
    /**
     * READ an archived conversation in the detail pane, without reviving it.
     * Null hides the verb — the shape every optional action here takes.
     */
    onViewArchive: ((ArchivedSession) -> Unit)? = null,
    // How many project sessions this list does NOT draw — they are on the
    // Projects page and nowhere else; see ProjectRules.splitByProject.
    inProjects: Int = 0,
    // How many projects they are in: the number the line says (owner, 2026-10-17).
    projectCount: Int = 0,
    onOpenProjects: (() -> Unit)? = null,
    /** Restarts the daemon is holding, by session — see [AppStore.restartHolds]. */
    restartHolds: Map<String, RestartHold> = emptyMap(),
) {
    // Collapsed by default, and remembered only as long as the pane is: the
    // archive is a footnote to this list. A section that came back open would
    // push the live sessions off a short window every launch.
    var archivesOpen by remember { mutableStateOf(false) }
    val nowMs = remember(archives) { System.currentTimeMillis() }
    val archived: @Composable () -> Unit = {
        if (archiveAvailable == true) {
            ArchivedSessionsSection(
                rows = archives,
                nowMs = nowMs,
                expanded = archivesOpen,
                onToggle = { archivesOpen = !archivesOpen },
                onRevive = onRevive,
                onCopyResume = onCopyResume,
                onDelete = onForgetArchive,
                onOpenLive = onOpen,
                onView = onViewArchive,
            )
        }
    }
    Column(Modifier.fillMaxSize()) {
        ListHeader("Sessions", sessions.size, selection.size, titleYields = true) {
            TextButton(onClick = onNew) { Text("+ New", style = DeskType.rail, maxLines = 1, softWrap = false) }
        }
        if (sessions.isEmpty()) {
            if (loaded) {
                EmptyBlock(
                    "No tmux sessions",
                    "New starts one on the host with Claude Code already running in it. " +
                        "Sessions started from a terminal appear here too.",
                )
                InProjectsNote(inProjects, projectCount, onOpenProjects)
                // ⚠ AND THE ARCHIVE STILL SHOWS. A host whose sessions have all
                // been archived has an empty session list and is not an empty
                // host; "No tmux sessions" with no way to reach what was put away
                // is the one screen this feature could make worse.
                archived()
            } else {
                LoadingBlock("sessions")
            }
            return@Column
        }
        // ⚠⚠ P-02. THE LIST SORTS BY `activityAt` AND RE-RENDERS EVERY POLL, so a
        // right-click menu opened on one row can fire its verb at another — the
        // desktop walker wound down the phone walker's project lead that way, at
        // 14:01, through a confirm dialog that named the wrong session. While any
        // row menu is open the order the reader can see is the order they get;
        // `OrderLock` is the rule, and it is asserted in `:core`.
        var openMenus by remember { mutableStateOf(0) }
        var shownOrder by remember { mutableStateOf<List<String>>(emptyList()) }
        val ordered = OrderLock.order(shownOrder, sessions, openMenus > 0) { it.name }
        if (openMenus == 0) {
            val drawn = OrderLock.keysOf(ordered) { it.name }
            if (drawn != shownOrder) shownOrder = drawn
        }
        val order = remember(ordered) { ordered.map { it.name } }
        val rows = rememberLazyListState()
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), state = rows) {
                itemsIndexed(ordered, key = { _, it -> it.name }) { i, s ->
                    RowMenu(
                        items = { sessionMenu(s, selection.ids, verbs) },
                        // Counted rather than flagged: two rows can be mid-close
                        // and mid-open in the same frame, and a boolean would
                        // release the lock in the gap between them.
                        onOpenChange = { open -> openMenus = (openMenus + if (open) 1 else -1).coerceAtLeast(0) },
                    ) {
                        SessionRow(
                            session = s,
                            hold = restartHolds[s.name],
                            active = s.name == activeName,
                            selected = s.name in selection && selection.size > 1,
                            onClick = { ctrl, shift ->
                                onSelect(clickSelection(selection, s.name, order, ctrl, shift))
                                // Selectable, never openable: see [sessionAddressable].
                                if (opensOnClick(ctrl, shift) && sessionAddressable(s.name)) onOpen(s.name)
                            },
                            // The other half of P-02: when the list DOES re-sort,
                            // a row that teleports is a row nobody can follow.
                            modifier = Modifier.animateItem(),
                        )
                    }
                    if (i < ordered.lastIndex) RowRule()
                }
                // The project sessions are not in this list; this is the one line
                // that says so.
                if (inProjects > 0) item(key = "in-projects") { InProjectsNote(inProjects, projectCount, onOpenProjects) }
                // Under the live rows, inside the same scroller — the archive is
                // where this list ENDS, not a second pane competing with it.
                item { archived() }
            }
            PaneScrollbar(rows)
        }
    }
}

/**
 * The line under the live rows that says where the project sessions went.
 *
 * ⚠ A PROJECT SESSION IS NEVER ON THIS PAGE (owner rule, 2026-09-19): it is on
 * its project's dashboard and nowhere else, because a copy of it here read as
 * a second, unrelated session — the dashboard-app lead sat in this list between
 * two hand-made ones and looked like a session that had failed to do
 * something. This is the list's only admission that they exist: a count, and
 * the way there. Nothing is drawn when nothing is hidden.
 */
@Composable
private fun InProjectsNote(count: Int, projects: Int, onOpenProjects: (() -> Unit)?) {
    val words = ProjectRules.hiddenWords(count, projects) ?: return
    Row(
        Modifier.fillMaxWidth().padding(start = Space.wide, end = Space.tight, top = Space.unit, bottom = Space.unit),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Muted(words, Modifier.weight(1f))
        if (onOpenProjects != null) {
            TextButton(onClick = onOpenProjects) { Text("Projects", style = DeskType.rail) }
        }
    }
}

@Composable
private fun SessionRow(
    session: Session,
    active: Boolean,
    selected: Boolean,
    onClick: (ctrl: Boolean, shift: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** A restart the daemon is holding for this session, or null. */
    hold: RestartHold? = null,
) {
    val now = remember(session) { System.currentTimeMillis() / 1000 }
    // The daemon is cycling this session's Claude Code (runtime.restarting): the
    // pane is a shell until Claude draws its composer again, which is exactly
    // what a just-created session looks like — so it takes that state, the
    // no-state dot, with the tip saying why.
    val restarting = session.runtime?.restarting == true
    // THE HOUSE ROW (UI-AUDIT section 3), at the desktop's 12/6: the state dot ·
    // the session's NAME in the mono face (it is a name) · one meta line · the
    // time trailing. The frame keeps its hover and its multi-select.
    RowFrame(active = active, selected = selected, onClick = onClick, modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tip(if (restarting) RestartWords.RESTARTING_TIP else sessionStateTip(session.state, session.stateSince, now, session.needs)) {
                // The one state language: working is the accent, needs-you is
                // stateAttention (never the error red), waiting the quiet 6 dp dot.
                DotColumn { com.silencelen.huginn.ui.theme.StateDot(if (restarting) null else session.state) }
            }
            Text(
                session.name,
                style = LocalMonoStyle.current.copy(
                    fontSize = DeskType.rowTitle.fontSize,
                    lineHeight = DeskType.rowTitle.lineHeight,
                ),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // A session mid-compaction gets the marker on the first line, where it
            // reads at a glance in the Conversations list.
            if (session.compacting) CompactingChip(Modifier.padding(start = Scale.s8))
            // While the daemon cycles the session the word says so. A STALE one
            // says nothing here (owner, 12-02): the session's Overview tab has the
            // one quiet line and its "Restart now".
            session.runtime?.let { rt ->
                when {
                    rt.restarting -> Tip(RestartWords.RESTARTING_TIP) { Muted(RestartWords.RESTARTING, Modifier.padding(start = Scale.s8)) }
                }
            }
            Tip(timeTip("Last activity", session.activityAt, now)) {
                Muted(TimeWords.short(session.activityAt, now * 1000L), Modifier.padding(start = Scale.s8))
            }
        }
        // Why it needs somebody, where that is no question. On a line of its own: the one below shortens what it has no room for.
        if (!restarting) SessionNeeds.why(session.state, session.needs)?.let { why ->
            Text(
                why,
                style = DeskType.rowMeta,
                color = LocalHuginnColors.current.stateAttention,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = TEXT_INDENT),
            )
        }
        // THE ONE META LINE: what the session is about, then what it is doing.
        Row(
            Modifier.padding(start = TEXT_INDENT),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The session's own title, shown only when it is something other than
            // the name above — two identical strings on two lines is the row
            // wasting half its height.
            val title = session.title
            if (title != null && title != session.name) {
                // Weighted so IT is what shortens: unweighted, it took the line and
                // "ctx 91%" after it was cut mid-glyph at the pane's narrowest.
                Muted(title, Modifier.padding(end = Scale.s8).weight(1f, fill = false))
            }
            // A row that will not open says so where it stands. Anything else is
            // a click that does nothing, forever, with no way to find out why.
            if (!sessionAddressable(session.name)) {
                Tip("Every huginn route for this session answers 404; tmux itself is fine.") {
                    Muted(UNADDRESSABLE_NOTE, Modifier.padding(end = Scale.s8), maxLines = 2)
                }
            }
            val work = bgWorkTip(session.bgShells, session.bgAgents, session.bgTask)
            if (work.isNotEmpty()) {
                Tip(work) {
                    Muted(bgLabel(session.bgShells, session.bgAgents), Modifier.padding(end = Scale.s8))
                }
            }
            // A message the daemon is HOLDING for this session. It belongs on the
            // row as well as under the composer: the send outlives the view it was
            // typed in, and a reader who has walked away to another session would
            // otherwise have no way to know anything is still owed to this one.
            // Claude Code's own queue counts too (appd 3.29 sends the list its count).
            val queued = session.pendingSends + com.silencelen.huginn.ui.SendQueue.ccQueued(session.ccQueue)
            if (queued > 0) {
                Tip(
                    "$queued message${if (queued == 1) "" else "s"} " +
                        "waiting to go in — they go in when the turn ends",
                ) {
                    Muted("$queued queued", Modifier.padding(end = Scale.s8))
                }
            }
            // A background agent waiting on an answer (appd 3.20): quiet, never the
            // attention colour — its request has no dialog on this session's pane,
            // and the open session view is where it is answered.
            com.silencelen.huginn.ui.AgentRequestLabels.rowMark(session.agentRequests)?.let { mark ->
                Tip("A background agent is waiting for Allow or Deny — open the session to answer") {
                    Muted(mark, Modifier.padding(end = Scale.s8))
                }
            }
            // A restart the daemon is holding for this session: the same shape as
            // the queued send above, with what it waits on in the tip. Gone once
            // the row itself reports the cycle (see AppStore.restartHolds).
            if (hold != null && !restarting) {
                Tip(RestartWords.holdTip(hold.blockedBy, hold.alreadyQueued)) {
                    Muted(RestartWords.HOLD, Modifier.padding(end = Scale.s8))
                }
            }
            // "ctx N%" sits with the row's other metadata, only when the host
            // reported a percentage (no statusline / not a Claude pane → absent).
            if (session.contextPercent != null) {
                Tip("Context window used") {
                    ContextBadge(session.contextPercent, Modifier.padding(end = Scale.s8))
                }
            }
            // ⚠ P-14. `❯ run sleep 10 …` on a row nobody had typed into: Claude
            // Code's dim inline SUGGESTION, drawn in the same ink as output and
            // reading as a pending prompt. The dimness is gone by the time a
            // preview line exists (the list's capture takes no `-e`), so
            // `PanePreview` uses the same structural tell `pane.js` does. Kept
            // and drawn as the composer rather than as something the session did.
            // ⚠ D-27. AND IT TOOK THE FIRST LINE WHATEVER IT WAS. A Claude pane
            // that has just drawn a horizontal rule gives `————————…` as the whole
            // of what a session is doing. See [previewSnippet].
            previewSnippet(session.preview)?.let { line ->
                if (PanePreview.isComposerLine(line)) {
                    Text(
                        line,
                        style = DeskType.rowMeta,
                        color = MaterialTheme.colorScheme.outline,
                        fontStyle = FontStyle.Italic,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Muted(line, Modifier.weight(1f), maxLines = 1)
                }
            }
        }
    }
}

/**
 * The dot's column: always [Scale.dot] wide, with the house gap after it, so the
 * quiet 6 dp dot and an empty column leave every title on one edge.
 */
@Composable
private fun DotColumn(dot: @Composable () -> Unit) {
    Box(
        Modifier.padding(end = Scale.s8).size(Scale.dot),
        contentAlignment = Alignment.Center,
    ) { dot() }
}

/**
 * How far the second line hangs, so both lines of a row share one text column.
 *
 * The dot's own width plus its gap. Without it the title starts 11dp right of its
 * own snippet and every row in the list has a small ragged step in it — visible in
 * a screenshot the moment the rows got dense enough to sit close together, and
 * invisible before that.
 */
private val TEXT_INDENT = Scale.dot + Scale.s8

/**
 * Whether huginn can actually address this session, or only list it.
 *
 * ⚠ THE DAEMON PUBLISHES SESSIONS IT CANNOT ROUTE TO. `GET /v1/sessions`
 * deliberately lists every tmux session on the host — the empty state even
 * advertises the path ("Sessions started from a terminal appear here too") —
 * while every PER-SESSION route rejects a name outside the daemon's own rule.
 * Nothing filtered, badged or explained such a row, so clicking one opened the
 * pane and shut it again instantly with no message, repeatably; this module has
 * no toast surface to have said anything in either. Made by hand, from a
 * terminal: `tmux new -s 'my project'`. Every in-product creation path
 * validates.
 *
 * Case-folded, because the route regexes are case-permissive and an uppercase
 * name really does work.
 */
internal fun sessionAddressable(name: String): Boolean =
    name.lowercase().matches(SESSION_NAME)

/** What a row that will not open says instead. The fix is in tmux, not here. */
internal const val UNADDRESSABLE_NOTE =
    "huginn cannot address this name — rename it in tmux"

/**
 * The one line of a pane capture worth putting on a row — or none.
 *
 * ⚠ D-27. THE ROW SHOWED A RULE. The picker was `preview.firstOrNull()`, and the
 * daemon's capture is the pane's last few lines verbatim: a Claude pane that has
 * just drawn a separator hands back `————————————————`, which the row then
 * printed as its entire account of what that session is doing. The line is
 * REAL — nothing is being hidden — it simply carries no information, and a row
 * whose snippet is a rule is worse than a row with no snippet at all, because
 * the reader spends a beat trying to read it.
 *
 * So the first line with a WORD in it wins. Blank lines and rules are stepped
 * over rather than dropped from the capture: this decides what one row shows and
 * nothing else — the Screen tab still renders every line the host sent.
 *
 * A rule is defined by what it is made of rather than by a length: box-drawing,
 * dashes, underscores, equals and bullets in any mixture, with nothing else. One
 * `-` on its own is a rule by that rule, and it is: a lone dash is not a report
 * of anything either.
 *
 * Returns null when the whole capture is rules and blanks, which draws no
 * snippet — the honest answer, and the one the row already handles.
 */
internal fun previewSnippet(preview: List<String>): String? =
    preview.asSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !isRuleLine(it) }

/**
 * Nothing but rule furniture. The set is the separator glyphs Claude Code and
 * the shells it runs actually draw — light, heavy, double and dashed
 * box-drawing, the three dash widths, underscore, equals, the middle dot used as
 * a spacer, and the asterisk of a markdown thematic break.
 *
 * Deliberately NOT `#` or `>`: a bare root prompt and a bare quote mark say
 * something about the pane even when they say nothing else, and a set that grows
 * to cover every lonely punctuation mark ends up skipping real output.
 */
private fun isRuleLine(trimmed: String): Boolean =
    trimmed.all { it in RULE_GLYPHS || it.isWhitespace() }

private const val RULE_GLYPHS = "─━═╌┄┈-–—_=·•*"

/** "2 bg", "1 bg · 3 agents" — the shortest true form of what the tip spells out. */
fun bgLabel(bgShells: Int, bgAgents: Int): String = buildList {
    if (bgShells > 0) add("$bgShells bg")
    if (bgAgents > 0) add("$bgAgents agent${if (bgAgents == 1) "" else "s"}")
}.joinToString(" · ")

// ------------------------------------------------------------------ pieces

/**
 * The shared row body: tint, hover, pointer, and a click that reports its
 * modifier keys.
 *
 * `clickable` throws the modifier keys away and the whole multi-select story is
 * Ctrl and Shift, so they are OBSERVED off the pointer stream instead — on the
 * Initial pass, consuming nothing, so every other gesture on this row still works.
 *
 * BOTH SHORTER ROUTES WERE TRIED AND BOTH FAILED, silently and differently:
 *
 *   - `LocalWindowInfo.keyboardModifiers` read inside the click lambda is still
 *     EMPTY at the moment the click lands. Every Ctrl-click then behaved as a
 *     plain click and replaced the selection instead of extending it.
 *   - `Modifier.mouseClickable`, which does carry the modifiers, awaits the first
 *     button-down of ANY button and consumes it — which killed the context menu on
 *     every row at the same time. Its `buttons` are also read at release, when
 *     nothing is pressed, so the primary-button guard was never true and rows
 *     stopped opening at all.
 *
 * Neither produced a warning or a log line. The first showed up as a menu offering
 * the singular verb; the second as a menu that did not open. Both were found by
 * looking at screenshots.
 */
@Composable
private fun RowFrame(
    active: Boolean,
    selected: Boolean,
    onClick: (ctrl: Boolean, shift: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    // Deliberately NOT snapshot state: it is read once inside the click callback
    // and never drawn, and making it observable would recompose every visible row
    // on every pointer event that crosses the list.
    val mods = remember { Mods() }
    // OPEN is the row whose detail fills the pane, SELECTED is a row a bulk verb
    // would address, HOVER is where the pointer is — three facts that can be true
    // of three different rows at once. A phone needs only the first. See [Tints].
    val tint = when {
        active -> Tints.here
        selected -> Tints.marked
        hovered -> Tints.hover
        else -> Color.Transparent
    }
    Column(
        modifier.fillMaxWidth()
            .background(tint)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon(Cursor(Cursor.HAND_CURSOR)))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        // Initial pass, outermost node, nothing consumed: this is a
                        // tap on the wire, not a gesture handler.
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        mods.ctrl = e.keyboardModifiers.isCtrlPressed
                        mods.shift = e.keyboardModifiers.isShiftPressed
                    }
                }
            }
            .clickable(interactionSource = interaction, indication = null) {
                onClick(mods.ctrl, mods.shift)
            }
            // 12/6: the desktop row (ui/system/Scale.kt DesktopRowMetrics).
            .padding(horizontal = LocalRowMetrics.current.inset, vertical = LocalRowMetrics.current.vertical),
        content = content,
    )
}

/** The last modifier state the pointer carried into this row. */
private class Mods {
    var ctrl = false
    var shift = false
}

/** Between rows. Inset so it separates content rather than boxing it. */
@Composable
private fun RowRule() {
    HorizontalDivider(
        Modifier.padding(start = LocalRowMetrics.current.inset),
        color = LocalHuginnColors.current.outlineHairline,
    )
}

/**
 * The band at the top of a pane: what it is, how much of it there is, what can be
 * done with it. Shared rather than copied — Rounds drew a bare right-aligned
 * button with no title at all while its three neighbours all carried this, and a
 * second implementation of a title band is how two panes start looking like two
 * apps.
 *
 * @param count what the pane holds, shown as a muted numeral beside the title —
 *   the cheapest true fact about a list, and the one a scrollbar only implies.
 * @param selected how many rows a bulk verb would address, shown ONLY while
 *   multi-select is live. It is the one piece of state that is otherwise invisible
 *   if the selected rows have scrolled out of view. Zero where a pane has no
 *   multi-select.
 */
@Composable
internal fun ListHeader(
    title: String,
    count: Int,
    selected: Int,
    /**
     * The title side shortens before the actions do. For a header whose action
     * is one fixed button; NOT for one that picks its own form from the width it
     * is given (the chat list's tiers), which would then be measured first, take
     * the widest form, and clip the title instead.
     */
    titleYields: Boolean = false,
    actions: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = Space.wide, end = Space.tight, top = Space.tight, bottom = Space.tight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // [titleYields]: at the pane's narrowest a live "N selected" pushed the
        // Sessions header's "+ New" onto two lines (2026-10-30).
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = if (titleYields) Modifier.weight(1f, fill = false) else Modifier,
        ) {
            Text(title, style = DeskType.paneTitle, maxLines = 1)
            if (count > 0) Muted("$count", Modifier.padding(start = Space.unit))
            if (selected > 1) {
                Tip("$selected selected — right-click any of them to act on all $selected") {
                    Text(
                        "$selected selected",
                        style = DeskType.rowMeta,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = Space.unit),
                    )
                }
            }
        }
        Row { actions() }
    }
    HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
}

/** One "new chat" verb: its word, its glyph, what it does. */
private class NewChatVerb(val word: String, val icon: ImageVector, val run: () -> Unit)

/**
 * The chat list's "+ Ask / + Act / + Local" — in the form the width allows.
 *
 * ⚠ THE BUG THIS SHAPE EXISTS FOR (owner, 2026-10-01): at the default and
 * narrow list widths the third button got the width left over after the first
 * two, a `TextButton` wraps its label when squeezed, and "+ Local" came out one
 * letter per line. Nothing in the old row said "one line"; now the words say so,
 * and the tiers mean they never need to.
 *
 * Three tiers, most-wanted first; the FIRST ONE THAT FITS is drawn:
 *
 *   the words, as before
 *   one icon each, the word in the tooltip
 *   a single `+` whose menu holds all three
 *
 * ⚠ "FITS" IS MEASURED, NOT A PANE-WIDTH THRESHOLD (desktop breaker,
 * 2026-10-02). The first version picked the tier from the pane width (words at
 * ≥ 320 dp), but [ListHeader]'s left side is not a constant: while a
 * multi-selection is live it grows an "N selected" label, and the header's Row
 * hands these verbs only what that side leaves. At 320 dp — the splitter's
 * default — two selected chats clipped the third button to "+ L" and twelve to
 * a bare "+". So each tier is measured at its natural width and compared with
 * the room this slot is actually given; no number here can drift from the
 * label, the font or the count again.
 *
 * The keyboard shortcuts and the palette (`Shortcut.NEW_*`) do not go through
 * here and are unchanged.
 */
@Composable
private fun NewChatVerbs(onNew: (String) -> Unit, onNewLocal: (() -> Unit)?) {
    val verbs = listOfNotNull(
        NewChatVerb("Ask", Icons.Outlined.Chat) { onNew("ask") },
        NewChatVerb("Act", Icons.Filled.Bolt) { onNew("act") },
        onNewLocal?.let { NewChatVerb("Local", Icons.Outlined.Computer, it) },
    )
    val words: @Composable () -> Unit = {
        verbs.forEach { v ->
            TextButton(onClick = v.run) {
                Text("+ ${v.word}", style = DeskType.rail, maxLines = 1, softWrap = false)
            }
        }
    }
    val icons: @Composable () -> Unit = {
        verbs.forEach { v ->
            Tip(newChatTip(v.word)) {
                IconButton(onClick = v.run, modifier = Modifier.size(NEW_CHAT_ICON_BUTTON_DP)) {
                    Icon(
                        v.icon,
                        contentDescription = newChatTip(v.word),
                        modifier = Modifier.size(NEW_CHAT_GLYPH_DP),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    val menu: @Composable () -> Unit = {
        MenuButton(
            items = { verbs.map { v -> HuginnMenuItem("+ ${v.word}", onClick = v.run) } },
            description = "New chat",
            icon = Icons.Filled.Add,
        )
    }
    val tiers = listOf(words, icons, menu)
    SubcomposeLayout { constraints ->
        // Keep a sliver between the title side and the verbs, so "fits" never
        // means "touching".
        val room = constraints.maxWidth - NEW_CHAT_GAP.roundToPx()
        // Unbounded width: a tier is asked how wide it WANTS to be, never told
        // to squeeze — squeezing is the bug.
        val natural = Constraints(maxHeight = constraints.maxHeight)
        var chosen: Placeable? = null
        for ((i, tier) in tiers.withIndex()) {
            // One Row per tier, so a tier is exactly one measurable.
            val p = subcompose(i) { Row(verticalAlignment = Alignment.CenterVertically) { tier() } }
                .first().measure(natural)
            chosen = p
            if (p.width <= room) break
        }
        val p = chosen!!
        layout(p.width, p.height) { p.place(0, 0) }
    }
}

private fun newChatTip(word: String) = when (word) {
    "Local" -> "New chat on the local AI"
    else -> "New ${word.lowercase()} chat"
}

private val NEW_CHAT_GAP = 4.dp
private val NEW_CHAT_ICON_BUTTON_DP = 28.dp
private val NEW_CHAT_GLYPH_DP = 16.dp

/** Working. A dot inside the row's text flow — not a bar, not a badge. The live 8 dp dot (Scale). */
@Composable
fun StateDot(color: Color) {
    Box(Modifier.padding(end = Scale.s4).size(Scale.dot).clip(CircleShape).background(color))
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier, maxLines: Int = 1) {
    Text(
        text,
        style = DeskType.rowMeta,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}
