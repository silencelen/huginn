package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddySheetKeys
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenHuginn
import com.silencelen.huginn.data.GardenKeys
import com.silencelen.huginn.data.GardenLamp
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenSunset
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.wall.LandEvening
import com.silencelen.huginn.wall.LandHours
import com.silencelen.huginn.wall.LandLight
import com.silencelen.huginn.wall.LandPicture
import com.silencelen.huginn.wall.LandShown
import com.silencelen.huginn.wall.LandStill
import com.silencelen.huginn.wall.Lands
import com.silencelen.huginn.widget.Kept
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The evening of the land behind the screens: it goes by the sun where its server is, with a client that counts and a clock that goes only as far as it is told to. */
@OptIn(ExperimentalCoroutinesApi::class)
class LandEveningTest {
    private val time = TestCoroutineScheduler()
    private val scope = CoroutineScope(StandardTestDispatcher(time))
    private val dir = File.createTempFile("land", "evening").let { it.delete(); it.mkdirs(); it }
    @After fun end() { scope.cancel(); dir.deleteRecursively() }

    /** Four in the afternoon when a test begins. The first day begins at 0. */
    private val began = 16 * HOUR
    private fun clock() = began + time.currentTime
    /** So much later it is where the phone is than where its server is. */
    private var zone = 0L
    private fun minuteOf(at: Long) = ((at + zone) / MINUTE % (24 * 60)).toInt()

    // --------------------------------------------------------------- a server

    private val asked = CopyOnWriteArrayList<String>()
    /** The sun goes down there: the sky turns red at half past five, and it is dark at six. */
    @Volatile private var red = 17 * HOUR + 30 * MINUTE
    private val dark get() = red + 30 * MINUTE
    @Volatile private var weather: String? = null
    @Volatile private var raven: GardenHuginn? = null
    @Volatile private var away = false
    /** The garden is asked a moment before the sky turns red, and its picture a moment after that. */
    @Volatile private var between = false

    private fun light(): LandLight = (clock() % DAY).let { if (it >= dark || it < 7 * HOUR) LandLight.NIGHT else if (it >= red && weather == null) LandLight.DUSK else LandLight.DAY }
    private fun view() = BuddyView(
        family = "f", hatched = true, buddy = Buddy(name = "Wauvimi", mood = BuddyMood(pose = "idle", mood = "content")),
        sheets = BuddySheetKeys(buddy = "b1", meadow = "m-${light()}-$weather-${raven?.takeIf { !it.now }?.day}"),
    )
    private fun garden() = Garden(
        sheets = GardenKeys(garden = "g-${light()}-$weather"), huginn = raven,
        sunset = if (light() == LandLight.DUSK && !between) GardenSunset(from = red - clock() % DAY, to = dark - clock() % DAY) else null,
    )
    private fun land() = GardenPicture(
        key = garden().sheets.garden, night = light() == LandLight.NIGHT, dusk = light() == LandLight.DUSK, weather = weather, wide = 2000, tall = 300, line = 210, stand = listOf(400, 240), flies = 90,
        palette = mapOf("s" to "#5cabe4", "g" to "#83bf62"), rows = List(300) { (if (it < 210) "s" else "g").repeat(2000) },
    )
    private fun sheet(key: String) = BuddySheet(
        key = key, size = 16, palette = mapOf("b" to "#d89a5e"), frames = List(2) { List(16) { "b".repeat(16) } }, clips = mapOf("now" to listOf(listOf(0.0, 800.0), listOf(1.0, 120.0)), "flies" to listOf(listOf(1.0, 90.0))), foot = listOf(8, 15),
    )
    private fun client(base: String, token: String) = HuginnClient(
        baseUrlProvider = { base }, tokenProvider = { token },
        transport = mockTransport(token) { r ->
            val of = r.url.parameters["of"]
            asked += of ?: r.url.encodedPath
            when {
                away -> respond("""{"error":"no"}""", HttpStatusCode.ServiceUnavailable)
                r.url.encodedPath == "/v1/buddy" -> respond(Json.encodeToString(view()))
                r.url.encodedPath == "/v1/garden" -> respond(Json.encodeToString(garden()))
                of == "garden" -> respond(Json.encodeToString(land()))
                else -> respond(Json.encodeToString(sheet(when (of) { "huginn" -> raven!!.sheet; "huginn-lamp" -> raven!!.lamp.sheet; else -> "b1" })))
            }
        },
    )

    // ------------------------------------------------------------- the phone

    private val kept = Kept(File(dir, "land.json"), LandStill.serializer())
    private val lands = Lands(kept, MutableStateFlow("http://one" to "secret"), scope, now = ::clock, minuteOf = ::minuteOf, client = ::client)
    private val shown: LandShown get() = lands.shows.value
    private var seen: Job? = null
    // As the wallpaper itself does: what was seen last is read before anybody sees it.
    init { lands.load(); settled() }

    private fun comes(ms: Long = Lands.PASSING_MS) { seen = scope.launch { lands.follow() }; pass(ms) }
    private fun goes() { seen!!.cancel(); time.runCurrent() }
    /** Whatever was asked has been answered: the client has threads of its own. */
    private fun settled() {
        val end = System.nanoTime() + 60_000_000_000
        while (true) {
            time.runCurrent()
            if (scope.coroutineContext.job.children.count { it.isActive } <= (if (seen?.isActive == true) 1 else 0)) return
            check(System.nanoTime() < end) { "no answer within a minute. Asked: $asked" }
            Thread.yield()
        }
    }
    private fun pass(ms: Long) { val end = time.currentTime + ms; settled(); while (time.currentTime < end) { time.advanceTimeBy(minOf(30_000, end - time.currentTime)); settled() } }
    private fun passTo(at: Long) = pass(at - clock())
    private fun whatIsAsked(during: () -> Unit): List<String> { settled(); asked.clear(); during(); settled(); return asked.toList() }
    private fun key() = shown.picture?.land?.key

    // --------------------------------------------------------------- the hours

    private fun hours(red: Int? = null, dark: Int = 0) = LandHours(red?.let { LandEvening(it * MINUTE, dark * MINUTE) }, ::minuteOf)
    private fun at(hour: Int, minute: Int = 0) = hour * HOUR + minute * MINUTE
    private fun LandHours.changes() = (0 until 24 * 60).filter { stretchOf(it * MINUTE) != stretchOf((it + 24 * 60 - 1) % (24 * 60) * MINUTE) }.map { "${it / 60}:${"%02d".format(it % 60)}" }

    @Test
    fun `without a sun the light changes at fixed hours, and with one as that goes down`() {
        assertEquals(listOf("5:01", "9:01", "21:01", "23:01"), hours().changes())
        assertEquals("a minute after it is dark, and a few after the sky is red: tomorrow that is later", listOf("5:01", "9:01", "17:34", "18:01"), hours(17 * 60 + 30, 18 * 60).changes())
        assertEquals("a sunset that is none is not gone by", hours().changes(), hours(23 * 60, 30).changes())
        val sun = hours(17 * 60 + 30, 18 * 60)
        assertEquals(listOf(LandLight.DAY, LandLight.DUSK, LandLight.NIGHT, LandLight.NIGHT, LandLight.DAY), listOf(at(12), at(17, 40), at(18, 1), at(4), at(9, 1)).map(sun::lightAt))
        assertEquals(listOf(LandLight.DAY, LandLight.NIGHT), listOf(at(22), at(23, 1)).map(hours()::lightAt))
        assertEquals("when it gets light only the server knows, and when the buddy goes to bed where no sun goes down", listOf(true, false, true, false), listOf(sun.unsure(at(6)), sun.unsure(at(17, 40)), hours().unsure(at(6)), hours().unsure(at(20))))
        assertTrue(hours().unsure(at(22)))
        for (now in listOf(at(17, 33) + 20_000, at(18), at(23), at(2))) assertTrue(sun.next(now) > 0 && sun.stretchOf(now + sun.next(now)) != sun.stretchOf(now) && sun.stretchOf(now + sun.next(now) - 1) == sun.stretchOf(now))
    }

    @Test
    fun `darkness before nine is the sun's, and light after the hour at which it was dark is of a longer day`() {
        val none = hours()
        assertEquals("it has gone down by then", LandEvening(at(18, 40), at(19, 10)), none.learned(at(19, 10), dark = true))
        assertNull("late in the evening the buddy may be in its bed", none.learned(at(21, 30), dark = true))
        assertNull("and in the morning as well", none.learned(at(6), dark = true))
        assertNull(none.learned(at(15), dark = false))
        val sun = hours(17 * 60 + 30, 18 * 60)
        assertEquals(LandEvening(at(17, 30), at(18)), sun.learned(at(19), dark = true))
        assertEquals(LandEvening(at(17, 30), at(18)), sun.learned(at(12), dark = false))
        assertEquals("shorter days", LandEvening(at(16, 45), at(17, 15)), sun.learned(at(17, 15), dark = true))
        assertNull(sun.learned(at(18, 20), dark = false))
        assertEquals("of the morning after nobody learns anything", LandEvening(at(17, 30), at(18)), sun.learned(at(8), dark = false))
    }

    // ------------------------------------------------------------ the evening

    @Test
    fun `the sky turns red and it gets dark with the sun, and it is asked for at those hours once they are known`() {
        comes()
        assertEquals("g-DAY-null" to false, key() to shown.night)
        passTo(at(17, 50))
        assertEquals("within a quarter of an hour", "g-DUSK-null" to false, key() to shown.night)
        assertEquals(LandEvening(red, dark), kept.last.value!!.evening)
        assertEquals("nothing is asked for twice", emptyList<String>(), whatIsAsked { passTo(at(17, 59)) })
        assertEquals("a minute after it is dark", listOf("/v1/buddy", "/v1/garden", "garden"), whatIsAsked { passTo(at(18, 1)) })
        assertEquals("g-NIGHT-null" to true, key() to shown.night)
        assertEquals("and then as ever", List(4) { "/v1/buddy" }, whatIsAsked { pass(HOUR) })
        goes()
        passTo(DAY + at(17, 20)); comes()
        assertEquals("g-DAY-null", key())
        assertEquals("the next evening at once", listOf("/v1/buddy", "/v1/garden"), whatIsAsked { passTo(DAY + at(17, 34)) })
        assertEquals("with the picture that is here", "g-DUSK-null", key())
        assertTrue("three of them are", kept.last.value!!.run { day != null && dusk != null && night != null })
    }

    @Test
    fun `whoever looks in the evening sees that at once, before anybody has answered`() {
        comes(); passTo(at(17, 50)); passTo(at(18, 10)); goes()
        passTo(DAY + at(16)); comes(); goes()
        passTo(DAY + at(17, 45)); comes(0)
        assertEquals("red", "g-DUSK-null" to false, key() to shown.night)
        goes()
        passTo(DAY + at(18, 30)); comes(0)
        assertEquals("dark", "g-NIGHT-null" to true, key() to shown.night)
        pass(MINUTE); goes()
        passTo(2 * DAY + at(6)); comes(0)
        assertEquals("and in the morning it is dark still", "g-NIGHT-null" to true, key() to shown.night)
        pass(MINUTE); goes()
        // In the rain there is no red sky.
        weather = "rain"
        passTo(2 * DAY + at(16)); comes(MINUTE); goes()
        passTo(2 * DAY + at(17, 45)); comes(0)
        assertEquals("g-DAY-rain", key())
        pass(MINUTE)
        assertEquals("g-DAY-rain", key())
    }

    @Test
    fun `of an evening that nobody has seen turn red it is known when it was dark`() {
        comes(); goes()
        passTo(at(19)); comes()
        assertTrue(shown.night)
        goes()
        passTo(DAY + at(16)); comes(MINUTE); goes()
        assertFalse(shown.night)
        passTo(DAY + at(19, 30)); comes(0)
        assertEquals("the day is not seen first", "g-NIGHT-null" to true, key() to shown.night)
    }

    @Test
    fun `where the sun goes down much later by now the land is light again, and the new hours are learned`() {
        comes(); passTo(at(18, 10)); goes()
        red = at(20)
        passTo(60 * DAY + at(18, 30)); comes()
        assertEquals("the server knows better", "g-DAY-null" to false, key() to shown.night)
        assertNull(kept.last.value!!.evening)
        passTo(60 * DAY + at(20, 16))
        assertEquals("g-DUSK-null", key())
        assertEquals(LandEvening(60 * DAY + at(20), 60 * DAY + at(20, 30)), kept.last.value!!.evening)
        assertEquals(1, whatIsAsked { passTo(60 * DAY + at(20, 31)) }.count { it == "/v1/garden" })
        assertTrue(shown.night)
    }

    @Test
    fun `without the server the evening comes by the clock`() {
        comes(); passTo(at(18, 10)); goes()
        passTo(DAY + at(15)); comes(MINUTE)
        away = true
        passTo(DAY + at(17, 45))
        assertEquals("g-DUSK-null" to false, key() to shown.night)
        passTo(DAY + at(18, 5))
        assertEquals("g-NIGHT-null" to true, key() to shown.night)
        passTo(2 * DAY + at(5, 5))
        assertEquals("g-DAY-null" to false, key() to shown.night)
    }

    @Test
    fun `a red sky is over by the next day, whether anybody has answered since or not`() {
        comes(); passTo(at(17, 40))
        assertEquals("g-DUSK-null", key())
        away = true
        for (hour in listOf(9, 12, 16)) { passTo(DAY + at(hour, 5)); assertEquals("$hour", "g-DAY-null" to false, key() to shown.night) }
    }

    @Test
    fun `a land that has been seen with a red sky alone is bare once that is over`() {
        passTo(at(17, 40)); comes()
        assertEquals("g-DUSK-null" to false, key() to shown.night)
        away = true
        passTo(at(18, 5))
        assertEquals("it is dark", LandShown(null, night = true), shown)
        passTo(DAY + at(12))
        assertEquals("it is noon", LandShown(null, night = false), shown)
        away = false
        pass(15 * MINUTE)
        assertEquals("until somebody answers", "g-DAY-null" to false, key() to shown.night)
    }

    @Test
    fun `where the sky turns red between two answers it is dark in half an hour as well`() {
        between = true
        passTo(at(17, 40)); comes()
        assertEquals("g-DUSK-null" to false, key() to shown.night)
        away = true
        passTo(at(18, 9)); assertFalse(shown.night)
        passTo(at(18, 12)); assertTrue(shown.night)
    }

    @Test
    fun `a red sky lasts for half an hour, wherever the phone is`() {
        // There it is ten in the morning.
        zone = 17 * HOUR
        passTo(at(17, 40)); comes()
        assertEquals("g-DUSK-null" to false, key() to shown.night)
        away = true
        passTo(at(18, 30)); assertTrue(shown.night)
    }

    @Test
    fun `a red land that nobody can paint is not kept`() {
        comes(); passTo(at(17, 50))
        val odd: LandPicture = shown.picture!!
        lands.spoiled(odd); settled()
        assertNull(kept.last.value!!.run { day ?: dusk ?: night })
        assertNull(shown.picture)
    }

    // ----------------------------------------------------------------- Huginn

    @Test
    fun `Huginn is seen on its roof with its lantern, and is asked for once`() {
        raven = GardenHuginn(day = "2026-12-25", now = true, at = listOf(350, 150), lamp = GardenLamp(listOf(360, 150), "lamp-1"), sheet = "raven-1")
        comes()
        assertEquals("as long as it is still to come it is not there", emptyList<Any>(), shown.picture!!.behind)
        raven = raven!!.copy(now = false)
        assertEquals("no question more than for anything else that is new there", listOf("/v1/buddy", "/v1/garden", "huginn-lamp", "huginn"), whatIsAsked { pass(15 * MINUTE) })
        val from = shown.picture!!.from
        assertEquals("its lantern behind it, both on that roof", listOf("lamp-1" to listOf(360 - from, 150), "raven-1" to listOf(350 - from, 150)), shown.picture!!.behind.map { it.sheet.key to it.at })
        assertEquals("standing still", listOf(1, 1), shown.picture!!.behind.map { it.sheet.frames.size })
        assertEquals("and from then on there is one small question as ever", listOf("/v1/buddy"), whatIsAsked { pass(15 * MINUTE) })
        raven = null
        pass(15 * MINUTE)
        assertEquals("until it flies home", emptyList<Any>(), shown.picture!!.behind)
    }

    @Test
    fun `where nobody sees that roof it is not asked for`() {
        raven = GardenHuginn(day = "2026-12-25", at = listOf(1_700, 150), lamp = GardenLamp(listOf(1_710, 150), "lamp-1"), sheet = "raven-1")
        assertEquals(listOf("/v1/buddy", "/v1/garden", "garden", "buddy"), whatIsAsked { comes() })
        assertEquals(emptyList<Any>(), shown.picture!!.behind)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
    }
}
