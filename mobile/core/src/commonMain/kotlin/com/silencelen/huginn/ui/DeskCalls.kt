package com.silencelen.huginn.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update

/** One answer that somebody can press, by an [id] of its own among those of one [DeskCall]. */
data class DeskAnswer(val id: String, val words: String)

/**
 * Something the buddy tells its person on the desktop, where another program would have the computer put up a notification.
 *
 * @param key what it is about: a newer one with the same takes its place
 * @param title what stands over it, and [words] what there is to say
 * @param asks somebody waits for its person, and it stays until that is over. Else it is news, which is said once.
 * @param name the same as [title] in a word, for as long as it is another one's turn
 * @param of the keys of all that is in this one, where that is more than one
 * @param more there is more that could be said to it than these [answers]
 * @param about what [words] is a question about, in the rows in which its session shows that: a command, say
 * @param ends it is over by itself before long, so whoever else waits comes after it
 * @param nth another one each time something else is asked, also where that is in the same words
 * @param print what the question is known by, the same each time it is read. Null: nobody can say
 * @param session the one it is about, by its name, or [chat] by its id. Neither: it is about something else, or about many
 */
data class DeskCall(
    val key: String, val title: String, val words: String, val asks: Boolean, val answers: List<DeskAnswer> = emptyList(), val name: String = title, val of: List<String> = listOf(key),
    val more: Boolean = false, val about: String = "", val ends: Boolean = false, val nth: Long = 0, val print: String? = null,
    val session: String? = null, val chat: String? = null,
)

/**
 * What the buddy still has to tell on the desktop: one after the other, and never two of them at once. Whoever has waited for longest
 * comes first, after what ends by itself, and news comes after all of those. Any thread may say what there is.
 *
 * @param now in milliseconds of a clock that only goes forward
 */
class DeskCalls(val now: () -> Long) {
    /**
     * [since] is when it began to wait, and [from] when its turn can come at the earliest: one that was put off comes after who came meanwhile.
     * The one that is [wanted] was asked for by its person.
     */
    private data class Kept(val call: DeskCall, val since: Long, val from: Long = since, val wanted: Boolean = false)

    private val all = MutableStateFlow<List<Kept>>(emptyList())

    /** Questions that were over just now, and since when. A session may seem to go on for a moment, and asks the very same after that. */
    private val ended = MutableStateFlow<List<Pair<Kept, Long>>>(emptyList())

    /** Its person is to see all of it at once ([DeskTells.paper]), so all of it has to be known, and not only what is told next. */
    val laidOut = MutableStateFlow(false)

    /** The keys of all there is, those too that have been put off. */
    val keys: Set<String> get() = keysOf(all.value)
    val kept: Flow<Set<String>> = all.map(::keysOf).distinctUntilChanged()
    private fun keysOf(all: List<Kept>): Set<String> = all.mapTo(mutableSetOf()) { it.call.key }

    /**
     * [call] is to be told. In place of one with the same key it has that one's turn, but for a question in the place of news. One that is put
     * off stays so while it says the same.
     *
     * @param read it is that one still, and only now has anybody read what it says
     */
    fun post(call: DeskCall, read: Boolean = false) = all.update { was ->
        val old = was.firstOrNull { it.call.key == call.key }
        val same = if (old == null) again(call) else old.takeIf { (it.call.asks || !call.asks) && (read || it.from <= now() || it.call == call) }
        val new = same?.copy(call = call) ?: Kept(call, now())
        if (old != null) was.map { if (it === old) new else it }
        // What ends by itself does not wait for the one that was asked for before it was there.
        else (if (call.ends) was.map { it.copy(wanted = false) } else was) + new
    }

    /** When whoever [key] is about began to wait. It is the same as long as that is not over, whatever is said of it meanwhile. */
    fun since(key: String): Long? = all.value.firstOrNull { it.call.key == key }?.since

    /** What [call] was a moment ago, if that is the very same question. */
    private fun again(call: DeskCall): Kept? =
        ended.value.lastOrNull { (it, at) -> call.print != null && it.call.print == call.print && it.call.key == call.key && now() - at < SAME_MS }?.first

    /** That is over. */
    fun over(keys: Collection<String>) {
        val t = now()
        val over = all.value.filter { it.call.key in keys && it.call.print != null }
        ended.update { was -> was.filter { t - it.second < SAME_MS } + over.map { it to t } }
        all.update { was -> was.filter { it.call.key !in keys } }
    }

    /** These have been told. What has come in the place of one of them has not. */
    fun told(these: Collection<DeskCall>) = all.update { was -> was.filter { it.call !in these } }

    /** Its person wants none of what there is now for a while. What comes after this is told all the same. */
    fun later() = now().let { t -> all.update { was -> was.map { if (it.from <= t) it.copy(from = t + LATER_MS, wanted = false) else it } } }

    /** The one with that [key] is next, also before one that ends by itself. */
    fun first(key: String) = all.update { was ->
        if (was.none { it.call.key == key }) return@update was
        val before = was.minOf { minOf(it.from, it.since) } - 1
        was.map { if (it.call.key == key) Kept(it.call, before, wanted = true) else it.copy(wanted = false) }
    }

    /** All that can be told now, in the order in which it is. */
    fun due(): List<DeskCall> = due(all.value, now())

    /** The same with each of the news by itself, however many there are. */
    fun each(): List<DeskCall> = sorted(all.value, now()).map { it.call }

    /** Whoever asks comes before all news, but for the one that is wanted. */
    private fun sorted(all: List<Kept>, t: Long): List<Kept> =
        all.filter { it.from <= t }.sortedWith(compareBy({ !it.wanted }, { !it.call.asks }, { !it.call.ends }, { it.from }, { it.since }))

    private fun due(all: List<Kept>, t: Long): List<DeskCall> {
        val sorted = sorted(all, t)
        val news = sorted.filter { !it.wanted && !it.call.asks }.map { it.call }
        return if (news.size <= NEWS_MOST) sorted.map { it.call }
        else (sorted.map { it.call } - news.toSet()) + DeskCall(NEWS, "${news.size} things have happened", news.map { it.name }.distinct().joinToString(), asks = false, of = news.map { it.key })
    }

    /** The same as that changes, also when the time comes for one that was put off. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val turns: Flow<List<DeskCall>> = all.transformLatest { kept ->
        while (true) {
            val t = now()
            emit(due(kept, t))
            delay((kept.filter { it.from > t }.minOfOrNull { it.from } ?: awaitCancellation()) - t)
        }
    }.distinctUntilChanged()

    companion object {
        /** What is put off comes again after this. */
        const val LATER_MS = 15 * 60_000L

        /** A question that is there again within this has not been over. */
        const val SAME_MS = 30_000L

        /** More news than this is told as one, by this key. */
        const val NEWS_MOST = 3
        const val NEWS = "news"
    }
}
