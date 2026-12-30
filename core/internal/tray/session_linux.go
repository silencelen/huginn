package tray

import (
	"errors"
	"os"

	"github.com/godbus/dbus/v5"

	"github.com/silencelen/huginn/core/internal/store"
)

// NoDesktop says why no icon can be shown here, or nil. systray draws over the
// session bus and goes on without one: it showed nothing, ran for ever, and
// crashed on the way out (nativeEnd closes a connection it never made).
func NoDesktop() error {
	// The address first: without one, asking D-Bus starts a bus of its own.
	if _, err := store.SessionBusAddress(os.Getenv, func(p string) bool { _, err := os.Stat(p); return err == nil }); err != nil {
		return errNoDesktop
	}
	if _, err := dbus.SessionBus(); err != nil { // the shared connection, which systray then uses
		return errNoDesktop
	}
	return nil
}

var errNoDesktop = errors.New("there is no desktop session here to show the icon in. It starts by itself when you sign in to a desktop")
