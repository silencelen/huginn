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
import com.silencelen.huginn.data.GardenKeys
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.wall.LandPicture
import com.silencelen.huginn.wall.LandShown
import com.silencelen.huginn.wall.LandStill
import com.silencelen.huginn.wall.art
import com.silencelen.huginn.wall.lookAtLand
import com.silencelen.huginn.wall.newsOf
import com.silencelen.huginn.widget.stillOf
import com.silencelen.huginn.widget.words
import io.ktor.client.engine.mock.respond
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the buddy is at at home, on the phone's home screen: in its widget, and in the land behind everything. */
class BuddyBusyStillTest {
    private val now = 1_800_000_000_000L
    private fun sheet(key: String) = BuddySheet(key = key, size = 32, palette = mapOf("b" to "#d89a5e"), frames = listOf(List(32) { "b".repeat(32) }), clips = mapOf("now" to listOf(listOf(0.0, 1000.0))))
    private val calm = BuddyView(family = "f", hatched = true, buddy = Buddy(name = "Wauvimi", mood = BuddyMood(pose = "idle", mood = "content")), sheets = BuddySheetKeys(buddy = "b1", meadow = "m-day"))

    // --------------------------------------------------------------- the widget

    private val meadow = BuddyMeadow(key = "day", wide = 260, tall = 96, turf = 61, stand = 110, ground = "#7dbd60", ink = "#12301c", shade = "#69a950", palette = mapOf("s" to "#8fd3ef"), rows = List(96) { "s".repeat(260) })
    private fun still(busy: BuddyBusy?, sign: Int? = null) =
        stillOf(BuddyState(available = true, view = calm.copy(busy = busy, buddy = calm.buddy!!.copy(mood = calm.buddy!!.mood!!.copy(sign = sign))), sheet = sheet("a"), meadow = meadow), now)!!

    @Test
    fun `the widget says where it is, and it looks to what it does`() {
        for ((does, place) in listOf("digs" to "at its vegetable patch", "waters" to "at its vegetable patch", "stars" to "on its lookout", "builds" to "building something"))
            assertEquals(does, listOf("Wauvimi", place), still(BuddyBusy(does, right = true)).words(now))
        assertTrue(still(BuddyBusy("waters", right = true)).right)
        assertFalse(still(BuddyBusy("waters")).right)
        assertFalse("what is on its sign would be back to front", still(BuddyBusy("waters", right = true), sign = 2).right)
        // One this client has no word for, and none at all.
        for (busy in listOf(BuddyBusy("knits"), null)) assertEquals(listOf("Wauvimi", "calm"), still(busy).words(now))
    }

    // --------------------------------------------------------------- the land

    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var view = calm
    @Volatile private var garden = Garden(sheets = GardenKeys(garden = "g-1"))
    private val client = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "one" },
        transport = mockTransport("one") { r ->
            val of = r.url.parameters["of"]
            asked += listOfNotNull(of ?: r.url.encodedPath, r.url.parameters["id"]).joinToString(" ")
            when {
                r.url.encodedPath == "/v1/buddy" -> respond(Json.encodeToString(view))
                r.url.encodedPath == "/v1/garden" -> respond(Json.encodeToString(garden))
                of == "garden" -> respond(Json.encodeToString(GardenPicture(
                    key = garden.sheets.garden, wide = 2_000, tall = 300, line = 210, stand = listOf(286, 240), shade = "#1d4a4558", palette = mapOf("s" to "#5cabe4", "g" to "#83bf62"),
                    rows = List(300) { (if (it < 210) "s" else "g").repeat(2_000) }, places = listOf(GardenPlace(of = "silo", x = 460, y = 130, wide = 50, tall = 80)),
                )))
                else -> respond(Json.encodeToString(sheet(if (of == "buddy") view.sheets.buddy!! else garden.busy!!.things.first { it.id == r.url.parameters["id"] }.sheet)))
            }
        },
    )
    private fun look(last: LandStill?): LandStill = runBlocking { lookAtLand(client, last, now) }

    @Test
    fun `behind everything it stands where it is at something, with all it has there`() {
        val calmly = look(null)
        assertEquals(286 to 286, calmly.last!!.let { it.from + it.at[0] to it.from + it.middle })
        // Up on its lookout: the rail is before it.
        view = calm.copy(busy = BuddyBusy("stars", right = true), sheets = calm.sheets.copy(meadow = "m-2"))
        garden = garden.copy(sheets = GardenKeys(garden = "g-2"), busy = GardenBusy("stars", listOf(921, 155), right = true, by = listOf(921, 226), things = listOf(
            GardenWith("falling", listOf(890, 95), sheet = "falling-1"), GardenWith("rail", listOf(932, 163), front = true, held = true, sheet = "rail-1"),
        )))
        val up = look(calmly)
        up.last!!.run {
            assertEquals(listOf(921 - from, 155) to true, at to right)
            assertEquals(921 - from, middle)
            assertTrue("it is in what is kept of the land", at[0] in 100..540)
            assertEquals(listOf("falling-1" to listOf(890 - from, 95)), behind.map { it.sheet.key to it.at })
            assertEquals(listOf("rail-1" to listOf(932 - from, 163)), front.map { it.sheet.key to it.at })
        }
        // At the beginning of its way along the bed, with what it has in its hands there.
        view = calm.copy(busy = BuddyBusy("waters", right = true), sheets = calm.sheets.copy(meadow = "m-3"))
        garden = garden.copy(sheets = GardenKeys(garden = "g-3"), busy = GardenBusy("waters", listOf(776, 227), right = true, things = listOf(
            GardenWith("pours", listOf(-3, 0), front = true, rides = listOf(0, 2), sheet = "pours-1"), GardenWith("can", listOf(0, 0), front = true, rides = listOf(1), sheet = "can-1"),
        )))
        look(up).last!!.run {
            assertEquals(listOf(776 - from, 227), at)
            assertEquals("told from its feet, and the other way round", listOf(Triple("pours-1", listOf(779 - from, 227), true)), front.map { Triple(it.sheet.key, it.at, it.right) })
        }
    }

    @Test
    fun `up on its lookout it is whole on every screen`() {
        val land = GardenPicture(
            key = "day", wide = 640, tall = 300, line = 210, stand = listOf(320, 240), shade = "#1d4a45", palette = mapOf("s" to "#5cabe4", "g" to "#83bf62"), rows = List(300) { (if (it < 210) "s" else "g").repeat(640) },
        )
        val its = sheet("a").copy(frames = listOf(List(32) { if (it == 31) ".".repeat(32) else "b".repeat(32) }))
        for ((wide, tall, density) in listOf(Triple(1080, 2400, 2.625f), Triple(2400, 1080, 2.625f), Triple(2400, 1080, 3f), Triple(1600, 720, 2f), Triple(2316, 904, 2.8125f), Triple(1840, 2208, 2.625f), Triple(2560, 1600, 2f))) {
            val art = LandShown(LandPicture(land, its = its, at = listOf(320, 155), middle = 320), night = false).art(wide, tall, density)
            fun at(x: Int, y: Int) = art.land.argb[(y - art.frame.top) * art.land.wide + x - art.frame.left]
            assertTrue("$wide by $tall: ${art.frame}", art.frame.top <= 124)
            assertEquals(listOf("#5cabe4", "#d89a5e", "#d89a5e").map(::argbOf), listOf(123, 124, 154).map { at(320, it) })
            assertTrue("$wide by $tall: and there is grass under all of that", art.frame.top + art.frame.rows > 230)
        }
    }

    @Test
    fun `it is asked for anew when it is at something else, and asleep it is in its house`() {
        val calmly = look(null)
        assertNotEquals(newsOf(calm), newsOf(calm.copy(busy = BuddyBusy("digs"))))
        assertNotEquals(newsOf(calm.copy(busy = BuddyBusy("waters"))), newsOf(calm.copy(busy = BuddyBusy("digs"))))
        asked.clear()
        look(calmly)
        assertEquals("nothing is new", listOf("/v1/buddy"), asked.toList())
        // The land looks as it did, and it is at something in that.
        asked.clear()
        view = calm.copy(busy = BuddyBusy("digs"))
        garden = garden.copy(busy = GardenBusy("digs", listOf(780, 228), things = listOf(GardenWith("spade", listOf(780, 228), front = true, held = true, sheet = "spade-1"))))
        val digs = look(calmly)
        assertEquals(780, digs.last!!.let { it.from + it.at[0] })
        assertTrue("$asked", "/v1/garden" in asked && "outside spade" in asked)
        view = view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(pose = "asleep", mood = "sleeping")))
        look(digs).last!!.run {
            assertNull("nobody sees it", its)
            assertEquals(485, from + middle)
            assertEquals("nor what it had in its hands", emptyList<Any>(), front)
        }
    }
}
