package com.silencelen.huginn

import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenLand
import com.silencelen.huginn.ui.GardenSound
import com.silencelen.huginn.ui.Loudness
import com.silencelen.huginn.ui.SmallSound
import com.silencelen.huginn.ui.SoundLevels
import com.silencelen.huginn.ui.SoundTurn
import com.silencelen.huginn.ui.TuneBar
import com.silencelen.huginn.ui.TuneSound.RATE
import com.silencelen.huginn.ui.VoiceSound
import com.silencelen.huginn.ui.WorldPiece
import com.silencelen.huginn.ui.WorldSound
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue

/** All the small sounds of the garden: how loud each is, what it is made of, that none of them ticks, and what they cost. */
class WorldSoundTest {
    /** All of them, and how long that took. What it hums is made of its own tune. */
    private val made = measureTimedValue { (WorldPiece.entries - WorldPiece.HUM).associateWith { piece -> List(piece.versions) { WorldSound.of(piece, it) } } }
    private val all: Map<WorldPiece, List<SmallSound>> = made.value
    private val each = all.flatMap { (piece, some) -> some.mapIndexed { n, one -> "$piece $n" to one } }

    private fun SmallSound.ear(n: Int) = DoubleArray(samples.size / channels) { samples[it * channels + n % channels] / Short.MAX_VALUE.toDouble() }
    private fun SmallSound.lufs() = Loudness.loudest(ear(0), ear(1))
    private fun SmallSound.power(ear: Int) = ear(ear).sumOf { it * it }
    private fun SmallSound.peak() = samples.maxOf { abs(it.toInt()) }

    @Test
    fun `how loud something is is measured as everybody does it`() {
        // Of a high tone as loud as can be, in one ear, everybody says 3 less than nothing, and in both of them nothing.
        val tone = DoubleArray(RATE) { sin(2 * PI * 997 * it / RATE) }
        assertEquals(-3.01, Loudness.loudest(tone, DoubleArray(RATE)), 0.1)
        assertEquals(0.0, Loudness.loudest(tone, tone), 0.1)
        assertEquals(-20.0, Loudness.loudest(DoubleArray(RATE) { tone[it] / 10 }, DoubleArray(RATE) { tone[it] / 10 }), 0.1)
        // What is very low counts for less.
        assertTrue(DoubleArray(RATE) { sin(2 * PI * 40 * it / RATE) }.let { Loudness.loudest(it, it) } < -4)
    }

    @Test
    fun `each is as loud as the table says`() {
        for ((piece, some) in all) some.forEachIndexed { n, one ->
            val (is_, should) = one.lufs() to SoundLevels.of(piece, n)
            assertEquals(should, is_, 0.3, "$piece $n")
        }
        assertEquals(SoundLevels.of(WorldPiece.HUM), WorldSound.hum(tune).lufs(), 0.3)
        assertTrue(each.all { (_, one) -> one.peak() < 0.71 * Short.MAX_VALUE }, "${each.maxBy { it.second.peak() }.let { it.first to it.second.peak() }}")
    }

    @Test
    fun `whatever is done is well over what goes on all the time and nothing is over an egg that hatches`() {
        val hills = SoundLevels.HILLS_DAY
        for (piece in WorldPiece.entries) {
            val loud = (0 until piece.versions).maxOf { SoundLevels.of(piece, it) }
            assertTrue(loud <= SoundLevels.of(WorldPiece.HATCH), "$piece")
            if (SoundLevels.turn(piece) == SoundTurn.BIG && piece != WorldPiece.FLAP && piece != WorldPiece.LANDS) assertTrue(loud >= hills + 10, "$piece")
        }
        for (piece in listOf(WorldPiece.TAP, WorldPiece.PET, WorldPiece.THROWN, WorldPiece.CAUGHT, WorldPiece.FOUND, WorldPiece.RUSTLE, WorldPiece.DOOR_OPEN)) assertTrue(SoundLevels.of(piece) >= hills + 7, "$piece")
    }

    @Test
    fun `what happens by itself is far under what somebody has done`() {
        for ((piece, some) in all) if (SoundLevels.turn(piece) == SoundTurn.ITSELF) some.forEachIndexed { n, one -> assertTrue(one.lufs() < -31.5, "$piece $n: ${one.lufs()}") }
        // It comes again with each foot, and what goes on there all the time is soft in the snow.
        assertTrue(all.getValue(WorldPiece.STEP).all { it.lufs() < SoundLevels.HILLS_DAY + 3.5 })
    }

    /** What has no end, for so many seconds: each ear by itself. */
    private fun air(seconds: Int, outside: GardenAround? = null, on: GardenAround): SmallSound {
        val sound = GardenSound(7, { outside }) { on }.wide
        val out = ShortArray(2 * RATE * seconds)
        val some = ShortArray(2 * RATE / 10)
        for (n in out.indices step some.size) { sound.next(some); some.copyInto(out, n) }
        return SmallSound(out, 2)
    }

    /** How loud all of it is, but for the first two seconds. */
    private fun SmallSound.whole(): Double {
        val parts = (2 until samples.size / channels / RATE).map { s -> SmallSound(samples.copyOfRange(s * RATE * channels, (s + 1) * RATE * channels), channels) }
        // The ear's own measure is of a fifth of a second, and that is what there is here: over all of them it is their middle.
        return 10 * log10(parts.flatMap { one -> (0 until 5).map { n -> one.samples.copyOfRange(n * RATE / 5 * channels, (n + 1) * RATE / 5 * channels) } }.map { SmallSound(it, channels) }.map { 10.0.pow(it.lufs() / 10) }.average())
    }
    private fun Double.pow(x: Double): Double = kotlin.math.exp(x * kotlin.math.ln(this))

    @Test
    fun `what has no end is as loud as the table says`() {
        fun on(land: GardenLand, night: Boolean = false, weather: String? = null) = GardenAround(mapOf(land to 1f), night, weather = weather)
        val room = GardenAround()
        val should = listOf(
            Triple("the hills", air(90, on = on(GardenLand.HOME)), SoundLevels.HILLS_DAY), Triple("the hills by night", air(60, on = on(GardenLand.HOME, true)), SoundLevels.HILLS_NIGHT),
            Triple("the woods", air(90, on = on(GardenLand.WOODS)), SoundLevels.WOODS_DAY), Triple("the woods by night", air(60, on = on(GardenLand.WOODS, true)), SoundLevels.WOODS_NIGHT),
            Triple("the mountains", air(60, on = on(GardenLand.MOUNTAINS)), SoundLevels.MOUNTAINS), Triple("the sea", air(60, on = on(GardenLand.SEA)), SoundLevels.SEA),
            Triple("the rain on the roof", air(40, on(GardenLand.HOME, weather = "rain"), room), SoundLevels.ROOF),
        )
        val is_ = should.map { (what, sound, lufs) -> Triple(what, sound.whole(), lufs) }
        println("made: " + is_.joinToString { (what, loud, _) -> "$what ${(loud * 10).toInt() / 10.0}" })
        for ((what, loud, lufs) in is_) assertEquals(lufs, loud, 1.0, what)
    }

    @Test
    fun `none of them ticks as it begins or ends`() {
        for ((what, one) in each + ("what it hums" to WorldSound.hum(tune))) for (ear in 0 until one.channels) {
            val x = one.ear(ear)
            val peak = x.maxOf(::abs)
            if (peak == 0.0) continue
            assertTrue(abs(x.first()) <= 0.02 * peak + 2e-4 && abs(x.last()) <= 0.003 * peak + 5e-5, "$what: ${x.first() / peak} at first, and at last ${x.last() / peak}")
            // The last two thousandths of a second of it are next to nothing: whatever is there is not cut off.
            assertTrue(x.takeLast(RATE / 500).maxOf(::abs) <= 0.01 * peak, "$what is cut off")
        }
    }

    @Test
    fun `no version of anything is as another one`() {
        // Its wings beat the same way twice, from elsewhere and not as loud.
        val wings = all.getValue(WorldPiece.FLAP).let { (first, _, third) -> first to third }
        assertTrue(wings.second.lufs() - wings.first.lufs() > 3 && wings.first.power(1) / wings.first.power(0) > 2 * wings.second.power(1) / wings.second.power(0))
        for ((piece, some) in all) for (a in some.indices) for (b in a + 1 until some.size) {
            if (piece == WorldPiece.FLAP && a == 0 && b == 2) continue
            val (x, y) = some[a].ear(0) to some[b].ear(0)
            val many = minOf(x.size, y.size)
            val alike = (0 until many).sumOf { x[it] * y[it] } / sqrt((0 until many).sumOf { x[it] * x[it] } * (0 until many).sumOf { y[it] * y[it] })
            assertTrue(alike < 0.95, "$piece $a and $b: $alike")
        }
        assertContentEquals(WorldSound.of(WorldPiece.TAP, 2).samples, all.getValue(WorldPiece.TAP)[2].samples, "and each is the same every time")
        assertContentEquals(all.getValue(WorldPiece.TAP)[3].samples, WorldSound.of(WorldPiece.TAP, 99).samples, "whatever number somebody asks for")
    }

    @Test
    fun `all of them take little room and are soon made`() {
        val bytes = each.sumOf { (_, one) -> 2L * one.samples.size }
        println("made ${each.size} sounds of ${each.sumOf { it.second.ms } / 1_000} seconds, ${bytes / 1024} kB, in ${made.duration}")
        assertTrue(bytes < 9 * 1024 * 1024, "$bytes")
        // It is two seconds on a computer. One that has something else to do meanwhile may take its time.
        assertTrue(made.duration.inWholeSeconds < 40, "${made.duration}")
        for (piece in listOf(WorldPiece.TAP, WorldPiece.CLICK, WorldPiece.BOUNCE, WorldPiece.RUNG)) assertTrue(all.getValue(piece).all { it.ms <= 800 }, "$piece is over at once")
    }

    @Test
    fun `it is known how much of each is heard`() {
        println("heard: " + each.joinToString { (what, one) -> "$what ${one.audible} of ${one.ms}" })
        for ((what, one) in each) {
            assertTrue(one.audible in 1..one.ms, "$what: ${one.audible} of ${one.ms}")
            // Nobody hears what is left: all of it together is nothing beside its loudest fifth of a second.
            val left = SmallSound(ShortArray(maxOf(one.samples.size - (one.audible * RATE / 1_000).toInt() * one.channels, RATE / 5 * one.channels)) { i -> one.samples.getOrElse((one.audible * RATE / 1_000).toInt() * one.channels + i) { 0 } }, one.channels)
            assertTrue(left.lufs() < one.lufs() - 40, "$what: ${left.lufs()} after ${one.lufs()}")
        }
        // A knock is over at once, and a lantern rings.
        for (piece in listOf(WorldPiece.BOUNCE, WorldPiece.CLICK, WorldPiece.RUNG)) assertTrue(all.getValue(piece).all { it.audible in 60..350 }, "$piece: ${all.getValue(piece).map { it.audible }}")
        assertTrue(all.getValue(WorldPiece.LANTERN).all { it.audible in 500..1_300 }, "${all.getValue(WorldPiece.LANTERN).map { it.audible }}")
        assertEquals(all.getValue(WorldPiece.FLAP)[1].audible, all.getValue(WorldPiece.FLAP)[1].turned().audible)
        assertEquals(0, SmallSound(ShortArray(500)).audible)
        assertEquals(0, SmallSound(ShortArray(0)).audible)
    }

    @Test
    fun `an egg that only opens does that at once and as it does after it has rocked`() {
        val (whole, opens) = all.getValue(WorldPiece.HATCH)[0] to all.getValue(WorldPiece.HATCHED)[0]
        fun SmallSound.over(part: Double): Long { val whole = power(0); var sum = 0.0; val x = ear(0); return x.indices.first { sum += x[it] * x[it]; sum >= part * whole } * 1_000L / RATE }
        assertTrue(opens.over(0.01) < 60, "${opens.over(0.01)} ms")
        assertTrue(opens.ms in 2_000..2_300)
        // The same notes from there on, and only what was before them is not in the room any more.
        val from = (2.06 * RATE).toInt()
        val (x, y) = whole.ear(0).let { it.copyOfRange(from, it.size) } to opens.ear(0)
        val many = minOf(x.size, y.size)
        assertTrue((0 until many).sumOf { x[it] * y[it] } / sqrt((0 until many).sumOf { x[it] * x[it] } * (0 until many).sumOf { y[it] * y[it] }) > 0.95)
    }

    @Test
    fun `turned round what is on the right is on the left`() {
        val flap = all.getValue(WorldPiece.FLAP)[0]
        assertTrue(flap.power(1) > 4 * flap.power(0), "it comes from the right")
        assertTrue(flap.turned().power(0) > 4 * flap.turned().power(1))
        assertEquals(flap.ms, flap.turned().ms)
        assertEquals(flap.samples.size / 2, flap.mono().size)
    }

    /**
     * What each has been chosen by: how much there is of it in each octave from 88 hertz up, in decibels, and after how many milliseconds a tenth, half and
     * nine tenths of it are over. Whoever makes one of them in another way hears that here.
     */
    private class Chosen(val octaves: List<Int>, val over: List<Int>, val ms: Int)
    private val chosen = mapOf(
        WorldPiece.TAP to Chosen(listOf(-70, -49, -44, -31, -55, -56, -73), listOf(15, 67, 142), 750),
        WorldPiece.THROWN to Chosen(listOf(-64, -57, -45, -38, -40, -45, -50), listOf(11, 132, 198), 600),
        WorldPiece.BOUNCE to Chosen(listOf(-54, -36, -34, -43, -54, -65, -70), listOf(1, 9, 28), 500),
        WorldPiece.CAUGHT to Chosen(listOf(-61, -36, -42, -32, -61, -56, -73), listOf(6, 135, 241), 900),
        WorldPiece.RUSTLE to Chosen(listOf(-70, -62, -55, -39, -40, -44, -55), listOf(49, 188, 354), 600),
        WorldPiece.FOUND to Chosen(listOf(-59, -36, -35, -27, -46, -50, -67), listOf(36, 204, 678), 1500),
        WorldPiece.DOOR_OPEN to Chosen(listOf(-62, -55, -36, -37, -45, -54, -70), listOf(33, 303, 358), 750),
        WorldPiece.DOOR_SHUT to Chosen(listOf(-55, -35, -42, -48, -58, -70, -76), listOf(2, 7, 38), 700),
        WorldPiece.FLAP to Chosen(listOf(-72, -45, -43, -64, -81, -90, -94), listOf(6, 51, 97), 1000),
        WorldPiece.EGG_DOWN to Chosen(listOf(-60, -31, -39, -45, -61, -73, -84), listOf(16, 79, 241), 1900),
        WorldPiece.LANDS to Chosen(listOf(-66, -40, -40, -61, -76, -85, -90), listOf(6, 72, 154), 900),
        WorldPiece.CROAK to Chosen(listOf(-50, -29, -36, -50, -64, -75, -76), listOf(72, 368, 546), 1400),
        WorldPiece.HATCH to Chosen(listOf(-69, -56, -29, -29, -30, -50, -61), listOf(1439, 2260, 2462), 4200),
        WorldPiece.NEW_WORK to Chosen(listOf(-72, -58, -32, -25, -38, -50, -63), listOf(490, 728, 975), 2900),
        WorldPiece.TREASURE to Chosen(listOf(-72, -60, -31, -28, -34, -53, -61), listOf(80, 652, 775), 2300),
    )

    @Test
    fun `the ones that were chosen are as they were chosen`() {
        for ((piece, as_) in chosen) {
            val one = all.getValue(piece)[0]
            val is_ = octaves(one)
            for ((n, should) in as_.octaves.withIndex()) if (should > as_.octaves.max() - 40) assertEquals(should.toDouble(), is_[n], 1.5, "$piece in octave $n: $is_")
            val power = DoubleArray(one.samples.size / one.channels) { i -> one.ear2(i) }
            val whole = power.sum()
            var sum = 0.0
            val over = ArrayList<Int>()
            for ((i, p) in power.withIndex()) { sum += p; while (over.size < 3 && sum >= whole * listOf(0.1, 0.5, 0.9)[over.size]) over += i * 1_000 / RATE }
            for (n in 0..2) assertTrue(abs(over[n] - as_.over[n]) <= 4 + as_.over[n] / 50, "$piece: $over")
            assertTrue(abs(one.ms - as_.ms) <= 60, "$piece is ${one.ms} long")
        }
    }
    private fun SmallSound.ear2(i: Int): Double = (0..1).sumOf { ear -> (samples[i * channels + ear % channels] / 32_767.0).let { it * it } }

    private fun octaves(one: SmallSound): List<Double> {
        val edges = listOf(88, 177, 354, 707, 1414, 2828, 5657, 9500)
        val sums = DoubleArray(7)
        for (ear in 0..1) {
            var many = 1
            while (many < one.samples.size / one.channels) many *= 2
            val re = one.ear(ear).copyOf(many)
            val im = DoubleArray(many)
            turns(re, im)
            for (k in 1 until many / 2) {
                val hertz = k * RATE.toDouble() / many
                val n = edges.indexOfLast { it <= hertz }
                if (n in 0..6) sums[n] += 2 * (re[k] * re[k] + im[k] * im[k]) / many / RATE
            }
        }
        return sums.map { 10 * log10(it + 1e-12) }
    }

    /** How much of each frequency there is in it, in place. There is a power of two of them. */
    private fun turns(re: DoubleArray, im: DoubleArray) {
        val many = re.size
        var j = 0
        for (i in 1 until many) {
            var bit = many shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { re[i] = re[j].also { re[j] = re[i] }; im[i] = im[j].also { im[j] = im[i] } }
        }
        var long = 2
        while (long <= many) {
            val half = long / 2
            for (k in 0 until half) {
                val (c, s) = cos(2 * PI * k / long) to -sin(2 * PI * k / long)
                for (i in k until many step long) {
                    val (x, y) = re[i + half] * c - im[i + half] * s to re[i + half] * s + im[i + half] * c
                    re[i + half] = re[i] - x; im[i + half] = im[i] - y
                    re[i] += x; im[i] += y
                }
            }
            long *= 2
        }
    }

    private val tune = listOf(TuneBar(0, 4, 67), TuneBar(4, 4, 72), TuneBar(8, 8, 74))
}
