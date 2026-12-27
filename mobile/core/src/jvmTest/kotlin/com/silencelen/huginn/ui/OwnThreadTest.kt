package com.silencelen.huginn.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** What plays something for as long as somebody listens has a thread for that, and gives it back. */
class OwnThreadTest {
    private fun there(name: String) = Thread.getAllStackTraces().keys.any { it.name == name && it.isAlive }
    private fun gone(name: String) { val end = System.nanoTime() + 10_000_000_000; while (there(name)) { check(System.nanoTime() < end) { "$name is there still" }; Thread.sleep(2) } }

    @Test
    fun `it comes back when that is over`() = runBlocking {
        var on: Thread? = null
        onOwnThread("own-1") { goesOn -> on = Thread.currentThread(); assertTrue(goesOn()) }
        assertNotEquals(Thread.currentThread(), on)
        assertTrue(on!!.isDaemon, "no app stays open for it")
        assertEquals("own-1", on!!.name)
        gone("own-1")
    }

    @Test
    fun `cancelled, it is told so, and nothing of it is left`() = runBlocking {
        val began = CompletableDeferred<Unit>()
        val lets = CountDownLatch(1)
        val over = AtomicBoolean(false)
        val it = launch(Dispatchers.Default) {
            onOwnThread("own-2") { goesOn ->
                began.complete(Unit)
                while (goesOn()) Thread.sleep(1)
                // It has something to put away first.
                lets.await()
                over.set(true)
            }
        }
        began.await()
        val ends = async { it.cancelAndJoin(); over.get() }
        while (!it.isCancelled) delay(1)
        assertFalse(ends.isCompleted)
        lets.countDown()
        assertTrue(withTimeout(10_000) { ends.await() }, "it waits until that is done")
        gone("own-2")
    }

    @Test
    fun `what goes wrong in there is the end of it and of nothing else`() = runBlocking {
        onOwnThread("own-3") { throw IllegalStateException("the output has gone") }
        gone("own-3")
    }

    @Test
    fun `nor does the app fall over what no program reckons with`() = runBlocking {
        val was = Thread.getDefaultUncaughtExceptionHandler()
        val fell = CopyOnWriteArrayList<Throwable>()
        // What nobody has caught on a thread comes here. On a phone that is the end of the app.
        Thread.setDefaultUncaughtExceptionHandler { _, what -> fell += what }
        try {
            onOwnThread("own-4") { throw NoClassDefFoundError("a library that is not there") }
            gone("own-4")
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(was)
        }
        assertEquals(emptyList<Throwable>(), fell)
    }
}
