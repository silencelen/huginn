package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskBox
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals

/** Whether its person can see all of huginn's window, over a system that says what it is told to. */
class InSightTest {
    private val main = Glass.of("a", Rectangle(0, 0, 1280, 720), 1.5, corner = true)
    private val second = Glass.of("b", Rectangle(1920, 0, 1600, 900), 1.0, corner = true)

    /** Windows over one another, the first one on top. */
    private class Says(vararg val windows: Pair<Long, Seen>) : WindowSystem {
        var front = windows.first().first
        override fun front(): Long = front
        override fun window(id: Long): Seen? = windows.firstOrNull { it.first == id }?.second
        override fun work(screen: Pane): Pane = screen.copy(bottom = screen.bottom - 60)
        override fun ownAt(x: Int, y: Int): Boolean = windows.firstOrNull { it.second.pane.holds(x, y) }?.second?.own == true
        override fun idle(): Long = 500
    }

    /** As Windows has it: made as large as it gets it is a little larger than what there is. */
    private val huginn = Seen(Pane(-8, -8, 1928, 1028), own = true, largest = true)
    private val frame = DeskBox(-5f, -5f, 1285f, 685f)
    private val door = BuddySpot(120f, 660f)
    private fun Says.before(own: DeskBox? = frame, at: BuddySpot? = door, shut: Boolean = false) = sight(listOf(main, second), null, at, null, shut, own)!!.before

    @Test
    fun `nothing lies over it, whoever has the keyboard`() {
        assertEquals(true, Says(1L to huginn).before())
        val other = 2L to Seen(Pane(2000, 100, 3000, 800))
        assertEquals(true, Says(other, 1L to huginn).before(), "somebody works on the other screen")
        for (over in listOf(Pane(0, 0, 1920, 1020), Pane(700, 100, 1800, 900), Pane(0, 500, 500, 1020))) assertEquals(false, Says(2L to Seen(over), 1L to huginn).before(), "$over")
    }

    @Test
    fun `its person is at that screen, or at another one`() {
        val other = 2L to Seen(Pane(2000, 100, 3000, 800))
        fun Says.there(hand: BuddySpot? = null) = sight(listOf(main, second), null, door, hand, false, frame)!!.let { assertEquals(true, it.before); it.there }
        assertEquals(true, Says(1L to huginn).there()); assertEquals(false, Says(other, 1L to huginn).there())
        assertEquals(true, Says(other, 1L to huginn).there(hand = BuddySpot(300f, 200f)), "the pointer is on it"); assertEquals(false, Says(other, 1L to huginn).there(hand = BuddySpot(2100f, 200f)))
    }

    @Test
    fun `something small may be over it, but not over the buddy`() {
        assertEquals(true, Says(2L to Seen(Pane(1500, 760, 1900, 1000), Kind.OTHER), 1L to huginn).before(), "a film in the corner")
        assertEquals(false, Says(2L to Seen(Pane(100, 860, 300, 1000), Kind.OTHER), 1L to huginn).before())
    }

    @Test
    fun `it may be as small as somebody likes it, and the buddy has to be in it`() {
        val small = Seen(Pane(150, 150, 1500, 900), own = true); val its = DeskBox(100f, 100f, 1000f, 600f); val at = BuddySpot(200f, 580f)
        assertEquals(true, Says(1L to small).before(its, at)); assertEquals(true, Says(2L to Seen(Pane(1510, 0, 1900, 1020)), 1L to small).before(its, at), "somebody works beside it")
        for (over in listOf(Pane(0, 0, 1920, 1020), Pane(1000, 100, 1900, 1000), Pane(100, 100, 500, 1000))) assertEquals(false, Says(2L to Seen(over), 1L to small).before(its, at), "$over")
        assertEquals(false, Says(1L to huginn).before(at = null), "another page is open, without the list"); assertEquals(false, Says(1L to huginn).before(own = null))
    }

    @Test
    fun `what is beyond the edge of a screen cannot be seen`() {
        // Of a window of 900 by 500 so much is to the left of the screen, or under it. The buddy is in what there is of it.
        fun left(off: Int) = Says(1L to Seen(Pane(-off * 3 / 2, 150, (900 - off) * 3 / 2, 900), own = true)).before(DeskBox(-off.toFloat(), 100f, 900f - off, 600f), BuddySpot(500f, 580f))
        assertEquals(true, left(60)); assertEquals(false, left(200)); assertEquals(false, left(300))
        assertEquals(false, Says(1L to Seen(Pane(150, 600, 1500, 1350), own = true)).before(DeskBox(100f, 400f, 1000f, 900f), BuddySpot(200f, 700f)))
    }

    @Test
    fun `not while there is a film on, nor where nobody is`() {
        assertEquals(false, Says(2L to Seen(second.pane, full = true), 1L to huginn).before())
        assertEquals(false, Says(1L to huginn).before(shut = true))
    }

    @Test
    fun `on the other screen, with a scaling of its own`() {
        val there = Seen(Pane(1912, -8, 3528, 848), own = true, largest = true); val own = DeskBox(1912f, -8f, 3528f, 848f); val at = BuddySpot(2050f, 820f)
        assertEquals(true, Says(2L to Seen(Pane(0, 0, 1900, 1000)), 1L to there).before(own, at))
        assertEquals(false, Says(2L to Seen(Pane(1950, 0, 3000, 900)), 1L to there).before(own, at))
    }
}
