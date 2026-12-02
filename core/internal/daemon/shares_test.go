package daemon

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/appd/appdtest"
	"github.com/silencelen/huginn/core/internal/ipc"
	"github.com/silencelen/huginn/core/internal/notify"
	"github.com/silencelen/huginn/core/internal/traystate"
)

const (
	shareA = "0b8f4c1e-2d3a-4b5c-8d9e-0f1a2b3c4d5e"
	shareB = "1c9a5d2f-3e4b-4c6d-9e0f-1a2b3c4d5e6f"
	shareC = "2d0b6e3a-4f5c-4d7e-8f1a-2b3c4d5e6f70"
	shareD = "3e1c7f4b-5a6d-4e8f-9a2b-3c4d5e6f7081"
)

func digestOf(t *testing.T, raw string) notify.Watch {
	t.Helper()
	w, err := notify.ParseWatch([]byte(raw))
	if err != nil {
		t.Fatal(err)
	}
	return w
}

func shareJSON(id, session, state, reason string) string {
	return shareJSONBy(id, session, state, reason, "null")
}

// shareJSONBy is a share bound to client (the digest's {id, kind, name}, or null).
func shareJSONBy(id, session, state, reason, client string) string {
	return `{"id":"` + id + `","session":"` + session + `","requestedAt":1,"kind":"watch","reason":` + jsonString(reason) +
		`,"state":"` + state + `","client":` + client + `,"target":null,"lastFrame":null,"endedAt":null,"endedBy":null}`
}

// clientJSON is a share's client as appd's digest carries it.
func clientJSON(id, kind, name string) string {
	return `{"id":` + jsonString(id) + `,"kind":` + jsonString(kind) + `,"name":` + jsonString(name) + `}`
}

// The desktop app's client id, as it reaches the core in X-Huginn-Client.
const ownDesktop = "desktop-kt-1"

func jsonString(s string) string {
	r := strings.NewReplacer(`\`, `\\`, `"`, `\"`, "\n", `\n`, "\t", `\t`, "\x00", `\u0000`, "\x1b", `\u001b`)
	return `"` + r.Replace(s) + `"`
}

// The digest's live shares become the tray's rows and the start of its
// tooltip; offered and ended ones are not rows; the icon state is untouched.
func TestShareDigestBecomesTrayRows(t *testing.T) {
	own := clientJSON(ownDesktop, "desktop", "Laptop")
	w := digestOf(t, `{"sessions":{"main":"running","docs":"idle"},"shares":[`+
		shareJSONBy(shareA, "main", "live", "", own)+`,`+shareJSON(shareB, "docs", "offered", "")+`,`+
		shareJSONBy(shareC, "ops", "accepted", "", own)+`]}`)
	s := summarizeFor(w, ownDesktop)
	if len(s.Shares) != 2 || s.Shares[0] != (traystate.ShareRow{ID: shareA, Session: "main"}) || s.Shares[1] != (traystate.ShareRow{ID: shareC, Session: "ops"}) {
		t.Fatalf("rows %+v", s.Shares)
	}
	if !strings.HasPrefix(s.Tooltip, "Sharing your screen with main and 1 more") {
		t.Fatalf("tooltip %q", s.Tooltip)
	}
	if s.State != traystate.Working {
		t.Fatalf("a share changed the icon state: %q", s.State)
	}
	one := summarizeFor(digestOf(t, `{"shares":[`+shareJSONBy(shareA, "main", "accepted", "", own)+`]}`), ownDesktop)
	if !strings.HasPrefix(one.Tooltip, "Sharing your screen with main") || strings.Contains(one.Tooltip, "more") || one.State != traystate.Idle {
		t.Fatalf("one share: %+v", one)
	}
	// The menu cap holds, the tooltip still counts them all.
	var many []string
	for i, id := range []string{shareA, shareB, shareC, shareD, "4f2d8a5c-6b7e-4f9a-8b3c-4d5e6f708192"} {
		many = append(many, shareJSONBy(id, "s"+string(rune('a'+i)), "live", "", own))
	}
	m := summarizeFor(digestOf(t, `{"shares":[`+strings.Join(many, ",")+`]}`), ownDesktop)
	if len(m.Shares) != traystate.ShareCap || !strings.HasPrefix(m.Tooltip, "Sharing your screen with sa and 4 more") {
		t.Fatalf("cap: %d rows, %q", len(m.Shares), m.Tooltip)
	}
	if n := len([]rune(m.Tooltip)); n > 127 {
		t.Fatalf("tooltip of %d characters", n)
	}
}

// A hostile session name is never drawn as it came.
func TestShareRowNameIsSanitized(t *testing.T) {
	s := summarizeFor(digestOf(t, `{"shares":[`+shareJSON(shareA, "a\u202Eb\\n<i>", "live", "")+`]}`), "")
	if len(s.Shares) != 1 || strings.ContainsAny(s.Shares[0].Session, "\u202E\n<>") || strings.ContainsAny(s.Tooltip, "\u202E\n<>") {
		t.Fatalf("%+v", s)
	}
}

// An older appd sends no `shares`: the summary is exactly what it was.
func TestOlderDigestChangesNothing(t *testing.T) {
	for _, raw := range []string{
		`{"sessions":{"main":"attention","b":"running"},"chats":{"c":{"running":true}}}`,
		`{"sessions":{"main":"attention","b":"running"},"chats":{"c":{"running":true}},"shares":[]}`,
	} {
		s := summarizeFor(digestOf(t, raw), ownDesktop)
		if s.Tooltip != "Huginn — main needs you" || s.State != traystate.Attention || len(s.Shares) != 0 {
			t.Fatalf("%s: %+v", raw, s)
		}
	}
	d, ev := watchRig(t)
	n := noticesOf(t, d, ev, `{"sessions":{"main":"idle"}}`, `{"sessions":{"main":"idle"}}`)
	if len(n) != 0 {
		t.Fatalf("notices from an older digest: %+v", n)
	}
}

// watchRig is a core with its routes and one plain /core/events subscriber.
func watchRig(t *testing.T) (*Daemon, *sse) {
	t.Helper()
	d := &Daemon{hub: ipc.NewHub()}
	d.watch = &watcher{d: d}
	d.watch.keepTray.Store(1)
	mux := http.NewServeMux()
	d.routes(mux)
	srv := httptest.NewServer(mux)
	t.Cleanup(srv.Close)
	return d, subscribe(t, srv, "")
}

// noticesOf feeds the watcher each digest and returns every notice sent,
// once none has come for a quarter of a second.
func noticesOf(t *testing.T, d *Daemon, ev *sse, digests ...string) []traystate.Notice {
	t.Helper()
	for _, raw := range digests {
		d.watch.digest(digestOf(t, raw))
	}
	return ev.notices()
}

func (s *sse) notices() []traystate.Notice {
	var out []traystate.Notice
	for {
		data := s.next(traystate.EventNotice, 250*time.Millisecond)
		if data == "" {
			return out
		}
		var n traystate.Notice
		json.Unmarshal([]byte(data), &n)
		out = append(out, n)
	}
}

// Offered → one notice, words and key per share; accepted → withdrawn; a
// share first seen accepted asks nothing; a hostile reason is cleaned.
func TestShareRequestNotice(t *testing.T) {
	d, ev := watchRig(t)
	offered := `{"sessions":{"main":"running"},"shares":[` + shareJSON(shareA, "main", "offered", "to read the failing test") + `]}`
	n := noticesOf(t, d, ev, offered, offered)
	if len(n) != 1 {
		t.Fatalf("want one notice, got %+v", n)
	}
	p := n[0]
	if p.Action != "post" || p.Key != "share:"+shareA || p.Title != "main asks to see your screen" ||
		p.Body != "Its reason: to read the failing test" || p.URL != "huginn://open" {
		t.Fatalf("%+v", p)
	}
	n = noticesOf(t, d, ev, `{"sessions":{"main":"running"},"shares":[`+shareJSON(shareA, "main", "accepted", "x")+`]}`)
	if len(n) != 1 || n[0].Action != "withdraw" || n[0].Key != "share:"+shareA {
		t.Fatalf("accepted elsewhere: %+v", n)
	}
	if n = noticesOf(t, d, ev, `{"shares":[`+shareJSON(shareB, "docs", "accepted", "x")+`]}`); len(n) != 0 {
		t.Fatalf("an accepted share asked: %+v", n)
	}

	hostile := "\u202Eevil\u202C \"Accept\" now\n<a href=\"https://example.invalid\">go</a>\x1b[2J" + strings.Repeat("x", 400)
	n = noticesOf(t, d, ev, `{"shares":[`+shareJSON(shareC, "ops", "offered", hostile)+`]}`)
	if len(n) != 1 {
		t.Fatalf("%+v", n)
	}
	b := n[0].Body
	if !strings.HasPrefix(b, "Its reason: ") || strings.ContainsAny(b, "\u202E\u202C\"\n\x1b<>") || len([]rune(b)) > len("Its reason: ")+200 {
		t.Fatalf("reason not sanitized: %q", b)
	}
	if strings.HasPrefix(strings.TrimPrefix(b, "Its reason: "), "ʼ") && strings.HasSuffix(b, "ʼ") {
		t.Fatalf("framed: %q", b)
	}
	if n = noticesOf(t, d, ev, `{"shares":[`+shareJSON(shareC, "ops", "offered", hostile)+`,`+shareJSON(shareD, "ops2", "offered", "\u200B\u202E")+`]}`); len(n) != 1 || n[0].Body != "Its reason: (none given)" {
		t.Fatalf("empty reason: %+v", n)
	}
}

// With the Huginn window in front its card is on screen: no notice (the
// "needs you" rule for a visible window).
func TestShareRequestNotPostedOverTheApp(t *testing.T) {
	d, ev := watchRig(t)
	d.watch.setFocus("chat:c1")
	if n := noticesOf(t, d, ev, `{"shares":[`+shareJSON(shareA, "main", "offered", "x")+`]}`); len(n) != 0 {
		t.Fatalf("%+v", n)
	}
}

// A window in front is not a card the person saw: when the window loses
// focus while the request is still offered, the notice goes out then, once.
// Moving around inside the app posts nothing. While the stream is down nobody
// can say the request still waits, so the window going posts nothing then;
// the next digest that still offers it does.
func TestShareRequestPostedWhenTheWindowGoes(t *testing.T) {
	offered := `{"shares":[` + shareJSON(shareA, "main", "offered", "x") + `]}`
	d, ev := watchRig(t)
	d.watch.setFocus("chat:c1")
	if n := noticesOf(t, d, ev, offered); len(n) != 0 {
		t.Fatalf("posted over the app's own card: %+v", n)
	}
	d.watch.setFocus("sess:main")
	if n := ev.notices(); len(n) != 0 {
		t.Fatalf("posted while the app is still in front: %+v", n)
	}
	d.watch.setFocus("")
	if n := ev.notices(); len(n) != 1 || n[0].Action != "post" || n[0].Key != "share:"+shareA || n[0].Title != "main asks to see your screen" {
		t.Fatalf("the window went and the request still waits: %+v", n)
	}
	d.watch.setFocus("chat:c1")
	d.watch.setFocus("")
	if n := noticesOf(t, d, ev, offered); len(n) != 0 {
		t.Fatalf("posted twice: %+v", n)
	}

	d, ev = watchRig(t)
	d.watch.setFocus("chat:c1")
	noticesOf(t, d, ev, offered)
	d.watch.streamEnded()
	d.watch.setFocus("")
	if n := ev.notices(); len(n) != 0 {
		t.Fatalf("posted from a digest nobody can vouch for: %+v", n)
	}
	if n := noticesOf(t, d, ev, offered); len(n) != 1 || n[0].Action != "post" {
		t.Fatalf("the next digest did not post it: %+v", n)
	}
}

// A stream end (a lock or unlock flips the notify claim, a tray attaches, a
// network blip) is not news. A request notice still up stays up, is not
// posted again when the stream is back (no second sound), and is withdrawn
// only when a digest says the request is no longer offered.
func TestShareRequestKeptAcrossAStreamReconnect(t *testing.T) {
	d, ev := watchRig(t)
	offered := `{"shares":[` + shareJSON(shareA, "main", "offered", "x") + `]}`
	if n := noticesOf(t, d, ev, offered); len(n) != 1 {
		t.Fatalf("%+v", n)
	}
	d.watch.streamEnded()
	if n := ev.notices(); len(n) != 0 {
		t.Fatalf("a stream end took the request notice down: %+v", n)
	}
	if n := noticesOf(t, d, ev, offered); len(n) != 0 {
		t.Fatalf("the request was posted again after a reconnect: %+v", n)
	}
	if n := noticesOf(t, d, ev, `{"shares":[]}`); len(n) != 1 || n[0].Action != "withdraw" || n[0].Key != "share:"+shareA {
		t.Fatalf("not withdrawn when no longer offered: %+v", n)
	}
}

// A request notice expires on its own when the request does (120 s), so one
// that nothing withdraws (a tray that died, a core that lost huginn) does not
// stay up. A withdrawal carries no expiry.
func TestShareRequestNoticeExpiresWithTheRequest(t *testing.T) {
	d, ev := watchRig(t)
	n := noticesOf(t, d, ev, `{"shares":[`+shareJSON(shareA, "main", "offered", "x")+`]}`, `{"shares":[]}`)
	if len(n) != 2 || n[0].Action != "post" || n[0].Expire != 120 || n[1].Action != "withdraw" || n[1].Expire != 0 {
		t.Fatalf("%+v", n)
	}
}

// The tooltip names the device that shares. "Your screen" only for a share
// bound to this desktop app's own client id; any other client by its name,
// cleaned like a session name; while the app's id is not known yet, always by
// name. The rows stay "Stop sharing with <session>": every Stop is the
// person's Stop.
func TestShareTooltipNamesTheDevice(t *testing.T) {
	laptop := clientJSON(ownDesktop, "desktop", "Laptop")
	phone := clientJSON("android-7f3a", "android", "Phone")
	for _, c := range []struct {
		name, shares, own, want string
	}{
		{"this app's share", shareJSONBy(shareA, "main", "live", "", laptop), ownDesktop, "Sharing your screen with main · "},
		{"another client's share", shareJSONBy(shareA, "main", "live", "", phone), ownDesktop, "Phone is sharing its screen with main · "},
		{"the app's id not known yet", shareJSONBy(shareA, "main", "live", "", laptop), "", "Laptop is sharing its screen with main · "},
		{"a client with no name", shareJSONBy(shareA, "main", "live", "", clientJSON("android-7f3a", "android", "")), ownDesktop, "A device is sharing its screen with main · "},
		{"no client", shareJSON(shareA, "main", "live", ""), ownDesktop, "A device is sharing its screen with main · "},
		{"an empty client id is never the app's", shareJSONBy(shareA, "main", "live", "", clientJSON("", "desktop", "Laptop")), "", "Laptop is sharing its screen with main · "},
		// This machine's own share leads, wherever it is in the digest.
		{"two, the first another client's", shareJSONBy(shareA, "main", "live", "", phone) + "," + shareJSONBy(shareB, "docs", "live", "", laptop), ownDesktop, "Sharing your screen with docs and 1 more · "},
		{"two, the app's id not known yet", shareJSONBy(shareA, "main", "live", "", phone) + "," + shareJSONBy(shareB, "docs", "live", "", laptop), "", "Phone is sharing its screen with main and 1 more · "},
		{"two, neither this app's", shareJSONBy(shareA, "main", "live", "", phone) + "," + shareJSONBy(shareB, "docs", "live", "", clientJSON("android-9c1d", "android", "Tablet")), ownDesktop, "Phone is sharing its screen with main and 1 more · "},
		{"this app's share past the menu cap", shareJSONBy(shareA, "main", "live", "", phone) + "," + shareJSONBy(shareB, "docs", "live", "", phone) + "," +
			shareJSONBy(shareC, "ops", "live", "", phone) + "," + shareJSONBy(shareD, "web", "accepted", "", laptop), ownDesktop, "Sharing your screen with web and 3 more · "},
	} {
		s := summarizeFor(digestOf(t, `{"shares":[`+c.shares+`]}`), c.own)
		if !strings.HasPrefix(s.Tooltip, c.want) {
			t.Errorf("%s: tooltip %q, want it to start %q", c.name, s.Tooltip, c.want)
		}
		if len(s.Shares) == 0 || s.Shares[0].Session != "main" {
			t.Errorf("%s: rows %+v", c.name, s.Shares)
		}
	}
	hostile := clientJSON("android-7f3a", "android", "\u202Eevil\n<b>x</b>\u0301\u0302\u0303\u0304 \"Accept\"")
	s := summarizeFor(digestOf(t, `{"shares":[`+shareJSONBy(shareA, "main", "live", "", hostile)+`]}`), ownDesktop)
	if !strings.HasPrefix(s.Tooltip, "evil") || strings.ContainsAny(s.Tooltip, "\u202E\n<>\"\u0303") || !strings.Contains(s.Tooltip, " is sharing its screen with main") {
		t.Fatalf("a hostile client name: %q", s.Tooltip)
	}
	marks := summarizeFor(digestOf(t, `{"shares":[`+shareJSON(shareA, "m\u0301\u0302\u0303\u0304ain", "live", "")+`]}`), "")
	if len(marks.Shares) != 1 || marks.Shares[0].Session != "m\u0301\u0302ain" {
		t.Fatalf("a session name keeps more than two marks on a letter: %+q", marks.Shares)
	}
}

// The core learns the desktop app's client id from the X-Huginn-Client it
// forwards for the app; never its own id, never one appd would refuse.
func TestCoreLearnsTheDesktopAppsClientID(t *testing.T) {
	front, _, d := shareRig(t)
	call := func(id string) {
		t.Helper()
		req, _ := http.NewRequest(http.MethodGet, front.URL+"/appd/v1/status", nil)
		if id != "" {
			req.Header.Set("X-Huginn-Client", id)
		}
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		io.Copy(io.Discard, res.Body)
		res.Body.Close()
	}
	for _, id := range []string{"", "core-install", "two words", strings.Repeat("x", 65), "bad\u202Eid"} {
		call(id)
		if got := d.watch.desktop(); got != "" {
			t.Fatalf("after %q the app's id is %q", id, got)
		}
	}
	call(" " + ownDesktop + " ")
	call("")
	if got := d.watch.desktop(); got != ownDesktop {
		t.Fatalf("the app's id is %q, want %q", got, ownDesktop)
	}
	ev := subscribe(t, front, "")
	d.watch.digest(digestOf(t, `{"shares":[`+shareJSONBy(shareA, "main", "live", "", clientJSON(ownDesktop, "desktop", "Laptop"))+`]}`))
	for {
		data := ev.next(traystate.EventTray, 2*time.Second)
		if data == "" {
			t.Fatal("no summary with the share")
		}
		var s traystate.Summary
		json.Unmarshal([]byte(data), &s)
		if len(s.Shares) == 0 {
			continue
		}
		if !strings.HasPrefix(s.Tooltip, "Sharing your screen with main") {
			t.Fatalf("tooltip %q", s.Tooltip)
		}
		return
	}
}

// learnApp sends one call through the core's /appd proxy as the desktop app
// does, naming itself id.
func learnApp(t *testing.T, front *httptest.Server, id string) {
	t.Helper()
	req, _ := http.NewRequest(http.MethodGet, front.URL+"/appd/v1/status", nil)
	req.Header.Set("X-Huginn-Client", id)
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	io.Copy(io.Discard, res.Body)
	res.Body.Close()
}

// The summary is drawn again when the app's id CHANGES (not on every call
// the app makes), and only from a digest the core can vouch for: while the
// stream is down the tray keeps saying it cannot reach huginn.
func TestLearningTheAppIDRedrawsOnlyOnAChange(t *testing.T) {
	front, _, d := shareRig(t)
	ev := subscribe(t, front, "")
	d.watch.digest(digestOf(t, `{"shares":[`+shareJSONBy(shareA, "main", "live", "", clientJSON(ownDesktop, "desktop", "Laptop"))+`]}`))
	if s := ev.next(traystate.EventTray, 2*time.Second); !strings.Contains(s, "Laptop is sharing its screen with main") {
		t.Fatalf("before the id is known: %s", s)
	}
	learnApp(t, front, ownDesktop)
	if s := ev.next(traystate.EventTray, 2*time.Second); !strings.Contains(s, `"tooltip":"Sharing your screen with main`) {
		t.Fatalf("the id was learned: %s", s)
	}
	learnApp(t, front, ownDesktop)
	if s := ev.next(traystate.EventTray, 300*time.Millisecond); s != "" {
		t.Fatalf("drawn again for the same id: %s", s)
	}
	d.watch.streamEnded()
	if s := ev.next(traystate.EventTray, 2*time.Second); !strings.Contains(s, "not reaching huginn") {
		t.Fatalf("the stream ended: %s", s)
	}
	learnApp(t, front, "desktop-kt-2")
	if s := ev.next(traystate.EventTray, 300*time.Millisecond); s != "" {
		t.Fatalf("drawn from a digest nobody can vouch for: %s", s)
	}
	if got := d.watch.desktop(); got != "desktop-kt-2" {
		t.Fatalf("the app's id is %q", got)
	}
}

type stopAppd struct {
	mu    sync.Mutex
	calls []string // "METHOD path auth client"
}

func (s *stopAppd) seen() []string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return append([]string(nil), s.calls...)
}

// shareRig is a core with a fake appd behind it (proving itself over TLS like
// appd) and its IPC routes in front.
func shareRig(t *testing.T) (*httptest.Server, *stopAppd, *Daemon) {
	t.Helper()
	s := &stopAppd{}
	fake := appdtest.NewServer(t, "core-token", http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		io.Copy(io.Discard, r.Body)
		s.mu.Lock()
		s.calls = append(s.calls, r.Method+" "+r.URL.EscapedPath()+" "+r.Header.Get("Authorization")+" "+r.Header.Get("X-Huginn-Client"))
		s.mu.Unlock()
		w.Header().Set("Content-Type", "application/json")
		w.Write([]byte(`{"share":{"state":"ended","endedBy":"user"}}`))
	}))
	d := &Daemon{hub: ipc.NewHub(), logf: t.Logf, installID: "core-install"}
	d.watch = &watcher{d: d}
	api, err := appd.New(appd.Config{URL: fake.URL, Tokens: appd.StaticToken("core-token"), Headers: d.watch.headers})
	if err != nil {
		t.Fatal(err)
	}
	d.api = api
	mux := http.NewServeMux()
	d.routes(mux)
	front := httptest.NewServer(mux)
	t.Cleanup(front.Close)
	return front, s, d
}

// K1/K2: the tray's Stop reaches appd once, for that id, with the core's own
// token and client id; a request that names no share reaches nothing.
func TestStopRouteReachesAppdOnceForThatID(t *testing.T) {
	front, s, _ := shareRig(t)
	if c := post(t, front, "/core/shares/stop", `{"id":"`+shareA+`"}`); c != 200 {
		t.Fatalf("stop: %d", c)
	}
	want := "POST /v1/shares/" + shareA + "/stop Bearer core-token core-install"
	if got := s.seen(); len(got) != 1 || got[0] != want {
		t.Fatalf("appd saw %q, want exactly %q", got, want)
	}
	for _, bad := range []string{
		`{"id":"../sessions/main"}`, `{"id":"` + shareA + `/../../sessions/main"}`, `{"id":"` + strings.ToUpper(shareA) + `"}`,
		`{"id":""}`, `{}`, `{"id":"` + shareA + `","by":"session"}`, `not json`,
	} {
		if c := post(t, front, "/core/shares/stop", bad); c != 400 {
			t.Fatalf("%s: got %d, want 400", bad, c)
		}
	}
	if got := s.seen(); len(got) != 1 {
		t.Fatalf("a refused stop reached appd: %q", got)
	}
}

// K4: a request notice never accepts or captures anything: deciding and
// sending it makes no call to appd at all.
func TestShareRequestNoticeCallsNothing(t *testing.T) {
	front, s, d := shareRig(t)
	ev := subscribe(t, front, "")
	if n := noticesOf(t, d, ev, `{"shares":[`+shareJSON(shareA, "main", "offered", "x")+`]}`); len(n) != 1 {
		t.Fatalf("%+v", n)
	}
	time.Sleep(100 * time.Millisecond)
	if got := s.seen(); len(got) != 0 {
		t.Fatalf("a notice called appd: %q", got)
	}
}
