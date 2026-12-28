package com.silencelen.huginn.desktop.core

import com.silencelen.huginn.desktop.DesktopSettings
import java.io.File
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Who speaks: this app, or the core's tray. The core is told, told again, and nobody is silent in between. */
@OptIn(ExperimentalCoroutinesApi::class)
class TellsReportTest {
    private val dirs = mutableListOf<File>()
    private val scopes = mutableListOf<CoroutineScope>()

    @AfterTest
    fun cleanup() {
        scopes.forEach { it.cancel() }
        dirs.forEach { it.deleteRecursively() }
    }

    private inner class World(private val scope: TestScope) {
        val wants = MutableStateFlow(false)
        val able = MutableStateFlow(true)
        val tray = MutableStateFlow(false)
        /** What the core answers, and how long it takes for that. */
        var core: (Boolean) -> Boolean? = { true }
        val heard = mutableListOf<Pair<Long, Boolean>>()
        /** Whether it was told that this app does not say it as it cannot, each time. */
        val lost = mutableListOf<Boolean>()
        val device = Files.createTempDirectory("tells-report").toFile().let { dir ->
            dirs += dir
            CoreDevice(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also { scopes += it }, DesktopSettings(File(dir, "settings.json"))) { null }
        }
        fun follows() = scope.backgroundScope.launch { device.followTells(wants, able, tray) { on, lost -> heard += scope.currentTime to on; this@World.lost += lost; delay(5); core(on) } }
    }

    private fun world(test: suspend TestScope.(World) -> Unit) = runTest { World(this).let { it.follows(); runCurrent(); test(it) } }
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    @Test
    fun `without the core's tray nobody has to be told`() = world { w ->
        w.wants.value = true
        runCurrent()
        assertEquals(true, w.device.tells.value)
        w.wants.value = false
        runCurrent()
        assertEquals(false, w.device.tells.value)
        assertEquals(listOf(), w.heard)
    }

    @Test
    fun `this app speaks before the core falls silent, and until it speaks again`() = world { w ->
        w.tray.value = true
        pass(100)
        w.heard.clear()
        w.wants.value = true
        runCurrent()
        assertEquals(true, w.device.tells.value, "the core has not answered yet")
        pass(2 * CoreDevice.PRESENCE_EVERY_MS + 100)
        assertEquals(listOf(true, true, true), w.heard.map { it.second }, "said again while it holds")
        w.heard.clear()
        w.wants.value = false
        runCurrent()
        assertEquals(true to listOf(false), w.device.tells.value to w.heard.map { it.second }, "the core has not answered yet")
        pass(10)
        assertEquals(false, w.device.tells.value)
        pass(10 * CoreDevice.PRESENCE_EVERY_MS)
        assertEquals(1, w.heard.size)
    }

    @Test
    fun `the core goes on where this app could not say all that it does, and the buddy tells where there is no core`() = world { w ->
        w.able.value = false
        w.wants.value = true
        pass(100)
        assertEquals(true, w.device.tells.value, "there is nobody else")
        w.tray.value = true
        pass(100)
        assertEquals(false to listOf(false), w.device.tells.value to w.heard.map { it.second })
        w.able.value = true
        pass(100)
        assertEquals(true to true, w.device.tells.value to w.heard.last().second)
        // Its way of notifying has turned out not to work.
        w.able.value = false
        runCurrent()
        assertEquals(true, w.device.tells.value, "until the core has heard of it")
        pass(100)
        assertEquals(false to false, w.device.tells.value to w.heard.last().second)
        // What it was left to say is nobody's then, which is another thing than where its person does not want it to.
        assertEquals(true, w.lost.last())
        w.able.value = true
        pass(100)
        w.wants.value = false
        pass(100)
        assertEquals(false to false, w.heard.last().second to w.lost.last())
        assertEquals(listOf(), w.heard.zip(w.lost).filter { (heard, lost) -> heard.second && lost })
    }

    @Test
    fun `a core that does not know of this goes on alone, until there is another one`() = world { w ->
        w.core = { false }
        w.wants.value = true
        w.tray.value = true
        pass(100)
        assertEquals(false, w.device.tells.value)
        val asked = w.heard.size
        pass(10 * CoreDevice.PRESENCE_EVERY_MS)
        assertEquals(asked, w.heard.size)
        // It is updated, and is away for a moment.
        w.tray.value = false
        runCurrent()
        assertEquals(true, w.device.tells.value)
        w.core = { true }
        w.tray.value = true
        pass(100)
        assertEquals(true to asked + 1, w.device.tells.value to w.heard.size)
    }

    @Test
    fun `one that does not know the word says that this is no report, which is an answer`() {
        if (System.getProperty("os.name").startsWith("Windows")) return
        val dir = Files.createTempDirectory("tells").toFile().also { dirs += it }
        val sock = dir.toPath().resolve("core.sock")
        ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(sock)).use { server ->
            val answers = listOf(400 to """{"error":"json: unknown field \"tells\""}""", 200 to """{"claim":true}""", 200 to """{"claim":true,"tells":true}""", 503 to "{}")
            val core = thread(isDaemon = true) {
                for ((status, body) in answers) server.accept().use { c ->
                    val seen = StringBuilder()
                    val part = ByteBuffer.allocate(4_096)
                    while (!seen.endsWith("}") && c.read(part.clear()) > 0) seen.append(String(part.array(), 0, part.position()))
                    c.write(ByteBuffer.wrap("HTTP/1.1 $status x\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray()))
                }
            }
            val said = answers.map { runBlocking { runCatching { CoreClient(sock).tells(true) } } }
            assertEquals(listOf(null, null, true), said.take(3).map { it.getOrThrow() })
            // That one is there, and cannot answer now.
            assertEquals(503, (said.last().exceptionOrNull() as CoreClient.CoreError).status)
            core.join(5_000)
        }
    }

    @Test
    fun `one that does not answer is told again, and this app speaks meanwhile`() = world { w ->
        w.core = { null }
        w.tray.value = true
        w.wants.value = true
        pass(3 * CoreDevice.PRESENCE_EVERY_MS)
        assertEquals(true, w.device.tells.value)
        assertEquals(true, w.heard.count { it.second } >= 3)
    }
}
