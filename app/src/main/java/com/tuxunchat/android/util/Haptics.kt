package com.tuxunchat.android.util

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Feedback levels used across the whole app (see the design card). */
enum class HapticLevel { L1, L2, L3, L4 }

object HapticPatterns {
    /**
     * Waveform timings (alternating off/on, starting with a 0 ms off so
     * the first pulse starts immediately).
     * L1 tap 10 ms; L2 confirm 15+10 ms two-stage; L3 success 25 ms;
     * L4 failure three short pulses.
     */
    fun patternFor(level: HapticLevel): LongArray = when (level) {
        HapticLevel.L1 -> longArrayOf(0, 10)
        HapticLevel.L2 -> longArrayOf(0, 15, 40, 10)
        HapticLevel.L3 -> longArrayOf(0, 25)
        HapticLevel.L4 -> longArrayOf(0, 20, 40, 20, 40, 20)
    }
}

class Haptics(private val appContext: Context) {

    /** Flipped live from the settings flow; when false nothing vibrates. */
    @Volatile
    var enabled: Boolean = true

    fun perform(level: HapticLevel) {
        if (!enabled) return
        val vibrator = vibrator() ?: return
        try {
            vibrator.vibrate(
                VibrationEffect.createWaveform(HapticPatterns.patternFor(level), -1)
            )
        } catch (e: Exception) {
            // A device without a working vibrator must never break the UI.
        }
    }

    private fun vibrator(): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager =
                appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    } catch (e: Exception) {
        null
    }
}
