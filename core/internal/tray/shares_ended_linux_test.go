//go:build linux && !android

package tray

import (
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/traystate"
)

func disabled(r *role, i int) bool {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.shareRows[i].Disabled()
}

// A row whose share ended stays where it is for the 5 s hold, so the rows
// under the cursor do not move: disabled, reading "Sharing with <session>
// ended". A click on it does nothing. Then it is hidden, with no name left
// in it. The rows of the shares still live do not change.
func TestEndedShareRowStaysInPlaceDisabled(t *testing.T) {
	r, core, clk := clockRig(t)
	r.show(summary(shareA, shareB, shareC))
	rowA, rowB, rowC := checkRowOf(r, shareA), checkRowOf(r, shareB), checkRowOf(r, shareC)
	r.show(summary(shareB, shareC)) // A ended
	if got := titleOf(r, rowA); got != "Sharing with s-0b8f ended" || !disabled(r, rowA) {
		t.Fatalf("A's row reads %q (disabled %v), want it in place, disabled, saying A ended", got, disabled(r, rowA))
	}
	live := func() {
		t.Helper()
		if titleOf(r, rowB) != "Stop sharing with s-1c9a" || disabled(r, rowB) || titleOf(r, rowC) != "Stop sharing with s-2d0b" || disabled(r, rowC) {
			t.Fatalf("the rows of the live shares changed: %q %q", titleOf(r, rowB), titleOf(r, rowC))
		}
	}
	live()
	r.shareClicked(rowA)
	clk.advance(4900 * time.Millisecond)
	if got := titleOf(r, rowA); got != "Sharing with s-0b8f ended" || !disabled(r, rowA) {
		t.Fatalf("A's row before its hold is up: %q", got)
	}
	r.shareClicked(rowA)
	clk.advance(100 * time.Millisecond)
	if got := titleOf(r, rowA); got != "" {
		t.Fatalf("A's row after its hold: %q, want it hidden with no name", got)
	}
	r.shareClicked(rowA)
	if stops, _ := core.got(); len(stops) != 0 {
		t.Fatalf("a click on an ended row stopped %v", stops)
	}
	live()
}

// A share that comes back during the hold takes its row back, enabled, with
// its Stop; the end of that hold then takes nothing down. Ending again starts
// a hold of its own.
func TestShareBackDuringTheHoldTakesItsRowEnabled(t *testing.T) {
	r, core, clk := clockRig(t)
	r.show(summary(shareA, shareB))
	rowA := checkRowOf(r, shareA)
	r.show(summary(shareB))
	clk.advance(2 * time.Second)
	r.show(summary(shareB, shareA))
	if checkRowOf(r, shareA) != rowA || titleOf(r, rowA) != "Stop sharing with s-0b8f" || disabled(r, rowA) {
		t.Fatalf("A came back on row %d reading %q (disabled %v)", checkRowOf(r, shareA), titleOf(r, rowA), disabled(r, rowA))
	}
	clk.advance(4 * time.Second) // past the end of the first hold
	if titleOf(r, rowA) != "Stop sharing with s-0b8f" || disabled(r, rowA) {
		t.Fatalf("the first hold took A's row down: %q", titleOf(r, rowA))
	}
	r.shareClicked(rowA)
	if stops, _ := core.got(); len(stops) != 1 || stops[0] != shareA {
		t.Fatalf("stops %v", stops)
	}
	r.show(summary(shareB))
	clk.advance(3 * time.Second)
	if titleOf(r, rowA) != "Sharing with s-0b8f ended" || !disabled(r, rowA) {
		t.Fatalf("A ended again: %q", titleOf(r, rowA))
	}
	clk.advance(2 * time.Second)
	if titleOf(r, rowA) != "" {
		t.Fatalf("after its second hold: %q", titleOf(r, rowA))
	}
}

// With the pool full, the share waiting for a row gets the one let go once
// its hold is up: enabled, in its own words, and a click stops that share.
func TestRowTakenAfterTheHoldIsEnabled(t *testing.T) {
	r, core, clk := clockRig(t)
	r.show(summary(shareA, shareB, shareC))
	rowA := checkRowOf(r, shareA)
	r.show(summary(shareB, shareC, checkShareD))
	if titleOf(r, rowA) != "Sharing with s-0b8f ended" || !disabled(r, rowA) {
		t.Fatalf("A's row while D waits: %q", titleOf(r, rowA))
	}
	clk.advance(shareHold)
	if checkRowOf(r, checkShareD) != rowA || titleOf(r, rowA) != "Stop sharing with s-3e1c" || disabled(r, rowA) {
		t.Fatalf("D on row %d reading %q (disabled %v), want row %d", checkRowOf(r, checkShareD), titleOf(r, rowA), disabled(r, rowA), rowA)
	}
	r.shareClicked(rowA)
	if stops, _ := core.got(); len(stops) != 1 || stops[0] != checkShareD {
		t.Fatalf("stops %v", stops)
	}
}

// While nobody can say what is live, an ended row is hidden with no name
// like every other; it does not come back when the core does.
func TestEndedRowHiddenWhileDisconnected(t *testing.T) {
	r, _, clk := clockRig(t)
	r.show(summary(shareA, shareB))
	rowA := checkRowOf(r, shareA)
	r.show(summary(shareB))
	r.show(traystate.Summary{State: traystate.Idle, Tooltip: "Huginn — not reaching huginn"})
	for i := range r.shareRows {
		if ti := titleOf(r, i); ti != "" {
			t.Fatalf("row %d shows %q while nobody can say what is live", i, ti)
		}
	}
	r.show(summary(shareB))
	if ti := titleOf(r, rowA); ti != "" {
		t.Fatalf("the ended row came back with the core: %q", ti)
	}
	clk.advance(shareHold)
	if ti := titleOf(r, rowA); ti != "" {
		t.Fatalf("after the hold: %q", ti)
	}
}
