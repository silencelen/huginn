package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.Backoff
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareCalls
import com.silencelen.huginn.data.ShareCapture
import com.silencelen.huginn.data.ShareGate
import com.silencelen.huginn.data.Shares
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** A share this computer captures, as the share bar and the tray show it. */
data class Captured(val id: String, val session: String, val pin: ScreenPin?, val missing: Boolean = false)

/**
 * Screen sharing on this desktop (docs/design/screen-share.md): the cards, the
 * banners, and the capture of the shares the person accepted HERE.
 *
 * ⚠⚠ CAPTURE STARTS ONLY IN [accept] AND [startOwn], the person's own clicks.
 * [onDigest] can only stop a capture, never start one: the digest saying a share
 * is accepted for this client's id is not consent (any token holder can send
 * any `X-Huginn-Client`).
 *
 * ⚠⚠ WHO STOPS WHAT ([StopCall] has the rule). The person's explicit Stop
 * ([stop]: the bar, a banner or the tray) goes to ANY share, this computer's or
 * another device's, and is asked again until it lands; so is a Decline pressed
 * while this computer's Accept was on its way, once that Accept binds the
 * share here. The stops this class ORIGINATES go only to a share bound here:
 * [endAll] (Quit, an update's install, the shutdown hook), the start-up
 * reconcile (a share bound to this id that this run does not capture: left by
 * a crash), and the capture loop when it cannot go on. They all ask through
 * ONE per-share latch ([ask]), which keeps each call AND how it ended: a call
 * on its way, or one that landed, is never made again; one that failed or was
 * cancelled is made again by the next path that asks. Every call runs in
 * [stopScope], never in a capture's job and never cancelled by [endAll], and
 * [endAll] waits for every call still on its way. A screenshot's capture ends
 * after its one frame with no call (a stop would withhold that frame from the
 * session); a share that ends elsewhere just stops being captured.
 *
 * A capture's gate is asked before every look. The FIRST look waits for the
 * server to confirm the share (`GET /v1/shares`): a press or an end that raced
 * this computer's Accept wins. After that it is OPEN while the newest digest
 * lists the share as accepted/live for this client; when a digest leaves it
 * out, or while the watch stream is down, the next look asks the server first,
 * and a share that cannot be confirmed is a pause (nothing is read), never a look.
 *
 * The screen is pinned ONCE, at the press, by its id and bounds ([ScreenPin]):
 * a look that cannot find that same screen reads nothing ([PinnedGrabber]), and
 * the bar says so.
 *
 * ⚠⚠ ONCE [endAll] HAS BEGUN (Quit, an update, the shutdown hook), NOTHING ARMS
 * AGAIN in this process. A press then does nothing; an Accept or a "Share
 * screen" answering after it is stopped if it is bound here, and never read.
 */
class DesktopShares(
    private val scope: CoroutineScope,
    private val calls: ShareCalls,
    private val clientId: () -> String,
    private val clientName: () -> String? = { null },
    /** The screens, enumerated afresh at each use. */
    private val screens: ScreenSource = AwtScreens,
    /** Reads the pinned screen; never another one. */
    private val grabber: (pin: ScreenPin?) -> ScreenGrabber = { PinnedGrabber(it, screens) },
    /** Why this desktop cannot capture (Wayland), read at each press. */
    refusal: () -> String? = { CaptureSupport.refusal() },
    private val watchLive: () -> Boolean = { true },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** Which of the screens listed now the app is on: the default to share. */
    private val defaultScreen: (List<ScreenDevice>) -> Int? = { CaptureSupport.windowScreen(it) },
    private val log: (String) -> Unit = { println(it) },
) {
    private val refusalOf: () -> String? = refusal

    private class Armed(val share: Share, val pin: ScreenPin?, val n: Long) {
        @Volatile var gate: ShareGate = ShareGate.OPEN

        /** The server has said, since the arm, that this share is open and ours. */
        @Volatile var confirmed: Boolean = false
        @Volatile var missing: Boolean = false
        @Volatile var job: Job? = null
    }

    /**
     * A press of this computer on its way: an Accept ([shareId]) or a "Share
     * screen" tap ([session]; its share's id comes with the answer).
     */
    private class Flight(val shareId: String? = null, val session: String? = null) {
        /** The newest digest said the share is not open (or not ours to take). */
        @Volatile var ended: Boolean = false

        /** Its answer has been dealt with (stopped, when Quit had begun and it is bound here). */
        val done = CompletableDeferred<Unit>()

        private val seen = AtomicBoolean(false)

        /** The first [endAll] to look at this press takes it; a later one (the hook) skips it. */
        fun claim(): Boolean = seen.compareAndSet(false, true)
    }

    private val armed = ConcurrentHashMap<String, Armed>()
    private val arms = AtomicLong()
    private val flights = ConcurrentHashMap<String, Flight>()

    /** "Share screen" taps on their way, by [OWN] + session. */
    private val starts = ConcurrentHashMap<String, Flight>()
    @Volatile private var digest: List<Share>? = null
    @Volatile private var reconciled = false
    private val hidden = ConcurrentHashMap.newKeySet<String>()

    /** Shares the person declined or stopped here, or that this run ended: never armed, never read. */
    private val withdrawn = ConcurrentHashMap.newKeySet<String>()

    /**
     * Shares the person pressed Stop (or Decline) on, here: every stop call for
     * one of them is the person's own request ([StopCall.person]).
     */
    private val pressed = ConcurrentHashMap.newKeySet<String>()

    /**
     * One stop call of this process for one share, and how it ended. Who asks
     * for which share:
     * - THE PERSON'S EXPLICIT STOP (a press on the bar, the banner or the tray)
     *   is asked again until it lands, for ANY share, this computer's or
     *   another device's: it is still the person's own request. A call of it
     *   that does not land is asked again on the backoff ladder ([retryLater]),
     *   and [endAll] waits for it inside the shared 2 s like every pending
     *   stop (asking a failed one again at once). A Decline pressed while this
     *   computer's Accept was on its way, which stops the share once the Accept
     *   binds it here, is the person's own request too.
     * - Stops that Quit ([endAll]), fail() (a capture that cannot go on) or the
     *   start-up reconcile ORIGINATE go only to shares bound here: captured
     *   here, OR the newest digest shows the share bound to this client's id
     *   (for a press on its way: its own answer, or a `GET /v1/shares`). This
     *   is the J2 rule, unchanged. One of them that does not land is asked
     *   again by [endAll].
     */
    private class StopCall(
        /** Asked for a share the person pressed Stop (or Decline) on ([pressed]): asked again until it lands. */
        val person: Boolean,
        /** The calls for this share before this one that did not land: the step of [retryLater]'s ladder. */
        val failed: Int,
    ) {
        /**
         * Null while on its way; true when appd answered (its "no such share",
         * 404, too: nothing is left to stop); false when the call failed or
         * was cancelled.
         */
        @Volatile var landed: Boolean? = null

        /** Completes when the call has ended, however it ended. */
        val done = CompletableDeferred<Unit>()

        /** Ended with no answer: the next path that asks makes the call again. */
        val again: Boolean get() = landed == false

        fun end(ok: Boolean) {
            landed = ok
            done.complete(Unit)
        }
    }

    /**
     * The per-share stop latch: the person's Stop, a capture that cannot go on,
     * [endAll] (Quit and the hook), a Decline that raced an Accept and the
     * start-up reconcile all ask through it ([ask]). It records that a call was
     * asked AND how it ended.
     */
    private val stopCalls = ConcurrentHashMap<String, StopCall>()

    /**
     * Where every stop call runs: never a child of a capture's job, and never
     * cancelled by [endAll], so a stop on its way when Quit begins still lands.
     * Its own threads: [endAll] blocks its caller while it waits for them.
     */
    private val stopScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Set when [endAll] begins, never cleared: nothing arms again in this process. */
    @Volatile private var ending = false

    /** When the one budget of Quit and the hook TOGETHER runs out ([System.nanoTime]); set by the first [endAll]. */
    private val quitBy = AtomicReference<Long?>(null)

    private val _supported = MutableStateFlow(false)
    /** The daemon has screen shares (its digest carries `shares`): offer "Share screen". */
    val supported: StateFlow<Boolean> = _supported.asStateFlow()

    private val _offers = MutableStateFlow<List<Share>>(emptyList())
    /** The consent cards: offered shares this client has not answered. */
    val offers: StateFlow<List<Share>> = _offers.asStateFlow()

    private val _banners = MutableStateFlow<List<Share>>(emptyList())
    /** Every accepted or live share, from any client, each with Stop. */
    val banners: StateFlow<List<Share>> = _banners.asStateFlow()

    private val _notes = MutableStateFlow<Map<String, String>>(emptyMap())
    /** A line per share id (or `own:<session>`) about a press that did not go through. */
    val notes: StateFlow<Map<String, String>> = _notes.asStateFlow()

    private val _capturing = MutableStateFlow<Set<String>>(emptySet())
    /** The shares this desktop is capturing (accepted or started here, still open). */
    val capturing: StateFlow<Set<String>> = _capturing.asStateFlow()

    private val _captures = MutableStateFlow<List<Captured>>(emptyList())
    /** The same shares, in the order they were armed, for the share bar and the tray. */
    val captures: StateFlow<List<Captured>> = _captures.asStateFlow()

    private val _accepting = MutableStateFlow<Set<String>>(emptySet())
    /** The cards whose Accept from this computer is on its way: their buttons are held. */
    val accepting: StateFlow<Set<String>> = _accepting.asStateFlow()

    /** Why this desktop cannot capture (Wayland), or null. */
    val refusal: String? get() = refusalOf()

    fun me(): String = clientId().trim()

    /** The screens the card offers, named by place and size. */
    fun screenChoices(): List<ScreenChoice> = ScreenChoices.of(screens.screens())

    /** The screen the app is on, pinned now; null when there is no screen to pin. */
    fun defaultPin(): ScreenPin? {
        val all = screens.screens()
        return defaultScreen(all)?.let { all.getOrNull(it) }?.let(ScreenPin::of)
    }

    /** Every screen's place now (for where the bar goes). */
    fun presentScreens(): List<ScreenBox> = screens.screens().map { it.bounds }

    /** Every watch digest's `shares` (null: a daemon without screen shares). */
    fun onDigest(shares: List<Share>?) {
        digest = shares
        val me = me()
        if (shares != null && !reconciled) {
            reconciled = true
            reconcile(shares, me)
        }
        _supported.value = shares != null
        for ((id, f) in flights) {
            val s = shares?.firstOrNull { it.id == id }
            // Absent: no longer open (the digest carries open shares only).
            if (s == null || !(s.state == "offered" || s.capturing && s.boundTo(me))) f.ended = true
        }
        for ((id, a) in armed) {
            val s = shares?.firstOrNull { it.id == id }
            when {
                // Left out: ended, or a digest from before this client's own start.
                // The next look asks the server first; nothing is read meanwhile.
                s == null -> if (a.gate != ShareGate.CLOSED) a.gate = ShareGate.UNKNOWN
                // A digest from before this client's Accept: the server never goes back.
                s.state == "offered" -> Unit
                s.capturing && s.boundTo(me) -> if (a.gate != ShareGate.CLOSED) a.gate = ShareGate.OPEN
                else -> close(id)
            }
        }
        val open = shares.orEmpty().map { it.id }.toSet()
        hidden.retainAll(Shares.offers(shares).map { it.id }.toSet())
        _notes.update { n -> n.filterKeys { it.startsWith(OWN) || it in open } }
        publish()
    }

    /**
     * After a crash: the first digest of this run stops every live share bound to
     * this client's id that this run does not capture. It never resumes one.
     */
    private fun reconcile(shares: List<Share>, me: String) {
        for (s in shares) {
            if (!s.capturing || !s.boundTo(me)) continue
            if (armed.containsKey(s.id) || flights.containsKey(s.id) || !withdrawn.add(s.id)) continue
            log("[huginn] share ${s.id}: bound to this computer but not captured by this run; stopping it")
            ask(s.id)
        }
    }

    /**
     * The person's Accept on this computer: the only way a card starts a
     * capture. [pin] is the screen they picked as its chip showed it; null is
     * the screen the app is on, resolved and pinned at THIS press. With no
     * screen to pin, the press is refused with the reason and nothing binds.
     * After Quit has begun a press does nothing.
     */
    fun accept(id: String, pin: ScreenPin? = null) {
        if (ending) return
        refusal?.let { why -> note(id, why); return }
        val p = pin ?: defaultPin() ?: run { note(id, NO_SCREEN); return }
        if (armed.containsKey(id) || id in withdrawn) return
        // A second press while the first is on its way would lose to ourselves (409).
        val f = Flight(shareId = id)
        if (flights.putIfAbsent(id, f) != null) return
        publishFlights()
        scope.launch {
            try {
                val s = try {
                    calls.acceptShare(id, target = "screen", name = clientName(), kind = KIND)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (id in withdrawn) settleWithdrawn(id, e) else note(id, failure("accept", e))
                    return@launch
                }
                hidden += id
                val mine = s.capturing && s.boundTo(me())
                // Quit has begun: never read. Bound here, the share is stopped (once).
                if (ending) { if (mine) stopNow(id); return@launch }
                if (!mine) {
                    if (id !in withdrawn) note(id, "Another device has this request.")
                    return@launch
                }
                // The newest digest said it ended: nothing to arm. Otherwise the
                // capture is armed, and its first look waits for the server to
                // confirm the share.
                if (id !in withdrawn && !f.ended) arm(s, p)
                // Decline or Stop pressed at any point of the flight, even while this
                // armed: the share is bound here now, so it is stopped (one call), and
                // nothing is read (arm and the gate both refuse a withdrawn share).
                // Quit beginning while this armed is the same.
                if (id in withdrawn || ending) stopNow(id)
            } finally {
                flights.remove(id, f)
                f.done.complete(Unit)
                publishFlights()
                publish()
            }
        }
    }

    /**
     * The person's no to a card. While this computer's Accept is on its way the
     * press is remembered: once the Accept binds the share here, it is stopped.
     */
    fun decline(id: String) {
        hidden += id
        withdrawn += id
        pressed += id
        publish()
        // Settled when the Accept's answer lands.
        if (flights.containsKey(id)) return
        // The Accept landed first and armed: this Decline is its Stop.
        if (armed.containsKey(id)) { stop(id); return }
        scope.launch {
            try { calls.declineShare(id) } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                note(id, failure("decline", e))
            }
        }
    }

    /**
     * The person's Stop, for any share (this client's or another's). The capture
     * here is cancelled FIRST, so no look and no frame follow the press; a share
     * whose Accept (or start) is still on its way is never armed. Its call goes
     * through the stop latch: none while one is on its way or landed; a call
     * that failed or was cancelled is made again by this press. Whoever the
     * share is bound to, it is the person's own request: asked again until it
     * lands ([StopCall]).
     */
    fun stop(id: String) {
        withdrawn += id
        pressed += id
        val a = armed.remove(id)
        a?.let { it.gate = ShareGate.CLOSED; it.job?.cancel() }
        publish()
        ask(id)
    }

    /**
     * "Share screen" on a session: this client's own watch, accepted at once.
     * The screen the app is on is pinned at this tap; with no screen to pin the
     * tap is refused with the reason. The tap's call is a press on its way like
     * an Accept: Quit beginning meanwhile means its share is stopped if it is
     * bound here, and never read.
     */
    fun startOwn(session: String) {
        if (!_supported.value || ending) return
        val key = OWN + session
        refusal?.let { why -> note(key, why); return }
        val pin = defaultPin() ?: run { note(key, NO_SCREEN); return }
        // A second tap while the first is on its way would lose to ourselves (409).
        val f = Flight(session = session)
        if (starts.putIfAbsent(key, f) != null) return
        scope.launch {
            try {
                val s = try {
                    calls.startShare(session, target = "screen", name = clientName(), kind = KIND)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    note(key, failure("share the screen", e)); return@launch
                }
                val mine = s.capturing && s.boundTo(me())
                if (ending) { if (mine) stopNow(s.id); return@launch }
                if (!mine) { note(key, "huginn did not bind the share to this computer."); return@launch }
                arm(s, pin)
                if (ending) stopNow(s.id)
            } finally {
                starts.remove(key, f)
                f.done.complete(Unit)
            }
        }
    }

    fun dismissNote(key: String) = _notes.update { it - key }

    /**
     * Quit, an update's install, the shutdown hook. From the first call on,
     * NOTHING arms again in this process. Every capture here ends at once
     * (nothing is read after this call), and it stops ONLY shares bound to this
     * client's id:
     * - the ones it captures;
     * - presses on their way (an Accept, a "Share screen" tap) whose own answer,
     *   or one `GET /v1/shares` made now, shows them bound here.
     *
     * Anything it cannot confirm within the budget is left alone: after exit
     * nothing is captured either way, and the next start's reconcile ends it if
     * it is ours. Quit and the hook share ONE budget of [totalMs] (the first call
     * sets it). Every stop goes through the stop latch: a later call skips what
     * an earlier one asked and is on its way or landed, and asks AGAIN every
     * stop that failed or was cancelled: the person's Stop of any share, and the
     * stops of shares bound here. Before it returns it waits for EVERY stop
     * still on its way, whoever asked it (the person's Stop, a capture that
     * cannot go on, this call), inside the budget; none of them is cancelled.
     * It never waits longer, whatever the link does. Returns the shares whose
     * stop this call asked.
     */
    fun endAll(totalMs: Long = QUIT_MS): Set<String> {
        ending = true
        val by = quitBy.updateAndGet { it ?: (System.nanoTime() + totalMs * 1_000_000) }!!
        val captured = LinkedHashSet<String>()
        for (id in armed.keys.toList()) {
            armed.remove(id)?.let { a -> a.gate = ShareGate.CLOSED; a.job?.cancel(); captured += id }
        }
        withdrawn += captured
        publish()
        val flying = (flights.values + starts.values).filter { it.claim() }
        val ended = ConcurrentHashMap.newKeySet<String>()
        // Handed to the IO pool at once: this thread must never block on a call.
        for (id in captured) if (ask(id, here = false) != null) ended += id
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val settle = if (flying.isEmpty()) null else worker.launch { settleOnWayOut(flying, captured, ended) }
        settleStops(listOfNotNull(settle), by, ended)
        worker.cancel()
        return ended.toSet()
    }

    /**
     * Blocks until [jobs] and every stop call on its way (asked before or
     * meanwhile, by any path) have ended, or until [by] ([System.nanoTime]).
     * A stop that failed or was cancelled, before this call or while it waits,
     * is asked again at once (once per [endAll] call, so a link that fails fast
     * is not hammered), and that call is waited for too: the person's Stop of
     * ANY share, and every other stop, which only ever goes to a share bound
     * here ([StopCall]). It wakes at the FIRST call to end, so a failure is
     * never noticed only when the budget is gone.
     */
    private fun settleStops(jobs: List<Job>, by: Long, ended: MutableSet<String>) {
        val askedAgain = HashSet<String>()
        while (true) {
            for ((id, c) in stopCalls) {
                if (c.again && askedAgain.add(id) && ask(id, here = false) != null) ended += id
            }
            val pending = jobs.filter { !it.isCompleted } + stopCalls.values.filter { it.landed == null }.map { it.done }
            val ms = (by - System.nanoTime()) / 1_000_000
            if (pending.isEmpty() || ms <= 0) return
            val first = CountDownLatch(1)
            val handles = pending.map { j -> j.invokeOnCompletion { first.countDown() } }
            try {
                first.await(ms, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            } finally {
                handles.forEach { it.dispose() }
            }
        }
    }

    /**
     * The presses on their way when Quit began. A share is stopped only when the
     * server shows it bound HERE; when it shows it not open, or another client's,
     * there is nothing of ours to end. When it cannot say (no answer, or still
     * offered), only the press's own answer can: that answer stops it itself
     * ([accept], [startOwn]); this waits for it within the budget.
     */
    private suspend fun settleOnWayOut(flying: List<Flight>, captured: Set<String>, ended: MutableSet<String>) = coroutineScope {
        val me = me()
        val listed = try {
            calls.shares()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log("[huginn] the presses on their way could not be confirmed on the way out: ${e.message}"); null
        }
        for (f in flying) launch {
            val s = listed?.let { all ->
                if (f.shareId != null) all.firstOrNull { it.id == f.shareId }
                // One open share per session: an open one of this tap's session.
                else all.firstOrNull { it.session == f.session && it.id !in captured && (it.state == "offered" || it.capturing) }
            }
            when {
                s != null && s.capturing && s.boundTo(me) -> {
                    if (ask(s.id) != null) ended += s.id
                    stopCalls[s.id]?.done?.await()
                }
                // Not open, or another client's: this press binds nothing here.
                listed != null && f.shareId != null && s?.state != "offered" -> Unit
                listed != null && f.session != null && s != null -> Unit
                else -> f.done.await()
            }
        }
    }

    private fun arm(share: Share, pin: ScreenPin?) {
        if (ending || share.id in withdrawn) return
        val a = Armed(share, pin, arms.incrementAndGet())
        if (armed.putIfAbsent(share.id, a) != null) return
        // Quit began meanwhile and may not have seen this one: never read (the caller stops it).
        if (ending) { armed.remove(share.id, a); return }
        publish()
        val inner = grabber(pin)
        val look = ScreenGrabber {
            val l = inner.look()
            val miss = (inner as? PinWatch)?.pinMissing ?: false
            if (a.missing != miss) { a.missing = miss; publish() }
            l
        }
        a.job = scope.launch {
            try {
                ShareCapture(
                    kind = share.kind,
                    grabber = look,
                    gate = { gate(share.id, a) },
                    send = { f, seq, at -> calls.sendShareFrame(share.id, f, seq, at) },
                    clock = clock,
                    // A capture that cannot go on asks through the one-stop latch too.
                    calls = captureCalls,
                    shareId = share.id,
                    log = log,
                ).run()
            } finally {
                if (armed.remove(share.id, a)) publish()
            }
        }
    }

    private suspend fun gate(id: String, a: Armed): ShareGate {
        if (ending || armed[id] !== a || a.gate == ShareGate.CLOSED || id in withdrawn) return ShareGate.CLOSED
        if (!a.confirmed || a.gate == ShareGate.UNKNOWN || !watchLive()) {
            val now = confirm(id)
            if (a.gate != ShareGate.CLOSED) a.gate = now
            if (now == ShareGate.OPEN) a.confirmed = true
        }
        // A press (or Quit) while the server was asked wins.
        if (ending || armed[id] !== a || id in withdrawn) return ShareGate.CLOSED
        return a.gate
    }

    /** The server's word on one share, for when the digest cannot give it. */
    private suspend fun confirm(id: String): ShareGate = try {
        val s = calls.shares().firstOrNull { it.id == id }
        when {
            s == null -> ShareGate.CLOSED
            s.capturing && s.boundTo(me()) -> ShareGate.OPEN
            s.state == "offered" -> ShareGate.UNKNOWN
            else -> ShareGate.CLOSED
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: HuginnClient.HuginnException) {
        // 404: a daemon without screen shares now - nothing of this share is open.
        if (e.code == 404) ShareGate.CLOSED else ShareGate.UNKNOWN
    } catch (e: Throwable) {
        ShareGate.UNKNOWN
    }

    /**
     * A Decline pressed during an Accept whose answer did not come: whether the
     * Accept landed is unknown, so the server says. Bound here → stopped; still
     * offered → declined; anything else is not this card's to end.
     */
    private suspend fun settleWithdrawn(id: String, e: Throwable) {
        if (e is HuginnClient.HuginnException && e.code in 400..499) return
        val s = try {
            calls.shares().firstOrNull { it.id == id }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            log("[huginn] share $id: a Decline during the Accept could not be settled: ${t.message}"); null
        } ?: return
        when {
            s.capturing && s.boundTo(me()) -> stopNow(id)
            s.state == "offered" -> try { calls.declineShare(id) } catch (c: CancellationException) { throw c } catch (t: Throwable) {
                note(id, failure("decline", t))
            }
        }
    }

    /**
     * [calls] as a capture sees them: the one stop a capture that cannot go on
     * makes ([ShareCapture]) asks through the stop latch like every other path,
     * and runs in [stopScope]: cancelling the capture (Quit, Stop) cancels only
     * its wait, never the call. Its answer is not read by the capture.
     */
    private val captureCalls: ShareCalls = object : ShareCalls by calls {
        override suspend fun stopShare(id: String): Share {
            stopNow(id)
            return Share(id = id, state = "ended")
        }
    }

    /**
     * The stop latch. Makes the stop call of [id] in [stopScope] unless one is on
     * its way or has landed (then null: no second call). A call that failed or
     * was cancelled is made again. Only the person's press asks for another
     * device's share ([stop]); every other caller asks only for a share bound
     * here (J2, see [StopCall]). A call for a share the person pressed Stop on
     * that does not land is asked again on the ladder ([retryLater]). [here]:
     * the call starts in the caller's thread up to its first suspension (a
     * press, a capture, an answer); false hands it to the IO pool at once
     * ([endAll], whose thread must never block on a call).
     */
    private fun ask(id: String, here: Boolean = true): StopCall? {
        while (true) {
            val prev = stopCalls[id]
            if (prev != null && !prev.again) return null
            val next = StopCall(person = id in pressed, failed = if (prev == null) 0 else prev.failed + 1)
            val won = if (prev == null) stopCalls.putIfAbsent(id, next) == null else stopCalls.replace(id, prev, next)
            if (!won) continue
            stopScope.launch(start = if (here) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT) {
                var ok = false
                try {
                    calls.stopShare(id)
                    ok = true
                } catch (e: CancellationException) {
                    log("[huginn] share $id: its stop was cancelled on its way; it is asked again")
                    throw e
                } catch (e: Throwable) {
                    // appd's "no such share" is its answer: nothing is left to stop, and asking again cannot change it.
                    ok = e is HuginnClient.HuginnException && e.code == 404
                    log("[huginn] share $id: its stop failed (${e.message})${if (ok) "" else "; it is asked again"}")
                    note(id, failure("stop", e))
                } finally {
                    next.end(ok)
                    if (!ok && next.person) retryLater(id, next)
                }
            }
            return next
        }
    }

    /**
     * The person's Stop ([StopCall.person]) whose [call] did not land is asked
     * again after the next step of the shared backoff ladder ([Backoff.screen]:
     * 1 s, 2 s, 4 s, 8 s, then every 15 s) until a call lands. Only while [call]
     * is still the share's newest: a call another path made meanwhile (Quit, a
     * press) deals with its own end. The wait runs in [scope]; the call runs in
     * [stopScope] like every stop.
     */
    private fun retryLater(id: String, call: StopCall) {
        scope.launch {
            delay(Backoff.screen(call.failed + 1))
            if (stopCalls[id] === call) ask(id)
        }
    }

    /**
     * Asks the stop of [id], a share bound here, through the latch, and waits for
     * that call (or the one already on its way) to end. A cancelled wait leaves
     * the call running.
     */
    private suspend fun stopNow(id: String) {
        ask(id)
        stopCalls[id]?.done?.await()
    }

    private fun close(id: String) {
        armed.remove(id)?.let { a -> a.gate = ShareGate.CLOSED; a.job?.cancel() }
    }

    private fun publishFlights() {
        _accepting.value = flights.keys.toSet()
    }

    /** Synchronized: a digest, a press and a capture's end publish from different threads. */
    @Synchronized
    private fun publish() {
        val d = digest
        _offers.value = Shares.offers(d).filter { it.id !in hidden }
        val listed = Shares.banners(d)
        val here = armed.values.sortedBy { it.n }
        val mine = here.map { it.share }.filter { s -> listed.none { it.id == s.id } }
        _banners.value = listed + mine
        _capturing.value = here.map { it.share.id }.toSet()
        _captures.value = here.map { Captured(it.share.id, it.share.session, it.pin, it.missing) }
    }

    private fun note(key: String, line: String) = _notes.update { it + (key to line) }

    private fun failure(what: String, e: Throwable): String = when {
        e is HuginnClient.HuginnException && e.code == 409 -> "Could not $what: ${Shares.words(e.message)}."
        e is HuginnClient.HuginnException && e.code == 429 -> "Could not $what yet: ${Shares.words(e.message)}."
        else -> "Could not $what: ${Shares.words(e.message ?: "no answer")}."
    }

    companion object {
        /** Quit and the shutdown hook stop every capture here within this, in all. */
        const val QUIT_MS: Long = 2_000

        /** Why a press cannot share when this computer has no screen to pin. */
        const val NO_SCREEN: String = "No screen to share"
        private const val KIND = "desktop"
        private const val OWN = "own:"
    }
}
