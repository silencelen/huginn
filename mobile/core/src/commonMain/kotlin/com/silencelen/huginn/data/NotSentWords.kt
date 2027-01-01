package com.silencelen.huginn.data

import kotlin.time.TimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Words that were sent and did not go, and that no box can have back: their chat has been deleted, or their session has ended, and the next one with its
 * name is not meant. Nothing else has them. So each of them is said until somebody has read it, and none takes the place of another. Closing the app is not
 * reading it: they are stored with the drafts.
 *
 * @param changed they are to be written down
 * @param now a clock, in milliseconds
 */
class NotSentWords(private val changed: () -> Unit = {}, private val now: () -> Long = { began.elapsedNow().inWholeMilliseconds }) {
    /**
     * ⚠ No data class: the same words, sent twice, are two of them. To Compose two that are equal are one, and what is pressed stayed with the first.
     *
     * @param what the sentence in front of the [words]
     */
    class One(val what: String, val words: String) {
        /** All that is said: with the words in it, or the beginning of them, on one line. */
        val line: String get() = words.replace(Regex("\\s+"), " ").let { "$what “${it.take(SHOWN)}${if (it.length > SHOWN) "…" else ""}”" }
    }

    private val waiting = MutableStateFlow<List<One>>(emptyList())

    /** The first is the one that is said now. */
    val all: StateFlow<List<One>> = waiting.asStateFlow()

    fun says(what: String, words: String) {
        waiting.update { it + One(what, words.trim()) }
        changed()
    }

    /** [words] stood in the box under the name [name], which a session gets that they may not be for. */
    fun saysEarlier(name: String, words: String) = says("What you typed earlier for “$name” was not sent:", words)

    private var readAt = -PRESS_MS

    /**
     * [one] was read, or its words are taken along by [takes], which answers whether that worked: then it goes. The second press of a double click finds the next
     * one in its place already, and is not meant for that.
     */
    fun read(one: One, takes: (String) -> Boolean = { true }) {
        if (waiting.value.firstOrNull() !== one || now() - readAt < PRESS_MS || !takes(one.words)) return
        readAt = now()
        waiting.update { it.drop(1) }
        changed()
    }

    /** What the store gets: the [drafts], and these beside them, each under a key of its own. */
    fun with(drafts: Map<String, String>): Map<String, String> =
        drafts + waiting.value.withIndex().associate { (i, one) -> "$KEPT$i ${one.what}" to one.words }

    private var taken = false

    /**
     * What was [stored] the last time: those that nobody had read are said again, and the rest are the drafts. ⚠ Said again once: a second window reads the same store, and what it has of them is
     * here already, or has been read meanwhile.
     */
    fun from(stored: Map<String, String>): Map<String, String> {
        val these = stored.filterKeys { it.startsWith(KEPT) }
        if (taken || these.isEmpty()) { taken = true; return stored - these.keys }
        taken = true
        val before = these.entries.map { (key, words) -> key.removePrefix(KEPT).split(" ", limit = 2) to words }.sortedBy { it.first[0].toIntOrNull() ?: 0 }
        waiting.update { now -> before.map { (key, words) -> One(key.getOrElse(1) { "Not sent:" }, words) } + now }
        return stored - these.keys
    }

    private companion object {
        const val SHOWN = 240
        const val PRESS_MS = 500L
        val began = TimeSource.Monotonic.markNow()
        const val KEPT = "notsent:"
    }
}
