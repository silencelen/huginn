package com.silencelen.huginn

import com.silencelen.huginn.data.GardenPicture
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the weather in the town of the garden is like for the ear: what is made for that, and not how it is to hear. */
class GardenRainSoundTest {
    private fun on(land: GardenLand, weather: String? = null, night: Boolean = false, winter: Boolean = false, bare: Boolean = false) = GardenAround(mapOf(land to 1f), night, winter, weather, bare = bare)
    private fun window(weather: String?, fire: Boolean = false) = GardenAround(weather = weather, fire = fire, window = true)

    private fun heard(seconds: Double, around: (Double) -> GardenAround?): ShortArray {
        var n = 0
        val sound = GardenSound(5) { around(n / RATE.toDouble()) }
        val all = ShortArray((seconds * RATE).toInt())
        while (n < all.size) { val part = ShortArray(minOf(1_000, all.size - n)); sound.next(part); part.copyInto(all, n); n += part.size }
        return all
    }
    private fun ShortArray.part(from: Double, to: Double) = copyOfRange((from * RATE).toInt(), (to * RATE).toInt().coerceAtMost(size))
    private fun ShortArray.loud(): Double = sqrt(sumOf { it.toDouble() * it } / size)
    private val soft = DoubleArray(RATE / 10) { 0.5 - 0.5 * cos(2 * PI * it / (RATE / 10)) }

    /** How loud it is at just [hertz], in each tenth of a second of it. */
    private fun ShortArray.tenths(hertz: Double): List<Double> {
        val turn = 2 * cos(2 * PI * hertz / RATE)
        return (0..size - soft.size step soft.size / 2).map { from ->
            var a = 0.0
            var b = 0.0
            for (i in soft.indices) { val now = this[from + i] * soft[i] + turn * a - b; b = a; a = now }
            sqrt((a * a + b * b - turn * a * b).coerceAtLeast(0.0)) / soft.size
        }
    }
    private fun ShortArray.at(hertz: Double): Double = tenths(hertz).max()

    /** The rain: it is all over the high ones at once, and goes on. */
    private fun rain(now: GardenAround, seconds: Double = 10.0): Double = heard(seconds) { now }.part(1.0, seconds).let { all -> listOf(4_100.0, 5_300.0, 6_700.0).sumOf { hertz -> all.tenths(hertz).average() } }

    @Test
    fun `it rains as in a storm and nothing thunders`() {
        val storm = rain(on(HOME, GardenPicture.STORM))
        // The wind of that is in it as well, and where there are leaves these are.
        for (land in GardenLand.entries) assertTrue(rain(on(land, GardenPicture.RAIN)) > 0.7 * storm, "$land: ${rain(on(land, GardenPicture.RAIN))}, and in a storm $storm")
        fun rolls(weather: String) = heard(60.0) { on(HOME, weather) }.let { all -> (1 until 60).map { all.part(it + 0.0, it + 1.0) }.map { some -> listOf(70.0, 90.0, 120.0).sumOf { some.at(it) } } }
        val thunder = rolls(GardenPicture.STORM).max()
        assertTrue(rolls(GardenPicture.RAIN).max() < 0.4 * thunder, "${rolls(GardenPicture.RAIN).max()}, and with thunder $thunder")
        assertTrue(rain(on(HOME, GardenPicture.RAIN, night = true)) > 0.7 * storm, "by night as well")
    }

    @Test
    fun `a shower is half of that`() {
        // Where there are no leaves and nothing sings there is hardly anything else as high.
        val (whole, half) = rain(on(HOME, GardenPicture.RAIN, bare = true)) to rain(on(HOME, GardenPicture.SHOWER, bare = true))
        val none = rain(on(HOME, bare = true))
        assertTrue(half - none in 0.4 * (whole - none)..0.65 * (whole - none), "$half of $whole, and $none without")
    }

    @Test
    fun `nothing sings in the rain and in a shower it goes on`() {
        // Nothing else there is as high by itself: the rain is all of it at once, and that is taken away by what is there in the dark.
        fun sings(weather: String?): Double {
            val (day, night) = heard(40.0) { on(HOME, weather) } to heard(40.0) { on(HOME, weather, night = true) }
            // By night there is another half of the leaves and no bird.
            return ShortArray(day.size) { (day[it] - night[it]).coerceIn(-30_000, 30_000).toShort() }.let { all -> (2_400..3_600 step 100).maxOf { all.at(it.toDouble()) } }
        }
        val fair = sings(null)
        assertTrue(sings(GardenPicture.SHOWER) > 0.7 * fair, "${sings(GardenPicture.SHOWER)} of $fair")
        assertTrue(sings(GardenPicture.RAIN) < 0.35 * fair, "${sings(GardenPicture.RAIN)} of $fair")
    }

    @Test
    fun `no gull cries in the rain nor in the snow`() {
        fun differ(weather: String?) = (heard(40.0) { on(SEA, weather) } to heard(40.0) { on(SEA, weather, night = true) }).let { (x, y) -> x.indices.chunked(RATE / 10).count { some -> some.any { abs(x[it] - y[it]) > 40 } } }
        assertTrue(differ(null) > 8 && differ(GardenPicture.SHOWER) > 8)
        assertEquals(0 to 0, differ(GardenPicture.RAIN) to differ(GardenPicture.SNOW))
    }

    @Test
    fun `snow takes the edge off everything and the wind is up a little`() {
        fun loud(land: GardenLand, weather: String?, winter: Boolean = true) = heard(20.0) { on(land, weather, winter = winter, night = true) }.part(1.0, 20.0).loud()
        assertTrue(loud(SEA, GardenPicture.SNOW) < 0.75 * loud(SEA, null), "${loud(SEA, GardenPicture.SNOW)} of ${loud(SEA, null)}")
        // Where there is next to nothing to be heard in winter there is that wind.
        val (snows, still) = loud(HOME, GardenPicture.SNOW) to loud(HOME, null)
        assertTrue(snows in 0.75 * still..1.6 * still, "$snows, and $still without")
        assertTrue(rain(on(HOME, GardenPicture.SNOW, winter = true)) < 0.2 * rain(on(HOME, GardenPicture.RAIN)), "it does not patter")
        assertTrue(loud(WOODS, GardenPicture.SNOW, winter = false) < 0.8 * loud(WOODS, null, winter = false), "nor is there more of the leaves where it is no winter yet")
    }

    @Test
    fun `mist and clouds are not heard at all`() {
        for (weather in listOf(GardenPicture.MIST, GardenPicture.GREY, "hail")) for (land in GardenLand.entries)
            assertContentEquals(heard(4.0) { on(land) }, heard(4.0) { on(land, weather) }, "$weather, $land")
    }

    @Test
    fun `in a winter without snow nothing sings and there are no leaves`() {
        for (night in listOf(false, true)) for (land in listOf(HOME, WOODS, MOUNTAINS, SEA))
            assertContentEquals(heard(6.0) { on(land, night = night, winter = true) }, heard(6.0) { on(land, night = night, bare = true) }, "as in a white one: $land, $night")
        // But what falls there is rain, and on a white one that is snow.
        val (rains, snows) = rain(on(HOME, GardenPicture.STORM)) to rain(on(HOME, GardenPicture.STORM, winter = true))
        for (wet in listOf(GardenPicture.STORM, GardenPicture.RAIN)) rain(on(HOME, wet, bare = true)).let { assertTrue(it > 0.7 * rains && it > 2 * snows, "$wet: $it, and $rains where there are leaves, and $snows in the snow") }
    }

    @Test
    fun `the picture says that it is such a winter`() {
        val land = GardenPicture(wide = 1024, tall = 300, season = GardenPicture.BARE, weather = GardenPicture.RAIN)
        assertEquals(GardenAround(mapOf(HOME to 1f), weather = GardenPicture.RAIN, bare = true), land.around(0..100, fire = false))
        assertEquals(GardenAround(mapOf(HOME to 1f), winter = true), land.copy(season = GardenPicture.WINTER, weather = null).around(0..100, fire = false))
        assertFalse(land.copy(season = "summer").around(0..100, fire = false).let { it.bare || it.winter })
    }

    @Test
    fun `at the window the rain is heard softly and there is nothing else of what is out there`() {
        val outside = rain(on(HOME, GardenPicture.RAIN))
        val within = rain(window(GardenPicture.RAIN))
        assertTrue(within in 0.1 * outside..0.5 * outside, "$within of $outside")
        assertTrue(rain(window(GardenPicture.SHOWER)) < 0.7 * within)
        assertFalse(window(GardenPicture.RAIN).silent)
        val purrs = VoiceSound.purr().loud()
        assertTrue(heard(12.0) { window(GardenPicture.RAIN) }.part(1.0, 12.0).loud() in 20.0..0.32 * purrs)
        // Where nothing is to be heard of it that is nothing, and nobody plays it.
        for (quiet in listOf(null, GardenPicture.SNOW, GardenPicture.MIST, GardenPicture.GREY)) {
            assertTrue(window(quiet).silent, "$quiet")
            assertTrue(heard(3.0) { window(quiet) }.all { it.toInt() == 0 }, "$quiet")
        }
        assertFalse(window(null, fire = true).silent)
    }

    @Test
    fun `none of them is loud beside what the buddy does nor cracks as it begins`() {
        val purrs = VoiceSound.purr().loud()
        val each = listOf(GardenPicture.RAIN, GardenPicture.SHOWER, GardenPicture.SNOW).flatMap { weather -> GardenLand.entries.map { on(it, weather) } + on(HOME, weather, bare = true) } + window(GardenPicture.RAIN) + window(GardenPicture.SHOWER)
        for (now in each) {
            val it = heard(8.0) { now }
            assertTrue(it.take(RATE / 300).all { v -> abs(v.toInt()) < 100 }, "$now begins with ${it.take(8)}")
            assertTrue(it.part(1.0, 8.0).loud() in 20.0..0.32 * purrs, "$now: ${it.part(1.0, 8.0).loud()}, and it purrs with $purrs")
            assertTrue(it.maxOf { v -> abs(v.toInt()) } < 0.4 * Short.MAX_VALUE, "$now")
        }
        for ((a, b) in (listOf(on(HOME)) + each + null).zipWithNext()) {
            val (stays, changes) = heard(2.4) { a } to heard(2.4) { t -> if (t < 1.5) a else b }
            val new = ShortArray(stays.size) { (changes[it] - stays[it]).toShort() }
            val from = new.indexOfFirst { abs(it.toInt()) > 1 }.takeIf { it >= 0 } ?: continue
            fun loud(ms: Int, long: Int) = new.copyOfRange(from + ms * RATE / 1_000, (from + (ms + long) * RATE / 1_000).coerceAtMost(new.size)).loud()
            assertTrue(loud(0, 10) <= 0.25 * (0 until 500 step 20).maxOf { loud(it, 20) } + 3, "from $a to $b")
        }
    }
}
