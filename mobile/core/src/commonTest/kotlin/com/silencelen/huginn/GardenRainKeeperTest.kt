package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddySheetKeys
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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The umbrella of the buddy: when this client has it here to paint, and when not any more. */
class GardenRainKeeperTest {
    private class Server {
        val asked = MutableStateFlow(emptyList<String>())
        @Volatile var over: String? = null
        @Volatile var land = "land"
        @Volatile var fails = false

        private fun garden() = """{"sheets":{"garden":"$land","ball":"ball","guests":"guests"},"moving":[{"id":"mill","at":[1,1],"sheet":"mill"}],"over":${over?.let { """{"sheet":"$it","at":[4,0]}""" }}}"""
        private fun sheet(key: String) = """{"key":"$key","size":2,"palette":{"r":"#cc2200"},"frames":[["r.",".r"]],"clips":{"now":[[0,500]],"walk":[[0,130]]},"foot":[1,1]}"""
        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "one" },
            transport = mockTransport(token = "one") { r ->
                val of = r.url.parameters["of"]
                asked.update { it + (of ?: r.url.encodedPath.removePrefix("/v1/")) }
                when {
                    r.url.encodedPath == "/v1/garden" -> respond(garden())
                    of == "garden" -> respond("""{"key":"$land","wide":4,"tall":3,"line":1,"palette":{"a":"#010203"},"rows":["aaaa","aaaa","aaaa"]}""")
                    of == "over" && !fails && over != null -> respond(sheet(over!!))
                    of == "ball" || of == "guests" || of == "moving" -> respond(sheet(if (of == "moving") "mill" else of!!))
                    else -> respond("""{"error":"none"}""", HttpStatusCode.NotFound)
                }
            },
        )
    }
    private val server = Server()
    private val buddy = MutableStateFlow(BuddyState(available = true, view = BuddyView(hatched = true, buddy = Buddy(name = "Skaii"), sheets = BuddySheetKeys(meadow = "dry"))))
    private val keeper = GardenKeeper(server.client, buddy, pollMs = 600_000)
    private val here get() = keeper.state.value

    /** The keeper begins once [test] waits for the first time: what it says of the server before that is what the first answer has. */
    private fun following(test: suspend CoroutineScope.() -> Unit): Unit = runBlocking {
        val it = async { withContext(Dispatchers.Default) { keeper.follow() } }
        try { withTimeout(10_000) { test() } } finally { it.cancelAndJoin() }
    }
    private suspend fun until(what: String, done: () -> Boolean) { withTimeout(5_000) { while (!done()) delay(5) }; assertTrue(done(), what) }

    @Test
    fun `as it begins to rain its umbrella is here with the picture and before anything that can wait`() = following {
        until("the garden") { here.moving.isNotEmpty() }
        assertNull(here.over)
        assertFalse("over" in server.asked.value, "nobody asks for one in the sun")
        server.asked.value = emptyList()
        server.over = "over by day"
        server.land = "wet"
        buddy.update { it.copy(view = it.view!!.copy(sheets = BuddySheetKeys(meadow = "wet"))) }
        until("it") { here.over?.key == "over by day" }
        assertEquals(listOf("garden", "garden", "over"), server.asked.value.take(3), "the garden, its picture, and that")
        assertEquals(1 to 1, here.over!!.foot.let { it[0] to it[1] })
    }

    @Test
    fun `it is fetched once and again only as there is another light`() = following {
        server.over = "over by day"
        until("it") { here.over != null }
        val reads = here.reads
        keeper.look()
        until("another look") { here.reads > reads }
        delay(50)
        assertEquals(1, server.asked.value.count { it == "over" })
        server.over = "over by night"
        keeper.look()
        until("by that light") { here.over?.key == "over by night" }
        assertEquals(2, server.asked.value.count { it == "over" })
    }

    @Test
    fun `once the rain is over it is gone`() = following {
        server.over = "over by day"
        until("it") { here.over != null }
        server.over = null
        keeper.look()
        until("it is folded") { here.garden!!.over == null && here.over == null }
    }

    @Test
    fun `one that could not be had is asked for again and all else is there`() = following {
        server.over = "over by day"
        server.fails = true
        until("the garden") { here.moving.isNotEmpty() && "over" in server.asked.value }
        assertNull(here.over)
        server.fails = false
        until("the next time it is here") { here.over != null }
    }
}
