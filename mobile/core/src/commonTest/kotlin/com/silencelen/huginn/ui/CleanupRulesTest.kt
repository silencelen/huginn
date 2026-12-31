package com.silencelen.huginn.ui

import com.silencelen.huginn.data.CleanupAction
import com.silencelen.huginn.data.CleanupAgeBucket
import com.silencelen.huginn.data.CleanupAuto
import com.silencelen.huginn.data.CleanupDeleteResult
import com.silencelen.huginn.data.CleanupItem
import com.silencelen.huginn.data.CleanupReport
import com.silencelen.huginn.data.CleanupTranscripts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Server storage page's words and sums. NOTE kotlin.test's order is (expected, actual, message). */
class CleanupRulesTest {

    private val gb = 1L shl 30
    private val mb = 1L shl 20

    @Test
    fun `sizes read the way a person says them`() {
        assertEquals("0 B", CleanupWords.bytes(0))
        assertEquals("512 B", CleanupWords.bytes(512))
        assertEquals("4 KB", CleanupWords.bytes(4096))
        assertEquals("980 MB", CleanupWords.bytes(980 * mb))
        assertEquals("12.4 GB", CleanupWords.bytes((12.4 * gb).toLong()))
        assertEquals("3.2 GB", CleanupWords.bytes((3.2 * gb).toLong()))
        assertEquals("38 GB", CleanupWords.bytes(38 * gb))
        assertEquals("138 GB", CleanupWords.bytes((138.4 * gb).toLong()))
        assertEquals("1.5 TB", CleanupWords.bytes(1536 * gb))
        assertEquals("0 B", CleanupWords.bytes(-5), "a negative size is nonsense, not a minus sign")
    }

    @Test
    fun `ages`() {
        assertEquals("under a day old", CleanupWords.age(0.4))
        assertEquals("1 day old", CleanupWords.age(1.2))
        assertEquals("41 days old", CleanupWords.age(41.0))
        assertEquals("over a year old", CleanupWords.age(400.0))
    }

    @Test
    fun `the notice words`() {
        assertEquals(
            "Disk 92% full. 38 GB can be freed: open Server storage to choose.",
            CleanupWords.notice(92.0, 38 * gb),
        )
        assertEquals("Disk 41% full. Open Server storage to see what fills it.", CleanupWords.notice(41.0, 0))
    }

    @Test
    fun `the confirm names the exact summed size of what is selected`() {
        val items = listOf(
            CleanupItem(id = "a", bytes = 4 * gb), CleanupItem(id = "b", bytes = (1.3 * gb).toLong()),
            CleanupItem(id = "c", bytes = (7.1 * gb).toLong()), CleanupItem(id = "d", bytes = 50 * gb),
        )
        val sel = setOf("a", "b", "c", "gone")
        val sum = CleanupRules.selectedBytes(items, sel)
        assertEquals(4 * gb + (1.3 * gb).toLong() + (7.1 * gb).toLong(), sum, "an id no longer listed adds nothing")
        assertEquals("Delete selected (12.4 GB)", CleanupWords.deleteButton(sum))
        assertEquals("Delete 3 items, 12.4 GB? This cannot be undone.", CleanupWords.confirmDelete(3, sum))
        assertEquals("Delete 1 item, 4 GB? This cannot be undone.", CleanupWords.confirmDelete(1, 4 * gb))
    }

    @Test
    fun `the freed total adds only the results that succeeded`() {
        val results = listOf(
            CleanupDeleteResult(id = "a", ok = true, freedBytes = 4 * gb),
            CleanupDeleteResult(id = "b", ok = false, freedBytes = 9 * gb, error = "it is protected"),
            CleanupDeleteResult(id = "c", ok = true, freedBytes = gb),
        )
        assertEquals(5 * gb, CleanupRules.freedBytes(results))
        assertEquals("Freed 5 GB. 1 not deleted.", CleanupWords.deleteSummary(results))
        assertEquals("Refused: it is protected", CleanupWords.resultLine(results[1]))
        assertEquals("Freed 4 GB", CleanupWords.resultLine(results[0]))
        assertEquals("Refused: no reason given", CleanupWords.resultLine(CleanupDeleteResult(id = "x", ok = false)))
    }

    @Test
    fun `an unknown kind is a generic row, never dropped`() {
        assertEquals("Large file", CleanupWords.kindLabel("big_file"))
        assertEquals("Archived session", CleanupWords.kindLabel("archive"))
        assertEquals("Other", CleanupWords.kindLabel("snapshot_store"))
        assertEquals("Other", CleanupWords.kindLabel(""))
        val r = CleanupReport(items = listOf(CleanupItem(id = "t", kind = "transcripts"), CleanupItem(id = "n", kind = "snapshot_store")))
        assertEquals(listOf("n"), CleanupRules.approvalItems(r).map { it.id })
        assertEquals(listOf("t"), CleanupRules.transcriptItems(r).map { it.id })
    }

    @Test
    fun `compress is offered only where the server says the transcripts can be compressed`() {
        val yes = CleanupReport(items = listOf(CleanupItem(id = "t", kind = "transcripts", canCompress = true)))
        val no = CleanupReport(items = listOf(CleanupItem(id = "t", kind = "transcripts", canCompress = false)))
        assertTrue(CleanupRules.canCompressTranscripts(yes))
        assertFalse(CleanupRules.canCompressTranscripts(no))
        assertFalse(CleanupRules.canCompressTranscripts(CleanupReport()))
    }

    @Test
    fun `live transcripts are counted and said, never offered`() {
        val t = CleanupTranscripts(totalBytes = 14 * gb, count = 52, live = 3)
        assertEquals("Conversations of ended sessions: 14 GB", CleanupWords.transcriptsHeading(t))
        assertEquals("3 sessions still run and are not offered here.", CleanupWords.liveLine(3))
        assertEquals("1 session still runs and is not offered here.", CleanupWords.liveLine(1))
        assertEquals(null, CleanupWords.liveLine(0))
        assertEquals("Claude Code itself deletes conversations after 21 days.", CleanupWords.claudePeriod(21))
        assertEquals(null, CleanupWords.claudePeriod(null))
    }

    @Test
    fun `nothing to approve still says what was cleaned`() {
        val r = CleanupReport(
            auto = CleanupAuto(
                enabled = true, freedBytes = (3.2 * gb).toLong(),
                actions = listOf(CleanupAction(rule = "logs", label = "Old logs", bytes = gb, count = 3)),
            ),
        )
        assertTrue(CleanupRules.approvalItems(r).isEmpty() && CleanupRules.transcriptItems(r).isEmpty())
        assertEquals("Nothing to approve.", CleanupWords.NOTHING_TO_APPROVE)
        assertEquals("Cleaned automatically: 3.2 GB", CleanupWords.autoHeading(r.auto))
        assertEquals("Old logs · 3", CleanupWords.actionLine(r.auto.actions[0]))
    }

    @Test
    fun `the review prompt is the contract's sentence and proposes only`() {
        assertEquals(
            "Read the storage report (huginn-cleanup list --json) with the huginn-server skill's cleanup guide " +
                "and propose what to delete. Do not delete anything; I will approve in Huginn.",
            CleanupWords.REVIEW_PROMPT,
        )
        val name = CleanupWords.reviewSessionName(1_764_390_600_000L)
        assertTrue(Regex("^[a-z0-9_][a-z0-9_-]{0,49}$").matches(name), name)
        assertTrue(name.startsWith("storage-review-"), name)
    }

    @Test
    fun `only the age choices with something in them are offered`() {
        val t = CleanupTranscripts(
            byAge = listOf(
                CleanupAgeBucket(90, 0, 0), CleanupAgeBucket(7, 5 * gb, 9), CleanupAgeBucket(14, 3 * gb, 5),
                CleanupAgeBucket(30, 0, 0), CleanupAgeBucket(60, gb, 1), CleanupAgeBucket(45, gb, 1),
            ),
        )
        assertEquals(listOf(7, 14, 60), CleanupRules.ageChoices(t).map { it.olderThanDays }, "bytes > 0, a route value, in order")
        assertEquals(14, CleanupRules.defaultAge(CleanupRules.ageChoices(t)), "the nearest to 30 days, never the most aggressive")
        assertEquals(null, CleanupRules.defaultAge(emptyList()))
        assertEquals(listOf(7, 14, 30, 60, 90), CleanupRules.AGES)
    }

    @Test
    fun `the scanning line says when it started and that it takes minutes`() {
        val fmt = TimeFormat(0, hour24 = false)
        val now = 1_764_378_000_000L
        val started = now - 120_000
        assertEquals(
            "Scanning… started ${TimeWords.calendarWord(started, now, fmt)} — this can take a few minutes.",
            CleanupWords.scanningLine(started, now, fmt),
        )
        assertEquals("Scanning… this can take a few minutes.", CleanupWords.scanningLine(null, now, fmt))
    }

    @Test
    fun `the storage push opens Server storage and nothing else does`() {
        assertTrue(CleanupRules.opensServerStorage("storage"))
        for (k in listOf(null, "", "session_finished", "device_paired", "Storage")) assertFalse(CleanupRules.opensServerStorage(k), "$k")
    }
}
