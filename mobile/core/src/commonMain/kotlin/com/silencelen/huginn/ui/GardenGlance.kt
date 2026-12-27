package com.silencelen.huginn.ui

/**
 * They throw it a ball while it naps and does not feel like playing. The ball flies and rolls as any other, and stays where it comes to
 * rest. As it does the buddy looks at it once, from where it lies, and lies down again.
 *
 * Nobody has played anything with it by that: it is not glad, and the server does not hear of it.
 *
 * @param row the one the ball lies on
 * @param child where the buddy is as it is thrown, and stays
 * @param looks so many milliseconds it looks at the ball ([BuddyClips.PEEKS]). 0: there is no picture of that, and it sleeps on.
 */
class GardenGlance(row: Int, private val thrown: GardenThrow, private val child: GardenSpot, private val looks: Long) : GardenGame {
    override val kind = GardenGame.Kind.BALL
    private val ball = GardenFetch(thrown.from to row, thrown, child, child.y..child.y, pace = 1f)

    /** So long after the ball was thrown it has been woken. */
    private var awake: Long? = null

    /** It is awake, or somebody's hand is on it: it looks at no ball any more. One that flies still comes to rest first. */
    fun wakes(ms: Long) { if (awake == null) awake = ms }

    override fun at(ms: Long): GardenGame.Moment {
        val ends = awake?.coerceAtLeast(ball.rests) ?: (ball.rests + looks)
        val turned = if (ms < ball.rests || ends == ball.rests || thrown.to == child.x) child else child.copy(mirrored = thrown.to > child.x)
        return GardenGame.Moment(if (ms in ball.rests until ends) turned.copy(clip = BuddyClips.PEEKS) else turned, ball.flies(ms), over = ms >= ends)
    }
}
