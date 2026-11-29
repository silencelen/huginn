package com.silencelen.huginn.ui

import com.silencelen.huginn.data.CleanupApi
import com.silencelen.huginn.data.CleanupDeleteAnswer
import com.silencelen.huginn.data.CleanupDeleteResult
import com.silencelen.huginn.data.CleanupItem
import com.silencelen.huginn.data.CleanupLoad
import com.silencelen.huginn.data.CleanupReport
import com.silencelen.huginn.data.CleanupScanStart
import com.silencelen.huginn.data.CleanupSettings
import com.silencelen.huginn.data.CleanupTranscriptsAnswer
import com.silencelen.huginn.data.HuginnClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Server storage page's state machine against a fake daemon. NOTE (expected, actual, message). */
class CleanupControllerTest {

    private val gb = 1L shl 30

    private val report = CleanupReport(
        scannedAt = 1,
        items = listOf(
            CleanupItem(id = "a", kind = "big_file", bytes = 4 * gb),
            CleanupItem(id = "b", kind = "worktree", bytes = 2 * gb),
            CleanupItem(id = "c", kind = "cache", bytes = gb),
        ),
    )

    private class Fake(var load: CleanupLoad) : CleanupApi {
        var scanGate: CompletableDeferred<Unit>? = null
        var deleteGate: CompletableDeferred<Unit>? = null
        var scanError: Throwable? = null
        var deleteAnswer: CleanupDeleteAnswer? = CleanupDeleteAnswer()
        val deletes = mutableListOf<List<String>>()
        val transcriptCalls = mutableListOf<Pair<Int, String>>()
        var scans = 0
        var loads = 0
        var scanStart: CleanupScanStart? = CleanupScanStart(true, 123)
        override suspend fun load(): CleanupLoad { loads++; return load }
        override suspend fun scan(): CleanupScanStart? {
            scans++
            scanGate?.await()
            scanError?.let { throw it }
            return scanStart
        }
        var deleteError: Throwable? = null
        var patchError: Throwable? = null
        var transcriptsAnswer = CleanupTranscriptsAnswer(ok = true, count = 3, freedBytes = 1L shl 30, skippedLive = 1)
        override suspend fun delete(ids: List<String>): CleanupDeleteAnswer? {
            deletes += ids
            deleteError?.let { throw it }
            deleteGate?.await()
            return deleteAnswer
        }
        override suspend fun transcripts(olderThanDays: Int, action: String): CleanupTranscriptsAnswer? {
            transcriptCalls += olderThanDays to action
            return transcriptsAnswer
        }
        override suspend fun setSettings(autoEnabled: Boolean?, compressTranscripts: Boolean?): CleanupSettings {
            patchError?.let { throw it }
            return CleanupSettings(autoEnabled = autoEnabled ?: true)
        }
    }

    private fun TestScope.ready(fake: Fake = Fake(CleanupLoad.Ready(report, CleanupSettings()))): Pair<Fake, CleanupController> {
        val c = CleanupController(fake, this)
        c.refresh()
        advanceUntilIdle()
        return fake to c
    }

    @Test
    fun `delete is disabled while a scan runs`() = runTest {
        val (fake, c) = ready()
        c.toggle("a")
        assertTrue(c.state.value.canDelete)
        fake.scanGate = CompletableDeferred()
        c.scan()
        advanceUntilIdle()
        assertTrue(c.state.value.scanning)
        assertFalse(c.state.value.canDelete, "no delete against a report that is being replaced")
        assertFalse(c.state.value.canScan, "and no second scan")
        c.deleteSelected()
        c.scan()
        advanceUntilIdle()
        assertTrue(fake.deletes.isEmpty())
        assertEquals(1, fake.scans)
        fake.scanGate!!.complete(Unit)
        advanceUntilIdle()
        assertFalse(c.state.value.scanning, "the poll found the scan over")
    }

    @Test
    fun `a second delete tap while one is in flight is ignored`() = runTest {
        val (fake, c) = ready()
        c.toggle("a"); c.toggle("b")
        fake.deleteGate = CompletableDeferred()
        fake.deleteAnswer = CleanupDeleteAnswer(
            results = listOf(CleanupDeleteResult("a", true, 4 * gb), CleanupDeleteResult("b", false, 0, "it grew since the scan")),
        )
        c.deleteSelected()
        c.deleteSelected()
        advanceUntilIdle()
        c.deleteSelected()
        assertEquals(1, fake.deletes.size)
        assertEquals(listOf("a", "b"), fake.deletes.single())
        assertTrue(c.state.value.deleting)
        fake.deleteGate!!.complete(Unit)
        advanceUntilIdle()
        val s = c.state.value
        assertFalse(s.deleting)
        assertEquals("it grew since the scan", s.results["b"]?.error)
        assertEquals("Freed 4 GB. 1 refused.", s.message)
        assertEquals(setOf("b"), s.selected, "a refused item stays selected; a freed one does not")
    }

    private fun scanningReport(at: Long = 123) = CleanupLoad.Ready(report.copy(scanning = true, scanStartedAt = at), CleanupSettings())

    @Test
    fun `a scan runs in the background and is polled every 3 s until it ends`() = runTest {
        val (fake, c) = ready()
        c.toggle("a")
        fake.load = scanningReport()
        c.scan()
        runCurrent()
        assertTrue(c.state.value.scanning)
        assertEquals(123L, c.state.value.scanStartedAt)
        assertFalse(c.state.value.canDelete, "Delete waits for the scan")
        assertFalse(c.state.value.canScan, "and so does Scan now")
        assertEquals(1L, c.state.value.report?.scannedAt, "the last report stays on screen")
        val before = fake.loads
        advanceTimeBy(2_900); runCurrent()
        assertEquals(before, fake.loads, "not sooner than 3 s")
        advanceTimeBy(200); runCurrent()
        assertEquals(before + 1, fake.loads)
        assertTrue(c.state.value.scanning)
        fake.load = CleanupLoad.Ready(report.copy(scannedAt = 99), CleanupSettings())
        advanceTimeBy(3_000); runCurrent()
        assertFalse(c.state.value.scanning)
        assertEquals(99L, c.state.value.report?.scannedAt)
        assertTrue(c.state.value.canDelete)
        val done = fake.loads
        advanceTimeBy(30_000); runCurrent()
        assertEquals(done, fake.loads, "polling stops once the scan is done")
    }

    @Test
    fun `leaving the page stops the polling`() = runTest {
        val (fake, c) = ready()
        fake.load = scanningReport()
        c.scan()
        advanceTimeBy(3_100); runCurrent()
        c.stop()
        val at = fake.loads
        advanceTimeBy(60_000); runCurrent()
        assertEquals(at, fake.loads)
    }

    @Test
    fun `a 409 is the same scanning state`() = runTest {
        val (fake, c) = ready()
        fake.scanError = HuginnClient.HuginnException(409, "scan_running")
        fake.load = scanningReport(55)
        c.scan()
        advanceTimeBy(3_100); runCurrent()
        assertTrue(c.state.value.scanning)
        assertEquals(55L, c.state.value.scanStartedAt)
        assertEquals(CleanupPhase.READY, c.state.value.phase, "the report on screen is still good")
        assertFalse(c.state.value.canDelete)
        c.stop()
    }

    @Test
    fun `opening the page mid-scan shows it and polls`() = runTest {
        val fake = Fake(scanningReport(7))
        val c = CleanupController(fake, this)
        c.refresh()
        runCurrent()
        assertTrue(c.state.value.scanning)
        assertEquals(7L, c.state.value.scanStartedAt)
        advanceTimeBy(3_100); runCurrent()
        assertEquals(2, fake.loads)
        c.stop()
    }

    @Test
    fun `a scan that fails to start says why and enables Scan again`() = runTest {
        val (fake, c) = ready()
        fake.scanError = HuginnClient.HuginnException(500, "the cleanup tool is not installed")
        c.scan()
        advanceUntilIdle()
        assertFalse(c.state.value.scanning)
        assertEquals("huginn refused: the cleanup tool is not installed", c.state.value.message)
        assertTrue(c.state.value.canScan)
    }

    @Test
    fun `an older daemon leaves the page with the update sentence and nothing to press`() = runTest {
        val (_, c) = ready(Fake(CleanupLoad.Unsupported))
        val s = c.state.value
        assertEquals(CleanupPhase.UNSUPPORTED, s.phase)
        assertFalse(s.canScan)
        assertFalse(s.canDelete)
        assertTrue(CleanupWords.UPDATE_NEEDED.contains("huginn-appd 3.23.0 or newer"), CleanupWords.UPDATE_NEEDED)
    }

    @Test
    fun `a route that vanishes mid-session turns the page into the update sentence`() = runTest {
        val (fake, c) = ready()
        c.toggle("a")
        fake.deleteAnswer = null
        c.deleteSelected()
        advanceUntilIdle()
        assertEquals(CleanupPhase.UNSUPPORTED, c.state.value.phase)
    }

    @Test
    fun `no report yet is an empty state that can scan`() = runTest {
        val (_, c) = ready(Fake(CleanupLoad.NoReport(CleanupSettings())))
        assertEquals(CleanupPhase.NO_REPORT, c.state.value.phase)
        assertTrue(c.state.value.canScan)
        assertNull(c.state.value.report)
    }

    @Test
    fun `transcripts go through once and say what was skipped`() = runTest {
        val (fake, c) = ready()
        c.transcripts(60, "compress")
        c.transcripts(60, "compress")
        advanceUntilIdle()
        assertEquals(listOf(60 to "compress"), fake.transcriptCalls)
        assertEquals("Compressed 3 transcripts, 1 GB saved. 1 live session skipped.", c.state.value.message)
    }

    @Test
    fun `the auto switch shows the daemon's answer`() = runTest {
        val (_, c) = ready()
        c.setAutoEnabled(false)
        advanceUntilIdle()
        assertEquals(false, c.state.value.settings.autoEnabled)
    }

    @Test
    fun `a cleanup already running on the server means wait - actions off, polling on`() = runTest {
        val (fake, c) = ready()
        c.toggle("a")
        fake.deleteError = HuginnClient.HuginnException(409, "cleanup_running")
        c.deleteSelected()
        runCurrent()
        assertTrue(c.state.value.waiting)
        assertFalse(c.state.value.canDelete)
        assertFalse(c.state.value.canScan)
        assertEquals(CleanupWords.CLEANUP_RUNNING, c.state.value.message)
        val at = fake.loads
        advanceTimeBy(3_100); runCurrent()
        assertEquals(at + 1, fake.loads, "polled")
        assertFalse(c.state.value.waiting, "the server answered; try again")
        assertTrue(c.state.value.canDelete)
    }

    @Test
    fun `a transcripts answer that says a scan is running enters the scanning state`() = runTest {
        val (fake, c) = ready()
        fake.transcriptsAnswer = CleanupTranscriptsAnswer(ok = true, count = 1, report = report.copy(scannedAt = 42), scanning = true)
        fake.load = scanningReport()
        c.transcripts(30, "delete")
        runCurrent()
        assertTrue(c.state.value.scanning)
        assertEquals(42L, c.state.value.report?.scannedAt, "the answer's report is applied")
        fake.load = CleanupLoad.Ready(report, CleanupSettings())
        advanceTimeBy(3_100); runCurrent()
        assertFalse(c.state.value.scanning)
    }

    @Test
    fun `turning auto on where the server forbids it says why`() = runTest {
        val (fake, c) = ready()
        fake.patchError = HuginnClient.HuginnException(409, "HUGINN_CLEANUP=off")
        c.setAutoEnabled(true)
        advanceUntilIdle()
        assertEquals(CleanupWords.AUTO_ENV_OFF, c.state.value.message)
        assertFalse(c.state.value.busy)
    }
}
