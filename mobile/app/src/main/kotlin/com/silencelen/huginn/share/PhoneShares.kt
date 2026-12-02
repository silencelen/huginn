package com.silencelen.huginn.share

import com.silencelen.huginn.data.Backoff
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareCalls
import com.silencelen.huginn.data.ShareCapture
import com.silencelen.huginn.data.ShareGate
import com.silencelen.huginn.data.ShareStops
import com.silencelen.huginn.data.Shares
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Android's yes in its own consent dialog: the result code and its Intent, opaque here. */
class Grant(val resultCode: Int, val data: Any?)

/** One MediaProjection, held for one share by the capture service. */
interface Projection {
    /**
     * Reads the projected screen. Only [ShareCapture] calls it, only while its
     * share is open. Once the projection has ended it answers
     * [ScreenGrabber.ENDED], never "no change".
     */
    fun grabber(): ScreenGrabber

    /** True once it has ended, by the app or by Android: nothing is read from it again. Reading this reads no screen. */
    val ended: Boolean

    /** Ends it from the app's side (idempotent). Android's onStop after this is NOT the person's. */
    fun end()
}

/** What [PhoneShares] asks of Android. */
interface ShareHost {
    /**
     * What keeps the capture's notification from showing, if anything. Sharing
     * needs it shown: the Stop lives in it for the whole share.
     */
    fun notifyBlock(): NotifyBlock

    /** Asks Android for the notification permission; its answer comes to [PhoneShares.notificationsAnswered]. */
    fun askNotifications(key: String)

    /** Opens the app's notification settings, or the share channel's when [channel]. */
    fun openNotificationSettings(channel: Boolean)

    /** Opens Android's own consent dialog (createScreenCaptureIntent); its answer comes to [PhoneShares.consented] or [PhoneShares.refused]. */
    fun askConsent(key: String)

    /**
     * Starts the capture service in the foreground (type mediaProjection) FIRST,
     * then turns [grant] into a projection there; [ready] gets it, or null when
     * Android gave none. [onStop]: Android ended it, not the app (its "Stop
     * sharing", the lock screen).
     */
    fun project(key: String, session: String, grant: Grant, onStop: () -> Unit, ready: (Projection?) -> Unit)
}

/** What keeps the capture's notification, and so its Stop, from showing. */
enum class NotifyBlock {
    /** Nothing: it shows. */
    NONE,

    /** Android 13+'s notification permission is not granted: Android can be asked. */
    PERMISSION,

    /** Notifications are off for the app (any API level): only its notification settings turn them on. */
    APP,

    /** Only the share channel is blocked (importance NONE): only the channel's settings unblock it. */
    CHANNEL;

    companion object {
        /** The host's check, in this order: the permission, the app's switch, the share channel. */
        fun of(permission: Boolean, appOn: Boolean, channelOn: Boolean): NotifyBlock = when {
            !permission -> PERMISSION
            !appOn -> APP
            !channelOn -> CHANNEL
            else -> NONE
        }
    }
}

/**
 * Screen sharing on the phone (docs/design/screen-share.md): the cards, the
 * banners, and the capture of the share the person accepted HERE.
 *
 * ⚠⚠ NOTIFICATIONS FIRST. The Stop lives in the capture's notification for the
 * whole share, so while anything hides that notification ([NotifyBlock]) nothing
 * starts: Accept (or "Share screen") asks for Android 13+'s permission before
 * Android's capture dialog, and a no leaves the card with the line
 * [NOTIFICATIONS]; notifications off for the app, or the share channel blocked,
 * give that line at once (no prompt can turn them on). The line's "Open
 * settings" ([openNotificationSettings]) opens the page that can.
 *
 * ⚠⚠ TWO CONSENTS, NOTHING BINDS BEFORE BOTH. The card's Accept only opens
 * Android's own dialog ([accept]); only Android's yes ([consented]) starts the
 * service and its projection, and only then is appd asked to bind the share.
 * Android's no ([refused]) leaves the card exactly as it was. A 409 (another
 * device won) ends the projection at once. [onDigest] can only stop a capture,
 * never start one: the digest saying a share is accepted for this phone's id is
 * not consent (any token holder can send any `X-Huginn-Client`).
 *
 * ⚠⚠ WHO STOPS WHAT is [ShareStops]'s rule, shared with the desktop: the
 * person's explicit Stop (the notification's Stop, the banner, Android's own
 * "Stop sharing") is asked again until it lands, for any share; the stops this
 * class ORIGINATES (a capture that cannot go on, the start-up reconcile, the
 * service going away) go only to shares bound here. A screenshot's capture ends
 * after its one frame with NO stop call (a stop would withhold that frame), and
 * the phone's own end of a projection is never taken for the person's Stop.
 * An end of a projection the phone did not make (Android's onStop, or its
 * grabber answering ENDED) is the system's Stop, which is the person's. Every
 * stop is asked through the latch BEFORE the projection is released here.
 *
 * Android holds one projection at a time, so this phone captures one share at a
 * time: a second Accept meanwhile says so and opens nothing.
 *
 * A capture's gate is asked before every look, as on the desktop: the FIRST look
 * waits for the server to confirm the share; after that it is OPEN while the
 * newest digest lists the share accepted/live for this phone, and asks the
 * server again when a digest leaves it out or the watch stream is down. Every
 * end of a capture ends its projection: nothing is captured on it again.
 */
class PhoneShares(
    private val scope: CoroutineScope,
    private val calls: ShareCalls,
    private val host: ShareHost,
    private val clientId: () -> String,
    private val clientName: () -> String? = { null },
    private val watchLive: () -> Boolean = { true },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val log: (String) -> Unit = { println(it) },
    private val lookMs: Long = Shares.LOOK_MS,
    private val gapMs: Long = Shares.GAP_MS,
    ladder: (Int) -> Long = Backoff::screen,
) {
    private class Armed(val share: Share, val n: Long, val projection: Projection) {
        @Volatile var gate: ShareGate = ShareGate.OPEN

        /** Its projection ended under it (seen by the gate, even during a pause): the system's Stop. */
        @Volatile var sourceEnded: Boolean = false

        /** The server has said, since the arm, that this share is open and ours. */
        @Volatile var confirmed: Boolean = false
        @Volatile var job: Job? = null
    }

    /** Android said yes and the phone's answer to appd is on its way (an Accept, or a "Share screen"). */
    private class Flight {
        /** The newest digest said the share is not open (or not ours to take). */
        @Volatile var ended: Boolean = false
    }

    private val armed = ConcurrentHashMap<String, Armed>()
    private val arms = AtomicLong()

    /** By share id, or [OWN] + session for a "Share screen" whose share id is not known yet. */
    private val flights = ConcurrentHashMap<String, Flight>()

    /** Every projection this phone holds, by the same keys (then by share id once it is known). */
    private val held = ConcurrentHashMap<String, Projection>()

    /** [OWN] + session -> the share id its start answered with. */
    private val ownIds = ConcurrentHashMap<String, String>()
    @Volatile private var digest: List<Share>? = null

    /** The start-up reconcile ran in this process (on the start-up GET or the first digest, whichever came first). */
    private val reconciled = AtomicBoolean(false)
    private val hidden = ConcurrentHashMap.newKeySet<String>()

    /** Shares the person declined or stopped here, or that this phone ended: never armed, never read. */
    private val withdrawn = ConcurrentHashMap.newKeySet<String>()

    private val stops = ShareStops(calls, scope, log, failed = { id, e -> note(id, failure("stop", e)) }, ladder = ladder)

    private val _supported = MutableStateFlow(false)
    /** The daemon has screen shares (its digest carries `shares`): offer "Share screen". */
    val supported: StateFlow<Boolean> = _supported.asStateFlow()

    private val _offers = MutableStateFlow<List<Share>>(emptyList())
    /** The consent cards: offered shares this phone has not answered. */
    val offers: StateFlow<List<Share>> = _offers.asStateFlow()

    private val _banners = MutableStateFlow<List<Share>>(emptyList())
    /** Every accepted or live share, from any client, each with Stop. */
    val banners: StateFlow<List<Share>> = _banners.asStateFlow()

    private val _notes = MutableStateFlow<Map<String, String>>(emptyMap())
    /** A line per share id (or `own:<session>`) about a press that did not go through. */
    val notes: StateFlow<Map<String, String>> = _notes.asStateFlow()

    private val _capturing = MutableStateFlow<Set<String>>(emptySet())
    /** The shares this phone captures now. */
    val capturing: StateFlow<Set<String>> = _capturing.asStateFlow()

    private val _accepting = MutableStateFlow<Set<String>>(emptySet())
    /** The cards whose Accept is on its way (after Android's yes): their buttons are held. */
    val accepting: StateFlow<Set<String>> = _accepting.asStateFlow()

    private val _busy = MutableStateFlow(false)
    /** A capture or a press on its way: the digest must keep coming. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun me(): String = clientId().trim()

    /** Every watch digest's `shares` (null: a daemon without screen shares). */
    fun onDigest(shares: List<Share>?) {
        digest = shares
        val me = me()
        if (shares != null && reconciled.compareAndSet(false, true)) reconcile(shares, me)
        _supported.value = shares != null
        for ((key, f) in flights) {
            if (key.startsWith(OWN)) continue
            val s = shares?.firstOrNull { it.id == key }
            // Absent: no longer open (the digest carries open shares only).
            if (s == null || !(s.state == "offered" || s.capturing && s.boundTo(me))) f.ended = true
        }
        for ((id, a) in armed) {
            val s = shares?.firstOrNull { it.id == id }
            when {
                // Left out: the next look asks the server first; nothing is read meanwhile.
                s == null -> if (a.gate != ShareGate.CLOSED) a.gate = ShareGate.UNKNOWN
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
     * Every process start (ShareRuntime.startUp: the app's own start, a push, the
     * alert service, a restart in the background): the start-up reconcile with
     * ONE GET /v1/shares, without waiting for a share digest, which comes only
     * while the app is on screen. The first digest does it instead when it comes
     * first, or when this GET got no answer. Never twice in a process.
     */
    suspend fun reconcileAtStart() {
        if (reconciled.get()) return
        val shares = try {
            calls.shares()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log("[huginn] share start-up: no answer to the list of shares (${e.message}); the first digest reconciles")
            return
        }
        if (reconciled.compareAndSet(false, true)) reconcile(shares, me())
    }

    /** After a crash: the first word from appd stops every live share bound to this phone that it does not capture. Never resumes one. */
    private fun reconcile(shares: List<Share>, me: String) {
        for (s in shares) {
            if (!s.capturing || !s.boundTo(me)) continue
            if (armed.containsKey(s.id) || flights.containsKey(s.id) || !withdrawn.add(s.id)) continue
            log("[huginn] share ${s.id}: bound to this phone but not captured by this run; stopping it")
            stops.ask(s.id)
        }
    }

    /** The card's Accept: asks Android for notifications when they are not allowed, then opens its own dialog, and nothing else. */
    fun accept(id: String) {
        if (id in withdrawn || armed.containsKey(id) || flights.containsKey(id)) return
        if (sharing()) { note(id, ONE_AT_A_TIME); return }
        askAndroid(id)
    }

    /**
     * Android's questions in turn: its notification permission when it is
     * missing, then its capture dialog. Notifications off for the app, or the
     * share channel blocked, stop here with the line [NOTIFICATIONS].
     */
    private fun askAndroid(key: String) {
        when (host.notifyBlock()) {
            NotifyBlock.PERMISSION -> { host.askNotifications(key); return }
            NotifyBlock.APP, NotifyBlock.CHANNEL -> {
                log("[huginn] share $key: notifications are off for the app or for screen sharing; nothing was shared")
                note(key, NOTIFICATIONS)
                return
            }
            NotifyBlock.NONE -> Unit
        }
        _notes.update { if (it[key] == NOTIFICATIONS) it - key else it }
        host.askConsent(key)
    }

    /**
     * The line [NOTIFICATIONS]'s "Open settings": the app's notification
     * settings, or the share channel's when only the channel is blocked. Asked at
     * the press, so it opens what blocks the notification now.
     */
    fun openNotificationSettings() = host.openNotificationSettings(channel = host.notifyBlock() == NotifyBlock.CHANNEL)

    /**
     * Android's answer about notifications, asked by an Accept or a "Share
     * screen" for [key]. A no (or a yes Android did not keep, or notifications
     * still off for the app or the share channel) starts nothing and leaves the
     * line [NOTIFICATIONS]; a yes opens Android's capture dialog, unless the card
     * was answered meanwhile.
     */
    fun notificationsAnswered(key: String, granted: Boolean) {
        if (!granted || host.notifyBlock() != NotifyBlock.NONE) {
            log("[huginn] share $key: notifications are not allowed; nothing was shared")
            note(key, NOTIFICATIONS)
            return
        }
        if (key in withdrawn || armed.containsKey(key) || flights.containsKey(key)) return
        if (sharing()) { note(key, ONE_AT_A_TIME); return }
        askAndroid(key)
    }

    /** Android's dialog was cancelled: nothing happens, the card stays as it was. */
    fun refused(key: String) {
        log("[huginn] share $key: Android's screen capture dialog was cancelled; nothing was shared")
    }

    /** Android's yes for [key] (a card's share id, or a "Share screen"): the service, the projection, then appd. */
    fun consented(key: String, grant: Grant) {
        if (key in withdrawn || armed.containsKey(key) || flights.containsKey(key)) return
        // No notification, no Stop in view for the whole share: nothing starts.
        if (host.notifyBlock() != NotifyBlock.NONE) { note(key, NOTIFICATIONS); return }
        if (sharing()) { note(key, ONE_AT_A_TIME); return }
        val own = key.startsWith(OWN)
        val d = digest
        val s = if (own) null else d?.firstOrNull { it.id == key }
        // The newest digest no longer offers it: nothing binds, nothing is projected.
        if (!own && s?.state != "offered") { note(key, GONE); return }
        if (own && d == null) return
        val f = Flight()
        if (flights.putIfAbsent(key, f) != null) return
        publish()
        val session = if (own) key.removePrefix(OWN) else s?.session.orEmpty()
        host.project(key, session, grant, onStop = { projectionStopped(key) }) { p ->
            if (p != null) held[key] = p
            scope.launch {
                try {
                    if (p == null) note(key, NO_PROJECTION) else if (own) startOwn(key, session, f) else answer(key, f)
                } finally {
                    flights.remove(key, f)
                    publish()
                }
            }
        }
    }

    /** The card's share, projected: appd is asked to bind it here; a 409 or another device's answer ends the projection. */
    private suspend fun answer(id: String, f: Flight) {
        // Stopped, declined or ended while Android was asked: appd is asked nothing.
        if (id in withdrawn || f.ended) { release(id); return }
        val s = try {
            calls.acceptShare(id, target = "screen", name = clientName(), kind = KIND)
        } catch (e: CancellationException) {
            release(id)
            throw e
        } catch (e: Throwable) {
            release(id)
            if (id in withdrawn) settleWithdrawn(id, e) else note(id, failure("accept", e))
            return
        }
        hidden += id
        if (!(s.capturing && s.boundTo(me()))) {
            release(id)
            if (id !in withdrawn) note(id, TAKEN)
            return
        }
        val p = held[id]
        if (p != null && id !in withdrawn && !f.ended) arm(s, p) else release(id)
        // A Decline or a Stop pressed (or Android ending the projection) while
        // this was on its way: the share is bound here now, so it is stopped.
        if (id in withdrawn) stops.stopNow(id)
    }

    /** "Share screen", projected: this phone's own watch, accepted at once. */
    private suspend fun startOwn(key: String, session: String, f: Flight) {
        if (key in withdrawn || f.ended) { release(key); return }
        val s = try {
            calls.startShare(session, target = "screen", name = clientName(), kind = KIND)
        } catch (e: CancellationException) {
            release(key)
            throw e
        } catch (e: Throwable) {
            release(key)
            note(key, failure("share the screen", e))
            return
        }
        held.remove(key)?.let { held[s.id] = it }
        ownIds[key] = s.id
        if (!(s.capturing && s.boundTo(me()))) { release(s.id); note(key, "huginn did not bind the share to this phone."); return }
        if (key in withdrawn) {
            withdrawn += s.id
            stops.press(s.id)
            release(s.id)
            stops.stopNow(s.id)
            return
        }
        held[s.id]?.let { arm(s, it) }
    }

    /** "Share screen" on a session (its menu): notifications, then Android's dialog, then the start, like a card's Accept. */
    fun startOwn(session: String) {
        if (!_supported.value) return
        val key = OWN + session
        if (sharing()) { note(key, ONE_AT_A_TIME); return }
        // A new tap is a new request: an earlier Stop of this session's own share does not hold it back.
        withdrawn.remove(key)
        ownIds.remove(key)
        askAndroid(key)
    }

    /** The person's no to a card. While its Accept is on its way, the share is stopped once that binds it here. */
    fun decline(id: String) {
        hidden += id
        withdrawn += id
        stops.press(id)
        publish()
        if (flights.containsKey(id)) { release(id); return }
        if (armed.containsKey(id)) { stop(id); return }
        scope.launch {
            try { calls.declineShare(id) } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                note(id, failure("decline", e))
            }
        }
    }

    /**
     * The person's Stop (the notification's, the banner's), for any share. The
     * capture ends FIRST, so no look follows the press; a share whose Accept is
     * on its way is never armed. The stop is asked through the latch BEFORE the
     * projection is released: the release takes the capture service out of the
     * foreground, after which Android may end a background process. Asked again
     * until it lands.
     */
    fun stop(key: String) {
        val id = ownIds[key] ?: key
        withdrawn += id
        withdrawn += key
        armed.remove(id)?.let { it.gate = ShareGate.CLOSED; it.job?.cancel() }
        publish()
        // A "Share screen" still on its way has no share id yet: its answer stops it.
        if (!id.startsWith(OWN)) {
            stops.press(id)
            stops.ask(id)
        }
        release(id)
        release(key)
    }

    /**
     * Android ended a projection the app did not end: its "Stop sharing", the
     * lock screen. For a share captured here that is the person's Stop; for one
     * whose Accept is on its way, it is stopped once the Accept binds it here.
     */
    private fun projectionStopped(key: String) {
        val id = ownIds[key] ?: key
        when {
            armed.containsKey(id) -> {
                log("[huginn] share $id: Android ended the screen capture; it is the person's Stop")
                stop(id)
            }
            flights.containsKey(key) -> {
                withdrawn += key
                if (!id.startsWith(OWN)) stops.press(id)
            }
            // The phone's own end (a screenshot's frame, a share closed elsewhere): nothing to stop.
            else -> Unit
        }
        // Already over on Android's side; ending it here too releases the display and the reader for sure.
        release(id)
        release(key)
    }

    /**
     * The capture service is going away (Android stopped it, the app is being torn
     * down): every capture here ends at once, and the shares captured here are
     * stopped (a capture that cannot go on). Presses on their way stop what they
     * bind here. Not a quit: a later Accept works.
     */
    fun endHere(why: String) {
        for (id in armed.keys.toList()) {
            armed.remove(id)?.let { a ->
                a.gate = ShareGate.CLOSED
                a.job?.cancel()
                withdrawn += id
                log("[huginn] share $id: $why; it is stopped")
                stops.ask(id, here = false)
            }
        }
        for (key in flights.keys) withdrawn += key
        for (key in held.keys.toList()) release(key)
        publish()
    }

    fun dismissNote(key: String) = _notes.update { it - key }

    private fun sharing(): Boolean = armed.isNotEmpty() || flights.isNotEmpty()

    private fun arm(share: Share, p: Projection) {
        if (share.id in withdrawn) { release(share.id); return }
        val a = Armed(share, arms.incrementAndGet(), p)
        if (armed.putIfAbsent(share.id, a) != null) return
        publish()
        a.job = scope.launch {
            var end: ShareCapture.End? = null
            try {
                end = ShareCapture(
                    kind = share.kind,
                    grabber = p.grabber(),
                    gate = { gate(share.id, a) },
                    send = { f, seq, at -> calls.sendShareFrame(share.id, f, seq, at) },
                    clock = clock,
                    lookMs = lookMs,
                    gapMs = gapMs,
                    calls = captureCalls,
                    shareId = share.id,
                    log = log,
                ).run()
            } finally {
                val still = armed.remove(share.id, a)
                if (still && (end == ShareCapture.End.ENDED || a.sourceEnded)) {
                    // The projection ended under a capture nobody here ended (Android's end, its
                    // onStop not seen): the system's Stop, which is the person's. Asked before the release.
                    log("[huginn] share ${share.id}: the screen capture ended under it; it is the person's Stop")
                    stop(share.id)
                } else {
                    // Every end of a capture (a screenshot's frame, Stop, the share closing,
                    // a failure) ends its projection: nothing is captured on it again.
                    release(share.id)
                    publish()
                }
            }
        }
    }

    private suspend fun gate(id: String, a: Armed): ShareGate {
        if (armed[id] !== a || a.gate == ShareGate.CLOSED || id in withdrawn) return ShareGate.CLOSED
        // The projection ended under the capture, even while it is paused and takes no look: over at once.
        if (a.projection.ended) { a.sourceEnded = true; return ShareGate.CLOSED }
        if (!a.confirmed || a.gate == ShareGate.UNKNOWN || !watchLive()) {
            val now = confirm(id)
            if (a.gate != ShareGate.CLOSED) a.gate = now
            if (now == ShareGate.OPEN) a.confirmed = true
        }
        // A press while the server was asked wins.
        if (armed[id] !== a || id in withdrawn) return ShareGate.CLOSED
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
        if (e.code == 404) ShareGate.CLOSED else ShareGate.UNKNOWN
    } catch (e: Throwable) {
        ShareGate.UNKNOWN
    }

    /** A Decline pressed during an Accept whose answer did not come: the server says whether it bound here. */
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
            s.capturing && s.boundTo(me()) -> stops.stopNow(id)
            s.state == "offered" -> try { calls.declineShare(id) } catch (c: CancellationException) { throw c } catch (t: Throwable) {
                note(id, failure("decline", t))
            }
        }
    }

    /** The one stop a capture that cannot go on makes goes through the latch too, outside the capture's job. */
    private val captureCalls: ShareCalls = object : ShareCalls by calls {
        override suspend fun stopShare(id: String): Share {
            stops.stopNow(id)
            return Share(id = id, state = "ended")
        }
    }

    private fun release(key: String) {
        held.remove(key)?.let { p -> runCatching { p.end() }.onFailure { log("[huginn] share $key: ending its projection failed: ${it.message}") } }
    }

    private fun close(id: String) {
        armed.remove(id)?.let { a -> a.gate = ShareGate.CLOSED; a.job?.cancel() }
        release(id)
    }

    @Synchronized
    private fun publish() {
        val d = digest
        _offers.value = Shares.offers(d).filter { it.id !in hidden }
        val listed = Shares.banners(d)
        val here = armed.values.sortedBy { it.n }
        _banners.value = listed + here.map { it.share }.filter { s -> listed.none { it.id == s.id } }
        _capturing.value = here.map { it.share.id }.toSet()
        _accepting.value = flights.keys.filterNot { it.startsWith(OWN) }.toSet()
        _busy.value = here.isNotEmpty() || flights.isNotEmpty()
    }

    private fun note(key: String, line: String) = _notes.update { it + (key to line) }

    private fun failure(what: String, e: Throwable): String = when {
        e is HuginnClient.HuginnException && e.code == 409 -> "Could not $what: ${Shares.words(e.message)}."
        e is HuginnClient.HuginnException && e.code == 429 -> "Could not $what yet: ${Shares.words(e.message)}."
        else -> "Could not $what: ${Shares.words(e.message ?: "no answer")}."
    }

    companion object {
        const val OWN: String = "own:"
        const val ONE_AT_A_TIME: String = "This phone is already sharing its screen. Stop that share first."
        const val GONE: String = "This request is no longer open."
        const val NO_PROJECTION: String = "Android did not start the screen capture."
        const val TAKEN: String = "Another device has this request."

        /**
         * The card (or "Share screen") while the capture's notification cannot
         * show (no permission, notifications off for the app, the share channel
         * blocked): nothing started. The strip puts "Open settings" beside it.
         */
        const val NOTIFICATIONS: String = "Allow notifications to share: the Stop lives there while you share"
        private const val KIND = "android"
    }
}
