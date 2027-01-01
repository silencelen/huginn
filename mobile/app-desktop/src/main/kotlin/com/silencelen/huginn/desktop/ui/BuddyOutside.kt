package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyGround
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyStirs
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.buddy.BUDDY_SIZE
import com.silencelen.huginn.ui.buddy.BuddyRoom
import com.silencelen.huginn.ui.buddy.BuddyStanding
import com.silencelen.huginn.ui.buddy.HowItIs
import com.silencelen.huginn.ui.buddy.buddyRoomFor
import com.silencelen.huginn.ui.buddy.callsUp
import com.silencelen.huginn.ui.buddy.risesFrom
import com.silencelen.huginn.ui.buddy.risesOver
import com.silencelen.huginn.ui.buddy.stepsBack
import kotlinx.coroutines.flow.combine

/*
 * The buddy out of its place: when it goes and where is BuddyWalk's (`:core`), and here is
 * what that looks like in this window. Three pieces: its place tells where it is ([BuddyHome]),
 * [BuddyRoom] is under a conversation, right above what it walks on, and has it while it is
 * there, and [BuddyOutside] draws it on the way between the two, over the whole frame.
 */

const val BUDDY_OUT_TAG = "buddy.out"

/**
 * A conversation, and under it the room the buddy has while it is out ([BuddyRoom]). In place of the box that holds the
 * conversation alone. What can be done with it comes up round it there, over the conversation, which steps back meanwhile.
 *
 * ⚠ WHERE THAT BOX HAS A WEIGHT THIS HAS IT, WITH THE ROOM IN IT, so everything over the message box is measured before
 * it: a question's card is as tall as it is without a buddy.
 */
@Composable
fun ConversationOverBuddy(store: AppStore?, list: LazyListState?, modifier: Modifier = Modifier, onScroll: () -> Unit = {}, keeper: BuddyKeeper? = store?.buddy, conversation: @Composable BoxScope.() -> Unit) {
    if (store == null || keeper == null) return Box(modifier, content = conversation)
    val still by store.still.collectAsState()
    Box(modifier.risesOver(store.buddyRound)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().stepsBack(store.buddyRound, still), content = conversation)
            BuddyRoom(store, list, onScroll, keeper)
        }
        RoundIt(store, keeper, still)
    }
}

/** What can be done with it while it stands there. It goes nowhere for as long as they are up. */
@Composable
private fun BoxScope.RoundIt(store: AppStore, keeper: BuddyKeeper, still: Boolean) {
    val rise = store.buddyRound
    val walk = store.buddyWalk
    val out = walk.out.collectAsState()
    val there by remember(walk) { derivedStateOf { out.value?.on == BuddyGround.LEDGE } }
    val state by keeper.state.collectAsState()
    val view = state.view?.takeIf { there && it.buddy != null && state.opening == null }
    // It has left, or somebody has turned to something else: there is nobody for them to be round.
    val before by remember(store) { combine(store.view, store.chatId, store.sessionName, ::Triple) }.collectAsState(null)
    LaunchedEffect(view == null, view?.family, view?.buddy?.generation) { if (view == null || !rise.wanted) rise.leaves() }
    LaunchedEffect(before) { if (before != null) rise.leaves() }
    // Whoever has called for them on its way out, and it has turned back before it stood there, has not called for the next time.
    val home by remember(walk) { derivedStateOf { out.value == null } }
    LaunchedEffect(home) { if (home) rise.wanted = false }
    DisposableEffect(rise) { onDispose { rise.leaves() } }
    if (view == null) return
    LaunchedEffect(Unit) { if (rise.wanted) rise.open() }
    val garden by store.gardenOffered.collectAsState()
    val verbs = store.verbsOf(keeper, view, rise, garden, still)
    val held = rise.up || verbs.question != null
    DisposableEffect(walk, held) { walk.held = held; onDispose { walk.held = false } }
    ItsBubbles(store, view, verbs, rise, garden, still) { whyNot -> HowItIs(state, whyNot ?: rise.told) }
}

/**
 * The room the buddy has while it is out ([BuddyRoom] in `:ui`), with the buddy in it.
 * Not for the Screen tab, which would resize the session's own terminal.
 */
@Composable
fun BuddyRoom(store: AppStore, list: LazyListState?, onScroll: () -> Unit = {}, keeper: BuddyKeeper = store.buddy) {
    val walk = store.buddyWalk
    val density = LocalDensity.current
    val state by keeper.state.collectAsState()
    val tall = remember(state.sheet, density) { state.sheet?.let { density.buddyRoomFor(it, BUDDY_SIZE) } ?: 0 }

    BuddyRoom(walk, tall, list, onScroll) { feet -> BuddyAbroad(store, keeper, state, there = true, feet) }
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

/** Tells [stirs] where the floor of the buddy's place ends, if that is [free]: in front of what is at the end of this. */
@Composable
fun Modifier.buddyFloor(stirs: BuddyStirs, free: Boolean): Modifier {
    val density = LocalDensity.current
    var end by remember(stirs) { mutableStateOf<Float?>(null) }
    val ends = end.takeIf { free }
    SideEffect { stirs.end.value = ends }
    DisposableEffect(stirs) { onDispose { stirs.end.value = null } }
    return onGloballyPositioned { c -> end = with(density) { (c.positionInRoot().x + c.size.width).toDp().value } - AT_END }
}

/** So near to the end of its floor its middle comes, in dp. */
private const val AT_END = 40f

/** Tells [walk] where the cursor is, all over the window, and leaves every event as it was. */
fun Modifier.buddyWatches(walk: BuddyWalk): Modifier = pointerInput(walk) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull()?.let {
            walk.cursor = BuddySpot(it.position.x.toDp().value, it.position.y.toDp().value)
        }
    }
}

/**
 * Lets the buddy out, and draws it on the way between its place and its room, and while it does something at its place to be looked at:
 * it leans out of what it is under. For the box that is the whole window, over the frame.
 */
@Composable
fun BuddyOutside(store: AppStore, keeper: BuddyKeeper = store.buddy) {
    val walk = store.buddyWalk
    LaunchedEffect(walk, keeper) { store.walkBuddy(keeper) }
    val state by keeper.state.collectAsState()
    BuddyStirring(store, keeper, state)
    val out = walk.out.collectAsState()
    val ledge = walk.ledge.collectAsState()
    val seen by remember(walk) { derivedStateOf { out.value?.let { it.on != BuddyGround.LEDGE && it.place(ledge.value) != null } == true } }
    if (seen) BuddyAbroad(store, keeper, state, there = false) {
        out.value?.place(ledge.value)?.let { IntOffset(it.x.dp.roundToPx(), it.y.dp.roundToPx()) }
    }
}

/** At its place, as it tells something in this window ([BuddyStirs]). A press on it is one on that. Whoever cannot see it finds it where its place is. */
@Composable
private fun BuddyStirring(store: AppStore, keeper: BuddyKeeper, state: BuddyState) {
    val stirs = store.buddyStirs
    val still by store.still.collectAsState()
    if (!still) LaunchedEffect(stirs, keeper) { stirs.follow(store.deskBuddy.tellsInside, keeper.state) }
    val at = stirs.at.collectAsState()
    val seen by remember(stirs) { derivedStateOf { at.value != null } }
    val clip by remember(stirs) { derivedStateOf { at.value?.clip ?: BuddyClips.NOW } }
    val sheet = state.sheet?.takeIf { seen && state.opening == null } ?: return
    BuddyStanding(
        state, sheet, clip, store.buddyMoves, keeper::acted,
        feet = { at.value?.at?.let { IntOffset(it.x.dp.roundToPx(), it.y.dp.roundToPx()) } },
        hand = Modifier
            .callsUp(store.buddyRise)
            .pointerInput(stirs) { detectTapGestures(onPress = { store.deskBuddy.opensInside() }) }
            .testTag(BUDDY_OUT_TAG),
        lean = { at.value?.lean ?: 0f },
    )
}

/**
 * The buddy out of its place, drawn with its feet at [feet] of the box this is in, and its answer to a press: a pet
 * sends it home. With the other button of the mouse what can be done with it is there as well, in the bubbles round it.
 *
 * @param there it stands in its room. On its way there they come up as soon as it does, and on its way home there.
 * @param feet read where it is placed: its steps, several a second, compose nothing
 */
@Composable
private fun BuddyAbroad(store: AppStore, keeper: BuddyKeeper, state: BuddyState, there: Boolean, feet: Density.() -> IntOffset?) {
    val walk = store.buddyWalk
    // An egg that opens is alone on stage, at home.
    val sheet = state.sheet?.takeIf { state.opening == null } ?: return
    val view = state.view ?: return
    val out = walk.out.collectAsState()
    val clip by remember(walk) { derivedStateOf { out.value?.clip ?: BuddyClips.NOW } }
    val mirrored by remember(walk) { derivedStateOf { out.value?.mirrored == true } }
    val round = store.buddyRound
    val pet = { round.leaves(); walk.call(); store.buddyDoes { keeper.pet() } }
    val up = { if (there) round.open() else if (walk.leaves) store.buddyRise.open() else round.wanted = true }
    BuddyStanding(
        state, sheet, clip, store.buddyMoves, keeper::acted, feet,
        hand = Modifier
            .semantics {
                contentDescription = BuddyWords.picture(view)
                role = Role.Button
                onClick("Pet ${view.buddy?.name.orEmpty()}") { pet(); true }
            }
            .callsUp(round, up = up).then(if (there) Modifier.risesFrom(round) else Modifier)
            // As the button goes down: by the time it comes up, a buddy on its way is somewhere else. And not
            // `clickable`: petting it must not take the keyboard out of the message being written.
            .pointerInput(walk, keeper) { detectTapGestures(onPress = { pet() }) }
            .testTag(BUDDY_OUT_TAG),
        mirrored = mirrored,
    )
}
