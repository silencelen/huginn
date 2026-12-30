package com.silencelen.huginn.ui

import androidx.compose.ui.input.key.KeyEvent

/** The clock this system stamps its touches, clicks and keys with, in ms. */
internal expect fun pressNow(): Long

/** When the key of [event] went down, by [pressNow]. It repeats itself while it is held: all of that is one press. */
internal expect fun keyMadeAt(event: KeyEvent): Long

/**
 * Whether a press is handled in its turn among everything else the drawing thread has to do: then one that is handled after a timer was
 * made after that was due, whatever its stamp says. On a computer that holds, and stamps go wrong there: the clock they are taken from
 * stands still while the computer sleeps. On a phone presses have a way of their own, and their stamps are exact.
 */
internal expect val pressesInTurn: Boolean

/**
 * Whether all of the app is new to whoever comes back to it. On a phone it was out of sight. On a computer a window is mostly seen the
 * whole time, and the click that brings it to the front is a press on what it shows.
 */
internal expect val newWhenBack: Boolean
