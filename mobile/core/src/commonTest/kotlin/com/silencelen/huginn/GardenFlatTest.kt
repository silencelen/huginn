package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.HuginnClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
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

/** A garden in layers that this client can make nothing of: it has the one picture then, and the megabyte of the other is not fetched time and again. */
class GardenFlatTest {
    private class Server {
        val asked = MutableStateFlow(emptyList<String>())
        @Volatile var land = "land-1"
        @Volatile var moon = MOON
        @Volatile var down = false

        private fun picture(more: String = "") = """{"key":"$land","wide":4,"tall":3,"line":1,"palette":{"a":"#010203"},"rows":["aaaa","aaaa","aaaa"]$more}"""
        private fun behind() = ""","behind":{"sky":{"wide":1,"tall":2,"palette":{"b":"#90c0e0"},"rows":["b","b"]},"moon":$moon}"""
        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "one" },
            transport = mockTransport(token = "one") { r ->
                val layers = r.url.parameters["layers"]
                when {
                    r.url.encodedPath == "/v1/garden" -> { asked.update { it + "all" }; respond("""{"sheets":{"garden":"$land"}}""") }
                    r.url.parameters["of"] != "garden" -> respond("""{"error":"none"}""", HttpStatusCode.NotFound)
                    down -> { asked.update { it + "down" }; respond("""{"error":"later"}""", HttpStatusCode.ServiceUnavailable) }
                    else -> { asked.update { it + if (layers == "1") "layers" else "one picture" }; respond(picture(if (layers == "1") behind() else "")) }
                }
            },
        )
    }
    private val server = Server()
    private val buddy = MutableStateFlow(BuddyState(available = true, view = BuddyView(hatched = true, buddy = Buddy(name = "Skaii"))))
    private val keeper = GardenKeeper(server.client, buddy, pollMs = 600_000)
    private val here get() = keeper.state.value
    private val asked get() = server.asked.value

    private fun following(test: suspend CoroutineScope.() -> Unit): Unit = runBlocking {
        val it = async { withContext(Dispatchers.Default) { keeper.follow() } }
        try { withTimeout(15_000) { test() } } finally { it.cancelAndJoin() }
    }
    private suspend fun until(what: String, done: () -> Boolean) { withTimeout(5_000) { while (!done()) delay(5) }; assertTrue(done(), what) }

    /** It reads once more, and what it has asked for until it is through with that. */
    private suspend fun again(): List<String> {
        val was = here.reads
        server.asked.value = emptyList()
        keeper.look()
        until("another read") { here.reads > was && asked.size > 0 }
        // Whatever it fails at it tries again after three seconds.
        delay(200)
        return asked
    }

    @Test
    fun `where the layers are of no use the one picture is shown and neither is asked for again`() {
        for ((what, moon) in listOf("a moon without a row" to """{"wide":2,"tall":2,"rows":[]}""", "a moon that is a number" to "5")) {
            server.land = "land with $what"
            server.moon = moon
            following {
                until("the garden with $what") { here.land?.key == server.land }
                assertNull(here.land?.behind)
                delay(200)
                assertEquals(listOf("all", "layers", "one picture"), asked, what)
                assertEquals(listOf("all"), again(), "it has what it needs")
                assertEquals(0, asked.count { it == "layers" })
            }
            server.asked.value = emptyList()
        }
    }

    @Test
    fun `the next garden is asked for in layers again`() = following {
        server.moon = "5"
        until("the garden") { here.land != null }
        server.land = "land-2"
        assertEquals(listOf("all", "layers", "one picture"), again())
        server.land = "land-3"
        server.moon = MOON
        assertEquals(listOf("all", "layers"), again())
        assertNotNull(here.land?.behind)
    }

    @Test
    fun `where they could not be had just now they are asked for again and not the one picture`() = following {
        server.down = true
        until("a try") { "down" in asked }
        delay(200)
        assertEquals(listOf("all", "down"), asked)
        assertNull(here.land)
        server.down = false
        assertEquals(listOf("all", "layers"), again())
        assertNotNull(here.land?.behind)
    }

    private companion object { const val MOON = """{"wide":2,"tall":2,"palette":{"c":"#fffbe8"},"rows":["cc","cc"]}""" }
}
