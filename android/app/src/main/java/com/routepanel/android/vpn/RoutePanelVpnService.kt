package com.routepanel.android.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.routepanel.android.MainActivity
import com.routepanel.android.data.AppRepository
import com.routepanel.android.data.ConfManager
import com.routepanel.android.data.RecordedDomainGroup
import com.routepanel.android.data.RecordedHost
import com.routepanel.android.data.RuntimeState
import hev.htproxy.TProxyService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class RoutePanelVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.routepanel.android.START"
        const val ACTION_STOP = "com.routepanel.android.STOP"
        const val ACTION_SWITCH_PROXY = "com.routepanel.android.SWITCH_PROXY"
        const val ACTION_CLEAR_DOMAINS = "com.routepanel.android.CLEAR_DOMAINS"
        const val ACTION_TOGGLE_DOMAIN_RECORD = "com.routepanel.android.TOGGLE_DOMAIN_RECORD"
        const val ACTION_RESTORE_NOTIFICATION = "com.routepanel.android.RESTORE_NOTIFICATION"
        const val EXTRA_NODE_TAG = "node_tag"
        const val EXTRA_RECORDING = "recording"
        private const val CHANNEL_ID = "routepanel_vpn"
        private const val NOTIF_ID = 1001

        private val _runtime = MutableStateFlow(RuntimeState())
        val runtime: StateFlow<RuntimeState> = _runtime.asStateFlow()
        private val uiVisible = AtomicBoolean(false)
        @Volatile private var activeInstance: RoutePanelVpnService? = null

        fun setUiVisible(visible: Boolean) {
            uiVisible.set(visible)
        }

        fun start(context: Context) {
            val intent = Intent(context, RoutePanelVpnService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            if (!_runtime.value.connected && !_runtime.value.connecting) return
            val intent = Intent(context, RoutePanelVpnService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }

        fun switchProxy(context: Context, nodeTag: String) {
            if (!_runtime.value.connected) return
            val intent = Intent(context, RoutePanelVpnService::class.java)
                .setAction(ACTION_SWITCH_PROXY)
                .putExtra(EXTRA_NODE_TAG, nodeTag)
            runCatching { context.startService(intent) }
        }

        fun clearRecordedDomains(context: Context) {
            val inst = activeInstance
            if (inst != null) {
                inst.clearDomainsInternal()
                return
            }
            _runtime.value = _runtime.value.copy(recordedDomains = emptyList())
            if (_runtime.value.connected) {
                val intent = Intent(context, RoutePanelVpnService::class.java).setAction(ACTION_CLEAR_DOMAINS)
                runCatching { context.startService(intent) }
            }
        }

        fun measureProxyDelay(nodeTag: String): Int {
            return activeInstance?.measureDelayInternal(nodeTag) ?: 0
        }

        fun measureActiveUnifiedDelay(): Int {
            return activeInstance?.measureActiveUnifiedDelayInternal() ?: 0
        }

        fun setDomainRecording(context: Context, enabled: Boolean) {
            if (!_runtime.value.connected) return
            _runtime.value = _runtime.value.copy(recordingDomains = enabled)
            val inst = activeInstance
            if (inst != null) {
                inst.applyDomainRecording(enabled)
                return
            }
            val intent = Intent(context, RoutePanelVpnService::class.java)
                .setAction(ACTION_TOGGLE_DOMAIN_RECORD)
                .putExtra(EXTRA_RECORDING, enabled)
            runCatching { context.startService(intent) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startMutex = Mutex()
    private var tunInterface: ParcelFileDescriptor? = null
    private var coreProcess: Process? = null
    private var logJob: Job? = null
    private var pollJob: Job? = null
    private var trafficJob: Job? = null
    private var recordJob: Job? = null
    private var startJob: Job? = null
    private var netReconnectJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val networkLock = Any()
    private val availableUnderlyingNetworks = linkedSetOf<Network>()
    @Volatile private var activeUnderlyingNetwork: Network? = null
    @Volatile private var underlyingNetworkLost = false
    @Volatile private var networkWatcherRegisteredAtMs = 0L
    @Volatile private var liveDownMbps = 0.0
    @Volatile private var liveUpMbps = 0.0
    @Volatile private var totalDownBytes = 0L
    @Volatile private var totalUpBytes = 0L
    @Volatile private var tproxyStarted = false
    private val stopLock = Any()
    private var apiPort = 0
    private var mixedPort = 0
    private var apiSecret = ""
    @Volatile private var lastNotifText = "Подключено"
    @Volatile private var recordingDomains = false
    private val logLines = ArrayDeque<String>(400)
    private val domainHits = linkedMapOf<String, Pair<String, Int>>()
    private val seenConnIds = linkedSetOf<String>()
    @Volatile private var routeLabels: Map<String, String> = emptyMap()
    private val logHostRegex = Regex("""inbound(?: packet)? connection to ([a-zA-Z0-9.-]+):\d+""")
    private val logMatchRegex = Regex("""=> route\(([^,)]+)""")

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                recordingDomains = false
                startJob?.cancel()
                startJob = null
                scope.launch {
                    stopVpnInternal()
                    val logsSnap = synchronized(logLines) { logLines.toList() }
                    val recSnap = buildRecordedGroups()
                    withContext(Dispatchers.Main) {
                        _runtime.value = RuntimeState(connected = false, connecting = false, logs = logsSnap, recordedDomains = recSnap)
                        notifyExternalUi()
                        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                        stopSelf()
                    }
                }
            }
            ACTION_SWITCH_PROXY -> {
                val tag = intent.getStringExtra(EXTRA_NODE_TAG) ?: return START_STICKY
                scope.launch { callClashPut("/proxies/proxy", JSONObject().put("name", tag).toString()) }
            }
            ACTION_CLEAR_DOMAINS -> {
                clearDomainsInternal()
            }
            ACTION_TOGGLE_DOMAIN_RECORD -> {
                val enabled = intent.getBooleanExtra(EXTRA_RECORDING, false)
                applyDomainRecording(enabled)
                return START_STICKY
            }
            ACTION_RESTORE_NOTIFICATION -> {
                if (_runtime.value.connected || _runtime.value.connecting) {
                    val mgr = getSystemService(NotificationManager::class.java)
                    runCatching { mgr.notify(NOTIF_ID, buildNotification(lastNotifText)) }
                }
                return START_STICKY
            }
            else -> {
                startForeground(NOTIF_ID, buildNotification("Подключение…"))
                launchStartVpn()
            }
        }
        return START_NOT_STICKY
    }

    private fun launchStartVpn() {
        startJob?.cancel()
        startJob = scope.launch { startVpn() }
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        startJob?.cancel()
        startJob = null
        stopVpnInternal()
        scope.cancel()
        super.onDestroy()
    }

    override fun onRevoke() {
        startJob?.cancel()
        startJob = null
        scope.launch {
            stopVpnInternal()
            withContext(Dispatchers.Main) {
                _runtime.value = RuntimeState(connected = false, connecting = false)
                notifyExternalUi()
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
        }
    }

    private fun notifyExternalUi() {
        runCatching { RoutePanelWidgetProvider.updateAll(applicationContext) }
        runCatching { RoutePanelTileService.requestUpdate(applicationContext) }
    }

    private suspend fun startVpn() = startMutex.withLock {
        stopVpnInternal()
        _runtime.value = RuntimeState(connecting = true)
        notifyExternalUi()
        try {
            withTimeout(20_000L) {
                val repo = AppRepository.getInstance(applicationContext)
                val state = repo.state.value
                routeLabels = buildMap {
                    put("direct", "DIRECT")
                    put("proxy", "PROXY")
                    for (p in state.profiles) {
                        put("node-${p.id}", p.name)
                    }
                }
                val proxyPort = freePort()
                mixedPort = proxyPort
                apiPort = freePort()
                apiSecret = UUID.randomUUID().toString().replace("-", "")

                val cacheDbFile = File(filesDir, "cache.db")
                listOf("", "-wal", "-shm").forEach { runCatching { File(cacheDbFile.absolutePath + it).delete() } }
                val cacheDb = cacheDbFile.absolutePath
                val configJson = ConfManager.compileSingBoxConfig(state, proxyPort, apiPort, apiSecret, cacheDb)
                val configFile = File(filesDir, "sing-box-config.json")
                configFile.writeText(configJson.toString(2))

                val sbBin = File(applicationInfo.nativeLibraryDir, "libsingbox.so")
                if (!sbBin.exists()) error("Не найдено ядро libsingbox.so")

                val pb = ProcessBuilder(sbBin.absolutePath, "run", "-c", configFile.absolutePath)
                    .directory(filesDir)
                    .redirectErrorStream(true)
                pb.environment()["GOGC"] = "50"
                pb.environment()["GOMEMLIMIT"] = "96MiB"
                val proc = pb.start()
                coreProcess = proc

                logJob?.cancel()
                logJob = scope.launch {
                    runCatching {
                        proc.inputStream.bufferedReader().useLines { lines ->
                            lines.forEach { rawLine ->
                                val line = rawLine.replace(Regex("\u001B\\[[0-9;]*m"), "")
                                synchronized(logLines) {
                                    if (logLines.size >= 350) logLines.removeFirst()
                                    logLines.addLast(line)
                                }
                                if (recordingDomains) {
                                    logHostRegex.find(line)?.groupValues?.getOrNull(1)?.lowercase()?.let { h ->
                                        if (h.contains('.') && !h.all { it.isDigit() || it == '.' }) {
                                            synchronized(domainHits) {
                                                val prev = domainHits[h]
                                                domainHits[h] = (prev?.first ?: "PROXY") to ((prev?.second ?: 0) + 1)
                                                if (domainHits.size > 400) domainHits.remove(domainHits.keys.first())
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                var ready = false
                for (i in 0 until 40) {
                    if (!proc.isAlive) break
                    if (callClashGet("/version") != null) {
                        ready = true
                        break
                    }
                    delay(120)
                }
                if (!ready) {
                    val tail = synchronized(logLines) { logLines.takeLast(4).joinToString("\n") }
                    error("Ядро не запустилось: $tail")
                }

                val builder = Builder()
                    .setSession("Rift")
                    .setMtu(1400)
                    .addAddress("10.10.10.2", 30)
                    .addRoute("0.0.0.0", 0)
                    .addDnsServer("1.1.1.1")
                    .addDnsServer("8.8.8.8")

                // Per-app split tunneling
                when {
                    state.appFilterMode == "only" && state.selectedApps.isNotEmpty() -> {
                        for (pkg in state.selectedApps) {
                            if (pkg != packageName) runCatching { builder.addAllowedApplication(pkg) }
                        }
                    }
                    state.appFilterMode == "bypass" && state.selectedApps.isNotEmpty() -> {
                        runCatching { builder.addDisallowedApplication(packageName) }
                        for (pkg in state.selectedApps) {
                            if (pkg != packageName) runCatching { builder.addDisallowedApplication(pkg) }
                        }
                    }
                    else -> {
                        runCatching { builder.addDisallowedApplication(packageName) }
                    }
                }

                val tun = builder.establish() ?: error("Не удалось создать VPN-интерфейс")
                tunInterface = tun
                runCatching {
                    val cm = getSystemService(ConnectivityManager::class.java)
                    val curNet = cm?.activeNetwork
                    setUnderlyingNetworks(if (curNet != null) arrayOf(curNet) else null)
                }

                val tproxyConf = File(filesDir, "tproxy.yml")
                tproxyConf.writeText(
                    """
                    tunnel:
                      mtu: 1400
                    socks5:
                      port: $proxyPort
                      address: 127.0.0.1
                      udp: 'udp'
                    misc:
                      task-stack-size: 81920
                      connect-timeout: 15000
                      read-write-timeout: 120000
                      log-level: warn
                    """.trimIndent() + "\n"
                )
                TProxyService.TProxyStartService(tproxyConf.absolutePath, tun.fd)
                tproxyStarted = true

                registerNetworkWatcher()
                val activeName = state.profiles.find { it.id == state.activeProfileId }?.name ?: "RoutePanel"
                updateNotification("Подключено · $activeName")
                val started = System.currentTimeMillis()
                _runtime.value = RuntimeState(connected = true, connecting = false, startedAtMs = started, recordingDomains = recordingDomains)
                notifyExternalUi()
                startTrafficStream(started)
                startTelemetryPoll(started)
                if (recordingDomains) {
                    applyDomainRecording(true)
                }
            }
        } catch (e: TimeoutCancellationException) {
            stopVpnInternal()
            withContext(NonCancellable + Dispatchers.Main) {
                _runtime.value = RuntimeState(connected = false, connecting = false, error = "Превышено время ожидания подключения")
                notifyExternalUi()
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            stopVpnInternal()
            withContext(NonCancellable + Dispatchers.Main) {
                _runtime.value = RuntimeState(connected = false, connecting = false, error = e.message ?: "Ошибка подключения")
                notifyExternalUi()
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
        }
    }

    private fun networkPriority(cm: ConnectivityManager, network: Network): Int {
        val caps = cm.getNetworkCapabilities(network) ?: return 0
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 3
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 2
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 1
            else -> 0
        }
    }

    private fun scheduleNetworkReconnect() {
        netReconnectJob?.cancel()
        netReconnectJob = scope.launch {
            delay(2000L)
            if (_runtime.value.connected) {
                // Launch on dedicated startJob so unregisterNetworkWatcher() cannot cancel it.
                launchStartVpn()
            }
        }
    }

    private fun registerNetworkWatcher() {
        unregisterNetworkWatcher()
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        synchronized(networkLock) {
            availableUnderlyingNetworks.clear()
            activeUnderlyingNetwork = null
            underlyingNetworkLost = false
            networkWatcherRegisteredAtMs = System.currentTimeMillis()
        }
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                var shouldReconnect = false
                var nextUnderlying: Network? = null
                synchronized(networkLock) {
                    availableUnderlyingNetworks.add(network)
                    val prev = activeUnderlyingNetwork
                    val inGraceWindow = System.currentTimeMillis() - networkWatcherRegisteredAtMs < 2500L
                    when {
                        prev == null && !underlyingNetworkLost -> {
                            // Initial discovery of the current underlying network after VPN start.
                            activeUnderlyingNetwork = network
                            nextUnderlying = network
                        }
                        prev == null && underlyingNetworkLost -> {
                            // Connectivity returned after the active underlying network was lost.
                            activeUnderlyingNetwork = network
                            underlyingNetworkLost = false
                            nextUnderlying = network
                            shouldReconnect = true
                        }
                        prev == network -> {
                            underlyingNetworkLost = false
                            netReconnectJob?.cancel()
                            nextUnderlying = network
                        }
                        inGraceWindow -> {
                            // Initial burst of multiple networks (e.g. Wi-Fi + standby Cellular):
                            // prefer higher-priority transport without triggering a reconnect.
                            if (networkPriority(cm, network) > networkPriority(cm, prev!!)) {
                                activeUnderlyingNetwork = network
                                nextUnderlying = network
                            }
                        }
                        else -> {
                            // Only switch when a higher-priority transport (e.g. Wi-Fi over Cellular)
                            // comes online, or when the previous network is already gone.
                            val prevStillUp = availableUnderlyingNetworks.contains(prev)
                            if (!prevStillUp || networkPriority(cm, network) > networkPriority(cm, prev!!)) {
                                activeUnderlyingNetwork = network
                                underlyingNetworkLost = false
                                nextUnderlying = network
                                shouldReconnect = true
                            }
                        }
                    }
                }
                if (nextUnderlying != null) {
                    runCatching { setUnderlyingNetworks(arrayOf(nextUnderlying)) }
                }
                if (shouldReconnect && _runtime.value.connected) {
                    scheduleNetworkReconnect()
                }
            }

            override fun onLost(network: Network) {
                var shouldReconnect = false
                var updateUnderlying = false
                var replacementNet: Network? = null
                synchronized(networkLock) {
                    availableUnderlyingNetworks.remove(network)
                    if (activeUnderlyingNetwork == network) {
                        val replacement = availableUnderlyingNetworks.maxByOrNull { networkPriority(cm, it) }
                        if (replacement != null) {
                            activeUnderlyingNetwork = replacement
                            underlyingNetworkLost = false
                            replacementNet = replacement
                            updateUnderlying = true
                            shouldReconnect = true
                        } else {
                            activeUnderlyingNetwork = null
                            underlyingNetworkLost = true
                            updateUnderlying = true
                            netReconnectJob?.cancel()
                        }
                    }
                }
                if (updateUnderlying) {
                    runCatching {
                        setUnderlyingNetworks(if (replacementNet != null) arrayOf(replacementNet) else null)
                    }
                }
                if (shouldReconnect && _runtime.value.connected) {
                    scheduleNetworkReconnect()
                }
            }
        }
        runCatching {
            cm.registerNetworkCallback(req, cb)
            networkCallback = cb
        }
    }

    private fun unregisterNetworkWatcher() {
        netReconnectJob?.cancel()
        netReconnectJob = null
        networkCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
        synchronized(networkLock) {
            availableUnderlyingNetworks.clear()
            activeUnderlyingNetwork = null
            underlyingNetworkLost = false
        }
    }

    private fun startTrafficStream(startedAtMs: Long) {
        trafficJob?.cancel()
        liveDownMbps = 0.0
        liveUpMbps = 0.0
        totalDownBytes = 0L
        totalUpBytes = 0L
        trafficJob = scope.launch {
            var backoffMs = 1500L
            while (isActive && coreProcess?.isAlive == true) {
                if (!uiVisible.get()) {
                    delay(1500)
                    continue
                }
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL("http://127.0.0.1:$apiPort/traffic").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 2000
                        readTimeout = 2500
                        setRequestProperty("Authorization", "Bearer $apiSecret")
                    }
                    if (conn.responseCode in 200..299) {
                        backoffMs = 1500L
                        conn.inputStream.bufferedReader().use { reader ->
                            while (isActive && uiVisible.get()) {
                                val line = reader.readLine() ?: break
                                if (line.isBlank()) continue
                                runCatching {
                                    val obj = JSONObject(line)
                                    val downBps = obj.optLong("down", 0L).coerceAtLeast(0L)
                                    val upBps = obj.optLong("up", 0L).coerceAtLeast(0L)
                                    totalDownBytes += downBps
                                    totalUpBytes += upBps
                                    liveDownMbps = (downBps * 8.0) / 1_000_000.0
                                    liveUpMbps = (upBps * 8.0) / 1_000_000.0
                                    val cur = _runtime.value
                                    if (cur.connected) {
                                        _runtime.value = cur.copy(
                                            startedAtMs = startedAtMs,
                                            downBytes = maxOf(cur.downBytes, totalDownBytes),
                                            upBytes = maxOf(cur.upBytes, totalUpBytes),
                                            downMbps = liveDownMbps,
                                            upMbps = liveUpMbps
                                        )
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    runCatching { conn?.disconnect() }
                }
                if (uiVisible.get()) {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(6000L)
                }
            }
        }
    }

    private fun startTelemetryPoll(startedAtMs: Long) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                val visible = uiVisible.get()
                delay(if (visible) 2500L else 20_000L)
                if (coreProcess?.isAlive != true) {
                    stopVpnInternal()
                    withContext(NonCancellable + Dispatchers.Main) {
                        _runtime.value = RuntimeState(connected = false, connecting = false, error = "Соединение с ядром потеряно")
                        notifyExternalUi()
                        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                        stopSelf()
                    }
                    break
                }
                if (!visible) {
                    // Do not run HTTP healthchecks while screen is off / Doze to avoid false disconnects.
                    continue
                }
                val raw = callClashGet("/connections")
                var down = totalDownBytes
                var up = totalUpBytes
                if (raw != null) {
                    runCatching {
                        val obj = JSONObject(raw)
                        down = maxOf(down, obj.optLong("downloadTotal", down))
                        up = maxOf(up, obj.optLong("uploadTotal", up))
                    }
                }
                val logsCopy = synchronized(logLines) { logLines.toList() }
                val grouped = if (synchronized(domainHits) { domainHits.isNotEmpty() }) buildRecordedGroups() else emptyList()
                _runtime.value = RuntimeState(
                    connected = true,
                    connecting = false,
                    startedAtMs = startedAtMs,
                    downBytes = down,
                    upBytes = up,
                    downMbps = liveDownMbps,
                    upMbps = liveUpMbps,
                    logs = logsCopy,
                    recordedDomains = grouped,
                    recordingDomains = recordingDomains
                )
            }
        }
    }

    private fun clearDomainsInternal() {
        synchronized(domainHits) {
            domainHits.clear()
            seenConnIds.clear()
        }
        _runtime.value = _runtime.value.copy(recordedDomains = emptyList())
    }

    private fun applyDomainRecording(enabled: Boolean) {
        recordingDomains = enabled
        recordJob?.cancel()
        recordJob = null
        _runtime.value = _runtime.value.copy(recordingDomains = enabled)
        if (!enabled) return
        recordJob = scope.launch {
            while (isActive && recordingDomains && coreProcess?.isAlive == true) {
                val raw = callClashGet("/connections")
                if (raw != null && observeConnectionsJson(raw)) {
                    val grouped = buildRecordedGroups()
                    _runtime.value = _runtime.value.copy(
                        recordedDomains = grouped,
                        recordingDomains = true
                    )
                }
                delay(600L)
            }
        }
    }

    private fun observeConnectionsJson(raw: String): Boolean {
        var changed = false
        runCatching {
            val conns = JSONObject(raw).optJSONArray("connections") ?: return false
            val labels = routeLabels
            for (i in 0 until conns.length()) {
                val c = conns.optJSONObject(i) ?: continue
                val meta = c.optJSONObject("metadata") ?: continue
                val host = meta.optString("host")
                    .ifBlank { meta.optString("sniffHost") }
                    .trim()
                    .lowercase()
                    .trimEnd('.')
                if (host.isEmpty() || !host.contains('.') || host.contains(':') || host.all { it.isDigit() || it == '.' }) {
                    continue
                }
                val chains = c.optJSONArray("chains")
                val rawTag = if (chains != null && chains.length() > 0) chains.optString(0) else ""
                val route = labels[rawTag] ?: rawTag.ifBlank { "—" }
                val connId = c.optString("id")
                synchronized(domainHits) {
                    val isNewConn = if (connId.isNotEmpty()) {
                        if (seenConnIds.size >= 4000) {
                            val iter = seenConnIds.iterator()
                            repeat(2000) {
                                if (iter.hasNext()) {
                                    iter.next()
                                    iter.remove()
                                }
                            }
                        }
                        seenConnIds.add(connId)
                    } else true
                    val prev = domainHits[host]
                    if (prev == null) {
                        domainHits[host] = route to 1
                        if (domainHits.size > 400) domainHits.remove(domainHits.keys.first())
                        changed = true
                    } else if (isNewConn) {
                        domainHits[host] = (if (route != "—") route else prev.first) to (prev.second + 1)
                        changed = true
                    } else if (route != "—" && prev.first != route) {
                        domainHits[host] = route to prev.second
                        changed = true
                    }
                }
            }
        }
        return changed
    }

    private fun buildRecordedGroups(): List<RecordedDomainGroup> {
        val snap = synchronized(domainHits) { domainHits.toMap() }
        val byBase = linkedMapOf<String, MutableList<RecordedHost>>()
        for ((host, pair) in snap) {
            val base = baseDomain(host)
            byBase.getOrPut(base) { mutableListOf() }.add(RecordedHost(host, pair.first, pair.second))
        }
        return byBase.map { (base, hosts) ->
            RecordedDomainGroup(
                baseDomain = base,
                lastRoute = hosts.lastOrNull()?.lastRoute ?: "—",
                hits = hosts.sumOf { it.hits },
                hosts = hosts.sortedByDescending { it.hits }
            )
        }.sortedByDescending { it.hits }
    }

    private fun baseDomain(host: String): String {
        val parts = host.split('.').filter { it.isNotEmpty() }
        return if (parts.size <= 2) host else parts.takeLast(2).joinToString(".")
    }

    private fun stopVpnInternal() {
        synchronized(stopLock) {
            unregisterNetworkWatcher()
            recordJob?.cancel()
            recordJob = null
            recordingDomains = false
            synchronized(domainHits) { seenConnIds.clear() }
            trafficJob?.cancel()
            trafficJob = null
            pollJob?.cancel()
            pollJob = null
            logJob?.cancel()
            logJob = null
            liveDownMbps = 0.0
            liveUpMbps = 0.0
            totalDownBytes = 0L
            totalUpBytes = 0L
            if (tproxyStarted) {
                tproxyStarted = false
                runCatching { TProxyService.TProxyStopService() }
            }
            runCatching { tunInterface?.close() }
            tunInterface = null
            val proc = coreProcess
            coreProcess = null
            if (proc != null) {
                runCatching {
                    proc.destroy()
                    if (!proc.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        proc.destroyForcibly()
                    }
                }
            }
            runCatching { File(filesDir, "sing-box-config.json").delete() }
            runCatching { File(filesDir, "tproxy.yml").delete() }
        }
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    /**
     * Unified-delay HTTP 204 test over the local mixed proxy (127.0.0.1:mixedPort):
     * 1) Warmup request establishes proxy TCP + VLESS/Reality TLS + upstream keep-alive.
     * 2) Timed 2nd request on the same warm socket measures pure 1-RTT tunnel latency without handshake inflation.
     */
    private fun measureActiveUnifiedDelayInternal(): Int {
        val port = mixedPort
        if (port <= 0 || coreProcess?.isAlive != true) return 0
        val timeout = AppRepository.PING_TIMEOUT_MS
        val host = AppRepository.PING_TEST_HOST
        val url = AppRepository.PING_TEST_URL
        return runCatching {
            java.net.Socket().use { sock ->
                sock.soTimeout = timeout
                sock.tcpNoDelay = true
                sock.connect(java.net.InetSocketAddress("127.0.0.1", port), 1500)
                val out = sock.getOutputStream()
                val reader = java.io.BufferedReader(java.io.InputStreamReader(sock.getInputStream(), Charsets.US_ASCII))

                // 1) Warmup request (establishes tunnel & keep-alive)
                val warmReq = "GET $url HTTP/1.1\r\nHost: $host\r\nConnection: keep-alive\r\n\r\n"
                out.write(warmReq.toByteArray(Charsets.US_ASCII))
                out.flush()
                val warmStatus = reader.readLine() ?: return@runCatching 0
                if (!warmStatus.startsWith("HTTP/1.")) return@runCatching 0
                while (true) {
                    val line = reader.readLine() ?: return@runCatching 0
                    if (line.isEmpty()) break
                }

                // 2) Timed 2nd request on the already-warm tunnel socket
                val timedReq = "GET $url HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n\r\n"
                val start = android.os.SystemClock.elapsedRealtime()
                out.write(timedReq.toByteArray(Charsets.US_ASCII))
                out.flush()
                val status = reader.readLine() ?: return@runCatching 0
                val elapsed = (android.os.SystemClock.elapsedRealtime() - start).toInt().coerceAtLeast(1)
                if (status.contains(" 204") || status.contains(" 200")) elapsed else 0
            }
        }.getOrDefault(0)
    }

    private fun measureDelayInternal(nodeTag: String): Int {
        if (apiPort <= 0 || apiSecret.isEmpty() || coreProcess?.isAlive != true) return 0
        val encodedTag = java.net.URLEncoder.encode(nodeTag, "UTF-8")
        val encodedUrl = java.net.URLEncoder.encode(AppRepository.PING_TEST_URL, "UTF-8")
        val timeout = AppRepository.PING_TIMEOUT_MS
        val raw = callClashGet("/proxies/$encodedTag/delay?url=$encodedUrl&timeout=$timeout", readTimeoutMs = timeout + 500)
            ?: return 0
        return runCatching { JSONObject(raw).optInt("delay", 0) }.getOrDefault(0)
    }

    private fun callClashGet(path: String, readTimeoutMs: Int = 3000): String? = runCatching {
        val conn = (URL("http://127.0.0.1:$apiPort$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = 2000
            readTimeout = readTimeoutMs
            setRequestProperty("Authorization", "Bearer $apiSecret")
        }
        try {
            val ok = conn.responseCode in 200..299
            if (ok) conn.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun callClashPut(path: String, jsonBody: String) = runCatching {
        val conn = (URL("http://127.0.0.1:$apiPort$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            connectTimeout = 1500
            readTimeout = 2000
            setRequestProperty("Authorization", "Bearer $apiSecret")
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { it.write(jsonBody.toByteArray()) }
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    private fun updateNotification(text: String) {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(status: String): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr.getNotificationChannel(CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Rift VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, RoutePanelVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val deleteIntent = PendingIntent.getService(
            this, 2, Intent(this, RoutePanelVpnService::class.java).setAction(ACTION_RESTORE_NOTIFICATION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        lastNotifText = status
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Rift")
            .setContentText(status)
            .setSmallIcon(com.routepanel.android.R.drawable.ic_qs_routepanel)
            .setContentIntent(openIntent)
            .setDeleteIntent(deleteIntent)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .addAction(
                Notification.Action.Builder(null, "Отключить", stopIntent).build()
            )
            .setOngoing(true)
            .build()
    }
}
