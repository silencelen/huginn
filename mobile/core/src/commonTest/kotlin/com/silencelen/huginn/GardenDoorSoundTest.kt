package com.silencelen.huginn

import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenLand
import com.silencelen.huginn.ui.GardenSound
import com.silencelen.huginn.ui.TuneSound.RATE
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is heard of the garden for two ears, and what becomes of it behind a door. */
class GardenDoorSoundTest {
    private val storm = GardenAround(mapOf(GardenLand.SEA to 1f), weather = "storm")
    private val hills = GardenAround(mapOf(GardenLand.HOME to 1f))
    private val rain = hills.copy(weather = "rain")
    private val room = GardenAround()

    /** So many seconds of it for both ears: [beyond] is what is outside of the room they are in. */
    private fun heard(seconds: Double, beyond: (Double) -> GardenAround?, around: (Double) -> GardenAround?): Array<DoubleArray> {
        var n = 0
        val sound = GardenSound(5, { beyond(n / RATE.toDouble()) }) { around(n / RATE.toDouble()) }.wide
        assertEquals(2, sound.channels)
        val all = Array(2) { DoubleArray((seconds * RATE).toInt()) }
        val some = ShortArray(2 * 200)
        while (n < all[0].size) {
            sound.next(some)
            for (i in 0 until 200) for (ear in 0..1) if (n + i < all[ear].size) all[ear][n + i] = some[2 * i + ear].toDouble()
            n += 200
        }
        return all
    }

    /** In decibels, and only of what is [high] where that is asked for. */
    private fun Array<DoubleArray>.loud(from: Double, to: Double, high: Boolean = false): Double {
        var sum = 1e-9
        val (a, b) = (from * RATE).toInt() to (to * RATE).toInt()
        for (ear in this) for (i in max(a, 1) until b) (if (high) (ear[i] - ear[i - 1]) else ear[i]).let { sum += it * it }
        return 10 * log10(sum / (2 * (b - a)))
    }

    @Test
    fun `at a door the outside melts into the inside and is not cut off`() {
        val at = 3.0
        val all = heard(8.0, { t -> storm.takeIf { t >= at } }) { t -> if (t < at) storm else room }
        val (out, inside) = all.loud(1.0, at) to all.loud(5.0, 8.0)
        // What is high in it stays outside: by that it can be told how far the door has shut.
        val (sharp, dull) = all.loud(1.0, at, high = true) to all.loud(5.0, 8.0, high = true)
        val parts = (0 until 10).map { all.loud(at + it * 0.1, at + (it + 1) * 0.1) }
        val high = (0 until 10).map { all.loud(at + it * 0.1, at + (it + 1) * 0.1, high = true) }
        val said = "$out and $sharp outside, $inside and $dull behind the door, and between them $parts and $high"
        assertTrue(out - inside > 2 && sharp - dull > 12, said)
        // The door opens first, and for as long as that takes nothing changes. A little later most of it is there still, and then it is gone.
        assertTrue(high.take(2).all { abs(it - sharp) < 4 } && high[3] > sharp - 6 && high[9] < dull + 4, said)
        assertTrue(high.subList(2, 8).zipWithNext().all { (a, b) -> b < a + 2 }, said)
        // Nowhere is there a hole.
        assertTrue(parts.all { it > inside - 6 }, said)
        // And out again.
        val back = heard(6.0, { t -> storm.takeIf { t < at } }) { t -> if (t < at) room else storm }
        val comes = (0 until 10).map { back.loud(at + it * 0.1, at + (it + 1) * 0.1, high = true) }
        assertTrue(comes[0] < dull + 4 && comes[4] in dull + 4..sharp - 1 && comes[9] > sharp - 4, "$comes")
    }

    @Test
    fun `behind a door the outside is dull and the rain is on the roof`() {
        val (open, shut) = heard(12.0, { null }) { storm } to heard(12.0, { storm }) { room }
        fun Array<DoubleArray>.sharp() = loud(1.0, 12.0, high = true) - loud(1.0, 12.0)
        assertTrue(open.sharp() - shut.sharp() > 5, "${open.sharp()} outside, ${shut.sharp()} inside")
        // The hills are hardly heard in there, and rain is.
        val (dry, wet) = heard(20.0, { hills }) { room } to heard(20.0, { rain }) { room }
        assertTrue(wet.loud(1.0, 20.0) - dry.loud(1.0, 20.0) > 4, "${wet.loud(1.0, 20.0)} and ${dry.loud(1.0, 20.0)}")
    }

    @Test
    fun `whoever is in a room from the beginning has not come through its door`() {
        val all = heard(6.0, { storm }) { room }
        assertTrue(abs(all.loud(0.1, 1.0) - all.loud(3.0, 6.0)) < 5, "${all.loud(0.1, 1.0)}, and later ${all.loud(3.0, 6.0)}")
    }

    @Test
    fun `each ear hears something else of it and both of it are one garden`() {
        for (on in listOf(hills, storm, hills.copy(night = true))) {
            val (left, right) = heard(20.0, { null }) { on }
            fun of(x: DoubleArray, y: DoubleArray) = x.indices.sumOf { x[it] * y[it] }
            val alike = of(left, right) / kotlin.math.sqrt(of(left, left) * of(right, right))
            assertTrue(alike < 0.97, "$on: $alike")
            assertTrue(abs(10 * log10(of(left, left) / of(right, right))) < 4, "$on")
        }
    }
}
