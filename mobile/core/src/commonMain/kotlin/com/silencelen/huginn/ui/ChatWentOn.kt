package com.silencelen.huginn.ui

import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.ChatDetail
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage

/**
 * Whether a chat that is open here has gone on elsewhere: somebody has written to it on another device. An open chat was read when it was opened and for what was sent
 * from it, and stood still for everything else.
 */
object ChatWentOn {
    /** @param now what came after [page]: read from its [TranscriptPage.nextOffset] on. @param followed its run is followed here, which tells of all but of what waits for the end of that */
    fun since(page: TranscriptPage, now: TranscriptPage, followed: Boolean): Boolean =
        waiting(now.events) != waiting(page.events) || !followed && (now.running || now.events.any { !it.queued })

    /** @param row what the list of chats says of it. That may have been read before [record]. */
    fun since(record: ChatDetail, row: Chat): Boolean =
        row.updatedAt >= record.updatedAt && (row.updatedAt != record.updatedAt || row.running != record.running || row.turns != record.turns)

    /** So many messages wait in it. */
    fun waiting(page: List<TranscriptEvent>): Int = page.count { it.queued }
}
