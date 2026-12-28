package com.silencelen.huginn

import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskCalls
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Who comes next of all that the buddy has to tell on the desktop. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskCallsTest {
    private fun asks(key: String, words: String = "Shall I?") = DeskCall(key, key, words, asks = true)
    private fun news(key: String) = DeskCall(key, key, "It is done.", asks = false)

    @Test
    fun `after they were put off whoever has waited longest is first again`() {
        var t = 0L
        val calls = DeskCalls { t }
        calls.post(asks("a")); t = 1_000; calls.post(asks("b")); t = 2_000; calls.post(asks("a", "And this?"))
        assertEquals(listOf("a", "b"), calls.due().map { it.key })
        t = 3_000
        calls.later()
        assertEquals(listOf(), calls.due())
        t += DeskCalls.LATER_MS
        assertEquals(listOf("a", "b"), calls.due().map { it.key })
        // Somebody had one of them first, and it is still that when it was put off as well.
        calls.first("b"); calls.later(); t += DeskCalls.LATER_MS
        assertEquals(listOf("b", "a"), calls.due().map { it.key })
    }

    @Test
    fun `what ends by itself comes before all who wait`() {
        var t = 0L
        val calls = DeskCalls { t }
        calls.post(asks("a")); t = 1_000; calls.post(asks("b")); t = 2_000; calls.post(asks("c").copy(ends = true)); calls.post(news("d"))
        assertEquals(listOf("c", "a", "b", "d"), calls.due().map { it.key })
        // But not before the one that its person has asked for. It is still there beside that.
        calls.first("b")
        assertEquals(listOf("b", "c", "a", "d"), calls.due().map { it.key })
        calls.first("nobody")
        assertEquals(listOf("b", "c", "a", "d"), calls.due().map { it.key })
        // The next one that ends was not there when they did.
        t = 3_000; calls.post(asks("e").copy(ends = true))
        assertEquals(listOf("c", "e", "b", "a", "d"), calls.due().map { it.key })
    }

    @Test
    fun `one that is read only now is still put off, and another question is not`() {
        var t = 0L
        val calls = DeskCalls { t }
        calls.post(asks("a").copy(nth = 1)); calls.later(); t = 1_000
        calls.post(asks("a").copy(nth = 2, about = "npm test"), read = true)
        assertEquals(listOf(), calls.due())
        t = DeskCalls.LATER_MS
        assertEquals(listOf("npm test"), calls.due().map { it.about })
        calls.later()
        calls.post(asks("a").copy(nth = 3))
        assertEquals(listOf("a"), calls.due().map { it.key })
    }

    @Test
    fun `another question in the same words is told of though the last one was put off`() {
        var t = 0L
        val calls = DeskCalls { t }
        calls.post(asks("a").copy(nth = 1)); calls.later(); t = 1_000
        calls.post(asks("a").copy(nth = 1))
        assertEquals(listOf(), calls.due())
        calls.post(asks("a").copy(nth = 2))
        assertEquals(listOf("a"), calls.due().map { it.key })
    }
    private fun TestScope.calls() = DeskCalls { testScheduler.currentTime }
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }
    private val DeskCalls.order get() = due().map { it.key }

    @Test
    fun `whoever has waited for longest comes first and news after all of them`() = runTest {
        val calls = calls()
        calls.post(news("rome")); pass(10)
        calls.post(asks("website")); pass(10)
        calls.post(asks("photos"))
        assertEquals(listOf("website", "photos", "rome"), calls.order)
        calls.over(listOf("website"))
        assertEquals(listOf("photos", "rome"), calls.order)
    }

    @Test
    fun `another question of the same one has its turn`() = runTest {
        val calls = calls()
        calls.post(asks("website")); pass(10)
        calls.post(asks("photos")); pass(10)
        calls.post(asks("website", "And now?"))
        assertEquals(listOf("website", "photos"), calls.order)
        assertEquals("And now?", calls.due().first().words)
    }

    @Test
    fun `a question in the place of news has a turn of its own, and nothing of what was said to that`() = runTest {
        val calls = calls()
        calls.post(news("website")); pass(10)
        calls.post(asks("photos")); pass(10)
        calls.post(asks("website"), read = true)
        assertEquals(listOf("photos", "website"), calls.order)
        calls.post(news("recipes"))
        calls.later()
        pass(1_000)
        calls.post(asks("recipes"), read = true)
        assertEquals(listOf("recipes"), calls.order)
        assertEquals(testScheduler.currentTime, calls.since("recipes"))
    }

    @Test
    fun `what is put off is gone for a quarter of an hour and what comes meanwhile is not`() = runTest {
        val calls = calls()
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { calls.turns.collect { seen += it.map(DeskCall::key) } }
        runCurrent()
        calls.post(asks("website"))
        runCurrent()
        calls.later()
        runCurrent()
        calls.post(asks("photos"))
        pass(DeskCalls.LATER_MS - 1)
        assertEquals(listOf(listOf(), listOf("website"), listOf(), listOf("photos")), seen)
        assertEquals(setOf("website", "photos"), calls.keys)
        pass(2)
        assertEquals(listOf("photos", "website"), seen.last())
    }

    @Test
    fun `put off it stays so while it says the same, and a new question of it does not wait`() = runTest {
        val calls = calls()
        calls.post(asks("website"))
        calls.later()
        pass(1_000)
        calls.post(asks("website"))
        assertEquals(listOf(), calls.order)
        calls.post(asks("website", "And now?"))
        assertEquals(listOf("website"), calls.order)
    }

    @Test
    fun `one that is pressed is next, and so is the one that is pressed after that`() = runTest {
        val calls = calls()
        for (key in listOf("a", "b", "c")) { calls.post(asks(key)); pass(10) }
        calls.first("c")
        assertEquals(listOf("c", "a", "b"), calls.order)
        calls.first("b")
        assertEquals(listOf("b", "c", "a"), calls.order)
        calls.first("nobody")
        assertEquals(listOf("b", "c", "a"), calls.order)
        // Put off with the others, it comes back as one of them: whoever is told of by then is not sent away for it.
        calls.later()
        pass(60_000)
        calls.post(asks("d"))
        pass(DeskCalls.LATER_MS)
        assertEquals(listOf("d", "b", "c", "a"), calls.order)
    }

    @Test
    fun `news comes after whoever asks, but for the one that somebody has chosen`() = runTest {
        val calls = calls()
        for (n in 1..5) calls.post(news("chat $n"))
        calls.post(asks("a"))
        calls.post(asks("b"))
        assertEquals(listOf("a", "b", DeskCalls.NEWS), calls.order)
        assertEquals(listOf("a", "b", "chat 1", "chat 2", "chat 3", "chat 4", "chat 5"), calls.each().map { it.key })
        calls.first("chat 4")
        assertEquals(listOf("chat 4", "a", "b", DeskCalls.NEWS), calls.order)
        assertEquals("4 things have happened", calls.due().last().title)
        calls.over(listOf("chat 5"))
        assertEquals(listOf("chat 4", "a", "b", "chat 1", "chat 2", "chat 3"), calls.order)
        calls.later()
        assertEquals(listOf(), calls.each())
    }

    @Test
    fun `much news is told as one, and is over as one`() = runTest {
        val calls = calls()
        for (n in 1..3) calls.post(news("chat $n"))
        assertEquals(listOf("chat 1", "chat 2", "chat 3"), calls.order)
        calls.post(news("chat 4"))
        val all = calls.due().single()
        assertEquals("4 things have happened", all.title)
        assertEquals("chat 1, chat 2, chat 3, chat 4", all.words)
        calls.over(all.of)
        assertEquals(setOf(), calls.keys)
    }
}
