package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddySheetKeys
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.notify.BuddySign
import com.silencelen.huginn.notify.BuddySigns
import com.silencelen.huginn.notify.NoticeTurns
import com.silencelen.huginn.notify.WaitingNotice
import com.silencelen.huginn.notify.WaitingNotices
import com.silencelen.huginn.wall.Lands
import com.silencelen.huginn.widget.Kept
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The buddy with its sign, for the notices that a session waits: when the server is asked for it, and which notice has which picture. */
@OptIn(ExperimentalCoroutinesApi::class)
class BuddySignsTest {
    private val time = TestCoroutineScheduler()
    private val thread = StandardTestDispatcher(time)
    private val scope = CoroutineScope(thread)
    private val dir = File.createTempFile("buddy", "signs").let { it.delete(); it.mkdirs(); it }
    private val file = File(dir, "sign.json")
    @After fun end() { scope.cancel(); dir.deleteRecursively() }

    // --------------------------------------------------------------- a server

    private val asked = CopyOnWriteArrayList<String>()
    /** So many wait there, by its sign. Null: it holds up none. */
    @Volatile private var sign: Int? = 1
    /** What it wears: another picture with the same number. */
    @Volatile private var hat = ""
    /** 200, or what it answers instead. */
    @Volatile private var answers = 200
    @Volatile private var egg = false
    @Volatile private var holds: CompletableDeferred<Unit>? = null

    private fun key() = "sign-$sign$hat"
    private fun sheet() = BuddySheet(key = key(), size = 32, palette = mapOf("b" to "#d89a5e"), frames = List(2) { List(32) { y -> if (y in 3..30) ".${"b".repeat(30)}." else ".".repeat(32) } }, clips = mapOf("now" to listOf(listOf(0.0, 620.0), listOf(1.0, 120.0))))
    private fun client(base: String, token: String) = HuginnClient(
        baseUrlProvider = { base }, tokenProvider = { token }, workDispatcher = thread,
        transport = OrderedTransport(thread, token) { r ->
            asked += r.url.parameters["of"] ?: (r.url.encodedPath + if (r.url.parameters["client"] == null) "" else " AS A VISIT")
            holds?.await()
            when {
                answers != 200 -> respond("""{"error":"no"}""", HttpStatusCode.fromValue(answers))
                r.url.encodedPath == "/v1/buddy" -> respond(Json.encodeToString(BuddyView(family = "f", hatched = !egg, buddy = if (egg) null else Buddy(name = "Wauvimi", mood = BuddyMood(pose = "waiting", mood = "waiting", sign = sign)), sheets = BuddySheetKeys(buddy = if (egg) null else key(), egg = "e1"))))
                else -> respond(Json.encodeToString(sheet()))
            }
        },
    )

    // ------------------------------------------------------------- the phone

    /** What is up, by its place, as the system has it. What it was told to change for the buddy, and for which it made a sound. */
    private val up = LinkedHashMap<Int, WaitingNotice>()
    private val dressed = ArrayList<Pair<Int, String>>()
    private val rang = ArrayList<Int>()
    private var locked = true

    /** So long after it was told something the system does it, and until then it lists what was there before. */
    private var late = 0L
    private val told = ArrayDeque<Pair<Long, () -> Unit>>()
    private fun tells(what: () -> Unit) { told += time.currentTime + late to what }
    private fun listed(): Collection<WaitingNotice> { while (told.isNotEmpty() && told.first().first <= time.currentTime) told.removeFirst().second(); return up.values }

    /** Whatever the app does at a session's place is known here at once. */
    private val turns = NoticeTurns()
    private var made = 0L
    private fun puts(id: Int, sign: BuddySign) { val one = WaitingNotice(id, ++made, sign.key, sign.number); turns.gives(id, one.made) { tells { up[id] = one; rang += id } } }
    private fun takesDown(id: Int) = turns.gives(id, null) { tells { up.remove(id) } }

    /** What happens on the phone in the last moment before the buddy goes into one of them. */
    private var meanwhile: () -> Unit = {}
    private val notices = object : WaitingNotices {
        override fun up() = listed().filter { turns.stays(it.id, it.made) }.reversed()
        override fun dress(one: WaitingNotice, sign: BuddySign?): Boolean {
            meanwhile()
            return turns.changes(one.id, one.made, isUp = { one in up() }) {
                dressed += one.id to sign?.key.orEmpty()
                // One that is there makes no sound again.
                tells { if (one.id !in up) rang += one.id; up[one.id] = one.copy(wears = sign?.key.orEmpty(), number = sign?.number ?: 0) }
            }
        }
        override fun onLocked() = locked && up().isNotEmpty()
    }
    private val server = MutableStateFlow("http://one" to "secret-one")
    private val shows = MutableStateFlow(true)
    private val heard = MutableStateFlow(emptySet<String>())
    private lateinit var kept: Kept<BuddySign>
    private var signs = made()
    private fun made() = BuddySigns(Kept(file, BuddySign.serializer()).also { kept = it }, server, shows, heard, notices, scope, now = { 1_000_000 + time.currentTime }, client = ::client)

    /** Whether somebody is at the file just now. That takes the disk's own time, and the clock stands meanwhile: nobody is late over it. */
    private fun atTheFile() = (Kept::class.java.getDeclaredField("turn").apply { isAccessible = true }.get(kept) as Mutex).isLocked

    /** Whoever is at something has done that, or waits for [holds]. What is asked is answered in no time here, and a file is not. */
    private fun settled() {
        val end = System.nanoTime() + 60_000_000_000
        fun done(): Boolean { time.runCurrent(); return scope.coroutineContext.job.children.none { it.isActive } || holds?.isCompleted == false && asked.isNotEmpty() }
        while (!done()) {
            check(System.nanoTime() < end) { "not done within a minute. Asked: $asked" }
            Thread.sleep(1)
            if (!done() && !atTheFile()) time.advanceTimeBy(50)
        }
    }
    private fun whatIsAsked(during: () -> Unit): List<String> { settled(); asked.clear(); during(); settled(); return asked.toList() }
    /** So much time goes by, whatever anybody is at. */
    private fun passes(ms: Long) { val end = time.currentTime + ms; while (time.currentTime < end) { Thread.sleep(1); if (!atTheFile()) time.advanceTimeBy(minOf(50, end - time.currentTime)); time.runCurrent() } }

    /**
     * These wait now, by what the app hears: a notice goes out for each that is new, and those of the others come down.
     *
     * @param hatched null: by a push, which says nothing of the buddy @param looks what the server says with it of how the buddy looks
     */
    private fun hears(vararg waiting: String, hatched: Boolean? = true, looks: String? = if (hatched == true) key() else null) {
        val now = waiting.toSet()
        for (gone in heard.value - now) takesDown(gone.hashCode())
        val wears = says { signs.wears(now.size, hatched) }
        if (wears != null) for (one in now - heard.value) puts(one.hashCode(), wears)
        heard.value = now
        signs.follow(now, hatched, looks)
    }
    private fun raised(there: BuddySheet? = null): BuddySheet? = says { signs.raised(there) }
    /** What it says, while no time goes by. */
    private fun <T> says(what: suspend () -> T): T {
        val said = scope.async { what() }
        while (!said.isCompleted) { time.runCurrent(); Thread.yield() }
        return said.getCompleted()
    }
    /** What goes into a notice that one session waits. */
    private fun wears(hatched: Boolean?): BuddySign? = says { signs.wears(1, hatched) }
    private fun wearing() = listed().map { it.wears }

    // --------------------------------------------------------------- the tests

    @Test
    fun `a notice goes out at once, and has the picture as soon as that is here`() {
        holds = CompletableDeferred()
        hears("a"); settled()
        assertEquals("it does not wait for that", listOf("") to listOf("/v1/buddy"), wearing() to asked.toList())
        holds!!.complete(Unit); settled()
        assertEquals(listOf("sign-1") to listOf("/v1/buddy", "buddy"), wearing() to asked.toList())
        // The next one that is alone has it from the first moment on.
        hears(); settled()
        assertEquals("and nobody is asked for that", emptyList<String>(), whatIsAsked { hears("b"); assertEquals(listOf("sign-1"), wearing()) })
        assertEquals("nor is it touched again", 1, dressed.size)
        // Also after the app was gone meanwhile.
        hears(); settled()
        signs = made()
        assertEquals(emptyList<String>(), whatIsAsked { hears("c"); assertEquals(listOf("sign-1"), wearing()) })
    }

    @Test
    fun `one that the system puts up only a moment later has it as well`() {
        late = 400
        hears("a"); settled()
        assertEquals("the only one there is", listOf("sign-1"), wearing())
        sign = 2
        hears("a", "b"); settled()
        assertEquals("and one beside another that is up already", listOf("sign-2", "sign-2"), wearing())
        assertEquals("each is touched once for it", 3, dressed.size)
    }

    @Test
    fun `where several wait each of them says so, and with every other number there is one question`() {
        assertEquals(listOf("/v1/buddy", "buddy"), whatIsAsked { hears("a") })
        sign = 2
        assertEquals(listOf("/v1/buddy", "buddy"), whatIsAsked { hears("a", "b") })
        assertEquals(listOf("sign-2", "sign-2"), wearing())
        sign = 1
        assertEquals(listOf("/v1/buddy", "buddy"), whatIsAsked { hears("b") })
        assertEquals("one was answered", listOf("sign-1"), wearing())
        assertEquals("however often the app hears of the same", emptyList<String>(), whatIsAsked { repeat(50) { hears("b"); settled() } })
        assertEquals("nor on a timer", emptyList<String>(), whatIsAsked { time.advanceTimeBy(24 * 3_600_000L) })
        assertEquals("nor the next day, as long as it looks the same", emptyList<String>(), whatIsAsked { hears("b") })
        // A push does not say how it looks.
        assertEquals("then it is asked for once", listOf("/v1/buddy"), whatIsAsked { hears("b", hatched = null) })
        assertEquals(emptyList<String>(), whatIsAsked { repeat(50) { hears("b", hatched = null); settled() } })
    }

    @Test
    fun `a notice is changed for another number and for nothing else, and once for each`() {
        sign = 5
        hears("a", "b", "c", "d", "e"); settled()
        assertEquals("as they came none was here", 5, dressed.size)
        dressed.clear(); sign = 6
        hears("a", "b", "c", "d", "e", "f"); settled()
        assertEquals("one more, and each says so", List(6) { 1 }, dressed.groupingBy { it.first }.eachCount().values.toList())
        assertEquals(List(6) { "sign-6" }, wearing())
        dressed.clear(); sign = 5
        hears("a", "b", "c", "d", "e"); settled()
        assertEquals("one is answered", 5, dressed.size)
        dressed.clear(); hat = "-hat"
        passes(BuddySigns.AGAIN_MS)
        assertEquals(listOf("/v1/buddy", "buddy"), whatIsAsked { hears("a", "b", "c", "d", "e") })
        assertEquals("what it has put on is no reason", emptyList<Any>(), dressed)
        assertEquals("at the glass it has that on", "sign-5-hat", raised()?.key)
        sign = 1
        hears("a"); settled(); hears(); settled()
        assertEquals("and in the next notice", listOf("sign-1-hat"), run { hears("g"); wearing() })
    }

    @Test
    fun `one that was answered and asks again is counted, however soon that is`() {
        for ((k, ms) in listOf(0L, 100, 300, 700, 1_000, 1_500, 2_200, 3_000, 5_000).withIndex()) {
            hears(); settled()
            val all = Array(3) { "$k-$it" }
            sign = 3; hears(*all); settled()
            assertEquals(List(3) { "sign-3" }, wearing())
            sign = 2; hears(all[1], all[2])
            passes(ms)
            sign = 3; hears(*all); settled()
            assertEquals("$ms ms later", List(3) { "sign-3" }, wearing())
            assertEquals("$ms ms later at the glass", "sign-3", raised()?.key)
        }
    }

    @Test
    fun `one that sleeps or is gone while the same ones wait does not stay in their notices, nor at the glass`() {
        sign = 2
        hears("a", "b"); settled()
        assertEquals(listOf("sign-2", "sign-2"), wearing())
        assertEquals("nobody is asked whether there is one", emptyList<String>(), whatIsAsked { hears("a", "b", hatched = false) })
        assertEquals("the server has none any more", listOf("", ""), wearing())
        assertNull(raised())
        hears("a", "b"); settled()
        assertEquals("it has one again", listOf("sign-2", "sign-2"), wearing())
        sign = null; passes(BuddySigns.AGAIN_MS)
        hears("a", "b"); settled()
        assertEquals("it sleeps", listOf("", ""), wearing())
        assertNull(raised())
        assertEquals("and while it does nobody asks again", emptyList<String>(), whatIsAsked { repeat(20) { passes(BuddySigns.AGAIN_MS); hears("a", "b"); settled() } })
        sign = 2
        hears("a", "b"); settled()
        assertEquals("it is up again", listOf("sign-2", "sign-2"), wearing())
        assertEquals("sign-2", raised()?.key)
    }

    @Test
    fun `a server that says the same of its looks again and again is asked once for that`() {
        hears("a"); settled()
        hat = "-hat"; passes(BuddySigns.AGAIN_MS)
        // What a phone hears behind a hold is how it was when that began.
        assertEquals(listOf("/v1/buddy", "buddy"), whatIsAsked { hears("a", looks = "sign-1-scarf") })
        assertEquals(emptyList<String>(), whatIsAsked { repeat(20) { passes(BuddySigns.AGAIN_MS); hears("a", looks = "sign-1-scarf"); settled() } })
    }

    @Test
    fun `from ten on its sign is the same`() {
        sign = 10
        val ten = Array(10) { "s$it" }
        hears(*ten); settled()
        assertEquals(List(10) { "sign-10" }, wearing())
        sign = 11
        assertEquals(emptyList<String>(), whatIsAsked { hears(*ten, "s10") })
        assertEquals(List(11) { "sign-10" }, wearing())
    }

    @Test
    fun `one that has been swiped away meanwhile does not come back`() {
        holds = CompletableDeferred()
        sign = 2
        hears("a", "b"); settled()
        up.remove("a".hashCode())
        holds!!.complete(Unit); settled()
        assertEquals(mapOf("b".hashCode() to "sign-2"), up.mapValues { it.value.wears })
        assertEquals(listOf("b".hashCode()), dressed.map { it.first })
        up.clear()
        assertEquals("with none of them up nobody is asked", emptyList<String>(), whatIsAsked { sign = 1; hears("b") })
        // Nor one that is swiped away after somebody has looked what is up.
        sign = 3; hears(); settled()
        holds = CompletableDeferred(); asked.clear()
        hears("c", "d", "e"); settled(); rang.clear()
        var swiped = false
        meanwhile = { swiped = up.remove("c".hashCode()) != null || swiped }
        holds!!.complete(Unit); settled()
        assertTrue("it was up until then", swiped)
        assertEquals(mapOf("d".hashCode() to "sign-3", "e".hashCode() to "sign-3"), up.mapValues { it.value.wears })
        assertEquals("and nothing rings", emptyList<Any>(), rang)
    }

    @Test
    fun `one that was answered while the system is slow is gone, and the question after it is the one that is up`() {
        late = 300; sign = 2; holds = CompletableDeferred()
        hears("a", "b"); settled(); listed(); rang.clear()
        // Answered on this phone, which still lists it. In this moment the picture is here.
        takesDown("a".hashCode())
        holds!!.complete(Unit); settled()
        assertEquals(mapOf("b".hashCode() to "sign-2"), up.mapValues { it.value.wears })
        assertEquals("nothing rings again", emptyList<Any>(), rang)
        // The next question is there before the picture for the last one, and is not in the list yet either.
        sign = 1; hears("b"); settled()
        sign = 2; holds = CompletableDeferred(); asked.clear()
        hears("a", "b"); settled(); passes(late); listed(); rang.clear()
        puts("a".hashCode(), BuddySign()); val next = made
        holds!!.complete(Unit); settled()
        assertEquals("the next question stays", next, up["a".hashCode()]?.made)
        assertEquals("it rings once", listOf("a".hashCode()), rang)
        assertEquals("and has it as well", listOf("sign-2", "sign-2"), wearing())
    }

    @Test
    fun `without a buddy, and with one that is hidden here, there is nothing in a notice and nobody is asked`() {
        assertNull(wears(hatched = false))
        assertEquals(emptyList<String>(), whatIsAsked { hears("a", hatched = false) })
        hears(); settled()
        shows.value = false
        assertNull(wears(hatched = true))
        assertNull(wears(hatched = null))
        up[1] = WaitingNotice(1, 99, "sign-1", 1)
        assertEquals(emptyList<String>(), whatIsAsked { hears("b") })
        assertEquals("one that was there before that goes", "", up[1]?.wears)
    }

    @Test
    fun `once it is hidden here, or nobody is signed in, it is gone from the notices that are up as well`() {
        for ((how, leaves) in listOf<Pair<String, () -> Unit>>("hidden" to { shows.value = false }, "signed out" to { server.value = "http://one" to "" })) {
            hears(); settled()
            hears("a"); settled()
            assertEquals(how, listOf("sign-1"), wearing())
            val open = scope.launch { signs.leaves() }
            time.runCurrent()
            assertEquals("$how: as long as neither is so it stays", listOf("sign-1"), wearing())
            leaves()
            val end = System.nanoTime() + 20_000_000_000
            while (wearing() != listOf("") && System.nanoTime() < end) { time.advanceTimeBy(50); time.runCurrent(); Thread.yield() }
            assertEquals(how, listOf(""), wearing())
            open.cancel(); settled()
            shows.value = true; server.value = "http://one" to "secret-one"
            hears("a"); settled()
            assertEquals("$how: with the next word of what waits it is back", listOf("sign-1"), wearing())
        }
    }

    @Test
    fun `a server without a buddy is asked once, and a notice is as it was from then on`() {
        for ((n, none) in listOf<() -> Unit>({ answers = 404 }, { answers = 200; egg = true }).withIndex()) {
            none(); server.value = "http://$n" to "secret-$n"
            assertEquals(listOf("/v1/buddy"), whatIsAsked { hears("a", hatched = null) })
            assertEquals(listOf(""), wearing())
            assertNull("nothing is in the next one", wears(hatched = null))
            hears(); settled()
            // Nor after the app has heard from the server itself that there is none.
            assertEquals(emptyList<String>(), whatIsAsked { hears("b", hatched = null); settled(); hears("b", hatched = false); settled(); hears("b", "c", hatched = null) })
            assertNull(wears(hatched = null))
            hears(); settled()
        }
        egg = false
        assertNotNull("until the app hears that one has hatched", wears(hatched = true))
        assertEquals(listOf("/v1/buddy", "buddy"), whatIsAsked { hears("b") })
        assertEquals(listOf("sign-1"), wearing())
    }

    @Test
    fun `without the server a notice is what it is, and has no number that is wrong`() {
        hears("a"); settled()
        assertEquals(listOf("sign-1"), wearing())
        answers = 503; sign = 2
        hears("a", "b"); settled()
        assertEquals(listOf("", ""), wearing())
        assertTrue("it is not asked again and again", whatIsAsked { repeat(20) { hears("a", "b"); settled() } }.size <= 2)
        answers = 200
        time.advanceTimeBy(BuddySigns.AGAIN_MS)
        hears("a", "b"); settled()
        assertEquals(listOf("sign-2", "sign-2"), wearing())
    }

    @Test
    fun `a buddy that holds up another number is asked once more a moment later`() {
        sign = 3
        hears("a", "b")
        scope.launch { delay(1_000); sign = 2 }
        settled()
        assertEquals(listOf("sign-2", "sign-2"), wearing())
        assertEquals("and a picture that is not right is not fetched", listOf("/v1/buddy", "/v1/buddy", "buddy"), asked.toList())
    }

    @Test
    fun `and so is one that holds up none yet`() {
        sign = null
        hears("a")
        scope.launch { delay(1_000); sign = 1 }
        settled()
        assertEquals(listOf("sign-1"), wearing())
        assertEquals("sign-1", raised()?.key)
        assertEquals(listOf("/v1/buddy", "/v1/buddy", "buddy"), asked.toList())
    }

    @Test
    fun `one that sleeps or is away holds up no sign, and there is none on the notices`() {
        hears("a"); settled()
        sign = null
        assertEquals("asked for once more, and that is all", listOf("/v1/buddy", "/v1/buddy"), whatIsAsked { hears("a", "b") })
        assertEquals(listOf("", ""), wearing())
        assertNull(raised())
    }

    @Test
    fun `the buddy of one server is not on the notices of another, and signed out nothing of it is kept`() {
        hears("a"); settled()
        hears(); settled()
        server.value = "http://two" to "secret-two"
        assertEquals("", wears(hatched = true)!!.key)
        server.value = "http://one" to "secret-one"
        assertEquals("sign-1", wears(hatched = true)!!.key)
        assertFalse("whose it is says nothing of the token", "secret" in file.readText())
        assertTrue(Lands.markOf("secret-one") in file.readText())
        val open = scope.launch { signs.leaves() }
        server.value = "http://one" to ""
        val end = System.nanoTime() + 20_000_000_000
        while (file.exists() && System.nanoTime() < end) { time.runCurrent(); Thread.yield() }
        assertFalse(file.exists())
        open.cancel()
    }

    @Test
    fun `it comes to the glass only while such a notice is on the locked screen, and with the right number`() {
        assertNull(raised())
        hears("a"); settled()
        assertEquals("sign-1", raised()?.key)
        assertEquals("nobody is asked for that", emptyList<String>(), whatIsAsked { repeat(100) { raised() } })
        locked = false
        assertNull("the phone shows no notices there", raised())
        locked = true; shows.value = false
        assertNull("the buddy is hidden", raised())
        shows.value = true; heard.value = setOf("a", "b")
        assertNull("two wait, and its sign says one", raised())
        heard.value = setOf("a"); server.value = "http://two" to "secret-two"
        assertNull("another server's", raised())
        server.value = "http://one" to "secret-one"; up.clear()
        assertNull("it was swiped away", raised())
    }

    @Test
    fun `while one more begins to wait the one at the glass stays there until the new number is here`() {
        hears("a"); settled()
        val there = raised()
        sign = 2; holds = CompletableDeferred(); asked.clear()
        hears("a", "b"); settled()
        assertNull("nobody is brought there with a number that is wrong", raised())
        assertSame(there, raised(there))
        locked = false; assertNull("there is no notice there any more", raised(there)); locked = true
        holds!!.complete(Unit); settled()
        assertEquals("sign-2", raised(there)?.key)
        // Without an answer it does not stay there for good.
        answers = 503; sign = 3
        hears("a", "b", "c"); settled()
        assertNull(raised(there))
    }

    @Test
    fun `its picture is the buddy with its sign and nothing behind it`() {
        val one = BuddySign(at = 1, of = "x", many = 1, sheet = sheet()).picture()!!
        assertEquals(204 to 204, one.wide to one.tall)
        assertEquals("nothing around it", listOf(0, 0, 0), listOf(one.argb.first(), one.argb.last(), one.argb[100]))
        assertEquals(0xFFD89A5E.toInt(), one.argb[100 * 204 + 100])
        assertNull(BuddySign(many = 1, sheet = BuddySheet()).picture())
        assertNull(BuddySign().picture())
    }
}
