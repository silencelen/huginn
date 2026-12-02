package com.silencelen.huginn.share

import android.content.pm.ServiceInfo
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * The capture service against the platform's rules (F4) and the app lock (F8),
 * checked against the files themselves: there is no device in this build.
 *
 * - Android 10-13 throw from startForeground when the type passed is not one the
 *   manifest entry declares; Android 14 also wants FOREGROUND_SERVICE_MEDIA_PROJECTION
 *   and the service in the foreground BEFORE getMediaProjection.
 * - The app lock is FLAG_SECURE on the app's window, which MediaProjection shows
 *   black. Nothing in sharing may clear it, or the lock's content would be sent.
 */
class ShareServiceTest {

    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun root(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("cannot find the gradle root from ${File("").absolutePath}")

    private fun text(rel: String): String = File(root(), rel).also { assertTrue("$rel missing", it.isFile) }.readText()

    /** The code without comments: a comment naming a call is not the call. */
    private fun code(rel: String): String =
        text(rel).replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""//[^\n]*"""), "")

    private val service = "app/src/main/kotlin/com/silencelen/huginn/share/ShareCaptureService.kt"

    private fun entry(): Element {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(File(root(), "app/src/main/AndroidManifest.xml"))
        val all = doc.getElementsByTagName("service")
        val found = (0 until all.length).map { all.item(it) as Element }
            .filter { it.getAttributeNS(androidNs, "name").endsWith(".share.ShareCaptureService") }
        assertEquals("ShareCaptureService entries in the manifest", 1, found.size)
        return found.single()
    }

    @Test
    fun `the service is declared mediaProjection only, not exported, with Android 14's permission`() {
        val e = entry()
        assertEquals("mediaProjection", e.getAttributeNS(androidNs, "foregroundServiceType"))
        assertEquals("false", e.getAttributeNS(androidNs, "exported"))
        val manifest = text("app/src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION"))
    }

    @Test
    fun `the service passes exactly the declared type`() {
        val named = Regex("""FOREGROUND_SERVICE_TYPE_[A-Z_]+""").findAll(code(service)).map { it.value }.toSet()
        assertEquals(setOf("FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION"), named)
        assertEquals(0x20, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    @Test
    fun `the service is in the foreground before it asks for the projection`() {
        val c = code(service)
        val fg = c.indexOf("startForeground(")
        val mp = c.indexOf("getMediaProjection(")
        assertTrue("startForeground missing", fg >= 0)
        assertTrue("getMediaProjection missing", mp >= 0)
        assertTrue("getMediaProjection comes before startForeground", fg < mp)
        assertEquals("one place obtains a projection", 1, Regex("""getMediaProjection\(""").findAll(c).count())
    }

    @Test
    fun `the projection registers its callback before its virtual display (Android 14 throws otherwise)`() {
        val c = code("app/src/main/kotlin/com/silencelen/huginn/share/ScreenProjection.kt")
        val cb = c.indexOf("registerCallback(")
        val vd = c.indexOf("createVirtualDisplay(")
        assertTrue(cb >= 0 && vd >= 0 && cb < vd)
    }

    @Test
    fun `nothing in sharing clears or sets FLAG_SECURE - the app lock stays black in every frame`() {
        val dir = File(root(), "app/src/main/kotlin/com/silencelen/huginn/share")
        val files = dir.listFiles { f -> f.name.endsWith(".kt") }.orEmpty()
        assertTrue("the share package is empty", files.size >= 4)
        for (f in files) {
            val c = f.readText().replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""//[^\n]*"""), "")
            assertFalse("${f.name} touches FLAG_SECURE", c.contains("FLAG_SECURE"))
            assertFalse("${f.name} clears window flags", c.contains("clearFlags("))
        }
        // The lock's rule is the setting alone, never whether a share is live.
        val main = code("app/src/main/kotlin/com/silencelen/huginn/MainActivity.kt")
        val rule = Regex("""if \(appLock\) w\.setFlags\(WindowManager\.LayoutParams\.FLAG_SECURE""")
        assertTrue("MainActivity's FLAG_SECURE rule moved; check it still follows the lock setting only", rule.containsMatchIn(main))
    }
}
