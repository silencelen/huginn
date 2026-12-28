package com.silencelen.huginn

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.GardenShape
import com.silencelen.huginn.ui.shapeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GardenShapeTest {
    /** A sky of two colours over grass, 40 columns wide, with [things] in it from column 14 of row 4 on. */
    private fun picture(vararg things: String, places: List<GardenPlace> = emptyList()): GardenPicture {
        val rows = List(24) { y -> CharArray(40) { x -> if (y < 14) (if ((x + y) % 3 == 0) 's' else 'S') else if ((x * 7 + y) % 5 == 0) 'g' else 'G' } }
        things.forEachIndexed { y, row -> row.forEachIndexed { x, c -> if (c != ' ') rows[4 + y][14 + x] = c } }
        return GardenPicture(key = "p", wide = 40, tall = 24, places = places, rows = rows.map { it.concatToString() })
    }

    private val house = arrayOf("    r    ", "   rrr   ", "  rrrrr  ", " rrrrrrr ", " wwwwwww ", " wSwwwSw ", " wwwwwww ", " wwwdwww ", " wwwdwww ", " wwwdwww ", " wwwdwww ", " wwwdwww ")
    private val place = GardenPlace(of = GardenPlace.HOUSE, x = 14, y = 4, wide = 9, tall = 12)
    private fun GardenShape.rows() = List(tall) { y -> (0 until wide).joinToString("") { if (has(it, y)) "#" else "." } }

    @Test
    fun `a house is what is neither sky nor grass, with its windows, though the sky is seen in those`() {
        val shape = picture(*house).shapeOf(place)!!
        assertEquals(listOf("....#....", "...###...", "..#####..", ".#######.") + List(8) { ".#######." }, shape.rows())
    }

    @Test
    fun `the line goes all round it and is never on it, and the next one goes round that`() {
        val shape = picture(*house).shapeOf(place)!!
        val line = shape.line.flatMap { run -> (run.x until run.x + run.many).map { it to run.y } }
        val outer = shape.outer.flatMap { run -> (run.x until run.x + run.many).map { it to run.y } }
        assertTrue(line.none { (x, y) -> shape.has(x, y) } && outer.none { (x, y) -> shape.has(x, y) || x to y in line })
        for (y in 0 until shape.tall) for (x in 0 until shape.wide) if (shape.has(x, y)) {
            for (it in listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)) assertTrue(shape.has(it.first, it.second) || it in line, "$x,$y")
        }
        assertTrue(4 to -1 in line && 4 to -2 in outer, "over the tip of its roof, outside of its box")
        assertEquals(line.size, line.toSet().size)
    }

    @Test
    fun `what stands right beside it is not taken for what is behind it`() {
        val book = GardenPlace(of = GardenPlace.WORK, id = "a", x = 14, y = 4, wide = 4, tall = 8)
        val next = GardenPlace(of = GardenPlace.WORK, id = "b", x = 18, y = 4, wide = 4, tall = 8)
        val shelf = picture(*Array(8) { "abbaabba" }, places = listOf(book, next))
        assertEquals(List(8) { "####" }, shelf.shapeOf(book)!!.rows())
        assertEquals(List(8) { "####" }, shelf.shapeOf(next)!!.rows())
    }

    @Test
    fun `a tuft beside it is none of it, and where there is no thing there is no shape`() {
        val shape = picture(*house.mapIndexed { y, row -> if (y == 11) "t" + row.drop(1) else row }.toTypedArray()).shapeOf(place)!!
        assertTrue(shape.has(1, 11) && shape.has(0, 11), "it hangs together with that")
        val apart = picture(*house.mapIndexed { y, row -> if (y == 1) "t" + row.drop(1) else row }.toTypedArray()).shapeOf(place)!!
        assertTrue(!apart.has(0, 1))
        assertNull(picture().shapeOf(place))
        assertNull(picture(*house).shapeOf(place.copy(x = 35)), "it is not in this picture")
        assertNull(GardenPicture(wide = 40, tall = 24).shapeOf(place), "nor in one without anything in it")
    }
}
