package com.routepanel.android.data

import java.util.UUID

data class Profile(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(16),
    val name: String,
    val originalName: String = "",
    val customName: Boolean = false,
    val source: String = "",
    val type: String,
    val server: String,
    val serverPort: Int,
    val outboundJson: String
) {
    val shortProto: String
        get() = when (type.lowercase()) {
            "socks" -> "SOCKS5"
            "hysteria2" -> "HY2"
            "wireguard" -> "WG"
            "shadowsocks" -> "SS"
            else -> type.uppercase()
        }
}

data class Subscription(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(16),
    val name: String,
    val url: String,
    val updated: String = "",
    val usage: String = ""
)

data class RuleEntry(
    val kind: String,
    val value: String,
    val policy: String,
    val extra: String = ""
) {
    fun formatLine(): String {
        val k = kind.trim().uppercase()
        val v = value.trim()
        val p = policy.trim()
        val e = extra.trim()
        if (k == "FINAL" || k == "MATCH") return "$k,$p"
        return if (e.isNotEmpty()) "$k,$v,$p,$e" else "$k,$v,$p"
    }
}

data class RuleGroup(
    val name: String,
    val policy: String,
    val enabled: Boolean = true,
    val icon: String = "globe",
    val rules: List<RuleEntry> = emptyList()
)

data class RecordedHost(
    val host: String,
    val lastRoute: String,
    val hits: Int
)

data class RecordedDomainGroup(
    val baseDomain: String,
    val lastRoute: String,
    val hits: Int,
    val hosts: List<RecordedHost>
)

data class AppState(
    val profiles: List<Profile> = emptyList(),
    val subscriptions: List<Subscription> = emptyList(),
    val activeProfileId: String = "",
    val mode: String = "rules", // "rules" | "proxy" | "direct"
    val theme: String = "dark", // "dark" | "light"
    val appIcon: String = "dark", // "dark" | "light" | "blue" | "metal"
    val speedUnit: String = "bytes", // "bytes" | "bits"
    val secureDns: String = "auto", // "auto" | "cloudflare-doh" | "google-doh" | "quad9-doh" | "adguard-doh" | "cloudflare-dot" | "google-dot" | "udp"
    val pingMode: String = "tcp", // "tcp" (1-RTT TCPing, default) | "urltest" (warm HTTP 204 unified-delay)
    val subUpdateHours: Int = 0,
    val appFilterMode: String = "all", // "all" | "bypass" | "only"
    val selectedApps: List<String> = emptyList(),
    val confName: String = "routepanel.conf",
    val confText: String = ConfManager.DEFAULT_CONF
)

data class RuntimeState(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val startedAtMs: Long = 0L,
    val downBytes: Long = 0L,
    val upBytes: Long = 0L,
    val downMbps: Double = 0.0,
    val upMbps: Double = 0.0,
    val error: String = "",
    val logs: List<String> = emptyList(),
    val recordedDomains: List<RecordedDomainGroup> = emptyList(),
    val recordingDomains: Boolean = false
)
