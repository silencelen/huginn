package com.silencelen.huginn.desktop

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A notice about several sessions leads to the list they are in, and not to one of them. */
class OpenSessionListTest {
    @Test
    fun `the list is what is shown, also where it was folded away`() {
        val dir = Files.createTempDirectory("huginn-stopped-list").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), scope)
            store.openView(View.STATUS)
            store.openSessionList()
            assertEquals(View.SESSIONS, store.view.value)
            // A window with room for one pane shows what is open, until somebody asks for the list.
            store.openSession("docs")
            store.noteFrameWidth(500f)
            assertTrue(store.listCollapsedNow())
            store.openView(View.CHATS)
            store.openSessionList()
            assertEquals(View.SESSIONS to "docs", store.view.value to store.sessionName.value, "what is open there stays open")
            assertFalse(store.listCollapsedNow(), "the list is folded away")
            store.openSessionList()
            assertFalse(store.listCollapsedNow(), "a second one folds it away again")
        } finally {
            scope.cancel(); dir.deleteRecursively()
        }
    }
}
