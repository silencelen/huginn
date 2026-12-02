package com.silencelen.huginn.share

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Share
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Screen sharing on the phone (CONTRACT.md, C3 attack list F1, F2, F7): two
 * consents before anything binds, every end path, and an older daemon.
 *
 * NOTE this module is on org.junit: (message, expected, actual).
 */
class PhoneSharesTest {

    private var rig: Rig? = null

    private fun rig(kind: String = "watch") = Rig(kind).also { rig = it }

    @After
    fun down() { rig?.close() }

    /** Accept on the card and Android's dialog, the capture running. */
    private fun live(r: Rig) {
        r.calls.listed = listOf(bound())
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        eventually(what = "frames") { r.calls.count("frame:s1") >= 1 }
    }

    // ---------------------------------------------------------------- F1

    @Test
    fun `the card's Accept only opens Android's dialog - no call, no service, nothing captured`() {
        val r = rig()
        r.shares.accept("s1")
        assertEquals(listOf("consent:s1"), r.host.events)
        stays(what = "a call or a projection before Android's dialog said yes") {
            r.calls.log.isEmpty() && r.host.projections.isEmpty()
        }
        assertTrue("the card stays while Android's dialog is up", r.shares.offers.value.any { it.id == "s1" })
    }

    @Test
    fun `cancelling Android's dialog leaves the card exactly as it was`() {
        val r = rig()
        r.shares.accept("s1")
        r.shares.refused("s1")
        stays(what = "a call after Android's dialog was cancelled") { r.calls.log.isEmpty() && r.host.projections.isEmpty() }
        assertEquals(listOf("s1"), r.shares.offers.value.map { it.id })
        assertTrue("the buttons are not held", r.shares.accepting.value.isEmpty())
        assertTrue("no line under the card", r.shares.notes.value.isEmpty())
        // Accept can be pressed again, and asks Android again.
        r.shares.accept("s1")
        assertEquals(listOf("consent:s1", "consent:s1"), r.host.events)
    }

    @Test
    fun `both consents - the service first, then the projection, then the accept, then the server confirms, then a look`() {
        val r = rig()
        live(r)
        assertEquals(listOf("consent:s1", "service:s1", "projection:s1"), r.host.events)
        val first = r.calls.log.take(2)
        assertEquals("the accept goes out after Android's yes, and the server confirms before any frame", listOf("accept:s1", "shares"), first)
        assertEquals(setOf("s1"), r.shares.capturing.value)
    }

    @Test
    fun `no projection from Android - no accept call, nothing binds`() {
        val r = rig()
        r.host.gives = false
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        stays(what = "an accept without a projection") { r.calls.count("accept") == 0 }
        assertTrue(r.shares.accepting.value.isEmpty())
    }

    @Test
    fun `a 409 on the accept ends the projection at once and captures nothing`() {
        val r = rig()
        r.calls.accept = { throw HuginnClient.HuginnException(409, "another device accepted it") }
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        eventually(what = "the projection ended") { r.projection().ended }
        stays(what = "a look or a stop after the 409") { r.projection().looks.get() == 0 && r.calls.count("stop") == 0 }
        assertTrue(r.shares.capturing.value.isEmpty())
    }

    @Test
    fun `an accept answered for another device ends the projection, nothing captured, no stop`() {
        val r = rig()
        r.calls.accept = { bound(it, to = "laptop-9") }
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        eventually(what = "the projection ended") { r.projection().ended }
        stays(what = "a look or a stop") { r.projection().looks.get() == 0 && r.calls.count("stop") == 0 }
    }

    @Test
    fun `the buttons hold while the accept is on its way, and a Decline meanwhile stops it and never arms`() {
        val r = rig()
        val gate = CompletableDeferred<Unit>()
        r.calls.accept = { bound(it) }
        r.calls.acceptGate = gate
        r.calls.listed = listOf(bound())
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        eventually(what = "the accept on its way") { r.calls.count("accept:s1") == 1 }
        assertEquals(setOf("s1"), r.shares.accepting.value)
        r.shares.decline("s1")
        gate.complete(Unit)
        eventually(what = "the stop of the share the Decline raced") { r.calls.count("stop:s1") == 1 }
        eventually(what = "the projection ended") { r.projection().ended }
        stays(what = "a look after the Decline") { r.projection().looks.get() == 0 && r.calls.count("frame") == 0 }
        assertEquals("a Decline that raced the accept is not a decline call", 0, r.calls.count("decline"))
    }

    @Test
    fun `a digest that says the share ended while the accept was on its way never arms, and stops nothing`() {
        val r = rig()
        val gate = CompletableDeferred<Unit>()
        r.calls.acceptGate = gate
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        eventually(what = "the accept on its way") { r.calls.count("accept:s1") == 1 }
        r.shares.onDigest(emptyList())
        gate.complete(Unit)
        eventually(what = "the projection ended") { r.projection().ended }
        stays(what = "a look or a stop") { r.projection().looks.get() == 0 && r.calls.count("stop") == 0 }
    }

    @Test
    fun `the first look waits for the server - a share it does not confirm is never looked at`() {
        val r = rig()
        r.calls.listed = listOf(bound(state = "ended"))
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        eventually(what = "the projection ended") { r.projection().ended }
        assertEquals(0, r.projection().looks.get())
        assertEquals(0, r.calls.count("stop"))
    }

    @Test
    fun `one capture at a time - a second card's Accept while sharing opens no dialog`() {
        val r = rig()
        live(r)
        r.shares.onDigest(listOf(bound(), offered("s2")))
        r.shares.accept("s2")
        assertFalse(r.host.events.contains("consent:s2"))
        assertTrue(r.shares.notes.value.containsKey("s2"))
    }

    // ---------------------------------------------------------------- F2

    @Test
    fun `the person's Stop (notification or banner) ends the capture at once and POSTs stop`() {
        val r = rig()
        live(r)
        r.shares.stop("s1")
        assertTrue("the projection ends with the press", r.projection().ended)
        eventually(what = "the stop") { r.calls.count("stop:s1") == 1 }
        // A look already past its gate at the instant of the press may finish; nothing starts after it.
        Thread.sleep(50)
        val frames = r.calls.count("frame")
        val looked = r.projection().lookedAfterEnd.get()
        stays(what = "a frame or a look after Stop") { r.calls.count("frame") == frames && r.projection().lookedAfterEnd.get() == looked }
        assertTrue(r.shares.capturing.value.isEmpty())
    }

    @Test
    fun `Android's own Stop sharing is the person's Stop - asked again until it lands`() {
        val r = rig()
        live(r)
        r.calls.stopFailures.set(2)
        r.host.onStops.getValue("s1").invoke()
        eventually(what = "three stop calls, the third lands") { r.calls.count("stop:s1") == 3 }
        stays(what = "a fourth stop") { r.calls.count("stop:s1") == 3 }
        assertTrue(r.projection().ended)
    }

    @Test
    fun `a 404 on the person's Stop has landed - not asked again`() {
        val r = rig()
        live(r)
        r.calls.stopCode = 404
        r.calls.stopFailures.set(5)
        r.shares.stop("s1")
        eventually(what = "the stop") { r.calls.count("stop:s1") == 1 }
        stays(what = "a second stop after a 404") { r.calls.count("stop:s1") == 1 }
    }

    @Test
    fun `the person's Stop of another device's share is asked too, until it lands`() {
        val r = rig()
        r.shares.onDigest(listOf(bound(to = "laptop-9", state = "live")))
        r.calls.stopFailures.set(1)
        r.shares.stop("s1")
        eventually(what = "the stop asked again") { r.calls.count("stop:s1") == 2 }
    }

    @Test
    fun `the share ending on the server or on another client ends the capture, with no stop call`() {
        val r = rig()
        live(r)
        r.calls.listed = listOf(bound(state = "ended"))
        r.shares.onDigest(emptyList())
        eventually(what = "the projection ended") { r.projection().ended }
        stays(what = "a stop for a share that ended elsewhere") { r.calls.count("stop") == 0 }
    }

    @Test
    fun `another client winning ends the capture at once, with no stop call`() {
        val r = rig()
        live(r)
        r.shares.onDigest(listOf(bound(to = "laptop-9", state = "live")))
        eventually(what = "the projection ended") { r.projection().ended }
        stays(what = "a stop of another device's share") { r.calls.count("stop") == 0 }
    }

    @Test
    fun `a screenshot is one frame, then the phone ends its own capture and never calls stop`() {
        val r = rig(kind = "screenshot")
        r.calls.listed = listOf(bound(kind = "screenshot"))
        r.calls.accept = { bound(it, kind = "screenshot") }
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        eventually(what = "the projection ended after the shot") { r.projection().ended }
        assertEquals(1, r.calls.count("frame:s1"))
        // Android's onStop after the phone's own end is not the person's Stop.
        r.host.onStops.getValue("s1").invoke()
        stays(what = "a stop for a screenshot") { r.calls.count("stop") == 0 }
    }

    @Test
    fun `a capture that cannot go on stops its share once`() {
        val r = rig()
        live(r)
        r.projection().broken = true
        eventually(what = "the stop of a dead capture") { r.calls.count("stop:s1") == 1 }
        eventually(what = "the projection ended") { r.projection().ended }
        stays(what = "a second stop") { r.calls.count("stop:s1") == 1 }
    }

    @Test
    fun `Android ending the projection while the accept is on its way - stopped once it binds here, never armed`() {
        val r = rig()
        val gate = CompletableDeferred<Unit>()
        r.calls.acceptGate = gate
        r.calls.listed = listOf(bound())
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        eventually(what = "the accept on its way") { r.calls.count("accept:s1") == 1 }
        r.host.onStops.getValue("s1").invoke()
        assertEquals("no stop before the share is bound here", 0, r.calls.count("stop"))
        gate.complete(Unit)
        eventually(what = "the stop once bound here") { r.calls.count("stop:s1") == 1 }
        stays(what = "a look") { r.projection().looks.get() == 0 }
    }

    @Test
    fun `the service going away ends every capture here and stops only the shares captured here`() {
        val r = rig()
        live(r)
        r.shares.onDigest(listOf(bound(), bound("s9", to = "laptop-9", state = "live")))
        r.shares.endHere("the capture service ended")
        assertTrue(r.projection().ended)
        eventually(what = "the stop") { r.calls.count("stop:s1") == 1 }
        stays(what = "a stop of another device's share") { r.calls.count("stop:s9") == 0 }
        // Not a quit: a later Accept still works.
        r.shares.onDigest(listOf(offered("s2")))
        r.shares.accept("s2")
        assertTrue(r.host.events.contains("consent:s2"))
    }

    @Test
    fun `after a crash the first digest stops live shares bound to this phone that it does not capture, once`() {
        val r = Rig().also { rig = it }
        val fresh = PhoneShares(r.scope, r.calls, r.host, { ME }, watchLive = { true }, ladder = { 20L })
        fresh.onDigest(listOf(bound("a", state = "live"), bound("b", to = "laptop-9", state = "live"), offered("c")))
        eventually(what = "the stop of the orphan") { r.calls.count("stop:a") == 1 }
        fresh.onDigest(listOf(bound("a", state = "live")))
        stays(what = "a second reconcile, or a stop of another device's share") {
            r.calls.count("stop:a") == 1 && r.calls.count("stop:b") == 0 && r.calls.count("stop:c") == 0
        }
        assertTrue("never resumed", r.host.events.isEmpty())
    }

    // ---------------------------------------------------------------- F7

    @Test
    fun `an older daemon (no shares in the digest) - no card, no banner, nothing asked`() {
        val r = Rig().also { rig = it }
        val old = PhoneShares(r.scope, r.calls, r.host, { ME }, watchLive = { true })
        old.onDigest(null)
        assertFalse(old.supported.value)
        assertTrue(old.offers.value.isEmpty() && old.banners.value.isEmpty())
        old.startOwn("build")
        stays(what = "a call to an older daemon") { r.calls.log.isEmpty() && r.host.events.isEmpty() }
    }

    @Test
    fun `the banner lists a live share of any client, and the capture here even before a digest lists it`() {
        val r = rig()
        live(r)
        assertEquals(listOf("s1"), r.shares.banners.value.map(Share::id))
    }
}
