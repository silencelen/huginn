package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskAnswer
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskCalls
import com.silencelen.huginn.ui.DeskInside
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskSight
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.Desktop
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Whoever has all of huginn's window before them is told in there, and nobody comes to the desktop. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskInsideTest {
    private val screen = DeskScreen("one", DeskBox(0f, 0f, 1920f, 1080f))
    private val sheet = BuddySheet(
        key = "k", size = 32, palette = mapOf("b" to "#445566"), frames = listOf(List(32) { "b".repeat(32) }),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )

    private inner class World(private val scope: TestScope) {
        val now get() = scope.testScheduler.currentTime
        val state = MutableStateFlow(BuddyState(available = true, sheet = sheet, peek = sheet.copy(key = "p"), view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", 1, "grown", mood = BuddyMood(pose = "idle")))))
        val calls = DeskCalls { now }

        /** Its window is before them. Theirs is the one in use: then it is no time to be out for anything but what there is to tell. And there is a film on. */
        var before = true
        /** And so are they. */
        var there = true
        var ours = false
        var film = false
        val rang = mutableListOf<Long>()
        private val desk = object : Desktop {
            override suspend fun look(seat: Long?) = DeskSight(screen, screen.box.copy(bottom = 1040f), quiet = ours || film, ours = ours && !film, before = before && !film, there = there)
            override fun pointer(screen: DeskScreen) = BuddySpot(600f, 400f)
            override suspend fun idle(): Long = 0
        }
        val walk = DeskWalk(now = { now }, desktop = desk, clock = BuddyClock().apply { nextAt = Long.MAX_VALUE / 2 }, chance = { 0.5f }, voice = { rang += now })
        val inside get() = walk.inside.value

        /** Who is told of in there, with the number of its last call for that, and who is told of on the desktop. */
        fun both() = "${inside?.let { "${it.call.key} ${it.rang}" }}, ${walk.tells.value?.call?.key ?: if (walk.out.value != null) "out" else null}"
    }

    private fun world(before: World.() -> Unit = {}, test: suspend TestScope.(World) -> Unit) = runTest {
        val w = World(this).apply(before)
        val going = launch { w.walk.follow(w.state, MutableStateFlow(emptySet()), calls = w.calls) }
        pass(100); test(w); going.cancel(); runCurrent()
        assertNull(w.inside, "it lives there no more")
    }

    private var nth = 0L
    private fun asks(key: String) = DeskCall(key, key, "Shall I?", asks = true, answers = listOf(DeskAnswer("1", "Yes"), DeskAnswer("2", "No")), nth = ++nth)
    private fun news(key: String) = DeskCall(key, key, "Your answer is there.", asks = false)
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    @Test
    fun whoever_asks_is_told_of_in_there_until_that_is_over() = world { w ->
        for ((n, ours) in listOf(1 to false, 2 to true)) {
            w.ours = ours; w.rang.clear()
            w.calls.post(asks("garden")); pass(1_000)
            assertEquals("garden $n, null", w.both(), "with the keyboard: $ours"); assertEquals(1, w.rang.size); assertEquals(true, w.walk.telling.value, "and no other one says it")
            pass(600_000); assertEquals("garden $n, null", w.both(), "it stays"); assertEquals(1, w.rang.size)
            w.calls.over(listOf("garden")); pass(1_000); assertEquals("null, null", w.both()); assertNull(w.walk.telling.value)
            pass(60_000)
        }
    }

    @Test
    fun somebody_else_who_asks_stirs_it_again() = world { w ->
        w.calls.post(asks("garden")); pass(1_000); w.calls.post(asks("orchard")); pass(500)
        assertEquals("garden 1, null", w.both(), "once for all who ask within a few seconds"); assertEquals(listOf("orchard"), w.inside!!.next.map { it.key })
        pass(20_000); w.calls.post(asks("meadow")); pass(500)
        assertEquals("meadow 2, null", w.both(), "the one for whom it runs"); assertEquals(listOf("garden", "orchard"), w.inside!!.next.map { it.key }); assertEquals(2, w.rang.size)
        pass(60_000); assertEquals("meadow 2, null", w.both())
        w.calls.over(listOf("meadow")); pass(500); assertEquals("garden 2, null", w.both(), "the next one, for whom it has called")
        w.calls.over(listOf("garden")); pass(500); assertEquals("orchard 2, null", w.both())
    }

    @Test
    fun what_each_of_them_asks_has_a_number_of_its_own() = world { w ->
        fun asked() = w.inside?.let { it.call.key to it.asked }
        w.calls.post(asks("garden")); pass(1_000); w.calls.post(asks("orchard")); pass(20_000); assertEquals("garden" to 1, asked())
        w.calls.post(asks("meadow")); pass(500); assertEquals("meadow" to 3, asked())
        w.calls.over(listOf("meadow")); pass(500); assertEquals("garden" to 1, asked(), "that is what it asked before")
        // Out of the window and back, with nothing new.
        w.before = false; pass(8_000); w.before = true; pass(4_000); assertEquals("garden" to 1, asked())
        w.calls.over(listOf("garden")); pass(500); assertEquals("orchard" to 2, asked(), "nobody was called for that one")
        pass(60_000); w.calls.over(listOf("orchard")); pass(60_000); w.calls.post(asks("garden")); pass(1_000); assertEquals("garden" to 4, asked())
    }

    /** It makes no sound for that, as on the desktop. */
    @Test
    fun news_stays_until_it_has_been_read() = world { w ->
        w.calls.post(news("garden")); pass(1_000); assertEquals("garden 1, null", w.both())
        w.walk.reads = true; pass(60_000); assertEquals("garden 1, null", w.both(), "somebody has the pointer on it")
        w.walk.reads = false; pass(4_000); assertEquals("garden 1, null", w.both())
        pass(4_000); assertEquals("null, null", w.both()); assertEquals(emptySet(), w.calls.keys, "it is not said again"); assertEquals(0, w.rang.size)
        w.calls.post(news("garden")); w.calls.post(news("orchard")); pass(1_000); assertEquals("garden 2, null", w.both())
        pass(7_000); assertEquals("orchard 3, null", w.both()); pass(7_000); assertEquals("null, null", w.both())
    }

    /** With two screens huginn's window may fill one of them, and its person be at the other. */
    @Test
    fun news_waits_until_they_are_at_that_screen() = world { w ->
        w.there = false; w.calls.post(news("garden")); pass(600_000); assertEquals("garden 1, null", w.both()); assertEquals(0, w.rang.size)
        w.there = true; pass(3_000); assertEquals("garden 1, null", w.both()); pass(5_000); assertEquals("null, null", w.both()); assertEquals(emptySet(), w.calls.keys)
    }

    /** The second of two quick presses is not for whoever comes up after the first. */
    @Test
    fun a_press_in_its_first_moment_is_not_for_it() = world { w ->
        assertNull(w.walk.pressInside())
        w.calls.post(asks("garden")); w.calls.post(asks("orchard")); pass(500); assertEquals("garden 1, null", w.both()); assertNull(w.walk.pressInside(), "it has only just come up")
        pass(600); assertEquals("garden", w.walk.pressInside()?.key)
        w.calls.over(listOf("garden")); pass(500); assertEquals("orchard 1, null", w.both()); assertNull(w.walk.pressInside())
        pass(600); w.calls.post(asks("orchard").copy(words = "Shall I now?")); pass(300)
        assertEquals("Shall I now?", w.inside!!.call.words); assertEquals("orchard", w.walk.pressInside()?.key, "the same one in other words")
    }

    @Test
    fun whoever_else_waits_is_named_with_that() {
        fun session(name: String) = asks("$name needs you").copy(name = name)
        fun others(vararg next: DeskCall) = DeskInside(session("photos"), next.toList(), 1).others
        assertNull(others())
        assertEquals("garden is waiting too", others(session("garden")))
        assertEquals("garden and orchard are waiting too", others(session("garden"), session("orchard")))
        assertEquals("3 others are waiting too", others(session("garden"), session("orchard"), session("meadow")))
        // A chat has its name in its title alone.
        assertEquals("Plums and figs needs you", others(asks("Plums and figs needs you"))); assertEquals("2 others are waiting too", others(asks("Plums and figs needs you"), session("garden")))
    }

    /** Whoever turns away with that unanswered is told on the desktop, and hears nothing a second time. */
    @Test
    fun another_window_comes_over_it() = world { w ->
        w.calls.post(asks("garden")); pass(1_000)
        w.before = false; pass(3_000); assertEquals("garden 1, null", w.both(), "it may only be for a moment"); w.before = true; pass(60_000); assertEquals("garden 1, null", w.both())
        w.before = false; pass(8_000); assertEquals("null, garden", w.both()); assertEquals(1, w.rang.size)
        // And back: the one in there holds up its sign, and no more.
        w.before = true; pass(3_000); assertEquals("garden 0, null", w.both()); assertEquals(1, w.rang.size)
        w.before = false; pass(8_000); w.calls.post(asks("orchard")); pass(8_000); assertEquals("null, garden", w.both()); assertEquals(2, w.rang.size)
        w.before = true; pass(3_000); assertEquals("garden 0, null", w.both()); w.calls.post(asks("meadow")); pass(1_000); assertEquals("meadow 2, null", w.both()); assertEquals(3, w.rang.size)
    }

    /** It is on its way up, tells, or has only its eyes there, as somebody brings huginn's window up. Where it has not called until then it does so in there. */
    @Test
    fun it_leaves_the_desktop_for_that() {
        for ((at, rang) in listOf(200L to 1, 700L to 1, 5_000L to 0, 90_000L to 0)) world({ before = false }) { w ->
            w.calls.post(asks("garden")); pass(at); assertNotNull(w.walk.out.value, "after $at ms")
            w.before = true; w.ours = true; pass(3_500); assertEquals("garden $rang, null", w.both(), "after $at ms"); assertEquals(1, w.rang.size, "after $at ms")
        }
    }

    @Test
    fun nobody_is_told_in_there_while_there_is_a_film_on() = world { w ->
        w.film = true; w.calls.post(asks("garden")); pass(3_000); assertEquals("null, null", w.both()); assertEquals(false, w.walk.telling.value, "somebody else says it"); assertEquals(0, w.rang.size)
        w.film = false; pass(60_000); assertEquals("garden 1, null", w.both())
    }

    /** Somebody wants it to be quiet, or it is not there: that is told another way, as it is without this. */
    @Test
    fun it_cannot_tell_anything_just_now() = world { w ->
        w.calls.post(asks("garden")); pass(1_000); assertEquals("garden 1, null", w.both())
        w.state.value = w.state.value.run { copy(view = view!!.copy(buddy = null)) }; pass(3_000); assertEquals("null, null", w.both()); assertEquals(false, w.walk.telling.value)
    }
}
