package com.silencelen.huginn

import com.silencelen.huginn.data.PictureSteps
import com.silencelen.huginn.data.PictureSums
import com.silencelen.huginn.data.SessionPicture
import com.silencelen.huginn.ui.Doing
import com.silencelen.huginn.ui.GoesOn
import com.silencelen.huginn.ui.OverviewPicture
import com.silencelen.huginn.ui.OverviewWords
import com.silencelen.huginn.ui.PictureHelpers
import com.silencelen.huginn.ui.PicturePart
import com.silencelen.huginn.ui.PictureSum
import com.silencelen.huginn.ui.TimeFormat
import com.silencelen.huginn.ui.TimePicture
import com.silencelen.huginn.ui.TimeWords
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is drawn of a session's time, and what is said of it: from the server's steps, in the reader's own zone. */
class OverviewPictureTest {
    private val utc = { _: Long -> TimeFormat(0, hour24 = false) }

    /** Tuesday 29 December 2026, midnight in Greenwich. */
    private val midnight = 1_798_502_400L
    private val hour = 3_600L
    private val day = 24 * hour
    private data class Told(val from: Long, val to: Long, val doing: Doing)

    /** The server's own way from what happened to steps (server/appd/lib/daypicture.js). */
    private fun rows(told: List<Told>, helpers: List<LongRange>, first: Long, until: Long, step: Long, sums: Boolean): PictureSteps {
        val from = first.floorDiv(step) * step
        val all = told.filter { it.to > from }
        val count = (until.floorDiv(step) - from / step + 1).toInt()
        fun part(i: Int, d: Doing) = all.filter { it.doing == d }.sumOf { maxOf(0, minOf(it.to, from + (i + 1) * step, until) - maxOf(it.from, from + i * step)) } * 100.0 / step
        val work = List(count) { minOf(100, kotlin.math.ceil(part(it, Doing.WORK)).toInt()) }
        val most = List(count) { i -> (from + i * step until from + (i + 1) * step step 60).maxOf { t -> helpers.count { t in it } } }
        val wait = List(count) { minOf(100 - work[it], kotlin.math.round(part(it, Doing.WAIT)).toInt()) }
        val rest = List(count) { minOf(100 - work[it] - wait[it], kotlin.math.round(part(it, Doing.REST)).toInt()) }
        fun long(d: Doing) = all.filter { it.doing == d }.sumOf { maxOf(0, minOf(it.to, until) - maxOf(it.from, from)) }
        return PictureSteps(from, step, work, wait, rest = if (rest.any { it > 0 }) rest else emptyList(), helpers = if (most.any { it > 0 }) most else emptyList(), sums = if (sums) PictureSums(long(Doing.WORK), long(Doing.WAIT), long(Doing.REST)) else null)
    }
    /** [sums]: a server that says them; one of before does not. */
    private fun picture(all: List<Told>, until: Long, helpers: List<LongRange> = emptyList(), open: String = "wait", step: Long = 900, sums: Boolean = false) =
        SessionPicture(until, open, day = rows(all, helpers, (until.floorDiv(900L) - 100) * 900, until, 900, sums), life = rows(all, helpers, all.first().from, until, step, sums))
    private fun drawn(p: SessionPicture, now: Long, doing: Doing = Doing.WAIT, helpers: Int = 0, began: Long? = null, restsAt: Long? = null, life: Boolean = false, wide: Int = 376, zone: (Long) -> TimeFormat = utc) =
        assertNotNull(OverviewPicture.of(p, GoesOn(doing, helpers, now, restsAt = restsAt), began, life, wide, zone))
    private fun TimePicture.words(zone: (Long) -> TimeFormat = utc) = parts.map { OverviewWords.part(it, this, zone) }
    private fun whole(p: TimePicture) {
        assertEquals(p.from, p.parts.first().from)
        assertEquals(p.to, p.parts.last().to)
        p.parts.zipWithNext { a, b -> assertEquals(a.to, b.from, "a gap, or one over the other") }
        assertTrue(p.parts.all { it.to > it.from }, "a part of no length")
    }

    @Test
    fun `a day as it was, with what goes on since the last word`() {
        val now = midnight + 19 * hour
        val all = listOf(Told(midnight - 3 * hour, midnight + 2 * hour + 600, Doing.WORK), Told(midnight + 2 * hour + 600, midnight + 7 * hour, Doing.WAIT), Told(midnight + 7 * hour, midnight + 9 * hour, Doing.WORK), Told(midnight + 9 * hour, midnight + 12 * hour, Doing.REST), Told(midnight + 12 * hour, midnight + 17 * hour, Doing.WORK))
        val p = drawn(picture(all, midnight + 17 * hour, listOf(midnight - 2 * hour..midnight + hour, midnight..midnight + 2 * hour)), now, began = midnight - 9 * day)
        whole(p)
        assertEquals(listOf(Doing.NONE, Doing.WORK, Doing.WAIT, Doing.WORK, Doing.REST, Doing.WORK, Doing.WAIT), p.parts.map { it.doing })
        assertEquals("Worked 12 h 10 min, waited for you 6 h 50 min, up to 2 helpers at once.", OverviewWords.sentence(p, null, utc))
        assertEquals(
            listOf("Yesterday 7:00 pm to 9:00 pm. Nothing went on.", "Yesterday 9:00 pm to 2:10 am. Worked 5 h 10 min, up to 2 helpers at once.", "2:10 am to 7:00 am. Waited for you 4 h 50 min.",
                "7:00 am to 9:00 am. Worked 2 h.", "9:00 am to 12:00 pm. At rest 3 h.", "12:00 pm to 5:00 pm. Worked 5 h.", "5:00 pm until now. Waited for you 2 h."),
            p.words(),
        )
        assertEquals(listOf("midnight", "6 am", "noon", "6 pm"), p.marks.map { it.word })
    }

    /** One that ends within a step ends once in it, whatever comes before and after: a step says how much, not when. */
    @Test
    fun `whatever is played, all of it is in the picture once, and as long as it was`() {
        for (seed in 1..60) {
            val dice = Random(seed)
            var at = midnight - dice.nextLong(1, 30) * hour
            val until = midnight + 5 * hour + dice.nextLong(900)
            val began = at
            val all = buildList { while (at < until) { val to = minOf(until, at + dice.nextLong(60, 4 * hour)); add(Told(at, to, Doing.entries[dice.nextInt(4)])); at = to } }
            val now = until + dice.nextLong(3 * hour)
            for (life in listOf(false, true)) {
                val p = drawn(picture(all, until), now, Doing.WAIT, began = began, life = life)
                whole(p)
                val since = if (p.whole) began else now - day
                fun really(d: Doing) = (all + Told(until, now, Doing.WAIT)).filter { it.doing == d }.sumOf { maxOf(0, it.to - maxOf(it.from, since)) }
                // A percent of a step is nine seconds, and the first step may be cut within.
                assertTrue(kotlin.math.abs(p.sum.workS - really(Doing.WORK)) <= 900 + 9 * 120, "seed $seed: worked ${p.sum.workS} and not ${really(Doing.WORK)}")
                assertTrue(kotlin.math.abs(p.sum.waitS - really(Doing.WAIT)) <= 900 + 9 * 120, "seed $seed: waited ${p.sum.waitS} and not ${really(Doing.WAIT)}")
                assertTrue(kotlin.math.abs(p.sum.restS - really(Doing.REST)) <= 900 + 9 * 120, "seed $seed: at rest ${p.sum.restS} and not ${really(Doing.REST)}")
            }
        }
    }

    /** From summer to winter time on 25 October 2026 at 1:00 in Greenwich, and back on 28 March 2027. */
    private val berlin = { ms: Long -> TimeFormat(if (ms / 1000 in 1_792_890_000L until 1_806_195_600L) 3_600 else 7_200, hour24 = true) }
    private val kathmandu = { _: Long -> TimeFormat(20_700, hour24 = true) }
    private val honolulu = { _: Long -> TimeFormat(-36_000, hour24 = false) }

    /** How much of the strip is of this colour. */
    private fun TimePicture.drawn(d: Doing, wide: Float, tall: Float) = bars(wide, tall).filter { it.doing == d }.sumOf { (it.to - it.from) * (it.top - it.foot).toDouble() }

    /** The server's own lengths of a step (server/appd/lib/daypicture.js). */
    private fun step(long: Long) = listOf(900L, 1_800, 3_600, 7_200, 14_400, 21_600, 43_200, 86_400).first { long / it + 2 <= 400 }

    @Test
    fun `as much of the picture is green or grey as is said, however long it was and wherever it is read`() {
        var most = 0.0
        for (seed in 1..48) {
            val dice = Random(seed)
            val long = listOf(20 * hour, 3 * day, 9 * day, 16 * day, 40 * day, 240 * day)[seed % 6] + dice.nextLong(20 * hour)
            // Somebody who answers after a minute, after an hour, or on another day.
            val (turn, wait) = listOf(600L to 200L, 1_500L to 2_200L, 60L to 14_000L, 5 * hour to 900L, 9_000L to 9 * hour)[dice.nextInt(5)]
            val until = midnight - 60 * day + dice.nextLong(80 * day)
            val all = buildList {
                var at = until - long
                while (at < until) for ((d, usual) in listOf(Doing.WORK to turn, listOf(Doing.WAIT, Doing.WAIT, Doing.REST, Doing.NONE)[dice.nextInt(4)] to wait)) {
                    val to = minOf(until, at + 1 + dice.nextLong(2 * usual))
                    if (to > at) add(Told(at, to, d)); at = to
                }
            }
            val now = until + dice.nextLong(9 * hour)
            for (sums in listOf(true, false)) picture(all, until, step = step(long), sums = sums).let { of -> for ((n, zone) in listOf(utc, berlin, kathmandu, honolulu).withIndex()) for (life in listOf(false, true)) for (wide in listOf(284, 376, 724)) {
                val p = drawn(of, now, began = until - long, restsAt = until + 4 * hour, life = life, wide = wide, zone = zone)
                whole(p)
                val (span, tall) = (p.to - p.from).toDouble() to if (seed % 2 == 0) 28f else 46f
                for ((d, told) in listOf(Doing.WORK to p.sum.workS, Doing.WAIT to p.sum.waitS)) {
                    val off = kotlin.math.abs(p.drawn(d, wide.toFloat(), tall) - told / span)
                    most = maxOf(most, off)
                    assertTrue(off < 0.05, "seed $seed, ${long / day} days, zone $n, $wide dp, life $life, sums $sums: $d is ${(100 * p.drawn(d, wide.toFloat(), tall)).toInt()} of 100 drawn, and ${(100 * told / span).toInt()} told: \"${OverviewWords.sentence(p, null, zone)}\"")
                }
                // Nothing over anything else, and nothing outside.
                val bars = p.bars(wide.toFloat(), tall)
                assertTrue(bars.all { it.from in 0f..it.to && it.to <= 1.01f && it.foot in 0f..it.top && it.top <= 1f }, "$bars")
                if (!p.columns) bars.zipWithNext { a, b -> assertTrue(b.from >= a.to - 1e-6f, "$a and $b") }
                if (p.whole && sums) assertEquals(all.filter { it.doing == Doing.WORK }.sumOf { it.to - it.from }, p.sum.workS, "to the second")
            } }
        }
        assertTrue(most > 0.001, "nothing was compared")
    }

    /** What the parts say one after the other is what the sentence says of all of them. */
    @Test
    fun `the parts together are the whole, in every zone`() {
        for (days in listOf(1, 3, 6, 16, 45, 240)) for ((n, zone) in listOf(utc, berlin, kathmandu, honolulu).withIndex()) for (sums in listOf(true, false)) {
            val until = midnight - 30 * day + 11 * hour
            val all = (days * 4 downTo 1).flatMap { q -> (until - q * 6 * hour).let { listOf(Told(it, it + 2 * hour, Doing.WORK), Told(it + 2 * hour, it + 6 * hour, Doing.WAIT)) } }
            val p = drawn(picture(all, until, step = step(days * day), sums = sums), until + 60, began = until - days * day, life = true, zone = zone)
            whole(p)
            assertEquals(days > 2, p.columns, "$days days")
            val (work, wait) = p.parts.sumOf { it.sum.workS } to p.parts.sumOf { it.sum.waitS }
            assertTrue(kotlin.math.abs(work - p.sum.workS) <= maxOf(60, p.sum.workS / 25), "$days days, zone $n: ${work / 60} min in the parts, ${p.sum.workS / 60} told")
            assertTrue(kotlin.math.abs(wait - p.sum.waitS) <= maxOf(60, p.sum.waitS / 25), "$days days, zone $n: ${wait / 60} min in the parts, ${p.sum.waitS / 60} told")
            assertTrue(p.parts.all { it.sum.workS + it.sum.waitS + it.sum.restS <= it.to - it.from + 3 }, "more in a part than it is long: ${p.parts.map { it.sum.workS + it.sum.waitS + it.sum.restS - (it.to - it.from) }}")
        }
    }

    @Test
    fun `a session that waits every few minutes has not worked without a break`() {
        val began = midnight - 23 * hour
        val all = (0 until 92).flatMap { listOf(Told(began + it * 900L, began + it * 900L + 780, Doing.WORK), Told(began + it * 900L + 780, began + (it + 1) * 900L, Doing.WAIT)) }
        val p = drawn(picture(all, midnight, sums = true), midnight, began = began)
        assertEquals("Worked 19 h 55 min, waited for you 3 h 5 min.", OverviewWords.sentence(p, null, utc))
        assertTrue(p.parts.filter { it.doing == Doing.WAIT }.sumOf { it.to - it.from } > 2.7 * hour, p.words().joinToString())
        assertTrue(kotlin.math.abs(p.sum.waitS - p.parts.sumOf { it.sum.waitS }) < 300, "put together, and none lost but by whole percents")
    }

    @Test
    fun `a minute a day for eight months is four hours`() {
        val from = midnight - 239 * day
        val all = (0 until 240L).flatMap { d -> listOf(Told(from + d * day + 600, from + d * day + 660, Doing.WORK), Told(from + d * day + 660, from + d * day + 4 * hour, Doing.WAIT), Told(from + d * day + 4 * hour, from + (d + 1) * day + 600, Doing.REST)) }
        val until = midnight + 4 * hour
        fun of(sums: Boolean) = drawn(picture(all.filter { it.from < until }, until, step = 86_400, sums = sums), until, began = from + 600, life = true, wide = 1_300)
        assertEquals("Worked 4 h, waited for you 38 days.", OverviewWords.sentence(of(true), null, utc))
        assertTrue(OverviewWords.sentence(of(false), null, utc).startsWith("Worked about 4 h, waited for you about "), "an older server: ${OverviewWords.sentence(of(false), null, utc)}")
        // A day of its own is known by a percent, which is a quarter of an hour: about, whatever the sum is.
        assertEquals("Thu 24 Dec. Worked about 1 min, waited for you about 3 h 50 min.", of(true).words().single { "24 Dec" in it })
    }

    @Test
    fun `over three days each column is some hours, by the reader's own clock, on the night it changes too`() {
        val autumn = 1_792_890_000L
        val began = autumn - 5 * day
        val p = drawn(picture(listOf(Told(began, autumn + 5 * day, Doing.WORK)), autumn + 5 * day, step = 3_600, sums = true), autumn + 5 * day, began = began, life = true, wide = 420, zone = berlin)
        assertTrue(p.columns && !p.byDays)
        val edges = p.parts.map { it.from }.drop(1)
        assertTrue(edges.all { TimeWords.secondOfDay(it * 1000, berlin(it * 1000)) % (3 * hour) == 0L }, "$edges")
        assertEquals(setOf(3 * hour, 4 * hour), p.parts.drop(1).dropLast(1).map { it.to - it.from }.toSet(), "that night has an hour more")
        assertEquals("20 Oct 06:00 to 09:00. Worked 3 h.", p.words(berlin)[1])
        assertEquals("Wed 03:00 to 06:00. Worked 3 h.", p.words(berlin).last { "Wed 03" in it })
        assertTrue(p.words(berlin).last().endsWith(" until now. Worked 2 h."), p.words(berlin).last())
    }

    @Test
    fun `a few hours of a week at an end are no line of their own, and are counted`() {
        // From a Sunday at ten in the evening to a Monday at three in the morning.
        val began = midnight - 233 * day + 22 * hour
        val now = midnight - day + 3 * hour
        val p = drawn(picture(listOf(Told(began, now, Doing.WORK)), now, step = 86_400, sums = true), now, began = began, life = true)
        assertEquals("Sun" to "Mon", TimeWords.weekday(began * 1000, utc(0)) to TimeWords.weekday(now * 1000, utc(0)))
        whole(p)
        assertTrue(p.parts.all { it.to - it.from >= 7 * day }, "${p.parts.map { (it.to - it.from) / hour }}")
        assertTrue(p.words().first().startsWith("10 May to 17 May."), p.words().first())
        assertEquals(now - began, p.parts.sumOf { it.sum.workS })
        assertTrue(p.words().last().startsWith("21 Dec to 28 Dec."), p.words().last())
    }

    @Test
    fun `at the end it is now, and what is over a year ago has its year`() {
        val began = midnight - 700 * day
        val p = drawn(picture(listOf(Told(began, midnight + 10 * hour, Doing.WORK)), midnight + 10 * hour, step = 345_600, sums = true), midnight + 10 * hour, began = began, life = true)
        assertEquals(midnight + 10 * hour, p.to)
        assertEquals("Since it began, 28 Jan 2025", OverviewWords.sinceItBegan(p, began, utc))
        assertEquals("28 Jan 2025 to 9 Feb 2025", p.words().first().substringBefore("."))
        assertEquals("Feb 2025", p.marks.first().word)
        assertTrue(p.marks.last().word.length == 3, "${p.marks}")
    }

    @Test
    fun `helpers that were done before the last day began are not of it`() {
        val now = midnight + 9 * hour + 700
        val since = now - day
        fun most(vararg helpers: LongRange) = drawn(picture(listOf(Told(midnight - 9 * day, midnight + 9 * hour, Doing.WORK)), midnight + 9 * hour, helpers.toList()), now, began = midnight - 9 * day).let { it.sum.helpers to it.most }
        assertEquals(0 to 0, most(since - 600..since - 60), "three minutes before, in the same quarter of an hour")
        assertEquals(1 to 1, most(since - 600..since - 60, since - 600..since + 3 * hour), "of two that one that is still there")
        assertEquals(1 to 1, most(midnight + hour..midnight + hour + 60))
    }

    @Test
    fun `the nearest part within reach of a finger, and the middle of a wide one is its own`() {
        val all = listOf(Told(midnight - 30 * hour, midnight, Doing.WAIT), Told(midnight, midnight + 480, Doing.WORK), Told(midnight + 480, midnight + 2 * hour, Doing.WAIT), Told(midnight + 2 * hour, midnight + 2 * hour + 480, Doing.WORK), Told(midnight + 2 * hour + 480, midnight + 9 * hour, Doing.WAIT))
        val p = drawn(picture(all, midnight + 9 * hour), midnight + 9 * hour, began = midnight - 30 * hour)
        val reach = 20 * day / 376
        fun at(s: Long) = p.partNear(midnight + s, reach)!!.let { it.doing to (it.from > midnight + hour) }
        // Within its quarter of an hour it is drawn a little later than it was.
        assertEquals(Doing.WORK to false, at(-reach + 300))
        assertEquals(Doing.WAIT to false, at(-reach - 600))
        assertEquals(Doing.WORK to false, at(1_800))
        assertEquals(Doing.WAIT, at(hour).first, "between two turns")
        assertEquals(Doing.WORK to true, at(2 * hour - 900))
        assertNull(p.partNear(p.from - 1, reach))
    }

    /** Word for word what a server sends: this one, one of before, and one that says more than is known here. */
    @Test
    fun `what comes over the wire, of a server of before and of a later one`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        fun of(more: String) = json.decodeFromString<SessionPicture>("""{"until": 1798502400, "open": "wait", "restsAt": 1798516800, "day": {"from": 1798412400, "step": 900, "work": [], "wait": [], "rest": [], "helpers": []},
            "life": {"from": 1798329600, "step": 86400, "work": [1, 1, 1], "wait": [17, 17, 0], "rest": [82, 82, 0], "helpers": []$more}}""")
        fun said(p: SessionPicture) = OverviewWords.sentence(drawn(p, midnight + 60, began = 1_798_329_600L, life = true).sum)
        assertEquals("Worked about 2 min, waited for you about 8 h 10 min.", said(of("")))
        assertEquals("Worked 2 min, waited for you 8 h.", said(of(""", "sums": {"work": 120, "wait": 28740, "rest": 143880, "soon": 5}, "more": [1]""")))
    }

    @Test
    fun `ten minutes old, it is drawn from its first word on, and not as a line at the end of a day`() {
        val began = midnight + 14 * hour + 5 * 60
        val p = drawn(picture(listOf(Told(began, began + 360, Doing.WORK)), began + 360), began + 600, began = began)
        whole(p)
        assertTrue(p.whole && !OverviewPicture.hasDay(began, began + 600))
        assertEquals(began, p.from)
        assertEquals(listOf(Doing.WORK, Doing.WAIT), p.parts.map { it.doing })
        assertEquals("Since it began, 2:05 pm", OverviewWords.sinceItBegan(p, began, utc))
        assertEquals("Worked 6 min, waited for you 4 min.", OverviewWords.sentence(p.sum))
    }

    @Test
    fun `it worked through the night without a break, and that is one part`() {
        val p = drawn(picture(listOf(Told(midnight - 40 * hour, midnight + 9 * hour, Doing.WORK)), midnight + 9 * hour, open = "work"), midnight + 9 * hour + 1_200, Doing.WORK, began = midnight - 40 * hour)
        assertEquals(1, p.parts.size)
        assertEquals("Worked 24 h.", OverviewWords.sentence(p.sum))
        assertEquals("Yesterday 9:15 am until now. Worked 24 h.", p.words().single())
    }

    @Test
    fun `one that nobody writes to waits for four hours and rests then, and says since when`() {
        val old = picture(listOf(Told(midnight - 9 * day, midnight - 7 * day, Doing.WORK)), midnight - 7 * day)
        assertEquals("Waited for you 24 h.", OverviewWords.sentence(drawn(old, midnight + hour, began = midnight - 9 * day), null, utc), "an older server knows no rest")
        val at = midnight - 7 * day + 4 * hour
        val rests = drawn(old, midnight + hour, began = midnight - 9 * day, restsAt = at)
        assertEquals("At rest since 22 Dec.", OverviewWords.sentence(rests, at, utc))
        assertEquals("At rest since Sun.", OverviewWords.sentence(rests, midnight - 2 * day + 60, utc))
        assertEquals(listOf("Yesterday 1:00 am until now. At rest 24 h."), rests.words())
        val tonight = drawn(picture(listOf(Told(midnight - 9 * hour, midnight - 6 * hour, Doing.WORK)), midnight - 6 * hour), midnight + 7 * hour, began = midnight - 5 * day, restsAt = midnight - 2 * hour)
        assertEquals("Worked 3 h, waited for you 4 h, then at rest since 10:00 pm.", OverviewWords.sentence(tonight, midnight - 2 * hour, utc))
        assertEquals("Yesterday 10:00 pm until now. At rest 9 h.", tonight.words().last())
        assertEquals(0, rests.most)
    }

    @Test
    fun `helpers go on to the present, and nobody is waited for meanwhile`() {
        val p = drawn(picture(listOf(Told(midnight, midnight + hour, Doing.WORK)), midnight + hour, listOf(midnight..midnight + hour)), midnight + 3 * hour, Doing.NONE, helpers = 3, began = midnight - 5 * day)
        assertEquals("Worked 1 h, up to 3 helpers at once.", OverviewWords.sentence(p.sum))
        assertEquals(p.to, p.helpers.last().to)
        assertEquals(3, p.helpers.last().most)
        assertEquals("1:00 am until now. Up to 3 helpers at once.", p.words().last())
        assertEquals(0, drawn(picture(listOf(Told(midnight, midnight + hour, Doing.WORK)), midnight + hour), midnight + 2 * hour).most)
        assertEquals("Worked 1 h, up to 3,000 helpers at once.", OverviewWords.sentence(PictureSum(3_600, helpers = 3_000)))
        assertEquals("Worked 1 h, 1 helper.", OverviewWords.sentence(PictureSum(3_600, helpers = 1)))
    }

    @Test
    fun `the helpers of a turn are not told of the waiting after it`() {
        val p = drawn(picture(listOf(Told(midnight, midnight + 600, Doing.WORK), Told(midnight + 600, midnight + 4 * hour, Doing.WAIT)), midnight + 4 * hour, listOf(midnight..midnight + 600)), midnight + 4 * hour + 60, began = midnight - 5 * day)
        assertEquals("12:10 am until now. Waited for you 3 h 50 min.", p.words().last())
        assertEquals("12:00 am to 12:10 am. Worked 10 min, 1 helper.", p.words()[p.parts.size - 2])
    }

    @Test
    fun `a column of helpers belongs to the part it is mostly in`() {
        val (work, wait) = PicturePart(0, 1_000, Doing.WORK, PictureSum()) to PicturePart(1_000, 9_000, Doing.WAIT, PictureSum())
        val edge = PictureHelpers(900, 1_100 - 50, 3)
        assertEquals(listOf(true, false), listOf(work, wait).map { edge.within(it) })
        assertTrue(PictureHelpers(0, 900, 1).within(PicturePart(300, 420, Doing.WORK, PictureSum())), "a short turn within one column")
        assertTrue(!edge.within(PicturePart(5_000, 6_000, Doing.WORK, PictureSum())))
    }

    @Test
    fun `a moment between two turns is not drawn, and is counted`() {
        val all = listOf(Told(midnight, midnight + 2 * hour, Doing.WORK), Told(midnight + 2 * hour, midnight + 2 * hour + 120, Doing.WAIT), Told(midnight + 2 * hour + 120, midnight + 4 * hour, Doing.WORK))
        val p = drawn(picture(all, midnight + 4 * hour, open = "work"), midnight + 4 * hour + 30, Doing.WORK, began = midnight - 5 * day)
        assertEquals(listOf(Doing.NONE, Doing.WORK), p.parts.map { it.doing })
        assertEquals("12:00 am until now. Worked 4 h, waited for you 2 min.", p.words().last())
    }

    @Test
    fun `five months are days, or weeks where there is no room for days, and every hour is in them`() {
        val began = midnight - 150 * day + 10 * hour
        val all = (0 until 150L).flatMap { d -> listOf(Told(began + d * day, began + d * day + 6 * hour, Doing.WORK), Told(began + d * day + 6 * hour, began + (d + 1) * day, Doing.WAIT)) }
        val until = began + 149 * day + 6 * hour
        val p = picture(all.filter { it.to <= until }, until, listOf(began..began + 2 * hour), step = 43_200)
        for ((wide, count) in mapOf(760 to 150, 376 to 23, 292 to 23)) {
            val a = drawn(p, until + 60, began = began, life = true, wide = wide)
            whole(a)
            assertTrue(a.byDays)
            assertEquals(count, a.parts.size, "$wide dp")
            assertTrue(kotlin.math.abs(a.sum.workS - 900 * hour) < 40 * hour, "${a.sum.workS / hour} h")
            assertTrue(a.parts.all { it.work + it.wait <= 1.0001f })
            assertEquals(1, a.most)
            assertTrue(a.marks.size in 3..8, "${a.marks}")
        }
        val phone = drawn(p, until + 60, began = began, life = true)
        assertEquals(listOf("Aug", "Sep", "Oct", "Nov", "Dec"), phone.marks.map { it.word })
        assertEquals("3 Aug to 9 Aug. Worked 43 h, waited for you 5 days 5 h.", phone.words()[1])
        assertEquals("Mon 28 Dec. Worked 6 h, waited for you 10 h.", drawn(p, until + 60, began = began, life = true, wide = 760).words().last())
        assertEquals("Since it began, 1 Aug", OverviewWords.sinceItBegan(phone, began, utc))
        // Ten years, in case.
        val years = drawn(picture(listOf(Told(midnight - 3_650 * day, midnight, Doing.WORK)), midnight, step = 10 * 604_800), midnight, began = midnight - 3_650 * day, life = true)
        assertTrue(years.parts.size <= 75 && years.marks.size <= 8, "${years.parts.size} parts, ${years.marks}")
    }

    @Test
    fun `it is told in the reader's own time, on the nights the clocks change too`() {
        fun marks(noonUtc: Long) = drawn(picture(listOf(Told(noonUtc - 30 * hour, noonUtc, Doing.WORK)), noonUtc), noonUtc, began = noonUtc - 30 * hour, zone = berlin).marks
        val autumn = marks(1_792_890_000L + 11 * hour)
        assertEquals(listOf("18:00", "00:00", "06:00", "12:00"), autumn.map { it.word })
        assertEquals(listOf(6 * hour, 7 * hour, 6 * hour), autumn.zipWithNext { a, b -> b.at - a.at }, "the night has an hour more")
        assertEquals(listOf(6 * hour, 5 * hour, 6 * hour), marks(1_806_195_600L + 11 * hour).zipWithNext { a, b -> b.at - a.at }, "and one less")
        assertEquals(1_792_890_000L - 3 * hour, TimeWords.midnight(TimeWords.localDay(1_792_890_000_000L, berlin(1_792_890_000_000L)), berlin))
        // Half an hour from everybody else.
        val delhi = { _: Long -> TimeFormat(19_800, hour24 = false) }
        assertEquals(listOf("6 pm", "midnight", "6 am", "noon"), drawn(picture(listOf(Told(midnight - 30 * hour, midnight + 7 * hour, Doing.WORK)), midnight + 7 * hour), midnight + 7 * hour, began = midnight - 30 * hour, zone = delhi).marks.map { it.word })
    }

    @Test
    fun `nothing creeps while time goes on, and what is under a finger is found again`() {
        val p = picture(listOf(Told(midnight - 40 * hour, midnight - 2 * hour, Doing.WORK)), midnight - 2 * hour)
        val (a, b) = drawn(p, midnight + 31, began = midnight - 40 * hour) to drawn(p, midnight + 850, began = midnight - 40 * hour)
        assertEquals(a.from, b.from)
        assertEquals(a.parts.map { it.from }, b.parts.map { it.from })
        assertEquals(a.partAt(midnight - hour)?.from, b.partAt(midnight - hour)?.from)
        assertEquals(Doing.WAIT, b.partAt(b.to)?.doing, "the very end belongs to the last part")
        assertNull(b.partAt(b.from - 1))
    }

    @Test
    fun `what does not fit together draws nothing, and nothing falls`() {
        val on = GoesOn(Doing.WAIT, 0, midnight)
        assertNull(OverviewPicture.of(SessionPicture(), on, null, false, 376, utc))
        assertNull(OverviewPicture.of(picture(listOf(Told(midnight, midnight + hour, Doing.WORK)), midnight + hour), on, midnight + hour, true, 376, utc), "it begins after the present")
        // A transcript that is ahead of the clock, percents that are none, rows of other lengths, no room at all.
        val odd = PictureSteps(midnight - 100 * 900, 900, List(101) { if (it % 2 == 0) 170 else -5 }, listOf(90), rest = listOf(80, 80), helpers = listOf(1, 2))
        for (life in listOf(true, false)) for (wide in listOf(0, 376)) for (until in listOf(0L, midnight - 7 * day, midnight + day)) {
            val p = assertNotNull(OverviewPicture.of(SessionPicture(until, "sleep", day = odd, life = odd), on, null, life, wide, utc))
            whole(p)
            assertTrue(p.sum.workS + p.sum.waitS + p.sum.restS <= 25 * hour + 900, "${p.sum}")
        }
    }

    @Test
    fun `how long, in words`() {
        for ((s, words) in mapOf(1L to "under a minute", 45L to "1 min", 59L * 60 to "59 min", 6 * hour to "6 h", 6 * hour + 38 * 60 to "6 h 40 min", 9 * hour + 58 * 60 to "10 h", 16 * hour + 44 * 60 to "16 h 45 min", 31 * hour + 1_900 to "32 h", 102 * hour to "4 days 6 h", 400 * hour to "16 days")) assertEquals(words, OverviewWords.long(s))
    }
}
