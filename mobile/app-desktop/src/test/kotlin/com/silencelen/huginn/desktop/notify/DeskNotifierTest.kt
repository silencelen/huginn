package com.silencelen.huginn.desktop.notify

import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskCalls
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the app has to say, told by the buddy or by the computer's own notifications: never by both, and never by nobody. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskNotifierTest {
    private class World(private val scope: TestScope) {
        val time get() = scope.testScheduler.currentTime
        val stands = MutableStateFlow(true)
        val telling = MutableStateFlow<Boolean?>(null)
        val keeps = MutableStateFlow(false)
        val nonces = ActivationNonces(now = { scope.testScheduler.currentTime })
        val calls = DeskCalls { scope.testScheduler.currentTime }
        val did = mutableListOf<String>()
        val up = linkedMapOf<String, NotifyRequest>()
        var buttons = true
        val desk = DeskNotifier(object : Notifier {
            override val name = "toast"
            override val supportsActions get() = buttons
            override fun post(request: NotifyRequest) { did += "+${request.key}${if (request.urgent && !request.quiet) "!" else ""}"; up[request.key] = request }
            override fun withdraw(key: String) { if (up.remove(key) != null) did += "-$key" }
        }, calls, stands, telling, nonces, keeps, beside = { it.run() })

        fun asks(who: String, options: Int = 2): NotifyRequest {
            val key = NavTarget(TargetKind.SESSIONS, who).key
            val offered = (1..options).map { AnswerOption(it, "Way $it") }
            return post(
                NotifyRequest(key, "$who needs you", "Shall I?", urgent = true, NavTarget(TargetKind.SESSIONS, who), offered, fingerprint = "print of $who"),
                if (options == 0) ActivationNonces.Grant.Notice else ActivationNonces.Grant.Answer(who, "print of $who", offered.take(MAX_ANSWER_BUTTONS).map { it.number }.toSet()),
            )
        }
        fun news(chat: String) = post(NotifyRequest("chat:$chat", chat, "huginn has answered", urgent = false, NavTarget(TargetKind.CHATS, chat)), ActivationNonces.Grant.Notice)
        private fun post(of: NotifyRequest, grant: ActivationNonces.Grant) = of.copy(nonce = nonces.issue(of.key, grant, of.target)).also(desk::post)

        /** What was done since this was last asked. */
        fun since(): List<String> = did.toList().also { did.clear() }
    }

    private fun world(test: suspend TestScope.(World) -> Unit) = runTest {
        val w = World(this)
        backgroundScope.launch { w.desk.live() }
        runCurrent()
        test(w)
    }

    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }
    private fun TestScope.soon() = pass(DeskNotifier.SETTLE_MS + 1)
    private fun World.told(): DeskCall = calls.due().first()
    private fun World.step(answer: String?, of: DeskCall = told()) = Activations.resolve(desk.link(of, answer), nonces)

    @Test
    fun `while the buddy tells it there is no other notification, and none is left when it is over`() = world { w ->
        w.asks("website")
        w.telling.value = true
        pass(60_000)
        assertEquals(listOf(), w.since())
        w.desk.withdraw("sess:website")
        assertEquals(setOf(), w.calls.keys)
        pass(60_000)
        assertEquals(listOf(), w.since())
    }

    @Test
    fun `it is known which session or which chat it is about, if it is about one`() = world { w ->
        w.telling.value = true
        fun of(): Pair<String?, String?> = w.told().let { it.session to it.chat }
        w.asks("website"); assertEquals("website" to null, of()); w.desk.withdraw("sess:website")
        w.news("rome"); assertEquals(null to "rome", of()); w.desk.withdraw("chat:rome")
        w.desk.post(NotifyRequest("sess:stopped", "3 sessions need you", "website, photos, recipes", urgent = true, NavTarget.SESSION_LIST)); assertEquals(null to null, of())
    }

    @Test
    fun `while nobody is there what has happened is kept for whoever comes back, and only whoever waits is told of`() = world { w ->
        w.telling.value = false
        w.keeps.value = true
        w.news("rome")
        w.asks("website")
        soon()
        w.news("oslo")
        pass(60 * 60_000)
        assertEquals(listOf("+sess:website!"), w.since())
        assertEquals(setOf("sess:website", "chat:rome", "chat:oslo"), w.calls.keys)
        w.telling.value = true
        w.keeps.value = false
        soon()
        assertEquals(listOf("-sess:website"), w.since())
        assertEquals(3, w.calls.each().size)
        // Back, but at a film: then all of it is told as ever.
        w.keeps.value = true
        w.telling.value = false
        soon()
        w.keeps.value = false
        soon()
        assertEquals(listOf("+sess:website!", "+${DeskCalls.NEWS}"), w.since().sortedByDescending { "website" in it })
        assertEquals(setOf("sess:website"), w.calls.keys)
    }

    @Test
    fun `where all of it is to be seen at once the question of each is read, and else only of the next one`() = world { w ->
        w.telling.value = true
        val read = mutableListOf<String>()
        backgroundScope.launch { w.desk.unread.collect { read += it } }
        fun unread(who: String) = w.desk.post(NotifyRequest(NavTarget(TargetKind.SESSIONS, who).key, "$who needs you", "Waiting for your answer", urgent = true, NavTarget(TargetKind.SESSIONS, who), unread = true))
        for (who in listOf("website", "photos", "recipes")) unread(who)
        pass(1_000)
        assertEquals(listOf("website"), read)
        w.asks("website")
        w.calls.laidOut.value = true
        pass(1_000)
        assertEquals(listOf("website", "photos", "recipes"), read)
    }

    @Test
    fun `where it does not stand in for them all goes where it went without it`() = world { w ->
        w.stands.value = false
        w.asks("website")
        w.news("rome")
        assertEquals(listOf("+sess:website!", "+chat:rome"), w.since())
        assertEquals(setOf(), w.calls.keys)
        w.buttons = false
        assertEquals(false, w.desk.supportsActions)
        w.stands.value = true
        assertEquals(true, w.desk.supportsActions)
    }

    @Test
    fun `where it cannot come there is one for all who wait, and it goes as the buddy comes`() = world { w ->
        w.telling.value = false
        w.asks("website")
        soon()
        assertEquals(listOf("+sess:website!"), w.since())
        assertEquals(2, w.up.getValue("sess:website").options.size)
        w.asks("photos")
        w.asks("recipes")
        soon()
        assertEquals(listOf("-sess:website", "+${DeskNotifier.ALL}!"), w.since())
        w.up.values.single().let {
            assertEquals("3 need you" to "website, photos, recipes", it.title to it.body)
            assertEquals(NavTarget.SESSION_LIST, it.target)
        }
        w.telling.value = true
        soon()
        assertEquals(listOf("-${DeskNotifier.ALL}"), w.since())
        assertEquals(3, w.calls.keys.size, "it tells them still")
    }

    @Test
    fun `somebody more is heard, and somebody less is not`() = world { w ->
        w.telling.value = false
        w.asks("website"); w.asks("photos"); w.asks("recipes")
        soon()
        assertEquals(listOf("+${DeskNotifier.ALL}!"), w.since())
        w.desk.withdraw("sess:photos")
        soon()
        assertEquals(listOf("+${DeskNotifier.ALL}"), w.since())
        w.desk.withdraw("sess:website")
        soon()
        assertEquals(listOf("-${DeskNotifier.ALL}", "+sess:recipes"), w.since())
        // It is a question all the same: it stays for as long as that waits, and can be answered.
        val still = w.up.getValue("sess:recipes")
        assertEquals(Triple(true, true, 2), Triple(still.urgent, still.quiet, still.options.size))
        assertTrue(listOf("scenario=\"reminder\"", "<audio silent=\"true\"/>").all { it in WindowsToastNotifier.attentionXml(still) })
        w.desk.withdraw("sess:recipes")
        soon()
        assertEquals(listOf("-sess:recipes"), w.since())
        assertEquals(mapOf(), w.up)
    }

    @Test
    fun `it has a while to look whether it can come, and nobody waits for longer than that`() = world { w ->
        w.asks("website")
        pass(DeskNotifier.WAIT_MS - 1)
        assertEquals(listOf(), w.since())
        pass(2)
        assertEquals(listOf("+sess:website!"), w.since())
    }

    @Test
    fun `news it cannot tell is one quiet notification and is over with that`() = world { w ->
        w.telling.value = false
        w.news("rome")
        soon()
        assertEquals(listOf("+chat:rome"), w.since())
        w.telling.value = null
        w.news("oslo"); w.news("bern")
        pass(DeskNotifier.WAIT_MS + 1)
        assertEquals(listOf("+${DeskCalls.NEWS}"), w.since())
        assertEquals("2 things have happened" to "oslo, bern", w.up.getValue(DeskCalls.NEWS).run { title to body })
        assertEquals(setOf(), w.calls.keys)
        w.telling.value = true
        soon()
        assertEquals(setOf("chat:rome", DeskCalls.NEWS), w.up.keys, "that was all there was to say, and it stays where it is")
    }

    @Test
    fun `when it does not stand in any more, what it had still to tell is told by the others`() = world { w ->
        w.asks("website"); w.asks("photos")
        w.telling.value = true
        soon()
        w.calls.later()
        w.asks("recipes")
        w.stands.value = false
        soon()
        assertEquals(listOf("+sess:recipes!"), w.since())
        pass(DeskCalls.LATER_MS)
        assertEquals(listOf("-sess:recipes", "+${DeskNotifier.ALL}!"), w.since())
        // Somebody else says from now on what there is, and these are over all the same.
        for (who in listOf("website", "photos", "recipes", "nobody")) w.desk.leaves.withdraw("sess:$who")
        w.desk.leaves.post(NotifyRequest("sess:x", "x", "", urgent = true, NavTarget(TargetKind.SESSIONS, "x")))
        soon()
        assertEquals(mapOf(), w.up)
        assertEquals(setOf(), w.calls.keys)
    }

    @Test
    fun `an answer acts, also a long time after it was asked, and once`() = world { w ->
        val asked = w.asks("website", options = 4)
        val call = w.told()
        assertEquals(listOf("Way 1", "Way 2", "Way 3") to true, call.answers.map { it.words } to call.more)
        pass(60 * 60_000)
        assertEquals(ActivationStep.Answer("website", 2, "print of website"), w.step(call.answers[1].id, call))
        assertNull(w.desk.link(call, call.answers[1].id), "it is over")
        assertEquals(setOf(), w.calls.keys)
        // The nonce it had at first is worth nothing: anybody may have seen that by now.
        assertIs<ActivationStep.Navigate>(Activations.resolve(Activations.answerUrl("website", 1, "print of website", asked.nonce!!), w.nonces))
    }

    @Test
    fun `a press on the question that is shown never answers another one`() = world { w ->
        fun asks(what: String) = NotifyRequest(
            "sess:x", "x needs you", "Do you want to proceed?", urgent = true, NavTarget(TargetKind.SESSIONS, "x"), listOf(AnswerOption(1, "Yes"), AnswerOption(2, "No")), "print of $what", about = what,
            nonce = w.nonces.issue("sess:x", ActivationNonces.Grant.Answer("x", "print of $what", setOf(1, 2)), NavTarget(TargetKind.SESSIONS, "x")),
        ).also(w.desk::post)
        for (next in listOf("rm -rf build", "ls")) {
            asks("ls")
            val shown = w.told()
            assertEquals("ls" to "Do you want to proceed?", shown.about to shown.words)
            // Answered in the terminal, and it asks the next thing before the bubbles are gone: perhaps the very same once more.
            w.desk.withdraw("sess:x")
            asks(next)
            assertNull(w.desk.link(shown, shown.answers[0].id), next)
            assertEquals(setOf("sess:x"), w.calls.keys, "that one is still to be told")
            assertEquals(ActivationStep.Answer("x", 1, "print of $next"), w.step(w.told().answers[0].id))
        }
        // Said once more while it is told it is still the same.
        asks("ls")
        val shown = w.told()
        asks("ls")
        assertEquals(shown, w.told())
        assertEquals(ActivationStep.Answer("x", 1, "print of ls"), w.step(shown.answers[0].id, shown))
        // And whoever wants to see it sees what is there now.
        asks("ls")
        val last = w.told()
        w.desk.withdraw("sess:x")
        asks("rm -rf build")
        assertEquals(ActivationStep.Navigate(NavTarget(TargetKind.SESSIONS, "x"), acknowledge = true), w.step(null, last))
    }

    @Test
    fun `there is no yes to something of which only a part can be shown`() = world { w ->
        val it = w.asks("website")
        w.desk.post(it.copy(about = "echo a\n… +40 lines", partly = true))
        assertEquals(listOf(), w.told().answers)
        assertEquals("echo a\n… +40 lines", w.told().about)
        assertEquals(false, w.told().more, "there is nothing more that can be said here")
    }

    @Test
    fun `an ordinary notification says what a question is about as well`() = world { w ->
        w.stands.value = false
        val it = w.asks("website").copy(body = "Do you want to proceed?", about = "Bash command\nEmpty it\n\nrm -rf build")
        w.desk.post(it)
        assertEquals("Bash command\nEmpty it\nrm -rf build\nDo you want to proceed?", w.up.getValue("sess:website").body)
        w.stands.value = true
        w.telling.value = false
        w.desk.withdraw("sess:website")
        w.desk.post(it)
        soon()
        assertEquals("Bash command\nEmpty it\nrm -rf build\nDo you want to proceed?", w.up.getValue("sess:website").body)
    }

    @Test
    fun `an ordinary notification has the answers only where it has room for all of the question`() = world { w ->
        w.stands.value = false
        val it = w.asks("website").copy(body = "Do you want to proceed?", about = "npm test")
        w.desk.post(it)
        assertEquals("npm test\nDo you want to proceed?" to it.options, w.up.getValue("sess:website").run { body to options })
        // Four rows with something on them, and not one more.
        w.desk.post(it.copy(about = "Bash command\nTidy up\n\nrm -rf build"))
        assertEquals("Bash command\nTidy up\nrm -rf build\nDo you want to proceed?" to it.options, w.up.getValue("sess:website").run { body to options })
        w.desk.post(it.copy(about = "Bash command\nTidy up\n\n# look first\nrm -rf build"))
        assertEquals("Bash command\nTidy up\n# look first\nrm -rf build\nDo you want to proceed?" to listOf(), w.up.getValue("sess:website").run { body to options })
        w.desk.post(it.copy(about = "npm test\n" + "x".repeat(NotifyRouter.BODY_ROOM)))
        assertEquals(true to listOf(), w.up.getValue("sess:website").run { body.endsWith("…\nDo you want to proceed?") to options })
        w.desk.post(it.copy(partly = true))
        assertEquals("npm test\nDo you want to proceed?" to listOf(), w.up.getValue("sess:website").run { body to options })
        w.desk.post(it.copy(about = "", body = "How shall I go on?\nClean: " + "y".repeat(NotifyRouter.BODY_ROOM)))
        assertEquals(NotifyRouter.BODY_ROOM to listOf(), w.up.getValue("sess:website").run { body.length to options })
    }

    private val AnswerOption.stands get() = "$number. $label"

    @Test
    fun `an ordinary notification has as many rows as it has, and a button as much as stands on it`() = world { w ->
        w.stands.value = false
        val it = w.asks("website", options = 4)
        fun shows(of: NotifyRequest) = w.desk.post(of).let { w.up.getValue("sess:website") }.let { r -> r.options.map { it.stands } to r.actions.map { it.label } }
        // Four short rows and the question are one too many, and it is the last one that nobody would see.
        val means = listOf("Keep: Leaves them", "Move: To the other disk", "Pack: Into one file", "Clean: Deletes all of them")
        assertEquals(listOf<String>() to listOf("Show me"), shows(it.copy(body = (listOf("What about the old backups?") + means).joinToString("\n"))))
        assertEquals(listOf("1. Way 1", "2. Way 2", "3. Way 3") to listOf("Show me"), shows(it.copy(body = (listOf("What about them?") + means.take(3)).joinToString("\n"))), "there is a fourth one")
        // An answer that goes on where its button ends is not offered; the others are.
        val ways = listOf("Yes", "Yes, and always allow access to /tmp/work/site from this project", "No").mapIndexed { n, says -> AnswerOption(n + 1, says) }
        assertEquals(listOf("1. Yes", "3. No") to listOf("Show me"), shows(it.copy(options = ways)))
        assertEquals(listOf("1. Yes", "3. No") to listOf(), shows(it.copy(options = ways - ways[1])))
        val room = "x".repeat(ANSWER_ROOM - 3)
        assertEquals(listOf("1. $room") to listOf(), shows(it.copy(options = listOf(AnswerOption(1, room)))))
        assertTrue("content=\"1. $room\"" in WindowsToastNotifier.attentionXml(w.up.getValue("sess:website")))
    }

    /** Windows leaves it on the screen only while there is a button on it. */
    @Test
    fun `whatever waits has a button on it, and that is the way there`() = world { w ->
        w.telling.value = false
        fun buttons(key: String) = Regex("<action [^>]*arguments=\"([^\"]*)\"").findAll(WindowsToastNotifier.attentionXml(w.up.getValue(key))).map { it.groupValues[1].replace("&amp;", "&") }.toList()
        w.desk.post(w.asks("website").copy(partly = true))
        soon()
        val there = NavTarget(TargetKind.SESSIONS, "website")
        assertEquals(listOf<ActivationStep>(ActivationStep.Navigate(there, acknowledge = true)), buttons("sess:website").map { Activations.resolve(it, w.nonces) })
        w.asks("photos")
        soon()
        assertEquals(listOf<ActivationStep>(ActivationStep.Navigate(NavTarget.SESSION_LIST, acknowledge = true)), buttons(DeskNotifier.ALL).map { Activations.resolve(it, w.nonces) })
        // What has happened goes by itself.
        w.stands.value = false
        w.news("rome")
        assertEquals(listOf(), w.up.getValue("chat:rome").actions)
        // And where there are no buttons there is none to be asked for.
        w.buttons = false
        w.asks("recipes")
        assertEquals(listOf(), w.up.getValue("sess:recipes").actions)
    }

    @Test
    fun `a question into which somebody types in the terminal is still that question`() = world { w ->
        val target = NavTarget(TargetKind.SESSIONS, "x")
        w.telling.value = true
        fun asks(print: String, last: String, about: String = "The plan"): DeskCall {
            val ways = listOf("Yes", "No", last).mapIndexed { n, says -> AnswerOption(n + 1, says) }
            w.desk.post(NotifyRequest("sess:x", "x needs you", "Shall I?", urgent = true, target, ways, print, about = about, nonce = w.nonces.issue("sess:x", ActivationNonces.Grant.Answer("x", print, setOf(1, 2, 3)), target)))
            return w.told()
        }
        val shown = asks("p0", "Tell it what to change")
        assertEquals(shown, asks("p1", "Tell it what to change"), "the words are somewhere where nobody sees them here")
        assertEquals(listOf(shown, shown), listOf("m", "make it").mapIndexed { n, typed -> asks("p${n + 2}", typed) })
        // A number would be typed there, too: whoever presses sees the session, and answers there.
        assertEquals(ActivationStep.Navigate(target, acknowledge = true), w.step(shown.answers[0].id, shown))
        // They have taken it all back.
        asks("p0", "Tell it what to change")
        asks("p1", "make it")
        val again = asks("p0", "Tell it what to change")
        assertEquals(ActivationStep.Answer("x", 1, "p0"), w.step(again.answers[0].id, again))
        // Where the buddy has to go meanwhile, what is left in its place says so, too.
        asks("p0", "Tell it what to change")
        asks("p1", "make it")
        w.telling.value = false
        soon()
        assertEquals(listOf<String>() to listOf("Show me"), w.up.getValue("sess:x").run { options.map { it.label } to actions.map { it.label } })
        w.telling.value = true
        soon()
        // The next plan is another one, also with that in it.
        val one = asks("p0", "Tell it what to change")
        assertTrue(one.nth != asks("q0", "make it", about = "Another plan").nth)
    }

    @Test
    fun `on Linux what stays without a sound stays`() {
        val sent = mutableListOf<List<String>>()
        val by = LibnotifyNotifier(canClose = false) { cmd, _ -> sent += cmd; "1" }
        for (quiet in listOf(false, true)) by.post(NotifyRequest("k", "x", "?", urgent = true, NavTarget.SESSION_LIST, quiet = quiet))
        assertEquals(listOf(true, true), sent.map { "--urgency=critical" in it && "--expire-time=0" in it })
        assertEquals(listOf(false, true), sent.map { "--hint=string:suppress-sound:true" in it })
    }

    @Test
    fun `on Linux a command is shown letter by letter`() {
        val sent = mutableListOf<List<String>>()
        LibnotifyNotifier(canClose = false) { cmd, _ -> sent += cmd; "1" }.post(NotifyRequest("k", "x & y", "printf 'a\\n' > <file> && ls", urgent = true, NavTarget.SESSION_LIST))
        assertEquals(listOf("x & y", "printf 'a\\\\n' &gt; &lt;file&gt; &amp;&amp; ls"), sent.single().takeLast(2))
    }

    @Test
    fun `what the first way of notifying does not get up is not lost`() = runTest {
        val balloons = mutableListOf<String>()
        val balloon = object : Notifier { override val name = "balloon"; override fun post(request: NotifyRequest) { balloons += request.title }; override fun withdraw(key: String) = Unit }
        val toast = object : Notifier { var bad = false; override val name = "toast"; override val healthy get() = !bad; override fun post(request: NotifyRequest) { bad = true }; override fun withdraw(key: String) = Unit }
        val calls = DeskCalls { testScheduler.currentTime }
        val desk = DeskNotifier(FallbackNotifier(toast, balloon), calls, MutableStateFlow(true), MutableStateFlow(false), ActivationNonces(now = { testScheduler.currentTime }), beside = { it.run() })
        backgroundScope.launch { desk.live() }
        for (who in listOf("a", "b", "c")) desk.post(NotifyRequest("sess:$who", "$who needs you", "Shall I?", urgent = true, NavTarget(TargetKind.SESSIONS, who)))
        pass(60 * 60_000)
        assertEquals(listOf("3 need you"), balloons)
    }

    @Test
    fun `nobody waits for a notification that hangs, and what is over is taken down after it`() {
        val hangs = CountDownLatch(1)
        val did = Collections.synchronizedList(mutableListOf<String>())
        val slow = object : Notifier {
            override val name = "slow"
            override fun post(request: NotifyRequest) { hangs.await(20, TimeUnit.SECONDS); did += "+${request.key}" }
            override fun withdraw(key: String) { did += "-$key" }
        }
        val desk = DeskNotifier(slow, DeskCalls { 0 }, MutableStateFlow(false), MutableStateFlow(false), ActivationNonces())
        val from = System.nanoTime()
        desk.post(NotifyRequest("sess:a", "a needs you", "Shall I?", urgent = true, NavTarget(TargetKind.SESSIONS, "a")))
        desk.withdraw("sess:a")
        assertTrue(System.nanoTime() - from < 5_000_000_000)
        assertEquals(listOf(), did.toList())
        hangs.countDown()
        val end = System.nanoTime() + 10_000_000_000
        while (did.size < 2 && System.nanoTime() < end) Thread.sleep(10)
        assertEquals(listOf("+sess:a", "-sess:a"), did.toList())
    }

    @Test
    fun `a question that nobody has read is read when its turn comes`() = world { w ->
        val read = mutableListOf<String>()
        backgroundScope.launch { w.desk.unread.collect { read += it } }
        w.telling.value = true
        fun asks(who: String) = NotifyRequest("sess:$who", "$who needs you", "Waiting for your answer", urgent = true, NavTarget(TargetKind.SESSIONS, who), unread = true).also(w.desk::post)
        val first = asks("a")
        pass(10)
        asks("b"); asks("c")
        pass(10)
        assertEquals(listOf("a"), read)
        w.desk.post(first.copy(body = "Shall I?", unread = false))
        pass(10)
        assertEquals("Shall I?" to listOf("a"), w.told().words to read)
        w.desk.withdraw("sess:a")
        pass(10)
        assertEquals(listOf("a", "b"), read)
    }

    @Test
    fun `it is still the same question only where nobody has read it, or could for no more than a moment`() {
        fun World.waits(print: String?, unread: Boolean = false) = desk.post(
            NotifyRequest("sess:website", "website needs you", if (print == null) "Waiting for your answer" else "Shall I?", urgent = true, NavTarget(TargetKind.SESSIONS, "website"), fingerprint = print, unread = unread),
        )
        // Whether anybody had tried to read it, how long after that it is read, and whether it is the same one then.
        for ((unread, ms, same) in listOf(Triple(false, 50_000L, true), Triple(false, 70_000L, false), Triple(true, 10 * 60_000L, true))) world { w ->
            w.waits(null, unread)
            val first = w.told().nth
            pass(ms)
            w.waits("print")
            assertEquals(same, first == w.told().nth, "unread $unread, after $ms ms")
        }
        // Its turn came late, and then it could not be read at once.
        world { w ->
            w.waits(null, unread = true)
            val first = w.told().nth
            pass(10 * 60_000)
            w.waits(null)
            pass(30_000)
            w.waits("print")
            assertEquals(first, w.told().nth)
        }
        // What was only news there was no question.
        world { w ->
            w.desk.post(NotifyRequest("sess:website", "website hit the usage limit", "Resets in 2 h", urgent = false, NavTarget(TargetKind.SESSIONS, "website")))
            val first = w.told().nth
            w.calls.later()
            pass(1_000)
            w.waits("print")
            assertEquals(listOf("Shall I?") to false, w.calls.due().map { it.words } to (first == w.told().nth))
        }
    }

    @Test
    fun `the one for all of them is not put up again because one of them asks something else`() = world { w ->
        w.telling.value = false
        val first = w.asks("website"); w.asks("photos")
        soon()
        w.since()
        w.desk.post(first.copy(body = "And now?"))
        soon()
        assertEquals(listOf(), w.since())
        w.desk.withdraw("sess:photos")
        soon()
        assertEquals("And now?", w.up.getValue("sess:website").body)
    }

    @Test
    fun `what somebody only wants to see comes up, and is taken for seen`() = world { w ->
        w.asks("website")
        assertEquals(ActivationStep.Navigate(NavTarget(TargetKind.SESSIONS, "website"), acknowledge = true), w.step(null))
        for (chat in listOf("a", "b", "c", "d")) w.news(chat)
        assertEquals("4 things have happened", w.told().title)
        assertEquals(ActivationStep.Navigate(NavTarget(TargetKind.CHATS, "d"), acknowledge = true), w.step(null))
        assertEquals(setOf(), w.calls.keys)
    }

    @Test
    fun `undo and OK are what they were`() = world { w ->
        fun moved() {
            val key = "ladder:website"
            val nonce = w.nonces.issue(key, ActivationNonces.Grant.Undo("website"))
            w.desk.post(NotifyRequest(key, "website moved to opus", "Its window ran out.", urgent = false, NavTarget(TargetKind.SESSIONS, "website"), nonce = nonce, actions = listOf(ToastAction("Undo", Activations.undoUrl("website", nonce)), ToastAction("OK", Activations.ackUrl(key, nonce)))))
        }
        w.telling.value = true
        moved()
        assertEquals(listOf("Undo", "OK"), w.told().answers.map { it.words })
        pass(20 * 60_000)
        assertEquals(ActivationStep.Undo("website"), w.step(w.told().answers[0].id))
        moved()
        assertEquals(ActivationStep.Dismiss("ladder:website"), w.step(w.told().answers[1].id))
    }

    @Test
    fun `several who ask at the same moment are told of once`() = world { w ->
        w.telling.value = false
        for (who in listOf("website", "photos", "recipes")) { w.asks(who); pass(40) }
        assertEquals(listOf(), w.since())
        soon()
        assertEquals(listOf("+${DeskNotifier.ALL}!"), w.since())
        assertEquals("website, photos, recipes", w.up.values.single().body)
    }

    @Test
    fun `the buttons of a notification that comes later act as well, and only where there are any`() = world { w ->
        w.asks("website")
        pass(DeskNotifier.WAIT_MS + 1)
        w.telling.value = true
        pass(60 * 60_000)
        w.telling.value = false
        soon()
        val request = w.up.getValue("sess:website")
        assertEquals(ActivationStep.Answer("website", 1, "print of website"), Activations.resolve(Activations.answerUrl("website", 1, request.fingerprint!!, request.nonce!!), w.nonces))
        // A press on one has spent it. What is told once more can only be looked at.
        w.telling.value = true
        soon()
        w.telling.value = false
        soon()
        assertNull(w.up.getValue("sess:website").nonce)
        assertEquals(listOf(), w.up.getValue("sess:website").options)
        assertIs<ActivationStep.Navigate>(w.step(w.told().answers[0].id))
    }

    @Test
    fun `a press on the one for all of them has seen them all`() = world { w ->
        w.telling.value = false
        w.asks("website"); w.asks("photos")
        soon()
        val all = w.up.getValue(DeskNotifier.ALL)
        assertEquals(ActivationStep.Navigate(NavTarget.SESSION_LIST, acknowledge = true), Activations.resolve(Activations.openUrl(all.target, all.nonce), w.nonces))
        w.desk.seen()
        soon()
        assertEquals(mapOf(), w.up)
        assertEquals(setOf(), w.calls.keys)
        w.asks("website")
        soon()
        w.desk.seen()
        soon()
        assertEquals(setOf("sess:website"), w.up.keys, "that one is for one of them alone")
    }

    @Test
    fun `a new question of the same one takes the place of the last`() = world { w ->
        w.telling.value = false
        val first = w.asks("website")
        soon()
        w.desk.post(first.copy(body = "And now?", nonce = w.nonces.issue(first.key, ActivationNonces.Grant.Notice, first.target)))
        soon()
        assertEquals("And now?", w.up.getValue("sess:website").body)
        assertNotEquals(first.nonce, w.up.getValue("sess:website").nonce)
        assertTrue(w.calls.turns.first().single().asks)
    }
}
