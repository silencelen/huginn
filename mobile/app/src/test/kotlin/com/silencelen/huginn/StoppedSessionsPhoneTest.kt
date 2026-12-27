package com.silencelen.huginn

import com.silencelen.huginn.data.SessionProject
import com.silencelen.huginn.notify.AccountStops
import com.silencelen.huginn.notify.AccountStops.State
import com.silencelen.huginn.notify.Heartbeat
import com.silencelen.huginn.notify.SessionWatchWorker
import com.silencelen.huginn.notify.StopNotices
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sessions that stopped because the server's account changed, on the phone: one notice, for one of them as for thirty, the
 * server's push (`sessions_stopped`) and the phone's own in the same place, and a tap that opens the list they are in, or the
 * only one there is.
 *
 * NOTE this module is on org.junit, whose argument order is (message, expected, actual).
 */
class StoppedSessionsPhoneTest {
    private val words = "3 Claude Code sessions stopped: a, b, c. They could not go on with the sign-in they were started with. " +
        "The last line of each conversation says what to do."

    /** The push of several as the server sends it: no subject, no options, no payload. */
    private fun push(title: String = "3 sessions need you", text: String = words): StopNotices.PostArgs {
        val a = StopNotices.fromPush(StopNotices.KIND, title, text)
        assertNotNull("the push of several makes no notice of its own", a)
        return a!!
    }

    @Test
    fun `the push of several has a place of its own and a tap opens the sessions`() {
        val a = push()
        assertEquals("the server's own words are kept", "3 sessions need you" to words, a.title to a.text)
        assertTrue("a tap leads nowhere", a.openSessions)
        assertNull("no one of them is the one", a.session)
        assertEquals("under Needs you", SessionWatchWorker.CHANNEL, SessionWatchWorker.channelFor(a.replyChat, a.isResult, proposal = false))
        assertEquals("nothing to answer there", emptyList<Any>() to null, a.answers to a.fingerprint)
        val place = SessionWatchWorker.notificationIdFor(a.key)
        assertFalse("the place every unknown kind shares", place == SessionWatchWorker.notificationIdFor(null))
        assertTrue("a session could have that place", ":" in a.key.orEmpty())
        assertTrue(push(title = " ").title.isNotBlank())
    }

    @Test
    fun `no other kind is taken for it`() {
        for (kind in listOf("session_attention", "session_finished", "session_resolved", "account_switch", "")) {
            assertNull(kind, StopNotices.fromPush(kind, "build needs you", "…"))
        }
    }

    @Test
    fun `the phone's own notice is the same one`() {
        val own = StopNotices.postArgs(listOf("a", "b", "c"))
        assertEquals("the push and the phone's own say the same, in one place", push(), own)
    }

    /** The server's push of one alone is of the same kind, and has that one as its subject. */
    @Test
    fun `the push of one alone has the same place and a tap opens that one`() {
        val said = "Claude Code session build stopped: it could not go on with its sign-in. The last line of its conversation says what to do."
        val a = StopNotices.fromPush(StopNotices.KIND, "build needs you", said, subject = "build")
        assertNotNull("the push of one alone makes no notice of its own", a)
        assertEquals("build needs you" to said, a!!.title to a.text)
        assertEquals("it is a second notice beside that of the others", StopNotices.KEY, a.key)
        assertEquals("a tap opens the list, and not the one it is about", "build" to false, a.session to a.openSessions)
        assertNull("nothing to answer there", a.fingerprint)
        assertTrue(StopNotices.fromPush(StopNotices.KIND, "", said, subject = "build")!!.title.isNotBlank())
        assertEquals("no subject is several", push(), StopNotices.fromPush(StopNotices.KIND, "3 sessions need you", words, subject = null))
    }

    @Test
    fun `the phone's own notice of one alone is in that place too`() {
        val one = StopNotices.postArgs(listOf("shop-tests"), SessionProject(name = "Shop", role = "tests"))
        assertEquals("Shop · tests needs you", one.title)
        assertEquals("it is a second notice beside that of the others", StopNotices.KEY, one.key)
        assertEquals("a tap opens the list, and not the one it is about", "shop-tests" to false, one.session to one.openSessions)
    }

    /** More of them join it for minutes, and that is one ring. Hours later it is about others, though the old one still stands. */
    @Test
    fun `the notice that takes the place of another rings again only after a while`() {
        val up = 1_790_000_000_000L
        assertFalse("nothing is up", StopNotices.joins(null, up))
        for (later in listOf(0L, 60_000L, Heartbeat.INTERVAL_MS + 60_000L)) assertTrue("$later ms later", StopNotices.joins(up, up + later))
        for (later in listOf(3_600_000L, -3_600_000L)) assertFalse("$later ms later", StopNotices.joins(up, up + later))
    }

    /** What waits for the server's push is told by the phone when none comes: the next look must not be an hour away then. */
    @Test
    fun `the next look comes when the wait for the push is over`() {
        val now = 1_790_000_000_000L
        val hour = Heartbeat.RELAXED_INTERVAL_MS
        assertEquals(hour, Heartbeat.nextIn(hour, State(told = setOf("a")), now))
        val waiting = State(held = mapOf("a" to now - 50_000, "b" to now))
        assertEquals("three minutes from the first of them", AccountStops.PUSH_MS - 50_000, Heartbeat.nextIn(hour, waiting, now))
        assertEquals("sooner stays sooner", 1_000L, Heartbeat.nextIn(1_000L, waiting, now))
        // The server's next push comes ten minutes after its last one at the earliest.
        val again = State(held = mapOf("c" to now), told = setOf("a", "b"), toldAt = now - 60_000)
        assertEquals("twelve minutes from that push", 11 * 60_000L, Heartbeat.nextIn(hour, again, now))
        // With the server out of reach nothing is told: that must not become a look every moment.
        assertEquals(hour, Heartbeat.nextIn(hour, waiting, now + hour))
    }

    /** By when the last one came, and not by how many are missing: the very one that is waited for is, while it is on its way. */
    @Test
    fun `the server has the first word where a push of its has come lately`() {
        val now = 1_790_000_000_000L
        val day = 24 * 3_600_000L
        for (ago in listOf(0L, 60_000L, 3 * day)) assertTrue("the last one came $ago ms ago", Heartbeat.pushArrives(now - ago, now))
        assertFalse("none has come for a month", Heartbeat.pushArrives(now - 30 * day, now))
        assertFalse("none ever came", Heartbeat.pushArrives(0, now))
    }

    // ------------------------------------------------------------- the wiring

    private fun source(name: String): String {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        return File(root, "app/src/main/kotlin/com/silencelen/huginn/$name").readText()
    }

    private fun slice(text: String, from: String, to: String): String {
        assertTrue("no '$from'", from in text)
        return text.substringAfter(from).substringBefore(to)
    }

    /** The alarm is one, and it is set again with every start of the app, every push and every beat. */
    @Test
    fun `whoever sets the alarm minds those that wait`() {
        for (name in listOf("ui/HuginnViewModel.kt", "notify/HuginnMessagingService.kt", "notify/Heartbeat.kt")) {
            val calls = Regex("""Heartbeat\.arm\([^\n]*""").findAll(source(name)).map { it.value }.toList()
            assertTrue("$name sets none", calls.isNotEmpty())
            for (c in calls) assertTrue("$name puts off a notice that waits: $c", "Heartbeat.nextIn(settings, " in c)
        }
    }

    @Test
    fun `the push is claimed before it is posted, so no look says it again`() {
        val service = source("notify/HuginnMessagingService.kt")
        val claim = slice(service, "claim = {", "post = {")
        assertTrue("they are told and not written down", "AccountStops.heardOfStops(" in claim)
        assertTrue("it is taken for one that asks, and nobody hears of its question", "setNotifiedSessions(settings.notifiedSessions.first() - it)" in claim)
        assertTrue("the only one is not read", Regex("""StopNotices\.fromPush\([^\n]*, subject\)""").containsMatchIn(service))
        assertTrue("it rings over the session it is about", "Foreground.showsSession(stopped?.session)" in service)
        assertTrue("what is up is taken for one that was not posted", "copy(notice = before.notice)" in claim)
        assertTrue("it is posted a second time where unknown kinds go", Regex("""val redundant =[^\n]*\bstopped != null""").containsMatchIn(service))
    }

    /** One that is stopped among them has its question taken for an old one, whoever's message brought it up. Who asks is `WatchCycle.asking`. */
    @Test
    fun `what a look keeps for the next one is who asks`() {
        val look = slice(source("notify/WatchNotifier.kt"), "private suspend fun applyNow(", "suspend fun recordFleet(")
        assertTrue("it is decided here once more", "val needing = WatchCycle.asking(watch)" in look)
        val kept = Regex("""settings\.setNotifiedSessions\(([^)]*)\)""").findAll(look).map { it.groupValues[1] }.toList()
        assertEquals("the first look, and every one after it", listOf("needing", "needing"), kept)
    }

    @Test
    fun `a tap on it opens the list of sessions`() {
        val main = source("MainActivity.kt")
        val read = slice(main, "private fun readTarget(", "override fun onCreate(")
        assertTrue("a tap says nothing", "getBooleanExtra(SessionWatchWorker.EXTRA_SESSIONS, false)" in read)
        assertTrue("it is acted on again after every rotation", "removeExtra(SessionWatchWorker.EXTRA_SESSIONS)" in read)
        val arrive = slice(main, "LaunchedEffect(target) {", "onTargetHandled(t)")
        assertTrue("a tap leads nowhere", "t.sessions -> {" in arrive)
        assertTrue("dest = Dest.Sessions" in arrive.substringAfter("t.sessions -> {").substringBefore("}"))
    }

    /** Like the notice of a question, which goes when its session is opened, by whichever way. */
    @Test
    fun `opening the only one of them is reading it`() {
        val shown = slice(source("MainActivity.kt"), "DisposableEffect(dest) {", "onDispose {")
        assertTrue("the notice stays for a session that is on the screen", "vm.stopRead(" in shown)
    }

    /** The buddy's sign says how many wait for their person, as the server counts them. Those that stopped are among them, though they ask nothing yet. */
    @Test
    fun `the sign counts those that stopped as well`() {
        val notifier = source("notify/WatchNotifier.kt")
        assertTrue(
            "nobody knows how many wait",
            Regex("""fun waiting\(settings: SettingsStore\)[^=]*=\s+combine\(settings\.notifiedSessions, settings\.accountStops\) \{ asking, stops -> asking \+ stops\.stopped \}""").containsMatchIn(notifier),
        )
        assertTrue("a look counts only those that ask", "dressing((needing + stopped).size, " in notifier)
        val service = source("notify/HuginnMessagingService.kt")
        assertEquals("a push counts only those that ask", 2, Regex("""waiting = WatchNotifier\.waiting\(settings\)\.first\(\)""").findAll(service).count())
        assertFalse("a push counts only those that ask", "waiting = settings.notifiedSessions" in service)
        assertTrue("the glass of the locked screen counts only those that ask", "WatchNotifier.waiting(settings)" in source("notify/BuddySigns.kt"))
    }
}
