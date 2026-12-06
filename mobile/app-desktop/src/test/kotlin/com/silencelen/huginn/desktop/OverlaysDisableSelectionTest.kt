package com.silencelen.huginn.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * NO SELECTABLE TEXT INSIDE AN OVERLAY — asserted against the source tree,
 * because the failure is a THROWN CRASH in code nothing here can host.
 *
 * A `Popup`, a `Dialog` and the tooltip half of a `TooltipArea` compose their
 * content in a SEPARATE LAYOUT ROOT, but they inherit composition locals from
 * where they were called. The transcript is wrapped in one `SelectionContainer`
 * (`SessionView`, `ChatView`), so `LocalSelectionRegistrar` is in scope for every
 * row — and for every overlay a row opens. A `Text` composed in that overlay
 * therefore REGISTERS ITSELF AS A SELECTABLE of the transcript's selection.
 *
 * The first press that starts a drag-selection makes `SelectionManager` sort the
 * registered selectables by position, which is `containerCoordinates
 * .localPositionOf(selectable)` — across two roots that share no ancestor:
 *
 *     java.lang.IllegalArgumentException: layouts are not part of the same hierarchy
 *       at androidx.compose.ui.node.NodeCoordinator.findCommonAncestor
 *       at androidx.compose.ui.node.NodeCoordinator.localPositionOf
 *       at …selection.SelectionRegistrarImpl.sort
 *       at …selection.SelectionManager.getSelectionLayout
 *       at …selection.SelectionManager.startSelection
 *
 * Compose's window exception handler turns that into an error dialog and the
 * client dies. It shipped in desktop 1.4.0 and was reported as "sometimes
 * crashes when trying to select text in a session" — sometimes, because the
 * overlay has to be UP when the press lands, and the timestamp tooltip needs
 * 400ms of hover to get there. Hovering a message for a moment and then dragging
 * is a completely ordinary way to select text, which is why it is not rare.
 *
 * THE RULE, stated so it cannot rot: every overlay content lambda in the client
 * sources — the `tooltip = { }` of a `TooltipArea`, and the trailing content
 * lambda of a raw `Popup`/`Dialog`/`DialogWindow` — must be exactly one
 * `DisableSelection { … }` block. Not "contains a DisableSelection somewhere":
 * the block has to open first and close last, so that everything the overlay
 * draws now AND everything added to it later is covered.
 *
 * ⚠ THE ANCHOR IS NOT THE CONTENT. A `TooltipArea`'s `content` is the row being
 * hovered — it lives in the transcript's own hierarchy and MUST stay selectable,
 * which is the entire point of the `SelectionContainer`. This only ever looks at
 * the `tooltip =` lambda, and getting that backwards would disable selecting the
 * transcript rather than fixing anything.
 *
 * WHY EVERY OVERLAY AND NOT ONLY THE TRANSCRIPT'S. Which overlays can be
 * composed under a `SelectionContainer` is a reachability question a source scan
 * cannot answer — `Menus.kt`'s `Popup` is the representation for EVERY context
 * menu in the app, including the transcript's, and `Tips.kt`'s `Tip` is provided
 * at the window root. So the rule is the blunt one, and it costs nothing: text in
 * a tooltip, a menu row or an image viewer's caption was never usefully
 * selectable, because the drag that would select it dismisses it.
 *
 * ⚠⚠ THE MATERIAL FAMILY TOO (2026-12-06). `AlertDialog`, `BasicAlertDialog`,
 * `DropdownMenu` and `ModalBottomSheet` compose their slots in an overlay root of
 * their own exactly like a raw `Popup`, and this gate never looked at them: the
 * queued message's Delete confirm — an `AlertDialog` drawn by a row INSIDE the
 * conversation's `SelectionContainer` since desktop 2.14.0 — closed the desktop
 * on the press of its own "Delete" with this very exception. They are held to
 * the rule in :ui and :app-desktop (everything the desktop draws, where a mouse
 * press starts a selection), and in the phone's two conversation files; the
 * phone's other dialogs are screens of their own, reached by touch, where a tap
 * starts no selection. A family call is compliant when it sits INSIDE a
 * `DisableSelection { … }` block — around the call, so every slot (title, text,
 * both buttons) is covered — or, with a trailing content lambda, when that lambda
 * is exactly one `DisableSelection` block as above. Any overlay may take the
 * first form.
 *
 * THE SOURCE TEXT IS THE RULE; a composition proves one case. `QueuedBubbleTest`
 * (:ui) presses the queued Delete dialog with a MOUSE under a
 * `SelectionContainer` and throws without the wrap — a touch `performClick`
 * never starts a selection, which is how that dialog shipped past every test.
 */
class OverlaysDisableSelectionTest {

    /**
     * How many raw overlay sites the tree had when this gate was written. A
     * pattern that stops matching (a rename, a wrapper, a moved file) would
     * otherwise make this suite pass by scanning nothing — the same failure mode
     * [CapBeforeFillTest] guards with its file-count floor.
     */
    private val knownSites = 4

    /** The same floor for the Material family where it is checked (30 on 2026-12-06). */
    private val knownFamilySites = 30

    /** The phone's conversation files: the only :app files the family rule reads. */
    private val phoneConversationFiles = setOf("SessionScreen.kt", "ChatScreen.kt")

    // ------------------------------------------------------------------ sources

    /** Shipped Kotlin in the four modules. Test sources excluded: a fixture may
     *  legitimately name these constructs without drawing anything. */
    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("cannot find the gradle root from ${File("").absolutePath}")
    }

    /** The module a source file belongs to: its first path segment under the root. */
    private fun moduleOf(file: File): String = file.relativeTo(root).path.split(File.separatorChar).first()

    /** Where the Material family is held to the rule (see the class note). */
    private fun familyChecked(file: File): Boolean = when (moduleOf(file)) {
        "ui", "app-desktop" -> true
        "app" -> file.name in phoneConversationFiles
        else -> false
    }

    private fun sources(): List<File> {
        return listOf("core", "ui", "app", "app-desktop")
            .map { File(root, "$it/src") }
            .filter { it.isDirectory }
            .flatMap { it.walkTopDown().filter { f -> f.isFile && f.extension == "kt" } }
            .filter { f -> f.path.split(File.separatorChar).none { it == "test" || it.endsWith("Test") } }
    }

    // ------------------------------------------------------------------ scanner
    //
    // Everything below works on a BLANKED copy of the file: comments and string
    // literals are replaced by spaces of the same length, so indices (and
    // therefore line numbers) still line up with the original while a brace in a
    // doc comment or a `"}"` in a string cannot throw the matcher off. This file
    // is full of prose about braces; without this it would fail on itself.

    private fun blank(src: String): String {
        val out = src.toCharArray()
        var i = 0
        fun blankTo(end: Int, from: Int) {
            for (k in from until minOf(end, out.size)) if (out[k] != '\n') out[k] = ' '
        }
        while (i < src.length) {
            when {
                src.startsWith("//", i) -> {
                    val end = src.indexOf('\n', i).let { if (it < 0) src.length else it }
                    blankTo(end, i); i = end
                }
                src.startsWith("/*", i) -> {
                    val end = src.indexOf("*/", i + 2).let { if (it < 0) src.length else it + 2 }
                    blankTo(end, i); i = end
                }
                src.startsWith("\"\"\"", i) -> {
                    val end = src.indexOf("\"\"\"", i + 3).let { if (it < 0) src.length else it + 3 }
                    blankTo(end, i); i = end
                }
                src[i] == '"' || src[i] == '\'' -> {
                    val quote = src[i]
                    var j = i + 1
                    while (j < src.length && src[j] != quote) {
                        if (src[j] == '\\') j++
                        j++
                    }
                    val end = minOf(j + 1, src.length)
                    blankTo(end, i); i = end
                }
                else -> i++
            }
        }
        return String(out)
    }

    /** Index just past the `)` that closes the `(` at [open], or -1. */
    private fun closeParen(s: String, open: Int): Int {
        var depth = 0
        for (i in open until s.length) {
            when (s[i]) {
                '(' -> depth++
                ')' -> { depth--; if (depth == 0) return i + 1 }
            }
        }
        return -1
    }

    /** Index of the `}` that closes the `{` at [open], or -1. */
    private fun closeBrace(s: String, open: Int): Int {
        var depth = 0
        for (i in open until s.length) {
            when (s[i]) {
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return i }
            }
        }
        return -1
    }

    private fun firstCodeIndex(s: String, from: Int, until: Int): Int {
        var i = from
        while (i < until && s[i].isWhitespace()) i++
        return i
    }

    /**
     * One overlay: where its call starts, and its content lambda's body when it
     * has one (-1 when it has none: an `AlertDialog`'s slots are named lambdas).
     */
    private data class Site(
        val file: File,
        val what: String,
        val callStart: Int,
        val bodyStart: Int,
        val bodyEnd: Int,
        val family: Boolean = false,
    )

    private val trailingLambdaOverlay = Regex("""(?<![A-Za-z0-9_.])(Popup|Dialog|DialogWindow)\s*\(""")
    private val tooltipOverlay = Regex("""(?<![A-Za-z0-9_.])TooltipArea\s*\(""")
    private val materialOverlay =
        Regex("""(?<![A-Za-z0-9_.])(AlertDialog|BasicAlertDialog|DropdownMenu|ModalBottomSheet)\s*\(""")

    private fun sites(file: File, s: String): List<Site> {
        val found = mutableListOf<Site>()
        // Popup(…) { content }  ·  Dialog(…) { content }
        for (m in trailingLambdaOverlay.findAll(s)) {
            val afterCall = closeParen(s, s.indexOf('(', m.range.first))
            if (afterCall < 0) continue
            val brace = firstCodeIndex(s, afterCall, s.length)
            if (brace >= s.length || s[brace] != '{') continue
            val end = closeBrace(s, brace)
            if (end < 0) continue
            found += Site(file, m.groupValues[1], m.range.first, brace + 1, end)
        }
        // TooltipArea(tooltip = { content }, …) — the TOOLTIP half only; the
        // `content` half is the hovered row and stays selectable.
        for (m in tooltipOverlay.findAll(s)) {
            val open = s.indexOf('(', m.range.first)
            val afterCall = closeParen(s, open)
            if (afterCall < 0) continue
            val named = s.indexOf("tooltip", open).takeIf { it in (open + 1) until afterCall } ?: continue
            val brace = s.indexOf('{', named).takeIf { it in named until afterCall } ?: continue
            val end = closeBrace(s, brace)
            if (end < 0) continue
            found += Site(file, "TooltipArea tooltip", m.range.first, brace + 1, end)
        }
        // AlertDialog(…) · DropdownMenu(…) { content } · … where the family is checked.
        if (familyChecked(file)) {
            for (m in materialOverlay.findAll(s)) {
                val afterCall = closeParen(s, s.indexOf('(', m.range.first))
                if (afterCall < 0) continue
                val brace = firstCodeIndex(s, afterCall, s.length)
                val end = if (brace < s.length && s[brace] == '{') closeBrace(s, brace) else -1
                found += if (end < 0) Site(file, m.groupValues[1], m.range.first, -1, -1, family = true)
                else Site(file, m.groupValues[1], m.range.first, brace + 1, end, family = true)
            }
        }
        return found
    }

    /** True when a block that encloses [at] is a `DisableSelection { … }` lambda. */
    private fun enclosedByDisableSelection(s: String, at: Int): Boolean {
        val name = "DisableSelection"
        var depth = 0
        for (i in at - 1 downTo 0) {
            when (s[i]) {
                '}' -> depth++
                '{' -> if (depth > 0) depth-- else {
                    var j = i - 1
                    while (j >= 0 && s[j].isWhitespace()) j--
                    val from = j - name.length + 1
                    if (from >= 0 && s.regionMatches(from, name, 0, name.length) &&
                        (from == 0 || !(s[from - 1].isLetterOrDigit() || s[from - 1] == '_' || s[from - 1] == '.'))
                    ) return true
                }
            }
        }
        return false
    }

    /** The content-lambda rule: exactly one `DisableSelection` block, first to last. */
    private fun contentFault(s: String, site: Site): String? {
        val first = firstCodeIndex(s, site.bodyStart, site.bodyEnd)
        if (!s.startsWith("DisableSelection", first)) return "does not open with DisableSelection"
        val brace = s.indexOf('{', first)
        val end = if (brace in first until site.bodyEnd) closeBrace(s, brace) else -1
        return when {
            end < 0 -> "DisableSelection has no block"
            firstCodeIndex(s, end + 1, site.bodyEnd) < site.bodyEnd -> "draws something after the DisableSelection block"
            else -> null
        }
    }

    private fun faults(file: File, s: String): List<Pair<Site, String?>> = sites(file, s).map { site ->
        site to when {
            // Around the call: every slot and the content at once.
            enclosedByDisableSelection(s, site.callStart) -> null
            site.bodyStart < 0 -> "is not inside a DisableSelection block (its slots compose in its own root)"
            else -> contentFault(s, site)
        }
    }

    private fun scan(): List<Pair<Site, String?>> = sources().flatMap { file -> faults(file, blank(file.readText())) }

    private fun line(file: File, index: Int) =
        file.readText().take(index).count { it == '\n' } + 1

    // -------------------------------------------------------------------- gates

    @Test
    fun `the source tree is scanned at all`() {
        assertTrue(sources().size > 100, "only ${sources().size} Kotlin files found — the root is wrong")
    }

    @Test
    fun `every overlay in the tree is still found`() {
        val found = scan().map { it.first }
        val raw = found.count { !it.family }
        val family = found.count { it.family }
        assertTrue(
            raw >= knownSites,
            "found $raw overlay content lambdas, expected at least $knownSites — " +
                "the patterns have stopped matching and this gate is scanning nothing",
        )
        assertTrue(
            family >= knownFamilySites,
            "found $family AlertDialog/DropdownMenu/… calls where they are checked, expected at least " +
                "$knownFamilySites — the pattern or the module scope has stopped matching",
        )
    }

    @Test
    fun `no overlay composes selectable text inside a SelectionContainer`() {
        val offences = scan().filter { it.second != null }.map { (site, fault) ->
            "${site.file.path}:${line(site.file, site.callStart)}  ${site.what} $fault"
        }
        assertTrue(
            offences.isEmpty(),
            "an overlay's content is a SEPARATE layout root: a Text in it registers with the " +
                "transcript's selection registrar and the next mouse press or press-drag throws " +
                "\"layouts are not part of the same hierarchy\". Wrap the call (or its whole content " +
                "lambda) in DisableSelection:\n" + offences.joinToString("\n"),
        )
    }

    /** The scanner itself, on snippets: what it must flag and what it must pass. */
    @Test
    fun `the family rule flags a bare dialog or menu and passes a wrapped one`() {
        fun faultsOf(module: String, name: String, src: String) =
            faults(File(root, "$module/src/main/kotlin/$name"), blank(src)).map { it.first.what to it.second }
        val bare = """
            @Composable fun A(open: Boolean) {
                if (open) AlertDialog(onDismissRequest = {}, text = { Text("Delete?") }, confirmButton = {})
            }
        """.trimIndent()
        val wrapped = """
            @Composable fun A(open: Boolean) {
                if (open) {
                    DisableSelection {
                        AlertDialog(onDismissRequest = {}, text = { Text("Delete?") }, confirmButton = {})
                    }
                }
            }
        """.trimIndent()
        val menuBare = "@Composable fun M() { DropdownMenu(expanded = true, onDismissRequest = {}) { Text(\"row\") } }"
        val menuContent = "@Composable fun M() { DropdownMenu(expanded = true, onDismissRequest = {}) { DisableSelection { Text(\"row\") } } }"
        val notThis = "@Composable fun N() { NotADisableSelection { AlertDialog(onDismissRequest = {}, confirmButton = {}) } }"
        assertTrue(faultsOf("ui", "A.kt", bare).single().second != null, "a bare AlertDialog passed")
        assertEquals(listOf("AlertDialog" to null), faultsOf("app-desktop", "A.kt", wrapped))
        assertTrue(faultsOf("ui", "M.kt", menuBare).single().second != null, "a bare DropdownMenu passed")
        assertEquals(listOf("DropdownMenu" to null), faultsOf("ui", "M.kt", menuContent))
        assertTrue(faultsOf("ui", "N.kt", notThis).single().second != null, "a look-alike wrapper passed")
        // The phone: its conversation files only.
        assertTrue(faultsOf("app", "SessionScreen.kt", bare).single().second != null, "the phone's conversation was not read")
        assertTrue(faultsOf("app", "DevicesScreen.kt", bare).isEmpty(), "a phone screen of its own was held to the rule")
    }
}
