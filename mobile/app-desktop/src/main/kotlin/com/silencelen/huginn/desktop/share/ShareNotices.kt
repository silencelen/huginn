package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.Shares

/**
 * A share request through the app's OWN notifier: the one used where no huginn
 * core tray is attached. Where the core's tray is attached the core posts the
 * request itself, so nothing is posted here then (and what this posted is
 * taken down): never twice.
 *
 * - Title "<session> asks to see your screen", body "Its reason: <reason>"
 *   (the session's words as a labelled line, never quoted).
 * - A click opens the window, where the card is. ⚠ It NEVER accepts: it has no
 *   actions; only the card's Accept starts a capture.
 * - Withdrawn when the share is no longer offered, and [EXPIRE_MS] after this
 *   client first saw it.
 * - Held while the window is in front (focused AND visible, the rule huginn
 *   core holds by: FocusKey.inFront), since the card is in view; posted when
 *   the window is no longer in front (focus lost, hidden or minimized) while
 *   the request is still offered.
 *
 * Pure: [update] is called with what the app knows now, so it is tested with
 * no notifier and no window.
 */
class ShareNotices(
    private val post: (key: String, title: String, body: String, session: String) -> Unit,
    private val withdraw: (key: String) -> Unit,
) {
    private val firstSeen = HashMap<String, Long>()
    private val posted = LinkedHashSet<String>()

    /** [offers]: the shares offered now; [now]: wall-clock ms. */
    @Synchronized
    fun update(offers: List<Share>, windowInFront: Boolean, coreTray: Boolean, enabled: Boolean, now: Long) {
        val open = offers.filter { it.state == "offered" }.associateBy { it.id }
        firstSeen.keys.retainAll(open.keys)
        for (id in open.keys) firstSeen.putIfAbsent(id, now)
        for (id in posted.toList()) {
            val seen = firstSeen[id]
            if (seen == null || now - seen >= EXPIRE_MS || coreTray || !enabled) {
                posted -= id
                withdraw(key(id))
            }
        }
        if (coreTray || windowInFront || !enabled) return
        for ((id, s) in open) {
            if (id in posted || now - firstSeen.getValue(id) >= EXPIRE_MS) continue
            posted += id
            post(key(id), title(s.session), Shares.reasonLine(s.reason), s.session)
        }
    }

    companion object {
        /** An offer expires on the daemon 120 s after it was asked. */
        const val EXPIRE_MS: Long = 120_000

        fun key(id: String): String = "share:$id"

        fun title(session: String): String = "${Shares.words(session)} asks to see your screen"
    }
}
