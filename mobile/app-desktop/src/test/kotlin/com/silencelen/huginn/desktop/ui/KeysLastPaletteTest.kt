package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.data.Chat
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
import kotlin.test.assertTrue

/** Ctrl K and names made of the words that commands do not count, or of other people's letters. */
class KeysLastPaletteTest {
    private val verbs = RowVerbs(
        ChatVerbs({}, {}, {}, {}, {}),
        SessionVerbs(open = {}, rename = {}, interrupt = {}, copyName = {}, compact = {}, softEnd = {}, archive = {}, kill = {}, openTerminal = TerminalVerb("Open in terminal") {}, restart = {}),
    )
    private fun all(sessions: List<String>, chats: List<String>): List<PaletteItem> {
        val s = sessions.map { Session(name = it, state = "running") }; val c = chats.mapIndexed { n, it -> Chat(id = "c$n", title = it, mode = "ask") }
        return paletteItems(
            c, s, settings = SettingsCatalog.visibleCategories(SettingsProbe(headroom = true), Surface.DESKTOP), projects = emptyList(), offered = View.entries, rounds = emptyList(),
            acts = paletteActs(s, c, emptyList(), emptyMap(), emptyList(), verbs, null, RoundVerbs({}, { _, _ -> })),
        )
    }
    private val sessions = listOf("on", "the", "or", "with_care", "for", "a", "by-the-way", "in-out", "and")
    private val chats = listOf("to do", "of mice", "from the top", "at the sea", "für den Garten", "сад и огород", "庭のりんご", "İstanbul", "naïve café", "Ölfarbe", "¿y ahora?", "on the way to the garden", "the list")
    private val items = all(sessions, chats)

    @Test
    fun `whatever something is called, that is what comes first for its name`() {
        val wrong = (sessions + chats).mapNotNull { n -> filterPalette(items, n, null).firstOrNull()?.label.let { got -> "[$n] gives [$got]".takeIf { got != n && got?.lowercase() != n.lowercase() } } }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `and for its name in other letters, large ones`() {
        val wrong = (sessions + chats).filter { it != "İstanbul" }.mapNotNull { n -> filterPalette(items, n.uppercase(), null).firstOrNull()?.label.let { got -> "[${n.uppercase()}] gives [$got]".takeIf { got?.lowercase() != n.lowercase() } } }
        assertEquals(emptyList(), wrong)
    }

    /** Every command and every page of the settings, by all that is written there, and nothing that is called otherwise stands above it. */
    @Test
    fun `every command by its own whole name`() {
        val names = items.filter { it is PaletteItem.Verb || it is PaletteItem.OpenSettings }.map { it.label }
        assertTrue(names.size > 15, "$names")
        assertEquals(emptyList(), names.mapNotNull { n -> filterPalette(items, n, null).firstOrNull()?.label.let { "[$n] gives [$it]".takeIf { _ -> it != n } } })
    }

    @Test
    fun `every command by its words without the small ones, and by the beginnings of them`() {
        val small = setOf("a", "and", "at", "by", "for", "from", "in", "of", "on", "or", "the", "to", "with")
        val plain = all(listOf("orchard", "meadow"), listOf("Seeds for the spring"))
        val names = plain.filter { it is PaletteItem.Verb || it is PaletteItem.OpenSettings }.map { it.label }
        val wrong = names.mapNotNull { n -> words(n).filter { it !in small }.joinToString(" ").let { q -> filterPalette(plain, q, null).firstOrNull()?.label.let { "[$q] gives [$it]".takeIf { _ -> it != n } } } }
        assertEquals(emptyList(), wrong)
    }
}
