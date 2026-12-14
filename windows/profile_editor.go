package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"maps"
	"os"
	"os/exec"
	"slices"
	"strconv"
	"strings"
	"time"
)

type profileEdit struct {
	Type   string            `json:"type"`
	Fields map[string]string `json:"fields"`
}

var profileTypes = []string{"socks", "http", "vless", "vmess", "shadowsocks", "trojan", "hysteria2", "tuic", "anytls", "wireguard"}
var profileOptions = map[string][]string{
	"username":           {"socks", "http"},
	"password":           {"socks", "http", "shadowsocks", "trojan", "hysteria2", "tuic", "anytls"},
	"uuid":               {"vless", "vmess", "tuic"},
	"method":             {"shadowsocks"},
	"security":           {"vmess"},
	"alter_id":           {"vmess"},
	"flow":               {"vless"},
	"packet_encoding":    {"vless", "vmess"},
	"network":            {"socks", "vless", "vmess", "shadowsocks", "trojan", "hysteria2", "tuic"},
	"congestion_control": {"tuic"},
	"udp_relay_mode":     {"tuic"},
	"private_key":        {"wireguard"},
	"peer_public_key":    {"wireguard"},
	"pre_shared_key":     {"wireguard"},
}

func (app *application) profileDetails(id string) (object, error) {
	for _, p := range app.state.Profiles {
		if p.ID == id {
			return object{"profile": p}, nil
		}
	}
	return nil, fmt.Errorf("сервер не найден")
}

func (app *application) saveProfile(ctx context.Context, input actionInput) (object, error) {
	if input.Profile == nil {
		return nil, fmt.Errorf("укажите параметры сервера")
	}
	current := slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID })
	var original profile
	if input.ID != "" {
		if current < 0 {
			return nil, fmt.Errorf("сервер не найден")
		}
		original = app.state.Profiles[current]
		if original.Source != "" && input.Action != "copy-profile" {
			return nil, fmt.Errorf("сервер подписки можно отредактировать через локальную копию")
		}
	}
	updated, err := updateProfile(original, input.Name, *input.Profile)
	if err != nil {
		return nil, err
	}
	if current < 0 || input.Action == "copy-profile" {
		updated.ID, updated.Source = randomID(), ""
	}
	if upstream, supplied := input.Profile.Fields["upstream"]; supplied {
		if upstream == "" {
			delete(updated.Outbound, "detour")
		} else {
			updated.Outbound["detour"] = "node-" + upstream
			if err := validateProxyChain(updated, app.state.Profiles); err != nil {
				return nil, err
			}
		}
	}
	if err := app.checkProfile(ctx, updated); err != nil {
		return nil, err
	}
	previous := app.state
	app.state.Profiles = slices.Clone(app.state.Profiles)
	if current < 0 || input.Action == "copy-profile" {
		app.state.Profiles = append(app.state.Profiles, updated)
		app.selectProfile()
	} else {
		app.state.Profiles[current] = updated
		if original.Name != "" && original.Name != updated.Name {
			app.renamePolicyReferences(original.Name, updated.Name)
		}
	}
	if err := app.save(); err != nil {
		app.state = previous
		return nil, err
	}
	return object{"id": updated.ID}, nil
}

func validateProxyChain(edited profile, profiles []profile) error {
	byTag := make(map[string]profile, len(profiles))
	for _, current := range profiles {
		byTag["node-"+current.ID] = current
	}
	seen := map[string]bool{"node-" + edited.ID: true}
	for tag, _ := edited.Outbound["detour"].(string); tag != ""; {
		if seen[tag] {
			return fmt.Errorf("цепочка прокси образует цикл")
		}
		next, ok := byTag[tag]
		if !ok {
			return fmt.Errorf("сервер для цепочки прокси не найден")
		}
		seen[tag] = true
		tag, _ = next.Outbound["detour"].(string)
	}
	return nil
}

func updateProfile(original profile, name string, edit profileEdit) (profile, error) {
	kind, fields := edit.Type, edit.Fields
	if !contains(profileTypes, kind) {
		return profile{}, fmt.Errorf("неизвестный тип сервера")
	}
	server, err := serverFields(strings.TrimSpace(fields["server"]), strings.TrimSpace(fields["server_port"]))
	if err != nil {
		return profile{}, err
	}
	outbound := object{}
	if original.Outbound["type"] == kind {
		outbound = maps.Clone(original.Outbound)
	}
	maps.Copy(outbound, server)
	outbound["type"] = kind
	if kind == "socks" && outbound["version"] == nil {
		outbound["version"] = "5"
	}
	for key, protocols := range profileOptions {
		value, supplied := fields[key]
		if !supplied || !contains(protocols, kind) {
			continue
		}
		if key != "password" {
			value = strings.TrimSpace(value)
		}
		if value == "" {
			delete(outbound, key)
			continue
		}
		if key == "alter_id" {
			number, err := strconv.ParseUint(value, 10, 16)
			if err != nil {
				return profile{}, fmt.Errorf("некорректный VMess Alter ID")
			}
			outbound[key] = number
		} else {
			outbound[key] = value
		}
	}
	if kind == "wireguard" {
		if addrRaw, supplied := fields["address"]; supplied {
			var addrs []string
			for _, part := range strings.Split(addrRaw, ",") {
				part = strings.TrimSpace(part)
				if part == "" {
					continue
				}
				if !strings.Contains(part, "/") {
					if strings.Contains(part, ":") {
						part += "/128"
					} else {
						part += "/32"
					}
				}
				addrs = append(addrs, part)
			}
			if len(addrs) > 0 {
				outbound["address"] = addrs
			} else {
				delete(outbound, "address")
			}
		}
		if mtuRaw, supplied := fields["mtu"]; supplied {
			if strings.TrimSpace(mtuRaw) == "" {
				delete(outbound, "mtu")
			} else if mtu, err := strconv.Atoi(strings.TrimSpace(mtuRaw)); err == nil && mtu >= 1280 && mtu <= 1500 {
				outbound["mtu"] = mtu
			} else {
				return profile{}, fmt.Errorf("MTU для WireGuard должен быть от 1280 до 1500")
			}
		}
		if outbound["private_key"] == nil || outbound["peer_public_key"] == nil || outbound["address"] == nil {
			return profile{}, fmt.Errorf("для WireGuard укажите приватный ключ, публичный ключ сервера и локальный IP")
		}
	}
	for key, protocols := range map[string][]string{
		"uuid":     {"vless", "vmess", "tuic"},
		"password": {"shadowsocks", "trojan", "hysteria2", "tuic", "anytls"},
		"method":   {"shadowsocks"},
	} {
		if contains(protocols, kind) && outbound[key] == nil {
			return profile{}, fmt.Errorf("заполните поле %s", key)
		}
	}
	if outbound["username"] == nil && (kind == "socks" || kind == "http") {
		delete(outbound, "password")
	}
	if raw, yes := fields["tcp_fast_open"]; yes {
		setToggle(outbound, "tcp_fast_open", raw == "true")
	}
	if raw, yes := fields["multiplex"]; yes && contains([]string{"vless", "vmess", "shadowsocks", "trojan"}, kind) {
		if raw == "true" && outbound["flow"] == "xtls-rprx-vision" {
			return profile{}, fmt.Errorf("XTLS Vision требует выключить мультиплексирование")
		}
		if raw == "true" {
			mux := cloneOptions(outbound["multiplex"])
			mux["enabled"] = true
			outbound["multiplex"] = mux
		} else {
			delete(outbound, "multiplex")
		}
	}
	if raw, yes := fields["udp_over_tcp"]; yes && contains([]string{"socks", "shadowsocks"}, kind) {
		if raw == "true" {
			if previous := outbound["udp_over_tcp"]; previous == nil || previous == false {
				outbound["udp_over_tcp"] = true
			}
		} else {
			delete(outbound, "udp_over_tcp")
		}
	}
	if kind != "wireguard" {
		if err := editTLS(outbound, kind, fields); err != nil {
			return profile{}, err
		}
		if err := editTransport(outbound, kind, fields); err != nil {
			return profile{}, err
		}
	}
	name = strings.TrimSpace(name)
	if name == "" {
		name = fmt.Sprint(server["server"])
	}
	original.Name, original.Outbound = name, outbound
	return original, nil
}

func cloneOptions(value any) object {
	if existing, ok := value.(object); ok {
		return maps.Clone(existing)
	}
	return object{}
}

func setToggle(options object, key string, enabled bool) {
	if enabled {
		options[key] = true
	} else {
		delete(options, key)
	}
}

func setString(options object, key, value string) {
	if value = strings.TrimSpace(value); value != "" {
		options[key] = value
	} else {
		delete(options, key)
	}
}

func editTLS(outbound object, kind string, fields map[string]string) error {
	mode, supplied := fields["tls"]
	if !supplied || contains([]string{"socks", "shadowsocks"}, kind) {
		return nil
	}
	if mode == "" {
		if contains([]string{"trojan", "hysteria2", "tuic", "anytls"}, kind) {
			return fmt.Errorf("выберите TLS для этого протокола")
		}
		delete(outbound, "tls")
		return nil
	}
	if mode != "tls" && (mode != "reality" || !contains([]string{"vless", "vmess", "trojan"}, kind)) {
		return fmt.Errorf("неподдерживаемый режим TLS")
	}
	tls := cloneOptions(outbound["tls"])
	tls["enabled"] = true
	setString(tls, "server_name", fields["server_name"])
	if alpn := strings.FieldsFunc(fields["alpn"], func(r rune) bool { return r == ',' || r == ' ' }); len(alpn) > 0 {
		tls["alpn"] = alpn
	} else {
		delete(tls, "alpn")
	}
	if fingerprint := strings.TrimSpace(fields["fingerprint"]); fingerprint != "" || mode == "reality" {
		if fingerprint == "" {
			fingerprint = "chrome"
		}
		utls := cloneOptions(tls["utls"])
		utls["enabled"], utls["fingerprint"] = true, fingerprint
		tls["utls"] = utls
	} else {
		delete(tls, "utls")
	}
	if mode == "reality" {
		if strings.TrimSpace(fields["public_key"]) == "" {
			return fmt.Errorf("укажите публичный ключ Reality")
		}
		reality := cloneOptions(tls["reality"])
		reality["enabled"] = true
		setString(reality, "public_key", fields["public_key"])
		setString(reality, "short_id", fields["short_id"])
		tls["reality"] = reality
	} else {
		delete(tls, "reality")
	}
	outbound["tls"] = tls
	return nil
}

func editTransport(outbound object, kind string, fields map[string]string) error {
	mode, supplied := fields["transport"]
	if !supplied || !contains([]string{"vless", "vmess", "trojan"}, kind) {
		return nil
	}
	if mode == "" {
		delete(outbound, "transport")
		return nil
	}
	existing := cloneOptions(outbound["transport"])
	if !contains([]string{"ws", "grpc", "http", "httpupgrade", "quic"}, mode) {
		if existing["type"] == mode {
			return nil
		}
		return fmt.Errorf("неподдерживаемый транспорт")
	}
	if existing["type"] != mode {
		existing = object{"type": mode}
	}
	switch mode {
	case "grpc":
		setString(existing, "service_name", fields["service_name"])
	case "httpupgrade":
		setString(existing, "host", fields["transport_host"])
		setString(existing, "path", fields["path"])
	case "http":
		setString(existing, "path", fields["path"])
		if hosts := strings.FieldsFunc(fields["transport_host"], func(r rune) bool { return r == ',' || r == ' ' }); len(hosts) > 0 {
			existing["host"] = hosts
		} else {
			delete(existing, "host")
		}
	case "ws":
		setString(existing, "path", fields["path"])
		headers := cloneOptions(existing["headers"])
		setString(headers, "Host", fields["transport_host"])
		if len(headers) > 0 {
			existing["headers"] = headers
		} else {
			delete(existing, "headers")
		}
		if raw := strings.TrimSpace(fields["max_early_data"]); raw != "" {
			number, err := strconv.ParseUint(raw, 10, 31)
			if err != nil {
				return fmt.Errorf("некорректный размер ранних данных WebSocket")
			}
			existing["max_early_data"] = number
			setString(existing, "early_data_header_name", fields["early_data_header_name"])
		} else {
			delete(existing, "max_early_data")
			delete(existing, "early_data_header_name")
		}
	}
	outbound["transport"] = existing
	return nil
}

func (app *application) checkProfile(ctx context.Context, p profile) error {
	if _, err := os.Stat(app.binary); err != nil {
		return fmt.Errorf("для проверки сервера требуется ядро sing-box")
	}
	candidate := maps.Clone(p.Outbound)
	if candidate["detour"] != nil {
		// The profile is checked by itself. Existing chains will be checked when connecting.
		delete(candidate, "detour")
	}
	checkConfig := object{
		"dns":   object{"servers": []object{{"type": "local", "tag": "local"}}},
		"route": object{"default_domain_resolver": "local"},
	}
	if candidate["type"] == "wireguard" {
		checkConfig["endpoints"] = []object{wireguardEndpoint("editor-profile", candidate)}
		checkConfig["outbounds"] = []object{{"type": "direct", "tag": "direct"}}
	} else {
		candidate["tag"] = "editor-profile"
		checkConfig["outbounds"] = []object{candidate}
	}
	data, err := json.Marshal(checkConfig)
	if err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(ctx, 5*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, app.binary, "check", "-c", "stdin")
	prepareCore(cmd)
	cmd.Stdin = bytes.NewReader(data)
	if err := cmd.Run(); err != nil {
		return fmt.Errorf("ядро отклонило параметры. Проверьте адрес, авторизацию, транспорт и TLS")
	}
	return nil
}
