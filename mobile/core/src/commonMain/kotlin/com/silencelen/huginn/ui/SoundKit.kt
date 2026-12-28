package com.silencelen.huginn.ui

import com.silencelen.huginn.ui.TuneSound.RATE
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * What all the sounds of the garden are made of: chance, a band of it, what is lower than something, and a small room. Each of
 * them is the same sum on every device.
 */

internal const val TAU = 2 * PI

internal fun smooth(u: Double): Double { val v = u.coerceIn(0.0, 1.0); return v * v * (3 - 2 * v) }

internal fun mix(a: Double, b: Double, u: Double): Double = a + (b - a) * u

/** How many times a second a note swings, by its number on a piano: 69 is the A of 440. */
internal fun hertzOf(midi: Double): Double = 440 * 2.0.pow((midi - 69) / 12)

/** Chance that falls the same way each time. */
internal class Chance(seed: Int) {
    private var s = ((seed xor (seed ushr 15)) * -0x7a143595).let { it xor (it ushr 13) }
    fun any(): Int { s = s * 1664525 + 1013904223; return s xor (s ushr 16) }
    /** From -1 to 1. */
    fun noise(): Double { s = s * 1664525 + 1013904223; return s / 2147483648.0 }
    fun from(least: Double, most: Double): Double = least + (most - least) * (noise() + 1) / 2
    fun of(many: Int): Int = from(0.0, many.toDouble()).toInt().coerceAtMost(many - 1)
}

/** What is about so high of whatever goes in: the higher [q], the less of what is beside that. For so many samples a second. */
internal class Band(private val q: Double, private val rate: Int = RATE) {
    private var low = 0.0
    private var mid = 0.0
    private var k = 0.0
    fun to(hertz: Double): Band { k = 2 * sin(PI * min(hertz, rate / 6.5) / rate); return this }
    fun of(x: Double): Double { low += k * mid; mid += k * (x - low - mid / q); return mid }
}

/** What is lower than so many [hertz] of it. */
internal class Under(hertz: Double, private val rate: Int = RATE) {
    private var k = 1 - exp(-TAU * hertz / rate)
    private var y = 0.0
    fun of(x: Double): Double { y += k * (x - y); return y }
}

/**
 * A small sound, ready to be played: plain samples, [TuneSound.RATE] of them a second. With two [channels] there is one for the left
 * ear and one for the right in turn.
 */
class SmallSound(val samples: ShortArray, val channels: Int = 1) {
    /** How long it takes. */
    val ms: Long get() = samples.size / channels * 1_000L / RATE

    /** So much of that is heard: after it there is no three-hundredth of its loudest any more. */
    val audible: Long by lazy {
        val some = RATE / 100 * channels
        val loud = LongArray((samples.size + some - 1) / some) { n -> (n * some until minOf((n + 1) * some, samples.size)).sumOf { samples[it].toLong() * samples[it] } }
        val most = loud.maxOrNull() ?: 0
        minOf(ms, 10L * (loud.indexOfLast { it > 0 && it * HARDLY >= most } + 1))
    }

    /** What is on its right is on the left, and the other way round. */
    fun turned(): SmallSound = if (channels == 1) this else SmallSound(ShortArray(samples.size) { samples[it xor 1] }, 2)

    /** All of it for one ear. */
    fun mono(): ShortArray = if (channels == 1) samples else ShortArray(samples.size / channels) { i -> ((samples[2 * i] + samples[2 * i + 1]) / 2.0).roundToInt().toShort() }

    private companion object {
        /** So much less power than the loudest hundredth of a second of it has: fifty decibels. */
        const val HARDLY = 100_000
    }
}

/** [left] and [right] together, so loud at their loudest. */
internal fun levelled(left: DoubleArray, right: DoubleArray, lufs: Double): SmallSound {
    val loud = 10.0.pow((lufs - Loudness.loudest(left, right)) / 20)
    fun sample(x: Double): Short = (loud * x * Short.MAX_VALUE).coerceIn(-32_000.0, 32_000.0).roundToInt().toShort()
    val out = ShortArray(2 * left.size)
    for (i in left.indices) { out[2 * i] = sample(left[i]); out[2 * i + 1] = sample(right[i]) }
    return SmallSound(out, 2)
}

/** What has been made for one ear, so loud at its loudest. */
internal fun ShortArray.levelled(lufs: Double): ShortArray {
    if (isEmpty()) return this
    val x = DoubleArray(size) { this[it] / Short.MAX_VALUE.toDouble() }
    val both = levelled(x, x, lufs).samples
    return ShortArray(size) { both[2 * it] }
}

/**
 * Two ears that sounds are put into: when, how loud, and from where. It is worked with at twice the rate it is played at: what
 * is high in it is then as it should be, and no sum folds back into what can be heard.
 */
internal class Ears(val left: DoubleArray, val right: DoubleArray) {
    constructor(seconds: Double) : this(DoubleArray(many(seconds)), DoubleArray(many(seconds)))

    /** Puts [x] into it [at] so many seconds, so [loud], and from the left (-1) to the right (1). */
    fun put(x: DoubleArray, at: Double, loud: Double, pan: Double = 0.0): Ears {
        val (l, r) = sides(pan)
        val from = many(at)
        for (i in x.indices) { val j = from + i; if (j < 0 || j >= left.size) continue; left[j] += l * loud * x[i]; right[j] += r * loud * x[i] }
        return this
    }

    /** All of it a little more to one side. */
    fun aside(pan: Double): Ears {
        val (l, r) = sides(pan)
        for (i in left.indices) { left[i] *= l; right[i] *= r }
        return this
    }

    /** A room round it: a few early answers and a short soft tail, so much of it ([wet]), and [dull] so many hertz up. [size] 0.3 is a cupboard, 1 a room, 2.5 a valley. */
    fun room(size: Double, wet: Double, dull: Double): Ears {
        val (a, b) = Room(size, dull, FINE, 0) to Room(size, dull, FINE, 1)
        for (i in left.indices) { left[i] += wet * a.of(left[i]); right[i] += wet * b.of(right[i]) }
        return this
    }

    /** It ends in silence. */
    fun ends(seconds: Double = 0.03): Ears {
        val out = many(seconds)
        val last = left.lastIndex
        for (i in 0 until min(out, left.size)) { val g = smooth(i / out.toDouble()); left[last - i] *= g; right[last - i] *= g }
        return this
    }

    /** As it is played: every other sample, of what is low enough for that, and at its loudest as loud as that ([Loudness.loudest]). */
    fun played(lufs: Double): SmallSound {
        val l = DoubleArray(left.size / 2) { halved(left, 2 * it) }
        val r = DoubleArray(right.size / 2) { halved(right, 2 * it) }
        return levelled(l, r, lufs)
    }

    companion object {
        /** So many samples to a second while it is worked with. */
        const val FINE = 2 * RATE

        fun many(seconds: Double): Int = (seconds * FINE).roundToInt()

        /** How much of a sound goes to each side: from the middle all of it goes to both. */
        fun sides(pan: Double): Pair<Double, Double> = if (pan == 0.0) 1.0 to 1.0 else ((pan + 1) * PI / 4).let { cos(it) * SQRT2 to sin(it) * SQRT2 }
        private const val SQRT2 = 1.4142135623730951

        /** What is higher than half of the lower rate can carry is left out: every second one of these is nothing, but for the one in the middle. */
        private const val REACH = 31
        private val SIEVE = DoubleArray(REACH + 1) { n -> if (n == 0) 0.5 else if (n % 2 == 0) 0.0 else sin(PI * n / 2) / (PI * n) * (0.42 + 0.5 * cos(PI * n / (REACH + 1)) + 0.08 * cos(2 * PI * n / (REACH + 1))) }
        fun halved(x: DoubleArray, at: Int): Double {
            var y = SIEVE[0] * x[at]
            var n = 1
            while (n <= REACH) { y += SIEVE[n] * ((if (at >= n) x[at - n] else 0.0) + (if (at + n < x.size) x[at + n] else 0.0)); n += 2 }
            return y
        }
    }
}

/** What a room answers, for one [ear] of two: four ways it goes back and forth in it, and what blurs them. It goes on for as long as it is asked. */
internal class Room(size: Double, dull: Double, rate: Int, ear: Int) {
    private val back = min(0.86, 0.55 + 0.12 * size)
    private val ways = COMBS.map { DoubleArray(((it + ear * ASIDE) * min(1.6, 0.45 + 0.42 * size) * rate / FULL).toInt()) }
    private val lows = COMBS.map { Under(dull, rate) }
    private val blurs = BLURS.map { DoubleArray((it + ear * ASIDE) * rate / FULL) }
    private val at = IntArray(COMBS.size + BLURS.size)

    fun of(x: Double): Double {
        var y = 0.0
        for (n in ways.indices) {
            val way = ways[n]
            val k = at[n]
            val o = way[k]
            way[k] = x + back * lows[n].of(o)
            y += 0.25 * o
            at[n] = if (k + 1 == way.size) 0 else k + 1
        }
        for (n in blurs.indices) {
            val way = blurs[n]
            val k = at[COMBS.size + n]
            val o = way[k]
            val v = y + 0.5 * o
            way[k] = v
            y = o - 0.5 * v
            at[COMBS.size + n] = if (k + 1 == way.size) 0 else k + 1
        }
        return y
    }

    private companion object {
        /** So many samples each of them takes, at [FULL] a second, and so many more for the other ear. */
        val COMBS = intArrayOf(1116, 1277, 1422, 1617).toList()
        val BLURS = intArrayOf(556, 225).toList()
        const val ASIDE = 23
        const val FULL = 44_100
    }
}

// ------------------------------------------------------------ single things, at the finer rate

/** One of the ways in which something swings that is struck: how high, how loud, and after how many seconds a thousandth of it is left. */
internal class Swing(val hertz: Double, val loud: Double, val long: Double)

/** Something that is struck. It is there after [rise] thousandths of a second. */
internal fun struck(seconds: Double, rise: Double, vararg swings: Swing): DoubleArray {
    val x = DoubleArray(Ears.many(seconds))
    for (m in swings) {
        if (m.hertz > Ears.FINE * 0.45) continue
        val less = exp(-6.9078 / (m.long * Ears.FINE))
        val w = TAU * m.hertz / Ears.FINE
        val dc = less * cos(w)
        val ds = less * sin(w)
        var c = m.loud
        var s = 0.0
        for (i in x.indices) { x[i] += s; val t = s * dc + c * ds; c = c * dc - s * ds; s = t }
    }
    val up = (rise * Ears.FINE / 1000).toInt().coerceAtLeast(1)
    val out = min(x.size, Ears.many(0.012))
    for (i in 0 until min(up, x.size)) x[i] *= 0.5 - 0.5 * cos(PI * i / up)
    for (i in 0 until out) x[x.size - 1 - i] *= i / out.toDouble()
    return x
}

/** A breath of noise about so high, that dies in so many thousandths of a second. */
internal fun tick(hertz: Double, q: Double, ms: Double, loud: Double, seed: Int): DoubleArray {
    val by = Chance(seed)
    val band = Band(q, Ears.FINE).to(hertz)
    val x = DoubleArray(Ears.many(ms * 8 / 1000)) { i -> val u = i * 1000.0 / Ears.FINE; loud * min(1.0, u / 0.25) * exp(-u / ms) * band.of(by.noise()) }
    return x.ending()
}

/** Air or cloth that moves: a band of noise from one height to another, up and down again. */
internal fun swish(seconds: Double, from: Double, to: Double, q: Double, loud: Double, peak: Double, seed: Int): DoubleArray {
    val by = Chance(seed)
    val band = Band(q, Ears.FINE)
    val soft = Under(7000.0, Ears.FINE)
    val x = DoubleArray(Ears.many(seconds))
    for (i in x.indices) {
        val u = i / x.size.toDouble()
        if (i % 32 == 0) band.to(from * (to / from).pow(u))
        val e = if (u < peak) smooth(u / peak) else (1 - smooth((u - peak) / (1 - peak))).pow(1.3)
        x[i] = loud * e * soft.of(band.of(by.noise()))
    }
    return x.ending()
}

private fun DoubleArray.ending(): DoubleArray {
    val out = min(size / 4, Ears.many(0.006))
    for (i in 0 until out) this[size - 1 - i] *= i / out.toDouble()
    return this
}

/** One thing that goes into another: when, and how loud. */
internal class Part(val x: DoubleArray, val at: Double, val loud: Double)

/** All of [parts] as one that takes so many [seconds]. */
internal fun sum(seconds: Double, vararg parts: Part): DoubleArray {
    val y = DoubleArray(Ears.many(seconds))
    for (p in parts) { val at = Ears.many(p.at); for (i in p.x.indices) if (at + i in y.indices) y[at + i] += p.loud * p.x[i] }
    return y.ending()
}

/** What is lower than [hertz] of it, twice over. */
internal fun DoubleArray.under(hertz: Double): DoubleArray {
    val (u, v) = Under(hertz, Ears.FINE) to Under(hertz, Ears.FINE)
    return DoubleArray(size) { v.of(u.of(this[it])) }
}

/** The largest of them, whichever side it is on. */
internal fun ShortArray.peak(): Int = maxOfOrNull { abs(it.toInt()) } ?: 0
