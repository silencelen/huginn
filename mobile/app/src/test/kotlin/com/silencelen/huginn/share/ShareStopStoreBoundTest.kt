package com.silencelen.huginn.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stop store is bounded: 50 lines, 24 hours, an old line without a time goes after one more try. */
class ShareStopStoreBoundTest {
    private val hour = 3_600_000L

    @Test
    fun `at most fifty lines, the oldest go first`() {
        val disk = E4Disk()
        var now = 1_000L
        val store = PrefsStopStore(E4Ctx(E4Prefs(disk)), clock = { now })
        for (i in 1..60) {
            now += 10
            store.add("s$i")
        }
        val kept = disk.pending()
        assertEquals(50, kept.size)
        assertTrue("s60" in kept && "s11" in kept && "s10" !in kept)
    }

    @Test
    fun `a line older than 24 hours is dropped, a younger one is asked`() {
        val disk = E4Disk()
        var now = 1_000_000L
        val p = E4Prefs(disk)
        PrefsStopStore(E4Ctx(p), clock = { now }).add("old")
        now += 23 * hour
        PrefsStopStore(E4Ctx(p), clock = { now }).add("new")
        now += 2 * hour
        val store = PrefsStopStore(E4Ctx(p), clock = { now })
        assertEquals(setOf("new"), store.pending())
        assertEquals(setOf("new"), store.pending())
    }

    @Test
    fun `a line with no time is asked once more, then goes`() {
        val disk = E4Disk(mapOf("pending" to mutableSetOf("legacy")))
        val p = E4Prefs(disk)
        assertEquals(setOf("legacy"), PrefsStopStore(E4Ctx(p), clock = { 5_000_000_000L }).pending())
        p.flush()
        assertTrue(PrefsStopStore(E4Ctx(E4Prefs(disk)), clock = { 5_000_100_000L }).pending().isEmpty())
    }

    @Test
    fun `a null and a blank inside the set are skipped and written back clean`() {
        val set = LinkedHashSet<String?>().apply { add(null); add(" "); add("s1") }
        @Suppress("UNCHECKED_CAST")
        val disk = E4Disk(mapOf("pending" to (set as MutableSet<String>)))
        val p = E4Prefs(disk)
        val store = PrefsStopStore(E4Ctx(p), clock = { 9_000L })
        store.add("s2")
        assertEquals(setOf("s1", "s2"), disk.pending())
    }

    @Test
    fun `garbage of another type resets the key and the next stop is written`() {
        val disk = E4Disk(mapOf("pending" to "garbage"))
        val p = E4Prefs(disk)
        val lines = ArrayList<String>()
        val store = PrefsStopStore(E4Ctx(p), clock = { 9_000L }, log = { lines += it })
        store.add("s1")
        assertEquals(setOf("s1"), disk.pending())
        assertEquals(1, lines.size)
    }
}
