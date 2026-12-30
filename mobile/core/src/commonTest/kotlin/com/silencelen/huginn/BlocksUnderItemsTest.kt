package com.silencelen.huginn

import com.silencelen.huginn.ui.Markdown
import com.silencelen.huginn.ui.MdBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What stands right under a step of a list, and a list while it is being written. */
class BlocksUnderItemsTest {
    private fun code(source: String) = Markdown.parse(source).filterIsInstance<MdBlock.Code>().map { it.code }

    @Test
    fun `code has the indent it was written with and not the list's`() {
        assertEquals(listOf("if x:\n    y()\n\nz()"), code("1. Run:\n   ```python\n   if x:\n       y()\n\n   z()\n   ```"))
        assertEquals(listOf("all:\n\tcc a.c"), code("- Make:\n\t```make\n\tall:\n\t\tcc a.c\n\t```"))
        assertEquals(listOf("a\n b"), code("```\na\n b\n```"), "at the edge nothing is taken off")
        assertEquals(listOf("a"), code("   ```\na\n   ```"), "less than it should have")
    }

    @Test
    fun `the list goes on after it`() {
        val blocks = Markdown.parse("1. Run:\n   ```\n   one\n   ```\n   - see\n2. Then")
        assertEquals(listOf("0 Run:", "1 see", "0 Then"), blocks.filterIsInstance<MdBlock.Bullet>().map { "${it.level} ${it.text.text}" })
    }

    @Test
    fun `a table and a picture are blocks there, and code within a line is none`() {
        assertIs<MdBlock.Table>(Markdown.parse("1. See:\n   | a | b |\n   |---|---|\n   | 1 | 2 |")[1])
        assertIs<MdBlock.Image>(Markdown.parse("- See:\n  ![it](/tmp/a.png)")[1])
        assertEquals(1, Markdown.parse("- one\n  | a sentence in bars |").size)
        assertEquals(1, Markdown.parse("- one\n  ``` ls ``` is what it is").size)
        assertEquals(2, Markdown.parse("``` ls ``` is what it is\n\nMore.").size, "it opens nothing that swallows what comes after it")
    }

    @Test
    fun `half of it is there at any moment, and never an error`() {
        val whole = "Steps:\n\n1. Run:\n   ```bash\n   one\n   two\n   ```\n10.\tThen\n\t- a\n\t\t- b\n   | a | b |\n   |---|---|\n- "
        for (n in 0..whole.length) assertTrue(Markdown.parse(whole.take(n)).none { it is MdBlock.Bullet && '\t' in it.text.text }, whole.take(n))
        assertEquals(listOf(""), code("1. Run:\n   ```"))
    }

    @Test
    fun `a tab is drawn as room`() {
        assertEquals(listOf("a    b"), Markdown.parse("a\tb").map { (it as MdBlock.Paragraph).text.text })
        assertEquals(1, Markdown.parse("Words:\n\n\t\t- so far in").filterIsInstance<MdBlock.Paragraph>().count { "- so" in it.text.text }, "two are no list")
    }
}
