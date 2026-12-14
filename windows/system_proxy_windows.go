package main

import (
	"bytes"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"unsafe"
)

var setProxyValue = syscall.NewLazyDLL("advapi32.dll").NewProc("RegSetValueExW")
var deleteProxyValue = syscall.NewLazyDLL("advapi32.dll").NewProc("RegDeleteValueW")
var refreshProxy = syscall.NewLazyDLL("wininet.dll").NewProc("InternetSetOptionW")

type proxyValue struct {
	Kind uint32
	Data []byte
}

type proxyLease struct {
	Endpoint string
	Server   proxyValue
	Enabled  proxyValue
	Override proxyValue
}

func regStringValue(text string) proxyValue {
	chars, _ := syscall.UTF16FromString(text)
	data := make([]byte, len(chars)*2)
	for index, char := range chars {
		binary.LittleEndian.PutUint16(data[index*2:], char)
	}
	return proxyValue{syscall.REG_SZ, data}
}

const defaultProxyOverride = "localhost;127.*;10.*;172.16.*;192.168.*;<local>"

func proxySettings() (syscall.Handle, error) {
	path, _ := syscall.UTF16PtrFromString(`Software\Microsoft\Windows\CurrentVersion\Internet Settings`)
	var key syscall.Handle
	err := syscall.RegOpenKeyEx(syscall.HKEY_CURRENT_USER, path, 0, syscall.KEY_QUERY_VALUE|syscall.KEY_SET_VALUE, &key)
	return key, err
}

func readProxyValue(key syscall.Handle, name string) (proxyValue, error) {
	field, _ := syscall.UTF16PtrFromString(name)
	var value proxyValue
	var size uint32
	if err := syscall.RegQueryValueEx(key, field, nil, &value.Kind, nil, &size); err != nil {
		if errors.Is(err, syscall.ERROR_FILE_NOT_FOUND) {
			return value, nil
		}
		return proxyValue{}, err
	}
	value.Data = make([]byte, size)
	err := syscall.RegQueryValueEx(key, field, nil, &value.Kind, unsafe.SliceData(value.Data), &size)
	return value, err
}

func writeProxyValue(key syscall.Handle, name string, value proxyValue) error {
	field, _ := syscall.UTF16PtrFromString(name)
	if value.Kind == 0 {
		code, _, _ := deleteProxyValue.Call(uintptr(key), uintptr(unsafe.Pointer(field)))
		if code == 0 || code == uintptr(syscall.ERROR_FILE_NOT_FOUND) {
			return nil
		}
		return syscall.Errno(code)
	}
	code, _, _ := setProxyValue.Call(uintptr(key), uintptr(unsafe.Pointer(field)), 0,
		uintptr(value.Kind), uintptr(unsafe.Pointer(unsafe.SliceData(value.Data))), uintptr(len(value.Data)))
	if code != 0 {
		return syscall.Errno(code)
	}
	return nil
}

func (lease proxyLease) serverValue() proxyValue {
	return regStringValue(lease.Endpoint)
}

var proxyEnabled = proxyValue{syscall.REG_DWORD, []byte{1, 0, 0, 0}}

func activateSystemProxy(dir, endpoint string) (func(), error) {
	if err := recoverSystemProxy(dir); err != nil {
		return nil, err
	}
	key, err := proxySettings()
	if err != nil {
		return nil, err
	}
	defer syscall.RegCloseKey(key)
	server, serverErr := readProxyValue(key, "ProxyServer")
	enabled, enabledErr := readProxyValue(key, "ProxyEnable")
	override, overrideErr := readProxyValue(key, "ProxyOverride")
	pac, pacErr := readProxyValue(key, "AutoConfigURL")
	if err := errors.Join(serverErr, enabledErr, overrideErr, pacErr); err != nil {
		return nil, err
	}
	if (enabled.Kind != 0 && (enabled.Kind != syscall.REG_DWORD || !bytes.Equal(enabled.Data, []byte{0, 0, 0, 0}))) ||
		len(bytes.Trim(pac.Data, "\x00")) != 0 {
		return nil, fmt.Errorf("в Windows уже настроен прокси или сценарий PAC. Используйте TUN или локальный прокси")
	}
	lease := proxyLease{endpoint, server, enabled, override}
	path := filepath.Join(dir, "system-proxy.json")
	raw, err := json.Marshal(lease)
	if err != nil {
		return nil, err
	}
	if err := os.WriteFile(path, raw, 0600); err != nil {
		return nil, err
	}
	release := func() {
		if err := recoverSystemProxy(dir); err != nil {
			log.Printf("не удалось восстановить параметры системного прокси: %v", err)
		}
	}
	if err := writeProxyValue(key, "ProxyServer", lease.serverValue()); err != nil {
		release()
		return nil, err
	}
	if err := writeProxyValue(key, "ProxyOverride", regStringValue(defaultProxyOverride)); err != nil {
		release()
		return nil, err
	}
	if err := writeProxyValue(key, "ProxyEnable", proxyEnabled); err != nil {
		release()
		return nil, err
	}
	setProxyRecoveryRunOnce(true)
	notifyProxyChange()
	return release, nil
}

func recoverSystemProxy(dir string) error {
	path := filepath.Join(dir, "system-proxy.json")
	raw, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	if err != nil {
		return err
	}
	var lease proxyLease
	if err := json.Unmarshal(raw, &lease); err != nil {
		return err
	}
	if !strings.HasPrefix(lease.Endpoint, "127.0.0.1:") {
		return fmt.Errorf("некорректная запись о системном прокси")
	}
	key, err := proxySettings()
	if err != nil {
		return err
	}
	defer syscall.RegCloseKey(key)
	current, err := readProxyValue(key, "ProxyServer")
	if err != nil {
		return err
	}
	owned := lease.serverValue()
	if current.Kind == owned.Kind && bytes.Equal(current.Data, owned.Data) {
		if err := writeProxyValue(key, "ProxyEnable", lease.Enabled); err != nil {
			return err
		}
		if err := writeProxyValue(key, "ProxyServer", lease.Server); err != nil {
			return err
		}
		if err := writeProxyValue(key, "ProxyOverride", lease.Override); err != nil {
			return err
		}
		notifyProxyChange()
	}
	setProxyRecoveryRunOnce(false)
	return os.Remove(path)
}

func setProxyRecoveryRunOnce(enabled bool) {
	path, _ := syscall.UTF16PtrFromString(`Software\Microsoft\Windows\CurrentVersion\RunOnce`)
	var key syscall.Handle
	if err := syscall.RegOpenKeyEx(syscall.HKEY_CURRENT_USER, path, 0, syscall.KEY_SET_VALUE, &key); err != nil {
		return
	}
	defer syscall.RegCloseKey(key)
	field, _ := syscall.UTF16PtrFromString("RoutePanelProxyRecover")
	if !enabled {
		_, _, _ = deleteProxyValue.Call(uintptr(key), uintptr(unsafe.Pointer(field)))
		return
	}
	exe, err := os.Executable()
	if err != nil {
		return
	}
	val := regStringValue(`"` + exe + `" -recover-proxy`)
	_, _, _ = setProxyValue.Call(
		uintptr(key),
		uintptr(unsafe.Pointer(field)),
		0,
		uintptr(val.Kind),
		uintptr(unsafe.Pointer(&val.Data[0])),
		uintptr(len(val.Data)),
	)
}

func notifyProxyChange() {
	const settingsChanged, refresh = 39, 37
	refreshProxy.Call(0, settingsChanged, 0, 0)
	refreshProxy.Call(0, refresh, 0, 0)
}
