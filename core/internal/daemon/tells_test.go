package daemon

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/ipc"
	"github.com/silencelen/huginn/core/internal/lock"
	"github.com/silencelen/huginn/core/internal/notify"
	"github.com/silencelen/huginn/core/internal/traystate"
)

// tellsRig is watchRig with a clock that only goes when it is told to: pass
// lets d go by and runs what was due then.
func tellsRig(t *testing.T) (d *Daemon, ev *sse, pass func(time.Duration)) {
	t.Helper()
	d, ev = watchRig(t)
	d.watch.senders.Store(1)
	type due struct {
		at time.Time
		f  func()
	}
	now, dues := time.Unix(1_800_000_000, 0), []due{}
	d.watch.now = func() time.Time { return now }
	d.watch.after = func(in time.Duration, f func()) { dues = append(dues, due{now.Add(in), f}) }
	pass = func(by time.Duration) {
		now = now.Add(by)
		var rest []due
		for _, x := range dues {
			if x.at.After(now) {
				rest = append(rest, x)
			} else {
				x.f()
			}
		}
		dues = rest
	}
	return d, ev, pass
}

const (
	bothRun   = `{"sessions":{"x":"running","y":"running"}}`
	xAsks     = `{"sessions":{"x":"attention","y":"running"}}`
	bothAsk   = `{"sessions":{"x":"attention","y":"attention"}}`
	xAnswered = `{"sessions":{"x":"running","y":"attention"}}`
)

func said(n []traystate.Notice) string {
	var out []string
	for _, x := range n {
		out = append(out, x.Action+" "+x.Key)
	}
	return strings.Join(out, ", ")
}

// While the desktop app says it puts notices up itself, the core posts none,
// and still takes down what was up before.
func TestTheAppTellsInsteadOfTheTray(t *testing.T) {
	d, ev, _ := tellsRig(t)
	if n := said(noticesOf(t, d, ev, bothRun, xAsks)); n != "post sess:x" {
		t.Fatalf("before: %q", n)
	}
	d.watch.setTells(true, false)
	if n := said(noticesOf(t, d, ev, bothAsk)); n != "" {
		t.Fatalf("both spoke: %q", n)
	}
	if n := said(noticesOf(t, d, ev, xAnswered)); n != "withdraw sess:x" {
		t.Fatalf("what was up stayed: %q", n)
	}
	// Its own word that it does not any more: it says the rest itself.
	d.watch.setTells(false, false)
	if n := said(ev.notices()); n != "" {
		t.Fatalf("said twice: %q", n)
	}
	if n := said(noticesOf(t, d, ev, bothRun, xAsks)); n != "withdraw sess:y, post sess:x" {
		t.Fatalf("after: %q", n)
	}
}

// An app that hung, or went without a word, may not have come to what it was
// left to say, and what it had on the screen is gone: what is still so is
// posted then, once, and in one notice. News is not, nor what was over
// meanwhile.
func TestWhatTheAppWasLeftToTellIsNotLost(t *testing.T) {
	news := `{"sessions":{"x":"attention","y":"attention"},"downgraded":[{"session":"z","to":"opus"}]}`
	for _, gone := range []string{"hung", "went"} {
		d, ev, pass := tellsRig(t)
		noticesOf(t, d, ev, bothRun)
		d.watch.setTells(true, false)
		noticesOf(t, d, ev, xAsks)
		for i := 0; i < 6; i++ { // it repeats its word, for two minutes
			pass(20 * time.Second)
			d.watch.setTells(true, false)
		}
		if n := said(noticesOf(t, d, ev, news, `{"sessions":{"w":"attention","x":"attention","y":"attention"}}`, bothAsk)); n != "" && n != "withdraw sess:w" {
			t.Fatalf("%s: both spoke: %q", gone, n)
		}
		if gone == "hung" {
			pass(focusTTL - time.Second)
			if n := said(ev.notices()); n != "" {
				t.Fatalf("too soon: %q", n)
			}
			pass(2 * time.Second)
		} else {
			d.watch.tellsLost(0)
		}
		n := ev.notices()
		if said(n) != "post waiting" {
			t.Fatalf("%s: %q", gone, said(n))
		}
		if n[0].Title != "2 are waiting for you" || n[0].Body != "x, y" || !n[0].Urgent || n[0].URL != "huginn://open?view=sessions&id=%3Alist" {
			t.Fatalf("%s: %+v", gone, n[0])
		}
		pass(time.Hour)
		if n := said(ev.notices()); n != "" {
			t.Fatalf("%s: said twice: %q", gone, n)
		}
		// It goes with the last of them, and whoever asks after that is told of as ever.
		if n := said(noticesOf(t, d, ev, xAnswered)); n != "withdraw sess:x" {
			t.Fatalf("%s: one of them: %q", gone, n)
		}
		if n := said(noticesOf(t, d, ev, bothRun, xAsks)); n != "withdraw waiting, withdraw sess:y, post sess:x" {
			t.Fatalf("%s: the core does not speak again: %q", gone, n)
		}
	}
}

// However long somebody has been waiting: the app told of that, or was asked to
// do so later, and now it is gone.
func TestWhoeverWaitsForLongIsNotForgottenWhenTheAppGoes(t *testing.T) {
	d, ev, pass := tellsRig(t)
	noticesOf(t, d, ev, bothRun)
	d.watch.setTells(true, false)
	noticesOf(t, d, ev, xAsks)
	for i := 0; i < 30; i++ { // ten minutes
		pass(20 * time.Second)
		d.watch.setTells(true, false)
	}
	d.watch.tellsLost(0)
	if n := said(ev.notices()); n != "post sess:x" {
		t.Fatalf("one: %q", n)
	}
	// The app comes and goes once more, with somebody else.
	d.watch.setTells(true, false)
	noticesOf(t, d, ev, bothAsk)
	d.watch.tellsLost(0)
	if n := said(ev.notices()); n != "post sess:y" {
		t.Fatalf("the other: %q", n)
	}
}

// Of one notice for several, those who are still in it are in the next one too.
func TestTheNoticeForSeveralGrows(t *testing.T) {
	d, ev, _ := tellsRig(t)
	noticesOf(t, d, ev, `{"sessions":{"x":"running","y":"running","z":"running"}}`)
	d.watch.setTells(true, false)
	noticesOf(t, d, ev, `{"sessions":{"x":"attention","y":"attention","z":"running"}}`)
	d.watch.tellsLost(0)
	ev.notices()
	d.watch.setTells(true, false)
	noticesOf(t, d, ev, `{"sessions":{"x":"running","y":"attention","z":"running"}}`, `{"sessions":{"x":"running","y":"attention","z":"attention"}}`)
	d.watch.tellsLost(0)
	n := ev.notices()
	if said(n) != "post waiting" || n[0].Body != "y, z" {
		t.Fatalf("%+v", n)
	}
	d.watch.stopped(true)
	if n := said(ev.notices()); n != "withdraw waiting" {
		t.Fatalf("left: %q", n)
	}
}

// A request to see the screen has an end: it is told of by itself, for what is
// left of its two minutes, and not at all when they are over.
func TestARequestLeftToTheAppKeepsItsEnd(t *testing.T) {
	asks := `{"sessions":{"x":"attention"},"shares":[` + shareJSON(shareA, "site", "offered", "to see the page") + `]}`
	for _, c := range []struct {
		after time.Duration
		want  string
		life  int
	}{{30 * time.Second, "post share:" + shareA + ", post sess:x", 90}, {3 * time.Minute, "post sess:x", 0}} {
		d, ev, pass := tellsRig(t)
		noticesOf(t, d, ev, `{"sessions":{"x":"running"}}`)
		d.watch.setTells(true, false)
		noticesOf(t, d, ev, asks)
		pass(c.after)
		d.watch.tellsLost(0)
		n := ev.notices()
		if said(n) != c.want || c.life > 0 && n[0].Expire != c.life {
			t.Fatalf("%s: %+v", c.after, n)
		}
	}
}

// Whoever waits is told of when the app goes, whatever came in between: also
// where this core has no note that it was left to the app.
func TestWhoeverWaitsIsToldOfWhateverCameBetween(t *testing.T) {
	for what, does := range map[string]func(d *Daemon, ev *sse, pass func(time.Duration)){
		"the setting was off for a moment": func(d *Daemon, ev *sse, pass func(time.Duration)) {
			noticesOf(t, d, ev, bothRun)
			d.watch.setTells(true, false)
			noticesOf(t, d, ev, xAsks)
			d.watch.setTells(false, false)
			pass(5 * time.Second)
			d.watch.setTells(true, false)
		},
		"this core began while the app told of it": func(d *Daemon, ev *sse, pass func(time.Duration)) {
			d.watch.setTells(true, false)
			noticesOf(t, d, ev, xAsks)
		},
	} {
		d, ev, pass := tellsRig(t)
		does(d, ev, pass)
		pass(20 * time.Second)
		d.watch.setTells(true, false)
		if n := said(ev.notices()); n != "" {
			t.Fatalf("%s: both spoke: %q", what, n)
		}
		d.watch.tellsLost(0)
		if n := said(ev.notices()); n != "post sess:x" {
			t.Fatalf("%s: %q", what, n)
		}
		// Once: it is up now, and the app that comes back and goes again changes nothing about that.
		d.watch.setTells(true, false)
		d.watch.tellsLost(0)
		if n := said(ev.notices()); n != "" {
			t.Fatalf("%s: said twice: %q", what, n)
		}
	}
	// Who is on the screen of the app needs no notice, and what the core has put up itself is up.
	d, ev, _ := tellsRig(t)
	noticesOf(t, d, ev, bothRun, xAsks)
	d.watch.setTells(true, false)
	noticesOf(t, d, ev, bothAsk)
	d.watch.setFocus("sess:y")
	delete(d.watch.left, "sess:y")
	d.watch.tellsLost(0)
	if n := said(ev.notices()); n != "" {
		t.Fatalf("on the screen, and up: %q", n)
	}
}

// The app that would say it and finds that it cannot: what it was left to say
// is said here at once, unlike what it leaves by its own choice.
func TestTheAppThatCannotTellAnyMoreHandsBackWhatWaits(t *testing.T) {
	d, ev, _ := tellsRig(t)
	noticesOf(t, d, ev, bothRun)
	d.watch.setTells(true, false)
	noticesOf(t, d, ev, bothAsk)
	d.watch.setTells(false, true)
	n := ev.notices()
	if said(n) != "post waiting" || n[0].Body != "x, y" {
		t.Fatalf("%+v", n)
	}
	d.watch.setTells(false, true)
	if n := said(ev.notices()); n != "" {
		t.Fatalf("said twice: %q", n)
	}
	if n := said(noticesOf(t, d, ev, bothRun, xAsks)); !strings.HasSuffix(n, "post sess:x") {
		t.Fatalf("the core does not speak again: %q", n)
	}
}

// The one notice for several stays up while the core is replaced, as an update
// does it. The next core has not put it up, and takes it down once nobody waits.
func TestTheNextCoreTakesDownTheNoticeForSeveral(t *testing.T) {
	d, ev, _ := tellsRig(t)
	noticesOf(t, d, ev, bothRun)
	d.watch.setTells(true, false)
	noticesOf(t, d, ev, bothAsk)
	d.watch.tellsLost(0)
	ev.notices()
	d.watch.stopped(false)
	if n := said(ev.notices()); n != "" {
		t.Fatalf("at the stop: %q", n)
	}
	next, ew, _ := tellsRig(t)
	next.watch.stray = true // as every core begins
	if n := said(noticesOf(t, next, ew, bothAsk, xAnswered)); strings.Contains(n, "waiting") {
		t.Fatalf("one of them waits still: %q", n)
	}
	if n := said(noticesOf(t, next, ew, bothRun, xAsks, bothRun)); strings.Count(n, "withdraw waiting") != 1 {
		t.Fatalf("once nobody waits, and once: %q", n)
	}
	// It leaves that huginn before that: then nobody could say any more when it is over.
	last, el, _ := tellsRig(t)
	last.watch.stray = true
	noticesOf(t, last, el, bothAsk)
	last.watch.stopped(true)
	if n := said(el.notices()); n != "withdraw waiting" {
		t.Fatalf("left: %q", n)
	}
}

// A notice that went to nobody, as no tray was there for it, has told nobody.
func TestANoticeNobodyCouldSeeIsNoneAtAll(t *testing.T) {
	d, ev, _ := tellsRig(t)
	noticesOf(t, d, ev, bothRun)
	d.watch.senders.Store(0)
	noticesOf(t, d, ev, xAsks)
	d.watch.senders.Store(1)
	d.watch.setTells(true, false)
	d.watch.tellsLost(0)
	if n := said(ev.notices()); n != "post sess:x" {
		t.Fatalf("no tray as x asked: %q", n)
	}
	// Nor is there one as the app goes: they are told of once there is.
	d.watch.setTells(true, false)
	noticesOf(t, d, ev, bothAsk)
	d.watch.senders.Store(0)
	d.watch.tellsLost(0)
	noticesOf(t, d, ev, bothAsk)
	d.watch.senders.Store(1)
	if n := said(noticesOf(t, d, ev, bothAsk, bothAsk)); n != "post sess:y" {
		t.Fatalf("no tray as the app went: %q", n)
	}
}

// The stream is away in the moment in which the app goes: whoever waits is told
// of once, with a note of that here or without one.
func TestTheAppGoesWhileTheStreamIsAway(t *testing.T) {
	for _, noted := range []bool{true, false} {
		d, ev, _ := tellsRig(t)
		if noted {
			noticesOf(t, d, ev, bothRun)
		}
		d.watch.setTells(true, false)
		noticesOf(t, d, ev, xAsks)
		d.watch.streamEnded()
		d.watch.tellsLost(0)
		n := append(ev.notices(), noticesOf(t, d, ev, xAsks, xAsks)...)
		if said(n) != "post sess:x" {
			t.Fatalf("noted %v: %q", noted, said(n))
		}
	}
	// Where the app is back by then it tells of that itself.
	d, ev, _ := tellsRig(t)
	d.watch.setTells(true, false)
	noticesOf(t, d, ev, xAsks)
	d.watch.streamEnded()
	d.watch.tellsLost(0)
	d.watch.setTells(true, false)
	if n := said(noticesOf(t, d, ev, xAsks)); n != "" {
		t.Fatalf("both spoke: %q", n)
	}
}

// The huginn that was left has nothing more to say.
func TestNothingIsToldOfAHuginnThatWasLeft(t *testing.T) {
	d, ev, pass := tellsRig(t)
	noticesOf(t, d, ev, bothRun)
	d.watch.setTells(true, false)
	noticesOf(t, d, ev, xAsks)
	d.watch.stopped(true)
	pass(2 * focusTTL)
	if n := said(ev.notices()); n != "" {
		t.Fatalf("%q", n)
	}
}

// Over HTTP: the word is in the presence report, one without it changes
// nothing, the answer repeats it, and it goes with the app's event stream.
func TestTellsOverHTTP(t *testing.T) {
	d := &Daemon{hub: ipc.NewHub(), lock: &lockReader{
		probe:        func(context.Context) lock.Result { return lock.Result{} },
		canGraphical: func(context.Context) (bool, bool) { return true, true },
	}}
	d.watch = &watcher{d: d}
	d.watch.senders.Store(1)
	mux := http.NewServeMux()
	d.routes(mux)
	srv := httptest.NewServer(mux)
	t.Cleanup(srv.Close)
	report := func(body string) (tells, has bool) {
		t.Helper()
		res, err := http.Post(srv.URL+"/core/presence", "application/json", strings.NewReader(body))
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		var out map[string]bool
		if err := json.NewDecoder(res.Body).Decode(&out); err != nil || res.StatusCode != 200 {
			t.Fatalf("%s: %d %v", body, res.StatusCode, err)
		}
		tells, has = out["tells"]
		return tells, has
	}
	app := subscribe(t, srv, "role=gui")
	for _, c := range []struct {
		body string
		want bool
	}{
		{`{"focused":"","closeToTray":true}`, false},
		{`{"focused":"","closeToTray":true,"tells":true}`, true},
		{`{"closeToTray":true}`, true},
		{`{"focused":"sess:x","tells":false}`, false},
		{`{"tells":true}`, true},
	} {
		if got, has := report(c.body); !has || got != c.want {
			t.Fatalf("%s: tells=%v (said: %v), want %v", c.body, got, has, c.want)
		}
	}
	// Where it cannot tell any more, that is another word than where it does not want to.
	d.watch.mu.Lock()
	d.watch.last = notify.Watch{Sessions: map[string]string{"x": notify.StateAttention}}
	d.watch.mu.Unlock()
	for _, c := range []struct {
		body string
		up   bool
	}{{`{"tells":false}`, false}, {`{"tells":false,"lost":true}`, true}} {
		report(`{"focused":"","tells":true}`)
		report(c.body)
		d.watch.mu.Lock()
		up := d.watch.own["sess:x"]
		d.watch.mu.Unlock()
		if up != c.up {
			t.Fatalf("%s: x is told of here: %v", c.body, up)
		}
	}
	report(`{"tells":true}`)
	app.cancel()
	deadline := time.Now().Add(2 * time.Second)
	for d.watch.told() {
		if time.Now().After(deadline) {
			t.Fatal("the app left and the core still leaves the telling to it")
		}
		time.Sleep(10 * time.Millisecond)
	}
}
