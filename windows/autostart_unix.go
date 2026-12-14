//go:build !windows

package main

func getAutoStart() bool { return false }

func setAutoStart(bool) error { return nil }
