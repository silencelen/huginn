package com.silencelen.huginn

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.ui.BuddyBrings
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.RavenComes
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Huginn brings the first egg ([RavenComes]). */
class RavenComesTest {
    private fun way(near: Int = 20, far: Int = 90) = RavenComes(near, far, knot = 44, bow = 900, toes = 1)
    private val RavenComes.all get() = (0..ends step 16).map(::at)

    @Test fun `it flies in from beyond the edge with the egg in its claws, and nothing jumps on the way`() {
        for ((near, far) in listOf(20 to 90, 20 to 60, 40 to 180, 8 to 22, 160 to 400)) {
            val way = way(near, far)
            val first = way.at(0)
            assertTrue(assertNotNull(first.raven).x > near + 50, "$near: its beak is out of sight")
            assertEquals(first.raven.x to first.raven.y + 44, first.egg.x to first.egg.y, "under its claws")
            way.all.zipWithNext { a, b ->
                val (r, s) = (a.raven ?: return@zipWithNext) to (b.raven ?: return@zipWithNext)
                assertTrue(hypot(s.x - r.x, s.y - r.y) <= 0.02f * (far + 200), "$far: from $r to $s")
                assertTrue(hypot(b.egg.x - a.egg.x, b.egg.y - a.egg.y) <= 0.02f * (near + 200))
            }
        }
    }

    @Test fun `the egg is never under the ground, and once it is down it stays`() {
        val way = way()
        assertTrue(way.all.all { it.egg.y <= 0f && it.egg.x >= 0f })
        for (ms in RavenComes.DOWN_MS..way.ends + 1000 step 50) assertEquals(RavenComes.On(BuddyClips.WAITING, 0, 0f, 0f), way.at(ms).egg)
        assertTrue(abs(way.at(RavenComes.DOWN_MS - 16).egg.x) < 1f && abs(way.at(RavenComes.DOWN_MS - 16).egg.y) < 3f)
    }

    @Test fun `it comes to stand beyond it, turns to it, bows once, and takes the cloth along`() {
        val way = way()
        val stands = way.at(RavenComes.LANDS_MS)
        assertEquals(BuddyClips.NOW to -1f, stands.raven?.let { it.clip to it.y }, "its toes on the ground")
        assertEquals(-50f, stands.raven?.x)
        assertNotNull(stands.cloth, "it is round the egg still")
        assertTrue(way.all.all { it.raven == null || it.raven.turned == (it.raven.clip != RavenComes.FLIES) }, "it looks where it flies, and at the egg while it stands")
        val bows = way.all.map { it.raven?.clip == RavenComes.BOWS }
        assertEquals(1, bows.zipWithNext().count { (a, b) -> !a && b })
        assertNull(way.at(RavenComes.BOWS_MS + 899).cloth)
        val goes = way.at(way.leaves + 1000)
        assertEquals(RavenComes.EMPTY, goes.cloth?.clip)
        assertEquals(goes.raven?.let { it.x to it.y + 44 }, goes.cloth?.let { it.x to it.y }, "by its knot")
        val last = way.at(way.ends)
        assertEquals(RavenComes.Moment(null, last.egg, null), last)
        val before = assertNotNull(way.at(way.ends - 16).raven)
        assertTrue(before.x < -90 - 40 && before.y < -55, "out of sight, over the chats: $before")
    }

    @Test fun `it is out of sight before it comes and after it has gone, however far it reaches`() {
        val way = RavenComes(20, 90, knot = 44, bow = 900, beak = 70, tail = 80)
        assertEquals(20f + 70 + 1, way.at(0).raven?.x)
        assertTrue(way.at(way.ends - 1).raven!!.x < -90 - 79)
    }

    @Test fun `where the edge is near it stands closer, and never in the egg`() {
        for (far in 0..120) assertTrue(way(far = far).at(RavenComes.LANDS_MS).raven!!.x in -50f..-42f)
        assertEquals(-50f, way(far = 90).at(5000).raven!!.x)
        assertEquals(-46f, way(far = 76).at(5000).raven!!.x, "most of its tail is in view")
    }

    @Test fun `without a picture for every part of it there is none of it`() {
        val steps = listOf(listOf(0.0, 100.0))
        fun sheet(size: Int, vararg clips: String) = BuddySheet("k", size, mapOf("a" to "#112233"), listOf(List(size) { y -> if (y in 4..<size) "a".repeat(size) else ".".repeat(size) }), clips.associateWith { steps }, listOf(size / 2, size - 1))
        val (raven, cloth) = sheet(96, RavenComes.FLIES, BuddyClips.NOW, RavenComes.BOWS) to sheet(54, BuddyClips.NOW, RavenComes.EMPTY)
        assertTrue(BuddyBrings(raven, cloth).sound)
        assertEquals(49, BuddyBrings(raven, cloth).knot, "from its foot up to where it begins")
        assertEquals(45, BuddyBrings(raven, cloth.copy(knot = listOf(27, 8))).knot, "or to where the server says it is held")
        for (clip in raven.clips.keys) assertTrue(!BuddyBrings(raven.copy(clips = raven.clips - clip), cloth).sound, clip)
        for (clip in cloth.clips.keys) assertTrue(!BuddyBrings(raven, cloth.copy(clips = cloth.clips - clip)).sound, clip)
        assertTrue(!BuddyBrings(raven.copy(frames = emptyList()), cloth).sound)
    }
}
