package com.silencelen.huginn

import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenWork
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenLand
import com.silencelen.huginn.ui.GardenMusic
import com.silencelen.huginn.ui.GardenSound
import com.silencelen.huginn.ui.TuneSound
import com.silencelen.huginn.ui.TuneSound.RATE
import com.silencelen.huginn.ui.TuneVoice
import com.silencelen.huginn.ui.bars
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The music there is in the garden on a Sunday: a tune, softly, again and again, among all else there is to be heard. */
class GardenMusicTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
    private fun work(id: String, vararg notes: String) = json.decodeFromString<GardenWork>("""{"id":"$id","kind":"tune","instrument":"flute","notes":[${notes.joinToString { "[\"$it\",4]" }}]}""")
    private val tune = GardenMusic.of(work("w2", "C4", "E4", "G4", "C5", "B4", "G4", "F4", "D4"))!!
    private val other = GardenMusic.of(work("w3", "A3", "C4", "E4", "A4", "G4", "E4", "C4", "A3"))!!

    /** So many seconds of it. */
    private fun heard(seconds: Double, around: (Double) -> GardenAround?): ShortArray {
        var n = 0
        val sound = GardenSound(5) { around(n / RATE.toDouble()) }
        val all = ShortArray((seconds * RATE).toInt())
        while (n < all.size) { val part = ShortArray(minOf(1_000, all.size - n)); sound.next(part); part.copyInto(all, n); n += part.size }
        return all
    }
    private fun ShortArray.part(from: Double, to: Double) = copyOfRange((from * RATE).toInt(), (to * RATE).toInt().coerceAtMost(size))
    private fun ShortArray.loud(): Double = sqrt(sumOf { it.toDouble() * it } / size)

    /** How much half a second of this from [at] on is like that of [other] from [from] on: 1 is all the same. */
    private fun ShortArray.like(other: ShortArray, at: Int, from: Int): Double {
        val many = minOf(RATE / 2, size - at, other.size - from)
        var (both, a, b) = listOf(0.0, 0.0, 0.0)
        for (i in 0 until many) { val (x, y) = this[at + i].toDouble() to other[from + i].toDouble(); both += x * y; a += x * x; b += y * y }
        return both / sqrt((a * b).coerceAtLeast(1.0))
    }

    @Test
    fun it_is_the_tune_and_as_soft_as_music_from_over_there() {
        val it = heard(3.5) { GardenAround(music = tune) }
        assertTrue(it.take(RATE / 300).all { v -> abs(v.toInt()) < 100 }, "it begins with ${it.take(8)}")
        for (at in listOf(1.0, 2.0, 2.9)) (at * RATE).toInt().let { n -> assertTrue(it.like(tune.samples, n, n) > 0.9, "after $at s: ${it.like(tune.samples, n, n)}") }
        val beside = it.part(1.0, 3.5).loud() / tune.samples.part(1.0, 3.5).loud()
        assertTrue(beside in 0.15..0.33, "so loud beside one that somebody has asked for: $beside")
        // It is played by what the buddy has in its hands, whatever it was written for.
        assertEquals(TuneSound.samples(work("w2", "C4", "E4", "G4", "C5", "B4", "G4", "F4", "D4").bars(), TuneVoice.GUITAR).toList(), tune.samples.toList())
    }

    @Test
    fun after_a_rest_it_is_played_again() {
        val long = tune.samples.size
        val it = heard(2.6 * long / RATE + 12) { GardenAround(music = tune) }
        // Where it begins once more: as soon as there is something after the rest.
        val rests = (long until it.size).first { n -> abs(it[n].toInt()) > 60 }
        assertTrue((rests - long) / RATE.toDouble() in 2.0..8.0, "it rests for ${(rests - long) / RATE.toDouble()} s")
        assertTrue(it.copyOfRange(long + RATE / 5, rests - RATE / 20).all { v -> abs(v.toInt()) < 30 })
        val again = (rests - 200..rests + 200).maxBy { n -> it.like(tune.samples, n + RATE, RATE) }
        assertTrue(it.like(tune.samples, again + RATE, RATE) > 0.9 && it.like(tune.samples, again + 2 * RATE, 2 * RATE) > 0.9)
    }

    @Test
    fun whoever_goes_and_comes_back_hears_it_go_on() {
        val it = heard(8.0) { t -> GardenAround(music = tune.takeIf { t !in 1.0..4.0 }) }
        assertTrue(it.part(3.0, 3.9).all { v -> v.toInt() == 0 }, "after a moment there is nothing left of it")
        val at = 5 * RATE
        val from = (0 until tune.samples.size - RATE).maxBy { from -> it.like(tune.samples, at, from).takeIf { from % 4 == 0 || it > 0.6 } ?: -1.0 }
        assertTrue(it.like(tune.samples, at, from) > 0.8 && from / RATE.toDouble() in 1.5..4.0, "it goes on where it was: ${from / RATE.toDouble()} s")
    }

    @Test
    fun nothing_cracks_as_it_comes_and_as_it_goes() {
        val always = heard(3.0) { GardenAround(music = tune) }
        val loudest = (RATE..2 * RATE).maxBy { n -> abs(always[n].toInt()) } / RATE.toDouble()
        val goes = heard(3.0) { t -> GardenAround(music = tune.takeIf { t < loudest }) }
        val new = ShortArray(always.size) { (goes[it] - always[it]).toShort() }
        fun loud(ms: Int) = (new.indexOfFirst { v -> abs(v.toInt()) > 1 } + ms * RATE / 1_000).let { new.copyOfRange(it, it + RATE / 100).loud() }
        assertTrue(loud(0) < 0.25 * (0..400 step 10).maxOf(::loud) + 3, "${loud(0)} of ${(0..400 step 10).maxOf(::loud)}")
    }

    @Test
    fun another_tune_begins_at_its_beginning_once_the_last_is_over() {
        val it = heard(9.0) { t -> GardenAround(music = if (t < 1.5) tune else other) }
        val begins = (1.5 * RATE).toInt() + 200
        val from = (begins until 5 * RATE).maxBy { n -> it.like(other.samples, n + RATE, RATE) }
        assertTrue(it.like(other.samples, from + RATE, RATE) > 0.85, "${it.like(other.samples, from + RATE, RATE)}")
        assertTrue(from / RATE.toDouble() in 1.6..4.0, "${from / RATE.toDouble()} s")
    }

    @Test
    fun all_else_there_is_to_be_heard_is_as_it_was() {
        val home = GardenAround(mapOf(GardenLand.HOME to 1f))
        val (without, with, alone) = listOf(home, home.copy(music = tune), GardenAround(music = tune)).map { on -> heard(3.0) { on } }
        assertTrue(without.indices.all { abs(with[it] - without[it] - alone[it]) <= 2 })
    }

    @Test
    fun there_is_something_to_be_heard_where_music_is() {
        assertTrue(!GardenAround(music = tune).silent && GardenAround(music = null).silent)
        // It is said as often as the picture is drawn: the same tune is the same.
        assertEquals(GardenAround(music = tune), GardenAround(music = GardenMusic("w2", tune.samples)))
        assertEquals(tune.hashCode(), GardenMusic("w2", ShortArray(3)).hashCode())
        assertNotEquals(GardenAround(music = tune), GardenAround(music = other))
        assertNotEquals(GardenAround(music = tune), GardenAround())
    }

    @Test
    fun a_work_without_a_note_is_no_music_and_the_server_says_which_it_is() {
        assertNull(GardenMusic.of(work("w4")))
        assertNull(GardenMusic.of(work("w4", "rest", "rest")))
        assertEquals("w2", json.decodeFromString<GardenBusy>("""{"does":"plays","tune":"w2"}""").tune)
        assertNull(json.decodeFromString<GardenBusy>("""{"does":"plays","tune":null}""").tune)
        assertNull(json.decodeFromString<GardenBusy>("""{"does":"stars"}""").tune)
    }
}
