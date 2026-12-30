package daemon

import (
	"encoding/json"
	"testing"
	"time"
)

// A name changed while the first enrolment is on its way (the core has just
// started, or paired, and the server takes a moment to save): that enrolment
// carries the old name, nothing is there yet to take the kick, and the next
// beat is a minute away.
func TestANameChangedDuringTheFirstEnrolmentReachesHuginnAtOnce(t *testing.T) {
	g := newRestartRig(t, 1)
	g.f.hold = 90 * time.Second // as good as a real poll: the loop is no help here
	g.f.mu.Lock()               // the server has the enrolment and has not answered it
	g.d.restartRunner(g.d.ctx)
	time.Sleep(700 * time.Millisecond)
	code, body, _ := g.call(t, "PATCH", "/core/device", `{"name":"second-name","scope":"look"}`)
	g.f.mu.Unlock()
	if code != 200 {
		t.Fatalf("PATCH: %d %s", code, body)
	}
	g.polling(t)
	if n := g.lastRow()["name"]; n == "second-name" {
		t.Skip("the enrolment was not under way yet: this run shows nothing")
	}
	// `huginn device on` waits ten seconds and then says it did not arrive.
	g.waitFor(t, "huginn to hear the new name", 10*time.Second, func() bool { return g.lastRow()["name"] == "second-name" })
}

// A name and a folder changed while a job runs reach huginn during it, and the
// job goes on to its end under one poll.
func TestANameChangedWhileAJobRunsLeavesTheJobAlone(t *testing.T) {
	g := newRestartRig(t, 3)
	g.startJob(t, "j1")
	in, _ := json.Marshal(map[string]any{"name": "second-name", "root": t.TempDir()})
	if code, body, _ := g.call(t, "PATCH", "/core/device", string(in)); code != 200 {
		t.Fatalf("PATCH: %d %s", code, body)
	}
	g.waitFor(t, "huginn to hear the new name", 2*time.Second, func() bool { return g.lastRow()["name"] == "second-name" })
	if !g.d.busy() {
		t.Fatal("the job was over before the change arrived: this shows nothing")
	}
	g.waitFor(t, "the job to end", 15*time.Second, func() bool { g.f.mu.Lock(); defer g.f.mu.Unlock(); return g.f.done["j1"] != nil })
	g.f.mu.Lock()
	defer g.f.mu.Unlock()
	if len(g.f.lost) != 0 || g.f.done["j1"].Error != "" {
		t.Fatalf("lost %v, ended with %q", g.f.lost, g.f.done["j1"].Error)
	}
}
