package com.silencelen.huginn

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What holds a message that is open for writing in its place (`:ui` FollowNewest) is told of it by both screens that have one. */
class QueuedEditHeldWiringTest {
    private fun source(screen: String): String = File("src/main/kotlin/com/silencelen/huginn/ui/$screen.kt").readText()
    private fun follower(screen: String): String = source(screen).substringAfter("val follow = FollowNewest(").substringBefore("\n    )\n")

    @Test
    fun `a session's and a chat's list know which message is written in`() {
        // With the row that stands over a session's list while there is one.
        assertTrue(follower("SessionScreen"), "writing = queuedMessages.writing(rows, rowKeys, headerItems)," in follower("SessionScreen"))
        assertTrue(follower("ChatScreen"), "writing = pendingEdits.writing(rows, rowKeys)," in follower("ChatScreen"))
        assertTrue("nothing floats over its buttons", "detached = detached && !follow.open)" in source("SessionScreen"))
        // What the last row of such a list says is something new at its end.
        assertTrue(follower("SessionScreen"), "QueuedEdits.followMark(events), queuedMessages.says)," in follower("SessionScreen"))
        assertTrue(follower("ChatScreen"), "activeTool, pendingEdits.says)," in follower("ChatScreen"))
    }

    @Test
    fun `what is written in a session's messages goes where the words in its message box go`() {
        val model = source("HuginnViewModel").lines().map { it.trim() }
        fun after(line: String) = model.indices.filter { model[it] == line }.map { model.subList(it + 1, it + 4) }
        val over = after("clearDraft(sessionDraftKey(name))")
        assertTrue("$over", over.size == 2 && over.all { "queuedDrafts.drop(name)" in it })
        val renamed = after("clearDraft(sessionDraftKey(from))")
        assertTrue("$renamed", renamed.size == 1 && "queuedDrafts.move(from, canon)" in renamed.single())
    }
}
