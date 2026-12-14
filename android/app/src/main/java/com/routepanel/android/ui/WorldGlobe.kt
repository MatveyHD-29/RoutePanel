package com.routepanel.android.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.*

private const val DEG = PI / 180.0

private data class GlobePoint(val lonRad: Double, val sinLat: Double, val cosLat: Double)
private data class GlobeCountry(val code: String, val name: String, val rings: List<List<GlobePoint>>)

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

@Composable
fun RealWorldGlobe(
    connected: Boolean,
    dark: Boolean,
    countryCode: String = "",
    countryName: String = "",
    targetLat: Double = 50.1,
    targetLon: Double = 14.4,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var countries by remember { mutableStateOf<List<GlobeCountry>>(WorldMapStore.cached ?: emptyList()) }
    var idleLon by remember { mutableDoubleStateOf(20.0) }
    var idleLat by remember { mutableDoubleStateOf(26.0) }
    var camLon by remember { mutableDoubleStateOf(20.0) }
    var camLat by remember { mutableDoubleStateOf(26.0) }
    var camZoom by remember { mutableDoubleStateOf(1.0) }
    var connectMix by remember { mutableDoubleStateOf(0.0) }
    var wasConnected by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val isConnectedLatest by rememberUpdatedState(connected)

    LaunchedEffect(Unit) {
        if (countries.isEmpty()) countries = WorldMapStore.load(context)
    }

    LaunchedEffect(connected, targetLat, targetLon, dragging) {
        while (true) {
            delay(33) // ~30 FPS
            if (wasConnected && !connected) {
                idleLon = camLon
                idleLat = camLat
            }
            wasConnected = connected
            if (!connected && !dragging) {
                idleLon = (idleLon + 0.18) % 360.0
            }
            val destLon = if (connected) targetLon else idleLon
            val destLat = if (connected) targetLat else idleLat
            val destZoom = if (connected) 1.95 else 1.0
            val destMix = if (connected) 1.0 else 0.0

            camLon = lerpAngle(camLon, destLon, 0.14)
            camLat += (destLat - camLat) * 0.14
            camZoom += (destZoom - camZoom) * 0.12
            connectMix += (destMix - connectMix) * 0.14
        }
    }

    val labelPaint = remember(dark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            color = if (dark) android.graphics.Color.parseColor("#F3F4F6") else android.graphics.Color.parseColor("#0F172A")
        }
    }

    Canvas(
        modifier = modifier.pointerInput(Unit) {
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
    ) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val radius = (minOf(size.width, size.height) * 0.42f * camZoom.toFloat()).coerceAtLeast(40f)
        val rotLonRad = camLon * DEG
        val rotLatRad = camLat * DEG
        val sinRLat = sin(rotLatRad)
        val cosRLat = cos(rotLatRad)
        val activeCode = countryCode.uppercase()

        // Atmospheric halo
        drawCircle(
            brush = Brush.radialGradient(
                listOf(if (dark) Color(0x1C94A3B8) else Color(0x2E94A3B8), Color.Transparent),
                center = Offset(cx, cy),
                radius = radius * 1.18f
            ),
            radius = radius * 1.18f,
            center = Offset(cx, cy)
        )

        // Grey ocean sphere
        drawCircle(
            brush = Brush.radialGradient(
                colors = if (dark) listOf(Color(0xFF1C222E), Color(0xFF141923), Color(0xFF0D1118))
                else listOf(Color(0xFFF5F7FA), Color(0xFFE6EBF1), Color(0xFFD5DDE7)),
                center = Offset(cx - radius * 0.30f, cy - radius * 0.28f),
                radius = radius * 1.25f
            ),
            radius = radius,
            center = Offset(cx, cy)
        )

        val sphereClip = Path().apply {
            addOval(androidx.compose.ui.geometry.Rect(cx - radius, cy - radius, cx + radius, cy + radius))
        }

        var highlightedCountry: GlobeCountry? = null
        clipPath(sphereClip) {
            val landPath = Path()
            for (c in countries) {
                if (c.code == activeCode && activeCode.isNotEmpty() && connectMix > 0.05) {
                    highlightedCountry = c
                    continue
                }
                for (ring in c.rings) {
                    traceClippedRing(landPath, ring, radius, cx, cy, rotLonRad, sinRLat, cosRLat)
                }
            }
            val landFill = if (dark) Color(0xFF2A3344) else Color(0xFFC5CDD8)
            val landStroke = if (dark) Color(0xFF141923) else Color(0xFFE7ECF2)
            drawPath(landPath, color = landFill)
            drawPath(landPath, color = landStroke, style = Stroke(width = 1.1f, join = StrokeJoin.Round))

            // Highlight ONLY the connected country polygon in blue!
            highlightedCountry?.let { hc ->
                val hiPath = Path()
                for (ring in hc.rings) {
                    traceClippedRing(hiPath, ring, radius, cx, cy, rotLonRad, sinRLat, cosRLat)
                }
                val mix = connectMix.toFloat().coerceIn(0f, 1f)
                drawPath(
                    hiPath,
                    color = if (dark) Color(0xFF3B82F6).copy(alpha = 0.62f * mix) else Color(0xFF287BD7).copy(alpha = 0.50f * mix)
                )
                drawPath(
                    hiPath,
                    color = if (dark) Color(0xFF60A5FA).copy(alpha = 0.95f * mix) else Color(0xFF247BD4).copy(alpha = 0.92f * mix),
                    style = Stroke(width = 2.0f, join = StrokeJoin.Round)
                )
            }
        }

        drawCircle(
            color = if (dark) Color(0x28FFFFFF) else Color(0x220F172A),
            radius = radius,
            center = Offset(cx, cy),
            style = Stroke(width = 1.4f)
        )

        // Exact projected server dot + country name when connected
        if (connectMix > 0.05) {
            val latR = targetLat * DEG
            val dLon = targetLon * DEG - rotLonRad
            val x3 = cos(latR) * sin(dLon)
            val y3 = cosRLat * sin(latR) - sinRLat * cos(latR) * cos(dLon)
            val z3 = sinRLat * sin(latR) + cosRLat * cos(latR) * cos(dLon)
            if (z3 > 0.0) {
                val sx = cx + radius * x3.toFloat()
                val sy = cy - radius * y3.toFloat()
                val accent = if (dark) Color(0xFF3B82F6) else Color(0xFF247BD4)
                val mix = connectMix.toFloat().coerceIn(0f, 1f)
                drawCircle(accent.copy(alpha = 0.25f * mix), radius = 18f, center = Offset(sx, sy))
                drawCircle(Color.White.copy(alpha = mix), radius = 6.5f, center = Offset(sx, sy))
                drawCircle(accent.copy(alpha = mix), radius = 4.5f, center = Offset(sx, sy))

                val label = highlightedCountry?.name?.ifBlank { countryName } ?: countryName
                if (label.isNotBlank()) {
                    labelPaint.alpha = (255 * mix).toInt()
                    drawContext.canvas.nativeCanvas.drawText(label, sx, sy + 42f, labelPaint)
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
            emit(ix, iy)
        }
    }
    if (started) {
        path.lineTo(firstX, firstY)
        path.close()
    }
}
