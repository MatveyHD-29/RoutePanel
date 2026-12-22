package com.routepanel.android.data

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

object ProfileParser {

    fun parseMany(raw: String): Pair<List<Profile>, Int> {
        val trimmed = raw.trim().removePrefix("\uFEFF")
        if (trimmed.startsWith("[")) {
            val xray = parseXrayJsonArray(trimmed)
            if (xray.isNotEmpty()) return xray to 0
        }
        val text = maybeDecodeBase64(trimmed)
        if (text.trimStart().startsWith("[")) {
            val xray = parseXrayJsonArray(text.trim())
            if (xray.isNotEmpty()) return xray to 0
        }
        val profiles = mutableListOf<Profile>()
        var rejected = 0
        for (line in text.lines()) {
            val clean = line.trim()
            if (clean.isEmpty() || clean.startsWith("#") || clean.startsWith("//")) continue
            val parsed = runCatching { parseSingle(clean) }.getOrNull()
            if (parsed != null) profiles.add(parsed) else rejected++
        }
        return profiles to rejected
    }

    private fun parseXrayJsonArray(raw: String): List<Profile> {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Profile>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val remarks = item.optString("remarks").trim()
            val outbounds = item.optJSONArray("outbounds") ?: continue
            var proxyOb: JSONObject? = null
            for (j in 0 until outbounds.length()) {
                val ob = outbounds.optJSONObject(j) ?: continue
                val proto = ob.optString("protocol").lowercase()
                if (proto in setOf("vless", "vmess", "trojan", "shadowsocks", "hysteria", "hysteria2", "socks", "http")) {
                    proxyOb = ob
                    break
                }
            }
            if (proxyOb == null) continue
            val converted = convertXrayOutbound(proxyOb, remarks) ?: continue
            out.add(converted)
        }
        return out
    }

    private fun isValidHost(host: String): Boolean {
        return host.isNotEmpty() && host.none { it == '/' || it == '\\' || it.isWhitespace() }
    }

    private fun isValidSsMethod(method: String): Boolean {
        val m = method.trim().lowercase()
        return m.isNotEmpty() && m != "none" && m != "plain" && m.none { it.isWhitespace() }
    }

    private fun convertXrayOutbound(ob: JSONObject, remarks: String): Profile? {
        val proto = ob.optString("protocol").lowercase()
        val settings = ob.optJSONObject("settings") ?: JSONObject()
        val stream = ob.optJSONObject("streamSettings") ?: JSONObject()
        val sb = JSONObject()
        var host = ""
        var port = 443
        val sbType: String

        when (proto) {
            "vless" -> {
                val vnext = settings.optJSONArray("vnext")?.optJSONObject(0) ?: return null
                val user = vnext.optJSONArray("users")?.optJSONObject(0) ?: return null
                host = vnext.optString("address").trim().trim('[', ']')
                port = vnext.optInt("port", 443)
                val uuid = user.optString("id").trim()
                if (!isValidHost(host) || port !in 1..65535 || uuid.isEmpty()) return null
                sbType = "vless"
                sb.put("type", "vless")
                sb.put("server", host)
                sb.put("server_port", port)
                sb.put("uuid", uuid)
                val flow = user.optString("flow").trim()
                if (flow.isNotEmpty()) sb.put("flow", flow)
                if (!applyXrayStreamToSingBox(sb, stream, host)) return null
            }
            "hysteria", "hysteria2" -> {
                host = settings.optString("address").trim().trim('[', ']')
                port = settings.optInt("port", 443)
                if (!isValidHost(host) || port !in 1..65535) return null
                val hySettings = stream.optJSONObject("hysteriaSettings")
                val auth = hySettings?.optString("auth")?.takeIf { it.isNotBlank() }
                    ?: settings.optString("auth").takeIf { it.isNotBlank() }
                    ?: return null
                sbType = "hysteria2"
                sb.put("type", "hysteria2")
                sb.put("server", host)
                sb.put("server_port", port)
                sb.put("password", auth)
                val tlsObj = stream.optJSONObject("tlsSettings")
                val tls = JSONObject().put("enabled", true)
                val sni = tlsObj?.optString("serverName")?.takeIf { it.isNotBlank() } ?: host
                tls.put("server_name", sni)
                val alpnArr = tlsObj?.optJSONArray("alpn")
                if (alpnArr != null && alpnArr.length() > 0) {
                    tls.put("alpn", alpnArr)
                } else {
                    tls.put("alpn", JSONArray().put("h3"))
                }
                if (tlsObj?.optBoolean("allowInsecure", false) == true) tls.put("insecure", true)
                sb.put("tls", tls)
            }
            "trojan" -> {
                val srv = settings.optJSONArray("servers")?.optJSONObject(0) ?: return null
                host = srv.optString("address").trim().trim('[', ']')
                port = srv.optInt("port", 443)
                val password = srv.optString("password")
                if (!isValidHost(host) || port !in 1..65535 || password.isEmpty()) return null
                sbType = "trojan"
                sb.put("type", "trojan")
                sb.put("server", host)
                sb.put("server_port", port)
                sb.put("password", password)
                if (!applyXrayStreamToSingBox(sb, stream, host)) return null
            }
            "vmess" -> {
                val vnext = settings.optJSONArray("vnext")?.optJSONObject(0) ?: return null
                val user = vnext.optJSONArray("users")?.optJSONObject(0) ?: return null
                host = vnext.optString("address").trim().trim('[', ']')
                port = vnext.optInt("port", 443)
                val uuid = user.optString("id").trim()
                if (!isValidHost(host) || port !in 1..65535 || uuid.isEmpty()) return null
                sbType = "vmess"
                sb.put("type", "vmess")
                sb.put("server", host)
                sb.put("server_port", port)
                sb.put("uuid", uuid)
                sb.put("security", user.optString("security", "auto").ifBlank { "auto" })
                sb.put("alter_id", user.optInt("alterId", 0).coerceIn(0, 65535))
                if (!applyXrayStreamToSingBox(sb, stream, host)) return null
            }
            "shadowsocks" -> {
                val srv = settings.optJSONArray("servers")?.optJSONObject(0) ?: return null
                host = srv.optString("address").trim().trim('[', ']')
                port = srv.optInt("port", 443)
                val method = srv.optString("method").trim()
                val password = srv.optString("password")
                if (!isValidHost(host) || port !in 1..65535 || !isValidSsMethod(method) || password.isEmpty()) return null
                sbType = "shadowsocks"
                sb.put("type", "shadowsocks")
                sb.put("server", host)
                sb.put("server_port", port)
                sb.put("method", method)
                sb.put("password", password)
            }
            else -> return null
        }

        val name = remarks.ifBlank { "$host:$port" }
        return Profile(
            name = name,
            originalName = name,
            type = sbType,
            server = host,
            serverPort = port,
            outboundJson = sb.toString()
        )
    }

    private fun applyXrayStreamToSingBox(sb: JSONObject, stream: JSONObject, defaultHost: String): Boolean {
        val security = stream.optString("security").lowercase()
        when (security) {
            "reality" -> {
                val rs = stream.optJSONObject("realitySettings") ?: JSONObject()
                val pbk = rs.optString("publicKey").trim()
                if (pbk.isEmpty()) return false
                val tls = JSONObject().put("enabled", true)
                val sni = rs.optString("serverName").ifBlank { defaultHost }
                tls.put("server_name", sni)
                val fp = rs.optString("fingerprint").ifBlank { "chrome" }
                tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
                val reality = JSONObject().put("enabled", true).put("public_key", pbk)
                val sid = rs.optString("shortId").trim()
                if (sid.isNotBlank()) reality.put("short_id", sid)
                tls.put("reality", reality)
                sb.put("tls", tls)
            }
            "tls" -> {
                val ts = stream.optJSONObject("tlsSettings") ?: JSONObject()
                val tls = JSONObject().put("enabled", true)
                val sni = ts.optString("serverName").ifBlank { defaultHost }
                tls.put("server_name", sni)
                val fp = ts.optString("fingerprint")
                if (fp.isNotBlank()) tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
                val alpn = ts.optJSONArray("alpn")
                if (alpn != null && alpn.length() > 0) tls.put("alpn", alpn)
                if (ts.optBoolean("allowInsecure", false)) tls.put("insecure", true)
                sb.put("tls", tls)
            }
        }
        when (stream.optString("network").lowercase()) {
            "ws" -> {
                val ws = stream.optJSONObject("wsSettings") ?: JSONObject()
                val tr = JSONObject().put("type", "ws")
                val path = ws.optString("path")
                if (path.isNotBlank()) tr.put("path", path)
                val hostHdr = ws.optJSONObject("headers")?.optString("Host").orEmpty().ifBlank { ws.optString("host") }
                if (hostHdr.isNotBlank()) tr.put("headers", JSONObject().put("Host", hostHdr))
                sb.put("transport", tr)
            }
            "grpc" -> {
                val grpc = stream.optJSONObject("grpcSettings") ?: JSONObject()
                val tr = JSONObject().put("type", "grpc")
                val svc = grpc.optString("serviceName")
                if (svc.isNotBlank()) tr.put("service_name", svc)
                sb.put("transport", tr)
            }
            "httpupgrade" -> {
                val hu = stream.optJSONObject("httpupgradeSettings") ?: JSONObject()
                val tr = JSONObject().put("type", "httpupgrade")
                val path = hu.optString("path")
                if (path.isNotBlank()) tr.put("path", path)
                val hostHdr = hu.optString("host")
                if (hostHdr.isNotBlank()) tr.put("host", hostHdr)
                sb.put("transport", tr)
            }
        }
        return true
    }

    private fun maybeDecodeBase64(input: String): String {
        if (input.contains("://")) return input
        val compact = input.replace("\\s+".toRegex(), "").replace('-', '+').replace('_', '/')
        if (compact.length < 16) return input
        return runCatching {
            val padded = compact + "=".repeat((4 - compact.length % 4) % 4)
            val decoded = String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
            if (decoded.contains("://")) decoded else input
        }.getOrDefault(input)
    }

    fun parseSingle(raw: String): Profile {
        val trimmed = raw.trim()
        if (trimmed.startsWith("vmess://", ignoreCase = true)) {
            return parseVmess(trimmed)
        }
        if (trimmed.startsWith("ss://", ignoreCase = true)) {
            return parseShadowsocks(trimmed)
        }
        val uri = Uri.parse(trimmed)
        val scheme = (uri.scheme ?: "").lowercase()
        val host = uri.host?.trim()?.trim('[', ']') ?: error("Нет адреса сервера")
        require(isValidHost(host)) { "Некорректный адрес сервера" }
        val defaultPort = when (scheme) {
            "http" -> 80
            "https", "vless", "trojan", "hysteria2", "hy2", "naive", "naive+https", "naive+quic" -> 443
            "socks", "socks5" -> 1080
            "wg", "wireguard" -> 51820
            else -> 443
        }
        val port = if (uri.port > 0) uri.port else defaultPort
        require(port in 1..65535) { "Некорректный порт сервера" }
        val rawName = uri.fragment?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }?.trim()
        val name = if (!rawName.isNullOrEmpty()) rawName else "$host:$port"
        val userInfo = uri.userInfo ?: ""
        val userParts = userInfo.split(":", limit = 2)
        val user = runCatching { URLDecoder.decode(userParts.getOrElse(0) { "" }, "UTF-8") }.getOrDefault(userParts.getOrElse(0) { "" })
        val pass = runCatching { URLDecoder.decode(userParts.getOrElse(1) { "" }, "UTF-8") }.getOrDefault(userParts.getOrElse(1) { "" })

        val out = JSONObject()
        out.put("server", host)
        out.put("server_port", port)

        val type: String
        when (scheme) {
            "naive", "naive+https", "naive+quic" -> {
                type = "naive"
                out.put("type", "naive")
                if (user.isNotEmpty()) out.put("username", user)
                if (pass.isNotEmpty()) out.put("password", pass)
                if (scheme == "naive+quic" || uri.getQueryParameter("quic") == "1" || uri.getQueryParameter("quic").equals("true", true)) {
                    out.put("quic", true)
                }
                out.put("tls", buildTls(uri, host, true))
            }
            "http", "https" -> {
                type = "http"
                out.put("type", "http")
                if (user.isNotEmpty()) out.put("username", user)
                if (pass.isNotEmpty()) out.put("password", pass)
                out.put("connect_timeout", "5s")
                if (scheme == "https") {
                    out.put("tls", buildTls(uri, host, true))
                }
            }
            "socks", "socks5" -> {
                type = "socks"
                out.put("type", "socks")
                out.put("version", "5")
                if (user.isNotEmpty()) out.put("username", user)
                if (pass.isNotEmpty()) out.put("password", pass)
                out.put("connect_timeout", "5s")
            }
            "vless" -> {
                require(user.isNotBlank()) { "В ссылке VLESS отсутствует UUID" }
                val enc = (uri.getQueryParameter("encryption") ?: "").trim()
                require(enc.isEmpty() || enc.equals("none", true)) { "Неподдерживаемый параметр VLESS encryption" }
                val sec = (uri.getQueryParameter("security") ?: "").lowercase()
                require(sec.isEmpty() || sec in setOf("none", "tls", "reality")) { "Неподдерживаемый тип защиты" }
                if (sec == "reality") {
                    require(!uri.getQueryParameter("pbk").isNullOrBlank()) { "Для Reality требуется параметр pbk" }
                }
                type = "vless"
                out.put("type", "vless")
                out.put("uuid", user)
                val flow = uri.getQueryParameter("flow") ?: ""
                if (flow.isNotEmpty()) out.put("flow", flow)
                if (sec == "tls" || sec == "reality") {
                    out.put("tls", buildTls(uri, host, sec == "tls", isReality = sec == "reality"))
                }
                buildTransport(uri)?.let { out.put("transport", it) }
            }
            "trojan" -> {
                require(user.isNotEmpty()) { "В ссылке Trojan отсутствует пароль" }
                type = "trojan"
                out.put("type", "trojan")
                out.put("password", user)
                out.put("tls", buildTls(uri, host, true))
                buildTransport(uri)?.let { out.put("transport", it) }
            }
            "hysteria2", "hy2" -> {
                require(user.isNotEmpty()) { "В ссылке Hysteria2 отсутствует пароль" }
                type = "hysteria2"
                out.put("type", "hysteria2")
                out.put("password", user)
                out.put("tls", buildTls(uri, host, true))
                uri.getQueryParameter("upmbps")?.toIntOrNull()?.let { if (it > 0) out.put("up_mbps", it) }
                uri.getQueryParameter("downmbps")?.toIntOrNull()?.let { if (it > 0) out.put("down_mbps", it) }
                val obfs = uri.getQueryParameter("obfs") ?: ""
                if (obfs == "salamander") {
                    out.put("obfs", JSONObject().put("type", "salamander").put("password", uri.getQueryParameter("obfs-password") ?: ""))
                }
            }
            else -> error("Протокол $scheme не поддерживается")
        }

        return Profile(
            name = name,
            originalName = name,
            type = type,
            server = host,
            serverPort = port,
            outboundJson = out.toString()
        )
    }

    private fun buildTls(uri: Uri, defaultSni: String, enabled: Boolean, isReality: Boolean = false): JSONObject {
        val tls = JSONObject().put("enabled", enabled || isReality)
        val sni = uri.getQueryParameter("sni") ?: uri.getQueryParameter("peer") ?: defaultSni
        if (sni.isNotEmpty()) tls.put("server_name", sni)
        val insecure = uri.getQueryParameter("allowInsecure") ?: uri.getQueryParameter("insecure") ?: ""
        if (insecure == "1" || insecure.equals("true", true)) tls.put("insecure", true)
        val fp = uri.getQueryParameter("fp") ?: ""
        if (fp.isNotEmpty() || isReality) {
            tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", fp.ifEmpty { "chrome" }))
        }
        val alpn = uri.getQueryParameter("alpn") ?: ""
        if (alpn.isNotEmpty()) {
            tls.put("alpn", JSONArray(alpn.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
        }
        if (isReality) {
            val reality = JSONObject().put("enabled", true)
            uri.getQueryParameter("pbk")?.let { reality.put("public_key", it) }
            uri.getQueryParameter("sid")?.let { reality.put("short_id", it) }
            tls.put("reality", reality)
        }
        return tls
    }

    private fun buildTransport(uri: Uri): JSONObject? {
        return when ((uri.getQueryParameter("type") ?: "tcp").lowercase()) {
            "ws" -> JSONObject().apply {
                put("type", "ws")
                put("path", uri.getQueryParameter("path") ?: "/")
                val host = uri.getQueryParameter("host") ?: ""
                if (host.isNotEmpty()) put("headers", JSONObject().put("Host", host))
            }
            "grpc" -> JSONObject().apply {
                put("type", "grpc")
                put("service_name", uri.getQueryParameter("serviceName") ?: "")
            }
            "httpupgrade" -> JSONObject().apply {
                put("type", "httpupgrade")
                put("path", uri.getQueryParameter("path") ?: "/")
                val host = uri.getQueryParameter("host") ?: ""
                if (host.isNotEmpty()) put("host", host)
            }
            else -> null
        }
    }

    private fun parseVmess(raw: String): Profile {
        val body = raw.removePrefix("vmess://").trim()
        val padded = body + "=".repeat((4 - body.length % 4) % 4)
        val json = JSONObject(String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8))
        val host = json.getString("add").trim().trim('[', ']')
        val port = json.optString("port", "443").toIntOrNull() ?: 0
        val uuid = json.getString("id").trim()
        require(isValidHost(host) && port in 1..65535 && uuid.isNotEmpty()) { "Некорректные параметры VMess" }
        val name = json.optString("ps").ifBlank { "$host:$port" }
        val alterId = (json.optString("aid", "0").toIntOrNull() ?: 0).coerceIn(0, 65535)
        val out = JSONObject()
            .put("type", "vmess")
            .put("server", host)
            .put("server_port", port)
            .put("uuid", uuid)
            .put("security", json.optString("scy", "auto").ifBlank { "auto" })
            .put("alter_id", alterId)
        if (json.optString("tls").equals("tls", true)) {
            val tls = JSONObject().put("enabled", true).put("server_name", json.optString("sni").ifBlank { host })
            val fp = json.optString("fp").trim()
            if (fp.isNotEmpty()) tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
            val alpn = json.optString("alpn").trim()
            if (alpn.isNotEmpty()) {
                tls.put("alpn", JSONArray(alpn.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
            }
            out.put("tls", tls)
        }
        when (json.optString("net").lowercase()) {
            "ws", "websocket" -> {
                val tr = JSONObject().put("type", "ws").put("path", json.optString("path", "/").ifBlank { "/" })
                val h = json.optString("host")
                if (h.isNotEmpty()) tr.put("headers", JSONObject().put("Host", h))
                out.put("transport", tr)
            }
            "grpc" -> {
                val svc = json.optString("serviceName").ifBlank { json.optString("path") }
                out.put("transport", JSONObject().put("type", "grpc").put("service_name", svc))
            }
            "httpupgrade" -> {
                val tr = JSONObject().put("type", "httpupgrade").put("path", json.optString("path", "/").ifBlank { "/" })
                val h = json.optString("host")
                if (h.isNotEmpty()) tr.put("host", h)
                out.put("transport", tr)
            }
        }
        return Profile(name = name, originalName = name, type = "vmess", server = host, serverPort = port, outboundJson = out.toString())
    }

    private fun parseShadowsocks(raw: String): Profile {
        val withoutScheme = raw.removePrefix("ss://")
        val hashIdx = withoutScheme.indexOf('#')
        val name = if (hashIdx >= 0) {
            runCatching { URLDecoder.decode(withoutScheme.substring(hashIdx + 1), "UTF-8") }.getOrDefault("")
        } else ""
        val main = (if (hashIdx >= 0) withoutScheme.substring(0, hashIdx) else withoutScheme).substringBefore('?')
        val decoded = if (main.contains("@")) {
            val at = main.lastIndexOf('@')
            val left = main.substring(0, at)
            val right = main.substring(at + 1)
            val creds = if (left.contains(":")) left else {
                val p = left + "=".repeat((4 - left.length % 4) % 4)
                String(Base64.decode(p, Base64.URL_SAFE or Base64.DEFAULT), Charsets.UTF_8)
            }
            "$creds@$right"
        } else {
            val p = main + "=".repeat((4 - main.length % 4) % 4)
            String(Base64.decode(p, Base64.URL_SAFE or Base64.DEFAULT), Charsets.UTF_8)
        }
        val at = decoded.lastIndexOf('@')
        require(at > 0) { "Некорректная ссылка Shadowsocks" }
        val creds = decoded.substring(0, at).split(":", limit = 2)
        val method = creds.getOrElse(0) { "" }.trim()
        val password = creds.getOrElse(1) { "" }
        require(isValidSsMethod(method) && password.isNotEmpty()) { "Некорректный метод или пароль Shadowsocks" }
        val hostPort = decoded.substring(at + 1).trimEnd('/')
        val colon = hostPort.lastIndexOf(':')
        require(colon > 0) { "Некорректный адрес Shadowsocks" }
        val host = hostPort.substring(0, colon).trim().trim('[', ']')
        val port = hostPort.substring(colon + 1).toIntOrNull() ?: 0
        require(isValidHost(host) && port in 1..65535) { "Некорректный адрес или порт Shadowsocks" }
        val out = JSONObject()
            .put("type", "shadowsocks")
            .put("server", host)
            .put("server_port", port)
            .put("method", method)
            .put("password", password)
        val finalName = name.ifBlank { "$host:$port" }
        return Profile(name = finalName, originalName = finalName, type = "shadowsocks", server = host, serverPort = port, outboundJson = out.toString())
    }
}
