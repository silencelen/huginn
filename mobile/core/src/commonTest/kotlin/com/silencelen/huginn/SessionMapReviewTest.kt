package com.silencelen.huginn

import com.silencelen.huginn.data.GraphAgent
import com.silencelen.huginn.data.GraphCounts
import com.silencelen.huginn.data.GraphCursor
import com.silencelen.huginn.data.GraphNode
import com.silencelen.huginn.data.GraphRate
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.MapShelf
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.Plan
import com.silencelen.huginn.data.PlanLimit
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMap
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionOverview
import com.silencelen.huginn.ui.GraphLayout
import com.silencelen.huginn.ui.OverviewFacts
import com.silencelen.huginn.ui.OverviewFormat
import com.silencelen.huginn.ui.TimeFormat
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** What a reader is told of a session's numbers when an answer is late, odd, old or missing. */
class SessionMapReviewTest {
    private var clock = 1_800_000_000_000L
    private val time = TestTimeSource()
    private val utc = TimeFormat()
    private fun map(shelf: MapShelf = MapShelf()) = SessionMap(shelf, { clock }, EmptyCoroutineContext, time)
    private fun whole(n: Int, conversation: String? = "c1", working: Boolean = true, at: Long = clock / 1000) = SessionGraph(
        name = "alex", sessionId = conversation, generatedAt = at, rev = "r$n", cursor = GraphCursor(n.toLong(), 0),
        totals = GraphTotals(turns = n, wallMs = 3_600_000, activeAgents = 2, agentCount = 2), rate = GraphRate(tokensPerMin10 = 18_000, activeRecently = working),
        nodes = (0 until n).map { GraphNode("n$it") }, meta = SessionMeta("g"),
    )
    private suspend fun SessionMap.take(g: SessionGraph) = map("alex", { g }, { error("the whole was asked for") })
    private fun SessionMap.facts(row: Session? = null, plan: Plan? = null) = OverviewFacts.of(overview.value, graph.value, standing.value, row, plan)

    /** Three hours later the same session is opened again, and the server is not there. */
    @Test
    fun `numbers of three hours ago are not told as those of now while the first answer is waited for`() = runTest {
        val shelf = MapShelf()
        map(shelf).apply { open("alex", "c1"); take(whole(3)) }
        clock += 3 * 3_600_000
        val m = map(shelf); m.open("alex", "c1")
        assertEquals(3, m.graph.value?.nodes?.size)
        val f = m.facts(Session("alex", state = "idle"))
        assertFalse(f.hasPace, "a pace of three hours ago")
        assertNull(f.agentsNow, "agents of three hours ago")
        assertEquals(listOf("Numbers from 3h ago."), f.words(clock, utc).map { it.substringBefore(" The") })
    }

    /** The server says "no such session": ended, or renamed by somebody else. The numbers stay, and nothing says of when they are. */
    @Test
    fun `the last numbers of a session that is gone are told with their time`() = runTest {
        val m = map(); m.open("alex", "c1"); m.take(whole(3))
        clock += 3 * 3_600_000
        repeat(3) { m.map("alex", { throw HuginnClient.HuginnException(404, "no such session") }, { error("no") }) }
        assertNotNull(m.standing.value.numbersFromMs)
        assertTrue(m.facts().words(clock, utc).any { "3h ago" in it }, "old numbers, and no word of it: ${m.facts().words(clock, utc)}")
    }

    /** The last answer that had numbers was given while the session worked; after that the server says "unchanged" for hours. */
    @Test
    fun `a session that has come to rest has no pace, though nothing has been written since`() = runTest {
        val m = map(); m.open("alex", "c1"); m.take(whole(3))
        assertTrue(m.facts(Session("alex", state = "running")).hasPace)
        repeat(10) { clock += 600_000; m.take(SessionGraph(unchanged = true, cursor = GraphCursor(3, 0), meta = SessionMeta("g"))) }
        val f = m.facts(Session("alex", state = "idle"))
        assertFalse(f.hasPace, "a pace, 100 minutes after the last word; its row says that it is idle")
    }

    @Test
    fun `and it is not told as working when its row says it rests`() = runTest {
        val m = map(); m.open("alex", "c1"); m.take(whole(3))
        repeat(10) { clock += 600_000; m.take(SessionGraph(unchanged = true, meta = SessionMeta("g"))) }
        assertEquals(false, m.facts(Session("alex", state = "idle")).working)
    }

    /** JSON, but no map: `{}` from whatever stands between. */
    @Test
    fun `an answer that is no map does not take the place of the one that is held`() = runTest {
        val m = map(); m.open("alex", "c1"); m.take(whole(3))
        m.map("alex", { SessionGraph() }, { SessionGraph() })
        assertEquals(3, m.graph.value?.nodes?.size, "zeros in the place of numbers")
        val n = map(); n.open("alex", "c1")
        n.header("alex") { SessionOverview() }
        n.map("alex", { SessionGraph() }, { SessionGraph() })
        assertNull(n.facts().turns, "\"0 turns\" of a session nobody has said anything about")
    }

    /** The server answers, and what it answers does not fit. "The server has not answered since" is not so. */
    @Test
    fun `answers that do not fit are not told as no answers`() = runTest {
        val m = map(); m.open("alex", "c1"); m.take(whole(3))
        val odd = whole(1).copy(delta = true, since = "nobody's", counts = GraphCounts(1), rev = "q")
        repeat(4) { clock += 5_000; m.map("alex", { odd }, { odd }) }
        assertFalse(m.facts().words(clock, utc).any { "has not answered" in it }, "${m.facts().words(clock, utc)}")
    }

    /** Another conversation under the same name while the answer for the old one is on its way. */
    @Test
    fun `away and back at once, an answer to the first visit is not taken for the second`() = runTest {
        val m = map(); m.open("alex", "c1")
        val late = CompletableDeferred<SessionGraph>()
        val first = launch { m.map("alex", { late.await() }, { error("no") }) }
        testScheduler.runCurrent()
        m.open("robin", "c9"); first.cancel()
        m.open("alex", "c2"); m.take(whole(5, "c2"))
        late.complete(whole(9, "c1"))
        first.join()
        assertEquals("c2", m.graph.value?.sessionId)
        assertEquals(5, m.graph.value?.nodes?.size)
    }

    /** The server's clock was two hours ahead when the header came, and has been put right since. */
    @Test
    fun `a header from before the server's clock was put right does not stand over newer numbers`() = runTest {
        val m = map(); m.open("alex", "c1")
        m.header("alex") { SessionOverview(sessionId = "c1", generatedAt = clock / 1000 + 7_200, totals = GraphTotals(turns = 3)) }
        for (n in 4..6) { clock += 5_000; m.take(whole(n)) }
        assertEquals(6, m.facts().turns, "the numbers stand still for two hours while the map goes on")
    }

    @Test
    fun `the end of a counting that never comes is not waited for without a word`() = runTest {
        val m = map(); m.open("alex", "c1")
        m.header("alex") { SessionOverview(sessionId = "c1", pending = true, readBytes = 14, totalBytes = 100) }
        repeat(3) { m.header("alex") { throw IllegalStateException("no route") } }
        assertTrue(m.standing.value.unanswered)
        assertFalse(m.headerFirst, "only the header is asked for, for ever")
        assertFalse(m.facts().words(clock, utc).any { "Still counting" in it })
    }

    @Test
    fun `since when numbers are old, over midnight and in another zone`() {
        val then = 1_798_502_100_000L   // 28 December, 23:55 by UTC
        fun said(after: Long, f: TimeFormat = utc) = OverviewFacts(GraphTotals(), null, MapStanding(unanswered = true, numbersFromMs = then)).words(then + after, f).single()
        assertEquals("Numbers from 10m ago. The server has not answered since.", said(600_000))
        assertEquals("Numbers from Yesterday 23:55. The server has not answered since.".lowercase(), said(8 * 3_600_000).lowercase())
        assertTrue("00:55" in said(8 * 3_600_000, TimeFormat(3_600)), said(8 * 3_600_000, TimeFormat(3_600)))
        assertFalse("Numbers from Yesterday" in said(8 * 3_600_000), "a capital in the middle of a sentence: ${said(8 * 3_600_000)}")
    }

    @Test
    fun `a limit that the server names in another way is measured by its model still`() {
        fun plan(label: String) = Plan(listOf(PlanLimit("weekly_all", "weekly", "Current week, all models", 50.0, resetsAt = "x"), PlanLimit("weekly_scoped", "weekly", label, 60.0, resetsAt = "x")))
        for (label in listOf("Current week (Sonnet only)", "This week (Sonnet)", "Sonnet week")) {
            assertTrue(OverviewFormat.limitsFor(plan(label), "Sonnet 5.1")!!.limits.any { "Sonnet" in it.label }, "\"$label\" is left out for a session on Sonnet")
        }
    }

    @Test
    fun `each row has the agents that pass it, whatever the order they came in`() {
        for (seed in 1..60) {
            val dice = Random(seed)
            val nodes = (0 until dice.nextInt(1, 60)).map { GraphNode("n$it", ts = 100L + it * 10) }
            val agents = (0 until dice.nextInt(0, 40)).map { k ->
                val from = dice.nextInt(nodes.size); val to = dice.nextInt(from, nodes.size)
                GraphAgent("a$k", spawnTs = 100L + from * 10, spawnNodeId = "n$from", mergeNodeId = if (dice.nextInt(5) == 0) null else "n$to", status = if (dice.nextInt(4) == 0) "running" else "done", updatedAt = 100L + to * 10)
            }.shuffled(dice)
            val r = GraphLayout.layout(nodes, agents)
            assertEquals(nodes, r.rows.map { it.node })
            val rows = r.rows.map { row -> row.lanes.map { it.agentId }.toSet() }
            // Every agent that has a place stands on one lane, on rows without a gap, from the block it began in.
            for (a in agents.filter { a -> r.unplaced.none { it.id == a.id } }) {
                val on = rows.indices.filter { a.id in rows[it] }
                val start = nodes.indexOfFirst { it.id == a.spawnNodeId }
                assertEquals((start..on.last()).toList(), on, "seed $seed, ${a.id}")
                if (a.mergeNodeId != null) assertEquals(nodes.indexOfFirst { it.id == a.mergeNodeId }, on.last(), "seed $seed, ${a.id}")
                assertEquals(1, on.map { i -> r.rows[i].lanes.single { it.agentId == a.id }.lane }.toSet().size)
            }
            for (row in r.rows) assertEquals(row.lanes.size, row.lanes.map { it.lane }.toSet().size, "two on one lane")
        }
    }

    /** This device's clock was an hour wrong, and is put right while the session rests and nothing new is written. */
    @Test
    fun `a clock that is put right is noticed with the next answer, and one that slept is not taken for that`() = runTest {
        val server = clock / 1000
        suspend fun SessionMap.unchanged(at: Long = 0) = map("alex", { SessionGraph(unchanged = true, generatedAt = at) }, { error("not asked") })
        fun SessionMap.off() = standing.value.clockAheadMs / 1000
        for (wrong in listOf(3_600_000L, -3_600_000L)) {
            clock = server * 1000 + wrong
            val m = map(); m.open("alex", "c1")
            m.take(whole(3, at = server))
            assertEquals(-wrong / 1000, m.off(), "wrong by an hour")
            clock -= wrong; m.unchanged()
            assertEquals(0, m.off(), "put right, an older server that does not say its time")
            repeat(3) { clock += 5_000; time += 5.seconds; m.unchanged() }
            assertEquals(0, m.off())
        }
        clock = server * 1000
        val right = map(); right.open("alex", "c1"); right.take(whole(3, at = server))
        clock += 7 * 3_600_000; right.unchanged()
        assertEquals(0, right.off(), "it slept for seven hours, and its stopwatch with it")
        // This server says it in each answer.
        right.unchanged(at = clock / 1000 + 1_800)
        assertEquals(1_800, right.off())
        right.unchanged(at = clock / 1000 + 2)
        assertEquals(0, right.off())
    }

    @Test
    fun `helpers for whom there is no lane are counted beside the block that called them`() {
        val nodes = listOf(GraphNode("n0"), GraphNode("n1"), GraphNode("n2"))
        val all = (1..400).map { GraphAgent(id = "a$it", spawnNodeId = "n1", mergeNodeId = "n1", status = "done") } + GraphAgent(id = "b", status = "orphan")
        val map = GraphLayout.layout(nodes, all)
        assertEquals(listOf(0, 392, 0), map.rows.map { it.more })
        assertEquals(GraphLayout.MAX_LANES, map.rows[1].lanes.size)
        assertEquals(393 to 1, map.unplaced.size to map.lost, "only of one nobody knows who called it")
    }
}
