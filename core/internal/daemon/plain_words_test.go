package daemon

import (
	"strings"
	"testing"
	"time"
)

// A server that is away is told of in plain words wherever a person reads it:
// `core route` and the apps' list of addresses (/core/routes), `device status`
// and `doctor` (/core/device).
func TestAServerThatIsAwayIsToldOfInPlainWords(t *testing.T) {
	g := newRestartRig(t, 1)
	dead := "https://127.0.0.1:1"
	for _, c := range []struct{ method, path, body string }{
		{"POST", "/core/routes", `{"url":"` + dead + `"}`},
		{"PATCH", "/core/routes", `{"pinned":"` + dead + `"}`},
	} {
		if code, body, _ := g.call(t, c.method, c.path, c.body); code != 200 {
			t.Fatalf("%s %s: %d %s", c.method, c.body, code, body)
		}
	}
	g.d.restartRunner(g.d.ctx)
	const why = "nothing answers on that port"
	for _, path := range []string{"/core/routes", "/core/device"} {
		said := ""
		g.waitFor(t, path+" to say why", 10*time.Second, func() bool {
			_, body, _ := g.call(t, "GET", path, "")
			said = string(body)
			return strings.Contains(said, why) || strings.Contains(said, "refused")
		})
		if !strings.Contains(said, why) || strings.Contains(said, "dial tcp") || strings.Contains(said, "/v1/") {
			t.Errorf("%s: %s", path, said)
		}
	}
}
