package com.silencelen.huginn

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SessionProject
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.notify.AccountStops
import com.silencelen.huginn.notify.AccountStops.AGAIN_MS
import com.silencelen.huginn.notify.AccountStops.GATHER_MS
import com.silencelen.huginn.notify.AccountStops.Notice
import com.silencelen.huginn.notify.AccountStops.PUSH_MS
import com.silencelen.huginn.notify.AccountStops.State
import com.silencelen.huginn.notify.WatchCycle
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One notice for all sessions that stopped because the server's account changed, however many there are and however long
 * the last of them takes to stop.
 */
class AccountStopsTest {
    private val t0 = 1_790_000_000_000L

    /** What an app has seen, told and taken down, look by look. */
    private class App(val waitMs: Long, var state: State = State()) {
        val told = mutableListOf<Pair<Long, List<String>>>()
        val down = mutableListOf<Notice>()
        fun look(at: Long, stopped: Collection<String>, seen: Set<String> = emptySet()): App {
            val plan = AccountStops.plan(state, stopped.toSet(), at, waitMs, seen)
            state = plan.next
            plan.withdraw?.let { down += it }
            if (plan.tell.isNotEmpty()) told += at to plan.tell
            return this
        }
    }

    /** A digest of the server's, read as the apps read it. */
    private suspend fun digest(sessions: String, needs: String): Watch = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
        transport = mockTransport("t") { respond("""{"hash":"h","sessions":{$sessions},"needs":{$needs}}""", HttpStatusCode.OK) },
    ).watch(knownHash = null, waitMs = 0)

    private suspend fun stopped(sessions: String, needs: String): Set<String> = AccountStops.of(digest(sessions, needs))

    /**
     * The digest leaves such a session the word its hook said last, mostly "idle", and names it in `needs`. A server from
     * before that says "attention" there as well. Both are one stop, and one with a question is none.
     */
    @Test
    fun `who stopped is read off the digest's needs, whatever stands beside it`() = runTest {
        for (state in listOf("\"idle\"", "\"attention\"", "\"running\"", "null")) {
            val stopped = stopped(
                """"build":$state,"docs":"attention","tests":$state,"web":$state""",
                """"tests":"account","build":"account","web":"a newer word","ended":"account"""",
            )
            assertEquals(listOf("build", "tests"), stopped.toList(), state)
        }
    }

    /** Who asks is kept from one look to the next, and whoever began to is told of. The question of one that stopped begins like any other. */
    @Test
    fun `one that is stopped does not ask yet, and has begun to when its question is up`() = runTest {
        for (state in listOf("\"idle\"", "\"attention\"", "\"running\"", "null")) {
            val before = WatchCycle.asking(digest(""""build":$state,"docs":"attention","web":"running"""", """"build":"account""""))
            assertEquals(setOf("docs"), before, state)
            val now = WatchCycle.asking(digest(""""build":"attention","docs":"attention","web":"running"""", ""))
            assertEquals(setOf("build"), now - before, state)
        }
        // A reason that this app does not know is a plain "needs you", as before.
        assertEquals(setOf("build"), WatchCycle.asking(digest(""""build":"attention"""", """"build":"a newer word"""")))
    }

    @Test
    fun `thirty that stop one after the other are one notice in ten minutes, and in the end it names them all`() {
        val names = (1..30).map { "s$it" }
        val app = App(GATHER_MS)
        // One more every minute: the last one half an hour after the first. A look every ten seconds, and some after them.
        for (i in 0..250) app.look(t0 + i * 10_000L, names.take(i / 6 + 1))
        assertEquals(listOf(1L, 11L, 21L, 31L), app.told.map { (it.first - t0) / 60_000 }, "minutes after the first")
        assertEquals(listOf(2, 12, 22, 30), app.told.map { it.second.size })
        assertEquals(names, app.told.last().second)
        assertEquals(emptyList(), app.down, "it is replaced where it is")
    }

    /** As the server does it: each stops at its own next request, some half an hour after the first. */
    @Test
    fun `after a notice the next one waits ten minutes`() {
        val app = App(GATHER_MS).look(t0, listOf("a", "b")).look(t0 + GATHER_MS, listOf("a", "b"))
        assertEquals(t0 + GATHER_MS, app.state.toldAt)
        app.look(t0 + 90_000, listOf("a", "b", "c"))
        assertEquals(AGAIN_MS - 30_000, AccountStops.waitLeft(app.state, t0 + 90_000, GATHER_MS))
        app.look(t0 + GATHER_MS + AGAIN_MS - 1, listOf("a", "b", "c"))
        assertEquals(1, app.told.size)
        app.look(t0 + GATHER_MS + AGAIN_MS, listOf("a", "b", "c"))
        assertEquals(listOf("a", "b", "c"), app.told.last().second)
        // Long after the last one it is that minute again, though all had gone on in between.
        app.look(t0 + 5_000_000, emptyList()).look(t0 + 6_000_000, listOf("d")).look(t0 + 6_000_000 + GATHER_MS, listOf("d"))
        assertEquals(t0 + 6_000_000 + GATHER_MS to listOf("d"), app.told.last())
        // Whoever looks only now and then tells of what is there.
        val seldom = App(0).look(t0, listOf("a")).look(t0 + 1, listOf("a", "b"))
        assertEquals(listOf(listOf("a"), listOf("a", "b")), seldom.told.map { it.second })
    }

    @Test
    fun `those that stopped together are told together, a minute after the first`() {
        val app = App(GATHER_MS).look(t0, listOf("a")).look(t0 + 20_000, listOf("a", "b")).look(t0 + 59_999, listOf("a", "b", "c"))
        assertEquals(emptyList(), app.told)
        assertEquals(1L, AccountStops.waitLeft(app.state, t0 + 59_999, GATHER_MS))
        app.look(t0 + 60_000, listOf("a", "b", "c"))
        assertEquals(listOf(t0 + 60_000 to listOf("a", "b", "c")), app.told)
        assertNull(AccountStops.waitLeft(app.state, t0 + 60_000, GATHER_MS), "nothing waits any more")
        // The same again, however often anybody looks.
        for (i in 1..20) app.look(t0 + 60_000 + i * 60_000L, listOf("a", "b", "c"))
        assertEquals(1, app.told.size)
    }

    @Test
    fun `an app that looks only now and then tells at once`() {
        val app = App(waitMs = 0).look(t0, listOf("a", "b"))
        assertEquals(listOf(t0 to listOf("a", "b")), app.told)
    }

    @Test
    fun `it goes when none of them is stopped any more, and not before`() {
        val app = App(0).look(t0, listOf("a", "b", "c")).look(t0 + 1, listOf("a", "c")).look(t0 + 2, listOf("c"))
        assertEquals(emptyList(), app.down)
        app.look(t0 + 3, emptyList())
        assertEquals(listOf(Notice(setOf("a", "b", "c"))), app.down)
        app.look(t0 + 4, emptyList())
        assertEquals(1, app.down.size)
        assertEquals(State(toldAt = t0), app.state)
    }

    @Test
    fun `what others stop for later does not keep an old notice up`() {
        val app = App(GATHER_MS).look(t0, listOf("a", "b")).look(t0 + GATHER_MS, listOf("a", "b"))
        app.look(t0 + 200_000, listOf("c"))
        assertEquals(listOf(Notice(setOf("a", "b"))), app.down)
        assertEquals(1, app.told.size)
        app.look(t0 + GATHER_MS + AGAIN_MS, listOf("c"))
        assertEquals(listOf("c"), app.told.last().second)
    }

    /** There is one notice, about one of them or about all: the next one takes its place, and nothing is taken down for that. */
    @Test
    fun `one that is joined by others is in the notice of all`() {
        val app = App(0).look(t0, listOf("a"))
        assertEquals(Notice(setOf("a")), app.state.notice)
        app.look(t0 + 1, listOf("a", "b"))
        assertEquals(Notice(setOf("a", "b")), app.state.notice)
        // And back: all went on, and one of them stopped once more before anybody looked again.
        app.look(t0 + 2, listOf("b")).look(t0 + 3, listOf("a"))
        assertEquals(Notice(setOf("a")), app.state.notice)
        assertEquals(emptyList(), app.down)
        assertEquals(listOf(listOf("a"), listOf("a", "b"), listOf("a")), app.told.map { it.second })
    }

    @Test
    fun `one that stops a second time is told a second time`() {
        val app = App(0).look(t0, listOf("a")).look(t0 + 1, emptyList()).look(t0 + 2, listOf("a"))
        assertEquals(listOf(listOf("a"), listOf("a")), app.told.map { it.second })
    }

    @Test
    fun `what is on the screen is no news, then or later`() {
        val app = App(GATHER_MS).look(t0, listOf("a"), seen = setOf("a")).look(t0 + 500_000, listOf("a"))
        assertEquals(emptyList(), app.told)
        // Of two that wait to be told of, the one that is looked at is left out.
        app.look(t0 + 600_000, listOf("a", "b", "c"))
        app.look(t0 + 660_000, listOf("a", "b", "c"), seen = setOf("b"))
        assertEquals(listOf(listOf("a", "c")), app.told.map { it.second })
    }

    @Test
    fun `it knows of whom nothing was said yet`() {
        val app = App(GATHER_MS).look(t0, listOf("a"))
        assertEquals(setOf("a"), app.state.held.keys)
        app.look(t0 + GATHER_MS, listOf("a", "b"))
        assertEquals(emptySet(), app.state.held.keys)
        assertEquals(setOf("a", "b"), app.state.told)
    }

    // ------------------------------------------------------------ beside the server's push

    @Test
    fun `where pushes arrive the server has the first word`() {
        val app = App(PUSH_MS).look(t0, listOf("a", "b")).look(t0 + 90_000, listOf("a", "b"))
        assertEquals(emptyList(), app.told)
        // Its push does not say of whom it told: of all that are stopped at the next look.
        app.state = AccountStops.heardOfStops(app.state, session = null, nowMs = t0 + 90_000)
        app.look(t0 + 91_000, listOf("a", "b", "c")).look(t0 + 999_000, listOf("a", "b", "c"))
        assertEquals(emptyList(), app.told, "told twice")
        // It goes like one of our own.
        app.look(t0 + 1_000_000, listOf("c"))
        assertEquals(emptyList(), app.down)
        app.look(t0 + 1_000_001, emptyList())
        assertEquals(1, app.down.size)
    }

    /** The server waits ten minutes after its push. This phone must not be the one that rings in between. */
    @Test
    fun `what stops after a push waits for the next push`() {
        for (one in listOf(null, "a")) {
            val app = App(PUSH_MS, AccountStops.heardOfStops(State(), one, t0)).look(t0 + 1_000, listOf("a")).look(t0 + 30_000, listOf("a", "b"))
            app.look(t0 + AGAIN_MS + 30_000, listOf("a", "b"))
            assertEquals(emptyList(), app.told, "the next push is on its way")
            app.look(t0 + AGAIN_MS + PUSH_MS, listOf("a", "b"))
            assertEquals(listOf(listOf("a", "b")), app.told.map { it.second }, "none came")
        }
    }

    @Test
    fun `a push of one is told, whether this app knew of the stop yet or not`() {
        for (known in listOf(emptyList(), listOf("a"))) {
            val app = App(PUSH_MS).look(t0, known)
            app.state = AccountStops.heardOfStops(app.state, "a", t0 + 60_000)
            app.look(t0 + 61_000, listOf("a")).look(t0 + 9_999_000, listOf("a"))
            assertEquals(emptyList(), app.told, "$known")
            // It is about that one: others that are stopped do not keep it up.
            app.look(t0 + 10_000_000, listOf("b"))
            assertEquals(listOf(Notice(setOf("a"))), app.down, "$known")
        }
    }

    /** What a session's own hook said last stands beside its name in the digest, "idle" or "running", and is not about the stop. */
    @Test
    fun `a push of them stays up whatever the digest calls them`() = runTest {
        for (word in listOf("idle", "running", "attention")) for (one in listOf("a", null)) {
            val names = if (one != null) listOf("a") else listOf("a", "b")
            val states = """"a":"$word","b":"$word","c":"running""""
            val needs = names.joinToString(",") { """"$it":"account"""" }
            val app = App(PUSH_MS, AccountStops.heardOfStops(State(), one, t0))
            app.look(t0 + 1_000, stopped(states, needs)).look(t0 + 5_000_000, stopped(states, needs))
            assertEquals(0 to 0, app.down.size to app.told.size, "$names, called $word")
            app.look(t0 + 5_001_000, stopped(states, ""))
            assertEquals(listOf(names.toSet()), app.down.map { it.names }, "$names, called $word, and none is stopped any more")
        }
    }

    /** Whoever has the only one of them on the screen sees that it stopped, and no notice comes. The one that is up is about others. */
    @Test
    fun `a push that is withheld leaves the notice that is up alone`() {
        val app = App(waitMs = 0).look(t0, listOf("a", "b"))
        app.state = AccountStops.heardOfStops(app.state, "c", t0 + 60_000).copy(notice = app.state.notice)
        app.look(t0 + 61_000, listOf("a", "b", "c")).look(t0 + 62_000, listOf("a", "b"))
        assertEquals(emptyList(), app.down)
        assertEquals(listOf(listOf("a", "b")), app.told.map { it.second }, "seen, and told all the same")
    }

    @Test
    fun `a push that finds nobody stopped any more is taken down again`() {
        for (one in listOf(null, "a")) {
            val app = App(PUSH_MS, AccountStops.heardOfStops(State(), one, nowMs = t0)).look(t0, emptyList())
            assertEquals(1, app.down.size, "$one")
            assertEquals(State(toldAt = t0), app.state, "$one")
        }
    }

    @Test
    fun `without a push it tells by itself in the end`() {
        val app = App(PUSH_MS).look(t0, listOf("a", "b")).look(t0 + PUSH_MS, listOf("a", "b"))
        assertEquals(listOf(listOf("a", "b")), app.told.map { it.second })
        assertTrue(PUSH_MS > 2 * GATHER_MS, "the server's own minute, and time to arrive")
    }

    // ------------------------------------------------------------ clocks, and what is written down

    @Test
    fun `a clock that is set back holds nothing for ever`() {
        val app = App(GATHER_MS).look(t0, listOf("a")).look(t0 - 3_600_000, listOf("a"))
        assertEquals(1, app.told.size)
        // And back once more, after a notice.
        app.look(t0 - 7_200_000, listOf("a", "b")).look(t0 - 7_200_000 + GATHER_MS, listOf("a", "b"))
        assertEquals(listOf("a", "b"), app.told.last().second)
    }

    @Test
    fun `the wait is that of the first of them`() {
        val app = App(GATHER_MS).look(t0, listOf("a")).look(t0 + 45_000, listOf("a", "b"))
        assertEquals(15_000L, AccountStops.waitLeft(app.state, t0 + 45_000, GATHER_MS))
        assertEquals(0L, AccountStops.waitLeft(app.state, t0 + 100_000, GATHER_MS), "never less than none")
        assertNull(AccountStops.waitLeft(State(told = setOf("a")), t0, GATHER_MS))
    }

    @Test
    fun `it can be written down and read again`() {
        val state = State(held = mapOf("a" to t0), told = setOf("b", "c"), notice = Notice(setOf("b")), toldAt = t0 - 5)
        assertEquals(state, AccountStops.decode(AccountStops.encode(state)))
        for (none in listOf(null, "", "{", "[]", """{"held":{"a":"x"}}""")) assertEquals(State(), AccountStops.decode(none), "$none")
        assertEquals(State(told = setOf("a")), AccountStops.decode("""{"told":["a"],"later":1}"""), "what a newer version wrote as well")
    }

    // ------------------------------------------------------------ the server's own words

    @Test
    fun `one is told by its name, as the server tells it`() {
        assertEquals("build needs you", AccountStops.title(listOf("build")))
        assertEquals("Shop · tests needs you", AccountStops.title(listOf("shop-tests"), SessionProject(name = "Shop", role = "tests")))
        assertEquals(
            "Claude Code session build stopped: it could not go on with its sign-in. The last line of its conversation says what to do.",
            AccountStops.text(listOf("build")),
        )
    }

    @Test
    fun `several are counted, and ten of them are named`() {
        assertEquals("3 sessions need you", AccountStops.title(listOf("a", "b", "c")))
        assertEquals(
            "3 Claude Code sessions stopped: a, b, c. They could not go on with the sign-in they were started with. " +
                "The last line of each conversation says what to do.",
            AccountStops.text(listOf("a", "b", "c")),
        )
        val many = AccountStops.text((1..13).map { "s$it" })
        assertTrue(many.startsWith("13 Claude Code sessions stopped: s1, s2, s3, s4, s5, s6, s7, s8, s9, s10 and 3 more. They could not"), many)
    }

    /** A notification of the desktop's has room for so many characters and no more; what is over would cut the sentence that says what to do. */
    @Test
    fun `where there is less room fewer are named, and the rest is still counted`() {
        val names = (1..30).map { "a-long-name-$it" }
        val text = AccountStops.text(names, room = 200)
        assertTrue(text.length <= 200, "${text.length}: $text")
        assertTrue(text.startsWith("30 Claude Code sessions stopped: a-long-name-1") && " more. They could not go on" in text, text)
        assertTrue(text.endsWith("says what to do."), text)
        val named = Regex("""a-long-name-\d+""").findAll(text).count()
        assertTrue("and ${30 - named} more" in text, text)
        // Not one of the names has room: no colon with nothing behind it.
        val none = AccountStops.text(List(3) { "x".repeat(150) + it }, room = 200)
        assertTrue(none.startsWith("3 Claude Code sessions stopped. They could not"), none)
        assertFalse(":" in none, none)
    }

    /** Whoever counts who waits for their person asks for these too. */
    @Test
    fun `whoever stands stopped is among them whether somebody was told or not`() {
        assertEquals(setOf("a", "b", "c"), AccountStops.State(held = mapOf("c" to 5L), told = setOf("a", "b")).stopped)
        assertEquals(emptySet(), AccountStops.State().stopped)
    }
}
