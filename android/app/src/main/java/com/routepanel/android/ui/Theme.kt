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
        glassBg = Color(0x8A121722),
        glassDockBg = Color(0xA6101520),
        glassBorder = Color(0x33FFFFFF),
        glassSegmentActive = Color(0x945A687E)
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

val LocalGlassBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
fun RpGlassPill(
    p: RpPalette,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(999.dp),
    color: Color = p.glassBg,
    borderColor: Color = p.glassBorder,
    borderWidth: Dp = 1.dp,
    blurRadius: Dp = 6.dp,
    scrimAlpha: Float = 0.48f,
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
        // Real Kyant0/AndroidLiquidGlass live backdrop refraction + blur + chromatic dispersion + readable dark scrim + specular rim
        val surfaceTint = if (p.isDark) Color(0xFF0B0F17).copy(alpha = scrimAlpha) else Color(0xFFF8FAFC).copy(alpha = (scrimAlpha + 0.10f).coerceAtMost(0.82f))
        modifier
            .drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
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
                    // Subtle top-left 340deg specular sheen so glass catches light even over dark space
                    val lightStart = Offset(size.width * 0.28f, 0f)
                    val lightEnd = Offset(size.width * 0.72f, size.height)
                    drawRect(
                        brush = Brush.linearGradient(
                            0.0f to Color.White.copy(alpha = if (p.isDark) 0.14f else 0.45f),
                            0.25f to Color.Transparent,
                            0.80f to Color.Transparent,
                            1.0f to Color(0xFF93C5FD).copy(alpha = if (p.isDark) 0.08f else 0.10f),
                            start = lightStart,
                            end = lightEnd
                        )
                    )
                    if (pressGlow > 0.01f) {
                        drawRect(Color.White.copy(alpha = 0.16f * pressGlow))
                    }
                    // Crisp specular rim highlight on top of live refraction
                    val rim = Brush.linearGradient(
                        0.0f to Color.White.copy(alpha = if (p.isDark) 0.52f else 0.90f),
                        0.30f to Color(0xFFD7F0FF).copy(alpha = if (p.isDark) 0.18f else 0.40f),
                        0.55f to borderColor.copy(alpha = 0.10f),
                        1.0f to Color.White.copy(alpha = if (p.isDark) 0.30f else 0.55f),
                        start = lightStart,
                        end = lightEnd
                    )
                    drawOutline(
                        outline = shape.createOutline(size, layoutDirection, this),
                        brush = rim,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = (borderWidth * 1.1f).toPx())
                    )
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
            // Sliding Liquid Glass active capsule
            Box(
                Modifier
                    .offset(x = indicatorOffset)
                    .width(segWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(p.glassSegmentActive)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.White.copy(alpha = if (p.isDark) 0.14f else 0.45f),
                            0.5f to Color.Transparent,
                            1.0f to Color.White.copy(alpha = 0.04f)
                        )
                    )
                    .border(0.8.dp, activeRim, RoundedCornerShape(999.dp))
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
