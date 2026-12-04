package com.silencelen.huginn.ui

import com.silencelen.huginn.data.SessionRuntime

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
