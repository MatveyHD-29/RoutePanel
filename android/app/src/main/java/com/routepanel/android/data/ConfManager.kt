package com.routepanel.android.data

import org.json.JSONArray
import org.json.JSONObject

object ConfManager {

    val DEFAULT_CONF = """
        [General]
        use-local-host-item-for-proxy = false
        ipv6 = false

        [Rule]
        IP-CIDR,192.168.0.0/16,DIRECT,no-resolve
        IP-CIDR,10.0.0.0/8,DIRECT,no-resolve
        IP-CIDR,172.16.0.0/12,DIRECT,no-resolve
        IP-CIDR,127.0.0.0/8,DIRECT,no-resolve
        FINAL,PROXY
    """.trimIndent() + "\n"

    data class ParsedConf(
        val groups: List<RuleGroup>,
        val ungrouped: List<RuleEntry>,
        val finalPolicy: String
    )

    fun parse(text: String): ParsedConf {
        val groups = mutableListOf<RuleGroup>()
        val ungrouped = mutableListOf<RuleEntry>()
        var finalPolicy = "PROXY"
        var section = ""
        var currentGroup: RuleGroup? = null
        var currentRules = mutableListOf<RuleEntry>()

        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                if (currentGroup != null) {
                    groups.add(currentGroup.copy(rules = currentRules.toList()))
                    currentGroup = null
                    currentRules = mutableListOf()
                }
                section = line.substring(1, line.length - 1).trim().lowercase()
                continue
            }
            if (section != "rule") continue

            if (line.startsWith("# @group ")) {
                if (currentGroup != null) {
                    groups.add(currentGroup.copy(rules = currentRules.toList()))
                }
                val parts = line.removePrefix("# @group ").split("|").map { it.trim() }
                val gName = parts.getOrElse(0) { "Группа" }
                val gPolicy = parts.getOrElse(1) { "DIRECT" }
                var gEnabled = true
                var gIcon = autoIconForName(gName)
                for (p in parts.drop(2)) {
                    when {
                        p.startsWith("enabled=", true) -> gEnabled = p.substringAfter("=").equals("true", true)
                        p.startsWith("icon=", true) -> gIcon = p.substringAfter("=").lowercase().ifBlank { gIcon }
                    }
                }
                currentGroup = RuleGroup(name = gName, policy = gPolicy, enabled = gEnabled, icon = gIcon)
                currentRules = mutableListOf()
                continue
            }
            if (line.equals("# @endgroup", true)) {
                if (currentGroup != null) {
                    groups.add(currentGroup.copy(rules = currentRules.toList()))
                    currentGroup = null
                    currentRules = mutableListOf()
                }
                continue
            }

            if (currentGroup != null) {
                val ruleText = if (!currentGroup.enabled && line.startsWith("#")) line.removePrefix("#").trim() else line
                parseRuleLine(ruleText)?.let { currentRules.add(it.copy(policy = currentGroup.policy)) }
            } else if (!line.startsWith("#") && !line.startsWith(";")) {
                parseRuleLine(line)?.let { entry ->
                    if (entry.kind == "FINAL" || entry.kind == "MATCH") {
                        finalPolicy = entry.policy
                    }
                    ungrouped.add(entry)
                }
            }
        }
        if (currentGroup != null) {
            groups.add(currentGroup.copy(rules = currentRules.toList()))
        }
        return ParsedConf(groups, ungrouped, finalPolicy)
    }

    fun autoIconForName(name: String): String {
        val low = name.lowercase()
        return when {
            low.contains("gemini") -> "gemini"
            low.contains("google") -> "google"
            low.contains("банк") || low.contains("bank") -> "bank"
            low.contains("видео") || low.contains("youtube") -> "video"
            else -> "globe"
        }
    }

    private fun parseRuleLine(raw: String): RuleEntry? {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.startsWith("#") || clean.startsWith(";")) return null
        val cols = clean.split(",").map { it.trim() }
        if (cols.size < 2) return null
        val kind = cols[0].uppercase()
        if (kind == "FINAL" || kind == "MATCH") {
            return RuleEntry(kind = kind, value = "", policy = cols[1])
        }
        if (cols.size < 3) return null
        val extra = if (cols.size > 3) cols.drop(3).joinToString(",") else ""
        return RuleEntry(kind = kind, value = cols[1], policy = cols[2], extra = extra)
    }

    fun saveGroup(text: String, originalName: String, group: RuleGroup): String {
        val parsed = parse(text)
        val nextGroups = parsed.groups.toMutableList()
        val idx = nextGroups.indexOfFirst { it.name.equals(originalName.ifBlank { group.name }, true) }
        val normalized = group.copy(
            rules = group.rules.distinctBy { "${it.kind}|${it.value.lowercase()}|${it.extra.lowercase()}" }
                .map { it.copy(policy = group.policy) }
        )
        if (idx >= 0) nextGroups[idx] = normalized else nextGroups.add(0, normalized)
        return rebuildConf(text, nextGroups, parsed.ungrouped)
    }

    fun deleteGroup(text: String, name: String): String {
        val parsed = parse(text)
        return rebuildConf(text, parsed.groups.filterNot { it.name.equals(name, true) }, parsed.ungrouped)
    }

    fun toggleGroup(text: String, name: String, enabled: Boolean): String {
        val parsed = parse(text)
        val updated = parsed.groups.map { if (it.name.equals(name, true)) it.copy(enabled = enabled) else it }
        return rebuildConf(text, updated, parsed.ungrouped)
    }

    fun addRulesToGroup(text: String, groupName: String, policy: String, icon: String, entries: List<RuleEntry>): String {
        val parsed = parse(text)
        val existing = parsed.groups.find { it.name.equals(groupName, true) }
        val target = existing?.copy(rules = existing.rules + entries)
            ?: RuleGroup(name = groupName, policy = policy, enabled = true, icon = icon, rules = entries)
        return saveGroup(text, existing?.name ?: "", target)
    }

    private fun rebuildConf(originalText: String, groups: List<RuleGroup>, ungrouped: List<RuleEntry>): String {
        val headerLines = mutableListOf<String>()
        var inRule = false
        for (line in originalText.lines()) {
            val t = line.trim()
            if (t.startsWith("[") && t.endsWith("]")) {
                inRule = t.equals("[Rule]", true)
                if (!inRule) headerLines.add(line)
            } else if (!inRule) {
                headerLines.add(line)
            }
        }
        val sb = StringBuilder()
        val pre = headerLines.joinToString("\n").trim()
        if (pre.isNotEmpty()) sb.append(pre).append("\n\n") else sb.append("[General]\nuse-local-host-item-for-proxy = false\nipv6 = false\n\n")
        sb.append("[Rule]\n")
        for (g in groups) {
            sb.append("# @group ${g.name} | ${g.policy} | enabled=${g.enabled} | icon=${g.icon}\n")
            for (r in g.rules) {
                val line = r.copy(policy = g.policy).formatLine()
                sb.append(if (g.enabled) "$line\n" else "# $line\n")
            }
            sb.append("# @endgroup\n")
        }
        for (r in ungrouped) {
            sb.append(r.formatLine()).append("\n")
        }
        if (ungrouped.none { it.kind == "FINAL" || it.kind == "MATCH" }) {
            sb.append("FINAL,PROXY\n")
        }
        return sb.toString()
    }

    /**
     * Compiles RoutePanel state into a fast sing-box 1.14.9 JSON config
     * with O(1) compacted domain/IP rules and local Clash API.
     */
    fun compileSingBoxConfig(
        state: AppState,
        proxyPort: Int,
        apiPort: Int,
        apiSecret: String,
        cacheDbPath: String
    ): JSONObject {
        val outbounds = JSONArray()
        val endpoints = JSONArray()
        outbounds.put(JSONObject().put("type", "direct").put("tag", "direct"))

        val tagByName = mutableMapOf(
            "DIRECT" to "direct",
            "REJECT" to "reject",
            "REJECT-DROP" to "reject",
            "PROXY" to "proxy"
        )
        val allNodeTags = mutableListOf<String>()
        var activeNodeTag = ""

        for (p in state.profiles) {
            val tag = "node-${p.id}"
            val ob = runCatching { JSONObject(p.outboundJson) }.getOrNull() ?: continue
            if (ob.optString("type").equals("wireguard", ignoreCase = true)) {
                val peer = JSONObject()
                    .put("address", ob.optString("server"))
                    .put("port", ob.optInt("server_port", 51820))
                    .put("public_key", ob.optString("peer_public_key"))
                    .put("allowed_ips", JSONArray().put("0.0.0.0/0").put("::/0"))
                if (ob.has("pre_shared_key") && ob.optString("pre_shared_key").isNotEmpty()) {
                    peer.put("pre_shared_key", ob.optString("pre_shared_key"))
                }
                if (ob.has("reserved")) peer.put("reserved", ob.get("reserved"))
                val ep = JSONObject()
                    .put("type", "wireguard")
                    .put("tag", tag)
                    .put("address", ob.opt("address") ?: JSONArray())
                    .put("private_key", ob.optString("private_key"))
                    .put("peers", JSONArray().put(peer))
                if (ob.has("mtu")) ep.put("mtu", ob.optInt("mtu", 1280))
                endpoints.put(ep)
            } else {
                ob.put("tag", tag)
                // Mobile LTE/5G networks often drop TCP Fast Open SYN+data packets;
                // disable mux to prevent head-of-line blocking on parallel video streams (TikTok/YouTube)
                ob.remove("tcp_fast_open")
                ob.remove("multiplex")
                if (ob.optString("type") in setOf("http", "socks", "vless", "vmess", "trojan", "shadowsocks", "anytls", "naive")) {
                    if (!ob.has("connect_timeout")) ob.put("connect_timeout", "15s")
                    if (!ob.has("tcp_keep_alive")) ob.put("tcp_keep_alive", "30s")
                    if (!ob.has("tcp_keep_alive_interval")) ob.put("tcp_keep_alive_interval", "15s")
                }
                outbounds.put(ob)
            }
            allNodeTags.add(tag)
            tagByName[p.id] = tag
            tagByName.putIfAbsent(p.name, tag)
            if (activeNodeTag.isEmpty() || p.id == state.activeProfileId) {
                activeNodeTag = tag
            }
        }

        if (allNodeTags.isNotEmpty()) {
            outbounds.put(
                JSONObject()
                    .put("type", "selector")
                    .put("tag", "proxy")
                    .put("outbounds", JSONArray(allNodeTags))
                    .put("default", activeNodeTag)
            )
        }

        val activeProfile = state.profiles.find { it.id == state.activeProfileId } ?: state.profiles.firstOrNull()
        val activeIsHttp = activeProfile?.type.equals("http", ignoreCase = true)
        val useRemoteDns = state.mode != "direct" && activeNodeTag.isNotEmpty()

        val dnsServers = JSONArray()
            .put(secureDirectDnsServer(state.secureDns, "dns-direct"))
        if (useRemoteDns) {
            dnsServers.put(secureRemoteDnsServer(state.secureDns, "dns-remote"))
        }
        val dns = JSONObject()
            .put("servers", dnsServers)
            .put("final", if (useRemoteDns) "dns-remote" else "dns-direct")
            .put("strategy", "ipv4_only")

        val inbounds = JSONArray().put(
            JSONObject()
                .put("type", "mixed")
                .put("tag", "mixed-in")
                .put("listen", "127.0.0.1")
                .put("listen_port", proxyPort)
        )

        val rawRules = mutableListOf<JSONObject>()
        rawRules.add(
            JSONObject()
                .put("action", "sniff")
                .put("sniffer", JSONArray().put("http").put("tls").put("dns").put("quic"))
                .put("timeout", "200ms")
        )
        rawRules.add(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
        rawRules.add(JSONObject().put("ip_is_private", true).put("action", "route").put("outbound", "direct"))
        rawRules.add(JSONObject().put("ip_version", 6).put("action", "reject"))
        if (useRemoteDns) {
            // Reject QUIC (UDP:443 + sniffed quic) immediately so TikTok/YouTube/Chrome fall back
            // to stable TCP/HTTP2 through proxy without UDP drops or "unstable connection" stalls
            rawRules.add(JSONObject().put("network", "udp").put("port", 443).put("action", "reject"))
            rawRules.add(JSONObject().put("protocol", "quic").put("action", "reject"))
            if (activeIsHttp) {
                rawRules.add(JSONObject().put("network", "udp").put("action", "reject"))
            }
        }

        var finalOutbound = when (state.mode) {
            "direct" -> "direct"
            "proxy" -> if (activeNodeTag.isNotEmpty()) "proxy" else "direct"
            else -> if (activeNodeTag.isNotEmpty()) "proxy" else "direct"
        }

        val directDomains = mutableListOf<String>()
        val directSuffixes = mutableListOf<String>()
        val directKeywords = mutableListOf<String>()

        if (state.mode == "rules") {
            val parsed = parse(state.confText)
            val activeEntries = mutableListOf<RuleEntry>()
            for (g in parsed.groups) {
                if (g.enabled) activeEntries.addAll(g.rules.map { it.copy(policy = g.policy) })
            }
            activeEntries.addAll(parsed.ungrouped)

            for (entry in activeEntries) {
                val targetTag = tagByName[entry.policy]
                    ?: tagByName[entry.policy.uppercase()]
                    ?: if (activeNodeTag.isNotEmpty()) "proxy" else "direct"

                if (entry.kind == "FINAL" || entry.kind == "MATCH") {
                    finalOutbound = if (targetTag == "reject") "direct" else targetTag
                    break
                }
                if (targetTag == "direct") {
                    when (entry.kind) {
                        "DOMAIN" -> directDomains.add(entry.value.lowercase())
                        "DOMAIN-SUFFIX" -> directSuffixes.add(entry.value.lowercase().trimStart('.'))
                        "DOMAIN-KEYWORD" -> directKeywords.add(entry.value.lowercase())
                    }
                }
                val ruleObj = buildSingBoxRule(entry, targetTag) ?: continue
                rawRules.add(ruleObj)
            }
        }

        if (useRemoteDns && (directDomains.isNotEmpty() || directSuffixes.isNotEmpty() || directKeywords.isNotEmpty())) {
            val dnsRules = JSONArray()
            if (directDomains.isNotEmpty()) {
                dnsRules.put(JSONObject().put("domain", JSONArray(directDomains)).put("action", "route").put("server", "dns-direct"))
            }
            if (directSuffixes.isNotEmpty()) {
                dnsRules.put(JSONObject().put("domain_suffix", JSONArray(directSuffixes)).put("action", "route").put("server", "dns-direct"))
            }
            if (directKeywords.isNotEmpty()) {
                dnsRules.put(JSONObject().put("domain_keyword", JSONArray(directKeywords)).put("action", "route").put("server", "dns-direct"))
            }
            dns.put("rules", dnsRules)
        }

        val compacted = compactRules(rawRules)
        val route = JSONObject()
            .put("default_domain_resolver", "dns-direct")
            .put("final", finalOutbound)
            .put("rules", JSONArray(compacted))

        val experimental = JSONObject()
            .put("clash_api", JSONObject().put("external_controller", "127.0.0.1:$apiPort").put("secret", apiSecret))
            .put("cache_file", JSONObject().put("enabled", true).put("path", cacheDbPath))

        val root = JSONObject()
            .put("log", JSONObject().put("level", "warn").put("timestamp", true))
            .put("dns", dns)
            .put("inbounds", inbounds)
            .put("outbounds", outbounds)
            .put("route", route)
            .put("experimental", experimental)
        if (endpoints.length() > 0) root.put("endpoints", endpoints)
        return root
    }

    private fun secureDirectDnsServer(preset: String, tag: String): JSONObject = when (preset) {
        "cloudflare-doh" -> JSONObject().put("type", "https").put("tag", tag).put("server", "1.1.1.1")
        "google-doh" -> JSONObject().put("type", "https").put("tag", tag).put("server", "8.8.8.8")
        "quad9-doh" -> JSONObject().put("type", "https").put("tag", tag).put("server", "9.9.9.9")
        "adguard-doh" -> JSONObject().put("type", "https").put("tag", tag).put("server", "94.140.14.14")
        "cloudflare-dot" -> JSONObject().put("type", "tls").put("tag", tag).put("server", "1.1.1.1")
        "google-dot" -> JSONObject().put("type", "tls").put("tag", tag).put("server", "8.8.8.8")
        "udp" -> JSONObject().put("type", "udp").put("tag", tag).put("server", "8.8.8.8")
        else -> JSONObject().put("type", "https").put("tag", tag).put("server", "8.8.8.8")
    }

    private fun secureRemoteDnsServer(preset: String, tag: String): JSONObject = when (preset) {
        "google-doh" -> JSONObject().put("type", "https").put("tag", tag).put("server", "8.8.8.8").put("detour", "proxy")
        "quad9-doh" -> JSONObject().put("type", "https").put("tag", tag).put("server", "9.9.9.9").put("detour", "proxy")
        "adguard-doh" -> JSONObject().put("type", "https").put("tag", tag).put("server", "94.140.14.14").put("detour", "proxy")
        "cloudflare-dot" -> JSONObject().put("type", "tls").put("tag", tag).put("server", "1.1.1.1").put("detour", "proxy")
        "google-dot" -> JSONObject().put("type", "tls").put("tag", tag).put("server", "8.8.8.8").put("detour", "proxy")
        else -> JSONObject().put("type", "https").put("tag", tag).put("server", "1.1.1.1").put("detour", "proxy")
    }

    private fun buildSingBoxRule(entry: RuleEntry, tag: String): JSONObject? {
        val obj = JSONObject()
        when (entry.kind) {
            "DOMAIN" -> obj.put("domain", JSONArray().put(entry.value.lowercase()))
            "DOMAIN-SUFFIX" -> obj.put("domain_suffix", JSONArray().put(entry.value.lowercase().trimStart('.')))
            "DOMAIN-KEYWORD" -> obj.put("domain_keyword", JSONArray().put(entry.value.lowercase()))
            "DOMAIN-REGEX" -> obj.put("domain_regex", JSONArray().put(entry.value))
            "IP-CIDR", "IP-CIDR6" -> obj.put("ip_cidr", JSONArray().put(entry.value))
            else -> return null
        }
        if (tag == "reject") {
            obj.put("action", "reject")
        } else {
            obj.put("action", "route").put("outbound", tag)
        }
        return obj
    }

    private val mergeableKeys = setOf("domain", "domain_suffix", "domain_keyword", "domain_regex", "ip_cidr")

    private fun compactRules(rules: List<JSONObject>): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        for (cur in rules) {
            val prev = out.lastOrNull()
            if (prev != null && canMerge(prev, cur)) {
                val key = singleKey(cur)!!
                val arr = prev.getJSONArray(key)
                val curArr = cur.getJSONArray(key)
                for (i in 0 until curArr.length()) arr.put(curArr.get(i))
            } else {
                out.add(cur)
            }
        }
        return out
    }

    private fun singleKey(o: JSONObject): String? {
        val act = o.optString("action")
        if (act != "route" && act != "reject") return null
        var found: String? = null
        val it = o.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (k == "action" || k == "outbound") continue
            if (k !in mergeableKeys || found != null) return null
            found = k
        }
        return found
    }

    private fun canMerge(a: JSONObject, b: JSONObject): Boolean {
        val ka = singleKey(a) ?: return false
        val kb = singleKey(b) ?: return false
        return ka == kb && a.optString("action") == b.optString("action") && a.optString("outbound") == b.optString("outbound")
    }
}
