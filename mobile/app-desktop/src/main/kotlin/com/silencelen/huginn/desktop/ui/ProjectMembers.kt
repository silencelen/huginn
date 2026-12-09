package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.silencelen.huginn.desktop.ui.common.rememberTerminalVerb
import com.silencelen.huginn.ui.ProjectsListView
import com.silencelen.huginn.ui.memberLabel
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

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
    var labelling by mutableStateOf<Pair<ProjectRow, ProjectMemberState>?>(null)
    var tasking by mutableStateOf<Pair<ProjectRow, ProjectMemberState>?>(null)

    /** A restart held because somebody is attached: `force` goes out only after a yes. */
    var restartAttached by mutableStateOf<String?>(null)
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
    val terminal = rememberTerminalVerb(store)
    fun act(block: suspend () -> Unit) {
        scope.launch { runCatching { block() }.onFailure { store.noteError(it) } }
    }
    return ProjectVerbs(
        open = { store.openProject(it.id) },
        rename = rename,
        setStatus = { p, status -> scope.launch { store.saveProject(p.id, p.rev, status = status) } },
        delete = delete,
        openMember = { p, m -> store.openProject(p.id); store.openProjectMember(m.name) },
        message = message,
        // ⚠ THE TMUX SESSION, NOT THE MEMBERSHIP ROW. Killing a member stops the
        // `claude` in that pane; the project keeps the record, which is what makes
        // "it died and I can see that it died" possible at all.
        endMember = { _, m ->
            act {
                store.client.killSession(m.name)
                // Only this member's view: a kill from the tree must not close another member left open.
                if (store.projectMember.value == m.name) store.openProjectMember(null)
                store.refreshProjectMembers()
                store.refreshSessions()
            }
        },
        openTerminal = terminal,
        renameMember = { p, m -> dialogs.labelling = p to m },
        // The session row's own three, by tmux name: Esc as the key, "/compact"
        // typed, the name onto the clipboard.
        interrupt = { name -> act { store.client.sendKeys(name, keys = listOf("Escape")) } },
        copyName = { name -> clipboard.setText(AnnotatedString(name)) },
        compact = { name -> act { store.client.compactSession(name) } },
        // As on the Sessions page: no confirm, EXCEPT when somebody is attached.
        restart = { s ->
            if (s.attachedClients > 0) dialogs.restartAttached = s.name else act { store.restartSession(s.name) }
        },
        newTask = { p, m -> dialogs.tasking = p to m },
        wrapUp = { p, m -> scope.launch { store.endMember(p.id, m.role) } },
        sessionOf = { name -> store.sessions.value.firstOrNull { it.name == name } },
    )
}

/**
 * The project tree with every door on it: the project's ⋮, and on each MEMBER
 * row a right-click opening `projectMenu(project, member, verbs)`.
 *
 * A member row reads as a SESSION row (12-08): the state dot, the name in the
 * session rows' mono type, and how long since its session last did anything, each
 * mark with a session row's hover words. No ⋮ on it, as on the Sessions list.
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
        memberMenuArea = { project, m, row -> RowMenu({ projectMenu(project, m, verbs) }) { row() } },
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
            onDismiss = { dialogs.tasking = null },
            onSend = { task ->
                dialogs.tasking = null
                scope.launch { store.reroleMember(project.id, member.role, task) }
            },
        )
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
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it; refusal = null },
                        placeholder = { Text(member.role) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag(MEMBER_LABEL_FIELD),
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

/** "New task…": the dashboard's re-role, typed into the member. */
@Composable
internal fun NewTaskDialog(member: ProjectMemberState, onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var task by remember(member.name) { mutableStateOf("") }
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("New task for ${memberLabel(member)}") },
            text = {
                OutlinedTextField(
                    value = task,
                    onValueChange = { task = it },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = { onSend(task.trim()) }, enabled = task.isNotBlank()) { Text("Send the new task") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}
