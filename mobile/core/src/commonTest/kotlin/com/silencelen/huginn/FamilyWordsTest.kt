package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenRockets
import com.silencelen.huginn.data.GardenTelling
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenWords
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is said of the evenings and the Sundays of the family, and of what the buddy lights when something large is done. */
class FamilyWordsTest {
    @Test
    fun `what waits in the garden is said`() {
        assertEquals("It has rockets for you in the garden", BuddyWords.waits(BuddyView(waits = "rockets")))
        assertEquals("An old one wants to tell you something", BuddyWords.waits(BuddyView(waits = "telling")))
        assertNull(BuddyWords.waits(BuddyView(waits = "a parade")))
    }

    private fun says(pose: String, mood: String = "glad", does: String = "plays") = BuddyWords.state(Buddy(name = "Skaii", stage = "grown", mood = BuddyMood(pose = pose, mood = mood, energy = 64)), busy = BuddyBusy(does, right = true))

    @Test
    fun `it says where it plays music`() {
        assertEquals("by the music hall, playing music · 64%", says("humming"))
        assertEquals("by the music hall, playing music · 64%", says("idle"))
        assertEquals("by the music hall, delighted · 64%", says("happy", mood = "delighted"), "with something else on its mind that is what there is to say")
        assertEquals("by the music hall", BuddyWords.place(BuddyBusy("plays")))
        assertEquals("Skaii, by the music hall, playing music", BuddyWords.picture(BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "humming", mood = "glad")), busy = BuddyBusy("plays"))))
        // Whoever hums as it digs is glad about that, as it was.
        assertEquals("at its vegetable patch, glad · 64%", says("humming", does = "digs"))
    }

    @Test
    fun `it says of which day an old one tells and who that is`() {
        val telling = GardenTelling(day = "2026-12-25", by = 7, of = "2026-10-14", name = "Tavupath")
        assertEquals("Tavupath tells of Wednesday 14 October", GardenWords.tells(telling, "Wednesday 14 October"))
        assertEquals("An old one tells of Wednesday 14 October", GardenWords.tells(telling.copy(name = null), "Wednesday 14 October"))
        assertEquals("An old one tells of Wednesday 14 October", GardenWords.tells(telling.copy(name = " "), "Wednesday 14 October"))
        assertEquals("Tavupath tells of an old day", GardenWords.tells(telling, ""))
    }

    @Test
    fun `it says what the rockets are for`() {
        assertEquals("A project is finished.", GardenWords.why(GardenRockets(why = "project")))
        assertEquals("That was a very long day.", GardenWords.why(GardenRockets(why = "day")))
        // A newer server may have rockets for something else.
        assertEquals("Something large is done.", GardenWords.why(GardenRockets(why = "a parade")))
    }

    @Test
    fun `a day has the projects that were finished on it`() {
        fun day(projects: Double, more: GardenDay.() -> GardenDay = { this }) = GardenWords.happened(GardenDay(day = "2026-12-24", kind = "busy", projects = projects).more())
        assertEquals("A project was finished.", day(1.0))
        assertEquals("2 projects were finished.", day(2.0))
        assertFalse("project" in day(0.0))
        assertTrue(day(1.0) { copy(works = 1.0, turns = 3.0) }.startsWith("A project was finished. Something new was made."), "that is the largest of them")
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
        assertEquals(2.0, json.decodeFromString<GardenDay>("""{"day":"2026-12-24","projects":2}""").projects)
        assertEquals(0.0, json.decodeFromString<GardenDay>("""{"day":"2026-12-24"}""").projects, "an older server has no word of them")
    }
}
