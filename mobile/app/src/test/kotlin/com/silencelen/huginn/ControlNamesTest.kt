package com.silencelen.huginn

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A switch, a tick box or a choice with a press of its own has no name: a screen reader says "switch, on" and nothing else. In this app
 * the ROW is the control (`Modifier.controlRow`, `Modifier.choiceRow`, `SettingsToggleRow`), with its words and its state in one, and
 * what is drawn in it takes no press. A slider carries its name itself, and a button that is only a sign has a description.
 *
 * The desktop's SettingsPagesTest walks every settings page as it is drawn. This module has no Compose test runner, so the phone's
 * pages, and all the shared ones, are held to it by their source.
 */
class ControlNamesTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }

    private class Use(val file: String, val line: Int, val call: String) { override fun toString() = "$file:$line ${call.lineSequence().first().trim()}" }

    /** Each call of [name] in the apps' own code, with everything between its brackets and the block behind them. */
    private fun uses(name: String): List<Use> = listOf("app", "ui", "app-desktop").flatMap { module ->
        File(root, "$module/src").walk().filter { it.extension == "kt" && !it.path.contains("Test") && !it.path.contains("/test/") }.flatMap { f ->
            val text = f.readText().lines().joinToString("\n") { if (it.trimStart().startsWith("//") || it.trimStart().startsWith("*")) "" else it }
            Regex("""(?<![\w.])(?<!fun )$name\(""").findAll(text).map { m ->
                var at = m.range.last; var deep = 0
                do { when (text[at]) { '(' -> deep++; ')' -> deep-- }; at++ } while (deep > 0 && at < text.length)
                val rest = text.substring(at).trimStart(' ')
                var end = at
                if (rest.startsWith("{")) {
                    end = text.indexOf('{', at); deep = 0
                    do { when (text[end]) { '{' -> deep++; '}' -> deep-- }; end++ } while (deep > 0 && end < text.length)
                }
                Use(f.name, text.substring(0, m.range.first).count { it == '\n' } + 1, text.substring(m.range.first, end))
            }
        }
    }

    @Test fun `no switch, tick box or choice takes a press of its own`() {
        val all = uses("Switch") + uses("Checkbox") + uses("RadioButton")
        assertTrue("control: they are found: $all", all.size >= 9)
        assertEquals(emptyList<Use>(), all.filterNot { "onCheckedChange = null" in it.call || "onClick = null" in it.call })
    }

    @Test fun `every slider says what it sets`() {
        val all = uses("Slider")
        assertTrue("control: they are found: $all", all.size >= 2)
        assertEquals(emptyList<Use>(), all.filterNot { "contentDescription" in it.call })
    }

    @Test fun `every button that is only a sign has a description`() {
        val all = uses("IconButton")
        assertTrue("control: they are found: $all", all.size >= 10)
        assertEquals(emptyList<Use>(), all.filterNot { u -> "Text(" in u.call || Regex("""contentDescription = (?!null)|Icon\([^,()]+(\([^()]*\))?, (?!null)""").containsMatchIn(u.call) || "semantics" in u.call })
    }
}
