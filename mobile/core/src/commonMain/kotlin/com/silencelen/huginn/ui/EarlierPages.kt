package com.silencelen.huginn.ui

import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptPage
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Where the walk back through a transcript stands, for the top of the list. */
enum class EarlierLoad {
    /** Nothing in flight: the next page loads when the reader nears the top. */
    IDLE,

    /** One page on its way: the slim line over the top of the list. */
    LOADING,

    /** The last page failed or reached no further back: the quiet retry row, and no auto-load until it is tapped. */
    FAILED,
}

/**
 * A row the list is asked to bring into view: an entry of the person's index
 * once [EarlierPager.loadUntil] has loaded it. [id] tells two asks for the same
 * row apart; the list hands it back to [EarlierPager.revealed] once it has
 * scrolled.
 */
data class Reveal(val at: Long, val preview: String?, val id: Long)

/**
 * Paging through ONE transcript stream, for both clients: the session's own
 * history and a picked agent's, on the phone and the desktop.
 *
 * The rules the list leans on now that history loads by itself as the reader
 * nears the top (D3a), and below a window that no longer reaches the tail (D3 fix):
 *  * ONE PAGE AT A TIME, in either direction. A page read of a huge transcript
 *    holds the daemon for up to a second, and the list asks on every frame it is
 *    near an edge, so every ask while a page is on its way is folded into it.
 *  * A FAILURE STOPS THE AUTO-LOAD until the reader taps Retry ([loadEarlier] or
 *    [loadLater] with `retry`): the list would otherwise ask again on every frame
 *    against a daemon that is failing. A page that reaches no further
 *    (`windowStart >= until`) is a failure too, never a loop.
 *  * NOTHING AT THE START: once the handle is 0 there is nothing to ask for.
 *  * APPD'S OFFSETS ARE THE TRUTH. A page is where appd says it is: from its
 *    `windowStart` to its `nextOffset`, never the `until` or `from` that was asked
 *    for (appd ends a forward read early at its byte cap, and at the last whole
 *    record). A page above lands only if it ends where the window starts now (a
 *    tail trim while the reader follows moves the start forward, and the page
 *    would sit above a hole); a page below only if it starts where the window
 *    ends now. Otherwise it is dropped and the list asks again from where the
 *    window is. [guard] is the owner's lock: the check and the put happen inside
 *    it, with the generation.
 *  * EVERY ACTION READS A BOUNDED NUMBER OF PAGES: a page above is one read, a
 *    page below at most [MAX_ACTION_READS], a ruler tap at most [WALK_PAGES]
 *    pages and one window, [MAX_ACTION_READS] in all. What a read finds is landed
 *    as it is; nothing reads a whole turn back from a far end. A page below that
 *    did not arrive in its reads goes on where it stopped at the next Retry.
 *  * [reset] whenever the owner drops its handle (another session, another
 *    stream, a restart under the same name): the page in flight is for a
 *    transcript that is no longer on screen and is never put, and a walk of
 *    [loadUntil] ends.
 *
 * The owner keeps its own handle and its own prepend, exactly as before: [start]
 * reads where the oldest page on screen begins, [put] prepends a page and moves
 * that handle.
 *
 * @param index the person's index for [loadUntil]'s preview, when there is one.
 * @param far for an entry [loadUntil] would have to page a long way back to, or one below a window that no
 *   longer reaches the tail, where a window around it ends (D3b: [HistoryWindow.isFar], [HistoryWindow.farEnd]);
 *   null walks back page by page.
 * @param around puts such a window, oldest page first, and the byte it ends at, in place of the one on screen.
 * @param guard runs a landing page's check and put under the owner's lock (the desktop's window lock).
 * @param below the pages below a window that no longer reaches the tail; null for a stream that never detaches.
 */
class EarlierPager(
    private val scope: CoroutineScope,
    private val start: () -> Long?,
    private val read: suspend (until: Long) -> TranscriptPage,
    private val put: (TranscriptPage) -> Unit,
    private val index: () -> PersonIndex? = { null },
    private val far: (at: Long) -> Long? = { null },
    private val around: (pages: List<TranscriptPage>, end: Long) -> Unit = { _, _ -> },
    private val guard: (() -> Unit) -> Unit = { it() },
    private val below: Below? = null,
) {
    /**
     * The window's bottom, for the pages below a window that no longer reaches the
     * live tail (after a far jump, or paging back past the ceiling).
     *
     * @param end where the window stops; null while it reaches the tail.
     * @param until where the next newer page should end ([HistoryWindow.nextBelow]).
     * @param read the records from `from` to `until`, as appd reads them: the newest of them when there are
     *   more than a page, ending early at its byte cap, and (when there is an index) at the last whole record.
     * @param put appends [pages] (oldest first, the first starting at the window's end) that end at `end`,
     *   appd's `nextOffset` for the newest of them.
     */
    class Below(
        val end: () -> Long?,
        val until: () -> Long?,
        val read: suspend (from: Long, until: Long) -> TranscriptPage,
        val put: (pages: List<TranscriptPage>, end: Long) -> Unit,
    )

    private val _load = MutableStateFlow(EarlierLoad.IDLE)
    val load: StateFlow<EarlierLoad> = _load.asStateFlow()

    private val _later = MutableStateFlow(EarlierLoad.IDLE)

    /** The bottom's state: a page below on its way, or the last one failed (the quiet retry row there). */
    val later: StateFlow<EarlierLoad> = _later.asStateFlow()

    private val _reveal = MutableStateFlow<Reveal?>(null)

    /** The row [loadUntil] asks the list to show, until the list says it has. */
    val reveal: StateFlow<Reveal?> = _reveal.asStateFlow()

    private val _missed = MutableStateFlow<Reveal?>(null)

    /**
     * The last jump that did not show its row: its page failed or did not hold it,
     * or the list could not find the row ([notShown]). The list says so in a quiet
     * line; the next jump and [reset] clear it. A jump a newer tap or leaving the
     * session ended is not a miss.
     */
    val missed: StateFlow<Reveal?> = _missed.asStateFlow()

    // Volatile: the desktop's controller scope is multi-threaded, and a reset on
    // the UI thread must be seen by the page that lands on another.
    @Volatile private var job: Job? = null
    @Volatile private var generation = 0L
    @Volatile private var walk: Job? = null
    @Volatile private var windowJob: Job? = null
    @Volatile private var jumps = 0L
    @Volatile private var stopped: Reach? = null
    private var reveals = 0L

    /**
     * Reads the page before the oldest one on screen, unless one is already on its
     * way, the last one failed (unless [retry]), or the start is on screen.
     *
     * @return true when a request went out.
     */
    fun loadEarlier(retry: Boolean = false): Boolean = launchPage(retry) != null

    /**
     * Reads the page after the newest one on screen, for a window that no longer
     * reaches the tail: the same rules as [loadEarlier]. A window that already
     * ends where the tail is reads nothing.
     *
     * @return true when a request went out.
     */
    fun loadLater(retry: Boolean = false): Boolean = launchLater(retry) != null

    /**
     * Loads pages until the one holding [at] (a byte in the paging space, an
     * entry of [PersonIndex]) is on screen, then asks the list to show its row
     * ([reveal]). Waits for a page already on its way rather than asking beside
     * it; a tap is a request, so a failed walk is tried once more.
     *
     * THE LATEST TAP WINS: a walk still running when another begins is cancelled,
     * as it is by [reset] (leaving the session). An entry below a window that no
     * longer reaches the tail reads a window around it ([far]), and so does one
     * still not reached after [WALK_PAGES] pages: a huge file is not walked page
     * by page.
     *
     * @return false when a page failed, made no progress, or the stream was left.
     */
    suspend fun loadUntil(at: Long): Boolean {
        val me = currentCoroutineContext()[Job]
        walk?.takeIf { it !== me && it.isActive }?.cancel()
        walk = me
        _missed.value = null
        try {
            val gen = generation
            val ok = walkTo(at, gen)
            // Told, never silent: a jump that did not reach its row (one a newer tap
            // cancelled never gets here, and one that leaving ended has another generation).
            if (!ok && gen == generation) _missed.value = Reveal(at, preview(at), ++reveals)
            return ok
        } finally {
            if (walk === me) walk = null
        }
    }

    private fun preview(at: Long): String? = index()?.messages?.firstOrNull { it.at == at }?.text

    private suspend fun walkTo(at: Long, gen: Long): Boolean {
        var walked = 0
        var windowed = false
        while (true) {
            job?.join()
            if (gen != generation) return false
            val from = start() ?: return false
            val end = far(at) ?: if (from > at && walked >= WALK_PAGES) HistoryWindow.farEnd(index(), at) else null
            if (end == null && from <= at) {
                _reveal.value = Reveal(at, preview(at), ++reveals)
                return true
            }
            // Bounded: WALK_PAGES pages back, then ONE window around the entry with the
            // reads the walk left. A window that did not come ends the walk on the next
            // pass (windowed): the jump's miss, never a FAILED top for the window on screen.
            val next = when {
                end != null && !windowed -> {
                    windowed = true
                    launchWindow(at, end, MAX_ACTION_READS - walked)
                }
                end == null && !windowed && walked < WALK_PAGES -> {
                    walked++
                    launchPage(retry = true)
                }
                else -> null
            } ?: return false
            next.join()
            if (gen != generation || _load.value == EarlierLoad.FAILED) return false
        }
    }

    /** The list has scrolled to [r]. */
    fun revealed(r: Reveal) {
        if (_reveal.value?.id == r.id) _reveal.value = null
    }

    /** The list could not find [r]'s row: no success is claimed, and [missed] says so. */
    fun notShown(r: Reveal) {
        if (_reveal.value?.id != r.id) return
        _reveal.value = null
        _missed.value = r
    }

    /**
     * Another stream went on screen: a jump still on its way ends (no miss is told)
     * and its row is no longer asked for, since that stream's list never takes it.
     */
    fun dropJump() {
        jumps++
        walk?.cancel()
        walk = null
        // The window read a jump has in flight is the jump's too: it is cancelled, and a
        // reply that still arrives finds another jump count and lands nothing.
        windowJob?.let { w ->
            windowJob = null
            if (w.isActive && job === w) {
                w.cancel()
                job = null
                _load.value = EarlierLoad.IDLE
            }
        }
        _reveal.value = null
    }

    /** The owner dropped its handle: whatever is in flight is for another transcript. */
    fun reset() {
        generation++
        job?.cancel()
        job = null
        walk?.cancel()
        walk = null
        stopped = null
        _load.value = EarlierLoad.IDLE
        _later.value = EarlierLoad.IDLE
        _reveal.value = null
        _missed.value = null
    }

    /**
     * Reads a window around the entry at [at] in place of the one on screen: the
     * page that STARTS at the entry, read forward toward [end] ([readForward]), so
     * the entry is its first row and what led up to it loads above as the reader
     * scrolls, like any earlier page. A stream with no forward read ([below] null)
     * reads back from [end] instead, at most [MAX_READS] pages ([readBack]).
     * [around] puts it, ending at appd's offset. One that does not come is the
     * jump's miss ([missed]), not a failure of the window on screen: its top
     * loads on as before.
     */
    private fun launchWindow(at: Long, end: Long, reads: Int): Job? {
        if (job?.isActive == true) return null
        val forward = below?.read
        val gen = generation
        val jump = jumps
        _load.value = EarlierLoad.LOADING
        val launched = scope.launch {
            val r = runCatching {
                if (forward != null) readForward(Reach(at, end), reads, forward)?.let { listOf(it) } else readBack(at, end)
            }
            if (r.isFailure) currentCoroutineContext().ensureActive()
            guard {
                if (gen == generation && jump == jumps) {
                    r.getOrNull()?.let { got -> around(got, got.last().nextOffset) }
                    _load.value = EarlierLoad.IDLE
                }
            }
        }
        job = launched
        windowJob = launched
        return launched
    }

    /** Pages back from [end] until one holds [at], oldest first: at most [MAX_READS] reads, null past them. */
    private suspend fun readBack(at: Long, end: Long): List<TranscriptPage>? {
        val pages = ArrayDeque<TranscriptPage>()
        var until = end
        repeat(MAX_READS) {
            val p = read(until)
            if (p.windowStart >= until || p.nextOffset != until) return null
            pages.addFirst(p)
            if (p.windowStart <= at) return pages.toList()
            until = p.windowStart
        }
        return null
    }

    private fun launchPage(retry: Boolean): Job? {
        if (job?.isActive == true) return null
        if (_load.value == EarlierLoad.FAILED && !retry) return null
        val until = start() ?: return null
        if (until <= 0L) return null
        val gen = generation
        _load.value = EarlierLoad.LOADING
        val launched = scope.launch {
            val r = runCatching { read(until) }
            // A cancellation is a reset, not a page that would not load.
            if (r.isFailure) currentCoroutineContext().ensureActive()
            guard {
                if (gen == generation) {
                    val older = r.getOrNull()
                    when {
                        older == null || older.windowStart >= until -> _load.value = EarlierLoad.FAILED
                        // The window no longer starts where appd says this page ends (a trim
                        // while the reader followed the tail moved it): put, it would sit
                        // above a hole. Dropped; the list asks again from the start it has now.
                        older.nextOffset != start() -> _load.value = EarlierLoad.IDLE
                        else -> {
                            put(older)
                            _load.value = EarlierLoad.IDLE
                        }
                    }
                }
            }
        }
        job = launched
        return launched
    }

    private fun launchLater(retry: Boolean): Job? {
        val b = below ?: return null
        if (job?.isActive == true) return null
        if (_later.value == EarlierLoad.FAILED && !retry) return null
        val from = b.end() ?: return null
        val until = b.until() ?: return null
        if (until < from) return null
        if (until == from) {
            // Nothing between the window's end and where the next page would end: the
            // window ends at the tail's offset and follows the tail again ([Below.put]).
            guard { if (b.end() == from) b.put(emptyList(), from) }
            return null
        }
        // A search that stopped at this end goes on where it was, so each Retry gets
        // further (an older appd, a record bigger than the reads reached), never a storm.
        val reach = stopped?.takeIf { it.from == from } ?: Reach(from, until)
        val gen = generation
        _later.value = EarlierLoad.LOADING
        val launched = scope.launch {
            val r = runCatching { readForward(reach, MAX_ACTION_READS, b.read) }
            if (r.isFailure) currentCoroutineContext().ensureActive()
            guard {
                if (gen == generation) {
                    val got = r.getOrNull()
                    when {
                        // The window moved meanwhile (a jump, a reattach): not where it was asked
                        // for, so neither the page nor its failure is about the window on screen.
                        b.end() != from -> _later.value = EarlierLoad.IDLE
                        got == null -> {
                            stopped = reach
                            _later.value = EarlierLoad.FAILED
                        }
                        else -> {
                            // Where appd ended it: a page cut short at its byte cap lands as it is,
                            // the window stays detached, and the next page goes on from there.
                            stopped = null
                            b.put(listOf(got), got.nextOffset)
                            _later.value = EarlierLoad.IDLE
                        }
                    }
                }
            }
        }
        job = launched
        return launched
    }

    /**
     * Where a forward search for the page that starts at [from] stands: the next
     * `until` it asks ([upTo]); no `until` up to [empty] holds a whole record; [full],
     * a record start appd gave back, holds at least one.
     */
    private class Reach(val from: Long, @Volatile var upTo: Long) {
        @Volatile var empty: Long = from
        @Volatile var full: Long? = null
    }

    /**
     * The page that starts at [r]'s `from`, in at most [reads] reads, as appd cut
     * it. appd keeps the NEWEST records of a read, so a stretch longer than a page
     * comes back starting further on; the next read then ends nearer: at that page's
     * start (exact), or, when appd ends a read at the last whole record (it has the
     * person's index, 3.27.0), at three quarters of the bytes THIS read kept, and at
     * most a quarter of its reach, so a turn whose opening is denser than its end
     * is still reached. A read with no whole record in it reaches four times as far.
     * Never past a record start known to hold one, nor back to a reach known to hold
     * none. Null when no read in the bound starts at `from`; [r] says where it stopped.
     */
    private suspend fun readForward(
        r: Reach,
        reads: Int,
        read: suspend (from: Long, until: Long) -> TranscriptPage,
    ): TranscriptPage? {
        val from = r.from
        val cuts = index() != null
        repeat(reads) {
            val upTo = r.upTo
            val p = read(from, upTo)
            // appd skips one record longer than its whole read window, as a cold open does:
            // a page that starts further past `from` than that, and that appd trimmed of
            // nothing, starts where that record ends. Its offsets are the truth (principle A).
            if (p.windowStart - from > APPD_WINDOW_BYTES && !p.truncated) return p.copy(windowStart = from)
            if (p.windowStart < from || p.nextOffset > upTo) return null
            val next = if (p.windowStart == from) {
                if (p.nextOffset > from) return p
                if (!cuts) return null
                r.empty = upTo
                from + (upTo - from) * 4
            } else {
                r.full = p.windowStart
                if (cuts) from + minOf((p.nextOffset - p.windowStart) * 3 / 4, (upTo - from) / 4) else p.windowStart
            }
            val full = r.full
            r.upTo = if (full != null && (next > full || next <= r.empty)) full else next
        }
        return null
    }

    companion object {
        /** Pages a walk of [loadUntil] reads one by one before it reads a window around the entry instead. */
        const val WALK_PAGES: Int = 3

        /**
         * The reads a window around an entry has after a walk of [WALK_PAGES] pages ([readBack]'s bound too).
         * Eight since appd's earlier pages stop at 256 KB: about the 2 MB that four of its old
         * 300-600 KB pages reached, so a jump back over one long turn still lands.
         */
        const val MAX_READS: Int = 8

        /**
         * The most reads one action takes: a ruler tap (its walk, then one window with
         * the reads the walk left) or one page below a detached window.
         */
        const val MAX_ACTION_READS: Int = WALK_PAGES + MAX_READS

        /** appd's read window (lib/transcript.js WINDOW_MAX_BYTES): a record longer than this is skipped. */
        private const val APPD_WINDOW_BYTES: Long = 64L * 1024 * 1024
    }
}

/**
 * The person's index for one open session (`GET .../transcript/index`), for the
 * ruler: asked whole on open, then carried on from the tail's own pages ([page]),
 * and forgotten on [reset] (another session, or another Claude session under the
 * same name). It is some 60 bytes for each message of a session's whole life, and
 * was asked for again at every new one of them.
 *
 * One ask at a time; asks that arrive meanwhile fold into one more. A daemon
 * older than the route answers null ([com.silencelen.huginn.data.HuginnClient.sessionTranscriptIndex])
 * and is not asked again until [reset]. A failed ask keeps the last index.
 */
class PersonIndexFeed(
    private val scope: CoroutineScope,
    private val fetch: suspend () -> PersonIndex?,
) {
    private val _index = MutableStateFlow<PersonIndex?>(null)
    val index: StateFlow<PersonIndex?> = _index.asStateFlow()

    /** The ask in flight, or the last one. Each ask is its own job: see [awaitIdle]. */
    @Volatile private var job: Job? = null
    @Volatile private var again = false
    @Volatile private var generation = 0L
    private var supported = true

    // What follows is guarded by this object: the tail's loop and an answer's job can be on two threads.

    /** Where the last page of the tail ended: the next one goes on from there, or something is missing. */
    private var reached: Long? = null
    private var asking = false

    /** The pages that came while an ask was on its way: its answer may end before them. */
    private val meanwhile = ArrayList<News>()

    /** The messages that wait to be delivered, oldest first: where they stand, and their text. A page names them by that alone. */
    private val waiting = ArrayList<Pair<Long?, String?>>()

    /**
     * What a page has for the index: its messages, the ones delivered in it (where they stand, and when), and the ones pulled
     * back. [unclear]: it may not go on from the last one, or a message in it may be one that waited, written down again.
     */
    private class News(val page: TranscriptPage, val delivered: List<Pair<Long?, Long?>>, val pulled: List<Long?>, val unclear: Boolean)

    /** The last ask failed: the next message of the person's asks again, not every page. */
    private var owed = false

    /**
     * A page of the tail has come. The first of an open ([start]) has the whole index asked for. After that a message in it is
     * put at the end of the index that is held, and the whole is asked for only when that cannot be right: something was
     * missed, the file was rewound or compacted, or the two do not fit.
     */
    fun page(page: TranscriptPage, start: Boolean) {
        val ask = synchronized(this) {
            val follows = reached == null || page.windowStart == reached
            val rewound = reached.let { it != null && page.nextOffset < it }
            reached = page.nextOffset
            if (start || rewound || !follows) waiting.clear()
            // The queue gives copies of one message up in the order they were sent.
            fun leaves(text: String) = waiting.indexOfFirst { it.second == text }.let { if (it < 0) null else waiting.removeAt(it).first }
            val delivered = page.deliveredQueued.mapIndexed { i, t -> leaves(t) to page.deliveredAt.getOrNull(i) }
            val pulled = page.pulledQueued.map(::leaves)
            // A queue that is emptied with one message from this page and one from before has the older one here once more.
            val twice = page.events.count { it.kind == "user" && !it.queued && !it.sidechain && leaves(it.text.orEmpty()) != null } > 0
            val news = News(page, delivered, pulled, unclear = !follows || twice)
            page.events.filter { it.queued && it.kind == "user" }.mapTo(waiting) { it.at to it.text }
            if (asking) meanwhile += news
            when {
                start || rewound -> true
                asking -> false
                owed -> brings(page)
                else -> !append(news)
            }
        }
        if (ask) refresh()
    }

    /** Puts what the page brings at the end of the held index; false when the two do not fit. */
    private fun append(news: News): Boolean {
        val page = news.page
        val held = _index.value ?: return !brings(page)
        if (page.nextOffset <= held.size) return true
        val own = page.events.filter { it.kind == "user" && !it.sidechain }
        if (page.windowStart > held.size || page.events.any { it.fold == "compact" } || own.any { it.at == null }) return false
        if (news.unclear) return false
        if (own.isEmpty() && news.delivered.isEmpty() && news.pulled.isEmpty()) {
            _index.value = held.copy(size = page.nextOffset)
            return true
        }
        val (known, new) = own.partition { it.at!! < held.size }
        val messages = held.messages.toMutableList()
        fun place(at: Long) = messages.binarySearchBy(at) { it.at }
        // Older than what the server keeps: it has no mark.
        fun dropped(at: Long) = held.dropped > 0 && messages.isNotEmpty() && at < messages.first().at
        for (e in known) {
            val i = place(e.at!!)
            if (i < 0 && dropped(e.at)) continue
            if (i < 0 || messages[i].text != preview(e.text.orEmpty())) return false
            // It waited when the index was made, and may have been delivered since.
            messages[i] = messages[i].copy(ts = e.ts)
        }
        for ((at, ts) in news.delivered) {
            val i = place(at ?: return false)
            if (i >= 0 && ts != null) messages[i] = messages[i].copy(ts = ts) else if (i < 0 && !dropped(at)) return false
        }
        for (at in news.pulled) place(at ?: return false).let { if (it >= 0) messages.removeAt(it) }
        // By their place in the file: one that was delivered stands in the page where that happened.
        new.sortedBy { it.at }.mapTo(messages) { PersonMark(it.at!!, it.ts, preview(it.text.orEmpty())) }
        val over = (messages.size - MOST).coerceAtLeast(0)
        _index.value = held.copy(messages = if (over > 0) messages.drop(over) else messages, size = page.nextOffset, dropped = held.dropped + over)
        return true
    }

    /**
     * Returns once the ask in flight WHEN CALLED has answered (a failure and an
     * older daemon's null count) or was let go; at once when none is. An ask
     * folded in after the call is not waited for: while the person's messages
     * keep landing, each one folds in a new ask before the last has answered,
     * and a wait on all of them never ended. What a session's open waits on
     * before its map (OverviewCadence).
     */
    suspend fun awaitIdle() {
        job?.join()
    }

    fun refresh() {
        if (!supported) return
        if (job?.isActive == true) {
            again = true
            return
        }
        again = false
        synchronized(this) { asking = true }
        val gen = generation
        val ask = scope.launch {
            val r = runCatching { fetch() }
            if (r.isFailure) currentCoroutineContext().ensureActive()
            if (gen != generation) return@launch
            val misfit = synchronized(this@PersonIndexFeed) {
                asking = false
                owed = r.isFailure
                r.onSuccess { got ->
                    if (got == null) supported = false
                    _index.value = got
                }
                val came = meanwhile.toList()
                meanwhile.clear()
                r.getOrNull() != null && came.any { !append(it) }
            }
            if (misfit) again = true
        }
        job = ask
        // The asks that arrived meanwhile fold into ONE more, as its own job. Not
        // after a reset (it cancels this one) or once another refresh has started it.
        ask.invokeOnCompletion { cause -> if (cause == null && again && job === ask) refresh() }
    }

    fun reset() {
        generation++
        job?.cancel()
        job = null
        again = false
        synchronized(this) { reached = null; asking = false; owed = false; meanwhile.clear(); waiting.clear() }
        supported = true
        _index.value = null
    }

    companion object {
        /** Whether a tail page carries a new message of the person's, which moves the index. */
        fun brings(page: TranscriptPage): Boolean = page.events.any { it.kind == "user" && !it.sidechain }

        /** The server's own numbers (lib/personindex.js): the messages it keeps, and how long the words of one are. */
        private const val MOST = 5000
        private const val WORDS = 60

        /** One clean line of a message, as the server makes it: without what cannot be seen, blanks as one, an ellipsis when cut. */
        internal fun preview(text: String): String {
            val out = StringBuilder()
            var gap = false
            val end = minOf(text.length, WORDS * 8)
            var i = 0
            while (i < end) {
                val pair = text[i].isHighSurrogate() && i + 1 < end && text[i + 1].isLowSurrogate()
                val c = if (pair) 0x10000 + ((text[i].code - 0xd800) shl 10) + (text[i + 1].code - 0xdc00) else text[i].code
                val n = if (pair) 2 else 1
                if (unseen(c) || blank(c)) {
                    gap = out.isNotEmpty()
                } else {
                    if (out.length + n + (if (gap) 1 else 0) > WORDS) return out.append('…').toString()
                    if (gap) out.append(' ')
                    out.append(text, i, i + n)
                    gap = false
                }
                i += n
            }
            return out.toString()
        }

        private fun unseen(c: Int) = c < 0x20 || c in 0x7f..0x9f || c in 0x200b..0x200f || c in 0x2028..0x202e || c in 0x2060..0x206f || c == 0xfeff || c == 0x061c || c in 0xe0000..0xe007f

        private fun blank(c: Int) = c == 0x20 || c == 0xa0 || c == 0x1680 || c in 0x2000..0x200a || c == 0x202f || c == 0x205f || c == 0x3000
    }
}

/**
 * The pure parts of the list's top: when to load, how to keep the reader's place
 * when a page lands above them, and which row an index entry names.
 */
object EarlierRows {
    /** How many screens' worth of rows above the first visible one start the next page. */
    const val SCREENS: Int = 3

    /** The retry row's list key (shown only after a failure). */
    const val RETRY_KEY: String = "earlier-retry"

    /** The bottom's retry row's list key (shown only after a page below failed). */
    const val LATER_RETRY_KEY: String = "later-retry"

    /** Whether the reader is within [SCREENS] screens of rows of the top of what is loaded. */
    fun nearTop(firstRow: Int, rowsOnScreen: Int): Boolean = firstRow < maxOf(1, rowsOnScreen) * SCREENS

    /** Whether the reader is within [SCREENS] screens of rows of the bottom of what is loaded. */
    fun nearBottom(lastRow: Int, rowCount: Int, rowsOnScreen: Int): Boolean =
        lastRow >= rowCount - maxOf(1, rowsOnScreen) * SCREENS

    /** The seq of the event a row began with: what its list key is made from. */
    fun seqOfRow(row: TranscriptGroups.Row): Int? = when (row) {
        is TranscriptGroups.Row.Single -> row.event.seq
        is TranscriptGroups.Row.Subagents -> row.events.firstOrNull()?.seq
    }

    /** One row the reader could see: the seq of its first event and its offset in the viewport. */
    data class Seen(val seq: Int, val offset: Int)

    /**
     * The seq a [TranscriptGroups.keys] key was made from, or null for anything
     * that is not a transcript row (the retry row, the queued notes).
     */
    fun seqOfKey(key: Any?): Int? {
        val k = key as? String ?: return null
        if (k.length < 2 || (k[0] != 's' && k[0] != 'a')) return null
        return k.substring(1).substringBefore('#').toIntOrNull()
    }

    /** The row holding the event [seq]: a subagent run that grew across the seam still holds it. */
    fun rowOfSeq(rows: List<TranscriptGroups.Row>, seq: Int): Int? {
        rows.forEachIndexed { i, row ->
            val holds = when (row) {
                is TranscriptGroups.Row.Single -> row.event.seq == seq
                is TranscriptGroups.Row.Subagents -> row.events.any { it.seq == seq }
            }
            if (holds) return i
        }
        return null
    }

    /**
     * Where the reader goes back to after a page landed above them: the first row
     * they could see that is still in [rows] (by the event it began with, so a
     * subagent run that merged with the page's last events counts), and the
     * offset it had. Rows keep their seq across a prepend (prependTranscriptPage).
     */
    fun restore(seen: List<Seen>, rows: List<TranscriptGroups.Row>): Pair<Int, Int>? {
        for (s in seen) {
            val i = rowOfSeq(rows, s.seq) ?: continue
            return i to s.offset
        }
        return null
    }

    /**
     * The row an index entry names: the person's bubble with exactly [at]; else
     * the first of theirs at or after [at] whose words start like [preview] (a
     * message typed while Claude was busy is indexed at its enqueue, and a page
     * that splits enqueue from delivery draws it lower); else the first of theirs
     * at or after [at].
     */
    fun rowFor(rows: List<TranscriptGroups.Row>, at: Long, preview: String?): Int? {
        fun mine(row: TranscriptGroups.Row) =
            (row as? TranscriptGroups.Row.Single)?.event?.takeIf { it.kind == "user" && it.at != null }
        rows.forEachIndexed { i, r -> if (mine(r)?.at == at) return i }
        val want = preview?.let { previewLine(it).removeSuffix("…").trimEnd() }?.takeIf { it.isNotEmpty() }
        if (want != null) {
            rows.forEachIndexed { i, r ->
                val e = mine(r) ?: return@forEachIndexed
                if (e.at!! >= at && previewLine(e.text.orEmpty()).startsWith(want)) return i
            }
        }
        rows.forEachIndexed { i, r -> if ((mine(r)?.at ?: -1L) >= at) return i }
        return null
    }

    /**
     * [text] on one line the way the daemon cleans an index preview, uncut:
     * controls, bidi, zero-width, separators and tags become a gap, runs of gaps
     * and spaces one space, none at either end.
     */
    fun previewLine(text: String): String {
        val out = StringBuilder()
        var gap = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val pair = c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()
            val cp = if (pair) ((c.code - 0xD800) shl 10) + (text[i + 1].code - 0xDC00) + 0x10000 else c.code
            val width = if (pair) 2 else 1
            if (stripped(cp) || c.isWhitespace()) {
                gap = out.isNotEmpty()
            } else {
                if (gap) out.append(' ')
                out.append(text, i, i + width)
                gap = false
            }
            i += width
        }
        return out.toString()
    }

    private fun stripped(c: Int): Boolean =
        c < 0x20 || c in 0x7f..0x9f || c in 0x200b..0x200f || c in 0x2028..0x202e ||
            c in 0x2060..0x206f || c == 0xfeff || c == 0x061c || c in 0xe0000..0xe007f
}
