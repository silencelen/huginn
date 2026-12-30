package com.silencelen.huginn.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every view is drawn in the dark and in the light, so its colours come from the theme; and what a colour is too faint for is not done with it. */
class LooksSourceTest {
    /** The folder of the clients' code: above the folder this is run in, in one above it, or above the classes that are run. */
    private fun root(from: File): File? {
        val built = runCatching { File(LooksSourceTest::class.java.protectionDomain.codeSource.location.toURI()) }.getOrNull()
        return listOfNotNull(from, built).asSequence().flatMap { f -> generateSequence(f.absoluteFile) { it.parentFile } }.flatMap { sequenceOf(it, File(it, "mobile")) }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "ui/src/commonMain").isDirectory }
    }

    private val views: List<File> by lazy {
        val root = root(File("")) ?: error("the clients' code is not above ${File("").absolutePath}")
        listOf("ui/src/commonMain", "app/src/main", "app-desktop/src/main").flatMap { d -> File(root, d).walkTopDown().filter { it.extension == "kt" }.toList() }
            .also { assertTrue(it.size > 200, "only ${it.size} files") }
    }

    private fun code(line: String) = if (line.trim().let { it.startsWith("*") || it.startsWith("/*") }) "" else line.substringBefore("//")

    private fun lines(found: Regex, but: (File) -> Boolean) = views.filterNot(but).flatMap { f -> f.readLines().filter { found.containsMatchIn(code(it)) }.map { "${f.name}: ${it.trim()}" } }

    private val own = Regex("""\bColor\(\s*(0x|\d|red\s*=|\w+\.?\w*Int\b)|\bColor\.(Black|White|Red|Green|Blue|Yellow|Cyan|Magenta|Gray|LightGray|DarkGray|hsl|hsv)\b""")

    @Test
    fun `no view writes a colour of its own`() {
        // The buddy's papers, its bubbles and its garden bring their ground with them, the tray's icon lies on a tile of its own, and a camera
        // reads a code only in black on white. A row that fades at its end is cut out with black, which nobody sees; and what lies over the
        // home screen while somebody answers there darkens it by day and by night.
        assertEquals(emptyList(), lines(own) { it.parentFile.name in setOf("theme", "buddy", "tray", "look") || it.name in setOf("QrPlate.kt", "EdgeFadeRow.kt", "AskActivity.kt") }.filterNot { "Color(0, 0, 0, 0)" in it })
    }

    /**
     * `outline` can be seen as an edge or a dot, 3 to 1; a word needs half as much again. A meter's colour is that one too, while all is well, and
     * either can come by another name: what is handed to `metaColor`, or was kept in a `val`.
     */
    @Test
    fun `no word is written in the colour of an edge`() = assertEquals(emptyList(), views.filterNot { it.parentFile.name == "theme" }.flatMap { f -> inEdge(f.readLines()).map { "${f.name}: $it" } })

    private val edge = """(\.outline(Variant)?\b(?!\s*\.copy)|\b(meterColor|severityColor)\()"""

    private fun inEdge(lines: List<String>): List<String> {
        val all = lines.map(::code)
        val kept = all.mapNotNull { Regex("""\bval (\w+)(: Color)? = .*$edge""").find(it)?.takeIf { _ -> "if (" !in it && "when" !in it }?.groupValues?.get(1) }.toSet()
        val faint = Regex(edge + if (kept.isEmpty()) "" else kept.joinToString("|", "|\\b(", ")\\b"))
        val found = mutableListOf<String>()
        // By another name: `metaColor = …`, whoever draws the word.
        for ((i, l) in all.withIndex()) if (Regex("""\b(meta|title|text|content|label|value|supporting)Color = """).find(l)?.let { m -> faint.containsMatchIn(l.substring(m.range.last)) } == true) found += lines[i].trim()
        // In a Text of its own, to its last bracket.
        val text = all.joinToString("\n")
        for (at in Regex("""\bText\(""").findAll(text)) {
            var open = 1
            var end = at.range.last + 1
            while (end < text.length && open > 0) { when (text[end]) { '(' -> open++; ')' -> open-- }; end++ }
            val colour = Regex("""(?s)\bcolor = (.*?)(,\s*\n|\n?\s*$)""").find(text.substring(at.range.last + 1, end - 1))?.groupValues?.get(1) ?: continue
            // `if (…) …Color(Severity.WARNING)` is none while all is well.
            if (faint.containsMatchIn(colour) && "Severity.WARNING" !in colour) found += colour.trim()
        }
        return found
    }

    @Test
    fun `this test finds what it looks for`() {
        fun found(vararg lines: String) = inEdge(lines.toList()).size
        assertEquals(1, found("Text(\"a\", color = scheme.outline)"))
        assertEquals(1, found("Text(", "    \"\${pct.toInt()}%\",", "    color = MaterialTheme.colorScheme.outline,", ")"))
        assertEquals(1, found("    metaColor = MaterialTheme.colorScheme.outline,"))
        assertEquals(1, found("val bar = meterColor(limit.severity, pct)", "Text(", "    \"9%\",", "    color = bar,", ")"))
        assertEquals(1, found("Text(\"a\", color = severityColor(s), maxLines = 1)"))
        assertEquals(0, found("val bar = meterColor(limit.severity, pct)", "Meter(pct, bar)", "Text(\"a\", color = scheme.onSurface)", "Box(Modifier.background(scheme.outline))"))
        assertEquals(0, found("    // Text(\"a\", color = scheme.outline)"))
        for (it in listOf("Color.Black", "Color(red = 1f, green = 0f, blue = 0f)", "Color(0xFF000000)", "Color(12, 13, 14)", "Color.White.copy(alpha = 0.2f)", "Color.hsl(1f, 1f, 1f)")) assertTrue(own.containsMatchIn(it), it)
        for (it in listOf("Color.Transparent", "Color.Unspecified", "SolidColor(scheme.primary)", "val color: Color")) assertTrue(!own.containsMatchIn(it), it)
        // From the folder above the clients', from one inside, and from one that has nothing to do with them.
        val root = root(File(""))!!
        for (from in listOf(root.parentFile, root, File(root, "ui"), File(root, "app-desktop/src"))) assertEquals(root.canonicalFile, root(from)?.canonicalFile, "$from")
    }
}
