package com.silencelen.huginn.ui.buddy

import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenSound
import com.silencelen.huginn.ui.Heard
import com.silencelen.huginn.ui.SmallSound
import com.silencelen.huginn.ui.SoundLevels
import com.silencelen.huginn.ui.SoundOrder
import com.silencelen.huginn.ui.SoundTurn
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.TuneRun.Companion.GIVES_MS
import com.silencelen.huginn.ui.WorldPiece
import com.silencelen.huginn.ui.WorldSound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.time.TimeSource

/** What is to be heard of the buddy's world, for whatever shows something of it. Null: nothing is. */
val LocalGardenSounds = staticCompositionLocalOf<GardenSounds?> { null }

/**
 * What is to be heard of the buddy's world: how it is in the garden where somebody is in it, what is done and what goes on there, and, wherever
 * else in the app the buddy is seen, what somebody does to it. The garden's page says how it is there now ([here]), and each
 * small thing at the moment it is seen ([play]). The app keeps this, and has it [follow] that for as long as the garden is on
 * the screen, and [go along][along] with the buddy for as long as that is: whoever cancels one of these has ended all of that, and nothing of it is left.
 *
 * Who goes first where there is too much of it, and that what goes on all the time steps back meanwhile, is said here and
 * nowhere else ([SoundOrder]). A tune somebody listens to is over all of this: then none of it is followed.
 *
 * @param all what this device plays that with which has no end, and [once] what is over at once
 * @param night whether it is night where somebody is who does not see the garden: that says it of itself
 * @param pieces what is heard at all ([SoundLevels.HEARD]), and at [most] so many versions of it ([SoundLevels.MOST])
 * @param makes what makes a version of a piece: that is done once for each of them
 */
@Stable
class GardenSounds(
    private val all: EndlessPlayer, private val once: TunePlayer, private val night: () -> Boolean = { false },
    private val pieces: Set<WorldPiece> = SoundLevels.HEARD, private val most: Map<WorldPiece, Int> = SoundLevels.MOST, makes: (WorldPiece, Int) -> SmallSound = WorldSound::of,
) {
    private val _around = MutableStateFlow<GardenAround?>(null)

    /** How it is where they are. Null: nobody sees it. */
    val around: StateFlow<GardenAround?> = _around.asStateFlow()

    /** Where they are in a room, how it is outside of that. Null: they are not in one. */
    private val beyond = MutableStateFlow<GardenAround?>(null)

    private val began = TimeSource.Monotonic.markNow()
    private val order = SoundOrder { began.elapsedNow().inWholeMilliseconds }

    /** One of the small ones that is wanted. [turned]: what is on its right is on the left. [calls]: whoever is to hear it does not look there. */
    private class Wish(val heard: Heard, val turned: Boolean = false, val calls: Boolean = false)

    /** What is wanted in the garden, and anywhere. What nobody listens to is gone, and so is what comes too fast. */
    private val small = MutableSharedFlow<Wish>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val anywhere = MutableSharedFlow<Wish>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val shelf = pieces.associateWith { piece -> List(versions(piece)) { n -> lazy { makes(piece, n).also { it.audible } } } }
    private fun versions(piece: WorldPiece): Int = most[piece] ?: piece.versions
    private fun isHeard(it: Heard): Boolean = it.piece in pieces && (it.which ?: 0) < versions(it.piece)

    /** Where they are made. One that is begun is made to its end, and nobody who ends all of this waits for that. */
    private val maker = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /** Something small may be wanted at any moment. What a player does about that can take it long: nobody waits for that either. */
    private val soon = MutableStateFlow(false)
    init { maker.launch { soon.drop(1).collect { once.ready(it) } } }

    /** The version of each that was heard last. */
    private val last = IntArray(WorldPiece.entries.size)
    private var foot = 0

    /** For each of its feet the crunches it has not made lately: all of them have their turn before one comes again. */
    private val crunches = List(2) { ArrayDeque<Int>() }

    /** How it is where they are in the garden now. It may be said as often as the picture is drawn. Null: they do not see it. */
    fun here(now: GardenAround?) { _around.value = now }

    /** They are in a room, and that is how it is [outside]. Null: they are out there themselves. */
    fun within(outside: GardenAround?) { beyond.value = outside }

    /** In the garden they see that just now. */
    fun play(heard: Heard) { if (isHeard(heard)) small.tryEmit(Wish(heard)) }
    fun play(piece: WorldPiece, which: Int? = null) = play(Heard(piece, which))

    /** The same wherever in the app they see that: with what comes from the right on the left where it is [turned]. */
    fun anywhere(heard: Heard, turned: Boolean = false) { if (isHeard(heard)) anywhere.tryEmit(Wish(heard, turned)) }

    /** The buddy calls its person: that is heard also where nobody has looked at the app for long, and no less than in the garden. */
    fun calls() { if (WorldPiece.CALL in pieces) maker.launch { rings(Wish(Heard(WorldPiece.CALL), calls = true)) } }

    /** What [piece] belongs to has broken off: whatever is heard of that goes softly, and it does not begin any more. */
    fun ends(piece: WorldPiece) = order.goes(piece)

    /** A stone hops over the water, for the [n]th time, counted from 0. */
    fun hop(n: Int) = play(WorldPiece.HOP, n.coerceIn(0, WorldPiece.HOP.versions - 1))

    /** It touches the water for the last time. */
    fun sinks() = play(WorldPiece.SINKS)

    /** Huginn has sat down. */
    fun croak() = play(WorldPiece.CROAK)

    /** The buddy sets down a foot in the snow. */
    fun step() {
        foot = 1 - foot
        val left = crunches[foot].apply { if (isEmpty()) addAll((0 until WorldPiece.STEP.versions / 2).shuffled()) }
        play(WorldPiece.STEP, 2 * left.removeFirst() + foot)
    }

    /** What the buddy answers with where somebody pets it goes through here: in the garden, or anywhere else. */
    val touches: TunePlayer = object : TunePlayer {
        override fun play(samples: ShortArray): TuneRun? = play(SmallSound(samples))
        override fun play(sound: SmallSound, loud: Float): TuneRun? = touched(null, sound, loud)
        override fun instead(was: TuneRun?, sound: SmallSound): TuneRun? = touched(was as? Run, sound, 1f)
    }
    private fun touched(was: Run?, sound: SmallSound, loud: Float): TuneRun? {
        val place = order.comes(WorldPiece.PET, SoundTurn.TOUCHED, fills = false, instead = was?.place) ?: return was?.takeIf { it.heard() != null }
        was?.fades(GIVES_MS)
        val run = plays(sound, loud * less(), TOO_LATE_MS) ?: run { order.ends(place); return null }
        maker.launch { delay(sound.audible); order.ends(place) }
        return begins(run, place, sound)
    }

    /** One that is on its way, and is put away once, whoever asks for that. */
    private inner class Run(private val on: TuneRun, val place: SoundOrder.Place) : TuneRun {
        private val over = MutableStateFlow(false)
        override fun heard(): Int? = if (over.value) null else on.heard()
        override fun stop() { if (over.compareAndSet(expect = false, update = true)) { on.stop(); order.ends(place) } }
        override fun fades(ms: Int) { if (over.compareAndSet(expect = false, update = true)) { on.fades(ms); order.ends(place) } }
    }

    /** That one is heard from now on. For what is over in a moment nothing steps back: it would only do that after it. */
    private fun begins(run: TuneRun, place: SoundOrder.Place, sound: SmallSound): Run {
        val mine = Run(run, place)
        if (place.turn != SoundTurn.ITSELF && sound.audible >= LONG_MS) order.fills(place)
        place.gives { mine.fades(GIVES_MS) }
        return mine
    }

    /** Nothing that goes wrong with a sound is worth more than that it is not heard. */
    private fun plays(sound: SmallSound, loud: Float, within: Long): TuneRun? = try { once.play(sound, loud, within) } catch (_: RuntimeException) { null }

    /** Has it heard until cancelled, whenever it [may] be: not while a tune is played, nor where somebody has turned the buddy's sounds off. */
    suspend fun follow(may: Flow<Boolean>): Unit = may.distinctUntilChanged().collectLatest { if (it) hears() }

    /**
     * Has it heard what somebody does to the buddy of [state] wherever they see that, and how it hatches, until cancelled: whenever that [may] be heard.
     *
     * @param moves whether its pictures move. If not, an egg only opens, and is heard to do so at once
     */
    suspend fun along(state: StateFlow<BuddyState>, may: Flow<Boolean>, moves: () -> Boolean = { true }): Unit = may.distinctUntilChanged().collectLatest { if (it) answers(state, moves) }

    private suspend fun answers(state: StateFlow<BuddyState>, moves: () -> Boolean): Unit = coroutineScope {
        fun hatches() = if (moves()) WorldPiece.HATCH else WorldPiece.HATCHED
        // It listens before anything can be wanted.
        launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { anywhere.collect { launch { rings(it) } } }
        // Where there is only an egg, or not even that, whatever comes first is not there a second time: that is made at once. The others can wait a little.
        val making = maker.launch {
            state.first { it.view != null }
            if (state.value.view?.buddy == null) makes(FIRST + hatches())
            launch { delay(SETTLES_MS); makes(ANYWHERE) }
            // That can be so again later: it hatches once, and has to be there by then.
            state.first { it.view?.egg != null }
            makes(listOf(hatches()))
        }
        coroutineContext.job.invokeOnCompletion { making.cancel() }
        // What there is as this begins has been.
        val (act, gift) = state.value.let { it.act?.id to it.gift?.id }
        var (lastAct, lastGift) = act to gift
        state.collect { now ->
            now.act?.takeIf { it.id != lastAct }?.let {
                lastAct = it.id
                when (it.clip) {
                    BuddyClips.HATCHING -> anywhere(Heard(hatches()))
                    BuddyClips.POKED -> anywhere(Heard(WorldPiece.TAP))
                    // There is only a sign, and that does not purr.
                    BuddyClips.PETTED -> if (now.travels) anywhere(Heard(WorldPiece.TAP))
                }
            }
            now.gift?.takeIf { it.id != lastGift }?.let {
                lastGift = it.id
                anywhere(Heard(if (it.clothes) WorldPiece.CLOTH else WorldPiece.TREAT))
            }
        }
    }

    private suspend fun hears(): Unit = coroutineScope {
        launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { small.collect { launch { rings(it) } } }
        launch { stepsBack() }
        soon.value = true
        val making = maker.launch { fills() }
        try {
            combine(around, beyond) { now, outside -> outside != null || now != null && !now.silent }.distinctUntilChanged().collectLatest { some ->
                // Where nothing can be heard just now it is tried again: a phone may not be muted for long, nor a call.
                while (some) {
                    all.play(GardenSound(Random.nextInt(), beyond = { beyond.value }) { around.value }.wide)
                    delay(AGAIN_MS)
                }
            }
        } finally { making.cancel(); soon.value = false }
    }

    /** Makes all of them that have not been made yet, those first that answer somebody's hand. It takes a computer a second or two. */
    private suspend fun fills() = makes(SOON + (WorldPiece.entries - SOON - MADE_OF))
    private suspend fun makes(some: List<WorldPiece>) { for (piece in some) for (one in shelf[piece].orEmpty()) { currentCoroutineContext().ensureActive(); one.value } }

    /** What goes on all the time is less for as long as something is heard before it. It goes at once, and takes its time to come back. */
    private suspend fun stepsBack() {
        var now = 1f
        all.back(now)
        order.fills.collectLatest { filled ->
            val to = if (filled) SoundLevels.BACK else 1f
            while (now != to) {
                now = if (filled) maxOf(to, now - (1 - to) / GOES_STEPS) else minOf(to, now + (1 - SoundLevels.BACK) / COMES_STEPS)
                all.back(now)
                delay(if (filled) GOES_MS else COMES_MS)
            }
        }
    }

    /** So much of how loud it is made something is heard now: by night less, and somewhere else than in the garden less still. */
    private fun less(calls: Boolean = false): Float {
        val here = around.value
        return (if (here?.night ?: night()) SoundLevels.NIGHT else 1f) * if (here == null && !calls) SoundLevels.ELSEWHERE else 1f
    }

    /** One of those that are over at once. What has begun rings out, unless another one needs its place or nobody listens any more: then it goes softly. */
    private suspend fun rings(it: Wish) {
        val heard = it.heard
        delay(heard.after)
        val piece = heard.piece
        val turn = SoundLevels.turn(piece)
        // Two that somebody has counted are two, and of any others one is as the next.
        val place = (if (piece in SoundLevels.TUNES) order.waits(piece) else order.comes(heard.which?.let { piece to it } ?: piece, turn, fills = false)) ?: return
        try {
            // Only now: one that is not heard is not the last one that was.
            val which = heard.which ?: another(piece)
            val asked = began.elapsedNow()
            val sound = shelf.getValue(piece)[which].value.let { one -> if (it.turned) one.turned() else one }
            // It may have had to be made first, and meanwhile it has been turned off, or somebody else has its place.
            currentCoroutineContext().ensureActive()
            if (place.gone) return
            // An answer that comes late is none. Something big is worth a wait.
            val within = if (turn == SoundTurn.BIG) BIG_LATE_MS else TOO_LATE_MS - (began.elapsedNow() - asked).inWholeMilliseconds
            if (within < 0) return
            val mine = begins(plays(sound, heard.loud * less(it.calls), within) ?: return, place, sound)
            try {
                delay(sound.audible)
                order.ends(place)
                // It may have begun a little later than it was told to. What nobody hears any more by then is not worth an output.
                delay(if (turn == SoundTurn.BIG) BIG_LATE_MS else TOO_LATE_MS)
                mine.stop()
            } finally { mine.fades(GIVES_MS) }
        } finally { order.ends(place) }
    }

    /** Any version of [piece] but the last one. */
    private fun another(piece: WorldPiece): Int {
        val all = versions(piece)
        val n = if (all == 1) 0 else (last[piece.ordinal] + 1 + Random.nextInt(all - 1)) % all
        last[piece.ordinal] = n
        return n
    }

    private companion object {
        const val AGAIN_MS = 3_000L

        /** What somebody touches answers within this time, or not at all, and what is there once within this. */
        const val TOO_LATE_MS = 250L
        const val BIG_LATE_MS = 1_000L

        /** What goes on behind them steps back for whatever is heard for so long, or for longer. */
        const val LONG_MS = 600L

        /** What goes on behind them is back within 60 milliseconds, and there again after a second. */
        const val GOES_STEPS = 6
        const val GOES_MS = 10L
        const val COMES_STEPS = 20
        const val COMES_MS = 50L

        /** What answers a hand, and what the buddy's voice keeps itself. */
        val SOON = listOf(
            WorldPiece.TAP, WorldPiece.DOOR_OPEN, WorldPiece.DOOR_SHUT, WorldPiece.LIFT, WorldPiece.FALLS, WorldPiece.THROWN, WorldPiece.BOUNCE, WorldPiece.CAUGHT, WorldPiece.BROUGHT,
            WorldPiece.RUSTLE, WorldPiece.FOUND, WorldPiece.CLICK, WorldPiece.PRINT, WorldPiece.OLD_PURR, WorldPiece.TREAT, WorldPiece.CLOTH,
        )

        /** The first minute with it, and what somebody can do to it wherever they see it. */
        val FIRST = listOf(WorldPiece.FLAP, WorldPiece.EGG_DOWN, WorldPiece.LANDS, WorldPiece.CROAK, WorldPiece.TAP)
        val ANYWHERE = listOf(WorldPiece.TAP, WorldPiece.TREAT, WorldPiece.CLOTH)

        /** Whoever has only just opened this has something else to wait for. */
        const val SETTLES_MS = 4_000L
        val MADE_OF = setOf(WorldPiece.PET, WorldPiece.PURR, WorldPiece.HUM)
    }
}
