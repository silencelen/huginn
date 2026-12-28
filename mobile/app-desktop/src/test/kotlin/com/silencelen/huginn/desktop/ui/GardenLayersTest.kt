package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenClouds
import com.silencelen.huginn.data.GardenFalling
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenStars
import com.silencelen.huginn.data.GardenSun
import com.silencelen.huginn.data.GardenSunset
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A garden in layers: its sky stays where it is while somebody goes along, what is far off goes along more slowly, and the clouds go by themselves. */
@OptIn(ExperimentalTestApi::class)
class GardenLayersTest : GardenRig() {
    private companion object {
        const val AIR = "#203050"
        const val AIR_BY_DAY = "#90c0e0"
        const val MOON = "#fffbe8"
        const val CLOUD = "#8090b0"
        const val HILL = "#405070"
        const val MARK = "#ff00ff"
        const val NIGHT = "#0a1a2a"
    }

    private fun one(colour: String, wide: Int, tall: Int, foot: List<Int> = emptyList()) = GardenPicture(wide = wide, tall = tall, foot = foot, palette = mapOf("a" to colour), rows = List(tall) { "a".repeat(wide) })

    private var clouds = true
    private var orb = true

    /** The garden of the rig with nothing over its hills, and with a hill a third of the way behind that which has a mark in it. */
    private fun layered(p: GardenPicture): GardenPicture = p.copy(
        crown = 0, sky = List(p.wide) { 100 }, palette = p.palette + ("s" to if (p.night) NIGHT else SKY),
        rows = p.rows.mapIndexed { y, row -> if (y < 100) row.replace('s', '.') else row },
        behind = GardenBehind(
            sky = one(if (p.night) AIR else AIR_BY_DAY, 4, 140), stars = GardenStars(2000, mapOf(STAR to listOf(20, 60, 70, 65))).takeIf { p.night },
            moon = one(MOON, 22, 22, listOf(11, 11)).takeIf { orb && p.night }, sun = one(MOON, 22, 22, listOf(11, 11)).takeIf { orb && !p.night && !p.dusk },
            clouds = GardenClouds(p.wide + 80, 2f, 0.94f, listOf(one(CLOUD, 20, 8, listOf(10, 7))), listOf(listOf(0, 40, 60))).takeIf { clouds },
            far = listOf(
                GardenFar(from = -100, top = 70, rests = p.stand[0], lags = 0.33f, covers = listOf(0, p.wide), seen = listOf(0, p.wide, 0), wide = p.wide + 200, tall = 40,
                    palette = mapOf("h" to HILL, "m" to MARK), rows = List(40) { "h".repeat(p.stand[0] + 100) + "mm" + "h".repeat(p.wide + 98 - p.stand[0]) }),
            ),
        ),
    )

    private fun ComposeUiTest.screen() = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
    private fun ink(hex: String) = Color(0xFF000000 or hex.drop(1).toLong(16))
    /** The columns and rows of the screen that have this colour, and how many places do. */
    private fun PixelMap.where(hex: String): Triple<IntRange, IntRange, Int>? {
        val it = ink(hex)
        val all = (0 until height).flatMap { y -> (0 until width).filter { x -> this[x, y] == it }.map { x -> x to y } }
        return if (all.isEmpty()) null else Triple(all.minOf { it.first }..all.maxOf { it.first }, all.minOf { it.second }..all.maxOf { it.second }, all.size)
    }

    @Test
    fun `there is one moon and it stays where it is wherever they go`() = runComposeUiTest {
        inLayers = ::layered
        far = true; night = true; late = false; clouds = false
        // Beside the bubbles in the corner.
        size = DpSize((2 * WIDE).dp, TALL.dp)
        show()
        val places = ArrayList<Any?>()
        val hills = ArrayList<Float>()
        repeat(8) {
            screen().where(MOON).let { moon -> places += moon; assertEquals(22 * 22 * PX * PX, moon!!.third, "all of it, and once") }
            hills += left("silo")
            pull(90)
            settle()
        }
        assertEquals(1, places.toSet().size, "$places")
        assertTrue(hills.first() - hills.last() > 1_500, "they have gone a long way: $hills")
        assertTrue("garden 1" in asked && "garden null" !in asked, "it is asked for in layers")
    }

    @Test
    fun `what is far off stays behind by a third and the stars do not go along at all`() = runComposeUiTest {
        inLayers = ::layered
        far = true; night = true; late = false; clouds = false; orb = false
        show(moves = false)
        val (was, silo) = screen() to left("silo")
        assertTrue(was.where(STAR)!!.third >= PX * PX)
        pull(30)
        settle()
        val now = screen()
        val by = silo - left("silo")
        assertTrue(by > 60, "$by")
        val mark = (was.where(MARK)!!.first.first - now.where(MARK)!!.first.first) / by
        assertTrue(abs(mark - 0.67f) < 0.03f, "the hill goes $mark of the way")
        assertEquals(was.where(STAR), now.where(STAR))
        // In the land itself nothing lies over it.
        assertEquals(ink(THING), now[(left("silo") + 30).toInt(), (middle("silo").y).toInt()])
    }

    @Test
    fun `the clouds go on by themselves for as long as somebody sees them`() = runComposeUiTest {
        inLayers = ::layered
        night = true; late = false
        show()
        fun at() = screen().where(CLOUD)!!.first.last
        val was = at()
        pass(5_000)
        val then = at()
        assertTrue(then - was in 8 * PX..12 * PX, "from $was to $then")
        playing.value = false
        pass(200)
        val stands = at()
        pass(5_000)
        assertEquals(stands, at(), "nobody sees it")
        playing.value = true
        pass(100)
        assertTrue(at() - stands in 0..PX, "and they do not jump when somebody does again")
    }

    @Test
    fun `where nothing moves the clouds stand still`() = runComposeUiTest {
        inLayers = ::layered
        night = true; late = false
        show(moves = false)
        val was = screen().where(CLOUD)
        pass(6_000)
        assertEquals(was, screen().where(CLOUD))
    }

    @Test
    fun `a server without layers has its one picture shown as ever`() = runComposeUiTest {
        night = true; late = false
        show()
        assertTrue("garden 1" in asked)
        val all = screen()
        assertTrue(all.where(SKY)!!.third > 5_000)
        for (tag in listOf("sky", "clouds", "far")) assertFalse(there(tag), tag)
    }

    @Test
    fun `a new sky comes with its land and not before or after that`() = runComposeUiTest {
        inLayers = ::layered
        clouds = false
        show()
        fun seen() = screen().let { all -> listOf(AIR, AIR_BY_DAY, NIGHT, SKY).map { all.where(it) != null } }
        val (day, dark) = listOf(false, true, false, true) to listOf(true, false, true, false)
        assertEquals(day, seen())
        night = true; late = false
        keeper.look()
        val all = ArrayList<List<Boolean>>()
        val end = System.nanoTime() + 10_000_000_000
        while (seen() != dark) { check(System.nanoTime() < end) { "it stays day: ${seen()}" }; Thread.sleep(2); mainClock.advanceTimeByFrame(); all += seen() }
        repeat(10) { mainClock.advanceTimeByFrame(); all += seen() }
        assertEquals(setOf(day, dark) - (if (all.first() == dark) setOf(day) else emptySet()), all.toSet())
    }

    @Test
    fun `there is one sun as it goes down and it stays in the view behind what is far off`() = runComposeUiTest {
        inLayers = ::layered
        far = true; dusk = true; clouds = false
        sunset = GardenSunset(0, 400_000, listOf(GardenSun(listOf(180, 60), 80), GardenSun(listOf(500, 60), 80), GardenSun(listOf(800, 60), 80)), "sunset")
        show()
        assertTrue(there("sun.0") && !there("sun.1"))
        val was = screen().where(SUN)!!
        repeat(4) {
            pull(80)
            settle()
            val now = screen().where(SUN)!!
            assertEquals(was.first, now.first)
            assertTrue(now.second.last < (70 - 0) * PX + spot(0, 0).y + PX, "the hill is before it: ${now.second}")
        }
    }

    @Test
    fun `a star that falls stays in the view with the sky`() = runComposeUiTest {
        inLayers = ::layered
        far = true; night = true; late = false; clouds = false; orb = false
        falling = GardenFalling("Perseids", listOf(500, 600), "falling")
        show()
        // Those that stand there are two pixels, and one that falls is more than that.
        fun falls() = screen().where(STAR)!!.let { it.third > 2 * PX * PX }
        watch(8_000, "one falls") { falls() }
        assertTrue(there("falling"))
    }
}
