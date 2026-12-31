package main

import (
	"strings"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/daemon"
)

// The mark before an address says what the line under it says.
func TestAnAddressThatDoesNotAnswerHasNoOKMark(t *testing.T) {
	t.Setenv("HUGINN_ASCII", "1")
	t.Setenv("NO_COLOR", "1")
	now := time.Now()
	line := func(r daemon.RouteView) string {
		r.URL = "https://192.0.2.5:8787"
		out, _ := printed(t, func() int { printRoutes(daemon.RoutesView{Routes: []daemon.RouteView{r}}); return 0 })
		return out
	}
	fine := line(daemon.RouteView{Active: true, LastSeen: now})
	bad := line(daemon.RouteView{Active: true, LastSeen: now.Add(-time.Minute), LastFail: now.Add(-11 * time.Second), LastError: "GET /v1/watch: dial tcp 192.0.2.5:8787: connect: connection refused"})
	mark := func(s string) string {
		for _, l := range strings.Split(s, "\n") {
			if strings.Contains(l, "192.0.2.5") {
				return strings.TrimSpace(l[:strings.Index(l, "active")])
			}
		}
		return "no line"
	}
	if mark(fine) == mark(bad) {
		t.Errorf("the same mark %q for one that answers and one that does not", mark(fine))
	}
	if !strings.Contains(bad, "did not answer 11 s ago: nothing answers on that port") {
		t.Errorf("said %q", bad)
	}
}

// A core that is not running is said so, without the socket or Go's words.
func TestACoreThatIsNotRunningIsToldOfInPlainWords(t *testing.T) {
	home := t.TempDir()
	for _, v := range []string{"HOME", "XDG_CONFIG_HOME", "XDG_STATE_HOME", "XDG_RUNTIME_DIR", "PATH"} {
		t.Setenv(v, home)
	}
	for _, line := range []string{"device", "device status", "device off", "device on --name n", "core route", "core status", "pair-phone"} {
		out, code := printed(t, func() int { return run(strings.Fields(line)) })
		if code == 0 || !strings.Contains(out, "not running") || !strings.Contains(out, "huginn core start") ||
			strings.Contains(out, "dial") || strings.Contains(out, "http://") || strings.Contains(out, ".sock") {
			t.Errorf("%s: exit %d, said %q", line, code, out)
		}
	}
}
