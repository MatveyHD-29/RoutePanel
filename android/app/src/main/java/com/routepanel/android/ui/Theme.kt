package com.routepanel.android.ui

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

// Exact Rift matte surface & ink tokens synced 1:1 with windows/ui/styles.css
val RpDarkPage = Color(0xFF090B0F)        // --ground-page
val RpDarkStage = Color(0xFF0D1016)       // --ground-stage
val RpDarkPanel = Color(0xFF1A202C)       // --surface-panel
val RpDarkCard = Color(0xFF131720)        // --surface-card
val RpDarkElevated = Color(0xFF181D28)    // --surface-elevated
val RpDarkInput = Color(0xFF0F131B)       // --surface-input
val RpDarkHover = Color(0xFF1B212E)       // --surface-hover
val RpDarkLineSubtle = Color(0x14FFFFFF)  // --line-rail   (rgba(255,255,255,0.08))
val RpDarkLine = Color(0x1AFFFFFF)        // --line-subtle (rgba(255,255,255,0.10))
val RpDarkLineStrong = Color(0x26FFFFFF)  // --line-control(rgba(255,255,255,0.15))
val RpDarkInk = Color(0xFFF3F5F8)         // --ink-primary
val RpDarkInkStrong = Color(0xFFFFFFFF)   // --ink-strong
val RpDarkSecondary = Color(0xFFADB6C8)   // --ink-secondary
val RpDarkMuted = Color(0xFF848FA3)       // --ink-muted
val RpDarkAccent = Color(0xFF3B82F6)      // --accent-dot

val RpLightPage = Color(0xFFF3F4F7)       // --ground-page
val RpLightStage = Color(0xFFF5F7FB)      // --ground-stage
val RpLightPanel = Color(0xFFECEFF5)      // --surface-panel
val RpLightCard = Color(0xFFFFFFFF)       // --surface-card
val RpLightElevated = Color(0xFFFFFFFF)   // --surface-elevated
val RpLightInput = Color(0xFFFFFFFF)      // --surface-input
val RpLightHover = Color(0xFFF1F4F9)      // --surface-hover
val RpLightLineSubtle = Color(0x140F172A) // --line-subtle (rgba(15,23,42,0.08))
val RpLightLine = Color(0x140F172A)       // --line-card   (rgba(15,23,42,0.08))
val RpLightLineStrong = Color(0x240F172A) // --line-control(rgba(15,23,42,0.14))
val RpLightInk = Color(0xFF0F172A)        // --ink-primary
val RpLightInkStrong = Color(0xFF090D16)  // --ink-strong
val RpLightSecondary = Color(0xFF566074)  // --ink-secondary
val RpLightMuted = Color(0xFF848E9F)      // --ink-muted
val RpLightAccent = Color(0xFF2563EB)     // --accent-dot

// Semantic state colors synced with windows/ui/styles.css
val RpOk = Color(0xFF16A34A)              // --ok (light)
val RpOkDark = Color(0xFF22C55E)          // --ok (dark)
val RpWarn = Color(0xFFD97706)            // --warn (light)
val RpWarnDark = Color(0xFFF59E0B)        // --warn (dark)
val RpErr = Color(0xFFDC2626)             // --error (light)
val RpErrDark = Color(0xFFF87171)         // --error (dark)

// Unified Rift mobile radius scale synced 1:1 with styles.css (@media max-width: 768px)
object RiftRadius {
    val Panel = 16.dp   // --radius-panel (mobile)
    val Card = 12.dp    // --radius-card  (mobile)
    val Control = 10.dp // --radius-control
    val Small = 8.dp    // --radius-sm
    val Xs = 5.dp       // --radius-xs
    val Pill = 999.dp   // --radius-pill
}

data class RpPalette(
    val isDark: Boolean,
    val page: Color,
    val stage: Color,
    val panel: Color,
    val card: Color,
    val elevated: Color,
    val input: Color,
    val hover: Color,
    val lineSubtle: Color,
    val line: Color,
    val lineStrong: Color,
    val ink: Color,
    val inkStrong: Color,
    val secondary: Color,
    val muted: Color,
    val controlBg: Color,
    val controlFg: Color,
    val accent: Color,
    val ok: Color,
    val warn: Color,
    val err: Color,
    val navActiveBg: Color,
    val navActiveBorder: Color,
    val navActiveInk: Color
)

fun rpPalette(dark: Boolean): RpPalette = if (dark) {
    RpPalette(
        isDark = true,
        page = RpDarkPage,
        stage = RpDarkStage,
        panel = RpDarkPanel,
        card = RpDarkCard,
        elevated = RpDarkElevated,
        input = RpDarkInput,
        hover = RpDarkHover,
        lineSubtle = RpDarkLineSubtle,
        line = RpDarkLine,
        lineStrong = RpDarkLineStrong,
        ink = RpDarkInk,
        inkStrong = RpDarkInkStrong,
        secondary = RpDarkSecondary,
        muted = RpDarkMuted,
        controlBg = Color(0xFFF3F4F6),
        controlFg = Color(0xFF0A0B0E),
        accent = RpDarkAccent,
        ok = RpOkDark,
        warn = RpWarnDark,
        err = RpErrDark,
        navActiveBg = Color(0x263B82F6),
        navActiveBorder = Color(0x6B3B82F6),
        navActiveInk = Color(0xFF60A5FA)
    )
} else {
    RpPalette(
        isDark = false,
        page = RpLightPage,
        stage = RpLightStage,
        panel = RpLightPanel,
        card = RpLightCard,
        elevated = RpLightElevated,
        input = RpLightInput,
        hover = RpLightHover,
        lineSubtle = RpLightLineSubtle,
        line = RpLightLine,
        lineStrong = RpLightLineStrong,
        ink = RpLightInk,
        inkStrong = RpLightInkStrong,
        secondary = RpLightSecondary,
        muted = RpLightMuted,
        controlBg = Color(0xFF111318),
        controlFg = Color(0xFFFFFFFF),
        accent = RpLightAccent,
        ok = RpOk,
        warn = RpWarn,
        err = RpErr,
        navActiveBg = Color(0x1A2563EB),
        navActiveBorder = Color(0x3D2563EB),
        navActiveInk = Color(0xFF2563EB)
    )
}

fun countryCodeToFlagEmoji(code: String): String {
    val clean = code.trim().uppercase()
    if (clean.length != 2 || !clean[0].isLetter() || !clean[1].isLetter()) return ""
    val first = 0x1F1E6 + (clean[0].code - 'A'.code)
    val second = 0x1F1E6 + (clean[1].code - 'A'.code)
    return String(Character.toChars(first)) + String(Character.toChars(second))
}

/**
 * Flat matte Rift segmented control (no blur, no glass gradients, crisp 1dp border).
 */
@Composable
fun RiftSegmentedControl(
    p: RpPalette,
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    icons: Map<String, androidx.compose.ui.graphics.vector.ImageVector> = emptyMap()
) {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val reducedMotion = !inPreview && RiftGlobeConfig.isReducedMotion(context)
    val selectedIndex = options.indexOfFirst { it.first == selectedKey }.coerceAtLeast(0)
    val haptic = LocalHapticFeedback.current

    Surface(
        modifier = modifier.height(42.dp),
        shape = RoundedCornerShape(RiftRadius.Control),
        color = p.panel,
        border = BorderStroke(1.dp, p.line)
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(3.dp)
        ) {
            val count = options.size.coerceAtLeast(1)
            val segWidth = maxWidth / count
            val indicatorOffset by animateDpAsState(
                targetValue = segWidth * selectedIndex,
                animationSpec = tween(if (reducedMotion) 0 else 180),
                label = "rift_seg_offset"
            )
            val itemShape = RoundedCornerShape(RiftRadius.Small)
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(segWidth)
                    .fillMaxHeight()
                    .clip(itemShape)
                    .background(p.card)
                    .border(1.dp, p.lineStrong, itemShape)
            )
            Row(Modifier.fillMaxSize()) {
                options.forEach { (key, title) ->
                    val isSelected = key == selectedKey ||
                        (selectedIndex == 0 && key == options.first().first && options.none { it.first == selectedKey })
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) p.ink else p.muted,
                        animationSpec = tween(if (reducedMotion) 0 else 140),
                        label = "rift_seg_text"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(itemShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    if (!isSelected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(key)
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        val icon = icons[key]
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (icon != null) {
                                Icon(icon, null, Modifier.size(14.dp), tint = textColor)
                            }
                            Text(
                                text = title,
                                fontSize = 12.5.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = textColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

private val DarkScheme = darkColorScheme(
    primary = RpDarkAccent,
    onPrimary = Color.White,
    background = RpDarkPage,
    onBackground = RpDarkInk,
    surface = RpDarkCard,
    onSurface = RpDarkInk,
    surfaceVariant = RpDarkPanel,
    onSurfaceVariant = RpDarkMuted,
    outline = RpDarkLine,
    error = RpErrDark
)

private val LightScheme = lightColorScheme(
    primary = RpLightAccent,
    onPrimary = Color.White,
    background = RpLightPage,
    onBackground = RpLightInk,
    surface = RpLightCard,
    onSurface = RpLightInk,
    surfaceVariant = RpLightPanel,
    onSurfaceVariant = RpLightMuted,
    outline = RpLightLine,
    error = RpErr
)

@Composable
fun RoutePanelTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val bgColor = if (darkTheme) RpDarkPage else RpLightPage
            @Suppress("DEPRECATION")
            window.statusBarColor = bgColor.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = bgColor.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        content = content
    )
}
