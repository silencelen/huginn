package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.desk.deskQuestion
import com.silencelen.huginn.desktop.ui.common.IsOpen
import com.silencelen.huginn.desktop.ui.common.Tip
import com.silencelen.huginn.desktop.ui.settings.HowItLives
import com.silencelen.huginn.ui.BuddyNotNow
import com.silencelen.huginn.ui.BuddyRuleWords
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.buddy.BirthCertificates
import com.silencelen.huginn.ui.buddy.BirthPapers
import com.silencelen.huginn.ui.buddy.Bubble
import com.silencelen.huginn.ui.buddy.BuddyNotice
import com.silencelen.huginn.ui.buddy.BuddyRise
import com.silencelen.huginn.ui.buddy.BuddyRisen
import com.silencelen.huginn.ui.buddy.BuddyRulesOver
import com.silencelen.huginn.ui.buddy.BuddySection
import com.silencelen.huginn.ui.buddy.BuddyVerbs
import com.silencelen.huginn.ui.buddy.LocalBuddyRules
import com.silencelen.huginn.ui.buddy.birthBubble
import com.silencelen.huginn.ui.buddy.birthPress
import com.silencelen.huginn.ui.buddy.buddyBubbles
import com.silencelen.huginn.ui.buddy.buddyVerbs
import com.silencelen.huginn.ui.buddy.callsUp
import com.silencelen.huginn.ui.buddy.isFree
import com.silencelen.huginn.ui.buddy.itsThings
import com.silencelen.huginn.ui.buddy.risesOver
import com.silencelen.huginn.ui.buddy.stepsBack
import com.silencelen.huginn.ui.system.CalledFor
import com.silencelen.huginn.ui.system.LocalRowLights
import com.silencelen.huginn.ui.system.RowLights
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import java.awt.KeyboardFocusManager
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * A [list] of this window with the buddy's home under it: its section, and what can be done with it, in bubbles that rise from it
 * over the list ([BuddyRise]).
 *
 * Only the list on a server without a buddy, with the buddy hidden on this computer, or before its first picture is here.
 */
@Composable
fun BuddyHome(store: AppStore, modifier: Modifier = Modifier, keeper: BuddyKeeper = store.buddy, list: (@Composable BoxScope.() -> Unit)? = null) {
    val shown by store.settings.buddyShown.collectAsState()
    val state by keeper.state.collectAsState()
    val still by store.still.collectAsState()
    val garden by store.gardenOffered.collectAsState()
    val rise = store.buddyRise
    val view = state.view?.takeIf { shown && state.atHome != null }
    val there = view?.buddy != null && state.opening == null
    // Hidden, or its egg opens, or there is another one: there is nobody for them to be round.
    LaunchedEffect(there, view?.family, view?.buddy?.generation) { rise.leaves() }
    // Another list is one they have not been called for, and nobody answers there what was asked over this one.
    val at by store.view.collectAsState()
    LaunchedEffect(at) { rise.leaves() }
    DisposableEffect(rise) { onDispose { rise.leaves() } }
    val verbs = view?.let { store.verbsOf(keeper, it, rise, garden, still) }
    Box(modifier.risesOver(rise)) {
        Column(Modifier.fillMaxWidth()) {
            if (list != null) CompositionLocalProvider(LocalRowLights provides rowLights(store)) { Box(Modifier.weight(1f).fillMaxWidth().stepsBack(rise, still), content = list) }
            if (view != null && verbs != null) AtHome(store, keeper, state, view, verbs, garden, still, Modifier.callsUp(rise) { there })
        }
        if (view != null && verbs != null) ItsBubbles(store, view, verbs, rise, garden, still)
    }
}

/** The light on the row of whoever it tells of in this window. For news nobody has to go there. */
@Composable
private fun rowLights(store: AppStore): RowLights {
    val inside = store.deskBuddy.tellsInside.collectAsState()
    val sessions = store.sessions.collectAsState()
    val still = store.still.collectAsState()
    return remember(store) {
        RowLights(
            derivedStateOf {
                inside.value?.takeIf { it.call.asks }?.let { (call, _, _, asked) -> CalledFor(call.session, sessions.value.firstOrNull { it.name == call.session }?.project?.id, call.chat, asked) }
            },
            still, store.rowsLit,
        )
    }
}

/** What can be done with it from this window outside its garden. A game is played there: with the last press on [rise] that is gone to. */
@Composable
internal fun AppStore.verbsOf(keeper: BuddyKeeper, view: BuddyView, rise: BuddyRise, garden: Boolean, still: Boolean): BuddyVerbs =
    buddyVerbs(keeper, view, { buddyDoes(rise, it) }, play = { kind: GardenGame.Kind -> gardenVisit.play(kind, view.family); toGarden(rise) }.takeIf { garden && !still }, dialogs = false)

private fun AppStore.toGarden(rise: BuddyRise) { gardenVisit.clicks.follows(rise.clicks); openView(View.GARDEN) }

/** All of that in the bubbles of [rise], over everything this is in, and what has to be answered first. */
@Composable
internal fun BoxScope.ItsBubbles(store: AppStore, view: BuddyView, verbs: BuddyVerbs, rise: BuddyRise, garden: Boolean, still: Boolean, under: @Composable (whyNot: String?) -> Unit = {}) {
    val visit = store.gardenVisit
    val pictures by store.garden.bubbles.collectAsState()
    val birth = birthPress()
    val rules = LocalBuddyRules.current
    if (rise.up) IsOpen(store.open)
    if (rise.up) LaunchedEffect(Unit) { store.garden.fetchBubbles() }
    // It has houses for what it has made, and which there are is known once somebody has asked.
    val houses by store.garden.houses.collectAsState()
    val newest = view.treat?.work?.building
    if (rise.up && garden) LaunchedEffect(view.family, newest) { store.garden.fetchHouses(view.family, newest) }
    fun to(what: () -> Unit) { rise.close(); what(); store.toGarden(rise) }
    BuddyRisen(
        rise,
        buddyBubbles(
            view, verbs, minutesLeftToday(), go = { rise.part = it }, done = rise::close,
            things = (if (garden) itsThings(houses?.takeIf { it.family == view.family }?.all) { house -> to { if (house == null) visit.read(view.family) else visit.goInto(house, view.family) } } else emptyList()) +
                listOfNotNull(birth?.let { birthBubble { rise.close(); it() } }),
            // Where nothing lays the sheet over the window, the settings have the same one.
            more = listOf(Bubble("settings", BuddyRuleWords.TITLE, "gear", BuddyRuleWords.OPENS) { rise.close(); rules?.show() ?: store.openBuddySettings() }),
            noPlay = if (!garden) BuddyNotNow.NO_GARDEN else if (still) BuddyNotNow.STILL else null,
            garden = if (garden) Bubble("garden", "Its garden", "home", "Go to its garden") { to { visit.goToSight(view.family) } } else null,
        ),
        verbs.question, pictures, still, Modifier.matchParentSize(), under = under,
    )
}

/** Its section. Out for a walk ([BuddyOutside]) it leaves its place empty and its words here, and a press on the place calls it back. */
@Composable
private fun AtHome(store: AppStore, keeper: BuddyKeeper, state: BuddyState, view: BuddyView, verbs: BuddyVerbs, garden: Boolean, still: Boolean, modifier: Modifier) {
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
    val attended by store.presence.present.collectAsState()
    val talks by store.settings.buddyTalks.collectAsState()
    val question = deskQuestion(store, state, nowMs)
    if (question != null) IsOpen(store.open)
    val input = LocalInputModeManager.current
    val inside by store.deskBuddy.tellsInside.collectAsState()
    val stirs = store.buddyStirs
    val at = stirs.at.collectAsState()
    val stirring by remember(stirs) { derivedStateOf { at.value != null } }
    // It does not run over its egg, nor away from what can be done with it.
    val free = !view.canHatch
    val round = store.buddyRise.up || verbs.question != null
    DisposableEffect(stirs, round) { stirs.held = round; onDispose { stirs.held = false } }
    Column(modifier.fillMaxWidth().buddyFloor(stirs, free)) {
        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
        BuddySection(
            state = state,
            nowMs = nowMs,
            playing = store.buddyMoves,
            onPet = {
                // What it tells comes up with a press on it, as on the desktop. What can be done with it is there with the other button.
                if (!store.deskBuddy.opensInside()) {
                    if (out) { store.buddyRound.leaves(); walk.call() } else store.buddyDoes { keeper.pet() }
                    store.buddyRise.open(byKey = input.inputMode == InputMode.Keyboard)
                }
            },
            onHatch = verbs.hatch,
            onNotNow = store::hidesBuddy,
            onIdea = verbs.idea,
            question = question,
            onGarden = { store.gardenVisit.goToSight(view.family); store.openView(View.GARDEN) }.takeIf { garden },
            onActed = keeper::acted,
            out = out,
            talks = talks,
            place = Modifier.buddyPlace(walk),
            still = still,
            attended = attended,
            onCame = { store.scope.launch { keeper.came() } },
            onBrought = keeper::brought,
            onRead = keeper::read,
            notice = inside?.let { told ->
                val call = told.call
                BuddyNotice(call.title, if (call.asks) told.others else call.words.ifBlank { null }, { store.deskBuddy.opensInside() }, store.deskBuddy::readsInside)
            },
            stance = { at.value }.takeIf { stirring },
            tip = { text, content -> Tip(text) { content() } },
            rise = store.buddyRise,
        )
    }
}

/**
 * The birth certificates of its family, over the whole window, and by itself that of one that has hatched here: under the list, or in
 * its garden, and with nothing open. Whoever has another window before them meets it when they turn to this one, and whoever is writing
 * goes on with that.
 */
@Composable
fun BuddyBirths(store: AppStore, papers: BirthPapers = store.births) {
    val state by papers.keeper.state.collectAsState()
    val seen by store.garden.state.collectAsState()
    val still by store.still.collectAsState()
    val visible by store.presence.visible.collectAsState()
    val inFront by store.presence.inFront.collectAsState()
    val onScreen by store.buddyOnScreen.collectAsState()
    val inGarden by store.gardenOnScreen.collectAsState()
    // Whoever goes somewhere else, as from a notification, wants to see that.
    LaunchedEffect(papers) { store.leaves.collect { papers.close() } }
    val comes = inFront && onScreen && !store.open.any && (!inGarden || store.gardenVisit.isFree(seen, state.born, still))
    BirthCertificates(papers, comes, store.buddyMoves, still, seen = visible, writing = ::isWriting)
}

/** The sheet of how it lives with somebody at this computer, over the whole window. */
@Composable
fun BuddyRulesOnTop(store: AppStore) {
    val shown by store.settings.buddyShown.collectAsState()
    // Whoever goes somewhere else, as from a notification, wants to see that.
    LaunchedEffect(store) { store.leaves.collect { store.buddyRules.close() } }
    BuddyRulesOver(store.buddyRules, shown) { HowItLives(store, mark = null, away = store.buddyRules::close) }
}

/** Whether a text field has the keyboard: only then the window takes what a system writes with, such as accents and other scripts. */
private fun isWriting(): Boolean = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner?.inputMethodRequests != null

/** Does [verb], and says what went wrong with it. On the app's scope: what was asked for goes through even if the buddy goes from the screen. */
internal fun AppStore.buddyDoes(verb: suspend () -> String?) { scope.launch { verb()?.let(::noteAction) } }

/** The same for one of the bubbles of [rise]. For as long as they are up that is said there, where every other no to them is. */
private fun AppStore.buddyDoes(rise: BuddyRise, verb: suspend () -> String?) {
    rise.failed(null)
    scope.launch { verb()?.let { if (!rise.failed(it)) noteAction(it) } }
}

/** Its person does not want to see it at this computer. */
internal fun AppStore.hidesBuddy() { scope.launch { settings.setBuddyShown(false) } }

/** Minutes until midnight here, at least one. */
internal fun minutesLeftToday(now: LocalDateTime = LocalDateTime.now()): Int =
    ChronoUnit.MINUTES.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toInt().coerceAtLeast(1)
