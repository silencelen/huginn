package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMeadow
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.widget.AGAIN
import com.silencelen.huginn.widget.BuddyFrame
import com.silencelen.huginn.widget.BuddyStill
import com.silencelen.huginn.widget.BuddyStills
import com.silencelen.huginn.widget.MOOD_FOR_MS
import com.silencelen.huginn.widget.PICTURE_MAX
import com.silencelen.huginn.widget.framed
import com.silencelen.huginn.widget.lookAtBuddy
import com.silencelen.huginn.widget.picture
import com.silencelen.huginn.widget.stillOf
import com.silencelen.huginn.widget.words
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** What the buddy's widget draws: what it was seen as last, and how that fills any widget a launcher makes of it. */
class BuddyStillTest {
    /** As large as the server's: sky over grass, and a buddy that is a block of one colour, with nothing in the row under its feet. */
    private val meadow = BuddyMeadow(
        key = "day", wide = 260, tall = 96, turf = 61, stand = 110, ground = "#7dbd60", ink = "#12301c", shade = "#69a950",
        palette = mapOf("s" to "#8fd3ef", "g" to "#7dbd60"), rows = List(96) { (if (it < 61) "s" else "g").repeat(260) },
    )
    private fun sheet(key: String) = BuddySheet(
        key = key, size = 32, palette = mapOf("b" to "#d89a5e"), frames = listOf(List(32) { (if (it < 31) "b" else ".").repeat(32) }),
        clips = mapOf("now" to listOf(listOf(0.0, 1000.0)), "waiting" to listOf(listOf(0.0, 1000.0))),
    )

    private val now = 1_800_000_000_000L
    private val still = BuddyStill(now, name = "Wauvimi", mood = "delighted", sheet = sheet("a"), meadow = meadow)
    private val names = listOf("Wauvimi", "delighted")

    private fun fill(wideDp: Int, tallDp: Int, density: Float = 2.625f, fontScale: Float = 1f, words: List<String> = names): BuddyFrame =
        meadow.framed((wideDp * density).roundToInt(), (tallDp * density).roundToInt(), density, fontScale, words)

    @Test
    fun `two by two cells are the picture that was agreed on`() {
        val f = fill(180, 180)
        assertEquals("three dp for a pixel, in whole ones of this screen", 8, f.pixel)
        assertEquals(names, f.words)
        assertEquals(f.cut.wide / 2, f.cut.x)
        assertEquals("a third of it is the grass before the buddy", 18.0, f.cut.tall - f.cut.y.toDouble(), 1.0)
        assertTrue("and there is sky over its ears", f.cut.y > 34)
    }

    @Test
    fun `it is whole in a widget of any size, on any screen`() {
        for (density in listOf(1f, 1.5f, 2f, 2.625f, 3f, 3.5f, 4f)) for (fontScale in listOf(0.85f, 1f, 1.3f, 2f))
            for (wide in listOf(57, 80, 110, 160, 180, 250, 400, 800)) for (tall in listOf(57, 80, 110, 160, 180, 250, 400, 700)) {
                val which = "$wide x $tall dp at $density, letters $fontScale"
                val f = fill(wide, tall, density, fontScale)
                val (w, h) = (wide * density).roundToInt() to (tall * density).roundToInt()
                assertTrue("$which: from side to side", f.cut.x >= 16 && w - f.cut.x * f.pixel >= 15 * f.pixel)
                assertTrue("$which: in the middle ($f)", abs(f.cut.x * f.pixel - w / 2) <= f.pixel)
                // An unfolded phone can have one across all of its columns, a single row high.
                assertTrue("$which: up to its ears ($f)", h - f.grass >= 29 * f.pixel)
                assertTrue("$which: and no smaller than there is room for ($f)", 32 * f.pixel >= min(w, h) * 0.35)
                assertTrue("$which: the picture is as wide as the widget", f.cut.wide * f.pixel >= w)
                // Its words are on the grass, and as wide as that at most.
                val lines = listOf(23f, 16f).take(f.words.size).sum() * fontScale * density
                assertTrue("$which: $lines px of words on ${f.grass}", lines <= f.grass)
                assertEquals("$which: the name comes first", names.take(f.words.size), f.words)
                val p = still.picture(f, w, h)
                assertTrue("$which: ${p.wide} x ${p.tall}", p.argb.size == p.wide * p.tall && p.argb.size <= PICTURE_MAX * 1.02)
                assertEquals("$which: in its shape", 1.0, w / h.toDouble() * p.tall / p.wide, 0.02)
                assertTrue("$which: nothing is left open", p.argb.none { it == 0 })
            }
    }

    @Test
    fun `where there is little room its mood goes first, and then its name`() {
        assertEquals(names, fill(180, 180).words)
        assertEquals(listOf("Wauvimi"), fill(180, 100).words)
        assertEquals(emptyList<String>(), fill(57, 57).words)
        // Too long for its line, in large letters or by itself: never half of a word.
        assertEquals(names, fill(180, 180, fontScale = 1.3f).words)
        assertEquals(listOf("Wauvimi"), fill(180, 180, words = listOf("Wauvimi", "keeping its head down for hours")).words)
        assertEquals(emptyList<String>(), fill(110, 180, words = listOf("Wauvimivimivimi", "calm")).words)
        assertEquals(emptyList<String>(), fill(180, 180, words = emptyList()).words)
    }

    @Test
    fun `the picture has the buddy on its shade, over the grass its words are on`() {
        val f = fill(180, 180)
        val side = (180 * 2.625f).roundToInt()
        val p = still.picture(f, side, side)
        assertEquals(side, p.wide)
        fun at(x: Int, y: Int) = p.argb[y * p.wide + x]
        val feet = side - f.grass
        val (sky, grass, buddy, shade) = listOf("#8fd3ef", "#7dbd60", "#d89a5e", "#69a950").map(::argbOf)
        assertEquals(sky, at(2, 2))
        assertEquals(buddy, at(side / 2, feet - f.pixel - 1))
        assertEquals("it stands in the grass", grass, at(2, feet - 1))
        assertEquals(shade, at(side / 2, feet + f.pixel - 1))
        assertEquals("under it is nothing but grass", grass, at(side / 2, feet + 2 * f.pixel + 1))
        assertEquals(grass, at(side - 1, side - 1))
        // The same in fewer pixels where a widget is as large as the screen.
        val big = fill(400, 700, density = 3.5f)
        val q = still.picture(big, 1400, 2450)
        assertTrue(q.wide in 500..700)
        assertEquals(buddy, q.argb[((q.tall * (2450 - big.grass) / 2450) - q.tall / 40) * q.wide + q.wide / 2])
        assertEquals("the sky goes on above the meadow", sky, q.argb[0])
    }

    @Test
    fun `nothing grows behind its words, and nothing beside them is cut in half`() {
        // A flower of three by three in every fifth column and fourth row of the grass.
        val wild = still.copy(meadow = meadow.copy(
            palette = meadow.palette + ("f" to "#ffffff"),
            rows = List(96) { y -> if (y < 61) "s".repeat(260) else String(CharArray(260) { x -> if (x % 5 < 3 && (y - 61) % 4 < 3) 'f' else 'g' }) },
        ))
        val f = fill(180, 180)
        val side = (180 * 2.625f).roundToInt()
        val p = wild.picture(f, side, side)
        val white = argbOf("#ffffff")
        // The name is seven letters of at most two thirds of their size, in the middle.
        val half = (7 * 0.6f * 17 * 2.625f / 2).toInt()
        for (y in side - f.grass + 2 * f.pixel until side) for (x in side / 2 - half until side / 2 + half) assertEquals("$x, $y", argbOf("#7dbd60"), p.argb[y * side + x])
        // Each of the others is there with all of its nine pixels, or not at all.
        fun flowerAt(x: Int, y: Int) = p.argb[(side - (f.cut.tall - (y - f.cut.top)) * f.pixel + f.pixel / 2) * side + (x - f.cut.left) * f.pixel + f.pixel / 2] == white
        val left = mutableListOf<Int>()
        for (y in 61..93 step 4) for (x in 0..255 step 5) {
            // Under the buddy and its shade, and whole in the widget.
            if (y - f.cut.top <= f.cut.y || y - f.cut.top + 3 > f.cut.tall || x < f.cut.left || (x + 3 - f.cut.left) * f.pixel > side) continue
            left += (0..8).count { flowerAt(x + it % 3, y + it / 3) }
        }
        assertEquals("$left", setOf(0, 9), left.toSet())
        // Without words there is nothing to clear.
        assertTrue(white in wild.picture(fill(57, 57), 150, 150).argb.takeLast(150 * 20))
    }

    @Test
    fun `it says how it feels, until nobody can know any more`() {
        assertEquals(listOf("Wauvimi", "delighted"), still.words(now + 60_000))
        assertEquals(listOf("Wauvimi", "asleep"), still.copy(mood = "sleeping").words(now))
        assertEquals(listOf("Wauvimi"), still.words(now + MOOD_FOR_MS + 1))
        assertEquals("this phone's clock is behind", listOf("Wauvimi", "delighted"), still.words(now - 60_000))
        assertEquals(listOf("Wauvimi"), still.copy(mood = "").words(now))
        assertEquals(listOf("An egg", "waiting to hatch"), still.copy(name = "", mood = "").words(now + MOOD_FOR_MS + 1))
    }

    /** As the server's is now: it stands further down, and there is as much grass under its feet as before. */
    private val sea = meadow.copy(key = "sea", tall = 164, turf = 115, feet = 138, rows = List(164) { (if (it < 115) "s" else "g").repeat(260) })

    @Test
    fun `where it stands further down for what it has with it, its words have their room all the same`() {
        for ((wide, tall) in listOf(180 to 180, 180 to 100, 110 to 180, 250 to 400, 57 to 57)) {
            val (old, new) = listOf(meadow, sea).map { it.framed((wide * 2.625f).roundToInt(), (tall * 2.625f).roundToInt(), 2.625f, 1f, names) }
            assertEquals("$wide x $tall", old.words to old.pixel, new.words to new.pixel)
            assertEquals("$wide x $tall: its feet are where they were in the widget", old.cut.y to old.grass, new.cut.y to new.grass)
            assertEquals("$wide x $tall: and on the server's row in the meadow", 138, new.cut.top + new.cut.y)
        }
    }

    @Test
    fun `on a trip it says where it is, and looks there`() {
        val view = BuddyView(hatched = true, buddy = Buddy(name = "Wauvimi", mood = BuddyMood(pose = "idle", mood = "delighted")), outing = BuddyOuting(1, "sea", "there", "fish", right = true))
        val seen = BuddyState(available = true, view = view, sheet = sheet("a"), meadow = sea)
        assertEquals(listOf("Wauvimi", "by the sea"), stillOf(seen, now)!!.words(now))
        assertEquals("nobody knows by then", listOf("Wauvimi"), stillOf(seen, now)!!.words(now + MOOD_FOR_MS + 1))
        assertTrue(stillOf(seen, now)!!.right)
        fun on(outing: BuddyOuting) = stillOf(seen.copy(view = view.copy(outing = outing)), now)!!
        assertEquals("on its way home", on(BuddyOuting(1, "sea", "back")).place)
        assertEquals("it has packed, and is at home still", listOf("Wauvimi", "delighted"), on(BuddyOuting(1, "sea", "packed")).words(now))
        val waits = view.copy(buddy = view.buddy!!.copy(mood = BuddyMood(pose = "waiting", mood = "waiting", sign = 1)))
        assertFalse("what is on its sign would be back to front", stillOf(seen.copy(view = waits), now)!!.right)

        // It is a block with its left side in another colour here.
        val side = (180 * 2.625f).roundToInt()
        val one = sheet("b").run { copy(palette = palette + ("l" to "#c02020"), frames = frames.map { rows -> rows.map { "llll" + it.drop(4) } }) }
        fun reds(right: Boolean): List<Int> {
            val still = still.copy(sheet = one, meadow = sea, right = right)
            val f = sea.framed(side, side, 2.625f, 1f, names)
            val p = still.picture(f, side, side)
            val y = side - f.grass - 10 * f.pixel
            return (0 until side).filter { p.argb[y * side + it] == argbOf("#c02020") }.map { it - side / 2 }
        }
        assertTrue(reds(false).max() < 0 && reds(true).min() > 0)
        assertEquals(reds(false).size, reds(true).size)
    }

    @Test
    fun `what the app sees is what the widget shows, once there is all of it`() {
        val view = BuddyView(hatched = true, buddy = Buddy(name = "Wauvimi", mood = BuddyMood(mood = "delighted")))
        val seen = BuddyState(available = true, view = view, sheet = sheet("a"), egg = sheet("e"), meadow = meadow)
        assertEquals(still, stillOf(seen, now))
        assertTrue(stillOf(seen, now)!!.drawn)
        assertNull(stillOf(BuddyState(), now))
        assertNull(stillOf(seen.copy(sheet = null), now))
        assertNull(stillOf(seen.copy(meadow = null), now))
        assertEquals(BuddyStill(now, none = true), stillOf(BuddyState(available = false), now))
        val egg = stillOf(seen.copy(view = BuddyView(canHatch = true), sheet = null), now)!!
        assertEquals("e", egg.sheet!!.key)
        assertTrue(egg.drawn && egg.name.isEmpty())
        assertFalse(BuddyStill().drawn)
        assertFalse(still.copy(meadow = BuddyMeadow()).drawn)
    }

    // ------------------------------------------------------- asking the server

    private val asked = mutableListOf<String>()
    private var answer = """{"family":"f","hatched":true,"buddy":{"name":"Wauvimi","stage":"grown","mood":{"mood":"delighted"}},"sheets":{"buddy":"a","peek":"p","meadow":"day"}}"""
    private var broken = false
    private val client = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" },
        transport = MockTransport("test-token") { r ->
            asked += r.url.encodedPath + r.url.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
            when {
                r.url.encodedPath != "/v1/buddy/sheet" -> if (answer.isEmpty()) respond("""{"error":"not found"}""", HttpStatusCode.NotFound) else respond(answer)
                broken -> respond("""{"error":"no"}""", HttpStatusCode.InternalServerError)
                "of=meadow" in r.url.encodedQuery -> respond(Json.encodeToString(meadow))
                "of=egg" in r.url.encodedQuery -> respond(Json.encodeToString(sheet("e")))
                else -> respond(Json.encodeToString(sheet("a")))
            }
        },
    )

    @Test
    fun `a look at the buddy is no visit, and fetches a picture once`() = runBlocking {
        assertEquals(still, lookAtBuddy(client, null, now))
        assertEquals(listOf("/v1/buddy", "/v1/buddy/sheet?of=buddy", "/v1/buddy/sheet?of=meadow"), asked)
        asked.clear()
        answer = answer.replace("delighted", "tired")
        assertEquals(still.copy(at = now + 1, mood = "tired"), lookAtBuddy(client, still, now + 1))
        assertEquals("nothing about its picture is new", listOf("/v1/buddy"), asked)
        asked.clear()
        answer = answer.replace(""""sheets"""", """"outing":{"seq":1,"to":"woods","phase":"there","does":"look","right":true},"sheets"""")
        assertEquals("in the woods" to true, lookAtBuddy(client, still, now).let { it.place to it.right })
        asked.clear()
        lookAtBuddy(client, still.copy(meadow = meadow.copy(key = "night")), now)
        assertEquals(listOf("/v1/buddy", "/v1/buddy/sheet?of=meadow"), asked)
    }

    @Test
    fun `an egg, no buddy, and no answer`() = runBlocking {
        answer = """{"family":"f","canHatch":true,"sheets":{"egg":"e","meadow":"day"}}"""
        assertEquals(BuddyStill(now, sheet = sheet("e"), meadow = meadow), lookAtBuddy(client, still, now))
        answer = ""
        assertEquals(BuddyStill(now, none = true), lookAtBuddy(client, still, now))
        answer = """{"family":"f","sheets":{}}"""
        assertEquals(BuddyStill(now, none = true), lookAtBuddy(client, still, now))
        // One half of an answer is none: what was seen last stays.
        broken = true
        answer = """{"family":"f","hatched":true,"buddy":{"name":"Else","stage":"grown"},"sheets":{"buddy":"b","meadow":"day"}}"""
        assertNotNull(runCatching { lookAtBuddy(client, still, now) }.exceptionOrNull())
    }

    // ------------------------------------------------------------ keeping it

    private fun inFolder(test: suspend (File) -> Unit) = runBlocking {
        val dir = File.createTempFile("buddy", "still").let { it.delete(); it.mkdirs(); it }
        try { test(dir) } finally { dir.deleteRecursively() }
    }

    @Test
    fun `a look at a server the app has left meanwhile keeps nothing`() = inFolder { dir ->
        val stills = BuddyStills(File(dir, "a.json"))
        var server = "http://one" to "t"
        // Nobody signed in, nobody asked.
        stills.look({ "http://one" to "" }, now) { _, _ -> error("asked without a token") }
        assertNull(stills.last.value)
        stills.look({ server }, now) { base, token -> assertEquals(server, base to token); client }
        assertEquals(still, stills.last.value)
        // It answers, and it fails, after the app has moved and has kept what the next one said.
        val next = BuddyStill(now, name = "Else", mood = "calm", sheet = sheet("z"), meadow = meadow)
        for (fails in listOf(false, true)) {
            broken = fails
            server = "http://one" to "t"
            stills.look({ server }, now + 5) { _, _ -> server = "http://two" to "t"; runBlocking { stills.keep(next) }; client }
            assertEquals(next, stills.last.value)
        }
    }

    @Test
    fun `a look that fails leaves what the app has seen meanwhile`() = inFolder { dir ->
        val stills = BuddyStills(File(dir, "a.json"))
        broken = true
        answer = answer.replace("\"a\"", "\"b\"")
        stills.look({ "http://one" to "t" }, now) { _, _ -> client }
        assertEquals("it was asked, and has not answered yet", BuddyStill(), stills.last.value)
        stills.keep(still)
        val newer = still.copy(mood = "tired")
        stills.look({ "http://one" to "t" }, now) { _, _ -> runBlocking { stills.keep(newer) }; client }
        assertEquals(newer, stills.last.value)
    }

    @Test
    fun `every widget hears of a change while its last update is still there`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val widgets = File(root, "app/src/main/kotlin/com/silencelen/huginn/widget").listFiles()!!.map { it.name to it.readText() }.filter { ": GlanceAppWidget()" in it.second }
        assertTrue("${widgets.map { it.first }}", widgets.size >= 3)
        for ((name, source) in widgets) {
            // An update within some 45 seconds of the last one does not run provideGlance again: what is read there, and
            // not collected in its content, stays as it was.
            val reads = source.substringAfter("override suspend fun provideGlance").substringBefore("provideContent {")
            val content = source.substringAfter("provideContent {").substringBefore("\n    }")
            if (".first()" in reads || ".load()" in reads) assertTrue("$name reads its data once", "collectAsState(" in content)
        }
    }

    @Test
    fun `what was seen last is there again after the app was gone`() = runBlocking {
        val dir = File.createTempFile("buddy", "still").let { it.delete(); it.mkdirs(); it }
        try {
            val file = File(dir, "buddy-still.json")
            val stills = BuddyStills(file)
            assertNull(stills.load())
            stills.keep(still)
            assertEquals(still, stills.last.value)
            val later = BuddyStills(file)
            assertNull("not before it is asked for", later.last.value)
            assertEquals(still, later.load())
            assertEquals(still, later.last.value)
            assertEquals(listOf("buddy-still.json"), dir.list()!!.toList())
            // Half a file, from a phone that lost its power, is nothing.
            file.writeText(file.readText().dropLast(20))
            assertNull(BuddyStills(file).load())
            later.forget()
            assertNull(later.last.value)
            assertFalse(file.exists())
            // Where it cannot be written, it is there for as long as the app is.
            val nowhere = BuddyStills(File(dir, "no/such/folder.json"))
            nowhere.keep(still)
            assertEquals(still, nowhere.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    private val petted = listOf(listOf(0.0, 160.0), listOf(1.0, 160.0), listOf(0.0, 320.0))
    private fun stroked() = sheet("a").let { s -> s.copy(palette = s.palette + ("h" to "#ff5a6e"), frames = s.frames + listOf(List(32) { "h".repeat(32) }), clips = s.clips + ("petted" to petted)) }

    @Test
    fun `it is glad where it is there itself, and looks so`() {
        val it = still.copy(sheet = stroked())
        assertEquals(3, it.glad.size)
        assertEquals("a server that has no such picture", 0, still.glad.size)
        assertEquals("an egg", 0, it.copy(name = "").glad.size)
        assertEquals("its sign", 0, it.copy(away = true).glad.size)
        val f = fill(180, 180)
        val (w, h) = (180 * 2.625f).roundToInt() to (180 * 2.625f).roundToInt()
        fun inks(glad: Int?) = it.picture(f, w, h, glad).argb.toSet()
        assertTrue(argbOf("#d89a5e") in inks(null) && argbOf("#ff5a6e") !in inks(null))
        assertTrue(argbOf("#ff5a6e") in inks(1) && argbOf("#d89a5e") !in inks(1))
        assertEquals(inks(null), inks(0))
    }

    @Test
    fun `what one more tap does stands where it says how it feels, and the picture stays as it was`() {
        for (wide in listOf(160, 180, 250, 360)) {
            val usual = fill(wide, 180)
            val says = AGAIN.map { fill(wide, 180, words = listOf("Wauvimi", it)) }.firstOrNull { it.words.size == 2 }
            assertNotNull("there is room for it at $wide dp", says)
            assertEquals("$wide", usual.pixel to usual.cut, says!!.pixel to says.cut)
        }
    }

    @Test
    fun `whether it is on a journey is known here too`() {
        fun seen(pose: String) = stillOf(BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Wauvimi", mood = BuddyMood(pose = pose, mood = "content"))), sheet = stroked(), meadow = meadow), now)!!
        assertTrue(seen("away").away && seen("away").glad.isEmpty())
        assertTrue(!seen("asleep").away && seen("asleep").glad.isNotEmpty())
    }
}
