package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenMoving
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenLadder
import com.silencelen.huginn.ui.GardenParty
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStretch
import com.silencelen.huginn.ui.GardenWay
import com.silencelen.huginn.ui.extent
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/*
 * The buddy's trips, to be seen: what is there with it by the sea, in the woods or in the mountains, it in its bed there, and
 * how it tells of that at home. So is what it has with it while it builds something at home. And what moves in those lands by itself.
 */

/** Where the buddy is, as the garden has it. */
internal sealed interface Whereabouts {
    /** The room it has where it is on its trip. Null: it is on none. */
    val shelter: String? get() = null

    /** At home, or on its way out of there or back. */
    data object Home : Whereabouts

    /** Out on its trip, at its place there. */
    class Out(val on: GardenOuting, val at: Pair<Int, Int>) : Whereabouts {
        override val shelter: String get() = on.shelter
        override fun toString(): String = "out ${on.seq}"
    }

    /** The same, in the room it has there. */
    class Inside(val on: GardenOuting) : Whereabouts {
        override val shelter: String get() = on.shelter
        override fun toString(): String = "inside ${on.seq}"
    }

    /** It has left just now, and the server has not said yet where it is. */
    data object Between : Whereabouts
}

internal fun GardenState.whereabouts(): Whereabouts {
    val on = garden?.outing?.takeIf { it.isOut && !it.now } ?: return Whereabouts.Home
    if (on.inside) return Whereabouts.Inside(on)
    return on.at?.place()?.let { Whereabouts.Out(on, it) } ?: Whereabouts.Between
}

/** The rooms it has on its trips. */
internal fun GardenState.shelters(): Set<String> = land?.places.orEmpty().filter { it.of == GardenPlace.SHELTER }.mapTo(HashSet()) { it.shelter }

/** In a word what it is at at home, and where. Null: at nothing, or it is not there. */
internal fun GardenState.atHome(): String? = garden?.busy?.takeIf { whereabouts() == Whereabouts.Home }?.let { "${it.does} ${it.at}" }

/**
 * What the buddy is at in one place, on its trip or at home: where that is, what is there with it, and the [way] it goes along from
 * there. All of that is as it was as it set out on a way of its own, or went up its [ladder], until it is back from there.
 *
 * @param right it looks that way as it does that
 * @param tune the one it plays there
 */
internal class There(
    val at: Pair<Int, Int>, val things: List<GardenWith>, val way: List<GardenStretch>, val right: Boolean, val sheets: Map<String, BuddySheet>, val tune: String? = null, val ladder: GardenLadder? = null,
) {
    constructor(on: GardenOuting, at: Pair<Int, Int>, sheets: Map<String, BuddySheet>) : this(at, on.things, GardenWay.of(on), on.right, sheets, tune = on.tune)
    /** With something it gets up to by itself there is all of that in place of these things ([Doing]). */
    constructor(on: GardenBusy, at: Pair<Int, Int>, sheets: Map<String, BuddySheet>) : this(at, if (on.scene == null) on.things else emptyList(), GardenWay.of(on), on.right, sheets, tune = on.tune, ladder = GardenLadder.of(on.by?.place(), at))
}

/** The same, to be seen. Null: or it sleeps, or in this [visit] somebody has taken it away from that and put it down somewhere else. */
internal fun GardenState.doing(state: BuddyState, visit: GardenVisit): There? =
    garden?.busy?.takeIf { !state.asleep && !state.travels && atHome().let { on -> on != null && on != visit.left } }?.let { on -> on.at?.place()?.let { There(on, it, things) } }

/**
 * What is [there] with it: behind it, or in [front] of it.
 *
 * What it holds up is only there while it is at its place, and what is before it only while it does nothing else than that.
 * Whatever goes along with it is there on its stretches of the way. While somebody plays with it, it has none of that in its
 * hands.
 *
 * @param spot where the buddy is
 * @param rides for how long it has been on one of these stretches of its way
 */
@Composable
internal fun GardenView.With(there: There, front: Boolean, spot: State<GardenSpot?>, plays: State<Boolean>, playing: StateFlow<Boolean>, rides: (Collection<Int>) -> Long) {
    val here by remember(there.at, spot, plays) { derivedStateOf { !plays.value && spot.value?.let { !it.inside && it.x to it.y == there.at } == true } }
    val does by remember(spot) { derivedStateOf { spot.value?.clip == BuddyClips.NOW } }
    val leg by remember(spot) { derivedStateOf { spot.value?.leg } }
    val mirrored by remember(spot) { derivedStateOf { spot.value?.mirrored == true } }
    // One of the old ones who play with it there is somebody to go to ([Players]).
    for (thing in there.things) if (thing.front == front && thing.old == null) key(thing.id) {
        val sheet = there.sheets[thing.id]
        val at = thing.at.place()
        val tag = Modifier.testTag("$GARDEN_TAG.with.${thing.id}")
        if (sheet != null && at != null) when {
            // A wave rises, rolls and breaks in just the time that ride takes.
            thing.rides.isNotEmpty() -> if (leg in thing.rides) Goes(sheet, BuddyClips.NOW, playing, tag, mirrored, since = { rides(thing.rides) }) {
                spot.value?.let { (it.x + if (it.mirrored) -at.first else at.first).toFloat() to (it.y - it.up + at.second).toFloat() }
            }
            if (thing.held) here else !front || here && does -> Standing(sheet, BuddyClips.NOW, at, playing, tag)
        }
    }
}

/**
 * What of all that somebody can take hold of: its kite in the air, and what burns there, for a game with that, and its guitar, on
 * which it plays the tune it has there.
 *
 * @param offers whether this can be played now
 * @param onTune somebody would like to hear that. Null: nobody can here.
 */
@Composable
internal fun GardenView.WithToTouch(there: There, spot: State<GardenSpot?>, plays: State<Boolean>, offers: (GardenGame.Kind) -> Boolean, onPlay: (GardenGame.Kind) -> Unit, onTune: (() -> Unit)?) {
    val here by remember(there.at, spot, plays) { derivedStateOf { !plays.value && spot.value?.let { !it.inside && it.x to it.y == there.at } == true } }
    if (!here) return
    for (thing in there.things) key(thing.id) {
        val place = remember(thing, there.sheets[thing.id]) { there.sheets[thing.id]?.let { thing.place(it) } }
        if (place != null) when (thing.id) {
            // Not its string: that goes down to the buddy.
            FLYING -> if (offers(GardenGame.Kind.KITE)) Touch(place.copy(tall = minOf(place.tall, KITE_HIGH)), "Its kite", "Take the string", "$GARDEN_TAG.flying") { onPlay(GardenGame.Kind.KITE) }
            "fire" -> if (offers(GardenGame.Kind.ROAST)) Touch(place, "Its fire", "Hold something sweet over it", "$GARDEN_TAG.roast") { onPlay(GardenGame.Kind.ROAST) }
            "guitar" -> if (onTune != null) Touch(place, "Its guitar", "Hear its tune", "$GARDEN_TAG.guitar") { onTune() }
        }
    }
}

/** All of the garden that this is seen in, in the pictures of [sheet]. */
private fun GardenWith.place(sheet: BuddySheet): GardenPlace? {
    val (x, y) = at.place() ?: return null
    val of = sheet.extent(BuddyClips.NOW) ?: return null
    val (footX, footY) = sheet.foot.place() ?: (sheet.size / 2 to sheet.size - 1)
    return GardenPlace(x = x - footX + of.left, y = y - footY + of.top, wide = of.right - of.left, tall = of.bottom - of.top)
}

private const val FLYING = "flying"

/** So high is a kite, with a little air. */
private const val KITE_HIGH = 44

/**
 * What moves out there by itself, [all] of it. What is far from the view on its whole way is not there: it costs nothing then.
 *
 * What is on the sea of this [land] goes along with that, as slowly as it does, and is behind all that stands on the land.
 */
@Composable
internal fun GardenView.Moving(all: List<GardenMoving>, sheets: Map<String, BuddySheet>, playing: StateFlow<Boolean>, land: GardenPicture) {
    for (one in all) key(one.id, one.clip) {
        val sheet = sheets[one.id]
        val at = one.at.place()
        val sea = land.behind?.far?.firstOrNull { one.id in it.carries }
        if (sheet != null && at != null) if (sea == null) Moves(one, sheet, at, playing) else On(sea, land) { Moves(one, sheet, at, playing, sea) }
    }
}

@Composable
private fun GardenView.Moves(one: GardenMoving, sheet: BuddySheet, at: Pair<Int, Int>, playing: StateFlow<Boolean>, on: GardenFar? = null) {
    val near by remember(this, sheet, one.clip, at, on) {
        val steps = sheet.steps(one.clip)
        val way = at.first + (steps.minOfOrNull { it.dx } ?: 0) - sheet.size..at.first + (steps.maxOfOrNull { it.dx } ?: 0) + sheet.size
        derivedStateOf { (on?.let { (goes(it) / fit.pixel).roundToInt() } ?: 0).let { by -> looks().let { way.first + by <= it.last && way.last + by >= it.first } } }
    }
    if (near) Standing(sheet, one.clip, at, playing, Modifier.testTag("$GARDEN_TAG.moves.${one.id}"))
}

/** What burns under the chimney in a part of a room that begins at column [from]. */
@Composable
internal fun GardenView.Hearth(part: GardenPicture, from: Int, sheet: BuddySheet?, playing: StateFlow<Boolean>) {
    val (x, y) = part.fire.place() ?: return
    if (sheet != null) Standing(sheet, BuddyClips.NOW, from + x to y, playing, Modifier.testTag("$GARDEN_TAG.fire"))
}

/** It in its [bed], in a part of its room there that begins at column [from]. A press pets it, and so does a finger that strokes it, and it goes on sleeping. [onPressed] is what else comes of a press. */
@Composable
internal fun GardenView.InBed(bed: GardenPlace, from: Int, sheet: BuddySheet, words: String, name: String, playing: StateFlow<Boolean>, onPet: () -> Unit, onPressed: () -> Unit) {
    val (x, y) = bed.at.place() ?: return
    var strokes by remember { mutableLongStateOf(0) }
    var petted by remember { mutableStateOf(false) }
    Dozes(sheet, petted && sheet.steps(BuddyClips.PETTED).isNotEmpty(), from + x to y, playing, strokes) { petted = false }
    LocalGardenLens.current?.let { lens -> Among(lens.bodies, remember(this, bed, from) { { _ -> seenAt(bed, from) } }) }
    val scope = rememberCoroutineScope()
    val fling = ScrollableDefaults.flingBehavior()
    Box(
        over(bed, from).pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = words }
            .isAsked().pressable("Pet $name", null, { fit.pixel }) { strokes++; petted = true; onPet(); onPressed() }
            .strokable(bed, remember(this, fling) { passing(scope, fling) }, rests = true, over = { !petted }, onLaid = onPressed) { strokes++; petted = true; onPet() }
            .testTag("$GARDEN_TAG.bed"),
    )
}

/**
 * It as it sleeps, or is [glad] in its sleep until that is [onOver]. ⚠ In a part of its own: whatever comes after a [key] in the same one is
 * begun anew whenever that changes, and a hand that strokes it would not be heard any more.
 */
@Composable
private fun GardenView.Dozes(sheet: BuddySheet, glad: Boolean, at: Pair<Int, Int>, playing: StateFlow<Boolean>, run: Long, onOver: () -> Unit) {
    key(glad) { Standing(sheet, if (glad) BuddyClips.PETTED else BuddyClips.NOW, at, playing, run = run, onEnd = if (glad) onOver else null) }
}

/** The cloud over its head as it tells its story: [clouds] one after the other, as far as it has come [now]. [high] is from the ground to the top of its head. */
@Composable
internal fun GardenView.Telling(clouds: List<String>, tales: Map<String, GardenPicture>, now: State<GardenParty.Moment?>, at: () -> GardenSpot?, high: Int) {
    val on by remember(now) { derivedStateOf { now.value?.cloud } }
    val cloud = on?.let(clouds::getOrNull)?.let(tales::get) ?: return
    Cloud(cloud, "$GARDEN_TAG.tells") { at()?.let { it.x to it.y - high - it.up } }
}
