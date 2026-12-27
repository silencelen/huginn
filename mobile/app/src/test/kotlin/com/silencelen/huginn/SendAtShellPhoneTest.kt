package com.silencelen.huginn

import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.ui.PanePreview
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A line sent on the Screen tab goes to the shell that is left in the pane, if that tab showed it, and one from the
 * conversation never does. What is sent, and when, is `SendAtShellTest` in :core.
 *
 * NOTE this module is on org.junit, whose argument order is (message, expected, actual).
 */
class SendAtShellPhoneTest {
    private fun file(path: String): String {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        return File(root, "app/src/$path").readText()
    }

    private fun source(name: String): String = file("main/kotlin/com/silencelen/huginn/$name")

    private fun slice(text: String, from: String, to: String): String {
        assertTrue("no '$from'", from in text)
        return text.substringAfter(from).substringBefore(to)
    }

    @Test
    fun `only the Screen tab sends to a shell`() {
        val screen = source("ui/SessionScreen.kt")
        val pane = slice(screen, "TerminalScreen(\n", "onForceResize")
        assertTrue("the Screen tab sends like the conversation", "onSendText = onSendAtScreen," in pane)
        assertEquals("another box sends to a shell as well", 1, Regex("""= onSendAtScreen\b""").findAll(screen).count())
        assertEquals("and nothing else in the app does", 1, Regex("""atScreen = true""").findAll(source("MainActivity.kt")).count())
    }

    /** Claude Code can end in the moment of the press, and by the time the server has answered the tab may show the shell. */
    @Test
    fun `what the screen shows is taken at the press`() {
        val vm = source("ui/HuginnViewModel.kt")
        val press = slice(vm, "fun sendText(name: String", "presses.press(")
        assertTrue("nobody looks at it, or only later", "val seen = if (atScreen) _screen.value else null" in press)
        val send = slice(vm, "private fun sendTextNow(", ".onSuccess")
        assertTrue("it is not handed over", "client.sendLine(name, text, seen)" in send)
        assertFalse("it is looked at again when the uploads are done", "_screen" in send)
    }

    /** What is not through is said over the box, where it stays: a toast that comes for the next line takes the place of the last one. */
    @Test
    fun `a text that may be at the prompt is not put back into the box`() {
        val failed = slice(source("ui/HuginnViewModel.kt"), "private fun sendTextNow(", "// ------------------------------------------------------- the send queue").substringAfter(".onFailure")
        assertTrue("nobody asks whether it is there", "val left = it as? HuginnClient.LeftAtPromptException" in failed)
        assertTrue("it is said in a toast, in words of this app's own, or without the line that it is about", Regex("""_draftNotices\.value \+ \(name to SendQueue\.leftAtPrompt\(left\.how, text, """).containsMatchIn(failed))
        assertTrue("the next Send types it a second time", "if (left == null) restoreDraft(" in failed)
    }

    /** Where it was sent from. The Screen tab has a box of its own, and whoever sends to a shell is there. */
    @Test
    fun `that is said over the box of the Screen tab`() {
        val given = slice(source("ui/SessionScreen.kt"), "TerminalScreen(\n", "\n                )")
        assertTrue("the tab is not told", "draftNotice = draftNotice," in given)
        assertTrue("nobody can take it away there", "onDismissDraftNotice = onDismissDraftNotice," in given)
        val box = slice(source("ui/TerminalScreen.kt"), "ui.system.Composer(", "leading = {")
        assertTrue("its box does not show it", Regex("""notice = draftNotice\?\.let \{ (com\.silencelen\.huginn\.ui\.system\.)?ComposerNotice\(it, onDismissDraftNotice\) \}""").containsMatchIn(box))
    }

    /** A frame as the server sends it, with Claude Code's prompt in it, and the same with a shell in that place. */
    @Test
    fun `a frame with Claude Code's own prompt shows no shell`() {
        val frame = Json { ignoreUnknownKeys = true }.decodeFromString(Screen.serializer(), file("test/resources/screen.json"))
        assertFalse(PanePreview.showsShell(frame))
        // Its fullscreen view is over then, and the cursor waits behind the shell's prompt.
        fun with(prompt: String) = frame.copy(lines = frame.lines.takeWhile { "❯\u00a0" !in it } + prompt, cursorX = prompt.length + 1, altScreen = false)
        for (prompt in listOf("❯", "$")) assertTrue("no shell with '$prompt'", PanePreview.showsShell(with(prompt)))
        for (nothing in listOf(null, Screen(), Screen(unchanged = true))) assertFalse("$nothing", PanePreview.showsShell(nothing))
    }
}
