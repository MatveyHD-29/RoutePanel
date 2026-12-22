package com.routepanel.android.ui

import android.content.Context
import android.provider.Settings
import kotlin.math.pow

/**
 * Single source of truth for Rift globe & power-ring animation constants on Android,
 * synced 1:1 with windows/ui/globe.js and windows/ui/app.js.
 */
object RiftGlobeConfig {
    // Camera zoom factors (matches windows/ui/globe.js)
    const val IDLE_ZOOM: Float = 1.0f
    const val CONNECTED_ZOOM: Float = 1.42f

    // Power ring transition & pulse (matches windows/ui/app.js + styles.css)
    const val POWER_TRANSITION_MS: Long = 300L
    const val POWER_PULSE_MS: Int = 1200

    // Symmetric transition timings (matches windows/ui/globe.js)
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

    // Disconnect synchronized home + pins reveal window inside disc_glitch
    const val DISC_REVEAL_START: Float = 0.24f
    const val DISC_REVEAL_SPAN: Float = 0.68f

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
        val c = t.coerceIn(0f, 1f)
        return 1f - (1f - c).pow(3)
    }

    fun easeInOutCubic(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return if (c < 0.5f) {
            4f * c * c * c
        } else {
            1f - (-2f * c + 2f).pow(3) / 2f
        }
    }

    fun glitchEnvelope(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        if (p <= GLITCH_HOLD_RATIO) {
            return 0.94f + 0.06f * kotlin.math.sin((p / GLITCH_HOLD_RATIO) * kotlin.math.PI.toFloat())
        }
        val k = ((p - GLITCH_HOLD_RATIO) / (1f - GLITCH_HOLD_RATIO)).coerceIn(0f, 1f)
        return (1f - k).pow(GLITCH_DECAY_POWER)
    }
}
