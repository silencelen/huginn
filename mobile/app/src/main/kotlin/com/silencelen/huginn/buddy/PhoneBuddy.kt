package com.silencelen.huginn.buddy

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.NewbornNote
import com.silencelen.huginn.ui.BuddyTownSearch
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.BuddyWay
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.GardenPlayed
import com.silencelen.huginn.ui.SoundLevels
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.buddy.BUDDY_PEEK_SIZE
import com.silencelen.huginn.ui.buddy.BirthPapers
import com.silencelen.huginn.ui.buddy.BuddyQuestions
import com.silencelen.huginn.ui.buddy.BuddyRules
import com.silencelen.huginn.ui.buddy.BuddyVoice
import com.silencelen.huginn.ui.buddy.GardenClose
import com.silencelen.huginn.ui.buddy.GardenSounds
import com.silencelen.huginn.ui.buddy.GardenVisit
import com.silencelen.huginn.ui.buddy.isFree
import java.time.LocalTime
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
 * @param calls whether it may call its person, with a notification, and [notified] whether this app notifies at all
 * @param purrs what it is heard with when it is petted, and [sounds] whether it may be
 * @param note where this phone keeps who is to be introduced here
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
    notified: Flow<Boolean> = flowOf(true),
    purrs: TunePlayer? = null,
    sounds: Flow<Boolean> = flowOf(true),
    air: EndlessPlayer? = null,
    close: Flow<Float?> = flowOf(null),
    private val keepClose: suspend (Float?) -> Unit = {},
    note: NewbornNote? = null,
) {
    val keeper = BuddyKeeper(client, "android", looksOut = true, note = note, now = now)
    val walk = BuddyWalk(now, way = BuddyWay.RISE, pixel = BUDDY_PEEK_SIZE.value / PICTURE)

    /** Its garden, and where in it somebody is. */
    val garden = GardenKeeper(client, keeper.state, now = now)
    val visit = GardenVisit(now, tunes, GardenClose(close.stateIn(scope, SharingStarted.Eagerly, null)) { scope.launch { keepClose(it) } })

    /** Whether its garden has the free half of an unfolded phone ([offers]). */
    var inHalf by mutableStateOf(false)
        private set
    private val passing get() = inHalf && visit.guest

    /** The birth certificates of its family, and which of them is open. */
    val births = BirthPapers(keeper, scope)

    /** Nothing has been opened over its meadow, nothing round it and no question. */
    internal var meadowInFront by mutableStateOf(false)

    /**
     * Whether whoever is before the screen can be introduced to the one [born] there: they are where they can have seen the egg open,
     * in its open [meadow] or else in its [garden], and have nothing open over that. Whoever has not come to that for it is only a guest there.
     *
     * @param inFront the same of the app itself as [meadowInFront] is of the meadow
     */
    fun introduces(born: Int?, garden: GardenState?, meadow: Boolean, inFront: Boolean, still: Boolean): Boolean =
        if (meadow) meadowInFront else inFront && garden != null && !passing && visit.isFree(garden, born, still)

    /** Null until the settings have been read: nothing is shown on a guess, and taken away again. */
    val shown: StateFlow<Boolean?> = shown.stateIn(scope, SharingStarted.Eagerly, null)
    val looksOut: StateFlow<Boolean> = looksOut.stateIn(scope, SharingStarted.Eagerly, false)
    val calls: StateFlow<Boolean> = calls.stateIn(scope, SharingStarted.Eagerly, true)
    val notified: StateFlow<Boolean> = notified.stateIn(scope, SharingStarted.Eagerly, true)
    val sounds: StateFlow<Boolean> = sounds.stateIn(scope, SharingStarted.Eagerly, true)

    /** What is to be heard in its garden, for as long as that is on the screen, and of what somebody does to it anywhere. */
    val heard: GardenSounds? = if (air != null && purrs != null) GardenSounds(air, purrs, night = { SoundLevels.isNight(LocalTime.now().hour) }) else null

    /** What it does when it is petted. It is not heard over a tune in its garden. */
    val voice: BuddyVoice? = (heard?.touches ?: purrs)?.let { BuddyVoice(it) { this.sounds.value && visit.tunes?.on == null && (!passing || sight.value.page) } }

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

    /**
     * Whether its garden is all here, and can stand wherever there is room for it: the buddy is on this phone, and the server has said how the garden is.
     * Not while Huginn is about to bring the first egg, or is at it: that happens once, over the edge of a list, and the egg is in its garden after it.
     */
    val gardenHere: StateFlow<Boolean> =
        combine(keeper.state, this.shown, garden.state) { state, shown, seen -> shown == true && state.view != null && state.brings == null && seen.land != null && !seen.missing }
            .stateIn(scope, SharingStarted.Eagerly, false)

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

    /** The server has said that it has none, and there is nothing here to bring back. So there is nothing to say of it either. */
    val nobody: StateFlow<Boolean> =
        combine(keeper.state, this.shown) { state, shown -> shown == true && state.available == false }.stateIn(scope, SharingStarted.Eagerly, false)

    init {
        scope.launch { keeper.followWhile(combine(sight, this@PhoneBuddy.shown) { s, shown -> s.sees(shown) }.distinctUntilChanged()) }
        scope.launch { garden.followWhile(sight.map { it.on && it.garden }.distinctUntilChanged()) }
        voice?.let { voice -> scope.launch { sight.map { it.on }.distinctUntilChanged().collectLatest { if (it) voice.follow(keeper.state) } } }
        // Never over one of its tunes, and in a garden nobody has gone to only once that has been touched.
        heard?.let { heard ->
            val may = combine(this@PhoneBuddy.sounds, snapshotFlow { visit.tunes?.on == null }) { may, quiet -> may && quiet }
            val guest = snapshotFlow { passing }
            scope.launch { heard.follow(combine(sight, may, guest) { s, may, guest -> s.on && s.garden && may && !guest }) }
            scope.launch { heard.along(keeper.state, combine(sight, may, guest) { s, may, guest -> s.on && may && (!guest || s.page) }) { !sight.value.still } }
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

    /** Whether its garden has the free [half] of an unfolded phone. Nobody has gone to it there: they are guests in it until they touch it ([GardenVisit.guest]). */
    fun offers(half: Boolean) {
        if (half == inHalf) return
        inHalf = half
        if (half) { visit.guest = true; visit.comesBy() }
    }

    /**
     * The app has gone from the screen. Whoever comes back to that half is a guest there once more, unless they have left something open in it: the
     * key that goes back still closes that. And what comes up by itself there does so once each time.
     */
    fun closes() {
        if (inHalf && !visit.holds) visit.guest = true
        visit.begins()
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

    /** The search for the town of its garden. The app's as well: a phone that is turned has it still. */
    val town = BuddyTownSearch(keeper, scope)

    /** The sheet of how it lives with somebody, over the app. */
    val rules = BuddyRules(keeper, onClosed = town::close)

    /** Nobody is there to answer any more. */
    fun unasked() {
        questions.drop()
        gardenQuestions.drop()
        births.close()
        rules.close()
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
