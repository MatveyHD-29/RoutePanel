//go:build !windows || !standalone

package main

func installBundle(string) (string, error) {
	return "", nil
}
