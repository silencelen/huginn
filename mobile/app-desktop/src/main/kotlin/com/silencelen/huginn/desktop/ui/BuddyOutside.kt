package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.ui.common.RowMenu
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyGround
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.buddy.BUDDY_SIZE
import com.silencelen.huginn.ui.buddy.BuddyRoom
import com.silencelen.huginn.ui.buddy.BuddyStanding
import com.silencelen.huginn.ui.buddy.buddyRoomFor
import com.silencelen.huginn.ui.buddy.buddyVerbs

/*
 * The buddy out of its place: when it goes and where is BuddyWalk's (`:core`), and here is
 * what that looks like in this window. Three pieces: its place tells where it is ([BuddyHome]),
 * [BuddyRoom] is under a conversation, right above what it walks on, and has it while it is
 * there, and [BuddyOutside] draws it on the way between the two, over the whole frame.
 */

const val BUDDY_OUT_TAG = "buddy.out"

/**
 * A conversation, and under it the room the buddy has while it is out ([BuddyRoom]). In place of the box with a
 * weight that holds the conversation alone.
 *
 * ⚠ THE ROOM IS INSIDE THE WEIGHT, so everything over the message box is measured before it: a question's card
 * is as tall as it is without a buddy.
 */
@Composable
fun ColumnScope.ConversationOverBuddy(store: AppStore?, list: LazyListState, onScroll: () -> Unit, conversation: @Composable BoxScope.() -> Unit) {
    Column(Modifier.weight(1f).fillMaxWidth()) {
        Box(Modifier.weight(1f).fillMaxWidth(), content = conversation)
        store?.let { BuddyRoom(it, list, onScroll) }
    }
}

/**
 * The room the buddy has while it is out ([BuddyRoom] in `:ui`), with the buddy in it and its menu.
 * Not for the Screen tab, which would resize the session's own terminal.
 */
@Composable
fun BuddyRoom(store: AppStore, list: LazyListState?, onScroll: () -> Unit = {}, keeper: BuddyKeeper = store.buddy) {
    val walk = store.buddyWalk
    val density = LocalDensity.current
    val state by keeper.state.collectAsState()
    val tall = remember(state.sheet, density) { state.sheet?.let { density.buddyRoomFor(it, BUDDY_SIZE) } ?: 0 }

    // Here also while it is at home: a question asked from its menu stays up when it has gone.
    val view = state.view
    val here = buddyHere(store)
    val verbs = view?.let { buddyVerbs(keeper, it, store::buddyDoes) }
    BuddyRoom(walk, tall, list, onScroll) { feet ->
        if (view == null || verbs == null) return@BuddyRoom
        DisposableEffect(walk) { onDispose { walk.held = false } }
        BuddyAbroad(store, keeper, state, { buddyMenu(view, verbs, here, minutesLeftToday()) }, feet)
    }
}

/** Tells [walk] where the buddy's place is: the picture drawn here stands on its last row but one. */
@Composable
fun Modifier.buddyPlace(walk: BuddyWalk): Modifier {
    val density = LocalDensity.current
    DisposableEffect(walk) { onDispose { walk.home.value = null } }
    return onGloballyPositioned { c ->
        val (x, y) = c.positionInRoot()
        walk.home.value = with(density) { BuddySpot((x + c.size.width / 2f).toDp().value, (y + c.size.height * 31 / 32f).toDp().value) }
    }
}

/** Tells [walk] where the cursor is, all over the window, and leaves every event as it was. */
fun Modifier.buddyWatches(walk: BuddyWalk): Modifier = pointerInput(walk) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull()?.let {
            walk.cursor = BuddySpot(it.position.x.toDp().value, it.position.y.toDp().value)
        }
    }
}

/** Lets the buddy out, and draws it on the way between its place and its room. For the box that is the whole window, over the frame. */
@Composable
fun BuddyOutside(store: AppStore, keeper: BuddyKeeper = store.buddy) {
    val walk = store.buddyWalk
    LaunchedEffect(walk, keeper) { store.walkBuddy(keeper) }
    val state by keeper.state.collectAsState()
    val out = walk.out.collectAsState()
    val ledge = walk.ledge.collectAsState()
    val seen by remember(walk) { derivedStateOf { out.value?.let { it.on != BuddyGround.LEDGE && it.place(ledge.value) != null } == true } }
    if (seen) BuddyAbroad(store, keeper, state, items = null) {
        out.value?.place(ledge.value)?.let { IntOffset(it.x.dp.roundToPx(), it.y.dp.roundToPx()) }
    }
}

/**
 * The buddy out of its place, drawn with its feet at [feet] of the box this is in, and its answer to a press: a pet
 * sends it home.
 *
 * @param items its menu, where it stays long enough for one
 * @param feet read where it is placed: its steps, several a second, compose nothing
 */
@Composable
private fun BuddyAbroad(store: AppStore, keeper: BuddyKeeper, state: BuddyState, items: (() -> List<ContextMenuItem>)?, feet: Density.() -> IntOffset?) {
    val walk = store.buddyWalk
    // An egg that opens is alone on stage, at home.
    val sheet = state.sheet?.takeIf { state.opening == null } ?: return
    val view = state.view ?: return
    val out = walk.out.collectAsState()
    val clip by remember(walk) { derivedStateOf { out.value?.clip ?: BuddyClips.NOW } }
    val mirrored by remember(walk) { derivedStateOf { out.value?.mirrored == true } }
    val pet = { walk.call(); store.buddyDoes { keeper.pet() } }
    BuddyStanding(
        state, sheet, clip, store.buddyMoves, keeper::acted, feet,
        hand = Modifier
            .semantics {
                contentDescription = BuddyWords.picture(view)
                role = Role.Button
                onClick("Pet ${view.buddy?.name.orEmpty()}") { pet(); true }
            }
            // As the button goes down: by the time it comes up, a buddy on its way is somewhere else. And not
            // `clickable`: petting it must not take the keyboard out of the message being written.
            .pointerInput(walk, keeper) { detectTapGestures(onPress = { pet() }) }
            .testTag(BUDDY_OUT_TAG),
        mirrored = mirrored,
        around = { body -> if (items == null) body() else RowMenu(items, onOpenChange = { walk.held = it }) { body() } },
    )
}
