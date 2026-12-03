package com.silencelen.huginn.ui

import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.TranscriptPage
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope

/**
 * A picked agent's stream, kept by the same rules as the conversation (D3):
 * a [TranscriptWindow] with its tail cursor, landed by [HistoryWindow] and loaded
 * both ways by an [EarlierPager] ([pager]). So an agent's earlier history loads
 * page after page however long the agent ran, a reader who is not following
 * never has the rows they scrolled to trimmed under them (past the ceiling the
 * window stops taking the tail, and the pages below load as they near its
 * bottom), a failed page leaves a Retry row, and "Jump to latest" reads the tail
 * afresh. It replaces a tail merge that trimmed the oldest rows past the ceiling
 * and a walk back that stopped at a fixed count with nothing on screen to say so.
 *
 * Not locked itself: the owner changes it on one thread (the phone) or under its
 * own lock (the desktop), and hands the same lock to [pager] as its guard.
 */
class StreamWindow {
    /** The loaded part of the stream and its edges. */
    @Volatile var window = TranscriptWindow()
        private set

    /** Where the next tail read goes on from; null before the first page and after a restart. */
    @Volatile var offset: Long? = null
        private set

    /** The reader is not following the tail: the rows they read are never trimmed under them. */
    @Volatile var reading = false

    /** "Jump to latest" asked for: the next tail read is a cold one that replaces the window. */
    @Volatile var cold = false
        private set

    /** Where the next tail read starts: null reads the tail cold. */
    fun tailFrom(): Long? = if (cold) null else offset

    /**
     * One tail read landed, read cold when [coldRead] (what [tailFrom] said when it
     * was asked). A restart (another run under the same id) opens the window again
     * from the next read; a cold read replaces a detached window.
     *
     * @return true when what is in flight for the old window must be dropped (the owner resets its pager).
     */
    fun land(page: TranscriptPage, coldRead: Boolean): Boolean {
        val restart = isTranscriptRestart(window.page, page)
        when {
            restart -> {
                offset = null
                cold = false
                window = HistoryWindow.tail(window, page, reading)
            }
            coldRead -> {
                cold = false
                offset = page.nextOffset
                window = HistoryWindow.reattach(window, page)
            }
            else -> {
                offset = page.nextOffset
                window = HistoryWindow.tail(window, page, reading)
            }
        }
        return restart || coldRead
    }

    /** "Jump to latest" on a detached window: the next tail read is cold. False when attached. */
    fun backToLatest(): Boolean {
        if (!window.detached) return false
        cold = true
        return true
    }

    /** Another stream, or none: nothing of this one is kept. */
    fun clear() {
        window = TranscriptWindow()
        offset = null
        reading = false
        cold = false
    }

    /**
     * The pager for this stream, the conversation's rules: one page above at a
     * time, pages below a detached window, a failure stops it until Retry, and a
     * page lands only where appd's offsets say it belongs.
     *
     * @param read one read of the stream's transcript as appd takes it (`offset`
     *   null and `until`: the page that ends there; both: the records between).
     * @param cuts whether appd ends a forward read at the last whole record (a daemon
     *   that has the person's index does), so a page below may aim at about a page.
     * @param guard the owner's lock, around every landing.
     * @param changed told after every change the pager lands, inside [guard].
     */
    fun pager(
        scope: CoroutineScope,
        read: suspend (offset: Long?, until: Long) -> TranscriptPage,
        cuts: () -> Boolean = { false },
        guard: (() -> Unit) -> Unit = { it() },
        changed: () -> Unit = {},
    ): EarlierPager = EarlierPager(
        scope = scope,
        start = { window.start ?: window.page?.windowStart },
        read = { until -> read(null, until) },
        put = { older ->
            window = HistoryWindow.prepend(window, older)
            changed()
        },
        index = { if (cuts()) UNMARKED else null },
        guard = guard,
        below = EarlierPager.Below(
            end = { window.end },
            until = { HistoryWindow.nextBelow(window, if (cuts()) UNMARKED else null, offset) },
            read = { from, until -> read(from, until) },
            put = { pages, end ->
                window = HistoryWindow.append(window, pages, end, offset)
                changed()
            },
        ),
    )

    private companion object {
        /**
         * The person's index as an agent's stream may use it: none of its marks (they
         * are bytes of the session's own file, not the agent's), only that the daemon
         * has one, and so ends a forward read at the last whole record.
         */
        val UNMARKED = PersonIndex()
    }
}
