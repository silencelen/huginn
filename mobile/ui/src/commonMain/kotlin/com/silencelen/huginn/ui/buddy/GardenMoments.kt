package com.silencelen.huginn.ui.buddy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.ui.GameEar
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenLaunch
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.Heard
import com.silencelen.huginn.ui.HuginnWay
import com.silencelen.huginn.ui.RavenHeard
import com.silencelen.huginn.ui.WorldPiece
import com.silencelen.huginn.ui.around
import com.silencelen.huginn.ui.houseOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlin.random.Random

/*
 * What there is to be heard of what goes on in the garden: all of it is taken from what the garden, the visit and the buddy's stroll
 * say of themselves, at the moment that is seen. Which of it is heard is for [GardenSounds] to say.
 */

/** Of whatever is somewhere in the garden's page: the door of a house, the ladder to its attic, how it is outside of a room, and a picture that is taken. */
@Composable
internal fun GardenSounds.Heard(visit: GardenVisit, garden: GardenState, lens: GardenLens) {
    val now by rememberUpdatedState(garden)
    LaunchedEffect(this, visit) {
        // Whoever finds themselves in a room has not come through its door just now.
        var last = visit.open
        snapshotFlow { visit.open }.collect { open ->
            if (open == last) return@collect
            val same = open != null && last?.let(::houseOf) == houseOf(open)
            last = open
            if (same) for (n in 0 until WorldPiece.RUNG.versions) play(Heard(WorldPiece.RUNG, n, after = n * RUNG_MS))
            else {
                // On the way in it was heard as it opened.
                if (visit.nears?.opened != true) play(WorldPiece.DOOR_OPEN)
                play(Heard(WorldPiece.DOOR_SHUT, after = SHUTS_MS))
            }
        }
    }
    LaunchedEffect(this, visit) { snapshotFlow { visit.nears?.takeIf { it.opened } }.collect { if (it != null) play(WorldPiece.DOOR_OPEN) } }
    LaunchedEffect(this, visit) { snapshotFlow { visit.open?.let { now.land?.outside(it, visit.middles[null]) } }.distinctUntilChanged().collect(::within) }
    DisposableEffect(this, visit) { onDispose { within(null) } }
    LaunchedEffect(this, lens) { snapshotFlow { lens.shot != null }.collect { if (it) play(WorldPiece.CLICK) } }
    LaunchedEffect(this, visit) {
        var last = visit.print
        snapshotFlow { visit.print }.collect { if (it != null && it !== last) play(WorldPiece.PRINT); last = it }
    }
}

/** How it is outside of the room [open]: where its door is. Where that is not known it is where they were last ([middle]). */
private fun GardenPicture.outside(open: String, middle: Float?): GardenAround {
    val door = places.firstOrNull { it.of == GardenPlace.HOUSE && it.house == houseOf(open) || it.of == GardenPlace.SHELTER && it.shelter == houseOf(open) }
    val x = door?.let { it.x + it.wide / 2 } ?: middle?.toInt() ?: 0
    return around(x - ROUND_DOOR..x + ROUND_DOOR, fire = false)
}

/**
 * What they have heard already of what goes on out here. It belongs to the buddy's stroll and to Huginn's visit, and not to the view: with every
 * size of the window there is another one of those, and a game goes on in it.
 */
private class GardenEar {
    val game = GameEar()

    /** They are glad at their party. */
    var glad = false

    /** So many lanterns are lit, and the last of the rockets, which open at these times. */
    var lit = 0
    var rocket = -1L
    var opens = emptyList<Long>()

    /** On a ladder: the row the buddy is in, and how many of its rungs have been heard, the last of them when. */
    var row: Int? = null
    var rungs = 0
    var at = 0L
}

/** So many beats of Huginn's wings have been heard, and when the next one is. */
private class Wings { var beats = 0; var next = 0L }

/** Of what the buddy, Huginn and somebody's hand do out here, for as long as this [isNow] the view of where they are. */
@Composable
internal fun GardenView.Heard(sounds: GardenSounds, stroll: GardenStroll, garden: GardenState, keeper: GardenKeeper, huginn: HuginnHere, playing: StateFlow<Boolean>, clock: () -> Long, isNow: () -> Boolean) {
    val shown by rememberUpdatedState(isNow)
    fun hears(heard: Heard) { if (shown()) sounds.play(heard) }
    val ear = remember(stroll) { GardenEar() }
    LaunchedEffect(this, sounds, stroll) { stroll.play.collect { for (one in ear.game.sees(it, clock())) hears(one) } }
    LaunchedEffect(this, sounds, stroll) { climbs(stroll, ear, clock, ::hears) }
    LaunchedEffect(this, sounds, stroll) {
        // It has grown, or the candles are out: all of them are glad.
        stroll.feast.collect { now ->
            val glad = now?.glitters != null || (now?.cake ?: -1) >= 0
            if (glad && !ear.glad) hears(Heard(WorldPiece.PARTY))
            // It is over, or it has broken off: what is still to be heard of its music by then goes with it.
            if (now == null && ear.glad) sounds.ends(WorldPiece.PARTY)
            ear.glad = glad
        }
    }
    DisposableEffect(sounds, stroll) { onDispose { if (ear.glad) sounds.ends(WorldPiece.PARTY) } }
    LaunchedEffect(this, sounds, stroll) {
        stroll.lights.collect { val lit = it?.lit ?: 0; if (lit > ear.lit) hears(Heard(WorldPiece.LANTERN, (lit - 1) % WorldPiece.LANTERN.versions)); ear.lit = lit }
    }
    // The rockets the buddy lights: each is heard a while after it has been seen to open.
    val rockets by rememberUpdatedState(garden.rocketing())
    LaunchedEffect(this, sounds, stroll) {
        stroll.rockets.collect { now ->
            rockets?.let { ear.opens = it.of.opens.map { one -> one.goes + GardenLaunch.UP_MS + FAR_MS } }
            val lit = now?.lit ?: -1
            if (ear.opens.any { it in ear.rocket + 1..lit }) hears(Heard(WorldPiece.FIREWORK))
            ear.rocket = lit
        }
    }
    val fires = garden.garden?.fireworks?.takeIf { it.size == 2 }
    LaunchedEffect(this, sounds, fires) {
        // As long as there are any, one opens over them again and again.
        val on = fires?.let { (from, to) -> (clock() - keeper.age(garden)).let { it + from + GardenLaunch.UP_MS + FAR_MS..it + to + GardenLaunch.UP_MS + FAR_MS } } ?: return@LaunchedEffect
        if (still) return@LaunchedEffect
        while (clock() <= on.last) {
            delay((on.first - clock()).coerceIn(BURSTS_MS.first + Random.nextLong(BURSTS_MS.last - BURSTS_MS.first), 60_000))
            playing.first { it }
            if (clock() in on) hears(Heard(WorldPiece.FIREWORK))
        }
    }
    val wings = remember(huginn) { Wings() }
    LaunchedEffect(this, sounds, huginn) {
        // It is heard once it is near: over the hills it is only seen.
        snapshotFlow { huginn.flight?.takeIf { !it.leaves }?.let { it.ms to it.moment.bird } }.collect { on ->
            val bird = on?.second
            if (bird == null) { wings.beats = 0; wings.next = 0; return@collect }
            // The last of them is there as it sets off from its lantern to its place.
            val last = WorldPiece.FLAP.versions - 1
            if (bird.clip == HuginnWay.LANDS) { if (wings.beats <= last) hears(Heard(WorldPiece.FLAP, last)); wings.beats = last + 1 }
            else if (bird.clip == HuginnWay.FLIES && on.first >= wings.next && wings.beats < last) { hears(Heard(WorldPiece.FLAP, wings.beats++)); wings.next = on.first + BEATS_MS }
        }
    }
    // A flag that is up as somebody comes has not gone up before them.
    val flags = garden.news.filter { it.carried }.mapTo(HashSet()) { it.building }
    val were = remember { arrayOfNulls<Set<String>>(1) }
    LaunchedEffect(flags) {
        val new = were[0]?.let { flags - it }.orEmpty()
        were[0] = flags
        if (!still && garden.land?.places.orEmpty().any { it.of == GardenPlace.HOUSE && it.house in new && it.x + it.wide / 2 in looks() }) hears(Heard(WorldPiece.NEW_WORK))
    }
}

/** It goes up its ladder, or down: the first rungs of that are heard. */
private suspend fun GardenView.climbs(stroll: GardenStroll, ear: GardenEar, clock: () -> Long, hears: (Heard) -> Unit): Unit = stroll.at.collect { spot ->
    val on = spot?.takeIf { it.ladder != null && !it.inside && it.x in looks() }?.y
    if (on != null && ear.row != null && on != ear.row) {
        val now = clock()
        if (now - ear.at > RESTS_MS) ear.rungs = 0
        ear.at = now
        if (ear.rungs < WorldPiece.RUNG.versions) hears(Heard(WorldPiece.RUNG, ear.rungs))
        ear.rungs++
    }
    ear.row = on
}

/** What is heard of Huginn as it brings the first egg, from one moment of that to another. From the left it comes the other way round. */
internal fun GardenSounds.brings(from: Long, to: Long, fromLeft: Boolean) = RavenHeard.between(from, to).forEach { anywhere(it, turned = fromLeft) }

/** Whoever pets one of the old ones hears it purr, lower than its children do: with that, [press] is what they do. */
@Composable
internal fun purring(press: () -> Unit): () -> Unit {
    val sounds = LocalGardenSounds.current
    return { sounds?.play(WorldPiece.OLD_PURR); press() }
}

/** A door shuts so long after it has opened. */
private const val SHUTS_MS = 750L

/** From one rung to the next, for somebody who goes up themselves; and after so long without one the buddy begins to climb anew. */
private const val RUNG_MS = 260L
private const val RESTS_MS = 1_200L

/** So many columns to each side of a door are heard behind it. */
private const val ROUND_DOOR = 70

/** What opens far away is heard so much later, and in fireworks that others light one is after the other in this time. */
private const val FAR_MS = 700L
private val BURSTS_MS = 450L..1_500L

/** From one beat of Huginn's wings to the next. */
private const val BEATS_MS = 630L
