package com.silencelen.huginn.desktop.share

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The picked screen is pinned at Accept (and at "Share screen") by its device
 * id AND its bounds. A look that cannot find that same screen reads nothing:
 * never another screen. Fake devices, so it runs headless.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScreenPinTest {

    private fun pinned(pin: ScreenPin?, desk: FakeDesk) = PinnedGrabber(pin, desk, io = EmptyCoroutineContext)

    @Test
    fun `a look reads only the screen whose id and bounds both equal the pin`() = runTest {
        val a = FakeScreen("\\Display0", LEFT)
        val b = FakeScreen("\\Display1", RIGHT)
        val desk = FakeDesk(listOf(a, b))
        val g = pinned(ScreenPin.of(b), desk)
        assertNotNull(g.look())
        assertEquals(0 to 1, a.reads to b.reads)
        assertFalse(g.pinMissing)
        desk.devices = listOf(b, a) // the system lists its screens in another order now
        assertNotNull(g.look())
        assertEquals(0 to 2, a.reads to b.reads, "the pin follows the screen, not the system's order")
    }

    @Test
    fun `a pinned screen that is gone or changed is a pause, never another screen`() = runTest {
        val a = FakeScreen("\\Display0", LEFT)
        val b = FakeScreen("\\Display1", RIGHT)
        val desk = FakeDesk(listOf(a, b))
        val g = pinned(ScreenPin.of(b), desk)

        desk.devices = listOf(a) // unplugged
        assertNull(g.look())
        assertTrue(g.pinMissing)

        val sameIdElsewhere = FakeScreen("\\Display1", ScreenBox(-1920, 0, 1920, 1080))
        desk.devices = listOf(a, sameIdElsewhere) // the same id, other bounds: another monitor on that port
        assertNull(g.look())
        assertTrue(g.pinMissing)

        val otherIdSameBounds = FakeScreen("\\Display2", RIGHT)
        desk.devices = listOf(otherIdSameBounds, a) // another device where the picked one was
        assertNull(g.look())

        desk.devices = emptyList()
        assertNull(g.look())
        assertEquals(0, a.reads + sameIdElsewhere.reads + otherIdSameBounds.reads, "nothing else was ever read")

        desk.devices = listOf(a, b) // back
        assertNotNull(g.look())
        assertFalse(g.pinMissing)
        assertEquals(1, b.reads)
        assertEquals(0, a.reads)
    }

    @Test
    fun `no pin reads nothing at all`() = runTest {
        val a = FakeScreen("\\Display0", LEFT)
        val g = pinned(null, FakeDesk(listOf(a)))
        assertNull(g.look())
        assertTrue(g.pinMissing)
        assertEquals(0, a.reads)
    }

    @Test
    fun `chips name a screen by its place and size, never by the system's order`() {
        fun labels(vararg boxes: ScreenBox) = ScreenChoices.of(boxes.mapIndexed { i, b -> FakeScreen("d$i", b) }).map { it.label }
        assertEquals(listOf("Right · 1920×1080", "Left · 2560×1440"), labels(RIGHT, LEFT))
        assertEquals(
            listOf("Top · 2560×1440", "Bottom · 1920×1080"),
            labels(ScreenBox(0, 0, 2560, 1440), ScreenBox(320, 1440, 1920, 1080)),
        )
        assertEquals(
            listOf("Left · 1920×1080", "Middle · 1920×1080", "Right · 1920×1080"),
            labels(ScreenBox(0, 0, 1920, 1080), ScreenBox(1920, 0, 1920, 1080), ScreenBox(3840, 0, 1920, 1080)),
        )
        assertEquals(
            listOf("Top left · 1920×1080", "Top right · 1920×1080", "Bottom left · 1920×1080", "Bottom right · 1920×1080"),
            labels(ScreenBox(0, 0, 1920, 1080), ScreenBox(1920, 0, 1920, 1080), ScreenBox(0, 1080, 1920, 1080), ScreenBox(1920, 1080, 1920, 1080)),
        )
        // A screen to the left of the main one has a negative x: still "Left".
        assertEquals(listOf("Right · 2560×1440", "Left · 1920×1080"), labels(LEFT, ScreenBox(-1920, 200, 1920, 1080)))
        for (l in labels(RIGHT, LEFT)) assertFalse(Regex("Screen \\d|#\\d|Display").containsMatchIn(l), l)
    }

    @Test
    fun `a chip's pin is the screen as the chip showed it`() {
        val b = FakeScreen("\\Display1", RIGHT)
        val c = ScreenChoices.of(listOf(FakeScreen("\\Display0", LEFT), b))
        assertEquals(ScreenPin("\\Display1", RIGHT), c[1].pin)
        assertTrue(c[1].pin.matches(b))
        assertFalse(c[1].pin.matches(FakeScreen("\\Display1", LEFT)))
    }

    private class PinRig(scope: kotlinx.coroutines.test.TestScope, desk: FakeDesk, onApp: () -> String) {
        val calls = FakeCalls().apply { list = { listOf(share("live", client = ME), share("live", client = ME, sid = "own-1")) } }
        val shares = DesktopShares(
            scope = scope.backgroundScope,
            calls = calls,
            clientId = { ME },
            screens = desk,
            grabber = { pin -> PinnedGrabber(pin, desk, io = EmptyCoroutineContext) },
            refusal = { null },
            clock = { scope.testScheduler.currentTime },
            defaultScreen = { list -> list.indexOfFirst { it.id == onApp() }.takeIf { it >= 0 } },
            log = {},
        )
    }

    @Test
    fun `Accept pins the picked screen once, and a changed screen is never read`() = runTest {
        val a = FakeScreen("\\Display0", LEFT)
        val b = FakeScreen("\\Display1", RIGHT)
        val desk = FakeDesk(listOf(a, b))
        val rig = PinRig(this, desk) { "\\Display0" }
        rig.shares.onDigest(listOf(share("offered")))
        val picked = rig.shares.screenChoices().first { it.label.startsWith("Right") }.pin
        rig.shares.accept(SID, picked)
        advanceTimeBy(5_500); runCurrent()
        assertTrue(b.reads > 0, "the picked screen is read")
        assertEquals(0, a.reads, "the screen the app is on was not picked")

        // The picked monitor goes; the system now lists a different one second.
        val stranger = FakeScreen("\\Display2", ScreenBox(2560, 0, 2560, 1440))
        desk.devices = listOf(a, stranger)
        val readBefore = b.reads
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, a.reads + stranger.reads, "never another screen")
        assertEquals(readBefore, b.reads)
        assertTrue(SID in rig.shares.capturing.value, "a pause, not an end: the person may plug it back")
        assertTrue(rig.shares.captures.value.single().missing, "the bar says the picked screen is not available")

        desk.devices = listOf(a, b)
        advanceTimeBy(3_000); runCurrent()
        assertTrue(b.reads > readBefore, "back: read again")
        assertFalse(rig.shares.captures.value.single().missing)
    }

    @Test
    fun `Accept with no pick pins the screen the app is on, at the press`() = runTest {
        val a = FakeScreen("\\Display0", LEFT)
        val b = FakeScreen("\\Display1", RIGHT)
        val desk = FakeDesk(listOf(a, b))
        var appOn = "\\Display1"
        val rig = PinRig(this, desk) { appOn }
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        appOn = "\\Display0" // the window moves after the press
        advanceTimeBy(5_500); runCurrent()
        assertTrue(b.reads > 0)
        assertEquals(0, a.reads, "pinned once, at the press")
        assertEquals(ScreenPin.of(b), rig.shares.captures.value.single().pin)
    }

    @Test
    fun `Share screen pins the screen the app is on, at the tap`() = runTest {
        val a = FakeScreen("\\Display0", LEFT)
        val b = FakeScreen("\\Display1", RIGHT)
        val desk = FakeDesk(listOf(a, b))
        var appOn = "\\Display0"
        val rig = PinRig(this, desk) { appOn }
        rig.shares.onDigest(emptyList())
        rig.shares.startOwn("main")
        appOn = "\\Display1"
        advanceTimeBy(5_500); runCurrent()
        assertTrue(a.reads > 0)
        assertEquals(0, b.reads)
    }
}
