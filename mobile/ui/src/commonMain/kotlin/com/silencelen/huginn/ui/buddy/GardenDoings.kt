package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenLeft
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenProp
import com.silencelen.huginn.data.GardenScene
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.ui.GardenFinding
import com.silencelen.huginn.ui.GardenStretch
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenTime
import com.silencelen.huginn.ui.GardenWay
import com.silencelen.huginn.ui.GardenWindow
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.on
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

// What it gets up to by itself. Nobody can start that: whoever looks comes upon it, or upon what it has left there.

/**
 * What it is at by itself, with the [sheets] of what it has with it: out of doors, or in a room that is shown [from] this column on.
 *
 * @param way what it goes along for that, and what all of it goes by. None: a newer server has it otherwise, and it only stands there.
 */
internal class Doing(val scene: GardenScene, val sheets: Map<String, BuddySheet>, val from: Int = 0) {
    val way: List<GardenStretch> = GardenWay.of(scene, from)
    private val along: GardenWay? = way.takeIf { it.isNotEmpty() }?.let { GardenWay(it, right = false) }

    /** All of it wherever that takes it. */
    val bodies: List<IntRect> = way.map { val (x, y) = it.at; IntRect(x - GardenStroll.BODY, y - it.high - it.up - HIGH, x + GardenStroll.BODY, y - it.high) }

    /** What it does once as somebody comes upon it. Null: nothing. */
    fun finding(): GardenFinding? = scene.found?.let { found ->
        GardenWay.of(found, from).takeIf { it.isNotEmpty() && along != null }?.let { GardenFinding(scene.seq, it, found.rest.coerceIn(0, along!!.long - 1)) }
    }

    /** The place on the ground where it is [ms] after the beginning. */
    fun ground(ms: Long): Pair<Int, Int>? = along?.at(ms)?.let { it.x to it.y }

    private companion object {
        /** From its feet to the top of what it wears. */
        const val HIGH = 36
    }
}

/** The one it is at out here. Null: none, or it is not at home, or in one of its houses. */
internal fun GardenState.doingOut(): Doing? = scene()?.takeIf { it.room == null }?.let { Doing(it, things) }

/** The one it is at in this [room], which begins at column [from] of all it has. */
internal fun GardenState.doingIn(room: String, from: Int): Doing? = scene()?.takeIf { it.room == room }?.let { Doing(it, things, from) }

private fun GardenState.scene(): GardenScene? = garden?.busy?.scene?.takeIf { whereabouts() == Whereabouts.Home }

/**
 * Where it is in one of its houses in this [visit] ([atWindow]). What it gets up to by itself in there it leaves for whoever [plays] with it, or would like to: it
 * comes out for that, and goes back to it afterwards, unless they have put it down somewhere else.
 */
internal fun GardenState.indoors(state: BuddyState, visit: GardenVisit, plays: Boolean = false): GardenWindow? =
    atWindow(state)?.takeUnless { garden?.busy?.scene != null && (plays || visit.left == atHome()) }

/** As it is told of once somebody has put it down away from what it was at, in this [visit]: it is not at that any more, wherever its server has it. */
internal fun BuddyState.putDown(garden: GardenState, visit: GardenVisit): BuddyState =
    view?.takeIf { it.busy != null && visit.left != null && visit.left == garden.atHome() }?.let { copy(view = it.copy(busy = null)) } ?: this

/**
 * What it has with it for that, behind it or in [front] of it, at the [time] of all of it. While it is somewhere else, or they have come upon it
 * just now, what is there only with it is not.
 */
@Composable
internal fun GardenView.Props(doing: Doing, front: Boolean, time: State<GardenTime>) {
    if (!front) DisposableEffect(this, doing) { ways = doing.bodies; onDispose { ways = emptyList() } }
    for (thing in doing.scene.things) if (thing.front == front) key(thing.id) {
        val sheet = doing.sheets[thing.id]
        val at = thing.at.place()
        if (sheet != null && at != null) Prop(thing, sheet, at, doing, time)
    }
}

@Composable
private fun GardenView.Prop(thing: GardenProp, sheet: BuddySheet, at: Pair<Int, Int>, doing: Doing, time: State<GardenTime>) {
    val there by remember(time, thing.only) { derivedStateOf { !thing.only || time.value.its } }
    if (!there) return
    val steps = remember(sheet) { sheet.steps(BuddyClips.NOW) }
    val pictures = remember(sheet) { Pictures(sheet) }
    val (footX, footY) = sheet.foot.place() ?: (sheet.size / 2 to sheet.ground())
    // It wakes only when a step of its own is over, and not each time the buddy is a little further.
    val step: BuddyStep? by remember(steps, time) { derivedStateOf { if (steps.isEmpty()) null else steps[steps.on(time.value.ms).first] } }
    Canvas(
        Modifier.over({
            val (x, y) = if (thing.goes) (doing.ground(time.value.ms) ?: (0 to 0)).let { (x, y) -> x + at.first to y + at.second } else at.first - doing.from to at.second
            IntOffset(across(x - footX), down(y - footY))
        }) { long(sheet.size).let { IntSize(it, it) } }.testTag("$GARDEN_TAG.with.${thing.id}"),
    ) {
        val on = step ?: return@Canvas
        drawImage(pictures[on.frame], dstOffset = IntOffset(long(on.dx), long(on.dy)), dstSize = IntSize(long(sheet.size), long(sheet.size)), filterQuality = softly)
    }
}

/**
 * They come upon it at that as soon as they have it in view for a moment, with nothing before it, which [may] say: it notices them, once each time
 * it is at something. What it says to that is over its head ([GardenVisit.calls]).
 */
@Composable
internal fun GardenView.ComeUpon(doing: Doing, stroll: GardenStroll, visit: GardenVisit, keeper: GardenKeeper, playing: StateFlow<Boolean>, may: () -> Boolean) {
    val can by rememberUpdatedState(may)
    var met by remember(doing.scene.seq) { mutableStateOf(false) }
    LaunchedEffect(this, stroll, doing.scene.seq) {
        combine(stroll.at, playing, snapshotFlow { can() && !scroll.isScrollInProgress }) { at, plays, free -> plays && free && at != null && at.leg != null && shows(at.x) }.distinctUntilChanged()
            .collectLatest { met = false; if (it) { delay(MEETS_MS); met = true } }
    }
    val finding = remember(doing.scene) { doing.finding() }
    DisposableEffect(stroll, finding) {
        stroll.finds = { finding?.takeIf { met && it.seq != keeper.metAt } }
        stroll.found = { seq -> keeper.metAt = seq; doing.scene.found?.says?.takeIf { it.isNotBlank() }?.let { visit.calls = GardenVisit.Call(seq, it) } }
        onDispose { stroll.finds = { null }; stroll.found = {} }
    }
    // Nobody hears that any more a while later, nor somewhere else.
    val call = visit.calls
    LaunchedEffect(call) { if (call != null) { delay(CALLS_MS); if (visit.calls === call) visit.calls = null } }
    DisposableEffect(visit) { onDispose { visit.calls = null } }
}

/** It is before their eyes for so long before it notices them: first of all they see what it is at. */
private const val MEETS_MS = 700L

/** And if they have not seen by then what it calls to them it is too late for that. */
private const val CALLS_MS = 15_000L

/** What lies there of what it has got up to, behind whoever walks there. A press says what that is: all of which the same is to be said is one thing to press. */
@Composable
internal fun GardenView.Left(all: List<GardenLeft>, sheets: Map<String, BuddySheet>, visit: GardenVisit, playing: StateFlow<Boolean>, from: Int = 0) {
    fun placeOf(one: GardenLeft) = one.at.place()?.let { (x, y) -> x - from to y }
    for (one in all) key(one.id) {
        val sheet = sheets[one.id]
        val at = placeOf(one)
        if (sheet != null && at != null) Standing(sheet, BuddyClips.NOW, at, playing, Modifier.testTag("$GARDEN_TAG.lies.${one.id}"))
    }
    for ((says, some) in all.filter { it.says.isNotBlank() }.groupBy { it.says }) key(some.first().id) {
        val place = remember(some, sheets, from) { some.mapNotNull { one -> placeOf(one)?.let { sheets[one.id]?.placed(it) } }.reduceOrNull(::around) }
        if (place != null) {
            val card = GardenCard.Lies(some.first().id, says)
            val chosen = visit.card == card
            if (chosen) LocalGardenLens.current?.let { lens -> Among(lens.abouts, remember(this, place) { { seenAt(place) } }) }
            Touch(place, says, "Look at it", "$GARDEN_TAG.left.${some.first().id}", chosen = chosen, sign = false) { visit.show(card) }
        }
    }
}

/** The place that has both of these in it. */
private fun around(one: GardenPlace, other: GardenPlace): GardenPlace {
    val (x, y) = minOf(one.x, other.x) to minOf(one.y, other.y)
    return GardenPlace(x = x, y = y, wide = maxOf(one.x + one.wide, other.x + other.wide) - x, tall = maxOf(one.y + one.tall, other.y + other.tall) - y)
}
