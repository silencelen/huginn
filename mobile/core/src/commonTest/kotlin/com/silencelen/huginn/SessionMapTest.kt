package com.silencelen.huginn

import com.silencelen.huginn.data.Counting
import com.silencelen.huginn.data.GraphAgent
import com.silencelen.huginn.data.GraphCounts
import com.silencelen.huginn.data.GraphCursor
import com.silencelen.huginn.data.GraphNode
import com.silencelen.huginn.data.GraphRate
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.GraphWorkflow
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.MapNews
import com.silencelen.huginn.data.MapShelf
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMap
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionOverview
import com.silencelen.huginn.data.WeekShare
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/** How the map of a session is held and kept current: what is new is joined, and numbers that are not true are never shown. */
class SessionMapTest {
    private var clock = 1_800_000_000_000L
    private val time = TestTimeSource()
    private fun map(shelf: MapShelf = MapShelf()) = SessionMap(shelf, { clock }, EmptyCoroutineContext, time)
    private fun whole(n: Int, rev: String? = "r$n", conversation: String = "c1", at: Long = clock / 1000) = SessionGraph(
        name = "alex", sessionId = conversation, generatedAt = at, rev = rev, cursor = GraphCursor(n.toLong(), 0),
        totals = GraphTotals(turns = n), nodes = (0 until n).map { GraphNode("n$it") }, meta = SessionMeta("g"),
    )
    private suspend fun SessionMap.take(name: String, g: SessionGraph, whole: suspend () -> SessionGraph = { error("the whole was asked for") }) = map(name, { g }, whole)
    private val far = SessionGraph(sessionId = "c1", pending = true, readBytes = 14, totalBytes = 100, meta = SessionMeta("g"))

    /** A session that is played, and its server: it keeps every state it was asked at, and says what is new since. */
    private class Played(seed: Int) {
        val dice = Random(seed)
        var nodes = listOf(GraphNode("n0", "user"))
        var agents = listOf<GraphAgent>()
        var flows = listOf<GraphWorkflow>()
        val states = ArrayList<SessionGraph>()
        fun step(i: Int) {
            when (dice.nextInt(8)) {
                0, 1, 2 -> nodes = nodes + GraphNode("n${nodes.size}", "action", label = "step $i")
                3 -> if (nodes.size > 3) nodes = nodes.dropLast(dice.nextInt(1, 3))
                4 -> nodes = nodes.dropLast(1) + nodes.last().copy(toolCalls = i)
                5 -> { val at = dice.nextInt(nodes.size); val id = "a$i"
                    nodes = nodes.mapIndexed { k, n -> if (k == at) n.copy(agents = n.agents + id) else n }
                    agents = (agents + GraphAgent(id, spawnTs = if (dice.nextInt(4) == 0) null else dice.nextLong(1, 50), status = "running")).sortedWith(compareBy({ it.spawnTs ?: 0L }, { it.id })) }
                6 -> if (agents.isNotEmpty()) { val at = dice.nextInt(agents.size); agents = agents.mapIndexed { k, a -> if (k == at) a.copy(status = "done", toolCalls = i) else a } }
                else -> flows = flows + GraphWorkflow("wf$i", members = 1)
            }
        }
        fun now() = SessionGraph(name = "alex", sessionId = "c1", rev = "r${states.size}", nodes = nodes, agents = agents, workflows = flows, totals = GraphTotals(turns = nodes.size)).also { states += it }
        fun news(since: String?): SessionGraph {
            val g = now()
            val old = states.firstOrNull { it.rev == since } ?: return g
            return g.copy(delta = true, since = since, counts = GraphCounts(nodes.size, agents.size, flows.size),
                nodes = nodes.filterIndexed { i, n -> old.nodes.getOrNull(i) != n }.shuffled(dice), agents = (agents - old.agents.toSet()).shuffled(dice), workflows = flows - old.workflows.toSet())
        }
    }

    @Test
    fun `played step by step, whoever joins what is new holds the whole map, however seldom it asks`() {
        for (seed in 1..20) for (every in listOf(1, 3, 17)) {
            val p = Played(seed)
            var held = p.now()
            for (i in 1..200) {
                p.step(i)
                if (i % every != 0) continue
                val news = p.news(held.rev)
                assertTrue(news.delta, "the play's own server lost the revision")
                held = assertNotNull(MapNews.join(held, news), "seed $seed, step $i: it did not fit")
                assertEquals(p.states.last(), held, "seed $seed, every $every, step $i")
            }
        }
    }

    @Test
    fun `what does not belong to the held map is not joined`() {
        val held = whole(3)
        val fits = held.copy(rev = "r4", delta = true, since = "r3", counts = GraphCounts(4), nodes = listOf(GraphNode("n3")))
        assertEquals(4, MapNews.join(held, fits)?.nodes?.size)
        val odd = mapOf(
            "another revision" to fits.copy(since = "r2"), "no revision" to fits.copy(rev = null), "no counts" to fits.copy(counts = null),
            "a gap" to fits.copy(counts = GraphCounts(6), nodes = listOf(GraphNode("n5"))), "too few" to fits.copy(counts = GraphCounts(9)),
            "less than none" to fits.copy(counts = GraphCounts(-1)), "a place that is none" to fits.copy(nodes = listOf(GraphNode("x3"))),
            "a place below none" to fits.copy(nodes = listOf(GraphNode("n-1"))), "an agent nobody sent" to fits.copy(counts = GraphCounts(4, 1)),
            "one agent too many" to fits.copy(agents = listOf(GraphAgent("a"))), "a run nobody sent" to fits.copy(counts = GraphCounts(4, 0, 1)),
        )
        for ((why, d) in odd) assertNull(MapNews.join(held, d), why)
        // Only the numbers moved: the lists are the same ones, so that nothing is laid out anew for it.
        val numbers = assertNotNull(MapNews.join(held, held.copy(rev = "r4", delta = true, since = "r3", counts = GraphCounts(3), nodes = emptyList())))
        assertSame(held.nodes, numbers.nodes)
        assertSame(held.agents, numbers.agents)
    }

    /** A list that says how often it was read. */
    private class Read<T>(private val of: List<T>) : AbstractList<T>() {
        var times = 0
        override val size get() = of.size
        override fun get(index: Int): T { times++; return of[index] }
    }

    @Test
    fun `three thousand agents are joined, and each is looked at a few times, not once for every other`() {
        val nodes = (0 until 3_000).map { GraphNode("n$it", agents = listOf("a$it")) }
        val agents = (0 until 3_000).map { GraphAgent("a$it", spawnTs = 1_000L + it, spawnNodeId = "n$it") }
        val had = Read(agents)
        val held = SessionGraph(rev = "1", nodes = nodes, agents = had)
        val done = Read(agents.map { it.copy(status = "failed") }.reversed())
        val now = assertNotNull(MapNews.join(held, SessionGraph(rev = "2", delta = true, since = "1", counts = GraphCounts(3_000, 3_000), agents = done)))
        assertTrue(had.times <= 4 * agents.size && done.times <= 4 * agents.size, "read ${had.times} and ${done.times} times")
        assertEquals(done.reversed(), now.agents)
    }

    @Test
    fun `a session nobody has counted yet has no numbers, and the header is what is asked until it has`() = runTest {
        val m = map(); m.open("alex", "c1")
        val meta = m.header("alex") { SessionOverview(sessionId = "c1", pending = true, readBytes = 14, totalBytes = 100, meta = SessionMeta("g")) }
        assertEquals("g", meta?.goals, "the goals come with every answer")
        assertNull(m.overview.value, "zeros that are not true")
        assertEquals(14, m.standing.value.counting?.percent)
        assertTrue(m.headerFirst)
        m.map("alex", { error("a whole map asked for while it is counted") }, { error("and again") })
        m.header("alex") { SessionOverview(sessionId = "c1", generatedAt = clock / 1000, totals = GraphTotals(turns = 5)) }
        assertFalse(m.headerFirst)
        m.take("alex", whole(5))
        assertEquals(MapStanding(), m.standing.value)
        assertEquals(5, m.graph.value?.nodes?.size)
    }

    @Test
    fun `how far the counting is`() {
        assertEquals(14, Counting(1288490188, 8804682956).percent)
        assertEquals(99, Counting(100, 100).percent, "never all of it while it still counts")
        for (none in listOf(Counting(), Counting(0, 100), Counting(5, 0), Counting(-5, 100), Counting(1, 1_000))) assertNull(none.percent, "$none")
        assertEquals(99, Counting(Long.MAX_VALUE, 10).percent)
    }

    @Test
    fun `counted again after a restart, the last numbers stay with their time, and each question says what is held`() = runTest {
        val m = map(); m.open("alex", "c1")
        m.take("alex", whole(3))
        val then = clock
        clock += 600_000
        m.take("alex", far)
        assertEquals(3, m.graph.value?.nodes?.size)
        assertEquals(GraphCursor(3, 0, "r3"), m.graph.value?.cursor)
        assertEquals(MapStanding(counting = Counting(14, 100), numbersFromMs = then), m.standing.value)
        assertFalse(m.headerFirst, "the map goes on being asked for")
        m.take("alex", far.copy(readBytes = 2))
        assertEquals(then, m.standing.value.numbersFromMs, "asking again made old numbers new")
        // Shortened meanwhile: fewer blocks under the same ids. Replaced, never merged.
        m.take("alex", whole(2, rev = "z1"))
        assertEquals(2, m.graph.value?.nodes?.size)
        assertEquals(MapStanding(), m.standing.value)
    }

    @Test
    fun `another conversation under the same name brings none of the old numbers`() = runTest {
        val m = map(); m.open("alex", "c1")
        m.header("alex") { SessionOverview(sessionId = "c1", totals = GraphTotals(turns = 3)) }
        m.take("alex", whole(3))
        m.take("alex", far.copy(sessionId = "c2"))
        assertNull(m.graph.value); assertNull(m.overview.value)
        assertNull(m.standing.value.numbersFromMs)
        assertTrue(m.holds("c2") && m.holds(null))
        m.header("alex") { SessionOverview(sessionId = "c2", totals = GraphTotals(turns = 1)) }
        m.take("alex", whole(1, conversation = "c2"))
        assertFalse(m.holds("c1"))
        assertFalse(m.holds(""), "the list says that there is no conversation under this name")
        m.open("alex", "")
        assertNull(m.graph.value)
        // The server's word for "no conversation here", for a list that is late.
        m.take("alex", whole(1, conversation = "c2"))
        m.map("alex", { throw HuginnClient.HuginnException(409, "no transcript recorded") }, { error("no") })
        assertNull(m.graph.value)
        assertEquals("no transcript recorded", m.standing.value.note)
    }

    @Test
    fun `a damaged or odd answer has the whole asked for once, and never in a loop`() = runTest {
        val m = map(); m.open("alex", "c1"); m.take("alex", whole(3))
        var wholes = 0
        val odd = whole(1).copy(delta = true, since = "nobody's", counts = GraphCounts(1), rev = "q", meta = SessionMeta("new"))
        val answers = listOf<suspend () -> SessionGraph>({ odd }, { throw HuginnClient.NotHuginnException() })
        repeat(40) { i -> assertNotNull(m.map("alex", answers[i % 2], { wholes++; whole(3) }) ?: SessionMeta()) }
        assertEquals(1, wholes)
        assertEquals(3, m.graph.value?.nodes?.size)
        assertTrue(m.standing.value.unanswered && m.standing.value.numbersFromMs != null, "numbers that no longer move are told as old")
        time += 5.minutes
        assertEquals("g", m.map("alex", { odd }, { wholes++; whole(4) })?.goals)
        assertEquals(2, wholes)
        assertEquals(4, m.graph.value?.nodes?.size)
        assertEquals(MapStanding(), m.standing.value)
        // The whole is damaged as well: what is held stays.
        time += 5.minutes
        m.map("alex", { odd }, { wholes++; throw HuginnClient.NotHuginnException() })
        assertEquals(4, m.graph.value?.nodes?.size)
        // Nothing held: the question was for the whole already.
        val n = map(); n.open("alex", null)
        n.map("alex", { throw HuginnClient.NotHuginnException() }, { error("asked twice in a breath") })
        n.map("alex", { SessionGraph(unchanged = true) }, { error("asked twice in a breath") })
        assertNull(n.graph.value)
    }

    @Test
    fun `an answer that comes late does nothing to the session that is open by then`() = runTest {
        val m = map(); m.open("alex", "c1"); m.take("alex", whole(3))
        val late = CompletableDeferred<SessionGraph>()
        val header = CompletableDeferred<SessionOverview>()
        val asked = launch { assertNull(m.map("alex", { late.await() }, { error("no") })) }
        val asked2 = launch { assertNull(m.header("alex") { header.await() }) }
        testScheduler.runCurrent()
        m.open("robin", "c9")
        late.complete(whole(9)); header.complete(SessionOverview(sessionId = "c1", totals = GraphTotals(turns = 9)))
        asked.join(); asked2.join()
        assertNull(m.graph.value); assertNull(m.overview.value)
        assertEquals(MapStanding(), m.standing.value)
        assertNull(m.map("alex", { throw HuginnClient.HuginnException(409, "gone") }, { error("no") }))
        assertNull(m.standing.value.note)
    }

    @Test
    fun `back at a session, under another name too, only the news is asked for`() = runTest {
        val shelf = MapShelf(most = 2)
        val m = map(shelf)
        m.open("alex", "c1"); m.take("alex", whole(3))
        m.open("robin", "c2"); m.take("robin", whole(5, conversation = "c2"))
        m.open("alex-2", "c1")
        assertEquals(GraphCursor(3, 0, "r3"), m.graph.value?.cursor, "a renamed session is the same conversation")
        // The other client's way: a holder for each session, one shelf for all.
        val other = map(shelf); other.open("robin", "c2")
        assertEquals(5, other.graph.value?.nodes?.size)
        // A name says nothing: another session may have it by now.
        other.open("alex", null)
        assertNull(other.graph.value)
        m.open("kim", "c3"); m.take("kim", whole(1, conversation = "c3"))
        assertEquals(2, shelf.size)
    }

    @Test
    fun `a large map leaves no room for others, and is itself kept`() = runTest {
        val shelf = MapShelf(most = 3, items = 10)
        val m = map(shelf)
        for ((name, n) in listOf("a" to 4, "b" to 4, "c" to 4)) { m.open(name, name); m.take(name, whole(n, conversation = name)) }
        assertEquals(2, shelf.size)
        m.open("d", "d"); m.take("d", whole(5_000, conversation = "d"))
        assertEquals(1, shelf.size)
        m.open("d", "d")
        assertEquals(5_000, m.graph.value?.nodes?.size)
    }

    @Test
    fun `one lost answer is nothing, after two the numbers are told as old, and a session that is gone keeps its last ones`() = runTest {
        val m = map(); m.open("alex", "c1"); m.take("alex", whole(3))
        val then = clock
        clock += 60_000
        val lost: suspend () -> SessionGraph = { throw IllegalStateException("no route") }
        m.map("alex", lost, { error("the whole for a lost answer") })
        assertEquals(MapStanding(), m.standing.value)
        m.map("alex", lost, { error("no") })
        assertEquals(MapStanding(unanswered = true, numbersFromMs = then), m.standing.value)
        m.take("alex", SessionGraph(unchanged = true))
        assertEquals(MapStanding(), m.standing.value)
        m.map("alex", { throw HuginnClient.HuginnException(404, "no such session") }, { error("no") })
        assertEquals(clock, m.standing.value.numbersFromMs)
        assertEquals(3, m.graph.value?.nodes?.size)
        val n = map(); n.open("robin", null)
        n.map("robin", { throw HuginnClient.HuginnException(404, "not found") }, { error("no") })
        assertEquals(MapStanding(), n.standing.value, "an older server has no such route: nothing to say about it")
    }

    @Test
    fun `goals are taken from an answer that has them, and an older server's silence is not empty goals`() = runTest {
        val m = map(); m.open("alex", "c1"); m.take("alex", whole(3, rev = null))
        assertNull(m.graph.value?.cursor?.rev, "an older server is asked without a revision")
        assertNull(m.take("alex", SessionGraph(unchanged = true)))
        assertEquals("", m.take("alex", SessionGraph(unchanged = true, meta = SessionMeta()))?.goals)
        m.take("alex", whole(4, rev = null))
        assertEquals(4, m.graph.value?.nodes?.size, "an older server's whole map in place of the held one")
    }

    @Test
    fun `a device whose clock is wrong is told apart from the way of an answer`() = runTest {
        val m = map(); m.open("alex", "c1")
        m.take("alex", whole(3, at = clock / 1000 - 40))
        assertEquals(0, m.standing.value.clockAheadMs)
        m.take("alex", whole(3, at = clock / 1000 + 7_203))
        assertEquals(7_200_000, m.standing.value.clockAheadMs)
        val said = m.standing.value
        m.take("alex", whole(4, at = clock / 1000 + 7_198))
        assertEquals(said, m.standing.value, "a second more or less moves nothing on the screen")
        m.take("alex", far)
        assertEquals(7_200_000, m.standing.value.clockAheadMs)
    }

    /** A long session's lines take tens of milliseconds, and were laid out on the thread that draws. */
    @Test
    fun `the lines are laid out on another thread, and the last ones stay until the new ones are there`() = runTest {
        val shelf = MapShelf()
        val work = StandardTestDispatcher(testScheduler)
        val m = SessionMap(shelf, { clock }, work, time); m.open("alex", "c1")
        m.take("alex", whole(3))
        assertEquals(3, m.layout.value.rows.size)
        val asked = launch(UnconfinedTestDispatcher(testScheduler)) { m.take("alex", whole(5)) }
        assertEquals(3, m.layout.value.rows.size, "laid out by whoever asked")
        assertEquals(3, m.graph.value?.nodes?.size, "blocks without their lines")
        asked.join()
        assertEquals(5, m.layout.value.rows.size)
        assertEquals(5, m.graph.value?.nodes?.size)
        // Nothing new, nothing laid out: the same object.
        val laid = m.layout.value
        m.take("alex", SessionGraph(unchanged = true))
        assertSame(laid, m.layout.value)
        // Back at it: there at once, or the list would be short for a moment and lose its place.
        m.open("robin", "c2")
        assertEquals(0, m.layout.value.rows.size)
        m.open("alex", "c1")
        assertSame(laid, m.layout.value)
        // Another session is opened while it is laid out: its map is nobody's.
        val late = launch(UnconfinedTestDispatcher(testScheduler)) { m.take("alex", whole(7)) }
        m.open("robin", "c2"); late.join()
        assertNull(m.graph.value)
        assertEquals(0, m.layout.value.rows.size)
    }

    /** What the server says of time by itself: at rest, and stalled, after its own ninety seconds, whatever this device's clock says. */
    @Test
    fun `work comes to rest by the server's clock, to the second`() = runTest {
        for (off in listOf(0L, -7_200_000L, 40_000L)) {
            val m = map(); m.open("alex", "c1")
            val now = (clock + off) / 1000
            val g = whole(2, at = now).copy(
                rate = GraphRate(tokensPerMin10 = 9, activeRecently = true, lastActivityTs = now - 30),
                agents = listOf(GraphAgent("a", status = "running", updatedAt = now - 10, spawnNodeId = "n0"), GraphAgent("b", status = "running", updatedAt = now - 40), GraphAgent("c", status = "done", updatedAt = now - 5)),
                totals = GraphTotals(turns = 2, activeAgents = 2, agentCount = 3),
            )
            m.take("alex", g)
            suspend fun after(s: Long): SessionGraph { clock += s * 1000; m.take("alex", SessionGraph(unchanged = true)); return m.graph.value!! }
            fun SessionGraph.told() = "${rate.activeRecently} ${totals.activeAgents} ${agents.map { it.status }}"
            assertEquals("true 2 [running, running, done]", after(50).told(), "$off")
            assertEquals("true 1 [running, orphan, done]", after(5).told(), "$off")
            assertEquals("false 1 [running, orphan, done]", after(10).told(), "$off")
            assertEquals("false 0 [stalled, orphan, done]", after(20).told(), "$off")
            val still = m.graph.value
            after(600)
            assertSame(still, m.graph.value, "nothing moves on the screen while it rests")
            // One more word of the first agent: what is new belongs to the map as it was sent.
            val at = (clock + off) / 1000
            m.take("alex", g.copy(rev = "r9", delta = true, since = "r2", counts = GraphCounts(2, 3), nodes = emptyList(), generatedAt = at,
                agents = listOf(g.agents[0].copy(updatedAt = at)), totals = g.totals.copy(activeAgents = 1), rate = g.rate.copy(lastActivityTs = at)))
            assertEquals("true 1 [running, orphan, done]", m.graph.value!!.told().replace("[running, running", "[running, orphan"), "$off")
        }
    }

    @Test
    fun `numbers get their time after a while in which nobody looked, and lose it with the first answer`() = runTest {
        val m = map(); m.open("alex", "c1"); m.take("alex", whole(3))
        val then = clock
        clock += 60_000; m.look()
        assertEquals(MapStanding(), m.standing.value, "a minute behind another tab is nothing to speak of")
        clock += 3_600_000; m.look()
        assertEquals(MapStanding(numbersFromMs = then), m.standing.value)
        m.take("alex", SessionGraph(unchanged = true))
        assertEquals(MapStanding(), m.standing.value)
        // The clock was put back: not newer for it.
        clock -= 7_200_000; m.look()
        assertEquals(clock + 7_200_000, m.standing.value.numbersFromMs)
        val n = map(); n.open("robin", "c2"); clock += 3_600_000; n.look()
        assertEquals(MapStanding(), n.standing.value, "there are none that could be old")
    }

    @Test
    fun `the part of the week is that of the last answer, whatever else it said`() = runTest {
        val shelf = MapShelf()
        val m = map(shelf)
        fun week() = m.standing.value.week?.percent
        m.open("alex", "c1")
        m.take("alex", SessionGraph(sessionId = "c1", pending = true, readBytes = 14, totalBytes = 100, week = WeekShare(1.0, 1)))
        assertEquals(1.0, week(), "still counting")
        m.header("alex") { SessionOverview(sessionId = "c1", generatedAt = clock / 1000, week = WeekShare(2.0, 1)) }
        m.take("alex", whole(3).copy(week = WeekShare(3.0, 1)))
        assertEquals(3.0, week())
        val seen = m.graph.value
        m.take("alex", SessionGraph(unchanged = true, week = WeekShare(4.0, 1)))
        assertEquals(4.0, week(), "nothing was written, and the week goes on")
        assertSame(seen, m.graph.value, "the map is the same one")
        m.take("alex", SessionGraph(unchanged = true))
        assertEquals(4.0, week(), "one that does not say it takes nothing away")
        m.map("alex", { throw HuginnClient.HuginnException(503, "busy") }, { error("not asked") })
        m.map("alex", { throw HuginnClient.HuginnException(503, "busy") }, { error("not asked") })
        assertTrue(m.standing.value.unanswered)
        assertEquals(4.0, week(), "it stays with the other numbers")
        m.take("alex", whole(4).copy(delta = true, since = "r3", counts = GraphCounts(4), nodes = listOf(GraphNode("n3")), week = WeekShare(null, 0)))
        assertEquals(WeekShare(null, 0), m.standing.value.week, "not known any more")
        m.take("alex", SessionGraph(sessionId = "c1", pending = true, week = WeekShare(5.0, 1)))
        assertEquals(5.0, week(), "counted again")
        m.take("alex", SessionGraph(unchanged = true, week = WeekShare(6.0, 1)))
        m.open("birch", "c2")
        assertNull(m.standing.value.week, "another conversation's")
        m.open("alex", "c1")
        assertEquals(6.0, week(), "and back")
        m.take("alex", whole(9, conversation = "c9"))
        assertNull(m.standing.value.week, "an older server, or another conversation")
        m.open("cedar", "c3")
        assertTrue(m.older.value, "an older one: at the next session nobody waits for a picture")
        m.take("cedar", whole(1, conversation = "c3").copy(week = WeekShare()))
        m.open("dogwood", "c4")
        assertFalse(m.older.value, "it was updated")
    }
}
