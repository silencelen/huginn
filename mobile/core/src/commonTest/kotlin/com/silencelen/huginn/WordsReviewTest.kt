package com.silencelen.huginn

import com.silencelen.huginn.data.DaemonTls
import com.silencelen.huginn.ui.LinkWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What huginn core really hands the desktop, word for word (core/internal/daemon/words_review_test.go prints it). */
class WordsReviewTest {
    /** The core names the address in front of these two sentences (interceptedAt in core/internal/appd/proof.go). */
    @Test
    fun `a failed proof from the core still says that somebody may be in between or that the token is another one`() {
        val said = LinkWords.plain("reaching huginn: https://192.0.2.10:8787: " + DaemonTls.INTERCEPTED + DaemonTls.TOKEN_HINT)
        assertTrue("intercepting" in said && "token" in said, "it says only: $said")
    }

    @Test
    fun `a server that is too old still says so through the core`() {
        val said = LinkWords.plain("reaching huginn: https://192.0.2.10:8787: " + DaemonTls.TOO_OLD + " (192.0.2.10:8787 did not answer TLS)")
        assertTrue("older" in said, "it says only: $said")
    }

    /** An answer of the server's is not the way to the server, whatever words it has in it. */
    @Test
    fun `what the server itself says stays what it says`() {
        val raw = "the session could not be started: error connecting to /tmp/tmux-0/default (Connection refused)"
        assertEquals(raw, LinkWords.plain(raw))
    }
}
