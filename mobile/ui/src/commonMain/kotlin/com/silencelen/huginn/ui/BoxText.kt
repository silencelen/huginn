package com.silencelen.huginn.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * WHAT SOMEBODY HAS TYPED IS THEIRS. A message that comes back, dictated words, a quote or a shared text is put beside it and takes none of it
 * away, not a space at its end either: the next word would stand against the last one. And the caret stays where they write.
 */
object BoxText {
    /**
     * [message], which could not be sent, and what has been [typed] since. One without words, a picture alone, adds none. What was sent [before] it and came back as well
     * stays in front of it, where it still stands at the beginning.
     */
    fun cameBack(message: String, typed: String, before: String = ""): String {
        if (typed.isEmpty() || message.isEmpty()) return typed.ifEmpty { message }
        val front = before + between(before)
        if (before.isNotEmpty() && (typed == before || typed.startsWith(front))) return front + cameBack(message, typed.drop(front.length))
        return message + between(message) + typed
    }

    /** What sets something off from [before]: a blank line, or as much of one as is not there yet. */
    fun between(before: String): String = if (before.endsWith("\n")) "" else if (before.trimEnd() == before) "\n\n" else "\n"

    /**
     * The box that held [was] and holds [now] by something else than typing there. What was put before the caret moves it along, and so does
     * what was put right where it is: a quote or dictated words, which one goes on after. ⚠ But not a message that came back by itself, which
     * the phone puts on the next line (`foldBack`): whoever is in the middle of a word goes on with that word.
     *
     * ⚠ What is selected is what somebody has selected. New words are never selected with it, or the next letter would take their place: where
     * they come right behind it or instead of it, nothing is selected any more and one goes on after them.
     */
    fun follows(was: TextFieldValue, now: String): TextFieldValue {
        val old = was.text; val marked = was.selection
        if (old == now) return was
        if (old.isEmpty()) return TextFieldValue(now, TextRange(now.length))
        val behind = if (now.startsWith(old)) now.substring(old.length) else ""
        if (behind.startsWith("\n") && !behind.startsWith("\n\n")) return TextFieldValue(now, marked)
        if (!marked.collapsed && marked.max == old.length && behind.isNotEmpty()) return TextFieldValue(now, TextRange(now.length))
        val more = now.length - old.length
        if (now.endsWith(old)) return TextFieldValue(now, marked.moved { it + more })
        val after = old.substring(marked.max)
        if (!marked.collapsed && now.length >= marked.min + after.length && now.startsWith(old.substring(0, marked.min)) && now.endsWith(after)) return TextFieldValue(now, TextRange(now.length - after.length))
        val front = old.commonPrefixWith(now).length
        val back = old.drop(front).commonSuffixWith(now.drop(front)).length
        fun at(caret: Int) = if (caret < front) caret else if (caret >= old.length - back) caret + more else now.length - back
        return TextFieldValue(now, marked.moved(::at))
    }

    /** Both its ends moved, and still in the direction in which it was drawn. */
    private fun TextRange.moved(to: (Int) -> Int) = if (reversed) TextRange(to(max), to(min)) else TextRange(to(min), to(max))
}
