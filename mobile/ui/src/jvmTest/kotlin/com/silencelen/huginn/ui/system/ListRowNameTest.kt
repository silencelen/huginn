package com.silencelen.huginn.ui.system

import androidx.compose.runtime.Composable
import kotlin.test.assertEquals
import com.silencelen.huginn.ui.system.WordsOnScreen.words
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import com.silencelen.huginn.ui.TimeWords
import com.silencelen.huginn.ui.theme.stateWord
import com.silencelen.huginn.ui.system.WordsOnScreen.show
import com.silencelen.huginn.ui.system.WordsOnScreen.word
import kotlin.test.Test
import kotlin.test.assertTrue

/** On the open Fold a session with "background work" beside its name had 5 px left for the name. The name wins. */
@OptIn(ExperimentalTestApi::class)
class ListRowNameTest {

    @Test
    fun `a long state word never takes the name's room`() {
        for (scale in listOf(1f, 1.5f)) runComposeUiTest {
            show(300.dp, scale) {
                ListRow(
                    title = "appstores-dev",
                    onClick = {},
                    leading = { Box(Modifier.size(8.dp)) },
                    titleSuffix = { Text("background work", maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                    trailing = { Text("12m", maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                )
            }
            val name = word("appstores-dev")
            assertTrue(name.whole, "at $scale the name is cut to ${name.at.width} px")
            for (w in listOf("background work", "12m")) assertTrue(word(w).whole, "at $scale \"$w\" has ${word(w).at.width} px")
        }
    }

    private val names = listOf(
        "a", "appstores-dev", "website-1-0-0-security-2", "x".repeat(60), "Donaudampfschifffahrtsgesellschaft", "garden \uD83C\uDF33\uD83E\uDDD1\u200D\uD83C\uDF3E notes",
        "\u05E2\u05D1\u05D5\u05D3\u05D4 \u05D7\u05D3\u05E9\u05D4", "",
    )

    /** A session's row as the phone draws it: [name], its state, a context mark, its age and the menu. */
    @Composable
    private fun session(name: String, state: String = "background work") = ListRow(
        title = name.ifEmpty { " " },
        onClick = {},
        leading = { Box(Modifier.size(8.dp)) },
        titleSuffix = { Text(state, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) },
        marks = {
            Text("ctx 48%", Modifier.padding(end = 8.dp), maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall)
            Text("12m", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall)
        },
        trailing = { Box(Modifier.size(48.dp)) },
        detail = {},
    )

    @Test
    fun `whatever the name, the width and the size of the text, nothing runs into anything and the name has all it can have`() {
        for (name in names) for (width in listOf(280, 300, 412)) for (scale in listOf(1f, 1.5f, 2f)) runComposeUiTest {
            show(width.dp, scale) { session(name) }
            val all = words()
            assertEquals(4, all.size)
            for (a in all) for (b in all) if (a !== b) assertTrue(!a.at.overlaps(b.at), "$width at $scale: ${a.text} ${a.at} over ${b.text} ${b.at}")
            for (w in all) assertTrue(w.at.right <= width - 48f + 1f && w.at.left >= 0f, "$width at $scale: ${w.text} ${w.at} is outside")
            for (w in listOf("ctx 48%", "12m")) assertTrue(word(w).whole, "$width at $scale: $w is cut")
            val room = width - 32f - 20f - 48f
            val n = all.first { it.text == name.ifEmpty { " " } }
            assertTrue(n.whole || n.at.width > room - 24f * scale, "$width at $scale: $name is cut to ${n.at.width} of $room")
        }
    }

    @Test
    fun `a short name keeps everything on one line, as high as before`() = runComposeUiTest {
        show(412.dp) { session("orchard", "waiting") }
        val tops = words().map { it.at.center.y }
        assertTrue(tops.max() - tops.min() < 3f, "$tops")
        assertEquals(40f, onRoot().fetchSemanticsNode().children.single().size.height.toFloat())
    }

    @Test
    fun `from right to left it is the same row, mirrored`() = runComposeUiTest {
        show(300.dp, 1.5f) { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { session("appstores-dev") } }
        val name = word("appstores-dev")
        // 300, less the row's 16 at the edge, the dot's 8 and the 12 after it.
        assertTrue(name.whole, "${name.at}")
        assertEquals(264f, name.at.right)
        assertTrue(word("12m").at.left < word("ctx 48%").at.left)
    }

    @Test
    fun `no state word and no mark is wider than the room that is kept for it`() = runComposeUiTest {
        val words = listOf("running", "attention", "idle", null).map { stateWord(it) } + "restarting" + "background work"
        val ages = (0..400).map { TimeWords.short(1_000_000_000L - it * 86_400L, 1_000_000_000_000L) } + (0..86_400 step 60).map { TimeWords.short(1_000_000_000L - it, 1_000_000_000_000L) }
        val wide = mutableMapOf<String, Float>()
        lateinit var room: NameRoom
        show(412.dp) {
            val style = MaterialTheme.typography.labelSmall
            room = rememberNameRoom(style, NameRoom.STATE, NameRoom.MARKS, 8.dp)
            val m = rememberTextMeasurer()
            for (w in words + ages + "ctx 100%") wide[w] = m.measure(w, style.copy(fontWeight = FontWeight.SemiBold), maxLines = 1).size.width.toFloat()
        }
        for (w in words) assertTrue(wide.getValue(w) <= room.beside, "$w is ${wide[w]} wide, there is ${room.beside}")
        for (a in ages) assertTrue(wide.getValue("ctx 100%") + 8 + wide.getValue(a) <= room.end + 1, "$a is ${wide[a]} wide, there is ${room.end}")
    }

    /** A chat's row as the phone draws it: "working" over "+1 queued", or its age, and two lines of what was said last. */
    @Composable
    private fun chat(title: String, said: String, marks: List<String>, selected: Boolean = false) = ListRow(
        title = title, meta = said, metaMaxLines = 2, onClick = {}, selected = selected, suffixRoom = "", marksRoom = "+99 queued", marksLines = 2,
        modifier = Modifier.testTag("chat"),
        marks = { Column(horizontalAlignment = Alignment.End) { for (w in marks) Text(w, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) } },
        trailing = { Box(Modifier.size(48.dp)) },
    )

    @Test
    fun `a chat's row keeps its height, whatever its title, whatever was said and whatever stands at its end`() {
        val titles = listOf("Seeds", "Seeds for the spring and the summer", "Seeds for the spring, for the summer and for the one after that")
        val said = listOf("Yes.", "The beans go in after the last frost.", "The beans go in after the last frost, and the peas can go in now, and so can the rest of what is there.")
        for (title in titles) for (words in said) for (width in listOf(300, 412)) for (scale in listOf(1f, 1.5f, 2f)) runComposeUiTest {
            var marks by mutableStateOf(listOf("now"))
            var open by mutableStateOf(false)
            show(width.dp, scale) { chat(title, words, marks, open) }
            fun high() = onNodeWithTag("chat").fetchSemanticsNode().size.height
            val seen = mutableMapOf("now" to high())
            for (m in listOf(listOf("59m"), listOf("working"), listOf("working", "+1 queued"), listOf("+12 queued"))) {
                marks = m; waitForIdle()
                seen["$m"] = high()
                val all = words()
                for (a in all) for (b in all) if (a !== b) assertTrue(!a.at.overlaps(b.at), "$width at $scale, $m: \"${a.text}\" ${a.at} over \"${b.text}\" ${b.at}")
                for (w in all) assertTrue(w.at.right <= width - 48f + 1f && w.at.left >= 0f, "$width at $scale: \"${w.text}\" ${w.at} is outside")
                for (w in m) assertTrue(word(w).whole, "$width at $scale: $w is cut")
            }
            open = true; waitForIdle()
            seen["open"] = high()
            assertEquals(1, seen.values.toSet().size, "$width at $scale, \"$title\", \"${words}\": $seen")
        }
    }

    @Test
    fun `an age that has no room beside a title stands beside what was said, not on a line of its own`() = runComposeUiTest {
        val title = "Seeds for the spring, for the summer and for the one after that"
        show(412.dp) { chat(title, "The beans go in after the last frost.", listOf("12m")) }
        assertEquals(word("The beans go in after the last frost.").at.top, word("12m").at.top)
        assertTrue(word(title).at.width > 300f, "${word(title).at}")
    }

    @Test
    fun `each part is measured once, also in a list of forty`() = runComposeUiTest {
        val measured = IntArray(3)
        fun Modifier.counted(i: Int) = layout { m, c -> measured[i]++; m.measure(c).let { p -> layout(p.width, p.height) { p.place(0, 0) } } }
        show(300.dp) {
            Column {
                repeat(40) { i ->
                    NameLine(
                        name = { Text("website-1-0-0-security-$i", Modifier.counted(0), maxLines = 1) },
                        beside = { Text("background work", Modifier.counted(1)) },
                        end = { Text("12m", Modifier.counted(2)) },
                    )
                }
            }
        }
        assertEquals(listOf(40, 40, 40), measured.toList())
    }
}
