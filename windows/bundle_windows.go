//go:build windows && standalone

package main

import (
	"archive/zip"
	"bytes"
	"crypto/sha256"
	_ "embed"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
)

//go:embed bundledata/runtime.zip
var windowsBundle []byte

// installBundle provisions only missing files. The app already holds the data-directory lock.
func installBundle(dir string) (string, error) {
	checksum := sha256.Sum256(windowsBundle)
	runtimeDir := filepath.Join(dir, fmt.Sprintf("runtime-%x", checksum[:8]))
	reader, err := zip.NewReader(bytes.NewReader(windowsBundle), int64(len(windowsBundle)))
	if err != nil {
		return "", err
	}
	for _, entry := range reader.File {
		name := entry.Name
		targetDir := runtimeDir
		switch {
		case name == "state.json":
			targetDir = dir
		case strings.HasPrefix(name, "rule-cache/"):
			targetDir = filepath.Join(dir, "rule-cache")
			name = strings.TrimPrefix(name, "rule-cache/")
		}
		if name == "" || filepath.Base(name) != name || filepath.VolumeName(name) != "" ||
			strings.ContainsAny(name, `:/\`) || !entry.Mode().IsRegular() {
			return "", fmt.Errorf("некорректный файл в комплекте RoutePanel")
		}
		if err := unpackAsset(targetDir, name, entry); err != nil {
			return "", err
		}
	}
	return filepath.Join(runtimeDir, "sing-box.exe"), nil
}

func unpackAsset(dir, name string, entry *zip.File) error {
	path := filepath.Join(dir, name)
	if _, err := os.Stat(path); err == nil {
		return nil
	} else if !errors.Is(err, os.ErrNotExist) {
		return err
	}
	if err := os.MkdirAll(dir, 0700); err != nil {
		return err
	}
	input, err := entry.Open()
	if err != nil {
		return err
	}
	defer input.Close()
	output, err := os.CreateTemp(dir, "unpack-*.tmp")
	if err != nil {
		return err
	}
	defer os.Remove(output.Name())
	_, copyErr := io.Copy(output, input)
	if err := errors.Join(copyErr, output.Close()); err != nil {
		return err
	}
	return os.Rename(output.Name(), path)
}
