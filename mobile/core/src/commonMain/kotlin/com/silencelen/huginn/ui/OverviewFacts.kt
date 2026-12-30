package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GraphRate
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.Plan
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionOverview
import com.silencelen.huginn.data.SessionPicture
import com.silencelen.huginn.data.WeekShare

/**
 * What the Overview knows of a run, figure by figure, for whatever look is put on it. **Null is "not known yet"**, never
 * zero: a session the server has not counted has no turns to show, and "0 turns" would be a claim about it.
 *
 * What the session's own row says (is it working, on which model) is known before anything is counted.
 */
data class OverviewFacts(
    /** All that is counted from the conversation; it comes together. */
    val totals: GraphTotals?,
    /** How fast it goes. Null as well while the numbers are old: a pace is only of now. */
    val rate: GraphRate?,
    val standing: MapStanding = MapStanding(),
    val working: Boolean? = null,
    /** The models it used, by their names, and how hard they were told to think. */
    val models: List<String> = emptyList(),
    val efforts: List<String> = emptyList(),
    /** The limits that count for this session, by names that people use; the others are left out. */
    val limits: Plan? = null,
    /** About how much of the plan's week it used. Null: the server does not say, as an older one; "not known" is its `percent`. */
    val week: WeekShare? = null,
    /** When it worked, waited and had helpers, up to the last thing that was written. */
    val picture: SessionPicture? = null,
    /** Its own row says that it works; of a tool that runs for an hour nothing is written meanwhile. */
    val runs: Boolean? = null,
    /** It stands at a question or a permission. */
    val asks: Boolean = false,
    /** It is known that a plan pays for it. Else nobody knows: it may run with an API key, and cost what stands there. */
    val onPlan: Boolean = false,
) {
    /** Nothing has come yet, and it is on its way. */
    val awaited: Boolean get() = totals == null && week == null && standing.counting == null && standing.note == null

    /** The server says what the picture of the day and the figures under it are made of. */
    val hasPicture: Boolean get() = week != null || picture != null

    /**
     * What goes on since the last thing that was written, which no answer says (docs/reference/api.md, "The day as a picture"). While
     * the numbers are old nobody knows it, and the picture ends where they were right. Null without a picture.
     */
    fun goesOn(nowMs: Long): GoesOn? {
        val p = picture ?: return null
        val old = standing.numbersFromMs
        val helpers = totals?.activeAgents ?: 0
        return GoesOn(
            when {
                asks -> Doing.WAIT
                // What it did when the numbers were right its row cannot say: that is of now.
                p.open == "work" -> if (old != null || runs ?: (rate?.activeRecently == true)) Doing.WORK else Doing.NONE
                p.open == "wait" && helpers == 0 -> Doing.WAIT
                else -> Doing.NONE
            },
            // Whoever is asked something is waited for as long as it takes.
            helpers, serverNowMs(old ?: nowMs) / 1000, now = old == null, restsAt = p.restsAt.takeIf { !asks }, works = runs == true,
        )
    }

    /** The numbers are those of now. */
    val current: Boolean get() = totals != null && standing.numbersFromMs == null

    val startedAt: Long? get() = totals?.startedAt
    val lastedMs: Long? get() = totals?.wallMs
    val tokens: Long? get() = totals?.tokens?.all
    val tokensWritten: Long? get() = totals?.tokens?.written
    val turns: Int? get() = totals?.turns
    val yourMessages: Int? get() = totals?.userMessages
    val toolCalls: Int? get() = totals?.toolCalls
    val toolErrors: Int? get() = totals?.errors
    val files: Int? get() = totals?.filesTouched
    val agents: Int? get() = totals?.agentCount
    val agentsNow: Int? get() = totals?.activeAgents?.takeIf { current }
    val compactions: Int? get() = totals?.compactions

    /** Null as well when nothing in the conversation had a price. */
    val cost: OverviewFormat.CostStat? get() = OverviewFormat.costStat(totals?.estCost, totals?.agentEstCostUsd)

    /** A pace is only of a session that works now. */
    val hasPace: Boolean get() = current && rate?.activeRecently == true

    /** This moment by the server's clock, which the limits' ends are told by. */
    fun serverNowMs(nowMs: Long): Long = nowMs + standing.clockAheadMs

    /** "Model: Opus 5.5 · Effort: high, xhigh", or null when neither is known. */
    val modelLine: String? get() = OverviewFormat.modelLine(models, efforts)

    /** What is to be said above the figures, or in their place; empty when they are as they should be. */
    fun words(nowMs: Long, fmt: TimeFormat): List<String> {
        val from = standing.numbersFromMs?.let { TimeWords.stampMs(it, nowMs, fmt) }?.let(::inSentence)
        val share = standing.counting?.percent
        return when {
            standing.counting != null && totals == null -> listOf(
                "Still counting. This is a long conversation.",
                (if (share != null) "$share% of it is read. " else "") + "The numbers come here by themselves.",
            )
            standing.counting != null -> listOf("Numbers from $from. The server is counting this conversation again" + (if (share != null) ": $share% so far." else "."))
            standing.unanswered && standing.unfit && totals != null -> listOf("Numbers from $from. The app could not use what the server has sent since.")
            standing.unanswered && standing.unfit && standing.note == null -> listOf("The app could not use the server's answer. It goes on asking.")
            standing.unanswered && totals != null -> listOf("Numbers from $from. The server has not answered since.")
            standing.unanswered && standing.note == null -> listOf("No answer from the server yet. The numbers come here once it answers.")
            // The session is gone, or this is the moment before the first answer after a while.
            from != null && totals != null -> listOf("Numbers from $from.")
            else -> emptyList()
        }
    }

    companion object {
        /** [TimeWords] begins a line; here its word comes after "from". */
        private fun inSentence(stamp: String): String = if (stamp == "just now") "a moment ago" else stamp.replaceFirst("Yesterday", "yesterday")

        fun of(overview: SessionOverview?, graph: SessionGraph?, standing: MapStanding, session: Session?, plan: Plan?): OverviewFacts {
            // The later of the two; the header and the map are answers to different questions.
            val byHeader = overview != null && (graph == null || overview.generatedAt > graph.generatedAt)
            val totals = if (byHeader) overview?.totals else graph?.totals
            val current = totals != null && standing.numbersFromMs == null
            val rate = (if (byHeader) overview?.rate else graph?.rate)?.takeIf { current }
            val now = session?.model ?: session?.liveModel
            val week = if (byHeader) overview?.week else graph?.week
            val models = totals?.models?.takeIf { it.isNotEmpty() }?.map { ModelLabels.named(it) } ?: listOfNotNull(now)
            return OverviewFacts(
                totals = totals,
                rate = rate,
                standing = standing,
                working = if (rate != null) rate.activeRecently else session?.state?.let { it == "running" },
                models = models.distinct(),
                efforts = totals?.efforts?.takeIf { it.isNotEmpty() } ?: listOfNotNull(session?.effort),
                limits = OverviewFormat.limitsFor(plan, now ?: models.singleOrNull()),
                week = standing.week ?: week,
                picture = if (byHeader) overview?.picture else graph?.picture,
                runs = session?.state?.let { it == "running" },
                asks = session?.state == "attention",
                onPlan = onPlan(session, standing.week ?: week),
            )
        }

        /**
         * Claude Code tells its status line the limits of a plan, and only of a plan, once it had an answer. Where it says nothing of
         * them, a part of the plan's week that the server has seen this session use is as good.
         */
        private fun onPlan(session: Session?, week: WeekShare?): Boolean {
            val limits = session?.limits
            return when {
                limits?.fiveHour != null || limits?.sevenDay != null -> true
                (session?.context?.used ?: 0L) > 0 -> false
                else -> (week?.percent ?: 0.0) > 0
            }
        }
    }
}
