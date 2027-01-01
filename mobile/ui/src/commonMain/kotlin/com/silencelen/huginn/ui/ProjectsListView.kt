package com.silencelen.huginn.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.silencelen.huginn.ui.theme.StateDot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectMemberState
import com.silencelen.huginn.data.ProjectRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.system.ListRow
import com.silencelen.huginn.ui.system.LocalRowMetrics
import com.silencelen.huginn.ui.system.focusMark
import com.silencelen.huginn.ui.system.lightsUp

/**
 * The projects, each one folding open to the sessions it is made of.
 *
 * ONE composable for both shells: the desktop puts it in the list pane above the
 * loose sessions, the phone puts it behind the Sessions tab's Projects icon, and
 * a member row opens the ordinary session detail on either. Nothing about a
 * cluster reads differently under a thumb than under a mouse.
 *
 * ⚠ THE LIST ROUTE CARRIES ROWS, NOT MEMBERS. `GET /v1/projects` answers with
 * summed counts and no membership — the members arrive from `GET
 * /v1/projects/:id`, which is a per-project call the shell makes when a row is
 * folded open. So [members] is supplied rather than read off the row: a project
 * nobody has opened has no entry, and its disclosure says so instead of drawing
 * an empty cluster.
 *
 * ⚠⚠ THE DISCLOSURE ANIMATES HEIGHT ONLY, AND THIS IS THE ONE THING THIS FILE
 * MUST GET RIGHT. Inside the desktop's list pane the rows live in an inner
 * `Box(wrapContentWidth(unbounded = true).requiredWidth(listWidth))`, which means
 * any child that animates its own WIDTH re-measures the pane under the splitter
 * — the pane visibly breathes in and out every time somebody opens a project.
 * `animateContentSize` on a `fillMaxWidth` column can only move the height,
 * because the width arrived fixed. There is a source gate — see
 * `DisclosureHeightOnlyTest` — and it exists because a comment is not a gate.
 */
@Composable
fun ProjectsListView(
    projects: List<ProjectRow>,
    nowMs: Long,
    /** Ids of the projects currently folded open. Held by the shell, so it survives navigation. */
    expanded: Set<String>,
    /**
     * The live members of the projects the shell has fetched, by project id. A
     * missing entry is "not loaded yet", which is not the same as "no members".
     */
    members: Map<String, List<ProjectLive>>,
    onToggle: (String) -> Unit,
    onOpenProject: (ProjectRow) -> Unit,
    onOpenMember: (ProjectRow, ProjectLive) -> Unit,
    modifier: Modifier = Modifier,
    header: String? = "Projects",
    /** Null hides the control: a shell with nowhere to put a create sheet offers none. */
    onCreate: (() -> Unit)? = null,
    /**
     * Whether THIS view owns the scroll. Same rule and same reason as
     * [AppsView]: the phone hosts this column in a `Box(fillMaxSize())` and
     * nothing else there scrolls, so every project past the fold is unreachable.
     * The desktop leaves it false because its `ProjectsList` scrolls this column
     * itself (through [modifier], under its own pinned header and with the pane
     * scrollbar) — a second scroll nested inside would swallow the wheel. It once
     * left it false with NO scroll anywhere, and an expanded tree ran off the
     * window with nothing to reach the projects below (desktop 2.10.0).
     */
    scroll: Boolean = false,
    /**
     * ⚠⚠ D-8. THE VERBS WERE UNREACHABLE WITHOUT GUESSING. Open / Rename / Pause
     * / Archive / Delete existed ONLY behind a secondary click on the project
     * TITLE in the detail header: no chevron, no ⋮, no hover mark, and a
     * right-click on the ROW in this list offered nothing at all. The verbs
     * themselves are good — the three-way delete dialog is the best destructive
     * dialog in the product — and they were simply undiscoverable.
     *
     * An ADDITIVE slot rather than a menu built in here: the items are the
     * shell's (the desktop has `ContextMenuItem`s and a `MenuButton`, the phone a
     * `DropdownMenu`), and a shared list has no business knowing either. Null
     * draws nothing, which is exactly what every existing caller gets.
     */
    rowTrailing: (@Composable (ProjectRow) -> Unit)? = null,
    /**
     * The same additive slot for a MEMBER row: the shell's own control at the row's
     * end, after the time. No shell passes one since member rows became session rows
     * (12-08): the desktop's member menu is the right-click ([memberMenuArea]), as on
     * its session rows, and the phone has none. Null draws nothing.
     */
    memberTrailing: (@Composable (ProjectRow, ProjectLive) -> Unit)? = null,
    /**
     * Wraps a member row so the shell can answer a secondary click on it (the
     * desktop's right-click menu). Gets the row to draw inside it; null leaves the
     * row bare, which is what the phone gets.
     */
    memberMenuArea: (@Composable (ProjectRow, ProjectLive, @Composable () -> Unit) -> Unit)? = null,
    /**
     * When a member last did real work, in epoch SECONDS: its session's `activityAt`,
     * found by the member's tmux name in the shell's own session list. The row shows it
     * as a session row does ("4h"). Null, or null for a member, draws no time.
     */
    memberActivityAt: ((ProjectLive) -> Long?)? = null,
    /**
     * The face and size the shell's session rows draw a session's NAME in, so a member's
     * name reads like one. Null is the shared row's mono name, which is the phone's.
     */
    memberNameStyle: TextStyle? = null,
    /**
     * Hover words for a member row's dot and its time, as the session rows have them:
     * the shell wraps the mark in its own tooltip showing the words. The shared view
     * knows no tooltips; null (the phone) draws the marks bare.
     */
    memberTip: (@Composable (words: String, content: @Composable () -> Unit) -> Unit)? = null,
) {
    val ordered = remember(projects) { ProjectRules.orderedProjects(projects) }
    val scrollState = rememberScrollState()
    Column(modifier.fillMaxWidth().let { if (scroll) it.verticalScroll(scrollState) else it }) {
        if (header != null) {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // ⚠ THE HOUSE HEADER: Title Case, then the count, then "+ New".
                // Every other list in both clients is drawn that way and this one
                // was uppercase micro-type with a bare "New" — the one list header
                // that looked like a different product.
                Text(
                    header,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (ordered.isNotEmpty()) {
                    Text(
                        "${ordered.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (onCreate != null) {
                    TextButton(onClick = onCreate) {
                        Text("+ New", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
        }
        if (ordered.isEmpty()) {
            // Said, not left blank — the ArchivedSessions rule. An empty list that
            // explains nothing reads as a broken feature rather than an unused one.
            Text(
                PROJECTS_EMPTY,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp),
            )
            return@Column
        }
        ordered.forEach { project ->
            ProjectRowItem(
                project = project,
                nowMs = nowMs,
                expanded = project.id in expanded,
                members = members[project.id],
                onToggle = { onToggle(project.id) },
                onOpen = { onOpenProject(project) },
                onOpenMember = { onOpenMember(project, it) },
                trailing = rowTrailing?.let { slot -> { slot(project) } },
                memberTrailing = memberTrailing?.let { slot -> { m -> slot(project, m) } },
                memberMenuArea = memberMenuArea?.let { area -> { m, row -> area(project, m, row) } },
                memberActivityAt = memberActivityAt,
                memberNameStyle = memberNameStyle,
                memberTip = memberTip,
            )
            HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
        }
    }
}

@Composable
private fun ProjectRowItem(
    project: ProjectRow,
    nowMs: Long,
    expanded: Boolean,
    members: List<ProjectLive>?,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onOpenMember: (ProjectLive) -> Unit,
    /** The shell's own control at the end of the row — see [ProjectsListView]. */
    trailing: (@Composable () -> Unit)? = null,
    memberTrailing: (@Composable (ProjectLive) -> Unit)? = null,
    memberMenuArea: (@Composable (ProjectLive, @Composable () -> Unit) -> Unit)? = null,
    memberActivityAt: ((ProjectLive) -> Long?)? = null,
    memberNameStyle: TextStyle? = null,
    memberTip: (@Composable (String, @Composable () -> Unit) -> Unit)? = null,
) {
    val ordered = remember(members) { ProjectRules.ordered(members.orEmpty()) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            // Where its members are to be seen, or will be in a moment, it is that one's own row that lights up.
            Modifier.fillMaxWidth().lightsUp { this.project == project.id && !(expanded && (members == null || ordered.any { it.name == session })) }
                .focusMark().clickable(role = Role.Button, onClick = onOpen)
                .padding(start = LocalRowMetrics.current.inset, end = 10.dp, top = LocalRowMetrics.current.vertical, bottom = LocalRowMetrics.current.vertical),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The triangle is the disclosure and has its own hit target: tapping
            // the NAME opens the project, which is what a name is for.
            Icon(
                if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.focusMark().clickable(role = Role.Button, onClick = onToggle).padding(horizontal = 4.dp, vertical = 2.dp).size(Scale.iconLarge),
            )
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    ProjectRules.label(project),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    projectSubtitle(project, ageNow(nowMs, project.updatedAt.takeIf { !ProjectRules.live(project) }?.times(1000L)), members),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (project.waiting > 0) {
                // The one mark on the row, and the house's own vernacular for it:
                // a small dot, no accent rail, no badge count.
                MemberDot("attention")
            }
            // The way into the verbs, at the end of the row where every other
            // list in this product puts one (D-8).
            trailing?.invoke()
        }
        // ⚠⚠ HEIGHT ONLY. The column is fillMaxWidth, so the width it is measured
        // at arrived fixed from the pane and animateContentSize can only move the
        // other axis. Never put a width animation on this chain — see the file's
        // KDoc and DisclosureHeightOnlyTest.
        Column(Modifier.fillMaxWidth().animateContentSize()) {
            if (!expanded) return@Column
            if (ordered.isEmpty()) {
                Text(
                    if (members == null) PROJECT_MEMBERS_LOADING else PROJECT_NO_MEMBERS,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 34.dp, end = 14.dp, bottom = 10.dp),
                )
                return@Column
            }
            // An ended member whose session is gone is a static row: no link to a
            // session that no longer exists (ProjectRules.opensSession).
            ordered.forEach { m ->
                // ⚠ KEYED BY THE MEMBER: a shell's menu open on this row must stay
                // on this member when a poll reorders the cluster — an unkeyed slot
                // hands the open menu to whichever member moved into it, and its
                // Kill to the wrong session (the Sessions list's P-02). By role, end
                // and session name together: a member not spawned yet has NO session
                // name, and keyed by "" alone every such row was one key, matched by
                // position, so a menu opened on one acted on another (12-08 check).
                androidx.compose.runtime.key(m.role, m.endedAt, m.name) {
                    // The row its session name belongs to: only that one wears the session's time
                    // and, winding down, its state (a reused name's ended record is listed too).
                    val shown = ProjectRules.shownMember(ordered, m.name) === m
                    val row: @Composable () -> Unit = {
                        MemberRow(
                            m,
                            nowMs,
                            onClick = if (ProjectRules.opensSession(m)) ({ onOpenMember(m) }) else null,
                            shown = shown,
                            activityAt = memberActivityAt?.invoke(m),
                            nameStyle = memberNameStyle,
                            tip = memberTip,
                            trailing = memberTrailing?.let { slot -> { slot(m) } },
                        )
                    }
                    if (memberMenuArea != null) memberMenuArea(m, row) else row()
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/**
 * A member row drawn as a SESSION row (12-08): the session row's state dot, the
 * member's name in the face the shell's session rows give a session's name, and on
 * the right how long since its session last did anything. No status word and no ⋮:
 * the words the row used to print are the dot's hover now ([tip]), and the shell's
 * menu is the right-click around the row.
 */
@Composable
private fun MemberRow(
    member: ProjectLive,
    nowMs: Long,
    onClick: (() -> Unit)?,
    /** This row is the one its session name belongs to ([ProjectRules.shownMember]). */
    shown: Boolean,
    /** Its session's `activityAt`, epoch seconds; null when the shell's list has none. */
    activityAt: Long?,
    nameStyle: TextStyle?,
    tip: (@Composable (String, @Composable () -> Unit) -> Unit)?,
    trailing: (@Composable () -> Unit)? = null,
) {
    // Only its own session's activity: not a reused name's, a gone session's, or an older
    // session's of the same name (ProjectRules.shownActivity).
    val at = ProjectRules.shownActivity(member, activityAt, shown)
    val now = ageNow(nowMs, at?.times(1000L), member.endedAt?.times(1000L))
    // An ended member's end IS its last activity, and its row says so in words. A record
    // listed under a name a live member now holds ended, whatever answers to that name.
    val ended = if (shown) ProjectRules.endedWords(member, now) else ProjectRules.formerWords(member, now)
    val time = at?.let { TimeWords.short(it, now) }?.takeIf { it.isNotEmpty() }
    val timeTip = at?.let { s -> TimeWords.ago(s, now).takeIf { it.isNotBlank() }?.let { "Last activity $it" } }.orEmpty()
    val tipped: @Composable (String, @Composable () -> Unit) -> Unit = tip ?: { _, mark -> mark() }
    val end: (@Composable RowScope.() -> Unit)? = if (ended == null && time == null && trailing == null) null else {
        {
            if (ended != null) {
                // The ended words SHARE the line rather than taking what they want: a long
                // status once kept its width and the member's name went to nothing
                // (2026-10-30). Shared (ListRow.trailingShares), both ellipsize.
                Text(
                    ended,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            } else if (time != null) {
                // A short mark, as on a session row: the name gives way to it, never the reverse.
                tipped(timeTip) {
                    Text(
                        time,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            trailing?.invoke()
        }
    }
    // The house row, inset one step past the project it belongs to.
    ListRow(
        title = memberLabel(member),
        onClick = onClick,
        modifier = Modifier.padding(start = 18.dp).lightsUp { shown && session == member.name },
        titleMono = true,
        titleStyle = nameStyle,
        leading = {
            tipped(ended ?: ProjectRules.memberWords(member)) {
                // The session rows' dot column: one 8 dp box, so the quiet 6 dp waiting dot
                // leaves the name where every other row has it. The member's state in the
                // session vocabulary: none for an ended or gone member, never a stale one.
                Box(Modifier.size(Scale.dot).testTag(PROJECT_MEMBER_DOT_TAG), contentAlignment = Alignment.Center) {
                    StateDot(ProjectRules.dotWord(member, shown))
                }
            }
        },
        trailingShares = ended != null,
        trailing = end,
    )
}

/**
 * The member mark, in the SESSION vocabulary.
 *
 * Takes the word rather than a colour so `:core` never has to name a colour and
 * both shells get the same mapping. A null word draws a hole of the same size —
 * not a grey dot, which would read as "idle" rather than as "nothing known".
 */
@Composable
internal fun MemberDot(word: String?) {
    val colour: Color? = when (word) {
        "attention" -> LocalHuginnColors.current.stateAttention
        "running" -> MaterialTheme.colorScheme.primary
        "idle" -> MaterialTheme.colorScheme.outline
        else -> null
    }
    if (colour == null) {
        Spacer(Modifier.size(8.dp))
        return
    }
    Surface(color = colour, shape = CircleShape, modifier = Modifier.size(8.dp)) {}
}

/** What a section with nothing in it says, so an empty list is not a broken one. */
/**
 * The LIST pane's empty state. One short sentence.
 *
 * ⚠ THE EXPLANATION LIVES IN THE OTHER PANE. With no projects both panes are on
 * screen at once, and each used to carry its own paragraph about what a project
 * is — two different wordings of the same three facts, side by side. The pane
 * with the room says it (see [PROJECTS_BLURB]); this one is 280dp wide and says
 * the fact.
 */
const val PROJECTS_EMPTY: String = "No projects yet."

/** What a project IS, said once, in the pane wide enough for it. */
const val PROJECTS_BLURB: String =
    "In a project several sessions work on one thing: a lead sizes the work and proposes who joins, and you approve it before " +
    "anything is started."

/** The disclosure of a project whose membership the shell has not fetched yet. */
const val PROJECT_MEMBERS_LOADING: String = "Loading its sessions…"

/** The disclosure of a project that genuinely has nobody in it yet. */
const val PROJECT_NO_MEMBERS: String = "No members yet. The lead is still sizing the work."

/** The test tag on a member row's state dot (one per member row, in the unmerged tree). */
const val PROJECT_MEMBER_DOT_TAG: String = "project.member.dot"

/**
 * What a member is CALLED wherever the project views name it — tree rows, the
 * crumb, the header menu's section, the dashboard, on both shells: its display
 * name when one is set, else its role, and the lead said out loud.
 *
 * The role rather than either session name, because within one cluster the role
 * IS the identity — `stick-docs` and `stick/docs` are both just "docs" with the
 * project's own name stuck on the front of it. The display name (`label`) only
 * changes what the apps draw: the tmux and peer names never move.
 */
fun memberLabel(member: ProjectMemberState): String {
    val role = member.label?.trim()?.takeIf { it.isNotEmpty() }
        ?: member.role.trim().takeIf { it.isNotEmpty() }
        ?: member.claudeName.substringAfterLast('/').takeIf { it.isNotEmpty() }
        ?: member.name
    // A lead whose role is already "lead" read "lead (lead)".
    return if (member.lead && !role.equals("lead", ignoreCase = true)) "$role (lead)" else role
}

/**
 * The one line under a project's name: who is working, where, and what state the
 * cluster is in.
 *
 * The rollup leads because it is the answer to the only question this row is
 * asked. The directory comes second and only when there is one — an absent fact
 * is absent, not an empty slot between two dots (the device line's rule).
 *
 * ⚠ THE COUNTS ARE THE MEMBER ROWS' OWN once the disclosure has loaded them
 * ([ProjectRules.rollupWords] with members): the row's counts arrive on the list
 * poll and the members on their own fetch, and a line that was summed at a
 * different moment from the rows under it disagreed with its own tree — "1 of 3
 * working" over three rows drawn busy. Until the members load, the daemon's
 * counts on the row are all there is.
 */
fun projectSubtitle(project: ProjectRow, nowMs: Long, members: List<ProjectLive>? = null): String {
    val bits = mutableListOf<String>()
    bits += ProjectRules.rollupWords(project, members)
    if (ProjectRules.hasProposal(project)) {
        ProjectRules.manifestSummary(project)?.let { bits += it }
    }
    project.cwd.trim().takeIf { it.isNotEmpty() }?.let { bits += it }
    if (!ProjectRules.live(project)) {
        // The daemon's own sentence about why, when it archived this itself —
        // "the lead session is gone" is the whole story and a client summary of
        // it is not.
        bits += project.endedReason?.trim()?.takeIf { it.isNotEmpty() } ?: "archived"
        agoWords(project.updatedAt, nowMs).takeIf { it.isNotBlank() }?.let { bits += it }
    }
    return bits.joinToString(" · ")
}
