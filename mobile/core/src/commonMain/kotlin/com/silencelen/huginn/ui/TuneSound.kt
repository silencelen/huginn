package com.silencelen.huginn.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** How a tune sounds: [tail] is how many seconds a note rings on after its time. */
enum class TuneVoice(internal val tail: Double) {
    MUSIC_BOX(1.5), CONSOLE(0.03), FLUTE(0.12), GUITAR(1.2);

    companion object {
        /** The one a tune is meant for. A music box plays what a newer server calls by another name. */
        fun of(instrument: String): TuneVoice = when (instrument) { "console" -> CONSOLE; "flute" -> FLUTE; "guitar" -> GUITAR; else -> MUSIC_BOX }
    }
}

/**
 * A tune as sound: one channel of plain samples. Every device does the same sum, so a tune is the same one on all of
 * them, and nothing has to be fetched for it.
 */
object TuneSound {
    /** Samples to a second, and seconds to a sixteenth. */
    const val RATE = 22_050
    const val STEP = 0.118
    private const val ECHO = 0.13

    /** All of [bars], and what rings on after the last of them. */
    fun samples(bars: List<TuneBar>, voice: TuneVoice): ShortArray {
        if (bars.isEmpty()) return ShortArray(0)
        val out = DoubleArray(ceil((bars.maxOf { it.from + it.long } * STEP + voice.tail + ECHO + 0.02) * RATE).toInt())
        for (bar in bars) {
            val long = bar.long * STEP
            val note = DoubleArray(((long + voice.tail) * RATE).roundToInt())
            val hertz = 440 * 2.0.pow((bar.pitch - 69) / 12.0)
            when (voice) {
                TuneVoice.MUSIC_BOX -> note.musicBox(hertz)
                TuneVoice.CONSOLE -> note.console(hertz, long)
                TuneVoice.FLUTE -> note.flute(hertz, long)
                TuneVoice.GUITAR -> note.guitar(hertz)
            }
            val first = (bar.from * STEP * RATE).roundToInt()
            for (i in 0 until min(note.size, out.size - first)) out[first + i] += note[i]
        }
        // A small room round it.
        val back = (ECHO * RATE).roundToInt()
        for (i in out.lastIndex downTo back) out[i] += 0.16 * out[i - back]
        val peak = out.maxOf { abs(it) }.takeIf { it > 0 } ?: 1.0
        return ShortArray(out.size) { (out[it] * 0.7 / peak * Short.MAX_VALUE).roundToInt().toShort() }
    }

    /** A steel tooth that is plucked, an octave up: its own overtones, each dying sooner than the one below. */
    private fun DoubleArray.musicBox(hertz: Double) {
        swing(2 * hertz, 1.0, dies = 3.0)
        swing(2 * hertz * 2.756, 0.26, dies = 9.0)
        swing(2 * hertz * 5.404, 0.1, dies = 20.0)
        rise(0.002)
    }

    /** A pulse a quarter wide, of no more overtones than can be heard here. */
    private fun DoubleArray.console(hertz: Double, long: Double) {
        var k = 1
        while (k * hertz < 9_000 && k < 24) { swing(k * hertz, sin(PI * k * 0.25) / k, turned = PI / 2); k++ }
        rise(0.004)
        val held = long * 0.86
        for (i in indices) {
            val t = i.toDouble() / RATE
            this[i] *= 0.8 * if (t < held) 1 - 0.45 * (t / long) else (0.61 * (1 - (t - held) / (long * 0.14 + 0.03))).coerceAtLeast(0.0)
        }
    }

    /** Slow to begin, with a tremble once it stands, and a little breath. */
    private fun DoubleArray.flute(hertz: Double, long: Double) {
        for (i in indices) {
            val t = i.toDouble() / RATE
            val p = 2 * PI * hertz * t + 0.045 * (hertz / 440) * min(1.0, t / 0.4) * sin(2 * PI * 5.2 * t)
            val breath = 0.025 * sin(t * 9301.7 + 3 * sin(t * 7411.3))
            this[i] = (sin(p) + 0.22 * sin(2 * p) + 0.07 * sin(3 * p) + breath) * if (t < long) 1.0 else (1 - (t - long) / 0.12).coerceAtLeast(0.0)
        }
        rise(0.05)
    }

    /** A string that is plucked a little beside its middle: the higher its overtones the sooner they are gone, and it is stiff, so that they are a trace too high. */
    private fun DoubleArray.guitar(hertz: Double) {
        var k = 1
        while (k <= 14 && k * hertz < 8_000) {
            swing(k * hertz * sqrt(1 + 0.0003 * k * k), sin(PI * k * 0.22) / k.toDouble().pow(1.25), dies = 1.7 + 0.75 * k)
            k++
        }
        // The wood of it.
        swing(104.0, 0.12, dies = 26.0)
        rise(0.0025)
    }

    /** Adds a tone of [hertz], this [loud], that gets quieter as fast as it [dies]: one turn after the other, without a sine for each sample. */
    private fun DoubleArray.swing(hertz: Double, loud: Double, dies: Double = 0.0, turned: Double = 0.0) {
        val less = exp(-dies / RATE)
        val turn = 2 * PI * hertz / RATE
        val (dc, ds) = less * cos(turn) to less * sin(turn)
        var c = loud * cos(turned)
        var s = loud * sin(turned)
        for (i in indices) {
            this[i] += s
            val next = s * dc + c * ds
            c = c * dc - s * ds
            s = next
        }
    }

    /** It is not there at once, but after so many [seconds]. */
    private fun DoubleArray.rise(seconds: Double) {
        for (i in 0 until min(size, ceil(seconds * RATE).toInt())) this[i] *= min(1.0, i / (seconds * RATE))
    }
}

/** What a device plays sound with. */
interface TunePlayer {
    /** Plays [samples] ([TuneSound.RATE] of them a second), from now on. It may take a moment. Null: nothing can be heard here just now. */
    fun play(samples: ShortArray): TuneRun?
}

/** A tune that is on its way. */
interface TuneRun {
    /** How many samples have been heard. Null: that was all, or it has been stopped. */
    fun heard(): Int?
    fun stop()
}
