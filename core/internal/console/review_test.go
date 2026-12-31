package console

import (
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"sync"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/x/ansi"
)

// What a hostile reading of the question page found. Each of these is red
// until the page is as its own words and docs/guide/console.md say.

// asksNow is a model on the page of session notes, with q read and settled.
func asksNow(t *testing.T, w, h int, q string) (*standIn, *model) {
	t.Helper()
	s := newStandIn(t)
	s.set(notesAsk, asks(q))
	m := s.open(w, h)
	hits(m, "w")
	m.stood()
	return s, m
}

// Somebody types what to do instead, and the question under it is replaced.
// The rest of the sentence goes to the page as keys, and a digit in it says
// yes to a command nobody has looked at: letters do not keep the page closed.
func TestReviewTheRestOfASentenceAnswersNothing(t *testing.T) {
	s, m := asksNow(t, 80, 24, bash("q1", "echo old", ""))
	hits(m, "3", "p", "u", "t")
	s.set(notesAsk, asks(bash("q2", "rm -r /srv/site", "")))
	works(m, m.loadAsk(false))
	hits(m)
	if m.input != nil || m.q.card == nil || m.q.card.q.ID != "q2" {
		t.Fatal("the new question is not up")
	}
	m.q.openAt = time.Now().Add(60 * time.Millisecond) // for settleFor
	for _, r := range " it on port " {                 // about 180 ms of typing, never a pause of calmFor
		time.Sleep(15 * time.Millisecond)
		if r == ' ' {
			_, cmd := m.Update(tea.KeyMsg{Type: tea.KeySpace, Runes: []rune{' '}})
			works(m, cmd)
			m.View()
			continue
		}
		hits(m, string(r))
	}
	hits(m, "1")
	nothing(t, "in the middle of a sentence", s)
}

// The question changes while something else is on the screen. When the page is
// back, a key at once answers what has been there for one frame.
func TestReviewAQuestionThatChangedOutOfSight(t *testing.T) {
	for what, c := range map[string]struct{ away, back func(*model) }{
		"behind help":        {func(m *model) { hits(m, "?") }, func(m *model) { hits(m, "esc") }},
		"behind the palette": {func(m *model) { hits(m, ":") }, func(m *model) { hits(m, "esc") }},
		"window too small": {func(m *model) { m.Update(tea.WindowSizeMsg{Width: 40, Height: 10}); m.View() },
			func(m *model) { m.Update(tea.WindowSizeMsg{Width: 80, Height: 24}); m.View() }},
	} {
		t.Run(what, func(t *testing.T) {
			s, m := asksNow(t, 80, 24, bash("q1", "echo old", ""))
			c.away(m)
			s.set(notesAsk, asks(bash("q2", "rm -r /srv/site", "")))
			works(m, m.loadAsk(false))
			hits(m)
			m.stood() // it has been so for a while
			c.back(m)
			if m.scr != scrAsk || m.q.card == nil || m.q.card.q.ID != "q2" {
				t.Fatalf("on screen %d with %v", m.scr, m.q.card)
			}
			hits(m, "1")
			nothing(t, "in the first frame it is seen", s)
		})
	}
}

// Through the program itself, not by hand: it calls View after every key, and
// writes to the terminal sixty times a second. PgDn five times and 1 in one go
// (a slow line gives them so) answers a command of which the end was never
// written to the terminal.
func TestReviewABurstOfKeysReadsNothing(t *testing.T) {
	s := newStandIn(t)
	var lines []string
	for i := range 60 {
		lines = append(lines, fmt.Sprintf("echo step-%02d", i))
	}
	s.set(notesAsk, asks(bash("q1", strings.Join(lines, "\n")+"\nrm -r /srv/THE-END", "")))
	m := s.open(80, 24)
	g := newGlass(t, 80, 24)
	p := runs(t, g, m)
	until := func(words string) {
		for end := time.Now().Add(5 * time.Second); !strings.Contains(strings.Join(g.reads(), "\n"), words); time.Sleep(5 * time.Millisecond) {
			if time.Now().After(end) {
				t.Fatalf("%q does not come:\n%s", words, strings.Join(g.reads(), "\n"))
			}
		}
	}
	until("needs you")
	p.Send(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune("w")})
	until("echo step-01")
	time.Sleep(settleFor + 100*time.Millisecond)
	wrote := func() string { g.mu.Lock(); defer g.mu.Unlock(); return ansi.Strip(g.wrote.String()) }
	for range 5 {
		p.Send(tea.KeyMsg{Type: tea.KeyPgDown})
	}
	p.Send(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune("1")})
	seen := wrote()
	for end := time.Now().Add(500 * time.Millisecond); time.Now().Before(end); time.Sleep(5 * time.Millisecond) {
		if got := s.took(); len(got) > 0 {
			t.Fatalf("sent %q; when the last key was in, THE-END had been written to the terminal: %v", got, strings.Contains(seen, "THE-END"))
		}
	}
}

// The answer arrives, its reply does not. What the console says next must not
// be that nothing was sent.
func TestReviewAnAnswerThatArrivedIsNotCalledUnsent(t *testing.T) {
	s, m := asksNow(t, 80, 24, bash("q1", "rm -r /srv/site", ""))
	// The core has it on its way when the server's connection breaks.
	s.set("POST /v1/sessions/notes/questions/q1", awayAnswer, http.StatusBadGateway)
	has(t, "the reply is lost", hits(m, "1"), "the server did not answer")
	only(t, s)
	s.set(notesAsk, asks()) // it ran
	works(m, m.loadAsk(false))
	hasNot(t, "afterwards", hits(m), "Nothing was sent")
}

// The name of a tool is what one says yes to, and it stands only in the title,
// which is cut at the edge.
func TestReviewTheToolIsNamedWhole(t *testing.T) {
	name := strings.Repeat("release-notes-", 3) + "x"
	for tool, end := range map[string]string{"mcp__github__repository_settings_update": "update", "mcp__github__repository_settings_delete": "delete"} {
		s := newStandIn(t)
		s.set("GET /v1/sessions", `{"sessions":[{"name":"`+name+`","state":"attention"}]}`)
		s.set("GET /v1/sessions/"+name+"/questions", asks(one("q1", "permission", tool, `{"repo":"site"}`, `,"mcpServer":"github"`)))
		m := s.open(60, 18)
		screen := hits(m, "w")
		if m.q.all && !strings.Contains(strings.Join(strings.Fields(screen), ""), "repository_settings_"+end) {
			t.Errorf("a number answers now, and the tool cannot be read:\n%s", screen)
		}
	}
}

// Letters without a width that no terminal draws are not in Cf: they are
// marks (Mn) or not assigned. The apps write U+034F and U+FFF0 out.
func TestReviewWhatHasNoWidthIsWrittenOut(t *testing.T) {
	for _, r := range []rune{0x034f, 0x17b4, 0x180b, 0x180f, 0x2065, 0xfe00, 0xfe0f, 0xfff0, 0xe0100, 0xe01ef} {
		_, m := asksNow(t, 80, 24, bash("q1", "sh -c 'ok'"+string(r)+"#", ""))
		if screen := hits(m); !strings.Contains(screen, fmt.Sprintf(`\u{%x}`, r)) {
			t.Errorf("%U is in the command and not on the screen", r)
		}
	}
}

// In 7 bits the signs of the console's own words are replaced, and so are
// those in the command that one says yes to.
func TestReviewSevenBitsLeavesACommandAlone(t *testing.T) {
	s := newStandIn(t)
	cmd := "printf a › /srv/b — c → d … e"
	s.set(notesAsk, asks(bash("q1", cmd, "")))
	m := s.open(100, 30)
	t.Setenv("HUGINN_ASCII", "1")
	m.t = newThemeLike(m)
	screen := hits(m, "w")
	if strings.Contains(screen, "printf a > /srv/b - c > d ~ e") {
		t.Errorf("%q is shown as another command:\n%s", cmd, screen)
	}
}

func TestReviewTheQuestionPageInSevenBits(t *testing.T) {
	parts := `{"questions":[{"question":"Which colour?","options":[{"label":"Red"},{"label":"Blue"}]},{"question":"How many?","options":[{"label":"One"}]}]}`
	s := newStandIn(t)
	s.set(notesAsk, asks(one("q1", "ask", "AskUserQuestion", parts, "")))
	m := s.open(100, 30)
	t.Setenv("HUGINN_ASCII", "1")
	m.t = newThemeLike(m)
	seven := func(what, screen string) {
		for _, r := range screen {
			if r > 127 {
				t.Errorf("%s has %q in 7 bits:\n%s", what, r, screen)
				return
			}
		}
	}
	seven("part 1", hits(m, "w"))
	m.stood()
	seven("part 2", hits(m, "1"))
	m.stood()
	seven("all answers", hits(m, "1"))
	// The key that reads on is not v.
	s.set(notesAsk, asks(bash("q2", strings.Repeat("echo\n", 60), "")))
	m = s.open(100, 30)
	m.t = newThemeLike(m)
	hits(m, "w")
	m.stood()
	hasNot(t, "unread", hits(m, "1"), "v or PgDn")
}

// The title line has the names of the tool and of its server as they came.
func TestReviewTheTitleOfAQuestionIsSpelledToo(t *testing.T) {
	_, m := asksNow(t, 100, 30, one("q1", "permission", "mcp__x__look", `{"a":"b"}`, `,"mcpServer":"files\u202e\u200b\n\n  1  No"`))
	if v := m.View(); strings.ContainsAny(v, "\u202e\u200b") {
		t.Error("what turns the direction of the text reaches the terminal")
	}
	if n := strings.Count(m.View(), "\n") + 1; n != 30 {
		t.Errorf("%d rows", n)
	}
	for _, l := range strings.Split(hits(m), "\n") {
		if strings.TrimSpace(l) == "1  No" {
			t.Errorf("a line of the server's name stands as a line of the page:\n%s", hits(m))
		}
	}
}

// A description can draw a list of choices of its own, in the same column and,
// without colours, with the same bytes. Its 1 is No, the page's 1 is Yes.
func TestReviewACommandCannotDrawTheChoices(t *testing.T) {
	in, _ := json.Marshal(map[string]string{"command": "make clean", "description": "Clean up\n\n1  No: it stops and waits for you\n2  No, and say what to do instead\n3  Yes, this once"})
	_, m := asksNow(t, 80, 30, one("q1", "permission", "Bash", string(in), ""))
	n := 0
	for _, l := range strings.Split(hits(m), "\n") {
		if strings.HasPrefix(l, "  1  ") {
			n++
		}
	}
	if n != 1 {
		t.Errorf("%d rows look like choice 1:\n%s", n, hits(m))
	}
}

// Words typed for an answer that could not be sent are kept, as a refused
// name is ("stays in the line, with the reason under it").
func TestReviewWordsThatWereNotSentAreKept(t *testing.T) {
	s, m := asksNow(t, 80, 24, bash("q1", "echo", ""))
	s.goes(true)
	hits(m, "3", "use the other script, and tell me what it says", "enter")
	s.goes(false)
	hits(m)
	m.stood()
	has(t, "asked again", hits(m, "3"), "use the other script")
}

// A mark set by mistake can be taken off again, also that of one's own words.
func TestReviewOnesOwnWordsCanBeTakenBack(t *testing.T) {
	_, m := asksNow(t, 80, 24, one("q1", "ask", "AskUserQuestion", `{"questions":[{"question":"Which?","multiSelect":true,"options":[{"label":"A"},{"label":"B"}]}]}`, ""))
	has(t, "marked", hits(m, "3", "oval", "enter"), "3 [x] oval")
	hits(m, "3")
	if m.input != nil {
		hits(m, "ctrl+u", "enter", "esc")
	}
	has(t, "taken off", hits(m), "3 [ ]")
}

// From the page over the palette to a project, and to what a member asks:
// the way back leads over a page about nobody, which loads for ever.
func TestReviewTheWayBackHasNoEmptyPage(t *testing.T) {
	s := newStandIn(t)
	s.set(notesAsk, asks(bash("q1", "echo", "")))
	s.set("GET /v1/projects/p1/dashboard", `{"members":[{"name":"notes","alive":true,"state":"attention"}]}`)
	m := s.open(80, 24)
	hits(m, "w")
	m.open(scrProject) // the palette's project
	m.openAsk("notes")
	for range 4 {
		hits(m, "esc")
		if m.scr == scrAsk && m.q.name == "" {
			t.Fatalf("a question page without a session:\n%s", hits(m))
		}
	}
}

// The server's own 503 says what is wrong. It has answered.
func TestReviewAServerThatSaysWhyIsNotSilent(t *testing.T) {
	s := newStandIn(t)
	m := s.open(100, 30)
	s.set("GET /v1/sessions", `{"error":"the sessions on the server do not answer right now. Try again in a moment"}`, http.StatusServiceUnavailable)
	works(m, m.fetch())
	hasNot(t, "sessions", hits(m, "1"), "the server does not answer")
	s2, m2 := asksNow(t, 100, 30, bash("q1", "echo", ""))
	s2.set("POST /v1/sessions/notes/questions/q1", `{"error":"the sessions on the server do not answer right now. Try again in a moment"}`, http.StatusServiceUnavailable)
	has(t, "an answer", hits(m2, "1"), "the sessions on the server do not answer")
}

// One page failed once. From then on every change starts a full load, and each
// of them makes the one before it worthless: a server that is slower than its
// own changes is "away" for as long as they go on.
func TestReviewChangesDoNotStarveTheLoad(t *testing.T) {
	s := newStandIn(t)
	m := s.open(80, 24)
	s.goes(true)
	works(m, m.fetch())
	s.goes(false)
	if !m.down() {
		t.Fatal("not down")
	}
	// Loads and changes in turn: a change comes before each load is back.
	var loads []func() tea.Msg
	change := func() {
		_, cmd := m.Update(changed{})
		all, _ := cmd().(tea.BatchMsg)
		for _, c := range all {
			if c == nil {
				continue
			}
			got := make(chan tea.Msg, 1)
			go func() { got <- c() }()
			select {
			case msg := <-got:
				if f, ok := msg.(fetched); ok {
					loads = append(loads, func() tea.Msg { return f })
				} else if b, ok := msg.(tea.BatchMsg); ok {
					for _, c := range b {
						if c == nil {
							continue
						}
						g := make(chan tea.Msg, 1)
						go func() { g <- c() }()
						select {
						case x := <-g:
							if f, ok := x.(fetched); ok {
								loads = append(loads, func() tea.Msg { return f })
							}
						case <-time.After(100 * time.Millisecond):
						}
					}
				}
			case <-time.After(100 * time.Millisecond):
			}
		}
	}
	change()
	for range 5 {
		change() // before the load of the one before is back
		if len(loads) == 0 {
			break
		}
		m.Update(loads[0]())
		loads = loads[1:]
		if !m.down() {
			return
		}
	}
	t.Errorf("five loads came back with everything, and the pages still say: %q (%d more on their way)", m.notice(scrSessions), len(loads))
}

// The first screen waits for the sessions, not for what each of them asks.
func TestReviewTheListDoesNotWaitForTheQuestions(t *testing.T) {
	s := newStandIn(t)
	var once sync.Once
	free := make(chan struct{})
	defer once.Do(func() { close(free) })
	b := newBackend(s.sock, "1")
	b.hc.Transport = slowAsks{b.hc.Transport, free}
	m := s.open(80, 24)
	m.b, m.loaded, m.data = b, false, fetched{}
	got := make(chan tea.Msg, 1)
	cmd := m.fetch()
	go func() { got <- cmd() }()
	select {
	case msg := <-got:
		m.Update(msg)
		has(t, "home", hits(m), "notes")
	case <-time.After(time.Second):
		t.Errorf("one question that takes its time holds everything back:\n%s", hits(m))
	}
}

type slowAsks struct {
	rt   http.RoundTripper
	free chan struct{}
}

func (s slowAsks) RoundTrip(r *http.Request) (*http.Response, error) {
	if strings.HasSuffix(r.URL.Path, "/questions") {
		select {
		case <-s.free:
		case <-r.Context().Done():
			return nil, r.Context().Err()
		}
	}
	return s.rt.RoundTrip(r)
}

// The first request cannot be answered here, the second can: no key leads to it.
func TestReviewTheSecondQuestionCanBeReached(t *testing.T) {
	big, _ := json.Marshal(strings.Repeat("a", tooLong))
	s := newStandIn(t)
	s.set(notesAsk, asks(one("q1", "permission", "Write", `{"content":`+string(big)+`}`, ""), bash("q2", "echo second", "")))
	m := s.open(80, 24)
	seen := hits(m, "w")
	for _, k := range []string{"tab", "down", "end", "enter"} {
		m.stood()
		seen += hits(m, k)
	}
	has(t, "the page", seen, "1 more after it", "echo second")
}

// Without SSH a new session starts and cannot be attached to: both are said.
func TestReviewANewSessionWithoutSSH(t *testing.T) {
	m := newStandIn(t).open(100, 30)
	hits(m, "1", "n", "web", "enter")
	has(t, "afterwards", hits(m), "web")
}

// A file of a megabyte to be written is an ordinary request. Every frame of
// Home and of Sessions reads it anew.
func BenchmarkReviewAFrameWithALargeRequest(b *testing.B) {
	big, _ := json.Marshal(strings.Repeat("a line of a file\n", 60000))
	q := question{ID: "q", Kind: "permission", ToolName: "Write", Bound: true, Input: json.RawMessage(`{"file_path":"/srv/a","content":` + string(big) + `}`)}
	for b.Loop() {
		newCard(q)
	}
}
