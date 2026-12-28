package com.silencelen.huginn

import com.silencelen.huginn.ui.BookOut
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.DoorWay
import com.silencelen.huginn.ui.GardenWords
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The way in at a door of the garden, and a book on its way out of the shelf. */
class DoorWayTest {
    private val frames = 0L..DoorWay.NEAR_MS step 16

    @Test
    fun `they come closer all the way and the door opens before the room is there`() {
        assertEquals(0f, DoorWay.near(0))
        assertEquals(1f, DoorWay.near(DoorWay.NEAR_MS))
        assertEquals(1f, DoorWay.near(DoorWay.NEAR_MS * 3))
        assertTrue(frames.map(DoorWay::near).zipWithNext().all { (a, b) -> b > a })
        // Slowly at first and at the end.
        assertTrue(DoorWay.near(160) < 0.04f && DoorWay.near(DoorWay.NEAR_MS - 160) > 0.96f)
        assertEquals(0f, DoorWay.open(DoorWay.OPENS_MS))
        assertTrue(DoorWay.open(DoorWay.IN_MS) > 0.8f, "nobody walks through a door that is shut")
        assertEquals(1f, DoorWay.open(DoorWay.OPEN_MS))
        assertTrue(DoorWay.OPEN_MS < DoorWay.NEAR_MS)
    }

    @Test
    fun `there is never anything beside the picture wherever the door is`() {
        val long = 1_000f
        for (at in listOf(0f, 3f, 90f, 260f, 500f, 740f, 998f, 1_000f)) for (ms in frames) {
            val near = DoorWay.near(ms)
            val (times, moved) = DoorWay.times(near) to DoorWay.moved(at, long, near)
            assertTrue(moved <= 0.01f && long * times + moved >= long - 0.01f, "$at after $ms: $moved, $times")
        }
        assertEquals(0f, DoorWay.moved(300f, long, 0f))
        assertEquals(5f, DoorWay.times(1f))
    }

    @Test
    fun `the door comes to the middle and does not go away from it on the way there`() {
        val long = 1_000f
        for (at in listOf(110f, 300f, 500f, 830f)) {
            val seen = frames.map { DoorWay.near(it) }.map { at * DoorWay.times(it) + DoorWay.moved(at, long, it) }
            assertTrue(abs(seen.last() - 500f) < 1f, "$at: ${seen.last()}")
            assertTrue(seen.zipWithNext().all { (a, b) -> abs(b - 500f) <= abs(a - 500f) + 0.01f }, "$at")
        }
    }

    private val room = BubbleBox(8, 76, 352, 472)

    @Test
    fun `a book that is out is before its shelf and whole in the view`() {
        assertEquals(BubbleBox(132, 175, 234, 307), BookOut.large(BubbleBox(171, 160, 195, 205), 102, 132, 15, room))
        for (x in listOf(-20, 0, 4, 170, 340, 356, 380)) for (y in listOf(20, 160, 300, 440)) {
            val large = BookOut.large(BubbleBox(x, y, x + 24, y + 45), 102, 132, 15, room)
            assertTrue(room.holds(large) && large.wide == 102 && large.tall == 132, "$x, $y: $large")
        }
        // Where there is less room than that its upper left corner is seen.
        assertEquals(BubbleBox(8, 76, 110, 208), BookOut.large(BubbleBox(20, 90, 44, 135), 102, 132, 15, BubbleBox(8, 76, 60, 120)))
    }

    @Test
    fun `it grows from its place on the shelf to where it is out`() {
        val (spine, large) = BubbleBox(171, 160, 195, 205) to BubbleBox(132, 175, 234, 307)
        assertEquals(spine, BookOut.at(spine, large, 0f))
        assertEquals(large, BookOut.at(spine, large, 1f))
        val all = (0..10).map { BookOut.at(spine, large, it / 10f) }
        assertTrue(all.zipWithNext().all { (a, b) -> b.wide > a.wide && b.tall > a.tall })
    }

    @Test
    fun `it is a poem or a story and an older server does not say`() {
        assertEquals(listOf("a poem", "a story", null), listOf("poem", "story", "").map { GardenWords.form(it, new = false) })
        assertEquals(listOf("a new poem", "a new story", null), listOf("poem", "story", "").map { GardenWords.form(it, new = true) })
    }
}
