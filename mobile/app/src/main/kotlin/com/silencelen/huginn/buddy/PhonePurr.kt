package com.silencelen.huginn.buddy

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.silencelen.huginn.ui.buddy.BuddyPurr

/**
 * The phone trembles softly in the hand that strokes the buddy, about as often in a second as a purr is heard to. It counts as the
 * answer to a touch: a phone that is set not to give any stays still.
 *
 * ⚠ IT ENDS BY ITSELF. The motor is only ever told of the next few seconds, and told again for as long as that goes on: were nobody
 * there any more to end it, it would not go on for ever. An app that is out of sight ends it at once.
 */
internal class PhonePurr(context: Context) : BuddyPurr {
    @Suppress("DEPRECATION")
    private val vibrator: Vibrator? =
        (if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator else context.getSystemService(Vibrator::class.java))?.takeIf { it.hasVibrator() }

    private val hand = Handler(Looper.getMainLooper())
    private val goesOn = Runnable { begins() }
    private var goes = false

    /** Whether its app is before somebody: a finger that is still on the glass as that ends is no reason to go on, nor to begin again. */
    var seen = true
        set(value) { field = value; if (!value) ends() }

    @Suppress("DEPRECATION")
    override fun begins() {
        val it = vibrator?.takeIf { seen } ?: return
        hand.removeCallbacks(goesOn)
        hand.postDelayed(goesOn, AGAIN_MS)
        goes = true
        // Some makers' systems refuse this. It is seen and heard to purr all the same.
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) it.vibrate(purr(), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            else it.vibrate(purr(), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
        }
    }

    override fun ends() {
        if (!goes) return
        goes = false
        hand.removeCallbacks(goesOn)
        runCatching { vibrator?.cancel() }
    }

    private fun purr() = VibrationEffect.createWaveform(LongArray(2 * TIMES) { if (it % 2 == 0) OFF_MS else ON_MS }, -1)

    private companion object {
        const val ON_MS = 11L
        const val OFF_MS = 26L

        /** So many times it is told of at once, for about three seconds, and that again before they are over. */
        const val TIMES = 81
        const val AGAIN_MS = 2_000L
    }
}
