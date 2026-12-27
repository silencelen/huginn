package com.silencelen.huginn

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wherever the phone puts a session's state into words, one that stopped over its account says that it did, and why. The words
 * are `SessionNeedsTest` in :core.
 *
 * Nothing in this module draws a screen: what is held here is that each place asks for them, and where it puts them.
 *
 * NOTE this module is on org.junit, whose argument order is (message, expected, actual).
 */
class StoppedSessionsSayWhyPhoneTest {
    private fun source(name: String): String {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        return File(root, "app/src/main/kotlin/com/silencelen/huginn/$name").readText()
    }

    @Test
    fun `its row says why, on a line of its own`() {
        val detail = source("ui/SessionsScreen.kt").substringAfter("private fun SessionRow(").substringAfter("        detail = {\n")
        assertTrue("the row says only that it needs somebody", "SessionNeeds.why(s.state, s.needs)" in detail)
        val line = detail.substringAfter("SessionNeeds.why(s.state, s.needs)").substringBefore("s.compacting")
        assertFalse("cut off where the list is a narrow column", "maxLines" in line)
        assertTrue("in another colour than what needs its person", "c.stateAttention" in line)
        assertTrue("a session that restarts still says that it stopped", "if (!restarting) SessionNeeds.why(s.state, s.needs)" in detail)
    }

    @Test
    fun `the head of its conversation says it in place of the facts`() {
        val head = source("ui/SessionScreen.kt").substringAfter("fun SessionSubtitle(")
        assertTrue("the head keeps it to itself", "SessionNeeds.why(page?.state, page?.needs)" in head)
        assertTrue("beside the four facts there is no room for it", "if (why != null) listOf(why) else" in head)
        assertTrue("cut off between the buttons of the bar", "maxLines = if (why != null) 2 else 1" in head)
    }

    @Test
    fun `the watcher's quiet line counts it among those that need somebody`() {
        val line = source("notify/WatchService.kt").substringAfter("private fun summary(").substringBefore("private fun ongoing(")
        assertTrue("it is counted as whatever its hook said last", "Fleet.states(watch)" in line)
    }
}
