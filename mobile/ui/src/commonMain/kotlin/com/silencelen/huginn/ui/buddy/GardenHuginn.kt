package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenSaid
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.saidAs
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.HuginnSheets
import com.silencelen.huginn.ui.HuginnTalk
import com.silencelen.huginn.ui.HuginnWay
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.on
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.steps
import com.silencelen.huginn.ui.under
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/*
 * Huginn, an old raven, looks into the garden on some evenings: how it comes and leaves again ([HuginnWay]), how it sits there beside
 * its lantern, and what it and the buddy tell each other about the day.
 */

/**
 * Where it sits, and its lantern stands, in the evening of that [day]: the columns and rows of their feet, and what both look like.
 *
 * @property now it comes only as soon as somebody looks
 */
internal data class Perch(val day: String, val now: Boolean, val at: Pair<Int, Int>, val lamp: Pair<Int, Int>, val sheets: HuginnSheets) {
    /** All of the garden that it is seen in as it sits there. */
    val place: GardenPlace = sheets.sitting.let { GardenPlace(x = at.first + it.left, y = at.second + it.top, wide = it.right - it.left, tall = it.bottom - it.top) }

    /** The columns of both of them, while the buddy stands before it at column [x]. */
    fun both(x: Int = at.first - LISTENS): IntRange = minOf(x - GardenStroll.BODY, place.x)..maxOf(x + GardenStroll.BODY, place.x + place.wide - 1)

    /** It is the same place, whatever has become of all the rest. */
    fun isAt(other: Perch): Boolean = at == other.at && lamp == other.lamp
}

/** The buddy looks up at it from so many columns before it. */
internal const val LISTENS = 48

internal fun GardenState.perch(): Perch? {
    val on = garden?.huginn ?: return null
    return Perch(on.day, on.now, on.at.place() ?: return null, on.lamp.at.place() ?: return null, huginn ?: return null)
}

internal fun IntRange.middle(): Int = (first + last) / 2

/** All of these columns are in view. */
internal fun GardenView.shows(columns: IntRange): Boolean = looks().let { seen -> columns.first in seen && columns.last in seen }

/** They look at where it sits [on]: at all of it there, or where there is no room for the two of them at the middle between those. */
internal fun GardenView.looksAt(on: Perch): Boolean =
    shows(on.place.x until on.place.x + on.place.wide) || on.both().let { it.last - it.first + 2 > wide / fit.pixel && sees(it.middle() + 0.5f) }

/** It as whoever is in the garden sees it: on its way here or off again, or as it sits there. */
@Stable
internal class HuginnHere(private val visit: GardenVisit) {
    /** On its [way] to that place or, as it [leaves], from there. */
    class Flight(val on: Perch, val way: HuginnWay, val leaves: Boolean) {
        /** So far it has come. */
        var ms by mutableLongStateOf(0L)
        val over: Boolean get() = ms >= if (leaves) way.gone else way.sits
        val moment: HuginnWay.Moment get() = if (leaves) way.leaves(ms) else way.comes(ms)
    }

    var flight: Flight? by mutableStateOf(null)
        private set

    /** They have seen it sit here a moment ago. */
    private var last: Perch? by mutableStateOf(null)

    /** It has sat down here only just, for whoever asks [now]: the buddy is with it first, before it goes about anything else. */
    fun meets(now: Long): Boolean = visit.met.let { it != null && now - it < MEETS_MS }
    fun satDown(now: Long) { visit.met = now }
    fun toldAll() { visit.met = null }

    /** They have been taken to where it comes, and have gone on from there by themselves: it comes once they look there again, and nothing waits for that meanwhile. */
    var passed: () -> Boolean = { false }

    /** It has come here for the evening of this day, whether the garden has heard of that by now or not. */
    private var came: String? by mutableStateOf(null)

    /** Where it sits now, which the garden [told]. Null: it does not. */
    fun sits(told: Perch?, still: Boolean): Perch? = if (flight != null) null else told?.takeIf { still || !it.now || it.day == came } ?: last.takeIf { told == null }

    /** What is said just now, and by whom. */
    var says: GardenSaid? by mutableStateOf(null)
        private set

    /** It has its beak open for something it says, and has begun with that so often. */
    var speaks by mutableStateOf(false)
        private set
    var spoken by mutableLongStateOf(0L)
        private set

    fun begins() { spoken++; speaks = true }
    fun ends() { speaks = false }

    /** That is said now. Null: nothing. */
    fun tells(sign: GardenSaid?) {
        says = sign
        if (sign?.who == GardenSaid.HUGINN) begins()
    }

    fun sets(on: Perch, seen: IntRange, leaves: Boolean) { flight = Flight(on, on.sheets.way(on.at, on.lamp, seen), leaves) }

    /** It sits [on] that from now on, wherever it was before. Null: it is gone. */
    fun settles(on: Perch?) {
        flight = null
        last = on
        if (on != null) came = on.day
    }

    /** It was here, and nobody has said since that it is not. */
    val was: Perch? get() = last

    /** That was on another evening, for all they know. */
    fun forgets() { if (flight == null) last = null }

    /** So long takes the way to it at the most, and all that the two can have to tell each other. */
    private companion object { const val MEETS_MS = 30_000L }
}

/**
 * Has it come, stay and leave as the garden [told]: before the eyes of whoever is [there] to see that. Where nothing moves, and where nobody
 * looks, it is there or is not.
 *
 * @param fresh the garden has said so since they came, or have looked again, or not long before that. What it said on another evening is no reason for any way
 * @param later it had said nothing for a long time before that: whoever is not there any more has left at some time, and nobody saw it go
 * @param night it is dark there. By day it has left long ago
 * @param there they have been taken to where it will sit, and nothing else is in its way. It comes as soon as they look there
 * @param attended somebody is there to see that. Where nothing moves it sits there all the same, and has not come yet
 * @param isNow this is the view of where they are
 * @param looked as [playing], and also while it only stands still for a while: on its way it stays where it is then
 * @param onCame it is there from now on. True: they have seen it sit down
 */
@Composable
internal fun GardenView.Flies(here: HuginnHere, told: Perch?, fresh: Boolean, later: Boolean, night: Boolean, there: () -> Boolean, attended: () -> Boolean, isNow: () -> Boolean, playing: StateFlow<Boolean>, looked: StateFlow<Boolean>, onCame: (Boolean) -> Unit) {
    val ready by rememberUpdatedState(there)
    val seen by rememberUpdatedState(attended)
    val shown by rememberUpdatedState(isNow)
    val came by rememberUpdatedState(onCame)
    val flight = here.flight
    SideEffect { here.passed = { told != null && ready() && !looksAt(told) } }
    LaunchedEffect(this, told, fresh, flight == null, still) {
        if (!fresh) { here.forgets(); return@LaunchedEffect }
        val on = here.flight
        when {
            // On its way in it sits down first.
            told == null -> if (later || !night || still || !looked.value) here.settles(null) else if (on == null) here.was?.let { here.sets(it, looks(), leaves = true) }
            // It is wanted here again before it is out of sight, or its roof is another one by now.
            on != null -> if (on.leaves || !on.on.isAt(told)) { here.settles(told); came(false) }
            here.sits(told, still) != null -> {
                here.settles(told)
                if (told.now) { snapshotFlow { seen() }.first { it }; came(false) }
            }
            else -> {
                combine(snapshotFlow { ready() && looksAt(told) }, playing) { looks, moves -> looks && moves }.first { it }
                if (shown()) here.sets(told, looks(), leaves = false)
            }
        }
    }
    if (flight != null) LaunchedEffect(flight) {
        launch { looked.first { !it }; here.arrives(flight) { came(false) } }
        var last = -1L
        while (!flight.over) {
            if (!playing.value) { last = -1; playing.first { it } }
            withFrameMillis { now -> if (last >= 0) flight.ms += (now - last).coerceIn(0, FRAME_MOST_MS); last = now }
        }
        here.arrives(flight) { came(true) }
    }
    // Whoever goes while it is on its way has seen it come.
    DisposableEffect(here) { onDispose { here.flight?.takeIf { !it.leaves }?.let { on -> here.arrives(on) { came(false) } } } }
}

/** Its way [on] that is over: it sits there, or is out of sight. */
private fun HuginnHere.arrives(on: HuginnHere.Flight, onCame: () -> Unit) {
    if (flight !== on) return
    settles(on.on.takeIf { !on.leaves })
    if (!on.leaves) onCame()
}

/** It far off, for as long as its way leads over the hills: behind all that stands there. */
@Composable
internal fun GardenView.FarOff(here: HuginnHere, land: GardenPicture) {
    val flight = here.flight ?: return
    val there by remember(flight) { derivedStateOf { flight.moment.far != null } }
    if (!there) return
    val sheet = flight.on.sheets.far
    val pictures = remember(sheet) { Pictures(sheet) }
    Canvas(Modifier.fillMaxSize().then(Behind.IN_THE_AIR.of(land)).testTag("$GARDEN_TAG.huginn.far")) {
        val on = flight.moment.far ?: return@Canvas
        val steps = sheet.steps(on.clip)
        val step = steps.getOrNull(steps.on(on.since).first) ?: return@Canvas
        behind(this@FarOff, land, sheet, pictures[step.frame], on.x.roundToInt() + if (on.turned) -step.dx else step.dx, on.y.roundToInt() + step.dy, on.turned)
    }
}

/** It before all that stands there: on its way over the roofs, or where it [sits], and its lantern once it has set that down. */
@Composable
internal fun GardenView.Huginn(here: HuginnHere, sits: Perch?, land: GardenPicture, tales: Map<String, GardenPicture>, playing: StateFlow<Boolean>) {
    val flight = here.flight
    val on = sits ?: flight?.on ?: return
    val stands by remember(flight) { derivedStateOf { flight?.moment?.lamp != false } }
    if (stands) Standing(on.sheets.lamp, BuddyClips.NOW, on.lamp, playing, Modifier.testTag("$GARDEN_TAG.huginn.lamp"))
    val sheet = on.sheets.bird
    if (flight != null) {
        val near by remember(flight) { derivedStateOf { flight.moment.bird != null } }
        val pictures = remember(sheet) { Pictures(sheet) }
        val (footX, footY) = sheet.foot.place() ?: (sheet.size / 2 to sheet.ground())
        if (near) Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.huginn.flies")) {
            val now = flight.moment.bird ?: return@Canvas
            val steps = sheet.steps(now.clip)
            val step = steps.getOrNull(steps.on(now.since).first) ?: return@Canvas
            val pixel = fit.pixel
            // From one of the garden's pixels to the next it goes by those of the glass.
            val x = across(step.dx - footX) + (now.x * pixel).roundToInt()
            val y = row(land, step.dy - footY) + (now.y * pixel).roundToInt()
            drawImage(pictures[step.frame], dstOffset = IntOffset(x, y), dstSize = IntSize(long(sheet.size), long(sheet.size)), filterQuality = softly)
        }
        return
    }
    // It opens its beak once for what it says, and looks down at whoever says something to it.
    val clip = if (here.speaks) HuginnWay.SAYS else if (here.says?.who == GardenSaid.BUDDY) HuginnWay.LOW_HEAD else BuddyClips.NOW
    Standing(sheet, clip, on.at, playing, Modifier.testTag("$GARDEN_TAG.huginn.sits"), run = here.spoken, onEnd = if (here.speaks) here::ends else null)
    val (x, y) = on.sheets.head
    Paper(here, GardenSaid.HUGINN, tales) { on.at.first + x to on.at.second + y - 1 }
}

/** What [who] says just now, on a small sheet of paper whose tip is [at] a place over the head of that one. */
@Composable
internal fun GardenView.Paper(here: HuginnHere, who: String, tales: Map<String, GardenPicture>, at: () -> Pair<Int, Int>?) {
    val sign = here.says?.takeIf { it.who == who }?.id
    val shown by animateFloatAsState(if (sign == null) 0f else 1f, tween(CLOUD_COMES_MS))
    val last = remember { arrayOfNulls<String>(1) }
    if (sign != null) last[0] = sign
    val id = last[0] ?: return
    val paper = tales[saidAs(id)] ?: return
    if (shown > 0f) Cloud(paper, "$GARDEN_TAG.said.$who.$id", Modifier.graphicsLayer { alpha = shown }, at = at)
}

/** Has them tell each other about the day for as long as they are at that, which the garden says in [keeper]. */
@Composable
internal fun Talking(here: HuginnHere, talks: Boolean, keeper: GardenKeeper) = LaunchedEffect(here, talks, keeper) {
    if (talks) HuginnTalk.goOn(
        keeper.state.map { it.garden?.huginn?.talk.orEmpty() }.distinctUntilChanged(),
        has = { sign ->
            // Of whoever else a newer server lets say something nobody knows here where that is.
            val known = sign.who == GardenSaid.HUGINN || sign.who == GardenSaid.BUDDY
            if (known) keeper.said(sign.id)
            known && saidAs(sign.id) in keeper.state.value.tales
        },
        over = here::toldAll,
        says = here::tells,
    )
}

/** So high is one of those sheets. */
private const val SHEET_HIGH = 23

/** It with one of its signs over its head. */
internal val Perch.speaking: GardenPlace get() = place.copy(y = place.y - SHEET_HIGH, tall = place.tall + SHEET_HIGH)

/** After which of the places in the land somebody comes to it on the way from one to the next: that is the house it sits on, or else the last one at home that is left of it. */
internal fun GardenPicture.beside(on: Perch): GardenPlace? =
    under(on.at) ?: places.lastOrNull { (it.of == GardenPlace.SILO || it.of == GardenPlace.HOUSE) && it.x + it.wide / 2 <= on.at.first }

/** So many rows higher than right over it the name of [what] stands that Huginn sits [on], or its own: over it, and over what it says. */
internal fun HuginnHere.over(what: GardenPlace, on: Perch): Int = (what.y - on.place.y).coerceAtLeast(0) + if (says?.who == GardenSaid.HUGINN) SHEET_HIGH else 0

/** It as somebody can go to it. A press has it say something, and opens its card. */
@Composable
internal fun GardenView.Listen(here: HuginnHere, on: Perch, land: GardenPicture, visit: GardenVisit) = Touch(
    on.place, GardenWords.huginn(land.under(on.at)?.house), GardenWords.LISTENS, "$GARDEN_TAG.huginn", chosen = visit.card == GardenCard.Huginn, up = here.over(on.place, on),
) { here.begins(); visit.show(GardenCard.Huginn) }
