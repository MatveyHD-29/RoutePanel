package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"time"
)

const (
	appVersion = "2.5.5"
	githubRepo = "MatveyHD-29/RoutePanel"
)

func openExternalURL(url string) {
	switch runtime.GOOS {
	case "windows":
		cmd := exec.Command("rundll32.exe", "url.dll,FileProtocolHandler", url)
		_ = cmd.Start()
	case "darwin":
		_ = exec.Command("open", url).Start()
	default:
		_ = exec.Command("xdg-open", url).Start()
	}
}

type updateInfo struct {
	CurrentVersion string `json:"currentVersion"`
	LatestVersion  string `json:"latestVersion"`
	Available      bool   `json:"available"`
	ReleaseURL     string `json:"releaseUrl,omitempty"`
	DownloadURL    string `json:"downloadUrl,omitempty"`
	Notes          string `json:"notes,omitempty"`
}

func compareSemver(a, b string) int {
	pa := strings.Split(strings.TrimPrefix(strings.TrimSpace(a), "v"), ".")
	pb := strings.Split(strings.TrimPrefix(strings.TrimSpace(b), "v"), ".")
	n := max(len(pa), len(pb))
	for i := 0; i < n; i++ {
		va, vb := 0, 0
		if i < len(pa) {
			va, _ = strconv.Atoi(strings.SplitN(pa[i], "-", 2)[0])
		}
		if i < len(pb) {
			vb, _ = strconv.Atoi(strings.SplitN(pb[i], "-", 2)[0])
		}
		if va != vb {
			if va < vb {
				return -1
			}
			return 1
		}
	}
	return 0
}

func checkForUpdate(ctx context.Context) (updateInfo, error) {
	info := updateInfo{CurrentVersion: appVersion, LatestVersion: appVersion}
	reqCtx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(reqCtx, http.MethodGet, "https://api.github.com/repos/"+githubRepo+"/releases/latest", nil)
	if err != nil {
		return info, err
	}
	req.Header.Set("User-Agent", "Rift/"+appVersion)
	req.Header.Set("Accept", "application/vnd.github+json")
	resp, err := (&http.Client{Timeout: 10 * time.Second}).Do(req)
	if err != nil {
		return info, fmt.Errorf("не удалось проверить обновления: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusNotFound {
		return info, nil
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return info, fmt.Errorf("GitHub вернул статус %d", resp.StatusCode)
	}
	var release struct {
		TagName string `json:"tag_name"`
		HTMLURL string `json:"html_url"`
		Body    string `json:"body"`
		Assets  []struct {
			Name               string `json:"name"`
			BrowserDownloadURL string `json:"browser_download_url"`
		} `json:"assets"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&release); err != nil {
		return info, err
	}
	latest := strings.TrimPrefix(strings.TrimSpace(release.TagName), "v")
	if latest == "" {
		return info, nil
	}
	info.LatestVersion = latest
	info.ReleaseURL = release.HTMLURL
	info.Notes = strings.TrimSpace(release.Body)
	for _, asset := range release.Assets {
		if strings.EqualFold(asset.Name, "Rift.exe") {
			info.DownloadURL = asset.BrowserDownloadURL
			break
		}
		if info.DownloadURL == "" && strings.EqualFold(asset.Name, "RoutePanel.exe") {
			info.DownloadURL = asset.BrowserDownloadURL
		}
	}
	info.Available = compareSemver(appVersion, latest) < 0 && info.DownloadURL != ""
	return info, nil
}

func (app *application) applyWindowsUpdate(ctx context.Context, downloadURL string) error {
	if runtime.GOOS != "windows" {
		return fmt.Errorf("автообновление поддерживается только на Windows")
	}
	if !strings.HasPrefix(downloadURL, "https://github.com/"+githubRepo+"/releases/download/") &&
		!strings.HasPrefix(downloadURL, "https://objects.githubusercontent.com/") {
		return fmt.Errorf("недопустимый источник обновления")
	}
	exePath, err := os.Executable()
	if err != nil {
		return err
	}
	exeDir := filepath.Dir(exePath)
	stagedPath := filepath.Join(exeDir, "Rift.update.exe")

	reqCtx, cancel := context.WithTimeout(ctx, 90*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(reqCtx, http.MethodGet, downloadURL, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", "Rift/"+appVersion)
	updateClient := &http.Client{
		Timeout: 90 * time.Second,
		CheckRedirect: func(next *http.Request, via []*http.Request) error {
			if len(via) >= 5 {
				return fmt.Errorf("слишком много перенаправлений")
			}
			if next.URL.Scheme != "https" || isForbiddenFetchHost(next.URL.Hostname()) {
				return fmt.Errorf("недопустимый источник обновления")
			}
			return nil
		},
	}
	resp, err := updateClient.Do(req)
	if err != nil {
		return fmt.Errorf("ошибка скачивания обновления: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("сервер вернул HTTP %d", resp.StatusCode)
	}
	out, err := os.OpenFile(stagedPath, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0755)
	if err != nil {
		return fmt.Errorf("нет прав на запись рядом с Rift.exe: %w", err)
	}
	written, copyErr := io.Copy(out, io.LimitReader(resp.Body, 64<<20))
	closeErr := out.Close()
	if copyErr != nil || closeErr != nil || written < 1024*1024 {
		_ = os.Remove(stagedPath)
		return fmt.Errorf("файл обновления повреждён или не скачан полностью")
	}

	// Stop VPN core cleanly so system proxy is restored before replacing exe
	app.mu.Lock()
	if app.core != nil {
		app.core.stop()
		app.core = nil
	}
	app.mu.Unlock()
	_ = recoverSystemProxy(app.dir)

	// Spawn a tiny detached updater batch script that waits for Rift.exe to exit, swaps, and relaunches
	batPath := filepath.Join(os.TempDir(), "rift-updater.bat")
	pid := os.Getpid()
	script := fmt.Sprintf("@echo off\r\n"+
		":wait\r\n"+
		"tasklist /FI \"PID eq %d\" 2>NUL | find \"%d\" >NUL\r\n"+
		"if not errorlevel 1 (\r\n"+
		"  timeout /t 1 /nobreak >NUL\r\n"+
		"  goto wait\r\n"+
		")\r\n"+
		"timeout /t 1 /nobreak >NUL\r\n"+
		"move /Y \"%s\" \"%s\" >NUL\r\n"+
		"start \"\" \"%s\"\r\n"+
		"del \"%%~f0\"\r\n",
		pid, pid, stagedPath, exePath, exePath)
	if err := os.WriteFile(batPath, []byte(script), 0600); err != nil {
		return err
	}
	cmd := exec.Command("cmd.exe", "/C", batPath)
	prepareCore(cmd)
	if err := cmd.Start(); err != nil {
		return err
	}
	_ = cmd.Process.Release()

	time.AfterFunc(250*time.Millisecond, func() {
		if activeNativeUI != nil {
			activeNativeUI.terminate()
		}
		closeAppWindows()
		select {
		case app.closing <- struct{}{}:
		default:
		}
	})
	return nil
}
