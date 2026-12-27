package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddyState

/** Its question whether it may go out onto the desktop of this computer ([DeskWalk]): when it asks that, and in which words. */
object DeskAsk {
    /** In the buddy's own voice: it knows windows, and nothing of computers, screens or apps. */
    const val WORDS = "May I climb out of this window while you work elsewhere?"

    /** It has lived here for so long before it asks. */
    const val AFTER_MS = 24 * 60 * 60_000L

    /**
     * Whether it begins to ask now: at a time when it would like to go for a stroll, with its person here, and nothing
     * else that it says or asks. A server that knows nothing of its strolls never has it ask.
     *
     * @param answer what its person has said to that on this computer. Null: nothing, and only then it asks.
     * @param able this computer says where its windows are, and it could go
     * @param here its person is in huginn's window
     */
    fun begins(state: BuddyState, answer: Boolean?, able: Boolean, here: Boolean, nowMs: Long): Boolean {
        val view = state.view ?: return false
        val buddy = view.buddy ?: return false
        return answer == null && able && here && buddy.bornAt > 0 && nowMs - buddy.bornAt >= AFTER_MS && buddy.mood?.stroll == true &&
            !state.away && !state.asleep && !state.travels && state.act == null && view.hush == null &&
            view.idea == null && !view.canHatch && BuddyWords.said(view, nowMs) == null
    }
}
