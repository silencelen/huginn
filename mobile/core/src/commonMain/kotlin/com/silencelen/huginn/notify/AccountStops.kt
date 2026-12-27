package com.silencelen.huginn.notify

import com.silencelen.huginn.data.SessionProject
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.ui.SessionNeeds
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The sessions that stopped because the server's Claude account changed ([SessionNeeds.ACCOUNT]), told as ONE notice.
 *
 * They stop one after the other, each at one of its next steps, so with many at work that goes on for half an hour, and each
 * would be a "needs you" of its own. The server's push gathers them for a minute and tells of all of them at once, and of what
 * stops after that ten minutes later at the earliest. Where no push arrives (the desktop, a phone without push) the app does
 * the same, in the server's words.
 *
 * What one look at the digest means is decided here, for both apps and without either: they keep [State] between two looks,
 * post what [Plan.tell] names and take down what [Plan.withdraw] was. A session with a question is none of these: it is told
 * by itself, as ever.
 */
object AccountStops {
    /** So long after the first of them a notice of the app's own comes: those that stop meanwhile are in it. */
    const val GATHER_MS: Long = 60_000L

    /** So long after a notice the next one comes at the earliest. */
    const val AGAIN_MS: Long = 600_000L

    /** [GATHER_MS] where pushes arrive: the server gathers as long, and has the first word. */
    const val PUSH_MS: Long = 180_000L

    /** So many are named, and the rest is counted. */
    private const val NAMED = 10

    /**
     * The notice that is up, as far as anybody here knows. There is one at a time.
     *
     * @param names of whom it told; none: a push of several, which does not say whom to a program. The next look knows.
     */
    @Serializable
    data class Notice(val names: Set<String> = emptySet())

    /**
     * What is kept between two looks.
     *
     * @param held stopped, and nobody was told yet: since when (this app's clock, ms)
     * @param told stopped, and told, or seen by whoever has it open
     * @param toldAt when the last notice came, this app's or the server's; 0 where none has
     */
    @Serializable
    data class State(
        val held: Map<String, Long> = emptyMap(),
        val told: Set<String> = emptySet(),
        val notice: Notice? = null,
        val toldAt: Long = 0,
    ) {
        /** All that stand stopped, by the last look or push. */
        val stopped: Set<String> get() = told + held.keys
    }

    /**
     * @param tell whom a notice has to name now, all that are stopped and not only the newest: it takes the place of the last
     * @param withdraw what to take down: nobody in it is stopped any more
     */
    data class Plan(val next: State, val tell: List<String> = emptyList(), val withdraw: Notice? = null)

    /** Who is stopped over the account, in the digest's order: its `needs` says it, whatever state stands beside the name. */
    fun of(watch: Watch): Set<String> =
        watch.sessions.keys.filterTo(LinkedHashSet()) { watch.needs[it] == SessionNeeds.ACCOUNT }

    /**
     * What one look means.
     *
     * @param waitMs how long the first of them is held so that others can join it: [GATHER_MS], or [PUSH_MS] where pushes
     *   arrive. None, for whoever looks only now and then, tells at once.
     * @param seen those that need no telling: open in front of the person, or everybody where nothing may be announced
     */
    fun plan(was: State, stopped: Set<String>, nowMs: Long, waitMs: Long, seen: Set<String> = emptySet()): Plan {
        val pushed = was.notice?.names?.isEmpty() == true
        val told = if (pushed) stopped else stopped.filterTo(LinkedHashSet()) { it in was.told || it in seen }
        val held = (stopped - told).associateWith { was.held[it] ?: nowMs }
        val next = was.copy(held = held, told = told)
        if (waitLeft(next, nowMs, waitMs) != 0L) {
            val up = if (pushed) Notice(stopped) else was.notice
            val over = up?.takeIf { notice -> notice.names.none { it in stopped } }
            return Plan(next.copy(notice = up.takeIf { over == null }), withdraw = over)
        }
        val tell = stopped - seen
        return Plan(State(told = stopped, notice = Notice(tell), toldAt = nowMs), tell.toList())
    }

    /** How long until a look tells of those that are held; null when none is. [waitMs] as for [plan]. */
    fun waitLeft(state: State, nowMs: Long, waitMs: Long): Long? {
        val first = state.held.values.minOrNull() ?: return null
        // A clock that was set back must not hold them for ever.
        if (waitMs == 0L || nowMs < first || nowMs < state.toldAt) return 0
        return (maxOf(first + waitMs, state.toldAt + AGAIN_MS + waitMs - GATHER_MS) - nowMs).coerceAtLeast(0)
    }

    /**
     * The server's push of them has come, in the place of the notice that was up: of [session] alone, or of several, and those are
     * all that the next look finds stopped.
     */
    fun heardOfStops(was: State, session: String?, nowMs: Long): State {
        val named = setOfNotNull(session)
        return State(held = was.held - named, told = was.told + named, notice = Notice(named), toldAt = nowMs)
    }

    /** The server's title for the same. One alone is told like any session that needs somebody, by its project and role if it has them. */
    fun title(names: List<String>, project: SessionProject? = null): String =
        names.singleOrNull()?.let { WatchCycle.needsYouTitle(it, project) } ?: "${names.size} sessions need you"

    /**
     * The server's sentences for the same, where it has no more to say than that; fewer names where [room] is small, and every
     * one of them still counted. True of whatever Claude Code had against the sign-in: another account, or one that is gone.
     */
    fun text(names: List<String>, room: Int = Int.MAX_VALUE): String {
        names.singleOrNull()?.let {
            return "Claude Code session $it stopped: it could not go on with its sign-in. The last line of its conversation says what to do."
        }
        fun said(named: Int): String {
            val who = names.take(named).joinToString(", ") + if (named < names.size) " and ${names.size - named} more" else ""
            return "${names.size} Claude Code sessions stopped${if (named > 0) ": $who" else ""}. They could not go on with the sign-in they were started with. " +
                "The last line of each conversation says what to do."
        }
        return (minOf(names.size, NAMED) downTo 1).asSequence().map(::said).firstOrNull { it.length <= room } ?: said(0)
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** [State] for an app that is not always there to keep it. */
    fun encode(state: State): String = json.encodeToString(State.serializer(), state)

    /** Nothing written yet, or nothing that can be read, is nobody stopped. */
    fun decode(encoded: String?): State =
        encoded?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(State.serializer(), it) }.getOrNull() } ?: State()
}
