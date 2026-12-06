package com.silencelen.huginn

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone's `refreshAll` reads the session list beside `status`, not after
 * it. The view model cannot be built in a JVM test (see HuginnViewModelTest),
 * so this reads the source, as ProjectPushesTest does; the timing and the
 * bound live in :core's ColdRefreshTest.
 *
 * NOTE org.junit: `assertEquals(message, expected, actual)`.
 */
class ColdRefreshWiringTest {

    private fun refreshAll(): String {
        val f = File("src/main/kotlin/com/silencelen/huginn/ui/HuginnViewModel.kt")
        val text = f.readText()
        val body = text.substringAfter("fun refreshAll()").substringBefore("private var sessionsPollJob")
        assertTrue("refreshAll read as ${body.length} chars: wrong slice", body.length in 500..9_000)
        return body
    }

    @Test
    fun `the refresh runs its calls through the bounded helper, the list first`() {
        val b = refreshAll()
        assertTrue("no bounded run", b.contains("runBounded(") && b.contains("COLD_REFRESH_LIMIT"))
        val list = b.indexOf("fetchSessions()")
        val status = b.indexOf("client.status()")
        assertTrue("the list is not asked for", list >= 0)
        assertTrue("status is not asked for", status >= 0)
        assertTrue("the list is queued behind status", list < status)
    }

    @Test
    fun `nothing is awaited serially before the helper starts`() {
        val b = refreshAll()
        val before = b.substringBefore("runBounded(")
        assertFalse("status is still called before the parallel run", before.contains("client.status()"))
        assertFalse("the list is still called before the parallel run", before.contains("fetchSessions()"))
    }

    @Test
    fun `every rule of the chain is kept`() {
        val b = refreshAll()
        assertTrue(b.contains("_connected.value = false"))
        assertTrue(b.contains("routeFailures.fail()"))
        assertTrue(b.contains("resolveRoute(silent = true)"))
        assertTrue(b.contains("_scratchpadsAvailable.value = false"))
        assertTrue(b.contains("landSessions(it)"))
        assertTrue(b.contains("landOpenProject(it)"))
        assertEquals("loading ends after the whole run", 1, Regex("_loading\\.value = false").findAll(b).count())
        assertTrue(b.indexOf("runBounded(") < b.indexOf("_loading.value = false"))
        val land = b.indexOf("landProjects()")
        val open = b.indexOf("landOpenProject(it)")
        assertTrue("the open project's row is read after the projects", land in 0 until open)
    }
}
