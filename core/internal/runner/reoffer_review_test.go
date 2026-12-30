package runner

import (
	"context"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/appd/appdtest"
)

// A change that did not reach huginn and is then taken back by hand: huginn
// has what is set here, so there is no failure left to report. `huginn device`
// went on saying "the last change has not reached huginn" until a restart.
func TestAChangeTakenBackLeavesNoOldFailure(t *testing.T) {
	f := &rowDaemon{}
	r, change := rowRig(t, f, Config{Enabled: true, Name: "one", Scope: "look"})
	f.set(func() { f.away = true })
	change(func(c *Config) { c.Name = "two" })
	waitFor(t, "the failure to be said", func() bool { return strings.Contains(r.Status().RowError, "503") })
	change(func(c *Config) { c.Name = "one" })
	f.set(func() { f.away = false })
	waitFor(t, "the old failure to go", func() bool { return r.Confirmed(Config{Name: "one", Scope: "look"}) && r.Status().RowError == "" })
}

// lastOf is what the server did last, looked at once it has done n things and
// the removal is among them.
func (f *rowDaemon) lastOf(t *testing.T, n int) string {
	t.Helper()
	waitFor(t, "the enrolment under way to land, and the removal", func() bool {
		f.mu.Lock()
		defer f.mu.Unlock()
		return len(f.order) >= n && slices.Contains(f.order, "deleted")
	})
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.order[len(f.order)-1]
}

// Turned off while a changed name is on its way: the row stays removed, looked
// at after the enrolment that was under way has landed.
func TestTurnedOffWhileANameIsOnItsWayStaysRemovedOnceItLanded(t *testing.T) {
	f := &rowDaemon{inside: make(chan struct{}, 4)}
	_, change := rowRig(t, f, Config{Enabled: true, Name: "one", Scope: "look"})
	hang := make(chan struct{})
	f.set(func() { f.hang = hang })
	change(func(c *Config) { c.Name = "two" })
	<-f.inside
	change(func(c *Config) { c.Enabled, c.UnenrolOwed = false, true })
	time.Sleep(300 * time.Millisecond)
	f.set(func() { f.hang = nil })
	close(hang)
	if last := f.lastOf(t, 3); last != "deleted" {
		t.Fatalf("the row came back after it was removed: %s", last)
	}
}

// The look of that test, with a caller that does NOT wait: a removal sent
// beside an enrolment under way. It must be able to see that the row came back.
func TestTheRemovalTestCanSeeARowThatCameBack(t *testing.T) {
	f := &rowDaemon{inside: make(chan struct{}, 4)}
	srv := appdtest.NewServer(t, "t0k3n", f.handler())
	api, err := appd.New(appd.Config{URL: srv.URL, Tokens: appd.StaticToken("t0k3n"), Pins: &appd.MemoryPinStore{}})
	if err != nil {
		t.Fatal(err)
	}
	hang := make(chan struct{})
	f.set(func() { f.hang = hang })
	go api.Enrol(context.Background(), appd.Enrolment{ID: "dev1", Name: "two", Scope: "look"})
	<-f.inside
	if err := api.Delete(context.Background(), "dev1"); err != nil {
		t.Fatal(err)
	}
	f.set(func() { f.hang = nil })
	close(hang)
	if last := f.lastOf(t, 2); last != "enrolled" {
		t.Fatalf("the row came back and the look says %s", last)
	}
}

// An enrolment that got no answer may have landed. Then "nothing has changed"
// is not known, and a change taken back is said to huginn again.
func TestAChangeThatLandedWithoutAnAnswerIsTakenBackToo(t *testing.T) {
	f := &rowDaemon{}
	h := f.handler()
	var srv *httptest.Server
	cut := false
	srv = appdtest.NewServer(t, "t0k3n", http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		drop := false
		f.set(func() { drop = cut && r.Method == http.MethodPost && r.URL.Path == "/v1/devices" })
		if drop {
			h.ServeHTTP(httptest.NewRecorder(), r) // the row is written
			panic(http.ErrAbortHandler)            // and the line goes before the answer
		}
		h.ServeHTTP(w, r)
	}))
	api, err := appd.New(appd.Config{URL: srv.URL, Tokens: appd.StaticToken("t0k3n"), Pins: &appd.MemoryPinStore{}})
	if err != nil {
		t.Fatal(err)
	}
	conf := Config{Enabled: true, Name: "one", Scope: "look"}
	r := New(Hooks{API: api, Conf: func() Config { f.mu.Lock(); defer f.mu.Unlock(); return conf }, Lock: func(context.Context) Lock { return Lock{Known: true} }, Logf: t.Logf, Home: t.TempDir()})
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() { r.Serve(ctx); close(done) }()
	t.Cleanup(func() { cancel(); <-done })
	waitFor(t, "the first enrolment", func() bool { return r.Status().Enrolled })
	f.set(func() { cut, conf.Name = true, "two" })
	r.Kick()
	waitFor(t, "the failure to be said", func() bool { return r.Status().RowError != "" })
	f.set(func() { cut, conf.Name = false, "one" })
	r.Kick()
	waitFor(t, "huginn to hear the old name again", func() bool {
		f.mu.Lock()
		last := f.names[len(f.names)-1]
		f.mu.Unlock()
		return last == "one" && r.Status().RowError == "" && r.Confirmed(Config{Name: "one", Scope: "look"})
	})
}

// A server that refuses every new enrolment is not asked more than once a beat.
func TestARefusedOfferIsNotAskedMoreThanOnceABeat(t *testing.T) {
	f := &rowDaemon{}
	n := 0
	h := f.handler()
	srv := appdtest.NewServer(t, "t0k3n", http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodPost && r.URL.Path == "/v1/devices" {
			away := false
			f.set(func() { n++; away = f.away })
			if away {
				w.WriteHeader(400)
				return
			}
		}
		h.ServeHTTP(w, r)
	}))
	api, err := appd.New(appd.Config{URL: srv.URL, Tokens: appd.StaticToken("t0k3n"), Pins: &appd.MemoryPinStore{}})
	if err != nil {
		t.Fatal(err)
	}
	conf := Config{Enabled: true, Name: "one", Scope: "look"}
	r := New(Hooks{API: api, Conf: func() Config { f.mu.Lock(); defer f.mu.Unlock(); return conf }, Lock: func(context.Context) Lock { return Lock{Known: true} }, Logf: t.Logf, Home: t.TempDir()})
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() { r.Serve(ctx); close(done) }()
	t.Cleanup(func() { cancel(); <-done })
	waitFor(t, "the first enrolment", func() bool { return r.Status().Enrolled })
	f.set(func() { f.away, n = true, 0; conf.Name = "two" })
	for i := 0; i < 60; i++ { // a kick per keystroke, for three seconds
		r.Kick()
		time.Sleep(50 * time.Millisecond)
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	if n > 5 {
		t.Fatalf("asked %d times in three seconds", n)
	}
}
