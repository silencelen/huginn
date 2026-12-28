package com.silencelen.huginn

import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Newborn
import com.silencelen.huginn.data.NewbornNote
import com.silencelen.huginn.data.localZone
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The birth certificates of a family, against a small stand-in for the server that writes them. */
@OptIn(ExperimentalCoroutinesApi::class)
class BirthKeeperTest {
    private class Server {
        private val log = MutableStateFlow(emptyList<String>())
        val asked: List<String> get() = log.value.filter { "birth" in it || "newborn" in it }
        var family = "f1"
        var generation = 1
        var egg: String? = null
        var writes = true
        var down = false
        /** So many times it does not answer to somebody who asks for a certificate. */
        var stumbles = 0
        /** It does what it is asked to, and nobody hears of that. */
        var mute = false
        var resting = false
        var bornAt = 0L
        var noPictures = false
        var gate: CompletableDeferred<Unit>? = null

        private fun view() = """{"family":"$family","hatched":${generation > 0},"canHatch":${egg != null},"egg":null,"buddy":${if (generation == 0) "null" else """{"name":"Skaii","generation":$generation,"bornAt":$bornAt,"stage":"hatchling","mood":{"pose":"idle","mood":"content"}}"""},
            "sheets":{"buddy":${if (generation == 0) "null" else "\"g$generation\""},"egg":${egg?.let { "\"$it\"" }}},"ready":true,"settings":{"route":"plan","tz":"${localZone()}"}}"""
        private fun sheet(key: String) = """{"key":"$key","size":2,"palette":{"r":"#cc2200"},"frames":[["r.",".r"],[".r","r."]],"clips":{"now":[[0,500]],"waiting":[[0,900]],"hatching":[[0,100],[1,100]]}}"""
        private fun birth(n: Int) = """{"generation":$n,"name":"N$n","day":"2026-12-2$n","rarity":"rare","parts":[],"parent":${if (n == 1) "null" else """{"generation":${n - 1},"name":"N${n - 1}"}"""}}"""

        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" },
            transport = mockTransport("test-token") { r ->
                val p = r.url.encodedPath
                val of = r.url.parameters["of"].orEmpty()
                val n = r.url.parameters["generation"]?.toInt() ?: 0
                log.update { it + "$p${r.url.encodedQuery.let { q -> if (q.isEmpty()) "" else "?$q" }}" }
                if (p == "/v1/garden/birth") gate?.let { g -> gate = null; g.await() }
                fun none() = respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
                when {
                    down || p == "/v1/garden/birth" && stumbles-- > 0 -> respond("""{"error":"the server is stopping"}""", HttpStatusCode.ServiceUnavailable)
                    p == "/v1/garden/birth" -> if (writes && n in 1..generation) respond(birth(n)) else none()
                    of.startsWith("newborn") && (noPictures || n !in 1..generation || of == "newborn-parent" && n == 1) -> none()
                    p == "/v1/buddy/sheet" -> respond(sheet(if (n > 0) "$of-$n" else if (of == "egg") egg.orEmpty() else "g$generation"))
                    p == "/v1/buddy/hatch" && resting -> respond("""{"error":"the egg is still resting"}""", HttpStatusCode.Conflict)
                    p == "/v1/buddy/hatch" -> { generation++; egg = null; if (mute) throw IllegalStateException("the line is dead") else respond(view()) }
                    else -> respond(view())
                }
            },
        )
    }

    private val server = Server()
    /** What this device keeps, whoever runs on it. */
    private val note = object : NewbornNote {
        var kept: Newborn? = null
        override suspend fun read() = kept
        override suspend fun write(whom: Newborn?) { kept = whom }
    }
    private var clock = 1_000_000L
    private fun keeper(on: NewbornNote? = null) = BuddyKeeper(server.client, "desktop", { true }, note = on, clock = { clock }) { 1_000_000L }
    private val k = keeper(note)
    private val state get() = k.state.value

    @Test
    fun `whether a server writes them is found out once and with that of the living one`() = runTest {
        k.certify()
        assertTrue(server.asked.isEmpty(), "nobody has looked at the buddy yet, so there is nobody to ask for")
        k.refresh()
        assertNull(state.certifies)
        repeat(2) { k.certify() }
        assertEquals(true, state.certifies)
        assertEquals(listOf("/v1/garden/birth?generation=1"), server.asked, "and nobody has asked for its pictures")
        assertEquals("N1" to null, k.birth(1, pictures = false).first.let { it?.birth?.name to it?.own })
        val (it, why) = k.birth(1)
        assertNull(why)
        assertEquals("N1", it?.birth?.name)
        assertEquals("newborn-1", it?.own?.key)
        assertNull(it?.parent)
        repeat(2) { k.birth(1) }
        assertEquals(listOf("/v1/garden/birth?generation=1", "/v1/buddy/sheet?of=newborn&generation=1"), server.asked, "it is held")
    }

    @Test
    fun `a server without them has none, and is asked again only with the next buddy`() = runTest {
        server.writes = false
        k.refresh()
        k.certify()
        assertEquals(false, state.certifies)
        repeat(3) { k.refresh(); k.certify() }
        assertEquals(1, server.asked.size)
        assertEquals(null to null, k.birth(1))
        assertTrue(state.births.isEmpty())
        // It was updated since, and the next one has hatched.
        server.writes = true
        server.generation = 2
        k.refresh()
        k.certify()
        assertEquals(true, state.certifies)
    }

    @Test
    fun `a child comes with the picture of its parent, and there is none of whoever has not hatched`() = runTest {
        server.generation = 2
        k.refresh()
        val child = assertNotNull(k.birth(2).first)
        assertEquals("newborn-2" to "newborn-parent-2", child.own?.key to child.parent?.key)
        assertEquals("N1", child.birth.parent?.name)
        assertEquals(null to null, k.birth(3))
        assertEquals(true, state.certifies, "that says nothing of the server")
        assertEquals(setOf(2), state.births.keys)
    }

    @Test
    fun `without its pictures it can be read, and is fetched again the next time`() = runTest {
        k.refresh()
        server.noPictures = true
        val bare = assertNotNull(k.birth(1).first)
        assertNull(bare.own)
        assertFalse(bare.whole)
        assertEquals(true, state.certifies)
        server.noPictures = false
        assertEquals("newborn-1", k.birth(1).first?.own?.key)
    }

    @Test
    fun `a server that does not answer has said nothing`() = runTest {
        k.refresh()
        server.down = true
        val (it, why) = k.birth(1)
        assertNull(it)
        assertEquals("the server is stopping", why)
        assertNull(state.certifies)
    }

    @Test
    fun `it is asked again until it does, and less and less often`() = runTest {
        k.refresh()
        server.stumbles = 1
        k.certify()
        assertEquals(true, state.certifies)
        assertEquals(2, server.asked.size)
        // What it has comes with the answer that comes, and so does that it has none.
        for (answer in listOf<Int?>(7, null)) {
            val begun = currentTime
            val asked = mutableListOf<Long>()
            assertEquals(answer, k.insisting { asked += (currentTime - begun) / 1000; if (asked.size < 10) null to "This server did not answer" else answer to null })
            assertEquals(listOf<Long>(0, 4, 12, 28, 60, 124, 252, 508, 808, 1108), asked, "in seconds")
        }
    }

    @Test
    fun `those of one family are never shown as another's`() = runTest {
        k.refresh()
        k.certify()
        k.forget()
        assertEquals(null to emptyMap(), state.certifies to state.births)
        // The same address, and another family there.
        k.refresh()
        k.certify()
        server.family = "f2"
        k.refresh()
        assertEquals(null to emptyMap(), state.certifies to state.births)
    }

    @Test
    fun `one that is asked for as its server is left is not kept for the next`() = runTest {
        k.refresh()
        server.gate = CompletableDeferred()
        withContext(Dispatchers.Default) {
            val asks = async { k.birth(1) }
            withTimeout(5_000) { while (server.gate != null) delay(2) }
            k.forget()
            assertEquals(null to null, withTimeout(5_000) { asks.await() })
        }
        assertEquals(null to emptyMap(), state.certifies to state.births)
    }

    @Test
    fun `by another address it is asked for again, and comes`() = runTest {
        k.refresh()
        server.gate = CompletableDeferred()
        withContext(Dispatchers.Default) {
            val asks = async { k.birth(1) }
            withTimeout(5_000) { while (server.gate != null) delay(2) }
            k.rerouted()
            assertEquals("N1", withTimeout(5_000) { asks.await() }.first?.birth?.name)
        }
    }

    @Test
    fun `who has hatched is introduced once the egg has been seen to open, and only once`() = runTest {
        server.generation = 0
        server.egg = "egg-1"
        k.refresh()
        k.hatch()
        val act = assertNotNull(state.opening)
        assertNull(state.born, "the egg is opening still")
        assertEquals(Newborn("f1", 1), note.kept)
        k.acted(act.id + 1)
        assertNull(state.born)
        k.acted(act.id)
        assertEquals(1, state.born)
        k.refresh()
        assertEquals(1, state.born, "a read in between changes nothing")
        k.introduced()
        assertNull(state.born)
        assertNull(note.kept)
        k.acted(act.id)
        k.refresh()
        assertNull(state.born)
    }

    @Test
    fun `it is introduced where its egg was pressed open, and not on whatever else shows it opening`() = runTest {
        server.egg = "egg-2"
        val other = keeper()
        k.refresh()
        other.refresh()
        k.hatch()
        other.refresh()
        for (keeper in listOf(k, other)) keeper.acted(assertNotNull(keeper.state.value.opening).id)
        assertEquals(2 to null, state.born to other.state.value.born)
    }

    @Test
    fun `whoever starts the app again is introduced still, and nobody is a day later`() = runTest {
        server.egg = "egg-2"
        server.bornAt = clock
        k.refresh()
        k.hatch()
        // It was closed before the egg was open.
        val again = keeper(note)
        again.refresh()
        assertNull(again.state.value.opening)
        assertEquals(2, again.state.value.born)
        clock += 23 * 60 * 60_000L
        assertEquals(2, keeper(note).apply { refresh() }.state.value.born)
        clock += 2 * 60 * 60_000L
        assertNull(keeper(note).apply { refresh() }.state.value.born)
        assertNull(note.kept)
        again.refresh()
        assertNull(again.state.value.born, "nor where it was never closed")
    }

    @Test
    fun `an answer that gets lost changes nothing about that, and a press that came to nothing does`() = runTest {
        server.egg = "egg-2"
        k.refresh()
        server.mute = true
        assertNotNull(k.hatch())
        assertNull(state.born)
        server.mute = false
        k.refresh()
        k.acted(assertNotNull(state.opening).id)
        assertEquals(2, state.born)
        k.introduced()
        // The next one is not ready, and hatches later, somewhere else.
        server.egg = "egg-3"
        server.resting = true
        k.refresh()
        k.hatch()
        assertNull(note.kept)
        server.generation = 3
        server.egg = null
        k.refresh()
        state.opening?.let { k.acted(it.id) }
        assertNull(state.born)
    }

    @Test
    fun `it waits where another server is looked at meanwhile`() = runTest {
        server.egg = "egg-2"
        k.refresh()
        k.hatch()
        k.acted(assertNotNull(state.opening).id)
        k.forget()
        assertNull(state.born)
        server.family = "f2"
        k.refresh()
        assertNull(state.born, "of that family nobody has hatched here")
        server.family = "f1"
        k.refresh()
        assertEquals(2, state.born)
    }

    @Test
    fun `nobody is introduced who did not hatch before somebody's eyes`() = runTest {
        k.refresh()
        k.pet()
        state.act?.let { k.acted(it.id) }
        assertNull(state.born, "it was only petted")
        // The next one hatched somewhere else, and no egg was on screen here.
        server.generation = 2
        k.refresh()
        assertNull(state.opening)
        assertNull(state.born)
    }
}
