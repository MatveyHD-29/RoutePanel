package com.routepanel.android.ui

import android.app.Activity
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CornerBasedShape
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

// Exact Rift Desktop palette synced with windows/ui/styles.css
val RpDarkPage = Color(0xFF090B0F)       // --ground-page
val RpDarkCream = Color(0xFF0D1016)      // --ground-stage
val RpDarkPanel = Color(0xFF1A202C)      // --surface-panel
val RpDarkCard = Color(0xFF131720)       // --surface-card
val RpDarkElevated = Color(0xFF181D28)   // --surface-elevated
val RpDarkLine = Color(0x1FFFFFFF)       // --line-card (rgba(255,255,255,0.12))
val RpDarkLineStrong = Color(0x29FFFFFF) // --line-control (rgba(255,255,255,0.16))
val RpDarkAccent = Color(0xFF3B82F6)     // --accent-dot
val RpDarkInk = Color(0xFFF3F5F8)        // --ink-primary
val RpDarkSecondary = Color(0xFFADB6C8)  // --ink-secondary
val RpDarkMuted = Color(0xFF848FA3)      // --ink-muted

val RpLightPage = Color(0xFFF3F4F7)      // --ground-page
val RpLightCream = Color(0xFFF5F7FB)     // --ground-stage
val RpLightPanel = Color(0xFFECEFF5)     // --surface-panel
val RpLightCard = Color(0xFFFFFFFF)      // --surface-card
val RpLightElevated = Color(0xFFFFFFFF)  // --surface-elevated
val RpLightLine = Color(0x140F172A)      // --line-card (rgba(15,23,42,0.08))
val RpLightLineStrong = Color(0x240F172A)// --line-control (rgba(15,23,42,0.14))
val RpLightAccent = Color(0xFF2563EB)    // --accent-dot
val RpLightInk = Color(0xFF0F172A)       // --ink-primary
val RpLightSecondary = Color(0xFF566074) // --ink-secondary
val RpLightMuted = Color(0xFF848E9F)     // --ink-muted

val RpOk = Color(0xFF16A34A)
val RpOkDark = Color(0xFF22C55E)
val RpWarn = Color(0xFFD97706)
val RpWarnDark = Color(0xFFF59E0B)
val RpErr = Color(0xFFDC2626)
val RpErrDark = Color(0xFFF87171)

// Unified Rift radius scale (windows/ui/styles.css)
object RiftRadius {
    val Panel = 18.dp
    val Card = 14.dp
    val Control = 10.dp
    val Small = 8.dp
    val Pill = 999.dp
}

data class RpPalette(
    val isDark: Boolean,
    val page: Color,
    val cream: Color,
    val panel: Color,
    val card: Color,
    val elevated: Color,
    val line: Color,
    val lineStrong: Color,
    val ink: Color,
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
    val navActiveInk: Color,
    val glassBg: Color,
    val glassDockBg: Color,
    val glassBorder: Color,
    val glassSegmentActive: Color
)

fun rpPalette(dark: Boolean): RpPalette = if (dark) {
    RpPalette(
        isDark = true,
        page = RpDarkPage,
        cream = RpDarkCream,
        panel = RpDarkPanel,
        card = RpDarkCard,
        elevated = RpDarkElevated,
        line = RpDarkLine,
        lineStrong = RpDarkLineStrong,
        ink = RpDarkInk,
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
        navActiveInk = Color(0xFF60A5FA),
        glassBg = Color(0xE60F131C),
        glassDockBg = Color(0xE80D1016),
        glassBorder = Color(0x2EFFFFFF),
        glassSegmentActive = Color(0xFF1B212E)
    )
} else {
    RpPalette(
        isDark = false,
        page = RpLightPage,
        cream = RpLightCream,
        panel = RpLightPanel,
        card = RpLightCard,
        elevated = RpLightElevated,
        line = RpLightLine,
        lineStrong = RpLightLineStrong,
        ink = RpLightInk,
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
        navActiveInk = Color(0xFF2563EB),
        glassBg = Color(0xEBFFFFFF),
        glassDockBg = Color(0xF5FFFFFF),
        glassBorder = Color(0x140F172A),
        glassSegmentActive = Color(0xFFFFFFFF)
    )
}

fun countryCodeToFlagEmoji(code: String): String {
    val clean = code.trim().uppercase()
    if (clean.length != 2 || !clean[0].isLetter() || !clean[1].isLetter()) return ""
    val first = 0x1F1E6 + (clean[0].code - 'A'.code)
    val second = 0x1F1E6 + (clean[1].code - 'A'.code)
    return String(Character.toChars(first)) + String(Character.toChars(second))
}

val LocalGlassBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
fun RpGlassPill(
    p: RpPalette,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(999.dp),
    color: Color = p.glassBg,
    borderColor: Color = p.glassBorder,
    borderWidth: Dp = 1.dp,
    blurRadius: Dp = 4.dp,
    scrimAlpha: Float = 0.20f,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val backdrop = LocalGlassBackdrop.current
    val inPreview = LocalInspectionMode.current
    val useRealLiquidGlass = backdrop != null && !inPreview &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        shape is CornerBasedShape

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.965f else 1f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMedium),
        label = "glass_press_scale"
    )
    val pressGlow by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 1f else 0f,
        animationSpec = tween(140),
        label = "glass_press_glow"
    )

    val clickMod = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
        )
    } else Modifier

    val glassMod = if (useRealLiquidGlass) {
        // Real Kyant0/AndroidLiquidGlass: crystal-clear convex lens + chromatic aberration + built-in specular Highlight
        val surfaceTint = if (p.isDark) Color(0xFF0E1420).copy(alpha = scrimAlpha) else Color(0xFFFFFFFF).copy(alpha = (scrimAlpha + 0.14f).coerceAtMost(0.45f))
        modifier
            .drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                highlight = { Highlight.Default },
                effects = {
                    vibrancy()
                    blur(blurRadius.toPx())
                    lens(
                        refractionHeight = 16.dp.toPx(),
                        refractionAmount = 32.dp.toPx(),
                        depthEffect = true,
                        chromaticAberration = true
                    )
                },
                layerBlock = {
                    scaleX = pressScale
                    scaleY = pressScale
                },
                onDrawSurface = {
                    drawRect(surfaceTint)
                    if (pressGlow > 0.01f) {
                        drawRect(Color.White.copy(alpha = 0.16f * pressGlow))
                    }
                }
            )
            .then(clickMod)
    } else {
        // Graceful fallback for Android < 12 & static Compose Preview (diamond droplet 340deg specular + rainbow)
        modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(shape)
            .background(color, shape)
            .drawWithContent {
                val w = size.width
                val h = size.height
                val lightStart = Offset(w * 0.28f, 0f)
                val lightEnd = Offset(w * 0.72f, h)

                drawRect(
                    brush = Brush.linearGradient(
                        0.0f to Color.White.copy(alpha = if (p.isDark) 0.18f else 0.65f),
                        0.18f to Color.White.copy(alpha = if (p.isDark) 0.04f else 0.20f),
                        0.50f to Color.Transparent,
                        0.84f to Color(0xFF93C5FD).copy(alpha = if (p.isDark) 0.05f else 0.08f),
                        1.0f to Color.White.copy(alpha = if (p.isDark) 0.11f else 0.35f),
                        start = lightStart,
                        end = lightEnd
                    )
                )

                val rainbowInset = 1.8.dp.toPx()
                val rainbowBrush = Brush.linearGradient(
                    0.0f to Color(0xFF60E2FF).copy(alpha = if (p.isDark) 0.26f else 0.22f),
                    0.22f to Color(0xFF5478FF).copy(alpha = if (p.isDark) 0.20f else 0.18f),
                    0.48f to Color.Transparent,
                    0.76f to Color(0xFFFFD048).copy(alpha = if (p.isDark) 0.18f else 0.16f),
                    1.0f to Color(0xFFFF5446).copy(alpha = if (p.isDark) 0.22f else 0.18f),
                    start = Offset(w * 0.12f, 0f),
                    end = Offset(w * 0.88f, h)
                )
                drawOutline(
                    outline = shape.createOutline(size, layoutDirection, this),
                    brush = rainbowBrush,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = rainbowInset * 1.4f)
                )

                drawContent()

                if (pressGlow > 0.01f) {
                    drawRect(
                        brush = Brush.radialGradient(
                            0.0f to Color.White.copy(alpha = 0.18f * pressGlow),
                            0.7f to Color.White.copy(alpha = 0.05f * pressGlow),
                            1.0f to Color.Transparent,
                            center = center,
                            radius = size.maxDimension * 0.65f
                        )
                    )
                }

                val specularRim = Brush.linearGradient(
                    0.0f to Color.White.copy(alpha = if (p.isDark) 0.70f else 0.96f),
                    0.24f to Color(0xFFD7F0FF).copy(alpha = if (p.isDark) 0.26f else 0.55f),
                    0.50f to borderColor.copy(alpha = if (p.isDark) 0.10f else 0.18f),
                    0.78f to Color(0xFF93C5FD).copy(alpha = if (p.isDark) 0.22f else 0.28f),
                    1.0f to Color.White.copy(alpha = if (p.isDark) 0.42f else 0.72f),
                    start = lightStart,
                    end = lightEnd
                )
                drawOutline(
                    outline = shape.createOutline(size, layoutDirection, this),
                    brush = specularRim,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = (borderWidth * 1.15f).toPx())
                )
            }
            .then(clickMod)
    }

    Box(modifier = glassMod) {
        content()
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
    val haptic = LocalHapticFeedback.current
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
                    dampingRatio = 0.78f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "seg_offset"
            )
            val activeRim = remember(p.isDark) {
                Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = if (p.isDark) 0.45f else 0.85f),
                    0.5f to Color.White.copy(alpha = 0.10f),
                    1.0f to Color.White.copy(alpha = 0.22f)
                )
            }
            val segBackdrop = LocalGlassBackdrop.current
            val inPreview = LocalInspectionMode.current
            val pillShape = RoundedCornerShape(999.dp)
            val activePillMod = if (segBackdrop != null && !inPreview && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier
                    .offset(x = indicatorOffset)
                    .width(segWidth)
                    .fillMaxHeight()
                    .drawBackdrop(
                        backdrop = segBackdrop,
                        shape = { pillShape },
                        highlight = { Highlight.Default },
                        effects = {
                            vibrancy()
                            blur(2.dp.toPx())
                            lens(
                                refractionHeight = 10.dp.toPx(),
                                refractionAmount = 22.dp.toPx(),
                                depthEffect = true,
                                chromaticAberration = true
                            )
                        },
                        onDrawSurface = {
                            drawRect(if (p.isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.52f))
                        }
                    )
            } else {
                Modifier
                    .offset(x = indicatorOffset)
                    .width(segWidth)
                    .fillMaxHeight()
                    .clip(pillShape)
                    .background(p.glassSegmentActive)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.White.copy(alpha = if (p.isDark) 0.14f else 0.45f),
                            0.5f to Color.Transparent,
                            1.0f to Color.White.copy(alpha = 0.04f)
                        )
                    )
                    .border(0.8.dp, activeRim, pillShape)
            }
            // Sliding Liquid Glass active capsule
            Box(activePillMod)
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
                                onClick = {
                                    if (!isSelected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(key)
                                }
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
