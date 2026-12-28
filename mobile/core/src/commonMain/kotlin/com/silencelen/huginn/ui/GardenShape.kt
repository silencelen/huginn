package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace

/*
 * What a thing in one of the garden's pictures looks like without what is behind it: the server paints all of it into one picture,
 * and says only in which box each thing is.
 */

/** A thing in a box of [wide] by [tall] of the picture's pixels, and which of those are its own. */
class GardenShape(val wide: Int, val tall: Int, private val own: BooleanArray) {
    fun has(x: Int, y: Int): Boolean = x in 0 until wide && y in 0 until tall && own[y * wide + x]

    /** So many pixels in a row, from column [x] of row [y] on: they are beside the thing, and may be outside of its box. */
    data class Run(val x: Int, val y: Int, val many: Int)

    /** A line all round it, one pixel wide. And [outer]: the next one round that. */
    val line: List<Run> by lazy { round(::has, 1) }
    val outer: List<Run> by lazy { round({ x, y -> has(x, y) || beside(::has, x, y) }, 2) }

    private fun round(has: (Int, Int) -> Boolean, by: Int): List<Run> = buildList {
        for (y in -by until tall + by) {
            var from: Int? = null
            for (x in -by..wide + by) {
                val on = x < wide + by && !has(x, y) && beside(has, x, y)
                if (on && from == null) from = x
                if (!on) { from?.let { add(Run(it, y, x - it)) }; from = null }
            }
        }
    }

    private fun beside(has: (Int, Int) -> Boolean, x: Int, y: Int) = has(x - 1, y) || has(x + 1, y) || has(x, y - 1) || has(x, y + 1)
}

/**
 * The thing at [place] of this picture. Whatever has a colour there is beside it as well, and can be come to from the edge of its box
 * over nothing else than such, is behind it. Null: nothing that could be a thing is left then, such as where another picture is put
 * over this one.
 */
fun GardenPicture.shapeOf(place: GardenPlace): GardenShape? {
    val (left, top) = place.x to place.y
    val (wide, high) = place.wide to place.tall
    if (wide <= 0 || high <= 0 || left < 0 || top < 0 || left + wide > this.wide || top + high > rows.size) return null
    // What stands beside it is not behind it.
    val others = places.filter { it != place && it.of != GardenPlace.FLOWER && it.x < left + wide + AROUND && it.x + it.wide > left - AROUND }
    fun behind(x: Int, y: Int): Char? = if (y !in rows.indices || others.any { x >= it.x && x < it.x + it.wide && y >= it.y && y < it.y + it.tall }) null else rows[y].getOrNull(x)
    val sides = ((left - AROUND until left) + (left + wide until left + wide + AROUND)).filter { it in 0 until this.wide }
    val beside = (top - ROWS until top + high + ROWS).map { y -> sides.mapNotNullTo(HashSet()) { behind(it, y) } }
    val over = HashSet<Char>()
    for (y in top - AROUND until top) for (x in left until left + wide) behind(x, y)?.let(over::add)
    val behind = List(high) { row -> HashSet<Char>().apply { for (n in 0..2 * ROWS) addAll(beside[row + n]); if (row < AROUND) addAll(over) } }

    val own = BooleanArray(wide * high) { true }
    val next = ArrayDeque<Int>()
    fun goes(x: Int, y: Int) {
        if (x !in 0 until wide || y !in 0 until high || !own[y * wide + x] || rows[top + y][left + x] !in behind[y]) return
        own[y * wide + x] = false
        next += y * wide + x
    }
    for (x in 0 until wide) { goes(x, 0); goes(x, high - 1) }
    for (y in 0 until high) { goes(0, y); goes(wide - 1, y) }
    while (next.isNotEmpty()) next.removeLast().let { val (x, y) = it % wide to it / wide; goes(x + 1, y); goes(x - 1, y); goes(x, y + 1); goes(x, y - 1) }

    // A tuft of grass beside it is none of it: only what is large enough.
    val pieces = own.pieces(wide, high)
    val most = pieces.maxOfOrNull { it.size } ?: 0
    if (most < wide * high * LEAST) return null
    val whole = BooleanArray(own.size)
    for (piece in pieces) if (piece.size >= most * PIECE) for (n in piece) whole[n] = true
    return GardenShape(wide, high, whole)
}

/** What hangs together in here, also by a corner. */
private fun BooleanArray.pieces(wide: Int, high: Int): List<List<Int>> {
    val seen = BooleanArray(size)
    return indices.mapNotNull { first ->
        if (!this[first] || seen[first]) return@mapNotNull null
        seen[first] = true
        val piece = arrayListOf(first)
        var at = 0
        while (at < piece.size) {
            val (x, y) = piece[at] % wide to piece[at] / wide
            at++
            for (b in maxOf(0, y - 1)..minOf(high - 1, y + 1)) for (a in maxOf(0, x - 1)..minOf(wide - 1, x + 1)) (b * wide + a).let { if (this[it] && !seen[it]) { seen[it] = true; piece += it } }
        }
        piece
    }
}

/** So many columns beside it and rows over it are looked at for what is behind it, and so many rows further up and down of each. */
private const val AROUND = 10
private const val ROWS = 6

/** A thing fills so much of its box at least, and a piece of it is so large beside the largest. */
private const val LEAST = 0.2f
private const val PIECE = 0.12f
