package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyTreat
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.WatchBuddy
import com.silencelen.huginn.data.WatchEvent
import com.silencelen.huginn.data.isNews
import com.silencelen.huginn.data.localZone
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenPlayed
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** A client following a buddy, against a small stand-in for the server's side of it. */
class BuddyKeeperTest {
    /** A server with one buddy, or an egg. Its answers are the shapes `/v1/buddy` sends. */
    private class Server {
        /** Every request so far: read while more are coming in, so each is a new list. */
        private val log = MutableStateFlow(emptyList<String>())
        val asked: List<String> get() = log.value
        fun startCounting() { log.value = emptyList() }
        val bodies = mutableListOf<String>()
        /** When each read of the buddy was asked for. */
        val readAt = MutableStateFlow(emptyList<Duration>())
        val clock = TimeSource.Monotonic.markNow()
        var family = "f1"
        var generation = 0
        var egg: String? = "egg-1"
        /** Its first egg is to be brought still, and one of these pictures cannot be had. */
        var comes = false
        var lacks: String? = null
        var pose = "idle"
        var speaking = false
        var line = 0
        var treat: String? = null
        var absent = false
        var down = false
        var sheetsDown = false
        var warning: String? = null
        /** The number of what it would like to make. */
        var idea: Long? = null
        var night = false
        /** The zone it goes by, what it calls that, and one it does not know. */
        var zone: String? = localZone()
        var calledThere: (String) -> String = { it }
        var noZone = false
        /** What a sheet says besides its frames, when it is a broken one. */
        var sheetKey: String? = null
        var sheetClip = "now"
        /** Holds the next plain read until it is completed; [touchGate] the next pet or poke. */
        var gate: CompletableDeferred<Unit>? = null
        var touchGate: CompletableDeferred<Unit>? = null
        var sheetGate: CompletableDeferred<Unit>? = null

        fun key() = if (generation == 0) null else "g$generation-$pose"
        fun view() = """{"family":"$family","hatched":${generation > 0},"canHatch":${egg != null},"egg":${if (egg != null && generation > 0) """{"laidAt":5}""" else "null"},"comes":${if (comes) """{"seq":1}""" else "null"},
            "buddy":${if (generation == 0) "null" else """{"name":"Skaii","generation":$generation,"stage":"hatchling","life":0,"mood":{"pose":"$pose","mood":"content","energy":64}}"""},
            "lines":[${if (line > 0) """{"seq":$line,"at":7,"text":"Hello."}""" else ""}],"treat":${treat ?: "null"},"idea":${idea?.let { """{"seq":$it,"at":5,"text":"I would like to paint our house by night.","size":"snack"}""" } ?: "null"},
            "sheets":{"buddy":${key()?.let { "\"$it\"" }},"egg":${egg?.let { "\"$it\"" }},"peek":${key()?.let { "\"over-$it\"" }},"meadow":"${meadowKey()}"${if (comes) ""","raven":"raven-1","cloth":"cloth-1"""" else ""}},"speaking":$speaking,"ready":true,"settings":{"route":"plan","tz":${zone?.let { "\"$it\"" }}},"somethingNew":[1]}"""
        fun meadowKey() = if (night) "night" else "day"
        fun meadow() = """{"key":"${meadowKey()}","night":$night,"wide":4,"tall":2,"turf":1,"stand":2,"ground":"#00ff00","ink":"#000000","shade":"#008800","palette":{"s":"#0000ff","g":"#00ff00"},"rows":["ssss","gggg"]}"""
        fun sheet(of: String?) = """{"key":"${sheetKey ?: when (of) { "egg" -> egg; "peek" -> "over-${key()}"; "raven", "cloth" -> "$of-1"; else -> key() }}","size":2,"palette":{"r":"#cc2200"},"frames":[["r.",".r"],[".r","r."]],
            "clips":{${if (of == "raven") """"flies":[[0,100]],"now":[[0,100]],"bows":[[1,100]]""" else if (of == "cloth") """"now":[[0,100]],"empty":[[1,100]]""" else if (of == "egg") """"waiting":[[0,900]],"hatching":[[0,100],[1,100]]""" else """"$sheetClip":[[0,500]],"petted":[[1,100]],"poked":[[1,70]]"""}}}"""

        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" },
            tokenProvider = { "test-token" },
            transport = mockTransport("test-token") { r ->
                val p = r.url.encodedPath
                // Whoever waits for so many reads asks then when they were.
                if (p == "/v1/buddy") readAt.update { it + clock.elapsedNow() }
                log.update { it + "${r.method.value} $p${r.url.encodedQuery.let { q -> if (q.isEmpty()) "" else "?$q" }}" }
                (r.body as? TextContent)?.let { bodies += it.text }
                val answer = if (p == "/v1/buddy") view() else ""
                if (p == "/v1/buddy") gate?.let { g -> gate = null; g.await() }
                if (p == "/v1/buddy/pet" || p == "/v1/buddy/poke") touchGate?.let { g -> touchGate = null; g.await() }
                if (p == "/v1/buddy/sheet") sheetGate?.let { g -> sheetGate = null; g.await() }
                when {
                    down -> respond("""{"error":"the server is stopping"}""", HttpStatusCode.ServiceUnavailable)
                    absent -> respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
                    p == "/v1/buddy" -> respond(answer)
                    p == "/v1/buddy/sheet" && r.url.parameters["of"] == lacks -> respond("""{"error":"there is no raven on its way"}""", HttpStatusCode.NotFound)
                    p == "/v1/buddy/came" -> { comes = false; respond(view()) }
                    p == "/v1/buddy/sheet" && sheetsDown -> respond("""{"error":"no"}""", HttpStatusCode.InternalServerError)
                    p == "/v1/buddy/sheet" && r.url.parameters["of"] == "meadow" -> respond(meadow())
                    p == "/v1/buddy/sheet" -> respond(sheet(r.url.parameters["of"]))
                    p == "/v1/buddy/settings" && noZone -> respond("""{"error":"tz is a time zone name, such as Europe/London"}""", HttpStatusCode.BadRequest)
                    p == "/v1/buddy/settings" -> { zone = calledThere(bodies.last().substringAfter("\"tz\":\"").substringBefore('"')); respond(view()) }
                    p == "/v1/buddy/hatch" && egg == null -> respond("""{"error":"already hatched"}""", HttpStatusCode.Conflict)
                    p == "/v1/buddy/hatch" -> { generation++; egg = null; pose = "idle"; respond(view()) }
                    p == "/v1/buddy/idea" && idea == null -> respond("""{"error":"that idea is over"}""", HttpStatusCode.Conflict)
                    p == "/v1/buddy/idea" && "false" in bodies.last() -> { idea = null; respond(view()) }
                    p == "/v1/buddy/idea" && warning != null && !bodies.last().contains("confirm") -> respond("""{"needsConfirm":true,"warning":"$warning"}""")
                    p == "/v1/buddy/idea" -> { idea = null; treat = """{"seq":1,"size":"snack","state":"cooking","at":9}"""; respond("""{"treat":$treat}""", HttpStatusCode.Accepted) }
                    p == "/v1/buddy/treat" && warning != null && !bodies.last().contains("confirm") -> respond("""{"needsConfirm":true,"warning":"$warning"}""")
                    p == "/v1/buddy/treat" -> { treat = """{"seq":1,"size":"feast","state":"cooking","at":9}"""; respond("""{"treat":$treat}""", HttpStatusCode.Accepted) }
                    else -> respond(view())
                }
            },
        )
        fun sheetsAsked() = asked.count { "/sheet" in it }
        fun reads() = asked.count { it.startsWith("GET /v1/buddy") && "/sheet" !in it }
    }

    /** Waits for something the client does on its own threads. */
    private suspend fun until(done: () -> Boolean) {
        while (!done()) withContext(Dispatchers.Default) { delay(2) }
    }

    private val server = Server()
    private var clock = 1_000_000L
    private var present = true
    private fun keeper() = BuddyKeeper(server.client, "desktop", { present }) { clock }

    /** One in real time whose reads are a fifth of a second apart, not fifteen seconds. */
    private fun quickKeeper() = BuddyKeeper(server.client, "desktop", pollMs = QUICK_MS) { server.clock.elapsedNow().inWholeMilliseconds }

    /** Follows with [k] after an outage so long that nothing but a word from outside brings the next read soon. */
    private suspend fun afterOutage(k: BuddyKeeper, then: suspend () -> Unit) {
        k.refresh()
        server.down = true
        repeat(8) { k.refresh() }
        assertTrue(k.pauseMs() > 20_000)
        withContext(Dispatchers.Default) {
            val before = server.reads()
            val job = launch { k.follow() }
            withTimeout(5_000) { until { server.reads() == before + 1 } }
            // Its answer is on its way.
            delay(50)
            then()
            job.cancelAndJoin()
        }
    }

    // ------------------------------------------------------------ where its person is

    private fun zones() = server.asked.count { it == "POST /v1/buddy/settings" }

    @Test
    fun `whoever comes to look is where their nights are`() = runTest {
        server.generation = 1
        server.zone = "Pacific/Apia"
        val k = keeper()
        present = false
        k.refresh()
        assertEquals(0, zones(), "nobody has come")
        present = true
        k.refresh()
        assertEquals(1, zones())
        assertEquals("""{"tz":"${localZone()}"}""", server.bodies.last())
        assertEquals(localZone(), k.state.value.view?.settings?.tz)
        k.refresh()
        assertEquals(1, zones())
    }

    @Test
    fun `two clients that are open in two zones do not tell it that in turns, but whoever comes next does`() = runTest {
        server.generation = 1
        val k = keeper()
        k.refresh()
        assertEquals(0, zones(), "it knows")
        server.zone = "Pacific/Apia"
        repeat(3) { k.refresh() }
        assertEquals(0, zones(), "somebody else is there as well")
        present = false
        k.refresh()
        present = true
        k.refresh()
        assertEquals(1, zones())
    }

    @Test
    fun `a zone that has another name there, or none, is told once, and one that was not heard again`() = runTest {
        server.generation = 1
        server.zone = "Pacific/Apia"
        server.calledThere = { "Etc/$it" }
        val k = keeper()
        repeat(3) { k.refresh() }
        assertEquals(1, zones())
        server.noZone = true
        val other = keeper()
        repeat(3) { other.refresh() }
        assertEquals(2, zones())
    }

    @Test
    fun `an egg has no nights`() = runTest {
        server.zone = null
        keeper().refresh()
        assertEquals(0, zones())
    }

    @Test
    fun `an egg waits, hatches here, and opens before the buddy is shown`() = runTest {
        val k = keeper()
        assertNull(k.state.value.available)
        k.refresh()
        assertEquals("GET /v1/buddy?client=desktop", server.asked.first())
        assertEquals(true, k.state.value.available)
        assertEquals("egg-1", k.state.value.egg?.key)
        assertNull(k.state.value.sheet)
        assertNull(k.state.value.act)

        assertNull(k.hatch())
        val s = k.state.value
        assertEquals("""{"client":"desktop","tz":"${localZone()}"}""", server.bodies.last(), "it keeps this device's days and nights")
        assertEquals("Skaii", s.view?.buddy?.name)
        assertEquals(BuddyClips.HATCHING, s.act?.clip)
        assertEquals("egg-1", s.act?.sheet?.key)
        assertEquals("g1-idle", s.sheet?.key)
        assertNull(s.egg)

        k.acted(s.act!!.id + 1)
        assertNotNull(k.state.value.act)
        k.acted(s.act!!.id)
        assertNull(k.state.value.act)
    }

    @Test
    fun `Huginn brings the very first egg, and the server hears once that somebody has seen it`() = runTest {
        server.comes = true
        val k = keeper()
        k.refresh()
        val brings = assertNotNull(k.state.value.brings)
        assertEquals("raven-1" to "cloth-1", brings.raven.key to brings.cloth.key)
        assertEquals("egg-1", k.state.value.egg?.key)
        k.came()
        assertEquals(1, server.asked.count { it == "POST /v1/buddy/came" })
        assertNull(k.state.value.view?.comes)
        assertNotNull(k.state.value.brings, "it is on its way back still")
        k.refresh()
        assertNotNull(k.state.value.brings)
        k.brought()
        assertNull(k.state.value.brings)
        k.refresh()
        assertNull(k.state.value.brings)
    }

    @Test
    fun `an egg that is there is not brought, nor one without every picture for that, and what is missing is no second chance`() = runTest {
        val k = keeper()
        k.refresh()
        assertNull(k.state.value.brings)
        for (lacks in listOf("raven", "cloth")) {
            server.comes = true
            server.lacks = lacks
            val other = keeper()
            other.refresh()
            assertNull(other.state.value.brings, lacks)
            assertEquals("egg-1", other.state.value.egg?.key, "it is simply there")
            server.lacks = null
            other.refresh()
            assertNull(other.state.value.brings, "and does not go away to be brought")
        }
    }

    @Test
    fun `an egg that was seen to come on another device is there on this one`() = runTest {
        server.comes = true
        val k = keeper()
        k.refresh()
        assertNotNull(k.state.value.brings)
        server.comes = false
        k.refresh()
        assertNull(k.state.value.brings)
        assertEquals("egg-1", k.state.value.egg?.key)
    }

    @Test
    fun `one that is hatched while it is being brought hatches`() = runTest {
        server.comes = true
        val k = keeper()
        k.refresh()
        assertNull(k.hatch())
        assertNull(k.state.value.brings)
        assertEquals(BuddyClips.HATCHING, k.state.value.act?.clip)
    }

    @Test
    fun `one hatched on another client opens here too, and a late press is no failure`() = runTest {
        val k = keeper()
        k.refresh()
        server.generation = 1
        server.egg = null
        assertNull(k.hatch())
        assertEquals(BuddyClips.HATCHING, k.state.value.act?.clip)
        assertEquals("g1-idle", k.state.value.sheet?.key)
    }

    @Test
    fun `a buddy that was there before this client opened just stands there`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        k.refresh()
        assertNull(k.state.value.act)
        assertEquals("g1-idle", k.state.value.sheet?.key)
    }

    @Test
    fun `an old buddy whose picture did not come is not taken for its egg`() = runTest {
        server.generation = 1
        val k = keeper()
        server.sheetKey = " "
        k.refresh()
        assertNull(k.state.value.sheet)
        assertNull(k.state.value.atHome)
        server.sheetKey = null
        server.sheetClip = "somersault"
        k.refresh()
        assertEquals("egg-1", k.state.value.egg?.key)
        assertNull(k.state.value.atHome, "its egg is here, and it is not")
        server.sheetClip = "now"
        k.refresh()
        assertEquals("g1-idle", k.state.value.atHome?.key)
    }

    @Test
    fun `an old buddy's egg hatches into the next one, not into the old one's picture`() = runTest {
        server.generation = 1
        val k = keeper()
        k.refresh()
        assertEquals(listOf("g1-idle", "egg-1"), listOf(k.state.value.sheet?.key, k.state.value.egg?.key))
        server.sheetsDown = true
        assertNull(k.hatch())
        assertEquals(BuddyClips.HATCHING, k.state.value.act?.clip)
        assertNull(k.state.value.sheet)
        server.sheetsDown = false
        k.refresh()
        assertEquals("g2-idle", k.state.value.sheet?.key)
        // The egg is still opening: a read in the middle does not stop it.
        assertEquals(BuddyClips.HATCHING, k.state.value.act?.clip)
    }

    @Test
    fun `pictures are fetched once for each key`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        repeat(3) { k.refresh() }
        assertEquals(1, server.sheetsAsked())
        server.pose = "reading"
        k.refresh()
        server.pose = "idle"
        k.refresh()
        assertEquals("g1-idle", k.state.value.sheet?.key)
        assertEquals(2, server.sheetsAsked())
    }

    @Test
    fun `a new picture that cannot be had leaves the last one`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        k.refresh()
        server.pose = "reading"
        server.sheetsDown = true
        k.refresh()
        assertEquals("g1-idle", k.state.value.sheet?.key)
        assertEquals("reading", k.state.value.view?.buddy?.mood?.pose)
        server.down = true
        k.refresh()
        assertEquals("g1-idle", k.state.value.sheet?.key)
        assertEquals(true, k.state.value.available)
    }

    @Test
    fun `where it looks out over an edge its pictures for that come with it, and its meadow, day and night`() = runTest {
        server.generation = 1; server.egg = null
        val k = BuddyKeeper(server.client, "android", looksOut = true) { clock }
        k.refresh()
        val s = k.state.value
        assertEquals(listOf("g1-idle", "over-g1-idle", "day"), listOf(s.sheet?.key, s.peek?.key, s.meadow?.key))
        assertEquals("over-g1-idle", s.onEdge?.key)
        assertEquals("g1-idle", s.atHome?.key)
        assertEquals(3, server.sheetsAsked())
        k.refresh()
        assertEquals(3, server.sheetsAsked(), "each of them is fetched once")
        // Night falls, and its pictures cannot be had just now: what is there stays.
        server.night = true; server.pose = "sleep"; server.sheetsDown = true
        k.refresh()
        assertEquals(listOf("g1-idle", "over-g1-idle", "day"), k.state.value.let { listOf(it.sheet?.key, it.peek?.key, it.meadow?.key) })
        server.sheetsDown = false
        k.refresh()
        assertEquals(listOf("g1-sleep", "over-g1-sleep", "night"), k.state.value.let { listOf(it.sheet?.key, it.peek?.key, it.meadow?.key) })
        // Hatched into the next one elsewhere, with no picture of that yet: the old one does not look out for it.
        server.generation = 2; server.sheetsDown = true
        k.refresh()
        assertNull(k.state.value.onEdge)
        assertEquals("night", k.state.value.meadow?.key)
    }

    @Test
    fun `an egg stands on the edge, and opens there`() = runTest {
        val k = BuddyKeeper(server.client, "android", looksOut = true) { clock }
        k.refresh()
        assertEquals("egg-1", k.state.value.onEdge?.key)
        assertNull(k.state.value.peek)
        assertEquals("day", k.state.value.meadow?.key)
        assertNull(k.hatch())
        assertEquals("egg-1", k.state.value.onEdge?.key, "it opens first")
        k.acted(k.state.value.act!!.id)
        assertEquals("over-g1-idle", k.state.value.onEdge?.key)
        // An old one's egg waits in the meadow, and the old one still looks out.
        server.egg = "egg-2"
        k.refresh()
        assertEquals(listOf("over-g1-idle", "egg-2"), k.state.value.let { listOf(it.onEdge?.key, it.egg?.key) })
    }

    @Test
    fun `a client that shows neither does not ask for them`() = runTest {
        server.generation = 1; server.egg = null
        val k = keeper()
        k.refresh()
        assertEquals(listOf("GET /v1/buddy/sheet?of=buddy"), server.asked.filter { "/sheet" in it })
        assertNull(k.state.value.peek)
        assertNull(k.state.value.meadow)
    }

    @Test
    fun `a picture that could never be shown is not taken for one`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        k.refresh()
        server.pose = "reading"
        server.sheetKey = " "
        k.refresh()
        assertEquals("g1-idle", k.state.value.sheet?.key, "no name to know it by again")
        server.sheetKey = null
        server.sheetClip = "somersault"
        k.refresh()
        assertEquals("g1-idle", k.state.value.sheet?.key, "nothing to do in it")
        server.sheetClip = "now"
        k.refresh()
        assertEquals("g1-reading", k.state.value.sheet?.key)
    }

    @Test
    fun `it is visited only while somebody is there, and read all the same`() = runTest {
        val k = keeper()
        present = false
        k.refresh()
        present = true
        k.refresh()
        assertEquals(listOf("GET /v1/buddy", "GET /v1/buddy?client=desktop"), server.asked.filter { "/sheet" !in it })
    }

    @Test
    fun `it is followed only while it is on screen`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        val onScreen = MutableStateFlow(false)
        withContext(Dispatchers.Default) {
            val job = launch { k.followWhile(onScreen) }
            delay(100)
            assertEquals(0, server.reads())
            onScreen.value = true
            withTimeout(5_000) { until { k.state.value.sheet != null } }
            onScreen.value = false
            delay(50)
            // News, and nobody to see it. Shown again, one read has it all.
            server.line = 1
            k.onDigest(WatchBuddy(name = "Skaii", generation = 1, stage = "hatchling", line = BuddyLine(1, 7, "Hello.")))
            delay(100)
            assertEquals(1, server.reads())
            onScreen.value = true
            withTimeout(5_000) { until { k.state.value.view?.lines?.isNotEmpty() == true } }
            delay(100)
            assertEquals(2, server.reads())
            job.cancelAndJoin()
        }
    }

    @Test
    fun `a server that keeps failing is asked less and less`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        k.refresh()
        server.down = true
        val pauses = (1..7).map { k.refresh(); k.pauseMs() / 1000 }
        assertEquals(listOf<Long>(15, 30, 60, 120, 240, 300, 300), pauses)
        server.down = false
        assertNull(k.poke())
        assertEquals(BuddyKeeper.POLL_MS, k.pauseMs(), "a verb that went through counts as an answer")
    }

    @Test
    fun `it says that the server does not answer any more, until it does`() = runTest {
        val k = keeper()
        server.generation = 1
        k.refresh()
        assertFalse(k.state.value.away)
        val before = k.state.value
        server.down = true
        k.refresh()
        assertTrue(k.state.value.away)
        assertEquals(before, k.state.value.copy(away = false), "what was seen last stays")
        server.down = false
        k.refresh()
        assertFalse(k.state.value.away)
        // One that has no buddy any more has answered.
        server.down = true
        k.refresh()
        server.down = false
        server.absent = true
        k.refresh()
        assertFalse(k.state.value.away)
        // Nor is the next server away because the last one was.
        server.absent = false
        server.down = true
        k.refresh()
        k.forget()
        assertFalse(k.state.value.away)
    }

    @Test
    fun `pictures that keep failing do not slow the words down, nor do strokes`() = runTest {
        server.generation = 1
        server.sheetsDown = true
        val k = keeper()
        assertEquals(List(4) { BuddyKeeper.POLL_MS }, (1..4).map { k.refresh(); k.pauseMs() })
        repeat(3) { clock += BuddyKeeper.PET_EVERY_MS; k.pet() }
        assertEquals(BuddyKeeper.POLL_MS, k.pauseMs())
        server.sheetsDown = false
        k.refresh()
        assertEquals(BuddyKeeper.POLL_MS, k.pauseMs())
        assertEquals(listOf("g1-idle", "egg-1"), listOf(k.state.value.sheet?.key, k.state.value.egg?.key))
    }

    @Test
    fun `news that comes right after a failed read waits its turn, and is asked about once`() = runTest {
        server.generation = 1
        server.egg = null
        val k = quickKeeper()
        val news = WatchBuddy(name = "Skaii", generation = 1, stage = "fledgling")
        afterOutage(k) {
            val before = server.reads()
            k.onDigest(news)
            withTimeout(5_000) { until { server.reads() == before + 1 } }
            val (failed, next) = server.readAt.value.takeLast(2)
            // The keeper counts in whole milliseconds.
            assertTrue((next - failed).inWholeMilliseconds >= QUICK_MS - 1, "asked ${next - failed} after a read that failed")
            repeat(25) { k.onDigest(news.copy(pose = "pose $it")); delay(20) }
            assertEquals(before + 1, server.reads(), "the same news again")
            k.onDigest(news.copy(line = BuddyLine(3, 7, "Hello.")))
            withTimeout(5_000) { until { server.reads() == before + 2 } }
        }
    }

    @Test
    fun `how many wait is on its sign, and read as soon as that changes`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        val digest = WatchBuddy(name = "Skaii", generation = 1, stage = "hatchling")
        withContext(Dispatchers.Default) {
            val job = launch { k.follow() }
            withTimeout(5_000) { until { k.state.value.sheet != null } }
            val before = server.reads()
            // The first digest says nothing new, and neither does the same number again.
            repeat(3) { k.onDigest(digest, waits = 1); delay(20) }
            assertEquals(before, server.reads())
            for ((n, waits) in listOf(2, 0).withIndex()) {
                repeat(3) { k.onDigest(digest, waits = waits); delay(20) }
                withTimeout(5_000) { until { server.reads() == before + n + 1 } }
                delay(100); assertEquals(before + n + 1, server.reads(), "once for each change")
            }
            job.cancelAndJoin()
        }
    }

    @Test
    fun `once the server can be reached again, what changed meanwhile is read at once`() = runTest {
        server.generation = 1
        server.egg = null
        val k = quickKeeper()
        afterOutage(k) {
            server.down = false
            server.pose = "reading"
            k.onReconnect()
            withTimeout(5_000) { until { k.state.value.sheet?.key == "g1-reading" } }
        }
        assertEquals(QUICK_MS, k.pauseMs())
        // Where nothing had failed, a stream that opens is no reason to ask.
        val calm = keeper()
        withContext(Dispatchers.Default) {
            val before = server.reads()
            val job = launch { calm.follow() }
            withTimeout(5_000) { until { calm.state.value.sheet != null } }
            calm.onReconnect()
            delay(100)
            assertEquals(before + 1, server.reads())
            job.cancelAndJoin()
        }
    }

    @Test
    fun `a server that is back is asked at once, also when its news was faster than the word that it is back`() = runTest {
        server.generation = 1
        server.egg = null
        // By its clock the next read is far off, whatever the news.
        val k = keeper()
        afterOutage(k) {
            server.down = false
            server.line = 1
            k.onDigest(WatchBuddy(name = "Skaii", generation = 1, stage = "hatchling", line = BuddyLine(1, 7, "Hello.")))
            delay(50)
            k.onReconnect()
            withTimeout(5_000) { until { k.state.value.view?.lines?.isNotEmpty() == true } }
        }
        // One more read that is lost right after does not bring the long wait back.
        server.down = true
        repeat(6) { k.refresh() }
        k.onReconnect()
        k.refresh()
        assertEquals(2 * BuddyKeeper.POLL_MS, k.pauseMs())
    }

    @Test
    fun `a buddy that is switched off on the server and on again is there at once`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        val digest = WatchBuddy(name = "Skaii", generation = 1, stage = "hatchling")
        withContext(Dispatchers.Default) {
            val job = launch { k.follow() }
            k.onDigest(digest)
            withTimeout(5_000) { until { k.state.value.sheet != null } }
            // This client finds it gone before any digest has said so.
            server.absent = true
            k.refresh()
            assertEquals(false, k.state.value.available)
            server.absent = false
            k.onDigest(digest)
            withTimeout(5_000) { until { k.state.value.sheet != null } }
            // And a server that is updated to one that has a buddy, while this client is open.
            server.absent = true
            k.refresh()
            server.absent = false
            k.onReconnect()
            withTimeout(5_000) { until { k.state.value.sheet != null } }
            job.cancelAndJoin()
        }
    }

    @Test
    fun `a digest with a buddy in it says that this server has one`() {
        val k = keeper()
        k.onDigest(null)
        assertNull(k.state.value.available)
        k.onDigest(WatchBuddy(name = "Skaii"))
        assertEquals(true, k.state.value.available)
        assertEquals(0, server.reads())
    }

    @Test
    fun `another server that answers in the same place has a buddy of its own`() = runTest {
        server.generation = 1
        val k = keeper()
        k.refresh()
        k.pet()
        server.family = "f2"
        server.generation = 3
        server.egg = null
        k.refresh()
        assertNull(k.state.value.act, "nothing hatched here")
        assertEquals("g3-idle", k.state.value.sheet?.key)
        server.family = "f3"
        server.pose = "reading"
        server.sheetsDown = true
        k.refresh()
        assertNull(k.state.value.sheet, "the last server's buddy is not this one")
    }

    @Test
    fun `a server that is left is not waited for`() = runTest {
        // It is left because it does not answer: the read of it would have gone on for as long as a connection may take.
        for (what in listOf("its buddy", "its pictures")) {
            val k = keeper()
            server.startCounting()
            val never = CompletableDeferred<Unit>()
            if (what == "its buddy") server.gate = never else { server.generation = 1; server.sheetGate = never }
            withContext(Dispatchers.Default) {
                val following = launch { k.follow() }
                until { if (what == "its buddy") server.reads() == 1 else server.sheetsAsked() == 1 }
                // The next read is held as well until it was looked at what is there without one.
                until { server.gate == null }
                val next = CompletableDeferred<Unit>()
                server.gate = next
                withTimeout(5_000) {
                    k.forget()
                    assertNull(k.state.value.view, what)
                    next.complete(Unit)
                    k.state.first { it.view != null && !it.away }
                }
                assertEquals(2, server.reads(), what)
                following.cancelAndJoin()
            }
        }
    }

    @Test
    fun `what was asked of one server is not asked of the next`() = runTest {
        // Its egg would be hatched for good, and its treat paid for.
        val asks = listOf<Pair<String, suspend BuddyKeeper.() -> String?>>("hatch" to { hatch() }, "poke" to { poke() }, "treat" to { treat("feast", confirmed = true).second })
        for (said in listOf("before it is left", "once it is another one")) for ((what, ask) in asks) {
            val k = keeper()
            server.generation = 0
            server.egg = "egg-1"
            k.refresh()
            server.startCounting()
            // A read is on its way to a server that has stopped answering, and the verb waits for its turn.
            server.gate = CompletableDeferred()
            withContext(Dispatchers.Default) {
                val reading = launch { k.refresh() }
                until { server.gate == null }
                val asked = async { k.ask() }
                delay(50)
                withTimeout(5_000) {
                    if (said == "before it is left") { k.leave(); assertNull(asked.await(), what) }
                    k.forget()
                    assertNull(asked.await(), "$what has nothing to say")
                    reading.join()
                }
            }
            assertEquals(emptyList(), server.asked.filter { it.startsWith("POST") }, "$what, $said")
            // Of the server it talks to now anything can be asked.
            k.refresh()
            assertNull(k.ask())
            assertEquals(1, server.asked.count { it == "POST /v1/buddy/$what" })
        }
    }

    @Test
    fun `a verb on its way to a server that is left is not waited for, and says nothing`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        k.refresh()
        server.touchGate = CompletableDeferred()
        withContext(Dispatchers.Default) {
            val poke = async { k.poke() }
            until { server.touchGate == null }
            server.family = "f2"
            server.generation = 4
            withTimeout(5_000) {
                k.forget()
                assertNull(poke.await())
                k.refresh()
            }
        }
        assertEquals("g4-idle", k.state.value.sheet?.key)
        assertFalse(k.state.value.away)
        assertNull(k.state.value.act)
    }

    @Test
    fun `by another address it is the same buddy, and what waits for its turn is done there`() = runTest {
        server.generation = 1
        server.egg = null
        val k = quickKeeper()
        withContext(Dispatchers.Default) {
            val following = launch { k.follow() }
            until { k.state.value.sheet != null }
            // The first address does not answer any more, and a verb waits behind a read that is on its way there.
            server.gate = CompletableDeferred()
            until { server.gate == null }
            val hush = async { k.hush(60) }
            delay(50)
            assertTrue(server.asked.none { it == "POST /v1/buddy/hush" })
            withTimeout(5_000) {
                k.rerouted()
                assertNull(hush.await(), "it is done")
            }
            assertEquals(1, server.asked.count { it == "POST /v1/buddy/hush" })
            assertEquals("g1-idle", k.state.value.sheet?.key, "it has been there all the time")
            // One that is on its way when the address changes was not answered, for all anybody knows.
            server.touchGate = CompletableDeferred()
            val poke = async { k.poke() }
            until { server.touchGate == null }
            withTimeout(5_000) {
                k.rerouted()
                assertEquals("This server did not answer", poke.await())
            }
            assertEquals("Skaii", k.state.value.view?.buddy?.name)
            following.cancel()
        }
    }

    @Test
    fun `at another address it is read at once, however long the last one has been silent`() = runTest {
        val k = quickKeeper()
        afterOutage(k) { k.rerouted() }
    }

    @Test
    fun `another server's buddy did not just hatch`() = runTest {
        val k = keeper()
        k.refresh()
        assertEquals("egg-1", k.state.value.egg?.key)
        k.forget()
        assertNull(k.state.value.available)
        server.generation = 3
        server.egg = null
        k.refresh()
        assertNull(k.state.value.act)
        assertEquals("g3-idle", k.state.value.sheet?.key)
    }

    @Test
    fun `strokes show at once and are not saved up for a server that is slow`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        k.refresh()
        server.startCounting()
        val slow = CompletableDeferred<Unit>()
        server.touchGate = slow
        val first = launch { k.pet() }
        until { server.touchGate == null }
        // The server has not answered, and it is being petted on screen.
        assertEquals(BuddyClips.PETTED, k.state.value.act?.clip)
        val id = k.state.value.act!!.id
        repeat(5) { clock += BuddyKeeper.PET_EVERY_MS; assertNull(k.pet()) }
        assertEquals(id + 5, k.state.value.act!!.id)
        slow.complete(Unit)
        first.join()
        assertEquals(listOf("POST /v1/buddy/pet"), server.asked)
        k.pet()
        assertEquals(2, server.asked.size)
    }

    @Test
    fun `a touch shows at once and is told once in a while`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        k.refresh()
        server.startCounting()
        assertNull(k.pet())
        val first = k.state.value.act!!
        assertEquals(BuddyClips.PETTED, first.clip)
        clock += 500
        k.pet()
        assertTrue(k.state.value.act!!.id > first.id)
        assertEquals(listOf("POST /v1/buddy/pet"), server.asked)
        clock += BuddyKeeper.PET_EVERY_MS
        k.pet()
        assertEquals(2, server.asked.size)
        k.poke()
        assertEquals(BuddyClips.POKED, k.state.value.act?.clip)
        assertEquals("POST /v1/buddy/poke", server.asked.last())
    }

    @Test
    fun `a poll asked before a hatch cannot bring the egg back`() = runTest {
        val k = keeper()
        k.refresh()
        val slow = CompletableDeferred<Unit>()
        server.gate = slow
        val poll = launch { k.refresh() }
        until { server.gate == null }
        val hatch = launch { k.hatch() }
        withContext(Dispatchers.Default) { delay(100) }
        slow.complete(Unit)
        poll.join(); hatch.join()
        assertNull(k.state.value.egg)
        assertEquals("Skaii", k.state.value.view?.buddy?.name)
    }

    @Test
    fun `it is read more often while it is thinking, and seldom where there is none`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        assertEquals(BuddyKeeper.POLL_MS, k.pauseMs())
        k.refresh()
        assertEquals(BuddyKeeper.POLL_MS, k.pauseMs())
        server.speaking = true
        k.refresh()
        assertEquals(BuddyKeeper.BUSY_MS, k.pauseMs())
        server.speaking = false
        k.treat("snack")
        assertEquals(BuddyKeeper.BUSY_MS, k.pauseMs())
        server.absent = true
        k.refresh()
        assertEquals(BuddyKeeper.ABSENT_MS, k.pauseMs())
        assertEquals(false, k.state.value.available)
        assertNull(k.state.value.sheet)
    }

    @Test
    fun `the digest is news when it says something not on screen yet`() = runTest {
        server.generation = 1
        server.egg = null
        server.line = 4
        val k = keeper()
        k.refresh()
        val view = k.state.value.view
        val same = WatchBuddy(name = "Skaii", generation = 1, stage = "hatchling", pose = "idle", mood = "content", sheet = "g1-idle", line = BuddyLine(4, 7, "Hello."))
        assertFalse(isNews(view, same))
        assertFalse(isNews(null, null))
        assertFalse(isNews(BuddyView(), null))
        // A line this client has already seen the next of is old, and so may a pose be.
        assertFalse(isNews(view, same.copy(line = BuddyLine(3, 6, "Hm."))))
        assertFalse(isNews(view, same.copy(pose = "reading", mood = "waiting", sheet = "g1-reading", wander = true)))
        for (d in listOf(
            same.copy(stage = "fledgling"), same.copy(generation = 2), same.copy(egg = true),
            same.copy(line = BuddyLine(5, 8, "Again.")), same.copy(treat = BuddyTreat(1, state = "cooking")), same.copy(idea = 7), null,
        )) assertTrue(isNews(view, d), "$d")
        assertTrue(isNews(BuddyView(), same))
        assertTrue(isNews(null, same))
    }

    @Test
    fun `news ends the wait between two reads`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        // Real time: the wait is ${BuddyKeeper.POLL_MS} ms, far longer than this gives it.
        withContext(Dispatchers.Default) {
            val job = launch { k.follow() }
            withTimeout(5_000) { until { k.state.value.sheet != null } }
            assertEquals(1, server.reads())
            server.line = 1
            k.onDigest(WatchBuddy(name = "Skaii", generation = 1, stage = "hatchling", sheet = "g1-idle", line = BuddyLine(1, 7, "Hello.")))
            withTimeout(5_000) { until { k.state.value.view?.lines?.isNotEmpty() == true } }
            assertEquals(2, server.reads())
            job.cancelAndJoin()
        }
    }

    @Test
    fun `a buddy this client cannot read does not cost the rest of the digest`() = runTest {
        suspend fun digest(buddy: String): WatchEvent = HuginnClient(
            baseUrlProvider = { "http://appd.test" },
            tokenProvider = { "test-token" },
            transport = mockTransport("test-token") {
                respond("event: state\ndata: {\"hash\":\"h1\",\"sessions\":{\"a\":\"attention\"},\"buddy\":$buddy}\n\n", headers = headersOf(HttpHeaders.ContentType, "text/event-stream"))
            },
        ).watchStream(null).first()
        fun watch(e: WatchEvent) = (e as? WatchEvent.State)?.watch
        for (odd in listOf("""{"line":"Hello."}""", """{"generation":"one"}""", "7", "[]", "true", "null")) {
            val w = watch(digest(odd))
            assertEquals(mapOf<String, String?>("a" to "attention"), w?.sessions, odd)
            assertNull(w?.buddy, odd)
        }
        val fine = watch(digest("""{"name":"Skaii","generation":2,"stage":"grown","line":{"seq":3,"at":5,"text":"Hello."},"sheet":"k","egg":true,"new":[1]}"""))
        assertEquals(WatchBuddy(name = "Skaii", generation = 2, stage = "grown", sheet = "k", line = BuddyLine(3, 5, "Hello."), egg = true), fine?.buddy)
    }

    @Test
    fun `a treat with a warning starts only after a yes`() = runTest {
        server.generation = 1
        server.egg = null
        server.warning = "This feast uses Opus time."
        val k = keeper()
        k.refresh()
        val (ask, no) = k.treat("feast")
        assertNull(no)
        assertEquals("This feast uses Opus time.", ask?.warning)
        assertNull(k.state.value.view?.treat)
        val (given, _) = k.treat("feast", confirmed = true)
        assertEquals("cooking", given?.treat?.state)
        assertEquals("cooking", k.state.value.view?.treat?.state)
        assertTrue(server.bodies.last().contains("\"confirm\":true"))
    }

    @Test
    fun `it goes on with its idea after a yes, and what that takes is asked about first`() = runTest {
        server.generation = 1
        server.egg = null
        server.idea = 7
        server.warning = "This uses Opus time."
        val k = keeper()
        k.refresh()
        assertEquals(BuddyIdea(7, 5, "I would like to paint our house by night.", "snack"), k.state.value.view?.idea)
        val (ask, no) = k.idea(7, go = true)
        assertNull(no)
        assertEquals("This uses Opus time.", ask?.warning)
        assertEquals(7, k.state.value.view?.idea?.seq, "until then it stands")
        val (given, _) = k.idea(7, go = true, confirmed = true)
        assertEquals("cooking", given?.treat?.state)
        assertNull(k.state.value.view?.idea)
        assertEquals("cooking", k.state.value.view?.treat?.state)
        assertEquals(listOf("""{"seq":7,"go":true}""", """{"seq":7,"go":true,"confirm":true}"""), server.bodies.filter { "seq" in it })
    }

    @Test
    fun `what it has asked is not news once more after the answer`() {
        val text = "I would like to paint our house by night."
        fun view(idea: BuddyIdea? = null, family: String = "f1", vararg said: String) = BuddyView(family = family, buddy = Buddy(name = "Skaii"), idea = idea, lines = said.mapIndexed { n, it -> BuddyLine(n + 1L, 1_000, it) })
        fun BuddyState.then(next: BuddyView) = copy(view = next, asked = askedBy(next))
        val open = BuddyState().then(view(BuddyIdea(7, 5, text, "snack"), "f1", text))
        assertEquals(text, open.said(2_000)?.text, "as long as it is open that is what it says")
        val over = open.then(view(null, "f1", text))
        assertNull(over.said(2_000), "and not once that is over")
        assertNull(over.then(view(null, "f1", text)).said(2_000))
        val news = over.then(view(null, "f1", text, "All green."))
        assertEquals("All green.", news.said(2_000)?.text)
        // It may ask the same again another day, and another family has its own.
        assertEquals(text, over.then(view(BuddyIdea(9, 5, text, "snack"), "f1", text)).said(2_000)?.text)
        assertEquals(text, over.then(view(null, "f2", text)).said(2_000)?.text)
    }

    @Test
    fun `what it has taken from somebody here is said once each time and what it only asks about is not`() = runTest {
        server.generation = 1
        server.egg = null
        server.idea = 7
        server.warning = "This uses Opus time."
        val k = keeper()
        k.refresh()
        assertNull(k.state.value.gift)
        k.treat("feast")
        k.idea(7, go = true)
        assertNull(k.state.value.gift, "it has only asked")
        k.idea(7, go = true, confirmed = true)
        val idea = assertNotNull(k.state.value.gift)
        k.dress("bow")
        val bow = assertNotNull(k.state.value.gift)
        k.poke()
        k.treat("feast", confirmed = true)
        val feast = assertNotNull(k.state.value.gift)
        assertEquals(listOf(false, true, false), listOf(idea, bow, feast).map { it.clothes })
        assertEquals(3, listOf(idea, bow, feast).map { it.id }.toSet().size)
        server.down = true
        k.treat("snack")
        k.dress(null)
        assertEquals(feast, k.state.value.gift, "it has not had that")
    }

    @Test
    fun `not now, and it is gone here at once, as is one that is over already`() = runTest {
        server.generation = 1
        server.egg = null
        server.idea = 7
        val k = keeper()
        k.refresh()
        assertNull(k.idea(7, go = false).second)
        assertNull(k.state.value.view?.idea)
        assertNull(k.state.value.view?.treat)
        assertEquals("I would like to paint our house by night.", k.state.value.asked)
        server.idea = 8
        k.refresh()
        // Another client was first, and this one has not heard of that.
        server.idea = null
        assertEquals("that idea is over", k.idea(8, go = true).second)
        assertNull(k.state.value.view?.idea)
        // "Not now" to one that is over is what has happened to it.
        server.idea = 9
        k.refresh()
        server.idea = null
        assertNull(k.idea(9, go = false).second)
        assertNull(k.state.value.view?.idea)
        server.idea = 10
        k.refresh()
        server.down = true
        assertEquals("the server is stopping", k.idea(10, go = false).second)
        assertEquals(10L, k.state.value.view?.idea?.seq)
    }

    @Test
    fun `what they have played with it is told, and the answer says how it is now`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        k.refresh()
        server.startCounting()
        server.pose = "joy"
        assertNull(k.played(GardenPlayed(GardenGame.Kind.HIDE)))
        assertEquals("""{"game":"hide"}""", server.bodies.last())
        assertEquals(1, server.asked.count { it.startsWith("POST /v1/buddy/play") })
        assertNull(k.played(GardenPlayed(GardenGame.Kind.STONES, hops = 6)))
        assertEquals("""{"game":"stones","went":6}""", server.bodies.last(), "a number is one")
        assertNull(k.played(GardenPlayed(GardenGame.Kind.ROAST, done = "golden")))
        assertEquals("""{"game":"roast","went":"golden"}""", server.bodies.last())
        assertEquals("joy", k.state.value.view?.buddy?.mood?.pose)
        server.down = true
        assertEquals("the server is stopping", k.played(GardenPlayed(GardenGame.Kind.BALL)))
    }

    @Test
    fun `a refusal comes back in the server's words`() = runTest {
        server.generation = 1
        server.egg = null
        val k = keeper()
        k.refresh()
        server.down = true
        assertEquals("the server is stopping", k.dress("bow"))
        assertEquals("the server is stopping", k.hush(60))
        assertEquals("the server is stopping", k.treat("snack").second)
        server.down = false
        assertNull(k.hush(null))
        assertEquals("""{"off":true}""", server.bodies.last())
        assertNull(k.hush(60))
        assertEquals("""{"minutes":60}""", server.bodies.last())
        assertNull(k.dress(null))
        assertEquals("""{"outfit":"none"}""", server.bodies.last())
    }

    private companion object {
        const val QUICK_MS = 200L
    }
}
