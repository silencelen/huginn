package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenBuilt
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.BuddyErrand
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.wishes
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

/** What the server says of it while it builds something at home: what this client reads of that, says in words, and has here to paint. */
class BuddyBusyTest {
    // ------------------------------------------------------------ words

    private fun says(does: String?, pose: String = "idle", mood: String = "content", sign: Int? = null, energy: Int? = 64, outing: BuddyOuting? = null) =
        BuddyWords.state(Buddy(name = "Skaii", stage = "grown", mood = BuddyMood(pose = pose, mood = mood, energy = energy, sign = sign)), outing, busy = does?.let { BuddyBusy(it) })

    @Test
    fun `it says where it is at home and what it does there`() {
        assertEquals("at its vegetable patch, digging · 64%", says("digs"))
        assertEquals("at its vegetable patch, sowing · 64%", says("sows"))
        assertEquals("at its vegetable patch, watering · 64%", says("waters"))
        assertEquals("at its vegetable patch, picking what is ripe · 64%", says("picks"))
        assertEquals("on its lookout, looking at the stars · 64%", says("stars"))
        // There the server does not say which of the two it is.
        assertEquals("building something · 64%", says("builds", pose = "hammering"))
        assertEquals("building something · 64%", says("builds"))
        assertEquals("on its lookout, looking at the stars", says("stars", energy = null))
    }

    @Test
    fun `with something else on its mind that is what there is to say`() {
        assertEquals("at its vegetable patch, delighted · 64%", says("waters", pose = "happy", mood = "delighted"))
        assertEquals("on its lookout, delighted · 64%", says("stars", pose = "happy", mood = "delighted"))
        assertEquals("delighted · 64%", says("builds", pose = "happy", mood = "delighted"))
        assertEquals("2 prompts waiting", says("waters", pose = "waiting", mood = "waiting", sign = 2))
        // It hammers for a task somewhere else on the server, and is at its bed all the same.
        assertEquals("at its vegetable patch, busy · 64%", says("waters", pose = "hammering", mood = "busy"))
    }

    @Test
    fun `what this client has no word for is as if there was none`() {
        assertEquals("calm · 64%", says("knits"))
        assertEquals("calm · 64%", says(null))
        assertEquals("calm · 64%", says(""))
        assertNull(BuddyWords.place(BuddyBusy("knits")))
        // On a trip that is where it is.
        assertEquals("by the sea, fishing · 64%", says("waters", outing = BuddyOuting(1, "sea", "there", "fish")))
        // With its bundle packed it is at home still.
        assertEquals("at its vegetable patch, watering · 64%", says("waters", outing = BuddyOuting(1, "sea", "packed")))
    }

    @Test
    fun `in a word or two for where there is no room for more`() {
        assertEquals("at its vegetable patch", BuddyWords.place(BuddyBusy("digs")))
        assertEquals("on its lookout", BuddyWords.place(BuddyBusy("stars")))
        assertEquals("building something", BuddyWords.place(BuddyBusy("builds")))
    }

    @Test
    fun `a screen reader says that of its picture`() {
        val view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle", mood = "content")), busy = BuddyBusy("stars", right = true))
        assertEquals("Skaii, on its lookout, looking at the stars", BuddyWords.picture(view))
        assertEquals("Skaii, out for a walk", BuddyWords.picture(view, out = true))
    }

    // ------------------------------------------------------------ what goes by it

    @Test
    fun `it looks to the right for what it does and never with a sign in its hands`() {
        fun view(busy: BuddyBusy?, sign: Int? = null) = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle", sign = sign)), busy = busy)
        assertTrue(view(BuddyBusy("waters", right = true)).looksRight)
        assertFalse(view(BuddyBusy("waters", right = false)).looksRight)
        assertFalse(view(BuddyBusy("waters", right = true), sign = 2).looksRight)
        assertFalse(view(null).looksRight)
        assertTrue(view(null).copy(outing = BuddyOuting(1, "sea", "there", "fish", right = true)).looksRight)
    }

    @Test
    fun `it stays at that and comes out for no stroll`() {
        fun wishes(busy: BuddyBusy?, popOut: Boolean = false) = BuddyState(view = BuddyView(buddy = Buddy(mood = BuddyMood(pose = "idle", stroll = true, popOut = popOut)), busy = busy)).wishes()
        assertEquals(setOf(BuddyErrand.STROLL), wishes(null))
        assertEquals(emptySet(), wishes(BuddyBusy("waters")))
        // What has waited for somebody for long is another matter.
        assertEquals(setOf(BuddyErrand.PROMPT), wishes(BuddyBusy("waters"), popOut = true))
    }

    // ------------------------------------------------------------ read from the server

    private class Server {
        val asked = MutableStateFlow(emptyList<String>())
        @Volatile var busy: String? = STARS
        @Volatile var builds: String? = """[{"id":"patch","name":"Its vegetable patch","says":"Peas and radishes."},{"id":"lookout","name":"Its lookout","says":"It is done."}]"""
        @Volatile var outing = "null"

        private fun garden() = """{"sheets":{"garden":"land"},"outing":$outing${busy?.let { ",\"busy\":$it" }.orEmpty()}${builds?.let { ",\"builds\":$it" }.orEmpty()}}"""
        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "one" },
            transport = mockTransport(token = "one") { r ->
                val of = r.url.parameters["of"]
                asked.update { it + listOfNotNull(of ?: r.url.encodedPath.removePrefix("/v1/"), r.url.parameters["id"]).joinToString(" ") }
                when {
                    r.url.encodedPath == "/v1/garden" -> respond(garden())
                    of == "garden" -> respond("""{"key":"land","wide":4,"tall":3,"line":1,"palette":{"a":"#010203"},"rows":["aaaa","aaaa","aaaa"],"places":[{"of":"build","build":"lookout","x":1,"y":0,"wide":2,"tall":3},{"of":"silo","x":0,"y":0,"wide":1,"tall":1}]}""")
                    of == "outside" -> respond("""{"key":"${r.url.parameters["id"]} by night","size":2,"palette":{"r":"#cc2200"},"frames":[["r.",".r"]],"clips":{"now":[[0,500]]}}""")
                    else -> respond("""{"error":"none"}""", HttpStatusCode.NotFound)
                }
            },
        )
    }
    private val server = Server()
    private val buddy = MutableStateFlow(BuddyState(available = true, view = BuddyView(hatched = true, buddy = Buddy(name = "Skaii"))))
    private var keeper = GardenKeeper(server.client, buddy, pollMs = 200)

    /** The keeper begins once [test] waits for the first time: what it says of the server before that is what the first answer has. */
    private fun following(test: suspend CoroutineScope.() -> Unit): Unit = runBlocking {
        val it = async { withContext(Dispatchers.Default) { keeper.follow() } }
        try { withTimeout(10_000) { test() } } finally { it.cancelAndJoin() }
    }
    private suspend fun until(what: String, done: () -> Boolean) { withTimeout(5_000) { while (!done()) delay(5) }; assertTrue(done(), what) }

    @Test
    fun `what it is at is read whole and what it has with it there is here to paint`() = following {
        until("its things") { keeper.state.value.things.keys == setOf("falling", "rail", "pours") }
        val garden = keeper.state.value.garden!!
        assertEquals(
            GardenBusy(
                "stars", listOf(3, 0), right = true, by = listOf(3, 2),
                things = listOf(GardenWith("falling", listOf(0, 0), sheet = "falling by night"), GardenWith("rail", listOf(3, 0), front = true, held = true, sheet = "rail by night"), GardenWith("pours", listOf(0, 0), front = true, rides = listOf(0), sheet = "pours by night")),
                way = listOf(GardenLeg(listOf(3, 0), 900, clip = "now"), GardenLeg(listOf(1, 0), 200, clip = "walk")),
            ),
            garden.busy,
        )
        assertEquals(listOf(GardenBuilt("patch", "Its vegetable patch", "Peas and radishes."), GardenBuilt("lookout", "Its lookout", "It is done.")), garden.builds)
        assertEquals("lookout", keeper.state.value.land!!.places.single { it.of == GardenPlace.BUILD }.build)
        // Once each, and not again with every look.
        delay(700)
        assertEquals(1, server.asked.value.count { it == "outside rail" })
        // It is over: what it had with it goes.
        server.busy = "null"
        until("they are gone") { keeper.state.value.garden?.busy == null && keeper.state.value.things.isEmpty() }
    }

    @Test
    fun `it is read anew as soon as it is at something else`() {
        // Its next look at all of that by itself is far away.
        keeper = GardenKeeper(server.client, buddy, pollMs = 600_000)
        following {
            until("the garden") { keeper.state.value.things.isNotEmpty() }
            server.busy = """{"does":"digs","at":[1,2],"right":true,"by":null,"things":[{"id":"spade","at":[1,2],"front":true,"held":true,"sheet":"spade by night"}],"way":[]}"""
            buddy.update { it.copy(view = it.view!!.copy(busy = BuddyBusy("digs", right = true))) }
            until("its spade") { keeper.state.value.things.keys == setOf("spade") }
            assertNull(keeper.state.value.garden!!.busy!!.by)
            // It feels otherwise about it, or somebody has petted it: that is no news in the garden.
            val was = server.asked.value.size
            buddy.update { it.copy(view = it.view!!.copy(buddy = it.view!!.buddy!!.copy(mood = BuddyMood(pose = "happy", mood = "delighted"))), acts = 3) }
            delay(200)
            assertEquals(was, server.asked.value.size)
        }
    }

    @Test
    fun `an older server has neither and all is as it was`() = following {
        server.busy = null
        server.builds = null
        until("the garden") { keeper.state.value.garden != null }
        assertNull(keeper.state.value.garden!!.busy)
        assertEquals(emptyList(), keeper.state.value.garden!!.builds)
        assertEquals(emptyMap(), keeper.state.value.things)
    }

    private companion object {
        const val STARS = """{"does":"stars","at":[3,0],"right":true,"by":[3,2],
            "things":[{"id":"falling","at":[0,0],"front":false,"sheet":"falling by night"},{"id":"rail","at":[3,0],"front":true,"held":true,"sheet":"rail by night"},{"id":"pours","at":[0,0],"front":true,"rides":[0],"sheet":"pours by night"}],
            "way":[{"at":[3,0],"ms":900,"up":0,"clip":"now"},{"at":[1,0],"ms":200,"up":0,"clip":"walk"}]}"""
    }
}
