package com.silencelen.huginn

import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.ChatDetail
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.ChatWentOn
import kotlin.test.Test
import kotlin.test.assertEquals

class ChatWentOnTest {

    private fun page(vararg texts: String, waits: Int = 0, running: Boolean = false) = TranscriptPage(
        events = texts.mapIndexed { i, t -> TranscriptEvent(seq = i + 1, kind = "assistant", text = t) } + (1..waits).map { TranscriptEvent(seq = 50 + it, kind = "user", text = "w$it", queued = true) },
        running = running,
    )

    @Test
    fun `a page goes on with what came after it and with what waits`() {
        val here = page("In July.", waits = 1)
        fun on(now: TranscriptPage, followed: Boolean = false) = ChatWentOn.since(here, now, followed)
        assertEquals(listOf(false, true, true, true, true), listOf(on(page(waits = 1)), on(page()), on(page(waits = 2)), on(page("In August.", waits = 1)), on(page(waits = 1, running = true))))
        // Who follows its run hears of that, but for what waits for the end of it.
        assertEquals(listOf(false, true, true, false, false),
            listOf(on(page(waits = 1), true), on(page(), true), on(page(waits = 2), true), on(page("In August.", waits = 1), true), on(page(waits = 1, running = true), true)))
    }

    @Test
    fun `the list says of it what the record does not have yet`() {
        val here = ChatDetail(id = "c1", turns = 3, updatedAt = 100)
        fun on(row: Chat) = ChatWentOn.since(here, row)
        assertEquals(listOf(false, true, true, true), listOf(on(Chat("c1", turns = 3, updatedAt = 100)), on(Chat("c1", turns = 3, updatedAt = 101)), on(Chat("c1", turns = 4, updatedAt = 100)), on(Chat("c1", turns = 3, updatedAt = 100, running = true))))
        assertEquals(false, on(Chat("c1", turns = 2, updatedAt = 99, running = true)), "a list that was read before")
    }
}
