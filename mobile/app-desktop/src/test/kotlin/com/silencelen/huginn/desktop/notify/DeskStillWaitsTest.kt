package com.silencelen.huginn.desktop.notify

import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.PromptOption
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.core.CoreDevice
import com.silencelen.huginn.ui.DeskCalls
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Whoever still waits is told of by somebody, with what they ask now, whatever comes in between. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskStillWaitsTest {
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }
    private fun asks(q: String, print: String, vararg o: String) = PanePrompt(q, o.mapIndexed { n, it -> PromptOption(n + 1, it) }, fingerprint = print)

    /** A way of notifying that can be broken, and what is on the screen by it. */
    private class Way(override val name: String, override val byTray: Boolean = false, override val supportsActions: Boolean = false) : Notifier {
        var bad = false
        var broken = false
        val up = linkedMapOf<String, NotifyRequest>()
        val heard = mutableListOf<String>()
        override val healthy get() = !broken
        override fun post(request: NotifyRequest) { if (bad) { broken = true; return }; up[request.key] = request; heard += request.key }
        override fun withdraw(key: String) { up -= key }
    }

    /** The core, as watch.go has it: what it leaves to the app, lets go of, and puts up. */
    private class Core {
        var tells = false
        var left = linkedSetOf<String>()
        val up = linkedSetOf<String>()
        fun asks(key: String) { if (tells) left += key else up += key }
        fun hears(on: Boolean, lost: Boolean) { if (tells && lost) up += left; tells = on; if (!on) left.clear() }
    }

    @Test
    fun `whoever waits as the app's way of notifying turns out broken is told of by somebody`() = runTest {
        // Main's wiring, with the core's tray there: a toast that fails, and behind it a balloon that needs an icon there is none of.
        val toast = Way("toast"); val balloon = Way("balloon", byTray = true)
        val both = FallbackNotifier(toast, balloon)
        val dir = Files.createTempDirectory("still-waits").toFile()
        val device = CoreDevice(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), DesktopSettings(File(dir, "settings.json"))) { null }
        val core = Core()
        val able = flow { while (true) { emit(both.canDeliver() && !both.through.byTray); delay(5_000) } }
        backgroundScope.launch { device.followTells(MutableStateFlow(true), able, MutableStateFlow(true)) { on, lost -> delay(5); core.hears(on, lost); on } }
        val telling = MutableStateFlow<Boolean?>(true)
        val calls = DeskCalls { testScheduler.currentTime }
        val desk = DeskNotifier(both, calls, device.tells, telling, ActivationNonces(now = { testScheduler.currentTime }), beside = { it.run() })
        backgroundScope.launch { desk.live() }
        pass(1_000)
        assertEquals(true to true, device.tells.value to core.tells)
        for (who in listOf("a", "b")) {
            core.asks("sess:$who")
            desk.post(NotifyRequest("sess:$who", "$who needs you", "Shall I?", urgent = true, NavTarget(TargetKind.SESSIONS, who)))
        }
        pass(60_000)
        // The buddy goes on a trip, and Windows does not take a toast.
        toast.bad = true
        telling.value = false
        pass(60 * 60_000)
        dir.deleteRecursively()
        assertEquals(setOf("sess:a", "sess:b") to setOf<String>(), core.up.toSet() to toast.up.keys.toSet())
    }

    @Test
    fun `an answer from an ordinary notification that never got there is told of again`() = runTest {
        // The buddy stands in, but is on a trip: there is one ordinary notification, with buttons.
        val toast = Way("toast", supportsActions = true)
        val calls = DeskCalls { testScheduler.currentTime }
        val nonces = ActivationNonces(now = { testScheduler.currentTime })
        val desk = DeskNotifier(toast, calls, MutableStateFlow(true), MutableStateFlow(false), nonces, beside = { it.run() })
        backgroundScope.launch { desk.live() }
        val router = NotifyRouter(backgroundScope, { desk }, { asks("Shall I?", "p", "Yes", "No") }, { true }, { null }, nonces, { testScheduler.currentTime })
        router.onDigest(Watch(hash = "1", sessions = mapOf("x" to "running")))
        router.onDigest(Watch(hash = "2", sessions = mapOf("x" to "attention")))
        pass(5_000)
        val it = toast.up.getValue("sess:x")
        assertEquals(2, it.options.size)
        // A press on "Yes": Windows takes the toast away with that, and the answer does not get through.
        assertEquals<ActivationStep>(ActivationStep.Answer("x", 1, "p"), Activations.resolve(Activations.answerUrl("x", 1, it.fingerprint!!, it.nonce!!), nonces))
        toast.up.clear()
        desk.pressed("sess:x", it.fingerprint!!)
        router.answered("x")
        pass(60 * 60_000)
        assertEquals(setOf("sess:x"), toast.up.keys, "it still waits, and nothing is on the screen")
        // Of a question that has been followed by another one there is nothing to forget.
        toast.heard.clear()
        desk.pressed("sess:x", "another")
        pass(60_000)
        assertEquals(setOf("sess:x") to listOf<String>(), toast.up.keys.toSet() to toast.heard.toList())
    }

    @Test
    fun `what an answer means is shown with it, or it is no answer to press`() = runTest {
        val toast = Way("toast", supportsActions = true)
        val calls = DeskCalls { testScheduler.currentTime }
        val nonces = ActivationNonces(now = { testScheduler.currentTime })
        val desk = DeskNotifier(toast, calls, MutableStateFlow(true), MutableStateFlow(true), nonces, beside = { it.run() })
        val said = PanePrompt("How shall I go on?", listOf(PromptOption(1, "Clean", description = "Deletes the old backups first"), PromptOption(2, "Keep", description = "Leaves them")), fingerprint = "p", source = "hook")
        val router = NotifyRouter(backgroundScope, { desk }, { said }, { true }, { null }, nonces, { testScheduler.currentTime })
        router.onDigest(Watch(hash = "1", sessions = mapOf("x" to "running")))
        router.onDigest(Watch(hash = "2", sessions = mapOf("x" to "attention")))
        pass(1_000)
        val call = calls.due().single()
        assertTrue(call.answers.isEmpty() || (call.about + call.words + call.answers).contains("Deletes the old backups"), "$call")
    }

    @Test
    fun `one that is answered in the terminal and asks the next thing at once is not shown with the old one for good`() = runTest {
        val toast = Way("toast", supportsActions = true)
        val calls = DeskCalls { testScheduler.currentTime }
        val nonces = ActivationNonces(now = { testScheduler.currentTime })
        val desk = DeskNotifier(toast, calls, MutableStateFlow(true), MutableStateFlow(true), nonces, beside = { it.run() })
        backgroundScope.launch { desk.live() }
        var on = asks("Do you want to proceed?", "print-ls", "Yes", "No").copy(bodyDigest = "1", body = "Bash command\n\nls\n\nDo you want to proceed?")
        var looks = 0
        val router = NotifyRouter(backgroundScope, { desk }, { looks++; on }, { true }, { null }, nonces, { testScheduler.currentTime })
        backgroundScope.launch { desk.looksAgain(router::looksAgain) }
        router.onDigest(Watch(hash = "1", sessions = mapOf("x" to "running")))
        router.onDigest(Watch(hash = "2", sessions = mapOf("x" to "attention")))
        pass(60_000)
        // It is the same one for as long as nothing else is asked, and is read now and then.
        assertEquals(1L to 7, calls.due().single().nth to looks)
        on = asks("Do you want to proceed?", "print-rm", "Yes", "No").copy(bodyDigest = "2", body = "Bash command\n\nrm -rf build\n\nDo you want to proceed?")
        repeat(4) { router.onDigest(Watch(hash = "$it", sessions = mapOf("x" to "attention"))); pass(3_000) }
        assertEquals("Bash command\n\nrm -rf build", calls.due().single().about)
        // Nothing is read for somebody who is not told of now.
        calls.later()
        pass(1_000)
        looks = 0
        pass(5 * 60_000)
        assertEquals(0, looks)
    }

    @Test
    fun `who asks to see the screen does not bring up again what its person has seen`() = runTest {
        val toast = Way("toast", supportsActions = true)
        val calls = DeskCalls { testScheduler.currentTime }
        val nonces = ActivationNonces(now = { testScheduler.currentTime })
        val desk = DeskNotifier(toast, calls, MutableStateFlow(true), MutableStateFlow(true), nonces, beside = { it.run() })
        backgroundScope.launch { desk.live() }
        val router = NotifyRouter(backgroundScope, { desk }, { asks("Shall I?", "p", "Yes", "No") }, { true }, { null }, nonces, { testScheduler.currentTime })
        backgroundScope.launch { desk.looksAgain(router::looksAgain) }
        router.onDigest(Watch(hash = "1", sessions = mapOf("x" to "running")))
        router.onDigest(Watch(hash = "2", sessions = mapOf("x" to "attention")))
        pass(1_000)
        assertEquals(listOf("sess:x"), calls.due().map { it.key })
        // They have been to that session, and leave its question for now.
        router.onViewed(NavTarget(TargetKind.SESSIONS, "x"))
        pass(60_000)
        assertEquals(listOf(), calls.due().map { it.key })
        desk.post(router.stamped(desk, NotifyRequest("share:1", "x asks to see your screen", "Its reason: y", urgent = true, NavTarget(TargetKind.SESSIONS, "x"), ends = true)))
        pass(30_000)
        assertEquals(listOf("share:1"), calls.due().map { it.key })
    }

    @Test
    fun `an answer of its own that somebody types in the terminal does not make it come up anew with each letter`() = runTest {
        val toast = Way("toast", supportsActions = true)
        val calls = DeskCalls { testScheduler.currentTime }
        val nonces = ActivationNonces(now = { testScheduler.currentTime })
        val desk = DeskNotifier(toast, calls, MutableStateFlow(true), MutableStateFlow(true), nonces, beside = { it.run() })
        backgroundScope.launch { desk.live() }
        // As the hook has it: the row that is typed into is none of its answers, and which question it is goes by that row as well.
        var n = 0
        fun typed() = asks("Pick a color?", "print-${n++}", "Red", "Green").let { it.copy(source = "hook", options = it.options + PromptOption(3, "teal".take(n), extra = true)) }
        val router = NotifyRouter(backgroundScope, { desk }, { typed() }, { true }, { null }, nonces, { testScheduler.currentTime })
        backgroundScope.launch { desk.looksAgain(router::looksAgain) }
        val turns = mutableListOf<Long?>()
        backgroundScope.launch { calls.turns.collect { turns += it.firstOrNull()?.nth } }
        router.onDigest(Watch(hash = "1", sessions = mapOf("x" to "running")))
        router.onDigest(Watch(hash = "2", sessions = mapOf("x" to "attention")))
        pass(55_000)
        assertEquals(6 to setOf(1L), n to turns.filterNotNull().toSet())
    }

    @Test
    fun `a later that comes while the first of many is still being read holds for that one too`() = runTest {
        val toast = Way("toast", supportsActions = true)
        val calls = DeskCalls { testScheduler.currentTime }
        val nonces = ActivationNonces(now = { testScheduler.currentTime })
        val desk = DeskNotifier(toast, calls, MutableStateFlow(true), MutableStateFlow(true), nonces, beside = { it.run() })
        backgroundScope.launch { desk.live() }
        // A server that takes its time.
        val router = NotifyRouter(backgroundScope, { desk }, { delay(3_000); asks("Shall I?", "p", "Yes", "No") }, { true }, { null }, nonces, { testScheduler.currentTime })
        backgroundScope.launch { desk.unread.collect { router.read(it) } }
        val all = listOf("a", "b", "c", "d")
        router.onDigest(Watch(hash = "1", sessions = all.associateWith { "running" }))
        router.onDigest(Watch(hash = "2", sessions = all.associateWith { "attention" }))
        pass(2_000)
        assertEquals(4, calls.due().size)
        calls.later()
        pass(10_000)
        assertEquals(listOf(), calls.due().map { it.key }, "its person has just said: later")
    }

    @Test
    fun `after off and on again the buddy does not tell what was over meanwhile, nor an old question`() = runTest {
        val toast = Way("toast", supportsActions = true)
        val calls = DeskCalls { testScheduler.currentTime }
        val nonces = ActivationNonces(now = { testScheduler.currentTime })
        val stands = MutableStateFlow(true); val telling = MutableStateFlow<Boolean?>(true)
        val desk = DeskNotifier(toast, calls, stands, telling, nonces, beside = { it.run() })
        backgroundScope.launch { desk.live() }
        var on = asks("One?", "p1", "Yes", "No")
        val router = NotifyRouter(backgroundScope, { desk }, { on }, { true }, { null }, nonces, { testScheduler.currentTime })
        router.onDigest(Watch(hash = "1", sessions = mapOf("x" to "running")))
        router.onDigest(Watch(hash = "2", sessions = mapOf("x" to "attention")))
        pass(1_000)
        stands.value = false
        pass(1_000)
        assertEquals(setOf("sess:x"), toast.up.keys)
        // It is answered from that, and asks the next thing before a digest has seen it go on.
        val it = toast.up.getValue("sess:x")
        Activations.resolve(Activations.answerUrl("x", 1, it.fingerprint!!, it.nonce!!), nonces)
        toast.up.clear()
        on = asks("Two?", "p2", "Yes", "No")
        router.answered("x")
        pass(5_000)
        assertEquals(listOf("Two?"), toast.up.values.map { it.body })
        stands.value = true
        pass(5_000)
        assertEquals(listOf("Two?"), calls.due().map { it.words })
    }
}
