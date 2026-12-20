package main

import (
	"context"
	"os"
	"reflect"
	"strings"
	"testing"
)

func TestEditDNSPreservesUnrelatedConfig(t *testing.T) {
	const old = "\uFEFF[General]\r\n# Keep this note\r\nipv6 = TRUE\r\nDNS-Server = system\r\n" +
		"dns-server = 1.1.1.1\r\n\r\n[Host]\r\nfoo.example.org=127.0.0.1\r\n[Rule]\r\nFINAL,DIRECT\r\n"
	const expected = "\uFEFF[General]\r\nfallback-dns-server = tls://example.org\r\n# Keep this note\r\nipv6 = TRUE\r\n" +
		"\r\n[Host]\r\nfoo.example.org=127.0.0.1\r\n[Rule]\r\nFINAL,DIRECT\r\n"
	output := updateDNSText(old, map[string]string{"dns-server": "", "fallback-dns-server": "tls://example.org"})
	if output != expected {
		t.Fatalf("unexpected DNS edit: %q", output)
	}
}

func TestEditHostPreservesOtherSections(t *testing.T) {
	const old = "\uFEFF[Host]\r\n# Keep this note\r\nexample.org = 192.0.2.1\r\n[Rule]\r\nFINAL,DIRECT\r\n"
	const next = "example.org = 192.0.2.2, 2001:db8::1"
	app := &application{dir: t.TempDir(), state: state{Documents: []document{{Name: "test.conf", Text: old}}}}
	if err := app.saveHost("test.conf", "example.org = 192.0.2.1", "example.org", "192.0.2.2, 2001:db8::1"); err != nil {
		t.Fatal(err)
	}
	if got := app.state.Documents[0].Text; got != strings.Replace(old, "example.org = 192.0.2.1", next, 1) {
		t.Fatalf("unexpected host edit: %q", got)
	}
	if err := app.saveHost("test.conf", next, "", ""); err != nil {
		t.Fatal(err)
	}
	if got := app.state.Documents[0].Text; got != strings.Replace(old, "example.org = 192.0.2.1\r\n", "", 1) {
		t.Fatalf("unexpected host removal: %q", got)
	}
}

func TestProfileEditorPreservesImportedFields(t *testing.T) {
	original := mustProfile(t, "vless://18849be5-60be-468f-ad9c-9f60b0d70555@old.example:443?security=tls&type=ws&path=%2Fedge&host=front.example&ed=2048#Old")
	oldHeaders := original.Outbound["transport"].(object)["headers"].(object)
	oldHeaders["X-Existing"] = "untouched"
	original.Outbound["connect_timeout"] = "3s"
	updated, err := updateProfile(original, "New", profileEdit{Type: "vless", Fields: map[string]string{
		"server": "new.example", "server_port": "8443", "tls": "tls", "server_name": "front.example",
		"transport": "ws", "path": "/new", "transport_host": "front.example",
		"max_early_data": "2048", "early_data_header_name": "Sec-WebSocket-Protocol",
	}})
	if err != nil {
		t.Fatal(err)
	}
	if updated.ID != original.ID || updated.Outbound["uuid"] != original.Outbound["uuid"] ||
		updated.Outbound["connect_timeout"] != "3s" || updated.Outbound["server_port"] != uint64(8443) {
		t.Fatal("editing lost part of the existing profile")
	}
	next := updated.Outbound["transport"].(object)
	if next["path"] != "/new" || next["headers"].(object)["X-Existing"] != "untouched" {
		t.Fatal("WebSocket parameters did not round-trip")
	}
	if original.Outbound["transport"].(object)["path"] != "/edge" {
		t.Fatal("editing modified the old nested profile")
	}
	if binary := os.Getenv("ROUTEPANEL_TEST_CORE"); binary != "" {
		if err := (&application{binary: binary}).checkProfile(context.Background(), updated); err != nil {
			t.Fatal(err)
		}
	}
}

func TestProxyGroupEditorPreservesConfigurationAndSubscriptionOrder(t *testing.T) {
	const source = "[Proxy Group]\r\ngoogle = fallback, old, interval=300, ignored=retain\r\n\r\n[Rule]\r\nDOMAIN,example.com,GOOGLE\r\nFINAL,DIRECT\r\n"
	group := documentGroups(source)[0]
	group.Members = []string{"sub-id", "old"}
	group.Options["use"] = "true"
	group.Options["policy-regex-filter"] = "^Fast"
	group.Options["timeout"] = "8"
	updated, err := updateGroupText(source, strings.Split(source, "\n"), group)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(updated, "ignored=retain\r\n\r\n[Rule]\r\nDOMAIN,example.com,GOOGLE\r\nFINAL,DIRECT\r\n") {
		t.Fatal("unrelated config text was lost")
	}
	if _, err := updateGroupText(updated, strings.Split(updated, "\n"), group); err == nil {
		t.Fatal("accepted a stale group edit")
	}
	updated = strings.ReplaceAll(updated, ", ignored=retain", "")
	s := state{
		Mode: "rules", Capture: "local", ActiveDoc: "settings.conf",
		Documents:     []document{{Name: "settings.conf", Text: updated, Enabled: true}},
		Subscriptions: []subscription{{ID: "sub-id", Name: "Subscription"}},
		Profiles: []profile{
			{ID: "old", Name: "Old", Outbound: object{"type": "socks"}},
			{ID: "filtered", Name: "Slow", Source: "sub-id", Outbound: object{"type": "socks"}},
			{ID: "candidate", Name: "Fast", Source: "sub-id", Outbound: object{"type": "socks"}},
		},
	}
	result := compile(s, 10000, 10001, "test")
	if len(result.RouteIssues) > 0 || len(result.Fallbacks) != 1 {
		t.Fatalf("group did not compile: %v", result.RouteIssues)
	}
	if got := result.Fallbacks[0].Members; !reflect.DeepEqual(got, []string{"node-candidate", "node-old"}) {
		t.Fatalf("wrong fallback order and filter: %v", got)
	}
	if result.Fallbacks[0].Timeout.Seconds() != 8 {
		t.Fatal("timeout was not applied")
	}
}

func TestProxyChainValidation(t *testing.T) {
	server := profile{ID: "one", Outbound: object{"detour": "node-two"}}
	middle := profile{ID: "two", Outbound: object{"detour": "node-three"}}
	exit := profile{ID: "three", Outbound: object{}}
	profiles := []profile{server, middle, exit}
	if err := validateProxyChain(server, profiles); err != nil {
		t.Fatal(err)
	}
	exit.Outbound["detour"] = "node-one"
	if err := validateProxyChain(server, profiles); err == nil {
		t.Fatal("proxy chain with a cycle was accepted")
	}
}
