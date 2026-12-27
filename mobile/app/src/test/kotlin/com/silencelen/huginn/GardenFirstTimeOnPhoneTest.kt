package com.silencelen.huginn

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Whoever opens the garden on a phone for the first time since the app has begun. */
class GardenFirstTimeOnPhoneTest {
    /** The page is only there once the server has answered. How often it had before that is asked as they open it. */
    @Test
    fun `it goes by the first answer and not by the second`() {
        val opens = File("src/main/kotlin/com/silencelen/huginn/buddy/BuddyOnPhone.kt").readText().substringAfter("fun BuddyInGarden(").substringBefore("\n}\n")
        assertTrue("val before = remember { buddy.garden.state.value.reads }" in opens.substringBefore("when {"))
        assertTrue(", before = before," in opens.substringAfter("GardenPage("))
    }
}
