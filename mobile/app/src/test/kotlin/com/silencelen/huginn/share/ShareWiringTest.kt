package com.silencelen.huginn.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * The Android glue around [PhoneShares] (R2, R5, R6, R7), checked against the
 * files themselves like ShareServiceTest: there is no device in this build. The
 * behaviour behind each line is tested on PhoneShares with fakes.
 */
class ShareWiringTest {

    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun root(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("cannot find the gradle root from ${File("").absolutePath}")

    /** The code without comments: a comment naming a call is not the call. */
    private fun code(rel: String): String =
        File(root(), rel).also { assertTrue("$rel missing", it.isFile) }.readText()
            .replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""//[^\n]*"""), "")

    private val main = "app/src/main/kotlin/com/silencelen/huginn/MainActivity.kt"
    private val runtime = "app/src/main/kotlin/com/silencelen/huginn/share/ShareRuntime.kt"

    @Test
    fun `every process start runs the start-up reconcile`() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(File(root(), "app/src/main/AndroidManifest.xml"))
        val app = doc.getElementsByTagName("application").item(0) as Element
        assertEquals(".HuginnApplication", app.getAttributeNS(androidNs, "name"))
        val c = code("app/src/main/kotlin/com/silencelen/huginn/HuginnApplication.kt")
        val create = c.indexOf("override fun onCreate()")
        assertTrue("onCreate missing", create >= 0)
        assertTrue("onCreate does not start the share reconcile", c.indexOf("ShareRuntime.startUp(", create) > create)
        val r = code(runtime)
        assertTrue("startUp does not reconcile with one GET", Regex("""fun startUp\([\s\S]*?reconcileAtStart\(\)""").containsMatchIn(r))
    }

    @Test
    fun `the controller's onStop is in place before the capture service is asked for a projection`() {
        val r = code(runtime)
        val project = r.indexOf("override fun project(")
        assertTrue("project missing", project >= 0)
        val registered = r.indexOf("onStops[key] = onStop", project)
        val service = r.indexOf("ShareCaptureService.start(", project)
        assertTrue("the onStop is registered only after the service starts", registered in (project + 1) until service)
    }

    @Test
    fun `the phone's shares write every stop where the next process finds it, on disk before the release`() {
        val r = code(runtime)
        assertTrue("PhoneShares is built without the app's stop store", Regex("""PhoneShares\([\s\S]{0,500}?stopStore = PrefsStopStore\(app\b""").containsMatchIn(r))
        assertTrue("the stop store's reset line goes nowhere: no log is passed", Regex("""PrefsStopStore\(app,\s*log = ::log\)""").containsMatchIn(r))
        val store = code("app/src/main/kotlin/com/silencelen/huginn/share/ShareStopStore.kt")
        assertTrue("a stop is not on disk when add returns", Regex("""override fun add\([\s\S]{0,300}?\.commit\(\)""").containsMatchIn(store))
    }

    @Test
    fun `the session menu offers Share screen through PhoneShares startOwn, only while appd has shares`() {
        val c = code(main)
        assertTrue(
            "no \"Share screen\" in the session menu wired to startOwn",
            Regex("""if \(sharesSupported\) add\(HouseMenuItem\("Share screen"\) \{[^}]*\.startOwn\(d\.name\)""").containsMatchIn(c),
        )
    }

    @Test
    fun `the notification permission asked for a share answers PhoneShares`() {
        val c = code(main)
        assertTrue(
            "no POST_NOTIFICATIONS request answered to notificationsAnswered",
            Regex("""RequestPermission\(\)[\s\S]{0,400}?notificationsAnswered\(""").containsMatchIn(c),
        )
        val r = code(runtime)
        assertTrue("the host's check is not POST_NOTIFICATIONS on 13+", Regex("""SDK_INT < 33 \|\|[\s\S]{0,200}?POST_NOTIFICATIONS""").containsMatchIn(r))
    }

    /** Fix round 2: the app's switch (every API level) and the share channel count too, and the line opens the page that helps. */
    @Test
    fun `the host's check covers the app's switch and the share channel, and Open settings opens the right page`() {
        val r = code(runtime)
        assertTrue("notifications switched off for the app are not checked", r.contains("NotificationManagerCompat.from(app).areNotificationsEnabled()"))
        assertTrue(
            "a blocked share channel is not checked",
            Regex("""getNotificationChannel\(ShareCaptureService\.CHANNEL\)[\s\S]{0,120}?IMPORTANCE_NONE""").containsMatchIn(r),
        )
        assertTrue(
            "Open settings does not open the channel's page when only the channel is blocked",
            Regex("""if \(channel\)[\s\S]{0,160}?ACTION_CHANNEL_NOTIFICATION_SETTINGS[\s\S]{0,200}?EXTRA_CHANNEL_ID, ShareCaptureService\.CHANNEL""").containsMatchIn(r),
        )
        assertTrue("Open settings does not open the app's notification page", r.contains("Settings.ACTION_APP_NOTIFICATION_SETTINGS"))
        val strip = code("app/src/main/kotlin/com/silencelen/huginn/share/PhoneShareStrip.kt")
        assertTrue("the line has no Open settings", strip.contains("\"Open settings\"") && strip.contains(".openNotificationSettings()"))
    }
}
