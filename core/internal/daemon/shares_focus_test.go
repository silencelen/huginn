package daemon

import (
	"net/http"
	"net/http/httptest"
	"sync"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/ipc"
)

// fakeClock is the watcher's clock and timer in a test: time moves only when
// the test says, and what the watcher scheduled runs when its time comes.
type fakeClock struct {
	mu  sync.Mutex
	t   time.Time
	due []struct {
		at time.Time
		f  func()
	}
}

func (c *fakeClock) now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.t
}

func (c *fakeClock) after(d time.Duration, f func()) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.due = append(c.due, struct {
		at time.Time
		f  func()
	}{c.t.Add(d), f})
}

func (c *fakeClock) advance(d time.Duration) {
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

// presenceRig is a core with its routes, one /core/events subscriber, the
// desktop app's presence report (POST /core/presence, as the app sends it)
// and the watcher's clock in the test's hands.
func presenceRig(t *testing.T) (d *Daemon, ev *sse, presence func(focused string), clk *fakeClock) {
	t.Helper()
	clk = &fakeClock{t: time.Unix(1_700_000_000, 0)}
	d = &Daemon{hub: ipc.NewHub()}
	d.watch = &watcher{d: d, now: clk.now, after: clk.after}
	d.watch.keepTray.Store(1)
	mux := http.NewServeMux()
	d.routes(mux)
	srv := httptest.NewServer(mux)
	t.Cleanup(srv.Close)
	presence = func(focused string) {
		t.Helper()
		if c := post(t, srv, "/core/presence", `{"focused":`+jsonString(focused)+`}`); c != 200 {
			t.Fatalf("presence %q: %d", focused, c)
		}
	}
	return d, subscribe(t, srv, ""), presence, clk
}

const offeredA = `{"sessions":{"main":"running"},"shares":[` +
	`{"id":"0b8f4c1e-2d3a-4b5c-8d9e-0f1a2b3c4d5e","session":"main","kind":"watch","reason":"x","state":"offered","client":null}]}`

// "app" is the window in front and visible with nothing selected: its card is
// on screen, so a request is held like under a chat or a session. The window
// going ("") posts it, once.
func TestPresenceAppHoldsAShareRequest(t *testing.T) {
	d, ev, presence, _ := presenceRig(t)
	presence("app")
	if n := noticesOf(t, d, ev, offeredA); len(n) != 0 {
		t.Fatalf("posted over the app's own card: %+v", n)
	}
	presence("sess:main")
	presence("app")
	if n := ev.notices(); len(n) != 0 {
		t.Fatalf("posted while the app is still in front: %+v", n)
	}
	presence("")
	if n := ev.notices(); len(n) != 1 || n[0].Action != "post" || n[0].Key != "share:"+shareA {
		t.Fatalf("the window went and the request still waits: %+v", n)
	}
	if n := noticesOf(t, d, ev, offeredA); len(n) != 0 {
		t.Fatalf("posted twice: %+v", n)
	}
}

// A window that stops reporting (hung, or gone without a word) is not in
// front any more once its report is focusTTL old: a request held for it goes
// out then, on its own, without waiting for appd's next digest (an idle watch
// sends none for a long time). Once only.
func TestPresenceGoingStalePostsTheHeldRequest(t *testing.T) {
	d, ev, presence, clk := presenceRig(t)
	presence("app")
	if n := noticesOf(t, d, ev, offeredA); len(n) != 0 {
		t.Fatalf("posted over the app's own card: %+v", n)
	}
	clk.advance(focusTTL - time.Second)
	if n := ev.notices(); len(n) != 0 {
		t.Fatalf("posted while the report is fresh: %+v", n)
	}
	clk.advance(2 * time.Second)
	if n := ev.notices(); len(n) != 1 || n[0].Action != "post" || n[0].Key != "share:"+shareA {
		t.Fatalf("the report went stale and the request still waits, unposted: %+v", n)
	}
	if n := noticesOf(t, d, ev, offeredA); len(n) != 0 {
		t.Fatalf("posted twice: %+v", n)
	}
}

// Every fresh report (the app repeats it while visible) keeps the request
// held for another focusTTL; the clock runs from the newest one. A report of
// a chat or a session goes stale the same way.
func TestFreshPresenceKeepsHolding(t *testing.T) {
	for _, focused := range []string{"app", "chat:c1", "sess:main"} {
		d, ev, presence, clk := presenceRig(t)
		presence(focused)
		noticesOf(t, d, ev, offeredA)
		clk.advance(40 * time.Second)
		presence(focused)
		clk.advance(10 * time.Second) // the first report is 50 s old, the newest 10 s
		if n := ev.notices(); len(n) != 0 {
			t.Fatalf("%s: posted while a fresh report holds it: %+v", focused, n)
		}
		clk.advance(36 * time.Second)
		if n := ev.notices(); len(n) != 1 || n[0].Action != "post" {
			t.Fatalf("%s: the newest report went stale and nothing was posted: %+v", focused, n)
		}
	}
}

// A request answered while it was held asks nothing when the report goes
// stale; nor does one nobody can vouch for (the stream is down): the next
// digest that still offers it does.
func TestStalePresencePostsOnlyWhatIsStillOffered(t *testing.T) {
	d, ev, presence, clk := presenceRig(t)
	presence("app")
	noticesOf(t, d, ev, offeredA)
	if n := noticesOf(t, d, ev, `{"shares":[]}`); len(n) != 0 {
		t.Fatalf("a request never posted was withdrawn: %+v", n)
	}
	clk.advance(focusTTL + time.Second)
	if n := ev.notices(); len(n) != 0 {
		t.Fatalf("an answered request was posted: %+v", n)
	}

	d, ev, presence, clk = presenceRig(t)
	presence("app")
	noticesOf(t, d, ev, offeredA)
	d.watch.streamEnded()
	clk.advance(focusTTL + time.Second)
	if n := ev.notices(); len(n) != 0 {
		t.Fatalf("posted from a digest nobody can vouch for: %+v", n)
	}
	if n := noticesOf(t, d, ev, offeredA); len(n) != 1 || n[0].Action != "post" {
		t.Fatalf("the next digest did not post it: %+v", n)
	}
}

// "app" names no session and no chat: the "needs you" and "finished" rules
// do not change for it, a session called "app" included.
func TestPresenceAppSilencesNoSession(t *testing.T) {
	d, ev, presence, _ := presenceRig(t)
	d.watch.digest(digestOf(t, `{"sessions":{"app":"running","main":"running"}}`))
	presence("app")
	n := noticesOf(t, d, ev, `{"sessions":{"app":"attention","main":"attention"}}`)
	if len(n) != 2 || n[0].Key != "sess:app" || n[1].Key != "sess:main" {
		t.Fatalf("with the app in front and nothing selected: %+v", n)
	}
	for _, x := range n {
		if x.Action != "post" {
			t.Fatalf("%+v", n)
		}
	}
	if got := d.watch.focus(); got != "app" {
		t.Fatalf("focus %q", got)
	}
}
