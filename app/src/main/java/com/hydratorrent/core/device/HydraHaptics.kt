package com.hydratorrent.core.device

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.hydratorrent.HydraTorrentApplication

/**
 * Rich tactile feedback engine leveraging Android's Linear Resonant Actuator (LRA)
 * primitives (API 30+ VibrationEffect.Composition) with tuned amplitude waveforms
 * and predefined effect fallbacks on older devices.
 */
object HydraHaptics {

    private fun getVibrator(context: Context): Vibrator? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vibratorManager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun isHapticsEnabled(context: Context): Boolean {
        return try {
            val app = context.applicationContext as? HydraTorrentApplication
            app?.settingsRepository?.settings?.value?.enableHaptics ?: true
        } catch (_: Exception) {
            true
        }
    }

    private fun dispatch(context: Context, vibrator: Vibrator, effect: VibrationEffect) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_TOUCH)
                    .build()
                vibrator.vibrate(effect, attrs)
            } else {
                vibrator.vibrate(effect)
            }
        } catch (_: Exception) {
        }
    }

    @android.annotation.SuppressLint("WrongConstant")
    private fun tryPrimitives(
        context: Context,
        vibrator: Vibrator,
        vararg primitives: Triple<Int, Float, Int>
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return try {
            val ids = primitives.map { it.first }.toIntArray()
            if (!vibrator.areAllPrimitivesSupported(*ids)) return false
            val composition = VibrationEffect.startComposition()
            for ((id, scale, delayMs) in primitives) {
                composition.addPrimitive(id, scale.coerceIn(0f, 1f), delayMs.coerceAtLeast(0))
            }
            dispatch(context, vibrator, composition.compose())
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Crisp primary button tap. */
    fun click(context: Context) {
        if (!isHapticsEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            tryPrimitives(context, vibrator, Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.72f, 0))
        ) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            dispatch(context, vibrator, VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
        } else {
            dispatch(context, vibrator, VibrationEffect.createOneShot(16L, 160))
        }
    }

    /** Feather-light detent for tabs, filter pills, and sliders. */
    fun tick(context: Context) {
        if (!isHapticsEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            tryPrimitives(context, vibrator, Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.48f, 0))
        ) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            dispatch(context, vibrator, VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        } else {
            dispatch(context, vibrator, VibrationEffect.createOneShot(9L, 110))
        }
    }

    /** Subtle rail snap when crossing a swipe threshold or snap point. */
    fun swipeDetent(context: Context) {
        if (!isHapticsEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            tryPrimitives(context, vibrator, Triple(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.55f, 0))
        ) return
        tick(context)
    }

    /** Confident heavy press for long-press multi-select and key transitions. */
    fun heavyClick(context: Context) {
        if (!isHapticsEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            tryPrimitives(context, vibrator, Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.0f, 0))
        ) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            dispatch(context, vibrator, VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
        } else {
            dispatch(context, vibrator, VibrationEffect.createOneShot(32L, 230))
        }
    }

    /** Energetic rising impulse when starting or resuming a transfer. */
    fun resumePulse(context: Context) {
        if (!isHapticsEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            tryPrimitives(
                context,
                vibrator,
                Triple(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.55f, 0),
                Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.85f, 22)
            )
        ) return
        val timings = longArrayOf(0, 18, 28, 24)
        val amplitudes = intArrayOf(0, 110, 0, 210)
        dispatch(context, vibrator, VibrationEffect.createWaveform(timings, amplitudes, -1))
    }

    /** Soft muted settle when pausing transfers. */
    fun pauseThud(context: Context) {
        if (!isHapticsEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            tryPrimitives(
                context,
                vibrator,
                Triple(VibrationEffect.Composition.PRIMITIVE_TICK, 0.65f, 0),
                Triple(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.5f, 40)
            )
        ) return
        val timings = longArrayOf(0, 22, 35, 16)
        val amplitudes = intArrayOf(0, 170, 0, 95)
        dispatch(context, vibrator, VibrationEffect.createWaveform(timings, amplitudes, -1))
    }

    /** Joyful harmonic double-rise celebration on download completion. */
    fun celebrate(context: Context) {
        if (!isHapticsEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            tryPrimitives(
                context,
                vibrator,
                Triple(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.65f, 0),
                Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.8f, 30),
                Triple(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 1.0f, 65),
                Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.0f, 25)
            )
        ) return
        val timings = longArrayOf(0, 35, 55, 65, 55, 95)
        val amplitudes = intArrayOf(0, 140, 0, 200, 0, 255)
        dispatch(context, vibrator, VibrationEffect.createWaveform(timings, amplitudes, -1))
    }

    /** Distinct warning pulse for errors, disk full, or invalid links. */
    fun warning(context: Context) {
        if (!isHapticsEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            tryPrimitives(
                context,
                vibrator,
                Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.9f, 0),
                Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.9f, 95)
            )
        ) return
        val timings = longArrayOf(0, 55, 55, 55)
        val amplitudes = intArrayOf(0, 210, 0, 210)
        dispatch(context, vibrator, VibrationEffect.createWaveform(timings, amplitudes, -1))
    }

    /** Deliberate two-stage confirmation for destructive deletions. */
    fun deleteConfirm(context: Context) {
        if (!isHapticsEnabled(context)) return
        val vibrator = getVibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            tryPrimitives(
                context,
                vibrator,
                Triple(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.8f, 0),
                Triple(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.0f, 55)
            )
        ) return
        val timings = longArrayOf(0, 28, 45, 42)
        val amplitudes = intArrayOf(0, 140, 0, 240)
        dispatch(context, vibrator, VibrationEffect.createWaveform(timings, amplitudes, -1))
    }
}
