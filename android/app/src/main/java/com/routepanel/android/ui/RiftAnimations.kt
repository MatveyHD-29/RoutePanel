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
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.compositionLocalOf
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
import kotlinx.coroutines.delay

/**
 * Incremented on tab/section switches so all visible RiftText / CipherRevealText elements
 * perform a synchronized Windows effects.js-style cipher decode sweep.
 */
val LocalRiftRevealEpoch = compositionLocalOf { 0 }

private val RIFT_CIPHER_GLYPHS = charArrayOf('·', ':', '/', '_', '-', '0', '1', 'a', 'c', 'e', 'o', 'x')

private fun easeOutCubic(t: Float): Float {
    val inv = 1f - t.coerceIn(0f, 1f)
    return 1f - inv * inv * inv
}

/**
 * Cipher/scramble text reveal modeled 1:1 after windows/ui/effects.js (200–280 ms, easeOutCubic),
 * triggers both on text changes AND on tab-switch reveal epochs with optional cascade delay.
 */
@Composable
fun CipherRevealText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Normal,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    tabularNums: Boolean = false,
    durationMs: Long = 400L,
    delayMs: Long = 0L,
    animateOnMount: Boolean = true,
    maxLines: Int = 1
) {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val epoch = LocalRiftRevealEpoch.current
    var displayed by remember { mutableStateOf(text) }
    var lastKey by remember { mutableStateOf(if (animateOnMount) "" else "$epoch|$text") }

    LaunchedEffect(text, epoch) {
        val key = "$epoch|$text"
        if (inPreview || text.isEmpty() || key == lastKey) {
            lastKey = key
            displayed = text
            return@LaunchedEffect
        }
        lastKey = key
        val scale = RiftGlobeConfig.animatorDurationScale(context)
        val dur = RiftGlobeConfig.scaledDuration(durationMs.coerceAtLeast(380L), scale)
        if (dur <= 0L) {
            displayed = text
            return@LaunchedEffect
        }
        if (delayMs > 0L) {
            delay(RiftGlobeConfig.scaledDuration(delayMs, scale))
        }
        var startNanos = 0L
        val len = text.length
        while (true) {
            var done = false
            withFrameNanos { frameNanos ->
                if (startNanos == 0L) startNanos = frameNanos
                val elapsedMs = (frameNanos - startNanos) / 1_000_000L
                val rawP = (elapsedMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                val p = easeOutCubic(rawP)
                if (rawP >= 1f) {
                    displayed = text
                    done = true
                } else {
                    val sb = StringBuilder(len)
                    val tick = (elapsedMs / 36L).toInt()
                    for (i in 0 until len) {
                        val ch = text[i]
                        if (!ch.isLetterOrDigit()) {
                            sb.append(ch)
                        } else {
                            val thresh = ((i.toFloat() / len.coerceAtLeast(1)) * 0.78f + 0.10f)
                            if (p >= thresh) {
                                sb.append(ch)
                            } else {
                                sb.append(RIFT_CIPHER_GLYPHS[(tick + i * 5) % RIFT_CIPHER_GLYPHS.size])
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
        letterSpacing = letterSpacing,
        maxLines = maxLines,
        softWrap = maxLines > 1,
        overflow = TextOverflow.Ellipsis,
        style = if (tabularNums) LocalTextStyle.current.copy(fontFeatureSettings = "tnum") else LocalTextStyle.current,
        modifier = modifier
    )
}

@Composable
fun RiftScrambleText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Normal,
    fontFamily: FontFamily? = null,
    tabularNums: Boolean = false,
    durationMs: Long = 220L,
    maxLines: Int = 1
) = CipherRevealText(
    text = text,
    color = color,
    fontSize = fontSize,
    modifier = modifier,
    fontWeight = fontWeight,
    fontFamily = fontFamily,
    tabularNums = tabularNums,
    durationMs = durationMs,
    maxLines = maxLines
)

/**
 * Shortens verbose official country names to clean human-readable labels for compact mobile pills.
 */
fun shortCountryName(raw: String): String {
    val s = raw.trim()
    if (s.isEmpty()) return ""
    return when (s.lowercase()) {
        "российская федерация", "russian federation" -> "Россия"
        "соединённые штаты америки", "соединенные штаты америки", "соединённые штаты",
        "соединенные штаты", "united states of america", "united states" -> "США"
        "соединённое королевство", "соединенное королевство", "united kingdom",
        "великобритания и северная ирландия" -> "Великобритания"
        "федеративная республика германия", "germany" -> "Германия"
        "республика корея", "южная корея", "south korea", "korea, republic of" -> "Южная Корея"
        "объединённые арабские эмираты", "объединенные арабские эмираты", "united arab emirates" -> "ОАЭ"
        "чешская республика", "czech republic" -> "Чехия"
        "королевство нидерландов", "netherlands" -> "Нидерланды"
        else -> s
    }
}

/**
 * Extracts a 2-letter ISO country code from a regional indicator flag emoji in [text], or returns "".
 */
fun extractFlagCountryCode(text: String): String {
    var i = 0
    while (i < text.length) {
        val cp1 = text.codePointAt(i)
        val n1 = Character.charCount(cp1)
        if (cp1 in 0x1F1E6..0x1F1FF && i + n1 < text.length) {
            val cp2 = text.codePointAt(i + n1)
            if (cp2 in 0x1F1E6..0x1F1FF) {
                val c1 = ('A'.code + (cp1 - 0x1F1E6)).toChar()
                val c2 = ('A'.code + (cp2 - 0x1F1E6)).toChar()
                return "$c1$c2"
            }
        }
        i += n1
    }
    return ""
}

/**
 * Removes leading regional indicator flag emoji (and following whitespace) so a server row
 * never displays both a flag emoji and a separate country code badge.
 */
fun stripLeadingFlag(name: String): String {
    val trimmed = name.trimStart()
    if (trimmed.isEmpty()) return trimmed
    val cp1 = trimmed.codePointAt(0)
    val n1 = Character.charCount(cp1)
    if (cp1 in 0x1F1E6..0x1F1FF && n1 < trimmed.length) {
        val cp2 = trimmed.codePointAt(n1)
        if (cp2 in 0x1F1E6..0x1F1FF) {
            val n2 = Character.charCount(cp2)
            return trimmed.substring(n1 + n2).trimStart(' ', '-', '·', '|')
        }
    }
    return trimmed
}

/**
 * Single priority source for a node's 2-letter country code:
 * 1) Flag emoji embedded in the server/subscription name (matches what the user reads);
 * 2) GeoIP countryCode fallback.
 */
fun resolveNodeCountryCode(profileName: String, geoCountryCode: String?): String {
    val fromFlag = extractFlagCountryCode(profileName)
    if (fromFlag.length == 2) return fromFlag
    val fromGeo = geoCountryCode?.trim()?.uppercase().orEmpty()
    return if (fromGeo.length == 2) fromGeo else ""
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

    val hasColor = ping != "пинг" && !isMeasuring
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(RiftRadius.Pill),
        color = bg,
        border = BorderStroke(1.dp, if (hasColor) fg.copy(alpha = if (p.isDark) 0.42f else 0.32f) else p.line)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp).alpha(pulseAlpha),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (isMeasuring) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(p.accent))
                Text("…", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = p.muted)
            } else {
                CipherRevealText(
                    text = ping,
                    color = fg,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    tabularNums = true,
                    durationMs = 200L
                )
            }
        }
    }
}
