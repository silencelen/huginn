package com.silencelen.huginn.ui

import com.silencelen.huginn.data.SideDismiss
import com.silencelen.huginn.data.SideQuestion

/**
 * The side-question card's rules (a `/btw` open on the pane, appd's `side` on
 * /screen), shared by both clients and decided without a Compose runtime.
 *
 * The card exists only while the pane shows the overlay: appd reads it off the
 * screen, and Claude Code keeps nothing once it closes, so neither does this.
 */
object SideCard {
    const val LABEL: String = "Side question"
    const val DISMISS: String = "Dismiss"
    const val ANSWERING: String = "Answering…"
    const val REST_ON_SCREEN: String = "The rest is on the Screen tab →"
    const val NOT_CLOSED: String = "Esc went; the screen still shows it."
    const val PENDING: String = "Esc already went; waiting for the screen."
    const val CHANGED: String = "Another side question is open now."
    const val FAILED: String = "Could not dismiss it."

    /**
     * The card to draw: the pane's side question, unless this client has just
     * dismissed that very one and the screen has not caught up yet. Null draws
     * nothing, which is also all an older appd (no `side` at all) ever gets.
     */
    fun shown(side: SideQuestion?, dismissedId: String?): SideQuestion? =
        side?.takeIf { it.id.isNotEmpty() && it.id != dismissedId }

    /** The hide outlives only the overlay it hid: another one, or none, ends it. */
    fun keepHidden(dismissedId: String?, side: SideQuestion?): String? =
        dismissedId?.takeIf { side?.id == it }

    /** Does this answer hide the card now? The Esc closed it, or there was nothing open. */
    fun hides(r: SideDismiss): Boolean = (r.ok && r.closed) || (!r.ok && r.reason == "gone")

    /** The line the card shows after a Dismiss that did not close it, or null. */
    fun note(r: SideDismiss): String? = when {
        r.ok && r.closed -> null
        r.ok -> NOT_CLOSED
        r.reason == "gone" -> null
        r.reason == "pending" -> PENDING
        r.reason == "changed" -> CHANGED
        else -> r.error?.takeIf { it.isNotBlank() } ?: FAILED
    }
}
