package com.silencelen.huginn

import com.silencelen.huginn.ui.TuneBar
import com.silencelen.huginn.ui.TuneSound
import com.silencelen.huginn.ui.TuneVoice
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TuneSoundTest {
    /** E5, G5, a rest, a long C sharp and a short B flat. */
    private val tune = listOf(TuneBar(0, 2, 76), TuneBar(2, 2, 79), TuneBar(6, 4, 61), TuneBar(10, 1, 82))

    /** What was heard when the voice was chosen, at some places of it. */
    private val chosen = mapOf(
        TuneVoice.MUSIC_BOX to mapOf(40 to 5986, 700 to -7593, 1500 to -9825, 2700 to 2856, 5400 to -6496, 6000 to -13962, 9000 to -125, 12000 to 6057, 15600 to 2866, 20000 to 10833, 26000 to 2722, 28500 to -8405),
        TuneVoice.CONSOLE to mapOf(40 to -2019, 700 to 16800, 1500 to -6002, 2700 to -3743, 5400 to 13831, 6000 to -5694, 9000 to 12990, 12000 to -573, 15600 to 0, 20000 to -4397, 26000 to -1749, 28500 to 8081),
        TuneVoice.FLUTE to mapOf(40 to 482, 700 to -5181, 1500 to -12862, 2700 to -10667, 5400 to 278, 6000 to 9853, 9000 to -3250, 12000 to -4120, 15600 to -178, 20000 to 15710, 26000 to -5914, 28500 to -10706),
        TuneVoice.GUITAR to mapOf(40 to 6785, 700 to -8206, 1500 to -13308, 2700 to -8028, 5400 to -6195, 6000 to 5830, 9000 to 5760, 12000 to -7567, 15600 to -3674, 20000 to 8556, 26000 to -716, 28500 to -1099),
    )

    @Test fun it_sounds_as_it_did_when_it_was_chosen() {
        for ((voice, some) in chosen) {
            val made = TuneSound.samples(tune, voice)
            for ((at, was) in some) assertTrue(abs(made[at] - was) <= 2, "$voice, sample $at: ${made[at]}, and it was $was")
        }
    }

    @Test fun it_is_never_louder_than_it_should_be_and_ends_in_silence() {
        val high = List(64) { TuneBar(it * 8, 8, 40 + it) }
        for (voice in TuneVoice.entries) {
            val made = TuneSound.samples(high, voice)
            assertEquals((0.7 * Short.MAX_VALUE).roundToInt(), made.maxOf { abs(it.toInt()) }, "$voice")
            assertTrue(made.takeLast(TuneSound.RATE / 100).all { abs(it.toInt()) < 250 }, "$voice ends with ${made.takeLast(3)}")
        }
    }

    /** A string or a tooth rings on where the time of its note is over, and a steady voice does not. */
    @Test fun a_note_whose_time_is_over_is_not_cut_off() {
        for (voice in listOf(TuneVoice.MUSIC_BOX, TuneVoice.GUITAR)) for (pitch in listOf(48, 64, 79)) {
            val all = TuneSound.samples(listOf(TuneBar(0, 1, pitch)), voice)
            // Without the small room round it there is only that note.
            val dry = DoubleArray(all.size)
            val back = (0.13 * TuneSound.RATE).roundToInt()
            for (i in dry.indices) dry[i] = all[i] - if (i < back) 0.0 else 0.16 * dry[i - back]
            val ends = ((TuneSound.STEP + voice.tail) * TuneSound.RATE).roundToInt()
            fun most(from: Double, to: Double) = (ends - (from * TuneSound.RATE).toInt() until ends - (to * TuneSound.RATE).toInt()).maxOf { abs(dry[it]) }
            assertTrue(most(0.04, 0.02) > 60, "$voice $pitch rings still: ${most(0.04, 0.02)}")
            assertTrue(most(0.001, 0.0) < 0.05 * most(0.04, 0.02) + 3, "$voice $pitch: ${most(0.001, 0.0)} at its end, and ${most(0.04, 0.02)} shortly before that")
        }
    }

    @Test fun nothing_to_play_is_no_sound() = assertEquals(0, TuneSound.samples(emptyList(), TuneVoice.FLUTE).size)

    @Test fun a_tune_sounds_on_what_it_was_made_for() =
        assertEquals(listOf(TuneVoice.MUSIC_BOX, TuneVoice.CONSOLE, TuneVoice.FLUTE, TuneVoice.GUITAR, TuneVoice.MUSIC_BOX, TuneVoice.MUSIC_BOX), listOf("music box", "console", "flute", "guitar", "", "harp").map(TuneVoice::of))
}
