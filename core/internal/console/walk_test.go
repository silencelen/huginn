package console

import (
	"context"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"reflect"
	"runtime"
	"strings"
	"sync"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
	"github.com/charmbracelet/x/ansi"
	"github.com/muesli/termenv"
)

// A core whose server can go away and come back, and whose answers a test can
// change while the console is open.
type standIn struct {
	t    *testing.T
	sock string
	mu   sync.Mutex
	body map[string]string // by "GET /v1/..." without the query
	code map[string]int
	away bool
	sent []string // what was asked for with a body, "POST /v1/... {json}"
}

const awayAnswer = `{"error":"reaching huginn: dial tcp 192.0.2.7:8787: connect: connection refused","kind":"unreachable"}`

func newStandIn(t *testing.T) *standIn {
	t.Helper()
	s := &standIn{t: t, sock: filepath.Join(t.TempDir(), "core.sock"), code: map[string]int{}, body: map[string]string{
		"GET /core/status": `{"version":"2.3.0","paired":true,"url":"https://huginn.example.net:8787","tray":false,
			"device":{"status":{"enabled":true,"enrolled":true,"note":"Waiting for work"},"settings":{"name":"laptop","scope":"work"}}}`,
		"GET /v1/status": `{"host":"nest","appdVersion":"3.32.0","uptimeSec":100,"load":[0.5],"claude":"2.1.306","disk":{"free":"9G","usedPercent":"9%"},
			"headroom":{"worstPercent":66.4,"worstLabel":"Current week","mode":"auto"}}`,
		"GET /v1/sessions": fmt.Sprintf(`{"sessions":[{"name":"main","state":"idle","title":"Inbox","contextPercent":null,"pendingSends":0,"activityAt":%d},
			{"name":"notes","state":"attention","title":"Release notes","contextPercent":41.6,"pendingSends":1,"activityAt":%[1]d}]}`, time.Now().Unix()-60),
		"GET /v1/devices": `{"devices":[{"id":"d1","name":"laptop","platform":"linux","scope":"work","online":true,"version":"2.3.0"}]}`,
		"GET /v1/headroom": fmt.Sprintf(`{"accounts":{"a1":{"email":"alex@example.net","live":true,"windows":{
			"session":{"percent":3.4,"resetsAt":%q,"label":"Current session"},"weekly_all":{"percent":66,"resetsAt":%[1]q,"label":"Current week, all models"},"weekly_opus":null}}},"sentinels":{"STOP":null},"held":[]}`,
			time.Now().Add(23*time.Hour+59*time.Minute+30*time.Second).UTC().Format(time.RFC3339)),
		"GET /v1/chats":    `{"chats":[{"id":"c1","title":"Budget","mode":"ask"}]}`,
		"GET /v1/projects": `{"projects":[{"id":"p1","name":"website","kind":"software","status":"active"}]}`,
		"GET /v1/rounds":   `{"rounds":[{"id":"r1","title":"Morning","enabled":true,"cadence":"Daily"}]}`,
		"GET /v1/archive":  `{"archives":[{"id":"a1","title":"","tmuxName":"old-router","model":"Opus 5.5","archivedAt":1}]}`,
	}}
	ln, err := net.Listen("unix", s.sock)
	if err != nil {
		t.Fatal(err)
	}
	srv := &http.Server{Handler: s}
	go srv.Serve(ln)
	t.Cleanup(func() { srv.Close() })
	return s
}

func (s *standIn) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	what := r.Method + " " + strings.TrimPrefix(r.URL.Path, "/appd")
	raw, _ := io.ReadAll(r.Body)
	s.mu.Lock()
	body, known, code, away := s.body[what], s.body[what] != "", s.code[what], s.away && strings.HasPrefix(r.URL.Path, "/appd/")
	if r.Method != http.MethodGet {
		s.sent = append(s.sent, strings.TrimSpace(what+" "+string(raw)))
	}
	s.mu.Unlock()
	switch {
	case away:
		w.WriteHeader(http.StatusBadGateway)
		body = awayAnswer
	case code != 0:
		w.WriteHeader(code)
	case !known && r.Method != http.MethodGet:
		body = `{"ok":true}`
	case !known:
		w.WriteHeader(http.StatusNotFound)
		body = `{"error":"not found"}`
	}
	io.WriteString(w, body)
}

func (s *standIn) set(what, body string, code ...int) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.body[what] = body
	if s.code[what] = 0; len(code) > 0 {
		s.code[what] = code[0]
	}
}

func (s *standIn) goes(away bool) { s.mu.Lock(); s.away = away; s.mu.Unlock() }

func (s *standIn) took() []string {
	s.mu.Lock()
	defer s.mu.Unlock()
	all := s.sent
	s.sent = nil
	return all
}

// open is the console on this core, loaded.
func (s *standIn) open(w, h int) *model {
	s.t.Helper()
	for _, k := range []string{"HUGINN_ASCII", "NO_COLOR", "HUGINN_HOST"} {
		s.t.Setenv(k, "")
		os.Unsetenv(k)
	}
	s.t.Setenv("LC_ALL", "C.UTF-8")
	s.t.Setenv("HUGINN_BUDDY", "0")
	m := newModel(context.Background(), Options{Socket: s.sock, Proto: "1", Version: "2.3.0", Home: s.t.TempDir()})
	m.turn = 0 // no renderer here: what View has returned is on the screen
	m.Update(tea.WindowSizeMsg{Width: w, Height: h})
	works(m, m.fetch())
	return m
}

// works runs cmd and what follows from it, with a frame after each message, as
// the program does. What waits for a clock or for the change signal is left out,
// and known by its name: everything else is waited for, however long it takes.
func works(m *model, cmd tea.Cmd) {
	if cmd == nil {
		return
	}
	name := runtime.FuncForPC(reflect.ValueOf(cmd).Pointer()).Name()
	if strings.Contains(name, "Tick.func") || strings.Contains(name, "next.func") {
		return
	}
	got := make(chan tea.Msg, 1)
	go func() { got <- cmd() }()
	select {
	case msg := <-got:
		if all, ok := msg.(tea.BatchMsg); ok {
			for _, c := range all {
				works(m, c)
			}
			return
		}
		if msg != nil {
			_, next := m.Update(msg)
			m.View()
			works(m, next)
		}
	case <-time.After(time.Minute):
		panic("nothing comes from " + name)
	}
}

// hits is keys, each with a frame after it, as a person sees them.
func hits(m *model, keys ...string) string {
	named := map[string]tea.KeyType{"enter": tea.KeyEnter, "esc": tea.KeyEsc, "down": tea.KeyDown, "up": tea.KeyUp, "pgdown": tea.KeyPgDown,
		"end": tea.KeyEnd, "tab": tea.KeyTab, "left": tea.KeyLeft, "ctrl+u": tea.KeyCtrlU}
	for _, k := range keys {
		msg := tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune(k)}
		if t, ok := named[k]; ok {
			msg = tea.KeyMsg{Type: t}
		}
		_, cmd := m.Update(msg)
		m.View()
		works(m, cmd)
	}
	return ansi.Strip(m.View())
}

func has(t *testing.T, what, screen string, words ...string) {
	t.Helper()
	for _, w := range words {
		if !strings.Contains(screen, w) {
			t.Errorf("%s: %q is not there:\n%s", what, w, screen)
		}
	}
}

func hasNot(t *testing.T, what, screen string, words ...string) {
	t.Helper()
	for _, w := range words {
		if strings.Contains(screen, w) {
			t.Errorf("%s: %q is there:\n%s", what, w, screen)
		}
	}
}

// The daemon says how many wait, not whether one does (huginn-appd.js, POST
// /v1/sessions/<name>/keys): the first body is one of its answers, as it came.
func TestALineThatHasArrivedIsNotCalledUnsent(t *testing.T) {
	for _, c := range []struct{ answer, says string }{
		{`{"ok":true,"queued":0,"position":0,"delivered":true,"blockedBy":null,"intoDraft":null,"sendId":"s-1","submitted":true}`, "notes: sent"},
		{`{"ok":true,"queued":0,"position":0,"delivered":true,"blockedBy":null,"intoDraft":null,"duplicate":true}`, "notes: already sent"},
		{`{"ok":true,"queued":2,"position":2,"delivered":false,"blockedBy":"modal","intoDraft":null,"duplicate":true,"sendId":"s-1"}`, "notes: already queued"},
		{`{"ok":true,"queued":2,"position":2,"delivered":false,"blockedBy":"modal","intoDraft":null,"sendId":"s-2"}`, "notes: queued: the session is busy (modal)"},
		{`{"queued":true,"delivered":false,"blockedBy":null}`, "notes: queued"},
		{`{"queued":false,"delivered":true}`, "notes: sent"},
		{`{"queued":"some","delivered":"yes"}`, "notes: sent"},
	} {
		s := newStandIn(t)
		s.set("POST /v1/sessions/notes/keys", c.answer)
		m := s.open(100, 30)
		hits(m, "1", "s", "make it short", "enter")
		if got := s.took(); len(got) != 1 || !strings.Contains(got[0], `"make it short"`) {
			t.Fatalf("sent: %q", got)
		}
		if m.flash != c.says {
			t.Errorf("%s\nit says %q, want %q", c.answer, m.flash, c.says)
		}
	}
}

func TestPercentagesWithAFraction(t *testing.T) {
	m := newStandIn(t).open(100, 30)
	if len(m.bad) > 0 || m.data.appdErr != nil {
		t.Fatalf("%v %v", m.bad, m.data.appdErr)
	}
	has(t, "sessions", hits(m, "1"), "context 41%", "1 queued")
	has(t, "home", hits(m, "esc"), "66%")
	has(t, "usage", hits(m, "6"), "  3%", " 66%")
}

func TestWhileTheServerIsAway(t *testing.T) {
	pages := []struct{ key, row, none string }{
		{"1", "notes", "no sessions yet"}, {"2", "Budget", "no chats yet"}, {"3", "website", "no projects"}, {"4", "Morning", "no rounds"},
		{"5", "laptop", "no devices"}, {"6", "current session", "no usage"}, {"7", "old-router", "archive is empty"}, {"9", "nest", "zzz"},
	}
	s := newStandIn(t)
	m := s.open(80, 24)
	s.goes(true)
	hits(m, "r")
	for _, p := range pages {
		screen := hits(m, p.key)
		has(t, "page "+p.key, screen, p.row, "as of ", "the server does not answer")
		hasNot(t, "page "+p.key, screen, p.none)
	}
	home := hits(m, "esc")
	has(t, "home", home, "▲ notes", "as of ", "host nest")
	hasNot(t, "home", home, "nothing —")

	// It comes back by itself, with another name, and with nothing pressed.
	s.goes(false)
	s.set("GET /v1/status", `{"host":"newnest","appdVersion":"3.33.0"}`)
	_, cmd := m.Update(changed{})
	works(m, cmd)
	screen := hits(m, "9")
	has(t, "core", screen, "host newnest", "3.33.0")
	hasNot(t, "core", screen, "as of")

	// Never loaded at all.
	s = newStandIn(t)
	s.goes(true)
	m = s.open(80, 24)
	for _, p := range pages {
		screen := hits(m, p.key)
		has(t, "never loaded, page "+p.key, screen, "not loaded: the server does not answer")
		hasNot(t, "never loaded, page "+p.key, screen, p.none, "as of")
	}
	home = hits(m, "esc")
	has(t, "never loaded, home", home, "not known: the server does not answer")
	hasNot(t, "never loaded, home", home, "nothing —", "0  ")
}

// The change signal fails every three seconds. The first time is a stream that
// dropped; then the pages find out, and say so, without a key.
func TestItNoticesByItself(t *testing.T) {
	s := newStandIn(t)
	m := s.open(80, 24)
	s.goes(true)
	for i := range 3 {
		_, cmd := m.Update(linkState{})
		works(m, cmd)
		if away := strings.Contains(hits(m), "as of"); away != (i > 0) {
			t.Fatalf("after %d failures it says that the server is away: %v", i+1, away)
		}
	}
	// A page the server does not have is not a server that is away.
	s.goes(false)
	s.set("GET /v1/projects", `{"error":"not found"}`, 404)
	works(m, m.fetch())
	has(t, "projects", hits(m, "3"), "website", "this server does not have it")
	if m.down() {
		t.Error("one page that is missing makes the server away")
	}
}

func TestTheScopeIsTyped(t *testing.T) {
	s := newStandIn(t)
	m := s.open(80, 24)
	screen := hits(m, "5", "c")
	has(t, "the question", screen, "now work", "look reads", "work edits", "own runs anything")
	screen = hits(m, "everything", "enter")
	has(t, "a wrong word", screen, "everything", "type look, work or own")
	if got := s.took(); len(got) > 0 {
		t.Fatalf("sent %q", got)
	}
	hits(m, "ctrl+u", "look", "enter")
	if got := s.took(); len(got) != 1 || got[0] != `PATCH /core/device {"scope":"look"}` {
		t.Fatalf("sent %q", got)
	}
}

func TestEscapeGoesBackAfterANumber(t *testing.T) {
	m := newStandIn(t).open(80, 24)
	for _, way := range [][]string{{"1"}, {"1", "2"}, {"down", "enter"}} {
		if hits(m, append(way, "esc")...); m.scr != scrHome {
			t.Errorf("%q and Escape: on screen %d", way, m.scr)
		}
	}
}

func TestARefusedNameKeepsWhatWasTyped(t *testing.T) {
	s := newStandIn(t)
	m := s.open(80, 24)
	screen := hits(m, "1", "n", "release notes!", "enter")
	has(t, "a wrong name", screen, "new session name: release notes!", "not a session name")
	hits(m, "esc")
	s.set("POST /v1/sessions", `{"error":"a session of that name is running"}`, 409)
	screen = hits(m, "n", "main", "enter")
	has(t, "a name the server refuses", screen, "new session name: main", "a session of that name is running")
	hits(m, "esc")
	s.set("POST /v1/sessions/notes/rename", `{"error":"that name is taken"}`, 409)
	screen = hits(m, "R", "2", "enter")
	has(t, "a rename the server refuses", screen, "rename notes to: notes2", "that name is taken")
}

func TestSmallUntrueThings(t *testing.T) {
	s := newStandIn(t)
	m := s.open(80, 24)
	usage := hits(m, "6")
	hasNot(t, "usage", usage, "  0%")
	hasNot(t, "settings", hits(m, "8"), "starts at login")
	has(t, "archive", hits(m, "7"), "old-router")

	// The time a limit is over is what one looks for: it is there on every window.
	for _, size := range [][2]int{{60, 20}, {60, 18}, {80, 24}, {200, 50}} {
		m := s.open(size[0], size[1])
		if got := strings.Count(hits(m, "6"), "resets in 23h 59m"); got != 2 {
			t.Errorf("%v: %d reset times:\n%s", size, got, hits(m))
		}
	}

	for _, ascii := range []func(){func() { t.Setenv("HUGINN_ASCII", "1") }, func() { t.Setenv("LC_ALL", "C") }} {
		m := s.open(100, 30)
		ascii()
		m.t = newThemeLike(m)
		for _, k := range []string{"esc", "1", "2", "3", "4", "5", "6", "7", "8", "9", "?", ":"} {
			for _, r := range hits(m, k) {
				if r > 127 {
					t.Errorf("page %q in 7 bits has %q:\n%s", k, r, hits(m))
					break
				}
			}
		}
	}
}

// Every row of the lists that is the selected one stands out as a whole.
func TestTheSelectedRowStandsOut(t *testing.T) {
	was := lipgloss.ColorProfile()
	t.Cleanup(func() { lipgloss.SetColorProfile(was) })
	s := newStandIn(t)
	row := func(m *model) string {
		hits(m, "1")
		for _, l := range strings.Split(m.View(), "\n") {
			if strings.Contains(l, "›") && strings.Contains(l, "Release notes") {
				return l[strings.Index(l, "›"):]
			}
		}
		t.Fatal("no selected row")
		return ""
	}
	lipgloss.SetColorProfile(termenv.TrueColor)
	r := row(s.open(100, 30))
	at := strings.Index(r, "\x1b[48;")
	for i, part := range strings.Split(r[at:], "\x1b[0m") {
		if ansi.Strip(part) != "" && strings.TrimSpace(ansi.Strip(part)) != "" && !strings.Contains(part, "48;2;") {
			t.Errorf("part %d of the row has no ground: %q", i, part)
		}
	}
	lipgloss.SetColorProfile(termenv.Ascii)
	m := s.open(100, 30)
	t.Setenv("NO_COLOR", "1")
	m.t = newThemeLike(m)
	if r := row(m); !strings.Contains(r, "\x1b[7m") {
		t.Errorf("without colours it is not in reverse: %q", r)
	}
}

func TestNothingIsCutWithoutASign(t *testing.T) {
	s := newStandIn(t)
	long := strings.Repeat("abcdefghij", 12)
	s.set("GET /v1/sessions", `{"sessions":[{"name":"main","state":"idle","title":"`+long+`","preview":["`+long+`"]}]}`)
	for _, w := range []int{60, 80} {
		m := s.open(w, 24)
		m.say(long, false)
		for _, k := range []string{"1", "8", "5"} {
			for _, l := range strings.Split(hits(m, k), "\n") {
				for i := strings.Index(l, "abcdef"); i >= 0; i = -1 {
					if rest := strings.Fields(l[i:])[0]; !strings.HasSuffix(rest, "…") {
						t.Errorf("%d columns, page %s: cut without a sign: %q", w, k, l)
					}
				}
			}
			keys := strings.Split(hits(m), "\n")
			if l := strings.TrimSpace(keys[len(keys)-2]); !strings.HasSuffix(l, ": go to / run") {
				t.Errorf("%d columns, page %s: the keys end in %q", w, k, l)
			}
		}
	}
}

func newThemeLike(m *model) theme { return newTheme(m.o.ground) }

// A server that comes back is asked for everything once, however many changes
// it has in the meantime.
func TestOneFullLoadAtATime(t *testing.T) {
	m := newStandIn(t).open(80, 24)
	m.bad[scrChats] = &apiError{Status: 502, Kind: "unreachable"}
	was := m.fullGen
	for range 10 {
		m.Update(changed{})
	}
	if m.fullGen != was+1 {
		t.Errorf("ten changes begin %d full loads", m.fullGen-was)
	}
}

// What the sessions ask is loaded once at a time too, and once more for what
// has changed meanwhile.
func TestTheQuestionsAreLoadedOneAtATime(t *testing.T) {
	m := newStandIn(t).open(80, 24)
	first := m.loadAsks()
	if first == nil || m.loadAsks() != nil || m.loadAsks() != nil {
		t.Fatal("more than one is on its way")
	}
	_, next := m.Update(first())
	if next == nil {
		t.Fatal("what came meanwhile is forgotten")
	}
	if _, next = m.Update(next()); next != nil {
		t.Error("and then once more")
	}
}
