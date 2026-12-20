package main

import (
	"context"
	"net/netip"
	"os"
	"strings"
	"testing"
)

func TestRuleGroupsLifecycle(t *testing.T) {
	initial := "[General]\ndns-server = system\n\n[Rule]\nGEOIP,RU,DIRECT,no-resolve\nFINAL,PROXY\n"

	// 1. Add domains to a new group "Банки" -> DIRECT.
	updated, added, err := addRulesToGroupText(initial, "Банки", "DIRECT", "bank", []ruleEntry{
		{Kind: "DOMAIN-SUFFIX", Value: "tbank.ru"},
		{Kind: "DOMAIN-SUFFIX", Value: "tcdn.ru"},
		{Kind: "DOMAIN-SUFFIX", Value: "TBANK.RU"}, // duplicate should be deduped
	})
	if err != nil {
		t.Fatal(err)
	}
	if added != 2 {
		t.Fatalf("expected 2 unique rules added, got %d", added)
	}
	parsed := parseRuleGroups(updated)
	if len(parsed.Groups) != 1 || parsed.Groups[0].Name != "Банки" || !parsed.Groups[0].Enabled || len(parsed.Groups[0].Rules) != 2 {
		t.Fatalf("unexpected parsed groups: %+v", parsed.Groups)
	}
	if len(parsed.Ungrouped) != 2 {
		t.Fatalf("expected 2 ungrouped rules preserved, got %+v", parsed.Ungrouped)
	}

	// 2. Toggle group OFF -> lines inside should be commented out, so compile() ignores them.
	disabled, err := toggleRuleGroupText(updated, "Банки", false)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(disabled, "# DOMAIN-SUFFIX,tbank.ru,DIRECT") {
		t.Fatalf("expected disabled group rules to be commented out:\n%s", disabled)
	}
	parsedDisabled := parseRuleGroups(disabled)
	if len(parsedDisabled.Groups) != 1 || parsedDisabled.Groups[0].Enabled || len(parsedDisabled.Groups[0].Rules) != 2 {
		t.Fatalf("disabled group should still parse its 2 rules: %+v", parsedDisabled.Groups)
	}

	// 3. Toggle group back ON and change policy to PROXY.
	reEnabled, err := upsertRuleGroupText(disabled, "Банки", ruleGroup{
		Name:    "Банки",
		Policy:  "PROXY",
		Enabled: true,
		Icon:    "bank",
		Rules:   parsedDisabled.Groups[0].Rules,
	})
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(reEnabled, "\nDOMAIN-SUFFIX,tbank.ru,PROXY\n") {
		t.Fatalf("expected policy updated to PROXY:\n%s", reEnabled)
	}

	// 4. Delete group -> ungrouped rules remain intact.
	deleted, err := deleteRuleGroupText(reEnabled, "Банки")
	if err != nil {
		t.Fatal(err)
	}
	parsedAfterDelete := parseRuleGroups(deleted)
	if len(parsedAfterDelete.Groups) != 0 || len(parsedAfterDelete.Ungrouped) != 2 {
		t.Fatalf("unexpected state after delete: %+v", parsedAfterDelete)
	}
}

func TestBaseDomainAndRecorder(t *testing.T) {
	cases := map[string]string{
		"api.tbank.ru":      "tbank.ru",
		"id.sber.co.uk":     "sber.co.uk",
		"sub.site.com.ru":   "site.com.ru",
		"tbank.ru":          "tbank.ru",
		"192.168.1.1":       "192.168.1.1",
	}
	for in, want := range cases {
		if got := baseDomain(in); got != want {
			t.Fatalf("baseDomain(%q) = %q, want %q", in, got, want)
		}
	}

	rec := newDomainRecorder()
	labels := map[string]string{"direct": "Напрямую", "proxy": "Прокси"}
	// Disabled by default: must ignore log lines until explicitly enabled.
	rec.observeLogLine("INFO[0001] [101 0ms] inbound/mixed[mixed-in]: inbound connection to ignored.example.com:443", labels)
	if len(rec.snapshot(0)) != 0 {
		t.Fatalf("expected recorder to be disabled by default")
	}
	rec.setEnabled(true)
	rec.observeLogLine("INFO[0001] [101 0ms] inbound/mixed[mixed-in]: inbound connection to api.tbank.ru:443", labels)
	rec.observeLogLine("INFO[0001] [101 1ms] outbound/direct[direct]: outbound connection to api.tbank.ru:443", labels)
	rec.observeLogLine("INFO[0002] [102 0ms] outbound/socks[proxy]: outbound connection to id.tbank.ru:443", labels)

	groups := rec.snapshot(0)
	if len(groups) != 1 || groups[0].Base != "tbank.ru" || len(groups[0].Hosts) != 2 {
		t.Fatalf("unexpected recorded groups: %+v", groups)
	}
	rec.reset()
	if len(rec.snapshot(0)) != 0 {
		t.Fatalf("expected recorder to be empty after reset")
	}
}

func TestDomainRecorderConnectionsCapture(t *testing.T) {
	rec := newDomainRecorder()
	labels := map[string]string{"direct": "Напрямую", "proxy": "Прокси"}
	sample := object{
		"connections": []any{
			map[string]any{
				"id":       "c-1",
				"metadata": map[string]any{"host": "gemini.google.com"},
				"chains":   []any{"proxy"},
			},
			map[string]any{
				"id":       "c-2",
				"metadata": map[string]any{"sniffHost": "www.youtube.com"},
				"chains":   []any{"direct"},
			},
		},
	}

	// Disabled by default: must ignore /connections snapshots.
	rec.observeConnections(sample, labels)
	if len(rec.snapshot(0)) != 0 {
		t.Fatalf("expected recorder to ignore connections when disabled")
	}

	rec.setEnabled(true)
	rec.observeConnections(sample, labels)
	// Duplicate poll of same connection IDs must not inflate hits.
	rec.observeConnections(sample, labels)

	groups := rec.snapshot(0)
	if len(groups) != 2 {
		t.Fatalf("expected 2 domain groups, got %+v", groups)
	}
	byBase := make(map[string]recordedDomainGroup, len(groups))
	for _, g := range groups {
		byBase[g.Base] = g
	}
	if g := byBase["google.com"]; g.TotalHits != 1 || g.LastRoute != "Прокси" {
		t.Fatalf("unexpected google.com entry: %+v", g)
	}
	if g := byBase["youtube.com"]; g.TotalHits != 1 || g.LastRoute != "Напрямую" {
		t.Fatalf("unexpected youtube.com entry: %+v", g)
	}

	// A new connection ID for the same host increments hits.
	rec.observeConnections(object{
		"connections": []any{
			map[string]any{
				"id":       "c-3",
				"metadata": map[string]any{"host": "gemini.google.com"},
				"chains":   []any{"proxy"},
			},
		},
	}, labels)
	for _, g := range rec.snapshot(0) {
		if g.Base == "google.com" && g.TotalHits != 2 {
			t.Fatalf("expected google.com hits=2 after new conn ID, got %d", g.TotalHits)
		}
	}
}

func TestWireGuardAndGeositeCompile(t *testing.T) {
	// 1. Parse wg:// URL
	wgURL := "wg://PRIVKEY123@1.2.3.4:51820?publickey=PUBKEY456&address=10.0.0.2/32&mtu=1280&reserved=1,2,3#WG-URL"
	p1, err := parseProfile(wgURL)
	if err != nil {
		t.Fatal(err)
	}
	if p1.Name != "WG-URL" || p1.Outbound["type"] != "wireguard" || p1.Outbound["mtu"] != 1280 {
		t.Fatalf("unexpected wg url profile: %+v", p1)
	}

	// 2. Parse standard WireGuard .conf
	wgConf := "[Interface]\nPrivateKey = PRIVCONF\nAddress = 10.66.66.2/32, fd42:42:42::2/128\nMTU = 1420\n\n[Peer]\nPublicKey = PUBCONF\nEndpoint = 5.6.7.8:51820\nAllowedIPs = 0.0.0.0/0, ::/0\n"
	parsed, rejected := parseProfiles(wgConf)
	if rejected != 0 || len(parsed) != 1 || parsed[0].Outbound["type"] != "wireguard" {
		t.Fatalf("unexpected wg conf parse: %+v, rejected=%d", parsed, rejected)
	}

	// 3. Compile WireGuard + GEOSITE into sing-box config
	doc := document{
		Name:    "geo.conf",
		Text:    "[Rule]\nGEOSITE,category-ru,DIRECT\nGEOSITE,youtube,PROXY\nFINAL,PROXY\n",
		Enabled: true,
	}
	s := state{
		Mode:          "rules",
		Capture:       "system",
		ActiveDoc:     "geo.conf",
		ActiveProfile: p1.ID,
		Profiles:      []profile{p1},
		Documents:     []document{doc},
	}
	c := compile(s, 10808, 9090, "sec")
	if len(c.RouteIssues) != 0 {
		t.Fatalf("unexpected route issues: %v", c.RouteIssues)
	}
	endpoints, ok := c.Config["endpoints"].([]object)
	if !ok || len(endpoints) != 1 || endpoints[0]["type"] != "wireguard" || endpoints[0]["tag"] != "node-"+p1.ID {
		t.Fatalf("expected 1 wireguard endpoint, got %v", c.Config["endpoints"])
	}
	if len(c.Sets) != 2 || !strings.Contains(c.Sets[0]["url"].(string), "geosite-category-ru.srs") {
		t.Fatalf("expected 2 geosite rule sets, got %v", c.Sets)
	}
}

func TestImplicitPolicyRuleGroup(t *testing.T) {
	conf := "[Rule]\nDOMAIN-SUFFIX,google.com,GOOGLE\nDOMAIN-SUFFIX,googleapis.com,GOOGLE\nGEOIP,RU,DIRECT,no-resolve\nFINAL,PROXY\n"
	parsed := parseRuleGroups(conf)
	if len(parsed.Groups) != 1 || parsed.Groups[0].Name != "GOOGLE" || !parsed.Groups[0].Implicit || !parsed.Groups[0].Enabled || len(parsed.Groups[0].Rules) != 2 {
		t.Fatalf("expected implicit GOOGLE group with 2 rules, got %+v", parsed.Groups)
	}
	if len(parsed.Ungrouped) != 2 {
		t.Fatalf("expected 2 ungrouped rules, got %+v", parsed.Ungrouped)
	}

	off, err := toggleRuleGroupText(conf, "GOOGLE", false)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(off, "# @off DOMAIN-SUFFIX,google.com,GOOGLE") {
		t.Fatalf("expected @off comments:\n%s", off)
	}
	parsedOff := parseRuleGroups(off)
	if len(parsedOff.Groups) != 1 || parsedOff.Groups[0].Enabled || len(parsedOff.Groups[0].Rules) != 2 {
		t.Fatalf("expected disabled GOOGLE group with 2 rules preserved, got %+v", parsedOff.Groups)
	}

	on, err := toggleRuleGroupText(off, "GOOGLE", true)
	if err != nil {
		t.Fatal(err)
	}
	if strings.Contains(on, "# @off ") || !strings.Contains(on, "DOMAIN-SUFFIX,google.com,GOOGLE") {
		t.Fatalf("expected GOOGLE re-enabled:\n%s", on)
	}
}

func TestSecurityPublicAddrFilter(t *testing.T) {
	blocked := []string{
		"127.0.0.1", "::1", "0.0.0.0", "10.0.0.1", "172.16.5.4",
		"192.168.1.1", "169.254.169.254", "100.64.1.1", "198.18.0.1",
		"192.0.2.1", "224.0.0.1", "255.255.255.255", "fe80::1", "fc00::1",
	}
	for _, raw := range blocked {
		addr := netip.MustParseAddr(raw)
		if isPublicGlobalAddr(addr) {
			t.Fatalf("expected %s to be blocked as non-public", raw)
		}
	}
	allowed := []string{"1.1.1.1", "8.8.8.8", "185.220.101.42", "2606:4700:4700::1111"}
	for _, raw := range allowed {
		addr := netip.MustParseAddr(raw)
		if !isPublicGlobalAddr(addr) {
			t.Fatalf("expected %s to be allowed as public", raw)
		}
	}
}

func TestDeletedServerFallbackAndWireGuardEdit(t *testing.T) {
	p1, err := parseProfile("socks5://127.0.0.1:1080#MainProxy")
	if err != nil {
		t.Fatal(err)
	}
	// Rule references a deleted server "OldDeletedServer" — should warn and fallback to PROXY, NOT block connecting!
	s := state{
		Mode:          "rules",
		Capture:       "local",
		ActiveDoc:     "rules.conf",
		ActiveProfile: p1.ID,
		Profiles:      []profile{p1},
		Documents: []document{{
			Name:    "rules.conf",
			Text:    "[Rule]\n# @group Сервис | OldDeletedServer | enabled=true | icon=globe\nDOMAIN-SUFFIX,example.com,OldDeletedServer\n# @endgroup\nFINAL,PROXY\n",
			Enabled: true,
		}},
	}
	c := compile(s, 10808, 9090, "sec")
	if len(c.RouteIssues) != 0 {
		t.Fatalf("deleted server in rule should not block connecting, got issues: %v", c.RouteIssues)
	}
	if len(c.Warnings) == 0 {
		t.Fatalf("expected warning for missing route policy")
	}

	// Test renamePolicyReferences updates group policy automatically.
	app := &application{state: s}
	app.renamePolicyReferences("OldDeletedServer", "MainProxy")
	if !strings.Contains(app.state.Documents[0].Text, "DOMAIN-SUFFIX,example.com,MainProxy") {
		t.Fatalf("expected policy reference updated to MainProxy:\n%s", app.state.Documents[0].Text)
	}

	// Test WireGuard updateProfile & checkProfile with real sing-box if available.
	wgUpdated, err := updateProfile(profile{ID: "wg1"}, "WG-Edited", profileEdit{
		Type: "wireguard",
		Fields: map[string]string{
			"server":          "1.2.3.4",
			"server_port":     "51820",
			"private_key":     "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
			"peer_public_key": "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=",
			"address":         "10.0.0.2/32",
			"mtu":             "1420",
		},
	})
	if err != nil {
		t.Fatalf("wireguard updateProfile failed: %v", err)
	}
	if binary := os.Getenv("ROUTEPANEL_TEST_CORE"); binary != "" {
		if err := (&application{binary: binary}).checkProfile(context.Background(), wgUpdated); err != nil {
			t.Fatalf("wireguard checkProfile failed: %v", err)
		}
	}
}
