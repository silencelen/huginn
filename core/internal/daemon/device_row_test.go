package daemon

import (
	"encoding/json"
	"strings"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/store"
)

func (g *restartRig) lastRow() map[string]any {
	g.f.mu.Lock()
	defer g.f.mu.Unlock()
	if len(g.f.rows) == 0 {
		return nil
	}
	return g.f.rows[len(g.f.rows)-1]
}

// view is GET /core/device as a client reads it.
func (g *restartRig) view(t *testing.T) map[string]any {
	t.Helper()
	code, body, _ := g.call(t, "GET", "/core/device", "")
	if code != 200 {
		t.Fatalf("GET /core/device: %d %s", code, body)
	}
	var v map[string]any
	if err := json.Unmarshal([]byte(body), &v); err != nil {
		t.Fatal(err)
	}
	return v
}

func (g *restartRig) polling(t *testing.T) {
	t.Helper()
	g.waitFor(t, "the runner to enrol and poll", 10*time.Second, func() bool {
		g.f.mu.Lock()
		defer g.f.mu.Unlock()
		return g.f.enrols > 0 && g.f.polls > 0
	})
}

// A new name and a new folder reach huginn at once, under the same row. A beat
// has neither, so they waited for the core's next start while `huginn device
// on` printed them as if they had arrived.
func TestANewNameAndFolderReachHuginnAtOnce(t *testing.T) {
	g := newRestartRig(t, 1)
	g.f.hold = 10 * time.Second // as a real poll: the loop is no help here
	g.d.restartRunner(g.d.ctx)
	g.polling(t)
	root := t.TempDir()
	in, _ := json.Marshal(map[string]any{"name": "second-name", "root": root, "scope": "work"})
	if code, body, _ := g.call(t, "PATCH", "/core/device", string(in)); code != 200 {
		t.Fatalf("PATCH /core/device: %d %s", code, body)
	}
	g.waitFor(t, "huginn to hear the new name and folder", 3*time.Second, func() bool {
		r := g.lastRow()
		return r["name"] == "second-name" && r["root"] == root && r["scope"] == "work"
	})
	if id := g.lastRow()["id"]; id != "dev1" {
		t.Fatalf("enrolled as another row: %v", id)
	}
	g.waitFor(t, "the core to say that huginn confirmed it", 3*time.Second, func() bool {
		v := g.view(t)
		row, _ := v["status"].(map[string]any)["row"].(map[string]any)
		return v["confirmed"] == true && row["name"] == "second-name"
	})
	g.f.mu.Lock()
	defer g.f.mu.Unlock()
	if g.f.polls != 1 || g.f.maxOpen != 1 {
		t.Fatalf("the change cut the long poll: %d polls, %d at once", g.f.polls, g.f.maxOpen)
	}
	if g.f.enrols > 3 {
		t.Fatalf("one change enrolled %d times", g.f.enrols)
	}
}

// A name huginn would refuse is refused at once, with the rule, and nothing of
// that change is saved. It used to be saved, and the computer dropped out at
// the core's next start.
func TestANameHuginnWouldRefuseIsRefusedAtOnce(t *testing.T) {
	g := newRestartRig(t, 1)
	for _, bad := range []string{"a/b & <c> grün", "-dash", ".dot", " \t ü", strings.Repeat("x", 41), "two\nlines", "日本"} {
		in, _ := json.Marshal(map[string]any{"name": bad, "scope": "own"})
		code, body, _ := g.call(t, "PATCH", "/core/device", string(in))
		if code != 400 || !strings.Contains(body, "40") || !strings.Contains(body, "letters") {
			t.Fatalf("%q: %d %s", bad, code, body)
		}
	}
	if cfg, _, _ := g.d.st.Load(); cfg.Device.Name != "box" || cfg.Device.Scope != "look" {
		t.Fatalf("a refused change was saved: %+v", cfg.Device)
	}
	for _, good := range []string{"box 2", "A", strings.Repeat("x", 40), "0._- z", " trimmed "} {
		in, _ := json.Marshal(map[string]any{"name": good})
		if code, body, _ := g.call(t, "PATCH", "/core/device", string(in)); code != 200 {
			t.Fatalf("%q: %d %s", good, code, body)
		}
	}
	// "" goes back to the computer's own name.
	if code, body, _ := g.call(t, "PATCH", "/core/device", `{"name":""}`); code != 200 {
		t.Fatalf("no name: %d %s", code, body)
	}
}

// A name an earlier version stored, which huginn refuses: the computer stays a
// device under a name huginn takes, and the core says so instead of dropping
// out in silence. A client that sends that name back beside another change is
// not refused for it.
func TestAStoredNameHuginnRefusesIsSaidAndStandsIn(t *testing.T) {
	g := newRestartRig(t, 1)
	const stored = "a/b & <c> grün"
	if _, _, err := g.d.st.Update(func(c *store.Config) error { c.Device.Name = stored; return nil }); err != nil {
		t.Fatal(err)
	}
	g.d.restartRunner(g.d.ctx)
	g.polling(t)
	if n := g.lastRow()["name"]; n != "a-b-c-gr-n-2df9eb" {
		t.Fatalf("enrolled as %q", n)
	}
	v := g.view(t)
	if n := v["settings"].(map[string]any)["name"]; n != stored {
		t.Fatalf("the settings show %q, not what is stored", n)
	}
	w, _ := v["warnings"].([]any)
	if len(w) != 1 || !strings.Contains(w[0].(string), stored) || !strings.Contains(w[0].(string), "a-b-c-gr-n-2df9eb") || !strings.Contains(w[0].(string), "--name") {
		t.Fatalf("warnings: %v", v["warnings"])
	}
	in, _ := json.Marshal(map[string]any{"name": stored, "actWhileLocked": true})
	if code, body, _ := g.call(t, "PATCH", "/core/device", string(in)); code != 200 {
		t.Fatalf("the stored name beside another change: %d %s", code, body)
	}
}

// Turned on, the answer does not carry the note of a moment ago: `huginn
// device on` printed "on (Off)".
func TestTurnedOnIsNotAnsweredWithTheNoteOff(t *testing.T) {
	g := newRestartRig(t, 1)
	if code, _, _ := g.call(t, "PATCH", "/core/device", `{"enabled":false}`); code != 200 {
		t.Fatal("PATCH off")
	}
	g.d.restartRunner(g.d.ctx)
	g.waitFor(t, "the runner to be off", 10*time.Second, func() bool {
		return g.view(t)["status"].(map[string]any)["note"] == "Off"
	})
	_, body, _ := g.call(t, "PATCH", "/core/device", `{"enabled":true}`)
	if strings.Contains(body, `"note":"Off"`) {
		t.Fatalf("on, and the note says Off: %s", body)
	}
}

// With a runner in place, "not paired" is a note of before the pairing: the
// installer pairs and turns the device on in one go, and `device on` ended
// there. Turned off, the note of the moment before is not the answer either.
func TestTheNoteBeforeAChangeIsNotTheAnswer(t *testing.T) {
	g := newRestartRig(t, 1)
	g.d.restartRunner(g.d.ctx)
	g.polling(t)
	g.d.mu.Lock()
	g.d.last.Enabled, g.d.last.Enrolled, g.d.last.Note = true, false, NoteNotPaired+" — run it"
	g.d.mu.Unlock()
	if n := g.view(t)["status"].(map[string]any)["note"]; n != "Turning on" {
		t.Fatalf("paired, and the note says %q", n)
	}
	g.d.mu.Lock()
	g.d.last.Note = "Waiting for work"
	g.d.mu.Unlock()
	_, body, _ := g.call(t, "PATCH", "/core/device", `{"enabled":false}`)
	if strings.Contains(body, "Waiting for work") {
		t.Fatalf("off, and the note says it waits for work: %s", body)
	}
}
