package com.silencelen.huginn.desktop.notify

import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.Watch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Sessions that stop because the server's account changed: the desktop, which no push reaches, says it once for all of them, in
 * the server's words. Driven through digests as the server sends them, on a clock of the test's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StoppedNoticeTest {
    private class Shade : Notifier {
        override val name = "shade"
        override val supportsActions = true
        val up = LinkedHashMap<String, NotifyRequest>()
        val posted = mutableListOf<NotifyRequest>()
        /** What happens in the moment one is taken down. */
        var onWithdraw: () -> Unit = {}
        override fun post(request: NotifyRequest) { posted += request; up[request.key] = request }
        override fun withdraw(key: String) { up -= key; onWithdraw() }
    }

    /** @param hook what the digest says of one that is stopped, beside `needs` */
    private inner class Desk(private val test: TestScope, private val hook: String) {
        val shade = Shade()
        val nonces = ActivationNonces()
        var focused: NavTarget? = null
        var on = true
        val router = NotifyRouter(
            scope = test.backgroundScope, notifier = { shade }, fetchPrompt = { PanePrompt(question = "Go on in $it?", options = emptyList()) },
            enabled = { on }, focusedTarget = { focused }, nonces = nonces, now = { 1_790_000_000_000L + test.testScheduler.currentTime },
        )
        /** What the server sees: these stopped over their account, those ask something, the others work. */
        fun look(stopped: List<String> = emptyList(), asking: List<String> = emptyList(), working: List<String> = emptyList(), word: String? = "account") {
            router.onDigest(digest(stopped, asking, working, word))
            test.runCurrent()
        }
        fun digest(stopped: List<String> = emptyList(), asking: List<String> = emptyList(), working: List<String> = emptyList(), word: String? = "account"): Watch {
            val states = stopped.associateWith { hook } + asking.associateWith { "attention" } + working.associateWith { "running" }
            fun json(m: Map<String, String>) = m.entries.joinToString(",", "{", "}") { (k, v) -> "${JsonPrimitive(k)}:${JsonPrimitive(v)}" }
            val needs = if (word == null) "" else ""","needs":${json(stopped.associateWith { word })}"""
            return Json { ignoreUnknownKeys = true }.decodeFromString(Watch.serializer(), """{"hash":"${states.hashCode()}","sessions":${json(states)}$needs}""")
        }
        fun later(ms: Long) { test.advanceTimeBy(ms); test.runCurrent() }
        val titles get() = shade.up.values.map { it.title }
    }

    /**
     * In every shape that a digest has: such a session keeps the word its hook said last, "idle" or "running", and only
     * `needs` names it; a server from before that says "attention" there as well.
     */
    private fun desk(vararg hooks: String = arrayOf("idle", "running", "attention"), body: Desk.() -> Unit) =
        hooks.forEach { hook -> runTest { Desk(this, hook).body() } }

    @Test
    fun `thirty sessions that stop one after the other are one notice`() = desk {
        val names = (1..30).map { "s$it" }
        look(working = names)
        for (i in 1..30) {
            look(stopped = names.take(i), working = names.drop(i))
            assertTrue(shade.up.size <= 1, "$i stopped: $titles")
            later(10_000)
        }
        later(600_000)
        assertEquals(listOf("30 sessions need you"), titles)
        assertEquals(NavTarget.SESSION_LIST.key, shade.up.keys.single())
        assertEquals(2, shade.posted.size, "after a minute, and ten minutes after that: the last one stopped in the fifth")
        assertTrue(shade.posted.none { it.title.startsWith("s") }, "each by itself: ${shade.posted.map { it.title }}")
        // The same digest again, however often.
        look(stopped = names)
        later(600_000)
        assertEquals(listOf("30 sessions need you"), titles)
        assertEquals(2, shade.posted.size)
    }

    @Test
    fun `it says what the server says`() = desk {
        look(working = listOf("build", "docs", "web"))
        look(stopped = listOf("build", "docs"), working = listOf("web"))
        later(60_000)
        val told = shade.up.values.single()
        assertEquals("2 sessions need you", told.title)
        assertEquals(
            "2 Claude Code sessions stopped: build, docs. They could not go on with the sign-in they were started with. " +
                "The last line of each conversation says what to do.",
            told.body,
        )
        assertTrue(told.urgent, "it waits for somebody")
        assertEquals(emptyList(), told.options)
        assertEquals(emptyList(), told.actions)
    }

    @Test
    fun `one alone is told by its name and opens it`() = desk {
        look(working = listOf("build", "docs"))
        look(stopped = listOf("build"), working = listOf("docs"))
        later(60_000)
        val told = shade.up.values.single()
        assertEquals("build needs you", told.title)
        assertEquals(
            "Claude Code session build stopped: it could not go on with its sign-in. The last line of its conversation says what to do.",
            told.body,
        )
        assertEquals(NavTarget(TargetKind.SESSIONS, "build"), told.target)
        assertEquals(told.target.key, told.key, "opening the session takes it down, like its question")
        assertEquals(emptyList(), told.options, "nothing to answer yet")
    }

    @Test
    fun `it comes a minute after the first of them, and needs no other digest for that`() = desk {
        look(working = listOf("a", "b"))
        look(stopped = listOf("a"), working = listOf("b"))
        later(30_000)
        look(stopped = listOf("a", "b"))
        later(29_999)
        assertEquals(emptyList(), titles)
        later(1)
        assertEquals(listOf("2 sessions need you"), titles)
    }

    @Test
    fun `one that is joined by others leaves its place to the notice of all`() = desk {
        look(working = listOf("a", "b", "c"))
        look(stopped = listOf("a"), working = listOf("b", "c"))
        later(60_000)
        assertEquals(listOf("a needs you"), titles)
        look(stopped = listOf("a", "b", "c"))
        later(599_999)
        assertEquals(listOf("a needs you"), titles, "ten minutes after the last one, as the server does it")
        later(1)
        assertEquals(listOf("3 sessions need you"), titles)
    }

    @Test
    fun `it goes when none of them is stopped any more`() = desk {
        look(working = listOf("a", "b"))
        look(stopped = listOf("a", "b"))
        later(60_000)
        look(stopped = listOf("b"), working = listOf("a"))
        assertEquals(1, shade.up.size)
        look(working = listOf("a", "b"))
        assertEquals(emptyList(), titles)
        later(120_000)
        assertEquals(1, shade.posted.size)
    }

    /** The message that brought it up can be another session's: a question is news, as from any session. */
    @Test
    fun `the question of one that was told of is told as well`() = desk {
        look(working = listOf("a", "b"))
        look(stopped = listOf("a", "b"))
        later(60_000)
        look(stopped = listOf("b"), asking = listOf("a"))
        assertEquals(setOf("2 sessions need you", "a needs you"), titles.toSet(), "beside the notice that b is still in")
        assertEquals("Go on in a?", shade.up.values.last().body)
        look(asking = listOf("a", "b"))
        assertEquals(listOf("a needs you", "b needs you"), titles)
        // Once, however often anybody looks.
        look(asking = listOf("a", "b"))
        later(600_000)
        assertEquals(3, shade.posted.size, "${shade.posted.map { it.title }}")
    }

    /** One alone was told of where its question is filed now: the one takes the place of the other. */
    @Test
    fun `the question of the only one of them takes the place of its notice`() = desk {
        look(working = listOf("a"))
        look(stopped = listOf("a"))
        later(60_000)
        assertTrue(shade.up.values.single().body.startsWith("Claude Code session a stopped"), shade.up.values.single().body)
        look(asking = listOf("a"))
        assertEquals(listOf("Go on in a?"), shade.up.values.map { it.body })
        look(working = listOf("a"))
        assertEquals(emptyList(), titles)
    }

    @Test
    fun `whoever has it on the screen in front sees its question there`() = desk {
        look(working = listOf("a"))
        look(stopped = listOf("a"))
        later(60_000)
        focused = NavTarget(TargetKind.SESSIONS, "a")
        look(asking = listOf("a"))
        assertEquals(emptyList(), titles)
        focused = null
        look(asking = listOf("a"))
        assertEquals(emptyList(), titles, "seen is seen")
    }

    /** The look after that minute has no digest of its own, and one can come while it posts: what that one ends must not come up after it. */
    @Test
    fun `one that is over while it is on its way to the screen does not stay there`() = desk {
        look(working = listOf("a", "b"))
        look(stopped = listOf("a"), working = listOf("b"))
        later(60_000)
        look(stopped = listOf("a", "b"))
        // The notice of both takes the place of the first one: in that moment they go on.
        shade.onWithdraw = { shade.onWithdraw = {}; router.onDigest(digest(working = listOf("a", "b"))) }
        later(600_000)
        assertEquals(emptyList(), titles)
    }

    @Test
    fun `one that goes on before it is told is not told`() = desk {
        look(working = listOf("a"))
        look(stopped = listOf("a"))
        later(30_000)
        look(working = listOf("a"))
        later(600_000)
        assertEquals(emptyList(), shade.posted.map { it.title })
    }

    @Test
    fun `a session that asks something is told at once, as ever, beside them`() = desk {
        look(working = listOf("a", "b", "c"))
        look(stopped = listOf("a"), asking = listOf("c"), working = listOf("b"))
        assertEquals(listOf("c needs you"), titles)
        assertEquals("Go on in c?", shade.up.values.single().body)
        // The question of one whose stop nobody was told of is news.
        look(asking = listOf("a", "c"), working = listOf("b"))
        assertEquals(listOf("c needs you", "a needs you"), titles)
        assertEquals("Go on in a?", shade.up.values.last().body)
    }

    /** Its question was up, and answered, and then it stopped, all between two digests: the old question's answers must not stand there. */
    @Test
    fun `an older question of the same session goes`() = desk {
        look(working = listOf("a"))
        look(asking = listOf("a"))
        assertEquals("Go on in a?", shade.up.values.single().body)
        look(stopped = listOf("a"))
        assertEquals(emptyList(), titles)
        later(60_000)
        assertTrue(shade.up.values.single().body.startsWith("Claude Code session a stopped"), shade.up.values.single().body)
    }

    @Test
    fun `an older server and a newer word are as before`() = desk("attention") {
        look(working = listOf("a", "b"), word = null)
        look(stopped = listOf("a", "b"), word = null)
        assertEquals(listOf("a needs you", "b needs you"), titles)
        look(working = listOf("a", "b"))
        look(stopped = listOf("a", "b"), word = "a newer word")
        assertEquals(listOf("a needs you", "b needs you"), titles)
    }

    /** The server keeps its reasons out of the state so that apps which do not know them stay quiet: this one does not know this one. */
    @Test
    fun `a newer word beside another state rings for nobody`() = desk("idle", "running") {
        look(working = listOf("a", "b"))
        look(stopped = listOf("a", "b"), word = "a newer word")
        later(600_000)
        assertEquals(emptyList(), shade.posted.map { it.title })
    }

    @Test
    fun `what was stopped before this app came up is no news`() = desk {
        look(stopped = listOf("a", "b"), working = listOf("c"))
        later(600_000)
        assertEquals(emptyList(), shade.posted.map { it.title })
    }

    @Test
    fun `the one on the screen in front is not told, and the switch is heard`() = desk {
        look(working = listOf("a", "b"))
        focused = NavTarget(TargetKind.SESSIONS, "a")
        look(stopped = listOf("a"), working = listOf("b"))
        later(600_000)
        assertEquals(emptyList(), shade.posted.map { it.title })
        focused = null
        look(stopped = listOf("a"), working = listOf("b"))
        later(600_000)
        assertEquals(emptyList(), shade.posted.map { it.title }, "seen is seen")
        // Told, and then switched off: it still goes when it is over.
        look(stopped = listOf("a", "b"))
        later(60_000)
        assertEquals(1, shade.up.size)
        on = false
        look(working = listOf("a", "b"))
        assertEquals(0, shade.up.size)
        look(stopped = listOf("a", "b"))
        later(600_000)
        on = true
        look(stopped = listOf("a", "b"))
        later(600_000)
        assertEquals(emptyList(), titles, "no burst about what was while it was off")
    }

    @Test
    fun `a click on it leads to the list of sessions, and takes it down`() = desk {
        look(working = listOf("a", "b"))
        look(stopped = listOf("a", "b"))
        later(60_000)
        val told = shade.up.values.single()
        val step = assertIs<ActivationStep.Navigate>(Activations.resolve(Activations.openUrl(told.target, told.nonce), nonces))
        assertEquals(ActivationStep.Navigate(NavTarget.SESSION_LIST, acknowledge = true), step)
        router.acknowledge(step.target)
        assertEquals(emptyList(), titles)
        // Anything on the machine can fire a link: without the notice's own mark it opens the list and takes nothing down.
        look(working = listOf("a", "b"))
        look(stopped = listOf("a", "b"))
        later(600_000)
        assertEquals(ActivationStep.Navigate(NavTarget.SESSION_LIST), Activations.resolve(Activations.openUrl(NavTarget.SESSION_LIST), nonces))
        assertEquals(1, shade.up.size)
        // No session can have that place: a tmux name has no colon.
        assertTrue(":" in NavTarget.SESSION_LIST.id)
        assertFalse(NavTarget.SESSION_LIST == NavTarget.SETUP_TEST)
    }

    /** A toast draws 200 characters of its text, and the end of this one says what to do. */
    @Test
    fun `the whole of it has room on a toast`() = desk {
        val names = (1..25).map { "release-evidence-and-tooling-$it" }
        look(working = names)
        look(stopped = names)
        later(60_000)
        val told = shade.up.values.single()
        assertTrue(told.body.length <= 200, "${told.body.length}: ${told.body}")
        assertTrue(told.body.startsWith("25 Claude Code sessions stopped"), told.body)
        assertTrue(told.body.endsWith("says what to do."), told.body)
    }
}
