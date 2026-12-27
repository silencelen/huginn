package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMeadow
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddySheetKeys
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenInside
import com.silencelen.huginn.data.GardenKeys
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.wall.LandStill
import com.silencelen.huginn.wall.lookAtLand
import com.silencelen.huginn.widget.BuddyStill
import com.silencelen.huginn.widget.stillOf
import com.silencelen.huginn.widget.words
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The buddy is in one of its houses, waits under its oak for the rain to stop, or takes a nap: what its widget says of that, and where the land behind everything has it. */
class BuddyIndoorsStillTest {
    private val now = 1_800_000_000_000L
    private fun sheet(key: String) = BuddySheet(key = key, size = 32, palette = mapOf("b" to "#d89a5e"), frames = listOf(List(32) { "b".repeat(32) }), clips = mapOf("now" to listOf(listOf(0.0, 1000.0))))
    private fun its(pose: String, busy: BuddyBusy?) =
        BuddyView(family = "f", hatched = true, buddy = Buddy(name = "Wauvimi", mood = BuddyMood(pose = pose, mood = "content", settled = true)), sheets = BuddySheetKeys(buddy = "b-$pose", meadow = "m-$pose"), busy = busy)

    // --------------------------------------------------------------- the widget

    private val meadow = BuddyMeadow(key = "day", wide = 260, tall = 96, turf = 61, stand = 110, ground = "#7dbd60", ink = "#12301c", shade = "#69a950", palette = mapOf("s" to "#8fd3ef"), rows = List(96) { "s".repeat(260) })
    private fun still(pose: String, busy: BuddyBusy? = null): BuddyStill = stillOf(BuddyState(available = true, view = its(pose, busy), sheet = sheet("a"), meadow = meadow), now)!!

    @Test
    fun `the widget says in which of its houses it is`() {
        for ((house, place) in listOf("library" to "in its library", "art-museum" to "in its art museum", "music-hall" to "in its music hall", "travel-museum" to "in its travel museum"))
            assertEquals(listOf("Wauvimi", place), still("painting", BuddyBusy("paints", inside = house)).words(now))
        // A server that does not say which one.
        assertEquals(listOf("Wauvimi", "painting"), still("painting", BuddyBusy("paints")).words(now))
        assertEquals(listOf("Wauvimi", "at a window of its library"), still("idle", BuddyBusy("watches", inside = "library")).words(now))
    }

    @Test
    fun `and what it does out of doors`() {
        assertEquals(listOf("Wauvimi", "under the oak"), still("idle", BuddyBusy("shelters")).words(now))
        assertEquals(listOf("Wauvimi", "taking a nap"), still("napping").words(now))
        assertEquals("hours later nobody knows any more", listOf("Wauvimi"), still("napping").words(now + 3 * 60 * 60_000L))
    }

    // --------------------------------------------------------------- the land

    private var view = its("idle", null)
    private var garden = Garden(sheets = GardenKeys(garden = "g-1"))
    private var stand = listOf(286, 240)
    private val client = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "one" },
        transport = mockTransport("one") { r ->
            when {
                r.url.encodedPath == "/v1/buddy" -> respond(Json.encodeToString(view))
                r.url.encodedPath == "/v1/garden" -> respond(Json.encodeToString(garden))
                r.url.parameters["of"] == "garden" -> respond(Json.encodeToString(GardenPicture(
                    key = garden.sheets.garden, wide = 2_000, tall = 300, line = 210, stand = stand, shade = "#1d4a4558", palette = mapOf("s" to "#5cabe4", "g" to "#83bf62"), rows = List(300) { (if (it < 210) "s" else "g").repeat(2_000) },
                    places = listOf(GardenPlace(of = "silo", x = 460, y = 130, wide = 50, tall = 80), GardenPlace(of = "house", house = "art-museum", x = 476, y = 130, wide = 60, tall = 87, door = listOf(502, 216))),
                )))
                else -> respond(Json.encodeToString(sheet(view.sheets.buddy!!)))
            }
        },
    )
    private fun look(last: LandStill?): LandStill = runBlocking { lookAtLand(client, last, now) }

    @Test
    fun `behind everything it stands before the door of the house it is in, as it looks in there`() {
        val calmly = look(null)
        assertEquals(286, calmly.last!!.let { it.from + it.at[0] })
        view = its("painting", BuddyBusy("paints", inside = "art-museum"))
        garden = garden.copy(sheets = GardenKeys(garden = "g-2"), busy = GardenBusy("paints", listOf(502, 226), inside = GardenInside("art-museum", listOf(180, 154))))
        look(calmly).last!!.run {
            assertEquals(listOf(502 - from, 226) to 502 - from, at to middle)
            assertEquals("b-painting", its!!.key)
            assertTrue(behind.isEmpty() && front.isEmpty())
        }
    }

    @Test
    fun `behind everything it is where it has thought of going, though nothing else is new there`() {
        view = its("reading", null)
        val reads = look(null)
        view = its("napping", null).let { it.copy(sheets = it.sheets.copy(meadow = view.sheets.meadow)) }
        garden = garden.copy(sheets = GardenKeys(garden = "g-3"))
        stand = listOf(620, 232)
        look(reads).last!!.run {
            assertEquals("b-napping", its!!.key)
            assertEquals(listOf(620 - from, 232) to 620 - from, at to middle)
        }
    }
}
