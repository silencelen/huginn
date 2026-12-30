package com.silencelen.huginn

import com.silencelen.huginn.data.EstCost
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.MapShelf
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.PictureSteps
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMap
import com.silencelen.huginn.data.SessionPicture
import com.silencelen.huginn.data.WeekShare
import com.silencelen.huginn.ui.Doing
import com.silencelen.huginn.ui.GoesOn
import com.silencelen.huginn.ui.OverviewFacts
import com.silencelen.huginn.ui.OverviewPicture
import com.silencelen.huginn.ui.OverviewWords
import com.silencelen.huginn.ui.PictureSum
import com.silencelen.huginn.ui.TimeFormat
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** What the Overview says against what the picture above it says, and against what the server said. */
class OverviewTruthTest {
    private val utc = { _: Long -> TimeFormat(0, hour24 = true) }

    /** Tuesday 29 December 2026, 12:00 in Greenwich. */
    private val noon = 1_798_545_600L
    private val hour = 3_600L
    private val day = 24 * hour

    private fun facts(state: String?, p: SessionPicture?, helpers: Int = 0, standing: MapStanding = MapStanding(), t: GraphTotals? = GraphTotals(startedAt = noon - 9 * day, activeAgents = helpers)) =
        OverviewFacts.of(null, t?.let { SessionGraph(sessionId = "c", generatedAt = noon, totals = it, week = WeekShare(14.0, 1), picture = p) }, standing, state?.let { Session("alex", state = it) }, null)
    private fun rested() = SessionPicture(noon - 4 * day, "wait", day = PictureSteps(noon - 5 * day, 900, List(96) { 100 }), life = PictureSteps(noon - 9 * day, 3_600, List(120) { 100 }), restsAt = noon - 4 * day + 4 * hour)

    /** Whoever opens the app after a while, or loses the connection, has numbers with their time (MapStanding.numbersFromMs) until the next answer. */
    @Test
    fun `at rest for days it is not said to wait while the numbers are a few minutes old`() {
        val old = MapStanding(numbersFromMs = (noon - 300) * 1000)
        val now = facts("idle", rested())
        val held = facts("idle", rested(), standing = old)
        assertEquals("At rest since Fri", OverviewWords.now(now, noon * 1000, utc))
        val on = assertNotNull(held.goesOn(noon * 1000))
        val drawn = assertNotNull(OverviewPicture.of(rested(), on, held.startedAt, false, 376, utc))
        assertEquals("At rest since Fri.", OverviewWords.sentence(drawn, on.takeIf { it.rests }?.restsAt, utc))
        assertFalse("Waiting" in OverviewWords.now(held, noon * 1000, utc), "the first line says \"${OverviewWords.now(held, noon * 1000, utc)}\" over a picture that is at rest")
    }

    @Test
    fun `while its helpers work nobody is waited for, with numbers that are a few minutes old as well`() {
        val p = SessionPicture(noon - 360, "wait", day = PictureSteps(noon - day, 900, List(96) { 100 }), life = PictureSteps(noon - 9 * day, 3_600, List(216) { 100 }))
        assertEquals("2 helpers are working", OverviewWords.now(facts("idle", p, helpers = 2), noon * 1000, utc))
        assertFalse("Waiting" in OverviewWords.now(facts("idle", p, helpers = 2, standing = MapStanding(numbersFromMs = (noon - 300) * 1000)), noon * 1000, utc))
    }

    @Test
    fun `before the first answer nobody knows whether it waits or rests`() {
        assertFalse("Waiting" in OverviewWords.now(facts("idle", null, t = null), noon * 1000, utc))
    }

    @Test
    fun `the hours told of a day are never more than a day`() {
        val minutes = Regex("""(?:(\d+) h)? ?(?:(\d+) min)?[,.]""")
        val over = (0..1_440).mapNotNull { m ->
            val said = OverviewWords.sentence(PictureSum(m * 60L, (1_440 - m) * 60L))
            val told = minutes.findAll(said).sumOf { (it.groupValues[1].toIntOrNull() ?: 0) * 60 + (it.groupValues[2].toIntOrNull() ?: 0) }
            said.takeIf { told > 1_440 }
        }
        assertEquals(emptyList(), over.take(5), "${over.size} of 1441")
    }

    @Test
    fun `what has no price is not said to be under a cent`() {
        fun cost(usd: Double, unpriced: Long) = OverviewWords.cost(facts("idle", rested(), t = GraphTotals(estCost = EstCost(usd, unpricedTokens = unpriced)))).said
        assertTrue(cost(0.02, 90_000_000).startsWith("At least "), cost(0.02, 90_000_000))
        assertFalse(cost(0.004, 90_000_000).startsWith("Under"), cost(0.004, 90_000_000))
    }

    /** Sixteen days, and in each hour 23 minutes of work: somebody answers it every half hour. */
    @Test
    fun `what is told of all of its time is what is drawn of it`() {
        val from = noon - 16 * day
        val rows = PictureSteps(from, hour, List(384) { 38 }, List(384) { 62 })
        val p = SessionPicture(noon, "wait", day = PictureSteps(noon - day, 900, List(97) { 38 }, List(97) { 62 }), life = rows)
        val drawn = assertNotNull(OverviewPicture.of(p, GoesOn(Doing.WAIT, 0, noon), from, true, 376, utc))
        val waits = drawn.parts.filter { it.doing == Doing.WAIT }.sumOf { it.to - it.from }
        assertTrue(waits * 2 > drawn.sum.waitS, "\"${OverviewWords.sentence(drawn, null, utc)}\" stands under a picture of ${drawn.parts.size} part(s) with ${waits / hour} h of waiting in it")
    }

    /** One question a day, answered in a minute, for eight months. A step of a day has whole percents, and one of them is a quarter of an hour. */
    @Test
    fun `a minute a day for months is not told as days of work`() {
        val from = (noon - 240 * day).floorDiv(day) * day
        // As the server sends it (server/appd/lib/daypicture.js): work is rounded up.
        val rows = PictureSteps(from, day, List(241) { 1 }, List(241) { 17 }, rest = List(241) { 82 })
        val drawn = assertNotNull(OverviewPicture.of(SessionPicture(noon, "wait", life = rows), GoesOn(Doing.WAIT, 0, noon), from, true, 376, utc))
        assertTrue(drawn.sum.workS <= 2 * 241 * 60, "it worked 4 h, and it is told: ${OverviewWords.sentence(drawn, null, utc)}")
    }

    @Test
    fun `where the picture goes by weeks its end is now`() {
        val from = (noon - 170 * day).floorDiv(43_200L) * 43_200
        val steps = ((noon - from) / 43_200 + 1).toInt()
        val p = SessionPicture(noon - 60, "wait", life = PictureSteps(from, 43_200, List(steps) { 50 }, List(steps) { 50 }))
        val drawn = assertNotNull(OverviewPicture.of(p, GoesOn(Doing.WAIT, 0, noon), from, true, 376, utc))
        assertTrue(drawn.now && drawn.to - noon <= day, "\"now\" stands ${(drawn.to - noon) / day} days after now; the last part is \"${OverviewWords.part(drawn.parts.last(), drawn, utc)}\"")
    }

    @Test
    fun `a year ago is told with its year`() {
        val at = noon - 367 * day
        val p = SessionPicture(noon - 60, "wait", life = PictureSteps(at - at.mod(86_400L), 86_400, List(368) { 50 }))
        val drawn = assertNotNull(OverviewPicture.of(p, GoesOn(Doing.WAIT, 0, noon), at, true, 376, utc))
        assertTrue("2025" in OverviewWords.sinceItBegan(drawn, at, utc), OverviewWords.sinceItBegan(drawn, at, utc))
    }

    /** Set right by the network, or by hand, while nothing is written: "unchanged" does not say what time it is on the server. */
    @Test
    fun `a clock that is put right while the session rests does not leave the picture an hour off`() = runTest {
        var clock = (noon + hour) * 1000
        val map = SessionMap(MapShelf(), { clock }, EmptyCoroutineContext)
        map.open("alex", "c")
        map.map("alex", { SessionGraph(sessionId = "c", generatedAt = noon, rev = "r1", totals = GraphTotals(startedAt = noon - 9 * day), week = WeekShare(14.0, 1), picture = rested()) }, { error("not asked") })
        fun now() = OverviewFacts.of(null, map.graph.value, map.standing.value, Session("alex", state = "idle"), null).goesOn(clock)?.toS
        assertEquals(noon, now(), "an hour fast")
        clock = (noon + 60) * 1000
        repeat(3) { map.map("alex", { SessionGraph(unchanged = true, week = WeekShare(14.0, 1)) }, { error("not asked") }); clock += 5_000 }
        assertEquals(noon + 75, now(), "put right, and asked three times since")
    }
}
