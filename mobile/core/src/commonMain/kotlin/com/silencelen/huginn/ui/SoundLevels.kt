package com.silencelen.huginn.ui

import com.silencelen.huginn.ui.TuneSound.RATE
import com.silencelen.huginn.ui.WorldPiece.*
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

/** Who goes first where there is too much to be heard at once: the later one of these does. A tune somebody has started silences all of them. */
enum class SoundTurn {
    /** It happens by itself, and they see it. */
    ITSELF,

    /** Somebody has done that just now. */
    TOUCHED,

    /** Something that is there once, or seldom. */
    BIG,
}

/**
 * How loud each thing in the garden is: the ONE table of that. All of it is in LUFS, which is how loud something is to the ear: ten
 * more are about twice as loud. It is meant for a device at full volume that plays through two speakers.
 */
object SoundLevels {
    private class Row(val turn: SoundTurn, vararg val lufs: Double)

    /** What is over at once: how loud its loudest fifth of a second is, for all of its versions or for each. */
    private val small: Map<WorldPiece, Row> = mapOf(
        // What they touch.
        TAP to Row(SoundTurn.TOUCHED, -24.0),
        PET to Row(SoundTurn.TOUCHED, -21.5),
        PURR to Row(SoundTurn.TOUCHED, -27.0),
        OLD_PURR to Row(SoundTurn.TOUCHED, -27.0),
        HUM to Row(SoundTurn.TOUCHED, -26.0),
        LIFT to Row(SoundTurn.TOUCHED, -31.0),
        FALLS to Row(SoundTurn.TOUCHED, -32.0, -28.0, -25.0),
        TREAT to Row(SoundTurn.TOUCHED, -27.0),
        CLOTH to Row(SoundTurn.TOUCHED, -34.0),
        // Its games.
        THROWN to Row(SoundTurn.TOUCHED, -27.0),
        BOUNCE to Row(SoundTurn.TOUCHED, -25.0, -29.0, -34.0),
        CAUGHT to Row(SoundTurn.TOUCHED, -25.0),
        BROUGHT to Row(SoundTurn.TOUCHED, -30.0),
        RUSTLE to Row(SoundTurn.TOUCHED, -28.0),
        FOUND to Row(SoundTurn.TOUCHED, -21.0),
        DIG to Row(SoundTurn.TOUCHED, -28.0),
        HISS to Row(SoundTurn.TOUCHED, -33.0),
        FLUTTER to Row(SoundTurn.TOUCHED, -34.0),
        HOP to Row(SoundTurn.TOUCHED, -24.0, -25.0, -26.0, -27.0, -28.0, -29.0, -30.0, -31.0),
        SINKS to Row(SoundTurn.TOUCHED, -22.0),
        CLICK to Row(SoundTurn.TOUCHED, -28.0),
        PRINT to Row(SoundTurn.TOUCHED, -36.0),
        // Where they go.
        DOOR_OPEN to Row(SoundTurn.TOUCHED, -27.0),
        DOOR_SHUT to Row(SoundTurn.TOUCHED, -28.0),
        // What goes on before their eyes.
        STEP to Row(SoundTurn.ITSELF, -31.7),
        RUNG to Row(SoundTurn.ITSELF, -35.0),
        LANTERN to Row(SoundTurn.ITSELF, -34.0),
        FIREWORK to Row(SoundTurn.ITSELF, -33.0),
        // What is there once, or seldom.
        FLAP to Row(SoundTurn.BIG, -35.0, -33.0, -31.0, -29.5, -31.0),
        EGG_DOWN to Row(SoundTurn.BIG, -25.0),
        LANDS to Row(SoundTurn.BIG, -31.0),
        CROAK to Row(SoundTurn.BIG, -25.0),
        HATCH to Row(SoundTurn.BIG, -20.0),
        HATCHED to Row(SoundTurn.BIG, -20.0),
        NEW_WORK to Row(SoundTurn.BIG, -21.0),
        PARTY to Row(SoundTurn.BIG, -21.0),
        TREASURE to Row(SoundTurn.BIG, -21.0),
        CALL to Row(SoundTurn.BIG, -20.0),
    )

    /**
     * What is heard at all: with [MOST] the ONE place at which something is left out. What is not among these is never made, takes nobody's
     * place, and nothing steps back for it. What it belongs to is seen all the same. The very small ones are silent: how the buddy is lifted and
     * set down, what it puts on, a throw, a bush that is touched, and a door that falls shut.
     */
    val HEARD: Set<WorldPiece> = WorldPiece.entries.toSet() - setOf(LIFT, FALLS, CLOTH, THROWN, RUSTLE, DOOR_SHUT)

    /** Of these only so many versions are heard, from the first one on: a ball where it lands, and not each time it hops after that. */
    val MOST: Map<WorldPiece, Int> = mapOf(BOUNCE to 1)

    /** A whole tune of a music box each: two of them at once are none. */
    val TUNES: Set<WorldPiece> = setOf(HATCH, HATCHED, NEW_WORK, PARTY, TREASURE)

    /** How loud the [which]th version of [piece] is at its loudest. */
    fun of(piece: WorldPiece, which: Int = 0): Double = small.getValue(piece).lufs.let { it[which.coerceIn(it.indices)] }
    fun turn(piece: WorldPiece): SoundTurn = small.getValue(piece).turn

    // What has no end: how loud all of it is.
    const val HILLS_DAY = -35.0
    const val HILLS_NIGHT = -41.0
    const val WOODS_DAY = -35.0
    const val WOODS_NIGHT = -40.0
    const val MOUNTAINS = -35.0
    const val SEA = -32.0

    /** The rain on the roof, and a room in which nothing else is to be heard. */
    const val ROOF = -36.0
    const val ROOM = -43.0

    /** The sea outside of the room they are in, and all else there in the same measure. */
    const val BEYOND = -46.0

    // So much less than in the table, as a factor of the samples.

    /** By night everything small is a little quieter. */
    val NIGHT = less(3.0)

    /** It is heard somewhere else in the app than in the garden, or on the desktop. */
    val ELSEWHERE = less(6.0)

    /** Whether it is night where somebody is, by the [hour] of their clock. In the garden its picture says that. */
    fun isNight(hour: Int): Boolean = hour >= 22 || hour < 7

    /** The background steps back for whatever is to be heard before it for long enough. */
    val BACK = less(5.0)

    private fun less(db: Double): Float = 10.0.pow(-db / 20).toFloat()
}

/** How loud something is to the ear, as everybody who works with sound measures it: what is high counts for more, and what is very low for nothing. */
internal object Loudness {
    /** So long an ear adds up what it hears, in seconds. */
    private const val EAR = 0.2

    /** One step of the two such a measure takes. */
    private class Step(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0
        fun of(x: Double): Double { val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = x; y2 = y1; y1 = y; return y }
    }

    private fun shelf(rate: Int): Step {
        val k = tan(PI * 1681.974450955533 / rate)
        val q = 0.7071752369554196
        val vh = 10.0.pow(3.999843853973347 / 20)
        val vb = vh.pow(0.4996667741545416)
        val a0 = 1 + k / q + k * k
        return Step((vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
    }
    private fun pass(rate: Int): Step {
        val k = tan(PI * 38.13547087602444 / rate)
        val q = 0.5003270373238773
        val a0 = 1 + k / q + k * k
        return Step(1 / a0, -2 / a0, 1 / a0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
    }

    /** The loudest fifth of a second of what the two ears get, in LUFS. */
    fun loudest(left: DoubleArray, right: DoubleArray, rate: Int = RATE): Double {
        val long = (EAR * rate).toInt()
        val power = DoubleArray(left.size)
        for (ear in listOf(left, right)) { val (a, b) = shelf(rate) to pass(rate); for (i in ear.indices) { val y = b.of(a.of(ear[i])); power[i] += y * y } }
        var (now, most) = 0.0 to 0.0
        for (i in power.indices) { now += power[i] - if (i >= long) power[i - long] else 0.0; most = max(most, now) }
        return -0.691 + 10 * log10(most / long + 1e-12)
    }
}
