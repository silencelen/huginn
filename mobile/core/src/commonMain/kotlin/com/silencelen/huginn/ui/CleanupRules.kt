package com.silencelen.huginn.ui

import com.silencelen.huginn.data.CleanupAction
import com.silencelen.huginn.data.CleanupAgeBucket
import com.silencelen.huginn.data.CleanupAuto
import com.silencelen.huginn.data.CleanupDeleteResult
import com.silencelen.huginn.data.CleanupDisk
import com.silencelen.huginn.data.CleanupItem
import com.silencelen.huginn.data.CleanupKept
import com.silencelen.huginn.data.CleanupReport
import com.silencelen.huginn.data.CleanupTranscripts
import com.silencelen.huginn.data.CleanupTranscriptsAnswer
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Every sentence the Server storage page says, in one place, so both shells
 * and the tests read the same words. Plain sentences; sizes in the units a
 * person says out loud (binary, labelled KB/MB/GB/TB as file managers do).
 */
object CleanupWords {

    const val UPDATE_NEEDED: String =
        "This needs Huginn 3.23.0 or newer on the server. Update it there to see what can be deleted."
    const val SCAN_RUNNING: String = "A scan is already running."
    const val CLEANUP_RUNNING: String = "Another cleanup is running on the server. Waiting for it to finish."
    const val AUTO_ENV_OFF: String = "Turned off on the server itself (HUGINN_CLEANUP=off)."
    const val NOTHING_TO_APPROVE: String = "Nothing to approve."
    const val NO_REPORT: String = "No scan yet. The server scans every night; you can scan now."
    const val AUTO_OFF: String = "Automatic cleaning is off, so nothing was removed on its own."

    /** Switched on since the last scan. */
    const val AUTO_WAS_OFF: String = "It was off at the last scan, so nothing was removed on its own yet."
    const val TITLE: String = "Server storage"

    /** The first prompt "Review with Claude" puts in a new session. It proposes only. */
    const val REVIEW_PROMPT: String =
        "Read the storage report (huginn-cleanup list --json) with the huginn-server skill's cleanup guide " +
            "and propose what to delete. Do not delete anything; I will approve in Huginn."

    private val UNITS = listOf("KB", "MB", "GB", "TB", "PB")

    fun bytes(n: Long): String {
        if (n < 1024) return "${n.coerceAtLeast(0)} B"
        var v = n.toDouble() / 1024
        var u = 0
        while (v >= 1024 && u < UNITS.lastIndex) { v /= 1024; u++ }
        if (v >= 100) return "${v.roundToInt()} ${UNITS[u]}"
        val tenths = round(v * 10).toLong()
        val whole = tenths / 10
        val frac = tenths % 10
        return if (frac == 0L) "$whole ${UNITS[u]}" else "$whole.$frac ${UNITS[u]}"
    }

    fun age(days: Double): String {
        val d = floor(days).toLong()
        return when {
            d < 1 -> "under a day old"
            d == 1L -> "1 day old"
            d < 365 -> "$d days old"
            else -> "over a year old"
        }
    }

    /** The text of the `storage` notice the server pushes, as the client would word it. */
    fun notice(percent: Double, reclaimableBytes: Long): String =
        if (reclaimableBytes > 0) {
            "Disk ${percent.roundToInt()}% full. ${bytes(reclaimableBytes)} can be freed: open Server storage to choose."
        } else {
            "Disk ${percent.roundToInt()}% full. Open Server storage to see what fills it."
        }

    fun disk(d: CleanupDisk): String =
        "${bytes(d.usedBytes)} of ${bytes(d.totalBytes)} used · ${d.percent.roundToInt()}%"

    fun scanned(scannedAt: Long, nowMs: Long, fmt: TimeFormat): String =
        if (scannedAt <= 0) "Not scanned yet" else "Scanned ${TimeWords.stampMs(scannedAt, nowMs, fmt)}"

    fun kindLabel(kind: String): String = when (kind) {
        "transcripts" -> "Transcripts"
        "worktree" -> "Git worktree"
        "big_file" -> "Large file"
        "cache" -> "Cache"
        "docker" -> "Docker images"
        "coredump" -> "Crash dump"
        "archive" -> "Archived session"
        else -> "Other"
    }

    fun scanFailed(error: String): String = "The last scan failed: $error"

    fun autoHeading(auto: CleanupAuto): String = "Cleaned automatically: ${bytes(auto.freedBytes)}"

    fun actionLine(a: CleanupAction): String = "${a.label.ifBlank { a.rule }} · ${a.count}"

    fun deleteButton(selectedBytes: Long): String = "Delete selected (${bytes(selectedBytes)})"

    fun confirmDelete(count: Int, selectedBytes: Long): String =
        "Delete $count ${if (count == 1) "item" else "items"}, ${bytes(selectedBytes)}? This cannot be undone."

    fun resultLine(r: CleanupDeleteResult): String =
        if (r.ok) "Freed ${bytes(r.freedBytes)}" else "Refused: ${r.error?.takeIf { it.isNotBlank() } ?: "no reason given"}"

    fun deleteSummary(results: List<CleanupDeleteResult>): String {
        val refused = results.count { !it.ok }
        val freed = "Freed ${bytes(CleanupRules.freedBytes(results))}."
        return if (refused == 0) freed else "$freed $refused not deleted."
    }

    fun transcriptsHeading(t: CleanupTranscripts): String = "Conversations of ended sessions: ${bytes(t.totalBytes)}"

    fun liveLine(live: Int): String? = when {
        live <= 0 -> null
        live == 1 -> "1 session still runs and is not offered here."
        else -> "$live sessions still run and are not offered here."
    }

    /** What is left alone beside the live sessions, where the server says so. */
    fun keptLine(kept: CleanupKept?): String? = when {
        kept == null -> null
        kept.all <= 0 -> "Chats keep their conversations."
        kept.all == 1 -> "1 conversation of a chat, a round, a project or an archived session is kept."
        else -> "${kept.all} conversations of chats, rounds, projects and archived sessions are kept."
    }

    fun claudePeriod(days: Int?): String? = days?.let { "Claude Code itself deletes conversations after $it days." }

    fun ageChoice(days: Int, bytes: Long?): String =
        "Older than $days days" + (bytes?.let { " · ${bytes(it)}" } ?: "")

    fun transcriptsDone(action: String, a: CleanupTranscriptsAnswer): String {
        val noun = if (a.count == 1) "transcript" else "transcripts"
        val head = if (action == "compress") {
            "Compressed ${a.count} $noun, ${bytes(a.freedBytes)} saved."
        } else {
            "Deleted ${a.count} $noun, ${bytes(a.freedBytes)} freed."
        }
        val skipped = when (a.skippedLive) {
            0 -> ""
            1 -> " 1 live session skipped."
            else -> " ${a.skippedLive} live sessions skipped."
        }
        return head + skipped
    }

    /** While a background scan runs: when it started, and that it is slow on purpose. */
    fun scanningLine(startedAt: Long?, nowMs: Long, fmt: TimeFormat): String =
        if (startedAt == null || startedAt <= 0) {
            "Scanning… this can take a few minutes."
        } else {
            "Scanning… started ${TimeWords.calendarWord(startedAt, nowMs, fmt)} — this can take a few minutes."
        }

    /** A fresh name per review, so a second review never collides with the first. */
    fun reviewSessionName(nowMs: Long): String = "storage-review-${(nowMs / 1000) % 1_000_000}"
}

/** The sums and splits the page draws from. Pure. */
object CleanupRules {

    /** The push kind of the server-storage notice (the contract's `kind: "storage"`). */
    const val PUSH_KIND: String = "storage"

    /** A tap on this push opens Settings → Server storage. */
    fun opensServerStorage(kind: String?): Boolean = kind == PUSH_KIND

    /** The ages the transcripts route accepts. */
    val AGES: List<Int> = listOf(7, 14, 30, 60, 90)

    /** The age choices worth offering: a value the route accepts, with bytes in it, youngest first. */
    fun ageChoices(t: CleanupTranscripts?): List<CleanupAgeBucket> =
        t?.byAge.orEmpty().filter { it.bytes > 0 && it.olderThanDays in AGES }.sortedBy { it.olderThanDays }

    /** 30 days when offered, else the choice nearest to it (the older one on a tie) — never simply the most aggressive. */
    fun defaultAge(choices: List<CleanupAgeBucket>): Int? =
        choices.map { it.olderThanDays }.minWithOrNull(compareBy<Int> { kotlin.math.abs(it - 30) }.thenByDescending { it })

    /** Every approval item except transcripts, which the page draws as one block. Unknown kinds included. */
    fun approvalItems(r: CleanupReport): List<CleanupItem> = r.items.filter { it.kind != "transcripts" }

    fun transcriptItems(r: CleanupReport): List<CleanupItem> = r.items.filter { it.kind == "transcripts" }

    /** The bytes of what is selected AND still listed — an id the new report dropped adds nothing. */
    fun selectedBytes(items: List<CleanupItem>, selected: Set<String>): Long =
        items.filter { it.id in selected }.sumOf { it.bytes }

    /** Only what was actually freed: a refusal's bytes never count. */
    fun freedBytes(results: List<CleanupDeleteResult>): Long = results.filter { it.ok }.sumOf { it.freedBytes }

    /** Compress is offered only where the server says a transcript can be compressed. */
    fun canCompressTranscripts(r: CleanupReport): Boolean = transcriptItems(r).any { it.canCompress }

    fun bucketBytes(t: CleanupTranscripts?, days: Int): Long? = t?.byAge?.firstOrNull { it.olderThanDays == days }?.bytes
}
