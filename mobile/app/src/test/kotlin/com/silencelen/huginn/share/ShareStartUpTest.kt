package com.silencelen.huginn.share

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * C3 fix round 2, item 3: a process start's share reconcile must not run on a
 * process-wide scope with whichever Application came first. A Robolectric test
 * makes a new Application for every test, and HuginnApplication.onCreate starts
 * the reconcile: on ShareRuntime's static scope, with the PhoneShares cached
 * from an earlier test's Application, one test's start-up would run into the
 * next, and the outcome would depend on their order.
 *
 * The start-up is injectable now: [ShareStartUp] takes its scope, its shares and
 * its link from the caller (the app passes ShareRuntime's, a test its own), and
 * HuginnApplication's start-up is one open function a test's Application
 * overrides.
 */
class ShareStartUpTest {
    private val scopes = mutableListOf<CoroutineScope>()

    @After fun done() = scopes.forEach { it.cancel() }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }

    private fun shares(scope: CoroutineScope, calls: FakeCalls) =
        PhoneShares(scope, calls, FakeHost(), { ME }, watchLive = { true }, log = {}, ladder = { 20L })

    @Test
    fun `a start-up runs on the scope and with the shares it is given`() {
        val scope = scope()
        val calls = FakeCalls().apply { listed = listOf(bound("a", state = "live")) }
        val s = shares(scope, calls)
        runBlocking { ShareStartUp.run(scope, shares = { s }, link = { true }, log = {}).join() }
        assertEquals("one GET /v1/shares", 1, calls.count("shares"))
        eventually(what = "the stop of the orphan") { calls.count("stop:a") == 1 }
    }

    @Test
    fun `not paired - no GET at all`() {
        val scope = scope()
        val calls = FakeCalls().apply { listed = listOf(bound("a", state = "live")) }
        val s = shares(scope, calls)
        runBlocking { ShareStartUp.run(scope, shares = { s }, link = { false }, log = {}).join() }
        stays(what = "a call without a daemon to ask") { calls.log.isEmpty() }
    }

    @Test
    fun `a failing start-up is logged and ends there`() {
        val scope = scope()
        val lines = mutableListOf<String>()
        runBlocking { ShareStartUp.run(scope, shares = { error("no settings") }, link = { true }, log = { lines += it }).join() }
        assertEquals(listOf("[huginn] share start-up: no settings"), lines)
    }

    @Test
    fun `two start-ups in one process share nothing, in either order`() {
        // Two tests' worth: the first test's scope ends with that test.
        for (firstGoesFirst in listOf(true, false)) {
            val one = scope()
            val two = scope()
            val calls1 = FakeCalls().apply { listed = listOf(bound("a", state = "live")) }
            val calls2 = FakeCalls().apply { listed = listOf(bound("b", state = "live")) }
            val s1 = shares(one, calls1)
            val s2 = shares(two, calls2)
            val runs = listOf({ ShareStartUp.run(one, { s1 }, { true }, {}) }, { ShareStartUp.run(two, { s2 }, { true }, {}) })
            runBlocking { (if (firstGoesFirst) runs else runs.reversed()).forEach { it().join() } }
            eventually(what = "each start-up's own stop") { calls1.count("stop:a") == 1 && calls2.count("stop:b") == 1 }
            stays(what = "a call of one start-up reaching the other's daemon") {
                calls1.log.none { it.endsWith(":b") } && calls2.log.none { it.endsWith(":a") }
            }
        }
    }

    @Test
    fun `a start-up on a scope that has ended does nothing, then or later`() {
        val ended = scope().also { it.cancel() }
        val calls = FakeCalls().apply { listed = listOf(bound("a", state = "live")) }
        val s = shares(scope(), calls)
        runBlocking { ShareStartUp.run(ended, { s }, { true }, {}).join() }
        stays(what = "a call from an ended test's start-up") { calls.log.isEmpty() }
    }

    @Test
    fun `the app's start-up is one open function, and the runtime's goes through ShareStartUp`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("cannot find the gradle root from ${File("").absolutePath}")
        fun code(rel: String) = File(root, rel).readText().replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""//[^\n]*"""), "")
        val app = code("app/src/main/kotlin/com/silencelen/huginn/HuginnApplication.kt")
        assertTrue("HuginnApplication is not open", Regex("""\bopen class HuginnApplication\b""").containsMatchIn(app))
        assertTrue("its start-up is not an open function", Regex("""protected open fun startUp\(\)""").containsMatchIn(app))
        val r = code("app/src/main/kotlin/com/silencelen/huginn/share/ShareRuntime.kt")
        assertTrue("ShareRuntime.startUp does not go through ShareStartUp", Regex("""fun startUp\([\s\S]*?ShareStartUp\.run\(""").containsMatchIn(r))
    }
}
