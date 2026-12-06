package com.silencelen.huginn.share

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.silencelen.huginn.data.Backoff
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.data.WatchEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The phone's one [PhoneShares], and what it needs from Android: the consent
 * dialog (through the activity that is open), the capture service, and the
 * watch digest that drives the cards, the banner and every capture's gate.
 *
 * The digest comes from a watch stream of its own while the app is on screen
 * ([hold]) OR a share is captured or on its way ([PhoneShares.busy]), so a share
 * that ends elsewhere stops the capture at once while the person is in another
 * app. That stream carries no client id: it is not this phone listening for
 * alerts (WatchService is), only reading the shares. Every share call (accept,
 * frames, stop) goes through this phone's own client with its `X-Huginn-Client`.
 */
object ShareRuntime {
    private const val TAG = "huginn-share"
    val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var base = ""
    @Volatile private var token = ""
    @Volatile private var id = ""
    @Volatile private var shares: PhoneShares? = null
    @Volatile private var live = false
    private val holds = AtomicInteger()
    @Volatile private var pump: Job? = null
    @Volatile private var offered: Set<String> = emptySet()

    /** The open activity's way to Android's dialog; null while none is open. */
    @Volatile var asker: ((String) -> Unit)? = null

    /** The key whose dialog is up (kept here: the activity may be recreated meanwhile). */
    @Volatile var asking: String? = null

    /** The open activity's way to Android's notification permission (13+); null while none is open. */
    @Volatile var notifier: ((String) -> Unit)? = null

    /** The key whose notification permission is being asked. */
    @Volatile var askingNotifications: String? = null

    private val waiting = ConcurrentHashMap<String, (Projection?) -> Unit>()

    /**
     * The controller's onStop per key, registered when the projection is ASKED
     * for, before the service makes it: an onStop Android sends at any point
     * after (even while ScreenProjection.start runs) reaches the controller.
     */
    private val onStops = ConcurrentHashMap<String, () -> Unit>()

    fun log(line: String) { Log.i(TAG, line) }

    private suspend fun load(context: Context) {
        val s = SettingsStore(context)
        base = s.baseUrl.first()
        token = s.token.first()
        id = s.clientId()
    }

    fun get(context: Context): PhoneShares = shares ?: synchronized(this) {
        shares ?: build(context.applicationContext).also { shares = it }
    }

    private fun build(app: Context): PhoneShares {
        val client = HuginnClient({ base }, { token }, { id }, settingsLoaded = { if (token.isBlank()) load(app) })
        val host = object : ShareHost {
            override fun notifyBlock(): NotifyBlock = NotifyBlock.of(
                permission = Build.VERSION.SDK_INT < 33 ||
                    ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
                // Every API level: the person can switch them off in the app's settings.
                appOn = NotificationManagerCompat.from(app).areNotificationsEnabled(),
                // Channels are API 26+ (minSdk is 29). Not made yet (never shared) is not blocked.
                channelOn = app.getSystemService(NotificationManager::class.java)
                    ?.getNotificationChannel(ShareCaptureService.CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE,
            )

            override fun openNotificationSettings(channel: Boolean) {
                val page = if (channel) {
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, ShareCaptureService.CHANNEL)
                } else {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                }
                val started = runCatching {
                    app.startActivity(page.putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                if (started.isFailure) {
                    // A phone without that page: the app's own page, where Notifications is one tap away.
                    runCatching {
                        app.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            }

            override fun askNotifications(key: String) {
                val n = notifier
                if (n == null) { log("[huginn] share $key: no screen open to ask Android on"); return }
                askingNotifications = key
                main.post { n(key) }
            }

            override fun askConsent(key: String) {
                val a = asker
                if (a == null) { log("[huginn] share $key: no screen open to ask Android on"); return }
                asking = key
                main.post { a(key) }
            }

            override fun project(key: String, session: String, grant: Grant, onStop: () -> Unit, ready: (Projection?) -> Unit) {
                // BEFORE the service makes the projection, so no onStop of it can be lost.
                onStops[key] = onStop
                waiting[key] = ready
                main.post {
                    try {
                        ShareCaptureService.start(app, key, session, grant)
                    } catch (e: Throwable) {
                        log("[huginn] share $key: the capture service did not start (${e.message})")
                        onStops.remove(key)
                        waiting.remove(key)?.invoke(null)
                    }
                }
            }
        }
        val s = PhoneShares(
            scope = scope,
            calls = client,
            host = host,
            clientId = { id },
            clientName = { Build.MODEL },
            watchLive = { live },
            log = ::log,
            stopStore = PrefsStopStore(app, log = ::log),
        )
        scope.launch { s.busy.collect { pumpIfNeeded(app) } }
        return s
    }

    /** The capture service made (or could not make) the projection for [key]. */
    fun projected(key: String, p: Projection?) {
        val ready = waiting.remove(key) ?: run { p?.end(); return }
        if (p == null) onStops.remove(key)
        ready(p)
    }

    /**
     * Every process start (HuginnApplication): the start-up reconcile with one
     * GET /v1/shares, so a share this phone was capturing when its last process
     * died is stopped now, not only once the app is next on screen and a share
     * digest comes. It runs [ShareStartUp] on this object's process-wide scope,
     * with this process's one [PhoneShares]: a test runs [ShareStartUp] with its
     * own, and a test's Application overrides HuginnApplication.startUp.
     */
    fun startUp(context: Context) {
        val app = context.applicationContext
        ShareStartUp.run(scope, shares = { get(app) }, link = { load(app); token.isNotBlank() && base.isNotBlank() }, log = ::log)
    }

    /** Android ended the projection of [key] by itself. */
    fun systemStopped(key: String) {
        onStops.remove(key)?.invoke()
    }

    /** The notification's Stop. */
    fun stopPressed(context: Context, key: String) {
        onStops.remove(key)
        get(context).stop(key)
    }

    /** The capture service was taken down under a capture. */
    fun serviceGone(context: Context) {
        onStops.clear()
        get(context).endHere("the screen capture service was stopped")
    }

    /** The app is on screen: keep the digest coming. */
    fun hold(context: Context) {
        val app = context.applicationContext
        get(app)
        holds.incrementAndGet()
        pumpIfNeeded(app)
    }

    fun release() {
        holds.updateAndGet { (it - 1).coerceAtLeast(0) }
    }

    private fun wanted(): Boolean = holds.get() > 0 || shares?.busy?.value == true

    @Synchronized
    private fun pumpIfNeeded(app: Context) {
        if (!wanted() || pump?.isActive == true) return
        pump = scope.launch { runPump(app) }
    }

    private suspend fun runPump(app: Context) {
        var failures = 0
        while (wanted()) {
            var rotated = false
            try {
                load(app)
                if (token.isBlank()) { delay(30_000); continue }
                val reader = HuginnClient({ base }, { token })
                reader.watchStream(null).collect { ev ->
                    when (ev) {
                        is WatchEvent.State -> {
                            live = true
                            failures = 0
                            shares?.onDigest(ev.watch.shares)
                            // A request answered, taken or expired: its notification comes down.
                            val now = com.silencelen.huginn.data.Shares.offers(ev.watch.shares).map { it.id }.toSet()
                            for (gone in offered - now) ShareRequestNotice.withdraw(app, gone)
                            offered = now
                        }
                        WatchEvent.Rotated -> rotated = true
                        is WatchEvent.Failure -> live = false
                        WatchEvent.Alive -> Unit
                    }
                    if (!wanted()) throw Done()
                }
            } catch (e: Done) {
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                log("[huginn] share digest: ${e.message}")
            } finally {
                live = false
            }
            if (!rotated) delay(Backoff.screen(++failures))
        }
    }

    private class Done : RuntimeException()
}

/**
 * One process start's share reconcile, with nothing static in it: the caller
 * gives the [scope] it runs on, the [shares] it reconciles, and the [link] that
 * loads the daemon's address and token (false: not paired, nothing to ask). The
 * app passes ShareRuntime's process-wide ones; a test passes its own, so no test
 * runs into another or depends on their order.
 */
internal object ShareStartUp {
    fun run(scope: CoroutineScope, shares: () -> PhoneShares, link: suspend () -> Boolean, log: (String) -> Unit): Job =
        scope.launch {
            try {
                val s = shares()
                if (!link()) return@launch
                s.reconcileAtStart()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                log("[huginn] share start-up: ${e.message}")
            }
        }
}
