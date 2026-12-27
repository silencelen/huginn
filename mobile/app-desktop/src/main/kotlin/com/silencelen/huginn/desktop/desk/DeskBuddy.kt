package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.desktop.share.LockState
import com.silencelen.huginn.desktop.share.SessionLock
import com.silencelen.huginn.desktop.share.SessionLocks
import com.silencelen.huginn.notify.Fleet
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.DeskPress
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.Desktop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import java.awt.EventQueue
import java.awt.Frame
import java.awt.Window
import javax.swing.RootPaneContainer
import kotlin.coroutines.CoroutineContext

/** The thread of AWT's windows. */
internal object WindowThread : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = EventQueue.invokeLater(block)
}

/** What the buddy on the desktop asks of the app, and tells it. */
interface DeskHost {
    val state: StateFlow<BuddyState>

    /** Has the server asked how it feels ([com.silencelen.huginn.data.BuddyKeeper.refresh]). */
    suspend fun refresh()

    /** Has this computer asked whether anything is to move on it. The answer is what [DeskBuddy] is told of that. */
    suspend fun motion()
    fun pet()

    /** Its answer to a touch is over. */
    fun acted(id: Long)

    /** Of these sessions the one that has waited for longest. */
    fun longest(waiting: Set<String>): String?

    /** Its person's word on whether it may go there, from its menu. */
    fun letOut(may: Boolean)
}

/**
 * The buddy on the desktop of this computer: when it may be there, and what a press on it does. How it walks there is
 * [DeskWalk]'s (`:core`), and [stage] shows it.
 *
 * It is there or in huginn's window, never in both: while another program is in use its walks are the desktop's
 * ([turn]), and one that has begun in the window is walked to its end first.
 *
 * @param inside its walks in huginn's window, which go by the same [clock]
 * @param may its person has said that it may go there, and nothing on this computer is against that just now
 * @param elsewhere another program has the keyboard
 * @param still nothing is to move on this computer
 * @param log is told when that fails, and nothing else of its outings
 * @param stage shows it on this screen until it is cancelled. Where that fails it stays in for an hour.
 */
class DeskBuddy(
    scope: CoroutineScope,
    private val host: DeskHost,
    private val inside: BuddyWalk,
    clock: BuddyClock,
    val able: DeskAble,
    may: Flow<Boolean>,
    elsewhere: Flow<Boolean>,
    internal val still: Flow<Boolean>,
    now: () -> Long = { System.nanoTime() / 1_000_000 },
    desktop: Desktop? = null,
    private val thread: CoroutineContext = WindowThread,
    private val log: (String) -> Unit = ::println,
    private val stage: suspend DeskBuddy.(DeskScreen) -> Unit = { DeskStage(this, it).play() },
) {
    /** Huginn's own window, while there is one: its place is in that. */
    @Volatile var frame: Window? = null

    /** Brings that window up, on this session if there is one. */
    var onOpen: (session: String?) -> Unit = {}

    private val broken = MutableStateFlow(false)
    private val lock: SessionLock by lazy { SessionLocks.forThisComputer(log = {}) }
    private val real = if (desktop != null) null else ThisDesktop(
        open = { if (WINDOWS) WinWindows() else XWindows.open() }, io = Dispatchers.IO.limitedParallelism(1), beside = scope,
        screens = { Glass.all(WINDOWS) }, door = ::door, locked = { lock.state(fresh = false) == LockState.LOCKED },
    )

    val state: StateFlow<BuddyState> get() = host.state

    /** The window in use, as the last look had it. */
    internal val front: StateFlow<Long?> = real?.front ?: MutableStateFlow(null)
    val walk = DeskWalk(now = now, desktop = desktop ?: real!!, clock = clock, refresh = ::ask)

    /** Whether nothing was to move as its walk began. */
    private var began = false

    /** Before it goes. What is known of both may be hours old. */
    private suspend fun ask() {
        host.motion()
        // Where that has changed its walk begins anew by it, and this one gets no further.
        still.first { it == began }
        host.refresh()
    }

    /** Whether its walks are the desktop's now. */
    val turn: StateFlow<Boolean> = combine(may, elsewhere, broken, inside.out.map { it != null }.distinctUntilChanged()) { may, away, broken, out ->
        (able == DeskAble.YES && may && away && !broken) to out
    }.runningFold(false) { was, (goes, out) -> goes && (was || !out) }.stateIn(scope, SharingStarted.Eagerly, false)

    /** Whether it is out there. Said on the thread it walks on, as no other is to wake for each of its steps. */
    val outside: StateFlow<Boolean> = walk.out.map { it != null }.stateIn(scope + Dispatchers.Unconfined, SharingStarted.Eagerly, false)

    private val waiting = MutableStateFlow<Set<String>>(emptySet())

    /** What the server says of its sessions. */
    fun onDigest(watch: Watch) { waiting.value = watch.sessions.filterValues { it == Fleet.ATTENTION }.keys }

    private val _menu = MutableStateFlow<BuddySpot?>(null)
    /** Where it stands with its menu open. Null: that is closed. */
    val menu: StateFlow<BuddySpot?> = _menu.asStateFlow()

    /** The words of each row of that, and what a press on it does. */
    val rows: List<Pair<String, () -> Unit>> = listOf(
        DeskWords.OPEN to { onOpen(null) },
        DeskWords.HOME to { walk.sendHome() },
        DeskWords.KEEP to { host.letOut(false) },
    )

    /** The other button on it, at [at] of the desktop. */
    fun openMenu(at: BuddySpot) {
        val feet = walk.out.value?.at?.takeIf { walk.meant(at) } ?: return
        walk.held = true
        _menu.value = BuddySpot(at.x, feet.y)
    }

    fun closeMenu() { walk.held = false; _menu.value = null }

    /** A press on it, at [at] of the desktop: what waits comes up, or else that was a pet. */
    fun press(at: BuddySpot) = when (walk.press(at)) {
        DeskPress.NONE -> {}
        DeskPress.SIGN -> onOpen(host.longest(waiting.value))
        DeskPress.PET -> host.pet()
    }

    fun acted(id: Long) = host.acted(id)

    /** Has it live there for as long as the app runs. */
    suspend fun live(): Unit = withContext(thread) {
        if (able != DeskAble.YES) return@withContext
        launch {
            combine(turn, still) { its, still -> still.takeIf { its } }.distinctUntilChanged().collectLatest { still ->
                if (still != null) { began = still; walk.follow(state, waiting, still) } else real?.rest()
            }
        }
        // Nobody says when that changes, and it may be out for minutes.
        launch { outside.collectLatest { out -> while (out) { delay(MOTION_MS); host.motion() } } }
        launch { broken.collectLatest { if (it) { delay(BROKEN_MS); broken.value = false } } }
        walk.out.map { it?.screen }.distinctUntilChanged().collectLatest { screen ->
            closeMenu()
            if (screen != null) try { stage(screen) } catch (e: CancellationException) { throw e } catch (e: Exception) { fails(e) } catch (e: LinkageError) { fails(e) }
        }
    }

    private fun fails(e: Throwable) {
        broken.value = true
        log("[huginn] the buddy cannot be shown on this desktop: $e")
    }

    /** Its place in huginn's window, if that is on the screen. */
    private fun door(): BuddySpot? {
        val home = inside.home.value ?: return null
        val frame = frame?.takeIf { it.isShowing && ((it as? Frame)?.extendedState ?: 0) and Frame.ICONIFIED == 0 } ?: return null
        val at = ((frame as? RootPaneContainer)?.contentPane ?: frame).locationOnScreen
        return BuddySpot(at.x + home.x, at.y + home.y)
    }

    internal companion object {
        val WINDOWS = System.getProperty("os.name").orEmpty().startsWith("Windows")

        /** How often it is asked whether things are to move, while it is out. */
        const val MOTION_MS = 10_000L

        /** It could not be shown, and that is tried again after this. */
        const val BROKEN_MS = 60 * 60_000L
    }
}
