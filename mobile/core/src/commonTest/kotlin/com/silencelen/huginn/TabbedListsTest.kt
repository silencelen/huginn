package com.silencelen.huginn

import com.silencelen.huginn.ui.Markdown
import com.silencelen.huginn.ui.MdBlock
import kotlin.test.Test
import kotlin.test.assertEquals

/** Lists that are set in with a tab, as many write them. */
class TabbedListsTest {
    private fun shape(source: String) = Markdown.parse(source).map {
        when (it) {
            is MdBlock.Bullet -> "* ${it.text.text}"
            is MdBlock.Paragraph -> it.text.text
            else -> it.toString()
        }
    }

    @Test
    fun `a list that begins with a tab is a list`() = assertEquals(listOf("Steps:", "* one", "* two"), shape("Steps:\n\t- one\n\t- two"))

    @Test
    fun `and after an empty line it is one too`() = assertEquals(listOf("Steps:", "* one", "* two"), shape("Steps:\n\n\t- one\n\t- two"))

    @Test
    fun `an item that goes on after a tab still has the next one under it`() =
        assertEquals(listOf("* one goes on", "* under"), shape("- one\n\tgoes on\n\t- under"))
}
