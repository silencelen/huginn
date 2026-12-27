package com.silencelen.huginn

import com.silencelen.huginn.data.BuddyCredit
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyPlace
import com.silencelen.huginn.data.BuddyPlaces
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.settings.SettingScope
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.SettingsProbe
import com.silencelen.huginn.settings.SettingsSearch
import com.silencelen.huginn.settings.Surface
import com.silencelen.huginn.ui.BuddyTownSearch
import com.silencelen.huginn.ui.BuddyTownWords
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The town the buddy's garden is in: what a client knows of it, how it is set, and the search for one. */
class BuddyTownTest {
    private val oslo = BuddyPlace("Oslo", area = "Oslo", country = "Norway", north = 59.91, east = 10.75, tz = "Europe/Oslo")
    private val portland = BuddyPlace("Portland", area = "Maine", country = "United States", north = 43.66, east = -70.26, tz = "America/New_York")
    private val credit = listOf(BuddyCredit("Location data based on GeoNames", "https://www.geonames.org/"), BuddyCredit("Open-Meteo.com", "https://open-meteo.com/"))

    // ------------------------------------------------------------ the words

    @Test
    fun `a town is told with what tells it from the others of its name`() {
        fun where(name: String, area: String?, country: String?) = BuddyTownWords.where(BuddyPlace(name, area, country))
        assertEquals("Oslo, Norway", BuddyTownWords.where(oslo))
        assertEquals("Portland, Maine", BuddyTownWords.where(portland))
        assertEquals("London, Ontario", where("London", "Ontario", "Canada"))
        assertEquals("Newcastle, New South Wales", where("Newcastle", "New South Wales", "Australia"))
        assertEquals("Berlin, Germany", where("Berlin", "State of Berlin", "Germany"))
        assertEquals("New York, United States", where("New York", "New York", "United States"), "its own name says nothing more")
        assertEquals("Longyearbyen, Svalbard", where("Longyearbyen", "Svalbard", null))
        assertEquals("Reno, United States", where("Reno", null, "United States"))
        assertEquals("Singapore", where("Singapore", null, "Singapore"))
        assertEquals("Monaco", where("Monaco", null, null))
    }

    @Test
    fun `in the list it has its area and its country beside it`() {
        fun beside(name: String, area: String?, country: String?) = BuddyTownWords.beside(BuddyPlace(name, area, country))
        assertEquals("Maine, United States", BuddyTownWords.beside(portland))
        assertEquals("Norway", BuddyTownWords.beside(oslo), "not its own name once more")
        assertEquals("Elsewhere", beside("Clear", null, "Elsewhere"))
        assertEquals("Svalbard", beside("Longyearbyen", "Svalbard", null))
        assertEquals("Luxembourg", beside("Echternach", "Luxembourg", "Luxembourg"), "nor another one twice")
        assertEquals("", beside("Monaco", null, "Monaco"))
        assertEquals("", beside("Atlantis", null, null))
    }

    @Test
    fun `how many there are`() {
        assertEquals("1 town", BuddyTownWords.many(1))
        assertEquals("10 towns", BuddyTownWords.many(10))
        assertEquals(BuddyTownWords.NONE, BuddyTownWords.many(0))
    }

    // ------------------------------------------------------------ the server's side of it

    /** A server that has towns, or an older one, with a buddy or an egg. Its answers are the shapes `/v1/buddy` sends. */
    private class Server {
        private val log = MutableStateFlow(emptyList<String>())
        val asked: List<String> get() = log.value
        /** Each name it was asked for, as it came out of the address again. */
        val names = MutableStateFlow(emptyList<String?>())
        val told = MutableStateFlow(emptyList<JsonObject>())
        var hatched = true
        var absent = false
        /** What it says of the zone its garden goes by, as JSON. Null: nothing, as an older one. */
        var zone: String? = "\"Etc/GMT-1\""
        var place = "null"
        var refuses: Pair<HttpStatusCode, String>? = null
        var down = false
        /** Holds the next answer about towns. */
        var gate: CompletableDeferred<Unit>? = null

        fun view() = """{"family":"f1","hatched":$hatched,"canHatch":${!hatched},"buddy":${if (hatched) """{"name":"Skaii","generation":1,"stage":"grown"}""" else "null"},"sheets":{},
            "settings":{"route":"plan","tz":null,"place":$place${zone?.let { ",\"zone\":$it" }.orEmpty()},"hemisphere":"north"},
            "town":${if (place == "null") "null" else """{"weather":null,"credit":[{"text":"Weather data by Open-Meteo.com","url":"https://open-meteo.com/"},{"text":"CC BY 4.0","url":"https://creativecommons.org/licenses/by/4.0/"}]}"""}}"""

        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" },
            transport = mockTransport("test-token") { r ->
                val p = r.url.encodedPath
                log.update { it + "${r.method.value} $p${r.url.encodedQuery.let { q -> if (q.isEmpty()) "" else "?$q" }}" }
                val body = (r.body as? TextContent)?.let { Json.parseToJsonElement(it.text).jsonObject }
                if (body != null) told.update { it + body }
                val no = refuses
                when {
                    down -> respond("", HttpStatusCode.InternalServerError)
                    absent -> respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
                    p == "/v1/buddy/places" -> {
                        names.update { it + r.url.parameters["name"] }
                        gate?.let { g -> gate = null; g.await() }
                        if (no != null) respond("""{"error":"${no.second}"}""", no.first)
                        else respond("""{"places":[{"name":"Portland","area":"Maine","country":"United States","north":43.66,"east":-70.26,"tz":"America/New_York"},{"name":"Clear","area":null,"country":null,"north":0,"east":0,"tz":"Etc/UTC"}],
                            "credit":[{"text":"Location data based on GeoNames","url":"https://www.geonames.org/"},{"text":"Open-Meteo.com","url":"https://open-meteo.com/"}]}""")
                    }
                    p == "/v1/buddy/settings" && no != null -> respond("""{"error":"${no.second}"}""", no.first)
                    p == "/v1/buddy/settings" && body != null && "place" in body -> { place = body["place"].toString(); respond(view()) }
                    else -> respond(view())
                }
            },
        )
        var clock = 0L
        fun keeper() = BuddyKeeper(client, "desktop", pollMs = 15_000) { clock }
        /** What was said to it of a town. */
        fun places() = told.value.filter { "place" in it }.map { it["place"] }
    }

    private val server = Server()

    @Test
    fun `a town can be set once somebody has hatched, on a server that has towns`() = runTest {
        suspend fun takes(of: Server.() -> Unit): Boolean? = Server().apply(of).keeper().let { it.refresh(); it.state.value.takesTown }
        assertNull(BuddyState().takesTown, "nobody has said yet")
        assertNull(BuddyState(available = true).takesTown, "there is one, and nobody here has looked at it yet")
        assertEquals(true, takes { })
        assertEquals(true, takes { zone = "null" }, "its zone is nowhere, and it says so")
        assertEquals(false, takes { zone = null }, "an older one")
        assertEquals(false, takes { hatched = false })
        assertEquals(false, takes { absent = true })
    }

    @Test
    fun `the town and whose data that is come with the buddy`() = runTest {
        val k = server.keeper()
        k.refresh()
        assertNull(k.state.value.view?.settings?.place)
        assertNull(k.state.value.view?.town)
        server.place = """{"name":"Oslo","area":null,"country":"Norway","north":59.91,"east":10.75,"tz":"Europe/Oslo"}"""
        k.refresh()
        assertEquals(oslo.copy(area = null), k.state.value.view?.settings?.place)
        assertEquals(listOf("Weather data by Open-Meteo.com", "CC BY 4.0"), k.state.value.view?.town?.credit?.map { it.text })
    }

    @Test
    fun `a name is asked for as it was typed, whatever is in it`() = runTest {
        val (answer, why) = server.keeper().towns("São Tomé & Co. + 50% #1=2?")
        assertNull(why)
        assertEquals(listOf<String?>("São Tomé & Co. + 50% #1=2?"), server.names.value)
        assertEquals(listOf(portland, BuddyPlace("Clear", tz = "Etc/UTC")), answer?.places)
        assertEquals(credit, answer?.credit)
    }

    @Test
    fun `why there are no towns is told in the server's words`() = runTest {
        val k = server.keeper()
        server.refuses = HttpStatusCode.TooManyRequests to "too many names in one minute: try again in a while"
        assertEquals(null to "too many names in one minute: try again in a while", k.towns("Oslo"))
        server.refuses = HttpStatusCode.BadGateway to "nobody can say just now which towns there are: try again in a while"
        assertEquals(null to "nobody can say just now which towns there are: try again in a while", k.towns("Oslo"))
    }

    @Test
    fun `the buddy does not wait for the towns, nor they for it`() = runTest {
        val gate = CompletableDeferred<Unit>().also { server.gate = it }
        val k = server.keeper()
        val towns = async(Dispatchers.Default) { k.towns("Oslo") }
        until { server.names.value.isNotEmpty() }
        withContext(Dispatchers.Default) { withTimeout(5_000) { k.refresh() } }
        assertNotNull(k.state.value.view, "it is read while they are looked for")
        gate.complete(Unit)
        assertEquals(2, towns.await().first?.places?.size)
    }

    @Test
    fun `by another address the towns are asked for again, and of a server that is left there is nothing to say`() = runTest {
        val k = server.keeper()
        server.gate = CompletableDeferred()
        val rerouted = async(Dispatchers.Default) { k.towns("Oslo") }
        until { server.names.value.size == 1 }
        k.rerouted()
        assertEquals(2, rerouted.await().first?.places?.size)
        assertEquals(listOf<String?>("Oslo", "Oslo"), server.names.value)

        server.gate = CompletableDeferred()
        val left = async(Dispatchers.Default) { k.towns("Oslo") }
        until { server.names.value.size == 3 }
        k.leave()
        assertEquals(null to null, left.await())
        assertEquals(3, server.names.value.size, "the next one is not asked for it")
    }

    @Test
    fun `a town is set whole, also where the degrees begin and without its area, and taken away again`() = runTest {
        val k = server.keeper()
        assertNull(k.place(portland))
        assertEquals(portland, k.state.value.view?.settings?.place, "the answer is how the buddy is now")
        val told = server.places().single() as JsonObject
        assertEquals(setOf("name", "area", "country", "north", "east", "tz"), told.keys)
        assertEquals("Maine", told["area"]?.jsonPrimitive?.content)

        assertNull(k.place(BuddyPlace("Null Island", north = 0.0, east = 0.0, tz = "Etc/UTC")))
        val nowhere = server.places().last() as JsonObject
        assertEquals(setOf("name", "area", "country", "north", "east", "tz"), nowhere.keys)
        assertEquals(listOf(JsonNull, JsonNull), listOf(nowhere["area"], nowhere["country"]))
        assertEquals(listOf(0.0, 0.0), listOf("north", "east").map { nowhere[it]?.jsonPrimitive?.content?.toDouble() })

        assertNull(k.place(null))
        assertEquals(JsonNull, server.places().last())
        assertNull(k.state.value.view?.settings?.place)
        assertNull(k.state.value.view?.town)
    }

    @Test
    fun `a town that cannot be set is told in the server's words`() = runTest {
        server.refuses = HttpStatusCode.Conflict to "no buddy has hatched yet"
        assertEquals("no buddy has hatched yet", server.keeper().place(oslo))
    }

    @Test
    fun `a glance is no visit, and says nothing of where its person is`() = runTest {
        val k = server.keeper()
        k.glance()
        assertEquals(listOf("GET /v1/buddy"), server.asked)
        assertEquals(true, k.state.value.takesTown)
        // Somebody is looking at it meanwhile, and has said where they are: that is not said again after a glance.
        k.refresh()
        val said = server.told.value.count { "tz" in it }
        assertEquals(1, said)
        server.clock += 60_000
        val before = server.asked.size
        k.glance()
        assertEquals(listOf("GET /v1/buddy"), server.asked.drop(before))
        k.refresh()
        assertEquals(said, server.told.value.count { "tz" in it })
    }

    @Test
    fun `a glance asks for nothing that has been read a moment ago, but for what could not be read`() = runTest {
        val k = server.keeper()
        suspend fun asksAfter(ms: Long): Int { server.clock += ms; val before = server.asked.size; k.glance(); return server.asked.size - before }
        assertEquals(1, asksAfter(0), "nobody has looked yet")
        assertEquals(0, asksAfter(14_999))
        assertEquals(1, asksAfter(1))
        assertEquals(0, asksAfter(1))
        server.down = true
        assertEquals(1, asksAfter(15_000))
        assertNotNull(k.state.value.view, "it is how it was")
        server.down = false
        assertEquals(1, asksAfter(1))
        assertEquals(0, asksAfter(1))
    }

    /** Waits for something the client does on its own threads. */
    private suspend fun until(done: () -> Boolean) = withContext(Dispatchers.Default) { withTimeout(10_000) { while (!done()) delay(2) } }

    // ------------------------------------------------------------ the search

    private val asked = mutableListOf<String>()
    private val picked = mutableListOf<BuddyPlace?>()
    private var answers: suspend (String) -> Pair<BuddyPlaces?, String?> = { BuddyPlaces(listOf(BuddyPlace(it, country = "Norway")), credit) to null }
    private var refusal: String? = null
    private var setting: CompletableDeferred<Unit>? = null
    private fun TestScope.search() = BuddyTownSearch(
        backgroundScope,
        towns = { asked += it; answers(it) },
        set = { picked += it; setting?.await(); refusal },
    ).apply { open() }
    private val BuddyTownSearch.is_: BuddyTownSearch.State get() = assertNotNull(state.value, "it is over")
    private val BuddyTownSearch.names: List<String>? get() = is_.places?.map { it.name }
    private fun TestScope.stop() { advanceTimeBy(BuddyTownSearch.PAUSE_MS); runCurrent() }

    @Test
    fun `nothing is asked for one letter, however long nobody types`() = runTest {
        val s = search()
        for (one in listOf("O", " O ", "  ", "")) {
            s.type(one)
            assertEquals(one, s.is_.typed)
            advanceTimeBy(60_000)
            s.now()
            advanceTimeBy(60_000)
        }
        assertEquals(emptyList(), asked)
        s.type("Os")
        stop()
        assertEquals(listOf("Os"), asked)
        assertEquals(listOf("Os"), s.names)
        assertEquals(credit, s.is_.credit)
    }

    @Test
    fun `it is asked once, when the typing stops`() = runTest {
        val s = search()
        for (part in listOf("Os", "Osl", "Oslo")) { s.type(part); advanceTimeBy(BuddyTownSearch.PAUSE_MS - 50) }
        assertEquals(emptyList(), asked)
        assertFalse(s.is_.asks)
        advanceTimeBy(51)
        assertEquals(listOf("Oslo"), asked)
    }

    @Test
    fun `a blank more or less is no other name`() = runTest {
        val s = search()
        s.type("Oslo")
        stop()
        val there = s.is_
        s.type("Oslo ")
        assertEquals(there.copy(typed = "Oslo "), s.is_)
        s.type(" Oslo")
        s.type("Oslo N")
        s.type("Oslo")
        advanceTimeBy(60_000)
        assertEquals(listOf("Oslo"), asked, "and what is there is not asked for again")
        assertTrue(s.is_.current)
        assertFalse(s.is_.asks)
    }

    @Test
    fun `Enter does not wait, and asks for nothing that is there or on its way`() = runTest {
        val gate = CompletableDeferred<Unit>()
        answers = { gate.await(); BuddyPlaces(listOf(oslo)) to null }
        val s = search()
        s.type("Oslo")
        assertFalse(s.is_.current)
        s.now()
        runCurrent()
        assertEquals(listOf("Oslo"), asked)
        assertTrue(s.is_.asks)
        s.now()
        stop()
        assertEquals(listOf("Oslo"), asked, "it is on its way")
        gate.complete(Unit)
        runCurrent()
        assertTrue(s.is_.current)
        assertFalse(s.is_.asks)
        s.now()
        stop()
        assertEquals(listOf("Oslo"), asked, "it is there")
    }

    @Test
    fun `it knows whether an answer is still to come`() = runTest {
        val s = search()
        assertFalse(s.is_.due)
        s.type("O")
        assertFalse(s.is_.due, "nobody looks for one letter")
        s.type("Os")
        assertTrue(s.is_.due, "it will be asked for")
        stop()
        assertFalse(s.is_.due)
        val gate = CompletableDeferred<Unit>()
        answers = { gate.await(); null to "This server did not answer" }
        s.type("Osl")
        stop()
        assertTrue(s.is_.due, "it is being asked for")
        gate.complete(Unit)
        runCurrent()
        assertFalse(s.is_.due, "that was it")
    }

    @Test
    fun `an answer that comes late does not take the place of a newer one`() = runTest {
        val slow = CompletableDeferred<Unit>()
        // One that cannot be called back any more.
        answers = { name -> if (name == "Port") withContext(NonCancellable) { slow.await() }; BuddyPlaces(listOf(BuddyPlace(name))) to null }
        val s = search()
        s.type("Port")
        stop()
        s.type("Oslo")
        stop()
        assertEquals(listOf("Port", "Oslo"), asked)
        assertEquals(listOf("Oslo"), s.names)
        slow.complete(Unit)
        advanceTimeBy(60_000)
        assertEquals(listOf("Oslo"), s.names)
        assertEquals("Oslo", s.is_.of)
        assertFalse(s.is_.asks)
    }

    @Test
    fun `nor does one that comes before the newer one has been asked for`() = runTest {
        val slow = CompletableDeferred<Unit>()
        answers = { name -> if (name == "Port") withContext(NonCancellable) { slow.await() }; BuddyPlaces(listOf(BuddyPlace(name))) to null }
        val s = search()
        s.type("Port")
        stop()
        s.type("O")
        slow.complete(Unit)
        advanceTimeBy(60_000)
        assertNull(s.is_.places, "there is nothing for one letter")
        assertFalse(s.is_.asks)
    }

    @Test
    fun `while it asks, what was there stays`() = runTest {
        val s = search()
        s.type("Oslo")
        stop()
        val gate = CompletableDeferred<Unit>()
        answers = { gate.await(); BuddyPlaces(emptyList(), credit) to null }
        s.type("Oslon")
        assertEquals(listOf("Oslo"), s.names)
        assertFalse(s.is_.current, "it is not for what stands there now")
        stop()
        assertTrue(s.is_.asks)
        assertEquals(listOf("Oslo"), s.names)
        assertEquals(credit, s.is_.credit)
        gate.complete(Unit)
        runCurrent()
        assertEquals(emptyList(), s.names, "no town of that name")
        assertTrue(s.is_.current)
        assertNull(s.is_.wrong)
        s.type("O")
        assertNull(s.is_.places)
    }

    @Test
    fun `why there are no towns stands there until there are, and it can be asked again`() = runTest {
        val s = search()
        s.type("Oslo")
        stop()
        answers = { null to "too many names in one minute: try again in a while" }
        s.type("Bergen")
        assertNull(s.is_.wrong)
        stop()
        assertEquals("too many names in one minute: try again in a while", s.is_.wrong)
        assertNull(s.is_.places, "those of another name are not what was asked for")
        assertFalse(s.is_.asks)
        advanceTimeBy(60_000)
        assertEquals(listOf("Oslo", "Bergen"), asked, "nobody asks by themselves")
        answers = { BuddyPlaces(listOf(BuddyPlace("Bergen"))) to null }
        s.now()
        runCurrent()
        assertEquals(listOf("Oslo", "Bergen", "Bergen"), asked)
        assertNull(s.is_.wrong)
        assertEquals(listOf("Bergen"), s.names)
        // Its server has been left: there is nothing to say of it.
        answers = { null to null }
        s.type("Tromsø")
        stop()
        assertNull(s.is_.wrong)
        assertNull(s.is_.places)
        assertFalse(s.is_.asks)
    }

    @Test
    fun `no more than eighty letters are taken`() = runTest {
        val s = search()
        s.type("a".repeat(200))
        stop()
        assertEquals(listOf("a".repeat(80)), asked)
        assertEquals("a".repeat(80), s.is_.typed)
    }

    @Test
    fun `a town that is picked is set, and the search is over`() = runTest {
        val s = search()
        s.type("Oslo")
        stop()
        setting = CompletableDeferred()
        s.pick(oslo)
        runCurrent()
        assertTrue(s.is_.sets)
        assertEquals(listOf("Oslo"), s.names)
        s.pick(portland)
        s.pick(null)
        runCurrent()
        assertEquals(listOf<BuddyPlace?>(oslo), picked, "one at a time")
        setting?.complete(Unit)
        runCurrent()
        assertNull(s.state.value)
        // The next time it begins anew.
        s.open()
        assertEquals(BuddyTownSearch.State().typed, s.is_.typed)
        assertNull(s.is_.places)
        s.pick(null)
        runCurrent()
        assertEquals(listOf(oslo, null), picked)
        assertNull(s.state.value)
    }

    @Test
    fun `one that could not be set leaves the search as it is, with the reason`() = runTest {
        val s = search()
        s.type("Oslo")
        stop()
        refusal = "This server did not answer"
        s.pick(oslo)
        runCurrent()
        assertEquals("This server did not answer", s.is_.wrong)
        assertFalse(s.is_.sets)
        assertEquals(listOf("Oslo"), s.names)
        refusal = null
        s.pick(oslo)
        runCurrent()
        assertNull(s.state.value)
        assertEquals(2, picked.size)
    }

    @Test
    fun `closed meanwhile a town is set all the same, and that is no word for the next search`() = runTest {
        for (why in listOf(null, "This server did not answer")) {
            val s = search()
            refusal = why
            setting = CompletableDeferred()
            s.pick(oslo)
            runCurrent()
            s.close()
            assertNull(s.state.value)
            s.open()
            s.type("Ber")
            setting?.complete(Unit)
            runCurrent()
            assertEquals("Ber", s.is_.typed)
            assertNull(s.is_.wrong)
            assertFalse(s.is_.sets)
        }
        assertEquals(listOf<BuddyPlace?>(oslo, oslo), picked)
    }

    @Test
    fun `closed it asks for nothing any more`() = runTest {
        val s = search()
        s.type("Oslo")
        s.close()
        s.type("Bergen")
        s.now()
        s.pick(oslo)
        advanceTimeBy(60_000)
        assertEquals(emptyList(), asked)
        assertEquals(emptyList(), picked)
        assertNull(s.state.value)
        // Opened while it is open it is as it was.
        s.open()
        s.type("Bergen")
        s.open()
        assertEquals("Bergen", s.is_.typed)
    }

    @Test
    fun `over a keeper it sets the garden's town`() = runTest {
        val k = server.keeper()
        k.refresh()
        val s = BuddyTownSearch(k, backgroundScope)
        s.open()
        s.type("Portland")
        s.now()
        runCurrent()
        until { runCurrent(); s.state.value?.places != null }
        s.pick(s.is_.places!!.first())
        runCurrent()
        until { runCurrent(); s.state.value == null }
        assertEquals(portland, k.state.value.view?.settings?.place)
    }

    // ------------------------------------------------------------ its place in the settings

    @Test
    fun `it stands right under the buddy, is kept on the server, and is found by what it is for`() {
        for (surface in listOf(Surface.PHONE, Surface.DESKTOP)) {
            val rows = SettingsCatalog.itemsOf("appearance", SettingsProbe(buddy = true), surface).map { it.id }
            assertEquals("appearance.buddy-town", rows.getOrNull(rows.indexOf("appearance.buddy") + 1), "$surface: $rows")
            for (word in listOf("town", "city", "weather", "sunset", "location"))
                assertTrue(SettingsSearch.hits(word, SettingsProbe(buddy = true), surface).any { it.item.id == "appearance.buddy-town" }, "$surface: $word")
        }
        val item = assertNotNull(SettingsCatalog.item("appearance.buddy-town"))
        assertEquals(SettingScope.SERVER, item.scope)
        assertEquals(Surface.BOTH, item.surface)
        assertEquals(BuddyTownWords.TITLE, item.title)
    }

    @Test
    fun `it is there where a town can be set, or where that is not known yet`() {
        val item = assertNotNull(SettingsCatalog.item("appearance.buddy-town"))
        assertTrue(item.availability(SettingsProbe(buddy = true, buddyTown = true)))
        assertTrue(item.availability(SettingsProbe(buddy = true)))
        assertFalse(item.availability(SettingsProbe(buddy = true, buddyTown = false)))
        assertFalse(item.availability(SettingsProbe(buddy = false, buddyTown = true)))
        assertFalse(item.availability(SettingsProbe()))
    }
}
