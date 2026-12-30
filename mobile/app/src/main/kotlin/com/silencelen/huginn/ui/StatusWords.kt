package com.silencelen.huginn.ui

import com.silencelen.huginn.ui.theme.Severity

/** What the Status page says of the server's parts, and which of it is a fault. Red is only for what is wrong. */
object StatusWords {

    /** The memory node. A server has one only when somebody set it up, so one without it has nothing wrong with it. */
    fun memory(state: String?): String = when (state) {
        "ok" -> "connected"
        "rebuilding" -> "sorting its memory"
        "daemon-down" -> "cannot save at the moment"
        "unreachable" -> "not reachable"
        "unconfigured" -> "not set up"
        else -> state?.takeIf { it.isNotBlank() } ?: "unknown"
    }

    /** Null is quiet: not set up, or a word this app does not know yet, is no fault. */
    fun memorySeverity(state: String?): Severity? = when (state) {
        "ok" -> Severity.NORMAL
        // A rebuild is a warning, not work in progress.
        "rebuilding" -> Severity.WARNING
        "daemon-down", "unreachable" -> Severity.CRITICAL
        else -> null
    }

    /** "2.1.355 (Claude Code)" says its own name again beside the label. */
    fun claudeVersion(said: String?): String = said?.removeSuffix("(Claude Code)")?.trim()?.takeIf { it.isNotEmpty() } ?: "unknown"
}
