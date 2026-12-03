package com.silencelen.huginn.desktop.share

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The process call under the Linux lock check (M6), run for real: the deadline
 * covers the WHOLE call, the read of its output included, a program that hangs
 * is killed at it, and a program that is not there says so instead of failing.
 */
class BoundedProcessTest {

    private fun ms(start: Long) = (System.nanoTime() - start) / 1_000_000

    @Test
    fun `its output and exit code are read`() {
        assertEquals(ProcessEnd.Exited(0, "yes\n"), BoundedProcess.run(listOf("sh", "-c", "echo yes"), 5_000))
        assertEquals(3, (BoundedProcess.run(listOf("sh", "-c", "exit 3"), 5_000) as ProcessEnd.Exited).code)
    }

    @Test
    fun `a program that hangs is killed at the deadline`() {
        val start = System.nanoTime()
        val r = BoundedProcess.run(listOf("sleep", "5"), 300)
        val took = ms(start)
        assertEquals(ProcessEnd.TimedOut, r)
        assertTrue(took < 2_000, "the call took $took ms against a 300 ms deadline")
        val left = ProcessHandle.current().children().filter { c -> c.info().command().map { it.endsWith("/sleep") }.orElse(false) }
            .filter { it.isAlive }.count()
        assertEquals(0L, left, "the hung program is still running")
    }

    /**
     * A grandchild that keeps the output open must not stretch the deadline (the read is part of it).
     *
     * Which of two answers comes back depends on thread timing inside the JDK, and both are right. If
     * the reader is already blocked in its read when `sh` exits, the grandchild keeps the pipe open past
     * the deadline: Failed. If `sh` exits before the reader starts, the JDK's process reaper drains what
     * is in the pipe and closes it (ProcessPipeInputStream.processExited), so the reader gets exactly what
     * the program wrote before it exited, then the end: Exited(0, "yes\n"). Under load the second
     * happens often. What must never happen is a late answer or any other answer.
     */
    @Test
    fun `output held open by a grandchild cannot stretch the deadline`() {
        val start = System.nanoTime()
        val r = BoundedProcess.run(listOf("sh", "-c", "sleep 10 & echo yes"), 400)
        val took = ms(start)
        assertTrue(took < 5_000, "the call took $took ms against a 400 ms deadline (the grandchild holds the output 10 s): $r")
        assertTrue(
            r == ProcessEnd.Failed("its output did not end") || r == ProcessEnd.Exited(0, "yes\n"),
            "neither the open output nor the output as the program left it: $r",
        )
    }

    @Test
    fun `a program that is not there is Missing`() {
        val r = BoundedProcess.run(listOf("/nonexistent/huginn-no-such-program"), 1_000)
        assertTrue(r is ProcessEnd.Missing, "$r")
    }

    /** Only "program not found" is final; running out of descriptors or memory is this moment's, asked again later. */
    @Test
    fun `a start failure other than not found is not Missing`() {
        for (msg in listOf("error=24, Too many open files", "error=12, Cannot allocate memory", "error=11, Resource temporarily unavailable")) {
            val r = BoundedProcess.run(listOf("loginctl"), 1_000, launch = { throw java.io.IOException("Cannot run program \"loginctl\": $msg") })
            assertTrue(r is ProcessEnd.Failed, "'$msg' read as $r")
        }
        val gone = BoundedProcess.run(listOf("loginctl"), 1_000, launch = { throw java.io.IOException("Cannot run program \"loginctl\": error=2, No such file or directory") })
        assertTrue(gone is ProcessEnd.Missing, "$gone")
    }

    @Test
    fun `a huge output is cut, not waited on`() {
        val start = System.nanoTime()
        val r = BoundedProcess.run(listOf("sh", "-c", "yes | head -c 10000000"), 2_000)
        assertTrue(ms(start) < 4_000, "took ${ms(start)} ms")
        if (r is ProcessEnd.Exited) assertTrue(r.out.length <= BoundedProcess.MAX_OUT, "kept ${r.out.length} chars")
    }
}
