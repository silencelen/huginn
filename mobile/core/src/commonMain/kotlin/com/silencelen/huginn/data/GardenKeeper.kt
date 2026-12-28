package com.silencelen.huginn.data

import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenComing
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenGoing
import com.silencelen.huginn.ui.GardenLeaving
import com.silencelen.huginn.ui.GardenLighting
import com.silencelen.huginn.ui.GardenPartying
import com.silencelen.huginn.ui.GardenRocketing
import com.silencelen.huginn.ui.HuginnSheets
import com.silencelen.huginn.ui.pace
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.placed
import com.silencelen.huginn.ui.small
import com.silencelen.huginn.ui.steps
import com.silencelen.huginn.ui.town
import com.silencelen.huginn.ui.waits
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/** All the houses that the buddies of this [family] have by now. */
class GardenHouses(val family: String, val all: Set<String>)

/** What a client shows of the garden. */
data class GardenState(
    val garden: Garden? = null,
    /** How many times one has been read. What is not in it after the next time is not there. */
    val reads: Int = 0,
    /** When the server has said all of this, by the clock of the one who keeps it ([GardenKeeper.age]), and so long after what it had said before. */
    val readAt: Long = 0,
    val after: Long = 0,
    val land: GardenPicture? = null,
    /** The pictures of those in the family's tree, by generation. */
    val elders: Map<Int, BuddySheet> = emptyMap(),
    /** A flag for the roof of a house with something new in it. */
    val flag: BuddySheet? = null,
    /** What the buddy has in its hands when it takes one of these works to its house, or one of these things to its corner. */
    val held: Map<String, GardenPicture> = emptyMap(),
    /** What is round the egg, those that come by, and the one that hands over to its child. */
    val cosy: BuddySheet? = null,
    val guests: BuddySheet? = null,
    val parent: BuddySheet? = null,
    /** The buddy as it was before it grew, until somebody has seen that here, and those who come down for it, by generation. */
    val before: BuddySheet? = null,
    val old: Map<Int, BuddySheet> = emptyMap(),
    /** What it has over its shoulder when it comes home. */
    val bundle: GardenPicture? = null,
    /** The cake for the day they met, until they have had it, and a lantern that is lit, while there are some to be. */
    val cake: BuddySheet? = null,
    val lantern: BuddySheet? = null,
    /** All of those are lit, and [land] may not have them so yet. */
    val lit: Boolean = false,
    /** The three rockets it has to light, as they stand there and as they burn, once it can. */
    val rockets: BuddySheet? = null,
    /** What Huginn looks like while it is there, or is to come, and the sun while that goes down. */
    val huginn: HuginnSheets? = null,
    val sunset: BuddySheet? = null,
    /** The stars that fall tonight. */
    val falling: BuddySheet? = null,
    /** What it has over it while it rains. */
    val over: BuddySheet? = null,
    /** What it is played with: its ball, what it hides behind, and how it looks in somebody's hand. */
    val ball: BuddySheet? = null,
    val bush: GardenPicture? = null,
    val lifted: BuddySheet? = null,
    /** What is there with it on its trip, by the names of those things. It in its bed there, and what burns under a chimney. */
    val things: Map<String, BuddySheet> = emptyMap(),
    /** The same for what moves out there by itself. */
    val moving: Map<String, BuddySheet> = emptyMap(),
    val bed: BuddySheet? = null,
    val fire: BuddySheet? = null,
    /** Its clothes on the line, by their names. */
    val hanging: Map<String, BuddySheet> = emptyMap(),
    /** Works in a cloud over whoever tells an egg of them, and what is on the buddy's mind. */
    val tales: Map<String, GardenPicture> = emptyMap(),
    /** The parts of rooms somebody has been to, by their keys. */
    val parts: Map<String, GardenPicture> = emptyMap(),
    /** The server did not answer the last read. */
    val away: Boolean = false,
    /** It has a buddy and no garden: an older one. */
    val missing: Boolean = false,
    /** Whose [garden] it is, by how many servers this client had left when it asked for that. */
    val server: Int = 0,
) {
    /** What was made and has not been seen in its house yet, the oldest first. */
    val news: List<GardenNews> get() = garden?.news.orEmpty()

    /** Something it puts down in the open, by its name in [held], and where its foot goes there. */
    private class Found(val what: String, val placed: Boolean, val at: Pair<Int, Int>)

    /** What the family has found, and what it brought from its trips: all that is not in the picture yet. */
    private val found: List<Found>
        get() = garden?.home.orEmpty().mapNotNull { thing -> land?.corners?.get(thing.thing)?.place()?.let { Found(thing.thing, thing.placed, it) } } +
            garden?.finds.orEmpty().mapNotNull { find -> land?.finds?.get("${find.n}")?.place()?.let { Found(find.what, find.placed, it) } }

    /** What has been put down in its place and is not in the picture yet, by its name, with where its foot is. */
    val put: List<Pair<String, Pair<Int, Int>>> get() = found.filter { it.placed }.map { it.what to it.at }

    /** What waits to be put there. */
    val lies: List<String> get() = found.filter { !it.placed }.map { it.what }

    /**
     * What the buddy takes to where it belongs next: the newest that waits for the house whose news is the oldest, and with
     * that all there is for this house; and then what it has found. Null: nothing, or nothing of it can be seen yet.
     */
    fun errand(): GardenErrand? {
        val waiting = news.filter { !it.carried }
        return waiting.map { it.building }.distinct().firstNotNullOfOrNull { house ->
            val door = land?.places?.firstOrNull { it.of == GardenPlace.HOUSE && it.house == house }?.door?.place() ?: return@firstNotNullOfOrNull null
            waiting.last { it.building == house }.id.takeIf { it in held }?.let { GardenErrand(it, house, door) }
        } ?: found.firstOrNull { !it.placed && it.what in held }?.let { GardenErrand(it.what, null, it.at) }
    }

    /** Something new waits to be taken to its house, and nothing of it can be seen yet. */
    val fetches: Boolean get() = errand() == null && news.any { new -> !new.carried && land?.places?.any { it.of == GardenPlace.HOUSE && it.house == new.building && it.door.place() != null } == true }

    /** The old one that is to climb to its nest. Null: none is, or not all of that could be seen yet. */
    fun leaving(): GardenLeaving? {
        val n = garden?.handover?.takeIf { it in elders } ?: return null
        val (old, land) = (parent ?: return null) to (land ?: return null)
        val nest = land.places.firstOrNull { it.of == GardenPlace.ELDER && it.generation == n } ?: return null
        return GardenLeaving(
            n, land.waits() ?: return null, land.tree.place() ?: return null, nest.feet(), land.town() ?: return null, old.pace(),
        )
    }

    /**
     * The party that can be had now: that for its growing, or else the one with the cake, or else what it has to tell of its trip, or
     * what an old one has to tell. Null: there is none, or not all of it could be seen yet.
     */
    fun party(): GardenPartying? {
        val land = land ?: return null
        garden?.party?.takeIf { it.now }?.let { grown ->
            val at = land.party?.takeIf { before != null } ?: return null
            return GardenPartying(grown.to, at.at.place() ?: return null, coming(grown.old, at, land) ?: return null)
        }
        garden?.cake?.takeIf { it.now }?.let { years ->
            val at = land.cake?.takeIf { cake != null } ?: return null
            return GardenPartying("", at.stand.place() ?: return null, coming(years.old, at, land) ?: return null, cake = at.at.place() ?: return null, years = years.years)
        }
        val story = garden?.story?.takeIf { it.now } ?: return telling(land)
        val at = land.tells ?: return null
        return GardenPartying("", at.at.place() ?: return null, coming(story.old, at, land) ?: return null, story = story)
    }

    /** What an old one tells this evening: that one is the first who comes down. */
    private fun telling(land: GardenPicture): GardenPartying? {
        val on = garden?.telling?.takeIf { it.day.isNotEmpty() && it.old.firstOrNull() == it.by } ?: return null
        val at = land.hears?.takeIf { it.seats.isNotEmpty() } ?: return null
        return GardenPartying("", at.at.place() ?: return null, coming(on.old, at, land) ?: return null, telling = on)
    }

    /** The trip it leaves for now, before the eyes of somebody: to the door of what it has there. Null: it does not, or its bundle could not be seen yet. */
    fun going(): GardenGoing? {
        val outing = garden?.outing?.takeIf { it.phase == GardenOuting.PACKED && it.now && bundle != null } ?: return null
        val door = land?.places?.firstOrNull { it.of == GardenPlace.SHELTER && it.shelter == outing.shelter }?.door?.place() ?: return null
        return GardenGoing(outing.seq, door.first)
    }

    /** It can be seen coming home from its trip. */
    val homes: Boolean get() = garden?.outing?.let { it.phase == GardenOuting.BACK && it.now } == true

    /** Those who come down from their nests, each to its seat. */
    private fun coming(all: List<Int>, to: GardenSeats, land: GardenPicture): List<GardenComing>? = all.zip(to.seats).map { (n, seat) ->
        val nest = land.places.firstOrNull { it.of == GardenPlace.ELDER && it.generation == n } ?: return null
        GardenComing(n, nest.feet(), nest.tree.place() ?: land.tree.place() ?: return null, seat.place() ?: return null, (old[n] ?: return null).pace())
    }

    /** Whether there is what this game takes: it can be on its way here still. */
    fun offers(game: GardenGame.Kind): Boolean = garden?.sheets.let { all ->
        when (game) {
            GardenGame.Kind.BALL -> all?.ball != null && land?.ball?.place() != null
            GardenGame.Kind.HIDE -> all?.bush != null
            GardenGame.Kind.LIFT -> all?.lifted != null
            else -> toy(game) != null
        }
    }

    /** What it takes to play this with it where it is on its trip. Null: that cannot be played there now. */
    fun toy(game: GardenGame.Kind): GardenToy? = garden?.outing?.takeIf { it.isOut && !it.now && !it.inside }?.games?.firstOrNull { it.id == game.wire && it.isPlayed(game) }

    /** The same with all that there is to be seen of it. Null: some of that is on its way here still. */
    fun ready(game: GardenGame.Kind): GardenToy? = toy(game)?.takeIf { all -> all.looks().keys.all { it in things } }

    /** The lanterns it can light now, by the columns they hang in, and the row it walks along on. Null: there are none, or they could not be seen lit yet. */
    fun lighting(): GardenLighting? {
        val land = land?.takeIf { garden?.lights == true && lantern != null && it.night && it.lanterns.isNotEmpty() } ?: return null
        return GardenLighting(land.lanterns.map { it.x }, land.floor.firstOrNull()?.plus(UNDER_THEM) ?: return null)
    }

    /** The rockets it has for now, by where they stand. Null: there are none, or they are said to be where nobody could ever look at them: that is as good as none. */
    fun rocketsThere(): GardenRocketing? = garden?.rockets?.takeIf { it.now && it.day.isNotEmpty() }?.placed()?.takeIf { land == null || it.isIn(land) }

    /** Those it can light now. Null: there are none, or they could not be seen yet. */
    fun rocketing(): GardenRocketing? = rocketsThere()?.takeIf { rockets != null }

    /** It is on its way home from a journey, with what nobody has seen yet, or from a trip. */
    val comes: Boolean get() = homes || news.any { it.trip && !it.carried }

    /** All that it brings from there can be seen. */
    val brings: Boolean get() = bundle != null && (homes || news.lastOrNull { it.trip && !it.carried }?.let { it.id in held } == true)
}

/** So many rows down the grass it goes along under the lanterns. */
private const val UNDER_THEM = 8

/** Where the feet are of whoever sits in this nest. */
private fun GardenPlace.feet(): Pair<Int, Int> = x + wide / 2 to y + tall - 1

/** What it has with it, on its trip or for what it is at at home, and what lies there of that: the keys of those sheets, by what they are of. */
private fun Garden.looks(): Map<String, String> =
    outing.looks() + (busy?.things.orEmpty().map { it.id to it.sheet } + busy?.scene?.things.orEmpty().map { it.id to it.sheet } + left.map { it.id to it.sheet }).filter { it.second.isNotEmpty() }

/** What all that is there with it looks like, and what can be played with there: the keys of those sheets, by what they are of. */
private fun GardenOuting?.looks(): Map<String, String> =
    this?.run {
        // Of a game that nobody can play here no picture is needed.
        val all = games.filter { toy -> GardenGame.Kind.entries.any { it.wire == toy.id && toy.isPlayed(it) } }
        all.fold(emptyMap<String, String>()) { had, it -> had + it.looks() } + things.associate { it.id to it.sheet }
    }.orEmpty().filterValues { it.isNotEmpty() }

private fun GardenToy.looks(): Map<String, String> = things.associate { it.id to it.sheet } + sheets

/** Whether there is all in it that this game goes by: a newer server may have it otherwise. */
private fun GardenToy.isPlayed(game: GardenGame.Kind): Boolean = when (game) {
    GardenGame.Kind.KITE -> at.place() != null && roam.place()?.let { (from, to) -> from < to } == true && "kite" in sheets
    GardenGame.Kind.ROAST -> at.place() != null && "mallow" in sheets
    GardenGame.Kind.STONES -> at.place() != null && hops.isNotEmpty() && hops.all { it.place() != null } && "pebble" in sheets
    GardenGame.Kind.TREASURE -> area.size == 2 && area.all { it.place() != null } && area[0][0] < area[1][0] && area[0][1] <= area[1][1] && "hole" in sheets && "chest" in sheets
    else -> false
}

/** What one of the signs is called among [GardenState.tales], by the [id] of that. */
fun saidAs(id: String): String = "said:$id"

/** What that is called in somebody's hands. */
val GardenFind.what: String get() = "$FIND$n"
private const val FIND = "find "

/** What of the buddy's news is news in the garden: who lives, what was made, nightfall, where it is, what it does of its own, and what waits there. Null: there is no word of it yet. */
private fun BuddyState.inGarden(): List<Any?>? = view?.let { v ->
    listOf(v.family, v.buddy?.generation, v.treat?.seq, v.treat?.state == "done", v.sheets.meadow, v.outing, v.busy, v.buddy?.mood?.own, v.waits)
}

/**
 * This client's half of the garden: reads it while somebody is in it, and holds the pictures of what they see.
 *
 * It follows [buddy], which is read far more often: what changes here changes there first. Everything it shows
 * stays while the next picture is on its way, and while the server does not answer.
 *
 * @param now a clock that only goes forward
 */
class GardenKeeper(private val client: HuginnClient, private val buddy: StateFlow<BuddyState>, private val pollMs: Long = POLL_MS, private val now: () -> Long = forward()) {
    private val _state = MutableStateFlow(GardenState())
    val state: StateFlow<GardenState> = _state.asStateFlow()

    /**
     * So long ago the server has said what is in [of]: the times in that are counted from then.
     *
     * ⚠ WHOEVER SHOWS ONE ASKS FOR THE AGE OF THAT ONE. The next may be here before the screen has got to it, and what has been on that
     * since yesterday would pass for something that goes on now.
     */
    fun age(of: GardenState = state.value): Long = now() - of.readAt

    /**
     * Follows the garden for as long as [onScreen] says somebody is in it.
     *
     * ⚠ WHAT THEY HAVE SEEN THERE IS TOLD WHEN THEY HAVE GONE AS WELL: whoever goes to another page as it walks away has seen it leave.
     */
    suspend fun followWhile(onScreen: Flow<Boolean>) = telling { onScreen.collectLatest { if (it) visit() } }

    /** Somebody is in it. An app in the background shows it still, and nothing is asked for then. */
    private val visited = MutableStateFlow(false)

    internal suspend fun follow() = telling { visit() }

    private suspend fun visit() {
        visited.value = true
        try { keepUp() } finally { visited.value = false }
    }

    /** Does [what], and meanwhile tells the server of all that has been seen here. */
    private suspend fun telling(what: suspend () -> Unit) = coroutineScope {
        val telling = launch {
            launch { tell() }
            launch { tellOf(climbed) { client.gardenClimbed(it) } }
            launch { tellOf(had) { client.gardenCakeHad() } }
            launch { tellOf(lit) { client.gardenLanternsLit() } }
            launch { tellOf(left) { client.gardenOuting(it, home = false) } }
            launch { tellOf(home) { client.gardenOuting(it, home = true) } }
            launch { tellOf(heard) { client.gardenHeard(it) } }
            launch { tellOf(listened) { client.gardenListened(it) } }
            launch { tellOf(fired) { client.gardenRocketsLit(it) } }
            launch { tellOf(came) { day -> client.gardenHuginnCame(day).let { there -> _state.update { s -> s.copy(garden = s.garden?.copy(huginn = there?.takeIf { s.huginn != null })?.asHere()) } } } }
            tellOf(partied) { client.gardenPartied(it) }
        }
        try { what() } finally { telling.cancel() }
    }

    private suspend fun keepUp() = buddy.map { it.inGarden() }.distinctUntilChanged().collectLatest { news ->
        // Of another server's garden nothing is shown under this one's buddy, nor while nobody knows whose this is.
        val family = news?.first()
        if (family != shownFor) { marks.value = emptyMap(); all.forEach { it.clear() }; evening = null; flat = null; _state.update { GardenState(reads = it.reads) }; shownFor = family }
        if (news == null) return@collectLatest
        var failed = 0
        while (true) {
            val before = wanted.value
            failed = if (refresh()) 0 else failed + 1
            withTimeoutOrNull(if (failed == 0) pollMs else pause(failed)) { wanted.first { it != before } }
        }
    }

    /** Before the next try, the longer the more of them have [failed]. */
    private fun pause(failed: Int): Long = (RETRY_MS shl (failed - 1).coerceIn(0, 5)).coerceAtMost(pollMs)

    /** Whose garden it is that is shown. */
    private var shownFor: Any? = null

    /** How many times somebody has wanted it at once, and how many times the server has answered again when it had not before. */
    private val wanted = MutableStateFlow(0)
    private val answers = MutableStateFlow(0)

    /**
     * Reads it again now, while somebody is in it, and whatever of it they wait for: the server can be reached again,
     * or they have asked for that.
     */
    fun look() = wanted.update { it + 1 }

    /** So many servers this client has left, and so many addresses of the one it talks to. */
    private data class Way(val server: Int = 0, val road: Int = 0)
    private val way = MutableStateFlow(Way())

    /** The same server by another address from here on ([BuddyKeeper.rerouted]): what is on its way by the last one is not waited for, and asked for again. */
    fun rerouted() {
        way.update { it.copy(road = it.road + 1) }
        look()
    }

    /**
     * This client is about to talk to another server ([BuddyKeeper.leave]).
     *
     * ⚠ WHAT THIS ONE HAS NOT HEARD YET IS NOT TOLD TO THE NEXT, which has a first elder as well, whose goodbye nobody
     * has seen.
     */
    fun leave() = way.update { it.copy(server = it.server + 1) }

    private suspend fun <T> asked(on: Way = way.value, what: suspend () -> T): Result<T> = goingBy(way, on, what)

    /**
     * Waits before the next try for something of it, the longer the more of them have [failed]: until there is a better chance than [before].
     * With nobody here any more a few are enough, and the next is when somebody comes again.
     */
    private suspend fun again(failed: Int, before: Pair<Int, Int>) {
        if (failed >= TRIES && !visited.value) { visited.first { it }; return }
        val long = pause(failed)
        val soon = minOf(long, SOON_MS)
        delay(soon)
        withTimeoutOrNull(long - soon) { combine(wanted, answers, ::Pair).first { it != before } }
    }

    /**
     * What has become of a work here, brought to its house or seen there, or of a thing: put in its corner. It is so at
     * once, and stays so over what the server says until that has heard of it as well.
     *
     * @param server the one that is to hear of it
     * @param told so many reads had begun when it had. Null: it has not been told yet.
     */
    private data class Mark(val now: Now, val server: Int, val told: Int? = null)
    private enum class Now { CARRIED, SEEN, PLACED }
    private val marks = MutableStateFlow<Map<String, Mark>>(emptyMap())

    /** The buddy has brought [works] to their house, where a flag is up for them from now on. */
    fun carried(works: List<String>) = mark(Now.CARRIED) { s -> s.news.filter { it.id in works && !it.carried }.map { it.id } }

    /** Somebody has seen [work] in its house, or close: it is not new any more. */
    fun seen(work: String) = mark(Now.SEEN) { s -> s.news.filter { it.id == work }.map { it.id } }

    /** Which time of what it gets up to by itself it was when somebody came upon it here last ([GardenScene.seq]): once each time is enough. */
    var metAt = 0L

    /** The buddy has put these [things] in their corners, or what it [GardenFind.what] on its trips in its place. */
    fun placed(things: List<String>) = mark(Now.PLACED) { s ->
        (s.garden?.home.orEmpty().filter { !it.placed }.map { it.thing } + s.garden?.finds.orEmpty().filter { !it.placed }.map { it.what }).filter { it in things }
    }

    private fun mark(now: Now, those: (GardenState) -> List<String>) {
        val shown = _state.value
        val what = those(shown).ifEmpty { return }
        val these = what.associateWith { Mark(now, shown.server) }
        marks.update { it + these }
        // The server may have heard of them by now, and a read may have dropped them again: what is shown is from before that.
        _state.update { s -> s.copy(garden = s.garden?.asHere(these + marks.value)) }
    }

    private fun List<GardenNews>.marked(all: Map<String, Mark>): List<GardenNews> =
        mapNotNull { n -> when (all[n.id]?.now) { null, Now.PLACED -> n; Now.SEEN -> null; Now.CARRIED -> n.copy(carried = true) } }
    private fun Map<String, Mark>.isPlaced(what: String): Boolean = this[what]?.now == Now.PLACED

    /** What there is to be seen here once and has been, which the server may not know yet, as with a [Mark]. */
    private data class Once<T : Any>(val what: T, val server: Int, val told: Int? = null)

    /** The last of one kind of those. */
    private class Seen<T : Any> {
        val last = MutableStateFlow<Once<T>?>(null)
        val what: T? get() = last.value?.what
        fun clear() { last.value = null }

        /** The server has said since how it is: in what it was asked for the [now]th time. */
        fun forget(now: Int) = last.update { it?.takeIf { once -> once.told == null || once.told >= now } }
    }

    /** The elder of this generation has climbed to its nest, and the buddy has grown to that stage. They have had the cake for so many years, and the lanterns are lit. */
    private val climbed = Seen<Int>()
    private val partied = Seen<String>()
    private val had = Seen<Int>()
    private val lit = Seen<Boolean>()
    /** It has left on the trip of this number, and has come home from that. And they have heard what it had to tell of that one. */
    private val left = Seen<Long>()
    private val home = Seen<Long>()
    private val heard = Seen<Long>()
    /** Huginn has come for the evening of that day. */
    private val came = Seen<String>()
    /** They have listened to an old one on the evening of that day, and have seen the rockets for that one. */
    private val listened = Seen<String>()
    private val fired = Seen<String>()
    /** The last evening on which an old one had something to tell here that nobody had listened to, by what the server has said. */
    private var evening: String? = null
    private val all = listOf(climbed, partied, had, lit, left, home, heard, came, listened, fired)

    /** Somebody has seen the elder of this [generation] climb to its nest: it sits there from now on. */
    fun climbed(generation: Int) { climbed.seen(generation) { it.handover } }

    /** Somebody has been at the party for the buddy's growing [to] that stage: it is as large as that out here from now on. */
    fun partied(to: String) { partied.seen(to) { it.party?.to } }

    /** Somebody has been there when they had the cake for so many [years]. */
    fun hadCake(years: Int) { had.seen(years) { it.cake?.years } }

    /** Somebody has seen it light the lanterns. */
    fun lit() { if (lit.seen(true) { it.lights }) _state.update { it.copy(lit = true) } }

    /** Somebody has seen it leave on its trip number [seq]: it is out from now on. */
    fun left(seq: Long) { left.seen(seq) { it.outing?.takeIf { on -> on.phase == GardenOuting.PACKED && on.now }?.seq } }

    /** Somebody has seen it come home from the trip it was on. */
    fun home() { _state.value.garden?.outing?.let { on -> home.seen(on.seq) { it.outing?.takeIf { on -> on.phase == GardenOuting.BACK && on.now }?.seq } } }

    /** Somebody has seen Huginn come: it sits there from now on. */
    fun huginnCame() { _state.value.garden?.huginn?.let { on -> came.seen(on.day) { it.huginn?.takeIf { there -> there.now }?.day } } }

    /** Somebody has heard what it had to tell of its trip number [seq]. */
    fun heard(seq: Long) { heard.seen(seq) { it.story?.seq } }

    /**
     * Somebody has listened to all that an old one had to tell on the evening of that [day].
     *
     * ⚠ THE SERVER MAY NOT SAY THAT ANY MORE by then, for a storm has come up, or it is their bedtime. They have heard it all the same.
     */
    fun listened(day: String) {
        val shown = _state.value
        if (shown.garden == null || day != evening || day == listened.what) return
        evening = null
        listened.has(day, shown.server)
    }

    /** Somebody has seen the last of the rockets for that [day]: also where the server says by now that it is no time for them. */
    fun fired(day: String) { fired.seen(day) { it.rockets?.day } }

    private fun <T : Any> Seen<T>.seen(what: T, waits: (Garden) -> T?): Boolean {
        val shown = _state.value
        if (shown.garden?.let(waits) != what) return false
        has(what, shown.server)
        return true
    }
    private fun <T : Any> Seen<T>.has(what: T, server: Int) {
        last.value = Once(what, server)
        _state.update { s -> s.copy(garden = s.garden?.asHere()) }
    }

    /** What the server says of it, with what has become of it here since. */
    private fun Garden.asHere(all: Map<String, Mark> = marks.value): Garden = copy(
        news = news.marked(all), home = home.map { if (all.isPlaced(it.thing)) it.copy(placed = true) else it }, finds = finds.map { if (all.isPlaced(it.what)) it.copy(placed = true) else it },
        handover = handover?.takeIf { it != climbed.what }, party = party?.takeIf { it.to != partied.what },
        cake = cake?.takeIf { it.years != had.what }, lights = lights && lit.what == null, outing = outing?.asHere(), story = story?.takeIf { it.seq != heard.what },
        huginn = huginn?.takeIf { it.day.isNotEmpty() && it.at.place() != null && it.lamp.at.place() != null }?.let { if (it.day == came.what) it.copy(now = false) else it },
        telling = telling?.takeIf { it.day != listened.what }, rockets = rockets?.takeIf { it.day != fired.what },
    )

    /** Where it is by now nobody knows here before the server says so. */
    private fun GardenOuting.asHere(): GardenOuting? = when {
        seq == this@GardenKeeper.home.what -> null
        seq == left.what && phase == GardenOuting.PACKED -> copy(phase = GardenOuting.THERE, now = false)
        else -> this
    }

    /** Tells the server of what has been [seen] until it has heard it. Something else may have waited for that. */
    private suspend fun <T : Any> tellOf(seen: Seen<T>, tell: suspend (T) -> Unit) {
        var failed = 0
        while (true) {
            val it = seen.last.first { it != null && it.told == null && it.server == way.value.server } ?: continue
            val on = way.value
            if (it.server != on.server) continue
            val before = wanted.value to answers.value
            val said = asked(on) { tell(it.what) }
            if (!said.isSuccess && !said.isNoSuch) { again(++failed, before); continue }
            failed = 0
            seen.last.compareAndSet(it, it.copy(told = reading))
            look()
        }
    }

    /** Tells the server of each of these, one after the other, and again until it has heard it. */
    private suspend fun tell() {
        var failed = 0
        while (true) {
            val (what, mark) = marks.map { all -> all.entries.firstOrNull { it.value.told == null && it.value.server == way.value.server } }.first { it != null } ?: continue
            val on = way.value
            if (mark.server != on.server) continue
            val before = wanted.value to answers.value
            val said = asked(on) {
                val find = what.removePrefix(FIND).toLongOrNull().takeIf { what.startsWith(FIND) }
                if (mark.now != Now.PLACED) client.gardenTold(what, mark.now == Now.SEEN) else if (find != null) client.gardenFindPlaced(find) else client.gardenPlaced(what)
            }
            // It may know no such work: then there is nothing to tell it.
            val heard = said.isSuccess || said.isNoSuch
            if (!heard) { again(++failed, before); continue }
            failed = 0
            // It may have been seen while the server was told that it is there.
            marks.update { if (it[what] == mark) it + (what to mark.copy(told = reading)) else it }
            // What stands in its corner is in the picture from now on.
            if (mark.now == Now.PLACED) look()
        }
    }

    /** One read at a time: of two answers the later one is the newer one. So many have begun. */
    private val turn = Mutex()
    private var reading = 0

    /** One read. False: not all of it could be had. */
    internal suspend fun refresh(): Boolean = turn.withLock { read() }

    private suspend fun read(): Boolean {
        val now = ++reading
        val on = way.value
        val answer = asked(on) { client.garden() }
        val at = this.now()
        // That says nothing of the server, which is asked again at once.
        if (answer.wasLeft) return false
        // What the server had been told before it was asked is in its answer.
        if (answer.isSuccess) {
            marks.update { all -> all.filterValues { it.told == null || it.told >= now } }
            all.forEach { it.forget(now) }
        }
        val garden = answer.getOrNull()?.asHere()
        garden?.let { g -> buddy.value.view?.family?.let { _houses.value = GardenHouses(it, g.rooms.keys) } }
        garden?.telling?.let { evening = it.day }
        val was = _state.value.away
        _state.update { it.copy(away = answer.isFailure, missing = answer.isSuccess && garden == null) }
        if (was && answer.isSuccess) answers.update { it + 1 }
        // Where there is none, one is looked for as seldom as anything new in it.
        if (garden == null) return answer.isSuccess
        val key = garden.sheets.garden
        // All of these at once: nobody waits longer for the land than that takes by itself.
        val (land, before, bird) = coroutineScope {
            val land = async { _state.value.land?.takeIf { it.key == key } ?: landOf(key) }
            // With it how small the buddy is out there: nobody sees it grow and shrink again.
            val before = async { garden.sheets.before?.let { small -> _state.value.before?.takeIf { it.key == small } ?: attempt { client.gardenSheet("before") }?.takeIf { it.lives() } } }
            // And with it what Huginn looks like: nobody hears of that one before it can be painted, wherever it is by then.
            val bird = garden.huginn.let { if (it != null) birdOf(it) else { birds.clear(); null } }
            Triple(land.await(), before.await(), bird)
        }
        // The picture first: it says where all the others go.
        _state.update { s ->
            // Something may have been carried or seen while the picture was on its way.
            val here = garden.asHere()
            s.copy(
                readAt = at, after = if (s.garden == null) 0 else at - s.readAt,
                garden = if (bird == null && s.huginn == null) here.copy(huginn = null) else here, huginn = (bird ?: s.huginn)?.takeIf { here.huginn != null }, server = on.server, reads = s.reads + 1, land = land ?: s.land, lit = lit.what != null || land == null && s.lit,
                before = before ?: s.before?.takeIf { garden.sheets.before != null }, bundle = s.bundle?.takeIf { garden.sheets.bundle != null },
                elders = s.elders.filterKeys { "$it" in garden.sheets.elders }, old = s.old.filterKeys { "$it" in garden.sheets.old },
                held = (land ?: s.land).let { its -> s.held.filterKeys { id -> here.news.any { it.id == id } || id in its?.corners.orEmpty() || id.startsWith(FIND) && id.removePrefix(FIND) in its?.finds.orEmpty() } },
                things = s.things.filterKeys { it in garden.looks() }, moving = s.moving.filterKeys { id -> garden.moving.any { it.id == id } },
                hanging = s.hanging.filterKeys { id -> garden.clothes?.pieces.orEmpty().any { it.id == id } },
            )
        }
        var whole = land != null && (before != null || garden.sheets.before == null) && (bird != null || garden.huginn == null)
        // Before all that can wait: until it is here the buddy stands in the rain.
        whole = sheet("over", garden.over?.sheet, { it.over }) { s, it -> s.copy(over = it) } && whole
        whole = sheet("parent", garden.sheets.parent, { it.parent }) { s, it -> s.copy(parent = it) } && whole
        whole = each(garden.sheets.elders.byGeneration(), { it.elders }, client::gardenElder) { s, it -> s.copy(elders = it) } && whole
        whole = each(garden.sheets.old.byGeneration(), { it.old }, client::gardenOld) { s, it -> s.copy(old = it) } && whole
        whole = sheet("cosy", garden.sheets.cosy, { it.cosy }) { s, it -> s.copy(cosy = it) } && whole
        whole = sheet("cake", garden.sheets.cake, { it.cake }) { s, it -> s.copy(cake = it) } && whole
        whole = sheet("lantern", garden.sheets.lantern, { it.lantern }) { s, it -> s.copy(lantern = it) } && whole
        whole = sheet("rockets", garden.sheets.rockets, { it.rockets }) { s, it -> s.copy(rockets = it) } && whole
        whole = sheet("guests", garden.sheets.guests, { it.guests }) { s, it -> s.copy(guests = it) } && whole
        whole = sheet("sunset", garden.sunset?.sheet, { it.sunset }) { s, it -> s.copy(sunset = it) } && whole
        whole = sheet("falling", garden.falling?.sheet, { it.falling }) { s, it -> s.copy(falling = it) } && whole
        whole = sheet("ball", garden.sheets.ball, { it.ball }) { s, it -> s.copy(ball = it) } && whole
        whole = sheet("lifted", garden.sheets.lifted, { it.lifted }) { s, it -> s.copy(lifted = it) } && whole
        whole = sheet("bed", garden.sheets.bed, { it.bed }) { s, it -> s.copy(bed = it) } && whole
        whole = sheet("fire", garden.sheets.fire, { it.fire }) { s, it -> s.copy(fire = it) } && whole
        whole = each(garden.looks(), { it.things }, client::gardenOutside) { s, it -> s.copy(things = it) } && whole
        whole = small(garden.sheets.bush, { it.bush }, client::gardenBush) { s, it -> s.copy(bush = it) } && whole
        whole = small(garden.sheets.bundle, { it.bundle }, client::gardenBundle) { s, it -> s.copy(bundle = it) } && whole
        // Also one that has been put there before anybody could see it here: the picture that says so may be on its way.
        for (thing in garden.home.map { it.thing }.filter { it in _state.value.land?.corners.orEmpty() }) whole = hold(thing, _state.value.land?.night) { client.gardenThing(thing) } && whole
        for (find in garden.finds.filter { "${it.n}" in _state.value.land?.finds.orEmpty() }) whole = hold(find.what, _state.value.land?.night) { client.gardenFind(find.find) } && whole
        if (_state.value.news.isNotEmpty()) {
            if (_state.value.flag?.key != garden.sheets.flag) {
                val flag = attempt { client.gardenFlag() }?.takeIf { it.lives() }
                if (flag == null) whole = false else _state.update { it.copy(flag = flag) }
            }
            // Of all there is for one house it holds the newest up.
            for (work in _state.value.news.filter { !it.carried }.associateBy { it.building }.values.map { it.id }) whole = hold(work) { client.gardenHeld(work) } && whole
        }
        // The last, as nothing waits for these.
        return each(garden.moving.associate { it.id to it.sheet }, { it.moving }, client::gardenMoving) { s, it -> s.copy(moving = it) } and
            each(garden.clothes?.pieces.orEmpty().associate { it.id to it.sheet }, { it.hanging }, client::gardenHanging) { s, it -> s.copy(hanging = it) } and whole
    }

    /** The key of a land whose layers have been here, and were of no use. */
    private var flat: String? = null

    /** The land called [key], in layers; where this client can make nothing of those, in one picture, and they are not asked for again under that key. Null: it could not be had. */
    private suspend fun landOf(key: String): GardenPicture? {
        fun GardenPicture.shows() = takeIf { it.key.isNotBlank() && it.paintable() }
        if (flat != key) {
            val answer = asked { client.gardenInLayers() }
            answer.getOrNull()?.shows()?.let { return it }
            // One that has not come says nothing of what is in it.
            if (answer.isFailure && answer.exceptionOrNull() !is HuginnClient.NotHuginnException) return null
            flat = key
        }
        return attempt { client.gardenLand() }?.shows()
    }

    /** Huginn's sheets as they came, also while one of them is still to come. */
    private val birds = HashMap<String, BuddySheet>()

    /** What it looks like, as [on] says. Null: not all of that could be had. */
    private suspend fun birdOf(on: GardenHuginn): HuginnSheets? {
        val new = listOf("huginn" to on.sheet, "huginn-far" to on.far, "huginn-lamp" to on.lamp.sheet).filter { (of, key) -> birds[of]?.key != key }.map { it.first }
        val had = coroutineScope { new.map { of -> async { of to attempt { client.gardenSheet(of) }?.takeIf { it.lives() } } }.awaitAll() }
        for ((of, sheet) in had) if (sheet != null) birds[of] = sheet
        return if (had.none { it.second == null }) HuginnSheets(birds.getValue("huginn"), birds.getValue("huginn-far"), birds.getValue("huginn-lamp")).takeIf { it.sound } else null
    }

    /** Whether there is somebody to be seen in this, or something that moves. */
    private fun BuddySheet.lives(): Boolean = key.isNotBlank() && paintable() && steps(BuddyClips.NOW).isNotEmpty()

    private fun Map<String, String>.byGeneration(): Map<Int, String> = entries.mapNotNull { (n, key) -> n.toIntOrNull()?.let { it to key } }.toMap()

    /** Sees to it that the sheet of each of those in [keys] is the one that is called so. False: one could not be had. */
    private suspend fun <K> each(keys: Map<K, String>, here: (GardenState) -> Map<K, BuddySheet>, call: suspend (K) -> BuddySheet, put: (GardenState, Map<K, BuddySheet>) -> GardenState): Boolean {
        var whole = true
        for ((of, key) in keys) {
            if (here(_state.value)[of]?.key == key) continue
            val sheet = attempt { call(of) }?.takeIf { it.lives() }
            if (sheet == null) whole = false else _state.update { put(it, here(it) + (of to sheet)) }
        }
        return whole
    }

    /** Of what is held here whether it was fetched at night, where that is another picture. */
    private val lights = HashMap<String, Boolean?>()

    /** Sees to it that what this looks like in somebody's hands is here, by the light there is. Null: it is the same in any. False: it could not be had. */
    private suspend fun hold(what: String, night: Boolean? = null, call: suspend () -> GardenPicture): Boolean {
        if (what in _state.value.held && lights[what] == night) return true
        val held = attempt(call)?.takeIf { it.small() } ?: return false
        lights[what] = night
        _state.update { it.copy(held = it.held + (what to held)) }
        return true
    }

    /** Sees to it that the sheet [of] this name is the one called [key]. Without one there is no use for it. False: it could not be had. */
    private suspend fun sheet(of: String, key: String?, here: (GardenState) -> BuddySheet?, put: (GardenState, BuddySheet?) -> GardenState): Boolean {
        if (here(_state.value)?.key == key) return true
        val sheet = key?.let { attempt { client.gardenSheet(of) }?.takeIf { it.key.isNotBlank() && it.paintable() } ?: return false }
        _state.update { put(it, sheet) }
        return true
    }

    /** The same with a small picture that [call] has. */
    private suspend fun small(key: String?, here: (GardenState) -> GardenPicture?, call: suspend () -> GardenPicture, put: (GardenState, GardenPicture?) -> GardenState): Boolean {
        if (here(_state.value)?.key == key) return true
        val picture = key?.let { attempt(call)?.takeIf { it.small() } ?: return false }
        _state.update { put(it, picture) }
        return true
    }

    /** Has the cloud with [work] in it fetched, unless it is here. It is for looking at only: one that cannot be had is left out. */
    suspend fun tale(work: String) = cloud(work) { client.gardenTale(work) }

    /** The same with something that is on the buddy's mind. */
    suspend fun thought(id: String) = cloud(id) { client.gardenThought(id) }

    /** The same with one of the signs in which Huginn and the buddy tell each other about the day. */
    suspend fun said(id: String) = cloud(saidAs(id)) { client.gardenSaid(id) }

    /** The cover of the book with all that the buddy of this [generation] has made. Null: there is none to be had just now. */
    suspend fun cover(generation: Int): GardenPicture? = attempt { client.gardenCover(generation) }?.takeIf { it.small() }

    /** The book itself, a PDF; what went wrong with that is for whoever has asked for it. */
    suspend fun book(generation: Int): ByteArray = asked { client.gardenBook(generation) }.getOrThrow()

    private val _bubbles = MutableStateFlow<BubblePictures?>(null)

    /** The small pictures for the bubbles round the buddy, once they are here. They are the same on every server that has them. Null: there are none yet. */
    val bubbles: StateFlow<BubblePictures?> = _bubbles.asStateFlow()

    /** The server that has been asked for those, and so often it had come back by then: until it is another, or has been away, it has no new ones. */
    private var pictured: Pair<Int, Int>? = null

    /**
     * Has those fetched, and goes on until they are here: called for by whatever shows them. Nothing is asked for once they are. A server that says it has
     * none is not asked again before the next time.
     */
    suspend fun fetchBubbles() {
        var failed = 0
        while (true) {
            val here = way.value.server to answers.value
            if (_bubbles.value != null && pictured == here) return
            val before = wanted.value to answers.value
            val answer = asked { client.buddyBubbles() }
            val has = answer.getOrNull()
            if (has != null) {
                // The same ones stay the same object: nothing is painted anew for them.
                _bubbles.update { was -> if (was?.key == has.key) was else has.copy(pictures = has.pictures.filterValues { it.small() }).takeIf { it.pictures.isNotEmpty() } ?: was }
                pictured = here
                return
            }
            if ((answer.exceptionOrNull() as? HuginnClient.HuginnException)?.code in 400..499) return
            again(++failed, before)
        }
    }

    private suspend fun cloud(id: String, call: suspend () -> GardenPicture) {
        if (id in _state.value.tales) return
        val tale = attempt(call)?.takeIf { it.small() } ?: return
        _state.update { s -> s.copy(tales = (s.tales + (id to tale)).entries.toList().takeLast(TALES_KEEP).associate { it.key to it.value }) }
    }

    /**
     * Has part [n] of the room of [house] fetched, which is known by [key], and goes on until it is there: called for
     * as long as that part can be seen.
     */
    suspend fun part(house: String, n: Int, key: String) {
        var failed = 0
        while (_state.value.parts[key] == null) {
            visited.first { it }
            val before = wanted.value to answers.value
            val part = attempt { client.gardenRoom(house, n) }?.takeIf { it.key.isNotBlank() && it.paintable() }
            if (part != null) {
                _state.update { s ->
                    val held = s.parts - part.key + (part.key to part)
                    s.copy(parts = held.entries.drop((held.size - PARTS_KEEP).coerceAtLeast(0)).associate { it.key to it.value })
                }
                if (part.key == key) return
                // Something new hangs there since the room was read. Read again, it says so, and this part is asked for by that key.
                refresh()
            }
            again(++failed, before)
        }
    }

    private val _houses = MutableStateFlow<GardenHouses?>(null)

    /** The houses it has by now, for whoever is not in its garden. Null: nobody has asked yet. */
    val houses: StateFlow<GardenHouses?> = _houses.asStateFlow()

    /** Has those of [family] looked up, unless they are known already, and [newest] is one of them: that is where its last work hangs. */
    suspend fun fetchHouses(family: String, newest: String? = null) {
        if (_houses.value?.let { it.family == family && (newest.isNullOrEmpty() || newest in it.all) } == true) return
        asked { client.garden() }.getOrNull()?.let { _houses.value = GardenHouses(family, it.rooms.keys) }
    }

    /** One work, whole, as soon as it can be had. Null: there is no such work. */
    suspend fun work(id: String): GardenWorkView? {
        var failed = 0
        while (true) {
            visited.first { it }
            val before = wanted.value to answers.value
            val work = asked { client.gardenWork(id) }
            if (work.isSuccess || work.isNoSuch) return work.getOrNull()
            again(++failed, before)
        }
    }

    private suspend fun <T : Any> attempt(call: suspend () -> T): T? = asked(what = call).getOrNull()
    private val Result<*>.isNoSuch: Boolean get() = (exceptionOrNull() as? HuginnClient.HuginnException)?.code == 404

    companion object {
        /** Between two reads while nothing is said to have changed. */
        const val POLL_MS = 5 * 60_000L
        const val RETRY_MS = 3_000L
        /** Nothing is asked for again sooner than this, whatever the chances are. */
        const val SOON_MS = 300L
        const val TRIES = 3
        /** More than the widest window sees of a room. */
        const val PARTS_KEEP = 24
        /** As many as an egg is told of. */
        const val TALES_KEEP = 12

        /** The milliseconds since it was made, whatever happens to the hour meanwhile. */
        private fun forward(): () -> Long = TimeSource.Monotonic.markNow().let { from -> { from.elapsedNow().inWholeMilliseconds } }
    }
}
