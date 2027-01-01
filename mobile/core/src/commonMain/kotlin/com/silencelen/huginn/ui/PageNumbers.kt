package com.silencelen.huginn.ui

import com.silencelen.huginn.data.TranscriptEvent
import kotlin.math.abs

/**
 * One conversation read again as a whole, with the numbers its rows had before.
 *
 * ⚠ A page is numbered from its own first row, and a page is as much of the conversation as goes into one answer. In a chat longer than that
 * every new row at the end pushed one out at the start, and all the others had the next one's number: the list keeps its place by number, so
 * what somebody was reading went up by a row with everything that came (2026-12-28).
 */
object PageNumbers {
    /** So many rows have to be the same ones, one after another, to say where the new page begins in the old one. */
    private const val SURE = 4

    /** In seconds: Claude Code begins within this. */
    private const val SOON = 60

    fun goOn(before: List<TranscriptEvent>, now: List<TranscriptEvent>): List<TranscriptEvent> {
        if (before.isEmpty() || now.isEmpty()) return now
        // The new one begins in the old one, or further up than that: where long outputs leave room for few rows, it is taken longer. Else both are all of a short
        // chat, and its newest question has another time now. Only there: two questions in the same words can be less than a minute apart.
        val at = before.indices.firstOrNull { before.has(now, it) } ?: now.indices.firstOrNull { now.has(before, it) }?.let { -it } ?: 0.takeIf { before.has(now, 0, SOON) }
        // Nothing of the old page is in the new one: its numbers are none of the old ones. And there is none below 1.
        val first = at?.let { if (it < 0) before[0].seq + it else before[it].seq }?.takeIf { it > 0 } ?: (before.maxOf { it.seq } + 1)
        val by = first - now[0].seq
        return if (by == 0) now else now.map { it.copy(seq = it.seq + by) }
    }

    /** Whether [other] begins [at] this row. */
    private fun List<TranscriptEvent>.has(other: List<TranscriptEvent>, at: Int, soon: Int = 0): Boolean =
        (0 until minOf(SURE, other.size, size - at)).all { same(this[at + it], other[it], soon) }

    /**
     * The same row, whatever has come to it since: an output, or its turn. A question has the time at which it was asked at first, and then that at which Claude Code
     * wrote it down, [soon] after that at most.
     */
    private fun same(a: TranscriptEvent, b: TranscriptEvent, soon: Int) =
        a.kind == b.kind && (a.ts == b.ts || a.kind == "user" && abs((a.ts ?: 0) - (b.ts ?: 0)) <= soon) && a.sidechain == b.sidechain && a.name == b.name && a.text == b.text && a.input == b.input &&
            (a.kind != "tool_result" || a.result == b.result)
}
