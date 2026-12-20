//go:build windows

package main

import (
	"context"
	"runtime"
	"syscall"
	"time"
	"unsafe"
)

var (
	user32               = syscall.NewLazyDLL("user32.dll")
	registerClassExW     = user32.NewProc("RegisterClassExW")
	createWindowExW      = user32.NewProc("CreateWindowExW")
	defWindowProcW       = user32.NewProc("DefWindowProcW")
	getMessageW          = user32.NewProc("GetMessageW")
	translateMessage     = user32.NewProc("TranslateMessage")
	dispatchMessageW     = user32.NewProc("DispatchMessageW")
	findWindowW          = user32.NewProc("FindWindowW")
	postMessageW         = user32.NewProc("PostMessageW")
	getModuleHandleW     = kernel.NewProc("GetModuleHandleW")
	shutdownAppRef       *application
)

const (
	wmClose            = 0x0010
	wmQueryEndSession  = 0x0011
	wmEndSession       = 0x0016
	wmPowerBroadcast   = 0x0218
	pbtApmResumeSusp   = 0x0007
	pbtApmResumeAuto   = 0x0012
)

func closeAppWindows() {
	className, _ := syscall.UTF16PtrFromString("Chrome_WidgetWin_1")
	title, _ := syscall.UTF16PtrFromString("RoutePanel")
	for i := 0; i < 8; i++ {
		hwnd, _, _ := findWindowW.Call(uintptr(unsafe.Pointer(className)), uintptr(unsafe.Pointer(title)))
		if hwnd == 0 {
			break
		}
		postMessageW.Call(hwnd, wmClose, 0, 0)
	}
}

type wndClassExW struct {
	Size       uint32
	Style      uint32
	WndProc    uintptr
	ClsExtra   int32
	WndExtra   int32
	Instance   uintptr
	Icon       uintptr
	Cursor     uintptr
	Background uintptr
	MenuName   *uint16
	ClassName  *uint16
	IconSm     uintptr
}

type winMsg struct {
	Hwnd    uintptr
	Message uint32
	WParam  uintptr
	LParam  uintptr
	Time    uint32
	Pt      struct{ X, Y int32 }
}

func shutdownWndProc(hwnd uintptr, msg uint32, wParam, lParam uintptr) uintptr {
	if msg == wmPowerBroadcast && (wParam == pbtApmResumeAuto || wParam == pbtApmResumeSusp) {
		if app := shutdownAppRef; app != nil {
			go func() {
				time.Sleep(2500 * time.Millisecond)
				app.mu.Lock()
				defer app.mu.Unlock()
				if app.core != nil && app.core.running() {
					ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
					defer cancel()
					_ = app.reloadIfRunning(ctx)
				}
			}()
		}
		return 1
	}
	if msg == wmQueryEndSession || (msg == wmEndSession && wParam != 0) {
		if app := shutdownAppRef; app != nil {
			app.mu.Lock()
			core := app.core
			app.core = nil
			app.mu.Unlock()
			if core != nil {
				core.stop()
			}
			_ = recoverSystemProxy(app.dir)
			select {
			case app.closing <- struct{}{}:
			default:
			}
		}
		if msg == wmQueryEndSession {
			return 1 // Allow Windows shutdown after restoring proxy
		}
		return 0
	}
	ret, _, _ := defWindowProcW.Call(hwnd, uintptr(msg), wParam, lParam)
	return ret
}

// watchSystemShutdown creates a hidden top-level Win32 window so Windows delivers
// WM_QUERYENDSESSION / WM_ENDSESSION before shutting down or rebooting, ensuring
// ProxyEnable is restored to 0 even with Windows Fast Startup enabled.
func watchSystemShutdown(app *application) {
	shutdownAppRef = app
	go func() {
		runtime.LockOSThread()
		defer runtime.UnlockOSThread()

		hInst, _, _ := getModuleHandleW.Call(0)
		className, _ := syscall.UTF16PtrFromString("RoutePanelShutdownWatcher")
		wc := wndClassExW{
			Size:      uint32(unsafe.Sizeof(wndClassExW{})),
			WndProc:   syscall.NewCallback(shutdownWndProc),
			Instance:  hInst,
			ClassName: className,
		}
		registerClassExW.Call(uintptr(unsafe.Pointer(&wc)))
		hwnd, _, _ := createWindowExW.Call(
			0,
			uintptr(unsafe.Pointer(className)),
			uintptr(unsafe.Pointer(className)),
			0, 0, 0, 0, 0,
			0, 0, hInst, 0,
		)
		if hwnd == 0 {
			return
		}
		var m winMsg
		for {
			r, _, _ := getMessageW.Call(uintptr(unsafe.Pointer(&m)), 0, 0, 0)
			if int32(r) <= 0 {
				break
			}
			translateMessage.Call(uintptr(unsafe.Pointer(&m)))
			dispatchMessageW.Call(uintptr(unsafe.Pointer(&m)))
		}
	}()
}
