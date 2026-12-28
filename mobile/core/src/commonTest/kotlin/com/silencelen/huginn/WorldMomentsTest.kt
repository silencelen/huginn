package com.silencelen.huginn

import com.silencelen.huginn.ui.GameEar
import com.silencelen.huginn.ui.GardenDig
import com.silencelen.huginn.ui.GardenFetch
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenKite
import com.silencelen.huginn.ui.GardenLift
import com.silencelen.huginn.ui.GardenRoast
import com.silencelen.huginn.ui.GardenSeek
import com.silencelen.huginn.ui.GardenSky
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenThrow
import com.silencelen.huginn.ui.Heard
import com.silencelen.huginn.ui.RavenComes
import com.silencelen.huginn.ui.RavenHeard
import com.silencelen.huginn.ui.WorldPiece
import com.silencelen.huginn.ui.WorldPiece.BOUNCE
import com.silencelen.huginn.ui.WorldPiece.BROUGHT
import com.silencelen.huginn.ui.WorldPiece.CAUGHT
import com.silencelen.huginn.ui.WorldPiece.DIG
import com.silencelen.huginn.ui.WorldPiece.FALLS
import com.silencelen.huginn.ui.WorldPiece.FLUTTER
import com.silencelen.huginn.ui.WorldPiece.FOUND
import com.silencelen.huginn.ui.WorldPiece.HISS
import com.silencelen.huginn.ui.WorldPiece.LIFT
import com.silencelen.huginn.ui.WorldPiece.RUSTLE
import com.silencelen.huginn.ui.WorldPiece.THROWN
import com.silencelen.huginn.ui.WorldPiece.TREASURE
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What there is to be heard of what somebody plays with the buddy: each thing once, at the moment it is seen. */
class WorldMomentsTest {
    private val rows = 226..252
    private val bushes = listOf(204 to 244, 249 to 247, 294 to 244)

    /** All that is heard of [game], picture by picture, and when. A game does not go back: whoever wants to know how it was then has to look as it [sounds]. */
    private fun heard(game: GardenGame, frame: Long = 16, sounds: (GardenGame.Moment) -> Unit = {}, at: (Long) -> Unit = {}): List<Pair<Long, Heard>> = buildList {
        val ear = GameEar()
        var ms = 0L
        while (ms < 60_000) {
            at(ms)
            val now = game.at(ms)
            ear.sees(now, 5_000 + ms).forEach { add(ms to it); sounds(now) }
            if (now.over) break
            ms += frame
        }
        assertEquals(emptyList(), ear.sees(null, 5_000 + ms), "with the last picture of it nothing is heard")
    }
    private fun List<Pair<Long, Heard>>.pieces() = map { it.second.piece }

    @Test
    fun `a ball is thrown and touches the ground three times and is caught and brought`() {
        for (frame in listOf(16L, 33L, 50L)) {
            val game = GardenFetch(310 to 248, GardenThrow(310, 0, 390, 44), GardenSpot(286, 240), rows, 35f)
            val all = heard(game, frame)
            assertEquals(listOf(THROWN, BOUNCE, BOUNCE, BOUNCE, CAUGHT, BROUGHT), all.pieces(), "$frame ms from one picture to the next")
            assertEquals(listOf(0, 1, 2), all.filter { it.second.piece == BOUNCE }.map { it.second.which })
            // It is on the ground as that is heard.
            for ((ms, _) in all.filter { it.second.piece == BOUNCE }) assertTrue((ms - 2 * frame..ms).any { game.at(it).ball!!.up <= 2 }, "$ms")
        }
    }

    @Test
    fun `they look behind a bush and it is not there and then it is`() {
        val game = GardenSeek(bushes, 1, GardenSpot(286, 240), high = 28, towards = 249, rows = rows)
        val (wrong, right) = GardenSeek.HIDDEN_MS + 500 to GardenSeek.HIDDEN_MS + 1_900
        val all = heard(game) { ms -> if (ms in wrong until wrong + 16) game.touch(0, ms); if (ms in right until right + 16) game.touch(1, ms) }
        assertEquals(listOf(FOUND), all.pieces().filter { it != RUSTLE })
        // All of them move as it goes behind one: that is softer than what their own hand does.
        val (own, soft) = all.filter { it.second.piece == RUSTLE }.partition { it.second.loud == 1f }
        assertEquals(2, own.size, "$all")
        assertTrue(abs(own[0].first - wrong) <= 32 && abs(own[1].first - right) <= 32, "$own")
        assertTrue(soft.first().first < wrong, "$soft")
        val found = all.last { it.second.piece == FOUND }
        assertTrue(abs(found.first - right) <= 32 && found.second.after in 1..300, "there it is, a moment after the leaves: $found")
    }

    @Test
    fun `while nobody has found it a bush says now and then that it is there`() {
        val game = GardenSeek(bushes, 1, GardenSpot(286, 240), high = 28, towards = 249, rows = rows)
        val all = heard(game).filter { it.first in GardenSeek.HIDDEN_MS + 100 until GardenSeek.HIDDEN_MS + 9_000 }
        assertTrue(all.isNotEmpty() && all.pieces().all { it == RUSTLE } && all.all { it.second.loud < 1f }, "$all")
        assertTrue(all.zipWithNext().all { (a, b) -> b.first - a.first > 3_000 }, "$all")
    }

    @Test
    fun `it is lifted and falls the harder the higher it was`() {
        fun falls(up: Float): List<Heard> = GardenLift(GardenSpot(286, 240), rows, 160..781).let { game -> heard(game) { ms -> if (ms == 320L) game.by(0f, -up); if (ms == 960L) game.letGo(ms) } }.map { it.second }
        assertEquals(listOf(Heard(LIFT), Heard(FALLS, 0)), falls(0f))
        assertEquals(listOf(Heard(LIFT), Heard(FALLS, 1)), falls(30f))
        assertEquals(listOf(Heard(LIFT), Heard(FALLS, 2)), falls(90f))
    }

    @Test
    fun `what they roast hisses once as it is golden`() {
        val game = GardenRoast(GardenSpot(1_100, 226), 1_078 to 226, right = false, pace = 28f, chance = 0f)
        val seen = ArrayList<GardenRoast.Done?>()
        val all = heard(game, sounds = { seen += (it.toy as GardenRoast.Now).sweet })
        assertEquals(listOf(HISS), all.pieces())
        assertEquals(listOf<GardenRoast.Done?>(GardenRoast.Done.GOLDEN), seen.toList())
    }

    @Test
    fun `it digs three times in each hole and what that sounds like says how near it is`() {
        val game = GardenDig(GardenSpot(2_100, 240), 2_060..2_280, 244..256, 2_200 to 250, 28f)
        val points = listOf(2_080 to 250, 2_140 to 250, 2_170 to 250, 2_196 to 252)
        val all = heard(game) { ms -> points.forEachIndexed { n, (x, y) -> if (ms == 1_600L + n * 8_000) assertTrue(game.point(x, y, ms)) } }
        assertEquals((0..3).flatMap { n -> List(3) { Heard(DIG, n, after = it * (GardenDig.DIGS_MS / 3)) } } + Heard(TREASURE), all.map { it.second })
        val (opens, _) = all.last()
        assertTrue((game.at(opens).toy as GardenDig.Now).chest?.open != null && (game.at(opens - 16).toy as GardenDig.Now).chest?.open == null)
    }

    @Test
    fun `a kite is heard as it goes up`() {
        val game = GardenKite(GardenSpot(2_090, 244), 2_118 to 244, 1_960..2_280, 1, { GardenSky(2_040..2_260, top = 40) }, 28f)
        val seen = ArrayList<Boolean>()
        val all = heard(game, sounds = { seen += (it.toy as GardenKite.Now).held }) { ms -> if (ms == 9_600L) game.ends(ms) }
        assertEquals(listOf(FLUTTER), all.pieces())
        assertEquals(listOf(true), seen.toList(), "it is in their hand")
    }

    @Test
    fun `whoever comes while something is played hears nothing of what has been`() {
        val game = GardenFetch(310 to 248, GardenThrow(310, 0, 390, 44), GardenSpot(286, 240), rows, 35f)
        val ear = GameEar()
        assertEquals(emptyList(), ear.sees(game.at(game.long - 1_000), 0))
    }

    @Test
    fun `all of the raven is heard in its order and nothing of it twice`() {
        val all = (0L..12_000L step 16).flatMap { ms -> RavenHeard.between(ms - 16, ms).map { ms to it.piece } }
        assertEquals(List(4) { WorldPiece.FLAP } + listOf(WorldPiece.EGG_DOWN, WorldPiece.FLAP, WorldPiece.LANDS, WorldPiece.CROAK), all.map { it.second })
        assertTrue(abs(all.first { it.second == WorldPiece.EGG_DOWN }.first - RavenComes.DOWN_MS) < 60)
        assertTrue(abs(all.first { it.second == WorldPiece.LANDS }.first - RavenComes.LANDS_MS) < 32)
        assertEquals(emptyList(), RavenHeard.between(300, 300))
    }
}
