package com.silencelen.huginn

import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.EarlierLoad
import com.silencelen.huginn.ui.StreamWindow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Agent streams load like the conversation (D3 fix 2, principle D). The first two
 * tests are the re-check's (item 6), moved onto the path both clients now take for
 * a picked agent: a [StreamWindow], whose tail lands through HistoryWindow.tail and
 * whose pager is the conversation's [com.silencelen.huginn.ui.EarlierPager], in
 * place of the removed 1800-event stop and the tail merge that trimmed.
 */
class AgentStreamsWindowTest {

    private fun said(seq: Int, text: String) = TranscriptEvent(seq = seq, kind = "assistant", text = text)

    /** Where the walk back used to stop (the removed MAX_AGENT_PAGED_EVENTS). */
    private val oldCap = 1800

    /**
     * Item 6. The fix stopped an agent's walk back at 1800 events: the automatic
     * load AND the Retry row's load (both went through a start that was null), and
     * the pager stayed IDLE, the state in which the list draws neither the loading
     * line nor the retry row. Past 1800 events the agent's earlier history could
     * not be reached at all, and nothing at the top said the stream does not start there.
     */
    @Test
    fun `past the agent cap the person can still reach the agent's earlier history by hand, or is told`() = runTest {
        val stream = StreamWindow()
        stream.land(TranscriptPage(events = (1..oldCap).map { said(it, "a$it") }, windowStart = 50_000, nextOffset = 90_000), coldRead = false)
        val asked = mutableListOf<Long>()
        val pager = stream.pager(
            scope = this,
            read = { _, until -> asked += until; TranscriptPage(events = listOf(said(1, "older")), windowStart = until - 1000, nextOffset = until) },
        )
        assertTrue(stream.window.page!!.windowStart > 0L, "premise: the agent's stream has history above what is loaded")
        pager.loadEarlier()
        runCurrent()
        val manual = pager.loadEarlier(retry = true)
        runCurrent()
        assertTrue(
            manual || pager.load.value != EarlierLoad.IDLE,
            "past $oldCap events nothing reaches the agent's earlier history (Retry asked $asked) and " +
                "the pager stays ${pager.load.value}: no row at the top says the stream does not start there",
        )
    }

    /**
     * Item 6, the original "rows vanish under the reader". A reader scrolled up a
     * live agent's stream (a page landed above, they are not following); the agent
     * then writes 300 events. The tail used to be merged with a trim of the oldest
     * rows, the ones the reader scrolled up to. It now lands through
     * HistoryWindow.tail, which stops taking the tail rather than trim them.
     */
    @Test
    fun `a reader who scrolled up a live agent's stream never has its rows trimmed under them`() = runTest {
        val stream = StreamWindow()
        stream.land(TranscriptPage(events = (1 until oldCap).map { said(it, "a$it") }, windowStart = 50_000, nextOffset = 90_000), coldRead = false)
        val pager = stream.pager(
            scope = this,
            read = { _, until -> TranscriptPage(events = (1..400).map { said(it, "old$it") }, windowStart = until - 10_000, nextOffset = until) },
        )
        assertTrue(pager.loadEarlier())
        runCurrent()
        stream.reading = true
        val top = stream.window.page!!.events.first().text
        assertEquals("old1", top, "premise: the page above landed")
        stream.land(TranscriptPage(events = (1..300).map { said(it, "new$it") }, windowStart = 90_000, nextOffset = 95_000), coldRead = false)
        assertEquals(top, stream.window.page!!.events.first().text, "the row the reader scrolled up to went")
        assertEquals(90_000L, stream.window.end, "the window stops where the new rows begin: they load below, no silent gap")
    }

    @Test
    fun `a detached agent stream loads the pages below as appd ends them, then follows the tail again`() = runTest {
        val stream = StreamWindow()
        stream.land(TranscriptPage(events = (1..2300).map { said(it, "a$it") }, windowStart = 10_000, nextOffset = 33_000), coldRead = false)
        stream.reading = true
        stream.land(TranscriptPage(events = (1..200).map { said(it, "b$it") }, windowStart = 33_000, nextOffset = 35_000), coldRead = false)
        assertEquals(33_000L, stream.window.end, "premise: past the ceiling the reader's window stopped taking the tail")
        val reads = mutableListOf<Pair<Long?, Long>>()
        val pager = stream.pager(
            scope = this,
            // appd ends a read at most 1000 bytes on here (its byte cap), at a record every 10 bytes.
            read = { offset, until ->
                reads += offset to until
                val end = minOf(until, (offset ?: 0L) + 1000L)
                TranscriptPage(events = ((offset ?: 0L) until end step 10).mapIndexed { i, b -> said(i + 1, "r$b") }, windowStart = offset ?: 0L, nextOffset = end)
            },
        )
        assertTrue(pager.loadLater())
        runCurrent()
        assertEquals(34_000L, stream.window.end, "a page cut short lands as it is; the window stays detached")
        assertTrue(pager.loadLater())
        runCurrent()
        assertNull(stream.window.end, "the window reached the tail's offset and follows the tail again")
        assertEquals(listOf<Pair<Long?, Long>>(33_000L to 35_000L, 34_000L to 35_000L), reads)
        assertFalse(pager.loadLater(), "nothing below an attached window")
    }

    @Test
    fun `Jump to latest on an agent stream reads the tail cold, and a restart opens the window again`() {
        val stream = StreamWindow()
        stream.land(TranscriptPage(events = (1..2300).map { said(it, "a$it") }, windowStart = 10_000, nextOffset = 33_000, claudeSessionId = "s1"), coldRead = false)
        assertFalse(stream.backToLatest(), "attached: nothing to jump to")
        stream.reading = true
        stream.land(TranscriptPage(events = (1..200).map { said(it, "b$it") }, windowStart = 33_000, nextOffset = 35_000, claudeSessionId = "s1"), coldRead = false)
        assertTrue(stream.backToLatest())
        assertNull(stream.tailFrom(), "the next tail read is cold")
        assertTrue(stream.land(TranscriptPage(events = listOf(said(1, "latest")), windowStart = 34_900, nextOffset = 35_000, claudeSessionId = "s1"), coldRead = true))
        assertNull(stream.window.end)
        assertEquals(listOf("latest"), stream.window.page!!.events.map { it.text })
        assertEquals(35_000L, stream.tailFrom())
        assertTrue(stream.land(TranscriptPage(events = listOf(said(1, "other run")), windowStart = 0, nextOffset = 80, claudeSessionId = "s2"), coldRead = false))
        assertNull(stream.tailFrom(), "another run under the same id: the next read opens it from its tail")
    }
}
