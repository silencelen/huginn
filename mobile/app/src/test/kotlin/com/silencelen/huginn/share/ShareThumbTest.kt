package com.silencelen.huginn.share

import com.silencelen.huginn.data.Shares
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

/**
 * Checker (C3, F3 "send only a CHANGED frame"). The phone's change hash used to
 * be taken over `Bitmap.createScaledBitmap(bitmap, 32, h, true)`: Android's
 * BILINEAR shrink, which reads only the 2x2 screen pixels under each thumbnail
 * pixel and misses whatever falls between, so a typed line or a changed word
 * often left the hash as it was and the watch never sent that screen.
 *
 * Now the phone hashes the reader's RGBA plane itself ([PlaneHash]) with the
 * desktop's hash ([Shares.thumbHash]): a 64-bit hash of every pixel exactly. These
 * are behaviour tests of exactly that path; the last test only binds the look
 * to it (an Image and a Bitmap do not exist in a JVM test).
 */
class ShareThumbTest {

    private val w = 1568
    private val h = 705

    /** An RGBA_8888 plane as ImageReader gives it: [pad] bytes of padding after each row. */
    private fun plane(argb: IntArray, width: Int, height: Int, pad: Int = 64, padByte: Byte = 0x5A): Pair<ByteBuffer, Int> {
        val rowStride = width * 4 + pad
        val b = ByteBuffer.allocateDirect(rowStride * (height - 1) + width * 4)
        for (i in 0 until b.capacity()) b.put(i, padByte)
        for (y in 0 until height) for (x in 0 until width) {
            val p = argb[y * width + x]
            val at = y * rowStride + x * 4
            b.put(at, (p shr 16).toByte())
            b.put(at + 1, (p shr 8).toByte())
            b.put(at + 2, p.toByte())
            b.put(at + 3, (p ushr 24).toByte())
        }
        return b to rowStride
    }

    private fun hash(argb: IntArray, width: Int = w, height: Int = h, padByte: Byte = 0x5A): Long {
        val (b, stride) = plane(argb, width, height, padByte = padByte)
        return PlaneHash().of(b, width, height, stride, 4)
    }

    private fun white() = IntArray(w * h) { 0xFFFFFFFF.toInt() }

    @Test
    fun `the phone's hash of a plane is the desktop's hash of the same pixels`() {
        val px = IntArray(w * h) { (it * 2654435761L).toInt() or 0xFF000000.toInt() }
        assertEquals(Shares.thumbHash(px, w, h), hash(px))
    }

    @Test
    fun `a typed line is a change`() {
        val before = white()
        val after = before.copyOf()
        for (x in 400 until 700) after[333 * w + x] = 0xFF1E1E1E.toInt()
        assertNotEquals("a typed line was not seen", hash(before), hash(after))
    }

    @Test
    fun `one pixel between the samples of a 32 px bilinear shrink is a change`() {
        val base = white()
        val was = hash(base)
        for ((x, y) in listOf(3 to 2, 48 to 38, 50 to 40, 1567 to 704)) {
            val one = base.copyOf()
            one[y * w + x] = 0xFFFEFEFE.toInt()
            assertNotEquals("the pixel at $x,$y was not counted", was, hash(one))
        }
    }

    /** Fix round 2: a sum per cell missed ink that moved inside its cell, and a colour of the same grey. */
    @Test
    fun `ink that moves inside a small area, or a colour of the same grey, is a change`() {
        val ink = 0xFF1E1E1E.toInt()
        val before = white().also { px -> for (y in 45 until 57) px[y * w + 52] = ink; for (x in 58 until 70) px[50 * w + x] = ink }
        val after = white().also { px -> for (x in 52 until 64) px[50 * w + x] = ink; for (y in 45 until 57) px[y * w + 66] = ink }
        assertNotEquals("a bar and a dash that traded places were not seen", hash(before), hash(after))
        val red = white().also { it[300 * w + 300] = 0xFF5A0000.toInt() }
        val green = white().also { it[300 * w + 300] = 0xFF002D00.toInt() }
        assertNotEquals("a red pixel turned green of the same grey was not seen", hash(red), hash(green))
    }

    @Test
    fun `the row padding is never read, and the buffer is left where it was`() {
        val px = white()
        assertEquals(hash(px, padByte = 0x00), hash(px, padByte = 0x7F))
        val (b, stride) = plane(px, w, h)
        b.position(0)
        PlaneHash().of(b, w, h, stride, 4)
        assertEquals("the plane's position moved: the Bitmap copy after it would read the wrong bytes", 0, b.position())
    }

    @Test
    fun `the look takes its change hash from the whole plane, never from a bilinear shrink`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("cannot find the gradle root from ${File("").absolutePath}")
        val c = File(root, "app/src/main/kotlin/com/silencelen/huginn/share/ScreenProjection.kt").readText()
            .replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""//[^\n]*"""), "")
        assertTrue(
            "the look's hash is not PlaneHash over the whole image's plane",
            Regex("""hasher\.of\(\s*plane\.buffer,\s*img\.width,\s*img\.height,\s*plane\.rowStride,\s*plane\.pixelStride\s*\)""").containsMatchIn(c),
        )
        assertTrue("a 32 px bilinear thumbnail is back", !Regex("""createScaledBitmap\([^)]*\b32\b""").containsMatchIn(c))
    }
}
