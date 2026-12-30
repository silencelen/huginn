package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.data.ArchivedSession
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionRuntime
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.ui.common.ChatVerbs
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.desktop.ui.common.TerminalVerb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What Enter takes in Ctrl K while nobody has chosen a line. */
class PaletteEnterTest {
    private val verbs = RowVerbs(
        ChatVerbs({}, {}, {}, {}, {}),
        SessionVerbs(open = {}, rename = {}, interrupt = {}, copyName = {}, compact = {}, softEnd = {}, archive = {}, kill = {}, openTerminal = TerminalVerb("Open in terminal") {}, restart = {}, shareScreen = {}),
    )
    private fun session(name: String, since: Long = 1) = Session(name = name, state = "running", createdAt = since, runtime = SessionRuntime())
    private fun items(vararg names: String, chats: List<Chat> = emptyList(), since: Long = 1): List<PaletteItem> {
        val sessions = names.map { session(it, since) }
        return paletteItems(chats, sessions, offered = View.entries, acts = paletteActs(sessions, chats, emptyList(), emptyMap(), emptyList(), verbs, null, null))
    }
    private fun lit(items: List<PaletteItem>, words: String, open: String? = null) = PaletteState(items, open).let { it.type(words); it.lines.getOrNull(it.at)?.item?.label }

    @Test
    fun `a verb that acts at once is taken for the whole name, and for no part of it and no other sign`() {
        val all = items("orchard", "orchard-pears", "pears-2", "pears_2")
        assertEquals("Interrupt (Esc) · orchard", lit(all, "stop orchard"))
        assertEquals("Interrupt (Esc) · orchard", lit(all, "orchard stop"))
        assertEquals("Interrupt (Esc) · orchard", lit(all, "STOP Orchard "))
        assertEquals("Interrupt (Esc) · orchard-pears", lit(all, "interrupt orchard-pears"))
        assertEquals("Interrupt (Esc) · pears_2", lit(all, "stop pears_2"))
        assertEquals("Share screen · orchard", lit(all, "share screen orchard"))
        assertEquals("Compact context · orchard", lit(all, "compact context orchard"))
        // A session "pears" was there a moment ago, and so was "orchard pears".
        for (words in listOf("stop pears", "stop orch", "stop orchard pears", "stop pears 2", "stop orchart", "stopp orchard", "screen orchard", "stop orchard now")) {
            assertTrue(lit(all, words)?.startsWith("Interrupt") != true && lit(all, words)?.startsWith("Share") != true, "$words: ${lit(all, words)}")
        }
    }

    @Test
    fun `a name with the verb's own word in it is a name`() {
        val all = items("stop-gap", "end", "restart", "meadow")
        assertEquals("stop-gap", lit(all, "stop-gap")); assertEquals("stop-gap", lit(all, "stop gap"))
        // The session itself has both words. The verb is there, too, and has to be chosen.
        assertEquals("stop-gap", lit(all, "stop stop-gap"))
        assertTrue(PaletteState(all).let { it.type("stop stop-gap"); it.lines.any { l -> l.item.label == "Interrupt (Esc) · stop-gap" } })
        assertEquals("meadow", lit(items("orchard", "meadow"), "mea")); assertTrue(PaletteState(items("orchard", "meadow")).let { it.type("orch"); it.lines.none { l -> l.item is PaletteItem.Act } })
        assertEquals("end", lit(all, "end")); assertEquals("restart", lit(all, "restart"))
        assertEquals("Kill session · end", lit(all, "kill end"))
        assertEquals("restart", lit(all, "restart", open = "session:meadow"))
    }

    @Test
    fun `two of the same name are told apart by whoever chooses`() {
        val chats = listOf(Chat(id = "c1", title = "Seeds", running = true), Chat(id = "c2", title = "Seeds", running = true), Chat(id = "c3", title = "meadow", running = true))
        val all = items("meadow", "orchard", chats = chats)
        assertNull(lit(all, "stop seeds")); assertNull(lit(all, "stop meadow"))
        assertEquals("Stop this run · Seeds", lit(all, "stop seeds", open = "chat:c2"))
        assertEquals("Stop this run · Seeds", lit(all, "stop", open = "chat:c2"))
        val s = PaletteState(all, "chat:c2"); s.type("stop"); assertEquals("chat:c2", (s.lines[s.at].item as PaletteItem.Act).subject)
    }

    @Test
    fun `what is open is meant by the verb alone, and by nothing else that was typed`() {
        val all = items("builder1", "orchard")
        assertEquals("Interrupt (Esc) · builder1", lit(all, "stop", open = "session:builder1"))
        assertEquals("Share screen · builder1", lit(all, "share screen", open = "session:builder1"))
        assertNull(lit(all, "stop builder2", open = "session:builder1")); assertNull(lit(all, "stop bui", open = "session:builder1"))
        // What asks first may be lit: it says whose it is once more.
        assertEquals("Kill session · orchard", lit(all, "kill orchard")); assertEquals("Kill session · orchard", lit(all, "kill orch"))
    }

    @Test
    fun `names of signs alone, in other scripts, and none at all`() {
        val all = items("--", "\u05D0\u05D1\u05D2", "\uC815\uC6D0", "orchard")
        assertNull(lit(all, "stop --").takeIf { it?.startsWith("Interrupt") == true })
        assertEquals("Interrupt (Esc) · \u05D0\u05D1\u05D2", lit(all, "stop \u05D0\u05D1\u05D2"))
        assertEquals("Interrupt (Esc) · \uC815\uC6D0", lit(all, "\uC815\uC6D0 stop"))
        for (words in listOf("   ", "\u2068", "·", "stop · orchard")) lit(all, words)
        assertTrue(meantByEnter(all.first(), "", null, all))
    }

    @Test
    fun `a session that began since is another line, and the one before says that it has gone`() {
        val s = PaletteState(items("orchard")); s.type("stop orchard")
        val was = s.lines[s.at].key
        s.news(items("orchard", since = 2), null)
        assertEquals(was, s.lines[s.at].key); assertTrue(s.lines[s.at].gone && !s.lines[s.at].can)
        assertEquals(listOf("Interrupt (Esc) · orchard"), s.lines.filter { !it.gone && it.item is PaletteItem.Act }.map { it.item.label }.take(1), "and the new one stands below it")
    }

    @Test
    fun `the field says what can be done here, and nothing else`() {
        fun hint(vararg names: String) = paletteHint(items(*names).filterIsInstance<PaletteItem.Act>())
        assertEquals("Find anything, or say what to do: rename, archive, new session", hint("orchard"))
        assertEquals("Find anything, or say what to do: new session", hint())
    }

    @Test
    fun `an archived session is found by its name and by its title, below one that runs`() {
        val rows = listOf(ArchivedSession(id = "a1", tmuxName = "orchard", title = "Pears by the wall"), ArchivedSession(id = "a2", tmuxName = "barn"), ArchivedSession(id = "a3"))
        val all = paletteItems(emptyList(), listOf(session("orchard")), offered = View.entries, archives = rows)
        fun first(words: String) = PaletteState(all).let { it.type(words); it.lines.first().item }
        assertEquals("a2", (first("barn") as PaletteItem.OpenArchive).id)
        assertEquals("a1", (first("pears") as PaletteItem.OpenArchive).id)
        assertTrue(first("orchard") is PaletteItem.OpenSession)
        assertTrue(PaletteState(all).let { it.type("orchard"); it.lines.any { l -> (l.item as? PaletteItem.OpenArchive)?.id == "a1" } })
        assertTrue(PaletteState(all).let { it.type("archived"); it.lines.count { l -> l.item is PaletteItem.OpenArchive } } == 3)
    }
}
