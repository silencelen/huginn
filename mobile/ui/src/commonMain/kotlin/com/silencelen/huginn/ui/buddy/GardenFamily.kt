package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenGuest
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenLantern
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenParty
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.WorldPiece
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.at
import com.silencelen.huginn.ui.brow
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.shadeUnder
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * The life of the family out in the garden: the egg in its blanket with a lamp beside it, the works its parent tells it
 * of, how that one says goodbye, and the party there is when the buddy has grown. And what its days leave there: a flower
 * for each, and whoever comes by.
 */

/** So wide does a picture of [size] of its own pixels come out here. */
@Composable
private fun GardenView.wide(size: Int): Dp = with(LocalDensity.current) { (size * fit.pixel).toDp() }

/** One clip of [sheet], with its foot at [at]. */
@Composable
internal fun GardenView.Standing(
    sheet: BuddySheet, clip: String, at: Pair<Int, Int>, playing: StateFlow<Boolean>, modifier: Modifier = Modifier, run: Long = 0, onEnd: (() -> Unit)? = null,
) {
    val (x, y) = sheet.foot.place() ?: (sheet.size / 2 to sheet.ground())
    BuddySprite(sheet, clip, Modifier.offset { IntOffset(across(at.first - x), down(at.second - y)) }.then(modifier), size = wide(sheet.size), playing = playing, run = run, onEnd = onEnd, pixel = fit.pixel)
}

// ------------------------------------------------------------ the egg

/** For so long it is written over an egg when it can hatch. */
private const val SAYS_MS = 6_000L

/** The clip in which the lamp beside it lights up, once. */
private const val LIT = "lit"

/**
 * The egg that waits, or the one that is [opening], at [at], in the blanket and with the lamp that are in [cosy]. A touch
 * lights the lamp up, and then it hatches, or says [when] it can.
 *
 * @param playing false: nothing moves here now
 */
@Composable
internal fun GardenView.Egg(
    state: BuddyState, sheet: BuddySheet, opening: Boolean, at: Pair<Int, Int>, cosy: BuddySheet?, whenReady: String?, playing: StateFlow<Boolean>,
    onActed: (Long) -> Unit, onHatch: () -> Unit,
) {
    val hand = remember { MutableInteractionSource() }
    val pointed by hand.collectIsHoveredAsState()
    val focused by hand.collectIsFocusedAsState()
    // How often it has been touched here, and whether that was a moment ago.
    var touched by remember { mutableLongStateOf(0) }
    var glows by remember { mutableStateOf(false) }
    var says by remember { mutableStateOf(false) }
    LaunchedEffect(touched) { if (touched > 0) { says = true; delay(SAYS_MS); says = false } }
    val sounds = LocalGardenSounds.current
    val words = if (opening) BuddyWords.HATCHING else state.view?.let(BuddyWords::egg) ?: BuddyWords.EGG_WAITS
    BuddyStanding(
        if (opening) state else BuddyState(view = BuddyView(), egg = sheet), sheet, BuddyClips.WAITING, playing, onActed,
        feet = { IntOffset(across(at.first), down(at.second)) },
        hand = Modifier.semantics { contentDescription = listOfNotNull(words, whenReady).joinToString(". ") }
            .then(
                if (opening) Modifier else Modifier.then(if (focused && points()) Modifier.outlined(null) { fit.pixel } else Modifier)
                    .hoverable(hand).pointerHoverIcon(PointerIcon.Hand)
                    .pressable(if (whenReady == null) "Hatch it" else "Light the lamp", hand) { touched++; glows = true; sounds?.play(WorldPiece.TAP); if (whenReady == null) onHatch() },
            )
            .testTag("$GARDEN_TAG.egg"),
        size = wide(sheet.size), pixel = fit.pixel,
    )
    if (cosy != null) Standing(
        cosy, if (glows && cosy.steps(LIT).isNotEmpty()) LIT else BuddyClips.NOW, at, playing, Modifier.testTag("$GARDEN_TAG.cosy"),
        run = touched, onEnd = if (glows) { { glows = false } } else null,
    )
    if (!opening && whenReady != null && (says || pointed || focused) && points()) Sign(whenReady, at.first, at.second - sheet.size + 2, above = true)
}

/** How long somebody waits for the [first] thing in a cloud, how long [each] is seen, and how long it is until the next. */
internal class CloudPace(val first: Long, val each: Long, val again: Long)

/** What an egg is told of, by whoever sits with it. */
internal val TALES = CloudPace(first = 2_500, each = 7_000, again = 14_000)

/** What the buddy has on its mind, wherever it goes. */
internal val THOUGHTS = CloudPace(first = 4_000, each = 4_000, again = 12_000)
internal const val CLOUD_COMES_MS = 260

/**
 * Now and then one of [all] in a cloud over the head of the buddy, from the first of them on, and all over again.
 *
 * @param fetch has the picture of that fetched, unless it is here
 * @param at where it is
 * @param high from the ground to the top of its head
 * @param may whether there can be a cloud over it, as it is there
 */
@Composable
internal fun GardenView.InCloud(
    all: List<String>, pace: CloudPace, garden: GardenState, keeper: GardenKeeper, fetch: suspend (String) -> Unit, at: () -> GardenSpot?, high: Int, playing: StateFlow<Boolean>, may: (GardenSpot) -> Boolean,
) {
    val can by rememberUpdatedState(may)
    val some by rememberUpdatedState(all)
    val ready by remember(at) { derivedStateOf { at()?.let { can(it) } == true } }
    var on by remember { mutableStateOf<String?>(null) }
    var seen by remember { mutableIntStateOf(0) }
    LaunchedEffect(ready, pace, all.isEmpty()) {
        on = null
        if (!ready || all.isEmpty()) return@LaunchedEffect
        delay(pace.first)
        while (some.isNotEmpty()) {
            playing.first { it }
            val it = some[seen % some.size]
            fetch(it)
            seen++
            if (it in keeper.state.value.tales) { on = it; delay(pace.each); on = null }
            delay(pace.again)
        }
    }
    val shown by animateFloatAsState(if (on == null) 0f else 1f, tween(CLOUD_COMES_MS))
    val last = remember { arrayOfNulls<String>(1) }
    if (on != null) last[0] = on
    val cloud = garden.tales[last[0]] ?: return
    if (shown > 0f) Cloud(cloud, "$GARDEN_TAG.tale", Modifier.graphicsLayer { alpha = shown }) { at()?.let { it.x to it.y - high } }
}

// ------------------------------------------------------------ the one that hands over

/** Higher over the ground than this it leaves no shade there. */
private const val SHADE_UP = 10

/**
 * An old one that has a child and is not in its nest yet, at [at]. A press pets it, while it only waits.
 *
 * @param shade the colour of the ground under its feet
 */
@Composable
internal fun GardenView.Old(
    sheet: BuddySheet, at: () -> GardenSpot?, name: String, waits: Boolean, shade: String, playing: StateFlow<Boolean>, tag: String = "$GARDEN_TAG.old", onPress: () -> Unit,
) {
    val purrs = purring(onPress)
    var strokes by remember { mutableLongStateOf(0) }
    var petted by remember { mutableStateOf(false) }
    val spot by remember(at) { derivedStateOf { at() } }
    val here = spot ?: return
    val dark = Color(argbOf(shade))
    val feet: Density.() -> IntOffset = { IntOffset(across(here.x), down(here.y) - long(here.up)) }
    if (here.up < SHADE_UP) Canvas(Modifier.offset { IntOffset(across(here.x), down(here.y)) }) {
        val px = fit.pixel
        for ((row, column, columns) in shadeUnder(0, 0)) drawRect(dark, Offset(column * px, row * px), Size(columns * px, px))
    }
    Box(Modifier.offset { feet() - IntOffset((fit.pixel * sheet.size / 2).toInt(), long(sheet.ground())) }) {
        val clip = if (petted) BuddyClips.PETTED else here.clip
        BuddySprite(sheet, clip, size = wide(sheet.size), playing = playing, run = strokes, mirrored = here.mirrored, onEnd = if (petted) { { petted = false } } else null, pixel = fit.pixel)
        Box(
            Modifier.requiredSize(wide(sheet.size)).testTag(tag).semantics { contentDescription = name }
                .then(if (waits) Modifier.pointerHoverIcon(PointerIcon.Hand).pressable("Pet $name", remember(sheet) { sheet.shape(BuddyClips.NOW) }.takeIf { !here.mirrored && here.clip == BuddyClips.NOW }, { fit.pixel }) { strokes++; petted = true; purrs() } else Modifier),
        )
    }
}

// ------------------------------------------------------------ its party

/** The buddy hops round these: gold and white. There are so many of them, they are there for so long, and so long after they began it has hearts over it. */
private val GLITTER = listOf(Color(0xFFFFE071), Color(0xFFFFF4BD))
private const val GLITTERS = 10
private const val GLITTER_MS = 1_900L
private const val HEARTS_FROM_MS = 1_700L
private const val HEARTS_MS = 1_700L

private val HEART = listOf(".oo.oo.", "orrorro", "orwrrro", ".orrro.", "..oro..", "...o...")
private val HEART_INK = mapOf('o' to Color(0xFF5A1F2B), 'r' to Color(0xFFFF5A6E), 'w' to Color(0xFFFFC2C9))

/** Two hearts rise over whoever stands at ([x], [y]) in [view], the first of them so many milliseconds ago. */
internal fun DrawScope.hearts(view: GardenView, x: Int, y: Int, ms: Long) = with(view) {
    fun heart(x: Int, y: Int) = HEART.forEachIndexed { j, row -> row.forEachIndexed { i, c -> HEART_INK[c]?.let { box(x + i, y + j, 1, 1, it) } } }
    if (ms in 0 until HEARTS_MS) {
        heart(x - 14, y - 36 - (ms / 110).toInt())
        if (ms > 350) heart(x + 5, y - 32 - ((ms - 350) / 120).toInt())
    }
}

/**
 * A party as it goes on [now]: the [old] ones who are down from the tree, and the sparks round the one who grows, or
 * confetti when the candles are out. They all sit nearer than that one stands.
 */
@Composable
internal fun GardenView.Feast(now: State<GardenParty.Moment?>, old: Map<Int, BuddySheet>, name: (Int) -> String, shade: String, playing: StateFlow<Boolean>) {
    val there by remember(now) { derivedStateOf { now.value?.old?.keys.orEmpty() } }
    for ((n, sheet) in old) if (n in there) key(n) {
        Old(sheet, remember(now) { { now.value?.old?.get(n) } }, name(n), waits = false, shade, playing, tag = "$GARDEN_TAG.guest$n") {}
    }
    val glitters by remember(now) { derivedStateOf { now.value?.run { glitters != null || (cake ?: -1) >= 0 } == true } }
    if (glitters) Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.glitter")) {
        val moment = now.value ?: return@Canvas
        val (x, y) = moment.child.let { it.x to it.y }
        moment.cake?.let { ms ->
            confetti(this@Feast, x, y, ms)
            hearts(this@Feast, x, y, ms - HEARTS_CAKE_MS)
        }
        val t = moment.glitters ?: return@Canvas
        if (t < GLITTER_MS) for (i in 0 until GLITTERS) {
            val way = 2 * PI * i / GLITTERS + 0.3
            val far = 13 + 13.0 * t / GLITTER_MS + i % 3 * 3
            val (sx, sy) = x + (cos(way) * far).roundToInt() to y - 15 + (sin(way) * far * 0.8).roundToInt()
            // They come and go, each at its own time.
            if ((t / 120 + i) % 3 == 0L) box(sx, sy, 1, 1, Color.White) else { box(sx - 1, sy, 3, 1, GLITTER[i % 2]); box(sx, sy - 1, 1, 3, GLITTER[i % 2]) }
        }
        hearts(this@Feast, x, y, t - HEARTS_FROM_MS)
    }
}

private const val HEARTS_CAKE_MS = 900L

/** It comes down round whoever stands at ([x], [y]) for so long after the candles went out: so many bits of it, this far to each side. */
private const val CONFETTI_MS = 3_800L
private const val CONFETTI = 46
private const val CONFETTI_WIDE = 78
private val CONFETTI_INKS = listOf(0xFFE2544C, 0xFFF3C548, 0xFF58AFD2, 0xFF9A70E4, 0xFFB9E27A).map(::Color)

private fun DrawScope.confetti(view: GardenView, x: Int, y: Int, ms: Long) = with(view) {
    for (i in 0 until CONFETTI) {
        val k = (ms - i % 7 * 110) / (CONFETTI_MS - 700).toFloat()
        // Some of it turns as it falls, and all of it swings.
        if (k > 0 && k < 1) box(x + 20 - CONFETTI_WIDE + i * 37 % (2 * CONFETTI_WIDE) + (3 * sin(k * 9 + i)).roundToInt(), y - 86 + (k * 84).roundToInt(), 2, 1 + ((k * 20).toInt() + i) % 2, CONFETTI_INKS[i % CONFETTI_INKS.size])
    }
}

/** It looks round first. Then there is what the old one has written, and a moment later its name is on a sign as well. Once they have read the one they go, and after a while the other is gone too. */
private const val LETTER_MS = 700L
private const val NAME_MS = 1_400L
private const val READ_MS = 2_800L
private const val NAMED_MS = 4_000L

/**
 * What it hears first when it has hatched: its [name], which the old one has [given] it. That one [waits] for it [at] its place.
 *
 * @param knows the garden has heard of the hatching
 * @param given false: it chose that itself
 * @param waits false: somebody has seen the two go to the tree on another device, or that is over here
 * @param looks what that one looks like
 * @param onHeard there is nothing more it listens to
 */
@Composable
internal fun GardenView.Named(
    knows: Boolean, given: Boolean, waits: Boolean, name: String, at: Pair<Int, Int>, looks: BuddySheet, stroll: GardenStroll, playing: StateFlow<Boolean>, onHeard: () -> Unit,
) {
    var letter by remember { mutableStateOf(false) }
    var sign by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf(false) }
    val heard by rememberUpdatedState(onHeard)
    LaunchedEffect(knows, given, waits) {
        if (!knows) return@LaunchedEffect
        if (given && waits) {
            playing.first { it }
            delay(LETTER_MS); letter = true
            delay(NAME_MS); sign = true; said = true
            delay(READ_MS)
        }
        letter = false
        heard()
        // Nobody is there to say it: it is called that all the same.
        if (given && !said) { sign = true; said = true }
        delay(NAMED_MS); sign = false
    }
    if (letter) Sign(GardenWords.names(name), at.first, at.second - looks.ground() + looks.brow() - 4, above = true, letter = true)
    if (sign) stroll.at.collectAsState().value?.takeIf { !it.inside }?.let { Sign(name, it.x, it.y + 3) }
}

// ------------------------------------------------------------ the days that are special

/** The clips of a cake in which its candles go out, and in which it is cut after so many milliseconds. */
private const val BLOWN = "blown"
private const val CUT = "cut"
private const val CUT_MS = 1_500L

/** The cake for the day they met, [at] its place: its candles burn until they are blown out [now], and once they have [had] it, it is cut. */
@Composable
internal fun GardenView.Cake(sheet: BuddySheet, at: Pair<Int, Int>, now: State<GardenParty.Moment?>, had: Boolean, playing: StateFlow<Boolean>) {
    val party by remember(now) { derivedStateOf { now.value?.cake?.let { if (it < 0) BuddyClips.NOW else if (it < CUT_MS) BLOWN else CUT } } }
    val clip = party ?: if (had) CUT else BuddyClips.NOW
    // What goes out does so once, and stays so.
    Standing(sheet, clip, at, playing, Modifier.testTag("$GARDEN_TAG.cake.$clip"), onEnd = if (clip == BLOWN) { {} } else null)
}

/** Those of the lanterns of the longest night that are lit, each with its light round it. */
@Composable
internal fun GardenView.Lanterns(sheet: BuddySheet, some: List<GardenLantern>, playing: StateFlow<Boolean>) {
    for (it in some) if (sheet.steps(it.colour).isNotEmpty()) key(it.x) { Standing(sheet, it.colour, it.x to it.y, playing, Modifier.testTag("$GARDEN_TAG.lantern")) }
}

// ------------------------------------------------------------ its days

/** A flower is a small thing to touch: this many pixels beside it are on it as well. */
private const val BESIDE_IT = 3

/**
 * The [flowers] of its days, which are in the picture itself. They are too many to walk the keyboard along them: that,
 * and a screen reader, have their days on the card.
 *
 * @param chosen the day the card is about
 * @param name what is written over one a cursor is on
 */
@Composable
internal fun GardenView.Flowers(flowers: List<GardenPlace>, chosen: String?, land: GardenPicture, name: (GardenPlace) -> String, onPick: (GardenPlace) -> Unit) {
    val all by rememberUpdatedState(flowers)
    val pick by rememberUpdatedState(onPick)
    var pointed by remember { mutableStateOf<GardenPlace?>(null) }
    fun at(on: Offset): GardenPlace? {
        val (x, y) = on.x / fit.pixel + fit.from to on.y / fit.pixel
        // The nearest one is the last one painted.
        return all.lastOrNull { x >= it.x - BESIDE_IT && x < it.x + it.wide + BESIDE_IT && y >= down(it.y) / fit.pixel - BESIDE_IT && y < down(it.y) / fit.pixel + it.tall + BESIDE_IT }
    }
    Box(
        Modifier.fillMaxSize().testTag("$GARDEN_TAG.flowers")
            .pointerInput(this) {
                awaitEachGesture {
                    val flower = at(awaitFirstDown().position) ?: return@awaitEachGesture
                    waitForUpOrCancellation()?.let { it.consume(); pick(flower) }
                }
            }
            .pointerInput(this) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val it = event.changes.first()
                        pointed = if (it.type == PointerType.Mouse && event.type != PointerEventType.Exit) at(it.position) else null
                    }
                }
            }
            .then(if (pointed != null) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier),
    )
    flowers.firstOrNull { it.day == chosen }?.let { Box(over(it).outlined(land.shapeOf(it, asked = true)) { fit.pixel }.testTag("$GARDEN_TAG.flower.${it.day}")) }
    pointed?.let { Sign(name(it), it.x + it.wide / 2, it.y - 1, above = true) }
}

/** The guests go on to the next pixel this often, at the most. */
private const val GUESTS_MS = 40L

/** Others come and those that were there go in this time. */
private const val GUESTS_COME_MS = 1_200

/** Whoever comes by the garden just now, each about its own place. */
@Composable
internal fun GardenView.Guests(guests: List<GardenGuest>, sheet: BuddySheet?, playing: StateFlow<Boolean>, still: Boolean) {
    val all = remember(sheet) { sheet?.let(::Pictures) }
    var ms by remember { mutableLongStateOf(0) }
    LaunchedEffect(playing, guests.isEmpty()) { while (guests.isNotEmpty()) { playing.first { it }; delay(GUESTS_MS); ms += GUESTS_MS } }
    val (footX, footY) = sheet?.foot?.place() ?: (0 to 0)
    // ⚠ NO LAYER FOR THOSE WHO COME AND GO, which would be as large as the whole land: each of them is drawn as far as it is there.
    var here by remember { mutableStateOf(guests) }
    var were by remember { mutableStateOf(emptyList<GardenGuest>()) }
    val come = remember { Animatable(1f) }
    LaunchedEffect(guests, still) {
        if (guests != here) { were = here; come.snapTo(0f); here = guests }
        if (still) come.snapTo(1f) else come.animateTo(1f, tween(GUESTS_COME_MS))
        were = emptyList()
    }
    if (sheet == null || all == null || here.isEmpty() && were.isEmpty()) return
    Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.guests")) {
        val side = long(sheet.size)
        for ((some, much) in listOf(were to 1 - come.value, here to come.value)) if (much > 0) some.forEachIndexed { n, guest ->
            val step = sheet.steps(guest.kind).at(ms) ?: return@forEachIndexed
            val at = guest.at(n, ms)
            val corner = IntOffset(across(at.x - footX), down(at.y - footY) - long(at.up))
            scale(if (at.mirrored) -1f else 1f, 1f, pivot = Offset(across(at.x) + fit.pixel / 2f, 0f)) {
                drawImage(all[step.frame], dstOffset = corner, dstSize = IntSize(side, side), alpha = much, filterQuality = FilterQuality.None)
            }
        }
    }
}
