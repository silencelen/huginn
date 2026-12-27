package console

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"path/filepath"
	"reflect"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
	"github.com/charmbracelet/x/ansi"
	"github.com/mattn/go-runewidth"
	"github.com/muesli/termenv"
)

// buddyCore is fakeCore with a server behind it that has a buddy. The sheets in testdata/buddy are as the server draws
// them (server/appd/lib/buddy/frames.js), without the clips the console does not show.
type buddyCore struct {
	t      *testing.T
	sock   string
	mu     sync.Mutex
	view   map[string]any    // GET /v1/buddy; nil: 404
	raw    string            // the same, whatever it is
	sheets map[string]string // by `of`: a file in testdata/buddy, or a body that begins with {
	fails  bool              // nothing is answered but errors
	mute   bool              // nothing is answered at all
	pets   int               // what a touch is answered with, when that is no view
	many   int               // so many sessions instead of fakeCore's
	list   any               // or these
	away   bool              // no list of them can be had
	asked  []string          // what was asked about the buddy
}

func newBuddyCore(t *testing.T) *buddyCore {
	t.Helper()
	c := &buddyCore{t: t, sock: filepath.Join(t.TempDir(), "core.sock"), sheets: map[string]string{"buddy": "stands", "peek": "looks"}}
	c.view = map[string]any{
		"family": "f", "hatched": true, "canHatch": false, "egg": nil, "hush": nil, "lines": []any{},
		"buddy":  map[string]any{"name": "Pim", "generation": 1, "stage": "grown", "mood": map[string]any{"pose": "idle", "mood": "content", "sign": nil}},
		"sheets": map[string]any{"buddy": "stands", "peek": "looks", "egg": nil, "meadow": "m"},
	}
	ln, err := net.Listen("unix", c.sock)
	if err != nil {
		t.Fatal(err)
	}
	behind := fakeCore(t, true)
	to, _ := url.Parse("http://core")
	rest := httputil.NewSingleHostReverseProxy(to)
	rest.Transport = &http.Transport{DialContext: func(ctx context.Context, _, _ string) (net.Conn, error) {
		var d net.Dialer
		return d.DialContext(ctx, "unix", behind)
	}}
	srv := &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !strings.HasPrefix(r.URL.Path, "/appd/v1/buddy") {
			if r.URL.Path == "/appd/v1/sessions" && c.away {
				w.WriteHeader(502)
				return
			}
			if r.URL.Path == "/appd/v1/sessions" && c.list != nil {
				json.NewEncoder(w).Encode(map[string]any{"sessions": c.list})
				return
			}
			if c.many > 0 && r.URL.Path == "/appd/v1/sessions" {
				fmt.Fprint(w, c.sessions())
				return
			}
			rest.ServeHTTP(w, r)
			return
		}
		c.mu.Lock()
		defer c.mu.Unlock()
		c.asked = append(c.asked, r.Method+" "+strings.TrimPrefix(r.URL.RequestURI(), "/appd/v1/buddy"))
		switch of := r.URL.Query().Get("of"); {
		case c.mute:
			panic(http.ErrAbortHandler)
		case c.fails:
			w.WriteHeader(502)
		case r.Method == http.MethodPost && c.pets != 0:
			w.WriteHeader(c.pets)
			fmt.Fprint(w, `{"error":"It is on its way already"}`)
		case c.view == nil && c.raw == "":
			w.WriteHeader(404)
			fmt.Fprint(w, `{"error":"not found"}`)
		case r.URL.Path != "/appd/v1/buddy/sheet" && c.raw != "":
			fmt.Fprint(w, c.raw)
		case r.URL.Path != "/appd/v1/buddy/sheet":
			json.NewEncoder(w).Encode(c.view)
		case c.sheets[of] == "":
			w.WriteHeader(404)
		default:
			fmt.Fprint(w, sheetBody(t, c.sheets[of]))
		}
	})}
	go srv.Serve(ln)
	t.Cleanup(func() { srv.Close() })
	return c
}

func sheetBody(t *testing.T, name string) string {
	if strings.HasPrefix(name, "{") {
		return name
	}
	b, err := os.ReadFile(filepath.Join("testdata", "buddy", name+".json"))
	if err != nil {
		t.Error(err)
	}
	return string(b)
}

// sessions are a list that is longer than any window here.
func (c *buddyCore) sessions() string {
	var all []map[string]any
	for i := range c.many {
		all = append(all, map[string]any{"name": fmt.Sprintf("session-%02d", i), "state": "idle", "title": "Something it is for", "preview": []string{"⎿ done", "ready"}, "activityAt": time.Now().Unix() - 60*int64(i) - 90, "liveModel": "Opus 5.5"})
	}
	b, _ := json.Marshal(map[string]any{"sessions": all})
	return string(b)
}

func (c *buddyCore) set(key string, v any) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.view[key] = v
}

// is changes something of the buddy itself.
func (c *buddyCore) is(key string, v any) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.view["buddy"].(map[string]any)[key] = v
}

func (c *buddyCore) looks(buddy, peek any) {
	c.set("sheets", map[string]any{"buddy": buddy, "peek": peek})
}

// heard is what was asked about the buddy since the last time.
func (c *buddyCore) heard() []string {
	c.mu.Lock()
	defer c.mu.Unlock()
	was := c.asked
	c.asked = nil
	slices.Sort(was)
	return was
}

// says gives it a last line, said so long ago.
func (c *buddyCore) says(text string, ago time.Duration) {
	c.set("lines", []any{map[string]any{"seq": 1, "at": time.Now().Add(-ago - time.Minute).UnixMilli(), "text": "Before that."}, map[string]any{"seq": 2, "at": time.Now().Add(-ago).UnixMilli(), "text": text}})
}

// clock is what the buddy's steps wait for, in the hands of a test.
type clock struct {
	at    time.Time
	waits []time.Duration
	msgs  []tea.Msg
}

// colours is a terminal that can show the buddy, or not.
func colours(t *testing.T, p termenv.Profile) *clock {
	t.Helper()
	for _, k := range []string{"HUGINN_BUDDY", "NO_COLOR", "HUGINN_REDUCED_MOTION", "SSH_CONNECTION", "SSH_TTY"} {
		t.Setenv(k, "")
	}
	t.Setenv("HUGINN_ASCII", "0")
	was, wide := lipgloss.ColorProfile(), runewidth.DefaultCondition.EastAsianWidth
	lipgloss.SetColorProfile(p)
	runewidth.DefaultCondition.EastAsianWidth = false
	c, tick, now := &clock{at: time.Now()}, later, timeNow
	later = func(d time.Duration, msg tea.Msg) tea.Cmd {
		c.waits, c.msgs = append(c.waits, d), append(c.msgs, msg)
		return nil
	}
	timeNow = func() time.Time { return c.at }
	t.Cleanup(func() {
		lipgloss.SetColorProfile(was)
		runewidth.DefaultCondition.EastAsianWidth = wide
		later, timeNow = tick, now
	})
	return c
}

// opens is a console on core at w by h whose first load has landed, all of it.
func opens(t *testing.T, sock string, w, h int, keys ...string) *model {
	t.Helper()
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	m := newModel(ctx, Options{Socket: sock, Proto: "1", Version: "2.3.0", Home: t.TempDir()})
	m.Update(tea.WindowSizeMsg{Width: w, Height: h})
	goes(m, m.fetch())
	types(m, keys...)
	return m
}

// goes runs commands to the end, and those that follow from them.
func goes(m *model, cmds ...tea.Cmd) {
	for len(cmds) > 0 {
		cmd := cmds[0]
		cmds = cmds[1:]
		if cmd == nil {
			continue
		}
		switch msg := cmd().(type) {
		case nil:
		case tea.BatchMsg:
			cmds = append(cmds, msg...)
		default:
			_, next := m.Update(msg)
			cmds = append(cmds, next)
		}
	}
}

func types(m *model, keys ...string) {
	for _, k := range keys {
		msg := tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune(k)}
		switch k {
		case "enter":
			msg = tea.KeyMsg{Type: tea.KeyEnter}
		case "esc":
			msg = tea.KeyMsg{Type: tea.KeyEsc}
		case "down":
			msg = tea.KeyMsg{Type: tea.KeyDown}
		}
		_, cmd := m.Update(msg)
		goes(m, cmd)
	}
}

// strikes lets the time pass until the buddy's next step.
func (c *clock) strikes(t *testing.T, m *model) {
	t.Helper()
	if len(c.msgs) == 0 {
		t.Fatal("it waits for nothing")
	}
	msg := c.msgs[len(c.msgs)-1]
	c.at = c.at.Add(c.waits[len(c.waits)-1])
	_, cmd := m.Update(msg)
	goes(m, cmd)
}

// blocks counts the half blocks on a screen: the raven's are among them, so compare.
func blocks(screen string) int { return strings.Count(screen, "▀") + strings.Count(screen, "▄") }

func plain(screen string) string { return ansi.Strip(screen) }

// without is the same screen of a server that has no buddy.
func without(t *testing.T, c *buddyCore, w, h int, keys ...string) string {
	t.Helper()
	c.mu.Lock()
	view := c.view
	c.view = nil
	c.mu.Unlock()
	defer func() { c.mu.Lock(); c.view = view; c.asked = nil; c.mu.Unlock() }()
	return opens(t, c.sock, w, h, keys...).View()
}

func TestTheBuddyOnTheScreen(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	core.says("Two green runs before noon.", 3*time.Minute)
	golden(t, "buddy-home-100x30", opens(t, core.sock, 100, 30).View())
	golden(t, "buddy-sessions-100x30", opens(t, core.sock, 100, 30, "1").View())
	core.many = 30
	golden(t, "buddy-looks-80x24", opens(t, core.sock, 80, 24, "1").View())
}

// Where there is no room, and without colours, the screens are those of a server without a buddy, to the last byte.
func TestTheScreensWithoutRoomOrColours(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	core.says("Two green runs before noon.", 3*time.Minute)
	for _, keys := range [][]string{nil, {"1"}} {
		if got, want := opens(t, core.sock, 60, 18, keys...).View(), without(t, core, 60, 18, keys...); got != want {
			t.Errorf("%v at 60x18:\n%s\nwant\n%s", keys, got, want)
		}
	}
	golden(t, "buddy-none-60x18", opens(t, core.sock, 60, 18).View())
	t.Setenv("NO_COLOR", "1")
	lipgloss.SetColorProfile(termenv.Ascii)
	golden(t, "buddy-no-color-100x30", opens(t, core.sock, 100, 30).View())
	if got, want := opens(t, core.sock, 100, 30).View(), without(t, core, 100, 30); got != want {
		t.Errorf("with NO_COLOR:\n%s\nwant\n%s", got, want)
	}
}

// Where the buddy cannot be shown, or is not to be, nobody asks for it either.
func TestWhereItIsNotShownItIsNotAskedFor(t *testing.T) {
	for name, set := range map[string]func(){
		"hidden":      func() { t.Setenv("HUGINN_BUDDY", "0") },
		"7-bit":       func() { t.Setenv("HUGINN_ASCII", "1") },
		"16 colours":  func() { lipgloss.SetColorProfile(termenv.ANSI) },
		"no colours":  func() { lipgloss.SetColorProfile(termenv.Ascii) },
		"by NO_COLOR": func() { t.Setenv("NO_COLOR", "1") },
		// The locale's own signs are two columns wide there, and so may blocks be.
		"a Japanese locale": func() { runewidth.DefaultCondition.EastAsianWidth = true },
	} {
		colours(t, termenv.TrueColor)
		core := newBuddyCore(t)
		set()
		m := opens(t, core.sock, 100, 30)
		goes(m, m.fetch())
		types(m, "p", "1", "p")
		if got := core.heard(); len(got) > 0 {
			t.Errorf("%s: it was asked for: %q", name, got)
		}
		if got, want := m.View(), without(t, core, 100, 30, "1"); got != want {
			t.Errorf("%s:\n%s\nwant\n%s", name, got, want)
		}
	}
}

func TestAServerWithoutABuddy(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	core.view = nil
	plain := fakeCore(t, true)
	for _, keys := range [][]string{nil, {"1"}, {"?"}, {"8"}, {"5"}, {"p"}, {"1", "p"}} {
		if got, want := opens(t, core.sock, 100, 30, keys...).View(), opens(t, plain, 100, 30, keys...).View(); got != want {
			t.Errorf("%v:\n%s\nwant\n%s", keys, got, want)
		}
	}
	// It may have one after an update, so it is asked again, with the loads of the minute and not with every change.
	m := opens(t, core.sock, 100, 30)
	core.heard()
	_, cmd := m.Update(changed{})
	goes(m, cmd)
	if got := core.heard(); len(got) > 0 {
		t.Errorf("a change asks a server without a buddy for it: %q", got)
	}
	m.fetchAt = time.Now().Add(-2 * time.Minute)
	goes(m, m.fetch())
	if got := core.heard(); !reflect.DeepEqual(got, []string{"GET ?client=terminal"}) {
		t.Errorf("the load of the minute asks for %q", got)
	}
}

func TestItGoesWithTheLoads(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	m := opens(t, core.sock, 100, 30)
	if got, want := core.heard(), []string{"GET /sheet?of=buddy", "GET ?client=terminal"}; !reflect.DeepEqual(got, want) {
		t.Fatalf("the start asks for %q, want %q", got, want)
	}
	_, cmd := m.Update(changed{})
	goes(m, cmd)
	types(m, "r")
	if got, want := core.heard(), []string{"GET ?client=terminal", "GET ?client=terminal"}; !reflect.DeepEqual(got, want) {
		t.Fatalf("a change and a reload ask for %q, want %q: its pictures are here already", got, want)
	}
	// Another picture is asked for, and one that was here before is not.
	core.sheets["buddy"], core.sheets["peek"] = "asks", ""
	core.looks("asks", nil)
	before := m.View()
	types(m, "r")
	if got, want := core.heard(), []string{"GET /sheet?of=buddy", "GET ?client=terminal"}; !reflect.DeepEqual(got, want) || m.View() == before {
		t.Fatalf("a new picture: %q, want %q", got, want)
	}
	core.looks("stands", "looks")
	types(m, "r")
	if got, want := core.heard(), []string{"GET ?client=terminal"}; !reflect.DeepEqual(got, want) {
		t.Fatalf("a picture seen before: %q, want %q", got, want)
	}
}

// One request at a time, however many changes there are, and one more after it.
func TestChangesDoNotPileUp(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	m := opens(t, core.sock, 100, 30)
	core.heard()
	var cmds []tea.Cmd
	for range 4 {
		cmds = append(cmds, m.askBuddy())
	}
	goes(m, cmds...)
	if got := core.heard(); len(got) != 2 {
		t.Fatalf("four at once are %d requests, want that one and one after it", len(got))
	}
}

// Whoever is there is told to the server: with a key in the last two minutes, and the console was opened by one.
func TestItsPersonIsThereForTwoMinutesAfterAKey(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	m := opens(t, core.sock, 100, 30)
	core.heard()
	for _, c := range []struct {
		since time.Duration
		want  string
	}{{0, "GET ?client=terminal"}, {119 * time.Second, "GET ?client=terminal"}, {2*time.Minute + time.Second, "GET "}, {8 * time.Hour, "GET "}} {
		m.keyAt = time.Now().Add(-c.since)
		goes(m, m.fetch())
		if got := core.heard(); !reflect.DeepEqual(got, []string{c.want}) {
			t.Errorf("%v after the last key: %q, want %q", c.since, got, c.want)
		}
	}
	types(m, "down")
	goes(m, m.fetch())
	if got := core.heard(); !reflect.DeepEqual(got, []string{"GET ?client=terminal"}) {
		t.Errorf("after a key: %q", got)
	}
}

func TestItMovesAsItsSheetSays(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	m := opens(t, core.sock, 100, 30)
	var s sheet
	if err := json.Unmarshal([]byte(sheetBody(t, "stands")), &s); err != nil {
		t.Fatal(err)
	}
	now := s.Clips["now"]
	still := m.View()
	screens := map[float64]string{now[0][0]: still}
	for i := range 2*len(now) + 1 {
		st := now[i%len(now)]
		if len(clock.waits) != i+1 || clock.waits[i] != time.Duration(st[1])*time.Millisecond {
			t.Fatalf("step %d: it waits for %v, want %v ms last of %d", i, clock.waits, st[1], i+1)
		}
		if was, ok := screens[st[0]]; ok && was != m.View() {
			t.Fatalf("step %d: picture %v is not what it was", i, st[0])
		}
		screens[st[0]] = m.View()
		clock.strikes(t, m)
	}
	different := map[string]bool{}
	for _, s := range screens {
		different[s] = true
	}
	if len(different) != len(s.Frames)-5 { // five of them are its answer to a touch
		t.Fatalf("%d different screens, want one for each of its pictures", len(different))
	}
}

// Two minutes after the last key it stands still, in the first picture of its clip, until there is another.
func TestItStandsStillWhenNobodyIsThere(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	m := opens(t, core.sock, 100, 30)
	still := m.View()
	clock.strikes(t, m)
	if m.View() == still {
		t.Fatal("it does not move")
	}
	m.keyAt = time.Now().Add(-2*time.Minute - time.Second)
	waits := len(clock.waits)
	clock.strikes(t, m)
	if m.View() != still || len(clock.waits) != waits {
		t.Fatalf("it goes on without anybody (%d waits after %d)", len(clock.waits), waits)
	}
	m.Update(tick{})
	if len(clock.waits) != waits {
		t.Fatal("the console's own clock has it move")
	}
	types(m, "down", "up")
	if len(clock.waits) != waits+1 {
		t.Fatalf("a key has it move again, once: %d waits after %d", len(clock.waits), waits)
	}
	clock.strikes(t, m)
	if m.View() == still {
		t.Fatal("it does not move again")
	}
}

// On the other screens it is not there, and nothing waits for it.
func TestItIsOnHomeAndOnTheSessions(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	for _, k := range []string{"2", "3", "4", "5", "6", "7", "9", ":"} {
		if got, want := opens(t, core.sock, 100, 30, k).View(), without(t, core, 100, 30, k); got != want {
			t.Errorf("screen %s is not as it is without a buddy:\n%s\nwant\n%s", k, got, want)
		}
	}
	m := opens(t, core.sock, 100, 30, "2")
	clock.strikes(t, m)
	waits := len(clock.waits)
	types(m, "r")
	if len(clock.waits) != waits {
		t.Error("it moves where nobody can see it")
	}
	types(m, "1")
	if len(clock.waits) != waits+1 || blocks(m.View()) == 0 {
		t.Errorf("it is not back with the sessions: %d waits after %d", len(clock.waits), waits)
	}
}

func TestPIsForPetting(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	m := opens(t, core.sock, 100, 30)
	m.buddy.rate = 1 << 30 // a line with room for every step
	still := m.View()
	clock.strikes(t, m)
	core.heard()
	before := len(clock.waits)
	types(m, "p")
	if got := core.heard(); !reflect.DeepEqual(got, []string{"POST /pet"}) {
		t.Fatalf("p asks for %q", got)
	}
	var s sheet
	json.Unmarshal([]byte(sheetBody(t, "stands")), &s)
	seen := map[string]bool{}
	for i, st := range s.Clips["petted"] {
		if got := clock.waits[before+i:]; len(got) != 1 || got[0] != time.Duration(st[1])*time.Millisecond {
			t.Fatalf("step %d of petting waits for %v, want %v ms", i, got, st[1])
		}
		seen[m.View()] = true
		clock.strikes(t, m)
	}
	if len(seen) < 3 {
		t.Errorf("petting shows %d screens", len(seen))
	}
	if m.View() != still || clock.waits[len(clock.waits)-1] != time.Duration(s.Clips["now"][0][1])*time.Millisecond {
		t.Error("after its answer it does not go on from the beginning")
	}
	// Seen every time, told to the server once in a while.
	types(m, "p", "p", "p")
	if got := core.heard(); len(got) != 0 {
		t.Errorf("a moment later: %q", got)
	}
	if !seen[m.View()] {
		t.Error("it does not answer the next one")
	}
	m.buddy.petAt = time.Now().Add(-4 * time.Second)
	types(m, "p", "1", "p")
	if got := core.heard(); !reflect.DeepEqual(got, []string{"POST /pet"}) {
		t.Errorf("four seconds later: %q", got)
	}
}

// Its answer is the whole of what there is to know: a new picture comes with it, and waits until it has had its hop.
func TestTheAnswerToPetting(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	m := opens(t, core.sock, 100, 30)
	core.says("That was nice.", 0)
	core.looks("asks", nil)
	core.sheets["buddy"] = "asks"
	types(m, "p")
	hop := m.View()
	if !strings.Contains(plain(hop), "That was nice.") {
		t.Errorf("what it says to that is not there:\n%s", plain(hop))
	}
	if b := m.buddy; b.shown.stands.key != "stands" {
		t.Error("another picture cuts its hop short")
	}
	for range 6 {
		clock.strikes(t, m)
	}
	if b := m.buddy; b.shown.stands.key != "asks" {
		t.Errorf("and it is not there afterwards")
	}
}

// A touch that is refused says why, as in the apps, and takes nobody away. When
// that is about something this console did not know yet, it looks again.
func TestATouchThatIsRefused(t *testing.T) {
	colours(t, termenv.TrueColor)
	for status, want := range map[int][]string{http.StatusConflict: {"GET ?client=terminal", "POST /pet"}, http.StatusNotFound: {"POST /pet"}, http.StatusInternalServerError: {"POST /pet"}} {
		core := newBuddyCore(t)
		m := opens(t, core.sock, 100, 30)
		core.heard()
		core.pets = status
		types(m, "p")
		if got := core.heard(); !reflect.DeepEqual(got, want) {
			t.Errorf("%d: it asks for %q, want %q", status, got, want)
		}
		if got := plain(m.View()); !strings.Contains(got, "It is on its way already") {
			t.Errorf("%d: it does not say why:\n%s", status, got)
		}
		if _, ok := m.buddyPlace(); !ok {
			t.Errorf("%d: it is gone", status)
		}
	}
	core := newBuddyCore(t)
	m := opens(t, core.sock, 100, 30)
	core.mute = true
	types(m, "p")
	if got := plain(m.View()); !strings.Contains(got, "the server did not answer") || strings.Contains(got, "http") {
		t.Errorf("no answer at all:\n%s", got)
	}
}

// One whose sheet has no answer to a touch does once more what it is doing.
func TestPettingOneThatHasNoAnswer(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	var s sheet
	json.Unmarshal([]byte(sheetBody(t, "stands")), &s)
	s.Clips = map[string][][]float64{clipNow: s.Clips[clipNow][:2]}
	b, _ := json.Marshal(s)
	core.sheets["buddy"] = string(b)
	m := opens(t, core.sock, 100, 30)
	still := m.View()
	clock.strikes(t, m)
	types(m, "p")
	for i := range 5 {
		if got := m.View(); (got == still) != (i%2 == 0) {
			t.Fatalf("step %d after the touch:\n%s", i, plain(got))
		}
		clock.strikes(t, m)
	}
}

// ended is what the console hears of an attach that is over.
func ended(cmd tea.Cmd, err error) tea.Msg {
	exec := reflect.New(reflect.TypeOf(cmd())).Elem()
	exec.Set(reflect.ValueOf(cmd()))
	fn := exec.FieldByName("fn")
	return reflect.NewAt(fn.Type(), fn.Addr().UnsafePointer()).Elem().Interface().(tea.ExecCallback)(err)
}

// The end of an attach is somebody's doing when the session is still there: they
// have just detached, with keys the console did not see. One that has ended, or
// that went away with its server, ends the attach with nobody there.
func TestTheEndOfAnAttach(t *testing.T) {
	t.Setenv("HUGINN_HOST", "192.0.2.10")
	row := func(name string, born int64) map[string]any {
		return map[string]any{"name": name, "state": "idle", "createdAt": born, "activityAt": time.Now().Unix()}
	}
	before := []any{row("main", 1000), row("build", 2000)}
	for _, c := range []struct {
		what  string
		name  string
		err   error
		after []any // the lists that come after it, one by one; nil: none can be had
		want  string
	}{
		{"somebody detached", "build", nil, []any{before}, "GET ?client=terminal"},
		{"and stopped it while it was reconnecting", "build", errStopped, []any{before}, "GET ?client=terminal"},
		{"from one that the attach has made", "new-one", nil, []any{append([]any{row("new-one", 3000)}, before...)}, "GET ?client=terminal"},
		{"the session has ended", "build", nil, []any{[]any{row("main", 1000)}}, "GET "},
		{"all of them have", "build", nil, []any{[]any{}}, "GET "},
		{"the server was started again, with one of that name", "build", nil, []any{[]any{row("build", 4000)}}, "GET "},
		{"the server is away, and then it is not there any more", "build", nil, []any{nil, []any{row("main", 1000)}}, "GET "},
		{"the attach has failed", "build", errors.New("ssh is not there"), []any{before}, "GET "},
	} {
		clock := colours(t, termenv.TrueColor)
		core := newBuddyCore(t)
		core.list = before
		m := opens(t, core.sock, 100, 30, "1")
		over := ended(m.attachTo(c.name, false), c.err)
		early := m.fetch()() // on its way since before the end, and it knows all of them
		m.keyAt = time.Now().Add(-time.Hour)
		clock.strikes(t, m)
		core.heard()
		waits := len(clock.waits)
		_, cmd := m.Update(over)
		_, look := m.Update(early)
		goes(m, look)
		for i, list := range c.after {
			core.list, core.away = list, list == nil
			if i > 0 {
				cmd = m.fetch()
			}
			goes(m, cmd)
		}
		got := core.heard()
		if len(got) == 0 || got[len(got)-1] != c.want {
			t.Errorf("%s: it says %q, want %q last", c.what, got, c.want)
		}
		if moves := len(clock.waits) > waits; moves != (c.want == "GET ?client=terminal") {
			t.Errorf("%s: the buddy moves: %v", c.what, moves)
		}
	}
}

// One that looks over an edge has no hop: it answers with the clip it has.
func TestPettingOneThatLooksOverAnEdge(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	core.many = 30
	m := opens(t, core.sock, 80, 24, "1")
	m.buddy.rate = 1 << 30 // a line with room for every step
	still := m.View()
	n := len(clock.waits)
	types(m, "p")
	if m.View() == still || len(clock.waits) != n+1 {
		t.Fatal("it does not answer")
	}
	var s sheet
	json.Unmarshal([]byte(sheetBody(t, "looks")), &s)
	for range s.Clips["walk"] {
		clock.strikes(t, m)
	}
	if m.View() != still {
		t.Fatal("it does not go on")
	}
}

// p is petting only where the buddy is, and what it always was everywhere else.
func TestWhereThereIsNobodyToPet(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	for _, c := range []struct {
		what string
		w, h int
		keys []string
	}{
		{"no room", 60, 18, []string{"p"}},
		{"another screen", 100, 30, []string{"5", "p"}},
		{"the rounds, where it pauses one", 100, 30, []string{"4", "p"}},
		{"a name is typed", 100, 30, []string{"1", "n", "p"}},
		{"a filter is typed", 100, 30, []string{"1", "/", "p"}},
		{"the palette", 100, 30, []string{":", "p"}},
	} {
		opens(t, core.sock, c.w, c.h, c.keys...)
		if got := core.heard(); len(got) == 0 || slices.Contains(got, "POST /pet") {
			t.Errorf("%s: %q", c.what, got)
		}
	}
}

func TestTheKeysNameItWhileItIsThere(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	foot := func(m *model) string {
		all := strings.Split(plain(m.View()), "\n")
		return strings.Join(all[len(all)-2:], "\n")
	}
	if got := foot(opens(t, core.sock, 100, 30)); !strings.Contains(strings.Split(got, "\n")[0], "p pet Pim") {
		t.Errorf("home does not name it in the line of keys:\n%s", got)
	}
	// On a narrow window that line is full, and it is in the next one.
	if got := foot(opens(t, core.sock, 80, 24, "1")); !strings.Contains(got, "p pet Pim") || !strings.Contains(got, ": go to /") || !strings.Contains(got, "same as: huginn ls") {
		t.Errorf("the sessions do not name it, or something else is gone for it:\n%s", got)
	}
	core.is("name", "Abcdefghijklmnopqrstuvwx") // the longest there is
	if got := foot(opens(t, core.sock, 100, 30)); !strings.Contains(got, "p pet Abcdefghijklmnopqrstuvwx") {
		t.Errorf("a long name is cut:\n%s", got)
	}
	core.is("name", "Pim")
	for name, m := range map[string]*model{
		"no room":                 opens(t, core.sock, 60, 18),
		"another screen":          opens(t, core.sock, 100, 30, "5"),
		"something else is typed": opens(t, core.sock, 100, 30, "1", "/"),
	} {
		if strings.Contains(plain(m.View()), "p pet") {
			t.Errorf("%s: it is named all the same:\n%s", name, plain(m.View()))
		}
	}
	// The help has its line on a window of any height, and loses no other for it.
	with, bare := opens(t, core.sock, 100, 30, "?"), opens(t, fakeCore(t, true), 100, 30, "?")
	for h := 24; h < 32; h++ {
		with.Update(tea.WindowSizeMsg{Width: 100, Height: h})
		bare.Update(tea.WindowSizeMsg{Width: 100, Height: h})
		help := plain(with.View())
		if !strings.Contains(help, "p           pet Pim") {
			t.Errorf("the help does not name it on %d rows:\n%s", h, help)
		}
		for _, l := range strings.Split(plain(bare.View()), "\n") {
			if l = strings.TrimSpace(l); !strings.Contains(help, l) {
				t.Errorf("on %d rows the help has no room for %q any more", h, l)
			}
		}
	}
	if help := plain(opens(t, core.sock, 60, 18, "?").View()); strings.Contains(help, "Pim") {
		t.Errorf("the help names it where it cannot be:\n%s", help)
	}
}

func TestWhatItSaidLast(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	said := func() string { return plain(opens(t, core.sock, 100, 30).View()) }
	core.says("Two green runs before noon. I counted them twice.", 9*time.Minute)
	if got := said(); !strings.Contains(got, "Two green runs before noon. I") || !strings.Contains(got, "counted them twice.") || strings.Contains(got, "Before that") {
		t.Errorf("its last line is not there:\n%s", got)
	}
	core.says("Two green runs before noon.", 11*time.Minute)
	if got := said(); strings.Contains(got, "Two green") {
		t.Errorf("it says for ten minutes what it has said:\n%s", got)
	}
	// As in the apps: one whose clock is behind still shows it, and being asked for quiet takes back nothing.
	core.says("Two green runs before noon.", -5*time.Minute)
	core.set("hush", map[string]any{"until": time.Now().Add(time.Hour).UnixMilli()})
	core.set("idea", map[string]any{"seq": 3, "at": time.Now().UnixMilli(), "text": "May I paint the roof?", "size": "meal"})
	if got := said(); !strings.Contains(got, "Two green") || strings.Contains(got, "paint the roof") {
		t.Errorf("hushed:\n%s", got)
	}
	core.says("  ", 0)
	if got, want := said(), 0; strings.Count(got, "Before that") != want {
		t.Errorf("an empty line is none:\n%s", got)
	}
	// It is over while the console is open, too.
	core.says("Two green runs before noon.", 9*time.Minute)
	m := opens(t, core.sock, 100, 30)
	m.buddy.view.Lines[1].At -= 2 * time.Minute.Milliseconds()
	if strings.Contains(plain(m.View()), "Two green") {
		t.Error("an old line stays")
	}
}

func TestAnEggAndAJourney(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	core.view["hatched"], core.view["canHatch"], core.view["buddy"] = false, true, nil
	core.looks(nil, nil)
	core.set("sheets", map[string]any{"buddy": nil, "peek": nil, "egg": "egg"})
	core.sheets = map[string]string{"egg": "egg"}
	m := opens(t, core.sock, 100, 30)
	egg := m.View()
	if got := core.heard(); !reflect.DeepEqual(got, []string{"GET /sheet?of=egg", "GET ?client=terminal"}) {
		t.Errorf("for an egg it asks for %q", got)
	}
	if !strings.Contains(plain(egg), "An egg is waiting.") || !strings.Contains(plain(egg), "It can hatch in the app.") || blocks(egg) <= blocks(without(t, core, 100, 30)) {
		t.Errorf("there is no egg:\n%s", plain(egg))
	}
	types(m, "p")
	if got := core.heard(); len(got) > 0 || strings.Contains(plain(m.View()), "p pet") {
		t.Errorf("an egg is petted: %q", got)
	}
	clock.strikes(t, m)
	if m.View() == egg {
		t.Error("the egg does not move")
	}
	// It hatches in the app.
	core.view["hatched"], core.view["canHatch"] = true, false
	core.set("buddy", map[string]any{"name": "Pim", "mood": map[string]any{"pose": "idle"}})
	core.sheets = map[string]string{"buddy": "stands", "peek": "looks"}
	core.looks("stands", "looks")
	types(m, "r")
	if got := plain(m.View()); strings.Contains(got, "egg") || !strings.Contains(got, "p pet Pim") {
		t.Errorf("it has hatched:\n%s", got)
	}
	// It is on a journey: a sign stands at its place, and there is nobody to pet.
	core.is("mood", map[string]any{"pose": "away"})
	core.sheets = map[string]string{"buddy": "sign"}
	core.looks("sign", nil)
	types(m, "r")
	core.heard()
	here := blocks(m.View())
	types(m, "p")
	if got := core.heard(); len(got) > 0 || strings.Contains(plain(m.View()), "Pim") || here <= blocks(without(t, core, 100, 30)) {
		t.Errorf("a sign should stand there and nothing else (%q):\n%s", got, plain(m.View()))
	}
}

// Names and lines are the server's: what a terminal acts on never gets there, and neither breaks the screen.
func TestItsWordsAreData(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	for _, evil := range []string{"\x1b[2J\x1b[H", "a\nb\r\nc", "\x1b]52;c;eA==\x07", "\u009b31mred", strings.Repeat("long ", 400), strings.Repeat("x", 5000), "日本語の名前がここにあります。日本語の名前がここにあります。", "\t\t", "\u202e", "é\u0301\u0301", "👩‍👩‍👧‍👦 family"} {
		core.is("name", evil)
		core.says(evil, 0)
		for _, keys := range [][]string{nil, {"1"}, {"?"}} {
			m := opens(t, core.sock, 100, 30, keys...)
			for _, size := range [][2]int{{60, 18}, {80, 24}, {100, 30}, {200, 50}} {
				m.Update(tea.WindowSizeMsg{Width: size[0], Height: size[1]})
				screen := m.View()
				if n := strings.Count(screen, "\n") + 1; n != size[1] {
					t.Fatalf("%q at %v: %d lines", evil, size, n)
				}
				for y, l := range strings.Split(screen, "\n") {
					if w := lipgloss.Width(l); w > size[0] {
						t.Fatalf("%q at %v: line %d is %d wide", evil, size, y, w)
					}
					if rest := ansi.Strip(l); strings.ContainsFunc(rest, func(r rune) bool { return r < 0x20 || r >= 0x7f && r < 0xa0 }) {
						t.Fatalf("%q at %v: a control code in line %d: %q", evil, size, y, rest)
					}
				}
			}
		}
	}
}

// Whatever comes instead of a buddy, the console is there.
func TestAnswersThatAreNoBuddy(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	want := without(t, core, 100, 30)
	for _, raw := range []string{`[]`, `"x"`, `{}`, `null`, `{"buddy":7}`, `{"buddy":{"name":7},"sheets":[]}`, `{"buddy":{},"sheets":{"buddy":7}}`, `<html>`, `{"buddy":{"name":"Pim"},"sheets":{"buddy":"gone"}}`} {
		core.raw, core.sheets = raw, map[string]string{}
		if got := opens(t, core.sock, 100, 30).View(); got != want {
			t.Errorf("%s changes the screen:\n%s", raw, plain(got))
		}
	}
	core.raw = ""
	for _, bad := range []string{`{"key":"stands"}`, `{"key":"stands","size":32,"frames":[[]],"clips":{"now":[]}}`, `{"key":"stands","size":0,"frames":[["r"]],"clips":{"now":[[0,1]]}}`, `{"key":"stands","size":32,"frames":[["r"]],"palette":{"r":"#ffffff"},"clips":{"now":[[4,100]]}}`, `{"size":32,"frames":[["r"]],"clips":{"now":"x"}}`, `{`} {
		core.sheets = map[string]string{"buddy": bad, "peek": bad}
		if got := opens(t, core.sock, 100, 30).View(); got != want {
			t.Errorf("the sheet %s changes the screen:\n%s", bad, plain(got))
		}
	}
}

// A server that does not answer changes nothing: the last picture stays, and nobody hears of an older answer.
func TestTheLastPictureStays(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	m := opens(t, core.sock, 100, 30)
	was := blocks(m.View())
	core.fails = true
	goes(m, m.askBuddy())
	if blocks(m.View()) != was {
		t.Error("it is gone with the first request that fails")
	}
	core.fails = false
	core.looks("another", "looks")
	core.sheets["buddy"] = ""
	goes(m, m.askBuddy())
	if blocks(m.View()) != was {
		t.Error("a picture that cannot be had takes the last one away")
	}
	core.is("name", "Newer")
	core.sheets["buddy"] = "stands"
	core.looks("stands", "looks")
	late := buddyMsg{n: m.buddy.asked, view: *m.buddy.view}
	goes(m, m.askBuddy())
	m.Update(late)
	if m.buddy.view.Buddy.Name != "Newer" {
		t.Error("an older answer takes the place of a newer one")
	}
	core.view = nil
	goes(m, m.askBuddy())
	if blocks(m.View()) >= was {
		t.Error("a server without a buddy any more still shows one")
	}
}

// At every size people have, with one session and with thirty: each word is where it is without a buddy.
func TestItCoversNothingOnAnyScreen(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	core.says("I would like to paint our house by night, with the lanterns in the tree and the old one up there.", 0)
	shown := map[string]string{}
	for _, many := range []int{1, 5, 30} {
		core.many = many
		for _, keys := range [][]string{nil, {"1"}, {"1", "down", "down"}} {
			core.mu.Lock()
			view := core.view
			core.view = nil
			core.mu.Unlock()
			bare := opens(t, core.sock, 100, 30, keys...)
			core.view = view
			for _, sheet := range []string{"stands", "asks"} {
				core.sheets["buddy"] = sheet
				core.looks(sheet, "looks")
				m := opens(t, core.sock, 100, 30, keys...)
				for _, size := range [][2]int{{60, 18}, {80, 24}, {100, 30}, {120, 40}, {200, 50}} {
					name := fmt.Sprintf("%dx%d, %d sessions, %s, keys %q", size[0], size[1], many, sheet, keys)
					m.Update(tea.WindowSizeMsg{Width: size[0], Height: size[1]})
					bare.Update(tea.WindowSizeMsg{Width: size[0], Height: size[1]})
					before, after := newGlass(t, size[0], size[1]), newGlass(t, size[0], size[1])
					before.Write([]byte(strings.ReplaceAll(bare.View(), "\n", "\r\n")))
					after.Write([]byte(strings.ReplaceAll(m.View(), "\n", "\r\n")))
					for y, row := range before.cells {
						for x, c := range row {
							if c.text != " " && after.cells[y][x] != c {
								t.Fatalf("%s: row %d, column %d was %q and is %q\n%s", name, y, x, c.text, after.cells[y][x].text, plain(m.View()))
							}
						}
					}
					if pl, ok := m.buddyPlace(); ok {
						shown[name] = pl.p.key
					}
				}
			}
		}
	}
	for name, want := range map[string]string{
		"100x30, 1 sessions, stands, keys []":       "stands",
		"100x30, 30 sessions, stands, keys []":      "stands",
		"100x30, 1 sessions, asks, keys [\"1\"]":    "asks",
		"100x30, 30 sessions, stands, keys [\"1\"]": "looks",
		"120x40, 30 sessions, stands, keys [\"1\"]": "looks",
		"200x50, 30 sessions, stands, keys [\"1\"]": "stands",
		"80x24, 1 sessions, stands, keys [\"1\"]":   "stands",
		"80x24, 30 sessions, stands, keys [\"1\"]":  "looks",
		"60x18, 1 sessions, stands, keys []":        "",
	} {
		if shown[name] != want {
			t.Errorf("%s: %q is there, want %q", name, shown[name], want)
		}
	}
}

func TestTheSettingsSayWhetherItIsShown(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	row := func(m *model) string {
		types(m, "8")
		for _, l := range strings.Split(plain(m.View()), "\n") {
			if strings.HasPrefix(l, "   buddy") {
				return strings.TrimSpace(l)
			}
		}
		return ""
	}
	if got, want := row(opens(t, core.sock, 100, 30)), "buddy                     shown  HUGINN_BUDDY=0 hides it"; got != want {
		t.Errorf("got %q, want %q", got, want)
	}
	t.Setenv("HUGINN_BUDDY", "0")
	if got, want := row(opens(t, core.sock, 100, 30)), "buddy                     hidden  HUGINN_BUDDY=0"; got != want {
		t.Errorf("got %q, want %q", got, want)
	}
	t.Setenv("HUGINN_BUDDY", "")
	core.raw = `{"buddy":{"name":"Pim"},"sheets":{}}`
	if got := row(opens(t, core.sock, 100, 30)); got != "" {
		t.Errorf("one without a picture: %q", got)
	}
	core.view, core.raw = nil, ""
	if got := row(opens(t, core.sock, 100, 30)); got != "" {
		t.Errorf("a server without one: %q", got)
	}
}

// Whoever wants no motion has it standing there; petting it is answered by another picture, which stays as long as the hop.
func TestWithoutMotionItStandsThere(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	t.Setenv("HUGINN_REDUCED_MOTION", "1")
	core := newBuddyCore(t)
	m := opens(t, core.sock, 100, 30)
	still := m.View()
	types(m, "down", "up")
	if len(clock.waits) != 0 || blocks(still) <= blocks(without(t, core, 100, 30)) {
		t.Fatalf("it moves, or is not there: %v", clock.waits)
	}
	core.heard()
	types(m, "p")
	if got := core.heard(); !reflect.DeepEqual(got, []string{"POST /pet"}) || m.View() == still || !reflect.DeepEqual(clock.waits, []time.Duration{1120 * time.Millisecond}) {
		t.Fatalf("petted it asks for %q and waits for %v", got, clock.waits)
	}
	clock.strikes(t, m)
	if m.View() != still || len(clock.waits) != 1 {
		t.Fatal("it does not go back to standing there")
	}
}

// Through the renderer, with the clocks as they are: while it moves nothing is written but its own cells.
func TestItsMovingCostsLittle(t *testing.T) {
	tick := later
	colours(t, termenv.TrueColor)
	later, timeNow = tick, time.Now
	core := newBuddyCore(t)
	g := newGlass(t, 100, 30)
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	m := newModel(ctx, Options{Socket: core.sock, Proto: "1", Version: "2.3.0", Home: t.TempDir()})
	runs(t, g, m)
	for end := time.Now().Add(5 * time.Second); !strings.Contains(strings.Join(g.shows(), ""), "t{2;116;125;119  }"); time.Sleep(5 * time.Millisecond) {
		if time.Now().After(end) {
			t.Fatal("the console does not come up")
		}
	}
	for end := time.Now().Add(5 * time.Second); strings.Count(strings.Join(g.shows(), ""), "<2;") < 200; time.Sleep(5 * time.Millisecond) {
		if time.Now().After(end) {
			t.Fatal("the buddy does not come")
		}
	}
	time.Sleep(50 * time.Millisecond)
	g.mu.Lock()
	g.touched, g.bytes = map[[2]int]bool{}, 0
	g.mu.Unlock()
	time.Sleep(time.Second)
	g.mu.Lock()
	defer g.mu.Unlock()
	if len(g.touched) < 20 {
		t.Fatalf("it does not move: %d cells", len(g.touched))
	}
	for c := range g.touched {
		if c[1] < 66 || c[0] < 11 || c[0] > 27 {
			t.Fatalf("row %d, column %d is written while only the buddy moves", c[0], c[1])
		}
	}
	if g.bytes > 9000 {
		t.Errorf("a second of moving is %d bytes", g.bytes)
	}
}

// What a proxy says when the server behind it is gone is a whole page. The
// screen stays as high as its window, with the keys on it and what it begins with.
func TestAnErrorLongerThanTheWindow(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	for _, size := range [][2]int{{60, 18}, {80, 24}, {100, 30}} {
		m := opens(t, core.sock, size[0], size[1])
		_, there := m.buddyPlace()
		for _, rows := range []int{1, 5, 13, 14, 15, 16, 20, 24, 40, 200} {
			m.Update(buddyMsg{pet: true, err: &apiError{Status: http.StatusBadGateway, Msg: "Bad Gateway" + strings.Repeat("\na row of it", rows)}})
			screen := plain(m.View())
			if n := strings.Count(screen, "\n") + 1; n != size[1] {
				t.Errorf("%d rows on a window of %d, for an error of %d", n, size[1], rows+1)
			}
			if !strings.Contains(screen, "q quit") || !strings.Contains(screen, "Bad Gateway") || !strings.HasPrefix(screen, " (") {
				t.Errorf("%v, an error of %d rows:\n%s", size, rows+1, screen)
			}
		}
		m.say("", true)
		if _, ok := m.buddyPlace(); ok != there {
			t.Errorf("%v: when it is gone the buddy is there: %v, before it: %v", size, ok, there)
		}
	}
}
