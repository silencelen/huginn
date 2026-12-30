package com.silencelen.huginn.desktop

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import com.silencelen.huginn.ui.HistoryWalk
import com.silencelen.huginn.desktop.ui.common.DrawnFirst
import com.silencelen.huginn.ui.system.TypesAhead
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whose message box is to have the keyboard: that of the conversation somebody has just opened. The box asks for itself as soon as it is
 * there, and once: coming back to it by another way takes the keyboard from nobody. What is typed until then is [ahead]'s.
 */
class KeyboardWish(val ahead: TypedAhead = TypedAhead()) {
    /** Holds back an arrow and its like until the letters before it have been drawn, in whichever field of the window they are. */
    val drawn = DrawnFirst({ ahead.front() }, { ahead.field() }).apply { turn = { ahead.turn(it) } }

    private val _of = MutableStateFlow<String?>(null)
    val of: StateFlow<String?> = _of.asStateFlow()

    /** Something that the window itself shows has the keyboard: said by the window. */
    @Volatile var hasKeyboard = false

    /** Somebody has clicked since the last opening, and the keyboard is where they clicked: nobody takes it from there. */
    val elsewhere: Boolean get() = ahead.clicked && hasKeyboard

    init { ahead.meant = { _of.value = it }; drawn.asked = { _of.value } }

    /** The conversation [key] has been opened, or none: what is typed from now on is for that. */
    fun asks(key: String?) {
        if (key == null) ahead.leaves() else ahead.goesTo(key)
        _of.value = key
    }
    fun done(key: String) { _of.compareAndSet(key, null) }

    private val walks = ConcurrentHashMap<String, MutableState<HistoryWalk.Cursor?>>()

    /** The message that is fetched back in the box of [key], where something was half written before: that is there still when one comes back. */
    fun walk(key: String): MutableState<HistoryWalk.Cursor?> = walks.getOrPut(key) { mutableStateOf(null) }.also { if (it.value?.stash.isNullOrBlank()) it.value = null }
    fun forgets(key: String) { walks.remove(key) }

    /** Whether whoever asked for what [early] is for still waits for it, and is not at something else by now. */
    fun waitsFor(early: Early): Boolean = ahead.isLast(early) && !elsewhere
}

/** What has been typed for ONE thing that is not there yet: that chat, that session, that dialog. [TypedAhead] has at most one that hears. */
class Early internal constructor(internal var to: String?, internal val from: Any?, internal val opens: Boolean, internal val keepsFocus: Boolean) {
    internal enum class Then { SEND, PASTE, ERASE }

    /** Words, and what was asked for between them, in order. */
    internal val said = ArrayList<Any>()
    internal val keys = ArrayList<KeyEvent>()
    internal var came: Any? = null
    internal var claimed = false
    /** How often the window has been drawn since. */
    internal var frames = 0
    /** Some of it is in the box already, and has not been sent. */
    internal var given = false
    /** Whether there is a message by now, here or in the box. A box takes the words bit by bit, and Enter may come when it has just had them all. */
    internal fun message() = said.drop(said.lastIndexOf(Then.SEND) + 1).any { it is Then || (it as StringBuilder).isNotBlank() } || given && Then.SEND !in said
    internal var touched = 0L
    internal var ends = Long.MAX_VALUE
    /** A message that was ended by Enter and was not sent is a line of its own. */
    internal fun text() = said.joinToString("") { if (it == Then.SEND) "\n" else if (it is StringBuilder) it else "" }.trimEnd('\n')
    internal fun words(): StringBuilder = said.lastOrNull() as? StringBuilder ?: StringBuilder().also { said += it }
}

/**
 * WHAT SOMEBODY TYPES BELONGS TO WHAT THEY MEANT WHEN THEY TYPED IT. Between "New chat" and the new chat's message box there may be ten
 * seconds, and between "Rename" and its field a few drawings. What is typed then is kept here, for that one thing and nothing else.
 *
 * It is over with the next click and with whatever else is opened, and after a while. What could not be given to a conversation's box is in
 * that conversation's draft. ⚠ No key that it takes gets to what has the keyboard meanwhile, not even on its way up: a button takes that
 * for a press, and Space and Enter are in every message.
 */
class TypedAhead(private val clipboard: () -> String? = ::clipboardWords) : TypesAhead {
    private val _hidden = MutableStateFlow(false)
    private val _opening = MutableStateFlow(false)
    /** What is in front of the window, a dialog or a menu, or null. */
    var front: () -> Any? = { null }
    /** The text field that has the keyboard, or null. */
    var field: () -> Any? = { null }
    /** Gives a key to whatever has the keyboard. */
    var send: (KeyEvent) -> Boolean = { false }
    /** ⚠ Keys are sent on in a turn of their own, [nextTurn] in the app: whoever asks is in the middle of Compose's round of tasks, and a key
     *  begins another within it. If anything else was waiting in the first one, that ended the whole app. */
    var turn: (() -> Unit) -> Unit = { it() }
    /** Puts words into the draft of a conversation: in the middle of a word it may be, when the box has the first of them. */
    var leave: (String, String, Boolean) -> Unit = { _, _, _ -> }
    var later: (Long, () -> Unit) -> Unit = { _, _ -> }
    internal var meant: (String?) -> Unit = {}

    private var now: Early? = null
        set(early) { field = early; _hidden.value = early?.keepsFocus == false; _opening.value = early?.opens == true }
    private var last: Early? = null
    private var then: Early.Then? = null
    /** Keys whose way down was taken. So is their way up, whatever has happened in between. */
    private val down = HashSet<Key>()
    @Volatile var clicked = false
        private set
    /** When a key was heard last, whoever it was for. */
    @Volatile private var at = 0L

    val waits: Boolean @Synchronized get() = now != null
    /** While this is so, nothing of the window may be typed into: an input method would write there. */
    val takesFocus: StateFlow<Boolean> = _hidden.asStateFlow()
    /** While this is so something comes up in front, and the window says by [draws] that it draws. */
    val opening: StateFlow<Boolean> = _opening.asStateFlow()
    @Synchronized fun draws() { now?.let { it.frames++ } }

    /** From here on keys are for something new: for [to], or for what [binds] says once it is known. */
    fun begins(to: String? = null, longest: Long = MAKING_MS, keepsFocus: Boolean = false): Early = start(Early(to, front(), false, keepsFocus), longest)

    /** Something with a field comes up in front now, in this window. It gets the keys themselves, as soon as [arrives]. */
    override fun opens() { start(Early(null, front(), true, true), OPENS_MS) }

    private fun start(early: Early, longest: Long): Early {
        val was = synchronized(this) {
            val was = now
            early.touched = System.nanoTime(); early.ends = early.touched + longest * 1_000_000
            now = early; last = early; clicked = false; then = null
            was
        }
        was?.let(::settles)
        meant(early.to)
        watch(early, longest)
        return early
    }

    private fun watch(early: Early, after: Long): Unit = later(after) {
        val more = synchronized(this) {
            if (now !== early) return@later
            val at = System.nanoTime()
            // A window that has stood still has not had that time.
            if (early.opens && early.frames < OPENS_FRAMES && _opening.subscriptionCount.value > 0 && at < early.ends + LIMIT_MS * 1_000_000) return@synchronized 100L
            // Not in the middle of a word, and not for ever.
            maxOf(early.ends - at, minOf(early.touched + PAUSE_MS * 1_000_000 - at, early.ends + LIMIT_MS * 1_000_000 - at)) / 1_000_000
        }
        if (more > 0) watch(early, more + 1) else over(early)
    }

    /** The one that has just begun by a key or a click, for whoever makes what it is for. */
    fun claims(): Early = synchronized(this) { now?.takeIf { !it.claimed && !it.opens && it.to == null } }.let { it ?: begins() }.also { it.claimed = true }

    /** For [to], which is open now. */
    fun goesTo(to: String) { if (!synchronized(this) { now?.to == to }) begins(to, BOX_MS) }

    /** What [early] was for is there, and is called [to]. */
    fun binds(early: Early, to: String) {
        val hears = synchronized(this) { early.to = to; early.ends = System.nanoTime() + BOX_MS * 1_000_000; now === early }
        if (hears) watch(early, BOX_MS) else settles(early)
    }

    /** What [early] was for will not come. Somebody may still be typing: up to the next pause that is kept as well, under [to]. */
    fun lingers(early: Early, to: String) {
        val hears = synchronized(this) { early.to = to; early.ends = System.nanoTime(); now === early }
        if (hears) watch(early, PAUSE_MS) else settles(early)
    }

    /** Whether somebody is in the middle of typing for [to]: here, or in its box since. */
    fun typesFor(to: String): Boolean = front() == null && synchronized(this) {
        now?.let { it.to == to } ?: (!clicked && last?.to == to && System.nanoTime() - at < PAUSE_MS * 1_000_000)
    }

    fun isLast(early: Early): Boolean = synchronized(this) { last === early } && front().let { it == null || it === early.from }

    fun over(early: Early) {
        synchronized(this) { if (now === early) { now = null } }
        settles(early)
    }

    /** Somebody goes elsewhere, by a key or a click. */
    fun leaves() { synchronized(this) { last = null; now }?.let(::over) }
    fun clicks() { synchronized(this) { clicked = true; now }?.let(::over) }

    private fun settles(early: Early) {
        val to = early.to ?: return
        val words = synchronized(this) { early.text().also { early.said.clear() } }
        if (words.isNotEmpty()) leave(to, words, early.given)
    }

    /** Whether [e] is taken. It is asked before whatever has the keyboard is. */
    fun hears(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyUp) at = System.nanoTime()
        val early = synchronized(this) { now }
        if (early == null) {
            if (e.type == KeyEventType.KeyDown) down -= e.key
            return e.type == KeyEventType.KeyUp && down.remove(e.key)
        }
        val before = front()
        if (before != null && before !== early.from) {
            if (early.opens && early.came == null) early.came = before
            if (before !== early.came) { over(early); return hears(e) }
        }
        val paste = e.key == Key.V && e.isCtrlPressed && !e.isAltPressed || e.key == Key.Insert && e.isShiftPressed
        val chord = e.isCtrlPressed != e.isAltPressed || e.isMetaPressed
        if (e.type == KeyEventType.KeyUp) return down.remove(e.key).also { if (it && early.opens) early.keys += e }
        early.touched = System.nanoTime()
        if (early.opens) {
            // Escape as well: it closes that, once what was typed before it has been done.
            if (chord && !paste) return false
            if (e.type == KeyEventType.KeyDown) down += e.key
            return early.keys.add(e)
        }
        if (e.type == KeyEventType.KeyDown && paste) return pastes(early).also { if (it) down += e.key }
        if (chord) return false
        if (e.type != KeyEventType.KeyDown) return types(e.utf16CodePoint)
        when (e.key) {
            Key.Backspace -> erases()
            Key.Enter, Key.NumPadEnter -> synchronized(this) {
                if (e.isShiftPressed) early.words().append('\n') else if (early.message()) early.said += Early.Then.SEND
            }
            Key.Tab, Key.Spacebar -> Unit
            else -> return false
        }
        return down.add(e.key) || true
    }

    /** A clipboard belongs to another program, and that may never answer: then the box asks again. So it does for a picture. */
    private fun pastes(early: Early): Boolean {
        var words: String? = null; var said = false
        Thread { words = clipboard(); said = true }.apply { isDaemon = true; start(); join(CLIPBOARD_MS) }
        val got = words.takeIf { said }
        synchronized(this) { if (got.isNullOrEmpty()) early.said += Early.Then.PASTE else early.words().append(got) }
        return !got.isNullOrEmpty() || !said
    }

    /** Whether it takes [codePoint], one that a key has typed. */
    @Synchronized fun types(codePoint: Int): Boolean {
        val to = now ?: return false
        if (codePoint >= 0x20 && codePoint != 0x7F && codePoint != 0xFFFF && Character.isValidCodePoint(codePoint)) to.words().appendCodePoint(codePoint)
        return true
    }

    /** Words that come from an input method, which are no keys. */
    @Synchronized fun adds(words: String) { now?.let { it.words().append(words); it.touched = System.nanoTime() } }

    @Synchronized fun erases() {
        val early = now ?: return
        early.said.removeAll { it is StringBuilder && it.isEmpty() }
        val last = early.said.lastOrNull()
        if (last is StringBuilder) last.setLength(last.offsetByCodePoints(last.length, -1))
        // The letter is in the box by now.
        else if (last != Early.Then.SEND && early.message()) early.said += Early.Then.ERASE
    }

    /** What there is by now for [by], as far as the next Enter or paste, which [next] says. It goes on hearing, unless there is nothing new: then it has ended, and this is null. */
    @Synchronized fun takes(by: String? = null): String? {
        val early = now ?: return null
        if (by != null && early.to != by) return null
        early.said.removeAll { it is StringBuilder && it.isEmpty() }
        if (early.said.isEmpty()) { now = null; return null }
        val words = (early.said.first() as? StringBuilder)?.also { early.said.removeAt(0) }
        then = (early.said.firstOrNull() as? Early.Then)?.also { early.said.removeAt(0) }
        if (!words.isNullOrBlank()) early.given = true
        if (then == Early.Then.SEND) early.given = false
        return words?.toString().orEmpty()
    }
    internal fun next(): Early.Then? = synchronized(this) { then.also { then = null } }

    @Synchronized fun ends(): String = now?.text().orEmpty().also { now = null }

    /** The field of what came up has the keyboard. One of the keys may finish that and begin something else, and then the rest is for this. */
    override fun arrives() {
        val early = synchronized(this) { now?.takeIf { it.opens } } ?: return
        turn {
            // Up to here it has gone on hearing, so they are all there and in order.
            val keys = synchronized(this) { if (now === early) early.keys.also { now = null; down.clear() } else emptyList() }
            keys.forEach { if (!hears(it)) send(it) }
        }
    }

    /**
     * Escape, before what was to come up in front has its keys: whether it can be closed there and then. It cannot where Enter came before that,
     * for then something was taken, and that is done first.
     */
    fun givesUp(): Boolean = synchronized(this) {
        val none = now?.let { early -> early.opens && early.keys.none { it.key == Key.Enter || it.key == Key.NumPadEnter } } == true
        if (none) { now = null; down += Key.Escape }
        none
    }

    /** The way up of [held] presses nothing any more, wherever it comes to. */
    override fun goesOn(e: KeyEvent, held: Key): Boolean { synchronized(this) { down += held }; return hears(e) }

    private companion object {
        /** So long at most: for the server to make something, for a box to be drawn, for a dialog to come up. */
        const val MAKING_MS = 30_000L; const val BOX_MS = 5_000L; const val OPENS_MS = 2_000L; const val OPENS_FRAMES = 30
        /** Whoever has typed nothing for so long has stopped, and so much longer than that it never lasts. */
        const val PAUSE_MS = 1_500L; const val LIMIT_MS = 30_000L
        const val CLIPBOARD_MS = 200L
    }
}

internal fun clipboardWords(): String? =
    runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String }.getOrNull()

/** As soon as the window's thread has done what it is at. */
internal val nextTurn: (() -> Unit) -> Unit = { javax.swing.SwingUtilities.invokeLater(it) }
