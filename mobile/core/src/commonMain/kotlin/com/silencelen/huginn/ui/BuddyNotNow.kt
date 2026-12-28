package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddyView

/** Why something cannot be done with the buddy now, in one short sentence for whoever has tried it. Null each time: it can be done. */
object BuddyNotNow {
    const val ASLEEP = "It is asleep."
    const val TRIP = "It is on a trip."
    const val INDOORS = "It is busy indoors."
    const val TIRED = "It does not feel like it now."
    const val MAKES = "It is making something."
    const val NO_WORDS = "It cannot make anything now."
    const val NO_CLOTHES = "It has no clothes yet."
    const val NOTHING_YET = "It has nothing to show yet."
    const val NO_GARDEN = "There is no garden to play in."
    const val STILL = "Nothing moves here, so it cannot play."

    /** The server has not said yet whether there is one. */
    const val LOOKS = "It is still looking for that."

    /** It was possible as they came up, and is over by now. */
    const val OVER = "That is over now."

    /**
     * Why nobody can play with it. Of one that plays nothing just now it is where it is, or [TIRED].
     *
     * @param garden there is one here to play in
     * @param still nothing is to move here
     */
    fun play(view: BuddyView, garden: Boolean = true, still: Boolean = false): String = when {
        !garden -> NO_GARDEN
        still -> STILL
        view.buddy?.mood?.pose == "asleep" -> ASLEEP
        view.buddy?.mood?.pose == "away" || view.outing?.isOut == true -> TRIP
        view.busy?.staysInside == true -> INDOORS
        else -> TIRED
    }

    /** Why it takes no treat. */
    fun treat(view: BuddyView): String? = when {
        view.treat?.state == "cooking" -> view.treat.takeIf { !it.own }?.size?.takeIf { it.isNotEmpty() }?.let { "It is still at its $it." } ?: MAKES
        !view.ready -> NO_WORDS
        else -> null
    }

    /** Why there is nothing it could put on. */
    fun clothes(view: BuddyView): String? = NO_CLOTHES.takeIf { view.buddy?.wardrobe.isNullOrEmpty() }
}
