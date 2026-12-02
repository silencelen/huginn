//go:build linux && !android

package tray

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"fyne.io/systray"

	"github.com/silencelen/huginn/core/internal/ipc"
	"github.com/silencelen/huginn/core/internal/traystate"
)

const (
	shareA = "0b8f4c1e-2d3a-4b5c-8d9e-0f1a2b3c4d5e"
	shareB = "1c9a5d2f-3e4b-4c6d-9e0f-1a2b3c4d5e6f"
	shareC = "2d0b6e3a-4f5c-4d7e-8f1a-2b3c4d5e6f70"
)

type stopCore struct {
	mu    sync.Mutex
	stops []string // the id of every stop the tray asked for
	auth  []string // any Authorization header a tray request carried
}

func (s *stopCore) got() ([]string, []string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return append([]string(nil), s.stops...), append([]string(nil), s.auth...)
}

// fakeStopCore answers POST /core/shares/stop on a scratch socket the way
// `core run` does, and records what the tray sent.
func fakeStopCore(t *testing.T) (string, *stopCore) {
	t.Helper()
	c := &stopCore{}
	s := ipc.New(filepath.Join(t.TempDir(), "run", "core.sock"), quiet)
	s.Mux.HandleFunc("POST /core/shares/stop", func(w http.ResponseWriter, r *http.Request) {
		var in struct {
			ID string `json:"id"`
		}
		json.NewDecoder(r.Body).Decode(&in)
		c.mu.Lock()
		c.stops = append(c.stops, in.ID)
		if a := r.Header.Get("Authorization"); a != "" {
			c.auth = append(c.auth, a)
		}
		c.mu.Unlock()
		ipc.WriteJSON(w, 200, map[string]any{"share": map[string]string{"state": "ended"}})
	})
	if err := s.Listen(); err != nil {
		t.Fatal(err)
	}
	go s.Serve()
	t.Cleanup(func() { s.Shutdown(context.Background()) })
	return s.Path, c
}

// shareRowRig is a tray role with its menu's rows, no session bus (systray
// with no connection only keeps the layout), and a fake core.
func shareRowRig(t *testing.T) (*role, *stopCore) {
	t.Helper()
	sock, core := fakeStopCore(t)
	r := &role{o: Options{Socket: sock, Logger: quiet}, openURL: func(string) {}, notifier: &recNotifier{}}
	r.working = systray.AddMenuItem("", "")
	r.keep = systray.AddMenuItemCheckbox("", "", true)
	r.quitApp = systray.AddMenuItem("", "")
	r.addShareRows()
	return r, core
}

func rows(r *role) (titles []string, shown []bool) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for i, it := range r.shareRows {
		titles = append(titles, menuTitle(it))
		shown = append(shown, r.shareID[i] != "")
	}
	return
}

func summary(ids ...string) traystate.Summary {
	s := traystate.Summary{State: traystate.Idle, Tooltip: "x", Connected: true}
	for _, id := range ids {
		s.Shares = append(s.Shares, traystate.ShareRow{ID: id, Session: "s-" + id[:4]})
	}
	return s
}

// K2: a row is bound to the share it was drawn with. When the list changes,
// a share keeps its row and a click on a row whose share ended stops nothing,
// never the share that moved up the list.
func TestStopRowIsBoundToItsShareNotItsPlace(t *testing.T) {
	r, core := shareRowRig(t)
	r.show(summary(shareA, shareB))
	r.mu.Lock()
	rowA, rowB := -1, -1
	for i, id := range r.shareID {
		switch id {
		case shareA:
			rowA = i
		case shareB:
			rowB = i
		}
	}
	r.mu.Unlock()
	if rowA < 0 || rowB < 0 {
		t.Fatalf("rows not drawn: %v", r.shareID)
	}
	r.show(summary(shareB)) // A ended
	r.shareClicked(rowA)    // a click that was meant for A lands late
	if stops, _ := core.got(); len(stops) != 0 {
		t.Fatalf("a click on A's row after A ended stopped %v", stops)
	}
	r.show(summary(shareB, shareC)) // a new share must not take the row A just left
	r.mu.Lock()
	tookA := r.shareID[rowA] == shareC
	r.mu.Unlock()
	if tookA {
		t.Fatal("a new share took the row that was let go a moment ago")
	}
	r.shareClicked(rowA)
	r.shareClicked(rowB)
	stops, auth := core.got()
	if len(stops) != 1 || stops[0] != shareB {
		t.Fatalf("stops %v, want exactly [%s]", stops, shareB)
	}
	if len(auth) != 0 {
		t.Fatalf("the tray sent a token: %v", auth)
	}
	// One Stop is one request: clicked again before the list says it ended.
	r.shareClicked(rowB)
	if stops, _ := core.got(); len(stops) != 1 {
		t.Fatalf("a second click sent another stop: %v", stops)
	}
}

// K5: the pool holds its cap; a hidden row keeps no session name. A row
// whose share ended reads so, disabled, for the 5 s hold, then is hidden.
func TestHiddenStopRowKeepsNoName(t *testing.T) {
	r, _, clk := clockRig(t)
	if len(r.shareRows) != traystate.ShareCap {
		t.Fatalf("%d rows, want %d", len(r.shareRows), traystate.ShareCap)
	}
	r.show(summary(shareA, shareB, shareC, "3e1c7f4b-5a6d-4e8f-9a2b-3c4d5e6f7081"))
	_, shown := rows(r)
	n := 0
	for _, s := range shown {
		if s {
			n++
		}
	}
	if n != traystate.ShareCap {
		t.Fatalf("%d rows shown, want the cap %d", n, traystate.ShareCap)
	}
	r.show(summary())
	titles, shown := rows(r)
	for i := range titles {
		if shown[i] {
			t.Fatalf("row %d still bound", i)
		}
		if !strings.HasPrefix(titles[i], "Sharing with s-") || !strings.HasSuffix(titles[i], " ended") || !disabled(r, i) {
			t.Fatalf("row %d during its hold: %q (disabled %v)", i, titles[i], disabled(r, i))
		}
	}
	clk.advance(shareHold)
	titles, _ = rows(r)
	for i := range titles {
		if titles[i] != "" {
			t.Fatalf("a hidden row kept %q", titles[i])
		}
	}
}

// menuTitle is what systray holds as the item's title (MenuItem[<id>, "<title>"]).
func menuTitle(it *systray.MenuItem) string {
	s := it.String()
	i := strings.Index(s, ", ")
	if i < 0 {
		return s
	}
	t, err := strconv.Unquote(strings.TrimSuffix(s[i+2:], "]"))
	if err != nil {
		return s
	}
	return t
}

// The "Stop sharing" row's words.
func TestStopRowTitle(t *testing.T) {
	r, _ := shareRowRig(t)
	r.show(summary(shareA))
	for i, it := range r.shareRows {
		if r.shareID[i] == shareA {
			if got := menuTitle(it); got != "Stop sharing with s-0b8f" {
				t.Fatalf("title %q", got)
			}
			return
		}
	}
	t.Fatal("no row for the share")
}

type recNotifier struct {
	mu        sync.Mutex
	posted    []string
	withdrawn []string
	down      bool // no notification server: every Post fails
}

func (n *recNotifier) Post(t traystate.Notice) error {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.down {
		return errors.New("no notification server")
	}
	n.posted = append(n.posted, t.Key)
	return nil
}

func (n *recNotifier) Withdraw(key string) error {
	n.mu.Lock()
	defer n.mu.Unlock()
	n.withdrawn = append(n.withdrawn, key)
	return nil
}

func (n *recNotifier) CanDeliver() bool { return true }

func (n *recNotifier) got() (posted, withdrawn []string) {
	n.mu.Lock()
	defer n.mu.Unlock()
	return append([]string(nil), n.posted...), append([]string(nil), n.withdrawn...)
}

func notice(r *role, n traystate.Notice) {
	b, _ := json.Marshal(n)
	r.handle(traystate.EventNotice, b)
}

func ask(id string) traystate.Notice {
	return traystate.Notice{Action: "post", Key: traystate.ShareKeyPrefix + id, Title: "s asks to see your screen", Urgent: true, Expire: 120}
}

// L3: the tray losing the core (a core restart, the tray's own reconnect)
// takes no request notice down: the core keeps its offers, and withdraws
// each when a digest says it is no longer offered; or it expires. A core
// that asks again for a notice still up gets no second post (no second
// sound). Other notices are not held back.
func TestShareRequestNoticeStaysUpWhenTheTrayLosesTheCore(t *testing.T) {
	r, _, _ := clockRig(t)
	n := r.notifier.(*recNotifier)
	notice(r, ask(shareA))
	notice(r, traystate.Notice{Action: "post", Key: "sess:main", Title: "main needs you", Urgent: true})
	r.lostCore()
	notice(r, ask(shareA)) // a core that restarted asks again
	notice(r, traystate.Notice{Action: "post", Key: "sess:main", Title: "main needs you", Urgent: true})
	posted, withdrawn := n.got()
	if len(withdrawn) != 0 {
		t.Fatalf("losing the core took %v down", withdrawn)
	}
	if want := []string{"share:" + shareA, "sess:main", "sess:main"}; strings.Join(posted, " ") != strings.Join(want, " ") {
		t.Fatalf("posted %v, want %v", posted, want)
	}
	notice(r, traystate.Notice{Action: "withdraw", Key: "share:" + shareA})
	notice(r, ask(shareA)) // withdrawn, so a new post is a new notice
	if posted, _ := n.got(); len(posted) != 4 {
		t.Fatalf("posted %v", posted)
	}
}

// L3: the tray's exit (Hide this icon, the app's switch, an update's
// handover) withdraws every share notice it has up, and nothing else: no
// later tray knows their ids.
func TestTrayExitWithdrawsItsShareNotices(t *testing.T) {
	r, _, _ := clockRig(t)
	n := r.notifier.(*recNotifier)
	notice(r, ask(shareB))
	notice(r, ask(shareA))
	notice(r, ask(shareC))
	notice(r, traystate.Notice{Action: "post", Key: "sess:main", Title: "t"})
	notice(r, traystate.Notice{Action: "withdraw", Key: "share:" + shareC})
	r.exit()
	_, withdrawn := n.got()
	if want := "share:" + shareC + " share:" + shareA + " share:" + shareB; strings.Join(withdrawn, " ") != want {
		t.Fatalf("withdrawn %v, want %s", withdrawn, want)
	}
	r.exit()
	if _, again := n.got(); len(again) != 3 {
		t.Fatalf("a second exit withdrew again: %v", again)
	}
}

// L3: a share notice comes down at its expiry (120 s) from the tray itself,
// for a notification server that keeps a critical notice past its
// expire_timeout. An expiry scheduled for an earlier post of the same key
// takes down nothing that was posted after it.
func TestShareNoticeExpiresInTheTray(t *testing.T) {
	r, _, clk := clockRig(t)
	n := r.notifier.(*recNotifier)
	notice(r, ask(shareA))
	clk.advance(119 * time.Second)
	if _, w := n.got(); len(w) != 0 {
		t.Fatalf("withdrawn before its time: %v", w)
	}
	clk.advance(time.Second)
	if _, w := n.got(); len(w) != 1 || w[0] != "share:"+shareA {
		t.Fatalf("not withdrawn at 120 s: %v", w)
	}
	notice(r, ask(shareA)) // gone, so posted again
	if p, _ := n.got(); len(p) != 2 {
		t.Fatalf("posted %v", p)
	}

	r, _, clk = clockRig(t)
	n = r.notifier.(*recNotifier)
	notice(r, ask(shareB))
	clk.advance(10 * time.Second)
	notice(r, traystate.Notice{Action: "withdraw", Key: "share:" + shareB})
	clk.advance(10 * time.Second)
	notice(r, ask(shareB)) // offered again, a new notice
	clk.advance(100 * time.Second)
	if _, w := n.got(); len(w) != 1 {
		t.Fatalf("the first post's expiry took the second one down: %v", w)
	}
	clk.advance(20 * time.Second)
	if _, w := n.got(); len(w) != 2 {
		t.Fatalf("the second post did not expire: %v", w)
	}
}

// A share notice the OS refused is not up: the same post coming again (a
// core that restarted) is tried again, not skipped as a duplicate.
func TestShareNoticeThatFailedIsPostedAgain(t *testing.T) {
	r, _, _ := clockRig(t)
	n := r.notifier.(*recNotifier)
	n.down = true
	notice(r, ask(shareA))
	n.down = false
	notice(r, ask(shareA))
	if posted, _ := n.got(); len(posted) != 1 {
		t.Fatalf("posted %v, want the second try", posted)
	}
}
