package com.silencelen.huginn

import com.silencelen.huginn.ui.Markdown
import com.silencelen.huginn.ui.MdBlock
import kotlin.test.Test
import kotlin.test.assertEquals

/** A step with the commands for it right under its words, as answers are often written. */
class CodeInNumberedListsTest {
    @Test
    fun `code under a step keeps its lines`() {
        val blocks = Markdown.parse("1. Run:\n   ```bash\n   one\n   two\n   ```\n2. Then")
        val code = blocks.filterIsInstance<MdBlock.Code>().map { c -> c.code.lines().map { it.trim() } }
        assertEquals(listOf(listOf("one", "two")), code, "$blocks")
    }
}
