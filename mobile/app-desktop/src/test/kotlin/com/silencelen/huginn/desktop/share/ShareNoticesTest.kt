package com.silencelen.huginn.desktop.share

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** J7: a share request through the app's own notifier (no core tray attached). */
class ShareNoticesTest {

    private val posted = mutableListOf<List<String>>()
    private val withdrawn = mutableListOf<String>()
    private val notices = ShareNotices(
        post = { key, title, body, session -> posted += listOf(key, title, body, session) },
        withdraw = { withdrawn += it },
    )
    private val offer = share("offered")
    private val key = "share:$SID"

    @Test
    fun `a request is posted once, with the session's words, and opens the session`() {
        notices.update(listOf(offer), windowInFront = false, coreTray = false, enabled = true, now = 0)
        notices.update(listOf(offer), windowInFront = false, coreTray = false, enabled = true, now = 5_000)
        assertEquals(listOf(listOf(key, "main asks to see your screen", "Its reason: to see the build", "main")), posted)
        assertEquals(emptyList(), withdrawn)
    }

    @Test
    fun `skipped while the window is in front, posted when it loses focus while still offered`() {
        notices.update(listOf(offer), windowInFront = true, coreTray = false, enabled = true, now = 0)
        assertEquals(emptyList(), posted)
        notices.update(listOf(offer), windowInFront = false, coreTray = false, enabled = true, now = 10_000)
        assertEquals(listOf(key), posted.map { it[0] })
    }

    @Test
    fun `withdrawn when no longer offered`() {
        notices.update(listOf(offer), windowInFront = false, coreTray = false, enabled = true, now = 0)
        notices.update(listOf(share("accepted", client = "phone-9")), windowInFront = false, coreTray = false, enabled = true, now = 1_000)
        assertEquals(listOf(key), withdrawn)
        notices.update(emptyList(), windowInFront = false, coreTray = false, enabled = true, now = 2_000)
        assertEquals(listOf(key), withdrawn, "taken down once")
    }

    @Test
    fun `expires 120 s after it was first seen, and is never posted after that`() {
        notices.update(listOf(offer), windowInFront = false, coreTray = false, enabled = true, now = 0)
        notices.update(listOf(offer), windowInFront = false, coreTray = false, enabled = true, now = 119_000)
        assertEquals(emptyList(), withdrawn)
        notices.update(listOf(offer), windowInFront = false, coreTray = false, enabled = true, now = 120_000)
        assertEquals(listOf(key), withdrawn)
        val late = ShareNotices(post = { k, _, _, _ -> posted += listOf(k) }, withdraw = {})
        late.update(listOf(offer), windowInFront = true, coreTray = false, enabled = true, now = 0)
        late.update(listOf(offer), windowInFront = false, coreTray = false, enabled = true, now = 130_000)
        assertEquals(1, posted.size, "an expired request is not posted when the window loses focus")
    }

    @Test
    fun `where the core's tray is attached the core posts, never this app too`() {
        notices.update(listOf(offer), windowInFront = false, coreTray = true, enabled = true, now = 0)
        assertEquals(emptyList(), posted)
        val other = ShareNotices(post = { k, _, _, _ -> posted += listOf(k) }, withdraw = { withdrawn += it })
        other.update(listOf(offer), windowInFront = false, coreTray = false, enabled = true, now = 0)
        other.update(listOf(offer), windowInFront = false, coreTray = true, enabled = true, now = 1_000)
        assertEquals(listOf(key), withdrawn, "the core's tray came up: this app's notice is taken down")
    }

    @Test
    fun `it never accepts, and the app wires it to its own notifier only`() {
        val src = File("src/main/kotlin/com/silencelen/huginn/desktop/share/ShareNotices.kt").readText()
        assertTrue("accept" !in src.substringAfter("class ShareNotices").lowercase().replace("accepts", ""), "a notice that can accept")
        val main = File("src/main/kotlin/com/silencelen/huginn/desktop/Main.kt").readText()
        val wiring = main.substring(main.indexOf("ShareNotices("))
        assertTrue("coreTray" in wiring.substring(0, minOf(wiring.length, 2_500)), "the app's notices do not stand down for the core's tray")
    }
}
