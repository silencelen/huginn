package com.silencelen.huginn.ui

import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionAsks
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** When the words for a time are other ones: a clock sleeps until then, so it must be neither later nor for nothing. */
class AgesNextTest {
    private val now = 1_760_000_000_000L
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour
    private val spans = listOf(1L, 999, 30_000, min - 1, min, min + 1, 5 * min, hour - 1, hour, hour + 1, 7 * hour, day - 1, day, day + 1, 2 * day - 1, 2 * day, 9 * day + 5, 400 * day)

    @Test
    fun `an age changes at that moment and not before`() {
        for (ago in spans + 0L) {
            val at = now - ago
            val next = TimeWords.nextIn(at, now)!!
            for (says in listOf<(Long) -> String>({ TimeWords.shortMs(at, it) }, { TimeWords.agoMs(at, it) })) {
                assertEquals(says(now), says(now + next - 1), "$ago ago")
                assertNotEquals(says(now), says(now + next), "$ago ago")
            }
        }
    }

    @Test
    fun `what comes counts down the same way`() {
        for (left in spans) {
            val at = now + left
            val next = TimeWords.nextIn(at, now)!!
            assertEquals(untilWords(at, now), untilWords(at, now + next - 1), "in $left")
            assertNotEquals(untilWords(at, now), untilWords(at, now + next), "in $left")
        }
    }

    @Test
    fun `where there is no time there is nothing to wait for`() {
        assertNull(TimeWords.nextIn(null, now))
        assertNull(TimeWords.nextIn(0, now))
        assertTrue(TimeWords.nextIn(1, now)!! > 0)
    }

    @Test
    fun `a session that asks says something else once its time is up and with each day`() {
        fun session(since: Long, until: Long? = null) = Session(name = "orchard", state = "attention", asks = SessionAsks(text = "Which one?", since = since, waitsUntil = until))
        val fmt = TimeFormat()
        for (s in listOf(session(now - 5 * min), session(now - 5 * min, now + 20 * min), session(now - day - 1), session(now - 3 * day))) {
            val next = PromptGate.rowSinceNextIn(s, now)!!
            assertEquals(PromptGate.rowSince(s, now, fmt), PromptGate.rowSince(s, now + next - 1, fmt))
            assertNotEquals(PromptGate.rowSince(s, now, fmt), PromptGate.rowSince(s, now + next, fmt))
        }
        assertNull(PromptGate.rowSinceNextIn(session(0), now))
        assertNull(PromptGate.rowSinceNextIn(Session(name = "orchard"), now))
    }
}
