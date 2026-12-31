package com.silencelen.huginn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A message that was just sent was nowhere until the run had written something: 25 seconds, and once two minutes. */
class ChatSentAtOnceTest {
    private val vm = AppSource.read("ui/HuginnViewModel.kt")
    private val screen = AppSource.read("ui/ChatScreen.kt")

    @Test
    fun `it stands there before the server is asked`() {
        val send = AppSource.slice(vm, "private fun sendNow(id: String", "\n    }\n")
        assertTrue(send.indexOf("_chatSending.value = SendingMessage.of(id, text, _chatPage.value)") in 1 until send.indexOf("client.sendMessage(id, text"))
    }

    /** Back in the box, or on the page, or stopped before anything was written: it is over in each of these. */
    @Test
    fun `it goes as the page has it, as the run is over and as it goes back into the box`() {
        val lands = AppSource.slice(vm, "private fun landChatPage(", "if (_chatPage.value == null)")
        assertTrue("a page", "sentIs(page)" in lands.substringBefore(".onFailure"))
        assertTrue("no page says nothing about it: it stays until the chat's record has what came of it", "sentIs" !in lands.substringAfter(".onFailure"))
        assertTrue("if (it.chatId == id && ChatStops.over(meta?.messages.orEmpty(), it.text)) _chatSending.value = null" in vm)
        assertEquals("each read of the record is looked at for that", listOf(2, 2), listOf("_chatRecord.value = meta", "cameOf(id, meta)").map { vm.split(it).size - 1 })
        assertTrue("if (it.chatId == openChatId) _chatSending.value = it.after(page, running = _sending.value)" in vm)
        val back = AppSource.slice(vm, "private fun collect(\n", "ChatEvent.Done ->").substringAfter("else if (!sawStream) {")
        assertTrue("it is in the box and in the chat", back.substringBefore("restoreDraft(").contains("_chatSending.value = null"))
    }

    /** By the page that is drawn, so that no frame has it twice. */
    @Test
    fun `the screen draws it only where its page has it not`() {
        assertTrue("val onItsWay = justSent?.takeIf { it.chatId == chatId && !it.arrived(page) }?.text" in screen)
        assertTrue("the record of a stop would say it as well", "ChatStops.conversation(page, record, messagesGone, onItsWay)" in screen)
        assertEquals(1, Regex("""item\(key = "sending"\)""").findAll(screen).count())
        assertTrue("justSent = chatSending," in AppSource.slice(AppSource.read("MainActivity.kt"), "ChatScreen(\n", "waking = chatWaking,"))
    }
}
