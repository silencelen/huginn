package com.silencelen.huginn

import org.junit.Assert.assertTrue
import org.junit.Test

/** The pages without the app's own bar below: what stands last on them was under Android's, and a tap on it pressed Home. */
class PushedPagesInsetsTest {
    private val shell = AppSource.read("MainActivity.kt")

    /** Its last row is Create or Save, Cancel and Delete, and above that are fields to write in. */
    @Test
    fun `a round's form ends above the bar and above the keyboard`() {
        val page = AppSource.slice(AppSource.read("ui/RoundEditScreen.kt"), "Box(Modifier.fillMaxSize()", "RoundEditor(")
        assertTrue("its buttons are under the bar", page.startsWith(".imeAndSystemNavPadding())"))
    }

    @Test
    fun `the list of pages ends above the bar`() {
        assertTrue("its last page is under the bar", "modifier = Modifier.systemNavPadding()," in AppSource.slice(shell, "ScratchpadListView(\n", "onOpen"))
    }

    /** Every place that Back leaves, and what pays for the bar there. A new one has to be written in here. */
    @Test
    fun `every page without the app's own bar pays for Android's`() {
        val children = Regex("""dest is Dest\.(\w+)""").findAll(AppSource.slice(shell, "val isChild =", "// The system gesture")).map { it.groupValues[1] }.toSet()
        val pays = mapOf(
            "Chat" to "ui/ChatScreen.kt", "SessionView" to "ui/SessionScreen.kt", "Settings" to "ui/settings/SettingsPhoneScreen.kt",
            "SettingsSection" to "ui/settings/SettingsPhoneScreen.kt", "Devices" to "ui/DevicesScreen.kt", "RoundEdit" to "ui/RoundEditScreen.kt",
            "Scratchpads" to "MainActivity.kt", "Scratchpad" to "MainActivity.kt", "Projects" to "ui/ProjectsScreen.kt",
            "Project" to "ui/ProjectDashboardScreen.kt", "Apps" to "ui/AppsScreen.kt", "ServerStorage" to "MainActivity.kt", "ArchiveTranscript" to "MainActivity.kt",
        )
        assertTrue("nobody has said who pays on ${children - pays.keys}", children.isNotEmpty() && pays.keys.containsAll(children))
        for ((page, file) in pays) assertTrue("nothing on $page pays", Regex("""[sS]ystemNavPadding\(\)""").containsMatchIn(AppSource.read(file).lines().filterNot { it.startsWith("import") }.joinToString("\n")))
        assertTrue("the server's storage", "systemNavPadding()" in AppSource.slice(shell, "val storagePane:", "ServerStoragePage("))
    }
}
