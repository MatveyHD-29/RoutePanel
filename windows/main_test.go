package main

import (
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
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
		Name: "test.conf",
		Text: "[Rule]\nDOMAIN-SUFFIX,example.com,PROXY\nFINAL,DIRECT\n[URL Rewrite]\n^http://a.example/ https://b.example/ 302\n",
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

	if c.Config["log"].(object)["level"] != "info" {
		t.Fatalf("expected info log level by default, got %v", c.Config["log"])
	}
	dns := c.Config["dns"].(object)
	if dns["independent_cache"] != true || dns["strategy"] != "prefer_ipv4" {
		t.Fatalf("unexpected dns config: %v", dns)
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
