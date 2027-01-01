package com.silencelen.huginn.data

/**
 * The parts of an answer that are finished, and that the conversation does not have yet. Claude Code writes a message down once the whole of it is there, and the app has to read it again after
 * that: taken from the screen as soon as it was finished, a part was gone for as long as the call after it took to write and to run, and the list sprang back.
 *
 * @param gone how many the conversation has by now
 * @param over how many are of a run that is over: whatever there will be of them is there
 * @param there those that it has of the answer to the question of the time [to]. The same words may be said again
 * @param before what this was, and the half of a part under it, as its run was [givenUp]
 */
data class Written(
    val gone: Int = 0, val parts: List<String> = emptyList(), val over: Int = 0, val there: List<String> = emptyList(), val to: Long? = null,
    private val before: Pair<Written, String>? = null,
) {
    private val all: Int get() = gone + parts.size

    /** [part] is finished. */
    operator fun plus(part: String): Written = if (part.isBlank()) this else copy(parts = parts + part.trim(), before = null)

    /** The run is over. */
    fun ended(): Written = copy(over = all, before = null)

    /** The link is gone, with [half] of a part here, and nobody tries any longer: this is taken for over, until its run is followed [again] after all. */
    fun givenUp(half: String): Written = (this + half).ended().copy(before = before ?: (this to half))

    /**
     * A run is followed again, and is at [now] of a part. Here stood [half] of one as the link went away: where that does not go on, it is finished, and the page that is asked for next has it.
     *
     * @param next it may be the next run ([nextBegan]): all of this was said by the one before. It is none where [half] goes on: a question that was sent from here can be
     *   in the record before it is in the page.
     */
    fun again(half: String, now: String, next: Boolean): Written = before?.let { (was, part) -> was.again(part, now, next) }
        ?: if (if (half.isBlank()) !next else now.startsWith(half)) this else (this + half).ended()

    /** [page] is there, which was asked for when this was [asked]. */
    fun landed(page: List<TranscriptEvent>, asked: Written): Written = without(page, asked.all).let { w -> (asked.over - w.gone).coerceIn(0, w.parts.size).let { w.copy(gone = w.gone + it, parts = w.parts.drop(it), before = null) } }

    /** What is to be shown after [conversation]: those that it does not have. It is written down in this order: with one of them, it has those before it as well. */
    fun without(conversation: List<TranscriptEvent>): Written = without(conversation, all)

    private fun without(conversation: List<TranscriptEvent>, upTo: Int): Written {
        val question = conversation.indexOfLast { it.kind == "user" && !it.queued && !it.sidechain }
        val asked = conversation.getOrNull(question)?.ts
        val known = if (asked == to) there else emptyList()
        val answer = conversation.subList(question + 1, conversation.size).filter { it.kind == "assistant" && !it.sidechain }
        val n = 1 + parts.indices.indexOfLast { i ->
            // So often it was said in this answer before. Where the page begins in the middle of that, how much of it is further up is not known.
            val first = if (gone + i < over) 0 else (over - gone).coerceAtLeast(0)
            val before = if (question < 0) 0 else (known + parts.subList(first, i)).count { it == parts[i] }
            gone + i < upTo && answer.count { it says i } > before
        }
        return if (n == 0) this else copy(gone = gone + n, parts = parts.drop(n), there = known + parts.take(n), to = asked)
    }

    private infix fun TranscriptEvent.says(i: Int): Boolean {
        val words = text.orEmpty().trim()
        return when {
            // What the app makes of a stop has all of them in one ([com.silencelen.huginn.ui.ChatStops]).
            seq < 0 -> parts[i] in words
            // The link may have gone away in the middle of the last one.
            gone + i == over - 1 -> words.startsWith(parts[i])
            else -> words == parts[i]
        }
    }

    companion object {
        /** A message waited, and its run has begun while nobody followed: the chat's [record] has that question, and the [page] that stands here is from before it. */
        fun nextBegan(page: List<TranscriptEvent>, record: List<Message>): Boolean {
            val there = page.lastOrNull { it.kind == "user" && !it.queued && !it.sidechain }?.ts ?: return false
            return (record.lastOrNull { it.type == "user" }?.ts ?: 0) > there
        }
    }
}
