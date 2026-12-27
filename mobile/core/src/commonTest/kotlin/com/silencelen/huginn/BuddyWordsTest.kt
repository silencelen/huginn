package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddyTreat
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.data.GardenFind
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BuddyWordsTest {
    private val t = 1_800_000_000_000L
    private fun feeling(mood: String, energy: Int? = 64, sign: Int? = null) =
        BuddyWords.state(Buddy(name = "Skaii", stage = "grown", mood = BuddyMood(mood = mood, energy = energy, sign = sign)))

    @Test
    fun `why it made nothing is there for whoever asks, for as long as the line is`() {
        val failed = BuddyTreat(1, "meal", "failed", doneAt = t, error = "it took too long")
        assertEquals("made nothing this time", BuddyWords.treat(failed, t + 1000))
        assertEquals("made nothing this time: it took too long", BuddyWords.treatWithReason(failed, t + 1000))
        assertNull(BuddyWords.treatWithReason(failed.copy(error = null), t + 1000))
        assertNull(BuddyWords.treatWithReason(failed, t + BuddyWords.SAID_FOR_MS))
        assertNull(BuddyWords.treatWithReason(BuddyTreat(1, "meal", "cooking"), t))
    }

    @Test
    fun `an egg hatches over nobody, or over the one who would leave`() {
        assertNull(BuddyWords.leaving(BuddyView(canHatch = true)))
        assertEquals(
            "Skaii moves to the garden for good, and the one in the egg lives here from then on.",
            BuddyWords.leaving(BuddyView(canHatch = true, buddy = Buddy(name = "Skaii"))),
        )
    }

    @Test
    fun `how it feels, then its energy`() {
        assertEquals("calm · 64%", feeling("content"))
        assertEquals("delighted · 64%", feeling("delighted"))
        assertEquals("worn out · 0%", feeling("resting", energy = 0))
        assertEquals("calm", feeling("content", energy = null))
        // A newer server's word is shown as it is; no mood at all leaves its age.
        assertEquals("smitten · 64%", feeling("smitten"))
        assertEquals("grown", BuddyWords.state(Buddy(name = "Skaii", stage = "grown")))
    }

    @Test
    fun `with its helmet on it says what is wrong on the server`() {
        fun worn(weather: String, mood: String = "content", sign: Int? = null, outfit: String? = "helmet") =
            Buddy(name = "Skaii", mood = BuddyMood(mood = mood, energy = 64, weather = weather, outfit = outfit, sign = sign))
        assertEquals("calm · 64% · disk nearly full", BuddyWords.state(worn("fog")))
        assertEquals("tired · 64% · server can't keep up", BuddyWords.state(worn("storm", "tired")))
        assertEquals("calm · 64% · server in trouble", BuddyWords.state(worn("hail")))
        assertEquals("calm · 64%", BuddyWords.state(worn("fog"), why = false))
        assertEquals("calm · 64%", BuddyWords.state(worn("cloudy", outfit = "cloak")))
        assertEquals("2 prompts waiting", BuddyWords.state(worn("fog", "waiting", sign = 2)))
        assertEquals("Skaii, calm, with a helmet on", BuddyWords.picture(BuddyView(buddy = worn("fog"))))
        assertEquals("Skaii, calm", BuddyWords.picture(BuddyView(buddy = worn("clear", outfit = null))))
    }

    private fun away(does: String?, phase: String = "there", mood: String = "content", pose: String = "idle", sign: Int? = null, to: String = "sea") =
        BuddyWords.state(Buddy(name = "Skaii", mood = BuddyMood(pose = pose, mood = mood, energy = 64, sign = sign)), BuddyOuting(seq = 1, to = to, phase = phase, does = does))

    @Test
    fun `on a trip it says where it is, and what it does there`() {
        assertEquals("by the sea, sitting by the fire · 64%", away("fire"))
        assertEquals("in the woods, looking for things · 64%", away("look", to = "woods"))
        assertEquals("in the mountains, out of the storm · 64%", away("inside", to = "mountains"))
        // With something else on its mind that is what there is to say, and that it waits for them before all else.
        assertEquals("by the sea, worried about the tests · 64%", away("fish", mood = "anxious", pose = "huddled"))
        assertEquals("by the sea, asleep · 64%", away("sleep", mood = "sleeping", pose = "asleep"))
        assertEquals("2 prompts waiting", away("fish", mood = "waiting", pose = "waiting", sign = 2))
        // It stands there with its bundle: it is at home still. And once it comes from there it is on its way.
        assertEquals("calm · 64%", away(null, phase = "packed"))
        assertEquals("on its way home · 64%", away("fire", phase = "back"))
        assertEquals("by the sea, asleep · 64%", away("sleep", phase = "back", mood = "sleeping", pose = "asleep"))
        // What this client has no word for.
        assertEquals("on a trip, calm · 64%", away("knits", to = "moon"))
    }

    @Test
    fun `what there is to be seen of its trip is said before they go to the garden`() {
        val view = BuddyView(buddy = Buddy(name = "Skaii"), outing = BuddyOuting(1, "mountains", "packed"))
        assertEquals("It is about to go to the mountains", BuddyWords.waits(view.copy(waits = "leaving")))
        assertEquals("It comes home from the mountains", BuddyWords.waits(view.copy(waits = "coming")))
        assertEquals("It wants to tell you about its trip", BuddyWords.waits(view.copy(waits = "story", outing = null)))
        assertNull(BuddyWords.waits(view.copy(waits = "something newer")))
    }

    @Test
    fun `whoever comes to its garden reads where it is and why`() {
        val on = GardenOuting(seq = 1, to = "sea", shelter = "hut", phase = GardenOuting.THERE, why = "I want to hear the waves.", day = 2, does = "fire")
        assertEquals("Skaii is by the sea. “I want to hear the waves.”", GardenWords.outing("Skaii", on))
        assertEquals("Skaii goes to the sea. “I want to hear the waves.”", GardenWords.outing("Skaii", on.copy(phase = GardenOuting.PACKED, now = true)))
        assertEquals("Skaii sleeps in its hut by the sea.", GardenWords.outing("Skaii", on.copy(does = GardenOuting.SLEEPS, inside = true)))
        assertEquals("Skaii waits in its hut until the storm is over.", GardenWords.outing("Skaii", on.copy(inside = true)))
        assertEquals("It comes home from the sea.", GardenWords.outing("", on.copy(phase = GardenOuting.BACK, now = true, does = null)))
        val shell = GardenFind(n = 4, find = "shell", name = "a shell", to = "sea", by = "Skaii")
        assertEquals("A shell" to "Skaii found it by the sea, Tuesday 22 December", GardenWords.find(shell) to GardenWords.found(shell, "Tuesday 22 December"))
        assertEquals("It was found by the sea", GardenWords.found(shell.copy(by = null), ""))
        assertEquals("Hut by the sea" to "Tent in the woods", GardenWords.house("hut") to GardenWords.house("tent"))
    }

    @Test
    fun `it says what it worries about`() = assertEquals("worried about the tests · 64%", feeling("anxious"))

    @Test
    fun `waiting says how many`() {
        assertEquals("1 prompt waiting", feeling("waiting", sign = 1))
        assertEquals("3 prompts waiting", feeling("waiting", sign = 3))
        assertEquals("waiting for you · 64%", feeling("waiting"))
    }

    @Test
    fun `what it said is shown while it is fresh`() {
        val view = BuddyView(lines = listOf(BuddyLine(1, t - 60_000, "Old."), BuddyLine(2, t, "New.")))
        assertEquals("New.", BuddyWords.said(view, t + 1000)?.text)
        assertEquals("New.", BuddyWords.said(view, t - 30_000)?.text)   // this clock is behind the server's
        assertNull(BuddyWords.said(view, t + BuddyWords.SAID_FOR_MS))
        assertNull(BuddyWords.said(BuddyView(), t))
        assertNull(BuddyWords.said(BuddyView(lines = listOf(BuddyLine(3, t, "  "))), t))
    }

    @Test
    fun `a treat is told while it is made and for a while after`() {
        val work = BuddyWork("w1", "poem", "Rain on tin", "library")
        assertEquals("making something…", BuddyWords.treat(BuddyTreat(1, "feast", "cooking", t), t + 5))
        val done = BuddyTreat(1, "feast", "done", t, doneAt = t + 9000, work = work)
        assertEquals("made a poem: Rain on tin", BuddyWords.treat(done, t + 10_000))
        assertNull(BuddyWords.treat(done, t + 9000 + BuddyWords.MADE_FOR_MS))
        assertEquals("made nothing this time", BuddyWords.treat(BuddyTreat(1, "meal", "failed", t, doneAt = t, error = "timeout"), t + 5))
        assertNull(BuddyWords.treat(BuddyTreat(1, "snack", "failed", t, doneAt = t, error = "timeout", own = true), t + 5), "nobody waits for what it makes by itself")
        assertNull(BuddyWords.treat(null, t))
        assertNull(BuddyWords.treat(BuddyTreat(1, "meal", "burnt", t), t))
    }

    @Test
    fun `the picture has words for a screen reader`() {
        assertEquals("An egg", BuddyWords.picture(BuddyView()))
        assertEquals("Skaii, calm", BuddyWords.picture(BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(mood = "content")))))
        assertEquals("Skaii", BuddyWords.picture(BuddyView(buddy = Buddy(name = "Skaii"))))
    }
}
