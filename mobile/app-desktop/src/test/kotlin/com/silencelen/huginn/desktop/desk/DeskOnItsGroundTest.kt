package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskSight
import com.silencelen.huginn.ui.Desktop
import com.silencelen.huginn.ui.extent
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.steps
import java.awt.Rectangle
import java.awt.Robot
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue

/**
 * The buddy on the glass of a real X server, and what can be done with it round it: two windows, and nobody there who could say which of
 * them is over the other but the server itself. It takes a program with a screen of its own, which is [OnItsGround]. Where there is no
 * Xvfb to start there is nothing to see.
 */
class DeskOnItsGroundTest {
    private val display = ":${9100 + ProcessHandle.current().pid() % 800}"

    @Test
    fun `it stands on the ground of its bubbles, however often they come up`() {
        val server = try {
            ProcessBuilder("Xvfb", display, "-screen", "0", "900x600x24", "-nolisten", "tcp").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        } catch (e: IOException) { null }
        assumeTrue("there is no Xvfb here", server != null)
        val said = File.createTempFile("on-its-ground", ".txt")
        try {
            val end = System.currentTimeMillis() + 20_000
            while (!File("/tmp/.X11-unix/X${display.drop(1)}").exists()) { check(System.currentTimeMillis() < end && server!!.isAlive) { "no X server on $display" }; Thread.sleep(50) }
            val all = listOf(
                "${System.getProperty("java.home")}/bin/java", "-Djava.awt.headless=false", "-Dsun.java2d.uiScale=1", "-Dskiko.renderApi=SOFTWARE_FAST",
                "-cp", System.getProperty("java.class.path"), OnItsGround::class.java.name, "$TIMES",
            )
            val it = ProcessBuilder(all).apply { environment()["DISPLAY"] = display; environment().remove("WAYLAND_DISPLAY") }.redirectErrorStream(true).redirectOutput(said).start()
            val over = it.waitFor(120, TimeUnit.SECONDS)
            if (!over) it.destroyForcibly()
            assertTrue(over, "not over after two minutes: ${said.readText().takeLast(600)}")
            assertEquals("SEEN $TIMES of $TIMES", said.readLines().lastOrNull { it.startsWith("SEEN") }, said.readText().takeLast(1_500))
        } finally {
            server?.destroy()
            server?.waitFor(5, TimeUnit.SECONDS)
            said.delete()
        }
    }

    private companion object { const val TIMES = 30 }
}

/** The buddy out on the desktop, with the bubbles opened round it so many times. It says on how many of them its picture was to be seen. */
internal object OnItsGround {
    @JvmStatic
    fun main(args: Array<String>): Unit = runBlocking {
        val times = args[0].toInt()
        val sheet = Json { ignoreUnknownKeys = true }.decodeFromString<BuddySheet>(javaClass.getResource("/buddy/idle.json")!!.readText())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val feels = MutableStateFlow(BuddyState(available = true, sheet = sheet, view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", 1, "grown", mood = BuddyMood(pose = "idle", stroll = true)))))
        val host = object : DeskHost {
            override val state = feels
            override suspend fun refresh() {}
            override suspend fun motion() {}
            override fun pet() {}
            override fun acted(id: Long) {}
            override fun longest(waiting: Set<String>): String? = null
            override fun letOut(may: Boolean) {}
            override val pictures: StateFlow<BubblePictures?> = MutableStateFlow(null)
        }
        val glass = Glass.all(false).single()
        val desk = object : Desktop {
            override suspend fun look(seat: Long?) = DeskSight(glass.screen, glass.box.copy(bottom = glass.box.bottom - 40))
            override fun pointer(screen: DeskScreen): BuddySpot? = BuddySpot(5f, 5f)
            override suspend fun idle(): Long = 0
        }
        val clock = BuddyClock().apply { nextAt = 0 }
        val now = { System.nanoTime() / 1_000_000 }
        val buddy = DeskBuddy(scope, host, BuddyWalk(now = now, clock = clock), clock, DeskAble.YES, flowOf(true), flowOf(true), flowOf(false), now = now, desktop = desk, log = { println("SAID $it") })
        scope.launch { buddy.live() }
        val hand = Robot().apply { mouseMove(5, 5) }
        val its = sheet.steps(BuddyClips.NOW).flatMap { sheet.pixels(it.frame).toList() }.filter { it != 0 }.map { it and 0xFFFFFF }.toSet()
        // So many of the pixels where it stands are of its colours.
        fun seen(at: BuddySpot): Int = hand.createScreenCapture(Rectangle(at.x.toInt() - 32, at.y.toInt() - 64, 64, 64)).run { getRGB(0, 0, 64, 64, null, 0, 64) }.count { it and 0xFFFFFF in its }
        var done = 0
        var on = 0
        val end = now() + 100_000
        while (done < times && now() < end) {
            delay(60)
            if (buddy.walk.out.value == null) clock.nextAt = 0
            val at = buddy.walk.out.value?.takeIf { it.low == 0f }?.at ?: continue
            withContext(WindowThread) { buddy.openMenu(BuddySpot(at.x, at.y - 24)) }
            val round = buddy.menu.value ?: continue
            // Long after both windows are there.
            delay(400)
            done++
            val much = seen(round)
            if (much > LEAST) on++ else println("not at try $done: $much")
            withContext(WindowThread) { buddy.closeMenu() }
        }
        println("SEEN $on of $done")
        exitProcess(0)
    }

    /** Half of its picture. */
    private const val LEAST = 700
}
