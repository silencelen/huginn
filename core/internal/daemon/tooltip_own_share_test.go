package daemon

import (
	"encoding/json"
	"io"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/silencelen/huginn/core/internal/traystate"
)

// L5 (checker, LOW): the tooltip's words come from the FIRST live share only.
// With an older share from another device listed first, the share bound to
// this desktop app is folded into "and 1 more": the person at this machine is
// never told by the core's tray that THEIR screen is being captured
// (CONTRACT: every tray's tooltip says that sharing is on).
func TestCheckTooltipSaysYourScreenWhenThisDesktopSharesSecond(t *testing.T) {
	phone := clientJSON("android-7f3a", "android", "Phone")
	own := clientJSON(ownDesktop, "desktop", "Laptop")
	s := summarizeFor(digestOf(t, `{"shares":[`+
		shareJSONBy(shareA, "main", "live", "", phone)+`,`+
		shareJSONBy(shareB, "docs", "live", "", own)+`]}`), ownDesktop)
	if !strings.Contains(s.Tooltip, "your screen") {
		t.Fatalf("this desktop shares its screen with docs, yet the tooltip says %q", s.Tooltip)
	}
}

// L5 (checker, LOW): the id is learned from the app's next proxied call, but
// the summary already published is not drawn again: after a core restart the
// first digest (id not known yet) leaves "Laptop is sharing its screen" in
// the tooltip until appd happens to send another digest (an idle watch sends
// no frame, so none may come for a long time).
func TestCheckLearningTheAppIDRedrawsTheTooltip(t *testing.T) {
	front, _, d := shareRig(t)
	ev := subscribe(t, front, "")
	d.watch.digest(digestOf(t, `{"shares":[`+shareJSONBy(shareA, "main", "live", "", clientJSON(ownDesktop, "desktop", "Laptop"))+`]}`))
	first := ev.next(traystate.EventTray, 2*time.Second)
	if !strings.Contains(first, "Laptop is sharing its screen with main") {
		t.Fatalf("before the app's id is known: %s", first)
	}
	req, _ := http.NewRequest(http.MethodGet, front.URL+"/appd/v1/status", nil)
	req.Header.Set("X-Huginn-Client", ownDesktop)
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	io.Copy(io.Discard, res.Body)
	res.Body.Close()
	if d.watch.desktop() != ownDesktop {
		t.Fatalf("the app's id was not learned")
	}
	data := ev.next(traystate.EventTray, 2*time.Second)
	if data == "" {
		t.Fatalf("the app's id is known, but no summary was drawn again: the tray still reads the first one, %s", first)
	}
	var s traystate.Summary
	json.Unmarshal([]byte(data), &s)
	if !strings.HasPrefix(s.Tooltip, "Sharing your screen with main") {
		t.Fatalf("the app's id is known, but the tray reads %q", s.Tooltip)
	}
}
