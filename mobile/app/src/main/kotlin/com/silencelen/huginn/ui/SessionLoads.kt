package com.silencelen.huginn.ui

import com.silencelen.huginn.data.AgentRun
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.TranscriptPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * What opening a session loads besides its pane, and THE ORDER IT LOADS IT IN:
 * the history first.
 *
 * ⚠ THE HISTORY IS WHAT THE READER OPENED THE SESSION FOR, and it used to queue
 * behind the strip. Opening a session put the transcript, the stream strip's
 * `agents?all=1` and the overview map on the wire together. The daemon answers
 * one request at a time, and `agents?all=1` on a session that had run ~160
 * subagents took ~3 s with nothing else answered meanwhile: on the owner's phone
 * the history appeared at ~5 s, after the strip. So the optional loads now wait
 * for the history's FIRST ANSWER (a page, or a failure, so a session with no
 * transcript does not hold them): [startAgents] does, and the view model's
 * overview poll asks [awaitHistory] before its first fetch unless the Overview
 * tab is what is on screen. Once everything has loaded the screen is the same as
 * it was; only the order changed.
 *
 * Out of the view model for the reason [AgentStream] is: `HuginnViewModel` is an
 * `AndroidViewModel`, nothing here may touch an Application on this host, and
 * the open is the part with the failures in it. One instance for the view
 * model's life, reused session after session, like the polls it replaced.
 *
 * Earlier history loads BY ITSELF as the reader nears the top (D3a): [earlier]
 * holds the rules (one page at a time, a failure stops it until Retry), and the
 * person's index for the ruler ([index]) is asked once the history has answered.
 *
 * @param errText the reader's sentence for a failure ([errorTextFor]).
 */
internal class SessionLoads(
    private val scope: CoroutineScope,
    private val client: HuginnClient,
    private val errText: (Throwable) -> String,
    private val maxEvents: Int = MAX_TRANSCRIPT_EVENTS,
    private val tailMs: Long = TAIL_MS,
    private val agentsMs: Long = HuginnViewModel.AGENTS_POLL_MS,
) {
    private val _history = MutableStateFlow<TranscriptPage?>(null)

    /** The session's own transcript, tailed. Null until its first page lands. */
    val history: StateFlow<TranscriptPage?> = _history.asStateFlow()

    private val _historyError = MutableStateFlow<String?>(null)

    /** Why there is no history to show — only while none has ever landed. */
    val historyError: StateFlow<String?> = _historyError.asStateFlow()

    /** The person's index of the open session, for the ruler; null before it lands and from an older daemon. */
    private val indexFeed = PersonIndexFeed(scope) { openFor?.let { client.sessionTranscriptIndex(it) } }
    val index: StateFlow<PersonIndex?> = indexFeed.index

    /**
     * The walk back from the oldest page on screen. ⚠ THE ANSWER IS ONLY FOR THE
     * SESSION THAT ASKED: a page that arrived after the reader had opened another
     * session used to be welded on top of THAT session's transcript, so every
     * place that drops the handle resets this, which drops the page in flight.
     */
    private val earlier = EarlierPager(
        scope = scope,
        start = { window.start ?: window.page?.windowStart },
        read = { until -> client.sessionTranscript(openFor ?: error("no session open"), until = until) },
        put = { older -> publish(HistoryWindow.prepend(window, older, ceiling)) },
        index = { indexFeed.index.value },
        // A tick far back: a window around it, not every page between (D3b).
        far = { at -> if (HistoryWindow.isFar(window, at, ceiling)) HistoryWindow.farEnd(indexFeed.index.value, at) else null },
        around = { pages, end -> publish(HistoryWindow.around(window, pages, end, ceiling)) },
        // Below a window that no longer reaches the tail: the next newer page as the
        // reader nears its bottom, and the tail again once it gets there.
        below = EarlierPager.Below(
            end = { window.end },
            until = { HistoryWindow.nextBelow(window, indexFeed.index.value, tailOffset) },
            read = { from, until -> client.sessionTranscript(openFor ?: error("no session open"), offset = from, until = until) },
            put = { pages, end -> publish(HistoryWindow.append(window, pages, end, tailOffset, ceiling)) },
        ),
    )
    val earlierLoad: StateFlow<EarlierLoad> = earlier.load

    /** The bottom of a detached window: a page below on its way, or the quiet retry row after one failed. */
    val laterLoad: StateFlow<EarlierLoad> = earlier.later

    /** The row [loadUntil] asks the list to show. */
    val reveal: StateFlow<Reveal?> = earlier.reveal

    /** The last jump that did not show its row ([EarlierPager.missed]). */
    val missed: StateFlow<Reveal?> = earlier.missed

    private val _agents = MutableStateFlow<List<AgentRun>>(emptyList())

    /** Every agent the session has spawned, for the picker strip. See [fetchStreamAgents]. */
    val agents: StateFlow<List<AgentRun>> = _agents.asStateFlow()

    /** The session whose history is loading or loaded here, or null. */
    private var openFor: String? = null

    /**
     * The loaded part of the conversation and its edges (D3b, [HistoryWindow]):
     * its start is the handle for reading further back, null until a page lands
     * and 0 once the whole conversation is in view. ⚠ THE PHONE'S MEMORY BOUND:
     * at most [ceiling] events (4 x maxEvents, 2400) plus one page on its way.
     */
    private var window = TranscriptWindow()
    private val ceiling: Int get() = maxEvents * MAX_EXTENDED_FACTOR

    private val _detachedAt = MutableStateFlow<Long?>(null)

    /** Where the window stops once it no longer reaches the live tail (the pill reads "Jump to latest"); null while it does. */
    val detachedAt: StateFlow<Long?> = _detachedAt.asStateFlow()

    /** The reader is not following the tail: the rows they read are never trimmed under them. */
    @Volatile private var reading = false

    /** "Jump to latest" asked for: the next tail read is a cold one that replaces the window. */
    @Volatile private var cold = false
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var tailOffset: Long? = null

    private fun publish(w: TranscriptWindow) {
        window = w
        _history.value = w.page
        _detachedAt.value = w.end
    }

    /** Whether the reader is reading history rather than following the tail; the list reports it. */
    fun setReading(on: Boolean) {
        reading = on
    }

    /** The pill while detached: reads the tail afresh, at once, in place of the window. */
    fun backToLatest() {
        if (!window.detached) return
        cold = true
        wake.trySend(Unit)
    }

    /**
     * The conversation somebody went away from while they were reading further up, for when they come back to it: what was
     * loaded, and how far the tail had been read. The last [PARKED] of them: they can be the largest thing the app holds.
     */
    private class Parked(val window: TranscriptWindow, val tail: Long?)
    private val parked = LinkedHashMap<String, Parked>()

    private val _stays = MutableStateFlow(false)

    /** This open brought back what was loaded before: the list stands where it stood, and not at the newest. */
    val stays: StateFlow<Boolean> = _stays.asStateFlow()

    /** Nobody comes back to [name]: the next time it is opened, it opens at its newest. */
    fun forget(name: String) {
        parked.remove(name)
    }

    private var tailJob: Job? = null
    private var agentsJob: Job? = null

    /**
     * Completed by the open session's first answer. Starts completed, so nothing
     * waits on a session that is not loading here.
     */
    private var firstAnswer: CompletableDeferred<Unit> = CompletableDeferred(Unit)

    private val _opens = MutableStateFlow(0L)

    /**
     * Which open of the history this is, moved by every [startHistory] (after
     * the page is cleared). The screen keys its "first answer drawn" effect on
     * it: a first answer EQUAL to the previous open's (a data class, after a
     * return from the background) changes no other key, so it was never said
     * drawn and the map waited for [awaitOpened]'s ceiling.
     */
    val opens: StateFlow<Long> = _opens.asStateFlow()

    /** Tails the session's Claude transcript: the structured conversation view. */
    fun startHistory(name: String) {
        tailJob?.cancel()
        _history.value = null
        _historyError.value = null
        clearWindow()
        earlier.reset()
        indexFeed.reset()
        openFor = name
        val back = parked.remove(name)
        _stays.value = back != null
        if (back != null) {
            reading = true
            publish(back.window)
        }
        // Whatever waited on the previous open is released, never stranded.
        firstAnswer.complete(Unit)
        val answered = CompletableDeferred<Unit>()
        firstAnswer = answered
        drawnGate.complete(Unit)
        drawnGate = CompletableDeferred()
        _opens.value += 1
        tailJob = scope.launch {
            tailOffset = back?.tail
            var resumed = back != null
            try {
                while (isActive) {
                    val coldRead = cold
                    val r = runCatching { client.sessionTranscript(name, if (coldRead) null else tailOffset) }
                    // ⚠ A CANCELLATION IS THIS POLL ENDING, NOT A HISTORY THAT
                    // WOULD NOT LOAD. Caught by runCatching, it reached the branch
                    // below and could draw the cancellation as an error on the
                    // NEXT session's empty screen. The chat's loader learned this
                    // first (loadChatTranscript).
                    if (r.isFailure) ensureActive()
                    r.onSuccess { page ->
                        _historyError.value = null
                        // The tmux name now belongs to a different Claude session, so
                        // both handles into the old transcript are void: the offset is
                        // a byte position in a file this session never wrote, and the
                        // history handle points into its history. Start over; the next
                        // poll reads the new session's tail from scratch.
                        val restart = isTranscriptRestart(_history.value, page)
                        val first = !restart && (window.start == null || resumed)
                        // More came meanwhile than one page holds: what is loaded ends before a gap then, and
                        // the pages below it are read as somebody gets there, as after a jump far back.
                        if (resumed && !restart && !window.detached && page.windowStart > (tailOffset ?: 0L)) publish(window.copy(end = tailOffset))
                        resumed = false
                        if (restart) {
                            tailOffset = null
                            cold = false
                            earlier.reset()
                            indexFeed.reset()
                            publish(HistoryWindow.tail(window, page, reading, maxEvents))
                        } else if (coldRead) {
                            // "Jump to latest": the tail read afresh replaces the detached
                            // window, and a page on its way for the old one is dropped.
                            cold = false
                            tailOffset = page.nextOffset
                            earlier.reset()
                            publish(HistoryWindow.reattach(window, page))
                        } else {
                            tailOffset = page.nextOffset
                            // :core's window, not a merge of its own: the rules for the
                            // ceiling (never the rows being read, never a gap) are shared
                            // with the desktop. See HistoryWindow.
                            publish(HistoryWindow.tail(window, page, reading, maxEvents))
                        }
                        // The ruler's index: whole once the history is on screen, then
                        // carried on with what the tail brings.
                        if (!restart) indexFeed.page(page, start = first)
                    }.onFailure { e ->
                        if (_history.value == null) {
                            _historyError.value = when {
                                e is HuginnClient.HuginnException && e.code == 409 -> e.message
                                else -> errText(e)
                            }
                        }
                    }
                    answered.complete(Unit)
                    withTimeoutOrNull(tailMs) { wake.receive() }
                }
            } finally {
                // Ended before it answered: what was waiting goes ahead.
                answered.complete(Unit)
            }
        }
    }

    /**
     * Waits until [name]'s history has had its first answer, when [name]'s history
     * is what is loading here. Returns at once for anything else, so a caller can
     * never be held by a session that is not open.
     */
    suspend fun awaitHistory(name: String) {
        if (openFor == name) firstAnswer.await()
    }

    /**
     * Completed once the open session's first answer is ON SCREEN ([drawn]).
     * Starts completed, like [firstAnswer], and every open replaces it.
     */
    private var drawnGate: CompletableDeferred<Unit> = CompletableDeferred(Unit)

    /** Completed by the strip's first answer ([startAgents]). Starts completed. */
    private var agentsAnswer: CompletableDeferred<Unit> = CompletableDeferred(Unit)

    /**
     * The screen drew [name]'s first answer: its first page, or the sentence that
     * stands in for one. Counts only for the session loading here, and only once
     * that answer has landed: a frame that drew the previous open's page says
     * nothing about this one. Said again for later pages; only the first counts.
     */
    fun drawn(name: String) {
        if (openFor == name && firstAnswer.isCompleted) drawnGate.complete(Unit)
    }

    /**
     * ⚠ THE MAP WAITS FOR THE OPEN TO BE DONE (12-05). Waits until [name]'s first
     * answer is on screen ([drawn]) and the open's own first loads have answered:
     * the history, the strip's list ([startAgents]) and the ruler's index, which
     * is asked once the history answers. The view model's overview poll waits on
     * this and then [OverviewCadence.SETTLE_MS] before its first fetch behind
     * another tab. Returns at once for a session that is not loading here, and
     * leaving the session releases it, like [awaitHistory].
     */
    suspend fun awaitOpened(name: String) {
        if (openFor != name) return
        val drawnNow = drawnGate
        // A ceiling: an open that is never done (a page never drawn, a load the
        // host never answers) must not keep the map from ever starting.
        withTimeoutOrNull(OverviewCadence.OPEN_CEILING_MS) {
            firstAnswer.await()
            drawnNow.await()
            agentsAnswer.await()
            indexFeed.awaitIdle()
        }
    }

    /**
     * Leaving the session. Its handles go with it: kept, they made the NEXT
     * session's first "load earlier" ask for a byte offset into a file it never
     * wrote, and a spinner left true could never be cleared, since only the
     * in-flight request clears it and that request is now for somebody else.
     */
    fun stopHistory(comesBack: Boolean = false) {
        tailJob?.cancel()
        tailJob = null
        val name = openFor
        if (comesBack && reading && name != null && window.page != null) {
            parked.remove(name)
            parked[name] = Parked(window, tailOffset)
            if (parked.size > PARKED) parked.remove(parked.keys.first())
        }
        _stays.value = false
        openFor = null
        firstAnswer.complete(Unit)
        drawnGate.complete(Unit)
        _history.value = null
        _historyError.value = null
        clearWindow()
        earlier.reset()
        indexFeed.reset()
    }

    private fun clearWindow() {
        window = TranscriptWindow()
        _detachedAt.value = null
        reading = false
        cold = false
    }

    /**
     * Reads the page before the oldest one on screen and puts it in front: asked
     * by the list whenever the reader is near the top, and by its retry row
     * ([retry]) after a failure. See [EarlierPager] for the rules.
     *
     * A cold open only gets the tail, and on a long session that is a sliver of
     * it — 51 events out of 3452 on a real transcript here. Pages abut, because
     * a windowStart is a record boundary, so this neither repeats nor skips.
     */
    fun loadEarlier(name: String, retry: Boolean = false) {
        if (stillReading(name)) earlier.loadEarlier(retry)
    }

    /** Reads the page after the newest one on screen, for a window that no longer reaches the tail. */
    fun loadLater(name: String, retry: Boolean = false) {
        if (stillReading(name)) earlier.loadLater(retry)
    }

    /**
     * Loads [name]'s pages until the index entry at [at] is on screen, then asks
     * the list to show its row ([reveal]). See [EarlierPager.loadUntil].
     */
    suspend fun loadUntil(name: String, at: Long): Boolean {
        if (!stillReading(name)) return false
        // A jump is reading history: the tail must not trim the rows it is loading.
        // A jump that fails leaves the reader where they were, following or not.
        val was = reading
        reading = true
        return earlier.loadUntil(at).also { if (!it) reading = was }
    }

    /** The list has shown [r]. */
    fun revealed(r: Reveal) = earlier.revealed(r)

    /** The list could not find a jump's row. */
    fun notShown(r: Reveal) = earlier.notShown(r)

    /** An agent's stream went on screen: a jump of the conversation's ends, its row no longer asked for. */
    fun dropJump() = earlier.dropJump()

    /** Whether [name] is still the session on screen — see [loadEarlier]. */
    private fun stillReading(name: String): Boolean = pageStillWanted(name, openFor)

    /**
     * The agents themselves, for the strip — after the history has answered.
     *
     * Lifecycle-gated by its caller like every poll on the session screen:
     * `?all=1` lifts the daemon's recency filter, so this is the one agents call
     * that grows without bound and must not run from a pocket.
     */
    fun startAgents(name: String) {
        agentsJob?.cancel()
        // Whatever waited on the previous list is released, never stranded.
        agentsAnswer.complete(Unit)
        val answered = CompletableDeferred<Unit>()
        agentsAnswer = answered
        agentsJob = scope.launch {
            try {
                awaitHistory(name)
                while (isActive) {
                    runCatching { fetchStreamAgents(client, name) }
                        .onSuccess { _agents.value = it }
                    // A failure is an answer too: a strip that cannot load holds no map.
                    answered.complete(Unit)
                    delay(agentsMs)
                }
            } finally {
                answered.complete(Unit)
            }
        }
    }

    fun stopAgents() {
        agentsJob?.cancel()
        agentsJob = null
        agentsAnswer.complete(Unit)
        _agents.value = emptyList()
    }

    companion object {
        /** The history tail's pace while a session is open. */
        const val TAIL_MS: Long = 2_500

        /** So many conversations are kept as they were left, for the way back. */
        const val PARKED: Int = 2
    }
}
