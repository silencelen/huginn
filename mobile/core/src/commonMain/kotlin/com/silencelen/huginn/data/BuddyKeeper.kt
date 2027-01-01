package com.silencelen.huginn.data

import com.silencelen.huginn.ui.BuddyBrings
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenPlayed
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Clock

/** What a client shows of this server's buddy. */
data class BuddyState(
    /** Null until the server has said. False: it has no buddy (an older one, or switched off). */
    val available: Boolean? = null,
    val view: BuddyView? = null,
    /** The living buddy's pictures, and the egg's while one waits. */
    val sheet: BuddySheet? = null,
    val egg: BuddySheet? = null,
    /** The buddy looking over an edge, and its meadow: only on a client that shows those. */
    val peek: BuddySheet? = null,
    val meadow: BuddyMeadow? = null,
    val act: BuddyAct? = null,
    /** What somebody here has given it last. */
    val gift: BuddyGift? = null,
    /** Huginn is about to bring the first egg, or is at it: the egg has no place of its own until that is over ([BuddyKeeper.brought]). */
    val brings: BuddyBrings? = null,
    /** How many acts there have been, so that each has its own [BuddyAct.id]. */
    val acts: Long = 0,
    /** The server did not answer the last read: this is how it was before. */
    val away: Boolean = false,
    /** Whether this server writes birth certificates. Null: nobody has asked it yet ([BuddyKeeper.certify]). */
    val certifies: Boolean? = null,
    /** Those of the family that have been read here, by generation. */
    val births: Map<Int, BirthCertificate> = emptyMap(),
    /** Who is to be introduced to somebody here ([BuddyKeeper.introduced]), of whatever family that is. */
    val newborn: Newborn? = null,
    /** What it has asked last, once that is answered or over: the same sentence is the last thing it said, and is not news once more. */
    val asked: String? = null,
    /** Up to which line somebody has had the time to read here what it says ([BuddyKeeper.read]). */
    val read: Long? = null,
) {
    /** That, as [next] comes after this. */
    internal fun askedBy(next: BuddyView): String? = if (next.family != view?.family) null else view.idea?.text?.takeIf { it != next.idea?.text } ?: asked

    /** That, as [next] comes after this: another family has lines of its own, and so has one that begins anew. */
    internal fun readBy(next: BuddyView): Long? = read?.takeIf { next.family == view?.family && it <= (next.lines.lastOrNull()?.seq ?: 0) }

    /** The bubble with the last thing it said, while that is news and until it has been read here. Not what it asks: that has a place of its own for as long as it is open, and is over after that. */
    fun said(nowMs: Long): BuddyLine? = view?.let { v -> BuddyWords.said(v, nowMs)?.takeIf { (it.text != asked || it.text == v.idea?.text) && (read == null || it.seq > read) } }

    /** The generation of the one that has hatched here, once its egg is open, until it has been introduced. */
    val born: Int? get() = newborn?.generation?.takeIf { it == view?.buddy?.generation && newborn.family == view.family && opening == null }

    /**
     * Who stands at home now: an egg while it opens, the buddy, or the egg of a server that
     * has none yet. Null: there is nothing to show. A buddy whose picture did not come is not
     * the egg it laid.
     */
    val atHome: BuddySheet? get() = opening?.sheet ?: sheet ?: egg?.takeIf { view?.buddy == null }

    /** Who is there over an edge: the same, only that a buddy looks over it and an egg stands on it. */
    val onEdge: BuddySheet? get() = opening?.sheet ?: peek ?: egg?.takeIf { view?.buddy == null }

    /** The egg that is opening. It is the only one on stage: the old buddy has gone to the garden. */
    val opening: BuddyAct? get() = act?.takeIf { it.clip == BuddyClips.HATCHING }

    val asleep: Boolean get() = view?.buddy?.mood?.pose == "asleep"

    /** Whether it feels like playing. It naps while it does not. */
    val keen: Boolean get() = view?.buddy?.mood?.keen != false

    /** It is on a journey: what is seen of it is a sign that stands at its place. */
    val travels: Boolean get() = view?.buddy?.mood?.pose == "away"

    /** What it would like to make, while it asks about that by itself: not in its sleep, nor when it is to be quiet. */
    val asks: BuddyIdea? get() = view?.takeIf { !asleep && it.hush == null }?.idea

    /** There is an egg, and what comes out of that is not there yet. Null: nobody knows yet. */
    val inEgg: Boolean? get() = view?.let { it.buddy == null || !it.hatched }

    /** Whether its garden can have a town: once somebody has hatched, on a server that has towns. Null: that is not known yet. */
    val takesTown: Boolean? get() = if (available == false) false else view?.let { it.hatched && it.settings.zone != BuddySettings.UNSAID }
}

/** Something it does once, over whatever it was doing: its answer to a touch, or the egg opening. */
data class BuddyAct(val id: Long, val clip: String, val sheet: BuddySheet)

/** Something it has been given on this device, and has taken: [clothes] to put on or to take off, or a treat. Each has its own [id]. */
data class BuddyGift(val id: Long, val clothes: Boolean)

/**
 * Whether the digest's buddy [b] is something a client showing [view] has not seen yet.
 * Its pose is not: the digest's may be older than the view's, and on a busy server the
 * two would take turns being new. The next read brings it.
 */
internal fun isNews(view: BuddyView?, b: WatchBuddy?): Boolean {
    val shown = view?.buddy
    if (b == null || shown == null) return b != null || shown != null
    return b.generation != shown.generation || b.stage != shown.stage ||
        (b.line?.seq ?: 0) > (view.lines.lastOrNull()?.seq ?: 0) ||
        b.treat?.seq != view.treat?.seq || b.treat?.state != view.treat?.state || b.idea != view.idea?.seq || b.egg != (view.egg != null) ||
        b.canHatch != null && b.canHatch != view.canHatch
}

/**
 * This client's half of the buddy: follows the server's, holds the pictures it is
 * showing, and passes on what the person does to it.
 *
 * ⚠ ONE CALL AT A TIME ([turn]). Every answer is the whole view, and the last one
 * in wins. A poll asked before a hatch and answered after it would put the egg back
 * until the next poll, so a poll and a verb never overlap.
 *
 * A touch is answered on screen at once and told to the server after: a pet that
 * waited for the network would not feel like one.
 */
class BuddyKeeper(
    private val client: HuginnClient,
    /** What this client is, for the server's own count of visits: `desktop` or `android`. */
    private val kind: String,
    /** Whether the person is there. A window left open on an empty desk visits nobody. */
    private val present: () -> Boolean = { true },
    /** How long between two reads while nothing goes on. */
    private val pollMs: Long = POLL_MS,
    /** This client shows the buddy looking over an edge, and in its meadow. */
    private val looksOut: Boolean = false,
    /** The first of those alone. */
    private val peeks: Boolean = looksOut,
    /** Where this device keeps who is to be introduced here. Null: it is forgotten with the app. */
    private val note: NewbornNote? = null,
    /** The time of day, which is not what [now] has to be. */
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val now: () -> Long,
) {
    private val _state = MutableStateFlow(BuddyState())
    val state: StateFlow<BuddyState> = _state.asStateFlow()

    private val turn = Mutex()
    private val news = Channel<Unit>(Channel.CONFLATED)
    /** The servers this client has talked to, counted, and the times it has gone to one by another address. */
    private data class Way(val server: Int = 0, val road: Int = 0)
    private val way = MutableStateFlow(Way())
    /** Reads in a row that got no answer, and when the last of them did not. */
    private data class Failed(val times: Int = 0, val at: Long = 0)
    private val failed = MutableStateFlow(Failed())
    /** When the last read was answered. */
    private var readAt = 0L
    /** The last news this client has read for. */
    private val readFor = MutableStateFlow<WatchBuddy?>(null)
    /** How many wait for their person, as the last digest had it. */
    private val waiting = MutableStateFlow<Int?>(null)
    /** Sheets seen lately: a buddy goes back and forth between a few poses all day. */
    private val held = LinkedHashMap<String, BuddySheet>()
    /** The server knows, for this visit, in which zone its person is. */
    private var zoned = false
    /** Whether [note] has been read. */
    private var noted = false
    /** Whose certificate this server was asked for and did not have: that of the living one, in its family. */
    private var without: Newborn? = null
    /** Held while a pet is on its way to the server. */
    private val petting = Mutex()
    private var petSentAt = 0L

    /** Follows the buddy for as long as [onScreen] says it can be seen here. */
    suspend fun followWhile(onScreen: Flow<Boolean>) = onScreen.collectLatest { if (it) follow() }

    /** Reads the buddy until cancelled. */
    internal suspend fun follow() {
        zoned = false
        while (true) {
            // Whatever was news until now is in this read.
            news.tryReceive()
            refresh()
            withTimeoutOrNull(pauseMs()) {
                news.receive()
                // Never right after a read that failed, as a digest can come every second, unless the server is back.
                val f = failed.value
                if (f.times > 0) withTimeoutOrNull(f.at + pollMs - now()) { failed.first { it != f } }
            }
        }
    }

    /**
     * This client is about to talk to another server, which is one with another token, and says [forget] once it does:
     * what is asked of this one ends with it.
     */
    fun leave() = way.update { it.copy(server = it.server + 1) }

    /**
     * The same server by another address from here on, as when a phone leaves the house. What is on its way by the last
     * one is not waited for: that is left because it does not answer, more often than not. What waits for its turn goes
     * by the new one, and the buddy is where it was.
     */
    fun rerouted() {
        way.update { it.copy(road = it.road + 1) }
        failed.value = Failed()
        news.trySend(Unit)
    }

    /** Another server from here on: what was seen of the last one's buddy is not this one's. */
    suspend fun forget() {
        leave()
        turn.withLock {
            failed.value = Failed()
            readFor.value = null
            waiting.value = null
            zoned = false
            _state.update { BuddyState(acts = it.acts, newborn = it.newborn) }
        }
        news.trySend(Unit)
    }

    /** How long the next read can wait. A server that keeps failing is asked less and less often. */
    internal fun pauseMs(): Long {
        val s = _state.value
        val times = failed.value.times
        return when {
            times > 0 -> minOf(pollMs shl (times - 1).coerceAtMost(8), ABSENT_MS)
            s.available == false -> ABSENT_MS
            s.view?.speaking == true || s.view?.treat?.state == "cooking" -> BUSY_MS
            else -> pollMs
        }
    }

    /**
     * The watch digest: read again when it says something this client is not showing yet.
     * Once for each piece of news: a read that failed, or did not bring it, is not asked for
     * again by the same news.
     *
     * @param waits so many sessions wait for their person: that number is on its sign, and read with each change of it
     */
    fun onDigest(b: WatchBuddy?, waits: Int? = null) {
        if (waits != null && waiting.getAndUpdate { waits }.let { it != null && it != waits }) news.trySend(Unit)
        // It has a buddy, though nobody here may have looked at it yet.
        if (b != null) _state.update { if (it.available == true) it else it.copy(available = true) }
        val said = b?.copy(name = "", pose = "", mood = "", popOut = false, wander = false, sheet = null, calls = null) ?: NOBODY
        if (!isNews(_state.value.view, b) || readFor.value == said) return
        readFor.value = said
        news.trySend(Unit)
    }

    /** The server can be reached again. What is shown here may be old after reads that failed, and where there was no buddy there may be one: read now. */
    fun onReconnect() {
        if (failed.value.times > 0) failed.value = Failed(1, now() - pollMs)
        else if (_state.value.available != false) return
        news.trySend(Unit)
    }

    /**
     * Does [what] once it is its turn, and fails when the address it went by is left meanwhile ([rerouted]). Null: the
     * server it was meant for has been left ([leave]).
     *
     * ⚠ NEITHER IS WAITED FOR. AND NOTHING THAT WAS ASKED OF ONE SERVER IS ASKED OF THE NEXT: an egg hatches once, and a
     * treat is paid for.
     */
    private suspend fun <T> here(what: suspend () -> T): Result<T>? {
        val server = way.value.server
        return turn.withLock {
            val on = way.value
            if (on.server != server) null else goingBy(way, on, what).takeUnless { it.wasLeft && way.value.server != server }
        }
    }

    /** One read. A server that does not answer changes nothing: the last picture stays. */
    suspend fun refresh() { here { read() } }

    /** Reads it for somebody who does not look at it, as in the settings: that is no visit. What has been read a moment ago is new enough. */
    suspend fun glance() {
        if (_state.value.let { it.view != null && !it.away } && now() - readAt < pollMs) return
        here { read(visit = false) }
    }

    private suspend fun read(visit: Boolean = true) {
        val here = visit && present()
        val r = attempt { client.buddy(kind.takeIf { here }) }
        answered(r.isSuccess)
        if (r.isSuccess) readAt = now()
        val view = r.getOrNull()
        if (view != null) { show(view); if (here) isHere(view) else if (visit) zoned = false } else if (r.isSuccess) {
            _state.update { BuddyState(available = false, acts = it.acts, newborn = it.newborn) }
            // Should it have one again, the digest that says so may be the one of before.
            readFor.value = null
        }
    }

    /**
     * Its person has come, with this client: its nights are where they are. Said once for each visit, and not whenever
     * the server has another zone: two clients that are open in two of them would tell it that in turns.
     */
    private suspend fun isHere(view: BuddyView) {
        if (zoned || !view.hatched) return
        val zone = localZone()
        val told = if (view.settings.tz == zone) null else attempt { client.buddyZone(zone) }
        told?.getOrNull()?.let { show(it) }
        // A server that has no use for this zone is not asked again. One that has not answered is.
        zoned = told == null || told.isSuccess || told.exceptionOrNull() is HuginnClient.HuginnException
    }

    private fun answered(yes: Boolean) {
        failed.update { if (yes) Failed() else Failed(it.times + 1, now()) }
        _state.update { it.copy(away = !yes) }
    }

    /** Takes [view] in, with its pictures. One that cannot be had just now is asked for again with the next read. */
    private suspend fun show(view: BuddyView) {
        // What was seen of another server's family says nothing about this one.
        val last = _state.value.takeIf { it.view?.family == view.family }
        val same = last != null && last.view?.buddy?.generation == view.buddy?.generation
        val sheet = view.sheets.buddy?.let { sheetFor(it, "buddy") }
        val egg = view.sheets.egg?.let { sheetFor(it, "egg") }
        val peek = view.sheets.peek?.takeIf { peeks }?.let { sheetFor(it, "peek") }
        val meadow = view.sheets.meadow?.takeIf { looksOut }?.let { meadowFor(it) }
        // It hatched since the last answer, here or on another client: the egg that
        // was on screen opens before the new buddy is shown.
        val hatched = last != null && (view.buddy?.generation ?: 0) > (last.view?.buddy?.generation ?: 0)
        val opening = last?.egg?.takeIf { hatched && view.sheets.egg == null && it.steps(BuddyClips.HATCHING).isNotEmpty() }
        val brings = when {
            view.buddy != null || view.sheets.egg == null -> null
            // Seen on another of their devices meanwhile, and not here: then the egg is there.
            last?.brings != null -> last.brings.takeIf { view.comes != null || cameTo == view.family }
            last?.egg == null && egg != null -> brings(view)
            else -> null
        }
        meets(view)
        _state.update {
            val next = it.copy(
                available = true, view = view,
                // The last picture stays until the new one can be had.
                sheet = sheet ?: last?.sheet?.takeIf { same && view.sheets.buddy != null },
                egg = egg ?: last?.egg?.takeIf { view.sheets.egg != null },
                peek = peek ?: last?.peek?.takeIf { same && view.sheets.peek != null },
                meadow = meadow ?: last?.meadow,
                act = if (same) it.act else null, brings = brings, asked = it.askedBy(view), read = it.readBy(view),
                // Of another family there are other certificates.
                certifies = it.certifies.takeIf { last != null }, births = if (last != null) it.births else emptyMap(),
            )
            if (opening != null) next.acting(BuddyClips.HATCHING, opening) else next
        }
    }

    /**
     * Whether whoever is to be introduced here is there, as this [view] says. Nobody is any more where the press on its egg came to
     * nothing, where there is one after it by now, or where all that was longer ago than [NEWS_MS]. One of another family waits for that.
     */
    private suspend fun meets(view: BuddyView) {
        if (!noted) { noted = true; attempt { note?.read() }.getOrNull()?.let { was -> _state.update { it.copy(newborn = it.newborn ?: was) } } }
        val whom = _state.value.newborn?.takeIf { it.family == view.family } ?: return
        val at = view.buddy?.bornAt ?: 0
        if (whom.generation != (view.buddy?.generation ?: 0) || at > 0 && clock() - at > NEWS_MS) introduces(null)
    }

    private suspend fun introduces(whom: Newborn?) {
        _state.update { it.copy(newborn = whom) }
        attempt { note?.write(whom) }
    }

    /** The family whose first egg has been seen to come here. */
    private var cameTo: String? = null

    /** What the first egg comes with. Null: it is there already, or not all of that can be had, and then it is simply there. */
    private suspend fun brings(view: BuddyView): BuddyBrings? {
        if (view.comes == null) return null
        val raven = view.sheets.raven?.let { sheetFor(it, "raven") } ?: return null
        val cloth = view.sheets.cloth?.let { sheetFor(it, "cloth") } ?: return null
        return BuddyBrings(raven, cloth).takeIf { it.sound }
    }

    /** Somebody has seen Huginn set the egg down. A server that does not hear of it has it brought once more, another time. */
    suspend fun came() {
        cameTo = _state.value.view?.family
        here { client.buddyCame().let { answered(true); show(it) } }
    }

    /** That is over here: from now on the egg is in its place. */
    fun brought() = _state.update { it.copy(brings = null) }

    /** The sheet called [key]: held, or fetched. Null when it cannot be had just now. */
    private suspend fun sheetFor(key: String, of: String): BuddySheet? {
        held[key]?.let { return it }
        // It may have changed its pose since the view was made: what comes is newer, under its own key.
        val clip = if (of == "egg") BuddyClips.WAITING else BuddyClips.NOW
        val got = attempt { client.buddySheet(of) }.getOrNull()
            ?.takeIf { it.key.isNotBlank() && it.paintable() && it.steps(clip).isNotEmpty() } ?: return null
        held[got.key] = got
        while (held.size > SHEETS_KEEP) held.remove(held.keys.first())
        return got
    }

    /** The meadow called [key]: the one that is there, or fetched. It changes twice a day. */
    private suspend fun meadowFor(key: String): BuddyMeadow? =
        _state.value.meadow?.takeIf { it.key == key } ?: attempt { client.buddyMeadow() }.getOrNull()?.takeIf { it.key.isNotBlank() && it.paintable() }

    private fun act(clip: String) = _state.update { s ->
        val sheet = s.sheet?.takeIf { it.steps(clip).isNotEmpty() }
        // An egg that is opening is not interrupted.
        if (sheet == null || s.act?.clip == BuddyClips.HATCHING) s else s.acting(clip, sheet)
    }

    private fun BuddyState.acting(clip: String, sheet: BuddySheet) = copy(acts = acts + 1, act = BuddyAct(acts + 1, clip, sheet))

    /** Line [seq] has been before somebody here for as long as it takes to read it: it need not stand there any longer. */
    fun read(seq: Long) = _state.update { if (seq > (it.read ?: 0)) it.copy(read = seq) else it }

    /** The clip of act [id] has been shown to its end. */
    fun acted(id: Long) = _state.update { if (it.act?.id == id) it.copy(act = null) else it }

    /** Whoever hatched here has been introduced: its certificate comes by itself once, and not again. */
    suspend fun introduced() = introduces(null)

    /**
     * Finds out whether this server writes birth certificates, by what is written on that of the living one, which is the one that is
     * asked for next: where it has none nothing is to hint at one. Its answer is waited for ([insisting]). A server that has them is not
     * asked again, one that has not is with the next buddy.
     */
    suspend fun certify() {
        val living = _state.value.view?.let { v -> v.buddy?.let { Newborn(v.family, it.generation) } } ?: return
        if (_state.value.certifies != true && without != living) insisting { birth(living.generation, pictures = false) }
    }

    /** What the server answers to [ask] in the end. One that does not is asked again, and less and less often. Null: it has none. */
    suspend fun <T> insisting(ask: suspend () -> Pair<T?, String?>): T? {
        var pause = AGAIN_MS
        while (true) {
            val (got, why) = ask()
            if (why == null) return got
            delay(pause)
            pause = (pause * 2).coerceAtMost(ABSENT_MS)
        }
    }

    /**
     * The birth certificate of the one of this [generation], and why it cannot be had. Neither: this server has none of it, or has been
     * left meanwhile. What is on one does not change, so it is read once, and its [pictures] when somebody is to see them. Like [towns] it
     * takes no [turn]: nothing the buddy does waits for it.
     */
    suspend fun birth(generation: Int, pictures: Boolean = true): Pair<BirthCertificate?, String?> {
        val asked = _state.value
        val held = asked.births[generation]
        if (held != null && (held.whole || !pictures)) return held to null
        val server = way.value.server
        while (true) {
            val on = way.value
            if (on.server != server) return null to null
            val r = goingBy(way, on) { certificate(generation, held, pictures) }
            if (r.wasLeft && way.value != on) continue
            r.exceptionOrNull()?.let { return null to why(it) }
            val got = r.getOrNull()
            // The living one has one on every server that has any.
            val known = got != null || generation == asked.view?.buddy?.generation
            if (got == null && known) asked.view?.let { without = Newborn(it.family, generation) }
            _state.update { s ->
                if (s.view?.family != asked.view?.family || !known) s
                else s.copy(certifies = got != null, births = if (got != null) s.births + (generation to got) else s.births)
            }
            return got to null
        }
    }

    /** As much of it as is not [held]. */
    private suspend fun certificate(generation: Int, held: BirthCertificate?, pictures: Boolean): BirthCertificate? {
        val birth = held?.birth ?: client.gardenBirth(generation)?.takeIf { it.generation == generation } ?: return null
        if (!pictures) return BirthCertificate(birth)
        suspend fun picture(parent: Boolean) = attempt { client.gardenNewborn(generation, parent) }.getOrNull()?.takeIf { it.paintable() && it.steps(BuddyClips.NOW).isNotEmpty() }
        return BirthCertificate(birth, own = held?.own ?: picture(parent = false), parent = if (birth.parent == null) null else held?.parent ?: picture(parent = true))
    }

    /**
     * Petting it. Seen at once, every time; told to the server once in a while, and not
     * again before it has answered: strokes are not saved up for a slow one.
     */
    suspend fun pet(): String? {
        act(BuddyClips.PETTED)
        if (!petting.tryLock()) return null
        try {
            val t = now()
            if (t - petSentAt in 0 until PET_EVERY_MS) return null
            petSentAt = t
            return verb { client.buddyTouch("pet") }
        } finally {
            petting.unlock()
        }
    }

    /** Poking it. It may answer with a line, which comes a few seconds later. */
    suspend fun poke(): String? {
        act(BuddyClips.POKED)
        return verb { client.buddyTouch("poke") }
    }

    /** Somebody has played this with it. */
    suspend fun played(it: GardenPlayed): String? = verb { client.buddyPlay(it.kind.wire, it.hops?.let(::JsonPrimitive) ?: it.done?.let(::JsonPrimitive)) }

    /**
     * Hatching the egg, with the zone it is to keep its days and nights by. One that another
     * client has hatched meanwhile is no failure: it is what was asked for. Whoever comes out of it is introduced here, and nowhere else.
     */
    suspend fun hatch(): String? = verb {
        // Noted first: its answer can get lost, and the app can be closed before there is one.
        _state.value.view?.let { introduces(Newborn(it.family, (it.buddy?.generation ?: 0) + 1)) }
        client.buddyHatch(kind, localZone())
    }?.takeIf { _state.value.view?.canHatch != false }

    /** Quiet for [minutes], or talking again when null. */
    suspend fun hush(minutes: Int?): String? = verb { client.buddyHush(minutes) }

    /** Puts on [outfit], or takes its clothes off when null. */
    suspend fun dress(outfit: String?): String? = verb { client.buddyDress(outfit) }.also { if (it == null) takes(clothes = true) }

    /** It has been given that. Without a buddy there is nobody to take it: the server has been left meanwhile. */
    private fun takes(clothes: Boolean) = _state.update { if (it.view?.buddy == null) it else it.copy(acts = it.acts + 1, gift = BuddyGift(it.acts + 1, clothes)) }

    /** Its garden is in [place] from now on, or in no town when null. */
    suspend fun place(place: BuddyPlace?): String? = verb { client.buddyPlace(place) }

    /**
     * The towns of that [name], and why there are none to pick from. Neither, when their server has been left meanwhile. It
     * takes no [turn]: this shows nothing of the buddy, and may take as long as the service that knows the towns.
     */
    suspend fun towns(name: String): Pair<BuddyPlaces?, String?> {
        val server = way.value.server
        while (true) {
            val on = way.value
            if (on.server != server) return null to null
            val r = goingBy(way, on) { client.buddyPlaces(name) }
            // By another address it is the same server, and knows the same towns.
            if (!r.wasLeft || way.value == on) return r.getOrNull() to r.exceptionOrNull()?.let(::why)
        }
    }

    /**
     * Gives it a treat. The answer's `warning` is what the person has to say yes to
     * before the same treat is asked for again with [confirmed]; the second value is
     * why nothing happened. Neither, when its server has been left meanwhile.
     */
    suspend fun treat(size: String, confirmed: Boolean = false): Pair<BuddyTreatAnswer?, String?> = given { client.buddyTreat(size, confirmed) }.also { (answer) -> if (answer?.needsConfirm == false) takes(clothes = false) }

    /** The answer to its idea [seq]: [go], and it makes that now, as from a treat. Or it lets it be: one that is over already is just that, and no failure. */
    suspend fun idea(seq: Long, go: Boolean, confirmed: Boolean = false): Pair<BuddyTreatAnswer?, String?> =
        given { client.buddyIdea(seq, go, confirmed) }.let { (answer, why) ->
            if (go && answer?.needsConfirm == false) takes(clothes = false)
            answer to why?.takeIf { go || _state.value.view?.idea?.seq == seq }
        }

    private suspend fun given(call: suspend () -> BuddyTreatAnswer): Pair<BuddyTreatAnswer?, String?> {
        val r = here { call() } ?: return null to null
        val refused = r.exceptionOrNull()
        // One that is refused may be about something that is over, and only this client does not know it.
        if (r.getOrNull()?.needsConfirm == false || refused is HuginnClient.HuginnException && refused.code == 409) refresh()
        return r.getOrNull() to refused?.let { why(it) }
    }

    /** One verb: its answer is the new view. Returns why it did not happen, or null; of a server that has been left there is nothing to say. */
    private suspend fun verb(call: suspend () -> BuddyView): String? {
        var done = false
        val r = here { call().let { view -> done = true; answered(true); show(view) } } ?: return null
        // Once it has answered it is done, whatever becomes of its pictures.
        val reason = r.exceptionOrNull()?.takeIf { !done } ?: return null
        // "Already hatched" and "not hatched" mean this client was behind.
        if (reason is HuginnClient.HuginnException && reason.code == 409) refresh()
        return why(reason)
    }

    private fun why(t: Throwable): String = (t as? HuginnClient.HuginnException)?.message ?: "This server did not answer"

    companion object {
        const val POLL_MS = 15_000L
        /** While it is thinking of something to say, or making something. */
        const val BUSY_MS = 3_000L
        /** On a server without a buddy: it may be updated while this client is open. */
        const val ABSENT_MS = 5 * 60_000L
        /** What had no answer is asked for again after so long the first time. */
        const val AGAIN_MS = 4_000L
        /** For so long whoever has hatched is news. */
        const val NEWS_MS = 24 * 60 * 60_000L
        /** Stroking it is many pets a second on screen, and one to the server. */
        const val PET_EVERY_MS = 3_000L
        const val SHEETS_KEEP = 10
        /** A digest without a buddy, as news. */
        private val NOBODY = WatchBuddy(generation = 0)
    }
}
