package com.routepanel.android.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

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

private enum class GlobePhase {
    IDLE,
    CONN_GLITCH,
    CONN_BREAK,
    CONN_FLY,
    REVEAL,
    DISC_FLY,
    DISC_GLITCH,
    DISC_BREAK
}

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

private val SCRAMBLE_GLYPHS = charArrayOf('·', ':', '/', '_', '-', '0', '1', 'a', 'c', 'e', 'o', 'x')

private fun scrambleDisplayText(target: String, progress: Float, seed: Int): String {
    if (progress >= 1f || target.isEmpty()) return target
    val sb = StringBuilder(target.length)
    for (i in target.indices) {
        val ch = target[i]
        if (!ch.isLetterOrDigit()) {
            sb.append(ch)
            continue
        }
        val threshold = ((i.toFloat() / target.length.coerceAtLeast(1)) * 0.72f + 0.14f).coerceIn(0.05f, 0.95f)
        if (progress >= threshold) {
            sb.append(ch)
        } else {
            val idx = ((seed + i * 7 + (progress * 19).toInt()) and 0x7FFFFFFF) % SCRAMBLE_GLYPHS.size
            sb.append(SCRAMBLE_GLYPHS[idx])
        }
    }
    return sb.toString()
}

private fun prng01(seed: Int): Float {
    var x = seed xor (seed shl 13)
    x = x xor (x ushr 17)
    x = x xor (x shl 5)
    return ((x and 0x7FFFFFFF).toFloat() / 0x7FFFFFFF.toFloat())
}

/**
 * Monolithic 60/120 Hz globe animation & reusable-buffer engine.
 * Mutates plain fields on vsync (`withFrameNanos`) and invalidates ONLY the Canvas draw pass
 * via a single `frameTick` counter, avoiding Compose recomposition and per-frame allocations.
 */
private class RiftGlobeEngine {
    // Camera & state machine fields
    var initialized = false
    var connected = false
    var targetCode = ""
    var targetName = ""
    var targetLat = 50.1
    var targetLon = 14.4
    var activePingText = ""

    var hasHome = false
    var homeCode = ""
    var homeName = ""
    var homeLat = 55.75
    var homeLon = 37.62

    var idleLon = 37.62
    var idleLat = 55.75
    var camLon = 37.62
    var camLat = 55.75
    var camZoom = RiftGlobeConfig.IDLE_ZOOM
    var connectMix = 0f

    var dragging = false
    var userDraggedIdle = false
    var prevTargetKey = ""

    // Departing snapshot so old & new states never overlap during glitch/fly
    var departConnected = false
    var departCode = ""
    var departName = ""
    var departLat = 50.1
    var departLon = 14.4
    var departPingText = ""

    var phase = GlobePhase.IDLE
    var phaseStartMs = 0L
    var flyFromLon = 37.62
    var flyFromLat = 55.75
    var flyFromZoom = RiftGlobeConfig.IDLE_ZOOM

    var glitchIntensity = 0f
    var glitchStepSeed = 0
    var departFade = 1f
    var activeHl = 0f
    var realHl = 1f
    var idleNodesAlpha = 1f
    var revealScrambleProgress = 1f
    var revealRadarProgress = 1f
    var pulsePhase = 0f
    var lastFrameMs = 0L

    // Single draw-phase invalidation trigger
    var frameTick by mutableIntStateOf(0)
    var wakeSignal by mutableIntStateOf(0)

    // Pre-allocated reusable drawing geometry (zero per-frame Path/RectF/FloatArray allocations)
    val sphereClipPath = Path()
    val landPath = Path()
    val homePath = Path()
    val activePath = Path()
    val secondaryPath = Path()
    val arcPath = Path()
    val placedBoxes = ArrayList<RectF>(16)
    val pillRectPool = ArrayList<RectF>(16)
    val secondaryListScratch = ArrayList<GlobeCountry>(8)
    var xsBuf = FloatArray(128)
    var ysBuf = FloatArray(128)
    var zsBuf = FloatArray(128)

    fun ensureRingBuffers(n: Int) {
        if (xsBuf.size < n) {
            val next = max(n, xsBuf.size * 2)
            xsBuf = FloatArray(next)
            ysBuf = FloatArray(next)
            zsBuf = FloatArray(next)
        }
    }

    fun acquireRect(): RectF {
        val idx = placedBoxes.size
        if (idx < pillRectPool.size) return pillRectPool[idx]
        val r = RectF()
        pillRectPool.add(r)
        return r
    }

    fun syncInputs(
        nextConnected: Boolean,
        nextCode: String,
        nextName: String,
        nextLat: Double,
        nextLon: Double,
        nextPingText: String,
        nextHomeCode: String,
        nextHomeName: String,
        nextHomeLat: Double,
        nextHomeLon: Double,
        scale: Float,
        nowMs: Long
    ) {
        val nextHasHome = nextHomeCode.isNotBlank()
        val homeJustArrived = nextHasHome && !hasHome

        val oldConnected = connected
        val oldCode = targetCode
        val oldName = targetName
        val oldLat = targetLat
        val oldLon = targetLon
        val oldPing = activePingText

        targetCode = nextCode.uppercase()
        targetName = nextName
        targetLat = nextLat
        targetLon = nextLon
        activePingText = nextPingText
        hasHome = nextHasHome
        homeCode = nextHomeCode.uppercase()
        homeName = nextHomeName
        homeLat = nextHomeLat
        homeLon = nextHomeLon

        val nextKey = if (nextConnected) {
            "ON|$targetCode|${(targetLat * 20).toInt()}|${(targetLon * 20).toInt()}"
        } else {
            "OFF"
        }

        if (!initialized) {
            initialized = true
            connected = nextConnected
            prevTargetKey = nextKey
            if (nextConnected) {
                camLon = targetLon
                camLat = targetLat
                camZoom = RiftGlobeConfig.CONNECTED_ZOOM
                connectMix = 1f
                activeHl = 1f
                realHl = 0f
                idleNodesAlpha = 0f
            } else {
                idleLon = if (hasHome) homeLon else 20.0
                idleLat = if (hasHome) homeLat else 26.0
                camLon = idleLon
                camLat = idleLat
                camZoom = RiftGlobeConfig.IDLE_ZOOM
                connectMix = 0f
                activeHl = 0f
                realHl = 1f
                idleNodesAlpha = 1f
            }
            frameTick++
            return
        }

        if (homeJustArrived && !nextConnected && !userDraggedIdle && phase == GlobePhase.IDLE) {
            idleLon = homeLon
            idleLat = homeLat
            camLon = homeLon
            camLat = homeLat
            frameTick++
        }

        if (nextKey != prevTargetKey) {
            val connChanged = oldConnected != nextConnected
            prevTargetKey = nextKey
            connected = nextConnected

            departConnected = oldConnected
            departCode = oldCode
            departName = oldName
            departLat = oldLat
            departLon = oldLon
            departPingText = oldPing

            if (scale <= 0.01f) {
                phase = GlobePhase.IDLE
                glitchIntensity = 0f
                if (nextConnected) {
                    camLon = targetLon
                    camLat = targetLat
                    camZoom = RiftGlobeConfig.CONNECTED_ZOOM
                    connectMix = 1f
                    activeHl = 1f
                    realHl = 0f
                    idleNodesAlpha = 0f
                } else {
                    idleLon = if (hasHome) homeLon else idleLon
                    idleLat = if (hasHome) homeLat else idleLat
                    camLon = idleLon
                    camLat = idleLat
                    camZoom = RiftGlobeConfig.IDLE_ZOOM
                    connectMix = 0f
                    activeHl = 0f
                    realHl = 1f
                    idleNodesAlpha = 1f
                }
                revealScrambleProgress = 1f
                revealRadarProgress = 1f
                frameTick++
                return
            }

            flyFromLon = camLon
            flyFromLat = camLat
            flyFromZoom = camZoom
            phaseStartMs = nowMs

            if (nextConnected) {
                // Connect or server switch: conn_glitch -> conn_break -> conn_fly (zoom 1.0 -> 1.42) -> reveal -> idle
                phase = GlobePhase.CONN_GLITCH
                revealScrambleProgress = 0f
                revealRadarProgress = 0f
            } else if (connChanged) {
                // Disconnect: disc_fly (zoom 1.42 -> 1.0) -> disc_glitch (synced home + pins reveal) -> disc_break -> idle
                userDraggedIdle = false
                if (hasHome) {
                    idleLon = homeLon
                    idleLat = homeLat
                }
                phase = GlobePhase.DISC_FLY
            }
            wakeSignal++
            frameTick++
        } else {
            // Ping/metadata refresh without interrupting active animation
            frameTick++
        }
    }

    /**
     * Advances the state machine by one vsync frame. Returns `true` if another frame is needed.
     */
    fun step(nowMs: Long, scale: Float, hasSecondaryArcs: Boolean): Boolean {
        val dtMs = if (lastFrameMs > 0L) (nowMs - lastFrameMs).coerceIn(1L, 50L) else 16L
        lastFrameMs = nowMs
        if (scale > 0.01f) {
            pulsePhase += (dtMs / 16.67f) * 0.024f
        }

        val glitchDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.GLITCH_MS, scale)
        val breakDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.BREAK_MS, scale)
        val connFlyDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.CONNECT_FLY_MS, scale)
        val discFlyDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.DISCONNECT_FLY_MS, scale)
        val scrambleDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.REVEAL_SCRAMBLE_MS, scale)
        val radarDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.REVEAL_RADAR_MS, scale)
        val revealTotal = max(scrambleDur, radarDur)

        val elapsed = (nowMs - phaseStartMs).coerceAtLeast(0L)

        when (phase) {
            GlobePhase.CONN_GLITCH -> {
                val p = if (glitchDur > 0L) (elapsed.toFloat() / glitchDur).coerceIn(0f, 1f) else 1f
                glitchIntensity = RiftGlobeConfig.glitchEnvelope(p)
                glitchStepSeed = (elapsed / RiftGlobeConfig.GLITCH_STEP_MS).toInt() + 17
                val gStep = (elapsed / 26L).toInt() + 1
                departFade = if (p <= 0.76f) {
                    if (gStep % 3 == 0) 0.82f else 1f
                } else {
                    (1f - ((p - 0.76f) / 0.24f) * 0.78f).coerceAtLeast(0.22f)
                }
                if (departConnected) {
                    activeHl = departFade
                    realHl = 0f
                    idleNodesAlpha = 0f
                } else {
                    activeHl = 0f
                    realHl = departFade
                    idleNodesAlpha = departFade
                }
                if (elapsed >= glitchDur) {
                    glitchIntensity = 0f
                    phase = GlobePhase.CONN_BREAK
                    phaseStartMs = nowMs
                }
            }

            GlobePhase.CONN_BREAK -> {
                glitchIntensity = 0f
                activeHl = 0f
                realHl = 0f
                idleNodesAlpha = 0f
                if (elapsed >= breakDur) {
                    flyFromLon = camLon
                    flyFromLat = camLat
                    flyFromZoom = camZoom
                    phase = GlobePhase.CONN_FLY
                    phaseStartMs = nowMs
                }
            }

            GlobePhase.CONN_FLY -> {
                glitchIntensity = 0f
                val p = if (connFlyDur > 0L) (elapsed.toFloat() / connFlyDur).coerceIn(0f, 1f) else 1f
                val e = RiftGlobeConfig.easeInOutCubic(p)
                camLon = lerpAngle(flyFromLon, targetLon, e.toDouble())
                camLat = flyFromLat + (targetLat - flyFromLat) * e.toDouble()
                camZoom = flyFromZoom + (RiftGlobeConfig.CONNECTED_ZOOM - flyFromZoom) * e
                connectMix = e
                activeHl = e
                realHl = 0f
                idleNodesAlpha = 0f
                if (elapsed >= connFlyDur) {
                    camLon = targetLon
                    camLat = targetLat
                    camZoom = RiftGlobeConfig.CONNECTED_ZOOM
                    connectMix = 1f
                    activeHl = 1f
                    realHl = 0f
                    idleNodesAlpha = 0f
                    revealScrambleProgress = 0f
                    revealRadarProgress = 0f
                    phase = GlobePhase.REVEAL
                    phaseStartMs = nowMs
                }
            }

            GlobePhase.REVEAL -> {
                glitchIntensity = 0f
                camLon = targetLon
                camLat = targetLat
                camZoom = RiftGlobeConfig.CONNECTED_ZOOM
                connectMix = 1f
                activeHl = 1f
                realHl = 0f
                idleNodesAlpha = 0f
                revealScrambleProgress = if (scrambleDur > 0L) (elapsed.toFloat() / scrambleDur).coerceIn(0f, 1f) else 1f
                revealRadarProgress = if (radarDur > 0L) (elapsed.toFloat() / radarDur).coerceIn(0f, 1f) else 1f
                if (elapsed >= revealTotal) {
                    revealScrambleProgress = 1f
                    revealRadarProgress = 1f
                    phase = GlobePhase.IDLE
                }
            }

            GlobePhase.DISC_FLY -> {
                glitchIntensity = 0f
                val destLon = if (hasHome) homeLon else idleLon
                val destLat = if (hasHome) homeLat else idleLat
                val p = if (discFlyDur > 0L) (elapsed.toFloat() / discFlyDur).coerceIn(0f, 1f) else 1f
                val e = RiftGlobeConfig.easeInOutCubic(p)
                camLon = lerpAngle(flyFromLon, destLon, e.toDouble())
                camLat = flyFromLat + (destLat - flyFromLat) * e.toDouble()
                camZoom = flyFromZoom + (RiftGlobeConfig.IDLE_ZOOM - flyFromZoom) * e
                connectMix = 1f - e
                // Smoothly fade departing VPN across first 72%; home country waits for disc_glitch (zero flat-grey pause)
                activeHl = if (departConnected) (1f - RiftGlobeConfig.easeInOutCubic((p / 0.72f).coerceIn(0f, 1f))) else 0f
                realHl = 0f
                idleNodesAlpha = 0f
                if (elapsed >= discFlyDur) {
                    camLon = destLon
                    camLat = destLat
                    idleLon = destLon
                    idleLat = destLat
                    camZoom = RiftGlobeConfig.IDLE_ZOOM
                    connectMix = 0f
                    activeHl = 0f
                    realHl = 0f
                    idleNodesAlpha = 0f
                    phase = GlobePhase.DISC_GLITCH
                    phaseStartMs = nowMs
                }
            }

            GlobePhase.DISC_GLITCH -> {
                val p = if (glitchDur > 0L) (elapsed.toFloat() / glitchDur).coerceIn(0f, 1f) else 1f
                glitchIntensity = RiftGlobeConfig.glitchEnvelope(p)
                glitchStepSeed = (elapsed / RiftGlobeConfig.GLITCH_STEP_MS).toInt() + 131
                // Single shared reveal curve: home country fill/border/label AND neighbor server ping pills appear synchronously!
                val reveal = RiftGlobeConfig.easeOutCubic(
                    ((p - RiftGlobeConfig.DISC_REVEAL_START) / RiftGlobeConfig.DISC_REVEAL_SPAN).coerceIn(0f, 1f)
                )
                activeHl = 0f
                realHl = reveal
                idleNodesAlpha = reveal
                if (elapsed >= glitchDur) {
                    glitchIntensity = 0f
                    realHl = 1f
                    idleNodesAlpha = 1f
                    phase = GlobePhase.DISC_BREAK
                    phaseStartMs = nowMs
                }
            }

            GlobePhase.DISC_BREAK -> {
                glitchIntensity = 0f
                activeHl = 0f
                realHl = 1f
                idleNodesAlpha = 1f
                if (elapsed >= breakDur) {
                    phase = GlobePhase.IDLE
                }
            }

            GlobePhase.IDLE -> {
                glitchIntensity = 0f
                if (connected) {
                    camLon = targetLon
                    camLat = targetLat
                    camZoom = RiftGlobeConfig.CONNECTED_ZOOM
                    connectMix = 1f
                    activeHl = 1f
                    realHl = 0f
                    idleNodesAlpha = 0f
                    frameTick++
                    return hasSecondaryArcs && scale > 0.01f
                } else {
                    connectMix = 0f
                    activeHl = 0f
                    realHl = 1f
                    idleNodesAlpha = 1f
                    camZoom = RiftGlobeConfig.IDLE_ZOOM
                    if (!dragging && !hasHome && scale > 0.01f) {
                        idleLon = (idleLon + (dtMs / 16.67) * 0.14) % 360.0
                        camLon = idleLon
                        camLat = idleLat
                        frameTick++
                        return true
                    }
                    frameTick++
                    return dragging
                }
            }
        }

        frameTick++
        return true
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
    homeCountryCode: String = "",
    homeCountryName: String = "",
    homeLat: Double = 55.75,
    homeLon: Double = 37.62,
    activePingText: String = "",
    idleNodes: List<GlobeNode> = emptyList(),
    secondaryNodes: List<GlobeNode> = emptyList(),
    interactive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val engine = remember { RiftGlobeEngine() }
    var countries by remember { mutableStateOf<List<GlobeCountry>>(WorldMapStore.cached ?: emptyList()) }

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
        if (countries.isEmpty()) {
            countries = WorldMapStore.load(context)
            engine.frameTick++
        }
    }

    // Sync props into monolithic engine without resetting active transitions
    LaunchedEffect(
        connected, countryCode, countryName, targetLat, targetLon,
        activePingText, homeCountryCode, homeCountryName, homeLat, homeLon
    ) {
        val scale = if (inPreview) 0f else RiftGlobeConfig.animatorDurationScale(context)
        engine.syncInputs(
            nextConnected = connected,
            nextCode = countryCode,
            nextName = countryName,
            nextLat = targetLat,
            nextLon = targetLon,
            nextPingText = activePingText,
            nextHomeCode = homeCountryCode,
            nextHomeName = homeCountryName,
            nextHomeLat = homeLat,
            nextHomeLon = homeLon,
            scale = scale,
            nowMs = android.os.SystemClock.uptimeMillis()
        )
    }

    // True 60/120 Hz vsync loop driven by withFrameNanos; halts cleanly when settled or paused
    val hasSecondaryArcs = connected && secondaryNodes.isNotEmpty()
    LaunchedEffect(isResumed, engine.wakeSignal, hasSecondaryArcs) {
        if (!isResumed || inPreview) return@LaunchedEffect
        val scale = RiftGlobeConfig.animatorDurationScale(context)
        engine.lastFrameMs = 0L
        var running = true
        while (running) {
            running = withFrameNanos { frameNanos ->
                engine.step(frameNanos / 1_000_000L, scale, hasSecondaryArcs)
            }
        }
    }

    // Pre-allocated Paint instances (rebuilt only on theme change, never per-frame)
    val activePillTextPaint = remember(dark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            color = if (dark) android.graphics.Color.parseColor("#0A0B0E") else android.graphics.Color.WHITE
        }
    }
    val activePillBgPaint = remember(dark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (dark) android.graphics.Color.parseColor("#F2F3F5") else android.graphics.Color.parseColor("#0F172A")
        }
    }
    val homePillTextPaint = remember(dark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            color = if (dark) android.graphics.Color.parseColor("#E2E8F0") else android.graphics.Color.parseColor("#334155")
        }
    }
    val homePillBgPaint = remember(dark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (dark) android.graphics.Color.argb(240, 30, 36, 48) else android.graphics.Color.argb(245, 241, 245, 249)
        }
    }
    val homePillBorderPaint = remember(dark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = if (dark) android.graphics.Color.argb(112, 148, 163, 184) else android.graphics.Color.argb(86, 100, 116, 139)
        }
    }
    val idlePillTextPaint = remember(dark) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }
    val idlePillBgPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
    val idlePillBorderPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f } }

    val canvasModifier = if (interactive) {
        modifier
            .clipToBounds()
            .pointerInput(engine) {
                detectDragGestures(
                    onDragStart = {
                        if (!engine.connected && engine.phase == GlobePhase.IDLE) {
                            engine.dragging = true
                            engine.wakeSignal++
                        }
                    },
                    onDragEnd = { engine.dragging = false },
                    onDragCancel = { engine.dragging = false },
                    onDrag = { change, dragAmount ->
                        if (engine.connected || engine.phase != GlobePhase.IDLE) return@detectDragGestures
                        change.consume()
                        engine.userDraggedIdle = true
                        engine.idleLon -= dragAmount.x * 0.28
                        engine.idleLat = (engine.idleLat + dragAmount.y * 0.22).coerceIn(-55.0, 65.0)
                        engine.camLon = engine.idleLon
                        engine.camLat = engine.idleLat
                        engine.frameTick++
                    }
                )
            }
    } else {
        modifier.clipToBounds()
    }

    Canvas(modifier = canvasModifier) {
        // Read single draw-phase invalidation tick (zero Compose recomposition per vsync)
        val tick = engine.frameTick
        if (tick < 0) return@Canvas

        val w = size.width
        val h = size.height
        if (w < 10f || h < 10f) return@Canvas

        val cx = w * 0.5f
        val cy = h * 0.5f
        val pad = 14.dp.toPx()
        val maxRx = (w * 0.5f - pad).coerceAtLeast(36f)
        val maxRy = (h * 0.5f - pad).coerceAtLeast(36f)
        // Base fitted radius fits cleanly inside card at IDLE_ZOOM = 1.0f; zooms genuinely by CONNECTED_ZOOM = 1.42f!
        val fitRadius = min(min(w, h) * 0.44f, min(maxRx, maxRy))
        val radius = fitRadius * engine.camZoom

        val rotLonRad = engine.camLon * DEG
        val rotLatRad = engine.camLat * DEG
        val sinRLat = sin(rotLatRad)
        val cosRLat = cos(rotLatRad)

        val inPreFly = engine.phase == GlobePhase.CONN_GLITCH || engine.phase == GlobePhase.CONN_BREAK
        val useDepart = (inPreFly || engine.phase == GlobePhase.DISC_FLY)
        val renderConnected = if (useDepart) engine.departConnected else engine.connected
        val activeCode = if (useDepart) engine.departCode else engine.targetCode
        val activeName = if (useDepart) engine.departName else engine.targetName
        val activeLat = if (useDepart) engine.departLat else engine.targetLat
        val activeLon = if (useDepart) engine.departLon else engine.targetLon
        val activePing = if (useDepart) engine.departPingText else engine.activePingText

        val activeHl = engine.activeHl
        val realHl = engine.realHl
        val idleNodesAlpha = engine.idleNodesAlpha
        val homeCode = engine.homeCode

        // 1. Subtle atmospheric fog halo
        val haloR = radius * 1.16f
        val haloAlpha = (if (dark) 0.09f else 0.18f) + engine.connectMix * 0.06f
        drawCircle(
            brush = Brush.radialGradient(
                0.76f to Color(0xFF94A3B8).copy(alpha = haloAlpha),
                1.0f to Color.Transparent,
                center = Offset(cx, cy),
                radius = haloR
            ),
            radius = haloR,
            center = Offset(cx, cy)
        )

        // 2. Matte ocean sphere (exact Rift desktop colors)
        drawCircle(
            brush = Brush.radialGradient(
                colors = if (dark) listOf(Color(0xFF1C222E), Color(0xFF141923), Color(0xFF0D1118))
                else listOf(Color(0xFFF5F7FA), Color(0xFFE6EBF1), Color(0xFFD5DDE7)),
                center = Offset(cx - radius * 0.30f, cy - radius * 0.28f),
                radius = radius * 1.15f
            ),
            radius = radius,
            center = Offset(cx, cy)
        )

        val sphereClip = engine.sphereClipPath
        sphereClip.reset()
        sphereClip.addOval(Rect(cx - radius, cy - radius, cx + radius, cy + radius))

        val landPath = engine.landPath
        val homePath = engine.homePath
        val activePath = engine.activePath
        val secCountries = engine.secondaryListScratch
        landPath.reset()
        homePath.reset()
        activePath.reset()
        secCountries.clear()

        var activeCountryObj: GlobeCountry? = null
        var homeCountryObj: GlobeCountry? = null

        for (i in countries.indices) {
            val c = countries[i]
            val isActivePoly = activeHl > 0.02f && renderConnected && activeCode.isNotEmpty() && c.code == activeCode
            val isHomePoly = realHl > 0.02f && homeCode.isNotEmpty() && c.code == homeCode
            if (isActivePoly) {
                activeCountryObj = c
                continue
            }
            if (isHomePoly) {
                homeCountryObj = c
                continue
            }
            if (activeHl > 0.02f && renderConnected && secondaryNodes.isNotEmpty()) {
                var isSec = false
                for (s in secondaryNodes.indices) {
                    val sc = secondaryNodes[s].code
                    if (sc.isNotEmpty() && sc.equals(c.code, true) && !sc.equals(activeCode, true)) {
                        isSec = true
                        break
                    }
                }
                if (isSec) {
                    secCountries.add(c)
                    continue
                }
            }
            for (r in c.rings.indices) {
                traceClippedRing(engine, landPath, c.rings[r], radius, cx, cy, rotLonRad, sinRLat, cosRLat)
            }
        }

        val landFill = if (dark) Color(0xFF2A3344) else Color(0xFFC5CDD8)
        val landStroke = if (dark) Color(0xFF141923) else Color(0xFFE7ECF2)

        clipPath(sphereClip) {
            drawPath(landPath, color = landFill)
            drawPath(landPath, color = landStroke, style = Stroke(width = 0.75.dp.toPx(), join = StrokeJoin.Round))

            // Home country highlight (visible in disconnected state & synced out of disc_glitch)
            homeCountryObj?.let { hc ->
                for (r in hc.rings.indices) {
                    traceClippedRing(engine, homePath, hc.rings[r], radius, cx, cy, rotLonRad, sinRLat, cosRLat)
                }
                drawPath(homePath, color = landFill)
                drawPath(
                    homePath,
                    color = if (dark) Color(0xFF7D95B8).copy(alpha = 0.52f * realHl)
                    else Color(0xFF475569).copy(alpha = 0.38f * realHl)
                )
                drawPath(
                    homePath,
                    color = if (dark) Color(0xFFE2E8F0).copy(alpha = 0.88f * realHl)
                    else Color(0xFF334155).copy(alpha = 0.84f * realHl),
                    style = Stroke(width = 1.4.dp.toPx(), join = StrokeJoin.Round)
                )
            }

            // Connected primary country highlight (blue #3B82F6 / #2563EB)
            activeCountryObj?.let { ac ->
                for (r in ac.rings.indices) {
                    traceClippedRing(engine, activePath, ac.rings[r], radius, cx, cy, rotLonRad, sinRLat, cosRLat)
                }
                drawPath(activePath, color = landFill)
                drawPath(
                    activePath,
                    color = if (dark) Color(0xFF3B82F6).copy(alpha = 0.62f * activeHl)
                    else Color(0xFF2563EB).copy(alpha = 0.48f * activeHl)
                )
                drawPath(
                    activePath,
                    color = if (dark) Color(0xFF60A5FA).copy(alpha = 0.96f * activeHl)
                    else Color(0xFF2563EB).copy(alpha = 0.92f * activeHl),
                    style = Stroke(width = 1.45.dp.toPx(), join = StrokeJoin.Round)
                )
            }

            // Secondary rule-group countries (cyan)
            val secPath = engine.secondaryPath
            for (i in secCountries.indices) {
                val sc = secCountries[i]
                secPath.reset()
                for (r in sc.rings.indices) {
                    traceClippedRing(engine, secPath, sc.rings[r], radius, cx, cy, rotLonRad, sinRLat, cosRLat)
                }
                drawPath(
                    secPath,
                    color = if (dark) Color(0xFF38BDF8).copy(alpha = 0.36f * activeHl)
                    else Color(0xFF0EA5E9).copy(alpha = 0.28f * activeHl)
                )
                drawPath(
                    secPath,
                    color = if (dark) Color(0xFF7DD3FC).copy(alpha = 0.85f * activeHl)
                    else Color(0xFF0284C7).copy(alpha = 0.75f * activeHl),
                    style = Stroke(width = 1.1.dp.toPx(), join = StrokeJoin.Round)
                )
            }

            // Great-circle arcs to secondary servers while connected
            if (activeHl > 0.02f && renderConnected && secondaryNodes.isNotEmpty()) {
                val v1x = cos(activeLat * DEG) * cos(activeLon * DEG)
                val v1y = cos(activeLat * DEG) * sin(activeLon * DEG)
                val v1z = sin(activeLat * DEG)
                val arcColor = if (dark) Color(0xFF7DD3FC).copy(alpha = 0.85f * activeHl)
                else Color(0xFF0EA5E9).copy(alpha = 0.85f * activeHl)
                val arcPath = engine.arcPath
                for (idx in secondaryNodes.indices) {
                    val sec = secondaryNodes[idx]
                    val v2x = cos(sec.lat * DEG) * cos(sec.lon * DEG)
                    val v2y = cos(sec.lat * DEG) * sin(sec.lon * DEG)
                    val v2z = sin(sec.lat * DEG)
                    val dot = (v1x * v2x + v1y * v2y + v1z * v2z).coerceIn(-1.0, 1.0)
                    val omega = acos(dot)
                    arcPath.reset()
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
                            if (!started) {
                                arcPath.moveTo(px, py)
                                started = true
                            } else {
                                arcPath.lineTo(px, py)
                            }
                        } else {
                            started = false
                        }
                    }
                    drawPath(arcPath, color = arcColor, style = Stroke(width = 1.8.dp.toPx()))
                }
            }

            // Soft inner limb shadow for 3D depth
            drawCircle(
                brush = Brush.radialGradient(
                    0.78f to Color.Transparent,
                    1.0f to (if (dark) Color(0x57000000) else Color(0x1F0F172A)),
                    center = Offset(cx, cy),
                    radius = radius
                ),
                radius = radius,
                center = Offset(cx, cy)
            )
        }

        // Crisp outer sphere rim
        drawCircle(
            color = if (dark) Color(0x3894A3B8) else Color(0x4064748B),
            radius = radius,
            center = Offset(cx, cy),
            style = Stroke(width = 1.dp.toPx())
        )

        // Surgical canvas glitch runs BEFORE pills so lines pass cleanly behind text (zero dark veil)
        if (engine.glitchIntensity > 0.015f) {
            drawSurgicalGlitch(
                cx = cx,
                cy = cy,
                radius = radius,
                sphereClip = sphereClip,
                landPath = landPath,
                intensity = engine.glitchIntensity,
                seed = engine.glitchStepSeed,
                dark = dark
            )
        }

        // 3. Disconnected layer: home dot + label AND neighbor server ping pills (100% synced out of disc_glitch)
        engine.placedBoxes.clear()
        val showConnectedLayer = activeHl > 0.02f && renderConnected
        val showDisconnectedLayer = realHl > 0.02f && !showConnectedLayer

        if (showDisconnectedLayer && engine.hasHome) {
            val hLatR = engine.homeLat * DEG
            val hDLon = engine.homeLon * DEG - rotLonRad
            val hx3 = cos(hLatR) * sin(hDLon)
            val hy3 = cosRLat * sin(hLatR) - sinRLat * cos(hLatR) * cos(hDLon)
            val hz3 = sinRLat * sin(hLatR) + cosRLat * cos(hLatR) * cos(hDLon)
            if (hz3 > 0.02) {
                val hsx = cx + radius * hx3.toFloat()
                val hsy = cy - radius * hy3.toFloat()
                drawCircle(
                    color = (if (dark) Color(0xFF0F1115) else Color.White).copy(alpha = realHl),
                    radius = 4.8.dp.toPx(),
                    center = Offset(hsx, hsy)
                )
                drawCircle(
                    color = (if (dark) Color(0xFF94A3B8) else Color(0xFF64748B)).copy(alpha = realHl),
                    radius = 4.8.dp.toPx(),
                    center = Offset(hsx, hsy),
                    style = Stroke(width = 1.8.dp.toPx())
                )
                drawCircle(
                    color = (if (dark) Color(0xFFCBD5E1) else Color(0xFF475569)).copy(alpha = realHl),
                    radius = 2.1.dp.toPx(),
                    center = Offset(hsx, hsy)
                )

                val hLabel = homeCountryObj?.name?.ifBlank { engine.homeName } ?: engine.homeName
                if (hLabel.isNotBlank()) {
                    homePillTextPaint.textSize = 11.5.sp.toPx()
                    homePillTextPaint.alpha = (255 * realHl).toInt()
                    homePillBgPaint.alpha = ((if (dark) 240 else 245) * realHl).toInt()
                    homePillBorderPaint.alpha = ((if (dark) 112 else 86) * realHl).toInt()
                    val padH = 9.dp.toPx()
                    val bh = 23.dp.toPx()
                    val tw = homePillTextPaint.measureText(hLabel)
                    val bw = tw + padH * 2f
                    val edgePad = 8.dp.toPx()
                    var lx = hsx + 10.dp.toPx()
                    var ly = hsy - bh * 0.5f
                    if (lx + bw > w - edgePad) lx = hsx - bw - 10.dp.toPx()
                    lx = lx.coerceIn(edgePad, (w - bw - edgePad).coerceAtLeast(edgePad))
                    ly = ly.coerceIn(edgePad, (h - bh - edgePad).coerceAtLeast(edgePad))
                    val rect = engine.acquireRect()
                    rect.set(lx, ly, lx + bw, ly + bh)
                    engine.placedBoxes.add(rect)
                    val nc = drawContext.canvas.nativeCanvas
                    nc.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, homePillBgPaint)
                    nc.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, homePillBorderPaint)
                    val fm = homePillTextPaint.fontMetrics
                    nc.drawText(hLabel, rect.left + padH, rect.centerY() - (fm.ascent + fm.descent) * 0.5f, homePillTextPaint)
                }
            }
        }

        // Neighbor server pins + ping pills (synced identically with home country via idleNodesAlpha)
        if (showDisconnectedLayer && idleNodesAlpha > 0.02f && idleNodes.isNotEmpty()) {
            val edgePad = 8.dp.toPx()
            val padH = 7.dp.toPx()
            val bh = 20.dp.toPx()
            idlePillTextPaint.textSize = 10.5.sp.toPx()
            val fm = idlePillTextPaint.fontMetrics
            for (i in idleNodes.indices) {
                val node = idleNodes[i]
                val latR = node.lat * DEG
                val dLon = node.lon * DEG - rotLonRad
                val x3 = cos(latR) * sin(dLon)
                val y3 = cosRLat * sin(latR) - sinRLat * cos(latR) * cos(dLon)
                val z3 = sinRLat * sin(latR) + cosRLat * cos(latR) * cos(dLon)
                if (z3 <= 0.04) continue
                val limbFade = if (z3 < 0.24) ((z3.toFloat() - 0.04f) / 0.20f).coerceIn(0f, 1f) else 1f
                val nodeAlpha = idleNodesAlpha * limbFade
                if (nodeAlpha <= 0.02f) continue
                val sx = cx + radius * x3.toFloat()
                val sy = cy - radius * y3.toFloat()
                if (sx < edgePad || sx > w - edgePad || sy < edgePad || sy > h - edgePad) continue

                val ringColor = when {
                    node.selected -> if (dark) Color(0xFF3B82F6) else Color(0xFF2563EB)
                    node.pingMs in 1..149 -> Color(0xFF22C55E)
                    else -> Color(0xFF94A3B8)
                }
                val dotR = (if (node.selected) 4.6f else 3.8f).dp.toPx()
                drawCircle((if (dark) Color(0xFF0F1115) else Color.White).copy(alpha = nodeAlpha), radius = dotR, center = Offset(sx, sy))
                drawCircle(ringColor.copy(alpha = nodeAlpha), radius = dotR, center = Offset(sx, sy), style = Stroke(width = 1.8.dp.toPx()))

                val tag = if (node.pingText.isNotBlank()) "${node.code.ifBlank { "SRV" }} · ${node.pingText}" else node.code.ifBlank { "SRV" }
                val tw = idlePillTextPaint.measureText(tag)
                val bw = tw + padH * 2f
                val preferLeft = sx > cx + radius * 0.35f
                val bx = (if (preferLeft) sx - bw - 8.dp.toPx() else sx + 8.dp.toPx())
                    .coerceIn(edgePad, (w - bw - edgePad).coerceAtLeast(edgePad))
                val by = (sy - bh * 0.5f).coerceIn(edgePad, (h - bh - edgePad).coerceAtLeast(edgePad))

                var overlaps = false
                for (bIdx in engine.placedBoxes.indices) {
                    val b = engine.placedBoxes[bIdx]
                    if (bx < b.right + 4f && bx + bw + 4f > b.left && by < b.bottom + 2f && by + bh + 2f > b.top) {
                        overlaps = true
                        break
                    }
                }
                if (!overlaps) {
                    val rect = engine.acquireRect()
                    rect.set(bx, by, bx + bw, by + bh)
                    engine.placedBoxes.add(rect)
                    val nc = drawContext.canvas.nativeCanvas
                    idlePillBgPaint.color = when {
                        node.selected -> if (dark) android.graphics.Color.argb((255 * nodeAlpha).toInt(), 59, 130, 246)
                        else android.graphics.Color.argb((255 * nodeAlpha).toInt(), 37, 99, 235)
                        dark -> android.graphics.Color.argb((228 * nodeAlpha).toInt(), 15, 17, 21)
                        else -> android.graphics.Color.argb((240 * nodeAlpha).toInt(), 255, 255, 255)
                    }
                    idlePillBorderPaint.color = when {
                        node.selected -> android.graphics.Color.argb((255 * nodeAlpha).toInt(), 96, 165, 250)
                        dark -> android.graphics.Color.argb((90 * nodeAlpha).toInt(), 148, 163, 184)
                        else -> android.graphics.Color.argb((42 * nodeAlpha).toInt(), 15, 23, 42)
                    }
                    nc.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, idlePillBgPaint)
                    nc.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, idlePillBorderPaint)
                    idlePillTextPaint.color = if (node.selected) android.graphics.Color.WHITE
                    else if (dark) android.graphics.Color.parseColor("#E2E8F0")
                    else android.graphics.Color.parseColor("#0F172A")
                    idlePillTextPaint.alpha = (255 * nodeAlpha).toInt()
                    nc.drawText(tag, rect.left + padH, rect.centerY() - (fm.ascent + fm.descent) * 0.5f, idlePillTextPaint)
                }
            }
        }

        // 4. Connected primary server dot + radar wave + ping pill (dead-center, never clipped by card edge)
        if (showConnectedLayer) {
            val latR = activeLat * DEG
            val dLon = activeLon * DEG - rotLonRad
            val x3 = cos(latR) * sin(dLon)
            val y3 = cosRLat * sin(latR) - sinRLat * cos(latR) * cos(dLon)
            val z3 = sinRLat * sin(latR) + cosRLat * cos(latR) * cos(dLon)
            if (z3 > -0.05) {
                val sx = cx + radius * x3.toFloat()
                val sy = cy - radius * y3.toFloat()
                val accent = if (dark) Color(0xFF3B82F6) else Color(0xFF2563EB)

                // Concentric radar wave on arrival (REVEAL_RADAR_MS = 480ms)
                if (engine.revealRadarProgress in 0.001f..0.999f) {
                    val rp = RiftGlobeConfig.easeOutCubic(engine.revealRadarProgress)
                    drawCircle(
                        color = accent.copy(alpha = (1f - rp) * 0.62f * activeHl),
                        radius = 8.dp.toPx() + rp * 40.dp.toPx(),
                        center = Offset(sx, sy),
                        style = Stroke(width = 2.dp.toPx())
                    )
                    if (rp > 0.18f) {
                        val rp2 = RiftGlobeConfig.easeOutCubic(((engine.revealRadarProgress - 0.18f) / 0.82f).coerceIn(0f, 1f))
                        drawCircle(
                            color = Color(0xFF38BDF8).copy(alpha = (1f - rp2) * 0.36f * activeHl),
                            radius = 6.dp.toPx() + rp2 * 28.dp.toPx(),
                            center = Offset(sx, sy),
                            style = Stroke(width = 1.4.dp.toPx())
                        )
                    }
                }

                drawCircle((if (dark) Color(0xFF0F1115) else Color.White).copy(alpha = activeHl), radius = 5.2.dp.toPx(), center = Offset(sx, sy))
                drawCircle(accent.copy(alpha = activeHl), radius = 5.2.dp.toPx(), center = Offset(sx, sy), style = Stroke(width = 2.dp.toPx()))
                drawCircle(accent.copy(alpha = activeHl), radius = 2.4.dp.toPx(), center = Offset(sx, sy))

                val label = activeCountryObj?.name?.ifBlank { activeName } ?: activeName
                val pillBase = buildString {
                    if (activeCode.isNotEmpty() && activePing.isNotBlank()) {
                        append(activeCode).append(" · ").append(activePing)
                    } else if (label.isNotBlank()) {
                        append(label)
                        if (activePing.isNotBlank()) append(" · ").append(activePing)
                    }
                }
                if (pillBase.isNotBlank()) {
                    val display = if (engine.revealScrambleProgress < 1f) {
                        scrambleDisplayText(pillBase, engine.revealScrambleProgress, engine.glitchStepSeed + 7)
                    } else {
                        pillBase
                    }
                    activePillTextPaint.textSize = 12.sp.toPx()
                    activePillTextPaint.alpha = (255 * activeHl).toInt()
                    activePillBgPaint.alpha = (255 * activeHl).toInt()
                    val padH = 11.dp.toPx()
                    val bh = 25.dp.toPx()
                    val tw = activePillTextPaint.measureText(display)
                    val bw = (tw + padH * 2f).coerceAtMost((w - 16.dp.toPx()).coerceAtLeast(48f))
                    val edgePad = 8.dp.toPx()
                    var lx = sx + 12.dp.toPx()
                    var ly = sy - bh - 4.dp.toPx()
                    if (lx + bw > w - edgePad) lx = sx - bw - 12.dp.toPx()
                    if (ly < edgePad) ly = sy + 10.dp.toPx()
                    lx = lx.coerceIn(edgePad, (w - bw - edgePad).coerceAtLeast(edgePad))
                    ly = ly.coerceIn(edgePad, (h - bh - edgePad).coerceAtLeast(edgePad))
                    val rect = engine.acquireRect()
                    rect.set(lx, ly, lx + bw, ly + bh)
                    val nc = drawContext.canvas.nativeCanvas
                    nc.drawRoundRect(rect, bh * 0.5f, bh * 0.5f, activePillBgPaint)
                    val fm = activePillTextPaint.fontMetrics
                    nc.drawText(display, rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) * 0.5f, activePillTextPaint)
                }
            }
        }
    }
}

private fun DrawScope.drawSurgicalGlitch(
    cx: Float,
    cy: Float,
    radius: Float,
    sphereClip: Path,
    landPath: Path,
    intensity: Float,
    seed: Int,
    dark: Boolean
) {
    val pxScale = density
    val sliceRange = RiftGlobeConfig.GLITCH_SLICE_MAX - RiftGlobeConfig.GLITCH_SLICE_MIN + 1
    val sliceCount = RiftGlobeConfig.GLITCH_SLICE_MIN +
        (prng01(seed * 31 + 3) * sliceRange).toInt().coerceIn(0, sliceRange - 1)
    val cyanStroke = (if (dark) Color(0xFF38BDF8) else Color(0xFF0EA5E9))
        .copy(alpha = RiftGlobeConfig.GLITCH_CONTOUR_ALPHA_CYAN * intensity)
    val whiteStroke = (if (dark) Color(0xFFF0F9FF) else Color.White)
        .copy(alpha = RiftGlobeConfig.GLITCH_CONTOUR_ALPHA_WHITE * intensity)

    // 1. 2-4 narrow horizontal clip slices with X-shift & cyan/white contour split (zero dark veil)
    clipPath(sphereClip) {
        for (i in 0 until sliceCount) {
            val r1 = prng01(seed * 97 + i * 19 + 5)
            val r2 = prng01(seed * 53 + i * 29 + 11)
            val r3 = prng01(seed * 71 + i * 41 + 17)
            val yRatio = (r1 * 1.48f) - 0.74f
            val sliceH = (RiftGlobeConfig.GLITCH_SLICE_HEIGHT_MIN +
                r2 * (RiftGlobeConfig.GLITCH_SLICE_HEIGHT_MAX - RiftGlobeConfig.GLITCH_SLICE_HEIGHT_MIN)) * pxScale
            val top = cy + radius * yRatio - sliceH * 0.5f
            val dir = if (r3 < 0.5f) -1f else 1f
            val shiftX = dir * (RiftGlobeConfig.GLITCH_SHIFT_X_MIN +
                r3 * (RiftGlobeConfig.GLITCH_SHIFT_X_MAX - RiftGlobeConfig.GLITCH_SHIFT_X_MIN)) * pxScale * intensity

            clipRect(left = cx - radius, top = top, right = cx + radius, bottom = top + sliceH) {
                translate(left = shiftX, top = 0f) {
                    drawPath(landPath, color = cyanStroke, style = Stroke(width = 1.15f * pxScale))
                }
                translate(left = -shiftX * 0.65f, top = 0f) {
                    drawPath(landPath, color = whiteStroke, style = Stroke(width = 0.95f * pxScale))
                }
            }
        }
    }

    // 2. 3-5 fine horizontal scanlines with 6-14px overhang past sphere rim
    val lineRange = RiftGlobeConfig.GLITCH_LINE_MAX - RiftGlobeConfig.GLITCH_LINE_MIN + 1
    val lineCount = RiftGlobeConfig.GLITCH_LINE_MIN +
        (prng01(seed * 43 + 9) * lineRange).toInt().coerceIn(0, lineRange - 1)
    for (i in 0 until lineCount) {
        val ry = prng01(seed * 61 + i * 23 + 13)
        val re = prng01(seed * 83 + i * 37 + 19)
        val rc = prng01(seed * 89 + i * 17 + 23)
        val dy = ((ry * 1.66f) - 0.83f) * radius
        val chordHalf = sqrt((radius * radius - dy * dy).coerceAtLeast(0f))
        if (chordHalf <= 4f) continue
        val overhang = (RiftGlobeConfig.GLITCH_EDGE_EXTEND_MIN +
            re * (RiftGlobeConfig.GLITCH_EDGE_EXTEND_MAX - RiftGlobeConfig.GLITCH_EDGE_EXTEND_MIN)) * pxScale
        val isCyan = rc > 0.42f
        val lineColor = if (isCyan) {
            (if (dark) Color(0xFF38BDF8) else Color(0xFF0EA5E9))
                .copy(alpha = RiftGlobeConfig.GLITCH_LINE_ALPHA_CYAN * intensity)
        } else {
            (if (dark) Color(0xFFF0F9FF) else Color(0xFF334155))
                .copy(alpha = RiftGlobeConfig.GLITCH_LINE_ALPHA_WHITE * intensity)
        }
        val y = cy + dy
        drawLine(
            color = lineColor,
            start = Offset(cx - chordHalf - overhang, y),
            end = Offset(cx + chordHalf + overhang, y),
            strokeWidth = (if (isCyan) 1.35f else 1.0f) * pxScale,
            cap = StrokeCap.Round
        )
    }

    // 3. Subtle rim glint on glitch peak (zero dark veil)
    drawCircle(
        color = (if (dark) Color(0xFFBAE6FD) else Color(0xFF0EA5E9))
            .copy(alpha = RiftGlobeConfig.GLITCH_RIM_ALPHA * intensity),
        radius = radius,
        center = Offset(cx, cy),
        style = Stroke(width = 1.2f * pxScale)
    )
}

private fun traceClippedRing(
    engine: RiftGlobeEngine,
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
    engine.ensureRingBuffers(n)
    val xs = engine.xsBuf
    val ys = engine.ysBuf
    val zs = engine.zsBuf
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
                emit(ix, iy)
                lastExitAngle = angle
                pendingExit = true
            } else {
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
