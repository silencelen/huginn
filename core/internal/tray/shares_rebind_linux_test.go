//go:build linux && !android

package tray

import (
	"sync"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/traystate"
)

const checkShareD = "3e1c7f4b-5a6d-4e8f-9a2b-3c4d5e6f7081"

// checkRowOf is the row bound to share id, or -1.
func checkRowOf(r *role, id string) int {
	r.mu.Lock()
	defer r.mu.Unlock()
	for i, x := range r.shareID {
		if x == id {
			return i
		}
	}
	return -1
}

// K2 (checker): every time the core's watch stream ends (watch.go run(): a
// screen lock or unlock flips the claim, a tray attaches, a network blip) it
// publishes a summary with no shares, and a second later the same shares
// again; the tray's own reconnect to the core does the same (follow()). The
// shares never ended, yet each comes back on another row: the row the person
// saw as "Stop sharing with A" now stops B, and A goes on sharing.
func TestCheckShareKeepsItsRowAcrossAStreamReconnect(t *testing.T) {
	r, core := shareRowRig(t)
	r.show(summary(shareA, shareB))
	rowA, rowB := checkRowOf(r, shareA), checkRowOf(r, shareB)
	if rowA < 0 || rowB < 0 {
		t.Fatalf("rows not drawn: %v", r.shareID)
	}
	r.show(traystate.Summary{State: traystate.Idle, Tooltip: "Huginn — not reaching huginn"})
	r.show(summary(shareA, shareB))
	r.shareClicked(rowA) // the click the person aimed at "Stop sharing with A"
	stops, _ := core.got()
	if got := checkRowOf(r, shareA); got != rowA || len(stops) != 1 || stops[0] != shareA {
		t.Fatalf("A moved from row %d to row %d over a reconnect; a click on A's row stopped %v, want [%s]",
			rowA, got, stops, shareA)
	}
}

// K2 (checker, LOW): with the pool full (three live shares, or a fourth one
// waiting past the cap), a share that ends and one that takes its place in
// the same summary get the same row at once: a late click meant for the
// ended share stops the new one.
func TestCheckFullPoolNewShareTakesTheRowJustLetGo(t *testing.T) {
	r, core := shareRowRig(t)
	r.show(summary(shareA, shareB, shareC))
	rowA := checkRowOf(r, shareA)
	if rowA < 0 {
		t.Fatalf("rows not drawn: %v", r.shareID)
	}
	r.show(summary(shareB, shareC, checkShareD)) // A ended; D new, or the fourth live share moving up
	r.shareClicked(rowA)                         // a click meant for A lands late
	if stops, _ := core.got(); len(stops) != 0 {
		t.Fatalf("a late click on A's row stopped %v (row now bound to %q)", stops, r.shareID[rowA])
	}
}

// testClock is the tray's clock and timer in a test: time moves only when the
// test says, and what the tray scheduled runs when its time comes.
type testClock struct {
	mu  sync.Mutex
	t   time.Time
	due []struct {
		at time.Time
		f  func()
	}
}

func (c *testClock) now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.t
}

func (c *testClock) after(d time.Duration, f func()) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.due = append(c.due, struct {
		at time.Time
		f  func()
	}{c.t.Add(d), f})
}

func (c *testClock) advance(d time.Duration) {
	c.mu.Lock()
	c.t = c.t.Add(d)
	var run []func()
	keep := c.due[:0]
	for _, x := range c.due {
		if x.at.After(c.t) {
			keep = append(keep, x)
		} else {
			run = append(run, x.f)
		}
	}
	c.due = keep
	c.mu.Unlock()
	for _, f := range run {
		f()
	}
}

func clockRig(t *testing.T) (*role, *stopCore, *testClock) {
	t.Helper()
	r, core := shareRowRig(t)
	clk := &testClock{t: time.Unix(1_700_000_000, 0)}
	r.now, r.after = clk.now, clk.after
	return r, core, clk
}

func titleOf(r *role, i int) string {
	r.mu.Lock()
	defer r.mu.Unlock()
	return menuTitle(r.shareRows[i])
}

// L1: while nobody can say which shares are live (the core lost huginn, or
// the tray lost the core) the rows are hidden with no name left in them, but
// each keeps its share: the same shares come back on the same rows, and a
// click that lands meanwhile can only stop the share its row showed.
func TestShareRowsHiddenNotFreedWhileDisconnected(t *testing.T) {
	r, core, _ := clockRig(t)
	r.show(summary(shareA, shareB))
	rowA, rowB := checkRowOf(r, shareA), checkRowOf(r, shareB)
	for _, lose := range []func(){
		func() { r.show(traystate.Summary{State: traystate.Idle, Tooltip: "Huginn — not reaching huginn"}) },
		r.lostCore,
	} {
		lose()
		for i := range r.shareRows {
			if ti := titleOf(r, i); ti != "" {
				t.Fatalf("row %d shows %q while nobody can say it is live", i, ti)
			}
		}
		if checkRowOf(r, shareA) != rowA || checkRowOf(r, shareB) != rowB {
			t.Fatalf("a row let its share go over a disconnect: %v", r.shareID)
		}
		r.show(summary(shareB, shareA, shareC))
		if checkRowOf(r, shareA) != rowA || checkRowOf(r, shareB) != rowB || titleOf(r, rowA) != "Stop sharing with s-0b8f" {
			t.Fatalf("A and B did not come back on their rows: %v", r.shareID)
		}
		r.show(summary(shareA, shareB))
	}
	r.show(traystate.Summary{State: traystate.Idle, Tooltip: "Huginn — not reaching huginn"})
	r.shareClicked(rowB)
	if stops, _ := core.got(); len(stops) != 1 || stops[0] != shareB {
		t.Fatalf("a click on B's hidden row stopped %v", stops)
	}
}

// L1: only a connected summary frees a row. A share that leaves the list (a
// fourth share pushed it past the cap) and comes back takes the row it last
// had, at once; a different share does not get that row for 5 s.
func TestShareComingBackTakesTheRowItLastHad(t *testing.T) {
	r, _, clk := clockRig(t)
	r.show(summary(shareA, shareB))
	rowA := checkRowOf(r, shareA)
	r.show(summary(shareB))
	clk.advance(time.Second)
	r.show(summary(shareB, shareA))
	if got := checkRowOf(r, shareA); got != rowA {
		t.Fatalf("A came back on row %d, not its row %d", got, rowA)
	}
	r.show(summary(shareB, shareC)) // A ended
	rowC := checkRowOf(r, shareC)
	clk.advance(4 * time.Second)
	r.show(summary(shareB, shareC, checkShareD))
	if checkRowOf(r, checkShareD) == rowA || checkRowOf(r, checkShareD) >= 0 {
		t.Fatalf("D got a row inside A's 5 s: %v", r.shareID)
	}
	if rowC == rowA {
		t.Fatalf("C took the row A had just let go: %v", r.shareID)
	}
}

// L1 + the 5 s rule: with the pool full, a share that waits for a row gets the
// one let go once its 5 s are up, without waiting for another summary; a
// click then stops that share. Nothing is bound while disconnected.
func TestWaitingShareTakesTheRowAfterFiveSeconds(t *testing.T) {
	r, core, clk := clockRig(t)
	r.show(summary(shareA, shareB, shareC))
	rowA := checkRowOf(r, shareA)
	r.show(summary(shareB, shareC, checkShareD))
	clk.advance(4900 * time.Millisecond)
	if checkRowOf(r, checkShareD) >= 0 {
		t.Fatalf("D bound before 5 s: %v", r.shareID)
	}
	clk.advance(100 * time.Millisecond)
	if got := checkRowOf(r, checkShareD); got != rowA || titleOf(r, rowA) != "Stop sharing with s-3e1c" {
		t.Fatalf("D is on row %d (%q), want row %d", got, titleOf(r, rowA), rowA)
	}
	r.shareClicked(rowA)
	if stops, _ := core.got(); len(stops) != 1 || stops[0] != checkShareD {
		t.Fatalf("stops %v", stops)
	}

	r, _, clk = clockRig(t)
	r.show(summary(shareA, shareB, shareC))
	r.show(summary(shareB, shareC, checkShareD))
	r.show(traystate.Summary{State: traystate.Idle, Tooltip: "Huginn — not reaching huginn"})
	clk.advance(10 * time.Second)
	if checkRowOf(r, checkShareD) >= 0 {
		t.Fatalf("D was bound while disconnected: %v", r.shareID)
	}
}
