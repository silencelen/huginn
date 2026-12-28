package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What it has said stands there until somebody has had the time to read it. */
class BuddyReadTest {
    private val t = 1_800_000_000_000L

    private fun view(vararg said: Pair<Long, String>, family: String = "f1") = BuddyView(family = family, buddy = Buddy(name = "Skaii"), lines = said.map { (seq, text) -> BuddyLine(seq, t, text) })
    private fun BuddyState.then(next: BuddyView) = copy(view = next, asked = askedBy(next), read = readBy(next))

    @Test
    fun `it is gone once it has been read and the next one is news again`() {
        val first = BuddyState().then(view(3L to "All green."))
        assertEquals("All green.", first.said(t)?.text)
        val read = first.copy(read = 3)
        assertNull(read.said(t))
        assertNull(read.then(view(3L to "All green.")).said(t), "nor is it there again with the next look at the server")
        assertEquals("It rains.", read.then(view(3L to "All green.", 4L to "It rains.")).said(t)?.text)
    }

    @Test
    fun `another family and one that begins anew have lines of their own`() {
        val read = BuddyState().then(view(9L to "All green.")).copy(read = 9)
        assertEquals("Hello.", read.then(view(9L to "Hello.", family = "f2")).said(t)?.text)
        assertEquals("Hello.", read.then(view(1L to "Hello.")).said(t)?.text)
    }
}
