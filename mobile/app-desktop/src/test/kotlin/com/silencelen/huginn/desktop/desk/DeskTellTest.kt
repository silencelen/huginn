package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.DeskAnswer
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskTells
import com.silencelen.huginn.ui.buddy.TellAnswer
import com.silencelen.huginn.ui.buddy.TellPart
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Window
import java.awt.event.InputEvent
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.system.exitProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assume.assumeTrue

/** The window beside the buddy for what it tells: where that is, and that nobody presses something in it who was at something else. */
class DeskTellTest {
    private fun glass(scale: Double, left: Int = 0) = Glass.of("one", Rectangle(left, 0, 1600, 900), scale, corner = false)

    @Test
    fun `it is on the side that has more room, on the screen, and its buddy is where the other window has it`() {
        for (scale in listOf(1.0, 1.25, 1.5, 2.0)) for (left in listOf(0, 1600)) for (x in listOf(10f, 90f, 700f, 1200f, 1500f, 1595f)) {
            val glass = glass(scale, left)
            val at = BuddySpot(left + x, 860f)
            val room = DeskRoom(glass, at)
            val what = "$scale, $x: ${room.box} ${room.body}"
            assertTrue(Rectangle(left, 0, 1600, 900).contains(room.box), what)
            // In whole pixels as well as in whole units.
            assertEquals(room.box.width * scale, room.wide.toDouble(), 0.01, what)
            assertEquals(room.box.height * scale, room.tall.toDouble(), 0.01, what)
            assertTrue(abs(room.box.x + room.body.x / scale - at.x) <= 2, what)
            assertTrue(abs(room.box.y + room.body.bottom / scale - at.y) <= 2, what)
            val (before, after) = at.x - room.box.x to room.box.x + room.box.width - at.x
            assertTrue(if (x < 800) after > 370 && before < 110 else before > 370 && after < 110, what)
        }
    }

    @Test
    fun `where a window has to be told where it is, that is where there is something and nowhere else`() {
        for (scale in listOf(1.0, 1.5)) {
            val room = DeskRoom(glass(scale), BuddySpot(1500f, 860f))
            fun px(units: Int) = (units * scale).roundToInt()
            val shape = room.shape(listOf(TellPart(BubbleBox(px(20), px(300), px(80), px(360)), px(30)), TellPart(BubbleBox(px(100), px(100), px(300), px(180)), px(24))))
            for ((x, y) in listOf(50 to 302, 22 to 330, 200 to 101, 101 to 140, 104 to 106)) assertTrue(shape.contains(x.toDouble(), y.toDouble()), "$scale: $x, $y")
            for ((x, y) in listOf(18 to 298, 90 to 330, 200 to 250, 94 to 94, 350 to 140)) assertTrue(!shape.contains(x.toDouble(), y.toDouble()), "$scale: $x, $y")
        }
    }

    /** With a hand of its own, on an X server of its own: see [DeskOnItsGroundTest]. */
    @Test
    fun `whoever clicks there as it comes up has pressed nothing, and whoever goes to an answer has`() {
        val display = ":${8200 + ProcessHandle.current().pid() % 800}"
        val server = try {
            ProcessBuilder("Xvfb", display, "-screen", "0", "900x700x24", "-nolisten", "tcp").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        } catch (e: IOException) { null }
        assumeTrue("there is no Xvfb here", server != null)
        val said = File.createTempFile("desk-tell", ".txt")
        try {
            val end = System.currentTimeMillis() + 20_000
            while (!File("/tmp/.X11-unix/X${display.drop(1)}").exists()) { check(System.currentTimeMillis() < end && server!!.isAlive) { "no X server on $display" }; Thread.sleep(50) }
            val it = ProcessBuilder(
                "${System.getProperty("java.home")}/bin/java", "-Djava.awt.headless=false", "-Dsun.java2d.uiScale=1", "-Dskiko.renderApi=SOFTWARE_FAST",
                "-cp", System.getProperty("java.class.path"), HandAtTell::class.java.name,
            ).apply { environment()["DISPLAY"] = display; environment().remove("WAYLAND_DISPLAY") }.redirectErrorStream(true).redirectOutput(said).start()
            val over = it.waitFor(90, TimeUnit.SECONDS)
            if (!over) it.destroyForcibly()
            assertTrue(over, "not over after a minute and a half: ${said.readText().takeLast(600)}")
            assertEquals(
                listOf("AT ONCE []", "WITHOUT MOVING []", "BARELY []", "BUSY []", "THERE [Yes]", "SAID [Yes, open]", "BESIDE [Yes, open]", "ON HAND [true, false]", "GONE true", "TOO MUCH [Show me]",
                    "PAPER AT ONCE []", "PAPER THERE [chat:rome]", "PAPER CHANGED [chat:rome]", "PAPER AFTER THAT [chat:rome, chat:oslo]", "PAPER LATER [chat:rome, chat:oslo, Later]",
                    "PAPER GROWS [sess:photos]", "PAPER HAS GROWN [sess:photos, sess:recipes]", "PAPER WITH NEWS []", "PAPER READ [Got it]", "PAPER ROOM [6]"),
                said.readLines().filter { l -> listOf("AT ONCE", "WITHOUT", "BARELY", "BUSY", "THERE", "SAID", "BESIDE", "ON HAND", "GONE", "TOO MUCH", "PAPER").any(l::startsWith) }, said.readText().takeLast(1_500),
            )
        } finally {
            server?.destroy()
            server?.waitFor(5, TimeUnit.SECONDS)
            said.delete()
        }
    }
}

/** Something the buddy tells comes up under a hand that is clicking just there. */
internal object HandAtTell {
    @JvmStatic
    fun main(args: Array<String>): Unit = runBlocking {
        val glass = Glass.all(false).single()
        val where = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
        val call = DeskCall("sess:website", "website needs you", "Shall I?", asks = true, answers = listOf(DeskAnswer("1", "Yes"), DeskAnswer("2", "No")))
        val at = BuddySpot(700f, 660f)
        val tells = MutableStateFlow<DeskTells?>(DeskTells(call, emptyList(), at))
        val pressed = mutableListOf<String>()
        val hand = Robot()
        // On the first of two round answers to its left, which are 60 wide and stand as high as they are over its feet.
        val (x, y) = 700 - 34 - 6 - 60 - 6 - 30 to 660 - 12 - 30
        fun click() { hand.mousePress(InputEvent.BUTTON1_DOWN_MASK); hand.mouseRelease(InputEvent.BUTTON1_DOWN_MASK) }
        // On a busy machine what a press does, or what is drawn, comes later: it is waited for, and then a moment for one too many.
        suspend fun comes(what: () -> Boolean) { val end = System.currentTimeMillis() + 10_000; while (!what() && System.currentTimeMillis() < end) delay(20); delay(200) }
        hand.mouseMove(x, y)
        delay(300)
        val on = mutableListOf<Boolean>()
        val tell = withContext(WindowThread) {
            DeskTell(call, tells, at, { _ -> call.answers.map { TellAnswer(it.words) { pressed += it.words } } }, glass, where, null, Window.Type.POPUP, MutableStateFlow<BubblePictures?>(null), still = true, onOpen = { pressed += "open" }, onFirst = {})
        }
        val shows = launch(WindowThread) { tell.shows { if (it != on.lastOrNull()) on += it } }
        delay(150)
        click()
        delay(200)
        println("AT ONCE $pressed")
        delay(DeskTell.MEANT_MS)
        click()
        delay(200)
        println("WITHOUT MOVING $pressed")
        // No hand is quite still while it presses.
        hand.mouseMove(x + 3, y + 2)
        delay(100)
        click()
        delay(200)
        println("BARELY $pressed")
        // The computer is busy: a press from before the hand went on is taken only after that.
        launch(WindowThread) { Thread.sleep(900) }
        delay(100)
        click()
        delay(100)
        hand.mouseMove(x + 8, y + 5)
        delay(1_200)
        println("BUSY $pressed")
        hand.mouseMove(x + 8, y + 5)
        delay(100)
        click()
        comes { pressed.size >= 1 }
        println("THERE $pressed")
        hand.mouseMove(700, 660 - 67 - 13 - 20)
        delay(100)
        click()
        comes { pressed.size >= 2 }
        println("SAID $pressed")
        hand.mouseMove(300, 640)
        delay(300)
        click()
        delay(200)
        println("BESIDE $pressed")
        println("ON HAND $on")
        tells.value = null
        shows.join()
        withContext(WindowThread) { tell.close() }
        delay(200)
        println("GONE ${Window.getWindows().none { it.isDisplayable }}")
        // Of the next one there is more than there is room for: in the same place there is no yes to that.
        pressed.clear()
        val much = call.copy(key = "sess:photos", about = (1..60).joinToString("\n") { "rm -r old/$it" })
        tells.value = DeskTells(much, emptyList(), at)
        val cut = withContext(WindowThread) {
            DeskTell(
                much, tells, at, { whole -> (if (whole) much.answers.map { it.words } else listOf("Show me", "Later")).map { TellAnswer(it) { pressed += it } } }, glass, where, null, Window.Type.POPUP,
                MutableStateFlow<BubblePictures?>(null), still = true, onOpen = { pressed += "open" }, onFirst = {},
            )
        }
        launch(WindowThread) { cut.shows {} }
        delay(300)
        hand.mouseMove(x, y)
        delay(DeskTell.MEANT_MS + 200)
        hand.mouseMove(x + 12, y + 6)
        delay(100)
        click()
        comes { pressed.size >= 1 }
        println("TOO MUCH $pressed")
        // The paper it holds up, by its lower edge: what is told last is always in the same place, whoever that is.
        pressed.clear()
        val lines = listOf(call, DeskCall("chat:rome", "Trip to Rome", "Your answer is there", asks = false))
        val drawn = mutableListOf<Set<String>>()
        fun holds(all: List<DeskCall>) { tells.value = DeskTells(all.first(), all.drop(1), at, paper = all) }
        val low = 660 - 78 + 14 - 4 - 18
        hand.mouseMove(600, low)
        holds(lines)
        val paper = withContext(WindowThread) {
            DeskTell(
                call, tells, at, { _ -> (if (tells.value!!.paper.any { it.asks }) "Later" else "Got it").let { listOf(TellAnswer(it) { pressed += it }) } }, glass, where, null, Window.Type.POPUP, MutableStateFlow<BubblePictures?>(null), still = true,
                onOpen = { pressed += "open" }, onFirst = {}, onPick = { pressed += it }, onDrawn = { drawn += it },
            )
        }
        launch(WindowThread) { paper.shows {} }
        delay(200)
        click()
        delay(DeskTell.MEANT_MS)
        click()
        delay(200)
        println("PAPER AT ONCE $pressed")
        hand.mouseMove(612, low - 4)
        delay(200)
        click()
        comes { pressed.size >= 1 }
        println("PAPER THERE $pressed")
        // Something else is under that hand now.
        holds(lines + DeskCall("chat:oslo", "Trip to Oslo", "Your answer is there", asks = false))
        delay(200)
        click()
        delay(DeskTell.MEANT_MS)
        click()
        delay(200)
        println("PAPER CHANGED $pressed")
        hand.mouseMove(600, low)
        delay(200)
        click()
        comes { pressed.size >= 2 }
        println("PAPER AFTER THAT $pressed")
        hand.mouseMove(700 - 34 - 6 - 30, y)
        delay(200)
        click()
        comes { pressed.size >= 3 }
        println("PAPER LATER $pressed")
        // The question of the last one is read, and what is over that makes room for it.
        pressed.clear()
        fun asks(name: String, words: String, nth: Long) = DeskCall("sess:$name", "$name needs you", words, asks = true, name = name, nth = nth)
        val three = listOf(call, asks("photos", "Waiting for your answer", 2), asks("recipes", "Waiting for your answer", 3))
        holds(three)
        hand.mouseMove(600, low - 46)
        delay(DeskTell.MEANT_MS + 200)
        hand.mouseMove(612, low - 44)
        delay(200)
        click()
        delay(200)
        holds(three.dropLast(1) + asks("recipes", "Do you want to proceed? It takes the old pictures away and puts the new ones there, all of them", 3))
        delay(200)
        click()
        delay(200)
        println("PAPER GROWS $pressed")
        delay(DeskTell.MEANT_MS)
        hand.mouseMove(600, low - 46)
        delay(200)
        click()
        comes { pressed.size >= 2 }
        println("PAPER HAS GROWN $pressed")
        // Those who wait are answered somewhere else: there is nothing left to put off.
        pressed.clear()
        hand.mouseMove(700 - 34 - 6 - 30, y)
        delay(200)
        holds(listOf(lines[1], DeskCall("chat:oslo", "Trip to Oslo", "Your answer is there", asks = false)))
        delay(200)
        click()
        delay(200)
        println("PAPER WITH NEWS $pressed")
        delay(DeskTell.MEANT_MS)
        hand.mouseMove(700 - 34 - 6 - 20, y + 4)
        delay(200)
        click()
        comes { pressed.size >= 1 }
        println("PAPER READ $pressed")
        // Much more than there is room for.
        drawn.clear()
        holds(lines + List(9) { DeskCall("chat:$it", "Trip $it", "Your answer is there", asks = false) })
        comes { drawn.isNotEmpty() }
        println("PAPER ROOM ${drawn.map { it.size }}")
        exitProcess(0)
    }
}
