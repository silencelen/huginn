package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddyState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * The buddy in the garden, or in a room: its feet on column [x] and row [y] of the picture, playing [clip].
 *
 * @param carries the work, or the thing, it has over its head
 * @param inside it is in a house, where nobody sees it
 * @param up it is so many pixels over that row: it hops, or climbs
 * @param pack it is on its way to where it goes on a trip, or home from there or from a journey: with all it needs for that over its shoulder
 * @param leg the stretch it is on of a way that it goes along by itself ([GardenWay]), counted from 0. Null: it is on none.
 * @param ladder the one it is on, or has come up: there row [y] is the one its feet are in as well, though that is no grass. Null: it is on the ground.
 */
data class GardenSpot(
    val x: Int, val y: Int, val clip: String = BuddyClips.NOW, val mirrored: Boolean = false, val carries: String? = null, val inside: Boolean = false, val up: Int = 0,
    val pack: Boolean = false, val leg: Int? = null, val ladder: GardenLadder? = null,
)

/** What the buddy is to put on, by the server's word for that, and [at] what place it does. Null: it takes off what it wears. */
data class GardenDressing(val piece: String?, val at: Pair<Int, Int>)

/**
 * Something new to be taken to where it belongs: a work in at the door of its [house], or a thing that is put down in the
 * open ([house] is null).
 *
 * @param to the last row of that door, or the pixel its foot goes to
 */
data class GardenErrand(val what: String, val house: String?, val to: Pair<Int, Int>)

/** The time of what it gets up to by itself ([GardenScene]): so many [ms] after the beginning of its way. [its]: the buddy is at that, and not found at it just now, nor somewhere else. */
data class GardenTime(val ms: Long, val its: Boolean)

/** They have come upon it at what it gets up to by itself, for the time number [seq] of that: it goes this [way] once, and is at it again from [rest] on. */
class GardenFinding(val seq: Long, val way: List<GardenStretch>, val rest: Long)

/** It leaves for its trip number [seq], and goes on foot [to] a column that is far away. */
data class GardenGoing(val seq: Long, val to: Int)

/**
 * What the buddy can stand on.
 *
 * @param stand where it is before it has gone anywhere
 * @param across the columns it goes along, and [down] the rows it does that on
 * @param stops the columns it stays at, where it has places of its own: the rugs of a room, or what it is busy with on a trip. None: anywhere.
 * @param right whether it looks to the right as it stands there. Null: that is all the same.
 * @param away this is out there on a trip: nobody comes home here, however early it hears that it does
 * @param way where it goes along by itself from there, and back, over and over. None: it stays.
 * @param ladder the one that leads up to [stand], which is the one place it has then ([stops]). Null: that is on the grass.
 * @param still where nothing moves it is as far on that way, so many milliseconds after its beginning. Null: where that begins.
 * @param door [stand] is before a door, and it is in there: whoever sees it on its way there sees it go in. As this is over it comes out
 *   again by the same door.
 */
data class GardenGround(
    val stand: Pair<Int, Int>, val across: IntRange, val down: IntRange, val stops: List<Int> = emptyList(), val right: Boolean? = null, val away: Boolean = false, val way: List<GardenStretch> = emptyList(),
    val ladder: GardenLadder? = null, val door: Boolean = false, val still: Long? = null,
) {
    /** Whether column [x] is one it can be at here, for a while. */
    internal fun has(x: Int): Boolean = x == stand.first || x in across.first - GardenStroll.BODY..across.last + GardenStroll.BODY

    /** Where it goes on the grass to be at its place: there, or to the foot of the ladder to that, or before the door. */
    internal val foot: Pair<Int, Int> get() = ladder?.foot ?: if (door) stand.first to down.first else stand
}

/**
 * The buddy's way along the garden: it comes along with somebody who goes for a walk there.
 *
 * It goes where they look, and once it is there it potters about: a few steps, a rest, a few steps. Out of sight it
 * is as quick as it likes, so that it is never far behind: it comes in at the edge it would have come from. In a
 * room it goes from one rug to the next, and to and fro on one while there is music. It has a place it likes best: while
 * they look there it goes back to it, and stays for as long as it is busy there with something of its own. At night, when
 * it is up with them, it has a light and goes further. Asleep it is at that place: when night falls and it is somewhere
 * else, it is there as soon as nobody sees it go. And what is new it takes to where that belongs first, wherever they
 * look. Before all of that it says goodbye to the one it is the child of ([GardenHandover]), has its party when it has
 * grown and the cake for the day they met ([GardenParty]), and lights its lanterns on the longest night ([GardenLights]),
 * once somebody sees that. For a trip it leaves on foot, to the right, where the other lands are, and from there or from a
 * journey it comes home in at the right end of what they see. Out there it can have a way of its own ([GardenWay]), which it
 * goes along to its end whatever comes between. And whenever somebody plays with it ([GardenGame]) it does that.
 *
 * Where it builds something at home it is at that and nowhere else, as out there; but a way along that it leaves wherever it is. So it is with
 * what it gets up to by itself; and whoever comes upon it at that is noticed first ([GardenFinding]).
 * Is its place up a ladder ([GardenLadder]), it goes to the foot of that and climbs, a rung at a time, and looks after each of them
 * whether there is something else to do. For whatever that is it comes down the same way first.
 *
 * All of it is in the picture's own pixels and in time that passes, as [BuddyWalk] is, and one pixel at a time.
 */
class GardenStroll(private val now: () -> Long, private val chance: () -> Float = { Random.nextFloat() }) {
    private val _at = MutableStateFlow<GardenSpot?>(null)
    val at: StateFlow<GardenSpot?> = _at.asStateFlow()

    /** The columns that can be seen just now, by somebody who goes along. */
    var looks: () -> IntRange = { IntRange.EMPTY }
    private val view: IntRange get() = looks()

    /** Whether the grass they look at is there to be seen: a card can lie over it. */
    var clear: () -> Boolean = { true }

    /** Whether it is busy at the place it likes best, or sits there with somebody: it does not leave that while they look there. */
    var sits: () -> Boolean = { false }

    /** Whether it takes a nap: it comes along with them all the same, and lies wherever that is until they go on. */
    var naps: () -> Boolean = { false }

    /** Whether it is up at night and out for a walk with its light. */
    var walks: () -> Boolean = { false }

    /** Whether a tune is heard in the room just now. */
    var music: () -> Boolean = { false }
    private var side = 1

    /** What it is to take to where it belongs next. Null: nothing. */
    var errand: () -> GardenErrand? = { null }

    /** It is there with that, and has put it where it belongs. */
    var delivered: (GardenErrand) -> Unit = {}

    /** What somebody would like it to put on, or take off, at its washing line. Null: nothing. */
    var dressing: () -> GardenDressing? = { null }

    /** It is there, and hops into that now. */
    var dresses: (GardenDressing) -> Unit = {}

    /** The one it is the child of, which climbs to its nest now. Null: it sits up there already, or it is no time for that. */
    var leaving: () -> GardenLeaving? = { null }

    /** The elder of this generation has climbed to its nest. */
    var climbed: (Int) -> Unit = {}

    /** Something has come between before it had, or before the buddy had grown: all is as it was, and waits to begin again. */
    var stopped: () -> Unit = {}

    /** That goodbye, while it goes on. */
    private val _goodbye = MutableStateFlow<GardenHandover.Moment?>(null)
    val goodbye: StateFlow<GardenHandover.Moment?> = _goodbye.asStateFlow()

    /** The party there is now. Null: there is none, or it is no time for that. */
    var party: () -> GardenPartying? = { null }

    /** They have seen it grow, or have had the cake. */
    var partied: (GardenPartying) -> Unit = {}

    /** That party, while it goes on. */
    private val _feast = MutableStateFlow<GardenParty.Moment?>(null)
    val feast: StateFlow<GardenParty.Moment?> = _feast.asStateFlow()

    /** Whether they listen to what an old one tells. Not so whoever begins to read of something else meanwhile. */
    var attends: () -> Boolean = { true }

    /** The column in the middle of all who are at that. */
    var feastAt: Int? = null
        private set

    /** The lanterns that wait for it now, where it is the longest night. */
    var lighting: () -> GardenLighting? = { null }

    /** All of them are lit. */
    var lit: () -> Unit = {}

    /** That, while it goes on. */
    private val _lights = MutableStateFlow<GardenLights.Moment?>(null)
    val lights: StateFlow<GardenLights.Moment?> = _lights.asStateFlow()

    /** The column in the middle of those. */
    var lightsAt: Int? = null
        private set

    /** The rockets that wait for it now. */
    var rocketing: () -> GardenRocketing? = { null }

    /** The last of them is out. */
    var fired: (GardenRocketing) -> Unit = {}

    /** That, while it goes on. */
    private val _rockets = MutableStateFlow<GardenLaunch.Moment?>(null)
    val rockets: StateFlow<GardenLaunch.Moment?> = _rockets.asStateFlow()

    /** The column in the middle of all there is to be seen of those. */
    var rocketsAt: Int? = null
        private set

    /** Somebody has come upon it at what it gets up to by itself, and it has not noticed them yet. Null: nobody has, or it has. */
    var finds: () -> GardenFinding? = { null }

    /** It has noticed them, the time number so many of that. */
    var found: (Long) -> Unit = {}

    /** The time that has, while it goes on. */
    private val _time = MutableStateFlow(GardenTime(0, its = false))
    val time: StateFlow<GardenTime> = _time.asStateFlow()

    /** It has noticed them just now, for as long as it shows that. */
    private val _noticed = MutableStateFlow(false)
    val noticed: StateFlow<Boolean> = _noticed.asStateFlow()

    /** What somebody plays with it, while they do. */
    private val _play = MutableStateFlow<GardenGame.Moment?>(null)
    val play: StateFlow<GardenGame.Moment?> = _play.asStateFlow()

    /** It has been played. */
    var played: (GardenPlayed) -> Unit = {}

    /** Whether all that it brings from a journey can be seen. Until then it is not there yet. */
    var brings: () -> Boolean = { true }

    /** The trip it leaves for now. Null: it stays, or it is no time for that. */
    var going: () -> GardenGoing? = { null }

    /** It has gone, before the eyes of somebody. */
    var gone: (GardenGoing) -> Unit = {}

    /** Whether it can be seen coming home from there now, and it has. */
    var homes: () -> Boolean = { false }
    var came: () -> Unit = {}

    /** It has been on a journey, and is on its way in. */
    private var travelled = false
    private var coming = false

    /** It is on its way home from a trip: before their eyes, or out of sight until they are home as well. */
    private var homeward = false

    /** The trip it has left for before their eyes, when something has come between with its garden behind it: it goes on from there. */
    private var outward: GardenGoing? = null

    /** They look at it still, or will in a moment, in a window of another size. */
    private var watched = true

    /** So long was that way as it set off: whatever comes between, on the rest of it it is no slower. 0: it has not set off yet. */
    private var whole = 0

    /** It takes something to where that belongs: from when it holds that up until it has gone aside from there again. */
    private val _takes = MutableStateFlow(false)
    val takes: StateFlow<Boolean> = _takes.asStateFlow()

    /** Nobody can go to it: it is on its way home, and has gone out of their sight. */
    val unseen: Boolean get() = homeward && _at.value?.inside == true

    /** It is on its way from home to where it goes on a trip, or from there home, before the eyes of somebody. */
    private val _sets = MutableStateFlow(false)
    val sets: StateFlow<Boolean> = _sets.asStateFlow()

    /** They are back, and so is it, in a moment: behind the right end of what they see. */
    fun comesHome(ground: GardenGround) {
        travelled = false
        homeward = false
        coming = true
        _at.value = GardenSpot(edge(), ground.foot.second, inside = true)
    }

    /** ⚠ However far that is from where it goes about: in a wide window it would be there all at once in the middle of the meadow. */
    private fun edge() = view.last + BODY

    /** It is about to come home before their eyes, and is not here yet. */
    val comes: Boolean get() = coming

    /** They look at something else from now on, or at nothing: what they have seen of its leaving by then is that it has left, and what they have played with it by then is what they have. */
    fun letsGo() { watched = false; leaves(); playing.value?.let { tells(it) } }
    private fun leaves(): Boolean = outward?.let { outward = null; gone(it) } != null

    /** It is before their eyes. */
    private fun shown(): Boolean = _at.value.let { it != null && !it.inside && it.x in view }

    /** Puts it where it is when nobody has gone anywhere, or right where they look when that is somewhere else, unless it [stays] at its place. */
    fun put(ground: GardenGround, stays: Boolean = false) {
        val (x, y) = ground.stand
        val seen = view
        coming = false
        homeward = false
        riding = null
        _at.value = GardenSpot(if (stays || ground.stops.isEmpty() && (seen.isEmpty() || x in seen)) x else ground.near(middle()), y)
            .let { it.copy(mirrored = it.x == x && ground.right == true, leg = if (ground.way.isEmpty() || it.x != x) null else 0, ladder = ground.ladder, inside = ground.door && it.x == x) }
        if (ground.door) within = ground.stand
        val poses = ground.still?.takeIf { ground.way.isNotEmpty() && _at.value?.let { it.x to it.y } == ground.stand }
        if (poses != null) _at.value = GardenWay(ground.way, ground.right == true).at(poses).let { it.copy(mirrored = it.mirrored && turns()) }
        goesAt(poses ?: 0, its = poses != null)
    }

    /**
     * The same where nothing moves: it is somewhere else only when they look and it is not there, and it is in no place that
     * is not one of these.
     *
     * @param pauses they look away for a while, or for hours: on its long way out there, or home, it goes on after that from where it is.
     *   What it has begun at home by then it is at.
     */
    fun keepUp(ground: GardenGround, stays: Boolean = false, pauses: Boolean = false) {
        val seen = view
        watched = false
        val left = leaves()
        // Out on its way it goes on by the clock, and nobody sees it meanwhile.
        if (pauses && riding != null && !stays && playing.value == null) return
        val was = _at.value?.leg != null || isWithin && !pauses
        // Whatever was played with it is over.
        if (playing.value != null) stopsPlaying() else if (!unseen) putDown()
        if (was || ground.way.isNotEmpty() || ground.door) return put(ground, stays)
        if (pauses && !stays && !coming && shown() && (left || homeward || isDue(ground))) return
        if (coming || _at.value.let { it == null || !seen.isEmpty() && it.x !in seen || !ground.has(it.x) || it.strays(ground, pauses) }) put(ground, stays)
    }

    /** It is not where it does something on this [ground], or is up a ladder that does not lead there. Nobody sees it on its way from here. */
    private fun GardenSpot.strays(ground: GardenGround, pauses: Boolean): Boolean =
        ladder != ground.ladder || ground.right != null && ground.stops.isNotEmpty() && !(pauses && ground.away) && x to y != ground.stand

    /** Nothing in its hands, out of doors, and with its feet on the ground, or on its ladder. */
    private fun putDown() { _at.value = _at.value?.copy(carries = null, inside = false, up = 0, pack = false, leg = null) }

    /** It comes out of its egg, which lies there, and looks round before it goes anywhere. */
    fun hatched(at: Pair<Int, Int>) {
        _at.value = GardenSpot(at.first, at.second)
        standsUntil = now() + FIRST_LOOK_MS
    }

    private var standsUntil = 0L

    /** Whether there is somebody it listens to: it stays where it is for as long as that. */
    var listens: () -> Boolean = { false }

    /** Somebody's hand is on it: it stands still, or it would be gone from under that before it is picked up. */
    var held = false

    /** Lives in [ground] until cancelled. [state] says whether it sleeps, and whether it is busy with somebody's hand. */
    suspend fun live(state: StateFlow<BuddyState>, ground: GardenGround) {
        // How the last one has ended is known before the next begins.
        one.withLock {
            turns = { state.value.canTurn() }
            watched = true
            // Others may have seen it come home since they last looked, or that is long ago. Before their eyes it goes on.
            if (_at.value == null || homeward && !homes() && !shown()) put(ground, state.value.stays)
            // It may have been on its way with something when they last looked. On its long way home or out there it still is.
            // In at its door it stays in there, and nobody sees it go when it is asleep by now. Is it to be in another house it comes out, and goes there.
            if (!coming && !homeward && outward == null && riding == null && !isDue(ground) && playing.value == null) if (isWithin && (ground.leadsIn() || state.value.stays)) put(ground, state.value.stays) else putDown()
            playing.collectLatest { if (it == null) lives(state, ground) else play(it) }
        }
    }

    private val one = Mutex()

    /** It is out there by now, as others have seen, and here it stands before their eyes still. */
    private fun isDue(ground: GardenGround): Boolean = ground.away && shown() && _at.value?.let { ground.has(it.x) } == false

    private suspend fun lives(state: StateFlow<BuddyState>, ground: GardenGround) {
        while (true) {
            val on = riding
            if (on != null && !on.free) { rides(state, ground); continue }
            // At home it stops wherever it is when there is something else. Nobody has looked for a while: it is at that.
            if (on != null && (on.of != ground.way || state.value.stays)) if (now() - on.seen > UNSEEN_MS) put(ground, state.value.stays) else stopsGoing()
            while (state.value.act != null || state.value.legs().isEmpty() || view.isEmpty() || now() < standsUntil || listens() || held) {
                // Behind the edge of what they see, or on a way that is over, nobody would find it. Nor does it sleep in the woods.
                if (unseen && !homes() || state.value.stays && _at.value.let { it != null && (it.inside || !ground.has(it.x)) }) put(ground, state.value.stays)
                val here = _at.value?.x
                if (state.value.travels && here != ground.stand.first || state.value.asleep && here !in view.first - BODY..view.last + BODY) put(ground, stays = true)
                if (state.value.stays) travelled = state.value.travels
                // It does not sleep up there: whoever sees it sees it come down.
                if (state.value.asleep && state.value.act == null && !held && !grounded(state)) continue
                stand(state, LOOK_MS)
                riding?.seen = now()
            }
            val left = outward
            if (left != null) { leave(state, ground, left, again = true); continue }
            if (isDue(ground)) { if (!clear()) stand(state, LOOK_MS) else if (grounded(state)) goesThere(state, ground); continue }
            // ⚠ WHILE IT WAS OUT OF SIGHT others have seen it come home, or hours have gone by: it is there, and nothing else says so.
            if (unseen && !homes()) put(ground)
            // Before their eyes there is somebody in place of the sign that has stood there.
            if (travelled) comesHome(ground)
            if ((homes() || homeward) && !ground.away) {
                // Whoever is with it out there sees it set off, and it waits for them until they are home as well. Where they
                // see so far that its home is there too, it goes from where it is all the same.
                val sets = shown() && (homeward || _at.value?.let { ground.has(it.x) } == false)
                if (sets || ground.meets() !in view) { if (clear()) setOff(state, ground) else stand(state, LOOK_MS); continue }
                if (!coming) comesHome(ground)
            }
            // Behind a card nobody would see it.
            if (coming) { if (clear()) comeIn(state, ground) else stand(state, LOOK_MS); continue }
            // With a sign in its hands it does not turn round, and nobody holds anybody.
            val leaving = leaving()?.takeIf { sees(it.waits.first) && state.value.canTurn() }
            if (leaving != null) { if (grounded(state)) sayGoodbye(state, leaving); continue }
            val party = party()?.takeIf { sees(it.at.first) && state.value.canTurn() }
            if (party != null) { if (grounded(state)) celebrate(state, party); continue }
            val lighting = lighting()?.takeIf { sees(it.columns.middle()) && state.value.canTurn() }
            if (lighting != null) { if (grounded(state)) light(state, lighting); continue }
            val rocketing = rocketing()?.takeIf { sees(it.all.middle()) && state.value.canTurn() }
            if (rocketing != null) { if (grounded(state)) fire(state, rocketing); continue }
            // Somebody waits for that.
            val dressing = dressing()
            if (dressing != null) { if (grounded(state)) dress(state, dressing); continue }
            val errand = errand()?.takeIf { clear() }
            if (errand != null) { if (grounded(state)) taking { carry(state, ground, errand) }; continue }
            val going = going()?.takeIf { _at.value.let { at -> at != null && sees(at.x) } && state.value.canTurn() }
            if (going != null) { if (grounded(state)) leave(state, ground, going); continue }
            // One rung, or one step along its bed, and all of that is looked at again.
            val climbs = climbs(ground)
            if (climbs != null) { climb(state, climbs.first, climbs.second); continue }
            val along = riding
            if (along != null) { goesOn(state, notices(along, ground)); continue }
            // In there it stays, wherever they look out here.
            if (ground.door) { if (isWithin) stand(state, LOOK_MS) else goesIn(state, ground); continue }
            val goal = goal(ground)
            val before = steps
            if (goal == null && ground.way.isNotEmpty() && _at.value?.x == ground.stand.first) { riding = Riding(GardenWay(ground.way, ground.right == true), now(), free = !ground.away); continue }
            val looked = middle()
            if (goal == null) { faces(ground); stand(state, LOOK_MS) } else goes(state, ground, goal) {
                // They have gone on: it goes there instead. To its own place it goes wherever in their view that is.
                // ⚠ ONLY ONCE THEY HAVE. Out at a door that nobody sees, and to its place at the side of what they see, it sets off for
                // somewhere that is far from the middle of that, and would never take the first step.
                state.value.act == null && (middle() == looked || abs(goal.first - ground.near(middle())) <= wide() * FOLLOW_FROM || goal == ground.stand && sitsIn(ground))
            }
            // ⚠ A WAY CAN BE OVER BEFORE ITS FIRST STEP, and all of the app is on this thread: this lets go of it.
            if (goal != null && steps == before) delay(BuddyWalk.FRAME_MS)
        }
    }

    /**
     * On a way of its own, and since when. At home it is [free]: it stands still where it is for whoever pets it, and has [gone] for
     * so long along that without what it has stood. Somebody has seen it there at [seen] the last time.
     *
     * It has noticed somebody, and goes this way once: then it is at its way at home again ([of]), from [rest] on.
     */
    private class Riding(val way: GardenWay, private val from: Long, val free: Boolean, var gone: Long = 0, val of: List<GardenStretch> = way.all, val rest: Long? = null) {
        var seen = from
        fun ms(now: Long): Long = if (free) gone else now - from
    }
    private var riding: Riding? = null

    /** It is out there on that, and cannot stop before it is back where that began. */
    val rides: Boolean get() = riding?.let { !it.free && !it.way.rests(it.ms(now())) } == true

    /** For so long it has been on one of these stretches of that. */
    fun ridesFor(stretches: Collection<Int>): Long = riding?.let { it.way.since(it.ms(now()), stretches) } ?: 0

    /**
     * Along its way, for as long as it has that. Has it something else to do meanwhile it still comes back to where it set out: it
     * neither walks over the water nor hangs in the air. Whoever pets it there does that as it goes on.
     */
    private suspend fun rides(state: StateFlow<BuddyState>, ground: GardenGround) {
        val it = riding ?: return
        // Nobody has looked for a while, and by now it is at something else.
        if (it.way.all != ground.way && now() - it.seen > UNSEEN_MS) return put(ground, state.value.stays)
        while (true) {
            if (state.value.legs().isEmpty()) return put(ground, stays = true)
            if (it.way.all != ground.way && it.way.rests(it.ms(now()))) break
            goesOn(state, it)
        }
        stopsGoing()
    }

    /** It goes on along its way at home, unless it has noticed somebody just now, or is done with that. */
    private fun notices(on: Riding, ground: GardenGround): Riding {
        val now = now()
        val here = _at.value
        val finding = finds().takeIf { on.free && on.rest == null && here != null }
        val then = when {
            finding != null && here != null -> {
                found(finding.seq)
                // From wherever it is, on its swing or in the leaves, with a hop to where it does that; and at the end to where it goes on from.
                val back = GardenWay(ground.way, ground.right == true).at(finding.rest)
                val way = listOf(GardenStretch(here.x to here.y, NOTICES_MS, NOTICES_UP, finding.way.first().clip, high = here.up, right = here.mirrored)) + finding.way +
                    GardenStretch(back.x to back.y, 0, clip = back.clip, high = back.up, right = back.mirrored)
                Riding(GardenWay(way, here.mirrored), now, free = true, of = ground.way, rest = finding.rest)
            }
            on.rest != null && on.gone >= on.way.long -> Riding(GardenWay(ground.way, ground.right == true), now, free = true, gone = on.rest)
            else -> return on
        }
        riding = then
        return then
    }

    /** All that goes by the time of what it gets up to by itself is as at [ms]. */
    private fun goesAt(ms: Long, its: Boolean, noticed: Boolean = false) { _time.value = GardenTime(ms, its); _noticed.value = noticed }

    /** A moment of that. */
    private suspend fun goesOn(state: StateFlow<BuddyState>, it: Riding) {
        val from = now()
        it.seen = from
        _at.value = it.way.at(it.ms(from)).let { spot -> spot.copy(mirrored = spot.mirrored && state.value.canTurn()) }
        if (it.rest != null) goesAt(it.rest, its = false, noticed = true) else goesAt(it.ms(from) % it.way.long, its = true)
        delay(if (_at.value?.x in view.first - FAR..view.last + FAR) BuddyWalk.FRAME_MS else LOOK_MS)
        it.gone += now() - from
    }

    private fun stopsGoing() { riding = null; goesAt(0, its = false); putDown() }

    // ------------------------------------------------------------ up its ladder

    /** The ladder it is to climb now, and the row of that it goes to: down one that does not lead to its place, or up the one that does, once it is at the foot of it. Null: none. */
    private fun climbs(ground: GardenGround): Pair<GardenLadder, Int>? {
        val here = _at.value ?: return null
        val (on, up) = here.ladder to ground.ladder
        return when {
            on != null && on != up -> on to on.foot.second
            up != null && (if (on == null) here.x to here.y == up.foot else here.y != up.top.second) -> up to up.top.second
            else -> null
        }
    }

    /** To the next rung of its [ladder], on its way to row [to] of that. Where nobody sees it, it is there. */
    private suspend fun climb(state: StateFlow<BuddyState>, ladder: GardenLadder, to: Int) {
        val here = _at.value ?: return
        val way = GardenClimb(ladder, here.y, to)
        val seen = here.x in view.first - BODY..view.last + BODY
        val long = if (seen) min(way.long, GardenHandover.PULL_MS) else way.long
        val from = now()
        while (seen && now() - from < long) {
            // Under somebody's hand it waits right where it is.
            if (held || state.value.act != null) return
            _at.value = way.at(now() - from).let { it.copy(mirrored = it.mirrored && state.value.canTurn()) }
            delay(BuddyWalk.FRAME_MS)
        }
        _at.value = way.at(long).let { it.copy(mirrored = it.mirrored && state.value.canTurn()) }
        if (!seen) delay(BuddyWalk.FRAME_MS)
    }

    /** Its feet are on the grass, and it is at nothing of its own any more: whatever needs that can begin. False: it is a rung nearer to that. */
    private suspend fun grounded(state: StateFlow<BuddyState>): Boolean {
        if (riding != null) stopsGoing()
        if (isWithin) putDown()
        val ladder = _at.value?.ladder ?: return true
        climb(state, ladder, ladder.foot.second)
        return false
    }

    // ------------------------------------------------------------ in at a door

    /** Where it has gone in to stay ([GardenGround.door]). It [isWithin] until it comes out, right there. */
    private var within: Pair<Int, Int>? = null
    private val isWithin: Boolean get() = _at.value.let { it != null && it.inside && it.x to it.y == within }

    /** This is the door it has gone in at. That can be a few columns further along by now. */
    private fun GardenGround.leadsIn(): Boolean = door && within.let { it != null && abs(it.first - stand.first) < BODY }

    /** Over the grass to before the door of its [ground], up to that, and in. */
    private suspend fun goesIn(state: StateFlow<BuddyState>, ground: GardenGround) {
        val before = steps
        val on = { state.value.act == null }
        if (goes(state, ground, ground.foot, on) && walk(state, ground.stand, on = on)) {
            within = ground.stand
            _at.value = _at.value?.copy(clip = BuddyClips.NOW, inside = true)
        } else if (steps == before) delay(BuddyWalk.FRAME_MS)
    }

    /** To its [goal] as [walk] has it. A long way takes whoever goes along with it no more than [LONG_MS]: it sets off at its ease, hurries, and is at its ease again as it comes there. */
    private suspend fun goes(state: StateFlow<BuddyState>, ground: GardenGround, goal: Pair<Int, Int>, on: () -> Boolean): Boolean {
        // Out of a door it is on the grass first, and does not go along the wall.
        _at.value?.takeIf { !it.inside && it.ladder == null && it.x == within?.first && it.y < ground.down.first }?.let { if (!walk(state, it.x to ground.down.first, on = on)) return false }
        // Where they do not see it now it comes in at the edge.
        val from = (_at.value ?: return false).x.let { if (view.isEmpty()) it else it.coerceIn(view.first - BODY, view.last + BODY) }
        val far = goal.first - from
        if (abs(far) <= LONG) return walk(state, goal, on = on)
        val ease = far.coerceIn(-EASE, EASE)
        return walk(state, from + ease to goal.second, on = on) && walk(state, goal.first - ease to goal.second, atMost = LONG_MS / abs(far), on = on) && walk(state, goal, on = on)
    }

    /** So many it has taken. */
    private var steps = 0

    private fun sees(x: Int): Boolean = x in view && clear()
    private fun List<Int>.middle(): Int = (first() + last()) / 2
    private fun IntRange.middle(): Int = (first + last) / 2

    /** A moment of something that is to be seen once. */
    private class Step(
        val child: GardenSpot,
        /** They see it now. */
        val watched: Boolean,
        /** It has come so far that they have seen it, and it is not begun anew. */
        val done: Boolean,
        val over: Boolean,
    )

    /**
     * Something goes on that is to be seen once: [step] shows how it is so many milliseconds after it began. Once they have
     * seen it that is [told], and it goes on to its end. Whatever stops it before that: the next time it begins anew. So it
     * is when nobody looks at it any more, unless it [waits] for them. And where it has been seen elsewhere meanwhile it does
     * not [go] on.
     */
    private suspend fun shows(state: StateFlow<BuddyState>, go: () -> Boolean, waits: () -> Boolean = { false }, told: () -> Unit, ends: () -> Unit, step: (Long) -> Step) {
        val from = now()
        var seen = from
        var done = false
        try {
            while (true) {
                val it = step(now() - from)
                if (it.watched) seen = now()
                if (!done && (!go() || now() - seen > UNSEEN_MS && !waits())) return
                _at.value = it.child.copy(mirrored = it.child.mirrored && state.value.canTurn())
                if (it.done && !done) { done = true; told() }
                if (it.over) break
                delay(BuddyWalk.FRAME_MS)
            }
        } finally {
            ends()
            putDown()
            if (!done) stopped()
        }
        restUntil = 0
    }

    private fun pace(state: StateFlow<BuddyState>): Float = state.value.sheet?.pace() ?: 0f

    /**
     * With its parent to the tree, and back by itself.
     *
     * ⚠ WHOEVER LOOKS AT THE PLACE WHERE IT STOOD HAS SEEN IT GO. Pulled only a little to the side, the garden shows that and
     * not the tree: there they came to nothing, stood where they had been, and went off again, for as long as somebody was
     * there. They go on without being seen then, and only the child comes back.
     */
    private suspend fun sayGoodbye(state: StateFlow<BuddyState>, leaving: GardenLeaving) {
        val here = _at.value ?: return
        val all = GardenHandover(leaving, here.x to here.y, pace(state))
        shows(state, go = { leaving() != null }, waits = { sees(leaving.waits.first) }, told = { climbed(leaving.generation) }, ends = { _goodbye.value = null }) { ms ->
            val moment = all.at(ms)
            _goodbye.value = moment
            val watched = sees(moment.child.x) || sees(moment.old?.x ?: leaving.nest.first)
            // Told once they have seen it up there, or its child without it; and at the latest when that is all there is to see.
            Step(moment.child, watched, done = moment.old == null && (watched || moment.over), moment.over)
        }
    }

    /** The party for its growing, or the one with the cake, or something that is told. */
    private suspend fun celebrate(state: StateFlow<BuddyState>, party: GardenPartying) {
        val here = _at.value ?: return
        val all = GardenParty(party, here.x to here.y, pace(state))
        val middle = (party.coming.map { it.seat.first } + party.at.first).let { (it.min() + it.max()) / 2 }
        // Where there is no room for all of them the one that tells is there with its cloud, and who listens to it at the other end is not.
        val teller = party.coming.firstOrNull()?.seat?.first.takeIf { party.telling != null }
        feastAt = if (teller == null) middle else (wide() / 2 - CLOUD).coerceAtLeast(0).let { half -> middle.coerceIn(teller - half, teller + half) }
        // What an old one has begun to tell it tells to its end, also when a storm comes up or it is their bedtime: it counts all the same.
        shows(state, go = { if (party.telling != null) attends() else party() != null }, told = { partied(party) }, ends = { _feast.value = null }) { ms ->
            val moment = all.at(ms)
            _feast.value = moment
            sees(party.at.first).let { Step(moment.child, it, done = moment.grown && it, moment.over) }
        }
    }

    /** The lanterns of the longest night, one after the other. */
    private suspend fun light(state: StateFlow<BuddyState>, lighting: GardenLighting) {
        val here = _at.value ?: return
        val all = GardenLights(lighting, here.x to here.y, pace(state))
        val middle = lighting.columns.middle()
        lightsAt = middle
        shows(state, go = { lighting() != null }, waits = { sees(middle) }, told = { lit() }, ends = { _lights.value = null }) { ms ->
            val moment = all.at(ms)
            _lights.value = moment
            val watched = sees(moment.child.x) || sees(middle)
            Step(moment.child, watched, done = moment.done && watched, moment.over)
        }
    }

    /** Its rockets, one after the other. Once they burn nothing stops them any more but that nobody looks. */
    private suspend fun fire(state: StateFlow<BuddyState>, rocketing: GardenRocketing) {
        val here = _at.value ?: return
        val all = GardenLaunch(rocketing, here.x to here.y, pace(state))
        val middle = rocketing.all.middle()
        rocketsAt = middle
        var lit = false
        shows(state, go = { lit || rocketing() != null }, told = { fired(rocketing) }, ends = { _rockets.value = null }) { ms ->
            val moment = all.at(ms)
            _rockets.value = moment
            lit = moment.lit != null
            val watched = sees(moment.child.x) || sees(middle)
            Step(moment.child, watched, done = moment.done && watched, moment.over)
        }
    }

    // ------------------------------------------------------------ played with

    /** What somebody plays with it, and since when. */
    private class Playing(val game: GardenGame, val from: Long) { var won = false }
    private val playing = MutableStateFlow<Playing?>(null)

    /** What is played with it now, until only its gladness is left of that. */
    val game: GardenGame.Kind? get() = playing.value?.takeIf { !it.won }?.game?.kind

    /** Something goes on that is seen only once. */
    val shows: Boolean get() = _goodbye.value != null || _feast.value != null || _lights.value != null || _rockets.value != null

    /** Whether somebody can play with it now: it is out there, awake, and at nothing that is seen only once. Glad about the last game it can begin the next. */
    fun plays(state: BuddyState): Boolean = _at.value?.inside == false && !coming && !travelled && !homeward && outward == null && !_sets.value && state.legs().isNotEmpty() && !view.isEmpty() &&
        !shows && game == null && !rides

    /**
     * Somebody plays with it: [make] says what, from where it is, which is at their edge at the furthest, and with the
     * milliseconds it takes for a pixel. False: it cannot now.
     *
     * @param comes it gets up for that. Else it is where it is, also where they do not see it.
     */
    fun begin(state: BuddyState, comes: Boolean = true, make: (at: GardenSpot, pace: Float) -> GardenGame): Boolean {
        val here = _at.value?.takeIf { plays(state) } ?: return false
        riding = null
        goesAt(0, its = false)
        val (left, right) = view.first - BODY to view.last + BODY
        // Up its ladder for whoever sees it there. Where they do not, it comes in to them on the grass.
        val x = if (comes) here.x.coerceIn(left, right) else here.x
        val up = here.ladder.takeIf { here.x == x }
        val row = if (up == null) here.ladder?.foot?.second ?: here.y else here.y
        playing.value = Playing(make(GardenSpot(x, row, mirrored = here.mirrored, ladder = up), state.sheet?.pace() ?: 0f), now()).also { show(it) }
        return true
    }

    /** Somebody does something to what is played, so long after it began. It is so at once, and not only by the next frame: they may have it in their hand. */
    fun touch(what: (game: GardenGame, ms: Long) -> Unit) { playing.value?.let { what(it.game, now() - it.from); show(it) } }

    private var turns = { true }
    private fun show(it: Playing): GardenGame.Moment {
        val moment = it.game.at(now() - it.from)
        _at.value = moment.child.copy(mirrored = moment.child.mirrored && turns())
        _play.value = moment
        if (moment.won) tells(it, won = true)
        return moment
    }

    /** Somebody has played that, to its end or as far as they have come with it: the server hears of it once. */
    private fun tells(it: Playing, won: Boolean = false) {
        if (it.won) return
        val how = it.game.played ?: if (won) GardenPlayed(it.game.kind) else return
        it.won = true
        played(how)
    }

    /** What is played with it now is over at once: there is no place for that any more. */
    fun stops() { if (playing.value != null) stopsPlaying() }

    /** To the end of that. In a window of another size it goes on where it is by then. */
    private suspend fun play(it: Playing) {
        while (!show(it).over) delay(BuddyWalk.FRAME_MS)
        // Another one may have begun in the very same moment.
        if (playing.value === it) stopsPlaying()
    }

    private fun stopsPlaying() {
        playing.value?.let { tells(it) }
        _play.value = null
        playing.value = null
        putDown()
        restUntil = 0
    }

    /** It looks at what it does at its place. */
    private fun faces(ground: GardenGround) { ground.right?.let { right -> _at.value = _at.value?.let { if (it.x == ground.stand.first && it.y == ground.stand.second) it.copy(mirrored = right) else it } } }

    /** Home from a trip or a journey: in at the right end of what they see, with all it had with it, and to where they look. */
    private suspend fun comeIn(state: StateFlow<BuddyState>, ground: GardenGround) {
        // In a window of another size it goes on from where it is.
        if (!shown() || _at.value?.pack != true) {
            val waits = now() + BRINGS_MS
            while (!brings() && now() < waits) stand(state, LOOK_MS)
            _at.value = GardenSpot(edge(), ground.foot.second, pack = true)
        }
        walk(state, ground.meets() to ground.foot.second, patient = true) { true }
        arrives(state)
    }

    /**
     * From where it was on its trip it goes home, with its bundle, until they do not see it any more. Whoever goes along with
     * it, all of the way, is home when it is.
     */
    private suspend fun setOff(state: StateFlow<BuddyState>, ground: GardenGround) {
        if (!homeward) whole = 0
        homeward = true
        val seen = shown() && setting {
            _at.value = _at.value?.copy(pack = true)
            if (whole == 0) stand(state, PACKS_MS)
            // Others may have seen it come home before it is there: whoever goes along with it sees that to its end.
            hike(state, ground.near(middle()) to ground.foot.second) { true } && _at.value.let { it != null && it.x in view }
        }
        if (seen) return arrives(state)
        _at.value = _at.value?.copy(inside = true, pack = false)
        delay(LOOK_MS)
    }

    private suspend fun setting(does: suspend () -> Boolean): Boolean { _sets.value = true; return try { does() } finally { _sets.value = false } }

    /** A long way: it sets off at its ease, and then hurries. Whoever goes along with it is there after [HIKE_MS], also when something has come between. */
    private suspend fun hike(state: StateFlow<BuddyState>, to: Pair<Int, Int>, on: () -> Boolean): Boolean {
        val from = (_at.value ?: return false).x
        val far = to.first - from
        val sets = whole == 0
        whole = maxOf(whole, abs(far), 1)
        if (sets && abs(far) > EASE && !walk(state, from + far.coerceIn(-EASE, EASE) to to.second, patient = true, on = on)) return false
        return walk(state, to, atMost = HIKE_MS / whole, patient = true, on = on)
    }

    /** It is home, puts down its things, and has a rest. */
    private suspend fun arrives(state: StateFlow<BuddyState>) {
        coming = false
        homeward = false
        putDown()
        if (homes()) came()
        stand(state, HOME_MS)
        restUntil = 0
    }

    /**
     * It takes up its bundle, is glad once more, and goes, until nobody sees it any more. Whoever goes along with it, all of
     * the way, sees it go in at the door there. Whatever stops it before it is out of its garden: the next time it sets out anew.
     *
     * ⚠ AFTER THAT NOBODY WHO HAS SEEN IT GO THROUGH THE WOODS FINDS IT AT HOME AGAIN WITH ITS BUNDLE. In a window of another
     * size it goes on [again] from where it is, and when they stop looking it has left ([letsGo]).
     */
    private suspend fun leave(state: StateFlow<BuddyState>, ground: GardenGround, going: GardenGoing, again: Boolean = false) {
        val on = { going() == going }
        _at.value = _at.value?.copy(pack = true)
        if (!again) {
            whole = 0
            stand(state, PACKS_MS)
            _at.value = _at.value?.copy(clip = BuddyClips.PETTED)
            delay(WAVES_MS)
        }
        var there = false
        try {
            there = setting { hike(state, going.to to ground.foot.second, on) }
        } finally {
            outward = going.takeIf { !there && on() && _at.value.let { it != null && it.x > ground.across.last } }
            if (!watched) leaves()
        }
        if (!there) { leaves(); return putDown() }
        gone(going)
        _at.value = _at.value?.copy(clip = BuddyClips.NOW, inside = true, pack = false)
        // Where it is from now on the garden says in a moment.
        delay(IN_MS)
    }

    /** With its bundle to its place out there, as [leave] has it: nobody has to be told of that any more. */
    private suspend fun goesThere(state: StateFlow<BuddyState>, ground: GardenGround) {
        val before = steps
        if (_at.value?.pack != true) whole = 0
        putDown()
        _at.value = _at.value?.copy(pack = true)
        setting { hike(state, ground.stand) { true } }
        putDown()
        if (steps == before) delay(BuddyWalk.FRAME_MS)
    }

    private suspend fun taking(does: suspend () -> Unit) { _takes.value = true; try { does() } finally { _takes.value = false } }

    /**
     * Takes something to its house, and comes out again. Or puts it down before itself in the open, and goes aside to look
     * at it. Whatever stops it on the way: the next time it sets off anew.
     */
    private suspend fun carry(state: StateFlow<BuddyState>, ground: GardenGround, errand: GardenErrand) {
        val on = { errand() == errand }
        val open = errand.house == null
        _at.value = _at.value?.copy(carries = errand.what, clip = BuddyClips.NOW)
        stand(state, SHOW_MS)
        val (x, y) = errand.to
        val far = abs(x - (_at.value ?: return).x).coerceAtLeast(1)
        val row = if (open) (y + 1).coerceIn(ground.down) else y + 1
        val there = walk(state, x to ground.down.first, atMost = WAY_MS / far, patient = true, on = on) && walk(state, x to row, patient = true, on = on)
        if (!there) return putDown()
        _at.value = _at.value?.copy(clip = BuddyClips.NOW, carries = null, inside = !open)
        if (!open) delay(IN_MS)
        delivered(errand)
        delay(UP_MS)
        putDown()
        val aside = if (open) ground.near(x + ASIDE) else x + OUT
        walk(state, aside to ground.down.first + (ground.down.last - ground.down.first) / 2) { true }
        // It looks back at what it has put there. The pictures head to the left.
        if (open) _at.value = _at.value?.copy(mirrored = false)
        restUntil = 0
    }

    /** To its line, and with a hop into what they have chosen there. Whatever stops it on the way: the next time it sets off from where it is. */
    private suspend fun dress(state: StateFlow<BuddyState>, wish: GardenDressing) {
        val far = abs(wish.at.first - (_at.value ?: return).x).coerceAtLeast(1)
        if (!walk(state, wish.at, atMost = DRESS_MS / far, patient = true) { dressing() == wish }) return delay(BuddyWalk.FRAME_MS)
        val stands = _at.value ?: return
        dresses(wish)
        val from = now()
        while (now() - from < DRESSED_MS) {
            _at.value = with(GardenGame) { stands.glad(now() - from, DRESSED_HIGH, DRESSED_MS) }
            delay(BuddyWalk.FRAME_MS)
        }
        // It stands there in that for them to see.
        dressedAt = stands.x
        putDown()
        _at.value = _at.value?.copy(clip = BuddyClips.NOW, mirrored = false)
        standsUntil = now() + SHOWS_IT_MS
        restUntil = 0
    }

    /** Where it has put on what they have chosen, until it goes on from there. */
    private var dressedAt: Int? = null

    private fun middle(): Int = (view.first + view.last) / 2
    private fun wide(): Int = view.last - view.first + 1

    private fun GardenGround.near(x: Int): Int =
        stops.minByOrNull { abs(it - x) } ?: x.coerceIn(across.first + BODY, max(across.first + BODY, across.last - BODY))

    /** Where it comes to them as it comes home: to where it has something to do, if they look at that, and else to them first. */
    private fun GardenGround.meets(): Int = near(middle()).let { if (stops.isEmpty() || it in view) it else copy(stops = emptyList()).near(middle()) }

    /** It is busy at its place, and they look there. */
    private fun sitsIn(ground: GardenGround): Boolean = sits() && ground.stand.first in view.first + BODY..view.last - BODY

    /** Until when it rests where it is, once it is where they look. */
    private var restUntil = 0L

    /** Where it goes now. Null: it is fine where it is. */
    private fun goal(ground: GardenGround): Pair<Int, Int>? {
        val here = _at.value ?: return null
        // From the foot of its ladder it climbs, and up there it stays ([climbs]).
        if (ground.ladder != null) return ground.foot.takeIf { here.ladder == null }
        val row = { ground.down.first + ((ground.down.last - ground.down.first) * chance()).roundToInt() }
        val wide = wide()
        if (ground.stops.isNotEmpty()) {
            val rug = ground.near(middle())
            // No further than it goes at all in a view this narrow.
            if (music()) { side = -side; return rug + side * min(DANCE, (wide * FOLLOW_FROM).toInt()) to ground.stand.second }
            return (rug to ground.stand.second).takeIf { it != here.x to here.y }
        }
        if (sitsIn(ground)) {
            restUntil = 0
            return ground.stand.takeIf { it != here.x to here.y }
        }
        val middle = ground.near(middle())
        // It has just come out of its door: on to the grass first.
        if (here.x to here.y == within) return ground.near(here.x + if (here.x > middle) -OUT else OUT) to row()
        // On a phone its ground is out of view there, or all but the edge of that: it would walk away from whoever has just dressed it.
        if (dressedAt == here.x && here.x in view && (middle - BODY !in view || middle + BODY !in view)) return null
        dressedAt = null
        if (abs(here.x - middle) > wide * FOLLOW_FROM) {
            restUntil = 0
            return ground.near(middle() + ((chance() - 0.5f) * wide * ABOUT).roundToInt()) to row()
        }
        if (naps()) return null
        val walks = walks()
        if (restUntil == 0L) {
            // Where it likes it best it stays a while.
            val long = if (here.x == ground.stand.first) AT_HOME else 1
            restUntil = now() + (REST_MS + (chance() * REST_MORE_MS).toLong()) * long / if (walks) LESS else 1
        }
        if (now() < restUntil) return null
        restUntil = 0
        // Whole in view, and not so far to the side of it that it would be called back. At the end of its ground they see further than it goes.
        val room = min(wide * FOLLOW_FROM, wide / 2f - BODY).toInt().coerceAtLeast(0)
        val seen = (max(middle - room, view.first + BODY)..min(middle + room, view.last - BODY)).takeIf { !it.isEmpty() } ?: middle..middle
        if (here.x != ground.stand.first && ground.stand.first in seen && chance() < HOMEWARD) return ground.stand
        // With its light it goes anywhere in that.
        val x = if (walks) seen.first + ((seen.last - seen.first) * chance()).roundToInt() else (here.x + ((chance() - 0.5f) * 2 * FEW).roundToInt()).coerceIn(seen)
        return ground.near(x) to row()
    }

    /**
     * Goes to [goal] for as long as it is [on]. False: it is not there.
     *
     * @param atMost a column takes no longer than this: on a very long way it takes some of them at once
     * @param patient while somebody pets it, it waits and then goes on
     */
    private suspend fun walk(state: StateFlow<BuddyState>, goal: Pair<Int, Int>, atMost: Long = Long.MAX_VALUE, patient: Boolean = false, on: () -> Boolean): Boolean {
        val (x, y) = goal
        while (true) {
            var here = _at.value ?: return false
            if (!on() || state.value.legs().isEmpty()) return false
            if (patient && state.value.act != null || held) { stand(state, LOOK_MS); continue }
            if (here.x == x && here.y == y) { stand(state, 0); return true }
            // Nobody sees it there, and nobody has to wait for it.
            val (left, right) = view.first - BODY to view.last + BODY
            if (here.x < left) here = here.copy(x = x.coerceIn(here.x, left)) else if (here.x > right) here = here.copy(x = x.coerceIn(right, here.x))
            if (x < left && here.x <= left || x > right && here.x >= right) here = here.copy(x = x, y = y)
            val far = abs(x - here.x)
            val by = if (atMost >= BuddyWalk.FRAME_MS) 1 else ceil(BuddyWalk.FRAME_MS / atMost.coerceAtLeast(1).toFloat()).toInt()
            val dx = (x - here.x).coerceIn(-by, by)
            // Down or up the grass on the way, a row now and then.
            val dy = if (here.y != y && (far <= abs(y - here.y) || far % (far / abs(y - here.y)).coerceAtLeast(1) == 0)) (y - here.y).coerceIn(-1, 1) else 0
            val mirrored = if (dx == 0) here.mirrored else dx > 0
            _at.value = here.copy(x = here.x + dx, y = here.y + dy, clip = BuddyClips.WALK, mirrored = mirrored && state.value.canTurn())
            val pace = state.value.legs().sumOf { it.ms } * BuddyWalk.STEP / BuddyWalk.STRIDE
            delay((if (far > HURRY_FROM) pace / HURRY else pace).toLong().coerceAtMost(atMost * by).coerceAtLeast(BuddyWalk.FRAME_MS))
            steps++
        }
    }

    private suspend fun stand(state: StateFlow<BuddyState>, ms: Long) {
        _at.value = _at.value?.let { it.copy(clip = BuddyClips.NOW, mirrored = it.mirrored && state.value.canTurn()) }
        delay(ms)
    }

    /** It sleeps, or there is only the sign that says it is on a journey: that is at its own place, and nowhere else. */
    private val BuddyState.stays: Boolean get() = asleep || travels

    /** Its steps. None: it stays where it is. The picture of one that sleeps has steps as well: it is let out for a prompt that waits. So has a sign. */
    private fun BuddyState.legs(): List<BuddyStep> = if (stays) emptyList() else sheet?.steps(BuddyClips.WALK).orEmpty()

    /** Its sign has a number on it, which would be back to front. */
    private fun BuddyState.canTurn(): Boolean = view?.buddy?.mood?.sign == null

    companion object {
        /** From its middle to where nothing of it is seen any more, and nothing of a wave it rides. */
        const val BODY = 18
        private const val FAR = 100

        /** So far beside the middle of whoever tells something goes the cloud over its head. */
        private const val CLOUD = 35

        /** It sets off once the middle of the view is this part of it away, and stops within this part about that. */
        const val FOLLOW_FROM = 0.3f
        const val ABOUT = 0.4f

        /** The steps it takes when there is nowhere to go, at most, and how long it rests between them. */
        const val FEW = 34
        const val REST_MS = 5_000L
        const val REST_MORE_MS = 9_000L

        /** At the place it likes best it rests so many times longer, and out with its light so many times less. So often it goes back there. */
        const val AT_HOME = 3
        const val LESS = 3
        const val HOMEWARD = 0.35f

        /** How far to each side it goes when it dances: the rug is a little wider. */
        const val DANCE = 26

        /** Far behind it goes faster. */
        const val HURRY_FROM = 44
        const val HURRY = 1.6f

        /**
         * With something new: so long it holds it up before it sets off, and the way to the last house takes no longer
         * than this. It is in there for a moment before the flag goes up, and comes out when that has, a few steps from
         * the door. From what it has put down in the open it goes far enough for that to be seen.
         */
        const val SHOW_MS = 900L
        const val WAY_MS = 9_000L
        const val IN_MS = 700L
        const val UP_MS = 1_000L
        const val OUT = 26
        const val ASIDE = 36
        const val LOOK_MS = 200L

        /** To its line it takes no longer than this. Two hops, so high, and it stands there in that for a while. */
        const val DRESS_MS = 3_000L
        const val DRESSED_MS = 900L
        const val DRESSED_HIGH = 9
        const val SHOWS_IT_MS = 2_500L
        const val FIRST_LOOK_MS = 1_500L
        /** With a hop as high as that, and so quick, it is where it shows that it has noticed them. */
        const val NOTICES_MS = 240L
        const val NOTICES_UP = 6

        /** Nobody has looked at a goodbye, or at a party, for this long: they do not see it. */
        const val UNSEEN_MS = 1_200L

        /** Before it comes home it waits so long at most for what it brings, and when it is there it stands for a moment. */
        const val BRINGS_MS = 4_000L
        const val HOME_MS = 1_400L

        /** With its bundle over its shoulder it stands for a moment before it goes, and is glad for another. */
        const val PACKS_MS = 1_600L
        const val WAVES_MS = 1_300L

        /** It goes so many columns of a long way at its ease, and the rest takes no longer than this. */
        const val EASE = 40
        const val HIKE_MS = 30_000L

        /** Further than this is a long way at home as well, and that takes no longer than so. */
        const val LONG = 650
        const val LONG_MS = 15_000L
    }
}
