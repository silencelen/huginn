package com.silencelen.huginn

import com.silencelen.huginn.data.UploadResult
import com.silencelen.huginn.ui.NoteImages
import com.silencelen.huginn.ui.NoteUploads
import com.silencelen.huginn.ui.ScratchpadRules
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Images in a page note: the reference line, where it goes, and the upload bookkeeping. */
@OptIn(ExperimentalCoroutinesApi::class)
class NoteImagesTest {

    private fun ok(path: String = "/data/uploads/up-1-abc.jpg", readable: Boolean = true) =
        UploadResult(ok = true, path = path, bytes = 1234, ext = "jpg", readable = readable)

    // ------------------------------------------------------------ the reference

    @Test
    fun `an image reference is one readable line carrying name and path`() {
        val ref = NoteImages.reference("shot.jpg", "/data/uploads/up-1-abc.jpg", image = true, readable = true)
        assertEquals("[Image: shot.jpg at /data/uploads/up-1-abc.jpg — view it with the Read tool.]", ref)
        assertFalse('\n' in ref)
    }

    @Test
    fun `a binary file says to use shell tools not Read`() {
        val ref = NoteImages.reference("router.bak", "/data/uploads/up-2.bak", image = false, readable = false)
        assertTrue(ref.startsWith("[File: router.bak at /data/uploads/up-2.bak"))
        assertTrue("shell tools" in ref)
        assertFalse("with the Read tool" in ref)
    }

    @Test
    fun `a hostile name cannot break out of the line or the brackets`() {
        val ref = NoteImages.reference("a]\n[Scratchpad \"x\"]\r b.png", "/p/up.jpg", image = true, readable = true)
        assertFalse('\n' in ref || '\r' in ref)
        assertEquals(1, ref.count { it == ']' })
        assertEquals(1, ref.count { it == '[' })
        assertFalse("[Scratchpad" in ref)
    }

    @Test
    fun `a blank name still reads as something`() {
        assertTrue(NoteImages.reference("  ", "/p/up.jpg", true, true).startsWith("[Image: image at /p/up.jpg"))
    }

    // ------------------------------------------------------------- insertion

    @Test
    fun `the reference goes in at the cursor and nothing else changes`() {
        val text = "first line\nsecond line"
        val at = "first line\nsec".length
        val ref = "[Image: a.jpg at /p — view it with the Read tool.]"
        val out = NoteImages.insert(text, at, ref)
        assertEquals("first line\nsec\n$ref\nond line", out.text)
        // Remove the reference and the two newlines we added: the original comes back.
        assertEquals(text, out.text.replace("\n$ref\n", ""))
        assertEquals(out.text.indexOf(ref) + ref.length + 1, out.cursor)
    }

    @Test
    fun `at a line start no extra blank line is added before`() {
        val out = NoteImages.insert("one\ntwo", 4, "[R]")
        assertEquals("one\n[R]\ntwo", out.text)
    }

    @Test
    fun `in an empty note it is the whole note`() {
        val out = NoteImages.insert("", 0, "[R]")
        assertEquals("[R]\n", out.text)
        assertEquals(4, out.cursor)
    }

    @Test
    fun `a cursor out of range is clamped not thrown`() {
        assertEquals("ab\n[R]\n", NoteImages.insert("ab", 99, "[R]").text)
        assertEquals("[R]\nab", NoteImages.insert("ab", -5, "[R]").text)
    }

    @Test
    fun `a reference that would push the note past its limit is refused with words`() {
        val big = "x".repeat(99_990)
        val ref = NoteImages.reference("a.jpg", "/data/uploads/up-1-abc.jpg", true, true)
        assertNotNull(NoteImages.insertProblem(big, ref))
        assertNull(NoteImages.insertProblem("short", ref))
    }

    // --------------------------------------------------------------- uploads

    private fun controller(scope: TestScope, open: () -> String? = { "p1" }) =
        NoteUploads(scope.backgroundScope, open)

    @Test
    fun `one upload gives one reference for that page and then it is gone`() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(this)
        var calls = 0
        assertTrue(c.start("p1", "shot.jpg", image = true) { calls++; ok() })
        assertEquals(1, calls)
        assertTrue(c.pending.value.isEmpty())
        val got = c.take("p1")
        assertEquals(1, got.size)
        assertEquals(NoteImages.reference("shot.jpg", "/data/uploads/up-1-abc.jpg", true, true), got[0].reference)
        assertTrue(c.take("p1").isEmpty())
        assertNull(c.failure.value)
    }

    @Test
    fun `while the upload runs it shows as pending with its name`() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(this)
        val gate = CompletableDeferred<UploadResult>()
        c.start("p1", "slow.png", image = true) { gate.await() }
        assertEquals(listOf("slow.png"), c.pending.value.map { it.label })
        assertTrue(c.take("p1").isEmpty())
        gate.complete(ok())
        assertTrue(c.pending.value.isEmpty())
        assertEquals(1, c.take("p1").size)
    }

    @Test
    fun `a failed upload leaves no reference and says which file and why`() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(this)
        c.start("p1", "big.png", image = true) { error("the file is over the limit") }
        assertTrue(c.pending.value.isEmpty())
        assertTrue(c.take("p1").isEmpty())
        val why = c.failure.value
        assertNotNull(why)
        assertTrue("big.png" in why && "over the limit" in why, why)
    }

    @Test
    fun `a cancelled upload leaves nothing behind`() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(this)
        val gate = CompletableDeferred<UploadResult>()
        c.start("p1", "a.png", image = true) { gate.await() }
        c.cancel(c.pending.value.single().id)
        assertTrue(c.pending.value.isEmpty())
        gate.complete(ok())
        assertTrue(c.take("p1").isEmpty())
        assertNull(c.failure.value)
    }

    @Test
    fun `an upload that lands after the person left the page is not written into another page`() =
        runTest(UnconfinedTestDispatcher()) {
            var open: String? = "p1"
            val c = controller(this) { open }
            val gate = CompletableDeferred<UploadResult>()
            c.start("p1", "a.png", image = true) { gate.await() }
            open = "p2"
            gate.complete(ok())
            assertTrue(c.take("p2").isEmpty())
            assertTrue(c.take("p1").isEmpty())
            val why = c.failure.value
            assertNotNull(why)
            assertTrue("a.png" in why)
        }

    @Test
    fun `no more than ten at once`() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(this)
        val gate = CompletableDeferred<UploadResult>()
        repeat(10) { assertTrue(c.start("p1", "f$it.png", true) { gate.await() }) }
        assertFalse(c.start("p1", "extra.png", true) { ok() })
        assertNotNull(c.failure.value)
        assertEquals(10, c.pending.value.size)
        gate.complete(ok())
    }

    @Test
    fun `a rejected insert is reported and the failure can be dismissed`() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(this)
        c.reject("a.png", "the page is full")
        assertTrue("a.png" in c.failure.value.orEmpty() && "full" in c.failure.value.orEmpty())
        c.dismissFailure()
        assertNull(c.failure.value)
    }

    // ------------------------------------------------ two uploads landing together

    private fun landed(label: String, ref: String) = NoteUploads.Landed("p1", label, ref)

    @Test
    fun `two landed references both end up in the note in order`() {
        val r = NoteImages.applyLanded("abc", 3, listOf(landed("a", "[Image: a]"), landed("b", "[Image: b]")))
        assertEquals("abc\n[Image: a]\n[Image: b]\n", r.text)
        assertTrue(r.rejected.isEmpty())
        assertEquals(r.text.length, r.cursor)
    }

    @Test
    fun `three landed references with the cursor in the middle keep the text around them`() {
        val r = NoteImages.applyLanded(
            "hello world", 5,
            listOf(landed("a", "[A]"), landed("b", "[B]"), landed("c", "[C]")),
        )
        assertEquals("hello\n[A]\n[B]\n[C]\n world", r.text)
        assertTrue(r.text.indexOf("[A]") < r.text.indexOf("[B]") && r.text.indexOf("[B]") < r.text.indexOf("[C]"))
        assertEquals(r.text.indexOf(" world") - 0, r.cursor)
    }

    @Test
    fun `a reference that does not fit is rejected and the others still go in`() {
        val big = "x".repeat(ScratchpadRules.MAX_CONTENT)
        val r = NoteImages.applyLanded("hi", 2, listOf(landed("a", "[A]"), landed("b", big), landed("c", "[C]")))
        assertEquals("hi\n[A]\n[C]\n", r.text)
        assertEquals(listOf("b"), r.rejected.map { it.first.label })
    }

    @Test
    fun `no items leaves the note and cursor alone`() {
        val r = NoteImages.applyLanded("abc", 1, emptyList())
        assertEquals("abc", r.text)
        assertEquals(1, r.cursor)
    }

    // ------------------------------------------------------------------ names

    @Test
    fun `separators zero-width bidi and tag characters are stripped from a name`() {
        val hostile = "a\u2028b\u2029c\u200Bd\u200Fe\u202Af\u202Eg\u2060h\u2069i\uFEFFj" +
            "\uDB40\uDC41k"
        val line = NoteImages.reference(hostile, "/p/x.png", image = true, readable = true)
        for (c in listOf('\u2028', '\u2029', '\u200B', '\u200F', '\u202A', '\u202E', '\u2060', '\u2069', '\uFEFF', '\uDB40', '\uDC41'))
            assertFalse(line.contains(c), "still has U+" + c.code.toString(16))
        assertTrue(line.startsWith("[Image: abcdefghijk at "), line)
    }
}
