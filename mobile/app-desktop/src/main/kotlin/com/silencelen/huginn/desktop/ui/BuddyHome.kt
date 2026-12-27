package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.desk.DeskAble
import com.silencelen.huginn.desktop.desk.DeskWords
import com.silencelen.huginn.desktop.desk.deskQuestion
import com.silencelen.huginn.desktop.ui.common.HuginnMenuItem
import com.silencelen.huginn.desktop.ui.common.MenuButton
import com.silencelen.huginn.desktop.ui.common.MenuSection
import com.silencelen.huginn.desktop.ui.common.RowMenu
import com.silencelen.huginn.desktop.ui.common.Tip
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.buddy.BuddyPart
import com.silencelen.huginn.ui.buddy.BuddySection
import com.silencelen.huginn.ui.buddy.BuddyVerbs
import com.silencelen.huginn.ui.buddy.buddyOffers
import com.silencelen.huginn.ui.buddy.buddyVerbs
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * The buddy's home in this window: its section, and what can be done with it. Out for a walk
 * ([BuddyOutside]), it leaves its place empty and its words here, and a press on the place calls it back.
 *
 * Nothing at all on a server without one, with the buddy hidden on this computer,
 * or before its first picture is here.
 */
@Composable
fun BuddyHome(store: AppStore, modifier: Modifier = Modifier, keeper: BuddyKeeper = store.buddy) {
    val shown by store.settings.buddyShown.collectAsState()
    val state by keeper.state.collectAsState()
    if (!shown || state.atHome == null) return
    val view = state.view ?: return

    // Its clock: a bubble and a finished treat are only news for so long.
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(view) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(30_000)
        }
    }
    val walk = store.buddyWalk
    val desk = store.deskBuddy.outside
    val gone by remember(walk) { combine(walk.out, desk) { here, there -> here != null || there }.distinctUntilChanged() }.collectAsState(walk.out.value != null || desk.value)
    // The egg opens here, wherever the old buddy was.
    val out = gone && state.opening == null
    val garden by store.gardenOffered.collectAsState()
    val still by store.still.collectAsState()
    val attended by store.presence.present.collectAsState()
    val verbs = buddyVerbs(keeper, view, store::buddyDoes, play = { kind: GardenGame.Kind -> store.gardenVisit.play(kind, view.family); store.openView(View.GARDEN) }.takeIf { garden && !still })
    val here = buddyHere(store)
    val items = { buddyMenu(view, verbs, here, minutesLeftToday(), diary = { store.gardenVisit.read(view.family); store.openView(View.GARDEN) }.takeIf { garden }) }

    RowMenu(items) {
        Column(modifier.fillMaxWidth()) {
            HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
            BuddySection(
                state = state,
                nowMs = nowMs,
                playing = store.buddyMoves,
                onPet = { if (out) walk.call() else store.buddyDoes { keeper.pet() } },
                onHatch = verbs.hatch,
                onNotNow = here.hide,
                onIdea = verbs.idea,
                question = deskQuestion(store, state, nowMs),
                onGarden = { store.gardenVisit.goToSight(view.family); store.openView(View.GARDEN) }.takeIf { garden },
                onActed = keeper::acted,
                out = out,
                talks = here.talks,
                place = Modifier.buddyPlace(walk),
                still = still,
                attended = attended,
                onCame = { store.scope.launch { keeper.came() } },
                onBrought = keeper::brought,
                tip = { text, content -> Tip(text) { content() } },
                menu = { MenuButton(items, description = "More for ${view.buddy?.name}") },
            )
        }
    }
}

/** Does [verb], and says what went wrong with it. On the app's scope: what was asked for goes through even if the buddy goes from the screen. */
internal fun AppStore.buddyDoes(verb: suspend () -> String?) { scope.launch { verb()?.let(::noteAction) } }

/**
 * What its menu says of this computer: whether it may leave its place in this window, whether its words are shown there and
 * its sounds are heard, and whether it is here at all.
 *
 * @param desk whether it may go out onto the desktop. Null: it cannot, on this computer.
 */
class BuddyHere(
    val walks: Boolean, val letWalk: (Boolean) -> Unit, val talks: Boolean, val letTalk: (Boolean) -> Unit, val sounds: Boolean, val letSound: (Boolean) -> Unit, val hide: () -> Unit,
    val desk: Boolean? = null, val letOut: (Boolean) -> Unit = {},
) {
    /** What its menu has for that: the words of each row, and what a press on it does. */
    val rows: List<Pair<String, () -> Unit>> get() = listOfNotNull(
        (if (walks) "Keep it at home" else "Let it go for walks") to { letWalk(!walks) },
        desk?.let { (if (it) DeskWords.KEEP else DeskWords.LET) to { letOut(!it) } },
        (if (talks) "Hide its words" else "Show its words") to { letTalk(!talks) },
        (if (sounds) "No sounds from it" else "Let it purr and hum") to { letSound(!sounds) },
        "Hide the buddy" to hide,
    )
}

@Composable
internal fun buddyHere(store: AppStore) = BuddyHere(
    walks = store.settings.buddyWalks.collectAsState().value,
    letWalk = { on -> store.scope.launch { store.settings.setBuddyWalks(on) } },
    talks = store.settings.buddyTalks.collectAsState().value,
    letTalk = { on -> store.scope.launch { store.settings.setBuddyTalks(on) } },
    sounds = store.settings.buddySounds.collectAsState().value,
    letSound = { on -> store.scope.launch { store.settings.setBuddySounds(on) } },
    hide = { store.scope.launch { store.settings.setBuddyShown(false) } },
    desk = (store.settings.buddyDesk.collectAsState().value == true).takeIf { store.deskBuddy.able == DeskAble.YES },
    letOut = { on -> store.scope.launch { store.settings.setBuddyDesk(on) } },
)

/** The buddy's menu: what it is offered now, its [diary] where there is a garden to read that in, and what is this computer's own. An egg has only the way out. */
fun buddyMenu(view: BuddyView, verbs: BuddyVerbs, here: BuddyHere, minutesLeftToday: Int, diary: (() -> Unit)? = null): List<ContextMenuItem> = buildList {
    var part = BuddyPart.ITSELF
    if (view.buddy != null && diary != null) add(HuginnMenuItem(GardenWords.DIARY, onClick = diary))
    for (offer in buddyOffers(view, verbs, minutesLeftToday)) {
        if (offer.part != part) offer.part.title?.let { add(MenuSection(it)) }
        part = offer.part
        add(HuginnMenuItem(offer.words, onClick = offer.press))
    }
    if (view.buddy != null) add(MenuSection("This computer"))
    for ((words, press) in if (view.buddy != null) here.rows else here.rows.takeLast(1)) add(HuginnMenuItem(words, onClick = press))
}

/** Minutes until midnight here, at least one. */
internal fun minutesLeftToday(now: LocalDateTime = LocalDateTime.now()): Int =
    ChronoUnit.MINUTES.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toInt().coerceAtLeast(1)
