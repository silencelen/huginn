package com.silencelen.huginn.ui

/**
 * Keeps a press from landing on something other than what the finger was coming down on: whatever is new on the screen, or somewhere
 * else on it than before, takes no press that was MADE before it had been there for [SETTLE_MS].
 *
 * Every answer carries the fingerprint of the question on the card, so the server cannot tell such a press from a meant one: the card
 * has to. It counts when the press was made and when the card was DRAWN. A drawing thread that is held up handles a press long after
 * the finger came down, and draws a card long after it composed it: by the time of handling, a press from before the card was there
 * looks like one that came in good time.
 */
class PressGuard {
    private var since: Long? = null

    /** Whether it has not been drawn since it was new. */
    val waits: Boolean get() = since == null

    /** It is new, or somewhere else, from now on: until it has been drawn it takes nothing. */
    fun renew() { since = null }

    /** It was drawn at [now]. Only the first time since it was new counts. */
    fun drawn(now: Long) { if (since == null) since = now }

    /** Whether a press that was made at [made] can have been meant for it. */
    fun takes(made: Long): Boolean = since.let { it != null && made - it >= SETTLE_MS }

    companion object {
        /**
         * Longer than the second tap of one double tap can be behind the new card: a slow one takes half a second (the longest a
         * computer takes for one, unless told otherwise), and before the next card is drawn the answer went to the server and back.
         * Shorter than it takes anybody to see that there is something new, to read what, and to come down on it: a quarter of a
         * second goes by before a hand begins to move at all, and it needs about as long to get there.
         */
        const val SETTLE_MS: Long = 450

        /** An older stamp than that is no stamp of the clock we have. */
        private const val OLDEST_MS: Long = 60_000

        /** When a press was made that says [stamp] of itself and is handled [now]: a clock can be put right, and a test has one of its own. */
        fun madeAt(stamp: Long, now: Long): Long = if (now - stamp in 0..OLDEST_MS) stamp else now
    }
}
