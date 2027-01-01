package com.silencelen.huginn.desktop

import com.silencelen.huginn.ui.LinkWords
import kotlinx.coroutines.CancellationException
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.ChatArrival
import com.silencelen.huginn.data.SendingMessage
import com.silencelen.huginn.ui.ChatStops
import com.silencelen.huginn.ui.ChatWentOn
import com.silencelen.huginn.ui.PageNumbers
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.chatMessagesGone
import com.silencelen.huginn.data.ChatDetail
import com.silencelen.huginn.data.ChatFast
import com.silencelen.huginn.data.ChatEvent
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.ModelChoice
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.QuestionDraft
import com.silencelen.huginn.ui.QuestionDraftBook
import kotlinx.serialization.json.JsonObject
import com.silencelen.huginn.ui.ModelLabels
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.data.Written
import com.silencelen.huginn.ui.SuggestionCue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The live layer of ONE open chat: its transcript, its metadata, and whatever the
 * current run has streamed since.
 *
 * THE HISTORY IS THE REAL CLAUDE CODE TRANSCRIPT, not the digest this daemon
 * persists — the same source the phone reads, and the same source a tmux
 * session's conversation is drawn from. The digest is a flat list of user /
 * assistant / tool lines, so a client rendering it structurally cannot show
 * thinking blocks, subagent groups or tool RESULTS: they are not in it. It is
 * still fetched, for the things only it knows (whether a run is live, where its
 * partial text ends, the model and effort that will apply to the next turn).
 *
 * The live SSE stream is still followed while a turn is in flight, because the
 * transcript is only written as blocks complete and a chat should show tokens as
 * they arrive.
 *
 * Created per open chat and cancelled when it closes, which is the whole reason
 * it is not part of [AppStore] — a run has a lifecycle and the store does not.
 * It closes later than its view where a message of it is still under way ([UnderWay]).
 */
class ChatController(
    private val client: HuginnClient,
    private val chatId: String,
    private val scope: CoroutineScope,
    /**
     * Where a REFUSED send's text goes — back into the composer's draft, so a
     * daemon 4xx (machine offline, mode refused) costs the user nothing typed.
     * The audit found the refused message sitting on screen as a delivered
     * bubble with busy() latched instead.
     */
    private val onRefusedSend: (String) -> Unit = {},
    /**
     * A session request was approved and the daemon created the session: the
     * shell refreshes its sessions list so the new one shows at once.
     */
    private val onSessionStarted: (name: String?) -> Unit = {},
    private val questionDraftBook: QuestionDraftBook = QuestionDraftBook(),
    /** Is told why a message was not sent, for where this chat's own lines are not seen. */
    private val saysAway: (String) -> Unit = {},
) {
    /**
     * What this chat's Claude is asking (appd 3.17): only `session` requests —
     * a chat run draws no dialogs. Seeded from the chat's record at open, kept
     * current by the stream's `questions` frames while a run is alive, and
     * re-read when a run ends.
     */
    private val _questions = MutableStateFlow<List<SessionQuestion>>(emptyList())
    val questions: StateFlow<List<SessionQuestion>> = _questions.asStateFlow()

    private val _answering = MutableStateFlow(false)
    val answering: StateFlow<Boolean> = _answering.asStateFlow()

    /** The daemon's refusal of the last answer (a create's 400, a 409), under the card. */
    private val _answerNote = MutableStateFlow<String?>(null)
    val answerNote: StateFlow<String?> = _answerNote.asStateFlow()

    val questionDrafts: StateFlow<Map<String, QuestionDraft>> = questionDraftBook.drafts
    fun setQuestionDraft(id: String, draft: QuestionDraft) = questionDraftBook.set(id, draft)

    /**
     * Answers one of the chat's questions through `POST /v1/chats/:id/questions/:qid`
     * with its fingerprint. A session request's create refusal comes back with
     * the question still waiting: the card stays, the note says why, the name can
     * be changed and Start pressed again. `gone`/`changed` drop the card.
     */
    fun answerQuestion(q: SessionQuestion, body: JsonObject) {
        val fp = q.fingerprint
        if (fp.isNullOrEmpty()) {
            _answerNote.value = "This cannot be answered safely from here. Open the chat again and look once more."
            return
        }
        if (_answering.value) return
        _answering.value = true
        _answerNote.value = null
        scope.launch {
            runCatching { client.answerChatQuestion(chatId, q.id, body, fp) }
                .onSuccess { r ->
                    when {
                        r.ok -> {
                            questionDraftBook.clear(q.id)
                            _questions.value = _questions.value.filterNot { it.id == q.id }
                            if (r.started == true) onSessionStarted(r.name)
                            refresh()
                        }
                        r.question != null -> {
                            // Still waiting: the create was refused for this name or
                            // directory. Redraw from the daemon's copy of the request.
                            // (Hoisted to a local: no smart cast across modules.)
                            val waiting: SessionQuestion = r.question ?: q
                            _questions.value = _questions.value.map { if (it.id == q.id) waiting else it }
                            _answerNote.value = r.error ?: "The session could not be created."
                        }
                        else -> {
                            if (r.reason == "gone" || r.reason == "changed") {
                                questionDraftBook.clear(q.id)
                                _questions.value = _questions.value.filterNot { it.id == q.id }
                            }
                            _answerNote.value = r.error ?: "It was answered or withdrawn in the meantime."
                        }
                    }
                }
                .onFailure { e -> _answerNote.value = LinkWords.of(e, "Could not answer.") }
            _answering.value = false
        }
    }

    private val _detail = MutableStateFlow<ChatDetail?>(null)
    val detail: StateFlow<ChatDetail?> = _detail.asStateFlow()

    /** The conversation itself. Null until the first read settles. */
    private val _page = MutableStateFlow<TranscriptPage?>(null)
    val page: StateFlow<TranscriptPage?> = _page.asStateFlow()

    /** The answer being written right now, before it lands in the transcript. */
    private val _partial = MutableStateFlow("")
    val partial: StateFlow<String> = _partial.asStateFlow()

    private val _written = MutableStateFlow(Written())
    /** What is finished of the answer, and not in [page] yet. */
    val written: StateFlow<Written> = _written.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /** What the run is doing this instant — the last tool, or "thinking". */
    private val _activity = MutableStateFlow<String?>(null)
    val activity: StateFlow<String?> = _activity.asStateFlow()

    /**
     * Why the CONVERSATION could not be read, when it could not.
     *
     * Kept apart from [notice] because they are drawn in different places for a
     * reason the phone learned the hard way: a failed load that renders as the
     * pristine empty state looks exactly like a chat that has never run, which
     * reads as data loss. This one replaces the transcript; a notice never does.
     */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** The outcome of something the reader asked for — a refused delete, a failed rename. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()
    fun dismissNotice() { _notice.value = null }

    /**
     * What was waiting when somebody stopped the run, and was not sent then: the server drops it and says so on the chat's page. The view offers
     * to put it back into the message box.
     */
    private val _unsent = MutableStateFlow<List<String>>(emptyList())
    val unsent: StateFlow<List<String>> = _unsent.asStateFlow()

    fun dismissUnsent() { _unsent.value = emptyList() }

    /** The page as it was when Stop was pressed, until one after it says what became of the messages that waited there. */
    private var atStop: List<TranscriptEvent>? = null

    private fun List<TranscriptEvent>.waiting() = filter { it.queued && it.kind == "user" && !it.text.isNullOrBlank() }

    private fun afterStop(now: List<TranscriptEvent>) {
        val then = atStop ?: return
        if (_running.value) return
        atStop = null
        fun List<TranscriptEvent>.sent(words: String?) = count { it.kind == "user" && !it.queued && it.text == words }
        val still = now.waiting().mapTo(HashSet()) { it.pendingId }
        _unsent.value = then.waiting().filter { it.pendingId !in still && now.sent(it.text) <= then.sent(it.text) }.mapNotNull { it.text }
    }

    /** Set once the chat is gone, so the shell can stop showing it. */
    private val _deleted = MutableStateFlow(false)
    val deleted: StateFlow<Boolean> = _deleted.asStateFlow()

    /** Models the installed CLI offers, so the picker cannot go stale. */
    private val _models = MutableStateFlow<List<ModelChoice>>(emptyList())
    val models: StateFlow<List<ModelChoice>> = _models.asStateFlow()

    /**
     * A message that has been posted but is not in the transcript yet.
     *
     * Without it the composer clears and NOTHING appears until the run's first
     * block completes — the message the user just sent is simply not on screen
     * while Claude answers it, which reads as the send having failed. The
     * transcript is still the rendered truth: this is cleared the moment a read
     * comes back carrying the same text, so the bubble is replaced rather than
     * duplicated.
     */
    private val _pendingSend = MutableStateFlow<String?>(null)

    /** What [pendingSend] says, with how often those words were there before: that one is not this one. */
    private var onItsWay: SendingMessage? = null

    val pendingSend: StateFlow<String?> = _pendingSend.asStateFlow()

    /** Suggested next messages. The rule for when to ask lives in `:core`. */
    private val cue = SuggestionCue(scope) { client.chatSuggestions(chatId).suggestions }
    val suggestions: StateFlow<List<String>> = cue.suggestions

    private var streamJob: Job? = null
    private var loadJob: Job? = null

    /** What [send] has answered for the message that [streamJob] carries. */
    private var there: CompletableDeferred<Boolean>? = null

    /**
     * That message: its [words], the name [mid] that it went with, and how often the words stood in this chat [before] it was sent ([ChatArrival]). ⚠ [pendingSend] only
     * shows it, and shows it no more where the page seems to have it: that is no answer of the server's.
     */
    private class Carried(val words: String, val mid: String, val before: Int?)
    private var carried: Carried? = null

    /** How often [words] stand here now. Null: nobody knows, for the conversation has not been read, and the chat's record does not say that there is none. */
    private fun timesBefore(words: String): Int? =
        ChatArrival.before(_page.value, words, new = _detail.value?.let { it.turns == 0 && it.claudeSessionId == null && it.messages.isEmpty() } == true)

    /** Guards the reattach loop from becoming an unbounded retry against a dead route. */
    private var reattempts = 0

    /**
     * Whether the current flow has streamed anything at all. A Failure as the
     * VERY FIRST event is the shape of an HTTP refusal (the daemon said no
     * before any run started) — terminal, not reattachable.
     */
    private var sawStream = false

    /**
     * Everything that means "a turn is in flight". Suggestions, the queue tag and
     * the composer's placeholder all key off it, so it is one definition rather
     * than three that drift.
     */
    fun busy(): Boolean =
        _running.value || _partial.value.isNotEmpty() || _activity.value != null || _pendingSend.value != null

    /**
     * Settles once the chat's record ([refresh]) has answered at open.
     *
     * ⚠ THE HISTORY DOES NOT WAIT FOR IT. Opening a chat read its record (which
     * also carries the chat's whole message digest, unread here) and only then
     * its transcript: two round trips one after the other before the
     * conversation could draw. The transcript read now goes at once, and only
     * what needs the record waits for it: telling a gone conversation from one
     * that never ran, and the suggestion cue's "is a run going".
     */
    private val recordRead = CompletableDeferred<Unit>()

    private var started = false

    /** Its view is there. One that has gone with a message under way comes back to the same one, and what the chat is by now is read again. */
    fun start() {
        scope.launch {
            loadTranscript()
            val read = refresh()
            recordRead.complete(Unit)
            if (read) attachIfRunning() else if (!unknown) looksAgain(LOOK_STEP_MS)
        }
        if (started) return
        started = true
        readModels()
    }

    /** What there is to choose from: once it has been read, that will do. Nothing waits for it, and there is one such read at a time: the last one may hang. */
    private fun readModels() {
        if (_models.value.isNotEmpty()) return
        reading?.cancel()
        reading = scope.launch { runCatching { client.models() }.onSuccess { _models.value = it } }
    }

    private var reading: Job? = null

    /**
     * The metadata: running, mode, model, effort, and where a live run has got to. Says whether it could be read.
     *
     * @param quiet nobody is told where it could not be read. That there is no such chat is an answer, and told.
     */
    suspend fun refresh(quiet: Boolean = false, before: () -> Unit = {}): Boolean {
        val read = runCatching { client.chat(chatId) }
        // Cut off, for one that is asked after it: that is no answer, and nothing that could not be loaded.
        if (read.exceptionOrNull() is CancellationException) return false
        before()
        unknown = (read.exceptionOrNull() as? HuginnClient.HuginnException)?.code == 404
        // What was last read of it is over as well: nothing runs, and nobody can answer what it asked.
        if (unknown) { _detail.value = _detail.value?.copy(running = false); _questions.value = emptyList() }
        read
            .onSuccess {
                if (notRead != null && _notice.value == notRead) _notice.value = null
                notRead = null
                _detail.value = it
                _questions.value = it.questions
                // What this chat is being sent is not there yet, and will be.
                _running.value = it.running || there?.isActive == true
                // The record says what became of it, and shows it from here on: see [ChatStops]. While the server has not answered, the same words in there are of an earlier one.
                if (there?.isActive != true && _pendingSend.value?.let { sent -> ChatStops.over(it.messages, sent) } == true) _pendingSend.value = null
            }
            .onFailure { if (!quiet || unknown) { notRead = if (unknown) "This chat has been deleted." else LinkWords.of(it, "This chat could not be loaded."); _notice.value = notRead } }
        return read.isSuccess
    }

    /** What was last said of a record that could not be read. */
    private var notRead: String? = null

    /** The server has no such chat. */
    private var unknown = false

    /**
     * Whether this chat's messages are GONE rather than absent.
     *
     * ⚠⚠ THE 409 IS TWO FACTS. The transcript route answers it both for "this
     * chat has not run yet" and for "transcript not found for this chat" — the
     * second being Claude Code sweeping its own JSONL on its own schedule — and
     * this controller read both as the first, seeding an empty page. A chat whose
     * list row still quotes its last answer therefore opened under the
     * brand-new-chat placeholder, telling the reader a conversation they can see
     * quoted two panes away never happened. See [chatMessagesGone], which is in
     * `:core` because the phone had the identical bug for the identical reason.
     */
    private val _messagesGone = MutableStateFlow(false)
    val messagesGone: StateFlow<Boolean> = _messagesGone.asStateFlow()

    /**
     * Reads the conversation.
     *
     * A 409 is the ONLY failure that means "there is nothing to draw" — and WHICH
     * nothing is [_messagesGone]'s question. Everything else is a failure to read
     * history that does exist, and must not be drawn as its absence.
     */
    fun loadTranscript() {
        loadJob?.cancel()
        loadJob = scope.launch {
            val asked = _written.value
            val read = runCatching { client.chatTranscript(chatId) }
            read.onSuccess {
                // What is decided about a page lands BEFORE the page: see the
                // refused branch below.
                _error.value = null
                _messagesGone.value = false
                _page.value = it.copy(events = PageNumbers.goOn(_page.value?.events.orEmpty(), it.events))
                _written.update { w -> w.landed(it.events, asked) }
                afterStop(it.events)
                val pending = _pendingSend.value
                if (pending != null && onItsWay?.arrived(it) == true) {
                    _pendingSend.value = null
                }
            }
            // The rest reads the chat's record: see [recordRead].
            recordRead.await()
            read
                .onSuccess { cue.onTurnBoundary(it.nextOffset, busy()) }
                .onFailure { e ->
                    val refused = e is HuginnClient.HuginnException && e.code == 409
                    if (_page.value == null) {
                        if (refused) {
                            // The chat's own record is what tells the two 409s
                            // apart: turns, or a Claude session id, is the
                            // daemon's own evidence that this chat ran.
                            val d = _detail.value
                            val hasRun = (d?.turns ?: 0) > 0 || !d?.claudeSessionId.isNullOrBlank()
                            // ⚠ THE DECISION FIRST, THEN THE PAGE. They are two
                            // flows, written from a worker thread, and a reader
                            // draws on the page: written page first, it can
                            // draw the old "never ran" under a chat that ran
                            // (ChatGoneDecidedFirstTest, ChatHistoryFirstTest).
                            _messagesGone.value = chatMessagesGone(hasRun, true)
                            _page.value = TranscriptPage()
                        } else {
                            _error.value = LinkWords.of(e, "This conversation could not be loaded.")
                        }
                    }
                }
        }
    }

    /** Retries after a failure the reader can see. */
    fun retry() {
        _error.value = null
        _page.value = null
        _messagesGone.value = false
        loadTranscript()
    }

    /**
     * Reattaches to a run that was already in flight when this view opened.
     *
     * SEED XOR REPLAY, never both. The digest carries `partialText` (what has been
     * written so far) and `seq` (where that text ends in the run's event stream).
     * With both, ask for what comes AFTER seq and start from partialText. Without
     * seq — an older daemon — there is no way to know where the text ends, so
     * replay the run from zero and start from an EMPTY buffer. Doing both renders
     * the answer twice, which is the exact bug this contract exists to prevent.
     */
    private fun attachIfRunning() {
        // ⚠ What carries a message is not cut off for this, or that is nowhere. It leads to the run by itself, as what follows it already does.
        if (streamJob?.isActive == true) return
        reattempts = 0
        consume(reattachFlow() ?: return)
    }

    /**
     * The stream to follow to catch up with the run in the current digest, with
     * [_partial] seeded to match it — or null when nothing is running.
     *
     * One function because there are two callers (opening a view onto a running
     * chat, and recovering a dropped socket) and the seed rule must be identical
     * in both. It was written twice first, and the second copy is exactly where a
     * double-rendered answer would come from.
     */
    private fun reattachFlow(): Flow<ChatEvent>? {
        val d = _detail.value ?: return null
        if (!d.running) return null
        val seed = if (d.seq != null) d.partialText.orEmpty() else ""
        _written.update { it.again(_partial.value, seed, next = Written.nextBegan(_page.value?.events.orEmpty(), d.messages)) }
        _partial.value = seed
        return client.streamChat(chatId, since = d.seq ?: 0)
    }

    /**
     * Posts and follows the run. A chat already running QUEUES instead: the daemon
     * holds the message and delivers it when the current run ends, and the
     * transcript then carries it as a user message tagged `queued` — in place,
     * where it was typed, rather than as a banner about a message that is not
     * shown.
     *
     * What this gives back says whether the server has the message, once that is known. One that it has not got went to [onRefusedSend].
     */
    fun send(text: String, scratchpadId: String? = null): Deferred<Boolean> {
        val there = CompletableDeferred<Boolean>()
        val body = text.trim()
        if (body.isEmpty()) return there.apply { complete(true) }
        cue.clear()
        _unsent.value = emptyList()
        val mid = ChatArrival.newId()
        scope.launch {
            if (_running.value) {
                // The daemon composes the reference AT RECEIPT and stores the
                // composed text, so a queued message quotes the page as it read
                // when Send was pressed rather than when the queue drains.
                val before = timesBefore(body)
                runCatching { client.queueMessage(chatId, body, scratchpadId = scratchpadId, mid = mid) }
                    .onSuccess {
                        loadTranscript(); there.complete(true)
                        // Its run may have ended in between, and this one has begun another.
                        if (streamJob?.isActive != true && refresh()) attachIfRunning()
                    }
                    .onFailure {
                        if (it is CancellationException) throw it
                        if (HuginnClient.arrivalUnknown(it) && ChatArrival.look(client, chatId, body, wasRunning = true, before, mid)) {
                            _notice.value = HuginnClient.ARRIVED
                            loadTranscript()
                            there.complete(true)
                        } else {
                            // The box was cleared at Send, and this text stands nowhere else.
                            notSent(body, HuginnClient.notSent(it), there)
                        }
                    }
                return@launch
            }
            _partial.value = ""
            _notice.value = null
            _pendingSend.value = body
            onItsWay = SendingMessage.of(chatId, body, _page.value)
            _running.value = true
            // The silence between send and first token on a LOCAL chat is the
            // model LOADING — up to ~30s cold — and a bare spinner reads as
            // broken. Say what is actually happening; the first delta clears it.
            if (ModelLabels.isLocal(_detail.value?.model, _models.value)) {
                _activity.value = WAKING
            }
            reattempts = 0
            consume(client.sendMessage(chatId, body, scratchpadId = scratchpadId, mid = mid), Carried(body, mid, timesBefore(body)), there)
        }
        return there
    }

    private var looking: Job? = null

    /** That waits until it asks once more. */
    @Volatile private var waits = false

    /** What the list of the chats says of this one: it may have gone on on another device. */
    fun heard(row: Chat) {
        val on = ChatWentOn.since(_detail.value ?: return, row)
        when {
            streamJob?.isActive != true -> if (on && (looking?.isActive != true || waits)) looksAgain()
            // Its run is over, and what follows that would have said so: the connection is dead, as after the computer has slept. That is found out only after a minute.
            on && !row.running && there?.isActive != true -> { streamJob?.cancel(); looksAgain() }
            // What follows it tells of all but of what waits for its end.
            _page.value?.let { ChatWentOn.waiting(it.events) != row.pending } == true -> loadTranscript()
        }
    }

    /** The computer has slept. No connection outlives that, and nobody is told: its run is followed over another one. What carries a message goes on. */
    fun afresh() {
        val follows = streamJob?.isActive == true
        if (there?.isActive == true || !follows && !(looking?.isActive == true && waits)) return
        if (follows) streamJob?.cancel()
        looksAgain()
    }

    /**
     * Nobody knows whether a message is there, and whoever is told so looks here for it. So the conversation is read again once the link is back, however long
     * that takes, and its run is followed where there is one.
     *
     * @param first it begins only after so long
     */
    private fun looksAgain(first: Long = 0) {
        looking?.cancel()
        waits = false
        looking = scope.launch {
            delay(first)
            var times = 0
            while (!refresh(quiet = true)) {
                // It was deleted meanwhile, on another device: nothing of it is at work.
                if (unknown) { if (_running.value && streamJob?.isActive != true) givesUp(); return@launch }
                ensureActive()
                waits = true
                delay(LOOK_STEP_MS * minOf(++times, LOOKS))
                waits = false
                if (times == LOOKS && _running.value && streamJob?.isActive != true) givesUp()
            }
            // The page is asked for after that, see [Written.again].
            if (_running.value) attachIfRunning() else { finished(_partial.value, over = true); _activity.value = null }
            loadTranscript()
            readModels()
        }
    }

    /** Its run may go on, and cannot be followed: whoever reads can write again. */
    private fun givesUp() {
        _running.value = false
        _activity.value = null
        _written.update { it.givenUp(_partial.value) }
        _partial.value = ""
        _pendingSend.value = null
        loadTranscript()
    }

    private fun notSent(words: String, why: String, there: CompletableDeferred<Boolean>?) {
        onRefusedSend(words)
        _notice.value = why
        saysAway(HuginnClient.notSent(why))
        there?.complete(false)
    }

    fun cancel() {
        val then = _page.value?.events.orEmpty()
        scope.launch {
            val tried = runCatching { client.cancelChat(chatId) }
            if (tried.isSuccess && then.waiting().isNotEmpty()) atStop = then
            val read = refresh()
            // Pressed as the answer ended there was nothing left to stop, and what they wanted is so. That the chat has been deleted is said already.
            tried.onFailure { if (_running.value && !unknown) _notice.value = "Could not stop this: ${LinkWords.of(it, "the server did not answer")}" }
            // What follows a run tells of its end at once. Where it has not, its connection is dead, as after a change of networks, and half of the answer would stand here twice until that is found out.
            // ⚠ Only by a record that has been read now: for a run that was begun here it still says that there is none.
            val follows = streamJob?.takeIf { (read || unknown) && it.isActive && there?.isActive != true && _detail.value?.running == false } ?: return@launch
            delay(LOOK_STEP_MS)
            if (streamJob === follows && follows.isActive && there?.isActive != true && _detail.value?.running == false) { follows.cancel(); looksAgain() }
        }
    }

    /**
     * Model, effort and mode for the NEXT turn — the daemon fixes the flags when a
     * run spawns, so a turn already in flight keeps what it started with.
     *
     * An empty string clears the field back to the host's default, which is why
     * these are `String?` (absent) rather than blank meaning absent.
     */
    fun setOptions(model: String? = null, effort: String? = null, mode: String? = null, fast: ChatFast? = null) {
        scope.launch {
            runCatching { client.updateChat(chatId, model = model, effort = effort, mode = mode, fast = fast) }
                // Its answer is the chat's settings without its messages. What is held of those stays, with every stop in it.
                .onSuccess { now -> _detail.value = if (now.messages.isEmpty()) now.copy(messages = _detail.value?.messages.orEmpty()) else now }
                .onFailure { _notice.value = LinkWords.of(it, "Not changed.") }
        }
    }

    fun rename(title: String) {
        val next = title.trim()
        if (next.isEmpty()) return
        scope.launch {
            runCatching { client.renameChat(chatId, next) }
                .onSuccess { refresh() }
                .onFailure { _notice.value = LinkWords.of(it, "Not renamed.") }
        }
    }

    /**
     * Deletes the chat. The daemon REFUSES while a run is active (409, "cancel
     * first"), and that refusal is reported rather than swallowed: a delete button
     * that silently does nothing is worse than one that says why it did not.
     */
    fun delete() {
        scope.launch {
            runCatching { client.deleteChat(chatId) }
                .onSuccess { _deleted.value = true }
                .onFailure { _notice.value = LinkWords.of(it, "Not deleted.") }
        }
    }

    fun close() {
        streamJob?.cancel()
        streamJob = null
        loadJob?.cancel()
        loadJob = null
        looking?.cancel()
        cue.clear()
    }

    /**
     * Follows [initial] and, if the socket dies with the run still going, follows
     * its replacement — all inside ONE job.
     *
     * The reattach loop lives here rather than in the collector's tail calling
     * `consume` again: doing that made a coroutine cancel itself (`streamJob` at
     * that moment IS the running job) and then launch its successor from inside
     * its own dying body. It happened to work, and it is exactly the kind of thing
     * that stops working after an unrelated change.
     */
    private fun consume(initial: Flow<ChatEvent>, message: Carried? = null, sent: CompletableDeferred<Boolean>? = null) {
        streamJob?.cancel()
        there = sent
        carried = message
        streamJob = scope.launch {
            var flow: Flow<ChatEvent>? = initial
            while (true) {
                sawStream = false
                flow?.collect { ev -> apply(ev) }
                // It ended without a refusal: the server took what it carried.
                sent?.complete(true)
                // Completing without `done` means the socket went away mid-run.
                // The run is almost certainly still going on the host, so reattach
                // rather than leaving a frozen half-answer on screen — that is
                // what made every chat wedge after a laptop slept.
                if (!_running.value || reattempts >= MAX_REATTACH) break
                reattempts++
                delay(REATTACH_STEP_MS * reattempts)
                // Not read, its record says nothing, and is asked again. ⚠ Never the first flow a second time: that would send the message twice.
                val read = refresh()
                ensureActive()
                // It was deleted meanwhile, on another device: there is nothing to go on with.
                if (unknown) { givesUp(); return@launch }
                flow = if (read) reattachFlow() else null
                if (read && flow == null) {
                    // It is over by now, and the conversation has what it said: half of that stood here as if more were to come.
                    finished(_partial.value, over = true); _activity.value = null; _pendingSend.value = null
                    loadTranscript()
                    break
                }
                // What was finished while nobody followed is in the page, and nothing more is told of it.
                if (read) loadTranscript()
            }
            // Out of tries with the run still marked live: release the composer so
            // the reader can act, and read whatever did land.
            if (reattempts >= MAX_REATTACH) { givesUp(); looksAgain(LOOK_STEP_MS) }
        }
        // Whatever else ends it, before a word has come: the message is in its box.
        if (sent != null && message != null) streamJob?.invokeOnCompletion { if (sent.complete(false)) onRefusedSend(message.words) }
    }

    /** [text] is finished, and stands where it is until the page has it. */
    private fun finished(text: String, over: Boolean = false) { _written.update { (it + text).let { w -> if (over) w.ended() else w } }; _partial.value = "" }

    private suspend fun apply(ev: ChatEvent) {
        if (ev !is ChatEvent.Failure) { sawStream = true; there?.complete(true) }
        when (ev) {
            // The daemon persists the user's message BEFORE it starts the run, so
            // this is the first moment the transcript can carry it — and the
            // earliest the optimistic bubble can be retired for the real one.
            is ChatEvent.Started -> {
                _running.value = true
                _activity.value = "thinking"
                _written.update { it.ended() }
                loadTranscript()
            }
            // The chat is at work: another device has started that. The message waits there, and the loop that follows the stream asks for the run. The page has it from now
            // on, and it is shown as being on its way until that is read.
            ChatEvent.Queued -> { _running.value = true; _activity.value = null; loadTranscript() }
            is ChatEvent.Delta -> { _partial.value += ev.text; _activity.value = null }
            is ChatEvent.Assistant -> {
                // The block is complete, and the transcript is the richer source: re-read,
                // and keep this until that has it (see [Written]).
                finished(if (_partial.value.isBlank()) "" else ev.text.ifBlank { _partial.value })
                _activity.value = null
                loadTranscript()
            }
            is ChatEvent.ToolStart -> _activity.value = ev.name
            is ChatEvent.Tool -> { _activity.value = null; loadTranscript() }
            is ChatEvent.Result -> { _activity.value = null; loadTranscript() }
            is ChatEvent.Questions -> _questions.value = ev.questions
            // Somebody pressed Stop, here or somewhere else. The conversation says so (ChatStops), and it is no error.
            is ChatEvent.Failure -> if (ChatStops.isStop(ev.text)) {
                sawStream = true
                _activity.value = null
            } else {
                _activity.value = null
                val sent = carried?.takeIf { !sawStream && there?.isActive == true }
                // Its link broke before a word came back. Whether huginn has the message is looked up: called refused, it would stand
                // in the box again while its run is at work.
                if (sent != null && ev.sent != ChatEvent.Sent.NO) {
                    if (ev.sent == ChatEvent.Sent.YES || ChatArrival.look(client, chatId, sent.words, wasRunning = false, sent.before, sent.mid)) {
                        _notice.value = HuginnClient.ARRIVED
                        _pendingSend.value = null
                        there?.complete(true)
                        loadTranscript()
                        // `running` stays: the loop that follows the stream asks for the run, or finds it over.
                        return
                    }
                }
                if (sent != null) {
                    // Nothing streamed before this: the daemon REFUSED the send
                    // (a 4xx at the door — machine offline, mode not allowed).
                    // No run exists, so a reattach would only re-ask; the typed
                    // message goes back to the composer instead of sitting on
                    // screen as a delivered bubble with the spinner latched.
                    notSent(sent.words, ev.text, there)
                    _pendingSend.value = null
                    // Unless another one is there, which is followed then.
                    _running.value = _detail.value?.running == true
                    if (!_running.value && HuginnClient.arrivalUnknown(ev.text)) looksAgain()
                } else {
                    _notice.value = ev.text
                    // Mid-run failure, or the run could not be followed again just now: `running` is NOT cleared — a failure
                    // frame may precede a reattach, and blanking it would stop
                    // the reattach happening.
                }
            }
            ChatEvent.Done -> {
                _running.value = false
                _activity.value = null
                _pendingSend.value = null
                reattempts = 0
                // What was written of an answer that was stopped is in the chat's record. It stands here until that is, and not beside it.
                _written.update { it.ended() }
                refresh(before = { _partial.value = "" })
                loadTranscript()
            }
        }
    }

    private companion object {
        /** The pre-first-token cue on local chats; cleared by the first delta. */
        const val WAKING = "starting the local model"

        const val MAX_REATTACH = 5

        /** Linear, not exponential: five tries reach 15s, which is the right shape for a socket that may simply have blinked. */
        const val REATTACH_STEP_MS = 1_000L

        /** More than a minute, for a link that comes back. From then on it is asked for as seldom as the last of these times. */
        const val LOOKS = 8
        const val LOOK_STEP_MS = 2_000L
    }
}
