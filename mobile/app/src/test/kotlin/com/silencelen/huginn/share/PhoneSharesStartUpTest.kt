package com.silencelen.huginn.share

import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareCalls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * R6: after a background restart (a push or the alert service starts the
 * process; the app is not on screen, so no share digest comes) a share this
 * phone was capturing when its last process died must not stay live. Every
 * process start runs the start-up reconcile with ONE GET /v1/shares, not only on
 * the share stream's first digest. Whichever comes first does it, once.
 */
class PhoneSharesStartUpTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun done() = scope.cancel()

    private fun fresh(calls: ShareCalls, host: FakeHost = FakeHost()) =
        PhoneShares(scope, calls, host, { ME }, watchLive = { true }, log = {}, ladder = { 20L })

    @Test
    fun `a process start stops a live share bound here with one GET, with no digest`() {
        val calls = FakeCalls().apply {
            listed = listOf(bound("a", state = "live"), bound("b", to = "laptop-9", state = "live"), offered("c"), bound("d", state = "ended"))
        }
        val host = FakeHost()
        val shares = fresh(calls, host)
        runBlocking { shares.reconcileAtStart() }
        assertEquals("one GET /v1/shares", 1, calls.count("shares"))
        eventually(what = "the stop of the orphan") { calls.count("stop:a") == 1 }
        stays(what = "a stop of another device's, an offered or an ended share") {
            calls.count("stop:b") == 0 && calls.count("stop:c") == 0 && calls.count("stop:d") == 0
        }
        assertTrue("never resumed", host.events.isEmpty())
    }

    @Test
    fun `the first digest after it does not reconcile again`() {
        val calls = FakeCalls().apply { listed = listOf(bound("a", state = "live")) }
        val shares = fresh(calls)
        runBlocking { shares.reconcileAtStart() }
        eventually(what = "the stop") { calls.count("stop:a") == 1 }
        shares.onDigest(listOf(bound("a", state = "live")))
        runBlocking { shares.reconcileAtStart() }
        stays(what = "a second reconcile") { calls.count("stop:a") == 1 && calls.count("shares") == 1 }
    }

    @Test
    fun `a digest first - the start-up GET then asks nothing`() {
        val calls = FakeCalls().apply { listed = listOf(bound("a", state = "live")) }
        val shares = fresh(calls)
        shares.onDigest(listOf(bound("a", state = "live")))
        eventually(what = "the stop") { calls.count("stop:a") == 1 }
        runBlocking { shares.reconcileAtStart() }
        stays(what = "a GET or a second stop") { calls.count("shares") == 0 && calls.count("stop:a") == 1 }
    }

    @Test
    fun `a GET with no answer leaves the reconcile to the first digest`() {
        val base = FakeCalls()
        val calls = object : ShareCalls by base {
            override suspend fun shares(): List<Share> { base.log += "shares"; throw IOException("no route") }
        }
        val shares = fresh(calls)
        runBlocking { shares.reconcileAtStart() }
        stays(what = "a stop without an answer") { base.count("stop") == 0 }
        shares.onDigest(listOf(bound("a", state = "live")))
        eventually(what = "the digest's reconcile") { base.count("stop:a") == 1 }
    }
}
