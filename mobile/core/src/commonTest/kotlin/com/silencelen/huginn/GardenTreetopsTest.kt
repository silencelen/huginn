package com.silencelen.huginn

import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.treetops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Whoever has all of the land before them sees where the woods end. */
class GardenTreetopsTest {
    /** Woods up to its first row in these columns, and at 40 a mast. */
    private fun land(woods: IntRange?, behind: GardenBehind? = GardenBehind()) = GardenPicture(
        wide = 1200, tall = 300, line = 210, palette = mapOf("w" to "#204020", "g" to "#30a030"), behind = behind,
        rows = List(300) { y -> String(CharArray(1200) { x -> if (y >= 210) 'g' else if (x in 40..60 || woods != null && x in woods) 'w' else '.' }) },
    )

    @Test
    fun `the trees close in one round top of leaves, and no gap shows where the picture ends`() {
        val tops = assertNotNull(land(300..799).treetops())
        val columns = (300..799).map { it - tops.from }
        for (k in columns) assertTrue(tops.over[k] in 1..tops.high && tops.under[k] in 1..tops.low, "column ${k + tops.from}: ${tops.over[k]} ${tops.under[k]}")
        val (ends, middle) = listOf(columns.take(60) + columns.takeLast(60), columns.drop(200).take(100)).map { all -> all.map { tops.over[it] }.average() }
        assertTrue(middle > ends + 10, "round: $ends $middle")
        // It stands over a little at both sides, and nowhere goes on beside the woods.
        assertTrue(tops.from in 270..299 && tops.from + tops.over.size in 801..830)
        assertTrue(tops.under.first() <= 0 && tops.under.last() <= 0)
    }

    @Test
    fun `its leaves are some that are in the picture, and as many as it takes`() {
        val tops = assertNotNull(land(300..799).treetops())
        val it = tops.leaves
        assertTrue(it.x >= 300 && it.x + it.wide <= 800 && it.y >= 0 && it.y + it.tall <= 210, "$it")
        assertEquals(tops.high + tops.low, it.tall)
    }

    @Test
    fun `there is none without woods, nor over a land in one picture with its sky`() {
        assertNull(land(null).treetops())
        assertNull(land(300..799, behind = null).treetops())
        assertNull(GardenPicture(behind = GardenBehind()).treetops())
    }
}
