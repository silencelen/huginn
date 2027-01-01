package com.silencelen.huginn.desktop.notify

import com.silencelen.huginn.ui.DeskAnswer
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskCalls
import com.silencelen.huginn.ui.PromptWords
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * The buddy in the place of this computer's notifications: what the app has to say goes to it ([calls]), and it tells one after
 * the other on the desktop. Where it cannot come just now there is ONE ordinary notification for all of that, which goes again as
 * soon as the buddy is there. Where it does not stand in for them at all, everything goes where it went without it.
 *
 * @param ordinary the computer's own notifications
 * @param stands whether the buddy tells things on this desktop
 * @param telling whether it is at that ([com.silencelen.huginn.ui.DeskWalk.telling])
 * @param keeps nobody is there: what has happened is kept for whoever comes back, and only whoever waits is told of meanwhile
 * @param beside what [ordinary] does is done here, one after the other: it can take seconds, and a press on the buddy, or somebody who opens a session, is not to wait for that
 */
class DeskNotifier(
    private val ordinary: Notifier, private val calls: DeskCalls, private val stands: StateFlow<Boolean>, private val telling: StateFlow<Boolean?>, private val nonces: ActivationNonces,
    private val keeps: StateFlow<Boolean> = MutableStateFlow(false),
    private val beside: Executor = Executors.newSingleThreadExecutor { does -> Thread(does, "notifies").apply { isDaemon = true } },
) : Notifier {
    /** Over what there is to tell, and over the order in which [ordinary] is told of that. */
    private val lock = Any()

    /** What was to be posted for each of the calls, which one of them that was, what its question is known by now, and since when somebody has tried to read that. */
    private class Kept(val request: NotifyRequest, val nth: Long, val print: String?, val at: Long)
    private val kept = HashMap<String, Kept>()
    private var count = 0L

    /** The one ordinary notification there is for them: its key, and what it is about. */
    private class Up(val key: String, val of: List<DeskCall>)
    private var up: Up? = null

    override val name: String get() = ordinary.name
    override val healthy: Boolean get() = ordinary.healthy
    override val through: Notifier get() = ordinary.through
    override val supportsActions: Boolean get() = stands.value || ordinary.supportsActions
    override val supportsWithdraw: Boolean get() = stands.value || ordinary.supportsWithdraw

    override fun post(request: NotifyRequest): Unit = synchronized(lock) {
        val was = kept[request.key]
        // What it had still to tell stays with it also where it does not stand in any more, or it would tell the old one when it does again.
        if (was == null && !stands.value) return puts(request)
        // Asked again it is the same question only where it says all the same, and has not been over since.
        val same = was?.takeIf { plain(it.request) == plain(request) || typing(it.request, request) }
        // ⚠ And then it stays the one that was shown. Whoever types into it in the terminal makes another one of it with each letter, and has no
        // answer to it from here meanwhile (again): that would be typed there, too.
        // It is no other one either where nobody has read until now what it was, or could for no more than a moment. There was no answer to that,
        // so none can be meant for this. News of the same session was no question at all.
        val old = was?.takeIf { same != null || it.request.run { urgent && fingerprint == null && options.isEmpty() && actions.isEmpty() } && (it.request.unread || request.fingerprint != null && calls.now() - it.at <= UNREAD_MS) }
        val it = Kept(
            if (same == null) request else request.copy(options = same.request.options, fingerprint = same.request.fingerprint),
            old?.nth ?: ++count, request.fingerprint, at = if (old == null || old.request.unread) calls.now() else old.at,
        )
        kept[request.key] = it
        calls.post(callOf(it), read = old != null && same == null)
    }

    /**
     * An answer was pressed in the ordinary notification for [key], to the question [print]. That is gone from the screen with the press,
     * whether the answer gets there or not: whatever is asked after this is told of anew, also where it is the same.
     */
    fun pressed(key: String, print: String) = synchronized(lock) { if (kept[key]?.request?.fingerprint == print) ends(listOf(key)) }

    override fun withdraw(key: String) = synchronized(lock) {
        ends(listOf(key))
        takes(key)
    }

    /** Somebody else posts what there is from now on. What the buddy has still to tell is over all the same when it is. */
    val leaves: Notifier = object : Notifier {
        override val name: String get() = "none"
        override fun post(request: NotifyRequest) = Unit
        override fun withdraw(key: String) { if (synchronized(lock) { key in kept }) this@DeskNotifier.withdraw(key) }
    }

    /** The sessions whose question nobody has read yet, each as its turn comes, or all of them where all are to be seen at once. */
    val unread: Flow<String> = flow {
        var before = emptySet<DeskCall>()
        combine(calls.turns, calls.laidOut) { due, all -> if (all) due else due.take(1) }.collect { due ->
            val come = due - before
            before = due.toSet()
            for (call in come) synchronized(lock) { kept[call.key]?.request?.takeIf { it.unread && it.target.kind == TargetKind.SESSIONS }?.target?.id }?.let { emit(it) }
        }
    }

    /**
     * Has the question that is told [read] again every now and then, for as long as it is: its session can be asking the next one by now, with
     * no digest in between, and then the old one would be there for good. [read] is told the session, and whether that question still stands.
     */
    suspend fun looksAgain(read: suspend (session: String, still: () -> Boolean) -> Unit): Unit = combine(calls.turns.map { it.firstOrNull() }, telling, stands) { call, telling, stands -> call?.takeIf { telling == true && stands } }
        .distinctUntilChanged().collectLatest { call ->
            val session = synchronized(lock) { call?.takeIf { it.asks }?.let { kept[it.key] }?.request?.takeIf { it.key == it.target.key && it.target.kind == TargetKind.SESSIONS && it.target != NavTarget.SESSION_LIST } }?.target?.id ?: return@collectLatest
            while (true) {
                delay(AGAIN_MS)
                read(session) { synchronized(lock) { kept[call?.key]?.nth == call?.nth } }
            }
        }

    /** All that was in the one notification has been seen: a press on it has brought up where all of that is. */
    fun seen() = synchronized(lock) { up?.takeIf { it.key == ALL }?.let { all -> ends(all.of.flatMap { it.of }) } ?: Unit }

    /**
     * The link that a press stands for, on [answer] of what it tells, or on that itself (null). It has a nonce of its own from this
     * moment, as the first one may be hours old by the time somebody is told. Null: there is nothing to it any more.
     *
     * ⚠ AN ANSWER IS ONE TO THE VERY QUESTION THAT WAS SHOWN. The next one of the same session is there a moment before the bubbles
     * of the last one are gone, and may be in the same words.
     */
    fun link(call: DeskCall, answer: String?): String? = synchronized(lock) {
        val last = kept[call.of.lastOrNull { it in kept } ?: return null] ?: return null
        if (answer != null && last.nth != call.nth) return null
        val request = again(last)
        val nonce = request.nonce
        val option = request.options.firstOrNull { optionId(it) == answer }
        val action = request.actions.withIndex().firstOrNull { (n, _) -> actionId(n) == answer }?.value
        val print = request.fingerprint
        // Of many things that have happened the last one is what comes up, and all of them have been told.
        ends(call.of)
        if (option != null && nonce != null && print != null) Activations.answerUrl(request.target.id, option.number, print, nonce)
        else action?.url ?: Activations.openUrl(request.target, nonce)
    }

    /** Whether somebody types into one of the answers to [was] in the terminal, and that is all that is new in [now]. */
    private fun typing(was: NotifyRequest, now: NotifyRequest) =
        plain(was).copy(options = emptyList()) == plain(now).copy(options = emptyList()) && was.options.map { it.number } == now.options.map { it.number } && was.options.zip(now.options).count { (a, b) -> a != b } == 1

    /** What there is to be seen of [request]. All else can be another one each time it is posted. */
    private fun plain(request: NotifyRequest) = request.copy(nonce = null, fingerprint = null, actions = request.actions.map { it.copy(url = "") })

    private fun ends(keys: List<String>) { kept -= keys.toSet(); calls.over(keys) }

    /** Sees to it that somebody says what there is, for as long as the app runs. */
    suspend fun live(): Unit = combine(calls.turns, telling, stands, keeps) { due, telling, stands, keeps -> Triple(due.isNotEmpty(), if (stands) telling else false, stands && keeps) }.collectLatest { (any, telling, keeps) ->
        // It may not have looked yet whether it can come. And several who ask at the same moment are told of once.
        if (any && telling != true) delay(if (telling == null) WAIT_MS else SETTLE_MS)
        // Whoever has come since then is told of with the next of these, in their turn.
        synchronized(lock) { ordinarily(if (telling == true || !any) emptyList() else calls.due().filter { it.asks || !keeps }) }
    }

    /** What is to be done so that there is one notification for all who wait, and one for the news, which is told with that. */
    private fun ordinarily(due: List<DeskCall>) {
        val (asks, news) = due.map { call -> call.copy(of = call.of.filter { it in kept }) }.filter { it.of.isNotEmpty() }.partition { it.asks }
        if (news.isNotEmpty()) {
            val all = news.flatMap { it.of }
            val last = again(kept.getValue(all.last()))
            val names = all.map { calledIn(kept.getValue(it).request) }.distinct()
            puts(if (all.size == 1) last else last.copy(key = DeskCalls.NEWS, title = "${all.size} things have happened", body = names.joinToString().take(NotifyRouter.BODY_ROOM), actions = emptyList(), nonce = noticed(DeskCalls.NEWS, last.target)))
            ends(all)
        }
        val was = up
        if (asks == was?.of.orEmpty()) return
        // Fewer than there were: nobody has to hear that.
        val more = was == null || asks.any { it !in was.of }
        val key = if (asks.size == 1) asks[0].key else ALL.takeIf { asks.isNotEmpty() }
        if (was != null && was.key != key) takes(was.key)
        up = key?.let { Up(it, asks) }
        if (key == null || key == ALL && was?.key == ALL && asks.map { it.key } == was.of.map { it.key }) return
        puts(when (asks.size) {
            1 -> again(kept.getValue(key)).copy(quiet = !more)
            else -> NotifyRequest(ALL, "${asks.size} need you", asks.joinToString { it.name }.take(NotifyRouter.BODY_ROOM), urgent = true, NavTarget.SESSION_LIST, nonce = noticed(ALL, NavTarget.SESSION_LIST), quiet = !more)
        })
    }

    /**
     * Has [request] posted by [ordinary], with what it is about in its words, and with its answers only where it has room for all of that,
     * and each of them only where a button has room for it. Whoever needs an answer that is not there can go and see. Where posting it turns
     * out not to work it goes through what is left.
     */
    private fun puts(request: NotifyRequest) = beside.execute {
        // It has a few rows only, and none of them for nothing.
        val words = PromptWords(request.about, request.body, whole = !request.partly).closer()
        val may = request.options.takeIf { words.whole && words.fitsIn(NotifyRouter.BODY_ROOM, NotifyRouter.BODY_ROWS, NotifyRouter.BODY_ROW) }.orEmpty().take(MAX_ANSWER_BUTTONS).filter { it.onButton().length <= ANSWER_ROOM }
        // ⚠ Windows keeps what is urgent on the screen only while it has a button.
        val shows = ordinary.supportsActions && request.urgent && request.actions.isEmpty() && (may.isEmpty() || may.size < request.options.size)
        val said = request.copy(
            body = words.inOne(NotifyRouter.BODY_ROOM), options = may,
            actions = if (shows) listOf(ToastAction("Show me", Activations.openUrl(request.target, request.nonce))) else request.actions,
        )
        val by = ordinary.through
        ordinary.post(said)
        if (ordinary.through !== by) ordinary.post(said)
    }

    private fun takes(key: String) = beside.execute { ordinary.withdraw(key) }

    private fun noticed(key: String, target: NavTarget): String? = if (ordinary.supportsActions) nonces.issue(key, ActivationNonces.Grant.Notice, target) else null

    /** That to be shown once more, with a nonce from now. Where there is none any more, or somebody is at its answers, it can only be opened. */
    private fun again(it: Kept): NotifyRequest {
        val request = it.request
        val nonce = nonces.renew(request.key) ?: return request.copy(nonce = null, options = emptyList(), actions = emptyList())
        return request.copy(nonce = nonce, options = request.options.takeIf { _ -> it.print == request.fingerprint }.orEmpty(), actions = request.actions.map { it.copy(url = Activations.with(it.url, nonce)) })
    }

    private fun callOf(it: Kept): DeskCall {
        val of = it.request
        // Nobody says yes to something of which they have been shown a part.
        val may = of.options.takeIf { !of.partly && !of.fingerprint.isNullOrEmpty() && !of.nonce.isNullOrEmpty() }.orEmpty()
        return DeskCall(
            of.key, of.title, of.body, asks = of.urgent, name = calledIn(of), more = may.size > MAX_ANSWER_BUTTONS, about = of.about, ends = of.ends, nth = it.nth, print = of.fingerprint?.ifEmpty { null },
            answers = may.take(MAX_ANSWER_BUTTONS).map { DeskAnswer(optionId(it), it.label) } + of.actions.mapIndexed { n, it -> DeskAnswer(actionId(n), it.label) },
            session = sessionOf(of), chat = of.target.id.takeIf { _ -> of.target.kind == TargetKind.CHATS },
        )
    }

    private fun optionId(option: AnswerOption) = "${option.number}"
    private fun actionId(n: Int) = "do $n"

    /** Who that is about, in a word. */
    private fun calledIn(request: NotifyRequest) = sessionOf(request) ?: request.title

    private fun sessionOf(request: NotifyRequest): String? = request.target.takeIf { it.kind == TargetKind.SESSIONS && it != NavTarget.SESSION_LIST }?.id

    companion object {
        /** The one for all who wait. */
        const val ALL = "buddy:all"

        /** So long it may take until the buddy has looked whether it can come. */
        const val WAIT_MS = 8_000L

        /** Whoever asks within this is told of together with the one before. */
        const val SETTLE_MS = 400L

        /** Where a question can be read only after more than this, it may be another one by then. */
        const val UNREAD_MS = 60_000L

        /** So often what is told is read again. */
        const val AGAIN_MS = 10_000L
    }
}
