//go:build linux && !android

package tray

import (
	"os"
	"os/signal"
	"syscall"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/traystate"
)

// SIGTERM (a logout, the service manager stopping the tray) and SIGINT end
// the tray through onExit, as every other way out does: the share notices it
// has up come down, and nothing else is withdrawn.
func TestTraySignalsRunTheExitWithdrawals(t *testing.T) {
	// A guard of the test's own, so a tray that does not catch the signal
	// fails this test instead of ending the test binary.
	guard := make(chan os.Signal, 4)
	signal.Notify(guard, syscall.SIGTERM, syscall.SIGINT)
	defer signal.Stop(guard)
	for _, sig := range []syscall.Signal{syscall.SIGTERM, syscall.SIGINT} {
		r, _, _ := clockRig(t)
		n := r.notifier.(*recNotifier)
		notice(r, ask(shareA))
		notice(r, traystate.Notice{Action: "post", Key: "sess:main", Title: "main needs you", Urgent: true})
		quit := make(chan struct{})
		r.quitOnSignal(exitSignals, func() { close(quit) })
		if err := syscall.Kill(os.Getpid(), sig); err != nil {
			t.Fatal(err)
		}
		select {
		case <-quit:
		case <-time.After(5 * time.Second):
			t.Fatalf("%v: the tray did not end", sig)
		}
		if _, w := n.got(); len(w) != 1 || w[0] != "share:"+shareA {
			t.Fatalf("%v: withdrawn %v, want the share notice only", sig, w)
		}
	}
}
