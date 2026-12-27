package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddyState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * When it next goes out with nothing new to go out for. One for its walks in the window ([BuddyWalk]) and on the
 * desktop ([DeskWalk]): both together are as rare as one of them.
 */
class BuddyClock { var nextAt: Long? = null }

/** A box on the desktop, in dp. */
data class DeskBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** One of the computer's screens. In another place, of another size or with another scaling it is another one. */
data class DeskScreen(val name: String, val box: DeskBox, val scale: Float = 1f)

/** A window of another program that can be sat on. [id] stays the same for as long as it is there. */
data class DeskWindow(val id: Long, val box: DeskBox)

/**
 * What it sees when it looks round on the desktop: where things are, and nothing of what is in them.
 *
 * @param screen the one its person works on
 * @param work what of that no taskbar takes up: it walks on the lower edge of this
 * @param screens all there are
 * @param front the window in use, if that is one to sit on
 * @param seat the window it asked about, if that is still one to sit on
 * @param door its place in huginn's own window, if that can be seen on this screen
 * @param clockLeft the clock is on the left there, and so is its side
 * @param quiet this is no time to be out: something is as large as the screen, or nobody is there
 */
data class DeskSight(
    val screen: DeskScreen,
    val work: DeskBox,
    val screens: Set<DeskScreen> = setOf(screen),
    val front: DeskWindow? = null,
    val seat: DeskWindow? = null,
    val door: BuddySpot? = null,
    val clockLeft: Boolean = false,
    val quiet: Boolean = false,
)

/** What it can ask of the desktop. It does so while it is out there, and once when it is about to go. */
interface Desktop {
    /** How it looks there now, with the window called [seat]. Null: nobody can say, and then it stays in. */
    suspend fun look(seat: Long?): DeskSight?

    /** Where the pointer is on [screen]. Null: on another one. */
    fun pointer(screen: DeskScreen): BuddySpot?

    /** How many milliseconds ago somebody last used a key, a button or the pointer. Null: nobody can say. */
    suspend fun idle(): Long?
}

/**
 * The buddy on the desktop, playing [clip] with its feet at [at] of [screen]. Its pictures head to the left, tail
 * behind; [mirrored] they head to the right.
 *
 * @param low how far down behind the lower edge it is still, or is again, in dp
 * @param runs it is faster than it walks, and so are its legs
 */
data class DeskOut(val at: BuddySpot, val clip: String, val mirrored: Boolean = false, val low: Float = 0f, val screen: DeskScreen, val runs: Boolean = false) {
    /** Whether [point] is on its picture, or as good as that. */
    fun covers(point: BuddySpot): Boolean = abs(point.x - at.x) <= DeskWalk.BROAD && at.y - point.y in -DeskWalk.STEP..DeskWalk.HIGH - low
}

/** What a press on it is. */
enum class DeskPress {
    /** Not meant for it: it has only just come there, or it has come to the pointer and not the pointer to it. */
    NONE,

    /** Its sign is up, and somebody wants to see what waits. */
    SIGN,

    /** A pet, and now it wants to play. */
    PET,
}

/**
 * The buddy's outings on the desktop, while its person works in another program: when it leaves its place in huginn's
 * window, and what it does then.
 *
 * It comes when something has waited for a minute, shows its sign on its side of the lower edge, and goes home when
 * nothing waits any more or its patience is over; for the same it comes again more and more rarely. And it strolls,
 * by the [clock] its walks in the window go by: up onto the window in use, where it sits for two or three minutes and
 * rides along, or to a few places on the lower edge where there is nothing to sit on. Petted, it runs after the
 * pointer for a while ([play]). It is gone at once when the desktop is not to be disturbed ([DeskSight.quiet]).
 *
 * Where the pointer rests somebody is about to press what is there. So it comes up, lands and stands right beside that,
 * stops short of it on its way, and does not stay where the pointer has come to rest on it. A press is only for the
 * buddy once the pointer has come to it, and not in its first moment at a place ([meant]).
 *
 * As [BuddyWalk], everything is in dp and in time that passes. It asks how the desktop looks only when it goes and
 * while it is out, more often while the window under it moves.
 *
 * @param refresh has the server asked how it feels: what was heard last may be old while no window shows it
 */
class DeskWalk(
    private val now: () -> Long,
    private val desktop: Desktop,
    private val clock: BuddyClock = BuddyClock(),
    private val chance: () -> Float = { Random.nextFloat() },
    private val refresh: suspend () -> Unit = {},
) {
    private enum class Errand { SIGN, STROLL }

    /** It cannot stay out for another moment. */
    private class Gone : CancellationException("home at once")

    private val _out = MutableStateFlow<DeskOut?>(null)
    val out: StateFlow<DeskOut?> = _out.asStateFlow()

    /** Its menu is open, and would not come along. */
    var held = false

    private var state: StateFlow<BuddyState> = MutableStateFlow(BuddyState())
    private var waiting: StateFlow<Set<String>> = MutableStateFlow(emptySet())
    private var still = false

    /** What waits, and since when it knows of that here. */
    private val since = mutableMapOf<String, Long>()

    /** What of that it has shown its sign for, whether it did so on this outing, when it was last out for that, and how many times in a row. */
    private val shown = mutableSetOf<String>()
    private var shows = false
    private var shownAt = 0L
    private var times = 0

    /** It could not go, so many times in a row, and does not look again before this. */
    private var laterAt = 0L
    private var refused = 0

    /** It has been sent home, and nothing fetches it before this. */
    private var homeUntil = 0L

    private var sent = false
    private var plays = false
    private var pressedAt = 0L

    /** When it has come to the place where it is, from out of sight or through the air. */
    private var cameAt = 0L

    /** Where the pointer is, since when, and when it last asked for that. */
    private var pointed: BuddySpot? = null
    private var restsAt = 0L
    private var feltAt = -1L

    /** The pointer is on it: that has come to it, or else it has come to where that rests, and this is where. */
    private var met = false
    private var found: BuddySpot? = null

    /** The screen it is on as that looked last, and since when its person has been on another one, with how that looks. */
    private lateinit var here: DeskSight
    private var other: Pair<Long, DeskSight>? = null
    private var lookedAt = 0L

    /** When it last looked out for the pointer, on a window. */
    private var peekedAt = 0L

    /** The window it is on. Null: the lower edge. */
    private var seat: DeskWindow? = null
    private var stirredAt = 0L
    /** Since when another window has been in front of that. */
    private var passedAt: Long? = null
    private var air = false
    private var falls = false

    /** A press on it, at [at] of its screen. */
    fun press(at: BuddySpot): DeskPress {
        if (!meant(at)) return DeskPress.NONE
        if (state.value.view?.buddy?.mood?.sign != null) {
            sent = true
            return DeskPress.SIGN
        }
        plays = !still
        return DeskPress.PET
    }

    /**
     * Whether a press at [at], with whichever button, is meant for it: once the pointer has come to it, and not in its
     * first moment at a place. Else that was for what is behind it, and it makes way.
     */
    fun meant(at: BuddySpot): Boolean {
        pressedAt = now()
        feel(at)
        if (met && now() - cameAt >= MEANT_MS) return true
        met = false
        found = at
        return false
    }

    /** Its person does not want it there now: it goes down where it is, and nothing fetches it for an hour. What waits by then it leaves alone for longer. */
    fun sendHome() { sent = true; times = RARELY; homeUntil = now() + HOME_MS }

    /**
     * Lives on the desktop for as long as another program has the keyboard and it may go there. Cancelled, it is at
     * home at once.
     *
     * @param waiting what waits for its person, each by a name of its own
     * @param still nothing moves on this computer: it does not stroll, and what waits it shows standing at its place
     */
    suspend fun follow(state: StateFlow<BuddyState>, waiting: StateFlow<Set<String>>, still: Boolean = false) {
        this.state = state
        this.waiting = waiting
        this.still = still
        if (clock.nextAt == null) clock.nextAt = now() + rest()
        // While its person was in huginn's window nothing waited for them unseen, and now they are here.
        since.clear()
        laterAt = 0
        refused = 0
        try {
            coroutineScope {
                launch { waiting.collect { note(it) } }
                delay(AWAY_MS)
                while (true) {
                    val errand = due()
                    // Also when it is cut off: it does not start over each time its person turns away again.
                    clock.nextAt = now() + rest()
                    coroutineScope {
                        val outing = launch { trip(errand) }
                        val end = launch { lost(); outing.cancel() }
                        outing.join()
                        end.cancel()
                    }
                    atHome()
                    clock.nextAt = now() + rest()
                    laterAt = now() + LATER_MS
                }
            }
        } finally {
            atHome()
        }
    }

    private fun atHome() {
        if (shows) shownAt = now()
        shows = false
        _out.value = null
        held = false
        seat = null
    }

    private fun rest(): Long = BuddyWalk.REST_MS + (chance() * BuddyWalk.REST_MORE_MS).toLong()

    private fun note(names: Set<String>) {
        since.keys.retainAll(names)
        shown.retainAll(names)
        for (name in names) if (name !in since) since[name] = now()
    }

    // ---- when it goes

    private fun BuddyState.legs(): List<BuddyStep> = sheet?.steps(BuddyClips.WALK).orEmpty()

    /** Nothing keeps it at home: it is awake, nobody asked for quiet, and its server answers. */
    private fun BuddyState.well(): Boolean = view?.hush == null && !away && !asleep && !travels && opening == null && legs().isNotEmpty()

    private fun BuddyState.lives() = view?.let { it.family to it.buddy?.generation }

    /** Its sign is up, for something that still waits. */
    private fun signs(): Boolean = state.value.let { it.well() && it.view?.buddy?.mood?.sign != null } && waiting.value.isNotEmpty()

    /** When it goes out with its sign, by what waits now. Null: nothing does. */
    private fun signAt(): Long? {
        val names = waiting.value
        // A server without a buddy is not asked about one every minute.
        if (names.isEmpty() || state.value.available == false) return null
        note(names)
        val fresh = names - shown
        val at = if (fresh.isEmpty()) shownAt + pause() else 0
        return maxOf(at, laterAt, homeUntil, (fresh.ifEmpty { names }).minOf { since.getValue(it) } + WAITED_MS)
    }

    private fun signDue(): Boolean = signs() && signAt()?.let { it <= now() } == true

    /** From one time to the next for the same: ten minutes at first, then twice that, and so on. */
    private fun pause(): Long = BuddyWalk.AGAIN_MS shl (times - 1).coerceIn(0, RARELY - 1)

    /** Waits until there is something to go out for, and nothing against it. */
    private suspend fun due(): Errand {
        while (true) {
            val names = waiting.value
            val signAt = signAt()
            val at = minOf(signAt ?: Long.MAX_VALUE, if (still || state.value.available == false) Long.MAX_VALUE else maxOf(clock.nextAt ?: now(), homeUntil))
            if (at > now()) {
                if (at == Long.MAX_VALUE) waiting.first { it != names } else withTimeoutOrNull(at - now()) { waiting.first { it != names } }
                continue
            }
            val errand = if (signAt == at) Errand.SIGN else Errand.STROLL
            if (may(errand)) { refused = 0; return errand }
            // Twice as long each time: at a computer that is locked for the night there is nobody to come to.
            if (errand == Errand.SIGN) laterAt = now() + (LATER_MS shl refused++.coerceAtMost(4)).coerceAtMost(PUT_OFF_MS) else clock.nextAt = now() + PUT_OFF_MS
        }
    }

    /** Looks out first, and asks the server only when it could go. */
    private suspend fun may(errand: Errand): Boolean {
        if (desktop.look(null)?.quiet != false) return false
        refresh()
        val s = state.value
        return s.act == null && if (errand == Errand.SIGN) signs() else s.well() && s.strolls()
    }

    private fun BuddyState.strolls(): Boolean = wishes().any { it != BuddyErrand.PROMPT }

    /** Returns when it is not out for another moment: another buddy lives here now, or it is on a journey, or an egg opens. */
    private suspend fun lost() {
        val who = state.value.lives()
        state.first { it.opening != null || it.travels || it.sheet == null || it.lives() != who }
    }

    // ---- its way there and back

    private suspend fun trip(first: Errand) {
        sent = false
        plays = false
        air = false
        falls = false
        other = null
        passedAt = null
        pointed = null
        feltAt = -1
        met = false
        found = null
        here = desktop.look(null)?.takeIf { !it.quiet } ?: return
        lookedAt = now()
        if (still) return post()
        val door = here.door
        if (door == null) rise() else { put(door, BuddyClips.NOW); land(HUMP, ::floor) { door.x } }
        if (first == Errand.SIGN) show() else stroll()
        if (first == Errand.STROLL && !sent && signDue()) show()
        leave()
    }

    /** Up from behind the lower edge, slower the more of it can be seen, and a look round before it goes anywhere. Where there is no room beside the pointer it does not come. */
    private suspend fun rise() {
        val line = floor()
        val x = beside(line.clamp(if (here.clockLeft) line.left + RISE_AT else line.right - RISE_AT), line) ?: throw Gone()
        during(RISE_MS) { t -> cameAt = now(); put(BuddySpot(x, line.y), BuddyClips.NOW, low = (1 - t) * (1 - t) * TALL) }
        val until = now() + ROUND_MS
        while (now() < until && !sent) stand(LOOK_MS)
    }

    /** Down behind it again where it is. */
    private suspend fun sink() {
        val was = _out.value ?: return
        during(RISE_MS) { t -> _out.value = was.copy(clip = BuddyClips.NOW, low = t * t * TALL) }
    }

    private suspend fun leave() {
        while (waitsUp()) stand(LOOK_MS)
        val walks = { !sent && !strayed() && state.value.legs().isNotEmpty() }
        if (seat != null) down(walks)
        if (walks()) {
            val door = here.door
            walk(walks) { if (door != null) door.x else if (here.clockLeft) it.left + RISE_AT else it.right - RISE_AT }
            here.door?.takeIf { walks() && abs(it.x - x()) < TALL }?.let { return leap { it } }
        }
        sink()
    }

    /** Where nothing moves: it is there with its sign, and then it is not. */
    private suspend fun post() {
        val line = floor()
        val x = beside(line.clamp(line.along(aside())), line) ?: return
        cameAt = now()
        put(BuddySpot(x, line.y), BuddyClips.NOW)
        showing { stand(LOOK_MS) }
    }

    // ---- with its sign

    /** Along the lower edge to where it is seen, and there until nothing waits any more, or for so long. */
    private suspend fun show() {
        var there = false
        showing {
            val elsewhere = other?.takeIf { strayed() }
            when {
                seat != null -> down { goesOn() }
                elsewhere != null -> {
                    sink()
                    here = elsewhere.second
                    feltAt = -1
                    other = null
                    there = false
                    rise()
                }
                !there -> {
                    walk({ goesOn() && !strayed() }, goal = ::seen)
                    there = abs(seen(floor()) - x()) < 2 * STEP
                }
            }
            stand(LOOK_MS)
        }
    }

    private fun goesOn(): Boolean = !sent && signs()

    /** Has [what] go on for as long as it shows its sign, and remembers for what it did. */
    private suspend fun showing(what: suspend () -> Unit) {
        times = if (waiting.value.any { it !in shown }) 1 else times + 1
        shows = true
        val until = now() + BuddyWalk.STAY_MS
        while (waitsUp() || now() < until && goesOn()) {
            shown += waiting.value
            if (waitsUp()) stand(LOOK_MS) else what()
        }
    }

    /** Where it stops: right beside the pointer where that is low down, or else on its own side. */
    private fun seen(line: BuddyLedge): Float =
        point()?.takeIf { line.y - it.y <= LOW }?.let { next(it, x(), line) } ?: line.clamp(line.along(aside()))

    /** The middle of the outer third on its side. */
    private fun aside(): Float = if (here.clockLeft) 1 / 6f else 5 / 6f

    // ---- on a stroll

    /** Up onto the window in use and down again, or to two or three places on the lower edge. */
    private suspend fun stroll() {
        val until = now() + BuddyWalk.STAY_MS
        var sitsUntil = until
        var tries = 3
        var places = 2 + (chance() * 2).toInt()
        while (true) {
            if (waitsUp()) { stand(LOOK_MS); continue }
            if (sent || strayed() || !strolling()) return
            if (plays) { play(); places = 0; continue }
            val window = here.front?.takeIf { tries > 0 && until - now() > WORTH_MS && edge(it) != null }
            when {
                // What waits is not told on the way home, but when it has waited for its minute.
                now() >= minOf(until, sitsUntil) || seat == null && window == null && places <= 0 -> if (signs()) stand(LOOK_MS) else return
                seat != null && passed() -> drop()
                seat != null -> sit(sitsUntil)
                window != null -> {
                    tries--
                    places = 0
                    if (up(window)) sitsUntil = now() + SIT_MS + (chance() * SIT_MORE_MS).toLong()
                    // Closed or gone under it, that was that. When its person goes to another window it may go there too.
                    if (seat == null) stand(LOOK_MS)
                }
                else -> { places--; saunter() }
            }
            if (seat == null && sitsUntil < until) { if (tries > 0 && passed()) sitsUntil = until else tries = 0 }
        }
    }

    private fun strolling(): Boolean = state.value.let { it.well() && (it.strolls() || signs()) } && !signDue()

    /** Another window has been in front of the one it is on for some seconds. */
    private fun passed(): Boolean = passedAt?.let { now() - it >= OTHER_MS } == true

    /** Its person has been on another screen for some seconds. */
    private fun strayed(): Boolean = other?.let { now() - it.first >= OTHER_MS } == true

    /** A place on the outer half of the lower edge, and a look round there. */
    private suspend fun saunter() {
        val part = 0.05f + chance() * 0.4f
        val goes = { !sent && !plays && !strayed() && strolling() }
        walk(goes) { it.along(if (here.clockLeft) part else 1 - part) }
        val until = now() + BuddyWalk.STAND_MS + (chance() * BuddyWalk.STAND_MS).toLong()
        while (now() < until && goes()) stand(LOOK_MS)
    }

    /** Walks a little on the window it is on, and stands there for long. */
    private suspend fun sit(until: Long) {
        val goes = { seat != null && now() < until && !sent && !plays && !passed() && strolling() }
        suspend fun rest(ms: Long) { val end = now() + ms; while (now() < end && !waitsUp() && goes()) stand(LOOK_MS) }
        rest(BuddyWalk.STAND_MS)
        val part = 0.2f + chance() * 0.6f
        walk(goes) { it.along(part) }
        rest(LONG_MS)
    }

    /**
     * To the end of [window] that is nearer, and from there onto its upper edge. Where the pointer rests on its way it
     * waits a little for that to go, and does not fly over it from afar.
     */
    private suspend fun up(window: DeskWindow): Boolean {
        val right = (edge(window) ?: return false).let { x() >= (it.left + it.right) / 2 }
        val there = { here.front?.takeIf { it.id == window.id }?.let { w -> edge(w)?.let { w to foot(it, right) } } }
        var waits = 2 * BuddyWalk.STAND_MS / LOOK_MS
        while (true) {
            walk({ !sent && !plays && strolling() && there() != null }) { there()?.second ?: x() }
            if (sent || plays || waitsUp() || !strolling()) return false
            if (abs((there() ?: return false).second - x()) <= 2 * BESIDE) break
            if (waits-- <= 0) return false
            stand(LOOK_MS)
        }
        seat = there()?.first ?: return false
        passedAt = null
        land(HUMP, { seat?.let(::edge) }) { if (right) it.right else it.left }
        if (falls) fall()
        return seat != null
    }

    /** Along the edge it is on to the end that is nearer, for as long as it [walks], and down. */
    private suspend fun down(walks: () -> Boolean) {
        val right = (seat?.let(::edge) ?: return).let { x() >= (it.left + it.right) / 2 }
        walk({ seat != null && walks() }) { if (right) it.right else it.left }
        val edge = seat?.let(::edge) ?: return
        val end = edge.clamp(if (right) edge.right else edge.left)
        if (abs(end - x()) < 2 * STEP) off(foot(edge, right)) else drop()
    }

    /** Down from where it is. */
    private suspend fun drop() = off(x())

    private suspend fun off(foot: Float) {
        seat = null
        land(if (sent) 0f else HUMP, ::floor) { foot }
    }

    /** The window has gone from under it. */
    private suspend fun fall() {
        falls = false
        val x = x()
        land(0f, ::floor) { x }
        if (!sent) stand(BuddyWalk.STAND_MS / 4)
    }

    /** Where on the lower edge it takes off to an end of [edge], and comes down from it: beside the window, or under that end where there is no room beside. */
    private fun foot(edge: BuddyLedge, right: Boolean): Float {
        val line = floor()
        val beside = if (right) edge.right + BESIDE else edge.left - BESIDE
        return if (line.clamp(beside) == beside) beside else edge.clamp(if (right) edge.right else edge.left)
    }

    // ---- after the pointer

    /**
     * Runs after the pointer along the edge it is on: a little behind while that moves, and right beside it when it
     * stops. It makes way for a pointer that comes to it, and is under one only where that is well above it, and then
     * it jumps. It has played enough after a minute, when the pointer keeps away from it, or when a key or a button
     * has been used for something else.
     */
    private suspend fun play() {
        var until = now()
        var hand: BuddySpot? = null
        var movedAt = now()
        var nearAt = now()
        var has = false
        var jumpedAt = 0L
        var askedAt = 0L
        var usedAt = 0L
        var uses = 0
        while (!sent && !strayed() && state.value.well() && !signDue()) {
            if (plays) {
                plays = false
                until = now() + PLAY_MS
                nearAt = now()
                uses = 0
            }
            if (waitsUp()) { stay(LOOK_MS); movedAt = now(); nearAt = now(); continue }
            if (now() >= until) return
            val point = point()
            if (point != hand) { hand = point; movedAt = now(); has = false; uses = 0 }
            val line = line()
            val x = x()
            val over = line.y - (point?.y ?: Float.NEGATIVE_INFINITY)
            if (point != null && abs(point.x - x) <= NEAR && over in -LOW..NEAR) nearAt = now()
            if (now() - nearAt >= BORED_MS) return
            if (now() - askedAt >= ASK_MS) {
                askedAt = now()
                // Used, and the pointer has not moved: that was a key, a button or the wheel. Both ends of one press count.
                val at = desktop.idle()?.let { now() - it } ?: 0
                if (at > maxOf(movedAt, pressedAt + PRESS_MS, usedAt) + SAME_MS) { usedAt = at; uses++ }
                if (uses >= 2) return
            }
            if (point == null) { stay(TICK_MS); continue }
            val above = over >= ABOVE
            val rests = now() - movedAt >= RESTS_MS
            val gap = if (above) 0f else if (rests) REACH else BEHIND
            val far = line.clamp(if (x >= point.x) point.x + gap else point.x - gap) - x
            when {
                abs(far) >= STEP -> {
                    val gone = abs(far) * (1 - exp(-FRAME_MS / if (!above && abs(point.x - x) < gap) WAY_MS else LAG_MS))
                    val step = gone.coerceIn(minOf(abs(far), STEP), FASTEST)
                    put(BuddySpot(x + if (far < 0) -step else step, line.y), BuddyClips.WALK, mirrored = far > 0, runs = true)
                    pass(FRAME_MS)
                }
                !above && rests && !has -> { has = true; jump(GLAD) }
                above && over <= NEAR && now() - jumpedAt >= JUMP_EVERY_MS -> { jump(minOf(over - TALL - BuddyWalk.STEP * 3, JUMP)); jumpedAt = now() }
                else -> {
                    if (abs(point.x - x) > STEP) _out.value = _out.value?.copy(mirrored = point.x > x)
                    stay(TICK_MS)
                }
            }
        }
    }

    /** Up from where it stands, so [high], and down again. */
    private suspend fun jump(high: Float) {
        during(JUMP_MS) { t -> _out.value?.let { o -> line().let { put(BuddySpot(it.clamp(o.at.x), it.y - high * 4 * t * (1 - t)), BuddyClips.NOW, o.mirrored) } } }
        if (falls) fall()
    }

    // ---- where the pointer rests

    /** Where the pointer is. What it does in one and the same moment asks for that once. */
    private fun point(): BuddySpot? {
        if (feltAt != now()) feel(desktop.pointer(here.screen))
        return pointed
    }

    /** The pointer is at [at] now. Where that is on it, one of the two has come to the other. */
    private fun feel(at: BuddySpot?) {
        feltAt = now()
        val moved = at != pointed
        if (moved) { pointed = at; restsAt = now() }
        if (at == null || _out.value?.covers(at) != true) { met = false; found = null; return }
        if (met) return
        val was = found
        if (was == null && !moved) { found = at; return }
        // A hand that only trembles has not come to it.
        met = was == null || hypot(at.x - was.x, at.y - was.y) >= NUDGE
        if (met) found = null
    }

    /** It is [out] from now on, and may have come to the pointer by that. */
    private fun be(out: DeskOut) {
        point()
        _out.value = out
        feel(pointed)
    }

    /** The pointer, where that is so low over [line] that the two can meet there. */
    private fun close(line: BuddyLedge): BuddySpot? = point()?.takeIf { line.y - it.y in -STEP..HIGH }

    /** Right beside [hand] on [line], on the side that is nearer to [x]. Null: there is no room on either. */
    private fun next(hand: BuddySpot, x: Float, line: BuddyLedge): Float? =
        listOf(hand.x - BESIDE, hand.x + BESIDE).filter { line.clamp(it) == it }.minByOrNull { abs(it - x) }

    /** Where it can be on [line]: at [x], or right beside a pointer that is there. Null: there is no room for that. */
    private fun beside(x: Float, line: BuddyLedge): Float? {
        val hand = close(line)
        return if (hand == null || abs(x - hand.x) >= BESIDE) x else next(hand, x, line)
    }

    /** The pointer rests on it: it has come to where that was, or somebody has left that there a while ago and wants nothing of it. */
    private fun inTheWay(): Boolean {
        point()
        return found != null || met && now() - restsAt >= PARKED_MS
    }

    /** Goes to right beside the pointer that rests on it, and past that where there is only room on the other side. */
    private suspend fun makeWay() {
        val hand = point() ?: return
        val to = next(hand, x(), line()) ?: throw Gone()
        if (still) { cameAt = now(); put(BuddySpot(to, line().y), BuddyClips.NOW) }
        else walk({ !sent && point() == hand }, past = true) { to }
    }

    // ---- its feet

    private fun x(): Float = _out.value?.at?.x ?: 0f

    /** Whether it stays where it is: for its answer to a touch, or because its menu is open. */
    private fun waitsUp(): Boolean = state.value.act != null || held

    private fun floor(): BuddyLedge = here.work.let { BuddyLedge(it.left, it.right, it.bottom) }

    private fun line(): BuddyLedge = seat?.let(::edge) ?: floor()

    /** What it walks on on top of [w]. Null: it is not wide enough, or there is no room for all of it above that edge. */
    private fun edge(w: DeskWindow): BuddyLedge? {
        val work = here.work
        val edge = BuddyLedge(maxOf(w.box.left, work.left), minOf(w.box.right, work.right), w.box.top)
        return edge.takeIf { it.right - it.left >= WIDE && it.y - work.top >= TALL && work.bottom - it.y >= TALL }
    }

    private fun put(at: BuddySpot, clip: String, mirrored: Boolean = false, low: Float = 0f, runs: Boolean = false) {
        // Its sign has a number on it, which would be back to front.
        be(DeskOut(at, clip, mirrored && state.value.view?.buddy?.mood?.sign == null, low, here.screen, runs))
    }

    /** Stands for [ms], and not where the pointer rests. */
    private suspend fun stand(ms: Long) {
        if (!waitsUp() && inTheWay()) makeWay()
        stay(ms)
    }

    private suspend fun stay(ms: Long) {
        _out.value?.let { put(it.at, BuddyClips.NOW, it.mirrored) }
        pass(ms)
    }

    /** Walks to where [goal] says on what it is on, which may move meanwhile, for as long as [goesOn]. It stops short of the pointer, unless it is to go [past] that. */
    private suspend fun walk(goesOn: () -> Boolean, past: Boolean = false, goal: (BuddyLedge) -> Float) {
        val on = seat?.id
        while (seat?.id == on && goesOn()) {
            if (waitsUp()) { stand(LOOK_MS); continue }
            val line = line()
            val x = x()
            val to = line.clamp(goal(line))
            val far = (if (past) to else short(x, to, line)) - x
            if (abs(far) < STEP) return
            put(BuddySpot(if (far < 0) x - STEP else x + STEP, line.y), BuddyClips.WALK, mirrored = far > 0)
            pass((state.value.sheet?.pace() ?: 0f).toLong().coerceAtLeast(FRAME_MS))
        }
    }

    /** How far it gets from [x] on its way [to]: a little short of the pointer, where that is as low as it is. */
    private fun short(x: Float, to: Float, line: BuddyLedge): Float {
        val hand = close(line) ?: return to
        return if (to < x && x >= hand.x) to.coerceAtLeast(minOf(x, hand.x + BESIDE)) else if (to > x && x <= hand.x) to.coerceAtMost(maxOf(x, hand.x - BESIDE)) else to
    }

    /** Through the air to where [on] and [at] say, which is looked up on the way. Right beside the pointer, where that rests there. */
    private suspend fun land(hump: Float, on: () -> BuddyLedge?, at: (BuddyLedge) -> Float) {
        val first = on() ?: return
        val end = first.clamp(at(first))
        val by = (beside(end, first) ?: end) - end
        leap(hump) { on()?.let { cameAt = now(); BuddySpot(it.clamp(it.clamp(at(it)) + by), it.y) } }
    }

    /** Through the air to where [to] says, which is looked up on the way. Null: there is nothing there any more. */
    private suspend fun leap(hump: Float = HUMP, to: () -> BuddySpot?) {
        val from = _out.value?.at ?: return
        var end = to() ?: return
        // Thrown up over the higher of the two, and from there it falls: as anything does that is thrown.
        fun top() = minOf(from.y, end.y) - hump
        val ms = ((sqrt(from.y - top()) + sqrt(end.y - top())) * PULL).toLong().coerceIn(LEAP_LEAST_MS, LEAP_MOST_MS)
        during(ms) { t ->
            end = to() ?: return@during
            val rises = sqrt(from.y - top())
            val turn = (rises / (rises + sqrt(end.y - top())).coerceAtLeast(0.001f))
            val high = if (t < turn) 1 - (1 - t / turn).let { it * it } else null
            val y = if (high != null) from.y - (from.y - top()) * high else top() + (end.y - top()) * ((t - turn) / (1 - turn).coerceAtLeast(0.001f)).let { it * it }
            put(BuddySpot(from.x + (end.x - from.x) * t, if (t >= 1f) end.y else y), BuddyClips.NOW, mirrored = end.x > from.x + STEP)
        }
    }

    /**
     * Has [frame] draw every part of [ms], from 0 to 1, both of them included, with its feet off the ground. Where the
     * computer stands still for a moment, as while its window is made, it goes on from where it was.
     */
    private suspend fun during(ms: Long, frame: (Float) -> Unit) {
        var at = now()
        var gone = 0L
        air = true
        try {
            while (!falls) {
                val t = (gone / ms.toFloat()).coerceAtMost(1f)
                frame(t)
                if (t >= 1f) return
                pass(FRAME_MS)
                val next = now()
                gone += (next - at).coerceAtMost(LATE_MS)
                at = next
            }
        } finally {
            air = false
        }
    }

    // ---- what is under them

    /**
     * Lets [ms] pass, and looks round meanwhile: every moment while the window it is on moves, and now and then else. On
     * a window it also looks out for the pointer, which costs much less: hardly anybody moves a window without that.
     */
    private suspend fun pass(ms: Long) {
        val until = now() + ms
        while (true) {
            val due = lookedAt + if (seat == null) GLANCE_MS else if (now() - stirredAt < STIRS_MS) FRAME_MS else SEAT_MS
            val peek = if (seat == null) due else peekedAt + HAND_MS
            val wait = minOf(until, due, peek) - now()
            if (wait > 0) delay(wait)
            if (now() >= due || now() >= peek && moved()) see()
            if (falls && !air) fall()
            if (now() >= until) return
        }
    }

    /** Whether the pointer has moved since it last looked round. */
    private fun moved(): Boolean {
        peekedAt = now()
        point()
        return restsAt > lookedAt
    }

    private suspend fun see() {
        val on = seat
        val sight = desktop.look(on?.id)
        lookedAt = now()
        if (sight == null || sight.quiet || here.screen !in sight.screens) throw Gone()
        if (sight.screen == here.screen) { here = sight; other = null } else other = (other?.first ?: now()) to sight
        var x = x()
        if (on != null) {
            passedAt = if (sight.front?.id == on.id) null else passedAt ?: now()
            val next = sight.seat
            if (next == null || edge(next) == null) { seat = null; falls = true; return }
            if (next.box != on.box) { stirredAt = now(); x = next.box.carries(x, on.box) }
            seat = next
        }
        val o = _out.value?.takeIf { !air } ?: return
        val at = line().let { BuddySpot(it.clamp(x), it.y) }
        if (at != o.at) be(o.copy(at = at))
    }

    /** Where [x] on the window's edge is now that it is no longer [was]: moved along with it, and left alone when only one end of it moved. */
    private fun DeskBox.carries(x: Float, was: DeskBox): Float = when {
        right - left == was.right - was.left -> x + left - was.left
        left == was.left || right == was.right -> x
        else -> left + (x - was.left) * (right - left) / (was.right - was.left)
    }

    companion object {
        /** One pixel of its picture here, and how much of that is above the ground at most. */
        const val STEP = 2f
        const val TALL = 31 * STEP

        /** So far to either side of its middle, and so far over its feet, the pointer is on it: on some screens its pixels are a little larger than that. */
        const val BROAD = 40f
        const val HIGH = TALL + 16

        /** Another program has the keyboard for this long before it goes anywhere. */
        const val AWAY_MS = 20_000L

        /** Something has waited for this long. */
        const val WAITED_MS = 60_000L

        /** After so many times for the same it does not come any more rarely. */
        const val RARELY = 4

        /** Sent home, it stays there for this long. */
        const val HOME_MS = 60 * 60_000L

        /** It could not go with its sign: it tries again after this, then after twice that, and so on up to the other. A stroll is put off by that at once. */
        const val LATER_MS = 60_000L
        const val PUT_OFF_MS = 10 * 60_000L

        /** An edge it walks on has to be this long. */
        const val WIDE = 240f

        /** It sits on a window for so long, and up to so much more, and does not go up for less than this. */
        const val SIT_MS = 120_000L
        const val SIT_MORE_MS = 60_000L
        const val WORTH_MS = 45_000L
        const val LONG_MS = 50_000L

        /** Another window, or another screen, is in use for this long before it takes notice. */
        const val OTHER_MS = 4_000L

        /** It rises this far along the lower edge. */
        const val RISE_AT = 88f
        const val RISE_MS = 520L
        const val ROUND_MS = 1_200L

        /** How far from the pointer it stops, and up to where over the lower edge a pointer is low. */
        const val BESIDE = 48f
        const val LOW = 200f

        /** For so long after it has come to a place no press there is meant for it, and by so much the pointer has to come to it. */
        const val MEANT_MS = 600L
        const val NUDGE = 8f

        /** A pointer that has rested on it for this long wants nothing of it. */
        const val PARKED_MS = 5_000L

        /** How high over the higher end of a leap it goes, and how long that takes for each root of a dp up and down. */
        const val HUMP = 40f
        const val PULL = 22f
        const val LEAP_LEAST_MS = 300L
        const val LEAP_MOST_MS = 950L

        /** For so long it plays, and for so long it waits for the pointer to come near again. */
        const val PLAY_MS = 60_000L
        const val BORED_MS = 6_000L
        const val NEAR = 260f

        /** It is this far behind a pointer that moves, and this far from the middle of one that rests: nose to it, and not under it. */
        const val BEHIND = 72f
        const val REACH = 34f
        const val RESTS_MS = 350L

        /** A pointer so far above its feet is above it. */
        const val ABOVE = 120f
        const val GLAD = 16f
        const val JUMP = 44f
        const val JUMP_MS = 420L
        const val JUMP_EVERY_MS = 900L

        /** It closes in on where it wants to be in about this time, and makes way in this. */
        const val LAG_MS = 180f
        const val WAY_MS = 60f
        const val FASTEST = 18f

        /** How often it asks whether something has been used, from when after a press on it, and how far apart two uses are. */
        const val ASK_MS = 100L
        const val PRESS_MS = 700L
        const val SAME_MS = 40L

        /** From one picture to the next, and at most so much of its way goes by in between, however late that is. */
        const val FRAME_MS = 16L
        const val LATE_MS = 48L
        const val TICK_MS = 40L
        const val LOOK_MS = 250L

        /** It looks round this often on the lower edge, and on a window; there it looks for the pointer this often, and round all the time for a moment after the window has moved. */
        const val GLANCE_MS = 500L
        const val SEAT_MS = 250L
        const val HAND_MS = 100L
        const val STIRS_MS = 700L
    }
}
