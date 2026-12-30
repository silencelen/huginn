package com.silencelen.huginn.ui

import com.silencelen.huginn.data.SessionRuntime
import com.silencelen.huginn.ui.theme.StateKind
import com.silencelen.huginn.ui.theme.stateWord

/**
 * How one session row looks. The green dot means WORKING, as on the desktop:
 * a long-running background shell (a watch loop, a monitor) must not make a
 * waiting session pulse. Background work stays visible as words, muted.
 */
object SessionRowLook {
    enum class Dot { PULSE_WORKING, STATE }
    enum class Tone { WORKING, ATTENTION, MUTED }

    data class Look(
        val dot: Dot,
        val word: String,
        val tone: Tone,
        val showBackgroundLine: Boolean,
        /** The background line is never the working colour. */
        val bgLineTone: Tone = Tone.MUTED,
    )

    /** [Look.word] as the row says it: one with nothing to do is at rest, and not waiting for anything. */
    fun says(word: String): String = if (word == SessionRestart.WAITING) stateWord(StateKind.WAITING) else word

    /** What runs behind a session, in one line: the task by its name where the server knows one, and the counts. Null for nothing. */
    fun backgroundLine(bgTask: String?, bgShells: Int, bgAgents: Int): String? = buildList {
        val task = bgTask?.takeIf { it.isNotBlank() }
        if (task != null) {
            add("◦ $task")
            if (bgShells > 1) add("+${bgShells - 1} more")
        } else if (bgShells > 0) {
            // Where the server knows only the count, "+1 more" does not say than what.
            add("$bgShells background task${if (bgShells == 1) "" else "s"}")
        }
        if (bgAgents > 0) add("$bgAgents helper${if (bgAgents == 1) "" else "s"}")
    }.takeIf { it.isNotEmpty() }?.joinToString("  ·  ")

    fun of(state: String?, bgShells: Int, bgAgents: Int, runtime: SessionRuntime?): Look {
        val bg = bgShells > 0 || bgAgents > 0
        val restarting = SessionRestart.restarting(runtime)
        val running = state == "running"
        return Look(
            dot = if (restarting || running) Dot.PULSE_WORKING else Dot.STATE,
            word = SessionRestart.titleWord(state, bg, runtime),
            tone = when {
                restarting || running -> Tone.WORKING
                state == "attention" -> Tone.ATTENTION
                else -> Tone.MUTED
            },
            showBackgroundLine = bg,
        )
    }
}
