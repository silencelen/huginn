package com.silencelen.huginn.data

import java.lang.reflect.Proxy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Words that no box has any more: nothing else has them, so none of them may get lost before somebody has read it. */
@OptIn(ExperimentalCoroutinesApi::class)
class NotSentWordsTest {
    /** A store that keeps the drafts, and is asked for nothing else. */
    private fun settings(): HuginnSettings {
        val kept = MutableStateFlow<Map<String, String>>(emptyMap())
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(HuginnSettings::class.java)) { _, what, given ->
            @Suppress("UNCHECKED_CAST")
            when (what.name) { "getDrafts" -> kept; "setDrafts" -> { kept.value = given!![0] as Map<String, String> }; else -> error("asked for ${what.name}") }
        } as HuginnSettings
    }

    @Test
    fun `none takes the place of another`() {
        var at = 0L; val words = NotSentWords(now = { at }); fun NotSentWords.read() { at += 600; all.value.firstOrNull()?.let { read(it) } }; words.says("“orchard” has ended. Not sent:", " prune the pears\n"); words.says("“a talk” has been deleted. Not sent:", "plums")
        assertEquals("“orchard” has ended. Not sent: “prune the pears”", words.all.value.first().line)
        words.read(); assertEquals("plums", words.all.value.single().words); words.read(); words.read(); assertEquals(emptyList(), words.all.value)
        words.says("Not sent:", "pears\n\n[Attached file at /up/plan.txt]"); assertEquals("Not sent: “pears [Attached file at /up/plan.txt]”", words.all.value.single().line, "on one line"); words.read()
        val long = "pears ".repeat(200); words.says("Not sent:", long)
        assertEquals("true ${long.trim()}", words.all.value.single().let { "${it.line.length < 300 && it.line.endsWith("…”")} ${it.words}" }, "all of them are there to be copied")
    }

    @Test
    fun `a double click is for one of them, and words that the clipboard did not take stay`() {
        var at = 0L; val words = NotSentWords(now = { at }); for (i in 1..3) words.says("Not sent:", "$i"); val copied = ArrayList<String>()
        fun press(takes: Boolean = true) = words.read(words.all.value.first()) { copied += it; takes }
        press(takes = false); press(); at += 120; press(); assertEquals("[1, 1] [2, 3]", "$copied ${words.all.value.map { it.words }}")
        at += 500; val two = words.all.value.first(); press(); at += 500; words.read(two); assertEquals("[1, 1, 2] [3]", "$copied ${words.all.value.map { it.words }}", "and a press for one that is gone is for none")
    }

    /** Two that say the same are two: the page that shows them took the second for the first, and no press did anything any more. */
    @Test
    fun `the same words twice are two of them`() {
        val words = NotSentWords(now = { 0 }); repeat(2) { words.says("Not sent:", "continue") }
        assertEquals("2 false", "${words.all.value.size} ${words.all.value.let { (a, b) -> a == b }}")
    }

    /** Two windows of one app have one list, and each reads the store as it opens. */
    @Test
    fun `what was stored is said again once`() {
        val before = NotSentWords(); before.says("Not sent:", "pears"); val stored = before.with(mapOf("sess:meadow" to "half a word"))
        val words = NotSentWords()
        repeat(2) { assertEquals(mapOf("sess:meadow" to "half a word"), words.from(stored)) }; assertEquals(listOf("pears"), words.all.value.map { it.words })
        val empty = NotSentWords(); empty.from(emptyMap()); empty.says("Not sent:", "plums"); assertEquals(emptyMap(), empty.from(empty.with(emptyMap()))); assertEquals(listOf("plums"), empty.all.value.map { it.words })
    }

    /** The list has the new name before the answer to the rename is here, and somebody has opened it and types. */
    @Test
    fun `a draft that moves to a name that has one already stands in front of that`() = runTest {
        val book = DraftBook(settings(), this); book.load(); book.set("sess:orchard", "half a thought"); book.set("sess:garden", "and one more")
        book.move("sess:orchard", "sess:garden"); assertEquals(mapOf("sess:garden" to "half a thought\nand one more"), book.drafts.value)
        book.set("sess:orchard", ""); book.move("sess:orchard", "sess:garden"); assertEquals("half a thought\nand one more", book["sess:garden"]); advanceUntilIdle()
    }

    /** The app is closed, or the phone ends it, before anybody has looked. */
    @Test
    fun `they are there again after a restart, in their order, and are no draft`() = runTest {
        val store = settings()
        val before = DraftBook(store, this); before.load(); before.set("sess:meadow", "half a word")
        fun NotSentWords.read() { Thread.sleep(510); all.value.firstOrNull()?.let { read(it) } }
        for (i in 1..12) before.notSent.says("“talk $i” has been deleted. Not sent:", "words $i"); before.notSent.read(); advanceUntilIdle()
        val next = DraftBook(store, this); next.notSent.says("“orchard” has ended. Not sent:", "newer than those"); next.load()
        assertEquals((2..12).map { "words $it" } + "newer than those", next.notSent.all.value.map { it.words })
        assertEquals("“talk 2” has been deleted. Not sent: “words 2”", next.notSent.all.value.first().line)
        assertEquals(mapOf("sess:meadow" to "half a word"), next.drafts.value)
        repeat(12) { next.notSent.read() }; advanceUntilIdle()
        assertEquals(mapOf("sess:meadow" to "half a word"), DraftBook(store, this).also { it.load() }.let { assertEquals(emptyList(), it.notSent.all.value); it.drafts.value })
    }
}
