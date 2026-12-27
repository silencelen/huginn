package com.silencelen.huginn.buddy

import android.app.Activity
import android.content.Context
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.notify.BuddyCall
import com.silencelen.huginn.notify.BuddyCaller
import com.silencelen.huginn.ui.EmptyState
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.buddy.BuddyOnEdge
import com.silencelen.huginn.ui.buddy.BuddyPage
import com.silencelen.huginn.ui.buddy.BuddyUnderConversation
import com.silencelen.huginn.ui.buddy.GardenPage
import com.silencelen.huginn.ui.buddy.buddyVerbs
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.systemNavPadding
import com.silencelen.huginn.wall.LandWallpaper
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/*
 * Where this phone shows the buddy: over the bar of tabs, over the message box, in its meadow, and in its garden.
 * The pieces are `:ui`'s (BuddyLooksOut, BuddyPage, GardenPage); here is what an Android phone adds to them.
 */

/** Set on the intent that opens the app: its meadow is what somebody tapped for. */
const val EXTRA_BUDDY = "buddy"

/** Set on it as well: something it has made, by its id, the house that is in, and its title. */
const val EXTRA_BUDDY_WORK = "buddyWork"

/** What it may do on this phone, and how somebody says so in its menu. */
class BuddyMay(val lookOut: (Boolean) -> Unit, val sound: (Boolean) -> Unit, val call: (Boolean) -> Unit, val show: (Boolean) -> Unit)

/** Whether animations are turned off on this phone: then the buddy stands still, and stays where it is. */
internal fun animationsOff(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/**
 * Looking over the lower edge of a list, for the box that list is in.
 *
 * ⚠ OVER BUTTONS, BEHIND NOTHING. Under the lists is the app's own bar, or the edge of the glass where the bar is
 * at the side: there the phone's three buttons are an edge too, and the line for swiping is not one.
 */
@Composable
fun BuddyOverTabs(buddy: PhoneBuddy, open: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val shown by buddy.shown.collectAsState()
    if (shown != true) return
    val state by buddy.keeper.state.collectAsState()
    BuddyOnEdge(
        state, shown = !open, playing = buddy.moves, onOpen = onOpen, onActed = buddy.keeper::acted,
        modifier = modifier.windowInsetsPadding(WindowInsets.tappableElement.only(WindowInsetsSides.Bottom)),
        still = animationsOff(LocalContext.current), onCame = { buddy.does { buddy.keeper.came(); null } }, onBrought = buddy.keeper::brought,
    )
}

/** Under a conversation, right above its message box ([BuddyUnderConversation]). Never while the keyboard is there, also one that floats. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BuddyOverMessage(buddy: PhoneBuddy, list: LazyListState, drags: MutableInteractionSource, free: Boolean, elsewhere: Boolean, onOpen: () -> Unit) {
    val shown by buddy.shown.collectAsState()
    if (shown != true) return
    val state by buddy.keeper.state.collectAsState()
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    val docked by remember(keyboard, density) { derivedStateOf { keyboard.getBottom(density) > 0 } }
    val typing = docked || WindowInsets.isImeVisible
    BuddyUnderConversation(
        state, buddy.walk, list, drags, usable = free && !typing, playing = buddy.moves,
        onOpen = onOpen, onActed = buddy.keeper::acted, elsewhere = elsewhere,
    )
}

/** How long its meadow waits for the server's first answer. */
private const val ANSWER_MS = 10_000L

/**
 * Its meadow, in a sheet over whatever is on the screen, while [open]. The questions some of its verbs ask are drawn
 * here also when the sheet has been closed meanwhile.
 *
 * @param may what its menu says of this phone
 * @param onWork goes to something it has just made, [onDiary] to what it has written, [onGarden] to what waits for them there, and [onPlay] to play with it. Null: there is no garden here to go to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuddyInMeadow(
    buddy: PhoneBuddy, open: Boolean, onClose: () -> Unit, may: BuddyMay, say: (String) -> Unit,
    onWork: ((BuddyWork) -> Unit)? = null,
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
    val verbs = buddyVerbs(buddy.keeper, view, buddy::does, buddy.questions, play)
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
        BuddyPage(
            state = state, nowMs = nowMs, minutesLeftToday = minutesLeftToday(), playing = buddy.moves, verbs = verbs,
            onPet = { buddy.does { buddy.keeper.pet() } }, onActed = buddy.keeper::acted,
            here = listOfNotNull(onDiary?.let { go -> HouseMenuItem(GardenWords.DIARY) { close(); go() } }) + onThisPhone(buddy, may, hide), onNotNow = hide, still = animationsOff(context), wrong = wrong,
            // A phone on its side: half of the glass for the picture leaves the words in sight.
            tallest = (LocalConfiguration.current.screenHeightDp / 2).dp,
            modifier = Modifier.navigationBarsPadding(),
            onWork = onWork?.let { go -> { work -> close(); go(work) } },
            onGarden = onGarden?.let { go -> { close(); go() } },
        )
    }
}

/**
 * Its garden, on a tab of its own ([GardenPage]). What goes wrong here the app says, as it does for the meadow while
 * that is closed.
 */
@Composable
fun BuddyInGarden(buddy: PhoneBuddy, may: BuddyMay) {
    val state by buddy.keeper.state.collectAsState()
    val seen by buddy.garden.state.collectAsState()
    // There is no page before the first answer, and that is of now.
    val before = remember { buddy.garden.state.value.reads }
    val view = state.view
    // Steps to go back that are no screens of their own: whatever they hold, the card at its foot, then the house.
    BackHandler(enabled = buddy.visit.goesBack) { buddy.visit.back() }
    when {
        seen.missing -> EmptyState("No garden yet", "This server has a buddy and no garden. A newer huginn server has one.")
        view == null || seen.land == null -> if (state.away || seen.away) EmptyState(GardenWords.TITLE, "This server did not answer.")
        else -> {
            val hide = { may.show(false) }
            val context = LocalContext.current
            LaunchedEffect(Unit) { BuddyCaller.takeDown(context, BuddyCall.Kind.entries) }
            GardenPage(
                buddy = buddy.keeper.state, keeper = buddy.garden, visit = buddy.visit, playing = buddy.moves, still = animationsOff(context),
                verbs = buddyVerbs(buddy.keeper, view, buddy::does, buddy.gardenQuestions, play = { kind: GardenGame.Kind -> buddy.visit.play(kind) }.takeIf { !animationsOff(context) }), here = onThisPhone(buddy, may, hide),
                onPet = { buddy.does { buddy.keeper.pet() } }, onActed = buddy.keeper::acted, onNotNow = hide,
                now = buddy.now, nowMs = clock(view), minutesLeftToday = minutesLeftToday(), foot = Modifier.systemNavPadding(), onPlayed = buddy::played,
                anew = { (context as? Activity)?.isChangingConfigurations == true }, sounds = buddy.heard, before = before,
            )
        }
    }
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
private fun landOnThisPhone(): HouseMenuItem? {
    val context = LocalContext.current
    // Whoever comes back from there may have chosen it.
    val here by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val preview = remember(context, here) { LandWallpaper.preview(context) } ?: return null
    val up = remember(context, here) { LandWallpaper.isUp(context) }
    return HouseMenuItem(if (up) "Its land is on your phone" else "Its land on your phone") { runCatching { context.startActivity(preview) } }
}

/** What its menu says of this phone. */
@Composable
private fun onThisPhone(buddy: PhoneBuddy, may: BuddyMay, hide: () -> Unit): List<HouseMenuItem> {
    val looksOut by buddy.looksOut.collectAsState()
    val sounds by buddy.sounds.collectAsState()
    val calls by buddy.calls.collectAsState()
    val shown by buddy.shown.collectAsState()
    val garden by buddy.garden.state.collectAsState()
    val land = if (garden.missing) null else landOnThisPhone()
    return listOf(HouseMenuItem("This phone", header = true) {}) + listOfNotNull(land) + if (shown == false) listOf(HouseMenuItem("Show it in the app") { may.show(true) }) else listOf(
        HouseMenuItem(if (looksOut) "Keep it out of conversations" else "Let it look into conversations") { may.lookOut(!looksOut) },
        HouseMenuItem(if (sounds) "No sounds from it" else "Let it purr and hum") { may.sound(!sounds) },
        HouseMenuItem(if (calls) "No notifications from it" else "Let it send notifications") { may.call(!calls) },
        HouseMenuItem("Hide the buddy", onClick = hide),
    )
}

/** Minutes until midnight here, at least one. */
internal fun minutesLeftToday(now: LocalDateTime = LocalDateTime.now()): Int =
    ChronoUnit.MINUTES.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toInt().coerceAtLeast(1)
