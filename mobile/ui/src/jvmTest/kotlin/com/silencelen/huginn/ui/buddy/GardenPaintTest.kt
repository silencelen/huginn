package com.silencelen.huginn.ui.buddy

import com.silencelen.huginn.data.GardenAir
import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenClouds
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenStars
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What has been painted of the garden: once, with all that belongs to it. */
class GardenPaintTest {
    private val land = AtomicInteger()
    private val falls = AtomicInteger()

    /** Rows that count how often somebody begins to read them, and take until [ready]. */
    private class Rows(private val letter: Char, private val begun: AtomicInteger, private val ready: CountDownLatch) : AbstractList<String>() {
        override val size = 10
        override fun get(index: Int): String {
            if (index == 0) begun.incrementAndGet()
            check(ready.await(20, TimeUnit.SECONDS)) { "nobody let them come" }
            return "$letter".repeat(10)
        }
    }

    private fun garden(key: String, ready: CountDownLatch = CountDownLatch(0)) = GardenPicture(
        key = key, wide = 10, tall = 10, palette = mapOf("g" to "#00ff00"), rows = Rows('g', land, ready),
        air = listOf(GardenAir(wide = 10, tall = 10, palette = mapOf("d" to "#ffffff"), rows = Rows('d', falls, ready), by = listOf(0.0, 10.0))),
    )

    @Test
    fun `what falls is painted with the land and kept with it`() = runBlocking {
        val paint = GardenPaint()
        val first = paint.of(garden("a"))
        assertEquals(1, first.falls.size)
        val again = paint.of(garden("a"))
        assertSame(first.falls.single().second, again.falls.single().second)
        assertSame(first, paint["a"])
        assertEquals(listOf(1, 1), listOf(land.get(), falls.get()))
    }

    @Test
    fun `two who want the same one have it painted once`() = runBlocking {
        val paint = GardenPaint()
        val ready = CountDownLatch(1)
        val both = List(2) { async(start = CoroutineStart.UNDISPATCHED) { paint.of(garden("a", ready)) } }
        ready.countDown()
        val (one, other) = both.awaitAll()
        assertSame(one, other)
        assertEquals(1, land.get())
    }

    @Test
    fun `whoever waits for it has it though the first one has gone`() = runBlocking {
        val paint = GardenPaint()
        val ready = CountDownLatch(1)
        val first = launch(start = CoroutineStart.UNDISPATCHED) { paint.of(garden("a", ready)) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { paint.of(garden("a", ready)) }
        first.cancel()
        ready.countDown()
        assertEquals("a", second.await().picture.key)
        assertSame(second.await(), paint["a"])
        // And nobody is in the way of the next one.
        assertEquals("a", paint.of(garden("a")).picture.key)
    }

    @Test
    fun `different ones are painted beside each other`() = runBlocking {
        val paint = GardenPaint()
        val held = CountDownLatch(1)
        val slow = async(start = CoroutineStart.UNDISPATCHED) { paint.of(garden("a", held)) }
        assertEquals("b", paint.of(garden("b")).picture.key)
        assertTrue(!slow.isCompleted)
        withContext(Dispatchers.IO) { held.countDown() }
        assertEquals("a", slow.await().picture.key)
    }

    @Test
    fun `what is kept of a land are its pixels and not the letters it came in as well`() = runBlocking {
        fun one(foot: List<Int> = emptyList()) = GardenPicture(wide = 4, tall = 4, foot = foot, palette = mapOf("a" to "#ffffff"), rows = List(4) { "aaaa" })
        val far = GardenFar(covers = listOf(0, 10), seen = listOf(0, 10, 0), water = listOf(0, 0, 1, 1), wide = 4, tall = 4, palette = mapOf("a" to "#0000ff"), rows = List(4) { "aaaa" })
        val behind = GardenBehind(sky = one(), stars = GardenStars(8, mapOf("#ffffff" to listOf(1, 1))), moon = one(listOf(2, 2)), bow = one(listOf(2, 3)), clouds = GardenClouds(40, 1f, 0.9f, listOf(one(listOf(1, 3))), listOf(listOf(0, 5, 2))), far = listOf(far), way = one(listOf(2, 0)))
        val it = GardenPaint().of(garden("a").copy(behind = behind))
        val back = it.back!!
        val letters = listOf(it.picture.rows, back.behind.sky.rows) + it.picture.air.map { air -> air.rows } + it.falls.map { (air) -> air.rows } + it.picture.behind!!.far.map { piece -> piece.rows } +
            back.behind.far.map { piece -> piece.rows } + back.behind.clouds!!.pictures.map { cloud -> cloud.rows } + listOfNotNull(back.behind.moon, back.behind.bow, back.behind.way).map { one -> one.rows }
        assertEquals(List(letters.size) { emptyList<String>() }, letters)
        // All that says where it goes is there still.
        assertEquals(listOf(far.water, far.seen, listOf(listOf(0, 5, 2)), listOf(2, 2)), listOf(back.behind.far.single().water, back.behind.far.single().seen, back.behind.clouds!!.at, back.behind.moon!!.foot))
        assertEquals(listOf("a", 10, 10), listOf(it.picture.key, it.picture.wide, it.picture.tall))
        assertEquals(1, back.clouds.size)
    }
}
