package com.silencelen.huginn

import com.silencelen.huginn.notify.ProjectNotices
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A roster change that comes without a text of the server's: what the notification says by itself. */
class NoticeWordsReviewTest {
    @Test
    fun `it says once what to do, and with a space between two sentences`() {
        val said = ProjectNotices.fromPush(
            kind = ProjectNotices.KIND_CHANGE, title = "", text = "", subject = null,
            payload = """{"projectId":"6f0d2c41-0000-4000-8000-0000000000a1","manifestRev":"2","name":"Sensor board"}""",
        )!!.text
        assertFalse(said, Regex("[.][A-Z]").containsMatchIn(said))
        assertTrue(said, said.split("Open the project").size == 2)
    }
}
