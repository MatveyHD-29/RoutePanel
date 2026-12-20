package com.routepanel.android.ui

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

// Exact RoutePanel Windows palette
val RpDarkPage = Color(0xFF0F1115)
val RpDarkCream = Color(0xFF15181E)
val RpDarkPanel = Color(0xFF171B22)
val RpDarkCard = Color(0xFF1D222C)
val RpDarkLine = Color(0xFF232834)
val RpDarkLineStrong = Color(0xFF2E3543)
val RpDarkAccent = Color(0xFF3B82F6)
val RpDarkInk = Color(0xFFF3F4F6)
val RpDarkMuted = Color(0xFF9CA3AF)

val RpLightPage = Color(0xFFFFFFFF)
val RpLightCream = Color(0xFFFFFDF0)
val RpLightPanel = Color(0xFFF5F5F5)
val RpLightCard = Color(0xFFF7F4F8)
val RpLightLine = Color(0xFFEBEBEB)
val RpLightLineStrong = Color(0xFFDDDDDD)
val RpLightAccent = Color(0xFF247BD4)
val RpLightInk = Color(0xFF080808)
val RpLightMuted = Color(0xFF666666)

val RpOk = Color(0xFF16A34A)
val RpErr = Color(0xFFDC2626)

data class RpPalette(
    val isDark: Boolean,
    val page: Color,
    val cream: Color,
    val panel: Color,
    val card: Color,
    val line: Color,
    val lineStrong: Color,
    val ink: Color,
    val muted: Color,
    val controlBg: Color,
    val controlFg: Color,
    val accent: Color,
    val glassBg: Color,
    val glassDockBg: Color,
    val glassBorder: Color,
    val glassSegmentActive: Color
)

fun rpPalette(dark: Boolean): RpPalette = if (dark) {
    RpPalette(
        isDark = true,
        page = Color(0xFF0A0D14),
        cream = RpDarkCream,
        panel = RpDarkPanel,
        card = RpDarkCard,
        line = RpDarkLine,
        lineStrong = RpDarkLineStrong,
        ink = RpDarkInk,
        muted = RpDarkMuted,
        controlBg = Color(0xFFFFFFFF),
        controlFg = Color(0xFF0F1115),
        accent = RpDarkAccent,
        glassBg = Color(0xBF181D27),
        glassDockBg = Color(0xD9151A24),
        glassBorder = Color(0x26FFFFFF),
        glassSegmentActive = Color(0xA65A6475)
    )
} else {
    RpPalette(
        isDark = false,
        page = RpLightPage,
        cream = RpLightCream,
        panel = RpLightPanel,
        card = RpLightCard,
        line = RpLightLine,
        lineStrong = RpLightLineStrong,
        ink = RpLightInk,
        muted = RpLightMuted,
        controlBg = Color(0xFF000000),
        controlFg = Color(0xFFFFFFFF),
        accent = RpLightAccent,
        glassBg = Color(0xD9FFFFFF),
        glassDockBg = Color(0xEBFFFFFF),
        glassBorder = Color(0x1F0F172A),
        glassSegmentActive = Color(0xFFE2E8F0)
    )
}

fun countryCodeToFlagEmoji(code: String): String {
    val clean = code.trim().uppercase()
    if (clean.length != 2 || !clean[0].isLetter() || !clean[1].isLetter()) return ""
    val first = 0x1F1E6 + (clean[0].code - 'A'.code)
    val second = 0x1F1E6 + (clean[1].code - 'A'.code)
    return String(Character.toChars(first)) + String(Character.toChars(second))
}

@Composable
fun RpGlassPill(
    p: RpPalette,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(999.dp),
    color: Color = p.glassBg,
    borderColor: Color = p.glassBorder,
    borderWidth: Dp = 1.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = shape,
            color = color,
            border = BorderStroke(borderWidth, borderColor),
            content = content
        )
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = color,
            border = BorderStroke(borderWidth, borderColor),
            content = content
        )
    }
}

@Composable
fun RpGlassSegmentedControl(
    p: RpPalette,
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedIndex = options.indexOfFirst { it.first == selectedKey }.coerceAtLeast(0)
    RpGlassPill(
        p = p,
        modifier = modifier.height(44.dp),
        color = p.glassBg,
        borderColor = p.glassBorder
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(4.dp)
        ) {
            val count = options.size.coerceAtLeast(1)
            val segWidth = maxWidth / count
            val indicatorOffset by animateDpAsState(
                targetValue = segWidth * selectedIndex,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "seg_offset"
            )
            // Sliding matte active capsule
            Box(
                Modifier
                    .offset(x = indicatorOffset)
                    .width(segWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(p.glassSegmentActive)
            )
            Row(Modifier.fillMaxSize()) {
                options.forEach { (key, title) ->
                    val isSelected = key == selectedKey || (selectedIndex == 0 && key == options.first().first && options.none { it.first == selectedKey })
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) (if (p.isDark) Color.White else p.ink) else p.muted,
                        animationSpec = tween(180),
                        label = "seg_text"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelect(key) }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = title,
                            fontSize = 13.sp,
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

private val DarkScheme = darkColorScheme(
    primary = RpDarkAccent,
    onPrimary = Color.White,
    background = RpDarkPage,
    onBackground = RpDarkInk,
    surface = RpDarkPage,
    onSurface = RpDarkInk,
    surfaceVariant = RpDarkCard,
    onSurfaceVariant = RpDarkMuted,
    outline = RpDarkLine,
    error = RpErr
)

private val LightScheme = lightColorScheme(
    primary = RpLightAccent,
    onPrimary = Color.White,
    background = RpLightPage,
    onBackground = RpLightInk,
    surface = RpLightPage,
    onSurface = RpLightInk,
    surfaceVariant = RpLightCard,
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
            val bgColor = if (darkTheme) Color(0xFF0A0D14) else RpLightPage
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
