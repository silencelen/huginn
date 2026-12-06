package com.silencelen.huginn.data

/**
 * The queue half of one `/screen` poll (appd 3.29): which [CcQueue] the poll
 * holds and the [Screen.ccQueueHash] that names it. The poll echoes that hash as
 * `qheld` ([echo]); the daemon then sends the items only when the queue is not
 * the one held, and [take] puts the held queue back into a frame that carried
 * only the hash, so the queue editor works the same either way. Holding
 * nothing, the poll sends no `qheld` at all: its ask is the one it always was.
 *
 * The held queue goes back into the frame as the SAME instance, frame after
 * frame, until the hash changes: the queue editor tells a fresh poll from the
 * one an edit was answered against by identity (`QueuedEdits.State.queue`).
 *
 * One per poll loop, never shared between sessions. An older daemon sends no
 * hash: every frame carries its own queue, as before, and nothing is held.
 */
class ScreenQueueFeed {
    private var hash: String? = null
    private var held: CcQueue? = null

    /** What the next ask sends as `qheld`: the held queue's hash, null when none is held. */
    fun echo(): String? = hash

    /** [s] with its queue as this poll knows it; remembers a queue the daemon sent. */
    fun take(s: Screen): Screen {
        // An unchanged answer carries no queue fields at all: the frame on
        // display keeps its queue, and so does this.
        if (s.unchanged) return s
        val h = s.ccQueueHash
        return when {
            // The items came: hold them under their hash (none from an older daemon).
            s.ccQueue != null -> { hash = h; held = s.ccQueue; s }
            // Only the hash, and it is the one held: the same items, the same instance.
            h != null && h == hash -> s.copy(ccQueue = held)
            // Only a hash this poll does not hold (it should not happen): show no
            // queue rather than a wrong one, and ask for the items next time.
            h != null -> { hash = null; held = null; s }
            // No queue at all: the session has no transcript.
            else -> { hash = null; held = null; s }
        }
    }
}
