package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
)

func TestFindCoreBinary(t *testing.T) {
	exeDir := t.TempDir()
	cwdDir := t.TempDir()
	exePath := filepath.Join(exeDir, "RoutePanel.exe")
	cwdCore := filepath.Join(cwdDir, "sing-box.exe")
	exeCore := filepath.Join(exeDir, "sing-box.exe")

	noPath := func(string) (string, error) { return "", errors.New("not found") }

	if got := findCoreBinary("custom/sing-box.exe", exePath, cwdDir, "windows", noPath); got != "custom/sing-box.exe" {
		t.Fatalf("explicit path: got %q", got)
	}

	// Falls back to PATH when neither exeDir nor cwd has sing-box.
	fromPath := func(name string) (string, error) {
		if name != "sing-box.exe" {
			t.Fatalf("unexpected lookup name %q", name)
		}
		return `C:\tools\sing-box.exe`, nil
	}
	if got := findCoreBinary("", exePath, cwdDir, "windows", fromPath); got != `C:\tools\sing-box.exe` {
		t.Fatalf("PATH fallback: got %q", got)
	}

	// Finds sing-box in current working directory (e.g. `go run .`).
	if err := os.WriteFile(cwdCore, []byte("stub"), 0600); err != nil {
		t.Fatal(err)
	}
	if got := findCoreBinary("", exePath, cwdDir, "windows", fromPath); got != cwdCore {
		t.Fatalf("cwd lookup: got %q, want %q", got, cwdCore)
	}

	// Prefers sing-box next to executable over cwd.
	if err := os.WriteFile(exeCore, []byte("stub"), 0600); err != nil {
		t.Fatal(err)
	}
	if got := findCoreBinary("", exePath, cwdDir, "windows", fromPath); got != exeCore {
		t.Fatalf("exeDir priority: got %q, want %q", got, exeCore)
	}
}

func TestHandlerCustomUIDir(t *testing.T) {
	uiDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(uiDir, "index.html"), []byte("live-ui-v1"), 0600); err != nil {
		t.Fatal(err)
	}
	app := &application{
		dir:   t.TempDir(),
		uiDir: uiDir,
		base:  "http://127.0.0.1:12345",
		token: "test-token",
	}
	h := app.handler()
	req := httptest.NewRequest("GET", "http://127.0.0.1:12345/", nil)
	req.AddCookie(&http.Cookie{Name: "routepanel_12345", Value: "test-token"})
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), "live-ui-v1") {
		t.Fatalf("unexpected response: %d %q", rec.Code, rec.Body.String())
	}

	// Updating the file on disk should be reflected immediately without restarting.
	if err := os.WriteFile(filepath.Join(uiDir, "index.html"), []byte("live-ui-v2"), 0600); err != nil {
		t.Fatal(err)
	}
	rec2 := httptest.NewRecorder()
	h.ServeHTTP(rec2, req)
	if rec2.Code != http.StatusOK || !strings.Contains(rec2.Body.String(), "live-ui-v2") {
		t.Fatalf("unexpected updated response: %d %q", rec2.Code, rec2.Body.String())
	}
}

func TestCompilePerformanceDefaults(t *testing.T) {
	p1, err := parseProfile("socks5://127.0.0.1:1080#S1")
	if err != nil {
		t.Fatal(err)
	}
	p2, err := parseProfile("hy2://pass@example.com:443?upmbps=50&downmbps=200&insecure=1#HY2")
	if err != nil {
		t.Fatal(err)
	}
	if p2.Outbound["up_mbps"] != 50 || p2.Outbound["down_mbps"] != 200 {
		t.Fatalf("expected hysteria2 bandwidth limits, got %v", p2.Outbound)
	}
	if tls, _ := p2.Outbound["tls"].(object); tls["insecure"] != true {
		t.Fatalf("expected insecure tls flag, got %v", tls)
	}

	doc := document{
		Name:    "test.conf",
		Text:    "[Rule]\nDOMAIN-SUFFIX,example.com,PROXY\nFINAL,DIRECT\n[URL Rewrite]\n^http://a.example/ https://b.example/ 302\n",
		Enabled: true,
	}
	s := state{
		Mode:             "rules",
		Capture:          "tun",
		ActiveDoc:        "test.conf",
		ActiveProfile:    p2.ID,
		Profiles:         []profile{p1, p2},
		Documents:        []document{doc},
		DisableHTTPProxy: true,
	}
	c := compile(s, 10808, 9090, "sec")

	if c.Config["log"].(object)["level"] != "warn" {
		t.Fatalf("expected warn log level by default, got %v", c.Config["log"])
	}
	dns := c.Config["dns"].(object)
	if dns["strategy"] != "ipv4_only" {
		t.Fatalf("unexpected dns config: %v", dns)
	}
	if _, hasOldCache := dns["independent_cache"]; hasOldCache {
		t.Fatalf("deprecated independent_cache must not be set: %v", dns)
	}
	route := c.Config["route"].(object)
	if _, hasFindProcess := route["find_process"]; hasFindProcess {
		t.Fatalf("find_process should not be enabled without process rules")
	}
	if c.HTTP.enabled() {
		t.Fatalf("expected HTTP proxy frontend to be disabled when DisableHTTPProxy is true")
	}
	// Check proxy selector has all profiles and defaults to p2.
	var proxySel object
	for _, ob := range c.Config["outbounds"].([]object) {
		if ob["tag"] == "proxy" {
			proxySel = ob
			break
		}
	}
	if proxySel == nil || proxySel["default"] != "node-"+p2.ID || len(proxySel["outbounds"].([]string)) != 2 {
		t.Fatalf("unexpected proxy selector: %v", proxySel)
	}

	// Enabling a PROCESS-NAME rule should turn on find_process in TUN mode.
	s.Documents[0].Text = "[Rule]\nPROCESS-NAME,chrome.exe,PROXY\nFINAL,DIRECT\n"
	s.DebugLog = true
	c2 := compile(s, 10808, 9090, "sec")
	if c2.Config["route"].(object)["find_process"] != true {
		t.Fatalf("expected find_process=true when PROCESS-NAME rule is present")
	}
	if c2.Config["log"].(object)["level"] != "debug" {
		t.Fatalf("expected debug log level when DebugLog=true")
	}
}

func TestSubscriptionCustomNamePreservedAndReset(t *testing.T) {
	app := &application{dir: t.TempDir()}
	p, err := parseProfile("socks5://1.2.3.4:1080#Germany-01")
	if err != nil {
		t.Fatal(err)
	}
	app.applySubscriptionProfiles("sub-1", []profile{p})
	if len(app.state.Profiles) != 1 || app.state.Profiles[0].OriginalName != "Germany-01" {
		t.Fatalf("unexpected initial profile: %+v", app.state.Profiles)
	}
	id := app.state.Profiles[0].ID

	// Rename server
	if _, err := app.apply(httptest.NewRequest("POST", "/api/action", nil), actionInput{
		Action: "rename-profile", ID: id, Name: "Мой быстрый DE",
	}); err != nil {
		t.Fatal(err)
	}
	if !app.state.Profiles[0].CustomName || app.state.Profiles[0].Name != "Мой быстрый DE" {
		t.Fatalf("expected custom name, got %+v", app.state.Profiles[0])
	}

	// Simulate subscription refresh where upstream renamed the node to Germany-02
	refreshed, err := parseProfile("socks5://1.2.3.4:1080#Germany-02")
	if err != nil {
		t.Fatal(err)
	}
	app.applySubscriptionProfiles("sub-1", []profile{refreshed})
	got := app.state.Profiles[0]
	if got.ID != id || got.Name != "Мой быстрый DE" || !got.CustomName || got.OriginalName != "Germany-02" {
		t.Fatalf("expected custom name preserved and original updated, got %+v", got)
	}

	// Reset server name back to subscription original
	if _, err := app.apply(httptest.NewRequest("POST", "/api/action", nil), actionInput{
		Action: "reset-profile-name", ID: id,
	}); err != nil {
		t.Fatal(err)
	}
	got = app.state.Profiles[0]
	if got.Name != "Germany-02" || got.CustomName {
		t.Fatalf("expected reset to Germany-02, got %+v", got)
	}
}

func TestCompactRulesPreservesOrder(t *testing.T) {
	in := []object{
		{"domain_suffix": []string{"a.com"}, "action": "route", "outbound": "direct"},
		{"domain_suffix": []string{"b.com"}, "action": "route", "outbound": "direct"},
		{"domain_suffix": []string{"c.com"}, "action": "route", "outbound": "proxy"},
		{"domain_suffix": []string{"d.com"}, "action": "route", "outbound": "direct"},
		{"action": "route", "outbound": "direct"}, // FINAL must not merge
	}
	out := compactRules(in)
	if len(out) != 4 {
		t.Fatalf("expected 4 compacted rules, got %d: %v", len(out), out)
	}
	if len(out[0]["domain_suffix"].([]string)) != 2 {
		t.Fatalf("expected first two direct rules merged, got %v", out[0])
	}
	if out[1]["outbound"] != "proxy" || out[2]["outbound"] != "direct" {
		t.Fatalf("rule order broken: %v", out)
	}
}

func TestParseNaiveProfiles(t *testing.T) {
	p1, err := parseProfile("naive+https://user:pass@naive.example.com:443?sni=cdn.example.com#NaiveHTTPS")
	if err != nil {
		t.Fatal(err)
	}
	if p1.Outbound["type"] != "naive" || p1.Outbound["username"] != "user" || p1.Outbound["password"] != "pass" || p1.Name != "NaiveHTTPS" {
		t.Fatalf("unexpected naive+https profile: %+v", p1)
	}
	p2, err := parseProfile("naive+quic://u:p@naive.example.com#NaiveQUIC")
	if err != nil {
		t.Fatal(err)
	}
	if p2.Outbound["type"] != "naive" || p2.Outbound["quic"] != true || fmt.Sprint(p2.Outbound["server_port"]) != "443" {
		t.Fatalf("unexpected naive+quic profile: %+v", p2)
	}
}

func TestCompileGlobalModeStripsAllRules(t *testing.T) {
	p1, err := parseProfile("socks5://203.0.113.10:1080#S1")
	if err != nil {
		t.Fatal(err)
	}
	doc := document{
		Name:    "rules.conf",
		Text:    "[General]\nalways-reject-url-rewrite = true\n[Proxy Group]\nG = select, DIRECT, S1\n[Rule]\nDOMAIN-SUFFIX,blocked.example,REJECT\nDOMAIN-SUFFIX,direct.example,DIRECT\nFINAL,DIRECT\n[URL Rewrite]\n^http://ad.example/ - reject\n",
		Enabled: true,
	}
	s := state{
		Mode:          "proxy",
		Capture:       "system",
		ActiveDoc:     "rules.conf",
		ActiveProfile: p1.ID,
		Profiles:      []profile{p1},
		Documents:     []document{doc},
	}
	c := compile(s, 10808, 9090, "sec")
	route := c.Config["route"].(object)
	if route["final"] != "proxy" {
		t.Fatalf("expected route.final=proxy in Global mode, got %v", route["final"])
	}
	for _, r := range route["rules"].([]object) {
		if r["domain_suffix"] != nil || r["domain"] != nil || r["domain_keyword"] != nil {
			t.Fatalf("user rule leaked into Global mode: %v", r)
		}
	}
	if c.HTTP.enabled() {
		t.Fatalf("URL rewrite leaked into Global mode")
	}
	dns := c.Config["dns"].(object)
	if dns["final"] != "dns-remote" || dns["strategy"] != "ipv4_only" {
		t.Fatalf("expected remote DoH DNS with ipv4_only in Global mode, got %v", dns)
	}
}

func TestCompileTUNNoLoopAndNoLeaks(t *testing.T) {
	p1, err := parseProfile("http://user:pass@198.51.100.42:8000#Proxy1")
	if err != nil {
		t.Fatal(err)
	}
	s := state{
		Mode:          "proxy",
		Capture:       "tun",
		ActiveProfile: p1.ID,
		Profiles:      []profile{p1},
	}
	c := compile(s, 10808, 9090, "sec")
	route := c.Config["route"].(object)
	if route["auto_detect_interface"] != true {
		t.Fatalf("expected auto_detect_interface=true in TUN mode")
	}
	var tun object
	for _, in := range c.Config["inbounds"].([]object) {
		if in["tag"] == "tun-in" {
			tun = in
			break
		}
	}
	if tun == nil {
		t.Fatalf("missing tun-in inbound")
	}
	if tun["stack"] != "mixed" {
		t.Fatalf("expected default TUN stack=mixed, got %v", tun["stack"])
	}
	excludes, _ := tun["route_exclude_address"].([]string)
	hasServerExclude := false
	for _, ex := range excludes {
		if ex == "198.51.100.42/32" {
			hasServerExclude = true
		}
	}
	if !hasServerExclude {
		t.Fatalf("expected proxy server IP excluded from TUN, got %v", excludes)
	}
	var hasIPv6Reject, hasQuicReject bool
	for _, r := range route["rules"].([]object) {
		if r["ip_version"] == 6 && r["action"] == "reject" {
			hasIPv6Reject = true
		}
		if r["protocol"] == "quic" && r["action"] == "reject" {
			hasQuicReject = true
		}
	}
	if !hasIPv6Reject || !hasQuicReject {
		t.Fatalf("expected IPv6 and QUIC reject rules, got %v", route["rules"])
	}
	var nodeOb object
	for _, ob := range c.Config["outbounds"].([]object) {
		if ob["tag"] == "node-"+p1.ID {
			nodeOb = ob
			break
		}
	}
	if nodeOb == nil || nodeOb["tcp_keep_alive"] != "30s" {
		t.Fatalf("expected tcp_keep_alive=30s on outbound, got %v", nodeOb)
	}
}

func TestSingBoxCheckCompiledConfigs(t *testing.T) {
	singBox, err := filepath.Abs("sing-box.exe")
	if err != nil {
		t.Fatalf("resolve sing-box.exe: %v", err)
	}
	if _, err := os.Stat(singBox); err != nil {
		t.Skip("sing-box.exe not present in working directory")
	}
	p1 := profile{
		ID:       "p1",
		Name:     "Test HTTP",
		Outbound: object{"type": "http", "server": "198.51.100.42", "server_port": 8080},
	}
	conf := strings.Join([]string{
		"[General]",
		"dns-server = system",
		"",
		"[Rule]",
		"# @group name=DirectGroup policy=DIRECT enabled=1",
		"DOMAIN-SUFFIX,bank.example,DIRECT",
		"# @endgroup",
		"# @group name=ProxyGroup policy=PROXY enabled=1",
		"DOMAIN-SUFFIX,video.example,PROXY",
		"# @endgroup",
		"FINAL,PROXY",
	}, "\n")
	cases := []struct {
		mode    string
		capture string
	}{
		{"rules", "system"},
		{"rules", "tun"},
		{"proxy", "system"},
		{"proxy", "tun"},
		{"direct", "system"},
	}
	tmp := t.TempDir()
	for _, tc := range cases {
		t.Run(tc.mode+"_"+tc.capture, func(t *testing.T) {
			s := state{
				Mode:          tc.mode,
				Capture:       tc.capture,
				ActiveProfile: p1.ID,
				Profiles:      []profile{p1},
				ActiveDoc:     "test.conf",
				Documents:     []document{{Name: "test.conf", Text: conf, Enabled: true}},
			}
			c := compile(s, 10808, 9090, "sec")
			data, err := json.MarshalIndent(c.Config, "", "  ")
			if err != nil {
				t.Fatalf("marshal config: %v", err)
			}
			cfgPath := filepath.Join(tmp, tc.mode+"_"+tc.capture+".json")
			if err := os.WriteFile(cfgPath, data, 0600); err != nil {
				t.Fatalf("write config: %v", err)
			}
			cmd := exec.Command(singBox, "check", "-c", cfgPath)
			out, err := cmd.CombinedOutput()
			if err != nil {
				t.Fatalf("sing-box check failed: %v\noutput:\n%s\nconfig:\n%s", err, string(out), string(data))
			}
		})
	}
}

func TestCompileHTTPProxyTUNAndDisabledRulesDoc(t *testing.T) {
	httpProf := profile{
		ID:       "http1",
		Name:     "HTTP Exit",
		Outbound: object{"type": "http", "server": "198.51.100.42", "server_port": 3128},
	}
	vlessProf, err := parseProfile("vless://18849be5-60be-468f-ad9c-9f60b0d70555@198.51.100.43:443?encryption=none&security=tls&sni=example.com#VLESS")
	if err != nil {
		t.Fatal(err)
	}
	conf := strings.Join([]string{
		"[General]",
		"dns-server = system,94.140.14.14,94.140.15.15",
		"[Rule]",
		"DOMAIN-SUFFIX,direct.example,DIRECT",
		"FINAL,PROXY",
	}, "\n")

	singBox, _ := filepath.Abs("sing-box.exe")
	_, hasSingBox := os.Stat(singBox)
	tmp := t.TempDir()

	// 1. HTTP proxy in TUN mode (both rules and proxy): DoH remote DNS (not UDP), ipv4_only,
	// hijack-dns before UDP reject, ip_is_private before UDP reject.
	for _, mode := range []string{"rules", "proxy"} {
		t.Run("http_tun_"+mode, func(t *testing.T) {
			s := state{
				Mode:          mode,
				Capture:       "tun",
				DNSStrategy:   "prefer_ipv4",
				ActiveProfile: httpProf.ID,
				Profiles:      []profile{httpProf},
				ActiveDoc:     "rules.conf",
				Documents:     []document{{Name: "rules.conf", Text: conf, Enabled: true}},
			}
			c := compile(s, 10808, 9090, "sec")
			dns := c.Config["dns"].(object)
			if dns["strategy"] != "ipv4_only" {
				t.Fatalf("expected dns.strategy=ipv4_only for HTTP proxy in TUN, got %v", dns["strategy"])
			}
			if dns["final"] != "dns-remote" {
				t.Fatalf("expected dns.final=dns-remote, got %v", dns["final"])
			}
			var remoteSrv object
			for _, srv := range dns["servers"].([]object) {
				if srv["tag"] == "dns-remote" {
					remoteSrv = srv
					break
				}
			}
			if remoteSrv == nil || remoteSrv["detour"] != "proxy" || (remoteSrv["type"] != "https" && remoteSrv["type"] != "tls") {
				t.Fatalf("expected TCP DoH/DoT dns-remote with detour=proxy, got %v", remoteSrv)
			}
			rules := c.Config["route"].(object)["rules"].([]object)
			hijackIdx, privateIdx, udpRejectIdx := -1, -1, -1
			for i, r := range rules {
				if r["action"] == "hijack-dns" && hijackIdx == -1 {
					hijackIdx = i
				}
				if r["type"] == "logical" && r["outbound"] == "direct" && privateIdx == -1 {
					privateIdx = i
				}
				if r["network"] == "udp" && r["action"] == "reject" && udpRejectIdx == -1 {
					udpRejectIdx = i
				}
			}
			if hijackIdx < 0 || privateIdx < 0 || udpRejectIdx < 0 {
				t.Fatalf("expected hijack-dns (%d), ip_is_private (%d), and udp reject (%d)", hijackIdx, privateIdx, udpRejectIdx)
			}
			if !(hijackIdx < udpRejectIdx && privateIdx < udpRejectIdx) {
				t.Fatalf("expected hijack-dns (%d) and ip_is_private (%d) before udp reject (%d)", hijackIdx, privateIdx, udpRejectIdx)
			}
			if hasSingBox == nil {
				data, err := json.MarshalIndent(c.Config, "", "  ")
				if err != nil {
					t.Fatal(err)
				}
				cfgPath := filepath.Join(tmp, "http_tun_"+mode+".json")
				if err := os.WriteFile(cfgPath, data, 0600); err != nil {
					t.Fatal(err)
				}
				if out, err := exec.Command(singBox, "check", "-c", cfgPath).CombinedOutput(); err != nil {
					t.Fatalf("sing-box check failed: %v\n%s", err, string(out))
				}
			}
		})
	}

	// 2. UDP-capable proxy (VLESS): must NOT add blanket network=udp reject.
	t.Run("vless_tun_keeps_udp", func(t *testing.T) {
		s := state{
			Mode:          "rules",
			Capture:       "tun",
			ActiveProfile: vlessProf.ID,
			Profiles:      []profile{vlessProf},
			ActiveDoc:     "rules.conf",
			Documents:     []document{{Name: "rules.conf", Text: conf, Enabled: true}},
		}
		c := compile(s, 10808, 9090, "sec")
		for _, r := range c.Config["route"].(object)["rules"].([]object) {
			if r["network"] == "udp" && r["port"] == nil && r["action"] == "reject" {
				t.Fatalf("UDP-capable VLESS outbound must not reject all UDP: %v", r)
			}
		}
	})

	// 3. Disabled active rules document (Enabled: false): must NOT apply its rules.
	t.Run("disabled_active_doc_ignored", func(t *testing.T) {
		s := state{
			Mode:          "rules",
			Capture:       "tun",
			ActiveProfile: httpProf.ID,
			Profiles:      []profile{httpProf},
			ActiveDoc:     "rules.conf",
			Documents:     []document{{Name: "rules.conf", Text: conf, Enabled: false}},
		}
		c := compile(s, 10808, 9090, "sec")
		for _, r := range c.Config["route"].(object)["rules"].([]object) {
			if sfx, ok := r["domain_suffix"].([]string); ok {
				for _, d := range sfx {
					if d == "direct.example" {
						t.Fatalf("rules from disabled ActiveDoc must not be applied: %v", r)
					}
				}
			}
		}
	})
}

func TestFullBackupExportImportRoundTrip(t *testing.T) {
	p1, err := parseProfile("http://user:pass@198.51.100.42:3128#Frankfurt")
	if err != nil {
		t.Fatal(err)
	}
	p1.OriginalName = p1.Name
	p2, err := parseProfile("vless://18849be5-60be-468f-ad9c-9f60b0d70555@198.51.100.43:443?encryption=none&security=tls&sni=example.com#VLESS")
	if err != nil {
		t.Fatal(err)
	}
	p2.OriginalName = p2.Name

	orig := state{
		Profiles: []profile{p1, p2},
		Subscriptions: []subscription{
			{ID: "sub-1", Name: "MySub", URL: "https://example.com/sub", Usage: "upload=1; download=2", Updated: "2026-12-20T10:00:00Z"},
		},
		Documents: []document{
			{Name: "rules.conf", Text: "[General]\nipv6 = false\n[Rule]\nDOMAIN-SUFFIX,tbank.ru,DIRECT\nFINAL,PROXY\n", Enabled: true},
			{Name: "backup.conf", Text: "[Rule]\nFINAL,DIRECT\n", Enabled: false},
		},
		Modules: []document{
			{Name: "extra.module", Text: "[Rule]\nDOMAIN,ads.example,REJECT\n", Enabled: true},
		},
		ActiveDoc:        "rules.conf",
		ActiveProfile:    p2.ID,
		Mode:             "rules",
		Capture:          "tun",
		DebugLog:         true,
		DisableHTTPProxy: true,
		DNSStrategy:      "ipv4_only",
		TUNStack:         "gvisor",
		TUNMTU:           1500,
		SelectedMembers:  map[string]string{"ProxyGroup": "node-" + p1.ID},
		Theme:            "dark",
		AutoStart:        true,
		SubUpdateHours:   6,
		AppIcon:          "blue",
	}

	dir := t.TempDir()
	app := &application{dir: dir, state: orig}
	if err := app.save(); err != nil {
		t.Fatal(err)
	}

	// 1. Export full backup JSON.
	exported, err := app.exportBackupJSON()
	if err != nil {
		t.Fatalf("exportBackupJSON: %v", err)
	}

	// 2. Wipe/mutate in-memory state and state.json on disk.
	app.state = state{
		Mode:    "direct",
		Capture: "local",
		Theme:   "light",
		AppIcon: "dark",
		Documents: []document{
			{Name: "stale.conf", Text: "[Rule]\nFINAL,DIRECT\n", Enabled: true},
		},
	}
	if err := app.save(); err != nil {
		t.Fatal(err)
	}

	// 3. Reject invalid JSON and unrelated JSON objects with clear errors.
	if _, err := app.importBackupJSON([]byte("not-json")); err == nil {
		t.Fatalf("expected error on invalid JSON")
	}
	if _, err := app.importBackupJSON([]byte(`{"hello":"world"}`)); err == nil {
		t.Fatalf("expected error on unrelated JSON object")
	}

	// 4. Import exported backup and verify 1-to-1 restoration (in memory AND persisted to state.json).
	res, err := app.importBackupJSON(exported)
	if err != nil {
		t.Fatalf("importBackupJSON: %v", err)
	}
	if res["profiles"] != 2 || res["subscriptions"] != 1 || res["documents"] != 2 {
		t.Fatalf("unexpected import counts: %v", res)
	}

	reloaded := &application{dir: dir}
	if err := reloaded.load(); err != nil {
		t.Fatalf("reload state.json: %v", err)
	}
	// Compare JSON-normalized structs (handles uint64 vs float64 in Outbound map after JSON round-trip).
	wantJSON, _ := json.Marshal(orig)
	gotMemJSON, _ := json.Marshal(app.state)
	gotDiskJSON, _ := json.Marshal(reloaded.state)
	var wantObj, gotMemObj, gotDiskObj any
	_ = json.Unmarshal(wantJSON, &wantObj)
	_ = json.Unmarshal(gotMemJSON, &gotMemObj)
	_ = json.Unmarshal(gotDiskJSON, &gotDiskObj)
	if !reflect.DeepEqual(wantObj, gotMemObj) {
		t.Fatalf("in-memory state mismatch after import:\nwant: %s\ngot:  %s", wantJSON, gotMemJSON)
	}
	if !reflect.DeepEqual(wantObj, gotDiskObj) {
		t.Fatalf("persisted state.json mismatch after import:\nwant: %s\ngot:  %s", wantJSON, gotDiskJSON)
	}
}

func TestParseXrayJSONArray(t *testing.T) {
	sample := `[
		{"remarks":"EU Auto #1","outbounds":[{"tag":"proxy","protocol":"vless","settings":{"vnext":[{"address":"89.34.64.168","port":443,"users":[{"id":"11111111-1111-1111-1111-111111111111","flow":"xtls-rprx-vision"}]}]},"streamSettings":{"network":"tcp","security":"reality","realitySettings":{"serverName":"example.net","publicKey":"PUBKEY","shortId":"abcd","fingerprint":"firefox"}}}]},
		{"remarks":"EU Auto #2","outbounds":[{"tag":"proxy","protocol":"hysteria","settings":{"address":"89.34.64.43","port":443,"version":2},"streamSettings":{"network":"hysteria","hysteriaSettings":{"version":2,"auth":"secretpass"},"security":"tls","tlsSettings":{"serverName":"cdn.example.net","alpn":["h3"]}}}]},
		{"remarks":"Decoy","outbounds":[{"tag":"proxy","protocol":"vless","settings":{"vnext":[{"address":"google.com","port":443,"users":[{"id":"22222222-2222-2222-2222-222222222222"}]}]}}]}
	]`
	profiles, rejected := parseProfiles(sample)
	if rejected != 0 || len(profiles) != 3 {
		t.Fatalf("expected 3 parsed profiles, got %d (rejected %d)", len(profiles), rejected)
	}
	if profiles[0].Outbound["type"] != "vless" || profiles[0].Outbound["server"] != "89.34.64.168" {
		t.Fatalf("unexpected vless outbound: %+v", profiles[0].Outbound)
	}
	if profiles[1].Outbound["type"] != "hysteria2" || profiles[1].Outbound["server"] != "89.34.64.43" || profiles[1].Outbound["password"] != "secretpass" {
		t.Fatalf("unexpected hysteria2 outbound: %+v", profiles[1].Outbound)
	}
	if !isDummyProfile(profiles[2]) || isDummyProfile(profiles[0]) || isDummyProfile(profiles[1]) {
		t.Fatalf("dummy profile detection failed")
	}
}
