package com.silencelen.huginn.notify

import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.WaitWords
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskCalls
import com.silencelen.huginn.ui.PromptGate
import com.silencelen.huginn.ui.PromptWords
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

/** So many letters go into a notice. The system cuts what has more than a thousand. */
private const val ROOM = 900

/**
 * One session's question, as the phone's one notice tells of it.
 *
 * @param nth another one each time something else is asked, also where that is in the same words
 * @param says the question as whoever told of it had it: what stands there until it has been [read]
 * @param since when it began to wait
 * @param from when its turn can come at the earliest: one that was put [off] comes after who came meanwhile
 * @param prints all that the server knows it by. A push can have another one than the session's screen
 * @param sure [read] is from now. Else that is what was known of it some time ago, and nobody can answer that
 * @param tried it could not be read just now
 * @param sent an answer to it is on its way
 * @param seen its person has swiped it away
 * @param until until when it waits by the server's clock, where the server's push has said so
 */
@Serializable
data class Ask(
    val session: String, val nth: Long, val title: String, val says: String, val since: Long, val from: Long = since, val off: Boolean = false,
    val prints: Set<String> = emptySet(), val read: Read? = null, val sure: Boolean = false, val tried: Boolean = false,
    val sent: Boolean = false, val seen: Boolean = false, val until: Long? = null,
) {
    /**
     * What a session's screen says of it: what it is [about], what is asked, and the [answers] that one press can give. None of them where it
     * wants several.
     *
     * @param whole that is all of the question
     */
    @Serializable
    data class Read(val about: String = "", val asks: String = "", val whole: Boolean = false, val print: String = "", val answers: List<Answer> = emptyList(), val prints: Set<String> = emptySet(), val until: Long? = null)

    /**
     * Until when it waits by the server's clock, where its session waits only so long. Once its screen has been read that alone says so: a
     * key in the terminal stops the clock, and what the push said is not so any more.
     */
    val waitsUntil: Long? get() = if (read != null) read.until else until

    @Serializable
    data class Answer(
        val number: Int, val label: String,
        /** [label] is only its beginning, and nowhere beside it stands the rest: it is on no button. */
        val goesOn: Boolean = false,
    )

    private val words: PromptWords? get() = read?.run { PromptWords(about, asks, whole) }

    /** What a notice says of it. Of one that is too long for that the question is there to its end, and no more than a part of what it is about. */
    val text: String get() = words?.inOne(ROOM)?.takeIf { it.isNotBlank() }?.let { read -> waitsUntil?.let { "$read\n${WaitWords.notice(it, localTimeFormat(it))}" } ?: read } ?: says.ifBlank { "Waiting for your answer" }.take(ROOM)

    /** The same where there is one row for all of it. */
    val row: String get() = PromptWords.oneRow(text)

    /** The answers to it, if [text] is all of the question. */
    val answers: List<Answer> get() = read?.answers?.takeIf { sure && words?.fitsIn(ROOM) == true && read.whole }.orEmpty()
}

/**
 * All who ask something and wait for their person, told as ONE notice on a phone whose server has a buddy: one question, how many more there
 * are, and after an answer the next one. Whose turn it is, what changes and whether that is heard is decided here, without a phone.
 * The phone keeps a [State] from one time to the next, also over the end of the app.
 *
 * ⚠ NOBODY'S FINGER LANDS ON ANOTHER QUESTION. The one that is shown stays that while others come, and a press counts only for the one that
 * was shown for a moment before it. There is no button before the question has been read, or cannot be: else an answer would come to where
 * somebody is about to press another one.
 */
object AskTurns {
    /** What is put off comes again after this, as on the desktop. */
    const val LATER_MS: Long = DeskCalls.LATER_MS

    /** Whoever presses within this has aimed at what stood there before. The system has drawn what it was given by then. */
    const val AIMED_MS: Long = 1_000L

    /** Whoever asks the next thing within this after a sound comes without another one. */
    const val RANG_MS: Long = 5_000L

    /** What is heard may pop up over what the person does, where they have told their phone so, and is gone from there after this. */
    const val POPS_MS: Long = 10_000L

    /** A push for a question that this phone has found by itself comes within this. After that it is about another one, if in the same words. */
    const val LATE_MS: Long = 60_000L

    /** A phone has room for so many buttons under a notice. */
    const val BUTTONS: Int = 3

    /** What puts the question off, and what opens its session where there are more answers than are shown. No answer has such a number. */
    val LATER = Ask.Answer(0, "Later")
    val MORE = Ask.Answer(-1, "More…")

    /**
     * @param count the last [Ask.nth] that was given to anybody
     * @param rang when something was heard last, by the clock of [Up.at]
     * @param done those who were answered here, for as long as they are still said to wait
     */
    @Serializable
    data class State(val asks: List<Ask> = emptyList(), val up: Up? = null, val count: Long = 0, val rang: Long? = null, val done: List<Done> = emptyList()) {
        /** Those of whom the server may say that they wait, though their question has an answer from here. */
        val gone: Set<String> get() = asks.filter { it.sent }.mapTo(mutableSetOf()) { it.session } + done.map { it.session }
    }

    /** One whose question, by these [prints], was answered here. What it asks next it may ask at once, and then the server tells nobody. */
    @Serializable
    data class Done(val session: String, val title: String, val prints: Set<String>)

    /**
     * What is up, as the system was told.
     *
     * @param more so many more wait
     * @param offers the numbers of what is on its buttons, in their order
     * @param text stands for all that is written there
     * @param at since when that question is there with those buttons, by a clock that only goes forward
     * @param heard when it made a sound last, by the same clock
     */
    @Serializable
    data class Up(val nth: Long, val more: Int, val offers: List<Int>, val text: Int, val at: Long, val heard: Long? = null) {
        /** What tells it from every other one that may be there. */
        val stamp: String get() = "$nth $more $offers $text"
    }

    /** What is to be put up. [upTo]: whoever swipes it away has seen all up to that [Ask.nth]. */
    data class Notice(val ask: Ask, val more: Int, val offers: List<Ask.Answer>, val heard: Boolean, val upTo: Long, val stamp: String)

    /** @param notice null: what is up stays as it is, or there is [nothing] to be told of any more */
    data class Plan(val next: State, val notice: Notice?, val nothing: Boolean)

    /** What has happened, and whether it is news. */
    data class Change(val state: State, val news: Boolean = false)

    /** One who is told of in another way so far. */
    data class Told(val session: String, val title: String, val says: String)

    /** Those who have come since the server was [asked]. Where its answer does not name them that is no word of them. */
    fun late(was: State?, asked: Long, now: Long): Set<String> = was?.asks.orEmpty().filter { it.since in asked + 1..now }.mapTo(mutableSetOf()) { it.session }

    /**
     * What a look at the server means: who waits ([needing]), and by [fresh] who of them does so since the last look, with the title that has.
     *
     * @param asked when the server was asked. Who has come by a push since then may not be in its answer, and is not over for that
     * @param had those with a notice of their own that is up, which this one takes the place of: they are no news
     */
    fun look(was: State, needing: Set<String>, fresh: Map<String, String>, now: Long, had: List<Told> = emptyList(), asked: Long = now): Change {
        val still = was.asks.filter { it.session in needing || it.session in late(was, asked, now) }
        // One that is there already was told by a push that nobody could write down.
        val new = (had + fresh.map { (session, title) -> Told(session, title, "") }).filter { one -> still.none { it.session == one.session } }.distinctBy { it.session }
        val asks = still + new.mapIndexed { n, it -> Ask(it.session, was.count + n + 1, it.title, it.says, now) }
        val done = was.done.filter { one -> one.session in needing && asks.none { it.session == one.session } }
        return Change(was.copy(asks = asks, count = was.count + new.size, done = done), news = new.any { it.session in fresh })
    }

    /** The server's push that [session] asks something. [print]: what it knows that by, or nothing: then it is no word of one that has been seen. */
    fun pushed(was: State, session: String, title: String, says: String, print: String, now: Long, until: Long? = null): Change {
        val prints = setOf(print).filter { it.isNotBlank() }.toSet()
        val old = was.asks.firstOrNull { it.session == session }
        val same = old != null && !old.sent && now - old.since in 0 until LATE_MS && (if (prints.isEmpty()) !old.seen else old.prints.isEmpty() || print in old.prints)
        if (old != null && same) return Change(was.with(old.copy(title = title, says = says, prints = old.prints + prints, until = until ?: old.until)))
        val new = Ask(session, was.count + 1, title, says, now, prints = prints, until = until)
        // As on the desktop: it has the turn of the last one, if that could have been told of now.
        val asks = if (old == null) was.asks + new else was.asks.map { if (it === old) new.copy(from = if (old.waits(now)) minOf(old.from, now) else now) else it }
        return Change(was.copy(asks = asks, count = new.nth, done = was.done.filter { it.session != session }), news = true)
    }

    /**
     * What is on the screen of [session], whose last question was answered here. Another question is as new as any, though nobody has said
     * that there is one. With what was answered on it, or with nothing, it may still be at work on that.
     */
    fun next(was: State, session: String, read: Ask.Read, now: Long, tick: Long): Change {
        val last = was.done.firstOrNull { it.session == session }
        if (last == null || read.print.isEmpty() || read.prints.any { it in last.prints }) return Change(was)
        val new = Ask(session, was.count + 1, last.title, "", now, prints = read.prints, read = read, sure = true)
        return Change(was.copy(asks = was.asks.filter { it.session != session } + new, count = new.nth, done = was.done - last), news = was.rang?.let { tick - it in 0 until RANG_MS } != true)
    }

    /**
     * The question [nth] has been read on the screen of its session. Whether that is another one by now makes no difference: nobody could answer
     * it before. What says not which question it is may be there before the question is, and is read again.
     */
    fun read(was: State, nth: Long, read: Ask.Read): Change = Change(was.of(nth) { it.copy(read = read, sure = read.print.isNotEmpty(), prints = it.prints + read.prints) })

    /** The question [nth] cannot be read for now. Whoever is told of it can put it off. */
    fun unreadable(was: State, nth: Long): Change = Change(was.of(nth) { it.copy(tried = !it.sure) })

    /** Nobody has to be told of what [session] asks: it is answered, it has ended, or it is open in front of its person. */
    fun over(was: State, session: String): Change = Change(was.copy(asks = was.asks.filter { it.session != session }, done = was.done.filter { it.session != session }))

    /** What was put up at [at] the system has taken only at [tick]. */
    fun taken(was: State, at: Long, tick: Long): State = if (was.up?.at == at) was.copy(up = was.up.copy(at = tick)) else was

    /** Whether a press on what is shown for the question [nth] was meant for that. [tick]: that moment, by the clock of [Up.at]. */
    fun takes(was: State, nth: Long, tick: Long): Boolean = was.up?.let { it.nth == nth && tick - it.at >= AIMED_MS } == true

    /** Its answer is on its way. If the app ends before anybody knows what became of that, it is told of again. */
    fun sent(was: State, nth: Long): Change = Change(was.of(nth) { it.copy(sent = true) })

    /** What became of the answer: one that did not get [through] leaves the question where it was, and that may be another one by now. */
    fun answered(was: State, nth: Long, through: Boolean): Change {
        if (!through) return Change(was.of(nth) { it.copy(sent = false, sure = false, tried = false) })
        val one = was.asks.firstOrNull { it.nth == nth } ?: return Change(was)
        return Change(was.copy(asks = was.asks - one, done = was.done.filter { it.session != one.session } + Done(one.session, one.title, one.prints)))
    }

    fun later(was: State, nth: Long, now: Long): Change = Change(was.of(nth) { it.copy(from = now + LATER_MS, off = true, sure = false, tried = false) })

    /**
     * The notice was swiped away, and with it all up to [upTo]. But for what has come into it only just now, and for one that was put off and
     * has its time while the phone sleeps, so that no notice has it yet: that was not seen.
     */
    fun swiped(was: State, upTo: Long, now: Long, tick: Long): Change {
        fun saw(one: Ask) = one.nth <= upTo && !one.off && one.waits(now) && abs(now - maxOf(one.since, one.from)) >= AIMED_MS && (one.nth != was.up?.nth || takes(was, one.nth, tick))
        return Change(lost(was.copy(asks = was.asks.map { if (saw(it)) it.copy(seen = true) else it })))
    }

    /** What was up is not what is there: whatever is to be told is put up once more, and stands there since then. The system drops what comes too fast. */
    fun lost(was: State): State = was.copy(up = was.up?.copy(more = GONE, offers = listOf(GONE)))

    /** The app has been started again. [stamp]: what is up now. What the system was not told any more, or has lost since, is told once more. */
    fun started(was: State, stamp: String?): State =
        was.copy(asks = was.asks.map { it.copy(sent = false, sure = it.sure && !it.sent, tried = it.tried && !it.sent) }, up = was.up?.takeIf { it.stamp == stamp })

    /** All whose turn it can be, whoever is shown first, and then in the order in which the buddy tells of them on the desktop. */
    fun turns(state: State, now: Long): List<Ask> {
        var t = 0L
        val calls = DeskCalls { t }
        val asks = state.asks.filter { it.waits(now) }.associateBy { it.session }
        // Not later than now, whatever the clock was set to meanwhile.
        for (one in asks.values) { t = minOf(one.from, now); calls.post(DeskCall(one.session, one.title, one.says, asks = true)) }
        t = now
        return calls.due().map { asks.getValue(it.key) }.sortedByDescending { it.nth == state.up?.nth }
    }

    /** The question that is to be read now: the one that is shown. */
    fun unread(state: State, now: Long): Ask? = turns(state, now).firstOrNull()?.takeIf { !it.sure }

    /** How long what is up may still be over something else. Null: it is on the shade. */
    fun popsLeft(state: State, tick: Long): Long? = state.up?.heard?.let { it + POPS_MS - tick }?.takeIf { it in 1..POPS_MS }

    /** How long until one that was put off has its turn. Null: there is none. */
    fun waitLeft(state: State, now: Long): Long? = state.asks.filter { it.off && !it.seen && !it.waits(now) }.minOfOrNull { it.from - now }

    /**
     * What the phone has to do so that what is up is right.
     *
     * It is heard where somebody new waits, and where one that was put off comes back and nothing is up. All else makes no sound: the next
     * one after an answer, another number, a question that has been read.
     *
     * @param news somebody new waits
     * @param offers what goes on the buttons under a question that has answers, while the notice may pop up and once it can only be on the shade
     */
    fun plan(state: State, now: Long, tick: Long, news: Boolean, offers: (Ask, pops: Boolean) -> List<Ask.Answer>): Plan {
        val turns = turns(state, now)
        val ask = turns.firstOrNull() ?: return Plan(state.copy(up = null), null, nothing = true)
        val heard = news || state.up == null && turns.any { it.off }
        val offered = when {
            !ask.sure && !ask.tried -> emptyList()
            ask.answers.isEmpty() -> listOf(LATER)
            else -> offers(ask, heard || popsLeft(state, tick) != null)
        }
        val up = Up(ask.nth, turns.size - 1, offered.map { it.number }, (ask.title + "\n" + ask.text).hashCode(), tick, if (heard) tick else state.up?.heard)
        val same = state.up?.takeIf { it.nth == up.nth && it.offers == up.offers }
        val asks = state.asks.map { if (it.off && it.waits(now)) it.copy(off = false, from = now) else it }
        val next = state.copy(asks = asks, up = if (same == null) up else up.copy(at = same.at), rang = if (heard) tick else state.rang)
        return Plan(next, if (heard || up.stamp != state.up?.stamp) Notice(ask, up.more, offered, heard, turns.maxOf { it.nth }, up.stamp) else null, nothing = false)
    }

    /**
     * What goes on the buttons under a question with these [answers], in a row with room for [room], where each of them takes as much as
     * [wide] says of its words. None is cut. Where that leaves some out, two of the others are there, and [MORE] says so; [LATER] has what
     * place is left.
     */
    fun buttons(answers: List<Ask.Answer>, room: Int, wide: (String) -> Int): List<Ask.Answer> {
        fun left(row: List<Ask.Answer>) = room - row.sumOf { wide(it.label) }
        fun List<Ask.Answer>.with(one: Ask.Answer) = if (size < BUTTONS && left(this + one) >= 0) this + one else this
        if (answers.size <= BUTTONS && left(answers) >= 0 && answers.none { it.goesOn }) return answers.with(LATER)
        val some = answers.fold(emptyList<Ask.Answer>()) { row, one -> if (!one.goesOn && row.size < BUTTONS - 1 && left(row + one + MORE) >= 0) row + one else row }
        return if (some.isEmpty()) listOf(LATER) else (some + MORE).with(LATER)
    }

    /** How many wait beside the one that is shown. Null: nobody. */
    fun more(count: Int): String? = when { count <= 0 -> null; count == 1 -> "1 more waits"; else -> "$count more wait" }

    /** What [screen] says of the question on it. Null: there is none on it that anybody can read. */
    fun read(screen: Screen): Ask.Read? {
        val prompt = screen.prompt ?: return screen.ask?.question?.takeIf { it.isNotBlank() }?.let { Ask.Read(asks = it.trim()) }
        val request = screen.questions.filter { it.bound && !it.isPlan }.singleOrNull()
        val words = PromptWords.short(prompt, request)
        val goesOn = if (words == PromptWords.of(prompt)) emptySet() else PromptWords.goingOn(prompt)
        val print = prompt.fingerprint.orEmpty()
        // The server's push has the request's own print where there is one of those.
        val known = request?.fingerprint.orEmpty()
        // Several answers in one, or several questions in one: a press would give an answer that nobody has chosen.
        val one = print.isNotEmpty() && !prompt.multiSelect && !PromptGate.paneOnlyMultiQuestion(prompt)
        return Ask.Read(
            words.about, words.asks, words.whole, print, if (one) prompt.options.filter { !it.extra && it.number > 0 }.map { Ask.Answer(it.number, it.label.trim(), it.number in goesOn) } else emptyList(),
            setOf(print, known).filter { it.isNotEmpty() }.toSet(), prompt.waitsUntil,
        )
    }

    /**
     * What the phone's own notice of one [session] says where no buddy tells of all of them in turn, and the answers under it: its [screen] as it
     * was read just now, or, where nobody could read that, what was [said] of it.
     */
    fun alone(session: String, screen: Screen?, said: String? = null): Ask =
        screen?.let(::read).let { Ask(session, 0, title = "", says = said.orEmpty(), since = 0, read = it, sure = !it?.print.isNullOrEmpty()) }

    /** No notice has this number of others beside it, nor such a button, so the next one is always another one. */
    private const val GONE = -9

    private fun State.of(nth: Long, what: (Ask) -> Ask) = copy(asks = asks.map { if (it.nth == nth) what(it) else it })
    private fun State.with(one: Ask) = of(one.nth) { one }

    /** Whether it can be told of [now]. A clock that was set back must not keep one that was put off for longer than it was put off for. */
    private fun Ask.waits(now: Long): Boolean = !seen && !sent && (!off || from - now !in 1..LATER_MS)

    private val json = Json { ignoreUnknownKeys = true }

    /** [State] for a phone, which does not keep the app. */
    fun encode(state: State): String = json.encodeToString(State.serializer(), state)

    /** Null: nothing is written, or nothing that can be read. */
    fun decode(encoded: String?): State? = encoded?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(State.serializer(), it) }.getOrNull() }
}
