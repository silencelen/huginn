package com.silencelen.huginn

import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.PageNumbers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** A chat's rows keep their numbers from one reading of its page to the next. */
class PageNumbersTest {
    private fun page(range: IntRange) = range.mapIndexed { n, i -> TranscriptEvent(seq = n + 1, kind = if (i % 3 == 0) "user" else "assistant", ts = 100L + i / 2, text = "row $i") }
    private fun numbers(events: List<TranscriptEvent>) = events.associate { it.text to it.seq }

    @Test
    fun `a page that begins further down keeps the numbers`() {
        var held = page(1..400)
        val at = numbers(held)
        for (last in 401..460) {
            held = PageNumbers.goOn(held, page(last - 399..last))
            assertEquals(400, held.size)
            for ((text, seq) in numbers(held)) if (text in at) assertEquals(at[text], seq, "$text after $last")
        }
        assertEquals((61..460).toList(), held.map { it.seq })
    }

    @Test
    fun `one that begins where it did is left as it is`() {
        val now = page(1..12)
        assertSame(now, PageNumbers.goOn(page(1..10), now))
        assertSame(now, PageNumbers.goOn(emptyList(), now))
        assertEquals(emptyList(), PageNumbers.goOn(now, emptyList()))
    }

    @Test
    fun `an output that has come makes no other row of it`() {
        val before = listOf(TranscriptEvent(seq = 1, kind = "user", ts = 1, text = "a"), TranscriptEvent(seq = 2, kind = "tool", ts = 2, name = "Bash", input = "ls"))
        val now = listOf(TranscriptEvent(seq = 1, kind = "tool", ts = 2, name = "Bash", input = "ls", result = "x", ok = true), TranscriptEvent(seq = 2, kind = "assistant", ts = 3, text = "b"))
        assertEquals(listOf(2, 3), PageNumbers.goOn(before, now).map { it.seq })
    }

    @Test
    fun `the same words said again are not taken for the first`() {
        val before = listOf("go on", "one", "go on", "two", "three").mapIndexed { n, t -> TranscriptEvent(seq = n + 1, kind = "user", ts = 5, text = t) }
        val now = listOf("go on", "two", "three", "four").mapIndexed { n, t -> TranscriptEvent(seq = n + 1, kind = "user", ts = 5, text = t) }
        assertEquals(listOf(3, 4, 5, 6), PageNumbers.goOn(before, now).map { it.seq })
    }

    @Test
    fun `a page with nothing of the old one takes none of its numbers`() =
        assertEquals((11..20).toList(), PageNumbers.goOn(page(1..10), page(500..509)).map { it.seq })
}
