package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.DraftBook
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SentTo
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.attach.AttachmentController
import com.silencelen.huginn.ui.BoxText
import com.silencelen.huginn.ui.TakeResult
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * WHAT SOMEBODY HAS SENT BELONGS TO THE APP, and not to the view that it was typed in. A message waits for its files, and for the one before it, and whoever has pressed Enter
 * goes on to something else meanwhile. Given up with its view, it went without its files or not at all, and a chat that was opened again knew nothing of it.
 *
 * So each conversation has a [Desk] here while it is open, and keeps it until the server has what was sent from there. Opened again by then, it is the same one.
 */
class UnderWay(
    /** The sessions that there are, or null while this app has not read them yet. */
    private val sessions: () -> List<Session>? = { null },
) {
    private val desks = ConcurrentHashMap<String, Desk>()

    /** Those with something under way whose key another one has: their session ended and the next one has its name, or it got a name that somebody had opened before this app knew why. */
    private val aside = ConcurrentHashMap.newKeySet<Desk>()

    /**
     * The desk of [key] for a view that is about to be drawn: the one that has something under way, or a new one, which [make] makes with what it says when it is given up. What is on its way to a
     * session that began at another time than [since] is none of this one's.
     */
    fun desk(key: String, since: Long? = null, make: (ended: (Desk) -> Unit) -> Desk): Desk {
        desks[key]?.takeIf { it.sending }?.let { had ->
            if (since == null || had.since == null || had.since == since) return had
            had.past = true; aside += had
        }
        return make { desks.remove(it.key, it); aside -= it }.also { it.since = since; desks[key] = it }
    }

    /** Whether a message for [key] is on its way. */
    operator fun contains(key: String): Boolean = desks[key]?.sending == true

    /** A session is called [to] from now on. What was sent to it goes there. */
    fun renamed(from: String, to: String) {
        val desk = desks.remove(DraftBook.sessionKey(from)) ?: return
        desk.name = to; desk.key = DraftBook.sessionKey(to)
        if (desks.putIfAbsent(desk.key, desk) != null) aside += desk
    }

    /** Somebody has ended [key]'s conversation, and with it what was to go there. Another one can have the same name after it, and begins with a desk of its own. */
    fun deleted(key: String) = (aside.filter { it.key == key && !it.past } + listOfNotNull(desks.remove(key))).forEach { it.deleted = true; it.drops() }

    /**
     * What the server has not answered by now is in its draft again, for whoever quits the app. What has not begun to go does not go any more. Of what is on its way
     * nobody can know whether it gets there: it is kept as well, for a message that is seen twice is better than one that is nowhere.
     */
    fun drops() { val known = sessions(); (desks.values + aside).forEach { it.drops(known) } }
}

/** What ONE conversation's message box works with: the files that are chosen there, and the messages that go from it. All of it is the window's thread's, where nothing else is said. */
class Desk(
    /** The chat, or the session as it is called by now. */
    @Volatile var name: String,
    /** Its draft in the [DraftBook]. */
    @Volatile var key: String,
    private val client: HuginnClient,
    on: CoroutineContext,
    /** Puts words that came back into a draft, by its key: [puts] makes of what it has what it has from then on. */
    private val toDraft: (key: String, puts: (String) -> String) -> Unit,
    /** Says something where it is seen, whatever is open. */
    private val says: (String) -> Unit,
    private val ended: (Desk) -> Unit,
    /** Says words that no draft can have: the session they were for is over, and the next one has its name. */
    private val lost: (name: String, words: String) -> Unit = { _, _ -> },
) {
    /** The view's thread, but not its life: this goes on without it. */
    val thread: CoroutineContext = on.minusKey(Job)
    val scope = CoroutineScope(thread + SupervisorJob())
    val files = AttachmentController(client, scope)

    /** What follows the chat. It is given up with this, and not with the view. */
    var chat: ChatController? = null

    /** What the session is seen by. It is given up with its view, and one that is opened again has another. */
    var session: SessionController? = null

    /** The same for the box on the screen, or null while there is none. */
    var box: (((String) -> String) -> Unit)? = null

    @Volatile internal var deleted = false

    /** When the session began that this is for, where that is known. ⚠ The next one can have its name: then this one is [past]. */
    @Volatile internal var since: Long? = null
    @Volatile internal var past = false

    /** A message, from Enter until the server has it or it is in its box again. */
    class Sent internal constructor(
        words: String,
        /** Whether it did not go at once: it had files to wait for, or the one before it. */
        val waited: Boolean,
        /** How the lines before it stood in its session: one that waits here for the one before it is behind that one there as well. */
        val lines: HuginnClient.LinesThen,
        /** The session that it is for. ⚠ The next one can have its name while the same box is open. */
        internal val to: SentTo,
    ) {
        /** What it says: as it goes, with the files that it goes with. */
        @Volatile var words: String = words

        /** What has become of its files. */
        var taken: TakeResult = TakeResult(emptyList())
            internal set

        internal val began = Job()
        internal val over = Job()
        internal val at = AtomicReference(At.WAITS)
    }

    internal enum class At { WAITS, GOES, GIVEN_BACK }

    private val sent = CopyOnWriteArrayList<Sent>()
    private var views = 0

    /** Whether it is on the screen. */
    val open: Boolean get() = views > 0
    val sending: Boolean get() = sent.isNotEmpty()

    fun opens() { views++ }

    /** Its view goes. What nobody has sent is given up with it, and everything once there is nothing under way. */
    fun leaves() {
        views--
        files.close()
        if (!open && !sending) ends()
    }

    private fun ends() {
        files.close(); chat?.close()
        ended(this)
        scope.cancel()
    }

    /**
     * Somebody has sent [words] with the files that are there now, or without them where they are not for it. [goes] is given the message once those are up, and comes back
     * when the server has it, or when it is in the box again. They go as they were sent, one after the other: each waits for the one before, but not for ever. [to]: the session, where it is one.
     */
    fun sends(words: String, withFiles: Boolean = true, to: SentTo = SentTo(name, since), goes: suspend (Sent) -> Unit) {
        val its = if (withFiles) files.claim() else emptySet()
        val before = sent.lastOrNull(); came = ""
        val now = Sent(words, waited = before != null || its.isNotEmpty(), client.linesNow(name), to).also { sent += it }
        scope.launch {
            try {
                // ⚠ From when that one began to go, and not from Enter: the third one would not wait for the second where the first takes long.
                if (before != null) { before.began.join(); withTimeoutOrNull(TURN_MS) { before.over.join() } }
                now.began.complete()
                now.taken = files.take(its)
                if (!now.at.compareAndSet(At.WAITS, At.GOES)) return@launch
                if (now.taken.failed.isNotEmpty()) files.failure.value?.let(::saysAway)
                goes(now)
            } finally {
                sent -= now; now.began.complete(); now.over.complete()
                if (!open && !sending) ends()
            }
        }
    }

    @Volatile private var given = false

    /** What has come back since something was sent from here last, where the draft still begins with it. */
    @Volatile private var came = ""

    /** [known]: the sessions that there are. What is for one that has another name is in that one's draft, and what is for none of them is said. */
    internal fun drops(known: List<Session>? = null) {
        val its = sent.filter { it.at.getAndSet(At.GIVEN_BACK) != At.GIVEN_BACK }
        if (!deleted && !given) its.forEach {
            val now = it.goesTo(known)
            if (now == null) lost(name, it.words) else puts(it.words, null, if (now == name) key else DraftBook.sessionKey(now))
        }
        given = true
    }

    /** What it is called that this message is for, or null where that is over. */
    private fun Sent.goesTo(known: List<Session>?): String? {
        val next = past || to.born != null && since != null && to.born != since
        if (known == null || to.born == null) return if (next) null else name
        if (!next) to.name = name
        return to.nameIn(known)
    }

    /**
     * [words] did not go. They are in the draft again, in front of what has been written since and behind what was sent before them and came back as well. And in the box if
     * there is one: or its next letter comes before it is drawn and writes over them.
     */
    fun back(words: String) {
        // Whoever deletes a conversation means what they wrote there as well. And whoever quits has been given it.
        if (!deleted && !given) puts(words, box)
    }

    private fun puts(words: String, box: (((String) -> String) -> Unit)?, key: String = this.key) {
        val before = came; val both = BoxText.cameBack(words, before, before)
        box?.invoke { BoxText.cameBack(words, it, before) }
        toDraft(key) { had -> BoxText.cameBack(words, had, before).also { came = if (it.startsWith(both)) both else words } }
    }

    /** As people know it. */
    val title: String get() = if (chat == null) name else chat?.detail?.value?.title?.takeIf { it.isNotBlank() } ?: "Chat"

    /** Says [line] of a message that was sent from here to whoever does not see it here. */
    fun saysAway(line: String) { if (!open && !deleted) says("“$title”: $line") }

    private companion object {
        /** So long a message waits for the one before it. Longer than that one takes at most: 20 s for its files, 68 to reach the server and hear nothing, 12 to look whether it is there. */
        const val TURN_MS = 120_000L
    }
}
