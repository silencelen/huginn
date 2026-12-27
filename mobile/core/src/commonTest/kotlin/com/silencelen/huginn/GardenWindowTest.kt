package com.silencelen.huginn

import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenInside
import com.silencelen.huginn.data.GardenRoom
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.GardenWindow
import com.silencelen.huginn.ui.ROOM_PARTS_MAX
import com.silencelen.huginn.ui.window
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What the server says of the buddy in the rain, as this client reads it: its umbrella, and the window it looks out of. */
class GardenWindowTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val room = GardenRoom(wide = 128, from = 3, parts = listOf("p3", "p4", "p5"), newest = 300, end = 384)
    private val watches = GardenBusy(does = "watches", at = listOf(396, 235), inside = GardenInside("library", listOf(180, 154), "sun"))
    private fun garden(busy: GardenBusy? = watches, rooms: Map<String, GardenRoom> = mapOf("library" to room)) = Garden(busy = busy, rooms = rooms)

    @Test
    fun `it is in one of the parts of that room at its window`() {
        assertEquals(GardenWindow("library", part = 4, key = "p4", x = 3 * 128 + 180, y = 154, right = false, thinks = "sun"), garden().window())
        assertEquals(GardenWindow("library", part = 3, key = "p3", x = 3 * 128, y = 154, right = true), garden(watches.copy(right = true, inside = GardenInside("library", listOf(0, 154)))).window())
    }

    @Test
    fun `out of doors it is at none`() {
        assertNull(garden(null).window())
        assertNull(garden(watches.copy(inside = null)).window())
    }

    @Test
    fun `a room or a part that is not there has no window`() {
        assertNull(garden(rooms = emptyMap()).window())
        assertNull(garden(rooms = mapOf("library" to room.copy(parts = emptyList()))).window())
        assertNull(garden(rooms = mapOf("library" to room.copy(wide = 0))).window())
        for (odd in listOf(emptyList(), listOf(180), listOf(-1, 154), listOf(384, 154))) assertNull(garden(watches.copy(inside = GardenInside("library", odd))).window(), "$odd")
    }

    @Test
    fun `of a very long room only the newest parts are to be seen`() {
        val long = GardenRoom(wide = 128, from = 0, parts = List(ROOM_PARTS_MAX + 20) { "p$it" }, newest = 128 * (ROOM_PARTS_MAX + 19), end = 128 * (ROOM_PARTS_MAX + 20))
        assertNull(garden(watches.copy(inside = GardenInside("library", listOf(19 * 128 + 50, 154))), mapOf("library" to long)).window())
        assertEquals("p20" to 20 * 128 + 50, garden(watches.copy(inside = GardenInside("library", listOf(20 * 128 + 50, 154))), mapOf("library" to long)).window()!!.let { it.key to it.x })
    }

    @Test
    fun `all of it is read as the server says it`() {
        val it = json.decodeFromString<Garden>(
            """{"over":{"sheet":"over by day","at":[4,2]},"busy":{"does":"watches","at":[396,235],"right":false,"by":null,"things":[],"way":[],"inside":{"room":"library","at":[180,154],"thinks":"sun"}},
                "rooms":{"library":{"wide":128,"from":3,"parts":["p3","p4","p5"],"newest":300,"end":384}},"days":[{"day":"2026-12-24","kind":"quiet","rain":125,"snow":3}]}""",
        )
        assertEquals("over by day" to listOf(4, 2), it.over!!.sheet to it.over!!.at)
        assertEquals(garden().window(), it.window())
        assertEquals(125.0 to 3.0, it.days.single().rain to it.days.single().snow)
        // Nothing hangs over it, and it is at no window.
        json.decodeFromString<Garden>("""{"over":null,"busy":{"does":"splashes","at":[1,2],"way":[]}}""").let { assertNull(it.over); assertNull(it.busy!!.inside) }
        // An older server has no word of any of that.
        json.decodeFromString<Garden>("""{"days":[{"day":"2026-12-24"}]}""").let { assertNull(it.over); assertEquals(0.0, it.days.single().rain) }
    }

    @Test
    fun `the town and whose data that is are read as well`() {
        val it = json.decodeFromString<BuddyView>(
            """{"family":"f","settings":{"route":"plan","tz":"Europe/Oslo","place":{"name":"Oslo","area":"Oslo","country":"Norway","north":59.91,"east":10.75,"tz":"Europe/Oslo"}},
                "town":{"weather":{"falls":"rain","much":1,"thunder":false,"fog":false,"clouds":80,"wind":0,"lies":0},"credit":[{"text":"Weather data by Open-Meteo.com","url":"https://open-meteo.com/"}]}}""",
        )
        assertEquals("Oslo", it.settings.place!!.name)
        assertEquals(listOf("Weather data by Open-Meteo.com" to "https://open-meteo.com/"), it.town!!.credit.map { it.text to it.url })
        json.decodeFromString<BuddyView>("""{"family":"f","settings":{"route":"plan","tz":null,"place":null},"town":null}""").let { assertNull(it.town); assertNull(it.settings.place) }
        assertNull(json.decodeFromString<BuddyView>("""{"family":"f"}""").town)
    }
}
