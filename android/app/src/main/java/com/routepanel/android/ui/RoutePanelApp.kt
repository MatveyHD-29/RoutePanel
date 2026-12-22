package com.routepanel.android.ui

import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AltRoute
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.routepanel.android.data.*
import com.routepanel.android.vpn.RoutePanelVpnService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot

private val LocalTopBarPadding = compositionLocalOf { 0.dp }
private val LocalBottomBarPadding = compositionLocalOf { 0.dp }

@Composable
fun RoutePanelApp(
    repository: AppRepository,
    onRequestConnect: () -> Unit,
    onRequestDisconnect: () -> Unit,
    onSwitchLiveProxy: (String) -> Unit,
    onChangeLauncherIcon: (String) -> Unit
) {
    val context = LocalContext.current
    val state by repository.state.collectAsState()
    val runtime by RoutePanelVpnService.runtime.collectAsState()
    val pings by repository.pings.collectAsState()
    val geoMap by repository.geo.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var routingSubTab by rememberSaveable { mutableIntStateOf(0) }
    var logsSubTab by rememberSaveable { mutableIntStateOf(0) }
    val p = rpPalette(state.theme == "dark")

    BackHandler(enabled = tab != 0) {
        when {
            tab == 2 && routingSubTab != 0 -> routingSubTab = 0
            tab == 3 && logsSubTab != 0 -> logsSubTab = 0
            else -> tab = 0
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("Не удалось прочитать файл")
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "imported"
            repository.importFullContent(name, content)
        }.onSuccess { msg ->
            scope.launch { snackbar.showSnackbar(msg) }
        }.onFailure { err ->
            scope.launch { snackbar.showSnackbar("Ошибка импорта: ${err.message}") }
        }
    }

    val exportFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val json = repository.exportBackupJson()
            context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                ?: error("Не удалось записать файл")
        }.onSuccess {
            scope.launch { snackbar.showSnackbar("Полная резервная копия сохранена") }
        }.onFailure { err ->
            scope.launch { snackbar.showSnackbar("Ошибка экспорта: ${err.message}") }
        }
    }

    val exportConfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val conf = repository.state.value.confText
            context.contentResolver.openOutputStream(uri)?.use { it.write(conf.toByteArray()) }
                ?: error("Не удалось записать .conf")
        }.onSuccess {
            scope.launch { snackbar.showSnackbar("Файл конфигурации экспортирован") }
        }.onFailure { err ->
            scope.launch { snackbar.showSnackbar("Ошибка экспорта .conf: ${err.message}") }
        }
    }

    var availableUpdate by remember { mutableStateOf<Updater.UpdateInfo?>(null) }

    LaunchedEffect(Unit) {
        delay(3500)
        runCatching { Updater.check() }.getOrNull()?.let { info ->
            availableUpdate = info
            if (info.available) {
                snackbar.showSnackbar("Доступно обновление v${info.latestVersion} (Настройки → Обновить)")
            }
        }
    }

    LaunchedEffect(runtime.error) {
        if (runtime.error.isNotEmpty()) snackbar.showSnackbar(runtime.error)
    }

    LaunchedEffect(state.subUpdateHours, state.subscriptions.size) {
        if (state.subUpdateHours <= 0 || state.subscriptions.isEmpty()) return@LaunchedEffect
        while (true) {
            delay(10 * 60 * 1000L)
            val intervalMs = state.subUpdateHours * 3600_000L
            for (sub in repository.state.value.subscriptions) {
                val last = runCatching { java.time.Instant.parse(sub.updated).toEpochMilli() }.getOrDefault(0L)
                if (System.currentTimeMillis() - last >= intervalMs) {
                    try {
                        repository.refreshSubscription(sub.id)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    LaunchedEffect(runtime.connected) {
        if (!runtime.connected) {
            repository.ensureHomeGeo()
        }
    }

    LaunchedEffect(state.profiles.size) {
        if (state.profiles.isEmpty()) return@LaunchedEffect
        delay(1200)
        for (prof in repository.state.value.profiles) {
            launch { repository.ensureGeo(prof.server) }
        }
        val unpinged = repository.state.value.profiles.filter { it.id !in repository.pings.value }
        for (prof in unpinged) {
            launch { repository.pingProfile(prof) }
        }
    }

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

    LaunchedEffect(runtime.connected, state.activeProfileId, isResumed) {
        if (!runtime.connected || !isResumed) return@LaunchedEffect
        while (true) {
            val active = repository.state.value.profiles.find { it.id == repository.state.value.activeProfileId }
                ?: repository.state.value.profiles.firstOrNull()
            if (active != null) repository.pingProfile(active)
            delay(30_000L)
        }
    }

    RoutePanelTheme(darkTheme = p.isDark) {
        var rootTopY by remember { mutableFloatStateOf(0f) }
        var powerBtnCenterYInRoot by remember { mutableFloatStateOf(-1f) }
        val globeController = remember { GlobeController() }
        val density = LocalDensity.current
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(p.page)
                .onGloballyPositioned { rootTopY = it.positionInRoot().y }
        ) {
        val isWide = maxWidth >= 600.dp
        val isHomeTab = tab == 0
        var topBarHeight by remember { mutableStateOf(64.dp) }
        var bottomBarHeight by remember { mutableStateOf(if (isWide) 0.dp else 96.dp) }
        val navItems = listOf(
            Pair("Главная", 0),
            Pair("Серверы", 1),
            Pair("Правила", 2),
            Pair("Логи", 3),
            Pair("Настройки", 4)
        )
        val pageBgColor = p.page
        val bgBackdrop = rememberLayerBackdrop {
            drawRect(pageBgColor)
            drawContent()
        }
        val contentBackdrop = rememberLayerBackdrop {
            drawRect(pageBgColor)
            drawContent()
        }

        // Captures Layer 1 (Globe) + Layer 2 (Scrolling Tab Content) as live backdrop for Layer 3 floating bars
        Box(Modifier.fillMaxSize().layerBackdrop(contentBackdrop)) {
            // LAYER 1 (Background): Shared animated globe layer captured into bgBackdrop for Layer 2 controls
            SharedGlobeBackdrop(
                p = p,
                state = state,
                runtime = runtime,
                geoMap = geoMap,
                pings = pings,
                isHomeTab = isHomeTab,
                isWide = isWide,
                horizonFromBottom = if (isWide) null else 179.dp + bottomBarHeight,
                exactHorizonYInRootPx = if (!isWide && powerBtnCenterYInRoot > 0f) (powerBtnCenterYInRoot - rootTopY) else null,
                topSafeInsetDp = topBarHeight + 14.dp,
                controller = globeController,
                repository = repository,
                modifier = Modifier.fillMaxSize().layerBackdrop(bgBackdrop)
            )

            // LAYER 2 (Tab Content): Edge-to-edge scrollable screens with real live bgBackdrop
            CompositionLocalProvider(
                LocalTopBarPadding provides topBarHeight,
                LocalBottomBarPadding provides if (isWide) 0.dp else bottomBarHeight,
                LocalGlassBackdrop provides bgBackdrop
            ) {
                Row(Modifier.fillMaxSize()) {
                if (isWide) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .padding(top = topBarHeight)
                            .navigationBarsPadding()
                            .padding(start = 12.dp, top = 8.dp, bottom = 12.dp)
                    ) {
                        RpGlassPill(
                            p = p,
                            shape = RoundedCornerShape(26.dp),
                            color = p.glassDockBg,
                            borderColor = p.glassBorder,
                            modifier = Modifier.width(78.dp).fillMaxHeight()
                        ) {
                            Column(
                                Modifier.fillMaxSize().padding(vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                navItems.forEach { (label, idx) ->
                                    val active = tab == idx
                                    val tint = if (active) p.navActiveInk else p.muted
                                    Column(
                                        modifier = Modifier
                                            .width(64.dp)
                                            .clip(RoundedCornerShape(RiftRadius.Card))
                                            .background(if (active) p.navActiveBg else Color.Transparent)
                                            .border(
                                                if (active) 1.dp else 0.dp,
                                                if (active) p.navActiveBorder else Color.Transparent,
                                                RoundedCornerShape(RiftRadius.Card)
                                            )
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = { tab = idx }
                                            )
                                            .padding(vertical = 7.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        RiftNavIcon(idx = idx, tint = tint, size = 21.dp)
                                        Text(
                                            label,
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                            color = tint
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    val pageMod = if (isWide && tab != 0) Modifier.widthIn(max = 780.dp).fillMaxSize() else Modifier.fillMaxSize()
                    Box(pageMod) {
                        when (tab) {
                            0 -> HomeScreen(
                                p = p,
                                state = state,
                                runtime = runtime,
                                geoMap = geoMap,
                                pings = pings,
                                isWide = isWide,
                                repository = repository,
                                globeController = globeController,
                                onPowerButtonCenterY = { powerBtnCenterYInRoot = it },
                                onToggleConnect = {
                                    if (runtime.connected || runtime.connecting) {
                                        onRequestDisconnect()
                                    } else if (state.profiles.isEmpty() && state.mode != "direct") {
                                        scope.launch { snackbar.showSnackbar("Сначала добавьте сервер, подписку или сделайте «Импорт»") }
                                    } else {
                                        onRequestConnect()
                                    }
                                },
                                onSelectMode = { m ->
                                    val changed = state.mode != m
                                    repository.update { it.copy(mode = m) }
                                    if (changed && runtime.connected) onRequestConnect()
                                },
                                onOpenServers = { tab = 1 }
                            )
                    1 -> ServersScreen(
                        p = p,
                        state = state,
                        pings = pings,
                        repository = repository,
                        onSelectProfile = { prof ->
                            val prev = state.profiles.find { it.id == state.activeProfileId }
                            repository.update { it.copy(activeProfileId = prof.id) }
                            if (runtime.connected) {
                                if (prev?.type.equals("http", true) || prof.type.equals("http", true)) {
                                    onRequestConnect()
                                } else {
                                    onSwitchLiveProxy("node-${prof.id}")
                                }
                            }
                        },
                        onNotify = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                    )
                    2 -> RoutingScreen(
                        p = p,
                        state = state,
                        subTab = routingSubTab,
                        onSubTabChange = { routingSubTab = it },
                        repository = repository,
                        onNotify = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                    )
                    3 -> LogsScreen(
                        p = p,
                        state = state,
                        runtime = runtime,
                        subTab = logsSubTab,
                        onSubTabChange = { logsSubTab = it },
                        repository = repository,
                        onNotify = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                    )
                    4 -> SettingsScreen(
                        p = p,
                        state = state,
                        availableUpdate = availableUpdate,
                        onUpdateInfo = { availableUpdate = it },
                        repository = repository,
                        onImportFull = { importFileLauncher.launch(arrayOf("*/*")) },
                        onExportFull = { exportFileLauncher.launch("rift-backup.json") },
                        onImportConf = { importFileLauncher.launch(arrayOf("*/*")) },
                        onExportConf = { exportConfLauncher.launch(state.confName.ifBlank { "rift.conf" }) },
                        onChangeLauncherIcon = onChangeLauncherIcon,
                        onNotify = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                    )
                        }
                    }
                    }
                }
            }
        }

        // LAYER 3 (Overlays): Floating top RoutePanel capsule & LiquidBottomTabs-style BottomBar refracting live contentBackdrop
        CompositionLocalProvider(LocalGlassBackdrop provides contentBackdrop) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    topBarHeight = with(density) { coords.size.height.toDp() }
                }
                .statusBarsPadding()
                .padding(top = 8.dp, bottom = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            RpGlassPill(
                p = p,
                color = p.glassBg,
                borderColor = p.glassBorder
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    RoutePanelLogo(style = state.appIcon, size = 24.dp)
                    Text(
                        "Rift",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = p.ink,
                        letterSpacing = (-0.3).sp
                    )
                }
            }
        }

        if (!isWide) {
            val dockHaptic = LocalHapticFeedback.current
            val inPreviewDock = LocalInspectionMode.current
            // Soft bottom edge scrim behind floating BottomBar so white buttons stay dark while glass remains crystal-clear
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(bottomBarHeight + 28.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.45f to p.page.copy(alpha = if (p.isDark) 0.55f else 0.40f),
                            1.0f to p.page.copy(alpha = if (p.isDark) 0.88f else 0.72f)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        bottomBarHeight = with(density) { coords.size.height.toDp() }
                    }
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                RpGlassPill(
                    p = p,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(30.dp),
                    color = p.glassDockBg,
                    borderColor = p.glassBorder,
                    blurRadius = 8.dp,
                    scrimAlpha = 0.22f
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    ) {
                        val tabWidth = maxWidth / navItems.size
                        val indicatorX by animateDpAsState(
                            targetValue = tabWidth * tab,
                            animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
                            label = "dock_tab_indicator"
                        )
                        val dropletShape = RoundedCornerShape(24.dp)
                        val dropletMod = if (!inPreviewDock && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Modifier
                                .offset(x = indicatorX)
                                .width(tabWidth)
                                .height(50.dp)
                                .drawBackdrop(
                                    backdrop = contentBackdrop,
                                    shape = { dropletShape },
                                    highlight = { Highlight.Default },
                                    effects = {
                                        vibrancy()
                                        blur(2.dp.toPx())
                                        lens(
                                            refractionHeight = 12.dp.toPx(),
                                            refractionAmount = 24.dp.toPx(),
                                            depthEffect = true,
                                            chromaticAberration = true
                                        )
                                    },
                                    onDrawSurface = {
                                        drawRect(
                                            if (p.isDark) Color(0xFF4F94FF).copy(alpha = 0.18f)
                                            else Color(0xFF2563EB).copy(alpha = 0.14f)
                                        )
                                    }
                                )
                        } else {
                            Modifier
                                .offset(x = indicatorX)
                                .width(tabWidth)
                                .height(50.dp)
                                .clip(dropletShape)
                                .background(
                                    if (p.isDark) Color(0xFF4F94FF).copy(alpha = 0.16f)
                                    else Color(0xFF2563EB).copy(alpha = 0.12f)
                                )
                                .border(
                                    0.8.dp,
                                    Brush.verticalGradient(
                                        0.0f to Color.White.copy(alpha = if (p.isDark) 0.35f else 0.75f),
                                        1.0f to Color(0xFF60A5FA).copy(alpha = 0.20f)
                                    ),
                                    dropletShape
                                )
                        }
                        // LiquidBottomTabs sliding liquid glass droplet behind active tab
                        Box(dropletMod)
                        Row(
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            navItems.forEach { (label, idx) ->
                                val active = tab == idx
                                val tint = if (active) p.navActiveInk else if (p.isDark) Color(0xFFD1D5DB) else p.muted
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(24.dp))
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = {
                                                if (tab != idx) {
                                                    dockHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    tab = idx
                                                }
                                            }
                                        ),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
                                ) {
                                    RiftNavIcon(idx = idx, tint = tint, size = 21.dp)
                                    Text(
                                        label,
                                        fontSize = 10.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        color = tint,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }
        // Top-center floating pill toast (matches Windows v2.0+)
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp)
        ) { data ->
            val msg = data.visuals.message
            val isError = msg.startsWith("Ошибка", ignoreCase = true) ||
                msg.startsWith("Ядро не запустилось", ignoreCase = true) ||
                msg.contains("не удалось", ignoreCase = true) ||
                msg.contains("Сначала", ignoreCase = true)
            val bgColor = when {
                isError && p.isDark -> Color(0xFF2B1416)
                isError -> Color(0xFFFEF2F2)
                else -> p.page
            }
            val borderColor = if (isError) Color(0x88DC2626) else p.accent.copy(alpha = 0.55f)
            val textColor = when {
                isError && p.isDark -> Color(0xFFFECACA)
                isError -> Color(0xFF991B1B)
                else -> p.ink
            }
            val dotColor = if (isError) Color(0xFFDC2626) else p.accent
            Surface(
                onClick = { data.dismiss() },
                modifier = Modifier.padding(horizontal = 16.dp),
                shape = RoundedCornerShape(999.dp),
                color = bgColor,
                border = BorderStroke(1.dp, borderColor),
                shadowElevation = 14.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                    Text(msg, color = textColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 3)
                }
            }
        }
        }
    }
}

@Composable
private fun SharedGlobeBackdrop(
    p: RpPalette,
    state: AppState,
    runtime: RuntimeState,
    geoMap: Map<String, AppRepository.GeoInfo>,
    pings: Map<String, String>,
    isHomeTab: Boolean,
    isWide: Boolean,
    horizonFromBottom: Dp?,
    exactHorizonYInRootPx: Float? = null,
    topSafeInsetDp: Dp = 64.dp,
    controller: GlobeController? = null,
    repository: AppRepository? = null,
    modifier: Modifier = Modifier
) {
    val active = state.profiles.find { it.id == state.activeProfileId } ?: state.profiles.firstOrNull()
    LaunchedEffect(active?.server) {
        active?.server?.let { repository?.ensureGeo(it) }
    }
    val geo = active?.server?.let { geoMap[it] }
    val idleNodes = remember(state.profiles, geoMap, pings, active?.id) {
        val grouped = linkedMapOf<String, GlobeNode>()
        for (prof in state.profiles) {
            val g = geoMap[prof.server] ?: continue
            val code = g.countryCode.uppercase()
            val key = code.ifEmpty { "${(g.lat / 2).toInt()}_${(g.lon / 2).toInt()}" }
            val raw = pings[prof.id] ?: ""
            val ms = raw.substringBefore(" ").toIntOrNull() ?: 0
            val isSel = prof.id == active?.id
            val prev = grouped[key]
            val better = prev == null || (isSel && !prev.selected) || (!prev.selected && ms > 0 && (prev.pingMs <= 0 || ms < prev.pingMs))
            if (better) {
                grouped[key] = GlobeNode(
                    code = code.ifEmpty { prof.name.take(3).uppercase() },
                    country = g.country,
                    label = prof.name,
                    lat = g.lat,
                    lon = g.lon,
                    pingText = if (ms > 0) "$ms мс" else "",
                    pingMs = ms,
                    selected = isSel || (prev?.selected == true)
                )
            }
        }
        grouped.values.toList()
    }
    val secondaryNodes = remember(runtime.connected, state.mode, state.confText, state.profiles, geoMap, active?.id) {
        if (!runtime.connected || state.mode != "rules") emptyList()
        else {
            val seen = mutableSetOf(active?.id ?: "")
            val parsed = ConfManager.parse(state.confText)
            buildList {
                for (grp in parsed.groups) {
                    if (!grp.enabled) continue
                    val pol = grp.policy.trim()
                    if (pol.isEmpty() || pol.uppercase() in setOf("DIRECT", "PROXY", "REJECT", "REJECT-DROP")) continue
                    val target = state.profiles.find { it.id == pol || it.name == pol } ?: continue
                    if (!seen.add(target.id)) continue
                    val tg = geoMap[target.server] ?: continue
                    add(GlobeNode(tg.countryCode, tg.country, target.name, tg.lat, tg.lon))
                }
            }
        }
    }

    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val homeGeo = geoMap["__home__"]
    val activePingText = active?.id?.let { pings[it] }?.takeIf { it.isNotBlank() && it != "…" && it != "ошибка" } ?: ""
    val reducedMotion = !inPreview && RiftMotion.isReducedMotion(context)
    val animatedBgProgress by animateFloatAsState(
        targetValue = if (isHomeTab) 0f else 1f,
        animationSpec = if (reducedMotion) tween(0) else spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
        label = "globe_tab_bg"
    )
    val zoomDurMs = if (reducedMotion) 0 else (if (runtime.connected) RiftMotion.CONNECT_FLY_MS else RiftMotion.DISCONNECT_FLY_MS).toInt()
    val animatedZoomProgress by animateFloatAsState(
        targetValue = if (runtime.connected) 1f else 0f,
        animationSpec = tween(durationMillis = zoomDurMs, easing = FastOutSlowInEasing),
        label = "globe_connected_zoom"
    )
    val bgProgress = if (inPreview) (if (isHomeTab) 0f else 1f) else animatedBgProgress
    val zoomProgress = if (inPreview) (if (runtime.connected) 1f else 0f) else animatedZoomProgress

    BoxWithConstraints(modifier = modifier) {
        val extraTop = 200.dp
        val extraSide = 180.dp
        val density = LocalDensity.current
        val extraTopPx = with(density) { extraTop.toPx() }
        val extraSidePx = with(density) { extraSide.toPx() }
        val topSafeInsetPx = with(density) { topSafeInsetDp.toPx() } + extraTopPx
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layout { measurable, constraints ->
                    val extraTopInt = extraTop.roundToPx()
                    val extraSideInt = extraSide.roundToPx()
                    val w = constraints.maxWidth + extraSideInt * 2
                    val h = constraints.maxHeight + extraTopInt
                    val placeable = measurable.measure(
                        constraints.copy(minWidth = w, maxWidth = w, minHeight = h, maxHeight = h)
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place(-extraSideInt, -extraTopInt)
                    }
                }
                .graphicsLayer {
                    clip = false
                    val homeScale = 0.50f + 0.50f * zoomProgress
                    val bgScale = 1.02f
                    val finalScale = homeScale + (bgScale - homeScale) * bgProgress
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                    scaleX = finalScale
                    scaleY = finalScale
                    alpha = 1f - 0.65f * bgProgress
                    translationY = (size.height - extraTopPx) * 0.34f * bgProgress
                    translationX = if (isWide) -(size.width - extraSidePx * 2f) * 0.16f * (1f - bgProgress) else 0f
                }
        ) {
            RealWorldGlobe(
                connected = runtime.connected,
                dark = p.isDark,
                countryCode = geo?.countryCode ?: "",
                countryName = geo?.country ?: "",
                targetLat = geo?.lat ?: 50.1,
                targetLon = geo?.lon ?: 14.4,
                homeCountryCode = homeGeo?.countryCode ?: "",
                homeCountryName = homeGeo?.country ?: "",
                homeLat = homeGeo?.lat ?: 55.75,
                homeLon = homeGeo?.lon ?: 37.62,
                activePingText = activePingText,
                idleNodes = idleNodes,
                secondaryNodes = secondaryNodes,
                horizonFromBottom = horizonFromBottom,
                horizonYFromTopPx = exactHorizonYInRootPx?.let { it + extraTopPx },
                topSafeInsetPx = topSafeInsetPx,
                extraTopPx = extraTopPx,
                extraSidePx = extraSidePx,
                showIdleBadges = isHomeTab,
                interactive = isHomeTab && controller == null,
                controller = controller,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun HomeScreen(
    p: RpPalette,
    state: AppState,
    runtime: RuntimeState,
    geoMap: Map<String, AppRepository.GeoInfo>,
    pings: Map<String, String>,
    isWide: Boolean,
    repository: AppRepository? = null,
    globeController: GlobeController? = null,
    onPowerButtonCenterY: (Float) -> Unit = {},
    onToggleConnect: () -> Unit,
    onSelectMode: (String) -> Unit,
    onOpenServers: () -> Unit
) {
    val active = state.profiles.find { it.id == state.activeProfileId } ?: state.profiles.firstOrNull()
    val homeLifecycleOwner = LocalLifecycleOwner.current
    var homeResumed by remember { mutableStateOf(homeLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(homeLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> homeResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> homeResumed = false
                else -> Unit
            }
        }
        homeLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { homeLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(runtime.connected, homeResumed) {
        if (!runtime.connected || !homeResumed) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
    }

    val controlsBlock: @Composable (Modifier) -> Unit = { mod ->
        val context = LocalContext.current
        val inPreview = LocalInspectionMode.current
        val scope = rememberCoroutineScope()
        val reducedMotion = !inPreview && RiftMotion.isReducedMotion(context)
        var powerTransitioning by remember { mutableStateOf(false) }
        val isTransitioning = runtime.connecting || powerTransitioning
        val isConnectedVisual = runtime.connected && !powerTransitioning

        val pulseTransition = rememberInfiniteTransition(label = "power_ring_pulse")
        val pulsePhase by pulseTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(RiftMotion.POWER_PULSE_MS, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "power_ring_pulse_phase"
        )
        val animatedGlowAlpha by animateFloatAsState(
            targetValue = if (isConnectedVisual || isTransitioning) 1f else 0f,
            animationSpec = tween(if (reducedMotion) 0 else 320),
            label = "power_glow"
        )
        val glowAlpha = if (inPreview) (if (runtime.connected) 1f else 0f) else animatedGlowAlpha
        Column(
            modifier = mod,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)
        ) {
            // Compact frosted glass server selector pill floating over globe lower hemisphere
            RpGlassPill(
                p = p,
                modifier = Modifier.wrapContentWidth().heightIn(min = 38.dp),
                color = if (p.isDark) Color(0xCC131720) else p.glassBg,
                borderColor = if (p.isDark) p.lineStrong else p.glassBorder,
                onClick = onOpenServers
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isTransitioning -> p.warn
                                    runtime.connected -> p.ok
                                    else -> p.muted.copy(alpha = 0.55f)
                                }
                            )
                    )
                    Text(
                        active?.name ?: "Выберите сервер",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (active != null) {
                        Text("·", fontSize = 12.sp, color = p.muted.copy(alpha = 0.7f))
                        Text(active.shortProto, fontSize = 12.sp, color = p.muted, fontWeight = FontWeight.Medium)
                    }
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(14.dp), tint = p.muted)
                }
            }

            // Rift power button: clean status ring (off / amber 300ms transition + 1.2s pulse / green active), no solid fill, no floating dot
            val powerInteraction = remember { MutableInteractionSource() }
            val powerPressed by powerInteraction.collectIsPressedAsState()
            val haptic = LocalHapticFeedback.current
            val powerScale by animateFloatAsState(
                targetValue = if (powerPressed) 0.93f else 1f,
                animationSpec = if (reducedMotion) tween(0) else spring(dampingRatio = 0.56f, stiffness = Spring.StiffnessMedium),
                label = "power_press_scale"
            )
            val ringColor = when {
                isTransitioning -> p.warn
                isConnectedVisual -> p.ok
                else -> p.lineStrong
            }
            val iconTint = when {
                isTransitioning -> p.warn
                isConnectedVisual -> p.ok
                else -> p.ink
            }
            val innerBg = if (p.isDark) Color(0xE6131720) else Color(0xF5FFFFFF)
            Box(
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .size(78.dp)
                    .onGloballyPositioned { coords ->
                        onPowerButtonCenterY(coords.positionInRoot().y + coords.size.height * 0.5f)
                    }
                    .graphicsLayer {
                        scaleX = powerScale
                        scaleY = powerScale
                    }
                    .drawBehind {
                        val baseR = size.minDimension * 0.5f
                        if (isTransitioning && !reducedMotion) {
                            val expand = pulsePhase * 14.dp.toPx()
                            val pulseAlpha = (1f - pulsePhase) * 0.62f
                            drawCircle(
                                color = p.warn.copy(alpha = pulseAlpha),
                                radius = baseR + expand,
                                center = center,
                                style = Stroke(width = 2.2.dp.toPx())
                            )
                        }
                        if (glowAlpha > 0.005f) {
                            val auraColor = if (isTransitioning) p.warn else p.ok
                            val glowRadius = baseR + 18.dp.toPx()
                            drawCircle(
                                brush = Brush.radialGradient(
                                    0.0f to auraColor.copy(alpha = 0.24f * glowAlpha),
                                    0.6f to auraColor.copy(alpha = 0.08f * glowAlpha),
                                    1.0f to Color.Transparent,
                                    center = center,
                                    radius = glowRadius
                                ),
                                radius = glowRadius,
                                center = center
                            )
                        }
                    }
                    .clip(CircleShape)
                    .background(innerBg)
                    .border(
                        width = if (isTransitioning || isConnectedVisual) 2.2.dp else 1.5.dp,
                        color = ringColor,
                        shape = CircleShape
                    )
                    .clickable(
                        interactionSource = powerInteraction,
                        indication = null,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (!reducedMotion) {
                                powerTransitioning = true
                                scope.launch {
                                    delay(RiftMotion.POWER_TRANSITION_MS)
                                    powerTransitioning = false
                                }
                            }
                            onToggleConnect()
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Outlined.PowerSettingsNew,
                    contentDescription = "Питание",
                    modifier = Modifier.size(31.dp),
                    tint = iconTint
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    when {
                        isTransitioning -> if (runtime.connected) "Отключение…" else "Подключение…"
                        runtime.connected -> "Подключено"
                        else -> "Отключено"
                    },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        isTransitioning -> p.warn
                        runtime.connected -> p.ok
                        else -> p.ink
                    }
                )
                val sess = if (runtime.connected && runtime.startedAtMs > 0) formatDuration(nowMs - runtime.startedAtMs) else "00:00:00"
                val activePingStr = if (runtime.connected && active != null) pings[active.id]?.takeIf { it.isNotBlank() && it != "…" } else null
                Text(
                    buildString {
                        append(sess)
                        if (activePingStr != null) append(" · ").append(activePingStr)
                        append(" · ↓ ").append(formatSpeed(runtime.downMbps, state.speedUnit))
                        append(" · ↑ ").append(formatSpeed(runtime.upMbps, state.speedUnit))
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = p.ink.copy(alpha = 0.82f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                )
            }

            // Glassmorphism 2-mode segmented control
            RpGlassSegmentedControl(
                p = p,
                options = listOf("rules" to "По правилам", "proxy" to "Всё через VPN"),
                selectedKey = if (state.mode == "proxy") "proxy" else "rules",
                onSelect = onSelectMode,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            )
        }
    }

    var homeOriginX by remember { mutableFloatStateOf(0f) }
    var homeOriginY by remember { mutableFloatStateOf(0f) }
    var controlsTopYInRoot by remember { mutableFloatStateOf(-1f) }
    val dragMod = if (globeController != null) {
        Modifier
            .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                homeOriginX = pos.x
                homeOriginY = pos.y
            }
            .pointerInput(globeController) {
                var dragAllowed = false
                detectDragGestures(
                    onDragStart = { startOffset ->
                        val sx = homeOriginX + startOffset.x
                        val sy = homeOriginY + startOffset.y
                        val activeScale = if (runtime.connected) 1f else 0.50f
                        val inCircle = globeController.radius > 0f &&
                            hypot(sx - globeController.centerX, sy - globeController.centerY) <= globeController.radius * activeScale
                        val aboveControls = controlsTopYInRoot <= 0f || sy < controlsTopYInRoot
                        dragAllowed = inCircle && aboveControls
                        if (dragAllowed) globeController.setDragging(true)
                    },
                    onDragEnd = {
                        if (dragAllowed) globeController.setDragging(false)
                        dragAllowed = false
                    },
                    onDragCancel = {
                        if (dragAllowed) globeController.setDragging(false)
                        dragAllowed = false
                    },
                    onDrag = { change, dragAmount ->
                        if (dragAllowed) {
                            change.consume()
                            globeController.dragBy(dragAmount.x, dragAmount.y)
                        }
                    }
                )
            }
    } else Modifier

    if (isWide) {
        // Two-pane balanced layout for unfolded Fold / tablet screens (globe sits in shared backdrop on the left)
        Row(
            modifier = Modifier.fillMaxSize().padding(top = LocalTopBarPadding.current, start = 24.dp, end = 24.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Box(Modifier.weight(1f).fillMaxHeight().then(dragMod))
            controlsBlock(Modifier.widthIn(max = 360.dp).fillMaxWidth())
        }
    } else {
        // Phone: floating glass server pill & horizon-straddling power button strictly above BottomBar
        val bottomBarPad = LocalBottomBarPadding.current
        Box(modifier = Modifier.fillMaxSize().then(dragMod)) {
            controlsBlock(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 12.dp + bottomBarPad)
                    .onGloballyPositioned { coords ->
                        controlsTopYInRoot = coords.positionInRoot().y
                    }
            )
        }
    }
}

@Composable
private fun MetricCard(p: RpPalette, title: String, value: String, sub: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 11.sp, color = p.muted)
            Text(value, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = p.ink)
            Text(sub, fontSize = 11.sp, color = p.muted)
        }
    }
}

@Composable
private fun PillBtn(
    p: RpPalette,
    text: String,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "pill_press_scale"
    )
    val pressBloom by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(130),
        label = "pill_press_bloom"
    )
    val shape = RoundedCornerShape(999.dp)
    val backdrop = LocalGlassBackdrop.current
    val inPreview = LocalInspectionMode.current
    val useRealLiquidGlass = !primary && backdrop != null && !inPreview && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val bgColor = if (primary) p.controlBg else p.glassBg
    val rimBrush = remember(primary, p.isDark) {
        if (primary) {
            Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = if (p.isDark) 0.85f else 0.55f),
                0.5f to Color.White.copy(alpha = 0.15f),
                1.0f to Color.White.copy(alpha = 0.35f)
            )
        } else {
            Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = if (p.isDark) 0.38f else 0.85f),
                0.5f to p.lineStrong.copy(alpha = 0.35f),
                1.0f to Color.White.copy(alpha = if (p.isDark) 0.18f else 0.30f)
            )
        }
    }
    val surfaceMod = if (useRealLiquidGlass) {
        val tintColor = if (p.isDark) Color(0xFF0E1420).copy(alpha = 0.24f) else Color.White.copy(alpha = 0.36f)
        modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            highlight = { Highlight.Default },
            effects = {
                vibrancy()
                blur(4.dp.toPx())
                lens(14.dp.toPx(), 26.dp.toPx(), depthEffect = true, chromaticAberration = true)
            },
            layerBlock = {
                scaleX = pressScale
                scaleY = pressScale
            },
            onDrawSurface = {
                drawRect(tintColor)
                if (pressBloom > 0.01f) {
                    drawRect(Color.White.copy(alpha = 0.18f * pressBloom))
                }
            }
        )
    } else {
        modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(shape)
            .background(bgColor, shape)
            .background(
                Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = if (primary) 0.18f else if (p.isDark) 0.10f else 0.45f),
                    0.45f to Color.Transparent,
                    1.0f to Color.White.copy(alpha = 0.04f)
                ),
                shape
            )
            .drawWithContent {
                drawContent()
                if (pressBloom > 0.01f) {
                    drawRect(
                        brush = Brush.radialGradient(
                            0.0f to Color.White.copy(alpha = 0.22f * pressBloom),
                            0.75f to Color.White.copy(alpha = 0.05f * pressBloom),
                            1.0f to Color.Transparent,
                            center = center,
                            radius = size.maxDimension * 0.65f
                        )
                    )
                }
            }
            .border(0.9.dp, rimBrush, shape)
    }
    Box(
        modifier = surfaceMod
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            )
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (primary) p.controlFg else p.ink,
            maxLines = 1
        )
    }
}

@Composable
private fun ServersScreen(
    p: RpPalette,
    state: AppState,
    pings: Map<String, String>,
    repository: AppRepository,
    onSelectProfile: (Profile) -> Unit,
    onNotify: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var showAddServer by remember { mutableStateOf(false) }
    var showAddSub by remember { mutableStateOf(false) }
    var renameProfileTarget by remember { mutableStateOf<Profile?>(null) }
    var renameSubTarget by remember { mutableStateOf<Subscription?>(null) }
    var collapsedSubs by remember { mutableStateOf(setOf<String>()) }

    val locals = state.profiles.filter { it.source.isEmpty() }

    Column(Modifier.fillMaxSize().padding(top = LocalTopBarPadding.current, start = 16.dp, end = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PillBtn(p, "+ Сервер", primary = true, modifier = Modifier.weight(1f)) { showAddServer = true }
            PillBtn(p, "+ Подписка", primary = false, modifier = Modifier.weight(1f)) { showAddSub = true }
            Surface(
                onClick = {
                    if (state.profiles.isEmpty()) {
                        onNotify("Нет серверов для проверки")
                    } else {
                        onNotify("Проверка пинга всех серверов (${state.profiles.size})…")
                        scope.launch { state.profiles.forEach { launch { repository.pingProfile(it) } } }
                    }
                },
                shape = CircleShape,
                color = p.panel,
                border = BorderStroke(1.dp, p.lineStrong),
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Bolt, "Пинг всех серверов", Modifier.size(19.dp), tint = p.ink)
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            contentPadding = PaddingValues(bottom = 16.dp + LocalBottomBarPadding.current)
        ) {
            if (locals.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("ЛОКАЛЬНЫЕ (${locals.size})", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = p.muted)
                        IconButton(onClick = { scope.launch { locals.forEach { launch { repository.pingProfile(it) } } } }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.Bolt, "Пинг", Modifier.size(16.dp), tint = p.muted)
                        }
                    }
                }
                items(locals, key = { it.id }) { prof ->
                    ServerRow(p, prof, prof.id == state.activeProfileId, false, pings[prof.id] ?: "пинг",
                        { onSelectProfile(prof) },
                        { scope.launch { repository.pingProfile(prof) } },
                        { renameProfileTarget = prof },
                        { repository.removeProfile(prof.id) })
                }
            }

            state.subscriptions.forEach { sub ->
                val subProfiles = state.profiles.filter { it.source == sub.id }
                val isCollapsed = sub.id in collapsedSubs
                item(key = "sub-${sub.id}") {
                    Surface(
                        shape = RoundedCornerShape(RiftRadius.Card),
                        color = p.card,
                        border = BorderStroke(1.dp, p.line),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier.weight(1f).clickable {
                                    collapsedSubs = if (isCollapsed) collapsedSubs - sub.id else collapsedSubs + sub.id
                                },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(if (isCollapsed) Icons.Outlined.ChevronRight else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp), tint = p.ink)
                                Spacer(Modifier.width(4.dp))
                                Text("${sub.name} (${subProfiles.size})", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = {
                                collapsedSubs = collapsedSubs - sub.id
                                scope.launch { subProfiles.forEach { launch { repository.pingProfile(it) } } }
                            }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Outlined.Bolt, "Пинг", Modifier.size(16.dp), tint = p.muted)
                            }
                            IconButton(onClick = { renameSubTarget = sub }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Outlined.Edit, "Переименовать", Modifier.size(15.dp), tint = p.muted)
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching { repository.refreshSubscription(sub.id) }
                                        .onSuccess { (n, c) -> onNotify("Подписка «$n» обновлена · серверов: $c") }
                                        .onFailure { onNotify("Ошибка обновления: ${it.message}") }
                                }
                            }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Outlined.Refresh, "Обновить", Modifier.size(16.dp), tint = p.muted)
                            }
                            IconButton(onClick = { repository.removeSubscription(sub.id) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Outlined.Close, "Удалить", Modifier.size(16.dp), tint = RpErr)
                            }
                        }
                    }
                }
                if (!isCollapsed) {
                    items(subProfiles, key = { it.id }) { prof ->
                        ServerRow(p, prof, prof.id == state.activeProfileId, true, pings[prof.id] ?: "пинг",
                            { onSelectProfile(prof) },
                            { scope.launch { repository.pingProfile(prof) } },
                            { renameProfileTarget = prof },
                            { repository.removeProfile(prof.id) })
                    }
                }
            }

            if (state.profiles.isEmpty() && state.subscriptions.isEmpty()) {
                item {
                    Text(
                        "Добавьте серверы, подписку или нажмите «Импорт» вверху, чтобы перенести state.json с Windows.",
                        color = p.muted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 20.dp)
                    )
                }
            }
        }
    }

    if (showAddServer) {
        var links by remember { mutableStateOf("") }
        RpDialog(
            p = p,
            title = "Добавить серверы",
            onDismiss = { showAddServer = false },
            confirmButton = {
                PillBtn(p, "Добавить", primary = true) {
                    runCatching { repository.addProfilesFromText(links) }
                        .onSuccess { (added, _) -> showAddServer = false; onNotify("Добавлено серверов: $added") }
                        .onFailure { onNotify(it.message ?: "Ошибка импорта") }
                }
            }
        ) {
            OutlinedTextField(
                value = links,
                onValueChange = { links = it },
                label = { Text("vless://, http://, socks5://, hy2://…") },
                minLines = 4,
                maxLines = 6,
                colors = rpFieldColors(p),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showAddSub) {
        var subName by remember { mutableStateOf("") }
        var subUrl by remember { mutableStateOf("") }
        RpDialog(
            p = p,
            title = "Добавить подписку",
            onDismiss = { showAddSub = false },
            confirmButton = {
                PillBtn(p, "Загрузить", primary = true) {
                    scope.launch {
                        runCatching { repository.addSubscription(subName, subUrl) }
                            .onSuccess { (n, c) -> showAddSub = false; onNotify("Подписка «$n» добавлена · серверов: $c") }
                            .onFailure { onNotify("Ошибка: ${it.message}") }
                    }
                }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = subName, onValueChange = { subName = it }, label = { Text("Название (необязательно)") }, singleLine = true, colors = rpFieldColors(p), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = subUrl, onValueChange = { subUrl = it }, label = { Text("URL подписки") }, singleLine = true, colors = rpFieldColors(p), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
            }
        }
    }

    renameProfileTarget?.let { prof ->
        var text by remember(prof.id) { mutableStateOf(prof.name) }
        RpDialog(
            p = p,
            title = "Переименовать сервер",
            onDismiss = { renameProfileTarget = null },
            confirmButton = {
                PillBtn(p, "Сохранить", primary = true) {
                    runCatching { repository.renameProfile(prof.id, text) }
                        .onSuccess { renameProfileTarget = null; onNotify("Сервер переименован") }
                }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Название") }, singleLine = true, colors = rpFieldColors(p), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                if (prof.customName && prof.originalName.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Исходное: ${prof.originalName}", fontSize = 12.sp, color = p.muted, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            repository.resetProfileName(prof.id)
                            renameProfileTarget = null
                            onNotify("Название сброшено")
                        }) { Text("Сбросить", color = p.accent) }
                    }
                }
            }
        }
    }

    renameSubTarget?.let { sub ->
        var text by remember(sub.id) { mutableStateOf(sub.name) }
        RpDialog(
            p = p,
            title = "Переименовать подписку",
            onDismiss = { renameSubTarget = null },
            confirmButton = {
                PillBtn(p, "Сохранить", primary = true) {
                    runCatching { repository.renameSubscription(sub.id, text) }
                        .onSuccess { renameSubTarget = null; onNotify("Подписка переименована") }
                }
            }
        ) {
            OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Название подписки") }, singleLine = true, colors = rpFieldColors(p), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ServerRow(
    p: RpPalette,
    profile: Profile,
    selected: Boolean,
    fromSub: Boolean,
    ping: String,
    onClick: () -> Unit,
    onPing: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val pingMs = ping.substringBefore(" ").toIntOrNull()
    val pingColor = when {
        ping == "ошибка" -> p.err
        pingMs != null && pingMs < 100 -> p.ok
        pingMs != null && pingMs < 250 -> p.warn
        pingMs != null -> p.err
        else -> p.muted
    }
    val pingBg = when {
        ping == "ошибка" || (pingMs != null && pingMs >= 250) -> p.err.copy(alpha = if (p.isDark) 0.16f else 0.12f)
        pingMs != null && pingMs < 100 -> p.ok.copy(alpha = if (p.isDark) 0.16f else 0.12f)
        pingMs != null -> p.warn.copy(alpha = if (p.isDark) 0.16f else 0.14f)
        else -> p.panel
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(RiftRadius.Card),
        modifier = Modifier.fillMaxWidth().padding(start = if (fromSub) 8.dp else 0.dp),
        color = if (selected) p.navActiveBg else p.card,
        border = BorderStroke(if (selected) 1.4.dp else 1.dp, if (selected) p.navActiveBorder else p.line)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(profile.name, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(shape = RoundedCornerShape(6.dp), color = p.accent.copy(alpha = 0.12f)) {
                        Text(
                            profile.shortProto,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = p.accent,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                    Text("${profile.server}:${profile.serverPort}", fontSize = 11.sp, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Surface(onClick = onPing, shape = RoundedCornerShape(RiftRadius.Pill), color = pingBg) {
                Text(
                    ping,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = pingColor,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
            IconButton(onClick = onRename, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Outlined.Edit, "Переименовать", Modifier.size(15.dp), tint = p.muted)
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Outlined.Close, "Удалить", Modifier.size(15.dp), tint = p.err)
            }
        }
    }
}

@Composable
private fun RoutingScreen(
    p: RpPalette,
    state: AppState,
    subTab: Int,
    onSubTabChange: (Int) -> Unit,
    repository: AppRepository,
    onNotify: (String) -> Unit
) {
    val parsed = remember(state.confText) { ConfManager.parse(state.confText) }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var editingGroup by remember { mutableStateOf<RuleGroup?>(null) }
    var creatingNew by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(top = LocalTopBarPadding.current, start = 16.dp, end = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PillBtn(p, "Домены (${parsed.groups.size})", primary = subTab == 0) { onSubTabChange(0) }
            PillBtn(p, "Приложения (${state.selectedApps.size})", primary = subTab == 1) { onSubTabChange(1) }
            Spacer(Modifier.weight(1f))
            if (subTab == 0) {
                Surface(
                    onClick = { creatingNew = true },
                    shape = CircleShape,
                    color = p.controlBg,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Add, "Добавить группу", Modifier.size(20.dp), tint = p.controlFg)
                    }
                }
            }
        }

        if (subTab == 1) {
            AppsRoutingSection(p = p, state = state, repository = repository, onNotify = onNotify)
            return
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp + LocalBottomBarPadding.current)) {
            if (parsed.groups.isEmpty()) {
                item {
                    Text(
                        "Групп правил пока нет. Нажмите «+ Группа» или импортируйте конфиг с Windows.",
                        color = p.muted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
            items(parsed.groups, key = { it.name }) { g ->
                val isOpen = g.name in expanded
                Surface(
                    shape = RoundedCornerShape(RiftRadius.Card),
                    color = p.card,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier.weight(1f).clickable {
                                    expanded = if (isOpen) expanded - g.name else expanded + g.name
                                },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RuleGroupIcon(g.icon, 20.dp)
                                Column {
                                    Text(g.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = p.ink)
                                    Text("${g.policy} · правил: ${g.rules.size}", fontSize = 11.sp, color = p.muted)
                                }
                            }
                            IconButton(onClick = { editingGroup = g }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Outlined.Edit, null, Modifier.size(16.dp), tint = p.muted)
                            }
                            IconButton(onClick = {
                                repository.update { it.copy(confText = ConfManager.deleteGroup(it.confText, g.name)) }
                                onNotify("Группа «${g.name}» удалена")
                            }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Outlined.Close, null, Modifier.size(16.dp), tint = RpErr)
                            }
                            Switch(
                                checked = g.enabled,
                                onCheckedChange = { checked ->
                                    repository.update { it.copy(confText = ConfManager.toggleGroup(it.confText, g.name, checked)) }
                                }
                            )
                        }
                        if (isOpen) {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = p.line)
                            if (g.rules.isEmpty()) {
                                Text("В группе пока нет правил", fontSize = 12.sp, color = p.muted)
                            } else {
                                g.rules.forEach { r ->
                                    Text("${r.kind}, ${r.value}", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = p.ink, modifier = Modifier.padding(vertical = 2.dp))
                                }
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(RiftRadius.Card),
                    color = p.card,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            RuleGroupIcon("globe", 18.dp)
                            Text("Весь остальной трафик", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = p.ink)
                        }
                        Surface(shape = RoundedCornerShape(RiftRadius.Pill), color = p.panel, border = BorderStroke(1.dp, p.line)) {
                            Text(
                                if (parsed.finalPolicy == "PROXY") "VPN · PROXY" else parsed.finalPolicy,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.ink,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    val dialogTarget = if (creatingNew) RuleGroup("", "DIRECT", true, "globe", emptyList()) else editingGroup
    if (dialogTarget != null) {
        var gName by remember(dialogTarget) { mutableStateOf(dialogTarget.name) }
        var gPolicy by remember(dialogTarget) { mutableStateOf(dialogTarget.policy) }
        var gIcon by remember(dialogTarget) { mutableStateOf(dialogTarget.icon) }
        var gRules by remember(dialogTarget) {
            mutableStateOf(dialogTarget.rules.joinToString("\n") { "${it.kind},${it.value}" })
        }
        val policies = listOf("DIRECT", "PROXY", "REJECT") + state.profiles.map { it.name }
        var iconMenuOpen by remember { mutableStateOf(false) }

        RpDialog(
            p = p,
            title = if (creatingNew) "Новая группа правил" else "Изменить группу",
            onDismiss = { creatingNew = false; editingGroup = null },
            confirmButton = {
                PillBtn(p, "Сохранить", primary = true) {
                    val cleanName = gName.trim()
                    if (cleanName.isEmpty()) return@PillBtn
                    val entries = gRules.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
                        val parts = line.split(",").map { it.trim() }
                        if (parts.size == 1) RuleEntry("DOMAIN-SUFFIX", parts[0], gPolicy)
                        else RuleEntry(parts[0].uppercase(), parts[1], gPolicy, parts.drop(2).joinToString(","))
                    }
                    val updated = RuleGroup(cleanName, gPolicy, dialogTarget.enabled, gIcon, entries)
                    repository.update { it.copy(confText = ConfManager.saveGroup(it.confText, dialogTarget.name, updated)) }
                    creatingNew = false
                    editingGroup = null
                    onNotify("Группа «$cleanName» сохранена")
                }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = gName,
                    onValueChange = { gName = it },
                    label = { Text("Название") },
                    singleLine = true,
                    colors = rpFieldColors(p),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Маршрут", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.ink.copy(alpha = 0.8f))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    policies.forEach { pol ->
                        RpChip(p = p, text = pol, selected = gPolicy == pol) { gPolicy = pol }
                    }
                }
                Text("Иконка", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.ink.copy(alpha = 0.8f))
                Box {
                    val currentIconLabel = GROUP_ICON_LIST.find { it.first == gIcon }?.second ?: "Общее"
                    Surface(
                        onClick = { iconMenuOpen = true },
                        shape = RoundedCornerShape(14.dp),
                        color = p.panel,
                        border = BorderStroke(1.dp, p.lineStrong),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RuleGroupIcon(gIcon, 20.dp)
                            Text(currentIconLabel, fontSize = 13.sp, color = p.ink, modifier = Modifier.weight(1f))
                            Icon(Icons.Outlined.ExpandMore, null, tint = p.muted, modifier = Modifier.size(18.dp))
                        }
                    }
                    DropdownMenu(
                        expanded = iconMenuOpen,
                        onDismissRequest = { iconMenuOpen = false },
                        containerColor = p.page
                    ) {
                        GROUP_ICON_LIST.forEach { (icKey, icLabel) ->
                            DropdownMenuItem(
                                text = { Text(icLabel, fontSize = 13.sp, color = p.ink) },
                                leadingIcon = { RuleGroupIcon(icKey, 18.dp) },
                                onClick = {
                                    gIcon = icKey
                                    iconMenuOpen = false
                                }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = gRules,
                    onValueChange = { gRules = it },
                    label = { Text("Домены (по одному на строку)") },
                    minLines = 4,
                    maxLines = 6,
                    colors = rpFieldColors(p),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private data class InstalledAppItem(val label: String, val pkg: String, val icon: ImageBitmap?)

@Composable
private fun AppsRoutingSection(
    p: RpPalette,
    state: AppState,
    repository: AppRepository,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var installed by remember { mutableStateOf<List<InstalledAppItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        installed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val pm = context.packageManager
            val mainIntent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            val seen = mutableSetOf<String>()
            pm.queryIntentActivities(mainIntent, 0)
                .mapNotNull { ri ->
                    val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == context.packageName || !seen.add(pkg)) return@mapNotNull null
                    val label = ri.loadLabel(pm)?.toString()?.ifBlank { pkg } ?: pkg
                    val bmp = runCatching { ri.loadIcon(pm).toBitmap(72, 72).asImageBitmap() }.getOrNull()
                    InstalledAppItem(label, pkg, bmp)
                }
                .sortedBy { it.label.lowercase() }
        }
    }

    val filtered = remember(installed, search, state.selectedApps) {
        val q = search.trim().lowercase()
        val selectedSet = state.selectedApps.toSet()
        installed
            .filter { q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
            .sortedWith(compareByDescending<InstalledAppItem> { it.pkg in selectedSet }.thenBy { it.label.lowercase() })
    }

    val effectiveMode = if (state.appFilterMode == "only") "only" else "bypass"
    val modeHint = if (effectiveMode == "only") {
        "Только включённые ниже приложения идут через VPN, остальные — напрямую."
    } else {
        "Включённые ниже приложения идут напрямую (мимо VPN, например банки). Остальные — через VPN."
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("bypass" to "Мимо VPN (DIRECT)", "only" to "Только выбранные (VPN)").forEach { (key, label) ->
                val sel = effectiveMode == key
                Surface(
                    onClick = {
                        repository.update { it.copy(appFilterMode = key) }
                        onNotify("Режим приложений: $label (переподключите VPN)")
                    },
                    shape = RoundedCornerShape(30.dp),
                    color = if (sel) p.controlBg else p.panel,
                    border = BorderStroke(1.2.dp, if (sel) p.controlBg else p.lineStrong),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                        Text(label, fontSize = 11.5.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium, color = if (sel) p.controlFg else p.ink, maxLines = 1)
                    }
                }
            }
        }

        Text(modeHint, fontSize = 12.sp, color = p.ink.copy(alpha = 0.8f))

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("Поиск приложения…", fontSize = 13.sp) },
            singleLine = true,
            colors = rpFieldColors(p),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 16.dp + LocalBottomBarPadding.current)) {
            items(filtered, key = { it.pkg }) { app ->
                val checked = app.pkg in state.selectedApps
                val toggle = {
                    repository.update { s ->
                        val next = if (checked) s.selectedApps - app.pkg else s.selectedApps + app.pkg
                        val nextMode = if (s.appFilterMode == "all" && !checked) "bypass" else s.appFilterMode
                        s.copy(selectedApps = next, appFilterMode = nextMode)
                    }
                }
                Surface(
                    onClick = toggle,
                    shape = RoundedCornerShape(RiftRadius.Card),
                    color = if (checked) p.navActiveBg else p.card,
                    border = BorderStroke(1.dp, if (checked) p.navActiveBorder else p.line)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (app.icon != null) {
                            Image(
                                bitmap = app.icon,
                                contentDescription = app.label,
                                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))
                            )
                        } else {
                            Box(
                                Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(p.panel),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Outlined.Apps, null, Modifier.size(18.dp), tint = p.muted)
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(app.label, fontWeight = FontWeight.Medium, fontSize = 13.sp, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (checked) (if (state.appFilterMode == "only") "Через VPN" else "Напрямую · DIRECT") else app.pkg,
                                fontSize = 11.sp,
                                color = if (checked) p.accent else p.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(checked = checked, onCheckedChange = { toggle() })
                    }
                }
            }
        }
    }
}

@Composable
private fun LogsScreen(
    p: RpPalette,
    state: AppState,
    runtime: RuntimeState,
    subTab: Int,
    onSubTabChange: (Int) -> Unit,
    repository: AppRepository,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    var paused by remember { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<List<RecordedDomainGroup>>(emptyList()) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var hideAdded by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var showAddToGroup by remember { mutableStateOf(false) }

    val parsedConf = remember(state.confText) { ConfManager.parse(state.confText) }
    val domainGroupMap = remember(parsedConf) {
        val map = linkedMapOf<String, String>()
        for (g in parsedConf.groups) {
            for (r in g.rules) {
                val v = r.value.trim().lowercase().trimStart('.')
                if (v.isNotEmpty() && (r.kind == "DOMAIN" || r.kind == "DOMAIN-SUFFIX" || r.kind == "DOMAIN-KEYWORD")) {
                    map.putIfAbsent(v, g.name)
                }
            }
        }
        map
    }
    fun findExistingGroup(domain: String): String? {
        val d = domain.lowercase()
        domainGroupMap[d]?.let { return it }
        for ((ruleVal, gName) in domainGroupMap) {
            if (d.endsWith(".$ruleVal")) return gName
        }
        return null
    }

    val rawDomains = if (paused) frozen else runtime.recordedDomains
    val visibleDomains = remember(rawDomains, hideAdded, search, domainGroupMap) {
        val q = search.trim().lowercase()
        rawDomains.filter { g ->
            val matchSearch = q.isEmpty() || g.baseDomain.contains(q, ignoreCase = true) ||
                g.hosts.any { it.host.contains(q, ignoreCase = true) }
            val matchAdded = !hideAdded || findExistingGroup(g.baseDomain) == null
            matchSearch && matchAdded
        }
    }

    Column(Modifier.fillMaxSize().padding(top = LocalTopBarPadding.current, start = 16.dp, end = 16.dp)) {
        // Compact top bar: tabs + hide-added toggle
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillBtn(p, "Домены (${visibleDomains.size})", primary = subTab == 0) { onSubTabChange(0) }
            PillBtn(p, "Журнал", primary = subTab == 1) { onSubTabChange(1) }
            Spacer(Modifier.weight(1f))
            if (subTab == 0) {
                RpChip(
                    p = p,
                    text = if (hideAdded) "Новые ✓" else "Скрыть доб.",
                    selected = hideAdded
                ) { hideAdded = !hideAdded }
            }
        }

        if (subTab == 0) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Поиск домена…", fontSize = 13.sp) },
                singleLine = true,
                colors = rpFieldColors(p),
                shape = RoundedCornerShape(14.dp),
                trailingIcon = if (search.isNotEmpty()) {
                    {
                        IconButton(onClick = { search = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.Close, "Очистить", tint = p.muted, modifier = Modifier.size(16.dp))
                        }
                    }
                } else null,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 10.dp)
            ) {
                if (visibleDomains.isEmpty()) {
                    item {
                        Text(
                            if (rawDomains.isEmpty()) {
                                if (!runtime.connected) "Подключите VPN и включите запись, чтобы отслеживать домены."
                                else if (!runtime.recordingDomains) "Запись доменов выключена по умолчанию. Нажмите «Старт», когда нужно отследить домены."
                                else "Запись активна — откройте нужный сайт, и домены появятся здесь."
                            }
                            else if (hideAdded) "Все записанные домены уже добавлены в группы."
                            else "Ничего не найдено по запросу «$search».",
                            color = p.muted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 16.dp)
                        )
                    }
                }
                items(visibleDomains, key = { it.baseDomain }) { g ->
                    val checked = g.baseDomain in selected
                    val existingGroup = findExistingGroup(g.baseDomain)
                    val toggleSelect = {
                        if (!paused) { frozen = runtime.recordedDomains; paused = true }
                        selected = if (checked) selected - g.baseDomain else selected + g.baseDomain
                    }
                    Surface(
                        onClick = toggleSelect,
                        shape = RoundedCornerShape(RiftRadius.Card),
                        color = if (checked) p.navActiveBg else p.card,
                        border = BorderStroke(1.dp, if (checked) p.navActiveBorder else p.line)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Checkbox(checked = checked, onCheckedChange = { toggleSelect() })
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(g.baseDomain, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("${g.lastRoute} · ${g.hits}", fontSize = 11.sp, color = p.muted)
                                    if (existingGroup != null) {
                                        Surface(
                                            shape = RoundedCornerShape(20.dp),
                                            color = p.accent.copy(alpha = 0.14f)
                                        ) {
                                            Text(
                                                "В группе: $existingGroup",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = p.accent,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Thumb-friendly bottom action bar (strictly above floating BottomBar)
            Surface(
                modifier = Modifier.fillMaxWidth().padding(bottom = LocalBottomBarPadding.current + 12.dp),
                shape = RoundedCornerShape(18.dp),
                color = p.panel,
                border = BorderStroke(1.dp, p.lineStrong),
                shadowElevation = 4.dp
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selected.isNotEmpty()) {
                        PillBtn(p, "Сбросить", primary = false) {
                            selected = emptySet()
                        }
                        PillBtn(
                            p = p,
                            text = "+ В группу (${selected.size})",
                            primary = true,
                            modifier = Modifier.weight(1f)
                        ) {
                            showAddToGroup = true
                        }
                    } else {
                        PillBtn(
                            p = p,
                            text = if (runtime.recordingDomains) "Стоп" else "Старт",
                            primary = !runtime.recordingDomains,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (!runtime.connected) {
                                onNotify("Сначала подключите VPN")
                            } else {
                                val next = !runtime.recordingDomains
                                paused = false
                                frozen = emptyList()
                                RoutePanelVpnService.setDomainRecording(context, next)
                                onNotify(if (next) "Запись доменов включена" else "Запись доменов остановлена")
                            }
                        }
                        PillBtn(
                            p = p,
                            text = "Выбрать все",
                            primary = false,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (visibleDomains.isNotEmpty()) {
                                if (!paused) { frozen = runtime.recordedDomains; paused = true }
                                selected = visibleDomains.map { it.baseDomain }.toSet()
                            }
                        }
                        Surface(
                            onClick = {
                                RoutePanelVpnService.clearRecordedDomains(context)
                                frozen = emptyList()
                                selected = emptySet()
                                onNotify("Список доменов очищен")
                            },
                            shape = RoundedCornerShape(30.dp),
                            color = p.page,
                            border = BorderStroke(1.dp, p.lineStrong)
                        ) {
                            Box(Modifier.padding(horizontal = 11.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.DeleteOutline, "Очистить", tint = p.ink, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        } else {
            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp + LocalBottomBarPadding.current),
                shape = RoundedCornerShape(RiftRadius.Card),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp)
                ) {
                    items(runtime.logs.reversed()) { line ->
                        Text(line, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = p.ink, modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }
        }
    }

    if (showAddToGroup) {
        val existingGroups = parsedConf.groups
        var targetName by remember { mutableStateOf(existingGroups.firstOrNull()?.name ?: "Банки") }
        var targetPolicy by remember { mutableStateOf(existingGroups.firstOrNull()?.policy ?: "DIRECT") }
        val policies = listOf("DIRECT", "PROXY", "REJECT") + state.profiles.map { it.name }
        RpDialog(
            p = p,
            title = "Добавить домены (${selected.size})",
            onDismiss = { showAddToGroup = false },
            confirmButton = {
                PillBtn(p, "Добавить", primary = true) {
                    val clean = targetName.trim()
                    if (clean.isEmpty()) return@PillBtn
                    val entries = selected.map { RuleEntry("DOMAIN-SUFFIX", it, targetPolicy) }
                    val icon = ConfManager.autoIconForName(clean)
                    repository.update { it.copy(confText = ConfManager.addRulesToGroup(it.confText, clean, targetPolicy, icon, entries)) }
                    selected = emptySet()
                    showAddToGroup = false
                    onNotify("Домены добавлены в «$clean»")
                }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (existingGroups.isNotEmpty()) {
                    Text("Существующие группы", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.ink.copy(alpha = 0.8f))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        existingGroups.forEach { g ->
                            RpChip(p = p, text = g.name, selected = targetName.equals(g.name, true)) {
                                targetName = g.name
                                targetPolicy = g.policy
                            }
                        }
                    }
                }
                OutlinedTextField(value = targetName, onValueChange = { targetName = it }, label = { Text("Название группы") }, singleLine = true, colors = rpFieldColors(p), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                Text("Маршрут", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = p.ink.copy(alpha = 0.8f))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    policies.forEach { pol ->
                        RpChip(p = p, text = pol, selected = targetPolicy == pol) { targetPolicy = pol }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    p: RpPalette,
    state: AppState,
    availableUpdate: Updater.UpdateInfo?,
    onUpdateInfo: (Updater.UpdateInfo) -> Unit,
    repository: AppRepository,
    onImportFull: () -> Unit,
    onExportFull: () -> Unit,
    onImportConf: () -> Unit,
    onExportConf: () -> Unit,
    onChangeLauncherIcon: (String) -> Unit,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showRawConf by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(-1) }
    var settingsTab by rememberSaveable { mutableStateOf("all") }

    val showApp = settingsTab == "all" || settingsTab == "app"
    val showNet = settingsTab == "all" || settingsTab == "net"
    val showSys = settingsTab == "all" || settingsTab == "sys"

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = LocalTopBarPadding.current + 12.dp, bottom = LocalBottomBarPadding.current + 16.dp)
    ) {
        // Settings section tabs synced with desktop Rift ("Все", "Приложение", "Сеть и TUN", "Система")
        item {
            Surface(
                shape = RoundedCornerShape(RiftRadius.Control),
                color = p.panel,
                border = BorderStroke(1.dp, p.line)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        "all" to "Все",
                        "app" to "Приложение",
                        "net" to "Сеть и TUN",
                        "sys" to "Система"
                    ).forEach { (key, label) ->
                        val active = settingsTab == key
                        Surface(
                            onClick = { settingsTab = key },
                            shape = RoundedCornerShape(RiftRadius.Small),
                            color = if (active) p.card else Color.Transparent,
                            border = if (active) BorderStroke(1.dp, p.lineStrong) else null
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) p.ink else p.muted,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }

        if (showApp) {
            item {
                Surface(shape = RoundedCornerShape(RiftRadius.Panel), color = p.card, border = BorderStroke(1.dp, p.line)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Приложение и внешний вид", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = p.ink)

                        // Speed unit toggle ("Байты" / "Биты") synced with HomeScreen
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Единицы скорости", fontSize = 13.5.sp, color = p.ink)
                            Surface(
                                shape = RoundedCornerShape(RiftRadius.Control),
                                color = p.panel,
                                border = BorderStroke(1.dp, p.line)
                            ) {
                                Row(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    listOf("bytes" to "Байты", "bits" to "Биты").forEach { (unitKey, unitLabel) ->
                                        val active = state.speedUnit == unitKey
                                        Surface(
                                            onClick = {
                                                repository.update { it.copy(speedUnit = unitKey) }
                                            },
                                            shape = RoundedCornerShape(RiftRadius.Small),
                                            color = if (active) p.navActiveBg else Color.Transparent,
                                            border = if (active) BorderStroke(1.dp, p.navActiveBorder) else null
                                        ) {
                                            Text(
                                                text = unitLabel,
                                                fontSize = 12.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                                color = if (active) p.navActiveInk else p.muted,
                                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = p.line)

                        // App icon 4 colored previews (equal-width row, no truncated labels)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Иконка приложения", fontSize = 13.sp, color = p.muted)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf("dark" to "Тёмная", "light" to "Светлая", "blue" to "Синяя", "metal" to "Металл").forEach { (key, label) ->
                                    val sel = state.appIcon == key
                                    Surface(
                                        onClick = {
                                            repository.update { it.copy(appIcon = key) }
                                            onChangeLauncherIcon(key)
                                            onNotify("Иконка изменена: $label")
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(RiftRadius.Card),
                                        color = if (sel) p.navActiveBg else p.panel,
                                        border = BorderStroke(if (sel) 1.5.dp else 1.dp, if (sel) p.navActiveBorder else p.line)
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            RoutePanelLogo(style = key, size = 34.dp)
                                            Text(
                                                text = label,
                                                fontSize = 11.sp,
                                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                                color = if (sel) p.navActiveInk else p.ink,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = p.line)

                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Тёмная тема", fontSize = 13.5.sp, color = p.ink)
                            Switch(
                                checked = p.isDark,
                                onCheckedChange = { dark -> repository.update { it.copy(theme = if (dark) "dark" else "light") } }
                            )
                        }

                        HorizontalDivider(color = p.line)

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Автообновление подписок", fontSize = 13.5.sp, color = p.ink)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(0 to "Выкл", 1 to "1 ч", 3 to "3 ч", 6 to "6 ч", 12 to "12 ч", 24 to "24 ч").forEach { (h, label) ->
                                    val sel = state.subUpdateHours == h
                                    Surface(
                                        onClick = {
                                            repository.update { it.copy(subUpdateHours = h) }
                                            onNotify(if (h == 0) "Автообновление выключено" else "Автообновление: каждые $h ч.")
                                        },
                                        shape = RoundedCornerShape(RiftRadius.Pill),
                                        color = if (sel) p.controlBg else p.panel,
                                        border = BorderStroke(1.dp, if (sel) p.controlBg else p.line)
                                    ) {
                                        Text(label, fontSize = 12.sp, color = if (sel) p.controlFg else p.ink, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showNet) {
            item {
                Surface(shape = RoundedCornerShape(RiftRadius.Panel), color = p.card, border = BorderStroke(1.dp, p.line)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            RiftConfigsIcon(tint = p.accent, size = 19.dp)
                            Text("Конфигурация (${state.confName})", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = p.ink)
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Режим маршрутизации", fontSize = 13.sp, color = p.muted)
                            Text(
                                when (state.mode) {
                                    "proxy" -> "Всё через VPN"
                                    "direct" -> "Напрямую"
                                    else -> "По правилам файла"
                                },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = p.ink
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Фильтр приложений (TUN)", fontSize = 13.sp, color = p.muted)
                            Text(
                                when (state.appFilterMode) {
                                    "bypass" -> "Обход (${state.selectedApps.size})"
                                    "only" -> "Только выбранные (${state.selectedApps.size})"
                                    else -> "Все приложения"
                                },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = p.ink
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillBtn(p, "Импорт .conf", primary = true, modifier = Modifier.weight(1f), onClick = onImportConf)
                            PillBtn(p, "Экспорт .conf", primary = false, modifier = Modifier.weight(1f), onClick = onExportConf)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillBtn(p, "Редактировать", primary = false, modifier = Modifier.weight(1f)) { showRawConf = true }
                            PillBtn(p, "Очистить", primary = false, modifier = Modifier.weight(1f)) {
                                repository.update { it.copy(confText = ConfManager.DEFAULT_CONF) }
                                onNotify("Правила очищены")
                            }
                        }
                    }
                }
            }
        }

        if (showSys) {
            // System, updates & backup card
            item {
                Surface(shape = RoundedCornerShape(RiftRadius.Panel), color = p.card, border = BorderStroke(1.dp, p.line)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Система и резервная копия", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = p.ink)
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clickable { Updater.openGithub(context) }
                            ) {
                                Text("Обновления", fontWeight = FontWeight.Medium, fontSize = 13.5.sp, color = p.ink)
                                Text(
                                    when {
                                        updating && downloadProgress in 0..100 -> "Скачивание обновления… $downloadProgress%"
                                        updating -> "Проверка / скачивание…"
                                        availableUpdate?.available == true -> "Доступна версия v${availableUpdate.latestVersion}"
                                        else -> "Текущая версия v${Updater.CURRENT_VERSION} · GitHub"
                                    },
                                    fontSize = 12.sp,
                                    color = if (availableUpdate?.available == true) p.accent else p.muted
                                )
                            }
                            PillBtn(
                                p = p,
                                text = if (availableUpdate?.available == true) "Обновить" else "Проверить",
                                primary = availableUpdate?.available == true
                            ) {
                                if (updating) return@PillBtn
                                scope.launch {
                                    updating = true
                                    downloadProgress = -1
                                    try {
                                        val info = if (availableUpdate?.available == true) availableUpdate else Updater.check()
                                        onUpdateInfo(info)
                                        if (info.available && info.downloadUrl.isNotEmpty()) {
                                            onNotify("Открываю загрузку v${info.latestVersion}…")
                                            Updater.openUpdate(context, info.downloadUrl)
                                        } else {
                                            onNotify("Установлена последняя версия v${info.currentVersion}")
                                        }
                                    } catch (e: Exception) {
                                        onNotify("Ошибка: ${e.message}")
                                    } finally {
                                        updating = false
                                        downloadProgress = -1
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = p.line)
                        Text("Резервная копия", fontWeight = FontWeight.Medium, fontSize = 13.5.sp, color = p.ink)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillBtn(p, "Полный импорт", primary = true, modifier = Modifier.weight(1f), onClick = onImportFull)
                            PillBtn(p, "Полный экспорт", primary = false, modifier = Modifier.weight(1f), onClick = onExportFull)
                        }
                    }
                }
            }
        }
    }

    if (showRawConf) {
        var text by remember(state.confText) { mutableStateOf(state.confText) }
        RpDialog(
            p = p,
            title = state.confName,
            onDismiss = { showRawConf = false },
            confirmButton = {
                PillBtn(p, "Сохранить", primary = true) {
                    repository.update { it.copy(confText = text) }
                    showRawConf = false
                    onNotify("Конфигурация сохранена")
                }
            }
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                minLines = 10,
                maxLines = 14,
                colors = rpFieldColors(p),
                shape = RoundedCornerShape(14.dp),
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun RpDialog(
    p: RpPalette,
    title: String,
    onDismiss: () -> Unit,
    confirmButton: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            shape = RoundedCornerShape(22.dp),
            color = p.page,
            border = BorderStroke(1.dp, p.lineStrong),
            shadowElevation = 18.dp
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = p.ink)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Закрыть", tint = p.muted, modifier = Modifier.size(18.dp))
                    }
                }
                content()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PillBtn(p, "Отмена", primary = false, onClick = onDismiss)
                    confirmButton()
                }
            }
        }
    }
}

@Composable
private fun RpChip(p: RpPalette, text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(30.dp),
        color = if (selected) p.controlBg else p.panel,
        border = BorderStroke(1.2.dp, if (selected) p.controlBg else p.lineStrong)
    ) {
        Text(
            text = text,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) p.controlFg else p.ink,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun rpFieldColors(p: RpPalette) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = p.ink,
    unfocusedTextColor = p.ink,
    cursorColor = p.accent,
    focusedBorderColor = p.accent,
    unfocusedBorderColor = p.lineStrong,
    focusedLabelColor = p.accent,
    unfocusedLabelColor = p.ink.copy(alpha = 0.7f),
    focusedPlaceholderColor = p.muted,
    unfocusedPlaceholderColor = p.muted,
    focusedContainerColor = p.panel,
    unfocusedContainerColor = p.panel
)

@Composable
private fun RiftNavIcon(idx: Int, tint: Color, size: Dp = 21.dp) {
    when (idx) {
        0 -> Icon(Icons.Outlined.Public, "Главная", Modifier.size(size), tint = tint)
        1 -> RiftServersIcon(tint = tint, size = size)
        2 -> Icon(Icons.AutoMirrored.Outlined.AltRoute, "Правила", Modifier.size(size), tint = tint)
        3 -> Icon(Icons.AutoMirrored.Outlined.ShowChart, "Логи", Modifier.size(size), tint = tint)
        else -> Icon(Icons.Outlined.Settings, "Настройки", Modifier.size(size), tint = tint)
    }
}

private fun formatSpeed(mbps: Double, unit: String): String {
    return if (unit == "bits") {
        if (mbps <= 0.001) "0 Кбит/с"
        else if (mbps < 1.0) "${(mbps * 1000).toInt()} Кбит/с"
        else String.format("%.1f Мбит/с", mbps)
    } else {
        val mbytes = mbps / 8.0
        if (mbytes <= 0.0005) "0 КБ/с"
        else if (mbytes < 1.0) "${(mbytes * 1024).toInt()} КБ/с"
        else String.format("%.1f МБ/с", mbytes)
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return "%02d:%02d:%02d".format(h, m, s)
}

private fun formatBytes(b: Long): String {
    return when {
        b >= 1024L * 1024 * 1024 -> String.format("%.2f ГБ", b / (1024.0 * 1024 * 1024))
        b >= 1024L * 1024 -> String.format("%.1f МБ", b / (1024.0 * 1024))
        b >= 1024L -> String.format("%.0f КБ", b / 1024.0)
        else -> "$b Б"
    }
}

@Preview(name = "Home — Connected", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF0A0D12)
@Composable
fun HomeScreenConnectedPreview() {
    HomeScreenPreviewContent(connected = true)
}

@Preview(name = "Home — Disconnected", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF0A0D12)
@Composable
fun HomeScreenDisconnectedPreview() {
    HomeScreenPreviewContent(connected = false)
}

@Composable
private fun HomeScreenPreviewContent(connected: Boolean) {
    val p = rpPalette(true)
    val sampleProfile = Profile(
        id = "preview-de",
        name = "2.26.11.33:3128",
        type = "http",
        server = "2.26.11.33",
        serverPort = 3128,
        outboundJson = "{}"
    )
    val sampleState = AppState(
        profiles = listOf(sampleProfile),
        activeProfileId = sampleProfile.id,
        mode = "rules",
        theme = "dark"
    )
    val sampleRuntime = RuntimeState(
        connected = connected,
        startedAtMs = if (connected) System.currentTimeMillis() - 10_000L else 0L
    )
    val sampleGeo = mapOf(
        "2.26.11.33" to AppRepository.GeoInfo("Германия", "DE", "Frankfurt", 51.16, 10.45)
    )
    RoutePanelTheme(darkTheme = true) {
        Box(Modifier.fillMaxSize().background(p.page)) {
            SharedGlobeBackdrop(
                p = p,
                state = sampleState,
                runtime = sampleRuntime,
                geoMap = sampleGeo,
                pings = mapOf(sampleProfile.id to "119 мс"),
                isHomeTab = true,
                isWide = false,
                horizonFromBottom = 173.dp,
                modifier = Modifier.fillMaxSize()
            )
            HomeScreen(
                p = p,
                state = sampleState,
                runtime = sampleRuntime,
                geoMap = sampleGeo,
                pings = mapOf(sampleProfile.id to "119 мс"),
                isWide = false,
                repository = null,
                onToggleConnect = {},
                onSelectMode = {},
                onOpenServers = {}
            )
        }
    }
}

@Preview(name = "Background Tab — Connected", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF0A0D12)
@Composable
fun BackgroundTabGlobePreview() {
    val p = rpPalette(true)
    val sampleProfile = Profile(
        id = "preview-de",
        name = "2.26.11.33:3128",
        type = "http",
        server = "2.26.11.33",
        serverPort = 3128,
        outboundJson = "{}"
    )
    val sampleState = AppState(
        profiles = listOf(sampleProfile),
        activeProfileId = sampleProfile.id,
        mode = "rules",
        theme = "dark"
    )
    val sampleRuntime = RuntimeState(connected = true, startedAtMs = System.currentTimeMillis() - 10_000L)
    val sampleGeo = mapOf("2.26.11.33" to AppRepository.GeoInfo("Германия", "DE", "Frankfurt", 51.16, 10.45))
    RoutePanelTheme(darkTheme = true) {
        Box(Modifier.fillMaxSize().background(p.page)) {
            SharedGlobeBackdrop(
                p = p,
                state = sampleState,
                runtime = sampleRuntime,
                geoMap = sampleGeo,
                pings = mapOf(sampleProfile.id to "119 мс"),
                isHomeTab = false,
                isWide = false,
                horizonFromBottom = 261.dp,
                modifier = Modifier.fillMaxSize()
            )
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Серверы", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.ink)
                repeat(3) { idx ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = p.card.copy(alpha = 0.88f),
                        border = BorderStroke(1.dp, p.line),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("2.26.11.33:3128 #${idx + 1}", color = p.ink, fontWeight = FontWeight.SemiBold)
                            Text("119 мс", color = p.accent, fontSize = 13.sp)
                        }
                    }
                }
            }
            // Mock floating BottomBar to verify connected country clears the dock
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                RpGlassPill(
                    p = p,
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                    shape = RoundedCornerShape(30.dp),
                    color = p.glassDockBg,
                    borderColor = p.glassBorder
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Главная · Серверы · Правила · Домены · Настройки", fontSize = 11.sp, color = p.muted)
                    }
                }
            }
        }
    }
}
