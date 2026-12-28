package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyComes
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddySheetKeys
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenClothes
import com.silencelen.huginn.data.GardenKeys
import com.silencelen.huginn.data.GardenLeft
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenMoving
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPiece
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenProp
import com.silencelen.huginn.data.GardenScene
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.wall.LandPicture
import com.silencelen.huginn.wall.LandShown
import com.silencelen.huginn.wall.LandStill
import com.silencelen.huginn.wall.LandWall
import com.silencelen.huginn.wall.Lands
import com.silencelen.huginn.wall.art
import com.silencelen.huginn.widget.Kept
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the wallpaper asks the server how the land is, and when it paints: with a client that counts, and a clock that goes only as
 * far as it is told to.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenWallAskTest {
    private val time = TestCoroutineScheduler()
    private val scope = CoroutineScope(StandardTestDispatcher(time))
    private val dir = File.createTempFile("garden", "wall").let { it.delete(); it.mkdirs(); it }
    private val file = File(dir, "land.json")

    /** Ten in the morning when a test begins. The first day begins at 0. */
    private var began = 10 * HOUR
    private fun clock() = began + time.currentTime

    @After fun end() { scope.cancel(); dir.deleteRecursively() }

    // --------------------------------------------------------------- a server

    private val asked = CopyOnWriteArrayList<String>()
    private val by = CopyOnWriteArrayList<String>()
    @Volatile private var view = BuddyView(
        family = "f", hatched = true, buddy = Buddy(name = "Wauvimi", mood = BuddyMood(pose = "idle", mood = "content")), sheets = BuddySheetKeys(buddy = "b1", meadow = "m-day"),
    )
    @Volatile private var garden: Garden? = Garden(
        sheets = GardenKeys(garden = "g-day", elders = mapOf("1" to "e1", "2" to "e2")), moving = listOf(GardenMoving("sails", "now", listOf(500, 180), "s1"), GardenMoving("boat", "now", listOf(1900, 180), "s2")),
    )
    @Volatile private var dark = false
    @Volatile private var stand = listOf(400, 240)
    /** It has a buddy. */
    @Volatile private var there = true
    /** It is out of reach, or being restarted. */
    @Volatile private var away = false
    /** It sends half of its land. */
    @Volatile private var broken = false
    /** Not null: the answers wait for this, and so many do. */
    @Volatile private var holds: CompletableDeferred<Unit>? = null
    private val waiting = AtomicInteger()

    private fun sheet(key: String) = BuddySheet(
        key = key, size = 32, palette = mapOf("b" to "#d89a5e", "e" to "#202020"), frames = listOf("b", "e").map { eye -> List(32) { y -> (if (y == 9) eye else if (y < 31) "b" else ".").repeat(32) } },
        clips = mapOf("now" to listOf(listOf(0.0, 800.0), listOf(1.0, 120.0), listOf(0.0, 800.0)), "waiting" to listOf(listOf(0.0, 800.0))),
    )
    private fun land() = GardenPicture(
        key = garden!!.sheets.garden, night = dark, wide = 2000, tall = 300, line = 210, stand = stand, egg = listOf(430, 224), shade = "#1d4a4558", palette = mapOf("s" to if (dark) "#0d1236" else "#5cabe4", "g" to "#83bf62"),
        rows = List(300) { (if (it < 210) "s" else "g").repeat(2000) },
        places = listOf(
            GardenPlace(of = "silo", x = 460, y = 130, wide = 50, tall = 80), GardenPlace(of = "elder", generation = 1, x = 300, y = 150, wide = 32, tall = 32), GardenPlace(of = "elder", generation = 2, x = 340, y = 140, wide = 32, tall = 32),
            GardenPlace(of = "shelter", shelter = "hut", x = 1500, y = 150, wide = 40, tall = 60), GardenPlace(of = "flower", day = "2026-12-22", x = 380, y = 240, wide = 9, tall = 12),
        ),
    )
    private fun client(base: String, token: String) = HuginnClient(
        baseUrlProvider = { base }, tokenProvider = { token },
        transport = mockTransport(token) { r ->
            val of = r.url.parameters["of"]
            asked += when (of) { null -> r.url.encodedPath; "elder" -> "elder ${r.url.parameters["generation"]}"; "moving", "outside", "hanging" -> "$of ${r.url.parameters["id"]}"; else -> of } + if (r.url.parameters["client"] == null) "" else " AS A VISIT"
            by += "$base $token"
            holds?.takeIf { !it.isCompleted }?.let { waiting.incrementAndGet(); try { it.await() } finally { waiting.decrementAndGet() } }
            when {
                away -> respond("""{"error":"no"}""", HttpStatusCode.ServiceUnavailable)
                r.url.encodedPath == "/v1/buddy" -> if (there) respond(Json.encodeToString(view)) else respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
                r.url.encodedPath == "/v1/garden" -> garden?.let { respond(Json.encodeToString(it)) } ?: respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
                of == "garden" -> respond(Json.encodeToString(land()).let { if (broken) it.take(it.length / 2) else it })
                else -> respond(Json.encodeToString(sheet(when (of) {
                    "buddy" -> view.sheets.buddy!!
                    "egg" -> view.sheets.egg!!
                    "elder" -> garden!!.sheets.elders.getValue(r.url.parameters["generation"]!!)
                    "moving" -> garden!!.moving.first { it.id == r.url.parameters["id"] }.sheet
                    "outside" -> r.url.parameters["id"].let { id -> garden!!.run { left.firstOrNull { it.id == id }?.sheet ?: busy?.scene?.things?.firstOrNull { it.id == id }?.sheet ?: outing!!.things.first { it.id == id }.sheet } }
                    "hanging" -> garden!!.clothes!!.pieces.first { it.id == r.url.parameters["id"] }.sheet
                    else -> of!!
                })))
            }
        },
    )

    /** It is dark there from now on, or light. */
    private fun turns(night: Boolean) {
        dark = night
        val light = if (night) "night" else "day"
        view = view.copy(sheets = view.sheets.copy(meadow = "m-$light"))
        garden = garden!!.copy(sheets = garden!!.sheets.copy(garden = "g-$light"))
    }

    // ------------------------------------------------------------- the phone

    private val server = MutableStateFlow("http://one" to "secret-one")
    private var kept = Kept(file, LandStill.serializer())
    private var lands = made()
    private fun made() = Lands(kept, server, scope, now = ::clock, minuteOf = { (it / MINUTE % (24 * 60)).toInt() }, client = ::client)
    private fun read(): LandStill? = runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(LandStill.serializer(), file.readText()) }.getOrNull()
    private val shown: LandShown get() = lands.shows.value

    private val walls = ArrayList<Wall>()
    /** One wallpaper of the phone, which counts how often it is painted, and has the colour of its first pixel for each time. */
    private inner class Wall(moves: () -> Boolean = { true }) {
        val tops = ArrayList<Int>()
        val painted: Int get() = tops.size
        val wall: LandWall = LandWall(lands, moves, works = null) { tops += top() }.also { it.fits(1080, 2400, 2.625f) }
        private fun top(): Int = wall.art!!.land.argb.first()
        var seen: Job? = null
        // As the wallpaper itself does: what was seen last is read before anybody sees it.
        init { walls += this; lands.load() }

        /** Somebody sees it from now on, and [ms] have gone by. */
        fun comes(ms: Long = Lands.PASSING_MS) { seen = scope.launch { wall.seen() }; pass(ms) }
        fun goes() { seen!!.cancel(); time.runCurrent() }
    }

    /** The app itself, while it is open. */
    private var app: Job? = null

    /** Whatever was asked has been answered, or waits for [holds]. The client has threads of its own: no time goes by on the phone meanwhile. */
    private fun settled() = until {
        scope.coroutineContext.job.children.count { it.isActive } <= (walls.map { it.seen } + app).count { it?.isActive == true } || waiting.get() > 0 && holds?.isCompleted == false
    }
    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 60_000_000_000
        while (true) {
            time.runCurrent()
            if (done()) return
            check(System.nanoTime() < end) { "no answer within a minute. Asked: $asked" }
            Thread.yield()
        }
    }

    /** Time goes by on the phone, and what is asked meanwhile is answered at once. */
    private fun pass(ms: Long) {
        val end = time.currentTime + ms
        settled()
        while (time.currentTime < end) { time.advanceTimeBy(minOf(STEP, end - time.currentTime)); settled() }
    }
    private fun passTo(at: Long) = pass(at - clock())
    private fun whatIsAsked(during: () -> Unit): List<String> { settled(); asked.clear(); during(); settled(); return asked.toList() }

    /** The first pixel of the land there is where nothing is known of any. */
    private fun bare(night: Boolean): Int = LandShown(null, night).art(1080, 2400, 2.625f).land.argb.first()

    // --------------------------------------------------------------- the tests

    @Test
    fun `nobody is asked before somebody sees it, nor once nobody does`() {
        val wall = Wall()
        assertEquals("behind another app, or in a pocket", emptyList<String>(), whatIsAsked { pass(3 * DAY) })
        assertEquals("and nothing is painted", 0, wall.painted)
        assertEquals("on the way from one app to the next", emptyList<String>(), whatIsAsked { repeat(20) { wall.comes(Lands.PASSING_MS - 1); wall.goes(); pass(5_000) } })
        val first = whatIsAsked { wall.comes() }
        // The boat is far from here, and nobody visits the buddy by looking at their phone.
        assertEquals(listOf("/v1/buddy", "/v1/garden", "garden", "moving sails", "elder 1", "elder 2", "buddy"), first)
        assertNotNull(shown.picture)
        wall.goes()
        val before = wall.painted
        assertEquals("for three days", emptyList<String>(), whatIsAsked { pass(3 * DAY) })
        assertEquals(before, wall.painted)
    }

    @Test
    fun `however often somebody looks, it is one small question in a quarter of an hour`() {
        val wall = Wall()
        wall.comes(); wall.goes()
        assertEquals("a hundred times in twelve minutes", emptyList<String>(), whatIsAsked { repeat(100) { pass(4_000); wall.comes(3_000); wall.goes() } })
        assertEquals("nor while it lies on the table with nothing before it", emptyList<String>(), whatIsAsked { wall.comes(3 * MINUTE) })
        assertEquals(listOf("/v1/buddy"), whatIsAsked { pass(MINUTE) })
        assertEquals("four times in an hour", List(4) { "/v1/buddy" }, whatIsAsked { pass(HOUR) })
        // The buddy does something else: that is one picture more.
        view = view.copy(sheets = view.sheets.copy(buddy = "b2"))
        assertEquals(listOf("/v1/buddy", "buddy"), whatIsAsked { pass(15 * MINUTE) })
        assertEquals("b2", shown.picture!!.its!!.key)
        // Something new in the land: that, and nothing that is as it was.
        garden = garden!!.copy(sheets = garden!!.sheets.copy(garden = "g-day-2"))
        view = view.copy(sheets = view.sheets.copy(meadow = "m-day-2"))
        assertEquals(listOf("/v1/buddy", "/v1/garden", "garden"), whatIsAsked { pass(15 * MINUTE) })
        assertEquals("g-day-2", shown.picture!!.land.key)
    }

    @Test
    fun `several of them ask together`() {
        val (home, lock, preview) = List(3) { Wall() }
        val all = listOf(home, lock, preview)
        holds = CompletableDeferred()
        val first = whatIsAsked { for (wall in all) wall.comes(); holds!!.complete(Unit) }
        assertEquals("$first", first.distinct(), first)
        assertEquals("the bare land, and then this one", listOf(2, 2, 2), all.map { it.painted })
        assertEquals(listOf("/v1/buddy"), whatIsAsked { pass(15 * MINUTE) })
        preview.goes(); lock.goes()
        assertEquals("the one that is left goes on by itself", listOf("/v1/buddy"), whatIsAsked { pass(15 * MINUTE) })
        home.goes()
        assertEquals(emptyList<String>(), whatIsAsked { pass(HOUR) })
    }

    @Test
    fun `at the hours at which the light changes it is asked at once`() {
        began = 22 * HOUR + 52 * MINUTE
        val wall = Wall()
        wall.comes()
        assertFalse(shown.night)
        turns(night = true)
        assertEquals("not on the stroke of eleven, where the server's clock may be behind", emptyList<String>(), whatIsAsked { passTo(23 * HOUR + MINUTE - 1) })
        assertEquals("but a minute later", listOf("/v1/buddy", "/v1/garden", "garden"), whatIsAsked { passTo(23 * HOUR + MINUTE) })
        assertTrue(shown.night && shown.picture!!.land.night)
        assertEquals("it lies there all night", List(23) { "/v1/buddy" }, whatIsAsked { passTo(28 * HOUR + 50 * MINUTE) })
        turns(night = false)
        passTo(29 * HOUR + MINUTE - 1)
        assertTrue(shown.night)
        passTo(29 * HOUR + MINUTE)
        assertFalse("it is up at five", shown.night)
        assertEquals("both are here from now on", listOf("g-day", "g-night"), read()!!.run { listOf(day!!.land.key, night!!.land.key) })
    }

    @Test
    fun `whoever looks after dark does not see the day first`() {
        val wall = Wall()
        wall.comes(); wall.goes()
        passTo(23 * HOUR + 30 * MINUTE)
        turns(night = true)
        wall.comes(); wall.goes()
        turns(night = false)
        passTo(43 * HOUR + 30 * MINUTE)
        wall.comes(0)
        assertEquals("nobody has been asked yet, and it is the evening of the next day", "g-day" to false, shown.picture!!.land.key to shown.night)
        pass(MINUTE); wall.goes()
        turns(night = true)
        passTo(47 * HOUR + 30 * MINUTE)
        val before = wall.painted
        wall.comes(0)
        assertEquals("g-night" to true, shown.picture!!.land.key to shown.night)
        assertEquals("and that is painted, once", before + 1 to 0xFF0D1236.toInt(), wall.painted to wall.wall.art!!.land.argb.first())
    }

    @Test
    fun `in the morning it is dark until the server says that the buddy is up, or says nothing`() {
        began = 23 * HOUR + 30 * MINUTE
        turns(night = true)
        val wall = Wall()
        wall.comes()
        turns(night = false); passTo(36 * HOUR); assertFalse(shown.night)
        turns(night = true); passTo(48 * HOUR); assertTrue(shown.night)
        wall.goes()
        passTo(54 * HOUR + 30 * MINUTE)
        wall.comes()
        assertTrue("half past six, and it is in its bed", shown.night)
        away = true
        pass(15 * MINUTE + 30_000)
        assertTrue("one answer that does not come may be the phone's own network", shown.night)
        pass(MINUTE)
        assertEquals("then it is as the clock has it", "g-day" to false, shown.picture!!.land.key to shown.night)
        away = false
        pass(2 * MINUTE)
        assertTrue("but it is in its bed still", shown.night)
    }

    @Test
    fun `an evening does not get light again because the server falls silent`() {
        began = 21 * HOUR + 30 * MINUTE
        turns(night = true)
        val wall = Wall()
        wall.comes()
        assertTrue("it went to bed early", shown.night)
        away = true
        for (hour in listOf(22, 23, 24, 28)) { passTo(hour * HOUR); assertTrue("$hour", shown.night) }
        passTo(29 * HOUR + MINUTE)
        assertFalse("but in the morning it does", shown.night)
    }

    @Test
    fun `without the server it shows what it had, by the clock, and asks less and less`() {
        val wall = Wall()
        wall.comes()
        turns(night = true); passTo(23 * HOUR + MINUTE); assertTrue(shown.night)
        wall.goes()
        away = true
        passTo(34 * HOUR)
        val tries = whatIsAsked { wall.comes(); pass(175 * MINUTE) }
        assertEquals("one minute later, two, four, eight, and then once in a quarter of an hour", List(1 + 4 + 10) { "/v1/buddy" }, tries)
        assertEquals("it is noon", "g-day" to false, shown.picture!!.land.key to shown.night)
        passTo(47 * HOUR + MINUTE)
        assertEquals("and eleven at night", "g-night" to true, shown.picture!!.land.key to shown.night)
        wall.goes()
        assertTrue("whoever looks again and again does not ask more often for that", whatIsAsked { repeat(50) { wall.comes(10_000); wall.goes(); pass(5_000) } }.size <= 1)
        away = false
        turns(night = false)
        passTo(60 * HOUR)
        assertEquals(listOf("/v1/buddy", "/v1/garden"), whatIsAsked { wall.comes() })
        assertEquals("all is as it was", listOf("/v1/buddy"), whatIsAsked { pass(15 * MINUTE) })
    }

    @Test
    fun `half an answer is none, and is not asked for again at once`() {
        broken = true
        val wall = Wall()
        assertEquals(listOf("/v1/buddy", "/v1/garden", "garden"), whatIsAsked { wall.comes() })
        assertEquals(LandShown(null, night = false), shown)
        assertEquals(emptyList<String>(), whatIsAsked { pass(Lands.AGAIN_MS - 1_000) })
        broken = false
        pass(1_000)
        assertEquals("g-day", shown.picture!!.land.key)
    }

    @Test
    fun `a question that is on its way when the screen goes dark is brought to its end`() {
        val wall = Wall()
        holds = CompletableDeferred()
        assertEquals(listOf("/v1/buddy"), whatIsAsked { wall.comes() })
        wall.goes()
        holds!!.complete(Unit)
        settled()
        assertNotNull(read())
        val before = wall.painted
        assertEquals("nobody asks for it again", emptyList<String>(), whatIsAsked { pass(5 * MINUTE); wall.comes() })
        assertEquals("g-day" to true, shown.picture!!.land.key to (wall.painted > before))
        // One that never comes is not waited for.
        wall.goes(); pass(20 * MINUTE)
        holds = CompletableDeferred()
        assertEquals(1, whatIsAsked { wall.comes(); time.advanceTimeBy(Lands.ANSWER_MS); time.runCurrent(); holds!!.complete(Unit) }.size)
        assertEquals(listOf("/v1/buddy"), whatIsAsked { pass(Lands.AGAIN_MS + 1_000) })
        assertEquals("g-day", shown.picture!!.land.key)
    }

    @Test
    fun `another server has another land, and signed out there is none`() {
        val wall = Wall()
        wall.comes()
        assertEquals("the same one by another address", emptyList<String>(), whatIsAsked { server.value = "http://two" to "secret-one"; pass(MINUTE) })
        assertNotNull(shown.picture)
        server.value = "http://two" to ""
        settled()
        assertNull("nobody is signed in", shown.picture)
        assertEquals(emptyList<String>(), whatIsAsked { pass(2 * HOUR) })
        garden = garden!!.copy(sheets = garden!!.sheets.copy(garden = "g-other"))
        view = view.copy(family = "o")
        holds = CompletableDeferred()
        by.clear()
        // Its address is written down first, and then the token for it. The last one's token is not for its ears.
        server.value = "http://three" to "secret-one"; time.runCurrent(); time.advanceTimeBy(20)
        server.value = "http://three" to "secret-two"; pass(Lands.PASSING_MS)
        assertEquals(listOf("http://three secret-two"), by.toList())
        assertNull("nothing of the last one is under this one's name", shown.picture)
        holds!!.complete(Unit); settled()
        assertEquals("g-other", shown.picture!!.land.key)
        // The answer of a server that has been left meanwhile is nobody's, and it is not waited for.
        holds = CompletableDeferred()
        pass(15 * MINUTE)
        by.clear()
        server.value = "http://one" to "secret-one"
        pass(Lands.PASSING_MS); until { by.isNotEmpty() }
        assertEquals(listOf("http://one secret-one"), by.toList())
        assertNull(shown.picture)
        holds!!.complete(Unit); settled()
        assertNotNull(shown.picture)
        assertEquals(Lands.markOf("secret-one"), read()!!.of)
        assertFalse("whose it is says nothing of the token", "secret" in file.readText())
    }

    @Test
    fun `whoever has left a server sees nothing of its land again, and signed out nothing of it is kept`() {
        val wall = Wall()
        wall.comes()
        assertEquals("by day its sky is there", argbOf("#5cabe4"), wall.tops.last())
        wall.goes()
        for (now in listOf("http://two" to "secret-two", "http://one" to "")) {
            // Whoever does that is in the app: nobody sees the land just then, and nothing is painted.
            server.value = "http://one" to "secret-one"; wall.comes(); wall.goes()
            server.value = now
            pass(MINUTE)
            val before = wall.painted
            wall.comes(0)
            assertEquals("$now: from the first picture on", listOf(bare(night = false)), wall.tops.drop(before))
            wall.goes()
        }
        settled()
        assertFalse("nothing is left of it", file.exists())
        lands = made()
        lands.load(); settled()
        assertNull(shown.picture)
    }

    @Test
    fun `signed out in the app nothing is kept any more, though nobody sees their home screen just then`() {
        Wall().run { comes(); goes() }
        assertTrue(file.exists())
        app = scope.launch { lands.leaves() }
        assertEquals("nobody is asked for that", emptyList<String>(), whatIsAsked { server.value = "http://two" to "secret-two"; pass(MINUTE) })
        assertNull("of the one before there is nothing to be seen", shown.picture)
        assertEquals("nobody is asked for that either", emptyList<String>(), whatIsAsked { server.value = "http://two" to ""; pass(MINUTE) })
        assertFalse("nothing is left of it", file.exists())
        // And somebody who signs in again later has a land like anybody else.
        server.value = "http://one" to "secret-one"
        Wall().comes()
        assertEquals("g-day", read()!!.last!!.land.key)
    }

    @Test
    fun `a land that nobody can paint is not the end of it`() {
        val rows = object : AbstractList<String>() { override val size = 300; override fun get(index: Int): String = error("there is no such row") }
        runBlocking { kept.keep(LandStill(at = clock(), of = Lands.markOf("secret-one"), day = LandPicture(land().copy(key = "g-odd", rows = rows)))) }
        val wall = Wall()
        wall.comes(0)
        assertEquals("there is a picture all the same", listOf(bare(night = false)), wall.tops.distinct())
        assertNull("and that one is not kept", kept.last.value!!.last)
        assertNull(read()!!.last)
        assertEquals("the server is not asked for it again and again", emptyList<String>(), whatIsAsked { pass(14 * MINUTE) })
        pass(MINUTE)
        assertEquals("the next one is as good as any", "g-day" to argbOf("#5cabe4"), shown.picture!!.land.key to wall.tops.last())
    }

    @Test
    fun `one that nobody can paint does not take the next one with it`() {
        val odd = LandPicture(land().copy(key = "g-odd"))
        fun keeps(picture: LandPicture) = runBlocking { kept.keep(LandStill(at = clock(), of = Lands.markOf("secret-one"), day = picture)) }
        keeps(odd)
        lands.spoiled(odd)
        // Before that one is put away there is another answer.
        keeps(LandPicture(land()))
        settled()
        assertEquals("g-day", kept.last.value!!.last?.land?.key)
    }

    @Test
    fun `where one address does not answer another one is asked at once`() {
        away = true
        val wall = Wall()
        wall.comes()
        assertNull(shown.picture)
        away = false
        assertTrue(whatIsAsked { server.value = "http://two" to "secret-one"; pass(Lands.PASSING_MS) }.isNotEmpty())
        assertNotNull(shown.picture)
        assertEquals("http://two secret-one", by.last())
    }

    @Test
    fun `a server without a buddy, or without a garden, has the bare land`() {
        there = false
        val wall = Wall()
        assertEquals(listOf("/v1/buddy"), whatIsAsked { wall.comes() })
        assertEquals(LandShown(null, night = false), shown)
        there = true
        val was = garden
        garden = null
        assertEquals("not before it is time for that", emptyList<String>(), whatIsAsked { pass(14 * MINUTE) })
        assertEquals(listOf("/v1/buddy", "/v1/garden"), whatIsAsked { pass(MINUTE) })
        assertEquals(LandShown(null, night = false), shown)
        passTo(23 * HOUR + MINUTE)
        assertEquals("dark at eleven, there as well", LandShown(null, night = true), shown)
        // The app sees the buddy of a server that has no garden yet again and again.
        lands.heard(view)
        assertEquals(emptyList<String>(), whatIsAsked { wall.goes(); wall.comes(MINUTE) })
        garden = was
        pass(15 * MINUTE)
        assertNotNull("a newer one has one", shown.picture)
    }

    @Test
    fun `asleep it is in its house, and out on its trip where it is there`() {
        val wall = Wall()
        wall.comes()
        // What is kept of the land begins further to the right than the server's.
        fun at(x: Int) = x - shown.picture!!.from
        assertEquals(listOf(at(400), 240) to at(400), shown.picture!!.run { its!!.let { at } to middle })
        assertEquals("in their nests", listOf(at(316), at(356)), shown.picture!!.behind.filter { it.sheet.key.startsWith("e") }.map { it.at[0] })
        view = view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(pose = "asleep", mood = "sleeping")))
        turns(night = true)
        pass(15 * MINUTE)
        assertNull("nobody sees it", shown.picture!!.its)
        assertEquals("its house is in the middle", at(485), shown.picture!!.middle)
        // By the sea, on a board, and at the beginning of its way there.
        turns(night = false)
        stand = listOf(1560, 201)
        val on = GardenOuting(seq = 1, to = "sea", shelter = "hut", phase = "there", does = "surf", at = stand, right = true, things = listOf(
            GardenWith("wave", listOf(0, 10), rides = listOf(4), sheet = "w"), GardenWith("surfboard", listOf(3, 0), rides = listOf(0, 1), sheet = "sb"), GardenWith("stick", listOf(1570, 201), front = true, sheet = "st"),
        ))
        garden = garden!!.copy(outing = on, sheets = garden!!.sheets.copy(garden = "g-sea"), handover = 2)
        view = view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(pose = "idle", mood = "content")), outing = BuddyOuting(1, "sea", "there", "surf", right = true), sheets = view.sheets.copy(meadow = "m-sea"))
        val news = whatIsAsked { pass(15 * MINUTE) }
        assertTrue("$news", "outside wave" !in news && "outside surfboard" in news && "outside stick" in news)
        shown.picture!!.run {
            assertEquals(listOf(at(1560), 201) to true, this.at to right)
            assertEquals("told from its feet, and the other way round", listOf(at(1557), 201) to true, behind.first { it.sheet.key == "sb" }.let { it.at to it.right })
            assertEquals(listOf(at(1570), 201) to false, front.single().let { it.at to it.right })
        }
        garden = garden!!.copy(outing = on.copy(does = "sleep", inside = true, things = emptyList()))
        view = view.copy(outing = view.outing!!.copy(does = "sleep"))
        pass(15 * MINUTE)
        assertEquals("in its hut", null to at(1520), shown.picture!!.run { its to middle })
        // Home again, where one of them has not climbed to its nest yet.
        stand = listOf(400, 240)
        garden = garden!!.copy(outing = null, sheets = garden!!.sheets.copy(garden = "g-home"))
        view = view.copy(outing = null, sheets = view.sheets.copy(meadow = "m-home"))
        pass(15 * MINUTE)
        assertEquals(listOf(at(400), 240), shown.picture!!.at)
        assertEquals(listOf("e1"), shown.picture!!.behind.map { it.sheet.key }.filter { it.startsWith("e") })
    }

    @Test
    fun `what it gets up to by itself is seen in the middle of that, and what it has left there afterwards`() {
        val wall = Wall()
        wall.comes()
        fun at(x: Int) = x - shown.picture!!.from
        // On its swing: after a second it is at the other end of that, and its shadow under it.
        val scene = GardenScene(
            seq = 3, still = 1_000, way = listOf(GardenLeg(listOf(450, 214), 1_000, high = 20, clip = "waiting", right = true), GardenLeg(listOf(480, 214), 1_000, high = 30, clip = "waiting", right = true)),
            things = listOf(GardenProp("ropes", listOf(465, 180), sheet = "ro"), GardenProp("shade", listOf(0, 1), only = true, goes = true, sheet = "sh"), GardenProp("board", listOf(465, 200), front = true, sheet = "bo")),
        )
        garden = garden!!.copy(busy = GardenBusy("swings", at = listOf(450, 214), things = listOf(GardenWith("plain", listOf(465, 214), sheet = "pl")), scene = scene))
        view = view.copy(busy = BuddyBusy("swings"))
        val news = whatIsAsked { pass(15 * MINUTE) }
        assertTrue("$news", listOf("outside ropes", "outside shade", "outside board").all { it in news } && "outside plain" !in news)
        fun swings() = shown.picture!!.run {
            assertEquals(Triple(listOf(at(480), 184), true, "waiting"), Triple(this.at, right, clip))
            assertEquals(listOf("ro" to listOf(at(465), 180), "sh" to listOf(at(480), 215)), behind.filter { it.sheet.key in setOf("ro", "sh") }.map { it.sheet.key to it.at })
            assertEquals("bo" to listOf(at(465), 200), front.single().let { it.sheet.key to it.at })
        }
        swings()
        // With something else on it is still on that.
        view = view.copy(sheets = view.sheets.copy(buddy = "b-cap"))
        assertEquals(listOf("/v1/buddy", "buddy"), whatIsAsked { pass(15 * MINUTE) })
        swings()
        // A room has nothing of that out here.
        garden = garden!!.copy(busy = garden!!.busy!!.copy(scene = scene.copy(room = "library"), things = emptyList()), left = listOf(GardenLeft("heap", listOf(440, 230), says = "A heap.", sheet = "he"), GardenLeft("tower", listOf(90, 150), room = "library", says = "A tower.", sheet = "to")))
        view = view.copy(busy = BuddyBusy("reads"))
        pass(15 * MINUTE)
        shown.picture!!.run {
            assertEquals(emptyList<String>(), front.map { it.sheet.key })
            assertEquals(listOf("he" to listOf(at(440), 230)), behind.filter { it.sheet.key in setOf("he", "to", "ro", "sh") }.map { it.sheet.key to it.at })
            assertEquals(listOf(at(450), 214) to "now", this.at to clip)
        }
    }

    @Test
    fun `its clothes hang on their line behind everybody, but for the one it wears`() {
        fun line(worn: String) = GardenClothes(at = listOf(366, 230), pieces = listOf("bow" to 15, "scarf" to 129, "hat" to 142, "cap" to 158).map { (id, x) -> GardenPiece(id, listOf(x, 171), "h-$id", worn = id == worn) })
        garden = garden!!.copy(clothes = line("hat"))
        val wall = Wall()
        // The bow is further to the left than what is kept of the land.
        assertEquals(listOf("/v1/buddy", "/v1/garden", "garden", "hanging scarf", "hanging cap", "moving sails", "elder 1", "elder 2", "buddy"), whatIsAsked { wall.comes() })
        shown.picture!!.run { assertEquals(listOf("h-scarf" to listOf(129 - from, 171), "h-cap" to listOf(158 - from, 171)), behind.take(2).map { it.sheet.key to it.at }) }
        // It has put on the cap, in the app or by itself.
        garden = garden!!.copy(clothes = line("cap"))
        view = view.copy(sheets = view.sheets.copy(buddy = "b-cap", meadow = "m-cap"))
        assertEquals("only what is new", listOf("/v1/buddy", "/v1/garden", "hanging hat", "buddy"), whatIsAsked { pass(15 * MINUTE) })
        assertEquals(listOf("h-scarf", "h-hat"), shown.picture!!.behind.take(2).map { it.sheet.key })
    }

    @Test
    fun `an egg lies where it lies, before there is anybody and beside its parent`() {
        view = BuddyView(family = "f", canHatch = true, comes = BuddyComes(1), sheets = BuddySheetKeys(egg = "egg", meadow = "m-day"))
        garden = garden!!.copy(sheets = GardenKeys(garden = "g-day", cosy = "cosy"))
        val wall = Wall()
        wall.comes()
        // Huginn has not brought it yet.
        shown.picture!!.run { assertEquals(null, its); assertEquals(emptyList<String>(), front.map { it.sheet.key }) }
        view = view.copy(comes = null)
        pass(15 * MINUTE)
        shown.picture!!.run { assertEquals(listOf("egg", listOf(430 - from, 224), 430 - from, listOf("cosy")), listOf(its!!.key, at, middle, front.map { it.sheet.key })) }
        view = view.copy(buddy = Buddy(name = "Wauvimi", mood = BuddyMood(pose = "idle")), sheets = view.sheets.copy(buddy = "b1", egg = "egg2", meadow = "m-2"))
        pass(15 * MINUTE)
        shown.picture!!.run { assertEquals("b1" to listOf("egg2", "cosy"), its!!.key to behind.map { it.sheet.key }.filter { it != "s1" }) }
    }

    @Test
    fun `it is painted when it is seen, when there is something else, and as the buddy blinks`() {
        val wall = Wall()
        wall.comes(0)
        assertEquals("the bare land at once", 1, wall.painted)
        pass(Lands.PASSING_MS)
        assertEquals("and the land when it is here", 2, wall.painted)
        pass(LandWall.SOON_MS - 1)
        assertEquals(2, wall.painted)
        pass(2_000)
        assertEquals("its eyes shut, and open again", 4, wall.painted)
        assertNull(wall.wall.blinks)
        pass(LandWall.REST_MS - 1_000)
        assertEquals("it stands still in between", 4, wall.painted)
        // An hour of that, with four looks at the server that say nothing new.
        val before = wall.painted
        pass(HOUR)
        assertEquals((HOUR / (LandWall.REST_MS + 1_720) * 2).toDouble(), (wall.painted - before).toDouble(), 4.0)
        // The home screen's pages: only where that changes anything.
        assertFalse("a launcher that does not say", wall.wall.turns(0.3f, 0f) || wall.wall.turns(0f, -1f) || wall.wall.turns(0f, Float.POSITIVE_INFINITY) || wall.wall.turns(0.5f, 0.5f))
        assertTrue(wall.wall.turns(0f, 0.5f))
        assertFalse(wall.wall.turns(0f, 0.5f))
        wall.goes()
        // Turned while nobody sees it: it is made anew once.
        assertTrue(wall.wall.fits(2400, 1080, 2.625f))
        assertFalse(wall.wall.fits(2400, 1080, 2.625f))
        assertTrue("another density of the same screen", wall.wall.fits(2400, 1080, 3f))
        val still = wall.painted
        pass(10 * HOUR)
        assertEquals(still, wall.painted)
    }

    @Test
    fun `it stands still where nothing is to move, and where nobody sees it`() {
        var moves = false
        val wall = Wall { moves }
        wall.comes()
        val n = wall.painted
        pass(10 * MINUTE)
        assertEquals("in power-saving mode, or without animations", n, wall.painted)
        moves = true
        pass(LandWall.REST_MS + 2_000)
        assertTrue("until that is over", wall.painted > n)
        view = view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(pose = "asleep", mood = "sleeping")), sheets = view.sheets.copy(buddy = "b3"))
        pass(15 * MINUTE)
        assertNull(shown.picture!!.its)
        val asleep = wall.painted
        pass(10 * MINUTE)
        assertEquals("asleep in its house", asleep, wall.painted)
    }

    @Test
    fun `turned in the middle of a blink it opens its eyes in the new picture`() {
        val wall = Wall()
        wall.comes()
        pass(LandWall.SOON_MS + 850)
        assertNotNull(wall.wall.blinks)
        assertTrue(wall.wall.fits(2400, 1080, 2.625f))
        assertNull("what was over the old one is not over this one", wall.wall.blinks)
        val patches = wall.wall.art!!.steps.mapNotNull { it.patch }
        pass(LandWall.SOON_MS + 850)
        assertTrue(patches.any { it === wall.wall.blinks })
    }

    @Test
    fun `what the app has seen is asked for as soon as somebody sees this again`() {
        val wall = Wall()
        lands.heard(view)
        wall.comes(); wall.goes()
        lands.heard(view)
        assertEquals("it is no news", emptyList<String>(), whatIsAsked { pass(MINUTE); wall.comes(); wall.goes() })
        view = view.copy(sheets = view.sheets.copy(buddy = "b9"))
        assertEquals("nobody sees it", emptyList<String>(), whatIsAsked { lands.heard(view); pass(MINUTE) })
        assertEquals("dressed in the app", listOf("/v1/buddy", "buddy"), whatIsAsked { wall.comes() })
        assertEquals(emptyList<String>(), whatIsAsked { wall.goes(); pass(MINUTE); wall.comes() })
    }

    @Test
    fun `what was seen last is there again after the phone was off`() {
        val wall = Wall()
        wall.comes(); wall.goes()
        val (was, written) = shown to file.lastModified() - 60_000
        file.setLastModified(written)
        pass(16 * MINUTE)
        assertEquals(listOf("/v1/buddy"), whatIsAsked { wall.comes() })
        assertEquals("nothing is written while nothing is new", written, file.lastModified())
        wall.goes()
        kept = Kept(file, LandStill.serializer())
        lands = made()
        away = true
        assertNull(shown.picture)
        assertEquals("before anybody is asked", emptyList<String>(), whatIsAsked { lands.load() })
        assertEquals(was, shown)
        // Half a file, from a phone that lost its power, is none.
        file.writeText(file.readText().dropLast(20))
        kept = Kept(file, LandStill.serializer())
        lands = made()
        lands.load(); settled()
        assertEquals(LandShown(null, night = false), shown)
        assertEquals(listOf("land.json"), dir.list()!!.toList())
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        /** The clock goes on by so much at a time: less than an answer is waited for, so that nothing is late here because this machine is slow. */
        const val STEP = 10_000L
    }
}
