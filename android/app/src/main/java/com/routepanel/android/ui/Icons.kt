package com.routepanel.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Clean Rift R-to-arrow monogram synced 1:1 with windows/ui/icon*.svg (64x64 viewBox)
private const val RIFT_GLYPH_SVG_PATH =
    "M19.2 13.5H31.8C39.6 13.5 44.8 18.2 44.8 24.7C44.8 29.4 41.8 32.9 36.2 34.1" +
    "Q34.8 34.4 35.8 35.4L41.8 41.4V40.2A1.4 1.4 0 0 1 43.2 38.8H45.4A1.4 1.4 0 0 1 46.8 40.2" +
    "V49A1.5 1.5 0 0 1 45.3 50.5H36.4A1.4 1.4 0 0 1 35 49.1V47A1.4 1.4 0 0 1 36.4 45.6H38.6" +
    "L27.9 34.9C26.7 33.7 26.8 31.7 28.1 30.6C29 29.8 30.2 29.8 32 29.8" +
    "C36.4 29.8 39.5 27.7 39.5 24.5C39.5 21.1 36.6 18.8 31.6 18.8H23V49.1" +
    "A1.4 1.4 0 0 1 21.6 50.5H18.9A1.4 1.4 0 0 1 17.5 49.1V15.2A1.7 1.7 0 0 1 19.2 13.5Z"

@Composable
fun RoutePanelLogo(style: String = "dark", size: Dp = 32.dp, modifier: Modifier = Modifier) {
    val glyphPath = remember { PathParser().parsePathString(RIFT_GLYPH_SVG_PATH).toPath() }
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.width / 64f
        val bgBrush = when (style) {
            "light" -> Brush.linearGradient(
                0.0f to Color(0xFFFFFFFF),
                0.55f to Color(0xFFF1F5F9),
                1.0f to Color(0xFFDDE6F2),
                start = Offset(8f * s, 4f * s),
                end = Offset(56f * s, 60f * s)
            )
            "blue" -> Brush.linearGradient(
                0.0f to Color(0xFF3B82F6),
                0.55f to Color(0xFF2563EB),
                1.0f to Color(0xFF1D4ED8),
                start = Offset(8f * s, 4f * s),
                end = Offset(56f * s, 60f * s)
            )
            "metal" -> Brush.linearGradient(
                0.0f to Color(0xFF94A3B8),
                0.45f to Color(0xFF475569),
                1.0f to Color(0xFF1E293B),
                start = Offset(6f * s, 4f * s),
                end = Offset(58f * s, 60f * s)
            )
            else -> Brush.linearGradient(
                0.0f to Color(0xFF0F1D38),
                0.52f to Color(0xFF0A1326),
                1.0f to Color(0xFF060A14),
                start = Offset(8f * s, 4f * s),
                end = Offset(56f * s, 60f * s)
            )
        }
        val glyphColor = when (style) {
            "light" -> Color(0xFF0F172A)
            "metal" -> Color(0xFFF8FAFC)
            else -> Color(0xFFFFFFFF)
        }
        val borderColor = when (style) {
            "light" -> Color(0xFFCBD5E1)
            "blue" -> Color(0xFF93C5FD).copy(alpha = 0.38f)
            "metal" -> Color(0xFFCBD5E1).copy(alpha = 0.65f)
            else -> Color(0xFF38BDF8).copy(alpha = 0.22f)
        }
        val borderWidth = if (style == "light" || style == "metal") 1.4f else 1.2f
        val pad = borderWidth * 0.5f

        drawRoundRect(
            brush = bgBrush,
            topLeft = Offset.Zero,
            size = Size(64f * s, 64f * s),
            cornerRadius = CornerRadius(15f * s, 15f * s)
        )
        scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
            drawPath(glyphPath, color = glyphColor)
        }
        drawRoundRect(
            color = borderColor,
            topLeft = Offset(pad * s, pad * s),
            size = Size((64f - pad * 2f) * s, (64f - pad * 2f) * s),
            cornerRadius = CornerRadius((15f - pad) * s, (15f - pad) * s),
            style = Stroke(width = borderWidth * s)
        )
    }
}

/**
 * Exact Rift nav SVG icons ported 1:1 from index.html (24x24 viewBox, stroke 1.75, round caps/joins).
 */
@Composable
fun RiftHomeIcon(tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    val path1 = remember { PathParser().parsePathString("M3.6 9h16.8").toPath() }
    val path2 = remember { PathParser().parsePathString("M3.6 15h16.8").toPath() }
    val path3 = remember { PathParser().parsePathString("M12 3a13 13 0 0 1 0 18").toPath() }
    val path4 = remember { PathParser().parsePathString("M12 3a13 13 0 0 0 0 18").toPath() }
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.width / 24f
        val stroke = Stroke(width = 1.75f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(color = tint, radius = 9f * s, center = Offset(12f * s, 12f * s), style = stroke)
        scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
            val st = Stroke(width = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(path1, color = tint, style = st)
            drawPath(path2, color = tint, style = st)
            drawPath(path3, color = tint, style = st)
            drawPath(path4, color = tint, style = st)
        }
    }
}

@Composable
fun RiftServersIcon(tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.width / 24f
        val stroke = Stroke(width = 1.75f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(3f * s, 4f * s),
            size = Size(18f * s, 6f * s),
            cornerRadius = CornerRadius(2f * s, 2f * s),
            style = stroke
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(3f * s, 14f * s),
            size = Size(18f * s, 6f * s),
            cornerRadius = CornerRadius(2f * s, 2f * s),
            style = stroke
        )
        drawCircle(tint, radius = 1.05f * s, center = Offset(7f * s, 7f * s))
        drawCircle(tint, radius = 1.05f * s, center = Offset(7f * s, 17f * s))
    }
}

@Composable
fun RiftRoutingIcon(tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.width / 24f
        val stroke = Stroke(width = 1.75f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(color = tint, radius = 3f * s, center = Offset(6f * s, 12f * s), style = stroke)
        drawCircle(color = tint, radius = 3f * s, center = Offset(18f * s, 6f * s), style = stroke)
        drawCircle(color = tint, radius = 3f * s, center = Offset(18f * s, 18f * s), style = stroke)
        drawLine(color = tint, start = Offset(8.7f * s, 10.7f * s), end = Offset(15.3f * s, 7.3f * s), strokeWidth = 1.75f * s, cap = StrokeCap.Round)
        drawLine(color = tint, start = Offset(8.7f * s, 13.3f * s), end = Offset(15.3f * s, 16.7f * s), strokeWidth = 1.75f * s, cap = StrokeCap.Round)
    }
}

@Composable
fun RiftLogsIcon(tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    val path = remember { PathParser().parsePathString("M22 12 L18 12 L15 21 L9 3 L6 12 L2 12").toPath() }
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.width / 24f
        scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
            drawPath(path, color = tint, style = Stroke(width = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun RiftSettingsIcon(tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    val gearPath = remember {
        PathParser().parsePathString(
            "M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33" +
                " 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51" +
                " 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82" +
                " 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09a1.65 1.65 0 0 0 1.51-1" +
                " 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33h.01" +
                "a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51" +
                " 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82v.01" +
                "a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z"
        ).toPath()
    }
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.width / 24f
        val st = Stroke(width = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(color = tint, radius = 3f * s, center = Offset(12f * s, 12f * s), style = Stroke(width = 1.75f * s))
        scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
            drawPath(gearPath, color = tint, style = st)
        }
    }
}

@Composable
fun RiftPowerIcon(tint: Color, size: Dp = 22.dp, modifier: Modifier = Modifier) {
    val arcPath = remember { PathParser().parsePathString("M18.36 6.64a9 9 0 1 1-12.73 0").toPath() }
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.width / 24f
        scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
            drawPath(arcPath, color = tint, style = Stroke(width = 2.0f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawLine(color = tint, start = Offset(12f * s, 2f * s), end = Offset(12f * s, 12f * s), strokeWidth = 2.0f * s, cap = StrokeCap.Round)
    }
}

@Composable
fun RiftShieldIcon(tint: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    val path = remember { PathParser().parsePathString("M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z").toPath() }
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.width / 24f
        scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
            drawPath(path, color = tint, style = Stroke(width = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun RiftSunIcon(tint: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.width / 24f
        val st = Stroke(width = 1.75f * s, cap = StrokeCap.Round)
        drawCircle(color = tint, radius = 4f * s, center = Offset(12f * s, 12f * s), style = st)
        val rays = listOf(
            Offset(12f, 2f) to Offset(12f, 4f),
            Offset(12f, 20f) to Offset(12f, 22f),
            Offset(4.93f, 4.93f) to Offset(6.34f, 6.34f),
            Offset(17.66f, 17.66f) to Offset(19.07f, 19.07f),
            Offset(2f, 12f) to Offset(4f, 12f),
            Offset(20f, 12f) to Offset(22f, 12f),
            Offset(4.93f, 19.07f) to Offset(6.34f, 17.66f),
            Offset(17.66f, 6.34f) to Offset(19.07f, 4.93f)
        )
        rays.forEach { (a, b) ->
            drawLine(color = tint, start = Offset(a.x * s, a.y * s), end = Offset(b.x * s, b.y * s), strokeWidth = 1.75f * s, cap = StrokeCap.Round)
        }
    }
}

/**
 * Distinct Rift nav icon for Configs: folded document with parameter lines (distinct from Settings gear).
 */
@Composable
fun RiftConfigsIcon(tint: Color, size: Dp = 21.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.width / 24f
        val stroke = Stroke(width = 1.75f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val doc = Path().apply {
            moveTo(6f * s, 3f * s)
            lineTo(14.5f * s, 3f * s)
            lineTo(19f * s, 7.5f * s)
            lineTo(19f * s, 20f * s)
            cubicTo(19f * s, 20.6f * s, 18.6f * s, 21f * s, 18f * s, 21f * s)
            lineTo(6f * s, 21f * s)
            cubicTo(5.4f * s, 21f * s, 5f * s, 20.6f * s, 5f * s, 20f * s)
            lineTo(5f * s, 4f * s)
            cubicTo(5f * s, 3.4f * s, 5.4f * s, 3f * s, 6f * s, 3f * s)
            close()
        }
        drawPath(doc, color = tint, style = stroke)
        val fold = Path().apply {
            moveTo(14f * s, 3f * s)
            lineTo(14f * s, 8f * s)
            lineTo(19f * s, 8f * s)
        }
        drawPath(fold, color = tint, style = stroke)
        drawLine(tint, Offset(8.2f * s, 12.2f * s), Offset(15.8f * s, 12.2f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
        drawLine(tint, Offset(8.2f * s, 16.2f * s), Offset(13.6f * s, 16.2f * s), strokeWidth = 1.6f * s, cap = StrokeCap.Round)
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

