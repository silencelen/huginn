package com.silencelen.huginn

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.wall.CLOSE
import com.silencelen.huginn.wall.GlassLook
import com.silencelen.huginn.wall.GlassScreen
import com.silencelen.huginn.wall.LandArt
import com.silencelen.huginn.wall.LandGlass
import com.silencelen.huginn.wall.LandPicture
import com.silencelen.huginn.wall.LandShown
import com.silencelen.huginn.wall.LandStill
import com.silencelen.huginn.wall.LandThing
import com.silencelen.huginn.wall.LandWall
import com.silencelen.huginn.wall.Lands
import com.silencelen.huginn.wall.art
import com.silencelen.huginn.widget.Kept
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the buddy comes to the glass of a locked screen, how long it stays there and when it goes, with a clock that goes only as far as it is told to. */
@OptIn(ExperimentalCoroutinesApi::class)
class LandGlassTest {
    private val time = TestCoroutineScheduler()
    private val scope = CoroutineScope(StandardTestDispatcher(time))
    private val dir = File.createTempFile("land", "glass").let { it.delete(); it.mkdirs(); it }
    @After fun end() { scope.cancel(); dir.deleteRecursively() }

    /** The buddy with its sign: it breathes with pictures 0 and 1, blinks with 2 and walks with 3 and 4. */
    private fun sheet(key: String) = BuddySheet(
        key = key, size = 32, palette = mapOf("a" to "#d89a5e", "b" to "#d79a5e", "c" to "#d69a5e", "d" to "#d59a5e", "e" to "#d49a5e"), frames = "abcde".map { c -> List(32) { y -> if (y in 3..30) ".${"$c".repeat(30)}." else ".".repeat(32) } },
        clips = mapOf("now" to listOf(listOf(0.0, 620.0), listOf(1.0, 620.0), listOf(0.0, 480.0), listOf(2.0, 120.0), listOf(1.0, 620.0)), "walk" to listOf(listOf(3.0, 130.0, 0.0, -1.0), listOf(4.0, 120.0))),
    )

    // ------------------------------------------------------------- the phone

    private var screen = GlassScreen.LOCKED
    private fun always(sheet: BuddySheet?): () -> BuddySheet? = { sheet }
    private var waits = always(sheet("one"))
    private var moves = true
    /** How often each of the two was asked. */
    private var looks = 0
    private var reads = 0
    private val glass = LandGlass({ looks++; screen }, { there = it; reads++; waits() })
    /** The one that is at the glass, as whoever is asked is told. */
    private var there: BuddySheet? = null

    /** When it began to look like that, since somebody has begun to see the land. */
    private val painted = ArrayList<Pair<Long, GlassLook?>>()
    private var seen: Job? = null
    private var began = 0L
    private fun begins() { began = time.currentTime; painted.clear(); seen = scope.launch { glass.follow({ moves }) { painted += time.currentTime - began to glass.look } }; time.runCurrent() }
    private fun pass(ms: Long) { time.advanceTimeBy(ms); time.runCurrent() }
    private fun places() = painted.map { it.second?.near }.fold(emptyList<Int?>()) { all, near -> if (all.lastOrNull() == near && all.isNotEmpty()) all else all + near }

    @Test
    fun `a moment after the screen has come on it leaves its place, and is at the glass soon after`() {
        begins()
        pass(1_499)
        assertEquals("whoever unlocks their phone at once has not seen it", emptyList<Any>(), painted)
        pass(1)
        assertEquals(1, glass.look?.near)
        pass(1_800)
        assertEquals(listOf(1, 2, 3), places())
        assertTrue("it knocks", glass.look!!.knocks)
        assertTrue("in steps of a tenth of a second at least", painted.zipWithNext().all { (a, b) -> b.first - a.first >= 100 })
    }

    @Test
    fun `it knocks for a minute and is still after that, and is painted only as it moves`() {
        begins()
        pass(3_300)
        fun during(ms: Long): List<Pair<Long, GlassLook?>> { val before = painted.size; pass(ms); return painted.drop(before) }
        val first = during(60_000)
        assertEquals("three times in each of ten rounds, the first of which has begun", 29, first.count { it.second!!.knocks })
        assertTrue("${first.size} pictures in the first minute", first.size <= 120)
        val second = during(60_000)
        assertTrue("${second.size} pictures in the second", second.size in 5..30 && second.none { it.second!!.knocks })
        assertTrue("each of them is another one", painted.zipWithNext().all { (a, b) -> a.second != b.second })
    }

    @Test
    fun `it goes back in steps as soon as somebody unlocks the phone`() {
        begins()
        pass(5_000)
        screen = GlassScreen.OPEN
        painted.clear()
        pass(500)
        assertEquals("within half a second", 2, glass.look?.near)
        pass(1_000)
        assertEquals(listOf(2, 1, null), places())
        pass(60_000)
        assertEquals("and on the home screen it does not come", listOf(2, 1, null), places())
    }

    @Test
    fun `it goes back in steps once nothing waits any more, and comes again for the next one`() {
        begins()
        pass(5_000)
        val one = waits
        waits = always(null)
        painted.clear()
        // It stays until a second look has found nothing either.
        pass(5_100)
        assertEquals(listOf(CLOSE, 2, 1, null), places())
        waits = one
        pass(6_000)
        assertEquals(listOf(CLOSE, 2, 1, null, 1, 2, CLOSE), places())
    }

    @Test
    fun `it stays where it is while one more begins to wait and nobody knows its new number yet`() {
        // Whenever that is, by its own looks at what waits.
        for (after in 0L until 2_000 step 250) {
            waits = always(sheet("three"))
            begins()
            pass(6_000 + after)
            assertEquals(CLOSE, glass.look?.near)
            assertEquals("whoever knows is told which one is there", "three", there?.key)
            painted.clear()
            waits = always(null)
            pass(1_900)
            waits = always(sheet("four"))
            pass(10_000)
            assertEquals("after $after ms", listOf<Int?>(CLOSE), places())
            assertEquals("four", there?.key)
            seen!!.cancel(); glass.back(); time.runCurrent()
        }
    }

    @Test
    fun `half of the way there it goes back from there`() {
        begins()
        pass(1_500 + 700)
        assertEquals(2, glass.look?.near)
        screen = GlassScreen.OPEN
        pass(1_100)
        assertEquals(listOf(1, 2, 1, null), places())
    }

    @Test
    fun `on the home screen, on a dark one and while nothing waits nobody comes`() {
        for ((what, sets) in listOf<Pair<String, () -> Unit>>("open" to { screen = GlassScreen.OPEN }, "dark" to { screen = GlassScreen.DARK }, "nothing waits" to { waits = always(null) })) {
            screen = GlassScreen.LOCKED; waits = always(sheet("one"))
            sets()
            begins(); pass(10 * 60_000); seen!!.cancel()
            assertEquals(what, emptyList<Any>(), painted)
        }
        looks = 0; reads = 0
        screen = GlassScreen.OPEN
        begins(); pass(60_000)
        assertEquals("on the home screen nobody looks what is up", 0, reads)
        assertTrue("and seldom whether it is locked: $looks", looks <= 13)
    }

    @Test
    fun `a phone that shows the time on a dark screen is awake before anybody comes, and once it is dark again the buddy is at its place at once`() {
        screen = GlassScreen.DARK
        begins()
        pass(60_000)
        assertEquals(emptyList<Any>(), painted)
        screen = GlassScreen.LOCKED
        pass(1_000 + 1_500 + 1_800)
        assertEquals(CLOSE, glass.look?.near)
        painted.clear()
        screen = GlassScreen.DARK
        pass(500)
        assertNull("nobody sees it go", glass.look)
        assertTrue("$painted", painted.none { it.second?.near == 1 || it.second?.near == 2 })
    }

    @Test
    fun `where nothing is to move it stands there at once, and still`() {
        moves = false
        begins()
        assertEquals(listOf(0L to CLOSE), painted.map { it.first to it.second?.near })
        pass(10 * 60_000)
        assertEquals("one picture is all there is", 1, painted.size)
        screen = GlassScreen.OPEN
        pass(500)
        assertEquals("and one as it goes", listOf(CLOSE, null), painted.map { it.second?.near })
    }

    @Test
    fun `it goes as soon as the system says that the phone opens, and does not turn back on its way`() {
        begins()
        pass(5_000)
        painted.clear()
        glass.opens(); time.runCurrent()
        assertEquals("at once", listOf(0L + 5_000 to 2), painted.map { it.first to it.second?.near })
        pass(1_000)
        screen = GlassScreen.OPEN
        pass(10_000)
        assertEquals(listOf(2, 1, null), places())
        // Said once nobody sees the land any more it is not for the next time.
        seen!!.cancel(); time.runCurrent()
        glass.opens()
        screen = GlassScreen.LOCKED
        begins(); pass(1_500)
        assertEquals(1, glass.look?.near)
    }

    @Test
    fun `another sign is held up where it stands`() {
        begins()
        pass(70_000)
        waits = always(sheet("two"))
        painted.clear()
        pass(2_500)
        assertEquals("it does not walk there again", listOf<Int?>(CLOSE), places())
        assertTrue("and knocks, as something else waits", glass.look!!.knocks || painted.any { it.second!!.knocks })
    }

    @Test
    fun `a sheet with nothing in it brings nobody, and whatever goes wrong ends at its place`() {
        waits = always(BuddySheet())
        begins(); pass(60_000); seen!!.cancel()
        assertEquals(emptyList<Any>(), painted)
        waits = always(sheet("one"))
        begins(); pass(5_000)
        assertNotNull(glass.look)
        waits = { error("the phone does not say") }
        pass(5_000)
        assertNull(glass.look)
        assertTrue("the land is there all the same", scope.coroutineContext[Job]!!.isActive)
    }

    // ----------------------------------------------------------- in its land

    private val stand = 300 to 240
    private fun thing(ink: String, at: Pair<Int, Int>, held: Boolean = false) = LandThing(
        BuddySheet(key = ink, size = 8, palette = mapOf("x" to ink), frames = listOf(List(8) { "x".repeat(8) }), clips = mapOf("now" to listOf(listOf(0.0, 600.0))), foot = listOf(4, 7)), "now", at.toList(), held = held,
    )
    private fun picture(its: BuddySheet? = sheet("land"), held: Boolean = true) = LandPicture(
        land = GardenPicture(key = "g", wide = 640, tall = 300, line = 210, stand = stand.toList(), shade = "#1d4a4558", palette = mapOf("s" to "#5cabe4", "g" to "#83bf62"), rows = List(300) { (if (it < 210) "s" else "g").repeat(640) }),
        all = 640, its = its, at = stand.toList(), middle = stand.first,
        behind = listOf(thing("#aa0000", 280 to 236)) + if (held) listOf(thing("#00aa00", 310 to 238, held = true)) else emptyList(), front = listOf(thing("#0000aa", 292 to 241)) + if (held) listOf(thing("#00aaaa", 316 to 239, held = true)) else emptyList(),
    )
    private fun LandPicture.art() = LandShown(this, night = false).art(1080, 2400, 2.625f)
    /** What is seen of [art] with its place empty. */
    private fun LandArt.left(): List<Int> = land.argb.copyOf().also { all -> gone?.let { p -> for (i in p.pixels.argb.indices) all[(p.y + i / p.pixels.wide) * land.wide + p.x + i % p.pixels.wide] = p.pixels.argb[i] } }.toList()

    @Test
    fun `its place in the land is empty then, and what it has in its hands is gone with it`() {
        val art = picture().art()
        assertEquals("what stands there by itself stays", picture(its = null, held = false).art().land.argb.toList(), art.left())
        assertNull("of one that nobody sees there nothing goes", picture(its = null, held = false).art().gone)
        val (column, row) = art.home
        assertEquals("it stands where its feet are", art.frame.run { stand.first - left to stand.second - top }, column to row)
        assertEquals("one that is in its house comes out of the middle of that", 420 - picture(its = null).copy(middle = 420).art().frame.left, picture(its = null).copy(middle = 420).art().home.first)
    }

    private val kept = Kept(File(dir, "land.json"), LandStill.serializer())
    private val lands = Lands(kept, MutableStateFlow("http://one" to "secret"), scope, now = { 10 * 3_600_000L + time.currentTime }, minuteOf = { (it / 60_000 % 1_440).toInt() }, client = { _, _ -> error("nobody is asked here") })

    /** One wallpaper: how often it was painted, and whether the buddy was in front of its land. */
    private val pictures = ArrayList<Boolean>()
    private val wall: LandWall by lazy { LandWall(lands, { moves }, works = null, glass = glass) { pictures += wall.near != null } }
    private fun seen() {
        runBlocking { kept.keep(LandStill(at = 10 * 3_600_000L, of = Lands.markOf("secret"), day = picture())) }
        wall.fits(1080, 2400, 2.625f)
        seen = scope.launch { wall.seen() }
        time.runCurrent()
    }

    @Test
    fun `while it is away its place is empty and nobody blinks there, and then it is all as it was`() {
        seen()
        pass(1_500 + 1_800 + 100)
        val large = wall.near!!
        assertEquals("three times as large", 3 * wall.art!!.frame.pixel, large.pixel)
        assertSame(wall.art!!.gone, wall.blinks)
        pictures.clear()
        pass(3 * 60_000)
        assertTrue("each picture has it at the glass, and none is the land's own", pictures.isNotEmpty() && pictures.all { it })
        assertSame(wall.art!!.gone, wall.blinks)
        screen = GlassScreen.OPEN
        pass(1_600)
        assertNull(wall.near)
        assertTrue(wall.blinks !== wall.art!!.gone)
        pictures.clear()
        pass(60_000)
        assertTrue("it blinks in its land again", pictures.isNotEmpty() && pictures.none { it })
    }

    @Test
    fun `once nobody sees it the last picture has it at its place, and that is the first one for whoever looks next`() {
        seen()
        pass(5_000)
        pictures.clear()
        seen!!.cancel(); wall.unseen()
        assertEquals("one more", listOf(false), pictures)
        assertNull(wall.blinks)
        pass(60_000)
        wall.unseen()
        assertEquals("and nothing after that", listOf(false), pictures)
        seen = scope.launch { wall.seen() }; time.runCurrent()
        assertEquals("it is at its place first", listOf(false, false), pictures)
        pass(3_500)
        assertNotNull(wall.near)
    }

    @Test
    fun `on a screen that is unfolded or turned meanwhile it stands where that has room for it`() {
        seen()
        pass(5_000)
        val before = wall.near!!
        assertTrue(wall.fits(2208, 1840, 2.625f))
        assertSame("its place is empty in the new picture as well", wall.art!!.gone, wall.blinks)
        val after = wall.near!!
        assertEquals("in the middle again", (2208 - 1080) / 2, after.x - before.x)
        assertTrue(after.y + after.pixels.tall * after.pixel <= 1840)
        // On a watch, or in a corner of the screen, there is no room for a large one.
        wall.fits(400, 400, 2f)
        assertEquals("then it stays in its land", null to null, wall.near to wall.blinks)
        pictures.clear()
        pass(3_000)
        assertEquals("with nothing to paint for it", 0, pictures.count { it })
        assertTrue("${pictures.size}", pictures.size <= 6)
    }

    @Test
    fun `without a locked screen of its own a land is painted as ever`() {
        val plain = ArrayList<Any?>()
        runBlocking { kept.keep(LandStill(at = 10 * 3_600_000L, of = Lands.markOf("secret"), day = picture())) }
        val one: LandWall = LandWall(lands, { true }, works = null) { plain += 1 }.also { it.fits(1080, 2400, 2.625f) }
        val job = scope.launch { one.seen() }
        pass(4_000)
        assertFalse(plain.isEmpty())
        assertNull(one.near)
        job.cancel(); one.unseen()
        val all = plain.size
        pass(60_000)
        assertEquals(all, plain.size)
        assertEquals(argbOf("#5cabe4"), one.art!!.land.argb.first())
    }
}
