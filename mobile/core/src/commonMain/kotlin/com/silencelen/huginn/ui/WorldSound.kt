package com.silencelen.huginn.ui

import com.silencelen.huginn.ui.Ears.Companion.many
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Each small thing there is to be heard in the garden, and in how many [versions]. How loud each is stands in [SoundLevels]. */
enum class WorldPiece(val versions: Int = 1) {
    /** Somebody taps at something that is alive: at the egg, or at a sign the buddy has left. */
    TAP(4),

    /** The buddy is petted: a few notes, and it purrs. */
    PET(VoiceSound.PURRS),

    /** That purr alone, the lower one of an old buddy, and what it hums: the last one is made of its own tune ([WorldSound.hum]). */
    PURR(VoiceSound.PURRS), OLD_PURR(VoiceSound.PURRS), HUM,

    /** It is lifted off the ground, and it falls: from a little over it, from higher up, and from far up. */
    LIFT(2), FALLS(3),

    /** Two small bites of something it has been given, and something that is put on. */
    TREAT(2), CLOTH(2),

    /** Its ball: each time it touches the ground it is softer. */
    THROWN(2), BOUNCE(3), CAUGHT(2), BROUGHT,

    /** A bush that somebody looks behind, and there it is. */
    RUSTLE(3), FOUND,

    /** A hole in the sand: nowhere near, near, close, and there it is. */
    DIG(4),

    /** What they roast is golden, a kite takes off, a stone touches the water for so many times, and goes under. */
    HISS, FLUTTER, HOP(8), SINKS,

    /** A picture is taken, and slides out. */
    CLICK(2), PRINT,

    DOOR_OPEN, DOOR_SHUT,

    /** A foot in the snow, the left one and the right one in turn, and on a ladder. */
    STEP(8), RUNG(3),

    /** One lantern after the other, and a rocket that has burst far away. */
    LANTERN(8), FIREWORK(4),

    /** Huginn: four beats of its wings as it comes and one as it lets go, the egg is down, it lands, and what it says. */
    FLAP(5), EGG_DOWN, LANDS, CROAK,

    /** An egg hatches: it rocks, cracks and opens, as long as that is seen, or it only opens where nothing moves. */
    HATCH, HATCHED,

    NEW_WORK, PARTY, TREASURE,

    /** It calls its person on the desktop, as somebody waits for them: two notes with a closed mouth, the second one higher. */
    CALL,
}

/**
 * All of [WorldPiece] as sound. What is touched and done often is of wood: small, near, dry and soon over. What is there once is a
 * music box, and so is Huginn. All notes are of one scale, C D E G A, so that nothing is out of tune with anything else, and a new
 * work is always G C D E. Making one of them takes some milliseconds: nobody does that on the window's thread.
 */
object WorldSound {
    /** The [which]th version of [piece], as loud as it is meant to be. */
    fun of(piece: WorldPiece, which: Int = 0): SmallSound {
        val n = which.coerceIn(0, piece.versions - 1)
        val lufs = SoundLevels.of(piece, n)
        return when (piece) {
            WorldPiece.TAP -> Wood.tap(n).played(lufs)
            WorldPiece.PET -> pet(n)
            WorldPiece.PURR -> alone(VoiceSound.purr(n), lufs)
            WorldPiece.OLD_PURR -> alone(lower(VoiceSound.purr(n)), lufs)
            WorldPiece.HUM -> SmallSound(ShortArray(0))
            WorldPiece.LIFT -> Wood.lift(n).played(lufs)
            WorldPiece.FALLS -> Wood.falls(n).played(lufs)
            WorldPiece.TREAT -> Wood.bites(n).played(lufs)
            WorldPiece.CLOTH -> Wood.cloth(n).played(lufs)
            WorldPiece.THROWN -> Wood.thrown(n).played(lufs)
            WorldPiece.BOUNCE -> Wood.bounce(n).played(lufs)
            WorldPiece.CAUGHT -> Wood.caught(n).played(lufs)
            WorldPiece.BROUGHT -> Wood.brought().played(lufs)
            WorldPiece.RUSTLE -> Wood.rustle(n).played(lufs)
            WorldPiece.FOUND -> Wood.found().aside(0.15).played(lufs)
            WorldPiece.DIG -> Wood.dig(n).played(lufs)
            WorldPiece.HISS -> Wood.hiss().played(lufs)
            WorldPiece.FLUTTER -> Wood.flutter().played(lufs)
            WorldPiece.HOP -> SmallSound(GardenSound.hop(n))
            WorldPiece.SINKS -> SmallSound(GardenSound.sinks())
            WorldPiece.CLICK -> Wood.click(n).played(lufs)
            WorldPiece.PRINT -> Wood.print().played(lufs)
            WorldPiece.DOOR_OPEN -> Wood.doorOpen().played(lufs)
            WorldPiece.DOOR_SHUT -> Wood.doorShut().played(lufs)
            WorldPiece.STEP -> SmallSound(GardenSound.step(n))
            WorldPiece.RUNG -> Wood.rung(n).played(lufs)
            WorldPiece.LANTERN -> MusicBox.lantern(n).played(lufs)
            WorldPiece.FIREWORK -> burst(n).played(lufs)
            WorldPiece.FLAP -> MusicBox.flap(n).aside(COMES[n]).played(lufs)
            WorldPiece.EGG_DOWN -> MusicBox.eggDown().played(lufs)
            WorldPiece.LANDS -> MusicBox.lands().aside(0.1).played(lufs)
            WorldPiece.CROAK -> MusicBox.croak().aside(0.1).played(lufs)
            WorldPiece.HATCH -> MusicBox.hatch().played(lufs)
            WorldPiece.HATCHED -> MusicBox.hatched().played(lufs)
            WorldPiece.NEW_WORK -> MusicBox.newWork().played(lufs)
            WorldPiece.PARTY -> MusicBox.party().played(lufs)
            WorldPiece.TREASURE -> MusicBox.found().played(lufs)
            WorldPiece.CALL -> alone(VoiceSound.softly(VoiceSound.hum(CALLS)), lufs)
        }
    }

    /** What it hums, as loud as that is meant to be. */
    fun hum(bars: List<TuneBar>): SmallSound = alone(VoiceSound.softly(VoiceSound.hum(bars)), SoundLevels.of(WorldPiece.HUM))

    private val CALLS = listOf(TuneBar(0, 2, 64), TuneBar(3, 4, 69))

    /** Huginn comes from the right, and is nearly in the middle once it lets go of the egg. */
    private val COMES = listOf(0.75, 0.53, 0.31, 0.09, 0.15)

    /** One that has been made for one ear, so loud. */
    private fun alone(samples: ShortArray, lufs: Double): SmallSound = SmallSound(samples.levelled(lufs))

    /** The purr is under the notes, and goes on for longer than they do. */
    private fun pet(n: Int): SmallSound {
        val purr = of(WorldPiece.PURR, n).samples
        val notes = Wood.pet(n).played(NOTES).samples
        fun ear(n: Int) = DoubleArray(purr.size) { i -> (purr[i] + if (2 * i < notes.size) notes[2 * i + n].toInt() else 0) / Short.MAX_VALUE.toDouble() }
        return levelled(ear(0), ear(1), SoundLevels.of(WorldPiece.PET, n))
    }

    /** The same purr of a larger chest: slower and lower by a fourth. */
    private fun lower(purr: ShortArray): ShortArray = ShortArray((purr.size / LOWER).toInt()) { i ->
        val at = i * LOWER
        val k = at.toInt()
        val u = at - k
        (purr[k] * (1 - u) + (if (k + 1 < purr.size) purr[k + 1].toInt() else 0) * u).toInt().toShort()
    }
    private const val LOWER = 0.75

    /** So loud are the notes of a pet by themselves: well over the purr, which is under them. */
    private const val NOTES = -23.0

    /** A rocket that has burst, far away: a soft thud that rolls off the hills, and what crackles of it after that. */
    private fun burst(n: Int): Ears {
        val by = Chance(300 + n)
        val ears = Ears(1.9)
        val thud = DoubleArray(many(0.7)).also { x ->
            val deep = Under(190.0 + 30 * n, Ears.FINE)
            val deeper = Under(260.0, Ears.FINE)
            for (i in x.indices) { val u = i / Ears.FINE.toDouble(); x[i] = min(1.0, u / 0.006) * exp(-u * (9.0 - n)) * deeper.of(deep.of(by.noise())) }
        }
        val aside = by.from(-0.5, 0.5)
        ears.put(thud, 0.0, 6.0, aside)
        ears.put(struck(0.4, 4.0, Swing(98.0 - 9 * n, 1.0, 0.34), Swing(147.0, 0.4, 0.2)), 0.0, 0.30, aside)
        for (k in 0 until 16 + 4 * n) ears.put(tick(by.from(1400.0, 3200.0), 2.0, by.from(2.0, 5.0), 1.0, by.of(100_000)), 0.16 + 0.75 * by.from(0.0, 1.0).pow(1.4), 0.10 * by.from(0.2, 1.0), aside + by.from(-0.3, 0.3))
        return ears.room(3.0, 0.8, 1900.0).ends(0.2)
    }

    // The pictures' own times of an egg that hatches, in seconds.
    private val LEANS = doubleArrayOf(0.0, 0.12, 0.66, 0.78, 1.32, 1.43)
    private val CRACKS = doubleArrayOf(0.24, 0.90, 1.54)
    private const val OPENS = 2.06
    private const val HOPS = 2.32
    private const val STANDS = 2.48

    /** A box of wooden toys: wood, felt, cork and a bit of string. */
    private object Wood {
        private fun bar(midi: Int, vel: Double): DoubleArray {
            val f = hertzOf(midi.toDouble())
            val k = sqrt(523 / f)
            return sum(
                0.62, Part(struck(0.6, 1.7 - 1.0 * vel, Swing(f, 1.0, 0.50 * k), Swing(f * 1.004, 0.25, 0.34 * k), Swing(f * 3.93, 0.24 * vel, 0.13 * k), Swing(f * 9.2, 0.06 * vel, 0.05)), 0.0, 0.8 * vel),
                Part(tick(2100.0, 1.1, 2.6, 0.5, midi * 13), 0.0, 0.28 * vel * vel),
            )
        }

        /** Something hollow that is knocked at. */
        private fun knock(f: Double, vel: Double): DoubleArray = sum(
            0.24, Part(struck(0.22, 0.9 - 0.4 * vel, Swing(f, 1.0, 0.115), Swing(f * 1.53, 0.55, 0.09), Swing(f * 2.31, 0.42, 0.065), Swing(f * 3.17, 0.22 * vel, 0.045), Swing(f * 4.62, 0.12 * vel, 0.028)), 0.0, 0.6 * vel),
            Part(tick(min(4200.0, f * 4.2), 1.2, 2.0, 0.6, f.toInt()), 0.0, 0.30 * vel),
        )
        private fun felt(vel: Double): DoubleArray {
            var turn = 0.0
            val x = DoubleArray(many(0.16)) { i ->
                val u = i / Ears.FINE.toDouble()
                turn += TAU * (300 - 90 * smooth(u / 0.06)) / Ears.FINE
                vel * min(1.0, u / 0.003) * exp(-u * 34) * (sin(turn) + 0.5 * sin(2.02 * turn) + 0.18 * sin(3.1 * turn))
            }
            return sum(0.17, Part(x, 0.0, 0.75), Part(tick(520.0, 0.7, 9.0, 1.0, 3), 0.0, 0.55 * vel))
        }

        /** A pop: the hole is small, and soon large. */
        private fun cork(vel: Double): DoubleArray {
            var turn = 0.0
            val x = DoubleArray(many(0.09)) { i -> val u = i / Ears.FINE.toDouble(); turn += TAU * (420 + 900 * smooth(u / 0.022)) / Ears.FINE; vel * min(1.0, u / 0.0015) * exp(-u * 62) * sin(turn) }
            return sum(0.1, Part(x, 0.0, 1.0), Part(tick(1700.0, 1.0, 2.0, 1.0, 8), 0.0, 0.25 * vel))
        }

        /** A wooden frog whose back is stroked with a stick. */
        fun ribs(seconds: Double, from: Double, to: Double, low: Double, high: Double, loud: Double, seed: Int): DoubleArray {
            val y = DoubleArray(many(seconds + 0.1))
            val by = Chance(seed)
            var t = 0.0
            while (t < seconds) {
                val u = t / seconds
                val e = sin(PI * min(1.0, u * 0.93 + 0.07)).pow(0.7) * by.from(0.75, 1.0)
                val f = mix(low, high, u) * by.from(0.985, 1.015)
                y.add(struck(0.07, 1.1, Swing(f, 1.0, 0.055), Swing(f * 1.9, 0.5, 0.04), Swing(f * 3.1, 0.22, 0.025)), t, loud * e)
                t += 1 / (mix(from, to, u) * by.from(0.95, 1.05))
            }
            return y
        }
        private fun creak(seconds: Double, from: Double, to: Double, loud: Double, seed: Int): DoubleArray {
            val y = DoubleArray(many(seconds + 0.08))
            val by = Chance(seed)
            var t = 0.0
            while (t < seconds) {
                val u = t / seconds
                val e = sin(PI * u) * by.from(0.5, 1.0)
                val up = 1 + 0.10 * u
                y.add(struck(0.05, 0.5, Swing(640 * up, 1.0, 0.032), Swing(1090 * up, 0.7, 0.026), Swing(1780 * up, 0.35, 0.018), Swing(2650.0, 0.12, 0.012)), t, loud * e)
                t += 1 / (mix(from, to, u) * by.from(0.88, 1.12))
            }
            return y
        }

        /** Leaves that are shaken: many small ones, and not one hiss. */
        private fun leaves(seconds: Double, many: Int, least: Double, most: Double, seed: Int): DoubleArray {
            val by = Chance(seed)
            val y = DoubleArray(many(seconds + 0.05))
            repeat(many) {
                val u = by.from(0.0, 1.0).pow(1.2)
                val loud = by.from(0.15, 1.0).pow(1.6) * sin(PI * min(1.0, u * 1.1 + 0.06))
                y.add(tick(by.from(least, most), 1.6, by.from(1.5, 6.0), loud, by.of(100_000)), u * seconds, 1.0)
            }
            return y
        }
        private fun DoubleArray.add(x: DoubleArray, at: Double, loud: Double) { val from = many(at); for (i in 0 until min(x.size, size - from)) this[from + i] += loud * x[i] }
        private fun Ears.near(): Ears = room(0.35, 0.16, 3800.0).ends()

        /** Each is a little different: how high the knock is, and the two notes after it. */
        fun tap(n: Int): Ears {
            val knocks = doubleArrayOf(620.0, 588.0, 655.0, 604.0)
            val (a, b) = listOf(79 to 84, 76 to 81, 81 to 84, 76 to 79)[n]
            return Ears(0.75).put(knock(knocks[n], 0.5), 0.0, 0.5).put(bar(a, 0.55), 0.012, 0.55).put(bar(b, 0.5), 0.105 - 0.008 * n, 0.6, 0.05).put(felt(0.4), 0.26, 0.25).near()
        }

        private val PETS = listOf(intArrayOf(72, 76, 79), intArrayOf(76, 79, 81), intArrayOf(79, 84, 88))
        fun pet(i: Int): Ears {
            val ears = Ears(1.35)
            ears.put(ribs(0.62, if (i == 1) 22.0 else 26.0, if (i == 1) 27.0 else 22.0, doubleArrayOf(430.0, 470.0, 400.0)[i], doubleArrayOf(480.0, 420.0, 470.0)[i], 0.55, 20 + i), 0.0, 0.55, -0.1)
            for (k in 0 until 3) ears.put(bar(PETS[i][k], 0.42 + 0.06 * k), 0.05 + doubleArrayOf(0.13, 0.15, 0.11)[i] * k, 0.5, -0.12 + 0.12 * k)
            return ears.near()
        }

        /** A small breath, as it leaves the ground. */
        fun lift(n: Int): Ears = Ears(0.42).put(swish(0.26, 420.0, 980.0 + 120 * n, 0.8, 1.0, 0.42, 141 + n).under(2100.0), 0.0, 0.8).put(knock(520.0 + 40 * n, 0.3), 0.004, 0.16).near()

        /** The higher it was the more of it is thud, and from far up it bounces. */
        fun falls(n: Int): Ears {
            val ears = Ears(0.62).put(felt(0.6 + 0.2 * n), 0.0, 0.6).put(knock(392.0 - 40 * n, 0.5 + 0.2 * n), 0.0, 0.35 + 0.15 * n)
            if (n > 0) ears.put(knock(440.0, 0.4), 0.13 + 0.02 * n, 0.16 * n).put(felt(0.4), 0.13 + 0.02 * n, 0.2 * n)
            if (n > 1) ears.put(leaves(0.16, 14, 700.0, 1700.0, 151).under(2400.0), 0.01, 0.35)
            return ears.near()
        }

        /** It bites twice, and the second one is smaller. */
        fun bites(n: Int): Ears {
            val ears = Ears(0.85)
            for (k in 0..1) {
                val at = (0.29 + 0.03 * n) * k
                ears.put(knock((980.0 - 90 * n) * (1 + 0.12 * k), 0.55), at, 0.42 - 0.12 * k, -0.05 + 0.1 * k).put(leaves(0.07, 11 - 3 * k, 1100.0, 2600.0, 161 + 7 * n + k).under(3400.0), at + 0.004, 0.8 - 0.2 * k)
                ears.put(felt(0.35), at + 0.02, 0.25)
            }
            return ears.put(bar(84, 0.35), 0.62, 0.22, 0.1).near()
        }

        fun cloth(n: Int): Ears = Ears(0.6).put(swish(0.20, 520.0, 1250.0, 0.8, 1.0, 0.5, 171 + n).under(2600.0), 0.0, 0.6, -0.15).put(swish(0.17, 1300.0, 620.0, 0.8, 1.0, 0.35, 181 + n).under(2600.0), 0.17, 0.5, 0.15).put(felt(0.4), 0.30, 0.10).near()

        fun thrown(n: Int): Ears = Ears(0.6).put(swish(0.34, 700.0, 1700.0 + 150 * n, 1.0, 1.0, 0.35, 31 + n), 0.0, 0.5, -0.2).put(knock(840.0 - 56 * n, 0.5), 0.0, 0.5, -0.2).put(creak(0.10, 90.0, 60.0, 0.4, 3 + n), 0.02, 0.25, -0.2).near()
        fun bounce(i: Int): Ears = 0.56.pow(i).let { v -> Ears(0.5).put(knock(430 * (1 + 0.09 * i), 0.9), 0.0, 0.9 * v, 0.1 + 0.08 * i).put(felt(0.9), 0.0, 0.5 * v, 0.1).put(tick(1500.0, 0.8, 7.0, 1.0, 50 + i), 0.002, 0.10 * v, 0.1).near() }
        fun caught(n: Int): Ears = Ears(0.9).put(felt(0.8), 0.0, 0.6, 0.25).put(knock(560.0, 0.5), 0.0, 0.4, 0.25).put(bar(79 + 2 * n, 0.5), 0.10, 0.5, 0.2).put(bar(84 + 4 * n, 0.62), 0.21, 0.6, 0.2).near()
        fun brought(): Ears = Ears(0.6).put(felt(0.6), 0.0, 0.5, 0.05).put(knock(470.0, 0.5), 0.0, 0.4, 0.05).put(knock(520.0, 0.35), 0.12, 0.22, 0.1).near()

        fun rustle(n: Int): Ears {
            val ears = Ears(0.6).put(leaves(0.46, 46, 1200.0, 2800.0, 61 + 10 * n).under(3600.0), 0.0, 0.8, -0.05)
            val by = Chance(62 + 10 * n)
            for (k in 0 until 7) { val hertz = by.from(800.0, 1500.0); val at = 0.02 + 0.06 * k + by.from(0.0, 0.03); val loud = 0.42 * by.from(0.5, 1.0); ears.put(knock(hertz, 0.35), at, loud, by.from(-0.3, 0.3)) }
            return ears.near()
        }
        fun found(): Ears {
            val ears = Ears(1.5).put(cork(0.9), 0.0, 0.5)
            for ((k, note) in listOf(79, 84, 88).withIndex()) ears.put(bar(note, 0.72), 0.03 + 0.085 * k, 0.66, -0.15 + 0.15 * k)
            return ears.put(felt(0.9), 0.62, 0.6, 0.15).put(bar(72, 0.6), 0.62, 0.4, -0.1).put(bar(79, 0.6), 0.645, 0.45).put(bar(88, 0.62), 0.67, 0.5, 0.12).put(bar(96, 0.4), 0.78, 0.25, 0.2).near()
        }

        /** Earth, and the nearer the brighter. The last one is on wood. */
        fun dig(n: Int): Ears {
            val ears = Ears(0.55)
            val top = doubleArrayOf(900.0, 1500.0, 2500.0, 2500.0)[n]
            ears.put(felt(0.8), 0.0, 0.45 - 0.05 * n).put(leaves(0.20, 26, 0.35 * top, top, 191 + n).under(1.3 * top), 0.0, 1.0, -0.05).put(tick(0.45 * top, 0.7, 12.0, 1.0, 201 + n), 0.0, 0.5)
            ears.put(leaves(0.16, 10, 0.3 * top, 0.8 * top, 211 + n).under(top), 0.22, 0.6, 0.15)
            if (n == 2) ears.put(bar(76, 0.35), 0.05, 0.16)
            if (n == 3) ears.put(knock(784.0, 0.8), 0.03, 0.55).put(knock(1046.0, 0.5), 0.11, 0.3, 0.1)
            return ears.near()
        }

        /** Something small in the heat: it hisses, and spits a little. */
        fun hiss(): Ears {
            val by = Chance(221)
            val band = Band(0.7, Ears.FINE).to(2300.0)
            val soft = Under(3600.0, Ears.FINE)
            val x = DoubleArray(many(0.6)) { i -> val u = i / Ears.FINE.toDouble(); smooth(u / 0.05) * exp(-u * 5.5) * (1 - smooth((u - 0.45) / 0.15)) * soft.of(band.of(by.noise())) }
            val ears = Ears(0.8).put(x, 0.0, 0.6)
            for (k in 0 until 9) ears.put(tick(by.from(1300.0, 2600.0), 2.0, by.from(1.5, 4.0), 1.0, by.of(100_000)), by.from(0.03, 0.45), 0.35 * by.from(0.3, 1.0), by.from(-0.2, 0.2))
            return ears.put(bar(84, 0.4), 0.06, 0.12).near()
        }

        /** Paper and string in the wind, faster and faster, until it stands. */
        fun flutter(): Ears {
            val ears = Ears(1.0)
            var at = 0.0
            for (k in 0 until 9) { ears.put(swish(0.075, 520.0, 1150.0, 0.8, 1.0, 0.3, 231 + k).under(2600.0), at, 0.35 + 0.05 * k, -0.2 + 0.05 * k); at += 0.095 - 0.004 * k }
            return ears.put(swish(0.34, 700.0, 1300.0, 0.8, 1.0, 0.3, 241).under(2600.0), 0.52, 0.45, 0.25).near()
        }

        /** The shutter opens, and shuts. */
        fun click(n: Int): Ears = Ears(0.3).put(knock(1650.0 - 90 * n, 0.6), 0.001, 0.5).put(tick(2900.0, 1.4, 1.6, 1.0, 251 + n), 0.001, 0.35).put(knock(1240.0 + 60 * n, 0.55), 0.058, 0.42).put(tick(2300.0, 1.4, 2.0, 1.0, 253 + n), 0.058, 0.3).near()
        fun print(): Ears {
            val ears = Ears(0.75).put(swish(0.52, 620.0, 1300.0, 0.8, 1.0, 0.6, 261).under(2800.0), 0.0, 0.5)
            for (k in 0 until 11) ears.put(knock(880.0 + 12 * k, 0.3), 0.02 + 0.043 * k, 0.07)
            return ears.put(felt(0.3), 0.52, 0.10).near()
        }

        fun doorOpen(): Ears = Ears(0.75).put(knock(1250.0, 0.6), 0.0, 0.5, 0.1).put(knock(900.0, 0.5), 0.05, 0.4, 0.1).put(creak(0.30, 52.0, 88.0, 0.8, 81), 0.13, 0.55, 0.1).near()
        fun doorShut(): Ears = Ears(0.7).put(knock(330.0, 1.0), 0.0, 0.9, 0.1).put(felt(1.0), 0.0, 0.7, 0.1).put(knock(1150.0, 0.5), 0.055, 0.35, 0.1).room(0.9, 0.25, 2600.0).ends()
        fun rung(n: Int): Ears = Ears(0.4).put(knock(587.0 + 98 * n, 0.45), 0.0, 0.5, 0.05).put(felt(0.4), 0.0, 0.3).near()

        /** What a clock says on the wall. */
        fun clock(tock: Boolean): DoubleArray = knock(if (tock) 940.0 else 1180.0, 0.4)

        /** A woodpecker's one stroke. */
        fun pecks(): DoubleArray = knock(880.0, 0.5)
    }

    /** What the places need of wood, at the finer rate: a frog by the water, a clock and a woodpecker. */
    internal fun frog(): Ears = Ears(0.8).put(Wood.ribs(0.24, 46.0, 40.0, 330.0, 300.0, 0.8, 95), 0.0, 0.8, 0.15).put(Wood.ribs(0.30, 42.0, 34.0, 310.0, 265.0, 0.8, 96), 0.34, 0.8, 0.15).room(0.35, 0.16, 3800.0).ends()
    internal fun clock(tock: Boolean): DoubleArray = Wood.clock(tock)
    internal fun pecks(): DoubleArray = Wood.pecks()

    /** A music box: each of these is a tooth or a few of its comb, and they ring on into one another. */
    private object MusicBox {
        private fun tine(midi: Double, vel: Double, ring: Double): DoubleArray {
            val f = hertzOf(midi)
            val k = (880 / f).pow(0.55) * ring
            val long = min(1.0, 0.35 + ring)
            return sum(
                1.9 * long,
                Part(struck(1.88 * long, 1.1, Swing(f, 0.78, 1.7 * k), Swing(f * 1.0017, 0.30, 1.4 * k), Swing(f * 2.0, 0.10, 0.8 * k), Swing(f * 2.756, 0.17 * vel, 0.52 * k), Swing(f * 5.404, 0.07 * vel, 0.20 * k)), 0.0, 0.7 * vel),
                Part(tick(3800.0, 1.5, 1.2, 0.5, (midi * 7).toInt()), 0.0, 0.10 * vel), Part(struck(0.1, 1.0, Swing(310.0, 1.0, 0.07)), 0.0, 0.05 * vel),
            )
        }
        private fun tine(midi: Int, vel: Double, ring: Double): DoubleArray = tine(midi.toDouble(), vel, ring)
        private fun Ears.airy(): Ears = room(1.5, 0.22, 5200.0).ends()
        private fun Ears.run(at: Double, each: Double, loud: Double, ring: Double, vararg notes: Int): Ears {
            for (k in notes.indices) put(tine(notes[k], 0.6, ring), at + each * k, loud * (0.75 + 0.25 * k / notes.size), -0.3 + 0.6 * k / max(1, notes.size - 1))
            return this
        }

        fun found(): Ears = Ears(2.3).run(0.0, 0.048, 0.5, 0.45, 76, 79, 84, 88, 91).put(tine(72, 0.6, 0.8), 0.62, 0.45, -0.2).put(tine(79, 0.6, 0.8), 0.635, 0.45, 0.0).put(tine(88, 0.6, 0.8), 0.65, 0.5, 0.1).put(tine(96, 0.55, 0.8), 0.66, 0.42, 0.25).airy()
        fun flap(i: Int): Ears = intArrayOf(69, 67, 69, 72, 74)[i].let { a -> Ears(1.0).put(tine(a, 0.4, 0.16), 0.0, 0.42).put(tine(a - 5, 0.4, 0.14), 0.05, 0.34).put(tine(a + 7, 0.3, 0.12), 0.24, 0.16).airy() }
        fun eggDown(): Ears = Ears(1.9).put(tine(60, 0.7, 0.5), 0.0, 0.6).put(tine(72, 0.5, 0.6), 0.02, 0.45).put(tine(88, 0.4, 0.6), 0.16, 0.3, 0.1).airy()
        fun lands(): Ears = Ears(0.9).put(tine(67, 0.5, 0.14), 0.0, 0.4, 0.15).put(tine(64, 0.5, 0.14), 0.11, 0.36, 0.2).airy()
        fun croak(): Ears {
            val ears = Ears(1.4)
            for (w in 0 until 2) for (k in 0 until 9) {
                val u = k / 9.0
                val loud = sin(PI * (u + 0.06))
                val at = 0.001 + 0.36 * w + 0.030 * k
                ears.put(tine(64 - 2 * u, 0.6, 0.10), at, 0.34 * loud, 0.15).put(tine(70.4 - 2 * u, 0.5, 0.08), at, 0.16 * loud, 0.15)
            }
            return ears.airy()
        }

        /** It rocks and cracks three times, it opens, and somebody hops out of it: at the times at which that is seen. */
        fun hatch(): Ears {
            val ears = Ears(4.2)
            for (k in 0 until 6) ears.put(tine(if (k % 2 == 0) 74 else 76, 0.4, 0.14), LEANS[k], 0.34 + 0.04 * k, if (k % 2 == 0) -0.25 else 0.25)
            val cracks = listOf(intArrayOf(95, 96), intArrayOf(93, 94, 96), intArrayOf(91, 92, 95, 96))
            for (w in 0 until 3) for (k in cracks[w].indices) ears.put(tine(cracks[w][k], 0.6, 0.10), CRACKS[w] + 0.026 * k, 0.30 + 0.06 * w, -0.15 + 0.1 * k)
            return ears.opens(OPENS).airy()
        }

        /** Of that only how it opens, at once. */
        fun hatched(): Ears = Ears(4.2 - OPENS).opens(0.0).airy()
        private fun Ears.opens(at: Double): Ears {
            val hops = at + HOPS - OPENS
            run(at, 0.045, 0.5, 0.6, 72, 76, 79, 84, 88)
            return put(tine(91, 0.6, 0.9), hops, 0.55, 0.1).put(tine(84, 0.6, 0.9), hops, 0.4, -0.1).put(tine(76, 0.5, 0.9), hops, 0.35, -0.2).put(tine(96, 0.5, 0.9), at + STANDS - OPENS + 0.06, 0.4, 0.2)
        }

        /** A run upwards as the flag goes up, and then the four notes that always mean this. */
        private fun Ears.fourNotes(from: Double, slower: Double): Ears {
            val at = doubleArrayOf(0.0, 0.12, 0.24, 0.40)
            for ((k, note) in FOUR.withIndex()) put(tine(note, 0.6, 0.8), from + slower * at[k], 0.58, -0.15 + 0.1 * k).put(tine(note + 12, 0.4, 0.4), from + slower * at[k], 0.15, 0.2)
            return this
        }
        private val FOUR = intArrayOf(79, 84, 86, 88)
        fun newWork(): Ears = Ears(2.9).run(0.0, 0.034, 0.22, 0.12, 79, 81, 84, 86, 88, 91, 93, 96).fourNotes(0.46, 1.0).put(tine(72, 0.6, 0.9), 0.86, 0.4, -0.25).put(tine(79, 0.5, 0.9), 0.87, 0.35, -0.05).airy()

        /** The same four, slower and once more over a chord: it has grown up. */
        fun party(): Ears {
            val ears = Ears(5.6).run(0.0, 0.034, 0.22, 0.12, 72, 76, 79, 81, 84, 88, 91, 93).fourNotes(0.46, 1.5)
            ears.put(tine(72, 0.6, 0.9), 1.06, 0.34, -0.25).put(tine(76, 0.5, 0.9), 1.07, 0.28, -0.05)
            ears.run(1.62, 0.06, 0.26, 0.3, 67, 72, 76, 79, 84).fourNotes(1.98, 1.8)
            ears.put(tine(60, 0.6, 0.9), 2.70, 0.42, -0.3).put(tine(67, 0.5, 0.9), 2.71, 0.34, -0.1).put(tine(76, 0.5, 0.9), 2.72, 0.32, 0.05).put(tine(91, 0.5, 0.9), 2.74, 0.36, 0.25).put(tine(96, 0.5, 0.9), 3.10, 0.30, 0.3)
            return ears.airy()
        }

        /** One after the other they go up: C D E G A, and once more. */
        fun lantern(n: Int): Ears = Ears(1.5).put(tine(intArrayOf(72, 74, 76, 79, 81, 84, 86, 88)[n], 0.5, 0.5), 0.0, 0.7, -0.35 + 0.1 * n).airy()
    }
}

