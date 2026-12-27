package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyWords
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is said of the buddy while it waits under its oak, while it is in one of its houses, and while it takes a nap. */
class BuddyIndoorsWordsTest {
    private fun says(busy: BuddyBusy?, pose: String = "idle", mood: String = "content", sign: Int? = null, outing: BuddyOuting? = null) =
        BuddyWords.state(Buddy(name = "Skaii", stage = "grown", mood = BuddyMood(pose = pose, mood = mood, energy = 64, weather = "clear", sign = sign)), outing, busy = busy)

    /** What it does in there by the server's word for it, how it looks as it does that, and what that is called. */
    private val all = listOf(
        Triple("reads", "reading", "reading"), Triple("paints", "painting", "painting"), Triple("hums", "humming", "humming a tune"), Triple("naps", "napping", "taking a nap"),
        Triple("looks", "spyglass", "looking through its spyglass"),
    )
    private val houses = listOf("library" to "in its library", "art-museum" to "in its art museum", "music-hall" to "in its music hall", "travel-museum" to "in its travel museum")

    @Test
    fun `under the oak it waits for the rain to stop`() {
        assertEquals("under the oak, waiting for the rain to stop · 64%", says(BuddyBusy("shelters")))
        assertEquals("under the oak", BuddyWords.place(BuddyBusy("shelters")))
        assertEquals("under the oak, delighted · 64%", says(BuddyBusy("shelters"), pose = "happy", mood = "delighted"))
    }

    @Test
    fun `in one of its houses there is which one that is and what it does there`() {
        for ((house, place) in houses) for ((does, pose, words) in all) {
            assertEquals("$place, $words · 64%", says(BuddyBusy(does, inside = house), pose))
            assertEquals(place, BuddyWords.place(BuddyBusy(does, inside = house)), "where there is no room for more")
        }
    }

    @Test
    fun `at a window of its library it watches the rain as ever`() {
        for (busy in listOf(BuddyBusy("watches", inside = "library"), BuddyBusy("watches"))) {
            assertEquals("at a window of its library, watching the rain · 64%", says(busy))
            assertEquals("at a window of its library", BuddyWords.place(busy))
        }
    }

    @Test
    fun `where the server does not say which house there is only what it does`() {
        for ((does, pose, words) in all) {
            assertEquals("$words · 64%", says(BuddyBusy(does), pose))
            assertEquals(words, BuddyWords.place(BuddyBusy(does)))
        }
    }

    @Test
    fun `with something else on its mind that is what there is to say`() {
        assertEquals("in its library, delighted · 64%", says(BuddyBusy("paints", inside = "library"), pose = "glad", mood = "delighted"))
        assertEquals("in its library, waiting for you · 64%", says(BuddyBusy("paints", inside = "library"), pose = "waiting", mood = "waiting"))
        assertEquals("2 prompts waiting", says(BuddyBusy("paints", inside = "library"), pose = "waiting", mood = "waiting", sign = 2))
    }

    @Test
    fun `of what there is no word for here it says where that is and how it feels`() {
        assertEquals("in its music hall, calm · 64%", says(BuddyBusy("dances", inside = "music-hall"), pose = "dancing"))
        assertEquals("in its music hall", BuddyWords.place(BuddyBusy("dances", inside = "music-hall")))
        assertEquals("in its tea house, painting · 64%", says(BuddyBusy("paints", inside = "tea-house"), pose = "painting"))
        assertEquals("calm · 64%", says(BuddyBusy("dances"), pose = "dancing"))
        assertNull(BuddyWords.place(BuddyBusy("dances")))
    }

    @Test
    fun `a nap out of doors is a nap`() {
        assertEquals("taking a nap · 64%", says(null, pose = "napping"))
        assertEquals("taking a nap · 64%", says(null, pose = "napping", mood = "delighted"))
        // At night it is asleep, and out on its trip there is where it is.
        assertEquals("asleep · 64%", says(null, pose = "asleep", mood = "sleeping"))
        assertEquals("by the sea, calm · 64%", says(null, pose = "napping", outing = BuddyOuting(1, "sea", "there", "look")))
    }

    @Test
    fun `a screen reader says the same of its picture`() {
        fun picture(pose: String, busy: BuddyBusy?) = BuddyWords.picture(BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = pose, mood = "content")), busy = busy))
        assertEquals("Skaii, in its library, painting", picture("painting", BuddyBusy("paints", inside = "library")))
        assertEquals("Skaii, under the oak, waiting for the rain to stop", picture("idle", BuddyBusy("shelters")))
        assertEquals("Skaii, taking a nap", picture("napping", null))
    }

    // ------------------------------------------------------------ as the server says it

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `whether it feels like playing and which house it is in is read as the server says it`() {
        val it = json.decodeFromString<BuddyView>(
            """{"family":"f","buddy":{"name":"Skaii","mood":{"pose":"napping","mood":"content","energy":64,"settled":true,"stroll":false,"wander":false,"keen":false}},"busy":{"does":"naps","right":false,"inside":"travel-museum"}}""",
        )
        assertFalse(it.buddy!!.mood!!.keen)
        assertEquals("travel-museum" to true, it.busy!!.run { inside to isInside })
        // Under the oak it is in none.
        json.decodeFromString<BuddyBusy>("""{"does":"shelters","right":false,"inside":null}""").run { assertNull(inside); assertFalse(isInside) }
    }

    @Test
    fun `an older server says neither, and it plays as ever`() {
        val it = json.decodeFromString<BuddyView>("""{"family":"f","buddy":{"name":"Skaii","mood":{"pose":"napping","mood":"content"}},"busy":{"does":"watches","right":false}}""")
        assertTrue(it.buddy!!.mood!!.keen)
        assertEquals(null to true, it.busy!!.run { inside to isInside }, "at that window it is in there all the same")
        assertFalse(BuddyBusy("digs").isInside)
    }
}
