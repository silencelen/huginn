package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.zIndex
import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.GardenSight
import com.silencelen.huginn.ui.bowAt
import com.silencelen.huginn.ui.goes
import com.silencelen.huginn.ui.gone
import com.silencelen.huginn.ui.opening
import com.silencelen.huginn.ui.orbAt
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.rows
import com.silencelen.huginn.ui.skyPixels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/*
 * What is behind the land of a garden in layers: a sky that stays where it is in the view while somebody goes along, clouds that go by
 * themselves, and hills, mountains and the sea, which go along more slowly than the land.
 */

/** In which order all of that is painted, behind the land, which is at 0. Of a garden in one picture nothing is behind it. */
internal enum class Behind {
    SKY, SUN, STARS_THAT_FALL, CLOUDS, FIREWORKS, IN_THE_AIR, FAR;

    fun of(land: GardenPicture): Modifier = if (land.behind == null) Modifier else Modifier.zIndex(ordinal - entries.size.toFloat())
}

/** What is [behind] a land, painted: pictures to be laid over each other in the view. */
internal class Backdrop(
    val behind: GardenBehind,
    /** All of the sky, and some of it without a star, to lie behind the moon. */
    val sky: ImageBitmap,
    val clear: ImageBitmap,
    val orb: Stamp?, val bow: Stamp?, val way: Stamp?,
    val clouds: List<Stamp>,
    val far: List<ImageBitmap>,
    /** Of each of those the first row of the garden with something in it, for each of its columns. */
    val edges: List<IntArray>,
) {
    /** So many pixels they are together. */
    val many: Int get() = (far + sky + clear).sumOf { it.width * it.height }
    /** So often a part of it has been drawn: once is enough for as long as it is seen, however they go along. */
    var drawn = 0
}

/** How far this has gone on by itself: what is painted by it reads that as it is drawn. */
@Stable
class Drift { internal var gone by mutableFloatStateOf(0f) }

/** The row of the [land] in which the sky ends over column [x] in this view, where something stands before it, or is far off and in [back]. */
internal fun GardenView.skyEnds(land: GardenPicture, back: Backdrop?, x: Int): Int = back?.behind?.far.orEmpty().foldIndexed(land.skyEnds(x)) { n, ends, far ->
    val (first, end) = far.seen
    val edge = back?.edges?.getOrNull(n)?.getOrNull(x - far.from - floor(goes(far) / fit.pixel).toInt()) ?: ends
    if (x in first until end) minOf(ends, edge) else ends
}

/** A small picture and the pixel of it that goes where it is put. */
internal class Stamp(val image: ImageBitmap, val foot: Pair<Int, Int>)

private fun GardenPicture.stamp() = Stamp(bitmapOf(pixels(), wide, tall), foot.place() ?: (wide / 2 to tall / 2))

/** Paints them beside each other. */
internal suspend fun CoroutineScope.painted(behind: GardenBehind): Backdrop {
    val far = behind.far.map { async { it.pixels().let { all -> bitmapOf(all, it.wide, it.tall) to all.edge(it) } } }
    val high = behind.sky.tall
    val some = behind.sky.wide * (SOME / behind.sky.wide).coerceAtLeast(1)
    val wide = behind.stars?.wide ?: some
    val sky = async { bitmapOf(behind.skyPixels(wide, starry = true), wide, high) }
    val clear = if (behind.stars == null) null else async { bitmapOf(behind.skyPixels(some, starry = false), some, high) }
    val clouds = behind.clouds?.pictures.orEmpty().map { it.stamp() }
    return Backdrop(behind.unwritten(), sky.await(), clear?.await() ?: sky.await(), (behind.moon ?: behind.sun)?.stamp(), behind.bow?.stamp(), behind.way?.stamp(), clouds, far.map { it.await().first }, far.map { it.await().second })
}

/** What only colours the air, such as the light of a lamp, is not what ends the sky. */
private fun IntArray.edge(of: GardenFar) = IntArray(of.wide) { x -> of.top + ((0 until of.tall).firstOrNull { this[it * of.wide + x] ushr 24 == 0xFF } ?: of.tall) }

/** About so many columns of a sky in which nothing is, which go on beside themselves. */
private const val SOME = 256

/** So many of the screen's pixels are one of the sky's. */
internal fun GardenView.skies(fit: GardenSight = this.fit): Float = frame?.sky(fit.pixel) ?: fit.pixel

/** So far down the view row [y] of the sky over this [land] is: it ends where that begins. */
internal fun GardenView.skyRow(land: GardenPicture, y: Int): Int = down(land.line) - ((land.line - y) * skies()).roundToInt()

/** So many whole columns there are in a view, the last one cut by its edge as a rule. */
internal val GardenView.columns: Int get() = columns(fit.pixel)
private fun GardenView.columns(px: Float): Int = ceil(wide / px - 0.001f).toInt()

/** So many rows there are in it from its upper edge to the lower one, whatever they are of. */
private fun GardenView.rows(px: Float): Int = frame?.let { ceil(it.tall / px - 0.001f).toInt() } ?: fit.rows

/** Which of them the moon has its middle at, or the sun, as it goes down too. */
private fun GardenView.orb(): Pair<Int, Int> = skies().let { orbAt(columns(it), rows(it)) }

/** And where that is, in the pixels of the screen. */
internal fun GardenView.orbs(): Offset = skies().let { px ->
    // Between two scales it does not go from one of its rows to the next.
    val (x, y) = if (px == floor(px)) orb().let { (x, y) -> x.toFloat() to y.toFloat() } else orbAt(wide / px, (frame?.tall?.toFloat() ?: (fit.rows * px)) / px)
    Offset(x * px, y * px)
}

/** [pixel]: so many of the screen's pixels one of its own takes. */
internal fun DrawScope.stamp(it: Stamp, x: Int, y: Int, pixel: Float, quality: FilterQuality = FilterQuality.None) = drawImage(
    it.image, dstOffset = IntOffset(x - (it.foot.first * pixel).roundToInt(), y - (it.foot.second * pixel).roundToInt()),
    dstSize = IntSize((it.image.width * pixel).roundToInt(), (it.image.height * pixel).roundToInt()), filterQuality = quality,
)

/**
 * As large as the [view], and where that is in the garden: it has a layer of its own. What goes along with nobody is moved for that as they go along,
 * and not drawn anew. [by]: so many of the screen's pixels it has gone to the right in the view by itself.
 *
 * What is drawn is in a second layer within the one that is moved: on some systems a layer that is moved is drawn anew, but not one in it.
 */
internal fun Modifier.inView(view: GardenView, by: () -> Int = { 0 }) = fillMaxSize().layout { it, room ->
    val put = it.measure(Constraints.fixed(view.wide, room.maxHeight))
    layout(room.maxWidth, room.maxHeight) { put.placeWithLayer(0, 0) { translationX = (view.gone + by()).toFloat() } }
}.graphicsLayer()

/** What is drawn in the sky of this [land]: where that is behind the land it stays in the view with it. */
internal fun Modifier.inSky(land: GardenPicture, view: GardenView) = if (land.behind == null) fillMaxSize() else inView(view)

/**
 * What is on this piece [of] what is far off, or a part of it, in a layer of its own: only that is moved as it goes along more slowly than the land.
 *
 * It does so as well where nothing else moves: it goes nowhere but by the hand of whoever goes along.
 */
private fun Modifier.on(of: GardenFar, view: GardenView) = graphicsLayer { translationX = view.goes(of).toFloat() }.graphicsLayer()

/** So many of the screen's pixels this piece of what is far off has gone to the right on the land. */
internal fun GardenView.goes(of: GardenFar): Int = of.goes(gone, wide, ::across)

/** Only between the first and the second of these columns of the garden is it to be seen. */
private fun Modifier.between(columns: List<Int>, view: GardenView) = drawWithContent {
    clipRect(view.across(columns[0]).toFloat(), 0f, view.across(columns[1]).toFloat(), size.height) { this@drawWithContent.drawContent() }
}

/** The sky with its stars, and the moon or the sun in it. A rainbow stands on the land, and goes up with that. A [bare] one has nothing in it: there is one moon, and that is in the garden. */
@Composable
internal fun GardenView.Sky(land: GardenPicture, back: Backdrop, bare: Boolean = false) = Canvas(Behind.SKY.of(land).inView(this).testTag("$GARDEN_TAG.sky")) {
    back.drawn++
    val px = skies()
    // Its first row in this view, and all there are of them from there on: it ends where the land begins.
    val first = if (px > fit.pixel) land.line - fit.down(land.line) * fit.pixel / px else fit.top
    val top = floor(first).toInt().coerceAtLeast(0)
    val end = minOf(back.sky.height, ceil(first + size.height / px).toInt())
    fun across(n: Int) = (n * px).roundToInt()
    fun down(row: Int) = ((row - first) * px).roundToInt()
    fun sky(from: ImageBitmap, x: Int, wide: Int, rows: IntRange) {
        var at = x
        while (at < x + wide && !rows.isEmpty()) {
            val begins = at.mod(from.width)
            val some = minOf(from.width - begins, x + wide - at)
            drawImage(
                from, IntOffset(begins, rows.first), IntSize(some, rows.last - rows.first + 1),
                IntOffset(across(at), down(rows.first)), IntSize(across(at + some) - across(at), down(rows.last + 1) - down(rows.first)), filterQuality = FilterQuality.None,
            )
            at += some
        }
    }
    sky(if (bare) back.clear else back.sky, 0, columns(px), top until end)
    if (bare) return@Canvas
    back.orb?.let {
        val (x, y) = orbs()
        // Nothing shines through the moon.
        if (back.behind.moon != null) clipRect(x - DISC * px, y - DISC * px, x + DISC * px, y + DISC * px) {
            sky(back.clear, floor(x / px).toInt() - DISC, 2 * DISC + 1, floor(first + y / px - DISC).toInt().coerceAtLeast(top) until ceil(first + y / px + DISC).toInt().coerceAtMost(end))
        }
        stamp(it, x.roundToInt(), y.roundToInt(), px)
    }
    back.bow?.let { stamp(it, long(bowAt(columns)), row(land, land.line), fit.pixel, softly) }
}

/** So far from its middle the moon goes, and a bit of sky. */
private const val DISC = 12

/**
 * The clouds. They go on by themselves for as long as this is [playing], and stand where they are else.
 *
 * @param drift so many columns they have gone on, which goes on the next time
 * @param sets the row of the land from which the sun goes down, while it does. Null: it is not doing that
 */
@Composable
internal fun GardenView.Clouds(land: GardenPicture, back: Backdrop, drift: Drift, playing: StateFlow<Boolean>, sets: Int? = null) {
    val clouds = back.behind.clouds ?: return
    SideEffect { this@Clouds.clouds = drift to clouds.lags }
    if (!still && clouds.goes > 0) LaunchedEffect(this, clouds.goes, playing) {
        // From one of the screen's pixels to the next, and no more often than that.
        playing.collectLatest { moves -> while (moves) { val every = (1_000 / fit.pixel / clouds.goes).toLong().coerceIn(LEAST_MS, 1_000); delay(every); drift.gone += clouds.goes * every / 1_000 } }
    }
    // Once that is known it holds for as long as this land is seen: nobody says it any more a moment before that is dark, too.
    val down = remember(land.key) { arrayOfNulls<Int>(1) }
    if (sets != null) down[0] = sets
    // So many rows of the sky are over the land, and there are the moon and the sun: whole ones, so that none of this is said anew for each bit somebody goes closer.
    val low = down[0]
    val seen by remember(this, land.key, back, low) {
        derivedStateOf { val px = skies(); Triple((down(land.line) / px).roundToInt(), orb().first, if (back.orb != null) orb().second else low?.let { (skyRow(land, it) / px).roundToInt() }) }
    }
    val (many, x, y) = seen
    val rows = remember(clouds, many, y, back.orb == null) { clouds.rows(many, land.line, y, sinks = back.orb == null) }
    val hang = remember(clouds) { Hang(rows) }
    remember(rows) { Snapshot.withoutReadObservation { hang.to(rows, fit.pixel, still) } }
    LaunchedEffect(rows) { hang.goes() }
    // As it opens, and as another light comes, none is before the moon or the sun. In a window of another size they stay where they are.
    remember(land.night, land.dusk, y == null) {
        if (y != null) Snapshot.withoutReadObservation { drift.gone = clouds.opening(rows, x to y, columnAt(0f), drift.gone) }
    }
    // All of them are drawn, for as often as the view is wider than that, and once more to the left of it, where they come from.
    val goes = { (clouds.gone(columnAt(0f), drift.gone) * skies()).roundToInt() }
    Canvas(Behind.CLOUDS.of(land).inView(this, goes).testTag("$GARDEN_TAG.clouds")) {
        back.drawn++
        val px = skies()
        for ((n, at) in clouds.at.withIndex()) {
            val cloud = at.firstOrNull()?.let(back.clouds::getOrNull) ?: continue
            for (round in -1..columns(px) / clouds.wide) stamp(cloud, ((at.getOrElse(1) { 0 } + round * clouds.wide) * px).roundToInt(), (hang.at[n] * px).roundToInt(), px)
        }
    }
}

/** The rows the clouds are in. While somebody goes closer they go from one to the other, and are there at once otherwise. */
private class Hang(rows: List<Int>) {
    var at by mutableStateOf(rows.map { it.toFloat() })
        private set
    private var to = rows
    private var pixel = 0f

    fun to(rows: List<Int>, pixel: Float, still: Boolean) {
        to = rows
        if (still || pixel == this.pixel || this.pixel == 0f) at = rows.map { it.toFloat() }
        this.pixel = pixel
    }

    suspend fun goes() {
        if (at.indices.all { at[it] == to[it].toFloat() }) return
        var last = withFrameNanos { it }
        do {
            val now = withFrameNanos { it }
            val part = 1 - exp(-(now - last) / 1e6f / HANGS_MS)
            last = now
            at = at.mapIndexed { n, it -> if (abs(to[n] - it) < 0.05f) to[n].toFloat() else it + (to[n] - it) * part }
        } while (at.indices.any { at[it] != to[it].toFloat() })
    }
}
private const val HANGS_MS = 90f

/** They go on no more often than this, however large the pixels are. */
private const val LEAST_MS = 200L

/** Hills, mountains and the sea, with the way of the moon on the water, but for a [bare] sky. */
@Composable
internal fun GardenView.Far(land: GardenPicture, back: Backdrop, bare: Boolean = false) = Box(Modifier.fillMaxSize().then(Behind.FAR.of(land)).testTag("$GARDEN_TAG.far")) {
    for ((n, far) in back.behind.far.withIndex()) back.far.getOrNull(n)?.let { image ->
        val cut = (far.seen[2] - far.top).coerceIn(0, image.height)
        @Composable
        fun rows(from: Int, end: Int, modifier: Modifier) = Canvas(modifier.fillMaxSize().on(far, this@Far)) {
            back.drawn++
            drawImage(
                image, IntOffset(0, from), IntSize(image.width, end - from),
                IntOffset(across(far.from), row(land, far.top + from)), IntSize(long(image.width), row(land, far.top + end) - row(land, far.top + from)), filterQuality = softly,
            )
        }
        if (cut > 0) rows(0, cut, Modifier)
        if (cut < image.height) rows(cut, image.height, Modifier.between(far.seen, this@Far))
        back.way?.takeIf { !bare && far.water.isNotEmpty() }?.let { Way(land, far, it) }
    }
}

/** Puts [what] on this piece [of] what is far off behind a land: it goes along with that, and is only to be seen where that is. */
@Composable
internal fun GardenView.On(of: GardenFar, land: GardenPicture, what: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize().then(Behind.FAR.of(land)).between(of.seen, this)) { Box(Modifier.fillMaxSize().on(of, this@On)) { what() } }

/** The way of the moon on the water of this piece: it is under the moon, wherever the water is by then. */
@Composable
private fun GardenView.Way(land: GardenPicture, far: GardenFar, way: Stamp) = Canvas(Modifier.inView(this)) {
    val left = across(far.from) + this@Way.goes(far) - gone
    val first = across(far.seen[0]) - gone
    val (at, top) = orbs().x.roundToInt() - long(way.foot.first) to row(land, SEA - way.foot.second)
    // Only on the water: columns beside each other in which that begins in the same row are drawn at once.
    var c = floor((maxOf(at, first) - left) / fit.pixel).toInt().coerceAtLeast(0)
    while (c < far.water.size && left + long(c) < at + long(way.image.width)) {
        val water = far.water[c]
        val from = c
        while (c < far.water.size && far.water[c] == water) c++
        if (water > 0) clipRect(maxOf(left + long(from), first).toFloat(), row(land, water).toFloat(), (left + long(c)).toFloat(), size.height) {
            drawImage(way.image, dstOffset = IntOffset(at, top), dstSize = IntSize(long(way.image.width), long(way.image.height)), filterQuality = softly)
        }
    }
}

/** The row of the land in which the sea begins. */
private const val SEA = 181
