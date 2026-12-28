package com.silencelen.huginn

import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.widget.BuddyTouched
import com.silencelen.huginn.widget.DRAWN_MS
import com.silencelen.huginn.widget.GLAD_MS
import com.silencelen.huginn.widget.GLAD_STEP_MS
import com.silencelen.huginn.widget.GLAD_TIMES
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The buddy is touched on the launcher: how long it is glad about that, and what is to be seen of it. */
@OptIn(ExperimentalCoroutinesApi::class)
class BuddyTouchedTest {
    private val steps = listOf(160L, 160, 160, 160, 160, 320).mapIndexed { n, ms -> BuddyStep(n, ms) }

    private fun anew(at: Long) { assertTrue(BuddyTouched.begins(at)) }
    private suspend fun over() { BuddyTouched.last.value?.let { BuddyTouched.isGlad(it, emptyList(), moves = false) {} } }

    @Test
    fun `it goes through its answer as slowly as a launcher takes pictures, and is itself again after that`() = runTest {
        over()
        val began = currentTime
        val all = mutableListOf<Pair<Int?, Long>>()
        anew(1_000)
        BuddyTouched.isGlad(1_000, steps, moves = true) { all += it to currentTime - began }
        assertEquals(List(GLAD_TIMES) { steps.indices.toList() }.flatten() + null, all.map { it.first })
        assertTrue("$all", all.zipWithNext().all { (a, b) -> b.second - a.second >= GLAD_STEP_MS })
        assertTrue("$all", all.last().second <= GLAD_MS)
        assertEquals(GLAD_MS, currentTime - began)
        assertNull(BuddyTouched.last.value)
    }

    @Test
    fun `the second tap is for its garden for as long as it is glad, and a later one is the first again`() = runTest {
        over()
        anew(50_000)
        assertFalse(BuddyTouched.begins(50_200))
        assertEquals(GLAD_MS, BuddyTouched.shows(50_000, 52_000))
        assertFalse(BuddyTouched.begins(52_000 + GLAD_MS - 1))
        assertEquals(50_000L, BuddyTouched.last.value)
        // What showed it was gone before its answer was over: it does not stay glad for ever.
        anew(52_000 + GLAD_MS)
        over()
        anew(52_000 + GLAD_MS + 1)
        // A phone that was started anew counts from nothing.
        anew(10)
        over()
    }

    @Test
    fun `an answer to an earlier touch does not end that to the last one`() = runTest {
        over()
        anew(1_000)
        val first = launch { BuddyTouched.isGlad(1_000, steps, moves = true) {} }
        testScheduler.advanceTimeBy(100)
        anew(1_000 + DRAWN_MS)
        first.join()
        assertEquals(1_000 + DRAWN_MS, BuddyTouched.last.value)
        over()
    }

    @Test
    fun `an answer that takes long is over in time as well`() = runTest {
        over()
        val began = currentTime
        val all = mutableListOf<Int?>()
        anew(1_000)
        BuddyTouched.isGlad(1_000, List(12) { BuddyStep(it, 500) }, moves = true) { all += it }
        assertEquals(GLAD_MS, currentTime - began)
        assertEquals((0 until (GLAD_MS / 500).toInt()).toList() + null, all)
        // Whoever comes to it later has what is left of it.
        all.clear()
        anew(20_000)
        BuddyTouched.isGlad(20_000, List(12) { BuddyStep(it, 500) }, moves = true, all = 1_100) { all += it }
        assertEquals(listOf(0, 1, null) to GLAD_MS + 1_100, all to currentTime - began)
    }

    @Test
    fun `it is glad about a touch for as long as that takes, whoever asks`() = runTest {
        over()
        anew(1_000)
        // Nobody has seen anything of it yet.
        assertEquals(listOf(true, true, false, false), listOf(1_000, 999 + DRAWN_MS, 1_000 + DRAWN_MS, 999).map { BuddyTouched.lasts(1_000, it) })
        assertEquals(GLAD_MS, BuddyTouched.shows(1_000, 3_000))
        assertEquals("a second one shows no more of it", GLAD_MS - 500, BuddyTouched.shows(1_000, 3_500))
        assertEquals(listOf(true, false), listOf(2_999 + GLAD_MS, 3_000 + GLAD_MS).map { BuddyTouched.lasts(1_000, it) })
        assertFalse(BuddyTouched.lasts(null, 1_000))
        assertFalse("there is a later one", BuddyTouched.ends(999))
        assertTrue(BuddyTouched.ends(1_000))
        assertFalse("that is known", BuddyTouched.ends(1_000))
        assertNull(BuddyTouched.last.value)
    }

    @Test
    fun `where nothing moves it has one look`() = runTest {
        over()
        val all = mutableListOf<Int?>()
        anew(1_000)
        BuddyTouched.isGlad(1_000, steps, moves = false) { all += it }
        assertEquals(emptyList<Int?>(), all)
        assertNull(BuddyTouched.last.value)
    }
}
