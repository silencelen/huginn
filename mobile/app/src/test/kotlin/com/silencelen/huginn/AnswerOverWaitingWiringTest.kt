package com.silencelen.huginn

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The rows of an answer that is being written stand in a chat's list over what waits for its end, and are no rows of the conversation yet. Whoever
 * counts places in that list has to be told how many they are, or the message that is open for writing is pushed away by every line of the answer.
 */
class AnswerOverWaitingWiringTest {
    @Test
    fun `a chat's list is told how many rows stand over a message that waits`() {
        val source = File("src/main/kotlin/com/silencelen/huginn/ui/ChatScreen.kt").readText()
        val follower = source.substringAfter("val follow = FollowNewest(").substringBefore("\n    )\n")
        assertTrue(follower, "above = atWork," in follower)
        assertTrue("the list has that many rows", "val itemCount = rows.size + atWork\n" in source)
    }
}
