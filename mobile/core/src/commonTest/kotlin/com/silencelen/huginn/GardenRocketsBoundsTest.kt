package com.silencelen.huginn

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenBurst
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenRockets
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.ui.GardenLaunch
import com.silencelen.huginn.ui.GardenRocketing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is said of its rockets can be out of all bounds: nobody waits half an evening for one of them, and what nobody could ever look at is not there. */
class GardenRocketsBoundsTest {
    private fun burst(after: Long, at: Pair<Int, Int> = 510 to 128) = GardenBurst("flower", listOf(at.first, at.second), after, listOf("#ffd35a", "#fff4bd"))
    private val rockets = GardenRockets(
        day = "2026-12-24", why = "project", now = true, at = listOf(520, 240), from = listOf(548, 241), stand = listOf(580, 242), opens = listOf(burst(900), burst(3_150, 520 to 118), burst(5_400, 530 to 122)),
    )

    private fun launch(vararg after: Long) = GardenLaunch(GardenRocketing(rockets.copy(opens = after.map { burst(it) }), 520 to 240, 548 to 241, 580 to 242), 600 to 246, 34f)

    /** Whether it is off the ground at any time from when they are lit to the end. */
    private fun GardenLaunch.hops(): Int = (0..long step 16).map { at(it) }.zipWithNext().count { (a, b) -> a.lit != null && a.child.up == 0 && b.child.up > 0 && !b.done }

    @Test
    fun `the last of them goes up within half a minute whatever is said of it`() {
        val most = launch(900, 30_000)
        assertTrue(most.long in 30_000L..45_000L, "${most.long}")
        for (late in listOf(30_001L, 3_600_000L, Long.MAX_VALUE)) {
            val it = launch(900, late)
            assertEquals(most.long, it.long, "$late")
            assertEquals(2, it.hops(), "it hops at each of them, also at the one that is to go up after $late ms")
        }
        assertEquals(launch(900, 0).long, launch(900, -1).long)
        assertEquals(launch(0).long, launch(Long.MIN_VALUE).long)
    }

    // ------------------------------------------------------------ where nobody could ever look

    private val sheet = BuddySheet(key = "a", size = 2, frames = listOf(listOf("..", "..")))
    private val land = GardenPicture(key = "g", wide = 900, tall = 260)
    private fun there(on: GardenRockets, land: GardenPicture? = this.land) = GardenState(garden = Garden(rockets = on), rockets = sheet, land = land)

    @Test
    fun `where they are in the garden it lights them`() {
        assertEquals(GardenRocketing(rockets, 520 to 240, 548 to 241, 580 to 242), there(rockets).rocketing())
        // At its very ends as well, and one can open where there is no garden any more.
        assertNotNull(there(rockets.copy(at = listOf(0, 240), from = listOf(20, 241), stand = listOf(40, 242), opens = listOf(burst(900, -20 to 120), burst(3_150, 60 to 120)))).rocketing())
        assertNotNull(there(rockets.copy(at = listOf(899, 259), from = listOf(880, 241), stand = listOf(860, 242), opens = listOf(burst(900, 910 to 120)))).rocketing())
        // The picture is on its way still: so far nobody can say where that is.
        assertNotNull(there(rockets, land = null).rocketing())
    }

    @Test
    fun `where nobody could ever look at them there are none`() {
        for ((what, on) in listOf(
            "all of it to the left" to rockets.copy(at = listOf(-500, 240), from = listOf(-472, 241), stand = listOf(-440, 242), opens = listOf(burst(900, -510 to 128))),
            "all of it to the right" to rockets.copy(at = listOf(5_000, 240), from = listOf(5_028, 241), stand = listOf(5_060, 242), opens = listOf(burst(900, 5_010 to 128))),
            "they themselves" to rockets.copy(at = listOf(900, 240)),
            "where it lights them" to rockets.copy(from = listOf(-1, 241)),
            "where it stands" to rockets.copy(stand = listOf(1_400, 242)),
            "below the ground" to rockets.copy(at = listOf(520, 260)),
            "above the sky" to rockets.copy(stand = listOf(580, -1)),
            "one opens far away, and what there is to look at is between that and them" to rockets.copy(opens = rockets.opens + burst(7_000, 90_000 to 120)),
        )) assertNull(there(on).rocketing(), what)
    }
}
