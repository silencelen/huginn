package com.silencelen.huginn.desktop.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** What holds a message that is open for writing in its place (`:ui` FollowNewest, and KeepEnd here) is told of it by both views that have one. */
class QueuedEditHeldWiringTest {
    private fun source(view: String): String = File("src/main/kotlin/com/silencelen/huginn/desktop/ui/$view.kt").readText()
    private fun follower(view: String): String = source(view).substringAfter("val follow = FollowNewest(").substringBefore("\n    )\n")

    @Test
    fun `a session's and a chat's list know which message is written in`() {
        assertTrue("writing = queuedMessages.writing(rows, keys, lead)," in follower("SessionView"), follower("SessionView"))
        assertTrue("KeepEnd(listState, followKey, itemCount, holds = follow.open)" in source("SessionView"))
        assertTrue("detached = detached && !follow.open)" in source("SessionView"), "nothing floats over its buttons")
        assertTrue("writing = pendingEdits.writing(rows, rowKeys, lead = atWork)," in follower("ChatView"), follower("ChatView"))
        assertTrue("QueuedEdits.followMark(events), queuedMessages.says)" in source("SessionView"), "what its last row says is new at the end")
        assertTrue("pendingSend, pendingEdits.says, unsent)," in follower("ChatView"), follower("ChatView"))
    }

    @Test
    fun `what is written in a session's messages goes where the words in its message box go`() {
        val store = File("src/main/kotlin/com/silencelen/huginn/desktop/AppStore.kt").readLines().map { it.trim() }
        val over = store.indices.filter { store[it] == "drafts.clear(DraftBook.sessionKey(n))" }.map { store.subList(it + 1, it + 3) }
        assertTrue(over.size == 2 && over.all { "queuedDrafts.drop(n)" in it }, "$over")
        val renamed = source("Shell").substringAfter("store.client.renameSession(target.id, next, target.since[target.id])").substringBefore("store.refreshSessions()")
        assertTrue("store.drafts.move(" in renamed && "store.queuedDrafts.move(target.id, next)" in renamed, renamed)
    }
}
