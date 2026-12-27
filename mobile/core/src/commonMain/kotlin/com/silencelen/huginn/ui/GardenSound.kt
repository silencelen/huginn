package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.TuneSound.RATE
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tanh

/** Something that is heard for as long as somebody listens: one channel of plain samples, [TuneSound.RATE] of them a second, made as it is played. */
fun interface EndlessSound {
    /** Fills [out] with those that come next. Only one thread at a time asks for them. */
    fun next(out: ShortArray)
}

/** What a device plays that with. */
interface EndlessPlayer {
    /**
     * Plays [sound] until this is cancelled. Where nothing can be heard (any more) it waits for that, or it comes back by itself and
     * is tried again. Before it does either, what was heard has ended softly, and nothing is left that was needed for it.
     */
    suspend fun play(sound: EndlessSound)
}

/** Fills [out] with those that come next as well, but they come out of silence: nothing has been heard just before. */
fun EndlessSound.first(out: ShortArray) {
    next(out)
    for (i in out.indices) out[i] = (out[i] * smooth(i / out.size.toDouble())).roundToInt().toShort()
}

/** The same for the last ones: they end in silence. */
fun EndlessSound.last(out: ShortArray) {
    next(out)
    for (i in out.indices) out[i] = (out[i] * smooth((out.size - 1 - i) / out.size.toDouble())).roundToInt().toShort()
}

/**
 * What there is to be heard in the garden for as long as somebody is there: the sea, the wind in the mountains, the woods and
 * home by day and by night, the weather, a fire, and music. It has no end, and never comes round to where it began. With the same
 * [seed] it is the same each time, for whoever sees the same of the garden.
 *
 * It goes by what [around] says now: what is new there comes softly, and so does what is over go. Null: nothing is to be heard.
 */
class GardenSound(seed: Int, private val around: () -> GardenAround?) : EndlessSound {
    private val chances = Chance(seed)
    private fun chance() = Chance(chances.any())

    private val sea = Sea(chance(), chance(), chance())
    private val wind = Wind(chance(), chance(), chance())
    private val leaves = Leaves(chance(), chance(), chance())
    private val fire = Fire(chance(), chance(), chance())
    private val rain = Rain(chance())
    private val thunder = Thunder(chance(), chance())
    private val drops = chance().let { by -> Calls(by, 0.0, 0.0, 0.0) { drops(by) } }
    private val gulls = chance().let { by -> Calls(by, by.from(0.6, 5.0), 5.0, 17.0) { gulls(by) } }
    private val birds = chance().let { by -> Calls(by, by.from(0.8, 6.0), 4.0, 13.0) { song(by) } }
    private val owls = chance().let { by -> Calls(by, by.from(1.5, 9.0), 11.0, 30.0) { owls(by) } }

    /** Each has a tone of its own, and its own time. */
    private val crickets = listOf(Triple(4300.0, 0.62, 0.6), Triple(3850.0, 0.81, 0.4), Triple(4620.0, 0.7, 0.2)).map { (hertz, every, loud) -> chance().let { by -> Calls(by, by.from(0.0, 0.8), 0.5, 3.4) { chirps(by, hertz, every, loud) } } }

    private val music = Music()

    private val all = DoubleArray(HANDFUL)
    private val handful = ShortArray(HANDFUL)
    private var at = HANDFUL
    private var was = 0.0
    private var now = 0.0

    override fun next(out: ShortArray) {
        for (i in out.indices) {
            if (at == HANDFUL) { makes(around() ?: GardenAround()); at = 0 }
            out[i] = handful[at++]
        }
    }

    private fun makes(on: GardenAround) {
        val storm = on.weather == GardenPicture.STORM
        val snows = on.weather == GardenPicture.SNOW
        // Whatever sings waits for the end of the rain, but not of a shower.
        val rains = storm || on.weather == GardenPicture.RAIN
        // A winter is as quiet without snow.
        val winter = on.winter || on.bare
        val awake = !rains && !snows && !winter
        // Snow in the air takes the edge off all there is, and the wind is up a little with it.
        val less = if (snows) 0.5 else 1.0
        val sea = on.of(GardenLand.SEA)
        val hills = on.of(GardenLand.MOUNTAINS)
        val woods = on.of(GardenLand.WOODS)
        val home = on.of(GardenLand.HOME)
        val outside = part(sea + hills + woods + home)
        all.fill(0.0)
        val falls = on.wet * if (on.window) WITHIN else outside
        this.sea.into(all, less * part(sea))
        wind.into(all, less * part(hills + if (storm) 0.7 * outside else if (winter) 0.35 * (woods + home) else 0.0) + if (snows) 0.2 * outside else 0.0)
        leaves.into(all, if (winter) 0.0 else less * part(woods + 0.6 * home) * if (on.night) 0.4 else 1.0)
        rain.into(all, falls)
        drops.into(all, falls)
        thunder.into(all, if (storm) falls else 0.0)
        gulls.into(all, if (on.night || rains || snows) 0.0 else part(sea))
        birds.into(all, if (on.night || !awake) 0.0 else part(woods + home))
        for (one in crickets) one.into(all, if (on.night && awake) part(woods + 0.4 * home) else 0.0)
        owls.into(all, if (on.night && !rains) less * part(woods) else 0.0)
        fire.into(all, if (on.fire) 1.0 else 0.0)
        music.into(all, on.music)
        for (i in 0 until HANDFUL) {
            // What is too low to be heard is only in the way of the rest.
            now = all[i] - was + STEADY * now
            was = all[i]
            handful[i] = sample(now * LOUD)
        }
    }

    companion object {
        /** So loud all of it is: a tune is about seven times as loud as the sea, and that is the loudest of it. */
        private const val LOUD = 0.08
        private const val STEADY = 0.985

        /** So much of the rain is heard in a room, before its window. */
        private const val WITHIN = 0.3

        /** A stone touches the water for the [n]th time, counted from 0: each a little higher than the last, and softer. */
        fun hop(n: Int): ShortArray = water(520.0 + 70 * n.coerceIn(0, 9), 1500.0, 26.0, 0.7 - 0.05 * n.coerceIn(0, 9), 0.3, n)

        /** There it goes down. */
        fun sinks(): ShortArray = water(300.0, 900.0, 13.0, 0.9, 0.5, -1)

        private fun water(hertz: Double, up: Double, dies: Double, loud: Double, long: Double, seed: Int): ShortArray {
            val by = Chance(seed)
            val wet = Band(0.9).apply { to(2600.0) }
            return single(long, 0.3) { u -> loud * min(1.0, u / 0.003) * (exp(-u * dies) * sin(TAU * (hertz + up * u) * u) + 0.5 * exp(-60 * u) * wet.of(by.noise())) }
        }

        /** A step in the snow, the left foot and the right one in turn: it crunches a little differently each time. */
        fun step(n: Int): ShortArray {
            val by = Chance(n)
            val snow = Band(1.1)
            return single(STEP, 0.19) { u ->
                val bits = abs(sin((u * 260).toInt() * 127.1 + n * 31.7)).pow(1.3)
                snow.to(900 + 900 * u / STEP + n % 2 * 180)
                0.95 * sin(PI * u / STEP).coerceAtLeast(0.0).pow(0.7) * bits * snow.of(by.noise())
            }
        }

        private const val STEP = 0.17

        /** Huginn has sat down: one croak from far down its throat, which sinks a little and is rough all the way. */
        fun croak(): ShortArray {
            val by = Chance(3)
            val throat = Band(3.0).apply { to(470.0) }
            val beak = Band(4.0)
            val hoarse = Under(1500.0)
            return single(CROAK, 0.12) { u ->
                val k = u / CROAK
                // How far its throat is open: it opens so many times a second, and is shut for more than half of each.
                val turn = (176 * u - 22 * u * k) % 1.0
                val open = if (turn < 0.4) sin(PI * turn / 0.4).pow(2) else 0.0
                val air = open - 0.2 + 0.5 * (0.3 + open) * hoarse.of(by.noise())
                beak.to(1120 - 240 * k)
                smooth(u / 0.03) * (1 - smooth(2 * k - 1)) * (0.7 + 0.3 * sin(TAU * 31 * u)) * (0.35 * air + throat.of(air) + 0.7 * beak.of(air))
            }
        }

        private const val CROAK = 0.38

        /** So [long] of what [at] says at each moment, and so [loud]. It ends in silence. */
        private inline fun single(long: Double, loud: Double, at: (Double) -> Double): ShortArray {
            val many = (long * RATE).toInt()
            return ShortArray(many) { sample(at(it / RATE.toDouble()) * loud * min(1.0, (many - 1 - it) / (0.02 * RATE))) }
        }

        /** Never at the end of what a sample can be, where it would crack: from here on it gives way. */
        private fun sample(x: Double): Short = ((if (abs(x) < 0.4) x else sign(x) * (0.4 + 0.3 * tanh((abs(x) - 0.4) / 0.3))) * Short.MAX_VALUE).roundToInt().toShort()
    }

    // ------------------------------------------------------------ what goes on all the time

    /** One thing that is to be heard. While it is not nothing of it is made. */
    private abstract class Layer {
        private var loud = 0.0
        private val made = DoubleArray(HANDFUL)

        /** Nothing of it is heard now. */
        protected val quiet: Boolean get() = loud == 0.0

        /** Adds it to [all], and goes on towards being as loud as it [should] be: it is there after half a second. */
        fun into(all: DoubleArray, should: Double) {
            if (loud == 0.0 && should == 0.0) return
            val from = loud
            loud += (should - loud) * SOFTLY
            if (abs(should - loud) < 1e-4) loud = should
            make(made)
            for (i in 0 until HANDFUL) all[i] += made[i] * (from + (loud - from) * i / HANDFUL)
        }

        /** Fills [out] with the next of it. */
        protected abstract fun make(out: DoubleArray)
    }

    /** One wave after the other: up quickly, and back for longer. None is as long, or as high, as the last. */
    private class Waves(private val by: Chance, private val least: Double, private val most: Double) {
        private var t = 0.0
        private var long = 0.0
        private var high = 0.0
        private var front = 0.0

        fun next(): Double {
            if (t >= long) { t = 0.0; long = by.from(least, most); high = by.from(0.5, 1.0); front = by.from(0.26, 0.38) }
            val u = t / long
            t += EACH
            return high * if (u < front) smooth(u / front) else (1 - smooth((u - front) / (1 - front))).pow(1.4)
        }
    }

    /** The waves on the sand, and those further out. */
    private class Sea(private val low: Chance, private val high: Chance, by: Chance) : Layer() {
        private val near = Waves(by, 3.4, 6.4)
        private val far = Waves(by, 5.0, 9.0)
        private val deep = Under(420.0)
        private val hiss = Band(0.8)
        private var up = 0.0

        override fun make(out: DoubleArray) {
            val from = up
            up = min(1.0, near.next() + 0.3 * far.next())
            hiss.to(1500 + 2200 * up)
            for (i in out.indices) {
                val u = from + (up - from) * i / HANDFUL
                out[i] = (0.25 + 0.75 * u) * deep.of(low.noise()) * 2.4 + (0.12 + 0.88 * u) * hiss.of(high.noise()) * 0.42
            }
        }
    }

    /** It goes from one number between 0 and 1 to another, and takes [least] to [most] seconds for each. */
    private class Drift(private val by: Chance, private val least: Double, private val most: Double) {
        private var t = 0.0
        private var long = 0.0
        private var from = 0.0
        private var to = by.from(0.0, 1.0)

        fun next(): Double {
            if (t >= long) { t = 0.0; long = by.from(least, most); from = to; to = by.from(0.0, 1.0) }
            return (from + (to - from) * smooth(t / long)).also { t += EACH }
        }
    }

    /** In the mountains: one gust after the other, and it whistles in them. */
    private class Wind(private val low: Chance, private val high: Chance, by: Chance) : Layer() {
        private val gusts = Drift(by, 1.2, 4.2)
        private val blows = Band(3.4)
        private val whistles = Band(14.0)
        private var g = 0.0

        override fun make(out: DoubleArray) {
            val from = g
            g = gusts.next()
            blows.to(330 + 420 * g)
            whistles.to(760 + 620 * g)
            for (i in out.indices) out[i] = (0.3 + 0.7 * (from + (g - from) * i / HANDFUL)) * (blows.of(low.noise()) * 0.6 + whistles.of(high.noise()) * 0.24)
        }
    }

    /** The leaves move a little, all of them, and each by itself. */
    private class Leaves(private val low: Chance, private val high: Chance, by: Chance) : Layer() {
        private val airs = Drift(by, 1.4, 4.6)
        private val each = Drift(by, 0.012, 0.045)
        private val deep = Under(300.0)
        private val dry = Band(0.7)
        private var a = 0.0

        override fun make(out: DoubleArray) {
            val from = a
            val air = airs.next()
            a = (0.12 + 0.88 * air * air) * (0.4 + 0.6 * each.next())
            dry.to(2300 + 900 * air)
            for (i in out.indices) out[i] = 0.19 * deep.of(low.noise()) + 0.44 * (from + (a - from) * i / HANDFUL) * dry.of(high.noise())
        }
    }

    /** Low and warm all the time, and it crackles, now more and now less. */
    private class Fire(private val low: Chance, private val high: Chance, private val by: Chance) : Layer() {
        private val burns = Drift(by, 0.2, 0.8)
        private val lively = Drift(by, 1.5, 5.0)
        private val warm = Under(240.0)
        private val deep = Under(240.0)
        private val snap = Band(1.6)
        private var b = 0.0
        private var next = 0
        private var crack = 0.0
        private var dies = 0.0

        override fun make(out: DoubleArray) {
            val from = b
            b = burns.next()
            val more = 0.6 + 2.2 * (1 - lively.next()).pow(2)
            for (i in out.indices) {
                if (next-- <= 0) {
                    crack = 0.25 + 0.75 * abs(by.noise()).pow(2.2)
                    snap.to(1300 + 2300 * abs(by.noise()))
                    dies = exp(-1 / ((0.003 + 0.012 * abs(by.noise())) * RATE))
                    next = ((0.03 + 0.16 * more * abs(by.noise()).pow(1.5)) * RATE).toInt()
                }
                out[i] = warm.of(deep.of(low.noise())) * 3.2 * (0.6 + 0.5 * (from + (b - from) * i / HANDFUL)) + crack * snap.of(high.noise()) * 1.3
                crack *= dies
            }
        }
    }

    /** A tune that is played there, and again after a rest. For as long as nobody hears it, it waits where it is. */
    private class Music : Layer() {
        private var on: GardenMusic? = null

        /** The sample of it that is next. After the last one it rests. */
        private var n = 0

        /** Another one begins when nothing is heard of the last any more. */
        fun into(all: DoubleArray, now: GardenMusic?) {
            if (quiet && now != null && now != on) { on = now; n = 0 }
            into(all, if (now != null && now == on) MUSIC else 0.0)
        }

        override fun make(out: DoubleArray) {
            val samples = on?.samples ?: return out.fill(0.0)
            for (i in out.indices) {
                out[i] = if (n < samples.size) samples[n] / Short.MAX_VALUE.toDouble() else 0.0
                if (++n >= samples.size + RESTS * RATE) n = 0
            }
        }
    }

    /** All of its drops together, further off. */
    private class Rain(private val by: Chance) : Layer() {
        private val more = Drift(by, 2.0, 6.0)
        private val under = Under(1500.0)
        private val soft = Under(5200.0)

        override fun make(out: DoubleArray) {
            val a = 0.24 + 0.08 * more.next()
            for (i in out.indices) { val x = by.noise(); out[i] = a * soft.of(x - under.of(x)) }
        }
    }

    /** Far away, now and then: it rolls for a while. */
    private class Thunder(private val low: Chance, private val by: Chance) : Layer() {
        private val rolls = Drift(by, 0.12, 0.5)
        private val deep = Under(190.0)
        private val deeper = Under(190.0)
        private var t = -by.from(3.0, 8.0)
        private var long = by.from(2.5, 5.0)
        private var loud = by.from(0.4, 1.0)
        private var a = 0.0

        override fun make(out: DoubleArray) {
            t += EACH
            if (t > long) { t = -by.from(9.0, 26.0); long = by.from(2.5, 5.0); loud = by.from(0.4, 1.0) }
            val from = a
            a = if (t <= 0) 0.0 else loud * smooth(t / 0.3) * smooth((long - t) / (0.7 * long)) * (0.35 + 0.65 * rolls.next())
            for (i in out.indices) out[i] = if (a == 0.0 && from == 0.0) 0.0 else 5.5 * (from + (a - from) * i / HANDFUL) * deeper.of(deep.of(low.noise()))
        }
    }

    // ------------------------------------------------------------ what is heard now and then

    /** What a note sounds like, so many seconds after it began. */
    private fun interface Tone { fun at(u: Double): Double }

    /** One that begins so many seconds after its call does, and is over after so [long]. */
    private class Note(val from: Double, val long: Double, val tone: Tone)

    /** Somebody who calls, and then is quiet for [least] to [most] seconds, but only for [first] of them at the beginning. */
    private class Calls(private val by: Chance, first: Double, private val least: Double, private val most: Double, private val call: () -> List<Note>) : Layer() {
        private var notes = emptyList<Note>()

        /** The samples from the beginning of the call to now: less than none before it. */
        private var n = -(first * RATE).toLong()
        private var ends = 0L

        override fun make(out: DoubleArray) {
            out.fill(0.0)
            if (n >= ends) {
                if (ends > 0) n = -(by.from(least, most) * RATE).toLong()
                notes = call()
                ends = (notes.maxOf { it.from + it.long } * RATE).toLong() + 1
            }
            for (note in notes) {
                val from = (note.from * RATE).toLong() - n
                val to = from + (note.long * RATE).toLong()
                for (i in from.coerceAtLeast(0) until to.coerceAtMost(HANDFUL.toLong())) out[i.toInt()] += note.tone.at((i - from) / RATE.toDouble())
            }
            n += HANDFUL
        }
    }

    /** A cry or a few, down from a high note: near, or far out over the water. */
    private fun gulls(by: Chance): List<Note> {
        val loud = 0.34 * by.from(0.45, 1.0)
        val high = by.from(0.9, 1.1)
        return List(1 + by.of(4)) { i ->
            val long = by.from(0.28, 0.4)
            val own = high * by.from(0.96, 1.05)
            val softer = loud * by.from(0.6, 1.0)
            Note(i * 0.45 + by.from(0.0, 0.1), long) { u ->
                val turns = TAU * own * (1900 - 1900 * u + 260 * sin(TAU * 26 * u)) * u
                softer * sin(PI * u / long) * (sin(turns) + 0.5 * sin(2 * turns))
            }
        }
    }

    /** One long, one short, and a last one that is longer still. Now and then there is only the first, or another one answers from further off. */
    private fun owls(by: Chance): List<Note> {
        val hertz = 392 * by.from(0.94, 1.05)
        val loud = 0.62 * by.from(0.5, 1.0)
        fun hoo(from: Double, long: Double, hertz: Double, loud: Double) = Note(from, long) { u ->
            val turns = TAU * (hertz * u - 14 * u * u)
            loud * sin(PI * u / long).coerceAtLeast(0.0).pow(0.6) * (sin(turns) + 0.24 * sin(2 * turns))
        }
        val slow = by.from(0.92, 1.12)
        val how = by.of(5)
        val it = if (how == 0) listOf(hoo(0.0, 0.7 * slow, hertz, loud)) else listOf(hoo(0.0, 0.5 * slow, hertz, loud), hoo(0.8 * slow, 0.2, hertz, loud), hoo(1.12 * slow, 0.6 * slow, hertz, loud))
        if (how != 1) return it
        val later = by.from(2.6, 4.2)
        return it + hoo(later, 0.55, hertz * 0.86, loud * 0.35) + hoo(later + 0.8, 0.7, hertz * 0.86, loud * 0.35)
    }

    /** So many chirps of one cricket, four quick strokes each, as a rule. */
    private fun chirps(by: Chance, hertz: Double, every: Double, loud: Double): List<Note> {
        var at = 0.0
        return List(4 + by.of(22)) {
            val strokes = if (by.of(6) == 0) 3 else 4
            val from = at
            val softer = loud * by.from(0.75, 1.0)
            at += every * by.from(0.95, 1.07)
            Note(from, strokes * STROKE) { u ->
                val v = u % STROKE
                if (v < 0.02) softer * sin(PI * v / 0.02) * sin(TAU * hertz * v) else 0.0
            }
        }
    }

    /** One of the birds in the trees: two notes in turn, a few that come as they like, or short ones that fall. */
    private fun song(by: Chance): List<Note> {
        val loud = 0.42 * by.from(0.4, 1.0)
        val high = by.from(0.92, 1.1)
        fun note(from: Double, long: Double, first: Double, last: Double) = Note(from, long) { u ->
            val turns = TAU * high * (first * u + (last - first) * u * u / (2 * long))
            loud * sin(PI * u / long).coerceAtLeast(0.0).pow(0.8) * (sin(turns) + 0.1 * sin(2 * turns))
        }
        return when (by.of(3)) {
            0 -> List(2 * (2 + by.of(3))) { i -> if (i % 2 == 0) note(i * 0.18, 0.11, 4150.0, 4300.0) else note(i * 0.18, 0.14, 3300.0, 3150.0) }
            1 -> {
                var at = 0.0
                List(3 + by.of(5)) {
                    val long = by.from(0.07, 0.22)
                    val hertz = TONES[by.of(TONES.size)]
                    note(at, long, hertz, hertz * by.from(0.9, 1.12)).also { at += long + by.from(0.02, 0.1) }
                }
            }
            else -> by.from(0.2, 0.3).let { every -> List(2 + by.of(4)) { i -> note(i * every, 0.075, 4900.0, 3400.0) } }
        }
    }

    /** Those of the drops that fall near by: a few in every moment. */
    private fun drops(by: Chance): List<Note> = List(9) { i ->
        val hertz = by.from(900.0, 2900.0)
        val dies = by.from(70.0, 240.0)
        val loud = 0.18 * abs(by.noise()).pow(2.5)
        Note(i * 0.055 + by.from(0.0, 0.055), 0.07) { u -> loud * min(1.0, u / 0.0012) * min(1.0, (0.07 - u) / 0.01) * exp(-u * dies) * sin(TAU * hertz * u) }
    }
}

private const val TAU = 2 * PI

/** So many samples are made at once, and that is so many seconds of it. */
private const val HANDFUL = 64
private const val EACH = HANDFUL / RATE.toDouble()

/** So much nearer everything comes in that time to how loud it should be. */
private const val SOFTLY = 0.018

/** Music is about a quarter as loud there as a tune that somebody has asked for, and rests for so many seconds before it is played again. */
private const val MUSIC = 3.2
private const val RESTS = 4

/** So long is one stroke of a cricket, with the rest after it. */
private const val STROKE = 0.034

/** The notes a bird sings that sings as it likes. */
private val TONES = doubleArrayOf(2090.0, 2350.0, 2640.0, 3140.0, 3520.0, 3950.0)

/** How loud a [share] of something is: two that are half there are together as loud as one, as they have nothing to do with one another. */
private fun part(share: Double): Double = sin(PI / 2 * share.coerceIn(0.0, 1.0))

private fun smooth(u: Double): Double { val v = u.coerceIn(0.0, 1.0); return v * v * (3 - 2 * v) }

/** Chance that falls the same way each time. */
private class Chance(seed: Int) {
    private var s = ((seed xor (seed ushr 15)) * -0x7a143595).let { it xor (it ushr 13) }
    fun any(): Int { s = s * 1664525 + 1013904223; return s xor (s ushr 16) }
    /** From -1 to 1. */
    fun noise(): Double { s = s * 1664525 + 1013904223; return s / 2147483648.0 }
    fun from(least: Double, most: Double): Double = least + (most - least) * (noise() + 1) / 2
    fun of(many: Int): Int = from(0.0, many.toDouble()).toInt().coerceAtMost(many - 1)
}

/** What is about so high of whatever goes in: the higher [q], the less of what is beside that. */
private class Band(private val q: Double) {
    private var low = 0.0
    private var mid = 0.0
    private var k = 0.0
    fun to(hertz: Double) { k = 2 * sin(PI * min(hertz, RATE / 6.5) / RATE) }
    fun of(x: Double): Double { low += k * mid; mid += k * (x - low - mid / q); return mid }
}

/** What is lower than [hertz] of it. */
private class Under(hertz: Double) {
    private val k = 1 - exp(-TAU * hertz / RATE)
    private var y = 0.0
    fun of(x: Double): Double { y += k * (x - y); return y }
}
