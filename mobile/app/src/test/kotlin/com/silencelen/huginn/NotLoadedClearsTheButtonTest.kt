package com.silencelen.huginn

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** What stands in the place of a list that could not be loaded ends above the button for a new one: "Try again" was under it. */
class NotLoadedClearsTheButtonTest {
    private val screens = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        .resolve("app/src/main/kotlin/com/silencelen/huginn/ui")

    @Test
    fun `each list with a button over it keeps that much free`() {
        for (name in listOf("ChatsScreen.kt", "RoundsScreen.kt", "SessionsScreen.kt")) {
            val text = File(screens, name).readText()
            val at = text.indexOf("ListNotLoaded(")
            assertTrue("$name says when its list could not be loaded", at >= 0)
            // In the call itself, or for the whole column that it stands in.
            val near = text.substring(maxOf(0, text.lastIndexOf("Column(", at)), text.indexOf('\n', at))
            assertTrue("$name: $near", "padding(bottom = LIST_FAB_CLEARANCE)" in near)
        }
    }
}
