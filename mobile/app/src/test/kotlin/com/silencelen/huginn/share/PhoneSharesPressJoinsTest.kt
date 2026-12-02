package com.silencelen.huginn.share

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareCalls
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * Checker (C3, F2). A stop this phone ORIGINATES (the start-up reconcile after a
 * crash, a capture that cannot go on, the capture service going away) is on its
 * way; the person sees the banner or the notification and presses Stop meanwhile,
 * and the call they joined fails (a flaky link). C2-fix4: the person's Stop is
 * asked again until it lands. The phone has no Quit to ask it again: the person's
 * ladder takes over at once.
 */
class PhoneSharesPressJoinsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun done() = scope.cancel()

    /** appd whose FIRST stop call waits for [firstFails] and then fails; every later one lands. */
    private fun calls(firstFails: CompletableDeferred<Unit>, n: AtomicInteger, base: FakeCalls = FakeCalls()): ShareCalls =
        object : ShareCalls by base {
            override suspend fun stopShare(id: String): Share {
                if (n.incrementAndGet() == 1) {
                    firstFails.await()
                    throw HuginnClient.HuginnException(500, "no answer")
                }
                return Share(id = id, state = "ended")
            }
        }

    @Test
    fun `the banner's Stop pressed while the reconcile's stop is on its way still lands`() {
        val firstFails = CompletableDeferred<Unit>()
        val n = AtomicInteger()
        val shares = PhoneShares(scope, calls(firstFails, n), FakeHost(), clientId = { ME }, log = {}, ladder = { 20L })
        shares.onDigest(listOf(bound("s1", state = "live")))
        eventually(what = "the reconcile's stop") { n.get() == 1 }
        shares.stop("s1")
        firstFails.complete(Unit)
        eventually(2_000, "the person's Stop asked again after the call it joined failed") { n.get() >= 2 }
        stays(what = "a stop after one landed") { n.get() == 2 }
    }

    @Test
    fun `the notification's Stop pressed while a dead capture's stop is on its way still lands`() {
        val firstFails = CompletableDeferred<Unit>()
        val n = AtomicInteger()
        val base = FakeCalls().apply { listed = listOf(bound()) }
        val host = FakeHost()
        val shares = PhoneShares(
            scope, calls(firstFails, n, base), host, clientId = { ME }, watchLive = { true }, log = {},
            lookMs = 10, gapMs = 30, ladder = { 20L },
        )
        shares.onDigest(listOf(offered()))
        shares.accept("s1")
        shares.consented("s1", Grant(-1, null))
        eventually(what = "the first look") { (host.projections["s1"]?.looks?.get() ?: 0) >= 1 }
        host.projections.getValue("s1").broken = true
        eventually(what = "the dead capture's stop") { n.get() == 1 }
        shares.stop("s1")
        firstFails.complete(Unit)
        eventually(2_000, "the person's Stop asked again after the call it joined failed") { n.get() >= 2 }
        stays(what = "a stop after one landed") { n.get() == 2 }
    }

    @Test
    fun `a Stop pressed while the service-gone stop is on its way still lands`() {
        val firstFails = CompletableDeferred<Unit>()
        val n = AtomicInteger()
        val base = FakeCalls().apply { listed = listOf(bound()) }
        val host = FakeHost()
        val shares = PhoneShares(
            scope, calls(firstFails, n, base), host, clientId = { ME }, watchLive = { true }, log = {},
            lookMs = 10, gapMs = 30, ladder = { 20L },
        )
        shares.onDigest(listOf(offered()))
        shares.accept("s1")
        shares.consented("s1", Grant(-1, null))
        eventually(what = "the first look") { (host.projections["s1"]?.looks?.get() ?: 0) >= 1 }
        shares.endHere("the capture service was stopped")
        eventually(what = "the service-gone stop") { n.get() == 1 }
        shares.onDigest(listOf(bound("s1", state = "live")))
        shares.stop("s1")
        firstFails.complete(Unit)
        eventually(2_000, "the person's Stop asked again after the call it joined failed") { n.get() >= 2 }
    }
}
