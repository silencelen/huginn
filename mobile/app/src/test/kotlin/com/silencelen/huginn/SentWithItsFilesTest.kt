package com.silencelen.huginn

import com.silencelen.huginn.ui.AttachmentSlots
import com.silencelen.huginn.ui.AttachmentText
import com.silencelen.huginn.ui.SendPresses
import com.silencelen.huginn.ui.UnsettledSends
import com.silencelen.huginn.ui.composeMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A photo is sent while it is still on its way up, and whoever sent it goes on to something else. The screen gives up what is staged there as it goes, and the words went
 * without the photo; nobody said so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SentWithItsFilesTest {
    private val slots = AttachmentSlots()
    private val presses = SendPresses(slots)
    private val sent = mutableListOf<String>()
    private val owner = "chat:c1"

    private fun CoroutineScope.sends(words: String, withFiles: Boolean = true, answered: CompletableDeferred<Unit>? = null) =
        presses.press(this, owner, clearDraft = {}, withFiles = withFiles) { files -> sent += composeMessage(words, slots.take(owner, files).markers); answered?.await() }
    private fun photo() = slots.stage(owner, "Photo", image = true)!!
    private fun up(id: String) = slots.ready(id, "/up/$id.jpg", name = null, image = true, readable = true, bytes = 1L)
    private fun with(words: String, vararg ids: String) = composeMessage(words, ids.map { AttachmentText.marker("/up/$it.jpg") })

    @Test
    fun `it goes with its photo when the screen has gone`() = runTest {
        val a = photo(); sends("pears"); runCurrent()
        slots.clear(owner); up(a); advanceUntilIdle()
        assertEquals(listOf(with("pears", a)), sent)
        assertTrue("nothing of it stays", slots.items.value.isEmpty())
    }

    @Test
    fun `what nobody has sent is given up with the screen, as before`() = runTest {
        photo(); slots.clear(owner)
        assertTrue(slots.items.value.isEmpty())
        photo(); slots.clear(null)
        assertTrue(slots.items.value.isEmpty())
    }

    @Test
    fun `a photo that is chosen since is for the next message`() = runTest {
        val a = photo(); sends("pears"); runCurrent()
        val b = photo(); up(b); up(a); advanceUntilIdle()
        assertEquals(listOf(with("pears", a)), sent)
        assertEquals("the other one is still there", listOf(b), slots.items.value.map { it.id })
        sends("plums"); advanceUntilIdle()
        assertEquals(listOf(with("pears", a), with("plums", b)), sent)
    }

    /** Ten for each message, and not ten for those that wait together. */
    @Test
    fun `those that are sent take no room from the next ones`() = runTest {
        repeat(10) { photo() }
        assertEquals("it is full", null, slots.stage(owner, "Photo", image = true))
        sends("pears"); runCurrent()
        assertEquals(0, slots.countFor(owner))
        assertTrue(slots.stage(owner, "Photo", image = true) != null)
    }

    /** What is chosen beside a shell command stays where it is, and nothing is waited for. */
    @Test
    fun `one that carries nothing leaves it for the next one`() = runTest {
        val a = photo(); sends("!ls", withFiles = false); runCurrent()
        assertEquals(listOf("!ls"), sent)
        up(a); sends("pears"); advanceUntilIdle()
        assertEquals(listOf("!ls", with("pears", a)), sent)
    }

    @Test
    fun `the next one waits for the answer to this one`() = runTest {
        val answered = CompletableDeferred<Unit>()
        sends("pears", answered = answered); sends("plums"); advanceUntilIdle()
        assertEquals(listOf("pears"), sent)
        answered.complete(Unit); advanceUntilIdle()
        assertEquals(listOf("pears", "plums"), sent)
    }

    /** It came from the choice of files, and that is only known once its kind has been asked for: its message may be sent by then. */
    @Test
    fun `an image among files keeps its place and its message`() = runTest {
        val a = slots.stage(owner, "plan.png", image = false)!!; val b = slots.stage(owner, "plan.txt", image = false)!!
        sends("pears"); runCurrent()
        slots.isPhoto(a); up(a); slots.ready(b, "/up/plan.txt", name = "plan.txt", image = false, readable = true, bytes = 1L); advanceUntilIdle()
        assertEquals(listOf(composeMessage("pears", listOf(AttachmentText.marker("/up/$a.jpg"), AttachmentText.fileMarker("/up/plan.txt", "plan.txt", true)))), sent)
    }

    @Test
    fun `a message is known to be on its way until it has settled`() {
        val sends = UnsettledSends(); val ticket = sends.open(owner, "pears")
        assertTrue(sends.holds(owner)); assertFalse(sends.holds("chat:c2"))
        sends.settle(ticket)
        assertFalse(sends.holds(owner))
    }

    // The model itself needs an Application: here its source, as in the tests beside this one. (It is driven as a whole outside this folder.)

    private val vm = AppSource.read("ui/HuginnViewModel.kt")

    @Test
    fun `a chat that is left lets go what was followed there, and not a message that has no answer`() {
        val leaves = AppSource.slice(vm, "fun detachStream(chat: String? = null) {", "\n    }\n"); val opens = AppSource.slice(vm, "fun openChat(id: String) {", "openChatReads(")
        for (part in listOf(leaves, opens)) { assertTrue(part, "letGo()" in part); assertFalse(part, "streamJob?.cancel()" in part) }
        assertTrue("one that is opened again is followed again", "underWay[id]?.let {" in opens)
        assertTrue("if (underWay.values.none { it.job === job }) job.cancel()" in AppSource.slice(vm, "private fun letGo() {", "\n    }\n"))
        assertTrue("a chat is deleted under its first message", "if (unsettled.holds(chatDraftKey(id))) return" in AppSource.slice(vm, "fun dropChatIfLeftEmpty(id: String) {", "ChatRules.leftEmpty("))
    }

    @Test
    fun `nothing of one chat is written into another`() {
        assertTrue("if (id != openChatId) return" in AppSource.slice(vm, "private fun loadChatTranscript(id: String) {", "chatPollJob?.cancel()"))
        val sends = AppSource.slice(vm, "private fun sendNow(", "\n    }\n")
        assertTrue("what is on the screen is only changed for its own chat", sends.indexOf("if (here) {") in 1 until sends.indexOf("_sending.value = true"))
    }
}
