package com.silencelen.huginn

import java.io.File
import org.junit.Assert.assertTrue

/** The app's own source, for the tests that hold what a composable of the shell is given: there is no emulator where they run. */
internal object AppSource {
    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }

    fun read(name: String): String = File(root, "app/src/main/kotlin/com/silencelen/huginn/$name").readText()

    /** The dialogs of the pages, which are shared with the computer. */
    fun pageDialogs(): String = File(root, "ui/src/commonMain/kotlin/com/silencelen/huginn/ui/ScratchpadViews.kt").readText()

    /** From [from] to the next [to]. A test that finds neither says so, and does not pass for it. */
    fun slice(text: String, from: String, to: String): String {
        assertTrue("no '$from'", from in text)
        val rest = text.substringAfter(from)
        assertTrue("no '$to' after '$from'", to in rest)
        return rest.substringBefore(to)
    }
}
