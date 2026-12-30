package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.ui.common.sessionStateTip
import com.silencelen.huginn.ui.theme.StateKind
import com.silencelen.huginn.ui.theme.stateWord
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** One thing has one name: a session needs you, works, or is at rest; and what Claude starts to help it is a helper. */
class OneNameTest {
    @Test
    fun `Ctrl K says of a session what its list says`() {
        fun said(state: String?) = paletteItems(emptyList(), listOf(Session(name = "orchard", state = state))).first { it is PaletteItem.OpenSession }.detail
        assertEquals(listOf("session · needs you", "session · working", "session · at rest", "session"), listOf("attention", "running", "idle", null).map(::said))
        val all = listOf("orchard" to "running", "meadow" to "attention", "pond" to "idle").map { (n, s) -> Session(name = n, state = s) }
        assertEquals("meadow", filterPalette(paletteItems(emptyList(), all), "needs you").first { it is PaletteItem.OpenSession }.label)
    }

    @Test
    fun `a session at rest is not called waiting`() {
        assertEquals("at rest", stateWord(StateKind.WAITING))
        assertEquals("At rest · for 5m", sessionStateTip("idle", 1_000, 1_300))
        assertEquals("Needs you · for 5m", sessionStateTip("attention", 1_000, 1_300))
    }

    @Test
    fun `helpers and those who need you are counted in the same words everywhere`() {
        assertEquals("1 in the background · 2 helpers", bgLabel(1, 2))
        assertEquals("1 helper", bgLabel(0, 1))
        assertEquals(listOf("needs you", "need you"), listOf(needYou(1), needYou(3)))
    }

    /** The page of Settings about it says "the server" in its other lines. */
    @Test
    fun `the storage is the server's`() {
        val page = File("src/main/kotlin/com/silencelen/huginn/desktop/ui/SettingsView.kt").readText()
        assertTrue("What fills the server's disk" in page && "huginn's disk" !in page)
    }
}
