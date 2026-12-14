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

const autoStartKeyPath = `Software\Microsoft\Windows\CurrentVersion\Run`
const autoStartValueName = "RoutePanel"

func openAutoStartKey(access uint32) (syscall.Handle, error) {
	path, _ := syscall.UTF16PtrFromString(autoStartKeyPath)
	var key syscall.Handle
	err := syscall.RegOpenKeyEx(syscall.HKEY_CURRENT_USER, path, 0, access, &key)
	return key, err
}

func getAutoStart() bool {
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

func setAutoStart(enabled bool) error {
	key, err := openAutoStartKey(syscall.KEY_SET_VALUE)
	if err != nil {
		return fmt.Errorf("не удалось открыть автозапуск Windows: %w", err)
	}
	defer syscall.RegCloseKey(key)
	field, _ := syscall.UTF16PtrFromString(autoStartValueName)
	if !enabled {
		r1, _, _ := deleteProxyValue.Call(uintptr(key), uintptr(unsafe.Pointer(field)))
		if r1 != 0 && !errors.Is(syscall.Errno(r1), syscall.ERROR_FILE_NOT_FOUND) {
			return fmt.Errorf("не удалось отключить автозапуск: %w", syscall.Errno(r1))
		}
		return nil
	}
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	val := regStringValue(`"` + exe + `"`)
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
