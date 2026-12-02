package com.silencelen.huginn.desktop

import com.silencelen.huginn.desktop.notify.NavTarget
import com.silencelen.huginn.desktop.notify.TargetKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * What huginn core hears as this window's focus: `POST /core/presence
 * {"focused": …}`, sent at once on every change and again every 20 s
 * ([com.silencelen.huginn.desktop.core.CoreDevice.followPresence]).
 *
 * - `sess:<name>` / `chat:<id>`: the window is in front and shows that session
 *   or chat. The core keeps quiet about it: it is on screen.
 * - `app`: the window is in front with NO chat or session selected (Rounds,
 *   Devices, the chat list, …). It matches no session.
 * - "" (null here): the window is not in front: hidden to the tray,
 *   minimized, or another window focused.
 *
 * In front = focused AND visible. The core holds a share request while the
 * value is not empty and posts it when it becomes empty; the app's own
 * notifier (no core, [com.silencelen.huginn.desktop.share.ShareNotices])
 * holds and posts by the same [inFront].
 */
object FocusKey {
    /** The window is in front with no chat or session selected. */
    const val APP = "app"

    /** In front: the window has focus and is visible (not hidden, not minimized). */
    fun inFront(focused: Boolean, visible: Boolean): Boolean = focused && visible

    /** What the window shows, focused or not: a chat or a session, or null (no chat or session selected). */
    fun target(view: View, chatId: String?, sessionName: String?): NavTarget? = when (view) {
        View.CHATS -> chatId?.let { NavTarget(TargetKind.CHATS, it) }
        View.SESSIONS -> sessionName?.let { NavTarget(TargetKind.SESSIONS, it) }
        else -> null
    }

    /** The value for one window state: null is "" on the wire. */
    fun of(focused: Boolean, visible: Boolean, target: NavTarget?): String? =
        if (!inFront(focused, visible)) null else target?.key ?: APP

    /** The value as the window changes. */
    fun follow(
        focused: Flow<Boolean>,
        visible: Flow<Boolean>,
        view: Flow<View>,
        chatId: Flow<String?>,
        sessionName: Flow<String?>,
    ): Flow<String?> = combine(focused, visible, view, chatId, sessionName) { f, v, w, c, s -> of(f, v, target(w, c, s)) }
}
