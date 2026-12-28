package com.muzrc.alkimiamy.core.haptics

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Tactile feedback controller compatible with Android 8.0 (API 26) through Android 14+.
 * Respects the user's haptics toggle and silently no-ops on devices without a vibrator.
 */
class HapticManager(
    context: Context,
    private val isEnabledProvider: () -> Boolean
) {

    private val vibrator: Vibrator? = resolveVibrator(context.applicationContext)

    fun tap() {
        oneShot(durationMs = 12L, amplitude = 55)
    }

    fun pickup() {
        oneShot(durationMs = 14L, amplitude = 68)
    }

    fun merge() {
        waveform(
            timings = longArrayOf(0L, 16L, 28L, 26L),
            amplitudes = intArrayOf(0, 80, 0, 130)
        )
    }

    fun discovery() {
        waveform(
            timings = longArrayOf(0L, 18L, 35L, 24L, 35L, 42L),
            amplitudes = intArrayOf(0, 90, 0, 140, 0, 210)
        )
    }

    fun medalClaim(tier: Int) {
        when (tier.coerceIn(1, 5)) {
            1 -> waveform(
                timings = longArrayOf(0L, 22L, 35L, 32L),
                amplitudes = intArrayOf(0, 100, 0, 150)
            )
            2 -> waveform(
                timings = longArrayOf(0L, 20L, 30L, 28L, 30L, 38L),
                amplitudes = intArrayOf(0, 110, 0, 150, 0, 185)
            )
            3 -> waveform(
                timings = longArrayOf(0L, 24L, 28L, 32L, 28L, 48L),
                amplitudes = intArrayOf(0, 120, 0, 175, 0, 225)
            )
            4 -> waveform(
                timings = longArrayOf(0L, 20L, 24L, 28L, 24L, 36L, 24L, 54L),
                amplitudes = intArrayOf(0, 115, 0, 165, 0, 205, 0, 240)
            )
            else -> waveform(
                timings = longArrayOf(0L, 24L, 24L, 32L, 24L, 42L, 26L, 65L),
                amplitudes = intArrayOf(0, 130, 0, 180, 0, 220, 0, 255)
            )
        }
    }

    fun sweep() {
        waveform(
            timings = longArrayOf(0L, 14L, 24L, 14L),
            amplitudes = intArrayOf(0, 75, 0, 60)
        )
    }

    fun error() {
        oneShot(durationMs = 28L, amplitude = 95)
    }

    fun triggerByName(type: String) {
        when (type.trim().lowercase()) {
            "tap" -> tap()
            "pickup" -> pickup()
            "merge" -> merge()
            "discovery" -> discovery()
            "sweep" -> sweep()
            "error" -> error()
            "medal1" -> medalClaim(1)
            "medal2" -> medalClaim(2)
            "medal3" -> medalClaim(3)
            "medal4" -> medalClaim(4)
            "medal5" -> medalClaim(5)
            else -> tap()
        }
    }

    private fun oneShot(durationMs: Long, amplitude: Int) {
        if (!isEnabledProvider()) return
        val vib = vibrator ?: return
        if (!vib.hasVibrator()) return
        try {
            val safeAmp = if (vib.hasAmplitudeControl()) {
                amplitude.coerceIn(1, 255)
            } else {
                VibrationEffect.DEFAULT_AMPLITUDE
            }
            vib.vibrate(VibrationEffect.createOneShot(durationMs, safeAmp))
        } catch (_: Exception) {
            // Ignore hardware/OEM vibrator exceptions
        }
    }

    private fun waveform(timings: LongArray, amplitudes: IntArray) {
        if (!isEnabledProvider()) return
        val vib = vibrator ?: return
        if (!vib.hasVibrator()) return
        try {
            val effect = if (vib.hasAmplitudeControl()) {
                VibrationEffect.createWaveform(timings, amplitudes, -1)
            } else {
                VibrationEffect.createWaveform(timings, -1)
            }
            vib.vibrate(effect)
        } catch (_: Exception) {
            // Ignore hardware/OEM vibrator exceptions
        }
    }

    companion object {
        @Suppress("DEPRECATION")
        private fun resolveVibrator(context: Context): Vibrator? {
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    manager?.defaultVibrator
                } else {
                    context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}
