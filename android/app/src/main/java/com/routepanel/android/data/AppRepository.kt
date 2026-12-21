package com.routepanel.android.data

import android.content.Context
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.time.Instant

class AppRepository(private val context: Context) {

    companion object {
        @Volatile private var instance: AppRepository? = null
        fun getInstance(context: Context): AppRepository {
            return instance ?: synchronized(this) {
                instance ?: AppRepository(context.applicationContext).also { instance = it }
            }
        }
    }

    private val stateFile = File(context.filesDir, "state.json")
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val _pings = MutableStateFlow<Map<String, String>>(emptyMap())
    val pings: StateFlow<Map<String, String>> = _pings.asStateFlow()

    data class GeoInfo(val country: String, val countryCode: String, val city: String, val lat: Double, val lon: Double)
    private val geoFile = File(context.filesDir, "geoip-cache.json")
    private val _geo = MutableStateFlow(loadGeo())
    val geo: StateFlow<Map<String, GeoInfo>> = _geo.asStateFlow()

    suspend fun ensureGeo(host: String) = withContext(Dispatchers.IO) {
        val clean = host.trim().trim('[', ']')
        if (clean.isEmpty() || _geo.value.containsKey(clean)) return@withContext
        val ip = runCatching { java.net.InetAddress.getByName(clean).hostAddress }.getOrNull() ?: return@withContext
        val info = fetchGeoIpWhoIs(ip) ?: fetchGeoJs(ip) ?: return@withContext
        val next = _geo.value + (clean to info)
        _geo.value = next
        saveGeo(next)
    }

    private fun fetchGeoIpWhoIs(ip: String): GeoInfo? = runCatching {
        val conn = (URL("https://ipwho.is/$ip?lang=ru").openConnection() as HttpURLConnection).apply {
            connectTimeout = 3500; readTimeout = 3500
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val o = JSONObject(body)
        if (!o.optBoolean("success", false)) return null
        GeoInfo(
            country = o.optString("country"),
            countryCode = o.optString("country_code").uppercase(),
            city = o.optString("city"),
            lat = o.optDouble("latitude", 0.0),
            lon = o.optDouble("longitude", 0.0)
        )
    }.getOrNull()

    private fun fetchGeoJs(ip: String): GeoInfo? = runCatching {
        val conn = (URL("https://get.geojs.io/v1/ip/geo/$ip.json").openConnection() as HttpURLConnection).apply {
            connectTimeout = 3500; readTimeout = 3500
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val o = JSONObject(body)
        val code = o.optString("country_code").uppercase()
        if (code.isEmpty()) return null
        GeoInfo(
            country = o.optString("country"),
            countryCode = code,
            city = o.optString("city"),
            lat = o.optString("latitude").toDoubleOrNull() ?: 0.0,
            lon = o.optString("longitude").toDoubleOrNull() ?: 0.0
        )
    }.getOrNull()

    private fun loadGeo(): Map<String, GeoInfo> {
        if (!geoFile.exists()) return emptyMap()
        return runCatching {
            val root = JSONObject(geoFile.readText())
            val map = mutableMapOf<String, GeoInfo>()
            val it = root.keys()
            while (it.hasNext()) {
                val k = it.next()
                val o = root.getJSONObject(k)
                map[k] = GeoInfo(o.optString("c"), o.optString("cc"), o.optString("city"), o.optDouble("lat"), o.optDouble("lon"))
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun saveGeo(map: Map<String, GeoInfo>) = runCatching {
        val root = JSONObject()
        for ((k, v) in map) {
            root.put(k, JSONObject().put("c", v.country).put("cc", v.countryCode).put("city", v.city).put("lat", v.lat).put("lon", v.lon))
        }
        geoFile.writeText(root.toString())
    }

    fun update(transform: (AppState) -> AppState) {
        val next = transform(_state.value)
        _state.value = next
        save(next)
    }

    fun addProfilesFromText(text: String): Pair<Int, Int> {
        val (parsed, rejected) = ProfileParser.parseMany(text)
        if (parsed.isEmpty()) error("Поддерживаемые ссылки серверов не найдены")
        update { s ->
            val merged = s.profiles + parsed
            s.copy(
                profiles = merged,
                activeProfileId = s.activeProfileId.ifEmpty { merged.first().id }
            )
        }
        return parsed.size to rejected
    }

    fun renameProfile(id: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) error("Укажите название сервера")
        update { s ->
            s.copy(profiles = s.profiles.map { p ->
                if (p.id != id) p else {
                    val orig = p.originalName.ifEmpty { p.name }
                    p.copy(name = clean, originalName = orig, customName = clean != orig)
                }
            })
        }
    }

    fun resetProfileName(id: String) {
        update { s ->
            s.copy(profiles = s.profiles.map { p ->
                if (p.id != id || p.originalName.isEmpty()) p
                else p.copy(name = p.originalName, customName = false)
            })
        }
    }

    fun removeProfile(id: String) {
        update { s ->
            val next = s.profiles.filterNot { it.id == id }
            val nextActive = if (s.activeProfileId == id) next.firstOrNull()?.id ?: "" else s.activeProfileId
            s.copy(profiles = next, activeProfileId = nextActive)
        }
    }

    fun renameSubscription(id: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) error("Укажите название подписки")
        update { s ->
            s.copy(subscriptions = s.subscriptions.map { if (it.id == id) it.copy(name = clean) else it })
        }
    }

    fun removeSubscription(id: String) {
        update { s ->
            val nextProfiles = s.profiles.filterNot { it.source == id }
            val nextActive = if (nextProfiles.any { it.id == s.activeProfileId }) s.activeProfileId else nextProfiles.firstOrNull()?.id ?: ""
            s.copy(
                subscriptions = s.subscriptions.filterNot { it.id == id },
                profiles = nextProfiles,
                activeProfileId = nextActive
            )
        }
    }

    suspend fun addSubscription(name: String, url: String): Pair<String, Int> = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        require(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) { "Нужна корректная ссылка HTTP/HTTPS" }
        val hostName = runCatching { URL(cleanUrl).host }.getOrDefault("Подписка")
        val sub = Subscription(name = name.trim().ifEmpty { hostName }, url = cleanUrl)
        val (parsed, usage) = fetchSubscriptionProfiles(cleanUrl)
        if (parsed.isEmpty()) error("В подписке не найдено поддерживаемых серверов")
        val stamped = sub.copy(updated = Instant.now().toString(), usage = usage)
        val tagged = parsed.map { it.copy(source = stamped.id, originalName = it.name) }
        update { s ->
            val merged = s.profiles + tagged
            s.copy(
                subscriptions = s.subscriptions + stamped,
                profiles = merged,
                activeProfileId = s.activeProfileId.ifEmpty { merged.first().id }
            )
        }
        stamped.name to tagged.size
    }

    suspend fun refreshSubscription(subId: String): Pair<String, Int> = withContext(Dispatchers.IO) {
        val sub = _state.value.subscriptions.find { it.id == subId } ?: error("Подписка не найдена")
        val (parsed, usage) = fetchSubscriptionProfiles(sub.url)
        if (parsed.isEmpty()) error("В подписке не найдено поддерживаемых серверов")

        update { s ->
            val prevByExact = mutableMapOf<String, Profile>()
            val prevByOut = mutableMapOf<String, MutableList<Profile>>()
            for (p in s.profiles) {
                if (p.source == subId) {
                    val origKey = "${p.originalName.ifEmpty { p.name }}\n${p.outboundJson}"
                    prevByExact[origKey] = p
                    prevByOut.getOrPut(p.outboundJson) { mutableListOf() }.add(p)
                }
            }
            val used = mutableSetOf<String>()
            val mergedSub = parsed.map { fresh ->
                val exactKey = "${fresh.name}\n${fresh.outboundJson}"
                val prev = prevByExact[exactKey]?.takeIf { it.id !in used }
                    ?: prevByOut[fresh.outboundJson]?.firstOrNull { it.id !in used }
                if (prev != null) {
                    used.add(prev.id)
                    fresh.copy(
                        id = prev.id,
                        source = subId,
                        originalName = fresh.name,
                        name = if (prev.customName && prev.name.isNotBlank()) prev.name else fresh.name,
                        customName = prev.customName
                    )
                } else {
                    fresh.copy(source = subId, originalName = fresh.name)
                }
            }
            val nextProfiles = s.profiles.filterNot { it.source == subId } + mergedSub
            val nextActive = if (nextProfiles.any { it.id == s.activeProfileId }) s.activeProfileId else nextProfiles.firstOrNull()?.id ?: ""
            s.copy(
                profiles = nextProfiles,
                activeProfileId = nextActive,
                subscriptions = s.subscriptions.map {
                    if (it.id == subId) it.copy(updated = Instant.now().toString(), usage = usage) else it
                }
            )
        }
        sub.name to parsed.size
    }

    suspend fun pingProfile(profile: Profile): String = withContext(Dispatchers.IO) {
        _pings.value = _pings.value + (profile.id to "…")
        val result = runCatching {
            // 1. If VPN is running, prefer real end-to-end proxy delay via sing-box Clash API (works for UDP/Hysteria2 & TCP)
            if (com.routepanel.android.vpn.RoutePanelVpnService.runtime.value.connected) {
                val clashMs = runCatching {
                    val tag = java.net.URLEncoder.encode("node-${profile.id}", "UTF-8")
                    val conn = (URL("http://127.0.0.1:9090/proxies/$tag/delay?url=https://www.gstatic.com/generate_204&timeout=4000").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 2000
                        readTimeout = 4500
                    }
                    val code = conn.responseCode
                    val body = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else ""
                    conn.disconnect()
                    if (code in 200..299) JSONObject(body).optInt("delay", 0) else 0
                }.getOrDefault(0)
                if (clashMs > 0) return@runCatching "$clashMs мс"
            }

            // 2. For UDP protocols (Hysteria2 / WireGuard) when disconnected, TCP port is usually closed -> use ICMP reachability
            val isUdpProto = profile.type.lowercase() in setOf("hysteria2", "hysteria", "wireguard")
            if (isUdpProto) {
                val start = System.currentTimeMillis()
                val ok = java.net.InetAddress.getByName(profile.server).isReachable(2500)
                if (ok) {
                    val ms = (System.currentTimeMillis() - start).coerceAtLeast(1)
                    return@runCatching "$ms мс"
                }
            }

            // 3. Standard TCP connect ping
            val start = System.currentTimeMillis()
            Socket().use { sock ->
                sock.connect(InetSocketAddress(profile.server, profile.serverPort), 3000)
            }
            val ms = (System.currentTimeMillis() - start).coerceAtLeast(1)
            "$ms мс"
        }.getOrDefault("ошибка")
        _pings.value = _pings.value + (profile.id to result)
        result
    }

    fun exportBackupJson(): String {
        save(_state.value)
        return if (stateFile.exists()) stateFile.readText() else "{}"
    }

    /**
     * Full one-tap import: accepts Windows/Android RoutePanel state.json,
     * Shadowrocket .conf (rules + groups + proxies), or raw server links.
     */
    fun importFullContent(fileName: String, content: String): String {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) error("Файл пустой")

        // 1. RoutePanel full JSON backup (Windows state.json or Android backup)
        if (trimmed.startsWith("{")) {
            val root = JSONObject(trimmed)
            val profiles = mutableListOf<Profile>()
            val pArr = root.optJSONArray("profiles") ?: JSONArray()
            for (i in 0 until pArr.length()) {
                val o = pArr.getJSONObject(i)
                val obObj = o.optJSONObject("outbound")
                val obStr = obObj?.toString() ?: o.optString("outboundJson")
                if (obStr.isBlank()) continue
                val parsedOb = runCatching { JSONObject(obStr) }.getOrNull() ?: continue
                val type = o.optString("type").ifBlank { parsedOb.optString("type", "proxy") }
                val server = o.optString("server").ifBlank { parsedOb.optString("server") }
                val port = if (o.has("serverPort")) o.optInt("serverPort") else parsedOb.optInt("server_port", 443)
                profiles.add(
                    Profile(
                        id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString().replace("-", "").take(16) },
                        name = o.optString("name", "$server:$port"),
                        originalName = o.optString("originalName"),
                        customName = o.optBoolean("customName"),
                        source = o.optString("source"),
                        type = type,
                        server = server,
                        serverPort = port,
                        outboundJson = obStr
                    )
                )
            }

            val subs = mutableListOf<Subscription>()
            val sArr = root.optJSONArray("subscriptions") ?: JSONArray()
            for (i in 0 until sArr.length()) {
                val o = sArr.getJSONObject(i)
                val url = o.optString("url")
                if (url.isBlank()) continue
                subs.add(
                    Subscription(
                        id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString().replace("-", "").take(16) },
                        name = o.optString("name", "Подписка"),
                        url = url,
                        updated = o.optString("updated"),
                        usage = o.optString("usage")
                    )
                )
            }

            var confName = root.optString("confName").ifBlank { root.optString("activeDoc") }
            var confText = root.optString("confText")
            if (confText.isBlank()) {
                val docs = root.optJSONArray("documents")
                if (docs != null && docs.length() > 0) {
                    var chosen = docs.getJSONObject(0)
                    for (i in 0 until docs.length()) {
                        val d = docs.getJSONObject(i)
                        if (d.optString("name") == confName) {
                            chosen = d
                            break
                        }
                    }
                    confName = chosen.optString("name", "imported.conf")
                    confText = chosen.optString("text")
                }
            }

            val activeId = root.optString("activeProfileId").ifBlank { root.optString("activeProfile") }
            update { s ->
                val nextProfiles = if (profiles.isNotEmpty()) profiles else s.profiles
                val nextSubs = if (subs.isNotEmpty()) subs else s.subscriptions
                val nextActive = if (nextProfiles.any { it.id == activeId }) activeId else nextProfiles.firstOrNull()?.id ?: ""
                s.copy(
                    profiles = nextProfiles,
                    subscriptions = nextSubs,
                    activeProfileId = nextActive,
                    mode = root.optString("mode").ifBlank { s.mode },
                    theme = root.optString("theme").ifBlank { s.theme },
                    appIcon = root.optString("appIcon").ifBlank { s.appIcon },
                    subUpdateHours = if (root.has("subUpdateHours")) root.optInt("subUpdateHours") else s.subUpdateHours,
                    confName = confName.ifBlank { s.confName },
                    confText = confText.ifBlank { s.confText }
                )
            }
            val groupsCount = ConfManager.parse(_state.value.confText).groups.size
            return "Импортировано: серверов ${profiles.size}, подписок ${subs.size}, групп правил $groupsCount"
        }

        // 2. Shadowrocket .conf file
        if (trimmed.contains("[Rule]", ignoreCase = true) || trimmed.contains("[General]", ignoreCase = true)) {
            val cleanName = fileName.ifBlank { "imported.conf" }
            update { s -> s.copy(confName = cleanName, confText = trimmed) }
            val groupsCount = ConfManager.parse(trimmed).groups.size
            return "Конфигурация «$cleanName» импортирована (групп правил: $groupsCount)"
        }

        // 3. Plain server links / Base64
        val (added, _) = addProfilesFromText(trimmed)
        return "Импортировано серверов: $added"
    }

    private fun deviceHwid(): String {
        val hwidFile = File(context.filesDir, "device-hwid.txt")
        if (hwidFile.exists()) {
            val saved = runCatching { hwidFile.readText().trim() }.getOrDefault("")
            if (saved.length >= 16) return saved
        }
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        val seed = if (androidId.isNotBlank()) "routepanel-$androidId" else java.util.UUID.randomUUID().toString()
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(seed.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(32)
        runCatching { hwidFile.writeText(hash) }
        return hash
    }

    private fun isDummyProfile(p: Profile): Boolean {
        val host = p.server.trim().lowercase()
        return host == "0.0.0.0" ||
            host == "127.0.0.1" ||
            host == "google.com" ||
            p.name.contains("not supported", ignoreCase = true) ||
            p.name.contains("Обновите подписку", ignoreCase = true)
    }

    private fun fetchSubscriptionProfiles(urlStr: String): Pair<List<Profile>, String> {
        val agents = listOf("Happ/2.5.0", "HiddifyNext/2.5.7", "v2rayNG/1.9.16", "Shadowrocket/2100")
        var fallback: Pair<List<Profile>, String>? = null
        var lastError: Throwable? = null
        for (ua in agents) {
            try {
                val (body, usage) = fetchUrl(urlStr, ua)
                val (parsed, _) = ProfileParser.parseMany(body)
                if (parsed.isNotEmpty()) {
                    val real = parsed.filterNot { isDummyProfile(it) }
                    if (real.isNotEmpty()) {
                        return real to usage
                    }
                    if (fallback == null) fallback = parsed to usage
                }
            } catch (e: Throwable) {
                lastError = e
            }
        }
        fallback?.let { return it }
        throw lastError ?: IllegalStateException("В подписке не найдено поддерживаемых серверов")
    }

    private fun fetchUrl(urlStr: String, userAgent: String = "HiddifyNext/2.5.7"): Pair<String, String> {
        val hwid = deviceHwid()
        val model = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifEmpty { "Android" }
        val osVer = Build.VERSION.RELEASE?.ifBlank { "14" } ?: "14"
        var current = urlStr
        for (redirect in 0..4) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("x-hwid", hwid)
                setRequestProperty("x-device-os", "Android")
                setRequestProperty("x-ver-os", osVer)
                setRequestProperty("x-device-model", model)
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) error("Пустой редирект от сервера подписки")
                current = URL(URL(current), loc).toString()
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                error("Сервер подписки вернул HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val usage = conn.getHeaderField("Subscription-Userinfo") ?: ""
            conn.disconnect()
            return body to usage
        }
        error("Слишком много перенаправлений от сервера подписки")
    }

    private fun load(): AppState {
        if (!stateFile.exists()) return AppState()
        return runCatching {
            val root = JSONObject(stateFile.readText())
            val profiles = mutableListOf<Profile>()
            val pArr = root.optJSONArray("profiles") ?: JSONArray()
            for (i in 0 until pArr.length()) {
                val o = pArr.getJSONObject(i)
                profiles.add(
                    Profile(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        originalName = o.optString("originalName"),
                        customName = o.optBoolean("customName"),
                        source = o.optString("source"),
                        type = o.getString("type"),
                        server = o.getString("server"),
                        serverPort = o.getInt("serverPort"),
                        outboundJson = o.getString("outboundJson")
                    )
                )
            }
            val subs = mutableListOf<Subscription>()
            val sArr = root.optJSONArray("subscriptions") ?: JSONArray()
            for (i in 0 until sArr.length()) {
                val o = sArr.getJSONObject(i)
                subs.add(
                    Subscription(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        url = o.getString("url"),
                        updated = o.optString("updated"),
                        usage = o.optString("usage")
                    )
                )
            }
            val apps = mutableListOf<String>()
            val aArr = root.optJSONArray("selectedApps") ?: JSONArray()
            for (i in 0 until aArr.length()) {
                val pkg = aArr.optString(i)
                if (pkg.isNotBlank()) apps.add(pkg)
            }
            AppState(
                profiles = profiles,
                subscriptions = subs,
                activeProfileId = root.optString("activeProfileId"),
                mode = root.optString("mode", "rules"),
                theme = root.optString("theme", "dark"),
                appIcon = root.optString("appIcon", "dark"),
                subUpdateHours = root.optInt("subUpdateHours", 0),
                appFilterMode = root.optString("appFilterMode", "all"),
                selectedApps = apps,
                confName = root.optString("confName", "routepanel.conf"),
                confText = root.optString("confText", ConfManager.DEFAULT_CONF).ifBlank { ConfManager.DEFAULT_CONF }
            )
        }.getOrDefault(AppState())
    }

    private fun save(s: AppState) {
        val root = JSONObject()
            .put("activeProfileId", s.activeProfileId)
            .put("mode", s.mode)
            .put("theme", s.theme)
            .put("appIcon", s.appIcon)
            .put("subUpdateHours", s.subUpdateHours)
            .put("appFilterMode", s.appFilterMode)
            .put("selectedApps", JSONArray(s.selectedApps))
            .put("confName", s.confName)
            .put("confText", s.confText)
        val pArr = JSONArray()
        for (p in s.profiles) {
            pArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("originalName", p.originalName)
                    .put("customName", p.customName)
                    .put("source", p.source)
                    .put("type", p.type)
                    .put("server", p.server)
                    .put("serverPort", p.serverPort)
                    .put("outboundJson", p.outboundJson)
            )
        }
        val sArr = JSONArray()
        for (sub in s.subscriptions) {
            sArr.put(
                JSONObject()
                    .put("id", sub.id)
                    .put("name", sub.name)
                    .put("url", sub.url)
                    .put("updated", sub.updated)
                    .put("usage", sub.usage)
            )
        }
        root.put("profiles", pArr).put("subscriptions", sArr)
        val tmp = File(context.filesDir, "state.json.tmp")
        tmp.writeText(root.toString(2))
        tmp.renameTo(stateFile)
    }
}
