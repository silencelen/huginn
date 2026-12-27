package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.HuginnClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What an old one has told and what the buddy has lit, against a small stand-in for the server: it hears of each of them once. */
class GardenToldTest {
    private class Server {
        private val log = MutableStateFlow(emptyList<String>())
        /** What was read, and what it has been told: by which token, and in which words. */
        val asked: List<String> get() = log.value
        private val heard = MutableStateFlow(emptyList<String>())
        val told: List<String> get() = heard.value
        @Volatile var telling: String? = TELLING
        @Volatile var rockets: String? = ROCKETS
        /** It lights them only while it is dark, and says so. */
        @Volatile var dark = true
        @Volatile var lacks = emptySet<String>()
        @Volatile var deaf = false
        @Volatile var token = "one"
        /** An answer that takes its time. */
        @Volatile var slow = 0L

        private fun garden() = """{"sheets":{"garden":"land","old":{"2":"o2","1":"o1"}${if (rockets?.contains("\"now\":true") == true) ",\"rockets\":\"three\"" else ""}}${telling?.let { ",\"telling\":$it" }.orEmpty()}${rockets?.let { ",\"rockets\":$it" }.orEmpty()}}"""
        private fun sheet(key: String) = """{"key":"$key","size":2,"palette":{"r":"#cc2200"},"frames":[["r.",".r"]],"foot":[1,1],"clips":{"now":[[0,500]],"lit":[[0,500]]}}"""
        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { token },
            transport = mockTransport(token = "one") { r ->
                val of = r.url.parameters["of"]
                val path = r.url.encodedPath
                if (r.method == HttpMethod.Post) {
                    heard.update { it + "${r.headers["Authorization"]!!.removePrefix("Bearer ")}: ${path.removePrefix("/v1/garden/")} ${(r.body as? TextContent)?.text}" }
                    if (deaf) return@mockTransport respond("""{"error":"no"}""", HttpStatusCode.ServiceUnavailable)
                    if (path == "/v1/garden/telling") telling = telling?.let { "null" }
                    if (path == "/v1/garden/rockets" && dark) rockets = rockets?.let { "null" }
                    return@mockTransport respond("""{"telling":null}""")
                }
                log.update { it + (of ?: path.removePrefix("/v1/")) }
                when {
                    of in lacks -> respond("""{"error":"no"}""", HttpStatusCode.ServiceUnavailable)
                    path == "/v1/garden" -> garden().let { delay(slow); respond(it) }
                    of == "garden" -> respond(
                        """{"key":"land","wide":4,"tall":3,"line":1,"palette":{"a":"#010203"},"rows":["aaaa","aaaa","aaaa"],"tree":[1,2],"hears":{"at":[2,2],"seats":[[1,2],[3,2]]},
                        "places":[{"of":"elder","generation":1,"x":0,"y":0,"wide":2,"tall":1,"tree":[3,2]},{"of":"elder","generation":2,"x":2,"y":0,"wide":2,"tall":1}]}""",
                    )
                    of == "old" -> respond(sheet("o${r.url.parameters["generation"]}"))
                    of == "rockets" -> respond(sheet("three"))
                    else -> respond("""{"error":"none"}""", HttpStatusCode.NotFound)
                }
            }.also { it.probeAnswer = { url -> MockTransport.provenReply(url, token, it.serverFp) } },
        )
    }
    private val server = Server()
    private fun view(family: String = "f1", waits: String? = null) = BuddyState(available = true, view = BuddyView(family = family, hatched = true, buddy = Buddy(name = "Skaii", generation = 3), waits = waits))
    private val buddy = MutableStateFlow(view())
    private val keeper = GardenKeeper(server.client, buddy, pollMs = 600_000)
    private val here get() = keeper.state.value

    /** The keeper begins once [test] waits for the first time: what it says of the server before that is what the first answer has. */
    private fun following(test: suspend CoroutineScope.() -> Unit): Unit = runBlocking {
        val it = async { withContext(Dispatchers.Default) { keeper.follow() } }
        try { withTimeout(30_000) { test() } } finally { it.cancelAndJoin() }
    }
    private suspend fun until(what: String, done: () -> Boolean) { withTimeout(8_000) { while (!done()) delay(5) }; assertTrue(done(), what) }
    private suspend fun reads() { val was = here.reads; keeper.look(); until("another answer") { here.reads > was } }

    @Test
    fun `what an old one has told to the end is told to the server once`() = following {
        until("all who come down for it") { here.party() != null }
        assertEquals(listOf(2, 1), here.party()!!.coming.map { it.generation })
        // The next answer is on its way, and knows nothing of that yet.
        server.slow = 300
        keeper.look()
        delay(100)
        keeper.listened(DAY)
        assertNull(here.garden!!.telling, "at once")
        assertNull(here.party())
        keeper.listened(DAY)
        until("the server is told") { server.told.isNotEmpty() }
        repeat(60) { delay(5); assertNull(here.garden!!.telling, "and it stays so") }
        server.slow = 0
        reads()
        keeper.listened(DAY)
        reads()
        assertEquals(listOf("""one: telling {"day":"$DAY"}"""), server.told)
    }

    @Test
    fun `it counts also when a storm has come up meanwhile or it is their bedtime`() = following {
        until("all who come down for it") { here.party() != null }
        server.telling = "null"
        reads()
        assertNull(here.garden!!.telling, "the server says nothing of it any more")
        keeper.listened(DAY)
        until("the server is told all the same") { server.told == listOf("""one: telling {"day":"$DAY"}""") }
        reads()
        assertEquals(1, server.told.size)
    }

    @Test
    fun `a server that is away hears of both once it is back`() = following {
        until("both") { here.party() != null && here.rocketing() != null }
        server.deaf = true
        keeper.listened(DAY)
        keeper.fired(DONE)
        until("it tries") { server.told.toSet().size == 2 }
        reads()
        assertNull(here.garden!!.telling ?: here.garden!!.rockets, "whatever the server says meanwhile")
        server.deaf = false
        keeper.look()
        until("it knows") { server.telling == "null" && server.rockets == "null" }
        val many = server.told.size
        reads()
        reads()
        assertEquals(many, server.told.size, "and is not told again")
    }

    @Test
    fun `the next server is not told what the last one has not heard`() = following {
        until("both") { here.party() != null && here.rocketing() != null }
        server.deaf = true
        keeper.listened(DAY)
        keeper.fired(DONE)
        until("it tries") { server.told.toSet().size == 2 }
        keeper.leave()
        server.token = "two"
        server.deaf = false
        buddy.value = view(family = "f2")
        until("theirs") { here.garden?.telling != null && here.garden?.rockets != null }
        reads()
        assertEquals(emptyList(), server.told.filter { it.startsWith("two") })
    }

    @Test
    fun `the rockets are here once they can be seen and gone as soon as they are lit`() = following {
        server.lacks = setOf("rockets")
        until("the garden") { here.garden?.rockets != null }
        assertNull(here.rocketing(), "nobody knows yet what they look like")
        server.lacks = emptySet()
        keeper.look()
        until("they can be lit") { here.rocketing() != null }
        assertEquals("three" to (1 to 2), here.rockets!!.key to here.rocketing()!!.at)
        keeper.fired(DONE)
        assertNull(here.garden!!.rockets, "at once")
        assertNull(here.rocketing())
        keeper.fired(DONE)
        until("the server is told") { server.rockets == "null" }
        reads()
        until("there is no use for their picture") { here.rockets == null }
        assertEquals(listOf("""one: rockets {"day":"$DONE"}"""), server.told)
    }

    @Test
    fun `where the server could not light them they are there again as it says`() = following {
        until("they can be lit") { here.rocketing() != null }
        server.dark = false
        server.rockets = ROCKETS.replace("\"now\":true", "\"now\":false")
        keeper.fired(DONE)
        until("the server is told") { server.told.size == 1 }
        until("the next evening") { here.garden!!.rockets != null }
        assertNull(here.rocketing(), "it is no time for that")
        server.dark = true
        server.rockets = ROCKETS
        reads()
        until("they can be lit") { here.rocketing() != null }
        keeper.fired(DONE)
        until("and that counts") { server.rockets == "null" }
        assertEquals(2, server.told.size)
    }

    @Test
    fun `only what there is can have been seen`() = following {
        server.rockets = null
        server.telling = null
        until("the garden of an older server") { here.garden != null && here.old.size == 2 }
        assertNull(here.garden!!.telling ?: here.garden!!.rockets)
        assertNull(here.party())
        assertNull(here.rocketing())
        keeper.fired(DONE)
        keeper.fired("")
        keeper.listened(DAY)
        keeper.listened("")
        reads()
        assertEquals(emptyList(), server.told)
        assertTrue("rockets" !in server.asked)
    }

    @Test
    fun `the garden is read again as soon as something waits in it`() = following {
        until("the garden") { here.garden != null }
        val was = here.reads
        // What it feels like is no news in the garden.
        buddy.value = view().let { it.copy(view = it.view!!.copy(speaking = true)) }
        delay(200)
        assertEquals(was, here.reads)
        for (what in listOf("rockets", "telling", null)) {
            val before = here.reads
            buddy.value = view(waits = what)
            until("it is read again: $what") { here.reads > before }
        }
        assertNotNull(here.garden)
    }

    private companion object {
        const val DAY = "2026-12-25"
        const val DONE = "2026-12-24"
        const val TELLING = """{"day":"$DAY","by":2,"of":"2026-10-14","text":"We had rain.","clouds":["rain"],"name":"Tavupath","old":[2,1]}"""
        const val ROCKETS = """{"day":"$DONE","why":"project","now":true,"at":[1,2],"from":[2,2],"stand":[3,2],"opens":[{"into":"flower","at":[1,0],"after":900,"colours":["#ffd35a","#fff4bd"]}]}"""
    }
}
