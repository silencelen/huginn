package com.silencelen.huginn.share

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The `share_request` push (F5): a notification "<session> asks to see your
 * screen" whose tap opens the app on the card. It never accepts, never
 * captures, and carries no button.
 */
class ShareRequestNoticeTest {

    private val payload = """{"shareId":"0b6f4c1e","session":"build","kind":"watch","reason":"check the layout"}"""

    @Test
    fun `a share request becomes a notice in huginn's own words, the reason a labelled line`() {
        val n = ShareRequestNotice.fromPush("share_request", "build", payload)!!
        assertEquals("0b6f4c1e", n.shareId)
        assertEquals("build asks to see your screen", n.title)
        assertEquals("Its reason: check the layout", n.text)
    }

    @Test
    fun `the session's words cannot steer the notice`() {
        val bidi = "\u202Eevil\u2066"
        val p = """{"shareId":"x1","session":"build$bidi","kind":"watch","reason":"line one\nline two $bidi"}"""
        val n = ShareRequestNotice.fromPush("share_request", "ignored", p)!!
        assertEquals("buildevil asks to see your screen", n.title)
        assertEquals("Its reason: line one line two evil", n.text)
        assertFalse(n.text.contains("\""))
    }

    @Test
    fun `other kinds and a request without a share id are not share notices`() {
        assertNull(ShareRequestNotice.fromPush("session_attention", "build", payload))
        assertNull(ShareRequestNotice.fromPush("share_request", "build", """{"session":"build"}"""))
        assertNull(ShareRequestNotice.fromPush("share_request", "build", "not json"))
        assertNull(ShareRequestNotice.fromPush("share_request", "build", null))
    }

    @Test
    fun `the notice's tap only opens the app - no action, no accept, no capture`() {
        val src = File(locate(), "app/src/main/kotlin/com/silencelen/huginn/share/ShareRequestNotice.kt").readText()
            .replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""//[^\n]*"""), "")
        assertFalse("a button on the request", src.contains("addAction("))
        for (call in listOf("acceptShare", "consented", "accept(", "getMediaProjection", "createScreenCaptureIntent", "startForegroundService")) {
            assertFalse("the push path calls $call", src.contains(call))
        }
        assertTrue("its tap opens the app", src.contains("PendingIntent.getActivity("))
    }

    @Test
    fun `the messaging service posts the share notice instead of the generic one`() {
        val src = File(locate(), "app/src/main/kotlin/com/silencelen/huginn/notify/HuginnMessagingService.kt").readText()
        assertTrue(src.contains("ShareRequestNotice.fromPush("))
        assertTrue("the generic post must not also fire", Regex("""shareAsk != null""").containsMatchIn(src))
    }

    @Test
    fun `over the open app the request is posted quietly, in the shade, on a channel that never pops up`() {
        val front = ShareRequestNotice.presentation(appInFront = true)
        assertEquals(ShareRequestNotice.QUIET_CHANNEL, front.channel)
        assertFalse("a heads-up over the card", front.headsUp)
        assertFalse("a sound over the card", front.sound)
        assertTrue("a request must never be dropped while the app is in front", front.post)
    }

    @Test
    fun `with the app away the request is the loud heads-up it always was`() {
        val away = ShareRequestNotice.presentation(appInFront = false)
        assertEquals(ShareRequestNotice.CHANNEL, away.channel)
        assertTrue(away.headsUp)
        assertTrue(away.post)
        assertTrue(ShareRequestNotice.QUIET_CHANNEL != ShareRequestNotice.CHANNEL)
    }

    @Test
    fun `the push path asks the foreground state and the notice goes away with the request`() {
        val src = File(locate(), "app/src/main/kotlin/com/silencelen/huginn/share/ShareRequestNotice.kt").readText()
        assertTrue(src.contains("Foreground.resumed"))
        assertTrue("both channels are posted under the same id, so one cancel removes either", src.contains("notificationId(n.shareId)"))
        assertTrue(src.contains("setTimeoutAfter(LIFE_MS)"))
        val rt = File(locate(), "app/src/main/kotlin/com/silencelen/huginn/share/ShareRuntime.kt").readText()
        assertTrue(rt.contains("ShareRequestNotice.withdraw(app, gone)"))
    }

    private fun locate(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
}
