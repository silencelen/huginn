package com.silencelen.huginn.buddy

import androidx.compose.runtime.snapshotFlow
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.BuddyTownSearch
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.BuddyWay
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.GardenPlayed
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.buddy.BUDDY_PEEK_SIZE
import com.silencelen.huginn.ui.buddy.BuddyQuestions
import com.silencelen.huginn.ui.buddy.BuddyVoice
import com.silencelen.huginn.ui.buddy.GardenSounds
import com.silencelen.huginn.ui.buddy.GardenVisit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The server's buddy on this phone: when it is followed, when it moves, and when it may come up over the
 * message box. What it looks like is `:ui`'s, and all of its rules are the server's.
 *
 * It is followed only while it can be seen here ([see]), and every one of those reads is a visit to it. It is the
 * app's and not a screen's, so that it knows what it has come out for when a conversation is left and opened again.
 *
 * @param shown whether it is on this phone at all
 * @param looksOut whether it may come up in a conversation
 * @param connected the app's word on the server: once that can be reached again, the buddy is looked at at once
 * @param now a clock that only goes forward
 * @param met whether the server had a buddy when it was last asked, and [onMet] keeps that for the next start
 * @param tunes what this phone plays the tunes in its garden with
 * @param calls whether it may call its person, with a notification
 * @param purrs what it is heard with when it is petted, and [sounds] whether it may be
 */
class PhoneBuddy(
    client: HuginnClient,
    shown: Flow<Boolean>,
    looksOut: Flow<Boolean>,
    connected: Flow<Boolean?>,
    private val scope: CoroutineScope,
    val now: () -> Long,
    met: Flow<Boolean> = flowOf(false),
    onMet: suspend (Boolean) -> Unit = {},
    tunes: TunePlayer? = null,
    calls: Flow<Boolean> = flowOf(true),
    purrs: TunePlayer? = null,
    sounds: Flow<Boolean> = flowOf(true),
    air: EndlessPlayer? = null,
) {
    val keeper = BuddyKeeper(client, "android", looksOut = true, now = now)
    val walk = BuddyWalk(now, way = BuddyWay.RISE, pixel = BUDDY_PEEK_SIZE.value / PICTURE)

    /** Its garden, and where in it somebody is. */
    val garden = GardenKeeper(client, keeper.state, now = now)
    val visit = GardenVisit(now, tunes)

    /** Null until the settings have been read: nothing is shown on a guess, and taken away again. */
    val shown: StateFlow<Boolean?> = shown.stateIn(scope, SharingStarted.Eagerly, null)
    val looksOut: StateFlow<Boolean> = looksOut.stateIn(scope, SharingStarted.Eagerly, false)
    val calls: StateFlow<Boolean> = calls.stateIn(scope, SharingStarted.Eagerly, true)
    val sounds: StateFlow<Boolean> = sounds.stateIn(scope, SharingStarted.Eagerly, true)

    /** What it does when it is petted. It is not heard over a tune in its garden. */
    val voice: BuddyVoice? = purrs?.let { BuddyVoice(it) { this.sounds.value && visit.tunes?.on == null } }

    /** What is to be heard in its garden, for as long as that is on the screen. */
    val heard: GardenSounds? = if (air != null && purrs != null) GardenSounds(air, purrs) else null

    private data class Sight(val on: Boolean = false, val still: Boolean = false, val page: Boolean = false, val garden: Boolean = false) {
        /** Hidden on this phone, it is still on its own page: that is open because somebody asked for it, on its widget. */
        fun sees(shown: Boolean?) = on && (shown == true || page)
    }
    private val sight = MutableStateFlow(Sight())

    /** Whether its pictures move: while it can be seen, on a phone that is not to keep still. */
    val moves: StateFlow<Boolean> =
        combine(sight, this.shown) { s, shown -> s.sees(shown) && !s.still }.stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * Whether the garden has its tab: where there is a buddy, and it is on this phone. Until the server has answered it
     * is as it was the last time, also when the app has only just been started: a tab that comes later moves the others.
     */
    val gardenTab: StateFlow<Boolean> =
        combine(keeper.state.map { it.available }.distinctUntilChanged(), this.shown, met) { there, shown, met -> shown == true && (there ?: met) }
            .stateIn(scope, SharingStarted.Eagerly, false)

    /** Where it is hidden, or the server has none, there is no garden. Not known yet is not that. */
    val noGarden: StateFlow<Boolean> =
        combine(keeper.state, this.shown) { state, shown -> state.available == false || shown == false }.stateIn(scope, SharingStarted.Eagerly, false)

    private val _wrong = MutableStateFlow<String?>(null)

    /** Why the last thing asked of it did not happen: for a while, or until somebody has read it ([heard]). */
    val wrong: StateFlow<String?> = _wrong.asStateFlow()

    /**
     * Whether Settings has a buddy to show or hide. Hidden, it is not followed, so hidden
     * counts as yes: the switch that hides it is also the way back. And until the server has
     * answered the last word stands.
     */
    val offered: StateFlow<Boolean> =
        combine(keeper.state, this.shown) { state, shown -> if (shown == false) true else state.available }
            .runningFold(false) { last, now -> now ?: last }
            .stateIn(scope, SharingStarted.Eagerly, false)

    init {
        scope.launch { keeper.followWhile(combine(sight, this@PhoneBuddy.shown) { s, shown -> s.sees(shown) }.distinctUntilChanged()) }
        scope.launch { garden.followWhile(sight.map { it.on && it.garden }.distinctUntilChanged()) }
        voice?.let { voice -> scope.launch { sight.map { it.on }.distinctUntilChanged().collectLatest { if (it) voice.follow(keeper.state) } } }
        // Never over one of its tunes.
        heard?.let { heard ->
            scope.launch { heard.follow(combine(sight, this@PhoneBuddy.sounds, snapshotFlow { visit.tunes?.on == null }) { s, may, quiet -> s.on && s.garden && may && quiet }) }
        }
        scope.launch { connected.collect { if (it == true) { keeper.onReconnect(); garden.look() } } }
        scope.launch { keeper.state.mapNotNull { it.available }.distinctUntilChanged().collect { onMet(it) } }
        scope.launch {
            combine(moves, this@PhoneBuddy.shown, this@PhoneBuddy.looksOut) { moves, shown, may -> moves && shown == true && may }
                .distinctUntilChanged().collectLatest { if (it) walk.follow(keeper.state) }
        }
    }

    /**
     * Whether a place it is in is on the screen, with somebody in front of it. [still]: animations are turned off here.
     * [page]: its meadow is open. [garden]: its garden is.
     */
    fun see(on: Boolean, still: Boolean = false, page: Boolean = false, garden: Boolean = false) {
        sight.value = Sight(on, still, page, garden)
        if (!on || !garden) visit.quiet()
        // What its silo asked is not answered on another page, and is not asked again when they come back.
        if (on && !garden) gardenQuestions.drop()
    }

    /** Does [verb]. On the app's scope: what was asked for goes through even if the buddy goes from the screen. */
    fun does(verb: suspend () -> String?) {
        heard()
        scope.launch {
            val wrong = verb() ?: return@launch
            heard()
            _wrong.value = wrong
            // By then it has been read, and there is room again for how the buddy is.
            fading = scope.launch { delay(WRONG_MS); _wrong.value = null }
        }
    }

    /** Somebody has played this with it. Whether the server has heard of that is nothing they have to know. */
    fun played(how: GardenPlayed) { scope.launch { keeper.played(how) } }

    private var fading: Job? = null

    fun heard() {
        fading?.cancel()
        _wrong.value = null
    }

    /** What its person is being asked just now, on its page or in its garden. The app's, so that a phone that is turned meanwhile goes on asking. */
    val questions = BuddyQuestions()
    val gardenQuestions = BuddyQuestions()

    /** The search for the town of its garden, in the settings. The app's as well: a phone that is turned has it still. */
    val town = BuddyTownSearch(keeper, scope)

    /** Nobody is there to answer any more. */
    fun unasked() {
        questions.drop()
        gardenQuestions.drop()
        town.close()
    }

    /** The same server by another address: a phone that leaves the house does that. */
    fun rerouted() {
        keeper.rerouted()
        garden.rerouted()
    }

    /** The app is about to talk to another server, which is one with another token: nothing asked of this one is asked of that, nor told to it. */
    fun leaves() {
        keeper.leave()
        garden.leave()
    }

    /** The app talks to another server from here on. What went wrong with the last one is no word on this one. */
    fun moved() {
        heard()
        unasked()
        scope.launch { keeper.forget() }
    }

    private companion object {
        /** Pixels across one of its pictures. */
        const val PICTURE = 32

        /** What went wrong is said for this long. */
        const val WRONG_MS = 12_000L
    }
}
