package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.ui.common.ComposerFrame
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.ui.system.TextButton
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KeysReviewMoreTest {
    /** Letters, Backspace, Enter and Shift+Enter with a drawing now and then: what was sent and what is left is what was typed. */
    @Test
    fun `however often the window is drawn, a message box sends and holds just what was typed`() {
        for (seed in 1..60) {
            val by = Random(seed); val sent = mutableListOf<String>(); var draft by mutableStateOf("")
            inWindow(content = { store ->
                var field by remember { mutableStateOf(TextFieldValue(draft)) }
                if (field.text != draft) field = TextFieldValue(draft, TextRange(draft.length))
                val copy = remember { FieldsCopy(field) }
                SideEffect { copy.drawn(field) }
                ComposerFrame(field, { said -> copy.after(said, field).let { field = it; draft = it.text } }, { "Send" }, {}, "Interrupt", false, {}, true, {}, Modifier.onPreviewKeyEvent { e ->
                    if (e.key != Key.Enter) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyDown) {
                        if (e.isShiftPressed) { field = newlineIn(field); draft = field.text }
                        else if (field.text.isNotBlank()) { sent += field.text; field = TextFieldValue(""); draft = "" }
                    }
                    true
                }, wish = store.keyboard, wishKey = "chat:a")
            }) {
                store.keyboard.asks("chat:a"); frames()
                val said = mutableListOf<String>(); var now = ""; val log = StringBuilder()
                // What the field shows and what it has by itself. Compose says nothing of a field that is back at what it shows: so not that.
                var shown = ""; var own = ""
                fun says(next: String, does: () -> Unit) { if (next == shown) { frames(3); shown = now; own = now }; does() }
                repeat(60) {
                    when (by.nextInt(12)) {
                        0 -> { log.append("<"); says(own.dropLast(1)) { now = now.dropLast(1); own = own.dropLast(1); test.runOnUiThread { down(Key.Backspace); up(Key.Backspace) } } }
                        1 -> { log.append("⏎"); if (now.isNotBlank()) { said += now; now = "" }; test.runOnUiThread { down(Key.Enter); up(Key.Enter) } }
                        2 -> { log.append("⇧"); now += "\n"; test.runOnUiThread { down(Key.Enter, shift = true); up(Key.Enter, shift = true) } }
                        3, 4 -> { log.append("|"); frames(by.nextInt(1, 4)); shown = now; own = now }
                        else -> { val c = 'a' + by.nextInt(4); log.append(c); says(own + c) { now += c; own += c; atOnce("$c") } }
                    }
                }
                frames(4)
                assertEquals(said to now, sent.toList() to draft, "seed $seed: $log")
            }
        }
    }

    private fun session(name: String): Session = Json.decodeFromString(Session.serializer(), """{"name":"$name","state":"idle"}""")
    private val verbs = SessionVerbs(open = {}, rename = {}, interrupt = {}, copyName = {}, compact = {}, softEnd = {}, archive = {}, kill = {})

    @Test
    fun `five hundred rows, held down and to both ends, at once and in sight`() {
        fun list(n: Int, test: WindowRig.() -> Unit) {
            val rows = (1..n).map { session("s$it") }
            inWindow(Size(420f, 700f), content = {
                var selection by remember { mutableStateOf(Selection()) }
                Column(Modifier.width(360.dp).height(680.dp)) { SessionsList(rows, true, null, selection, { selection = it }, {}, {}, verbs); TextButton({}) { Text("after") } }
            }, test = test)
        }
        fun WindowRig.at() = test.onNode(isFocused()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.first()?.text
        fun WindowRig.seen() = test.onNode(isFocused()).getUnclippedBoundsInRoot().let { assertTrue(it.top >= 0.dp && it.bottom <= 700.dp, "${at()} at $it") }
        val took = listOf(50, 500, 50, 500).map { n ->
            var ms = 0L
            list(n) {
                press(Key.Tab, times = 2); assertEquals("s1", at())
                val began = System.nanoTime()
                repeat(10) { press(Key.MoveEnd); assertEquals("s$n", at()); seen(); press(Key.MoveHome); assertEquals("s1", at()); seen() }
                ms = (System.nanoTime() - began) / 1_000_000
            }
            ms
        }
        assertTrue(took[1] + took[3] < 4 * (took[0] + took[2]), "ten times the rows take as long as few: $took ms")
        list(500) {
            press(Key.Tab, times = 2)
            // Held down for a while, drawn now and then, and let go: none comes after. One or two of three hundred may find no row that hears them.
            repeat(100) { test.runOnUiThread { repeat(3) { down(Key.DirectionDown) } }; frames(1) }
            test.runOnUiThread { up(Key.DirectionDown) }; frames(10)
            val at = at(); assertTrue(at!!.drop(1).toInt() in 296..301, at); seen()
            frames(60); assertEquals(at, at())
            // The wheel takes the row with the keyboard out of sight. The next arrow goes on from it, and it is seen again.
            test.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performMouseInput { moveTo(center); repeat(40) { scroll(-30f) } }
            frames(20)
            press(Key.DirectionDown); frames(10)
            assertEquals("s${at.drop(1).toInt() + 1}", at()); seen()
        }
    }

    /** Whoever provides one of Compose's own ends the app, at once or at the next right-click. By name, for they cannot be imported either. */
    @Test
    fun `nothing of Compose's that is internal is given or taken anywhere in the app`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val files = listOf("app-desktop/src/main/kotlin", "ui/src/commonMain/kotlin", "ui/src/jvmMain/kotlin").flatMap { File(root, it).walk().filter { f -> f.extension == "kt" } }
        val given = Regex("""\b(Local[A-Z]\w*)\s+provides(?:Default|Computed)?\b""")
        val ours = files.flatMap { f -> Regex("""\bval (Local[A-Z]\w*)""").findAll(f.readText()).map { it.groupValues[1] } }.toSet()
        // Those of Compose's that are made to be given.
        val theirs = setOf("LocalContentColor", "LocalDensity", "LocalLayoutDirection", "LocalUriHandler", "LocalMinimumInteractiveComponentSize", "LocalTextSelectionColors",
            "LocalContextMenuRepresentation", "LocalTextContextMenu", "LocalInputModeManager")
        val not = files.flatMap { f -> given.findAll(f.readText()).map { it.groupValues[1] }.filter { it !in ours && it !in theirs }.map { "${f.name}: $it" } }
        assertEquals(emptyList(), not)
        // By reflection or as `(x as ProvidableCompositionLocal<…>) provides …`: the one place that looks at the scene gives nothing.
        val odd = files.filter { f -> f.readText().let { "getLocalComposeScene" in it || "LocalComposeScene" in it || "as ProvidableCompositionLocal" in it } }.map { it.name }
        assertEquals(listOf("OpenThings.kt"), odd)
        assertFalse("ProvidableCompositionLocal" in files.first { it.name == "OpenThings.kt" }.readText())
    }

    @Test
    fun `right-clicked again and again at two places, one menu is open and it is the last one's`() = inWindow(content = {
        Column { for (n in listOf("one", "two")) com.silencelen.huginn.desktop.ui.common.RowMenu({ listOf(com.silencelen.huginn.desktop.ui.common.HuginnMenuItem("of $n") {}) }) { Text(n) } }
    }) {
        repeat(20) {
            for (n in listOf("one", "two")) {
                test.onNodeWithText(n).performMouseInput { rightClick() }; frames(3)
                press(Key.Escape); frames(3)
                assertFalse(store.open.any)
            }
        }
        test.onNodeWithText("one").performMouseInput { rightClick() }; frames(3)
        test.onNodeWithText("of one").assertExists()
        test.onNodeWithText("of two").assertDoesNotExist()
    }

    /** Tab goes into a conversation as well, to what can be folded open there. "Whatever can be pressed shows it by one thin line round itself." */
    @Test
    fun `whatever can be pressed says that the keyboard is there, or takes none`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val files = listOf("app-desktop/src/main/kotlin", "ui/src/commonMain/kotlin").flatMap { File(root, it).walk().filter { f -> f.extension == "kt" } }
        val not = files.flatMap { f ->
            val lines = f.readLines()
            lines.indices.filter { Regex("""\.(clickable|toggleable|selectable)\b""").containsMatchIn(lines[it]) && !Regex("""^\s*(\*|//|import)""").containsMatchIn(lines[it]) }
                // Said on the line itself or just before it; the buddy's land has lines of its own.
                .filter { n -> lines.subList(maxOf(0, n - 6), n + 1).none { "focusMark" in it || "canFocus = false" in it } && "/buddy/" !in f.path && f.name != "InstallingOverlay.kt" }
                .map { "${f.name}:${it + 1}" }
        }
        assertEquals(emptyList(), not)
    }

    /** With every processor busy, and a clipboard that answers now at once, now late, now too late. */
    @Test(timeout = 180_000)
    fun `two hundred times Paste from the menu, on a machine that has other things to do`() {
        val clipboard = SomebodysClipboard("x"); var mine by mutableStateOf(""); val by = Random(5)
        // ⚠ No plain variable: whoever goes round in such a loop never sees it change, and all tests after this one have a busy machine.
        val busy = AtomicBoolean(true)
        val others = (1..Runtime.getRuntime().availableProcessors() * 2).map { Thread { var n = 0L; while (busy.get()) n += System.nanoTime() % 3; if (n < 0) println(n) }.apply { isDaemon = true; start() } }
        try {
            inWindow(clipboard = clipboard, content = { OutlinedTextField(mine, { mine = it }, Modifier.testTag("field")) }) {
                var pasted = 0
                repeat(200) { n ->
                    mine = "a"; clipboard.holds = "words $n"; frames(2)
                    val late = by.nextInt(4) * 60L
                    clipboard.waits = { Thread.sleep(late) }
                    test.onNodeWithTag("field").performMouseInput { rightClick() }
                    until("menu $n") { store.open.any }
                    frames(2)
                    val paste = test.onAllNodesWithText("Paste").fetchSemanticsNodes()
                    if (paste.isEmpty()) { press(Key.Escape) }
                    else { test.onNodeWithText("Paste").performClick(); until("paste $n, after $late ms") { "words $n" in mine }; pasted++ }
                    until("closed $n") { !store.open.any }
                }
                assertTrue(pasted > 100, "$pasted of 200 had Paste")
            }
        } finally { busy.set(false); others.forEach { it.join(1000) } }
        assertEquals(0, others.count { it.isAlive }, "still at it")
    }
}
