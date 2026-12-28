package com.silencelen.huginn

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The garden and a room as the server says them, read as the app does: a number of another kind in there, and nobody sees any of it. */
class GardenSaidTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
    private val lands: List<GardenPicture> = json.decodeFromString(LAND_SAMPLE)
    private val shelf: GardenPicture = json.decodeFromString(SHELF_SAMPLE)

    @Test
    fun `each house says where it is, where one goes in, and what of that opens`() {
        assertEquals(3, lands.size)
        for (land in lands) {
            val houses = land.places.filter { it.of == GardenPlace.HOUSE }
            assertEquals(setOf("library", "art-museum", "music-hall", "travel-museum"), houses.map { it.house }.toSet())
            for (it in houses) {
                assertTrue(it.wide > 0 && it.tall > 0 && it.door.size == 2 && it.flag.size == 2, it.house)
                // In the music hall they play with the doors open.
                assertEquals(if (it.house == "music-hall") 0 else 5, it.opens.size, it.house)
                if (it.opens.isEmpty()) continue
                val (left, top, wide, tall) = it.opens
                assertTrue(left >= it.x && left + wide <= it.x + it.wide && top > it.y && top + tall <= it.door[1], "${it.house}: ${it.opens}")
            }
        }
    }

    @Test
    fun `each book says where it is, how it is bound, and what is in it`() {
        assertEquals(3, shelf.places.count { it.of == GardenPlace.WORK })
        for (it in shelf.places.filter { it.of == GardenPlace.WORK }) {
            assertEquals(4, it.book.size)
            assertTrue(it.form == GardenPlace.POEM || it.form == "story", it.form)
            assertEquals(34 to 44, shelf.covers.getValue(it.cover).let { large -> large.wide to large.tall })
        }
    }
}
