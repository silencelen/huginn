package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.ui.TuneBar
import com.silencelen.huginn.ui.TuneSound
import com.silencelen.huginn.ui.VoiceSound
import com.silencelen.huginn.ui.hummed
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the buddy sounds like: what is made for that, and not how it is to the ear. */
class VoiceSoundTest {
    private fun ShortArray.loud(from: Double, to: Double): Double =
        slice((from * TuneSound.RATE).toInt() until (to * TuneSound.RATE).toInt().coerceAtMost(size)).let { some -> sqrt(some.sumOf { it.toDouble() * it } / some.size) }
    /** How high it is there, by how often it comes up through the middle. */
    private fun ShortArray.hertz(from: Double, to: Double): Double {
        val some = slice((from * TuneSound.RATE).toInt() until (to * TuneSound.RATE).toInt())
        return some.zipWithNext().count { (a, b) -> a < 0 && b >= 0 } / (to - from)
    }

    @Test
    fun it_purrs_in_and_out_and_in_again() {
        val purr = VoiceSound.purr()
        assertTrue(purr.size / TuneSound.RATE.toDouble() in 2.9..3.3, "${purr.size}")
        assertEquals((0.5 * Short.MAX_VALUE).roundToInt(), purr.maxOf { abs(it.toInt()) }, "half as loud as there is")
        // Three breaths, and hardly anything between them.
        val breaths = listOf(purr.loud(0.25, 0.65), purr.loud(1.2, 1.7), purr.loud(2.3, 2.7))
        val between = listOf(purr.loud(0.0, 0.02), purr.loud(1.94, 2.0), purr.loud(3.05, 3.12))
        assertTrue(breaths.min() > 4 * between.max(), "$breaths $between")
        assertTrue(purr.takeLast(TuneSound.RATE / 100).all { abs(it.toInt()) < 100 })
        // It beats: 23 times a second it is loud, and then less so.
        val beats = (0 until 40).map { purr.loud(1.2 + it / 92.0, 1.2 + (it + 1) / 92.0) }
        assertTrue(beats.chunked(4).all { it.max() > 1.35 * it.min() }, "$beats")
    }

    @Test
    fun it_hums_the_notes_near_its_own_voice() {
        // Far up on a music box: E5, G5, a rest and a long C5. Hummed, an octave below.
        val bars = listOf(TuneBar(0, 4, 76), TuneBar(4, 4, 79), TuneBar(10, 6, 72))
        val hum = VoiceSound.hum(bars)
        fun at(bar: TuneBar, part: Double) = VoiceSound.FIRST + (bar.from + bar.long * part) * VoiceSound.STEP
        for ((bar, hertz) in bars.zip(listOf(329.6, 392.0, 261.6))) {
            val heard = hum.hertz(at(bar, 0.35), at(bar, 0.95))
            assertTrue(abs(heard - hertz) < hertz * 0.03, "$bar: $heard instead of $hertz")
        }
        assertTrue(hum.loud(at(TuneBar(8, 2, 0), 0.55), at(TuneBar(8, 2, 0), 0.95)) < 0.2 * hum.loud(at(bars[0], 0.4), at(bars[0], 0.9)), "over a rest it is quiet")
        assertEquals((0.5 * Short.MAX_VALUE).roundToInt(), hum.maxOf { abs(it.toInt()) })
        assertTrue(hum.takeLast(TuneSound.RATE / 100).all { abs(it.toInt()) < 300 }, "${hum.takeLast(4)}")
        assertTrue(hum.size / TuneSound.RATE.toDouble() - 16 * VoiceSound.STEP in 0.2..0.6)
        // No sample is far from the one before it: that would be a crack.
        assertTrue(hum.toList().zipWithNext().all { (a, b) -> abs(a - b) < 3_500 }, "${hum.toList().zipWithNext().maxOf { (a, b) -> abs(a - b) }}")
    }

    /** What is as sharp as a tick between these, in seconds: the third difference of the samples leaves hardly anything of a note. */
    private fun ShortArray.sharp(from: Double, to: Double): Int =
        ((from * TuneSound.RATE).toInt().coerceAtLeast(3) until (to * TuneSound.RATE).toInt().coerceAtMost(size)).maxOf { abs(this[it] - 3 * this[it - 1] + 3 * this[it - 2] - this[it - 3]) }

    @Test
    fun one_hummed_note_goes_over_into_the_next_without_a_tick() {
        val bars = listOf(TuneBar(0, 4, 64), TuneBar(4, 4, 67), TuneBar(8, 4, 69), TuneBar(12, 4, 62))
        val hum = VoiceSound.hum(bars)
        fun at(bar: TuneBar, part: Double) = VoiceSound.FIRST + (bar.from + bar.long * part) * VoiceSound.STEP
        val within = bars.maxOf { hum.sharp(at(it, 0.4), at(it, 0.9)) }
        for (bar in bars.drop(1)) assertTrue(hum.sharp(at(bar, 0.0) - 0.004, at(bar, 0.0) + 0.004) < 1.6 * within, "$bar: ${hum.sharp(at(bar, 0.0) - 0.004, at(bar, 0.0) + 0.004)} where they meet, and $within within them")
    }

    @Test
    fun a_purr_is_there_as_soon_as_it_is_petted() {
        for (which in 0 until VoiceSound.PURRS) {
            val purr = VoiceSound.purr(which)
            assertTrue(purr.loud(0.02, 0.09) > 0.5 * purr.loud(0.25, 0.65), "$which: ${purr.loud(0.02, 0.09)}, and then ${purr.loud(0.25, 0.65)}")
        }
    }

    @Test
    fun no_purr_is_quite_like_another() {
        val all = List(VoiceSound.PURRS) { VoiceSound.purr(it) }
        assertTrue(all.size >= 3)
        assertEquals(1, all.map { it.size }.toSet().size, "one takes as long as another")
        for (purr in all) assertEquals((0.5 * Short.MAX_VALUE).roundToInt(), purr.maxOf { abs(it.toInt()) })
        for (i in all.indices) for (j in 0 until i) {
            val (a, b) = all[i] to all[j]
            val alike = a.indices.sumOf { a[it].toDouble() * b[it] } / sqrt(a.sumOf { it.toDouble() * it } * b.sumOf { it.toDouble() * it })
            assertTrue(abs(alike) < 0.6, "$i and $j are alike: $alike")
        }
    }

    @Test
    fun a_hum_as_it_is_played_is_no_louder_than_a_purr() {
        val hum = VoiceSound.softly(VoiceSound.hum(listOf(TuneBar(0, 4, 64), TuneBar(4, 4, 67), TuneBar(8, 8, 69))))
        val purr = VoiceSound.purr()
        assertTrue(hum.loud(0.1, 1.5) < purr.loud(0.25, 0.65), "${hum.loud(0.1, 1.5)} beside ${purr.loud(0.25, 0.65)}")
        assertTrue(hum.loud(0.1, 1.5) > 0.3 * purr.loud(0.25, 0.65), "and still to be heard")
    }

    @Test
    fun nothing_to_hum_is_no_sound() {
        assertEquals(0, VoiceSound.hum(emptyList()).size)
        assertEquals(emptyList(), Buddy(name = "Skaii").hummed())
        val notes = listOf(listOf(JsonPrimitive("C4"), JsonPrimitive(2)), listOf(JsonNull, JsonPrimitive(2)), listOf(JsonPrimitive("E4"), JsonPrimitive(4)))
        assertEquals(listOf(TuneBar(0, 2, 60), TuneBar(4, 4, 64)), Buddy(name = "Skaii", hums = notes).hummed())
    }
}
