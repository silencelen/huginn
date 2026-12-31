package com.silencelen.huginn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A chat was gone at one tap in the list, and inside the chat the same word asked first. */
class ListDeletesAskTest {
    private val shell = AppSource.read("MainActivity.kt")

    @Test
    fun `the list asks before a chat is deleted, as the chat does`() {
        val list = AppSource.slice(shell, "ChatsScreen(\n", "onOpenSettings")
        assertFalse("one tap deletes it", "vm.deleteChat(" in list)
        assertTrue("nothing is asked", "onDelete = { chat -> deleteChatTarget = ChatToDelete(chat.id, chat.title) }" in list)
        assertEquals("and there is one place that deletes a chat, behind the question", 1, Regex("""vm\.deleteChat\(""").findAll(shell).count())
    }

    /** The list sorts itself anew under the finger: the name is what shows that it is the wrong one. */
    @Test
    fun `the question names the chat, from both roads`() {
        val question = AppSource.slice(shell, "deleteChatTarget?.let { chat ->", "dismissButton")
        assertTrue("no name", "ConfirmTitle(\"Delete chat\", chat.name)" in question)
        assertTrue("another chat than the one it names", "vm.deleteChat(chat.id)" in question && "places.gone(Dest.Chat(chat.id))" in question)
        assertTrue("the chat's own menu", "deleteChatTarget = ChatToDelete(d.id, chatTitle)" in shell)
        assertEquals("Untitled", ChatToDelete("1", null).name)
        assertEquals("Untitled", ChatToDelete("1", "  ").name)
        assertEquals("The roof", ChatToDelete("1", "The roof").name)
    }

    /** What ends or takes away something for good, wherever the shell hands it to a list: what is called has a question of its own. */
    @Test
    fun `no other list deletes, ends or kills at one tap`() {
        for ((where, asks) in mapOf(
            "ui/SessionsScreen.kt" to listOf("ConfirmTitle(EndVerbs.HARD", "ConfirmTitle(\"Archive\"", "ConfirmTitle(\"Forget\"", "ConfirmTitle(EndVerbs.SOFT"),
            "ui/DevicesScreen.kt" to listOf("onForget = { forgetTarget = it }"),
            "ui/RoundEditScreen.kt" to listOf("onDelete = existing?.let { { confirmDelete = true } }"),
            "ui/AppsScreen.kt" to listOf("RemoveConfirmDialog("),
        )) for (ask in asks) assertTrue("$where no longer asks: $ask", ask in AppSource.read(where))
    }
}
