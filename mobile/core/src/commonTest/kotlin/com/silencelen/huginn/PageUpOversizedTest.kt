package com.silencelen.huginn

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.EarlierLoad
import com.silencelen.huginn.ui.EarlierPager
import com.silencelen.huginn.ui.HistoryWindow
import com.silencelen.huginn.ui.TranscriptWindow
import com.silencelen.huginn.ui.prependTranscriptPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Paging up past a record longer than appd's whole read window (64 MiB), which no page
 * can hold. The daemon stand-in reads `until` as lib/transcript.js does: the newest
 * [LIMIT] records that lie whole inside the window ending there. When the window holds
 * no whole record, an appd that steps over ([Appd.stepsOver], pinned against the real
 * file by transcript-page-up-oversized.test.js) answers with a page of one system line
 * that starts where the record starts and ends at `until`; an older appd answers with
 * no record at the same windowStart, which the pager takes as a page that reaches no
 * further back.
 *
 * The step's page uses only fields every client reads, so the pager is unchanged:
 * these are guards that it lands as any page does, that a Retry after it goes on from
 * it, and that against an older appd the top keeps today's retry line.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PageUpOversizedTest {

    private class Appd(sizes: List<Long>, val stepsOver: Boolean) {
        val count = sizes.size
        val starts = LongArray(count + 1).also { s -> sizes.forEachIndexed { i, b -> s[i + 1] = s[i] + b } }
        val size: Long get() = starts[count]

        /** Every `until` read, in order. */
        val log = ArrayList<Long>()

        /** Reads that fail once (a dropped connection, a daemon restart). */
        val failOnce = HashSet<Long>()

        /** The first record starting at or after [b]. */
        private fun firstAtOrAfter(b: Long): Int {
            var lo = 0
            var hi = count
            while (lo < hi) {
                val m = (lo + hi) ushr 1
                if (starts[m] >= b) hi = m else lo = m + 1
            }
            return lo
        }

        /** How many records end at or before [b]. */
        private fun wholeBefore(b: Long): Int {
            var lo = 0
            var hi = count
            while (lo < hi) {
                val m = (lo + hi + 1) ushr 1
                if (starts[m] <= b) lo = m else hi = m - 1
            }
            return lo
        }

        private fun read(u: Long, cold: Boolean): TranscriptPage {
            val end = wholeBefore(minOf(u, size))
            val first = firstAtOrAfter(maxOf(0L, u - WINDOW))
            if (first < end) {
                val from = maxOf(first, end - LIMIT)
                return TranscriptPage(
                    events = (from until end).mapIndexed { k, i -> TranscriptEvent(seq = k + 1, kind = "assistant", text = "r$i") },
                    windowStart = starts[from], nextOffset = u, truncated = from > 0, claudeSessionId = "cs",
                )
            }
            // No whole record in the window: the record ending at `u` is longer than it.
            // A tail read (and an older appd's page) draws nothing and starts at `u`.
            if (cold || !stepsOver || end == 0) return TranscriptPage(windowStart = u, nextOffset = u, truncated = true, claudeSessionId = "cs")
            val at = starts[end - 1]
            return TranscriptPage(
                events = listOf(TranscriptEvent(seq = 1, kind = "system", text = "One record was too large to show (${(u - at) shr 20} MB)")),
                windowStart = at, nextOffset = u, truncated = at > 0, claudeSessionId = "cs",
            )
        }

        fun until(u: Long): TranscriptPage {
            log += u
            if (failOnce.remove(u)) throw HuginnClient.HuginnException(503, "busy")
            return read(u, cold = false)
        }

        fun tail(): TranscriptPage = read(size, cold = true)
    }

    /** A session's list, wired as SessionLoads (phone) and SessionController (desktop) wire it. */
    private class Screen(scope: CoroutineScope, val a: Appd) {
        var w: TranscriptWindow = HistoryWindow.tail(TranscriptWindow(), a.tail(), reading = false)
        val pager = EarlierPager(
            scope = scope,
            start = { w.start ?: w.page?.windowStart },
            read = { until -> a.until(until) },
            put = { older -> w = HistoryWindow.prepend(w, older) },
        )

        fun start(): Long? = w.start ?: w.page?.windowStart

        fun shown(): List<String> = w.page!!.events.map { if (it.kind == "system") SKIPPED else it.text!! }
    }

    /** What the window should show once it reaches the start: every record, each one too large as one line. */
    private fun expected(sizes: List<Long>): List<String> = sizes.mapIndexed { i, b -> if (b > WINDOW) SKIPPED else "r$i" }

    @Test
    fun `paging up steps over every record too large to read, says each once at its place, and reaches the start`() = runTest {
        // The first record too large, one between small ones, two in a row, and one
        // exactly at the window (read whole) next to one a byte over it.
        val sizes = listOf(70 * MIB) + List(300) { 2_000L } + listOf(70 * MIB) + List(250) { 3_000L } +
            listOf(70 * MIB, 66 * MIB) + List(200) { 1_000L } + listOf(WINDOW) + List(150) { 1_000L } +
            listOf(WINDOW + 1) + List(500) { 1_000L }
        val a = Appd(sizes, stepsOver = true)
        val s = Screen(backgroundScope, a)
        // The list asks on every frame the reader is near the top.
        var frames = 0
        while (s.start() != 0L && frames < 60) {
            s.pager.loadEarlier()
            runCurrent()
            frames++
            assertTrue(s.pager.load.value != EarlierLoad.FAILED, "the top failed at ${s.start()} after reads ${a.log}")
        }
        assertEquals(0L, s.start(), "the start of the conversation was not reached in $frames frames: reads ${a.log}")
        assertEquals(a.log.size, a.log.toSet().size, "a read was asked twice: ${a.log}")
        assertEquals(expected(sizes), s.shown(), "every record in order, each one too large said once at its place")
    }

    @Test
    fun `a Retry after the step goes on from where the step began and never reads the step again`() = runTest {
        val sizes = List(300) { 2_000L } + listOf(70 * MIB) + List(600) { 1_000L }
        val a = Appd(sizes, stepsOver = true)
        val big = 300
        // The page above the step fails once.
        a.failOnce += a.starts[big]
        val s = Screen(backgroundScope, a)
        repeat(10) { s.pager.loadEarlier(); runCurrent() }
        assertEquals(EarlierLoad.FAILED, s.pager.load.value, "the page above the step failed: the retry line")
        assertEquals(a.starts[big], s.start(), "the step landed: the top is where the big record starts")
        val reads = a.log.size
        repeat(5) { s.pager.loadEarlier(); runCurrent() }
        assertEquals(reads, a.log.size, "no read per frame while the top is the retry line")
        assertTrue(s.pager.loadEarlier(retry = true))
        runCurrent()
        repeat(10) { s.pager.loadEarlier(); runCurrent() }
        assertEquals(0L, s.start(), "the Retry went on to the start: reads ${a.log}")
        assertEquals(1, a.log.count { it == a.starts[big + 1] }, "the step was read once: ${a.log}")
        assertEquals(2, a.log.count { it == a.starts[big] }, "the page that failed, then its Retry: ${a.log}")
        assertEquals(a.log.size - 1, a.log.toSet().size, "no other read twice: ${a.log}")
        assertEquals(expected(sizes), s.shown())
    }

    @Test
    fun `against an older appd the top stops below the record with the retry line, as today, one read per Retry`() = runTest {
        val sizes = List(300) { 2_000L } + listOf(70 * MIB) + List(600) { 1_000L }
        val a = Appd(sizes, stepsOver = false)
        val s = Screen(backgroundScope, a)
        repeat(10) { s.pager.loadEarlier(); runCurrent() }
        assertEquals(EarlierLoad.FAILED, s.pager.load.value, "a page that reaches no further back is the retry line")
        assertEquals(a.starts[301], s.start(), "the window stops right below the record")
        val shownBefore = s.shown()
        val reads = a.log.size
        repeat(5) { s.pager.loadEarlier(); runCurrent() }
        assertEquals(reads, a.log.size, "the list's asks do not become a read per frame")
        repeat(3) {
            assertTrue(s.pager.loadEarlier(retry = true))
            runCurrent()
            assertEquals(EarlierLoad.FAILED, s.pager.load.value)
        }
        assertEquals(reads + 3, a.log.size, "each Retry is one read")
        assertEquals(List(3) { a.starts[301] }, a.log.takeLast(3), "of the same page, as today")
        assertEquals(shownBefore, s.shown(), "and the view is untouched")
    }

    @Test
    fun `a cold open on a newest record too large to read shows nothing, and the first page up steps over it`() = runTest {
        val sizes = List(200) { 1_000L } + listOf(70 * MIB)
        val a = Appd(sizes, stepsOver = true)
        val s = Screen(backgroundScope, a)
        assertEquals(emptyList<String>(), s.shown(), "the tail read draws nothing, as before")
        repeat(10) { s.pager.loadEarlier(); runCurrent() }
        assertEquals(0L, s.start())
        assertEquals(listOf(a.size, a.starts[200]), a.log, "one read per page, none twice")
        assertEquals(expected(sizes), s.shown())
    }

    @Test
    fun `the step's page as appd sends it decodes with the client's settings and lands as one note line`() = runTest {
        // lib/transcript.js's answer for a page ending right below a 70 MiB record, as the
        // session transcript route sends it (the reader's page plus the route's own fields).
        val wire = """{"events":[{"seq":1,"kind":"system","ts":null,"sidechain":false,""" +
            """"text":"One record was too large to show (70 MB)"}],"deliveredQueued":[],"nextOffset":73400421,""" +
            """"windowStart":101,"truncated":true,"title":null,"customTitle":null,"customTitles":[],""" +
            """"permissionMode":null,"model":null,"gitBranch":null,"cwd":null,"effort":null,"fast":null,""" +
            """"lastActivityTs":null,"modelDisplay":null,"state":"idle","claudeSessionId":"cs","activity":null,""" +
            """"tasks":[],"bgAgents":0}"""
        // HuginnClient's own settings.
        val page = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
            .decodeFromString(TranscriptPage.serializer(), wire)
        val note = page.events.single()
        assertEquals("system", note.kind)
        assertEquals("One record was too large to show (70 MB)", note.text)
        assertNull(note.body, "a note line, not a card to open")
        assertNull(note.at)
        var start: Long? = 73400421
        var shown: TranscriptPage? = TranscriptPage(
            events = listOf(TranscriptEvent(seq = 1, kind = "assistant", text = "below")),
            windowStart = 73400421, nextOffset = 73400521, claudeSessionId = "cs",
        )
        val asked = ArrayList<Long>()
        val pager = EarlierPager(
            scope = backgroundScope,
            start = { start },
            read = { until -> asked += until; page },
            put = { older -> start = older.windowStart; shown = prependTranscriptPage(shown, older) },
        )
        assertTrue(pager.loadEarlier())
        runCurrent()
        assertEquals(EarlierLoad.IDLE, pager.load.value)
        assertEquals(101L, start, "the window now starts where the record does")
        assertEquals(listOf("One record was too large to show (70 MB)", "below"), shown!!.events.map { it.text })
        assertEquals(listOf(73400421L), asked)
    }

    private companion object {
        const val LIMIT = 400
        const val MIB = 1024L * 1024
        const val WINDOW = 64 * MIB
        const val SKIPPED = "<too large>"
    }
}
