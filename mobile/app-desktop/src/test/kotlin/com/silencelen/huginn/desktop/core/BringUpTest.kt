package com.silencelen.huginn.desktop.core

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Setup's "Connect" on whatever this computer has of huginn core: the order of what is done, and what is said when it does not come. */
class BringUpTest {
    private class Computer(
        var inPlace: Boolean = false,
        var service: Boolean = false,
        var running: Boolean = false,
        val services: Boolean = true,
        val startSays: String? = null,
        val diskSays: String? = null,
        val elevated: Boolean = false,
    ) {
        val did = mutableListOf<String>()
        fun steps() = CoreSetup.Steps(
            status = { if (running) CoreStatus(version = "2.24.1") else null },
            putInPlace = { did += "put in place"; if (diskSays != null) Result.failure<Unit>(Exception(diskSays)) else Result.success(Unit).also { inPlace = true } },
            serviceInstalled = { service },
            setUpService = if (elevated) null else ({
                did += "set up"
                if (services) { service = true; running = true; Result.success(Unit) } else Result.failure<Unit>(Exception("Failed to connect to bus"))
            }),
            start = {
                did += "start"
                if (startSays != null) Result.failure<Unit>(Exception(startSays)) else Result.success(Unit).also { running = true }
            },
        )
        fun up() = runBlocking { CoreSetup.bringUp(steps(), waitMs = 200, pollMs = 10) }
    }

    @Test
    fun `a core that answers is left alone`() {
        val c = Computer(running = true)
        assertTrue(c.up().isSuccess)
        assertEquals(emptyList(), c.did.toList())
    }

    @Test
    fun `with the package alone it is put in place and set up`() {
        val c = Computer()
        assertEquals("2.24.1", c.up().getOrThrow().version)
        assertEquals(listOf("put in place", "set up"), c.did.toList())
    }

    @Test
    fun `whoever says no to the service gets a core that runs, and no service`() {
        val asked = CoreSetup.steps(CoreClient(java.nio.file.Path.of("/nowhere/core.sock")), atBoot = false)
        assertEquals(null, asked.setUpService, "Connect would set up what the person has just refused")
        val c = Computer(elevated = true) // what the null above comes to
        assertTrue(c.up().isSuccess)
        assertEquals(listOf("put in place", "start"), c.did.toList())
        assertEquals(false, c.service)
    }

    @Test
    fun `what Connect does beyond connecting is said before, with the way back`() {
        for (word in listOf("Connect", "service", "signed in or not", "tray icon", "huginn core uninstall")) assertTrue(word in CoreSetup.AT_BOOT, "$word: ${CoreSetup.AT_BOOT}")
    }

    @Test
    fun `a core that was taken away is not started by the app itself`() {
        val dir = java.nio.file.Files.createTempDirectory("hs")
        val config = dir.resolve("core.json")
        assertEquals(false, CoreSetup.hasServed(config), "none was ever there")
        java.nio.file.Files.writeString(config, """{"v":1,"appd":{"url":"https://huginn.example.net:8787"}}""")
        assertTrue(CoreSetup.hasServed(config))
        java.nio.file.Files.writeString(dir.resolve("core-off"), "2.25.0\n") // `huginn core uninstall`
        assertEquals(false, CoreSetup.hasServed(config))
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `where no user services run it is started without one`() {
        val c = Computer(services = false)
        assertTrue(c.up().isSuccess)
        assertEquals(listOf("put in place", "set up", "start"), c.did.toList())
    }

    @Test
    fun `where setting it up needs an administrator it is only started`() {
        val c = Computer(elevated = true)
        assertTrue(c.up().isSuccess)
        assertEquals(listOf("put in place", "start"), c.did.toList())
    }

    @Test
    fun `a service that is there is started, not set up again`() {
        val c = Computer(inPlace = true, service = true)
        assertTrue(c.up().isSuccess)
        assertEquals(listOf("put in place", "start"), c.did.toList())
    }

    @Test
    fun `it says why, and at once`() {
        val began = System.nanoTime()
        assertEquals(
            "huginn core did not start: mkdir /run/user/1000: permission denied",
            Computer(services = false, startSays = "mkdir /run/user/1000: permission denied").up().exceptionOrNull()?.message,
        )
        assertEquals("huginn core could not be put in place: No space left on device", Computer(diskSays = "No space left on device").up().exceptionOrNull()?.message)
        assertTrue(System.nanoTime() - began < 5_000_000_000L)
    }
}
