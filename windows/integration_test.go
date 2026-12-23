package main

import (
	"context"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func TestImportShadowrocketDocument(t *testing.T) {
	const source = "[General]\r\ndns-server = system\r\n[Rule]\r\nDOMAIN-SUFFIX,example.org,DIRECT\r\nIP-CIDR,10.0.0.0/8,REJECT,no-resolve\r\nFINAL,PROXY\r\n[Host]\r\nfoo.example.org=127.0.0.1\r\n[Script]\r\ntest = type=http-request,script-path=https://example.org/test.js\r\n"
	app := &application{dir: t.TempDir()}
	if err := app.load(); err != nil {
		t.Fatal(err)
	}
	if err := app.putDocument(document{Name: "example.conf", Text: source, Enabled: true}); err != nil {
		t.Fatal(err)
	}
	module := document{Name: "local.module", Text: "[Rule]\nDOMAIN,blocked.example,REJECT", Enabled: true}
	if err := app.putDocument(module); err != nil {
		t.Fatal(err)
	}
	app.state.Profiles = []profile{mustProfile(t, "socks5://127.0.0.1:1080#Example")}
	if err := app.save(); err != nil {
		t.Fatal(err)
	}
	if err := app.load(); err != nil {
		t.Fatal(err)
	}
	if app.state.Documents[0].Text != source {
		t.Fatal("source text changed")
	}
	c := compile(app.state, 10808, 9090, "preview")
	if len(c.RouteIssues) != 0 || len(c.Warnings) != 1 {
		t.Fatalf("issues %v, warnings %v", c.RouteIssues, c.Warnings)
	}
	rules := c.Config["route"].(object)["rules"].([]object)
	// First 5 rules are system rules (non-TUN): sniff, hijack-dns, ip_version=6->reject, udp:443->reject, quic->reject
	if len(rules) != 9 || rules[5]["action"] != "reject" || rules[8]["outbound"] != "proxy" {
		t.Fatalf("unexpected rules %v", rules)
	}
}

func mustProfile(t *testing.T, uri string) profile {
	t.Helper()
	p, err := parseProfile(uri)
	if err != nil {
		t.Fatal(err)
	}
	return p
}

func TestCoreRouting(t *testing.T) {
	binary := os.Getenv("ROUTEPANEL_TEST_CORE")
	if binary == "" {
		t.Skip("set ROUTEPANEL_TEST_CORE to test a real sing-box")
	}
	binary, err := filepath.Abs(binary)
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 25*time.Second)
	defer cancel()
	var healthReached atomic.Bool
	backend := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/health" {
			healthReached.Store(true)
			w.WriteHeader(http.StatusNoContent)
			return
		}
		_, _ = io.WriteString(w, "routepanel-test")
	}))
	defer backend.Close()
	_, backendPort, _ := net.SplitHostPort(strings.TrimPrefix(backend.URL, "http://"))
	vlessPort, _ := freePort()
	socksPort, _ := freePort()
	for socksPort == vlessPort {
		socksPort, _ = freePort()
	}
	const uuid = "18849be5-60be-468f-ad9c-9f60b0d70555"
	remote := object{"inbounds": []object{
		{"type": "vless", "listen": "127.0.0.1", "listen_port": vlessPort, "users": []object{{"uuid": uuid}}},
		{"type": "socks", "listen": "127.0.0.1", "listen_port": socksPort, "users": []object{{"username": "routepanel", "password": "test-only"}}},
	}, "outbounds": []object{{"type": "direct", "tag": "direct"}}}
	dir := t.TempDir()
	path := filepath.Join(dir, "fixture.json")
	raw, _ := json.Marshal(remote)
	if err := os.WriteFile(path, raw, 0600); err != nil {
		t.Fatal(err)
	}
	cmd := exec.CommandContext(ctx, binary, "run", "-c", path)
	cmd.Stdout, cmd.Stderr = os.Stdout, os.Stderr
	if err := cmd.Start(); err != nil {
		t.Fatal(err)
	}
	defer func() { _ = cmd.Process.Kill(); _ = cmd.Wait() }()
	for _, port := range []int{vlessPort, socksPort} {
		for {
			socket, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", port), 200*time.Millisecond)
			if err == nil {
				socket.Close()
				break
			}
			select {
			case <-ctx.Done():
				t.Fatal("fixture core did not start")
			case <-time.After(100 * time.Millisecond):
			}
		}
	}
	vless := mustProfile(t, fmt.Sprintf("vless://%s@127.0.0.1:%d?encryption=none&security=none#VLESS", uuid, vlessPort))
	socks := mustProfile(t, fmt.Sprintf("socks5://routepanel:test-only@127.0.0.1:%d#SOCKS5", socksPort))
	chain := mustProfile(t, fmt.Sprintf("vless://%s@127.0.0.1:%d?encryption=none&security=none#Chain", uuid, vlessPort))
	chain.Outbound["detour"] = "node-" + socks.ID
	unavailable := mustProfile(t, "socks5://127.0.0.1:1#Unavailable")
	conf := "[General]\nuse-local-host-item-for-proxy = false\n" +
		"[Proxy Group]\nFallback = fallback, Unavailable, Chain, interval=1, timeout=1, url=" + backend.URL + "/health\n" +
		"Manual = select, Unavailable, SOCKS5\n" +
		"[Rule]\nIP-CIDR,192.0.2.0/24,DIRECT\nDOMAIN-SUFFIX,localhost,VLESS\nUSER-AGENT,Line*,VLESS\nUSER-AGENT,Denied*,REJECT\nUSER-AGENT,ChainQA*,Fallback\nUSER-AGENT,ManualQA*,Manual\nIP-CIDR,127.0.0.1/32,SOCKS5,no-resolve\nDOMAIN,blocked.example,REJECT\nFINAL,REJECT\n" +
		"[URL Rewrite]\n'^http://redirect.example(/.*)' 'https://example.com$1' 302\n"
	s := state{Mode: "rules", Capture: "local", ActiveDoc: "fixture.conf", DebugLog: true, Profiles: []profile{vless, socks, chain, unavailable},
		Documents: []document{{Name: "fixture.conf", Text: conf, Enabled: true}}}
	app := &application{dir: dir, binary: binary}
	e, err := app.startEngine(ctx, s)
	if err != nil {
		t.Fatal(err)
	}
	defer e.stop()
	var fallbackTag string
	for tag, label := range e.routeLabels {
		if label == "Fallback" {
			fallbackTag = tag
		}
	}
	deadline := time.Now().Add(4 * time.Second)
	for {
		var selector struct{ Now string }
		if err := e.call(ctx, "/proxies/"+fallbackTag, &selector); err == nil && selector.Now == "node-"+chain.ID {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("fallback did not switch to the available chain:\n%s", strings.Join(e.snapshot(), "\n"))
		}
		time.Sleep(30 * time.Millisecond)
	}
	if !healthReached.Load() {
		t.Fatal("configured health-check URL was not used")
	}
	app.core = e
	for _, group := range e.groups {
		if group.Kind != "select" {
			continue
		}
		if _, err := app.apply(httptest.NewRequest("POST", "/api/action", nil),
			actionInput{Action: "select-group-member", ID: group.Tag, Value: "node-" + socks.ID}); err != nil {
			t.Fatal(err)
		}
	}
	runtime := httptest.NewRecorder()
	app.getRuntime(runtime, httptest.NewRequest("GET", "/api/runtime", nil))
	var status struct{ ActiveMembers map[string]string }
	if err := json.Unmarshal(runtime.Body.Bytes(), &status); err != nil {
		t.Fatal(err)
	}
	for _, group := range e.groups {
		want := map[string]string{"select": socks.ID, "fallback": chain.ID}[group.Kind]
		if status.ActiveMembers[group.Tag] != "node-"+want {
			t.Fatalf("unexpected active server for %s", group.Name)
		}
	}
	proxy, _ := url.Parse(fmt.Sprintf("http://127.0.0.1:%d", e.port))
	client := &http.Client{Timeout: 4 * time.Second, Transport: &http.Transport{Proxy: http.ProxyURL(proxy)}}
	for _, target := range []string{"http://localhost:" + backendPort, backend.URL} {
		res, err := client.Get(target)
		if err != nil {
			t.Fatalf("%v\n%s", err, strings.Join(e.snapshot(), "\n"))
		}
		body, _ := io.ReadAll(res.Body)
		res.Body.Close()
		if string(body) != "routepanel-test" {
			t.Fatalf("%s: %s", target, body)
		}
	}
	for _, entry := range []struct {
		target, agent string
		status        int
	}{
		{backend.URL, "LINE/15", 200},
		{backend.URL, "Denied client", 502},
		{backend.URL, "ChainQA", 200},
		{backend.URL, "ManualQA", 200},
		{"http://localhost:" + backendPort, "Denied client", 200},
		{"http://redirect.example/sample", "", 302},
	} {
		request, _ := http.NewRequest(http.MethodGet, entry.target, nil)
		request.Header.Set("User-Agent", entry.agent)
		client.CheckRedirect = func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
		res, err := client.Do(request)
		if err != nil {
			t.Fatalf("%v\n%s", err, strings.Join(e.snapshot(), "\n"))
		}
		res.Body.Close()
		if res.StatusCode != entry.status {
			t.Fatalf("%s: got %d, want %d\n%s", entry.agent, res.StatusCode, entry.status, strings.Join(e.snapshot(), "\n"))
		}
		if entry.status == 302 && res.Header.Get("Location") != "https://example.com/sample" {
			t.Fatalf("unexpected redirect %q", res.Header.Get("Location"))
		}
	}
	if res, err := client.Get("http://blocked.example"); err == nil {
		res.Body.Close()
		if res.StatusCode < 400 {
			t.Fatalf("reject returned %d", res.StatusCode)
		}
	}
	deadline = time.Now().Add(2 * time.Second)
	for {
		logs := strings.Join(e.snapshot(), "\n")
		if strings.Contains(logs, "outbound connection to localhost:"+backendPort) && strings.Contains(logs, "outbound/socks") &&
			strings.Contains(logs, "blocked.example") {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("missing route logs:\n%s", logs)
		}
		time.Sleep(50 * time.Millisecond)
	}
}

func localDNS(t *testing.T, status byte, answer net.IP) (string, *atomic.Int32) {
	t.Helper()
	socket, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = socket.Close() })
	var received atomic.Int32
	go func() {
		request := make([]byte, 4096)
		for {
			n, client, err := socket.ReadFrom(request)
			if err != nil {
				return
			}
			offset := 12
			for offset < n && request[offset] != 0 {
				offset += 1 + int(request[offset])
			}
			offset++
			if offset+4 > n {
				continue
			}
			qtype := binary.BigEndian.Uint16(request[offset:])
			response := append([]byte(nil), request[:offset+4]...)
			response[2], response[3] = 0x81, 0x80|status
			clear(response[6:12])
			if answer != nil && qtype == 1 {
				response[7] = 1
				response = append(response, 0xc0, 0x0c, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4)
				response = append(response, answer.To4()...)
			}
			received.Add(1)
			_, _ = socket.WriteTo(response, client)
		}
	}()
	return "udp://" + socket.LocalAddr().String(), &received
}

func TestDNSFallbackRouting(t *testing.T) {
	core := os.Getenv("ROUTEPANEL_TEST_CORE")
	if core == "" {
		t.Skip("set ROUTEPANEL_TEST_CORE to test a real sing-box")
	}
	primary, firstQueries := localDNS(t, 2, nil)
	secondary, secondQueries := localDNS(t, 0, net.IPv4(127, 0, 0, 1))
	backend := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_, _ = io.WriteString(w, "resolved locally")
	}))
	defer backend.Close()
	_, port, _ := net.SplitHostPort(strings.TrimPrefix(backend.URL, "http://"))
	app := &application{dir: t.TempDir(), binary: core}
	conf := fmt.Sprintf("[General]\nipv6=false\ndns-server=%s\nfallback-dns-server=%s\n", primary, secondary) +
		"[Host]\nalias.example.test=127.0.0.1\n" +
		"[Rule]\nIP-CIDR,127.0.0.0/8,DIRECT\nFINAL,REJECT\n"
	s := state{Mode: "rules", Capture: "local", ActiveDoc: "test.conf",
		Documents: []document{{Name: "test.conf", Text: conf, Enabled: true}}}
	ctx, cancel := context.WithTimeout(context.Background(), 12*time.Second)
	defer cancel()
	e, err := app.startEngine(ctx, s)
	if err != nil {
		t.Fatal(err)
	}
	defer e.stop()
	proxy, _ := url.Parse(fmt.Sprintf("http://127.0.0.1:%d", e.port))
	client := &http.Client{Timeout: 5 * time.Second, Transport: &http.Transport{Proxy: http.ProxyURL(proxy)}}
	for _, host := range []string{"alias.example.test", "upstream.example.test"} {
		res, err := client.Get("http://" + net.JoinHostPort(host, port))
		if err != nil {
			t.Fatalf("%s: %v\n%s", host, err, strings.Join(e.snapshot(), "\n"))
		}
		body, _ := io.ReadAll(res.Body)
		res.Body.Close()
		if string(body) != "resolved locally" {
			t.Fatalf("%s: %s\n%s", host, body, strings.Join(e.snapshot(), "\n"))
		}
		if host == "alias.example.test" && (firstQueries.Load() != 0 || secondQueries.Load() != 0) {
			t.Fatal("configured host was sent upstream")
		}
	}
	if firstQueries.Load() == 0 || secondQueries.Load() == 0 {
		t.Fatal("primary DNS and fallback DNS were not both used")
	}
}

func TestTunLifecycle(t *testing.T) {
	binary := os.Getenv("ROUTEPANEL_TEST_TUN_CORE")
	if binary == "" {
		t.Skip("requires explicit opt-in on a Windows guest with elevated privileges")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	app := &application{dir: t.TempDir(), binary: binary}
	e, err := app.startEngine(ctx, state{Mode: "direct", Capture: "tun"})
	if err != nil {
		t.Fatal(err)
	}
	defer e.stop()
	var info object
	if err := e.call(ctx, "/version", &info); err != nil {
		t.Fatal(err)
	}
	found := false
	ifaces, err := net.Interfaces()
	if err != nil {
		t.Fatal(err)
	}
	for _, iface := range ifaces {
		addresses, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, address := range addresses {
			found = found || strings.HasPrefix(address.String(), "172.31.252.1/")
		}
	}
	if !found {
		t.Fatal("the test TUN interface did not appear")
	}
	e.stop()
	for attempt := 0; attempt < 20; attempt++ {
		connection, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", e.port), 100*time.Millisecond)
		if err != nil {
			return
		}
		connection.Close()
		time.Sleep(50 * time.Millisecond)
	}
	t.Fatal("proxy still listening after shutdown")
}
