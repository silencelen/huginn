package com.silencelen.huginn

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The frame counts neither the keyboard nor the system's bar, so each host of short notices has to: what it says stood behind the keyboard otherwise. */
class NoticeAboveKeyboardTest {
    @Test
    fun `every short notice stands above the keyboard`() {
        val hosts = File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }.flatMap { f -> f.readLines().filter { Regex("""\bSnackbarHost\(""").containsMatchIn(it) }.map { f.name to it.trim() } }.toList()
        assertTrue("there is none: $hosts", hosts.isNotEmpty())
        assertEquals("these stand behind it", emptyList<Any>(), hosts.filter { "noticePadding(" !in it.second })
    }

    @Test
    fun `a conversation's foot has its room while it is there, and only then`() {
        val foot = com.silencelen.huginn.ui.FootRoom()
        val (goes, comes) = Any() to Any()
        assertEquals(0, foot.px)
        foot.takes(goes, 300); foot.takes(comes, 130)
        assertEquals("both are there for a moment", 300, foot.px)
        foot.takes(goes, 0)
        assertEquals("the one that goes takes the other one's with it", 130, foot.px)
        foot.takes(comes, 0)
        assertEquals(0, foot.px)
    }
}
