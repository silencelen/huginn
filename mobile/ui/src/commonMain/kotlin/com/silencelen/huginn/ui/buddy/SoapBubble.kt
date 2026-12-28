package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Checkroom
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Egg
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.LocalFlorist
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Park
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SportsBaseball
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Waves
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyNotNow
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.extent
import com.silencelen.huginn.ui.pixels
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The soap bubbles that come up round the buddy: whatever somebody can do is one of them, with a little picture in it and
 * its name under it.
 */

/**
 * One of them.
 *
 * @property id what it does, in a word: the same for as long as it does that
 * @property name what stands under it, which is short, and [says] all of it for whoever has it read out
 * @property picture the name of the little picture in it. A server that has none of those leaves it to the app's own icon for that.
 * @property face somebody who is in it, and not a picture
 * @property on false: there is nothing for it to do now. It stays where it is, and says so.
 * @property whyNot the same, and this is why, in a short sentence: a press on it is answered with that
 * @property worn the buddy is wearing that now
 */
class Bubble(
    val id: String, val name: String, val picture: String, val says: String = name, val face: BuddySheet? = null, val on: Boolean = true, val whyNot: String? = null, val worn: Boolean = false, val press: () -> Unit,
) {
    internal val can: Boolean get() = on && whyNot == null

    /** The same at the same place, once it is over ([why]). Of what was looked for still there is none. */
    internal fun over(why: String) = Bubble(id, name, picture, says, face, on, if (whyNot == BuddyNotNow.LOOKS) BuddyNotNow.NOTHING_YET else whyNot ?: why, worn, press)
}

/** The little pictures there are, by their names ([com.silencelen.huginn.data.BubblePictures]). */
val LocalBubblePictures = compositionLocalOf<Map<String, GardenPicture>> { emptyMap() }

/** So wide and high is the round part of one, its name is so high, and with that it takes so much room from side to side. */
internal val BUBBLE = 60.dp
internal val BUBBLE_NAME = 18.dp
internal val BUBBLE_WIDE = 78.dp
internal val BUBBLE_TALL = BUBBLE + BUBBLE_NAME

/** The names grow with somebody's letters, and the room for them: so much, or what there is room for ([LocalNames]). */
@Composable
internal fun nameScale(): Float = LocalNames.current ?: LocalDensity.current.fontScale.coerceAtMost(LETTERS_MOST)
internal const val LETTERS_MOST = 1.6f
internal val LocalNames = compositionLocalOf<Float?> { null }

/**
 * One soap bubble: see-through, with a thin rim that plays in all colours and a light on it. It comes up as the [nth] of some,
 * each a moment after the one before, and floats a little from then on. Where nothing is to move ([still]) it is there.
 *
 * All of it can be pressed, its name too, by a finger, the mouse, or Enter while the keyboard is on it.
 *
 * @param room so wide its name can be
 * @param dark all is dark behind it: then there is more light in it
 * @param onWhy a press on one that is not possible now says why
 */
@Composable
fun SoapBubble(
    of: Bubble, modifier: Modifier = Modifier, nth: Int = 0, still: Boolean = false, tag: String = "$BUBBLE_TAG.${of.id}", room: Dp = BUBBLE_WIDE * nameScale(), dark: Boolean = false, onWhy: (String) -> Unit = {},
) {
    val hand = remember { MutableInteractionSource() }
    val pointed by hand.collectIsHoveredAsState()
    val focused by hand.collectIsFocusedAsState()
    val pressed by hand.collectIsPressedAsState()
    val (large, seen) = remember { Animatable(if (still) 1f else FROM) to Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (still) { large.snapTo(1f); seen.snapTo(1f); return@LaunchedEffect }
        delay(nth * APART_MS)
        launch { seen.animateTo(1f, tween(UP_MS / 2)) }
        large.animateTo(1f, tween(UP_MS, easing = SPRINGS))
    }
    val lifts by animateFloatAsState(if (pressed) 0.93f else if (pointed || focused) 1.08f else 1f, if (still) snap() else tween(110))
    // The one beside it goes the other way, at the same moment: that is one new picture for all of them.
    val far = with(LocalDensity.current) { FLOATS.roundToPx() }
    val floats = swings(far, FLOATS_MS, still)
    Column(
        modifier.graphicsLayer {
            scaleX = large.value; scaleY = large.value; alpha = seen.value
            translationY = if (still) 0f else (floats.intValue - far / 2) * (if (nth % 2 == 0) 1f else -1f)
        }
            .hoverable(hand).pointerHoverIcon(if (of.can) PointerIcon.Hand else PointerIcon.Default)
            .semantics(mergeDescendants = true) {
                contentDescription = of.says
                (of.whyNot ?: GardenWords.WORN.takeIf { of.worn })?.let { stateDescription = it }
                if (!of.on) disabled()
            }.pressable(of.name, hand) { if (of.can) of.press() else of.whyNot?.let(onWhy) }.testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(BUBBLE).graphicsLayer { scaleX = lifts; scaleY = lifts; alpha = if (of.can) 1f else NOT_NOW }.then(if (of.worn) Modifier.drawBehind { shines() } else Modifier)
                .soapy(bright = pointed || focused, ringed = focused, dark = dark),
            contentAlignment = Alignment.Center,
        ) { InBubble(of) }
        Written(of.name, Modifier.widthIn(max = room + 6.dp), dim = !of.can)
    }
}

const val BUBBLE_TAG = "bubble"

/** A smaller one without a name under it, for something that is always in the same place: [says] is what it does, for whoever has it read out. */
@Composable
internal fun Ball(picture: String, says: String, modifier: Modifier = Modifier, onPress: () -> Unit) {
    val hand = remember { MutableInteractionSource() }
    val pointed by hand.collectIsHoveredAsState()
    val focused by hand.collectIsFocusedAsState()
    Box(
        modifier.size(BALL).hoverable(hand).pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = says }.pressable(says, hand, onPress).soapy(bright = pointed || focused, ringed = focused),
        contentAlignment = Alignment.Center,
    ) { InBubble(Bubble(picture, says, picture) {}, BALL) }
}

private val BALL = 48.dp

/** What is in it, which is [round] wide: somebody, its little picture in whole pixels, or the app's own icon for that. */
@Composable
internal fun InBubble(of: Bubble, round: Dp = BUBBLE) {
    of.face?.let { return Face(it) }
    val picture = LocalBubblePictures.current[of.picture] ?: return Drawn(iconOf(of.picture))
    val image = remember(picture) { bitmapOf(picture.pixels(), picture.wide, picture.tall) }
    val density = LocalDensity.current
    val pixel = remember(picture, density.density) { picture.inBubble(density.density, round) }
    Canvas(Modifier.size(with(density) { (picture.wide * pixel).toDp() }, with(density) { (picture.tall * pixel).toDp() }).clearAndSetSemantics { }) { whole(image, pixel) }
}

/** One of the app's own icons: white with a dark edge, as the names are, so that it is seen in a bubble over anything. */
@Composable
private fun Drawn(icon: ImageVector) {
    val painter = rememberVectorPainter(icon)
    Canvas(Modifier.size(28.dp).clearAndSetSemantics { }) {
        fun once(colour: Color) = with(painter) { draw(size, colorFilter = ColorFilter.tint(colour)) }
        val edge = 1.5.dp.toPx()
        for (n in 0 until 8) translate(cos(n * PI / 4).toFloat() * edge, sin(n * PI / 4).toFloat() * edge) { once(NIGHT) }
        once(Color.White)
    }
}

/** Somebody's face, as if they looked out of it: the rest of them is behind its rim. */
@Composable
private fun Face(of: BuddySheet) {
    // The middle of a face is so far under the top of the head.
    val row = remember(of) { (of.extent(BuddyClips.NOW)?.top ?: 0) + of.size * 3 / 8 }
    val pixel = spriteSize(of, FACE) / of.size
    Box(Modifier.size(BUBBLE - 5.dp).clip(CircleShape), contentAlignment = Alignment.Center) { BuddySprite(of, BuddyClips.NOW, Modifier.wrapContentSize(unbounded = true).offset(y = pixel * (of.size / 2 - row)), size = FACE) }
}

/** How many of the screen's pixels one of the picture's takes in one that is [round] wide: a whole number of them, and all of the picture is in there. */
internal fun GardenPicture.inBubble(density: Float, round: Dp = BUBBLE): Int {
    val (x, y) = (wide - 1) / 2f to (tall - 1) / 2f
    val far = rows.withIndex().maxOfOrNull { (row, dots) -> dots.withIndex().maxOfOrNull { (column, dot) -> if (dot.toString() in palette) hypot(column - x, row - y) + 0.5f else 0f } ?: 0f } ?: 0f
    val dots = if (far * 3 <= (round / 2 - SKIN).value) 3 else 2
    return (dots * density).roundToInt().coerceAtLeast(1)
}

private fun DrawScope.whole(image: ImageBitmap, pixel: Int) =
    drawImage(image, dstSize = IntSize(image.width * pixel, image.height * pixel), dstOffset = IntOffset.Zero, filterQuality = FilterQuality.None)

/** [words] that can be read on anything: on snow, on the meadow by night, and over a list. [dim]: also those, whose edge is as dark. */
@Composable
internal fun Written(words: String, modifier: Modifier = Modifier, dim: Boolean = false) = Box(modifier, contentAlignment = Alignment.Center) {
    val large = nameScale() / LocalDensity.current.fontScale
    val letters = MaterialTheme.typography.bodySmall.merge(NAME).let { it.copy(fontSize = it.fontSize * large, lineHeight = it.lineHeight * large) }
    val edge = with(LocalDensity.current) { 3.dp.toPx() }
    Text(words, Modifier.clearAndSetSemantics { }, style = letters.copy(color = NIGHT.copy(alpha = 0.82f), drawStyle = Stroke(edge, join = StrokeJoin.Round)), maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
    Text(words, style = letters.copy(color = if (dim) DIM else Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
}

/** More than a name of that kind: [words] in as many lines as they need. */
@Composable
internal fun Lined(words: String, style: TextStyle, modifier: Modifier = Modifier, rows: Int = Int.MAX_VALUE, onCut: () -> Unit = {}) = Box(contentAlignment = Alignment.Center) {
    val edge = with(LocalDensity.current) { 3.dp.toPx() }
    Text(words, Modifier.clearAndSetSemantics { }, style = style.copy(color = NIGHT.copy(alpha = 0.82f), drawStyle = Stroke(edge, join = StrokeJoin.Round)), textAlign = TextAlign.Center, maxLines = rows, overflow = TextOverflow.Ellipsis)
    Text(words, modifier, color = Color.White, style = style, textAlign = TextAlign.Center, maxLines = rows, overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow) onCut() })
}

private val NAME = TextStyle(fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)

/** A round thing with something in it becomes a soap bubble. [bright]: somebody is at it, and [ringed] so that whoever uses a keyboard sees where they are. [dark]: so it is behind it. */
internal fun Modifier.soapy(bright: Boolean = false, ringed: Boolean = false, dark: Boolean = false): Modifier = drawWithContent {
    skin(bright, dark)
    drawContent()
    light(ringed)
}

/** As [soapy], for one that is drawn out to hold more words, and as [round] at its ends. */
internal fun Modifier.soapyLong(round: Dp, bright: Boolean = false, dark: Boolean = false): Modifier = drawWithContent {
    val r = minOf(round.toPx(), size.minDimension / 2)
    val rim = 2.dp.toPx()
    val (corner, inside) = Offset(rim, rim) to Size(size.width - 2 * rim, size.height - 2 * rim)
    val ends = CornerRadius(r - rim)
    drawRoundRect(NIGHT.copy(alpha = 0.16f), Offset(0f, rim / 2), Size(size.width, size.height - rim / 2), CornerRadius(r))
    drawRoundRect(Brush.verticalGradient(0f to Color(0x99C4DEFF), 0.45f to Color(0x59CFE3FF), 0.85f to Color(0x80D9E4FF), 1f to Color(0xB8F3DCFF)), corner, inside, ends)
    if (dark) drawRoundRect(Color.White.copy(alpha = 0.40f), corner, inside, ends)
    if (bright) drawRoundRect(Color.White.copy(alpha = 0.28f), corner, inside, ends)
    drawContent()
    drawRoundRect(Brush.sweepGradient(RAINBOW, center), corner, inside, ends, style = Stroke(1.8.dp.toPx()))
    drawRoundRect(NIGHT.copy(alpha = 0.30f), corner - Offset(1.dp.toPx(), 1.dp.toPx()), Size(inside.width + 2.dp.toPx(), inside.height + 2.dp.toPx()), CornerRadius(r), style = Stroke(0.8.dp.toPx()))
    // The light on it is where it is on a round one, and lies along it.
    val (w, high) = (r - rim) * 1.44f to rim + (r - rim) * 0.28f
    drawArc(Color.White.copy(alpha = 0.92f), 196f, 60f, false, Offset(rim + (r - rim) * 0.28f, high), Size(w, w), style = Stroke(r * 0.12f, cap = StrokeCap.Round))
    drawLine(Color.White.copy(alpha = 0.80f), Offset(rim + r * 1.3f, high), Offset(rim + r * 1.3f + (inside.width - 2.6f * r).coerceIn(0f, r * 1.2f), high), r * 0.10f, StrokeCap.Round)
}

/** All that is behind what is in it. */
private fun DrawScope.skin(bright: Boolean, dark: Boolean) {
    val r = round()
    val at = center
    // Its shade: on snow there would be nothing to be seen of it.
    drawCircle(Brush.radialGradient(0.86f to NIGHT.copy(alpha = 0.20f), 1f to Color.Transparent, center = at + Offset(0f, r * 0.05f), radius = r * 1.1f), r * 1.1f, at + Offset(0f, r * 0.05f))
    // A little of the sky in it, so that what is in it stands out from whatever is behind.
    drawCircle(Brush.radialGradient(0f to Color(0x66DCEBFF), 0.55f to Color(0x4DCFE3FF), 0.84f to Color(0x80C4DEFF), 0.95f to Color(0xB8F3DCFF), 1f to Color(0xCCD9FFF2), center = at, radius = r), r, at)
    if (dark) drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = 0.52f), 0.7f to Color.White.copy(alpha = 0.40f), 1f to Color.White.copy(alpha = 0.06f), center = at, radius = r), r, at)
    if (bright) drawCircle(Color.White.copy(alpha = 0.28f), r, at)
}
private fun DrawScope.round(): Float = size.minDimension / 2 - 2.dp.toPx()

/** Its rim, and the light on it: whatever is in it is behind that. */
private fun DrawScope.light(ringed: Boolean) {
    val r = round()
    val at = center
    drawCircle(Brush.sweepGradient(RAINBOW, at), r - 0.75.dp.toPx(), at, style = Stroke(1.8.dp.toPx()))
    drawCircle(NIGHT.copy(alpha = 0.30f), r + 0.4.dp.toPx(), at, style = Stroke(0.8.dp.toPx()))
    // The light on it, and what comes back of that from the other side.
    val box = Size(r * 1.56f, r * 1.56f)
    val corner = at - Offset(box.width / 2, box.height / 2)
    drawArc(Color.White.copy(alpha = 0.92f), 196f, 52f, false, corner, box, style = Stroke(r * 0.12f, cap = StrokeCap.Round))
    drawArc(Color.White.copy(alpha = 0.92f), 262f, 3f, false, corner, box, style = Stroke(r * 0.11f, cap = StrokeCap.Round))
    drawArc(Color.White.copy(alpha = 0.42f), 28f, 38f, false, corner, box, style = Stroke(r * 0.07f, cap = StrokeCap.Round))
    if (ringed) {
        drawCircle(NIGHT, r + 1.dp.toPx(), at, style = Stroke(4.dp.toPx()))
        drawCircle(Color.White, r + 1.dp.toPx(), at, style = Stroke(2.dp.toPx()))
    }
}

private val RAINBOW = listOf(0xFF7FC4FF, 0xFFA9A2FF, 0xFFFF9FD6, 0xFFFFCF8F, 0xFFA6F0C2, 0xFF7FC4FF).map(::Color)
internal val NIGHT = Color(0xFF16203C)

/** Its picture stays so far off its rim. And so large is somebody in it. */
private val SKIN = 3.dp
private val FACE = 64.dp

/** One that has nothing to do is as faint as this, and so are the letters of its name: not see-through, or on snow nobody could read it. */
private const val NOT_NOW = 0.42f
private val DIM = Color(0xFFB4BFD6)

/** A ring of warm light round what it is wearing. */
private fun DrawScope.shines() {
    val r = round()
    drawCircle(Brush.radialGradient(0.80f to GLOW.copy(alpha = 0.9f), 1f to GLOW.copy(alpha = 0f), center = center, radius = r * 1.3f), r * 1.3f)
    drawCircle(GLOW, r + 2.dp.toPx(), style = Stroke(3.dp.toPx()))
}
private val GLOW = Color(0xFFFFD66B)

/** They come up from so small, each so long after the one before, and take so long for it, a little larger at first than they are. */
private const val FROM = 0.2f
private const val APART_MS = 40L
private const val UP_MS = 230
private val SPRINGS = CubicBezierEasing(0.2f, 1.5f, 0.45f, 1f)

/** So far they float, from the top to the bottom, and take so long for that. */
private val FLOATS = 5.dp
private const val FLOATS_MS = 3_400

/**
 * Goes from 0 to [far] and back for ever, in the glass's own pixels, and takes [ms] for each way. ⚠ By whole ones, and by the clock rather
 * than by the frames: all of the garden behind it is drawn anew with each step, and with an animation that would be sixty times a second.
 */
@Composable
internal fun swings(far: Int, ms: Int, still: Boolean): IntState {
    val at = remember { mutableIntStateOf(0) }
    LaunchedEffect(far, ms, still) {
        at.intValue = 0
        if (still) return@LaunchedEffect
        var gone = 0L
        while (true) {
            delay(SWING_MS)
            gone = (gone + SWING_MS) % (2L * ms)
            at.intValue = ((1 - cos(PI * gone / ms)) / 2 * far).roundToInt()
        }
    }
    return at
}
private const val SWING_MS = 40L

/** The app's own icon for the picture of that name, for a server that has none of them. */
internal fun iconOf(picture: String): ImageVector = when (picture.substringBefore(' ')) {
    "ball" -> Icons.Outlined.SportsBaseball
    "tree" -> Icons.Outlined.Park
    "hand" -> Icons.Outlined.PanTool
    "finger" -> Icons.Outlined.TouchApp
    "kite" -> Icons.Outlined.Air
    "fire" -> Icons.Outlined.LocalFireDepartment
    "stones" -> Icons.Outlined.Waves
    "chest" -> Icons.Outlined.Inventory2
    "cookie" -> Icons.Outlined.Cookie
    "soup" -> Icons.Outlined.Restaurant
    "cake" -> Icons.Outlined.Cake
    "wear", "hanger", "line" -> Icons.Outlined.Checkroom
    "picture", "painting" -> Icons.Outlined.Image
    "page" -> Icons.Outlined.Description
    "tune" -> Icons.Outlined.MusicNote
    "letter", "postcard" -> Icons.Outlined.MailOutline
    "book" -> Icons.AutoMirrored.Outlined.MenuBook
    "story" -> Icons.Outlined.AutoStories
    "heart" -> Icons.Outlined.FavoriteBorder
    "back" -> Icons.AutoMirrored.Outlined.ArrowBack
    "next" -> Icons.AutoMirrored.Outlined.ArrowForward
    "away" -> Icons.Outlined.Close
    "camera" -> Icons.Outlined.PhotoCamera
    "moon" -> Icons.Outlined.Bedtime
    "hush" -> Icons.Outlined.NotificationsOff
    "talk" -> Icons.Outlined.ChatBubbleOutline
    "idea" -> Icons.Outlined.Lightbulb
    "home" -> Icons.Outlined.Home
    "egg" -> Icons.Outlined.Egg
    "gear" -> Icons.Outlined.Settings
    "map" -> Icons.Outlined.Map
    "listen" -> Icons.Outlined.PlayArrow
    "stop" -> Icons.Outlined.Stop
    "save" -> Icons.Outlined.FileDownload
    "share" -> Icons.Outlined.Share
    "star" -> Icons.Outlined.StarBorder
    "flower" -> Icons.Outlined.LocalFlorist
    else -> Icons.Outlined.MoreHoriz
}
