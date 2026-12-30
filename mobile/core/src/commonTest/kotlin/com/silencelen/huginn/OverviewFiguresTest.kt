package com.silencelen.huginn

import com.silencelen.huginn.data.ContextUsage
import com.silencelen.huginn.data.Counting
import com.silencelen.huginn.data.EstCost
import com.silencelen.huginn.data.GraphRate
import com.silencelen.huginn.data.GraphTokens
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.LimitWindow
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.PictureSteps
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionLimits
import com.silencelen.huginn.data.SessionOverview
import com.silencelen.huginn.data.SessionPicture
import com.silencelen.huginn.data.WeekShare
import com.silencelen.huginn.ui.Doing
import com.silencelen.huginn.ui.OverviewFacts
import com.silencelen.huginn.ui.OverviewWords
import com.silencelen.huginn.ui.PictureSum
import com.silencelen.huginn.ui.TimeFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The three figures under the picture and the list behind "More": exact, honest, and "not known" is never nothing. */
class OverviewFiguresTest {
    private val utc = { _: Long -> TimeFormat(0, hour24 = true) }

    /** Tuesday 29 December 2026, 12:00 in Greenwich. */
    private val noon = 1_798_545_600L
    private val now = noon * 1000
    private val picture = SessionPicture(noon - 7_200, "wait", day = PictureSteps(0, 900, listOf(1)), life = PictureSteps(0, 900, listOf(1)))
    private fun facts(t: GraphTotals? = GraphTotals(), week: WeekShare? = WeekShare(14.27, 1), standing: MapStanding = MapStanding(), row: Session? = null, p: SessionPicture? = picture, active: Boolean = false) =
        OverviewFacts.of(null, t?.let { SessionGraph(sessionId = "c", generatedAt = noon, totals = it, rate = GraphRate(activeRecently = active), week = week, picture = p) }, if (t == null) standing.copy(week = week) else standing, row, null)
    private fun week(w: WeekShare?) = OverviewWords.week(facts(week = w), now, utc).said
    private fun cost(e: EstCost?) = OverviewWords.cost(facts(GraphTotals(estCost = e))).said

    @Test
    fun `the part of the week`() {
        assertEquals("About 14% of the week", week(WeekShare(14.27, 1)))
        assertEquals("About 15% of one week, on 2 accounts", week(WeekShare(15.0, 2)))
        assertEquals("About 130% of one week, on 3 accounts", week(WeekShare(130.2, 3)))
        assertEquals("Under 1% of the week", week(WeekShare(0.4, 1)))
        assertEquals("Under 1% of the week", week(WeekShare(0.0, 1)))
        assertEquals("About 1% of the week", week(WeekShare(1.0, 1)))
        assertEquals("Not known yet. The server has to watch the limit for a while first.", week(WeekShare()))
        assertEquals("Not known yet. The server has to watch the limit for a while first.", week(WeekShare(Double.NaN, 1)))
        assertEquals("About 14% of the week, since Friday", week(WeekShare(14.0, 1, noon - 4 * 86_400)))
        assertEquals("About 14% of the week, since 09:30", week(WeekShare(14.0, 1, noon - 9_000)))
        assertEquals("About 14% of the week, since 22 Dec", week(WeekShare(14.0, 1, noon - 7 * 86_400)), "Tuesday would be today")
        assertEquals("About 14% of the week, since Friday. This account is used elsewhere too", week(WeekShare(14.0, 1, noon - 4 * 86_400, elsewhere = true)))
        assertEquals("About 14% of one week, on 2 accounts. One of them is used elsewhere too", week(WeekShare(14.0, 2, elsewhere = true)))
    }

    @Test
    fun `what it cost at API prices, and that the plan covers it`() {
        fun covered(what: String) = "$what at API prices, covered by your plan"
        assertEquals(covered("About $11.90"), cost(EstCost(11.9)))
        assertEquals(covered("About $457"), cost(EstCost(457.4)))
        assertEquals(covered("About $11,900"), cost(EstCost(11_937.18)))
        assertEquals(covered("About $100"), cost(EstCost(99.999)))
        assertEquals(covered("Under $0.01"), cost(EstCost(0.0004)))
        assertEquals(covered("At least $4.00"), cost(EstCost(4.0, unpricedTokens = 900)))
        assertEquals("Not known yet. Its model has no API price here.", cost(EstCost(0.0, unpricedTokens = 900)))
        assertEquals("Not known yet. Nothing with a price so far.", cost(null))
        assertEquals(covered("$0"), cost(EstCost()))
    }

    /** With an API key it is just what is paid. */
    @Test
    fun `that a plan covers it is said only where it is known`() {
        val plan = SessionLimits(fiveHour = LimitWindow(12.0))
        fun said(row: Session?, week: WeekShare?) = facts(GraphTotals(estCost = EstCost(11.9)), week = week, row = row).let { f -> OverviewWords.cost(f).words to OverviewWords.more(f, now, utc(now)).map { it.first }.single { it.startsWith("Cost") } }
        val covered = "at API prices, covered by your plan" to "Cost at API prices, covered by your plan"
        val priced = "at API prices" to "Cost at API prices"
        val row = Session("alex", state = "idle")
        assertEquals(covered, said(row.copy(limits = plan), WeekShare()), "its own Claude Code tells the limits of a plan")
        assertEquals(covered, said(row.copy(limits = SessionLimits(sevenDay = LimitWindow(3.0))), null))
        assertEquals(covered, said(row, WeekShare(3.0, 1)), "it used some of a plan's week")
        assertEquals(priced, said(row, WeekShare()), "nobody knows")
        assertEquals(priced, said(row, WeekShare(0.0, 1)), "nothing of the week is no sign of a plan")
        assertEquals(priced, said(null, null), "a server of before")
        assertEquals(priced, said(row.copy(context = ContextUsage(used = 40_000)), WeekShare(3.0, 1)), "it had an answer, and no limits of a plan came with it")
        assertEquals(priced, said(row.copy(limits = SessionLimits(spend = LimitWindow(3.0))), WeekShare()), "a limit of money is no plan")
    }

    @Test
    fun `at least is never more than it was`() {
        fun cost(usd: Double) = OverviewWords.cost(facts(GraphTotals(estCost = EstCost(usd, unpricedTokens = 900)))).let { "${it.about} ${it.value}" }
        for ((usd, words) in mapOf(0.29 to "At least $0.29", 457.6 to "At least $457", 11_979.0 to "At least $11,900", 99.999 to "At least $99.99", 0.0149 to "At least $0.01", 0.0049 to "At least $0.004", 0.00031 to "At least $0.0003", 1e-9 to "At least $0")) assertEquals(words, cost(usd))
    }

    @Test
    fun `together it is never more than a day, or than there was when that was longer`() {
        // As much as is read in the words.
        fun told(said: String) = Regex("""(?:(\d+) days?)? ?(?:(\d+) h)? ?(?:(\d+) min)?[,.]""").findAll(said).sumOf { m -> listOf(1_440, 60, 1).withIndex().sumOf { (i, by) -> (m.groupValues[i + 1].toIntOrNull() ?: 0) * by } }
        for (total in listOf(59, 60, 61, 119, 1_439, 1_441, 2_849, 2_880, 5_000, 14_399, 14_430, 23_040, 345_600)) for (part in 0..200) {
            val work = total * 60L * part / 200
            val said = OverviewWords.sentence(PictureSum(work, total * 60L - work))
            assertTrue(told(said) <= (if (total >= 1_435) maxOf(1_440, total) else total + 5) && told(said) >= total - maxOf(10, total / 8), "$total min: $said is ${told(said)}")
        }
        assertEquals("Worked 1 min, waited for you 23 h 55 min.", OverviewWords.sentence(PictureSum(60, 86_340)))
        assertEquals("Worked under a minute, waited for you about 2 h.", OverviewWords.sentence(PictureSum(20, 7_200, about = true)))
    }

    @Test
    fun `the first line is of the same as the picture`() {
        val rest = picture.copy(restsAt = noon - 3_600)
        fun f(p: SessionPicture?, state: String?, helpers: Int = 0, s: MapStanding = MapStanding(), t: GraphTotals? = GraphTotals(activeAgents = helpers)) = facts(t, standing = s, row = state?.let { Session("alex", state = it) }, p = p)
        val old = MapStanding(unanswered = true, numbersFromMs = now - 600_000)
        fun both(f: OverviewFacts) = OverviewWords.now(f, now, utc) to f.goesOn(now)!!.let { it.doing to it.rests }
        assertEquals("At rest since 11:00" to (Doing.WAIT to true), both(f(rest, "idle")))
        assertEquals("At rest since 11:00" to (Doing.WAIT to true), both(f(rest, "idle", s = old)))
        assertEquals("Working now" to (Doing.WAIT to false), both(f(rest, "running")), "it works again, and nothing of that is written yet: no \"then at rest\" under it")
        assertEquals("1 helper was working" to (Doing.NONE to false), both(f(rest, "idle", 1, old)), "when the numbers were right")
        assertEquals("2 helpers were working" to (Doing.NONE to false), both(f(rest, null, 2, old)))
        assertEquals("Waiting for you" to (Doing.WAIT to false), both(f(picture, "idle", s = old)), "how long is not known")
        assertEquals("Not working now" to (Doing.WORK to false), both(f(picture.copy(open = "work"), "idle", s = old)), "then it did")
        assertEquals("Waiting for your answer" to (Doing.WAIT to false), both(f(rest, "attention", 2)))
        for (state in listOf("idle", null)) assertEquals("Not known yet", OverviewWords.now(f(null, state, t = null), now, utc), "before the first answer")
        assertEquals("Not working now", OverviewWords.now(f(null, "idle"), now, utc), "counted, and nothing in it has a time")
    }

    @Test
    fun `how many helpers`() {
        for ((n, words) in mapOf(0 to "No helpers", 1 to "1 helper", 417 to "417 helpers", 3_000 to "3,000 helpers")) assertEquals(words, OverviewWords.helped(facts(GraphTotals(agentCount = n))).said)
    }

    @Test
    fun `while it is counted the week is there, and the rest says that it comes`() {
        val f = facts(t = null, standing = MapStanding(counting = Counting(14, 100)))
        assertTrue(f.hasPicture)
        assertNull(f.goesOn(now))
        assertEquals(listOf("About 14% of the week", "Still counting", "Still counting"), OverviewWords.figures(f, now, utc).map { it.said })
        assertEquals(listOf("Not known yet", "Not known yet"), OverviewWords.figures(facts(t = null, standing = MapStanding(unanswered = true)), now, utc).drop(1).map { it.value })
    }

    @Test
    fun `a server that says neither has no picture`() {
        assertFalse(facts(week = null, p = null).hasPicture)
        assertTrue(facts(week = WeekShare(), p = null).hasPicture)
        assertNull(facts(p = null).goesOn(now))
        assertEquals(7.0, OverviewFacts.of(SessionOverview(sessionId = "c", generatedAt = noon + 1, week = WeekShare(7.0, 1)), facts().let { SessionGraph(sessionId = "c", generatedAt = noon, week = WeekShare(6.0, 1)) }, MapStanding(), null, null).week?.percent)
    }

    @Test
    fun `what goes on since the last word`() {
        fun on(open: String, state: String?, helpers: Int = 0, active: Boolean = false, s: MapStanding = MapStanding()) = facts(GraphTotals(activeAgents = helpers), standing = s, row = state?.let { Session("alex", state = it) }, p = picture.copy(open = open), active = active)
        fun doing(f: OverviewFacts) = f.goesOn(now)?.doing
        assertEquals(Doing.WAIT, doing(on("wait", "idle")))
        assertEquals(Doing.WORK, doing(on("work", "running")), "a tool that runs for an hour writes nothing")
        assertEquals(Doing.WORK, doing(on("work", null, active = true)))
        assertEquals(Doing.NONE, doing(on("work", "idle")), "a turn that was broken off is neither")
        assertEquals(Doing.NONE, doing(on("wait", "idle", helpers = 2)), "nobody is waited for while a helper is out")
        assertEquals(Doing.WAIT, doing(on("work", "attention")), "it asks for a permission")
        assertEquals(Doing.NONE, doing(on("sleep", "idle")), "what a newer server may say one day")
        val old = on("wait", "idle", s = MapStanding(unanswered = true, numbersFromMs = now - 3 * 3_600_000)).goesOn(now)!!
        assertEquals(noon - 3 * 3_600, old.toS, "nobody knows what was after that")
        assertFalse(old.now)
        assertEquals(noon, on("wait", "idle", s = MapStanding(clockAheadMs = -3_600_000)).goesOn(now + 3_600_000)?.toS, "the server's clock, when the phone's is wrong")
        fun line(f: OverviewFacts) = OverviewWords.now(f, now)
        assertEquals("Waiting for you, 2 h", line(on("wait", "idle")))
        assertEquals("Working now, with 3 helpers", line(on("work", "running", helpers = 3)))
        assertEquals("1 helper is working", line(on("wait", "idle", helpers = 1)))
        assertEquals("Waiting for your answer", line(on("work", "attention")))
        fun rests(state: String, at: Long) = OverviewWords.now(facts(GraphTotals(), row = Session("alex", state = state), p = picture.copy(restsAt = at)), now, utc)
        assertEquals("At rest since 09:00", rests("idle", noon - 3 * 3_600))
        assertEquals("At rest since Fri", rests("idle", noon - 4 * 86_400))
        assertEquals("Waiting for you, 2 h", rests("idle", noon + 60), "not yet")
        assertEquals("Waiting for your answer", rests("attention", noon - 3 * 3_600), "whoever is asked is waited for")
        assertEquals("Not working now", line(on("work", "idle")))
        assertEquals("Working now", line(facts(t = null, standing = MapStanding(counting = Counting()), row = Session("alex", state = "running"))))
        assertEquals("Not known yet", line(facts(t = null, standing = MapStanding(counting = Counting()))))
    }

    @Test
    fun `behind More nothing is missing, and helpers are not counted into what they are not in`() {
        val t = GraphTotals(
            wallMs = 4 * 86_400_000L, startedAt = noon - 5 * 86_400, turns = 66, userMessages = 12, toolCalls = 1_234, errors = 1, agentCount = 24, activeAgents = 2, compactions = 3, droppedTokens = 11_740_000_000, filesTouched = 1,
            tokens = GraphTokens(0, 100_000, 900_000, 100_000), agentTokens = GraphTokens(output = 1_700_000), estCost = EstCost(457.0, unpricedTokens = 1_200_000), agentEstCostUsd = 112.02, models = listOf("claude-opus-5-6"), efforts = listOf("high", "xhigh"),
        )
        val all = OverviewWords.more(facts(t), now, utc(now))
        assertEquals(
            listOf(
                "Began" to "Thu 12:00", "From its first word to its last" to "4 days", "Turns" to "66", "Your messages" to "12", "Tools used" to "1,234 times, 1 failed", "Files changed" to "1",
                "Helpers" to "24, 2 at work now", "Part of the week" to "About 14% of the week", "Cost at API prices, covered by your plan" to "~$457.00, ~$112.02 of it by helpers", "Without a price" to "1.2M tokens",
                "All text, read and written" to "1.1M tokens, and 1.7M tokens by helpers", "Written" to "200.0k tokens", "Read again from the cache" to "82% of all text",
                "Conversation shortened" to "3 times, 11.74B tokens left out", "Model" to "Opus 5.6", "Effort" to "high, xhigh",
            ),
            all,
        )
        assertEquals(listOf("Model" to "Opus 5.6"), OverviewWords.more(facts(t = null, standing = MapStanding(counting = Counting()), row = Session("alex", model = "Opus 5.6")), now, utc(now)))
    }
}
