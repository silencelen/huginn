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

    @Test
    fun nothing_to_hum_is_no_sound() {
        assertEquals(0, VoiceSound.hum(emptyList()).size)
        assertEquals(emptyList(), Buddy(name = "Skaii").hummed())
        val notes = listOf(listOf(JsonPrimitive("C4"), JsonPrimitive(2)), listOf(JsonNull, JsonPrimitive(2)), listOf(JsonPrimitive("E4"), JsonPrimitive(4)))
        assertEquals(listOf(TuneBar(0, 2, 60), TuneBar(4, 4, 64)), Buddy(name = "Skaii", hums = notes).hummed())
    }
}
