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
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Incremented on tab/section switches so all visible RiftText / CipherRevealText elements
 * perform a synchronized Windows effects.js-style cipher decode sweep.
 */
val LocalRiftRevealEpoch = compositionLocalOf { 0 }

private val RIFT_CIPHER_GLYPHS = charArrayOf('·', ':', '/', '_', '-', '0', '1', 'a', 'c', 'e', 'o', 'x')
private var lastRiftWaveMode = -1

private fun easeOutCubic(t: Float): Float {
    val inv = 1f - t.coerceIn(0f, 1f)
    return 1f - inv * inv * inv
}

private fun pickRiftWaveMode(): Int {
    // Exact 1:1 port of windows/ui/effects.js pickWaveMode():
    // 0 = edges-to-middle, 1 = right-to-left, 2 = 2-3 random off-center focal clusters
    val r = Random.nextFloat()
    var mode = when {
        r < 0.30f -> 0
        r < 0.55f -> 1
        else -> 2
    }
    if (mode == lastRiftWaveMode && Random.nextFloat() < 0.75f) {
        mode = (mode + 1 + if (Random.nextBoolean()) 0 else 1) % 3
    }
    lastRiftWaveMode = mode
    return mode
}

private fun buildRiftClusterThresholds(text: String): FloatArray {
    // Exact 1:1 port of windows/ui/effects.js buildClusterThresholds()
    val len = text.length
    val thresholds = FloatArray(len)
    if (len == 0) return thresholds

    val mode = pickRiftWaveMode()
    val lastIdx = (len - 1).coerceAtLeast(1)
    val focals = IntArray(3)
    var focalCount = 0

    when (mode) {
        0 -> {
            // Edges-to-middle: seeds near both start and end
            focals[focalCount++] = if (Random.nextFloat() < 0.35f && len > 4) 1 else 0
            focals[focalCount++] = if (Random.nextFloat() < 0.35f && len > 4) len - 2 else len - 1
        }
        1 -> {
            // Right-to-left: primary focal at right edge (+ optional secondary right-side pocket)
            focals[focalCount++] = len - 1
            if (len >= 12 && Random.nextFloat() < 0.55f) {
                focals[focalCount++] = (lastIdx * (0.58f + Random.nextFloat() * 0.16f)).roundToInt()
            }
        }
        else -> {
            // 2-3 random focal points biased away from dead center (start, end, off-center pockets)
            val count = if (len >= 9) 3 else 2
            val startRange = (len * 0.24f).roundToInt().coerceAtLeast(1)
            val startSeed = Random.nextInt(startRange)
            val endSeed = (len - 1 - Random.nextInt(startRange)).coerceAtLeast(0)
            focals[focalCount++] = startSeed
            focals[focalCount++] = endSeed
            if (count == 3) {
                val frac = if (Random.nextBoolean()) {
                    0.22f + Random.nextFloat() * 0.18f
                } else {
                    0.60f + Random.nextFloat() * 0.18f
                }
                focals[focalCount++] = (lastIdx * frac).roundToInt()
            }
        }
    }

    val clusterSize = if (Random.nextBoolean()) 2 else 3
    val clusterCount = ceil(len.toDouble() / clusterSize.toDouble()).toInt().coerceAtLeast(1)
    val clusterJitter = FloatArray(clusterCount) { (Random.nextFloat() - 0.5f) * 0.16f }

    val dists = FloatArray(len)
    var maxDist = 0f
    for (i in 0 until len) {
        var minD = Float.POSITIVE_INFINITY
        for (f in 0 until focalCount) {
            val d = abs(i - focals[f]).toFloat()
            if (d < minD) minD = d
        }
        dists[i] = minD
        if (minD > maxDist) maxDist = minD
    }

    val denom = if (maxDist > 0f) maxDist else 1f
    for (i in 0 until len) {
        val ch = text[i]
        if (ch == ' ' || ch == '\n' || ch == '·' || ch == ':' || ch == ',' || ch == '°' || ch == '—' || !ch.isLetterOrDigit()) {
            thresholds[i] = 0f
            continue
        }
        val norm = dists[i] / denom
        val cj = clusterJitter[i / clusterSize]
        val microJitter = (Random.nextFloat() - 0.5f) * 0.08f
        thresholds[i] = when {
            dists[i] <= 0.75f || norm <= 0.16f -> 0f
            norm >= 0.80f -> (0.72f + (norm - 0.80f) * 1.15f + cj * 0.45f + microJitter).coerceIn(0.68f, 0.97f)
            else -> {
                val wave = 0.14f + ((norm - 0.16f) / 0.64f) * 0.56f
                (wave + cj + microJitter).coerceIn(0.08f, 0.92f)
            }
        }
    }
    return thresholds
}

/**
 * Exact 1:1 port of windows/ui/effects.js cluster/focal cipher reveal (edges-to-middle,
 * right-to-left, and 2-3 off-center focal clusters with cohesive 2-3 char fragments).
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
        val jitter = ((Random.nextFloat() - 0.5f) * 24f).roundToInt()
        val autoDur = (368 + (text.length * 4.4f).roundToInt() + jitter).coerceIn(360, 460).toLong()
        val dur = RiftGlobeConfig.scaledDuration(maxOf(durationMs, autoDur), scale)
        if (dur <= 0L) {
            displayed = text
            return@LaunchedEffect
        }
        if (delayMs > 0L) {
            delay(RiftGlobeConfig.scaledDuration(delayMs, scale))
        }
        val thresholds = buildRiftClusterThresholds(text)
        val glyphSeeds = IntArray(text.length) { Random.nextInt(RIFT_CIPHER_GLYPHS.size) }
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
                        if (p >= thresholds[i]) {
                            sb.append(ch)
                        } else {
                            sb.append(RIFT_CIPHER_GLYPHS[(glyphSeeds[i] + tick * 3 + i) % RIFT_CIPHER_GLYPHS.size])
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
