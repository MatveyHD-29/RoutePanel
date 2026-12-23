package com.routepanel.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val RIFT_SCRAMBLE_CHARS = charArrayOf('·', ':', '/', '_', '-', '0', '1', 'a', 'c', 'e', 'o', 'x')

/**
 * Lightweight decode/scramble text reveal (~180-220 ms), synced with desktop Rift
 * and respecting system Animator duration scale.
 */
@Composable
fun RiftScrambleText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Normal,
    fontFamily: FontFamily? = null,
    tabularNums: Boolean = false,
    durationMs: Long = 200L,
    maxLines: Int = 1
) {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    var displayed by remember { mutableStateOf(text) }
    var initialized by remember { mutableStateOf(false) }

    LaunchedEffect(text) {
        if (!initialized || inPreview || text.isEmpty()) {
            initialized = true
            displayed = text
            return@LaunchedEffect
        }
        val scale = RiftGlobeConfig.animatorDurationScale(context)
        val dur = RiftGlobeConfig.scaledDuration(durationMs, scale)
        if (dur <= 0L) {
            displayed = text
            return@LaunchedEffect
        }
        var startNanos = 0L
        val len = text.length
        while (true) {
            var done = false
            withFrameNanos { frameNanos ->
                if (startNanos == 0L) startNanos = frameNanos
                val elapsedMs = (frameNanos - startNanos) / 1_000_000L
                val p = (elapsedMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                if (p >= 1f) {
                    displayed = text
                    done = true
                } else {
                    val sb = StringBuilder(len)
                    val tick = (elapsedMs / 28L).toInt()
                    for (i in 0 until len) {
                        val ch = text[i]
                        if (!ch.isLetterOrDigit()) {
                            sb.append(ch)
                        } else {
                            val thresh = ((i.toFloat() / len.coerceAtLeast(1)) * 0.72f + 0.14f)
                            if (p >= thresh) {
                                sb.append(ch)
                            } else {
                                sb.append(RIFT_SCRAMBLE_CHARS[(tick + i * 5) % RIFT_SCRAMBLE_CHARS.size])
                            }
                        }
                    }
                    displayed = sb.toString()
                }
            }
            if (done) break
        }
    }

    Text(
        text = displayed,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        maxLines = maxLines,
        softWrap = maxLines > 1,
        overflow = TextOverflow.Ellipsis,
        style = if (tabularNums) LocalTextStyle.current.copy(fontFeatureSettings = "tnum") else LocalTextStyle.current,
        modifier = modifier
    )
}

/**
 * Smooth tabular-numeric ticker for speed, latency, traffic bytes, and session timer.
 */
@Composable
fun RiftAnimatedNumberText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Bold
) {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val reduced = inPreview || RiftGlobeConfig.isReducedMotion(context)
    val dur = if (reduced) 0 else 150

    AnimatedContent(
        targetState = text,
        transitionSpec = {
            (fadeIn(tween(dur)) + slideInVertically(tween(dur)) { it / 4 }) togetherWith
                (fadeOut(tween(dur / 2)) + slideOutVertically(tween(dur)) { -it / 4 })
        },
        label = "rift_num_ticker",
        modifier = modifier
    ) { value ->
        Text(
            text = value,
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
        )
    }
}

/**
 * Unified honest ping color thresholds across Home & Servers (<120ms green, 120-250ms amber, >250ms red).
 */
fun riftPingColors(ping: String, p: RpPalette): Pair<Color, Color> {
    val ms = ping.substringBefore(" ").toIntOrNull()
    val fg = when {
        ping == "ошибка" -> p.err
        ms != null && ms < 120 -> p.ok
        ms != null && ms <= 250 -> p.warn
        ms != null -> p.err
        else -> p.muted
    }
    val bg = when {
        ping == "ошибка" || (ms != null && ms > 250) -> p.err.copy(alpha = if (p.isDark) 0.16f else 0.11f)
        ms != null && ms < 120 -> p.ok.copy(alpha = if (p.isDark) 0.16f else 0.11f)
        ms != null -> p.warn.copy(alpha = if (p.isDark) 0.16f else 0.13f)
        else -> p.panel
    }
    return fg to bg
}

/**
 * Animated ping pill: shows subtle pulse while measuring ("…"), then smoothly reveals colored result.
 */
@Composable
fun RiftPingBadge(
    ping: String,
    p: RpPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val reduced = inPreview || RiftGlobeConfig.isReducedMotion(context)
    val isMeasuring = ping == "…"
    val (targetFg, targetBg) = riftPingColors(ping, p)
    val fg by animateColorAsState(targetFg, tween(if (reduced) 0 else 180), label = "ping_fg")
    val bg by animateColorAsState(targetBg, tween(if (reduced) 0 else 180), label = "ping_bg")

    val pulseAlpha = if (isMeasuring && !reduced) {
        val inf = rememberInfiniteTransition(label = "ping_measure_pulse")
        inf.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(520, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "ping_measure_alpha"
        ).value
    } else 1f

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(RiftRadius.Pill),
        color = bg
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp).alpha(pulseAlpha),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (isMeasuring) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(p.accent))
                Text("тест", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = p.muted)
            } else {
                RiftAnimatedNumberText(
                    text = ping,
                    color = fg,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
