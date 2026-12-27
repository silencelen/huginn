package com.silencelen.huginn.notify

import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.WatchBuddy
import kotlinx.coroutines.CancellationException

/**
 * Something the buddy calls its person for.
 *
 * @param of which one it is: the egg of that generation, the work, or the number of the idea
 * @param name the buddy's
 * @param says what it would like to make, in its own words
 * @param work what it has made by itself
 */
data class BuddyCall(val kind: Kind, val of: String, val name: String, val says: String = "", val work: BuddyWork? = null) {
    /** There is one of each at most. */
    enum class Kind { EGG, MADE, IDEA }

    val id: String get() = "${kind.name.lowercase()} $of"

    companion object {
        /** Which kind the call [id] is of. Null: none that this app knows. */
        fun kindOf(id: String): Kind? = Kind.entries.firstOrNull { id.startsWith("${it.name.lowercase()} ") }
    }
}

/**
 * What the buddy calls its person for on this device, decided without one: its egg can hatch, it has made something by
 * itself, or it has an idea. The server says what there is, and whether this is a time for it.
 *
 * Each is told once, whoever notices it first: the stream, the alarm, or a worker. And it is taken down when it is over,
 * wherever that has been seen or answered.
 */
object BuddyCalling {
    /**
     * @param tell what is to be told now
     * @param over what has been told, and is over
     * @param told all that has been told and is not over: what is to be known the next time
     */
    data class Plan(val tell: List<BuddyCall>, val over: Set<BuddyCall.Kind>, val told: Set<String>?)

    /**
     * @param buddy the digest's. Null says nothing: a server that has only just started leaves it out as well.
     * @param told as in the last [Plan]. Null: there was none, and what there is now is no news.
     * @param may whether it may call at all on this device
     * @param here whether they look at this app just now, where all of that is to be seen
     */
    fun plan(buddy: WatchBuddy?, told: Set<String>?, may: Boolean, here: Boolean): Plan {
        if (buddy == null) return Plan(emptyList(), emptySet(), told)
        val calls = callsOf(buddy)
        val all = calls.mapTo(HashSet()) { it.id }
        if (told == null || !may) return Plan(emptyList(), told.orEmpty().mapNotNullTo(HashSet(), BuddyCall::kindOf), all)
        val tell = if (here || buddy.calls?.quiet == true) emptyList() else calls.filter { it.id !in told }
        // What stands there now is of another one of the kind than what is told next: that takes its place.
        val over = (told - all).mapNotNullTo(HashSet(), BuddyCall::kindOf) - tell.mapTo(HashSet()) { it.kind }
        return Plan(tell, over, told.intersect(all) + tell.map { it.id })
    }

    /** What is said in the place of an idea that has been answered, over the same two answers. The next one is [confirmed]: they know by then what it takes. */
    data class Reply(val says: String, val confirmed: Boolean = false)

    /** Answers its idea [seq]: with [go] it makes that now. Null: that is done, and there is nothing more to say. */
    suspend fun answer(client: HuginnClient, seq: Long, go: Boolean, confirmed: Boolean): Reply? = try {
        client.buddyIdea(seq, go, confirmed).takeIf { it.needsConfirm }?.let { Reply(it.warning.orEmpty(), confirmed = true) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: HuginnClient.HuginnException) {
        // Nobody has to be told that they cannot turn down what is over.
        if (go || e.code != CONFLICT) Reply(e.message ?: NO_ANSWER, confirmed) else null
    } catch (_: Exception) {
        Reply(NO_ANSWER, confirmed)
    }

    private const val CONFLICT = 409
    const val NO_ANSWER = "This server did not answer"

    private fun callsOf(b: WatchBuddy): List<BuddyCall> = b.calls?.run {
        listOfNotNull(
            BuddyCall(BuddyCall.Kind.EGG, "${b.generation}", b.name).takeIf { egg },
            made?.takeIf { it.id.isNotEmpty() }?.let { BuddyCall(BuddyCall.Kind.MADE, it.id, b.name, work = it) },
            idea?.takeIf { it.text.isNotBlank() }?.let { BuddyCall(BuddyCall.Kind.IDEA, "${it.seq}", b.name, says = it.text) },
        )
    }.orEmpty()
}
