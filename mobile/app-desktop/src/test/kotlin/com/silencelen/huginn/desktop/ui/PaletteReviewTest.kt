package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.data.Round
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionProject
import com.silencelen.huginn.data.SessionRuntime
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.ui.common.ChatVerbs
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.desktop.ui.common.TerminalVerb
import com.silencelen.huginn.desktop.ui.common.sessionMenu
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.SettingsProbe
import com.silencelen.huginn.settings.Surface
import kotlin.test.Test
import kotlin.test.assertEquals

/** What Enter does in Ctrl+K when it comes at once, before anybody has read a line. */
class PaletteReviewTest {
    private val did = mutableListOf<String>()
    private val asks = mutableListOf<String>()
    private val verbs = RowVerbs(
        ChatVerbs({}, { asks += "rename ${it.id}" }, { did += "stop $it" }, {}, { asks += "delete $it" }),
        SessionVerbs(
            open = {}, rename = { asks += "rename ${it.name}" }, interrupt = { did += "interrupt $it" }, copyName = {}, compact = { did += "compact $it" },
            softEnd = { asks += "wrap up $it" }, archive = { asks += "archive $it" }, kill = { asks += "kill $it" },
            openTerminal = TerminalVerb("Open in terminal") { }, restart = { did += "restart ${it.name}" }, shareScreen = { did += "share the screen with $it" },
        ),
    )
    private fun session(name: String) = Session(name = name, state = "running", createdAt = 1, runtime = SessionRuntime())
    private fun all(sessions: List<Session>, chats: List<Chat> = listOf(Chat(id = "c1", title = "Seeds for the spring", mode = "ask"))): List<PaletteItem> {
        val rounds = listOf(Round("r1", "Nightly check"), Round("r2", "Weekly review", enabled = false))
        return paletteItems(
            chats, sessions, settings = SettingsCatalog.visibleCategories(SettingsProbe(headroom = true), Surface.DESKTOP), offered = View.entries, rounds = rounds,
            acts = paletteActs(sessions, chats, emptyList(), emptyMap(), rounds, verbs, null, RoundVerbs({ did += "run ${it.id}" }, { r, on -> did += "${r.id} $on" })),
        )
    }

    /** Types [words] and presses Enter: what has been done by then, without a question. */
    private fun entered(words: String, open: String?): Pair<String?, List<String>> {
        did.clear(); asks.clear()
        val s = PaletteState(all(listOf("meadow", "orchard").map(::session)), open); s.type(words)
        val line = s.lines.getOrNull(s.at)?.takeIf { it.can }
        (line?.item as? PaletteItem.Act)?.run?.invoke()
        return line?.item?.label to did.toList()
    }

    private val single = listOf("stop", "cancel", "interrupt", "esc", "escape", "run", "start", "restart", "update", "updates", "upd", "compact", "context", "share", "screen", "scr", "pause", "resume", "continue", "int", "can", "res", "ru", "sto")

    @Test
    fun `a verb alone does nothing at once to a session, a chat or a round that nobody named and nobody sees`() {
        val at = single.associateWith { entered(it, open = null) }.filterValues { it.second.isNotEmpty() }
        assertEquals(emptyMap(), at)
    }

    @Test
    fun `a word that is no command does nothing at once to the session that is open`() {
        val at = listOf("update", "updates", "upd", "screen", "scr", "context", "con", "res", "can", "int", "up", "sha").associateWith { entered(it, open = "session:orchard") }.filterValues { it.second.isNotEmpty() }
        assertEquals(emptyMap(), at)
    }

    /** The rows are those of the window: on another page, with the session still open behind it. "orch" is also "arch" with a slip. */
    @Test
    fun `the beginning of a name goes to what is called that, and brings no verb over it`() {
        val sessions = listOf("meadow", "orchard").map(::session)
        val items = paletteItems(emptyList(), sessions, offered = View.entries, terminal = TerminalTarget("orchard", null, "Open in terminal"), acts = paletteActs(sessions, emptyList(), emptyList(), emptyMap(), emptyList(), verbs, null, null, terminalOf = "orchard"))
        val at = listOf("orc", "orch", "orcha", "orchar", "orchard").associateWith { q -> PaletteState(items, "session:orchard").also { it.type(q) }.lines.first().item.label }
        assertEquals(at.mapValues { "orchard" }, at)
        assertEquals(emptyList(), PaletteState(items, "session:orchard").also { it.type("orch") }.lines.map { it.item }.filterIsInstance<PaletteItem.Act>().map { it.label }, "nobody typed a verb")
    }

    /** The server refuses to rename one (409): its name is its project's. The list says of each session whether it is one, and of which project. */
    @Test
    fun `a member of a project that nobody has opened yet is not offered a session's Rename`() {
        val pears = session("orchard-pears").copy(project = SessionProject(id = "p1", name = "Orchard", slug = "orchard", role = "pears"))
        val acts = paletteActs(listOf(pears), emptyList(), listOf(ProjectRow(id = "p1", name = "Orchard", slug = "orchard", status = "active")), emptyMap(), emptyList(), verbs, null, null)
        asks.clear(); acts.filter { it.verb == "Rename…" }.forEach { it.run() }
        assertEquals(emptyList(), asks)
        sessionMenu(pears, emptySet(), verbs.sessions).first { it.label == "Rename…" }.onClick()
        assertEquals(emptyList(), asks, "nor in the menu over its conversation, which Ctrl K opens")
    }

    @Test
    fun `a name that is only like the one that was typed gets nothing done to it at once`() {
        val left = all(listOf("builder1", "builder3", "orchard").map(::session)); val at = mutableMapOf<String, List<String>>()
        for (words in listOf("stop builder2", "interrupt builder2", "restart builder2", "compact builder2", "stop orchart", "share builder2")) {
            did.clear()
            val s = PaletteState(left); s.type(words)
            (s.lines.getOrNull(s.at)?.takeIf { it.can }?.item as? PaletteItem.Act)?.run?.invoke()
            if (did.isNotEmpty()) at[words] = did.toList()
        }
        assertEquals(emptyMap(), at)
    }
}
