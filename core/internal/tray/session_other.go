//go:build !linux

package tray

// NoDesktop: only Linux can run this with no desktop to show an icon in.
func NoDesktop() error { return nil }
