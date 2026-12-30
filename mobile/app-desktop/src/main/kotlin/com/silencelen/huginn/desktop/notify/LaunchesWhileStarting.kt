package com.silencelen.huginn.desktop.notify

/**
 * What other launches ask of an app that is still starting: kept, and handed over when the app can act on it.
 *
 * ⚠ THE DOOR IS OPEN FROM THE CLAIM ON ([SingleInstance.listen]), not from when the app is ready. In between it was shut for as long as
 * the start took: the second launch asked, got no answer within its three seconds, took the slot for itself, and there were two apps.
 * [onSummon] is run for each of them at once, so whoever pressed again sees that it is starting.
 */
class LaunchesWhileStarting(private val onSummon: () -> Unit = {}) {
    private var onUrl: ((String) -> Unit)? = null
    private var onQuit: (() -> Unit)? = null
    private val kept = mutableListOf<String>()
    private var quit = false

    fun url(url: String) {
        val now = synchronized(this) { onUrl.also { if (it == null) kept += url } }
        if (now != null) now(url) else onSummon()
    }

    fun quit() {
        val now = synchronized(this) { onQuit.also { if (it == null) quit = true } }
        now?.invoke()
    }

    /** From here on everything goes straight through; what was kept goes first, in the order it came. */
    fun ready(onUrl: (String) -> Unit, onQuit: () -> Unit) {
        while (true) {
            val (urls, leave) = synchronized(this) {
                val k = kept.toList()
                kept.clear()
                val q = quit
                quit = false
                if (k.isEmpty()) { this.onUrl = onUrl; this.onQuit = onQuit }
                k to q
            }
            if (leave) onQuit()
            if (urls.isEmpty()) return
            // Two presses of the icon are one wish: a plain summon is not repeated.
            urls.distinct().forEach(onUrl)
        }
    }
}
