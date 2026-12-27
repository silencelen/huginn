package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenGrowth
import com.silencelen.huginn.data.GardenHuginn
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenLamp
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenSaid
import com.silencelen.huginn.data.GardenSeats
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.GardenStory
import com.silencelen.huginn.data.GardenSun
import com.silencelen.huginn.data.GardenSunset
import com.silencelen.huginn.data.GardenYears
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenSound
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.TuneSound.RATE
import com.silencelen.huginn.ui.VoiceSound
import com.silencelen.huginn.ui.down
import com.silencelen.huginn.ui.fit
import com.silencelen.huginn.ui.next
import com.silencelen.huginn.ui.under
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CompletableDeferred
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
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The evening in the garden: the sun that goes down, and Huginn, who looks in. What the server says of both, and what this client makes of that. */
class GardenEveningTest {
    // ------------------------------------------------------------ in words

    @Test
    fun `it says who it is with`() {
        val calm = Buddy(name = "Skaii", stage = "grown", mood = BuddyMood(pose = "idle", mood = "content", energy = 64))
        assertEquals("with Huginn, telling each other about the day · 64%", BuddyWords.state(calm, busy = BuddyBusy("talks")))
        assertEquals("with Huginn", BuddyWords.place(BuddyBusy("talks")))
        assertEquals("with Huginn, delighted · 64%", BuddyWords.state(calm.copy(mood = BuddyMood(pose = "happy", mood = "delighted", energy = 64)), busy = BuddyBusy("talks")))
    }

    @Test
    fun `whoever cannot see it hears where it sits`() {
        val library = GardenPlace(of = GardenPlace.HOUSE, house = "library", x = 361, y = 138, wide = 67, tall = 80)
        val land = GardenPicture(wide = 1_000, tall = 300, places = listOf(GardenPlace(of = GardenPlace.SILO, x = 296, y = 130, wide = 47, tall = 88), library, GardenPlace(of = GardenPlace.HOUSE, house = "art-museum", x = 455, y = 160, wide = 95, tall = 58)))
        assertEquals(library, land.under(402 to 149))
        assertEquals("art-museum", land.under(534 to 179)?.house)
        assertNull(land.under(434 to 204))
        assertNull(land.under(319 to 140), "the silo is no house")
        assertEquals("Huginn, on the roof of the library", GardenWords.huginn("library"))
        assertEquals("Huginn, on the roof of the art museum", GardenWords.huginn("art-museum"))
        assertEquals("Huginn, on the fence", GardenWords.huginn(null))
    }

    // ------------------------------------------------------------ a view of it

    @Test
    fun `a view goes up for what flies there and its pixels stay as large as they are`() {
        val land = GardenPicture(key = "g", wide = 1_000, tall = 300, line = 210, seen = listOf(152, 258), walk = listOf(160, 420), rows = listOf("a"))
        for ((wide, tall) in listOf(1080 to 1680, 1080 to 1200, 1200 to 740, 2800 to 1600, 720 to 900)) {
            val (was, now) = land.fit(wide, tall, 8) to land.copy(flies = 67).fit(wide, tall, 8)
            assertEquals(was.copy(top = now.top), now, "$wide x $tall")
            val least = (258 + 1 - tall / now.pixel).coerceAtLeast(0)
            assertEquals(minOf(was.top, maxOf(67, least)), now.top, "$wide x $tall: as far up as it can while the ground is in view")
        }
        // Where all of that is in view already nothing is another way.
        assertEquals(land.fit(1080, 1680, 8), land.copy(flies = 140).fit(1080, 1680, 8))
    }

    @Test
    fun `somebody on a roof is in every view while they are there`() {
        val land = GardenPicture(key = "g", wide = 1_000, tall = 300, line = 210, seen = listOf(110, 258), walk = listOf(160, 420), rows = listOf("a"), flies = 48)
        for ((wide, tall) in listOf(1080 to 1680, 700 to 450, 700 to 300, 2340 to 900, 400 to 260)) {
            val now = land.fit(wide, tall, 3, up = 69)
            assertTrue(now.top <= 69 && now.down(258) * now.pixel < tall, "$wide x $tall: $now")
            assertEquals(land.fit(wide, tall, 3), land.fit(wide, tall, 3, up = null))
        }
        // Where that was in view already nothing is another way.
        for (up in listOf(69, 110, 200, 9_000)) assertEquals(land.fit(1300, 760, 3), land.fit(1300, 760, 3, up = up), "$up")
        assertEquals(land.fit(700, 450, 3), land.fit(700, 450, 3, up = 110))
        assertTrue(land.fit(700, 450, 3, up = -40).top >= 0)
    }

    // ------------------------------------------------------------ the sun

    @Test
    fun `the sun goes down by whole rows until it is dark`() {
        val sun = GardenSun(listOf(354, 126), 74)
        val evening = GardenSunset(from = -600_000, to = 1_200_000, suns = listOf(sun), sheet = "sun")
        assertEquals(listOf(0, 0, 24, 73, null, null), listOf(-700_000L, -600_000, 0, 1_199_999, 1_200_000, 9_000_000).map { evening.down(sun, it) })
        // It is painted anew only as it has come to the next row, which takes some time.
        var ms = -600_000L
        val rows = ArrayList<Int?>()
        while (rows.lastOrNull() != null || rows.isEmpty()) {
            rows += evening.down(sun, ms)
            if (rows.last() == null) break
            val long = evening.next(sun, ms)
            assertTrue(long in 20_000..26_000, "row ${rows.last()} for $long ms")
            assertEquals(rows.last(), evening.down(sun, ms + long - 1), "nothing is another way before that")
            ms += long
        }
        assertEquals((0..73).toList() + null, rows)
        assertEquals(1_200_000, ms)
        // One that goes nowhere is there until it is dark, and numbers that make no sense make no sun.
        assertEquals(0 to 1_200_000L, evening.down(GardenSun(listOf(1, 1), 0), 0) to evening.next(GardenSun(listOf(1, 1), 0), 0))
        assertNull(GardenSunset(from = 5, to = 5).down(sun, 5))
        assertTrue(GardenSunset(from = 9, to = 5).next(sun, 0) > 0)
    }

    // ------------------------------------------------------------ what is heard

    private fun ShortArray.loud(): Double = sqrt(sumOf { it.toDouble() * it } / size)

    @Test
    fun `it croaks once and that is short and low and quiet`() {
        val croak = GardenSound.croak()
        assertTrue(croak.size in RATE / 5..RATE / 2, "${croak.size * 1_000 / RATE} ms")
        val purr = VoiceSound.purr()
        assertTrue(croak.loud() < 0.6 * purr.loud() && croak.maxOf { abs(it.toInt()) } in 1_500..6_500, "${croak.loud()} beside ${purr.loud()}, and at most ${croak.maxOf { abs(it.toInt()) }}")
        // It neither begins nor ends with a crack: it comes out of silence, and goes back into that.
        assertEquals(0 to 0, croak.first().toInt() to croak.last().toInt())
        assertTrue(croak.take(RATE / 500).all { abs(it.toInt()) < 400 }, "${croak.take(RATE / 500).maxOf { abs(it.toInt()) }}")
        assertTrue(croak.takeLast(RATE / 500).all { abs(it.toInt()) < 300 })
        val most = croak.maxOf { abs(it.toInt()) }
        assertTrue(croak.toList().zipWithNext().all { (a, b) -> abs(b - a) < 0.4 * most }, "from one sample to the next there is no step in it")
        // Most of what is in it is low: with only that left it is nearly as loud.
        var low = 0.0
        val under = ShortArray(croak.size) { low += (croak[it] - low) * 0.16; low.toInt().toShort() }
        assertTrue(under.loud() > 0.55 * croak.loud(), "${under.loud()} of ${croak.loud()}")
        assertTrue(croak.contentEquals(GardenSound.croak()))
    }

    // ------------------------------------------------------------ what waits, in the dark

    private val body = BuddySheet("s", 2, mapOf("r" to "#cc2200"), listOf(listOf("r.", ".r")), mapOf("now" to listOf(listOf(0.0, 500.0)), "walk" to listOf(listOf(0.0, 200.0))))
    private fun nest(n: Int) = GardenPlace(of = GardenPlace.ELDER, generation = n, x = 20 + 50 * n, y = 60, wide = 32, tall = 32)
    private fun garden(night: Boolean, all: Garden) = GardenState(
        garden = all, elders = mapOf(1 to body, 2 to body), old = mapOf(1 to body, 2 to body), parent = body, before = body, cake = body, lantern = body, bundle = GardenPicture(wide = 1, tall = 1, rows = listOf("r")),
        land = GardenPicture(
            key = "land", night = night, wide = 300, tall = 200, line = 140, stand = listOf(150, 154), egg = listOf(110, 152), tree = listOf(100, 145),
            places = listOf(nest(1), nest(2), GardenPlace(of = GardenPlace.SILO, x = 140, y = 100, wide = 24, tall = 30), GardenPlace(of = GardenPlace.SHELTER, shelter = "hut", x = 250, y = 100, wide = 30, tall = 40, door = listOf(260, 140))),
            party = GardenSeats(listOf(126, 156), listOf(listOf(152, 158), listOf(76, 157))), cake = GardenSeats(listOf(130, 156), listOf(listOf(158, 158), listOf(76, 157)), stand = listOf(104, 154)),
            tells = GardenSeats(listOf(126, 156), listOf(listOf(152, 158), listOf(76, 157))),
        ),
    )

    @Test
    fun `what waits goes on in the dark too for as long as it is time for that`() {
        for (night in listOf(false, true)) {
            val which = if (night) "in the dark" else "by day"
            assertEquals(2, garden(night, Garden(handover = 2)).leaving()?.generation, "a goodbye $which")
            for (now in listOf(true, false)) {
                assertEquals("grown".takeIf { now }, garden(night, Garden(party = GardenGrowth("fledgling", "grown", listOf(2, 1), now))).party()?.to, "a party $which")
                assertEquals(3.takeIf { now }, garden(night, Garden(cake = GardenYears(3, listOf(2, 1), now))).party()?.years, "a cake $which")
                assertEquals(4L.takeIf { now }, garden(night, Garden(story = GardenStory(seq = 4, to = "sea", old = listOf(2), now = now))).party()?.story?.seq, "a story $which")
                assertEquals(7L.takeIf { now }, garden(night, Garden(outing = GardenOuting(seq = 7, to = "sea", shelter = "hut", phase = GardenOuting.PACKED, now = now))).going()?.seq, "off on a trip $which")
            }
        }
    }

    // ------------------------------------------------------------ read from the server

    private class Server {
        val asked = MutableStateFlow(emptyList<String>())
        @Volatile var huginn: String? = COMES
        @Volatile var sunset: String? = null
        @Volatile var busy = "null"
        @Volatile var lacks = emptySet<String>()
        /** No picture is answered before this. */
        @Volatile var gate: CompletableDeferred<Unit>? = null
        /** What the server says once somebody has seen it come. */
        @Volatile var then: String = COMES.replace("\"now\":true", "\"now\":false")
        @Volatile var deaf = false

        private fun garden() = """{"sheets":{"garden":"land"},"busy":$busy${huginn?.let { ",\"huginn\":$it" }.orEmpty()}${sunset?.let { ",\"sunset\":$it" }.orEmpty()}}"""
        private fun sheet(key: String) = """{"key":"$key","size":2,"palette":{"r":"#cc2200"},"frames":[["r.",".r"]],"foot":[1,1],"clips":{${listOf("now", "low", "says", "flies", "glides", "lands").joinToString { "\"$it\":[[0,500]]" }}}}"""
        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "one" },
            transport = mockTransport(token = "one") { r ->
                val of = r.url.parameters["of"]
                val what = listOfNotNull(of ?: r.url.encodedPath.removePrefix("/v1/"), r.url.parameters["id"], (r.body as? TextContent)?.text).joinToString(" ")
                asked.update { it + what }
                if (of != null) gate?.await()
                when {
                    of in lacks -> respond("""{"error":"no"}""", HttpStatusCode.ServiceUnavailable)
                    r.method == HttpMethod.Post && r.url.encodedPath == "/v1/garden/huginn" -> if (deaf) respond("""{"error":"no"}""", HttpStatusCode.ServiceUnavailable) else {
                        huginn = then
                        respond("""{"huginn":$then}""")
                    }
                    r.url.encodedPath == "/v1/garden" -> respond(garden())
                    of == "garden" -> respond("""{"key":"land","wide":4,"tall":3,"line":1,"palette":{"a":"#010203"},"rows":["aaaa","aaaa","aaaa"],"flies":0,"dusk":true,"sky":[1,1,1,1]}""")
                    of == "huginn" || of == "huginn-far" || of == "huginn-lamp" || of == "sunset" -> respond(sheet("$of by night"))
                    of == "said" -> respond("""{"wide":2,"tall":1,"palette":{"a":"#010203"},"rows":["aa"],"foot":[1,0]}""")
                    else -> respond("""{"error":"none"}""", HttpStatusCode.NotFound)
                }
            },
        )
    }
    private val server = Server()
    private val buddy = MutableStateFlow(BuddyState(available = true, view = BuddyView(hatched = true, buddy = Buddy(name = "Skaii"))))
    private val keeper = GardenKeeper(server.client, buddy, pollMs = 600_000)
    private val here get() = keeper.state.value

    /** The keeper begins once [test] waits for the first time: what it says of the server before that is what the first answer has. */
    private fun following(test: suspend CoroutineScope.() -> Unit): Unit = runBlocking {
        val it = async { withContext(Dispatchers.Default) { keeper.follow() } }
        try { withTimeout(20_000) { test() } } finally { it.cancelAndJoin() }
    }
    private suspend fun until(what: String, done: () -> Boolean) { withTimeout(8_000) { while (!done()) delay(5) }; assertTrue(done(), what) }
    private suspend fun reads() { val was = here.reads; keeper.look(); until("another answer") { here.reads > was } }
    private fun told() = server.asked.value.filter { it.startsWith("garden/huginn ") }

    @Test
    fun `nobody hears of Huginn before all there is of it can be painted`() = following {
        server.lacks = setOf("huginn-far")
        until("the garden") { here.garden != null }
        until("they are asked for") { "huginn-lamp" in server.asked.value }
        assertNull(here.garden!!.huginn)
        assertNull(here.huginn)
        server.lacks = emptySet()
        keeper.look()
        until("Huginn") { here.garden?.huginn != null }
        assertEquals(
            GardenHuginn(
                "2025-12-25", now = true, at = listOf(2, 1), lamp = GardenLamp(listOf(1, 1), "huginn-lamp by night"),
                talk = listOf(GardenSaid("huginn", "rain"), GardenSaid("buddy", "book")), says = "It says that it rained in the hills.", sheet = "huginn by night", far = "huginn-far by night",
            ),
            here.garden!!.huginn,
        )
        assertEquals(listOf("huginn by night", "huginn-far by night", "huginn-lamp by night"), here.huginn!!.run { listOf(bird.key, far.key, lamp.key) })
        // The large one was here already, and was not asked for again. Nor is any of them with the next answer.
        reads()
        assertEquals(1 to 1, server.asked.value.run { count { it == "huginn" } to count { it == "huginn-lamp" } })
        assertTrue(here.land!!.dusk && here.land!!.flies == 0)
    }

    @Test
    fun `whoever comes in waits for all of that at once and not for one after the other`() {
        val gate = CompletableDeferred<Unit>()
        server.gate = gate
        following {
            // The first of them is the answer that says so.
            until("the land and all there is of it are asked for") { server.asked.value.run { count { it == "garden" } == 2 && containsAll(listOf("huginn", "huginn-far", "huginn-lamp")) } }
            assertNull(here.land)
            gate.complete(Unit)
            until("Huginn") { here.land != null && here.garden?.huginn != null }
            assertEquals(5, server.asked.value.count { it == "garden" || it.startsWith("huginn") })
        }
    }

    @Test
    fun `it has come once somebody has seen that and the server hears of it once`() = following {
        until("Huginn") { here.garden?.huginn?.now == true }
        assertEquals(emptyList(), told())
        server.busy = """{"does":"talks","at":[1,2],"right":true,"by":null,"things":[],"way":[]}"""
        keeper.huginnCame()
        assertEquals(false, here.garden!!.huginn!!.now, "at once")
        keeper.huginnCame()
        until("what the buddy does then") { here.garden!!.busy?.does == GardenBusy.TALKS }
        keeper.huginnCame()
        reads()
        assertEquals(listOf("""garden/huginn {"day":"2025-12-25"}"""), told())
        assertEquals(false, here.garden!!.huginn!!.now)
    }

    @Test
    fun `it stays there while the server has not heard of it yet`() = following {
        until("Huginn") { here.garden?.huginn?.now == true }
        server.deaf = true
        keeper.huginnCame()
        until("it is told") { told().isNotEmpty() }
        reads()
        assertEquals(false, here.garden!!.huginn!!.now, "whatever that says of it meanwhile")
        // What the server says once it has heard of that is what there is.
        server.then = server.then.replace("[2,1]", "[3,1]")
        server.deaf = false
        keeper.look()
        until("its other place") { here.garden!!.huginn?.at == listOf(3, 1) }
        assertFalse(here.garden!!.huginn!!.now)
    }

    @Test
    fun `where it has left before the server heard of it nothing of it is there`() = following {
        until("Huginn") { here.garden?.huginn?.now == true }
        server.then = "null"
        keeper.huginnCame()
        until("it is gone") { here.garden!!.huginn == null }
        until("and what it looks like") { here.huginn == null }
    }

    @Test
    fun `with it goes all there was of it and on another evening it comes again`() = following {
        until("Huginn") { here.garden?.huginn?.now == true }
        keeper.huginnCame()
        until("it is told") { told().size == 1 }
        server.huginn = "null"
        reads()
        until("it has left") { here.garden!!.huginn == null && here.huginn == null }
        server.huginn = COMES.replace("12-25", "12-29")
        reads()
        until("another evening") { here.garden!!.huginn?.now == true }
        assertEquals(2, server.asked.value.count { it == "huginn" })
    }

    @Test
    fun `one that nobody can place is as if there was none`() {
        server.huginn = null
        following { nobody() }
    }

    private suspend fun nobody() {
        until("the garden") { here.garden != null }
        for (odd in listOf(COMES.replace("\"at\":[2,1]", "\"at\":[]"), COMES.replace("\"at\":[1,1]", "\"at\":[1]"), COMES.replace("2025-12-25", ""))) {
            server.huginn = odd
            reads()
            assertNull(here.garden!!.huginn, odd)
            assertNull(here.huginn)
        }
        assertFalse("huginn" in server.asked.value)
        // A server that does not know of it does not say so.
        server.huginn = null
        reads()
        assertNull(here.garden!!.huginn ?: here.garden!!.sunset)
    }

    @Test
    fun `the sun is here while it goes down`() = following {
        server.huginn = "null"
        server.sunset = """{"from":-60000,"to":1740000,"suns":[{"at":[2,1],"down":2},{"at":[3,1],"down":1}],"sheet":"sunset by night"}"""
        until("the sun") { here.sunset != null }
        assertEquals(GardenSunset(-60_000, 1_740_000, listOf(GardenSun(listOf(2, 1), 2), GardenSun(listOf(3, 1), 1)), "sunset by night"), here.garden!!.sunset)
        reads()
        assertEquals(1, server.asked.value.count { it == "sunset" })
        server.sunset = "null"
        reads()
        until("it is dark") { here.garden!!.sunset == null && here.sunset == null }
    }

    @Test
    fun `each of their signs is asked for once`() = following {
        until("Huginn") { here.garden?.huginn != null }
        keeper.said("rain")
        keeper.said("rain")
        assertNotNull(here.tales["said:rain"])
        assertEquals(1, server.asked.value.count { it == "said rain" })
        server.lacks = setOf("said")
        keeper.said("book")
        assertNull(here.tales["said:book"])
    }

    private companion object {
        const val COMES = """{"day":"2025-12-25","now":true,"at":[2,1],"lamp":{"at":[1,1],"sheet":"huginn-lamp by night"},"talk":[{"who":"huginn","id":"rain"},{"who":"buddy","id":"book"}],
            "says":"It says that it rained in the hills.","sheet":"huginn by night","far":"huginn-far by night"}"""
    }
}
