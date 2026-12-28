package com.silencelen.huginn.ui

import com.silencelen.huginn.ui.TuneSound.RATE
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * What the buddy sounds like when it is petted: it purrs, or it hums the beginning of a tune. It is made as [TuneSound]
 * makes a tune, one channel of plain samples, and is the same on every device.
 */
object VoiceSound {
    /** It hums a little slower than a tune is played: seconds to a sixteenth. */
    const val STEP = TuneSound.STEP * 1.15

    /** A moment of quiet before the first note, in seconds, and how long the last one takes to go. */
    const val FIRST = 0.02
    private const val LAST = 0.25

    private const val ECHO = 0.09
    private const val LOUD = 0.5
    private const val TAU = 2 * PI

    /** [seconds] of what [at] says at each moment, in a small room, and as loud as the other. */
    private inline fun made(seconds: Double, at: (Double) -> Double): ShortArray {
        val out = DoubleArray(ceil((seconds + 2 * ECHO) * RATE).toInt())
        for (i in 0 until (seconds * RATE).toInt()) out[i] = at(i.toDouble() / RATE)
        val back = (ECHO * RATE).roundToInt()
        for (i in out.lastIndex downTo back) out[i] += 0.14 * out[i - back]
        val peak = out.maxOf { abs(it) }.takeIf { it > 0 } ?: 1.0
        // A half goes away from nothing on both sides, so that the loudest is as loud whichever side it is on.
        return ShortArray(out.size) { val v = (abs(out[it]) * LOUD / peak * Short.MAX_VALUE).roundToInt(); (if (out[it] < 0) -v else v).toShort() }
    }

    /** A breath: when it begins and how long it takes, how many beats a second there are in it, and how high they are. */
    private class Breath(val from: Double, val long: Double, val beats: Int, val high: Double)

    /** What rings in each beat, how loud, and how soon that is over. A phone cannot play the lowest of a real purr. */
    private class Ring(val hertz: Double, val loud: Double, val dies: Double)

    /** In, and out, and in again, in as many ways as it has. */
    private val PURRING = listOf(
        listOf(Breath(0.02, 0.82, 27, 1.08), Breath(0.92, 1.0, 23, 0.94), Breath(2.02, 0.86, 27, 1.06)),
        listOf(Breath(0.02, 0.98, 24, 0.97), Breath(1.08, 0.8, 28, 1.1), Breath(1.96, 0.94, 23, 0.92)),
        listOf(Breath(0.02, 0.7, 29, 1.13), Breath(0.8, 1.14, 22, 0.9), Breath(2.02, 0.88, 26, 1.03)),
    )
    val PURRS = PURRING.size

    /** Whoever pets it hears it at once: so soon it is as loud as it gets, in seconds. */
    private const val AT_ONCE = 0.035

    /** A purr, by its number: they take equally long. */
    fun purr(which: Int = 0): ShortArray {
        val breaths = PURRING[which]
        val rings = listOf(Ring(172.0, 0.9, 16.0), Ring(344.0, 0.75, 20.0), Ring(610.0, 0.5, 26.0), Ring(905.0, 0.28, 34.0))
        return made(2.95) { t ->
            val breath = breaths.firstOrNull { t >= it.from && t < it.from + it.long } ?: return@made 0.0
            val u = t - breath.from
            val beat = u % (1.0 / breath.beats)
            val rung = rings.sumOf { it.loud * exp(-it.dies * beat) * sin(TAU * it.hertz * breath.high * beat) }
            val air = 0.1 * sin(u * 9301.7 + 3 * sin(u * 7411.3)) * exp(-30 * beat)
            val drawn = if (breath === breaths[0] && u < breath.long / 2) min(1.0, u / AT_ONCE) else sin(PI * u / breath.long).coerceAtLeast(0.0).pow(0.7)
            drawn * min(1.0, beat / 0.002) * (rung + air)
        }
    }

    /** [bars] with a closed mouth, in whole octaves as near to its own voice as they come: it slides from one note to the next. */
    fun hum(bars: List<TuneBar>): ShortArray {
        if (bars.isEmpty()) return ShortArray(0)
        val mean = bars.sumOf { it.pitch * it.long }.toDouble() / bars.sumOf { it.long }
        val octaves = 12 * ((ITS_OWN - mean) / 12).roundToInt()
        val hertz = bars.map { 440 * 2.0.pow((it.pitch + octaves - 69) / 12.0) }
        fun from(i: Int) = FIRST + bars[i].from * STEP
        fun to(i: Int) = from(i) + bars[i].long * STEP
        val end = to(bars.lastIndex)
        var i = 0
        var turns = 0.0
        var loud = 0.0
        return made(end + LAST) { t ->
            while (i < bars.lastIndex && t >= from(i + 1)) i++
            val u = t - from(i)
            // Over a rest it begins anew, and there is nothing to slide from.
            val was = if (i > 0 && bars[i - 1].from + bars[i - 1].long == bars[i].from) hertz[i - 1] else hertz[i]
            val now = was + (hertz[i] - was) * min(1.0, u.coerceAtLeast(0.0) / 0.05)
            turns += now * (1 + 0.007 * min(1.0, u.coerceAtLeast(0.0) / 0.25) * sin(TAU * 5.4 * t)) / RATE
            val sounds = when {
                t < FIRST -> 0.0
                i == bars.lastIndex -> (1 - (t - to(i) + 0.12).coerceAtLeast(0.0) / 0.32).coerceIn(0.0, 1.0)
                t < to(i) -> 1.0
                else -> 0.0
            }
            // Each note begins a little softer. It opens and closes its mouth in a moment, not at once.
            loud += (sounds * (0.72 + 0.28 * min(1.0, u.coerceAtLeast(0.0) / 0.06)) - loud) / (0.02 * RATE)
            loud * (sin(TAU * turns) + 0.34 * sin(2 * TAU * turns) + 0.1 * sin(3 * TAU * turns))
        }
    }

    /** A hum as it is played: a plain tone is louder to the ear than a purr with the same peaks. */
    fun softly(hum: ShortArray): ShortArray = ShortArray(hum.size) { (hum[it] * SOFTLY).roundToInt().toShort() }
    private const val SOFTLY = 0.4

    /** Its voice is about here: the E over the middle C. */
    private const val ITS_OWN = 64.0
}
