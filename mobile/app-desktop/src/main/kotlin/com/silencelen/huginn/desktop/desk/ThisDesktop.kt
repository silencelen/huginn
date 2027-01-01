package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskSight
import com.silencelen.huginn.ui.DeskWindow
import com.silencelen.huginn.ui.Desktop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.ComponentOrientation
import java.awt.MouseInfo
import java.util.Locale
import kotlin.coroutines.CoroutineContext

/**
 * The desktop of this computer, for the buddy: what its [WindowSystem] says, in the units of the screen that is about.
 *
 * Asked by the buddy alone, and so only while that is out or about to go. The system is opened with the first question
 * and closed when it has no answer any more: the next question opens it anew.
 *
 * @param io where the system is asked, one question at a time
 * @param screens the screens there are, asked each time: one may have been unplugged
 * @param door its place in huginn's window, in AWT's units. Null: that is not on the screen.
 * @param own all of that window, in the same
 * @param locked whether the computer is locked. That may take a while: it is asked [beside] the looks, every [lockMs] at most, and waited for only where nothing is known of it yet.
 */
internal class ThisDesktop(
    private val open: () -> WindowSystem?,
    private val io: CoroutineContext,
    private val beside: CoroutineScope,
    private val screens: () -> List<Glass>,
    private val door: () -> BuddySpot? = { null },
    private val own: () -> DeskBox? = { null },
    private val locked: suspend () -> Boolean = { false },
    private val lockMs: Long = LOCK_MS,
    private val hand: () -> BuddySpot? = ::pointer,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) : Desktop {
    private var system: WindowSystem? = null
    private var askedAt: Long? = null
    private var asks: Job? = null
    @Volatile private var shut = false

    private val _front = MutableStateFlow<Long?>(null)
    /** The window in use, as the last look had it that was no time to stay in: nothing is to be put over a film. */
    val front: StateFlow<Long?> = _front.asStateFlow()

    override suspend fun look(seat: Long?): DeskSight? {
        // These are for the thread that asks: it is the window's own.
        val place = door()
        val own = own()
        val at = hand()
        val shut = shut()
        return withContext(io) { ask { it.sight(screens(), seat, place, at, shut, own) { id -> _front.value = id } } }
    }

    private suspend fun shut(): Boolean {
        val age = askedAt?.let { now() - it } ?: Long.MAX_VALUE
        if (age >= lockMs && asks?.isActive != true) {
            askedAt = now()
            asks = beside.launch { shut = locked() }
        }
        if (age >= OLD_MS) asks?.join()
        return shut
    }

    override fun pointer(screen: DeskScreen): BuddySpot? = hand()?.takeIf { it in screen.box }

    override suspend fun idle(): Long? = withContext(io) { ask { it.idle() } }

    /** Whether somebody there puts a window together with what is behind it. */
    suspend fun seesThrough(): Boolean = withContext(io) { ask { it.seesThrough() } } == true

    /** A library that is not there, or a call that fails, is no answer: it stays in, and nothing else happens. */
    private fun <T> ask(what: (WindowSystem) -> T?): T? {
        val on = system ?: attempt(open)?.also { system = it } ?: return null
        return attempt { what(on) } ?: null.also { if (attempt { on.front() } == null) close() }
    }

    private fun <T> attempt(what: () -> T?): T? = try { what() } catch (e: Exception) { null } catch (e: LinkageError) { null }

    private fun close() {
        attempt { system?.close() }
        system = null
    }

    /** Lets go of the system, for as long as nobody asks. */
    suspend fun rest() = withContext(io) { close() }

    companion object {
        const val LOCK_MS = 10_000L

        /** After so long an answer is none any more. */
        const val OLD_MS = 30_000L
    }
}

/** Where the pointer is, in AWT's units. */
internal fun pointer(): BuddySpot? = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()?.let { BuddySpot(it.x.toFloat(), it.y.toFloat()) }

internal operator fun DeskBox.contains(at: BuddySpot): Boolean = at.x >= left && at.x < right && at.y >= top && at.y < bottom

/** After so long without a key, a button or the pointer nobody is there to see it. */
internal const val NOBODY_MS = 5 * 60_000L

/** So far above its feet is the middle of it, in its place in huginn's window. */
private const val BREAST = 40f

/** Huginn's window is looked at in so many places across and down, and where no more than so many of them are hidden all of it is seen: something small may always be over it, as a film in a corner. */
private const val ACROSS = 6
private const val DOWN = 4
private const val FEW = 4

/**
 * How the desktop looks to the buddy. Null: the system cannot say, or there is no screen.
 *
 * The screen is the one that has most of the window in use, or where none is, the pointer. It is not to be out while
 * huginn's own window is that one (but for what it has to tell), while a window is as large as its screen, taskbar and all, while the system says so,
 * and while nobody is there. Nobody is where it is locked, or where nothing has been touched for some minutes and nothing goes on that can be watched.
 *
 * @param own huginn's window. Where all of that can be seen, with [door] in it, whatever there is to tell is told in there.
 * Its person is there where the window in use or the pointer is on the same screen.
 * @param onFront is told which window is in use, unless it is not to be out
 */
internal fun WindowSystem.sight(
    screens: List<Glass>, seat: Long?, door: BuddySpot?, hand: BuddySpot?, shut: Boolean, own: DeskBox? = null, onFront: (Long) -> Unit = {},
): DeskSight? {
    val id = front() ?: return null
    val front = if (id == 0L) null else window(id)
    fun of(p: Pane): Glass? = screens.map { it to (it.pane.meets(p)?.pixels ?: 0) }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
    val on = front?.takeIf { it.kind != Kind.DESKTOP }?.let { of(it.pane) }
        ?: hand?.let { h -> screens.firstOrNull { h in it.box } } ?: screens.firstOrNull() ?: return null
    val filled = front != null && front.kind != Kind.DESKTOP && (front.full || !front.largest && front.pane.covers(on.pane))
    val idle = idle() ?: 0
    val busy = busy()
    // Before a film somebody is there for hours and touches nothing.
    val nobody = idle.takeIf { shut || it >= NOBODY_MS && (!filled && !busy || empty()) }
    val never = nobody != null || filled || busy
    val ours = !never && front?.own == true
    val quiet = never || ours
    if (!quiet) onFront(id)
    fun sits(w: Long, s: Seen?): DeskWindow? = s?.takeIf { it.kind == Kind.PROGRAM && !it.own }?.let { DeskWindow(w, (of(it.pane) ?: on).box(it.pane)) }
    val its = own?.let { w -> BuddySpot((w.left + w.right) / 2, (w.top + w.bottom) / 2).let { middle -> screens.firstOrNull { middle in it.box } } }
    return DeskSight(
        screen = on.screen, work = on.box(work(on.pane)), screens = screens.mapTo(HashSet()) { it.screen },
        front = sits(id, front), seat = seat?.let { sits(it, if (it == id) front else window(it)) },
        door = door?.takeIf { it in on.box && on.pixel(it.copy(y = it.y - BREAST)).let { (x, y) -> ownAt(x, y) } },
        clockLeft = !ComponentOrientation.getOrientation(Locale.getDefault()).isLeftToRight,
        quiet = quiet, ours = ours, nobody = nobody,
        before = !never && door != null && own != null && seen(screens, door.copy(y = door.y - BREAST)) && seesAll(screens, own),
        there = its != null && (on == its || hand != null && hand in its.box),
    )
}

/** Whether it is huginn's window that is seen at [at]. */
private fun WindowSystem.seen(screens: List<Glass>, at: BuddySpot): Boolean = screens.firstOrNull { at in it.box }?.pixel(at)?.let { (x, y) -> ownAt(x, y) } == true

/** Whether all of [box] is, but for something small: and nothing where it is beyond the edge of a screen. */
private fun WindowSystem.seesAll(screens: List<Glass>, box: DeskBox): Boolean {
    var hidden = 0
    for (i in 0 until ACROSS) for (j in 0 until DOWN) {
        val at = BuddySpot(box.left + (box.right - box.left) * (i + 0.5f) / ACROSS, box.top + (box.bottom - box.top) * (j + 0.5f) / DOWN)
        if (screens.none { at in it.box } || !seen(screens, at) && ++hidden > FEW) return false
    }
    return true
}
