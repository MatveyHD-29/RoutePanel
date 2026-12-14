package com.routepanel.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun RoutePanelLogo(style: String = "dark", size: Dp = 32.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val s = w / 100f
        val bgBrush = when (style) {
            "light" -> Brush.linearGradient(listOf(Color(0xFFFFFFFF), Color(0xFFE8EEF6)), Offset(12 * s, 8 * s), Offset(88 * s, 94 * s))
            "blue" -> Brush.linearGradient(listOf(Color(0xFF3B82F6), Color(0xFF247BD4), Color(0xFF194EA6)), Offset(12 * s, 8 * s), Offset(88 * s, 94 * s))
            "metal" -> Brush.linearGradient(listOf(Color(0xFF3A4250), Color(0xFF222731), Color(0xFF151820), Color(0xFF262C38)), Offset(8 * s, 6 * s), Offset(92 * s, 94 * s))
            else -> Brush.linearGradient(listOf(Color(0xFF1B3254), Color(0xFF0D182B)), Offset(12 * s, 8 * s), Offset(88 * s, 94 * s))
        }
        drawRoundRect(
            brush = bgBrush,
            topLeft = Offset(4 * s, 4 * s),
            size = Size(92 * s, 92 * s),
            cornerRadius = CornerRadius(24 * s, 24 * s)
        )
        if (style == "light") {
            drawRoundRect(
                color = Color(0xFFD4DFEC),
                topLeft = Offset(4 * s, 4 * s),
                size = Size(92 * s, 92 * s),
                cornerRadius = CornerRadius(24 * s, 24 * s),
                style = Stroke(width = 2.5f * s)
            )
        } else if (style == "metal") {
            drawRoundRect(
                brush = Brush.linearGradient(listOf(Color(0xB09CA3AF), Color(0x60374151), Color(0x8CCBD5E1))),
                topLeft = Offset(4 * s, 4 * s),
                size = Size(92 * s, 92 * s),
                cornerRadius = CornerRadius(24 * s, 24 * s),
                style = Stroke(width = 2.2f * s)
            )
        }

        val rBrush = when (style) {
            "light" -> Brush.linearGradient(listOf(Color(0xFF132238), Color(0xFF132238)))
            "metal" -> Brush.linearGradient(listOf(Color(0xFFFFFFFF), Color(0xFFE2E8F0), Color(0xFF94A3B8), Color(0xFFF1F5F9)), Offset(28 * s, 22 * s), Offset(72 * s, 76 * s))
            else -> Brush.linearGradient(listOf(Color(0xFFF1F5F9), Color(0xFFF1F5F9)))
        }
        val rPath = Path().apply {
            moveTo(33 * s, 72 * s)
            lineTo(33 * s, 28 * s)
            lineTo(52 * s, 28 * s)
            cubicTo(60.5f * s, 28 * s, 66.5f * s, 33.4f * s, 66.5f * s, 41.2f * s)
            cubicTo(66.5f * s, 48.8f * s, 60.8f * s, 54.4f * s, 52.5f * s, 54.4f * s)
            lineTo(49.5f * s, 54.4f * s)
        }
        drawPath(rPath, brush = rBrush, style = Stroke(width = 9.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))

        val arrBrush = when (style) {
            "light" -> Brush.linearGradient(listOf(Color(0xFF3B82F6), Color(0xFF1D63B8)), Offset(48 * s, 54 * s), Offset(72 * s, 76 * s))
            "blue" -> Brush.linearGradient(listOf(Color(0xFFBAE6FD), Color(0xFF60A5FA)), Offset(48 * s, 54 * s), Offset(72 * s, 76 * s))
            "metal" -> Brush.linearGradient(listOf(Color(0xFFA5F3FC), Color(0xFF60A5FA), Color(0xFF818CF8)), Offset(48 * s, 53 * s), Offset(73 * s, 76 * s))
            else -> Brush.linearGradient(listOf(Color(0xFF7AA2C4), Color(0xFF537FA8)), Offset(48 * s, 54 * s), Offset(72 * s, 76 * s))
        }
        drawLine(
            brush = arrBrush,
            start = Offset(49.5f * s, 54.5f * s),
            end = Offset(65 * s, 69.5f * s),
            strokeWidth = 9.2f * s,
            cap = StrokeCap.Round
        )
        val head = Path().apply {
            moveTo(71.5f * s, 57.8f * s)
            lineTo(71.5f * s, 72.8f * s)
            quadraticTo(71.5f * s, 74.8f * s, 69.5f * s, 74.8f * s)
            lineTo(54.5f * s, 74.8f * s)
            quadraticTo(52.2f * s, 74.8f * s, 53.1f * s, 71.3f * s)
            lineTo(68.1f * s, 56.3f * s)
            quadraticTo(71.5f * s, 54.5f * s, 71.5f * s, 57.8f * s)
            close()
        }
        drawPath(head, brush = arrBrush)
    }
}

val GROUP_ICON_LIST = listOf(
    "globe" to "Общее",
    "google" to "Google",
    "gemini" to "Gemini",
    "youtube" to "YouTube",
    "telegram" to "Telegram",
    "discord" to "Discord",
    "openai" to "ChatGPT / AI",
    "steam" to "Steam",
    "spotify" to "Spotify",
    "github" to "GitHub",
    "bank" to "Банки",
    "video" to "Видео",
    "music" to "Музыка",
    "game" to "Игры",
    "chat" to "Мессенджеры",
    "social" to "Соцсети",
    "mail" to "Почта",
    "shop" to "Магазины",
    "cloud" to "Облако",
    "work" to "Работа",
    "shield" to "Защита"
)

@Composable
fun RuleGroupIcon(key: String, size: Dp = 20.dp) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    when (key.lowercase()) {
        "gemini" -> GeminiLogo(size)
        "google" -> GoogleGradientLogo(size)
        "youtube" -> Icon(Icons.Outlined.SmartDisplay, null, Modifier.size(size), tint = Color(0xFFFF0000))
        "telegram" -> Icon(Icons.Outlined.Send, null, Modifier.size(size), tint = Color(0xFF2AABEE))
        "discord" -> Icon(Icons.Outlined.Forum, null, Modifier.size(size), tint = Color(0xFF5865F2))
        "openai" -> Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(size), tint = tint)
        "steam" -> Icon(Icons.Outlined.SportsEsports, null, Modifier.size(size), tint = Color(0xFF66C0F4))
        "spotify" -> Icon(Icons.Outlined.GraphicEq, null, Modifier.size(size), tint = Color(0xFF1DB954))
        "github" -> Icon(Icons.Outlined.Code, null, Modifier.size(size), tint = tint)
        "bank" -> Icon(Icons.Outlined.AccountBalance, null, Modifier.size(size), tint = tint)
        "video" -> Icon(Icons.Outlined.PlayCircle, null, Modifier.size(size), tint = tint)
        "music" -> Icon(Icons.Outlined.MusicNote, null, Modifier.size(size), tint = tint)
        "work" -> Icon(Icons.Outlined.WorkOutline, null, Modifier.size(size), tint = tint)
        "game" -> Icon(Icons.Outlined.SportsEsports, null, Modifier.size(size), tint = tint)
        "chat" -> Icon(Icons.Outlined.ChatBubbleOutline, null, Modifier.size(size), tint = tint)
        "social" -> Icon(Icons.Outlined.Share, null, Modifier.size(size), tint = tint)
        "mail" -> Icon(Icons.Outlined.Email, null, Modifier.size(size), tint = tint)
        "shop" -> Icon(Icons.Outlined.ShoppingBag, null, Modifier.size(size), tint = tint)
        "cloud" -> Icon(Icons.Outlined.Cloud, null, Modifier.size(size), tint = tint)
        "shield" -> Icon(Icons.Outlined.Shield, null, Modifier.size(size), tint = tint)
        else -> Icon(Icons.Outlined.Public, null, Modifier.size(size), tint = tint)
    }
}

@Composable
fun GeminiLogo(size: Dp = 20.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.width / 24f
        val star = Path().apply {
            moveTo(12 * s, 1 * s)
            cubicTo(12 * s, 7.075f * s, 16.925f * s, 12 * s, 23 * s, 12 * s)
            cubicTo(16.925f * s, 12 * s, 12 * s, 16.925f * s, 12 * s, 23 * s)
            cubicTo(12 * s, 16.925f * s, 7.075f * s, 12 * s, 1 * s, 12 * s)
            cubicTo(7.075f * s, 12 * s, 12 * s, 7.075f * s, 12 * s, 1 * s)
            close()
        }
        clipPath(star) {
            drawRect(Color(0xFF3186FF))
            drawRect(Brush.radialGradient(listOf(Color(0xFFEA4335), Color(0xD8EA4335), Color.Transparent), Offset(12 * s, 2.5f * s), 10.5f * s))
            drawRect(Brush.radialGradient(listOf(Color(0xFF34A853), Color(0xD834A853), Color.Transparent), Offset(12 * s, 21.5f * s), 10.5f * s))
            drawRect(Brush.radialGradient(listOf(Color(0xFFFBBC05), Color(0xD8FBBC05), Color.Transparent), Offset(2.5f * s, 12 * s), 10.5f * s))
        }
    }
}

@Composable
fun GoogleGradientLogo(size: Dp = 20.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.width / 24f
        val ring = Path().apply {
            moveTo(21.5f * s, 12.2f * s)
            lineTo(12 * s, 12.2f * s)
        }
        val brush = Brush.sweepGradient(
            0.0f to Color(0xFF4285F4),
            0.22f to Color(0xFF34A853),
            0.50f to Color(0xFFFBBC05),
            0.78f to Color(0xFFEA4335),
            1.0f to Color(0xFF4285F4)
        )
        drawArc(
            brush = brush,
            startAngle = -35f,
            sweepAngle = 325f,
            useCenter = false,
            topLeft = Offset(3.5f * s, 3.5f * s),
            size = Size(17 * s, 17 * s),
            style = Stroke(width = 3.6f * s, cap = StrokeCap.Butt)
        )
        drawLine(
            color = Color(0xFF4285F4),
            start = Offset(12 * s, 12 * s),
            end = Offset(20.6f * s, 12 * s),
            strokeWidth = 3.5f * s,
            cap = StrokeCap.Butt
        )
    }
}

@Composable
fun MinimalGlobeCanvas(
    connected: Boolean,
    dark: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val r = (minOf(size.width, size.height) * 0.42f).coerceAtLeast(40f)

        // Subtle atmospheric halo
        drawCircle(
            brush = Brush.radialGradient(
                listOf(
                    if (dark) Color(0x2294A3B8) else Color(0x3094A3B8),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = r * 1.24f
            ),
            radius = r * 1.24f,
            center = Offset(cx, cy)
        )

        // Grey minimalist sphere matching Windows RoutePanel globe
        drawCircle(
            brush = Brush.radialGradient(
                colors = if (dark) listOf(Color(0xFF202736), Color(0xFF151B26), Color(0xFF0E121B))
                else listOf(Color(0xFFF6F8FB), Color(0xFFE7ECF2), Color(0xFFD5DDE7)),
                center = Offset(cx - r * 0.28f, cy - r * 0.28f),
                radius = r * 1.25f
            ),
            radius = r,
            center = Offset(cx, cy)
        )

        // Crisp subtle latitude / longitude wireframe clipped to sphere
        val sphereClip = Path().apply {
            addOval(androidx.compose.ui.geometry.Rect(cx - r, cy - r, cx + r, cy + r))
        }
        val gridColor = if (dark) Color(0x18FFFFFF) else Color(0x140F172A)
        clipPath(sphereClip) {
            for (lat in listOf(-0.6f, -0.3f, 0f, 0.3f, 0.6f)) {
                val y = cy + r * lat
                drawLine(gridColor, Offset(cx - r, y), Offset(cx + r, y), strokeWidth = 1.2f)
            }
            for (scale in listOf(0.28f, 0.58f, 0.85f)) {
                val rx = r * scale
                drawOval(
                    color = gridColor,
                    topLeft = Offset(cx - rx, cy - r),
                    size = Size(rx * 2f, r * 2f),
                    style = Stroke(width = 1.2f)
                )
            }
            // Stylized soft continent silhouettes in grey
            val landColor = if (dark) Color(0xFF2C3648) else Color(0xFFC5CDD8)
            val eu = Path().apply {
                moveTo(cx - r * 0.12f, cy - r * 0.42f)
                cubicTo(cx + r * 0.18f, cy - r * 0.50f, cx + r * 0.48f, cy - r * 0.26f, cx + r * 0.36f, cy - r * 0.04f)
                cubicTo(cx + r * 0.22f, cy + r * 0.06f, cx - r * 0.06f, cy - r * 0.08f, cx - r * 0.16f, cy - r * 0.24f)
                close()
            }
            val af = Path().apply {
                moveTo(cx - r * 0.08f, cy + r * 0.02f)
                cubicTo(cx + r * 0.14f, cy - r * 0.02f, cx + r * 0.24f, cy + r * 0.24f, cx + r * 0.06f, cy + r * 0.52f)
                cubicTo(cx - r * 0.10f, cy + r * 0.44f, cx - r * 0.18f, cy + r * 0.16f, cx - r * 0.08f, cy + r * 0.02f)
                close()
            }
            val am = Path().apply {
                moveTo(cx - r * 0.62f, cy - r * 0.32f)
                cubicTo(cx - r * 0.40f, cy - r * 0.40f, cx - r * 0.32f, cy - r * 0.12f, cx - r * 0.44f, cy + r * 0.06f)
                cubicTo(cx - r * 0.58f, cy + r * 0.02f, cx - r * 0.70f, cy - r * 0.16f, cx - r * 0.62f, cy - r * 0.32f)
                close()
            }
            drawPath(eu, if (connected) (if (dark) Color(0x903B82F6) else Color(0x70287BD7)) else landColor)
            drawPath(af, landColor)
            drawPath(am, landColor)
        }

        // Sphere rim
        drawCircle(
            color = if (dark) Color(0x28FFFFFF) else Color(0x220F172A),
            radius = r,
            center = Offset(cx, cy),
            style = Stroke(width = 1.5f)
        )

        // Glowing blue node dot when connected
        if (connected) {
            val dotPos = Offset(cx + r * 0.10f, cy - r * 0.22f)
            val accent = if (dark) Color(0xFF3B82F6) else Color(0xFF247BD4)
            drawCircle(accent.copy(alpha = 0.24f), radius = 16f, center = dotPos)
            drawCircle(Color.White, radius = 6.5f, center = dotPos)
            drawCircle(accent, radius = 4.5f, center = dotPos)
        }
    }
}

