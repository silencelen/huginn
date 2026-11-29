package com.silencelen.huginn

import com.silencelen.huginn.settings.PermissionAnswer
import com.silencelen.huginn.settings.PhoneSetupFlow
import com.silencelen.huginn.settings.PhoneSetupStep
import com.silencelen.huginn.ui.setup.PhoneSetupGlue
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Android half of the phone's first run that is still pure: reading a
 * permission result, deciding "configured", and the launch gate's wiring.
 *
 * NOTE JUnit's argument order: (message, expected, actual).
 */
class PhoneSetupGlueTest {

    @Test
    fun `a grant is a grant whatever the rationale says`() {
        assertEquals(PermissionAnswer.GRANTED, PhoneSetupGlue.answerOf(granted = true, rationale = false))
        assertEquals(PermissionAnswer.GRANTED, PhoneSetupGlue.answerOf(granted = true, rationale = true))
    }

    @Test
    fun `a first denial leaves a rationale and the system will ask again`() {
        assertEquals(PermissionAnswer.DENIED, PhoneSetupGlue.answerOf(granted = false, rationale = true))
    }

    @Test
    fun `a second denial leaves no rationale and is for good`() {
        assertEquals(PermissionAnswer.DENIED_FOR_GOOD, PhoneSetupGlue.answerOf(granted = false, rationale = false))
    }

    @Test
    fun `configured needs both a token and an address`() {
        assertFalse(PhoneSetupGlue.serverConfigured(token = "", activeUrl = ""))
        assertFalse(PhoneSetupGlue.serverConfigured(token = "  ", activeUrl = "https://huginn.example.net:8787"))
        assertFalse(PhoneSetupGlue.serverConfigured(token = "abc", activeUrl = ""))
        assertTrue(PhoneSetupGlue.serverConfigured(token = "abc", activeUrl = "https://huginn.example.net:8787"))
    }

    @Test
    fun `the permission each step asks is the one the manifest declares`() {
        assertEquals("android.permission.POST_NOTIFICATIONS", PhoneSetupGlue.permissionOf(PhoneSetupStep.NOTIFY))
        assertEquals("android.permission.RECORD_AUDIO", PhoneSetupGlue.permissionOf(PhoneSetupStep.MIC))
        assertEquals(null, PhoneSetupGlue.permissionOf(PhoneSetupStep.BATTERY))
        val manifest = File(root(), "app/src/main/AndroidManifest.xml").readText()
        for (p in listOf("POST_NOTIFICATIONS", "RECORD_AUDIO", "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS")) {
            assertTrue("manifest lacks $p", manifest.contains("android.permission.$p"))
        }
    }

    /** An existing install is never put through it: the launch gate asks the core rule, after the store answered. */
    @Test
    fun `the first run is gated on the stored progress and the settings having loaded`() {
        val main = File(root(), "app/src/main/kotlin/com/silencelen/huginn/MainActivity.kt").readText()
        assertTrue("MainActivity must decide with PhoneSetupFlow.shouldShow", main.contains("PhoneSetupFlow.shouldShow("))
        assertTrue("…and only once settings are read", main.contains("vm.settingsReady"))
        assertTrue("the app's own prompt defers to setup", main.contains("PhoneSetupFlow.mayAutoAskNotifications("))
        assertTrue("Settings can run it again", main.contains("onRunSetup"))
    }

    @Test
    fun `a configured existing install sees no first run`() {
        assertFalse(PhoneSetupFlow.shouldShow(null, PhoneSetupGlue.serverConfigured("abc", "https://huginn.example.net:8787")))
        assertTrue(PhoneSetupFlow.shouldShow(null, PhoneSetupGlue.serverConfigured("", "")))
    }

    private fun root(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("cannot find the gradle root from ${File("").absolutePath}")
}
