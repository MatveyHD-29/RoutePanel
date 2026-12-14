package com.routepanel.android.ui

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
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
    val accent: Color
)

fun rpPalette(dark: Boolean): RpPalette = if (dark) {
    RpPalette(
        isDark = true,
        page = RpDarkPage,
        cream = RpDarkCream,
        panel = RpDarkPanel,
        card = RpDarkCard,
        line = RpDarkLine,
        lineStrong = RpDarkLineStrong,
        ink = RpDarkInk,
        muted = RpDarkMuted,
        controlBg = Color(0xFFFFFFFF),
        controlFg = Color(0xFF0F1115),
        accent = RpDarkAccent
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
        accent = RpLightAccent
    )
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
            window.navigationBarColor = (if (darkTheme) RpDarkCream else RpLightCream).toArgb()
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
