package com.silencelen.huginn

import com.silencelen.huginn.data.PinBook
import com.silencelen.huginn.ui.SessionLoads
import com.silencelen.huginn.ui.errorTextFor
import com.silencelen.huginn.ui.gatedClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone's conversation window (D3b) over a fake daemon that pages the way
 * the real one does, with a cap of 10 (so a ceiling of 40): reading history the
 * tail never trims the rows being read, following it a trim leaves no gap, a
 * tick far back loads a window around it, and "Jump to latest" reads the tail
 * afresh.
 *
 * NOTE this module is on org.junit: `assertEquals(message, expected, actual)`.
 */
class HistoryWindowLoadsTest {

    /** Records 0 until [size], one event each at byte 100 * i; [users] are the person's. */
    private var size = 200
    private var users = setOf<Int>()
    private val untils = mutableListOf<Long>()
    /** So many records a read of the tail holds at most. */
    private var most = Int.MAX_VALUE

    private fun ev(i: Int, seq: Int): String {
        val user = i in users
        return """{"seq":$seq,"kind":"${if (user) "user" else "assistant"}","text":"e$i"${if (user) ",\"at\":${100L * i}" else ""}}"""
    }

    private fun page(from: Int, to: Int, windowStart: Long, next: Long) =
        """{"events":[${(from until to).mapIndexed { k, i -> ev(i, k + 1) }.joinToString(",")}],"nextOffset":$next,"windowStart":$windowStart,"claudeSessionId":"cs-1"}"""

    private fun TestScope.transport() = OrderedTransport(StandardTestDispatcher(testScheduler), TOKEN) { request ->
        val path = request.url.encodedPath
        val until = request.url.parameters["until"]?.toLong()
        val offset = request.url.parameters["offset"]?.toLong()
        val body = when {
            path.endsWith("/transcript/index") ->
                """{"messages":[${users.sorted().joinToString(",") { """{"at":${100L * it},"text":"e$it"}""" }}],"size":${100L * size},"claudeSessionId":"cs-1"}"""
            until != null && offset != null -> {
                untils += until
                // As appd reads between two offsets: the newest whole records, ending at the last whole one.
                val first = ((offset + 99) / 100).toInt()
                val end = maxOf(first, (until / 100).toInt().coerceAtMost(size))
                val from = maxOf(first, end - 10)
                page(from, end, 100L * from, 100L * end)
            }
            until != null -> {
                untils += until
                val end = (until / 100).toInt().coerceAtMost(size)
                val from = maxOf(0, end - 10)
                page(from, end, 100L * from, until)
            }
            offset != null -> maxOf((offset / 100).toInt(), size - most).let { page(it, size, 100L * it, 100L * size) }
            else -> page(size - 10, size, 100L * (size - 10), 100L * size)
        }
        respond(content = body, status = HttpStatusCode.OK, headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }

    private fun TestScope.loads(wire: OrderedTransport) = SessionLoads(
        scope = backgroundScope,
        client = gatedClient({ BASE }, { TOKEN }, { "" }, MutableStateFlow(true), wire, PinBook(), wire.dispatcher),
        errText = ::errorTextFor,
        maxEvents = 10,
        tailMs = 1_000,
    )

    private fun SessionLoads.nums() = history.value!!.events.map { it.text!!.drop(1).toInt() }

    private fun assertContiguous(n: List<Int>) = assertEquals("no hole, no repeat", (n.first()..n.last()).toList(), n)

    private fun TestScope.pagedBack(loads: SessionLoads, pages: Int) {
        loads.startHistory("s1")
        runCurrent()
        repeat(pages) {
            loads.loadEarlier("s1")
            runCurrent()
        }
    }

    @Test
    fun `reading history, the tail never trims the rows being read, and Jump to latest reads the tail afresh`() = runTest {
        val loads = loads(transport())
        pagedBack(loads, 3)
        assertEquals(160, loads.nums().first())
        assertEquals(40, loads.nums().size)
        loads.setReading(true)
        size += 5
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals("the rows being read are all still there", (160 until 200).toList(), loads.nums())
        assertEquals("detached where the dropped part begins", 100L * 200, loads.detachedAt.value)
        loads.backToLatest()
        runCurrent()
        assertNull("the pill read the tail afresh, at once", loads.detachedAt.value)
        assertEquals((195 until 205).toList(), loads.nums())
        size += 2
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals("following the tail again", 206, loads.nums().last())
        assertContiguous(loads.nums())
    }

    /** A session, the pages, and back (WayBack): what was loaded is there again at once, with what has come since. */
    @Test
    fun `whoever comes back to a conversation they were reading finds it as they left it`() = runTest {
        val loads = loads(transport())
        users = setOf(171)
        pagedBack(loads, 2)
        loads.setReading(true)
        loads.stopHistory(comesBack = true)
        assertNull("nothing of it stays on the screen", loads.history.value)
        size += 3
        loads.startHistory("s1")
        assertTrue("the list stays where it stood", loads.stays.value)
        assertEquals("there before anything is read", (170 until 200).toList(), loads.nums())
        runCurrent()
        assertEquals("and what came meanwhile is under it", (170 until 203).toList(), loads.nums())
        assertEquals("the ruler is back too", listOf(17_100L), loads.index.value?.messages?.map { it.at })
        // Once is once: it goes on as any other, and is read back to its start from where it begins.
        loads.loadEarlier("s1")
        runCurrent()
        assertContiguous(loads.nums())
        assertEquals(160, loads.nums().first())
    }

    @Test
    fun `more came than a page holds, so what they read ends before a gap, and the rest is read on the way down`() = runTest {
        val loads = loads(transport())
        pagedBack(loads, 1)
        loads.setReading(true)
        loads.stopHistory(comesBack = true)
        most = 10
        size += 50
        loads.startHistory("s1")
        runCurrent()
        assertEquals((180 until 200).toList(), loads.nums())
        assertEquals("nothing is put under a gap", 100L * 200, loads.detachedAt.value)
        repeat(8) { loads.loadLater("s1"); runCurrent() }
        assertContiguous(loads.nums())
        assertEquals(249, loads.nums().last())
        assertNull("at the tail again", loads.detachedAt.value)
    }

    @Test
    fun `it opens at its newest for whoever followed it, left it for good, or opens another`() = runTest {
        val loads = loads(transport())
        fun again(name: String = "s1") { loads.startHistory(name); runCurrent(); assertEquals(!loads.stays.value, loads.nums().size == 10) }
        pagedBack(loads, 2)
        loads.stopHistory(comesBack = true)
        again(); assertTrue("they followed it", !loads.stays.value)
        loads.setReading(true)
        loads.stopHistory()
        again(); assertTrue("nobody was to come back", !loads.stays.value)
        loads.setReading(true)
        loads.stopHistory(comesBack = true)
        again("s2"); assertTrue("another one", !loads.stays.value)
        loads.forget("s1")
        again(); assertTrue("off the way meanwhile", !loads.stays.value)
    }

    @Test
    fun `following, a full window drops its oldest at a seam and the next earlier page refills it`() = runTest {
        val loads = loads(transport())
        pagedBack(loads, 3)
        loads.setReading(false)
        size += 5
        advanceTimeBy(1_001)
        runCurrent()
        val n = loads.nums()
        assertTrue("bounded: ${n.size}", n.size <= 40)
        assertEquals(204, n.last())
        assertNull(loads.detachedAt.value)
        loads.loadEarlier("s1")
        runCurrent()
        assertContiguous(loads.nums())
        assertEquals(204, loads.nums().last())
    }

    @Test
    fun `a tick far back loads a window around it, not every page between`() = runTest {
        size = 5_000
        users = setOf(100, 130, 4_995)
        val loads = loads(transport())
        loads.startHistory("s1")
        runCurrent()
        assertNotNull(loads.index.value)
        val got = async { loads.loadUntil("s1", 100L * 100) }
        runCurrent()
        assertTrue(got.await())
        assertTrue("a handful of pages, not the 489 between: ${untils.size}", untils.size <= 6)
        // The page that starts at the entry, read forward toward the next message, ending where appd ended it.
        assertEquals("the window ends where appd ended the page", 100L * 107, loads.detachedAt.value)
        assertTrue(100 in loads.nums())
        assertEquals(100L * 100, loads.reveal.value!!.at)
        assertContiguous(loads.nums())
        loads.backToLatest()
        runCurrent()
        assertNull(loads.detachedAt.value)
        assertEquals(4_999, loads.nums().last())
    }

    private companion object {
        const val BASE = "http://appd.test"
        const val TOKEN = "tok-1"
    }
}
