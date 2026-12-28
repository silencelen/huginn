package com.silencelen.huginn.ui

import com.silencelen.huginn.settings.SettingScope
import com.silencelen.huginn.settings.Surface
import com.silencelen.huginn.settings.heading

/**
 * How it is with the buddy on a device. By that some of the rows of the sheet are not so for now, whatever they are set to.
 *
 * @param shown it lives there
 * @param egg it has not hatched yet
 * @param still animations are off there
 * @param notified there are notifications there at all
 */
data class BuddyNow(val shown: Boolean = true, val egg: Boolean = false, val still: Boolean = false, val notified: Boolean = true)

/**
 * The words on the sheet of how the buddy lives with somebody: what each of its rows is called, and what that means as it is set now,
 * in one short line. Where a row is not so for now, whatever it is set to, the line says why instead (`whyNo…`, null where it is as it is
 * set), and of several reasons the one that has to go first.
 */
object BuddyRuleWords {
    const val TITLE = "How we live"

    /** What says of itself that it leads to the sheet. */
    const val OPENS = "How it lives with you here"
    const val PUT_AWAY = "Put the sheet away"

    const val IN_WINDOW = "Lives in this window"
    const val IN_APP = "Lives in this app"
    const val WALKS = "Goes for walks"
    const val DESK = "Comes out on the desktop"
    const val TELLS = "Tells you who waits"
    const val TALKS = "Shows its words"
    const val LOOKS_OUT = "Looks into conversations"
    const val CALLS = "Calls you"
    const val SOUNDS = "Has sounds"

    /** Over the rows of this device, and over what every app has the same. */
    fun over(scope: SettingScope, on: Surface): String = when (scope) {
        SettingScope.DEVICE -> if (on == Surface.PHONE) "On this phone" else "On this computer"
        SettingScope.SERVER -> "The same on all your devices"
        SettingScope.CORE -> scope.heading(on)
    }

    /** Of every other row of this device while it does not live there. */
    const val HIDDEN = "Not while it is hidden here."
    /** Of what nobody does in an egg. */
    const val EGG = "Once it has hatched."

    /** Of a row that nothing else is against. */
    fun whyNot(now: BuddyNow): String? = HIDDEN.takeIf { !now.shown }
    private fun whyNotYet(now: BuddyNow): String? = whyNot(now) ?: EGG.takeIf { now.egg }
    private const val AWAY = "Hidden here. On the server it carries on."

    fun inWindow(on: Boolean) = if (on) "It keeps you company in this window." else AWAY
    fun inApp(on: Boolean) = if (on) "It looks over the tabs, and a tap opens its meadow." else AWAY
    fun walks(on: Boolean) = if (on) "It comes out along the message box now and then." else "It stays in its place under the list."
    fun whyNoWalks(now: BuddyNow): String? = whyNotYet(now) ?: "It stays in its place while animations are off.".takeIf { now.still }
    fun looksOut(on: Boolean) = if (on) "It looks over the message box now and then." else "It stays on the lists."
    fun whyNoLooks(now: BuddyNow): String? = whyNotYet(now) ?: "It stays on the lists while animations are off.".takeIf { now.still }
    fun whyNoDesk(now: BuddyNow): String? = whyNotYet(now)

    fun tells(on: Boolean) = if (on) "Where you can see it, in the place of notifications." else "Ordinary notifications tell you."

    /**
     * @param desk it comes out on the desktop, which is where it tells anything
     * @param can huginn lets this app tell things in the place of notifications
     */
    fun whyTellsNot(now: BuddyNow, desk: Boolean, can: Boolean): String? = whyNotYet(now) ?: when {
        !desk -> "Only while it comes out on the desktop."
        !now.notified -> "Notifications are off here."
        !can -> "It can't here just now. Ordinary notifications tell you."
        else -> null
    }

    fun talks(on: Boolean) = if (on) "What it says is shown beside it for a while." else "Nothing it says is shown in this window."
    fun calls(on: Boolean) = if (on) "About its egg, what it has made by itself, and its ideas." else "It waits until you look in."
    fun whyNoCalls(now: BuddyNow): String? = whyNot(now) ?: "Notifications are off.".takeIf { !now.notified }
    fun sounds(on: Boolean, phone: Boolean) = when {
        !on -> if (phone) "It is not heard on this phone." else "It is not heard in this window."
        phone -> "Its purr, its tune and its garden. Silent on a muted phone."
        else -> "Its purr, its tune, its garden, and its call when somebody waits."
    }

    /** How it lives with somebody, in the few words there is room for in a list. */
    fun inShort(shown: Boolean, goes: String, sounds: Boolean): String = if (!shown) "hidden here" else "$goes, ${if (sounds) "has sounds" else "no sounds"}"
    fun goes(walks: Boolean, desk: Boolean) = if (desk) "comes out on the desktop" else if (walks) "goes for walks" else "stays in its place"
    fun looks(out: Boolean) = if (out) "looks into conversations" else "stays on the lists"
}
