package tray

import (
	"strings"
	"testing"

	"github.com/silencelen/huginn/core/internal/traystate"
)

// L3: a notice's expiry reaches the Windows toast script, which sets the
// toast's ExpirationTime from it (Windows then takes the toast down itself,
// with or without this process); a notice with none passes nothing.
func TestToastExpiryReachesTheScript(t *testing.T) {
	if got := toastExpiry(traystate.Notice{Urgent: true, Expire: 120}); strings.Join(got, " ") != "-ExpireSec 120" {
		t.Fatalf("args %q", got)
	}
	for _, n := range []traystate.Notice{{}, {Urgent: true}, {Expire: -5}} {
		if got := toastExpiry(n); len(got) != 0 {
			t.Fatalf("%+v: args %q", n, got)
		}
	}
	for _, want := range []string{"[int]$ExpireSec = 0", "if ($ExpireSec -gt 0) { $toast.ExpirationTime = [DateTimeOffset]::Now.AddSeconds($ExpireSec) }"} {
		if !strings.Contains(toastScript, want) {
			t.Fatalf("the toast script lacks %q", want)
		}
	}
}
