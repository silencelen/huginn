package com.silencelen.huginn

import com.silencelen.huginn.data.ChatDetail
import com.silencelen.huginn.data.Message
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.ChatStops
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What somebody wrote in a chat stays when it is stopped before Claude has named its session. The page of the chat is another one from its next
 * message on, and has nothing of that: only the chat's record does. The desktop draws both by [ChatStops.conversation], and so does the phone.
 *
 * The view model needs an `Application`, so that it hands the record on is held against the source, as [ChatRestoreTest] holds it.
 */
class ChatRecordWiringTest {
    private fun read(path: String) = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }.let { File(it, path).readText() }
    private fun String.part(from: String, to: String) = substringAfter(from, "").substringBefore(to)

    @Test
    fun `a message that was stopped at once is still there after the next one`() {
        val page = TranscriptPage(events = listOf(TranscriptEvent(seq = 1, kind = "user", ts = 120, text = "plums"), TranscriptEvent(seq = 2, kind = "assistant", ts = 125, text = "Plums.")))
        val record = ChatDetail(id = "c1", messages = listOf(Message(type = "user", text = "pears", ts = 100), Message(type = "error", text = "cancelled", ts = 101), Message(type = "user", text = "plums", ts = 120)))
        assertEquals(listOf("pears", "You stopped this", "plums", "Plums."), ChatStops.conversation(page, record, gone = false).map { it.text })
        assertEquals("one that was deleted makes nothing up", emptyList<String>(), ChatStops.conversation(TranscriptPage(), record, gone = true).map { it.text })
    }

    @Test
    fun `the phone draws the record with the page`() {
        assertTrue("the chat screen draws the page alone", "ChatStops.conversation(page, record, messagesGone, onItsWay)" in read("app/src/main/kotlin/com/silencelen/huginn/ui/ChatScreen.kt"))
        assertTrue("the screen has no record", "record = chatRecord," in read("app/src/main/kotlin/com/silencelen/huginn/MainActivity.kt").part("val chatDetail: @Composable (String) -> Unit", "suggestions = suggestions"))
    }

    @Test
    fun `the record is read when a chat is opened and when a run of it ends`() {
        val vm = read("app/src/main/kotlin/com/silencelen/huginn/ui/HuginnViewModel.kt")
        for (part in listOf(vm.part("fun openChat(id: String)", "fun ensureChatOpen("), vm.part("private suspend fun resumeIfStillRunning(id: String)", "companion object")))
            assertTrue("the record of the open chat is not kept: $part", "if (openChatId == id) _chatRecord.value = meta" in part)
        assertTrue("the next chat is shown with this one's record", "_chatRecord.value = null" in vm.part("fun openChat(id: String)", "openChatReads("))
    }
}
