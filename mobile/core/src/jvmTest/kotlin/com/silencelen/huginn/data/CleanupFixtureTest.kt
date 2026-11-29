package com.silencelen.huginn.data

import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The storage report in the shape the cleanup contract fixes, decoded by the
 * same rules the client uses. The fixture lives in commonTest resources so the
 * ui tests can draw the same report.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class CleanupFixtureTest {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    private fun fixture(): String =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "core/src/commonTest/resources/cleanup-report.json") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: File("src/commonTest/resources/cleanup-report.json").readText()

    @Test
    fun `the contract fixture decodes field for field`() {
        val r = json.decodeFromString<CleanupReport>(fixture())
        assertEquals(1, r.v)
        assertEquals(1764390600000L, r.scannedAt)
        assertEquals(21, r.host.claudeCleanupPeriodDays)
        assertEquals("/home/user", r.disk?.path)
        assertEquals(92.0, r.disk?.percent)
        assertEquals(107374182400L, r.disk?.totalBytes)
        assertEquals(true, r.auto.enabled)
        assertEquals(2, r.auto.actions.size)
        assertEquals("scratchpads", r.auto.actions[0].rule)
        assertEquals(14, r.auto.actions[0].count)
        assertEquals(4, r.items.size)
        assertEquals(listOf("transcripts", "worktree", "big_file", "snapshot_store"), r.items.map { it.kind })
        assertTrue(r.items[0].canCompress)
        assertEquals(41.0, r.items[0].ageDays)
        assertEquals(3, r.transcripts?.live)
        assertEquals(listOf(7, 14, 30, 60, 90), r.transcripts?.byAge?.map { it.olderThanDays })
        assertEquals(false, r.scanning)
        assertNull(r.scanStartedAt)
        assertEquals(31138512896L, r.reclaimableBytes)
        assertEquals(1, r.errors.size)
        assertEquals(false, r.settings?.compressTranscripts)
        assertEquals(85, r.settings?.notifyPercent)
    }

    @Test
    fun `a report missing every optional field still decodes`() {
        val r = json.decodeFromString<CleanupReport>("""{"v":1}""")
        assertNull(r.disk)
        assertNull(r.transcripts)
        assertNull(r.host.claudeCleanupPeriodDays)
        assertNull(r.auto.ranAt)
        assertTrue(r.items.isEmpty() && r.auto.actions.isEmpty() && r.errors.isEmpty())
        val item = json.decodeFromString<CleanupItem>("""{"id":"x"}""")
        assertEquals("", item.kind)
        assertEquals(0L, item.bytes)
        assertEquals(false, item.canCompress)
    }

    @Test
    fun `nulls and unknown fields where values belong do not crash the decode`() {
        val r = json.decodeFromString<CleanupReport>(
            """{"v":2,"future":{"a":1},"host":{"claudeCleanupPeriodDays":null},"auto":{"ranAt":null,"enabled":null},
               "items":[{"id":"q","kind":"brand_new","bytes":12,"title":null,"extra":[1,2]}],"transcripts":{"byAge":null}}""",
        )
        assertEquals(2, r.v)
        assertEquals("brand_new", r.items.single().kind)
        assertEquals("", r.items.single().title)
        assertTrue(r.transcripts!!.byAge.isEmpty())
    }
}
