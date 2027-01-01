package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyGround
import com.silencelen.huginn.ui.BuddyLedge
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.NewestInGlide
import com.silencelen.huginn.ui.buddyPixel
import com.silencelen.huginn.ui.extent
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.onScrollInput
import com.silencelen.huginn.ui.system.Scale
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/** It comes out only where this much of a conversation is above the ledge, its own room included, and this much of one across. */
private val LEAST_ABOVE = 260.dp
private val LEAST_ACROSS = 240.dp

/** How long the room for it takes to open and to close: an eye on the last line can follow it, and it is open before the buddy is in it. */
private const val ROOM_MS = 320

/**
 * The room the buddy has to itself while it is out: between a conversation and the message box, or whatever
 * stands over that, and no height at all while it is at home. Its lower edge is the ledge.
 *
 * ⚠ THE CONVERSATION ENDS HIGHER MEANWHILE, and the buddy is never drawn over it. That is the
 * promise it came with ("never covers what you are reading"), and why this is not an overlay.
 * For the conversation it is what a card over the message box is: a reader at the end stays at
 * the end, and one further up sees nothing move.
 *
 * @param tall how high it is when it is open, in pixels ([buddyRoomFor])
 * @param list the conversation above: a reader at its end is taken along while the room opens
 *   ([NewestInGlide]), and the wheel over the room turns it, as it did when the room was part of it
 * @param onScroll somebody turned the wheel here
 * @param drags where a finger that drags [list] from here is told of
 * @param usable false while it is not to come here, whatever room there would be
 * @param there false where it does not come at all. Where it does it leaves on foot when this is no longer [usable], if it has come like that
 * @param content the buddy while it stands here, with its feet where it is told ([BuddyStanding])
 */
@Composable
fun BuddyRoom(
    walk: BuddyWalk,
    tall: Int,
    list: LazyListState?,
    onScroll: () -> Unit = {},
    drags: MutableInteractionSource? = null,
    usable: Boolean = true,
    there: Boolean = usable,
    content: @Composable BoxScope.(feet: Density.() -> IntOffset?) -> Unit,
) {
    val density = LocalDensity.current
    val open by walk.room.collectAsState()
    val out = walk.out.collectAsState()
    val ledge = walk.ledge.collectAsState()
    val away by remember(walk) { derivedStateOf { out.value != null } }
    var height by remember { mutableIntStateOf(if (open) tall else 0) }
    LaunchedEffect(open, away, tall, list) {
        // While it is out the room only grows: its pictures change with its mood.
        val wanted = if (open) maxOf(tall, height) else 0
        // Gone all at once, by its person's turn to something else: there is nothing left to make room for.
        if (!away) height = 0
        else if (height != wanted) {
            val glide = list?.let(::NewestInGlide)
            animate(height.toFloat(), wanted.toFloat(), animationSpec = tween(ROOM_MS)) { at, _ ->
                val next = at.roundToInt()
                if (next > height) glide?.step(next - height)
                height = next
            }
        }
    }
    val foot = walk.foot.collectAsState()
    val afoot by remember(walk) { derivedStateOf { foot.value != null } }
    val may by rememberUpdatedState(usable || there && afoot)
    var line by remember { mutableStateOf<BuddyLedge?>(null) }
    LaunchedEffect(walk, usable, may) { walk.welcome.value = usable; walk.ledge.value = line.takeIf { may } }
    val needed by rememberUpdatedState(tall)
    DisposableEffect(walk) {
        walk.roomy = { height >= needed }
        onDispose { walk.ledge.value = null; walk.welcome.value = true; walk.roomy = { true } }
    }
    AsDrawn {
        Box(
            Modifier.fillMaxWidth()
                .layout { room, limits ->
                    val high = height.coerceAtMost(limits.maxHeight)
                    room.measure(limits.copy(minHeight = high, maxHeight = high)).let { layout(it.width, high) { it.place(0, 0) } }
                }
                .onGloballyPositioned { line = density.ledgeUnder(it, list); walk.ledge.value = line.takeIf { may } }
                // Its pictures can grow with its mood before the room has, and it may be behind the ledge still.
                .clipToBounds()
                .then(list?.let { Modifier.turns(it, onScroll, drags) } ?: Modifier),
        ) {
            // On foot it comes in over the near end of this, and goes out over that. Through the air it does so before the frame of the window.
            val stands by remember(walk) { derivedStateOf { ledge.value != null && out.value?.on.let { it == BuddyGround.LEDGE || it == BuddyGround.END && foot.value != null } } }
            if (stands) content {
                val on = ledge.value ?: return@content null
                // Its feet are on the lower edge of this very box, wherever that is by now.
                out.value?.let { b -> b.place(on)?.let { IntOffset((it.x - on.left).dp.roundToPx(), height + b.low.dp.roundToPx()) } }
            }
        }
    }
}

/** A scene, which is no text: for somebody who reads from the right it is not the other way round. */
@Composable
internal fun AsDrawn(content: @Composable () -> Unit) = CompositionLocalProvider(LocalReading provides reading(), LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/** Words that stand in such a scene are for whoever reads them, from their own side. */
@Composable
internal fun AsRead(content: @Composable () -> Unit) = CompositionLocalProvider(LocalLayoutDirection provides reading(), content = content)

/** The way they read, also in the middle of a scene. */
@Composable
internal fun reading(): LayoutDirection = LocalReading.current ?: LocalLayoutDirection.current
private val LocalReading = staticCompositionLocalOf<LayoutDirection?> { null }

/**
 * Has the wheel turn [list] here as far as it does over the list itself.
 *
 * ⚠ FOR THE WHEEL THIS IS AS TALL AS THE LIST, reaching up out of sight. How far one notch goes is reckoned from
 * the height of what is under the cursor, and over a room this low the conversation went a sixth of the way.
 */
@Composable
private fun Modifier.turns(list: LazyListState, onScroll: () -> Unit, drags: MutableInteractionSource?): Modifier {
    val tall by remember(list) { derivedStateOf { list.layoutInfo.viewportSize.height } }
    val back = ScrollableDefaults.reverseDirection(LocalLayoutDirection.current, Orientation.Vertical, reverseScrolling = false)
    val low = remember { intArrayOf(0) }
    return layout { room, limits ->
        low[0] = limits.maxHeight
        val high = maxOf(tall, low[0])
        room.measure(limits.copy(minHeight = high, maxHeight = high)).let { layout(it.width, low[0]) { it.place(0, low[0] - high) } }
    }
        .onScrollInput(onScroll)
        .scrollable(list, Orientation.Vertical, reverseDirection = back, interactionSource = drags)
        .layout { room, limits ->
            room.measure(limits.copy(minHeight = low[0], maxHeight = low[0])).let { layout(it.width, limits.maxHeight) { it.place(0, limits.maxHeight - low[0]) } }
        }
}

/** As high as [sheet]'s buddy ever stands when it is about [size] wide, whatever it does out here, and a little air, in pixels. */
fun Density.buddyRoomFor(sheet: BuddySheet, size: Dp): Int =
    (sheet.ground() - (sheet.extent(BuddyClips.NOW, BuddyClips.WALK, BuddyClips.PETTED, BuddyClips.POKED)?.top ?: 0)) * buddyPixel(size.toPx(), sheet.size) + Scale.s4.roundToPx()

/** @param list the conversation over it: where the room is in a box of its own, how far down it is in that says nothing */
private fun Density.ledgeUnder(room: LayoutCoordinates, list: LazyListState?): BuddyLedge? {
    val left = room.positionInRoot().x
    val foot = room.size.height
    val over = maxOf(room.positionInParent().y, list?.layoutInfo?.viewportSize?.height?.toFloat() ?: 0f)
    if ((over + foot).toDp() < LEAST_ABOVE || room.size.width.toDp() < LEAST_ACROSS) return null
    return BuddyLedge(left.toDp().value, (left + room.size.width).toDp().value, (room.positionInRoot().y + foot).toDp().value)
}

/**
 * The buddy somewhere else than in a place of its own: playing [clip] with its feet at [feet] of the box this is in.
 *
 * @param sheet what it is drawn from; [BuddyFigure]'s, whatever it does meanwhile
 * @param feet read where it is placed: its steps, several a second, compose nothing
 * @param hand is given to what is drawn of it, and to no more: beside it is the window's own
 * @param around a shell's wrap for that
 * @param air as in [BuddyFigure]
 * @param pixel as in [BuddySprite], and so is [lean]
 */
@Composable
fun BuddyStanding(
    state: BuddyState,
    sheet: BuddySheet,
    clip: String,
    playing: StateFlow<Boolean>,
    onActed: (Long) -> Unit,
    feet: Density.() -> IntOffset?,
    hand: Modifier,
    size: Dp = BUDDY_SIZE,
    mirrored: Boolean = false,
    over: Boolean = false,
    around: @Composable (content: @Composable () -> Unit) -> Unit = { it() },
    air: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    pixel: Float? = null,
    lean: (() -> Float)? = null,
) {
    val density = LocalDensity.current
    val large = pixel ?: with(density) { buddyPixel(size.toPx(), sheet.size).toFloat() }
    fun long(many: Int) = (many * large).roundToInt()
    // As large as it is, also in a room that has not grown to that yet.
    Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset { (feet() ?: IntOffset.Zero) - IntOffset((sheet.size * large / 2).toInt(), long(sheet.ground())) }) {
        AsDrawn {
            Box {
                BuddyFigure(state, clip, playing, onActed, size = size, mirrored = mirrored, over = over, air = air, pixel = pixel, lean = lean)
                val body = remember(sheet, clip) { sheet.extent(BuddyClips.NOW, BuddyClips.WALK) ?: sheet.extent(clip) } ?: return@Box
                Box(Modifier.offset { IntOffset(long(if (mirrored) sheet.size - body.right else body.left), long(body.top)) }) {
                    around {
                        Box(hand.size(with(density) { long(body.right - body.left).toDp() }, with(density) { long(sheet.ground() - body.top).toDp() }))
                    }
                }
            }
        }
    }
}
