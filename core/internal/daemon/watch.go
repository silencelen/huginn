package daemon

import (
	"bufio"
	"context"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"fmt"
	"net/url"
	"sort"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/ipc"
	"github.com/silencelen/huginn/core/internal/notify"
	"github.com/silencelen/huginn/core/internal/store"
	"github.com/silencelen/huginn/core/internal/traystate"
)

// watcher follows appd's /v1/watch stream and turns each digest into what the
// tray role shows: a Summary for the icon and menu, and Notices to post or take
// down (docs/design/core.md §4, D14). The rules are internal/notify — a
// port of the desktop's, with its tests — so the phone, the old desktop and the
// core cannot disagree about what "needs you" or "finished" means.
type watcher struct {
	d        *Daemon
	trays    atomic.Int32 // tray roles attached to /core/events right now
	senders  atomic.Int32 // of those, the ones that can show a notification
	guis     atomic.Int32 // desktop apps attached (role=gui)
	keepTray atomic.Int32 // the app's "Close to tray": 1 on, 0 off (on until it says)
	mu       sync.Mutex
	baseline notify.Baseline // survives stream reconnects: a reconnect is not news
	// offers is the share requests a notice was decided for (notify.PlanShares):
	// true = posted, false = held while the app was in front. It survives a
	// stream reconnect like baseline (a notice still up is not posted again),
	// and a clean stop (the notices stay up); dropped, and its notices
	// withdrawn, only when the core leaves that huginn (stopped).
	offers map[string]bool
	// last is the newest digest while the stream is up (live): a held request
	// is posted from it when the app leaves the front, and the summary drawn
	// again from it when the app's id is learned.
	last    notify.Watch
	live    bool
	focused string // the GUI's presence: "", "app", "sess:<name>" or "chat:<id>", while it is fresh
	focusAt time.Time
	// focusSeq counts presence reports, so a report's lapse (focusLapsed)
	// can tell whether a newer one came since.
	focusSeq uint64
	// tells: the desktop app puts notices up itself (its buddy says them on
	// the desktop), as its last report had it (setTells). left is what "needs
	// you" was left to it meanwhile and is still so, by key: when the app goes
	// nobody else has that on the screen (tellsLost).
	tells    bool
	tellsAt  time.Time
	tellsSeq uint64
	left     map[string]leftNotice
	// own is what "needs you" this core put up itself and has not taken down.
	own map[string]bool
	// stray: a core before this one may have left its one notice for several
	// on the screen (togetherKey), and only this one can take it down.
	stray bool
	// unsure: the app went while there was no digest here, or no tray to show
	// a notice. Whoever waits is told of with the next digest then.
	unsure bool
	// together is who is in the one notice (togetherKey) that was posted for
	// several who had been left to the app, by key, and what each is called.
	together map[string]string
	// app is the desktop app's X-Huginn-Client, learned from what the core
	// forwards for it: a share bound to it is "your screen".
	app string

	// now and after are the clock and the timer (a test moves its own).
	now   func() time.Time
	after func(time.Duration, func())
}

// focusTTL: a presence report older than this is ignored, so a GUI that died
// without saying so does not suppress notifications forever.
const focusTTL = 45 * time.Second

func (w *watcher) clock() time.Time {
	if w.now != nil {
		return w.now()
	}
	return time.Now()
}

func (w *watcher) later(d time.Duration, f func()) {
	if w.after != nil {
		w.after(d, f)
		return
	}
	time.AfterFunc(d, f)
}

func (w *watcher) focus() string {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.focusLocked()
}

// setFocus is a presence report (POST /core/presence). Any value but "" is
// the window in front: "sess:<name>" or "chat:<id>" with that target on
// screen, or "app" with none selected. Share requests are held while it is,
// because the card is on every screen of the app; "app" matches no session
// or chat, so the "needs you" rules do not change for it. A desktop older
// than "app" sends "" for a window in front with nothing selected, and keeps
// the behaviour it had.
//
// The window leaving the front ("") posts a request held while it was in
// front, if the newest digest still offers it: a window in front is not a
// card the person saw. So does a report that goes stale with no newer one
// (focusLapsed): a window that hung, or went without a word.
func (w *watcher) setFocus(key string) {
	w.mu.Lock()
	defer w.mu.Unlock()
	w.focused, w.focusAt = key, w.clock()
	w.focusSeq++
	if key == "" {
		w.postHeldLocked()
		return
	}
	seq := w.focusSeq
	w.later(focusTTL+time.Millisecond, func() { w.focusLapsed(seq) })
}

// focusLapsed: report seq is past focusTTL. Unless a newer one came since,
// the window is no longer taken to be in front.
func (w *watcher) focusLapsed(seq uint64) {
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.focusSeq != seq || w.focusLocked() != "" {
		return
	}
	w.postHeldLocked()
}

// postHeldLocked posts the share requests held while the app was in front
// that the newest digest still offers; mu is held. Nothing while the stream
// is down: nobody can say a request still waits (the next digest does).
func (w *watcher) postHeldLocked() {
	if !w.live {
		return
	}
	asks, offers := notify.PlanShares(w.offers, w.last, false)
	w.offers = offers
	w.sendLocked(asks)
}

// leftNotice is a notice the desktop app was left to put up, and since when.
type leftNotice struct {
	n    traystate.Notice
	at   time.Time
	name string
}

// setTells is the desktop app's word (POST /core/presence) on whether it puts
// notices up itself. While it does, none is posted here, and each is still
// taken down: one from before may be up. Like the focus it holds for focusTTL
// and is repeated while it is so, so an app that hung does not keep them back
// for good.
//
// Said with on false it is the app's own decision, and what it had still to
// say it says itself; unless it is lost, for then it has found that it cannot,
// and it is as if it were gone.
func (w *watcher) setTells(on, lost bool) {
	w.mu.Lock()
	defer w.mu.Unlock()
	w.tellsSeq++
	if !on {
		if lost {
			w.tellsLostLocked()
		}
		w.tells, w.left = false, nil
		w.unsure = w.unsure && lost
		return
	}
	w.tells, w.unsure, w.tellsAt = true, false, w.clock()
	seq := w.tellsSeq
	w.later(focusTTL+time.Millisecond, func() { w.tellsLost(seq) })
}

// told is whether the desktop app puts notices up itself now.
func (w *watcher) told() bool {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.tells
}

// tellsLost: report seq is past focusTTL, or (seq 0) the app is gone. Unless a
// newer one came since, notices are posted here again, and so is all that was
// left to the app and still stands, however long ago that was: it may not have
// come to that, and what it had on the screen went with it. Several who wait
// are one notice, for they are told of in one moment.
func (w *watcher) tellsLost(seq uint64) {
	w.mu.Lock()
	defer w.mu.Unlock()
	if seq != 0 && w.tellsSeq != seq {
		return
	}
	w.tellsLostLocked()
}

func (w *watcher) tellsLostLocked() {
	if !w.tells {
		return
	}
	left := w.left
	w.tells, w.left = false, nil
	w.unsure = !w.live
	w.handBackLocked(left)
}

// handBackLocked posts what the app was left to say, left, and whoever else
// waits by the last digest and is told of by nobody; mu is held.
func (w *watcher) handBackLocked(left map[string]leftNotice) {
	// Whoever waits may have been left to the app without a note of it here:
	// before this core began, or while the app had said for a moment that it
	// tells of nothing.
	all, _ := notify.Plan(notify.Baseline{Seeded: true}, notify.Watch{Sessions: w.last.Sessions}, w.focusLocked(), true)
	for _, dc := range all {
		n := render(dc)
		if _, noted := left[n.Key]; noted || w.own[n.Key] {
			continue
		}
		if _, in := w.together[n.Key]; in {
			continue
		}
		if left == nil {
			left = map[string]leftNotice{}
		}
		left[n.Key] = leftNotice{n, w.clock(), dc.Session}
	}
	waiting := map[string]string{}
	keys := make([]string, 0, len(left))
	for k := range left {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	for _, k := range keys {
		l := left[k]
		if strings.HasPrefix(k, traystate.ShareKeyPrefix) {
			// It ends by itself, and soon: it is not kept waiting among others.
			if life := l.n.Expire - int(w.clock().Sub(l.at)/time.Second); life > 0 {
				l.n.Expire = life
				w.send(l.n)
			}
			continue
		}
		waiting[k] = l.name
	}
	if len(waiting) == 0 {
		return
	}
	if w.senders.Load() == 0 {
		w.unsure = true
		return
	}
	for k, name := range w.together {
		waiting[k] = name
	}
	keys = keys[:0]
	for k := range waiting {
		keys = append(keys, k)
	}
	if len(keys) == 1 {
		w.ownLocked(keys[0])
		w.send(left[keys[0]].n)
		return
	}
	sort.Strings(keys)
	names := make([]string, len(keys))
	for i, k := range keys {
		names[i] = waiting[k]
	}
	w.together, w.stray = waiting, false
	w.send(traystate.Notice{Action: "post", Key: togetherKey, Urgent: true, Title: fmt.Sprintf("%d are waiting for you", len(keys)),
		Body: trunc(strings.Join(names, ", "), 200), URL: openURL(notify.Sessions, sessionList)})
}

// togetherKey is what the one notice for several who wait is filed under, and
// sessionList where it leads: to all of them (the desktop's SESSION_LIST).
const (
	togetherKey = "waiting"
	sessionList = ":list"
)

// overLocked: what is filed under key is over. The one notice for several goes
// with the last of them.
func (w *watcher) overLocked(key string) {
	delete(w.left, key)
	delete(w.own, key)
	if _, in := w.together[key]; !in {
		return
	}
	delete(w.together, key)
	if len(w.together) == 0 {
		w.together = nil
		w.send(traystate.Notice{Action: "withdraw", Key: togetherKey})
	}
}

// ownLocked: this core puts up itself that key needs somebody, where there is
// a tray that can show it; mu is held.
func (w *watcher) ownLocked(key string) {
	if w.senders.Load() == 0 {
		return
	}
	if w.own == nil {
		w.own = map[string]bool{}
	}
	w.own[key] = true
}

// noticeLocked sends n, or leaves it to the desktop app; mu is held. name is
// what whoever that is about is called, for a notice of several.
func (w *watcher) noticeLocked(n traystate.Notice, name string) {
	if n.Action != "post" {
		w.overLocked(n.Key)
		w.send(n)
		return
	}
	if !w.tells {
		if n.Urgent {
			w.ownLocked(n.Key)
		}
		w.send(n)
		return
	}
	// News is not worth saying twice, and what needs somebody is.
	if n.Urgent {
		if w.left == nil {
			w.left = map[string]leftNotice{}
		}
		w.left[n.Key] = leftNotice{n, w.clock(), name}
	}
}

// clientID: appd's form of a client id (lib/shares.js CLIENT_RE).
func clientID(id string) bool {
	if id == "" || len(id) > 64 {
		return false
	}
	for i := 0; i < len(id); i++ {
		if id[i] < 0x21 || id[i] > 0x7e {
			return false
		}
	}
	return true
}

// learnDesktop takes note of the X-Huginn-Client the desktop app sends
// through the core's /appd proxy: never the core's own, never one appd would
// refuse. A new id draws the summary again from the newest digest, so the
// tooltip says "your screen" now rather than at appd's next digest (an idle
// watch sends none for a long time).
func (w *watcher) learnDesktop(raw string) {
	id := strings.TrimSpace(raw)
	if !clientID(id) || id == w.d.installID {
		return
	}
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.app == id {
		return
	}
	w.app = id
	if w.live {
		w.publishSummary(summarizeFor(w.last, id))
	}
}

// desktop is the desktop app's client id, "" until it is known.
func (w *watcher) desktop() string {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.app
}

// claim is the X-Huginn-Notify answer (D14): this core will show notifications
// only while a tray role is attached AND the session is unlocked — somebody is
// at the machine to see them. Otherwise appd keeps its Telegram fallback.
//
// From the newest lock reading, never waiting for a probe (lockReader.peek):
// it is asked on every request, and on IPC calls the desktop waits for.
func (w *watcher) claim() bool {
	if w.senders.Load() == 0 {
		return false
	}
	lk := w.d.lock.peek()
	return lk.Known && !lk.Locked
}

// claimFresh is claim from a reading at most lockCache old, probing when it
// has to: for run's own goroutine, which waits for nobody, so a lock is noticed
// at the next 15 s check rather than one check after the probe it started.
// The probe is not tied to the stream: one cut short would be kept as a
// reading that cannot be read, which the fence takes for a locked screen.
func (w *watcher) claimFresh() bool {
	if w.senders.Load() == 0 {
		return false
	}
	lk := w.d.lock.read(context.Background()) // bounded by lock.Timeout
	return lk.Known && !lk.Locked
}

// headers rides every request the core makes to appd.
func (w *watcher) headers() map[string]string {
	h := map[string]string{"X-Huginn-Client": w.d.installID}
	if w.claim() {
		h["X-Huginn-Notify"] = "1"
	} else {
		h["X-Huginn-Notify"] = "0"
	}
	return h
}

// run streams until ctx ends, reconnecting with backoff. The claim is a header,
// so when it changes (a tray attaches, the screen locks) the stream is
// re-opened to carry the new answer.
//
// However it stops (an unpair or a re-pair cancels it, so does the core
// shutting down) it leaves no Stop row or sharing tooltip behind; the share
// notices too when ctx was cancelled for errLeft (stopped).
func (w *watcher) run(ctx context.Context, api *appd.Client) {
	defer func() { w.stopped(errors.Is(context.Cause(ctx), errLeft)) }()
	backoff := time.Second
	for ctx.Err() == nil {
		claimed := w.claimFresh()
		sctx, cancel := context.WithCancel(ctx)
		go func() { // re-open when the claim flips
			t := time.NewTicker(15 * time.Second)
			defer t.Stop()
			for {
				select {
				case <-sctx.Done():
					return
				case <-t.C:
					if w.claimFresh() != claimed {
						cancel()
						return
					}
				}
			}
		}()
		err := w.stream(sctx, api)
		cancel()
		if ctx.Err() != nil {
			return
		}
		w.streamEnded()
		if err != nil {
			w.d.logf("watch: %v (retrying in %s)", err, backoff)
		} else {
			backoff = time.Second
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(backoff):
		}
		if backoff < 30*time.Second {
			backoff *= 2
		}
	}
}

func (w *watcher) stream(ctx context.Context, api *appd.Client) error {
	res, err := api.Stream(ctx, "/v1/watch?stream=1")
	if err != nil {
		return err
	}
	defer res.Body.Close()
	sc := bufio.NewScanner(res.Body)
	sc.Buffer(make([]byte, 64*1024), 4<<20)
	event := ""
	for sc.Scan() {
		line := sc.Text()
		switch {
		case strings.HasPrefix(line, "event: "):
			event = strings.TrimPrefix(line, "event: ")
		case strings.HasPrefix(line, "data: ") && event == "state":
			wd, err := notify.ParseWatch([]byte(strings.TrimPrefix(line, "data: ")))
			if err == nil {
				w.digest(wd)
			}
		case line == "":
			event = ""
		}
	}
	if err := sc.Err(); err != nil && ctx.Err() == nil {
		return err
	}
	return nil
}

// digest turns one digest into the summary and the notices. All of it under
// mu, sends included (they never block): a share request posted by a focus
// change cannot overtake the withdrawal a newer digest decided for it.
func (w *watcher) digest(wd notify.Watch) {
	w.mu.Lock()
	defer w.mu.Unlock()
	decisions, next := notify.Plan(w.baseline, wd, w.focusLocked(), true)
	w.baseline = next
	// Share requests go out whatever else holds notices back: appd keeps the
	// digest's `shares` live under an alert hold, as it pushes them to phones
	// (a request lives 120 s; a held one would expire unseen).
	asks, offers := notify.PlanShares(w.offers, wd, w.focusLocked() != "")
	w.offers = offers
	w.last, w.live = wd, true
	w.publishSummary(summarizeFor(wd, w.app))
	if w.stray && !waits(wd) {
		w.stray = false
		w.send(traystate.Notice{Action: "withdraw", Key: togetherKey})
	}
	w.sendLocked(append(decisions, asks...))
	if w.unsure {
		w.unsure = false
		w.handBackLocked(nil)
	}
}

// waits is whether anybody needs an answer.
func waits(wd notify.Watch) bool {
	for _, st := range wd.Sessions {
		if st == notify.StateAttention {
			return true
		}
	}
	return false
}

// sendLocked sends decisions as notices; mu is held.
func (w *watcher) sendLocked(dcs []notify.Decision) {
	for _, dc := range dcs {
		// ⚠ SENT, NEVER RETAINED. A notice is news of the moment it was
		// decided. Retained, the newest one was replayed to every tray that
		// connected later (the next sign-in, a reconnect): a toast hours after
		// the fact, which appd had already sent to Telegram because no tray was
		// there to show it. What is still true rides the summary above, which
		// IS retained: the icon and menu name the sessions that need you.
		w.noticeLocked(render(dc), dc.Session)
	}
}

// lostSummary is what the tray shows while the core cannot say what huginn is
// doing: no rows, no sharing tooltip. The tray keeps each Stop row bound to
// its share across it, hidden.
var lostSummary = traystate.Summary{State: traystate.Idle, Tooltip: "Huginn — not reaching huginn", Connected: false}

// streamEnded: the watch stream ended and is about to be opened again (a lock
// or unlock flips the claim, a tray attaches, a network blip). Not news: a
// request notice still up stays up and is not posted again when the stream
// is back; it is withdrawn when a digest says the request is no longer
// offered, or it expires on its own (renderShare).
func (w *watcher) streamEnded() {
	w.mu.Lock()
	defer w.mu.Unlock()
	w.last, w.live = notify.Watch{}, false
	w.publishSummary(lostSummary)
}

// stopped: the watcher is done. The rows and the sharing tooltip go with the
// summary however it stopped. The request notices go only when left: the
// core left that huginn (an unpair, a pairing with another), so nobody can
// say any more when those requests end. A clean stop (shutdown, a service
// restart, an update's handover) leaves them up: the next core knows them by
// id and withdraws each when its digest says so, the tray does not post one
// it still holds again (no second sound), and each expires with its request.
func (w *watcher) stopped(left bool) {
	w.mu.Lock()
	defer w.mu.Unlock()
	w.last, w.live = notify.Watch{}, false
	w.publishSummary(lostSummary)
	if left {
		w.dropSharesLocked()
		w.left, w.own = nil, nil
		for k := range w.together {
			w.overLocked(k)
		}
		if w.stray {
			w.stray = false
			w.send(traystate.Notice{Action: "withdraw", Key: togetherKey})
		}
	}
}

func (w *watcher) focusLocked() string {
	if w.clock().Sub(w.focusAt) > focusTTL {
		return ""
	}
	return w.focused
}

func (w *watcher) publishSummary(s traystate.Summary) {
	if w.d.hub != nil {
		w.d.hub.Publish(ipc.Event{Name: traystate.EventTray, Data: s})
	}
}

// send sends one notice to the trays attached now (never retained).
func (w *watcher) send(n traystate.Notice) {
	if w.d.hub != nil {
		w.d.hub.Send(ipc.Event{Name: traystate.EventNotice, Data: n})
	}
}

// summarize is the tray's view of a digest (the desktop's TrayModel.summarize),
// with the desktop app's client id not known.
func summarize(wd notify.Watch) traystate.Summary { return summarizeFor(wd, "") }

// summarizeFor is summarize where app is the desktop app's client id ("" while
// it is not known): a share bound to it is "your screen".
func summarizeFor(wd notify.Watch, app string) traystate.Summary {
	var attention []string
	working := 0
	for name, st := range wd.Sessions {
		switch st {
		case notify.StateAttention:
			attention = append(attention, name)
		case notify.StateRunning:
			working++
		}
	}
	for _, c := range wd.Chats {
		if c.Running {
			working++
		}
	}
	sort.Strings(attention)
	s := traystate.Summary{State: traystate.Idle, Tooltip: "Huginn — idle", Working: working, Connected: true}
	switch {
	case len(attention) > 0:
		s.State = traystate.Attention
		if len(attention) == 1 {
			s.Tooltip = "Huginn — " + attention[0] + " needs you"
		} else {
			s.Tooltip = fmt.Sprintf("Huginn — %d sessions need you", len(attention))
		}
	case working > 0:
		s.State = traystate.Working
		s.Tooltip = fmt.Sprintf("Huginn — %d working", working)
	}
	if len(attention) > traystate.MenuCap {
		attention = attention[:traystate.MenuCap]
	}
	s.Attention = attention
	// A live share says so first; the icon keeps its state (BRAND.md's ladder).
	if rows, lead := shareRows(wd, app); len(rows) > 0 {
		s.Shares = rows
		s.Tooltip = fitTip(lead + " · " + s.Tooltip)
	}
	return s
}

func openURL(kind notify.TargetKind, id string) string {
	return "huginn://open?view=" + url.QueryEscape(string(kind)) + "&id=" + url.QueryEscape(id)
}

func trunc(s string, n int) string {
	if r := []rune(s); len(r) > n {
		return string(r[:n])
	}
	return s
}

// render is a decision in the words the desktop's NotifyRouter uses.
func render(dc notify.Decision) traystate.Notice {
	switch dc.Kind {
	case notify.Withdraw:
		return traystate.Notice{Action: "withdraw", Key: dc.Key}
	case notify.Attention:
		return traystate.Notice{Action: "post", Key: notify.SessionKey(dc.Session), Urgent: true,
			Title: dc.Session + " needs you", Body: "Waiting for your answer", URL: openURL(notify.Sessions, dc.Session)}
	case notify.Finished:
		title, body := trunc(dc.Title, 60), trunc(dc.Snippet, 200)
		if title == "" {
			title = "Chat finished"
		}
		if body == "" {
			body = "huginn has answered"
		}
		return traystate.Notice{Action: "post", Key: notify.ChatKey(dc.ChatID), Title: title, Body: body, URL: openURL(notify.Chats, dc.ChatID)}
	case notify.LimitHit:
		body := "Resumes when the limit resets"
		if t, err := time.Parse(time.RFC3339, dc.ResetsAt); err == nil {
			body = "Resumes at " + t.Local().Format("15:04")
		}
		return traystate.Notice{Action: "post", Key: notify.LimitKey(dc.Session), Title: dc.Session + " hit the usage limit", Body: body, URL: openURL(notify.Sessions, dc.Session)}
	case notify.Resumed:
		return traystate.Notice{Action: "post", Key: "resumed", Title: "Usage limit reset", Body: trunc("Resumed: "+strings.Join(dc.Sessions, ", "), 190)}
	case notify.Downgraded:
		return traystate.Notice{Action: "post", Key: notify.SessionKey(dc.Session), Title: dc.Session + " moved to " + dc.To,
			Body: "Its Fable window ran out; it goes back when the window resets.", URL: openURL(notify.Sessions, dc.Session)}
	case notify.LadderUp:
		return traystate.Notice{Action: "post", Key: notify.SessionKey(dc.Session), Title: dc.Session + " is back on its own model", Body: "Its window reset.", URL: openURL(notify.Sessions, dc.Session)}
	case notify.ShareRequest:
		return renderShare(dc)
	}
	return traystate.Notice{}
}

// installID reads, or mints once, this core's X-Huginn-Client id.
func installID(st *store.Store) string {
	cfg, _, err := st.Load()
	if err == nil && cfg.InstallID != "" {
		return cfg.InstallID
	}
	b := make([]byte, 12)
	rand.Read(b)
	id := "core-" + hex.EncodeToString(b)
	st.Update(func(c *store.Config) error {
		if c.InstallID == "" {
			c.InstallID = id
		} else {
			id = c.InstallID
		}
		return nil
	})
	return id
}
