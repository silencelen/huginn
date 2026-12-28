package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Where the woods end. In the land's picture their trees go on up to its first row, and whoever is among them sees no
 * end of them. Whoever has all of the land before them does: there they close in one round top of leaves, which are
 * those of the picture itself, so that they are green, or red, or full of snow with all the others.
 *
 * @property from its first column in the land
 * @property over for each of its columns from there on, so many rows of leaves there are over the picture
 * @property under and down to this row of it, so that nobody sees where the picture ends. Less than nothing: they end over it already
 * @property leaves where there is nothing but leaves in the picture: as tall as this top is where it is tallest
 */
class GardenTreetops internal constructor(val from: Int, val over: IntArray, val under: IntArray, val leaves: GardenPlace) {
    val high: Int = over.max()
    val low: Int = under.max()
}

/** The top of the woods in this land. Null: there are none, or it is all in one picture with its sky. */
fun GardenPicture.treetops(): GardenTreetops? {
    if (behind == null) return null
    val woods = rows.firstOrNull()?.longest { it.toString() in palette } ?: return null
    val wide = woods.last - woods.first + 1
    if (wide < LEAST) return null
    val from = woods.first - ASIDE
    val over = IntArray(wide + 2 * ASIDE) { Int.MIN_VALUE }
    val under = IntArray(over.size) { Int.MIN_VALUE }
    // One round of leaves beside the other, those in the middle higher up.
    val many = (wide / 30f).roundToInt().coerceAtLeast(3)
    for (n in 0..many) {
        val r = 17 + n * 7 % 5 * 2.5f
        val x = woods.first + 8 + (wide - 16f) * n / many
        val out = 2f * n / many - 1
        val y = 35 * sqrt((1 - out * out).coerceAtLeast(0f)) - 2 + n * 3 % 4 * 2
        for (at in ceil(x - r).toInt()..floor(x + r).toInt()) {
            val k = at - from
            if (k !in over.indices) continue
            val half = sqrt((r * r - (at - x) * (at - x)).coerceAtLeast(0f)) * 0.85f
            over[k] = maxOf(over[k], (y + half).roundToInt())
            under[k] = maxOf(under[k], (half - y).roundToInt())
        }
    }
    // And boughs that hang down over the row in which the picture ends.
    for (at in woods) {
        val out = ((at - woods.first) % BOUGH - BOUGH / 2) / (BOUGH / 2 + 2f)
        under[at - from] = (sqrt(1 - out * out) * (7 + (at - woods.first) / BOUGH * 5 % 4 * 3)).roundToInt()
    }
    for (k in over.indices) if (over[k] == Int.MIN_VALUE) { over[k] = 0; under[k] = 0 }
    val leaves = GardenPlace(x = woods.first + 4, y = 2, wide = 100, tall = over.max() + under.max())
    return GardenTreetops(from, over, under, leaves).takeIf { leaves.y + leaves.tall <= line }
}

/** The longest stretch of letters that are [such]. */
private fun String.longest(such: (Char) -> Boolean): IntRange? {
    var best: IntRange? = null
    var from = -1
    for (at in 0..length) {
        val on = at < length && such(this[at])
        if (on && from < 0) from = at
        if (!on && from >= 0) { if (at - from > (best?.count() ?: 0)) best = from until at; from = -1 }
    }
    return best
}

/** Woods are no narrower than this: a mast that goes up to the first row has no leaves. */
private const val LEAST = 120
private const val ASIDE = 20
private const val BOUGH = 26
