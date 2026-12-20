package main

import (
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"unsafe"
)

var (
	kernel                       = syscall.NewLazyDLL("kernel32.dll")
	control                      = kernel.NewProc("GenerateConsoleCtrlEvent")
	createJobObjectW             = kernel.NewProc("CreateJobObjectW")
	setInformationJobObject      = kernel.NewProc("SetInformationJobObject")
	assignProcessToJobObject     = kernel.NewProc("AssignProcessToJobObject")
	queryFullProcessImageNameW   = kernel.NewProc("QueryFullProcessImageNameW")
	shell32Platform              = syscall.NewLazyDLL("shell32.dll")
	isUserAnAdminProc            = shell32Platform.NewProc("IsUserAnAdmin")
	shellExecuteExWProc          = shell32Platform.NewProc("ShellExecuteExW")

	coreJobOnce   sync.Once
	coreJobHandle syscall.Handle
)

type shellExecuteInfoW struct {
	CbSize       uint32
	FMask        uint32
	Hwnd         uintptr
	LpVerb       *uint16
	LpFile       *uint16
	LpParameters *uint16
	LpDirectory  *uint16
	NShow        int32
	HInstApp     uintptr
	LpIDList     uintptr
	LpClass      *uint16
	HkeyClass    uintptr
	DwHotKey     uint32
	HIconOrMon   uintptr
	HProcess     syscall.Handle
}

type jobObjectBasicLimitInfo struct {
	PerProcessUserTimeLimit int64
	PerJobUserTimeLimit     int64
	LimitFlags              uint32
	MinimumWorkingSetSize   uintptr
	MaximumWorkingSetSize   uintptr
	ActiveProcessLimit      uint32
	Affinity                uintptr
	PriorityClass           uint32
	SchedulingClass         uint32
}

type ioCounters struct {
	ReadOperationCount  uint64
	WriteOperationCount uint64
	OtherOperationCount uint64
	ReadTransferCount   uint64
	WriteTransferCount  uint64
	OtherTransferCount  uint64
}

type jobObjectExtendedLimitInfo struct {
	BasicLimitInformation jobObjectBasicLimitInfo
	IoInfo                ioCounters
	ProcessMemoryLimit    uintptr
	JobMemoryLimit        uintptr
	PeakProcessMemoryUsed uintptr
	PeakJobMemoryUsed     uintptr
}

func isAdmin() bool {
	r, _, _ := isUserAnAdminProc.Call()
	return r != 0
}

func runElevated(file, params, workDir string, showCmd int32, wait bool) (uint32, error) {
	const (
		seeMaskNoCloseProcess = 0x00000040
		seeMaskNoAsync        = 0x00000100
		infiniteWait          = 0xFFFFFFFF
	)
	verbPtr, err := syscall.UTF16PtrFromString("runas")
	if err != nil {
		return 0, err
	}
	filePtr, err := syscall.UTF16PtrFromString(file)
	if err != nil {
		return 0, err
	}
	var paramsPtr *uint16
	if params != "" {
		paramsPtr, err = syscall.UTF16PtrFromString(params)
		if err != nil {
			return 0, err
		}
	}
	var dirPtr *uint16
	if workDir != "" {
		dirPtr, err = syscall.UTF16PtrFromString(workDir)
		if err != nil {
			return 0, err
		}
	}
	sei := shellExecuteInfoW{
		CbSize:       uint32(unsafe.Sizeof(shellExecuteInfoW{})),
		FMask:        seeMaskNoCloseProcess | seeMaskNoAsync,
		LpVerb:       verbPtr,
		LpFile:       filePtr,
		LpParameters: paramsPtr,
		LpDirectory:  dirPtr,
		NShow:        showCmd,
	}
	r, _, callErr := shellExecuteExWProc.Call(uintptr(unsafe.Pointer(&sei)))
	if r == 0 {
		if callErr != nil && callErr != syscall.Errno(0) {
			return 0, callErr
		}
		return 0, fmt.Errorf("запрос прав администратора отклонён")
	}
	if sei.HProcess == 0 {
		return 0, nil
	}
	defer syscall.CloseHandle(sei.HProcess)
	if !wait {
		return 0, nil
	}
	if _, err := syscall.WaitForSingleObject(sei.HProcess, infiniteWait); err != nil {
		return 0, err
	}
	var exitCode uint32
	if err := syscall.GetExitCodeProcess(sei.HProcess, &exitCode); err != nil {
		return 0, err
	}
	return exitCode, nil
}

func relaunchElevated(args string) error {
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	exe, err = filepath.Abs(exe)
	if err != nil {
		return err
	}
	const swShowNormal = 1
	_, err = runElevated(exe, args, filepath.Dir(exe), swShowNormal, false)
	return err
}

func assignCoreJob(p *os.Process) {
	if p == nil || p.Pid <= 0 {
		return
	}
	coreJobOnce.Do(func() {
		const (
			jobObjectExtendedLimitInformation = 9
			jobObjectLimitKillOnJobClose      = 0x00002000
		)
		h, _, _ := createJobObjectW.Call(0, 0)
		if h == 0 {
			return
		}
		var info jobObjectExtendedLimitInfo
		info.BasicLimitInformation.LimitFlags = jobObjectLimitKillOnJobClose
		r, _, _ := setInformationJobObject.Call(
			h,
			jobObjectExtendedLimitInformation,
			uintptr(unsafe.Pointer(&info)),
			unsafe.Sizeof(info),
		)
		if r == 0 {
			_ = syscall.CloseHandle(syscall.Handle(h))
			return
		}
		coreJobHandle = syscall.Handle(h)
	})
	if coreJobHandle == 0 {
		return
	}
	const processSetQuota = 0x0100
	hProc, err := syscall.OpenProcess(processSetQuota|syscall.PROCESS_TERMINATE, false, uint32(p.Pid))
	if err != nil {
		return
	}
	defer syscall.CloseHandle(hProc)
	_, _, _ = assignProcessToJobObject.Call(uintptr(coreJobHandle), uintptr(hProc))
}

func killOrphanCoreProcess(pid int) {
	const (
		processQueryLimitedInformation = 0x1000
		synchronize                    = 0x00100000
	)
	hProc, err := syscall.OpenProcess(processQueryLimitedInformation|syscall.PROCESS_TERMINATE|synchronize, false, uint32(pid))
	if err != nil {
		return
	}
	defer syscall.CloseHandle(hProc)
	buf := make([]uint16, 1024)
	size := uint32(len(buf))
	r, _, _ := queryFullProcessImageNameW.Call(uintptr(hProc), 0, uintptr(unsafe.Pointer(&buf[0])), uintptr(unsafe.Pointer(&size)))
	if r == 0 || size == 0 {
		return
	}
	imgPath := syscall.UTF16ToString(buf[:size])
	if !strings.EqualFold(filepath.Base(imgPath), "sing-box.exe") {
		return
	}
	_ = syscall.TerminateProcess(hProc, 1)
	_, _ = syscall.WaitForSingleObject(hProc, 3000)
}

func ensureWintunDLL(coreBinary string) []string {
	var dirs []string
	coreDir := filepath.Dir(coreBinary)
	if coreDir != "" {
		dirs = append(dirs, coreDir)
	}
	exe, err := os.Executable()
	if err == nil {
		if absExe, absErr := filepath.Abs(exe); absErr == nil {
			exeDir := filepath.Dir(absExe)
			if exeDir != "" && !strings.EqualFold(exeDir, coreDir) {
				dirs = append(dirs, exeDir)
				src := filepath.Join(exeDir, "wintun.dll")
				dst := filepath.Join(coreDir, "wintun.dll")
				if _, err := os.Stat(dst); os.IsNotExist(err) {
					if info, err := os.Stat(src); err == nil && info.Mode().IsRegular() {
						if in, err := os.Open(src); err == nil {
							if out, err := os.CreateTemp(coreDir, "wintun-*.tmp"); err == nil {
								_, copyErr := io.Copy(out, in)
								closeErr := out.Close()
								if copyErr == nil && closeErr == nil {
									_ = os.Rename(out.Name(), dst)
								} else {
									_ = os.Remove(out.Name())
								}
							}
							_ = in.Close()
						}
					}
				}
			}
		}
	}
	return dirs
}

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

var (
	errNativeDialogUnsupported = errors.New("native file dialog unavailable")
	comdlg32                   = syscall.NewLazyDLL("comdlg32.dll")
	getSaveFileNameW           = comdlg32.NewProc("GetSaveFileNameW")
	getOpenFileNameW           = comdlg32.NewProc("GetOpenFileNameW")
)

type openFileNameW struct {
	lStructSize       uint32
	hwndOwner         uintptr
	hInstance         uintptr
	lpstrFilter       *uint16
	lpstrCustomFilter *uint16
	nMaxCustFilter    uint32
	nFilterIndex      uint32
	lpstrFile         *uint16
	nMaxFile          uint32
	lpstrFileTitle    *uint16
	nMaxFileTitle     uint32
	lpstrInitialDir   *uint16
	lpstrTitle        *uint16
	flags             uint32
	nFileOffset       uint16
	nFileExtension    uint16
	lpstrDefExt       *uint16
	lCustData         uintptr
	lpfnHook          uintptr
	lpTemplateName    *uint16
	pvReserved        unsafe.Pointer
	dwReserved        uint32
	flagsEx           uint32
}

func nativeDialogOwner() uintptr {
	if activeNativeUI != nil {
		return activeNativeUI.hwnd
	}
	return 0
}

func pickSaveFile(defaultName string) (string, bool, error) {
	buf := make([]uint16, 32768)
	if u16, err := syscall.UTF16FromString(defaultName); err == nil && len(u16) < len(buf) {
		copy(buf, u16)
	}
	filter := append(utf16Zero("JSON бэкап (*.json)"), utf16Zero("*.json")...)
	filter = append(filter, utf16Zero("Все файлы (*.*)")...)
	filter = append(filter, utf16Zero("*.*")...)
	filter = append(filter, 0)
	title, _ := syscall.UTF16PtrFromString("Сохранить резервную копию RoutePanel")
	defExt, _ := syscall.UTF16PtrFromString("json")

	const (
		ofnOverwritePrompt = 0x00000002
		ofnNoChangeDir     = 0x00000008
		ofnPathMustExist   = 0x00000800
	)
	ofn := openFileNameW{
		lStructSize: uint32(unsafe.Sizeof(openFileNameW{})),
		hwndOwner:   nativeDialogOwner(),
		lpstrFilter: &filter[0],
		lpstrFile:   &buf[0],
		nMaxFile:    uint32(len(buf)),
		lpstrTitle:  title,
		flags:       ofnOverwritePrompt | ofnNoChangeDir | ofnPathMustExist,
		lpstrDefExt: defExt,
	}
	r, _, _ := getSaveFileNameW.Call(uintptr(unsafe.Pointer(&ofn)))
	if r == 0 {
		return "", false, nil
	}
	return syscall.UTF16ToString(buf), true, nil
}

func pickOpenFile() (string, bool, error) {
	buf := make([]uint16, 32768)
	filter := append(utf16Zero("JSON бэкап (*.json)"), utf16Zero("*.json")...)
	filter = append(filter, utf16Zero("Все файлы (*.*)")...)
	filter = append(filter, utf16Zero("*.*")...)
	filter = append(filter, 0)
	title, _ := syscall.UTF16PtrFromString("Выберите файл резервной копии RoutePanel")

	const (
		ofnNoChangeDir   = 0x00000008
		ofnPathMustExist = 0x00000800
		ofnFileMustExist = 0x00001000
	)
	ofn := openFileNameW{
		lStructSize: uint32(unsafe.Sizeof(openFileNameW{})),
		hwndOwner:   nativeDialogOwner(),
		lpstrFilter: &filter[0],
		lpstrFile:   &buf[0],
		nMaxFile:    uint32(len(buf)),
		lpstrTitle:  title,
		flags:       ofnNoChangeDir | ofnPathMustExist | ofnFileMustExist,
	}
	r, _, _ := getOpenFileNameW.Call(uintptr(unsafe.Pointer(&ofn)))
	if r == 0 {
		return "", false, nil
	}
	return syscall.UTF16ToString(buf), true, nil
}

func utf16Zero(s string) []uint16 {
	u, _ := syscall.UTF16FromString(s)
	return u
}
