package daemon

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"sort"
	"strings"
	"time"
	"unicode/utf16"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/ipc"
	"github.com/silencelen/huginn/core/internal/notify"
	"github.com/silencelen/huginn/core/internal/traystate"
)

// Screen shares in the core's tray (docs/design/screen-share.md). Where huginn
// core is installed its tray is the only icon, so it carries what every tray
// carries while a share is live: a tooltip that says so and a "Stop sharing
// with <session>" row per share. A request still waiting for an answer is an
// OS notification that only opens the app, where the card is.

const (
	sessionMax = 50  // appd's own limit on a session name
	reasonMax  = 200 // appd's own limit on a reason
	tipMax     = 127 // a Windows tray tooltip holds 127 UTF-16 units
	// stopTimeout bounds the core's call to appd for a Stop. The call is not
	// tied to the tray's request: a tray that stops waiting must not cancel a
	// Stop on its way.
	stopTimeout = 20 * time.Second
	// askLife is a share request's life in seconds (CONTRACT: no answer in
	// 120 s and it expires): its notice takes itself down then, whoever is
	// left to withdraw it.
	askLife = 120
)

// errLeft is why a runner stops when the core leaves its huginn (an unpair,
// a pairing with another huginn).
var errLeft = errors.New("huginn core left this huginn")

// shareName is a session's name as the tray and a notice show it.
func shareName(raw string) string {
	if n := notify.Words(raw, sessionMax); n != "" {
		return n
	}
	return "a session"
}

// deviceName is a sharing client's name as the tooltip shows it, cleaned like
// a session name.
func deviceName(c *notify.ShareClient) string {
	if c != nil {
		if n := notify.Words(c.Name, sessionMax); n != "" {
			return n
		}
	}
	return "A device"
}

// shareRows is the live shares as menu rows, capped, and the tooltip's
// opening words for them ("" while none is live). The words name the device
// that shares: "your screen" only for a share bound to app, the desktop
// app's own client id; any other by its name, and every share by its name
// while app is not known. A share of this machine leads whatever its place
// in the digest (the person here is told first that THEIR screen is seen);
// otherwise the oldest. The rows say "Stop sharing with <session>" either
// way: every Stop is the person's Stop.
func shareRows(wd notify.Watch, app string) ([]traystate.ShareRow, string) {
	live := notify.LiveShares(wd)
	if len(live) == 0 {
		return nil, ""
	}
	first := live[0]
	lead := deviceName(first.Client) + " is sharing its screen with " + shareName(first.Session)
	for _, s := range live {
		if app != "" && s.Client != nil && strings.TrimSpace(s.Client.ID) == app {
			lead = "Sharing your screen with " + shareName(s.Session)
			break
		}
	}
	if len(live) > 1 {
		lead += fmt.Sprintf(" and %d more", len(live)-1)
	}
	if len(live) > traystate.ShareCap {
		live = live[:traystate.ShareCap]
	}
	rows := make([]traystate.ShareRow, len(live))
	for i, s := range live {
		rows[i] = traystate.ShareRow{ID: s.ID, Session: shareName(s.Session)}
	}
	return rows, lead
}

// fitTip cuts s to what a Windows tooltip holds, never inside a character.
func fitTip(s string) string {
	n := 0
	for i, r := range s {
		if n += len(utf16.Encode([]rune{r})); n > tipMax {
			return s[:i]
		}
	}
	return s
}

// renderShare is a share request in the words the person reads: who asks, and
// its reason as a labelled line of the session's own words, never in quote
// marks. A click opens the app (the card is on every screen of it); the notice
// carries no other action, so it can never accept anything.
func renderShare(dc notify.Decision) traystate.Notice {
	reason := notify.Words(dc.Reason, reasonMax)
	if reason == "" {
		reason = "(none given)"
	}
	return traystate.Notice{Action: "post", Key: notify.ShareKey(dc.ShareID), Urgent: true, Expire: askLife,
		Title: shareName(dc.Session) + " asks to see your screen", Body: "Its reason: " + reason, URL: "huginn://open"}
}

// dropSharesLocked takes down every share-request notice posted and forgets
// them: the watcher stopped, so nobody can say any more when those requests
// end. mu is held.
func (w *watcher) dropSharesLocked() {
	var keys []string
	for id, posted := range w.offers {
		if posted {
			keys = append(keys, notify.ShareKey(id))
		}
	}
	w.offers = nil
	sort.Strings(keys)
	for _, k := range keys {
		w.noticeLocked(traystate.Notice{Action: "withdraw", Key: k}, "")
	}
}

// shareHandlers: POST /core/shares/stop {"id":"<share id>"} is the tray's
// "Stop sharing with <session>". The tray holds no token: the core asks appd
// to stop that one share with its own (appd's stop, which withholds every
// frame the session was not handed, like every stop). Sent once: the appd
// client tries another address only for a request that never left. The id is
// appd's form of a share id or nothing, so it cannot name another route.
func (d *Daemon) shareHandlers(mux *http.ServeMux) {
	mux.HandleFunc("POST /core/shares/stop", func(w http.ResponseWriter, r *http.Request) {
		var in struct {
			ID string `json:"id"`
		}
		if err := decode(r, &in); err != nil {
			ipc.WriteJSON(w, 400, map[string]string{"error": err.Error()})
			return
		}
		if !notify.ShareIDOK(in.ID) {
			ipc.WriteJSON(w, 400, map[string]string{"error": "not a share id"})
			return
		}
		api := d.apiClient()
		if api == nil {
			ipc.WriteJSON(w, http.StatusServiceUnavailable, map[string]string{"error": "huginn core is not paired with huginn", "kind": "unpaired"})
			return
		}
		ctx, cancel := context.WithTimeout(context.Background(), stopTimeout)
		defer cancel()
		res, err := api.Do(ctx, http.MethodPost, "/v1/shares/"+in.ID+"/stop", nil)
		var se *appd.StatusError
		switch {
		case err == nil, errors.As(err, &se) && res != nil:
			if d.logf != nil {
				d.logf("shares: Stop sharing %s from the tray: appd answered %d", in.ID, res.Status)
			}
			w.Header().Set("Content-Type", "application/json")
			w.WriteHeader(res.Status)
			w.Write(res.Body)
		default:
			if d.logf != nil {
				d.logf("shares: Stop sharing %s from the tray: %v", in.ID, err)
			}
			ipc.WriteJSON(w, http.StatusBadGateway, map[string]string{"error": "reaching huginn: " + err.Error(), "kind": linkKind(err)})
		}
	})
}
