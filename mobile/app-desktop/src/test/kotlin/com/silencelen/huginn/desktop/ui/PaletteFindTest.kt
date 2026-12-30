package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.data.Round
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.ui.common.ChatVerbs
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.desktop.ui.common.TerminalVerb
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.SettingsProbe
import com.silencelen.huginn.settings.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What Ctrl+K finds for what is typed, in which order, and which line Enter takes. */
class PaletteFindTest {
    private val did = mutableListOf<String>()
    private val verbs = RowVerbs(
        ChatVerbs({}, { did += "rename ${it.id}" }, { did += "stop $it" }, {}, { did += "delete $it" }),
        SessionVerbs(
            open = {}, rename = { did += "rename ${it.name}" }, interrupt = { did += "interrupt $it" }, copyName = { did += "copy $it" }, compact = {},
            softEnd = { did += "wrap up $it" }, archive = { did += "archive $it" }, kill = { did += "kill $it" },
            openTerminal = TerminalVerb("Open in terminal") { did += "terminal $it" }, restart = { did += "restart ${it.name}" },
        ),
    )
    private fun session(name: String, state: String? = "running", title: String? = null) = Session(name = name, state = state, title = title)
    private fun chat(id: String, title: String) = Chat(id = id, title = title, mode = "ask")

    private fun all(sessions: List<Session>, chats: List<Chat> = emptyList(), rounds: List<Round> = emptyList(), projects: List<ProjectRow> = emptyList()): List<PaletteItem> = paletteItems(
        chats, sessions, settings = SettingsCatalog.visibleCategories(SettingsProbe(headroom = true), Surface.DESKTOP), projects = projects,
        offered = View.entries, rounds = rounds,
        acts = paletteActs(sessions, chats, projects, emptyMap(), rounds, verbs, null, RoundVerbs({ did += "run ${it.id}" }, { r, on -> did += "${r.id} $on" })),
    )

    private val few = all(listOf("meadow", "orchard", "trend-lines").map(::session), listOf(chat("c1", "Seeds for the spring")), listOf(Round("r1", "Nightly check"), Round("r2", "Weekly review", enabled = false)))
    private fun find(q: String, items: List<PaletteItem> = few, open: String? = "session:orchard") = filterPalette(items, q, open).map { it.label }
    private fun ends(item: PaletteItem?) = item is PaletteItem.Act && item.ends

    @Test
    fun `every page and what can be begun is found by the words people use`() {
        val wants = mapOf(
            "rounds" to "Rounds", "schedule" to "Rounds", "devices" to "Devices", "computers" to "Devices", "chats" to "Chats", "sessions" to "Sessions", "notes" to "Pages",
            "garden" to "Garden", "projects" to "Projects", "status" to "Status", "shortcuts" to "Keyboard and pointer", "new session" to "New session", "new ses" to "New session",
            "session new" to "New session", "new ask" to "New Ask chat", "new act" to "New Act chat", "settings" to "Settings", "nwe session" to "New session", "devcies" to "Devices",
        )
        assertEquals(wants, wants.mapValues { (q, _) -> find(q).firstOrNull() })
        for (c in SettingsCatalog.visibleCategories(SettingsProbe(headroom = true), Surface.DESKTOP)) assertEquals("Settings · ${c.title}", find(c.title).first())
        assertTrue("Settings · Usage & headroom" in find("ladder"), "a row in a drawer is found by its own name")
    }

    @Test
    fun `a small word in what a command is called is no word for it`() {
        val names = all(listOf("orca", "theatre", "another").map(::session))
        assertEquals("orca", find("or", names, null).first(), "and not Hide or show the list")
        assertEquals("theatre", find("the", names, null).first())
        assertEquals("another", find("an", names, null).first())
        assertEquals("Hide or show the list", find("hide or show the list", names, null).first())
        assertEquals("Hide or show the list", find("hide the list", names, null).first())
    }

    @Test
    fun `a verb and a name are found in either order, begun, and with a slip`() {
        for (q in listOf("rename orchard", "orchard rename", "ren orch", "orchard renmae", "raname orchard", "  Rename   ORCHARD ")) assertEquals("Rename… · orchard", find(q).first(), q)
        assertEquals("Archive… · meadow", find("archive meadow").first())
        assertEquals("Interrupt (Esc) · meadow", find("stop meadow").first())
        assertEquals("Open in terminal · meadow", find("open in terminal meadow").first())
        assertEquals("Copy session name · meadow", find("copy name meadow").first())
        assertEquals("Wrap up · meadow", find("end meadow").first())
        assertTrue("Kill session · meadow" in find("end meadow"))
        assertEquals("Rename… · Seeds for the spring", find("rename seeds").first())
        assertEquals("Run now · Nightly check", find("run nightly").first())
        assertEquals("Pause · Nightly check", find("pause nightly").first())
        assertEquals("Resume · Weekly review", find("resume weekly").first())
        assertEquals("Nightly check", find("nightly check").first())
    }

    @Test
    fun `the verb alone is about what is open first, and then about the others in their order`() {
        assertEquals(listOf("Rename… · orchard", "Rename… · meadow", "Rename… · trend-lines", "Rename… · Seeds for the spring"), find("rename").filter { it.startsWith("Rename") })
        assertEquals("Rename… · Seeds for the spring", find("rename", open = "chat:c1").first())
        assertEquals("Archive… · orchard", find("archive").first())
    }

    @Test
    fun `what ends something is first for its own verb only`() {
        val names = listOf("orchard", "trend-lines", "friend", "sender", "archives-old", "killer whale", "end", "archive", "delete", "new session")
        val items = all(names.map(::session), names.mapIndexed { n, it -> chat("c$n", it) })
        val own = setOf("archive", "kill", "end", "wrap", "finish", "delete", "remove")
        val letters = (own + listOf("session", "sessions", "up", "ask", "sess", "x", "and", "lend", "send", "archvie", "kll", "dleete", "removed", "an", "orchard", "terminal")).flatMap { w -> (1..w.length).map(w::take) }.toSet()
        for (open in listOf(null, "session:orchard", "session:end", "chat:c3")) for (q in letters + letters.map { "$it orchard" } + letters.map { "orchard $it" } + letters.map { "$it session" }) {
            val first = filterPalette(items, q, open).firstOrNull()
            if (ends(first)) assertTrue(q.split(' ').any { it in (first as PaletteItem.Act).own && it in own }, "\"$q\" with $open open begins with ${first?.label}")
        }
        // Called exactly that: it is opened, whatever else the word does.
        for (n in listOf("end", "archive", "delete")) assertEquals(n, filterPalette(items, n, "session:orchard").first().label)
        assertTrue(filterPalette(items, "new session").first() is PaletteItem.Verb)
        // A slip in it finds it, under what it is about.
        find("archvie").let { assertEquals("Archive… · orchard", it[1], "$it") }
        assertEquals(listOf("orchard", "Kill session · orchard"), filterPalette(few, "kil", "session:orchard").map { it.label }.take(2))
    }

    @Test
    fun `three hundred sessions, and names of every kind`() {
        val odd = listOf("שיחה על החממה", "a b  c", "50% (new)", "n".repeat(200), "ünïcode", "🌱 seeds", "…", "")
        val items = all((1..300).map { session("work-$it", title = "Job $it") }, (1..300).map { chat("c$it", "Chat $it") } + odd.mapIndexed { n, it -> chat("odd$n", it) })
        for (o in odd.filter { it.isNotBlank() && it != "…" }) {
            assertTrue(filterPalette(items, o).any { it is PaletteItem.OpenChat && it.label == o.ifBlank { it.label } }, "not found: ${o.take(12)}")
            assertTrue(filterPalette(items, "rename $o").first().let { it is PaletteItem.Act && it.verb == "Rename…" && it.name == o }, "rename ${o.take(12)}: ${filterPalette(items, "rename $o").take(2).map { it.label.take(40) }}")
        }
        assertEquals("work-217", filterPalette(items, "work-217").first().let { (it as PaletteItem.OpenSession).name })
        filterPalette(items, "warm up")
        val at = System.nanoTime()
        for (q in listOf("r", "re", "ren", "rename", "rename w", "rename work-2", "archvie job", "zzzzzz")) { filterPalette(items, q); closestInPalette(items, q) }
        assertTrue((System.nanoTime() - at) / 1_000_000 < 4_000, "eight letters took ${(System.nanoTime() - at) / 1_000_000} ms")
    }

    @Test
    fun `what cannot be done now says why and does nothing`() {
        val items = all(listOf(session("orchard", state = "attention")))
        val row = filterPalette(items, "archive orchard").first() as PaletteItem.Act
        assertTrue("answer" in row.detail.lowercase(), row.detail)
        val s = PaletteState(items); s.type("archive orchard")
        assertFalse(s.lines.first().can)
        row.run(); assertEquals(emptyList(), did)
    }

    @Test
    fun `news between two letters moves no line, and one that has gone says so`() {
        fun now(vararg of: String) = all(of.map(::session))
        val s = PaletteState(now("orchard", "orchid", "meadow")); s.type("orch"); s.step(1)
        val under = s.lines[s.at].key
        repeat(20) { n ->
            // Another order each time, new ones before it, and one that ends.
            s.news(now(*(listOf("orch-new-$n") + listOf("meadow", "orchid", "orchard").shuffled()).toTypedArray()), "session:meadow")
            assertEquals(under, s.lines[s.at].key)
            assertEquals(listOf("session:orchid", "session:orchard"), s.lines.take(2).map { it.key })
        }
        s.news(now("orchard"), null)
        assertEquals(under, s.lines[s.at].key)
        assertEquals(s.lines[s.at].gone, under == "session:orchid")
        s.type("orchi")
        assertTrue(s.lines.none { it.key == "session:orchid" }, "with the next letter it is gone")
        // Nothing there yet: what comes then comes.
        val t = PaletteState(emptyList()); t.news(now("orchard"), null)
        assertTrue(t.lines.isNotEmpty() && t.at == 0)
    }

    @Test
    fun `nothing found offers what comes closest, and takes none of it by itself`() {
        val s = PaletteState(few, "session:orchard"); s.type("orxhrad")
        assertTrue(s.closest)
        assertEquals("orchard", s.lines.first().item.label)
        assertEquals(-1, s.at)
        assertTrue(s.lines.none { it.item is PaletteItem.Act })
        s.step(1); assertEquals(0, s.at)
        s.type("qqqqqqqqqqqq"); assertTrue(s.lines.isEmpty()); s.step(1); s.step(-1); s.page(8); s.page(-8)
        assertNull(s.lines.getOrNull(s.at))
        s.type(""); assertFalse(s.closest); assertEquals(0, s.at)
    }

    @Test
    fun `each verb is the menu's own, and a member of a project has the member's`() {
        filterPalette(few, "rename orchard").first().let { (it as PaletteItem.Act).run() }
        filterPalette(few, "archive orchard").first().let { (it as PaletteItem.Act).run() }
        assertEquals(listOf("rename orchard", "archive [orchard]"), did)
        val twins = listOf(session("orchard"), session("orchard"))
        assertEquals(twins.size, PaletteState(all(twins)).also { it.type("orchard") }.lines.map { it.key }.distinct().size, "two of one name are two lines")
        val bare = paletteActs(listOf(session("site-lead")), emptyList(), listOf(ProjectRow(id = "p1", name = "Site")), mapOf("p1" to listOf(ProjectLive(role = "lead", name = "site-lead", present = true))), emptyList(), verbs, null, null)
        assertTrue(bare.any { it.verb == "Kill session" })
    }

    @Test
    fun `the keys beside a command are the ones it answers to`() {
        for (s in Shortcut.entries) keysOf(s)?.let { keys ->
            val parts = keys.split(' ')
            val name = when (val k = parts.last()) { "," -> "COMMA"; else -> k }
            assertEquals(s, match("Ctrl" in parts, "Shift" in parts, false, name), keys)
        }
    }

    @Test
    fun `of what comes as close as another the thing itself stands before what is done with it`() {
        val items = paletteItems(emptyList(), listOf(Session(name = "orchard", state = "idle")), terminal = TerminalTarget("orchard", "orchard", "Open in terminal"))
        assertEquals("orchard", closestInPalette(items, "orxhrad").first().label)
    }
}
