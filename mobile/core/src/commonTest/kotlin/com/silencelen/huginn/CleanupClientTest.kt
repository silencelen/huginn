package com.silencelen.huginn

import com.silencelen.huginn.data.CleanupLoad
import com.silencelen.huginn.data.HuginnClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The five cleanup routes of the storage contract, on the wire.
 *
 * ⚠ TWO 404s, TWO ANSWERS. `{"error":"no_report"}` is a daemon that has the
 * feature and has not scanned yet: an empty state. Any other 404 is a daemon
 * without the route: the page says which version it needs and offers nothing.
 */
class CleanupClientTest {

    private val seen = mutableListOf<HttpRequestData>()

    private fun client(
        respond: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData,
    ) = HuginnClient(
        baseUrlProvider = { "http://appd.test" },
        tokenProvider = { "test-token" },
        transport = mockTransport("test-token") { request -> seen += request; respond(request) },
    )

    private fun lastBody(): String = (seen.last().body as TextContent).text

    private val report = """{"v":1,"scannedAt":5,"items":[{"id":"a","kind":"big_file","bytes":10}],
        "settings":{"autoEnabled":false,"compressTranscripts":true}}"""

    @Test
    fun `no report yet is an empty state, not an error`() = runTest {
        val c = client { respond("""{"error":"no_report"}""", HttpStatusCode.NotFound) }
        assertIs<CleanupLoad.NoReport>(c.cleanup())
        assertEquals("/v1/cleanup", seen.last().url.encodedPath)
    }

    @Test
    fun `an older daemon's 404 is unsupported on every route`() = runTest {
        val c = client { respond("""{"error":"not found"}""", HttpStatusCode.NotFound) }
        assertIs<CleanupLoad.Unsupported>(c.cleanup())
        assertNull(c.cleanupScan())
        assertNull(c.cleanupDelete(listOf("a")))
        assertNull(c.cleanupTranscripts(30, "delete"))
        assertNull(c.setCleanupSettings(autoEnabled = true))
    }

    @Test
    fun `the report carries its settings beside it`() = runTest {
        val c = client { respond(report, HttpStatusCode.OK) }
        val got = assertIs<CleanupLoad.Ready>(c.cleanup())
        assertEquals(5L, got.report.scannedAt)
        assertEquals(false, got.settings.autoEnabled)
        assertEquals(true, got.settings.compressTranscripts)
    }

    @Test
    fun `a first scan can be running before any report exists`() = runTest {
        val c = client { respond("""{"error":"no_report","scanning":true,"scanStartedAt":77}""", HttpStatusCode.NotFound) }
        val got = assertIs<CleanupLoad.NoReport>(c.cleanup())
        assertTrue(got.scanning)
        assertEquals(77L, got.scanStartedAt)
    }

    @Test
    fun `a scan starts in the background and answers 202 at once`() = runTest {
        val c = client { respond("""{"scanning":true,"startedAt":1764390000000}""", HttpStatusCode.Accepted) }
        val got = c.cleanupScan()!!
        assertTrue(got.scanning)
        assertEquals(1764390000000L, got.startedAt)
    }

    @Test
    fun `the report says when a scan is running beside it`() = runTest {
        val c = client { respond("""{"v":1,"scannedAt":5,"scanning":true,"scanStartedAt":9}""", HttpStatusCode.OK) }
        val got = assertIs<CleanupLoad.Ready>(c.cleanup())
        assertTrue(got.report.scanning)
        assertEquals(9L, got.report.scanStartedAt)
        assertEquals(5L, got.report.scannedAt, "the last report stays readable while the next one is made")
    }

    @Test
    fun `a scan already running is a 409 the caller can tell apart`() = runTest {
        val c = client { respond("""{"error":"scan_running"}""", HttpStatusCode.Conflict) }
        val e = assertFailsWith<HuginnClient.HuginnException> { c.cleanupScan() }
        assertEquals(409, e.code)
        assertEquals(HttpMethod.Post, seen.last().method)
        assertEquals("/v1/cleanup/scan", seen.last().url.encodedPath)
    }

    @Test
    fun `delete sends exactly the ids and reads each result`() = runTest {
        val c = client {
            respond(
                """{"results":[{"id":"a","ok":true,"freedBytes":10},{"id":"b","ok":false,"freedBytes":0,"error":"it grew since the scan"}],"report":$report}""",
                HttpStatusCode.OK,
            )
        }
        val ans = c.cleanupDelete(listOf("a", "b"))!!
        assertEquals("/v1/cleanup/delete", seen.last().url.encodedPath)
        assertEquals("""{"ids":["a","b"]}""", lastBody())
        assertEquals(listOf(true, false), ans.results.map { it.ok })
        assertEquals("it grew since the scan", ans.results[1].error)
        assertEquals(5L, ans.report?.scannedAt)
    }

    @Test
    fun `transcripts send the age and the action`() = runTest {
        val c = client { respond("""{"ok":true,"count":4,"freedBytes":99,"skippedLive":2}""", HttpStatusCode.OK) }
        val ans = c.cleanupTranscripts(60, "compress")!!
        assertEquals("/v1/cleanup/transcripts", seen.last().url.encodedPath)
        assertEquals("""{"olderThanDays":60,"action":"compress"}""", lastBody())
        assertEquals(2, ans.skippedLive)
        assertEquals(99L, ans.freedBytes)
    }

    @Test
    fun `settings patch sends only what changed and reads either answer shape`() = runTest {
        var body = """{"settings":{"autoEnabled":false}}"""
        val c = client { respond(body, HttpStatusCode.OK) }
        assertEquals(false, c.setCleanupSettings(autoEnabled = false)?.autoEnabled)
        assertEquals(HttpMethod.Patch, seen.last().method)
        assertEquals("/v1/cleanup/settings", seen.last().url.encodedPath)
        assertEquals("""{"autoEnabled":false}""", lastBody())
        body = """{"autoEnabled":true,"compressTranscripts":true}"""
        val s = c.setCleanupSettings(compressTranscripts = true)
        assertEquals("""{"compressTranscripts":true}""", lastBody())
        assertTrue(s!!.compressTranscripts)
    }

    @Test
    fun `the appd extras decode - env switch, last scan error, transcripts scanning`() = runTest {
        var body = """{"v":1,"scanError":"the scan ran out of time","settings":{"autoEnabled":false,"autoDisabledByEnv":true}}"""
        val c = client { respond(body, if (body.contains("no_report")) HttpStatusCode.NotFound else HttpStatusCode.OK) }
        val got = assertIs<CleanupLoad.Ready>(c.cleanup())
        assertEquals("the scan ran out of time", got.report.scanError)
        assertTrue(got.settings.autoDisabledByEnv)
        body = """{"error":"no_report","scanError":"no space left","settings":{"autoDisabledByEnv":true}}"""
        val none = assertIs<CleanupLoad.NoReport>(c.cleanup())
        assertEquals("no space left", none.scanError)
        assertTrue(none.settings.autoDisabledByEnv)
        body = """{"ok":true,"count":2,"freedBytes":5,"skippedLive":0,"errors":["one file was busy"],"scanning":true}"""
        val t = c.cleanupTranscripts(7, "delete")!!
        assertTrue(t.scanning)
        assertEquals(listOf("one file was busy"), t.errors)
        body = """{"ok":true,"settings":{"autoEnabled":true}}"""
        assertEquals(true, c.setCleanupSettings(autoEnabled = true)?.autoEnabled)
    }
}
