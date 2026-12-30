package com.silencelen.huginn

import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.PromptOption
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.notify.Ask
import com.silencelen.huginn.notify.AskTurns
import com.silencelen.huginn.notify.AskTurns.AIMED_MS
import com.silencelen.huginn.notify.AskTurns.Change
import com.silencelen.huginn.notify.AskTurns.LATER_MS
import com.silencelen.huginn.notify.AskTurns.Notice
import com.silencelen.huginn.notify.AskTurns.State
import com.silencelen.huginn.notify.AskTurns.Told
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One notice for all who ask: whose turn it is, what is heard of it, and which press counts. */
class AskTurnsTest {
    /** A phone with that notice on it, and an app that knows nothing but what it has written down. */
    private class Phone(var now: Long = 1_790_000_000_000L, var tick: Long = 7_000_000L) {
        var kept = AskTurns.encode(State())
        /** All that was put up, one after the other, and what is up now. */
        val told = mutableListOf<Notice>()
        var up: Notice? = null
        var pops = false
        private var begun = true
        val state: State get() = AskTurns.decode(kept)!!

        fun passes(ms: Long) = apply { now += ms; tick += ms }
        /** The app ends, and is started again for what happens next. */
        fun dies() = apply { begun = false }
        fun does(what: (State) -> Change): Phone = apply {
            val (state, news) = what(if (begun) state else AskTurns.started(state, up?.stamp))
            begun = true
            val plan = AskTurns.plan(state, now, tick, news) { ask, over -> if (over && pops) emptyList() else AskTurns.buttons(ask.answers, 1_000) { it.length } }
            kept = AskTurns.encode(plan.next)
            plan.notice?.let { told += it; up = it }
            if (plan.nothing) up = null
        }

        fun asks(vararg sessions: String, print: String = "") = apply { for (one in sessions) { passes(1_000); does { AskTurns.pushed(it, one, "$one needs you", "What does $one want?", print, now) } } }
        fun looks(vararg needing: String, new: Set<String> = emptySet()) = apply { passes(1_000); does { AskTurns.look(it, needing.toSet(), new.associateWith { "$it needs you" }, now) } }
        fun read(read: Ask.Read = yesOrNo()) = apply { passes(1_000); does { AskTurns.read(it, up!!.ask.nth, read) } }
        fun wakes() = does { Change(it) }
        /** What is on the screen of somebody who was answered here, after a while. */
        fun next(session: String, read: Ask.Read, after: Long = 2_000) = apply { passes(after); does { AskTurns.next(it, session, read, now, tick) } }

        /** @return whether it was taken for one */
        fun presses(nth: Long = up!!.ask.nth, what: (State) -> Change): Boolean = AskTurns.takes(state, nth, tick).also { if (it) does(what) }
        fun answers(): Boolean = up!!.ask.nth.let { nth -> presses(nth) { AskTurns.sent(it, nth) } }
        fun later(): Boolean = up!!.ask.nth.let { nth -> presses(nth) { AskTurns.later(it, nth, now) } }
        fun swipes() = up!!.let { gone -> up = null; does { AskTurns.swiped(it, gone.upTo, now, tick) } }

        /** Who is shown and how many more wait, and whether that was heard: of all that was put up since this was asked last. */
        fun said(): List<String> = told.map { "${it.ask.session} +${it.more}${if (it.heard) " heard" else ""}" }.also { told.clear() }
        val shows: String? get() = up?.ask?.session
        val offered: List<String>? get() = up?.offers?.map { it.label }
    }

    companion object {
        private fun yesOrNo(print: String = "p1", about: String = "rm -rf build") = Ask.Read(about, "Do you want to proceed?", whole = true, print, listOf(Ask.Answer(1, "Yes"), Ask.Answer(2, "No")), setOf(print))
        private const val MOMENT = AIMED_MS + 1
        private val YES_OR_NO = listOf("Yes", "No", "Later")
    }

    @Test
    fun `whoever has waited longest is shown and stays while others come and each of them is heard and counted`() {
        val phone = Phone().asks("a", "b", "c")
        assertEquals(listOf("a +0 heard", "a +1 heard", "a +2 heard"), phone.said())
        assertEquals(listOf(null, "1 more waits", "2 more wait"), listOf(0, 1, 2).map(AskTurns::more))
        // Somebody in the middle is answered elsewhere: another number, and nothing to hear.
        phone.does { AskTurns.over(it, "b") }
        assertEquals(listOf("a +1"), phone.said())
        // The same again says nothing at all.
        phone.looks("a", "c").wakes()
        assertEquals(emptyList(), phone.said())
    }

    @Test
    fun `after an answer the next one comes without a sound and after the last one there is nothing`() {
        val phone = Phone().asks("a", "b", "c").passes(MOMENT).also { it.said() }
        assertTrue(phone.answers())
        assertEquals(listOf("b +1"), phone.said())
        assertEquals(setOf("a"), phone.state.gone, "on its way")
        phone.does { AskTurns.answered(it, 1, through = true) }
        assertEquals(emptyList(), phone.said())
        phone.does { AskTurns.over(it, "a") }
        assertEquals(setOf(), phone.state.gone)
        // The same where it was answered elsewhere, or has ended, or was opened.
        phone.does { AskTurns.over(it, "b") }
        assertEquals(listOf("c +0"), phone.said())
        assertTrue(phone.passes(MOMENT).answers())
        assertNull(phone.up)
        phone.does { AskTurns.answered(it, 3, through = true) }
        assertEquals(Triple(emptyList(), null, 3L), phone.state.run { Triple(asks, up, count) })
        // The server may say for a while that the one who was answered here waits.
        assertEquals(listOf(setOf("c"), setOf("c"), setOf()), listOf(phone.state, phone.looks("c").state, phone.looks().state).map { it.gone })
    }

    @Test
    fun `a press counts only for the question that stood there for a moment before it`() {
        val phone = Phone().asks("a")
        assertFalse(phone.passes(AIMED_MS - 1).presses(1) { Change(it) }, "it was only just put up")
        assertTrue(phone.passes(1).presses(1) { Change(it) })
        assertTrue(phone.dies().presses(1) { Change(it) }, "whoever takes it")
        phone.asks("b").does { AskTurns.over(it, "a") }
        assertEquals("b", phone.shows)
        assertFalse(phone.presses(1) { Change(it) }, "that is over")
        assertFalse(phone.passes(AIMED_MS - 1).answers(), "aimed at what stood there before")
        assertEquals("b", phone.shows)
        assertTrue(phone.passes(1).answers())
        assertFalse(phone.passes(MOMENT).presses(2) { Change(it) }, "twice is once")
    }

    @Test
    fun `answers that come in under a finger do not count yet and another number changes nothing about them`() {
        val phone = Phone().asks("a").passes(60_000).read()
        assertEquals(YES_OR_NO, phone.offered)
        assertFalse(phone.passes(AIMED_MS - 1).answers(), "nobody has read it yet")
        phone.passes(1).does { AskTurns.pushed(it, "b", "b needs you", "", "", phone.now) }
        assertEquals("a" to 1, phone.shows to phone.up!!.more)
        assertTrue(phone.answers(), "it is the same question with the same answers")
    }

    @Test
    fun `whoever has come since the server was asked is not in its answer for that`() {
        val phone = Phone().asks("a").passes(1_000)
        val asked = phone.now
        phone.passes(1_000).asks("b")
        assertEquals(listOf(setOf("b"), setOf("a", "b"), setOf(), setOf()), listOf(AskTurns.late(phone.state, asked, phone.now), AskTurns.late(phone.state, 0, phone.now), AskTurns.late(phone.state, phone.now, phone.now), AskTurns.late(null, 0, phone.now)))
    }

    @Test
    fun `the moment before a press begins once the system has taken what was put up`() {
        val phone = Phone().asks("a").passes(60_000).read()
        val put = phone.tick
        // It took that long until it was there.
        phone.passes(800)
        val late = AskTurns.taken(phone.state, put, phone.tick)
        assertEquals(listOf(false, true), listOf(AIMED_MS - 1, AIMED_MS).map { AskTurns.takes(late, 1, phone.tick + it) })
        assertEquals(phone.state, AskTurns.taken(phone.state, put - 1, phone.tick), "that was another one")
        // What was put up once more, as it was not there, is there since then.
        phone.passes(60_000).does { Change(AskTurns.lost(it)) }
        assertFalse(phone.passes(AIMED_MS - 1).answers())
        assertTrue(phone.passes(1).answers())
    }

    @Test
    fun `there is no button before the question has been read or cannot be`() {
        val phone = Phone().asks("a").passes(5_000)
        assertEquals(emptyList(), phone.offered)
        phone.said(); phone.does { AskTurns.unreadable(it, 1) }
        assertEquals(listOf("a +0") to listOf("Later"), phone.said() to phone.offered)
        assertEquals("a", AskTurns.unread(phone.state, phone.now)?.session, "it is read as soon as it can be")
        assertEquals(YES_OR_NO, phone.read().offered)
        assertEquals(YES_OR_NO, phone.does { AskTurns.unreadable(it, 1) }.offered, "that was read meanwhile")
        // Put off, it begins anew.
        assertTrue(phone.passes(MOMENT).later())
        phone.passes(LATER_MS).wakes()
        assertEquals("a" to emptyList(), phone.shows to phone.offered)
    }

    @Test
    fun `what a question is about comes in without a sound and nobody can answer it before that`() {
        val phone = Phone().asks("a")
        assertEquals("What does a want?" to emptyList(), phone.up!!.ask.text to phone.offered)
        assertEquals("a", AskTurns.unread(phone.state, phone.now)?.session)
        phone.said(); phone.read()
        assertEquals(listOf("a +0"), phone.said())
        assertEquals("rm -rf build\nDo you want to proceed?" to YES_OR_NO, phone.up!!.ask.text to phone.offered)
        assertNull(AskTurns.unread(phone.state, phone.now))
        // Not all of it, or more than there is room for: the question, and no answers.
        for (read in listOf(yesOrNo().copy(whole = false), yesOrNo(about = "x".repeat(900)))) {
            val other = Phone().asks("a").read(read)
            assertEquals(listOf("Later"), other.offered)
            assertTrue(other.up!!.ask.text.endsWith("Do you want to proceed?"), other.up!!.ask.text)
            assertTrue(other.up!!.ask.text.length <= 900)
            assertNull(AskTurns.unread(other.state, other.now), "it is read, for all that")
        }
        // Words that do not say which question they are may be there before it is: they are shown, and it is read again.
        val early = Phone().asks("a").read(Ask.Read(asks = "Which color?"))
        assertEquals("Which color?" to "a", early.up!!.ask.text to AskTurns.unread(early.state, early.now)?.session)
    }

    @Test
    fun `one that was put off comes again after a quarter of an hour and after those who came meanwhile`() {
        val phone = Phone().asks("a", "b").passes(MOMENT).also { it.said() }
        assertTrue(phone.later())
        assertEquals(listOf("b +0"), phone.said())
        assertEquals(LATER_MS, AskTurns.waitLeft(phone.state, phone.now))
        phone.asks("c").said()
        phone.passes(LATER_MS - 1_001).wakes()
        assertEquals(emptyList(), phone.said())
        phone.passes(1).wakes()
        assertEquals(listOf("b +2"), phone.said(), "it is counted again and nobody hears of it, for there is a notice")
        assertNull(AskTurns.waitLeft(phone.state, phone.now))
        phone.does { AskTurns.over(it, "b") }.does { AskTurns.over(it, "c") }
        assertEquals(listOf("c +1", "a +0"), phone.said())
    }

    @Test
    fun `with nobody else there it is heard as it comes again and is read again before anybody can answer it`() {
        val phone = Phone().asks("a").read().passes(MOMENT).also { it.said() }
        assertTrue(phone.later())
        assertNull(phone.up)
        assertNull(AskTurns.unread(phone.state, phone.now), "nobody reads what is not shown")
        phone.passes(LATER_MS).wakes()
        assertEquals(listOf("a +0 heard"), phone.said())
        assertEquals("rm -rf build\nDo you want to proceed?" to emptyList(), phone.up!!.ask.text to phone.offered)
        assertEquals("a", AskTurns.unread(phone.state, phone.now)?.session)
        // Once, and not with every look from now on.
        phone.wakes().looks("a")
        assertEquals(emptyList(), phone.said())
    }

    @Test
    fun `a clock that is set back keeps nobody away for longer`() {
        val phone = Phone().asks("a").passes(MOMENT)
        assertTrue(phone.later())
        phone.now -= 5 * LATER_MS
        phone.wakes()
        assertEquals("a", phone.shows)
        // Nor does it change whose turn it is.
        val two = Phone().asks("a", "b")
        two.now -= 60_000
        two.asks("c")
        assertEquals(listOf("a", "b", "c"), AskTurns.turns(two.state, two.now).map { it.session })
    }

    @Test
    fun `who was swiped away does not come back by itself and somebody new comes with a notice of their own`() {
        val phone = Phone().asks("a", "b").passes(MOMENT).also { it.said() }
        phone.swipes()
        assertNull(phone.up)
        phone.looks("a", "b").passes(3 * LATER_MS).wakes()
        assertEquals(emptyList(), phone.said())
        phone.asks("c")
        assertEquals(listOf("c +0 heard"), phone.said(), "it begins with whoever is new")
        phone.does { AskTurns.over(it, "c") }
        assertNull(phone.up)
        // What one of them asks next is as new as any.
        phone.asks("a", print = "p9")
        assertEquals(listOf("a +0 heard"), phone.said())
        // What comes without a word of which question it is for is no late word of one that was seen, and is one of one that was not.
        phone.passes(5_000).swipes().said()
        assertEquals(listOf("a +0 heard"), phone.asks("a").said())
        assertEquals(listOf("a +0"), phone.does { AskTurns.pushed(it, "a", "a needs you", "What now?", "", phone.now) }.said())
        // One that was put off before is not among them.
        val put = Phone().asks("a", "b").passes(MOMENT)
        assertTrue(put.later())
        put.passes(MOMENT).swipes().said()
        put.passes(LATER_MS).wakes()
        assertEquals(listOf("a +0 heard"), put.said())
    }

    @Test
    fun `one that was put off and has its time is not seen before a notice has it`() {
        val phone = Phone().asks("a", "b").passes(MOMENT)
        assertTrue(phone.later())
        // The phone sleeps on for some minutes, and the notice says nothing of "a".
        phone.passes(LATER_MS + 60_000)
        assertEquals("b" to 0, phone.shows to phone.up!!.more)
        phone.said(); phone.swipes().wakes()
        assertEquals(listOf("a +0"), phone.said(), "whoever has just swiped has the phone in their hand")
        // Nor as it has only just come into it.
        val other = Phone().asks("a", "b").passes(MOMENT)
        assertTrue(other.later())
        other.passes(LATER_MS + 60_000).wakes()
        assertEquals("b" to 1, other.shows to other.up!!.more)
        assertEquals("a", other.passes(AIMED_MS - 1).swipes().shows)
        assertNull(other.passes(MOMENT).swipes().up)
    }

    @Test
    fun `what came into the notice under the finger that swiped it away was not seen`() {
        val phone = Phone().asks("a").passes(5_000)
        val seen = phone.up!!
        phone.asks("b").said()
        phone.up = null
        phone.does { AskTurns.swiped(it, seen.upTo, phone.now, phone.tick) }
        assertEquals(listOf("b +0"), phone.said(), "the one that was swiped had nothing of it")
        // The same as the system has drawn it a moment before.
        val other = Phone().asks("a").passes(5_000).asks("b").also { it.said() }
        other.passes(AIMED_MS - 1).swipes()
        assertEquals(listOf("b +0"), other.said())
        // And as the next question had just taken the place of the one before.
        val next = Phone().asks("a", "b").passes(5_000).does { AskTurns.over(it, "a") }.passes(AIMED_MS - 1).also { it.said() }
        next.swipes()
        assertEquals(listOf("b +0"), next.said())
        assertNull(next.passes(MOMENT).swipes().up)
    }

    @Test
    fun `an answer that did not get through leaves the question to be told and to be read again`() {
        val phone = Phone().asks("a", "b").read().passes(MOMENT).also { it.said() }
        assertTrue(phone.answers())
        phone.does { AskTurns.answered(it, 1, through = false) }
        assertEquals(listOf("b +0", "b +1"), phone.said())
        phone.does { AskTurns.over(it, "b") }
        assertEquals("a" to emptyList(), phone.shows to phone.offered)
        assertEquals("a", AskTurns.unread(phone.state, phone.now)?.session)
        // The app may end before anybody knows. The next time it is there again.
        assertTrue(phone.read().passes(MOMENT).answers())
        assertNull(phone.wakes().up)
        phone.dies().wakes()
        assertEquals("a" to emptyList(), phone.shows to phone.offered)
    }

    @Test
    fun `what a session asks next while its answer is on the way is another question`() {
        val was = Phone().asks("a", print = "p1").read().passes(MOMENT).state
        val sent = AskTurns.sent(was, 1).state
        val (then, news) = AskTurns.pushed(sent, "a", "a needs you", "Which color?", "p1", Phone().now + 10_000)
        assertTrue(news)
        assertEquals(listOf(2L), AskTurns.answered(then, 1, through = false).state.asks.map { it.nth }, "and that is not touched by what becomes of the first")
        assertEquals(listOf(2L), AskTurns.answered(then, 1, through = true).state.asks.map { it.nth })
    }

    @Test
    fun `what a session asks right after its answer is found on its screen`() {
        fun answered(vararg others: String) = Phone().asks("a", *others, print = "p1").read(yesOrNo().copy(prints = setOf("p1", "q7"))).passes(MOMENT).also { assertTrue(it.answers()); it.does { s -> AskTurns.answered(s, 1, through = true) }; it.said() }
        val phone = answered()
        // It is at work on that, or has not taken it yet, or shows what nobody can tell from it.
        for (read in listOf(yesOrNo("p1"), yesOrNo("p9").copy(prints = setOf("p9", "q7")), Ask.Read(asks = "Which color?"))) phone.next("a", read)
        assertEquals(emptyList(), phone.said())
        phone.looks("a").next("a", yesOrNo("p2", about = "ls"))
        assertEquals(listOf("a +0 heard"), phone.said())
        assertEquals("ls\nDo you want to proceed?" to YES_OR_NO, phone.up!!.ask.text to phone.offered)
        assertEquals("a needs you" to setOf<String>(), phone.up!!.ask.title to phone.state.gone)
        assertEquals(emptyList(), phone.next("a", yesOrNo("p3")).looks("a").said(), "it is asked for once")
        assertTrue(phone.answers())
        // Others wait, and it comes after them.
        assertEquals(listOf("b +1 heard"), answered("b").passes(AskTurns.RANG_MS).next("a", yesOrNo("p2")).said())
        // Something was heard only just now.
        assertEquals(listOf("b +1 heard", "b +2"), answered("b").asks("c").next("a", yesOrNo("p2")).said())
        // It was over by the server, or has told of that itself, or was opened.
        val over = listOf<(State) -> Change>({ AskTurns.over(it, "a") }, { AskTurns.look(it, setOf(), mapOf(), 0) })
        for (what in over) assertNull(answered().does(what).next("a", yesOrNo("p2")).up)
        assertEquals(listOf("a +0 heard"), answered().asks("a", print = "p2").next("a", yesOrNo("p2")).said())
    }

    @Test
    fun `the same question by the push and by a look is one`() {
        // The push first: the look finds it there.
        val pushed = Phone().asks("a", print = "p1").looks("a", new = setOf("a"))
        assertEquals(listOf("a +0 heard"), pushed.said())
        // The look first, and it has been read by then or has not. The push may know it by its request.
        for (read in listOf(null, yesOrNo().copy(prints = setOf("p1", "q7")))) {
            val looked = Phone().looks("a", new = setOf("a"))
            if (read != null) looked.read(read)
            looked.said()
            looked.asks("a", print = "q7")
            assertFalse(looked.said().any { "heard" in it }, "$read")
            assertEquals(listOf(1L), looked.state.asks.map { it.nth })
        }
        // Another one is another one, and has the turn of the last. What was known of that is not said of this.
        val next = Phone().asks("a", print = "p1").read().asks("b").also { it.said() }
        next.asks("a", print = "p2")
        assertEquals(listOf("a +1 heard"), next.said())
        assertEquals("What does a want?" to emptyList(), next.up!!.ask.text to next.offered)
        assertFalse(next.answers(), "it stands there since a moment ago")
        // So is one in the same words, some time later.
        val again = Phone().asks("a", print = "p1").passes(AskTurns.LATE_MS).also { it.said() }
        assertEquals(listOf("a +0 heard"), again.asks("a", print = "p1").said())
    }

    @Test
    fun `a look says who is over and who is new and what has a notice of its own comes in unheard`() {
        val phone = Phone().looks("a", "b", new = setOf("b"))
        assertEquals(listOf("b +0 heard"), phone.said(), "the other one is known, and nobody has to be told of it")
        phone.looks("a")
        assertNull(phone.up)
        // The notices that were up until now.
        val had = listOf(Told("a", "a needs you", "Shall I?"), Told("b", "b needs you", ""))
        phone.does { AskTurns.look(it, setOf("a", "b"), emptyMap(), phone.now, had) }
        assertEquals(listOf("a +1"), phone.said())
        assertEquals("Shall I?", phone.up!!.ask.text)
        phone.does { AskTurns.look(it, setOf("a", "b", "c"), mapOf("c" to "c needs you"), phone.now, had) }
        assertEquals(listOf("a +2 heard"), phone.said())
    }

    @Test
    fun `who has come since the server was asked is not over and is heard once`() {
        val phone = Phone().asks("a")
        val asked = phone.now
        phone.asks("b").said()
        phone.does { AskTurns.look(it, setOf("a"), emptyMap(), phone.now, asked = asked) }
        phone.looks("a", "b", new = setOf("b"))
        assertEquals(emptyList(), phone.said())
        assertEquals(1, phone.up!!.more)
        phone.looks("a")
        assertEquals(listOf("a +0"), phone.said())
    }

    @Test
    fun `what the system has lost is put up once more without a sound`() {
        val phone = Phone().asks("a", "b").passes(MOMENT).also { it.said() }
        // The phone was started again, and nothing is up.
        phone.up = null
        assertEquals(listOf("a +1"), phone.dies().wakes().said())
        // Or it has dropped the last one.
        assertEquals(listOf("a +1"), phone.does { Change(AskTurns.lost(it)) }.said())
        assertTrue(phone.passes(MOMENT).answers())
    }

    @Test
    fun `where the notice pops up over something else the answers come once it is back on the shade`() {
        val phone = Phone().apply { pops = true }.asks("a").read()
        assertEquals(emptyList(), phone.offered)
        assertEquals(AskTurns.POPS_MS - 1_000, AskTurns.popsLeft(phone.state, phone.tick))
        phone.passes(AskTurns.POPS_MS - 1_000).wakes()
        assertEquals(YES_OR_NO, phone.offered)
        assertNull(AskTurns.popsLeft(phone.state, phone.tick))
        // It pops up again with the next one who comes, and the answers go for that time.
        phone.said(); phone.asks("b")
        assertEquals(listOf("a +1 heard") to emptyList(), phone.said() to phone.offered)
    }

    @Test
    fun `no answer is cut on its button and whoever is not shown all of them can see that`() {
        fun row(vararg labels: String, room: Int) = AskTurns.buttons(labels.mapIndexed { n, it -> Ask.Answer(n + 1, it) }, room) { it.length }.map { it.label }
        assertEquals(listOf("Yes", "No", "Later"), row("Yes", "No", room = 10))
        assertEquals(listOf("Yes", "No"), row("Yes", "No", room = 9), "no answer goes for that")
        assertEquals(listOf("One", "Two", "Six"), row("One", "Two", "Six", room = 9), "three answers are three buttons")
        assertEquals(listOf("One", "Two", "More…"), row("One", "Two", "Sixteen", room = 12))
        assertEquals(listOf("One", "Two", "More…"), row("One", "Two", "Six", "Ten", room = 90), "a phone has room for three")
        assertEquals(listOf("Yes", "No", "More…"), row("Yes", "Yes, and do not ask again", "No", room = 12))
        assertEquals(listOf("Yes", "More…", "Later"), row("Yes", "Yes, and do not ask again", "No, never again", room = 14), "there is a place left")
        assertEquals(listOf("Yes", "More…"), row("Yes", "Yes, and do not ask again", room = 8))
        assertEquals(listOf("Later"), row("A very long answer", room = 10))
    }

    @Test
    fun `in a row of its own each row of the question can be told from the next`() {
        val ask = Phone().asks("a").read(yesOrNo(about = "Bash command\nTidy up\n\n  # look at it first\n  rm -rf ~/work")).up!!.ask
        assertEquals("Bash command\nTidy up\n\n  # look at it first\n  rm -rf ~/work\nDo you want to proceed?", ask.text)
        assertEquals("Bash command · Tidy up · # look at it first · rm -rf ~/work · Do you want to proceed?", ask.row)
    }

    @Test fun `it says until when it waits, and that outlives the app`() {
        val until = 1_790_000_120_000L
        val phone = Phone().does { AskTurns.pushed(it, "a", "a needs you", "Which color?\nIt waits until 14:32.", "p1", 1_790_000_000_000L, until) }
        // The server's own words have it already.
        assertEquals("Which color?\nIt waits until 14:32.", phone.up!!.ask.text)
        assertEquals(until, phone.dies().wakes().state.asks.single().waitsUntil)
        // What is read from the screen is said in our words, and so is this.
        phone.read(Ask.Read(asks = "Which color?", whole = true, print = "p1", until = until))
        assertEquals(1, Regex("It waits until ").findAll(phone.up!!.ask.text).count(), phone.up!!.ask.text)
        assertTrue(phone.up!!.ask.text.startsWith("Which color?"))
        // A key in the terminal has stopped the clock.
        phone.read(Ask.Read(asks = "Which color?", whole = true, print = "p1"))
        assertEquals(null to "Which color?", phone.up!!.ask.run { waitsUntil to text })
        // The next one has none.
        assertNull(Phone().asks("b").read().up!!.ask.waitsUntil)
    }

    @Test
    fun `what a screen says of its question`() {
        val prompt = PanePrompt("Do you want to proceed?", listOf(PromptOption(1, "Yes "), PromptOption(2, "No"), PromptOption(3, "Type something.", extra = true)), fingerprint = "p1", bodyDigest = "d", body = "rm -rf build\n\nDo you want to proceed?")
        val read = assertNotNull(AskTurns.read(Screen(prompt = prompt)))
        assertEquals(yesOrNo(), read, "without the answer that has to be written first")
        // The request behind it has a print of its own, by which the push has it.
        fun known(vararg asks: SessionQuestion) = AskTurns.read(Screen(prompt = prompt, questions = asks.toList()))!!.prints
        assertEquals(setOf("p1", "q7"), known(SessionQuestion(kind = "permission", fingerprint = "q7", bound = true)))
        assertEquals(setOf("p1"), known(SessionQuestion(kind = "permission", fingerprint = "q7", bound = true), SessionQuestion(kind = "ask", fingerprint = "q8", bound = true)), "nobody can say which of them")
        // One press is not enough for these, or nobody knows for which question it would be.
        for (one in listOf(prompt.copy(multiSelect = true), prompt.copy(fingerprint = null))) {
            assertEquals(emptyList(), AskTurns.read(Screen(prompt = one))!!.answers)
            assertEquals("rm -rf build", AskTurns.read(Screen(prompt = one))!!.about)
        }
        assertNull(AskTurns.read(Screen()))
    }

    @Test
    fun `what was written down by somebody else or not at all is nothing`() {
        assertEquals(listOf(null, null, null), listOf(null, "", "{\"asks\":3}").map(AskTurns::decode))
        assertEquals(State(count = 4), AskTurns.decode("{\"count\":4,\"new\":true}"))
        assertNotEquals("", AskTurns.encode(State()), "that there is a buddy is written down too")
    }
}
