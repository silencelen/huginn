package com.silencelen.huginn.ui

import com.silencelen.huginn.ui.system.takesKeyboard
import com.silencelen.huginn.ui.system.LocalTypesAhead
import com.silencelen.huginn.ui.system.LocalKeyboardAtHand
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CcQueue
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import com.silencelen.huginn.data.TypingState
import com.silencelen.huginn.data.SendKeysResult
import com.silencelen.huginn.data.CcQueueItem
import com.silencelen.huginn.data.HeldMessage
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.TranscriptEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * What a queued bubble may do, provided by the shell that holds the client.
 * Absent (the default, an archived transcript, a test) means no actions at all.
 */
interface QueuedMessageHost {
    fun actions(ev: TranscriptEvent): QueuedEdits.Actions
    fun delete(ev: TranscriptEvent)

    /** Out of the queue and back into the text field, or null where that cannot be done here. */
    fun takeBack(ev: TranscriptEvent): (() -> Unit)? = null
    fun edit(ev: TranscriptEvent, text: String)

    /** The words of [ev] as somebody is changing them. Null: it is not open for that. */
    fun draft(ev: TranscriptEvent): TextFieldValue? = null

    /** [ev] is open, and [words] is what is in it now. Null: they are done with it, and need that no more. */
    fun write(ev: TranscriptEvent, words: TextFieldValue?) {}

    /** What somebody has written in [ev] is kept, though that cannot be changed just now. */
    fun kept(ev: TranscriptEvent): Boolean = false

    /** The change to [ev] is on its way. */
    fun sending(ev: TranscriptEvent): Boolean = false

    /** What [ev] says, by all that is known. */
    fun words(ev: TranscriptEvent): String = ev.text.orEmpty()

    /** Why the change to [ev] was not made, or null. */
    fun note(ev: TranscriptEvent): String? = null

    /** Why [ev] is not sent by itself any more. Null: it is, or has been. */
    fun doubt(ev: TranscriptEvent): String? = null

    /** The row of [ev], which is open, is there, and [keyboard] is whether that is in it. Null: the list has let go of the row. */
    fun opened(ev: TranscriptEvent, keyboard: Boolean?) {}

    /** The row of [ev] says for itself what [note] has to say, for as long as it [does]. */
    fun tells(ev: TranscriptEvent, does: Boolean) {}

    /** How many times the edge under the list has come up while one is open. */
    val edges: Int get() = 0

    /** How high the list is, in pixels. */
    val room: Int get() = Int.MAX_VALUE
}

val LocalQueuedMessages = staticCompositionLocalOf<QueuedMessageHost?> { null }

/** What somebody is writing in the messages of one conversation that wait their turn, each by its [TranscriptEvent.pendingId]. */
class QueuedDrafts internal constructor() {
    /**
     * What is in a message that is open now ([words]), and what that says itself ([was]).
     * @property tried a change that was sent, and that nobody has said was refused
     * @property other the message was changed somewhere else after they had written in it
     */
    internal class Draft(val words: TextFieldValue, val was: String, val tried: Tried? = null, val other: Boolean = false) {
        /** Whether there is anything in it that somebody has written. */
        val isWritten: Boolean get() = words.text.isNotBlank() && words.text != was
    }

    /**
     * A change to [words]. Of the person's messages from [since] on, in seconds, and of those that waited before that,
     * [said] said just that before it was sent.
     *
     * @property lines only the lines of it are other ones. By its words alone it was made before it had been sent.
     * @property waited when those that waited then had been sent. Once one has been taken it may be shown at the time of that.
     */
    internal class Tried(val words: String, val lines: Boolean, val since: Long, val waited: Set<Long>) {
        var said = 0
        fun isIn(text: String): Boolean = if (lines) sameLines(text, words) else sameWords(text, words)
    }

    /** [draft] was in the message [id], which cannot be changed any more. */
    internal class Left(val id: String, val draft: Draft)

    /**
     * The messages that are open to be written in, by their ids.
     *
     * ⚠ HERE, AND NOT IN THEIR ROWS. A list lets go of a row that is out of view, and of one that is another row from now
     * on: whatever somebody had typed there went with it, and nothing said so.
     */
    internal val drafts = mutableStateMapOf<String, Draft>()

    /** Their ids, the one somebody was in last at the end. */
    internal var open: List<String> by mutableStateOf(emptyList())
    internal var left: List<Left> by mutableStateOf(emptyList())

    /** What the server could not put back, of all changes so far. */
    internal var unsent: List<String> by mutableStateOf(emptyList())

    /** A chat's messages that have been changed, and what each said before: until the conversation has been read again it says that still. */
    internal val saved = mutableStateMapOf<String, Pair<String, String>>()

    /**
     * The messages the SERVER holds for this session (a question waits, or somebody's text is in the box), as this app sent them:
     * the server says how many there are, and not what they say. With the time this app sent them.
     */
    internal var held: List<CcQueueItem> by mutableStateOf(emptyList())

    /** Those that were asked back and no answer came: the server may have taken them out, and then nobody else has what they say. */
    internal var asked: Set<String> by mutableStateOf(emptySet())

    /**
     * How many the server held for this session when it last said so, whoever sent them, and which of them each of [held] is: the first
     * one goes first, so what it holds less is gone from the front.
     */
    internal var total = 0
    internal var totalAt = Long.MIN_VALUE
    internal val places = HashMap<String, Int>()

    /** Those of [held] that the server has listed itself, each by its id: an older one says only how many there are. */
    internal var listed: Set<String> = emptySet()

    /** Those that it does not send by itself any more, each with what is the matter with it. */
    internal var unsure: Map<String, String> by mutableStateOf(emptyMap())

    /** Those of [held] of which only the start is here. */
    internal var cut by mutableStateOf<Set<String>>(emptySet())

    /** So many more wait there than it lists. */
    internal var heldMore: Int by mutableStateOf(0)

    /** What the server said last could not be sent. It says so until something can be: it is news only once. */
    internal var error: String? = null

    /** The server holds [now] messages, said at [at]. */
    internal fun counts(now: Int, at: Long) {
        val less = total - now
        if (less > 0) for (id in places.keys.toList()) places[id] = places.getValue(id) - less
        total = now
        totalAt = at
    }

    /** Those of [held] that the session was over for before Claude got them. */
    internal var lost: List<String> by mutableStateOf(emptyList())

    /** Those of [held] that the server let go of while it said that something could not be sent. */
    internal var failed: List<String> by mutableStateOf(emptyList())

    internal fun close(id: String): Draft? {
        open = open - id
        return drafts.remove(id)
    }

    internal fun forget() {
        drafts.clear()
        open = emptyList()
        left = emptyList()
        unsent = emptyList()
        saved.clear()
        holdsNothing()
        lost = emptyList()
        failed = emptyList()
    }

    /** The messages it was written in are gone, with their whole conversation: whoever wrote it is told that. */
    internal fun ends() {
        left = left + open.mapNotNull { id -> drafts[id]?.takeIf { it.isWritten }?.let { Left(id, it) } }
        drafts.clear()
        open = emptyList()
        saved.clear()
        lost = lost + held.map { it.text }
        holdsNothing()
    }

    private fun holdsNothing() {
        held = emptyList()
        asked = emptySet()
        places.clear()
        total = 0
        totalAt = Long.MIN_VALUE
        listed = emptySet()
        unsure = emptyMap()
        heldMore = 0
        error = null
    }

    /** All of it, for another place: nothing stays here. */
    internal fun goes(): QueuedDrafts = QueuedDrafts().also { it.takes(this); forget() }

    /** All that is in [other] is here from now on. What somebody has written here in one of those messages is later than that: the earlier words are told. */
    internal fun takes(other: QueuedDrafts) {
        val (both, more) = other.open.partition { it in drafts }
        for (id in more) other.drafts[id]?.let { drafts[id] = it }
        open = more + open
        left = left + other.left + both.mapNotNull { id ->
            // Under no message's name: with that it would open again in the one it was written in.
            other.drafts[id]?.takeIf { it.isWritten && !sameLines(it.words.text, drafts.getValue(id).words.text) }?.let { Left("", it) }
        }
        unsent = unsent + other.unsent
        held = other.held + held.filter { mine -> other.held.none { it.id == mine.id } }
        asked = asked + other.asked
        if (other.totalAt > totalAt) { total = other.total; totalAt = other.totalAt; error = other.error }
        places += other.places
        listed = listed + other.listed
        unsure = unsure + other.unsure
        heldMore = maxOf(heldMore, other.heldMore)
        lost = lost + other.lost
        failed = failed + other.failed
    }
}

private val SPACES = Regex("\\s+")
private val LINES = Regex("\\r\\n|\\r|\\n")

/** The same words. What comes back from Claude Code has not all of the white space that was sent. */
private fun sameWords(a: String, b: String): Boolean = a == b || a.trim().split(SPACES) == b.trim().split(SPACES)

/** The same words in the same lines: at the end of those no white space is sent. */
private fun sameLines(a: String, b: String): Boolean = a == b || lines(a) == lines(b)
private fun lines(text: String) = text.trim().split(LINES).map { it.trimEnd().replace("\t", "    ") }

/**
 * The [QueuedDrafts] of every conversation. The shell has one for as long as it runs, as with [QuestionDraftBook]: a look
 * at another tab or another conversation, or a phone that is turned or locked, takes away the whole screen, and what
 * somebody was writing went with that.
 */
class QueuedDraftBook {
    /** @property born when its session began, by the last list of them there was. [sure]: by one that was read since. */
    private class Place(val drafts: QueuedDrafts = QueuedDrafts(), var born: Long = 0, var sure: Boolean = false)

    // One screen looks here, and what is told of a session comes on other threads.
    private val all = HashMap<String, Place>()
    private var listed = emptyMap<String, Long>()

    /** Another number, another server: an answer that comes late from the one before is for drafts nobody looks at any more. */
    internal var server by mutableIntStateOf(0)
        private set

    internal fun of(name: String, chat: Boolean): QueuedDrafts = synchronized(all) {
        all.getOrPut(keyOf(name, chat)) { Place(born = if (chat) 0 else listed[name] ?: 0) }.drafts
    }

    /** What became of a message that was sent to [session]: the server may hold it, and from then on it stands in the conversation as one that waits. */
    fun sent(session: String, text: String, result: SendKeysResult, now: Long) {
        val id = result.sendId ?: return
        if (result.landed && !result.duplicate || result.queued <= 0) return
        change(session) { held ->
            if (held.any { it.id == id }) return@change held
            // This one is the last of them: whatever was there before it and is not any more has gone.
            counts(result.queued - 1, now)
            total = result.queued
            places[id] = result.queued
            held.filter { isThere(it) } + CcQueueItem(id = id, text = text, at = now, editable = true)
        }
    }

    /**
     * What the server says it still holds for [session], of this app and of all others. The first it was given goes first, and one that it
     * is just delivering is not counted, though it can come back into the queue.
     *
     * @param asked when it was asked, by this app's clock. ⚠ An answer can be older than a send whose own answer was faster: it knows
     *   nothing of that one, and may not take it, or the one before it, off the screen.
     */
    fun holds(session: String, state: TypingState, asked: Long = Long.MAX_VALUE) = change(session) { held ->
        state.held?.let { return@change lists(it, state, asked) }
        val holds = state.queued + if (state.delivering) 1 else 0
        val (known, newer) = held.partition { (it.at ?: 0L) < asked }
        if (asked > totalAt) counts(holds, if (asked == Long.MAX_VALUE) totalAt else asked)
        val there = known.takeLast(holds.coerceIn(0, known.size)).filter { isThere(it) } + newer
        val (stay, gone) = held.partition { it in there || it.id in this.asked }
        // What it said before is about one before, or somebody took this one out elsewhere: only what is new is about those that are gone now.
        val says = state.lastError?.takeIf { it.isNotBlank() }
        if (says != null && says != error) failed = failed + gone.map { it.text }
        error = says
        places.keys.retainAll(stay.mapTo(HashSet()) { it.id })
        stay
    }

    /**
     * A server that lists what it holds, one by one. Beside that only what it cannot know of yet: one that was sent after it was asked.
     * And one that is being asked back, for as long as it is not known who has it. ⚠ The times it gives are by its own clock and those
     * of this app's sends by ours, which can be minutes apart: so what it has listed once goes by its id alone.
     */
    private fun QueuedDrafts.lists(theirs: List<HeldMessage>, state: TypingState, now: Long): List<CcQueueItem> {
        val ids = theirs.mapTo(HashSet()) { it.id }
        val (stay, gone) = held.filter { it.id !in ids }.partition { it.id in asked || it.id !in listed && (it.at ?: 0L) >= now }
        val says = state.lastError?.takeIf { it.isNotBlank() }
        if (says != null && says != error) failed = failed + gone.map { it.text }
        error = says
        listed = ids
        places.clear()
        unsure = theirs.filter { it.unsure }.associate { it.id to (it.why?.takeIf(String::isNotBlank) ?: QueuedEdits.UNSURE) }
        cut = theirs.filter { it.textCut }.mapTo(HashSet()) { it.id }
        heldMore = state.heldMore.coerceAtLeast(0)
        // Of one it is not sure of only the way back is offered: that one does not wait, and rewording it would send nothing.
        return theirs.map { CcQueueItem(id = it.id, text = it.text, at = it.sentAt.takeIf { at -> at > 0 }, editable = it.canChange || it.unsure && !it.inBox, truncated = it.textCut || it.unsure) } + stay
    }

    private fun QueuedDrafts.isThere(it: CcQueueItem): Boolean = it.id in asked || it.id in listed || (places[it.id] ?: 1) > 0

    /** Whether the server is to be asked about [session]: this app may have been elsewhere while it let go of what it held. */
    fun waits(session: String): Boolean = synchronized(all) { all[keyOf(session, chat = false)]?.drafts?.let { d -> d.held.any { it.id !in d.asked && it.id !in d.unsure } } } == true

    /** What of [session]'s messages still waits, or did when it was over: for where that is said. */
    fun waiting(session: String): List<String> = synchronized(all) { all[keyOf(session, chat = false)]?.drafts?.let { it.lost + it.failed + it.held.map(CcQueueItem::text) } }.orEmpty()

    private fun change(session: String, how: QueuedDrafts.(List<CcQueueItem>) -> List<CcQueueItem>) {
        val place = of(session, chat = false)
        synchronized(all) { place.how(place.held).let { if (it != place.held) place.held = it } }
    }

    internal fun nameOf(controller: QueuedMessageController): String? =
        synchronized(all) { all.entries.firstOrNull { controller.isFor(it.value.drafts) }?.key?.takeIf { it.startsWith(SESSION) }?.removePrefix(SESSION) }

    /** The session [from] is called [to] from now on. */
    fun move(from: String, to: String) {
        if (from != to) synchronized(all) { all.remove(keyOf(from, chat = false))?.let { arrives(to, it) } }
    }

    /** What is in [place] is in the session [to] from now on. Somebody may have opened that by this name already. */
    private fun arrives(to: String, place: Place) {
        val there = all[keyOf(to, chat = false)]
        if (there == null) all[keyOf(to, chat = false)] = place else there.drafts.takes(place.drafts)
    }

    /**
     * The [sessions] there are now, by their names, each with the time it began: that it keeps, whatever it is called. One
     * that has got another name on another device takes along what was written in it. And where one is over and another has
     * its name, as when the server has brought it back, nobody can change the messages of that any more: they are told in
     * the new one what they had written.
     */
    fun follow(sessions: Map<String, Long>) {
        synchronized(all) {
            val before = listed
            listed = sessions
            val going = ArrayList<Pair<String, Place>>()
            for ((key, place) in all.entries.toList()) {
                if (!key.startsWith(SESSION)) continue
                val name = key.removePrefix(SESSION)
                val born = sessions[name]
                // A place that is newer than the last list is for whichever session has that name now.
                if (born != null && (born == place.born || !place.sure)) {
                    place.born = born
                    place.sure = true
                    continue
                }
                val moved = sessions.entries.singleOrNull { (other, at) -> at == place.born && at != 0L && before[other] != at }?.key
                if (born == null) {
                    // Nobody is called that now: what may be on the screen goes along.
                    if (moved != null) { all.remove(key); place.sure = true; going += moved to place }
                    continue
                }
                // This one stays for the session that has the name now: that can be on the screen.
                if (moved != null) going += moved to Place(place.drafts.goes(), place.born, sure = true) else place.drafts.ends()
                place.born = born
            }
            // ⚠ ONCE ALL OF THEM HAVE LEFT. Two can have got other names since the last list, and one of them the name that the
            // other had: one after the other they put what was written in both of them into one.
            for ((to, place) in going) arrives(to, place)
        }
    }

    /** That session is over: the next one of that name begins with nothing. */
    fun drop(session: String) {
        synchronized(all) { all.remove(keyOf(session, chat = false)) }?.drafts?.forget()
    }

    /** Another server has other conversations, also where they are called the same. */
    fun clear() {
        synchronized(all) {
            all.clear()
            listed = emptyMap()
        }
        server++
    }

    private fun keyOf(name: String, chat: Boolean) = if (chat) "chat:$name" else SESSION + name
    private companion object { const val SESSION = "session:" }
}

/**
 * The edits of one session or chat: the [QueuedEdits.State], the requests, and
 * the queue to draw. Shared by both shells so the rules cannot drift; the shell
 * hands in the client calls and what to refresh after an answer.
 *
 * [chat] picks the gate: a chat bubble acts by its pendingId, a session bubble
 * by the item of [queue] it was drawn from.
 */
class QueuedMessageController internal constructor(
    private val scope: CoroutineScope,
    private val chat: Boolean,
    private val own: QueuedDrafts = QueuedDrafts(),
) : QueuedMessageHost {

    var state: QueuedEdits.State by mutableStateOf(QueuedEdits.State())
        internal set

    /**
     * The session's polled queue. By IDENTITY: a new poll is a new instance, and
     * that is what retires the answer's queue ([QueuedEdits.State.queue]).
     *
     * ⚠ READ FROM THE SHELL'S OWN STATE ([rememberPolledQueue]), NEVER WRITTEN
     * HERE WHILE THE SHELL COMPOSES (F2). It was a state the shell set on every
     * composition, and every pane frame brings a new `ccQueue` from the daemon
     * (one a second behind a working session), so each frame composed the
     * conversation twice: once for the frame, then again because composing it
     * had written this.
     */
    val polled: CcQueue? get() = polledFrom?.value

    /** Where [polled] is read from: null for a chat, which has no polled queue. */
    internal var polledFrom: State<CcQueue?>? = null

    internal var onDelete: suspend (String) -> QueueEditResult = { QueueEditResult.unsupported() }
    internal var onEdit: suspend (String, String) -> QueueEditResult = { _, _ -> QueueEditResult.unsupported() }
    internal var onAnswered: () -> Unit = {}

    /** The queue a session draws: the last answer's, until a newer poll arrives. */
    val queue: CcQueue? get() = QueuedEdits.withHeld(state.queue(polled), own.held)

    internal var onChange: (suspend (String, String, String) -> QueueEditResult)? = null
    /** Null: this conversation has no way to ask for all of a message, and has what the server says when it takes one out. */
    internal var onWhole: (suspend (String) -> String)? = null

    /** Where words go that are taken back: the text field of this conversation, wherever somebody looks by then. */
    internal var onTakeBack: ((session: String, words: String) -> Unit)? = null

    /** What this conversation is called by now: it can have got another name while the server was asked. */
    internal var named: () -> String = { "" }

    /** What the session was over for before Claude got it. */
    val lost: List<String> get() = own.lost
    internal fun isFor(drafts: QueuedDrafts): Boolean = drafts === own
    val failed: List<String> get() = own.failed

    /** Of the messages that are open those whose rows the list has, and the one the keyboard is in. */
    private var there: Set<String> by mutableStateOf(emptySet())
    private var writer: String? by mutableStateOf(null)

    /** What somebody had written in messages that cannot be changed any more, until they say that they have seen it. */
    val left: List<String> get() = own.left.map { it.draft.words.text }

    /** What the server took out of the queue and could not put back, of all changes, until then too. */
    val unsent: List<String> get() = own.unsent

    override fun draft(ev: TranscriptEvent): TextFieldValue? = own.drafts[ev.pendingId]?.words?.takeIf { actions(ev).edit }

    override fun kept(ev: TranscriptEvent): Boolean = own.drafts[ev.pendingId]?.run { words.text != was } == true && !actions(ev).edit

    override fun sending(ev: TranscriptEvent): Boolean = ev.pendingId != null && state.inFlight == ev.pendingId

    override fun words(ev: TranscriptEvent): String = ev.text.orEmpty().let { said -> own.saved[ev.pendingId]?.takeIf { it.first == said }?.second ?: said }

    override fun write(ev: TranscriptEvent, words: TextFieldValue?) {
        val id = ev.pendingId ?: return
        if (words != null) {
            own.drafts[id] = own.drafts[id]?.run { QueuedDrafts.Draft(words, was, tried, other) } ?: QueuedDrafts.Draft(words, words(ev))
            if (id !in own.open) own.open += id
        } else if (!sending(ev)) {
            // Its change may still be refused: until that is known there is nothing to be done with.
            close(id)
            unsay(id)
        }
    }

    private fun close(id: String): QueuedDrafts.Draft? {
        if (writer == id) writer = null
        return own.close(id)
    }

    private fun unsay(id: String) { if (state.note?.id == id) state = state.copy(note = null) }

    override fun note(ev: TranscriptEvent): String? =
        state.note?.takeIf { it.id == ev.pendingId }?.text ?: QueuedEdits.CHANGED.takeIf { own.drafts[ev.pendingId]?.other == true }

    override fun doubt(ev: TranscriptEvent): String? = own.unsure[ev.pendingId]

    /** What the last answer left to say, unless the message it is about is open and says it itself. */
    internal val note: String? get() = state.note?.takeUnless { it.id in telling || it.id in own.drafts && it.id in there }?.text

    /** The messages that are on the page and say it themselves. */
    private var telling: Set<String> by mutableStateOf(emptySet())
    override fun tells(ev: TranscriptEvent, does: Boolean) { val id = ev.pendingId ?: return; telling = if (does) telling + id else telling - id }

    /** What the list's last row says now: for whoever follows, something new there is something new at the end of the conversation. */
    val says: Any get() = listOf(note, unsent, left, lost, failed, more)

    /** So many more messages wait on the server than are shown. */
    val more: Int get() = own.heldMore

    /** Which of [rows] is open to be written in, for [FollowNewest]: they have these [keys] in the list, and [lead] others are before them. */
    @Composable
    fun writing(rows: List<TranscriptGroups.Row>, keys: List<Any>, lead: Int = 0): Follow.Written? {
        KeepWords(rows)
        // One that cannot be changed just now shows no words, and the list stays with nothing nobody sees.
        fun of(id: String) = rows.indexOfLast { row -> row.event?.let { it.pendingId == id && draft(it) != null } == true }
        val shown = own.open.filter { of(it) >= 0 }
        val id = shown.lastOrNull { it in there } ?: shown.lastOrNull() ?: return null
        val at = of(id)
        val sent = rows.subList(at + 1, rows.size).count { row -> row.event?.let { it.kind == "user" && !it.sidechain } == true }
        return Follow.Written(lead + at, keys[at], now = id == writer, sent, seen)
    }

    private val TranscriptGroups.Row.event: TranscriptEvent? get() = (this as? TranscriptGroups.Row.Single)?.event

    /** What the conversation shows now. */
    private var rows: List<TranscriptGroups.Row> = emptyList()

    /**
     * Sees to it that nothing somebody has written goes away without their knowing.
     *
     * ⚠ BY THE MESSAGE'S OWN ID, AND NEVER BY WHAT IT SAYS. A change to one gives all of them new ids, and where the server
     * does not say which is which ([com.silencelen.huginn.data.CcQueueItem.first]) nobody can: taken for the next one that
     * said the same, somebody's words went into a message they had not touched, after theirs had been sent. From such a
     * server they stand at the end of the conversation, and nothing else is done with them.
     */
    @Composable
    private fun KeepWords(rows: List<TranscriptGroups.Row>) {
        SideEffect {
            this.rows = rows
            compare()
        }
        val gone = own.open.filter { isGone(it, rows) }
        val sure = chat || queue?.certain == true
        LaunchedEffect(gone, sure) {
            if (gone.isEmpty()) return@LaunchedEffect
            delay(if (sure) GONE_MS else UNKNOWN_MS)
            for (id in gone) if (isGone(id, this@QueuedMessageController.rows)) leave(id)
        }
    }

    /** What is written, against what the messages say now. */
    private fun compare() {
        // The conversation has been read again since.
        if (rows.isNotEmpty()) for ((id, said) in own.saved.toList()) if (rows.none { row -> row.event?.let { it.pendingId == id && it.text == said.first } == true }) own.saved.remove(id)
        for (id in own.open) {
            val draft = own.drafts[id] ?: continue
            val now = said(id) ?: continue
            // While it is on its way the answer to it says so.
            val made = state.inFlight != id && draft.tried?.isIn(now) == true
            when {
                // The answer to that never came. They may have gone on writing.
                made && sameLines(draft.words.text, now) -> { close(id); unsay(id) }
                made -> { own.drafts[id] = QueuedDrafts.Draft(draft.words, now); unsay(id) }
                now == draft.was -> Unit
                draft.words.text == draft.was -> own.drafts[id] = QueuedDrafts.Draft(TextFieldValue(now, TextRange(minOf(draft.words.selection.max, now.length))), now, draft.tried)
                else -> own.drafts[id] = QueuedDrafts.Draft(draft.words, now, draft.tried, draft.other || !sameLines(draft.was, now) && !sameLines(draft.words.text, now))
            }
        }
        for (one in own.left) {
            if (isMade(one.draft)) { own.left -= one; unsay(one.id) }
            // It can be changed after all: that was not known, or the list had not got it.
            else if (one.id !in own.drafts && said(one.id) != null) { own.left -= one; own.drafts[one.id] = one.draft; own.open += one.id }
        }
    }

    /** What the message [id] says, if that is known for certain and it can be changed. */
    private fun said(id: String): String? =
        if (chat) rows.firstNotNullOfOrNull { row -> row.event?.takeIf { it.pendingId == id && actions(it).edit }?.let(::words) }
        else queue?.takeIf { QueuedEdits.sessionActions(id, it, state).edit }?.items?.firstOrNull { it.key == id }?.text

    /**
     * Whether one message more than before says what is in [draft], after a change to that whose answer never came: it was
     * made, and then sent.
     *
     * ⚠ ONE MORE, AND NOT JUST ONE. "Go on" is said often: whoever had changed something to that was not told that it had
     * come too late, as an older message said so already.
     */
    private fun isMade(draft: QueuedDrafts.Draft): Boolean = draft.tried?.let { sameLines(it.words, draft.words.text) && saying(it) > it.said } == true

    /** How many of the person's messages say that, of those that waited then and those from then on. */
    private fun saying(it: QueuedDrafts.Tried): Int =
        rows.count { row -> row.event?.let { ev -> ev.kind == "user" && !ev.sidechain && (ev.ts ?: it.since).let { at -> at >= it.since || at in it.waited } && it.isIn(ev.text.orEmpty()) } == true }

    /** What was written in the message [id], which cannot be changed any more, stands at the end of the conversation from now on. */
    private fun leave(id: String) {
        val draft = close(id) ?: return
        if (isMade(draft)) unsay(id)
        else if (draft.isWritten && own.unsent.none { sameWords(it, draft.words.text) }) own.left += QueuedDrafts.Left(id, draft)
    }

    /** Whether the message [id] can be changed no more, by what is known. While a change is on its way all of them come and go. */
    private fun isGone(id: String, rows: List<TranscriptGroups.Row>): Boolean = when {
        state.inFlight != null -> false
        !state.supported -> true
        chat -> rows.isNotEmpty() && rows.none { row -> row.event?.let { it.pendingId == id && actions(it).edit } == true }
        else -> queue.let { q ->
            when {
                q == null -> rows.isNotEmpty()
                q.changing -> false
                // One that is listed may only not be to be changed until it is certain again.
                !q.certain -> q.items.none { it.key == id }
                else -> !QueuedEdits.sessionActions(id, q, state).edit
            }
        }
    }

    override var edges: Int by mutableIntStateOf(0)
        private set
    override var room: Int by mutableIntStateOf(Int.MAX_VALUE)
        private set
    private val seen = { high: Int, up: Boolean -> room = high; if (up) edges++ }

    override fun opened(ev: TranscriptEvent, keyboard: Boolean?) {
        val id = ev.pendingId ?: return
        // Of two, one may lose the keyboard after the other has it.
        if (keyboard == true) writer = id else if (writer == id) writer = null
        there = if (keyboard == null) there - id else there + id
        if (keyboard == true && id in own.open) own.open = own.open - id + id
    }

    override fun actions(ev: TranscriptEvent): QueuedEdits.Actions =
        if (chat) QueuedEdits.chatActions(ev, state) else QueuedEdits.sessionActions(ev.pendingId, queue, state)

    override fun delete(ev: TranscriptEvent) = run(ev, null) { id -> onDelete(id) }

    /**
     * ⚠ NEVER TWICE AND NEVER LOST. The words go into the text field once the server says that it has taken the message out, and not
     * before: one that is just being delivered is Claude's. Once asked it is seen through, whatever is on the screen by then. Where no
     * answer comes it is asked again, and "no such message" after that means that the first time did it: the server says "unknown" for
     * one it holds no longer, and "already_delivered" for one that Claude has got.
     */
    override fun takeBack(ev: TranscriptEvent): (() -> Unit)? {
        val into = onTakeBack ?: return null
        val key = ev.pendingId ?: return null
        val held = own.held.firstOrNull { it.id == key }
        if (chat || draft(ev) != null || !actions(ev).run { edit || delete && held != null }) return null
        return {
            run(ev, null) { id ->
                withContext(NonCancellable) {
                    val why = own.unsure[id]
                    // All of it before it is taken out: where that answer gets lost nobody else has it. Without all of it nothing is taken out.
                    val all = onWhole
                    val words = if (held == null || id !in own.cut || all == null) words(ev) else try { all(id) } catch (e: Exception) { null }
                    if (words == null) return@withContext QueueEditResult(ok = false, result = QueueEditResult.NOT_WHOLE)
                    var r: QueueEditResult? = null
                    var tries = 0
                    while (r == null) {
                        r = try { onDelete(id) } catch (e: Exception) {
                            own.asked += id
                            if (++tries >= ASK_TIMES) {
                                // Its bubble stays, whatever the queue says: there it can be asked back again.
                                if (own.held.none { it.id == id }) own.held += CcQueueItem(id = id, text = words, at = ev.ts?.times(1000), editable = true)
                                throw e
                            }
                            delay(ASK_AGAIN_MS * tries)
                            null
                        }
                    }
                    val out = if ((r.result == "gone" || r.result == "unknown") && id in own.asked) r.copy(ok = true, result = "deleted", unsure = why != null) else r
                    if (out.result == "deleted") into(named(), out.text ?: words)
                    own.asked -= id
                    if (QueuedEdits.wasNotSent(why)) out.copy(unsure = false) else out
                }
            }
        }
    }

    override fun edit(ev: TranscriptEvent, text: String) {
        // All of them would be typed anew for nothing.
        if (text == words(ev)) write(ev, null) else words(ev).let { was -> run(ev, text) { id -> onChange?.takeIf { own.held.any { it.id == id } }?.invoke(id, text, was) ?: onEdit(id, text) } }
    }

    fun dismiss() {
        state = state.dismiss()
        own.left = emptyList()
        own.unsent = emptyList()
        own.lost = emptyList()
        own.failed = emptyList()
    }

    private fun run(ev: TranscriptEvent, text: String?, call: suspend (String) -> QueueEditResult) {
        val key = ev.pendingId ?: return
        if (!actions(ev).enabled) return
        val next = state.begin(key) ?: return
        val against = polled
        // It is known by the id it had first, and the server goes by the one it has now.
        val id = if (chat) key else queue?.items?.firstOrNull { it.key == key }?.id ?: key
        state = next
        // Now, and not once it has failed: whoever looks at something else meanwhile hears no answer at all.
        val was = words(ev)
        val waited = rows.mapNotNullTo(HashSet()) { row -> row.event?.takeIf { it.queued }?.ts }
        tried(key, text?.let { QueuedDrafts.Tried(it, lines = sameWords(it, was), since = ev.ts ?: 0L, waited) }?.also { it.said = saying(it) })
        // Neither one that begins with "!" nor one that would then can be changed here.
        val about = text?.takeIf { it.trimStart().startsWith("!") } ?: was
        scope.launch {
            state = try {
                val r = call(id)
                // One the server held is in no queue the answer could show.
                val says = if (r.result == "edited") text else r.text.takeIf { r.result == "changed" }
                if (r.gone) { own.held = own.held.filter { it.id != id }; own.unsure -= id }
                else if (says != null) own.held = own.held.map { if (it.id == id) it.copy(text = says) else it }
                own.unsent += r.unsent.orEmpty().filter { it.isNotEmpty() }
                // What was not changed stays open, with all that they have typed.
                if (r.ok || QueuedEdits.noteFor(r, about) == null) {
                    if (chat && text != null) own.saved[key] = ev.text.orEmpty() to text
                    close(key)
                }
                // With some that could not be put back nobody knows which of them it was.
                else if (r.unsent.isNullOrEmpty()) tried(key, null)
                state.finish(key, r, about, against)
            } catch (c: CancellationException) {
                state = state.copy(inFlight = null)
                throw c
            } catch (e: Exception) {
                // The queue may have said so before this: then there is nothing left to confirm.
                state = state.copy(inFlight = null)
                compare()
                if (text != null && key !in own.drafts) state else state.failed(key, LinkWords.of(e, "").ifEmpty { null })
            }
            onAnswered()
        }
    }

    private fun tried(id: String, change: QueuedDrafts.Tried?) { own.drafts[id]?.run { own.drafts[id] = QueuedDrafts.Draft(words, was, change, other) } }
}

/**
 * One controller per [key] (a session name, a chat id). [onAnswered] runs after
 * every answer — a chat reloads its transcript there; a session's fresh queue is
 * already applied through [QueuedMessageController.queue].
 *
 * @param polled a session's polled queue, as a state the shell already holds
 *   ([rememberPolledQueue] over its pane); none for a chat.
 * @param book where the shell keeps what somebody is writing in them. Without one it goes with the screen.
 */
@Composable
fun rememberQueuedMessages(
    key: String,
    chat: Boolean,
    onDelete: suspend (String) -> QueueEditResult,
    onEdit: suspend (String, String) -> QueueEditResult,
    onAnswered: () -> Unit = {},
    polled: State<CcQueue?>? = null,
    book: QueuedDraftBook? = null,
    /** Puts words into the text field of the session of that name, before what is in it. It is called after the screen has gone, too. */
    onTakeBack: ((session: String, words: String) -> Unit)? = null,
    /** As [onEdit], for a message the server holds: with what it said when somebody began to change it. */
    onChange: (suspend (id: String, text: String, was: String) -> QueueEditResult)? = null,
    /** All of a message the server holds whose text came cut. */
    onWhole: (suspend (id: String) -> String)? = null,
): QueuedMessageController {
    val scope = rememberCoroutineScope()
    val c = remember(key, chat, book, book?.server) { QueuedMessageController(scope, chat, book?.of(key, chat) ?: QueuedDrafts()) }
    val del by rememberUpdatedState(onDelete)
    val ed by rememberUpdatedState(onEdit)
    val after by rememberUpdatedState(onAnswered)
    c.onDelete = { id -> del(id) }
    c.onEdit = { id, text -> ed(id, text) }
    c.onAnswered = { after() }
    c.onTakeBack = onTakeBack
    c.onChange = onChange
    c.onWhole = onWhole
    c.named = { book?.nameOf(c) ?: key }
    // Where to read it, not the value: no snapshot write while composing.
    c.polledFrom = polled
    return c
}

/**
 * A session's polled queue out of its pane's state, for [rememberQueuedMessages]:
 * by the queue's own IDENTITY, so whatever reads it recomposes for a new queue
 * and not for every other change to the pane.
 */
@Composable
fun rememberPolledQueue(screen: State<Screen?>): State<CcQueue?> =
    remember(screen) { derivedStateOf(referentialEqualityPolicy()) { screen.value?.ccQueue } }

/**
 * The quiet line under a queued bubble: `queued`, then Edit and Delete when the
 * host offers them. Edit opens the words in place, and they stay open until Save
 * is confirmed; Save with nothing left asks before deleting; Delete always asks
 * once. Nothing here is error-coloured.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QueuedBubbleFooter(ev: TranscriptEvent) {
    val host = LocalQueuedMessages.current
    val actions = host?.actions(ev) ?: QueuedEdits.Actions.NONE
    // It asks about what it says now. Changed somewhere else meanwhile, it is another question.
    var asking by remember(ev.pendingId, ev.text) { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val words = host?.draft(ev)
    val sending = host?.sending(ev) == true
    val slow = sending && produceState(false, sending) { value = false; if (sending) { delay(SLOW_MS); value = true } }.value
    val keyboard = remember { booleanArrayOf(false) }
    // Set by whoever presses "Edit". A message that the list brings back while it is open takes the keyboard from nobody.
    val opened = remember { booleanArrayOf(false) }
    val ahead = LocalTypesAhead.current
    val typed = LocalKeyboardAtHand.current
    if (words != null) {
        val caret = remember { Caret() }
        caret.at = words.selection.max
        DisposableEffect(host, ev.pendingId) { onDispose { host.opened(ev, null) } }
        val close = { host.write(ev, null) }.takeIf { words.text == host.words(ev) }
        Column(Modifier.onFocusChanged { keyboard[0] = it.hasFocus; host.opened(ev, it.hasFocus) }.leftByEscape(close).keptInView(ROW_ENDS, host, caret)) {
            // ⚠ IT TAKES NO WORDS WHILE ITS CHANGE IS ON ITS WAY, but it is not switched off: with that the keyboard goes.
            WordsField(words, !sending, caret, (if (opened[0]) Modifier.takesKeyboard() else Modifier).leftByTab()) {
                if (sending) return@WordsField
                // Where somebody presses, and what they select, is where they look already.
                if (it.selection.collapsed && it != words && !caret.pressed) caret.moves++
                host.write(ev, it)
            }
            // A line of its own: beside the buttons there is no room for it with large letters, and those were pushed out of view.
            host.note(ev)?.let { Text(it, Modifier.fillMaxWidth().padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelMedium, color = muted) }
            AtTheEnd({ caret.buttons = it }) {
                Press("Cancel", !sending) { host.write(ev, null) }
                // In a narrow window there is no room beside it for what it does.
                val what = if (!slow) "Save" else if (words.text.isBlank()) QueuedEdits.DELETING else QueuedEdits.SAVING
                Press(what, actions.enabled, tells = slow) { if (words.text.isBlank()) asking = true else host.edit(ev, words.text) }
            }
        }
    } else {
        // Whoever had the keyboard in what has just gone has it on what opens that.
        val back = remember { FocusRequester() }
        val returns = remember { keyboard[0].also { keyboard[0] = false } }
        LaunchedEffect(Unit) { if (returns) runCatching { back.requestFocus() } }
        Spacer(Modifier.height(3.dp))
        // Where they have pressed: the end of the conversation may be out of sight.
        if (host != null) DisposableEffect(host, ev.pendingId) { host.tells(ev, true); onDispose { host.tells(ev, false) } }
        host?.note(ev)?.let {
            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelMedium, color = muted)
            TextButton(onClick = { host.write(ev, null) }, contentPadding = QUIET_PAD, modifier = Modifier.heightIn(min = 32.dp)) { Text("Dismiss", style = MaterialTheme.typography.labelSmall) }
        }
        // It is not queued any more.
        val doubt = host?.doubt(ev)
        if (doubt != null) Text(doubt, style = MaterialTheme.typography.labelMedium, color = muted)
        // In a narrow pane, and with large letters, the last of them goes on to the next row: beside the others it had room for one letter.
        FlowRow {
            if (doubt == null || slow) Text(if (slow) QueuedEdits.DELETING else if (host?.kept(ev) == true) "queued · ${QueuedEdits.KEPT}" else "queued", Modifier.align(Alignment.CenterVertically),
                style = MaterialTheme.typography.labelSmall, color = muted)
            if (actions.edit) {
                TextButton(
                    enabled = actions.enabled,
                    onClick = {
                        opened[0] = true
                        ahead?.opens()
                        host?.write(ev, host.words(ev).let { TextFieldValue(it, TextRange(if (typed) it.length else 0)) })
                    },
                    contentPadding = QUIET_PAD,
                    modifier = Modifier.heightIn(min = 32.dp).focusRequester(back),
                ) { Text("Edit", style = MaterialTheme.typography.labelSmall) }
            }
            host?.takeBack(ev)?.let { back ->
                TextButton(enabled = actions.enabled, onClick = back, contentPadding = QUIET_PAD, modifier = Modifier.heightIn(min = 32.dp)
                    .semantics { contentDescription = "Take back into the text field" }) { Text("Take back", style = MaterialTheme.typography.labelSmall) }
            }
            if (actions.delete) {
                TextButton(
                    enabled = actions.enabled,
                    onClick = { asking = true },
                    contentPadding = QUIET_PAD,
                    modifier = Modifier.heightIn(min = 32.dp),
                ) { Text("Delete", style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
    if (asking) {
        // ⚠⚠ DisableSelection, AND IT IS WHAT STOPS THE DESKTOP CRASHING. This
        // footer is drawn inside the conversation's SelectionContainer (both
        // shells), and a dialog is a SEPARATE LAYOUT ROOT that inherits the
        // caller's composition locals — the selection registrar among them. The
        // dialog's words joined the conversation's selection, and the first mouse
        // press on them (the confirm's own label) started a selection that maps
        // every selectable into the container: "layouts are not part of the same
        // hierarchy", and the desktop closed (2026-12-06; in every desktop since
        // 2.14.0). AROUND THE CALL, so every slot — the question and both buttons
        // — is covered. QueuedBubbleTest presses it with a mouse; the rule for
        // every overlay is OverlaysDisableSelectionTest.
        DisableSelection {
            AlertDialog(
                onDismissRequest = { asking = false },
                text = {
                    Text(
                        if (words != null) QueuedEdits.EMPTY_ASK else QueuedEdits.DELETE_ASK,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                confirmButton = {
                    // While another one is changed there is nothing to be deleted, for some seconds. What is open closes
                    // once this is done.
                    TextButton(
                        enabled = actions.enabled, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        onClick = {
                            asking = false
                            host?.delete(ev)
                        },
                    ) { Text("Delete") }
                },
                dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
            )
        }
    }
}

/** So often a message is asked back while no answer comes, and so long between them, longer each time. */
private const val ASK_TIMES = 4
private const val ASK_AGAIN_MS = 600L

private val QUIET_PAD = PaddingValues(horizontal = 8.dp, vertical = 0.dp)

/**
 * The two buttons at the end of the line, or one under the other in a window so narrow, with letters so large, that there
 * is no room for both: for the longest the second one ever says, so that nothing moves once it says that. [onHigh] hears
 * how high that is.
 */
@Composable
private fun AtTheEnd(onHigh: (Int) -> Unit, buttons: @Composable () -> Unit) {
    val measure = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    Layout(buttons, Modifier.fillMaxWidth()) { both, limits ->
        val (first, second) = both.map { it.measure(limits.copy(minWidth = 0, minHeight = 0)) }
        val longest = measure.measure(QueuedEdits.DELETING, style, maxLines = 1).size.width + (QUIET_PAD.calculateLeftPadding(layoutDirection) + QUIET_PAD.calculateRightPadding(layoutDirection)).roundToPx()
        val beside = first.width + maxOf(second.width, longest) <= limits.maxWidth
        val high = if (beside) maxOf(first.height, second.height) else first.height + second.height
        onHigh(high)
        layout(limits.maxWidth, high) {
            // The keyboard goes from one to the next in the order in which they are placed.
            val end = limits.maxWidth - second.width
            if (beside) first.placeRelative(end - first.width, (high - first.height) / 2) else first.placeRelative(limits.maxWidth - first.width, 0)
            second.placeRelative(end, if (beside) (high - second.height) / 2 else first.height)
        }
    }
}

/**
 * One of the two buttons under the words. While there is nothing for it to do it is still there, and keeps the keyboard when
 * that is on it. [tells]: it says what is being done just now, to be read, and heard by whoever has it read to them.
 */
@Composable
private fun Press(what: String, enabled: Boolean, tells: Boolean = false, onClick: () -> Unit) = TextButton(
    onClick = { if (enabled) onClick() },
    modifier = Modifier.semantics {
        if (!enabled) disabled()
        if (tells) liveRegion = LiveRegionMode.Polite
    },
    colors = ButtonDefaults.textButtonColors().run { if (enabled) this else copy(contentColor = if (tells) MaterialTheme.colorScheme.onSurfaceVariant else disabledContentColor) },
    contentPadding = QUIET_PAD,
) { Text(what, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false) }

/** Tab goes on to the buttons, as in the message box. */
@Composable
private fun Modifier.leftByTab(): Modifier {
    val focus = LocalFocusManager.current
    return onPlain(Key.Tab) { focus.moveFocus(if (it.isShiftPressed) FocusDirection.Previous else FocusDirection.Next) }
}

/** Escape leaves the words, and the buttons under them as well, and [close]s them where nothing would be lost by that. */
@Composable
private fun Modifier.leftByEscape(close: (() -> Unit)?): Modifier {
    val focus = LocalFocusManager.current
    return onPlain(Key.Escape) { if (close != null) close() else focus.clearFocus() }
}

private fun Modifier.onPlain(key: Key, does: (KeyEvent) -> Unit): Modifier = onPreviewKeyEvent {
    val on = it.key == key && it.type == KeyEventType.KeyDown && !it.isCtrlPressed && !it.isAltPressed && !it.isMetaPressed
    if (on) does(it)
    on
}

/** What the bubble and the list have under the editor, at the most, and the line there that says what the session does. */
private val ROW_ENDS = 48.dp

/** So much is seen over the line somebody writes in: over the first one that is the edge of the field. */
private val AIR = 16.dp

/** So many frames in one place, and a list has come to rest. Whatever still moves after so many it was somebody's hand. */
private const val STILL = 3
private const val LONG = 40

/** A message that is still gone after this long is gone. */
private const val GONE_MS = 1_500L

/** Nothing is known of a session's messages for this long, or not that it is one of them: then it is none any more. */
private const val UNKNOWN_MS = 15_000L

/** A change that takes longer than this says that it is at work. */
private const val SLOW_MS = 1_000L

/** Where in a message that is open somebody writes. */
private class Caret {
    /** The place in the words, and how often it has moved there by itself, or with a key. */
    var at = 0
    var moves by mutableIntStateOf(0)

    /** Something is held down on the words. */
    var pressed = false

    /** So high are the buttons under them, in pixels. */
    var buttons = 0

    var layout: TextLayoutResult? = null
    var words: LayoutCoordinates? = null
    var all: LayoutCoordinates? = null

    /** From where to where its line goes, in pixels from the upper edge of [all]. Null: that is not known yet. */
    fun line(): ClosedFloatingPointRange<Float>? {
        val (inner, outer) = (words?.takeIf { it.isAttached } ?: return null) to (all?.takeIf { it.isAttached } ?: return null)
        val line = layout?.run { getCursorRect(at.coerceIn(0, layoutInput.text.length)) } ?: return null
        val top = outer.localPositionOf(inner, Offset(0f, line.top)).y
        return top..top + line.height
    }
}

/** The words of a message to write in: an [androidx.compose.material3.OutlinedTextField], which does not say where its lines are. [enabled] is only how it looks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WordsField(words: TextFieldValue, enabled: Boolean, caret: Caret, keys: Modifier, onWords: (TextFieldValue) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val colors = OutlinedTextFieldDefaults.colors()
    CompositionLocalProvider(LocalTextSelectionColors provides colors.textSelectionColors) {
        BasicTextField(
            words, onWords,
            keys.fillMaxWidth().heightIn(min = 56.dp).pointerInput(caret) {
                awaitPointerEventScope { while (true) caret.pressed = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } }
            },
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.38f)),
            onTextLayout = { caret.layout = it }, interactionSource = source, cursorBrush = SolidColor(scheme.primary),
        ) { inner ->
            OutlinedTextFieldDefaults.DecorationBox(
                words.text, { Box(Modifier.onGloballyPositioned { caret.words = it }, propagateMinConstraints = true) { inner() } },
                enabled, singleLine = false, VisualTransformation.None, source, colors = colors,
            )
        }
    }
}

/**
 * All of this in view when it is there first, with [under] under it. From then on, each time the edge under it comes up
 * over it, a keyboard or a bar, or a line more is in it, its buttons stay in view if they were, together with the line
 * somebody writes in.
 *
 * ⚠ THE LINE COMES FIRST. Of a message that is higher than the list there is no room for both: whoever wrote at its
 * beginning was taken to its end by every line more, and went on typing where they could not see it.
 *
 * ⚠ THE LIST DOES NOT DO THAT BY ITSELF. What gets higher in place is left where its head is ([Follow.opens]), and
 * the buttons under the words came out under the edge. And a keyboard takes along only who has the newest on screen:
 * the first of several messages that wait does not have to be that. What a reader has scrolled out of view stays
 * there: then it is this that moved, and not the edge.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.keptInView(under: Dp, host: QueuedMessageHost, caret: Caret): Modifier {
    val requester = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val (end, air) = with(LocalDensity.current) { under.toPx() to AIR.toPx() }
    // How often the edge has come up over it, or a line more has gone under that.
    var covered by remember { mutableIntStateOf(0) }
    val writing = remember { booleanArrayOf(false) }
    // Whether its buttons are in view wherever somebody has it.
    val shown = remember { booleanArrayOf(true) }
    // Where its head was, how much of its end was hidden, and how high it was.
    val last = remember { floatArrayOf(Float.NaN, 0f, 0f) }
    LaunchedEffect(requester, end) {
        suspend fun show(from: Float, to: Float) = requester.bringIntoView(Rect(0f, from, size.width.toFloat(), to))
        suspend fun show(all: Boolean, whole: Boolean = true) {
            val line = if (writing[0]) caret.line() else null
            val foot = size.height + end
            val from = (line?.run { start - air } ?: (size.height - caret.buttons).toFloat()).coerceAtLeast(0f)
            if (all && (line == null || foot - from <= host.room)) {
                if (whole && foot <= host.room) show(0f, foot)
                // Nothing goes anywhere for one that is higher than the list, and is over both of its edges.
                show(from, foot)
            } else if (line != null) show(from, line.endInclusive + end)
        }
        var before: Triple<Int, Int, Int>? = null
        snapshotFlow { Triple(covered, host.edges, caret.moves) }.collect { now ->
            val typed = before?.let { it.first == now.first && it.second == now.second } == true
            before = now
            val all = shown[0]
            // Out of the layout pass that told of it.
            withFrameNanos { }
            try {
                if (typed) { show(all, whole = false); return@collect }
                show(all)
                // ⚠ AND THE LIST THEN GOES BACK. When its edge comes up it keeps what has the keyboard in view by itself:
                // all of the words, and none of the buttons under them. So once more when it stands still.
                var was = last[0]
                var still = 0
                var frames = 0
                while (still < STILL && frames++ < LONG) {
                    withFrameNanos { }
                    if (last[0] == was) still++ else { still = 0; was = last[0] }
                }
                if (still == STILL) show(all)
            } catch (e: CancellationException) {
                // Another scroll took the list: that is not this collector ending.
                currentCoroutineContext().ensureActive()
            }
        }
    }
    return onFocusChanged { writing[0] = it.hasFocus }.bringIntoViewRequester(requester).onGloballyPositioned { c ->
        size = c.size
        caret.all = c
        val head = c.positionInWindow().y
        val hidden = head + c.size.height - c.boundsInWindow().bottom
        // What gets higher does so where they look, also when the words have come up into view with it by themselves. Of
        // the edge that comes up over it only the list knows whether it is for them, unless they write in it.
        if (last[2] > 0 && c.size.height > last[2] || writing[0] && abs(head - last[0]) < 1f && hidden > last[1]) covered++
        // Whoever scrolls down from its end takes that out of view, and has it there again. Nothing else moves its head down.
        if (hidden <= 0f) shown[0] = true else if (head - last[0] >= 1f && hidden > last[1]) shown[0] = false
        last[0] = head
        last[1] = hidden
        last[2] = c.size.height.toFloat()
    }
}

/**
 * What the last answer left to say, as the list's last row: one plain line, and
 * — when a retype stopped part-way — the words that could not be put back, with
 * Copy, so nobody loses them: they stay until Dismiss, whatever is edited after
 * that. Draws nothing when there is nothing to say.
 */
@Composable
fun QueuedEditNotes(controller: QueuedMessageController, onCopy: (String) -> Unit) {
    val (unsent, left) = controller.unsent to controller.left
    val (lost, failed) = controller.lost to controller.failed
    if (controller.more > 0) Text(if (controller.more == 1) "1 more message waits" else "${controller.more} more messages wait", style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp))
    if (controller.note == null && unsent.isEmpty() && left.isEmpty() && lost.isEmpty() && failed.isEmpty()) return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalAlignment = Alignment.End) {
        val told = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        controller.note?.let { Text(it, told, style = MaterialTheme.typography.labelMedium, color = muted) }
        for ((lead, words) in listOf(QueuedEdits.UNSENT_LEAD to unsent, QueuedEdits.LEFT_LEAD to left, QueuedEdits.LOST_LEAD to lost, QueuedEdits.FAILED_LEAD to failed)) if (words.isNotEmpty()) {
            Text(lead, told, style = MaterialTheme.typography.labelMedium, color = muted)
            words.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Row {
            val words = unsent + left + lost + failed
            if (words.isNotEmpty()) {
                TextButton(onClick = { onCopy(words.joinToString("\n\n")) }, contentPadding = QUIET_PAD) {
                    Text("Copy", style = MaterialTheme.typography.labelSmall)
                }
            }
            TextButton(onClick = { controller.dismiss() }, contentPadding = QUIET_PAD) {
                Text("Dismiss", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
