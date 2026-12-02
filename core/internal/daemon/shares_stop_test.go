package daemon

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/appd/appdtest"
	"github.com/silencelen/huginn/core/internal/ipc"
	"github.com/silencelen/huginn/core/internal/lock"
	"github.com/silencelen/huginn/core/internal/store"
	"github.com/silencelen/huginn/core/internal/traystate"
)

// K4 (checker): POST /core/unpair stops the runner by cancelling the
// watcher's context (stopRunner, with errLeft as the cause), and the core goes
// on running with its tray attached. watch.go run() returns at once on a cancelled context, before
// dropShares, so the share-request notice is never withdrawn - and it is
// urgent: critical with no timeout on Linux, a reminder toast on Windows, so
// it stays up until the person closes it, though nobody can say any more
// when that request ends.
func TestCheckShareNoticeWithdrawnWhenTheRunnerStops(t *testing.T) {
	digest := `{"sessions":{"main":"running"},"shares":[` + shareJSON(shareA, "main", "offered", "to read the test") + `]}`
	fake := appdtest.NewServer(t, "core-token", http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/v1/watch" {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "text/event-stream")
		w.WriteHeader(200)
		fmt.Fprintf(w, "event: state\ndata: %s\n\n", digest)
		w.(http.Flusher).Flush()
		<-r.Context().Done()
	}))
	d := &Daemon{hub: ipc.NewHub(), logf: t.Logf, installID: "core-install"}
	d.watch = &watcher{d: d}
	api, err := appd.New(appd.Config{URL: fake.URL, Tokens: appd.StaticToken("core-token"), Headers: d.watch.headers})
	if err != nil {
		t.Fatal(err)
	}
	mux := http.NewServeMux()
	d.routes(mux)
	front := httptest.NewServer(mux)
	t.Cleanup(front.Close)
	ev := subscribe(t, front, "")
	ctx, cancel := context.WithCancelCause(context.Background())
	done := make(chan struct{})
	go func() { defer close(done); d.watch.run(ctx, api) }()
	if n := ev.next(traystate.EventNotice, 5*time.Second); !strings.Contains(n, `"action":"post"`) {
		cancel(errLeft)
		<-done
		t.Fatalf("no request notice: %q", n)
	}
	cancel(errLeft) // stopRunner, as POST /core/unpair does; the core and its tray stay up
	<-done
	if n := ev.next(traystate.EventNotice, time.Second); !strings.Contains(n, `"action":"withdraw"`) {
		t.Fatalf("the runner stopped (unpair) and the share request notice was never withdrawn: %q", n)
	}
}

// runRig is a core whose watcher follows a fake appd's /v1/watch (served by
// watch, one call per connection) with a plain /core/events subscriber; stop
// cancels the watcher the way stopRunner does and waits for it: leave is the
// core leaving that huginn (an unpair), otherwise a clean stop (shutdown).
func runRig(t *testing.T, watch func(n int, w http.ResponseWriter, r *http.Request)) (ev *sse, stop func(leave bool)) {
	t.Helper()
	var calls atomic.Int32
	fake := appdtest.NewServer(t, "core-token", http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/v1/watch" {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "text/event-stream")
		w.WriteHeader(200)
		watch(int(calls.Add(1)), w, r)
	}))
	d := &Daemon{hub: ipc.NewHub(), logf: t.Logf, installID: "core-install"}
	d.watch = &watcher{d: d}
	api, err := appd.New(appd.Config{URL: fake.URL, Tokens: appd.StaticToken("core-token"), Headers: d.watch.headers})
	if err != nil {
		t.Fatal(err)
	}
	mux := http.NewServeMux()
	d.routes(mux)
	front := httptest.NewServer(mux)
	t.Cleanup(front.Close)
	ev = subscribe(t, front, "")
	ctx, cancel := context.WithCancelCause(context.Background())
	done := make(chan struct{})
	go func() { defer close(done); d.watch.run(ctx, api) }()
	var once sync.Once
	stop = func(leave bool) {
		once.Do(func() {
			var why error
			if leave {
				why = errLeft
			}
			cancel(why)
			<-done
		})
	}
	t.Cleanup(func() { stop(false) })
	return ev, stop
}

func frame(w http.ResponseWriter, digest string) {
	fmt.Fprintf(w, "event: state\ndata: %s\n\n", digest)
	w.(http.Flusher).Flush()
}

// settle reads every event until none has come for within: the notices in
// order, and the newest tray summary (nil when none came).
func (s *sse) settle(within time.Duration) (notices []traystate.Notice, tray *traystate.Summary) {
	for {
		select {
		case l, ok := <-s.lines:
			if !ok {
				return
			}
			switch l[0] {
			case traystate.EventNotice:
				var n traystate.Notice
				json.Unmarshal([]byte(l[1]), &n)
				notices = append(notices, n)
			case traystate.EventTray:
				tray = &traystate.Summary{}
				json.Unmarshal([]byte(l[1]), tray)
			}
		case <-time.After(within):
			return
		}
	}
}

// Every way the watcher stops leaves no Stop row and no "sharing" in the
// tooltip. The request notices come down only when the core leaves that
// huginn (an unpair, a pairing with another): nobody can say any more when
// those requests end. A clean stop (shutdown, a service restart, an update's
// handover) leaves them up: the next core knows them by id, withdraws each
// when its digest says so, and the tray does not sound one it still holds.
func TestRunnerStopClearsTheSharingState(t *testing.T) {
	digest := `{"sessions":{"main":"running"},"shares":[` +
		shareJSONBy(shareB, "docs", "live", "", clientJSON("android-7f3a", "android", "Phone")) + `,` +
		shareJSON(shareA, "main", "offered", "to read the test") + `]}`
	for _, leave := range []bool{true, false} {
		served := make(chan struct{})
		ev, stop := runRig(t, func(_ int, w http.ResponseWriter, r *http.Request) {
			frame(w, digest)
			close(served)
			<-r.Context().Done()
		})
		<-served
		n, s := ev.settle(500 * time.Millisecond)
		if len(n) != 1 || n[0].Action != "post" || s == nil || len(s.Shares) != 1 || !strings.Contains(s.Tooltip, "Phone is sharing its screen with docs") {
			t.Fatalf("before the stop: notices %+v, summary %+v", n, s)
		}
		stop(leave)
		n, s = ev.settle(500 * time.Millisecond)
		switch {
		case leave && (len(n) != 1 || n[0].Action != "withdraw" || n[0].Key != "share:"+shareA):
			t.Fatalf("notices when the core left that huginn: %+v", n)
		case !leave && len(n) != 0:
			t.Fatalf("a clean stop took the request notice down (the next core posts it again, with sound): %+v", n)
		}
		if s == nil || len(s.Shares) != 0 || s.Connected || strings.Contains(strings.ToLower(s.Tooltip), "sharing") {
			t.Fatalf("leave %v: the watcher stopped and left %+v", leave, s)
		}
	}
}

// Through the real loop: the stream ends (as a lock or unlock does) and comes
// back with the same request. Its notice is neither withdrawn nor posted
// again; the unpair that follows takes it down.
func TestStreamEndNeitherWithdrawsNorRepostsARequest(t *testing.T) {
	digest := `{"sessions":{"main":"running"},"shares":[` + shareJSON(shareA, "main", "offered", "to read the test") + `]}`
	reconnected := make(chan struct{})
	ev, stop := runRig(t, func(n int, w http.ResponseWriter, r *http.Request) {
		frame(w, digest)
		if n == 1 {
			return // the stream ends
		}
		if n == 2 {
			close(reconnected)
		}
		<-r.Context().Done()
	})
	select {
	case <-reconnected:
	case <-time.After(10 * time.Second):
		t.Fatal("the watcher never reconnected")
	}
	n := ev.notices()
	if len(n) != 1 || n[0].Action != "post" || n[0].Key != "share:"+shareA {
		t.Fatalf("over a stream end and back: %+v, want the one post", n)
	}
	stop(true)
	if n := ev.notices(); len(n) != 1 || n[0].Action != "withdraw" {
		t.Fatalf("not withdrawn at the unpair: %+v", n)
	}
}

// pairedRig is a core paired with a fake huginn (token, address and store as
// `huginn core pair` leaves them) whose watch offers one share, with its IPC
// routes and a /core/events subscriber. Its runner is not started yet.
func pairedRig(t *testing.T) (*Daemon, *httptest.Server, *sse) {
	t.Helper()
	t.Setenv(appd.TokenEnv, "")
	t.Setenv(appd.PlaintextEnv, "")
	tok := strings.Repeat("p", 64)
	digest := `{"sessions":{"main":"running"},"shares":[` + shareJSON(shareA, "main", "offered", "to read the test") + `]}`
	fake := appdtest.NewServer(t, tok, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/v1/watch" {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "text/event-stream")
		w.WriteHeader(200)
		frame(w, digest)
		<-r.Context().Done()
	}))
	dir := t.TempDir()
	paths := store.Paths{Config: filepath.Join(dir, "cfg"), State: filepath.Join(dir, "state"), Runtime: filepath.Join(dir, "run")}
	st, err := store.Open(paths)
	if err != nil {
		t.Fatal(err)
	}
	sec := store.NewFileSecrets(paths.SecretsDir())
	if err := sec.Set(store.SecretToken, tok); err != nil {
		t.Fatal(err)
	}
	if _, _, err := st.Update(func(c *store.Config) error {
		c.Appd.URL = fake.URL
		c.Device = store.Device{Name: "box"}
		c.Secrets = sec.Backend()
		return nil
	}); err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	d := &Daemon{paths: paths, st: st, secrets: sec, hub: ipc.NewHub(), ctx: ctx, restartNow: make(chan struct{}), installID: "core-test",
		logf: t.Logf,
		lock: &lockReader{
			probe:        func(context.Context) lock.Result { return lock.Result{NoSession: true, Reason: "test"} },
			canGraphical: func(context.Context) (bool, bool) { return false, true },
		}}
	d.watch = &watcher{d: d}
	mux := http.NewServeMux()
	d.routes(mux)
	front := httptest.NewServer(mux)
	// Cleanups run last-in first: the events stream, then the runner (its
	// watch stream on the fake), then the front.
	t.Cleanup(front.Close)
	t.Cleanup(func() { cancel(); d.stopRunner(true) })
	return d, front, subscribe(t, front, "")
}

// Through the core's own stops. The end of Run (a shutdown, a service
// restart and an update's handover all stop the runner this way) leaves a
// request notice up, and the same huginn's next digest does not post it
// again. Leaving that huginn takes it down: pairing with another one (a
// runner restart), and POST /core/unpair.
func TestOnlyLeavingAHuginnWithdrawsItsShareNotices(t *testing.T) {
	d, front, ev := pairedRig(t)
	d.restartRunner(d.ctx)
	if n := ev.next(traystate.EventNotice, 5*time.Second); !strings.Contains(n, `"action":"post"`) {
		t.Fatalf("no request notice: %q", n)
	}
	d.stopRunner(false) // the end of Run
	if n, _ := ev.settle(500 * time.Millisecond); len(n) != 0 {
		t.Fatalf("a clean stop: %+v, want the notice left up", n)
	}
	d.restartRunner(d.ctx)
	if n, _ := ev.settle(time.Second); len(n) != 0 {
		t.Fatalf("the same huginn again: %+v, want nothing (the notice is up)", n)
	}
	d.restartRunner(d.ctx) // what POST /core/pair does for another huginn
	n, _ := ev.settle(time.Second)
	if len(n) == 0 || n[0].Action != "withdraw" || n[0].Key != "share:"+shareA {
		t.Fatalf("pairing with another huginn: %+v, want the notice withdrawn first", n)
	}
	// The new runner is offered the request too (the same fake): posted anew,
	// for the unpair below to take down.
	if len(n) < 2 {
		if p := ev.next(traystate.EventNotice, 5*time.Second); !strings.Contains(p, `"action":"post"`) {
			t.Fatalf("the request was not posted again after the restart: %q", p)
		}
	} else if n[1].Action != "post" {
		t.Fatalf("after the restart: %+v", n)
	}
	if c := post(t, front, "/core/unpair", `{}`); c != 200 {
		t.Fatalf("unpair: %d", c)
	}
	if n, _ := ev.settle(time.Second); len(n) != 1 || n[0].Action != "withdraw" || n[0].Key != "share:"+shareA {
		t.Fatalf("unpair: %+v, want the notice withdrawn", n)
	}
}
