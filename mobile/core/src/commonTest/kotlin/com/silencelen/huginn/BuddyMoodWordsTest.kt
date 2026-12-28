package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.ui.BuddyMoodWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BuddyMoodWordsTest {
    private fun says(mood: BuddyMood, on: BuddyOuting? = null, busy: BuddyBusy? = null): Pair<String, String?> = BuddyMoodWords.of(Buddy(name = "Skaii", mood = mood), on, busy).let { it.how to it.why }

    @Test
    fun `it is said how it is, and why`() {
        assertEquals("Skaii is worried" to "A session is almost full.", says(BuddyMood(pose = "worried", mood = "worried", why = "context-full")))
        assertEquals("Skaii is calm" to "All is well.", says(BuddyMood(pose = "idle", mood = "content", why = "calm")))
        assertEquals("Skaii is worried about the tests" to "Some tests are failing.", says(BuddyMood(pose = "worried", mood = "anxious", why = "red-tests")))
        assertEquals("Skaii is grumpy" to "Somebody poked it.", says(BuddyMood(pose = "idle", mood = "grumpy", why = "disliked-being-poked")))
    }

    @Test
    fun `so many sessions wait as its sign says`() {
        assertEquals("Skaii is waiting for you" to "A session waits for an answer.", says(BuddyMood(pose = "waiting", mood = "waiting", sign = 1, why = "prompt-waiting")))
        assertEquals("Skaii is waiting for you" to "3 sessions wait for an answer.", says(BuddyMood(pose = "waiting", mood = "waiting", sign = 3, why = "prompt-waiting")))
        assertEquals("The sessions are at work.", says(BuddyMood(pose = "hammering", mood = "busy", why = "working-command")).second)
    }

    @Test
    fun `with something wrong on the server that is why, whatever else there is`() {
        assertEquals("The server's disk is nearly full.", says(BuddyMood(mood = "tired", weather = "fog", outfit = BuddyMood.HELMET, why = "usage-low")).second)
        assertEquals("The server can't keep up.", says(BuddyMood(mood = "content", weather = "storm", outfit = BuddyMood.HELMET, why = "calm")).second)
    }

    @Test
    fun `an older server says nothing of why, and a newer one may say what this app has no words for`() {
        assertEquals("Skaii is worried" to null, says(BuddyMood(pose = "worried", mood = "worried")))
        assertEquals("Skaii is worried" to null, says(BuddyMood(pose = "worried", mood = "worried", why = "the-moon-is-green")))
        assertNull(BuddyMoodWords.of(Buddy(name = "Skaii")).why)
        assertEquals("Skaii", BuddyMoodWords.of(Buddy(name = "Skaii")).how)
    }

    @Test
    fun `where there is little room only how it feels is said`() {
        fun brief(mood: BuddyMood, on: BuddyOuting? = null, busy: BuddyBusy? = null) = BuddyMoodWords.of(Buddy(name = "Skaii", mood = mood), on, busy).brief
        assertEquals("Skaii is calm", brief(BuddyMood(pose = "idle", mood = "content"), on = BuddyOuting(to = "sea", phase = GardenOuting.THERE, does = "fish")))
        assertEquals("Skaii is proud", brief(BuddyMood(pose = "idle", mood = "proud"), busy = BuddyBusy("waters")))
        assertEquals("Skaii is worried about the tests", brief(BuddyMood(pose = "worried", mood = "anxious")))
        assertEquals("Skaii", BuddyMoodWords.of(Buddy(name = "Skaii")).brief)
    }

    @Test
    fun `where it is and what it does there is how it is as well`() {
        assertEquals("Skaii is by the sea, fishing", says(BuddyMood(pose = "idle", mood = "content", why = "calm"), on = BuddyOuting(to = "sea", phase = GardenOuting.THERE, does = "fish")).first)
        assertEquals("Skaii is at its vegetable patch, watering", says(BuddyMood(pose = "idle", mood = "content"), busy = BuddyBusy("waters")).first)
    }
}
