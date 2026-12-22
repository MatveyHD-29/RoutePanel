package com.routepanel.android.ui

import android.content.Context
import android.provider.Settings
import kotlin.math.pow

/**
 * Motion & surgical glitch constants synced 1:1 with windows/ui/globe.js and windows/ui/app.js.
 */
object RiftMotion {
    // Power ring transition & pulse (windows/ui/app.js + styles.css)
    const val POWER_TRANSITION_MS: Long = 300L
    const val POWER_PULSE_MS: Int = 1200

    // Symmetric globe transition timings (windows/ui/globe.js)
    const val GLITCH_MS: Long = 390L
    const val BREAK_MS: Long = 24L
    const val CONNECT_FLY_MS: Long = 780L
    const val DISCONNECT_FLY_MS: Long = 760L
    const val REVEAL_SCRAMBLE_MS: Long = 160L
    const val REVEAL_RADAR_MS: Long = 480L

    // Surgical canvas glitch tuning (no dark veil over sphere)
    const val GLITCH_STEP_MS: Long = 36L
    const val GLITCH_HOLD_RATIO: Float = 0.28f
    const val GLITCH_DECAY_POWER: Float = 1.3f
    const val GLITCH_SLICE_MIN: Int = 2
    const val GLITCH_SLICE_MAX: Int = 4
    const val GLITCH_SLICE_HEIGHT_MIN: Float = 6f
    const val GLITCH_SLICE_HEIGHT_MAX: Float = 16f
    const val GLITCH_SHIFT_X_MIN: Float = 4f
    const val GLITCH_SHIFT_X_MAX: Float = 7.5f
    const val GLITCH_CONTOUR_ALPHA_CYAN: Float = 0.50f
    const val GLITCH_CONTOUR_ALPHA_WHITE: Float = 0.42f
    const val GLITCH_LINE_MIN: Int = 3
    const val GLITCH_LINE_MAX: Int = 5
    const val GLITCH_LINE_ALPHA_WHITE: Float = 0.44f
    const val GLITCH_LINE_ALPHA_CYAN: Float = 0.58f
    const val GLITCH_EDGE_EXTEND_MIN: Float = 6f
    const val GLITCH_EDGE_EXTEND_MAX: Float = 14f
    const val GLITCH_RIM_ALPHA: Float = 0.36f

    fun animatorDurationScale(context: Context): Float = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ).coerceAtLeast(0f)
    }.getOrDefault(1f)

    fun isReducedMotion(context: Context): Boolean = animatorDurationScale(context) <= 0.01f

    fun scaledDuration(baseMs: Long, scale: Float): Long {
        if (scale <= 0.01f) return 0L
        return (baseMs * scale).toLong().coerceAtLeast(1L)
    }

    fun easeOutCubic(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        return 1f - (1f - clamped).pow(3)
    }

    fun easeInOutCubic(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        return if (clamped < 0.5f) {
            4f * clamped * clamped * clamped
        } else {
            1f - (-2f * clamped + 2f).pow(3) / 2f
        }
    }

    fun glitchEnvelope(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        if (p <= GLITCH_HOLD_RATIO) return 1f
        val k = ((p - GLITCH_HOLD_RATIO) / (1f - GLITCH_HOLD_RATIO)).coerceIn(0f, 1f)
        return (1f - k).pow(GLITCH_DECAY_POWER)
    }
}
