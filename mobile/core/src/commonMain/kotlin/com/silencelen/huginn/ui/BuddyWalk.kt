package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddyState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** A place in the window, in dp: [x] is its middle, [y] where its feet are. */
data class BuddySpot(val x: Float, val y: Float)

/** What it walks on, in dp: the upper edge of the message box, or of what is pinned on top of that. */
data class BuddyLedge(val left: Float, val right: Float, val y: Float) {
    /** As far along as it goes: near an end it would hang over the edge. */
    fun clamp(x: Float): Float = x.coerceAtMost(right - BuddyWalk.MARGIN).coerceAtLeast(left + BuddyWalk.MARGIN)

    /** Where it takes off and comes down: right beside the conversation that ends on this ledge. */
    val brink: Float get() = left - BuddyWalk.HALF

    /** So far along, from 0 at its left end to 1. */
    fun along(part: Float): Float = left + (right - left) * part
}

/** Where its place is with a list beside its ledge, in dp: over the [edge] under that list, with its middle [at] so far along the window. */
data class BuddyFoot(val edge: BuddyLedge, val at: Float)

/** What it comes out for, the most pressing first. */
enum class BuddyErrand {
    /** A prompt has waited long. */
    PROMPT,
    /** Nobody has touched it for hours. */
    LONELY,
    STROLL,
}

/** How it gets to its ledge and back. */
enum class BuddyWay {
    /** From a place of its own in the window, through the air. */
    LEAP,
    /** Up from behind the ledge: on a phone, where a conversation has no place for it. */
    RISE,
}

/** Where it is while it is out. */
enum class BuddyGround {
    /** In the air between its place and the ledge, and beside the conversation all the while. */
    AIR,
    /** Running over the near end of the ledge, in or out. */
    END,
    /** On the ledge, in the room it has there. */
    LEDGE,
    /** On foot along the edge under a list, where its place is, and past the end of that. */
    FOOT,
}

/**
 * The buddy out of its place, playing [clip] at [at]. Its pictures head to the left, tail
 * behind; [mirrored] they head to the right.
 *
 * @param low how far down behind its ledge it is still, or is again, in dp
 */
data class BuddyOut(
    val at: BuddySpot,
    val clip: String,
    val mirrored: Boolean = false,
    val on: BuddyGround = BuddyGround.LEDGE,
    val low: Float = 0f,
) {
    /** Where it stands now: on the ledge it moves with that. Null: the ledge has just gone from under it. */
    fun place(ledge: BuddyLedge?): BuddySpot? = when {
        on == BuddyGround.AIR || on == BuddyGround.FOOT -> at
        ledge == null -> null
        else -> BuddySpot(if (on == BuddyGround.END) at.x else ledge.clamp(at.x), ledge.y)
    }
}

/** What it would come out for, as the server sees it. Asked for quiet, it keeps to its place. */
internal fun BuddyState.wishes(): Set<BuddyErrand> {
    val mood = view?.takeIf { it.hush == null }?.buddy?.mood ?: return emptySet()
    return buildSet {
        if (mood.popOut) add(BuddyErrand.PROMPT) else if (mood.wander) add(BuddyErrand.LONELY)
        // At something it builds at home it stays there.
        if (mood.stroll && view?.busy == null) add(BuddyErrand.STROLL)
    }
}

private fun BuddyState.who() = view?.let { it.family to it.buddy?.generation }

/**
 * The buddy's outings in a window: when it leaves its place, and what it does then.
 *
 * It keeps to the edge of the message box, in a room of its own above it ([room]): the conversation ends a
 * little higher meanwhile, and it is never in front of that. It comes when a prompt has waited long and when it
 * is lonely, after the cursor both times, and about once an hour for a stroll. Until it goes home it stands still
 * for a cursor that is on it, and always while what can be done with it is round it ([held]). A pet sends it home ([call]), and so
 * does its own patience ([STAY_MS]). It comes once for each thing, and again after about an hour if that still
 * stands.
 *
 * On a phone it does all that too, looking over the edge ([BuddyWay.RISE]). With a list beside the conversation it has a place under
 * that ([foot]), and goes over to the message box from there on foot, behind the seam between the two, and home the same way.
 *
 * Everything is in dp and in time that passes, so a test can walk it without a window. It moves
 * by one pixel of its picture at a time, as fast as the feet in its pictures go, and while it
 * stands it only looks for the cursor a few times a second.
 *
 * @param pixel how many dp one pixel of its picture is here
 * @param clock when it next goes for a walk, where it has other walks than these ([DeskWalk])
 */
class BuddyWalk(
    private val now: () -> Long,
    private val chance: () -> Float = { Random.nextFloat() },
    private val way: BuddyWay = BuddyWay.LEAP,
    private val pixel: Float = STEP,
    clock: BuddyClock = BuddyClock(),
) {
    /** Its place, and what it can walk on. Null: not on screen just now, and then it stays in. It rises without a place. */
    val home = MutableStateFlow<BuddySpot?>(null)
    val ledge = MutableStateFlow<BuddyLedge?>(null)

    /** On a phone, its place under a list beside its ledge: it goes from there and back on foot. Null: it has none, and comes up where the ledge is. */
    val foot = MutableStateFlow<BuddyFoot?>(null)

    /** Whether it may be on its ledge now. With a place to go to it leaves that on foot, and at a run. */
    val welcome = MutableStateFlow(true)

    /** Where the cursor is; null until it has been seen. */
    var cursor: BuddySpot? = null

    /** What can be done with it is round it, and would not come along. */
    var held = false

    /** It has left the ledge for its place, and nobody stops it on that way. */
    var leaves = false
        private set

    /** Whether its room is as high as it needs by now. Where nobody makes it any, nobody says otherwise. */
    var roomy: () -> Boolean = { true }

    private val _out = MutableStateFlow<BuddyOut?>(null)
    val out: StateFlow<BuddyOut?> = _out.asStateFlow()

    /** Whether it needs room to stand above the ledge: from when it leaves its place until it is beside the conversation again. */
    private val _room = MutableStateFlow(false)
    val room: StateFlow<Boolean> = _room.asStateFlow()

    /** When it next goes out with nothing new to go out for. */
    private var nextAt: Long? by clock::nextAt

    /** What it has come out for and still stands, and when it last did. */
    private val heard = mutableSetOf<BuddyErrand>()
    private val last = mutableMapOf<BuddyErrand, Long>()
    private var called = false

    /** Its person has petted it, or wants it back: it goes home. */
    fun call() { called = true }

    /** Lives in the window for as long as it may walk about in it. Cancelled, it is at home at once. */
    suspend fun follow(state: StateFlow<BuddyState>) {
        if (nextAt == null) nextAt = now() + rest()
        try {
            while (true) {
                val errand = due(state)
                // Also when it is cut off, by somebody who turns to another window: once it has been on its ledge it
                // does not start over each time they are back.
                nextAt = now() + rest()
                coroutineScope {
                    val trip = launch { trip(errand, state) }
                    val end = launch { lost(state); trip.cancel() }
                    trip.join()
                    end.cancel()
                }
                atHome()
                nextAt = now() + rest()
            }
        } finally {
            atHome()
        }
    }

    private fun atHome() {
        _out.value = null
        _room.value = false
        held = false
        leaves = false
    }

    /** Between two outings, about an hour. */
    private fun rest(): Long = REST_MS + (chance() * REST_MORE_MS).toLong()

    private fun dueAt(errand: BuddyErrand): Long {
        val before = last[errand]
        return when {
            errand == BuddyErrand.STROLL || errand in heard -> nextAt ?: now()
            before == null -> now()
            // What comes and goes does not fetch it every time.
            errand == BuddyErrand.PROMPT -> before + AGAIN_MS
            // Lonely is whoever nobody has touched, and that ends and begins again with every look away from the window.
            else -> nextAt ?: now()
        }
    }

    /** The steps of its walk, in the pictures it is shown in here. */
    private fun BuddyState.legs(): List<BuddyStep> = (if (way == BuddyWay.RISE) peek else sheet)?.steps(BuddyClips.WALK).orEmpty()

    /**
     * Whether it can leave its place now: not in the middle of its answer to a touch, not without legs, and not on
     * the word of a server that does not answer any more.
     */
    private fun BuddyState.free(): Boolean = act == null && !away && legs().isNotEmpty()

    /** Whether there is a ledge to go to, and a place to go to that from. */
    private fun there(place: BuddySpot?, line: BuddyLedge?) = line != null && (place != null || way == BuddyWay.RISE)

    /** Waits until there is something to go out for, and a way to go. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun due(state: StateFlow<BuddyState>): BuddyErrand =
        combine(state, home, ledge, foot, welcome) { s, place, line, _, may ->
            val wishes = s.wishes()
            heard.retainAll(wishes)
            if (!may || !there(place, line) || !s.free()) emptySet() else wishes
        }.distinctUntilChanged().mapLatest { wishes ->
            val errand = wishes.minByOrNull(::dueAt) ?: awaitCancellation()
            // Also a moment for the window to come to rest, when it has only just been opened.
            delay((dueAt(errand) - now()).coerceAtLeast(SETTLE_MS))
            errand
        }.first()

    /** Returns when it cannot go on: nothing to walk on, no place to go back to, or another buddy lives there now. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun lost(state: StateFlow<BuddyState>) {
        val who = state.value.who()
        val afoot = foot.value != null
        combine(state, home, ledge, foot, _out.map { it?.on }.distinctUntilChanged()) { s, place, line, under, on ->
            when {
                // The list it has its place under is gone, or there is one now and it is under that.
                s.opening != null || s.who() != who || (under != null) != afoot -> 0L
                // Under the list it has what it walks on, whatever becomes of the conversation.
                on == BuddyGround.FOOT -> null
                // One conversation closes before the next one opens.
                !there(place, line) -> LOST_MS
                else -> null
            }
        }.distinctUntilChanged().mapLatest { wait -> wait?.let { delay(it) } != null }.first { it }
    }

    private suspend fun trip(first: BuddyErrand, state: StateFlow<BuddyState>) {
        called = false
        foot.value?.let { return across(it, first, state) }
        val end = when (way) {
            BuddyWay.LEAP -> home.value?.x ?: return
            BuddyWay.RISE -> (ledge.value ?: return).left + RISE_AT
        }
        _room.value = true
        if (way == BuddyWay.LEAP) arrive(end, state) else rise(end, state)
        stays(first, state)
        if (way == BuddyWay.LEAP) leave(end, state) else sink(state)
    }

    /** What it has come for, and whatever comes up meanwhile. */
    private suspend fun stays(first: BuddyErrand, state: StateFlow<BuddyState>) {
        var errand: BuddyErrand? = first
        while (errand != null) {
            heard += errand
            last[errand] = now()
            if (errand == BuddyErrand.STROLL) stroll(state) else visit(errand, state)
            errand = if (called || !welcome.value) null else pressing(state)
        }
        // Its answer to the hand that sent it home comes first.
        while (welcome.value && state.value.waitsUp()) stand(state, LOOK_MS)
    }

    /**
     * From its [place] under the list to the ledge beside that and home again, all of it on foot. Past the end of the one it is out of sight,
     * and it comes in over the near end of the other from behind the seam: there it climbs, and its room opens.
     */
    private suspend fun across(place: BuddyFoot, first: BuddyErrand, state: StateFlow<BuddyState>) {
        val line = ledge.value ?: return
        val right = line.left + line.right > place.edge.left + place.edge.right
        val half = HALF / STEP * pixel
        fun past(edge: BuddyLedge) = if (right) edge.right + half else edge.left - half
        fun before(edge: BuddyLedge) = if (right) edge.left - half else edge.right + half
        // Something more pressing on the way is over there as well.
        val goesOn = { !called && welcome.value && ledge.value != null && (first in state.value.wishes() || pressing(state) != null) }
        val seam = { foot.value?.edge?.let { BuddySpot(past(it), it.y) } }
        val end = { ledge.value?.let { BuddySpot(it.clamp(before(it)), it.y) } }

        _out.value = BuddyOut(BuddySpot(place.at, place.edge.y), BuddyClips.NOW, on = BuddyGround.FOOT)
        if (goes(BuddyGround.FOOT, state, goesOn, seam) && climbs(state, goesOn)) {
            ledge.value?.let { _out.value = BuddyOut(BuddySpot(before(it), it.y), BuddyClips.WALK, on = BuddyGround.END) }
            if (goes(BuddyGround.END, state, goesOn, end)) {
                _out.value = _out.value?.copy(on = BuddyGround.LEDGE)
                stays(first, state)
                goes(BuddyGround.LEDGE, state, { true }, end)
            }
            goes(BuddyGround.END, state, { true }) { ledge.value?.let { BuddySpot(before(it), it.y) } }
            _out.value = seam()?.let { BuddyOut(it, BuddyClips.WALK, on = BuddyGround.FOOT) }
            _room.value = false
            if (welcome.value) delay(CLIMB_MS)
        }
        _room.value = false
        goes(BuddyGround.FOOT, state, { true }) { foot.value?.let { BuddySpot(it.at, it.edge.y) } }
    }

    /** Behind the seam, where nobody sees it: until its room is there, and for a moment at least. Whether it still wants to go there. */
    private suspend fun climbs(state: StateFlow<BuddyState>, goesOn: () -> Boolean): Boolean {
        _room.value = true
        val until = now() + CLIMB_MS
        while (goesOn() && (now() < until || !roomy())) stand(state, FRAME_MS)
        return goesOn()
    }

    /** Along [on] to where [to] says, over the end of that too, for as long as [goesOn]. Where it is not to be it runs. Whether it has come there. */
    private suspend fun goes(on: BuddyGround, state: StateFlow<BuddyState>, goesOn: () -> Boolean, to: () -> BuddySpot?): Boolean {
        while (goesOn()) {
            val runs = !welcome.value
            val end = to()
            if (end == null || !runs && state.value.waitsUp()) { stand(state, if (end == null) FRAME_MS else LOOK_MS); continue }
            val x = _out.value?.at?.x ?: return false
            val far = end.x - x
            if (far == 0f) return true
            val step = (if (runs) RUNS * pixel else pixel).coerceAtMost(abs(far))
            _out.value = BuddyOut(BuddySpot(if (far < 0) x - step else x + step, end.y), BuddyClips.WALK, mirrored = far > 0 && state.canTurn(), on = on)
            delay(if (runs) FRAME_MS else state.value.pace())
        }
        return false
    }

    /** It comes down beside the conversation and runs in: over that there is only the room it has. */
    private suspend fun arrive(end: Float, state: StateFlow<BuddyState>) {
        leap(home.value ?: return, state) { ledge.value?.let { BuddySpot(it.brink, it.y) } }
        // The leap takes longer than the room does, unless the window has something else to do just then.
        while (!roomy()) stand(state, FRAME_MS)
        run(state) { it.clamp(end) }
        _out.value = _out.value?.copy(on = BuddyGround.LEDGE)
    }

    private suspend fun leave(end: Float, state: StateFlow<BuddyState>) {
        walk(state, { true }) { it.clamp(end) }
        while (state.value.waitsUp()) stand(state, LOOK_MS)
        leaves = true
        run(state) { it.brink }
        val here = _out.value?.place(ledge.value) ?: return
        _room.value = false
        leap(here, state) { home.value }
    }

    /** Up from behind the ledge at [x], slower the more of it can be seen, and a look round before it goes anywhere. */
    private suspend fun rise(x: Float, state: StateFlow<BuddyState>) {
        during(RISE_MS) { t -> lowered((1 - t) * (1 - t), x, state) }
        val until = now() + ROUND_MS
        while (now() < until && !called) stand(state, LOOK_MS)
    }

    /** Down behind it again where it is. The room closes when it has gone. */
    private suspend fun sink(state: StateFlow<BuddyState>) {
        val x = _out.value?.at?.x ?: return
        during(RISE_MS) { t -> lowered(t * t, x, state) }
        _room.value = false
        delay(CLOSE_MS)
    }

    private fun lowered(part: Float, x: Float, state: StateFlow<BuddyState>) {
        val line = ledge.value ?: return
        val turned = _out.value?.mirrored == true && state.canTurn()
        _out.value = BuddyOut(BuddySpot(line.clamp(x), line.y), BuddyClips.NOW, mirrored = turned, low = part * WHOLE * pixel)
    }

    /** Whether it stays where it is: for its answer to a touch, or because of what is round it. */
    private fun BuddyState.waitsUp() = act != null || held

    /** Whether the cursor is on it, which is how a touch begins. */
    private fun pointedAt(): Boolean {
        val at = _out.value?.place(ledge.value) ?: return false
        val hand = cursor ?: return false
        return abs(hand.x - at.x) <= HALF && at.y - hand.y in 0f..2 * HALF
    }

    /** Something it has not come out for yet, and that is more than a wish for a stroll. */
    private fun pressing(state: StateFlow<BuddyState>): BuddyErrand? =
        state.value.wishes().firstOrNull { it != BuddyErrand.STROLL && it !in heard }

    private fun goesOn(errand: BuddyErrand, state: StateFlow<BuddyState>): Boolean =
        !called && welcome.value && errand in state.value.wishes() && pressing(state) == null

    /** After the cursor, as far as the box goes, until what it came for is over or its patience is. */
    private suspend fun visit(errand: BuddyErrand, state: StateFlow<BuddyState>) {
        val until = now() + STAY_MS
        while (now() < until && goesOn(errand, state)) {
            val x = _out.value?.at?.x ?: return
            val line = ledge.value
            if (line != null && abs(line.clamp(pointed(line)) - x) > (if (way == BuddyWay.RISE) pixel else FOLLOW_FROM)) {
                walk(state, { goesOn(errand, state) && !pointedAt() }) { if (way == BuddyWay.RISE) pointed(it) else beside(it) }
            }
            stand(state, LOOK_MS)
        }
    }

    /** What it comes to: the cursor, or a place in full view where there is none. */
    private fun pointed(line: BuddyLedge): Float = if (way == BuddyWay.RISE) line.along(SEEN_AT) else cursor?.x ?: line.along(0.5f)

    /** A little short of the cursor, on the side it comes from: what is pointed at stays in sight. */
    private fun beside(line: BuddyLedge): Float {
        val x = _out.value?.at?.x ?: line.left
        val to = pointed(line)
        return if (x < to) to - BESIDE else to + BESIDE
    }

    /** Two or three places along the box, and a look round at each. */
    private suspend fun stroll(state: StateFlow<BuddyState>) {
        val goesOn = { goesOn(BuddyErrand.STROLL, state) }
        repeat(2 + (chance() * 2).toInt()) {
            val part = chance()
            walk(state, { goesOn() && !pointedAt() }) { it.along(part) }
            val until = now() + STAND_MS + (chance() * STAND_MS).toLong()
            while (now() < until && goesOn()) stand(state, LOOK_MS)
        }
    }

    /** Walks to where [goal] says, which may move meanwhile, for as long as [goesOn]. */
    private suspend fun walk(state: StateFlow<BuddyState>, goesOn: () -> Boolean, goal: (BuddyLedge) -> Float) {
        while (goesOn()) {
            if (state.value.waitsUp()) { stand(state, LOOK_MS); continue }
            val line = ledge.value ?: return stand(state, LOOK_MS)
            val x = line.clamp(_out.value?.at?.x ?: return)
            val far = line.clamp(goal(line)) - x
            if (abs(far) < pixel) return
            _out.value = BuddyOut(BuddySpot(if (far < 0) x - pixel else x + pixel, line.y), BuddyClips.WALK, mirrored = far > 0 && state.canTurn())
            delay(state.value.pace())
        }
    }

    /** How long it takes for one pixel of its picture, which is that however large it is drawn. */
    private fun BuddyState.pace(): Long = (legs().sumOf { it.ms } * STEP / STRIDE).toLong().coerceAtLeast(FRAME_MS)

    private suspend fun stand(state: StateFlow<BuddyState>, ms: Long) {
        _out.value = _out.value?.let { it.copy(clip = BuddyClips.NOW, mirrored = it.mirrored && state.canTurn()) }
        delay(ms)
    }

    /** Through the air to where [to] says, which is looked up on the way: it may move. */
    private suspend fun leap(from: BuddySpot, state: StateFlow<BuddyState>, to: () -> BuddySpot?) {
        var end = to() ?: return
        during(LEAP_MS) { t ->
            end = to() ?: end
            val at = BuddySpot(from.x + (end.x - from.x) * t, from.y + (end.y - from.y) * t - sin(PI.toFloat() * t) * LEAP_UP)
            _out.value = BuddyOut(at, BuddyClips.NOW, mirrored = end.x > from.x && state.canTurn(), on = BuddyGround.AIR)
        }
    }

    /** Over the end of the ledge to where [to] says, no higher than that, and faster than it walks. */
    private suspend fun run(state: StateFlow<BuddyState>, to: (BuddyLedge) -> Float) {
        val from = _out.value?.at?.x ?: return
        during(RUN_MS) { t ->
            val line = ledge.value ?: return@during
            val end = to(line)
            _out.value = BuddyOut(BuddySpot(from + (end - from) * t, line.y), BuddyClips.WALK, mirrored = end > from && state.canTurn(), on = BuddyGround.END)
        }
    }

    /** Has [frame] draw every part of [ms], from 0 to 1, both of them included. */
    private suspend fun during(ms: Long, frame: (Float) -> Unit) {
        val began = now()
        while (true) {
            val t = ((now() - began) / ms.toFloat()).coerceAtMost(1f)
            frame(t)
            if (t >= 1f) return
            delay(FRAME_MS)
        }
    }

    /** Its sign has a number on it, which would be back to front. */
    private fun StateFlow<BuddyState>.canTurn(): Boolean = value.view?.buddy?.mood?.sign == null

    companion object {
        /** From an end of the ledge to the middle of the buddy, at least. */
        const val MARGIN = 56f

        /** From the middle of its picture to either side. */
        const val HALF = 48f

        /** An outing with somebody to see ends after this long, whether they have looked or not. */
        const val STAY_MS = 5 * 60_000L

        /** From one outing to the next: this long, and up to so much more. */
        const val REST_MS = 45 * 60_000L
        const val REST_MORE_MS = 30 * 60_000L

        /** It does not come out for another prompt sooner than this. */
        const val AGAIN_MS = 10 * 60_000L

        /** One pixel of its picture, and how far one round of its walk takes it. */
        const val STEP = 3f
        const val STRIDE = 41f

        /** The cursor has to be this far away before it sets off again, and this far from it it stops. */
        const val FOLLOW_FROM = 150f
        const val BESIDE = 48f

        const val LEAP_MS = 750L
        const val LEAP_UP = 60f
        const val RUN_MS = 350L

        /** It rises this far along the ledge, and this many pixels of its picture at most are behind that before. */
        const val RISE_AT = 88f
        const val RISE_MS = 520L
        const val WHOLE = 31f

        /** What it takes to climb from the foot of the list to the message box, behind the seam, and so many pixels of its picture at a time it runs. */
        const val CLIMB_MS = 240L
        const val RUNS = 7

        /** It looks round when it is up, and then goes to where it is in full view. */
        const val ROUND_MS = 1_500L
        const val SEEN_AT = 0.625f

        /** The room it had is given this long to close. */
        const val CLOSE_MS = 400L
        const val FRAME_MS = 16L
        const val LOOK_MS = 250L
        const val STAND_MS = 4_000L
        const val SETTLE_MS = 2_000L
        const val LOST_MS = 300L
    }
}
