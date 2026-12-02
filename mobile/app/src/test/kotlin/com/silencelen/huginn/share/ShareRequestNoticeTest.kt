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

    private fun locate(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
}
