package com.silencelen.huginn

import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import com.silencelen.huginn.ui.ListStanding
import com.silencelen.huginn.ui.ListStandings
import com.silencelen.huginn.ui.growingBar
import com.silencelen.huginn.ui.high
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.system.HouseMenu
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Nature
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Nature
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.silencelen.huginn.ui.ArchiveRules
import com.silencelen.huginn.ui.LockedScreen
import com.silencelen.huginn.ui.bottomNavInsets
import com.silencelen.huginn.ui.sideNavInsets
import com.silencelen.huginn.ui.systemNavPadding
import com.silencelen.huginn.ui.imeAndSystemNavPadding
import com.silencelen.huginn.ui.keyboardPadding
import com.silencelen.huginn.ui.noticePadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.silencelen.huginn.buddy.BuddyBirths
import com.silencelen.huginn.buddy.BuddyInGarden
import com.silencelen.huginn.buddy.BuddyInHalf
import com.silencelen.huginn.buddy.BuddyInMeadow
import com.silencelen.huginn.buddy.BuddyOverMessage
import com.silencelen.huginn.buddy.BuddyOverTabs
import com.silencelen.huginn.buddy.BuddyMay
import com.silencelen.huginn.buddy.BuddyRulesOnTop
import com.silencelen.huginn.buddy.EXTRA_BUDDY
import com.silencelen.huginn.buddy.EXTRA_BUDDY_GARDEN
import com.silencelen.huginn.buddy.EXTRA_BUDDY_WORK
import com.silencelen.huginn.buddy.PhonePurr
import com.silencelen.huginn.buddy.animationsOff
import com.silencelen.huginn.buddy.isHalfFree
import com.silencelen.huginn.buddy.isInHalf
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.data.lockEnabledOrLocked
import com.silencelen.huginn.notify.AppLock
import com.silencelen.huginn.notify.Foreground
import com.silencelen.huginn.notify.PhoneNotices
import com.silencelen.huginn.notify.SessionWatchWorker
import com.silencelen.huginn.ui.ChatListScroll
import com.silencelen.huginn.ui.ChatScreen
import com.silencelen.huginn.ui.EmptyState
import com.silencelen.huginn.ui.EndVerbs
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.buddy.GardenTitle
import com.silencelen.huginn.ui.buddy.LocalBirthPapers
import com.silencelen.huginn.ui.buddy.LocalBuddyPurr
import com.silencelen.huginn.ui.buddy.LocalBuddyVoice
import com.silencelen.huginn.ui.buddy.LocalGardenSounds
import com.silencelen.huginn.ui.VerbTone
import com.silencelen.huginn.ui.LiveInput
import com.silencelen.huginn.ui.ChatsScreen
import com.silencelen.huginn.ui.UpdateNoticePhone
import com.silencelen.huginn.ui.DevicesScreen
import com.silencelen.huginn.ui.groupByMachine
import com.silencelen.huginn.ui.RoundEditScreen
import com.silencelen.huginn.ui.linksOn
import com.silencelen.huginn.ui.worthContinuing
import com.silencelen.huginn.ui.screenText
import com.silencelen.huginn.ui.RoundsScreen
import com.silencelen.huginn.ui.screenClock
import com.silencelen.huginn.ui.ScratchpadEditorView
import com.silencelen.huginn.ui.ScratchpadListView
import com.silencelen.huginn.ui.HuginnViewModel
import com.silencelen.huginn.ui.LocalAttachmentImages
import com.silencelen.huginn.ui.LocalWrapUpPhrase
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.LocalUriHandler
import com.silencelen.huginn.ui.OverviewDensity
import com.silencelen.huginn.ui.SessionOverviewView
import com.silencelen.huginn.ui.SessionScreen
import com.silencelen.huginn.ui.rememberPolledQueue
import com.silencelen.huginn.ui.SessionSubtitle
import com.silencelen.huginn.ui.SessionsScreen
import com.silencelen.huginn.ui.settings.SettingsPhoneScreen
import com.silencelen.huginn.ui.SendTargetSheet
import com.silencelen.huginn.ui.SignInDialog
import com.silencelen.huginn.ui.WebLinks
import com.silencelen.huginn.ui.StatusScreen
import com.silencelen.huginn.ui.PhoneLook
import com.silencelen.huginn.ui.PhoneTheme
import com.silencelen.huginn.ui.theme.verbInk
import com.silencelen.huginn.widget.FleetWidget
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.runtime.key
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Settings
import kotlin.math.roundToInt

class MainActivity : FragmentActivity() {

    /** Compose reads these; the lifecycle below writes them. */
    private val locked = mutableStateOf(AppLock.lockedNow)
    private val lockError = mutableStateOf<String?>(null)

    /** Whether this activity's lock is up: what a teardown asks; see rememberStillHere. */
    internal val lockShowing: Boolean get() = locked.value

    /**
     * Where a notification tap wants the app to land.
     *
     * State rather than a value read once in [onCreate], because the notifications
     * are launched SINGLE_TOP: while the app is already open, a tap does not
     * recreate the activity, it arrives at [onNewIntent] — and a target captured at
     * creation time can never see it. That made tapping an alert do nothing at all
     * whenever the app happened to be foregrounded, which is exactly when a person
     * watching a session is most likely to tap one.
     */
    private val openTarget = mutableStateOf<OpenTarget?>(null)
    private var targetSeq = 0

    /** Where this start begins, when Android has ended the app since; see [readStart]. */
    private var start: KeptPlace? = null
    private var startOver = false

    /**
     * A `huginn://pair` link from the system camera or another app, waiting for the app
     * (behind the lock, if it is on) to hand it to the confirm card. Never redeemed here.
     */
    private val pendingPair = mutableStateOf<String?>(null)

    /**
     * Android's own screen-capture dialog, opened only by a card's Accept (or
     * "Share screen"). Its yes is the second consent: only then does the share
     * bind and the capture start ([com.silencelen.huginn.share.PhoneShares]). Its
     * no leaves the card as it was.
     */
    private val shareConsent = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        val share = com.silencelen.huginn.share.ShareRuntime
        val key = share.asking ?: return@registerForActivityResult
        share.asking = null
        val data = res.data
        if (res.resultCode == RESULT_OK && data != null) {
            share.get(this).consented(key, com.silencelen.huginn.share.Grant(res.resultCode, data))
        } else {
            share.get(this).refused(key)
        }
    }

    private val shareAsker: (String) -> Unit = { key ->
        try {
            val mpm = getSystemService(android.media.projection.MediaProjectionManager::class.java)
            shareConsent.launch(mpm.createScreenCaptureIntent())
        } catch (e: Exception) {
            com.silencelen.huginn.share.ShareRuntime.asking = null
            com.silencelen.huginn.share.ShareRuntime.get(this).refused(key)
        }
    }

    /**
     * Android 13+'s notification permission, asked by a card's Accept (or "Share
     * screen") BEFORE Android's capture dialog when it is missing: the Stop lives
     * in the capture's notification for the whole share. A no starts nothing.
     */
    private val shareNotifications = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val share = com.silencelen.huginn.share.ShareRuntime
        val key = share.askingNotifications ?: return@registerForActivityResult
        share.askingNotifications = null
        share.get(this).notificationsAnswered(key, granted)
    }

    private val shareNotifier: (String) -> Unit = { key ->
        try {
            shareNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } catch (e: Exception) {
            com.silencelen.huginn.share.ShareRuntime.askingNotifications = null
            com.silencelen.huginn.share.ShareRuntime.get(this).notificationsAnswered(key, false)
        }
    }

    override fun onDestroy() {
        if (com.silencelen.huginn.share.ShareRuntime.asker === shareAsker) com.silencelen.huginn.share.ShareRuntime.asker = null
        if (com.silencelen.huginn.share.ShareRuntime.notifier === shareNotifier) com.silencelen.huginn.share.ShareRuntime.notifier = null
        super.onDestroy()
        // ⚠ FINISHED, NOT ENDED: Back at a root, or swiped away with the app still running behind it. Left on purpose, both.
        // After the rest is taken down, as the screen says once more where it is while that is done.
        if (isFinishing) {
            LastPlace.text = ""
            val store = SettingsStore(applicationContext)
            @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
            kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { store.leftOnPurpose() } }
        }
    }

    /**
     * Where to begin. A saved state brings its own place, and only how long ago that was is asked here; without one it is
     * the place the phone has kept.
     *
     * Read before the first frame, so the list is never seen on the way there: the store is open already, for the lock.
     */
    private fun readStart(saved: Boolean) {
        val ended = !LastPlace.seen
        LastPlace.seen = true
        val now = System.currentTimeMillis()
        val text = LastPlace.text ?: runBlocking {
            runCatching {
                val store = SettingsStore(applicationContext)
                // The first start after an update: the version before this kept no more than a session's name.
                store.place.first().ifEmpty { KeptPlace.ofSession(store.lastOpenSession.first(), now) }
            }.getOrDefault("")
        }
        val at = KeptPlace.decode(text)?.at
        if (saved) {
            startOver = ended && at != null && (KeptPlace.tooOld(at, now) || endedBy(FELL_OVER, since = at))
            return
        }
        // The buddy's meadow comes up over whatever is on the screen, and is no place to go to.
        val sentElsewhere = openTarget.value?.let { !it.buddy } == true
        start = KeptPlace.toStart(text, now, leftOnPurpose = ended && at != null && endedBy(FELL_OVER + BY_HAND, since = at), sentElsewhere = sentElsewhere)
    }

    /**
     * Whether this app has ended [since] then for one of these [reasons]. Android 11 and later say so; before that it
     * counts as ended by the system. Not only the last end is asked for: a push may have started the app since, with
     * nothing on the screen, and Android ended that.
     */
    private fun endedBy(reasons: Set<Int>, since: Long): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return runCatching {
            getSystemService(android.app.ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 0)
                .any { it.processName == packageName && it.timestamp >= since && it.reason in reasons }
        }.getOrDefault(false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readTarget(intent)
    }

    private fun readTarget(intent: Intent?) {
        // A pairing link: the confirm card, and only that (PairController). Consumed
        // like the extras below, so a recreation does not offer it twice.
        com.silencelen.huginn.ui.setup.PairGlue.deepLinkText(intent?.action, intent?.dataString)?.let { link ->
            pendingPair.value = link
            intent?.apply { data = null; action = null }
            return
        }
        // ⚠ ANY APP CAN SET THIS: the activity is exported. 2026-10-02 a crafted
        // `VICTIM?x=` opened a session view whose lease release went out as a
        // kill of VICTIM. The client encodes every segment now; a name the
        // daemon could never route is also never navigated to.
        val session = intent?.getStringExtra(SessionWatchWorker.EXTRA_SESSION)
            ?.takeIf { com.silencelen.huginn.ui.SessionNameRules.isAddressable(it) }
        val chat = intent?.getStringExtra(SessionWatchWorker.EXTRA_CHAT)
        val project = intent?.getStringExtra(SessionWatchWorker.EXTRA_PROJECT)
        val storage = intent?.getBooleanExtra(SessionWatchWorker.EXTRA_STORAGE, false) == true
        val sessions = intent?.getBooleanExtra(SessionWatchWorker.EXTRA_SESSIONS, false) == true
        val newChat = intent?.getBooleanExtra(FleetWidget.EXTRA_NEW_CHAT, false) == true
        val buddy = intent?.getBooleanExtra(EXTRA_BUDDY, false) == true
        val garden = intent?.getBooleanExtra(EXTRA_BUDDY_GARDEN, false) == true
        val work = intent?.getStringArrayExtra(EXTRA_BUDDY_WORK)
        // The system share sheet. Text and images arrive as different extras of
        // the same action, and either one means "start a chat about this".
        var shareText: String? = null
        var shareImage: Uri? = null
        if (intent?.action == Intent.ACTION_SEND) {
            if (intent.type == "text/plain") {
                shareText = intent.getStringExtra(Intent.EXTRA_TEXT)
                    // Some apps put the payload in SUBJECT (title) + TEXT (url);
                    // both is better than either for "what is this page".
                    ?.let { t ->
                        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                        if (!subject.isNullOrBlank() && !t.contains(subject)) "$subject\n$t" else t
                    }
            } else if (intent.type?.startsWith("image/") == true) {
                shareImage = androidx.core.content.IntentCompat.getParcelableExtra(
                    intent, Intent.EXTRA_STREAM, Uri::class.java)
            }
        }
        // Only when there is something to go to. A plain launcher tap carries
        // none of these, and overwriting the target with nulls would yank the
        // reader out of wherever they already were.
        if (session != null || chat != null || project != null || shareText != null ||
            shareImage != null || newChat || storage || buddy || garden || work != null || sessions
        ) {
            openTarget.value =
                OpenTarget(session, chat, ++targetSeq, project, shareText, shareImage, newChat, storage, buddy, work?.toList(), sessions, garden)
            // CONSUMED. getIntent() keeps returning the launching intent forever,
            // so without stripping it every activity recreation — rotate, fold,
            // unlock, theme change — re-read the same extras and navigated again,
            // yanking the reader back to a notification they had already dealt
            // with. Clearing the extras leaves an inert intent behind.
            intent?.apply {
                removeExtra(SessionWatchWorker.EXTRA_SESSION)
                removeExtra(SessionWatchWorker.EXTRA_CHAT)
                removeExtra(SessionWatchWorker.EXTRA_PROJECT)
                removeExtra(SessionWatchWorker.EXTRA_STORAGE)
                removeExtra(SessionWatchWorker.EXTRA_SESSIONS)
                removeExtra(FleetWidget.EXTRA_NEW_CHAT)
                removeExtra(EXTRA_BUDDY)
                removeExtra(EXTRA_BUDDY_GARDEN)
                removeExtra(EXTRA_BUDDY_WORK)
                removeExtra(Intent.EXTRA_TEXT)
                removeExtra(Intent.EXTRA_SUBJECT)
                removeExtra(Intent.EXTRA_STREAM)
                action = null
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The lock decision at ON_START cannot wait on DataStore, so the setting is
        // read once here into a process-wide cache. runBlocking on a preferences
        // read is a few milliseconds on the app's first frame, which is the one
        // moment it is acceptable — and the one moment it is needed.
        AppLock.enabledCache = runBlocking {
            // ⚠ FAILS CLOSED. An unreadable settings store used to throw straight
            // out of here on every launch — an app that could only be recovered
            // by clearing its data, which re-pairs the phone.
            lockEnabledOrLocked { SettingsStore(applicationContext).appLock.first() }
        }
        PhoneLook.read(this)
        // With the lock ON, the window is SECURE — which is what actually keeps the
        // conversation out of the Recents thumbnail. Set here so a cold start is
        // covered before the first frame; kept in step with the setting by the
        // effect in HuginnApp.
        //
        // Locking on return was not enough: the thumbnail is captured when the app
        // goes to the background, which is BEFORE the grace period expires, so the
        // system held a picture of the open session and anyone flicking through
        // Recents could read it without ever facing the lock. That is precisely the
        // handed-over-phone case the lock exists for. Screenshots go too, which is
        // the same promise stated once.
        if (AppLock.enabledCache) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        // Tapping a "needs you" notification opens straight into that session, and a
        // finished-chat notification into that chat, at the answer it announced.
        //
        // ⚠ ONLY ON A FRESH LAUNCH. An activity restored from saved state was
        // handed this intent already, by the instance it replaces, and the
        // stripping in readTarget only ever changed that process's copy: after
        // the system kills the app in the background, getIntent() is the
        // ORIGINAL launch intent again, extras and all, and reading it here
        // re-navigated to a notification dealt with long before.
        if (savedInstanceState == null) readTarget(intent)
        else restoreTarget(savedInstanceState)
        readStart(saved = savedInstanceState != null)
        // This activity is the one that can open Android's screen-capture dialog (and ask for notifications) now.
        com.silencelen.huginn.share.ShareRuntime.asker = shareAsker
        com.silencelen.huginn.share.ShareRuntime.notifier = shareNotifier
        setContent {
            PhoneTheme(this) {
                // ⚠ THE APP'S PLACE OUTLIVES THE LOCK. The lock replaces the whole
                // app tree, on purpose: a locked screen narrates nothing and never
                // counts as looking at a chat. But a tree that leaves composition
                // loses everything it kept in rememberSaveable, so every unlock
                // landed on the sessions list with the open screen, the tab and
                // the scroll gone. Held here, outside the branch, it comes back
                // the way a fold already brings it back.
                val appState = rememberSaveableStateHolder()
                if (locked.value) {
                    LockedScreen(
                        error = lockError.value,
                        onUnlock = {
                            AppLock.authenticate(this) { ok, why ->
                                if (ok) { AppLock.lockedNow = false; locked.value = false; lockError.value = null }
                                else lockError.value = why
                            }
                        },
                    )
                } else {
                    val vm: HuginnViewModel = viewModel(factory = HuginnViewModel.Factory)
                    val pair = pendingPair.value
                    LaunchedEffect(pair) {
                        if (pair == null) return@LaunchedEffect
                        pendingPair.value = null
                        vm.offerPairText(pair)?.let {
                            android.widget.Toast.makeText(this@MainActivity, it, android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                    // Photo attachments render as real thumbnails in chat history;
                    // without this (or against an old daemon) rows fall back to the
                    // "photo attached" pill.
                    // A link in an answer hands off to the browser — http(s)
                    // ONLY ([WebLinks]). `huginn://` is this app's own deep link
                    // and `file:` reads the phone's storage; neither is something
                    // a model's output gets to reach by being tapped. What will
                    // not open is copied, so the reader still has it.
                    val linkHandler = remember(vm) {
                        object : UriHandler {
                            override fun openUri(uri: String) {
                                if (WebLinks.browsable(uri) == null) return
                                if (!openWebLink(this@MainActivity, uri)) vm.copy(uri, "link")
                            }
                        }
                    }
                    // The host's wrap-up wording, so a phrase the DAEMON typed
                    // into the pane is drawn as a system row rather than as
                    // something the reader wrote (P-34). Null against a daemon
                    // that does not publish one, which is the old behaviour.
                    val wrapUpPhrase = vm.status.collectAsState().value?.softEndPhrase
                    // Behind a screen that is off, or another app, nothing counts on.
                    val shown = remember { MutableStateFlow(true) }
                    LifecycleStartEffect(shown) { shown.value = true; onStopOrDispose { shown.value = false } }
                    // One clock for all ages in the lists.
                    val ages = remember { com.silencelen.huginn.ui.AgeClock() }
                    LaunchedEffect(ages, shown) { ages.runs(shown) }
                    CompositionLocalProvider(
                        com.silencelen.huginn.ui.LocalScreenShown provides shown,
                        com.silencelen.huginn.ui.LocalAgeClock provides ages,
                        LocalAttachmentImages provides vm.attachmentImages,
                        LocalBuddyVoice provides vm.buddy.voice,
                        LocalBuddyPurr provides purr,
                        LocalBirthPapers provides vm.buddy.births,
                        LocalGardenSounds provides vm.buddy.heard,
                        com.silencelen.huginn.ui.LocalSentFiles provides vm.sentFiles,
                        LocalUriHandler provides linkHandler,
                        LocalWrapUpPhrase provides wrapUpPhrase,
                    ) {
                        appState.SaveableStateProvider(APP_STATE_KEY) {
                            // Screen shares: the cards and the banner with Stop, above every screen.
                            com.silencelen.huginn.share.WithShareStrip {
                            HuginnApp(
                                target = openTarget.value,
                                // Consumed once acted on (see the target effect in
                                // HuginnApp): only the target that was handled is
                                // cleared, never a newer one that came in since.
                                onTargetHandled = { handled ->
                                    if (openTarget.value?.seq == handled.seq) openTarget.value = null
                                },
                                onLockNow = { lockError.value = null; AppLock.lockedNow = true; locked.value = true },
                                vm = vm,
                                start = start,
                                // Once: the lock composes all of this anew at every unlock.
                                startOver = { startOver.also { startOver = false } },
                            )
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * ⚠ A TARGET NOT YET ACTED ON OUTLIVES A REBUILD. While the lock is up nothing
     * acts on it (the app is not composed), and the intent it came in on has been
     * stripped, so a fold, a rotate or a process kill behind the unlock prompt
     * lost the tap or the share outright. One that was acted on is gone by now:
     * see onTargetHandled.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(SAVED_TARGET_SEQ, targetSeq)
        openTarget.value?.let { t ->
            outState.putBundle(SAVED_TARGET, Bundle().apply {
                putString("session", t.session)
                putString("chat", t.chat)
                putInt("seq", t.seq)
                putString("project", t.project)
                putString("shareText", t.shareText)
                putParcelable("shareImage", t.shareImage)
                putBoolean("newChat", t.newChat)
                putBoolean("storage", t.storage)
                putBoolean("buddy", t.buddy)
                putStringArray("work", t.work?.toTypedArray())
                putBoolean("sessions", t.sessions)
                putBoolean("garden", t.garden)
            })
        }
    }

    private fun restoreTarget(saved: Bundle) {
        targetSeq = saved.getInt(SAVED_TARGET_SEQ)
        val t = saved.getBundle(SAVED_TARGET) ?: return
        openTarget.value = OpenTarget(
            session = t.getString("session"),
            chat = t.getString("chat"),
            seq = t.getInt("seq"),
            project = t.getString("project"),
            shareText = t.getString("shareText"),
            shareImage = androidx.core.os.BundleCompat.getParcelable(t, "shareImage", Uri::class.java),
            newChat = t.getBoolean("newChat"),
            storage = t.getBoolean("storage"),
            buddy = t.getBoolean("buddy"),
            work = t.getStringArray("work")?.toList(),
            sessions = t.getBoolean("sessions"),
            garden = t.getBoolean("garden"),
        )
    }

    override fun onStart() {
        super.onStart()
        if (AppLock.shouldLock(AppLock.enabledCache, AppLock.lastAwayAt, android.os.SystemClock.elapsedRealtime())) {
            AppLock.lockedNow = true
            locked.value = true
        }
    }

    override fun onResume() {
        super.onResume()
        purr.seen = true
        Foreground.resumed = true
    }

    /** What is felt of the buddy in the hand that strokes it. */
    private val purr by lazy { PhonePurr(applicationContext) }

    override fun onPause() {
        purr.seen = false
        // Cleared FIRST: from this instant a notification about the open screen is
        // no longer redundant, and a push racing the pocket must win.
        Foreground.resumed = false
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        // Recorded only while unlocked: a lock screen left in the background must
        // not refresh its own grace period and let the app back in unchallenged.
        if (!locked.value) AppLock.lastAwayAt = android.os.SystemClock.elapsedRealtime()
    }
}

/**
 * Which face of a session to open on.
 *
 * ⚠ THE TAB IS REMEMBERED GLOBALLY, AND FOR A BRAND-NEW SESSION THAT IS WRONG.
 * Somebody who last looked at Overview created a session from the FAB and landed
 * on a stats page for a session that has done nothing — no composer, no way to
 * type, and the first thing a new session is for is saying something to it.
 * Remembering the tab is right for a session that already exists (you come back
 * to the face you were using); it is only the FIRST open of a session this app
 * just made that has an obviously better answer.
 *
 * @param remembered the tab the reader last used, [SESSION_TAB_CONVERSATION]-based.
 * @param brandNew this app created the session moments ago.
 */
internal fun sessionTabOnOpen(remembered: Int, brandNew: Boolean): Int =
    if (brandNew) SESSION_TAB_CONVERSATION else remembered

/** The Conversation face — the one with a composer. See [SessionFace]. */
internal const val SESSION_TAB_CONVERSATION: Int = 0

/**
 * Where "back" goes from [dest], or null when this screen IS a root.
 *
 * One rule, because there are two ways to ask for it. The top-bar arrow had this
 * logic inline and the system gesture had none at all, so back from a session or a
 * chat did not go up — it left the app entirely (confirmed on the device: two
 * presses from a session and topResumedActivity read Terminated). Returning null at
 * a root is deliberate: leaving from there IS what back means on Android, and a
 * handler that swallowed it would trap the user in the app.
 */
internal fun backFrom(dest: Dest, tab: Int): Dest? = when (dest) {
    is Dest.SessionView -> Dest.Sessions
    // The list the archived section lives at the bottom of — there is only one
    // door into this, so "up" has only one honest answer.
    is Dest.ArchiveTranscript -> Dest.Sessions
    is Dest.Chat -> Dest.Chats
    // Back to where it was opened from, not to a tab: the fleet is reached from
    // one row, in one drawer, so that drawer is the only honest answer. (It used
    // to be the Settings home, which was a step above where the reader came
    // from — correct while Settings was one scroll, wrong now that it is ten.)
    is Dest.Devices -> Dest.SettingsSection("devices")
    // Up is the list of drawers, and deliberately not tab-dependent: which tab
    // Settings was opened from is the Settings HOME's problem, one level up.
    is Dest.SettingsSection -> Dest.Settings
    is Dest.RoundEdit -> Dest.Rounds
    is Dest.Scratchpad -> Dest.Scratchpads
    // The tree, always — a project is opened from the list, from a heading over
    // the sessions, or from a notification, and only one of those three is a
    // place to return to. The list is the honest answer for all of them, the
    // same trade Pages and Settings already made.
    is Dest.Project -> Dest.Projects
    // Sessions rather than the tab the reader came from: Projects lives INSIDE
    // Sessions, which is the whole placement decision, and a Settings row that
    // went back to Settings would say it was a setting.
    is Dest.Projects -> Dest.Sessions
    is Dest.Apps -> Dest.Status
    // A sub-page of Updates & diagnostics: up is that drawer.
    is Dest.ServerStorage -> Dest.SettingsSection("updates")
    // Pages are reachable from four different places, so "up" cannot mean the
    // place they were opened from without a destination that carries it. The
    // section is the honest answer, and it is the trade Settings already made.
    is Dest.Scratchpads -> when (tab) {
        0 -> Dest.Chats
        1 -> Dest.Sessions
        3 -> Dest.Rounds
        GARDEN_TAB -> Dest.Garden
        else -> Dest.Status
    }
    is Dest.Settings -> when (tab) {
        0 -> Dest.Chats
        1 -> Dest.Sessions
        3 -> Dest.Rounds
        GARDEN_TAB -> Dest.Garden
        else -> Dest.Status
    }
    else -> null
}

/**
 * Whether a teardown is the user LEAVING, or merely the activity being rebuilt.
 *
 * A fold, a rotate or a theme change destroys and recreates the activity, which
 * disposes every composition on screen — indistinguishable, from inside
 * `onDispose`, from navigating away. It matters because teardown here throws work
 * away: a staged photo is the user's statement about the message they are writing,
 * and unfolding the phone is not a retraction of it.
 *
 * A context that is not an Activity cannot answer, and then this reports "gone" —
 * the pre-existing behaviour, so an unexpected host degrades to eager cleanup
 * rather than to a leak.
 *
 * ⚠ THE APP LOCK IS NOT LEAVING EITHER. It takes the whole app out of
 * composition, so pocketing the phone for a minute ran every one of these
 * teardowns: the photo staged in the open session or chat was thrown away, and
 * a chat just created and not yet written in was deleted on the host. The lock
 * is up on THIS activity before the app goes, so that is the tell. Not the
 * process-wide [AppLock.lockedNow]: another instance, or the ask sheet, can set
 * or clear that while this one stays as it is.
 */
@Composable
private fun rememberStillHere(): () -> Boolean {
    val activity = LocalContext.current as? android.app.Activity
    return {
        activity?.isChangingConfigurations == true || (activity as? MainActivity)?.lockShowing == true
    }
}

/**
 * Where a notification tap should land.
 *
 * [seq] exists so that tapping the SAME notification twice still navigates: without
 * it two identical targets compare equal, the effect watching them never re-runs,
 * and a tap made after wandering elsewhere in the app does nothing.
 */
data class OpenTarget(
    val session: String?,
    val chat: String?,
    val seq: Int,
    /** A proposal notification's project: the tap lands on its dashboard. */
    val project: String? = null,
    /** Text handed in through the system share sheet; becomes a new chat's draft. */
    val shareText: String? = null,
    /** An image shared in; staged as the new chat's attachment. */
    val shareImage: Uri? = null,
    /** The widget's quick chat: land on Chats with the new-chat question open. */
    val newChat: Boolean = false,
    /** The server-storage notice: land on Settings → Server storage. */
    val storage: Boolean = false,
    /** The buddy's widget: its meadow, over whatever is on the screen. */
    val buddy: Boolean = false,
    /** Something the buddy has made, as in [EXTRA_BUDDY_WORK]: where that is in its garden. */
    val work: List<String>? = null,
    /** A notice about several sessions: land on their list. */
    val sessions: Boolean = false,
    /** The buddy's widget, touched once more: its garden, or its meadow where that has no tab here. */
    val garden: Boolean = false,
)

/**
 * Encodes the current screen for [rememberSaveable]. A bundle cannot hold a
 * sealed-interface instance, and losing the screen on every fold is worse than
 * the small tax of a string.
 */
/** The encode half of [DestSaver], exposed so the round trip can be tested. */
internal fun destToKey(d: Dest): String = when (d) {
    is Dest.Chats -> "chats"
    is Dest.Chat -> "chat:${d.id}"
    is Dest.Rounds -> "rounds"
    is Dest.RoundEdit -> "roundedit:${d.id ?: ""}"
    is Dest.Devices -> "devices"
    is Dest.Scratchpads -> "pages"
    is Dest.Scratchpad -> "page:${d.id}"
    is Dest.Sessions -> "sessions"
    is Dest.SessionView -> "session:${d.name}"
    is Dest.ArchiveTranscript -> "archive:${d.id}"
    is Dest.Status -> "status"
    is Dest.Garden -> "garden"
    is Dest.Projects -> "projects"
    is Dest.Project -> "project:${d.id}"
    is Dest.Apps -> "apps"
    is Dest.ServerStorage -> "storage"
    is Dest.Settings -> "settings"
    is Dest.SettingsSection -> "settings:${d.id}"
}

/** The decode half. Anything unrecognised lands on the home screen, never crashes. */
internal fun keyToDest(v: String): Dest = when {
    v == "chats" -> Dest.Chats
    v.startsWith("chat:") -> Dest.Chat(v.removePrefix("chat:"))
    v == "rounds" -> Dest.Rounds
    v.startsWith("roundedit:") -> Dest.RoundEdit(v.removePrefix("roundedit:").ifEmpty { null })
    v == "devices" -> Dest.Devices
    v == "pages" -> Dest.Scratchpads
    v.startsWith("page:") -> Dest.Scratchpad(v.removePrefix("page:"))
    v == "sessions" -> Dest.Sessions
    v.startsWith("session:") -> Dest.SessionView(v.removePrefix("session:"))
    // An empty id is the LIST, for the same reason an empty project id is: a
    // read-only view of no conversation is a screen about nothing.
    v.startsWith("archive:") -> v.removePrefix("archive:")
        .let { if (it.isEmpty()) Dest.Sessions else Dest.ArchiveTranscript(it) }
    v == "status" -> Dest.Status
    v == "garden" -> Dest.Garden
    v == "projects" -> Dest.Projects
    // An empty id is the LIST, for the reason an empty settings id is the home:
    // a dashboard with no project behind it is a screen about nothing.
    v.startsWith("project:") -> v.removePrefix("project:")
        .let { if (it.isEmpty()) Dest.Projects else Dest.Project(it) }
    v == "apps" -> Dest.Apps
    v == "storage" -> Dest.ServerStorage
    // ⚠ THE OLD KEY STILL LANDS SOMEWHERE REAL. A saved destination written by
    // 3.5 says "consoles"; the page it means is this one, and a restored
    // instance state that resolved to the home screen would be the rename
    // costing somebody their place for no reason.
    v == "consoles" -> Dest.Apps
    v == "settings" -> Dest.Settings
    // An empty id is the HOME, not an empty drawer: a saved "settings:" from a
    // build that spelled it differently must land on the ten rows rather than
    // on a page with no category behind it.
    v.startsWith("settings:") -> v.removePrefix("settings:")
        .let { if (it.isEmpty()) Dest.Settings else Dest.SettingsSection(it) }
    else -> Dest.Sessions
}

internal val DestSaver = androidx.compose.runtime.saveable.Saver<Dest, String>(
    save = { destToKey(it) },
    restore = { keyToDest(it) },
)

/**
 * Keeps a share that is still waiting for its destination across a rebuild.
 *
 * ⚠ THE SHEET IS THE ONLY PLACE THE SHARE STILL EXISTS. readTarget strips the
 * extras and the action from the intent the moment it reads them, and the
 * target was a field of the activity being replaced, so with a plain `remember`
 * a fold, an unfold or a rotate before a destination was picked dropped the
 * share without a word, and it had to be shared again from the other app. Only
 * what the sheet needs is kept, the words and the photo, and a Bundle holds both.
 */
internal val PendingShareSaver = listSaver<OpenTarget?, Any?>(
    save = { t -> if (t == null) emptyList() else listOf(t.shareText, t.shareImage) },
    restore = { saved ->
        OpenTarget(session = null, chat = null, seq = 0, shareText = saved[0] as String?, shareImage = saved[1] as Uri?)
    },
)

/** The garden's number among the tabs and the rail's sections. */
private const val GARDEN_TAB = 7

internal sealed interface Dest {
    data object Chats : Dest
    data class Chat(val id: String) : Dest
    data object Rounds : Dest
    /** null = writing a new one. A child of Rounds either way. */
    data class RoundEdit(val id: String?) : Dest
    /**
     * The fleet, as a destination in its own right.
     *
     * It was "a child of Settings, not a bar item" and shared the rail's Settings
     * slot; the redesign gives it its own section, because Settings' *Devices*
     * drawer now holds only the row that OPENS it and the fleet is a place you
     * go rather than a setting you change. Reached from that row, so back is the
     * drawer — see [backFrom].
     */
    data object Devices : Dest
    /** The user's own pages. Reachable from every list and every conversation. */
    data object Scratchpads : Dest
    /** One page, full screen. A child of Scratchpads. */
    data class Scratchpad(val id: String) : Dest
    data object Sessions : Dest
    data class SessionView(val name: String) : Dest
    /**
     * One ARCHIVED conversation, read only. A child of Sessions.
     *
     * ⚠ [id] IS THE CLAUDE SESSION UUID, never a tmux name — the name is reused
     * within hours on this host and the session it named is gone anyway. It is
     * also what `GET /v1/archive/:id/transcript` keys on, which is the whole
     * reason that route needs no session gate.
     */
    data class ArchiveTranscript(val id: String) : Dest
    data object Status : Dest
    /** Where the buddy's family lives: the fifth tab, on a server that has a buddy. */
    data object Garden : Dest
    /**
     * The projects tree.
     *
     * NOT A TAB, and that is a decision rather than an oversight (delta §4,
     * reaffirming the Devices call of 2026-08-24): the bottom bar's first four are
     * the daily loop, and a project IS a set of sessions, so the Sessions tab is its
     * home. It is reached from the Sessions top bar, from the headings over the
     * grouped sessions list, and from a Settings row — three doors, none of them
     * costing one of the four its place.
     */
    data object Projects : Dest
    /** One project: its dashboard, and the proposal waiting on the owner. */
    data class Project(val id: String) : Dest
    /**
     * Every app, full screen.
     *
     * Reached from the card on Status (owner decision 48) and from a Settings
     * row, which is where apps live on this shell: a reading surface, not a
     * place you act.
     */
    data object Apps : Dest
    /**
     * Settings → Updates & diagnostics → Server storage: the server's disk, what
     * it cleaned on its own, and what waits for approval. A page of its own
     * because the storage notice opens it directly.
     */
    data object ServerStorage : Dest
    /** The ten drawers, with the search field pinned above them. */
    data object Settings : Dest
    /**
     * One drawer, full screen.
     *
     * [id] is a [com.silencelen.huginn.settings.SettingsCatalog] category id and
     * NEVER a title: ids are stable and titles are copy, and this one is written
     * into the saved destination, so renaming a drawer must not strand a
     * restored screen.
     */
    data class SettingsSection(val id: String) : Dest
}

// The two surfaces that read the pages poll. Named because on a wide screen they
// are BOTH on screen, and the poll belongs to whichever of them is still there.
private const val PAD_WATCH_LIST = "list"
private const val PAD_WATCH_EDITOR = "editor"

// A target not yet acted on, in the saved state; see MainActivity.onSaveInstanceState.
private const val SAVED_TARGET = "huginn.openTarget"
private const val SAVED_TARGET_SEQ = "huginn.openTargetSeq"

// How the app has ended, for where it begins again (readStart). By somebody's own hand: swiped away among the recent apps,
// or stopped in the settings. And by itself: a place that brings the app down would do so at every start, and only going to
// the list gets them in again.
private val BY_HAND = setOf(android.app.ApplicationExitInfo.REASON_USER_REQUESTED)
private val FELL_OVER = setOf(
    android.app.ApplicationExitInfo.REASON_CRASH, android.app.ApplicationExitInfo.REASON_CRASH_NATIVE, android.app.ApplicationExitInfo.REASON_ANR,
)

// The app tree whose saveable state is held while the lock is up; see setContent.
private const val APP_STATE_KEY = "app"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HuginnApp(
    target: OpenTarget? = null,
    /** Called once [target] has been acted on, so it is not acted on again. */
    onTargetHandled: (OpenTarget) -> Unit = {},
    onLockNow: () -> Unit = {},
    vm: HuginnViewModel = viewModel(factory = HuginnViewModel.Factory),
    /** The place kept on the phone, where Android has ended the app and there is no saved state. */
    start: KeptPlace? = null,
    /** The saved state is of long ago: at the list, whatever it says. */
    startOver: () -> Boolean = { false },
) {
    // Sessions is home: the owner's real use is watching and steering the
    // sessions already running, with chats the occasional side door.
    val places = rememberSaveable(saver = Places.Saver) {
        start?.let { Places(it.way, moved = true) } ?: Places(Way(Stop(Dest.Sessions, Way.SESSIONS_TAB)))
    }
    remember(places) { if (startOver()) places.startOver() }
    var tab by places::tab
    // rememberSaveable, because a fold or a rotate REBUILDS this activity: with a
    // plain remember, unfolding while reading a session threw the reader back to
    // the sessions list every single time. Saved as a short string since Dest is
    // a sealed type Compose cannot bundle on its own.
    // Setting it is going there, with the way back to here (Places).
    var dest by places::dest
    var sessionTab by rememberSaveable { mutableStateOf(start?.sessionTab ?: 0) }
    // What each place on the way keeps of itself: how far down its list was, what was being written in its form.
    val rooms = rememberSaveableStateHolder()
    places.onLeft = { gone, behind ->
        rooms.removeState(destToKey(gone))
        // A place that was behind takes nothing down any more: its screen has gone already, and left its things for the way back.
        if (behind) vm.leftForGood(gone)
    }
    // Written as somebody goes, and once more as the app is put away: from then on they are away.
    val keepPlace = { vm.keepPlace(KeptPlace(places.way, System.currentTimeMillis(), sessionTab).encode()) }
    LaunchedEffect(places.way, sessionTab) { keepPlace() }
    LifecycleStartEffect(Unit) { onStopOrDispose { keepPlace() } }
    // Another server has none of what was open on the last one.
    val serverMoves by vm.serverMoves.collectAsState()
    var movesSeen by remember { mutableStateOf(serverMoves) }
    LaunchedEffect(serverMoves) { if (serverMoves != movesSeen) { movesSeen = serverMoves; places.gone(::ofOneServer) } }
    // Saveable for the reason `dest` is: a fold or a rotate while the sheet is
    // open must not drop the share. See [PendingShareSaver].
    var pendingShare by rememberSaveable(stateSaver = PendingShareSaver) { mutableStateOf<OpenTarget?>(null) }
    // The widget's quick chat, handed to ChatsScreen as the target's seq so a
    // second tap on the widget re-opens the question a first tap dismissed.
    var newChatAsk by remember { mutableStateOf(0) }
    // The buddy's meadow is open, over whatever is on the screen.
    var meadow by rememberSaveable { mutableStateOf(false) }
    // Its garden has a tab. Where there is none, nobody stays in it, and nobody comes back to it from the settings.
    val gardenTab by vm.buddy.gardenTab.collectAsState()
    val noGarden by vm.buddy.noGarden.collectAsState()
    LaunchedEffect(noGarden, dest) { if (noGarden && dest is Dest.Garden) places.gone(Dest.Garden) }

    // What is on screen, published for notification suppression: a buzz about the
    // conversation the reader is already watching carries nothing. Cleared when
    // this whole tree leaves composition — which is exactly what happens when the
    // app lock takes over, so a locked screen never counts as "looking at it".
    val ctx = LocalContext.current
    DisposableEffect(dest) {
        Foreground.chat = (dest as? Dest.Chat)?.id
        Foreground.session = (dest as? Dest.SessionView)?.name
        Foreground.project = (dest as? Dest.Project)?.id
        // ⚠ AND REMEMBERED ACROSS A COLD START (P-35). `dest` is
        // rememberSaveable, which holds across a fold and a rotate and loses to
        // a force-stop, a low-memory kill and a reboot — most of the ways a
        // phone closes an app. Written on every move, including the move BACK to
        // the list, which stores "" so a reader who left on purpose stays left.
        vm.rememberOpenSession((dest as? Dest.SessionView)?.name)
        // Read = dismissed. Opening the thing a notification pointed at is the
        // strongest possible form of having seen it; leaving the notification up
        // afterwards would just be a chore handed back to the reader.
        val read = when (val d = dest) {
            // The chat's finished thread, and its "needs you" (ChatAttention):
            // the card the latter pointed at is on screen now.
            is Dest.Chat -> listOf("chat:${d.id}", com.silencelen.huginn.notify.ChatAttention.keyFor(d.id))
            is Dest.SessionView -> listOf(d.name)
            // The project's idle notice (ProjectIdle). Not its proposal's slot:
            // Spawn and Discard there are a choice still waiting on the reader.
            is Dest.Project -> listOf(com.silencelen.huginn.notify.ProjectIdle.keyFor(d.id))
            else -> emptyList()
        }
        for (slot in read) {
            runCatching { PhoneNotices.takeDown(ctx, SessionWatchWorker.notificationIdFor(slot)) }
        }
        (dest as? Dest.SessionView)?.let { vm.stopRead(it.name) }
        onDispose { Foreground.chat = null; Foreground.session = null; Foreground.project = null }
    }


    // ⚠⚠ THE SESSION THE READER LEFT OPEN, REOPENED ON A COLD START (P-35).
    //
    // Three guards, and each of them is a way this could be worse than not
    // doing it at all:
    //
    //  * ONCE PER PROCESS (`restored`, saveable). A fold recomposes this whole
    //    tree; re-running the restore would yank a reader who has since
    //    navigated somewhere back into the session.
    //  * ONLY FROM THE UNTOUCHED START (`dest is Dest.Sessions`, no `target`).
    //    A notification tap, a share, a widget chat and the reader's own first
    //    tap all land before the sessions list does, and a restore that
    //    overrode any of them would be this feature fighting the person.
    //  * ONLY IF IT IS STILL THERE. "Still there" is a question only the first
    //    list fetch can answer — opening a pane addressing a session the daemon
    //    no longer has is a flash of a broken screen on every launch. This is
    //    the desktop's `restoreLanding` rule, which has held since it shipped.
    //
    // A start that is told where to begin has no need of it (readStart, which reads the older version's name too).
    var restored by rememberSaveable { mutableStateOf(start != null || target != null) }
    val lastOpen by vm.lastOpenSession.collectAsState()
    val sessionsForRestore by vm.sessions.collectAsState()
    LaunchedEffect(restored, lastOpen, sessionsForRestore, target) {
        if (restored) return@LaunchedEffect
        val name = lastOpen ?: return@LaunchedEffect      // null = the store has not been read yet
        if (sessionsForRestore.isEmpty()) return@LaunchedEffect
        restored = true
        if (name.isBlank() || target != null || dest !is Dest.Sessions) return@LaunchedEffect
        if (sessionsForRestore.none { it.name == name }) return@LaunchedEffect
        tab = 1
        dest = Dest.SessionView(name)
    }

    // What was open when the app was ended may have gone since. It is off the way then, without a word: nobody did anything
    // just now. A chat says so itself, when it is asked for (vm.chatMissing).
    LaunchedEffect(sessionsForRestore) {
        if (sessionsForRestore.isNotEmpty()) places.gone { d -> d is Dest.SessionView && d != dest && sessionsForRestore.none { it.name == d.name } }
    }

    // Navigation asked for by a notification tap, applied here rather than in the
    // initial state so that a tap arriving at an app that is ALREADY open moves it
    // too — the common case, and the one the previous read-once version missed.
    LaunchedEffect(target) {
        val t = target ?: return@LaunchedEffect
        // An app that has only just begun does not know yet whether there is one. Where there is none nobody stays in it, see above.
        val over = t.buddy || t.garden && noGarden
        places.arriving = true
        when {
            // Read here as well: where that session is open already, nothing above changes.
            t.session != null -> { tab = 1; dest = Dest.SessionView(t.session); vm.stopRead(t.session) }
            t.storage -> { tab = 4; dest = Dest.ServerStorage }
            t.sessions -> { tab = 1; dest = Dest.Sessions; vm.revealList() }
            // Where the reader was is where they are when they close it.
            over -> meadow = true
            t.garden -> { vm.buddy.visit.leave(); tab = GARDEN_TAB; dest = Dest.Garden }
            // Where there is no garden nobody stays in it, see above.
            t.work?.size == 3 -> {
                vm.buddy.visit.goTo(BuddyWork(id = t.work[0], building = t.work[1], title = t.work[2]), vm.buddy.keeper.state.value.view?.family)
                tab = GARDEN_TAB
                dest = Dest.Garden
            }
            // Where a proposal notification lands, and where EDIT lives: the
            // shade carries Spawn and Discard only, so the third verb is the
            // tap on the body — see ProjectNotices.
            t.project != null -> {
                tab = 1
                vm.openProject(t.project)
                dest = Dest.Project(t.project)
            }
            t.chat != null -> {
                tab = 0
                // The chat screen renders from the view model, which a destination
                // constructed here has not asked to load; without this it opens empty.
                vm.openChat(t.chat)
                dest = Dest.Chat(t.chat)
            }
            t.newChat -> {
                // The widget's quick chat lands on Chats with the ask/act question
                // already open — creation still costs one deliberate tap, so a
                // stray touch on the launcher cannot mint empty chats on the host.
                tab = 0
                dest = Dest.Chats
                newChatAsk = t.seq
            }
            t.shareText != null || t.shareImage != null -> {
                // Something shared in from another app. Where it lands is the
                // reader's call — the screenshot of an error belongs in the
                // session already working on that error, not necessarily in a
                // fresh chat — so a destination sheet asks. Staged, never sent:
                // the share contract everywhere is "compose around this".
                pendingShare = t
            }
        }
        places.arriving = false
        // ⚠ HANDED BACK, so it is acted on once. The lock composes this tree
        // afresh on every unlock, which ran a target still standing all over
        // again. A target that landed is also a choice the cold-start restore
        // above must not override; it used to learn that from the target never
        // going away, so it is told directly now. The buddy's meadow is over
        // whatever is on the screen, and leaves that to the restore. Anything else
        // is what somebody wants to see now, and not from under the meadow.
        if (!over) { restored = true; meadow = false; vm.buddy.unasked() }
        // The sheet of how it lives with them goes in any case: its meadow would come up over that, and leave it there.
        vm.buddy.rules.close()
        onTargetHandled(t)
    }

    val chats by vm.chats.collectAsState()
    // The wide layout's list pane, hidden by the notch on the seam (below).
    val listShut by vm.listCollapsed.collectAsState()
    // Hoisted here rather than inside the sessions pane: the read-only archive
    // destination is drawn in the DETAIL half, which on a folded phone composes
    // without the list beside it.
    val archiveRows by vm.archives.collectAsState()
    val archiveRead by vm.archiveRead.collectAsState()
    val archiveError by vm.archiveError.collectAsState()
    val rounds by vm.rounds.collectAsState()
    val questionDrafts by vm.questionDrafts.collectAsState()
    val agentRequests by vm.agentRequests.collectAsState()
    val agentRequestNotes by vm.agentRequestNotes.collectAsState()
    val agentRequestAnswering by vm.agentRequestAnswering.collectAsState()
    val recentDirs by vm.recentDirs.collectAsState()
    val chatQuestions by vm.chatQuestions.collectAsState()
    val chatQuestionNote by vm.chatQuestionNote.collectAsState()
    val chatQuestionAnswering by vm.chatQuestionAnswering.collectAsState()
    val fastAsked by vm.fastAsked.collectAsState()
    val pads by vm.scratchpads.collectAsState()
    // Null until the probe answers. Every scratchpad control is hidden on false —
    // an older daemon has no such route, and a door that leads to an error is
    // worse than no door.
    val padsAvailable by vm.scratchpadsAvailable.collectAsState()
    val padRefs by vm.padRefs.collectAsState()
    val openPad by vm.padSaver.pad.collectAsState()
    val padSaveState by vm.padSaver.state.collectAsState()
    val padNote by vm.padSaver.note.collectAsState()
    val overview by vm.overview.collectAsState()
    val sessionGraph by vm.sessionGraph.collectAsState()
    val mapStanding by vm.mapStanding.collectAsState()
    val mapOlder by vm.mapOlder.collectAsState()
    val mapLayout by vm.mapLayout.collectAsState()
    val metaGoals by vm.metaSaver.goals.collectAsState()
    val metaNotes by vm.metaSaver.notes.collectAsState()
    val metaSaveState by vm.metaSaver.state.collectAsState()
    val metaNote by vm.metaSaver.note.collectAsState()
    // The map's row height, remembered across a rotation but not across installs:
    // it is a reading preference for the screen you are on, not a setting.
    var overviewDensity by rememberSaveable { mutableStateOf(OverviewDensity.COMPACT) }
    // Where a page is being sent, when the picker is open. The page's own text,
    // captured when the button was pressed rather than read at the far end: it is
    // what the person was looking at when they decided to send it.
    var pendingPadText by remember { mutableStateOf<String?>(null) }
    val devices by vm.devices.collectAsState()
    // Null until the probes answer; false hides EVERY way in, which is what
    // projectEntries and appEntries exist to keep in one place.
    val projects by vm.projects.collectAsState()
    val projectsAvailable by vm.projectsAvailable.collectAsState()
    val projectsDir by vm.projectsDir.collectAsState()
    val projectMembers by vm.projectMembers.collectAsState()
    val projectsExpanded by vm.projectsExpanded.collectAsState()
    val updateNotice by vm.updateNotice.collectAsState()
    val projectDetail by vm.projectDetail.collectAsState()
    val projectDashboard by vm.projectDashboard.collectAsState()
    val projectRefusal by vm.projectRefusal.collectAsState()
    val projectBusy by vm.projectBusy.collectAsState()
    val appList by vm.apps.collectAsState()
    val appsRouteNotice by vm.appsRouteNotice.collectAsState()
    val appsAvailable by vm.appsAvailable.collectAsState()
    val appAdd by vm.appAdd.collectAsState()
    val projectDoors = com.silencelen.huginn.ui.projectEntries(projectsAvailable)
    val appDoors = com.silencelen.huginn.ui.appEntries(appsAvailable)
    val chatSealed by vm.chatSealed.collectAsState()
    // ⚠ TICKED, not sampled. This one clock feeds every "in 4h" and "3 minutes
    // ago" the shell draws — Round rows, the pages list, the session map — and it
    // was read straight from the system clock on each recomposition, with nothing
    // to cause one. On a screen that has settled (the overview, a list nobody is
    // scrolling) that means the countdowns simply stop: "in 4h" stays "in 4h" for
    // the rest of the evening. Thirty seconds and lifecycle-gated, exactly as the
    // desktop's Status pane does it — see [screenClock].
    // Survives a fold, like the destination does: typing "token", unfolding the
    // phone and finding an empty field is the same loss as landing back on the
    // sessions list, and on a screen somebody opened to search.
    var settingsQuery by rememberSaveable { mutableStateOf("") }
    // The same for a page, a project and an archive: whoever comes back to one that is no more is where they came from. One
    // that they have just made is not on the list yet, and stays. So does a page with words that are not saved: they are
    // nowhere else.
    //
    // ⚠ AT EVERY ANSWER, one that changes nothing too: with the first that has it they are there (Places.arrived), and
    // what is deleted after that takes nobody out of what they are at.
    val answered: (ofHere: Boolean, there: (Dest) -> Boolean) -> Unit = { ofHere, there ->
        val here = dest
        places.gone { d -> (d != here || places.cameBack) && !there(d) }
        if (ofHere && dest == here) places.arrived()
    }
    val padAnswers by vm.padAnswers.collectAsState()
    LaunchedEffect(padAnswers) {
        if (padAnswers > 0) answered(dest is Dest.Scratchpad) { d ->
            d !is Dest.Scratchpad || vm.scratchpads.value.any { it.id == d.id } || vm.padSaver.owes(d.id)
        }
    }
    val projectAnswers by vm.projectAnswers.collectAsState()
    LaunchedEffect(projectAnswers) {
        if (projectAnswers > 0) answered(dest is Dest.Project) { d -> d !is Dest.Project || vm.projects.value.any { it.id == d.id } }
    }
    val archiveAnswers by vm.archiveAnswers.collectAsState()
    LaunchedEffect(archiveAnswers) {
        if (archiveAnswers > 0) answered(dest is Dest.ArchiveTranscript) { d -> d !is Dest.ArchiveTranscript || vm.archives.value.any { it.id == d.id } }
    }
    // A session says so itself, with its first screen: the last one's has been taken away before this one is asked for.
    LaunchedEffect(dest) {
        if (dest !is Dest.SessionView) return@LaunchedEffect
        vm.screen.first { it != null }
        places.arrived()
    }
    val nowMs = screenClock()
    val sessions by vm.sessions.collectAsState()
    val status by vm.status.collectAsState()
    // Usage is no longer a DESTINATION. Everything else about it is fetched only
    // from the Status screen; this one number decides whether tonight's run
    // finishes, so it is polled wherever the reader is — and only while they are
    // actually there, which is what the lifecycle effect below is for.
    val headroomPill by vm.headroomPill.collectAsState()
    // What the daemon is still holding, per session. A message typed into a busy
    // session is queued and delivered at the next turn boundary; without this the
    // composer emptied and nothing anywhere said where the message went.
    val typing by vm.typing.collectAsState()
    val draftNotices by vm.draftNotices.collectAsState()
    val wrapUpNotices by vm.wrapUpNotices.collectAsState()
    // The 5-hour session window, under the Status icon. A DIFFERENT NUMBER from the
    // pill above it — the pill is the worst window anywhere, this is the one that
    // decides whether the next hour of work finishes — and null draws nothing.
    val sessionUsage by vm.sessionUsage.collectAsState()
    val streamAgents by vm.streamAgents.collectAsState()
    val streamsExpanded by vm.streamsExpanded.collectAsState()
    val selectedStream by vm.selectedStream.collectAsState()
    val agentPage by vm.agentPage.collectAsState()
    val agentHistoryLoad by vm.agentHistoryLoad.collectAsState()
    val agentHistoryLater by vm.agentHistoryLater.collectAsState()
    val agentDetachedAt by vm.agentDetachedAt.collectAsState()
    val streamsSupported by vm.streamsSupported.collectAsState()
    val streamNote by vm.streamNote.collectAsState()
    LifecycleStartEffect(Unit) {
        vm.startHeadroomPolling()
        onStopOrDispose { vm.stopHeadroomPolling() }
    }
    val statusError by vm.statusError.collectAsState()
    val loading by vm.loading.collectAsState()
    val standings by vm.listStandings.collectAsState()
    val toast by vm.toast.collectAsState()
    val baseUrl by vm.baseUrl.collectAsState()
    val token by vm.token.collectAsState()
    val fontScale by vm.fontScale.collectAsState()
    val notifyEnabled by vm.notifyEnabled.collectAsState()
    val chatPage by vm.chatPage.collectAsState()
    val chatError by vm.chatError.collectAsState()
    val chatMode by vm.chatMode.collectAsState()
    val chatTitle by vm.chatTitle.collectAsState()
    val streamingText by vm.streamingText.collectAsState()
    val finished by vm.written.collectAsState()
    val activeTool by vm.activeTool.collectAsState()
    val sending by vm.sending.collectAsState()
    // Kept as a state too: the conversation reads its polled queue from it
    // (rememberPolledQueue) instead of having it written in while it composes.
    val screenState = vm.screen.collectAsState()
    val screen by screenState
    val scrollback by vm.scrollback.collectAsState()
    val loadingScrollback by vm.loadingScrollback.collectAsState()
    val chatModel by vm.chatModel.collectAsState()
    val chatEffort by vm.chatEffort.collectAsState()
    val chatFast by vm.chatFast.collectAsState()
    val claudeSettingsAvailable by vm.claudeSettingsAvailable.collectAsState()
    val chatStarted by vm.chatStarted.collectAsState()
    val chatGone by vm.chatGone.collectAsState()
    val chatRecord by vm.chatRecord.collectAsState()
    val chatWaking by vm.chatWaking.collectAsState()
    val chatSending by vm.chatSending.collectAsState()
    val models by vm.models.collectAsState()
    val transcript by vm.transcript.collectAsState()
    val hasEarlier by vm.hasEarlier.collectAsState()
    val historyLoad by vm.historyLoad.collectAsState()
    val historyReveal by vm.historyReveal.collectAsState()
    val historyStays by vm.historyStays.collectAsState()
    val personIndex by vm.personIndex.collectAsState()
    val historyDetachedAt by vm.historyDetachedAt.collectAsState()
    val historyLater by vm.historyLater.collectAsState()
    val historyMissed by vm.historyMissed.collectAsState()
    val transcriptError by vm.transcriptError.collectAsState()
    val drafts by vm.drafts.collectAsState()
    val account by vm.account.collectAsState()
    val usage by vm.usage.collectAsState()
    val plan by vm.plan.collectAsState()
    val savedAccounts by vm.savedAccounts.collectAsState()
    val switching by vm.switching.collectAsState()
    val login by vm.login.collectAsState()
    val loginBusy by vm.loginBusy.collectAsState()
    val watchEnabled by vm.watchEnabled.collectAsState()
    val hostAlerts by vm.alerts.collectAsState()
    val health by vm.health.collectAsState()
    val clients by vm.clients.collectAsState()
    val push by vm.push.collectAsState()
    val appLock by vm.appLock.collectAsState()
    // FLAG_SECURE follows the setting LIVE, not just at onCreate. Reading it once on
    // creation meant turning the lock ON left the window insecure — and its contents
    // in the Recents thumbnail — for the rest of the app's life, which is exactly the
    // exposure the user had just asked to close. Clearing on OFF matters too: nobody
    // should have to restart an app to get their screenshots back.
    val lockActivity = LocalContext.current as? android.app.Activity
    LaunchedEffect(appLock) {
        val w = lockActivity?.window ?: return@LaunchedEffect
        if (appLock) w.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    val suggestions by vm.suggestions.collectAsState()
    // ONE list for every composer; each item names its owner, and `chipsFor`
    // is the filter — the single slot used to need a separate owner flow here.
    val attachments by vm.attachments.collectAsState()

    // Hidden from the sheet over its meadow, it takes that with it, and what went wrong there.
    val may = remember(vm) { BuddyMay(lookOut = vm::setBuddyLooksOut, sound = vm::setBuddySounds, call = vm::setBuddyCalls, show = { on -> if (!on && meadow) { vm.buddy.heard(); meadow = false }; vm.setBuddyShown(on) }) }
    BuddyInMeadow(
        vm.buddy, open = meadow, onClose = { meadow = false },
        may = may, say = vm::showToast,
        onWork = { work: BuddyWork -> vm.buddy.visit.goTo(work, vm.buddy.keeper.state.value.view?.family); tab = GARDEN_TAB; dest = Dest.Garden }.takeIf { gardenTab },
        onHouse = { house: String -> vm.buddy.visit.goInto(house, vm.buddy.keeper.state.value.view?.family); tab = GARDEN_TAB; dest = Dest.Garden }.takeIf { gardenTab },
        onDiary = { vm.buddy.visit.read(vm.buddy.keeper.state.value.view?.family); tab = GARDEN_TAB; dest = Dest.Garden }.takeIf { gardenTab },
        onGarden = { vm.buddy.visit.goToSight(vm.buddy.keeper.state.value.view?.family); tab = GARDEN_TAB; dest = Dest.Garden }.takeIf { gardenTab },
        onPlay = { game: GardenGame.Kind -> vm.buddy.visit.play(game, vm.buddy.keeper.state.value.view?.family); tab = GARDEN_TAB; dest = Dest.Garden }.takeIf { gardenTab },
    )

    BuddyBirths(vm.buddy, meadow = meadow, garden = dest is Dest.Garden)
    BuddyRulesOnTop(vm.buddy, may)

    pendingShare?.let { share ->
        SendTargetSheet(
            sessions = sessions,
            chats = chats,
            title = if (share.shareImage != null) "Share photo to" else "Share to",
            onDismiss = { pendingShare = null },
            onNewChat = {
                pendingShare = null
                tab = 0
                vm.newChatForShare(share.shareText, share.shareImage) { id -> dest = Dest.Chat(id) }
            },
            onChat = { id ->
                pendingShare = null
                tab = 0
                vm.openChat(id)
                dest = Dest.Chat(id)
                vm.stageShareInChat(id, share.shareText, share.shareImage)
            },
            onSession = { name ->
                pendingShare = null
                tab = 1
                sessionTab = 0
                dest = Dest.SessionView(name)
                vm.stageShareInSession(name, share.shareText, share.shareImage)
            },
        )
    }

    pendingPadText?.let { text ->
        SendTargetSheet(
            sessions = sessions,
            chats = chats,
            title = "Send this page to",
            onDismiss = { pendingPadText = null },
            onNewChat = {
                pendingPadText = null
                tab = 0
                vm.newChatForShare(text, null) { id -> dest = Dest.Chat(id) }
            },
            onChat = { id ->
                pendingPadText = null
                tab = 0
                vm.openChat(id)
                dest = Dest.Chat(id)
                vm.stagePadInChat(id, text)
            },
            onSession = { name ->
                pendingPadText = null
                tab = 1
                sessionTab = 0
                dest = Dest.SessionView(name)
                vm.stagePadInSession(name, text)
            },
        )
    }

    val autoswitch by vm.autoswitch.collectAsState()

    // Per-surface action menu state (the top-bar slot).
    var surfaceMenu by remember { mutableStateOf(false) }
    // "Share screen" in the session menu, offered while appd has screen shares.
    val sharesSupported by remember { com.silencelen.huginn.share.ShareRuntime.get(ctx).supported }.collectAsState()
    var renameTarget by remember { mutableStateOf<String?>(null) }        // session name
    var renameChatTarget by remember { mutableStateOf<String?>(null) }    // chat id
    var renameText by remember { mutableStateOf("") }
    var killTarget by remember { mutableStateOf<String?>(null) }
    var softEndTarget by remember { mutableStateOf<String?>(null) }
    // The session whose restart is waiting on the one attached-terminal question.
    var restartTarget by remember { mutableStateOf<String?>(null) }
    var deleteChatTarget by remember { mutableStateOf<ChatToDelete?>(null) }
    // The project to wind down, by id. See the End project dialog below.
    var endProjectTarget by remember { mutableStateOf<String?>(null) }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(toast) { toast?.let { snackbar.showSnackbar(it); vm.toastShown() } }

    // A session killed while its view is open closes that view: leaving the
    // reader on a dead screen that no longer exists helps nobody.
    val sessionGone by vm.sessionGone.collectAsState()
    LaunchedEffect(sessionGone) {
        sessionGone?.let { gone ->
            places.gone(Dest.SessionView(gone))
            vm.sessionGoneHandled()
        }
    }

    val sessionRenamed by vm.sessionRenamed.collectAsState()
    LaunchedEffect(sessionRenamed) {
        sessionRenamed?.let { (from, now) -> places.renamed(Dest.SessionView(from), Dest.SessionView(now)); vm.sessionRenamedHandled() }
    }

    val chatMissing by vm.chatMissing.collectAsState()
    LaunchedEffect(chatMissing) {
        chatMissing?.let { if (places.cameBack || dest != Dest.Chat(it)) places.gone(Dest.Chat(it)); vm.chatMissingHandled() }
    }

    val context = LocalContext.current

    // Re-checked on every resume, because the answer can change in system
    // settings while the app is in the background.
    var notificationsAllowed by remember { mutableStateOf(SessionWatchWorker.canNotify(context)) }
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { notificationsAllowed = SessionWatchWorker.canNotify(context) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) notificationsAllowed = SessionWatchWorker.canNotify(context)
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    // Voice mode's streaming recognizer needs the mic permission; the dictation
    // dialog does not, so denial only narrows, never breaks.
    var voiceReady by remember {
        mutableStateOf(
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        )
    }
    // The sheet is already open and showing its permission screen when this
    // runs; a denial still toasts, because on some builds the system dialog
    // never appears at all and the sheet's own hint is the only explanation.
    val voicePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        voiceReady = granted
        if (!granted) {
            vm.showToast(
                "Huginn may not use the microphone. Allow it in Android under App info, Permissions."
            )
        }
    }

    val requestNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            notificationsAllowed = SessionWatchWorker.canNotify(context)
        }
    }

    // THE PHONE'S FIRST RUN (PhoneSetupFlow). "first" at launch, "rerun" from
    // Settings, null when not shown. ⚠ DECIDED ONCE, AND ONLY AFTER THE STORE HAS
    // ANSWERED: the token and the stored progress read "" until then, and
    // deciding over that would put every existing install through it.
    var setupOpen by rememberSaveable { mutableStateOf<String?>(null) }
    var setupDecided by rememberSaveable { mutableStateOf(false) }
    val settingsReady by vm.settingsReady.collectAsState()
    LaunchedEffect(settingsReady) {
        if (!settingsReady || setupDecided) return@LaunchedEffect
        setupDecided = true
        val configured = com.silencelen.huginn.ui.setup.PhoneSetupGlue.serverConfigured(
            vm.token.value, vm.routeBook.value.activeUrl,
        )
        val stored = com.silencelen.huginn.settings.PhoneSetupFlow.decode(vm.phoneSetupRaw.value)
        if (com.silencelen.huginn.settings.PhoneSetupFlow.shouldShow(stored, configured)) setupOpen = "first"
    }
    // The app's own launch-time ask, which predates setup: not while setup is on
    // screen (it asks for itself), and not after setup recorded a "no".
    LaunchedEffect(notifyEnabled, setupDecided, setupOpen) {
        if (!setupDecided) return@LaunchedEffect
        val stored = com.silencelen.huginn.settings.PhoneSetupFlow.decode(vm.phoneSetupRaw.value)
        if (!com.silencelen.huginn.settings.PhoneSetupFlow.mayAutoAskNotifications(stored, showing = setupOpen != null)) {
            return@LaunchedEffect
        }
        if (notifyEnabled && !SessionWatchWorker.canNotify(context)) requestNotifications()
    }

    val onTab: (Int) -> Unit = { i ->
        // Its own tab again: out of the house they are in.
        if (i == GARDEN_TAB && dest is Dest.Garden) vm.buddy.visit.leave()
        places.tapped(i, when (i) {
            0 -> Dest.Chats
            1 -> Dest.Sessions
            3 -> Dest.Rounds
            GARDEN_TAB -> Dest.Garden
            else -> Dest.Status
        })
        vm.refreshAll()
    }

    val isChild = dest is Dest.Chat || dest is Dest.SessionView || dest is Dest.Settings ||
        dest is Dest.SettingsSection || dest is Dest.Devices || dest is Dest.RoundEdit ||
        dest is Dest.Scratchpads || dest is Dest.Scratchpad ||
        dest is Dest.Projects || dest is Dest.Project || dest is Dest.Apps || dest is Dest.ServerStorage ||
        dest is Dest.ArchiveTranscript
    // The system gesture, going where the arrow goes. Without this the commonest
    // gesture on the phone closed the app from every child screen.
    //
    // ⚠ ON ONLY WHERE THERE IS A WAY BACK, never "on, and then nothing": Android shows what is behind the app while a
    // finger is still on its way in from the edge, and it goes by this alone (enableOnBackInvokedCallback).
    androidx.activity.compose.BackHandler(enabled = places.canGoBack) { places.back() }
    val visit = vm.buddy.visit
    val title = when (val d = dest) {
        // The TAB's name, not the app's. "Huginn" was the title on one of four
        // tabs inside an app already called Huginn — it named nothing and told
        // the reader nothing about where they were.
        is Dest.Chats -> "Chats"
        is Dest.Chat -> chatTitle ?: "Chat"
        is Dest.Rounds -> "Rounds"
        is Dest.RoundEdit -> if (d.id == null) "New round" else "Edit round"
        is Dest.Devices -> "Devices"
        is Dest.Scratchpads -> "Pages"
        is Dest.Scratchpad -> pads.firstOrNull { it.id == d.id }?.name ?: "Page"
        is Dest.Sessions -> "Sessions"
        is Dest.SessionView -> transcript?.title ?: d.name
        // Claude Code's own title for the archived conversation, from whichever
        // list already holds it — the read when it has landed, the archived row
        // until it does, so the bar never says "Archived" while a fetch runs.
        is Dest.ArchiveTranscript -> archiveRead?.takeIf { it.id == d.id }?.title
            ?: archiveRows.firstOrNull { it.id == d.id }
                ?.let { com.silencelen.huginn.ui.ArchiveRules.label(it) }
            ?: "Archived"
        is Dest.Status -> "Status"
        is Dest.Garden -> visit.title
        is Dest.Projects -> "Projects"
        // The project's own name, from whichever list already holds it — the
        // detail when it has arrived, the tree row until it does, so the bar
        // never says "Project" for the two seconds a fetch takes.
        is Dest.Project -> projectDetail?.project?.takeIf { it.id == d.id }?.name
            ?: projects.firstOrNull { it.id == d.id }?.name
            ?: "Project"
        is Dest.Apps -> "Apps"
        is Dest.ServerStorage -> com.silencelen.huginn.ui.CleanupWords.TITLE
        is Dest.Settings -> "Settings"
        is Dest.SettingsSection ->
            com.silencelen.huginn.settings.SettingsCatalog.category(d.id)?.title ?: "Settings"
    }

    // The pairing confirm card (scan, paste or deep link). While the first run is up it
    // is drawn inside that dialog instead, so it is never hidden under it.
    if (setupOpen == null) com.silencelen.huginn.ui.setup.PairConfirmDialog(vm)

    setupOpen?.let { mode ->
        com.silencelen.huginn.ui.setup.PhoneSetupDialog(
            vm = vm,
            rerun = mode == "rerun",
            nowMs = nowMs,
            onPermissionsChanged = {
                notificationsAllowed = SessionWatchWorker.canNotify(context)
                voiceReady = androidx.core.content.ContextCompat.checkSelfPermission(
                    context, Manifest.permission.RECORD_AUDIO,
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            },
            onDone = { setupOpen = null },
        )
    }

    login?.let { st ->
        SignInDialog(
            state = st,
            busy = loginBusy,
            onStart = { email -> vm.startLogin(email) },
            // The sign-in URL is 450 characters and hard-wrapped in the pane, so
            // the dialog hands it to a browser rather than asking anyone to copy
            // it off a terminal — on a TAP, and http(s) only. It used to be
            // launched the moment the daemon returned it, on any scheme.
            onOpenUrl = { url ->
                when {
                    WebLinks.browsable(url) == null ->
                        vm.showToast("Not opened: the server gave a sign-in link that is not a web address.")
                    !openWebLink(context, url) -> vm.copy(url, "sign-in URL")
                }
            },
            onSubmit = { vm.submitLoginCode(it) },
            onDismiss = { vm.dismissLogin() },
        )
    }

    // The page goes along once the server has renamed it: with a name that is taken, it would be that of no session.
    val renameSession: (String, String) -> Unit = { from, to ->
        vm.renameSession(from, to) { now -> places.renamed(Dest.SessionView(from), Dest.SessionView(now)) }
    }
    renameTarget?.let { from ->
        com.silencelen.huginn.ui.RenameSessionDialog(from, onDismiss = { renameTarget = null }) { to -> renameTarget = null; renameSession(from, to) }
    }
    renameChatTarget?.let { id ->
        com.silencelen.huginn.ui.RenameChatDialog(renameText, onDismiss = { renameChatTarget = null }) { to -> renameChatTarget = null; vm.renameChat(id, to) }
    }
    killTarget?.let { name ->
        AlertDialog(
            onDismissRequest = { killTarget = null },
            title = { com.silencelen.huginn.ui.ConfirmTitle(EndVerbs.HARD, name) },
            text = { Text("It stops at once, with everything running in it. Unsaved work is lost.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.killSession(name)
                    places.gone(Dest.SessionView(name))
                    killTarget = null
                }) { Text("Kill") }
            },
            dismissButton = { TextButton(onClick = { killTarget = null }) { Text("Cancel") } },
        )
    }
    softEndTarget?.let { name ->
        AlertDialog(
            onDismissRequest = { softEndTarget = null },
            title = { com.silencelen.huginn.ui.ConfirmTitle(EndVerbs.SOFT, name) },
            text = {
                Text(
                    "Claude is asked to finish, commit its work and get ready to end. If the server is set to end sessions by " +
                    "itself, this one ends then, unless Claude asks something.",
                )
            },
            // Not destructive: this sends a message and the session lives on, so no
            // navigation away and the default (primary) button colour.
            confirmButton = {
                TextButton(onClick = {
                    vm.softEndSession(name)
                    softEndTarget = null
                }) { Text("Ask to wrap up") }
            },
            dismissButton = { TextButton(onClick = { softEndTarget = null }) { Text("Cancel") } },
        )
    }
    // Asked ONCE, and only over an attached terminal: the daemon holds an
    // unforced restart behind `attached` for as long as the terminal stays, so
    // the answer here is what lets the restart go through (`force` skips that
    // hold and no other). Not destructive — the conversation resumes — so the
    // default button colour, as the wrap-up above.
    vm.interrupts.asking.collectAsState().value?.let { name ->
        com.silencelen.huginn.ui.InterruptAsksDialog(
            name,
            onShow = {
                vm.interrupts.leaves()
                // The Screen tab shows it itself. From the Overview it is the conversation, where its card is.
                if (com.silencelen.huginn.ui.SessionFace.ofTabIndex(sessionTab) != com.silencelen.huginn.ui.SessionFace.SCREEN) sessionTab = SESSION_TAB_CONVERSATION
                if ((dest as? Dest.SessionView)?.name != name) dest = Dest.SessionView(name)
            },
            onEsc = { vm.interrupts.anyway(name) },
            onDismiss = vm.interrupts::leaves,
        )
    }
    restartTarget?.let { name ->
        AlertDialog(
            onDismissRequest = { restartTarget = null },
            title = { Text("Restart $name?") },
            text = {
                Text(
                    com.silencelen.huginn.ui.SessionRestart.ATTACHED_QUESTION + " Claude Code closes there when it " +
                        "has finished, and starts again with the same conversation and your latest settings.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.restartSession(name, force = true)
                    restartTarget = null
                }) { Text("Restart") }
            },
            dismissButton = { TextButton(onClick = { restartTarget = null }) { Text("Cancel") } },
        )
    }
    // From the chat's own menu and from its row in the list.
    deleteChatTarget?.let { chat ->
        AlertDialog(
            onDismissRequest = { deleteChatTarget = null },
            title = { com.silencelen.huginn.ui.ConfirmTitle("Delete chat", chat.name) },
            text = { Text("It is gone from Huginn then. The file with the conversation stays on the server.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteChat(chat.id)
                    places.gone(Dest.Chat(chat.id))
                    deleteChatTarget = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteChatTarget = null }) { Text("Cancel") } },
        )
    }
    endProjectTarget?.let { id ->
        val row = projects.firstOrNull { it.id == id }
        com.silencelen.huginn.ui.EndProjectDialog(
            label = row?.let { com.silencelen.huginn.ui.ProjectRules.label(it) } ?: "this project",
            sessions = (row?.memberCount ?: 0) + 1,
            onDismiss = { endProjectTarget = null },
            onEnd = { choice ->
                endProjectTarget = null
                vm.deleteProject(id, choice.wire)
                places.gone(Dest.Project(id))
            },
        )
    }

    // The foldable's inner display is ~840dp across; phones are ~360-410. The
    // two-pane threshold sits between them, so unfolding turns the list screens
    // into list-plus-detail and folding collapses them back — and the navigation
    // moves from a thumb-reach bottom bar to a rail, which is where hands sit on
    // a wide screen.
    BoxWithConstraints {
        val wide = maxWidth >= 700.dp
        // Where the reader is, derived from the destination rather than the last
        // tapped tab, so opening a chat from a notification highlights Chats.
        val section = when (dest) {
            is Dest.Chats, is Dest.Chat -> 0
            is Dest.Sessions, is Dest.SessionView, is Dest.ArchiveTranscript -> 1
            is Dest.Status -> 2
            is Dest.Rounds, is Dest.RoundEdit -> 3
            // Four, not three: Rounds took 3, and Settings has no bar item of its
            // own so its number only has to be distinct. A drawer is Settings as
            // far as the rail is concerned; the FLEET is not — it has been off
            // the "child of Settings" footing since the redesign, and claiming
            // the Settings slot while the reader is looking at machines is the
            // last thing still saying it belongs there.
            is Dest.Settings, is Dest.SettingsSection -> 4
            is Dest.Devices -> 6
            // Sessions, because that is where Projects lives: opening a cluster
            // from a notification must light the tab a project belongs to.
            is Dest.Projects, is Dest.Project -> 1
            // Status, for the same reason — the apps card is a Status card.
            is Dest.Apps -> 2
            // Settings: it is a sub-page of one of its drawers.
            is Dest.ServerStorage -> 4
            // FIVE, which matches no bar item and no rail item — deliberately.
            // Pages are opened from wherever you already are, so highlighting a
            // section would claim you had navigated somewhere you had not.
            is Dest.Scratchpads, is Dest.Scratchpad -> 5
            is Dest.Garden -> GARDEN_TAB
        }

        // The buddy looks over the lower edge of a list, and comes up over the message box
        // of a conversation that has the screen to itself. Beside a list it goes over to that from there.
        // Where nothing is open beside the list its garden is, and the buddy is in that.
        // It is looked at only while there is a place for it to be seen in: each look is a visit.
        val besideList = wide && !listShut && (section == 0 || section == 1 && dest !is Dest.Projects && dest !is Dest.Project)
        val overTabs = if (wide) besideList else dest is Dest.Chats || dest is Dest.Sessions || dest is Dest.Rounds
        val looksIn by vm.buddy.looksOut.collectAsState()
        val talking = dest is Dest.Chat || dest is Dest.SessionView && sessionTab == SESSION_TAB_CONVERSATION
        val halfFree = gardenTab && isHalfFree(dest, besideList)
        val inHalf = isInHalf(vm.buddy, halfFree)
        val inGarden = dest is Dest.Garden || halfFree
        val buddyHere = meadow || overTabs || inGarden || looksIn && talking
        LifecycleStartEffect(buddyHere, meadow, inGarden) {
            vm.buddy.see(buddyHere, still = animationsOff(ctx), page = meadow, garden = inGarden)
            onStopOrDispose { vm.buddy.see(false) }
        }
        val overMessage: @Composable (LazyListState, MutableInteractionSource, Boolean) -> Unit = { list, drags, free ->
            BuddyOverMessage(vm.buddy, list, drags, free, elsewhere = meadow, onOpen = { meadow = true }, beside = overTabs)
        }

        // THE CHAT LIST LANDS ON THE LATEST CHAT WHEN YOU ARRIVE FROM ELSEWHERE,
        // and stays exactly where it was when you come back out of a chat.
        //
        // Both halves need the state to live HERE rather than inside ChatsScreen.
        // Narrow, `Dest.Chat` replaces the list outright, so a position
        // remembered in the screen dies on the way into the conversation and the
        // reader loses their place every time they press back — which is the
        // half that was broken. Hoisted, the position survives the round trip,
        // and the rule below is what stops it ALSO surviving a trip through
        // Sessions, where a list 40 rows down reads as one that failed to
        // refresh. See ChatListScroll for the rule and why null never moves it.
        val chatsListState = androidx.compose.foundation.lazy.rememberLazyListState()
        var cameFrom by rememberSaveable { mutableStateOf(destToKey(dest)) }
        LaunchedEffect(dest) {
            val to = destToKey(dest)
            if (ChatListScroll.shouldSnap(cameFrom, to)) chatsListState.scrollToItem(0)
            cameFrom = to
            // A session's model menu reads the same list a chat's does, and it
            // was refreshed only on chat open, so a phone that never opened a
            // chat kept the list from launch — a model the host gained after
            // that (a Claude Code update) never appeared. Stale-guarded (60 s).
            if (dest is Dest.SessionView) vm.refreshModels()
        }

        // What is on the way comes back as it was left. Beside a list nothing of that list goes, so there it keeps itself.
        val room: @Composable (Dest, @Composable () -> Unit) -> Unit = { d, pane -> rooms.SaveableStateProvider(destToKey(d)) { pane() } }

        // Each surface once, as a lambda, so the narrow and wide layouts are
        // arrangements of the same pieces rather than two copies of them.
        val chatsPane: @Composable (Boolean) -> Unit = { twoPane ->
            ChatsScreen(
                chats = chats,
                devices = devices,
                onOpenNewChat = { vm.refreshDevices() },
                standing = standings[ListStandings.CHATS] ?: ListStanding(),
                loading = loading,
                onTryAgain = { vm.refreshAll() },
                selectedId = if (twoPane) (dest as? Dest.Chat)?.id else null,
                onOpen = { id -> vm.openChat(id); places.choose(Dest.Chat(id)) },
                onNew = { mode, host ->
                    vm.newChat(mode, host) { id -> vm.openChat(id); dest = Dest.Chat(id) }
                },
                models = models,
                onNewLocal = { modelId ->
                    vm.newLocalChat(modelId) { id -> vm.openChat(id); dest = Dest.Chat(id) }
                },
                onDelete = { chat -> deleteChatTarget = ChatToDelete(chat.id, chat.title) },
                onOpenSettings = { dest = Dest.Settings },
                newChatRequest = newChatAsk,
                listState = chatsListState,
                // A found or fetched update, at the top of the list where the
                // reader already looks — not only in Settings > Updates.
                header = updateNotice?.let { n -> { UpdateNoticePhone(vm, n) } },
            )
        }
        // Its own destination now, not a strip on top of the chat list. A Round is
        // not a conversation and the chat list is not where you go looking for one;
        // sharing that screen made both of them read as the other's preamble.
        val gardenPane: @Composable () -> Unit = { BuddyInGarden(vm.buddy, may) }
        val roundsPane: @Composable () -> Unit = {
            RoundsScreen(
                rounds = rounds,
                nowMs = nowMs,
                standing = standings[ListStandings.ROUNDS] ?: ListStanding(),
                loading = loading,
                onTryAgain = { vm.refreshAll() },
                onAcknowledgeRound = { r, ack -> vm.acknowledgeRound(r.id, ack) },
                onOpenRound = { r ->
                    // The report if there is one; otherwise the Round itself. A
                    // schedule that has not fired yet used to swallow the tap
                    // entirely, which reads as a broken row.
                    val chat = r.lastRun?.chatId
                    if (chat != null) { vm.openChat(chat); dest = Dest.Chat(chat) }
                    else dest = Dest.RoundEdit(r.id)
                },
                onRunRound = { r -> vm.runRound(r.id) },
                onSetRoundEnabled = { r, on -> vm.setRoundEnabled(r.id, on) },
                // Refreshed here too, not only for a NEW round: without it a cold
                // launch opened the editor with an empty device list, which hid
                // where-it-runs for every Round that has a machine.
                onEditRound = { r -> vm.refreshDevices(); dest = Dest.RoundEdit(r.id) },
                onNewRound = { vm.refreshDevices(); dest = Dest.RoundEdit(null) },
                onOpenSettings = { dest = Dest.Settings },
                onStartPolling = { vm.startRoundsPolling() },
                onStopPolling = { vm.stopRoundsPolling() },
            )
        }
        val chatDetail: @Composable (String) -> Unit = { id ->
            val stillHere = rememberStillHere()
            // ⚠ LOADED ON ENTRY, not only by the tap that navigated here. `dest`
            // is saveable, so a screen can come back without any tap: restored
            // after the system killed the process in the background (a new view
            // model that has opened nothing), or rebuilt by a fold or a rotate
            // (the teardown below detaches the chat on the way out). Either way
            // nothing loaded it, and it drew the spinner forever, labelled with
            // the default mode and model and with a running answer never
            // reattached. A no-op when the tap already opened it.
            LaunchedEffect(id) { vm.ensureChatOpen(id) }
            LifecycleStartEffect(id) { val looks = vm.looksAfterChat(id); onStopOrDispose { looks.cancel() } }
            DisposableEffect(id) {
                onDispose {
                    vm.detachStream(id); vm.clearSuggestions()
                    // A photo staged for THIS chat must not silently ride the next
                    // screen — but only this chat's own claim is cleared, so a share
                    // staged for the DESTINATION while navigating there survives
                    // the previous screen's teardown.
                    //
                    // ...and not on a REBUILD. A fold or a rotate disposes this
                    // composition too, and since `dest` now survives that rebuild the
                    // user lands back on the same chat — with the photo they had
                    // attached silently gone. Leaving the screen is a decision;
                    // unfolding the phone is not.
                    // Nor is going on to somewhere this is behind: leftForGood does it once it is not.
                    if (stillHere() || places.holds(Dest.Chat(id))) return@onDispose
                    vm.clearAttachment(HuginnViewModel.chatDraftKey(id))
                    vm.dropChatIfLeftEmpty(id)
                }
            }
            // A turn boundary — the transcript grew and nothing is in flight — is
            // the moment suggestions are worth generating; same rule as sessions.
            val chatBusy = sending || streamingText != null || activeTool != null ||
                chats.firstOrNull { c -> c.id == id }?.running == true
            LaunchedEffect(chatPage?.nextOffset, chatBusy) {
                vm.maybeSuggestChat(id, chatPage, chatBusy)
            }
            // The Round this chat is the run of, found by the run itself rather
            // than by a field on the chat: it is the same lookup the Rounds list
            // does to open it, so the two cannot disagree about which is which.
            val fromRound = rounds.firstOrNull { it.lastRun?.chatId == id }
            ChatScreen(
                overMessage = overMessage,
                onContinueRound = fromRound
                    ?.takeIf { chatSealed && worthContinuing(it) }
                    ?.let { r -> { vm.continueRound(r) { newId -> vm.openChat(newId); dest = Dest.Chat(newId) } } },
                sealedRun = chatSealed,
                page = chatPage,
                error = chatError,
                messagesGone = chatGone,
                record = chatRecord,
                onRetry = { vm.retryChatTranscript(id) },
                finished = finished,
                streamingText = streamingText,
                activeTool = activeTool,
                sending = sending,
                mode = chatMode,
                model = chatModel,
                effort = chatEffort,
                models = models,
                started = chatStarted || sending,
                justSent = chatSending,
                waking = chatWaking,
                onSetOptions = { m, e -> vm.setChatOptions(id, model = m, effort = e) },
                onMode = { vm.setChatOptions(id, mode = it) },
                fast = chatFast,
                fastSupported = claudeSettingsAvailable == true,
                onFast = { vm.setChatOptions(id, fast = it) },
                onEscalate = if (com.silencelen.huginn.ui.ModelLabels.isLocal(chatModel, models)) ({
                    vm.escalateLocalChat { newId -> vm.openChat(newId); dest = Dest.Chat(newId) }
                }) else null,
                chatId = id,
                onDeletePending = { pid -> vm.deleteChatPending(id, pid) },
                onEditPending = { pid, text -> vm.editChatPending(id, pid, text) },
                onPendingAnswered = { vm.reloadChatTranscript(id) },
                suggestions = suggestions,
                voiceReady = voiceReady,
                onVoicePermission = { voicePermission.launch(Manifest.permission.RECORD_AUDIO) },
                draft = drafts[HuginnViewModel.chatDraftKey(id)].orEmpty(),
                onDraft = { vm.setDraft(HuginnViewModel.chatDraftKey(id), it) },
                onSend = { vm.send(id, it) },
                onCancel = { vm.cancel(id) },
                onCopy = { vm.copy(it) },
                attachments = com.silencelen.huginn.ui.chipsFor(attachments, HuginnViewModel.chatDraftKey(id)),
                onAttach = { vm.attachImages(it, HuginnViewModel.chatDraftKey(id)) },
                onAttachFile = { vm.attachFiles(it, HuginnViewModel.chatDraftKey(id)) },
                onRemoveAttachment = { vm.removeAttachment(it) },
                onPasteImage = { vm.pasteImage(HuginnViewModel.chatDraftKey(id)) },
                pads = if (padsAvailable == true) pads else emptyList(),
                padRefId = padRefs[com.silencelen.huginn.ui.ScratchpadRules.chatRefKey(id)],
                onPadRef = { vm.setPadRef(com.silencelen.huginn.ui.ScratchpadRules.chatRefKey(id), it) },
                quickActions = status?.quickActions,
                // Claude asked for a NEW SESSION from this chat (appd 3.17): the
                // card is answerable here, there being no pane to steer to.
                questions = chatQuestions,
                questionDrafts = questionDrafts,
                queuedDrafts = vm.queuedDrafts,
                onQuestionDraft = { qid, d -> vm.setQuestionDraft(qid, d) },
                onAnswerQuestion = { q, body -> vm.answerChatQuestion(id, q, body) },
                questionNote = chatQuestionNote,
                questionAnswering = chatQuestionAnswering,
                onSelectionAction = { action, text ->
                    vm.runSelectionAction(
                        action = action,
                        selection = text,
                        draftKey = HuginnViewModel.chatDraftKey(id),
                        actions = status?.quickActions,
                        // A new chat inherits THIS chat's mode: "ask in a new chat"
                        // about something an Act run produced is still act-shaped.
                        mode = chatMode,
                        onOpened = { newId -> vm.openChat(newId); dest = Dest.Chat(newId) },
                    )
                },
            )
        }
        val sessionsPane: @Composable (Boolean) -> Unit = { twoPane ->
            // Keep the list live while it is visible.
            LifecycleStartEffect(Unit) {
                vm.startSessionsPolling()
                onStopOrDispose { vm.stopSessionsPolling() }
            }
            val archives by vm.archives.collectAsState()
            val archiveAvailable by vm.archiveAvailable.collectAsState()
            // The tree's own poll rides this screen: which sessions to keep OFF
            // the list is decided from the same rows the Projects list draws, so
            // they must not be a snapshot taken whenever the app last started.
            if (projectDoors.hiding) {
                LifecycleStartEffect(Unit) {
                    vm.startProjectsPolling()
                    onStopOrDispose { vm.stopProjectsPolling() }
                }
            }
            // ⚠ PROJECT SESSIONS ARE NOT ON THIS PAGE (owner rule, 2026-09-19):
            // they live in Projects. With no projects on the daemon the split is a
            // no-op and the list is exactly as it has always been drawn.
            val split = com.silencelen.huginn.ui.ProjectRules.splitByProject(sessions, projects, projectMembers)
            SessionsScreen(
                sessions = split.outside,
                standing = standings[ListStandings.SESSIONS] ?: ListStanding(),
                loading = loading,
                onTryAgain = { vm.refreshAll() },
                onOpenSettings = { dest = Dest.Settings },
                inProjects = split.inProjects.size,
                projectCount = projects.size,
                twoPane = twoPane,
                onOpenProjects = if (projectDoors.sessionsIcon) ({
                    vm.refreshProjects(); dest = Dest.Projects
                }) else null,
                selectedName = if (twoPane) (dest as? Dest.SessionView)?.name else null,
                onOpen = { name -> places.choose(Dest.SessionView(name)) },
                onCreate = { name ->
                    vm.createSession(name) {
                        // Brand new: it opens on Conversation whatever face was
                        // last used elsewhere. See sessionTabOnOpen.
                        sessionTab = sessionTabOnOpen(sessionTab, brandNew = true)
                        dest = Dest.SessionView(it)
                    }
                },
                // With a starting directory (appd 3.17). The dialog stays up on a
                // refusal and shows the daemon's reason; it closes on success.
                recentDirs = recentDirs,
                onLoadRecentDirs = { vm.loadRecentDirs() },
                onCreateIn = { name, cwd, done ->
                    vm.createSession(
                        name, cwd,
                        onCreated = {
                            done(null)
                            sessionTab = sessionTabOnOpen(sessionTab, brandNew = true)
                            dest = Dest.SessionView(it)
                        },
                        onFailed = { done(it) },
                    )
                },
                onKill = { vm.killSession(it) },
                onSoftEnd = { vm.softEndSession(it) },
                onRename = renameSession,
                archives = archives,
                archiveAvailable = archiveAvailable,
                onArchive = { vm.archiveSession(it) },
                // Straight into it. A revive that left you looking at the list
                // would make the whole verb feel like it had not worked, and the
                // NAME has to be the host's answer — the old one is taken when
                // free and numbered when not.
                onRevive = { row -> vm.reviveArchive(row) { name -> dest = Dest.SessionView(name) } },
                onCopyResume = { row -> ArchiveRules.resumeCommandOf(row)?.let { vm.copy(it, "claude --resume") } },
                onDeleteArchive = { vm.deleteArchive(it) },
                // READ it without bringing it back. A child destination, so the
                // list is still one Back away — and no decision was made.
                onViewArchive = { row -> places.choose(Dest.ArchiveTranscript(row.id)) },
            )
        }
        val sessionDetail: @Composable (String) -> Unit = { name ->
            // Outlives the Overview tab, so coming back to it keeps the place.
            val overviewList = key(name) { androidx.compose.foundation.lazy.rememberLazyListState() }
            val overviewOpen = key(name) { rememberSaveable(saver = com.silencelen.huginn.ui.OverviewOpen.Saver) { com.silencelen.huginn.ui.OverviewOpen() } }
            // Tied to the lifecycle, not just to composition: a DisposableEffect
            // does not dispose when the app is merely backgrounded, so polling
            // would keep running — and keep renewing the server-side pane-size
            // lease, pinning an attached laptop at phone geometry indefinitely.
            LifecycleStartEffect(name) {
                // The history first: what the reader opened the session for.
                // The strip and, behind another tab, the map wait for its first
                // answer (SessionLoads).
                vm.startTranscriptPolling(name)
                vm.startScreenPolling(name, cameBack = places.cameBack)
                // The strip's own list. Lifecycle-gated like everything else
                // here: `?all=1` lifts the daemon's recency filter, so this is
                // the one agents call that grows without bound and must not run
                // from a pocket.
                vm.startStreamAgentsPolling(name)
                // The send queue. Lifecycle-gated like the rest, and it only
                // actually asks the daemon while something is waiting — see
                // startTypingPolling.
                vm.startTypingPolling(name)
                // The Overview's map, from the moment the session opens — slow
                // behind the other tabs, fast on its own (OverviewCadence). So the
                // first visit to the tab finds it already drawn.
                vm.startOverviewPolling(name)
                onStopOrDispose {
                    vm.stopOverviewPolling()
                    vm.stopScreenPolling(comesBack = places.holds(Dest.SessionView(name))); vm.clearSuggestions(); vm.refreshSessions()
                    vm.stopTypingPolling()
                    // Every stream handle goes with the session: an offset into
                    // one agent's file means nothing in the next session's.
                    vm.stopStreamPolling()
                }
            }
            // The staged photo is NOT lifecycle work, and it used to hang off the
            // effect above — which fires on ON_STOP, so pocketing the phone or
            // glancing at a notification threw the attachment away mid-message.
            // Tied to composition instead, and skipped when the activity is only
            // being rebuilt. Only this session's own claim, so a share staged for
            // the next destination survives this screen's teardown.
            val stillHere = rememberStillHere()
            DisposableEffect(name) {
                onDispose {
                    if (stillHere() || places.holds(Dest.SessionView(name))) return@onDispose
                    vm.clearAttachment(HuginnViewModel.sessionDraftKey(name))
                }
            }
            // A turn boundary — the transcript grew and the session is idle — is
            // the moment suggestions become worth generating.
            // The TRANSCRIPT's state first, the sessions list only as a fallback.
            //
            // On a folded phone the session detail is rendered ALONE — the
            // sessions pane is not composed, so nothing polls the list and its
            // state freezes at whatever it held when the reader left it. The
            // transcript IS polled here, and carries the same hook state, so it
            // is the live source in exactly the case the list is stale. Frozen,
            // this drove the wrong composer control (send instead of interrupt,
            // or a Stop button on a finished session) and mis-timed suggestions.
            val sessionWorking = (transcript?.state
                ?: sessions.firstOrNull { s -> s.name == name }?.state) == "running"
            LaunchedEffect(transcript?.nextOffset, sessionWorking) {
                vm.maybeSuggest(name, transcript, sessionWorking)
            }
            // ⚠ The map behind the other tabs waits for this (12-05): the frame
            // after the conversation's first answer, a page or the sentence in its
            // place, was drawn (SessionLoads.awaitOpened). Said for later pages
            // too, so a reopen whose blank frame was never composed is still
            // heard; only the first answer of each open counts. Keyed on the
            // open too: back from the background, a first answer EQUAL to the one
            // already shown (a data class) changes no other key.
            val transcriptOpen by vm.transcriptOpens.collectAsState()
            LaunchedEffect(name, transcriptOpen, transcript, transcriptError) {
                if (transcript != null || transcriptError != null) {
                    androidx.compose.runtime.withFrameNanos { }
                    vm.conversationDrawn(name)
                }
            }
            SessionScreen(
                name = name,
                overMessage = overMessage,
                transcript = transcript,
                // The daemon's clock, not the phone's: the rows' timestamps are
                // the host's, and a phone minutes out would empty the strip in
                // the middle of a live fan-out. Zero when the transcript has not
                // said, which the picker reads as "no clock, trust the flags".
                streamItems = remember(
                    streamAgents,
                    transcript?.lastActivityTs,
                    selectedStream,
                    streamsExpanded,
                ) {
                    vm.streamItems(transcript?.lastActivityTs?.takeIf { it > 0 } ?: 0L)
                },
                streamsExpanded = streamsExpanded,
                onToggleStreamsExpanded = { vm.toggleStreamsExpanded() },
                selectedStream = selectedStream,
                onSelectStream = { vm.selectStream(name, it) },
                agentPage = agentPage,
                agentHistoryLoad = agentHistoryLoad,
                onLoadEarlierAgent = { retry -> vm.loadEarlierAgent(name, retry) },
                agentDetachedAt = agentDetachedAt,
                agentHistoryLater = agentHistoryLater,
                onLoadLaterAgent = { retry -> vm.loadLaterAgent(name, retry) },
                onAgentReading = vm::setAgentReading,
                onAgentBackToLatest = vm::agentBackToLatest,
                streamsSupported = streamsSupported,
                streamNote = streamNote,
                // The session's OWN row from the list, so the marks describe this
                // session rather than the host's worst window.
                sessionHeadroom = sessions.firstOrNull { s -> s.name == name }?.headroom,
                headroom = headroomPill,
                nowMs = nowMs,
                onAutoResume = { vm.setSessionAutoResume(name, it) },
                transcriptError = transcriptError,
                screen = screen,
                polledQueue = rememberPolledQueue(screenState),
                scrollback = scrollback,
                loadingScrollback = loadingScrollback,
                onLoadScrollback = { vm.loadScrollback(name) },
                tab = sessionTab,
                onTab = { sessionTab = it },
                fontScale = fontScale,
                onFontScale = { vm.setFontScale(it) },
                onGeometry = { c, r -> vm.setGeometry(c, r) },
                models = models,
                draft = drafts[HuginnViewModel.sessionDraftKey(name)].orEmpty(),
                onDraft = { vm.setDraft(HuginnViewModel.sessionDraftKey(name), it) },
                onSendText = { text, enter -> vm.sendText(name, text, enter) },
                onSendAtScreen = { text, enter -> vm.sendText(name, text, enter, atScreen = true) },
                onSendKeys = { vm.sendKeys(name, it) },
                onAnswerQuestion = { q, body -> vm.answerQuestion(name, q, body) },
                questionEnd = vm.questionEnds.collectAsState().value[name]?.end,
                answeringQuestion = name in vm.questionsAnswering.collectAsState().value,
                onCloseEnd = { vm.closeQuestionEnd(name) },
                wholePlan = { vm.wholePlan(name, it) },
                onChangeHeld = { qid, text, was -> vm.changeHeld(name, qid, text, was) },
                onHeldText = { vm.heldText(name, it) },
                questionDrafts = questionDrafts,
                queuedDrafts = vm.queuedDrafts,
                onQuestionDraft = { id, d -> vm.setQuestionDraft(id, d) },
                agentRequests = agentRequests,
                agentRequestNotes = agentRequestNotes,
                agentRequestAnswering = agentRequestAnswering,
                onAnswerAgentRequest = { r, allow -> vm.answerAgentRequest(name, r, allow) },
                onLive = { vm.sendLive(name, it) },
                // Live typing is what entitles this phone to reshape the owner's
                // tmux window; leaving it hands the window straight back.
                onLiveMode = { vm.setLiveView(it) },
                onScreenTab = { vm.screenTabShown(it) },
                suggestions = suggestions,
                micGranted = voiceReady,
                onRequestMic = { voicePermission.launch(Manifest.permission.RECORD_AUDIO) },
                quickActions = status?.quickActions,
                onSelectionAction = { action, text ->
                    vm.runSelectionAction(
                        action = action,
                        selection = text,
                        draftKey = HuginnViewModel.sessionDraftKey(name),
                        actions = status?.quickActions,
                        onOpened = { newId -> vm.openChat(newId); dest = Dest.Chat(newId) },
                    )
                },
                queueNote = com.silencelen.huginn.ui.SendQueue.note(typing[name]),
                draftNotice = draftNotices[name],
                onDismissDraftNotice = { vm.dismissDraftNotice(name) },
                wrapUpNotice = wrapUpNotices[name],
                onDismissWrapUpNotice = { vm.dismissWrapUpNotice(name) },
                onForceResize = { vm.forceFit() },
                onInterrupt = { vm.interruptSession(name) },
                working = sessionWorking,
                attachments = com.silencelen.huginn.ui.chipsFor(attachments, HuginnViewModel.sessionDraftKey(name)),
                onAttach = { vm.attachImages(it, HuginnViewModel.sessionDraftKey(name)) },
                onAttachFile = { vm.attachFiles(it, HuginnViewModel.sessionDraftKey(name)) },
                onRemoveAttachment = { vm.removeAttachment(it) },
                onPasteImage = { vm.pasteImage(HuginnViewModel.sessionDraftKey(name)) },
                onCopy = { vm.copy(it) },
                onDeleteQueued = { qid -> vm.deleteQueued(name, qid) },
                onEditQueued = { qid, text -> vm.editQueued(name, qid, text) },
                onTakeBack = vm::takenBack,
                onDismissSide = { id -> vm.dismissSide(name, id) },
                // The card behind the context meter reads through the view model,
                // so `:ui` holds no client; fast mode is queued like /compact.
                contextSource = remember(name) {
                    com.silencelen.huginn.ui.ContextSource(
                        load = { vm.sessionContext(name) },
                        refresh = { vm.refreshSessionContext(name) },
                    )
                },
                onFast = { vm.setSessionFast(name, it) },
                fastAsked = fastAsked[name],
                onFastSettled = { vm.settleFast(name) },
                hasEarlier = hasEarlier,
                historyLoad = historyLoad,
                onLoadEarlier = { retry -> vm.loadEarlierTranscript(name, retry) },
                historyStays = historyStays,
                historyReveal = historyReveal,
                onHistoryRevealed = vm::historyRevealed,
                historyMissed = historyMissed,
                onHistoryNotShown = vm::historyNotShown,
                personIndex = personIndex,
                historyDetachedAt = historyDetachedAt,
                onJumpTo = { at -> vm.loadTranscriptUntil(name, at) },
                onReading = vm::setTranscriptReading,
                onBackToLatest = vm::transcriptBackToLatest,
                historyLater = historyLater,
                onLoadLater = { retry -> vm.loadLaterTranscript(name, retry) },
                pads = if (padsAvailable == true) pads else emptyList(),
                padRefId = padRefs[com.silencelen.huginn.ui.ScratchpadRules.sessionRefKey(name)],
                onPadRef = { vm.setPadRef(com.silencelen.huginn.ui.ScratchpadRules.sessionRefKey(name), it) },
                overviewPane = {
                    // Started and stopped by the TAB's own existence: the map is a
                    // whole-transcript walk on the host, so it must not be polled
                    // from behind the conversation. Lifecycle-gated like every
                    // other poll here — a DisposableEffect alone keeps running
                    // while the phone is in a pocket.
                    // The tab only sets the PACE now: the loop belongs to the session
                    // (started above, with the transcript) and arriving here is an
                    // immediate refresh of what it already has (owner, 10-01).
                    LifecycleStartEffect(name) {
                        vm.refreshPlan()
                        vm.overviewTabShown(true)
                        onStopOrDispose { vm.overviewTabShown(false) }
                    }
                    // Goals and notes are where the keyboard comes, so the list ends above it, with room for the line under them.
                    com.silencelen.huginn.ui.RoomBelowFocused {
                        Box(Modifier.fillMaxSize().keyboardPadding()) {
                            SessionOverviewView(
                                // ⚠ THE LAST CARD USED TO SIT UNDER THE SYSTEM BAR. The
                                // Conversation and Screen faces both end in a composer
                                // that pays the inset; this one ends in a list and paid
                                // nothing. See ui/Insets.kt.
                                modifier = Modifier.systemNavPadding(),
                                overview = overview,
                                graph = sessionGraph,
                                plan = plan,
                                nowMs = nowMs,
                                goals = metaGoals,
                                notes = metaNotes,
                                saveState = metaSaveState,
                                density = overviewDensity,
                                listState = overviewList,
                                unfolded = overviewOpen,
                                onGoals = { vm.metaSaver.setGoals(it) },
                                onNotes = { vm.metaSaver.setNotes(it) },
                                onDensity = { overviewDensity = it },
                                unavailable = if (overview == null && sessionGraph == null) mapStanding.note else null,
                                standing = mapStanding,
                                olderServer = mapOlder,
                                layout = mapLayout,
                                session = sessions.firstOrNull { it.name == name },
                                note = metaNote,
                                onDismissNote = { vm.metaSaver.clearNote() },
                                // The waiting update: one quiet line here, nothing on the list.
                                runtime = sessions.firstOrNull { it.name == name }?.runtime,
                                onRestartNow = {
                                    val row = sessions.firstOrNull { it.name == name }
                                    if (com.silencelen.huginn.ui.SessionRestart.needsConfirm(row)) restartTarget = name
                                    else vm.restartSession(name)
                                },
                            )
                        }
                    }
                },
            )
        }
        val statusPane: @Composable () -> Unit = {
            DisposableEffect(Unit) {
                vm.refreshPlan()
                vm.refreshUsage()
                onDispose { vm.stopUsagePolling() }
            }
            // The registry is polled only while an apps surface is on screen.
            // The PROBE is the host's and memoised there; this is just how often
            // its verdict is collected.
            if (appDoors.statusCard) {
                LifecycleStartEffect(Unit) {
                    vm.startAppsPolling()
                    onStopOrDispose { vm.stopAppsPolling() }
                }
            }
            StatusScreen(
                status = status,
                error = statusError,
                sessions = sessions.size,
                chatsRunning = chats.count { it.running },
                plan = plan,
                usage = usage,
                // Owner decision 48: apps are a card on Status, not a tab.
                apps = if (appDoors.statusCard) appList.apps else emptyList(),
                retrofitApplied = appList.retrofitApplied,
                onOpenApp = { a -> openApp(context, a, vm) },
                onSeeAllApps = if (appDoors.fullPage) ({ dest = Dest.Apps }) else null,
                nowMs = nowMs,
            )
        }
        val projectsPane: @Composable () -> Unit = {
            LifecycleStartEffect(Unit) {
                vm.startProjectsPolling()
                onStopOrDispose { vm.stopProjectsPolling() }
            }
            com.silencelen.huginn.ui.ProjectsScreen(
                projects = projects,
                members = projectMembers,
                nowMs = nowMs,
                onOpenProject = { row -> vm.openProject(row.id); places.choose(Dest.Project(row.id)) },
                // Never into a session that is gone (ProjectRules.opensSession).
                onOpenMember = { live -> if (com.silencelen.huginn.ui.ProjectRules.opensSession(live)) dest = Dest.SessionView(live.name) },
                // The fold lives in the view model: the list poll re-fetches the
                // members of every open row each tick, so the header and the
                // rows under it are read at the same moment.
                expanded = projectsExpanded,
                onToggle = { id -> vm.toggleProject(id) },
                // ⚠ D-8. Winding a cluster down lived only behind the dashboard's
                // top-bar menu — two taps in, and inside the project. The row gets
                // the same door; the dialog is the one this screen already raises.
                onEndProject = { row -> endProjectTarget = row.id },
                // A member row shows how long since its session last did anything, as a
                // session row does: from the session list already collected above, by tmux
                // name. No poll or fetch of its own.
                memberActivityAt = { m ->
                    com.silencelen.huginn.ui.ProjectRules.sessionActivity(m, sessions.firstOrNull { it.name == m.name })
                },
                creating = projectBusy,
                refusal = projectRefusal,
                onDismissSheet = { vm.clearProjectRefusal() },
                // Left to the host: the daemon's WORKDIR is the default when no
                // directory is typed, and a client that guessed one would be
                // proposing a folder it has never seen.
                defaultCwd = null,
                projectsDir = projectsDir,
                onCreate = { name, kind, brief, cwd ->
                    // Straight into the lead it just launched: creating a project
                    // and then being left on a list of projects is the moment the
                    // whole verb reads as not having worked.
                    vm.createProject(name, kind, brief, cwd) { made ->
                        dest = Dest.Project(made.id)
                        vm.openProject(made.id)
                    }
                },
            )
        }
        val projectPane: @Composable (String) -> Unit = { id ->
            LifecycleStartEffect(id) {
                vm.openProject(id)
                vm.startDashboardPolling(id)
                onStopOrDispose { vm.stopDashboardPolling() }
            }
            com.silencelen.huginn.ui.ProjectDashboardScreen(
                detail = projectDetail?.takeIf { it.project.id == id },
                dashboard = projectDashboard,
                nowMs = nowMs,
                busy = projectBusy,
                refusal = projectRefusal,
                onOpenMember = { m -> if (com.silencelen.huginn.ui.ProjectRules.opensSession(m)) dest = Dest.SessionView(m.name) },
                // Adopt and drop. Both are edits to the RECORD: nothing is
                // launched and nothing is ended — see ProjectMemberActions.
                membership = remember(id, sessions, projectBusy, projectRefusal) {
                    com.silencelen.huginn.ui.ProjectMemberActions(
                        liveSessions = sessions.map { it.name },
                        onAdopt = { role, name -> vm.adoptMember(id, role, name) },
                        onDrop = { m -> vm.dropMember(id, m.role) },
                        busy = projectBusy,
                        refusal = projectRefusal,
                        clearRefusal = { vm.clearProjectRefusal() },
                        // Add, re-role and "ask to wrap up" reach the sessions
                        // (appd 3.17) — spawn, a typed task, the soft-end.
                        onAddMember = { role, description, model, effort, cwd ->
                            vm.addMember(id, role, description, model, effort, cwd)
                        },
                        onRerole = { m, description -> vm.reroleMember(id, m.role, description) },
                        onEnd = { m -> vm.endMember(id, m.role) },
                    )
                },
                // The lead's ROSTER CHANGE, from whichever row is NEWER by rev —
                // the detail's or the list's. The detail's used to win whenever
                // it existed, so Refresh (which re-reads the list) could not
                // bring up a change that landed after the page opened.
                pendingChange = com.silencelen.huginn.notify.ProjectPushes
                    .openRow(projectDetail, projects, id)?.pendingChange,
                onApproveChange = { rev, token -> vm.approveChange(id, rev, token) },
                onDeclineChange = { token -> vm.declineChange(id, token) },
                onSpawn = { rev -> vm.spawnProject(id, rev) },
                onDiscard = { vm.discardProposal(id) },
                onSaveManifest = { m ->
                    val rev = projectDetail?.project?.takeIf { it.id == id }?.rev ?: 0
                    vm.saveProjectManifest(id, rev, m)
                },
            )
        }
        /**
         * ONE ARCHIVED CONVERSATION, READ ONLY.
         *
         * ⚠⚠ NO COMPOSER, AND THE SHELL IS WHERE THAT IS DECIDED. The session
         * destination next door builds a `SessionScreen` with a composer, a send
         * queue, a Screen tab and a menu of verbs; all of them address a tmux
         * session BY NAME, and an archive's session is gone — the name it had is
         * reused on this host within hours. So this draws
         * [com.silencelen.huginn.ui.ArchivedTranscriptView] and nothing else.
         * `ArchivedTranscriptViewTest` greps this branch for exactly that.
         *
         * Reviving stays on the archived row, beside the warning about a
         * transcript Claude Code may have swept — one place, one decision.
         */
        val archiveTranscriptPane: @Composable (String) -> Unit = { id ->
            val row = archiveRows.firstOrNull { it.id == id }
            // Its row may come later than the screen: after a cold start the list is still to be read.
            LifecycleStartEffect(id, row != null) {
                if (row != null) vm.openArchiveTranscript(row)
                onStopOrDispose { }
            }
            val read = archiveRead?.takeIf { it.id == id }
            val waits = if (read == null) row == null else read.failed
            LifecycleStartEffect(id, waits) {
                if (waits) vm.startArchiveWait(id)
                onStopOrDispose { if (waits) vm.stopArchiveWait() }
            }
            com.silencelen.huginn.ui.ArchivedTranscriptView(
                // A pushed destination with no composer and no bar under it, so
                // the inset is the shell's to pay — the last line of an archived
                // conversation was ending under the system navigation. The
                // view's HORIZONTAL gutters are `:ui`'s own business and are
                // left to the shared batch (P-10).
                modifier = Modifier.systemNavPadding(),
                events = read?.page?.events.orEmpty(),
                title = read?.title ?: row?.let { com.silencelen.huginn.ui.ArchiveRules.label(it) },
                truncated = read?.page?.transcriptTruncated == true,
                onCopy = { vm.copy(it) },
                // While the read is in flight there is nothing to say yet — an
                // empty list under a title reads as "loading" far better than a
                // sentence that will be replaced a moment later.
                loading = read?.loading ?: true,
                note = if (read == null) archiveError.takeIf { row == null } else read.note,
            )
        }

        val appsPane: @Composable () -> Unit = {
            LifecycleStartEffect(Unit) {
                vm.startAppsPolling()
                onStopOrDispose { vm.stopAppsPolling() }
            }
            com.silencelen.huginn.ui.AppsScreen(
                apps = appList.apps,
                kinds = com.silencelen.huginn.ui.AppRules.kindChoices(appList),
                retrofitApplied = appList.retrofitApplied,
                note = com.silencelen.huginn.ui.AppRules.pageNote(appList, appsRouteNotice),
                nowMs = nowMs,
                onOpen = { a -> openApp(context, a, vm) },
                onProbe = { a -> vm.probeApp(a.id) },
                // COPY AND NOTHING ELSE. The lines rebind a unit on the host and
                // sometimes add firewall lines on pve1; this app runs
                // neither, ever.
                onCopyFix = { text -> vm.copy(text, "the fix") },
                onForgetRoute = { addr -> vm.forgetRoute(addr) },
                addAnswer = appAdd,
                onAdd = { form -> vm.addApp(form) },
                onAddSettled = { vm.clearAppAdd() },
                onSave = { id, version, form -> vm.saveApp(id, version, form) },
                onDelete = { a -> vm.deleteApp(a.id) },
            )
        }
        val roundEditPane: @Composable (String?) -> Unit = { id ->
            RoundEditScreen(
                id = id,
                // Looked up from the live list rather than carried in the
                // destination, so a Round edited here is the one the poll is
                // holding — a stale copy in a nav argument would silently write
                // back whatever it was when the screen opened.
                existing = id?.let { rid -> rounds.firstOrNull { it.id == rid } },
                devices = devices,
                deviceTz = vm.deviceZone(),
                onCreate = { d, cb -> vm.createRound(d, cb) },
                onSave = { rid, d, cb -> vm.saveRound(rid, d, cb) },
                onDelete = { rid, cb -> vm.deleteRound(rid, cb) },
                onPolish = { d, f, cb -> vm.polishRound(d, f, cb) },
                onDone = { places.gone(Dest.RoundEdit(id)) },
            )
        }
        // The pages themselves. Polled only while one of these two is on screen —
        // a page changes when a person types into it, and nobody is typing into it
        // from a screen that is not showing it.
        val scratchpadsPane: @Composable () -> Unit = {
            LifecycleStartEffect(Unit) {
                vm.startScratchpadsPolling(PAD_WATCH_LIST)
                onStopOrDispose { vm.stopScratchpadsPolling(PAD_WATCH_LIST) }
            }
            ScratchpadListView(
                modifier = Modifier.systemNavPadding(),
                pads = pads,
                selectedId = null,
                nowMs = nowMs,
                onOpen = { p -> vm.openScratchpad(p.id); places.choose(Dest.Scratchpad(p.id)) },
                onCreate = { name -> vm.createScratchpad(name) { id -> dest = Dest.Scratchpad(id) } },
                onDelete = { p -> vm.deleteScratchpad(p.id) },
            )
        }
        val scratchpadPane: @Composable (String) -> Unit = { id ->
            // Fetched on open, not polled: a poll that replaced the text under a
            // cursor would be an editor that types back at you.
            LaunchedEffect(id) { if (openPad?.id != id) vm.openScratchpad(id) }
            // The scope that writes is the view model's, so leaving the screen is
            // exactly when the flush has to run and exactly when a composition
            // scope would already be gone.
            DisposableEffect(id) { onDispose { vm.padSaver.flush() } }
            // NAMED, because on a wide screen the list is on the same screen and
            // watching the same poll: an unnamed stop from this pane took the
            // list's poll down with it, and the list then sat frozen with nothing
            // on screen looking wrong. See HuginnViewModel.padWatchers.
            LifecycleStartEffect(Unit) {
                vm.startScratchpadsPolling(PAD_WATCH_EDITOR)
                onStopOrDispose { vm.stopScratchpadsPolling(PAD_WATCH_EDITOR) }
            }
            ScratchpadEditorView(
                // The one pane that handled no insets: the root Scaffold passes
                // none through (contentWindowInsets zero, every screen pays its
                // own), so the editor sat under the keyboard with the caret out
                // of sight. Same modifier every other screen uses; the wide
                // layout reuses this lambda, so it is covered too.
                modifier = Modifier.imeAndSystemNavPadding(),
                pad = openPad?.takeIf { it.id == id },
                pads = pads,
                state = padSaveState,
                note = padNote,
                onEdit = { places.arrived(); vm.padSaver.set(it) },
                onSwitch = { p -> vm.openScratchpad(p.id); places.instead(Dest.Scratchpad(p.id)) },
                onDismissNote = { vm.padSaver.clearNote() },
                // Absent on an empty page rather than present and inert: there
                // is nothing to send, and a button that does nothing when pressed
                // reads as broken.
                onSendElsewhere = openPad?.content?.takeIf { it.isNotBlank() }
                    ?.let { text -> { pendingPadText = text } },
                onRename = { name -> vm.renameScratchpad(id, name) },
                images = remember(vm) {
                    com.silencelen.huginn.ui.NoteImageSlot(
                        uploads = vm.noteUploads,
                        attachButton = {
                            com.silencelen.huginn.ui.NoteAttachButton(
                                onPick = { vm.attachToNote(it) },
                                onPasteImage = { vm.pasteImageIntoNote() },
                            )
                        },
                    )
                },
            )
        }
        val storagePane: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize().systemNavPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                com.silencelen.huginn.ui.ServerStoragePage(
                    controller = vm.cleanup,
                    nowMs = nowMs,
                    onReview = {
                        vm.reviewStorage { made ->
                            tab = 1
                            sessionTab = sessionTabOnOpen(sessionTab, brandNew = true)
                            dest = Dest.SessionView(made)
                        }
                    },
                )
            }
        }

        val devicesPane: @Composable () -> Unit = {
            DevicesScreen(
                devices = devices,
                standing = standings[ListStandings.DEVICES] ?: ListStanding(),
                loading = loading,
                onTryAgain = { vm.refreshAll() },
                onStart = { d, mode ->
                    // Straight into the chat it just made: starting work on a
                    // machine and then being left on a list of machines is the
                    // moment the feature reads as not having worked.
                    vm.newChat(mode, host = d.id) { id -> vm.openChat(id); dest = Dest.Chat(id) }
                },
                onForget = { vm.forgetDevice(it.id) },
                onOpenSettings = { dest = Dest.SettingsSection("host") },
                onStartPolling = { vm.startDevicesPolling() },
                onStopPolling = { vm.stopDevicesPolling() },
            )
        }
        // ONE lambda for the list and for a drawer: the frame decides which of
        // them is on screen, and on a wide display it draws both.
        val settingsPane: @Composable (String?) -> Unit = { section ->
            // Re-asked while Settings is on screen, as the desktop does on its
            // poll: the Claude-settings row is written from any app, so what this
            // page shows must not be a memory of the last time it was read.
            LifecycleStartEffect(Unit) {
                vm.startClaudeSettingsPolling()
                onStopOrDispose { vm.stopClaudeSettingsPolling() }
            }
            SettingsPhoneScreen(
                vm = vm,
                may = may,
                section = section,
                onSelectCategory = { id ->
                    if (id == null) places.up(Dest.Settings) else places.choose(Dest.SettingsSection(id))
                },
                query = settingsQuery,
                onQuery = { settingsQuery = it },
                twoPane = wide,
                nowMs = nowMs,
                appVersion = vm.installedVersion,
                appdVersion = status?.appdVersion,
                appLockAvailable = remember { AppLock.canLock(context) },
                notificationsAllowed = notificationsAllowed,
                onOpenFleet = { vm.refreshDevices(); dest = Dest.Devices },
                // The second door into Projects, and the reason the bottom bar
                // stays at four. Null against a daemon with no projects route:
                // a Settings row whose only outcome is a 404 is worse than none.
                onOpenProjects = if (projectDoors.settingsRow) ({
                    vm.refreshProjects(); tab = 1; dest = Dest.Projects
                }) else null,
                projectCount = projects.size,
                // The second door into Apps (the first is the card on Status).
                // Null against a daemon that answers 404 at BOTH names.
                onOpenStorage = { dest = Dest.ServerStorage },
                onOpenApps = if (appDoors.settingsRow) ({
                    vm.refreshApps(); tab = 2; dest = Dest.Apps
                }) else null,
                appCount = appList.apps.size,
                // Straight to the whole picture, the same place the headroom pill
                // goes: a number you cannot ask "of what, and until when" is a
                // worse version of not saying anything.
                onOpenStatus = { tab = 2; dest = Dest.Status },
                onLockNow = onLockNow,
                onRequestNotifications = requestNotifications,
                onOpenSystemNotificationSettings = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                },
                // http(s) only: false for anything else, and the editor then
                // shows the address instead of opening it.
                openLink = { url -> openWebLink(context, url) },
                onRunSetup = { setupOpen = "rerun" },
            )
        }

        // Whether a Material `NavigationBar` is under the body — which decides
        // who owes the bottom system inset. Hoisted out of the `bottomBar` slot
        // because the BODY has to know it too: see the consume below.
        val barShown = !isChild && !wide

        Scaffold(
            topBar = {
                Column {
                val high = remember { com.silencelen.huginn.ui.BarHeight() }
                TopAppBar(
                    expandedHeight = high.high(TopAppBarDefaults.TopAppBarExpandedHeight),
                    title = {
                        Column(Modifier.growingBar(high)) {
                            if (dest is Dest.Garden) GardenTitle(visit) else Text(
                                title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontFamily = if (dest is Dest.SessionView && transcript?.title == null) com.silencelen.huginn.ui.theme.LocalMonoStyle.current.fontFamily else null,
                            )
                            if (dest is Dest.SessionView) SessionSubtitle(transcript, screen)
                        }
                    },
                    navigationIcon = {
                        val back: (() -> Unit)? = when {
                            dest is Dest.Garden && visit.house != null -> visit::leave
                            places.canGoBack -> places::back
                            else -> null
                        }
                        back?.let { go ->
                            IconButton(onClick = go) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        }
                    },
                    actions = {
                        // ⚠ NO HEADROOM PILL HERE (owner decision 29, 2026-09-15).
                        //
                        // It used to be first and on every screen, and it cost the
                        // TITLE its width: "Usage & headr…", "Appearance & …" and a
                        // session called "Main documentation…" all truncated to make
                        // room for "Fable 47% · resets 5d" — a reading that is
                        // already on the Status page in full and already under the
                        // Status icon as a 2px fill. Two surfaces said it; the third
                        // was taking the one thing the bar exists to say.
                        //
                        // The chip composable is gone from `:ui` (owner decision 29);
                        // TopBarTitleTest keeps this file from growing one back.
                        if (dest !is Dest.Chat && dest !is Dest.SessionView) {
                            IconButton(onClick = { vm.refreshAll(); if (inGarden) vm.buddy.garden.look() }) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                            }
                        }
                        if (dest !is Dest.Settings && dest !is Dest.SettingsSection &&
                            dest !is Dest.Chat && dest !is Dest.SessionView &&
                            dest !is Dest.Project
                        ) {
                            IconButton(onClick = { dest = Dest.Settings }) {
                                Icon(Icons.Filled.Settings, contentDescription = "Settings")
                            }
                        }
                        // The way into the pages, offered from the four places a
                        // person is when they want one: either list, and either
                        // kind of conversation. Hidden entirely against a daemon
                        // that has no scratchpads — see scratchpadsAvailable.
                        if (padsAvailable == true &&
                            (dest is Dest.Chats || dest is Dest.Sessions ||
                                dest is Dest.Chat || dest is Dest.SessionView)
                        ) {
                            IconButton(onClick = { vm.refreshScratchpads(); dest = Dest.Scratchpads }) {
                                Icon(Icons.Outlined.EditNote, contentDescription = "Pages")
                            }
                        }
                        // The slot the settings gear vacated: controls for the thing
                        // being looked at, not for the app.
                        // ⚠ AND ON A PROJECT. The project page offered "Add
                        // member" and nothing else — no overflow menu, no row
                        // menu on the list, no per-member action — so a project
                        // started on the phone stranded its sessions: they had to
                        // be found one at a time in the Sessions list and ended
                        // there. The verbs the desktop keeps on its row menu
                        // belong in the slot this phone already has for
                        // "controls for the thing being looked at".
                        if (dest is Dest.SessionView || dest is Dest.Chat || dest is Dest.Project) {
                            Box {
                                IconButton(onClick = { surfaceMenu = true }) {
                                    Icon(Icons.Filled.MoreVert, contentDescription = "Actions")
                                }
                                // SNAPSHOT ON OPEN. Read live, a URL scrolling on or
                                // off the pane inserts or removes the FIRST item
                                // while the menu is open — shifting every item below
                                // it by a row, so a tap aimed at "Wrap up" lands on
                                // "Kill session".
                                val links = remember(surfaceMenu) {
                                    if (dest is Dest.SessionView) linksOn(vm.screen.value) else emptyList()
                                }
                                HouseMenu(
                                    expanded = surfaceMenu,
                                    onDismiss = { surfaceMenu = false },
                                    items = when (val d = dest) {
                                        is Dest.SessionView -> buildList {
                                            // Getting text back OUT of the pane, which until now
                                            // could be read and nothing else. Links first and only
                                            // when there are some: a wrapped URL is the case a
                                            // person cannot solve any other way — they cannot
                                            // retype 450 characters, and selecting it would hand
                                            // back the rows the terminal broke it into.
                                            if (links.size == 1) {
                                                add(HouseMenuItem("Copy link") { vm.copy(links[0], "link") })
                                            } else if (links.size > 1) {
                                                add(HouseMenuItem("Copy ${links.size} links") { vm.copy(links.joinToString("\n"), "links") })
                                            }
                                            add(HouseMenuItem("Copy screen") { vm.copy(screenText(vm.screen.value), "screen") })
                                            add(HouseMenuItem("Rename session") { renameTarget = d.name })
                                            add(HouseMenuItem("Fit the screen to this phone") { vm.forceFit() })
                                            add(HouseMenuItem("Interrupt (Esc)") { vm.interruptSession(d.name) })
                                            add(HouseMenuItem("Compact context") { vm.compactSession(d.name) })
                                            // This phone's screen, shared with the session at the person's own tap:
                                            // notifications first (the Stop lives there), then Android's own dialog,
                                            // then the start, like a card's Accept (PhoneShares.startOwn).
                                            if (sharesSupported) add(HouseMenuItem("Share screen") { com.silencelen.huginn.share.ShareRuntime.get(ctx).startOwn(d.name) })
                                            // Restart to pick up what a launch loads (appd 3.19).
                                            // Offered only on a row the daemon has stamped with
                                            // a runtime cell — an older daemon has no route — and
                                            // asked about once when a terminal is attached, since
                                            // that is the one hold `force` may skip.
                                            val row = sessions.firstOrNull { it.name == d.name }
                                            if (com.silencelen.huginn.ui.SessionRestart.offered(row)) {
                                                add(HouseMenuItem(com.silencelen.huginn.ui.SessionRestart.MENU_LABEL) {
                                                    if (com.silencelen.huginn.ui.SessionRestart.needsConfirm(row)) restartTarget = d.name
                                                    else vm.restartSession(d.name)
                                                })
                                            }
                                            // The pair, in the two tones — same words and
                                            // same token as the session list's row menu and
                                            // the desktop's right-click. See EndVerbs.
                                            add(HouseMenuItem(EndVerbs.soft(1), tone = VerbTone.SOFT) { softEndTarget = d.name })
                                            add(HouseMenuItem(EndVerbs.hard(1), tone = VerbTone.DESTRUCTIVE) { killTarget = d.name })
                                        }
                                        // ONE VERB, and it is the one with no other
                                        // door. Open-a-member is the row itself and
                                        // drop-a-member is inside the member's own
                                        // disclosure; ending the cluster had nowhere.
                                        is Dest.Project -> listOf(
                                            HouseMenuItem("End project…", icon = Icons.Filled.Delete, tone = VerbTone.DESTRUCTIVE) {
                                                endProjectTarget = d.id
                                            },
                                        )
                                        is Dest.Chat -> listOf(
                                            HouseMenuItem("Rename chat") {
                                                renameChatTarget = d.id
                                                renameText = chatTitle ?: ""
                                            },
                                            HouseMenuItem("Delete chat…", tone = VerbTone.DESTRUCTIVE) { deleteChatTarget = ChatToDelete(d.id, chatTitle) },
                                        )
                                        else -> emptyList()
                                    },
                                )
                            }
                        }
                    },
                )
                // Scaffold gives both their height: the page begins below them.
                val notSent by vm.notSent.all.collectAsState()
                notSent.firstOrNull()?.let { one ->
                    com.silencelen.huginn.ui.NotSentStrip(one, onCopy = { vm.readNotSent(one) { runCatching { vm.copy(it) }.isSuccess } }, onDismiss = { vm.readNotSent(one) })
                }
                }
            },
            bottomBar = {
                if (barShown) {
                    val names = listOfNotNull("Chats", "Sessions", "Rounds", "Status", GardenWords.TITLE.takeIf { gardenTab })
                    NavigationBar {
                        NavigationBarItem(
                            colors = huginnNavColors(),
                            selected = section == 0,
                            onClick = { onTab(0) },
                            icon = { Icon(if (section == 0) Icons.AutoMirrored.Filled.Chat else Icons.AutoMirrored.Outlined.Chat, contentDescription = null) },
                            label = { TabName("Chats", names) },
                        )
                        NavigationBarItem(
                            colors = huginnNavColors(),
                            selected = section == 1,
                            onClick = { onTab(1) },
                            icon = { Icon(if (section == 1) Icons.Filled.Terminal else Icons.Outlined.Terminal, contentDescription = null) },
                            label = { TabName("Sessions", names) },
                        )
                        NavigationBarItem(
                            colors = huginnNavColors(),
                            selected = section == 3,
                            onClick = { onTab(3) },
                            icon = { Icon(if (section == 3) Icons.Filled.Schedule else Icons.Outlined.Schedule, contentDescription = null) },
                            label = { TabName("Rounds", names) },
                        )
                        NavigationBarItem(
                            colors = huginnNavColors(),
                            selected = section == 2,
                            onClick = { onTab(2) },
                            icon = { StatusIcon(sessionUsage) },
                            label = { TabName("Status", names) },
                        )
                        if (gardenTab) NavigationBarItem(
                            colors = huginnNavColors(),
                            selected = section == GARDEN_TAB,
                            onClick = { onTab(GARDEN_TAB) },
                            icon = { Icon(if (section == GARDEN_TAB) Icons.Filled.Nature else Icons.Outlined.Nature, contentDescription = null) },
                            label = { TabName(GardenWords.TITLE, names) },
                        )
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar, Modifier.noticePadding(overTabs = barShown)) },
            // Zero, deliberately: Scaffold's default contentWindowInsets ALSO
            // reserves the navigation-bar height, and every composer already
            // pays the navigation inset itself — the two stacked into a
            // doubled band of dead space under the entry bubble (tallest on
            // 3-button One UI, where the bar is a real 48dp inset). One owner
            // per inset; the body below says which owner, once, by consuming
            // what the bars have already eaten. See ui/Insets.kt.
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        ) { pad ->
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(pad)
                    // ⚠ THE SIDE BAR IS THE FRAME'S TO PAY. Held sideways this
                    // phone moves the system navigation to an EDGE, and nothing
                    // under here was paying for it: the conversation ran to
                    // x=2483 of 2520 with the ends of its lines under the
                    // back/home/recents strip. Paid once, and CONSUMED by the
                    // same call, so no pane has to know which way the phone is
                    // being held.
                    .windowInsetsPadding(sideNavInsets())
                    // The app bar above has already paid the status bar, and a
                    // NavigationBar below pays its own bottom inset. Saying so
                    // is what lets every screen in here call systemNavPadding()
                    // unconditionally instead of each one knowing whether it is
                    // a tab or a pushed destination — the knowledge we got wrong
                    // in both directions (a missing inset on six screens, a
                    // DOUBLED one on Status).
                    .consumeWindowInsets(WindowInsets.systemBars.only(WindowInsetsSides.Top))
                    .then(
                        if (barShown) Modifier.consumeWindowInsets(bottomNavInsets())
                        else Modifier
                    )
            ) {
                if (wide) {
                    // ⚠ THE RAIL SCROLLS. It carries SIX destinations and the
                    // cover screen held sideways is not tall enough for them:
                    // "Devices" was half-drawn at the bottom edge with no way to
                    // reach it, because a NavigationRail does not scroll and the
                    // weighted spacer pushed the last two off the end. A rail
                    // that silently drops a destination is worse than one that
                    // is a scroll long, so the spacer is gone and the column
                    // scrolls.
                    NavigationRail {
                        Column(
                            Modifier
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .systemNavPadding(),
                            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Spacer(Modifier.height(8.dp))
                            NavigationRailItem(
                                colors = huginnRailColors(),
                                selected = section == 0,
                                onClick = { onTab(0) },
                                icon = { Icon(if (section == 0) Icons.AutoMirrored.Filled.Chat else Icons.AutoMirrored.Outlined.Chat, contentDescription = null) },
                                label = { Text("Chats") },
                            )
                            NavigationRailItem(
                                colors = huginnRailColors(),
                                selected = section == 1,
                                onClick = { onTab(1) },
                                icon = { Icon(if (section == 1) Icons.Filled.Terminal else Icons.Outlined.Terminal, contentDescription = null) },
                                label = { Text("Sessions") },
                            )
                            NavigationRailItem(
                                colors = huginnRailColors(),
                                selected = section == 3,
                                onClick = { onTab(3) },
                                icon = { Icon(if (section == 3) Icons.Filled.Schedule else Icons.Outlined.Schedule, contentDescription = null) },
                                label = { Text("Rounds") },
                            )
                            NavigationRailItem(
                                colors = huginnRailColors(),
                                selected = section == 2,
                                onClick = { onTab(2) },
                                icon = { StatusIcon(sessionUsage) },
                                label = { Text("Status") },
                            )
                            if (gardenTab) NavigationRailItem(
                                colors = huginnRailColors(),
                                selected = section == GARDEN_TAB,
                                onClick = { onTab(GARDEN_TAB) },
                                icon = { Icon(if (section == GARDEN_TAB) Icons.Filled.Nature else Icons.Outlined.Nature, contentDescription = null) },
                                label = { Text(GardenWords.TITLE) },
                            )
                            // A GAP, NOT A WEIGHT. Inside a scroll there is no
                            // bottom to push anything to, and `weight(1f)` against an
                            // infinite height is what clipped the rail in the first
                            // place.
                            Spacer(Modifier.height(20.dp))
                            // Its own footing, at last. The fleet used to share the
                            // Settings slot because it was "a child of Settings, not a
                            // bar item"; Settings' Devices drawer now holds only the
                            // row that opens this, so the machines are a place you go
                            // rather than a setting you change. RAIL ONLY — a slot in
                            // the bottom bar would cost one of those that are in it a
                            // place it earns every day.
                            NavigationRailItem(
                                colors = huginnRailColors(),
                                selected = section == 6,
                                onClick = { vm.refreshDevices(); dest = Dest.Devices },
                                icon = { Icon(Icons.Outlined.Devices, contentDescription = "Devices") },
                                label = { Text("Devices") },
                            )
                            NavigationRailItem(
                                colors = huginnRailColors(),
                                selected = section == 4,
                                onClick = { dest = Dest.Settings },
                                icon = { Icon(Icons.Outlined.Settings, contentDescription = "Settings") },
                                label = { Text("Settings") },
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }

                Box(Modifier.weight(1f).fillMaxSize()) {
                    if (!wide) {
                        when (val d = dest) {
                            is Dest.Chats -> chatsPane(false)
                            is Dest.Chat -> room(d) { chatDetail(d.id) }
                            is Dest.Sessions -> room(d) { sessionsPane(false) }
                            is Dest.SessionView -> room(d) { sessionDetail(d.name) }
                            is Dest.ArchiveTranscript -> archiveTranscriptPane(d.id)
                            is Dest.Rounds -> roundsPane()
                            is Dest.RoundEdit -> room(d) { roundEditPane(d.id) }
                            is Dest.Devices -> devicesPane()
                            is Dest.Scratchpads -> scratchpadsPane()
                            is Dest.Scratchpad -> scratchpadPane(d.id)
                            is Dest.Status -> room(d) { statusPane() }
                            is Dest.Garden -> gardenPane()
                            is Dest.Projects -> projectsPane()
                            is Dest.Project -> room(d) { projectPane(d.id) }
                            is Dest.Apps -> appsPane()
                            is Dest.ServerStorage -> storagePane()
                            // ONE call site for both, deliberately. Two `when`
                            // branches are two composition groups, so opening a
                            // drawer from a search hit would DISCARD the frame's
                            // state — including which row the hit meant to mark,
                            // which is the one thing the hit was for.
                            is Dest.Settings, is Dest.SettingsSection ->
                                settingsPane((dest as? Dest.SettingsSection)?.id)
                        }
                    } else {
                        when (val d = dest) {
                            is Dest.Chats, is Dest.Chat -> Row(Modifier.fillMaxSize()) {
                                if (!listShut) Box(Modifier.width(292.dp).fillMaxSize()) { chatsPane(true) }
                                ListSeam(listShut) { vm.toggleListCollapsed() }
                                Box(Modifier.weight(1f).fillMaxSize()) {
                                    val open = dest as? Dest.Chat
                                    if (open != null) room(open) { chatDetail(open.id) }
                                    else if (!inHalf) Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                        EmptyState("No chat open", noChatOpenHint(listShut))
                                    }
                                }
                            }
                            is Dest.Sessions, is Dest.SessionView, is Dest.ArchiveTranscript ->
                                Row(Modifier.fillMaxSize()) {
                                if (!listShut) Box(Modifier.width(292.dp).fillMaxSize()) { sessionsPane(true) }
                                ListSeam(listShut) { vm.toggleListCollapsed() }
                                Box(Modifier.weight(1f).fillMaxSize()) {
                                    val open = dest as? Dest.SessionView
                                    val archive = dest as? Dest.ArchiveTranscript
                                    if (open != null) room(open) { sessionDetail(open.name) }
                                    // The archived conversation takes the detail
                                    // half, so the list it was opened from stays
                                    // beside it — exactly as a live session does.
                                    else if (archive != null) archiveTranscriptPane(archive.id)
                                    else if (!inHalf) Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                        EmptyState("No session open", noSessionOpenHint(listShut))
                                    }
                                }
                            }
                            // Reading surfaces: full width helps nobody at 900dp,
                            // so they keep a readable measure. Where that measure
                            // HANGS FROM is the next line's business — Status is
                            // left-snapped, these are still centred.
                            is Dest.Rounds -> Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
                                Box(Modifier.widthIn(max = 840.dp)) { roundsPane() }
                            }
                            is Dest.RoundEdit -> Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
                                Box(Modifier.widthIn(max = 840.dp)) { room(d) { roundEditPane(d.id) } }
                            }
                            // ⚠ CAPPED AND LEFT-SNAPPED, not capped and centred.
                            // THE OWNER REPORTED THE CENTRED VERSION: *"instead of
                            // it hitting its limit and staying centered, lets have
                            // it stay snapped on the left."* The cap is right and
                            // stays; what centring adds is a column that TRACKS the
                            // window, so every label slides sideways when the fold
                            // opens and the eye has to find `host` again. The
                            // desktop's `ReadingPane` made the same change, which is
                            // what keeps the two clients one page.
                            //
                            // Rounds, RoundEdit and Devices above and below are the
                            // same cap+centre and are deliberately UNTOUCHED: they
                            // are four separate call sites rather than one shared
                            // modifier, and only this one was reported.
                            is Dest.Garden -> gardenPane()
                            is Dest.Status -> Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.TopStart) {
                                // The ONE left-snapped page, at a wider measure than
                                // the rest (owner 10-01, same as the desktop's
                                // Frame.statusReading). Rounds and Apps are centred.
                                Box(Modifier.widthIn(max = 1200.dp)) { room(d) { statusPane() } }
                            }
                            // Tree on the left, dashboard on the right — the shape
                            // Chats, Sessions and Pages already take when the fold
                            // opens, and the one the design asked for by name.
                            is Dest.Projects, is Dest.Project -> Row(Modifier.fillMaxSize()) {
                                Box(Modifier.width(292.dp).fillMaxSize()) { projectsPane() }
                                VerticalDivider(color = LocalHuginnColors.current.outlineHairline)
                                Box(Modifier.weight(1f).fillMaxSize()) {
                                    val open = dest as? Dest.Project
                                    if (open != null) room(open) { projectPane(open.id) }
                                    else Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                        EmptyState("No project open", "Pick one on the left, or start a new one.")
                                    }
                                }
                            }
                            // A reading surface, capped and left-snapped like
                            // Status — it is Status's own card, full screen.
                            is Dest.Apps -> Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
                                Box(Modifier.widthIn(max = 840.dp)) { appsPane() }
                            }
                            is Dest.ServerStorage -> Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
                                Box(Modifier.widthIn(max = 840.dp)) { storagePane() }
                            }
                            // List and detail side by side, the shape Chats,
                            // Sessions and Pages already take when the fold
                            // opens. The frame owns the seam and the reading cap,
                            // so this hands it the whole width rather than
                            // centring a column inside it.
                            is Dest.Settings, is Dest.SettingsSection ->
                                settingsPane((dest as? Dest.SettingsSection)?.id)
                            is Dest.Devices -> Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
                                Box(Modifier.widthIn(max = 840.dp)) { devicesPane() }
                            }
                            // List and editor side by side, the same shape the
                            // chats and sessions take when the fold opens.
                            is Dest.Scratchpads, is Dest.Scratchpad -> Row(Modifier.fillMaxSize()) {
                                Box(Modifier.width(292.dp).fillMaxSize()) {
                                    LifecycleStartEffect(Unit) {
                                        vm.startScratchpadsPolling(PAD_WATCH_LIST)
                                        onStopOrDispose { vm.stopScratchpadsPolling(PAD_WATCH_LIST) }
                                    }
                                    ScratchpadListView(
                                        pads = pads,
                                        selectedId = (dest as? Dest.Scratchpad)?.id,
                                        nowMs = nowMs,
                                        onOpen = { p -> vm.openScratchpad(p.id); places.choose(Dest.Scratchpad(p.id)) },
                                        onCreate = { name -> vm.createScratchpad(name) { id -> dest = Dest.Scratchpad(id) } },
                                        onDelete = { p -> vm.deleteScratchpad(p.id) },
                                    )
                                }
                                VerticalDivider(color = LocalHuginnColors.current.outlineHairline)
                                Box(Modifier.weight(1f).fillMaxSize()) {
                                    val open = dest as? Dest.Scratchpad
                                    if (open != null) scratchpadPane(open.id)
                                    else Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                        EmptyState("No page open", "Pick one on the left, or start a new one.")
                                    }
                                }
                            }
                        }
                    }
                    // One for all of the lists: it stays where it is when the tab under it changes. So does its garden beside them.
                    if (besideList) BuddyInHalf(vm.buddy, may, there = inHalf, stays = { dest is Dest.Garden }, Modifier.fillMaxSize().padding(start = 292.dp + SEAM_WIDTH))
                    if (overTabs) BuddyOverTabs(
                        vm.buddy, open = meadow || inHalf, onOpen = { meadow = true },
                        Modifier.align(androidx.compose.ui.Alignment.BottomStart).then(if (wide) Modifier.width(292.dp) else Modifier), goes = wide,
                    )
                }
            }
        }
    }
}

/**
 * The Status destination's icon, with the session-usage fill under it.
 *
 * A COMPOSABLE AND NOT TWO COPIES: the bottom bar and the rail draw the same
 * destination, and the one that got the line while the other did not is exactly
 * the drift a shared composable is for. Draws the bare icon when there is no
 * reading — an older daemon costs 2dp of nothing.
 */
@Composable
private fun StatusIcon(fill: com.silencelen.huginn.ui.UsageFill?) {
    // ⚠⚠ THE METER MUST NOT COST HEIGHT (P-26). Stacked in a Column it added
    // 2dp of bar and 2dp of gap, and a `NavigationBarItem` sizes itself around
    // its icon slot — so the Status LABEL sat 5 px below the other three, on a
    // bar whose four labels are read as one line. Drawn INSIDE the 24dp icon
    // box instead, over the glyph's own bottom padding, the item is the same
    // height as its neighbours whether or not there is a window to report.
    Box(Modifier.size(24.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
        // ⚠ AND OUTLINED, LIKE THE OTHER THREE. Chats, Sessions and Rounds all
        // resolve to outline glyphs; a solid heart-monitor among them read as
        // the selected one at all times, which is the one thing a bar icon must
        // not say when it is not.
        Icon(Icons.Outlined.MonitorHeart, contentDescription = null)
        fill?.let {
            com.silencelen.huginn.ui.UsageFillLine(
                it,
                Modifier.align(androidx.compose.ui.Alignment.BottomCenter).width(18.dp),
            )
        }
    }
}


/**
 * Hands [url] to a browser, and false when it was not: http(s) ONLY ([WebLinks]),
 * whoever wrote it — a model's answer, the daemon's sign-in URL, a Settings link.
 */
private fun openWebLink(context: android.content.Context, url: String): Boolean {
    val web = WebLinks.browsable(url) ?: return false
    return runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(web).normalizeScheme()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.isSuccess
}

/**
 * Opens an app in the phone's browser.
 *
 * http(s) ONLY, through `AppRules.openable` — the same bar the link handler sets
 * for anything a model writes, and the same one the row's press is gated on.
 * What will not open is copied instead, so the address is still in the reader's
 * hands.
 */
private fun openApp(
    context: android.content.Context,
    app: com.silencelen.huginn.data.App,
    vm: HuginnViewModel,
) {
    if (!com.silencelen.huginn.ui.AppRules.openable(app)) {
        vm.copy(app.url, "the address")
        return
    }
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(app.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure { vm.copy(app.url, "the address") }
}

/**
 * The seam between the list and the detail on a wide screen, carrying the
 * notch that hides the list — the desktop's `SeamNotch`, brought to the foldable
 * (owner, 2026-10-01: "the same minimize left page tab feature we offer on
 * desktop"). The list is a fixed 292dp here and there is no splitter, so the
 * seam is a toggle and nothing else; the notch sits at the top, where the desktop
 * keeps it, and the chevron points the way the list would go. Only ever drawn
 * when the layout is wide — a phone has no seam, so the saved flag is dormant
 * there, exactly as a compact desktop window leaves its own flag alone.
 */
@Composable
private fun ListSeam(collapsed: Boolean, onToggle: () -> Unit) {
    val what = if (collapsed) "Show list" else "Hide list"
    Box(Modifier.fillMaxHeight().width(SEAM_WIDTH)) {
        VerticalDivider(
            Modifier.align(androidx.compose.ui.Alignment.Center),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        // The notch: a piece of frame, raised just enough to be a thing. The
        // IconButton's own touch target reaches past the strip, which is what a
        // thumb needs and what a mouse never did.
        IconButton(
            onClick = onToggle,
            modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(top = 8.dp).size(SEAM_WIDTH),
        ) {
            Box(
                Modifier.size(width = 14.dp, height = 28.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(3.dp)),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                Icon(
                    if (collapsed) Icons.Outlined.ChevronRight else Icons.Outlined.ChevronLeft,
                    contentDescription = what,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private val SEAM_WIDTH = 24.dp

/** The empty detail pane's hint, worded for where the list is. */
private fun noChatOpenHint(listShut: Boolean) =
    if (listShut) "The list is hidden. The notch at the top left shows it. Or start a new one."
    else "Pick one on the left, or start a new one."

private fun noSessionOpenHint(listShut: Boolean) =
    if (listShut) "The list is hidden. The notch at the top left shows it."
    else "Pick one on the left."

/**
 * The name of a tab at the foot, on one line. With large letters, or many tabs, the longest of [all] the names has no
 * room for that: they are all smaller then, by as much as that one has to be, instead of broken in two.
 */
@Composable
internal fun TabName(words: String, all: List<String>) {
    val style = LocalTextStyle.current
    val measurer = rememberTextMeasurer()
    val longest = remember(all, style, measurer) { all.maxOf { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width } }
    Text(
        words, maxLines = 1, softWrap = false,
        modifier = Modifier.layout { it, room ->
            val text = it.measure(Constraints())
            val size = (room.maxWidth / longest.toFloat()).coerceAtMost(1f)
            layout((text.width * size).roundToInt(), (text.height * size).roundToInt()) {
                text.placeWithLayer(0, 0) { scaleX = size; scaleY = size; transformOrigin = TransformOrigin(0f, 0f) }
            }
        },
    )
}

/**
 * The selected tab sits on `primaryContainer`, the tint a selected row takes
 * (round 7, Q4, 2026-10-13). Material's default is `secondaryContainer`, which
 * this theme never defines, so the bar used to show the library's own violet.
 */
@Composable
private fun huginnNavColors() = androidx.compose.material3.NavigationBarItemDefaults.colors(
    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
    selectedTextColor = MaterialTheme.colorScheme.onSurface,
)

@Composable
private fun huginnRailColors() = androidx.compose.material3.NavigationRailItemDefaults.colors(
    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
    selectedTextColor = MaterialTheme.colorScheme.onSurface,
)
