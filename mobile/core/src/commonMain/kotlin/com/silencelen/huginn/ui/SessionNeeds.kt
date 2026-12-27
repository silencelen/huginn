package com.silencelen.huginn.ui

/**
 * Why a session needs somebody, where that is something else than a question: the server's `needs` beside
 * `state: "attention"`.
 *
 * [ACCOUNT]: Claude Code has stopped it over its sign-in, mostly because it was started with another account than the server is
 * signed in with now. It asks nothing yet, and the last line of its conversation says what to do. That is a message to it as a
 * rule, which brings up the question of how it goes on, and from then on it is a session with a question like any other, without
 * `needs`. An older server sends none, and a word this app does not know is no reason to show: both are a plain "needs you".
 */
object SessionNeeds {
    const val ACCOUNT: String = "account"

    private const val STOPPED: String = "stopped: it could not go on with its sign-in"

    /** The word counts beside "attention" only: it can be a moment older than the state. */
    fun stopped(state: String?, needs: String?): Boolean = state == "attention" && needs == ACCOUNT

    /** The reason in few words, for where "needs you" is said already or the state has a mark; null where there is none. */
    fun why(state: String?, needs: String?): String? = STOPPED.takeIf { stopped(state, needs) }

    /** One line about one session that needs somebody. */
    fun line(session: String, state: String?, needs: String?): String = "$session ${why(state, needs) ?: "needs you"}"
}
