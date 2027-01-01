package com.silencelen.huginn

import android.app.Application
import android.os.SystemClock
import android.util.Log
import com.silencelen.huginn.data.NotSentWords
import com.silencelen.huginn.data.ServerClock
import com.silencelen.huginn.share.ShareRuntime

/**
 * The app's process. Its start is every process start, in front or not: the
 * app opened, a push, the alert service, a restart in the background.
 */
open class HuginnApplication : Application() {
    /**
     * What was sent to something that is not there any more: no box has those words. ⚠ ONE FOR ALL WINDOWS. The app can be open twice, each with a model of
     * its own that writes the store as it knows it: the one wiped what the other had said, or brought back what had been read there.
     */
    val notSent = NotSentWords()

    override fun onCreate() {
        super.onCreate()
        // It goes on while the phone sleeps, and nobody can put it right. A push can wake the app before the server has said anything.
        val kept = getSharedPreferences("server-clock", MODE_PRIVATE)
        ServerClock.app.runsBy(SystemClock::elapsedRealtime, sleeps = false)
        ServerClock.app.startsWith(kept.getLong("ahead", 0)) { kept.edit().putLong("ahead", it).apply() }
        try {
            startUp()
        } catch (e: Throwable) {
            Log.w("huginn-share", "share start-up did not run: ${e.message}")
        }
    }

    /**
     * A screen share this phone was capturing when its last process died is
     * stopped now (one GET /v1/shares, in the background), not only once the app
     * is next on screen. Never resumed.
     *
     * It runs on ShareRuntime's process-wide scope. A Robolectric test makes a
     * new Application for every test in one process, so a test's Application
     * (`@Config(application = …)`) overrides this, with ShareStartUp on a scope of
     * its own or with nothing, and no test runs into the next.
     */
    protected open fun startUp() = ShareRuntime.startUp(this)
}
