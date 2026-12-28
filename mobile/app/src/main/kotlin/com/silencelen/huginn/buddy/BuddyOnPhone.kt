package com.silencelen.huginn.buddy

import android.app.Activity
import android.content.Context
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.silencelen.huginn.Dest
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.notify.BuddyCall
import com.silencelen.huginn.notify.BuddyCaller
import com.silencelen.huginn.ui.EmptyState
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.buddy.BirthCertificates
import com.silencelen.huginn.ui.buddy.BuddyOnEdge
import com.silencelen.huginn.ui.buddy.BuddyOwn
import com.silencelen.huginn.ui.buddy.BuddyPage
import com.silencelen.huginn.ui.buddy.BuddyRise
import com.silencelen.huginn.ui.buddy.BuddyRulesOver
import com.silencelen.huginn.ui.buddy.BuddyUnderConversation
import com.silencelen.huginn.ui.buddy.FadesAway
import com.silencelen.huginn.ui.buddy.GardenHead
import com.silencelen.huginn.ui.buddy.GardenPage
import com.silencelen.huginn.ui.buddy.birthBubble
import com.silencelen.huginn.ui.buddy.buddyVerbs
import com.silencelen.huginn.ui.buddy.itsThings
import com.silencelen.huginn.ui.settings.HowItLives
import com.silencelen.huginn.ui.systemNavPadding
import com.silencelen.huginn.wall.LandWallpaper
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/*
 * Where this phone shows the buddy: over the bar of tabs, over the message box, in its meadow, and in its garden.
 * The pieces are `:ui`'s (BuddyLooksOut, BuddyPage, GardenPage); here is what an Android phone adds to them.
 */

/** Set on the intent that opens the app: its meadow is what somebody tapped for. */
const val EXTRA_BUDDY = "buddy"

/** The same for its garden, where the server has one. */
const val EXTRA_BUDDY_GARDEN = "buddyGarden"

/** Set on it as well: something it has made, by its id, the house that is in, and its title. */
const val EXTRA_BUDDY_WORK = "buddyWork"

/** How somebody says what it may do on this phone. */
class BuddyMay(val lookOut: (Boolean) -> Unit, val sound: (Boolean) -> Unit, val call: (Boolean) -> Unit, val show: (Boolean) -> Unit)

/** Whether animations are turned off on this phone: then the buddy stands still, and stays where it is. */
internal fun animationsOff(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/**
 * Looking over the lower edge of a list, for the box that list is in.
 *
 * ⚠ OVER BUTTONS, BEHIND NOTHING. Under the lists is the app's own bar, or the edge of the glass where the bar is
 * at the side: there the phone's three buttons are an edge too, and the line for swiping is not one.
 *
 * @param goes there is a conversation beside this list, or can be, and it goes over to that from here
 */
@Composable
fun BuddyOverTabs(buddy: PhoneBuddy, open: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier, goes: Boolean = false) {
    val shown by buddy.shown.collectAsState()
    if (shown != true) return
    val state by buddy.keeper.state.collectAsState()
    BuddyOnEdge(
        state, shown = !open, playing = buddy.moves, onOpen = onOpen, onActed = buddy.keeper::acted,
        modifier = modifier.windowInsetsPadding(WindowInsets.tappableElement.only(WindowInsetsSides.Bottom)),
        still = animationsOff(LocalContext.current), onCame = { buddy.does { buddy.keeper.came(); null } }, onBrought = buddy.keeper::brought, walk = buddy.walk.takeIf { goes },
    )
}

/** Under a conversation, right above its message box ([BuddyUnderConversation]). Never while the keyboard is there, also one that floats. [beside]: from under a list beside it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BuddyOverMessage(buddy: PhoneBuddy, list: LazyListState, drags: MutableInteractionSource, free: Boolean, elsewhere: Boolean, onOpen: () -> Unit, beside: Boolean = false) {
    val shown by buddy.shown.collectAsState()
    if (shown != true) return
    val state by buddy.keeper.state.collectAsState()
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    val docked by remember(keyboard, density) { derivedStateOf { keyboard.getBottom(density) > 0 } }
    val typing = docked || WindowInsets.isImeVisible
    BuddyUnderConversation(
        state, buddy.walk, list, drags, usable = free && !typing, playing = buddy.moves,
        onOpen = onOpen, onActed = buddy.keeper::acted, elsewhere = elsewhere, beside = beside,
    )
}

/** How long its meadow waits for the server's first answer. */
private const val ANSWER_MS = 10_000L

/**
 * Its meadow, in a sheet over whatever is on the screen, while [open]. The questions some of its verbs ask are drawn
 * here also when the sheet has been closed meanwhile.
 *
 * @param may how it is hidden from here
 * @param onWork goes to something it has just made, [onHouse] into one of its houses, [onDiary] to what it has written, [onGarden] to what waits for them there, and [onPlay] to play with it. Null: there is no garden here to go to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuddyInMeadow(
    buddy: PhoneBuddy, open: Boolean, onClose: () -> Unit, may: BuddyMay, say: (String) -> Unit,
    onWork: ((BuddyWork) -> Unit)? = null,
    onHouse: ((String) -> Unit)? = null,
    onDiary: (() -> Unit)? = null,
    onGarden: (() -> Unit)? = null,
    onPlay: ((GardenGame.Kind) -> Unit)? = null,
) {
    val state by buddy.keeper.state.collectAsState()
    val wrong by buddy.wrong.collectAsState()
    // On the page while that is open; closed, the app says it the way it says everything else.
    LaunchedEffect(open, wrong) { if (!open) wrong?.let { say(it); buddy.heard() } }
    // Opened from the home screen, there may be nothing to show yet, and with another server there is nothing to show
    // any more. A sheet that comes up minutes later is in somebody's way.
    val nobody = state.view == null
    LaunchedEffect(open, nobody) {
        if (!open || !nobody) return@LaunchedEffect
        val told = withTimeoutOrNull(ANSWER_MS) { buddy.keeper.state.first { it.view != null || it.available == false } }
        if (told?.view == null) { say(if (told == null) "This server did not answer" else "This server has no buddy"); buddy.questions.drop(); onClose() }
    }
    val view = state.view ?: return
    // What went wrong stood on the page, and is not said again after that.
    val close = { buddy.heard(); onClose() }
    val context = LocalContext.current
    // Where nothing moves nobody plays.
    val play = onPlay?.takeIf { !animationsOff(context) }?.let { go -> { kind: GardenGame.Kind -> close(); go(kind) } }
    // On the page they are asked over its head. Without it there is no head for that.
    val verbs = buddyVerbs(buddy.keeper, view, buddy::does, buddy.questions, play, dialogs = !open)
    if (!open) return
    // What it has called them for is before them now.
    LaunchedEffect(Unit) { BuddyCaller.takeDown(context, listOf(BuddyCall.Kind.EGG, BuddyCall.Kind.IDEA)) }

    val nowMs = clock(view)
    val shown by buddy.shown.collectAsState()
    val hide = { close(); if (shown != false) may.show(false) }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // The page has a handle of its own, over the sky.
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        val rise = remember { BuddyRise(round = true) }
        BackHandler(enabled = rise.goesBack) { rise.back() }
        // A sheet is a window of its own. What can be done with it is in that, and whoever has that before them is not free for anything else.
        val window = LocalWindowInfo.current
        LaunchedEffect(window) { snapshotFlow { window.isWindowFocused && !rise.goesBack }.collect { buddy.meadowInFront = it } }
        val pictures by buddy.garden.bubbles.collectAsState()
        LaunchedEffect(Unit) { buddy.garden.fetchBubbles() }
        // It has houses for what it has made, and which there are is known once somebody has asked.
        val houses by buddy.garden.houses.collectAsState()
        val newest = view.treat?.work?.building
        if (rise.up && onHouse != null) LaunchedEffect(view.family, newest) { buddy.garden.fetchHouses(view.family, newest) }
        BuddyPage(
            state = state, nowMs = nowMs, minutesLeftToday = minutesLeftToday(), playing = buddy.moves, verbs = verbs,
            onPet = { buddy.does { buddy.keeper.pet() } }, onActed = buddy.keeper::acted, onRead = buddy.keeper::read,
            here = onThisPhone(buddy), onNotNow = hide, still = animationsOff(context), wrong = wrong,
            things = (if (onDiary == null || onHouse == null) emptyList() else itsThings(houses?.takeIf { it.family == view.family }?.all) { house -> close(); if (house == null) onDiary() else onHouse(house) }) +
                listOfNotNull(buddy.births.press(state)?.let { birthBubble { rise.close(); it() } }),
            pictures = pictures, rise = rise,
            // The picture is what one looks at. A phone on its side leaves room for the words with that too.
            tallest = (LocalConfiguration.current.screenHeightDp * 0.6f).dp,
            modifier = Modifier.navigationBarsPadding(),
            onWork = onWork?.let { go -> { work -> close(); go(work) } },
            onGarden = onGarden?.let { go -> { close(); go() } },
        )
    }
}

/** Whether nothing is open beside the list on an unfolded phone: the chats and the sessions have theirs there, and nothing else has. */
internal fun isHalfFree(dest: Dest, besideList: Boolean): Boolean = besideList && (dest is Dest.Chats || dest is Dest.Sessions)

/** Whether its garden is what stands in the [free] half of an unfolded phone. Before the first answer, and where there is none, nothing does. */
@Composable
fun isInHalf(buddy: PhoneBuddy, free: Boolean): Boolean {
    // By the time the garden is there it has to be known who has come to it.
    remember(buddy, free) { free.also(buddy::offers) }
    val context = LocalContext.current
    LifecycleStartEffect(buddy) { onStopOrDispose { if ((context as? Activity)?.isChangingConfigurations != true) buddy.closes() } }
    val here by buddy.gardenHere.collectAsState()
    return free && here
}

/**
 * Its garden in the free half of an unfolded phone, while it is [there]: it comes and goes without anything else moving for it.
 *
 * @param stays they are on their way to its own tab from here: it is the same garden, and they have not gone from it
 */
@Composable
fun BuddyInHalf(buddy: PhoneBuddy, may: BuddyMay, there: Boolean, stays: () -> Boolean, modifier: Modifier = Modifier) {
    FadesAway(there, HALF_MS, modifier) {
        Column {
            GardenHead(buddy.visit)
            Box(Modifier.weight(1f)) { BuddyInGarden(buddy, may, half = true, there, stays) }
        }
    }
}

/** As long as a door in it takes. */
private const val HALF_MS = 260

/**
 * Its garden, on a tab of its own ([GardenPage]), or in the free half of an unfolded phone ([BuddyInHalf]). What goes wrong here the app says,
 * as it does for the meadow while that is closed.
 */
@Composable
fun BuddyInGarden(buddy: PhoneBuddy, may: BuddyMay, half: Boolean = false, there: Boolean = true, stays: () -> Boolean = { false }) {
    // Whoever is on its tab has gone to it.
    if (!half) remember(buddy) { false.also { buddy.visit.guest = it; buddy.visit.comesTo() } }
    val guest = half && buddy.visit.guest
    val state by buddy.keeper.state.collectAsState()
    val seen by buddy.garden.state.collectAsState()
    // There is no page before the first answer, and that is of now.
    val before = remember { buddy.garden.state.value.reads }
    val view = state.view
    // Steps to go back that are no screens of their own: whatever they hold, what is round the buddy or before them, then the house.
    // Whoever only has the garden beside their list has taken none of them.
    BackHandler(enabled = there && !guest && buddy.visit.goesBack) { buddy.visit.back() }
    when {
        seen.missing -> EmptyState("No garden yet", "This server has a buddy and no garden. A newer huginn server has one.")
        view == null || seen.land == null -> if (state.away || seen.away) EmptyState(GardenWords.TITLE, "This server did not answer.")
        else -> {
            val hide = { may.show(false) }
            val context = LocalContext.current
            if (!guest) LaunchedEffect(Unit) { BuddyCaller.takeDown(context, BuddyCall.Kind.entries) }
            GardenPage(
                buddy = buddy.keeper.state, keeper = buddy.garden, visit = buddy.visit, playing = buddy.moves, still = animationsOff(context),
                verbs = buddyVerbs(buddy.keeper, view, buddy::does, buddy.gardenQuestions, play = { kind: GardenGame.Kind -> buddy.visit.play(kind) }.takeIf { !animationsOff(context) }, dialogs = false),
                here = onThisPhone(buddy),
                onPet = { buddy.does { buddy.keeper.pet() } }, onActed = buddy.keeper::acted, onRead = buddy.keeper::read, onNotNow = hide,
                now = buddy.now, nowMs = clock(view), minutesLeftToday = minutesLeftToday(), foot = Modifier.systemNavPadding(), onPlayed = buddy::played,
                anew = { (context as? Activity)?.isChangingConfigurations == true || stays() }, sounds = buddy.heard, before = before,
            )
        }
    }
}

/**
 * The birth certificates of its family, over whatever is on the screen, and by itself that of one that has hatched here.
 *
 * On a phone every dialog, menu and sheet is a window of its own, so whatever somebody has open before them has the focus.
 *
 * @param meadow its meadow is open, @param garden its garden is on the screen: where somebody can have seen the egg open
 */
@Composable
fun BuddyBirths(buddy: PhoneBuddy, meadow: Boolean, garden: Boolean) {
    val state by buddy.keeper.state.collectAsState()
    val seen by buddy.garden.state.collectAsState()
    val context = LocalContext.current
    val still = animationsOff(context)
    val here by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val inFront = LocalWindowInfo.current.isWindowFocused
    val comes = here.isAtLeast(Lifecycle.State.RESUMED) && buddy.introduces(state.born, seen.takeIf { garden || buddy.inHalf }, meadow, inFront, still)
    BirthCertificates(buddy.births, comes, buddy.moves, still, seen = here.isAtLeast(Lifecycle.State.STARTED))
}

/** The sheet of how it lives with somebody on this phone, over whatever is on the screen. */
@Composable
fun BuddyRulesOnTop(buddy: PhoneBuddy, may: BuddyMay) {
    val shown by buddy.shown.collectAsState()
    BuddyRulesOver(buddy.rules, shown != false) { HowItLives(buddy, may, highlight = null, away = buddy.rules::close) }
}

/** The time of day, for what is said of it: a bubble and a finished treat are only news for so long. */
@Composable
private fun clock(view: BuddyView): Long {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(view) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(30_000)
        }
    }
    return nowMs
}

/** Its land behind everything else on this phone: the system's own preview of that opens. Null: this phone has no such thing. */
@Composable
private fun landOnThisPhone(): BuddyOwn? {
    val context = LocalContext.current
    // Whoever comes back from there may have chosen it.
    val here by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val preview = remember(context, here) { LandWallpaper.preview(context) } ?: return null
    val up = remember(context, here) { LandWallpaper.isUp(context) }
    return BuddyOwn(if (up) "Its land is on your phone" else "Its land on your phone", "Its land", "map") { runCatching { context.startActivity(preview) } }
}

/** What there is of this phone among all that can be done with it: its land behind everything else, and the sheet of how it lives here. */
@Composable
private fun onThisPhone(buddy: PhoneBuddy): List<BuddyOwn> {
    val garden by buddy.garden.state.collectAsState()
    return listOfNotNull(if (garden.missing) null else landOnThisPhone(), buddy.rules.opens)
}

/** Minutes until midnight here, at least one. */
internal fun minutesLeftToday(now: LocalDateTime = LocalDateTime.now()): Int =
    ChronoUnit.MINUTES.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toInt().coerceAtLeast(1)
