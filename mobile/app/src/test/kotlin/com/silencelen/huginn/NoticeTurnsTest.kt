package com.silencelen.huginn

import android.app.Notification
import android.app.NotificationManager
import com.silencelen.huginn.notify.NoticeTurns
import com.silencelen.huginn.notify.seenLocked
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which notices the buddy may go into, whatever the system lists: it does what it is told a moment later. */
class NoticeTurnsTest {
    private val turns = NoticeTurns()
    /** What the system was told. */
    private val calls = CopyOnWriteArrayList<String>()

    @Test
    fun `into one that was taken down it does not go, though that is listed still`() {
        turns.gives(1, made = 7) { calls += "up" }
        assertTrue(turns.stays(1, 7))
        turns.gives(1, made = null) { calls += "down" }
        assertFalse(turns.stays(1, 7))
        assertFalse(turns.changes(1, 7, isUp = { true }) { calls += "picture" })
        assertEquals(listOf("up", "down"), calls)
    }

    @Test
    fun `nor is the last question put over the next, or over what was said of it`() {
        turns.gives(1, made = 7) {}
        turns.gives(1, made = 8) {}
        assertFalse(turns.changes(1, 7, isUp = { true }) { calls += "the last" })
        assertTrue(turns.changes(1, 8, isUp = { true }) { calls += "the next" })
        // One that is not of a session that waits.
        turns.gives(1, made = null) {}
        assertFalse(turns.stays(1, 8))
        assertEquals(listOf("the next"), calls)
    }

    @Test
    fun `nor into one that is gone by the last look, whoever took it away`() {
        turns.gives(1, made = 7) {}
        assertFalse(turns.changes(1, 7, isUp = { calls += "a look"; false }) { calls += "picture" })
        assertTrue(turns.changes(1, 7, isUp = { calls += "a look"; true }) { calls += "picture" })
        assertEquals("the look is the last thing before it", listOf("a look", "a look", "picture"), calls)
    }

    @Test
    fun `one that is up since before the app was started again may have it`() {
        assertTrue(turns.stays(5, 3))
        assertTrue(turns.changes(5, 3, isUp = { true }) { calls += "picture" })
    }

    @Test
    fun `what the app does meanwhile comes after the picture, and never between the look and that`() {
        turns.gives(1, made = 7) {}
        val looks = CountDownLatch(1); val goes = CountDownLatch(1)
        val buddy = thread { turns.changes(1, 7, isUp = { looks.countDown(); goes.await(); true }) { calls += "picture" } }
        looks.await()
        val answered = thread { turns.gives(1, made = null) { calls += "down" } }
        while (answered.isAlive && answered.state != Thread.State.BLOCKED) Thread.sleep(1)
        goes.countDown(); buddy.join(); answered.join()
        assertEquals(listOf("picture", "down"), calls)
    }

    @Test
    fun `no other code puts up or takes down what may stand at a session's place`() {
        val code = File("src/main/kotlin").walk().filter { it.extension == "kt" && it.name != "PhoneNotices.kt" }.associate { it.name to it.readText() }
        assertTrue("${code.size} files", code.size > 100)
        val past = Regex("""\.(cancel|notify)\(\s*SessionWatchWorker\.notificationIdFor""")
        assertEquals(emptyList<String>(), code.filterValues { past.containsMatchIn(it) }.keys.toList())
        // These have the place as a number.
        for (one in listOf("SessionWatchWorker.kt", "AnswerReceiver.kt")) assertFalse(one, Regex("""\.(cancel|notify)\(\s*notificationId\b""").containsMatchIn(code.getValue(one)))
    }

    @Test
    fun `a silent notice is on a locked screen that has silent ones, and none is where they are kept from it`() {
        // As a channel has it for which nobody has said anything.
        val unset = -1000
        fun seen(importance: Int, silent: Boolean, visibility: Int = unset) = seenLocked(importance, visibility, silent)
        for (importance in listOf(NotificationManager.IMPORTANCE_DEFAULT, NotificationManager.IMPORTANCE_HIGH)) assertEquals(true to true, seen(importance, silent = false) to seen(importance, silent = true))
        assertEquals(false to true, seen(NotificationManager.IMPORTANCE_LOW, silent = false) to seen(NotificationManager.IMPORTANCE_LOW, silent = true))
        // Those that are made small as well are never there.
        assertEquals(false to false, seen(NotificationManager.IMPORTANCE_MIN, silent = false) to seen(NotificationManager.IMPORTANCE_MIN, silent = true))
        assertTrue("what they say is hidden", seen(NotificationManager.IMPORTANCE_HIGH, silent = false, visibility = Notification.VISIBILITY_PRIVATE))
        assertFalse(seen(NotificationManager.IMPORTANCE_HIGH, silent = true, visibility = Notification.VISIBILITY_SECRET))
    }
}
