package com.silencelen.huginn.ui

import com.silencelen.huginn.data.localTimeFormat
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * One of the three figures under the picture: [about] ("About"), [value] ("14%") and [words] ("of the week") are one sentence.
 * [known]: false when [value] says that there is none, and [words] why.
 */
data class OverviewFigure(val about: String?, val value: String, val words: String, val known: Boolean = true) {
    val said: String get() = listOfNotNull(about, value + if (known || words.isEmpty()) "" else ".", words.takeIf { it.isNotEmpty() }).joinToString(" ")
}

/** What the Overview says of a session, in words of every day. The picture's own sentences, the three figures, and the list under "More". */
object OverviewWords {
    const val DAY: String = "The last 24 hours"

    /** Over the three figures: the picture above them is of a day, and they are not. */
    const val WHOLE: String = "The whole session"
    const val MORE_HINT: String = "Messages, files, helpers, model, pace and every step"
    private const val COUNTING = "Still counting"
    private const val UNKNOWN = "Not known yet"

    private const val LONGEST = "Worked 10 h 45 min, waited for you 10 h 45 min, up to 1,000 helpers at once, then at rest since 10:45 pm."
    private const val LONGEST_ABOUT = "Worked about 10 h 45 min, waited for you about 10 h 45 min, up to 1,000 helpers at once, then at rest since 10:45 pm."

    /**
     * As long as what stands under [p] gets, whatever is under the finger: the room for it is kept free, so that nothing below moves
     * when it changes. A line that is a little shorter can still be broken into more, so it is the longest few.
     */
    fun longest(p: TimePicture?, zone: (Long) -> TimeFormat = ::localTimeFormat): List<String> =
        listOf(if (p?.sum?.about == true) LONGEST_ABOUT else LONGEST) + p?.parts.orEmpty().map { part(it, p!!, zone) }.sortedByDescending { it.length }.take(3)

    /** Why the week is not known. It is also as long as what stands under that figure gets, but for rare cases. */
    const val WEEK_WHY: String = "The server has to watch the limit for a while first."

    private fun helpers(n: Int) = if (n == 1) "1 helper" else "${grouped(n.toLong())} helpers"
    /** 3,000 */
    fun grouped(n: Long): String = n.toString().reversed().chunked(3).joinToString(",").reversed()
    private fun tokens(n: Long) = PlanFormat.compactTokens(n)
    private fun String.first() = replaceFirstChar { it.uppercase() }

    /** "45 min", "6 h", "16 h 40 min", "31 h", "4 days 6 h". */
    fun long(s: Long): String = inWords(told(s))

    /**
     * The minutes that are told of [s]: one by one for an hour, in fives for a day, then by the hour, and by the day after ten.
     * [down]: never more than it was.
     */
    private fun told(s: Long, down: Boolean = false): Long {
        val min = if (down) s / 60 else (s / 60.0).roundToLong()
        val by = when { min < 60 -> 1L; min < 1_440 -> 5L; min < 14_400 -> 60L; else -> 1_440L }
        return if (down || by == 1_440L) min / by * by else (min.toDouble() / by).roundToLong() * by
    }

    private fun inWords(min: Long): String = when {
        min < 1 -> "under a minute"
        min < 60 -> "$min min"
        min < 1_440 -> "${min / 60} h" + if (min % 60 > 0) " ${min % 60} min" else ""
        min < 2_880 -> "${min / 60} h"
        else -> (min / 60).let { h -> "${h / 24} days" + if (h % 24 > 0) " ${h % 24} h" else "" }
    }

    /** "Worked 6 h, waited for you 2 h, up to 4 helpers at once." Rest is told only where there was nothing else. */
    fun sentence(sum: PictureSum): String = (busy(sum) ?: if (sum.restS > 0) "at rest ${long(sum.restS)}" else "nothing went on").first() + "."

    private fun busy(sum: PictureSum): String? {
        var (work, wait) = told(sum.workS) to told(sum.waitS)
        // Everybody knows how long a day is: "worked 1 min, waited for you 24 h" is none. The longer one can do without its last minutes.
        val both = ((sum.workS + sum.waitS) / 60.0).roundToLong()
        if (work + wait > maxOf(both, 1_440)) if (sum.workS > sum.waitS) work = told((both - wait) * 60, down = true) else wait = told((both - work) * 60, down = true)
        fun about(min: Long) = (if (sum.about && min > 0) "about " else "") + inWords(min)
        return listOfNotNull(
            if (sum.workS > 0) "worked ${about(work)}" else null,
            // A moment is told only when there was nothing else.
            if (sum.waitS >= if (maxOf(sum.workS, sum.restS) >= 60) 60 else 1) "waited for you ${about(wait)}" else null,
            sum.helpers.takeIf { it > 0 }?.let { if (it == 1) "1 helper" else "up to ${helpers(it)} at once" },
        ).joinToString(", ").ifEmpty { null }
    }

    /** The sentence under the picture. [restsAt]: since when it is at rest, null while it is not. */
    fun sentence(p: TimePicture, restsAt: Long?, zone: (Long) -> TimeFormat = ::localTimeFormat): String {
        if (restsAt == null || restsAt >= p.to) return sentence(p.sum)
        val since = "at rest since ${since(restsAt, p.to, zone)}"
        return (busy(p.sum)?.let { "$it, then $since" } ?: since).first() + "."
    }

    /** "14:10", or a day when that was longer ago than anybody means by a time alone. */
    private fun since(atS: Long, nowS: Long, zone: (Long) -> TimeFormat): String =
        if (nowS - atS < 20 * 3_600) TimeWords.time(atS * 1000, zone(atS * 1000)) else dayWord(atS, nowS, zone, today = "today")

    /** When a part of the picture was, and what: "Yesterday 10:15 pm to 2:40 am. Worked 4 h 25 min, up to 4 helpers at once." */
    fun part(part: PicturePart, p: TimePicture, zone: (Long) -> TimeFormat = ::localTimeFormat): String = "${whenever(part, p, zone)}. ${sentence(part.sum)}"

    private fun whenever(part: PicturePart, p: TimePicture, zone: (Long) -> TimeFormat): String {
        fun fmt(at: Long) = zone(at * 1000)
        if (p.byDays) {
            fun date(at: Long) = date(at, p.to, zone)
            fun day(at: Long) = TimeWords.localDay(at * 1000, fmt(at))
            return if (day(part.from) == day(part.to - 1)) "${TimeWords.weekday(part.from * 1000, fmt(part.from))} ${date(part.from)}" else "${date(part.from)} to ${date(part.to - 1)}"
        }
        // The steps do not tell single minutes.
        fun round(at: Long) = (at + 150).floorDiv(300L) * 300
        val (from, to) = round(part.from) to round(part.to)
        fun time(at: Long) = TimeWords.time(at * 1000, fmt(at))
        val day = dayWord(from, p.to, zone, today = "").let { if (it.isEmpty()) "" else "${it.first()} " }
        return when {
            part.to >= p.to && p.now -> "$day${time(from)} until now"
            to <= from -> "About $day${time(from)}"
            // From one evening to the next morning there is no doubt which day it ends on.
            to - from < 86_400 -> "$day${time(from)} to ${time(to)}"
            else -> "$day${time(from)} to ${dayWord(to, p.to, zone, today = "today")} ${time(to)}"
        }
    }

    /** "yesterday", "Tue", "22 Dec", or [today]. */
    private fun dayWord(atS: Long, nowS: Long, zone: (Long) -> TimeFormat, today: String): String {
        val fmt = zone(atS * 1000)
        return when (TimeWords.localDay(nowS * 1000, zone(nowS * 1000)) - TimeWords.localDay(atS * 1000, fmt)) {
            0L -> today
            1L -> "yesterday"
            in 2L..6L -> TimeWords.weekday(atS * 1000, fmt)
            else -> date(atS, nowS, zone)
        }
    }

    /** "22 Dec", and with its year when that is another one than now. */
    private fun date(atS: Long, nowS: Long, zone: (Long) -> TimeFormat): String {
        val (at, now) = zone(atS * 1000) to zone(nowS * 1000)
        return TimeWords.dayAndMonth(atS * 1000, at) + TimeWords.year(atS * 1000, at).let { if (it == TimeWords.year(nowS * 1000, now)) "" else " $it" }
    }

    /** The heading over all of a session's time: "Since it began, 22 Dec". */
    fun sinceItBegan(p: TimePicture, startedAtS: Long?, zone: (Long) -> TimeFormat = ::localTimeFormat): String {
        val at = startedAtS?.takeIf { it > 0 } ?: p.from
        val day = dayWord(at, p.to, zone, today = "").ifEmpty { TimeWords.time(at * 1000, zone(at * 1000)) }
        return "Since it began, $day"
    }

    // ------------------------------------------------------------ this moment

    /**
     * What it does now, in one line. Whether it waits, rests or has helpers out is told by what the end of the picture is drawn from
     * ([OverviewFacts.goesOn]) and by nothing else; only the session's own row knows more, and sooner: that it works, or asks something.
     */
    fun now(f: OverviewFacts, nowMs: Long, zone: (Long) -> TimeFormat = ::localTimeFormat): String {
        val on = f.goesOn(nowMs)
        val out = on?.helpers ?: 0
        return when {
            f.asks -> "Waiting for your answer"
            f.runs ?: (on?.now == true && on.doing == Doing.WORK) -> "Working now" + if (on?.now == true && out > 0) ", with ${helpers(out)}" else ""
            // Before the first answer the row's "idle" may be waiting, rest, or helpers at work.
            on == null -> if (f.runs == false && f.current) "Not working now" else UNKNOWN
            out > 0 -> helpers(out) + (if (!on.now) (if (out == 1) " was" else " were") else if (out == 1) " is" else " are") + " working"
            on.rests -> "At rest since ${since(on.restsAt ?: 0, on.toS, zone)}"
            on.doing == Doing.WAIT -> "Waiting for you" + (on.toS - (f.picture?.until ?: on.toS)).let { if (on.now && it >= 60) ", ${long(it)}" else "" }
            on.now || f.runs == false -> "Not working now"
            else -> UNKNOWN
        }
    }

    // ------------------------------------------------------------ the three figures

    private fun nothing(f: OverviewFacts, why: String): OverviewFigure =
        if (f.totals == null && f.standing.counting != null) OverviewFigure(null, COUNTING, "", known = false) else OverviewFigure(null, UNKNOWN, why, known = false)

    /** How much of the week it used, what it cost at API prices, how many helpers it used: in this order. */
    fun figures(f: OverviewFacts, nowMs: Long, zone: (Long) -> TimeFormat = ::localTimeFormat): List<OverviewFigure> = listOf(week(f, nowMs, zone), cost(f), helped(f))

    fun week(f: OverviewFacts, nowMs: Long, zone: (Long) -> TimeFormat = ::localTimeFormat): OverviewFigure {
        val percent = f.week?.percent?.takeIf { it.isFinite() && it >= 0 }
            ?: return OverviewFigure(null, UNKNOWN, WEEK_WHY, known = false)
        // Others work on the account, and some of what they did may be in it.
        val others = if (!f.week.elsewhere || percent < 1) "" else if (f.week.accounts > 1) ". One of them is used elsewhere too" else ". This account is used elsewhere too"
        val of = if (f.week.accounts > 1) "of one week, on ${f.week.accounts} accounts" else "of the week"
        val since = f.week.since?.takeIf { it > 0 }?.let { at ->
            val now = f.serverNowMs(nowMs) / 1000
            when (TimeWords.localDay(now * 1000, zone(now * 1000)) - TimeWords.localDay(at * 1000, zone(at * 1000))) {
                0L -> ", since ${TimeWords.time(at * 1000, zone(at * 1000))}"
                in 1L..6L -> ", since ${TimeWords.weekday(at * 1000, zone(at * 1000), whole = true)}"
                else -> ", since ${TimeWords.dayAndMonth(at * 1000, zone(at * 1000))}"
            }
        }.orEmpty()
        return if (percent < 1) OverviewFigure("Under", "1%", of + since) else OverviewFigure("About", "${percent.roundToLong()}%", of + since + others)
    }

    /** A price, and that nobody pays it: only where that is known. With an API key it is what is paid. */
    fun cost(f: OverviewFacts): OverviewFigure {
        val cost = f.totals?.estCost ?: return nothing(f, "Nothing with a price so far.")
        val prices = "at API prices" + if (f.onPlan) ", covered by your plan" else ""
        return when {
            cost.usd > 0 && cost.usd.isFinite() && cost.unpricedTokens > 0 -> OverviewFigure("At least", atLeast(cost.usd), prices)
            cost.usd > 0 && cost.usd.isFinite() -> if (cost.usd < 0.01) OverviewFigure("Under", "$0.01", prices) else OverviewFigure("About", dollars(cost.usd), prices)
            cost.unpricedTokens > 0 -> OverviewFigure(null, UNKNOWN, "Its model has no API price here.", known = false)
            else -> OverviewFigure(null, "$0", prices)
        }
    }

    /** Three figures that count: $11.90, $457, $11,900. */
    private fun dollars(usd: Double, round: (Double) -> Double = { it.roundToLong().toDouble() }): String {
        val cents = round(usd * 100) / 100
        if (cents < 100) return OverviewFormat.usd(cents)
        val step = 10.0.pow(maxOf(0, floor(log10(usd)).toInt() - 2))
        return "$" + grouped((round(usd / step) * step).roundToLong())
    }

    /** [dollars], and never more than it was: $457 of 457.60, and the first figure that counts of less than a cent, $0.004. */
    private fun atLeast(usd: Double): String {
        // 0.29 * 100 is a little less than 29.
        fun down(v: Double) = floor(v + 1e-6)
        if (usd >= 0.01) return dollars(usd, ::down)
        val places = (3..6).firstOrNull { down(usd * 10.0.pow(it)) >= 1 } ?: return "$0"
        return "$0." + down(usd * 10.0.pow(places)).toLong().toString().padStart(places, '0')
    }

    fun helped(f: OverviewFacts): OverviewFigure {
        val n = f.agents ?: return nothing(f, "")
        return OverviewFigure(null, if (n == 0) "No" else grouped(n.toLong()), if (n == 1) "helper" else "helpers")
    }

    // ------------------------------------------------------------ the rest

    /** All that is counted, each with what it is. The three figures are in it once more, as exactly as they are known. */
    fun more(f: OverviewFacts, nowMs: Long, fmt: TimeFormat): List<Pair<String, String>> {
        val t = f.totals ?: return listOfNotNull(f.models.takeIf { it.isNotEmpty() }?.let { "Model" to it.joinToString(", ") }, f.efforts.takeIf { it.isNotEmpty() }?.let { "Effort" to it.joinToString(", ") })
        fun n(n: Int) = grouped(n.toLong())
        fun times(n: Int) = if (n == 1) "once" else "${n(n)} times"
        fun byHelpers(n: Long) = if (n > 0) ", and ${tokens(n)} by helpers" else ""
        return buildList {
            t.startedAt?.let { TimeWords.stampMs(it * 1000, f.serverNowMs(nowMs), fmt) }?.takeIf { it.isNotEmpty() }?.let { add("Began" to it.first()) }
            add("From its first word to its last" to long(t.wallMs / 1000))
            add("Turns" to n(t.turns))
            add("Your messages" to n(t.userMessages))
            add("Tools used" to times(t.toolCalls) + if (t.errors > 0) ", ${n(t.errors)} failed" else "")
            if (t.filesTouched > 0) add("Files changed" to n(t.filesTouched))
            if (t.agentCount > 0) add("Helpers" to n(t.agentCount) + (f.agentsNow?.takeIf { it > 0 }?.let { ", ${n(it)} at work now" } ?: ""))
            if (f.week?.percent != null) add("Part of the week" to week(f, nowMs, { fmt }).let { it.said + if (it.words.endsWith("elsewhere too")) ", so it may be less" else "" })
            f.cost?.let { cost ->
                add("Cost at API prices" + (if (f.onPlan) ", covered by your plan" else "") to cost.value + (t.agentEstCostUsd?.takeIf { it.isFinite() && it > 0 }?.let { ", ~${OverviewFormat.usd(it)} of it by helpers" } ?: ""))
                t.estCost?.unpricedTokens?.takeIf { it > 0 }?.let { add("Without a price" to tokens(it)) }
            }
            add("All text, read and written" to tokens(t.tokens.all) + byHelpers(t.agentTokens.all))
            add("Written" to tokens(t.tokens.written))
            add("Read again from the cache" to "${OverviewFormat.cacheShare(t.tokens.cacheRead, t.tokens.all)} of all text")
            if (t.compactions > 0) add("Conversation shortened" to times(t.compactions) + ", ${tokens(t.droppedTokens)} left out")
            if (f.models.isNotEmpty()) add((if (f.models.size == 1) "Model" else "Models") to f.models.joinToString(", "))
            if (f.efforts.isNotEmpty()) add("Effort" to f.efforts.joinToString(", "))
        }
    }
}
