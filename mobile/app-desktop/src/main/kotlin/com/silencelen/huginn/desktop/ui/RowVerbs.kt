package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.ProjectMemberState
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.data.Round
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.ui.common.ARCHIVE_WORD
import com.silencelen.huginn.desktop.ui.common.ChatVerbs
import com.silencelen.huginn.desktop.ui.common.HuginnMenuItem
import com.silencelen.huginn.desktop.ui.common.MenuSection
import com.silencelen.huginn.desktop.ui.common.ProjectVerbs
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.desktop.ui.common.TerminalVerb
import com.silencelen.huginn.desktop.ui.common.chatMenu
import com.silencelen.huginn.desktop.ui.common.projectMenu
import com.silencelen.huginn.desktop.ui.common.rememberTerminalVerb
import com.silencelen.huginn.desktop.ui.common.sessionMenu
import com.silencelen.huginn.ui.ChatRules
import com.silencelen.huginn.ui.ProjectRules
import com.silencelen.huginn.ui.VerbTone
import com.silencelen.huginn.ui.memberLabel
import com.silencelen.huginn.ui.InterruptWords
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What a verb asks before it does something. It belongs to the window and not to the list whose menu asked: the header over a conversation
 * and Ctrl+K have the same verbs, and ask the same.
 */
class Asking {
    internal var renaming by mutableStateOf<RenameTarget?>(null)
    internal var confirming by mutableStateOf<ConfirmTarget?>(null)
    internal var namingSession by mutableStateOf(false)
    internal val projects = ProjectAsking()

    /** Nothing is asked any more: the page it was asked on has gone, and minutes later nobody knows what this was about. */
    internal fun nothing() {
        renaming = null; confirming = null; namingSession = false
        projects.nothing()
    }
}

/** The same of a project and its members. */
class ProjectAsking {
    internal var renaming by mutableStateOf<ProjectRow?>(null)
    internal var deleting by mutableStateOf<ProjectRow?>(null)
    internal var messaging by mutableStateOf<Pair<ProjectRow, ProjectMemberState>?>(null)
    internal val members = MemberDialogState()

    internal fun nothing() {
        renaming = null; deleting = null; messaging = null
        members.nothing()
    }
}

/** The verbs of chats and sessions, for their rows, for the header over a conversation and for the palette. */
class RowVerbs(val chats: ChatVerbs, val sessions: SessionVerbs)

/** What is said of sessions that somebody chose a verb for and that have ended meanwhile, whatever is called like them now. */
internal fun goneWords(names: List<String>): String =
    if (names.size == 1) "${names[0]} is not there any more. Nothing was done." else "${names.joinToString(", ")} are not there any more. Nothing was done to them."

/** Closes what is asked about sessions, or asks it of fewer, as soon as one of them is there no longer. [left] has those that are. */
@Composable
internal fun WhileThere(store: AppStore, since: Map<String, Long>, left: (List<String>) -> Unit) {
    val sessions by store.sessions.collectAsState()
    LaunchedEffect(sessions, since) {
        val there = store.stillThere(since.keys.toList(), since)
        if (there.size < since.size) { store.toldStillThere(since.keys.toList(), since); left(there) }
    }
}

/**
 * Counts the sessions that were called [name] while it is shown, by when each began. What is open over one of them is keyed by this, so that it
 * goes with it. 0 is "not known yet" and no other session.
 */
@Composable
internal fun whichSession(name: String, createdAt: Long): Int {
    val seen = remember(name) { LongArray(2) }
    if (createdAt > 0 && createdAt != seen[0]) { if (seen[0] > 0) seen[1]++; seen[0] = createdAt }
    return seen[1].toInt()
}

internal const val INTERRUPT_ASKS = InterruptWords.ASKS
internal const val INTERRUPT_VERB = InterruptWords.ESC

/**
 * Esc into the session's pane, for whoever does not see it. Where a question waits Esc is an answer, and the answer is no: [asks] first. The
 * list knows of one after a few seconds, so the server looks once more. An older one does not, and presses.
 *
 * @param seen whoever asks has a question of that session before them
 */
internal fun AppStore.interrupts(name: String, createdAt: Long?, act: (suspend () -> Unit) -> Unit, seen: Boolean = false, asks: () -> Unit) {
    if (seen || sessions.value.firstOrNull { it.name == name }?.state == "attention") return asks()
    act {
        try { client.sendKeys(name, keys = listOf("Escape"), createdAt = createdAt, unlessAsking = true) }
        catch (e: HuginnClient.HuginnException) { if (e.reason == "asking") asks() else throw e }
    }
}

/** @param scope one that stays when the list, the page or the palette goes: what was asked of the server is not taken back then, and what it answers is told */
@Composable
internal fun rememberRowVerbs(store: AppStore, scope: CoroutineScope): RowVerbs {
    val asking = store.asking
    val archives by store.archiveAvailable.collectAsState()
    val shares by store.shares.supported.collectAsState()
    val terminal = rememberTerminalVerb(store)
    fun act(block: suspend () -> Unit) { scope.launch { runCatching { block() }.onFailure { store.noteError(it) } } }
    fun copy(text: String) { runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) } }
    return remember(store, scope, archives, shares, terminal) {
        /** The verbs for the sessions that somebody saw, by when each of them began. */
        fun sessions(since: Map<String, Long>): SessionVerbs {
            fun to(name: String, does: () -> Unit) { if (store.toldStillThere(listOf(name), since).isNotEmpty()) does() }
            fun toAll(names: List<String>, does: (List<String>) -> Unit) { store.toldStillThere(names, since).takeIf { it.isNotEmpty() }?.let(does) }
            fun of(names: List<String>) = since.filterKeys { it in names }
            return SessionVerbs(
                // Guarded like the row's own click: the menu reaches the same pane, and a session the daemon will not route to bounces it.
                // See [sessionAddressable].
                open = { if (sessionAddressable(it)) store.openSession(it) },
                rename = { s -> to(s.name) { store.keyboard.ahead.opens(); asking.renaming = RenameTarget.OfSession(s.name, s.name, of(listOf(s.name))) } },
                // The pane's own interrupt, sent as the key rather than as a verb the daemon would have to invent: Esc is what a person at that
                // tmux window would press, and it is what the menu item is named after.
                interrupt = { name -> to(name) { store.interrupts(name, since[name], ::act) { asking.confirming = ConfirmTarget.InterruptAsking(name, of(listOf(name))) } } },
                copyName = { copy(it) },
                // No confirm dialog: compaction is cheap and reversible-in-effect (it only rewrites context). Success is silent — the
                // Compacting… marker appears when it starts; a 409 (waiting question / plain shell) surfaces its note.
                compact = { name -> to(name) { act { store.client.compactSession(name, since[name]) } } },
                softEnd = { names -> toAll(names) { asking.confirming = ConfirmTarget.SoftEndSessions(it, of(it)) } },
                // Null on a daemon without the feature, which keeps the item out of the menu entirely rather than offering a verb that can
                // only 404.
                archive = if (archives == true) ({ names -> toAll(names) { asking.confirming = ConfirmTarget.ArchiveSessions(it, of(it)) } }) else null,
                kill = { names -> toAll(names) { asking.confirming = ConfirmTarget.KillSessions(it, of(it)) } },
                openTerminal = terminal?.let { t -> TerminalVerb(t.label) { name -> to(name) { t.open(name) } } },
                // A restart resumes the conversation in place, so it needs no confirm — EXCEPT when somebody is attached to the session's tmux
                // window (a terminal opened from here, or anywhere else): the daemon holds it on `attached`, and the only way past that hold is
                // `force`, which is asked once, here, never sent by default. The row's own count is the fact.
                restart = { s ->
                    to(s.name) {
                        if (s.attachedClients > 0) asking.confirming = ConfirmTarget.RestartAttached(s.name, of(listOf(s.name)))
                        else act { store.restartSession(s.name, createdAt = since[s.name]) }
                    }
                },
                // Only on a daemon whose digest carries `shares`: an older one has no route.
                shareScreen = if (shares) ({ name -> to(name) { store.shares.startOwn(name) } }) else null,
                seen = { sessions(it) },
            )
        }
        RowVerbs(
            chats = ChatVerbs(
                open = { store.openChat(it) },
                rename = { store.keyboard.ahead.opens(); asking.renaming = RenameTarget.OfChat(it.id, it.title ?: "") },
                stop = { id -> act { store.client.cancelChat(id); store.refreshChats() } },
                copyId = { copy(it) },
                delete = { ids -> asking.confirming = ConfirmTarget.DeleteChats(ids) },
            ),
            sessions = sessions(emptyMap()),
        )
    }
}

/** What a round's card offers, for the palette: run it now, and pause it or take it up again. */
class RoundVerbs(val run: (Round) -> Unit, val setEnabled: (Round, Boolean) -> Unit)

fun roundMenu(round: Round, verbs: RoundVerbs): List<ContextMenuItem> = listOf(
    HuginnMenuItem("Run now", why = "It is running now.".takeIf { round.running }, words = listOf("run", "start")) { verbs.run(round) },
    if (round.enabled) HuginnMenuItem("Pause", words = listOf("pause", "stop")) { verbs.setEnabled(round, false) }
    else HuginnMenuItem("Resume", words = listOf("resume", "continue")) { verbs.setEnabled(round, true) },
)

/**
 * The verbs of all there is, each from the list its right-click menu shows. "Open" is not among them: the thing's own line does that.
 *
 * A session that belongs to a project has that menu, of a member: its name is the project's, and the server refuses the session's Rename.
 */
internal fun paletteActs(
    sessions: List<Session>,
    chats: List<Chat>,
    projects: List<ProjectRow>,
    /** By their project's id. */
    members: Map<String, List<ProjectMemberState>>,
    rounds: List<Round>,
    verbs: RowVerbs,
    projectVerbs: ProjectVerbs?,
    roundVerbs: RoundVerbs?,
    /** Whose terminal has a line of its own already ([PaletteItem.OpenTerminal]). */
    terminalOf: String? = null,
): List<PaletteItem.Act> = buildList {
    fun of(subject: String, name: String, what: String, menu: List<ContextMenuItem>, without: String? = null, since: Long = 0) = menu.forEach { row ->
        if (row is MenuSection || row.label == "Open" || row.label == without) return@forEach
        val item = row as? HuginnMenuItem
        val own = item?.words.orEmpty()
        val ends = item != null && item.tone != VerbTone.PLAIN || ARCHIVE_WORD in own
        add(PaletteItem.Act(subject, row.label, name, item?.why ?: what, own, what.substringBefore(' '), ends, item?.asks == true, item?.why, since, row.onClick))
    }
    val byId = projects.associateBy { it.id }
    val mine = members.flatMap { (id, of) -> of.filter { !ProjectRules.ended(it) && it.name.isNotEmpty() }.mapNotNull { m -> byId[id]?.let { m.name to (it to m) } } }.toMap()
    for (s in sessions) {
        val (project, member) = mine[s.name] ?: (null to null)
        val key = PaletteItem.OpenSession(s.name, "", "").key
        val title = s.title?.takeIf { it != s.name }
        val without = verbs.sessions.openTerminal?.label.takeIf { s.name == terminalOf }
        if (member != null && project != null && projectVerbs != null) of(key, s.name, listOfNotNull("session", memberLabel(member), ProjectRules.label(project)).joinToString(" · "), projectMenu(project, member, projectVerbs), without, s.createdAt)
        else of(key, s.name, listOfNotNull("session", title).joinToString(" · "), sessionMenu(s, emptySet(), verbs.sessions), without, s.createdAt)
    }
    for (c in chats) of(PaletteItem.OpenChat(c.id, "", "").key, ChatRules.listLabel(c), "chat", chatMenu(c, emptySet(), verbs.chats))
    if (projectVerbs != null) for (p in ProjectRules.orderedProjects(projects)) of(PaletteItem.OpenProject(p.id, "", "").key, ProjectRules.label(p), "project", projectMenu(p, projectVerbs))
    if (roundVerbs != null) for (r in rounds) of(PaletteItem.OpenRound(r.id, "", "").key, r.title, "round", roundMenu(r, roundVerbs))
}
