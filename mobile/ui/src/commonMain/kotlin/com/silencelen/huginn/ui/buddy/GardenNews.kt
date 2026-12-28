package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenAir
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.AirSpot
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.at
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.pixels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * What tells somebody in the garden that something is new, there and on the server: the flag on a house, the light round
 * a work on the wall, and the weather.
 */

/** The flag of the house at [place]. One that comes while somebody looks [goesUp], with a few sparks. */
@Composable
internal fun GardenView.Flag(place: GardenPlace, sheet: BuddySheet, goesUp: Boolean, playing: StateFlow<Boolean>) {
    val (x, y) = place.flag.takeIf { it.size > 1 } ?: return
    val (footX, footY) = sheet.foot.takeIf { it.size > 1 } ?: listOf(0, sheet.size - 1)
    var going by remember { mutableStateOf(goesUp) }
    BuddySprite(
        sheet, if (going) BuddyClips.UP else BuddyClips.NOW,
        Modifier.offset { IntOffset(across(x - footX), down(y - footY)) }.testTag("$GARDEN_TAG.flag.${place.house}"),
        size = with(LocalDensity.current) { (sheet.size * fit.pixel).toDp() }, playing = playing, onEnd = if (going) { { going = false } } else null, pixel = fit.pixel,
    )
    if (goesUp) Sparks(x + footX, y - footY)
}

private val BRIGHT = listOf(0xFFFFE071, 0xFFFF6F5E, 0xFF7FD4FF, 0xFFB9E27A, 0xFFD9B6FF).map(::Color)
private const val SPARKS = 10
private const val SPARKS_MS = 900

/** Sparks that fly from column [x], row [y], once. */
@Composable
private fun GardenView.Sparks(x: Int, y: Int) {
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) { time.animateTo(1f, tween(SPARKS_MS, easing = LinearEasing)) }
    Canvas(Modifier.offset { IntOffset(across(x), down(y)) }) {
        val t = time.value
        if (t >= 1f) return@Canvas
        val far = 1 - (1 - t) * (1 - t)
        for (i in 0 until SPARKS) {
            val way = 2 * PI * i / SPARKS + 0.4
            val long = 24 * far * (0.6 + i % 3 * 0.2)
            val side = if (t < 0.6f && i % 2 == 1) 2 else 1
            drawRect(
                BRIGHT[i % BRIGHT.size], Offset((cos(way) * long).roundToInt() * fit.pixel, (sin(way) * long + 9 * t * t).roundToInt() * fit.pixel),
                Size(side * fit.pixel, side * fit.pixel), alpha = 1 - t * t * t,
            )
        }
    }
}

/** So far round a new work there is light, in the picture's pixels, and that is stronger and weaker again. */
private const val GLOW_FAR = 16
private const val GLOW_MS = 500f
private const val GLOW_STEP_MS = 50L
private val GLOW = Color(0xFFFFE282)

/** The small lights that rise from it: where each of them begins, from its middle, and how long one is on its way. */
private val LIGHTS = listOf(-9, 7, -4, 10, 2, -12)
private const val SPARK_HALF = 12f
private const val SPARK_MS = 1_900f
private const val SPARK_RISES = 22
private val SPARK = Color(0xFFFFF6CF)
private val SPARK_RAY = Color(0xFFFFD766)

/** The work at [place], from column [at] on, is new: it glows a little, and small lights rise from it. Where nothing moves they stand. */
@Composable
internal fun GardenView.Glows(place: GardenPlace, at: Int, playing: StateFlow<Boolean>, still: Boolean) {
    var ms by remember { mutableLongStateOf(STILL_MS) }
    if (!still) LaunchedEffect(playing) { while (true) { playing.first { it }; delay(GLOW_STEP_MS); ms += GLOW_STEP_MS } }
    // A book is only a part of its place.
    val (left, top, wide, tall) = place.book.takeIf { it.size > 3 } ?: listOf(place.x, place.y, place.wide, place.tall)
    Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.new.${place.id}")) {
        if (at + left + wide / 2 !in near()) return@Canvas
        fun box(x: Int, y: Int, colour: Color, alpha: Float) = drawRect(colour, Offset(across(at + x).toFloat(), down(y).toFloat()), Size(fit.pixel, fit.pixel), alpha)
        val work = Rect(across(at + left).toFloat(), down(top).toFloat(), across(at + left + wide).toFloat(), down(top + tall).toFloat())
        val far = (maxOf(wide, tall) / 2f + GLOW_FAR) * fit.pixel
        val strong = 0.9f * (0.55f + 0.45f * sin(ms / GLOW_MS)) + 0.1f
        // The light is behind it.
        clipRect(work.left, work.top, work.right, work.bottom, ClipOp.Difference) {
            drawCircle(Brush.radialGradient(listOf(GLOW.copy(alpha = strong * 0.9f), GLOW.copy(alpha = 0f)), work.center, far), far, work.center)
        }
        LIGHTS.forEachIndexed { i, from ->
            val rises = (ms / SPARK_MS + i / LIGHTS.size.toFloat()) % 1
            val x = left + wide / 2 + (from * (wide / 2 + GLOW_FAR / 2) / SPARK_HALF).roundToInt()
            val y = top + tall - 2 - (rises * (tall / 2 + SPARK_RISES)).roundToInt()
            val shows = sin(rises * PI).toFloat()
            box(x, y, SPARK, shows)
            for ((dx, dy) in RAYS) box(x + dx, y + dy, SPARK_RAY, shows * 0.6f)
        }
    }
}
private val RAYS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

/** A moment in which the light is strong, and some of the small ones are seen well. */
private const val STILL_MS = 700L

// ------------------------------------------------------------ the weather

/** It is looked at this often whether anything in the air has gone on to the next pixel. */
private const val AIR_MS = 33L

/** How much lighter all of it is while there is lightning. */
private const val FLASH = 0.16f

/** Each layer of what falls or drifts over a picture, with its image. They are unpacked beside each other. */
internal suspend fun List<GardenAir>.unpacked(): List<Pair<GardenAir, ImageBitmap>> =
    withContext(Dispatchers.Default) { paintable().map { async { it to bitmapOf(it.pixels(), it.wide, it.tall) } }.awaitAll() }

/**
 * What falls or drifts over a picture. It is as far away as that, and goes along with it.
 *
 * @param pixel so many of the screen's pixels are one of the picture's
 * @param hills the row of the picture where lightning strikes, away from the [busy] columns
 * @param corner where the picture begins in the box this is in
 * @param seen the part of that box somebody can see. Both are read while it is drawn.
 */
@Composable
internal fun Air(
    air: List<GardenAir>, pixel: () -> Float, hills: Int, busy: List<IntRange>, playing: StateFlow<Boolean>, modifier: Modifier = Modifier,
    corner: () -> IntOffset, seen: DrawScope.() -> Rect = { Rect(Offset.Zero, size) },
) {
    // They are unpacked beside the window's own thread, so that nothing stands still meanwhile. Until they are there nothing is in the air: least
    // of all what was there under another sky.
    var layers by remember(air) { mutableStateOf(emptyList<Pair<GardenAir, ImageBitmap>>()) }
    LaunchedEffect(air) { layers = air.unpacked() }
    Falls(layers, pixel, hills, busy, playing, modifier, corner, seen)
}

/** The same with all [layers] of it unpacked. */
@Composable
internal fun Falls(
    layers: List<Pair<GardenAir, ImageBitmap>>, pixel: () -> Float, hills: Int, busy: List<IntRange>, playing: StateFlow<Boolean>, modifier: Modifier = Modifier,
    corner: () -> IntOffset, seen: DrawScope.() -> Rect = { Rect(Offset.Zero, size) },
) {
    if (layers.isEmpty()) return
    var spots by remember(layers) { mutableStateOf(layers.map { (it, _) -> it.at(0) }) }
    LaunchedEffect(layers, playing) {
        var ms = 0L
        while (true) {
            playing.first { it }
            delay(AIR_MS)
            ms += AIR_MS
            spots = layers.map { (it, _) -> it.at(ms) }
        }
    }
    Canvas(modifier.testTag("$GARDEN_TAG.air")) {
        val view = seen()
        val from = corner()
        clipRect(view.left, view.top, view.right, view.bottom) {
            layers.forEachIndexed { i, (layer, image) -> spots.getOrNull(i)?.let { draw(layer, image, it, pixel(), hills, busy, from, view) } }
        }
    }
}

private fun DrawScope.draw(layer: GardenAir, image: ImageBitmap, at: AirSpot, pixel: Float, hills: Int, busy: List<IntRange>, from: IntOffset, view: Rect) {
    val (wide, tall) = (layer.wide * pixel).roundToInt().coerceAtLeast(1) to (layer.tall * pixel).roundToInt().coerceAtLeast(1)
    fun one(x: Int, y: Int) = drawImage(image, dstOffset = IntOffset(x, y), dstSize = IntSize(wide, tall), filterQuality = FilterQuality.None)
    val strikes = at.strikes
    if (strikes != null) {
        drawRect(Color.White, view.topLeft, view.size, alpha = FLASH)
        val (first, last) = ((view.left - from.x) / pixel).toInt() to ((view.right - from.x) / pixel).toInt() - layer.wide
        // Not in front of what stands there, or of as little of it as can be.
        val x = (0 until PLACES_TRIED).map { first + ((strikes + it * 0.618f) % 1 * (last - first)).toInt() }
            .minBy { x -> busy.sumOf { (minOf(it.last + 1, x + layer.wide) - maxOf(it.first, x)).coerceAtLeast(0) } }
        return one(from.x + (x * pixel).roundToInt(), from.y + ((hills - layer.tall) * pixel).roundToInt())
    }
    var y = (view.top.toInt()).let { it - (it - from.y - (at.y * pixel).roundToInt()).mod(tall) }
    while (y < view.bottom) {
        var x = (view.left.toInt()).let { it - (it - from.x - (at.x * pixel).roundToInt()).mod(wide) }
        while (x < view.right) { one(x, y); x += wide }
        y += tall
    }
}

private const val PLACES_TRIED = 12
