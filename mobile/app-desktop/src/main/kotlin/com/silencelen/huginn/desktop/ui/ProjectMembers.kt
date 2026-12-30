package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import com.silencelen.huginn.desktop.ui.common.BESIDE_ROW_MENU
import com.silencelen.huginn.desktop.ui.common.RowMenuButton
import androidx.compose.runtime.Composable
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
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectMemberState
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.ui.common.DeskType
import com.silencelen.huginn.desktop.ui.common.MenuButton
import com.silencelen.huginn.desktop.ui.common.ProjectVerbs
import com.silencelen.huginn.desktop.ui.common.RestartWords
import com.silencelen.huginn.desktop.ui.common.RowMenu
import com.silencelen.huginn.desktop.ui.common.Tip
import com.silencelen.huginn.desktop.ui.common.projectMenu
import com.silencelen.huginn.desktop.ui.common.TerminalVerb
import com.silencelen.huginn.desktop.ui.common.rememberTerminalVerb
import com.silencelen.huginn.ui.ProjectsListView
import com.silencelen.huginn.ui.EndVerbs
import com.silencelen.huginn.ui.PROJECT_END_VERB
import com.silencelen.huginn.ui.ProjectRules
import com.silencelen.huginn.ui.memberLabel
import com.silencelen.huginn.ui.system.tabGoesOn
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.silencelen.huginn.ui.system.takesKeyboard
import com.silencelen.huginn.ui.system.enterDoes
import com.silencelen.huginn.ui.InterruptWords

/**
 * The member verbs of the Projects page, wired once for both of its panes.
 *
 * A member is a session, so its menu is the session row's (`projectMenu(project,
 * member, verbs)`): the same interrupt, compact, restart and copy as the Sessions
 * list, plus the dashboard's New task… and Ask to wrap up, plus Rename…, which
 * sets the member's DISPLAY NAME only — its tmux and peer names never move.
 */

/** The display-name field, for tests. */
internal const val MEMBER_LABEL_FIELD: String = "member.label.field"

/** What a member verb opened, held by the pane whose menu it was. */
internal class MemberDialogState {
    /** Which session it is about, by when it began: another one can be called the same by now ([AppStore.stillThere]). Empty where it is about none. */
    var since by mutableStateOf<Map<String, Long>>(emptyMap())

    var labelling by mutableStateOf<Pair<ProjectRow, ProjectMemberState>?>(null)
    var tasking by mutableStateOf<Pair<ProjectRow, ProjectMemberState>?>(null)

    /** A restart held because somebody is attached: `force` goes out only after a yes. */
    var restartAttached by mutableStateOf<String?>(null)

    /** What ends a member or puts a project away asks first, as it does on the Sessions page: the palette takes it with one Enter. */
    var ending by mutableStateOf<EndingAsk?>(null)

    fun nothing() { labelling = null; tasking = null; restartAttached = null; ending = null }
}

/** One question before something ends: what it is about, what comes of it, the button's word. */
internal class EndingAsk(val lead: String, val target: String, val body: String, val verb: String, val red: Boolean, val yes: () -> Unit) {
    /** What there is to do in place of it, or null where one can only leave it. */
    var instead: Instead? = null
}

/** Both panes' [ProjectVerbs]: the project's own, and every member verb. */
@Composable
internal fun projectVerbs(
    store: AppStore,
    scope: CoroutineScope,
    dialogs: MemberDialogState,
    rename: (ProjectRow) -> Unit,
    delete: (ProjectRow) -> Unit,
    message: (ProjectRow, ProjectMemberState) -> Unit,
): ProjectVerbs {
    val clipboard = LocalClipboardManager.current
    return projectVerbsOf(store, scope, dialogs, { clipboard.setText(AnnotatedString(it)) }, rememberTerminalVerb(store), rename, delete, message)
}

/** The same without a composition, with what it needs of one. */
internal fun projectVerbsOf(
    store: AppStore,
    scope: CoroutineScope,
    dialogs: MemberDialogState,
    copy: (String) -> Unit,
    terminal: TerminalVerb?,
    rename: (ProjectRow) -> Unit,
    delete: (ProjectRow) -> Unit,
    message: (ProjectRow, ProjectMemberState) -> Unit,
): ProjectVerbs {
    fun act(block: suspend () -> Unit) {
        scope.launch { runCatching { block() }.onFailure { store.noteError(it) } }
    }
    fun about(since: Map<String, Long>): ProjectVerbs {
        fun asks(question: () -> Unit) { dialogs.since = since; question() }
        /** What is done, or asked, about the session it was chosen for, and about no other that is called so by now. */
        fun to(name: String, does: () -> Unit) { if (store.toldStillThere(listOf(name), since).isNotEmpty()) asks(does) }
        return ProjectVerbs(
            open = { store.openProject(it.id) },
            rename = rename,
            setStatus = { p, status ->
                val set = { scope.launch { store.saveProject(p.id, p.rev, status = status) }; Unit }
                if (status != "archived") set() else asks {
                    dialogs.ending = EndingAsk(
                        "Archive", ProjectRules.label(p), "Nothing of it is deleted, and its sessions are not ended. No new work is started in it.", "Archive", red = false, set,
                    )
                }
            },
            delete = delete,
            openMember = { p, m -> store.openProject(p.id); store.openProjectMember(m.name) },
            message = { p, m -> to(m.name) { message(p, m) } },
            // ⚠ THE TMUX SESSION, NOT THE MEMBERSHIP ROW. Killing a member stops the
            // `claude` in that pane; the project keeps the record, which is what makes
            // "it died and I can see that it died" possible at all.
            endMember = { _, m -> to(m.name) {
                dialogs.ending = EndingAsk(EndVerbs.HARD, m.name, "The tmux session and anything running inside it stop.", EndVerbs.hard(1), red = true) {
                    act {
                        store.client.killSession(m.name, since[m.name])
                        // Only this member's view: a kill from the tree must not close another member left open.
                        if (store.projectMember.value == m.name) store.openProjectMember(null)
                        store.refreshProjectMembers()
                        store.refreshSessions()
                    }
                }
            } },
            openTerminal = terminal?.let { t -> TerminalVerb(t.label) { name -> to(name) { t.open(name) } } },
            renameMember = { p, m -> asks { store.keyboard.ahead.opens(); dialogs.labelling = p to m } },
            // The session row's own three, by tmux name: Esc as the key, "/compact"
            // typed, the name onto the clipboard.
            interrupt = { name -> to(name) {
                store.interrupts(name, since[name], ::act) {
                    dialogs.since = since
                    dialogs.ending = EndingAsk(InterruptWords.TITLE, name, INTERRUPT_ASKS, INTERRUPT_VERB, red = false) { act { store.client.sendKeys(name, keys = listOf("Escape"), createdAt = since[name]) } }
                        .apply { instead = Instead(InterruptWords.SHOW) { store.showsQuestion(name) } }
                }
            } },
            copyName = copy,
            compact = { name -> to(name) { act { store.client.compactSession(name, since[name]) } } },
            // As on the Sessions page: no confirm, EXCEPT when somebody is attached.
            restart = { s ->
                to(s.name) { if (s.attachedClients > 0) dialogs.restartAttached = s.name else act { store.restartSession(s.name, createdAt = since[s.name]) } }
            },
            newTask = { p, m -> to(m.name) { store.keyboard.ahead.opens(); dialogs.tasking = p to m } },
            wrapUp = { p, m -> to(m.name) {
                dialogs.ending = EndingAsk(
                    PROJECT_END_VERB, memberLabel(m), "It is asked to finish and commit, and its session ends once it settles.", "Send wrap-up", red = false,
                ) { scope.launch { store.endMember(p.id, m.role, since[m.name]) } }
            } },
            sessionOf = { name -> store.sessions.value.firstOrNull { it.name == name } },
            seen = { about(it) },
        )
    }
    return about(emptyMap())
}

/**
 * The project tree with every door on it: the project's ⋮, and on each MEMBER
 * row a right-click opening `projectMenu(project, member, verbs)`.
 *
 * A member row reads as a SESSION row (12-08): the state dot, the name in the
 * session rows' mono type, and how long since its session last did anything, each
 * mark with a session row's hover words. Its ⋮ comes with the pointer and the keyboard, as on the Sessions list.
 */
@Composable
internal fun ProjectTree(
    projects: List<ProjectRow>,
    nowMs: Long,
    expanded: Set<String>,
    members: Map<String, List<ProjectLive>>,
    verbs: ProjectVerbs,
    onToggle: (String) -> Unit,
    onOpenProject: (ProjectRow) -> Unit,
    onOpenMember: (ProjectRow, ProjectLive) -> Unit,
    modifier: Modifier = Modifier,
) {
    ProjectsListView(
        projects = projects,
        nowMs = nowMs,
        expanded = expanded,
        members = members,
        onToggle = onToggle,
        onOpenProject = onOpenProject,
        onOpenMember = onOpenMember,
        modifier = modifier,
        // The pane pins its own header above the tree.
        header = null,
        rowTrailing = { project -> MenuButton({ projectMenu(project, verbs) }, "Project actions") },
        memberMenuArea = { project, m, row ->
            RowMenu({ projectMenu(project, m, verbs) }) {
                val over = remember { MutableInteractionSource() }
                val hovered by over.collectIsHoveredAsState()
                var keyboard by remember { mutableStateOf(false) }
                Row(Modifier.hoverable(over).onFocusChanged { keyboard = it.hasFocus }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(end = BESIDE_ROW_MENU)) { row() }
                    RowMenuButton(memberLabel(m), shown = hovered || keyboard)
                }
            }
        },
        // The member's session, by tmux name, from the same list the menu's Restart reads.
        memberActivityAt = { m -> com.silencelen.huginn.ui.ProjectRules.sessionActivity(m, verbs.sessionOf(m.name)) },
        memberNameStyle = LocalMonoStyle.current.copy(
            fontSize = DeskType.rowTitle.fontSize,
            lineHeight = DeskType.rowTitle.lineHeight,
        ),
        memberTip = { words, mark -> Tip(words) { mark() } },
    )
}

/** The dialogs a member verb opens, for whichever pane holds [dialogs]. */
@Composable
internal fun MemberDialogs(store: AppStore, dialogs: MemberDialogState, scope: CoroutineScope) {
    // A question goes with its session. What somebody is writing stays, and says that there is nobody to send it to.
    if (dialogs.ending != null || dialogs.restartAttached != null || dialogs.labelling != null) WhileThere(store, dialogs.since) {
        dialogs.ending = null; dialogs.restartAttached = null; dialogs.labelling = null
    }
    val since = dialogs.since
    fun there() = since.keys.toList().let { store.toldStillThere(it, since).size == it.size }
    dialogs.labelling?.let { (project, member) ->
        MemberLabelDialog(
            member = member,
            onDismiss = { dialogs.labelling = null },
            onSave = { label -> store.labelMember(project.id, member.role, label) },
        )
    }
    dialogs.tasking?.let { (project, member) ->
        NewTaskDialog(
            member = member,
            gone = goneFor(store, since),
            onDismiss = { dialogs.tasking = null },
            onSend = { task ->
                if (there()) {
                    dialogs.tasking = null
                    scope.launch { store.reroleMember(project.id, member.role, task, since[member.name]) }
                }
            },
        )
    }
    dialogs.ending?.let { ask ->
        DisableSelection {
            AlertDialog(
                onDismissRequest = { dialogs.ending = null },
                title = { com.silencelen.huginn.ui.ConfirmTitle(ask.lead, ask.target) },
                text = { Text(ask.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                confirmButton = {
                    TextButton(onClick = { dialogs.ending = null; if (there()) ask.yes() }) {
                        Text(ask.verb, color = if (ask.red) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    }
                },
                dismissButton = { TextButton(onClick = { dialogs.ending = null; ask.instead?.does?.invoke() }) { Text(ask.instead?.words ?: "Cancel") } },
            )
        }
    }
    // The attached-restart question stays with the pane (ProjectsPane.kt), where
    // its guard (ProjectsRestartNowTest) reads it.
    RestartAttachedQuestion(store, dialogs, scope)
}

/**
 * "Rename…" on a member: its DISPLAY NAME. The placeholder is the role (what the
 * apps show without a name); an empty field clears the name.
 *
 * [onSave] sends it and answers the daemon's refusal, or null once the name is
 * set. ⚠ A REFUSAL KEEPS THE DIALOG OPEN, word for word under the field, with
 * what was typed still in it — the 40-character cap and an older daemon's "no"
 * are both sentences that say what to do.
 */
@Composable
internal fun MemberLabelDialog(
    member: ProjectMemberState,
    onDismiss: () -> Unit,
    onSave: suspend (String?) -> String?,
) {
    var text by remember(member.name) { mutableStateOf(member.label.orEmpty()) }
    var refusal by remember(member.name) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun save() {
        if (busy) return
        busy = true
        scope.launch {
            val answer = onSave(text.trim().ifEmpty { null })
            busy = false
            if (answer == null) onDismiss() else refusal = answer
        }
    }
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Rename ${memberLabel(member)}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "The name the apps show for this member. Its session keeps its own name.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    var field by rememberMarked(text)
                    OutlinedTextField(
                        value = field,
                        onValueChange = { field = it; if (it.text != text) { text = it.text; refusal = null } },
                        placeholder = { Text(member.role) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().takesKeyboard().enterDoes { if (!busy) save() }.testTag(MEMBER_LABEL_FIELD),
                    )
                    refusal?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { save() }, enabled = !busy) { Text("Save") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}

/** What a box says for whom there is nobody left: [since] is who it was for. Null while there is. */
@Composable
internal fun goneFor(store: AppStore, since: Map<String, Long>): String? {
    val sessions by store.sessions.collectAsState()
    return remember(sessions, since) { (since.keys - store.stillThere(since.keys.toList(), since).toSet()).firstOrNull()?.let { "$it is not there any more, so this goes to nobody. Copy it if you still need it." } }
}

/** "New task…": the dashboard's re-role, typed into the member. */
@Composable
internal fun NewTaskDialog(member: ProjectMemberState, gone: String? = null, onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var task by remember(member.name) { mutableStateOf("") }
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("New task for ${memberLabel(member)}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = task,
                        onValueChange = { task = it },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth().tabGoesOn().takesKeyboard(),
                    )
                    gone?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = { onSend(task.trim()) }, enabled = task.isNotBlank() && gone == null) { Text("Send the new task") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}
