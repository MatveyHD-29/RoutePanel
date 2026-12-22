package main

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"embed"
	"encoding/hex"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"io/fs"
	"log"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"
)

//go:embed ui/*
var embedded embed.FS

const maxInput = 8 << 20

type application struct {
	mu            sync.Mutex
	state         state
	core          *engine
	proxyPort     int
	dir           string
	binary        string
	uiDir         string
	base          string
	token         string
	closing       chan struct{}
	connStatus    string
	connError     string
	connectCancel context.CancelFunc
}

func (app *application) setConnStatus(status, errMsg string) {
	app.connStatus = status
	app.connError = errMsg
	if activeNativeUI != nil {
		activeNativeUI.setStatus(status)
	}
}

func main() {
	data := flag.String("data", "", "data directory")
	core := flag.String("core", "", "sing-box executable")
	uiDir := flag.String("ui", "", "serve UI files from a local directory instead of embedded assets")
	visible := flag.Bool("open", true, "open the local desktop interface")
	importDir := flag.String("import-dir", "", "directory with configurations and modules to import")
	activeConfig := flag.String("active-conf", "", "select the existing configuration with this file name")
	shadowrocket := flag.String("shadowrocket-export", "", "import a local Shadowrocket server export")
	cachedLink := flag.String("cached-profile", "", "local URL file for a cached subscription server")
	addressFile := flag.String("address-file", "", "write local application URL to this file")
	checkOnly := flag.Bool("import-only", false, "save imported files and exit")
	recoverProxy := flag.Bool("recover-proxy", false, "restore Windows system proxy after an unexpected shutdown and exit")
	minimized := flag.Bool("minimized", false, "start minimized to the system tray")
	autoConnect := flag.Bool("auto-connect", false, "connect automatically after startup")
	flag.Parse()
	explicitCore := *core != ""

	if *data == "" {
		config, err := os.UserConfigDir()
		if err != nil {
			log.Fatal(err)
		}
		*data = filepath.Join(config, "RoutePanel")
	}
	if *recoverProxy {
		_ = recoverSystemProxy(*data)
		return
	}
	resolvedCore, err := resolveCoreBinary(*core)
	if err != nil {
		log.Fatal(err)
	}
	if absCore, absErr := filepath.Abs(resolvedCore); absErr == nil {
		resolvedCore = absCore
	}
	*core = resolvedCore
	if err := os.MkdirAll(*data, 0700); err != nil {
		log.Fatal(err)
	}
	// The lock is held for the life of this process, including import-only mode.
	var lock *os.File
	lockAttempts := 1
	if *autoConnect {
		// Elevated relaunch may start while the previous non-elevated instance is still exiting.
		lockAttempts = 50
	}
	for i := 0; i < lockAttempts; i++ {
		lock, err = lockData(*data)
		if err == nil {
			break
		}
		if i+1 < lockAttempts {
			time.Sleep(150 * time.Millisecond)
		}
	}
	if err != nil {
		if *visible && !*checkOnly {
			if reopened := reopenRunningInstance(*data); reopened {
				return
			}
		}
		log.Fatal(err)
	}
	defer lock.Close()
	cleanupOrphanCore(*data)
	loadGeoCache(*data)
	if err := recoverSystemProxy(*data); err != nil {
		log.Printf("не удалось восстановить параметры системного прокси: %v", err)
	}
	bundledCore, err := installBundle(*data)
	if err != nil {
		log.Fatal(err)
	}
	if bundledCore != "" && !explicitCore {
		*core = bundledCore
	}
	app := &application{dir: *data, binary: *core, uiDir: *uiDir, token: randomID(), closing: make(chan struct{}, 1), connStatus: "disconnected"}
	if err := app.load(); err != nil {
		log.Fatal(err)
	}
	if runtime.GOOS == "windows" && !app.state.DesktopShortcutCreated {
		go func() {
			if createDesktopShortcut() == nil {
				app.mu.Lock()
				app.state.DesktopShortcutCreated = true
				_ = app.save()
				app.mu.Unlock()
			}
		}()
	}
	if *importDir != "" {
		if err := app.importDirectory(*importDir); err != nil {
			log.Fatal(err)
		}
	}
	if *shadowrocket != "" {
		if err := app.importShadowrocket(*shadowrocket, *cachedLink); err != nil {
			log.Fatal(err)
		}
	}
	if *activeConfig != "" {
		found := false
		for _, doc := range app.state.Documents {
			if doc.Name == *activeConfig {
				app.state.ActiveDoc = doc.Name
				found = true
				break
			}
		}
		if !found {
			log.Fatal("configuration not found: ", *activeConfig)
		}
		if err := app.save(); err != nil {
			log.Fatal(err)
		}
	}
	if *checkOnly {
		return
	}
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		log.Fatal(err)
	}
	defer listener.Close()
	app.base = "http://" + listener.Addr().String()
	server := &http.Server{Handler: app.handler(), ReadHeaderTimeout: 5 * time.Second}
	go func() {
		if err := server.Serve(listener); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Print(err)
		}
	}()
	address := app.base + "/enter?key=" + app.token
	instanceFile := filepath.Join(*data, "instance.url")
	_ = os.WriteFile(instanceFile, []byte(address), 0600)
	defer os.Remove(instanceFile)
	if *addressFile != "" {
		if err := os.WriteFile(*addressFile, []byte(address), 0600); err != nil {
			log.Fatal(err)
		}
	}
	fmt.Println("Rift:", address)
	fmt.Println("sing-box:", app.binary)
	stopAuto := make(chan struct{})
	go app.autoRefreshLoop(stopAuto)
	watchSystemShutdown(app)
	if *autoConnect {
		app.startConnectAsync()
	}
	signals := make(chan os.Signal, 1)
	signal.Notify(signals, os.Interrupt)

	if *visible && runtime.GOOS == "windows" {
		// Close any legacy Edge app windows if upgrading from v1.x
		closeAppWindows()
		go func() {
			select {
			case <-signals:
			case <-app.closing:
			}
			if activeNativeUI != nil {
				activeNativeUI.terminate()
			}
		}()
		if !runNativeWindow(app, address, app.state.WindowWidth, app.state.WindowHeight, app.state.Theme == "dark", *minimized) {
			// Fallback if WebView2 Runtime is missing on an older machine
			if err := openWindow(address, *data, app.state.WindowWidth, app.state.WindowHeight); err != nil {
				log.Print(err)
			}
			select {
			case <-signals:
			case <-app.closing:
			}
		}
	} else {
		if *visible {
			if err := openWindow(address, *data, app.state.WindowWidth, app.state.WindowHeight); err != nil {
				log.Print(err)
			}
		}
		select {
		case <-signals:
		case <-app.closing:
		}
	}
	close(stopAuto)
	app.mu.Lock()
	defer app.mu.Unlock()
	if app.core != nil {
		app.core.stop()
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	_ = server.Shutdown(ctx)
}

func reopenRunningInstance(dir string) bool {
	raw, err := os.ReadFile(filepath.Join(dir, "instance.url"))
	if err != nil {
		return false
	}
	address := strings.TrimSpace(string(raw))
	if !strings.HasPrefix(address, "http://127.0.0.1:") {
		return false
	}
	showURL := strings.Replace(address, "/enter?", "/show?", 1)
	client := &http.Client{Timeout: 1500 * time.Millisecond}
	resp, err := client.Get(showURL)
	if err == nil {
		_ = resp.Body.Close()
		if resp.StatusCode == http.StatusOK {
			return true
		}
	}
	return false
}

func resolveCoreBinary(explicit string) (string, error) {
	if explicit != "" {
		return explicit, nil
	}
	self, err := os.Executable()
	if err != nil {
		return "", err
	}
	cwd, _ := os.Getwd()
	return findCoreBinary(explicit, self, cwd, runtime.GOOS, exec.LookPath), nil
}

func findCoreBinary(explicit, exePath, cwd, goos string, lookPath func(string) (string, error)) string {
	if explicit != "" {
		return explicit
	}
	name := "sing-box"
	if goos == "windows" {
		name += ".exe"
	}
	fallback := filepath.Join(filepath.Dir(exePath), name)
	candidates := []string{fallback}
	if cwd != "" {
		candidates = append(candidates, filepath.Join(cwd, name))
	}
	for _, candidate := range candidates {
		if info, err := os.Stat(candidate); err == nil && info.Mode().IsRegular() {
			return candidate
		}
	}
	if lookPath != nil {
		if found, err := lookPath(name); err == nil && found != "" {
			return found
		}
	}
	return fallback
}

func randomID() string {
	token := make([]byte, 24)
	if _, err := rand.Read(token); err != nil {
		panic(err)
	}
	return hex.EncodeToString(token)
}

func (app *application) load() error {
	app.state = state{Mode: "rules", Capture: "system"}
	data, err := os.ReadFile(filepath.Join(app.dir, "state.json"))
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	if err != nil {
		return err
	}
	return json.Unmarshal(data, &app.state)
}

func (app *application) save() error {
	raw, err := json.MarshalIndent(app.state, "", "  ")
	if err != nil {
		return err
	}
	file, err := os.CreateTemp(app.dir, "state-*.tmp")
	if err != nil {
		return err
	}
	defer os.Remove(file.Name())
	_, writeErr := file.Write(raw)
	closeErr := file.Close()
	if err := errors.Join(writeErr, closeErr); err != nil {
		return err
	}
	target := filepath.Join(app.dir, "state.json")
	var renameErr error
	for attempt := 0; attempt < 3; attempt++ {
		if renameErr = os.Rename(file.Name(), target); renameErr == nil {
			return nil
		}
		time.Sleep(15 * time.Millisecond)
	}
	return renameErr
}

func (app *application) importDirectory(dir string) error {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return err
	}
	for _, entry := range entries {
		extension := strings.ToLower(filepath.Ext(entry.Name()))
		if entry.IsDir() || !contains([]string{".conf", ".module", ".sgmodule", ".js"}, extension) {
			continue
		}
		info, err := entry.Info()
		if err != nil {
			return err
		}
		if !info.Mode().IsRegular() || info.Size() > maxInput {
			return fmt.Errorf("не удалось импортировать %s", entry.Name())
		}
		text, err := os.ReadFile(filepath.Join(dir, entry.Name()))
		if err != nil {
			return err
		}
		if err := app.putDocument(document{Name: entry.Name(), Text: string(text)}); err != nil {
			return err
		}
	}
	return app.save()
}

func (app *application) putDocument(doc document) error {
	ext := strings.ToLower(filepath.Ext(doc.Name))
	if doc.Name == "" || filepath.Base(doc.Name) != doc.Name || strings.ContainsAny(doc.Name, "/\\\r\n") ||
		!contains([]string{".conf", ".module", ".sgmodule", ".js"}, ext) {
		return fmt.Errorf("допустимые форматы: .conf, .module, .sgmodule, .js")
	}
	docs := &app.state.Documents
	if ext != ".conf" {
		docs = &app.state.Modules
	}
	if ext == ".js" {
		doc.Enabled = false
	}
	for index, existing := range *docs {
		if existing.Name == doc.Name {
			(*docs)[index] = doc
			return nil
		}
	}
	*docs = append(*docs, doc)
	if ext == ".conf" && app.state.ActiveDoc == "" {
		app.state.ActiveDoc = doc.Name
	}
	return nil
}

func (app *application) handler() http.Handler {
	var uiFS fs.FS
	if app.uiDir != "" {
		uiFS = os.DirFS(app.uiDir)
	} else {
		uiFS, _ = fs.Sub(embedded, "ui")
	}
	static := http.FileServer(http.FS(uiFS))
	mux := http.NewServeMux()
	mux.HandleFunc("GET /enter", func(w http.ResponseWriter, r *http.Request) {
		if subtle.ConstantTimeCompare([]byte(r.URL.Query().Get("key")), []byte(app.token)) != 1 {
			http.Error(w, "Недоступно", http.StatusForbidden)
			return
		}
		http.SetCookie(w, &http.Cookie{Name: "routepanel_" + strings.TrimPrefix(r.Host, "127.0.0.1:"), Value: app.token, Path: "/", HttpOnly: true, SameSite: http.SameSiteStrictMode})
		http.Redirect(w, r, "/", http.StatusSeeOther)
	})
	mux.HandleFunc("GET /show", func(w http.ResponseWriter, r *http.Request) {
		if subtle.ConstantTimeCompare([]byte(r.URL.Query().Get("key")), []byte(app.token)) != 1 {
			http.Error(w, "Недоступно", http.StatusForbidden)
			return
		}
		if activeNativeUI != nil {
			activeNativeUI.show()
		}
		w.WriteHeader(http.StatusOK)
	})
	apiMethod := func(method string, next http.HandlerFunc) http.HandlerFunc {
		return func(w http.ResponseWriter, r *http.Request) {
			if r.Method != method {
				respond(w, http.StatusMethodNotAllowed, object{"error": "Метод не поддерживается"})
				return
			}
			next(w, r)
		}
	}
	mux.HandleFunc("/api/state", apiMethod(http.MethodGet, app.getState))
	mux.HandleFunc("/api/runtime", apiMethod(http.MethodGet, app.getRuntime))
	mux.HandleFunc("/api/backup", apiMethod(http.MethodGet, func(w http.ResponseWriter, r *http.Request) {
		raw, err := app.exportBackupJSON()
		if err != nil {
			respond(w, http.StatusInternalServerError, object{"error": "Ошибка экспорта"})
			return
		}
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		w.Header().Set("Content-Disposition", `attachment; filename="rift-backup.json"`)
		_, _ = w.Write(raw)
	}))
	mux.HandleFunc("/api/action", apiMethod(http.MethodPost, app.action))
	mux.HandleFunc("/api/", func(w http.ResponseWriter, r *http.Request) {
		respond(w, http.StatusNotFound, object{"error": "Неизвестный метод API"})
	})
	mux.HandleFunc("GET /{$}", func(w http.ResponseWriter, r *http.Request) {
		raw, err := fs.ReadFile(uiFS, "index.html")
		if err != nil {
			http.Error(w, "Не найдено", http.StatusNotFound)
			return
		}
		app.mu.Lock()
		theme := app.state.Theme
		appIcon := app.state.AppIcon
		app.mu.Unlock()
		html := string(raw)
		if theme == "light" {
			html = strings.Replace(html, `data-theme="dark"`, `data-theme="light"`, 1)
		} else if theme == "dark" && !strings.Contains(html, `data-theme="`) {
			html = strings.Replace(html, `<html lang="ru" translate="no">`, `<html lang="ru" translate="no" data-theme="dark">`, 1)
		}
		iconPath := "/icon.svg"
		if appIcon == "light" {
			iconPath = "/icon-light.svg"
		} else if appIcon == "blue" {
			iconPath = "/icon-blue.svg"
		} else if appIcon == "metal" {
			iconPath = "/icon-metal.svg"
		}
		if iconPath != "/icon.svg" {
			html = strings.ReplaceAll(html, `href="/icon.svg"`, `href="`+iconPath+`"`)
			html = strings.ReplaceAll(html, `src="/icon.svg"`, `src="`+iconPath+`"`)
		}
		html = strings.ReplaceAll(html, `__APP_VERSION__`, appVersion)
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_, _ = io.WriteString(w, html)
	})
	mux.Handle("/", static)
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		isAPI := strings.HasPrefix(r.URL.Path, "/api/")
		if r.Host != strings.TrimPrefix(app.base, "http://") {
			if isAPI {
				respond(w, http.StatusForbidden, object{"error": "Недоступно"})
			} else {
				http.Error(w, "Недоступно", http.StatusForbidden)
			}
			return
		}
		w.Header().Set("Content-Security-Policy", "default-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'")
		w.Header().Set("X-Frame-Options", "DENY")
		w.Header().Set("Referrer-Policy", "no-referrer")
		if r.URL.Path == "/world-110m.js" || r.URL.Path == "/icon.svg" || r.URL.Path == "/icon-light.svg" || r.URL.Path == "/icon-blue.svg" || r.URL.Path == "/icon-metal.svg" || r.URL.Path == "/icon-256.png" || r.URL.Path == "/favicon.ico" {
			w.Header().Set("Cache-Control", "private, max-age=3600")
		} else {
			w.Header().Set("Cache-Control", "no-store")
		}
		w.Header().Set("X-Content-Type-Options", "nosniff")
		if r.URL.Path != "/enter" && r.URL.Path != "/show" {
			cookie, err := r.Cookie("routepanel_" + strings.TrimPrefix(r.Host, "127.0.0.1:"))
			if err != nil || subtle.ConstantTimeCompare([]byte(cookie.Value), []byte(app.token)) != 1 ||
				r.Method != "GET" && r.Header.Get("Origin") != app.base {
				if isAPI {
					respond(w, http.StatusForbidden, object{"error": "Откройте ссылку из Rift"})
				} else {
					http.Error(w, "Откройте ссылку из Rift", http.StatusForbidden)
				}
				return
			}
		}
		mux.ServeHTTP(w, r)
	})
}

func respond(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}

func edgePath() string {
	for _, variable := range []string{"ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA"} {
		if root := os.Getenv(variable); root != "" {
			edge := filepath.Join(root, "Microsoft", "Edge", "Application", "msedge.exe")
			if info, err := os.Stat(edge); err == nil && info.Mode().IsRegular() {
				return edge
			}
		}
	}
	return ""
}

func openProxiedBrowser(dir string, port int, address string) error {
	edge := edgePath()
	if edge == "" {
		return fmt.Errorf("Для отдельного окна через прокси нужен Microsoft Edge")
	}
	profileDir := filepath.Join(dir, fmt.Sprintf("browser-%d", port))
	command := exec.Command(edge, "--user-data-dir="+profileDir, "--no-first-run", "--disable-quic",
		fmt.Sprintf("--proxy-server=http://127.0.0.1:%d", port), address)
	if err := command.Start(); err != nil {
		return err
	}
	return command.Process.Release()
}

func configureEdgeProfile(profileDir string) {
	defaultDir := filepath.Join(profileDir, "Default")
	if err := os.MkdirAll(defaultDir, 0700); err != nil {
		return
	}
	prefsPath := filepath.Join(defaultDir, "Preferences")
	prefs := map[string]any{}
	if raw, err := os.ReadFile(prefsPath); err == nil {
		_ = json.Unmarshal(raw, &prefs)
	}
	ensureMap := func(m map[string]any, key string) map[string]any {
		if sub, ok := m[key].(map[string]any); ok {
			return sub
		}
		sub := map[string]any{}
		m[key] = sub
		return sub
	}
	prefs["credentials_enable_service"] = false
	prefs["credentials_enable_autosignin"] = false
	profile := ensureMap(prefs, "profile")
	profile["password_manager_enabled"] = false
	profile["password_manager_leak_detection"] = false
	contentSettings := ensureMap(profile, "default_content_setting_values")
	contentSettings["notifications"] = 2
	autofill := ensureMap(prefs, "autofill")
	autofill["enabled"] = false
	autofill["profile_enabled"] = false
	autofill["credit_card_enabled"] = false
	translate := ensureMap(prefs, "translate")
	translate["enabled"] = false
	downloadBubble := ensureMap(prefs, "download_bubble")
	downloadBubble["partial_view_enabled"] = false
	if out, err := json.Marshal(prefs); err == nil {
		_ = os.WriteFile(prefsPath, out, 0600)
	}
}

func openWindow(address, dir string, width, height int) error {
	if width < 640 || width > 3840 {
		width = 1280
	}
	if height < 480 || height > 2160 {
		height = 800
	}
	switch runtime.GOOS {
	case "windows":
		if edge := edgePath(); edge != "" {
			profileDir := filepath.Join(dir, "interface")
			configureEdgeProfile(profileDir)
			command := exec.Command(edge,
				"--app="+address,
				"--user-data-dir="+profileDir,
				fmt.Sprintf("--window-size=%d,%d", width, height),
				"--no-first-run",
				"--no-default-browser-check",
				"--disable-notifications",
				"--disable-save-password-bubble",
				"--disable-translate",
				"--disable-sync",
				"--disable-features=msDownloadsHub,DownloadBubble,DownloadBubbleV2,Translate,TranslateUI,AutofillServerCommunication,PasswordGeneration,msEdgePasswordManager,msEdgeAutoFill,msWallet,msEdgeSidebarV2,GlobalMediaControls",
			)
			if err := command.Start(); err == nil {
				return command.Process.Release()
			}
		}
		return exec.Command("rundll32.exe", "url.dll,FileProtocolHandler", address).Run()
	case "darwin":
		return exec.Command("open", address).Run()
	default:
		return exec.Command("xdg-open", address).Run()
	}
}

func readLimited(reader io.Reader) ([]byte, error) {
	raw, err := io.ReadAll(io.LimitReader(reader, maxInput+1))
	if len(raw) > maxInput {
		return nil, fmt.Errorf("файл больше 8 МБ")
	}
	return raw, err
}

var errForbiddenLocalAddr = errors.New("доступ к локальным и внутренним адресам запрещён")

func isForbiddenFetchHost(host string) bool {
	h := strings.ToLower(strings.Trim(strings.TrimSpace(host), "[]"))
	if h == "" || h == "localhost" || strings.HasSuffix(h, ".localhost") {
		return true
	}
	if addr, err := netip.ParseAddr(h); err == nil {
		return !isPublicGlobalAddr(addr)
	}
	return false
}

var safeFetchTransport = &http.Transport{
	Proxy:               http.ProxyFromEnvironment,
	MaxIdleConns:        16,
	MaxIdleConnsPerHost: 4,
	IdleConnTimeout:     30 * time.Second,
	DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
		host, port, err := net.SplitHostPort(addr)
		if err != nil {
			return nil, err
		}
		ips, err := net.DefaultResolver.LookupNetIP(ctx, "ip", host)
		if err != nil || len(ips) == 0 {
			return nil, fmt.Errorf("не удалось разрешить адрес источника")
		}
		var allowed netip.Addr
		for _, ip := range ips {
			if isPublicGlobalAddr(ip) {
				allowed = ip.Unmap()
				break
			}
		}
		if !allowed.IsValid() {
			return nil, errForbiddenLocalAddr
		}
		dialer := net.Dialer{Timeout: 10 * time.Second, KeepAlive: 30 * time.Second}
		return dialer.DialContext(ctx, network, net.JoinHostPort(allowed.String(), port))
	},
}

func deviceHWID() string {
	host, _ := os.Hostname()
	user := os.Getenv("USERNAME")
	sum := sha256.Sum256([]byte("routepanel-win-" + host + "-" + user))
	return hex.EncodeToString(sum[:16])
}

func fetch(ctx context.Context, address string) ([]byte, http.Header, error) {
	return fetchWithOptions(ctx, address, "Happ/2.5.0", "")
}

func fetchWithOptions(ctx context.Context, address, userAgent, proxyAddr string) ([]byte, http.Header, error) {
	parsed, err := safeRemoteURL(address)
	if err != nil {
		return nil, nil, err
	}
	if isForbiddenFetchHost(parsed.Hostname()) {
		return nil, nil, errForbiddenLocalAddr
	}
	if userAgent == "" {
		userAgent = "Happ/2.5.0"
	}
	doReq := func(tr *http.Transport) ([]byte, http.Header, error) {
		req, err := http.NewRequestWithContext(ctx, "GET", parsed.String(), nil)
		if err != nil {
			return nil, nil, fmt.Errorf("некорректная ссылка")
		}
		req.Header.Set("User-Agent", userAgent)
		req.Header.Set("x-hwid", deviceHWID())
		req.Header.Set("x-device-os", "Windows")
		req.Header.Set("x-ver-os", "11")
		req.Header.Set("x-device-model", "PC")
		req.Header.Set("Accept", "*/*")
		client := &http.Client{
			Timeout:   15 * time.Second,
			Transport: tr,
			CheckRedirect: func(next *http.Request, via []*http.Request) error {
				if len(via) >= 5 {
					return fmt.Errorf("слишком много перенаправлений")
				}
				u, err := safeRemoteURL(next.URL.String())
				if err != nil {
					return err
				}
				if isForbiddenFetchHost(u.Hostname()) {
					return errForbiddenLocalAddr
				}
				return nil
			},
		}
		res, err := client.Do(req)
		if err != nil {
			if errors.Is(err, errForbiddenLocalAddr) {
				return nil, nil, errForbiddenLocalAddr
			}
			return nil, nil, fmt.Errorf("ошибка подключения к источнику")
		}
		defer res.Body.Close()
		if res.StatusCode != 200 {
			return nil, nil, fmt.Errorf("источник вернул HTTP %d", res.StatusCode)
		}
		raw, err := readLimited(res.Body)
		return raw, res.Header, err
	}

	raw, hdr, err := doReq(safeFetchTransport)
	if err != nil && !errors.Is(err, errForbiddenLocalAddr) && proxyAddr != "" {
		if pu, parseErr := url.Parse(proxyAddr); parseErr == nil {
			proxyTr := &http.Transport{
				Proxy:                 http.ProxyURL(pu),
				TLSHandshakeTimeout:   10 * time.Second,
				ResponseHeaderTimeout: 15 * time.Second,
			}
			defer proxyTr.CloseIdleConnections()
			if pRaw, pHdr, pErr := doReq(proxyTr); pErr == nil {
				return pRaw, pHdr, nil
			}
		}
	}
	return raw, hdr, err
}
