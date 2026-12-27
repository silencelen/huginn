package com.silencelen.huginn.ui.buddy

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.GardenLaunch
import com.silencelen.huginn.ui.GardenStroll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What the family does together: who is there for that and where, and how long its rockets burn. */
class GardenTogetherTest {
    private val sheet = BuddySheet(key = "a", size = 4, palette = mapOf("a" to "#ffffff"), frames = listOf(listOf("....", ".aa.", ".aa.", "....")), clips = mapOf("now" to listOf(listOf(0.0, 500.0))))
    private val plays = GardenBusy(
        "plays", at = listOf(578, 240), right = true, tune = "w7",
        things = listOf(GardenWith("old-9", listOf(619, 232)), GardenWith("drum", listOf(619, 244)), GardenWith("old-12", listOf(676, 240)), GardenWith("old-fashioned", listOf(1, 2)), GardenWith("guitar", listOf(578, 240), front = true)),
    )
    private fun garden(busy: GardenBusy? = plays, outing: GardenOuting? = null, things: Set<String> = plays.things.mapTo(HashSet()) { it.id }) = GardenState(garden = Garden(busy = busy, outing = outing), things = things.associateWith { sheet })

    @Test
    fun `all who play are those the server names and whose pictures are here`() {
        val band = garden().band()!!
        assertEquals(listOf(9 to (619 to 232), 12 to (676 to 240)), band.players.map { it.generation to it.at })
        assertEquals("w7" to (578 to 240), band.there.tune to band.there.at)
        assertEquals(578 - GardenStroll.BODY..676 + GardenStroll.BODY, band.all, "with all of the two at the ends")
        assertEquals(listOf(12), garden(things = setOf("old-12", "guitar")).band()!!.players.map { it.generation })
        assertNull(garden(busy = plays.copy(does = "digs")).band())
        assertNull(garden(busy = null).band())
        assertNull(garden(busy = plays.copy(at = null)).band())
        assertNull(garden(outing = GardenOuting(seq = 1, phase = GardenOuting.THERE, at = listOf(1_400, 240))).band(), "it is on its trip")
    }

    @Test
    fun `where all of them play is known before their pictures are here`() {
        assertEquals(578 - GardenStroll.BODY..676 + GardenStroll.BODY, garden(things = emptySet()).band()!!.all)
        assertEquals(578 - GardenStroll.BODY..676 + GardenStroll.BODY, garden(things = setOf("old-9")).band()!!.all)
    }

    @Test
    fun `what somebody can take hold of is where its picture is drawn`() {
        assertEquals(GardenPlace(x = 101, y = 201, wide = 2, tall = 2), sheet.copy(foot = listOf(1, 3)).placed(101 to 203))
        // One of the family has its foot in the middle of its last row.
        assertEquals(GardenPlace(x = 100, y = 201, wide = 2, tall = 2), sheet.placed(101 to 203))
    }

    @Test
    fun `none of its rockets burns longer than until the last of them is said to be out`() {
        assertEquals(GardenLaunch.OPENS_MS, listOf("flower", "heart", "willow", "rings").maxOf { opensInto(it).ms })
    }

    @Test
    fun `each opens into what the server calls that`() {
        assertEquals(listOf("FLOWER", "HEART", "WILLOW", "RINGS"), listOf("flower", "heart", "willow", "rings").map { opensInto(it).name })
        assertEquals("FLOWER", opensInto("whale").name, "nobody knows that here")
    }
}
