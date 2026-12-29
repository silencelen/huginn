package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddySheetKeys
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyTreat
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenGoing
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A client in the garden, against a small stand-in for the server's side of it. */
class GardenKeeperTest {
    private class Server {
        private val log = MutableStateFlow(emptyList<String>())
        val asked: List<String> get() = log.value
        fun startCounting() { log.value = emptyList() }
        var land = "land-1"
        var elders = listOf(1 to "e1")
        var parts = listOf("p0", "p1")
        /** What a part is really called by the time it is asked for. */
        var partKey: (Int) -> String = { parts[it] }
        var down = emptySet<String>()
        var hasGarden = true
        /** Its answer with the small pictures for the bubbles. Null: it knows of none. */
        @Volatile var bubbles: String? = null
        /** What is new, and whether it has been carried; and what it has been told of that. */
        @Volatile var news = listOf<Pair<String, Boolean>>()
        val told = MutableStateFlow(emptyList<String>())
        /** An answer that takes its time. */
        @Volatile var slow = 0L
        /** The next picture of the garden waits for this: what is to be seen before it comes can be looked at in peace. */
        @Volatile var easel: CompletableDeferred<Unit>? = null
        /** What there is no word on at all, from the address it was asked at. */
        @Volatile var silent = emptySet<String>()
        /** The one that hands over, which of them have climbed to their nest, and the names of the pictures there are only now and then. */
        @Volatile var handover: Int? = null
        val climbed = MutableStateFlow(emptyList<String>())
        /** The stage nobody has seen it grow to yet, whether it is time for its party, and the names of the pictures of who comes down for that. */
        @Volatile var party: String? = null
        @Volatile var partyNow = true
        @Volatile var old = emptyList<Pair<Int, String>>()
        val partied = MutableStateFlow(emptyList<String>())
        /** So many years ago they met; and there are lanterns to be lit. */
        @Volatile var cake: Int? = null
        @Volatile var lights = false
        val days = MutableStateFlow(emptyList<String>())
        /** What is new and comes home from a journey with it. */
        @Volatile var trips = emptySet<String>()
        @Volatile var more = emptyMap<String, String>()
        /** What was found, and whether it is in its corner; and what of that is in the picture. */
        @Volatile var home = listOf<Pair<String, Boolean>>()
        @Volatile var night = false
        /** Its trip, what it brought from those and whether that is in its place, and what it has to tell of the last, all as the server says it. */
        @Volatile var outing = "null"
        @Volatile var finds = listOf<Pair<Int, Boolean>>()
        @Volatile var story = "null"
        /** What moves out there, and the names of those sheets. */
        @Volatile var moving = emptyList<Pair<String, String>>()
        /** What hangs on its line, and the names of those sheets. */
        @Volatile var line = emptyList<Pair<String, String>>()
        val trail = MutableStateFlow(emptyList<String>())
        /** Another token is another server: what each has been told, or would have been. */
        @Volatile var token = "one"
        val heard = MutableStateFlow(emptyList<String>())

        val there = """{"seq":4,"to":"sea","shelter":"hut","phase":"there","day":1,"now":false,"does":"fire","at":[3,2],"right":true,"things":[{"id":"fire","at":[2,2],"front":false,"sheet":"fire"},{"id":"stick","at":[3,2],"front":true,"sheet":"stick"}]}"""

        fun garden() = """{"family":[{"generation":1,"name":"Wauvimi","living":false,"bornAt":5,"retiredAt":9,"works":14,"stats":{"lines":3}}],"buildings":{"library":{"works":3,"floors":1}},"works":[{"id":"w1"}],
            "news":[${news.joinToString { (id, carried) -> """{"id":"$id","building":"library","carried":$carried,"trip":${id in trips}}""" }}],
            "party":${party?.let { """{"from":"fledgling","to":"$it","old":[${old.joinToString { (n) -> "$n" }}],"now":$partyNow}""" }},
            "cake":${cake?.let { """{"years":$it,"old":[${old.joinToString { (n) -> "$n" }}],"now":${!night}}""" }},"lights":$lights,"today":{"name":null,"years":${cake ?: 0}},"fireworks":[90000,2490000],
            "home":[${home.joinToString { (it, placed) -> """{"thing":"$it","name":"a $it","day":"2026-12-22","generation":1,"by":"Wauvimi","placed":$placed}""" }}],
            "outing":$outing,"finds":[${finds.joinToString { (n, placed) -> """{"n":$n,"find":"shell","name":"a shell","to":"sea","day":"2026-12-22","generation":2,"by":"Skaii","placed":$placed}""" }}],"story":$story,"clothes":${if (line.isEmpty()) "null" else """{"at":[1,2],"pieces":[${line.joinToString { (id, key) -> """{"id":"$id","at":[2,1],"sheet":"$key","worn":false}""" }}]}"""},"moving":[${moving.joinToString { (id, key) -> """{"id":"$id","clip":"now","at":[1,1],"sheet":"$key"}""" }}],
            "handover":$handover,"sheets":{"garden":"$land","flag":"flag","elders":{${elders.joinToString { (n, k) -> "\"$n\":\"$k\"" }}},"old":{${old.joinToString { (n, k) -> "\"$n\":\"$k\"" }}}${more.entries.joinToString("") { (of, key) -> ",\"$of\":\"$key\"" }}},"rooms":{"library":{"wide":4,"newest":5,"end":7,"parts":[${parts.joinToString { "\"$it\"" }}]}}}"""
        private val nests = """,{"of":"elder","generation":1,"x":0,"y":0,"wide":2,"tall":1,"tree":[3,2]},{"of":"elder","generation":2,"x":2,"y":0,"wide":2,"tall":1}"""
        fun picture(key: String, more: String = "") = """{"key":"$key","wide":4,"tall":3,"line":1,"palette":{"a":"#010203"},"rows":["aaaa","aaaa","aaaa"]$more}"""
        fun sheet(key: String) = """{"key":"$key","size":2,"palette":{"r":"#cc2200"},"frames":[["r.",".r"]],"clips":{"now":[[0,500]],"petted":[[0,100]]}}"""

        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { token },
            transport = mockTransport { r ->
                val p = r.url.encodedPath
                val of = r.url.parameters["of"]
                val what = of ?: p.removePrefix("/v1/")
                if (r.method == HttpMethod.Post) {
                    heard.update { it + "${r.headers["Authorization"]!!.removePrefix("Bearer ")}: ${p.removePrefix("/v1/garden/")}" }
                    val (id, how) = p.removePrefix("/v1/garden/works/").split('/').let { it[0] to it.getOrElse(1) { "" } }
                    if ("telling" in silent) { log.update { it + "telling" }; delay(60_000) }
                    if ("telling" in down) return@mockTransport respond("""{"error":"no"}""", HttpStatusCode.ServiceUnavailable)
                    if (p.startsWith("/v1/garden/elders/")) {
                        climbed.update { it + p.removePrefix("/v1/garden/elders/") }
                        handover = null
                        return@mockTransport respond("""{"handover":null}""")
                    }
                    if (p.startsWith("/v1/garden/party/")) {
                        partied.update { it + p.removePrefix("/v1/garden/party/") }
                        party = null
                        return@mockTransport respond("""{"party":null}""")
                    }
                    if (p == "/v1/garden/cake/had" || p == "/v1/garden/lanterns/lit") {
                        days.update { it + p.removePrefix("/v1/garden/") }
                        if (p.endsWith("had")) cake = null else lights = false
                        return@mockTransport respond("{}")
                    }
                    if (p.startsWith("/v1/garden/outing/") || p.startsWith("/v1/garden/finds/") || p.startsWith("/v1/garden/stories/")) {
                        trail.update { it + p.removePrefix("/v1/garden/") }
                        if (p.endsWith("placed")) { finds = finds.map { it.first to true }; land = "land with all it found" }
                        if (p.endsWith("left")) outing = there
                        if (p.endsWith("home")) outing = "null"
                        if (p.endsWith("heard")) story = "null"
                        return@mockTransport respond("{}")
                    }
                    if (p.startsWith("/v1/garden/things/")) {
                        val thing = p.split('/')[4]
                        told.update { it + "$thing placed" }
                        if (home.none { it.first == thing }) return@mockTransport respond("""{"error":"there is no such thing"}""", HttpStatusCode.NotFound)
                        home = home.map { if (it.first == thing) thing to true else it }
                        land = "land with ${home.filter { it.second }}"
                        return@mockTransport respond("""{"thing":"$thing","placed":true}""")
                    }
                    told.update { it + "$id $how" }
                    if (id == "gone") return@mockTransport respond("""{"error":"no such work"}""", HttpStatusCode.NotFound)
                    news = if (how == "seen") news.filter { it.first != id } else news.map { if (it.first == id) id to true else it }
                    return@mockTransport respond("""{"news":[]}""")
                }
                log.update { it + listOfNotNull(what, r.url.parameters["generation"], r.url.parameters["part"]).joinToString(" ") }
                if (what in silent) delay(60_000)
                if (of == "garden") easel?.await()
                when {
                    what in down -> respond("""{"error":"no"}""", HttpStatusCode.InternalServerError)
                    of == "garden" -> respond(picture(land, ""","night":$night,"places":[{"of":"silo","x":1,"y":0,"wide":1,"tall":1},{"of":"well","x":0},{"of":"house","house":"library","door":[2,1],"flag":[2,0]}${if (outing == "null") "" else """,{"of":"shelter","shelter":"hut","x":3,"door":[3,1]}"""}${if (party == null && cake == null && story == "null") "" else nests}],"tree":[1,2],"floor":[1,2],"ball":[3,2],
                        "cake":${cake?.let { """{"at":[2,1],"stand":[1,2],"seats":[[3,2],[0,2]]}""" }},"lanterns":[${if (lights) """{"x":1,"y":0,"colour":"red"},{"x":3,"y":1,"colour":"gold"}""" else ""}],
                        "party":${party?.let { """{"at":[2,2],"seats":[[3,2],[0,2],[1,1]]}""" }},"corners":{${home.filter { !it.second }.joinToString { "\"${it.first}\":[3,1]" }}},
                        "tells":{"at":[2,2],"seats":[[3,2],[0,2]]},"finds":{${finds.filter { !it.second }.joinToString { "\"${it.first}\":[1,2]" }}}"""))
                    of == "bubbles" && bubbles != null -> respond(bubbles!!)
                    of == "bubbles" -> respond("""{"error":"not found"}""", HttpStatusCode.BadRequest)
                    of == "flag" -> respond(sheet("flag"))
                    of == "bundle" || of == "bush" && of in more -> respond("""{"key":"${more[of]}","wide":2,"tall":1,"palette":{"a":"#010203"},"rows":["aa"]}""")
                    of in more -> respond(sheet(more.getValue(of!!)))
                    of == "old" -> respond(sheet(old.first { "${it.first}" == r.url.parameters["generation"] }.second))
                    of == "tale" && r.url.parameters["id"] == "gone" -> respond("""{"error":"no such work"}""", HttpStatusCode.NotFound)
                    of == "outside" -> respond(sheet("${r.url.parameters["id"]}"))
                    of == "hanging" -> respond(sheet(line.toMap().getValue(r.url.parameters["id"]!!)))
                    of == "moving" -> respond(sheet(moving.toMap().getValue(r.url.parameters["id"]!!)))
                    of == "cover" -> respond("""{"key":"c","wide":100,"tall":142,"palette":{"a":"#010203"},"rows":[${List(142) { "\"" + "a".repeat(100) + "\"" }.joinToString(",")}]}""")
                    of == "work" || of == "tale" || of == "thought" || of == "thing" || of == "find" -> respond("""{"key":"k","wide":2,"tall":1,"palette":{"a":"#010203"},"rows":["aa"]}""")
                    of == "elder" -> respond(sheet(elders.first { "${it.first}" == r.url.parameters["generation"] }.second))
                    of == "room" -> respond(picture(partKey(r.url.parameters["part"]!!.toInt()), ""","places":[{"of":"work","id":"w1","title":"Puddles","maker":"Wauvimi"}]"""))
                    p == "/v1/garden" && hasGarden -> garden().let { delay(slow); respond(it) }
                    p == "/v1/garden/works/w1" -> respond("""{"work":{"id":"w1","kind":"text","title":"Puddles","body":"One."},"before":null,"after":"w3"}""")
                    else -> respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
                }
            }.also { it.probeAnswer = { url -> MockTransport.provenReply(url, token, it.serverFp) } },
        )
    }

    private val server = Server()
    private val buddy = MutableStateFlow(BuddyState())
    private val keeper = GardenKeeper(server.client, buddy, pollMs = 60_000)

    @Test
    fun `whoever has gone and is back knows how long ago the server has said all of it`() = runBlocking<Unit> {
        var ms = 5_000L
        val by = GardenKeeper(server.client, buddy, pollMs = 60_000, now = { ms })
        buddy.value = view()
        assertTrue(by.refresh())
        ms += 700
        assertEquals(700, by.age())
        server.down = setOf("garden")
        by.refresh()
        assertEquals(700, by.age(), "it has said nothing since")
        // What is still on the screen is as old as it was, whatever has come since. And that knows how long there was nothing before it.
        val shown = by.state.value
        server.down = emptySet()
        ms += 60_000
        assertTrue(by.refresh())
        assertEquals(listOf(0L, 60_700L), listOf(by.age(), by.age(shown)))
        assertEquals(listOf(0L, 60_700L), listOf(shown.after, by.state.value.after))
    }
    private val here get() = keeper.state.value
    private fun view(family: String = "f1", generation: Int = 2, treat: BuddyTreat? = null, night: Boolean = false) =
        BuddyState(available = true, view = BuddyView(family = family, buddy = Buddy(generation = generation), treat = treat, sheets = BuddySheetKeys(meadow = if (night) "night" else "day")))

    private suspend fun until(what: String, done: () -> Boolean) = withTimeout(10_000) { while (!done()) delay(3) }.let { assertTrue(done(), what) }
    /** The keeper begins once [test] waits for the first time: what it says of the server before that is what the first answer has. */
    private fun following(keeper: GardenKeeper = this.keeper, test: suspend CoroutineScope.() -> Unit) = runBlocking {
        val life = launch { withContext(Dispatchers.Default) { keeper.follow() } }
        test()
        life.cancelAndJoin()
    }

    private val asked get() = server.asked.filter { it in listOf("flag", "work") }
    private fun errands() = here.errand()

    @Test
    fun `what is new is carried home, seen there, and each of it told once`() = following {
        server.news = listOf("w1" to true, "w2" to false, "w3" to false)
        buddy.value = view()
        until("something to hold") { errands() != null }
        assertEquals(GardenErrand("w3", "library", 2 to 1), errands(), "the newest of what is there for a house")
        assertEquals("flag" to listOf("flag", "work"), here.flag!!.key to asked)

        // It is so at once, whatever the server says that was asked before it heard of it.
        server.slow = 300
        keeper.look()
        delay(100)
        keeper.carried(listOf("w1", "w2", "w3"))
        assertEquals(listOf(true, true, true), here.news.map { it.carried })
        assertNull(errands())
        until("it is told") { server.told.value.size == 2 }
        repeat(80) { delay(5); assertEquals(listOf(true, true, true), here.news.map { it.carried }) }
        assertEquals(listOf("w2 carried", "w3 carried"), server.told.value, "of the first it knew that")

        server.slow = 0
        keeper.seen("w2")
        assertEquals(listOf("w1", "w3"), here.news.map { it.id })
        until("that as well") { server.told.value.size == 3 }
        keeper.seen("w2")
        keeper.seen("another")
        keeper.look()
        delay(50)
        assertEquals(listOf("w2 carried", "w3 carried", "w2 seen"), server.told.value)
        assertEquals(listOf("w1", "w3"), here.news.map { it.id })

        // And when it says so itself, it is so.
        server.news = listOf("w4" to false)
        keeper.look()
        until("something else") { here.news.map { it.id } == listOf("w4") }
        until("its picture, and no longer that of the others") { here.held.keys == setOf("w4") }
    }

    @Test
    fun `the cover of a book is had as it is drawn, taller than anything else that is small`() = following {
        val cover = keeper.cover(1)!!
        assertEquals(listOf(100, 142, 142), listOf(cover.wide, cover.tall, cover.rows.size))
    }

    @Test
    fun `what was found is taken to its corner after what was made, and stands there until the picture has it`() = following {
        server.news = listOf("w1" to false)
        server.home = listOf("gnome" to true, "lantern" to false, "bench" to false)
        buddy.value = view()
        until("all there is to hold") { here.held.keys == setOf("w1", "lantern", "bench") }
        assertEquals("w1", errands()!!.what, "a work first")
        assertEquals(emptyList(), here.put, "one is in the picture, two are not there yet")
        keeper.carried(listOf("w1"))
        assertEquals(GardenErrand("lantern", null, 3 to 1), errands())

        // It stands there at once, also over what the server says that was asked before it heard of that.
        val land = here.land!!.key
        server.slow = 200
        keeper.look()
        delay(60)
        val easel = CompletableDeferred<Unit>().also { server.easel = it }
        keeper.placed(listOf("lantern", "gnome", "nothing"))
        assertEquals(listOf("lantern" to (3 to 1)) to land, here.put to here.land!!.key)
        assertEquals("bench", errands()!!.what)
        easel.complete(Unit)
        until("it is told, and only that") { server.told.value.toSet() == setOf("w1 carried", "lantern placed") }
        // Nothing of it is missing for a moment: it is held for as long as the picture is without it.
        until("the picture that has it") {
            here.let { (it.land!!.key == land) == (it.put == listOf("lantern" to (3 to 1)) && "lantern" in it.held) && it.land!!.key != land }
        }
        assertEquals(emptyList(), here.put)
        assertEquals(setOf("w1", "bench"), here.held.keys)
        assertEquals("bench", errands()!!.what)
        assertEquals(2, server.told.value.size, "once")
    }

    @Test
    fun `what it has found is put in its place in the dark as well`() = following {
        server.night = true
        server.home = listOf("lantern" to false)
        server.finds = listOf(3 to false)
        buddy.value = view(night = true)
        until("what they look like") { here.held.size == 2 }
        // In winter whoever looks in after work would never see the next one: the server has none while this waits.
        assertEquals("lantern", errands()!!.what)
        keeper.placed(listOf("lantern"))
        assertEquals(1 to 2, errands()!!.to)
    }

    @Test
    fun `what was found looks as it does in the light there is`() = following {
        server.night = true
        server.home = listOf("lantern" to false)
        buddy.value = view(night = true)
        until("what it looks like") { "lantern" in here.held }
        server.night = false
        server.land = "land by day"
        buddy.value = view()
        until("it is day") { errands() != null }
        until("by that light") { server.asked.count { it == "thing" } == 2 }
        keeper.look()
        delay(100)
        assertEquals(2, server.asked.count { it == "thing" })
    }

    @Test
    fun `where a thing is known to nobody any more, the server is told of it once`() = following {
        server.home = listOf("lantern" to false)
        buddy.value = view()
        until("it") { errands() != null }
        server.home = emptyList()
        keeper.placed(listOf("lantern"))
        until("it is told") { server.told.value.isNotEmpty() }
        until("it is gone") { here.garden!!.home.isEmpty() }
        delay(50)
        assertEquals(listOf("lantern placed"), server.told.value)
        assertNull(errands())
    }

    @Test
    fun `what is on its mind is seen in a cloud as well`() = following {
        buddy.value = view()
        until("the garden") { here.garden != null }
        keeper.thought("moon")
        keeper.thought("moon")
        assertEquals(setOf("moon"), here.tales.keys)
        assertEquals(listOf("thought"), server.asked.filter { it == "thought" })
    }

    @Test
    fun `what a server did not hear it is told again, and what it knows nothing of is not`() = following {
        server.news = listOf("w1" to false, "gone" to false)
        server.down = setOf("telling")
        buddy.value = view()
        until("both") { here.news.size == 2 }
        keeper.carried(listOf("w1"))
        delay(50)
        // It is seen before that could be told: there is one thing to say then.
        keeper.seen("w1")
        keeper.seen("gone")
        assertEquals(emptyList(), here.news)
        assertEquals(emptyList(), server.told.value)
        server.down = emptySet()
        keeper.look()
        until("both are told") { server.told.value.size == 2 }
        delay(700)
        assertEquals(setOf("w1 seen", "gone seen"), server.told.value.toSet())
        assertEquals(2, server.told.value.size, "and nothing twice")
        // The one it has never heard of is news to it still. That is what it says, so it is.
        keeper.look()
        until("read again") { here.news.map { it.id } == listOf("gone") }
    }

    @Test
    fun `another family has its own news`() = following {
        server.news = listOf("w1" to false)
        server.down = setOf("telling")
        buddy.value = view()
        until("there") { here.news.isNotEmpty() }
        keeper.seen("w1")
        buddy.value = view(family = "f2")
        until("theirs") { here.news.map { it.id } == listOf("w1") }
        server.down = emptySet()
        keeper.look()
        delay(100)
        assertEquals(emptyList(), server.told.value, "nothing of the first one's is told to the next")
    }

    @Test
    fun `what is round the egg, who comes by and who hands over have a picture for as long as there is a use for it`() = following {
        val ask = listOf("cosy", "guests", "parent")
        server.more = mapOf("cosy" to "c1", "guests" to "g1", "parent" to "p1")
        buddy.value = view()
        until("all three") { listOf(here.cosy, here.guests, here.parent).map { it?.key } == listOf("c1", "g1", "p1") }
        val reads = here.reads
        server.startCounting()
        keeper.look()
        until("another read") { here.reads > reads }
        delay(50)
        assertEquals(emptyList(), server.asked.filter { it in ask }, "they are here")
        // Night falls, and the old one is up in its nest.
        server.more = mapOf("cosy" to "c2", "guests" to "g1")
        keeper.look()
        until("the lamp is lit") { here.cosy?.key == "c2" }
        assertEquals(listOf("cosy"), server.asked.filter { it in ask })
        assertNull(here.parent)
        // One that cannot be had does not keep the rest away, and is asked for again.
        server.more = mapOf("cosy" to "c3", "guests" to "g2")
        server.down = setOf("cosy")
        keeper.look()
        until("the others") { here.guests?.key == "g2" }
        assertEquals("c2", here.cosy?.key, "and it is as it was until then")
        server.down = emptySet()
        until("that as well") { here.cosy?.key == "c3" }
    }

    @Test
    fun `who has climbed to its nest sits there from then on, and the server is told of it once it can hear that`() = following {
        server.handover = 1
        server.down = setOf("telling")
        buddy.value = view()
        until("it hands over") { here.garden?.handover == 1 }
        keeper.climbed(2)
        assertEquals(1, here.garden?.handover, "that one does not")
        keeper.climbed(1)
        assertNull(here.garden?.handover)
        val reads = here.reads
        keeper.look()
        until("the server says it still") { here.reads > reads }
        assertNull(here.garden?.handover, "and that is not so any more")
        server.down = emptySet()
        until("it is told") { server.climbed.value == listOf("1/home") }
        keeper.look()
        delay(300)
        assertEquals(listOf("1/home"), server.climbed.value, "once")
        assertNull(here.garden?.handover)
        // The next one is another matter.
        server.handover = 2
        keeper.look()
        until("the next one") { here.garden?.handover == 2 }
    }

    @Test
    fun `there is a party once all of it can be seen, and whoever has been at it has that told until the server can hear it`() = following {
        server.party = "grown"
        server.old = listOf(2 to "o2", 1 to "o1")
        server.more = mapOf("before" to "small")
        server.down = setOf("telling", "before")
        buddy.value = view()
        until("those who come down") { here.old.size == 2 }
        assertEquals("grown", here.garden?.party?.to)
        assertNull(here.party(), "nobody knows how small it was")
        server.down = setOf("telling")
        until("all of it") { here.party() != null }
        val party = here.party()!!
        assertEquals("grown" to (2 to 2), party.to to party.at)
        // The youngest first, each from its own nest down its own tree to its seat. One whose tree is not known goes down the last one there is.
        assertEquals(listOf(2, 1), party.coming.map { it.generation })
        assertEquals(listOf(3 to 0, 1 to 2, 3 to 2), party.coming[0].run { listOf(nest, tree, seat) })
        assertEquals(listOf(1 to 0, 3 to 2, 0 to 2), party.coming[1].run { listOf(nest, tree, seat) })

        keeper.partied("elder")
        assertEquals("grown", here.garden?.party?.to, "that is another one")
        keeper.partied("grown")
        assertNull(here.garden?.party)
        assertNull(here.party())
        val reads = here.reads
        keeper.look()
        until("the server says it still") { here.reads > reads }
        assertNull(here.garden?.party, "and that is not so any more")
        server.down = emptySet()
        until("it is told") { server.partied.value == listOf("grown/seen") }
        // The server has no use for those pictures after that.
        server.old = emptyList()
        server.more = emptyMap()
        until("they are gone") { keeper.look(); here.old.isEmpty() && here.before == null }
        delay(200)
        assertEquals(listOf("grown/seen"), server.partied.value, "once")
        server.party = "elder"
        server.more = mapOf("before" to "smaller")
        keeper.look()
        until("the next one") { here.party()?.to == "elder" }
        assertEquals("smaller", here.before?.key)
    }

    @Test
    fun `the cake is had once the party for its growing is over, and that is told until the server can hear it`() = following {
        server.cake = 2
        server.old = listOf(2 to "o2", 1 to "o1")
        server.party = "grown"
        server.more = mapOf("before" to "small", "cake" to "c1")
        server.down = setOf("telling")
        buddy.value = view()
        until("all of it") { here.party() != null && here.cake != null }
        assertEquals("grown", here.party()!!.to, "that first")
        keeper.partied("grown")
        val cake = here.party()!!
        assertEquals(listOf(1 to 2, 2 to 1), listOf(cake.at, cake.cake))
        assertEquals(2 to "", cake.years to cake.to)
        assertEquals(listOf(3 to 2, 0 to 2), cake.coming.map { it.seat })

        keeper.hadCake(1)
        assertNotNull(here.party(), "that was another year")
        keeper.hadCake(2)
        assertNull(here.party())
        assertNull(here.garden?.cake)
        val reads = here.reads
        keeper.look()
        until("the server says it still") { here.reads > reads }
        assertNull(here.garden?.cake)
        server.down = emptySet()
        until("it is told") { server.days.value == listOf("cake/had") }
        server.more = emptyMap()
        until("it is gone") { keeper.look(); here.cake == null }
        assertEquals(listOf("cake/had"), server.days.value, "once")
    }

    @Test
    fun `lanterns are lit by night, once they could be seen lit`() = following {
        server.lights = true
        server.more = mapOf("lantern" to "l1")
        server.down = setOf("lantern")
        buddy.value = view()
        until("the garden") { here.garden?.lights == true && here.land != null }
        assertNull(here.lighting(), "by day")
        server.night = true
        server.land = "land by night"
        keeper.look()
        until("the night") { here.land?.night == true }
        delay(60)
        assertNull(here.lighting(), "nobody knows yet what one looks like that is lit")
        server.down = emptySet()
        until("all of it") { here.lighting() != null }
        assertEquals(listOf(1, 3) to 9, here.lighting()!!.let { it.columns to it.row })
        assertFalse(here.lit)
        keeper.lit()
        assertNull(here.lighting())
        assertTrue(here.lit && here.land!!.lanterns.isNotEmpty(), "until there is a picture that has them so")
        until("it is told") { server.days.value == listOf("lanterns/lit") }
        server.land = "land with its lights"
        keeper.look()
        // It may have been asked for before the server had said that it knows.
        until("that picture") { here.land?.lanterns?.isEmpty() == true && !here.lit }
        delay(80)
        assertEquals(1, server.days.value.size)
    }

    @Test
    fun `what it is played with is here with the garden, and goes when there is no use for it`() = following {
        server.more = mapOf("ball" to "b1", "bush" to "b2", "lifted" to "l1")
        buddy.value = view()
        until("all of it") { here.ball != null && here.bush != null && here.lifted != null }
        assertEquals(listOf("b1", "b2", "l1"), listOf(here.ball!!.key, here.bush!!.key, here.lifted!!.key))
        assertEquals(listOf(90_000L, 2_490_000L), here.garden!!.fireworks)
        assertTrue(keeper.age() in 0..60_000)
        assertEquals(GardenGame.Kind.entries.filter { !it.away }, GardenGame.Kind.entries.filter(here::offers), "the others are for its trips")
        server.more = mapOf("ball" to "b3", "bush" to "b4")
        keeper.look()
        until("asleep it cannot be lifted") { here.lifted == null && here.ball?.key == "b3" && here.bush?.key == "b4" }
    }

    @Test
    fun `they come down when it is time for that, by day and in the dark`() = following {
        server.party = "grown"
        server.partyNow = false
        server.more = mapOf("before" to "small")
        buddy.value = view()
        until("it is as small as it was") { here.before != null && here.garden?.party != null }
        assertNull(here.party())
        server.partyNow = true
        server.night = true
        server.land = "land by night"
        keeper.look()
        until("it is dark") { here.land?.night == true && here.garden?.party?.now == true }
        assertNotNull(here.party())
        server.partyNow = false
        keeper.look()
        until("they all sleep") { here.garden?.party?.now == false }
        assertNull(here.party())
    }

    @Test
    fun `it is on its way home with something nobody has seen yet, once all it has with it can be seen`() = following {
        server.news = listOf("w1" to false)
        buddy.value = view()
        until("something new") { here.errand() != null }
        assertEquals(false to false, here.comes to here.brings, "that is not from a journey")
        server.news = listOf("w1" to false, "w9" to false)
        server.trips = setOf("w9")
        server.more = mapOf("bundle" to "b1")
        server.down = setOf("bundle")
        keeper.look()
        until("the card") { "w9" in here.held }
        assertEquals(true to false, here.comes to here.brings)
        server.down = emptySet()
        until("all of it") { here.brings }
        assertEquals("b1", here.bundle?.key)
        keeper.carried(listOf("w9"))
        assertEquals(false to false, here.comes to here.brings)
        server.more = emptyMap()
        until("it has put that down") { keeper.look(); here.bundle == null }
    }

    private val packed = """{"seq":4,"to":"sea","shelter":"hut","phase":"packed","why":"I want to hear the waves.","day":0,"now":true}"""

    @Test
    fun `it leaves once its bundle can be seen, and is out from then on`() = following {
        server.outing = packed.replace("\"now\":true", "\"now\":false")
        buddy.value = view()
        until("it is read") { here.garden?.outing != null }
        assertNull(here.going(), "it is no time for that")
        server.outing = packed
        keeper.look()
        until("it could go") { here.garden!!.outing!!.now }
        assertNull(here.going(), "nobody has seen what it takes")
        server.more = mapOf("bundle" to "bundle")
        keeper.look()
        until("all of it is here") { here.bundle != null }
        assertEquals(GardenGoing(4, 3), here.going(), "to its door there")
        assertFalse(here.homes || here.comes)

        // It is so at once, whatever the server says that was asked before it heard of it, and while that does not answer.
        server.down = setOf("telling")
        keeper.left(3)
        assertEquals(GardenOuting.PACKED, here.garden!!.outing!!.phase, "that was another one")
        keeper.left(4)
        keeper.look()
        repeat(40) { delay(5); assertTrue(here.garden!!.outing!!.let { it.phase == GardenOuting.THERE && !it.now } && here.going() == null) }
        assertEquals(emptyList(), server.trail.value)
        server.down = emptySet()
        keeper.look()
        until("it is told where it is now") { here.garden!!.outing!!.at == listOf(3, 2) }
        assertEquals(listOf("outing/4/left"), server.trail.value, "once")
        until("what it has with it there") { here.things.mapValues { it.value.key } == mapOf("fire" to "fire", "stick" to "stick") }
        assertNull(here.going())
        // What it does not have with it any more needs no picture.
        server.outing = server.there.replace(Regex(",\"things\":.*]"), ",\"things\":[]")
        keeper.look()
        until("nothing is there") { here.things.isEmpty() }
    }

    @Test
    fun `there is something to play with it out there once all that this takes can be seen`() = following {
        val games = """"games":[{"id":"kite","at":[3,2],"roam":[0,3],"sheets":{"kite":"k1"}},{"id":"roast","at":[3,2],"things":[{"id":"log","at":[2,2],"sheet":"l1"}],"sheets":{"mallow":"m1"}},
            {"id":"stones","at":[3,2],"right":true,"hops":[],"sheets":{"pebble":"p1"}},{"id":"chess","at":[3,2],"sheets":{"board":"b1"}}],"things":"""
        val away = GardenGame.Kind.entries.filter { it.away }
        fun ready() = away.filter { here.ready(it) != null }
        server.outing = server.there.replace("\"things\":", games)
        server.down = setOf("outside")
        buddy.value = view()
        until("it is out there") { here.garden?.outing?.isOut == true }
        // Of a game that this app does not know, or that has not all it goes by, nothing is said.
        assertEquals(listOf(GardenGame.Kind.KITE, GardenGame.Kind.ROAST), GardenGame.Kind.entries.filter { here.offers(it) })
        assertEquals(emptyList(), ready())
        server.down = emptySet()
        until("all of it") { ready() == listOf(GardenGame.Kind.KITE, GardenGame.Kind.ROAST) }
        until("and what it has with it") { here.things.size == 5 }
        assertEquals(setOf("kite", "log", "mallow", "fire", "stick"), here.things.keys)
        assertEquals(listOf(0, 3) to listOf(2, 2), here.toy(GardenGame.Kind.KITE)!!.roam to here.toy(GardenGame.Kind.ROAST)!!.things.single().at)
        // There is none in its hut, nor while it is on its way out there.
        for ((was, now) in listOf("\"does\":\"fire\"" to "\"does\":\"inside\",\"inside\":true", "\"now\":false" to "\"now\":true")) {
            server.outing = server.there.replace("\"things\":", games).replace(was, now)
            keeper.look()
            until(now) { here.garden!!.outing!!.let { it.inside || it.now } }
            assertEquals(emptyList(), GardenGame.Kind.entries.filter { here.offers(it) }, now)
        }
    }

    @Test
    fun `what they have seen is told when they have gone as well, and to a server that is away once they are back`(): Unit = runBlocking {
        withContext(Dispatchers.Default) {
            val quick = GardenKeeper(server.client, buddy, pollMs = 40)
            server.more = mapOf("bundle" to "bundle")
            server.outing = packed
            buddy.value = view()
            val there = MutableStateFlow(true)
            val life = launch { quick.followWhile(there) }
            until("it could go") { quick.state.value.going() != null }
            // They go to something else as it walks off, and that is when it has left.
            there.value = false
            delay(30)
            quick.left(4)
            until("the server has heard of it") { server.trail.value == listOf("outing/4/left") }
            assertEquals(1, server.heard.value.size)

            // A server that does not answer is not asked for hours while nobody is there.
            server.story = """{"seq":4,"to":"sea","text":"A crab looked at me.","clouds":["ship"],"old":[],"now":true}"""
            there.value = true
            until("its story") { quick.state.value.garden?.story != null }
            server.down = setOf("telling")
            there.value = false
            delay(30)
            quick.heard(4)
            until("a few tries") { server.heard.value.size == 1 + GardenKeeper.TRIES }
            delay(300)
            assertEquals(1 + GardenKeeper.TRIES, server.heard.value.size)
            server.down = emptySet()
            delay(150)
            assertEquals(1, server.trail.value.size)
            there.value = true
            until("that as well") { server.trail.value == listOf("outing/4/left", "stories/4/heard") }
            life.cancelAndJoin()
        }
    }

    @Test
    fun `it comes home with something that goes to its place, and with a story`() = following {
        server.more = mapOf("bundle" to "bundle")
        server.outing = packed.replace("packed", "back")
        buddy.value = view()
        until("it comes") { here.brings }
        assertTrue(here.homes && here.comes && here.going() == null)
        keeper.home()
        assertTrue(!here.homes && here.garden!!.outing == null)
        until("it is told") { server.trail.value == listOf("outing/4/home") }

        server.more = emptyMap()
        server.finds = listOf(4 to false)
        server.old = listOf(1 to "o1")
        server.story = """{"seq":4,"to":"sea","text":"A crab looked at me.","clouds":["ship","sun"],"old":[1],"now":true}"""
        server.land = "land after that"
        keeper.look()
        until("what it found is held") { here.errand() != null }
        assertEquals(GardenErrand("find 4", null, 1 to 2), here.errand())
        assertEquals(listOf("find 4"), here.lies)
        until("whoever listens can be seen") { here.old.keys == setOf(1) }
        assertEquals(listOf("ship", "sun") to listOf(1), here.party()!!.run { story!!.clouds to coming.map { it.generation } })
        val easel = CompletableDeferred<Unit>().also { server.easel = it }
        keeper.placed(listOf("find 4"))
        repeat(2) {
            assertEquals(null to listOf("find 4" to (1 to 2)), here.errand() to here.put, "it stands there at once, and until the picture has it")
            delay(60)
        }
        easel.complete(Unit)
        until("the picture that has it") { here.land!!.key == "land with all it found" }
        assertTrue(here.put.isEmpty() && here.garden!!.finds.single().placed)

        keeper.heard(4)
        assertNull(here.garden!!.story ?: here.party())
        until("both are told") { server.trail.value.toSet() == setOf("outing/4/home", "finds/4/placed", "stories/4/heard") }
        assertEquals(3, server.trail.value.size, "once")
    }

    @Test
    fun `it tells its story when it is time for that, and after the cake`() = following {
        server.story = """{"seq":4,"to":"sea","text":"A crab looked at me.","clouds":["ship"],"old":[],"now":false}"""
        server.night = true
        buddy.value = view(night = true)
        until("it is read") { here.garden?.story != null && here.land != null }
        assertNull(here.party())
        server.story = server.story.replace("\"now\":false", "\"now\":true")
        server.night = false
        server.land = "by day"
        server.cake = 1
        server.more = mapOf("cake" to "cake")
        buddy.value = view()
        until("there is a cake") { here.party()?.cake != null }
        keeper.hadCake(1)
        assertEquals(4, here.party()!!.story!!.seq)
        server.story = server.story.replace("\"now\":true", "\"now\":false")
        keeper.look()
        until("something else is on") { here.garden!!.story?.now == false }
        assertNull(here.party())
    }

    @Test
    fun `what moves out there is here with the garden, and looks as it does in the light there is`() = following {
        server.moving = listOf("sails" to "sails by day", "gull" to "gull")
        buddy.value = view()
        until("both") { here.moving.mapValues { it.value.key } == server.moving.toMap() }
        server.moving = listOf("sails" to "sails by night")
        keeper.look()
        until("the mill by night") { here.moving.mapValues { it.value.key } == mapOf("sails" to "sails by night") }
        assertEquals(3, server.asked.count { it == "moving" }, "each once")
    }

    @Test
    fun `its clothes are here with the garden, those it has now and in the light there is`() = following {
        server.line = listOf("bow" to "bow by day", "hat" to "hat by day")
        buddy.value = view()
        until("both") { here.hanging.mapValues { it.value.key } == server.line.toMap() }
        assertEquals(listOf(1, 2) to listOf("bow", "hat"), here.garden!!.clothes!!.let { it.at to it.pieces.map { piece -> piece.id } })
        // Its child has its own, and it has become night.
        server.line = listOf("bow" to "bow by night")
        keeper.look()
        until("the bow by night") { here.hanging.mapValues { it.value.key } == mapOf("bow" to "bow by night") }
        assertEquals(3, server.asked.count { it == "hanging" }, "each once")
        server.line = emptyList()
        keeper.look()
        until("no line") { here.garden!!.clothes == null && here.hanging.isEmpty() }
    }

    @Test
    fun `nothing that somebody waits for comes after what moves by itself`() = following {
        server.moving = listOf("sails" to "sails", "gull" to "gull")
        server.news = listOf("w9" to false)
        server.finds = listOf(1 to false)
        buddy.value = view()
        until("all of it") { here.moving.size == 2 && "w9" in here.held && "find 1" in here.held }
        assertTrue(server.asked.run { indexOf("moving") > maxOf(lastIndexOf("flag"), lastIndexOf("work"), lastIndexOf("find")) }, "${server.asked}")
    }

    @Test
    fun `it in its bed out there, and what burns, are here with the garden`() = following {
        server.more = mapOf("bed" to "asleep", "fire" to "hearth")
        server.outing = server.there.replace("\"does\":\"fire\"", "\"does\":\"sleep\",\"inside\":true")
        buddy.value = view()
        until("both") { here.bed?.key == "asleep" && here.fire?.key == "hearth" }
        assertTrue(here.garden!!.outing!!.inside)
        server.more = mapOf("fire" to "hearth")
        keeper.look()
        until("it is up") { here.bed == null }
        assertEquals("hearth", here.fire?.key)
    }

    @Test
    fun `what one server has not heard is not told to the next`() = following {
        // It cannot be told anything, which may be why somebody goes over to another. That one has a first elder as well.
        server.handover = 1
        server.home = listOf("lantern" to false)
        server.news = listOf("w1" to false)
        server.down = setOf("telling")
        buddy.value = view()
        until("it is there") { here.garden?.handover == 1 }
        keeper.climbed(1)
        keeper.placed(listOf("lantern"))
        keeper.carried(listOf("w1"))
        until("it tries") { server.heard.value.toSet().size == 2 }
        keeper.leave()
        server.token = "two"
        server.down = emptySet()
        // Until the next one has said who lives there the garden is this one's still, with somebody in it.
        keeper.seen("w1")
        keeper.look()
        delay(1_000)
        assertEquals(emptyList(), server.heard.value.filter { it.startsWith("two") })
        buddy.value = BuddyState()
        until("nothing of it is left") { here.garden == null }
        buddy.value = view(family = "f2")
        until("theirs") { here.garden?.handover == 1 }
        keeper.look()
        delay(100)
        assertEquals(emptyList(), server.heard.value.filter { it.startsWith("two") })
        keeper.climbed(1)
        until("what is seen there is told there") { server.heard.value.last() == "two: elders/1/home" }
    }

    @Test
    fun `nor when nobody was in the garden as they went over`() = runBlocking {
        server.handover = 1
        server.down = setOf("telling")
        buddy.value = view()
        following {
            until("it is there") { here.garden?.handover == 1 }
            keeper.climbed(1)
            until("it tries") { server.heard.value.isNotEmpty() }
        }
        keeper.leave()
        server.token = "two"
        server.down = emptySet()
        buddy.value = view(family = "f2")
        following {
            until("theirs") { here.garden?.handover == 1 }
            delay(100)
        }
        assertEquals(emptyList(), server.heard.value.filter { it.startsWith("two") })
    }

    @Test
    fun `a work in a cloud is had once, the last twelve are kept, and one that is not there is left out`() = following {
        buddy.value = view()
        until("it is there") { here.elders.isNotEmpty() }
        server.startCounting()
        keeper.tale("w1")
        keeper.tale("w1")
        keeper.tale("gone")
        assertEquals(setOf("w1"), here.tales.keys)
        assertEquals(2, server.asked.count { it == "tale" })
        for (n in 2..14) keeper.tale("w$n")
        assertEquals((3..14).map { "w$it" }.toSet(), here.tales.keys)
    }

    @Test
    fun `it is read once the buddy is known, and again when something happens to that`() = following {
        delay(50)
        assertEquals(emptyList(), server.asked, "nobody knows yet whether there is a buddy")
        buddy.value = view()
        until("it is there") { here.elders.isNotEmpty() }
        assertEquals(listOf("garden", "garden", "elder 1"), server.asked)
        assertEquals(listOf("silo", "well", "house"), here.land!!.places.map { it.of })
        assertEquals("Wauvimi" to 14, here.garden!!.family.single().let { it.name to it.works })
        assertEquals("e1", here.elders[1]!!.key)

        // Nothing of the garden's.
        server.startCounting()
        buddy.update { it.copy(view = it.view!!.copy(speaking = true), acts = 4) }
        buddy.value = view(treat = BuddyTreat(seq = 1, state = "cooking"))
        until("the treat is news once") { server.asked.size == 1 }
        delay(50)
        assertEquals(listOf("garden"), server.asked, "and no picture of it has changed")

        // It has made something: the house comes.
        server.startCounting()
        server.land = "land-2"
        buddy.value = view(treat = BuddyTreat(seq = 1, state = "done"))
        until("another picture") { here.land!!.key == "land-2" }
        assertEquals(listOf("garden", "garden"), server.asked)

        // Night, and the next one has hatched.
        server.startCounting()
        server.land = "land-3"
        server.elders = listOf(1 to "e1-night", 2 to "e2-night")
        buddy.value = view(generation = 3, night = true, treat = BuddyTreat(seq = 1, state = "done"))
        until("both are in the tree") { here.elders.mapValues { it.value.key } == mapOf(1 to "e1-night", 2 to "e2-night") }
        assertEquals(listOf("garden", "garden", "elder 1", "elder 2"), server.asked)
    }

    @Test
    fun `another server's garden is another garden`() = following {
        buddy.value = view()
        until("the first") { here.elders.isNotEmpty() }
        // The app has moved, and nobody knows yet who lives there.
        buddy.value = BuddyState()
        until("nothing of it is left") { here == GardenState(reads = 1) }
        server.down = setOf("garden")
        buddy.value = view(family = "f2")
        until("it was asked for") { here == GardenState(reads = 1, away = true) }
    }

    @Test
    fun `an older server has a buddy and no garden, until it has one`() = following {
        server.hasGarden = false
        buddy.value = view()
        until("it says so") { here.missing }
        assertFalse(here.away)
        server.hasGarden = true
        delay(50)
        assertEquals(listOf("garden"), server.asked, "that is not asked every few seconds")
        keeper.look()
        until("somebody has asked") { here.elders.isNotEmpty() }
        assertFalse(here.missing)
    }

    @Test
    fun `whoever asks for it does not wait until the next try`() = following {
        server.down = setOf("garden")
        buddy.value = view()
        until("no answer") { here.away }
        server.down = emptySet()
        keeper.look()
        until("at once") { !here.away && here.land != null }
    }

    @Test
    fun `what somebody waits for in it does not wait until the next try either`() = following {
        buddy.value = view()
        until("it is there") { here.elders.isNotEmpty() }
        assertEquals(1, here.reads)
        server.down = setOf("room", "garden/works/w1")
        val part = launch { keeper.part("library", 0, "p0") }
        val work = launch { keeper.work("w1") }
        until("both could not be had, twice") { server.asked.count { it == "room 0" } == 2 && server.asked.count { it == "garden/works/w1" } == 2 }
        server.down = emptySet()
        val asked = System.nanoTime()
        keeper.look()
        until("both are here") { part.isCompleted && work.isCompleted }
        val ms = (System.nanoTime() - asked) / 1_000_000
        assertTrue(ms < 2_000, "the next try would have been 6 s later: $ms ms")

        // Nobody asks, and the garden can be read again by itself: that is a word on the rest of it.
        server.down = setOf("garden", "room")
        keeper.look()
        until("no answer") { here.away }
        server.startCounting()
        val other = launch { keeper.part("library", 1, "p1") }
        until("nor from there") { server.asked.count { it == "room 1" } == 2 }
        server.down = emptySet()
        until("the garden is read again") { !here.away }
        withTimeout(1_500) { other.join() }
    }

    /** A phone that leaves the house: the address it went by there does not refuse, it says nothing. */
    @Test
    fun `by another address all that is on its way is asked for again at once`() = following {
        suspend fun left(what: String, begin: suspend CoroutineScope.() -> suspend () -> Unit) {
            server.silent = setOf(what)
            server.startCounting()
            val there = begin()
            until("$what to be asked for") { server.asked.any { it.startsWith(what) } }
            delay(30)
            server.silent = emptySet()
            keeper.rerouted()
            withTimeout(3_000) { there() }
            assertFalse(here.away, "$what: that address says nothing of the server")
        }
        left("garden") { buddy.value = view(); { until("the garden") { here.land != null } } }
        left("elder") { server.elders = listOf(1 to "e2"); keeper.look(); { until("the elder") { here.elders[1]?.key == "e2" } } }
        left("room") { val part = async { keeper.part("library", 0, "p0") }; { part.await(); assertNotNull(here.parts["p0"]) } }
        left("garden/works/w1") { val work = async { keeper.work("w1") }; { assertEquals("Puddles", work.await()?.work?.title) } }
        left("telling") { server.news = listOf("w5" to true); keeper.look(); until("news") { here.news.isNotEmpty() }; keeper.seen("w5"); { until("it is told") { "w5 seen" in server.told.value } } }
    }

    @Test
    fun `however often somebody asks, what cannot be had is not asked for all the time`() = following {
        buddy.value = view()
        until("it is there") { here.elders.isNotEmpty() }
        server.startCounting()
        server.down = setOf("room")
        val part = launch { keeper.part("library", 0, "p0") }
        repeat(100) { keeper.look(); delay(10) }
        val tries = server.asked.count { it == "room 0" }
        assertTrue(tries in 2..5, "$tries in a second")
        part.cancelAndJoin()
    }

    @Test
    fun `what cannot be had now stays as it was, and is asked for again`() = following {
        buddy.value = view()
        until("it is there") { here.elders.isNotEmpty() }
        val before = here
        server.down = setOf("garden")
        buddy.value = view(night = true)
        until("no answer") { here.away }
        assertEquals(before.copy(away = true), here)
        server.down = setOf("elder")
        server.elders = listOf(1 to "e9")
        until("the rest is there soon after") { !here.away }
        assertEquals("e1", here.elders[1]!!.key, "the last picture of it")
        server.down = emptySet()
        until("and that in the end") { here.elders[1]!!.key == "e9" }
    }

    @Test
    fun `a part of a room is fetched when it is looked at, and once`() = following {
        buddy.value = view()
        until("it is there") { here.elders.isNotEmpty() }
        server.startCounting()
        keeper.part("library", 1, "p1")
        assertEquals("Puddles", here.parts["p1"]!!.places.single().title)
        keeper.part("library", 1, "p1")
        assertEquals(listOf("room 1"), server.asked)
        // More than are kept: the first ones go.
        server.parts = List(40) { "p$it" }
        for (n in 0 until 30) keeper.part("library", n, "p$n")
        assertEquals(GardenKeeper.PARTS_KEEP, here.parts.size)
        assertNull(here.parts["p0"])
        assertNotNull(here.parts["p29"])
    }

    @Test
    fun `a part in which something new hangs by now brings the room's new keys with it`() = following {
        buddy.value = view()
        until("it is there") { here.elders.isNotEmpty() }
        server.parts = listOf("p0", "p1-new")
        val asking = launch { keeper.part("library", 1, "p1") }
        until("the room has been read again") { here.garden!!.rooms.getValue("library").parts[1] == "p1-new" }
        assertNotNull(here.parts["p1-new"])
        // Whoever shows the room asks for that one from now on.
        asking.cancelAndJoin()
        assertFalse("p1" in here.parts)
    }

    @Test
    fun `a work comes whole, with those beside it, as soon as it can`() = GardenKeeper(server.client, buddy, pollMs = 40).let { quick ->
        following(quick) {
            val w = quick.work("w1")!!
            assertEquals(listOf("Puddles", "One.", null, "w3"), listOf(w.work.title, w.work.body, w.before, w.after))
            assertNull(quick.work("w2"), "there is none, and that is an answer")
            server.down = setOf("garden/works/w1")
            server.startCounting()
            val later = async { quick.work("w1") }
            until("three tries") { server.asked.count { it == "garden/works/w1" } == 3 }
            server.down = emptySet()
            assertEquals("Puddles", later.await()!!.work.title)
        }
    }

    @Test
    fun `while nobody is in it, nothing of it is asked for`(): Unit = runBlocking {
        withContext(Dispatchers.Default) {
            buddy.value = view()
            val there = MutableStateFlow(false)
            val life = launch { keeper.followWhile(there) }
            val part = launch { keeper.part("library", 0, "p0") }
            val work = launch { keeper.work("w1") }
            delay(80)
            assertEquals(emptyList(), server.asked)
            there.value = true
            until("both are here") { part.isCompleted && work.isCompleted }
            // Left again: a card or a room may still be there behind another page.
            there.value = false
            delay(30)
            server.startCounting()
            val later = launch { keeper.part("library", 1, "p1") }
            delay(80)
            assertEquals(emptyList(), server.asked)
            later.cancelAndJoin()
            life.cancelAndJoin()
        }
    }

    private fun bubbles(key: String, vararg of: String) =
        """{"key":"$key","pictures":{${of.joinToString { """"$it":{"wide":2,"tall":1,"palette":{"a":"#010203"},"rows":["a."]}""" }},"broken":{"wide":0,"tall":1,"rows":[]}}}"""

    @Test
    fun `the small pictures for the bubbles come once, and stay the same for as long as they are`() = GardenKeeper(server.client, buddy, pollMs = 40).let { quick ->
        following(quick) {
            server.bubbles = bubbles("one", "ball", "kite")
            server.down = setOf("bubbles")
            val asked = async { quick.fetchBubbles() }
            until("it goes on asking a server that has trouble") { server.asked.count { it == "bubbles" } >= 2 }
            server.down = emptySet()
            asked.await()
            val had = quick.bubbles.value
            assertEquals(setOf("ball", "kite"), had?.pictures?.keys, "and what cannot be painted is left out")
            val times = server.asked.count { it == "bubbles" }
            repeat(3) { quick.fetchBubbles() }
            assertEquals(times, server.asked.count { it == "bubbles" }, "whatever is here is not asked for again")
            assertTrue(had === quick.bubbles.value, "they are not painted anew")
            // It has been away, as for something new in it: then its key says whether it has other ones.
            buddy.value = view()
            suspend fun comesBack() {
                server.down = setOf("garden")
                until("it to be away") { quick.state.value.away }
                server.down = emptySet()
                until("it to be back") { !quick.state.value.away }
                quick.fetchBubbles()
            }
            comesBack()
            assertEquals(times + 1, server.asked.count { it == "bubbles" })
            assertTrue(had === quick.bubbles.value, "the same ones are not painted anew")
            server.bubbles = bubbles("two", "ball")
            comesBack()
            assertEquals("two", quick.bubbles.value?.key)
        }
    }

    @Test
    fun `an older server has none of those pictures, is asked once, and those that are here stay`() = following {
        keeper.fetchBubbles()
        assertNull(keeper.bubbles.value)
        assertEquals(1, server.asked.count { it == "bubbles" })
        server.bubbles = bubbles("one", "ball")
        keeper.fetchBubbles()
        server.bubbles = null
        keeper.fetchBubbles()
        assertEquals("one", keeper.bubbles.value?.key)
    }

    @Test
    fun `nothing of the garden asks for the pictures of the bubbles by itself`() {
        buddy.value = view()
        runBlocking { keeper.refresh() }
        assertEquals(0, server.asked.count { it == "bubbles" })
    }

    @Test
    fun `whoever is not in its garden can ask which houses there are`() = runBlocking {
        buddy.value = view()
        val before = keeper.state.value
        fun asked() = server.asked.count { it == "garden" }
        assertNull(keeper.houses.value, "nobody has asked")
        keeper.fetchHouses("f1")
        assertEquals("f1" to setOf("library"), keeper.houses.value?.let { it.family to it.all })
        assertEquals(before, keeper.state.value, "and nothing of it is shown for that")
        // They are kept, and not asked for each time. Has it hung something in one that is not among them, they are looked up again.
        val times = asked()
        repeat(3) { keeper.fetchHouses("f1", "library") }
        assertEquals(times, asked())
        keeper.fetchHouses("f1", "music-hall")
        assertEquals(times + 1, asked())
        // Of another family nothing is known, and a server without a garden has none to tell of.
        server.hasGarden = false
        keeper.fetchHouses("f2")
        assertEquals("f1", keeper.houses.value?.family)
    }
}
