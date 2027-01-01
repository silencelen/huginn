package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddyState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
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
 * @param ours it is so only because huginn's own window is the one in use. What it has to tell it tells all the same.
 * @param nobody so many milliseconds ago somebody was last there, where nobody is now. Null: somebody is
 * @param before its person has all of huginn's own window before them, whoever has the keyboard, and this is a time to tell them something: that is told in there
 * @param there they are at the screen with that, and not at another one beside it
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
    val ours: Boolean = false,
    val nobody: Long? = null,
    val before: Boolean = false,
    val there: Boolean = before,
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
 * @param peeks no more of it is there than what looks over the lower edge ([BuddyState.peek])
 */
data class DeskOut(val at: BuddySpot, val clip: String, val mirrored: Boolean = false, val low: Float = 0f, val screen: DeskScreen, val runs: Boolean = false, val peeks: Boolean = false) {
    /** Whether [point] is on its picture, or as good as that. */
    fun covers(point: BuddySpot): Boolean = abs(point.x - at.x) <= DeskWalk.BROAD && at.y - point.y in -DeskWalk.STEP..DeskWalk.HIGH - maxOf(low, if (peeks) DeskWalk.EYES else 0f)
}

/**
 * What it tells now, standing [at] that place: [call], and who else waits for a turn after that ([next]).
 *
 * @param paper it holds up a sheet of paper with all of these on it, and its person chooses which of them is told first ([DeskWalk.choose])
 */
data class DeskTells(val call: DeskCall, val next: List<DeskCall>, val at: BuddySpot, val paper: List<DeskCall> = emptyList())

/**
 * What it tells in huginn's window, at its place there: [call], the one for whom it has called last, and who else waits for a turn after that ([next]).
 *
 * @param rang the number of its last call in there, of all it has ever made: with each of them it stirs once more ([BuddyStirs]). 0: it has not called since it came in, as it
 *   had for this out on the desktop, and only holds up its sign
 * @param asked the number of what [call] asks, of all that has been asked here: the same one for as long as nobody would be called for that again, whoever
 *   has asked or called meanwhile
 */
data class DeskInside(val call: DeskCall, val next: List<DeskCall>, val rang: Int, val asked: Int = rang) {
    /** Who else waits, in a few words. Null: nobody. */
    val others: String?
        get() {
            // What is no session has no name, and says all of it in its title.
            val names = next.mapNotNull { it.name.takeIf { name -> name != it.title } }
            return when {
                next.isEmpty() -> null
                next.size <= 2 && names.size == next.size -> names.joinToString(" and ") + if (next.size == 1) " is waiting too" else " are waiting too"
                else -> next.singleOrNull()?.title ?: "${next.size} others are waiting too"
            }
        }
}

/** What a press on it is. */
enum class DeskPress {
    /** Not meant for it: it, or what it tells, has only just come there, or it has come to the pointer and not the pointer to it. */
    NONE,

    /** It is telling something, and somebody wants to see that. */
    CALL,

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
 * What it has to tell ([DeskCalls]) goes before all of that. It climbs up from behind the lower edge at once: first its eyes, and
 * for somebody who waits then all of it, with a hop, and it calls its person. For news it only looks over the edge until that has been read. Asleep it comes
 * all the same, half asleep. Where nobody answers it goes down again until only its eyes are there, and comes up as soon as somebody points
 * at it, or somebody else asks. To whoever comes back after a long time it shows all there is on a sheet of paper.
 *
 * Whoever has all of huginn's window before them is told in there ([inside]), and nobody comes to the desktop for that.
 *
 * Where the pointer rests somebody is about to press what is there. So it comes up, lands and stands right beside that,
 * stops short of it on its way, and does not stay where the pointer has come to rest on it. A press is only for the
 * buddy once the pointer has come to it, and not in its first moment at a place ([meant]).
 *
 * As [BuddyWalk], everything is in dp and in time that passes. It asks how the desktop looks only when it goes and
 * while it is out, more often while the window under it moves.
 *
 * @param refresh has the server asked how it feels: what was heard last may be old while no window shows it
 * @param voice it calls its person
 */
class DeskWalk(
    private val now: () -> Long,
    private val desktop: Desktop,
    private val clock: BuddyClock = BuddyClock(),
    private val chance: () -> Float = { Random.nextFloat() },
    private val refresh: suspend () -> Unit = {},
    private val absence: DeskAbsence = DeskAbsence(now),
    private val voice: () -> Unit = {},
) {
    private enum class Errand { TELL, SIGN, STROLL }

    /** It cannot stay out for another moment. */
    private class Gone : CancellationException("home at once")

    private val _out = MutableStateFlow<DeskOut?>(null)
    val out: StateFlow<DeskOut?> = _out.asStateFlow()

    private val _tells = MutableStateFlow<DeskTells?>(null)
    /** What it tells just now. Null: nothing. */
    val tells: StateFlow<DeskTells?> = _tells.asStateFlow()

    private val _inside = MutableStateFlow<DeskInside?>(null)
    /** What it tells just now in huginn's window. Null: nothing. */
    val inside: StateFlow<DeskInside?> = _inside.asStateFlow()

    private val _telling = MutableStateFlow<Boolean?>(null)
    /** Whether it can tell what there is: it is at that, or on its way (true), or it has looked and cannot come just now (false). Null: there is nothing, or it has not looked yet. */
    val telling: StateFlow<Boolean?> = _telling.asStateFlow()

    /** There are bubbles round it, which would not come along. */
    var held = false

    /** Somebody has the pointer on what it tells. */
    var reads = false

    /** What of the paper it holds up can be read there, by the keys: whoever draws that knows what it has room for. Null: all of it. */
    var drawn: Set<String>? = null

    private var state: StateFlow<BuddyState> = MutableStateFlow(BuddyState())
    private var waiting: StateFlow<Set<String>> = MutableStateFlow(emptySet())
    private var still = false

    /** What there is to tell, when it looks next whether it can, and what goes on while it does. */
    private var calls: DeskCalls? = null
    private var tellAt = 0L
    private var tries = 0
    private lateinit var beside: CoroutineScope
    private var glad = false

    /**
     * For what it has called its person, by the keys: which question that was and what it asks, since when somebody had waited there, and when it
     * called. Nobody may have been there to hear that ([unheard]), and then it calls [again], but no third time. And when it last did for anybody.
     * With each of them goes a number of its own, [asked].
     */
    private class Rang(var nth: Long, var asks: String, var since: Long?, val at: Long, val again: Boolean, val asked: Int) { var unheard = false }
    private val called = HashMap<String, Rang>()
    private var calledAt: Long? = null
    private var asked = 0

    /** How many times it has called in huginn's window. */
    private var rang = 0

    /** When its person was last seen to be back. And that was only something that has bumped into the table: nobody has touched anything since this. */
    private var cameBack: Long? = null
    private var bumped: Long? = null

    /** News that it has shown then, and that is over the next time. */
    private var unseen = emptySet<DeskCall>()

    /** Nobody has answered, and no more than its eyes are there: it is there with those just now, or will be when it comes next. */
    private var lurks = false

    /** It goes down to its eyes, or there is no more of it than those: a press there only fetches it. And there was one, where a pointer may not have come first. */
    private var low = false
        set(value) { if (value && !field) wakes = false; field = value }
    private var wakes = false

    /** What it told last, by its key and since when that waited. Nobody has minded that since then, and it is there for no longer than this. */
    private var toldOf: Pair<String, Long?>? = null
    private var aloneAt = 0L
    private var patience = MINDS_MS

    /** All there is stands on the paper it holds up, and this is what was on that last, by the keys. */
    private var paper = false
    private var laid = emptySet<String>()

    /** When it began to tell what it tells now, and the same for what it tells in huginn's window. */
    private var toldAt = 0L
    private var insideAt = 0L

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
        if (low) wakes = true
        if (!meant(at) || low) return DeskPress.NONE
        // Who presses in the first moment has meant what it told before.
        if (_tells.value != null) return if (now() - toldAt >= MEANT_MS) DeskPress.CALL else DeskPress.NONE
        // It is just coming up with that, or going down again. Nothing of it can be read yet.
        if (_telling.value == true) return DeskPress.NONE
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
    fun sendHome() { sent = true; times = RARELY; homeUntil = now() + HOME_MS; if (_tells.value != null || low) later() }

    /** What it tells is to wait for a while, and then its person is called again. What it has shown of the news has been read. */
    fun later() { read(); calls?.later(); called.clear() }

    /** On the paper it holds up somebody has chosen [key]: that comes next, and after it whoever else asks. */
    fun choose(key: String) { read(key); calls?.first(key); called[key]?.since = calls?.since(key) }

    /** On that there is nothing to choose, and somebody has read it. */
    fun putsAway() = read()

    /** The paper is put away. The news on it have been read there, but for [key] and for what it had no room for: that is still to be told. */
    private fun read(key: String? = null) {
        if (!paper) return
        paper = false
        calls?.laidOut?.value = false
        calls?.told(news().filter { it.key != key })
    }

    /** The news that can be read on the paper it holds up. */
    private fun news(): List<DeskCall> = _tells.value?.paper.orEmpty().filter { !it.asks && drawn?.contains(it.key) != false }

    /** What it tells has got its answer. */
    fun answered() { glad = true }

    /** What a press on what it tells in huginn's window is for. Null: it tells nothing there, or that has come up only a moment ago, and the press was for what was there before. */
    fun pressInside(): DeskCall? = _inside.value?.call?.takeIf { now() - insideAt >= MEANT_MS }

    /**
     * It is not to tell anything any more, and is not at that ([follow] without calls). Where it is to again it begins with all of it, and
     * not with no more than its eyes. Whom it has called for it knows still: nobody is called for the same twice.
     */
    fun hushed() { paper = false; lurks = false }

    /**
     * Lives on the desktop for as long as another program has the keyboard and it may go there. Cancelled, it is at
     * home at once.
     *
     * @param waiting what waits for its person, each by a name of its own
     * @param still nothing moves on this computer: it does not stroll, and what waits it shows standing at its place
     * @param calls what it has to tell, for which it goes at once
     */
    suspend fun follow(state: StateFlow<BuddyState>, waiting: StateFlow<Set<String>>, still: Boolean = false, calls: DeskCalls? = null) {
        this.state = state
        this.waiting = waiting
        this.still = still
        this.calls = calls
        tellAt = 0
        tries = 0
        if (clock.nextAt == null) clock.nextAt = now() + rest()
        // While its person was in huginn's window nothing waited for them unseen, and now they are here.
        since.clear()
        laterAt = 0
        refused = 0
        try {
            coroutineScope {
                beside = this
                launch { waiting.collect { note(it) } }
                withTimeoutOrNull(AWAY_MS) { if (calls == null) delay(AWAY_MS) else calls.turns.first { it.isNotEmpty() } }
                while (true) {
                    val errand = due()
                    val walks = clock.nextAt ?: now()
                    // Also when it is cut off: it does not start over each time its person turns away again.
                    if (errand != Errand.TELL) clock.nextAt = now() + rest()
                    coroutineScope {
                        val outing = launch { trip(errand) }
                        val end = launch { lost(); outing.cancel() }
                        outing.join()
                        end.cancel()
                    }
                    atHome()
                    // Whoever has much to tell goes for its walks all the same, only not right after that.
                    clock.nextAt = if (errand == Errand.TELL) maxOf(walks, now() + PUT_OFF_MS) else now() + rest()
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
        _tells.value = null
        _telling.value = null
        _out.value = null
        held = false
        reads = false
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

    /** What it is to tell now. */
    private fun told(): DeskCall? = calls?.due()?.firstOrNull()

    /** How it looks there now. Whoever has been away for long is called again, and shown all of it. After a short while it is as it was. */
    private suspend fun looks(seat: Long?): DeskSight? {
        val sight = desktop.look(seat)
        if (sight == null) { absence.blind(); return null }
        val nobody = sight.nobody ?: bumped?.let { at -> desktop.idle()?.takeIf { now() - it <= at } }
        if (nobody == null) {
            bumped = null
            if (absence.gone.value) cameBack = now()
        }
        if (absence.saw(nobody, film = nobody == null && sight.quiet && !sight.ours)) { called.clear(); lurks = false }
        // After some minutes they have not heard what it called for since they had gone.
        absence.wentAt?.let { went -> for (it in called.values) if (it.at > went && !it.again) it.unheard = true }
        return if (nobody == sight.nobody) sight else sight.copy(quiet = true, ours = false, nobody = nobody)
    }

    /**
     * [news] that nobody can have seen is not over: nothing has been touched since somebody seemed to be back. It goes home with that until somebody
     * is. That is so once for each of them, as it comes again only when something has been touched.
     */
    private suspend fun unlessUnseen(news: List<DeskCall>) {
        val back = cameBack ?: return
        if (desktop.idle()?.let { now() - it <= back } != true) return
        val first = news - unseen
        if (first.isEmpty()) return
        calls?.told(news - first.toSet())
        unseen = unseen.intersect(calls?.each().orEmpty().toSet()) + first
        bumped = back
        throw Gone()
    }

    /** Whether it can: also asleep, and where its server does not answer just now. Not from a trip or a journey, nor while somebody wants it to be quiet. */
    private fun BuddyState.speaks(): Boolean = view?.let { it.buddy != null && it.hush == null && it.outing?.isOut != true } == true && !travels && opening == null && sheet?.steps(BuddyClips.NOW).orEmpty().isNotEmpty()

    /** Waits until there is something to go out for, and nothing against it. */
    private suspend fun due(): Errand {
        var last: List<DeskCall>? = null
        while (true) {
            val names = waiting.value
            val told = calls?.due().orEmpty()
            if (told != last) { last = told; tellAt = 0; tries = 0 }
            keepsPaper()
            if (told.isEmpty()) { _telling.value = null; lurks = false }
            else if (homeUntil > now()) _telling.value = false
            else if (tellAt <= now()) {
                if (may(Errand.TELL)) { _telling.value = true; return Errand.TELL }
                _telling.value = false
                tellAt = now() + (TELL_AGAIN_MS shl tries++.coerceAtMost(2))
                continue
            }
            val signAt = signAt()
            val at = minOf(
                signAt ?: Long.MAX_VALUE, if (still || state.value.available == false) Long.MAX_VALUE else maxOf(clock.nextAt ?: now(), homeUntil),
                if (told.isEmpty()) Long.MAX_VALUE else maxOf(tellAt, homeUntil),
            )
            if (at > now()) {
                val news = merge(waiting.filter { it != names }, calls?.turns?.filter { it != told } ?: emptyFlow())
                // Whoever comes back is told at once. Whether anything has been used there is asked much more easily than how it looks.
                val empty = told.isNotEmpty() && homeUntil <= now() && absence.gone.value
                val until = if (empty) minOf(at, now() + BACK_MS) else at
                if (until == Long.MAX_VALUE) news.first() else withTimeoutOrNull(until - now()) { news.first() }
                if (empty && (desktop.idle() ?: Long.MAX_VALUE) < BACK_MS) tellAt = minOf(tellAt, now())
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
        val sight = looks(null) ?: return false
        if (sight.quiet && !(errand == Errand.TELL && sight.ours)) return false
        if (errand == Errand.TELL) {
            // It could go, and is about to: until it knows how it is nobody else has to say it.
            _telling.value = null
            // Nobody who waits is to wait for that as well: what is new of it is there with its next picture.
            val asked = beside.launch { refresh() }
            withTimeoutOrNull(if (state.value.speaks()) ASKED_MS else ASKED_LONG_MS) { asked.join() }
            return state.value.speaks()
        }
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
        here = looks(null)?.takeIf { !it.quiet || first == Errand.TELL && it.ours } ?: return
        lookedAt = now()
        glad = false
        if (first == Errand.TELL) return if (here.before) tellInside() else tell()
        if (still) return post()
        val door = here.door
        if (door == null) rise() else { put(door, BuddyClips.NOW); land(HUMP, ::floor) { door.x } }
        if (first == Errand.SIGN) show() else stroll()
        if (first == Errand.STROLL && !sent && signDue()) show()
        while (waitsUp()) stand(LOOK_MS)
        if (sent || told() == null || !state.value.speaks()) return leave()
        if (seat != null) down { !sent }
        tell()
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
        during(RISE_MS) { t -> _out.value = was.copy(clip = BuddyClips.NOW, low = maxOf(was.low, t * t * TALL)) }
    }

    private suspend fun leave() {
        while (waitsUp()) stand(LOOK_MS)
        val walks = { !sent && !strayed() && state.value.legs().isNotEmpty() && told() == null }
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

    // ---- with something to tell

    /**
     * Tells it at its place in huginn's window, for as long as its person has all of that before them: whoever asks until that is over, and news until it has been read.
     * It stays for a moment without that as well: somebody may only have a look at something else.
     */
    private suspend fun tellInside() {
        _telling.value = true
        var seenAt = now()
        var of: DeskCall? = null
        var left = 0L
        var mine = 0
        var last: String? = null
        try {
            while (!sent && state.value.speaks()) {
                // Whoever it runs for is the one it names, however long somebody else has waited by then.
                val stirs = rings()?.also { last = it.key } != null
                val all = calls?.due().orEmpty().let { due -> due.sortedByDescending { it.asks && it.key == last } }
                val call = all.firstOrNull() ?: return
                val news = newsOf(call)
                val begins = call != of
                if (begins) { if (call.key != of?.key || call.title != of?.title) insideAt = now(); of = call; left = readsFor(call) }
                if (!call.asks && left <= 0) { unlessUnseen(news); absence.told(); calls?.told(news); continue }
                // News stirs it as well, but it makes no sound for that.
                if (stirs || begins && !call.asks) mine = ++rang
                if (call.asks) absence.told()
                _inside.value = DeskInside(call, all.drop(1).filter { it.asks }, mine, called[call.key]?.asked ?: 0)
                delay(LOOK_MS)
                if (now() - lookedAt >= GLANCE_MS) { here = looks(null) ?: return; lookedAt = now() }
                // Whoever is at another screen has not read it yet: it stays until they are here.
                if (here.before) { seenAt = now(); if (!reads && here.there) left -= LOOK_MS } else if (now() - seenAt >= OTHER_MS) return
            }
        } finally {
            _inside.value = null
            reads = false
        }
    }

    /** News stays for so long at least. */
    private fun readsFor(call: DeskCall): Long = READS_MS + (call.title.length + call.words.length) * LETTER_MS + if (call.answers.isEmpty()) 0 else CHOOSES_MS

    /** All the news that is in [call]. */
    private fun newsOf(call: DeskCall): List<DeskCall> = if (call.of == listOf(call.key)) listOf(call) else calls?.each().orEmpty().filter { !it.asks && it.key in call.of }

    /** Tells all there is, one after the other, and goes down again where it is. */
    private suspend fun tell() {
        _telling.value = true
        try {
            patience = MINDS_MS
            while (!sent && !here.before && state.value.speaks()) {
                val first = told() ?: break
                calls?.laidOut?.value = lays()
                if (strayed()) {
                    sink()
                    here = other?.second ?: here
                    feltAt = -1
                    other = null
                    _out.value = null
                    if (here.before) break
                }
                // Somebody asks who has not asked before, or nobody does any more: then there is nothing to keep quiet about.
                if (fresh() || !first.asks) lurks = false
                low = lurks
                if (_out.value == null) { climb(slowly = state.value.asleep, briefly = lurks || !first.asks && !lays()); aloneAt = now() }
                if (lurks) { waits(); continue }
                // Whoever has brought up huginn's window meanwhile hears it in there.
                if (here.before) break
                // Only now: a computer that wakes hears of one thing a moment after the other.
                val call = told() ?: break
                paper = lays()
                if (paper) { absence.told(); laid = keysOf(calls?.each()) }
                calls?.laidOut?.value = paper
                rings()
                if (call.asks || paper) hop()
                if (paper) holds() else tell(call)
                if (glad) { glad = false; if (!still && !sent && !state.value.asleep) jump(GLAD) }
                low = lurks
                if (lurks) { if (!still) sink(); climb(slowly = state.value.asleep, briefly = true) }
                else if (told() != null) stays(BETWEEN_MS)
            }
            if (told() == null) { paper = false; lurks = false }
        } finally { low = false; calls?.laidOut?.value = false }
        if (!still) sink()
    }

    /** Whether all there is goes on a paper: for whoever is back after a long time, and again where it had to leave that for a while. Not for one thing alone. */
    private fun lays(): Boolean = (paper || absence.back) && calls?.each().orEmpty().size > 1

    /** The paper is for whoever has been away: it does not stay for one thing alone, nor for others than were on it. */
    private fun keepsPaper() { if (paper) keysOf(calls?.each()).let { all -> paper = all.size > 1 && all.any { it in laid } } }
    private fun keysOf(all: List<DeskCall>?): Set<String> = all.orEmpty().mapTo(HashSet()) { it.key }

    /** Whether somebody asks for whom it has not called its person. */
    private fun fresh(): Boolean = calls?.due().orEmpty().any(::isNew)

    /**
     * Whether it has not called for what [call] asks. It is the same question for as long as it says the same but for the numbers in it, as where a
     * clock goes on, and where only now somebody could read it. Another one of a session that has waited all the time has to wait until a minute
     * after the last call: some questions read another way each time.
     */
    private fun isNew(call: DeskCall): Boolean {
        if (!call.asks) return false
        val was = called[call.key] ?: return true
        val since = calls?.since(call.key) ?: return false
        if (was.unheard) return true
        val asks = asks(call)
        if (was.nth != call.nth && (was.since != since || was.asks != asks)) return was.since != since || now() - was.at >= ONCE_MS
        was.nth = call.nth
        was.asks = asks
        was.since = since
        return false
    }

    /** What [call] asks, but for the numbers in it. */
    private fun asks(call: DeskCall): String = (listOf(call.words, call.about) + call.answers.map { it.words }).joinToString("\n").filterNot { it.isDigit() }

    /** It calls its person for whoever asks: for each of them once, and once for all who ask within a few seconds. Says for whom it has called just now. */
    private fun rings(): DeskCall? {
        val fresh = calls?.due().orEmpty().filter(::isNew)
        val calls = fresh.isNotEmpty() && calledAt?.let { now() - it < CALLS_MS } != true
        if (calls) { calledAt = now(); voice() }
        if (fresh.isNotEmpty()) { aloneAt = now(); patience = MINDS_MS }
        for (it in fresh) called[it.key] = Rang(it.nth, asks(it), this.calls?.since(it.key), now(), again = called[it.key]?.unheard == true, ++asked)
        return fresh.firstOrNull()?.takeIf { calls }
    }

    /** Only its eyes are there, and somebody still waits: until somebody points at it for a moment, or there is something new. */
    private suspend fun waits() {
        var since: Long? = null
        while (!sent && !here.before && !strayed() && state.value.speaks() && !fresh() && told()?.asks == true) {
            keepsPaper()
            point()
            since = if (met && !waitsUp()) since ?: now() else null
            if (wakes || since != null && now() - since >= POINTS_MS) { lurks = false; aloneAt = now(); patience = AGAIN_MS; return }
            stays(HAND_MS)
        }
    }

    /** Whether nobody has minded what it tells for long enough. Whoever reads so many [letters] of it may be at that for a while. */
    private fun alone(letters: Int): Boolean {
        if (reads || waitsUp()) aloneAt = now()
        return now() - aloneAt >= patience + letters * LETTER_MS
    }

    /** Up from behind the lower edge at its side. Awake it looks over that first, and not for long where that is all there is to come. */
    private suspend fun climb(slowly: Boolean, briefly: Boolean) {
        val line = floor()
        val side = line.clamp(if (here.clockLeft) line.left + RISE_AT else line.right - RISE_AT)
        val at = BuddySpot(beside(side, line) ?: side, line.y)
        cameAt = now()
        val looks = state.value.peek?.steps(BuddyClips.NOW).orEmpty().isNotEmpty()
        if (still) return put(at, BuddyClips.NOW, low = if (lurks && !looks) EYES else 0f, peeks = briefly && looks)
        // Half asleep all of it comes at once, if any of it has to be there for longer.
        val peeks = looks && (briefly || !slowly)
        val end = if (peeks || slowly && !briefly) 0f else EYES
        during(if (slowly) WAKES_MS else PEEKS_MS) { t -> cameAt = now(); put(at, BuddyClips.NOW, low = end + (1 - t) * (1 - t) * (TALL - end), peeks = peeks) }
        if (!slowly) stays(if (briefly) BETWEEN_MS else EYES_MS)
    }

    /** All of it, where it has only looked over the edge until now. */
    private suspend fun hop() {
        val o = _out.value ?: return
        if (!o.peeks && o.low == 0f) return
        aloneAt = now()
        val sleeps = state.value.asleep
        if (still) put(o.at, BuddyClips.NOW)
        else {
            during(if (sleeps) WAKES_MS else STEPS_UP_MS) { t -> put(o.at, BuddyClips.NOW, low = (1 - t) * EYES) }
            if (!sleeps) jump(HOP)
        }
        // Whoever has pressed on its eyes, and once more because nothing seemed to come of that, has not seen what it tells.
        cameAt = now()
    }

    /** Until that is over, or for news until it has been read. What it tells stands beside it, so it stays where it is. */
    private suspend fun tell(call: DeskCall) {
        var left = readsFor(call)
        val of = call.key to calls?.since(call.key)
        val news = newsOf(call)
        if (toldOf != of) { toldOf = of; aloneAt = now(); patience = MINDS_MS }
        try {
            while (!sent && !here.before && !strayed() && state.value.speaks()) {
                val all = calls?.due().orEmpty()
                if (all.firstOrNull() != call) return
                if (left <= 0) { unlessUnseen(news); absence.told(); calls?.told(news); return }
                if (fresh()) rings()
                if (call.asks && alone(call.about.length + call.words.length)) { lurks = true; return }
                says(DeskTells(call, all.drop(1).filter { it.asks }, _out.value?.at ?: return))
                // They have begun with one of them, and go on like that. News is no beginning: more may come right after it.
                if (call.asks) absence.told()
                stays(LOOK_MS)
                if (!call.asks && !reads && !waitsUp()) left -= LOOK_MS
            }
        } finally {
            _tells.value = null
            reads = false
        }
    }

    private fun says(it: DeskTells) {
        if (_tells.value == null) toldAt = now()
        _tells.value = it
    }

    /** Holds up the paper with all there is, until somebody has chosen from it, or where nobody asks anything until it has been read. */
    private suspend fun holds() {
        aloneAt = now()
        try {
            while (paper && !sent && !here.before && !strayed() && state.value.speaks()) {
                val all = calls?.each().orEmpty()
                if (all.isEmpty()) return
                if (fresh()) rings()
                if (alone(all.sumOf { it.words.length })) {
                    lurks = all.any { it.asks }
                    if (!lurks) { unlessUnseen(news()); read() }
                    return
                }
                laid = keysOf(all)
                says(DeskTells(all.first(), all.drop(1), _out.value?.at ?: return, paper = all))
                stays(LOOK_MS)
            }
        } finally {
            _tells.value = null
            reads = false
            drawn = null
        }
    }

    /** As it is for [ms], also where the pointer rests. */
    private suspend fun stays(ms: Long) {
        _out.value?.let { if (it.clip != BuddyClips.NOW) be(it.copy(clip = BuddyClips.NOW, runs = false)) }
        pass(ms)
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

    private fun goesOn(): Boolean = !sent && signs() && told() == null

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

    private fun strolling(): Boolean = state.value.let { it.well() && (it.strolls() || signs()) } && !signDue() && told() == null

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
        while (!sent && !strayed() && state.value.well() && !signDue() && told() == null) {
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

    /** Whether it stays where it is: for its answer to a touch, or because there are bubbles round it. */
    private fun waitsUp(): Boolean = state.value.act != null || held

    private fun floor(): BuddyLedge = here.work.let { BuddyLedge(it.left, it.right, it.bottom) }

    private fun line(): BuddyLedge = seat?.let(::edge) ?: floor()

    /** What it walks on on top of [w]. Null: it is not wide enough, or there is no room for all of it above that edge. */
    private fun edge(w: DeskWindow): BuddyLedge? {
        val work = here.work
        val edge = BuddyLedge(maxOf(w.box.left, work.left), minOf(w.box.right, work.right), w.box.top)
        return edge.takeIf { it.right - it.left >= WIDE && it.y - work.top >= TALL && work.bottom - it.y >= TALL }
    }

    private fun put(at: BuddySpot, clip: String, mirrored: Boolean = false, low: Float = 0f, runs: Boolean = false, peeks: Boolean = false) {
        // Its sign has a number on it, which would be back to front.
        be(DeskOut(at, clip, mirrored && state.value.view?.buddy?.mood?.sign == null, low, here.screen, runs, peeks))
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
        val sight = looks(on?.id)
        lookedAt = now()
        if (sight == null || sight.quiet && !(sight.ours && _telling.value == true) || here.screen !in sight.screens) throw Gone()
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

        /** It could not go and tell something, and looks again after this, then after twice that and four times that. */
        const val TELL_AGAIN_MS = 5_000L

        /** The server has this long to say how it feels before it goes to tell something, and longer where nobody has asked that yet. */
        const val ASKED_MS = 600L
        const val ASKED_LONG_MS = 3_000L

        /** It looks over the edge within this, and for so long before all of it comes, with a hop so high. No more than its eyes are there while so much of it is behind the edge. */
        const val PEEKS_MS = 420L
        const val EYES_MS = 900L
        const val STEPS_UP_MS = 130L
        const val HOP = 32f
        const val EYES = 17 * STEP

        /** Half asleep it takes this long. And so long is it from one thing to the next. */
        const val WAKES_MS = 1_200L
        const val BETWEEN_MS = 350L

        /** News stays for this long, so much longer for each letter, and for this if there is something to choose. */
        const val READS_MS = 4_000L
        const val LETTER_MS = 60L
        const val CHOOSES_MS = 16_000L

        /** Where nobody minds what it tells for this long, only its eyes stay there. Somebody has to point at those for so long, and then it stays up for this. */
        const val MINDS_MS = 60_000L
        const val POINTS_MS = 200L
        const val AGAIN_MS = 20_000L

        /** It calls once for all who ask within this. */
        const val CALLS_MS = 5_000L

        /** And for one session once in this at most, for as long as that waits. */
        const val ONCE_MS = 60_000L

        /** So often it asks whether somebody is back. */
        const val BACK_MS = 3_000L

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
