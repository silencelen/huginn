package com.silencelen.huginn

import com.silencelen.huginn.data.GardenClouds
import com.silencelen.huginn.ui.column
import com.silencelen.huginn.ui.opening
import com.silencelen.huginn.ui.orbAt
import com.silencelen.huginn.ui.row
import com.silencelen.huginn.ui.rows
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The clouds leave the moon and the sun to be seen: as a garden opens none is before that, and later no more than about a third of it is hidden. */
class GardenCloudsTest {
    private val gardens = GardenSamples.all

    /** The places of the disc of the moon, from its middle. */
    private val disc = (-11..10).flatMap { y -> (-11..10).map { x -> x to y } }.filter { (x, y) -> hypot(x + 0.5, y + 0.5) < 11 }

    /** A view: so many columns and rows, and how many of those are sky. The land is 210 rows high in its line, and most of a high view is sky. */
    private class View(val columns: Int, val rows: Int) {
        val sky = (rows * 0.7f).roundToInt().coerceAtMost(210)
        val orb = orbAt(columns, rows)
    }
    private val views = listOf(96, 120, 160, 206, 320, 480, 640, 960, 1280, 1920).flatMap { columns -> listOf(100, 130, 153, 180, 230, 270, 300).map { View(columns, it) } }

    /** What part of the disc around ([x], [y]) is hidden, with the clouds in these [rows] and gone on so far. */
    private fun GardenClouds.hidden(rows: List<Int>, x: Int, y: Int, first: Float, gone: Float): Float {
        val near = at.indices.mapNotNull { n ->
            val it = pictures[at[n][0]]
            val (left, top) = column(n, first, gone).roundToInt() - it.foot[0] to rows[n] - it.foot[1]
            Triple(it, x - left, y - top).takeIf { _ -> x + 11 > left && x - 11 < left + it.wide && y + 11 > top && y - 11 < top + it.tall }
        }
        if (near.isEmpty()) return 0f
        return disc.count { (dx, dy) -> near.any { (it, i, j) -> (it.rows.getOrNull(j + dy)?.getOrNull(i + dx) ?: '.') != '.' } } / disc.size.toFloat()
    }

    @Test
    fun `as a garden opens no cloud is before the moon in a window of any size and wherever in the garden that is`() {
        for (garden in gardens) for (view in views) for (first in listOf(0, 137, 700, 1_500, garden.wide - view.columns).filter { it in 0..garden.wide - view.columns }) {
            val clouds = garden.behind.clouds!!
            val (x, y) = view.orb
            val rows = clouds.rows(view.sky, garden.line, y)
            val gone = clouds.opening(rows, view.orb, first.toFloat(), 0f)
            // And it stays so for a moment.
            for (after in 0..5) assertEquals(0f, clouds.hidden(rows, x, y, first.toFloat(), gone + after), "${view.columns} by ${view.rows} from $first on, after $gone and $after")
        }
    }

    @Test
    fun `later they hide no more than about a third of it`() {
        for (garden in gardens) for (view in views) {
            val clouds = garden.behind.clouds!!
            val (x, y) = view.orb
            val rows = clouds.rows(view.sky, garden.line, y)
            val most = (0..clouds.wide).maxOf { clouds.hidden(rows, x, y, 0f, it.toFloat()) }
            assertTrue(most <= 0.36f, "${view.columns} by ${view.rows}: $most")
        }
    }

    @Test
    fun `the sun is to be seen all the way down`() {
        for (garden in gardens) for (view in views) {
            val clouds = garden.behind.clouds!!
            // It begins at row 126 of the land.
            val from = 126 - (garden.line - view.sky)
            val rows = clouds.rows(view.sky, garden.line, from, sinks = true)
            for (down in 0..74 step 2) {
                val most = (0..clouds.wide step 3).maxOf { clouds.hidden(rows, view.orb.first, from + down, 0f, it.toFloat()) }
                assertTrue(most <= 0.36f, "${view.columns} by ${view.rows}, $down down: $most")
            }
        }
    }

    @Test
    fun `they are spread over the sky and not all in one row`() {
        for (garden in gardens) {
            val clouds = garden.behind.clouds!!
            val rows = clouds.rows(189, garden.line, 62)
            assertTrue(rows.toSet().size > 15, "$rows")
            assertTrue(rows.count { it < 62 } > 5 && rows.count { it > 62 } > 5, "$rows")
            assertTrue(rows.zip(clouds.at).maxOf { (now, at) -> now - at[2] * 189 / 210 } <= 45)
            // Where neither the moon nor the sun is there each has the row the server gives it.
            assertEquals(clouds.at.indices.map { clouds.row(it, 189, 210) }, clouds.rows(189, 210))
        }
    }
}
