package com.silencelen.huginn

import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.PromptOption
import com.silencelen.huginn.ui.PromptWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a question is about, where it is shown away from its screen. */
class PromptWordsTest {
    private fun asks(question: String, body: String? = null, digest: String? = "d", cut: Boolean = false, vararg labels: String = arrayOf("Yes", "No")) =
        PanePrompt(question, labels.mapIndexed { n, it -> PromptOption(n + 1, it) }, fingerprint = "f", bodyDigest = digest, body = body, bodyCut = cut)
    private fun words(question: String, body: String? = null, digest: String? = "d", cut: Boolean = false, vararg labels: String = arrayOf("Yes", "No")) = PromptWords.of(asks(question, body, digest, cut, *labels))

    @Test
    fun `what stands over the question is what it is about`() {
        assertEquals(
            PromptWords("Bash command\nEmpty it\n\nrm -rf build", "Do you want to proceed?", true),
            words("Do you want to proceed?", "Bash command\nEmpty it\n\nrm -rf build\n\nDo you want to proceed?"),
        )
        assertEquals(PromptWords("", "Which color?", true), words("Which color?", "Which color?"))
        // In two rows, of which the server has the last one for the question.
        assertEquals(PromptWords("Which way should we go for", "the rollout?", true), words("the rollout?", "Which way should we go for\nthe rollout?"))
        // With more after it, it is read where it stands.
        assertEquals(PromptWords("Trust this folder?\n\n/tmp/x\n\nFiles here can run code.", "", true), words("Trust this folder?", "Trust this folder?\n\n/tmp/x\n\nFiles here can run code."))
    }

    @Test
    fun `it is not all of it where the server says so, or does not say what it is about, or has cut it`() {
        assertFalse(words("Do you want to proceed?").whole, "an older server")
        // And that can be seen where it is read.
        assertEquals(PromptWords("echo 1\n… and more", "Do you want to proceed?", false), words("Do you want to proceed?", "echo 1\n\nDo you want to proceed?", cut = true))
        assertEquals(PromptWords("echo 1\necho 2\n… and more", "Do you want to proceed?", false), words("Do you want to proceed?", "echo 1\necho 2", cut = true))
        assertFalse(words("q".repeat(240), digest = null).whole)
        assertFalse(words("Shall I?", digest = null, labels = arrayOf("Yes", "y".repeat(120))).whole)
        assertTrue(words("Shall I?", digest = null).whole, "the question of a hook is all there is")
        // The pane begins with the options, and nobody can say what stood over them.
        assertFalse(words("", digest = null, cut = true).whole)
        assertFalse(words("", digest = null).whole)
        assertTrue(words("", "Trust this folder\n\n/tmp/x").whole)
    }

    @Test
    fun `what the answers mean is said with the question`() {
        val asks = PanePrompt(
            "How shall I go on?",
            listOf(PromptOption(1, "Clean", description = "Deletes the old\n  backups first"), PromptOption(2, "Keep", description = " "), PromptOption(3, "Ask", description = "Leaves them for now"), PromptOption(4, "Type something.", description = "x", extra = true)),
            fingerprint = "f", source = "hook",
        )
        assertEquals(PromptWords("", "How shall I go on?\nClean: Deletes the old backups first\nAsk: Leaves them for now", true), PromptWords.of(asks))
        // On the pane that is among its rows.
        val body = "How shall I go on?\n\n1. Clean\n   Deletes the old backups first"
        assertEquals(PromptWords(body, "", true), PromptWords.of(asks.copy(bodyDigest = "d", body = body, options = listOf(PromptOption(1, "Clean"), PromptOption(2, "Keep")))))
    }

    @Test
    fun `it can say whether there is room for all of it`() {
        val it = PromptWords("Bash command\nEmpty it\n\nrm -rf build", "Do you want to proceed?", true)
        val all = "Bash command\nEmpty it\n\nrm -rf build\nDo you want to proceed?"
        assertEquals(listOf(true, false), listOf(all.length, all.length - 1).map(it::fitsIn))
        assertFalse(it.fitsIn(40), "the question is there, and not what it is about")
        // The third of its four rows is too long for one.
        val long = it.copy(about = "Bash command\n\n" + "x".repeat(41))
        assertEquals(listOf(true, false, true), listOf(200 to 40, 200 to 20, 200 to 41).map { (room, row) -> long.fitsIn(room, rows = if (row == 41) 4 else 5, row = row) })
        assertEquals(listOf(true, false), listOf(5, 4).map { rows -> it.fitsIn(200, rows, row = 40) })
        assertEquals(listOf(true, false), listOf(4, 3).map { rows -> it.closer().fitsIn(200, rows, row = 40) }, "a row with nothing on it takes one as well")
        assertEquals(listOf("Which color?" to true, "Which…" to false), listOf(12, 7).map { room -> PromptWords("", "Which color?", true).let { q -> q.inOne(room) to q.fitsIn(room) } })
    }

    @Test
    fun `in one it has the question to its end, and of the rest as much as there is room for`() {
        val it = PromptWords("Bash command\nEmpty it\n\nrm -rf build", "Do you want to proceed?", true)
        assertEquals("Bash command\nEmpty it\n\nrm -rf build\nDo you want to proceed?", it.inOne(200))
        assertEquals("Bash command\nEmpty it\n\nrm…\nDo you want to proceed?", it.inOne(50))
        assertEquals("Do you want to proceed?", it.inOne(40))
        assertEquals("Bash command\nEmpty it\n\nrm -rf build", it.copy(asks = "").inOne(200))
        assertEquals("Which color?", PromptWords("", "Which color?", true).inOne(200))
        for (room in 1..80) assertTrue(it.inOne(room).length <= room, "$room")
    }

    @Test
    fun `no row of the screen goes on in the row before it`() {
        fun one(about: String) = PromptWords(about, "Do you want to proceed?", true).run { inOne(900).lines().dropLast(1) to closer().inOne(900).lines().dropLast(1) }
        // Behind a remark the command would be a part of that.
        val body = "Bash command\nTidy up\n\n# look at what is there first\nrm -rf ~/work"
        assertEquals(body.lines() to body.lines().filter { it.isNotEmpty() }, one(body))
        // What stands in from the left stays there. What is at the end of a row, and more than one row of nothing, goes.
        assertEquals(listOf("cat <<X", "  a", "", "X") to listOf("cat <<X", "  a", "X"), one("\n\ncat <<X  \n  a\n \n\n\t\nX \n\n"))
    }
}
