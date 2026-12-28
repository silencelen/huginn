package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyFoot
import com.silencelen.huginn.ui.BuddyGround
import com.silencelen.huginn.ui.BuddyLedge
import com.silencelen.huginn.ui.BuddyOut
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.BuddyWay
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val MINUTE = 60_000L

/** An unfolded phone, in numbers: from its place under the list the buddy goes over to the message box beside that on foot, and back. */
@OptIn(ExperimentalCoroutinesApi::class)
class BuddyAcrossTest {
    /** The list ends at 372, and the conversation begins at 396. Half of the buddy is 32. */
    private val under = BuddyLedge(80f, 372f, 820f)
    private val place = BuddyFoot(under, 168f)
    private val box = BuddyLedge(396f, 730f, 700f)
    private val sheet = BuddySheet(
        key = "k", size = 4, palette = mapOf("b" to "#445566"), frames = listOf(listOf("....", ".bb.", ".bb.", "....")),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )

    private fun feels(popOut: Boolean = false, lonely: Boolean = false, stroll: Boolean = false, sign: Int? = null, generation: Int = 1) = BuddyState(
        available = true, sheet = sheet, peek = sheet,
        view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", generation, "grown", mood = BuddyMood(popOut = popOut, wander = popOut || lonely, stroll = stroll, sign = sign))),
    )

    private inner class Phone(first: BuddyState, val walk: BuddyWalk) {
        val state = MutableStateFlow(first)
        val out get() = walk.out.value
        val x get() = out!!.at.x
        val there get() = out?.on == BuddyGround.LEDGE
    }

    private fun phone(first: BuddyState, chance: Float = 0f, foot: BuddyFoot? = place, ledge: BuddyLedge? = box, test: suspend TestScope.(Phone) -> Unit) = runTest {
        val walk = BuddyWalk(now = { testScheduler.currentTime }, chance = { chance }, way = BuddyWay.RISE, pixel = 2f)
        walk.foot.value = foot
        walk.ledge.value = ledge
        val phone = Phone(first, walk)
        val going = launch { walk.follow(phone.state) }
        test(phone)
        going.cancel()
    }

    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    /** Lets it go for up to [ms], and says after how long [done] was true. */
    private fun TestScope.until(ms: Long, look: () -> Unit = {}, done: () -> Boolean): Long {
        val from = testScheduler.currentTime
        while (!done()) {
            check(testScheduler.currentTime - from < ms) { "not within $ms ms" }
            pass(8)
            look()
        }
        return testScheduler.currentTime - from
    }

    /** Whether more of it can be seen than its first step in from there: the list hides what is past its end, and the conversation what is before its beginning. */
    private fun BuddyOut.isSeen() = if (on == BuddyGround.FOOT) at.x - 30 < under.right else at.x + 30 > box.left

    @Test
    fun `it goes along the foot of the list and past the seam and along the message box and home the same way`() = phone(feels(lonely = true)) { p ->
        pass(1_900)
        assertNull(p.out, "the screen comes to rest first")
        val grounds = mutableListOf<BuddyGround>()
        val hidden = mutableListOf<Long>()
        var gone = 0L
        var last: BuddyOut? = null
        var first: BuddyOut? = null
        fun look() {
            val now = p.out ?: return
            if (first == null) first = now
            if (grounds.lastOrNull() != now.on) grounds += now.on
            last?.let {
                if (it.on == now.on || it.on != BuddyGround.FOOT && now.on != BuddyGround.FOOT) assertTrue(abs(now.at.x - it.at.x) <= 2f, "no leaps: $it to $now")
                else assertFalse(it.isSeen() || now.isSeen(), "it is seen to vanish: $it to $now")
            }
            assertEquals(if (now.on == BuddyGround.FOOT) under.y else box.y, now.place(box)!!.y)
            if (now.isSeen()) { if (gone > 0) hidden += gone; gone = 0 } else gone += 8
            if (now.on != BuddyGround.FOOT) assertTrue(p.walk.room.value, "no room for it at $now")
            else if (now.isSeen()) assertFalse(p.walk.room.value, "room for one that is not there: $now")
            last = now
        }
        // 168 to 404 on foot, and from 364 to where it is in full view, at two thirds of 41 dp for every 480 ms of its clip.
        val there = until(16_000, ::look) { p.there && p.out!!.clip == BuddyClips.NOW }
        assertEquals(170f, first!!.at.x, "it sets off from its place, and is a step from that")
        assertTrue(abs(p.x - (396 + 334 * 5 / 8f)) < 2.1f, "${p.x}")
        assertTrue(there in 7_000..9_500, "$there ms")
        pass(60_000)
        assertTrue(p.there && p.out!!.clip == BuddyClips.NOW, "it stays there for a while")
        p.walk.call()
        val home = until(16_000, ::look) { p.out == null }
        assertTrue(home in 7_000..9_500, "$home ms")
        assertEquals(BuddySpot(168f, 820f), last!!.at, "it is back in its place before it is at home")
        assertEquals(listOf(BuddyGround.FOOT, BuddyGround.END, BuddyGround.LEDGE, BuddyGround.END, BuddyGround.FOOT), grounds)
        assertTrue(hidden.size == 2 && hidden.all { it in 100..700 }, "behind the seam for as long as it takes to pass that: $hidden")
    }

    @Test
    fun `behind the seam it waits until its room is there`() = phone(feels(popOut = true)) { p ->
        var high = false
        p.walk.roomy = { high }
        until(9_000) { p.walk.room.value }
        repeat(200) { pass(16); assertFalse(p.out!!.isSeen()) }
        high = true
        until(500) { p.out!!.isSeen() }
        assertEquals(BuddyGround.END, p.out!!.on)
    }

    @Test
    fun `when somebody writes it is home in a moment and comes again once they have done`() = phone(feels(popOut = true)) { p ->
        until(16_000) { p.there && p.out!!.clip == BuddyClips.NOW }
        p.walk.welcome.value = false
        val left = until(900) { p.out!!.on == BuddyGround.FOOT }
        assertTrue(left > 50, "it does not vanish: $left ms")
        assertFalse(p.walk.room.value)
        until(500) { p.out == null }
        pass(3 * 60 * MINUTE)
        assertNull(p.out, "it does not come where it is not to be")
        p.walk.welcome.value = true
        until(3_000) { p.out != null }
    }

    @Test
    fun `when somebody writes while it is on its way it turns round`() {
        for (at in listOf(BuddyGround.FOOT, BuddyGround.END)) phone(feels(popOut = true)) { p ->
            until(16_000) { p.out?.on == at && (at == BuddyGround.END || p.x > 280) }
            p.walk.welcome.value = false
            val grounds = mutableSetOf<BuddyGround>()
            until(900, { p.out?.let { grounds += it.on } }) { p.out == null }
            assertFalse(BuddyGround.LEDGE in grounds, "it goes no further")
        }
    }

    @Test
    fun `it turns round when what it came for is over and when it is called`() {
        for (ends in listOf<(Phone) -> Unit>({ it.state.value = feels() }, { it.walk.call() })) phone(feels(popOut = true)) { p ->
            until(9_000) { p.out != null && p.x > 250 }
            ends(p)
            var most = 0f
            until(5_000, { p.out?.let { most = maxOf(most, it.at.x) } }) { p.out == null }
            assertTrue(most < 256, "$most")
        }
    }

    @Test
    fun `something more pressing on its way to a stroll is over there as well`() = phone(feels(stroll = true), chance = 0.5f) { p ->
        until(62 * MINUTE) { p.out != null && p.x > 250 }
        assertEquals(BuddyGround.FOOT, p.out!!.on)
        p.state.value = feels(popOut = true)
        var least = 1_000f
        until(16_000, { p.out?.let { least = minOf(least, it.at.x) } }) { p.there && p.out!!.clip == BuddyClips.NOW }
        assertTrue(least >= 250, "it did not turn round: $least")
        pass(3 * MINUTE)
        assertTrue(p.there, "it stays for that")
    }

    @Test
    fun `a page without a message box sends it home on foot or has it at home at once`() {
        // On its way along the list it has what it walks on.
        phone(feels(popOut = true)) { p ->
            until(9_000) { p.out != null && p.x > 250 }
            p.walk.ledge.value = null
            pass(BuddyWalk.LOST_MS + 100)
            assertNotNull(p.out)
            until(5_000) { p.out == null }
        }
        // Over there it has not. From one conversation to the next it stays.
        phone(feels(popOut = true)) { p ->
            until(16_000) { p.there }
            p.walk.ledge.value = null
            pass(100)
            p.walk.ledge.value = box.copy(y = 650f)
            pass(1_000)
            assertEquals(650f, p.out!!.place(p.walk.ledge.value)!!.y)
            p.walk.ledge.value = null
            pass(BuddyWalk.LOST_MS + 20)
            assertNull(p.out)
            assertFalse(p.walk.room.value)
        }
    }

    @Test
    fun `it is at home at once when the list goes from beside it or comes back while it is out`() {
        for (at in listOf(BuddyGround.FOOT, BuddyGround.LEDGE)) phone(feels(popOut = true)) { p ->
            until(16_000) { p.out?.on == at }
            p.walk.foot.value = null
            pass(1)
            assertNull(p.out, "on its $at")
            assertFalse(p.walk.room.value)
        }
        // With the list shut it comes up where the message box is, as on a phone that is folded.
        phone(feels(popOut = true), foot = null) { p ->
            until(3_000) { p.out != null }
            assertEquals(BuddyGround.LEDGE to true, p.out!!.on to (p.out!!.low > 50))
            pass(2_000)
            p.walk.foot.value = place
            pass(1)
            assertNull(p.out, "it is under its list by then, and not in two places")
        }
    }

    @Test
    fun `another one lives there now and it is not out any more`() {
        for (state in listOf(feels(popOut = true, generation = 2), feels(popOut = true).copy(act = BuddyAct(1, BuddyClips.HATCHING, sheet)))) for (at in listOf(BuddyGround.FOOT, BuddyGround.LEDGE)) phone(feels(popOut = true)) { p ->
            until(16_000) { p.out?.on == at }
            p.state.value = state
            pass(1)
            assertNull(p.out)
        }
    }

    @Test
    fun `about once an hour it goes over for a stroll and keeps to the message box there`() = phone(feels(stroll = true), chance = 0.5f) { p ->
        pass(59 * MINUTE)
        assertNull(p.out)
        until(2 * MINUTE) { p.out != null }
        assertEquals(BuddyGround.FOOT, p.out!!.on)
        val stands = mutableSetOf<Float>()
        until(3 * MINUTE, { p.out?.let { if (it.on == BuddyGround.LEDGE && it.clip == BuddyClips.NOW) stands += it.at.x } }) { p.out == null }
        assertTrue(stands.isNotEmpty() && stands.all { it in box.left + BuddyWalk.MARGIN..box.right - BuddyWalk.MARGIN }, "$stands")
        pass(58 * MINUTE)
        assertNull(p.out)
        until(3 * MINUTE) { p.out != null }
    }

    @Test
    fun `it looks where it goes, and its sign is never back to front`() {
        fun ways(sign: Int?): Set<Pair<Boolean, Boolean>> {
            val seen = mutableSetOf<Pair<Boolean, Boolean>>()
            phone(feels(popOut = true, sign = sign)) { p ->
                var last: BuddyOut? = null
                fun look() { p.out?.let { now -> last?.let { if (it.on == now.on && it.at.x != now.at.x) seen += (now.at.x > it.at.x) to now.mirrored }; last = now } }
                until(16_000, ::look) { p.there && p.out!!.clip == BuddyClips.NOW }
                p.walk.call()
                until(16_000, ::look) { p.out == null }
            }
            return seen
        }
        assertEquals(setOf(true to true, false to false), ways(null))
        assertEquals(setOf(true to false, false to false), ways(2))
    }

    @Test
    fun `with the list on the other side it goes the other way`() = phone(feels(popOut = true), foot = BuddyFoot(BuddyLedge(358f, 650f, 820f), 562f), ledge = BuddyLedge(0f, 334f, 700f)) { p ->
        val first = mutableListOf<Float>()
        until(16_000, { p.out?.let { first += it.at.x } }) { p.there && p.out!!.clip == BuddyClips.NOW }
        assertEquals(560f, first.first())
        assertTrue(first.zipWithNext().count { (a, b) -> b > a } <= 1, "it only goes to the left, but for the seam")
        assertTrue(first.any { it == 358f - 32 } && first.any { it == 334f + 30 }, "past the end of the one, and in over that of the other")
        p.walk.call()
        until(16_000) { p.out == null }
    }

    @Test
    fun `it stands still for its answer to a touch and goes on after it`() = phone(feels(popOut = true)) { p ->
        until(9_000) { p.out != null && p.x > 250 }
        p.state.value = p.state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, sheet))
        pass(200)
        val stood = p.x
        pass(1_000)
        assertEquals(BuddyOut(BuddySpot(stood, 820f), BuddyClips.NOW, mirrored = true, on = BuddyGround.FOOT), p.out)
        p.state.value = p.state.value.copy(act = null)
        until(16_000) { p.there }
    }
}
