package com.silencelen.huginn.data

import com.silencelen.huginn.ui.GraphLayout
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Joins what is new on a session's map to the map that is held (docs/reference/api.md, "The map of a run"). */
object MapNews {
    /** The map with the news in it, or null when they do not belong to it: then the whole is asked for. */
    fun join(held: SessionGraph, news: SessionGraph): SessionGraph? {
        val counts = news.counts ?: return null
        if (news.rev == null || news.since == null || news.since != held.rev) return null
        val nodes = nodes(held.nodes, news.nodes, counts.nodes) ?: return null
        val agents = byId(held.agents, news.agents, counts.agents, GraphAgent::id) ?: return null
        val workflows = byId(held.workflows, news.workflows, counts.workflows, GraphWorkflow::id) ?: return null
        return news.copy(
            name = news.name.ifEmpty { held.name },
            sessionId = news.sessionId ?: held.sessionId,
            nodes = nodes,
            agents = if (agents === held.agents) agents else agents.sortedWith(compareBy({ it.spawnTs ?: 0L }, { it.id })),
            workflows = workflows,
            delta = false, since = null, counts = null,
        )
    }

    /** Each block at the place its id names ("n12" is the 13th), then as many as there are now: the last ones of a running turn can go. */
    private fun nodes(held: List<GraphNode>, news: List<GraphNode>, count: Int): List<GraphNode>? {
        if (news.isEmpty() && held.size == count) return held
        val out = held.toMutableList()
        val placed = news.map { n -> (n.id.takeIf { it.startsWith("n") }?.drop(1)?.toIntOrNull() ?: return null) to n }
        for ((at, node) in placed.sortedBy { it.first }) {
            if (at < 0 || at > out.size) return null
            if (at == out.size) out += node else out[at] = node
        }
        if (count < 0 || out.size < count) return null
        return if (out.size == count) out else out.subList(0, count).toList()
    }

    private fun <T> byId(held: List<T>, news: List<T>, count: Int, id: (T) -> String): List<T>? {
        if (news.isEmpty()) return held.takeIf { it.size == count }
        val all = LinkedHashMap<String, T>(held.size + news.size)
        for (x in held) all[id(x)] = x
        for (x in news) all[id(x)] = x
        return all.values.toList().takeIf { it.size == count }
    }

    /** Seconds a session or an agent counts as working after its last word: the server's own number. */
    const val WORKS_FOR_S: Long = 90

    /** Whether there is a map in the answer at all: `{}` and what else stands in the way of a server decodes to one of zeros. */
    fun isMap(g: SessionGraph): Boolean = g.generatedAt > 0 || g.sessionId != null || g.cursor.size > 0

    /**
     * The held map as the server would tell it at [nowS], by its own clock, when nothing was written meanwhile. "Unchanged"
     * goes by bytes alone, and to come to rest or to stall takes no byte. The same object when nothing of that kind happened.
     */
    fun asOf(g: SessionGraph, nowS: Long): SessionGraph {
        fun works(lastS: Long) = nowS - lastS <= WORKS_FOR_S
        val rests = g.rate.activeRecently && !works(g.rate.lastActivityTs ?: g.generatedAt)
        fun stalled(a: GraphAgent) = a.status == "running" && !works(a.updatedAt.takeIf { it > 0 } ?: g.generatedAt)
        val agents = if (g.agents.none(::stalled)) g.agents else g.agents.map { a ->
            if (stalled(a)) a.copy(status = if (a.spawnNodeId != null) "stalled" else "orphan") else a
        }
        // Without a list of them (none was sent) their number is as old as the answer it came with.
        val live = if (agents.isNotEmpty()) agents.count { it.status == "running" } else g.totals.activeAgents.takeIf { works(g.generatedAt) } ?: 0
        if (!rests && agents === g.agents && live == g.totals.activeAgents) return g
        return g.copy(rate = if (rests) g.rate.copy(activeRecently = false) else g.rate, agents = agents, totals = g.totals.copy(activeAgents = live))
    }
}

/** How far the server is in counting a long session. */
data class Counting(val readBytes: Long = 0, val totalBytes: Long = 0) {
    /** Null while nothing of it is read: others are before it. Never 100 while it still counts. */
    val percent: Int? get() =
        if (readBytes <= 0 || totalBytes <= 0) null else (readBytes.toDouble() / totalBytes * 100).toInt().coerceIn(0, 99).takeIf { it > 0 }
}

/** What is to be said about the numbers of a session, beside the numbers. All as it should be: every field at its default. */
data class MapStanding(
    /** The server is counting the session, for the first time or again. */
    val counting: Counting? = null,
    /** The last questions had no answer that is of any use. */
    val unanswered: Boolean = false,
    /** There was one to the last of them, and it was no map, or one that does not belong to what is held. */
    val unfit: Boolean = false,
    /** When the numbers that are held were last right, by this device's clock. Only while they may not be any more. */
    val numbersFromMs: Long? = null,
    /** Why there are no numbers, in the server's words: a plain shell, or a first prompt not yet sent. */
    val note: String? = null,
    /** How far the server's clock is ahead of this device's, when one of them is wrong. */
    val clockAheadMs: Long = 0,
    /** The part of the week of the last answer: one that says "unchanged" or "still counting" has it as well, and no map. */
    val week: WeekShare? = null,
)

/**
 * The maps that were looked at last, by conversation: who goes back to a session has only the news of it sent. A session
 * that has another name by now is still the same conversation. At most [most] of them and at most [items] blocks and agents
 * in all; the last one is always kept.
 */
class MapShelf(private val most: Int = 3, private val items: Int = 8_000) {
    internal class Kept(val conversation: String, val overview: SessionOverview?, val held: SessionGraph, val told: SessionGraph, val layout: GraphLayout.Result, val rightAtMs: Long?, val aheadMs: Long, val week: WeekShare?)

    private val kept = MutableStateFlow<List<Kept>>(emptyList())
    val size: Int get() = kept.value.size

    /** The last answer of all did not say how much of the week it was: that of an older server. */
    @Volatile internal var older = false

    internal fun find(conversation: String): Kept? = kept.value.firstOrNull { it.conversation == conversation }

    internal fun put(one: Kept) = kept.update { was ->
        var left = items
        (listOf(one) + was.filter { it.conversation != one.conversation }).take(most)
            .filterIndexed { i, k -> left -= k.held.nodes.size + k.held.agents.size; i == 0 || left >= 0 }
    }
}

/**
 * What is known of the open session's run, and how it is kept current: the header, the map, and what is to be said about
 * them. Both clients ask through it, each in a loop of its own (OverviewCadence has the pace), and say with [look] that
 * somebody looks at it again after a while in which nothing was asked.
 *
 * The whole map is sent once. After that each question names what is held (its cursor and `rev`), and what is new is joined to
 * it off the caller's thread. An older server sends the whole whenever something changed, and that is taken as it always was.
 *
 * Numbers that were right once stay until there are better ones. [standing] says when they are not current: the server is
 * counting the session again, or does not answer. They go when they are another conversation's.
 *
 * One loop at a time calls it, on one thread at a time.
 */
class SessionMap(
    private val shelf: MapShelf = MapShelf(),
    private val nowMs: () -> Long,
    private val work: CoroutineContext = Dispatchers.Default,
    private val time: TimeSource = TimeSource.Monotonic,
) {
    private val _overview = MutableStateFlow<SessionOverview?>(null)
    val overview: StateFlow<SessionOverview?> = _overview.asStateFlow()
    private val _graph = MutableStateFlow<SessionGraph?>(null)
    val graph: StateFlow<SessionGraph?> = _graph.asStateFlow()
    private val _layout = MutableStateFlow(GraphLayout.Result())

    /** Where the map's lines go. It takes a while for a long session, so it is made off the drawing thread; an old one stays until then. */
    val layout: StateFlow<GraphLayout.Result> = _layout.asStateFlow()
    private val _standing = MutableStateFlow(MapStanding())
    val standing: StateFlow<MapStanding> = _standing.asStateFlow()
    private val _older = MutableStateFlow(false)

    /** This server is known not to say how much of the week a session was, nor when it worked. Until one is asked nobody knows. */
    val older: StateFlow<Boolean> = _older.asStateFlow()

    /** The session that is open. */
    var name: String? = null
        private set

    /** Which [open] it is: an answer to a question from before the last one is nobody's. */
    private var visit = 0

    /** The map as the server sent it. [graph] is this one as of now ([MapNews.asOf]); what is new is joined to this one. */
    private var held: SessionGraph? = null
    private var rightAtMs: Long? = null

    /** How far the server's clock is ahead, as near as an answer tells it. [MapStanding.clockAheadMs] is for a clock that is wrong. */
    private var aheadMs = 0L

    /** This device's clock when the last answer came, and a stopwatch from then on. */
    private var looked: Pair<Long, TimeMark>? = null
    private var missed = 0
    private var repaired: TimeMark? = null

    private val heldConversation: String? get() = held?.sessionId ?: _overview.value?.sessionId

    /** Whether what is held can be of [conversation] ([open]): nothing held, or its own, or nobody knows. */
    fun holds(conversation: String?): Boolean = conversation == null || heldConversation.let { it == null || it == conversation }

    /**
     * [name] is on screen now, with what was kept of its conversation, or nothing.
     *
     * @param conversation the session's conversation as the list has it: null when the list does not know the session (yet),
     *   empty when it knows that there is none.
     */
    fun open(name: String, conversation: String?) {
        this.name = name
        visit++
        val had = conversation?.let { shelf.find(it) }
        held = had?.held
        rightAtMs = had?.rightAtMs
        // What was known of the clocks then; an answer since then knows it better.
        if (looked == null) had?.let { aheadMs = it.aheadMs }
        missed = 0
        repaired = null
        // First of all how old they are, or for a moment they would be drawn as those of now.
        _standing.value = MapStanding(clockAheadMs = _standing.value.clockAheadMs, numbersFromMs = had?.rightAtMs?.takeIf(::old), week = had?.week)
        _older.value = shelf.older
        _overview.value = had?.overview
        _layout.value = had?.layout ?: GraphLayout.Result()
        _graph.value = had?.told
    }

    /**
     * Somebody looks at the session again, and it may be hours since anything was asked: numbers that old carry their time
     * until there is an answer. Each question begins with it as well.
     */
    fun look() {
        val from = numbersFrom()?.takeIf(::old) ?: return
        _standing.update { it.copy(numbersFromMs = from) }
    }

    /** By how far, whichever way: a clock that was put back makes nothing newer. */
    private fun old(fromMs: Long) = abs(nowMs() - fromMs) > OLD_MS

    /**
     * The header is what is asked while the session is counted for the first time: it says how far that is, and the
     * map is not asked for before it is counted.
     */
    val headerFirst: Boolean get() = held == null && _standing.value.counting != null

    /** Asks for the header. The goals and notes that came with the answer, or null when none did. */
    suspend fun header(name: String, ask: suspend () -> SessionOverview): SessionMeta? {
        val at = visit
        if (name == this.name) look()
        val o = try {
            ask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (here(name, at)) failed(e, counts = headerFirst)
            return null
        }
        if (!here(name, at)) return null
        if (o.pending) {
            counting(Counting(o.readBytes, o.totalBytes), o.sessionId, o.week)
        } else if (o.generatedAt <= 0 && o.sessionId == null) {
            // No header: `{}` decodes to one of zeros.
            failed(null, counts = headerFirst)
            return null
        } else {
            if (o.sessionId != null && held?.sessionId.let { it != null && it != o.sessionId }) dropMap()
            // Asked after the map, so it is the later one ([OverviewFacts.of] goes by their times), whatever the server's clock was then.
            val map = held?.generatedAt ?: 0
            _overview.value = if (o.generatedAt > map) o else o.copy(generatedAt = map + 1)
            val came = nowMs()
            clockSet(came)
            right(came, o.generatedAt, o.week)
        }
        return o.meta
    }

    /**
     * Asks for the map: [news] with the cursor of what is held, and [whole] at once when the answer does not fit to that.
     * Not in a loop: a map that never fits is asked for whole once in [REPAIR_AGAIN], and what is held stays meanwhile.
     */
    suspend fun map(name: String, news: suspend () -> SessionGraph, whole: suspend () -> SessionGraph): SessionMeta? {
        if (headerFirst) return null
        if (name == this.name) look()
        val asked = held != null
        val first = answer(name, news) ?: return null
        first.fits?.let { return first.meta }
        val again = repaired?.let { it.elapsedNow() >= REPAIR_AGAIN } ?: true
        if (!asked || !again) {
            failed(first.notOurs)
            return first.meta
        }
        repaired = time.markNow()
        val second = answer(name, whole) ?: return first.meta
        if (second.fits == null) failed(second.notOurs)
        return second.meta ?: first.meta
    }

    /** [fits]: null when the answer was damaged or does not belong to what is held; [notOurs] when somebody else than the server gave it. */
    private class Answer(val fits: Unit?, val meta: SessionMeta?, val notOurs: Throwable? = null)

    /** Null when no answer came, or one for a session that is no longer the open one. */
    private suspend fun answer(name: String, ask: suspend () -> SessionGraph): Answer? {
        val at = visit
        val g = try {
            ask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: HuginnClient.NotHuginnException) {
            return if (here(name, at)) Answer(null, null, e) else null
        } catch (e: Throwable) {
            if (here(name, at)) failed(e)
            return null
        }
        if (!here(name, at)) return null
        val came = nowMs()
        clockSet(came)
        val was = held
        val fits: Unit? = when {
            g.pending -> counting(Counting(g.readBytes, g.totalBytes), g.sessionId, g.week)
            // Nothing was written, and the week goes on all the same. An older server does not say it here, and takes nothing away.
            // Of the time as well: an older one does not say here what its clock says.
            g.unchanged -> was?.let { put(at, it, g.generatedAt.takeIf { s -> s > 0 } ?: ((came + aheadMs) / 1000), came, g.generatedAt, g.week ?: _standing.value.week) ?: return null }
            g.delta -> {
                val joined = was?.let { withContext(work) { MapNews.join(it, g) } }
                if (at != visit) return null
                joined?.let { put(at, it, g.generatedAt, came, g.generatedAt, g.week) ?: return null }
            }
            !MapNews.isMap(g) -> null
            else -> put(at, g, g.generatedAt, came, g.generatedAt, g.week) ?: return null
        }
        return Answer(fits, g.meta)
    }

    private fun here(name: String, at: Int) = name == this.name && at == visit

    /**
     * Holds [g] and shows it as it is at [nowS] by the server's clock, once its lines are laid out: until then the last ones
     * stand. Null when another session was opened meanwhile.
     */
    private suspend fun put(at: Int, g: SessionGraph, nowS: Long, came: Long, generatedAt: Long, week: WeekShare?): Unit? {
        val map = if (g === held) g else g.copy(cursor = g.cursor.copy(rev = g.rev))
        val seen = _graph.value
        var told = MapNews.asOf(map, nowS)
        // At rest for the second time in a row: nothing moves on the screen.
        if (map === held && told == seen) told = seen
        val laid = if (seen != null && told.nodes === seen.nodes && told.agents === seen.agents) _layout.value else withContext(work) { GraphLayout.layout(told) }
        if (at != visit) return null
        held = map
        // What came later is the later one, also when the server's clock was ahead while it made the header.
        _overview.update { o -> o?.takeIf { map.sessionId == null || it.sessionId == null || it.sessionId == map.sessionId }?.let { if (it.generatedAt > map.generatedAt) it.copy(generatedAt = map.generatedAt) else it } }
        _layout.value = laid
        _graph.value = told
        right(came, generatedAt, week)
        map.sessionId?.let { shelf.put(MapShelf.Kept(it, _overview.value, map, told, laid, rightAtMs, aheadMs, week)) }
        return Unit
    }

    /** The answer that came at [came] by this device's clock was made at [generatedAt] by the server's (0: it does not say). */
    private fun right(came: Long, generatedAt: Long, week: WeekShare?) {
        missed = 0
        rightAtMs = came
        if (generatedAt > 0) aheadMs = generatedAt * 1000 - came
        // In half minutes, so that the way of an answer does not move it at every look.
        val ahead = if (abs(aheadMs) < CLOCK_OFF_MS) 0 else (aheadMs / 30_000.0).roundToLong() * 30_000
        said(week)
        _standing.value = MapStanding(clockAheadMs = ahead, week = week)
    }

    /**
     * This device's clock may have been set since the last answer, and then the server's is no longer as far ahead of it as it was. One
     * that was put back is behind the stopwatch. One that was put forward looks like one that went on while the device slept, when the
     * stopwatch stands still: it is taken for set only when that is just what it was wrong by.
     */
    private fun clockSet(came: Long) {
        val by = looked?.let { (at, watch) -> came - at - watch.elapsedNow().inWholeMilliseconds } ?: 0
        looked = came to time.markNow()
        if (by < -CLOCK_OFF_MS || by > CLOCK_OFF_MS && abs(aheadMs) >= CLOCK_OFF_MS && abs(aheadMs - by) < CLOCK_OFF_MS) aheadMs -= by
    }

    private fun said(week: WeekShare?) {
        shelf.older = week == null
        _older.value = shelf.older
    }

    private fun counting(far: Counting, conversation: String?, week: WeekShare?) {
        said(week)
        if (conversation != null && heldConversation.let { it != null && it != conversation }) drop()
        missed = 0
        _standing.value = MapStanding(counting = far, numbersFromMs = numbersFrom(), clockAheadMs = _standing.value.clockAheadMs, week = week ?: _standing.value.week)
    }

    /** [e]: null for an answer that does not fit. */
    private fun failed(e: Throwable?, counts: Boolean = true) {
        val said = e as? HuginnClient.HuginnException
        when (said?.code) {
            // No conversation under this name: whatever is held is not its own.
            409 -> { drop(); missed = 0; _standing.value = MapStanding(note = said.message, clockAheadMs = _standing.value.clockAheadMs) }
            // The session is gone, or the server has no such route: numbers that are held stay, with their time.
            404 -> _standing.value = MapStanding(numbersFromMs = numbersFrom(), clockAheadMs = _standing.value.clockAheadMs, week = _standing.value.week).also { if (rightAtMs == null) _older.value = true }
            else -> {
                if (counts) missed++
                val none = missed >= UNANSWERED
                _standing.update { it.copy(note = said?.message, unanswered = none, unfit = none && e == null, counting = it.counting.takeUnless { none }, numbersFromMs = if (none) numbersFrom() else it.numbersFromMs) }
            }
        }
    }

    private fun drop() {
        _overview.value = null
        dropMap()
        rightAtMs = null
        _standing.update { it.copy(week = null) }
    }

    private fun dropMap() {
        held = null
        _graph.value = null
        _layout.value = GraphLayout.Result()
    }

    private fun numbersFrom(): Long? = rightAtMs?.takeIf { held != null || _overview.value != null }

    companion object {
        /** After so many questions without an answer in a row the numbers are said to be old. One can get lost on the way. */
        const val UNANSWERED: Int = 2

        /** Numbers that were right so long ago are told with their time, whatever became of the questions since. */
        const val OLD_MS: Long = 90_000

        /** How often a map that does not fit is asked for whole again. */
        val REPAIR_AGAIN = 5.minutes

        private const val CLOCK_OFF_MS = 90_000L
    }
}
