package com.silencelen.huginn.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.silencelen.huginn.MainActivity
import com.silencelen.huginn.R
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.data.WatchEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Holds a connection to huginn so an alert arrives in seconds.
 *
 * Now a keepalive'd stream rather than a long poll, for one reason: a long poll that
 * has silently died is indistinguishable from one that is patiently waiting. The
 * service went on reporting that it was watching while its socket had in fact been
 * black-holed by a network change hours earlier — and it recovered only when
 * something happened to make it look, which is precisely the moment the alert was
 * needed. The server now sends a keepalive every 25 seconds and the reader times out
 * after 60, so silence has become a fact the app can act on.
 *
 * This is still the FAST path, not the reliable one. Doze powers down the radio and
 * the system may kill the service outright, so [Heartbeat] runs underneath as the
 * floor that survives both, and the host itself alerts over Telegram when no phone
 * has checked in at all. Three mechanisms because each fails differently.
 */
class WatchService : Service() {

    private var scope: CoroutineScope? = null
    private var job: Job? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    /** Bumped whenever the network returns, to cut short a backoff that is now stale. */
    @Volatile private var networkGeneration = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels(this)
        registerNetworkCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Clear the PREFERENCE too, not just this process. Stopping alone was
            // undone within the hour: the heartbeat tick starts the service
            // whenever watchEnabled is true, and so does app start — so the
            // notification's Stop button looked like it worked and the service
            // quietly came back. A control that does not control is worse than no
            // control. Detached scope because this service is about to die.
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { SettingsStore(applicationContext).setWatchEnabled(false) }
            }
            stopSelf()
            return START_NOT_STICKY
        }
        // Android requires the notification promptly after start, so it goes up
        // before anything is known.
        startForegroundCompat(ongoing("Watching huginn", "Connecting…"))
        // ⚠ LIVENESS, NOT NULLNESS. `job` was nulled only in onDestroy, so once
        // the loop coroutine completed for any reason every later start() was a
        // permanent no-op with the service still running and its notification
        // still up. The repo's own convention elsewhere is `job?.isActive == true`.
        if (needsRevival(job)) start()
        // Restart if the system kills us; the watch is the point of the service.
        return START_STICKY
    }

    /** The three settings reads this loop opens each pass with — see [start]. */
    private data class Preamble(val token: String, val base: String, val id: String)

    /**
     * Reconnects the moment the network comes back, instead of waiting out a
     * backoff. Without this, coming home to wifi could leave the phone unwatched for
     * two minutes for no reason other than arithmetic.
     */
    private fun registerNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { networkGeneration++ }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }.onSuccess { netCallback = cb }
    }

    private fun start() {
        val cs = CoroutineScope(SupervisorJob())
        scope = cs
        val started = cs.launch {
            val settings = SettingsStore(applicationContext)
            var backoff = 5_000L
            var knownHash: String? = null

            while (isActive) {
                // ⚠ INSIDE A GUARD. This preamble sits outside the try/catch
                // below, and the launch carries no CoroutineExceptionHandler, so
                // an unguarded settings read on a device that cannot read its
                // store took down the whole process — every other settings read
                // in the always-on layer is swallowed. A failure here is worth
                // one backoff, not a crash.
                val read = runCatching {
                    Preamble(
                        token = settings.token.first(),
                        base = settings.baseUrl.first(),
                        id = settings.clientId(),
                    )
                }.getOrNull()
                if (read == null) {
                    update(ongoing("Watching huginn", "Could not read this phone's settings"))
                    delay(30_000)
                    continue
                }
                val token = read.token
                val base = read.base
                if (token.isBlank()) {
                    update(ongoing("Watching huginn", "No token set"))
                    delay(30_000)
                    continue
                }
                val id = read.id
                val canNotify = SessionWatchWorker.canNotify(applicationContext)
                val client = HuginnClient({ base }, { token }, { id }, { canNotify })

                var sawAnything = false
                var rotated = false
                var failure: String? = null
                var latest: Watch? = null
                // What is not in the next word of the server, and came by a push since the last one, may only have been too late for it.
                var last = System.currentTimeMillis()

                try {
                    client.watchStream(knownHash).collect { ev ->
                        when (ev) {
                            is WatchEvent.State -> {
                                sawAnything = true
                                knownHash = ev.watch.hash
                                latest = ev.watch
                                settings.noteContact(System.currentTimeMillis())
                                WatchNotifier.apply(applicationContext, settings, ev.watch, client, gatherMs = AccountStops.GATHER_MS, askedMs = maxOf(last, System.currentTimeMillis() - UNDER_WAY_MS))
                                update(ongoing("Watching huginn", summary(ev.watch)))
                            }
                            // Nothing changed, but the path is proven open — which is
                            // itself the thing worth recording, since the host uses it
                            // to decide whether Telegram needs to step in.
                            WatchEvent.Alive -> {
                                sawAnything = true
                                settings.noteContact(System.currentTimeMillis())
                                latest?.let { update(ongoing("Watching huginn", summary(it))) }
                            }
                            WatchEvent.Rotated -> rotated = true
                            is WatchEvent.Failure -> failure = ev.message
                        }
                        last = System.currentTimeMillis()
                    }
                } catch (e: Exception) {
                    failure = e.message ?: "stream ended"
                }

                if (!isActive) break

                when {
                    // A clean rotation is not a fault and must not be backed off, or
                    // the phone would go unwatched every half hour by design.
                    rotated -> backoff = 5_000L
                    // Something got through before the drop, so the setup is sound and
                    // the connection merely aged out. Reconnect at once.
                    sawAnything -> backoff = 5_000L
                    else -> {
                        failure?.let { settings.noteWatchError(it, System.currentTimeMillis()) }
                        update(ongoing("Watching huginn", offlineText(failure)))
                        waitOrNetwork(backoff)
                        backoff = (backoff * 2).coerceAtMost(120_000)
                    }
                }
            }
        }
        // Clears the handle the moment the loop ends, however it ends, so the
        // next onStartCommand (START_STICKY, a heartbeat tick, app start) sees a
        // service with no loop and starts one.
        started.invokeOnCompletion { if (job === started) job = null }
        job = started
    }

    /** Sleeps, but wakes early if the network returns in the meantime. */
    private suspend fun waitOrNetwork(ms: Long) {
        val generation = networkGeneration
        var waited = 0L
        while (waited < ms && networkGeneration == generation) {
            delay(1_000)
            waited += 1_000
        }
    }

    private fun offlineText(failure: String?): String =
        if (failure.isNullOrBlank()) "Not connected, retrying"
        else "Not connected: ${failure.take(60)}"

    /** The ongoing notification says what is happening, not merely that we exist. */
    private fun summary(watch: Watch): String {
        val states = Fleet.states(watch).values
        return ongoingSummary(
            needing = states.count { it == "attention" },
            working = states.count { it == "running" },
            chatsRunning = watch.chats.count { it.value.running },
            total = states.size,
        )
    }

    private fun ongoing(title: String, text: String) =
        NotificationCompat.Builder(this, CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_stat_huginn)
            .setColor(SessionWatchWorker.ACCENT)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0,
                    Intent(this, MainActivity::class.java)
                        .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .addAction(
                0, "Stop watching",
                PendingIntent.getService(
                    this, 1,
                    Intent(this, WatchService::class.java).setAction(ACTION_STOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .build()

    private fun startForegroundCompat(n: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ONGOING_ID, n, foregroundTypeCompat())
        } else {
            @Suppress("DEPRECATION")
            startForeground(ONGOING_ID, n)
        }
    }

    private fun foregroundTypeCompat(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            // ⚠ NONE, NEVER A TYPE THE MANIFEST DOES NOT DECLARE. Android 10-13
            // throw from startForeground when the type passed is not a subset of
            // the service's android:foregroundServiceType, and the manifest
            // declares specialUse alone. This branch passed dataSync, so turning
            // on "Watch continuously" killed the app on those versions, and since
            // the setting is saved before the service starts, every launch, boot
            // and update started it into the same crash until the app's data was
            // cleared. specialUse does not exist below 34 and nothing there needs
            // a type, so the service runs untyped: what ServiceCompat passes for
            // specialUse on those versions too. WatchServiceTypeTest holds it.
            @Suppress("DEPRECATION")
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE
        }

    private fun update(n: android.app.Notification) {
        runCatching { NotificationManagerCompat.from(this).notify(ONGOING_ID, n) }
    }

    override fun onDestroy() {
        netCallback?.let { cb ->
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
        netCallback = null
        job?.cancel()
        scope?.cancel()
        job = null
        scope = null
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ONGOING = "watch_ongoing"
        const val ACTION_STOP = "com.silencelen.huginn.STOP_WATCH"
        private const val ONGOING_ID = 4712

        /** No word of the server is under way for longer than this. */
        private const val UNDER_WAY_MS = 5_000L

        /**
         * The ongoing channel is deliberately the lowest importance the system
         * allows: it must be present, it should not be noticed.
         */
        fun createChannels(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ONGOING, "Watching", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "The quiet notification Android requires while huginn is watched continuously"
                    setShowBadge(false)
                }
            )
        }

        fun start(context: Context) {
            val i = Intent(context, WatchService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
                else context.startService(i)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, WatchService::class.java)) }
        }
    }
}

/**
 * Whether the watch service should start its loop.
 *
 * Top-level and pure so the gate can be asserted: `job` is nulled in onDestroy
 * and nowhere else, so gating on NULLNESS meant a loop that had completed — by
 * cancellation or by returning — could never be revived while the service went
 * on living, notification and all. A completed job is not a running one, and
 * `job?.isActive == true` is this codebase's convention everywhere else.
 */
/**
 * The ongoing notice's line, in the brand's state words (BRAND.md section 8):
 * "1 needs you · 2 working · 3 chats", and "all waiting", never "all idle" —
 * a session with nothing to do is waiting for you, not asleep.
 */
internal fun ongoingSummary(needing: Int, working: Int, chatsRunning: Int, total: Int): String =
    buildList {
        if (needing > 0) add("$needing needs you")
        if (working > 0) add("$working working")
        if (chatsRunning > 0) add("$chatsRunning chat${if (chatsRunning == 1) "" else "s"}")
        if (isEmpty()) add("$total session${if (total == 1) "" else "s"}, all waiting")
    }.joinToString(" · ")

internal fun needsRevival(job: Job?): Boolean = job?.isActive != true
