package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"os"
	"path"
	"runtime"
	"slices"
	"strings"
	"time"
)

type perfEdit struct {
	DebugLog         bool   `json:"debugLog"`
	DisableHTTPProxy bool   `json:"disableHttpProxy"`
	DNSStrategy      string `json:"dnsStrategy"`
	SecureDNS        string `json:"secureDns"`
	TUNStack         string `json:"tunStack"`
	TUNMTU           int    `json:"tunMtu"`
}

type ruleGroupInput struct {
	Original string      `json:"original,omitempty"`
	Name     string      `json:"name"`
	Policy   string      `json:"policy"`
	Enabled  bool        `json:"enabled"`
	Icon     string      `json:"icon,omitempty"`
	Rules    []ruleEntry `json:"rules,omitempty"`
}

type actionInput struct {
	Action    string            `json:"action"`
	Name      string            `json:"name"`
	Value     string            `json:"value"`
	Text      string            `json:"text"`
	ID        string            `json:"id"`
	Line      int               `json:"line,omitempty"`
	Width     int               `json:"width,omitempty"`
	Height    int               `json:"height,omitempty"`
	Hours     int               `json:"hours,omitempty"`
	Enabled   bool              `json:"enabled"`
	Profile   *profileEdit      `json:"profile,omitempty"`
	Group     *groupEdit        `json:"group,omitempty"`
	DNS       map[string]string `json:"dns,omitempty"`
	Perf      *perfEdit         `json:"perf,omitempty"`
	RuleGroup *ruleGroupInput   `json:"ruleGroup,omitempty"`
	RuleEntry *ruleEntry        `json:"ruleEntry,omitempty"`
	Entries   []ruleEntry       `json:"entries,omitempty"`
}

func (app *application) getState(w http.ResponseWriter, _ *http.Request) {
	app.mu.Lock()
	defer app.mu.Unlock()
	configuration := compile(app.state, 10808, 9090, "preview")
	view := app.state
	view.AutoStart = getAutoStart()
	view.Profiles = slices.Clone(view.Profiles)
	for index := range view.Profiles {
		p := &view.Profiles[index]
		p.Outbound = object{"type": p.Outbound["type"], "server": p.Outbound["server"], "server_port": p.Outbound["server_port"]}
	}
	view.Subscriptions = slices.Clone(view.Subscriptions)
	for index := range view.Subscriptions {
		view.Subscriptions[index].URL = ""
	}
	groupsByDocument := make(map[string][]groupEdit)
	for _, docs := range [][]document{view.Documents, view.Modules} {
		for _, doc := range docs {
			if groups := documentGroups(doc.Text); len(groups) > 0 {
				groupsByDocument[doc.Name] = groups
			}
		}
	}
	parsedRules := parsedRulesView{Groups: []ruleGroup{}, Ungrouped: []ruleEntry{}}
	for _, doc := range view.Documents {
		if doc.Name == view.ActiveDoc {
			parsedRules = parseRuleGroups(doc.Text)
			break
		}
	}
	respond(w, 200, object{"settings": view, "issues": configuration.RouteIssues, "groupDefinitions": groupsByDocument,
		"warnings": configuration.Warnings, "routeLabels": configuration.RouteLabels, "groups": configuration.Groups,
		"ruleGroups": parsedRules.Groups, "ungroupedRules": parsedRules.Ungrouped})
}

func (app *application) getRuntime(w http.ResponseWriter, r *http.Request) {
	app.mu.Lock()
	e := app.core
	status := app.connStatus
	statusErr := app.connError
	if status == "" {
		if e != nil {
			status = "connected"
		} else {
			status = "disconnected"
		}
	}
	app.mu.Unlock()
	if e == nil {
		respond(w, 200, object{"running": false, "status": status, "statusError": statusErr})
		return
	}
	var connections object
	select {
	case <-e.done:
		app.mu.Lock()
		if app.core == e {
			app.core = nil
			if app.connStatus != "disconnected" {
				app.setConnStatus("error", "Ядро неожиданно остановилось")
			}
		}
		status = app.connStatus
		statusErr = app.connError
		app.mu.Unlock()
		respond(w, 200, object{"running": false, "status": status, "statusError": statusErr, "logs": e.snapshot(), "ended": true})
		return
	default:
	}
	view := r.URL.Query().Get("view")
	tab := r.URL.Query().Get("tab")
	full := view == ""

	err := e.call(r.Context(), "/connections", &connections)
	if err == nil {
		e.apiFailures.Store(0)
		if e.recorder != nil {
			e.recorder.observeConnections(connections, e.routeLabels)
		}
	} else {
		fails := e.apiFailures.Add(1)
		if fails >= 3 && !e.running() {
			app.mu.Lock()
			if app.core == e {
				app.core = nil
				app.setConnStatus("error", "Ядро перестало отвечать")
			}
			status = app.connStatus
			statusErr = app.connError
			app.mu.Unlock()
			respond(w, 200, object{"running": false, "status": status, "statusError": statusErr, "logs": e.snapshot(), "ended": true, "connectionError": true})
			return
		}
	}
	active := make(map[string]string)
	if full || len(e.groups) > 0 || view == "routing" {
		var details struct {
			Proxies map[string]struct{ Now string }
		}
		if e.call(r.Context(), "/proxies", &details) == nil {
			if p, ok := details.Proxies["proxy"]; ok && p.Now != "" {
				active["proxy"] = p.Now
			}
			for _, group := range e.groups {
				active[group.Tag] = details.Proxies[group.Tag].Now
			}
		}
	}

	connPayload := connections
	downTotal := e.downTotal.Load()
	upTotal := e.upTotal.Load()
	if connections != nil {
		if v, ok := connections["downloadTotal"].(float64); ok && int64(v) > downTotal {
			downTotal = int64(v)
		}
		if v, ok := connections["uploadTotal"].(float64); ok && int64(v) > upTotal {
			upTotal = int64(v)
		}
	}
	if !full && !(view == "traffic" && tab == "active") && connections != nil {
		connPayload = object{
			"downloadTotal": downTotal,
			"uploadTotal":   upTotal,
		}
	}
	var logsPayload []string
	if full || (view == "traffic" && (tab == "history" || tab == "dns" || tab == "core")) {
		logsPayload = e.snapshot()
	}
	var recorded []recordedDomainGroup
	var recordStarted time.Time
	recording := false
	if e.recorder != nil {
		recording = e.recorder.isEnabled()
		recordStarted = e.recorder.recordTime()
		if full || (view == "traffic" && tab == "recorded") {
			recorded = e.recorder.snapshot(0)
		}
	}
	respond(w, 200, object{
		"running": true, "status": "connected", "statusError": "", "port": e.port, "logs": logsPayload,
		"connections": connPayload, "connectionError": err != nil, "startedAt": e.startedAt, "capture": e.capture, "routeLabels": e.routeLabels,
		"downBps": e.downBps.Load(), "upBps": e.upBps.Load(), "downTotal": downTotal, "upTotal": upTotal,
		"groups": e.groups, "activeMembers": active, "recordedDomains": recorded, "recordStartedAt": recordStarted, "recording": recording,
	})
}

func (app *application) action(w http.ResponseWriter, r *http.Request) {
	raw, err := readLimited(r.Body)
	var input actionInput
	if err != nil || json.Unmarshal(raw, &input) != nil {
		respond(w, 400, object{"error": "Некорректный запрос или слишком большой файл"})
		return
	}
	if input.Action == "probe" {
		app.mu.Lock()
		e := app.core
		app.mu.Unlock()
		if e == nil || !e.running() {
			respond(w, 400, object{"error": "Сначала подключите Rift"})
			return
		}
		result, err := e.probe(r.Context(), input.Value)
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		respond(w, 200, result)
		return
	}
	if input.Action == "open-github" {
		openExternalURL("https://github.com/" + githubRepo)
		respond(w, 200, object{"ok": true})
		return
	}
	if input.Action == "create-shortcut" {
		if err := createDesktopShortcut(); err != nil {
			respond(w, 400, object{"error": "Не удалось создать ярлык: " + err.Error()})
			return
		}
		respond(w, 200, object{"ok": true})
		return
	}
	if input.Action == "export-backup" {
		raw, err := app.exportBackupJSON()
		if err != nil {
			respond(w, 500, object{"error": "Не удалось подготовить резервную копию: " + err.Error()})
			return
		}
		savePath, ok, err := pickSaveFile("rift-backup.json")
		if errors.Is(err, errNativeDialogUnsupported) {
			respond(w, 200, object{"fallback": true, "name": "rift-backup.json", "text": string(raw)})
			return
		}
		if err != nil {
			respond(w, 400, object{"error": "Не удалось открыть диалог сохранения: " + err.Error()})
			return
		}
		if !ok {
			respond(w, 200, object{"cancelled": true})
			return
		}
		if err := os.WriteFile(savePath, raw, 0600); err != nil {
			respond(w, 400, object{"error": "Не удалось сохранить файл: " + err.Error()})
			return
		}
		respond(w, 200, object{"saved": true, "path": savePath})
		return
	}
	if input.Action == "import-backup-file" {
		openPath, ok, err := pickOpenFile()
		if errors.Is(err, errNativeDialogUnsupported) {
			respond(w, 200, object{"fallback": true})
			return
		}
		if err != nil {
			respond(w, 400, object{"error": "Не удалось открыть диалог выбора файла: " + err.Error()})
			return
		}
		if !ok {
			respond(w, 200, object{"cancelled": true})
			return
		}
		info, err := os.Stat(openPath)
		if err != nil {
			respond(w, 400, object{"error": "Не удалось прочитать файл: " + err.Error()})
			return
		}
		if info.Size() > maxInput {
			respond(w, 400, object{"error": "Файл резервной копии больше 8 МБ"})
			return
		}
		data, err := os.ReadFile(openPath)
		if err != nil {
			respond(w, 400, object{"error": "Не удалось прочитать файл: " + err.Error()})
			return
		}
		imported, err := app.importBackupJSON(data)
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		respond(w, 200, imported)
		return
	}
	if input.Action == "import-backup" {
		imported, err := app.importBackupJSON([]byte(input.Text))
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		respond(w, 200, imported)
		return
	}
	if input.Action == "check-update" {
		info, err := checkForUpdate(r.Context())
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		respond(w, 200, info)
		return
	}
	if input.Action == "apply-update" {
		info, err := checkForUpdate(r.Context())
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		if !info.Available || info.DownloadURL == "" {
			respond(w, 400, object{"error": "Новых обновлений нет"})
			return
		}
		if err := app.applyWindowsUpdate(r.Context(), info.DownloadURL); err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		respond(w, 200, object{"updating": true, "version": info.LatestVersion})
		return
	}
	if input.Action == "geoip" {
		host := strings.TrimSpace(input.Value)
		info, err := lookupGeoIP(r.Context(), host)
		if err != nil {
			respond(w, 200, object{"found": false})
			return
		}
		respond(w, 200, info)
		return
	}
	if input.Action == "speed-test" {
		app.mu.Lock()
		e := app.core
		app.mu.Unlock()
		if e == nil || !e.running() {
			respond(w, 400, object{"error": "Сначала подключите Rift"})
			return
		}
		result, err := e.speedTest(r.Context())
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		respond(w, 200, result)
		return
	}
	if input.Action == "delay" {
		app.mu.Lock()
		idx := slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID })
		var target profile
		if idx >= 0 {
			target = app.state.Profiles[idx]
		}
		app.mu.Unlock()
		if idx < 0 {
			respond(w, 400, object{"error": "Сервер не найден"})
			return
		}
		delay, err := tcpPingProfile(r.Context(), target)
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		respond(w, 200, object{"delay": delay, "mode": "tcp"})
		return
	}
	if input.Action == "connect" {
		app.mu.Lock()
		capture := app.state.Capture
		app.mu.Unlock()
		if capture == "tun" && runtime.GOOS == "windows" && !isAdmin() {
			if err := relaunchElevated("-auto-connect"); err != nil {
				msg := "Для режима TUN требуются права администратора. Подтвердите запрос UAC или запустите Rift от имени администратора."
				app.mu.Lock()
				app.setConnStatus("error", msg)
				app.mu.Unlock()
				respond(w, 400, object{"error": msg})
				return
			}
			app.mu.Lock()
			app.setConnStatus("connecting", "")
			app.mu.Unlock()
			time.AfterFunc(120*time.Millisecond, func() {
				select {
				case app.closing <- struct{}{}:
				default:
				}
			})
			respond(w, 200, object{"status": "connecting", "elevating": true})
			return
		}
		app.startConnectAsync()
		respond(w, 200, object{"status": "connecting"})
		return
	}
	if input.Action == "disconnect" {
		app.mu.Lock()
		if app.connectCancel != nil {
			app.connectCancel()
			app.connectCancel = nil
		}
		old := app.core
		app.core = nil
		app.setConnStatus("disconnected", "")
		app.mu.Unlock()
		if old != nil {
			old.stop()
		}
		respond(w, 200, object{"status": "disconnected"})
		return
	}
	if input.Action == "subscription" {
		parsed, err := safeRemoteURL(input.Value)
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		name := strings.TrimSpace(input.Name)
		if name == "" {
			name = parsed.Hostname()
		}
		app.mu.Lock()
		proxyAddr := app.activeProxyURL()
		app.mu.Unlock()
		profiles, headers, err := fetchSubscriptionProfiles(r.Context(), parsed.String(), proxyAddr)
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		sub := subscription{
			ID:      randomID(),
			Name:    name,
			URL:     parsed.String(),
			Usage:   headers.Get("Subscription-Userinfo"),
			Updated: time.Now().Format(time.RFC3339),
		}
		app.mu.Lock()
		app.applySubscriptionProfiles(sub.ID, profiles)
		app.state.Subscriptions = append(app.state.Subscriptions, sub)
		err = app.save()
		app.mu.Unlock()
		if err != nil {
			respond(w, 500, object{"error": err.Error()})
			return
		}
		respond(w, 200, object{"count": len(profiles), "name": sub.Name})
		return
	}
	if input.Action == "refresh" {
		app.mu.Lock()
		index := slices.IndexFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == input.ID })
		if index < 0 {
			app.mu.Unlock()
			respond(w, 400, object{"error": "подписка не найдена"})
			return
		}
		sub := app.state.Subscriptions[index]
		proxyAddr := app.activeProxyURL()
		app.mu.Unlock()
		profiles, headers, err := fetchSubscriptionProfiles(r.Context(), sub.URL, proxyAddr)
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		app.mu.Lock()
		index = slices.IndexFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == sub.ID })
		if index < 0 {
			app.mu.Unlock()
			respond(w, 400, object{"error": "подписка не найдена"})
			return
		}
		app.applySubscriptionProfiles(sub.ID, profiles)
		app.state.Subscriptions[index].Usage = headers.Get("Subscription-Userinfo")
		app.state.Subscriptions[index].Updated = time.Now().Format(time.RFC3339)
		updatedName := app.state.Subscriptions[index].Name
		err = app.save()
		app.mu.Unlock()
		if err != nil {
			respond(w, 500, object{"error": err.Error()})
			return
		}
		respond(w, 200, object{"count": len(profiles), "name": updatedName})
		return
	}
	app.mu.Lock()
	defer app.mu.Unlock()
	output, err := app.apply(r, input)
	if err != nil {
		respond(w, 400, object{"error": err.Error()})
		return
	}
	respond(w, 200, output)
}

func (app *application) apply(r *http.Request, input actionInput) (object, error) {
	out := object{}
	switch input.Action {
	case "profile-details":
		return app.profileDetails(input.ID)
	case "save-profile", "copy-profile":
		return app.saveProfile(r.Context(), input)
	case "save-group":
		return app.saveGroup(input)
	case "save-dns":
		return out, app.saveDNS(input.Name, input.DNS)
	case "save-host":
		return out, app.saveHost(input.Name, input.ID, input.Value, input.Text)
	case "select-group-member":
		e := app.core
		if e == nil || !e.running() {
			return nil, fmt.Errorf("сначала подключите Rift")
		}
		index := slices.IndexFunc(e.groups, func(group proxyGroupView) bool { return group.Tag == input.ID })
		if index < 0 || e.groups[index].Kind != "select" ||
			!slices.Contains(e.groups[index].MemberTags, input.Value) {
			return nil, fmt.Errorf("этот сервер нельзя выбрать вручную в данной группе")
		}
		body, err := json.Marshal(object{"name": input.Value})
		if err != nil {
			return nil, err
		}
		if err := e.request(r.Context(), http.MethodPut, "/proxies/"+url.PathEscape(input.ID), bytes.NewReader(body), nil); err != nil {
			return nil, err
		}
		if app.state.SelectedMembers == nil {
			app.state.SelectedMembers = make(map[string]string)
		}
		app.state.SelectedMembers[e.groups[index].Name] = input.Value
	case "start-domain-record":
		if app.core == nil || !app.core.running() || app.core.recorder == nil {
			return nil, fmt.Errorf("сначала подключите Rift")
		}
		started := app.core.recorder.reset()
		app.core.setDomainRecording(true)
		return object{"recordStartedAt": started, "recording": true}, nil
	case "toggle-domain-record":
		if app.core == nil || !app.core.running() || app.core.recorder == nil {
			return nil, fmt.Errorf("сначала подключите Rift")
		}
		app.core.setDomainRecording(input.Enabled)
		return object{"recording": input.Enabled}, nil
	case "save-rule-group":
		if input.RuleGroup == nil {
			return nil, fmt.Errorf("укажите параметры группы правил")
		}
		doc, err := app.ensureActiveConfig()
		if err != nil {
			return nil, err
		}
		updated, err := upsertRuleGroupText(doc.Text, input.RuleGroup.Original, ruleGroup{
			Name:    input.RuleGroup.Name,
			Policy:  input.RuleGroup.Policy,
			Enabled: input.RuleGroup.Enabled,
			Icon:    input.RuleGroup.Icon,
			Rules:   input.RuleGroup.Rules,
		})
		if err != nil {
			return nil, err
		}
		if err := app.saveDocumentText(doc, updated); err != nil {
			return nil, err
		}
		return object{"reloaded": app.reloadIfRunning(r.Context()) == nil}, nil
	case "toggle-rule-group":
		doc, err := app.ensureActiveConfig()
		if err != nil {
			return nil, err
		}
		updated, err := toggleRuleGroupText(doc.Text, input.Name, input.Enabled)
		if err != nil {
			return nil, err
		}
		if err := app.saveDocumentText(doc, updated); err != nil {
			return nil, err
		}
		return object{"reloaded": app.reloadIfRunning(r.Context()) == nil}, nil
	case "delete-rule-group":
		doc, err := app.ensureActiveConfig()
		if err != nil {
			return nil, err
		}
		updated, err := deleteRuleGroupText(doc.Text, input.Name)
		if err != nil {
			return nil, err
		}
		if err := app.saveDocumentText(doc, updated); err != nil {
			return nil, err
		}
		return object{"reloaded": app.reloadIfRunning(r.Context()) == nil}, nil
	case "add-rules-to-group":
		if input.RuleGroup == nil || strings.TrimSpace(input.RuleGroup.Name) == "" {
			return nil, fmt.Errorf("укажите группу правил")
		}
		doc, err := app.ensureActiveConfig()
		if err != nil {
			return nil, err
		}
		updated, added, err := addRulesToGroupText(doc.Text, input.RuleGroup.Name, input.RuleGroup.Policy, input.RuleGroup.Icon, input.Entries)
		if err != nil {
			return nil, err
		}
		if err := app.saveDocumentText(doc, updated); err != nil {
			return nil, err
		}
		return object{"added": added, "reloaded": app.reloadIfRunning(r.Context()) == nil}, nil
	case "add-manual-rule":
		if input.RuleEntry == nil {
			return nil, fmt.Errorf("укажите параметры правила")
		}
		doc, err := app.ensureActiveConfig()
		if err != nil {
			return nil, err
		}
		line := formatRuleLine(*input.RuleEntry)
		if err := app.saveDocumentText(doc, insertInSection(doc.Text, "Rule", line)); err != nil {
			return nil, err
		}
		return object{"reloaded": app.reloadIfRunning(r.Context()) == nil}, nil
	case "delete-manual-rule":
		doc, err := app.ensureActiveConfig()
		if err != nil {
			return nil, err
		}
		updated, err := deleteManualRuleText(doc.Text, input.Line, input.Text)
		if err != nil {
			return nil, err
		}
		if err := app.saveDocumentText(doc, updated); err != nil {
			return nil, err
		}
		return object{"reloaded": app.reloadIfRunning(r.Context()) == nil}, nil
	case "connect":
		if app.core != nil {
			app.core.stop()
			app.core = nil
		}
		e, err := app.startEngine(r.Context(), app.state)
		if err != nil {
			return nil, err
		}
		app.core, app.proxyPort = e, e.port
		return out, nil
	case "open-browser":
		if app.core == nil || !app.core.running() {
			return nil, fmt.Errorf("Подключите Rift, чтобы открыть браузер через прокси")
		}
		return out, openProxiedBrowser(app.dir, app.core.port, "https://gemini.google.com/app")
	case "disconnect":
		if app.core != nil {
			app.core.stop()
			app.core = nil
		}
		return out, nil
	case "quit":
		time.AfterFunc(150*time.Millisecond, func() {
			select {
			case app.closing <- struct{}{}:
			default:
			}
		})
		return out, nil
	case "listen":
		if !contains([]string{"local", "system", "tun"}, input.Value) {
			return nil, fmt.Errorf("неизвестный режим захвата")
		}
		app.state.Capture = input.Value
		if err := app.save(); err != nil {
			return nil, err
		}
		out["reloaded"] = app.reloadIfRunning(r.Context()) == nil
		return out, nil
	case "mode":
		if !contains([]string{"direct", "proxy", "rules"}, input.Value) {
			return nil, fmt.Errorf("неизвестный режим маршрутизации")
		}
		app.state.Mode = input.Value
		if err := app.save(); err != nil {
			return nil, err
		}
		out["reloaded"] = app.reloadIfRunning(r.Context()) == nil
		return out, nil
	case "window-size":
		if input.Width >= 640 && input.Width <= 3840 && input.Height >= 480 && input.Height <= 2160 {
			if app.state.WindowWidth == input.Width && app.state.WindowHeight == input.Height {
				return out, nil
			}
			app.state.WindowWidth = input.Width
			app.state.WindowHeight = input.Height
		} else {
			return out, nil
		}
	case "theme":
		if input.Value != "light" && input.Value != "dark" {
			return nil, fmt.Errorf("неизвестная тема")
		}
		if app.state.Theme == input.Value {
			return out, nil
		}
		app.state.Theme = input.Value
		if activeNativeUI != nil {
			activeNativeUI.setTheme(input.Value == "dark")
		}
	case "autostart":
		if err := setAutoStart(input.Enabled); err != nil {
			return nil, err
		}
		app.state.AutoStart = input.Enabled
	case "sub-update-hours":
		if !contains([]string{"0", "1", "3", "6", "12", "24"}, fmt.Sprintf("%d", input.Hours)) {
			return nil, fmt.Errorf("некорректный интервал обновления")
		}
		app.state.SubUpdateHours = input.Hours
	case "app-icon":
		if !contains([]string{"dark", "light", "blue", "metal"}, input.Value) {
			return nil, fmt.Errorf("неизвестный стиль иконки")
		}
		app.state.AppIcon = input.Value
		if activeNativeUI != nil {
			activeNativeUI.setAppIcon(input.Value)
		}
	case "perf-settings":
		if input.Perf == nil {
			return nil, fmt.Errorf("не указаны параметры производительности")
		}
		if input.Perf.DNSStrategy != "" && !contains([]string{"prefer_ipv4", "ipv4_only", "prefer_ipv6"}, input.Perf.DNSStrategy) {
			return nil, fmt.Errorf("некорректная стратегия DNS")
		}
		if input.Perf.SecureDNS != "" && !contains([]string{"auto", "cloudflare-doh", "google-doh", "quad9-doh", "adguard-doh", "cloudflare-dot", "google-dot", "udp"}, input.Perf.SecureDNS) {
			return nil, fmt.Errorf("некорректный режим защищённого DNS")
		}
		if input.Perf.TUNStack != "" && !contains([]string{"mixed", "system", "gvisor"}, input.Perf.TUNStack) {
			return nil, fmt.Errorf("некорректный стек TUN")
		}
		if input.Perf.TUNMTU != 0 && (input.Perf.TUNMTU < 1280 || input.Perf.TUNMTU > 9000) {
			return nil, fmt.Errorf("MTU должен быть от 1280 до 9000")
		}
		app.state.DebugLog = input.Perf.DebugLog
		app.state.DisableHTTPProxy = input.Perf.DisableHTTPProxy
		app.state.DNSStrategy = input.Perf.DNSStrategy
		if input.Perf.SecureDNS != "" {
			app.state.SecureDNS = input.Perf.SecureDNS
		}
		app.state.TUNStack = input.Perf.TUNStack
		app.state.TUNMTU = input.Perf.TUNMTU
	case "profile":
		if slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID }) < 0 {
			return nil, fmt.Errorf("сервер не найден")
		}
		app.state.ActiveProfile = input.ID
		if app.core != nil && app.core.running() {
			if body, err := json.Marshal(object{"name": "node-" + input.ID}); err == nil {
				_ = app.core.request(r.Context(), http.MethodPut, "/proxies/proxy", bytes.NewReader(body), nil)
			}
		}
	case "remove-profile":
		if slices.ContainsFunc(app.state.Profiles, func(p profile) bool {
			return p.Outbound["detour"] == "node-"+input.ID
		}) {
			return nil, fmt.Errorf("сервер используется в цепочке прокси")
		}
		app.state.Profiles = slices.DeleteFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID })
		app.selectProfile()
	case "rename-profile":
		index := slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID })
		newName := strings.TrimSpace(input.Name)
		if index < 0 || newName == "" || strings.ContainsAny(newName, ",|\r\n") {
			return nil, fmt.Errorf("укажите корректное название сервера")
		}
		p := &app.state.Profiles[index]
		oldName := p.Name
		if p.OriginalName == "" {
			p.OriginalName = oldName
		}
		p.Name = newName
		p.CustomName = newName != p.OriginalName
		if oldName != "" && oldName != newName {
			app.renamePolicyReferences(oldName, newName)
		}
	case "reset-profile-name":
		index := slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID })
		if index < 0 {
			return nil, fmt.Errorf("сервер не найден")
		}
		p := &app.state.Profiles[index]
		if p.OriginalName == "" {
			return out, nil
		}
		oldName := p.Name
		p.Name = p.OriginalName
		p.CustomName = false
		if oldName != "" && oldName != p.Name {
			app.renamePolicyReferences(oldName, p.Name)
		}
	case "profiles":
		parsed, rejected := parseProfiles(input.Text)
		if len(parsed) == 0 {
			return nil, fmt.Errorf("поддерживаемые ссылки серверов не найдены")
		}
		app.state.Profiles = append(app.state.Profiles, parsed...)
		app.selectProfile()
		out["imported"], out["rejected"] = len(parsed), rejected
	case "socks":
		host, port, err := net.SplitHostPort(input.Value)
		if err != nil {
			return nil, fmt.Errorf("укажите адрес и порт в формате host:port")
		}
		server, err := serverFields(host, port)
		if err != nil {
			return nil, err
		}
		server["type"], server["version"] = "socks", "5"
		username, password, _ := strings.Cut(input.Text, "\n")
		if username != "" {
			server["username"], server["password"] = username, password
		}
		app.state.Profiles = append(app.state.Profiles, newProfile(input.Name, server))
		app.selectProfile()
	case "subscription":
		parsed, err := safeRemoteURL(input.Value)
		if err != nil {
			return nil, err
		}
		name := strings.TrimSpace(input.Name)
		if name == "" {
			name = parsed.Hostname()
		}
		sub := subscription{ID: randomID(), Name: name, URL: parsed.String()}
		result, count, err := app.updateSubscription(r.Context(), sub)
		if err != nil {
			return nil, err
		}
		app.state.Subscriptions = append(app.state.Subscriptions, result)
		out["count"], out["name"] = count, result.Name
	case "refresh":
		index := slices.IndexFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == input.ID })
		if index < 0 {
			return nil, fmt.Errorf("подписка не найдена")
		}
		result, count, err := app.updateSubscription(r.Context(), app.state.Subscriptions[index])
		if err != nil {
			return nil, err
		}
		app.state.Subscriptions[index] = result
		out["count"], out["name"] = count, result.Name
	case "rename-subscription":
		index := slices.IndexFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == input.ID })
		newName := strings.TrimSpace(input.Name)
		if index < 0 || newName == "" || strings.ContainsAny(newName, "\r\n") {
			return nil, fmt.Errorf("укажите корректное название подписки")
		}
		app.state.Subscriptions[index].Name = newName
	case "remove-subscription":
		app.state.Subscriptions = slices.DeleteFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == input.ID })
		app.state.Profiles = slices.DeleteFunc(app.state.Profiles, func(p profile) bool { return p.Source == input.ID })
		app.selectProfile()
	case "document":
		if err := app.putDocument(document{Name: input.Name, Text: input.Text, Enabled: input.Enabled}); err != nil {
			return nil, err
		}
	case "download-document":
		address, err := safeRemoteURL(input.Value)
		if err != nil {
			return nil, err
		}
		name := strings.TrimSpace(input.Name)
		if name == "" {
			name = path.Base(address.Path)
		}
		data, _, err := fetch(r.Context(), address.String())
		if err != nil {
			return nil, err
		}
		if !slices.ContainsFunc(parseDocument(string(data)), func(line configLine) bool { return line.Section != "" }) &&
			!strings.HasSuffix(strings.ToLower(name), ".js") {
			return nil, fmt.Errorf("по ссылке не найден файл конфигурации")
		}
		if err := app.addDocument(document{Name: name, Text: string(data)}); err != nil {
			return nil, err
		}
		return object{"name": name}, nil
	case "duplicate-document":
		for _, files := range [][]document{app.state.Documents, app.state.Modules} {
			for _, file := range files {
				if file.Name == input.Name {
					return out, app.addDocument(document{Name: strings.TrimSpace(input.Value), Text: file.Text})
				}
			}
		}
		return nil, fmt.Errorf("файл конфигурации не найден")
	case "rename-document":
		oldName := strings.TrimSpace(input.Name)
		newName := strings.TrimSpace(input.Value)
		if oldName == "" || newName == "" || strings.ContainsAny(newName, `/\:*?"<>|`+"\r\n") {
			return nil, fmt.Errorf("укажите корректное название файла")
		}
		for _, list := range []*[]document{&app.state.Documents, &app.state.Modules} {
			idx := slices.IndexFunc(*list, func(d document) bool { return d.Name == oldName })
			if idx < 0 {
				continue
			}
			oldExt := strings.ToLower(path.Ext(oldName))
			if path.Ext(newName) == "" && oldExt != "" {
				newName += oldExt
			}
			if !strings.EqualFold(path.Ext(newName), oldExt) {
				return nil, fmt.Errorf("расширение файла должно остаться %s", oldExt)
			}
			if slices.ContainsFunc(*list, func(d document) bool { return d.Name == newName && d.Name != oldName }) {
				return nil, fmt.Errorf("файл с таким названием уже существует")
			}
			(*list)[idx].Name = newName
			if app.state.ActiveDoc == oldName {
				app.state.ActiveDoc = newName
			}
			out["name"] = newName
			return out, app.save()
		}
		return nil, fmt.Errorf("файл конфигурации не найден")
	case "delete-document":
		target := strings.TrimSpace(input.Name)
		for _, list := range []*[]document{&app.state.Documents, &app.state.Modules} {
			idx := slices.IndexFunc(*list, func(d document) bool { return d.Name == target })
			if idx < 0 {
				continue
			}
			if list == &app.state.Documents && app.state.ActiveDoc == target && app.core != nil && app.core.running() {
				return nil, fmt.Errorf("отключите VPN перед удалением активной конфигурации")
			}
			*list = slices.Delete(*list, idx, idx+1)
			if app.state.ActiveDoc == target {
				app.state.ActiveDoc = ""
				if len(app.state.Documents) > 0 {
					app.state.ActiveDoc = app.state.Documents[0].Name
				}
			}
			return out, app.save()
		}
		return nil, fmt.Errorf("файл конфигурации не найден")
	case "active-document":
		idx := slices.IndexFunc(app.state.Documents, func(d document) bool { return d.Name == input.Name })
		if idx < 0 {
			return nil, fmt.Errorf("конфигурация не найдена")
		}
		app.state.ActiveDoc = input.Name
		app.state.Documents[idx].Enabled = true
	case "quick-rule":
		fields := strings.SplitN(input.Text, "\n", 2)
		if len(fields) != 2 || !validHostName(fields[0]) || strings.ContainsAny(fields[1], ",\r\n") {
			return nil, fmt.Errorf("укажите домен и политику")
		}
		groups := compile(app.state, 10808, 9090, "preview").Groups
		if !contains([]string{"DIRECT", "PROXY", "REJECT"}, fields[1]) &&
			!slices.ContainsFunc(groups, func(group proxyGroupView) bool { return group.Name == fields[1] }) {
			return nil, fmt.Errorf("политика или группа не найдена")
		}
		index := slices.IndexFunc(app.state.Documents, func(d document) bool { return d.Name == app.state.ActiveDoc })
		if index < 0 {
			if err := app.putDocument(document{Name: "local.conf", Text: "[Rule]\nFINAL,DIRECT\n", Enabled: true}); err != nil {
				return nil, err
			}
			index = len(app.state.Documents) - 1
		}
		rule := "DOMAIN-SUFFIX," + fields[0] + "," + fields[1]
		doc := &app.state.Documents[index]
		return out, app.saveDocumentText(doc, insertInSection(doc.Text, "Rule", rule))
	default:
		return nil, fmt.Errorf("неизвестное действие")
	}
	return out, app.save()
}

func (app *application) ensureActiveConfig() (*document, error) {
	index := slices.IndexFunc(app.state.Documents, func(d document) bool { return d.Name == app.state.ActiveDoc })
	if index < 0 {
		if err := app.putDocument(document{Name: "local.conf", Text: "[Rule]\nFINAL,PROXY\n", Enabled: true}); err != nil {
			return nil, err
		}
		index = len(app.state.Documents) - 1
	}
	return &app.state.Documents[index], nil
}

func (app *application) startConnectAsync() {
	app.mu.Lock()
	if app.connectCancel != nil {
		app.connectCancel()
		app.connectCancel = nil
	}
	old := app.core
	app.core = nil
	cfgState := app.state
	connCtx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	app.connectCancel = cancel
	app.setConnStatus("connecting", "")
	app.mu.Unlock()

	go func() {
		if old != nil {
			old.stop()
		}
		e, err := app.startEngine(connCtx, cfgState)
		app.mu.Lock()
		if connCtx.Err() == context.Canceled {
			app.mu.Unlock()
			cancel()
			if e != nil {
				e.stop()
			}
			return
		}
		app.connectCancel = nil
		if err != nil {
			app.setConnStatus("error", err.Error())
			app.mu.Unlock()
			cancel()
			return
		}
		app.core, app.proxyPort = e, e.port
		app.setConnStatus("connected", "")
		app.mu.Unlock()
		cancel()

		app.watchEngine(e)
	}()
}

func (app *application) watchEngine(eng *engine) {
	go func() {
		<-eng.done
		app.mu.Lock()
		if app.core == eng {
			app.core = nil
			if app.connStatus != "disconnected" {
				app.setConnStatus("error", "Ядро неожиданно остановилось")
			}
		}
		app.mu.Unlock()
	}()
}

func (app *application) reloadIfRunning(ctx context.Context) error {
	if app.core == nil || !app.core.running() {
		return nil
	}
	oldRecorder := app.core.recorder
	app.core.stop()
	app.core = nil
	e, err := app.startEngine(ctx, app.state)
	if err != nil {
		app.setConnStatus("error", err.Error())
		return err
	}
	if oldRecorder != nil {
		e.recorder = oldRecorder
		if oldRecorder.isEnabled() {
			e.setDomainRecording(true)
		}
	}
	app.core, app.proxyPort = e, e.port
	app.setConnStatus("connected", "")
	app.watchEngine(e)
	return nil
}

func (app *application) addDocument(doc document) error {
	for _, files := range [][]document{app.state.Documents, app.state.Modules} {
		if slices.ContainsFunc(files, func(file document) bool { return strings.EqualFold(file.Name, doc.Name) }) {
			return fmt.Errorf("файл с таким именем уже есть")
		}
	}
	previous := app.state
	if err := app.putDocument(doc); err != nil {
		return err
	}
	if err := app.save(); err != nil {
		app.state = previous
		return err
	}
	return nil
}

func insertInSection(text, section, entry string) string {
	lines := strings.Split(text, "\n")
	ending := "\n"
	if strings.Contains(text, "\r\n") {
		ending = "\r\n"
	}
	header := "[" + section + "]"
	for index, line := range lines {
		if strings.EqualFold(strings.TrimSpace(strings.TrimPrefix(line, "\uFEFF")), header) {
			lines[index] = strings.TrimSuffix(line, "\r") + strings.TrimSuffix(ending, "\n")
			if index == len(lines)-1 {
				lines = append(lines, "")
			}
			return strings.Join(slices.Insert(lines, index+1, entry+strings.TrimSuffix(ending, "\n")), "\n")
		}
	}
	return strings.TrimRight(text, "\r\n") + ending + ending + header + ending + entry + ending
}

func (app *application) selectProfile() {
	if slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == app.state.ActiveProfile }) >= 0 {
		return
	}
	app.state.ActiveProfile = ""
	if len(app.state.Profiles) > 0 {
		app.state.ActiveProfile = app.state.Profiles[0].ID
	}
}

func profileOutboundKey(p profile) string {
	raw, _ := json.Marshal(p.Outbound)
	return string(raw)
}

func (app *application) applySubscriptionProfiles(subID string, profiles []profile) {
	byExact := make(map[string]profile)
	byOutbound := make(map[string][]profile)
	for _, p := range app.state.Profiles {
		if p.Source == subID {
			orig := p
			if orig.OriginalName != "" {
				orig.Name = orig.OriginalName
			}
			byExact[profileKey(orig)] = p
			okKey := profileOutboundKey(p)
			byOutbound[okKey] = append(byOutbound[okKey], p)
		}
	}
	usedIDs := make(map[string]bool)
	for index := range profiles {
		p := &profiles[index]
		p.Source = subID
		p.OriginalName = p.Name
		var prev profile
		found := false
		exactKey := profileKey(*p)
		if cand, ok := byExact[exactKey]; ok && !usedIDs[cand.ID] {
			prev, found = cand, true
			delete(byExact, exactKey)
		} else {
			okKey := profileOutboundKey(*p)
			for _, cand := range byOutbound[okKey] {
				if !usedIDs[cand.ID] {
					prev, found = cand, true
					break
				}
			}
		}
		if found {
			usedIDs[prev.ID] = true
			p.ID = prev.ID
			if prev.CustomName && prev.Name != "" {
				p.Name = prev.Name
				p.CustomName = true
			}
		}
	}
	app.state.Profiles = slices.DeleteFunc(app.state.Profiles, func(p profile) bool { return p.Source == subID })
	app.state.Profiles = append(app.state.Profiles, profiles...)
	app.selectProfile()
}

func isDummyProfile(p profile) bool {
	host, _ := p.Outbound["server"].(string)
	host = strings.ToLower(strings.TrimSpace(host))
	nameLower := strings.ToLower(p.Name)
	return host == "0.0.0.0" ||
		host == "127.0.0.1" ||
		host == "google.com" ||
		strings.Contains(nameLower, "not supported") ||
		strings.Contains(nameLower, "обновите подписку")
}

func (app *application) activeProxyURL() string {
	if app.core != nil && app.proxyPort > 0 {
		return fmt.Sprintf("http://127.0.0.1:%d", app.proxyPort)
	}
	return ""
}

func fetchSubscriptionProfiles(ctx context.Context, subURL, proxyAddr string) ([]profile, http.Header, error) {
	agents := []string{"Happ/2.5.0", "HiddifyNext/2.5.7", "v2rayNG/1.9.16", "Shadowrocket/2100"}
	var bestProfiles []profile
	var bestHeaders http.Header
	var lastErr error
	var lastRejected int
	for _, ua := range agents {
		if ctx.Err() != nil {
			return nil, nil, ctx.Err()
		}
		text, headers, err := fetchWithOptions(ctx, subURL, ua, proxyAddr)
		if err != nil {
			lastErr = err
			continue
		}
		profiles, rejected := parseProfiles(string(text))
		lastRejected = rejected
		if len(profiles) == 0 {
			continue
		}
		var real []profile
		for _, p := range profiles {
			if !isDummyProfile(p) {
				real = append(real, p)
			}
		}
		if len(real) > 0 {
			bestProfiles = real
			bestHeaders = headers
			break
		}
		if len(bestProfiles) == 0 {
			bestProfiles = profiles
			bestHeaders = headers
		}
	}
	if len(bestProfiles) == 0 {
		if lastErr != nil {
			return nil, nil, lastErr
		}
		return nil, nil, fmt.Errorf("в подписке не найдено поддерживаемых серверов (отклонено: %d)", lastRejected)
	}
	return bestProfiles, bestHeaders, nil
}

func (app *application) updateSubscription(ctx context.Context, sub subscription) (subscription, int, error) {
	bestProfiles, bestHeaders, err := fetchSubscriptionProfiles(ctx, sub.URL, app.activeProxyURL())
	if err != nil {
		return sub, 0, err
	}
	app.applySubscriptionProfiles(sub.ID, bestProfiles)
	sub.Usage = bestHeaders.Get("Subscription-Userinfo")
	sub.Updated = time.Now().Format(time.RFC3339)
	return sub, len(bestProfiles), nil
}

func (app *application) autoRefreshLoop(stop <-chan struct{}) {
	loopCtx, loopCancel := context.WithCancel(context.Background())
	go func() {
		<-stop
		loopCancel()
	}()
	defer loopCancel()
	initial := time.NewTimer(25 * time.Second)
	ticker := time.NewTicker(10 * time.Minute)
	defer initial.Stop()
	defer ticker.Stop()
	check := func() {
		app.mu.Lock()
		hours := app.state.SubUpdateHours
		subs := slices.Clone(app.state.Subscriptions)
		proxyAddr := app.activeProxyURL()
		app.mu.Unlock()
		if hours <= 0 || len(subs) == 0 {
			return
		}
		interval := time.Duration(hours) * time.Hour
		for _, sub := range subs {
			if loopCtx.Err() != nil {
				return
			}
			if sub.Updated != "" {
				if ts, err := time.Parse(time.RFC3339, sub.Updated); err == nil && time.Since(ts) < interval {
					continue
				}
			}
			ctx, cancel := context.WithTimeout(loopCtx, 30*time.Second)
			profiles, headers, err := fetchSubscriptionProfiles(ctx, sub.URL, proxyAddr)
			cancel()
			if err != nil || len(profiles) == 0 {
				continue
			}
			app.mu.Lock()
			idx := slices.IndexFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == sub.ID })
			if idx >= 0 {
				app.applySubscriptionProfiles(sub.ID, profiles)
				app.state.Subscriptions[idx].Usage = headers.Get("Subscription-Userinfo")
				app.state.Subscriptions[idx].Updated = time.Now().Format(time.RFC3339)
				_ = app.save()
			}
			app.mu.Unlock()
		}
	}
	for {
		select {
		case <-stop:
			return
		case <-initial.C:
			check()
		case <-ticker.C:
			check()
		}
	}
}

func (app *application) renamePolicyReferences(oldName, newName string) {
	for i := range app.state.Documents {
		doc := &app.state.Documents[i]
		parsed := parseRuleGroups(doc.Text)
		for _, g := range parsed.Groups {
			if !g.Implicit && strings.EqualFold(g.Policy, oldName) {
				g.Policy = newName
				if updated, err := upsertRuleGroupText(doc.Text, g.Name, g); err == nil {
					doc.Text = updated
				}
			}
		}
	}
}

func profileKey(p profile) string {
	raw, _ := json.Marshal(p.Outbound)
	return p.Name + "\n" + string(raw)
}

func (app *application) exportBackupJSON() ([]byte, error) {
	app.mu.Lock()
	defer app.mu.Unlock()
	return json.MarshalIndent(app.state, "", "  ")
}

func (app *application) importBackupJSON(raw []byte) (object, error) {
	trimmed := strings.TrimSpace(strings.TrimPrefix(string(raw), "\uFEFF"))
	if trimmed == "" {
		return nil, fmt.Errorf("пустой файл резервной копии")
	}
	var payload map[string]json.RawMessage
	if err := json.Unmarshal([]byte(trimmed), &payload); err != nil || payload == nil {
		return nil, fmt.Errorf("некорректный JSON резервной копии")
	}
	hasKnownKey := false
	for _, k := range []string{"profiles", "subscriptions", "documents", "modules", "confText", "mode", "capture", "activeProfile", "activeProfileId", "activeDoc"} {
		if _, ok := payload[k]; ok {
			hasKnownKey = true
			break
		}
	}
	if !hasKnownKey {
		return nil, fmt.Errorf("в файле не найдены данные резервной копии Rift")
	}

	var winState state
	if err := json.Unmarshal([]byte(trimmed), &winState); err != nil {
		return nil, fmt.Errorf("некорректная структура резервной копии: %v", err)
	}

	// Also support Android backup format (profiles with outboundJson string + confText/confName + activeProfileId)
	var androidProfiles []struct {
		ID           string `json:"id"`
		Name         string `json:"name"`
		OriginalName string `json:"originalName"`
		CustomName   bool   `json:"customName"`
		Source       string `json:"source"`
		OutboundJson string `json:"outboundJson"`
	}
	if pRaw, ok := payload["profiles"]; ok {
		_ = json.Unmarshal(pRaw, &androidProfiles)
	}
	var mergedProfiles []profile
	if _, hasProfiles := payload["profiles"]; hasProfiles {
		for i, p := range winState.Profiles {
			if len(p.Outbound) == 0 && i < len(androidProfiles) && androidProfiles[i].OutboundJson != "" {
				var ob object
				if json.Unmarshal([]byte(androidProfiles[i].OutboundJson), &ob) == nil {
					p.Outbound = ob
				}
			}
			if len(p.Outbound) == 0 {
				continue
			}
			if p.ID == "" {
				p.ID = randomID()[:16]
			}
			if p.OriginalName == "" {
				p.OriginalName = p.Name
			}
			mergedProfiles = append(mergedProfiles, p)
		}
	}

	var confText, confName, androidActiveProfile string
	if ct, ok := payload["confText"]; ok {
		_ = json.Unmarshal(ct, &confText)
	}
	if cn, ok := payload["confName"]; ok {
		_ = json.Unmarshal(cn, &confName)
	}
	if ap, ok := payload["activeProfileId"]; ok {
		_ = json.Unmarshal(ap, &androidActiveProfile)
	}

	app.mu.Lock()
	defer app.mu.Unlock()

	if _, ok := payload["profiles"]; ok {
		app.state.Profiles = mergedProfiles
	}
	if _, ok := payload["subscriptions"]; ok {
		app.state.Subscriptions = winState.Subscriptions
	}
	if _, ok := payload["documents"]; ok {
		app.state.Documents = winState.Documents
		if _, hasActive := payload["activeDoc"]; hasActive {
			app.state.ActiveDoc = winState.ActiveDoc
		} else if len(winState.Documents) > 0 {
			app.state.ActiveDoc = winState.Documents[0].Name
		} else {
			app.state.ActiveDoc = ""
		}
	} else if strings.TrimSpace(confText) != "" {
		name := strings.TrimSpace(confName)
		if name == "" {
			name = "rift.conf"
		}
		if !strings.HasSuffix(strings.ToLower(name), ".conf") {
			name += ".conf"
		}
		_ = app.putDocument(document{Name: name, Text: confText, Enabled: true})
		app.state.ActiveDoc = name
	}
	if _, ok := payload["modules"]; ok {
		app.state.Modules = winState.Modules
	}
	if _, ok := payload["activeProfile"]; ok {
		app.state.ActiveProfile = winState.ActiveProfile
	} else if androidActiveProfile != "" {
		app.state.ActiveProfile = androidActiveProfile
	}
	if app.state.ActiveProfile == "" && len(app.state.Profiles) > 0 {
		app.state.ActiveProfile = app.state.Profiles[0].ID
	}
	if winState.Mode == "rules" || winState.Mode == "proxy" || winState.Mode == "direct" {
		app.state.Mode = winState.Mode
	}
	if winState.Capture == "system" || winState.Capture == "tun" || winState.Capture == "local" {
		app.state.Capture = winState.Capture
	}
	if _, ok := payload["debugLog"]; ok {
		app.state.DebugLog = winState.DebugLog
	}
	if _, ok := payload["disableHttpProxy"]; ok {
		app.state.DisableHTTPProxy = winState.DisableHTTPProxy
	}
	if _, ok := payload["dnsStrategy"]; ok {
		app.state.DNSStrategy = winState.DNSStrategy
	}
	if _, ok := payload["secureDns"]; ok && contains([]string{"auto", "cloudflare-doh", "google-doh", "quad9-doh", "adguard-doh", "cloudflare-dot", "google-dot", "udp"}, winState.SecureDNS) {
		app.state.SecureDNS = winState.SecureDNS
	}
	if _, ok := payload["tunStack"]; ok {
		app.state.TUNStack = winState.TUNStack
	}
	if _, ok := payload["tunMtu"]; ok {
		app.state.TUNMTU = winState.TUNMTU
	}
	if _, ok := payload["selectedMembers"]; ok {
		app.state.SelectedMembers = winState.SelectedMembers
	}
	if _, ok := payload["theme"]; ok && (winState.Theme == "dark" || winState.Theme == "light") {
		app.state.Theme = winState.Theme
		if activeNativeUI != nil {
			activeNativeUI.setTheme(winState.Theme == "dark")
		}
	}
	if _, ok := payload["autoStart"]; ok {
		app.state.AutoStart = winState.AutoStart
	}
	if _, ok := payload["subUpdateHours"]; ok {
		app.state.SubUpdateHours = winState.SubUpdateHours
	}
	if _, ok := payload["appIcon"]; ok && contains([]string{"dark", "light", "blue", "metal"}, winState.AppIcon) {
		app.state.AppIcon = winState.AppIcon
		if activeNativeUI != nil {
			activeNativeUI.setAppIcon(winState.AppIcon)
		}
	}

	if err := app.save(); err != nil {
		return nil, err
	}
	return object{
		"profiles":      len(app.state.Profiles),
		"subscriptions": len(app.state.Subscriptions),
		"documents":     len(app.state.Documents),
	}, nil
}
