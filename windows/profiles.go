package main

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net"
	"net/url"
	"strconv"
	"strings"
)

type object = map[string]any

type profile struct {
	ID           string `json:"id"`
	Name         string `json:"name"`
	OriginalName string `json:"originalName,omitempty"`
	CustomName   bool   `json:"customName,omitempty"`
	Source       string `json:"source,omitempty"`
	Outbound     object `json:"outbound"`
}

func decodeBase64(s string) ([]byte, error) {
	s = strings.Join(strings.Fields(s), "")
	s = strings.TrimRight(s, "=")
	decoded, err := base64.RawStdEncoding.DecodeString(s)
	if err != nil {
		return base64.RawURLEncoding.DecodeString(s)
	}
	return decoded, nil
}

func parseProfile(raw string) (profile, error) {
	var result profile
	raw = strings.TrimSpace(raw)
	if strings.HasPrefix(raw, "vmess://") {
		if result, ok := parseVMess(strings.TrimPrefix(raw, "vmess://")); ok {
			return result, nil
		}
	}
	if strings.HasPrefix(raw, "ss://") {
		if result, ok := parseShadowsocks(strings.TrimPrefix(raw, "ss://")); ok {
			return result, nil
		}
	}
	if strings.HasPrefix(raw, "wg://") || strings.HasPrefix(raw, "wireguard://") {
		return parseWireGuardURL(raw)
	}
	parsed, err := url.Parse(raw)
	if err != nil || parsed.Hostname() == "" {
		return result, fmt.Errorf("некорректная ссылка сервера")
	}
	if parsed.Scheme == "vless" && parsed.User == nil {
		return parseShadowrocketVLESS(raw)
	}
	query, err := url.ParseQuery(parsed.RawQuery)
	if err != nil {
		return result, fmt.Errorf("некорректные параметры сервера")
	}
	port := parsed.Port()
	if port == "" {
		port = map[string]string{"http": "80", "https": "443", "socks": "1080", "socks5": "1080", "naive": "443", "naive+https": "443", "naive+quic": "443"}[parsed.Scheme]
	}
	server, err := serverFields(parsed.Hostname(), port)
	if err != nil {
		return result, err
	}
	username, password := "", ""
	if parsed.User != nil {
		username = parsed.User.Username()
		password, _ = parsed.User.Password()
	}
	server["type"] = parsed.Scheme
	switch parsed.Scheme {
	case "socks", "socks5":
		server["type"], server["version"] = "socks", "5"
		if username != "" {
			server["username"], server["password"] = username, password
		}
	case "naive", "naive+https", "naive+quic":
		server["type"] = "naive"
		if username != "" {
			server["username"] = username
		}
		if password != "" {
			server["password"] = password
		}
		if parsed.Scheme == "naive+quic" || strings.EqualFold(query.Get("quic"), "true") || query.Get("quic") == "1" {
			server["quic"] = true
		}
		server["tls"] = tlsConfig(query, parsed.Hostname(), true)
		if padding := query.Get("padding"); padding == "0" || strings.EqualFold(padding, "false") {
			server["insecure_concurrency"] = 0
		}
	case "http", "https":
		server["type"] = "http"
		if username != "" {
			server["username"], server["password"] = username, password
		}
		if parsed.Scheme == "https" {
			server["tls"] = tlsConfig(query, parsed.Hostname(), true)
		}
	case "vless", "trojan", "hysteria2", "hy2", "tuic", "anytls":
		if username == "" {
			return result, fmt.Errorf("в ссылке нет идентификатора или пароля")
		}
		if parsed.Scheme == "vless" || parsed.Scheme == "tuic" {
			server["uuid"] = username
		} else {
			password = username
		}
		if password != "" {
			server["password"] = password
		}
		if parsed.Scheme == "hy2" {
			server["type"] = "hysteria2"
		}
		if parsed.Scheme == "vless" {
			flow := query.Get("flow")
			if flow != "" {
				server["flow"] = flow
			}
			if enc := query.Get("encryption"); enc != "" && enc != "none" {
				return result, fmt.Errorf("параметр VLESS encryption пока не поддерживается")
			}
			if enc := query.Get("packetEncoding"); enc != "" {
				server["packet_encoding"] = enc
			}
		}
		if parsed.Scheme == "vless" || parsed.Scheme == "trojan" {
			transportType := query.Get("type")
			if transportType == "" {
				transportType = query.Get("network")
			}
			transport, err := transportConfig(transportType, query, false)
			if err != nil {
				return result, err
			}
			if transport != nil {
				server["transport"] = transport
			}
		}
		if query.Get("security") != "" && !contains([]string{"none", "tls", "reality"}, query.Get("security")) {
			return result, fmt.Errorf("неподдерживаемый тип защиты")
		}
		if query.Get("security") == "reality" && strings.TrimSpace(query.Get("pbk")) == "" {
			return result, fmt.Errorf("для Reality требуется параметр pbk")
		}
		if tls := tlsConfig(query, parsed.Hostname(), parsed.Scheme != "vless"); tls != nil {
			server["tls"] = tls
		}
		if parsed.Scheme == "hy2" || parsed.Scheme == "hysteria2" {
			if obfs := query.Get("obfs"); obfs != "" {
				server["obfs"] = object{"type": obfs, "password": query.Get("obfs-password")}
			}
			for _, key := range []string{"upmbps", "up_mbps"} {
				if v, err := strconv.Atoi(query.Get(key)); err == nil && v > 0 {
					server["up_mbps"] = v
					break
				}
			}
			for _, key := range []string{"downmbps", "down_mbps"} {
				if v, err := strconv.Atoi(query.Get(key)); err == nil && v > 0 {
					server["down_mbps"] = v
					break
				}
			}
		}
		if parsed.Scheme == "tuic" {
			if algorithm := query.Get("congestion_control"); algorithm != "" {
				server["congestion_control"] = algorithm
			}
			if relay := query.Get("udp_relay_mode"); relay != "" {
				server["udp_relay_mode"] = relay
			}
		}
	default:
		return result, fmt.Errorf("неподдерживаемый формат ссылки")
	}
	if tfo := strings.ToLower(query.Get("tfo")); tfo == "1" || tfo == "true" {
		server["tcp_fast_open"] = true
	}
	return newProfile(parsed.Fragment, server), nil
}

func contains(values []string, element string) bool {
	for _, value := range values {
		if value == element {
			return true
		}
	}
	return false
}

func serverFields(host, rawPort string) (object, error) {
	port, err := strconv.ParseUint(rawPort, 10, 16)
	if err != nil || port == 0 || strings.TrimSpace(host) == "" || strings.ContainsAny(host, "/\\ \r\n\t") {
		return nil, fmt.Errorf("некорректный адрес или порт сервера")
	}
	return object{"server": strings.Trim(host, "[]"), "server_port": port}, nil
}

func newProfile(name string, outbound object) profile {
	if name == "" {
		name = fmt.Sprint(outbound["server"])
	}
	return profile{ID: randomID(), Name: name, Outbound: outbound}
}

func transportConfig(kind string, query url.Values, vmess bool) (object, error) {
	path, host := query.Get("path"), query.Get("host")
	switch kind {
	case "", "tcp", "raw":
		if header := query.Get("headerType"); header != "" && header != "none" {
			return nil, fmt.Errorf("неподдерживаемый заголовок TCP-транспорта")
		}
		return nil, nil
	case "ws", "websocket":
		transport := object{"type": "ws", "path": path}
		if host != "" {
			transport["headers"] = object{"Host": host}
		}
		if early := query.Get("ed"); early != "" {
			bytes, err := strconv.Atoi(early)
			if err != nil || bytes < 0 {
				return nil, fmt.Errorf("некорректный параметр ранних данных WebSocket")
			}
			transport["max_early_data"] = bytes
			transport["early_data_header_name"] = "Sec-WebSocket-Protocol"
		}
		return transport, nil
	case "grpc":
		if mode := query.Get("mode"); mode != "" && mode != "gun" {
			return nil, fmt.Errorf("поддерживается стандартный режим gRPC")
		}
		service := query.Get("serviceName")
		if vmess && service == "" {
			service = path
		}
		return object{"type": "grpc", "service_name": service}, nil
	case "http", "h2":
		transport := object{"type": "http", "path": path}
		if host != "" {
			transport["host"] = strings.Split(host, ",")
		}
		return transport, nil
	case "httpupgrade":
		return object{"type": "httpupgrade", "host": host, "path": path}, nil
	default:
		return nil, fmt.Errorf("транспорт %s пока не поддерживается", kind)
	}
}

func tlsConfig(query url.Values, host string, enabled bool) object {
	security := query.Get("security")
	if !enabled && security != "tls" && security != "reality" {
		return nil
	}
	sni := query.Get("sni")
	if sni == "" {
		sni = query.Get("peer")
	}
	if sni == "" {
		sni = host
	}
	tls := object{"enabled": true, "server_name": sni}
	if alpn := query.Get("alpn"); alpn != "" {
		tls["alpn"] = strings.Split(alpn, ",")
	}
	if fingerprint := query.Get("fp"); fingerprint != "" || security == "reality" {
		if fingerprint == "" {
			fingerprint = "chrome"
		}
		tls["utls"] = object{"enabled": true, "fingerprint": fingerprint}
	}
	if security == "reality" {
		tls["reality"] = object{"enabled": true, "public_key": query.Get("pbk"), "short_id": query.Get("sid")}
	}
	if insecure := strings.ToLower(query.Get("insecure")); insecure == "1" || insecure == "true" {
		tls["insecure"] = true
	} else if allow := strings.ToLower(query.Get("allowInsecure")); allow == "1" || allow == "true" {
		tls["insecure"] = true
	}
	return tls
}

func parseVMess(value string) (profile, bool) {
	decoded, err := decodeBase64(value)
	if err != nil {
		return profile{}, false
	}
	var fields object
	decoder := json.NewDecoder(bytes.NewReader(decoded))
	decoder.UseNumber()
	if decoder.Decode(&fields) != nil {
		return profile{}, false
	}
	get := func(key string) string {
		if fields[key] == nil {
			return ""
		}
		return fmt.Sprint(fields[key])
	}
	server, err := serverFields(get("add"), get("port"))
	if err != nil || get("id") == "" {
		return profile{}, false
	}
	server["type"], server["uuid"] = "vmess", get("id")
	security := get("scy")
	if security == "" {
		security = "auto"
	}
	server["security"] = security
	if alterID, err := strconv.Atoi(get("aid")); err == nil && alterID >= 0 && alterID <= 65535 {
		server["alter_id"] = alterID
	}
	query := url.Values{}
	for _, key := range []string{"host", "path", "sni", "alpn", "fp"} {
		query.Set(key, get(key))
	}
	if get("net") == "tcp" {
		query.Set("headerType", get("type"))
	}
	transport, err := transportConfig(get("net"), query, true)
	if err != nil {
		return profile{}, false
	}
	if transport != nil {
		server["transport"] = transport
	}
	if get("tls") == "tls" {
		server["tls"] = tlsConfig(query, get("add"), true)
	}
	return newProfile(get("ps"), server), true
}

func parseShadowsocks(value string) (profile, bool) {
	body, fragment, _ := strings.Cut(value, "#")
	name, _ := url.PathUnescape(fragment)
	body, options, _ := strings.Cut(body, "?")
	user, address, ok := strings.Cut(body, "@")
	if !ok {
		decoded, err := decodeBase64(body)
		if err != nil {
			return profile{}, false
		}
		user, address, ok = cutLast(string(decoded), "@")
		if !ok {
			return profile{}, false
		}
	} else {
		user, _ = url.PathUnescape(user)
		if !strings.Contains(user, ":") {
			decoded, err := decodeBase64(user)
			if err != nil {
				return profile{}, false
			}
			user = string(decoded)
		}
	}
	host, port, err := net.SplitHostPort(strings.TrimSuffix(address, "/"))
	if err != nil {
		return profile{}, false
	}
	server, err := serverFields(host, port)
	method, password, ok := strings.Cut(user, ":")
	methodLower := strings.ToLower(strings.TrimSpace(method))
	if err != nil || !ok || methodLower == "" || methodLower == "none" || methodLower == "plain" ||
		strings.ContainsAny(method, " \t\r\n") || password == "" {
		return profile{}, false
	}
	server["type"], server["method"], server["password"] = "shadowsocks", strings.TrimSpace(method), password
	query, err := url.ParseQuery(options)
	if err != nil {
		return profile{}, false
	}
	if plugin := query.Get("plugin"); plugin != "" {
		name, opts, _ := strings.Cut(plugin, ";")
		server["plugin"], server["plugin_opts"] = name, opts
	}
	return newProfile(name, server), true
}

func cutLast(value, sep string) (string, string, bool) {
	index := strings.LastIndex(value, sep)
	if index < 0 {
		return value, "", false
	}
	return value[:index], value[index+len(sep):], true
}

func parseWireGuardURL(raw string) (profile, error) {
	parsed, err := url.Parse(raw)
	if err != nil || parsed.Hostname() == "" || parsed.Port() == "" {
		return profile{}, fmt.Errorf("некорректная ссылка WireGuard")
	}
	query, err := url.ParseQuery(parsed.RawQuery)
	if err != nil {
		return profile{}, fmt.Errorf("некорректные параметры WireGuard")
	}
	privKey := ""
	if parsed.User != nil {
		privKey = parsed.User.Username()
	}
	if privKey == "" {
		privKey = query.Get("privatekey")
	}
	if privKey == "" {
		privKey = query.Get("private_key")
	}
	pubKey := query.Get("publickey")
	if pubKey == "" {
		pubKey = query.Get("public_key")
	}
	if pubKey == "" {
		pubKey = query.Get("pub")
	}
	addrRaw := query.Get("address")
	if addrRaw == "" {
		addrRaw = query.Get("ip")
	}
	if addrRaw == "" {
		addrRaw = query.Get("local_address")
	}
	if privKey == "" || pubKey == "" || addrRaw == "" {
		return profile{}, fmt.Errorf("в ссылке WireGuard нужны privateKey, publickey и address")
	}
	server, err := serverFields(parsed.Hostname(), parsed.Port())
	if err != nil {
		return profile{}, err
	}
	var addrs []string
	for _, a := range strings.Split(addrRaw, ",") {
		a = strings.TrimSpace(a)
		if a == "" {
			continue
		}
		if !strings.Contains(a, "/") {
			if strings.Contains(a, ":") {
				a += "/128"
			} else {
				a += "/32"
			}
		}
		addrs = append(addrs, a)
	}
	if len(addrs) == 0 {
		return profile{}, fmt.Errorf("в ссылке WireGuard не указан корректный address")
	}
	server["type"] = "wireguard"
	server["private_key"] = privKey
	server["peer_public_key"] = pubKey
	server["address"] = addrs
	if psk := query.Get("presharedkey"); psk != "" {
		server["pre_shared_key"] = psk
	} else if psk := query.Get("psk"); psk != "" {
		server["pre_shared_key"] = psk
	}
	if mtu, err := strconv.Atoi(query.Get("mtu")); err == nil && mtu >= 1280 && mtu <= 1500 {
		server["mtu"] = mtu
	}
	if resRaw := query.Get("reserved"); resRaw != "" {
		var res []int
		for _, part := range strings.Split(resRaw, ",") {
			if n, err := strconv.Atoi(strings.TrimSpace(part)); err == nil && n >= 0 && n <= 255 {
				res = append(res, n)
			}
		}
		if len(res) == 3 {
			server["reserved"] = res
		}
	}
	return newProfile(parsed.Fragment, server), nil
}

func parseWireGuardConf(text string) (profile, bool) {
	if !strings.Contains(text, "[Interface]") || !strings.Contains(text, "[Peer]") {
		return profile{}, false
	}
	section := ""
	kv := map[string]string{}
	for _, raw := range strings.Split(text, "\n") {
		line := strings.TrimSpace(raw)
		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, ";") {
			continue
		}
		if strings.HasPrefix(line, "[") && strings.HasSuffix(line, "]") {
			section = strings.ToLower(strings.TrimSpace(line[1 : len(line)-1]))
			continue
		}
		k, v, ok := strings.Cut(line, "=")
		if !ok {
			continue
		}
		kv[section+"."+strings.ToLower(strings.TrimSpace(k))] = strings.TrimSpace(v)
	}
	endpoint := kv["peer.endpoint"]
	host, port, err := net.SplitHostPort(endpoint)
	if err != nil {
		return profile{}, false
	}
	server, err := serverFields(host, port)
	if err != nil {
		return profile{}, false
	}
	priv := kv["interface.privatekey"]
	pub := kv["peer.publickey"]
	addrRaw := kv["interface.address"]
	if priv == "" || pub == "" || addrRaw == "" {
		return profile{}, false
	}
	var addrs []string
	for _, a := range strings.Split(addrRaw, ",") {
		a = strings.TrimSpace(a)
		if a == "" {
			continue
		}
		if !strings.Contains(a, "/") {
			if strings.Contains(a, ":") {
				a += "/128"
			} else {
				a += "/32"
			}
		}
		addrs = append(addrs, a)
	}
	if len(addrs) == 0 {
		return profile{}, false
	}
	server["type"] = "wireguard"
	server["private_key"] = priv
	server["peer_public_key"] = pub
	server["address"] = addrs
	if psk := kv["peer.presharedkey"]; psk != "" {
		server["pre_shared_key"] = psk
	}
	if mtu, err := strconv.Atoi(kv["interface.mtu"]); err == nil && mtu >= 1280 && mtu <= 1500 {
		server["mtu"] = mtu
	}
	return newProfile("WireGuard "+host, server), true
}

func parseProfiles(text string) ([]profile, int) {
	text = strings.TrimSpace(strings.TrimPrefix(text, "\uFEFF"))
	if strings.HasPrefix(text, "[") {
		if xray := parseXrayJSONArray(text); len(xray) > 0 {
			return xray, 0
		}
	}
	if p, ok := parseWireGuardConf(text); ok {
		return []profile{p}, 0
	}
	if !strings.Contains(text, "://") {
		if decoded, err := decodeBase64(text); err == nil {
			text = strings.TrimSpace(string(decoded))
			if strings.HasPrefix(text, "[") {
				if xray := parseXrayJSONArray(text); len(xray) > 0 {
					return xray, 0
				}
			}
		}
	}
	var profiles []profile
	rejected := 0
	for _, line := range strings.Fields(text) {
		p, err := parseProfile(line)
		if err != nil {
			rejected++
			continue
		}
		profiles = append(profiles, p)
	}
	return profiles, rejected
}

func parseXrayJSONArray(raw string) []profile {
	var items []object
	if err := json.Unmarshal([]byte(raw), &items); err != nil {
		return nil
	}
	var result []profile
	for _, item := range items {
		remarks, _ := item["remarks"].(string)
		remarks = strings.TrimSpace(remarks)
		obs, _ := item["outbounds"].([]any)
		for _, entry := range obs {
			ob, _ := entry.(object)
			if ob == nil {
				continue
			}
			proto := strings.ToLower(fmt.Sprint(ob["protocol"]))
			switch proto {
			case "vless", "hysteria", "hysteria2", "trojan", "vmess", "shadowsocks":
				if p, ok := convertXrayOutbound(ob, remarks); ok {
					result = append(result, p)
				}
			default:
				continue
			}
			break
		}
	}
	return result
}

func convertXrayOutbound(ob object, remarks string) (profile, bool) {
	proto := strings.ToLower(fmt.Sprint(ob["protocol"]))
	settings, _ := ob["settings"].(object)
	stream, _ := ob["streamSettings"].(object)
	asInt := func(v any, def int) int {
		if f, ok := v.(float64); ok && int(f) > 0 {
			return int(f)
		}
		return def
	}
	asStr := func(m object, key string) string {
		if m == nil {
			return ""
		}
		s, _ := m[key].(string)
		return strings.TrimSpace(s)
	}

	var host string
	port := 443
	sb := object{}

	switch proto {
	case "vless":
		vnextList, _ := settings["vnext"].([]any)
		if len(vnextList) == 0 {
			return profile{}, false
		}
		vnext, _ := vnextList[0].(object)
		users, _ := vnext["users"].([]any)
		if len(users) == 0 {
			return profile{}, false
		}
		user, _ := users[0].(object)
		host = asStr(vnext, "address")
		port = asInt(vnext["port"], 443)
		uuid := asStr(user, "id")
		srvFields, err := serverFields(host, strconv.Itoa(port))
		if err != nil || uuid == "" {
			return profile{}, false
		}
		sb["type"] = "vless"
		sb["server"] = srvFields["server"]
		sb["server_port"] = srvFields["server_port"]
		sb["uuid"] = uuid
		if flow := asStr(user, "flow"); flow != "" {
			sb["flow"] = flow
		}
		if !applyXrayStreamToSingBox(sb, stream, host) {
			return profile{}, false
		}
	case "hysteria", "hysteria2":
		host = asStr(settings, "address")
		port = asInt(settings["port"], 443)
		srvFields, err := serverFields(host, strconv.Itoa(port))
		if err != nil {
			return profile{}, false
		}
		hySettings, _ := stream["hysteriaSettings"].(object)
		auth := asStr(hySettings, "auth")
		if auth == "" {
			auth = asStr(settings, "auth")
		}
		if auth == "" {
			return profile{}, false
		}
		sb["type"] = "hysteria2"
		sb["server"] = srvFields["server"]
		sb["server_port"] = srvFields["server_port"]
		sb["password"] = auth
		tlsObj, _ := stream["tlsSettings"].(object)
		sni := asStr(tlsObj, "serverName")
		if sni == "" {
			sni = host
		}
		tls := object{"enabled": true, "server_name": sni, "alpn": []string{"h3"}}
		if alpnRaw, ok := tlsObj["alpn"].([]any); ok && len(alpnRaw) > 0 {
			var alpn []string
			for _, a := range alpnRaw {
				if s, ok := a.(string); ok && s != "" {
					alpn = append(alpn, s)
				}
			}
			if len(alpn) > 0 {
				tls["alpn"] = alpn
			}
		}
		if rawIns, exists := tlsObj["allowInsecure"]; exists {
			if b, ok := rawIns.(bool); ok && b {
				tls["insecure"] = true
			}
		}
		sb["tls"] = tls
	case "trojan":
		srvs, _ := settings["servers"].([]any)
		if len(srvs) == 0 {
			return profile{}, false
		}
		srv, _ := srvs[0].(object)
		host = asStr(srv, "address")
		port = asInt(srv["port"], 443)
		password := asStr(srv, "password")
		srvFields, err := serverFields(host, strconv.Itoa(port))
		if err != nil || password == "" {
			return profile{}, false
		}
		sb["type"] = "trojan"
		sb["server"] = srvFields["server"]
		sb["server_port"] = srvFields["server_port"]
		sb["password"] = password
		if !applyXrayStreamToSingBox(sb, stream, host) {
			return profile{}, false
		}
	case "vmess":
		vnextList, _ := settings["vnext"].([]any)
		if len(vnextList) == 0 {
			return profile{}, false
		}
		vnext, _ := vnextList[0].(object)
		users, _ := vnext["users"].([]any)
		if len(users) == 0 {
			return profile{}, false
		}
		user, _ := users[0].(object)
		host = asStr(vnext, "address")
		port = asInt(vnext["port"], 443)
		uuid := asStr(user, "id")
		srvFields, err := serverFields(host, strconv.Itoa(port))
		if err != nil || uuid == "" {
			return profile{}, false
		}
		sec := asStr(user, "security")
		if sec == "" {
			sec = "auto"
		}
		sb["type"] = "vmess"
		sb["server"] = srvFields["server"]
		sb["server_port"] = srvFields["server_port"]
		sb["uuid"] = uuid
		sb["security"] = sec
		sb["alter_id"] = asInt(user["alterId"], 0)
		if !applyXrayStreamToSingBox(sb, stream, host) {
			return profile{}, false
		}
	case "shadowsocks":
		srvs, _ := settings["servers"].([]any)
		if len(srvs) == 0 {
			return profile{}, false
		}
		srv, _ := srvs[0].(object)
		host = asStr(srv, "address")
		port = asInt(srv["port"], 443)
		method := asStr(srv, "method")
		methodLower := strings.ToLower(method)
		password := asStr(srv, "password")
		srvFields, err := serverFields(host, strconv.Itoa(port))
		if err != nil || methodLower == "" || methodLower == "none" || methodLower == "plain" || password == "" {
			return profile{}, false
		}
		sb["type"] = "shadowsocks"
		sb["server"] = srvFields["server"]
		sb["server_port"] = srvFields["server_port"]
		sb["method"] = method
		sb["password"] = password
	default:
		return profile{}, false
	}

	name := remarks
	if name == "" {
		name = fmt.Sprintf("%s:%d", host, port)
	}
	return newProfile(name, sb), true
}

func applyXrayStreamToSingBox(sb object, stream object, defaultHost string) bool {
	if stream == nil {
		return true
	}
	asStr := func(m object, key string) string {
		if m == nil {
			return ""
		}
		s, _ := m[key].(string)
		return strings.TrimSpace(s)
	}
	switch strings.ToLower(asStr(stream, "security")) {
	case "reality":
		rs, _ := stream["realitySettings"].(object)
		pbk := asStr(rs, "publicKey")
		if pbk == "" {
			return false
		}
		sni := asStr(rs, "serverName")
		if sni == "" {
			sni = defaultHost
		}
		fp := asStr(rs, "fingerprint")
		if fp == "" {
			fp = "chrome"
		}
		reality := object{"enabled": true, "public_key": pbk}
		if sid := asStr(rs, "shortId"); sid != "" {
			reality["short_id"] = sid
		}
		sb["tls"] = object{
			"enabled":     true,
			"server_name": sni,
			"utls":        object{"enabled": true, "fingerprint": fp},
			"reality":     reality,
		}
	case "tls":
		ts, _ := stream["tlsSettings"].(object)
		sni := asStr(ts, "serverName")
		if sni == "" {
			sni = defaultHost
		}
		tls := object{"enabled": true, "server_name": sni}
		if fp := asStr(ts, "fingerprint"); fp != "" {
			tls["utls"] = object{"enabled": true, "fingerprint": fp}
		}
		if alpnRaw, ok := ts["alpn"].([]any); ok && len(alpnRaw) > 0 {
			var alpn []string
			for _, a := range alpnRaw {
				if s, ok := a.(string); ok && s != "" {
					alpn = append(alpn, s)
				}
			}
			if len(alpn) > 0 {
				tls["alpn"] = alpn
			}
		}
		if ins, _ := ts["allowInsecure"].(bool); ins {
			tls["insecure"] = true
		}
		sb["tls"] = tls
	}
	switch strings.ToLower(asStr(stream, "network")) {
	case "ws":
		ws, _ := stream["wsSettings"].(object)
		tr := object{"type": "ws"}
		if path := asStr(ws, "path"); path != "" {
			tr["path"] = path
		}
		hdrs, _ := ws["headers"].(object)
		hostHdr := asStr(hdrs, "Host")
		if hostHdr == "" {
			hostHdr = asStr(ws, "host")
		}
		if hostHdr != "" {
			tr["headers"] = object{"Host": hostHdr}
		}
		sb["transport"] = tr
	case "grpc":
		grpc, _ := stream["grpcSettings"].(object)
		tr := object{"type": "grpc"}
		if svc := asStr(grpc, "serviceName"); svc != "" {
			tr["service_name"] = svc
		}
		sb["transport"] = tr
	case "httpupgrade":
		hu, _ := stream["httpupgradeSettings"].(object)
		tr := object{"type": "httpupgrade"}
		if path := asStr(hu, "path"); path != "" {
			tr["path"] = path
		}
		if hostHdr := asStr(hu, "host"); hostHdr != "" {
			tr["host"] = hostHdr
		}
		sb["transport"] = tr
	}
	return true
}

func parseShadowrocketVLESS(raw string) (profile, error) {
	body, options, ok := strings.Cut(strings.TrimPrefix(raw, "vless://"), "?")
	if !ok {
		return profile{}, fmt.Errorf("некорректная ссылка Shadowrocket VLESS")
	}
	text, err := decodeBase64(body)
	if err != nil {
		return profile{}, fmt.Errorf("некорректная ссылка Shadowrocket VLESS")
	}
	prefix, address, ok := strings.Cut(string(text), ":")
	if !ok || (prefix != "none" && prefix != "auto") || !strings.Contains(address, "@") || strings.HasPrefix(address, "@") {
		return profile{}, fmt.Errorf("неподдерживаемая схема Shadowrocket VLESS")
	}
	source, err := url.ParseQuery(options)
	if err != nil {
		return profile{}, fmt.Errorf("некорректные параметры Shadowrocket VLESS")
	}
	destination := url.Values{}
	for _, key := range []string{"host", "path", "alpn", "pbk", "sid", "sni", "peer"} {
		if value := source.Get(key); value != "" {
			destination.Set(key, value)
		}
	}
	if source.Get("tls") == "1" {
		destination.Set("security", "tls")
	}
	if source.Get("pbk") != "" {
		destination.Set("security", "reality")
	}
	if source.Get("xtls") == "2" {
		destination.Set("flow", "xtls-rprx-vision")
	}
	if fp := source.Get("fingerprint"); fp != "" {
		destination.Set("fp", fp)
	}
	switch source.Get("obfs") {
	case "websocket", "ws":
		destination.Set("type", "ws")
	case "grpc":
		destination.Set("type", "grpc")
	case "", "none":
	default:
		return profile{}, fmt.Errorf("неподдерживаемый транспорт Shadowrocket VLESS")
	}
	link := "vless://" + address + "?" + destination.Encode() + "#" + url.PathEscape(source.Get("remarks"))
	return parseProfile(link)
}
