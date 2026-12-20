package com.routepanel.android.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.*

private const val DEG = PI / 180.0

private data class GlobePoint(val lonRad: Double, val sinLat: Double, val cosLat: Double)
private data class GlobeCountry(val code: String, val name: String, val rings: List<List<GlobePoint>>)

data class GlobeNode(
    val code: String,
    val country: String,
    val label: String,
    val lat: Double,
    val lon: Double,
    val pingText: String = "",
    val pingMs: Int = 0,
    val selected: Boolean = false
)

private object WorldMapStore {
    @Volatile var cached: List<GlobeCountry>? = null

    suspend fun load(context: Context): List<GlobeCountry> {
        cached?.let { return it }
        return withContext(Dispatchers.IO) {
            cached?.let { return@withContext it }
            val text = context.assets.open("world-110m.json").bufferedReader().use { it.readText() }
            val arr = JSONArray(text)
            val list = ArrayList<GlobeCountry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val code = obj.optString("c").uppercase()
                val name = obj.optString("n")
                val ringsJson = obj.optJSONArray("r") ?: continue
                val rings = ArrayList<List<GlobePoint>>(ringsJson.length())
                for (r in 0 until ringsJson.length()) {
                    val ringArr = ringsJson.getJSONArray(r)
                    val pts = ArrayList<GlobePoint>(ringArr.length())
                    for (k in 0 until ringArr.length()) {
                        val pt = ringArr.getJSONArray(k)
                        val lonRad = pt.getDouble(0) * DEG
                        val latRad = pt.getDouble(1) * DEG
                        pts.add(GlobePoint(lonRad, sin(latRad), cos(latRad)))
                    }
                    if (pts.size >= 3) rings.add(pts)
                }
                list.add(GlobeCountry(code, name, rings))
            }
            cached = list
            list
        }
    }
}

private fun lerpAngle(a: Double, b: Double, t: Double): Double {
    var d = ((b - a + 540.0) % 360.0) - 180.0
    if (d < -180.0) d += 360.0
    return a + d * t
}

class GlobeController {
    internal var onDragDelta: ((Float, Float) -> Unit)? = null
    internal var onDraggingChanged: ((Boolean) -> Unit)? = null
    var centerX: Float = 0f
    var centerY: Float = 0f
    var radius: Float = 0f

    fun setDragging(dragging: Boolean) {
        onDraggingChanged?.invoke(dragging)
    }

    fun dragBy(dx: Float, dy: Float) {
        onDragDelta?.invoke(dx, dy)
    }
}

@Composable
fun RealWorldGlobe(
    connected: Boolean,
    dark: Boolean,
    countryCode: String = "",
    countryName: String = "",
    targetLat: Double = 50.1,
    targetLon: Double = 14.4,
    idleNodes: List<GlobeNode> = emptyList(),
    secondaryNodes: List<GlobeNode> = emptyList(),
    horizonFromBottom: Dp? = null,
    horizonYFromTopPx: Float? = null,
    topSafeInsetPx: Float = 0f,
    extraTopPx: Float = 0f,
    extraSidePx: Float = 0f,
    showIdleBadges: Boolean = true,
    interactive: Boolean = true,
    controller: GlobeController? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    var countries by remember { mutableStateOf<List<GlobeCountry>>(WorldMapStore.cached ?: emptyList()) }
    var idleLon by remember { mutableDoubleStateOf(20.0) }
    var idleLat by remember { mutableDoubleStateOf(26.0) }
    var camLon by remember { mutableDoubleStateOf(if (inPreview && connected) targetLon else 20.0) }
    var camLat by remember { mutableDoubleStateOf(if (inPreview && connected) targetLat else 26.0) }
    var connectMix by remember { mutableDoubleStateOf(if (inPreview && connected) 1.0 else 0.0) }
    var wasConnected by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val isConnectedLatest by rememberUpdatedState(connected)
    val animatedGlowAlpha by animateFloatAsState(
        targetValue = if (connected) 1f else 0f,
        animationSpec = tween(450),
        label = "globe_glow"
    )
    val glowAlpha = if (inPreview) (if (connected) 1f else 0f) else animatedGlowAlpha
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (countries.isEmpty()) countries = WorldMapStore.load(context)
    }

    DisposableEffect(controller) {
        if (controller != null) {
            controller.onDraggingChanged = { isDragging ->
                if (!isConnectedLatest) dragging = isDragging
            }
            controller.onDragDelta = { dx, dy ->
                if (!isConnectedLatest) {
                    idleLon -= dx * 0.28
                    idleLat = (idleLat + dy * 0.22).coerceIn(-55.0, 65.0)
                    camLon = idleLon
                    camLat = idleLat
                }
            }
        }
        onDispose {
            if (controller != null) {
                controller.onDraggingChanged = null
                controller.onDragDelta = null
            }
        }
    }

    LaunchedEffect(connected, targetLat, targetLon, dragging, isResumed) {
        if (!isResumed) return@LaunchedEffect
        while (true) {
            delay(33) // ~30 FPS while animating; pauses on ON_PAUSE/ON_STOP and locks still when Connected
            if (wasConnected && !connected) {
                idleLon = camLon
                idleLat = camLat
            }
            wasConnected = connected
            if (!connected && !dragging) {
                idleLon = (idleLon + 0.16) % 360.0
            }
            val destLon = if (connected) targetLon else idleLon
            val destLat = if (connected) targetLat else idleLat
            val destMix = if (connected) 1.0 else 0.0

            camLon = lerpAngle(camLon, destLon, 0.14)
            camLat += (destLat - camLat) * 0.14
            connectMix += (destMix - connectMix) * 0.14

            if (connected && !dragging) {
                val dLon = abs(lerpAngle(camLon, destLon, 1.0) - camLon)
                if (dLon < 0.05 && abs(destLat - camLat) < 0.05 && abs(destMix - connectMix) < 0.005) {
                    camLon = destLon
                    camLat = destLat
                    connectMix = destMix
                    break // Strictly stop auto-rotation once locked onto connected country
                }
            }
        }
    }

    val labelPaint = remember(dark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 31f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            color = if (dark) android.graphics.Color.parseColor("#F8FAFC") else android.graphics.Color.parseColor("#0F172A")
        }
    }
    val countryPillBgPaint = remember(dark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (dark) android.graphics.Color.argb(215, 22, 27, 38) else android.graphics.Color.argb(235, 255, 255, 255)
        }
    }
    val countryPillBorderPaint = remember(dark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
            color = if (dark) android.graphics.Color.argb(65, 255, 255, 255) else android.graphics.Color.argb(40, 15, 23, 42)
        }
    }

    val canvasModifier = if (interactive) {
        modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { if (!isConnectedLatest) dragging = true },
                onDragEnd = { dragging = false },
                onDragCancel = { dragging = false },
                onDrag = { change, dragAmount ->
                    if (isConnectedLatest) return@detectDragGestures
                    change.consume()
                    idleLon -= dragAmount.x * 0.28
                    idleLat = (idleLat + dragAmount.y * 0.22).coerceIn(-55.0, 65.0)
                    camLon = idleLon
                    camLat = idleLat
                }
            )
        }
    } else {
        modifier
    }

    Canvas(modifier = canvasModifier) {
        val cx = size.width * 0.5f
        val screenW = (size.width - extraSidePx * 2f).coerceAtLeast(100f)
        val screenH = (size.height - extraTopPx).coerceAtLeast(100f)
        val radius = (minOf(screenW, screenH) * 0.80f).coerceAtLeast(40f)
        val horizonY = when {
            horizonYFromTopPx != null -> horizonYFromTopPx
            horizonFromBottom != null -> size.height - horizonFromBottom.toPx()
            else -> null
        }
        val cy = if (horizonY != null) {
            horizonY - radius
        } else {
            size.height * 0.44f
        }
        controller?.let {
            it.centerX = cx - extraSidePx
            it.centerY = cy - extraTopPx
            it.radius = radius
        }
        val rotLonRad = camLon * DEG
        val rotLatRad = camLat * DEG
        val sinRLat = sin(rotLatRad)
        val cosRLat = cos(rotLatRad)
        val activeCode = countryCode.uppercase()

        val glowScale = if (dark) 1.0f else 0.72f

        // Layer 1: Wide soft external atmospheric halo around the lower horizon arc (strictly while connected)
        if (glowAlpha > 0.005f) {
            val haloCenter = Offset(cx, cy + radius * 0.96f)
            val haloRadius = minOf(size.width * 0.78f, radius * 0.92f)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to Color(0xFF3B82F6).copy(alpha = 0.30f * glowAlpha * glowScale),
                    0.45f to Color(0xFF1D4ED8).copy(alpha = 0.12f * glowAlpha * glowScale),
                    1.0f to Color.Transparent,
                    center = haloCenter,
                    radius = haloRadius
                ),
                radius = haloRadius,
                center = haloCenter
            )
        }

        // Deep ocean sphere
        drawCircle(
            brush = Brush.radialGradient(
                colors = if (dark) listOf(Color(0xFF151C29), Color(0xFF0E1420), Color(0xFF0A0E17))
                else listOf(Color(0xFFF5F7FA), Color(0xFFE6EBF1), Color(0xFFD5DDE7)),
                center = Offset(cx - radius * 0.25f, cy - radius * 0.25f),
                radius = radius * 1.28f
            ),
            radius = radius,
            center = Offset(cx, cy)
        )

        val sphereClip = Path().apply {
            addOval(androidx.compose.ui.geometry.Rect(cx - radius, cy - radius, cx + radius, cy + radius))
        }

        var highlightedCountry: GlobeCountry? = null
        val secondaryCodes = secondaryNodes.map { it.code.uppercase() }.filter { it.isNotEmpty() && it != activeCode }.toSet()
        val secondaryCountries = mutableListOf<GlobeCountry>()
        clipPath(sphereClip) {
            val landPath = Path()
            for (c in countries) {
                if (c.code == activeCode && activeCode.isNotEmpty() && connectMix > 0.05) {
                    highlightedCountry = c
                    continue
                }
                if (c.code in secondaryCodes && connectMix > 0.05) {
                    secondaryCountries.add(c)
                    continue
                }
                for (ring in c.rings) {
                    traceClippedRing(landPath, ring, radius, cx, cy, rotLonRad, sinRLat, cosRLat)
                }
            }
            val landFill = if (dark) Color(0xFF182030) else Color(0xFFC8D1DC)
            val landStroke = if (dark) Color(0x5264748B) else Color(0xFFE7ECF2)
            drawPath(landPath, color = landFill)
            drawPath(landPath, color = landStroke, style = Stroke(width = 0.85f, join = StrokeJoin.Round))

            // Highlight connected primary country (blue with soft outer glow) + secondary rule-group countries (cyan)
            highlightedCountry?.let { hc ->
                val hiPath = Path()
                for (ring in hc.rings) {
                    traceClippedRing(hiPath, ring, radius, cx, cy, rotLonRad, sinRLat, cosRLat)
                }
                val mix = connectMix.toFloat().coerceIn(0f, 1f)
                // Soft layered country glow
                drawPath(
                    hiPath,
                    color = Color(0xFF3B82F6).copy(alpha = 0.20f * mix),
                    style = Stroke(width = 9.0f, join = StrokeJoin.Round)
                )
                drawPath(
                    hiPath,
                    color = Color(0xFF60A5FA).copy(alpha = 0.36f * mix),
                    style = Stroke(width = 4.2f, join = StrokeJoin.Round)
                )
                drawPath(
                    hiPath,
                    color = if (dark) Color(0xFF3B82F6).copy(alpha = 0.56f * mix) else Color(0xFF287BD7).copy(alpha = 0.48f * mix)
                )
                drawPath(
                    hiPath,
                    color = if (dark) Color(0xFF93C5FD).copy(alpha = 0.95f * mix) else Color(0xFF247BD4).copy(alpha = 0.92f * mix),
                    style = Stroke(width = 1.6f, join = StrokeJoin.Round)
                )
            }
            for (sc in secondaryCountries) {
                val scPath = Path()
                for (ring in sc.rings) {
                    traceClippedRing(scPath, ring, radius, cx, cy, rotLonRad, sinRLat, cosRLat)
                }
                val mix = connectMix.toFloat().coerceIn(0f, 1f)
                drawPath(
                    scPath,
                    color = if (dark) Color(0xFF38BDF8).copy(alpha = 0.34f * mix) else Color(0xFF0EA5E9).copy(alpha = 0.26f * mix)
                )
                drawPath(
                    scPath,
                    color = if (dark) Color(0xFF7DD3FC).copy(alpha = 0.82f * mix) else Color(0xFF0284C7).copy(alpha = 0.78f * mix),
                    style = Stroke(width = 1.4f, join = StrokeJoin.Round)
                )
            }

            // Layer 2: Inner atmospheric haze rising upward from the lower edge inside the sphere
            if (glowAlpha > 0.005f) {
                val innerCenter = Offset(cx, cy + radius * 1.02f)
                val innerRadius = radius * 0.78f
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to Color(0xFF60A5FA).copy(alpha = 0.24f * glowAlpha * glowScale),
                        0.50f to Color(0xFF3B82F6).copy(alpha = 0.08f * glowAlpha * glowScale),
                        1.0f to Color.Transparent,
                        center = innerCenter,
                        radius = innerRadius
                    ),
                    radius = innerRadius,
                    center = innerCenter
                )
            }
        }

        // Subtle neutral sphere outline + Layer 3: Soft luminous horizon rim along bottom arc (strictly while connected)
        drawCircle(
            color = if (dark) Color(0x1294A3B8) else Color(0x160F172A),
            radius = radius,
            center = Offset(cx, cy),
            style = Stroke(width = 0.8f)
        )
        if (glowAlpha > 0.005f) {
            drawArc(
                brush = Brush.horizontalGradient(
                    0.0f to Color.Transparent,
                    0.22f to Color(0xFF60A5FA).copy(alpha = 0.16f * glowAlpha * glowScale),
                    0.5f to Color(0xFF93C5FD).copy(alpha = 0.42f * glowAlpha * glowScale),
                    0.78f to Color(0xFF60A5FA).copy(alpha = 0.16f * glowAlpha * glowScale),
                    1.0f to Color.Transparent,
                    startX = 0f,
                    endX = size.width
                ),
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(cx - radius, cy - radius),
                size = Size(radius * 2f, radius * 2f),
                style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        // Disconnected overview: show server location dots + best ping pills with smooth fade near hemisphere horizon (z: 0.15 -> 0.0)
        if (showIdleBadges && connectMix < 0.5 && idleNodes.isNotEmpty()) {
            val idleAlpha = (1.0 - connectMix * 2.0).toFloat().coerceIn(0f, 1f)
            val minBadgeY = cy - radius + 12f
            val maxBadgeY = cy + radius - 12f
            val pillTextPx = 12.5.sp.toPx()
            val pillPadH = 9.dp.toPx()
            val pillHalfH = 11.5.dp.toPx()
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = pillTextPx
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                color = if (dark) android.graphics.Color.WHITE else android.graphics.Color.parseColor("#0F172A")
            }
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val selBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val placed = mutableListOf<android.graphics.RectF>()
            val fm = pillPaint.fontMetrics
            for (node in idleNodes) {
                val latR = node.lat * DEG
                val dLon = node.lon * DEG - rotLonRad
                val x3 = cos(latR) * sin(dLon)
                val y3 = cosRLat * sin(latR) - sinRLat * cos(latR) * cos(dLon)
                val z3 = sinRLat * sin(latR) + cosRLat * cos(latR) * cos(dLon)
                if (z3 <= 0.0) continue
                val zFade = (z3.toFloat() / 0.15f).coerceIn(0f, 1f)
                val nodeAlpha = idleAlpha * zFade
                if (nodeAlpha < 0.02f) continue
                val sx = cx + radius * x3.toFloat()
                val sy = cy - radius * y3.toFloat()
                if (sy < minBadgeY || sy > maxBadgeY) continue
                val ringColor = when {
                    node.selected -> Color(0xFF3B82F6)
                    node.pingMs in 1..149 -> Color(0xFF22C55E)
                    else -> Color(0xFF94A3B8)
                }
                drawCircle(if (dark) Color(0xFF0F1115) else Color.White, radius = 7.5f, center = Offset(sx, sy), alpha = nodeAlpha)
                drawCircle(ringColor, radius = 5.2f, center = Offset(sx, sy), alpha = nodeAlpha)

                val tag = if (node.pingText.isNotBlank()) "${node.code.ifBlank { "SRV" }} · ${node.pingText}" else node.code.ifBlank { "SRV" }
                val tw = pillPaint.measureText(tag)
                val rect = android.graphics.RectF(sx + 10f, sy - pillHalfH, sx + 10f + tw + pillPadH * 2f, sy + pillHalfH)
                if (placed.none { android.graphics.RectF.intersects(it, rect) }) {
                    placed.add(rect)
                    val nc = drawContext.canvas.nativeCanvas
                    bgPaint.color = if (dark) android.graphics.Color.argb((232 * nodeAlpha).toInt(), 15, 19, 28)
                    else android.graphics.Color.argb((240 * nodeAlpha).toInt(), 255, 255, 255)
                    selBgPaint.color = android.graphics.Color.argb((245 * nodeAlpha).toInt(), 37, 99, 235)
                    nc.drawRoundRect(rect, pillHalfH, pillHalfH, if (node.selected) selBgPaint else bgPaint)
                    pillPaint.color = if (node.selected || dark) android.graphics.Color.WHITE else android.graphics.Color.parseColor("#0F172A")
                    pillPaint.alpha = (255 * nodeAlpha).toInt()
                    val textY = rect.centerY() - (fm.ascent + fm.descent) * 0.5f
                    nc.drawText(tag, rect.left + pillPadH, textY, pillPaint)
                }
            }
        }

        // Exact projected primary server dot + arcs to secondary active servers when connected
        if (connectMix > 0.05) {
            val mix = connectMix.toFloat().coerceIn(0f, 1f)
            val latR = targetLat * DEG
            val dLon = targetLon * DEG - rotLonRad
            val x3 = cos(latR) * sin(dLon)
            val y3 = cosRLat * sin(latR) - sinRLat * cos(latR) * cos(dLon)
            val z3 = sinRLat * sin(latR) + cosRLat * cos(latR) * cos(dLon)
            val primarySx = cx + radius * x3.toFloat()
            val primarySy = cy - radius * y3.toFloat()

            // Great-circle arcs to secondary servers from enabled rule groups
            if (secondaryNodes.isNotEmpty()) {
                val v1x = cos(targetLat * DEG) * cos(targetLon * DEG)
                val v1y = cos(targetLat * DEG) * sin(targetLon * DEG)
                val v1z = sin(targetLat * DEG)
                val arcColor = if (dark) Color(0xFF7DD3FC).copy(alpha = 0.85f * mix) else Color(0xFF0EA5E9).copy(alpha = 0.85f * mix)
                for (sec in secondaryNodes) {
                    val v2x = cos(sec.lat * DEG) * cos(sec.lon * DEG)
                    val v2y = cos(sec.lat * DEG) * sin(sec.lon * DEG)
                    val v2z = sin(sec.lat * DEG)
                    val dot = (v1x * v2x + v1y * v2y + v1z * v2z).coerceIn(-1.0, 1.0)
                    val omega = acos(dot)
                    val arcPath = Path()
                    var started = false
                    val steps = 24
                    for (s in 0..steps) {
                        val t = s.toDouble() / steps
                        val ax: Double
                        val ay: Double
                        val az: Double
                        if (omega < 0.001) {
                            ax = v1x; ay = v1y; az = v1z
                        } else {
                            val sinO = sin(omega)
                            val w1 = sin((1.0 - t) * omega) / sinO
                            val w2 = sin(t * omega) / sinO
                            ax = w1 * v1x + w2 * v2x
                            ay = w1 * v1y + w2 * v2y
                            az = w1 * v1z + w2 * v2z
                        }
                        val len = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-6)
                        val la = asin(az / len)
                        val lo = atan2(ay, ax) - rotLonRad
                        val lift = (1.0 + sin(t * PI) * 0.08).toFloat()
                        val px3 = cos(la) * sin(lo)
                        val py3 = cosRLat * sin(la) - sinRLat * cos(la) * cos(lo)
                        val pz3 = sinRLat * sin(la) + cosRLat * cos(la) * cos(lo)
                        if (pz3 > -0.05) {
                            val px = cx + radius * lift * px3.toFloat()
                            val py = cy - radius * lift * py3.toFloat()
                            if (!started) { arcPath.moveTo(px, py); started = true } else arcPath.lineTo(px, py)
                        } else started = false
                    }
                    drawPath(arcPath, color = arcColor, style = Stroke(width = 3.2f))

                    val sLatR = sec.lat * DEG
                    val sDLon = sec.lon * DEG - rotLonRad
                    val sx3 = cos(sLatR) * sin(sDLon)
                    val sy3 = cosRLat * sin(sLatR) - sinRLat * cos(sLatR) * cos(sDLon)
                    val sz3 = sinRLat * sin(sLatR) + cosRLat * cos(sLatR) * cos(sDLon)
                    if (sz3 > 0.0) {
                        val ssx = cx + radius * sx3.toFloat()
                        val ssy = cy - radius * sy3.toFloat()
                        drawCircle(Color.White.copy(alpha = mix), radius = 6f, center = Offset(ssx, ssy))
                        drawCircle(Color(0xFF38BDF8).copy(alpha = mix), radius = 4f, center = Offset(ssx, ssy))
                        val sameCountry = sec.code.isNotEmpty() && activeCode.isNotEmpty() && sec.code.equals(activeCode, true)
                        val tooClose = z3 > 0.0 && hypot((ssx - primarySx).toDouble(), (ssy - primarySy).toDouble()) < 90.0
                        val secLabel = sec.country.ifBlank { sec.label }
                        if (!sameCountry && !tooClose && secLabel.isNotBlank()) {
                            labelPaint.alpha = (230 * mix).toInt()
                            drawContext.canvas.nativeCanvas.drawText(secLabel, ssx, ssy + 38f, labelPaint)
                        }
                    }
                }
            }

            if (z3 > 0.0) {
                val accent = if (dark) Color(0xFF60A5FA) else Color(0xFF247BD4)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(accent.copy(alpha = 0.45f * mix), Color.Transparent),
                        center = Offset(primarySx, primarySy),
                        radius = 26f
                    ),
                    radius = 26f,
                    center = Offset(primarySx, primarySy)
                )
                drawCircle(Color.White.copy(alpha = 0.92f * mix), radius = 7.5f, center = Offset(primarySx, primarySy))
                drawCircle(accent.copy(alpha = mix), radius = 5.0f, center = Offset(primarySx, primarySy))

                val label = highlightedCountry?.name?.ifBlank { countryName } ?: countryName
                if (label.isNotBlank()) {
                    val flag = countryCodeToFlagEmoji(activeCode)
                    val display = if (flag.isNotEmpty()) "$flag  $label" else label
                    labelPaint.alpha = (255 * mix).toInt()
                    countryPillBgPaint.alpha = ((if (dark) 215 else 235) * mix).toInt()
                    countryPillBorderPaint.alpha = ((if (dark) 68 else 42) * mix).toInt()
                    val textWidth = labelPaint.measureText(display)
                    val padH = 26f
                    val pillH = 54f
                    val pillTop = maxOf(primarySy + 22f, topSafeInsetPx + 12f)
                    val pillRect = android.graphics.RectF(
                        primarySx - textWidth * 0.5f - padH,
                        pillTop,
                        primarySx + textWidth * 0.5f + padH,
                        pillTop + pillH
                    )
                    val nc = drawContext.canvas.nativeCanvas
                    nc.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, countryPillBgPaint)
                    nc.drawRoundRect(pillRect, pillH * 0.5f, pillH * 0.5f, countryPillBorderPaint)
                    val fm = labelPaint.fontMetrics
                    val textY = pillRect.centerY() - (fm.ascent + fm.descent) * 0.5f
                    nc.drawText(display, pillRect.centerX(), textY, labelPaint)
                }
            }
        }
    }
}

private fun traceClippedRing(
    path: Path,
    ring: List<GlobePoint>,
    radius: Float,
    cx: Float,
    cy: Float,
    rotLonRad: Double,
    sinRLat: Double,
    cosRLat: Double
) {
    val n = ring.size
    if (n < 3) return
    val xs = FloatArray(n)
    val ys = FloatArray(n)
    val zs = FloatArray(n)
    var anyFront = false
    for (i in 0 until n) {
        val p = ring[i]
        val dLon = p.lonRad - rotLonRad
        val cosDLon = cos(dLon)
        val x3 = p.cosLat * sin(dLon)
        val y3 = cosRLat * p.sinLat - sinRLat * p.cosLat * cosDLon
        val z3 = sinRLat * p.sinLat + cosRLat * p.cosLat * cosDLon
        xs[i] = x3.toFloat()
        ys[i] = y3.toFloat()
        zs[i] = z3.toFloat()
        if (z3 > 0.0) anyFront = true
    }
    if (!anyFront) return

    var started = false
    var firstX = 0f
    var firstY = 0f
    var firstOnHorizon = false
    var firstAngle = 0.0
    var lastExitAngle = 0.0
    var pendingExit = false
    fun emit(x3: Float, y3: Float) {
        val sx = cx + radius * x3
        val sy = cy - radius * y3
        if (!started) {
            path.moveTo(sx, sy)
            firstX = sx
            firstY = sy
            started = true
        } else {
            path.lineTo(sx, sy)
        }
    }
    fun emitHorizonArc(fromAngle: Double, toAngle: Double) {
        var delta = (toAngle - fromAngle) % (2.0 * PI)
        if (delta > PI) delta -= 2.0 * PI
        if (delta < -PI) delta += 2.0 * PI
        val steps = (abs(delta) / (6.0 * DEG)).toInt().coerceIn(1, 30)
        for (s in 1..steps) {
            val a = fromAngle + delta * (s.toDouble() / steps)
            emit((cos(a) * 1.002).toFloat(), (sin(a) * 1.002).toFloat())
        }
    }

    for (i in 0 until n) {
        val j = (i + 1) % n
        val zA = zs[i]
        val zB = zs[j]
        val inA = zA >= 0f
        val inB = zB >= 0f
        if (inA) emit(xs[i], ys[i])
        if (inA != inB) {
            val t = zA / (zA - zB)
            var ix = xs[i] + t * (xs[j] - xs[i])
            var iy = ys[i] + t * (ys[j] - ys[i])
            val len = hypot(ix.toDouble(), iy.toDouble()).toFloat()
            if (len > 1e-4f) {
                ix /= len
                iy /= len
            }
            val angle = atan2(iy.toDouble(), ix.toDouble())
            if (inA) {
                // Exiting visible hemisphere onto horizon rim
                emit(ix, iy)
                lastExitAngle = angle
                pendingExit = true
            } else {
                // Re-entering visible hemisphere from back side: follow circular horizon arc instead of straight chord
                if (pendingExit) {
                    emitHorizonArc(lastExitAngle, angle)
                    pendingExit = false
                } else {
                    if (!started) {
                        firstOnHorizon = true
                        firstAngle = angle
                    }
                    emit(ix, iy)
                }
            }
        }
    }
    if (started) {
        if (pendingExit && firstOnHorizon) {
            emitHorizonArc(lastExitAngle, firstAngle)
        } else {
            path.lineTo(firstX, firstY)
        }
        path.close()
    }
}
