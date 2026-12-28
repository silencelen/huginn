package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.GardenToy
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenDig
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenKite
import com.silencelen.huginn.ui.GardenRoast
import com.silencelen.huginn.ui.GardenSky
import com.silencelen.huginn.ui.GardenStones
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.brow
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.launch

/*
 * What somebody plays with the buddy while they are with it on a trip: its kite on a string, something sweet over its fire,
 * stones that hop over the water, and a treasure. How each of these goes is in [GardenKite] and in those beside that.
 */

/** One that goes on: where all of it is ([toy]), and what it looks like. Both are as they were when it began: by the end of it there may be other things there. */
private class OnTrip(val kind: GardenGame.Kind, val toy: GardenToy, val sheets: Map<String, BuddySheet>)

/**
 * What can be pressed at the foot while one of these goes on, by hand or by a key: what it is about ([first]), and that they have
 * had enough. A game that has only one of the two has no other.
 */
@Stable
internal class GardenAtHand(first: Pair<String, () -> Unit>?, enough: Pair<String, () -> Unit>?) {
    var first by mutableStateOf(first)
        private set
    var enough by mutableStateOf(enough)
        private set

    /** From now on this is what they can do, and that is the end of it. */
    fun turns(to: Pair<String, () -> Unit>) { first = to; enough = null }

    /** It is over, however far they have come with it. */
    fun ends() { (enough ?: first)?.second?.invoke() }
}

/** What there is of these games in the garden: what is behind the buddy and what is before it, and how one [begins]. */
internal class TripGames(val begins: (GardenGame.Kind) -> Boolean, val behind: @Composable () -> Unit, val before: @Composable (ring: Color) -> Unit)

/** So much of the view is kept between a treasure and the edge, in pixels of the picture, and so wide has to be what is left. */
private const val IN_FROM = 14
private const val WIDE_ENOUGH = 60

/** So much of the view is beyond the ground it digs in: there it may stand beside the hole. */
private const val DIGS_BESIDE = 24

/** The mark on the ground is so far before it at first, and goes so far with an arrow key. The hand with the string goes so far with one. */
private const val MARK_FROM = 44
private const val MARK_X = 8
private const val MARK_Y = 4
private const val PULL_X = 16f
private const val PULL_Y = 9f

/** The column that is to be in the middle for one of these, with the buddy on column [at]. */
internal fun GardenView.middleOf(toy: GardenToy, at: Int): Float {
    val place = toy.at.place()?.first ?: at
    val half = (wide / fit.pixel / 2).toInt()
    return 0.5f + when (GardenGame.Kind.of(toy.id)) {
        GardenGame.Kind.STONES -> toy.hops.mapNotNull { it.place()?.first }.let { all -> (minOf(place, all.min()) + maxOf(place, all.max())) / 2 }
        GardenGame.Kind.TREASURE -> toy.area.mapNotNull { it.place()?.first }.let { (from, to) -> 
            val air = (2 * half - IN_FROM - WIDE_ENOUGH).coerceIn(0, DIGS_BESIDE)
            if (to - from <= 2 * (half - air)) (from + to) / 2 else at.coerceIn(from + half - air, to - half + air)
        }
        GardenGame.Kind.ROAST -> place - ROAST_LOOKS
        else -> place
    }
}

/** Where to dig after these [holes]: beside the last of them, and not beside any other. Is there no such place in the columns that are [seen], then as far from all of them as there is. */
internal fun elsewhere(holes: List<Pair<Int, Int>>, seen: IntRange): Pair<Int, Int>? {
    val (last, row) = holes.lastOrNull() ?: return null
    fun near(x: Int) = holes.minOf { abs(it.first - x) }
    val all = seen step 4
    return (all.filter { near(it) >= HOLES_APART }.minByOrNull { abs(it - last) } ?: all.maxBy(::near)) to row
}
private const val HOLES_APART = 40

/** The middle of the fire and whoever sits at it is so far beside that one. */
private const val ROAST_LOOKS = 14

/**
 * These games. Only one goes on at a time, and none where the buddy is not.
 *
 * @param out it is out there, at a place of its own
 * @param rows those it walks on
 * @param keep the keyboard goes back to the page, before whatever had it is gone
 * @param sounds has a stone heard on the water
 * @param isNow this is the view of where they are, and not the one that fades
 */
@Composable
internal fun GardenView.tripGames(stroll: GardenStroll, garden: GardenState, visit: GardenVisit, buddy: StateFlow<BuddyState>, out: Boolean, rows: IntRange, keys: GardenKeys, playing: StateFlow<Boolean>, keep: () -> Unit, sounds: GardenSounds?, isNow: () -> Boolean): TripGames {
    val play = stroll.play.collectAsState()
    var on by remember(stroll) { mutableStateOf<OnTrip?>(null) }
    var mark by remember(stroll) { mutableStateOf<Pair<Int, Int>?>(null) }
    val now by rememberUpdatedState(garden)
    // The window may have another size by then.
    val view by rememberUpdatedState(this)
    val scope = rememberCoroutineScope()
    fun <T : GardenGame> with(of: (GardenGame) -> T?, does: (T, Long) -> Unit) = stroll.touch { game, ms -> of(game)?.let { does(it, ms) } }
    fun kite(does: (GardenKite, Long) -> Unit) = with({ it as? GardenKite }, does)
    fun stones(does: (GardenStones, Long) -> Unit) = with({ it as? GardenStones }, does)
    fun dig(does: (GardenDig, Long) -> Unit) = with({ it as? GardenDig }, does)
    fun roast(does: (GardenRoast, Long) -> Unit) = with({ it as? GardenRoast }, does)

    /** The nearest place to column [x] and row [y] where it can dig. */
    fun ground(x: Int, y: Int): Pair<Int, Int>? =
        on?.toy?.area?.mapNotNull { it.place() }?.takeIf { it.size == 2 }?.let { (from, to) -> x.coerceIn(from.first, to.first) to y.coerceIn(from.second, to.second) }
    fun digs(x: Int, y: Int) { ground(x, y)?.let { at -> mark = at; dig { it, ms -> it.point(at.first, at.second, ms) } } }

    /** What there is of [area] in what they see, or all of it where that is next to nothing. */
    fun seen(area: List<Pair<Int, Int>>): IntRange =
        looks().let { maxOf(area[0].first, it.first + IN_FROM)..minOf(area[1].first, it.last - IN_FROM) }.takeIf { it.last - it.first >= WIDE_ENOUGH } ?: area[0].first..area[1].first

    fun begins(kind: GardenGame.Kind): Boolean {
        val toy = now.ready(kind) ?: return false
        val area = toy.area.mapNotNull { it.place() }
        var game: GardenGame? = null
        val began = stroll.begin(buddy.value) { child, pace ->
            when (kind) {
                GardenGame.Kind.KITE -> GardenKite(child, toy.at.place()!!, toy.roam.place()!!.let { (from, to) -> from..to }, now.garden?.outing?.wind ?: 0, { view.run { GardenSky(looks(), top()) } }, pace)
                GardenGame.Kind.ROAST -> GardenRoast(child, toy.at.place()!!, toy.right, pace)
                GardenGame.Kind.STONES -> GardenStones(child, toy.at.place()!!, toy.right, toy.hops.map { it.place()!! }, pace)
                else -> {
                    val (from, to) = area
                    // Where they can see it.
                    val seen = seen(area)
                    mark = (child.x + MARK_FROM).coerceIn(seen) to (from.second + to.second) / 2
                    GardenDig(child, from.first..to.first, from.second..to.second, Random.nextInt(seen.first, seen.last + 1) to Random.nextInt(from.second, to.second + 1), pace)
                }
            }.also { game = it }
        }
        if (!began || game == null) return false
        on = OnTrip(kind, toy, now.things)
        visit.atHand = when (kind) {
            GardenGame.Kind.KITE -> GardenAtHand(null, GardenWords.GIVE_BACK to { kite { it, ms -> it.ends(ms) } })
            GardenGame.Kind.ROAST -> GardenAtHand(null, GardenWords.ENOUGH to { roast { it, ms -> it.ends(ms) } })
            GardenGame.Kind.STONES -> GardenAtHand(GardenWords.THROW to { stones { it, ms -> it.press(ms, Random.nextFloat()) } }, GardenWords.ENOUGH to { stones { it, ms -> it.ends(ms) } })
            else -> GardenAtHand(GardenWords.DIG to { mark?.let { (x, y) -> digs(x, y) } }, GardenWords.ENOUGH to { dig { it, ms -> it.ends(ms) } })
        }
        keep()
        return true
    }

    // Where there is a hole now nobody digs again: the mark is where it can go on, for whoever presses the button only.
    val dug by remember(play) { derivedStateOf { (play.value?.toy as? GardenDig.Now)?.holes.orEmpty() } }
    LaunchedEffect(dug) { on?.toy?.area?.mapNotNull { it.place() }?.takeIf { it.size == 2 }?.let { area -> if (mark in dug) mark = elsewhere(dug, seen(area)) } }

    if (sounds != null) LaunchedEffect(play, sounds) {
        var heard = 0
        snapshotFlow { play.value?.toy as? GardenStones.Now }.collect {
            val hops = it?.count ?: 0
            // The last time it touches the water it goes under.
            if (hops > heard) if (it?.stone == null) sounds.sinks() else sounds.hop(hops - 1)
            heard = hops
        }
    }

    // There is nothing to be pressed any more once it is as good as over, and nothing of it is there after that.
    val ends by remember(play) {
        derivedStateOf {
            val it = play.value
            when (val toy = it?.toy) { null -> true; is GardenRoast.Now -> toy.out != null; is GardenDig.Now -> toy.chest != null || toy.shown < 1f; else -> it.won || it.over }
        }
    }
    // One can be over in the very moment in which it begins: that is why these ask for each of them.
    val runs by remember(play) { derivedStateOf { play.value?.toy != null } }
    LaunchedEffect(runs, on) { if (!runs) { on = null; mark = null } }
    LaunchedEffect(ends, on) { if (ends && isNow()) { if (visit.atHand != null) keep(); visit.atHand = null } }
    // On its way to the fire they can only have had enough. Then there is something they can take out.
    val sweet by remember(play) { derivedStateOf { (play.value?.toy as? GardenRoast.Now)?.sweet != null } }
    LaunchedEffect(sweet, on) { if (sweet && isNow()) visit.atHand?.turns(GardenWords.TAKE_OUT to { roast { it, ms -> it.ends(ms) } }) }
    // It is in its room by now, or on its way home: there is no place for that any more.
    LaunchedEffect(out, runs) { if (!out && runs) stroll.stops() }
    DisposableEffect(stroll) { onDispose { if (isNow()) visit.atHand = null } }

    val here = on
    DisposableEffect(keys, here) {
        val hears = { event: KeyEvent ->
            val (x, y) = when (event.key) { Key.DirectionLeft -> -1 to 0; Key.DirectionRight -> 1 to 0; Key.DirectionUp -> 0 to -1; Key.DirectionDown -> 0 to 1; else -> 0 to 0 }
            val down = event.type == KeyEventType.KeyDown
            when {
                x == 0 && y == 0 || here == null -> false
                here.kind == GardenGame.Kind.KITE -> { if (down) kite { it, ms -> it.by(x * PULL_X, y * PULL_Y, ms) }; true }
                here.kind == GardenGame.Kind.TREASURE -> {
                    if (down) mark?.let { (column, row) -> ground(column + x * MARK_X, row + y * MARK_Y) }?.let {
                        mark = it
                        // They see where that is.
                        view.run { if (it.first - MARK_X !in looks() || it.first + MARK_X !in looks()) scope.launch { goTo(it.first + 0.5f) } }
                    }
                    true
                }
                else -> false
            }
        }
        keys.plays = hears
        onDispose { if (keys.plays === hears) keys.plays = { false } }
    }

    return TripGames(
        ::begins,
        behind = { if (here != null) Behind(here, play, already = garden.garden?.outing?.things.orEmpty().mapTo(HashSet()) { it.id }, playing) },
        before = { ring ->
            if (here != null) {
                Before(here, play, stroll, buddy, now.land?.night == true, playing)
                told(play)?.let { Says(it, "told") }
                if (!ends) when (here.kind) {
                    GardenGame.Kind.KITE -> Box(Modifier.fillMaxSize().pointerHoverIcon(PointerIcon.Hand).held { x, y -> kite { it, ms -> it.pull(column(x), row(y), ms) } }.testTag("$GARDEN_TAG.string"))
                    GardenGame.Kind.STONES -> Box(
                        Modifier.fillMaxSize().pointerHoverIcon(PointerIcon.Hand).flicked { fast, up ->
                            stones { it, ms ->
                                val luck = Random.nextFloat()
                                if (fast == 0f && up == 0f) it.press(ms, luck) else it.throws(ms, GardenStones.well(fast / fit.pixel, up / fit.pixel, here.toy.right, luck))
                            }
                        }.testTag("$GARDEN_TAG.water"),
                    )
                    GardenGame.Kind.TREASURE -> {
                        mark?.let { Mark(it, ring) }
                        Box(Modifier.fillMaxSize().pointerHoverIcon(PointerIcon.Hand).pointerInput(Unit) { detectTapGestures { view.run { column(it.x).toInt() to row(it.y).toInt() }.let { (x, y) -> digs(x, y) } } }.testTag("$GARDEN_TAG.ground"))
                    }
                    else -> here.toy.at.place()?.let { (x, y) ->
                        Touch(GardenPlace(x = x - if (here.toy.right) 16 else 52, y = y - 44, wide = 68, tall = 46), "What is over the fire", GardenWords.TAKE_OUT, "$GARDEN_TAG.sweet", sign = false) { visit.atHand?.first?.second?.invoke() }
                    }
                }
            }
        },
    )
}

/** The column, and the row, of the picture that is so many of the glass's pixels from the left end of all of it, and from its upper edge. */
private fun GardenView.column(x: Float): Float = fit.from + x / fit.pixel
private fun GardenView.row(y: Float): Float = (y / fit.pixel).let { if (it < fit.crown) it else it - fit.crown + fit.top }

/** The first row of the sky from which on there is no gap down to the ground. */
private fun GardenView.top(): Int = floor(fit.top).toInt().let { if (it <= fit.crown) 0 else it }

/** Hears where a finger is while it is down, and a cursor once it has gone anywhere: nothing goes along under that. */
@Composable
private fun Modifier.held(onHold: (x: Float, y: Float) -> Unit): Modifier {
    val hold by rememberUpdatedState(onHold)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            // Where the cursor has been all the time, as over the bubble this was chosen with: there it has not taken hold of anything yet.
            var rests: Offset? = null
            var holds = false
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Scroll) continue
                val it = event.changes.first()
                val from = rests ?: it.position.also { at -> rests = at }
                // ⚠ IT IS SAID TO MOVE ALSO WHEN ONLY WHAT IS UNDER IT HAS.
                if (it.pressed || it.position != from) holds = true
                if (holds && (it.pressed || it.type == PointerType.Mouse && event.type != PointerEventType.Exit)) hold(it.position.x, it.position.y)
                if (it.pressed || it.previousPressed) it.consume()
            }
        }
    }
}

/** Hears how fast a hand went as it let go, along and upwards, in the glass's pixels a second. Of one that has only pressed: 0 and 0. */
@Composable
private fun Modifier.flicked(onFlick: (fast: Float, up: Float) -> Unit): Modifier {
    val slop = LocalViewConfiguration.current.touchSlop
    val flick by rememberUpdatedState(onFlick)
    return pointerInput(slop) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            val speed = VelocityTracker()
            speed.addPointerInputChange(down)
            val let = drag(down.id) { change -> speed.addPointerInputChange(change); change.consume() }
            if (!let) return@awaitEachGesture
            val up = currentEvent.changes.firstOrNull { it.changedToUp() } ?: return@awaitEachGesture
            speed.addPointerInputChange(up)
            up.consume()
            val gone = up.position - down.position
            if (hypot(gone.x, gone.y) <= slop) flick(0f, 0f) else speed.calculateVelocity().let { flick(it.x.takeIf { x -> x != 0f } ?: gone.x, -it.y) }
        }
    }
}

// ------------------------------------------------------------ what there is to be seen

/** The fire it sits at, unless one burns there [already], the holes it has dug, and what the stones leave on the water. */
@Composable
private fun GardenView.Behind(on: OnTrip, play: State<GardenGame.Moment?>, already: Set<String>, playing: StateFlow<Boolean>) {
    for (thing in on.toy.things) if (thing.id !in already) key(thing.id) { Thing(thing, on.sheets[thing.id], playing) }
    if (on.kind == GardenGame.Kind.STONES) Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.rings")) {
        for (ring in (play.value?.toy as? GardenStones.Now)?.rings.orEmpty()) {
            val k = ring.ms / GardenStones.RINGS_MS.toFloat()
            val round = 3 + k * 11
            for (i in 0 until RING_DOTS) {
                val way = 2 * PI * i / RING_DOTS
                box(ring.x + (cos(way) * round).roundToInt(), ring.y + (sin(way) * round * 0.34).roundToInt(), 2, 1, FOAM, (1 - k) * 0.9f)
            }
        }
    }
    if (on.kind == GardenGame.Kind.TREASURE) {
        val holes by remember(play) { derivedStateOf { (play.value?.toy as? GardenDig.Now)?.holes.orEmpty() } }
        val chest by remember(play) { derivedStateOf { (play.value?.toy as? GardenDig.Now)?.chest?.let { it.x to it.y } } }
        val open by remember(play) { derivedStateOf { (play.value?.toy as? GardenDig.Now)?.chest?.open != null } }
        val fades = Modifier.graphicsLayer { alpha = (play.value?.toy as? GardenDig.Now)?.shown ?: 1f }
        on.sheets["hole"]?.let { sheet -> holes.forEachIndexed { n, at -> key(n) { Standing(sheet, BuddyClips.NOW, at, playing, fades.testTag("$GARDEN_TAG.hole.$n")) } } }
        val at = chest
        val sheet = on.sheets["chest"]
        if (at != null && sheet != null) {
            val clip = (if (open) "open" else "shut").takeIf { sheet.steps(it).isNotEmpty() } ?: BuddyClips.NOW
            // It comes up out of its hole.
            Goes(sheet, clip, playing, fades.testTag("$GARDEN_TAG.chest")) { (play.value?.toy as? GardenDig.Now)?.chest.let { (it?.x ?: at.first).toFloat() to ((it?.y ?: at.second) - (it?.up ?: 0)).toFloat() } }
        }
    }
}

/** What it holds, throws or has over its head, and what flies about. */
@Composable
private fun GardenView.Before(on: OnTrip, play: State<GardenGame.Moment?>, stroll: GardenStroll, buddy: StateFlow<BuddyState>, night: Boolean, playing: StateFlow<Boolean>) {
    // From its feet to the top of its head.
    val high = buddy.collectAsState().value.sheet?.run { ground() - brow() } ?: HEAD
    when (on.kind) {
        GardenGame.Kind.KITE -> {
            Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.thread")) {
                val it = play.value?.toy as? GardenKite.Now ?: return@Canvas
                val (x, y) = it.hand
                thread(this@Before, x, y, it.x, it.y, if (it.held) SAGS else 2f, if (night) THREAD_DARK else THREAD)
                // The end of it is on a piece of wood: that is what they hold.
                if (it.held) for ((dx, dy, wide, tall, colour) in REEL) box(x.roundToInt() + dx, y.roundToInt() + dy, wide, tall, colour)
            }
            on.sheets["kite"]?.let { sheet -> Goes(sheet, BuddyClips.NOW, playing, Modifier.testTag("$GARDEN_TAG.kite")) { (play.value?.toy as? GardenKite.Now)?.let { it.x to it.y } } }
        }
        GardenGame.Kind.ROAST -> {
            val sweet by remember(play) { derivedStateOf { (play.value?.toy as? GardenRoast.Now)?.sweet } }
            val at = on.toy.at.place()
            val sheet = on.sheets["mallow"]
            sweet?.let { done -> if (at != null && sheet != null) Standing(sheet, done.wire.takeIf { sheet.steps(it).isNotEmpty() } ?: BuddyClips.NOW, at, playing, Modifier.testTag("$GARDEN_TAG.mallow")) }
            val fire = (on.toy.things.firstOrNull { it.id == "fire" } ?: on.toy.things.lastOrNull())?.at?.place()
            val smokes by remember(play) { derivedStateOf { (play.value?.toy as? GardenRoast.Now)?.smoke != null } }
            if (smokes && fire != null) Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.smoke")) {
                val ms = (play.value?.toy as? GardenRoast.Now)?.smoke ?: return@Canvas
                for (i in 0 until PUFFS) {
                    val k = ms / PUFF_MS - i / PUFFS.toFloat()
                    if (k < 0) continue
                    val u = k % 1f
                    box(fire.first + 4 + (5 * sin(i * 2 + u * 5)).roundToInt(), fire.second - 7 - (u * 34).roundToInt(), 2, 2, if (u < 0.5f) SMOKE else SMOKE_HIGH, 1 - u * 0.7f)
                }
            }
        }
        GardenGame.Kind.STONES -> on.sheets["pebble"]?.let { sheet ->
            val there by remember(play) { derivedStateOf { (play.value?.toy as? GardenStones.Now)?.stone != null } }
            if (there) Goes(sheet, BuddyClips.NOW, playing, Modifier.testTag("$GARDEN_TAG.stone")) { (play.value?.toy as? GardenStones.Now)?.stone?.let { it.x.toFloat() to (it.y - it.up).toFloat() } }
        }
        else -> {
            val digs by remember(play) { derivedStateOf { (play.value?.toy as? GardenDig.Now)?.digs } }
            digs?.let { right -> on.sheets["digging"]?.let { sheet -> Goes(sheet, BuddyClips.NOW, playing, Modifier.testTag("$GARDEN_TAG.digs"), mirrored = !right) { play.value?.child?.let { it.x.toFloat() to it.y.toFloat() } } } }
            val shines by remember(play) { derivedStateOf { (play.value?.toy as? GardenDig.Now)?.chest?.open != null } }
            if (shines) Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.shines")) {
                val now = play.value?.toy as? GardenDig.Now ?: return@Canvas
                val chest = now.chest ?: return@Canvas
                val ms = chest.open ?: return@Canvas
                for (i in 0 until SPARKS) {
                    val lit = sin(ms / 170f + i * 2)
                    if (lit > 0) box(chest.x - 20 + i * 17 % 41, chest.y - 22 - i * 29 % 24, 2, 2, if (lit > 0.6f) Color.White else GOLD, now.shown)
                }
            }
        }
    }
    val words by remember(play) { derivedStateOf { play.value?.toy?.let(::overIt) } }
    words?.let { said -> stroll.at.value?.let { at -> Sign(said, at.x, at.y - high - OVER, above = true) } }
}

/** What stands over the buddy's head by now. Null: nothing. */
private fun overIt(toy: GardenGame.Toy): String? = when (toy) {
    is GardenRoast.Now -> toy.out?.let(GardenWords::sweet)
    is GardenStones.Now -> toy.count?.let(GardenWords::hops)
    is GardenDig.Now -> toy.near?.let(GardenWords::near)?.takeIf { toy.shown == 1f }
    else -> null
}

/** What whoever cannot see it is told of how it goes. Null: nothing yet. */
@Composable
private fun told(play: State<GardenGame.Moment?>): String? {
    val words by remember(play) {
        derivedStateOf {
            when (val toy = play.value?.toy) {
                is GardenRoast.Now -> (toy.out ?: toy.sweet)?.let(GardenWords::sweet)
                // Not each hop by itself.
                is GardenStones.Now -> toy.count?.takeIf { toy.stone == null || toy.ready }?.let(GardenWords::hops)
                is GardenDig.Now -> toy.near?.let(GardenWords::near)
                else -> null
            }
        }
    }
    return words
}

@Composable
private fun GardenView.Thing(thing: GardenWith, sheet: BuddySheet?, playing: StateFlow<Boolean>) {
    val at = thing.at.place() ?: return
    if (sheet != null) Standing(sheet, BuddyClips.NOW, at, playing, Modifier.testTag("$GARDEN_TAG.with.${thing.id}"))
}

/** A clip of [sheet] whose foot is wherever [at] says as it is drawn, in parts of the picture's pixels too. It has begun so long ago as [since] says. */
@Composable
internal fun GardenView.Goes(sheet: BuddySheet, clip: String, playing: StateFlow<Boolean>, modifier: Modifier = Modifier, mirrored: Boolean = false, since: (() -> Long)? = null, at: () -> Pair<Float, Float>?) {
    val density = LocalDensity.current
    val (footX, footY) = sheet.foot.place() ?: (sheet.size / 2 to sheet.ground())
    BuddySprite(
        sheet, clip,
        Modifier.offset {
            val (x, y) = at() ?: return@offset IntOffset.Zero
            val left = if (mirrored) x - (sheet.size - 1 - footX) else x - footX
            IntOffset(((left - fit.from) * fit.pixel).roundToInt(), down(y.toInt() - footY) + ((y - y.toInt()) * fit.pixel).roundToInt())
        }.then(modifier),
        size = with(density) { (sheet.size * fit.pixel).toDp() }, playing = playing, mirrored = mirrored, since = since, pixel = fit.pixel,
    )
}

/** Where it digs when a key is pressed: a ring on the ground, in [ring]'s colour and one that is far from that. */
@Composable
private fun GardenView.Mark(at: Pair<Int, Int>, ring: Color) = Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.mark")) {
    for (i in 0 until MARK_DOTS) {
        val way = 2 * PI * i / MARK_DOTS
        box(at.first + (cos(way) * 9).roundToInt(), at.second + (sin(way) * 3.4).roundToInt(), 2, 1, if (i % 4 < 2) ring else Color.White)
    }
}

/** A thread from one place to another, in the pixels of the picture of [view], that hangs through by [sag]. */
private fun DrawScope.thread(view: GardenView, ax: Float, ay: Float, bx: Float, by: Float, sag: Float, colour: Color) = with(view) {
    val many = max(abs(bx - ax), abs(by - ay)).roundToInt().coerceIn(1, 400)
    for (k in 0..many) {
        val u = k / many.toFloat()
        box((ax + (bx - ax) * u).roundToInt(), (ay + (by - ay) * u + sin(u * PI.toFloat()) * sag).roundToInt(), 1, 1, colour)
    }
}

private data class Bit(val dx: Int, val dy: Int, val wide: Int, val tall: Int, val colour: Color)

/** What the string is wound round. */
private val REEL = listOf(Bit(-4, 0, 9, 2, Color(0xFFC98F52)), Bit(-4, 2, 9, 1, Color(0xFF8A5A2E)), Bit(-2, -2, 5, 6, Color(0xFFF6E2B8)), Bit(-2, 4, 5, 1, Color(0xFFD9B98A)))

private const val HEAD = 26
private const val OVER = 3
private const val SAGS = 9f
private const val RING_DOTS = 26
private const val MARK_DOTS = 32
private const val PUFFS = 7
private const val PUFF_MS = 1_500f
private const val SPARKS = 9
private val THREAD = Color(0xFFF4F7F2)
private val THREAD_DARK = Color(0xFFAAB6D6)
private val FOAM = Color(0xFFF2FBFF)
private val SMOKE = Color(0xFFC9CEDE)
private val SMOKE_HIGH = Color(0xFF7F88A8)
private val GOLD = Color(0xFFFFE071)
