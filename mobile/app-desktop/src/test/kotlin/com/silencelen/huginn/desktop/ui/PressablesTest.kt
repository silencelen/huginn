package com.silencelen.huginn.desktop.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PressablesTest {
    /** Material's own show the keyboard by a tint that nobody sees. The app's are called alike, so only the import tells. */
    @Test
    fun `every button, switch, chip and row of a menu is the app's own, which shows where the keyboard is`() {
        val kinds = "AssistChip|Button|Checkbox|DropdownMenuItem|FilterChip|IconButton|OutlinedButton|RadioButton|Switch|Tab|TextButton"
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val files = listOf("app-desktop/src/main/kotlin", "ui/src/commonMain/kotlin", "ui/src/jvmMain/kotlin").flatMap { File(root, it).walk().filter { f -> f.extension == "kt" } }
        assertTrue(files.size > 100, "looked at ${files.size} files")
        val taken = files.filter { it.name != "Pressables.kt" }
            .flatMap { f -> f.readLines().filter { Regex("""androidx\.compose\.material3\.($kinds)(\(|$)""").containsMatchIn(it) }.map { "${f.name}: ${it.trim()}" } }
        assertEquals(emptyList(), taken, "import com.silencelen.huginn.ui.system.… instead")
    }
}
