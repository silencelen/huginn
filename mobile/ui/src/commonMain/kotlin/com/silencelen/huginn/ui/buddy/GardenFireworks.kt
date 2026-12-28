package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import com.silencelen.huginn.data.GardenBurst
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.GardenLaunch
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.place
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What a rocket opens into: its sparks, for how long they are there, how far they sink meanwhile as a part of how wide it opens,
 * and how long a tail each of them has.
 */
internal enum class Opens(val sparks: List<Spark>, val ms: Long, val sinks: Float, val tail: Int) {
    FLOWER(ring(22, 1f) + ring(15, 0.72f, 0.5f) + ring(9, 0.4f, second = true), 2_000, 0.26f, 4),
    RINGS(ring(28, 1f) + ring(14, 0.52f, second = true), 1_800, 0.16f, 3),
    WILLOW(ring(20, 1f) + ring(11, 0.6f, 0.5f, second = true), 2_900, 0.95f, 9),
    HEART(heart(32, 1f) + heart(16, 0.5f, second = true), 2_100, 0.14f, 2),
}

/** Where a spark goes as its rocket opens, as a part of how wide that is, and whether it is of its [second] colour. */
internal class Spark(val across: Float, val down: Float, val second: Boolean)

private fun ring(many: Int, wide: Float, turned: Float = 0f, second: Boolean = false) = List(many) { i ->
    val way = 2 * PI * (i + turned) / many
    Spark((cos(way) * wide).toFloat(), (sin(way) * wide).toFloat(), second)
}

private fun heart(many: Int, wide: Float, second: Boolean = false) = List(many) { i ->
    val way = 2 * PI * (i + 0.5) / many
    Spark((sin(way).pow(3) * wide).toFloat(), (-(13 * cos(way) - 5 * cos(2 * way) - 2 * cos(3 * way) - cos(4 * way)) / 16 * wide).toFloat(), second)
}

/** One rocket: at which part of a stretch of the garden it opens, how far down the sky, when it is lit, what it opens into, and in which colours. */
private class Rocket(val along: Int, val down: Float, val from: Long, val opens: Opens, val colour: Color, val second: Color)

private val CORAL = Color(0xFFFF8468)
private val GOLD = Color(0xFFFFD35A)
private val SKY = Color(0xFF7ACBFF)
private val ROSE = Color(0xFFFF8FC8)
private val MINT = Color(0xFFA2EE88)
private val LILAC = Color(0xFFC79EFF)
private val WARM = Color(0xFFFFF4BD)
private val FUSE = Color(0xFFF2A33A)

/** What there is over so many columns. */
private const val STRETCH = 150

/** These go up as they begin, over every stretch at once, and nothing else for this long. */
private const val SALUTE_MS = 2_600L
private val SALUTE = listOf(
    Rocket(26, 0.6f, 0, Opens.FLOWER, GOLD, WARM), Rocket(76, 0f, 200, Opens.WILLOW, WARM, GOLD), Rocket(124, 0.5f, 450, Opens.FLOWER, CORAL, WARM),
    Rocket(50, 0.2f, 900, Opens.RINGS, SKY, WARM), Rocket(100, 0.3f, 1_200, Opens.FLOWER, MINT, WARM),
)

/** And these after that, again and again: after this long and as long as one of them burns. Each time they open a little further along. */
private const val SALVO_MS = 10_000L
private const val SWAY = 41
private val ROCKETS = listOf(
    Rocket(46, 0.4f, 300, Opens.FLOWER, CORAL, WARM), Rocket(106, 0f, 1_000, Opens.RINGS, SKY, WARM), Rocket(76, 0.9f, 2_100, Opens.HEART, ROSE, CORAL),
    Rocket(126, 0.5f, 3_000, Opens.FLOWER, LILAC, WARM), Rocket(26, 0.1f, 3_900, Opens.WILLOW, GOLD, WARM), Rocket(90, 0.3f, 5_000, Opens.FLOWER, MINT, WARM),
    Rocket(56, 0f, 6_100, Opens.RINGS, CORAL, GOLD), Rocket(118, 0.7f, 6_900, Opens.FLOWER, SKY, LILAC), Rocket(38, 0.6f, 7_900, Opens.FLOWER, GOLD, CORAL),
    Rocket(82, 0.05f, 8_700, Opens.WILLOW, WARM, SKY),
)

/** A rocket goes up for this long, with so many bits of its fuse behind it. */
private const val UP_MS = GardenLaunch.UP_MS
private const val FUSES = 5

/** Where a land does not say where its sky ends, that is so many rows above the first grass. */
private const val OVER_HILLS = 46

/** The row in which the sky ends over column [x], where something stands before it. */
internal fun GardenPicture.skyEnds(x: Int): Int = sky.getOrNull(x) ?: (line - OVER_HILLS)

/** It opens as wide as this where there is sky enough. */
private const val WIDE = 30
private const val LEAST = 12
private const val SKY_MS = 33L

/** From this part of its time on a spark is smaller, twinkles and goes out; and before this one it is white. */
private const val FADES = 0.6f
private const val BRIGHT = 0.07f

/** The bits of a tail are so far behind one another, as a part of that time. */
private const val STEP = 0.022f

/** The light it throws in the sky: so much of it in each of these rings, as parts of how wide it opens. */
private const val GLOW = 0.11f
private val GLOWS = floatArrayOf(1.2f, 0.8f, 0.42f)

/** The last of them are still there for so long. */
private val BURNS_MS = UP_MS + Opens.entries.maxOf { it.ms }

/**
 * Fireworks over this [land] for as long as the clock [now] is within [on]: whoever comes in the middle of them sees what is there by then.
 * Where the sky is behind the land they are in that, and stay in the view with it.
 */
@Composable
internal fun GardenView.Fireworks(land: GardenPicture, on: LongRange, now: () -> Long, playing: StateFlow<Boolean>) {
    // Each answer of the server says once more when they are: that does not begin them anew.
    val at by rememberUpdatedState(on)
    var ms by remember { mutableLongStateOf(-1) }
    LaunchedEffect(Unit) {
        while (now() <= at.last + BURNS_MS) {
            playing.first { it }
            val since = now() - at.first
            ms = if (since in 0..at.last - at.first + BURNS_MS) since else -1
            delay((-since).coerceIn(SKY_MS, 10_000))
        }
        ms = -1
    }
    val lit by remember { derivedStateOf { ms >= 0 } }
    if (!lit) return
    // They are behind all that stands there. Only their light falls on it.
    val inSky = land.behind != null
    if (inSky) Canvas(Behind.FIREWORKS.of(land).inSky(land, this)) { salvos(this@Fireworks, land, at, ms, sparks = true, light = false) }
    Canvas(Modifier.inSky(land, this).testTag("$GARDEN_TAG.fireworks")) { salvos(this@Fireworks, land, at, ms, sparks = !inSky, light = true) }
}

/** What of them there is in the view [ms] after they began. */
private fun DrawScope.salvos(view: GardenView, land: GardenPicture, on: LongRange, ms: Long, sparks: Boolean, light: Boolean) = with(view) {
    // They open high up in as much of the sky as there is.
    val top = floor(fit.top).toInt()
    val sky = (land.line - top).coerceAtLeast(1)
    val wide = (sky * 0.2f).roundToInt().coerceIn(LEAST, WIDE)
    val seen = if (land.behind != null) fit.from.toInt().let { it until it + columns } else looks()
    fun ends(x: Int) = if (land.behind != null) Int.MAX_VALUE else land.skyEnds(x)
    fun shows(where: Rocket, r: Rocket, along: Int, t: Long, aside: Boolean) {
        if (t !in 0 until UP_MS + r.opens.ms) return
        val y = top + wide + 2 + (sky * 0.3f * where.down).roundToInt()
        // Every other one of those that would open behind a tree opens beside it.
        val x = if (!aside || ends(along) > y) along else listOf(along + STRETCH / 2, along - STRETCH / 2).firstOrNull { ends(it) > y } ?: along
        if (x !in seen.first - 2 * wide..seen.last + 2 * wide) return
        if (t >= UP_MS) opens(this@salvos, r, x, y, wide, (t - UP_MS) / r.opens.ms.toFloat(), ms, sparks, light, ::ends) else if (sparks) rises(this@salvos, x, y, land.line, ends(x), t / UP_MS.toFloat())
    }
    for (n in Math.floorDiv(seen.first, STRETCH) - 1..Math.floorDiv(seen.last, STRETCH) + 1) {
        // No two stretches beside each other look the same.
        for ((i, r) in SALUTE.withIndex()) shows(r, SALUTE[(i + 2 * n).mod(SALUTE.size)], n * STRETCH + r.along + (n * 17).mod(23) - 11, ms - r.from - n.mod(3) * 170, i % 2 == 1)
        for ((i, r) in ROCKETS.withIndex()) {
            val (since, round) = ms - SALUTE_MS + n * 3_100L to SALVO_MS + r.opens.ms
            val t = since.mod(round) - r.from
            if (ms - t !in SALUTE_MS..on.last - on.first) continue
            shows(r, r, n * STRETCH + r.along + (Math.floorDiv(since, round) * 17 + r.along).mod(SWAY.toLong()).toInt() - SWAY / 2, t, i % 2 == 1)
        }
    }
}

/** What a rocket opens into, by the server's word for that. By one that nobody knows here it is what most of them do. */
internal fun opensInto(word: String): Opens = Opens.entries.firstOrNull { it.name.equals(word, ignoreCase = true) } ?: Opens.FLOWER

/**
 * The rockets the buddy has lit itself, so long ago as [lit] says: one after the other goes up from row [grass], right under where it
 * opens, and does that behind all that stands there. In a view that shows less of the sky than that they open as high as it goes.
 */
@Composable
internal fun GardenView.Bursts(land: GardenPicture, all: List<GardenBurst>, grass: Int, lit: () -> Long?) {
    val rockets = remember(all) {
        all.mapNotNull { one ->
            val (x, y) = one.at.place() ?: return@mapNotNull null
            fun colour(n: Int, other: Color) = one.colours.getOrNull(n)?.let(::argbOf)?.takeIf { it != 0 }?.let(::Color) ?: other
            Triple(x, y, Rocket(x, 0f, one.goes, opensInto(one.into), colour(0, GOLD), colour(1, WARM)))
        }
    }
    // They go up before the land, and open behind it. Their light is on all of it.
    val inSky = land.behind != null
    if (inSky) Canvas(Modifier.fillMaxSize().then(Behind.IN_THE_AIR.of(land))) { bursts(this@Bursts, land, rockets, grass, lit() ?: return@Canvas, sparks = true, others = false) }
    Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.bursts")) { bursts(this@Bursts, land, rockets, grass, lit() ?: return@Canvas, sparks = !inSky, others = true) }
}

/** Their [sparks] as they are open, and the [others]: what goes up, and their light. */
private fun DrawScope.bursts(view: GardenView, land: GardenPicture, rockets: List<Triple<Int, Int, Rocket>>, grass: Int, ms: Long, sparks: Boolean, others: Boolean) = with(view) {
    val top = floor(fit.top).toInt()
    val wide = ((land.line - top) * 0.2f).roundToInt().coerceIn(LEAST, WIDE)
    for ((x, row, r) in rockets) {
        val y = row.coerceAtLeast(top + wide + 2)
        val t = ms - r.from
        if (t in 0 until UP_MS && others) rises(this@bursts, x, y, grass, Int.MAX_VALUE, t / UP_MS.toFloat())
        else if (t in UP_MS until UP_MS + r.opens.ms) opens(this@bursts, r, x, y, wide, (t - UP_MS) / r.opens.ms.toFloat(), ms, sparks, others) { if (land.behind != null) Int.MAX_VALUE else land.skyEnds(it) }
    }
}

/** How wide a rocket has opened at [k] of its time: fast at first, and then hardly any further. */
private fun reaches(k: Float) = 1 - (1 - k).pow(3)

/** A rocket on its way from the grass in row [line] to where it opens, [k] of that so far, seen from where the sky [ends] on. */
private fun GardenView.rises(on: DrawScope, x: Int, y: Int, line: Int, ends: Int, k: Float) = with(on) {
    val at = line - ((line - y) * k * (2 - k)).roundToInt()
    for (i in 0..FUSES) if (at + 2 * i < ends) box(x, at + 2 * i, 1, 2, if (i == 0) WARM else FUSE, if (i == 0) 1f else 0.95f - i * 0.15f)
}

/**
 * One that has opened at [x], [y], as [wide] as they do here, [k] of its time so far: its [glows], the light in the sky, and its [sparks], each
 * with its tail, for as long as they are above where the sky [ends] in their column.
 */
private fun GardenView.opens(on: DrawScope, r: Rocket, x: Int, y: Int, wide: Int, k: Float, ms: Long, sparks: Boolean, glows: Boolean, ends: (Int) -> Int) = with(on) {
    val light = GLOW * (1 - k) * (1 - k)
    if (glows && light > 0.01f) for (part in GLOWS) {
        val round = (wide * part * (0.4f + 0.6f * reaches(k))).roundToInt()
        for (j in -round..round) { val half = sqrt((round * round - j * j).toFloat()).roundToInt(); box(x - half, y + j, 2 * half + 1, 1, r.colour, light) }
    }
    val left = if (k < FADES) 1f else (1 - k) / (1 - FADES)
    val all = if (sparks) r.opens.sparks else emptyList()
    fun bit(s: Spark, k: Float, large: Int, colour: Color, alpha: Float) {
        val (px, py) = x + (s.across * wide * reaches(k)).roundToInt() to y + ((s.down * reaches(k) + r.opens.sinks * k * k) * wide).roundToInt()
        if (py < ends(px)) box(px, py, large, large, colour, alpha)
    }
    for (i in all.indices) {
        val spark = all[i]
        val colour = if (k < BRIGHT) Color.White else if (spark.second) r.second else r.colour
        for (j in r.opens.tail downTo 1) if (k > j * STEP) bit(spark, k - j * STEP, 1, colour, left * 0.75f * (1 - j / (r.opens.tail + 1f)))
        // It twinkles before it goes out: not all of them at once.
        if (k < FADES || (ms / 80 + i * 5) % 4 != 0L) bit(spark, k, if (k < FADES) 2 else 1, colour, left)
    }
}
