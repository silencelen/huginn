package com.silencelen.huginn

import com.silencelen.huginn.ui.StatusWords
import com.silencelen.huginn.ui.theme.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A server without a memory node read "unconfigured" in red, on every server that never had one. Red is for what is wrong. */
class StatusWordsTest {
    @Test fun `a part that was never set up is no fault`() {
        assertEquals("not set up", StatusWords.memory("unconfigured"))
        assertNull(StatusWords.memorySeverity("unconfigured"))
    }

    @Test fun `neither is one nobody has asked about, nor a word from a newer server`() {
        for (s in listOf(null, "", "unknown")) {
            assertEquals("unknown", StatusWords.memory(s))
            assertNull(StatusWords.memorySeverity(s))
        }
        assertEquals("migrating", StatusWords.memory("migrating"))
        assertNull(StatusWords.memorySeverity("migrating"))
    }

    @Test fun `what is broken stays red, and a rebuild a warning`() {
        assertEquals(Severity.NORMAL, StatusWords.memorySeverity("ok"))
        assertEquals(Severity.WARNING, StatusWords.memorySeverity("rebuilding"))
        for (s in listOf("daemon-down", "unreachable")) assertEquals(Severity.CRITICAL, StatusWords.memorySeverity(s))
    }

    @Test fun `the version does not say its own name again`() {
        assertEquals("2.1.355", StatusWords.claudeVersion("2.1.355 (Claude Code)"))
        assertEquals("2.1.355", StatusWords.claudeVersion("2.1.355"))
        for (s in listOf(null, "", "(Claude Code)")) assertEquals("unknown", StatusWords.claudeVersion(s))
    }
}
