package com.silencelen.huginn

import android.content.Intent
import com.google.mlkit.common.MlKitException
import com.silencelen.huginn.data.PairWords
import com.silencelen.huginn.ui.setup.PairGlue
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QR pairing on the phone (PAIR-CONTRACT): no camera permission, a deep link that only
 * opens the confirm card, and a Scan button that explains itself while Paste keeps working.
 */
class PairPhoneTest {

    private fun appRoot(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?.let { File(it, "app") }
            ?: error("cannot find the gradle root from ${File("").absolutePath}")

    private val camera = Regex("""android\.permission\.CAMERA\b""")

    @Test
    fun `the app's manifest asks for no camera permission`() {
        val src = File(appRoot(), "src/main/AndroidManifest.xml").readText()
        assertFalse("CAMERA in the source manifest", camera.containsMatchIn(src))
    }

    @Test
    fun `the merged manifest — libraries included — has no camera permission`() {
        val merged = File(appRoot(), "build/intermediates").walkTopDown()
            .filter { it.name == "AndroidManifest.xml" && "merged_manifest" in it.path && "debug" in it.path.lowercase() }
            .toList()
        assertTrue("no merged debug manifest under app/build/intermediates", merged.isNotEmpty())
        for (m in merged) assertFalse("CAMERA in ${m.path}", camera.containsMatchIn(m.readText()))
    }

    @Test
    fun `huginn pair links open the main activity`() {
        val src = File(appRoot(), "src/main/AndroidManifest.xml").readText()
        val filter = Regex("""<intent-filter>(?:(?!</intent-filter>).)*android:scheme="huginn"(?:(?!</intent-filter>).)*</intent-filter>""", RegexOption.DOT_MATCHES_ALL)
            .find(src)?.value
        assertNotNull("no huginn:// intent filter", filter)
        assertTrue(filter!!.contains("android.intent.action.VIEW"))
        assertTrue(filter.contains("android.intent.category.BROWSABLE"))
        assertTrue(filter.contains("""android:host="pair""""))
    }

    @Test
    fun `a deep link is read only from a VIEW of huginn pair`() {
        val link = "huginn://pair?v=1&c=0123456789ABCDEFGHJKMNPQ&fp=" + "ab".repeat(32) + "&u=https://192.0.2.10:8787"
        assertEquals(link, PairGlue.deepLinkText(Intent.ACTION_VIEW, link))
        assertNull(PairGlue.deepLinkText(Intent.ACTION_SEND, link))
        assertNull(PairGlue.deepLinkText(Intent.ACTION_VIEW, "https://example.net/pair"))
        assertNull(PairGlue.deepLinkText(Intent.ACTION_VIEW, null))
    }

    @Test
    fun `scanner unavailable — the Scan button explains and points at Paste`() {
        val noPlay = PairGlue.scanFailure(playServicesOk = false, code = null)
        assertEquals(PairWords.SCAN_NO_PLAY_SERVICES, noPlay)
        assertEquals(PairWords.SCAN_DOWNLOADING, PairGlue.scanFailure(true, MlKitException.UNAVAILABLE))
        assertEquals(PairWords.SCAN_DOWNLOADING, PairGlue.scanFailure(true, MlKitException.CODE_SCANNER_UNAVAILABLE))
        assertEquals(
            PairWords.SCAN_NO_PLAY_SERVICES,
            PairGlue.scanFailure(true, MlKitException.CODE_SCANNER_GOOGLE_PLAY_SERVICES_VERSION_TOO_OLD),
        )
        assertEquals(PairWords.SCAN_FAILED, PairGlue.scanFailure(true, MlKitException.INTERNAL))
        assertEquals(PairWords.SCAN_FAILED, PairGlue.scanFailure(true, null))
        for (s in listOf(PairWords.SCAN_NO_PLAY_SERVICES, PairWords.SCAN_DOWNLOADING, PairWords.SCAN_FAILED)) {
            assertTrue("'$s' does not point at Paste", "paste" in s.lowercase())
        }
    }

    @Test
    fun `a cancelled scan says nothing`() {
        assertNull(PairGlue.scanFailure(true, MlKitException.CODE_SCANNER_CANCELLED))
    }

    @Test
    fun `a paste with no pairing link says so`() {
        assertEquals(PairWords.PASTE_EMPTY, PairGlue.pasteRefusal(null))
        assertEquals(PairWords.PASTE_EMPTY, PairGlue.pasteRefusal("hello"))
        assertNull(PairGlue.pasteRefusal("  huginn://pair?v=1"))
    }

    @Test
    fun `the Paste button is drawn whatever the scanner does`() {
        // Source check: PairEntry draws both buttons unconditionally — the scanner's
        // state only ever changes the note under them.
        val src = File(appRoot(), "src/main/kotlin/com/silencelen/huginn/ui/setup/PairUi.kt").readText()
        val entry = src.substringAfter("fun PairEntry(").substringBefore("\n}\n")
        val column = entry.substringAfter("Column(")
        assertTrue(column.contains("""testTag("pair.scan")"""))
        assertTrue(column.contains("""testTag("pair.paste")"""))
        val beforePaste = column.substringBefore("""testTag("pair.paste")""")
        assertFalse("the Paste button sits inside a condition", Regex("""\bif\s*\(""").containsMatchIn(beforePaste))
    }
}
