package main

import (
	"fmt"
	"net"
	"net/netip"
	"net/url"
	"regexp"
	"slices"
	"strconv"
	"strings"
)

type document struct {
	Name    string `json:"name"`
	Text    string `json:"text"`
	Enabled bool   `json:"enabled"`
}

type configLine struct {
	Section string
	Number  int
	Text    string
}

func parseDocument(text string) []configLine {
	var result []configLine
	section := ""
	for index, raw := range strings.Split(strings.TrimPrefix(text, "\uFEFF"), "\n") {
		line := strings.TrimSpace(raw)
		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, ";") {
			continue
		}
		if strings.HasPrefix(line, "[") && strings.HasSuffix(line, "]") {
			section = strings.ToLower(strings.TrimSpace(line[1 : len(line)-1]))
			continue
		}
		result = append(result, configLine{section, index + 1, line})
	}
	return result
}

// splitOptions keeps commas inside expressions, quoted values and logical terms.
func splitOptions(line string) []string {
	var parts []string
	start, depth := 0, 0
	var quote rune
	escape := false
	for index, char := range line {
		if escape {
			escape = false
			continue
		}
		if char == '\\' {
			escape = true
			continue
		}
		if quote != 0 {
			if char == quote {
				quote = 0
			}
			continue
		}
		switch char {
		case '"':
			quote = char
		case '(', '[', '{':
			depth++
		case ')', ']', '}':
			depth = max(0, depth-1)
		case ',':
			if depth == 0 {
				parts = append(parts, strings.TrimSpace(line[start:index]))
				start = index + 1
			}
		}
	}
	return append(parts, strings.TrimSpace(line[start:]))
}

func keyValue(line string) (string, string, bool) {
	key, value, ok := strings.Cut(line, "=")
	return strings.TrimSpace(key), strings.TrimSpace(value), ok
}

var countryCode = regexp.MustCompile(`^[a-z]{2}$`)
var geositeCode = regexp.MustCompile(`^[a-z0-9][a-z0-9_-]*$`)

var ruleFields = map[string]string{
	"DOMAIN": "domain", "DOMAIN-SUFFIX": "domain_suffix", "DOMAIN-KEYWORD": "domain_keyword",
	"DOMAIN-REGEX": "domain_regex", "IP-CIDR": "ip_cidr", "IP-CIDR6": "ip_cidr",
	"SRC-IP": "source_ip_cidr", "SRC-IP-CIDR": "source_ip_cidr",
	"PROCESS-NAME": "process_name", "PROCESS-PATH": "process_path",
	"DEST-PORT": "port", "DST-PORT": "port", "SRC-PORT": "source_port",
	"PROTOCOL": "network",
}

func ruleMatch(kind, value string) (object, error) {
	field := ruleFields[kind]
	switch field {
	case "":
		return nil, fmt.Errorf("тип правила %s пока не поддерживается", kind)
	case "port", "source_port":
		if first, last, ok := strings.Cut(value, "-"); ok {
			a, aErr := strconv.ParseUint(first, 10, 16)
			b, bErr := strconv.ParseUint(last, 10, 16)
			if aErr != nil || bErr != nil || a == 0 || a > b {
				return nil, fmt.Errorf("неверный диапазон портов")
			}
			return object{field + "_range": []string{first + ":" + last}}, nil
		}
		port, err := strconv.ParseUint(value, 10, 16)
		if err != nil || port == 0 {
			return nil, fmt.Errorf("неверный порт")
		}
		return object{field: []uint64{port}}, nil
	case "ip_cidr", "source_ip_cidr":
		if ip, err := netip.ParseAddr(value); err == nil {
			value = netip.PrefixFrom(ip, ip.BitLen()).String()
		}
		prefix, err := netip.ParsePrefix(value)
		if err != nil {
			return nil, fmt.Errorf("неверный IP или CIDR")
		}
		value = prefix.Masked().String()
	case "domain", "domain_suffix", "domain_keyword":
		value = strings.ToLower(strings.Trim(value, "."))
	case "domain_regex":
		if _, err := regexp.Compile(value); err != nil {
			return nil, fmt.Errorf("неподдерживаемое регулярное выражение")
		}
	case "network":
		value = strings.ToLower(value)
		if value != "tcp" && value != "udp" {
			return nil, fmt.Errorf("поддерживаются протоколы TCP и UDP")
		}
	}
	if value == "" {
		return nil, fmt.Errorf("пустое условие правила")
	}
	return object{field: []string{value}}, nil
}

func listRule(text string) (object, error) {
	columns := splitOptions(text)
	if len(columns) == 1 {
		return ruleMatch("DOMAIN-SUFFIX", columns[0])
	}
	if len(columns) == 2 || (len(columns) == 3 && strings.EqualFold(columns[2], "no-resolve")) {
		return ruleMatch(strings.ToUpper(columns[0]), columns[1])
	}
	return nil, fmt.Errorf("неподдерживаемая строка набора правил")
}

func safeRemoteURL(raw string) (*url.URL, error) {
	parsed, err := url.Parse(strings.TrimSpace(raw))
	if err != nil || parsed.Hostname() == "" || parsed.User != nil ||
		(parsed.Scheme != "https" && parsed.Scheme != "http") {
		return nil, fmt.Errorf("нужна корректная ссылка HTTPS или HTTP")
	}
	return parsed, nil
}

func compileRules(lines []configLine, policy func(string) (string, bool), httpRules *httpRules, remoteNames, resolveWithRules bool, dnsStrategy string) ([]object, []object, []string, []string) {
	var rules, sets []object
	var issues, warnings []string
	seenSets := make(map[string]string)
	var resolve object
	var namedProxyMatches []object
	for _, line := range lines {
		columns := splitOptions(line.Text)
		kind := strings.ToUpper(columns[0])
		final := kind == "FINAL" || kind == "MATCH"
		required := 3
		if final {
			required = 2
		}
		if len(columns) < required {
			issues = append(issues, fmt.Sprintf("строка %d: не хватает полей", line.Number))
			continue
		}
		if slices.ContainsFunc(columns[required:], func(flag string) bool {
			return !strings.EqualFold(flag, "no-resolve")
		}) {
			issues = append(issues, fmt.Sprintf("строка %d: неподдерживаемые параметры правила", line.Number))
			continue
		}
		tag, ok := policy(columns[required-1])
		if !ok {
			if fallback, hasProxy := policy("PROXY"); hasProxy {
				tag = fallback
				warnings = append(warnings, fmt.Sprintf("строка %d: маршрут %q не найден, используется основной сервер", line.Number, columns[required-1]))
			} else {
				tag = "direct"
				warnings = append(warnings, fmt.Sprintf("строка %d: маршрут %q не найден, используется DIRECT", line.Number, columns[required-1]))
			}
		}
		match := object{}
		var err error
		switch {
		case final:
		case kind == "USER-AGENT":
			agent, parseErr := httpRules.addAgent(columns[1])
			if parseErr != nil {
				err = parseErr
				break
			}
			match["auth_user"] = []string{agent}
		case kind == "GEOSITE":
			value := strings.ToLower(strings.TrimSpace(columns[1]))
			if !geositeCode.MatchString(value) {
				err = fmt.Errorf("некорректное значение GEOSITE")
				break
			}
			address := "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-" + value + ".srs"
			setTag := seenSets[address]
			if setTag == "" {
				setTag = fmt.Sprintf("ruleset-%d", len(sets)+1)
				sets = append(sets, object{"tag": setTag, "url": address, "format": "binary"})
				seenSets[address] = setTag
			}
			match["rule_set"] = []string{setTag}
		case kind == "GEOIP" || kind == "IP-ASN":
			value := strings.ToLower(columns[1])
			if kind == "GEOIP" && value == "lan" {
				match["ip_is_private"] = true
				break
			}
			format := "binary"
			address := ""
			if kind == "GEOIP" && (countryCode.MatchString(value) || value == "private") {
				address = "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-" + value + ".srs"
			}
			if kind == "IP-ASN" {
				asn, parseErr := strconv.ParseUint(strings.TrimPrefix(value, "as"), 10, 32)
				if parseErr == nil && asn > 0 {
					address = fmt.Sprintf("https://stat.ripe.net/data/announced-prefixes/data.json?resource=AS%d", asn)
					format = "asn"
				}
			}
			if address == "" {
				err = fmt.Errorf("некорректное значение %s", kind)
				break
			}
			setTag := seenSets[address]
			if setTag == "" {
				setTag = fmt.Sprintf("ruleset-%d", len(sets)+1)
				sets = append(sets, object{"tag": setTag, "url": address, "format": format})
				seenSets[address] = setTag
			}
			match["rule_set"] = []string{setTag}
		case kind == "RULE-SET" || kind == "DOMAIN-SET":
			address, parseErr := safeRemoteURL(columns[1])
			if parseErr != nil {
				err = parseErr
				break
			}
			key := kind + "|" + address.String()
			setTag := seenSets[key]
			if setTag == "" {
				setTag = fmt.Sprintf("ruleset-%d", len(sets)+1)
				set := object{"tag": setTag, "url": address.String(), "format": "shadowrocket"}
				if strings.HasSuffix(address.Path, ".srs") {
					set["format"] = "binary"
				} else if strings.HasSuffix(address.Path, ".json") {
					set["format"] = "source"
				}
				sets = append(sets, set)
				seenSets[key] = setTag
			}
			match["rule_set"] = []string{setTag}
		default:
			match, err = ruleMatch(kind, columns[1])
		}
		if err != nil {
			issues = append(issues, fmt.Sprintf("строка %d: %s", line.Number, err))
			continue
		}
		if remoteNames && tag != "direct" && tag != "reject" {
			for _, field := range []string{"domain", "domain_suffix", "domain_keyword", "domain_regex", "auth_user"} {
				if value, ok := match[field]; ok {
					namedProxyMatches = append(namedProxyMatches, object{field: value})
					break
				}
			}
		}
		if tag == "reject" {
			match["action"] = "reject"
		} else {
			match["action"] = "route"
			match["outbound"] = tag
		}
		if resolve == nil && (strings.HasPrefix(kind, "IP-CIDR") || kind == "GEOIP" || kind == "IP-ASN") &&
			!slices.ContainsFunc(columns[required:], func(flag string) bool { return strings.EqualFold(flag, "no-resolve") }) {
			resolve = object{"action": "resolve", "server": "local"}
			if resolveWithRules {
				delete(resolve, "server")
			}
			if dnsStrategy != "" {
				resolve["strategy"] = dnsStrategy
			}
			rules = append(rules, resolve)
		}
		rules = append(rules, match)
		if final {
			break
		}
	}
	if resolve != nil && len(namedProxyMatches) != 0 {
		// sing-box dials the resolved IP even if the IP rule does not match.
		// Preserve hostnames, including subdomains, on explicit proxy routes.
		resolve["type"], resolve["mode"], resolve["invert"] = "logical", "or", true
		resolve["rules"] = compactNamedMatches(namedProxyMatches)
	}
	return compactRules(rules), sets, issues, warnings
}

var mergeableRuleFields = []string{"domain", "domain_suffix", "domain_keyword", "domain_regex", "ip_cidr", "rule_set", "process_name", "auth_user"}

func singleSliceMatcher(rule object) (string, []string, bool) {
	if rule["type"] != nil {
		return "", nil, false
	}
	action, _ := rule["action"].(string)
	if action != "route" && action != "reject" {
		return "", nil, false
	}
	foundField := ""
	var foundSlice []string
	for k, v := range rule {
		if k == "action" || k == "outbound" {
			continue
		}
		if !slices.Contains(mergeableRuleFields, k) {
			return "", nil, false
		}
		slice, ok := v.([]string)
		if !ok || foundField != "" {
			return "", nil, false
		}
		foundField, foundSlice = k, slice
	}
	if foundField == "" {
		return "", nil, false
	}
	return foundField, foundSlice, true
}

func compactRules(rules []object) []object {
	if len(rules) < 2 {
		return rules
	}
	out := make([]object, 0, len(rules))
	for _, cur := range rules {
		if len(out) > 0 {
			prev := out[len(out)-1]
			pf, ps, pok := singleSliceMatcher(prev)
			cf, cs, cok := singleSliceMatcher(cur)
			if pok && cok && pf == cf && prev["action"] == cur["action"] && prev["outbound"] == cur["outbound"] {
				prev[pf] = append(ps, cs...)
				continue
			}
		}
		out = append(out, cur)
	}
	return out
}

func compactNamedMatches(matches []object) []object {
	byField := make(map[string][]string)
	var order []string
	for _, m := range matches {
		for k, v := range m {
			if slice, ok := v.([]string); ok {
				if _, seen := byField[k]; !seen {
					order = append(order, k)
				}
				byField[k] = append(byField[k], slice...)
			}
		}
	}
	out := make([]object, 0, len(order))
	for _, k := range order {
		out = append(out, object{k: byField[k]})
	}
	return out
}

func compileHosts(lines []configLine) (map[string][]string, []string) {
	hosts := make(map[string][]string)
	var issues []string
	for _, line := range lines {
		name, addresses, ok := keyValue(line.Text)
		name = strings.TrimSuffix(strings.ToLower(name), ".")
		if !ok || !validHostName(name) {
			issues = append(issues, fmt.Sprintf("хост, строка %d: нужно точное имя и адрес", line.Number))
			continue
		}
		for _, address := range splitOptions(addresses) {
			if net.ParseIP(address) == nil {
				issues = append(issues, fmt.Sprintf("хост, строка %d: поддерживаются IPv4 и IPv6", line.Number))
				continue
			}
			hosts[name] = append(hosts[name], address)
		}
	}
	return hosts, issues
}

func validHostName(host string) bool {
	return host != "" && !strings.ContainsAny(host, "*=,[]:/\\\r\n#; \t")
}

func (app *application) saveHost(name, original, host, addresses string) error {
	doc := app.configDocument(name)
	if doc == nil {
		return fmt.Errorf("файл конфигурации не найден")
	}
	entry := ""
	host = strings.TrimSpace(host)
	if host != "" {
		if !validHostName(host) || strings.ContainsAny(addresses, "\r\n") {
			return fmt.Errorf("укажите точное имя хоста")
		}
		entry = host + " = " + strings.TrimSpace(addresses)
		if _, issues := compileHosts([]configLine{{Number: 1, Text: entry}}); len(issues) != 0 {
			return fmt.Errorf("укажите IPv4 или IPv6 через запятую")
		}
	}
	if original == "" {
		if entry == "" {
			return fmt.Errorf("укажите хост")
		}
		return app.saveDocumentText(doc, insertInSection(doc.Text, "Host", entry))
	}
	lines := strings.Split(doc.Text, "\n")
	for _, line := range parseDocument(doc.Text) {
		if line.Section == "host" && line.Text == original {
			index := line.Number - 1
			if entry == "" {
				lines = slices.Delete(lines, index, index+1)
			} else {
				originalLine := lines[index]
				lines[index] = entry + originalLine[len(strings.TrimSuffix(originalLine, "\r")):]
			}
			return app.saveDocumentText(doc, strings.Join(lines, "\n"))
		}
	}
	return fmt.Errorf("запись хоста изменилась. Откройте настройки ещё раз")
}
