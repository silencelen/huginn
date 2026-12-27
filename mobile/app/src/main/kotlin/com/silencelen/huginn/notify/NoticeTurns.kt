package com.silencelen.huginn.notify

/**
 * What the app has told the system last at each place where a notice that a session waits may stand, so that the buddy goes only into one
 * that is there.
 *
 * ⚠ THE SYSTEM DOES WHAT IT IS TOLD A MOMENT LATER, and until then it lists what was there before. Whoever goes by that list alone brings
 * back a notice that has just been answered, with a sound, or puts the last question over the next.
 *
 * ⚠ WHOEVER HAS A NOTICE TO PUT UP OR TO TAKE DOWN WAITS IN HERE FOR A CALL OR TWO TO THE SYSTEM AT THE MOST. Nothing is drawn in here,
 * and nobody waits for the network, a file or another thread.
 */
internal class NoticeTurns {
    /** By its place: what tells the notice that was put there last from every other one. Null: it was taken down, or is none of these. */
    private val last = HashMap<Int, Long?>()

    /** With this [call] the app puts the notice [made] at the place [id], or takes down what is there. */
    @Synchronized
    fun gives(id: Int, made: Long?, call: () -> Unit) {
        last[id] = made
        call()
    }

    /** Whether the notice [made], which is listed at that place, is still there once the system has done all that it was told. One from before this process is. */
    @Synchronized
    fun stays(id: Int, made: Long): Boolean = id !in last || last[id] == made

    /** With this [call] the buddy goes into the notice [made] at the place [id], if that is there, and if it [isUp]: that is asked in the last moment. @return whether it did */
    @Synchronized
    fun changes(id: Int, made: Long, isUp: () -> Boolean, call: () -> Unit): Boolean {
        if (!stays(id, made) || !isUp()) return false
        call()
        return true
    }
}
