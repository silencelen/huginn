package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.TuneSound.RATE
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Something that is heard for as long as somebody listens: plain samples, [TuneSound.RATE] of them a second, made as it is played. */
fun interface EndlessSound {
    /** Fills [out] with those that come next. Only one thread at a time asks for them. */
    fun next(out: ShortArray)

    /** With two of them there is one for the left ear and one for the right in turn. */
    val channels: Int get() = 1
}

/** What a device plays that with. */
interface EndlessPlayer {
    /**
     * Plays [sound] until this is cancelled. Where nothing can be heard (any more) it waits for that, or it comes back by itself and
     * is tried again. Before it does either, what was heard has ended softly, and nothing is left that was needed for it.
     */
    suspend fun play(sound: EndlessSound)

    /** From now on all it plays is so much [less], 1 is all of it: it has stepped back for something else, or comes back. A player has that as soon as it can. */
    fun back(less: Float) {}
}

/** Fills [out] with those that come next as well, but they come out of silence: nothing has been heard just before. */
fun EndlessSound.first(out: ShortArray) {
    next(out)
    val many = out.size / channels
    for (i in out.indices) out[i] = (out[i] * smooth(i / channels / many.toDouble())).roundToInt().toShort()
}

/** The same for the last ones: they end in silence. */
fun EndlessSound.last(out: ShortArray) {
    next(out)
    val many = out.size / channels
    for (i in out.indices) out[i] = (out[i] * smooth((many - 1 - i / channels) / many.toDouble())).roundToInt().toShort()
}

/**
 * What there is to be heard in the garden for as long as somebody is there: the hills at home by day and by night, the woods, the
 * mountains and the sea, the weather, a fire, and music. It has no end, and never comes round to where it began. With the same
 * [seed] it is the same each time, for whoever sees the same of the garden.
 *
 * It goes by what [around] says now: what is new there comes softly, and so does what is over go. Null: nothing is to be heard. Where they
 * are in a room [beyond] says how it is outside of it: the door shuts that out, and little is left of it. Null: they are outside.
 *
 * It is made for two ears ([wide]), and for one they are put together.
 */
class GardenSound(seed: Int, private val beyond: () -> GardenAround? = { null }, private val around: () -> GardenAround?) : EndlessSound {
    private val chances = Chance(seed)
    private fun chance() = Chance(chances.any())

    private val grass = Grass(::chance)
    private val nightAir = NightAir(::chance)
    private val trees = Trees(::chance)
    private val wind = Wind(::chance)
    private val sea = Sea(::chance)
    private val fire = Fire(chance(), chance(), chance())
    private val rain = Rain(chance(), chance(), chance())
    private val pane = Rain(chance(), chance(), chance())
    private val roof = Roof(::chance)
    private val thunder = Thunder(chance(), chance())
    private val drops = chance().let { by -> Calls(by, 0.0, 0.0, 0.0) { drops(by) } }
    private val room = Indoors(::chance)

    /** Whoever calls is far off, and the land answers: so large it is, so much of it, and so dull. */
    private val hillside = Land(2.5, 0.5, 3600.0)
    private val dark = Land(2.5, 0.55, 2800.0)
    private val wood = Land(3.2, 0.75, 2600.0)
    private val rocks = Land(3.6, 0.9, 2200.0, echo = true)
    private val water = Land(2.8, 0.6, 2600.0, soft = 2800.0)

    private val pairs = chance().let { by -> Calls(by, by.from(0.8, 4.5), 5.0, 9.0) { pairs(by) } }
    private val larks = chance().let { by -> Calls(by, by.from(3.0, 9.0), 13.0, 24.0) { lark(by) } }
    private val answers = chance().let { by -> Calls(by, by.from(8.0, 16.0), 14.0, 27.0) { answer(by) } }
    private val bees = chance().let { by -> Calls(by, by.from(5.0, 14.0), 15.0, 34.0) { bee(by) } }
    private val flutes = chance().let { by -> Calls(by, by.from(1.2, 4.0), 4.5, 9.0) { flute(by) } }
    private val cuckoos = chance().let { by -> Calls(by, by.from(5.0, 12.0), 17.0, 40.0) { cuckoo(by) } }
    private val peckers = chance().let { by -> Calls(by, by.from(8.0, 18.0), 15.0, 34.0) { pecks(by) } }
    private val gulls = chance().let { by -> Calls(by, by.from(2.0, 7.0), 6.0, 15.0) { gulls(by) } }
    private val cliffs = chance().let { by -> Calls(by, by.from(3.0, 8.0), 8.0, 20.0) { cliff(by) } }
    private val owls = chance().let { by -> Calls(by, by.from(1.5, 9.0), 11.0, 30.0) { owls(by) } }
    private val owlets = chance().let { by -> Calls(by, by.from(4.0, 9.0), 7.0, 16.0) { owlet(by) } }
    private val frogs = chance().let { by -> Calls(by, by.from(0.8, 3.0), 8.0, 21.0) { frogs(by) } }

    /** Each has a tone of its own and its own time, and is somewhere else. */
    private val crickets = listOf(Cricket(3136.0, 0.56, 0.021, -0.55, 0.9), Cricket(2794.0, 0.74, 0.013, 0.6, 2.4), Cricket(3520.0, 0.63, 0.007, 0.1, 4.8)).map { one -> chance().let { by -> Calls(by, by.from(0.2, 0.6) + one.first, 2.4, 5.5) { chirps(by, one) } } }

    private val music = Music()

    /** How far they are inside: 0 is out in the garden, 1 is behind a door that is shut. */
    private var inside = 0.0
    private var waits = 0.0
    private var before: Boolean? = null
    private val walls = List(4) { Under(DULL) }

    private val out = Both()
    private val within = Both()
    private val handful = ShortArray(2 * HANDFUL)
    private var at = HANDFUL
    private val was = DoubleArray(2)
    private val now = DoubleArray(2)

    override fun next(out: ShortArray) {
        for (i in out.indices) {
            if (at == HANDFUL) { makes(); at = 0 }
            val sum = handful[2 * at] + handful[2 * at + 1]
            // A half goes away from nothing on both sides.
            out[i] = ((if (sum < 0) sum - 1 else sum + 1) / 2).toShort()
            at++
        }
    }

    /** The same for two ears. Whoever plays this one asks nothing of the other. */
    val wide: EndlessSound = object : EndlessSound {
        override val channels: Int get() = 2
        override fun next(out: ShortArray) {
            for (i in 0 until out.size / 2) {
                if (at == HANDFUL) { makes(); at = 0 }
                out[2 * i] = handful[2 * at]
                out[2 * i + 1] = handful[2 * at + 1]
                at++
            }
        }
    }

    private fun makes() {
        val on = around() ?: GardenAround()
        val beyond = beyond()
        door(beyond != null)
        out.clear()
        within.clear()
        outside(beyond ?: on)
        val wet = beyond?.wet ?: 0.0
        pane.into(within, on.wet * if (on.window) WITHIN * LOUD else 0.0)
        roof.into(within, wet * ROOF)
        room.into(within, ROOM * sin(PI / 2 * inside))
        fire.into(within, if (on.fire) LOUD else 0.0)
        music.into(within, on.music)
        val open = cos(PI / 2 * inside)
        val shut = sin(PI / 2 * inside) * BEYOND
        for (ear in 0..1) {
            val from = out[ear]
            val to = within[ear]
            for (i in 0 until HANDFUL) {
                val x = from[i]
                val y = to[i] + if (inside == 0.0) x else open * x + shut * walls[2 + ear].of(walls[ear].of(x))
                // What is too low to be heard is only in the way of the rest.
                now[ear] = y - was[ear] + STEADY * now[ear]
                was[ear] = y
                handful[2 * i + ear] = sample(now[ear])
            }
        }
    }

    /** They go in, or out: the door opens first, and then the one melts into the other. Whoever is there from the beginning has not come through it. */
    private fun door(goes: Boolean) {
        if (before == null) inside = if (goes) 1.0 else 0.0
        if (before != null && before != goes) waits = OPENS
        before = goes
        waits -= EACH
        if (waits > 0) return
        inside = if (goes) min(1.0, inside + EACH / MELTS) else maxOf(0.0, inside - EACH / MELTS)
    }

    /** All there is under the open sky. */
    private fun outside(on: GardenAround) {
        val storm = on.weather == GardenPicture.STORM
        val snows = on.weather == GardenPicture.SNOW
        // Whatever sings waits for the end of the rain, but not of a shower.
        val rains = storm || on.weather == GardenPicture.RAIN
        // A winter is as quiet without snow.
        val winter = on.winter || on.bare
        val awake = !rains && !snows && !winter
        // Snow in the air takes the edge off all there is, and the wind is up a little with it.
        val less = if (snows) 0.5 else 1.0
        val coast = on.of(GardenLand.SEA)
        val hills = on.of(GardenLand.MOUNTAINS)
        val woods = on.of(GardenLand.WOODS)
        val home = on.of(GardenLand.HOME)
        val all = part(coast + hills + woods + home)
        val day = if (on.night) 0.0 else 1.0
        val green = if (winter) 0.0 else less
        sea.into(out, SEA * less * part(coast))
        wind.into(out, WIND * (less * part(hills + if (storm) 0.7 * all else if (winter) 0.35 * (woods + home) else 0.0) + if (snows) 0.2 * all else 0.0))
        grass.into(out, GRASS * green * day * part(home))
        nightAir.into(out, NIGHT * green * (1 - day) * part(home))
        trees.stirs = if (on.night) 0.32 else 1.0
        trees.into(out, TREES * green * part(woods) * if (on.night) 0.62 else 1.0)
        val falls = if (on.window) 0.0 else on.wet * all
        rain.into(out, falls * LOUD)
        drops.into(out, falls * LOUD)
        thunder.into(out, if (storm) falls * LOUD else 0.0)

        val sings = if (awake) day else 0.0
        val chirps = if (awake) 1 - day else 0.0
        hillside.hears { far -> for (one in listOf(pairs, larks, answers, bees)) one.into(far, GRASS * sings * part(home)) }
        wood.hears { far -> for (one in listOf(flutes, cuckoos, peckers)) one.into(far, TREES * sings * part(woods)); owls.into(far, if (on.night && !rains) OWL * less * part(woods) else 0.0) }
        rocks.hears { far -> cliffs.into(far, WIND * sings * part(hills)) }
        water.hears { far -> gulls.into(far, if (on.night || rains || snows) 0.0 else SEA * part(coast)) }
        dark.hears { far ->
            for (one in crickets) one.into(far, NIGHT * chirps * maxOf(1.73 * part(woods), part(home)))
            owlets.into(far, NIGHT * chirps * part(home))
            frogs.into(far, NIGHT * chirps * part(home))
        }
        for (land in lands) land.into(out)
    }
    private val lands = listOf(hillside, dark, wood, rocks, water)

    companion object {
        /** So loud all is that burns, falls and thunders. */
        private const val LOUD = 0.08
        private const val STEADY = 0.985

        /** So much of the rain is heard in a room, before its window, beside what is heard of it from the roof. */
        private const val WITHIN = 0.3

        /** What each place is taken times so that it is as loud as it should be: how loud it is as it is made stands there. */
        private val GRASS = times(SoundLevels.HILLS_DAY, -34.3)
        private val NIGHT = times(SoundLevels.HILLS_NIGHT, -40.7)
        private val TREES = times(SoundLevels.WOODS_DAY, -36.0)
        private val WIND = times(SoundLevels.MOUNTAINS, -29.5)
        private val SEA = times(SoundLevels.SEA, -33.2)
        private val ROOF = times(SoundLevels.ROOF, -30.6)
        private val ROOM = times(SoundLevels.ROOM, -39.9)
        private val OWL = times(SoundLevels.WOODS_NIGHT, -4.0)

        /** The walls take all that is high, and most of the rest: so much is left. */
        private const val DULL = 480.0
        private val BEYOND = times(SoundLevels.BEYOND, -40.0)
        private fun times(lufs: Double, made: Double): Double = 10.0.pow((lufs - made) / 20)

        /** A door that has been touched opens after so many seconds, and then the outside is gone after so many more. */
        private const val OPENS = 0.22
        private const val MELTS = 0.5

        /** A stone touches the water for the [n]th time, counted from 0: each a little higher than the last, and softer. */
        fun hop(n: Int): ShortArray = n.coerceIn(HOPS.indices).let { water(hertzOf(HOPS[it]), 1500.0, 26.0, 0.7, 0.3, it).levelled(SoundLevels.of(WorldPiece.HOP, it)) }

        /** The notes they are on: of the scale of everything here. */
        private val HOPS = doubleArrayOf(72.0, 74.0, 76.0, 79.0, 81.0, 84.0, 86.0, 88.0)

        /** There it goes down. */
        fun sinks(): ShortArray = water(hertzOf(62.0), 900.0, 13.0, 0.9, 0.5, -1).levelled(SoundLevels.of(WorldPiece.SINKS))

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
            }.levelled(SoundLevels.of(WorldPiece.STEP, n))
        }

        private const val STEP = 0.17

        /** Huginn has sat down, and says so, for one ear. */
        fun croak(): ShortArray = WorldSound.of(WorldPiece.CROAK).mono()

        /** So [long] of what [at] says at each moment, and so [loud]. It ends in silence. */
        private inline fun single(long: Double, loud: Double, at: (Double) -> Double): ShortArray {
            val many = (long * RATE).toInt()
            return ShortArray(many) { sample(at(it / RATE.toDouble()) * loud * min(1.0, (many - 1 - it) / (0.02 * RATE))) }
        }

        /** Never at the end of what a sample can be, where it would crack: from here on it gives way. */
        private fun sample(x: Double): Short = ((if (abs(x) < 0.4) x else sign(x) * (0.4 + 0.3 * tanh((abs(x) - 0.4) / 0.3))) * Short.MAX_VALUE).roundToInt().toShort()
    }


    // ------------------------------------------------------------ what goes on all the time

    /** One thing that is to be heard, with two ears. While it is not nothing of it is made. */
    private abstract class Layer {
        private var loud = 0.0
        private val made = Both()

        /** Nothing of it is heard now. */
        protected val quiet: Boolean get() = loud == 0.0

        /** Adds it to [all], and goes on towards being as loud as it [should] be: it is there after half a second. */
        fun into(all: Both, should: Double) {
            if (loud == 0.0 && should == 0.0) return
            val from = loud
            loud += (should - loud) * SOFTLY
            if (abs(should - loud) < 8e-6) loud = should
            made.clear()
            make(made.left, made.right)
            for (i in 0 until HANDFUL) { val now = from + (loud - from) * i / HANDFUL; all.left[i] += made.left[i] * now; all.right[i] += made.right[i] * now }
        }

        /** Adds the next of it to two empty ears. */
        protected abstract fun make(l: DoubleArray, r: DoubleArray)
    }

    /** It goes from one number between 0 and 1 to another, and takes [least] to [most] seconds for each. */
    private class Drift(private val by: Chance, private val least: Double, private val most: Double) {
        private var t = 0.0
        private var from = by.from(0.0, 1.0)
        private var to = by.from(0.0, 1.0)
        private var long = by.from(least, most)

        fun next(): Double {
            if (t >= long) { t = 0.0; long = by.from(least, most); from = to; to = by.from(0.0, 1.0) }
            return (from + (to - from) * smooth(t / long)).also { t += EACH }
        }
    }

    /**
     * Air that moves: noise about so [high] that leans to the low, a little of it the same on both sides. It is never quieter than
     * [least] of what it can be, gets higher as it gets louder ([rises]), and takes [from] to [to] seconds for each gust.
     */
    private class Breeze(chance: () -> Chance, private val high: Double, q: Double, top: Double, private val loud: Double, private val least: Double, private val rises: Double, from: Double, to: Double) {
        private val a = chance()
        private val b = chance()
        private val m = chance()
        private val la = Reed(q)
        private val lb = Reed(q)
        private val ua = Slope(top)
        private val ub = Slope(top)
        private val va = Slope(top * 1.6)
        private val vb = Slope(top * 1.6)
        private val gusts = Drift(chance(), from, to)
        private val sides = Drift(chance(), from, to)
        private val fine = Drift(chance(), 0.25, 0.9)
        private var l0 = 0.0
        private var r0 = 0.0

        fun into(l: DoubleArray, r: DoubleArray) {
            val v = gusts.next()
            val side = 0.35 * (sides.next() - 0.5)
            val e = loud * (least + (1 - least) * v.pow(2.4)) * (0.8 + 0.2 * fine.next()) * EVEN
            la.to(high * (1 + rises * (v - 0.3)))
            lb.to(high * (1 + rises * (v - 0.3)))
            val (l1, r1) = e * (1 - side) to e * (1 + side)
            for (i in 0 until HANDFUL) {
                val x = 0.5 * m.noise()
                val u = i / HANDFUL.toDouble()
                l[i] += (l0 + (l1 - l0) * u) * va.of(ua.of(la.of(0.75 * a.noise() + x)))
                r[i] += (r0 + (r1 - r0) * u) * vb.of(ub.of(lb.of(0.75 * b.noise() + x)))
            }
            l0 = l1
            r0 = r1
        }
    }

    /** Small things that come so fast that nobody counts them, each from somewhere else: leaves, drops, foam. */
    private class Bits {
        /** One of them: so many samples of it are left, and how loud it is on each side. */
        class Bit(var left: Int, val l: Double, val r: Double, val at: () -> Double)
        private val all = ArrayList<Bit>()
        val quiet: Boolean get() = all.isEmpty()

        /** One more, that begins with the next handful. */
        fun add(seconds: Double, loud: Double, pan: Double, at: () -> Double) { val (l, r) = Ears.sides(pan); all += Bit((seconds * RATE).toInt(), l * loud, r * loud, at) }
        fun into(l: DoubleArray, r: DoubleArray) {
            var n = 0
            while (n < all.size) {
                val it = all[n]
                val many = min(it.left, HANDFUL)
                for (i in 0 until many) { val x = it.at(); l[i] += it.l * x; r[i] += it.r * x }
                it.left -= many
                if (it.left > 0) n++ else { all[n] = all.last(); all.removeAt(all.lastIndex) }
            }
        }

        /** A breath of noise about so high, that dies in so many thousandths of a second. */
        fun tick(hertz: Double, q: Double, ms: Double, loud: Double, pan: Double, by: Chance, starts: Int) {
            val band = Reed(q).apply { to(hertz) }
            val less = exp(-1_000.0 / (ms * RATE))
            var e = EVEN
            var n = -starts
            val many = (ms * 0.006 * RATE).toInt()
            add(ms * 0.006 + starts / RATE.toDouble(), loud, pan) {
                if (n++ < 0) 0.0 else { e *= less; e * min(1.0, n / 5.0) * min(1.0, (many - n) / 60.0).coerceAtLeast(0.0) * band.of(by.noise()) }
            }
        }
    }

    /** At home by day: the wind over the grass, and what of it is in the blades. */
    private class Grass(chance: () -> Chance) : Layer() {
        private val over = Breeze(chance, 620.0, 0.55, 1500.0, 0.42, 0.10, 0.5, 2.2, 5.5)
        private val blades = Breeze(chance, 2650.0, 0.8, 5200.0, 0.055, 0.10, 0.25, 1.2, 3.8)
        override fun make(l: DoubleArray, r: DoubleArray) { over.into(l, r); blades.into(l, r) }
    }

    /** At home by night: low air that hardly moves. */
    private class NightAir(chance: () -> Chance) : Layer() {
        private val low = Breeze(chance, 330.0, 0.6, 900.0, 0.30, 0.18, 0.35, 3.5, 8.0)
        private val high = Breeze(chance, 1900.0, 0.8, 3000.0, 0.020, 0.08, 0.2, 1.8, 4.5)
        override fun make(l: DoubleArray, r: DoubleArray) { low.into(l, r); high.into(l, r) }
    }

    /** The woods: the leaves over one's head, thousands of small ones, and more of them as the air comes. */
    private class Trees(chance: () -> Chance) : Layer() {
        private val air = Breeze(chance, 420.0, 0.6, 1000.0, 0.26, 0.35, 0.4, 3.0, 7.0)
        private val by = chance()
        private val gusts = Drift(chance(), 1.6, 4.5)
        private val leaves = Bits()
        private var next = 0.0

        /** So much of them moves: by night they rest. */
        var stirs = 1.0

        override fun make(l: DoubleArray, r: DoubleArray) {
            air.into(l, r)
            val u = gusts.next().pow(2).coerceAtLeast(0.04)
            while (next < EACH) {
                leaves.tick(by.from(1300.0, 4000.0), 1.5, by.from(2.0, 9.0), stirs * 0.085 * (0.35 + 0.65 * u) * by.from(0.1, 1.0).pow(2), by.from(-0.95, 0.95), by, (next * RATE).toInt())
                next += by.from(0.001, 0.020) / (0.25 + 1.5 * u)
            }
            next -= EACH
            leaves.into(l, r)
        }
    }

    /** In the mountains: one deep wind, and four voices in it, none of which goes with another. */
    private class Wind(chance: () -> Chance) : Layer() {
        private val all = listOf(
            Breeze(chance, 170.0, 0.9, 420.0, 0.55, 0.30, 0.5, 2.6, 6.0),
            Breeze(chance, 270.0, 3.2, 1800.0, 0.30, 0.06, 0.45, 1.4, 4.6), Breeze(chance, 415.0, 4.0, 1800.0, 0.195, 0.06, 0.5, 1.7, 5.1),
            Breeze(chance, 640.0, 4.6, 1800.0, 0.1125, 0.06, 0.4, 2.0, 5.6), Breeze(chance, 930.0, 5.0, 1800.0, 0.045, 0.06, 0.35, 2.3, 6.1),
            Breeze(chance, 2400.0, 0.7, 3400.0, 0.030, 0.04, 0.3, 0.9, 2.8),
        )
        override fun make(l: DoubleArray, r: DoubleArray) { for (one in all) one.into(l, r) }
    }

    /** The waves far out, and one after the other on the sand: it swells, breaks from one side to the other, runs up, and the foam goes out as it runs back. */
    private class Sea(private val chance: () -> Chance) : Layer() {
        private val far = Breeze(chance, 240.0, 0.55, 520.0, 0.50, 0.6, 0.2, 3.0, 6.0)
        private val by = chance()
        private val foam = Bits()
        private val waves = ArrayList<Wave>()
        private var next = 0.0
        private var side = 1.0
        private var begun = false
        private val noises = List(3) { chance() }

        override fun make(l: DoubleArray, r: DoubleArray) {
            far.into(l, r)
            next -= EACH
            if (next <= 0) {
                val wave = Wave(by, noises, side, foam)
                next = wave.long * by.from(0.88, 1.12)
                // The first one is on its way already as somebody comes.
                if (!begun) { begun = true; by.from(0.6, 2.2).let { wave.skips(it); next -= it } }
                waves += wave
                side = -side
            }
            waves.removeAll { !it.into(l, r) }
            foam.into(l, r)
        }
    }

    private class Wave(private val by: Chance, noises: List<Chance>, private val way: Double, private val foam: Bits) {
        private val high = by.from(0.62, 1.0)
        private val swell = by.from(1.5, 2.1)
        private val runs = by.from(1.0, 1.5)
        private val back = by.from(2.6, 3.6)
        val long = swell + runs + back
        private val a = noises[0]
        private val b = noises[1]
        private val c = noises[2]
        private val lo = Reed(0.8).apply { to(300.0) }
        private val ro = Reed(0.8).apply { to(300.0) }
        private val la = Reed(0.6)
        private val ra = Reed(0.6)
        private val lt = Slope(3000.0)
        private val rt = Slope(3000.0)
        private val l2 = Slope(5200.0)
        private val r2 = Slope(5200.0)
        private var t = 0.0
        private var body0 = 0.0
        private var left0 = 0.0
        private var right0 = 0.0
        fun skips(seconds: Double) { t = seconds }

        /** Adds the next of it. False: that was all. */
        fun into(l: DoubleArray, r: DoubleArray): Boolean {
            val u = t
            val body: Double
            val white: Double
            val hertz: Double
            if (u < swell) { val k = u / swell; body = 0.8 * smooth(k); white = 0.10 * k * k * k; hertz = 700 + 500 * k }
            else if (u < swell + runs) { val k = (u - swell) / runs; body = 0.8 * (1 - 0.75 * smooth(k)); white = 0.10 + 0.90 * smooth(k / 0.28) * (1 - 0.35 * smooth((k - 0.3) / 0.7)); hertz = 1200 + 900 * smooth(k / 0.4) - 300 * k }
            else { val k = (u - swell - runs) / back; body = 0.2 * (1 - smooth(k / 0.6)); white = 0.65 * (1 - smooth(k)).pow(1.9); hertz = 1800 + 1500 * k }
            la.to(hertz); ra.to(hertz); lt.to(2600 + 0.5 * hertz); rt.to(2600 + 0.5 * hertz)
            val aside = (way * (-0.8 + 1.6 * smooth((u - swell * 0.6) / (runs + 1.0)))).coerceIn(-0.8, 0.8)
            val e = LOUD * high * EVEN * smooth(u / 0.02) * smooth((long - u) / 0.3)
            val body1 = e * body * 1.05
            val (left1, right1) = e * white * sqrt(0.5 - 0.42 * aside) to e * white * sqrt(0.5 + 0.42 * aside)
            for (i in 0 until HANDFUL) {
                val v = i / HANDFUL.toDouble()
                val x = 0.5 * c.noise()
                val under = body0 + (body1 - body0) * v
                l[i] += under * lo.of(0.7 * a.noise() + x) + (left0 + (left1 - left0) * v) * l2.of(lt.of(la.of(a.noise())))
                r[i] += under * ro.of(0.7 * b.noise() + x) + (right0 + (right1 - right0) * v) * r2.of(rt.of(ra.of(b.noise())))
            }
            body0 = body1
            left0 = left1
            right0 = right1
            // Foam that goes out: small bubbles, fewer and fewer.
            val since = (u - swell - 0.8 * runs) / back
            if (since in 0.0..1.0) {
                val many = 90 * EACH / back * (2.0 / 3) * (since + 0.02).pow(-1.0 / 3)
                if (by.from(0.0, 1.0) < many) foam.tick(by.from(1800.0, 4200.0), 3.0, by.from(2.0, 7.0), 0.035 * high * (1 - since), by.from(-0.8, 0.8), by, by.of(HANDFUL))
            }
            t += EACH
            return t < long
        }
        private companion object { const val LOUD = 0.33 }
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
        private var left = 1.0
        private var right = 1.0

        override fun make(l: DoubleArray, r: DoubleArray) {
            val from = b
            b = burns.next()
            val more = 0.6 + 2.2 * (1 - lively.next()).pow(2)
            for (i in l.indices) {
                if (next-- <= 0) {
                    crack = 0.25 + 0.75 * abs(by.noise()).pow(2.2)
                    snap.to(1300 + 2300 * abs(by.noise()))
                    dies = exp(-1 / ((0.003 + 0.012 * abs(by.noise())) * RATE))
                    next = ((0.03 + 0.16 * more * abs(by.noise()).pow(1.5)) * RATE).toInt()
                    Ears.sides(0.5 * by.noise()).let { (a, c) -> left = a; right = c }
                }
                val glows = warm.of(deep.of(low.noise())) * 3.2 * (0.6 + 0.5 * (from + (b - from) * i / HANDFUL))
                val snaps = crack * snap.of(high.noise()) * 1.3
                l[i] += glows + left * snaps
                r[i] += glows + right * snaps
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
        fun into(all: Both, now: GardenMusic?) {
            if (quiet && now != null && now != on) { on = now; n = 0 }
            into(all, if (now != null && now == on) MUSIC * LOUD else 0.0)
        }

        override fun make(l: DoubleArray, r: DoubleArray) {
            val samples = on?.samples ?: return
            for (i in l.indices) {
                if (n < samples.size) { val x = samples[n] / Short.MAX_VALUE.toDouble(); l[i] += x; r[i] += x }
                if (++n >= samples.size + RESTS * RATE) n = 0
            }
        }
    }

    /** All of its drops together, further off, and all round. */
    private class Rain(private val a: Chance, private val b: Chance, by: Chance) : Layer() {
        private val more = Drift(by, 2.0, 6.0)
        private val under = List(2) { Under(1500.0) }
        private val soft = List(2) { Under(5200.0) }

        override fun make(l: DoubleArray, r: DoubleArray) {
            val e = 0.24 + 0.08 * more.next()
            for (i in l.indices) {
                val (x, y) = a.noise() to b.noise()
                val (left, right) = 0.95 * x + 0.31 * y to 0.31 * x + 0.95 * y
                l[i] += e * soft[0].of(left - under[0].of(left))
                r[i] += e * soft[1].of(right - under[1].of(right))
            }
        }
    }

    /** The rain as it is heard from under a roof: all of it far off, each drop on the shingles, and the gutter that drips into the barrel beside the door. */
    private class Roof(chance: () -> Chance) : Layer() {
        private val all = Breeze(chance, 480.0, 0.55, 1100.0, 0.42, 0.72, 0.15, 2.5, 6.0)
        private val hiss = Breeze(chance, 1700.0, 0.8, 2400.0, 0.030, 0.6, 0.1, 2.0, 5.0)
        private val by = chance()
        private val more = Drift(chance(), 2.0, 6.0)
        private val drops = Bits()
        private val on = Both()
        private val rooms = List(2) { Room(0.9, 2400.0, RATE, it) }
        private var next = 0.0
        private var drips = 1.3

        override fun make(l: DoubleArray, r: DoubleArray) {
            all.into(l, r)
            hiss.into(l, r)
            on.clear()
            val many = 30 + 24 * (0.1 + 0.9 * more.next())
            while (next < EACH) {
                val loud = by.from(0.0, 1.0).pow(3.2)
                val f = by.from(420.0, 980.0) * (1 + 0.35 * (1 - loud))
                val wood = Swings(Swing(f, 1.0, 0.030), Swing(f * 1.62, 0.5, 0.022), Swing(f * 2.7, 0.22, 0.012))
                drops.add(0.045, 0.016 + 0.12 * loud, by.from(-0.9, 0.9), wood::next)
                next += -ln(by.from(0.02, 1.0)) / many
            }
            next -= EACH
            drips -= EACH
            if (drips <= 0) {
                val f = hertzOf(DRIPS[by.of(DRIPS.size)])
                var turn = 0.0
                var n = 0
                drops.add(0.16, 0.055 * by.from(0.6, 1.0), -0.6) { val u = n++ / RATE.toDouble(); turn += TAU * f * (1 + 2.1 * u) / RATE; min(1.0, u / 0.002) * exp(-u * 34) * sin(turn) }
                drips = by.from(1.0, 2.3)
            }
            drops.into(on.left, on.right)
            for (i in 0 until HANDFUL) { l[i] += on.left[i] + 0.28 * rooms[0].of(on.left[i]); r[i] += on.right[i] + 0.28 * rooms[1].of(on.right[i]) }
        }
        private companion object { val DRIPS = doubleArrayOf(84.0, 81.0, 84.0, 79.0, 86.0) }
    }

    /** A room in which nobody says anything: hardly anything, but not nothing, and a small clock on the wall. */
    private class Indoors(chance: () -> Chance) : Layer() {
        private val a = chance()
        private val b = chance()
        private val m = chance()
        private val la = Band(0.7).to(210.0)
        private val lb = Band(0.7).to(210.0)
        private val ua = Under(420.0)
        private val ub = Under(420.0)
        private val rooms = List(2) { Room(0.9, 3000.0, RATE, it) }
        private val ticks = List(2) { WorldSound.clock(it == 1) }.map { fine -> DoubleArray(fine.size / 2) { Ears.halved(fine, 2 * it) } }
        private val aside = Ears.sides(0.45)
        private var n = -(0.55 * RATE).toInt()

        override fun make(l: DoubleArray, r: DoubleArray) {
            for (i in 0 until HANDFUL) {
                val x = 0.6 * m.noise()
                val ticks = if (n < 0) 0.0 else ticks[n / BEAT % 2].let { if (n % BEAT < it.size) 0.085 * it[n % BEAT] else 0.0 }
                n++
                val left = 0.22 * EVEN * ua.of(la.of(0.6 * a.noise() + x)) + aside.first * ticks
                val right = 0.22 * EVEN * ub.of(lb.of(0.6 * b.noise() + x)) + aside.second * ticks
                l[i] += left + 0.22 * rooms[0].of(left)
                r[i] += right + 0.22 * rooms[1].of(right)
            }
        }
        private companion object { const val BEAT = RATE * 4 / 5 }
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

        override fun make(l: DoubleArray, r: DoubleArray) {
            t += EACH
            if (t > long) { t = -by.from(9.0, 26.0); long = by.from(2.5, 5.0); loud = by.from(0.4, 1.0) }
            val from = a
            a = if (t <= 0) 0.0 else loud * smooth(t / 0.3) * smooth((long - t) / (0.7 * long)) * (0.35 + 0.65 * rolls.next())
            if (a == 0.0 && from == 0.0) return
            for (i in l.indices) { val x = 5.5 * (from + (a - from) * i / HANDFUL) * deeper.of(deep.of(low.noise())); l[i] += x; r[i] += x }
        }
    }

    // ------------------------------------------------------------ what is heard now and then

    /** Where whoever calls is far off: what they say comes from there, and the land says it again, softer and duller. */
    private class Land(size: Double, private val wet: Double, dull: Double, echo: Boolean = false, soft: Double? = null) {
        private val said = Both()
        private val rooms = List(2) { Room(size, dull, RATE, it) }
        private val softly = soft?.let { List(4) { _ -> Under(it) } }
        private val rocks = if (echo) List(2) { DoubleArray((0.93 * RATE).toInt()) } else null
        private var n = 0

        /** So many handfuls nothing has been said, and it has no more to say. */
        private var still = LAST
        fun hears(who: (Both) -> Unit) { said.clear(); who(said) }

        fun into(all: Both) {
            val some = said.left.any { it != 0.0 } || said.right.any { it != 0.0 }
            still = if (some) 0 else still + 1
            if (still > LAST) return
            for (ear in 0..1) {
                val (from, to, room) = Triple(said[ear], all[ear], rooms[ear])
                val rock = rocks?.get(ear)
                for (i in 0 until HANDFUL) {
                    var x = from[i]
                    if (rock != null) {
                        val k = (n + i) % rock.size
                        val once = rock[(k + rock.size - SOON) % rock.size]
                        val twice = rock[k]
                        rock[k] = x
                        x += 0.35 * once + 0.16 * twice
                    }
                    x += wet * room.of(x)
                    if (softly != null) x = softly[2 * ear + 1].of(softly[2 * ear].of(x))
                    to[i] += x
                }
            }
            n = (n + HANDFUL) % (0.93 * RATE).toInt()
        }
        private companion object { val LAST = (4 / EACH).toInt(); val SOON = (0.47 * RATE).toInt() }
    }

    /** What a note sounds like, so many seconds after it began. */
    private fun interface Tone { fun at(u: Double): Double }

    /** One that begins so many seconds after its call does, and is over after so [long]. It comes from the left (-1) or the right (1). */
    private class Note(val from: Double, val long: Double, loud: Double = 1.0, pan: Double = 0.0, val tone: Tone) {
        private val sides = Ears.sides(pan)
        val left = sides.first * loud
        val right = sides.second * loud
    }

    /** Somebody who calls, and then is quiet for [least] to [most] seconds, but only for [first] of them at the beginning. */
    private class Calls(private val by: Chance, first: Double, private val least: Double, private val most: Double, private val call: () -> List<Note>) : Layer() {
        private var notes = emptyList<Note>()

        /** The samples from the beginning of the call to now: less than none before it. */
        private var n = -(first * RATE).toLong()
        private var ends = 0L

        override fun make(l: DoubleArray, r: DoubleArray) {
            if (n >= ends) {
                if (ends > 0) n = -(by.from(least, most) * RATE).toLong()
                notes = call()
                ends = (notes.maxOf { it.from + it.long } * RATE).toLong() + 1
            }
            for (note in notes) {
                val from = (note.from * RATE).toLong() - n
                val to = from + (note.long * RATE).toLong()
                for (i in from.coerceAtLeast(0) until to.coerceAtMost(HANDFUL.toLong())) {
                    val x = note.tone.at((i - from) / RATE.toDouble())
                    l[i.toInt()] += note.left * x
                    r[i.toInt()] += note.right * x
                }
            }
            n += HANDFUL
        }
    }

    /** One that is whistled: from one height to another, on a bend, more or less [rich], and it may flutter. */
    private fun whistle(from: Double, long: Double, first: Double, last: Double, bend: Double, rich: Double, loud: Double, pan: Double, flutter: Double = 0.0): Note {
        val (a, b) = hertzOf(first) to hertzOf(last)
        val third = if (3 * maxOf(a, b) < RATE * 0.45) 0.4 * rich else 0.0
        val (up, down) = min(0.018, long * 0.4) to min(0.05, long * 0.5)
        var turn = 0.0
        return Note(from, long, loud, pan) { u ->
            val k = u / long
            turn += TAU * a * (b / a).pow(smooth(k)) * (1 + bend * sin(PI * k)) / RATE
            smooth(u / up) * smooth((long - u) / down) * (if (flutter > 0) 0.55 + 0.45 * sin(TAU * flutter * u) else 1.0) * (sin(turn) + rich * sin(2 * turn) + third * sin(3 * turn))
        }
    }

    /** At home, near by: two notes in turn. */
    private fun pairs(by: Chance): List<Note> = List(2 * (2 + by.of(2))) { k ->
        if (k % 2 == 0) whistle(0.19 * k, 0.10, 103.0, 103.2, 0.01, 0.08, 0.034, -0.55) else whistle(0.19 * k, 0.13, 100.0, 99.7, 0.01, 0.08, 0.034, -0.55)
    }

    /** High up and far: it climbs and does not stop. */
    private fun lark(by: Chance): List<Note> {
        var at = 0.0
        val many = 15 + by.of(9)
        return List(many) { k ->
            val long = by.from(0.045, 0.10)
            val note = LARK[by.of(LARK.size)]
            whistle(at, long, note, note + by.from(-1.5, 2.0), 0.02, 0.05, 0.019 * sin(PI * (k + 1) / (many + 2)), 0.5, if (k % 5 == 4) 44.0 else 0.0).also { at += long + by.from(0.008, 0.045) }
        }
    }
    private fun answer(by: Chance): List<Note> = by.from(0.9, 1.1).let { loud -> listOf(whistle(0.0, 0.16, 96.0, 98.0, 0.0, 0.08, 0.018 * loud, 0.3), whistle(0.25, 0.22, 100.0, 96.0, 0.0, 0.08, 0.021 * loud, 0.3)) }

    /** One passes, from the one side to the other. */
    private fun bee(by: Chance): List<Note> {
        val long = by.from(3.6, 4.8)
        val way = if (by.of(2) == 0) 1 else -1
        val drift = Drift(by, 0.15 * RATE / HANDFUL, 0.5 * RATE / HANDFUL)
        val soft = Under(1600.0)
        var turn = 0.0
        var last = 0.0
        fun hums(v: Double): Double {
            turn += 196 * (1 + 0.10 * (drift.next() - 0.5) - 0.06 * v) / RATE
            val r = turn % 1.0
            return sin(PI * v).pow(2) * soft.of(2 * r - 1 + 0.6 * sin(TAU * 2 * turn))
        }
        // The same sound for both ears, each as loud as it is on its side by then.
        return listOf(-1.0, 1.0).map { ear ->
            Note(0.0, long, 0.024, ear) { u ->
                val v = u / long
                val q = (way * mix(-0.9, 0.8, v) + 1) * PI / 4
                if (ear < 0) last = hums(v)
                last * if (ear < 0) cos(q) else sin(q)
            }
        }
    }

    /** A flute high up in a tree: low for a bird, slow, and never the same twice. */
    private fun flute(by: Chance): List<Note> {
        var at = 0.0
        val says = FLUTES[by.of(FLUTES.size)].map { note -> val long = by.from(0.16, 0.30); whistle(at, long, note, note + by.from(-1.0, 1.5), 0.012, 0.10, 0.026, 0.4).also { at += long + by.from(0.03, 0.09) } }
        return says + List(5) { whistle(at, 0.05, 103.0 + by.of(6), 100.0 + by.of(5), 0.03, 0.05, 0.009, 0.4).also { at += 0.062 } }
    }
    private fun cuckoo(by: Chance): List<Note> = List(2 + by.of(2)) { it }.flatMap { k -> listOf(whistle(1.28 * k, 0.20, 76.0, 76.0, -0.004, 0.06, 0.024, -0.7), whistle(1.28 * k + 0.35, 0.30, 72.0, 72.0, -0.004, 0.06, 0.024, -0.7)) }

    /** A woodpecker, far in. */
    private fun pecks(by: Chance): List<Note> {
        var at = 0.0
        val many = 12 + by.of(6)
        return List(many) { k -> Note(at, PECK.size / RATE.toDouble() - 0.001, 0.055 * sin(PI * (k + 2) / (many + 3)), -0.35) { u -> PECK[(u * RATE).roundToInt().coerceIn(PECK.indices)] }.also { at += 0.062 - 0.0012 * k } }
    }

    /** A bird of the rocks. */
    private fun cliff(by: Chance): List<Note> = by.from(-0.5, 0.5).let { pan ->
        if (by.of(3) == 0) listOf(whistle(0.0, 0.38, 93.0, 90.0, 0.04, 0.22, 0.014, pan)) else listOf(whistle(0.0, 0.34, 93.0, 91.0, 0.04, 0.22, 0.021, pan), whistle(0.55, 0.42, 93.0, 88.0, 0.04, 0.22, 0.018, pan))
    }

    /** A cry or a few, down from a high note, far out over the water. */
    private fun gulls(by: Chance): List<Note> = by.from(-0.7, 0.7).let { pan -> List(2 + by.of(2)) { k -> whistle(0.42 * k + by.from(0.0, 0.06), by.from(0.24, 0.36), 89.0, 84.5, 0.05, 0.55, 0.017 * by.from(0.6, 1.0), pan) } }

    /** A small one at home: one note, and it waits. */
    private fun owlet(by: Chance): List<Note> = listOf(whistle(0.0, 0.42, 88.0, 86.0, 0.0, 0.05, by.from(0.009, 0.015), 0.35))

    /** One of wood by the water, far off: it says that once or twice. */
    private fun frogs(by: Chance): List<Note> = List(1 + by.of(2)) { k ->
        Note(1.05 * k, FROG.size / RATE.toDouble() - 0.001, FROGS, -0.7) { u -> FROG[(u * RATE).roundToInt().coerceIn(FROG.indices)] }
    }

    /** In the woods. One long, one short, and a last one that is longer still. Now and then there is only the first, or another one answers from further off. */
    private fun owls(by: Chance): List<Note> {
        val hertz = 392 * by.from(0.985, 1.01)
        val loud = by.from(0.5, 1.0)
        fun hoo(from: Double, long: Double, hertz: Double, loud: Double) = Note(from, long, loud, -0.4) { u ->
            val turns = TAU * (hertz * u - 14 * u * u)
            sin(PI * u / long).coerceAtLeast(0.0).pow(0.6) * (sin(turns) + 0.24 * sin(2 * turns))
        }
        val slow = by.from(0.92, 1.12)
        val how = by.of(5)
        val it = if (how == 0) listOf(hoo(0.0, 0.7 * slow, hertz, loud)) else listOf(hoo(0.0, 0.5 * slow, hertz, loud), hoo(0.8 * slow, 0.2, hertz, loud), hoo(1.12 * slow, 0.6 * slow, hertz, loud))
        if (how != 1) return it
        val later = by.from(2.6, 4.2)
        return it + hoo(later, 0.55, hertz * 0.84, loud * 0.35) + hoo(later + 0.8, 0.7, hertz * 0.84, loud * 0.35)
    }

    /** A cricket far off: its stroke is soft, and it rests for longer than it sings. */
    private class Cricket(val hertz: Double, val each: Double, val loud: Double, val pan: Double, val first: Double)
    private fun chirps(by: Chance, one: Cricket): List<Note> {
        var at = 0.0
        val many = 5 + by.of(8)
        return List(many) { it }.flatMap { k ->
            val loud = one.loud * sin(PI * (k + 0.7) / (many + 0.4)).pow(0.6) * by.from(0.8, 1.0)
            val own = one.hertz * by.from(0.997, 1.003)
            val from = at
            at += one.each * by.from(0.97, 1.03)
            List(3) { s ->
                Note(from + 0.036 * s, 0.024, loud * (0.7 + 0.15 * s), one.pan) { u -> val p = TAU * own * (u - 0.03 * u * u / 0.048); sin(PI * u / 0.024).pow(2) * (sin(p) + 0.1 * sin(2 * p)) }
            }
        }
    }

    /** Those of the drops that fall near by: a few in every moment. */
    private fun drops(by: Chance): List<Note> = List(9) { i ->
        val hertz = by.from(900.0, 2900.0)
        val dies = by.from(70.0, 240.0)
        val loud = 0.18 * abs(by.noise()).pow(2.5)
        Note(i * 0.055 + by.from(0.0, 0.055), 0.07, loud, by.from(-0.8, 0.8)) { u -> min(1.0, u / 0.0012) * min(1.0, (0.07 - u) / 0.01) * exp(-u * dies) * sin(TAU * hertz * u) }
    }
}

/** So many samples are made at once, and that is so many seconds of it. */
private const val HANDFUL = 64
private const val EACH = HANDFUL / RATE.toDouble()

/** What two ears hear in that time. */
private class Both {
    val left = DoubleArray(HANDFUL)
    val right = DoubleArray(HANDFUL)
    operator fun get(ear: Int): DoubleArray = if (ear == 0) left else right
    fun clear() { left.fill(0.0); right.fill(0.0) }
}

/** So much nearer everything comes in that time to how loud it should be. */
private const val SOFTLY = 0.018

/** Noise has as much of each height in it as there is of it: of what is worked with at a finer rate half lies beyond what can be heard here. */
private const val EVEN = 0.7071067811865476

/** Music is about a quarter as loud there as a tune that somebody has asked for, and rests for so many seconds before it is played again. */
private const val MUSIC = 3.2
private const val RESTS = 4

/** The notes a lark takes as it likes, and what a flute in the trees says. */
private val LARK = doubleArrayOf(98.0, 100.0, 103.0, 105.0, 108.0)
private val FLUTES = listOf(doubleArrayOf(93.0, 98.0, 96.0), doubleArrayOf(96.0, 100.0, 98.0, 93.0), doubleArrayOf(98.0, 96.0, 91.0, 93.0), doubleArrayOf(91.0, 96.0, 100.0))

/** So loud that frog is beside the crickets. */
private const val FROGS = 0.018

/** One stroke of a woodpecker, and what a frog of wood says: for one ear. */
private val PECK by lazy { WorldSound.pecks().let { fine -> DoubleArray(fine.size / 2) { Ears.halved(fine, 2 * it) } } }
private val FROG by lazy { WorldSound.frog().left.let { fine -> DoubleArray(fine.size / 2) { Ears.halved(fine, 2 * it) } } }

/** How loud a [share] of something is: two that are half there are together as loud as one, as they have nothing to do with one another. */
private fun part(share: Double): Double = sin(PI / 2 * share.coerceIn(0.0, 1.0))

/** What is about so high of whatever goes in, as [Band], but true to its number up to where this rate ends, and as loud there as it would be without an end. */
private class Reed(private val q: Double) {
    private var a1 = 0.0
    private var a2 = 0.0
    private var b0 = 0.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var one = 0.0
    private var two = 0.0
    fun to(hertz: Double) {
        val w = TAU * hertz / RATE
        val dies = 1 / (2 * q)
        a1 = -2 * exp(-dies * w) * cos(w * sqrt(1 - dies * dies))
        a2 = exp(-2 * dies * w)
        // Its two swings are given. What goes into them is weighed so that it is right in the middle and at the end.
        val up = sin(w / 2).pow(2)
        val down = 1 - up
        val (p, r) = (1 + a1 + a2).pow(2) to (1 - a1 + a2).pow(2)
        val r1 = p * down + r * up - 16 * a2 * down * up
        val r2 = -p + r - 16 * a2 * (down - up)
        val s2 = (r1 - r2 * up) / (4 * up * up)
        val s1 = r2 + 4 * (up - down) * s2
        val v = -0.5 * sqrt(s1.coerceAtLeast(0.0))
        val u = 0.5 * (sqrt((s2 + v * v).coerceAtLeast(0.0)) - v)
        b0 = q * u
        b1 = q * v
        b2 = -b0 - b1
    }
    fun of(x: Double): Double {
        val y = b0 * x + one
        one = b1 * x - a1 * y + two
        two = b2 * x - a2 * y
        return y
    }
}

/** What is lower than [hertz] of it, as [Under], but falling as it does at a finer rate. */
private class Slope(hertz: Double) {
    private var b0 = 0.0
    private var b1 = 0.0
    private var a = 0.0
    private var x1 = 0.0
    private var y = 0.0
    init { to(hertz) }
    fun to(hertz: Double) {
        val fine = exp(-PI * hertz / RATE)
        a = fine * fine
        val end = (1 - fine) / sqrt(1 + a) * (1 + a) / (1 - a)
        val c = (1 - end) / (1 + end)
        b0 = (1 - a) / (1 + c)
        b1 = b0 * c
    }
    fun of(x: Double): Double { y = b0 * x + b1 * x1 + a * y; x1 = x; return y }
}

/** Something small that is struck, one sample after the other. */
private class Swings(private vararg val all: Swing) {
    private val c = DoubleArray(all.size) { all[it].loud }
    private val s = DoubleArray(all.size)
    private val less = DoubleArray(all.size) { exp(-6.9078 / (all[it].long * RATE)) }
    private val dc = DoubleArray(all.size) { less[it] * cos(TAU * all[it].hertz / RATE) }
    private val ds = DoubleArray(all.size) { less[it] * sin(TAU * all[it].hertz / RATE) }
    private var n = 0
    fun next(): Double {
        var x = 0.0
        for (k in all.indices) { x += s[k]; val t = s[k] * dc[k] + c[k] * ds[k]; c[k] = c[k] * dc[k] - s[k] * ds[k]; s[k] = t }
        return if (++n >= 11) x else x * (0.5 - 0.5 * cos(PI * n / 11))
    }
}
