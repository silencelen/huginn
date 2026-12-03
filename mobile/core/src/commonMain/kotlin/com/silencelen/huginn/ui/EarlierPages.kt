package com.silencelen.huginn.ui

import com.silencelen.huginn.data.PersonIndex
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
 * Paging backwards through ONE transcript stream, for both clients: the
 * session's own history and a picked agent's, on the phone and the desktop.
 *
 * The rules the list leans on now that history loads by itself as the reader
 * nears the top (D3a):
 *  * ONE PAGE AT A TIME. A page read of a huge transcript holds the daemon for up
 *    to a second, and the list asks on every frame it is near the top, so every
 *    ask while a page is on its way is folded into that page.
 *  * A FAILURE STOPS THE AUTO-LOAD until the reader taps Retry ([loadEarlier]
 *    with `retry`): the list would otherwise ask again on every frame against a
 *    daemon that is failing. A page that reaches no further back
 *    (`windowStart >= until`) is a failure too, never a loop.
 *  * NOTHING AT THE START: once the handle is 0 there is nothing to ask for.
 *  * [reset] whenever the owner drops its handle (another session, another
 *    stream, a restart under the same name): the page in flight is for a
 *    transcript that is no longer on screen and is never put.
 *
 * The owner keeps its own handle and its own prepend, exactly as before: [start]
 * reads where the oldest page on screen begins, [put] prepends a page and moves
 * that handle.
 *
 * @param index the person's index for [loadUntil]'s preview, when there is one.
 * @param far for an entry [loadUntil] would have to page a long way back to, where a window around it ends
 *   (D3b: [HistoryWindow.isFar], [HistoryWindow.farEnd]); null walks back page by page.
 * @param around puts such a window, oldest page first, and the byte it ends at, in place of the one on screen.
 */
class EarlierPager(
    private val scope: CoroutineScope,
    private val start: () -> Long?,
    private val read: suspend (until: Long) -> TranscriptPage,
    private val put: (TranscriptPage) -> Unit,
    private val index: () -> PersonIndex? = { null },
    private val far: (at: Long) -> Long? = { null },
    private val around: (pages: List<TranscriptPage>, end: Long) -> Unit = { _, _ -> },
    private val ceiling: Int = MAX_WINDOW_EVENTS,
) {
    private val _load = MutableStateFlow(EarlierLoad.IDLE)
    val load: StateFlow<EarlierLoad> = _load.asStateFlow()

    private val _reveal = MutableStateFlow<Reveal?>(null)

    /** The row [loadUntil] asks the list to show, until the list says it has. */
    val reveal: StateFlow<Reveal?> = _reveal.asStateFlow()

    // Volatile: the desktop's controller scope is multi-threaded, and a reset on
    // the UI thread must be seen by the page that lands on another.
    @Volatile private var job: Job? = null
    @Volatile private var generation = 0L
    private var reveals = 0L

    /**
     * Reads the page before the oldest one on screen, unless one is already on its
     * way, the last one failed (unless [retry]), or the start is on screen.
     *
     * @return true when a request went out.
     */
    fun loadEarlier(retry: Boolean = false): Boolean = launchPage(retry) != null

    /**
     * Loads pages until the one holding [at] (a byte in the paging space, an
     * entry of [PersonIndex]) is on screen, then asks the list to show its row
     * ([reveal]). Waits for a page already on its way rather than asking beside
     * it; a tap is a request, so a failed walk is tried once more.
     *
     * @return false when a page failed, made no progress, or the stream was left.
     */
    suspend fun loadUntil(at: Long): Boolean {
        val gen = generation
        while (true) {
            job?.join()
            if (gen != generation) return false
            val from = start() ?: return false
            if (from <= at) {
                val preview = index()?.messages?.firstOrNull { it.at == at }?.text
                _reveal.value = Reveal(at, preview, ++reveals)
                return true
            }
            // Far back: a window around the entry, not every page between (D3b).
            val end = far(at)
            val next = (if (end != null) launchWindow(at, end) else launchPage(retry = true)) ?: return false
            next.join()
            if (gen != generation || _load.value == EarlierLoad.FAILED) return false
        }
    }

    /** The list has scrolled to [r]. */
    fun revealed(r: Reveal) {
        if (_reveal.value?.id == r.id) _reveal.value = null
    }

    /** The owner dropped its handle: whatever is in flight is for another transcript. */
    fun reset() {
        generation++
        job?.cancel()
        job = null
        _load.value = EarlierLoad.IDLE
        _reveal.value = null
    }

    /**
     * Reads a window around the entry at [at] in place of the one on screen:
     * pages back from [end] until one holds it, keeping the oldest [ceiling]
     * events' worth when the entry's turn is longer than that (the window then
     * ends earlier). [around] puts it; a page that makes no progress fails.
     */
    private fun launchWindow(at: Long, end: Long): Job? {
        if (job?.isActive == true) return null
        val gen = generation
        _load.value = EarlierLoad.LOADING
        val launched = scope.launch {
            val r = runCatching { readAround(at, end) }
            if (r.isFailure) currentCoroutineContext().ensureActive()
            if (gen != generation) return@launch
            val got = r.getOrNull()
            if (got == null) {
                _load.value = EarlierLoad.FAILED
            } else {
                around(got.first, got.second)
                _load.value = EarlierLoad.IDLE
            }
        }
        job = launched
        return launched
    }

    private suspend fun readAround(at: Long, end: Long): Pair<List<TranscriptPage>, Long>? {
        val pages = ArrayDeque<TranscriptPage>()
        var stop = end
        var until = end
        var events = 0
        while (true) {
            val p = read(until)
            if (p.windowStart >= until) return null
            pages.addFirst(p)
            events += p.events.size
            while (events > ceiling && pages.size > 1) {
                val newest = pages.removeLast()
                events -= newest.events.size
                stop = newest.windowStart
            }
            if (p.windowStart <= at) return pages.toList() to stop
            until = p.windowStart
        }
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
            if (gen != generation) return@launch
            val older = r.getOrNull()
            if (older == null || older.windowStart >= until) {
                _load.value = EarlierLoad.FAILED
            } else {
                put(older)
                _load.value = EarlierLoad.IDLE
            }
        }
        job = launched
        return launched
    }
}

/**
 * The person's index for one open session (`GET .../transcript/index`), for the
 * ruler: asked on open, again when the tail brings a new message of the person
 * ([brings]), and forgotten on [reset] (another session, or another Claude
 * session under the same name).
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

    @Volatile private var job: Job? = null
    @Volatile private var again = false
    @Volatile private var generation = 0L
    private var supported = true

    fun refresh() {
        if (!supported) return
        if (job?.isActive == true) {
            again = true
            return
        }
        val gen = generation
        job = scope.launch {
            do {
                again = false
                val r = runCatching { fetch() }
                if (r.isFailure) currentCoroutineContext().ensureActive()
                if (gen != generation) return@launch
                r.onSuccess { got ->
                    if (got == null) supported = false
                    _index.value = got
                }
            } while (again && supported)
        }
    }

    fun reset() {
        generation++
        job?.cancel()
        job = null
        again = false
        supported = true
        _index.value = null
    }

    companion object {
        /** Whether a tail page carries a new message of the person's, which moves the index. */
        fun brings(page: TranscriptPage): Boolean = page.events.any { it.kind == "user" && !it.sidechain }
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

    /** Whether the reader is within [SCREENS] screens of rows of the top of what is loaded. */
    fun nearTop(firstRow: Int, rowsOnScreen: Int): Boolean = firstRow < maxOf(1, rowsOnScreen) * SCREENS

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
