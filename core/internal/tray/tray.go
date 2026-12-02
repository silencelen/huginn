//go:build (linux && !android) || windows

// Package tray is the tray role: `huginn core tray`, started at graphical
// login. It draws the icon and menu and posts OS notifications, all decided by
// `huginn core run` and read from its /core/events stream — the role holds no
// token, no appd connection and no rules of its own (docs/design/core.md
// §3.1). Why a separate process: a boot-time Windows task runs in session 0,
// which has no tray and cannot show a toast; and a crash in UI code must not
// take the device runner down.
package tray

import (
	"bufio"
	"bytes"
	"context"
	_ "embed"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"net/url"
	"os"
	"os/signal"
	"path/filepath"
	"runtime"
	"sort"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"fyne.io/systray"

	"github.com/silencelen/huginn/core/internal/install"
	"github.com/silencelen/huginn/core/internal/ipc"
	"github.com/silencelen/huginn/core/internal/proc"
	"github.com/silencelen/huginn/core/internal/traystate"
	"github.com/silencelen/huginn/core/internal/version"
)

//go:embed icons/idle.png
var iconIdle []byte

//go:embed icons/working.png
var iconWorking []byte

//go:embed icons/attention.png
var iconAttention []byte

// Options for Run.
type Options struct {
	Socket string
	Lock   string // one tray per user: a second `core tray` waits briefly, then leaves
	Logger *log.Logger
}

type role struct {
	o        Options
	notifier Notifier
	lock     *os.File
	// openURL is the OS's huginn:// handler (OpenURL), openApp's way when no
	// desktop app is attached; a test records the call instead.
	openURL func(target string)

	mu        sync.Mutex
	open      *systray.MenuItem
	rows      []*systray.MenuItem
	rowTarget []string
	working   *systray.MenuItem
	last      string // icon state shown, to skip redundant SetIcon calls

	// The desktop app's own items, shown while it is attached (owner rule
	// 2026-10-17: one icon, one menu - the app stands its own icon down).
	keep    *systray.MenuItem // "Close to tray"
	quitApp *systray.MenuItem // "Quit Huginn"
	gui     traystate.GUI

	readyDone atomic.Bool // the icon and menu are set up (see watchdog)

	// "Stop sharing with <session>": a fixed pool of rows at the top of the
	// menu, one per live screen share (showShares). Under mu.
	shareRows  []*systray.MenuItem
	shareID    []string             // the share each row is bound to; "" while free
	shareLast  []string             // the share each row last showed, kept once it is free
	shareSess  []string             // the session each row last showed, for "… ended"
	shareShown []bool               // each row is in the menu (it then has a title; a hidden one has none)
	shareFreed []time.Time          // when each row was let go (zero: never used)
	shareLive  []traystate.ShareRow // the newest connected summary's shares
	shareKnown bool                 // the newest summary was a connected one
	shareWait  bool                 // a redraw is due when a row's hold ends
	stopSent   map[string]bool      // shares a Stop went out for, while they are still listed
	// shareNote is the share-request notices up now, by key: when each one
	// expires (zero: it does not).
	shareNote map[string]time.Time

	// now and after are the clock and the timer (a test moves its own).
	now   func() time.Time
	after func(time.Duration, func())
}

// shareHold: a row let go is not handed to a different share for this long,
// so a click aimed at the share it showed cannot stop another one.
const shareHold = 5 * time.Second

func (r *role) clock() time.Time {
	if r.now != nil {
		return r.now()
	}
	return time.Now()
}

func (r *role) later(d time.Duration, f func()) {
	if r.after != nil {
		r.after(d, f)
		return
	}
	time.AfterFunc(d, f)
}

// addShareRows adds the pool of "Stop sharing" rows, hidden.
func (r *role) addShareRows() {
	for i := 0; i < traystate.ShareCap; i++ {
		it := systray.AddMenuItem("", "Stop this screen share")
		it.Hide()
		r.shareRows = append(r.shareRows, it)
	}
	r.shareID = make([]string, len(r.shareRows))
	r.shareLast = make([]string, len(r.shareRows))
	r.shareSess = make([]string, len(r.shareRows))
	r.shareShown = make([]bool, len(r.shareRows))
	r.shareFreed = make([]time.Time, len(r.shareRows))
}

// rowStop shows row i as the Stop of a live share of session; mu is held.
func (r *role) rowStop(i int, session string) {
	it := r.shareRows[i]
	r.shareSess[i] = session
	it.SetTitle("Stop sharing with " + session)
	if it.Disabled() {
		it.Enable()
	}
	if !r.shareShown[i] {
		it.Show()
		r.shareShown[i] = true
	}
}

// rowEnded: the share of row i ended. A row in the menu stays where it is,
// disabled, saying so, so the rows under the cursor do not move; one hidden
// stays hidden. mu is held.
func (r *role) rowEnded(i int) {
	if !r.shareShown[i] {
		return
	}
	it := r.shareRows[i]
	it.SetTitle("Sharing with " + r.shareSess[i] + " ended")
	it.Disable()
}

// rowHide takes row i out of the menu with no name left in it; mu is held.
func (r *role) rowHide(i int) {
	if !r.shareShown[i] {
		return
	}
	it := r.shareRows[i]
	it.SetTitle("")
	it.Hide()
	r.shareShown[i] = false
}

// hideWhenHeld hides row i, let go at freed, once its hold is up: unless a
// share took it since, or it was let go again later (that hold hides it).
// mu is held.
func (r *role) hideWhenHeld(i int, freed time.Time) {
	r.later(shareHold, func() {
		r.mu.Lock()
		defer r.mu.Unlock()
		if r.shareID[i] == "" && r.shareFreed[i].Equal(freed) {
			r.rowHide(i)
		}
	})
}

// showShares draws the "Stop sharing" rows for the core's live shares; mu is
// held. A row is bound to its share, never to a place in the list, so a click
// reaches the share that row showed, or nothing:
//   - A summary that is not connected (the core lost huginn, or the tray lost
//     the core) says nothing of the shares: every row is hidden with no name
//     left in it, but stays bound to its share.
//   - Only a connected summary that no longer lists a share frees its row.
//     For shareHold the row stays where it is, disabled, reading "Sharing
//     with <session> ended" (a click on it does nothing), so the rows under
//     the cursor do not move; then it is hidden with no name left in it.
//   - A share listed again takes the row it last had, if that row is free.
//   - Any other share takes the row free the longest, but never one let go
//     less than shareHold ago. With none, it waits: the rows are drawn again
//     when that hold ends.
func (r *role) showShares(live []traystate.ShareRow, connected bool) {
	r.shareKnown = connected
	if !connected {
		for i := range r.shareRows {
			r.rowHide(i)
		}
		return
	}
	if len(live) > len(r.shareRows) {
		live = live[:len(r.shareRows)]
	}
	r.shareLive = live
	now := r.clock()
	want := make(map[string]bool, len(live))
	for _, s := range live {
		if s.ID != "" {
			want[s.ID] = true
		}
	}
	for id := range r.stopSent {
		if !want[id] {
			delete(r.stopSent, id)
		}
	}
	row := map[string]int{}
	for i, id := range r.shareID {
		if id == "" {
			continue
		}
		if want[id] {
			row[id] = i
			continue
		}
		r.shareID[i], r.shareFreed[i] = "", now
		r.rowEnded(i)
		r.hideWhenHeld(i, now)
	}
	waiting := false
	for _, s := range live {
		if !want[s.ID] {
			continue
		}
		i, ok := row[s.ID]
		if !ok {
			if i = r.freeRow(s.ID, now); i < 0 {
				waiting = true
				continue
			}
			row[s.ID] = i
			r.shareID[i], r.shareLast[i] = s.ID, s.ID
		}
		r.rowStop(i, s.Session)
	}
	if waiting {
		r.redrawWhenFree(now)
	}
}

// freeRow is the row share id may take now, or -1; mu is held.
func (r *role) freeRow(id string, now time.Time) int {
	best := -1
	for j, b := range r.shareID {
		switch {
		case b != "":
			continue
		case r.shareLast[j] == id:
			return j // its own row
		case r.shareLast[j] != "" && now.Sub(r.shareFreed[j]) < shareHold:
			continue // let go a moment ago
		}
		if best < 0 || r.shareFreed[j].Before(r.shareFreed[best]) {
			best = j
		}
	}
	return best
}

// redrawWhenFree draws the rows again when the first hold ends, for a share
// still waiting for a row; mu is held. One at a time: the next is set then.
func (r *role) redrawWhenFree(now time.Time) {
	if r.shareWait {
		return
	}
	var due time.Duration
	for j, b := range r.shareID {
		if b == "" && r.shareLast[j] != "" {
			if d := shareHold - now.Sub(r.shareFreed[j]); due == 0 || d < due {
				due = d
			}
		}
	}
	if due <= 0 {
		return // every row is bound: a row is freed only by a summary, which draws them all
	}
	r.shareWait = true
	r.later(due, func() {
		r.mu.Lock()
		defer r.mu.Unlock()
		r.shareWait = false
		if r.shareKnown {
			r.showShares(r.shareLive, true)
		}
	})
}

// shareClicked is a click on row i: one Stop for the share the row was last
// drawn with. A row with no share (one whose share ended: disabled, then
// hidden), or one whose Stop already went out, sends nothing; a Stop that did
// not get through can be clicked again.
func (r *role) shareClicked(i int) {
	r.mu.Lock()
	id := ""
	if i >= 0 && i < len(r.shareID) {
		id = r.shareID[i]
	}
	if id == "" || r.stopSent[id] {
		r.mu.Unlock()
		return
	}
	if r.stopSent == nil {
		r.stopSent = map[string]bool{}
	}
	r.stopSent[id] = true
	r.mu.Unlock()
	if !r.stopShare(id) {
		r.mu.Lock()
		delete(r.stopSent, id)
		r.mu.Unlock()
	}
}

// stopShare asks the core to stop share id: POST /core/shares/stop, and the
// core calls appd with its own token. This process never holds one. True when
// the core said it was done.
func (r *role) stopShare(id string) bool {
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	resp, err := ipc.Do(ctx, ipc.Client(r.o.Socket), http.MethodPost, "/core/shares/stop", map[string]string{"id": id})
	if err != nil {
		r.o.Logger.Printf("tray: stop sharing %s: %v", id, err)
		return false
	}
	resp.Body.Close()
	if resp.StatusCode/100 != 2 {
		r.o.Logger.Printf("tray: stop sharing %s: the core answered %d", id, resp.StatusCode)
		return false
	}
	return true
}

// sharePost says whether a share-request notice is to be posted, and keeps
// track of it. One still up is not posted again (a core that restarted asks
// again; a second post would sound again). It comes down when the core
// withdraws it, at its expiry (also from here, for a notification server
// that keeps a critical notice past its expire_timeout), or at exit.
func (r *role) sharePost(n traystate.Notice) bool {
	if !strings.HasPrefix(n.Key, traystate.ShareKeyPrefix) {
		return true
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	now := r.clock()
	if end, up := r.shareNote[n.Key]; up && (end.IsZero() || now.Before(end)) {
		return false
	}
	var end time.Time
	if n.Expire > 0 {
		life := time.Duration(n.Expire) * time.Second
		end = now.Add(life)
		r.later(life, func() { r.shareExpired(n.Key, end) })
	}
	if r.shareNote == nil {
		r.shareNote = map[string]time.Time{}
	}
	r.shareNote[n.Key] = end
	return true
}

// shareExpired takes a share notice down at its expiry, unless it is not
// that post any more (withdrawn, and posted again since).
func (r *role) shareExpired(key string, end time.Time) {
	r.mu.Lock()
	got, up := r.shareNote[key]
	if !up || !got.Equal(end) {
		r.mu.Unlock()
		return
	}
	delete(r.shareNote, key)
	r.mu.Unlock()
	if err := r.notifier.Withdraw(key); err != nil {
		r.o.Logger.Printf("tray: notification withdraw %s: %v", key, err)
	}
}

// shareGone: the core withdrew a share notice.
func (r *role) shareGone(key string) {
	r.mu.Lock()
	delete(r.shareNote, key)
	r.mu.Unlock()
}

// dropShareNotices takes every share-request notice this tray has up down,
// in key order. At exit: no later tray knows their ids, and the core does not
// post one again for a request it has posted.
func (r *role) dropShareNotices() {
	r.mu.Lock()
	keys := make([]string, 0, len(r.shareNote))
	for k := range r.shareNote {
		keys = append(keys, k)
	}
	r.shareNote = nil
	r.mu.Unlock()
	sort.Strings(keys)
	for _, k := range keys {
		if err := r.notifier.Withdraw(k); err != nil {
			r.o.Logger.Printf("tray: notification withdraw %s: %v", k, err)
		}
	}
}

// exit is systray's onExit, for every way this tray ends (Hide this icon,
// the app's switch, an update's handover).
func (r *role) exit() {
	r.dropShareNotices()
}

// quitOnSignal ends the tray when one of sigs comes (exitSignals: on Linux a
// logout's or a service manager's SIGTERM, and SIGINT; none on Windows), the
// way every other exit does: onExit's withdrawals (exit, which onExit running
// again does not repeat), then quit (systray.Quit). A second signal has its
// default action again, so a tray stuck in its exit can still be stopped.
func (r *role) quitOnSignal(sigs []os.Signal, quit func()) {
	if len(sigs) == 0 {
		return
	}
	ch := make(chan os.Signal, 1)
	signal.Notify(ch, sigs...)
	go func() {
		sig := <-ch
		signal.Stop(ch)
		r.o.Logger.Printf("tray: %v - taking the share notices down and leaving", sig)
		r.exit()
		quit()
	}()
}

// Run shows the tray until the person quits it from the menu. It never returns
// early for a core that is down: it says so and keeps reconnecting.
func Run(o Options) {
	if o.Logger == nil {
		o.Logger = log.Default()
	}
	r := &role{o: o, openURL: OpenURL}
	if o.Lock != "" {
		// The runtime dir is the core's to create; a tray at login can start
		// before the core has ever run.
		os.MkdirAll(filepath.Dir(o.Lock), 0o700)
		// Wait out an outgoing tray: an update starts the new one as the old one
		// quits, and the desktop or an updater may start one at the same moment.
		deadline := time.Now().Add(15 * time.Second)
		for {
			f, ok := tryLock(o.Lock)
			if ok {
				r.lock = f
				break
			}
			if time.Now().After(deadline) {
				o.Logger.Printf("tray: another huginn tray is running for this user — leaving it be")
				return
			}
			time.Sleep(500 * time.Millisecond)
		}
	}
	// A click on a notification is an openApp like a menu row's: through the
	// core to the attached app, not xdg-open (which a web browser answered
	// where the huginn:// handler did not resolve to the app, 2026-11-07).
	r.notifier = newNotifier(o.Logger, r.openApp)
	waitForTaskbar()
	go r.watchdog()
	r.quitOnSignal(exitSignals, systray.Quit)
	systray.Run(r.ready, r.exit)
}

func (r *role) ready() {
	systray.SetTitle("huginn")
	r.setIcon(traystate.Idle)
	systray.SetTooltip("Huginn — connecting to huginn core…")
	// The Stop for a live screen share comes first: the one thing that must
	// be found at once, with the Huginn window hidden or closed.
	r.addShareRows()
	for i, it := range r.shareRows {
		go func(i int, it *systray.MenuItem) {
			for range it.ClickedCh {
				r.shareClicked(i)
			}
		}(i, it)
	}
	r.open = systray.AddMenuItem("Open Huginn", "Open the huginn window")
	systray.AddSeparator()
	for i := 0; i < traystate.MenuCap; i++ {
		it := systray.AddMenuItem("", "")
		it.Hide()
		r.rows = append(r.rows, it)
	}
	r.rowTarget = make([]string, traystate.MenuCap)
	r.working = systray.AddMenuItem("", "")
	r.working.Disable()
	r.working.Hide()
	systray.AddSeparator()
	r.keep = systray.AddMenuItemCheckbox("Close to tray", "Closing the Huginn window keeps it running here", true)
	r.keep.Hide()
	r.quitApp = systray.AddMenuItem("Quit Huginn", "Quit the Huginn window (huginn core keeps running)")
	r.quitApp.Hide()
	// It was "Quit tray": next to the app's "Quit Huginn" that read as the
	// same thing (run 6). It only takes this icon away until the next sign-in.
	quit := systray.AddMenuItem("Hide this icon", "huginn core keeps running; the icon comes back at your next sign-in, or from Huginn's Settings > Appearance & behaviour")

	go func() {
		for range r.open.ClickedCh {
			r.openApp("")
		}
	}()
	go func() {
		for range r.keep.ClickedCh {
			r.mu.Lock()
			want := !r.gui.CloseToTray
			r.mu.Unlock()
			on := want
			r.toApp(traystate.GUICmd{Cmd: traystate.CmdCloseToTray, Value: &on})
		}
	}()
	go func() {
		for range r.quitApp.ClickedCh {
			r.toApp(traystate.GUICmd{Cmd: traystate.CmdQuit})
		}
	}()
	for i, it := range r.rows {
		go func(i int, it *systray.MenuItem) {
			for range it.ClickedCh {
				r.mu.Lock()
				target := r.rowTarget[i]
				r.mu.Unlock()
				if target != "" {
					r.openApp("huginn://open?view=sessions&id=" + url.QueryEscape(target))
				}
			}
		}(i, it)
	}
	go func() {
		<-quit.ClickedCh
		systray.Quit()
	}()
	go r.follow()
	r.readyDone.Store(true)
}

// readyTimeout: how long the icon may take to be set up before the tray
// starts over. A tray started at the instant of a Windows sign-in can add a
// BLANK, unclickable icon and never finish setting it up — never connecting
// to the core, while holding the one-tray lock so the Startup shortcut's tray
// steps aside (2026-10-16, twice). A fresh process a moment later,
// with the taskbar up, works; so start one and leave. Once only
// (HUGINN_TRAY_RETRY marks the second), so a tray that cannot work here does
// not loop.
const readyTimeout = 30 * time.Second

func (r *role) watchdog() {
	time.Sleep(readyTimeout)
	if r.readyDone.Load() || os.Getenv("HUGINN_TRAY_RETRY") != "" {
		return
	}
	r.o.Logger.Printf("tray: not set up after %s - starting a fresh tray", readyTimeout)
	if exe, err := os.Executable(); err == nil {
		os.Setenv("HUGINN_TRAY_RETRY", "1")
		proc.StartDetached(exe, "core", "tray")
	}
	if r.lock != nil {
		r.lock.Close()
	}
	os.Exit(0)
}

func (r *role) setIcon(state string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.last == state {
		return
	}
	r.last = state
	b := iconIdle
	switch state {
	case traystate.Working:
		b = iconWorking
	case traystate.Attention:
		b = iconAttention
	}
	if runtime.GOOS == "windows" {
		b = icoFromPNG(b)
	}
	systray.SetIcon(b)
}

// lostCore: the tray lost the core (it restarts, or this tray reconnects).
// Nobody here can say what is live: the summary says so, and the Stop rows
// hide but keep their shares. Share-request notices stay up: the core keeps
// its offers, so it withdraws each when a digest says it is no longer
// offered, or it expires.
func (r *role) lostCore() {
	r.show(traystate.Summary{State: traystate.Idle, Tooltip: "Huginn — huginn core is not running"})
	r.showGUI(traystate.GUI{}) // nothing to reach the app through
}

// follow reads /core/events for the life of the tray, reconnecting with a short
// backoff when the core is down or restarts (an update restarts it).
func (r *role) follow() {
	c := ipc.Client(r.o.Socket)
	backoff := time.Second
	for {
		err := r.stream(c)
		r.lostCore()
		if err != nil {
			r.o.Logger.Printf("tray: core events: %v (retrying in %s)", err, backoff)
		}
		time.Sleep(backoff)
		if backoff < 15*time.Second {
			backoff *= 2
		}
	}
}

func (r *role) stream(c *http.Client) error {
	// Whether this tray can show a notification, said on connect; a change
	// (a notification server started, a shortcut removed) reconnects.
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	can := r.notifier.CanDeliver()
	go func() {
		for {
			select {
			case <-ctx.Done():
				return
			case <-time.After(time.Minute):
				if r.notifier.CanDeliver() != can {
					cancel()
					return
				}
			}
		}
	}()
	deliver := "0"
	if can {
		deliver = "1"
	} else {
		r.o.Logger.Printf("tray: notifications cannot be shown here right now; huginn keeps Telegram in charge")
	}
	resp, err := ipc.Do(ctx, c, http.MethodGet, "/core/events?role=tray&deliver="+deliver, nil)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("core answered %d", resp.StatusCode)
	}
	if r.handoff(c) {
		return nil
	}
	sc := bufio.NewScanner(resp.Body)
	sc.Buffer(make([]byte, 64*1024), 1<<20)
	event := ""
	for sc.Scan() {
		line := sc.Text()
		switch {
		case strings.HasPrefix(line, "event: "):
			event = strings.TrimPrefix(line, "event: ")
		case strings.HasPrefix(line, "data: "):
			r.handle(event, []byte(strings.TrimPrefix(line, "data: ")))
		case line == "":
			event = ""
		}
	}
	return sc.Err()
}

// handoff: the core restarted onto a newer binary than this tray's (an
// update). Start the tray from the stable path and quit, so the icon and the
// notifier follow the core's version. Only when the stable binary IS the
// core's version: a mismatch the swap cannot fix (a hand-run older core) must
// not loop. (Asked of the binary itself, not compared by file: Windows renames
// a running .exe aside, and this process's own path then names the new file.)
func (r *role) handoff(c *http.Client) bool {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	resp, err := ipc.Do(ctx, c, http.MethodGet, "/core/status", nil)
	if err != nil {
		return false
	}
	var st struct {
		Version string `json:"version"`
	}
	err = json.NewDecoder(resp.Body).Decode(&st)
	resp.Body.Close()
	if err != nil || st.Version == "" || st.Version == version.Version {
		return false
	}
	l, err := install.DefaultLayout()
	if err != nil {
		return false
	}
	stable := l.Binary()
	out, err := proc.Output(stable, "version")
	if err != nil || !strings.Contains(out, " "+st.Version+" ") {
		return false
	}
	r.o.Logger.Printf("tray: huginn core is %s, this tray %s — handing over to %s", st.Version, version.Version, stable)
	if r.lock != nil {
		r.lock.Close()
		r.lock = nil
	}
	if err := proc.StartDetached(stable, "core", "tray"); err != nil {
		r.o.Logger.Printf("tray: starting the new tray: %v (staying)", err)
		if r.o.Lock != "" {
			r.lock, _ = tryLock(r.o.Lock)
		}
		return false
	}
	systray.Quit()
	return true
}

// toApp sends the desktop app a command through the core. False when it did
// not go (no app attached, or no core).
func (r *role) toApp(c traystate.GUICmd) bool {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	resp, err := ipc.Do(ctx, ipc.Client(r.o.Socket), http.MethodPost, "/core/gui", c)
	if err != nil {
		r.o.Logger.Printf("tray: %s: %v", c.Cmd, err)
		return false
	}
	resp.Body.Close()
	return resp.StatusCode == http.StatusAccepted
}

// openApp brings the window up — for the menu's Open Huginn, a "needs you"
// row, or a click on a notification: through the core when the app is running
// (no second process starting just to hand the click over), else by opening
// huginn://, which starts it.
func (r *role) openApp(target string) {
	r.mu.Lock()
	attached := r.gui.Attached
	r.mu.Unlock()
	if attached && r.toApp(traystate.GUICmd{Cmd: traystate.CmdOpen, URL: target}) {
		return
	}
	if target == "" {
		target = "huginn://open"
	}
	r.openURL(target)
}

// showGUI shows or hides the app's items for what the core says of it.
func (r *role) showGUI(g traystate.GUI) {
	r.mu.Lock()
	r.gui = g
	r.mu.Unlock()
	if !g.Attached {
		r.keep.Hide()
		r.quitApp.Hide()
		return
	}
	if g.CloseToTray {
		r.keep.Check()
	} else {
		r.keep.Uncheck()
	}
	r.keep.Show()
	r.quitApp.Show()
}

func (r *role) handle(event string, data []byte) {
	switch event {
	case traystate.EventTrayCmd:
		// The desktop app's "Tray icon" switch, turned off.
		if strings.Contains(string(data), `"hide"`) {
			systray.Quit()
		}
	case traystate.EventGUI:
		var g traystate.GUI
		if json.Unmarshal(data, &g) == nil {
			r.showGUI(g)
		}
	case traystate.EventTray:
		var s traystate.Summary
		if json.Unmarshal(data, &s) == nil {
			r.show(s)
		}
	case traystate.EventNotice:
		var n traystate.Notice
		if json.Unmarshal(data, &n) != nil {
			return
		}
		var err error
		if n.Action == "withdraw" {
			r.shareGone(n.Key)
			err = r.notifier.Withdraw(n.Key)
		} else if r.sharePost(n) {
			if err = r.notifier.Post(n); err != nil {
				r.shareGone(n.Key) // not up: a post that comes again is tried again
			}
		}
		if err != nil {
			r.o.Logger.Printf("tray: notification %s %s: %v", n.Action, n.Key, err)
		}
	}
}

func (r *role) show(s traystate.Summary) {
	r.setIcon(s.State)
	tip := s.Tooltip
	if tip == "" {
		tip = "huginn"
	}
	systray.SetTooltip(tip)
	r.mu.Lock()
	defer r.mu.Unlock()
	for i, it := range r.rows {
		if i < len(s.Attention) && i < traystate.MenuCap {
			r.rowTarget[i] = s.Attention[i]
			it.SetTitle(s.Attention[i] + " needs you")
			it.Show()
		} else {
			r.rowTarget[i] = ""
			it.Hide()
		}
	}
	if s.Working > 0 {
		r.working.SetTitle(fmt.Sprintf("%d working", s.Working))
		r.working.Show()
	} else {
		r.working.Hide()
	}
	r.showShares(s.Shares, s.Connected)
}

// icoFromPNG wraps a 64x64 PNG in a one-image ICO container: Windows' tray
// wants ICO bytes, and Vista+ reads a PNG payload inside one.
func icoFromPNG(png []byte) []byte {
	var b bytes.Buffer
	binary.Write(&b, binary.LittleEndian, []uint16{0, 1, 1}) // reserved, type=icon, count=1
	b.Write([]byte{64, 64, 0, 0})                            // width, height, palette, reserved
	binary.Write(&b, binary.LittleEndian, []uint16{1, 32})   // planes, bits per pixel
	binary.Write(&b, binary.LittleEndian, []uint32{uint32(len(png)), 22})
	b.Write(png)
	return b.Bytes()
}

// NotifyTest posts one sample notice through this platform's real notifier,
// waits, then withdraws it — `huginn core notify-test`, for proving delivery on
// a machine without sending anything through appd (which would also reach the
// phone). Returns the first error.
func NotifyTest(hold time.Duration) error {
	// No role here: a click on the sample opens huginn:// through the OS.
	n := newNotifier(log.Default(), OpenURL)
	err := n.Post(traystate.Notice{Action: "post", Key: "test:notify", Urgent: true,
		Title: "huginn notification test", Body: "If you can read this, huginn core can reach you here.", URL: "huginn://open"})
	if err != nil {
		return err
	}
	time.Sleep(hold)
	return n.Withdraw("test:notify")
}

// Held: another tray of this user holds the one-tray lock right now. An
// updater asks before it starts one, so an update does not briefly show two
// icons while the running tray hands itself over (seen on Linux, 2.3.0-rc).
func Held(lock string) bool {
	f, ok := tryLock(lock)
	if !ok {
		return true
	}
	if f != nil {
		f.Close()
	}
	return false
}
