package com.silencelen.huginn.ui

import com.silencelen.huginn.data.TranscriptEvent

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

    fun goOn(before: List<TranscriptEvent>, now: List<TranscriptEvent>): List<TranscriptEvent> {
        if (before.isEmpty() || now.isEmpty()) return now
        val from = before.indices.firstOrNull { at -> (0 until minOf(SURE, now.size, before.size - at)).all { same(before[at + it], now[it]) } }
        // Nothing of the old page is in the new one: its numbers are none of the old ones.
        val first = if (from != null) before[from].seq else before.maxOf { it.seq } + 1
        val by = first - now[0].seq
        return if (by == 0) now else now.map { it.copy(seq = it.seq + by) }
    }

    /** The same row, whatever has come to it since: an output, or its turn. */
    private fun same(a: TranscriptEvent, b: TranscriptEvent) =
        a.kind == b.kind && a.ts == b.ts && a.sidechain == b.sidechain && a.name == b.name && a.text == b.text && a.input == b.input && (a.kind != "tool_result" || a.result == b.result)
}
