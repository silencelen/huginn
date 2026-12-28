package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskSight
import com.silencelen.huginn.ui.DeskWindow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.awt.Rectangle
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How a desktop looks to the buddy, over a system that says what it is told to. */
class SightTest {
    private val main = Glass.of("a", Rectangle(0, 0, 1280, 720), 1.5, corner = true)
    private val second = Glass.of("b", Rectangle(1920, 0, 1600, 900), 1.0, corner = true)

    private open class Says(val windows: MutableMap<Long, Seen> = mutableMapOf()) : WindowSystem {
        var front: Long? = 1
        var idle: Long? = 500
        var busy = false
        var empty = false
        var own = Pane(0, 0, 0, 0)
        var closed = false
        override fun front(): Long? = front
        override fun window(id: Long): Seen? = windows[id]
        override fun work(screen: Pane): Pane = screen.copy(bottom = screen.bottom - 60)
        override fun ownAt(x: Int, y: Int): Boolean = own.holds(x, y)
        override fun idle(): Long? = idle
        override fun busy(): Boolean = busy
        override fun empty(): Boolean = empty
        override fun close() { closed = true }
    }

    private val editor = Seen(Pane(300, 150, 1500, 900))
    private fun says(vararg windows: Pair<Long, Seen>) = Says(mutableMapOf(*windows))
    private fun Says.sees(seat: Long? = null, door: BuddySpot? = null, hand: BuddySpot? = null, shut: Boolean = false, screens: List<Glass> = listOf(main, second)): DeskSight? = sight(screens, seat, door, hand, shut)

    @Test
    fun `the window in use, in the units of its screen, and the edge it can walk on`() {
        val s = assertNotNull(says(1L to editor).sees())
        assertEquals(main.screen, s.screen)
        assertEquals(DeskBox(0f, 0f, 1280f, 680f), s.work)
        assertEquals(DeskWindow(1, DeskBox(200f, 100f, 1000f, 600f)), s.front)
        assertEquals(setOf(main.screen, second.screen), s.screens)
        assertFalse(s.quiet)
        assertNull(s.seat)
        val there = assertNotNull(says(1L to editor.copy(pane = Pane(1800, 100, 2900, 700))).sees())
        assertEquals(second.screen, there.screen, "the screen that has most of it")
        assertEquals(DeskBox(1920f, 0f, 3520f, 840f), there.work)
        assertEquals(1980f, there.front!!.box.right - 920, "and it is measured by that one")
    }

    @Test
    fun `only a program's window is one to sit on`() {
        for (other in listOf(editor.copy(kind = Kind.OTHER), editor.copy(kind = Kind.DESKTOP, pane = main.pane))) {
            val s = assertNotNull(says(1L to other).sees())
            assertNull(s.front)
            assertFalse(s.quiet, "$other")
        }
        assertNull(assertNotNull(says().sees()).front, "one that has gone meanwhile")
        assertNull(assertNotNull(says().apply { front = 0 }.sees()).front, "none")
    }

    @Test
    fun `it asks for the window it sits on too, whatever is in front`() {
        val s = says(1L to editor, 2L to editor.copy(pane = Pane(600, 300, 1200, 600)))
        assertEquals(DeskWindow(2, DeskBox(400f, 200f, 800f, 400f)), s.sees(seat = 2)!!.seat)
        assertEquals(DeskWindow(1, DeskBox(200f, 100f, 1000f, 600f)), s.sees(seat = 1)!!.seat)
        assertNull(s.sees(seat = 3)!!.seat, "closed")
        s.windows[2] = s.windows[2]!!.copy(kind = Kind.OTHER)
        assertNull(s.sees(seat = 2)!!.seat, "made small")
    }

    @Test
    fun `with nothing in front its screen is the one with the pointer`() {
        val none = says().apply { front = 0 }
        assertEquals(second.screen, none.sees(hand = BuddySpot(2000f, 300f))!!.screen)
        assertEquals(main.screen, none.sees()!!.screen)
        // The desktop itself is as large as all screens together.
        assertEquals(second.screen, says(1L to Seen(Pane(0, 0, 3520, 1080), Kind.DESKTOP)).sees(hand = BuddySpot(2000f, 300f))!!.screen)
        assertNull(none.sees(screens = emptyList()))
    }

    @Test
    fun `it is no time to be out before a film, at a locked computer, or where nobody is`() {
        fun quiet(change: Says.() -> Unit = {}, shut: Boolean = false, s: Seen = editor) = says(1L to s).apply(change).sees(shut = shut)!!.quiet
        assertFalse(quiet())
        assertTrue(quiet(s = editor.copy(full = true)), "it says that it fills its screen")
        assertTrue(quiet(s = editor.copy(pane = main.pane)), "it does, and has no title bar")
        assertFalse(quiet(s = editor.copy(pane = main.pane, largest = true)), "as large as it gets, where no taskbar is in the way")
        assertFalse(quiet(s = editor.copy(pane = main.pane.copy(bottom = 1020), largest = true)))
        assertTrue(quiet(s = editor.copy(own = true)), "huginn's own window is in use")
        assertTrue(quiet({ busy = true }))
        assertTrue(quiet(shut = true))
        assertTrue(quiet({ idle = NOBODY_MS }))
        assertFalse(quiet({ idle = null }), "nobody can say")
        fun nobody(idle: Long?, shut: Boolean = false, busy: Boolean = false) = says(1L to editor).apply { this.idle = idle; this.busy = busy }.sees(shut = shut)!!.nobody
        assertEquals(listOf(null, null, NOBODY_MS, 20_000L, 0L, null), listOf(nobody(20_000), nobody(null), nobody(NOBODY_MS), nobody(20_000, shut = true), nobody(null, shut = true), nobody(20_000, busy = true)))
        // Whoever is before a film touches nothing for hours. But not before a screen saver, or where it is locked.
        val hour = 60 * 60_000L
        fun atFilm(shut: Boolean = false, s: Seen = editor, change: Says.() -> Unit = {}) = says(1L to s).apply { idle = hour }.apply(change).sees(shut = shut)!!.nobody
        assertEquals(hour, atFilm())
        assertEquals(null, atFilm(s = editor.copy(full = true)))
        assertEquals(null, atFilm { busy = true })
        assertEquals(hour, atFilm { busy = true; empty = true })
        assertEquals(hour, atFilm(shut = true, s = editor.copy(full = true)))
    }

    @Test
    fun `it says which window is in use, for who puts it over that, but not before a film`() {
        val s = says(1L to editor, 2L to editor.copy(full = true), 3L to editor.copy(kind = Kind.OTHER), 4L to editor.copy(own = true))
        val told = mutableListOf<Long>()
        for (id in listOf(1L, 2L, 3L, 4L)) { s.front = id; s.sight(listOf(main), null, null, null, false) { told += it } }
        s.front = 1
        s.sight(listOf(main), null, null, null, shut = true) { told += it }
        assertEquals(listOf(1L, 3L), told)
    }

    @Test
    fun `its way out is its place in huginn's window, where that is what is seen there`() {
        val s = says(1L to editor)
        val door = BuddySpot(100f, 640f)
        assertNull(s.sees(door = door)!!.door, "another window is over it")
        // Its picture is above its feet, and that has to be seen: 40 units, 60 pixels.
        s.own = Pane(100, 850, 200, 910)
        assertEquals(door, s.sees(door = door)!!.door)
        s.own = Pane(0, 0, 5000, 5000)
        assertNull(s.sees(door = BuddySpot(2000f, 640f))!!.door, "on the other screen")
        assertNull(s.sees()!!.door)
    }

    @Test
    fun `a system that has no answer any more is let go of, and asked for anew`() = runBlocking {
        val made = mutableListOf<Says>()
        val desk = ThisDesktop(open = { says(1L to editor).also { made += it } }, io = EmptyCoroutineContext, beside = CoroutineScope(Dispatchers.Unconfined), screens = { listOf(main) }, hand = { null })
        assertNotNull(desk.look(null))
        assertNotNull(desk.look(null))
        assertEquals(1, made.size)
        made[0].front = null
        assertNull(desk.look(null))
        assertTrue(made[0].closed)
        assertNotNull(desk.look(null))
        assertEquals(2, made.size)
        desk.rest()
        assertTrue(made[1].closed)
    }

    @Test
    fun `a library that is not there, or a call that fails, only means that it stays in`() = runBlocking {
        val none = ThisDesktop(open = { throw UnsatisfiedLinkError("no such library") }, io = EmptyCoroutineContext, beside = CoroutineScope(Dispatchers.Unconfined), screens = { listOf(main) }, hand = { null })
        assertNull(none.look(null))
        assertNull(none.idle())
        val fails = ThisDesktop(open = { object : Says() { override fun front(): Long? = throw IllegalStateException("gone") } }, io = EmptyCoroutineContext, beside = CoroutineScope(Dispatchers.Unconfined), screens = { listOf(main) }, hand = { null })
        assertNull(fails.look(null))
    }

    @Test
    fun `whether the computer is locked is asked now and then, and not with every look`() = runBlocking {
        var time = 0L
        var asked = 0
        var shut = false
        val desk = ThisDesktop(open = { says(1L to editor) }, io = EmptyCoroutineContext, beside = CoroutineScope(Dispatchers.Unconfined), screens = { listOf(main) }, locked = { asked++; shut }, hand = { null }, now = { time })
        repeat(20) { assertFalse(desk.look(null)!!.quiet); time += 100 }
        assertEquals(1, asked)
        shut = true
        time += ThisDesktop.LOCK_MS
        assertTrue(desk.look(null)!!.quiet)
        assertEquals(2, asked)
        // Where that costs next to nothing it is asked more often.
        val quick = ThisDesktop(open = { says(1L to editor) }, io = EmptyCoroutineContext, beside = CoroutineScope(Dispatchers.Unconfined), screens = { listOf(main) }, locked = { shut }, lockMs = 1_000, hand = { null }, now = { time })
        assertTrue(quick.look(null)!!.quiet)
        shut = false
        time += 1_000
        assertFalse(quick.look(null)!!.quiet)
    }

    @Test
    fun `an answer to that which takes long holds up nobody, unless nothing is known of it, or only something old`() = runBlocking {
        var time = 0L
        val answers = ArrayDeque(List(3) { CompletableDeferred<Boolean>() })
        val desk = ThisDesktop(
            open = { says(1L to editor) }, io = EmptyCoroutineContext, beside = CoroutineScope(Dispatchers.Unconfined), screens = { listOf(main) },
            locked = { answers.first().await().also { answers.removeFirst() } }, hand = { null }, now = { time },
        )
        val first = async(start = CoroutineStart.UNDISPATCHED) { desk.look(null) }
        assertTrue(first.isActive, "it waits: nobody knows yet")
        answers.first().complete(false)
        assertFalse(first.await()!!.quiet)
        time += ThisDesktop.LOCK_MS
        val second = async(start = CoroutineStart.UNDISPATCHED) { desk.look(null) }
        assertFalse(second.await()!!.quiet, "what was said last still stands")
        time += 500
        answers.first().complete(true)
        assertTrue(desk.look(null)!!.quiet)
        // At home for an hour, and about to go.
        time += 60 * 60_000L
        val third = async(start = CoroutineStart.UNDISPATCHED) { desk.look(null) }
        assertTrue(third.isActive)
        answers.first().complete(false)
        assertFalse(third.await()!!.quiet)
    }

    @Test
    fun `the pointer is only there for the screen it is on`() {
        val desk = ThisDesktop(open = { null }, io = EmptyCoroutineContext, beside = CoroutineScope(Dispatchers.Unconfined), screens = { listOf(main, second) }, hand = { BuddySpot(2000f, 300f) })
        assertNull(desk.pointer(main.screen))
        assertEquals(BuddySpot(2000f, 300f), desk.pointer(second.screen))
    }
}
