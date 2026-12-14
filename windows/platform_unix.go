//go:build !windows

package main

import (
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
