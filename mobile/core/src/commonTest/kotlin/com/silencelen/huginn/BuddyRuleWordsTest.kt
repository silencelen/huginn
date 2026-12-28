package com.silencelen.huginn

import com.silencelen.huginn.settings.SettingScope
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.SettingsProbe
import com.silencelen.huginn.settings.SettingsSearch
import com.silencelen.huginn.settings.Surface
import com.silencelen.huginn.ui.BuddyNow
import com.silencelen.huginn.ui.BuddyRuleWords
import com.silencelen.huginn.ui.BuddyTownWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the sheet of how the buddy lives with somebody says, and where the settings have that. */
class BuddyRuleWordsTest {
    private val there = SettingsProbe(buddy = true)
    private val both = listOf(true, false)

    /** Every row of the sheet by its id in the catalog, with what it is called there. */
    private val names = mapOf(
        Surface.DESKTOP to listOf(
            "buddy.shown" to BuddyRuleWords.IN_WINDOW, "buddy.walks" to BuddyRuleWords.WALKS, "buddy.desk" to BuddyRuleWords.DESK,
            "buddy.tells" to BuddyRuleWords.TELLS, "buddy.words" to BuddyRuleWords.TALKS, "buddy.sounds" to BuddyRuleWords.SOUNDS, "buddy.town" to BuddyTownWords.TITLE,
        ),
        Surface.PHONE to listOf(
            "buddy.shown" to BuddyRuleWords.IN_APP, "buddy.looks-out" to BuddyRuleWords.LOOKS_OUT, "buddy.calls" to BuddyRuleWords.CALLS, "buddy.sounds" to BuddyRuleWords.SOUNDS, "buddy.town" to BuddyTownWords.TITLE,
        ),
    )

    @Test
    fun `the settings have each of its rows, and find it by the words on the sheet and by its own`() {
        for ((surface, rows) in names) {
            assertEquals(rows.map { it.first }, SettingsCatalog.itemsOf("buddy", there, surface).map { it.id }, "$surface")
            for ((id, name) in rows) for (words in listOf(name, name.lowercase(), SettingsCatalog.item(id)!!.title)) {
                assertTrue(SettingsSearch.hits(words, there, surface).any { it.item.id == id }, "$surface: \"$words\" does not find $id")
            }
            assertEquals("buddy.shown", SettingsSearch.hits(BuddyRuleWords.TITLE, there, surface).first().item.id)
        }
    }

    @Test
    fun `where there is no buddy there is no page of it, and nothing about it is found`() {
        for (surface in names.keys) {
            assertEquals(emptyList(), SettingsCatalog.itemsOf("buddy", SettingsProbe(buddy = false), surface))
            assertEquals(emptyList(), SettingsSearch.hits("buddy", SettingsProbe(buddy = false), surface))
            assertEquals(names.getValue(surface).map { it.first } - "buddy.town", SettingsCatalog.itemsOf("buddy", SettingsProbe(buddy = true, buddyTown = false), surface).map { it.id })
        }
    }

    @Test
    fun `everything of it is this device's own but the town`() {
        for (item in SettingsCatalog.category("buddy")!!.items) assertEquals(if (item.id == "buddy.town") SettingScope.SERVER else SettingScope.DEVICE, item.scope, item.id)
        assertEquals(listOf("On this computer", "On this phone"), listOf(Surface.DESKTOP, Surface.PHONE).map { BuddyRuleWords.over(SettingScope.DEVICE, it) })
        assertEquals(setOf("The same on all your devices"), names.keys.map { BuddyRuleWords.over(SettingScope.SERVER, it) }.toSet())
    }

    @Test
    fun `what older versions called them leads to them`() {
        val old = mapOf(
            "appearance.buddy" to "buddy.shown", "appearance.buddy-town" to "buddy.town", "appearance.buddy-walks" to "buddy.walks", "appearance.buddy-desk" to "buddy.desk",
            "appearance.buddy-talks" to "buddy.words", "appearance.buddy-looks-out" to "buddy.looks-out", "appearance.buddy-calls" to "buddy.calls", "appearance.buddy-sounds" to "buddy.sounds",
        )
        for ((was, id) in old) assertEquals(id, SettingsCatalog.item(was)?.id, was)
        assertTrue(SettingsCatalog.category("appearance")!!.items.none { "uddy" in it.title })
    }

    @Test
    fun `whoever looks for one by the name it had finds it`() {
        val old = mapOf(
            "Buddy" to "buddy.shown", "Buddy's town" to "buddy.town", "Buddy goes for walks" to "buddy.walks", "Buddy on the desktop" to "buddy.desk", "Buddy's words" to "buddy.words",
            "Buddy in conversations" to "buddy.looks-out", "Buddy's notifications" to "buddy.calls", "Buddy's sounds" to "buddy.sounds",
        )
        for (surface in names.keys) {
            val here = names.getValue(surface).map { it.first }
            for ((words, id) in old) if (id in here) assertTrue(SettingsSearch.hits(words, there, surface).any { it.item.id == id }, "$surface: \"$words\" does not find $id")
        }
    }

    /** All that a line can say, by what it is of. */
    private val lines: Map<String, List<String>> = mapOf(
        "window" to both.map(BuddyRuleWords::inWindow), "app" to both.map(BuddyRuleWords::inApp), "walks" to both.map(BuddyRuleWords::walks), "looks out" to both.map(BuddyRuleWords::looksOut),
        "tells" to both.map(BuddyRuleWords::tells), "talks" to both.map(BuddyRuleWords::talks), "calls" to both.map(BuddyRuleWords::calls),
        "sounds" to both.map { BuddyRuleWords.sounds(it, phone = false) }, "sounds of a phone" to both.map { BuddyRuleWords.sounds(it, phone = true) },
        "why not" to listOfNotNull(
            BuddyRuleWords.HIDDEN, BuddyRuleWords.EGG, BuddyRuleWords.whyNoWalks(BuddyNow(still = true)), BuddyRuleWords.whyNoLooks(BuddyNow(still = true)), BuddyRuleWords.whyNoCalls(BuddyNow(notified = false)),
            BuddyRuleWords.whyTellsNot(BuddyNow(), desk = false, can = true), BuddyRuleWords.whyTellsNot(BuddyNow(notified = false), desk = true, can = true), BuddyRuleWords.whyTellsNot(BuddyNow(), desk = true, can = false),
        ).also { assertEquals(8, it.size) },
        "town" to listOf(BuddyTownWords.WITH, BuddyTownWords.WITHOUT),
    )

    @Test
    fun `each is one short line, and says something else once it is changed`() {
        for ((of, says) in lines) {
            assertEquals(says.size, says.toSet().size, of)
            for (line in says) assertTrue(line.length <= 66 && line.endsWith("."), "$of, ${line.length}: $line")
        }
    }

    @Test
    fun `a row that is not so for now says why, and first what has to go first`() {
        val rows = mapOf<String, (BuddyNow) -> String?>(
            "walks" to BuddyRuleWords::whyNoWalks, "looks out" to BuddyRuleWords::whyNoLooks, "desk" to BuddyRuleWords::whyNoDesk, "tells" to { BuddyRuleWords.whyTellsNot(it, desk = true, can = true) },
            "calls" to BuddyRuleWords::whyNoCalls, "the others" to BuddyRuleWords::whyNot,
        )
        for ((row, why) in rows) {
            assertEquals(null, why(BuddyNow()), row)
            assertEquals(BuddyRuleWords.HIDDEN, why(BuddyNow(shown = false, egg = true, still = true, notified = false)), row)
        }
        // An egg calls when it is to hatch, and is heard.
        for (row in listOf("walks", "looks out", "desk", "tells")) assertEquals(BuddyRuleWords.EGG, rows.getValue(row)(BuddyNow(egg = true, still = true, notified = false)), row)
        for (row in listOf("calls", "the others")) assertEquals(null, rows.getValue(row)(BuddyNow(egg = true, still = true)), row)
        assertEquals("It stays in its place while animations are off." to "It stays on the lists while animations are off.", BuddyNow(still = true).let { BuddyRuleWords.whyNoWalks(it) to BuddyRuleWords.whyNoLooks(it) })
        assertEquals("Notifications are off.", BuddyRuleWords.whyNoCalls(BuddyNow(notified = false)))
    }

    @Test
    fun `it says that it tells you only where it does`() {
        for (notified in both) for (can in both) assertEquals("Only while it comes out on the desktop.", BuddyRuleWords.whyTellsNot(BuddyNow(notified = notified), desk = false, can = can))
        for (can in both) assertEquals("Notifications are off here.", BuddyRuleWords.whyTellsNot(BuddyNow(notified = false), desk = true, can = can))
        assertEquals("It can't here just now. Ordinary notifications tell you.", BuddyRuleWords.whyTellsNot(BuddyNow(), desk = true, can = false))
        // With animations off it comes all the same, and tells them.
        assertEquals(null, BuddyRuleWords.whyTellsNot(BuddyNow(still = true), desk = true, can = true))
    }

    @Test
    fun `in the list of the settings stands how it lives with them now`() {
        fun desk(shown: Boolean = true, walks: Boolean = true, desk: Boolean = false, sounds: Boolean = true) = BuddyRuleWords.inShort(shown, BuddyRuleWords.goes(walks, desk), sounds)
        assertEquals("goes for walks, has sounds", desk())
        assertEquals("goes for walks, no sounds", desk(sounds = false))
        assertEquals("comes out on the desktop, has sounds", desk(desk = true))
        assertEquals("stays in its place, has sounds", desk(walks = false))
        assertEquals("hidden here", desk(shown = false, desk = true))
        assertEquals("looks into conversations, has sounds", BuddyRuleWords.inShort(true, BuddyRuleWords.looks(true), true))
        assertEquals("stays on the lists, no sounds", BuddyRuleWords.inShort(true, BuddyRuleWords.looks(false), false))
    }
}
