package com.silencelen.huginn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * One notice for all who ask, on a phone whose server has a buddy: that every way by which a question comes, goes or is answered leads to it.
 * What it does there is `AskTurnsTest`'s in :core.
 *
 * NOTE this module is on org.junit, whose argument order is (message, expected, actual).
 */
class OneNoticeWiringTest {
    private fun source(name: String): String {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        return File(root, "app/src/main/kotlin/com/silencelen/huginn/$name").readText()
    }

    private fun slice(text: String, from: String, to: String): String {
        assertTrue("no '$from'", from in text)
        val rest = text.substringAfter(from)
        assertTrue("no '$to' after '$from'", to in rest)
        return rest.substringBefore(to)
    }

    @Test
    fun `a push of a question goes there and only else gets a notice of its own`() {
        val service = source("notify/HuginnMessagingService.kt")
        assertTrue("it has one of its own whatever there is", Regex("""if \(!redundant\) posts \+= \{ if \(kind != "session_attention" \|\| subject == null \|\| !asksTogether\(subject, [^\n]*\)\) SessionWatchWorker\.post\(""").containsMatchIn(service))
        assertTrue("one that is answered elsewhere stays", ".over(subject)" in slice(service, "if (kind == \"session_resolved\" && subject != null) {", "val headroom"))
        assertTrue("what a session asked before it stopped stays", "AskNotices.of(applicationContext).over(it)" in slice(service, "claim = {", "post = {"))
        // The phone reads that from its own server.
        assertFalse("a push is asked what the question is about", "data[\"body\"]" in service)
        val reads = Regex("""client\.screen\([^\n]*""").findAll(source("notify/AskNotices.kt")).map { it.value }.toList()
        assertEquals("it is read in one place", 1, reads.size)
        assertTrue("and without what it is about", "body = true" in reads.single())
    }

    @Test
    fun `a look goes there and gives nobody a notice of their own beside it`() {
        val look = slice(source("notify/WatchNotifier.kt"), "private suspend fun applyNow(", "suspend fun recordFleet(")
        assertTrue("who the reader has open is told of", Regex("""if \(together\) AskNotices\.of\(context\)\.look\(needing, new\.filterNot\(Foreground::showsSession\)""").containsMatchIn(look))
        assertTrue("each has one of its own as well", "val fresh = if (together) emptySet() else new + apart.keys" in look)
        assertTrue("a buddy that is hidden here counts as one", "val together = watch.buddy != null && settings.buddyShown.first()" in look)
    }

    @Test
    fun `whoever has come while the server was asked is not over for that`() {
        for (looks in listOf("notify/WatchService.kt", "notify/SessionWatchWorker.kt", "notify/Heartbeat.kt", "notify/HuginnMessagingService.kt", "widget/FleetRefreshWorker.kt")) {
            val calls = Regex("""^\s*WatchNotifier\.apply\(.*""", RegexOption.MULTILINE).findAll(source(looks)).map { it.value }.toList()
            assertTrue("$looks: $calls", calls.isNotEmpty() && calls.all { "askedMs = " in it })
        }
    }

    @Test
    fun `the switch that hides the buddy moves them at once`() {
        assertTrue("they wait for the next look", "WatchNotifier.buddyShown(" in slice(source("ui/HuginnViewModel.kt"), "fun setBuddyShown(on: Boolean)", "fun setBuddyLooksOut("))
        val moves = slice(source("notify/WatchNotifier.kt"), "suspend fun buddyShown(", "suspend fun stopRead(")
        assertTrue("$moves", listOf("settings.setBuddyShown(on)", "guarded {", ".apart(needing)", ".look(needing, emptyMap()").all { it in moves })
    }

    @Test
    fun `an answer is sent only once the press was taken for one`() {
        val press = slice(source("notify/AnswerReceiver.kt"), "private suspend fun together(", "private suspend fun answer(")
        val taken = press.indexOf("!asks.answers(nth, at)) return")
        assertTrue("whoever aimed at what stood there before has answered", taken in 0 until press.indexOf("sends(app, session"))
        assertTrue("nobody is told what became of it", "asks.answered(nth, through = sends(" in press)
        // Until its turn comes in there the next question may have been up for a while.
        val first = slice(source("notify/AnswerReceiver.kt"), "override fun onReceive(context: Context, intent: Intent) {", "goAsync()").lines().map { it.trim() }.first { it.isNotEmpty() && !it.startsWith("//") }
        assertEquals("a press counts from when somebody has looked at it", "val at = SystemClock.elapsedRealtime()", first)
    }

    @Test
    fun `whoever was put off comes back by the alarm, with the server in reach or without`() {
        val beat = source("notify/Heartbeat.kt")
        val next = slice(beat, "suspend fun nextIn(settings: SettingsStore, nowMs: Long): Long", "private const val REQUEST")
        assertTrue("the next one may be an hour away", "AskTurns.waitLeft(it, nowMs)" in next)
        val after = slice(beat, "rearm = withTimeoutOrNull(25_000) { tick(app) }", "pending.finish()").substringAfter("finally {", "")
        assertTrue("who was put off since then is forgotten", "asks.due()" in after && after.indexOf("asks.due()") < after.indexOf("armFromHealth()"))
        assertTrue("only a look brings them back, or the end of one", "asks.due()" in slice(beat, "runCatching { armFromHealth() }", "tick(app) }"))
    }

    @Test
    fun `a tap reads the question where its session is open already`() {
        val arrive = slice(source("MainActivity.kt"), "LaunchedEffect(target) {", "onTargetHandled(t)")
        assertTrue("the notice stays", Regex("""t\.session != null -> \{[^\n]*vm\.stopRead\(t\.session\)""").containsMatchIn(arrive))
        assertTrue("opening it is no reading", "AskNotices.of(context).over(session)" in slice(source("notify/WatchNotifier.kt"), "suspend fun stopRead(", "private suspend fun applyNow("))
    }
}
