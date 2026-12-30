package com.silencelen.huginn

import com.silencelen.huginn.ui.PlanStart
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlanStartTest {
    private val plan = "# Move\n\n1. **Copy** \"all\" of C:\\new\n\t- \u0001 é 🍐 \"plan\":\"no\"\n"
    private val sent = buildJsonObject { put("allowedPrompts", JsonPrimitive("x")); put("plan", JsonPrimitive(plan)); put("planFilePath", JsonPrimitive("/a")) }.toString()

    @Test
    fun `a whole plan is read as it was written`() = assertEquals(PlanStart(plan, cut = false), PlanStart.of(sent))

    @Test
    fun `cut at any letter it is the start of the plan and never a torn sign`() {
        val from = sent.indexOf("\"plan\":\"") + 8
        val to = sent.indexOf("\",\"planFilePath")
        for (n in from..to) {
            val got = assertNotNull(PlanStart.of(sent.take(n) + "…"))
            assertTrue(got.cut && plan.startsWith(got.text), "after $n: ${got.text}")
        }
    }

    @Test
    fun `without a plan the row stays as it is`() {
        for (input in listOf(null, "", "{}", "{\"plan\":null}", "ls -l")) assertNull(PlanStart.of(input))
    }
}
