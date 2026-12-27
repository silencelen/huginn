package com.silencelen.huginn

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.HuginnSheets
import com.silencelen.huginn.ui.HuginnWay
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How Huginn comes to the garden for an evening, and leaves again: by time alone, whatever is seen of the land. */
class HuginnWayTest {
    private val at = 404 to 146
    private val lamp = 388 to 145

    /** Its place in the middle of what is seen, or as near to that as the land's edge allows. */
    private fun seen(wide: Int, at: Pair<Int, Int> = this.at) = (at.first - wide / 2).coerceAtLeast(0).let { it until it + wide }
    private fun way(wide: Int = 216, at: Pair<Int, Int> = this.at, lamp: Pair<Int, Int> = this.lamp) = HuginnWay(at, lamp, 16, seen(wide, at), beak = 53, tail = 42, small = 20)
    private val widths = listOf(120, 216, 360, 480, 700, 900)

    /** Whether any of it is in one of the columns that are seen, as wide as it is. */
    private fun HuginnWay.On.inside(seen: IntRange, before: Int, behind: Int) = x - before <= seen.last && x + behind >= seen.first

    @Test fun `it goes once round the garden, and comes down`() {
        for (wide in widths) {
            val way = way(wide)
            val all = (0..way.sits step 20).map { way.comes(it) }
            // Over the roofs from the right to the left, back the other way round far off, and in from the right again.
            val parts = all.fold(mutableListOf<String>()) { so, m ->
                val now = when { m.far != null -> "far"; m.bird != null && m.lamp -> "down"; m.bird != null -> "over"; else -> "nobody" }
                if (so.lastOrNull() != now) so += now
                so
            }
            assertEquals(listOf("over", "nobody", "far", "nobody", "over", "down"), parts, "$wide")
            assertTrue(all.mapNotNull { it.far }.zipWithNext().all { (a, b) -> b.x > a.x && b.turned }, "$wide: far off it goes to the right")
            val over = all.takeWhile { it.bird != null }.map { it.bird!! }
            assertTrue(over.zipWithNext().all { (a, b) -> b.x < a.x && !b.turned }, "$wide: over the roofs to the left")
            assertTrue(over.any { it.clip == HuginnWay.FLIES } && over.any { it.clip == HuginnWay.HOLDS_STILL }, "it beats its wings, and glides")
            assertTrue(way.sits in 9_000..27_000, "$wide: ${way.sits}")
        }
    }

    @Test fun `nobody sees it appear or vanish`() {
        for (wide in widths) for (place in listOf(at, 60 to 146, 539 to 177)) {
            val way = way(wide, place, place.first - 16 to place.second)
            val seen = seen(wide, place)
            var last: HuginnWay.Moment? = null
            for (ms in 0..way.sits step 10) {
                val now = way.comes(ms)
                // Whoever was there and is not any more, or is and was not, is out of sight as that happens.
                for ((a, b) in listOf(last to now, now to last)) {
                    if (a?.bird != null && b?.bird == null) assertFalse(a.bird!!.inside(seen, 53, 42), "$wide, $place, $ms: ${a.bird}")
                    if (a?.far != null && b?.far == null) assertFalse(a.far!!.inside(seen, 20, 20), "$wide, $place, $ms: ${a.far}")
                }
                last = now
            }
            assertNull(way.leaves(way.gone).bird)
            assertFalse(way.leaves(way.gone - 10).bird!!.inside(seen, 53, 42), "$wide, $place: it has left")
        }
    }

    @Test fun `nothing of it jumps`() {
        for (wide in widths) {
            val way = way(wide)
            fun steady(at: (Long) -> HuginnWay.On?, to: Long, what: String) = (0..to step 33).map(at).zipWithNext().forEach { (a, b) ->
                if (a != null && b != null && abs(a.x - b.x) < wide) assertTrue(abs(a.x - b.x) <= 14 && abs(a.y - b.y) <= 6, "$wide, $what: $a, $b")
            }
            steady({ way.comes(it).bird }, way.sits + 1_000, "coming")
            steady({ way.comes(it).far }, way.sits, "far off")
            steady({ way.leaves(it).bird }, way.gone, "leaving")
        }
    }

    @Test fun `it sets its lantern down where that stands`() {
        val way = way()
        val before = assertNotNull(way.comes(way.setsDown - 1).bird)
        val after = assertNotNull(way.comes(way.setsDown).bird)
        for (it in listOf(before, after)) assertTrue(abs(it.x - lamp.first) < 1 && abs(it.y - (lamp.second - 16)) < 1, "its claws are round the ring of it: $it")
        assertEquals(listOf(HuginnWay.FLIES, HuginnWay.LANDS), listOf(before.clip, after.clip))
        assertEquals(listOf(false, true), listOf(way.comes(way.setsDown - 1).lamp, way.comes(way.setsDown).lamp))
        // And from then on it is there, and so is Huginn.
        for (ms in listOf(way.sits, way.sits + 1, way.sits + 3_600_000)) {
            assertEquals(HuginnWay.Moment(HuginnWay.On(BuddyClips.NOW, ms - way.sits, 404f, 146f), lamp = true), way.comes(ms))
        }
    }

    @Test fun `it takes it with it as it leaves`() {
        val way = way()
        assertEquals(404f to 146f, assertNotNull(way.leaves(0).bird).let { it.x to it.y })
        assertTrue(way.leaves(0).lamp)
        val all = (0 until way.gone step 10).map { way.leaves(it) }
        val takes = all.indexOfFirst { !it.lamp }
        assertTrue(all.drop(takes).none { it.lamp }, "it does not come back for it")
        val it = assertNotNull(all[takes].bird)
        assertTrue(it.clip == HuginnWay.FLIES && abs(it.x - lamp.first) < 1 && abs(it.y - (lamp.second - 16)) < 1, "$it")
        assertTrue(all.drop(takes).zipWithNext().all { (a, b) -> b.bird!!.x < a.bird!!.x && b.bird!!.y < a.bird!!.y }, "up, and away to the left")
        assertEquals(HuginnWay.Moment(), way.leaves(way.gone + 5_000))
    }

    @Test fun `far off it is in what is seen of the sky`() {
        // Its place on each of the roofs and on the fence, and the first row that is seen at the least then.
        for ((place, top) in listOf((404 to 146) to 68, (705 to 171) to 93, (539 to 177) to 99, (534 to 179) to 101, (414 to 204) to 126)) {
            val far = way(216, place, place.first - 18 to place.second).let { way -> (0..way.sits step 20).mapNotNull { way.comes(it).far } }
            assertTrue(far.all { it.y - 22 >= top }, "$place: ${far.minOf { it.y }}")
            assertTrue(far.all { it.y <= maxOf(118, place.second - 48) }, "$place: ${far.maxOf { it.y }}")
        }
    }

    @Test fun `its pictures say how large it is, and where its lantern is held`() {
        fun sheet(size: Int, foot: List<Int>, clips: List<String>, knot: List<Int> = emptyList(), box: IntRange = 2..size - 3) = BuddySheet(
            key = "k", size = size, foot = foot, knot = knot, palette = mapOf("a" to "#404060"),
            frames = listOf(List(size) { row -> if (row in box) ".".repeat(box.first) + "a".repeat(box.last - box.first + 1) + ".".repeat(size - 1 - box.last) else ".".repeat(size) }),
            clips = clips.associateWith { listOf(listOf(0.0, 100.0)) },
        )
        val all = listOf(BuddyClips.NOW, HuginnWay.LOW_HEAD, HuginnWay.SAYS, HuginnWay.FLIES, HuginnWay.HOLDS_STILL, HuginnWay.LANDS)
        val bird = sheet(104, listOf(53, 56), all)
        val lantern = sheet(82, listOf(40, 48), listOf(BuddyClips.NOW), knot = listOf(40, 32))
        val sheets = HuginnSheets(bird, sheet(35, listOf(19, 22), listOf(BuddyClips.NOW)), lantern)
        assertTrue(sheets.sound)
        val way = sheets.way(at, lamp, seen(216))
        assertEquals(lamp.second - 16f, assertNotNull(way.comes(way.setsDown).bird).y, 0.5f)
        val from = assertNotNull(way.comes(0).bird)
        assertTrue(from.x - (53 - 2) > seen(216).last, "$from")
        for (missing in all) assertFalse(sheets.copy(bird = sheet(104, listOf(53, 56), all - missing)).sound, missing)
        assertFalse(sheets.copy(lamp = lantern.copy(frames = emptyList())).sound)
    }
}
