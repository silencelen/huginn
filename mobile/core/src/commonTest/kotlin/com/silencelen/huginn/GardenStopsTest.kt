package com.silencelen.huginn

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.GardenStop
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.STOP_GROUND
import com.silencelen.huginn.ui.at
import com.silencelen.huginn.ui.seen
import com.silencelen.huginn.ui.stops
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The places of the garden that have a name. */
class GardenStopsTest {
    private fun place(of: String, x: Int, wide: Int, house: String = "", shelter: String = "", build: String = "") = GardenPlace(of = of, x = x, y = 150, wide = wide, tall = 60, house = house, shelter = shelter, build = build)
    /** As the server paints it. */
    private val silo = place(GardenPlace.SILO, 299, 43)
    private val houses = listOf(place(GardenPlace.HOUSE, 360, 82, house = "library"), place(GardenPlace.HOUSE, 454, 96, house = "art-museum"), place(GardenPlace.HOUSE, 562, 80, house = "music-hall"), place(GardenPlace.HOUSE, 644, 89, house = "travel-museum"))
    private val built = listOf(place(GardenPlace.BUILD, 891, 82, build = "lookout"), place(GardenPlace.BUILD, 761, 124, build = "patch"))
    private val shelters = listOf(place(GardenPlace.SHELTER, 1233, 102, shelter = "tent"), place(GardenPlace.SHELTER, 1710, 96, shelter = "cabin"), place(GardenPlace.SHELTER, 2298, 86, shelter = "hut"))
    private val full = GardenPicture(key = "g", wide = 2645, tall = 300, line = 210, places = shelters + built + silo + houses.reversed())

    @Test
    fun `there are six of them, in the order of the land`() {
        val all = full.stops()
        assertEquals(GardenStop.entries.toList(), all.map { it.stop })
        assertEquals(0, all.first().from)
        assertEquals(2645, all.last().until)
        all.zipWithNext { a, b -> assertEquals(a.until, b.from) }
        for (it in all) {
            assertTrue(it.at in it.from until it.until, "$it")
            assertTrue(it.cut.first >= 0 && it.cut.last < 2645 && it.cut.last - it.cut.first + 1 in 110..160, "$it")
        }
        // What they are called after is in their picture.
        assertTrue(silo.x in all[0].cut && silo.x + silo.wide - 1 in all[0].cut)
        assertTrue(1233 + 40 in all[3].cut && 1710 + 40 in all[4].cut && 2298 + 40 in all[5].cut)
    }

    /** Its picture is round. A light is all in it, or not at all: half of one looks like half a moon. */
    @Test
    fun `no light is cut off at the edge of a picture`() {
        fun light(stop: GardenStop, x: (middle: Float) -> Float, row: Float, far: Float) {
            val cut = full.stops().single { it.stop == stop }.cut
            val half = (cut.last - cut.first + 1) / 2f
            val away = hypot(x(cut.first + half) - (cut.first + half), row - (STOP_GROUND - half))
            assertTrue(away >= half + far || away <= half - far, "$stop: $away from the middle of a picture of $half, and $far wide")
        }
        // The lamp of its lookout, and the lighthouse, which is far off and goes along with whoever looks.
        light(GardenStop.PATCH, { 898.5f }, 130.5f, 27f)
        light(GardenStop.SEA, { 2_224f + (it - 2_330) * 0.33f }, 139f, 46f)
        // All of the bed is in it, but for its corners.
        full.stops().single { it.stop == GardenStop.PATCH }.cut.let { assertEquals(761 + 62f, (it.first + it.last) / 2f, 4f) }
    }

    @Test
    fun `a young garden has fewer of them`() {
        assertEquals(listOf(GardenStop.HOME), GardenPicture(wide = 1_000, tall = 300, line = 210, places = listOf(silo)).stops().map { it.stop })
        assertEquals(listOf(GardenStop.HOME, GardenStop.HOUSES, GardenStop.WOODS), full.copy(places = listOf(silo, shelters[0]) + houses).stops().map { it.stop })
        val none = GardenPicture(wide = 40, tall = 300, line = 210).stops().single()
        assertTrue(none.stop == GardenStop.HOME && none.cut.first == 0)
    }

    @Test
    fun `it is somewhere wherever somebody is, and does not change its mind at a border`() {
        val all = full.stops()
        assertEquals(GardenStop.entries.toList(), all.map { all.at(it.at.toFloat()) })
        assertEquals(GardenStop.HOME, all.at(-20f))
        assertEquals(GardenStop.SEA, all.at(9_000f))
        val border = all[3].from.toFloat()
        // A little over it to one side and to the other: what it was stays.
        for (x in listOf(border - 8, border + 8)) for (was in listOf(GardenStop.PATCH, GardenStop.WOODS)) assertEquals(was, all.at(x, was), "$x")
        assertEquals(GardenStop.WOODS, all.at(border + 20, GardenStop.PATCH))
        assertEquals(GardenStop.PATCH, all.at(border - 20, GardenStop.WOODS))
        assertEquals(GardenStop.SEA, all.at(2_300f, GardenStop.HOME))
        assertNull(emptyList<com.silencelen.huginn.ui.GardenStopAt>().at(3f))
    }

    @Test
    fun `whoever has more of the garden before them than one place is at none of them`() {
        val all = full.stops()
        assertEquals(GardenStop.HOUSES, all.seen(560f, 230f, full.wide))
        assertEquals(GardenStop.HOUSES, all.seen(560f, 900f, full.wide))
        assertNull(all.seen(560f, 1_400f, full.wide))
        assertNull(all.seen(1_300f, 2_645f, full.wide))
        // All of a small one in a wide window is more than one place too, and its home alone is only that.
        val young = GardenPicture(wide = 300, tall = 300, line = 210, places = listOf(silo, houses[0].copy(x = 220)))
        assertNull(young.stops().seen(150f, 300f, 300))
        assertEquals(GardenStop.HOME, young.copy(places = listOf(silo)).stops().seen(150f, 300f, 300))
    }

    @Test
    fun `they have names`() {
        assertEquals(listOf("Home", "Houses", "Vegetable patch", "Woods", "Mountains", "Sea"), GardenStop.entries.map(GardenWords::stop))
        assertEquals("Woods, the buddy is here, something new", GardenWords.onMap(GardenStop.WOODS, buddy = true, new = true, here = false))
        assertEquals("Home, you are here, the buddy is here", GardenWords.onMap(GardenStop.HOME, buddy = true, new = false, here = true))
        assertEquals("Sea", GardenWords.onMap(GardenStop.SEA, buddy = false, new = false, here = false))
    }
}
