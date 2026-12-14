package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"syscall"
)

var kernel = syscall.NewLazyDLL("kernel32.dll")
var control = kernel.NewProc("GenerateConsoleCtrlEvent")

func lockData(dir string) (*os.File, error) {
	name, err := syscall.UTF16PtrFromString(filepath.Join(dir, "lock"))
	if err != nil {
		return nil, err
	}
	handle, err := syscall.CreateFile(name, syscall.GENERIC_READ|syscall.GENERIC_WRITE, 0, nil, syscall.OPEN_ALWAYS, syscall.FILE_ATTRIBUTE_NORMAL, 0)
	if err != nil {
		return nil, fmt.Errorf("не удалось открыть папку данных: %w", err)
	}
	return os.NewFile(uintptr(handle), "lock"), nil
}

func prepareCore(cmd *exec.Cmd) {
	cmd.SysProcAttr = &syscall.SysProcAttr{CreationFlags: syscall.CREATE_NEW_PROCESS_GROUP, HideWindow: true}
}

func interruptCore(p *os.Process) error {
	const ctrlBreakEvent = 1
	result, _, err := control.Call(ctrlBreakEvent, uintptr(p.Pid))
	if result == 0 {
		return err
	}
	return nil
}
