package main

import (
	"bufio"
	"context"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

var escapeColor = regexp.MustCompile("\x1b\\[[0-9;]*m")

type engine struct {
	cmd         *exec.Cmd
	done        chan struct{}
	port        int
	apiPort     int
	healthPort  int
	secret      string
	dir         string
	mu          sync.Mutex
	logs        []string
	startedAt   time.Time
	routeLabels map[string]string
	groups      []proxyGroupView
	agents      []agentRule
	frontend     *proxyFrontend
	recorder     *domainRecorder
	recordMu     sync.Mutex
	recordCancel context.CancelFunc
	apiClient    *http.Client
	capture     string
	err         error
	downBps     atomic.Int64
	upBps       atomic.Int64
	downTotal   atomic.Int64
	upTotal     atomic.Int64
	apiFailures atomic.Int32
}

func cleanupOrphanCore(dir string) {
	pidPath := filepath.Join(dir, "core.pid")
	raw, err := os.ReadFile(pidPath)
	if err != nil {
		return
	}
	_ = os.Remove(pidPath)
	pid, err := strconv.Atoi(strings.TrimSpace(string(raw)))
	if err != nil || pid <= 0 {
		return
	}
	killOrphanCoreProcess(pid)
}

func prependPathEnv(extraDirs []string) []string {
	if len(extraDirs) == 0 {
		return nil
	}
	prefix := strings.Join(extraDirs, string(os.PathListSeparator))
	env := os.Environ()
	replaced := false
	for i, kv := range env {
		if len(kv) >= 5 && strings.EqualFold(kv[:5], "PATH=") {
			env[i] = kv[:5] + prefix + string(os.PathListSeparator) + kv[5:]
			replaced = true
			break
		}
	}
	if !replaced {
		env = append(env, "PATH="+prefix)
	}
	return env
}

func freePort() (int, error) {
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		return 0, err
	}
	defer listener.Close()
	return listener.Addr().(*net.TCPAddr).Port, nil
}

func (app *application) startEngine(ctx context.Context, s state) (*engine, error) {
	if s.Capture == "tun" && runtime.GOOS == "windows" && !isAdmin() {
		return nil, fmt.Errorf("для режима TUN требуются права администратора")
	}
	var err error
	apiDialer := &net.Dialer{Timeout: 3 * time.Second, KeepAlive: 30 * time.Second}
	apiTransport := &http.Transport{
		MaxIdleConns:        8,
		MaxIdleConnsPerHost: 8,
		IdleConnTimeout:     60 * time.Second,
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			conn, err := apiDialer.DialContext(ctx, network, addr)
			if err == nil {
				if tcp, ok := conn.(*net.TCPConn); ok {
					_ = tcp.SetNoDelay(true)
				}
			}
			return conn, err
		},
	}
	e := &engine{
		done:      make(chan struct{}),
		secret:    randomID(),
		recorder:  newDomainRecorder(),
		apiClient: &http.Client{Transport: apiTransport},
	}
	e.port = app.proxyPort
	if e.port == 0 {
		e.port, err = freePort()
	}
	if err != nil {
		return nil, err
	}
	for e.apiPort == 0 || e.port == e.apiPort {
		e.apiPort, err = freePort()
		if err != nil {
			return nil, err
		}
	}
	compiled := compile(s, e.port, e.apiPort, e.secret)
	e.routeLabels, e.capture = compiled.RouteLabels, s.Capture
	if s.Mode == "rules" {
		e.groups = compiled.Groups
	}
	e.agents = compiled.HTTP.agents
	if len(compiled.RouteIssues) > 0 {
		return nil, fmt.Errorf("проверьте совместимость: %s", strings.Join(compiled.RouteIssues[:min(5, len(compiled.RouteIssues))], "; "))
	}
	var socket net.Listener
	var backend, agentPort int
	if compiled.HTTP.enabled() {
		socket, err = net.Listen("tcp4", loopback(e.port))
		if err != nil {
			return nil, err
		}
		defer func() {
			if e.frontend == nil {
				_ = socket.Close()
			}
		}()
		for backend == 0 || backend == e.apiPort {
			if backend, err = freePort(); err != nil {
				return nil, err
			}
		}
		if len(compiled.HTTP.agents) != 0 {
			for agentPort == 0 || agentPort == backend || agentPort == e.apiPort {
				if agentPort, err = freePort(); err != nil {
					return nil, err
				}
			}
		}
		compiled.routeHTTPThrough(backend, agentPort, e.secret)
	}
	if s.Mode == "rules" && len(compiled.Fallbacks) > 0 {
		for e.healthPort == 0 || e.healthPort == e.port || e.healthPort == e.apiPort ||
			e.healthPort == backend || e.healthPort == agentPort {
			if e.healthPort, err = freePort(); err != nil {
				return nil, err
			}
		}
		compiled.addHealthChecks(e.healthPort, e.secret)
	}
	if _, err := os.Stat(app.binary); err != nil {
		return nil, fmt.Errorf("рядом с Rift не найден sing-box")
	}
	e.dir, err = os.MkdirTemp(filepath.Join(app.dir), "core-")
	if err != nil {
		return nil, err
	}
	started := false
	var releaseSystemProxy func()
	defer func() {
		if !started {
			if releaseSystemProxy != nil {
				releaseSystemProxy()
			}
			_ = os.RemoveAll(e.dir)
		}
	}()
	setCtx, setCancel := context.WithTimeout(ctx, 15*time.Second)
	err = materializeSets(setCtx, e.dir, filepath.Join(app.dir, "rule-cache"), compiled)
	setCancel()
	if err != nil {
		return nil, err
	}
	cacheFile := filepath.Join(app.dir, "cache.db")
	for _, suffix := range []string{"", "-wal", "-shm"} {
		_ = os.Remove(cacheFile + suffix)
	}
	if exp, ok := compiled.Config["experimental"].(object); ok {
		exp["cache_file"] = object{
			"enabled": true,
			"path":    cacheFile,
		}
	}
	configFile := filepath.Join(e.dir, "config.json")
	payload, err := json.Marshal(compiled.Config)
	if err != nil {
		return nil, err
	}
	if err = os.WriteFile(configFile, payload, 0600); err != nil {
		return nil, err
	}
	extraPathDirs := ensureWintunDLL(app.binary)
	coreEnv := prependPathEnv(extraPathDirs)
	check := exec.CommandContext(ctx, app.binary, "check", "-c", configFile)
	check.Dir = e.dir
	if coreEnv != nil {
		check.Env = coreEnv
	}
	prepareCore(check)
	if raw, err := check.CombinedOutput(); err != nil {
		return nil, fmt.Errorf("проверка ядра: %s", strings.TrimSpace(escapeColor.ReplaceAllString(string(raw), "")))
	}
	e.cmd = exec.Command(app.binary, "run", "-c", configFile)
	e.cmd.Dir = e.dir
	if coreEnv != nil {
		e.cmd.Env = coreEnv
	}
	prepareCore(e.cmd)
	if s.Capture == "system" {
		releaseSystemProxy, err = activateSystemProxy(app.dir, loopback(e.port))
		if err != nil {
			return nil, err
		}
	}
	pipeR, pipeW, err := os.Pipe()
	if err != nil {
		return nil, err
	}
	e.cmd.Stdout, e.cmd.Stderr = pipeW, pipeW
	if err := e.cmd.Start(); err != nil {
		pipeR.Close()
		pipeW.Close()
		return nil, err
	}
	assignCoreJob(e.cmd.Process)
	pidFile := filepath.Join(app.dir, "core.pid")
	_ = os.WriteFile(pidFile, []byte(strconv.Itoa(e.cmd.Process.Pid)), 0600)
	_ = pipeW.Close()
	scanned := make(chan struct{})
	go func() {
		defer close(scanned)
		defer pipeR.Close()
		scanner := bufio.NewScanner(pipeR)
		scanner.Buffer(make([]byte, 16*1024), 256*1024)
		for scanner.Scan() {
			line := scanner.Text()
			if strings.ContainsRune(line, '\x1b') {
				line = escapeColor.ReplaceAllString(line, "")
			}
			e.mu.Lock()
			if len(e.logs) >= 1500 {
				copy(e.logs, e.logs[len(e.logs)-1200:])
				e.logs = e.logs[:1200]
			}
			e.logs = append(e.logs, line)
			e.mu.Unlock()
			e.recorder.observeLogLine(line, e.routeLabels)
		}
	}()
	go func() {
		e.err = e.cmd.Wait()
		_ = os.Remove(pidFile)
		<-scanned
		if releaseSystemProxy != nil {
			releaseSystemProxy()
		}
		_ = os.RemoveAll(e.dir)
		close(e.done)
	}()
	started = true
	deadline := time.NewTimer(5 * time.Second)
	ticker := time.NewTicker(120 * time.Millisecond)
	defer deadline.Stop()
	defer ticker.Stop()
	for {
		select {
		case <-e.done:
			logs := e.snapshot()
			return nil, fmt.Errorf("ядро завершилось: %s", strings.Join(logs[max(0, len(logs)-4):], "\n"))
		case <-ctx.Done():
			e.stop()
			return nil, ctx.Err()
		case <-deadline.C:
			e.stop()
			return nil, fmt.Errorf("ядро не открыло локальный интерфейс")
		case <-ticker.C:
			var version object
			if e.call(ctx, "/version", &version) == nil {
				if socket != nil {
					e.frontend = startProxyFrontend(socket, backend, agentPort, e.secret, compiled.HTTP)
					go func() {
						<-e.done
						_ = socket.Close()
						_ = e.frontend.server.Close()
					}()
				}
				e.startedAt = time.Now()
				go e.streamTraffic()
				if s.Mode == "rules" {
					for _, group := range compiled.Fallbacks {
						go e.monitorFallback(group)
					}
				}
				return e, nil
			}
		}
	}
}

func (e *engine) streamTraffic() {
	streamClient := &http.Client{Transport: e.apiClient.Transport}
	backoff := time.Second
	for {
		select {
		case <-e.done:
			return
		default:
		}
		ctx, cancel := context.WithCancel(context.Background())
		go func() {
			<-e.done
			cancel()
		}()
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, "http://"+loopback(e.apiPort)+"/traffic", nil)
		if err != nil {
			cancel()
			return
		}
		req.Header.Set("Authorization", "Bearer "+e.secret)
		resp, err := streamClient.Do(req)
		if err != nil {
			cancel()
			select {
			case <-e.done:
				return
			case <-time.After(backoff):
				backoff = min(backoff*2, 10*time.Second)
				continue
			}
		}
		backoff = time.Second
		scanner := bufio.NewScanner(resp.Body)
		for scanner.Scan() {
			var sample struct {
				Up   int64 `json:"up"`
				Down int64 `json:"down"`
			}
			if json.Unmarshal(scanner.Bytes(), &sample) == nil {
				e.downBps.Store(sample.Down)
				e.upBps.Store(sample.Up)
				e.downTotal.Add(sample.Down)
				e.upTotal.Add(sample.Up)
			}
		}
		resp.Body.Close()
		cancel()
		select {
		case <-e.done:
			return
		case <-time.After(backoff):
			backoff = min(backoff*2, 10*time.Second)
		}
	}
}

func (e *engine) snapshot() []string {
	e.mu.Lock()
	defer e.mu.Unlock()
	return append([]string(nil), e.logs...)
}

func (e *engine) call(ctx context.Context, path string, result any) error {
	return e.request(ctx, http.MethodGet, path, nil, result)
}

func (e *engine) request(ctx context.Context, method, path string, body io.Reader, result any) error {
	if _, hasDeadline := ctx.Deadline(); !hasDeadline {
		var cancel context.CancelFunc
		ctx, cancel = context.WithTimeout(ctx, 6*time.Second)
		defer cancel()
	}
	req, err := http.NewRequestWithContext(ctx, method, fmt.Sprintf("http://127.0.0.1:%d%s", e.apiPort, path), body)
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+e.secret)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	client := http.DefaultClient
	if e.apiClient != nil {
		client = e.apiClient
	}
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode == 204 && result == nil {
		return nil
	}
	if resp.StatusCode != 200 {
		return fmt.Errorf("ядро вернуло HTTP %d", resp.StatusCode)
	}
	return json.NewDecoder(io.LimitReader(resp.Body, maxInput)).Decode(result)
}

func (e *engine) setDomainRecording(on bool) {
	if e.recorder != nil {
		e.recorder.setEnabled(on)
	}
	e.recordMu.Lock()
	if e.recordCancel != nil {
		e.recordCancel()
		e.recordCancel = nil
	}
	if !on {
		e.recordMu.Unlock()
		return
	}
	ctx, cancel := context.WithCancel(context.Background())
	e.recordCancel = cancel
	e.recordMu.Unlock()

	go func() {
		poll := func() {
			pollCtx, pollCancel := context.WithTimeout(ctx, 2*time.Second)
			defer pollCancel()
			var conns object
			if e.call(pollCtx, "/connections", &conns) == nil && e.recorder != nil {
				e.recorder.observeConnections(conns, e.routeLabels)
			}
		}
		poll()
		ticker := time.NewTicker(500 * time.Millisecond)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-e.done:
				return
			case <-ticker.C:
				poll()
			}
		}
	}()
}

func (e *engine) stop() {
	e.recordMu.Lock()
	if e.recordCancel != nil {
		e.recordCancel()
		e.recordCancel = nil
	}
	e.recordMu.Unlock()
	if e.frontend != nil {
		_ = e.frontend.Listener.Close()
		_ = e.frontend.server.Close()
		if e.frontend.transport != nil {
			e.frontend.transport.CloseIdleConnections()
		}
	}
	if e.apiClient != nil {
		e.apiClient.CloseIdleConnections()
	}
	select {
	case <-e.done:
		return
	default:
	}
	if interruptCore(e.cmd.Process) == nil {
		select {
		case <-e.done:
			return
		case <-time.After(3 * time.Second):
		}
	}
	_ = e.cmd.Process.Kill()
	<-e.done
}

func materializeSets(ctx context.Context, dir, cache string, c compiled) error {
	if len(c.Sets) == 0 {
		return nil
	}
	var ready []object
	for _, set := range c.Sets {
		tag, format, address := fmt.Sprint(set["tag"]), fmt.Sprint(set["format"]), fmt.Sprint(set["url"])
		raw, err := os.ReadFile(filepath.Join(cache, fmt.Sprintf("%x", sha256.Sum256([]byte(address)))))
		if errors.Is(err, os.ErrNotExist) {
			raw, _, err = fetch(ctx, address)
		}
		if err != nil {
			return fmt.Errorf("набор правил %s: %w", tag, err)
		}
		if format == "asn" {
			var response struct {
				Data struct {
					Prefixes []struct {
						Prefix string `json:"prefix"`
					} `json:"prefixes"`
				} `json:"data"`
			}
			if err := json.Unmarshal(raw, &response); err != nil || len(response.Data.Prefixes) == 0 {
				return fmt.Errorf("для %s нет объявленных IP-префиксов", tag)
			}
			prefixes := make([]string, 0, len(response.Data.Prefixes))
			for _, item := range response.Data.Prefixes {
				if _, err := netip.ParsePrefix(item.Prefix); err != nil {
					return fmt.Errorf("некорректный IP-префикс в %s", tag)
				}
				prefixes = append(prefixes, item.Prefix)
			}
			raw, err = json.Marshal(object{"version": 3, "rules": []object{{"ip_cidr": prefixes}}})
			if err != nil {
				return err
			}
			format = "source"
		}
		if format == "shadowrocket" {
			var rules []object
			for i, line := range strings.Split(strings.TrimPrefix(string(raw), "\uFEFF"), "\n") {
				line = strings.TrimSpace(line)
				if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, ";") {
					continue
				}
				rule, err := listRule(line)
				if err != nil {
					return fmt.Errorf("набор правил %s, строка %d: %w", tag, i+1, err)
				}
				rules = append(rules, rule)
			}
			if len(rules) == 0 {
				return fmt.Errorf("набор правил %s пуст", tag)
			}
			raw, err = json.Marshal(object{"version": 3, "rules": rules})
			if err != nil {
				return err
			}
			format = "source"
		}
		path := filepath.Join(dir, tag+".data")
		if err := os.WriteFile(path, raw, 0600); err != nil {
			return err
		}
		ready = append(ready, object{"type": "local", "tag": tag, "format": format, "path": path})
	}
	c.Config["route"].(object)["rule_set"] = ready
	return nil
}

func testProfile(ctx context.Context, e *engine, id string) (int, error) {
	query := url.Values{"url": {"https://www.gstatic.com/generate_204"}, "timeout": {strconv.Itoa(5000)}}
	var reply struct {
		Delay int `json:"delay"`
	}
	err := e.call(ctx, "/proxies/"+url.PathEscape("node-"+id)+"/delay?"+query.Encode(), &reply)
	if err != nil || reply.Delay <= 0 {
		return 0, errors.New("сервер не ответил на тест")
	}
	return reply.Delay, nil
}

func tcpPingProfile(ctx context.Context, p profile) (int, error) {
	host, _ := p.Outbound["server"].(string)
	host = strings.TrimSpace(host)
	port := 0
	switch v := p.Outbound["server_port"].(type) {
	case int:
		port = v
	case int64:
		port = int(v)
	case uint16:
		port = int(v)
	case uint:
		port = int(v)
	case uint64:
		port = int(v)
	case float64:
		port = int(v)
	case json.Number:
		if n, err := v.Int64(); err == nil {
			port = int(n)
		}
	case string:
		port, _ = strconv.Atoi(strings.TrimSpace(v))
	}
	if host == "" || port <= 0 {
		return 0, errors.New("у сервера не указан адрес или порт")
	}
	proto := strings.ToLower(fmt.Sprint(p.Outbound["type"]))
	if proto == "hysteria2" || proto == "hysteria" || proto == "wireguard" {
		if ms, err := icmpPingHost(ctx, host); err == nil {
			return ms, nil
		}
	}
	dialer := &net.Dialer{Timeout: 3 * time.Second}
	addr := net.JoinHostPort(host, strconv.Itoa(port))
	start := time.Now()
	conn, err := dialer.DialContext(ctx, "tcp", addr)
	if err != nil {
		return 0, errors.New("сервер не ответил на пинг")
	}
	_ = conn.Close()
	ms := int(time.Since(start).Milliseconds())
	if ms < 1 {
		ms = 1
	}
	return ms, nil
}

func icmpPingHost(ctx context.Context, host string) (int, error) {
	host = strings.Trim(strings.TrimSpace(host), "[]")
	if host == "" || strings.HasPrefix(host, "-") || strings.HasPrefix(host, "/") {
		return 0, errors.New("некорректный хост")
	}
	if _, err := netip.ParseAddr(host); err != nil && !validHostName(host) {
		return 0, errors.New("некорректный хост")
	}
	pingCtx, cancel := context.WithTimeout(ctx, 3*time.Second)
	defer cancel()
	start := time.Now()
	cmd := exec.CommandContext(pingCtx, "ping", "-n", "1", "-w", "2500", host)
	prepareCore(cmd)
	out, err := cmd.CombinedOutput()
	if err != nil {
		return 0, err
	}
	text := string(out)
	for _, token := range []string{"time=", "время=", "time<", "время<"} {
		if idx := strings.Index(strings.ToLower(text), token); idx >= 0 {
			rest := text[idx+len(token):]
			var digits strings.Builder
			for _, r := range rest {
				if r >= '0' && r <= '9' {
					digits.WriteRune(r)
				} else {
					break
				}
			}
			if n, err := strconv.Atoi(digits.String()); err == nil && n > 0 {
				return n, nil
			}
		}
	}
	ms := int(time.Since(start).Milliseconds())
	if ms < 1 {
		ms = 1
	}
	return ms, nil
}

func (e *engine) monitorFallback(group fallbackGroup) {
	ticker := time.NewTicker(group.Interval)
	defer ticker.Stop()
	last := ""
	for {
		for _, member := range group.Members {
			select {
			case <-e.done:
				return
			default:
			}
			ctx, cancel := context.WithTimeout(context.Background(), group.Timeout)
			available := e.testGroupMember(ctx, member, group.URL)
			cancel()
			if !available {
				continue
			}
			if member != last {
				raw, _ := json.Marshal(object{"name": member})
				if e.request(context.Background(), http.MethodPut, "/proxies/"+url.PathEscape(group.Tag), strings.NewReader(string(raw)), nil) == nil {
					last = member
				}
			}
			break
		}
		select {
		case <-e.done:
			return
		case <-ticker.C:
		}
	}
}

func (e *engine) testGroupMember(ctx context.Context, member, address string) bool {
	proxy := &url.URL{
		Scheme: "http", Host: loopback(e.healthPort),
		User: url.UserPassword(member, e.secret),
	}
	transport := &http.Transport{Proxy: http.ProxyURL(proxy), DisableKeepAlives: true}
	defer transport.CloseIdleConnections()
	client := &http.Client{Transport: transport, CheckRedirect: func(*http.Request, []*http.Request) error {
		return http.ErrUseLastResponse
	}}
	request, err := http.NewRequestWithContext(ctx, http.MethodHead, address, nil)
	if err != nil {
		return false
	}
	response, err := client.Do(request)
	if err != nil {
		return false
	}
	response.Body.Close()
	return response.StatusCode >= 200 && response.StatusCode < 400
}

func (e *engine) speedTest(ctx context.Context) (object, error) {
	const testBytes = 10 * 1024 * 1024 // 10 MB
	testURL := fmt.Sprintf("https://speed.cloudflare.com/__down?bytes=%d", testBytes)
	proxy := &url.URL{Scheme: "http", Host: loopback(e.port)}
	transport := &http.Transport{
		Proxy:                 http.ProxyURL(proxy),
		DisableCompression:    true,
		DisableKeepAlives:     true,
		ResponseHeaderTimeout: 10 * time.Second,
	}
	defer transport.CloseIdleConnections()
	client := &http.Client{Transport: transport, Timeout: 20 * time.Second}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, testURL, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "Rift/0.1")
	start := time.Now()
	resp, err := client.Do(req)
	if err != nil {
		return nil, fmt.Errorf("не удалось подключиться к тестовому серверу: %v", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("тестовый сервер вернул HTTP %d", resp.StatusCode)
	}
	ttfb := time.Since(start)
	dlStart := time.Now()
	buf := make([]byte, 64*1024)
	n, err := io.CopyBuffer(io.Discard, resp.Body, buf)
	elapsed := time.Since(dlStart)
	if n == 0 && err != nil {
		return nil, fmt.Errorf("ошибка при загрузке тестового файла: %v", err)
	}
	if elapsed <= 0 {
		elapsed = time.Millisecond
	}
	mbps := (float64(n) * 8.0) / elapsed.Seconds() / 1_000_000.0
	return object{
		"mbps":      float64(int(mbps*10+0.5)) / 10,
		"bytes":     n,
		"ttfbMs":    ttfb.Milliseconds(),
		"elapsedMs": elapsed.Milliseconds(),
	}, nil
}
