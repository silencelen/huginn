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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.BuddyWords
import kotlinx.coroutines.flow.StateFlow

/*
 * The buddy on a phone, which has no panel for it to live in: it looks over an edge, with its chin and its
 * front paws on it. Over the bar of tabs it is there whenever a list is ([BuddyOnEdge]). In a conversation
 * it comes up over the message box when it has a reason to, in a room of its own ([BuddyUnderConversation]).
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
) {
    val sheet = state.onEdge
    val there = shown && sheet != null
    val hidden = remember { Animatable(1f) }
    val brings = broughtHere(state, still, onCame, onBrought)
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
    Box(modifier.fillMaxWidth().height(with(density) { room.toDp() }).clipToBounds().testTag(BUDDY_EDGE_TAG)) {
        BuddyPeek(state, BuddyClips.NOW, playing, onOpen, onActed) {
            IntOffset(BuddyWalk.RISE_AT.dp.roundToPx(), room + (hidden.value * room).toInt())
        }
    }
}

/**
 * Under a conversation, right above the message box: nothing, and while the buddy looks over that the room it has
 * there ([BuddyRoom]). Where it is meanwhile is [walk]'s.
 *
 * @param drags where a finger that drags [list] from here is told of
 * @param usable false while something else has that place: the keyboard, or a question's card
 * @param elsewhere it is in another place on this screen: over the edge of a list beside this, or in its meadow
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
) {
    // An egg that opens while somebody reads here, and nothing but this, has nobody to see it: next time there is
    // the chick. It opens once in a buddy's life, so a place that shows it is left to show it to the end.
    state.opening?.takeIf { !elsewhere }?.let { act -> LaunchedEffect(act.id) { onActed(act.id) } }
    val density = LocalDensity.current
    val tall = remember(state.peek, density) { state.peek?.let { density.buddyRoomFor(it, BUDDY_PEEK_SIZE) } ?: 0 }
    BuddyRoom(walk, tall, list, drags = drags, usable = usable && !elsewhere) { feet ->
        val out = walk.out.collectAsState()
        val clip by remember(walk) { derivedStateOf { out.value?.clip ?: BuddyClips.NOW } }
        val mirrored by remember(walk) { derivedStateOf { out.value?.mirrored == true } }
        // It goes home, which is where its person is going.
        BuddyPeek(state, clip, playing, onOpen = { walk.call(); onOpen() }, onActed, mirrored, feet)
    }
}

/** It, or its egg, at [feet]: one press is what it takes. */
@Composable
private fun BuddyPeek(
    state: BuddyState,
    clip: String,
    playing: StateFlow<Boolean>,
    onOpen: () -> Unit,
    onActed: (Long) -> Unit,
    mirrored: Boolean = false,
    feet: Density.() -> IntOffset?,
) {
    val view = state.view ?: return
    val sheet = state.onEdge ?: return
    val opening = state.opening != null
    BuddyStanding(
        state, sheet, if (opening || sheet === state.egg) BuddyClips.WAITING else clip, playing, onActed, feet,
        hand = Modifier
            .semantics { contentDescription = if (opening) BuddyWords.HATCHING else BuddyWords.picture(view) }
            .pressable("Go to its meadow", MaterialTheme.colorScheme.primary, onOpen)
            .testTag(BUDDY_PEEK_TAG),
        size = BUDDY_PEEK_SIZE, mirrored = mirrored, over = true,
    )
}
