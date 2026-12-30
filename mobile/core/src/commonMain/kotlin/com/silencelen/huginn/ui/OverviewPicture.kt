package com.silencelen.huginn.ui

import com.silencelen.huginn.data.PictureSteps
import com.silencelen.huginn.data.SessionPicture
import com.silencelen.huginn.data.localTimeFormat

/**
 * What a session did for a while. It waits for its person ([WAIT]) until so much time has gone by that nobody is waited for any
 * more ([REST]). [NONE] is none of these: its helpers work and it does not, or it was cut off.
 */
enum class Doing { WORK, WAIT, REST, NONE }

/**
 * Seconds of work, of waiting and of rest in a stretch of time, and the most helpers that ran at once in it. [about]: they are put
 * together from whole percents of long steps, and may be off by more than anybody would read past.
 */
data class PictureSum(val workS: Long = 0, val waitS: Long = 0, val restS: Long = 0, val helpers: Int = 0, val about: Boolean = false)

/**
 * What one finds under a finger or the pointer. Epoch seconds. [doing] is what it was. In a picture of columns
 * ([TimePicture.columns]) it is what most of it was, and [work] and [wait] are their shares of it (0 to 1).
 */
data class PicturePart(val from: Long, val to: Long, val doing: Doing, val sum: PictureSum, val work: Float = 0f, val wait: Float = 0f)

/** A column of helpers. */
data class PictureHelpers(val from: Long, val to: Long, val most: Int) {
    /** Mostly in [part], and not only at its edge. */
    fun within(part: PicturePart): Boolean = (minOf(to, part.to) - maxOf(from, part.from)) * 2 > minOf(to - from, part.to - part.from)
}

/** A word under the picture, at its moment. */
data class PictureMark(val at: Long, val word: String)

/**
 * A piece of colour: from [from] to [to] of the picture's width and from [foot] to [top] of the strip's height, all of them 0 to 1.
 * Rest is a line at the foot, which has no height of its own.
 */
data class PictureBar(val doing: Doing, val from: Float, val to: Float, val foot: Float, val top: Float, val part: PicturePart)

/**
 * A session's time, ready to be drawn from [from] to [to]: [parts] one after the other, and [helpers] over them. When it goes over
 * more than two days each part is a column of some hours, of a day or of more ([columns]): a single turn is thinner than a line
 * then, and what lies between two of them as well.
 */
data class TimePicture(
    val from: Long,
    val to: Long,
    val parts: List<PicturePart>,
    val helpers: List<PictureHelpers>,
    val sum: PictureSum,
    val columns: Boolean,
    /** Its columns are whole days, or more of them. */
    val byDays: Boolean,
    /** All of the session is in it, and not only its last day. */
    val whole: Boolean,
    /** It ends at the present, and not where the numbers that are held end. */
    val now: Boolean,
    val marks: List<PictureMark>,
) {
    val most: Int get() = helpers.maxOfOrNull { it.most } ?: 0

    fun partAt(at: Long): PicturePart? = parts.firstOrNull { at >= it.from && at < it.to } ?: parts.lastOrNull()?.takeIf { at >= it.to && at <= to }

    /**
     * What a finger at [at] means that covers [reach] seconds to each side: a part beside it that is narrower than that, or else the
     * one under it. A wide one keeps its middle to itself.
     */
    fun partNear(at: Long, reach: Long): PicturePart? {
        val under = partAt(at) ?: return null
        val long = under.to - under.from
        if (long <= reach) return under
        fun away(p: PicturePart) = maxOf(p.from - at, at - p.to)
        return parts.filter { it !== under && it.to - it.from < reach && away(it) <= minOf(reach, long / 3) }.minByOrNull(::away) ?: under
    }

    /**
     * What is drawn of the parts when the picture is [wide] and its strip [tall] dp. As much of it is of a colour as was of its
     * kind; only what is thinner than a line is drawn as one, and a thinner one the more there are of them.
     */
    fun bars(wide: Float, tall: Float): List<PictureBar> {
        val span = (to - from).toFloat()
        fun x(at: Long) = (at - from) / span
        if (columns) return parts.flatMap { p ->
            val (a, b) = x(p.from) to x(p.to)
            // A minute of work on a day is seen as well.
            val work = if (p.work > 0) maxOf(p.work, minOf(1 / tall, 1f)) else 0f
            listOfNotNull(
                PictureBar(Doing.REST, a, b, 0f, 0f, p).takeIf { p.doing == Doing.REST },
                PictureBar(Doing.WAIT, a, b, work, minOf(1f, work + p.wait), p).takeIf { p.wait > 0 },
                PictureBar(Doing.WORK, a, b, 0f, work, p).takeIf { work > 0 },
            )
        }
        val line = 1 / maxOf(1f, wide)
        val thin = parts.count { it.doing == Doing.WORK && (it.to - it.from) / span < line }
        val least = if (thin == 0) line else (THIN / thin).coerceIn(line / 3, line)
        val out = ArrayList<PictureBar>()
        for (p in parts) if (p.doing != Doing.NONE) {
            // Never over the one before it, which may have been drawn wider than it was.
            val a = maxOf(x(p.from), out.lastOrNull()?.takeIf { it.doing == Doing.WORK }?.to ?: 0f)
            val b = if (p.doing == Doing.WORK) maxOf(x(p.to), a + least) else x(p.to)
            if (b > a) out += PictureBar(p.doing, a, b, 0f, if (p.doing == Doing.REST) 0f else 1f, p)
        }
        return out
    }

    private companion object {
        /** All lines that are drawn wider than they are take no more of the picture than this. */
        const val THIN = 0.03f
    }
}

/**
 * What goes on since the last thing that was written, up to [toS]: the present ([now]), or as far as anybody knows. Waiting is rest
 * from [restsAt] on. [works]: the session is at work again, and nothing of that is written yet.
 */
data class GoesOn(val doing: Doing, val helpers: Int, val toS: Long, val now: Boolean = true, val restsAt: Long? = null, val works: Boolean = false) {
    /** It is at rest at the end of the picture: what is said of this moment, and of the picture. */
    val rests: Boolean get() = !works && restsFrom != null

    /** When its waiting became rest. */
    val restsFrom: Long? get() = restsAt?.takeIf { doing == Doing.WAIT && it <= toS }
}

/** Makes what is drawn from the server's steps (docs/reference/api.md, "The day as a picture"). */
object OverviewPicture {
    private const val HOUR = 3_600L
    private const val DAY = 24 * HOUR

    /** The narrowest a column of helpers is drawn, and one of hours or days, in dp. */
    private const val HELPERS_DP = 3
    private const val COLUMN_DP = 5

    /** Up to here each turn has its own place in the picture. */
    private const val TURNS = 2 * DAY

    /** A session younger than a day has one picture: all of it. */
    fun hasDay(startedAtS: Long?, toS: Long): Boolean = startedAtS == null || startedAtS <= 0 || toS - startedAtS > DAY

    /**
     * @param life all of it; else the last 24 hours, or since it began when that is less
     * @param wide how much room there is, in dp
     * @return null when there is nothing to draw
     */
    fun of(p: SessionPicture, on: GoesOn, startedAtS: Long?, life: Boolean, wide: Int, zone: (Long) -> TimeFormat = ::localTimeFormat): TimePicture? {
        val whole = life || !hasDay(startedAtS, on.toS)
        val rows = if (whole) p.life else p.day
        if (rows.step <= 0 || rows.work.isEmpty()) return null
        val began = startedAtS?.takeIf { it > 0 } ?: rows.from
        // The last day begins on the edge of a step, so that nothing creeps to the left while time goes on.
        val from = if (whole) maxOf(rows.from, began) else (on.toS - DAY).floorDiv(rows.step) * rows.step
        if (on.toS <= from) return null
        val known = minOf(p.until, on.toS)
        val shares = shares(rows, known, if (whole) began else rows.from)
        // Of 24 hours, and not of the piece of a step more that is drawn.
        val since = if (whole) from else on.toS - DAY
        val helpers = Helpers(rows, known, on, since)
        val goesOn = after(known, on)
        fun of(d: Doing) = goesOn.sumOf { if (it.doing == d) it.to - it.from else 0 }
        // What all of it was together the server says to the second. Without that, and a percent may be a quarter of an hour, it is about.
        fun exactly(sum: PictureSum) = rows.sums?.takeIf { whole && p.until <= on.toS }
            ?.let { sum.copy(workS = it.work + of(Doing.WORK), waitS = it.wait + of(Doing.WAIT), restS = it.rest + of(Doing.REST), about = false) }
            ?: sum.copy(about = rows.sums == null && shares.sumOf { it.unsure } > 60)
        val hours = hoursOf(from, on.toS, rows.step, maxOf(1, wide / COLUMN_DP))
        if (hours != 0) {
            val line = (on.toS - from) / maxOf(1, wide)
            val (edges, byDays) = if (hours != null) hourEdges(from, on.toS, hours, line, zone) to false else dayEdges(from, on.toS, rows.step, maxOf(1, wide / COLUMN_DP), line, zone) to true
            val parts = columns(edges, shares, goesOn, helpers)
            fun all(what: (PictureSum) -> Long) = parts.sumOf { what(it.sum) }
            return TimePicture(
                from, on.toS, parts, parts.filter { it.sum.helpers > 0 }.map { PictureHelpers(it.from, it.to, it.sum.helpers) },
                exactly(PictureSum(all { it.workS }, all { it.waitS }, all { it.restS }, parts.maxOf { it.sum.helpers })),
                columns = true, byDays = byDays, whole = whole, now = on.now, marks = marks(from, on.toS, zone),
            )
        }
        val all = stretches(shares, goesOn)
        return TimePicture(
            from, on.toS,
            parts = calm(all.mapNotNull { it.within(from, on.toS) }, (on.toS - from) / 300).map {
                PicturePart(it.from, it.to, it.doing, PictureSum(it[Doing.WORK], it[Doing.WAIT], it[Doing.REST], helpers.inside(it.from, it.to, it.doing)))
            },
            helpers = helpers.columns(from, on.toS, maxOf(1, wide / HELPERS_DP)),
            sum = exactly(sum(all, since, on.toS).copy(helpers = helpers.most(since, on.toS))),
            columns = false, byDays = false, whole = whole, now = on.now, marks = marks(from, on.toS, zone),
        )
    }

    // ------------------------------------------------------------ from steps to stretches

    private class Stretch(val from: Long, val to: Long, val doing: Doing) {
        fun within(a: Long, b: Long): Stretch? = if (from >= a && to <= b) this else Stretch(maxOf(from, a), minOf(to, b), doing).takeIf { it.to > it.from }
    }

    /** How much of a step was what, in seconds; by [unsure] seconds it may have been more or less. */
    private class Share(val from: Long, private val each: LongArray, val unsure: Long) {
        operator fun get(d: Doing): Long = each[d.ordinal]
        val long: Long = each.sum()
        val all: List<Doing> = Doing.entries.filter { get(it) > 0 }
    }

    /** The steps up to [known]; of the first and the last one only what the session was there for. */
    private fun shares(rows: PictureSteps, known: Long, began: Long): List<Share> {
        val work = workOf(rows)
        return rows.work.indices.mapNotNull { i ->
            val from = maxOf(rows.from + i * rows.step, began)
            val long = minOf(rows.from + (i + 1) * rows.step, known) - from
            if (long <= 0) return@mapNotNull null
            var left = long
            fun Long.fits() = coerceIn(0, left).also { left -= it }
            fun of(all: List<Int>) = (all.percent(i) * rows.step / 100).fits()
            val each = longArrayOf(work(i).fits(), of(rows.wait), of(rows.rest), 0)
            // What whole percents leave over is nothing by itself.
            each[if (left * 33 >= rows.step || left == long) Doing.NONE.ordinal else each.indices.maxBy { each[it] }] += left
            val unsure = listOf(rows.work, rows.wait).count { it.percent(i) in 1..99 } * rows.step / 100
            Share(from, each, unsure)
        }
    }

    private fun List<Int>.percent(i: Int): Int = (getOrNull(i) ?: 0).coerceIn(0, 100)

    /**
     * The seconds of work in a step. The server rounds up, so that a minute is seen in the longest one. What all steps are together
     * says how much of its last percent each really had; where nobody says that, a single percent is a moment.
     */
    private fun workOf(rows: PictureSteps): (Int) -> Long {
        val one = rows.step / 100.0
        val open = rows.work.indices.filter { rows.work.percent(it) in 1..99 }
        val sum = rows.sums?.work ?: return { i -> rows.work.percent(i).let { if (it == 1) minOf(60L, rows.step / 100) else it * rows.step / 100 } }
        val sure = rows.work.indices.sumOf { rows.work.percent(it).let { w -> if (w in 1..99) (w - 1) * one else w * one } }
        val part = if (open.isEmpty()) 1.0 else ((sum - sure) / (open.size * one)).coerceIn(0.0, 1.0)
        return { i -> rows.work.percent(i).let { w -> if (w in 1..99) ((w - 1 + part) * one).toLong().coerceAtLeast(1) else w * rows.step / 100 } }
    }

    /** What goes on from [known] on. */
    private fun after(known: Long, on: GoesOn): List<Stretch> {
        val rests = on.restsFrom?.let { maxOf(known, it) } ?: on.toS
        return listOf(Stretch(known, minOf(rests, on.toS), on.doing), Stretch(rests, on.toS, Doing.REST)).filter { it.to > it.from }
    }

    /**
     * A step says how much of it was what, and not when. What went on before it goes on first in it, and what goes on after it
     * comes last: so a turn that ends within a step ends once, and where it did.
     */
    private fun stretches(shares: List<Share>, goesOn: List<Stretch>): List<Stretch> {
        val out = ArrayList<Stretch>()
        fun add(from: Long, s: Long, doing: Doing) {
            val last = out.lastOrNull()
            if (s <= 0) return
            if (last != null && last.doing == doing) out[out.size - 1] = Stretch(last.from, last.to + s, doing) else out += Stretch(last?.to ?: from, (last?.to ?: from) + s, doing)
        }
        shares.forEachIndexed { i, share ->
            val before = out.lastOrNull()?.doing?.takeIf { it in share.all }
            val then = shares.getOrNull(i + 1)?.all ?: goesOn.take(1).map { it.doing }
            val after = if (share.all.size == 1) null else then.filter { it in share.all }.let { both -> both.firstOrNull { it != before } ?: both.firstOrNull() }
            val twice = before != null && before == after
            before?.let { add(share.from, if (twice) share[it] / 2 else share[it], it) }
            for (d in share.all) if (d != before && d != after) add(share.from, share[d], d)
            after?.let { add(share.from, if (twice) share[it] - share[it] / 2 else share[it], it) }
        }
        for (s in goesOn) add(s.from, s.to - s.from, s.doing)
        return out
    }

    /** A part of the picture while it is made, and how much of it was what. */
    private class Drawn(val from: Long, var to: Long, val doing: Doing) {
        private val each = LongArray(Doing.entries.size)
        operator fun get(d: Doing): Long = each[d.ordinal]
        fun add(d: Doing, s: Long) { each[d.ordinal] += s }
    }

    /**
     * Moments between two turns that nobody would see are put together until they are seen, and drawn before the turn that made them
     * so many: a session that waited every few minutes did not work without a break. The last few that never come to that are only
     * counted. Work is never left out.
     */
    private fun calm(all: List<Stretch>, least: Long): List<Drawn> {
        val out = ArrayList<Drawn>()
        for ((i, s) in all.withIndex()) {
            val last = out.lastOrNull()
            val long = s.to - s.from
            val held = if (last?.doing == Doing.WORK && s.doing != Doing.WORK) last[s.doing] else 0
            val hides = last?.doing == Doing.WORK && s.doing != Doing.WORK && held + long < least && all.getOrNull(i + 1)?.doing == Doing.WORK
            if (last != null && (hides || last.doing == s.doing)) {
                last.to = s.to
                last.add(s.doing, long)
            } else {
                last?.let { it.to -= held; it.add(s.doing, -held) }
                out += Drawn(last?.to ?: s.from, s.to, s.doing).also { it.add(s.doing, held + long) }
            }
        }
        return out
    }

    private fun sum(all: List<Stretch>, from: Long, to: Long): PictureSum {
        fun of(d: Doing) = all.sumOf { if (it.doing == d) maxOf(0, minOf(it.to, to) - maxOf(it.from, from)) else 0 }
        return PictureSum(of(Doing.WORK), of(Doing.WAIT), of(Doing.REST))
    }

    /** [since]: where what is told begins, which may be within a step. */
    private class Helpers(private val rows: PictureSteps, private val known: Long, private val on: GoesOn, private val since: Long) {
        private val lastly = on.helpers.takeIf { it > 0 && on.toS > known } ?: 0
        private val first = rows.from.floorDiv(rows.step)
        private fun all(step: Long): Int = maxOf(
            rows.helpers.getOrNull((step - first).toInt()) ?: 0,
            if ((step + 1) * rows.step > known && step * rows.step < on.toS) lastly else 0,
        )

        /** Of the step in which the last day begins only those that are there after it as well: the others may have ended before. */
        fun ofStep(step: Long): Int = if (step * rows.step < since && since < (step + 1) * rows.step && step > first) minOf(all(step), all(step + 1)) else all(step)

        private fun steps(from: Long, to: Long) = from.floorDiv(rows.step)..(to - 1).floorDiv(rows.step)
        fun most(from: Long, to: Long): Int = steps(from, to).maxOfOrNull { ofStep(it) } ?: 0

        /** Of a stretch, by the steps that are mostly in it. While it waits or rests only those that are wholly: the helpers of the turn before are not its own. */
        fun inside(from: Long, to: Long, doing: Doing): Int {
            val busy = doing == Doing.WORK || doing == Doing.NONE
            val inside = steps(from, to).filter { s ->
                val long = minOf(to, (s + 1) * rows.step) - maxOf(from, s * rows.step)
                long * (if (busy) 2 else 1) >= rows.step
            }
            return if (inside.isEmpty() && busy) most(from, to) else inside.maxOfOrNull { ofStep(it) } ?: 0
        }

        /** At most [most] of them side by side, each as long as the others. */
        fun columns(from: Long, to: Long, most: Int): List<PictureHelpers> {
            val steps = steps(from, to)
            val each = (steps.last - steps.first + most) / most
            return steps.groupBy { it.floorDiv(each) }.mapNotNull { (at, its) ->
                its.maxOf { ofStep(it) }.takeIf { it > 0 }?.let { PictureHelpers(maxOf(from, at * each * rows.step), minOf(to, (at + 1) * each * rows.step), it) }
            }
        }

        /** Of a column: a step belongs to the one it is mostly in. */
        fun ofColumn(from: Long, to: Long): Int = steps(from, to).filter { s ->
            (minOf(to, (s + 1) * rows.step) - maxOf(from, s * rows.step)) * 2 >= minOf(rows.step, to - from)
        }.maxOfOrNull { ofStep(it) } ?: 0
    }

    // ------------------------------------------------------------ more than two days, in columns

    /** How many hours a column has: 0 when no columns are needed, null when it has whole days. As many as there is room for, [most]. */
    private fun hoursOf(from: Long, to: Long, step: Long, most: Int): Int? =
        if (to - from <= TURNS && step <= HOUR) 0 else listOf(1, 2, 3, 6).firstOrNull { it * HOUR >= step && (to - from) / (it * HOUR) < most }

    /** Where columns of [each] hours begin and end, by the reader's own clock. */
    private fun hourEdges(from: Long, to: Long, each: Int, line: Long, zone: (Long) -> TimeFormat): List<Long> {
        val days = day(from, zone)..day(to - 1, zone)
        return edges(from, to, line, days.flatMap { d ->
            val midnight = TimeWords.midnight(d, zone)
            (0 until 24 step each).map { h ->
                val guess = midnight + h * HOUR
                // Six o'clock is six o'clock, on the day the clocks change too.
                guess + zone(midnight * 1000).tzOffsetSec - zone(guess * 1000).tzOffsetSec
            }
        })
    }

    /** The same for days, for weeks from Monday on (day 0 was a Thursday), or for whole numbers of four weeks: no shorter than a [step]. */
    private fun dayEdges(from: Long, to: Long, step: Long, most: Int, line: Long, zone: (Long) -> TimeFormat): List<Long> {
        val (first, last) = day(from, zone) to day(to - 1, zone)
        val each = listOf(1L, 7L).firstOrNull { it * DAY >= step && (last - first) / it < most } ?: (28 * ((last - first) / 28 / most + 1))
        return edges(from, to, line, ((first + 3).floorDiv(each)..(last + 3).floorDiv(each)).map { TimeWords.midnight(it * each - 3, zone) })
    }

    /**
     * The first column begins with the session, and the last one ends now: so all of them are as wide as their time is long. One of these
     * two that would be thinner than a line, [line] seconds, belongs to the one beside it.
     */
    private fun edges(from: Long, to: Long, line: Long, between: List<Long>): List<Long> {
        val all = (listOf(from) + between.filter { it in from + 1 until to }.distinct().sorted() + to).toMutableList()
        fun long(i: Int) = all[i + 1] - all[i]
        if (all.size > 2 && long(0) < line) all.removeAt(1)
        if (all.size > 2 && long(all.size - 2) < line) all.removeAt(all.size - 2)
        return all
    }

    private fun day(atS: Long, zone: (Long) -> TimeFormat) = TimeWords.localDay(atS * 1000, zone(atS * 1000))

    private fun columns(edges: List<Long>, shares: List<Share>, goesOn: List<Stretch>, helpers: Helpers): List<PicturePart> {
        class Column(val from: Long, val to: Long, val each: LongArray = LongArray(Doing.entries.size), var unsure: Long = 0)
        val all = edges.zipWithNext { a, b -> Column(a, b) }
        // Both are in their order.
        var at = 0
        fun lay(from: Long, to: Long, what: (Column, Long, Long) -> Unit) {
            while (at < all.lastIndex && all[at].to <= from) at++
            var i = at
            while (i < all.size && all[i].from < to) { val c = all[i++]; what(c, maxOf(c.from, from), minOf(c.to, to)) }
        }
        // A step that lies in two columns is in each by its part of it, and no second of it is lost.
        for (s in shares) lay(s.from, s.from + s.long) { c, a, b ->
            for (d in Doing.entries) c.each[d.ordinal] += s[d] * (b - s.from) / s.long - s[d] * (a - s.from) / s.long
            c.unsure += s.unsure * (b - a) / s.long
        }
        for (g in goesOn) lay(g.from, g.to) { c, a, b -> c.each[g.doing.ordinal] += b - a }
        return all.map { c ->
            val (work, wait, rest) = c.each.toList()
            val long = (c.to - c.from).toFloat()
            c.each[Doing.NONE.ordinal] = c.to - c.from - work - wait - rest
            PicturePart(
                c.from, c.to, Doing.entries.maxBy { c.each[it.ordinal] },
                PictureSum(work, wait, rest, helpers.ofColumn(c.from, c.to), about = listOf(work, wait).any { it > 0 && c.unsure * 10 > it }),
                work / long, wait / long,
            )
        }
    }

    // ------------------------------------------------------------ the words of time under it

    private val CLOCK_STEPS = listOf(300L, 900L, 1_800L, HOUR, 2 * HOUR, 3 * HOUR, 6 * HOUR)

    /** At round hours, days or months of the reader's own calendar, about five of them. */
    private fun marks(from: Long, to: Long, zone: (Long) -> TimeFormat): List<PictureMark> {
        val span = to - from
        fun fmt(at: Long) = zone(at * 1000)
        if (span <= 36 * HOUR) {
            val step = CLOCK_STEPS.first { span / it <= 5 || it == CLOCK_STEPS.last() }
            // Quarters of an hour, for zones that are not whole hours from Greenwich.
            val look = minOf(step, 900L)
            return generateSequence((from + look - 1).floorDiv(look) * look) { it + look }.takeWhile { it < to }
                .filter { TimeWords.secondOfDay(it * 1000, fmt(it)) % step == 0L }.map { PictureMark(it, TimeWords.hour(it * 1000, fmt(it))) }.toList()
        }
        val days = TimeWords.localDay(from * 1000, fmt(from))..TimeWords.localDay(to * 1000, fmt(to))
        val long = days.last - days.first
        val each = listOf(1L, 2L, 7L, 14L).firstOrNull { long / it <= 7 }
        val midnights = days.map { it to TimeWords.midnight(it, zone) }
        val on = midnights.filter { (_, at) -> at in from until to }
        if (each != null) return on.filter { (day, _) -> (day + 3).mod(each) == 0L }.map { (_, at) ->
            PictureMark(at, if (long <= 7) TimeWords.weekday(at * 1000, fmt(at)) else TimeWords.dayAndMonth(at * 1000, fmt(at)))
        }
        // A session that began on the first of a month did so within it.
        val firsts = midnights.filter { (_, at) -> at < to && TimeWords.dayOfMonth(at * 1000, fmt(at)) == 1 }.map { (day, at) -> day to maxOf(at, from) }
        val nth = firsts.size / 7 + 1
        // In more than a year a month alone is two of them.
        return firsts.filterIndexed { i, _ -> i % nth == 0 }.map { (_, at) -> PictureMark(at, TimeWords.month(at * 1000, fmt(at), nowMs = (to * 1000).takeIf { long > 366 })) }
    }
}
