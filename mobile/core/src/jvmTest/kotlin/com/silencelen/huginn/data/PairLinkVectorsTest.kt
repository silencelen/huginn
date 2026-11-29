package com.silencelen.huginn.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * `shared/pair-link-vectors.json`: the SAME table the Go core's pairlink tests read, so the
 * phone and the terminal that prints the QR can never disagree about what a link says.
 * jvmTest rather than commonTest only because reading a repo file needs `java.io`; the parser
 * under test is the commonMain one.
 */
class PairLinkVectorsTest {

    private fun repoRoot(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "shared/pair-link-vectors.json").isFile }
            ?: error("cannot find shared/pair-link-vectors.json above ${File("").absolutePath}")

    private val table: JsonObject by lazy {
        Json.parseToJsonElement(File(repoRoot(), "shared/pair-link-vectors.json").readText()).jsonObject
    }

    @Test
    fun `the length limit in the table is the parser's`() {
        assertEquals(PairLink.MAX_LENGTH, table["maxLength"]!!.jsonPrimitive.int)
    }

    @Test
    fun `every valid vector parses to its code, fingerprint and urls`() {
        val cases = table["valid"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 5, "the table lost valid cases: ${cases.size}")
        val wrong = mutableListOf<String>()
        for (c in cases) {
            val name = c["name"]!!.jsonPrimitive.content
            val got = PairLink.parse(c["link"]!!.jsonPrimitive.content)
            val link = (got as? PairLink.Parsed.Ok)?.link
            if (link == null) { wrong += "$name: refused (${(got as PairLink.Parsed.Refused).error})"; continue }
            if (link.code != c["code"]!!.jsonPrimitive.content) wrong += "$name: code ${link.code}"
            if (link.fp != c["fp"]!!.jsonPrimitive.content) wrong += "$name: fp ${link.fp}"
            val urls = c["urls"]!!.jsonArray.map { it.jsonPrimitive.content }
            if (link.urls != urls) wrong += "$name: urls ${link.urls}"
        }
        assertTrue(wrong.isEmpty(), "valid vectors disagree:\n" + wrong.joinToString("\n"))
    }

    @Test
    fun `every invalid vector is refused with its error`() {
        val cases = table["invalid"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 25, "the table lost invalid cases: ${cases.size}")
        val wrong = mutableListOf<String>()
        for (c in cases) {
            val name = c["name"]!!.jsonPrimitive.content
            val want = c["error"]?.jsonPrimitive?.content ?: fail("$name: no error")
            when (val got = PairLink.parse(c["link"]!!.jsonPrimitive.content)) {
                is PairLink.Parsed.Ok -> wrong += "$name: parsed as ${got.link.urls}, wanted $want"
                is PairLink.Parsed.Refused -> if (got.error.wire != want) wrong += "$name: ${got.error} (${got.error.wire}), wanted $want"
            }
        }
        assertTrue(wrong.isEmpty(), "invalid vectors disagree:\n" + wrong.joinToString("\n"))
    }
}
