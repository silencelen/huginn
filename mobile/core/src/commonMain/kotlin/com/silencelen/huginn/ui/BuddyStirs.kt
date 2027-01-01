package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddyState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The buddy at one moment of what it does to be looked at in huginn's window, playing [clip] with its feet at [at].
 *
 * @param along how far it has come from its place, up to 1 at the end of its floor: so many dp ([gone])
 * @param lean so many pixels is each row of its picture further to that end than the one under it
 */
data class BuddyStance(val at: BuddySpot, val along: Float = 0f, val gone: Float = 0f, val lean: Float = 0f, val clip: String = BuddyClips.NOW)

/**
 * How the buddy tells its person something in huginn's own window ([DeskWalk.inside]): for whoever asks it runs to the end of its floor,
 * as near as it comes to what they read, hops there, leans over to them and goes home again. For news it hops where it is. Its sign, and
 * what it says, are there until that is over, and no part of this.
 *
 * Everything is in dp and in time that passes, so a test can have it do that without a window. Whoever lets it live asks for no movement
 * where its person wants none.
 *
 * @param home where its place is ([BuddyWalk.home]). Null: that is not to be seen just now, and then there is nothing to be seen of this
 * @param pixel how many dp one pixel of its picture is here
 */
class BuddyStirs(private val now: () -> Long, private val home: StateFlow<BuddySpot?>, private val pixel: Float = BuddyWalk.STEP) {
    /** Where its floor ends. Null: it has no room to run there. */
    val end = MutableStateFlow<Float?>(null)

    /** What can be done with it is round it: it is at home for that. */
    var held = false

    private val _at = MutableStateFlow<BuddyStance?>(null)
    /** Null: it is in its place, as always. */
    val at: StateFlow<BuddyStance?> = _at.asStateFlow()

    /** Does that each time it has called its person once more, for as long as this runs. Who asks meanwhile has to wait for the end of it. */
    suspend fun follow(inside: StateFlow<DeskInside?>, state: StateFlow<BuddyState>) {
        // What it has called for before this is no news here.
        var done = inside.value?.rang ?: 0
        try {
            while (true) {
                val it = inside.first { it != null && it.rang > done } ?: continue
                done = it.rang
                val goesOn = { !held && inside.value != null }
                if (it.call.asks && room() >= RUN_FROM) asks(state, goesOn) else hops(state, goesOn, 0f)
                _at.value = null
            }
        } finally {
            _at.value = null
        }
    }

    /** From its place to the end of its floor. */
    private fun room(): Float = end.value?.let { end -> home.value?.let { end - it.x } } ?: 0f

    private suspend fun asks(state: StateFlow<BuddyState>, goesOn: () -> Boolean) {
        var come = 0f
        during(RUN_MS, state, goesOn) { t -> come = t; put(soft(t), up = abs(sin(t * 2 * PI.toFloat())) * BOUNDS, clip = BuddyClips.WALK) }
        repeat(2) { n -> hops(state, goesOn, 1f) { ms -> if (n == 0) LEAN * soft((ms / LEANS_MS).coerceAtMost(1f)) else LEAN } }
        during(STAYS_MS, state, goesOn) { put(1f, lean = LEAN) }
        // Whoever has answered by now has no need of it: it goes home from where it is.
        val over = _at.value?.lean ?: 0f
        if (over > 0) during(LEANS_MS.toLong(), state, { true }) { t -> put(1f, lean = over * (1 - soft(t))) }
        during((BACK_MS * come).toLong(), state, { true }) { t -> put(soft(come) * (1 - soft(t)), clip = BuddyClips.WALK) }
    }

    /** Once, as its own pictures have it hop, so far [along] its floor. */
    private suspend fun hops(state: StateFlow<BuddyState>, goesOn: () -> Boolean, along: Float, lean: (ms: Float) -> Float = { 0f }) =
        during(HOP.sumOf { it.first }, state, goesOn) { t ->
            val ms = t * HOP.sumOf { it.first }
            var left = ms
            put(along, up = (HOP.firstOrNull { (long) -> (left < long).also { left -= long } } ?: HOP.last()).second, lean = lean(ms))
        }

    /** It moves by whole pixels of its picture. */
    private fun put(along: Float, up: Float = 0f, lean: Float = 0f, clip: String = BuddyClips.NOW) {
        val from = home.value
        val gone = whole(room().coerceAtLeast(0f) * along)
        _at.value = if (from == null) null else BuddyStance(BuddySpot(from.x + gone, from.y - whole(up * pixel)), along, gone, lean, clip)
    }

    private fun whole(dp: Float): Float = (dp / pixel).roundToInt() * pixel

    /** Has [frame] draw every part of [ms], from 0 to 1, for as long as [goesOn]. Its answer to a touch comes between. */
    private suspend fun during(ms: Long, state: StateFlow<BuddyState>, goesOn: () -> Boolean, frame: (Float) -> Unit) {
        var gone = 0L
        var last = now()
        while (goesOn()) {
            val at = now()
            if (state.value.act == null) gone += at - last
            last = at
            val t = if (ms <= 0) 1f else (gone / ms.toFloat()).coerceAtMost(1f)
            frame(t)
            if (t >= 1f) return
            delay(BuddyWalk.FRAME_MS)
        }
    }

    companion object {
        /** With less room than this it hops at home instead. */
        const val RUN_FROM = 60f

        /** It runs for so long, in two bounds so many pixels high, and walks home in this time. */
        const val RUN_MS = 560L
        const val BOUNDS = 3f
        const val BACK_MS = 900L

        /** Its head comes over in this time, and it stays there when it has hopped. */
        const val LEANS_MS = 300f
        const val LEAN = 0.19f
        const val STAYS_MS = 2_000L

        /** One hop: for how long it is so many pixels up, as in the pictures in which it comes out to the message box. */
        private val HOP = listOf(130L to 0f, 110L to 2f, 130L to 4f, 110L to 2f, 410L to 0f)

        private fun soft(t: Float): Float = t * t * (3 - 2 * t)
    }
}
