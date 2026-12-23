package com.routepanel.android.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLifecycleOwner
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.routepanel.android.data.*
import com.routepanel.android.vpn.RoutePanelVpnService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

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
        val dockHaptic = LocalHapticFeedback.current
        val inPreviewRoot = LocalInspectionMode.current
        val reducedRoot = !inPreviewRoot && RiftGlobeConfig.isReducedMotion(context)
        // 5 clean breathing tabs on phones (Configs lives as a crisp sub-tab in Routing with RiftConfigsIcon);
        // wide screens (>= 600dp) show all 6 rail items.
        val phoneNavItems = listOf(
            Triple("Главная", "Главная", 0),
            Triple("Серверы", "Серверы", 1),
            Triple("Правила", "Правила", 2),
            Triple("Логи", "Логи", 3),
            Triple("Настройки", "Настройки", 4)
        )
        val wideNavItems = listOf(
            Triple("Главная", "Главная", 0),
            Triple("Серверы", "Серверы", 1),
            Triple("Правила", "Правила", 2),
            Triple("Логи", "Логи", 3),
            Triple("Конфиг", "Конфигурация", 5),
            Triple("Настройки", "Настройки", 4)
        )
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(p.page)
        ) {
            val isWide = maxWidth >= 600.dp
            val activeTitle = when (tab) {
                0 -> "Главная"
                1 -> "Серверы"
                2 -> if (routingSubTab == 2) "Конфигурация" else "Правила"
                3 -> "Логи и домены"
                5 -> "Конфигурация"
                else -> "Настройки"
            }
            Column(Modifier.fillMaxSize()) {
                // Flat matte Rift top header bar (1dp bottom divider) with smooth animated title
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.page)
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RoutePanelLogo(style = state.appIcon, size = 28.dp)
                        AnimatedContent(
                            targetState = activeTitle,
                            transitionSpec = {
                                val d = if (reducedRoot) 0 else 170
                                (fadeIn(tween(d)) + slideInVertically(tween(d)) { it / 3 }) togetherWith
                                    (fadeOut(tween(d / 2)) + slideOutVertically(tween(d)) { -it / 3 })
                            },
                            label = "rift_header_title"
                        ) { title ->
                            Text(
                                text = title,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = p.ink,
                                letterSpacing = (-0.3).sp
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            repository.update { it.copy(theme = if (p.isDark) "light" else "dark") }
                        },
                        shape = RoundedCornerShape(RiftRadius.Control),
                        color = p.card,
                        border = BorderStroke(1.dp, p.line)
                    ) {
                        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (p.isDark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                                contentDescription = "Переключить тему",
                                modifier = Modifier.size(18.dp),
                                tint = p.secondary
                            )
                        }
                    }
                }
                HorizontalDivider(color = p.lineSubtle, thickness = 1.dp)

                // Main content + optional left vertical rail on wide screens
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    if (isWide) {
                        Column(
                            modifier = Modifier
                                .width(72.dp)
                                .fillMaxHeight()
                                .background(p.page)
                                .navigationBarsPadding()
                                .padding(vertical = 12.dp, horizontal = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            wideNavItems.forEach { (shortLabel, _, idx) ->
                                val active = tab == idx
                                val tint by animateColorAsState(if (active) p.navActiveInk else p.muted, tween(if (reducedRoot) 0 else 140), label = "rail_tint")
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(RiftRadius.Control))
                                        .background(if (active) p.navActiveBg else Color.Transparent)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { tab = idx }
                                        )
                                        .padding(vertical = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    RiftNavIcon(idx = idx, tint = tint, size = 20.dp)
                                    Text(
                                        shortLabel,
                                        fontSize = 9.5.sp,
                                        maxLines = 1,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        color = tint
                                    )
                                }
                            }
                        }
                        VerticalDivider(color = p.lineSubtle, thickness = 1.dp)
                    }

                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        val pageMod = if (isWide && tab != 0) Modifier.widthIn(max = 820.dp).fillMaxSize() else Modifier.fillMaxSize()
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
                                    geoMap = geoMap,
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
                                    onImportConf = { importFileLauncher.launch(arrayOf("*/*")) },
                                    onExportConf = { exportConfLauncher.launch(state.confName.ifBlank { "rift.conf" }) },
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
                                5 -> ConfigsScreen(
                                    p = p,
                                    state = state,
                                    repository = repository,
                                    onImportConf = { importFileLauncher.launch(arrayOf("*/*")) },
                                    onExportConf = { exportConfLauncher.launch(state.confName.ifBlank { "rift.conf" }) },
                                    onNotify = { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                                )
                                else -> SettingsScreen(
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

                // Clean 5-tab flat matte bottom bar (top indicator bar + soft icon pill, zero heavy box borders)
                if (!isWide) {
                    HorizontalDivider(color = p.lineSubtle, thickness = 1.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(p.page)
                            .navigationBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        phoneNavItems.forEach { (label, _, idx) ->
                            val active = tab == idx || (idx == 2 && tab == 5)
                            val tint by animateColorAsState(
                                targetValue = if (active) p.navActiveInk else p.muted,
                                animationSpec = tween(if (reducedRoot) 0 else 150),
                                label = "nav_tint_$idx"
                            )
                            val pillBg by animateColorAsState(
                                targetValue = if (active) p.navActiveBg else Color.Transparent,
                                animationSpec = tween(if (reducedRoot) 0 else 150),
                                label = "nav_bg_$idx"
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = {
                                            if (tab != idx) {
                                                dockHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                tab = idx
                                            }
                                        }
                                    )
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                // Single clean active indicator: soft icon pill (matching desktop Rift rail)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(RiftRadius.Pill))
                                        .background(pillBg)
                                        .padding(horizontal = 14.dp, vertical = 4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    RiftNavIcon(idx = idx, tint = tint, size = 20.dp)
                                }
                                Text(
                                    text = label,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = tint,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            // Flat matte top-center toast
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
                    else -> p.elevated
                }
                val borderColor = if (isError) p.err.copy(alpha = 0.55f) else p.lineStrong
                val textColor = when {
                    isError && p.isDark -> Color(0xFFFECACA)
                    isError -> Color(0xFF991B1B)
                    else -> p.ink
                }
                val dotColor = if (isError) p.err else p.accent
                Surface(
                    onClick = { data.dismiss() },
                    modifier = Modifier.padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(RiftRadius.Pill),
                    color = bgColor,
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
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
private fun HomeScreen(
    p: RpPalette,
    state: AppState,
    runtime: RuntimeState,
    geoMap: Map<String, AppRepository.GeoInfo>,
    pings: Map<String, String>,
    isWide: Boolean,
    repository: AppRepository? = null,
    onToggleConnect: () -> Unit,
    onSelectMode: (String) -> Unit,
    onOpenServers: () -> Unit
) {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val reducedMotion = !inPreview && RiftGlobeConfig.isReducedMotion(context)

    val active = state.profiles.find { it.id == state.activeProfileId } ?: state.profiles.firstOrNull()
    LaunchedEffect(active?.server) {
        active?.server?.let { repository?.ensureGeo(it) }
    }
    val geo = active?.server?.let { geoMap[it] }
    val homeGeo = geoMap["__home__"]
    val activePingText = active?.id?.let { pings[it] }?.takeIf { it.isNotBlank() && it != "…" && it != "ошибка" } ?: ""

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
                    code = resolveNodeCountryCode(prof.name, code).ifEmpty { prof.name.take(3).uppercase() },
                    country = shortCountryName(g.country),
                    label = stripLeadingFlag(prof.name),
                    lat = g.lat,
                    lon = g.lon,
                    pingText = if (ms > 0) "$ms мс" else "",
                    pingMs = ms,
                    selected = isSel || (prev?.selected == true)
                )
            }
        }
        // Selected node first so its pill is always placed first and never hidden by a neighbor
        grouped.values.sortedByDescending { it.selected }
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

    var powerTransitioning by remember { mutableStateOf(false) }
    val isTransitioning = runtime.connecting || powerTransitioning
    val isConnectedVisual = runtime.connected && !powerTransitioning

    val pulseTransition = rememberInfiniteTransition(label = "rift_power_pulse")
    val pulsePhase by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(RiftGlobeConfig.POWER_PULSE_MS, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rift_power_pulse_phase"
    )

    val displayGeo = if (runtime.connected) geo else homeGeo
    val coordLabel = if (displayGeo != null) {
        val ns = if (displayGeo.lat >= 0) "N" else "S"
        val ew = if (displayGeo.lon >= 0) "E" else "W"
        String.format(Locale.US, "%.2f° %s, %.2f° %s", abs(displayGeo.lat), ns, abs(displayGeo.lon), ew)
    } else ""

    val statusDotColor = when {
        isTransitioning -> p.warn
        runtime.connected -> p.ok
        else -> p.muted
    }
    val statusCountry = shortCountryName(
        if (runtime.connected) {
            geo?.country?.ifBlank { active?.let { stripLeadingFlag(it.name) } ?: "" } ?: ""
        } else {
            homeGeo?.country ?: ""
        }
    )
    val statusBadgeText = buildString {
        append(
            when {
                isTransitioning -> if (runtime.connected) "Отключение…" else "Подключение…"
                runtime.connected -> "Подключено"
                else -> "Отключено"
            }
        )
        if (statusCountry.isNotBlank()) append(" · ").append(statusCountry)
    }

    val stageCard: @Composable (Modifier) -> Unit = { mod ->
        Surface(
            modifier = mod,
            shape = RoundedCornerShape(RiftRadius.Panel),
            color = p.stage,
            border = BorderStroke(1.dp, p.line)
        ) {
            Box(Modifier.fillMaxSize()) {
                RealWorldGlobe(
                    connected = runtime.connected,
                    dark = p.isDark,
                    countryCode = resolveNodeCountryCode(active?.name ?: "", geo?.countryCode),
                    countryName = shortCountryName(geo?.country ?: ""),
                    targetLat = geo?.lat ?: 50.1,
                    targetLon = geo?.lon ?: 14.4,
                    homeCountryCode = homeGeo?.countryCode ?: "",
                    homeCountryName = shortCountryName(homeGeo?.country ?: ""),
                    homeLat = homeGeo?.lat ?: 55.75,
                    homeLon = homeGeo?.lon ?: 37.62,
                    activePingText = activePingText,
                    idleNodes = idleNodes,
                    secondaryNodes = secondaryNodes,
                    interactive = true,
                    modifier = Modifier.fillMaxSize()
                )

                // Top overlay Row: status pill (left, shrinks with ellipsis) + coords pill (right) — zero overlap on 360dp
                val animDotColor by animateColorAsState(statusDotColor, tween(if (reducedMotion) 0 else 220), label = "stage_dot")
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        Surface(
                            shape = RoundedCornerShape(RiftRadius.Pill),
                            color = p.card,
                            border = BorderStroke(1.dp, p.line)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(animDotColor))
                                CipherRevealText(
                                    text = statusBadgeText,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = p.ink,
                                    durationMs = 220L
                                )
                            }
                        }
                    }

                    if (coordLabel.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(RiftRadius.Pill),
                            color = p.card,
                            border = BorderStroke(1.dp, p.line)
                        ) {
                            CipherRevealText(
                                text = coordLabel,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = p.secondary,
                                tabularNums = true,
                                durationMs = 240L,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                // Bottom-left active server selector capsule with crisp country mini-badge
                val activeNodeCode = remember(active, geo) {
                    if (active == null) "" else resolveNodeCountryCode(active.name, geo?.countryCode)
                }
                val activeDisplayTitle = remember(active, geo) {
                    if (active == null) "Выберите сервер"
                    else {
                        val cleanName = stripLeadingFlag(active.name)
                        val rawAddr = "${active.server}:${active.serverPort}"
                        val cName = shortCountryName(geo?.country ?: "")
                        if (cleanName.equals(rawAddr, true) && cName.isNotBlank()) {
                            "$cName · ${active.server}"
                        } else cleanName.ifBlank { active.name }
                    }
                }
                Surface(
                    onClick = onOpenServers,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp)
                        .widthIn(max = 290.dp),
                    shape = RoundedCornerShape(RiftRadius.Pill),
                    color = p.card,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (activeNodeCode.length == 2) {
                            Surface(
                                shape = RoundedCornerShape(RiftRadius.Xs),
                                color = p.panel,
                                border = BorderStroke(1.dp, p.line)
                            ) {
                                Text(
                                    text = activeNodeCode,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = p.ink,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        CipherRevealText(
                            text = activeDisplayTitle,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.ink,
                            durationMs = 200L,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (active != null) {
                            Surface(
                                shape = RoundedCornerShape(RiftRadius.Xs),
                                color = p.panel
                            ) {
                                Text(
                                    active.shortProto,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = p.secondary,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(14.dp), tint = p.muted)
                    }
                }
            }
        }
    }

    val controlsPanel: @Composable (Modifier) -> Unit = { mod ->
        val powerInteraction = remember { MutableInteractionSource() }
        val powerPressed by powerInteraction.collectIsPressedAsState()
        val powerScale by animateFloatAsState(
            targetValue = if (powerPressed) 0.93f else 1f,
            animationSpec = tween(if (reducedMotion) 0 else 110),
            label = "rift_power_scale"
        )
        val ringColor by animateColorAsState(
            targetValue = when {
                isTransitioning -> p.warn
                isConnectedVisual -> p.ok
                else -> p.lineStrong
            },
            animationSpec = tween(if (reducedMotion) 0 else 200),
            label = "rift_ring_color"
        )
        val iconTint by animateColorAsState(
            targetValue = when {
                isTransitioning -> p.warn
                isConnectedVisual -> p.ok
                else -> p.ink
            },
            animationSpec = tween(if (reducedMotion) 0 else 200),
            label = "rift_power_icon_tint"
        )
        val statusTitle = when {
            isTransitioning -> if (runtime.connected) "Отключение…" else "Подключение…"
            runtime.connected -> "Подключено"
            else -> "Отключено"
        }
        val sess = if (runtime.connected && runtime.startedAtMs > 0) formatDuration(nowMs - runtime.startedAtMs) else "00:00:00"
        val triggerToggle = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (!reducedMotion) {
                powerTransitioning = true
                scope.launch {
                    delay(RiftGlobeConfig.POWER_TRANSITION_MS)
                    powerTransitioning = false
                }
            }
            onToggleConnect()
        }

        Column(modifier = mod, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Single cohesive Rift Power Card (no redundant extra button)
            Surface(
                shape = RoundedCornerShape(RiftRadius.Card),
                color = p.card,
                border = BorderStroke(1.dp, p.line),
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = powerScale
                        scaleY = powerScale
                    }
                    .clip(RoundedCornerShape(RiftRadius.Card))
                    .clickable(
                        interactionSource = powerInteraction,
                        indication = null,
                        onClick = triggerToggle
                    )
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Clean Rift status-ring power indicator (no floating dot, no solid fill)
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .drawBehind {
                                val baseR = size.minDimension * 0.5f
                                if (isTransitioning && !reducedMotion) {
                                    val expand = pulsePhase * 10.dp.toPx()
                                    val pulseAlpha = (1f - pulsePhase) * 0.65f
                                    drawCircle(
                                        color = p.warn.copy(alpha = pulseAlpha),
                                        radius = baseR + expand,
                                        center = center,
                                        style = Stroke(width = 2.dp.toPx())
                                    )
                                }
                            }
                            .clip(CircleShape)
                            .background(p.stage)
                            .border(
                                width = if (isTransitioning || isConnectedVisual) 2.2.dp else 1.5.dp,
                                color = ringColor,
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.PowerSettingsNew,
                            contentDescription = "Питание",
                            modifier = Modifier.size(24.dp),
                            tint = iconTint
                        )
                    }

                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        CipherRevealText(
                            text = statusTitle,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = iconTint,
                            durationMs = 220L,
                            animateOnMount = false
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (runtime.connected) {
                                Text("Сессия", fontSize = 12.sp, color = p.muted)
                                RiftAnimatedNumberText(
                                    text = sess,
                                    color = p.secondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            } else {
                                Text(
                                    text = "Нажмите для подключения",
                                    fontSize = 12.sp,
                                    color = p.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // 3-column Rift metrics row with monochrome icons & smooth tabular-num ticker
            val pingVal = if (runtime.connected && activePingText.isNotBlank()) activePingText else "—"
            val (pingFg, _) = riftPingColors(pingVal, p)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricCard(
                    p = p,
                    title = "ЗАГРУЗКА",
                    icon = Icons.Outlined.ArrowDownward,
                    value = formatSpeed(runtime.downMbps, state.speedUnit),
                    sub = if (runtime.connected) formatBytes(runtime.downBytes) else "Нет сессии",
                    animateSub = runtime.connected,
                    modifier = Modifier.weight(1f)
                )
                MetricCard(
                    p = p,
                    title = "ОТДАЧА",
                    icon = Icons.Outlined.ArrowUpward,
                    value = formatSpeed(runtime.upMbps, state.speedUnit),
                    sub = if (runtime.connected) formatBytes(runtime.upBytes) else "Нет сессии",
                    animateSub = runtime.connected,
                    modifier = Modifier.weight(1f)
                )
                MetricCard(
                    p = p,
                    title = "ЗАДЕРЖКА",
                    icon = Icons.Outlined.Bolt,
                    value = pingVal,
                    valueColor = if (runtime.connected && activePingText.isNotBlank()) pingFg else p.ink,
                    sub = if (runtime.connected) "Активный узел" else "Ожидание",
                    modifier = Modifier.weight(1f)
                )
            }

            // Flat matte 2-mode segmented control with monochrome icons & sliding indicator
            RiftSegmentedControl(
                p = p,
                options = listOf("rules" to "По правилам", "proxy" to "Всё через VPN"),
                selectedKey = if (state.mode == "proxy") "proxy" else "rules",
                onSelect = onSelectMode,
                modifier = Modifier.fillMaxWidth(),
                icons = mapOf(
                    "rules" to Icons.AutoMirrored.Outlined.AltRoute,
                    "proxy" to Icons.Outlined.Public
                )
            )
        }
    }

    if (isWide) {
        Row(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            stageCard(Modifier.weight(1f).fillMaxHeight())
            controlsPanel(Modifier.width(340.dp))
        }
    } else {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            stageCard(Modifier.weight(1f).fillMaxWidth().heightIn(min = 240.dp))
            controlsPanel(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun MetricCard(
    p: RpPalette,
    title: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    valueColor: Color = p.ink,
    animateSub: Boolean = false
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(RiftRadius.Card),
        color = p.card,
        border = BorderStroke(1.dp, p.line)
    ) {
        Column(Modifier.padding(horizontal = 11.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (icon != null) {
                    Icon(icon, null, Modifier.size(11.dp), tint = p.muted)
                }
                Text(title, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = p.muted, letterSpacing = 0.4.sp, maxLines = 1)
            }
            RiftAnimatedNumberText(
                text = value,
                color = valueColor,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold
            )
            if (animateSub) {
                RiftAnimatedNumberText(
                    text = sub,
                    color = p.muted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Normal
                )
            } else {
                Text(sub, fontSize = 10.5.sp, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Flat matte Rift button (zero glass, zero blur, zero specular gradients).
 */
@Composable
private fun PillBtn(
    p: RpPalette,
    text: String,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(RiftRadius.Control)
    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        modifier = modifier,
        shape = shape,
        color = if (primary) p.controlBg else p.card,
        border = BorderStroke(1.dp, if (primary) p.controlBg else p.lineStrong)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) p.controlFg else p.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ConfigsScreen(
    p: RpPalette,
    state: AppState,
    repository: AppRepository,
    onImportConf: () -> Unit,
    onExportConf: () -> Unit,
    onNotify: (String) -> Unit
) {
    val parsed = remember(state.confText) { ConfManager.parse(state.confText) }
    var draft by remember(state.confText) { mutableStateOf(state.confText) }
    val dirty = draft != state.confText

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(RiftRadius.Panel),
            color = p.card,
            border = BorderStroke(1.dp, p.line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RiftConfigsIcon(tint = p.accent, size = 20.dp)
                        Column {
                            Text(state.confName.ifBlank { "rift.conf" }, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, color = p.ink)
                            Text("Групп правил: ${parsed.groups.size} · FINAL: ${parsed.finalPolicy}", fontSize = 11.5.sp, color = p.muted)
                        }
                    }
                    if (dirty) {
                        PillBtn(p, "Сохранить", primary = true) {
                            repository.update { it.copy(confText = draft) }
                            onNotify("Конфигурация сохранена")
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillBtn(p, "Импорт .conf", primary = true, modifier = Modifier.weight(1f), onClick = onImportConf)
                    PillBtn(p, "Экспорт .conf", primary = false, modifier = Modifier.weight(1f), onClick = onExportConf)
                    PillBtn(p, "Сбросить", primary = false) {
                        draft = ConfManager.DEFAULT_CONF
                        repository.update { it.copy(confText = ConfManager.DEFAULT_CONF) }
                        onNotify("Конфигурация сброшена")
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(RiftRadius.Card),
            color = p.card,
            border = BorderStroke(1.dp, p.line),
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxSize().padding(8.dp),
                colors = rpFieldColors(p),
                shape = RoundedCornerShape(RiftRadius.Control),
                textStyle = LocalTextStyle.current.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
            )
        }
    }
}

@Composable
private fun ServersScreen(
    p: RpPalette,
    state: AppState,
    pings: Map<String, String>,
    geoMap: Map<String, AppRepository.GeoInfo>,
    repository: AppRepository,
    onSelectProfile: (Profile) -> Unit,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val reducedMotion = RiftGlobeConfig.isReducedMotion(context)
    val scope = rememberCoroutineScope()
    var showAddServer by remember { mutableStateOf(false) }
    var showAddSub by remember { mutableStateOf(false) }
    var renameProfileTarget by remember { mutableStateOf<Profile?>(null) }
    var renameSubTarget by remember { mutableStateOf<Subscription?>(null) }
    var collapsedSubs by remember { mutableStateOf(setOf<String>()) }

    val locals = state.profiles.filter { it.source.isEmpty() }

    Column(Modifier.fillMaxSize().padding(top = LocalTopBarPadding.current, start = 16.dp, end = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Restrained Rift primary action button (graphite in light, matte elevated in dark — no loud blue)
            val addBg = if (p.isDark) Color(0xFF1F2735) else Color(0xFF111318)
            val addBorder = if (p.isDark) p.lineStrong else Color(0xFF111318)
            Surface(
                onClick = { showAddServer = true },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(RiftRadius.Control),
                color = addBg,
                border = BorderStroke(1.dp, addBorder)
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("+ Сервер", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                }
            }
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
                shape = RoundedCornerShape(RiftRadius.Control),
                color = p.panel,
                border = BorderStroke(1.dp, p.lineStrong),
                modifier = Modifier.height(38.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Outlined.Bolt, "Пинг всех серверов", Modifier.size(17.dp), tint = p.ink)
                    Text("Все", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = p.ink)
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp + LocalBottomBarPadding.current)
        ) {
            if (locals.isNotEmpty()) {
                item(key = "locals-header") {
                    Text(
                        "ЛОКАЛЬНЫЕ (${locals.size})",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.4.sp,
                        color = p.muted,
                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                    )
                }
                items(locals, key = { it.id }) { prof ->
                    ServerRow(
                        p = p,
                        profile = prof,
                        geo = geoMap[prof.server],
                        selected = prof.id == state.activeProfileId,
                        insideSubContainer = false,
                        ping = pings[prof.id] ?: "пинг",
                        onClick = { onSelectProfile(prof) },
                        onPing = { scope.launch { repository.pingProfile(prof) } },
                        onRename = { renameProfileTarget = prof },
                        onDelete = { repository.removeProfile(prof.id) }
                    )
                }
            }

            state.subscriptions.forEach { sub ->
                val subProfiles = state.profiles.filter { it.source == sub.id }
                val isCollapsed = sub.id in collapsedSubs
                item(key = "sub-group-${sub.id}") {
                    var menuOpen by remember(sub.id) { mutableStateOf(false) }
                    val chevronRotation by animateFloatAsState(
                        targetValue = if (isCollapsed) 0f else 90f,
                        animationSpec = tween(if (reducedMotion) 0 else 180),
                        label = "sub_chevron_${sub.id}"
                    )
                    // Unified flat Rift container wrapping subscription header + animated server list
                    Surface(
                        shape = RoundedCornerShape(RiftRadius.Panel),
                        color = p.card,
                        border = BorderStroke(1.dp, p.line),
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        collapsedSubs = if (isCollapsed) collapsedSubs - sub.id else collapsedSubs + sub.id
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.ChevronRight,
                                    contentDescription = if (isCollapsed) "Развернуть" else "Свернуть",
                                    modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = chevronRotation },
                                    tint = p.secondary
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = sub.name,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp,
                                        color = p.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Серверов: ${subProfiles.size}",
                                        fontSize = 11.sp,
                                        color = p.muted
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        collapsedSubs = collapsedSubs - sub.id
                                        onNotify("Пинг группы «${sub.name}»…")
                                        scope.launch { subProfiles.forEach { launch { repository.pingProfile(it) } } }
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Outlined.Bolt, "Пинг группы", Modifier.size(17.dp), tint = p.secondary)
                                }
                                Box {
                                    IconButton(
                                        onClick = { menuOpen = true },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(Icons.Outlined.MoreVert, "Действия подписки", Modifier.size(18.dp), tint = p.secondary)
                                    }
                                    DropdownMenu(
                                        expanded = menuOpen,
                                        onDismissRequest = { menuOpen = false },
                                        containerColor = p.elevated
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Обновить", fontSize = 13.sp, color = p.ink) },
                                            leadingIcon = { Icon(Icons.Outlined.Refresh, null, Modifier.size(17.dp), tint = p.secondary) },
                                            onClick = {
                                                menuOpen = false
                                                scope.launch {
                                                    runCatching { repository.refreshSubscription(sub.id) }
                                                        .onSuccess { (n, c) -> onNotify("Подписка «$n» обновлена · серверов: $c") }
                                                        .onFailure { onNotify("Ошибка обновления: ${it.message}") }
                                                }
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Переименовать", fontSize = 13.sp, color = p.ink) },
                                            leadingIcon = { Icon(Icons.Outlined.Edit, null, Modifier.size(17.dp), tint = p.secondary) },
                                            onClick = {
                                                menuOpen = false
                                                renameSubTarget = sub
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Удалить", fontSize = 13.sp, color = p.err) },
                                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(17.dp), tint = p.err) },
                                            onClick = {
                                                menuOpen = false
                                                repository.removeSubscription(sub.id)
                                            }
                                        )
                                    }
                                }
                            }

                            AnimatedVisibility(
                                visible = !isCollapsed && subProfiles.isNotEmpty(),
                                enter = expandVertically(tween(if (reducedMotion) 0 else 200)) + fadeIn(tween(if (reducedMotion) 0 else 160)),
                                exit = shrinkVertically(tween(if (reducedMotion) 0 else 180)) + fadeOut(tween(if (reducedMotion) 0 else 120))
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    subProfiles.forEach { prof ->
                                        HorizontalDivider(color = p.lineSubtle)
                                        ServerRow(
                                            p = p,
                                            profile = prof,
                                            geo = geoMap[prof.server],
                                            selected = prof.id == state.activeProfileId,
                                            insideSubContainer = true,
                                            ping = pings[prof.id] ?: "пинг",
                                            onClick = { onSelectProfile(prof) },
                                            onPing = { scope.launch { repository.pingProfile(prof) } },
                                            onRename = { renameProfileTarget = prof },
                                            onDelete = { repository.removeProfile(prof.id) }
                                        )
                                    }
                                }
                            }
                        }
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
    geo: AppRepository.GeoInfo?,
    selected: Boolean,
    insideSubContainer: Boolean,
    ping: String,
    onClick: () -> Unit,
    onPing: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val reducedMotion = RiftGlobeConfig.isReducedMotion(context)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 100),
        label = "server_row_scale"
    )
    var menuOpen by remember(profile.id) { mutableStateOf(false) }
    val rawAddr = "${profile.server}:${profile.serverPort}"
    val cleanTitle = stripLeadingFlag(profile.name).ifBlank { profile.name }
    val nodeCode = resolveNodeCountryCode(profile.name, geo?.countryCode)
    val isRawName = cleanTitle.equals(rawAddr, ignoreCase = true) ||
        cleanTitle.equals(profile.server, ignoreCase = true)
    val subtitleText = if (isRawName) {
        buildList {
            val c = shortCountryName(geo?.country ?: "")
            if (c.isNotBlank()) add(c)
            if (!geo?.city.isNullOrBlank() && geo!!.city != geo.country) add(geo.city)
        }.joinToString(", ").ifBlank { "Порт ${profile.serverPort}" }
    } else {
        rawAddr
    }

    val rowContent: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            if (nodeCode.length == 2) {
                Surface(
                    shape = RoundedCornerShape(RiftRadius.Xs),
                    color = if (selected) p.navActiveBg else p.panel,
                    border = BorderStroke(1.dp, if (selected) p.navActiveBorder else p.line)
                ) {
                    Text(
                        text = nodeCode,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) p.navActiveInk else p.secondary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = cleanTitle,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    color = p.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(shape = RoundedCornerShape(RiftRadius.Xs), color = p.panel, border = BorderStroke(1.dp, p.lineSubtle)) {
                        Text(
                            profile.shortProto,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.secondary,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                    Text(
                        text = subtitleText,
                        fontSize = 11.5.sp,
                        color = p.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            RiftPingBadge(ping = ping, p = p, onClick = onPing)
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Outlined.MoreVert, "Действия сервера", Modifier.size(17.dp), tint = p.muted)
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    containerColor = p.elevated
                ) {
                    DropdownMenuItem(
                        text = { Text("Проверить пинг", fontSize = 13.sp, color = p.ink) },
                        leadingIcon = { Icon(Icons.Outlined.Bolt, null, Modifier.size(17.dp), tint = p.secondary) },
                        onClick = { menuOpen = false; onPing() }
                    )
                    DropdownMenuItem(
                        text = { Text("Переименовать", fontSize = 13.sp, color = p.ink) },
                        leadingIcon = { Icon(Icons.Outlined.Edit, null, Modifier.size(17.dp), tint = p.secondary) },
                        onClick = { menuOpen = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("Удалить", fontSize = 13.sp, color = p.err) },
                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(17.dp), tint = p.err) },
                        onClick = { menuOpen = false; onDelete() }
                    )
                }
            }
        }
    }

    if (insideSubContainer) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .background(if (selected) p.navActiveBg else Color.Transparent)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
        ) {
            rowContent()
        }
    } else {
        Surface(
            shape = RoundedCornerShape(RiftRadius.Card),
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(RoundedCornerShape(RiftRadius.Card))
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
            color = if (selected) p.navActiveBg else p.card,
            border = BorderStroke(if (selected) 1.4.dp else 1.dp, if (selected) p.navActiveBorder else p.line)
        ) {
            rowContent()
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
    onImportConf: () -> Unit,
    onExportConf: () -> Unit,
    onNotify: (String) -> Unit
) {
    val parsed = remember(state.confText) { ConfManager.parse(state.confText) }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var editingGroup by remember { mutableStateOf<RuleGroup?>(null) }
    var creatingNew by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(top = LocalTopBarPadding.current, start = 16.dp, end = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PillBtn(p, "Домены (${parsed.groups.size})", primary = subTab == 0) { onSubTabChange(0) }
                PillBtn(p, "Приложения (${state.selectedApps.size})", primary = subTab == 1) { onSubTabChange(1) }
                PillBtn(p, "Конфиг", primary = subTab == 2) { onSubTabChange(2) }
            }
            if (subTab == 0) {
                Surface(
                    onClick = { creatingNew = true },
                    shape = CircleShape,
                    color = p.accent,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Add, "Добавить группу", Modifier.size(20.dp), tint = Color.White)
                    }
                }
            }
        }

        if (subTab == 1) {
            AppsRoutingSection(p = p, state = state, repository = repository, onNotify = onNotify)
            return
        }
        if (subTab == 2) {
            ConfigsScreen(
                p = p,
                state = state,
                repository = repository,
                onImportConf = onImportConf,
                onExportConf = onExportConf,
                onNotify = onNotify
            )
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
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Защищённый DNS (DoH / DoT)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = p.ink)
                        Text(
                            "Шифрует DNS-запросы напрямую и через VPN без утечек по открытому UDP:53.",
                            fontSize = 12.sp,
                            color = p.muted
                        )
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "auto" to "Авто (DoH)",
                                "cloudflare-doh" to "Cloudflare DoH",
                                "google-doh" to "Google DoH",
                                "quad9-doh" to "Quad9 DoH",
                                "adguard-doh" to "AdGuard DoH",
                                "cloudflare-dot" to "Cloudflare DoT",
                                "google-dot" to "Google DoT",
                                "udp" to "UDP (8.8.8.8)"
                            ).forEach { (key, label) ->
                                val sel = state.secureDns == key
                                Surface(
                                    onClick = {
                                        repository.update { it.copy(secureDns = key) }
                                        onNotify("DNS: $label (переподключите VPN для применения)")
                                    },
                                    shape = RoundedCornerShape(RiftRadius.Pill),
                                    color = if (sel) p.navActiveBg else p.panel,
                                    border = BorderStroke(1.dp, if (sel) p.navActiveBorder else p.line)
                                ) {
                                    Text(
                                        label,
                                        fontSize = 12.sp,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (sel) p.navActiveInk else p.ink,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = p.line)
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Метод замера пинга", fontSize = 13.5.sp, color = p.ink)
                                Text(
                                    if (state.pingMode == "tcp") "Чистый TCP RTT до сервера" else "HTTP 204 через прокси (cp.cloudflare.com)",
                                    fontSize = 11.5.sp,
                                    color = p.muted
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(RiftRadius.Control),
                                color = p.panel,
                                border = BorderStroke(1.dp, p.line)
                            ) {
                                Row(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    listOf("urltest" to "URL-test", "tcp" to "TCP").forEach { (mKey, mLabel) ->
                                        val active = state.pingMode == mKey
                                        Surface(
                                            onClick = {
                                                repository.update { it.copy(pingMode = mKey) }
                                                onNotify("Замер пинга: $mLabel")
                                            },
                                            shape = RoundedCornerShape(RiftRadius.Small),
                                            color = if (active) p.navActiveBg else Color.Transparent,
                                            border = if (active) BorderStroke(1.dp, p.navActiveBorder) else null
                                        ) {
                                            Text(
                                                text = mLabel,
                                                fontSize = 12.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                                color = if (active) p.navActiveInk else p.muted,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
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
    focusedContainerColor = p.input,
    unfocusedContainerColor = p.input
)

@Composable
private fun RiftNavIcon(idx: Int, tint: Color, size: Dp = 20.dp) {
    when (idx) {
        0 -> Icon(Icons.Outlined.Public, "Главная", Modifier.size(size), tint = tint)
        1 -> RiftServersIcon(tint = tint, size = size)
        2 -> Icon(Icons.AutoMirrored.Outlined.AltRoute, "Правила", Modifier.size(size), tint = tint)
        3 -> Icon(Icons.AutoMirrored.Outlined.ShowChart, "Логи", Modifier.size(size), tint = tint)
        4 -> Icon(Icons.Outlined.Settings, "Настройки", Modifier.size(size), tint = tint)
        else -> RiftConfigsIcon(tint = tint, size = size)
    }
}

private fun formatSpeed(mbps: Double, unit: String): String {
    return if (unit == "bits") {
        if (mbps <= 0.001) "0 Кбит/с"
        else if (mbps < 1.0) "${(mbps * 1000).toInt()} Кбит/с"
        else String.format(Locale.US, "%.1f Мбит/с", mbps)
    } else {
        val mbytes = mbps / 8.0
        if (mbytes <= 0.0005) "0 КБ/с"
        else if (mbytes < 1.0) "${(mbytes * 1024).toInt()} КБ/с"
        else String.format(Locale.US, "%.1f МБ/с", mbytes)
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
        b >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.2f ГБ", b / (1024.0 * 1024 * 1024))
        b >= 1024L * 1024 -> String.format(Locale.US, "%.1f МБ", b / (1024.0 * 1024))
        b >= 1024L -> String.format(Locale.US, "%.0f КБ", b / 1024.0)
        else -> "$b Б"
    }
}

@Preview(name = "Home — Connected", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF090B0F)
@Composable
fun HomeScreenConnectedPreview() {
    HomeScreenPreviewContent(connected = true)
}

@Preview(name = "Home — Disconnected", widthDp = 412, heightDp = 915, showBackground = true, backgroundColor = 0xFF090B0F)
@Composable
fun HomeScreenDisconnectedPreview() {
    HomeScreenPreviewContent(connected = false)
}

@Composable
private fun HomeScreenPreviewContent(connected: Boolean) {
    val p = rpPalette(true)
    val sampleProfile = Profile(
        id = "preview-de",
        name = "Frankfurt VLESS",
        type = "vless",
        server = "2.26.11.33",
        serverPort = 443,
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
        "2.26.11.33" to AppRepository.GeoInfo("Германия", "DE", "Frankfurt", 51.16, 10.45),
        "__home__" to AppRepository.GeoInfo("Россия", "RU", "Москва", 55.75, 37.62)
    )
    RoutePanelTheme(darkTheme = true) {
        Box(Modifier.fillMaxSize().background(p.page)) {
            HomeScreen(
                p = p,
                state = sampleState,
                runtime = sampleRuntime,
                geoMap = sampleGeo,
                pings = mapOf(sampleProfile.id to "116 мс"),
                isWide = false,
                repository = null,
                onToggleConnect = {},
                onSelectMode = {},
                onOpenServers = {}
            )
        }
    }
}
