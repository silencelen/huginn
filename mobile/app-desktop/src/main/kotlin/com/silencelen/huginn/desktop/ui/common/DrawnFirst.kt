package com.silencelen.huginn.desktop.ui.common

import androidx.compose.runtime.withFrameNanos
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
import kotlinx.coroutines.channels.Channel

/**
 * WHAT AN ARROW, CTRL A OR CTRL V SAYS TO A TEXT FIELD IS FOR WHAT HAS BEEN TYPED BY THEN. ⚠ Compose does it to the text as it was drawn last
 * (TextFieldKeyInput.commandExecutionContext), and gives that back as what the field holds: every letter since then was gone. And a letter
 * straight after such a key went to where the cursor had been. So such a key waits here until the letters before it have been drawn, and all
 * that comes after it waits with it, in order. Letters wait for no letter: of those the field keeps count itself. After a letter Backspace
 * waits: what is selected it knows as it was drawn. For another one the window is drawn at once ([shows]), but not for one that is held
 * down, which would take one letter with each drawing.
 *
 * ⚠ WHAT WAITS IS DONE BEFORE ANYTHING ELSE THAT SOMEBODY DOES. A click on another session overtook the Enter before it, and that sent what was
 * half written there. So before a click, a drop or the loss of the keyboard the window is drawn there and then and what waits goes ([settles]):
 * one drawing for each arrow or its like with something after it, and no click waits for longer than those take. In the app it does not wait
 * for the next drawing either, but only until the keys and clicks that are there already have been heard ([soon]). What can still not go where
 * it was pressed, for a dialog has come up by itself or a session has ended, goes nowhere, and its words into the draft they were typed for.
 * Where a key before it has moved the keyboard, as Tab does or whatever opens another view, it is for what that has led to.
 *
 * One for the whole window: it hears each key before anything in it does. Lists, the garden and the live terminal are no text fields, and no
 * key waits there.
 *
 * All of it on the window's own thread.
 *
 * @param front what is in front of the window, a dialog or a menu, or null
 * @param field the text field that has the keyboard, there or in the window, or null
 */
class DrawnFirst(private val front: () -> Any?, private val field: () -> Any?) {
    private enum class Since { NOTHING, ERASED, LETTERS, COMMAND }

    /** What the field was told and has not drawn yet. */
    private var since = Since.NOTHING
    private var told = 0
    private val wakes = Channel<Unit>(Channel.CONFLATED)
    private var drawing = false

    private val waits = ArrayList<KeyEvent>()
    internal val waiting get() = waits.isNotEmpty()
    /** What was in front, which field had the keyboard, and whose draft that is, as the first of them began to wait. */
    private var before: Any? = null
    private var whose: Any? = null
    private var draft: String? = null
    /** Whether a key that can move the keyboard has gone since the last drawing, and whether one had as the first of them began to wait. */
    private var moves = false
    private var led = false
    /** The key that is held down. */
    private var down: Key? = null

    /** Sends a key once more the whole way. Where nobody does, nothing waits. */
    internal var goes: ((KeyEvent) -> Unit)? = null
    /** Does something in a turn of its own. */
    internal var turn: (() -> Unit) -> Unit = { it() }
    /** Does something in the next turn, before the next drawing. Where there is none, what waits goes with that. */
    internal var soon: ((() -> Unit) -> Unit)? = null
    /** Draws the window now, for the time that it is given. False: it cannot. */
    internal var draws: (Long) -> Boolean = { false }
    /** The time that the window's drawings go by. */
    internal var time: () -> Long = System::nanoTime
    /** Does the keys that wait for Ctrl K to be gone, which come before all that waits here. False: there are none, or it is not gone. */
    internal var kept: () -> Boolean = { false }
    /** Whose draft is in the message box that has the keyboard, or null, and whose is to have it as soon as it is there. */
    internal var box: String? = null
    internal var asked: () -> String? = { null }
    /** Puts words that can go to no box any more into the draft they were typed for. */
    internal var leave: (String, String) -> Unit = { _, _ -> }

    /** Whether [e] waits. It comes once more then, by itself. */
    fun holds(e: KeyEvent): Boolean {
        val again = e.type == KeyEventType.KeyDown && down == e.key
        if (e.type == KeyEventType.KeyDown) down = e.key else if (e.type == KeyEventType.KeyUp && down == e.key) down = null
        if (goes == null || !drawing) return false
        if (waits.isNotEmpty()) return waits(e)
        if (e.type == KeyEventType.KeyUp || e.key in ALONE) return false
        val goesDown = e.type == KeyEventType.KeyDown
        val command = goesDown && (e.key in MOVES || e.isCtrlPressed != e.isAltPressed || e.isMetaPressed || e.key == Key.Insert && e.isShiftPressed)
        val erases = !command && goesDown && (e.key == Key.Backspace || e.key == Key.Delete)
        val late = since == Since.COMMAND || command && since != Since.NOTHING || erases && since == Since.LETTERS
        // A letter is what has been typed, and not the key that went down for it. Backspace and Enter are typed, too, and are none. But a box
        // that sends with Enter, or breaks a line, holds something else after it.
        if (!late && !command && !erases && (if (goesDown) e.key !in CHANGES else e.utf16CodePoint < 0x20 || e.utf16CodePoint == 0x7F)) return false
        if (field() == null) return false
        if (late) return waits(e)
        // The field takes away what stood before the caret as it was drawn: a second Backspace found the same selection, or half of a sign.
        if (erases && since == Since.ERASED && !again && !shows()) return waits(e)
        if (command || goesDown && e.key in CHANGES) moves = true
        tells(if (command) Since.COMMAND else if (erases) Since.ERASED else Since.LETTERS)
        return false
    }

    private fun tells(what: Since) { told++; since = what; wakes.trySend(Unit) }

    /** One that is held down comes again and again: only once here, or it would go on long after it was let go. */
    private fun waits(e: KeyEvent): Boolean {
        if (waits.isEmpty()) { before = front(); whose = field(); draft = box.takeIf { before == null }; led = moves; hurries() }
        val last = waits.lastOrNull()
        if (e.type != KeyEventType.KeyDown || last?.type != KeyEventType.KeyDown || last.key != e.key) waits += e
        return true
    }

    /** What waits is done in the next turn, where there are such. */
    internal fun hurries() { soon?.invoke(::settles) }

    /**
     * Everything that waits is done now, in order, each of it to what has been drawn by then. ⚠ Whatever takes the keyboard somewhere else, or
     * opens something else, comes after this.
     */
    fun settles() {
        // One at least goes with each round.
        while (true) { if (kept()) continue; if (waits.isEmpty() || !shows()) return; send() }
    }

    /**
     * Somebody clicks. What waits is done before that, and what has been typed is drawn: ⚠ where a click moves the caret, Compose gives back the text of the
     * field as it was drawn last, and a letter since then was gone.
     */
    fun clicks() { settles(); if (since != Since.NOTHING) shows() }

    /** Has the window drawn there and then. ⚠ Not in the middle of Compose's own round of tasks: it would begin that once more, and end the app. */
    internal fun shows(): Boolean {
        if (WALKS.walk { all -> all.anyMatch { it.className == ROUND || it.className == SCENE && it.methodName == "render" } }) return false
        val before = told
        if (!draws(time())) return false
        if (told == before) { since = Since.NOTHING; moves = false }
        return true
    }

    /** For as long as the window draws. */
    suspend fun watches() {
        drawing = true
        try {
            while (true) {
                wakes.receive()
                // What had been told as one drawing began is drawn as the next one begins. No longer than that: a drawing may take a quarter of a second.
                var before = -1
                while (true) { val now = withFrameNanos { told }; if (now == before && told == now) break; before = now }
                since = Since.NOTHING; moves = false
                // Something may have come by the time it is this one's turn.
                if (waits.isNotEmpty()) turn { if (since == Since.NOTHING) send() }
            }
        } finally { drawing = false; since = Since.NOTHING; waits.clear() }
    }

    /** ⚠ Enter sends a message, and is Yes in a dialog. It does neither in another place than where it was pressed. */
    private fun send() {
        val to = draft
        val there = front() === before && (field() === whose || to != null && box == to || led && (to == null || (box ?: to) == to && (asked() ?: to) == to))
        val all = waits.toList(); waits.clear(); before = null; whose = null; draft = null
        if (there) all.forEach { goes?.invoke(it) } else if (to != null) words(all).let { if (it.isNotEmpty()) leave(to, it) }
    }

    /** What is typed in [keys]. A message that was ended by Enter and was not sent is a line of its own. */
    private fun words(keys: List<KeyEvent>) = buildString {
        for (e in keys) if (e.type == KeyEventType.KeyDown) { if (e.key == Key.Enter || e.key == Key.NumPadEnter) append('\n') }
            else if (e.type != KeyEventType.KeyUp && e.utf16CodePoint >= 0x20 && e.utf16CodePoint != 0x7F && Character.isValidCodePoint(e.utf16CodePoint)) appendCodePoint(e.utf16CodePoint)
    }.trimEnd('\n')

    /** The words that wait for the box of [key], which is not there any more: they are for whoever asks, and for that box no longer. */
    fun ends(key: String): String = if (waits.isNotEmpty() && draft == key) words(waits).also { waits.clear() } else ""

    /** An input method writes something, which is no key and cannot wait: what was pressed before it is done and drawn first. */
    fun writes() {
        if (!drawing || field() == null) return
        settles()
        if (since == Since.COMMAND && !shows()) return
        tells(Since.LETTERS)
    }

    private companion object {
        val WALKS: StackWalker = StackWalker.getInstance()
        /** Whoever does Compose's tasks one after the other, and whoever draws. */
        const val ROUND = "androidx.compose.ui.platform.FlushCoroutineDispatcher"; const val SCENE = "androidx.compose.ui.scene.BaseComposeScene"
        val MOVES = setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown, Key.MoveHome, Key.MoveEnd, Key.PageUp, Key.PageDown)
        val CHANGES = setOf(Key.Enter, Key.NumPadEnter, Key.Tab, Key.Escape)
        val ALONE = setOf(Key.CtrlLeft, Key.CtrlRight, Key.ShiftLeft, Key.ShiftRight, Key.AltLeft, Key.AltRight, Key.MetaLeft, Key.MetaRight)
    }
}
