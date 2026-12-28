package com.silencelen.huginn.ui

/**
 * Something that is to be heard: [piece], in its [which]th version, or, where that is null, in another one than the last time. That is so many
 * milliseconds [after] now, and at so much of how [loud] it is meant to be.
 */
data class Heard(val piece: WorldPiece, val which: Int? = null, val after: Long = 0, val loud: Float = 1f)

/**
 * What there is to be heard of what somebody plays with the buddy. It is told each moment of that as it is seen ([GardenGame.at]), and
 * says what has just happened between that one and the last: so it needs to know nothing of how a game goes on.
 */
class GameEar {
    private var last: GardenGame.Moment? = null

    /** The ball comes down, and has touched the ground so often. */
    private var comesDown = false
    private var touched = 0

    /** How high the buddy was over the ground, and when: its fall is as long as it was high. */
    private val highs = ArrayDeque<Pair<Long, Int>>()

    /** They see [now], by a clock that says [ms]. Null: nothing is played. */
    fun sees(now: GardenGame.Moment?, ms: Long): List<Heard> {
        val was = last
        last = now
        if (now == null) { comesDown = false; highs.clear(); return emptyList() }
        val all = ArrayList<Heard>(2)
        now.ball?.let { all.ball(was?.ball, it) }
        all.bushes(was, now)
        all.hand(was, now, ms)
        when (val toy = now.toy) {
            is GardenRoast.Now -> if (toy.sweet == GardenRoast.Done.GOLDEN && (was?.toy as? GardenRoast.Now)?.sweet == GardenRoast.Done.WHITE) all += Heard(WorldPiece.HISS)
            is GardenKite.Now -> if (toy.held && (was?.toy as? GardenKite.Now)?.held == false) all += Heard(WorldPiece.FLUTTER)
            is GardenDig.Now -> all.digs(was?.toy as? GardenDig.Now, toy)
            else -> {}
        }
        return all
    }

    private fun MutableList<Heard>.ball(was: GardenGame.Ball?, now: GardenGame.Ball) {
        if (now.rolls && was?.rolls != true) { touched = 0; comesDown = false; this += Heard(WorldPiece.THROWN); return }
        if (was == null) return
        if (now.rolls || was.rolls) {
            // From one picture to the next it may not have been seen on the ground: it came down, and goes up again.
            if (now.up < was.up) comesDown = true
            if (comesDown && (now.up == 0 || now.up > was.up)) {
                comesDown = false
                if (touched < WorldPiece.BOUNCE.versions) this += Heard(WorldPiece.BOUNCE, touched)
                touched++
            }
        } else if (was.up == 0 && now.up > 0) this += Heard(WorldPiece.CAUGHT) else if (was.up > 0 && now.up == 0) this += Heard(WorldPiece.BROUGHT)
    }

    private fun MutableList<Heard>.bushes(was: GardenGame.Moment?, now: GardenGame.Moment) {
        if (was == null || now.bushes.isEmpty()) return
        val before = was.bushes
        val touched = now.bushes.withIndex().any { (n, one) -> one.leaves != null && before.getOrNull(n)?.leaves.let { it == null || it > one.leaves } }
        // It rustles in all of them as it goes behind one, and there as it looks out: whoever listens knows that it is somewhere here.
        val moves = now.bushes.all { it.shaken != null && it.leaves == null } && before.none { it.shaken != null }
        val looks = now.hides && was.hides && was.child.y == low && now.child.y < low
        low = if (now.hides) maxOf(low, now.child.y) else 0
        if (touched) this += Heard(WorldPiece.RUSTLE) else if (moves || looks) this += Heard(WorldPiece.RUSTLE, loud = SOFTLY)
        // It comes up in that time, and there it is.
        if (touched && was.hides && !now.hides) this += Heard(WorldPiece.FOUND, after = FOUND_MS)
    }

    /** The row its feet are in while nothing of it is seen behind its bush: from there it comes up. */
    private var low = 0

    private fun MutableList<Heard>.hand(was: GardenGame.Moment?, now: GardenGame.Moment, ms: Long) {
        if (now.air) {
            if (was?.air != true) { highs.clear(); this += Heard(WorldPiece.LIFT) }
            highs.addLast(ms to now.child.up)
            while (highs.first().first < ms - FALL_MS) highs.removeFirst()
        } else if (was?.air == true && now.dust != null) {
            val from = highs.maxOfOrNull { it.second } ?: 0
            this += Heard(WorldPiece.FALLS, HIGH.count { from > it })
        }
    }

    private fun MutableList<Heard>.digs(was: GardenDig.Now?, now: GardenDig.Now) {
        now.at?.takeIf { was?.at == null }?.let { near -> for (n in 0 until SCOOPS) this += Heard(WorldPiece.DIG, near.ordinal, after = n * SCOOP_MS) }
        if (now.chest?.open != null && was?.chest?.open == null) this += Heard(WorldPiece.TREASURE)
    }

    private companion object {
        const val SOFTLY = 0.4f
        const val FOUND_MS = 140L

        /** From over so many pixels it falls harder, and from over so many harder still. No fall takes longer than that. */
        val HIGH = listOf(24, 60)
        const val FALL_MS = 400L

        /** It digs with so many of these, one after the other. */
        const val SCOOPS = 3
        const val SCOOP_MS = GardenDig.DIGS_MS / SCOOPS
    }
}

/** Huginn as it brings the first egg, by the clock of that ([RavenComes]): each beat of its wings, the egg on the ground, how it lands, and what it says. */
object RavenHeard {
    private val all: List<Pair<Long, Heard>> = List(4) { n -> 100L + 630 * n to Heard(WorldPiece.FLAP, n) } +
        listOf(RavenComes.DOWN_MS + 20 to Heard(WorldPiece.EGG_DOWN), 3_050L to Heard(WorldPiece.FLAP, 4), RavenComes.LANDS_MS to Heard(WorldPiece.LANDS), 4_550L to Heard(WorldPiece.CROAK))

    /** What is to be heard after [from] and until [to]. */
    fun between(from: Long, to: Long): List<Heard> = all.filter { it.first in from + 1..to }.map { it.second }
}
