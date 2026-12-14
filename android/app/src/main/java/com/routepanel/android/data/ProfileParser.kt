package com.routepanel.android.data

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

object ProfileParser {

    fun parseMany(raw: String): Pair<List<Profile>, Int> {
        val text = maybeDecodeBase64(raw.trim())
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

    private fun maybeDecodeBase64(input: String): String {
        if (input.contains("://")) return input
        val compact = input.replace("\\s+".toRegex(), "")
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
        val defaultPort = when (scheme) {
            "http" -> 80
            "https", "vless", "trojan", "hysteria2", "hy2", "naive", "naive+https", "naive+quic" -> 443
            "socks", "socks5" -> 1080
            "wg", "wireguard" -> 51820
            else -> 443
        }
        val port = if (uri.port > 0) uri.port else defaultPort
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
                out.put("tcp_fast_open", true)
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
                out.put("tcp_fast_open", true)
                out.put("connect_timeout", "5s")
            }
            "vless" -> {
                type = "vless"
                out.put("type", "vless")
                out.put("uuid", user)
                val flow = uri.getQueryParameter("flow") ?: ""
                if (flow.isNotEmpty()) out.put("flow", flow)
                val sec = (uri.getQueryParameter("security") ?: "").lowercase()
                if (sec == "tls" || sec == "reality") {
                    out.put("tls", buildTls(uri, host, sec == "tls", isReality = sec == "reality"))
                }
                buildTransport(uri)?.let { out.put("transport", it) }
            }
            "trojan" -> {
                type = "trojan"
                out.put("type", "trojan")
                out.put("password", user)
                out.put("tls", buildTls(uri, host, true))
                buildTransport(uri)?.let { out.put("transport", it) }
            }
            "hysteria2", "hy2" -> {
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
        val host = json.getString("add")
        val port = json.optString("port", "443").toIntOrNull() ?: 443
        val name = json.optString("ps").ifBlank { "$host:$port" }
        val out = JSONObject()
            .put("type", "vmess")
            .put("server", host)
            .put("server_port", port)
            .put("uuid", json.getString("id"))
            .put("security", json.optString("scy", "auto").ifBlank { "auto" })
            .put("alter_id", json.optString("aid", "0").toIntOrNull() ?: 0)
        if (json.optString("tls").equals("tls", true)) {
            out.put("tls", JSONObject().put("enabled", true).put("server_name", json.optString("sni").ifBlank { host }))
        }
        if (json.optString("net").equals("ws", true)) {
            val tr = JSONObject().put("type", "ws").put("path", json.optString("path", "/").ifBlank { "/" })
            val h = json.optString("host")
            if (h.isNotEmpty()) tr.put("headers", JSONObject().put("Host", h))
            out.put("transport", tr)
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
        val creds = decoded.substring(0, at).split(":", limit = 2)
        val hostPort = decoded.substring(at + 1)
        val colon = hostPort.lastIndexOf(':')
        val host = hostPort.substring(0, colon).trim('[', ']')
        val port = hostPort.substring(colon + 1).toInt()
        val out = JSONObject()
            .put("type", "shadowsocks")
            .put("server", host)
            .put("server_port", port)
            .put("method", creds[0])
            .put("password", creds.getOrElse(1) { "" })
        val finalName = name.ifBlank { "$host:$port" }
        return Profile(name = finalName, originalName = finalName, type = "shadowsocks", server = host, serverPort = port, outboundJson = out.toString())
    }
}
