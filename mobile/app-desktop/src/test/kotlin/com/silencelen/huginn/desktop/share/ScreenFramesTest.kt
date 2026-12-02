package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.Shares
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What leaves this machine as a frame (C2 attack list E3, E5): a JPEG, long
 * edge at most 1568, at most 1.5 MiB, and a header size that is the image's
 * own (the daemon checks both). Built from synthetic images: no Robot, no
 * screen, so it runs headless.
 */
class ScreenFramesTest {

    private fun gradient(w: Int, h: Int) = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply {
        val g = createGraphics()
        for (x in 0 until w step 16) { g.color = Color((x * 255) / w, 80, 160); g.fillRect(x, 0, 16, h) }
        g.dispose()
    }

    private fun noise(w: Int, h: Int, seed: Int) = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply {
        val r = Random(seed)
        for (y in 0 until h) for (x in 0 until w) setRGB(x, y, r.nextInt())
    }

    @Test
    fun `a 4K screen goes up as a JPEG with a long edge of 1568 and its real size`() {
        val f = assertNotNull(ScreenFrames.encode(gradient(3840, 2160), Shares.LONG_EDGE, Shares.MAX_BYTES))
        assertEquals("image/jpeg", f.mime)
        assertEquals(1568, f.width)
        assertEquals(882, f.height)
        assertTrue(f.bytes.size <= Shares.MAX_BYTES)
        assertTrue(f.bytes[0] == 0xFF.toByte() && f.bytes[1] == 0xD8.toByte(), "JPEG magic")
        val back = ImageIO.read(ByteArrayInputStream(f.bytes))
        assertEquals(f.width to f.height, back.width to back.height, "the header's WxH is the image's own")
    }

    @Test
    fun `a small screen is not blown up`() {
        val f = assertNotNull(ScreenFrames.encode(gradient(800, 600), Shares.LONG_EDGE, Shares.MAX_BYTES))
        assertEquals(800 to 600, f.width to f.height)
    }

    @Test
    fun `a frame that would pass 1_5 MiB is re-encoded smaller until it fits`() {
        val f = assertNotNull(ScreenFrames.encode(noise(1568, 1568, 1), Shares.LONG_EDGE, Shares.MAX_BYTES))
        assertTrue(f.bytes.size <= Shares.MAX_BYTES, "${f.bytes.size}")
        assertTrue(maxOf(f.width, f.height) <= Shares.LONG_EDGE)
        val back = ImageIO.read(ByteArrayInputStream(f.bytes))
        assertEquals(f.width to f.height, back.width to back.height)
    }

    @Test
    fun `a smaller long edge after a slow upload is honoured`() {
        val f = assertNotNull(ScreenFrames.encode(gradient(3840, 2160), 1176, Shares.MAX_BYTES))
        assertEquals(1176, f.width)
    }

    @Test
    fun `the change test is a hash of a small thumbnail`() {
        val a = gradient(1920, 1080)
        val same = gradient(1920, 1080)
        assertEquals(ScreenFrames.thumbHash(a), ScreenFrames.thumbHash(same), "the same screen is not a change")
        val changed = gradient(1920, 1080).apply {
            val g = createGraphics(); g.color = Color.WHITE; g.fillRect(200, 200, 900, 500); g.dispose()
        }
        assertNotEquals(ScreenFrames.thumbHash(a), ScreenFrames.thumbHash(changed), "a new window is")
    }

    @Test
    fun `Wayland is refused with the reason, X11 and Windows are not`() {
        assertEquals(Shares.WAYLAND_REFUSAL, CaptureSupport.refusal(mapOf("XDG_SESSION_TYPE" to "wayland", "DISPLAY" to ":0"), "Linux"))
        assertEquals(Shares.WAYLAND_REFUSAL, CaptureSupport.refusal(mapOf("WAYLAND_DISPLAY" to "wayland-0"), "Linux"))
        assertNull(CaptureSupport.refusal(mapOf("XDG_SESSION_TYPE" to "x11", "DISPLAY" to ":0"), "Linux"))
        assertNull(CaptureSupport.refusal(emptyMap(), "Windows 11"))
        assertNotNull(CaptureSupport.refusal(emptyMap(), "Linux"), "no display at all: nothing to share")
    }

    /**
     * J7 (XWayland): WAYLAND_DISPLAY unset and DISPLAY set, but the session's
     * runtime dir holds the compositor's `wayland-*` socket: refused the same.
     */
    @Test
    fun `XWayland is refused too, from a wayland socket in the runtime dir`() {
        val dir = Files.createTempDirectory("xdg-runtime").toFile()
        try {
            val env = mapOf("XDG_SESSION_TYPE" to "x11", "DISPLAY" to ":0", "XDG_RUNTIME_DIR" to dir.path)
            File(dir, "pulse").mkdir()
            assertNull(CaptureSupport.refusal(env, "Linux"), "no wayland socket: plain X11")
            File(dir, "wayland-0").createNewFile()
            assertEquals(Shares.WAYLAND_REFUSAL, CaptureSupport.refusal(env, "Linux"))
            assertEquals(Shares.WAYLAND_REFUSAL, CaptureSupport.refusal(env - "XDG_SESSION_TYPE", "Linux"))
            assertNull(CaptureSupport.refusal(env, "Windows 11"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
