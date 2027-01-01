package com.silencelen.huginn.data

import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Whether a chat has the message whose link broke before huginn answered (#84): a look at the chat, instead of a text that comes back
 * into its box although its run has begun.
 *
 * A message goes with a name of its own ([newId]), and huginn says whether the chat has had that one. A daemon that knows no such names is asked
 * by the words: with what the chat was BEFORE the send, whether it was at work ([wasRunning]) and how often this text stood in it ([before]).
 * The daemon writes a message down, or holds it, before it answers.
 */
object ChatArrival {
    /** A name for a message that is about to be sent. */
    fun newId(): String = Random.nextBytes(12).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /** Said by the person. The page has a slash command as one, and only what it stands for as a message. */
    val TranscriptEvent.isSaid: Boolean get() = kind == "user" || kind == "command"

    /** How often [page] has [text] as a message of the person's, the ones that wait included. */
    fun times(page: TranscriptPage?, text: String): Int =
        page?.events.orEmpty().takeLast(LOOK).count { it.isSaid && it.text.says(text) }

    /** The same BEFORE a message is sent, for [look]. Null: nobody knows, as the app has no page of the chat yet. A chat that is [new] has none. */
    fun before(page: TranscriptPage?, text: String, new: Boolean = false): Int? = if (page == null && !new) null else times(page, text)

    /**
     * Whether this is [text], or has it among others: what waited goes as one message, and a page that rides with it is a frame round it. Whole
     * lines of it in each case, for "ok" is no part of "look at this".
     */
    fun String?.says(text: String): Boolean {
        val all = this?.trim() ?: return false
        val one = text.trim().ifEmpty { return false }
        var at = all.indexOf(one)
        while (at >= 0) {
            val end = at + one.length
            if ((at == 0 || all[at - 1] == '\n') && (end == all.length || all[end] == '\n' || all[end] == '\r')) return true
            at = all.indexOf(one, at + 1)
        }
        return false
    }

    /**
     * True: huginn has it. False: it does not stand there, or nobody could look, so it is as unknown as before.
     *
     * @param before see there. ⚠ Without it only the name says anything: the same words may have been said long ago.
     * @param mid the name that it went with
     */
    suspend fun look(client: HuginnClient, chat: String, text: String, wasRunning: Boolean, before: Int?, mid: String? = null): Boolean =
        withTimeoutOrNull(LOOK_MS) {
            repeat(TRIES) {
                // A moment for what is on its way, and for a link that is just coming back.
                delay(PAUSE_MS)
                try {
                    val record = if (wasRunning && mid == null) null else client.chat(chat, mid)
                    record?.got?.let { return@withTimeoutOrNull it }
                    if (before == null) return@withTimeoutOrNull false
                    val worksOnIt = !wasRunning && record?.worksOn(text) == true
                    if (worksOnIt && before == 0) return@withTimeoutOrNull true
                    if (times(client.chatTranscript(chat, limit = LOOK), text) > before) return@withTimeoutOrNull true
                    // At work on words that were said there before: on those, or on these, which the page has in a moment.
                    if (!worksOnIt) return@withTimeoutOrNull false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HuginnClient.HuginnException) {
                    // It has no transcript yet, or is gone: neither says that the message is there. But whatever stands between this app and huginn
                    // says it as well where huginn cannot be reached, as the desktop's own core does (502), and that is no look at all.
                    if (e.kind == null && e.code < 500) return@withTimeoutOrNull false
                } catch (e: Exception) {
                    // Nobody could look. Once more, and then it stays unknown.
                }
            }
            false
        } ?: false

    /**
     * At work since then. ⚠ On what, its record says: another device can have begun that run, or it was there all the time and this client did not know.
     * A record without any message of the person's says nothing of that.
     */
    private fun ChatDetail.worksOn(text: String): Boolean =
        running && messages.lastOrNull { it.type == "user" }?.let { it.text.says(text) } != false

    private const val LOOK = 400
    private const val TRIES = 3
    private const val PAUSE_MS = 1_000L
    private const val LOOK_MS = 12_000L
}
