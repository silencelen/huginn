package com.silencelen.huginn

import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.BubbleRing
import com.silencelen.huginn.ui.BubbleSide
import com.silencelen.huginn.ui.edgePlace
import com.silencelen.huginn.ui.signPlace
import com.silencelen.huginn.ui.speechPlace
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where the bubbles round the buddy go, what it says, and its face at the edge: in any window, wherever it stands. */
class BubblesTest {
    private fun ring() = BubbleRing(ball = 60, wide = 78, tall = 78, far = 116, high = 100)
    private fun body(x: Int, foot: Int, size: Int = 72) = BubbleBox(x - size / 2, foot - size, x + size / 2, foot)
    private fun BubbleBox.named(): String = "$left,$top"

    /** Every window from a narrow pane to a large screen, and the buddy anywhere along the ground of it. */
    private fun everywhere(tell: (window: BubbleBox, body: BubbleBox) -> Unit) {
        for (wide in listOf(320, 340, 360, 390, 412, 480, 600, 768, 1024, 1480, 1920, 2560)) for (tall in listOf(300, 420, 640, 900, 1440)) {
            val window = BubbleBox(0, 0, wide, tall)
            for (n in 0..12) for (up in listOf(4, 60, 140)) tell(window, body(20 + (wide - 40) * n / 12, tall - up))
        }
    }

    @Test
    fun `all of them are inside the window at every width, none over another`() = everywhere { window, body ->
        for (count in 1..12) {
            val all = ring().places(count, body, window)
            assertEquals(count, all.size)
            val where = "$count in ${window.wide} by ${window.tall} round ${body.x}, ${body.bottom}: ${all.map { it.named() }}"
            assertTrue(all.all(window::holds), "outside: $where")
            for (a in all.indices) for (b in 0 until a) assertTrue(!all[a].meets(all[b]), "over one another: $where")
        }
    }

    @Test
    fun `none is before the buddy where there is any room beside it`() = everywhere { window, body ->
        if (window.tall >= 420) for (count in 1..8) {
            val all = ring().places(count, body, window)
            assertTrue(all.none(body::meets), "$count in ${window.wide} by ${window.tall} round ${body.x}, ${body.bottom}: ${all.map { it.named() }}")
        }
    }

    @Test
    fun `with room above they are an even arc over its head, from the left to the right`() {
        val body = body(700, 700)
        val all = ring().places(5, body, BubbleBox(0, 0, 1400, 900))
        assertEquals(all.sortedBy { it.x }, all, "in their order")
        assertEquals(700, all[2].x, "one is right over it")
        assertTrue(all[2].bottom <= body.top, "and all of that one is above its head")
        for ((a, b) in listOf(0 to 4, 1 to 3)) {
            assertTrue(abs((700 - all[a].x) - (all[b].x - 700)) <= 1, "as far to the left as to the right")
            assertTrue(abs(all[a].top - all[b].top) <= 1, "and as high")
        }
        assertTrue(all[0].top > all[1].top && all[1].top > all[2].top, "round, and not in a row")
    }

    @Test
    fun `three, four or five are one arc in a narrow window too, as high on the left as on the right`() {
        for (wide in listOf(320, 412)) for (count in 3..5) {
            val all = ring().places(count, body(wide / 2, 400), BubbleBox(0, 0, wide, 640))
            val where = "$count in $wide: ${all.map { it.named() }}"
            assertEquals(all.sortedBy { it.x }, all, where)
            for (n in 0 until count / 2) {
                assertTrue(abs(all[n].top - all[count - 1 - n].top) <= 1 && abs(all[n].x + all[count - 1 - n].x - wide) <= 1, where)
                if (n > 0) assertTrue(all[n].top < all[n - 1].top, where)
            }
        }
    }

    @Test
    fun `they stay near it, however many there are`() {
        val window = BubbleBox(0, 0, 1600, 900)
        for (count in 1..12) for (one in ring().places(count, body(800, 700), window))
            assertTrue(hypot((one.x - 800).toDouble(), (one.y - 637).toDouble()) < 290, "$count: ${one.named()}")
    }

    @Test
    fun `at an edge the arc turns to where there is room`() {
        val window = BubbleBox(0, 0, 360, 640)
        val left = ring().places(5, body(40, 420), window)
        assertTrue(left.all { it.x >= 40 } && left.count { it.x > 40 } >= 3, "${left.map { it.named() }}")
        assertTrue(left.maxOf { hypot((it.x - 40).toDouble(), (it.y - 357).toDouble()) } < 290, "and stays near it: ${left.map { it.named() }}")
        val right = ring().places(5, body(320, 420), window)
        assertTrue(right.all { it.x <= 320 } && right.count { it.x < 320 } >= 3, "${right.map { it.named() }}")
    }

    @Test
    fun `with no room above it they are under it or beside it`() {
        val window = BubbleBox(0, 0, 900, 640)
        val body = body(450, 90)
        val all = ring().places(5, body, window)
        assertTrue(all.all { it.bottom > body.top }, "${all.map { it.named() }}")
        assertTrue(all.none(body::meets))
    }

    @Test
    fun `what stands under the buddy stays free, and they are round its head all the same`() {
        val window = BubbleBox(0, 0, 1000, 700)
        val under = BubbleBox(380, 606, 620, 650)
        for (count in 1..11) {
            val all = ring().places(count, body(500, 600), window, under)
            assertTrue(all.none(under::meets), "$count: ${all.map { it.named() }}")
            assertTrue(all.none(body(500, 600)::meets))
        }
        // Where it is as wide as the window they are over it.
        val wide = BubbleBox(0, 0, 340, 640)
        val sign = BubbleBox(20, 556, 320, 620)
        assertTrue(ring().places(6, body(170, 550), wide, sign).none(sign::meets))
    }

    @Test
    fun `they keep their form while the garden goes past, and go to another one only where they must`() {
        val ring = ring()
        val window = BubbleBox(0, 0, 800, 640)
        val first = ring.places(5, body(400, 500), window)
        for (by in listOf(-9, 40, 120, 180)) {
            val now = ring.places(5, body(400 + by, 500), window)
            assertEquals(first.map { it.by(by, 0) }, now, "gone along by $by")
        }
        val turned = ring.places(5, body(760, 500), window)
        assertTrue(turned.all(window::holds))
        assertTrue(turned.map { it.by(-360, 0) } != first, "there is no room for that one here")
        for (by in listOf(4, 60, 200)) assertEquals(turned.map { it.by(-by, 0) }, ring.places(5, body(760 - by, 500), window), "and it does not turn back at once: $by")
    }

    private val window = BubbleBox(0, 0, 400, 600)
    private fun said(of: BubbleBox, wide: Int = 200, tall: Int = 60, window: BubbleBox = this.window) = speechPlace(of, wide, tall, window, gap = 10, corner = 20)

    @Test
    fun `what it says is over its head, and the tail points at it`() {
        val it = said(body(200, 400))
        assertEquals(BubbleSide.OVER, it.side)
        assertEquals(400 - 72 - 10, it.box.bottom)
        assertEquals(200, it.box.left + it.tail)
        assertEquals(200, it.box.x)
    }

    @Test
    fun `at an edge the bubble stays inside and only the tail goes along`() {
        val it = said(body(40, 400))
        assertEquals(0, it.box.left)
        assertEquals(40, it.box.left + it.tail)
        val at = said(body(4, 400))
        assertEquals(20, at.tail, "never out of a round corner")
        val far = said(body(396, 400))
        assertEquals(400, far.box.right)
        assertEquals(180, far.tail)
    }

    @Test
    fun `with no room over it, it is under it, then beside it`() {
        assertEquals(BubbleSide.UNDER, said(body(200, 90)).side)
        val low = BubbleBox(0, 0, 600, 120)
        val right = said(body(200, 110), tall = 80, window = low)
        assertEquals(BubbleSide.RIGHT, right.side)
        assertEquals(74, right.box.top + right.tail, "at the height of its middle")
        val left = said(body(500, 110), tall = 80, window = low)
        assertEquals(BubbleSide.LEFT, left.side)
        assertEquals(500 - 36 - 10, left.box.right)
        val none = said(body(200, 110), tall = 80, window = BubbleBox(0, 0, 400, 120))
        assertNull(none.side)
        assertTrue(BubbleBox(0, 0, 400, 120).holds(none.box))
    }

    @Test
    fun `whatever it is about, the bubble is in the window with all of it`() = everywhere { window, body ->
        for (tall in listOf(40, 120, 200)) {
            val it = said(body, wide = 260, tall = tall, window = window)
            assertTrue(window.holds(it.box), "${window.wide} by ${window.tall} at ${body.x}: ${it.box}")
        }
    }

    @Test
    fun `its face is at the edge on the side where it is, and only while it is out of the window`() {
        assertNull(edgePlace(body(200, 400), 60, window))
        assertNull(edgePlace(body(2, 400), 60, window), "half of it can be seen")
        val (left, at) = assertNotNull(edgePlace(body(-900, 400), 60, window))
        assertEquals(BubbleSide.LEFT, at)
        assertEquals(0, left.left)
        assertEquals(364, left.y, "at its height")
        val (right, there) = assertNotNull(edgePlace(body(2000, 2000), 60, window))
        assertEquals(BubbleSide.RIGHT, there)
        assertEquals(BubbleBox(340, 540, 400, 600), right)
        assertEquals(BubbleSide.OVER, edgePlace(body(100, -20), 60, window)?.second)
        assertEquals(BubbleSide.UNDER, edgePlace(body(100, 900), 60, window)?.second)
    }

    @Test
    fun `the first of them is the one furthest to the left, also where there are two arcs`() = everywhere { window, body ->
        for (count in listOf(4, 7, 11)) {
            val all = ring().places(count, body, window)
            assertEquals(all.minOf { it.left }, all.first().left, "$count in ${window.wide} by ${window.tall} round ${body.x}, ${body.bottom}: ${all.map { it.named() }}")
        }
    }

    @Test
    fun `whether they fit is known beforehand, and then none of them is on the buddy`() {
        var (yes, no) = 0 to 0
        everywhere { window, body ->
            for (count in listOf(6, 11)) {
                val fits = ring().fits(count, body, window)
                if (!fits) { no++; return@everywhere }
                yes++
                assertTrue(ring().places(count, body, window).none(body::meets), "$count in ${window.wide} by ${window.tall} round ${body.x}, ${body.bottom}")
            }
        }
        assertTrue(yes > 100 && no > 0, "$yes, $no")
    }

    /** Words that are 600 long in all, in rows 20 high. */
    private fun words(of: BubbleBox, window: BubbleBox, long: Int = 600, most: Int = 300) = signPlace(of, minOf(long, most), window, gap = 6, least = 96) { wide -> (long + wide - 1) / wide.coerceAtLeast(1) * 20 }

    @Test
    fun `a few words about it stand under its feet, and where there is no room beside it or over it`() {
        assertEquals(BubbleBox(50, 406, 350, 446), words(body(200, 400), window))
        assertEquals(BubbleBox(0, 406, 300, 446), words(body(30, 400), window), "and in the window")
        val low = BubbleBox(0, 0, 568, 260)
        val right = words(body(150, 250), low)
        assertEquals(BubbleBox(192, 210, 492, 250), right, "on the side with more room, its foot where theirs is")
        assertEquals(408 - 36 - 6 - 300, words(body(408, 250), low).left)
        val narrow = words(body(200, 590), BubbleBox(0, 0, 250, 600).by(75, 0))
        assertEquals(600 - 10 - 72 - 6, narrow.bottom, "with too little of it on both sides they are over it")
    }

    @Test
    fun `those words are never on it while there is any room beside it, over it or under it`() = everywhere { window, body ->
        for (long in listOf(80, 300, 900)) {
            val it = words(body, window, long)
            assertTrue(!it.meets(body), "$long in ${window.wide} by ${window.tall} at ${body.x}, ${body.bottom}: $it")
            assertTrue(window.holds(it), "$long in ${window.wide} by ${window.tall} at ${body.x}, ${body.bottom}: $it")
        }
    }


    @Test
    fun `rows stand next to words as high as they are, and it is known when there is no room for them`() {
        val window = BubbleBox(4, 4, 356, 636)
        // What is said is beside it on the left, and goes up over its head.
        val (of, said) = body(226, foot = 515, size = 90) to BubbleBox(4, 154, 166, 515)
        val ring = ring()
        val all = ring.places(6, of, window, said)
        assertFalse(ring.crowded)
        for ((n, it) in all.withIndex()) {
            assertTrue(window.holds(it) && !it.meets(said) && !it.meets(of), "$it")
            for (k in 0 until n) assertFalse(it.meets(all[k]), "$it on ${all[k]}")
        }
        // As wide as that they are nowhere.
        val large = BubbleRing(ball = 60, wide = 125, tall = 89, far = 116, high = 100)
        assertFalse(large.fits(6, of, window, said))
        large.places(6, of, window, said)
        assertTrue(large.crowded)
        large.places(6, of, window)
        assertFalse(large.crowded)
    }
}
