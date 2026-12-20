//go:build !windows

package main

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"syscall"
)

func lockData(dir string) (*os.File, error) {
	f, err := os.OpenFile(filepath.Join(dir, "lock"), os.O_CREATE|os.O_RDWR, 0600)
	if err != nil {
		return nil, err
	}
	if err := syscall.Flock(int(f.Fd()), syscall.LOCK_EX|syscall.LOCK_NB); err != nil {
		f.Close()
		return nil, fmt.Errorf("RoutePanel уже запущен")
	}
	return f, nil
}

func prepareCore(_ *exec.Cmd) {}

func interruptCore(p *os.Process) error {
	return p.Signal(os.Interrupt)
}

func activateSystemProxy(dir, endpoint string) (func(), error) {
	return nil, fmt.Errorf("системный прокси доступен в сборке Windows")
}

func recoverSystemProxy(dir string) error { return nil }

func isAdmin() bool { return true }

func relaunchElevated(string) error { return fmt.Errorf("elevation is only supported on Windows") }

func assignCoreJob(*os.Process) {}

func killOrphanCoreProcess(pid int) {
	if proc, err := os.FindProcess(pid); err == nil {
		_ = proc.Kill()
	}
}

func ensureWintunDLL(string) []string { return nil }

var errNativeDialogUnsupported = errors.New("native file dialog unavailable")

func pickSaveFile(string) (string, bool, error) { return "", false, errNativeDialogUnsupported }

func pickOpenFile() (string, bool, error) { return "", false, errNativeDialogUnsupported }
