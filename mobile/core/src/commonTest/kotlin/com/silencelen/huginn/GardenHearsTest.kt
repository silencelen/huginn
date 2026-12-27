package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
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
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The buddy has thought of something else to do, and does that at another place of its garden: whoever is there does not wait for that. */
class GardenHearsTest {
    @Volatile private var stand = 1 to 1
    private val asked = MutableStateFlow(0)
    private val client = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "one" },
        transport = mockTransport(token = "one") { r ->
            val (x, y) = stand
            when {
                r.url.encodedPath == "/v1/garden" -> { asked.update { it + 1 }; respond("""{"sheets":{"garden":"land $x"}}""") }
                r.url.parameters["of"] == "garden" -> respond("""{"key":"land $x","wide":4,"tall":3,"line":1,"stand":[$x,$y],"palette":{"a":"#010203"},"rows":["aaaa","aaaa","aaaa"]}""")
                else -> respond("""{"error":"none"}""", HttpStatusCode.NotFound)
            }
        },
    )
    private val buddy = MutableStateFlow(BuddyState(available = true, view = BuddyView(hatched = true, buddy = Buddy(name = "Skaii"), sheets = BuddySheetKeys(meadow = "dry"))))
    private val keeper = GardenKeeper(client, buddy, pollMs = 600_000)

    private fun following(test: suspend CoroutineScope.() -> Unit): Unit = runBlocking(Dispatchers.Default) {
        val it = async { keeper.follow() }
        try { withTimeout(10_000) { test() } } finally { it.cancelAndJoin() }
    }
    private suspend fun until(what: String, done: () -> Boolean) { withTimeout(5_000) { while (!done()) delay(5) }; assertTrue(done(), what) }
    private suspend fun isAt(x: Int) = until("it is at $x") { keeper.state.value.land?.stand == listOf(x, 1) }
    private fun does(pose: String, own: Boolean) = buddy.update { it.copy(view = it.view!!.copy(buddy = it.view!!.buddy!!.copy(mood = BuddyMood(pose = pose, settled = own)))) }

    @Test
    fun `as it begins something else of its own the garden says at once where`() = following {
        does("reading", own = true)
        isAt(1)
        stand = 3 to 1
        does("napping", own = true)
        isAt(3)
        stand = 2 to 1
        does("painting", own = true)
        isAt(2)
    }

    @Test
    fun `nobody asks where it is while it goes about`() = following {
        does("idle", own = false)
        isAt(1)
        delay(50)
        val before = asked.value
        for (pose in listOf("working", "waiting", "sweeping", "idle")) { does(pose, own = false); delay(20) }
        assertEquals(before, asked.value)
    }
}
