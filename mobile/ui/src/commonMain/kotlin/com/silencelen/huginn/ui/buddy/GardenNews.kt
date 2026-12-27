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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * What tells somebody in the garden that something is new, there and on the server: the flag on a house, the stars round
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
        size = with(LocalDensity.current) { (sheet.size * fit.pixel).toDp() }, playing = playing, onEnd = if (going) { { going = false } } else null,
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
                BRIGHT[i % BRIGHT.size], Offset((cos(way) * long).roundToInt() * fit.pixel.toFloat(), (sin(way) * long + 9 * t * t).roundToInt() * fit.pixel.toFloat()),
                Size(side * fit.pixel.toFloat(), side * fit.pixel.toFloat()), alpha = 1 - t * t * t,
            )
        }
    }
}

/** Where the stars round a work are, from its left or right end and from its top or foot, and how they come and go: a few of so many turns. */
private val STARS = listOf(Triple(-4, -3, 0), Triple(3, 6, 3), Triple(-6, 2, 5), Triple(4, -5, 7))
private const val STAR_TURNS = 10
private const val STAR_MS = 170L
private val STAR = Color(0xFFFFFFFF)
private val STAR_RAY = Color(0xFFFFC93C)
private val STAR_RIM = Color(0xFF7A4B12)

/** Stars that come and go round the work at [place], from column [at] on: it is new. */
@Composable
internal fun GardenView.Twinkle(place: GardenPlace, at: Int, playing: StateFlow<Boolean>) {
    var turn by remember { mutableIntStateOf(1) }
    LaunchedEffect(playing) { while (true) { playing.first { it }; delay(STAR_MS); turn = (turn + 1) % STAR_TURNS } }
    Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.new.${place.id}")) {
        fun box(x: Int, y: Int, wide: Int, tall: Int, colour: Color) = drawRect(colour, Offset(across(at + x).toFloat(), down(y).toFloat()), Size((wide * fit.pixel).toFloat(), (tall * fit.pixel).toFloat()))
        STARS.forEachIndexed { i, (dx, dy, from) ->
            // Small, large, and small again.
            val large = when ((turn - from).mod(STAR_TURNS)) { 1, 2 -> 2; 0, 3 -> 1; else -> return@forEachIndexed }
            val x = place.x + if (i % 2 == 0) dx else place.wide + dx - 1
            val y = place.y + if (i < 2) dy else place.tall + dy - 1
            box(x - large, y - 1, 2 * large + 1, 3, STAR_RIM)
            box(x - 1, y - large, 3, 2 * large + 1, STAR_RIM)
            if (large > 1) { box(x - 1, y, 3, 1, STAR_RAY); box(x, y - 1, 1, 3, STAR_RAY) }
            box(x, y, 1, 1, STAR)
        }
    }
}

// ------------------------------------------------------------ the weather

/** It is looked at this often whether anything in the air has gone on to the next pixel. */
private const val AIR_MS = 33L

/** How much lighter all of it is while there is lightning. */
private const val FLASH = 0.16f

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
    air: List<GardenAir>, pixel: Int, hills: Int, busy: List<IntRange>, playing: StateFlow<Boolean>, modifier: Modifier = Modifier,
    corner: () -> IntOffset, seen: DrawScope.() -> Rect = { Rect(Offset.Zero, size) },
) {
    val layers = remember(air) { air.paintable().map { it to bitmapOf(it.pixels(), it.wide, it.tall) } }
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
            layers.forEachIndexed { i, (layer, image) -> spots.getOrNull(i)?.let { draw(layer, image, it, pixel, hills, busy, from, view) } }
        }
    }
}

private fun DrawScope.draw(layer: GardenAir, image: ImageBitmap, at: AirSpot, pixel: Int, hills: Int, busy: List<IntRange>, from: IntOffset, view: Rect) {
    val (wide, tall) = layer.wide * pixel to layer.tall * pixel
    fun one(x: Int, y: Int) = drawImage(image, dstOffset = IntOffset(x, y), dstSize = IntSize(wide, tall), filterQuality = FilterQuality.None)
    val strikes = at.strikes
    if (strikes != null) {
        drawRect(Color.White, view.topLeft, view.size, alpha = FLASH)
        val (first, last) = ((view.left - from.x) / pixel).toInt() to ((view.right - from.x) / pixel).toInt() - layer.wide
        // Not in front of what stands there, or of as little of it as can be.
        val x = (0 until PLACES_TRIED).map { first + ((strikes + it * 0.618f) % 1 * (last - first)).toInt() }
            .minBy { x -> busy.sumOf { (minOf(it.last + 1, x + layer.wide) - maxOf(it.first, x)).coerceAtLeast(0) } }
        return one(from.x + x * pixel, from.y + (hills - layer.tall) * pixel)
    }
    var y = (view.top.toInt()).let { it - (it - from.y - at.y * pixel).mod(tall) }
    while (y < view.bottom) {
        var x = (view.left.toInt()).let { it - (it - from.x - at.x * pixel).mod(wide) }
        while (x < view.right) { one(x, y); x += wide }
        y += tall
    }
}

private const val PLACES_TRIED = 12
