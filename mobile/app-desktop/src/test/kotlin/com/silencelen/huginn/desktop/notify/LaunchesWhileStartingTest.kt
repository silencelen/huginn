package com.silencelen.huginn.desktop.notify

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The app is started again while it starts: the icon pressed twice, three times, or a link clicked. One app comes of it. */
class LaunchesWhileStartingTest {
    private val dir: File = Files.createTempDirectory("si").toFile()
    private val other: File = Files.createTempDirectory("so").toFile()
    private val held = mutableListOf<SingleInstance>()

    @AfterTest fun tearDown() { held.forEach { it.close() }; dir.setWritable(true); dir.deleteRecursively(); other.deleteRecursively() }

    @Test
    fun `what comes while it starts is kept, and the start shows itself each time`() {
        val shown = AtomicInteger()
        val early = LaunchesWhileStarting { shown.incrementAndGet() }
        val got = mutableListOf<String>()
        early.url("")
        early.url("huginn://sessions/orchard")
        early.url("")
        assertEquals(3, shown.get())
        early.ready(onUrl = { got += it }, onQuit = { got += "quit" })
        assertEquals(listOf("", "huginn://sessions/orchard"), got)
        early.url("huginn://chats")
        early.quit()
        assertEquals(listOf("", "huginn://sessions/orchard", "huginn://chats", "quit"), got)
        assertEquals(3, shown.get())
    }

    @Test
    fun `a request to quit is not lost in a start`() {
        val early = LaunchesWhileStarting()
        val got = mutableListOf<String>()
        early.quit()
        early.ready(onUrl = { got += it }, onQuit = { got += "quit" })
        assertEquals(listOf("quit"), got)
    }

    @Test
    fun `eight launches in one moment make one app`() {
        val go = CountDownLatch(1)
        val done = CountDownLatch(8)
        val apps = AtomicInteger()
        val summons = AtomicInteger()
        repeat(8) {
            thread(isDaemon = true) {
                go.await()
                val mine = SingleInstance.claimOrForward(dir, null, other)
                if (mine != null) {
                    apps.incrementAndGet()
                    synchronized(held) { held += mine }
                    mine.listen(onUrl = { summons.incrementAndGet() })
                }
                done.countDown()
            }
        }
        go.countDown()
        assertTrue(done.await(20, TimeUnit.SECONDS))
        assertEquals(1, apps.get())
        assertEquals(7, summons.get())
    }

    @Test
    fun `a start that never opens its door does not keep the app away`() {
        held += assertNotNull(SingleInstance.claimOrForward(dir, null, other)) // and nobody listens
        held += assertNotNull(SingleInstance.claimOrForward(dir, null, other, waitMs = 300))
    }

    /** What a person says, and when; null for ever where they say nothing. */
    private class Asked(private val says: Boolean?) : SingleInstance.Hung {
        val gone = java.util.concurrent.atomic.AtomicBoolean()
        val waits = java.util.concurrent.CountDownLatch(1)
        override fun openAnyway(waitMs: Long): Boolean? { waits.countDown(); if (says == null) Thread.sleep(waitMs); return says }
        override fun over() { gone.set(true) }
    }

    @Test
    fun `a copy that has the place and does not answer is said to be there, and the person decides`() {
        held += assertNotNull(SingleInstance.claimOrForward(dir, null, other)) // and nobody listens: it hangs
        var asked = 0
        val no = Asked(false)
        assertNull(SingleInstance.claimOrForward(dir, null, other, waitMs = 60_000, sayAfterMs = 200) { asked++; no }, "closed, and a second app came up")
        assertTrue(no.gone.get())
        val yes = Asked(true)
        held += assertNotNull(SingleInstance.claimOrForward(dir, null, other, waitMs = 60_000, sayAfterMs = 200) { asked++; yes }, "opened anyway, and there is no app")
        assertTrue(yes.gone.get())
        assertEquals(2, asked, "asked once each")
    }

    @Test
    fun `nobody is asked about one that answers in time, and the question goes when it does later`() {
        val first = assertNotNull(SingleInstance.claimOrForward(dir, null, other)).also { held += it }
        val silent = Asked(null)
        var second: SingleInstance? = first
        val launch = kotlin.concurrent.thread { second = SingleInstance.claimOrForward(dir, null, other, waitMs = 60_000, sayAfterMs = 100) { silent } }
        assertTrue(silent.waits.await(20, java.util.concurrent.TimeUnit.SECONDS), "nobody was asked about a copy that hangs")
        first.listen(onUrl = {}, onQuit = {})
        launch.join(20_000)
        assertNull(second, "the first one answers now, and the second went on beside it")
        assertTrue(silent.gone.get(), "the question is still there")
        assertNull(SingleInstance.claimOrForward(dir, null, other, sayAfterMs = 0) { error("asked about one that answers") })
    }

    @Test
    fun `a settings folder that cannot be written still makes one app`() {
        // A file where the folder should be: no rights are asked, so this holds for root, too.
        val none = File(dir, "file").apply { writeText("") }.let { File(it, "huginn-desktop-kt") }
        val first = assertNotNull(SingleInstance.claimOrForward(none, null, other)).also { held += it }
        first.listen(onUrl = {})
        assertNull(SingleInstance.claimOrForward(none, null, other))
        first.close()
        assertNotNull(SingleInstance.claimOrForward(none, null, other)).also { held += it }
    }
}
