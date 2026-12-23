package main

import (
	"context"
	"fmt"
	"net"
	"net/netip"
	"net/url"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"
)

type state struct {
	Profiles         []profile      `json:"profiles"`
	Subscriptions    []subscription `json:"subscriptions"`
	Documents        []document     `json:"documents"`
	Modules          []document     `json:"modules"`
	ActiveDoc        string         `json:"activeDoc"`
	ActiveProfile    string         `json:"activeProfile"`
	Mode             string         `json:"mode"`
	Capture          string         `json:"capture"`
	DebugLog         bool              `json:"debugLog,omitempty"`
	DisableHTTPProxy bool              `json:"disableHttpProxy,omitempty"`
	DNSStrategy      string            `json:"dnsStrategy,omitempty"`
	SecureDNS        string            `json:"secureDns,omitempty"`
	TUNStack         string            `json:"tunStack,omitempty"`
	TUNMTU           int               `json:"tunMtu,omitempty"`
	SelectedMembers  map[string]string `json:"selectedMembers,omitempty"`
	WindowWidth      int               `json:"windowWidth,omitempty"`
	WindowHeight     int               `json:"windowHeight,omitempty"`
	Theme            string            `json:"theme,omitempty"`
	AutoStart        bool              `json:"autoStart,omitempty"`
	SubUpdateHours         int               `json:"subUpdateHours,omitempty"`
	AppIcon                string            `json:"appIcon,omitempty"`
	DesktopShortcutCreated bool              `json:"desktopShortcutCreated,omitempty"`
}

type subscription struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	URL     string `json:"url"`
	Usage   string `json:"usage,omitempty"`
	Updated string `json:"updated,omitempty"`
}

type compiled struct {
	Config      object
	Sets        []object
	RouteIssues []string
	Warnings    []string
	Fallbacks   []fallbackGroup
	RouteLabels map[string]string
	HTTP        httpRules
	Groups      []proxyGroupView
}

type proxyGroupView struct {
	Tag        string   `json:"tag"`
	Name       string   `json:"name"`
	Kind       string   `json:"kind"`
	Members    []string `json:"members"`
	MemberTags []string `json:"memberTags"`
}

type fallbackGroup struct {
	Tag      string
	Members  []string
	URL      string
	Interval time.Duration
	Timeout  time.Duration
}

func compile(s state, port, apiPort int, secret string) compiled {
	result := compiled{RouteLabels: map[string]string{"direct": "Напрямую", "reject": "Блокировка", "proxy": "Выбранный сервер"}}
	outbounds := []object{{"type": "direct", "tag": "direct"}}
	var endpoints []object
	tags := map[string]string{"DIRECT": "direct", "REJECT": "reject", "REJECT-DROP": "reject", "PROXY": "proxy"}
	selected := ""
	selectedType := ""
	var allProfileTags []string
	for _, profile := range s.Profiles {
		tag := "node-" + profile.ID
		if profile.Outbound["type"] == "wireguard" {
			endpoints = append(endpoints, wireguardEndpoint(tag, profile.Outbound))
		} else {
			outbound := object{"tag": tag}
			for key, value := range profile.Outbound {
				outbound[key] = value
			}
			tuneOutbound(outbound)
			outbounds = append(outbounds, outbound)
		}
		allProfileTags = append(allProfileTags, tag)
		result.RouteLabels[tag] = profile.Name
		tags[profile.ID] = tag
		if _, exists := tags[profile.Name]; !exists {
			tags[profile.Name] = tag
		}
		if selected == "" || profile.ID == s.ActiveProfile {
			selected = tag
			selectedType, _ = profile.Outbound["type"].(string)
		}
	}
	var docs []document
	if s.Mode == "rules" {
		for _, module := range s.Modules {
			if module.Enabled {
				docs = append(docs, module)
			}
		}
		for _, doc := range s.Documents {
			if doc.Name == s.ActiveDoc && doc.Enabled {
				docs = append(docs, doc)
				break
			}
		}
	}
	var groupLines, routeLines, hostLines, rewriteLines []configLine
	general := make(map[string]string)
	for _, doc := range docs {
		unknown := make(map[string]bool)
		for _, line := range parseDocument(doc.Text) {
			switch line.Section {
			case "proxy":
				name, rhs, ok := keyValue(line.Text)
				outbound, err := confProxy(rhs)
				if !ok || name == "" || err != nil {
					result.Warnings = append(result.Warnings, fmt.Sprintf("%s, строка %d: формат сервера пока не поддерживается", doc.Name, line.Number))
					continue
				}
				if _, exists := tags[name]; exists {
					continue
				}
				tag := fmt.Sprintf("conf-node-%d", len(outbounds))
				tags[name], outbound["tag"] = tag, tag
				tuneOutbound(outbound)
				result.RouteLabels[tag] = name
				outbounds = append(outbounds, outbound)
				if selected == "" {
					selected = tag
					selectedType, _ = outbound["type"].(string)
				}
			case "proxy group":
				groupLines = append(groupLines, line)
			case "rule":
				routeLines = append(routeLines, line)
			case "host":
				hostLines = append(hostLines, line)
			case "url rewrite":
				rewriteLines = append(rewriteLines, line)
			case "general":
				key, value, ok := keyValue(line.Text)
				key = strings.ToLower(key)
				if _, exists := general[key]; ok && !exists {
					general[key] = value
				}
			default:
				if !unknown[line.Section] {
					unknown[line.Section] = true
					result.Warnings = append(result.Warnings, fmt.Sprintf("%s: секция [%s] сохранена без выполнения", doc.Name, line.Section))
				}
			}
		}
	}
	if selected == "" {
		delete(tags, "PROXY")
	} else {
		proxyMembers := allProfileTags
		if !slices.Contains(proxyMembers, selected) {
			proxyMembers = append([]string{selected}, proxyMembers...)
		}
		outbounds = append(outbounds, object{"type": "selector", "tag": "proxy", "outbounds": proxyMembers, "default": selected})
	}
	if s.Mode == "rules" {
		for key := range general {
			if !contains([]string{"dns-server", "fallback-dns-server", "dns-direct-system", "skip-proxy", "ipv6", "prefer-ipv6",
				"tun-excluded-routes", "use-local-host-item-for-proxy", "always-reject-url-rewrite"}, key) {
				result.Warnings = append(result.Warnings, "[General]: "+key+" сохранён без применения")
			}
		}
	}
	for _, line := range groupLines {
		name, _, ok := keyValue(line.Text)
		if _, exists := tags[name]; ok && !exists && name != "" {
			tags[name] = fmt.Sprintf("group-%d", len(tags))
			tags[strings.ToUpper(name)] = tags[name]
			result.RouteLabels[tags[name]] = name
		}
	}
	policy := func(name string) (string, bool) {
		tag, ok := tags[name]
		if !ok {
			tag, ok = tags[strings.ToUpper(name)]
		}
		return tag, ok
	}
	var groupIssues []string
	added := make(map[string]bool)
	for _, line := range groupLines {
		name, rhs, ok := keyValue(line.Text)
		groupTag := tags[name]
		if !ok || !strings.HasPrefix(groupTag, "group-") || added[groupTag] {
			continue
		}
		options := splitOptions(rhs)
		kind := strings.ToLower(options[0])
		switch kind {
		case "select", "fallback":
			kind = "selector"
		case "url-test":
			kind = "urltest"
		default:
			groupIssues = append(groupIssues, fmt.Sprintf("группа %s: тип %s пока не поддерживается", name, kind))
			continue
		}
		settings := object{"type": kind, "tag": groupTag}
		var members []string
		var memberNames []string
		var filter *regexp.Regexp
		useSubscriptions := false
		defaultMember := -1
		isFallback := strings.EqualFold(options[0], "fallback")
		fallback := fallbackGroup{Tag: groupTag, URL: "https://www.gstatic.com/generate_204", Interval: 5 * time.Minute, Timeout: 5 * time.Second}
		for _, option := range options[1:] {
			if key, val, setting := keyValue(option); setting {
				switch key {
				case "url":
					if _, err := safeRemoteURL(val); err != nil {
						groupIssues = append(groupIssues, fmt.Sprintf("группа %s: некорректная ссылка теста", name))
					} else if isFallback {
						fallback.URL = val
					} else if kind == "urltest" {
						settings["url"] = val
					}
				case "interval", "timeout":
					duration, err := strconv.Atoi(val)
					if err != nil || duration <= 0 || duration > 86400 {
						groupIssues = append(groupIssues, fmt.Sprintf("группа %s: некорректное время %s", name, key))
					} else if isFallback && key == "timeout" {
						fallback.Timeout = time.Duration(duration) * time.Second
					} else if isFallback {
						fallback.Interval = time.Duration(duration) * time.Second
					} else if kind == "urltest" && key == "interval" {
						settings["interval"] = val + "s"
					}
				case "policy-regex-filter":
					pattern, err := regexp.Compile(val)
					if err != nil {
						groupIssues = append(groupIssues, fmt.Sprintf("группа %s: некорректный фильтр", name))
						continue
					}
					filter = pattern
				case "use":
					if val != "true" && val != "false" {
						groupIssues = append(groupIssues, fmt.Sprintf("группа %s: некорректное значение use", name))
					}
					useSubscriptions = val == "true"
				case "select", "tolerance":
					number, err := strconv.Atoi(val)
					if err != nil || number < 0 || number > 65535 {
						groupIssues = append(groupIssues, fmt.Sprintf("группа %s: некорректное значение %s", name, key))
					} else if key == "select" {
						defaultMember = number
					} else if kind == "urltest" {
						settings["tolerance"] = number
					}
				default:
					groupIssues = append(groupIssues, fmt.Sprintf("группа %s: параметр %s пока не поддерживается", name, key))
				}
				continue
			}
			memberNames = append(memberNames, option)
		}
		hasNamedSubscription := false
		for _, option := range memberNames {
			sub := slices.IndexFunc(s.Subscriptions, func(sub subscription) bool { return sub.Name == option || sub.ID == option })
			if sub >= 0 && useSubscriptions {
				hasNamedSubscription = true
				for _, node := range s.Profiles {
					if node.Source == s.Subscriptions[sub].ID && (filter == nil || filter.MatchString(node.Name)) {
						members = append(members, "node-"+node.ID)
					}
				}
			} else if member, exists := policy(option); exists && member != groupTag && member != "reject" {
				members = append(members, member)
			} else {
				result.Warnings = append(result.Warnings, fmt.Sprintf("группа %s: пропущен недоступный участник %s", name, option))
			}
		}
		if !hasNamedSubscription && (useSubscriptions || filter != nil) {
			for _, node := range s.Profiles {
				if (!useSubscriptions || node.Source != "") && (filter == nil || filter.MatchString(node.Name)) {
					members = append(members, "node-"+node.ID)
				}
			}
		}
		seen := make(map[string]bool)
		members = slices.DeleteFunc(members, func(member string) bool {
			alreadySeen := seen[member]
			seen[member] = true
			return alreadySeen
		})
		if len(members) == 0 {
			if selected != "" {
				members = []string{selected}
				result.Warnings = append(result.Warnings, fmt.Sprintf("группа %s: нет участников, используется основной сервер", name))
			} else {
				members = []string{"direct"}
				result.Warnings = append(result.Warnings, fmt.Sprintf("группа %s: нет участников, используется DIRECT", name))
			}
		}
		settings["outbounds"] = members
		if kind == "selector" {
			if saved := s.SelectedMembers[name]; saved != "" && slices.Contains(members, saved) {
				settings["default"] = saved
			} else if defaultMember >= 0 && defaultMember < len(members) {
				settings["default"] = members[defaultMember]
			}
		}
		displayKind := "select"
		if isFallback {
			displayKind = "fallback"
		} else if kind == "urltest" {
			displayKind = "url-test"
		}
		view := proxyGroupView{Tag: groupTag, Name: name, Kind: displayKind, MemberTags: members}
		for _, member := range members {
			view.Members = append(view.Members, result.RouteLabels[member])
		}
		result.Groups = append(result.Groups, view)
		if isFallback && len(members) > 1 {
			fallback.Members = members
			result.Fallbacks = append(result.Fallbacks, fallback)
		}
		added[groupTag] = true
		outbounds = append(outbounds, settings)
	}
	selectedIsHTTP := strings.EqualFold(selectedType, "http")
	strategy := s.DNSStrategy
	if strategy == "" || selectedIsHTTP || s.Capture == "tun" {
		if strategy != "prefer_ipv6" || selectedIsHTTP {
			strategy = "ipv4_only"
		}
	}
	dns := object{
		"servers":  []object{secureDirectDNSServer(s.SecureDNS, "dns-direct")},
		"final":    "dns-direct",
		"strategy": strategy,
	}
	defaultResolver := "dns-direct"
	resolveWithRules := false
	if s.Mode == "rules" {
		var primaryDNS string
		dns, primaryDNS, resolveWithRules = compileDNS(general, hostLines, &result, strategy)
		if selectedIsHTTP || (s.Capture == "tun" && dns["strategy"] != "prefer_ipv6") {
			dns["strategy"] = "ipv4_only"
		}
		if s.Capture == "tun" || (s.SecureDNS != "udp" && general["dns-server"] == "") {
			// Replace unencrypted OS "local" resolver with encrypted IP-based DoH/DoT
			// to prevent TUN loops and ISP UDP:53 DNS leaks in both TUN and System Proxy modes.
			if servers, ok := dns["servers"].([]object); ok {
				for i := range servers {
					if servers[i]["tag"] == "local" && servers[i]["type"] == "local" {
						servers[i] = secureDirectDNSServer(s.SecureDNS, "local")
					}
				}
			}
		}
		if primaryDNS != "" && primaryDNS != "local" {
			defaultResolver = primaryDNS
		} else {
			defaultResolver = "local"
		}
		if strings.EqualFold(general["dns-direct-system"], "false") && primaryDNS != "" {
			outbounds[0]["domain_resolver"] = primaryDNS
		}
	}
	if (s.Mode == "proxy" || (s.Mode == "rules" && selected != "")) && selected != "" {
		servers, _ := dns["servers"].([]object)
		hasRemote := false
		for _, srv := range servers {
			if srv["tag"] == "dns-remote" {
				hasRemote = true
				break
			}
		}
		if !hasRemote {
			servers = append(servers, secureRemoteDNSServer(s.SecureDNS, "dns-remote"))
		}
		if s.Mode == "proxy" {
			servers = []object{
				secureRemoteDNSServer(s.SecureDNS, "dns-remote"),
				secureDirectDNSServer(s.SecureDNS, "dns-direct"),
			}
			dns["final"] = "dns-remote"
			defaultResolver = "dns-direct"
		} else if selectedIsHTTP || !resolveWithRules || general["dns-server"] == "" || strings.EqualFold(strings.TrimSpace(general["dns-server"]), "system") {
			dns["final"] = "dns-remote"
			// Strip direct UDP evaluate catch-all rules so proxied DNS goes through encrypted dns-remote.
			if existing, ok := dns["rules"].([]object); ok {
				var kept []object
				for _, r := range existing {
					if r["action"] == "evaluate" || r["action"] == "respond" {
						continue
					}
					kept = append(kept, r)
				}
				if len(kept) > 0 {
					dns["rules"] = kept
				} else {
					delete(dns, "rules")
				}
			}
			defaultResolver = "dns-direct"
			hasDirect := false
			for _, srv := range servers {
				if srv["tag"] == "dns-direct" {
					hasDirect = true
					break
				}
			}
			if !hasDirect {
				servers = append(servers, secureDirectDNSServer(s.SecureDNS, "dns-direct"))
			}
		}
		dns["servers"] = servers
	}
	inbounds := []object{{"type": "mixed", "tag": "mixed-in", "listen": "127.0.0.1", "listen_port": port}}
	route := object{"auto_detect_interface": s.Capture == "tun", "default_domain_resolver": defaultResolver, "final": "direct"}
	rules := []object{
		{"action": "sniff", "sniffer": []string{"http", "tls", "dns", "quic"}, "timeout": "200ms"},
		{"protocol": "dns", "action": "hijack-dns"},
	}
	if s.Capture == "tun" {
		rules = append(rules, object{
			"type":     "logical",
			"mode":     "and",
			"action":   "route",
			"outbound": "direct",
			"rules": []object{
				{"inbound": []string{"tun-in"}},
				{"ip_is_private": true},
				{"ip_cidr": []string{"198.18.0.0/15", "2001:2::/48"}, "invert": true},
			},
		})
	}
	if dns["strategy"] == "ipv4_only" && (s.Capture == "tun" || s.Mode != "direct") {
		rules = append(rules, object{"ip_version": 6, "action": "reject"})
	}
	if s.Mode != "direct" && selected != "" {
		rules = append(rules, object{"network": "udp", "port": 443, "action": "reject"})
		rules = append(rules, object{"protocol": "quic", "action": "reject"})
		if selectedIsHTTP {
			rules = append(rules, object{"network": "udp", "action": "reject"})
		}
	}
	if s.Capture == "tun" {
		addresses := []string{"172.31.252.1/30"}
		if dns["strategy"] != "ipv4_only" && !(general["ipv6"] == "false" && s.Mode == "rules") {
			addresses = append(addresses, "fdcb:672e:9ad1::1/126")
		}
		stack := s.TUNStack
		if !contains([]string{"mixed", "system", "gvisor"}, stack) {
			stack = "mixed"
		}
		mtu := s.TUNMTU
		if mtu < 1280 || mtu > 9000 {
			mtu = 1400
		}
		excludeSet := make(map[string]bool)
		var excludeRoutes []string
		addExclude := func(cidr string) {
			if cidr != "" && !excludeSet[cidr] {
				excludeSet[cidr] = true
				excludeRoutes = append(excludeRoutes, cidr)
			}
		}
		for _, cidr := range []string{"127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16"} {
			addExclude(cidr)
		}
		for _, p := range s.Profiles {
			host, _ := p.Outbound["server"].(string)
			host = strings.TrimSpace(host)
			if host == "" {
				continue
			}
			if addr, err := netip.ParseAddr(host); err == nil {
				if addr.Is4() {
					addExclude(addr.String() + "/32")
				}
				continue
			}
			// Dynamically exclude resolved IPv4 addresses of domain-based active proxy server
			// so traffic to the proxy itself never loops into TUN
			if "node-"+p.ID == selected {
				resolveCtx, cancel := context.WithTimeout(context.Background(), 1200*time.Millisecond)
				addrs, err := net.DefaultResolver.LookupNetIP(resolveCtx, "ip4", host)
				cancel()
				if err == nil {
					for _, a := range addrs {
						if a.Is4() {
							addExclude(a.String() + "/32")
						}
					}
				}
			}
		}
		if exclusions := general["tun-excluded-routes"]; exclusions != "" && s.Mode == "rules" {
			for _, value := range splitOptions(exclusions) {
				match, err := ruleMatch("IP-CIDR", value)
				if err != nil {
					result.RouteIssues = append(result.RouteIssues, "Некорректный адрес tun-excluded-routes")
					continue
				}
				for _, r := range match["ip_cidr"].([]string) {
					addExclude(r)
				}
			}
		}
		tun := object{
			"type":                  "tun",
			"tag":                   "tun-in",
			"address":               addresses,
			"mtu":                   mtu,
			"auto_route":            true,
			"strict_route":          true,
			"stack":                 stack,
			"route_exclude_address": excludeRoutes,
		}
		inbounds = append(inbounds, tun)
	}
	if s.Mode == "proxy" || s.Mode == "rules" && selected != "" {
		route["final"] = "proxy"
	}
	if s.Mode == "proxy" && selected == "" {
		result.RouteIssues = append(result.RouteIssues, "Выберите сервер для режима «Прокси»")
	}
	if s.Mode == "rules" {
		result.RouteIssues = append(result.RouteIssues, groupIssues...)
		if skip := general["skip-proxy"]; skip != "" {
			for _, value := range splitOptions(skip) {
				var match object
				switch {
				case strings.EqualFold(value, "localhost"):
					match = object{"domain": []string{"localhost"}}
				case strings.HasPrefix(value, "*."):
					match = object{"domain_suffix": []string{strings.TrimPrefix(value, "*")}}
				case net.ParseIP(value) != nil || strings.Contains(value, "/"):
					match, _ = ruleMatch("IP-CIDR", value)
				case !strings.Contains(value, "*"):
					match, _ = ruleMatch("DOMAIN", value)
				}
				if match == nil {
					result.RouteIssues = append(result.RouteIssues, "Неподдерживаемое исключение skip-proxy")
					continue
				}
				match["action"], match["outbound"] = "route", "direct"
				rules = append(rules, match)
			}
		}
		remoteNames := strings.EqualFold(general["use-local-host-item-for-proxy"], "false")
		dnsStrategy, _ := dns["strategy"].(string)
		configRules, sets, issues, ruleWarnings := compileRules(routeLines, policy, &result.HTTP, remoteNames, resolveWithRules, dnsStrategy)
		if dns["final"] == "dns-remote" {
			var directDomains, directSuffixes, directKeywords []string
			for _, r := range configRules {
				if r["action"] != "route" || r["outbound"] != "direct" {
					continue
				}
				if v, ok := r["domain"].([]string); ok {
					directDomains = append(directDomains, v...)
				}
				if v, ok := r["domain_suffix"].([]string); ok {
					directSuffixes = append(directSuffixes, v...)
				}
				if v, ok := r["domain_keyword"].([]string); ok {
					directKeywords = append(directKeywords, v...)
				}
			}
			directTarget := defaultResolver
			if directTarget == "" {
				directTarget = "dns-direct"
			}
			var extraDNS []object
			if len(directDomains) > 0 {
				extraDNS = append(extraDNS, object{"domain": directDomains, "action": "route", "server": directTarget})
			}
			if len(directSuffixes) > 0 {
				extraDNS = append(extraDNS, object{"domain_suffix": directSuffixes, "action": "route", "server": directTarget})
			}
			if len(directKeywords) > 0 {
				extraDNS = append(extraDNS, object{"domain_keyword": directKeywords, "action": "route", "server": directTarget})
			}
			if len(extraDNS) > 0 {
				existing, _ := dns["rules"].([]object)
				dns["rules"] = append(existing, extraDNS...)
			}
		}
		if s.Capture == "tun" && remoteNames {
			useRemoteTUNNames(dns, configRules, !strings.EqualFold(general["ipv6"], "false"))
		}
		rules = append(rules, configRules...)
		result.Sets = sets
		result.RouteIssues = append(result.RouteIssues, issues...)
		result.Warnings = append(result.Warnings, ruleWarnings...)
	}
	if !s.DisableHTTPProxy && s.Mode == "rules" {
		for _, line := range rewriteLines {
			if err := result.HTTP.addRewrite(line.Text); err != nil {
				result.RouteIssues = append(result.RouteIssues, fmt.Sprintf("URL Rewrite, строка %d: %s", line.Number, err))
			}
		}
	}
	if s.DisableHTTPProxy {
		result.HTTP = httpRules{}
	}
	if result.HTTP.enabled() {
		result.Warnings = append(result.Warnings,
			"Правила для заголовков и URL применяются к открытому HTTP через локальный прокси.")
	}
	if s.Mode != "rules" {
		nonWG := 0
		for _, p := range s.Profiles {
			if p.Outbound["type"] != "wireguard" {
				nonWG++
			}
		}
		outbounds = outbounds[:1+nonWG]
		if selected != "" && s.Mode == "proxy" {
			proxyMembers := allProfileTags
			if slices.Contains(proxyMembers, selected) {
				outbounds = append(outbounds, object{"type": "selector", "tag": "proxy", "outbounds": proxyMembers, "default": selected})
			}
			if route["final"] == "proxy" && outbounds[len(outbounds)-1]["tag"] != "proxy" {
				result.RouteIssues = append(result.RouteIssues, "Выберите сервер на главной")
			}
		}
	}
	if s.Capture == "tun" && rulesUseProcess(rules) {
		route["find_process"] = true
	}
	route["rules"] = rules
	logLevel := "warn"
	if s.DebugLog {
		logLevel = "debug"
	}
	result.Config = object{
		"log":          object{"level": logLevel, "timestamp": true},
		"dns":          dns,
		"inbounds":     inbounds,
		"outbounds":    outbounds,
		"route":        route,
		"experimental": object{"clash_api": object{"external_controller": fmt.Sprintf("127.0.0.1:%d", apiPort), "secret": secret}},
	}
	if len(endpoints) > 0 {
		result.Config["endpoints"] = endpoints
	}
	return result
}

func secureDirectDNSServer(preset, tag string) object {
	switch preset {
	case "cloudflare-doh":
		return object{"type": "https", "tag": tag, "server": "1.1.1.1"}
	case "google-doh":
		return object{"type": "https", "tag": tag, "server": "8.8.8.8"}
	case "quad9-doh":
		return object{"type": "https", "tag": tag, "server": "9.9.9.9"}
	case "adguard-doh":
		return object{"type": "https", "tag": tag, "server": "94.140.14.14"}
	case "cloudflare-dot":
		return object{"type": "tls", "tag": tag, "server": "1.1.1.1"}
	case "google-dot":
		return object{"type": "tls", "tag": tag, "server": "8.8.8.8"}
	case "udp":
		return object{"type": "udp", "tag": tag, "server": "8.8.8.8"}
	default: // "auto" or empty: encrypted Google DoH by IP (zero plaintext UDP:53)
		return object{"type": "https", "tag": tag, "server": "8.8.8.8"}
	}
}

func secureRemoteDNSServer(preset, tag string) object {
	switch preset {
	case "google-doh":
		return object{"type": "https", "tag": tag, "server": "8.8.8.8", "detour": "proxy"}
	case "quad9-doh":
		return object{"type": "https", "tag": tag, "server": "9.9.9.9", "detour": "proxy"}
	case "adguard-doh":
		return object{"type": "https", "tag": tag, "server": "94.140.14.14", "detour": "proxy"}
	case "cloudflare-dot":
		return object{"type": "tls", "tag": tag, "server": "1.1.1.1", "detour": "proxy"}
	case "google-dot":
		return object{"type": "tls", "tag": tag, "server": "8.8.8.8", "detour": "proxy"}
	default: // "auto", "cloudflare-doh", "udp": encrypted Cloudflare DoH over proxy
		return object{"type": "https", "tag": tag, "server": "1.1.1.1", "detour": "proxy"}
	}
}

func tuneOutbound(outbound object) {
	kind, _ := outbound["type"].(string)
	if !contains([]string{"http", "socks", "vless", "vmess", "trojan", "shadowsocks", "anytls", "naive"}, kind) {
		return
	}
	// Strip TCP Fast Open (often dropped by ISP/NAT/Windows) and multiplex (HoL-blocking on streams & incompatible with Vision)
	delete(outbound, "tcp_fast_open")
	delete(outbound, "multiplex")
	if _, exists := outbound["connect_timeout"]; !exists {
		outbound["connect_timeout"] = "15s"
	}
	if _, exists := outbound["tcp_keep_alive"]; !exists {
		outbound["tcp_keep_alive"] = "30s"
	}
	if _, exists := outbound["tcp_keep_alive_interval"]; !exists {
		outbound["tcp_keep_alive_interval"] = "15s"
	}
}

func wireguardEndpoint(tag string, src object) object {
	peer := object{
		"address":     src["server"],
		"port":        src["server_port"],
		"public_key":  src["peer_public_key"],
		"allowed_ips": []string{"0.0.0.0/0", "::/0"},
	}
	if psk, ok := src["pre_shared_key"]; ok && psk != "" {
		peer["pre_shared_key"] = psk
	}
	if res, ok := src["reserved"]; ok && res != nil {
		peer["reserved"] = res
	}
	ep := object{
		"type":        "wireguard",
		"tag":         tag,
		"address":     src["address"],
		"private_key": src["private_key"],
		"peers":       []object{peer},
	}
	if mtu, ok := src["mtu"]; ok && mtu != nil {
		ep["mtu"] = mtu
	}
	if detour, ok := src["detour"]; ok && detour != "" {
		ep["detour"] = detour
	}
	return ep
}

func rulesUseProcess(rules []object) bool {
	for _, r := range rules {
		if _, ok := r["process_name"]; ok {
			return true
		}
		if _, ok := r["process_path"]; ok {
			return true
		}
		if nested, ok := r["rules"].([]object); ok && rulesUseProcess(nested) {
			return true
		}
	}
	return false
}

func (c compiled) routeHTTPThrough(backend, agentPort int, secret string) {
	inbounds := c.Config["inbounds"].([]object)
	inbounds[0]["listen_port"] = backend
	if len(c.HTTP.agents) == 0 {
		return
	}
	users := make([]object, 0, len(c.HTTP.agents))
	for _, agent := range c.HTTP.agents {
		users = append(users, object{"username": agent.user, "password": secret})
	}
	c.Config["inbounds"] = append(inbounds, object{
		"type": "http", "tag": "http-agent-in", "listen": "127.0.0.1",
		"listen_port": agentPort, "users": users,
	})
}

func (c compiled) addHealthChecks(port int, secret string) {
	const inbound = "group-health"
	seen := map[string]bool{}
	var users, rules []object
	for _, group := range c.Fallbacks {
		for _, member := range group.Members {
			if seen[member] {
				continue
			}
			seen[member] = true
			users = append(users, object{"username": member, "password": secret})
			rules = append(rules, object{"inbound": []string{inbound}, "auth_user": []string{member}, "action": "route", "outbound": member})
		}
	}
	c.Config["inbounds"] = append(c.Config["inbounds"].([]object), object{
		"type": "http", "tag": inbound, "listen": "127.0.0.1", "listen_port": port, "users": users,
	})
	route := c.Config["route"].(object)
	route["rules"] = append(rules, route["rules"].([]object)...)
}

func dnsServer(value, tag string) (object, error) {
	if address, err := netip.ParseAddr(value); err == nil {
		return object{"type": "udp", "tag": tag, "server": address.String()}, nil
	}
	parsed, err := url.Parse(value)
	if err != nil || parsed.Hostname() == "" || parsed.User != nil ||
		!contains([]string{"https", "tls", "tcp", "udp", "quic"}, parsed.Scheme) {
		return nil, fmt.Errorf("неподдерживаемая запись dns-server")
	}
	dns := object{"type": parsed.Scheme, "tag": tag, "server": parsed.Hostname(), "domain_resolver": "local"}
	if parsed.Port() != "" {
		port, err := serverFields(parsed.Hostname(), parsed.Port())
		if err != nil {
			return nil, err
		}
		dns["server_port"] = port["server_port"]
	}
	if parsed.Scheme == "https" && parsed.Path != "" {
		dns["path"] = parsed.Path
	}
	return dns, nil
}

func confProxy(raw string) (object, error) {
	if strings.Contains(raw, "://") {
		p, err := parseProfile(raw)
		return p.Outbound, err
	}
	pieces := splitOptions(raw)
	if len(pieces) < 3 {
		return nil, fmt.Errorf("не хватает полей")
	}
	server, err := serverFields(pieces[1], pieces[2])
	if err != nil {
		return nil, err
	}
	settings := make(map[string]string)
	for _, piece := range pieces[3:] {
		key, value, ok := keyValue(piece)
		if !ok {
			return nil, fmt.Errorf("неподдерживаемый параметр")
		}
		settings[key] = value
	}
	switch strings.ToLower(pieces[0]) {
	case "socks5", "http", "https":
		server["type"] = "http"
		if strings.EqualFold(pieces[0], "socks5") {
			server["type"], server["version"] = "socks", "5"
		}
		if strings.EqualFold(pieces[0], "https") {
			server["tls"] = object{"enabled": true}
		}
		for _, key := range []string{"username", "password"} {
			if value := settings[key]; value != "" {
				server[key] = value
			}
		}
		if pieces[0] == "socks5" && settings["udp-relay"] == "false" {
			server["network"] = "tcp"
		}
	case "ss", "shadowsocks":
		server["type"], server["method"], server["password"] = "shadowsocks", settings["encrypt-method"], settings["password"]
	default:
		return nil, fmt.Errorf("неподдерживаемый протокол")
	}
	for key := range settings {
		if !contains([]string{"username", "password", "udp-relay", "encrypt-method"}, key) {
			return nil, fmt.Errorf("неподдерживаемый параметр")
		}
	}
	return server, nil
}
