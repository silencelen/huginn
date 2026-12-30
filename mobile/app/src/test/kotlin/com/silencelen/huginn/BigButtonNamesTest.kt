package com.silencelen.huginn

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The five big buttons had no name for a screen reader: Material's extended button leaves its text out of the semantics and takes
 * the icon's description, which was null. The screens are read as source here, as in ListFabClearanceTest: this module has no
 * Compose test runner.
 */
class BigButtonNamesTest {
    @Test fun `each big button's icon says the button's own words`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val seen = mutableMapOf<String, String?>()
        val words = mutableMapOf<String, String?>()
        for (f in File(root, "app/src/main/kotlin").walk().filter { it.extension == "kt" }) {
            for (b in f.readText().split("ExtendedFloatingActionButton(\n").drop(1).map { it.take(900) }) {
                val word = Regex("""text = \{ Text\("([^"]+)"\) }""").find(b)?.groupValues?.get(1)
                words[f.name] = word
                seen[f.name] = Regex("""icon = \{ Icon\([^)]*contentDescription = "([^"]*)"\) }""").find(b)?.groupValues?.get(1)
            }
        }
        assertEquals(setOf("SessionsScreen.kt", "ChatsScreen.kt", "RoundsScreen.kt", "ProjectsScreen.kt", "AppsScreen.kt"), words.keys)
        assertEquals(words, seen)
    }
}
