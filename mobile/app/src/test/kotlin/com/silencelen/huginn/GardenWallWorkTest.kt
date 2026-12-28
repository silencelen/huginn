package com.silencelen.huginn

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenAir
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.wall.LandArt
import com.silencelen.huginn.wall.LandPatch
import com.silencelen.huginn.wall.LandPicture
import com.silencelen.huginn.wall.LandShown
import com.silencelen.huginn.wall.LandStill
import com.silencelen.huginn.wall.LandWall
import com.silencelen.huginn.wall.Lands
import com.silencelen.huginn.wall.art
import com.silencelen.huginn.widget.Kept
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The work on the wallpaper's pictures, which is done beside the thread that paints them: what is on the glass meanwhile, and what comes of it when it is not wanted any more. */
class GardenWallWorkTest {
    /** Stands for the app's own thread, which paints. */
    private val own = Executors.newSingleThreadExecutor { Thread(it, OWN) }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + own)
    private val works = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val asks = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = File.createTempFile("land", "work").let { it.delete(); it.mkdirs(); it }
    private val held = CopyOnWriteArrayList<CountDownLatch>()
    @After fun end() { held.forEach { it.countDown() }; for (s in listOf(scope, works, asks)) s.cancel(); own.close(); dir.deleteRecursively() }

    /** The name of this thread, without that of the coroutine, which is put behind it where assertions are on. */
    private fun here() = Thread.currentThread().name.substringBefore(" @")

    /** The threads that have read anything of a land, by their names. */
    private val readers: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val fallen = AtomicInteger()

    /** So many [rows], the first of which can only be read once somebody says so. */
    private inner class Rows(override val size: Int, private val row: String, private val ready: CountDownLatch?, private val also: () -> Unit = {}) : AbstractList<String>() {
        override fun get(index: Int): String { readers += here(); also(); if (ready != null) check(ready.await(30, TimeUnit.SECONDS)); return row }
    }

    /** A land all of one [colour], with something small that falls in it. */
    private fun land(colour: String, ready: CountDownLatch? = null, rows: List<String> = Rows(300, "s".repeat(640), ready)) = LandPicture(
        GardenPicture(
            key = colour, wide = 640, tall = 300, line = 210, stand = listOf(320, 240), palette = mapOf("s" to colour), rows = rows,
            air = listOf(GardenAir(wide = 10, tall = 10, palette = mapOf("w" to "#ffffff"), rows = Rows(10, "w.........", null) { fallen.incrementAndGet() }, by = listOf(0.0, 10.0))),
        ), all = 640, middle = 320,
    )
    private fun waits() = CountDownLatch(1).also { held += it }

    private val kept = Kept(File(dir, "land.json"), LandStill.serializer())
    private val lands = Lands(kept, MutableStateFlow("http://one" to "secret"), asks, now = { NOW }, minuteOf = { 600 }, client = { _, _ -> error("nobody is asked here") })
    private fun shows(day: LandPicture? = null, night: LandPicture? = null) = runBlocking { kept.keep(LandStill(at = NOW, of = Lands.markOf("secret"), dark = night != null, day = day, night = night), written = false); lands.begins() }

    /** What was painted, by the colour in the middle of its sky. */
    private val painted = CopyOnWriteArrayList<Int>()
    private val wall: LandWall by lazy { LandWall(lands, { false }, works = works) { assertEquals(OWN, here()); wall.art?.let { painted += it.sky() } } }
    private fun LandArt.sky() = land.argb[50 * land.wide + 1 + (0 until 10).first { x -> land.argb[50 * land.wide + 1 + x] != WHITE }]
    private fun <T> own(what: suspend () -> T): T = runBlocking(own) { what() }
    private fun fits(wide: Int = 1080, tall: Int = 2400) = own { wall.fits(wide, tall, 2.625f) }
    private fun seen(): Job = scope.launch { wall.seen() }
    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) { check(System.nanoTime() < end) { "not within twenty seconds: $what" }; Thread.sleep(2) }
    }
    /** Nobody works on anything any more. */
    private fun rests() = until("at rest") { works.coroutineContext.job.children.none() }
    private fun bare(night: Boolean = false) = LandShown(null, night).art(1080, 2400, 2.625f).sky()

    @Test
    fun `the thread that paints does none of the work, and has its hands free meanwhile`() {
        val ready = waits()
        shows(land("#112233", ready))
        fits()
        seen()
        until("somebody works on it") { readers.isNotEmpty() }
        repeat(20) { own { assertEquals("nothing is there yet", emptyList<Int>(), painted) } }
        ready.countDown()
        until("it is painted") { painted.isNotEmpty() }
        assertEquals(listOf(DAY), painted)
        rests()
        assertFalse("$readers", OWN in readers)
    }

    @Test
    fun `as it becomes dark the last picture stays until the next one is ready`() {
        shows(land("#112233"))
        fits(); seen()
        until("the day") { painted.size == 1 }
        val ready = waits()
        readers.clear()
        shows(night = land("#445566", ready))
        until("somebody works on the night") { readers.isNotEmpty() }
        own { assertEquals("it is as it was", DAY, wall.art!!.sky()) }
        assertEquals(listOf(DAY), painted)
        ready.countDown()
        until("the night") { painted.size > 1 }
        assertEquals("one after the other, and nothing between them", listOf(DAY, NIGHT), painted)
    }

    @Test
    fun `the newest one wins, whichever is ready first, and nobody goes on with the other`() {
        val ready = waits()
        shows(land("#112233", ready))
        fits(); seen()
        until("somebody works on it") { readers.isNotEmpty() }
        shows(night = land("#445566"))
        until("the night") { painted.isNotEmpty() }
        val fell = fallen.get()
        ready.countDown()
        rests()
        own { }
        assertEquals(listOf(NIGHT), painted)
        assertEquals("what falls by day is not even looked at", fell, fallen.get())
    }

    @Test
    fun `a screen that is unfolded meanwhile gets a picture of its own size, once`() {
        val ready = waits()
        shows(land("#112233", ready))
        fits(); seen()
        until("somebody works on it") { readers.isNotEmpty() }
        fits(2208, 1840)
        ready.countDown()
        until("it is painted") { painted.isNotEmpty() }
        rests(); own { }
        assertEquals(1, painted.size)
        assertTrue("as wide as that", own { wall.art!!.frame.run { (across - spare) * pixel } } >= 2208)
    }

    @Test
    fun `on a glass that is gone nothing is painted, and nobody works for it`() {
        val ready = waits()
        shows(land("#112233", ready))
        fits(); seen()
        until("somebody works on it") { readers.isNotEmpty() }
        own { wall.fits(0, 0, 2.625f) }
        ready.countDown()
        rests(); own { }
        assertEquals(emptyList<Int>(), painted)
        assertEquals("it was given up", 0, fallen.get())
        // And the next one has its picture.
        fits()
        until("it is painted") { DAY in painted }
    }

    @Test
    fun `nothing is begun while nobody sees it, and only what was begun before that is finished`() {
        val ready = waits()
        shows(land("#112233", ready))
        fits()
        looksAndLeaves()
        ready.countDown()
        rests()
        assertEquals("all of that one", ONE, fallen.get())
        shows(night = land("#445566"))
        own { }
        rests()
        assertEquals("and nothing is begun for the night", ONE, fallen.get())
        assertEquals(emptyList<Int>(), painted)
        seen()
        until("somebody looks again") { painted.isNotEmpty() }
        assertEquals("what there is by then is the first one", listOf(NIGHT), painted)
    }

    /** Somebody comes past, and has gone again before there is any picture. */
    private fun looksAndLeaves() {
        val looks = seen()
        until("somebody works on it") { readers.isNotEmpty() }
        own { looks.cancelAndJoin(); wall.unseen() }
    }

    @Test
    fun `a picture that is late is there for whoever sees the glass next`() {
        val ready = waits()
        shows(land("#112233", ready))
        fits()
        // As Android does with a glass that nobody is to see yet.
        own { wall.soon() }
        looksAndLeaves()
        assertEquals("something is there", listOf(bare()), painted)
        ready.countDown()
        rests()
        assertEquals("it is finished", ONE, fallen.get())
        seen()
        until("somebody sees it") { painted.size > 1 }
        assertEquals("and is the first that they see", listOf(bare(), DAY), painted)
        assertEquals("it is not made again", ONE, fallen.get())
    }

    @Test
    fun `it is given up once there is another land, or another size of the glass, though nobody sees that`() {
        var ready = waits()
        shows(land("#112233", ready))
        fits()
        looksAndLeaves()
        shows(night = land("#445566"))
        ready.countDown()
        rests()
        assertEquals("the day is over", 0, fallen.get())
        ready = waits(); readers.clear()
        shows(land("#778899", ready))
        looksAndLeaves()
        fits(2208, 1840)
        ready.countDown()
        rests()
        assertEquals("the glass is another one", 0, fallen.get())
        assertEquals(emptyList<Int>(), painted)
    }

    @Test
    fun `the first picture there is at all is waited for longer than any after it`() {
        val ready = waits()
        shows(land("#112233", ready))
        fits()
        own {
            asks.launch { delay(700); ready.countDown() }
            wall.soon()
            assertEquals("no bare land before it", listOf(DAY), painted)
        }
        shows(night = land("#445566", waits()))
        own {
            val began = System.nanoTime()
            wall.soon()
            val took = (System.nanoTime() - began) / 1_000_000
            assertTrue("the last one can stand in for it: $took ms", took < 1_400)
            assertEquals(DAY, painted.last())
        }
    }

    @Test
    fun `where something has to be there at once it is the right one if that is ready soon`() {
        shows(land("#112233"))
        fits()
        own { wall.soon(); assertEquals(listOf(DAY), painted) }
        assertFalse("$readers", OWN in readers)
        own { wall.soon() }
        assertEquals("and it is not made again", ONE, fallen.get())
    }

    @Test
    fun `where that takes too long there is the bare land, or the last one, and the right one comes after that`() {
        val ready = waits()
        shows(land("#112233", ready))
        fits()
        own { wall.soon(); assertEquals("something is there", listOf(bare()), painted) }
        seen()
        ready.countDown()
        until("the right one") { painted.last() == DAY }
        rests(); own { }
        assertEquals("once", 1, painted.count { it == DAY })
        // Turned while the next one is under way: the last picture is there meanwhile.
        val then = waits()
        shows(night = land("#445566", then))
        val before = own { wall.art }
        fits(2400, 1080)
        own { wall.soon(); assertSame(before, wall.art); assertEquals(DAY, painted.last()) }
        then.countDown()
        until("the night") { painted.last() == NIGHT }
    }

    @Test
    fun `a land that nobody can paint is a bare one, and is not shown again`() {
        shows(land("#112233", rows = object : AbstractList<String>() { override val size = 300; override fun get(index: Int): String = error("not this one") }))
        fits(); seen()
        until("the bare one") { painted.isNotEmpty() }
        assertEquals(bare(), painted.first())
        until("it is gone") { lands.shows.value.picture == null }
    }

    // ------------------------------------------------------------- what falls

    /** [this] with that over it. */
    private fun LandArt.with(patch: LandPatch?): List<Int> = land.argb.copyOf().also { all -> patch?.let { p -> for (i in p.pixels.argb.indices) all[(p.y + i / p.pixels.wide) * land.wide + p.x + i % p.pixels.wide] = p.pixels.argb[i] } }.toList()

    @Test
    fun `whatever it does there it is seen through what falls as if that were laid over it anew`() {
        val letters = "abcdefgh"
        val fog = GardenAir(wide = 37, tall = 23, palette = mapOf("f" to "#c8d2dc55", "g" to "#ffffff90"), rows = List(23) { y -> String(CharArray(37) { x -> if ((x * 5 + y * 7) % 11 < 6) 'f' else if ((x + y) % 5 == 0) 'g' else '.' }) }, by = listOf(4.0, 0.0))
        val snow = GardenAir(wide = 13, tall = 17, palette = mapOf("s" to "#fdfeff"), rows = List(17) { y -> String(CharArray(13) { x -> if ((x * 3 + y) % 9 == 0) 's' else '.' }) }, by = listOf(0.0, 10.0))
        val its = BuddySheet(
            key = "b", size = 32, palette = letters.withIndex().associate { (i, c) -> "$c" to "#%02x5a%02x%s".format(200 - i * 9, 40 + i * 20, if (i % 3 == 0) "80" else "") },
            frames = List(3) { n -> List(32) { y -> String(CharArray(32) { x -> if ((x + y * n) % 7 == 0) '.' else letters[(x * (n + 1) + y) % letters.length] }) } },
            clips = mapOf("now" to listOf(listOf(0.0, 900.0), listOf(1.0, 120.0), listOf(2.0, 200.0, 3.0, -2.0))),
        )
        val land = GardenPicture(
            key = "g", wide = 640, tall = 300, line = 210, stand = listOf(320, 240), shade = "#1d4a4558", palette = mapOf("s" to "#5cabe4", "g" to "#83bf62"), air = listOf(fog, snow, fog.copy(wide = 31, tall = 19)),
            rows = List(300) { y -> String(CharArray(640) { x -> if ((x + y) % 3 == 0) 's' else 'g' }) },
        )
        val picture = LandPicture(land, all = 640, its = its, at = listOf(320, 240), middle = 320)
        fun LandPicture.on() = LandShown(this, night = false).art(1080, 2400, 2.625f)
        val art = picture.on()
        assertEquals(3, art.steps.size)
        for ((n, step) in art.steps.withIndex()) {
            val alone = picture.copy(its = its.copy(clips = mapOf("now" to listOf(its.clips.getValue("now")[n])))).on()
            assertEquals("step $n", alone.land.argb.toList(), art.with(step.patch))
        }
        assertNotNull(art.gone)
        assertEquals("and once it has gone", picture.copy(its = null).on().land.argb.toList(), art.with(art.gone))
    }

    private companion object {
        const val OWN = "the app's own"
        const val NOW = 10 * 3_600_000L
        const val WHITE = -1

        /** So many rows of what falls are read for one picture. */
        const val ONE = 10
        const val DAY = 0xFF112233.toInt()
        const val NIGHT = 0xFF445566.toInt()
    }
}
