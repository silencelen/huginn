package com.silencelen.huginn

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * appd 3.29: the phone's pane poll echoes the queue hash (`qheld`) and puts the
 * held queue back into frames that carried only the hash, through the same
 * [com.silencelen.huginn.data.ScreenQueueFeed] the desktop uses (its behaviour
 * is ScreenQueueFeedTest's). The view model cannot run in a unit test, so this
 * holds the wiring in place; the list row's mark counts Claude Code's queue.
 */
class ScreenQueueFeedWiringTest {

    @Test
    fun `the view model's pane poll echoes the queue hash and applies every answer through the feed`() {
        val vm = source("app/src/main/kotlin/com/silencelen/huginn/ui/HuginnViewModel.kt")
        val start = vm.indexOf("fun startScreenPolling(")
        assertTrue("startScreenPolling not found", start >= 0)
        val body = vm.substring(start, vm.indexOf("fun stopScreenPolling(", start))
        val feed = body.indexOf("val queueFeed = ScreenQueueFeed()")
        val loop = body.indexOf("while (isActive)")
        assertTrue("one feed per poll loop, made before the loop", feed in 0 until loop)
        assertTrue("the ask echoes the held hash", body.contains("queueHash = queueFeed.echo(),"))
        val take = body.indexOf("val s = queueFeed.take(answer)")
        assertTrue("every answer goes through the feed first", take in 0 until body.indexOf("_screen.value = s\n"))
    }

    @Test
    fun `the session row's queued mark counts Claude Code's own queue`() {
        val list = source("app/src/main/kotlin/com/silencelen/huginn/ui/SessionsScreen.kt")
        assertTrue(list.contains("SendQueue.rowMark(s.pendingSends, SendQueue.ccQueued(s.ccQueue))"))
    }

    private fun source(path: String): String = File(mobileRoot(), path).readText()

    private fun mobileRoot(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("cannot find the gradle root from ${File("").absolutePath}")
}
