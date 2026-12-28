package com.silencelen.huginn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The garden among the phone's screens. */
class GardenTabTest {
    @Test
    fun `it is a tab, comes back after a rebuild, and what is opened from it leads back to it`() {
        assertEquals(Dest.Garden, keyToDest(destToKey(Dest.Garden)))
        assertNull(backFrom(Dest.Garden, 7))
        for (from in listOf(Dest.Settings, Dest.Scratchpads)) {
            assertEquals("$from", Dest.Garden, backFrom(from, 7))
            // The others' numbers are as they were.
            assertEquals("$from", listOf(Dest.Chats, Dest.Sessions, Dest.Status, Dest.Rounds), (0..3).map { backFrom(from, it) })
        }
    }

    /** The bar and the rail are drawn in one place each, and a tab that is in only one of them is lost on an unfolded phone. */
    @Test
    fun `it is in the bar and in the rail, behind the same question`() {
        val source = File("src/main/kotlin/com/silencelen/huginn/MainActivity.kt").readText()
        for (item in listOf("NavigationBarItem", "NavigationRailItem")) assertTrue(item, "if (gardenTab) $item(" in source)
        assertEquals(2, Regex("is Dest\\.Garden -> gardenPane\\(\\)").findAll(source).count())
        // Hidden in the settings, which are open over it, it is not there to go back to.
        assertTrue("LaunchedEffect(noGarden, dest) { if (noGarden && dest is Dest.Garden)" in source)
        // Seen there it is followed, as anywhere else it is seen.
        assertTrue("vm.buddy.see(buddyHere, still = animationsOff(ctx), page = meadow, garden = inGarden)" in source)
    }

    /** What is offered in its meadow, over whatever is on the screen, is to be seen in the garden: only where that has its tab. */
    @Test
    fun `its meadow leads to its works and to its diary, in the garden of this very buddy`() {
        val source = File("src/main/kotlin/com/silencelen/huginn/MainActivity.kt").readText().substringAfter("    BuddyInMeadow(\n").substringBefore("\n    )\n")
        for (way in listOf("onWork = { work: BuddyWork -> vm.buddy.visit.goTo(work, ", "onDiary = { vm.buddy.visit.read(")) {
            assertTrue(way, "${way}vm.buddy.keeper.state.value.view?.family); tab = GARDEN_TAB; dest = Dest.Garden }.takeIf { gardenTab }," in source)
        }
        val sheet = File("src/main/kotlin/com/silencelen/huginn/buddy/BuddyOnPhone.kt").readText()
        // The one bubble of its things that has no house is the diary.
        assertTrue("{ house -> close(); if (house == null) onDiary() else onHouse(house) }" in sheet)
    }

    /** On a small phone the longest name is smaller than it was meant to be. Alone it would look like a mistake. */
    @Test
    fun `the names of the bar are all of one size`() {
        val source = File("src/main/kotlin/com/silencelen/huginn/MainActivity.kt").readText()
        val names = source.substringAfter("val names = listOfNotNull(").substringBefore(")\n")
        val labels = Regex("label = \\{ TabName\\(([^,]+), names\\) \\}").findAll(source.substringAfter("NavigationBar {").substringBefore("snackbarHost")).map { it.groupValues[1] }.toList()
        assertEquals(5, labels.size)
        for (label in labels) assertTrue(label, label in names)
    }
}
