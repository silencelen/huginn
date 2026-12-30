package com.silencelen.huginn

import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.PromptOption
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionAsks
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.notify.Ask
import com.silencelen.huginn.notify.AskTurns
import com.silencelen.huginn.ui.PromptGate
import com.silencelen.huginn.ui.QuestionEnd
import com.silencelen.huginn.ui.QuestionEnds
import com.silencelen.huginn.ui.QueuedEdits
import com.silencelen.huginn.ui.TimeFormat
import com.silencelen.huginn.ui.WaitWords
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a waiting question says of its end, where that can be misread or is not so. */
class AskingReviewTest {
    private val fmt = TimeFormat(0, hour24 = true)
    /** 14:32 on some day. */
    private val until = 20_000L * 86_400_000 + (14 * 60 + 32) * 60_000L
    private fun bash(id: String, until: Long?) = SessionQuestion(id = id, kind = "permission", toolName = "Bash", fingerprint = "f$id", bound = true, waitsUntil = until,
        input = buildJsonObject { put("command", JsonPrimitive("rm $id")) })

    /**
     * Only one dialog waits until a time: the permission under which Claude Code writes that it "will automatically block this request".
     * So when nobody has answered the command has NOT run. "Went on without an answer" can be read as if it had.
     */
    @Test fun `an end that nobody answered says that the command did not run`() {
        for (how in listOf(QuestionEnd.How.UNANSWERED, QuestionEnd.How.LATE)) {
            val said = WaitWords.ended(QuestionEnd("a:fa", "Bash: rm a", until, how), fmt)
            assertTrue(Regex("did not run|not run|blocked|refused|did not do", RegexOption.IGNORE_CASE).containsMatchIn(said), "$how: $said")
        }
    }

    /** Two presses in the last seconds: the first one was taken, and the server refuses the second. */
    @Test fun `an answer that was taken is never called too late`() {
        val q = bash("a", until)
        val on = QuestionEnds().sees(q, until - 5_000).answered(q)
        assertNull(on.refused(q, until - 1_000)?.end, "its first answer had arrived")
    }

    /** The server's own words for the notice carry the time already, in ITS time zone. */
    @Test fun `a notice says once until when it waits`() {
        val prompt = PanePrompt("Do you want to proceed?", listOf(PromptOption(1, "Yes"), PromptOption(2, "No")), fingerprint = "p1", bodyDigest = "d",
            body = "Wants to run a command that deletes files\n\nrm -r old\nIt waits until 09:32.\n\nDo you want to proceed?", waitsUntil = until)
        val said = Ask("a", 1, title = "a needs you", says = "", since = 0, read = assertNotNull(AskTurns.read(Screen(prompt = prompt)))).text
        assertEquals(1, Regex("It waits until ").findAll(said).count(), said)
    }

    /** A key in the terminal stops the countdown: from then on it waits without an end. */
    @Test fun `once the screen says that it waits without an end the time of the push is not said any more`() {
        val ask = Ask("a", 1, title = "a needs you", says = "rm -r old\nIt waits until 14:32.", since = 0, until = until,
            read = Ask.Read(asks = "Do you want to proceed?", about = "rm -r old", whole = true, print = "p1", until = null))
        assertNull(ask.waitsUntil, ask.text)
    }

    /** The server may say of a message that was taken back that it could have been sent as well (docs/reference/api.md). */
    @Test fun `a message taken back in doubt says so`() {
        val r = Json { ignoreUnknownKeys = true }.decodeFromString(QueueEditResult.serializer(), """{"ok":true,"result":"deleted","text":"water the roses","unsure":true}""")
        assertNotEquals(null, QueuedEdits.noteFor(r, "water the roses"), "it is in the text field now, and nothing says that it may have arrived")
    }

    /** The app was away: what became of the question nobody here knows. A day later that is no news either, and "14:32" is of another day. */
    @Test fun `days later nothing is said of a question that is over`() {
        val on = QuestionEnds().sees(bash("a", until), until - 60_000)
        assertNotEquals("This question is over. It waited until 14:32.", on.sees(null, until + 2 * 86_400_000L).end?.let { WaitWords.ended(it, fmt) })
    }

    /** The phone's row puts "Waits" before it. */
    @Test fun `a row that waits for days says since when`() {
        val s = Session(name = "alex", state = "attention", asks = SessionAsks("Wants to run a command: npm test", until))
        for (days in 1..3) {
            val said = "Waits " + PromptGate.rowSince(s, until + days * 86_400_000L, fmt)
            assertTrue(Regex("Waits (since|for) .+").matches(said), said)
        }
    }

    /** Two wait. The first one ends by itself, and the other takes its place on the card in the same answer of the server. */
    @Test fun `the end of a question is told although another one waits behind it`() {
        val on = QuestionEnds().sees(bash("a", until), until - 5_000)
        assertNotNull(on.sees(bash("b", null), until + 500).end, "the first one was blocked, and nobody says so")
    }
}
