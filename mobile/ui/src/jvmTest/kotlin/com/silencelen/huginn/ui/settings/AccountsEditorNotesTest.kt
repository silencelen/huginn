package com.silencelen.huginn.ui.settings

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The saved-login row must draw every note through [com.silencelen.huginn.ui.AccountNotes]
 * and let each wrap: a reset time cut by an ellipsis defeats the line. A source
 * gate, as [EditorNoteLinesTest] next door is (no compose-ui-test here).
 */
class AccountsEditorNotesTest {
    private fun source(): String {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile } ?: error("no gradle root")
        return File(root, "ui/src/commonMain/kotlin/com/silencelen/huginn/ui/settings/AccountsEditor.kt").readText()
    }

    @Test
    fun `the row's notes come from AccountNotes and are allowed to wrap`() {
        val s = source()
        assertTrue("AccountNotes.lines(a, nowMs)" in s, "the row no longer uses the shared words")
        assertTrue("EditorNote(it, maxLines = 3)" in s, "the notes must wrap, not truncate")
    }
}
