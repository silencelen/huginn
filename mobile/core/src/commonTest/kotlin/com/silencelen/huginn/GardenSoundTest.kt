package com.silencelen.huginn

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenLand
import com.silencelen.huginn.ui.GardenLand.HOME
import com.silencelen.huginn.ui.GardenLand.MOUNTAINS
import com.silencelen.huginn.ui.GardenLand.SEA
import com.silencelen.huginn.ui.GardenLand.WOODS
import com.silencelen.huginn.ui.GardenSound
import com.silencelen.huginn.ui.TuneSound.RATE
import com.silencelen.huginn.ui.VoiceSound
import com.silencelen.huginn.ui.around
import com.silencelen.huginn.ui.first
import com.silencelen.huginn.ui.last
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** What there is to be heard in the garden: what is made for that, and not how it is to the ear. */
class GardenSoundTest {
    private fun on(land: GardenLand, night: Boolean = false, winter: Boolean = false, weather: String? = null, fire: Boolean = false) = GardenAround(mapOf(land to 1f), night, winter, weather, fire)
    private val each = GardenLand.entries.flatMap { listOf(on(it), on(it, night = true), on(it, winter = true), on(it, night = true, winter = true), on(it, weather = "storm"), on(it, weather = "fog", fire = true)) } + GardenAround(fire = true)

    /** So many seconds of it, asked for [some] at a time. */
    private fun heard(seconds: Double, seed: Int = 5, some: Int = 1_000, around: (Double) -> GardenAround?): ShortArray {
        var n = 0
        val sound = GardenSound(seed) { around(n / RATE.toDouble()) }
        val all = ShortArray((seconds * RATE).toInt())
        while (n < all.size) { val part = ShortArray(minOf(some, all.size - n)); sound.next(part); part.copyInto(all, n); n += part.size }
        return all
    }
    private fun ShortArray.part(from: Double, to: Double) = copyOfRange((from * RATE).toInt(), (to * RATE).toInt().coerceAtMost(size))
    private fun ShortArray.loud(): Double = sqrt(sumOf { it.toDouble() * it } / size)
    private val soft = DoubleArray(RATE / 10) { 0.5 - 0.5 * cos(2 * PI * it / (RATE / 10)) }
    /** How loud it is at just [hertz], in the loudest tenth of a second of it. */
    private fun ShortArray.at(hertz: Double): Double {
        val turn = 2 * cos(2 * PI * hertz / RATE)
        return (0..size - soft.size step soft.size / 2).maxOf { from ->
            var a = 0.0
            var b = 0.0
            for (i in soft.indices) { val now = this[from + i] * soft[i] + turn * a - b; b = a; a = now }
            sqrt((a * a + b * b - turn * a * b).coerceAtLeast(0.0)) / soft.size
        }
    }

    @Test
    fun it_is_the_same_each_time_and_another_one_for_somebody_else() {
        val walk = { t: Double -> if (t < 1.5) on(WOODS, night = true) else on(SEA, fire = true) }
        assertContentEquals(heard(4.0, some = 500, around = walk), heard(4.0, some = 500, around = walk))
        assertContentEquals(heard(3.0, some = 1_102) { on(HOME) }, heard(3.0, some = 77) { on(HOME) }, "however much of it is asked for at once")
        assertNotEquals(heard(1.0, seed = 5) { on(SEA) }.toList(), heard(1.0, seed = 6) { on(SEA) }.toList())
    }

    @Test
    fun it_comes_out_of_silence_and_is_soft_beside_what_the_buddy_does() {
        val purrs = VoiceSound.purr().loud()
        for (now in each) {
            val it = heard(12.0) { now }
            assertTrue(it.take(RATE / 300).all { v -> abs(v.toInt()) < 100 }, "$now begins with ${it.take(8)}")
            val loud = it.part(1.0, 12.0).loud()
            assertTrue(loud in 20.0..0.32 * purrs, "$now: $loud, and it purrs with $purrs")
            assertTrue(it.maxOf { v -> abs(v.toInt()) } < 0.4 * Short.MAX_VALUE, "$now: ${it.maxOf { v -> abs(v.toInt()) }}")
        }
    }

    @Test
    fun however_much_there_is_at_once_no_sample_is_at_its_end() {
        val it = heard(20.0) { GardenAround(GardenLand.entries.associateWith { 9f }, weather = "storm", fire = true) }
        assertTrue(it.maxOf { v -> abs(v.toInt()) } < 0.71 * Short.MAX_VALUE)
    }

    /**
     * Whether it cracks where one thing goes over into another: what is new there, beside how it would have gone on, is loud at once.
     * The steps between the samples do not say that: in the noise of the sea they are as large as the sea is.
     */
    private fun cracks(stays: ShortArray, changes: ShortArray): Boolean {
        val new = ShortArray(stays.size) { (changes[it] - stays[it]).toShort() }
        val from = new.indexOfFirst { abs(it.toInt()) > 1 }.takeIf { it >= 0 } ?: return false
        fun loud(ms: Int, long: Int) = new.copyOfRange(from + ms * RATE / 1_000, (from + (ms + long) * RATE / 1_000).coerceAtMost(new.size)).loud()
        return loud(0, 10) > 0.25 * (0 until 500 step 20).maxOf { loud(it, 20) } + 3
    }

    @Test
    fun nothing_cracks_where_one_thing_goes_over_into_another() {
        for ((a, b) in (each + null + each.first()).zipWithNext())
            assertTrue(!cracks(heard(2.4) { a }, heard(2.4) { t -> if (t < 1.5) a else b }), "from $a to $b")
        // Cut off where it is loudest, any of them would.
        for (now in listOf(on(SEA), on(MOUNTAINS), on(WOODS, night = true), GardenAround(fire = true))) {
            val whole = heard(12.0) { now }
            val at = (RATE until 11 * RATE).maxBy { abs(whole[it].toInt()) }
            assertTrue(cracks(whole, ShortArray(whole.size) { if (it < at) whole[it] else 0 }), "$now")
        }
    }

    @Test
    fun the_first_of_it_and_the_last_can_be_had_softly_at_any_time() {
        val sound = GardenSound(5) { on(SEA, fire = true) }
        val again = GardenSound(5) { on(SEA, fire = true) }
        ShortArray(RATE).let { sound.next(it); again.next(it) }
        val (soft, whole) = ShortArray(1_102).also(sound::first) to ShortArray(1_102).also(again::next)
        assertEquals(0, soft[0])
        assertTrue(soft.indices.all { abs(soft[it].toInt()) <= abs(whole[it].toInt()) })
        assertTrue(abs(whole.last() - soft.last()) <= 1, "at the end of that all of it is there")
        val (goes, on) = ShortArray(1_102).also(sound::last) to ShortArray(1_102).also(again::next)
        assertEquals(on[0], goes[0])
        assertEquals(0, goes.last())
        assertTrue(goes.takeLast(55).all { abs(it.toInt()) < 60 }, "${goes.takeLast(55)}")
    }

    @Test
    fun by_night_there_are_crickets_and_an_owl_but_nothing_sings_in_the_snow() {
        fun chirps(now: GardenAround) = heard(9.0) { now }.let { it.at(3_136.0) - maxOf(it.at(2_965.0), it.at(3_328.0)) }
        fun hoots(now: GardenAround) = heard(40.0) { now }.let { all -> (370..410 step 5).maxOf { all.at(it.toDouble()) } - listOf(310.0, 330.0, 455.0, 480.0).maxOf { all.at(it) } }
        val night = chirps(on(WOODS, night = true))
        assertTrue(chirps(on(HOME, night = true)) in 0.3 * night..0.8 * night)
        for (none in listOf(on(WOODS, night = true, winter = true), on(HOME, night = true, winter = true), on(SEA, night = true), on(WOODS, night = true, weather = "storm")))
            assertTrue(chirps(none) < 0.4 * night, "$none: ${chirps(none)}, and in the woods $night")
        val owl = hoots(on(WOODS, night = true))
        assertTrue(hoots(on(WOODS, night = true, winter = true)) > 0.7 * owl, "an owl does not mind")
        for (none in listOf(on(WOODS), on(HOME, night = true), on(WOODS, night = true, weather = "storm"))) assertTrue(hoots(none) < 0.3 * owl, "$none: ${hoots(none)}, and with one $owl")
    }

    /** What is in the one and not in the other, for each tenth of a second. Whatever is in both is made in both alike. */
    private fun differ(a: GardenAround, b: GardenAround, seconds: Double): List<Boolean> {
        val (x, y) = heard(seconds) { a } to heard(seconds) { b }
        return x.indices.chunked(RATE / 10).map { some -> some.any { abs(x[it] - y[it]) > 40 } }
    }

    @Test
    fun gulls_cry_by_day_and_only_now_and_then() {
        val cries = differ(on(SEA), on(SEA, night = true), 60.0)
        assertTrue(cries.count { it } in 12..200, "$cries")
        // Between two of them it is quiet for some seconds.
        assertTrue(cries.joinToString("") { if (it) "x" else "." }.contains(".".repeat(45)))
        assertTrue(differ(on(SEA, weather = "storm"), on(SEA, night = true, weather = "storm"), 20.0).none { it }, "none flies in a storm")
    }

    @Test
    fun birds_sing_by_day_and_not_in_winter() {
        // Nothing else there is as high by itself: the leaves are all of it at once.
        fun sings(now: GardenAround) = heard(40.0) { now }.let { all -> (2_000..4_800 step 100).map { all.at(it.toDouble()) }.max() }
        val day = sings(on(HOME))
        assertTrue(sings(on(WOODS)) > 0.8 * day)
        for (none in listOf(on(HOME, winter = true), on(WOODS, winter = true), on(HOME, winter = true, night = true))) assertTrue(sings(none) < 0.2 * day, "$none: ${sings(none)}, and $day")
    }

    @Test
    fun a_storm_is_rain_and_thunder_or_in_winter_the_wind_alone() {
        fun high(now: GardenAround) = heard(12.0) { now }.let { all -> listOf(4_100.0, 5_300.0, 6_700.0).sumOf { all.at(it) } }
        val rain = high(on(HOME, weather = GardenPicture.STORM))
        assertTrue(rain > 3 * high(on(HOME, night = true, winter = true)))
        assertTrue(high(on(HOME, winter = true, weather = GardenPicture.STORM)) < 0.5 * rain)
        assertTrue(heard(12.0) { on(HOME, winter = true, weather = GardenPicture.STORM) }.loud() > 1.5 * heard(12.0) { on(HOME, winter = true) }.loud())
        // It thunders now and then.
        val rolls = heard(60.0) { on(HOME, weather = GardenPicture.STORM) }.let { all -> (0 until 60).map { all.part(it + 0.0, it + 1.0) }.map { some -> listOf(70.0, 90.0, 120.0).sumOf { some.at(it) } } }.sorted()
        assertTrue(rolls.last() > 3 * rolls[20], "$rolls")
    }

    /** After how many seconds, two or more of them, it is as loud as it was, for twenty seconds on end. Null: never in the first minute and more. */
    private fun comesRound(all: ShortArray): Double? {
        // A twentieth of a second at a time.
        val loud = List(all.size * 20 / RATE) { all.part(it / 20.0, (it + 1) / 20.0).loud() }
        val a = loud.subList(20, 420)
        return (40..loud.size - 420).firstOrNull { after ->
            val b = loud.subList(20 + after, 420 + after)
            val (ma, mb) = a.average() to b.average()
            a.indices.sumOf { (a[it] - ma) * (b[it] - mb) } > 0.9 * sqrt(a.sumOf { (it - ma) * (it - ma) } * b.sumOf { (it - mb) * (it - mb) })
        }?.let { it / 20.0 }
    }

    @Test
    fun nobody_hears_it_come_round() {
        for (now in listOf(on(SEA), on(MOUNTAINS), on(WOODS, night = true), on(WOODS), GardenAround(fire = true))) {
            val all = heard(82.0) { now }
            assertEquals(null, comesRound(all), "$now")
            // Ten seconds of it over and over again would.
            val round = comesRound(ShortArray(40 * RATE) { all[RATE + it % (10 * RATE)] })
            assertTrue(round != null && round in 9.0..10.0, "$now: $round")
        }
    }

    @Test
    fun half_of_each_is_as_loud_as_one_and_it_goes_over_in_a_moment() {
        val (sea, hills) = heard(20.0) { on(SEA, night = true) }.loud() to heard(20.0) { on(MOUNTAINS) }.loud()
        val both = heard(20.0) { GardenAround(mapOf(SEA to 0.5f, MOUNTAINS to 0.5f), night = true) }.loud()
        assertTrue(both in 0.9 * sqrt((sea * sea + hills * hills) / 2)..1.1 * sqrt((sea * sea + hills * hills) / 2), "$both of $sea and $hills")
        // From the fire to nothing: after half a second there is next to nothing left.
        val goes = heard(4.0) { t -> GardenAround(fire = true).takeIf { t < 2 } }
        assertTrue(goes.part(2.55, 2.75).loud() < 0.1 * goes.part(1.0, 2.0).loud())
        assertTrue(goes.part(3.5, 4.0).all { it.toInt() == 0 }, "and then nothing at all")
    }

    @Test
    fun a_stone_hops_higher_and_softer_each_time_until_it_sinks() {
        /** How high it is after a twentieth of a second, by how often it comes up through the middle. */
        fun ShortArray.hertz() = part(0.02, 0.08).toList().zipWithNext().count { (a, b) -> a < 0 && b >= 0 } / 0.06
        val hops = List(7, GardenSound::hop)
        assertTrue(hops.zipWithNext().all { (a, b) -> b.loud() < a.loud() && b.hertz() >= a.hertz() } && hops.last().hertz() > 1.4 * hops.first().hertz(), "${hops.map { it.hertz() to it.loud() }}")
        assertTrue(GardenSound.sinks().hertz() < 0.8 * hops.first().hertz())
        for (one in hops + GardenSound.sinks() + List(8, GardenSound::step)) {
            assertTrue(one.size < 0.6 * RATE)
            assertEquals(0 to 0, one.first().toInt() to one.last().toInt())
            assertTrue(one.maxOf { abs(it.toInt()) } in 2_000..12_000, "${one.maxOf { abs(it.toInt()) }}")
        }
        // Whatever number somebody counts to.
        assertEquals(hops[0].size, GardenSound.hop(-3).size)
        assertTrue(GardenSound.hop(1_000).loud() > 0)
    }

    @Test
    fun no_step_in_the_snow_is_like_the_last() {
        val steps = List(8) { GardenSound.step(it) }
        assertEquals(8, steps.map { it.toList() }.toSet().size)
        assertContentEquals(steps[3], GardenSound.step(3))
        assertTrue(steps.map { it.loud() }.let { it.max() < 1.3 * it.min() }, "${steps.map { it.loud() }}")
    }

    // ------------------------------------------------------------ which land it is

    private fun shelter(name: String, door: Int) = GardenPlace(of = GardenPlace.SHELTER, shelter = name, x = door - 30, wide = 60, door = listOf(door, 215))
    private val land = GardenPicture(wide = 2385, tall = 300, night = true, places = listOf(shelter("hut", 2061), shelter("tent", 1001), GardenPlace(of = GardenPlace.SILO, x = 300, wide = 40), shelter("cabin", 1493)))

    @Test
    fun how_much_of_each_land_there_is_goes_by_the_columns_they_see() {
        fun of(from: Int, to: Int, land: GardenPicture = this.land) = land.around(from..to, fire = false).lands
        assertEquals(mapOf(HOME to 1f), of(400, 539))
        assertEquals(mapOf(HOME to 0.5f, WOODS to 0.5f), of(730, 869))
        assertEquals(mapOf(WOODS to 1f), of(800, 1274))
        assertEquals(mapOf(WOODS to 0.25f, MOUNTAINS to 0.75f), of(1240, 1379))
        assertEquals(mapOf(MOUNTAINS to 0.1f, SEA to 0.9f), of(1760, 2259))
        assertEquals(mapOf(SEA to 1f), of(2300, 2500), "what is seen over the edge of it is the sea as well")
        assertEquals(1f, of(0, 2384).values.sum(), 1e-5f)
        // With another tree it is longer, on the left.
        val longer = land.copy(wide = 2535, places = land.places.map { it.copy(x = it.x + 150, door = it.door.map { x -> x + 150 }) })
        assertEquals(mapOf(HOME to 0.5f, WOODS to 0.5f), of(880, 1019, longer))
    }

    @Test
    fun a_garden_without_those_lands_is_home() {
        assertEquals(mapOf(HOME to 1f), GardenPicture(wide = 1024, tall = 300).around(700..839, fire = false).lands)
        // Numbers that make no sense make no sense, and nothing falls over.
        val odd = land.copy(places = listOf(shelter("hut", 5), shelter("tent", 9_000), shelter("cabin", -40), shelter("cave", 3)))
        assertTrue(odd.around(10..0, fire = true).lands.values.all { it in 0f..1f })
        assertTrue(odd.around(0..100, fire = true).lands.values.all { it in 0f..1f })
    }

    @Test
    fun it_says_what_else_there_is_of_it() {
        assertEquals(GardenAround(mapOf(SEA to 1f), night = true, winter = true, weather = "storm", fire = true), land.copy(weather = "storm", season = "winter").around(2000..2100, fire = true))
        assertTrue(GardenAround().silent && GardenAround(mapOf(SEA to 0f), night = true).silent)
        assertTrue(!GardenAround(fire = true).silent && !GardenAround(mapOf(SEA to 0.1f)).silent)
    }
}
