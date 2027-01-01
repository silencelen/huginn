package com.silencelen.huginn.data

import com.silencelen.huginn.data.ChatArrival.isSaid
import com.silencelen.huginn.data.ChatArrival.says

/**
 * A message on its way into a chat. It is on the screen from the press on: the chat's page has it only once the run has begun, and that
 * may take minutes.
 *
 * @param times how often these words stood on the page before, and [last] the time of the newest message there, by the server's clock:
 *   "go on" may have been said before, and a page that begins later by now has fewer of them
 */
data class SendingMessage(val chatId: String, val text: String, private val times: Int, private val last: Long?) {
    /** Whether [page] has it. From then on it is there, and not here any more. */
    fun arrived(page: TranscriptPage?): Boolean =
        ChatArrival.times(page, text) > times || last != null && page?.events.orEmpty().any { it.isSaid && (it.ts ?: 0) > last && it.text.says(text) }

    /**
     * What stays of it once the chat's [page] was read: it is there now, or no run goes on and it never comes. Then what became of it is on
     * the page. Where the server has no page yet, the chat's own record says it.
     */
    fun after(page: TranscriptPage, running: Boolean): SendingMessage? = takeIf { running && !arrived(page) }

    companion object {
        fun of(chatId: String, text: String, page: TranscriptPage?): SendingMessage =
            SendingMessage(chatId, text, ChatArrival.times(page, text), page?.events.orEmpty().mapNotNull { it.ts }.maxOrNull())
    }
}
