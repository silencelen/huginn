package com.silencelen.huginn

import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenClouds
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenStars
import com.silencelen.huginn.ui.bowAt
import com.silencelen.huginn.ui.column
import com.silencelen.huginn.ui.goes
import com.silencelen.huginn.ui.orbAt
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.row
import com.silencelen.huginn.ui.skyPixels
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where everything goes that is behind the land of a garden in layers. */
class GardenBehindTest {
    /** The hills behind home, the mountains and the sea, as the server says them, with so many trees of old ones [more] than one. */
    private fun far(more: Int): List<GardenFar> = GardenSamples.all[more].behind.far

    private val clouds = GardenClouds(wide = 2725, goes = 1.2f, lags = 0.94f, pictures = List(3) { GardenPicture(wide = 60, tall = 28, rows = listOf("a")) }, at = listOf(listOf(0, 26, 82), listOf(1, 1500, 40), listOf(2, 2640, 121)))

    @Test
    fun `nothing that is far off ends in any view wherever somebody is`() {
        for (more in 0..2) for (pixel in 1..6) for (wide in listOf(320, 411, 700, 1080, 1280, 1920, 2560)) {
            val long = (2645 + 150 * more) * pixel
            for (along in 0..(long - wide).coerceAtLeast(0) step 1 + pixel * 2) for (piece in far(more)) {
                val left = piece.from * pixel + piece.goes(along, wide) { it * pixel }
                val (first, end) = maxOf(along, piece.covers[0] * pixel) to minOf(along + wide, piece.covers[1] * pixel)
                if (first < end) assertTrue(left <= first && left + piece.wide * pixel >= end, "$more, $wide of $pixel at $along: from $left to ${left + piece.wide * pixel}, and it has to be there from $first to $end")
            }
        }
    }

    @Test
    fun `it stays behind the land by a third and never goes on by a jump`() {
        for (piece in far(0)) {
            var was: Int? = null
            for (along in 0..2645 * 4 - 1000) {
                val at = piece.goes(along, 1000) { it * 4 }
                was?.let { assertTrue(at - it in -1..1, "$along: from $it to $at") }
                was = at
            }
            val middle = piece.rests * 4 - 500
            assertEquals(listOf(0, 40, -40), listOf(0, 120, -120).map { piece.goes(middle + it, 1000) { x -> x * 4 } })
        }
    }

    @Test
    fun `the moon is in the view in one place and goes no lower than a picture has room for`() {
        for (columns in 80..1280 step 7) for (rows in 60..300 step 5) {
            val (x, y) = orbAt(columns, rows)
            assertTrue(x in columns / 2..columns * 4 / 5 && y in 22..62, "$columns by $rows: $x, $y")
            assertTrue(bowAt(columns) in columns / 4..columns / 2)
        }
        assertEquals(152 to 62, orbAt(206, 270))
    }

    @Test
    fun `the clouds hardly go along and come again where there are none left`() {
        for (n in clouds.at.indices) for (gone in listOf(0f, 1_000f, 123_456.7f)) {
            for (first in 0..2445 step 5) assertTrue(clouds.column(n, first.toFloat(), gone) in -80f..2645f)
            // What goes out of a view at the one end is out of it before it comes in at the other.
            val moved = (0 until 2000).map { clouds.column(n, it.toFloat(), gone) }.zipWithNext { a, b -> a - b }
            assertTrue(moved.all { abs(it - 0.06f) < 0.01f || abs(abs(it) - clouds.wide) < 1f }, "$n, $gone")
        }
        assertEquals(26f, clouds.column(0, 0f, 0f))
        assertEquals(38f, clouds.column(0, 0f, 12f))
        // In a view with less of the sky they are all in what there is of it.
        assertEquals(listOf(82, 41), listOf(210, 105).map { clouds.row(0, it, 210) })
    }

    @Test
    fun `the sky goes on beside itself and has its stars where they are`() {
        val behind = GardenBehind(sky = GardenPicture(wide = 2, tall = 2, palette = mapOf("a" to "#000001", "b" to "#000002"), rows = listOf("ab", "ba")), stars = GardenStars(5, mapOf("#ffffff" to listOf(3, 1, 9, 9), "#80ff00" to listOf(0, 0, 4))))
        fun shown(starry: Boolean) = behind.skyPixels(5, starry).map { it and 0xFFFFFF }
        assertEquals(listOf(1, 2, 1, 2, 1, 2, 1, 2, 1, 2), shown(false))
        assertEquals(listOf(0x80ff00, 2, 1, 2, 1, 2, 1, 2, 0xffffff, 2), shown(true))
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val land = """"key":"k","wide":4,"tall":3,"line":2,"palette":{"a":"#010203","b":"#ffc46b40"},"rows":["....","b..a","aaaa"]"""
    private val behind = """"sky":{"wide":2,"tall":2,"palette":{"a":"#000001"},"rows":["aa","aa"]},"moon":{"wide":2,"tall":2,"foot":[1,1],"palette":{"a":"#ffffff80"},"rows":["aa","aa"]},
        "clouds":{"wide":84,"goes":1.2,"lags":0.94,"pictures":[{"wide":1,"tall":1,"foot":[0,0],"palette":{"a":"#eeeeee"},"rows":["a"]}],"at":[[0,3,1]]}"""
    private val piece = """{"from":-1,"top":1,"rests":2,"lags":0.33,"covers":[0,4],"seen":[0,4,0],"least":-2,"water":[0,1,1,1,0,0],"wide":6,"tall":1,"palette":{"a":"#0000ff"},"rows":["aaaaaa"]}"""

    @Test
    fun `a garden in layers is read as it comes and one in one picture has nothing behind it`() {
        val read = json.decodeFromString<GardenPicture>("{$land,\"behind\":{$behind,\"far\":[$piece]}}")
        assertTrue(read.paintable())
        assertContentEquals(intArrayOf(0, 0, 0, 0, 0x40FFC46B, 0, 0, 0xFF010203.toInt()), read.pixels().copyOf(8))
        val (far) = read.behind!!.far
        assertEquals(listOf<Any?>(-1, 1, 2, 0.33f, listOf(0, 4), listOf(0, 4, 0), -2, 6), listOf(far.from, far.top, far.rests, far.lags, far.covers, far.seen, far.least, far.water.size))
        assertEquals(listOf(1, 1) to null, read.behind.moon!!.foot to read.behind.sun)
        assertEquals(1.2f, read.behind.clouds!!.goes)
        assertNull(json.decodeFromString<GardenPicture>("{$land}").behind)
    }

    @Test
    fun `a rainbow is larger than what somebody carries and is shown all the same`() {
        val bow = GardenPicture(wide = 235, tall = 117, foot = listOf(117, 117), rows = listOf("a"))
        assertTrue(GardenBehind(sky = GardenPicture(wide = 4, tall = 210, rows = listOf("aaaa")), bow = bow).paintable())
    }

    @Test
    fun `one that says something odd is not shown at all`() {
        fun shown(behind: String) = json.decodeFromString<GardenPicture>("{$land,\"behind\":{$behind}}").paintable()
        assertTrue(shown("$behind,\"far\":[]"))
        assertFalse(shown(""))
        assertFalse(shown("$behind,\"far\":[${piece.replace("\"covers\":[0,4]", "\"covers\":[0]")}]"))
        assertFalse(shown("$behind,\"far\":[${piece.replace("\"wide\":6", "\"wide\":60000")}]"))
        assertFalse(shown(behind.replace("\"wide\":84", "\"wide\":0")))
        assertFalse(shown(behind.replace("\"moon\":{\"wide\":2", "\"moon\":{\"wide\":20000")))
    }
}
