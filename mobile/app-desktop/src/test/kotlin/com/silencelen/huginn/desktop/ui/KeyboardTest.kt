package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.rememberCoroutineScope
import java.awt.event.KeyEvent as AwtKeyEvent
import com.silencelen.huginn.desktop.nextTurn
import javax.swing.SwingUtilities
import androidx.compose.ui.unit.Density
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.ImageComposeScene
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.ui.system.tabGoesOn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import com.silencelen.huginn.desktop.KeyboardWish
import com.silencelen.huginn.desktop.Early
import com.silencelen.huginn.desktop.TypedAhead
import com.silencelen.huginn.desktop.ui.common.ComposerFrame
import com.silencelen.huginn.desktop.ui.common.HuginnMenuItem
import com.silencelen.huginn.desktop.ui.common.MENU_KEY
import com.silencelen.huginn.desktop.ui.common.MenuSection
import com.silencelen.huginn.desktop.ui.common.RowMenu
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.ui.system.AssistChip
import com.silencelen.huginn.ui.system.Button
import com.silencelen.huginn.ui.system.Checkbox
import com.silencelen.huginn.ui.system.FilterChip
import com.silencelen.huginn.ui.system.IconButton
import com.silencelen.huginn.ui.system.OutlinedButton
import com.silencelen.huginn.ui.system.RadioButton
import com.silencelen.huginn.ui.system.Switch
import com.silencelen.huginn.ui.system.Tab
import com.silencelen.huginn.ui.system.TextButton
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What one can do in the window with the keyboard alone: where it is, where it goes, and what never gets to somebody else's field. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KeyboardTest {
    private fun WindowRig.focused() = test.onNode(isFocused())
    /** In what is in front: what is behind keeps its own, for when it is in front again. */
    private fun WindowRig.focusedText(): String = test.onAllNodes(isFocused(), useUnmergedTree = false).fetchSemanticsNodes().lastOrNull()?.config
        ?.let { c -> c.getOrElseNullable(SemanticsProperties.EditableText) { null }?.text ?: c.getOrElseNullable(SemanticsProperties.Text) { null }?.joinToString { it.text } } ?: "nothing"
    private fun WindowRig.there(words: String) = test.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()

    // ------------------------------------------------------------- where it is

    /** Every kind of control there is, by its name. */
    private val kinds: List<Pair<String, @Composable (Modifier) -> Unit>> = listOf(
        "a button" to { TextButton({}, it) { Text("words") } },
        "the main button" to { Button({}, it) { Text("words") } },
        "a button with an edge" to { OutlinedButton({}, it) { Text("words") } },
        "an icon" to { IconButton({}, it) { Text("i") } },
        "a chip" to { FilterChip(false, {}, { Text("words") }, it) },
        "a chosen chip" to { FilterChip(true, {}, { Text("words") }, it) },
        "a chip that does something" to { AssistChip({}, { Text("words") }, it) },
        "a switch that is off" to { Switch(false, {}, it) },
        "a switch that is on" to { Switch(true, {}, it) },
        "a box" to { Checkbox(true, {}, it) },
        "a choice" to { RadioButton(false, {}, it) },
        "a tab" to { Tab(true, {}, it, text = { Text("words") }) },
    )

    private fun PixelMap.apart(other: PixelMap): Int {
        fun far(a: Color, b: Color) = maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) > 0.25f
        return (0 until height).sumOf { y -> (0 until width).count { x -> far(this[x, y], other[x, y]) } }
    }

    @Test
    fun `whatever has the keyboard shows it by a line, and nothing else changes`() = theLine("dark")

    @Test
    fun `and on paper, too`() = theLine("light")

    private fun theLine(look: String) = inWindow(Size(700f, 900f), settings = """{"theme":"$look"}""", content = {
        Column(Modifier.padding(20.dp)) {
            TextButton({}, Modifier.testTag("before")) { Text("before") }
            for ((name, kind) in kinds) Row(Modifier.padding(4.dp)) { kind(Modifier.testTag(name)) }
        }
    }) {
        fun look(name: String) = test.onNodeWithTag(name).captureToImage().toPixelMap()
        val without = kinds.associate { it.first to look(it.first) }
        press(Key.Tab)
        test.onNodeWithTag("before").assertIsFocused()
        for ((name, _) in kinds) {
            press(Key.Tab)
            frames(30)
            test.onNodeWithTag(name).assertIsFocused()
            val with = look(name)
            val changed = with.apart(without.getValue(name))
            val around = 2 * (with.width + with.height)
            // ⚠ Most of it, and not a third: a dark line on a dark green switch had that much, where it met the paper, and nobody saw it.
            assertTrue(changed > around * 2 / 3, "$name: $changed pixels of a line of about $around")
            assertTrue(changed < around * 3, "$name is drawn over: $changed pixels of a line of about $around")
        }
        press(Key.Tab, shift = true)
        frames(30)
        assertEquals(0, look(kinds.last().first).apart(without.getValue(kinds.last().first)), "it is gone again")
    }

    @Test
    fun `a click shows no line, and the next key does`() = inWindow(content = { Row { TextButton({}, Modifier.testTag("it")) { Text("words") }; TextButton({}) { Text("next") } } }) {
        val without = test.onNodeWithTag("it").captureToImage().toPixelMap()
        test.onNodeWithTag("it").performMouseInput { click(); moveTo(Offset(600f, 500f)) }
        frames(80)
        assertEquals(0, test.onNodeWithTag("it").captureToImage().toPixelMap().apart(without))
        press(Key.Tab); press(Key.Tab, shift = true); frames(30)
        test.onNodeWithTag("it").assertIsFocused()
        assertTrue(test.onNodeWithTag("it").captureToImage().toPixelMap().apart(without) > 40)
    }

    // ------------------------------------------------------------- dialogs

    private val made = mutableListOf<Pair<String, String?>>()

    @Composable
    private fun NewButton() {
        var open by remember { mutableStateOf(false) }
        TextButton({ open = true }, Modifier.testTag("new")) { Text("+ New") }
        if (open) NewSessionDialog(setOf("taken"), { open = false }, { name, cwd -> made += name to cwd; open = false })
    }

    @Test
    fun `a new session is typed and made without the mouse, and the keyboard is then where it was`() = inWindow(content = { NewButton() }) {
        press(Key.Tab)
        test.onNodeWithTag("new").assertIsFocused()
        press(Key.Enter)
        frames()
        assertTrue(there("New session"))
        // The last letters and Enter before anything is drawn.
        atOnce("Orchard", Key.Enter)
        frames()
        assertEquals(listOf("orchard" to null), made.toList())
        assertFalse(there("New session"), "it has not opened again by that Enter")
        test.onNodeWithTag("new").assertIsFocused()
        // Space opens it as well, and Escape closes it and nothing else.
        press(Key.Spacebar)
        frames()
        assertTrue(there("New session"))
        atOnce("taken", Key.Enter)
        frames()
        assertEquals(1, made.size, "there is one of that name")
        press(Key.Escape)
        frames()
        assertFalse(there("New session"))
        assertEquals(1, made.size)
        test.onNodeWithTag("new").assertIsFocused()
    }

    @Test
    fun `a click beside it closes an untouched dialog, and never one with words in it`() = inWindow(content = { NewButton() }) {
        fun beside() { test.runOnUiThread { }; test.onAllNodes(SemanticsMatcher("root") { it.isRoot })[0].performMouseInput { click(Offset(5f, 690f)) }; frames() }
        press(Key.Tab); press(Key.Enter); frames()
        type("orch")
        beside()
        assertTrue(there("New session") && there("orch"))
        press(Key.Escape); frames()
        press(Key.Enter); frames()
        assertTrue(there("New session"))
        beside()
        assertFalse(there("New session"))
    }

    @Test
    fun `of two dialogs over each other Escape closes the upper one, and the keyboard goes back into the lower`() {
        var lower by mutableStateOf(true); var upper by mutableStateOf(false)
        inWindow(content = {
            if (lower) AlertDialog({ lower = false }, confirmButton = { TextButton({ upper = true }) { Text("More") } }, text = { OutlinedTextField("below", {}, singleLine = true) })
            if (upper) AlertDialog({ upper = false }, confirmButton = { TextButton({ upper = false }) { Text("Done") } }, text = { Text("above") })
        }) {
            press(Key.Tab); press(Key.Tab)
            assertEquals("More", focusedText())
            press(Key.Enter); frames()
            assertTrue(upper)
            press(Key.Tab)
            assertEquals("Done", focusedText())
            press(Key.Tab)
            assertEquals("Done", focusedText(), "Tab stays in the upper one")
            press(Key.Escape); frames()
            assertTrue(lower && !upper)
            assertEquals("More", focusedText())
            press(Key.Escape); frames()
            assertFalse(lower)
        }
    }

    @Test
    fun `Tab goes through a field of several lines and types nothing`() = inWindow(content = {
        var text by remember { mutableStateOf("words") }
        TextButton({}) { Text("before") }
        OutlinedTextField(text, { text = it }, Modifier.tabGoesOn(), minLines = 3)
        TextButton({}) { Text("after") }
    }) {
        for ((shift, at) in listOf(false to "before", false to "words", false to "after", true to "words", true to "before")) {
            press(Key.Tab, shift = shift)
            assertEquals(at, focusedText())
        }
    }

    // ------------------------------------------------------------- the palette and the list of keys

    @Test
    fun `a page takes Tab as a letter, and Escape and then Tab leaves it`() {
        var page by mutableStateOf(com.silencelen.huginn.data.Scratchpad(id = "p", name = "Pears", content = "one"))
        inWindow(content = { com.silencelen.huginn.ui.ScratchpadEditorView(page, listOf(page), com.silencelen.huginn.data.ScratchpadSaver.State.IDLE, null, { page = page.copy(content = it) }, {}, {}, onSendHere = {}) }) {
            fun inIt() = test.onAllNodes(isFocused()).fetchSemanticsNodes().any { SemanticsProperties.EditableText in it.config }
            test.onNodeWithText("one").performClick(); frames(3)
            press(Key.Tab); type("two")
            assertTrue(inIt()); assertEquals("one\ttwo", page.content)
            press(Key.Escape); type("x"); press(Key.Tab)
            assertTrue(inIt(), "typed on after Escape, so Tab is a letter again"); assertEquals("one\ttwox\t", page.content)
            press(Key.Escape); press(Key.Tab)
            assertFalse(inIt()); assertEquals("one\ttwox\t", page.content)
        }
    }

    @Test
    fun `the palette has the keyboard to itself, and gives it back`() {
        var open by mutableStateOf(false); var typed by mutableStateOf(""); val picked = mutableListOf<PaletteItem>()
        val sessions = listOf("orchard", "meadow").map(::session)
        inWindow(content = {
            OutlinedTextField(typed, { typed = it }, Modifier.testTag("behind"))
            if (open) CommandPalette(emptyList(), sessions, onPick = { picked += it; open = false }, onDismiss = { open = false })
        }) {
            test.onNodeWithTag("behind").performClick(); type("ab")
            open = true; frames()
            assertTrue(store.open.inFront)
            atOnce("mead", Key.Enter); frames()
            assertEquals("ab", typed, "not into what is behind")
            assertEquals(listOf("meadow"), picked.map { (it as? PaletteItem.OpenSession)?.name })
            assertFalse(open || store.open.any)
            type("c")
            assertEquals("abc", typed, "it goes on where it was")
            open = true; frames()
            press(Key.Tab); type("x"); press(Key.Escape); frames()
            assertFalse(open)
            assertEquals("abc", typed)
        }
    }

    @Test
    fun `the list of keys closes by Escape and by F1, and no other key gets past it`() {
        for (key in listOf(Key.Escape, Key.F1)) {
            var open by mutableStateOf(false); var typed by mutableStateOf("")
            inWindow(Size(1100f, 800f), content = { OutlinedTextField(typed, { typed = it }, Modifier.testTag("behind")); if (open) Cheatsheet { open = false } }) {
                test.onNodeWithTag("behind").performClick()
                open = true; frames()
                type("lost")
                assertEquals("", typed)
                assertTrue(open)
                press(key); frames()
                assertFalse(open)
                type("back")
                assertEquals("back", typed)
            }
        }
    }

    // ------------------------------------------------------------- menus

    @Test
    fun `the menu key opens the menu of a row under it, and the arrows go through`() {
        for (rtl in listOf(false, true)) {
            val done = mutableListOf<String>()
            inWindow(content = {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Column(Modifier.padding(40.dp).width(400.dp)) {
                        RowMenu({ listOf(MenuSection("orchard"), HuginnMenuItem("Open") { done += "Open" }, HuginnMenuItem("Rename…") { done += "Rename" }, HuginnMenuItem("Kill session") { done += "Kill" }) }) {
                            TextButton({ done += "pressed" }, Modifier.testTag("row")) { Text("a row") }
                        }
                    }
                }
            }) {
                press(Key.Tab)
                test.onNodeWithTag("row").assertIsFocused()
                for (key in listOf(MENU_KEY to false, Key.F10 to true)) {
                    press(key.first, shift = key.second); frames()
                    assertTrue(store.open.inFront)
                    assertEquals("Open", focusedText(), "the title is passed over")
                    val row = test.onNodeWithTag("row").getUnclippedBoundsInRoot(); val first = test.onNodeWithText("Open").getUnclippedBoundsInRoot()
                    assertTrue(first.top > row.top && first.top < row.bottom + 40.dp, "at its row: $first, $row")
                    assertTrue(first.left < row.right + 40.dp && first.right > row.left - 40.dp, "beside its row: $first, $row")
                    press(Key.DirectionUp); assertEquals("Kill session", focusedText())
                    press(Key.DirectionDown, times = 2); assertEquals("Rename…", focusedText())
                    press(Key.MoveEnd); assertEquals("Kill session", focusedText())
                    press(Key.MoveHome); press(Key.DirectionDown)
                    press(Key.Enter); frames()
                    assertEquals(listOf("Rename"), done.toList())
                    done.clear()
                    assertFalse(store.open.any)
                    test.onNodeWithTag("row").assertIsFocused()
                }
                press(MENU_KEY); frames(); press(Key.Escape); frames()
                assertFalse(store.open.any)
                assertEquals(emptyList(), done.toList())
            }
        }
    }

    @Test
    fun `a menu with nothing to choose opens nothing, and says so to nobody`() {
        val told = mutableListOf<Boolean>()
        for (list in listOf(emptyList(), listOf(MenuSection("only a title")))) inWindow(content = { RowMenu({ list }, { told += it }) { TextButton({}) { Text("a row") } } }) {
            press(Key.Tab); press(MENU_KEY); frames()
            assertFalse(store.open.any)
            assertFalse(there("only a title"))
            assertEquals(0, told.sumOf { if (it) 1L else -1L }, "$told")
        }
    }

    @Test
    fun `a row that goes while its menu is open takes the menu along, and its list hears that`() {
        var there by mutableStateOf(true); var open = 0
        inWindow(content = {
            Column { if (there) RowMenu({ listOf(HuginnMenuItem("Open") {}) }, { open += if (it) 1 else -1 }) { TextButton({}) { Text("a row") } }; TextButton({}) { Text("another") } }
        }) {
            press(Key.Tab); press(MENU_KEY); frames()
            assertEquals(1, open)
            there = false; frames()
            assertFalse(there("Open"))
            assertFalse(store.open.any)
            assertEquals(0, open)
            press(Key.Tab)
            assertEquals("another", focusedText())
        }
    }

    // ------------------------------------------------------------- the lists

    private fun session(name: String): Session = Json.decodeFromString(Session.serializer(), """{"name":"$name","state":"idle"}""")
    private val verbs = SessionVerbs(open = {}, rename = {}, interrupt = {}, copyName = {}, compact = {}, softEnd = {}, archive = {}, kill = {})

    private fun list(rows: () -> List<Session>, opened: MutableList<String>, chosen: (Selection) -> Unit = {}, test: WindowRig.() -> Unit) = inWindow(Size(420f, 700f), content = {
        var selection by remember { mutableStateOf(Selection()) }
        Column(Modifier.width(360.dp).height(680.dp)) {
            SessionsList(rows(), true, null, selection, { selection = it; chosen(it) }, { opened += it }, {}, verbs)
            TextButton({}) { Text("after") }
        }
    }, test = test)

    private fun WindowRig.at(): String = focusedText().substringBefore(",").trim()
    private fun WindowRig.inSight() = focused().getUnclippedBoundsInRoot().let { assertTrue(it.top >= 0.dp && it.bottom <= 700.dp, "${at()} at $it") }

    @Test
    fun `through two hundred sessions by the arrows, by pages and to both ends, always in sight`() {
        val opened = mutableListOf<String>()
        list({ (1..200).map { session("s$it") } }, opened) {
            press(Key.Tab, times = 2)
            assertEquals("s1", at())
            press(Key.DirectionDown, times = 30); assertEquals("s31", at()); inSight()
            press(Key.DirectionUp); assertEquals("s30", at())
            press(Key.MoveEnd); frames(); assertEquals("s200", at()); inSight()
            press(Key.DirectionDown); assertEquals("s200", at())
            press(Key.PageUp); frames(); val page = 200 - at().drop(1).toInt(); assertTrue(page in 4..40, "a page is $page"); inSight()
            press(Key.PageDown); frames(); assertEquals("s200", at())
            press(Key.MoveHome); frames(); assertEquals("s1", at()); inSight()
            press(Key.DirectionUp); assertEquals("s1", at())
            // Held down: many of them before the window is drawn once.
            test.runOnUiThread { repeat(50) { down(Key.DirectionDown) }; up(Key.DirectionDown) }
            frames(); assertEquals("s51", at()); inSight()
            press(Key.Enter); assertEquals(listOf("s51"), opened.toList())
            // One stop for Tab, and back to the same row.
            press(Key.Tab); assertEquals("after", at())
            press(Key.Tab, shift = true); assertEquals("s51", at())
        }
    }

    @Test
    fun `Ctrl and Shift choose several rows from the keyboard, and a plain Enter opens one`() {
        val opened = mutableListOf<String>(); var chosen = Selection()
        list({ (1..5).map { session("s$it") } }, opened, { chosen = it }) {
            press(Key.Tab, times = 2)
            press(Key.Enter); press(Key.DirectionDown, times = 2); press(Key.Enter, ctrl = true)
            assertEquals(setOf("s1", "s3"), chosen.ids)
            press(Key.DirectionDown); press(Key.Enter, shift = true)
            assertTrue("s4" in chosen.ids && chosen.ids.size > 1, "${chosen.ids}")
            assertEquals(listOf("s1"), opened.toList())
            press(Key.Enter)
            assertEquals(listOf("s1", "s4"), opened.toList(), "what was held last is not held any more")
        }
    }

    @Test
    fun `a row that goes hands the keyboard to its neighbour`() {
        var rows by mutableStateOf((1..6).map { session("s$it") })
        list({ rows }, mutableListOf()) {
            press(Key.Tab, times = 2); press(Key.DirectionDown, times = 2); assertEquals("s3", at())
            rows = rows.filter { it.name != "s3" }; frames()
            assertEquals("s4", at())
            rows = rows.take(2); frames()
            assertEquals("s2", at())
            rows = listOf(session("s9")) + rows; frames()
            press(Key.DirectionUp); assertEquals("s1", at())
            rows = emptyList(); frames()
            press(Key.Tab); assertTrue(at() != "nothing")
        }
    }

    /** What a screen reader goes by: whatever can be pressed says what it is called and what it is, and they come in the order they are seen. */
    @Test
    fun `everything that can be pressed has a name and a kind, from the top to the bottom`() {
        fun WindowRig.look(what: String) {
            val all = test.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
            assertTrue(all.size > 3, "$what: ${all.size}")
            for (node in all) {
                val c = node.config
                val name = c.getOrElseNullable(SemanticsProperties.ContentDescription) { null }?.joinToString().orEmpty() + c.getOrElseNullable(SemanticsProperties.Text) { null }?.joinToString { it.text }.orEmpty()
                val field = SemanticsActions.SetText in c
                assertTrue(name.isNotBlank() || field, "$what: no name: $c")
                assertTrue(field || SemanticsProperties.Role in c, "$what: “$name” does not say what it is: $c")
            }
            val rows = all.filter { it.boundsInRoot.width > 300 }.map { it.boundsInRoot.top }
            assertEquals(rows.sorted(), rows, what)
        }
        list({ (1..5).map { session("s$it") } }, mutableListOf()) {
            look("the list")
            fun chosen() = test.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)).fetchSemanticsNodes().size
            assertEquals(0, chosen())
            press(Key.Tab, times = 2); press(Key.Enter, ctrl = true); press(Key.DirectionDown); press(Key.Enter, ctrl = true)
            assertEquals(2, chosen(), "and which are chosen")
        }
        inWindow(content = { NewSessionDialog(emptySet(), {}, { _, _ -> }) }) { look("a new session") }
        inWindow(content = { RowMenu({ (1..4).map { HuginnMenuItem("row $it") {} } }) { TextButton({}) { Text("a row") } } }) { press(Key.Tab); press(MENU_KEY); frames(); look("a menu") }
        inWindow(content = { CommandPalette(emptyList(), (1..5).map { session("s$it") }, onPick = {}, onDismiss = {}) }) { look("the palette") }
    }

    // ------------------------------------------------------------- message boxes

    @Test
    fun `the box of what was opened last has the keyboard, once, and as soon as it is there`() {
        val wish = KeyboardWish(); var shown by mutableStateOf<String?>(null); val drafts = mutableMapOf<String, String>()
        inWindow(content = {
            TextButton({}, Modifier.testTag("elsewhere")) { Text("elsewhere") }
            shown?.let { of ->
                var draft by remember(of) { mutableStateOf(TextFieldValue()) }
                ComposerFrame(draft, { draft = it; drafts[of] = it.text }, { "Send" }, {}, "Interrupt", false, {}, true, {}, wish = wish, wishKey = of)
            }
        }) {
            wish.asks("chat:2"); shown = "chat:1"; frames(); type("no")
            assertEquals(emptyMap(), drafts, "it is not this one's turn")
            shown = "chat:2"; frames(); type("yes")
            assertEquals(mapOf("chat:2" to "yes"), drafts.toMap())
            press(Key.Tab, shift = true)
            test.onNodeWithTag("elsewhere").assertIsFocused()
            shown = null; frames(); shown = "chat:2"; frames()
            test.onNodeWithTag("elsewhere").assertIsFocused()
        }
    }

    /** A computer that has stood still draws sixty times in no time, and the box shows only later what it holds. */
    @Test
    fun `a box that is late in showing what it holds loses nothing of it`() {
        var holds = ""; var drawn by mutableStateOf(TextFieldValue())
        inWindow(content = { store ->
            LaunchedEffect(Unit) { while (true) { repeat(80) { withFrameNanos { } }; if (drawn.text != holds) drawn = TextFieldValue(holds, TextRange(holds.length)) } }
            Column(Modifier.onPreviewKeyEvent { store.keyboard.ahead.hears(it) }) {
                OutlinedTextField("", {}, Modifier.testTag("before"))
                ComposerFrame(drawn, { holds = it.text }, { "Send" }, {}, "Interrupt", false, {}, true, {}, wish = store.keyboard, wishKey = "chat:c1", held = { holds })
            }
        }) {
            test.onNodeWithTag("before").performClick(); frames(3)
            store.keyboard.asks("chat:c1")
            for (letters in listOf("water", " the", " pears")) { atOnce(letters); frames(70) }
            frames(200)
            assertEquals("water the pears", holds)
        }
    }

    /**
     * In a scene of its own on the window's thread, with others that wait for the same drawing. ⚠ It shows that all of them come, in order. That
     * keys sent on at once can end the app is not seen here, only in a real window.
     */
    @OptIn(InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun sentOn(turn: (() -> Unit) -> Unit): String {
        fun <T> there(does: () -> T): T { var got: Result<T>? = null; SwingUtilities.invokeAndWait { got = runCatching(does) }; return got!!.getOrThrow() }
        val ahead = TypedAhead { null }; var text by mutableStateOf(""); val focus = FocusRequester(); val nowhere = java.awt.Canvas()
        fun key(c: Char, type: KeyEventType, id: Int) = AwtKeyEvent.getExtendedKeyCodeForChar(c.code).let { code ->
            val typed = type == KeyEventType.Unknown
            KeyEvent(if (typed) Key.Unknown else Key(code), type, codePoint = c.code, nativeEvent = AwtKeyEvent(nowhere, id, 0, 0, if (typed) AwtKeyEvent.VK_UNDEFINED else code, c))
        }
        val scene = there { ImageComposeScene(300, 200, Density(1f), coroutineContext = org.jetbrains.skiko.MainUIDispatcher) {
            repeat(3) { LaunchedEffect(Unit) { while (true) withFrameNanos { } } }
            // Each letter begins something, as in the palette, which finds again and rolls its list.
            val scope = rememberCoroutineScope()
            BasicTextField(text, { text = it; repeat(3) { scope.launch { kotlinx.coroutines.yield(); withFrameNanos { } } } }, Modifier.focusRequester(focus))
            LaunchedEffect(text) { withFrameNanos { } }
            LaunchedEffect(Unit) { focus.requestFocus(); withFrameNanos { }; ahead.arrives() }
            repeat(3) { LaunchedEffect(Unit) { while (true) withFrameNanos { } } }
        } }
        ahead.turn = turn; ahead.send = { scene.sendKeyEvent(it) }; ahead.opens()
        for (c in "pears") there { listOf(key(c, KeyEventType.KeyDown, AwtKeyEvent.KEY_PRESSED), key(c, KeyEventType.Unknown, AwtKeyEvent.KEY_TYPED), key(c, KeyEventType.KeyUp, AwtKeyEvent.KEY_RELEASED)).forEach { ahead.hears(it) } }
        for (n in 1..8) there { scene.render(n * 16_000_000L) }
        return there { text }.also { there { scene.close() } }
    }

    @Test
    fun `held keys are sent on in a turn of their own, all of them and in order`() = assertEquals("pears", sentOn(nextTurn))

    /** Whether its box comes ([box]) or somebody has gone elsewhere by then. */
    @Test
    fun `what is typed between New chat and its message box is in that box, whole and in order`() {
        for (box in listOf(true, false)) {
            val made = CompletableDeferred<Chat>(); var typed by mutableStateOf("old"); var draft by mutableStateOf(TextFieldValue())
            inWindow(content = { store ->
                val open by store.chatId.collectAsState()
                Column(Modifier.onPreviewKeyEvent { store.keyboard.ahead.hears(it) }) {
                    OutlinedTextField(typed, { typed = it }, Modifier.testTag("before"))
                    // As the two message boxes have it.
                    if (box && open == "c1") {
                        val copy = remember { FieldsCopy(draft) }
                        SideEffect { copy.drawn(draft) }
                        ComposerFrame(draft, { draft = copy.after(it, draft) }, { "Send" }, {}, "Interrupt", false, {}, true, {}, wish = store.keyboard, wishKey = "chat:c1")
                    }
                }
            }) {
                test.onNodeWithTag("before").performClick(); frames(3)
                store.keyboard.ahead.begins()
                store.scope.launch { store.openNewChat { made.await() } }
                atOnce("What w"); frames()
                assertEquals("old", typed)
                made.complete(Chat(id = "c1"))
                // It is open, and nothing has been drawn since. Then letter by letter, and several between two drawings.
                atOnce("aters")
                for (letters in listOf(" ", "t", "h", "e ", "p", "ear", "s", ", and", " ", "w", "hen")) { atOnce(letters); frames(1) }
                val all = "What waters the pears, and when"
                if (box) { frames(3); assertEquals(all, draft.text) } else until("its draft") { store.drafts["chat:c1"] == all }
                assertFalse(store.keyboard.ahead.waits)
                assertEquals("old", typed)
            }
        }
    }

    @Test
    fun `Enter and Backspace count also when the box has just taken every letter there was`() {
        val ahead = TypedAhead()
        fun key(k: Key) = assertTrue(ahead.hears(KeyEvent(k, KeyEventType.KeyDown)))
        ahead.begins()
        key(Key.Enter); key(Key.Backspace); assertEquals(null, ahead.takes(), "there is nothing to send or to take back")
        ahead.begins(); "pears".forEach { ahead.types(it.code) }
        assertEquals("pears" to null, ahead.takes() to ahead.next())
        key(Key.Backspace); assertEquals("" to Early.Then.ERASE, ahead.takes() to ahead.next())
        key(Key.Enter); key(Key.Enter); assertEquals("" to Early.Then.SEND, ahead.takes() to ahead.next())
        key(Key.Backspace); key(Key.Enter); assertEquals(null, ahead.takes(), "it is sent, and only once")
    }

    @Test
    fun `what is typed ahead is kept letter by letter`() {
        val ahead = TypedAhead()
        assertFalse(ahead.types('a'.code))
        ahead.begins()
        "hey 😀!".codePoints().forEach { assertTrue(ahead.types(it)) }
        ahead.types(0xFFFF); ahead.types(3); ahead.erases(); ahead.erases()
        assertEquals("hey ", ahead.ends())
        assertFalse(ahead.waits)
        ahead.begins(); ahead.types('a'.code)
        assertEquals("a", ahead.takes())
        ahead.types('b'.code)
        assertEquals("b", ahead.takes())
        assertEquals(null, ahead.takes())
        assertFalse(ahead.waits)
        // Pasted as well, and not into the conversation before.
        val pasting = TypedAhead { "from elsewhere" }
        val paste = KeyEvent(Key.V, KeyEventType.KeyDown, isCtrlPressed = true)
        assertFalse(pasting.hears(paste))
        pasting.begins(); pasting.types('a'.code)
        assertTrue(pasting.hears(paste))
        assertFalse(pasting.hears(KeyEvent(Key.K, KeyEventType.KeyDown, isCtrlPressed = true)), "a chord is not for it")
        assertEquals("afrom elsewhere", pasting.ends())
        ahead.begins(); ahead.erases()
        assertEquals("", ahead.ends())
    }

    @Test
    fun `whatever the box changes by itself, what is typed before it is drawn comes to that`() {
        fun field(text: String, at: Int = text.length, to: Int = at) = TextFieldValue(text, TextRange(at, to))
        /** The box holds [ours] while the field still shows [shown], and says these one after the other. */
        fun box(shown: TextFieldValue, ours: TextFieldValue, vararg says: TextFieldValue): String {
            val copy = FieldsCopy(shown)
            return says.fold(ours) { had, said -> copy.after(said, had) }.text
        }
        assertEquals("as it iss", box(field("as it is"), field("as it is"), field("as it iss")))
        // Sent, wherever the cursor stood.
        assertEquals("wo", box(field("hello"), field(""), field("hellow"), field("hellowo")))
        assertEquals("XY", box(field("hello", 2), field(""), field("heXllo", 3), field("heXYllo", 4)))
        assertEquals("Z", box(field("hello", 5, 1), field(""), field("hZ")))
        assertEquals("", box(field("hello"), field(""), field("hell")), "Backspace has nothing to take away")
        assertEquals("w", box(field("hello"), field(""), field("hellow"), field("hellowo"), field("hellow")))
        // A line broken, and a message that came back.
        assertEquals("one\ntwo", box(field("one"), field("one\n"), field("onet"), field("onetw"), field("onetwo")))
        assertEquals("one\nX and", box(field("one and", 3), field("one\n and", 4), field("oneX and", 4)))
        assertEquals("sent\n\nnex", box(field("ne"), field("sent\n\nne"), field("nex")))
        // And drawn, the field is right again.
        val copy = FieldsCopy(field("hello")).apply { drawn(field("")) }
        assertEquals("hell", copy.after(field("hell"), field("")).text)
    }
}
