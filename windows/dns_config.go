package main

import (
	"fmt"
	"slices"
	"sort"
	"strings"
)

var editableDNSKeys = []string{"dns-server", "fallback-dns-server", "dns-direct-system", "ipv6", "prefer-ipv6"}

func (app *application) saveDNS(name string, values map[string]string) error {
	doc := app.configDocument(name)
	if doc == nil {
		return fmt.Errorf("файл конфигурации не найден")
	}
	for key, value := range values {
		if !slices.Contains(editableDNSKeys, key) || strings.ContainsAny(value, "\r\n") {
			return fmt.Errorf("некорректный параметр DNS")
		}
		value = strings.TrimSpace(value)
		values[key] = value
		if value == "" {
			continue
		}
		if key == "dns-server" || key == "fallback-dns-server" {
			for _, address := range splitOptions(value) {
				if strings.EqualFold(address, "system") {
					continue
				}
				if _, err := dnsServer(address, "check"); err != nil {
					return fmt.Errorf("%s: %w", key, err)
				}
			}
		} else if value != "true" && value != "false" {
			return fmt.Errorf("некорректное значение %s", key)
		}
	}
	return app.saveDocumentText(doc, updateDNSText(doc.Text, values))
}

func updateDNSText(text string, values map[string]string) string {
	lines := strings.Split(strings.TrimPrefix(text, "\uFEFF"), "\n")
	newline := ""
	if strings.Contains(text, "\r\n") {
		newline = "\r"
	}
	var result []string
	generalStart := -1
	section := ""
	included := make(map[string]bool)
	for _, line := range lines {
		clean := strings.TrimSpace(line)
		if strings.HasPrefix(clean, "[") && strings.HasSuffix(clean, "]") {
			section = strings.ToLower(strings.TrimSpace(clean[1 : len(clean)-1]))
			if section == "general" && generalStart == -1 {
				generalStart = len(result) + 1
			}
		}
		if section == "general" {
			key, value, ok := keyValue(clean)
			key = strings.ToLower(key)
			if updated, editing := values[key]; ok && editing {
				if updated != "" && !included[key] {
					if updated != value {
						ending := line[len(strings.TrimSuffix(line, "\r")):]
						line = key + " = " + updated + ending
					}
					result = append(result, line)
				}
				included[key] = true
				continue
			}
		}
		result = append(result, line)
	}
	var additions []string
	for _, key := range editableDNSKeys {
		if !included[key] && values[key] != "" {
			additions = append(additions, key+" = "+values[key]+newline)
		}
	}
	if len(additions) > 0 {
		if generalStart == -1 {
			additions = append([]string{"[General]" + newline}, additions...)
			generalStart = 0
		} else if generalStart == len(result) {
			result[generalStart-1] += newline
			result = append(result, "")
		}
		result = slices.Insert(result, generalStart, additions...)
	}
	edited := strings.Join(result, "\n")
	if strings.HasPrefix(text, "\uFEFF") {
		edited = "\uFEFF" + edited
	}
	return edited
}

// DNS rules are used for captured queries and explicit route resolution.
// Outbound server names use the separate system resolver to bootstrap DoH/DoT.
func compileDNS(general map[string]string, hostLines []configLine, result *compiled, defaultStrategy string) (object, string, bool) {
	servers := []object{{"type": "local", "tag": "local"}}
	dns := object{"servers": servers, "final": "local", "independent_cache": true}
	var rules []object
	hosts, issues := compileHosts(hostLines)
	result.RouteIssues = append(result.RouteIssues, issues...)
	if len(hosts) > 0 {
		servers = append(servers, object{"type": "hosts", "tag": "config-hosts", "predefined": hosts})
		names := make([]string, 0, len(hosts))
		for name := range hosts {
			names = append(names, name)
		}
		sort.Strings(names)
		rules = append(rules, object{"domain": names, "action": "route", "server": "config-hosts"})
	}

	var upstreams []string
	seen := map[string]bool{}
	for _, key := range []string{"dns-server", "fallback-dns-server"} {
		value := general[key]
		if value == "" {
			if key == "dns-server" {
				upstreams = append(upstreams, "local")
				seen["system"] = true
			}
			continue
		}
		for _, address := range splitOptions(value) {
			if strings.EqualFold(address, "system") {
				address = "system"
			}
			if seen[address] {
				continue
			}
			seen[address] = true
			if address == "system" {
				upstreams = append(upstreams, "local")
				continue
			}
			tag := fmt.Sprintf("dns-%d", len(servers))
			server, err := dnsServer(address, tag)
			if err != nil {
				result.RouteIssues = append(result.RouteIssues, fmt.Sprintf("[General] %s: %v", key, err))
				continue
			}
			servers = append(servers, server)
			upstreams = append(upstreams, tag)
		}
	}

	primary := "local"
	if len(upstreams) > 0 {
		primary = upstreams[0]
		dns["final"] = upstreams[len(upstreams)-1]
		for _, tag := range upstreams[:len(upstreams)-1] {
			rules = append(rules,
				object{"action": "evaluate", "server": tag, "timeout": "2500ms"},
				object{"match_response": true, "response_rcode": "NOERROR", "action": "respond"},
				object{"match_response": true, "response_rcode": "NXDOMAIN", "action": "respond"},
			)
		}
	}
	dns["servers"] = servers
	if len(rules) > 0 {
		dns["rules"] = rules
	}
	switch {
	case strings.EqualFold(general["ipv6"], "false"):
		dns["strategy"] = "ipv4_only"
	case strings.EqualFold(general["prefer-ipv6"], "true"):
		dns["strategy"] = "prefer_ipv6"
	case defaultStrategy != "":
		dns["strategy"] = defaultStrategy
	default:
		dns["strategy"] = "prefer_ipv4"
	}
	return dns, primary, len(hosts) > 0 || len(upstreams) > 1 || primary != "local" || general["dns-server"] != ""
}

// Keep the hostname in TUN connections for rules that delegate resolution to the proxy.
// Normal DNS lookups and all other routes keep their real address responses.
func useRemoteTUNNames(dns object, routes []object, ipv6 bool) {
	var domains []object
	for _, route := range routes {
		if route["action"] != "route" || route["outbound"] == "direct" {
			continue
		}
		for _, field := range []string{"domain", "domain_suffix", "domain_keyword", "domain_regex"} {
			if values, ok := route[field]; ok {
				domains = append(domains, object{field: values})
			}
		}
	}
	if len(domains) == 0 {
		return
	}
	addressDNS := object{"type": "fakeip", "tag": "tun-proxy-domains", "inet4_range": "198.18.0.0/15"}
	types := []string{"A"}
	if ipv6 {
		addressDNS["inet6_range"] = "2001:2::/48"
		types = append(types, "AAAA")
	}
	dns["servers"] = append(dns["servers"].([]object), addressDNS)
	preserveName := object{
		"type": "logical", "mode": "and", "action": "route", "server": "tun-proxy-domains", "rewrite_ttl": 1,
		"rules": []object{
			{"inbound": []string{"tun-in"}, "query_type": types},
			{"type": "logical", "mode": "or", "rules": domains},
		},
	}
	previous, _ := dns["rules"].([]object)
	dns["rules"] = append([]object{preserveName}, previous...)
}
