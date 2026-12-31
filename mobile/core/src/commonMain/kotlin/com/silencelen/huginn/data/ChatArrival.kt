package com.silencelen.huginn.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Whether a chat has the message whose link broke before huginn answered (#84): a look at the chat, instead of a text that comes back
 * into its box although its run has begun.
 *
 * Asked for with what the chat was BEFORE the send: whether it was at work ([wasRunning]) and how often this text stood in it
 * ([before], from [times]). The daemon writes a message down, or holds it, before it answers.
 */
object ChatArrival {
    /** Said by the person. The page has a slash command as one, and only what it stands for as a message. */
    val TranscriptEvent.isSaid: Boolean get() = kind == "user" || kind == "command"

    /** How often [page] has [text] as a message of the person's, the ones that wait included. A page rides with it as a frame round it. */
    fun times(page: TranscriptPage?, text: String): Int =
        page?.events.orEmpty().takeLast(LOOK).count { it.isSaid && text.trim() in it.text.orEmpty() }

    /** True: huginn has it. False: it does not stand there, or nobody could look, so it is as unknown as before. */
    suspend fun look(client: HuginnClient, chat: String, text: String, wasRunning: Boolean, before: Int): Boolean =
        withTimeoutOrNull(LOOK_MS) {
            repeat(TRIES) {
                // A moment for what is on its way, and for a link that is just coming back.
                delay(PAUSE_MS)
                try {
                    if (!wasRunning && client.chat(chat).running) return@withTimeoutOrNull true
                    return@withTimeoutOrNull times(client.chatTranscript(chat, limit = LOOK), text) > before
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HuginnClient.HuginnException) {
                    // It has no transcript yet, or is gone: neither says that the message is there.
                    return@withTimeoutOrNull false
                } catch (e: Exception) {
                    // Nobody could look. Once more, and then it stays unknown.
                }
            }
            false
        } ?: false

    private const val LOOK = 400
    private const val TRIES = 3
    private const val PAUSE_MS = 1_000L
    private const val LOOK_MS = 12_000L
}
