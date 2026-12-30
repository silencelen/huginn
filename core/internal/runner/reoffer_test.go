package runner

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/appd/appdtest"
)

// rowDaemon keeps one row as appd does: an enrolment writes it, a DELETE
// removes it, and the order the two were finished in is kept.
type rowDaemon struct {
	mu     sync.Mutex
	names  []string
	order  []string
	away   bool          // answers an enrolment with 503
	hang   chan struct{} // an enrolment waits here once it has arrived
	inside chan struct{} // one arrived
	job    string
	done   *appd.Events
}

func (f *rowDaemon) handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("POST /v1/devices", func(w http.ResponseWriter, r *http.Request) {
		var e map[string]any
		json.NewDecoder(r.Body).Decode(&e)
		f.mu.Lock()
		away, hang := f.away, f.hang
		f.mu.Unlock()
		if away {
			w.WriteHeader(503)
			fmt.Fprint(w, `{"error":"away"}`)
			return
		}
		if hang != nil {
			f.inside <- struct{}{}
			<-hang // appd writes the row whether or not the client still waits
		}
		f.mu.Lock()
		f.names = append(f.names, fmt.Sprint(e["name"]))
		f.order = append(f.order, "enrolled")
		f.mu.Unlock()
		w.WriteHeader(201)
		json.NewEncoder(w).Encode(map[string]any{"id": "dev1", "name": e["name"], "scope": e["scope"], "root": e["root"]})
	})
	mux.HandleFunc("DELETE /v1/devices/dev1", func(w http.ResponseWriter, r *http.Request) {
		f.mu.Lock()
		f.order = append(f.order, "deleted")
		f.mu.Unlock()
		fmt.Fprint(w, `{"ok":true}`)
	})
	mux.HandleFunc("GET /v1/devices/dev1/work", func(w http.ResponseWriter, r *http.Request) {
		f.mu.Lock()
		job := f.job
		f.job = ""
		f.mu.Unlock()
		if job != "" {
			fmt.Fprintf(w, `{"work":{"id":"w1","chatId":"c1","prompt":"hi","mode":%q}}`, job)
			return
		}
		select {
		case <-r.Context().Done():
		case <-time.After(5 * time.Second):
		}
		fmt.Fprint(w, `{"work":null}`)
	})
	mux.HandleFunc("POST /v1/devices/dev1/work/w1/events", func(w http.ResponseWriter, r *http.Request) {
		var ev appd.Events
		json.NewDecoder(r.Body).Decode(&ev)
		f.mu.Lock()
		if ev.Done {
			f.done = &ev
		}
		f.mu.Unlock()
		fmt.Fprint(w, `{"ok":true}`)
	})
	mux.HandleFunc("POST /v1/devices/dev1/beat", func(w http.ResponseWriter, r *http.Request) { fmt.Fprint(w, `{"ok":true}`) })
	return mux
}

func (f *rowDaemon) set(g func()) { f.mu.Lock(); defer f.mu.Unlock(); g() }

func rowRig(t *testing.T, f *rowDaemon, conf Config) (*Runner, func(func(*Config))) {
	t.Helper()
	srv := appdtest.NewServer(t, "t0k3n", f.handler())
	api, err := appd.New(appd.Config{URL: srv.URL, Tokens: appd.StaticToken("t0k3n"), Pins: &appd.MemoryPinStore{}})
	if err != nil {
		t.Fatal(err)
	}
	var mu sync.Mutex
	r := New(Hooks{
		API:      api,
		Conf:     func() Config { mu.Lock(); defer mu.Unlock(); return conf },
		SaveID:   func(id, _ string) { mu.Lock(); conf.ID = id; mu.Unlock() },
		ClearOwe: func() { mu.Lock(); conf.UnenrolOwed, conf.ID = false, ""; mu.Unlock() },
		Lock:     func(context.Context) Lock { return Lock{Known: true} },
		Logf:     t.Logf, Home: t.TempDir(),
	})
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() { r.Serve(ctx); close(done) }()
	t.Cleanup(func() { cancel(); <-done })
	waitFor(t, "the first enrolment", func() bool { return r.Status().Enrolled })
	return r, func(g func(*Config)) { mu.Lock(); g(&conf); mu.Unlock(); r.Kick() }
}

// A name changed while huginn does not answer arrives by itself once it does,
// and until then the status says that it has not.
func TestANameChangedWhileHuginnIsAwayArrivesLater(t *testing.T) {
	f := &rowDaemon{}
	r, change := rowRig(t, f, Config{Enabled: true, Name: "one", Scope: "look"})
	f.set(func() { f.away = true })
	change(func(c *Config) { c.Name = "two" })
	waitFor(t, "the status to say why it has not arrived", func() bool { return strings.Contains(r.Status().RowError, "503") })
	if s := r.Status(); s.Row == nil || s.Row.Name != "one" || r.Confirmed(Config{Name: "two", Scope: "look"}) {
		t.Fatalf("called confirmed before it was: %+v", s)
	}
	f.set(func() { f.away = false })
	waitFor(t, "the name to arrive", func() bool { s := r.Status(); return s.Row.Name == "two" && s.RowError == "" })
	if !r.Confirmed(Config{Name: "two", Scope: "look"}) {
		t.Fatal("arrived, and not confirmed")
	}
}

// Settings sends a change per keystroke: the last one arrives, not each.
func TestAPathTypedLetterByLetterIsNotAnEnrolmentEach(t *testing.T) {
	f := &rowDaemon{}
	r, change := rowRig(t, f, Config{Enabled: true, Name: "one", Scope: "work"})
	const path = "/srv/projects/a-long-folder-name"
	for i := 1; i <= len(path); i++ {
		change(func(c *Config) { c.Root = path[:i] })
		time.Sleep(2 * time.Millisecond)
	}
	waitFor(t, "the whole path to arrive", func() bool { s := r.Status(); return s.Row != nil && s.Row.Root == path })
	f.mu.Lock()
	defer f.mu.Unlock()
	if len(f.names) > 4 {
		t.Fatalf("%d letters enrolled %d times", len(path), len(f.names))
	}
}

// A root an earlier version stored as it was typed (".") is refused with what
// to do: it meant the core's own folder, the whole home.
func TestARootThatIsNoWholePathStartsNothing(t *testing.T) {
	f := &rowDaemon{job: "act"}
	rowRig(t, f, Config{Enabled: true, Name: "one", Scope: "work", Root: ".", Claude: "/bin/true"})
	waitFor(t, "the job to end", func() bool { f.mu.Lock(); defer f.mu.Unlock(); return f.done != nil })
	if !strings.Contains(f.done.Error, "not a whole path") || !strings.Contains(f.done.Error, "--root") {
		t.Fatalf("ended with %q", f.done.Error)
	}
}
