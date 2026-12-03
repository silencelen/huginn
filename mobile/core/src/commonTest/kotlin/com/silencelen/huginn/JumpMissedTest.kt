package com.silencelen.huginn

import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.EarlierPager
import com.silencelen.huginn.ui.HistoryWindow
import com.silencelen.huginn.ui.TranscriptWindow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A ruler jump that does not show its row tells the person (D3 fix 2, re-check item 3). */
class JumpMissedTest {

    private val index = PersonIndex(listOf(PersonMark(100, text = "far back"), PersonMark(9000, text = "newest")), size = 9500)

    private fun pager(scope: kotlinx.coroutines.CoroutineScope, read: suspend (Long) -> TranscriptPage): Pair<EarlierPager, () -> TranscriptWindow> {
        var w = HistoryWindow.tail(
            TranscriptWindow(),
            TranscriptPage(events = listOf(TranscriptEvent(seq = 1, kind = "assistant", text = "tail")), windowStart = 9400, nextOffset = 9500),
            reading = false,
        )
        val p = EarlierPager(
            scope = scope,
            start = { w.start },
            read = read,
            put = { older -> w = HistoryWindow.prepend(w, older) },
            index = { index },
            far = { at -> if (HistoryWindow.isFar(w, at)) HistoryWindow.farEnd(index, at) else null },
            around = { pages, end -> w = HistoryWindow.around(w, pages, end) },
        )
        return p to { w }
    }

    @Test
    fun `a jump whose pages fail is told, with the message's words`() = runTest {
        val (p, _) = pager(this) { throw IllegalStateException("busy") }
        assertFalse(p.loadUntil(100))
        assertEquals(100L, p.missed.value?.at)
        assertEquals("far back", p.missed.value?.preview)
    }

    @Test
    fun `a row the list cannot find is not claimed as shown, and a jump that leaving ended is no miss`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val (p, _) = pager(this) { until ->
            gate.await()
            TranscriptPage(
                events = listOf(TranscriptEvent(seq = 1, kind = "user", text = "far back", at = 100)),
                windowStart = 0, nextOffset = until,
            )
        }
        val walk = async { p.loadUntil(100) }
        runCurrent()
        p.reset()
        gate.complete(Unit)
        runCurrent()
        assertTrue(walk.isCompleted)
        assertNull(p.missed.value, "leaving the session is not a miss")
        assertTrue(p.loadUntil(100))
        val r = p.reveal.value!!
        p.notShown(r)
        assertNull(p.reveal.value, "the reveal is handed back")
        assertEquals(r, p.missed.value, "and the line says the jump did not land")
        assertTrue(p.loadUntil(100))
        assertNull(p.missed.value, "the next jump clears the line")
    }
}
