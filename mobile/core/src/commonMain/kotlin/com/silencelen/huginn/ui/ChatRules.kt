package com.silencelen.huginn.ui

import com.silencelen.huginn.data.Chat

/**
 * What a chat is CALLED, wherever one is listed.
 *
 * Both clients draw chat rows in four places each — the list, the header, the
 * palette, the send-to sheet — and every one of them used `title ?: "Untitled"`,
 * which repeats the daemon's answer without reading it. Two things are wrong
 * with that answer and neither is the daemon's fault:
 *
 *  - a title is `humanizeUserText(text).slice(0, 60)`, cut at sixty characters
 *    with nothing said about it, so a long first message arrives already
 *    truncated and the header drew "…the latest huginn windows deskto" with
 *    clear space beside it. A hard cut with no mark reads as a rendering fault.
 *  - a chat is only titled at its FIRST MESSAGE, so one that was created and
 *    never used has no title, no preview and nothing to tell it apart. On this
 *    host that is eighteen chats of fifty-three, thirteen of them consecutive:
 *    a block of identical rows reading "Untitled" over the same timestamp,
 *    which looks like a broken list rather than an empty one.
 */
object ChatRules {

    /** A chat's last words for its row in a list: as text, without the marks they were written with, and a stop in words and not as an error. */
    fun snippet(last: String?): String? = when {
        last == null -> null
        ChatStops.isStop(last) -> "Stopped"
        else -> WrappedText.markdownSnippet(last).takeIf { it.isNotBlank() }
    }

    /**
     * Was this chat left empty — created, never written in — so that leaving it
     * should delete it rather than leave a blank row in the list?
     *
     * Asked of the chat the reader is LEAVING, from the list's own row. Nothing
     * sent, nothing queued, nothing running and no conversation behind it; and
     * no unsent draft either, because words typed and not yet sent are a reason
     * to come back. The daemon checks the message log again before it deletes
     * anything, so a list row a poll old cannot take a real conversation with it.
     */
    fun leftEmpty(chat: Chat?, draft: String): Boolean =
        chat != null && !chat.running && chat.turns == 0 && chat.pending == 0 &&
            chat.claudeSessionId == null && chat.lastSnippet == null && draft.isBlank()

    /**
     * Where the daemon cuts a title — `huginn-appd.js`, `slice(0, 60)`.
     *
     * Mirrored rather than negotiated: nothing here changes the title, it only
     * notices that a title of exactly this length probably lost something.
     */
    const val DAEMON_TITLE_MAX: Int = 60

    /** A chat with turns but no name. Something was said; nothing named it. */
    const val UNTITLED: String = "Untitled"

    /**
     * A chat nobody has said anything in.
     *
     * A DIFFERENT FACT from [UNTITLED], and the one the reader needs. Nothing
     * failed to name these — the daemon titles a chat from its first message and
     * there has not been one — so "Untitled" reads as a fault where "Empty chat"
     * reads as a state, and the thing to do about one is type in it or delete it.
     */
    const val EMPTY: String = "Empty chat"

    /** Characters that end a sentence, i.e. evidence the title was NOT cut. */
    private const val ENDINGS: String = ".!?…"

    /**
     * A chat's title, with the ellipsis the daemon's slice did not add.
     *
     * Exactly [DAEMON_TITLE_MAX] characters AND not ending on a sentence is the
     * whole test. Sixty characters is a length rather than a proof, so a message
     * that genuinely finished on a full stop is left alone — marking that would
     * invent a truncation, which is the same class of error in the other
     * direction.
     */
    fun title(raw: String?): String? {
        val t = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (t.length != DAEMON_TITLE_MAX) return t
        if (t.last() in ENDINGS) return t
        return "$t…"
    }

    /** What a list row calls this chat. */
    fun listLabel(chat: Chat): String {
        title(chat.title)?.let { return it }
        val said = chat.turns > 0 || !chat.lastSnippet.isNullOrBlank()
        return if (said) UNTITLED else EMPTY
    }
}
