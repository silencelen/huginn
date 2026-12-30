package com.silencelen.huginn

import com.silencelen.huginn.ui.AlwaysAllow
import com.silencelen.huginn.ui.LongText
import com.silencelen.huginn.ui.PressGuard
import com.silencelen.huginn.ui.PromptDisplay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a card shows of a long command, what "Always allow" allows, and which press is meant for a card. */
class LongTextTest {
    @Test
    fun `of 400 lines the first and the last are there and the rest is counted`() {
        val text = (1..400).joinToString("\n") { "line $it" }
        val f = assertNotNull(LongText.fold(text, 60, 5, 4))
        assertEquals((1..5).joinToString("\n") { "line $it" }, f.head)
        assertEquals((397..400).joinToString("\n") { "line $it" }, f.tail)
        assertEquals("391 lines", LongText.size(f))
    }

    @Test
    fun `one line of 20,000 letters is long too`() {
        val text = "echo " + "a".repeat(19_980) + " && rm -rf /srv"
        val f = assertNotNull(LongText.fold(text, 50, 5, 4))
        assertEquals(text.take(250), f.head)
        assertEquals(text.takeLast(200), f.tail)
        assertEquals("19,550 characters", LongText.size(f))
        assertEquals(text.length, f.head.length + f.tail.length + f.characters)
    }

    @Test
    fun `a line is not torn for a row or two and where it is that can be seen`() {
        val lines = (1..50).joinToString("\n") { "echo \"step $it of the build\"" }
        for (columns in 9..60) {
            val fold = LongText.fold(lines, columns, 5, 4)!!
            if (columns >= 14) assertTrue(fold.tail.startsWith("echo"), "at $columns: ${fold.tail}")
            assertEquals(!fold.tail.startsWith("echo"), fold.tailTorn, "at $columns: ${fold.tail}")
        }
        val one = LongText.fold("a".repeat(2_000) + " && charm", 40, 5, 4)!!
        assertTrue(one.headTorn && one.tailTorn)
    }

    @Test
    fun `what fits is not folded and nothing is hidden for one row`() {
        for (n in 1..10) assertNull(LongText.fold((1..n).joinToString("\n") { "l$it" }, 60, 5, 4), "$n lines")
        assertNotNull(LongText.fold((1..11).joinToString("\n") { "l$it" }, 60, 5, 4))
        assertNull(LongText.fold("", 60, 5, 4))
        assertNull(LongText.fold("\n\n", 60, 5, 4))
        assertNull(LongText.fold("a", 0, 5, 4))
    }

    /** Whatever the text and the width: nothing is lost between the parts and the count, and no sign is torn in two. */
    @Test
    fun `start and middle and end are the whole text`() {
        val r = kotlin.random.Random(7)
        repeat(3_000) {
            val text = buildString { repeat(r.nextInt(0, 400)) { append(listOf("a", "\n", "漢", "😀", " ", "bc")[r.nextInt(6)]) } }
            val columns = r.nextInt(1, 40)
            val f = LongText.fold(text, columns, r.nextInt(0, 6), r.nextInt(0, 6)) ?: return@repeat
            assertTrue(text.startsWith(f.head) && text.trimEnd('\n').endsWith(f.tail), text)
            val hidden = text.trimEnd('\n').let { it.substring(f.head.length, it.length - f.tail.length) }
            assertTrue(hidden.trim('\n').count { !it.isLowSurrogate() } <= f.characters && f.characters <= hidden.count { !it.isLowSurrogate() }, text)
            for (part in listOf(f.head, f.tail)) assertFalse(part.firstOrNull()?.isLowSurrogate() == true || part.lastOrNull()?.isHighSurrogate() == true, "a sign was torn: $text")
        }
    }

    @Test
    fun `a command keeps its shape and hides nothing`() {
        assertEquals("if x:\n    run()", PromptDisplay.command("if x:\n    run()"), "a script reads by its indents")
        assertEquals("rm→ -rf /", PromptDisplay.command("rm\t-rf /"), "a font may draw no tab at all")
        assertEquals("a${PromptDisplay.GAP}rm", PromptDisplay.command("a" + " ".repeat(300) + "rm"))
        assertEquals("${PromptDisplay.GAP}rm", PromptDisplay.command(" ".repeat(300) + "rm"))
        assertEquals("rm ⟨U+202E⟩x", PromptDisplay.command("rm \u202Ex"))
        assertEquals("a⟨U+2028⟩b⟨U+2029⟩", PromptDisplay.command("a\u2028b\u2029"))
        assertEquals("ls⟨U+E0072⟩⟨U+E006D⟩", PromptDisplay.command("ls\uDB40\uDC72\uDB40\uDC6D"), "tag letters: a sentence nobody sees")
        assertEquals("a⟨U+FE01⟩", PromptDisplay.command("a\uFE01"))
        assertEquals("echo ⚠️ 1️⃣ 😀", PromptDisplay.command("echo ⚠️ 1️⃣ 😀"), "an emoji is an emoji")
        assertEquals("a⟨U+D83D⟩", PromptDisplay.command("a\uD83D"), "half a sign")
        assertEquals("## Plan\n\n    code", PromptDisplay.marked("## Plan\n\n    code"))
    }

    @Test
    fun `letters read from the right are held together so the rest keeps its order`() {
        assertEquals("cp \u2067אב\u2069/etc/\u2067גד\u2069 x", PromptDisplay.inOrder("cp אב/etc/גד x"))
        assertEquals("plain", PromptDisplay.inOrder("plain"))
    }

    private fun always(json: String) = AlwaysAllow.of(Json.parseToJsonElement(json).jsonArray)

    @Test
    fun `always allow says what the answer allows`() {
        fun rule(content: String?, to: String = "localSettings", tool: String = "Bash") =
            always("""[{"type":"addRules","rules":[{"toolName":"$tool"${content?.let { ""","ruleContent":"$it"""" }.orEmpty()}}],"behavior":"allow","destination":"$to"}]""")
        assertEquals(AlwaysAllow(listOf("commands that begin with “npm run build”, in this project, on this server"), true), rule("npm run build:*"))
        assertEquals("commands that begin with “npm run build”, until this session ends", rule("npm run build *", "session")!!.lines.single())
        assertEquals("the command “touch a”, in every project on this server", rule("touch a", "userSettings")!!.lines.single())
        assertEquals("commands like “git * main”, in this project, for everybody who works on it", rule("git * main", "projectSettings")!!.lines.single())
        assertEquals("everything Bash does, until this session ends", rule(null, "session")!!.lines.single())
        assertEquals("WebFetch for “domain:example.com”, in this project, on this server", rule("domain:example.com", tool = "WebFetch")!!.lines.single())
        assertEquals(listOf("files in /home/alex/project and below, until this session ends", "every change to files, without asking, until this session ends"),
            always("""[{"type":"addDirectories","directories":["/home/alex/project"],"destination":"session"},{"type":"setMode","mode":"acceptEdits","destination":"session"}]""")!!.lines)
        assertNull(always("[]"))
        assertNull(AlwaysAllow.of(null))
    }

    @Test
    fun `what is not known is shown as it came and said to be so`() {
        for (odd in listOf(
            """{"type":"grantAll","destination":"session"}""", """{"type":"addRules","rules":[{"toolName":"Bash"}],"behavior":"deny","destination":"session"}""",
            """{"type":"addRules","rules":[{"toolName":"Bash","ruleContent":"ls"}],"behavior":"allow","destination":"cloud"}""",
            """{"type":"addRules","rules":[{"toolName":"Bash","ruleContent":"ls","unless":"x"}],"behavior":"allow","destination":"session"}""",
            """{"type":"addRules","rules":[],"behavior":"allow","destination":"session"}""", """"all"""", """{"type":"setMode","mode":"new","destination":"session"}""",
        )) assertEquals(AlwaysAllow(listOf(odd), false), always("[$odd]"), odd)
    }

    @Test
    fun `a press goes to the question it was meant for`() {
        val g = PressGuard()
        assertFalse(g.takes(1_000), "nobody has seen it")
        g.drawn(1_000)
        assertFalse(g.takes(400), "made before it was drawn, handled after")
        assertFalse(g.takes(1_449), "the second tap of the finger that answered the one before")
        assertTrue(g.takes(1_450))
        g.drawn(1_600)
        assertTrue(g.takes(1_700), "it is drawn again and again, and new only once")
        g.renew()
        assertFalse(g.takes(9_000), "another one took its place, and is not drawn yet")
        g.drawn(9_100)
        assertFalse(g.takes(9_200))
        assertTrue(g.takes(9_550))
    }

    @Test
    fun `a stamp of another clock is none`() {
        assertEquals(1_000, PressGuard.madeAt(1_000, 1_800), "handled 800 ms late")
        assertEquals(1_800, PressGuard.madeAt(5_000, 1_800), "from the future: the clock was put back")
        assertEquals(900_000, PressGuard.madeAt(1_000, 900_000))
    }
}
