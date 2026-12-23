//go:build windows

package main

import (
	"os"
	"path/filepath"
	"runtime"
	"sync/atomic"
	"syscall"
	"unsafe"

	"github.com/jchv/go-webview2"
)

var (
	dwmapi                = syscall.NewLazyDLL("dwmapi.dll")
	dwmSetWindowAttribute = dwmapi.NewProc("DwmSetWindowAttribute")

	shell32                    = syscall.NewLazyDLL("shell32.dll")
	shellNotifyIconW           = shell32.NewProc("Shell_NotifyIconW")
	extractIconW               = shell32.NewProc("ExtractIconW")
	setCurrentProcessAppUserID = shell32.NewProc("SetCurrentProcessExplicitAppUserModelID")

	showWindowProc       = user32.NewProc("ShowWindow")
	setForegroundWindow  = user32.NewProc("SetForegroundWindow")
	sendMessageW         = user32.NewProc("SendMessageW")
	setWindowLongPtrW    = user32.NewProc("SetWindowLongPtrW")
	setClassLongPtrW     = user32.NewProc("SetClassLongPtrW")
	callWindowProcW      = user32.NewProc("CallWindowProcW")
	createPopupMenu      = user32.NewProc("CreatePopupMenu")
	appendMenuW          = user32.NewProc("AppendMenuW")
	trackPopupMenu       = user32.NewProc("TrackPopupMenu")
	destroyMenu          = user32.NewProc("DestroyMenu")
	getCursorPos         = user32.NewProc("GetCursorPos")
	destroyWindowProc    = user32.NewProc("DestroyWindow")
	destroyIconProc      = user32.NewProc("DestroyIcon")
)

const (
	swHide    = 0
	swShow    = 5
	swRestore = 9

	wmSetIcon      = 0x0080
	wmDestroy      = 0x0002
	wmSize         = 0x0005
	sizeMinimized  = 1
	wmCommand      = 0x0111
	wmAppTray      = 0x8001
	wmLButtonUp    = 0x0202
	wmLButtonDbl   = 0x0203
	wmRButtonUp    = 0x0205

	iconSmall   = 0
	iconBig     = 1
	gclpHIcon   = -14
	gclpHIconSm = -34

	dwmwaUseImmersiveDarkMode = 20

	nimAdd    = 0x00000000
	nimModify = 0x00000001
	nimDelete = 0x00000002
	nifMsg    = 0x00000001
	nifIcon   = 0x00000002
	nifTip    = 0x00000004

	mfString     = 0x00000000
	mfSeparator  = 0x00000800
	tpmBottomAlign = 0x0020
	tpmLeftAlign   = 0x0000

	trayCmdOpen = 1001
	trayCmdQuit = 1002
)

type notifyIconDataW struct {
	CbSize           uint32
	HWnd             uintptr
	UID              uint32
	UFlags           uint32
	UCallbackMessage uint32
	HIcon            uintptr
	SzTip            [128]uint16
	DwState          uint32
	DwStateMask      uint32
	SzInfo           [256]uint16
	UVersion         uint32
	SzInfoTitle      [64]uint16
	DwInfoFlags      uint32
	GuidItem         [16]byte
	HBalloonIcon     uintptr
}

type winPoint struct {
	X, Y int32
}

type nativeUI struct {
	wv          webview2.WebView
	hwnd        uintptr
	origWndProc uintptr
	trayHwnd    uintptr
	hIcon       uintptr
	statusIcons *statusIconSet
	taskbar     *taskbarList3
	app         *application
	forceQuit   atomic.Bool
}

var activeNativeUI *nativeUI

func setNativeTitlebarDark(hwnd uintptr, dark bool) {
	if hwnd == 0 {
		return
	}
	var val int32
	if dark {
		val = 1
	}
	dwmSetWindowAttribute.Call(hwnd, dwmwaUseImmersiveDarkMode, uintptr(unsafe.Pointer(&val)), unsafe.Sizeof(val))
}

func (ui *nativeUI) setStatus(status string) {
	if ui == nil || ui.wv == nil {
		return
	}
	pair, ok := ui.statusIcons.get(status)
	if !ok {
		return
	}
	tipText := "Rift"
	switch status {
	case "connecting":
		tipText = "Rift — Подключение…"
	case "connected":
		tipText = "Rift — Подключено"
	case "error":
		tipText = "Rift — Ошибка"
	}
	ui.wv.Dispatch(func() {
		if ui.taskbar == nil {
			ui.taskbar = newTaskbarList3()
		}
		overlayApplied := ui.taskbar != nil && ui.taskbar.setOverlayIcon(ui.hwnd, pair.overlay, tipText)
		if overlayApplied {
			// Keep clean base icon on the window itself so taskbar shows a single crisp overlay badge.
			if base, ok := ui.statusIcons.get("disconnected"); ok {
				if base.big != 0 {
					applyWindowIcon(ui.hwnd, base.big, true)
				}
				if base.small != 0 {
					applyWindowIcon(ui.hwnd, base.small, false)
				}
			}
		} else {
			if pair.big != 0 {
				applyWindowIcon(ui.hwnd, pair.big, true)
			}
			if pair.small != 0 {
				applyWindowIcon(ui.hwnd, pair.small, false)
			}
		}
		if ui.trayHwnd != 0 && pair.small != 0 {
			var nid notifyIconDataW
			nid.CbSize = uint32(unsafe.Sizeof(nid))
			nid.HWnd = ui.trayHwnd
			nid.UID = 1
			nid.UFlags = nifIcon | nifTip
			nid.HIcon = pair.small
			tip, _ := syscall.UTF16FromString(tipText)
			copy(nid.SzTip[:], tip)
			shellNotifyIconW.Call(nimModify, uintptr(unsafe.Pointer(&nid)))
		}
	})
}

func (ui *nativeUI) setTheme(dark bool) {
	if ui == nil || ui.wv == nil {
		return
	}
	ui.wv.Dispatch(func() {
		setNativeTitlebarDark(ui.hwnd, dark)
	})
}

func (ui *nativeUI) setAppIcon(style string) {
	if ui == nil || ui.wv == nil {
		return
	}
	nextSet := loadStatusIconSet(style)
	if nextSet == nil {
		return
	}
	ui.wv.Dispatch(func() {
		oldSet := ui.statusIcons
		ui.statusIcons = nextSet
		status := "disconnected"
		if ui.app != nil {
			ui.app.mu.Lock()
			if ui.app.connStatus != "" {
				status = ui.app.connStatus
			}
			ui.app.mu.Unlock()
		}
		if pair, ok := nextSet.get(status); ok {
			if base, okBase := nextSet.get("disconnected"); okBase {
				if base.big != 0 {
					applyWindowIcon(ui.hwnd, base.big, true)
				}
				if base.small != 0 {
					applyWindowIcon(ui.hwnd, base.small, false)
				}
			}
			if ui.trayHwnd != 0 && pair.small != 0 {
				var nid notifyIconDataW
				nid.CbSize = uint32(unsafe.Sizeof(nid))
				nid.HWnd = ui.trayHwnd
				nid.UID = 1
				nid.UFlags = nifIcon
				nid.HIcon = pair.small
				shellNotifyIconW.Call(nimModify, uintptr(unsafe.Pointer(&nid)))
			}
		}
		if oldSet != nil {
			oldSet.destroy()
		}
	})
}

func (ui *nativeUI) setHidden(hidden bool) {
	if ui == nil || ui.wv == nil {
		return
	}
	js := "window.__rpWindowHidden=false;document.dispatchEvent(new Event('rp-visibility'));"
	if hidden {
		js = "window.__rpWindowHidden=true;document.dispatchEvent(new Event('rp-visibility'));"
	}
	ui.wv.Dispatch(func() {
		ui.wv.Eval(js)
	})
}

func (ui *nativeUI) show() {
	if ui == nil || ui.wv == nil {
		return
	}
	ui.wv.Dispatch(func() {
		showWindowProc.Call(ui.hwnd, swShow)
		showWindowProc.Call(ui.hwnd, swRestore)
		setForegroundWindow.Call(ui.hwnd)
		ui.wv.Eval("window.__rpWindowHidden=false;document.dispatchEvent(new Event('rp-visibility'));")
	})
}

func (ui *nativeUI) terminate() {
	if ui == nil {
		return
	}
	ui.forceQuit.Store(true)
	if ui.hwnd != 0 {
		postMessageW.Call(ui.hwnd, wmClose, 0, 0)
	}
	if ui.wv != nil {
		ui.wv.Dispatch(func() {
			ui.wv.Terminate()
		})
	}
}

func mainWindowSubclassProc(hwnd uintptr, msg uint32, wParam, lParam uintptr) uintptr {
	ui := activeNativeUI
	if ui != nil && msg == wmSize {
		if wParam == sizeMinimized {
			ui.setHidden(true)
		} else if wParam == 0 || wParam == 2 {
			ui.setHidden(false)
		}
	}
	if ui != nil && msg == wmClose && !ui.forceQuit.Load() {
		ui.app.mu.Lock()
		running := ui.app.core != nil
		ui.app.mu.Unlock()
		if running {
			// Hide to system tray while VPN is connected
			showWindowProc.Call(hwnd, swHide)
			ui.setHidden(true)
			return 0
		}
	}
	if ui != nil && ui.origWndProc != 0 {
		ret, _, _ := callWindowProcW.Call(ui.origWndProc, hwnd, uintptr(msg), wParam, lParam)
		return ret
	}
	ret, _, _ := defWindowProcW.Call(hwnd, uintptr(msg), wParam, lParam)
	return ret
}

func trayWndProc(hwnd uintptr, msg uint32, wParam, lParam uintptr) uintptr {
	ui := activeNativeUI
	switch msg {
	case wmAppTray:
		switch lParam {
		case wmLButtonUp, wmLButtonDbl:
			if ui != nil {
				ui.show()
			}
		case wmRButtonUp:
			if ui != nil {
				ui.showTrayMenu(hwnd)
			}
		}
		return 0
	case wmCommand:
		cmd := wParam & 0xFFFF
		if ui != nil {
			switch cmd {
			case trayCmdOpen:
				ui.show()
			case trayCmdQuit:
				ui.terminate()
				select {
				case ui.app.closing <- struct{}{}:
				default:
				}
			}
		}
		return 0
	}
	ret, _, _ := defWindowProcW.Call(hwnd, uintptr(msg), wParam, lParam)
	return ret
}

func (ui *nativeUI) showTrayMenu(owner uintptr) {
	menu, _, _ := createPopupMenu.Call()
	if menu == 0 {
		return
	}
	defer destroyMenu.Call(menu)

	openText, _ := syscall.UTF16PtrFromString("Открыть Rift")
	quitText, _ := syscall.UTF16PtrFromString("Выход")
	appendMenuW.Call(menu, mfString, trayCmdOpen, uintptr(unsafe.Pointer(openText)))
	appendMenuW.Call(menu, mfSeparator, 0, 0)
	appendMenuW.Call(menu, mfString, trayCmdQuit, uintptr(unsafe.Pointer(quitText)))

	var pt winPoint
	getCursorPos.Call(uintptr(unsafe.Pointer(&pt)))
	setForegroundWindow.Call(owner)
	trackPopupMenu.Call(menu, tpmLeftAlign|tpmBottomAlign, uintptr(pt.X), uintptr(pt.Y), 0, owner, 0)
	postMessageW.Call(owner, 0, 0, 0)
}

func (ui *nativeUI) setupTray() {
	hInst, _, _ := getModuleHandleW.Call(0)
	className, _ := syscall.UTF16PtrFromString("RoutePanelTrayHost")
	wc := wndClassExW{
		Size:      uint32(unsafe.Sizeof(wndClassExW{})),
		WndProc:   syscall.NewCallback(trayWndProc),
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
	ui.trayHwnd = hwnd

	var nid notifyIconDataW
	nid.CbSize = uint32(unsafe.Sizeof(nid))
	nid.HWnd = hwnd
	nid.UID = 1
	nid.UFlags = nifMsg | nifIcon | nifTip
	nid.UCallbackMessage = wmAppTray
	nid.HIcon = ui.hIcon
	tip, _ := syscall.UTF16FromString("Rift")
	copy(nid.SzTip[:], tip)
	shellNotifyIconW.Call(nimAdd, uintptr(unsafe.Pointer(&nid)))
}

func (ui *nativeUI) removeTray() {
	if ui.trayHwnd != 0 {
		var nid notifyIconDataW
		nid.CbSize = uint32(unsafe.Sizeof(nid))
		nid.HWnd = ui.trayHwnd
		nid.UID = 1
		shellNotifyIconW.Call(nimDelete, uintptr(unsafe.Pointer(&nid)))
		destroyWindowProc.Call(ui.trayHwnd)
		ui.trayHwnd = 0
	}
	if ui.hIcon != 0 {
		destroyIconProc.Call(ui.hIcon)
		ui.hIcon = 0
	}
	if ui.taskbar != nil {
		ui.taskbar.release()
		ui.taskbar = nil
	}
	if ui.statusIcons != nil {
		ui.statusIcons.destroy()
		ui.statusIcons = nil
	}
}

func applyWindowIcon(hwnd, hIcon uintptr, big bool) {
	if hwnd == 0 || hIcon == 0 {
		return
	}
	if big {
		sendMessageW.Call(hwnd, wmSetIcon, iconBig, hIcon)
		gclp := gclpHIcon
		setClassLongPtrW.Call(hwnd, uintptr(gclp), hIcon)
	} else {
		sendMessageW.Call(hwnd, wmSetIcon, iconSmall, hIcon)
		gclp := gclpHIconSm
		setClassLongPtrW.Call(hwnd, uintptr(gclp), hIcon)
	}
}

func runNativeWindow(app *application, address string, width, height int, dark bool, startHidden bool) bool {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()

	// Fresh explicit AppUserModelID so Windows 11 taskbar uses the live Rift icon
	// instead of stale pinned RoutePanel.exe IconCache entries.
	if appID, err := syscall.UTF16PtrFromString("Rift.Client.V2"); err == nil {
		setCurrentProcessAppUserID.Call(uintptr(unsafe.Pointer(appID)))
	}

	if width < 640 || width > 3840 {
		width = 1280
	}
	if height < 480 || height > 2160 {
		height = 800
	}

	wv := webview2.NewWithOptions(webview2.WebViewOptions{
		Debug:     false,
		AutoFocus: true,
		DataPath:  filepath.Join(app.dir, "webview2"),
		WindowOptions: webview2.WindowOptions{
			Title:  "Rift",
			Width:  uint(width),
			Height: uint(height),
			Center: true,
		},
	})
	if wv == nil {
		return false
	}

	hwnd := uintptr(wv.Window())
	ui := &nativeUI{wv: wv, hwnd: hwnd, app: app}
	activeNativeUI = ui

	// Apply native status icon set (base + yellow/green/red corner badges) for selected appIcon style
	app.mu.Lock()
	initialIconStyle := app.state.AppIcon
	app.mu.Unlock()
	ui.statusIcons = loadStatusIconSet(initialIconStyle)
	if pair, ok := ui.statusIcons.get("disconnected"); ok {
		if pair.big != 0 {
			applyWindowIcon(hwnd, pair.big, true)
		}
		if pair.small != 0 {
			applyWindowIcon(hwnd, pair.small, false)
			ui.hIcon = pair.small
		}
	} else if exe, err := os.Executable(); err == nil {
		if exePtr, err := syscall.UTF16PtrFromString(exe); err == nil {
			hInst, _, _ := getModuleHandleW.Call(0)
			if ico, _, _ := extractIconW.Call(hInst, uintptr(unsafe.Pointer(exePtr)), 0); ico > 1 {
				ui.hIcon = ico
				applyWindowIcon(hwnd, ico, true)
				applyWindowIcon(hwnd, ico, false)
			}
		}
	}

	// Dark or light native Windows titlebar
	setNativeTitlebarDark(hwnd, dark)

	// Subclass WM_CLOSE to hide to tray when VPN is running
	gwlpWndProc := int(-4)
	cb := syscall.NewCallback(mainWindowSubclassProc)
	orig, _, _ := setWindowLongPtrW.Call(hwnd, uintptr(gwlpWndProc), cb)
	ui.origWndProc = orig

	ui.taskbar = newTaskbarList3()
	// Create native system tray icon
	ui.setupTray()
	if pair, ok := ui.statusIcons.get("disconnected"); ok && pair.small != 0 {
		// Avoid double-destroying icon owned by statusIcons
		ui.hIcon = 0
	}
	app.mu.Lock()
	initialStatus := app.connStatus
	app.mu.Unlock()
	if initialStatus != "" && initialStatus != "disconnected" {
		ui.setStatus(initialStatus)
	}

	// Disable right-click browser menu on non-input elements & prevent browser zoom shortcuts
	wv.Init(`
		window.addEventListener("contextmenu", e => {
			const tag = (e.target && e.target.tagName) ? e.target.tagName.toLowerCase() : "";
			if (tag !== "input" && tag !== "textarea") e.preventDefault();
		});
	`)

	wv.Navigate(address)
	if startHidden {
		showWindowProc.Call(hwnd, swHide)
		ui.setHidden(true)
	}
	wv.Run()

	ui.removeTray()
	wv.Destroy()
	activeNativeUI = nil
	return true
}
