package com.silencelen.huginn

import com.silencelen.huginn.data.Round
import com.silencelen.huginn.data.RoundRun
import com.silencelen.huginn.data.SavedAccount
import com.silencelen.huginn.ui.AccountNotes
import com.silencelen.huginn.ui.WrappedText
import com.silencelen.huginn.ui.roundLastLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The new words, held against what the server means by what it sends. */
class WordsHostileTest {
    private val now = 1_790_000_000L

    /** The daemon's errorReport: status action, goalMet false, malformed true, "run failed: …". Nobody looked at a goal. */
    @Test fun `a round that crashed does not say its goal was not met`() {
        val line = roundLastLine(Round(id = "r", lastRun = RoundRun(goalMet = false, malformed = true, status = "action", headline = "run failed: claude exited 1")))
        assertFalse(line.startsWith("Goal not met"), line)
    }

    @Test fun `one that ran and fell short says so`() =
        assertEquals("Goal not met: 5 of 7 done", roundLastLine(Round(id = "r", lastRun = RoundRun(goalMet = false, status = "attention", headline = "5 of 7 done"))))

    /**
     * `verified` is "this login's token was asked just now, and answered". A token that was refused (revoked, the account closed)
     * comes as verified false with the freshness its own dates give it, "fresh": the one case where there IS something to do.
     */
    @Test fun `a login Claude may have refused is not said to need nothing`() {
        val said = AccountNotes.unchecked(SavedAccount(slug = "s", email = "alex@example.net", isActive = true, freshness = "fresh", verified = false, tokenExpiresAt = now + 18_000))
        assertFalse(said.orEmpty().contains("Nothing to do"), "$said")
    }

    /** The refresher skips the login in use ("that is the active login"), so Refresh does not renew it. */
    @Test fun `the login in use is not told that Refresh renews it`() {
        val lines = AccountNotes.lines(SavedAccount(slug = "s", isActive = true, freshness = "expired", tokenExpiresAt = now - 60), now * 1000) { com.silencelen.huginn.ui.TimeFormat(0, true) }
        assertFalse(lines.any { "Refresh renews it" in it }, "$lines")
    }

    /** "expiring" between two polls: its time has passed, and neither the head nor the tail says anything. */
    @Test fun `a login whose time ran out since the last poll still says something`() {
        val lines = AccountNotes.lines(SavedAccount(slug = "s", subscriptionType = "max", freshness = "expiring", tokenExpiresAt = now - 5), now * 1000) { com.silencelen.huginn.ui.TimeFormat(0, true) }
        assertTrue(lines.any { "renew" in it }, "$lines")
    }

    @Test fun `a chat's last words of a megabyte are read at once`() {
        val body = "# A **bold** line with `code` and a [link](https://example.net/a_b_c)\n| a | b |\n|---|---|\n".repeat(12_000)
        val t = kotlin.time.measureTime { WrappedText.markdownSnippet(body) }
        println("SNIPPET ${body.length} letters in $t")
        assertTrue(t.inWholeMilliseconds < 2_000, "$t")
    }

    @Test fun `a comment sign, a list and a quote keep their words`() {
        println("SNIPPETS " + listOf("- one\n- two", "> said\n> twice", "```kotlin\nval a = 1\n```\nDone.", "~~~\nx\n~~~", "1. first\n2. second", "a | b", "| only |", "***", "- [ ] open\n- [x] done").map { it to WrappedText.markdownSnippet(it) })
    }
}
