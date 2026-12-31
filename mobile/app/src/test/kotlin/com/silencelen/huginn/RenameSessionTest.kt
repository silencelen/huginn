package com.silencelen.huginn

import com.silencelen.huginn.ui.SessionNameRules
import com.silencelen.huginn.ui.SessionRename
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Renamed inside the open session, "blue-roof" became "blue_roof", and nobody said so. From the list it stayed what was written. */
class RenameSessionTest {
    @Test
    fun `a name is kept as it is written`() {
        assertEquals("blue-roof", SessionRename.of("green", "blue-roof").to)
        assertEquals("the spaces around it are nobody's, and a phone begins with a capital", "blue-roof", SessionRename.of("green", " Blue-roof ").to)
        assertNull(SessionRename.of("green", "blue-roof").problem)
    }

    /** Never quietly another name: it says why, in the words a new session is refused in. */
    @Test
    fun `what cannot be a name is refused in words`() {
        for (bad in listOf("blue roof", "a.b", "-roof", "dächer", "a/b", "x".repeat(51), "blue\nroof")) {
            val it = SessionRename.of("green", bad)
            assertNull(bad, it.to)
            assertEquals(bad, SessionNameRules.nameProblem(bad), it.problem)
            assertTrue(bad, !it.problem.isNullOrBlank())
        }
    }

    /** Nothing written yet, or the name it has: nothing to scold for, and nothing to do. */
    @Test
    fun `an empty field and the same name are no fault, and no rename`() {
        for (same in listOf("", "  ", "green", " GREEN ")) SessionRename.of("green", same).let { assertNull(same, it.to); assertNull(same, it.problem) }
        // An older session may be called what a new one cannot be: it is what it has, not what somebody has written.
        SessionRename.of("Old.One", "Old.One").let { assertNull(it.to); assertNull(it.problem) }
    }

    @Test
    fun `both roads have the one dialog, and it takes the keyboard`() {
        val shell = AppSource.read("MainActivity.kt")
        val list = AppSource.read("ui/SessionsScreen.kt")
        assertFalse("the shell still writes names of its own", "[^a-z0-9_]" in shell)
        for ((where, text) in mapOf("the open session" to shell, "the list" to list)) assertTrue(where, "RenameSessionDialog(" in text)
        assertEquals("every field of a rename", 2, Regex("""takesKeyboard\(onPhoneToo = true\)""").findAll(AppSource.read("ui/RenameDialogs.kt") + AppSource.slice(AppSource.pageDialogs(), "fun RenamePadDialog(", "\n}\n")).count())
    }

    /** It went to the new name before the server had said yes: a name that is taken left somebody on the page of a session that is not there. */
    @Test
    fun `the page goes along once it is renamed, and not before`() {
        val shell = AppSource.read("MainActivity.kt")
        assertEquals("from the list it goes along as well", 1, Regex("""vm\.renameSession\(""").findAll(shell).count())
        assertTrue("before the answer", "vm.renameSession(from, to) { now -> places.renamed(Dest.SessionView(from), Dest.SessionView(now)) }" in shell)
        val vm = AppSource.slice(AppSource.read("ui/HuginnViewModel.kt"), "fun renameSession(from: String", ".onFailure")
        assertTrue("the half-written message has to be there first", vm.indexOf("setDraft(") in 1 until vm.indexOf("onRenamed("))
        assertTrue(vm.indexOf(".onSuccess") in 1 until vm.indexOf("onRenamed(canon)"))
    }
}
