//go:build windows

package main

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
	"unsafe"
)

const (
	autoStartKeyPath    = `Software\Microsoft\Windows\CurrentVersion\Run`
	autoStartValueName  = "RoutePanel"
	autoStartTaskName   = "RoutePanelAutoStart"
)

func openAutoStartKey(access uint32) (syscall.Handle, error) {
	path, _ := syscall.UTF16PtrFromString(autoStartKeyPath)
	var key syscall.Handle
	err := syscall.RegOpenKeyEx(syscall.HKEY_CURRENT_USER, path, 0, access, &key)
	return key, err
}

func hasScheduledTask() bool {
	cmd := exec.Command("schtasks.exe", "/Query", "/TN", autoStartTaskName)
	prepareCore(cmd)
	return cmd.Run() == nil
}

func getAutoStart() bool {
	if hasScheduledTask() {
		return true
	}
	key, err := openAutoStartKey(syscall.KEY_QUERY_VALUE)
	if err != nil {
		return false
	}
	defer syscall.RegCloseKey(key)
	field, _ := syscall.UTF16PtrFromString(autoStartValueName)
	var kind, size uint32
	err = syscall.RegQueryValueEx(key, field, nil, &kind, nil, &size)
	return err == nil && size > 0
}

func removeLegacyRunKey() {
	key, err := openAutoStartKey(syscall.KEY_SET_VALUE)
	if err != nil {
		return
	}
	defer syscall.RegCloseKey(key)
	field, _ := syscall.UTF16PtrFromString(autoStartValueName)
	r1, _, _ := deleteProxyValue.Call(uintptr(key), uintptr(unsafe.Pointer(field)))
	if r1 != 0 && !errors.Is(syscall.Errno(r1), syscall.ERROR_FILE_NOT_FOUND) {
		return
	}
}

func setAutoStart(enabled bool) error {
	if !enabled {
		delCmd := exec.Command("schtasks.exe", "/Delete", "/TN", autoStartTaskName, "/F")
		prepareCore(delCmd)
		_ = delCmd.Run()
		removeLegacyRunKey()
		return nil
	}
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	exe, err = filepath.Abs(exe)
	if err != nil {
		return err
	}
	// Remove legacy Run key so the app never launches twice
	removeLegacyRunKey()
	taskCmd := fmt.Sprintf(`"%s" -minimized`, exe)

	// Prefer Task Scheduler with HighestAvailable so TUN mode starts silently without UAC prompt.
	createHigh := exec.Command("schtasks.exe", "/Create", "/F", "/SC", "ONLOGON", "/RL", "HIGHEST", "/TN", autoStartTaskName, "/TR", taskCmd)
	prepareCore(createHigh)
	if createHigh.Run() == nil {
		return nil
	}
	// Fallback to LIMITED task if current user token is not elevated.
	createLtd := exec.Command("schtasks.exe", "/Create", "/F", "/SC", "ONLOGON", "/RL", "LIMITED", "/TN", autoStartTaskName, "/TR", taskCmd)
	prepareCore(createLtd)
	if createLtd.Run() == nil {
		return nil
	}
	// Last-resort fallback to HKCU Run registry key.
	key, err := openAutoStartKey(syscall.KEY_SET_VALUE)
	if err != nil {
		return fmt.Errorf("не удалось настроить автозапуск Windows: %w", err)
	}
	defer syscall.RegCloseKey(key)
	field, _ := syscall.UTF16PtrFromString(autoStartValueName)
	val := regStringValue(taskCmd)
	r1, _, _ := setProxyValue.Call(
		uintptr(key),
		uintptr(unsafe.Pointer(field)),
		0,
		uintptr(val.Kind),
		uintptr(unsafe.Pointer(&val.Data[0])),
		uintptr(len(val.Data)),
	)
	if r1 != 0 {
		return fmt.Errorf("не удалось включить автозапуск: %w", syscall.Errno(r1))
	}
	return nil
}

func createDesktopShortcut() error {
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	exe, err = filepath.Abs(exe)
	if err != nil {
		return err
	}
	workDir := filepath.Dir(exe)
	esc := func(s string) string { return strings.ReplaceAll(s, "'", "''") }
	ps := fmt.Sprintf(
		"$ws = New-Object -ComObject WScript.Shell; "+
			"$desk = [Environment]::GetFolderPath('Desktop'); "+
			"$lnk = $ws.CreateShortcut((Join-Path $desk 'RoutePanel.lnk')); "+
			"$lnk.TargetPath = '%s'; "+
			"$lnk.WorkingDirectory = '%s'; "+
			"$lnk.IconLocation = '%s,0'; "+
			"$lnk.Description = 'RoutePanel'; "+
			"$lnk.Save()",
		esc(exe), esc(workDir), esc(exe),
	)
	cmd := exec.Command("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", ps)
	prepareCore(cmd)
	return cmd.Run()
}
