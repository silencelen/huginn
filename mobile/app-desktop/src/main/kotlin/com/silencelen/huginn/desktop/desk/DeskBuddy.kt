package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.desktop.notify.NavTarget
import com.silencelen.huginn.desktop.notify.TargetKind
import com.silencelen.huginn.desktop.share.LockState
import com.silencelen.huginn.desktop.share.SessionLock
import com.silencelen.huginn.desktop.share.SessionLocks
import com.silencelen.huginn.notify.Fleet
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.DeskAbsence
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskCalls
import com.silencelen.huginn.ui.DeskInside
import com.silencelen.huginn.ui.DeskPress
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskTells
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.Desktop
import com.silencelen.huginn.ui.buddy.BuddyOwn
import com.silencelen.huginn.ui.buddy.TellAnswer
import java.awt.EventQueue
import java.awt.Frame
import java.awt.Window
import javax.swing.RootPaneContainer
import kotlin.coroutines.CoroutineContext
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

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

    /** Its person's word on whether it may go there, from one of its bubbles. */
    fun letOut(may: Boolean)

    /** It calls its person, if anything is to be heard of it. */
    fun calls() {}

    /** What is in the bubbles of that. Null: the server has none of those, or they are not here yet. */
    val pictures: StateFlow<BubblePictures?> get() = MutableStateFlow(null)
}

/**
 * The buddy on the desktop of this computer: when it may be there, and what a press on it does. How it walks there is
 * [DeskWalk]'s (`:core`), and [stage] shows it.
 *
 * It is there or in huginn's window, never in both: while another program is in use its walks are the desktop's
 * ([turn]), and one that has begun in the window is walked to its end first. What it has to tell ([calls]) it tells out there
 * whichever program is in use, and is called home from its walk in the window for that. Where somebody has said that it is not to
 * ([wanted]) it is silent at once, and comes for nobody who waits: they are told of by this computer's notifications then.
 *
 * @param inside its walks in huginn's window, which go by the same [clock]
 * @param may its person has said that it may go there, and nothing on this computer is against that just now
 * @param elsewhere another program has the keyboard
 * @param still nothing is to move on this computer
 * @param wanted its person has said that it may tell them there who waits
 * @param stands it is what tells things on this desktop just now. What it has still to tell it leaves to others while it is not.
 * @param seen whether its place in huginn's window is to be seen there, and not only drawn
 * @param log is told when that fails, and nothing else of its outings
 * @param stage shows it on this screen until it is cancelled. Where that fails it stays in for an hour.
 */
class DeskBuddy(
    scope: CoroutineScope,
    private val host: DeskHost,
    private val inside: BuddyWalk,
    clock: BuddyClock,
    val able: DeskAble,
    private val may: Flow<Boolean>,
    elsewhere: Flow<Boolean>,
    internal val still: Flow<Boolean>,
    now: () -> Long = { System.nanoTime() / 1_000_000 },
    wall: () -> Long = System::currentTimeMillis,
    desktop: Desktop? = null,
    private val thread: CoroutineContext = WindowThread,
    wanted: Flow<Boolean> = flowOf(true),
    stands: Flow<Boolean> = flowOf(true),
    private val seen: () -> Boolean = { true },
    private val log: (String) -> Unit = ::println,
    private val stage: suspend DeskBuddy.(DeskScreen) -> Unit = { DeskStage(this, it).play() },
) {
    /** Huginn's own window, while there is one: its place is in that. */
    @Volatile var frame: Window? = null

    /** Brings that window up, on this session if there is one. */
    var onOpen: (session: String?) -> Unit = {}

    /** What it is to tell there, and who hears what has been said to that: an answer by its id, or that somebody wants to see what it is about (null). */
    val calls = DeskCalls(now)
    var onAnswer: (call: DeskCall, answer: String?) -> Unit = { _, _ -> }

    private val broken = MutableStateFlow(false)
    private val lock: SessionLock by lazy { SessionLocks.forThisComputer(log = {}) }
    private val real = if (desktop != null) null else ThisDesktop(
        open = { if (WINDOWS) WinWindows() else XWindows.open() }, io = Dispatchers.IO.limitedParallelism(1), beside = scope,
        screens = { Glass.all(WINDOWS) }, door = ::door, own = ::own, locked = { lock.state(fresh = false) == LockState.LOCKED }, lockMs = if (WINDOWS) 1_000 else ThisDesktop.LOCK_MS,
    )

    val state: StateFlow<BuddyState> get() = host.state

    /** The window in use, as the last look had it. */
    internal val front: StateFlow<Long?> = real?.front ?: MutableStateFlow(null)
    private val absence = DeskAbsence(now, wall)
    val walk = DeskWalk(now = now, desktop = desktop ?: real!!, clock = clock, refresh = ::ask, absence = absence, voice = host::calls)

    /** Whether nothing was to move as its walk began. */
    private var began = false

    /** Before it goes. What is known of both may be hours old. */
    private suspend fun ask() {
        host.motion()
        // Where that has changed its walk begins anew by it, and this one gets no further.
        still.first { it == began }
        host.refresh()
    }

    /** Whether it is the one to say what there is. */
    private val says = combine(wanted, stands) { wanted, stands -> wanted && stands }.distinctUntilChanged()

    /** Whether it has something to tell, or is still at that. */
    private val speaks = combine(says, calls.turns.map { it.isNotEmpty() }, walk.telling) { says, has, at -> says && (has || at == true) }.distinctUntilChanged()

    /** Whether it can tell what there is ([DeskWalk.telling]). It cannot either where it may not go there now, or is not the one to say it. */
    val telling: StateFlow<Boolean?> = combine(may, broken, says, walk.telling) { may, broken, says, telling -> if (able != DeskAble.YES || !may || broken || !says) false else telling }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Whether it would tell what there is, but for that nobody is there: whoever comes back is told all of it. */
    val keeps: StateFlow<Boolean> = combine(may, broken, says, absence.gone) { may, broken, says, gone -> able == DeskAble.YES && may && !broken && says && gone }
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** Whether its walks are the desktop's now. */
    val turn: StateFlow<Boolean> = combine(may, combine(elsewhere, speaks) { away, speaks -> away || speaks }, broken, inside.out.map { it != null }.distinctUntilChanged()) { may, away, broken, out ->
        (able == DeskAble.YES && may && away && !broken) to out
    }.runningFold(false) { was, (goes, out) -> goes && (was || !out) }.stateIn(scope, SharingStarted.Eagerly, false)

    /** Whether it is out there. Said on the thread it walks on, as no other is to wake for each of its steps. */
    val outside: StateFlow<Boolean> = walk.out.map { it != null }.stateIn(scope + Dispatchers.Unconfined, SharingStarted.Eagerly, false)

    private val waiting = MutableStateFlow<Set<String>>(emptySet())

    /** What the server says of its sessions. */
    fun onDigest(watch: Watch) { waiting.value = watch.sessions.filterValues { it == Fleet.ATTENTION }.keys }

    /** Those of whom it has nothing to tell: for them it comes with its sign. For nobody where it is not to say who waits. */
    private val others: StateFlow<Set<String>> =
        combine(waiting, calls.kept, wanted) { all, told, wanted -> if (wanted) all.filterTo(mutableSetOf()) { NavTarget(TargetKind.SESSIONS, it).key !in told } else emptySet() }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    private val _menu = MutableStateFlow<BuddySpot?>(null)
    /** Where it stands with its bubbles round it. Null: there are none. */
    val menu: StateFlow<BuddySpot?> = _menu.asStateFlow()

    /** What it tells just now, and to whom nobody has shown those bubbles meanwhile. */
    val tells: StateFlow<DeskTells?> = combine(walk.tells, _menu) { tells, menu -> tells.takeIf { menu == null } }.stateIn(scope + Dispatchers.Unconfined, SharingStarted.Eagerly, null)

    /** All that can be said to that, or where there is no room for all of it, what can be said to something of which one has seen a part ([whole]). */
    fun answers(call: DeskCall, whole: Boolean = true): List<TellAnswer> {
        val answers = if (whole) call.answers else emptyList()
        return answers.map { TellAnswer(it.words) { onAnswer(call, it.id) } } + listOfNotNull(
            TellAnswer(DeskWords.SHOW) { onAnswer(call, null) }.takeIf { answers.isEmpty() || call.more },
            later.takeIf { call.asks },
        )
    }

    /** What can be said to the paper it holds up with [all] of that on it. Where nobody waits there is nothing to put off. */
    fun answers(all: List<DeskCall>): List<TellAnswer> = listOf(if (all.any { it.asks }) later else TellAnswer(DeskWords.READ) { walk.putsAway() })

    private val later = TellAnswer(DeskWords.LATER) { walk.later() }

    /** All of those bubbles. */
    val rows: List<BuddyOwn> = listOf(
        BuddyOwn(DeskWords.OPEN, DeskWords.OPEN, "next") { onOpen(null) },
        BuddyOwn(DeskWords.HOME, "Send home", "home") { walk.sendHome() },
        BuddyOwn(DeskWords.KEEP, "Off the desk", "away") { host.letOut(false) },
    )
    internal val pictures: StateFlow<BubblePictures?> get() = host.pictures

    /** Whether what is behind a window can be seen through it on this computer. */
    internal suspend fun seesThrough(): Boolean = real?.seesThrough() == true

    /** The other button on it, at [at] of the desktop: what can be done with it comes up round it. */
    fun openMenu(at: BuddySpot) {
        val feet = walk.out.value?.at?.takeIf { walk.meant(at) } ?: return
        walk.held = true
        _menu.value = feet
    }

    fun closeMenu() { walk.held = false; _menu.value = null }

    /** A press on it, at [at] of the desktop: what it tells or what waits comes up, or else that was a pet. */
    fun press(at: BuddySpot) = when (walk.press(at)) {
        DeskPress.NONE -> {}
        DeskPress.SIGN -> onOpen(host.longest(waiting.value))
        DeskPress.PET -> host.pet()
        // Of all that is on its paper nobody has chosen anything.
        DeskPress.CALL -> walk.tells.value?.let { if (it.paper.isEmpty()) onAnswer(it.call, null) else onOpen(null) } ?: Unit
    }

    /** What it tells in huginn's own window, for whoever has that before them. */
    val tellsInside: StateFlow<DeskInside?> get() = walk.inside

    /** A press on that, or on itself while it does: what it is about comes up. Whether it was meant for that. */
    fun opensInside(): Boolean = walk.pressInside()?.also { onAnswer(it, null) } != null

    /** Somebody has the pointer on that, and may be reading. */
    fun readsInside(reads: Boolean) { walk.reads = reads }

    fun acted(id: Long) = host.acted(id)

    /** Has it live there for as long as the app runs. */
    suspend fun live(): Unit = withContext(thread) {
        if (able != DeskAble.YES) return@withContext
        launch {
            combine(turn, still, says) { its, still, says -> still.takeIf { its } to says }.distinctUntilChanged().collectLatest { (still, says) ->
                // By now it is gone from there with all that it told.
                if (!says) walk.hushed()
                if (still != null) { began = still; walk.follow(state, others, still, calls.takeIf { says }) } else real?.rest()
            }
        }
        launch { combine(may, speaks, inside.out.map { it != null }.distinctUntilChanged()) { may, speaks, out -> may && speaks && out }.collect { if (it) inside.call() } }
        launch { absence.watch() }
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

    /** Huginn's window, if that is on the screen. */
    private fun shown(): Window? = frame?.takeIf { it.isShowing && ((it as? Frame)?.extendedState ?: 0) and Frame.ICONIFIED == 0 }

    private fun own(): DeskBox? = shown()?.bounds?.let { DeskBox(it.x.toFloat(), it.y.toFloat(), (it.x + it.width).toFloat(), (it.y + it.height).toFloat()) }

    /** Its place in huginn's window. Null: nobody can see that there. */
    internal fun place(): BuddySpot? = inside.home.value?.takeIf { seen() }

    /** Where that is on the desktop, if the window is on the screen. */
    private fun door(): BuddySpot? {
        val home = place() ?: return null
        val frame = shown() ?: return null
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
