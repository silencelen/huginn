package com.silencelen.huginn

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Back goes to where somebody came from, and a cold start to where they were. */
class WayBackTest {
    private val a = Dest.SessionView("alpha")
    private val b = Dest.SessionView("beta")
    private val page = Dest.Scratchpad("pad-1")
    private val list = Way(Stop(Dest.Sessions, 1))

    private fun Way.dests() = (behind + here).map { it.dest }

    /** Every step back, to the root. */
    private fun stepsBack(from: Way): List<Dest> = generateSequence(from.back()) { it.back() }.take(50).map { it.here.dest }.toList()

    // ------------------------------------------------------------ the way back

    @Test
    fun `a session, the pages, a page, and back again to that session`() {
        assertEquals(listOf(Dest.Scratchpads, a, Dest.Sessions), stepsBack(list.go(a).go(Dest.Scratchpads).go(page)))
    }

    @Test
    fun `whatever is opened from a session leads back to it`() {
        for (to in listOf(Dest.Settings, Dest.Status, Dest.Devices, Dest.Projects, Dest.Project("p"), Dest.Garden, Dest.Chat("c"), Dest.Rounds, Dest.Apps, Dest.ServerStorage, b)) {
            assertEquals("$to", a, list.go(a).go(to, 2).back()?.here?.dest)
        }
        // On the tab it was opened on, which its own way up goes by.
        assertEquals(1, list.go(a).go(Dest.Status, 2).back()?.here?.tab)
    }

    @Test
    fun `where nobody came from, it is the list it belongs to`() {
        assertEquals(listOf(Dest.Chats), stepsBack(Way(Stop(Dest.Chat("c"), 1))))
        assertEquals(0, Way(Stop(Dest.Chat("c"), 1)).back()?.here?.tab)
        assertEquals(listOf(Dest.SettingsSection("updates"), Dest.Settings, Dest.Status), stepsBack(Way(Stop(Dest.ServerStorage, 4))))
    }

    @Test
    fun `at a root Back leaves the app`() {
        for ((tab, root) in listOf(0 to Dest.Chats, 1 to Dest.Sessions, 2 to Dest.Status, 3 to Dest.Rounds, 7 to Dest.Garden)) assertNull(Way(Stop(root, tab)).back())
    }

    @Test
    fun `to and fro is no loop, and nothing is on it twice`() {
        var way = list
        repeat(40) { way = way.go(a).go(b).go(Dest.Scratchpads).go(page).go(b) }
        assertEquals(way.dests().distinct(), way.dests())
        assertEquals(b, way.here.dest)
        assertEquals(listOf(page, Dest.Scratchpads, a, Dest.Sessions), stepsBack(way))
        // Once more to where they are is no step.
        assertEquals(way, way.go(b))
    }

    @Test
    fun `it has a length, and still ends at a list`() {
        val far = (1..60).fold(list) { way, i -> way.go(Dest.SessionView("s$i")) }
        assertEquals(Way.LIMIT, far.behind.size)
        val back = stepsBack(far)
        assertEquals(Dest.Sessions, back.last())
        assertEquals(Way.LIMIT + 1, back.size)
    }

    @Test
    fun `chosen in the list beside it, one takes the place of the other`() {
        val open = list.go(a).choose(b).choose(Dest.ArchiveTranscript("x")).choose(b)
        assertEquals(listOf(Dest.Sessions, b), open.dests())
        assertEquals(listOf(Dest.Sessions, a), list.choose(a).dests())
        val settings = list.go(a).go(Dest.Settings).choose(Dest.SettingsSection("usage")).choose(Dest.SettingsSection("host"))
        assertEquals(listOf(Dest.Sessions, a, Dest.Settings, Dest.SettingsSection("host")), settings.dests())
        assertEquals(listOf(Dest.Sessions, a, Dest.Settings), settings.up(Dest.Settings).dests())
    }

    // ------------------------------------------------------------ what is gone

    @Test
    fun `a session that is gone is no step back, and whoever is in it goes back`() {
        val way = list.go(a).go(Dest.Scratchpads).go(page)
        assertEquals(listOf(Dest.Scratchpads, Dest.Sessions), stepsBack(way.without { it == a }))
        assertEquals(Dest.Project("p"), list.go(Dest.Project("p")).go(a).without { it == a }.here.dest)
        assertEquals(list, Way(Stop(a, 1)).without { it == a })
        assertEquals(list, list.go(a).go(b).without { it is Dest.SessionView })
        assertEquals(list, Way(Stop(Dest.Garden, 7)).without { it == Dest.Garden })
    }

    @Test
    fun `a new name is the same place`() {
        val way = list.go(a).go(Dest.Settings).renamed(a, b)
        assertEquals(listOf(Dest.Sessions, b, Dest.Settings), way.dests())
        assertEquals(listOf(Dest.Sessions, b), list.go(b).go(a).renamed(a, b).dests())
    }

    // ------------------------------------------------------------ as the app holds it

    private fun saved(p: Places): Places = with(Places.Saver) { SaverScope { true }.save(p) }.let { Places.Saver.restore(it!!)!! }

    @Test
    fun `it comes back after a fold, a turn and the end of the process, wherever that is`() {
        val p = Places(list)
        for (step in listOf<() -> Unit>({ p.dest = a }, { p.dest = Dest.Scratchpads }, { p.dest = page }, { p.tab = 2; p.dest = Dest.Status }, { p.back() }, { p.back() }, { p.back() })) {
            step()
            val again = saved(p)
            assertEquals(p.way, again.way)
            assertEquals(p.tab, again.tab)
            assertEquals(p.canGoBack, again.canGoBack)
        }
        assertEquals(a, p.dest)
    }

    @Test
    fun `Back three times in one go ends at the root, and no further`() {
        val p = Places(list)
        p.dest = a
        p.dest = Dest.Scratchpads
        repeat(3) { p.back() }
        assertEquals(Dest.Sessions, p.dest)
        assertFalse(p.canGoBack)
    }

    @Test
    fun `a tab starts over`() {
        val p = Places(list)
        p.dest = a
        p.dest = Dest.Settings
        p.tapped(0, Dest.Chats)
        assertFalse(p.canGoBack)
        assertEquals(0, p.tab)
    }

    @Test
    fun `a notification in an app that has only just begun leads back to its own list`() {
        val fresh = Places(list)
        fresh.arriving = true
        fresh.tab = 0
        fresh.dest = Dest.Chat("c")
        fresh.arriving = false
        fresh.back()
        assertEquals(Dest.Chats, fresh.dest)
        // And in one they were reading in, to that. The same session's own notification is no step.
        val reading = Places(list)
        reading.dest = a
        reading.arriving = true
        reading.dest = a
        assertEquals(listOf(Dest.Sessions, a), reading.way.dests())
        reading.dest = b
        reading.back()
        assertEquals(a, reading.dest)
    }

    @Test
    fun `it says what is left for good, and never what one can still go back to`() {
        val p = Places(list)
        val left = mutableListOf<Pair<Dest, Boolean>>()
        p.onLeft = { dest, behind -> left += dest to behind }
        p.dest = Dest.Chat("c")
        p.dest = Dest.Scratchpads
        assertTrue("$left", left.isEmpty())
        p.back()
        assertEquals(listOf<Pair<Dest, Boolean>>(Dest.Scratchpads to false), left)
        left.clear()
        p.dest = Dest.Settings
        p.tapped(1, Dest.Sessions)
        assertEquals(setOf<Pair<Dest, Boolean>>(Dest.Settings to false, Dest.Chat("c") to true), left.toSet())
    }

    @Test
    fun `they have come back until what is there has answered, and a turn does not make them come back again`() {
        val p = Places(list)
        p.dest = page
        assertFalse(p.cameBack)
        assertFalse("turned while it was open", saved(p).cameBack)
        p.dest = Dest.Settings
        p.back()
        assertTrue(p.cameBack && saved(p).cameBack)
        p.arrived()
        assertFalse(p.cameBack || saved(p).cameBack)
        // Another process: they were away, whatever it was before.
        val text = with(Places.Saver) { SaverScope { true }.save(p) }!!
        assertTrue(Places.Saver.restore("arrived in another\n" + text.substringAfter('\n'))!!.cameBack)
        assertEquals(p.way, Places.Saver.restore("arrived in another\n" + text.substringAfter('\n'))!!.way)
    }

    // ------------------------------------------------------------ a cold start

    private val hour = 60 * 60 * 1000L
    private val kept = KeptPlace(list.go(a).go(Dest.Scratchpads), at = 1_000, sessionTab = 2).encode()

    @Test
    fun `a cold start is where they were, with the way back`() {
        val start = KeptPlace.toStart(kept, 1_000 + 9 * hour, leftOnPurpose = false, sentElsewhere = false)!!
        assertEquals(listOf(Dest.Sessions, a, Dest.Scratchpads), start.way.dests())
        assertEquals(2, start.sessionTab)
    }

    @Test
    fun `not when they left on purpose, are sent elsewhere, or were away for long`() {
        assertNull(KeptPlace.toStart(kept, 2_000, leftOnPurpose = true, sentElsewhere = false))
        assertNull(KeptPlace.toStart(kept, 2_000, leftOnPurpose = false, sentElsewhere = true))
        assertNull(KeptPlace.toStart(kept, 1_001 + 12 * hour, leftOnPurpose = false, sentElsewhere = false))
    }

    @Test
    fun `nothing kept, or nothing that can be read, is the list`() {
        for (text in listOf("", "1", "1|x|0\n1|session:a", "2|5|0\n1|session:a", "1|5|0", "1|5|0\n", "1|5|0\nx|y\n\n")) assertNull(text, KeptPlace.toStart(text, 10, false, false))
        // A name with whatever is in it, and an edit that is gone with the app.
        assertEquals(Dest.SessionView("a|b:c"), Way.decode(Way(Stop(Dest.SessionView("a|b:c"), 1)).encode())?.here?.dest)
        assertEquals(Dest.Rounds, KeptPlace.decode(KeptPlace(Way(Stop(Dest.Rounds, 3)).go(Dest.RoundEdit("r")), 5).encode())?.way?.here?.dest)
    }

    @Test
    fun `the session the version before kept is a place as of now, and no name is none`() {
        assertEquals("", KeptPlace.ofSession("", 5))
        val start = KeptPlace.toStart(KeptPlace.ofSession("a", 5), 5, leftOnPurpose = false, sentElsewhere = false)!!
        assertEquals(listOf(Dest.Sessions, Dest.SessionView("a")), start.way.dests())
    }

    @Test
    fun `another server has none of what was open on the last one`() {
        val way = list.go(a).go(Dest.Settings).go(Dest.Chat("c")).go(Dest.SettingsSection("host")).without(::ofOneServer)
        assertEquals(listOf(Dest.Sessions, Dest.Settings, Dest.SettingsSection("host")), way.dests())
    }
}
