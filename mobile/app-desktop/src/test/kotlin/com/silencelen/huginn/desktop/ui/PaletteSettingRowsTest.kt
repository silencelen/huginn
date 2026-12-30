package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.SettingsProbe
import com.silencelen.huginn.settings.Surface
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Ctrl K names the row of Settings that somebody looks for, and goes to it. */
class PaletteSettingRowsTest {
    private fun all(vararg sessions: String, probe: SettingsProbe = SettingsProbe(headroom = true, serverStorage = true)): List<PaletteItem> {
        val pages = SettingsCatalog.visibleCategories(probe, Surface.DESKTOP)
        return paletteItems(
            emptyList(), sessions.map { Session(name = it, state = "running") }, settings = pages,
            settingRows = pages.associate { it.id to SettingsCatalog.itemsOf(it.id, probe, Surface.DESKTOP) }, offered = View.entries,
        )
    }
    private fun find(q: String, items: List<PaletteItem> = all("orchard")) = filterPalette(items, q)
    private fun rows(items: List<PaletteItem>) = items.filterIsInstance<PaletteItem.OpenSetting>()

    @Test
    fun `the row is named and stands for its page`() {
        val found = find("storage")
        val row = found.first() as PaletteItem.OpenSetting
        assertEquals(listOf("Server storage", "updates.server-storage", "updates"), listOf(row.label, row.itemId, row.categoryId))
        assertTrue(row.detail.startsWith("Settings · "), row.detail)
        assertTrue(found.none { it is PaletteItem.OpenSettings && it.categoryId == "updates" }, "found by that row alone, so the row says it: ${found.map { it.label }}")
        for (q in listOf("server storage", "stor", "storgae", "settings storage", "SERVER  Storage")) assertEquals("Server storage", find(q).first().label, q)
    }

    @Test
    fun `each row of Settings is found by its name`() {
        val items = all()
        val pages = items.filterIsInstance<PaletteItem.OpenSetting>()
        assertTrue(pages.size > 30, "${pages.size}")
        val not = pages.filter { p -> rows(filterPalette(items, p.label)).none { it.label == p.label } }.map { it.label }
        assertEquals(emptyList(), not)
    }

    @Test
    fun `a page is still found by its own name and stands first`() {
        for (c in SettingsCatalog.visibleCategories(SettingsProbe(headroom = true, serverStorage = true), Surface.DESKTOP)) assertEquals("Settings · ${c.title}", find(c.title).first().label)
        assertEquals("Settings", find("settings").first().label)
        assertEquals(emptyList(), rows(find("settings")), "not every row there is")
    }

    @Test
    fun `they are not in the way of anything else`() {
        assertEquals(emptyList(), rows(find("")))
        for (q in listOf("s", "st", "orch", "xyzzy")) assertEquals(emptyList(), rows(find(q)), q)
        // A session that is called so, or begins so, is what somebody means who types that.
        for (name in listOf("storage", "storage-cleanup", "font-tests")) assertEquals(name, find(words(name)[0], all(name)).first { it !is PaletteItem.Verb && it !is PaletteItem.OpenSettings }.label)
        for (q in listOf("server", "the", "session", "usage")) assertTrue(rows(find(q)).size <= 6, "$q: ${rows(find(q)).size}")
    }

    @Test
    fun `a row that is not drawn is not offered`() {
        val few = rows(all(probe = SettingsProbe()))
        assertTrue(few.none { it.categoryId == "usage" })
        for (r in few) assertTrue(SettingsCatalog.itemsOf(r.categoryId, SettingsProbe(), Surface.DESKTOP).any { it.id == r.itemId }, r.itemId)
    }

    @Test
    fun `choosing it opens its page with the row marked`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = AppStore(DesktopSettings(File(Files.createTempDirectory("huginn-setting-rows").toFile(), "settings.json")), Presence(), scope)
            store.openStorage()
            store.openSetting("updates.server-storage")
            assertEquals(listOf(View.SETTINGS, "updates.server-storage"), listOf(store.view.value, store.settingsPane.markFor("updates")))
            assertFalse(store.storageOpen.value, "the page about the storage stands over the rows")
            val before = store.settingsPane.arrival
            store.openSetting("updates.server-storage")
            assertTrue(store.settingsPane.arrival > before, "and it is brought into sight again when it is chosen again")
        } finally { scope.cancel() }
    }
}
