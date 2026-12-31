package com.silencelen.huginn

import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.PromptOption
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.notify.AnswerButtons
import com.silencelen.huginn.notify.Ask
import com.silencelen.huginn.notify.AskTurns
import com.silencelen.huginn.ui.PromptWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The notice of a permission question on a phone. It had all rows of the terminal's dialog, ten for a command of one, and no room for a Yes
 * beside them. Now it says what is wanted and the whole command; an answer is offered only beside all of its question, as before.
 */
class PermissionNoticeWordsTest {
    private val wrapped = "2. Yes, and always allow access to /var/tmp/a-folder from this\n   project"
    private val options = listOf(PromptOption(1, "Yes"), PromptOption(2, "Yes, and always allow access to /var/tmp/a-folder from this"), PromptOption(3, "No"))

    private fun dialog(about: String, tail: String = "\n\n$wrapped", asks: String = "Do you want to proceed?", options: List<PromptOption> = this.options) =
        PanePrompt(asks, options, fingerprint = "p1", bodyDigest = "d", body = "$about\n\n$asks$tail")

    private fun request(command: String, description: String? = null) = SessionQuestion(
        kind = "permission", toolName = "Bash", bound = true, fingerprint = "q1",
        input = JsonObject(buildMap { put("command", JsonPrimitive(command)); description?.let { put("description", JsonPrimitive(it)) } }),
    )

    private fun ask(prompt: PanePrompt, vararg known: SessionQuestion) =
        Ask("a", 1, title = "a needs you", says = "", since = 0, read = assertNotNull(AskTurns.read(Screen(prompt = prompt, questions = known.toList()))), sure = true)

    @Test
    fun `a short one says what is wanted and the command and nothing else of the dialog`() {
        val one = ask(dialog("Bash command\n\nRun shell command\nprintf 'hello' > h1.txt"), request("printf 'hello' > h1.txt", "Run shell command"))
        assertEquals("Wants to run a command\n$ printf 'hello' > h1.txt", one.text)
        assertEquals(listOf(1, 2, 3), one.answers.map { it.number }, "the answers and their numbers are those of the dialog")
        assertEquals("p1", one.read?.print)
        assertEquals(setOf("p1", "q1"), one.read?.prints)
    }

    /** The longer way round the same: nothing on it can be told from its command for certain, so all of it stays but the answers. */
    @Test
    fun `an older server that does not send the request`() {
        val one = ask(dialog("Bash command\n\nRun shell command\nprintf 'hello' > h1.txt"))
        assertEquals("Wants to run a command\nRun shell command\nprintf 'hello' > h1.txt", one.text)
        assertEquals("Wants to run a command\nls", ask(dialog("Bash command · from a helper\n\nls", tail = "")).text.replace("A helper wants", "Wants"))
        assertTrue(ask(dialog("Bash command · from a helper\n\nls")).text.startsWith("A helper wants to run a command\n"))
    }

    @Test
    fun `every row of a command is there and a remark of the dialog is too`() {
        val command = "cd build\nrm -rf out\necho done"
        val about = "Bash command\n\ncd build\nrm -rf out\necho done\nClear the folder\n\nThis command deletes files outside the project"
        assertEquals("Wants to run a command\n$ cd build\n  rm -rf out\n  echo done\nThis command deletes files outside the project", ask(dialog(about), request(command, "Clear the folder")).text)
    }

    /** In auto mode Claude Code asks with the No first and without a request that the server knows of. */
    @Test
    fun `why it is asked is there and the answers are those of the dialog in their order`() {
        val why = "Auto mode can't check actions in this session, so this one needs your\napproval"
        val one = ask(dialog("Bash command\nCount the trees\n\npython3 -c \"print(6 * 7)\"\n\n$why", tail = "", options = listOf(PromptOption(1, "No", selected = true), PromptOption(2, "Yes"))))
        assertEquals("Wants to run a command\nCount the trees\npython3 -c \"print(6 * 7)\"\n$why", one.text)
        assertEquals(listOf(1 to "No", 2 to "Yes"), one.answers.map { it.number to it.label })
    }

    /** What Claude says a command does may be a part of the command, or all of it. */
    @Test
    fun `no row of the command goes for its description`() {
        val two = "Bash command\n\necho ok\nrm -rf out\nrm -rf out"
        assertEquals("Wants to run a command\n$ echo ok\n  rm -rf out", ask(dialog(two), request("echo ok\nrm -rf out", "rm -rf out")).text)
        // The dialog has another command than the request, or not all of it: nobody knows which row is what.
        assertEquals("Wants to run a command\nrm -rf /\nls", ask(dialog("Bash command\n\nrm -rf /\nls"), request("ls -la", "rm -rf /")).text)
    }

    @Test
    fun `the command that the pane has broken into rows is one all the same`() {
        val said = ask(dialog("Bash command\n\nprintf 'one two three four fi\nve six' > h1.txt\nWrite"), request("printf 'one two three four five six' > h1.txt", "Write")).text
        assertEquals("Wants to run a command\n$ printf 'one two three four fi\n  ve six' > h1.txt", said)
    }

    /** Then its label is no more than its first row, and a press on it would give more than it says. */
    @Test
    fun `an answer that goes on under itself is on no button and that there is more is seen`() {
        val short = listOf(PromptOption(1, "Yes"), PromptOption(2, "Yes, and"), PromptOption(3, "No"))
        val one = ask(dialog("Bash command\n\nls", tail = "\n\n2. Yes, and\n   do not ask again", options = short), request("ls"))
        assertEquals("Wants to run a command\n$ ls", one.text)
        assertEquals(listOf("Yes", "No", AskTurns.MORE.label), AskTurns.buttons(one.answers, 1_000) { it.length }.map { it.label })
        assertEquals(listOf("Yes", "No", AskTurns.LATER.label), AskTurns.buttons(one.answers.filter { it.number != 2 }, 1_000) { it.length }.map { it.label })
    }

    /** The notice that comes up when the buddy is hidden. */
    @Test
    fun `an answer that goes on under itself is on none of its buttons`() {
        val short = listOf(PromptOption(1, "Yes"), PromptOption(2, "Yes, and don't ask again for:"), PromptOption(3, "No"))
        val one = ask(dialog("Bash command\n\nrm build/a.o", tail = "\n\n2. Yes, and don't ask again for:\n   rm *", options = short), request("rm build/a.o"))
        assertFalse("rm *" in one.text)
        assertEquals(listOf("1. Yes", "3. No", AskTurns.MORE.label), AnswerButtons.of(one.answers, 1_000) { it.length }.map { it.label })
    }

    /** It is no answer to allow or refuse something: what each of them means is part of the question. */
    @Test
    fun `the meanings of a choice stay where they are asked for`() {
        val body = "Which one?\n\n1. Clean\n   takes the build away\n2. Keep\n   leaves it"
        val prompt = PanePrompt("Which one?", listOf(PromptOption(1, "Clean"), PromptOption(2, "Keep")), fingerprint = "p1", bodyDigest = "d", body = body)
        assertTrue("takes the build away" in ask(prompt).text && "leaves it" in ask(prompt).text)
        // And of a permission, whatever else stands under its question.
        val odd = ask(dialog("Bash command\n\nls", tail = "\n\nIt runs as root\n\n$wrapped"), request("ls"))
        assertTrue("It runs as root" in odd.text, odd.text)
    }

    /** Its beginning was all that was there: signs that hide or turn a row, or a dialog longer than its window. The server says so. */
    @Test
    fun `what is not all there has no answers as before`() {
        val cut = dialog("Wants to run a command\n$ cat <<EOF…\n\nToo long to answer here. Open it.").copy(bodyCut = true)
        assertFalse(ask(cut, request("cat <<EOF\nmany rows")).answers.isNotEmpty())
        assertTrue("Too long to answer here. Open it." in ask(cut).text)
        val long = "x".repeat(5_000)
        assertTrue(ask(dialog("Bash command\n\n$long"), request(long)).answers.isEmpty(), "longer than a notice may be")
    }

    @Test
    fun `another tool's dialog keeps its rows but for the answers`() {
        val asks = "Do you want to make this edit to notes.md?"
        val one = ask(dialog("Edit file\nnotes.md\n\n1 - old\n1 + new", asks = asks), SessionQuestion(kind = "permission", toolName = "Edit", bound = true, fingerprint = "q1"))
        assertEquals("Edit file\nnotes.md\n1 - old\n1 + new\n$asks", one.text)
    }

    @Test
    fun `its time is told of under it`() {
        val one = ask(dialog("Bash command\n\nls\n\nIt waits until 16:59.").copy(waitsUntil = 1_800_000_000_000L), request("ls"))
        assertTrue(one.text.startsWith("Wants to run a command\n$ ls\n"), one.text)
        assertFalse("16:59." in one.text.lines().take(2).joinToString(), one.text)
    }

    /** What the phone finds by itself, where no buddy tells of it. */
    @Test
    fun `a notice of one session alone says the same and has answers under the same`() {
        val short = dialog("Bash command\n\nRun shell command\nprintf 'hello' > h1.txt")
        val one = AskTurns.alone("a", Screen(prompt = short, questions = listOf(request("printf 'hello' > h1.txt", "Run shell command"))), said = "something older")
        assertEquals("Wants to run a command\n$ printf 'hello' > h1.txt", one.text)
        assertEquals(listOf(1, 2, 3), one.answers.map { it.number })
        val long = AskTurns.alone("a", Screen(prompt = dialog("Bash command\n\n" + (1..200).joinToString("\n") { "echo $it" })))
        assertTrue(long.text.startsWith("Wants to run a command\necho 1\n") && long.text.endsWith("…"), long.text)
        assertEquals(emptyList(), long.answers)
        // The dialog's top is out of sight, or the server is too old to send any of it.
        for (less in listOf(short.copy(bodyCut = true), short.copy(body = null))) assertEquals(emptyList(), AskTurns.alone("a", Screen(prompt = less)).answers, "$less")
        assertEquals("Which one?", AskTurns.alone("a", null, said = "Which one?").text)
        assertEquals("Waiting for your answer", AskTurns.alone("a", Screen()).text)
    }

    /** An older server sends that and no more of a dialog that it reads off the screen, with the answers. */
    @Test
    fun `a question that leaves what it is about to what stands over it is bare`() {
        for (words in listOf("Do you want to proceed?", "  Would you like to proceed?\n", "Do you want to proceed?\nIt waits until 16:59.", "Do you want to proceed?\nIt waits until 4:59 PM.",
            "Do you want to allow Claude to fetch this content?", "Exit plan mode?")) assertTrue(PromptWords.isBare(words), words)
        for (words in listOf("", "\n", "Wants to run a command\n$ ls", "$ ls\nDo you want to proceed?", "Do you want to create new.txt?", "Which one?", "Do you want to proceed with the plums?",
            "The plan is ready. Approve it to go on.")) assertFalse(PromptWords.isBare(words), words)
    }
}
