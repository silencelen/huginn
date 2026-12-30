package com.silencelen.huginn.desktop

import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/** The settings are written under a lock, and a disk may take seconds for it. The window reads them for every message it sends, and does not wait for that. */
class SettingsReadWhileWrittenTest {
    @Test
    fun `whoever reads does not wait for whoever writes`() {
        val dir = createTempDirectory("huginn-settings").toFile()
        try {
            val it = DesktopSettings(File(dir, "settings.json"))
            it.setSettingsSection("usage"); it.setSystemDark(false)
            val lock = DesktopSettings::class.java.getDeclaredField("lock").apply { isAccessible = true }.get(it)
            val read = CompletableFuture<List<Any?>>()
            synchronized(lock) {
                // As it is held for as long as a slow disk takes.
                thread(isDaemon = true) { read.complete(listOf(it.settingsSectionNow(), it.systemDarkNow(), it.clientIdNow(), runBlocking { it.clientId() }, it.deviceIdNow(), it.lastViewNow(), it.lastChatIdNow(), it.lastSessionNameNow(), it.setupDoneNow(), it.setupProgressNow(), it.autostartHandedToCore(), it.lastLaunchBuildNow(), runBlocking { it.buddyNewborn.read() })) }
                val said = read.get(20, TimeUnit.SECONDS)
                assertEquals("usage", said[0]); assertEquals(false, said[1]); assertEquals(said[2], said[3])
            }
        } finally { dir.deleteRecursively() }
    }
}
