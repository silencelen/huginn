package tray

import (
	"path/filepath"
	"testing"
)

// `huginn core tray` with no session bus, or an address nobody listens on,
// ends with a sentence: it used to run on without an icon and crash at Ctrl-C.
func TestNoSessionBusIsSaid(t *testing.T) {
	dir := t.TempDir()
	t.Setenv("XDG_RUNTIME_DIR", dir)
	for _, addr := range []string{"", "unix:path=" + filepath.Join(dir, "nobody")} {
		t.Setenv("DBUS_SESSION_BUS_ADDRESS", addr)
		if err := NoDesktop(); err == nil {
			t.Fatalf("address %q: called a desktop", addr)
		}
	}
}
