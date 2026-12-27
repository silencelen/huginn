package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddySheetKeys
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenAir
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenInside
import com.silencelen.huginn.data.GardenKeys
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenOver
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.wall.LandShown
import com.silencelen.huginn.wall.LandStill
import com.silencelen.huginn.wall.art
import com.silencelen.huginn.wall.lookAtLand
import io.ktor.client.engine.mock.respond
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The weather of its town in the land behind everything on the phone: the buddy stands there under its umbrella while it rains. */
class GardenWallRainTest {
    private val asked = CopyOnWriteArrayList<String>()
    private val dry = BuddyView(family = "f", hatched = true, buddy = Buddy(name = "Wauvimi", mood = BuddyMood(pose = "idle", mood = "content")), sheets = BuddySheetKeys(buddy = "b1", meadow = "m-dry"))
    private val wet = dry.copy(sheets = dry.sheets.copy(meadow = "m-wet"))
    @Volatile private var view = dry
    @Volatile private var garden = Garden(sheets = GardenKeys(garden = "g-dry"))
    @Volatile private var weather: String? = null
    private val umbrella = GardenOver("over-1", listOf(4, 0))
    private fun rains() { view = wet; weather = "rain"; garden = garden.copy(sheets = GardenKeys(garden = "g-wet"), over = umbrella) }

    private fun sheet(key: String) = BuddySheet(key = key, size = 32, palette = mapOf("b" to "#d89a5e"), frames = listOf(List(32) { "b".repeat(32) }), clips = mapOf("now" to listOf(listOf(0.0, 1000.0))))
    /** 36 columns of one colour over its head, and nothing under that but its handle. */
    private fun over(key: String) = BuddySheet(
        key = key, size = 54, palette = mapOf("u" to "#2050f0"), frames = listOf(List(54) { y -> if (y in 4..15) "......" + "u".repeat(36) + "............" else ".".repeat(22) + "u" + ".".repeat(31) }),
        clips = mapOf("now" to listOf(listOf(0.0, 240.0)), "walk" to listOf(listOf(0.0, 130.0))), foot = listOf(22, 51),
    )
    private val client = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "one" },
        transport = mockTransport("one") { r ->
            val of = r.url.parameters["of"]
            asked += of ?: r.url.encodedPath
            when {
                r.url.encodedPath == "/v1/buddy" -> respond(Json.encodeToString(view))
                r.url.encodedPath == "/v1/garden" -> respond(Json.encodeToString(garden))
                of == "over" -> respond(Json.encodeToString(over(garden.over!!.sheet)))
                of == "garden" -> respond(Json.encodeToString(GardenPicture(
                    key = garden.sheets.garden, wide = 2_000, tall = 300, line = 210, stand = garden.outing?.at ?: listOf(286, 240), shade = "#1d4a4558", weather = weather, palette = mapOf("s" to "#5cabe4", "g" to "#83bf62"),
                    air = if (weather == null) emptyList() else listOf(GardenAir(wide = 8, tall = 8, palette = mapOf("d" to "#c0d8f0"), rows = List(8) { if (it == 0) "d......." else "........" }, by = listOf(0.0, 90.0))),
                    rows = List(300) { (if (it < 210) "s" else "g").repeat(2_000) },
                    places = listOf(GardenPlace(of = "silo", x = 460, y = 130, wide = 50, tall = 80), GardenPlace(of = "shelter", shelter = "hut", x = 1_500, y = 150, wide = 40, tall = 60), GardenPlace(of = "house", house = "library", x = 370, y = 130, wide = 60, tall = 87, door = listOf(396, 216))),
                )))
                else -> respond(Json.encodeToString(sheet(view.sheets.buddy!!)))
            }
        },
    )
    private fun look(last: LandStill?): LandStill = runBlocking { lookAtLand(client, last, 1_800_000_000_000L) }

    @Test
    fun `as it begins to rain it stands under its umbrella and before it`() {
        val before = look(null)
        assertEquals(emptyList<Any>(), before.last!!.behind)
        assertFalse("over" in asked)
        rains()
        look(before).last!!.run {
            assertEquals("the last of what is behind it", Triple("over-1", listOf(286 - from + 4, 240), false), behind.last().let { Triple(it.sheet.key, it.at, it.right) })
            assertEquals("rain", land.weather)
            // So it is painted: its top over the buddy, that before the handle, and the rain over all of it.
            val art = LandShown(this, night = false).art(1080, 2400, 2.625f)
            fun at(x: Int, y: Int) = art.land.argb[(y - art.frame.top) * art.land.wide + x - from - art.frame.left]
            val drops = argbOf("#c0d8f0")
            assertEquals(argbOf("#2050f0"), listOf(290, 291).map { at(it, 240 - 40) }.first { it != drops })
            assertEquals(argbOf("#d89a5e"), listOf(289, 290).map { at(it, 240 - 12) }.first { it != drops })
            assertTrue("and it rains", drops in art.land.argb)
        }
    }

    @Test
    fun `it is the other way round for one that looks to the right`() {
        rains()
        view = wet.copy(busy = BuddyBusy("digs", right = true))
        garden = garden.copy(busy = GardenBusy("digs", listOf(780, 228), right = true))
        look(null).last!!.run { assertEquals(Triple("over-1", listOf(780 - from - 4, 228), true), behind.last().let { Triple(it.sheet.key, it.at, it.right) }) }
    }

    @Test
    fun `on its trip as well but not in its room there nor asleep`() {
        rains()
        garden = garden.copy(outing = GardenOuting(1, "sea", "hut", "there", day = 1, does = "castle", at = listOf(1_600, 232)))
        look(null).last!!.run { assertEquals(listOf(1_600 - from + 4, 232), behind.last().at) }
        // The server gives it none in there. Whatever it says, nobody sees the buddy.
        garden = garden.copy(outing = garden.outing!!.copy(does = "inside", inside = true))
        look(null).last!!.run { assertNull(its); assertEquals(emptyList<Any>(), behind) }
        garden = garden.copy(outing = null)
        view = wet.copy(buddy = wet.buddy!!.copy(mood = BuddyMood(pose = "asleep", mood = "sleeping")))
        look(null).last!!.run { assertNull(its); assertEquals(emptyList<Any>(), behind) }
    }

    @Test
    fun `while it looks out of its library it stands before the door of that here`() {
        rains()
        view = wet.copy(busy = BuddyBusy("watches"))
        garden = garden.copy(over = null, busy = GardenBusy("watches", listOf(396, 226), inside = GardenInside("library", listOf(180, 154), "sun")))
        look(null).last!!.run {
            assertEquals(listOf(396 - from, 226) to 396 - from, at to middle)
            assertEquals(emptyList<Any>(), behind)
            assertEquals("b1", its!!.key)
        }
    }

    @Test
    fun `it is fetched once and goes with the rain`() {
        rains()
        val first = look(null)
        // Something else is new in the garden, and it is the same umbrella.
        asked.clear()
        view = wet.copy(sheets = wet.sheets.copy(meadow = "m-wet-2"))
        garden = garden.copy(sheets = GardenKeys(garden = "g-wet-2"))
        val second = look(first)
        assertEquals("over-1", second.last!!.behind.last().sheet.key)
        assertFalse("$asked", "over" in asked)
        view = dry
        weather = null
        garden = Garden(sheets = GardenKeys(garden = "g-dry"))
        assertEquals(emptyList<Any>(), look(second).last!!.behind)
    }
}
