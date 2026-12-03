package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.FrameSend
import com.silencelen.huginn.data.ScreenGrabber
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The share bar (always on top, its own window) and the app's own tray: a Stop
 * in view for the whole time this computer captures, whatever the main window
 * does. The window is drawn from [ShareBarModel]; the model and its input
 * ([DesktopShares.captures]) are what is tested here, with no real window.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShareBarTest {

    private val main = Captured("1", "main", ScreenPin("\\Display1", RIGHT))
    private val build = Captured("2", "build", ScreenPin("\\Display0", LEFT))

    @Test
    fun `the bar shows exactly while this computer captures, one row per share`() {
        assertFalse(ShareBarModel.visible(emptyList()))
        assertEquals(emptyList(), ShareBarModel.rows(emptyList()))
        assertTrue(ShareBarModel.visible(listOf(main, build)))
        val rows = ShareBarModel.rows(listOf(main, build))
        assertEquals(listOf("1", "2"), rows.map { it.id })
        assertEquals(listOf("Sharing your screen with main", "Sharing your screen with build"), rows.map { it.line })
        assertEquals(ShareBarModel.WIDTH to 2 * ShareBarModel.ROW_HEIGHT + 2 * ShareBarModel.PAD, ShareBarModel.size(rows.size))
    }

    @Test
    fun `a row whose picked screen is gone says so, until it is back`() {
        val gone = main.copy(missing = true)
        assertEquals("The screen you picked to share with main is not available", ShareBarModel.rows(listOf(gone)).single().line)
        assertTrue(ShareBarModel.visible(listOf(gone)), "the Stop stays in view during the pause")
        assertEquals("Sharing your screen with main", ShareBarModel.rows(listOf(gone.copy(missing = false))).single().line)
    }

    @Test
    fun `a session's name is shown as plain words`() {
        val odd = Captured("3", "a\u202Eb\nc\u0007", null)
        assertEquals("Sharing your screen with ab c", ShareBarModel.rows(listOf(odd)).single().line)
        assertEquals("Stop sharing with ab c", ShareBarModel.trayStops(listOf(odd)).single().label)
    }

    @Test
    fun `the bar sits at the top centre of the pinned screen`() {
        val w = ShareBarModel.WIDTH
        assertEquals(RIGHT.x + (RIGHT.width - w) / 2 to RIGHT.y, ShareBarModel.place(listOf(main), listOf(LEFT, RIGHT)))
        assertEquals(LEFT.x + (LEFT.width - w) / 2 to LEFT.y, ShareBarModel.place(listOf(build, main), listOf(LEFT, RIGHT)))
    }

    @Test
    fun `with the pinned screen gone the bar goes where a screen is, so its Stop stays in view`() {
        val w = ShareBarModel.WIDTH
        assertEquals(LEFT.x + (LEFT.width - w) / 2 to LEFT.y, ShareBarModel.place(listOf(main.copy(missing = true)), listOf(LEFT)))
        assertEquals(LEFT.x + (LEFT.width - w) / 2 to LEFT.y, ShareBarModel.place(listOf(Captured("9", "x", null, missing = true)), listOf(LEFT)))
        assertEquals(0 to 0, ShareBarModel.place(listOf(main), emptyList()))
    }

    @Test
    fun `the app's own tray says sharing is on and carries a Stop per captured share, first`() {
        assertEquals("Huginn — idle", ShareBarModel.trayTooltip(emptyList(), "Huginn — idle"))
        val tip = ShareBarModel.trayTooltip(listOf(main, build), "Huginn — idle")
        assertTrue(tip.startsWith("Sharing your screen with main"), tip)
        assertTrue("build" in tip && tip.endsWith("Huginn — idle"), tip)
        assertEquals(listOf("Stop sharing with main", "Stop sharing with build"), ShareBarModel.trayStops(listOf(main, build)).map { it.label })
        assertEquals(listOf("1", "2"), ShareBarModel.trayStops(listOf(main, build)).map { it.id })
        assertEquals(emptyList(), ShareBarModel.trayStops(emptyList()))
    }

    @Test
    fun `the bar's window never takes focus, stays on top, has no close and no colour of its own`() {
        val src = File("src/main/kotlin/com/silencelen/huginn/desktop/share/ShareBar.kt").readText()
        for (must in listOf("focusableWindowState = false", "isAutoRequestFocus = false", "isAlwaysOnTop = true", "isUndecorated = true", "isResizable = false", "DO_NOTHING_ON_CLOSE")) {
            assertTrue(must in src, "ShareBar.kt lacks $must")
        }
        assertFalse(Regex("Color\\(0x|Color\\.(Red|Blue|Green|Yellow|White|Black)").containsMatchIn(src), "the bar takes the theme's colours only")
        assertTrue("SharingBanner(" in src, "each row is the app's own banner, with its Stop")
        val tray = File("src/main/kotlin/com/silencelen/huginn/desktop/Main.kt").readText()
        assertTrue("ShareBarWindow(" in tray, "the bar is composed by the application, beside the main window")
        assertTrue("ShareBarModel.trayStops(" in tray && "ShareBarModel.trayTooltip(" in tray, "the app's own tray carries the share")
    }

    // ------------------------------------------------- the bar's input, from arm to end

    private class Rig(scope: TestScope, val calls: FakeCalls = FakeCalls()) {
        val counter = CountingGrabber()
        val shares = DesktopShares(
            scope = scope.backgroundScope,
            calls = calls,
            clientId = { ME },
            screens = FakeDesk(listOf(FakeScreen("\\Display0", LEFT))),
            grabber = { counter.grabber() },
            refusal = { null },
            clock = { scope.testScheduler.currentTime },
            log = {},
        )
        fun ids() = shares.captures.value.map { it.id }
    }

    @Test
    fun `the bar's rows run from the moment a capture is armed to its end`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val rig = Rig(this, FakeCalls().apply {
            acceptAnswer = { answer.await(); share("accepted", client = ME) }
            list = { listOf(share("live", client = ME)) }
        })
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        runCurrent()
        assertEquals(emptyList(), rig.ids(), "the Accept is on its way: nothing is armed")
        answer.complete(Unit)
        runCurrent()
        assertEquals(listOf(SID), rig.ids(), "armed: the bar is up before the first look")
        assertEquals("main", rig.shares.captures.value.single().session)
        advanceTimeBy(10_000); runCurrent()
        assertTrue(rig.counter.looks > 0)
        assertEquals(listOf(SID), rig.ids())
        rig.shares.stop(SID)
        assertEquals(emptyList(), rig.ids(), "Stop takes the row down at once")
    }

    @Test
    fun `the row goes when the capture ends any other way`() = runTest {
        // The share ends elsewhere.
        val a = Rig(this, FakeCalls().apply { list = { listOf(share("live", client = ME)) } })
        a.shares.onDigest(listOf(share("offered")))
        a.shares.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        assertEquals(listOf(SID), a.ids())
        a.calls.list = { listOf(share("ended", client = ME)) }
        a.shares.onDigest(emptyList())
        advanceTimeBy(3_000); runCurrent()
        assertEquals(emptyList(), a.ids())

        // A screenshot's one frame.
        val b = Rig(this, FakeCalls().apply {
            acceptAnswer = { share("accepted", client = ME, kind = "screenshot") }
            list = { listOf(share("live", client = ME, kind = "screenshot")) }
        })
        b.shares.onDigest(listOf(share("offered", kind = "screenshot")))
        b.shares.accept(SID)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(1, b.calls.frames.size)
        assertEquals(emptyList(), b.ids())

        // The server refuses frames from here.
        val c = Rig(this, FakeCalls().apply { list = { listOf(share("live", client = ME)) }; frameAnswer = { FrameSend.Refused } })
        c.shares.onDigest(listOf(share("offered")))
        c.shares.accept(SID)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(emptyList(), c.ids())
    }

    @Test
    fun `a share captured by another device, or only claimed for this id, never shows on this bar`() = runTest {
        val rig = Rig(this)
        rig.shares.onDigest(listOf(share("live", client = "phone-9")))
        rig.shares.onDigest(listOf(share("live", client = ME)))
        advanceTimeBy(10_000); runCurrent()
        assertEquals(emptyList(), rig.ids())
        assertEquals(0, rig.counter.looks)
    }

    @Test
    fun `a capture that throws leaves the bar`() = runTest {
        val calls = FakeCalls().apply { list = { listOf(share("live", client = ME)) } }
        val shares = DesktopShares(
            scope = backgroundScope,
            calls = calls,
            clientId = { ME },
            screens = FakeDesk(listOf(FakeScreen("\\Display0", LEFT))),
            grabber = { ScreenGrabber { throw IllegalStateException("the screen could not be read") } },
            refusal = { null },
            clock = { testScheduler.currentTime },
            log = {},
        )
        shares.onDigest(listOf(share("offered")))
        shares.accept(SID)
        advanceTimeBy(5_000); runCurrent()
        assertEquals(emptyList(), shares.captures.value)
        assertEquals(listOf(SID), calls.stopped, "one stop: the capture could not go on")
    }

    @Test
    fun `the bar is slimmer, and its Stop stays a click target`() {
        // Was 52 dp a row and 4 dp padding (60 dp for one share).
        assertTrue(ShareBarModel.ROW_HEIGHT <= 36, "row ${ShareBarModel.ROW_HEIGHT}")
        assertTrue(ShareBarModel.size(1).second <= 42, "bar ${ShareBarModel.size(1).second}")
        assertTrue(ShareBarModel.STOP_HEIGHT >= 28, "Stop ${ShareBarModel.STOP_HEIGHT}")
        assertTrue(ShareBarModel.STOP_HEIGHT <= ShareBarModel.ROW_HEIGHT)
    }
}
