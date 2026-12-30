package com.silencelen.huginn

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue

/** One screen somebody was at, and the tab it was opened on. */
internal data class Stop(val dest: Dest, val tab: Int)

/**
 * Where somebody is and how they came there: what Back goes through, for the arrow and the gesture alike.
 *
 * [backFrom] alone knew only which list a screen belongs to. Whatever is no child of a list (the pages, the settings, a
 * project's session) then led back to a list nobody had come from: session, Pages, Back closed the session.
 *
 * Each place is on the way once. Somebody who comes to one again is there now, and not further back as well, so there is
 * no loop however often they go to and fro. A tab they tap starts over: Back from there leaves the app.
 */
internal data class Way(val here: Stop, val behind: List<Stop> = emptyList()) {

    /** On to [to], with the way back to here. */
    fun go(to: Dest, tab: Int = here.tab): Way =
        if (to == here.dest) copy(here = Stop(to, tab))
        else Way(Stop(to, tab), (behind.filter { it.dest != to } + here).takeLast(LIMIT))

    /** [to] in place of what is here: another page in the same editor. */
    fun instead(to: Dest): Way = Way(Stop(to, here.tab), behind.filter { it.dest != to })

    /**
     * Chosen in a list. Where that is beside what it opens, the one takes the place of the other: going through ten
     * sessions leaves no ten steps back.
     */
    fun choose(to: Dest): Way {
        val list = backFrom(here.dest, here.tab)
        return if (list != null && list == backFrom(to, here.tab)) instead(to) else go(to)
    }

    /** Up to the list [to], which is a step back where it is the one before this. */
    fun up(to: Dest): Way = if (behind.lastOrNull()?.dest == to) back() ?: this else instead(to)

    /** One step back; the list this belongs to where nobody came from anywhere; null at a root: Back leaves the app there. */
    fun back(): Way? {
        behind.lastOrNull()?.let { return Way(it, behind.dropLast(1)) }
        val up = backFrom(here.dest, here.tab) ?: return null
        return Way(Stop(up, tabOf(up) ?: here.tab))
    }

    /** [which] are no more: off the way, and whoever is at one goes back. */
    fun without(which: (Dest) -> Boolean): Way {
        val left = copy(behind = behind.filterNot { which(it.dest) })
        if (!which(here.dest)) return left
        val back = left.back() ?: return Way(Stop(Dest.Sessions, SESSIONS_TAB))
        return if (which(back.here.dest)) Way(Stop(Dest.Sessions, SESSIONS_TAB)) else back
    }

    fun renamed(from: Dest, to: Dest): Way =
        Way(if (here.dest == from) here.copy(dest = to) else here, behind.filter { it.dest != to }.map { if (it.dest == from) it.copy(dest = to) else it })

    fun holds(dest: Dest): Boolean = here.dest == dest || behind.any { it.dest == dest }

    /** The oldest first, one to a line. */
    fun encode(): String = (behind + here).map { "${it.tab}|${destToKey(it.dest)}" }.filter { '\n' !in it }.joinToString("\n")

    companion object {
        /** So many steps back at most. The oldest go first, and its list is behind the last one there is. */
        const val LIMIT = 12
        const val SESSIONS_TAB = 1

        fun decode(text: String): Way? {
            var way: Way? = null
            for (line in text.split('\n')) {
                val tab = line.substringBefore('|', "").toIntOrNull() ?: continue
                val dest = keyToDest(line.substringAfter('|'))
                way = way?.go(dest, tab) ?: Way(Stop(dest, tab))
            }
            return way
        }

        private fun tabOf(root: Dest): Int? = when (root) {
            is Dest.Chats -> 0
            is Dest.Sessions -> SESSIONS_TAB
            is Dest.Status -> 2
            is Dest.Rounds -> 3
            else -> null
        }
    }
}

/** Whether [dest] is something of one server, which another one does not have. */
internal fun ofOneServer(dest: Dest): Boolean = when (dest) {
    is Dest.Chat, is Dest.SessionView, is Dest.ArchiveTranscript, is Dest.Scratchpad, is Dest.Project, is Dest.RoundEdit -> true
    else -> false
}

/** The [Way] as the app holds it. What the shell sets is [dest], and before it [tab] where the next screen is another tab's. */
@Stable
internal class Places(start: Way, private var moved: Boolean = false, cameBack: Boolean = moved) {
    var way by mutableStateOf(start)
        private set

    var tab by mutableStateOf(start.here.tab)

    /** Told of every place that is off the way now, and whether it was behind, where no screen takes itself down any more. */
    var onLeft: (dest: Dest, behind: Boolean) -> Unit = { _, _ -> }

    /**
     * A notification or a link says where to go. An app that has only just begun is at a list nobody chose: that is no
     * place to come back to, the one that what it opens belongs to is.
     */
    var arriving = false

    /**
     * They are back here, by Back or because the app has begun again where it was, and what is here has not answered yet:
     * nobody asked for this place just now, and where it is no more there is nothing to say about that.
     */
    var cameBack = cameBack
        private set

    /**
     * What is here is there, or they are writing in it: from now on it is a place as any other they have opened. Without
     * that, a page that was deleted elsewhere an hour later threw out whoever was writing in it.
     */
    fun arrived() { cameBack = false }

    var dest: Dest
        get() = way.here.dest
        set(to) = move(if (arriving && !moved) Way(Stop(to, tab)) else way.go(to, tab), back = to == dest && cameBack)

    /** Back does something here. The gesture is the app's only then, and Android shows what is behind the app otherwise. */
    val canGoBack: Boolean get() = way.back() != null

    fun back() { way.back()?.let { move(it, back = true) } }
    fun tapped(tab: Int, root: Dest) = move(Way(Stop(root, tab)))
    fun choose(to: Dest) = move(way.choose(to))
    fun instead(to: Dest) = move(way.instead(to))
    fun up(to: Dest) = move(way.up(to))
    fun renamed(from: Dest, to: Dest) = move(way.renamed(from, to))
    fun gone(dest: Dest) = gone { it == dest }
    fun gone(which: (Dest) -> Boolean) {
        if ((way.behind + way.here).any { which(it.dest) }) move(way.without(which), back = cameBack || which(dest))
    }
    fun startOver() = move(Way(Stop(Dest.Sessions, Way.SESSIONS_TAB)))
    fun holds(dest: Dest): Boolean = way.holds(dest)

    private fun move(to: Way, back: Boolean = false) {
        val was = way
        way = to
        tab = to.here.tab
        moved = true
        cameBack = back
        if (!to.holds(was.here.dest)) onLeft(was.here.dest, false)
        for (stop in was.behind) if (!to.holds(stop.dest)) onLeft(stop.dest, true)
    }

    companion object {
        /**
         * With whether what is here has answered, for this process alone: after a turn or the lock they are where they were,
         * and only once Android has ended the app they have come back. That line is none of the way's (Way.decode).
         */
        val Saver = Saver<Places, String>(
            save = { (if (it.cameBack) "" else ARRIVED) + "\n" + it.way.encode() },
            restore = { text -> Way.decode(text)?.let { Places(it, moved = true, cameBack = text.substringBefore('\n') != ARRIVED) } },
        )
        private val ARRIVED = "arrived in ${java.util.UUID.randomUUID()}"
    }
}

/** The way as it is kept on the phone, for a start after Android has ended the app and thrown its saved state away. */
internal data class KeptPlace(val way: Way, val at: Long, val sessionTab: Int = 0) {
    fun encode(): String = "1|$at|$sessionTab\n${way.encode()}"

    companion object {
        /** What the version before this kept is a session's [name] alone: the place is that session, as of [now]. "" for none. */
        fun ofSession(name: String, now: Long): String =
            if (name.isEmpty()) "" else KeptPlace(Way(Stop(Dest.Sessions, Way.SESSIONS_TAB)).go(Dest.SessionView(name)), now).encode()

        /**
         * How long somebody may have been away and still come back to where they were. Twelve hours is the evening before
         * and a night: the next morning goes on where the last evening ended. After that it is another day's work, and
         * what has happened since is on the list.
         */
        const val KEPT_MS = 12 * 60 * 60 * 1000L

        fun decode(text: String): KeptPlace? {
            val head = text.substringBefore('\n').split('|')
            if (head.size != 3 || head[0] != "1") return null
            val at = head[1].toLongOrNull() ?: return null
            // An edit that was not saved is gone with the app, and its form would stand there empty.
            val way = Way.decode(text.substringAfter('\n', ""))?.without { it is Dest.RoundEdit } ?: return null
            return KeptPlace(way, at, head[2].toIntOrNull() ?: 0)
        }

        fun tooOld(at: Long, now: Long): Boolean = now - at > KEPT_MS

        /** Where a start begins: [text] as it was kept, unless they left on purpose (or the app fell over there), long ago, or are sent elsewhere. */
        fun toStart(text: String, now: Long, leftOnPurpose: Boolean, sentElsewhere: Boolean): KeptPlace? =
            if (leftOnPurpose || sentElsewhere) null else decode(text)?.takeIf { !tooOld(it.at, now) }
    }
}

/** What this process knows of it: whether the app has been open in it, and the place, which the store may not have yet. */
internal object LastPlace {
    @Volatile var text: String? = null

    /** False once, for the first activity of a process: only then has Android ended the app before. */
    @Volatile var seen = false
}
