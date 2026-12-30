package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import com.silencelen.huginn.ui.system.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.min
import androidx.compose.ui.zIndex
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenSight
import com.silencelen.huginn.ui.GardenStop
import com.silencelen.huginn.ui.GardenStopAt
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.STOP_GROUND
import com.silencelen.huginn.ui.at
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.seen
import com.silencelen.huginn.ui.stops
import com.silencelen.huginn.ui.system.Scale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * The map of the garden, drawn on paper, the way from there over the land to one of its places, and the line that says at which of them somebody is.
 */

/** A place they would like to be at. Each time it is another wish, also for the same place. */
internal class Bound(val stop: GardenStop) {
    /** The column that is in the middle there, as soon as they are on their way. */
    var at: Float? = null
}

/** What this is on is behind the map while [visit] has that open: whoever has it read out comes upon the map, and not upon what they cannot get to. */
internal fun Modifier.behindMap(visit: GardenVisit): Modifier = if (visit.map) clearAndSetSemantics { } else this

/** Says to [visit] at which place of this [land] they are, and flies to the one they would like to be at. */
@Composable
internal fun GardenView.Places(visit: GardenVisit, land: GardenPicture, errands: Errands, isNow: () -> Boolean) {
    val stops = remember(land.key) { land.stops() }
    SideEffect { if (isNow()) visit.scrolls = scroll }
    LaunchedEffect(this, stops) { snapshotFlow { middle to wide / fit.pixel }.collect { (x, across) -> if (isNow()) visit.stop = stops.seen(x, across, land.wide, visit.stop) } }
    LaunchedEffect(this, visit.bound) {
        val to = visit.bound ?: return@LaunchedEffect
        stops.firstOrNull { it.stop == to.stop }?.let { (it.at + 0.5f).let { at -> to.at = at; errands.walks(); goTo(at) } }
        if (visit.bound === to) visit.bound = null
    }
}

/**
 * The line over the garden: it says where in it they are, or in which of its houses. Whoever has it read out hears that as they have come there, and not of
 * every place on the way. A guest has not come there: it is not said to them.
 */
@Composable
fun GardenTitle(visit: GardenVisit, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current) {
    val title = visit.title
    var heard by remember(visit) { mutableStateOf(title) }
    LaunchedEffect(visit, title) { snapshotFlow { visit.moving }.collectLatest { if (!it) { delay(THERE_MS); heard = title } } }
    Text(title, modifier.clearAndSetSemantics { text = AnnotatedString(heard); if (!visit.guest) liveRegion = LiveRegionMode.Polite }, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/**
 * That line over a garden that has a part of the screen to itself, with the way back out of a house before it. It is as high without that as with it: the
 * garden under it does not move when somebody goes in.
 */
@Composable
fun GardenHead(visit: GardenVisit, modifier: Modifier = Modifier) {
    val inside = visit.house != null
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = if (inside) 0.dp else Scale.s16, end = Scale.s16), verticalAlignment = Alignment.CenterVertically) {
        // It is a part of the garden: whoever goes out by this has touched that.
        if (inside) IconButton({ visit.guest = false; visit.leave() }, Modifier.testTag("$GARDEN_TAG.out")) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to the garden", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        GardenTitle(visit, Modifier.padding(start = if (inside) Scale.s4 else 0.dp).testTag("$GARDEN_TAG.title"), MaterialTheme.typography.titleMedium)
    }
}

/** They are there once nothing has moved for this long. */
private const val THERE_MS = 350L

/** The bubble that opens it, beside the camera's. */
@Composable
internal fun MapBubble(visit: GardenVisit, modifier: Modifier = Modifier) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Ball("map", GardenWords.OPENS_MAP, Modifier.testTag("$GARDEN_TAG.map.open")) { visit.map = true }
    // A finger that comes down a little low means the bubble, and not what stands behind the word.
    Written(GardenWords.MAP, Modifier.pointerHoverIcon(PointerIcon.Hand).pointerInput(visit) { detectTapGestures { visit.map = true } }.clearAndSetSemantics { })
}

/** The places with something new: a work nobody has seen in its house yet, or a find that is not in its place yet. What is made on a trip comes home with the buddy first. */
internal fun GardenState.newAt(stops: List<GardenStopAt>): Set<GardenStop> {
    val land = land ?: return emptySet()
    val home = whereabouts() == Whereabouts.Home
    val works = news.filter { it.carried || !it.trip || home }.mapNotNull { new -> land.places.firstOrNull { it.of == GardenPlace.HOUSE && it.house == new.building } }.map { it.x + it.wide / 2 }
    val things = garden?.home.orEmpty().filter { !it.placed }.mapNotNull { land.corners[it.thing]?.place()?.first }
    val finds = garden?.finds.orEmpty().filter { !it.placed }.mapNotNull { land.finds["${it.n}"]?.place()?.first }
    return (works + things + finds).mapNotNullTo(HashSet()) { stops.at(it + 0.5f) }
}

/** The one the buddy is at, in its house there too. At home it is in column [x]. */
internal fun GardenState.itsStop(stops: List<GardenStopAt>, x: Int?): GardenStop? {
    val shelter = when (val at = whereabouts()) {
        is Whereabouts.Out -> return stops.at(at.at.first + 0.5f)
        is Whereabouts.Inside -> at.shelter
        Whereabouts.Between -> garden?.outing?.shelter
        Whereabouts.Home -> null
    }
    val on = land?.places?.firstOrNull { shelter != null && it.of == GardenPlace.SHELTER && it.shelter == shelter }?.let { it.x + it.wide / 2 } ?: x ?: land?.stand?.place()?.first
    return on?.let { stops.at(it + 0.5f) }
}

/**
 * All of the garden on a sheet of paper: a round picture for each of its places, as the land looks there now, with a dotted way from one to the next. A press on one puts the
 * map away and goes there. One beside them only puts it away, as Escape does and a phone's way back.
 *
 * @param buddy what the buddy looks like. Null: there is none, or only an egg.
 * @param window the house at whose window it is at home
 * @param within whether the keyboard is somewhere in the garden, which [back] gives it to again
 */
@Composable
internal fun GardenMap(
    visit: GardenVisit, garden: GardenState, lens: GardenLens, buddy: BuddySheet?, window: String?, playing: StateFlow<Boolean>, keys: GardenKeys, still: Boolean, within: () -> Boolean, back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val land = garden.land ?: return
    val stops = remember(land.key) { land.stops() }
    val input = LocalInputModeManager.current
    val walk = remember { BubbleKeys(input) }
    // Round and round, and whoever is at none of them yet begins where they are in the garden.
    val here = visit.stop
    SideEffect { walk.ends = stops.map { it.stop.name }; walk.ids = stops.map { it.stop.name }.let { all -> all.indexOf(here?.name).coerceAtLeast(0).let { all.drop(it) + all.take(it) } } }
    if (visit.map) DisposableEffect(keys, walk) { keys.rings = walk; onDispose { if (keys.rings === walk) keys.rings = null } }
    // What they have pressed for this is not there any more a moment later, and neither is what they press on the map.
    val had = remember(visit.map) { within() || walk.on != null }
    val opened = remember { booleanArrayOf(false) }
    LaunchedEffect(visit.map) {
        if (visit.map == opened[0]) return@LaunchedEffect
        opened[0] = visit.map
        if (!had) return@LaunchedEffect
        withFrameNanos { }
        if (visit.map && input.inputMode == InputMode.Keyboard) (visit.stop ?: stops.firstOrNull()?.stop)?.let { walk.to(it.name) } else back()
    }
    AnimatedVisibility(
        visit.map, modifier.fillMaxSize(),
        enter = if (still) fadeIn(snap()) else fadeIn(tween(OPENS_MS / 2)) + scaleIn(tween(OPENS_MS, easing = POPS), initialScale = 0.9f),
        exit = fadeOut(if (still) snap() else tween(SHUTS_MS)),
    ) {
        var painting by remember { mutableStateOf(visit.paint[land.key]) }
        LaunchedEffect(land.key) { painting = visit.paint.of(land) }
        val new = remember(garden, stops) { garden.newAt(stops) }
        val its by remember(garden, stops, window) {
            derivedStateOf { garden.itsStop(stops, lens.spot()?.x ?: land.places.firstOrNull { window != null && it.of == GardenPlace.HOUSE && it.house == window }?.let { it.x + it.wide / 2 }) }
        }
        BoxWithConstraints(
            Modifier.fillMaxSize().then(if (visit.map) Modifier.pointerInput(visit) { detectTapGestures { visit.map = false } } else Modifier).pointerInput(Unit) {
                // Under it the garden stays where it is.
                awaitPointerEventScope { while (true) awaitPointerEvent().let { if (it.type == PointerEventType.Scroll) it.changes.forEach { change -> change.consume() } } }
            },
            contentAlignment = Alignment.Center,
        ) {
            val wide = min(maxWidth - 24.dp, MOST)
            val tall = min(maxHeight - 24.dp, maxOf(wide * 0.62f, LEAST))
            // Two of the names can be beside each other in the two lower rows: they are no higher than what is between those.
            val names = minOf(nameScale(), ((tall * (LOWEST - LOWER) - 2.dp) / NAME_TALL.value.dp).coerceAtLeast(1f))
            // As large as the paper has room for, with their names under them.
            val name = with(LocalDensity.current) { (NAME_TALL * names / fontScale).toDp() }
            val face = min(wide * FACE_PART, tall * (LOWER - UPPER) - UNDER_FACE - name - 4.dp).coerceAtLeast(46.dp)
            val spots = remember(stops.size) { stops.indices.map { spotOf(it, stops.size) } }
            Box(
                Modifier.size(wide, tall).testTag("$GARDEN_TAG.map").semantics { paneTitle = GardenWords.GARDEN_MAP; dismiss(GardenWords.SHUTS_MAP) { visit.map = false; true } }
                    .onPreviewKeyEvent {
                        if (it.key == Key.Tab && it.type == KeyEventType.KeyDown) walk.go(if (it.isShiftPressed) -1 else 1)
                        it.key == Key.Tab
                    }
                    .focusGroup().shadow(12.dp, RoundedCornerShape(CORNER)).drawBehind { paper(); way(spots) },
            ) {
                Layout({
                    stops.forEachIndexed { n, stop ->
                        key(stop.stop) {
                            val id = stop.stop.name
                            DisposableEffect(Unit) { onDispose { if (walk.on == id) walk.on = null } }
                            CompositionLocalProvider(LocalNames provides names) { OnMap(
                                stop, land, painting, face, buddy.takeIf { its == stop.stop }, new = stop.stop in new, here = visit.stop == stop.stop, last = n == stops.lastIndex && n > 0, playing, still,
                                Modifier.focusRequester(walk.of(id)).onFocusChanged { if (it.isFocused) walk.on = id else if (walk.on == id) walk.on = null },
                            ) { if (visit.map) visit.flies(stop.stop) } }
                        }
                    }
                }, Modifier.fillMaxSize()) { all, room ->
                    val put = all.map { it.measure(Constraints()) }
                    val high = face.roundToPx()
                    layout(room.maxWidth, room.maxHeight) {
                        put.forEachIndexed { n, it -> it.place((spots[n].x * room.maxWidth).roundToInt() - it.width / 2, (spots[n].y * room.maxHeight).roundToInt() - high / 2) }
                    }
                }
            }
        }
    }
}

/** One of its places: a round piece of the land, and its name under that. */
@Composable
private fun OnMap(
    of: GardenStopAt, land: GardenPicture, painting: Painting?, face: Dp, buddy: BuddySheet?, new: Boolean, here: Boolean, last: Boolean, playing: StateFlow<Boolean>, still: Boolean, modifier: Modifier, onPress: () -> Unit,
) {
    val hand = remember { MutableInteractionSource() }
    val pointed by hand.collectIsHoveredAsState()
    val focused by hand.collectIsFocusedAsState()
    val pressed by hand.collectIsPressedAsState()
    val lifts by animateFloatAsState(if (pressed) 0.95f else if (pointed) 1.08f else 1f, if (still) snap() else tween(120))
    val name = GardenWords.stop(of.stop)
    val says = GardenWords.onMap(of.stop, buddy != null, new, here)
    Column(
        modifier.zIndex(if (pointed || focused) 1f else 0f).hoverable(hand).pointerHoverIcon(PointerIcon.Hand).semantics(mergeDescendants = true) { contentDescription = says }
            .pressable("Go there", hand, onPress).testTag("$GARDEN_TAG.map.${of.stop.name.lowercase()}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Its ring is before the name.
        Box(Modifier.zIndex(1f).graphicsLayer { scaleX = lifts; scaleY = lifts }.size(face).drawBehind { ring(here, focused) }) {
            Box(Modifier.size(face).testTag("$GARDEN_TAG.map.land").clip(CircleShape).background(NIGHT_SKY)) { painting?.let { Piece(land, it, of.cut, face) } }
            // On the side where the other one is not, and at the end of the paper there is only one.
            val side = if (last) Alignment.TopStart else Alignment.TopEnd
            buddy?.let { BuddySprite(it, BuddyClips.NOW, Modifier.align(side).offset(x = face * (if (last) -0.24f else 0.24f), y = -face * 0.2f).testTag("$GARDEN_TAG.map.it"), size = face * 0.6f, playing = playing) }
            // Within the ring that the keyboard has, and before the one of the picture.
            val left = buddy != null && !last
            val inward = (face / 2 - (face / 2 - 5.dp) * 0.7071f) - DOT / 2
            if (new) Box(Modifier.align(if (left) Alignment.TopStart else Alignment.TopEnd).offset(x = if (left) inward else -inward, y = inward).size(DOT).background(Color.White, CircleShape).padding(2.dp).background(NEW, CircleShape).testTag("$GARDEN_TAG.map.new"))
        }
        val large = nameScale() / LocalDensity.current.fontScale
        val letters = MaterialTheme.typography.bodyMedium.let { it.copy(fontSize = it.fontSize * large, lineHeight = it.lineHeight * large, fontWeight = FontWeight.Medium) }
        Text(name, Modifier.padding(top = UNDER_FACE).background(MAP_PAPER, RoundedCornerShape(6.dp)).padding(horizontal = 5.dp).clearAndSetSemantics { testTag = "$GARDEN_TAG.map.name" }, color = INK, style = letters, maxLines = 1, softWrap = false)
    }
}

/** These columns of the land with what is behind them, as large as it takes for them to be [face] wide. */
@Composable
private fun Piece(land: GardenPicture, painting: Painting, cut: IntRange, face: Dp) {
    val wide = with(LocalDensity.current) { face.roundToPx() }
    val view = remember(painting, cut, wide) {
        val many = cut.last - cut.first + 1
        val pixel = wide / many.toFloat()
        GardenView(GardenSight(pixel, 0f, land.wide.toFloat(), crown = 0, top = (STOP_GROUND - many).toFloat(), rows = many), ScrollState((cut.first * pixel).roundToInt()), wide, still = true)
    }
    Box(Modifier.size(face).clipToBounds().layout { all, _ -> all.measure(Constraints.fixed(view.long, wide)).let { layout(wide, wide) { it.place(-view.gone, 0) } } }) {
        with(view) {
            Laid(0) { painting.image }
            painting.back?.let { Sky(painting.picture, it, bare = true); Far(painting.picture, it, bare = true) }
        }
    }
}

/** Where on the paper the [nth] of so many is, from 0 to 1: from the left to the right, and one low, one high. */
private fun spotOf(nth: Int, of: Int): Offset = Offset(if (of == 1) 0.5f else FIRST + (LAST - FIRST) * nth / (of - 1), if (nth % 2 == 1) UPPER else if (nth % 4 == 0) LOWER else LOWEST)
private const val UPPER = 0.26f
private const val LOWER = 0.6f
private const val LOWEST = 0.7f
private const val FIRST = 0.13f
private const val LAST = 0.87f

/** It has been cut by hand: its edge is not quite straight. */
private fun DrawScope.paper() {
    val edge = 4.dp.toPx()
    val by = 1.1.dp.toPx()
    val r = CORNER.toPx() - edge / 2
    val box = Size(size.width - edge, size.height - edge)
    val path = Path()
    fun line(from: Offset, to: Offset, out: Offset, n: Int) {
        val parts = ((to - from).getDistance() / 40.dp.toPx()).roundToInt().coerceAtLeast(1)
        for (k in 1..parts) (from + (to - from) * (k / parts.toFloat())).let { at -> (if (k == parts) at else at - out * (by * (1 + sin((k * 7 + n * 13).toDouble()).toFloat()) / 2)).let { path.lineTo(it.x, it.y) } }
    }
    val o = Offset(edge / 2, edge / 2)
    path.moveTo(o.x + r, o.y)
    line(o + Offset(r, 0f), o + Offset(box.width - r, 0f), Offset(0f, -1f), 0)
    path.quadraticTo(o.x + box.width, o.y, o.x + box.width, o.y + r)
    line(o + Offset(box.width, r), o + Offset(box.width, box.height - r), Offset(1f, 0f), 1)
    path.quadraticTo(o.x + box.width, o.y + box.height, o.x + box.width - r, o.y + box.height)
    line(o + Offset(box.width - r, box.height), o + Offset(r, box.height), Offset(0f, 1f), 2)
    path.quadraticTo(o.x, o.y + box.height, o.x, o.y + box.height - r)
    line(o + Offset(0f, box.height - r), o + Offset(0f, r), Offset(-1f, 0f), 3)
    path.quadraticTo(o.x, o.y, o.x + r, o.y)
    path.close()
    // Under the edge there is its shadow.
    drawRoundRect(SHADOW, cornerRadius = CornerRadius(CORNER.toPx()))
    drawPath(path, MAP_PAPER)
    drawPath(path, EDGE_OF_PAPER, style = Stroke(edge))
}

/** Along all of them, in dots. */
private fun DrawScope.way(spots: List<Offset>) {
    if (spots.size < 2) return
    val path = Path()
    val all = spots.map { Offset(it.x * size.width, it.y * size.height) }
    path.moveTo(all[0].x, all[0].y)
    all.zipWithNext { a, b -> ((b.x - a.x) * 0.45f).let { path.cubicTo(a.x + it, a.y, b.x - it, b.y, b.x, b.y) } }
    drawPath(path, WAY, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 9.dp.toPx()))))
}

/** Around the piece of land, in red where they are. With the keyboard on it there is one more. */
private fun DrawScope.ring(here: Boolean, focused: Boolean) {
    val line = (if (here) 4 else 3).dp.toPx()
    drawCircle(if (here) HERE else RING, size.minDimension / 2 + line / 2, style = Stroke(line))
    if (focused) drawCircle(INK, size.minDimension / 2 + line + 3.5.dp.toPx(), style = Stroke(2.dp.toPx()))
}

private val MAP_PAPER = Color(0xFFF3E6C4)
private val INK = Color(0xFF4B3420)
private val EDGE_OF_PAPER = Color(0xFFC39A63)
private val SHADOW = Color(0x38000000)
private val WAY = Color(0xFFB08A55)
private val RING = Color(0xFFA87C49)
private val HERE = Color(0xFFC4472C)
private val NEW = Color(0xFFFF5A4F)
private val NIGHT_SKY = Color(0xFF17204A)
private val CORNER = 26.dp

/** So much of the paper's width one of the pictures is, and so far under it is its name: a line of that is as high as this. */
private const val FACE_PART = 0.145f
private val UNDER_FACE = 10.dp
private val NAME_TALL = 20.sp
private val DOT = 17.dp

/** It is no wider than this in a large window, and in a small one no lower than that, where there is room. */
private val MOST = 860.dp
private val LEAST = 300.dp

private val POPS = CubicBezierEasing(0.2f, 1.4f, 0.45f, 1f)
private const val OPENS_MS = 250
private const val SHUTS_MS = 120
