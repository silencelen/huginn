package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyFoot
import com.silencelen.huginn.ui.BuddyGround
import com.silencelen.huginn.ui.BuddyLedge
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.BuddyWords
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/*
 * The buddy on a phone, which has no panel for it to live in: it looks over an edge, with its chin and its
 * front paws on it. Over the bar of tabs it is there whenever a list is ([BuddyOnEdge]). In a conversation
 * it comes up over the message box when it has a reason to, in a room of its own ([BuddyUnderConversation]). With a
 * list and a conversation side by side it goes over there from under the list, on foot.
 * A tap opens its meadow, where all the rest is.
 */

/** How big it is where it looks over an edge: two dp to a pixel of its picture. */
val BUDDY_PEEK_SIZE: Dp = 64.dp

const val BUDDY_EDGE_TAG = "buddy.edge"
const val BUDDY_PEEK_TAG = "buddy.peek"

/**
 * Looking over the lower edge of the box this is in, a little in from its left.
 *
 * It comes up when it is first there, or there again. An egg stands on the edge, and opens there when it was
 * hatched on another client.
 *
 * The first egg does not come up: Huginn brings it, from over the list, and sets it down on the edge.
 *
 * @param shown false while it is somewhere else: it goes down for that, and comes up after it
 * @param onOpen a tap on it
 * @param still as [BuddySection]'s, with [onCame] and [onBrought]
 * @param walk its walks, where it goes over to a conversation beside this from here: then it is drawn here for as long as it is on this edge. Null: it stays
 */
@Composable
fun BuddyOnEdge(
    state: BuddyState,
    shown: Boolean,
    playing: StateFlow<Boolean>,
    onOpen: () -> Unit,
    onActed: (Long) -> Unit,
    modifier: Modifier = Modifier,
    still: Boolean = false,
    onCame: () -> Unit = {},
    onBrought: () -> Unit = {},
    walk: BuddyWalk? = null,
) {
    val sheet = state.onEdge
    val there = shown && sheet != null
    val hidden = remember { Animatable(1f) }
    val brings = broughtHere(state, still, onCame, onBrought)
    val out = walk?.out?.collectAsState()
    // An egg goes nowhere, nor does what is not up here.
    val goes = there && brings == null && sheet === state.peek
    var edge by remember { mutableStateOf<BuddyFoot?>(null) }
    LaunchedEffect(walk, goes) {
        // From over there it does not come back only to go down.
        if (!there && out?.value != null) hidden.snapTo(1f)
        walk?.foot?.value = edge.takeIf { goes }
    }
    DisposableEffect(walk) { onDispose { walk?.foot?.value = null } }
    // What it stood on over there can go from under it: then it comes up here.
    val back by rememberUpdatedState(there)
    LaunchedEffect(walk) {
        var last: BuddyGround? = null
        walk?.out?.collect { now ->
            if (now == null && last != null && last != BuddyGround.FOOT && back) launch { hidden.snapTo(1f); hidden.animateTo(0f, tween(BuddyWalk.RISE_MS.toInt(), easing = LinearOutSlowInEasing)) }
            last = now?.on
        }
    }
    LaunchedEffect(there, brings != null) {
        if (brings != null) hidden.snapTo(if (there) 0f else 1f)
        else hidden.animateTo(if (there) 0f else 1f, tween(BuddyWalk.RISE_MS.toInt(), easing = LinearOutSlowInEasing))
    }
    val gone by remember { derivedStateOf { hidden.value == 1f } }
    if (sheet == null || !there && gone) return
    val density = LocalDensity.current
    val room = remember(sheet, density) { density.buddyRoomFor(sheet, BUDDY_PEEK_SIZE) }
    if (brings != null) {
        if (there) RavenBrings(brings, sheet, BUDDY_PEEK_SIZE, BuddyWalk.RISE_AT.dp, playing, onCame, onBrought, modifier.fillMaxWidth().height(with(density) { room.toDp() }).testTag("$BUDDY_EDGE_TAG.raven"))
        return
    }
    val fromTheRight = LocalLayoutDirection.current == LayoutDirection.Rtl
    val may by rememberUpdatedState(goes)
    val measured = if (walk == null) Modifier else Modifier.onGloballyPositioned { edge = density.footUnder(it, fromTheRight); if (may) walk.foot.value = edge }
    // In its place it is what is pressed. On its way it goes by in front of what the list has there, and takes nothing from that.
    val goesBy by remember(out) { derivedStateOf { out?.value != null } }
    Box(modifier.fillMaxWidth().height(with(density) { room.toDp() }).testTag(BUDDY_EDGE_TAG).letsThrough(goesBy).then(measured).clipToBounds()) {
        val here by remember(out) { derivedStateOf { out?.value.let { it == null || it.on == BuddyGround.FOOT } } }
        if (!here) return@Box
        val clip by remember(out) { derivedStateOf { out?.value?.clip ?: BuddyClips.NOW } }
        val mirrored by remember(out) { derivedStateOf { out?.value?.mirrored == true } }
        BuddyPeek(state, clip, playing, onOpen, onActed, mirrored, goesBy) {
            val along = out?.value?.let { b -> edge?.edge?.let { if (fromTheRight) it.right - b.at.x else b.at.x - it.left } } ?: BuddyWalk.RISE_AT
            IntOffset(along.dp.roundToPx(), room + (hidden.value * room).toInt())
        }
    }
}

/** What is under the list in this box, and where its place is on that: [BuddyWalk.RISE_AT] in from where its rows begin. */
private fun Density.footUnder(list: LayoutCoordinates, fromTheRight: Boolean): BuddyFoot {
    val (x, y) = list.positionInRoot()
    val edge = BuddyLedge(x.toDp().value, (x + list.size.width).toDp().value, (y + list.size.height).toDp().value)
    return BuddyFoot(edge, if (fromTheRight) edge.right - BuddyWalk.RISE_AT else edge.left + BuddyWalk.RISE_AT)
}

/**
 * Under a conversation, right above the message box: nothing, and while the buddy looks over that the room it has
 * there ([BuddyRoom]). Where it is meanwhile is [walk]'s.
 *
 * @param drags where a finger that drags [list] from here is told of
 * @param usable false while something else has that place: the keyboard, or a question's card
 * @param elsewhere it is in another place on this screen: over the edge of a list beside this, or in its meadow
 * @param beside there is a list beside this, and it is over the edge of that. It comes here from there, once it can ([BuddyOnEdge])
 */
@Composable
fun BuddyUnderConversation(
    state: BuddyState,
    walk: BuddyWalk,
    list: LazyListState,
    drags: MutableInteractionSource,
    usable: Boolean,
    playing: StateFlow<Boolean>,
    onOpen: () -> Unit,
    onActed: (Long) -> Unit,
    elsewhere: Boolean = false,
    beside: Boolean = false,
) {
    // An egg that opens while somebody reads here, and nothing but this, has nobody to see it: next time there is
    // the chick. It opens once in a buddy's life, so a place that shows it is left to show it to the end.
    state.opening?.takeIf { !elsewhere && !beside }?.let { act -> LaunchedEffect(act.id) { onActed(act.id) } }
    val density = LocalDensity.current
    val tall = remember(state.peek, density) { state.peek?.let { density.buddyRoomFor(it, BUDDY_PEEK_SIZE) } ?: 0 }
    val foot = walk.foot.collectAsState()
    val comes by remember(walk) { derivedStateOf { foot.value != null } }
    BuddyRoom(walk, tall, list, drags = drags, usable = usable && !elsewhere, there = !elsewhere && (comes || !beside)) { feet ->
        val out = walk.out.collectAsState()
        val clip by remember(walk) { derivedStateOf { out.value?.clip ?: BuddyClips.NOW } }
        val mirrored by remember(walk) { derivedStateOf { out.value?.mirrored == true } }
        // It goes home, which is where its person is going. From the list beside this it is only here for a while.
        BuddyPeek(state, clip, playing, onOpen = { walk.call(); onOpen() }, onActed, mirrored, away = beside, feet = feet)
    }
}

/**
 * It, or its egg, at [feet]: one press is what it takes. While it [goesBy] only where nothing under it can be pressed. [away] from its own
 * place it is nothing to a reader: a finger that has things read out finds what is there without it.
 */
@Composable
private fun BuddyPeek(
    state: BuddyState,
    clip: String,
    playing: StateFlow<Boolean>,
    onOpen: () -> Unit,
    onActed: (Long) -> Unit,
    mirrored: Boolean = false,
    goesBy: Boolean = false,
    away: Boolean = goesBy,
    feet: Density.() -> IntOffset?,
) {
    val view = state.view ?: return
    val sheet = state.onEdge ?: return
    val opening = state.opening != null
    BuddyStanding(
        state, sheet, if (opening || sheet === state.egg) BuddyClips.WAITING else clip, playing, onActed, feet,
        hand = Modifier
            .then(if (away) Modifier.clearAndSetSemantics { testTag = BUDDY_PEEK_TAG } else Modifier.semantics { contentDescription = if (opening) BuddyWords.HATCHING else BuddyWords.picture(view) })
            .pressable("Go to its meadow", MaterialTheme.colorScheme.primary, goesBy, onOpen)
            .testTag(BUDDY_PEEK_TAG),
        size = BUDDY_PEEK_SIZE, mirrored = mirrored, over = true,
    )
}
