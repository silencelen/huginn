package console

import (
	"encoding/json"
	"fmt"
	"reflect"
	"strings"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
	"github.com/charmbracelet/x/ansi"
)

const notesAsk = "GET /v1/sessions/notes/questions"

// one is a request as the daemon lists it.
func one(id, kind, tool, input, rest string) string {
	return fmt.Sprintf(`{"id":%q,"kind":%q,"toolName":%q,"agentId":null,"agentType":null,"mcpServer":null,"input":%s,"suggestions":null,"fingerprint":"fp-%s","since":%d.5,"bound":true,"fallback":null%s}`,
		id, kind, tool, input, id, time.Now().Add(-12*time.Minute).UnixMilli(), rest)
}

func asks(qs ...string) string { return `{"questions":[` + strings.Join(qs, ",") + `]}` }

const always = `,"suggestions":[{"type":"addRules","rules":[{"toolName":"Bash","ruleContent":"npm test:*"}],"behavior":"allow","destination":"localSettings"}]`

func bash(id, command, rest string) string {
	c, _ := json.Marshal(command)
	return one(id, "permission", "Bash", `{"command":`+string(c)+`,"description":"Run the tests"}`, rest)
}

const colourAsk = `{"questions":[{"question":"Which colour?","header":"Look","multiSelect":false,"options":[
	{"label":"Red","description":"Warm"},{"label":"Blue, dark","description":"Cold"}]}]}`

// stood: whatever is on the screen has been there for a while.
func (m *model) stood() {
	m.View()
	for range 2 {
		m.q.passes(0, nil)
	}
	m.q.openAt = time.Now().Add(-time.Second)
}

// only is the one thing that was sent, as {route, body}.
func only(t *testing.T, s *standIn) (string, map[string]any) {
	t.Helper()
	got := s.took()
	if len(got) != 1 {
		t.Fatalf("sent %q, want one answer", got)
	}
	route, raw, _ := strings.Cut(got[0], " {")
	var body map[string]any
	if err := json.Unmarshal([]byte("{"+raw), &body); err != nil {
		t.Fatal(err)
	}
	return route, body
}

func nothing(t *testing.T, what string, s *standIn) {
	t.Helper()
	if got := s.took(); len(got) > 0 {
		t.Fatalf("%s: sent %q", what, got)
	}
}

func TestAPermissionIsAnsweredWithANumber(t *testing.T) {
	want := map[string]map[string]any{
		"1": {"behavior": "allow"}, "2": {"behavior": "deny"}, "3": {"behavior": "deny", "message": "use pnpm"},
		"4": {"behavior": "allow", "updatedPermissions": []any{map[string]any{"type": "addRules", "behavior": "allow", "destination": "localSettings",
			"rules": []any{map[string]any{"toolName": "Bash", "ruleContent": "npm test:*"}}}}},
	}
	for key, body := range want {
		s := newStandIn(t)
		s.set(notesAsk, asks(bash("q1", "npm test -- --watch=false", always)))
		m := s.open(80, 24)
		has(t, "home", hits(m), "Bash: npm test -- --watch=false")
		panel := hits(m, "1")
		has(t, "the panel", panel, "Bash: npm test -- --watch=false", "Yes, this once · No", "w shows all of it")
		screen := hits(m, "w")
		has(t, "the page", screen, "notes wants to run a command", "npm test -- --watch=false", "Run the tests", "1  Yes, this once", "4  Yes, and do not ask again for this:",
			"Bash(npm test:*)  in this folder, on this server")
		m.stood()
		if hits(m, key); key == "3" {
			nothing(t, "before the words", s)
			hits(m, "use pnpm", "enter")
		}
		route, sent := only(t, s)
		body["fingerprint"] = "fp-q1"
		if route != "POST /v1/sessions/notes/questions/q1" || !reflect.DeepEqual(sent, body) {
			t.Errorf("%s: %s %v, want %v", key, route, sent, body)
		}
		if m.scr != scrSessions || !strings.HasPrefix(m.flash, "notes: ") {
			t.Errorf("%s: afterwards on screen %d with %q", key, m.scr, m.flash)
		}
		// The list read a moment later may still have it: it is not shown again.
		if hasNot(t, "the panel afterwards", hits(m), "npm test"); m.q.card != nil {
			t.Error("the question is still held")
		}
	}
}

func TestAKeyTypedAheadAnswersNothing(t *testing.T) {
	s := newStandIn(t)
	s.set(notesAsk, asks(bash("q1", "rm -r build", "")))
	m := s.open(80, 24)
	hits(m, "w", "1")
	nothing(t, "at once", s)
	// Still typing: each key keeps it closed for a while longer.
	m.q.openAt = time.Now().Add(20 * time.Millisecond)
	hits(m, "1")
	time.Sleep(30 * time.Millisecond)
	hits(m, "1")
	nothing(t, "in the middle of a line", s)
	hits(m, "a", "enter")
	if m.scr != scrAsk {
		t.Error("a key typed ahead left the page")
	}
	m.stood()
	hits(m, "1", "1") // twice at once is one answer
	only(t, s)
}

func TestALongCommandIsReadToItsEnd(t *testing.T) {
	for _, size := range [][2]int{{60, 18}, {80, 24}, {200, 50}} {
		s := newStandIn(t)
		var lines []string
		for i := range 120 {
			lines = append(lines, fmt.Sprintf("echo step-%03d", i))
		}
		s.set(notesAsk, asks(bash("q1", strings.Join(lines, "\n")+strings.Repeat("x", 300)+" && rm -r /srv/END", always)))
		m := s.open(size[0], size[1])
		screen := hits(m, "w")
		m.stood()
		seen := screen
		has(t, "the page", screen, "more lines: read them, then answer")
		screen = hits(m, "1", "end")
		nothing(t, "unread", s)
		for range 200 {
			if seen += screen; m.q.all {
				break
			}
			screen = hits(m, "end") // no further than one page at a time
		}
		for i := range 120 {
			if !strings.Contains(seen, fmt.Sprintf("echo step-%03d", i)) {
				t.Fatalf("%v: step %d was never on the screen", size, i)
			}
		}
		has(t, "the end", screen, "END", "1  Yes, this once", "4  Yes, and do not")
		hits(m, "g") // read once is read
		m.stood()
		hits(m, "1")
		if _, sent := only(t, s); sent["behavior"] != "allow" {
			t.Errorf("%v: %v", size, sent)
		}
	}
}

func TestAResizeInTheMiddle(t *testing.T) {
	s := newStandIn(t)
	s.set(notesAsk, asks(bash("q1", strings.Repeat("0123456789", 100), "")))
	m := s.open(100, 20)
	hits(m, "w", "down")
	m.Update(tea.WindowSizeMsg{Width: 60, Height: 18})
	hits(m)
	if m.stood(); m.q.all || m.q.scroll != 0 {
		t.Fatalf("after a resize it is read from line %d on, all of it: %v", m.q.scroll, m.q.all)
	}
	hits(m, "1")
	nothing(t, "unread", s)
	// Too small to show anything: nothing is read there.
	m.Update(tea.WindowSizeMsg{Width: 40, Height: 10})
	hits(m, "pgdown", "pgdown", "pgdown", "pgdown", "1")
	nothing(t, "too small", s)
	m.Update(tea.WindowSizeMsg{Width: 60, Height: 18})
	hits(m, "pgdown", "pgdown", "pgdown", "pgdown")
	m.Update(tea.WindowSizeMsg{Width: 100, Height: 40})
	hits(m, "2")
	nothing(t, "in the first frame of another size", s)
	m.stood()
	hits(m, "2")
	if _, sent := only(t, s); sent["behavior"] != "deny" {
		t.Errorf("%v", sent)
	}
}

func TestTheQuestionChangesOrEnds(t *testing.T) {
	ready := func(first string) (*standIn, *model) {
		s := newStandIn(t)
		s.set(notesAsk, first)
		m := s.open(80, 24)
		hits(m, "w")
		m.stood()
		return s, m
	}
	// While it is on the screen.
	s, m := ready(asks(bash("q1", "echo old", "")))
	s.set(notesAsk, asks(bash("q2", "echo new", "")))
	works(m, m.onAskTick(askTick{m.q.n}))
	has(t, "changed", hits(m), "echo new", "the question has changed", "Nothing was sent")
	hits(m, "1")
	nothing(t, "changed", s)

	// The same id with another input is another question.
	s, m = ready(asks(bash("q1", "echo old", "")))
	s.set(notesAsk, strings.Replace(asks(bash("q1", "echo new", "")), "fp-q1", "fp-other", 1))
	works(m, m.loadAsk(false))
	hits(m, "1")
	nothing(t, "another input", s)

	// It ends, also while words are typed for it.
	for _, typing := range []bool{false, true} {
		s, m = ready(asks(bash("q1", "echo old", "")))
		if typing {
			hits(m, "3", "use the")
		}
		s.set(notesAsk, asks())
		works(m, m.loadAsk(false))
		has(t, "ended", hits(m), "the question is over")
		if m.scr != scrHome || m.input != nil {
			t.Errorf("typing %v: on screen %d, with a line to type: %v", typing, m.scr, m.input != nil)
		}
		hits(m, "enter")
		nothing(t, "ended", s)
	}

	// The server notices first.
	s, m = ready(asks(bash("q1", "echo old", "")))
	s.set("POST /v1/sessions/notes/questions/q1", `{"ok":false,"reason":"changed","error":"the question changed since it was offered"}`, 409)
	s.set(notesAsk, asks(bash("q2", "echo new", "")))
	has(t, "refused", hits(m, "1"), "echo new")
	if got := s.took(); len(got) != 1 {
		t.Errorf("sent %q", got)
	}
	hits(m, "1")
	nothing(t, "after a refusal", s)

	// The server goes away with it: nobody knows whether it has arrived.
	s, m = ready(asks(bash("q1", "echo old", "")))
	s.goes(true)
	has(t, "away", hits(m, "1"), "echo old", "the server did not answer: look")
	s.took()
	s.goes(false)
	hits(m, "1")
	nothing(t, "a key held down", s)
	m.stood()
	hits(m, "1")
	only(t, s)
}

func TestTwoSessionsWait(t *testing.T) {
	s := newStandIn(t)
	s.set("GET /v1/sessions", `{"sessions":[{"name":"docs","state":"attention"},{"name":"notes","state":"attention"},{"name":"idle","state":"idle"}]}`)
	s.set("GET /v1/sessions/docs/questions", asks(bash("d1", "echo docs", ""), bash("d2", "echo docs again", "")))
	s.set(notesAsk, asks(bash("q1", "echo notes", "")))
	m := s.open(80, 24)
	has(t, "the first", hits(m, "w"), "docs wants to run", "echo docs", "1 more after it", "tab next who waits")
	m.stood()
	has(t, "the other", hits(m, "tab"), "notes wants to run", "echo notes")
	hits(m, "1")
	nothing(t, "the other has just come up", s)
	has(t, "and back", hits(m, "tab"), "echo docs")
	m.stood()
	has(t, "the next of the same session", hits(m, "2"), "echo docs again")
	if route, _ := only(t, s); route != "POST /v1/sessions/docs/questions/d1" {
		t.Error(route)
	}
	hits(m, "1")
	nothing(t, "the next one has just come up", s)
	if hits(m, "esc"); m.scr != scrHome || m.q.name != "" {
		t.Errorf("Escape leads to screen %d", m.scr)
	}
}

func TestAnAskIsAnsweredByItsExactTexts(t *testing.T) {
	s := newStandIn(t)
	s.set(notesAsk, asks(one("q1", "ask", "AskUserQuestion", colourAsk, "")))
	m := s.open(80, 24)
	has(t, "the page", hits(m, "w"), "asks a question", "Which colour?", "1  Red", "Warm", "2  Blue, dark", "3  Something else")
	m.stood()
	hits(m, "2")
	if _, sent := only(t, s); !reflect.DeepEqual(sent["answers"], map[string]any{"Which colour?": "Blue, dark"}) {
		t.Errorf("%v", sent)
	}

	// Parts, several choices, and words of one's own.
	parts := `{"questions":[{"question":"Which colour?","options":[{"label":"Red"},{"label":"Blue"}]},
		{"question":"Which <sizes> & shapes?","multiSelect":true,"options":[{"label":"Small, round"},{"label":"Big"}]},
		{"question":"How many?","kind":"number","min":1,"max":5}]}`
	s.set(notesAsk, asks(one("q2", "ask", "AskUserQuestion", parts, "")))
	m = s.open(80, 24)
	has(t, "part 1", hits(m, "w"), "1 of 3")
	m.stood()
	has(t, "part 2", hits(m, "1"), "2 of 3", "1 [ ] Small, round", "3 [ ] Something else")
	hits(m, "1")
	hasNot(t, "a key typed ahead for part 2", hits(m), "[x]")
	m.stood()
	has(t, "nothing marked", hits(m, "enter"), "nothing is marked yet")
	has(t, "marked", hits(m, "1", "2", "2", "3", "oval", "enter"), "1 [x] Small, round", "2 [ ] Big", "3 [x] oval")
	has(t, "part 3", hits(m, "enter"), "How many?", "Type a number, from 1, up to 5")
	m.stood()
	has(t, "a wrong number", hits(m, "1", "9", "enter"), "type a number, from 1, up to 5")
	nothing(t, "before the end", s)
	has(t, "all answers", hits(m, "ctrl+u", "3", "enter"), "Your answers:", "Red", "Small, round, oval", "How many?")
	m.stood()
	hits(m, "1")
	nothing(t, "a number on the last page", s)
	has(t, "one back", hits(m, "left"), "How many?")
	m.stood()
	screen := hits(m, "1", "5", "enter")
	has(t, "another answer", screen, "How many?", "      5 ")
	hasNot(t, "another answer", screen, "      3 ")
	has(t, "one back again", hits(m, "left"), "1  Type a number")
	m.stood()
	hits(m, "1", "4", "enter")
	m.stood()
	hits(m, "enter")
	_, sent := only(t, s)
	if want := map[string]any{"Which colour?": "Red", "Which <sizes> & shapes?": []any{"Small, round", "oval"}, "How many?": "4"}; !reflect.DeepEqual(sent["answers"], want) {
		t.Errorf("%v, want %v", sent["answers"], want)
	}
}

func TestAPlanAndANewSession(t *testing.T) {
	plan := one("p1", "plan", "ExitPlanMode", `{"plan":"# Plan\n1. Read\n2. Write"}`, "")
	start := one("s1", "session", "start_session", `{"directory":"/srv/site","prompt":"Look at the site","name":null}`, `,"requester":{"sessionName":"notes","chatId":null},"expiresAt":1999999999999`)
	for _, c := range []struct {
		q    string
		keys []string
		want map[string]any
	}{
		{plan, []string{"1"}, map[string]any{"behavior": "allow"}},
		{plan, []string{"2", "smaller steps", "enter"}, map[string]any{"behavior": "deny", "message": "smaller steps"}},
		{plan, []string{"3"}, map[string]any{"behavior": "allow", "mode": "auto"}},
		{start, []string{"1"}, map[string]any{"behavior": "allow", "start": true, "id": "s1"}},
		{start, []string{"2", "web site", "enter", "ctrl+u", "web", "enter"}, map[string]any{"behavior": "allow", "start": true, "id": "s1", "name": "web"}},
		{start, []string{"3"}, map[string]any{"behavior": "deny"}},
	} {
		s := newStandIn(t)
		s.set(notesAsk, asks(c.q))
		s.set("POST /v1/sessions/notes/questions/s1", `{"ok":true,"via":"daemon","started":true,"name":"site","queued":1}`)
		m := s.open(80, 24)
		hits(m, "w")
		m.stood()
		hits(m, c.keys...)
		_, sent := only(t, s)
		if c.want["fingerprint"] = sent["fingerprint"]; !reflect.DeepEqual(sent, c.want) {
			t.Errorf("%q: %v, want %v", c.keys, sent, c.want)
		}
	}
}

// What cannot be shown whole is said to be so, and no key answers it.
func TestWhatCannotBeAnsweredHere(t *testing.T) {
	big, _ := json.Marshal(strings.Repeat("a", tooLong))
	rows, _ := json.Marshal(strings.Repeat("a\n", maxRows+1))
	for what, c := range map[string]struct {
		body string
		code int
		says string
	}{
		"an older server":      {`{"error":"not found"}`, 404, "This server is older than the console"},
		"no request":           {asks(), 0, "The server cannot say what is asked"},
		"no hook":              {strings.Replace(asks(bash("q1", "echo", "")), `"bound":true`, `"bound":false`, 1), 0, "only be answered in the session"},
		"too long":             {asks(one("q1", "permission", "Bash", `{"command":`+string(big)+`}`, "")), 0, "too long to be read"},
		"too many lines":       {asks(one("q1", "permission", "Bash", `{"command":`+string(rows)+`}`, "")), 0, "too long to be read"},
		"no plan":              {asks(one("q1", "plan", "ExitPlanMode", `{"planFilePath":"/srv/p.md"}`, "")), 0, "the plan itself did not come"},
		"another kind":         {asks(one("q1", "riddle", "Sphinx", `{}`, "")), 0, "does not know this kind"},
		"an ask without text":  {asks(one("q1", "ask", "AskUserQuestion", `{}`, "")), 0, "came without its text"},
		"an input that is odd": {asks(one("q1", "permission", "Bash", `[1]`, "")), 0, "came without what it is about"},
		"ten choices": {asks(one("q1", "ask", "AskUserQuestion", `{"questions":[{"question":"Which?","options":[`+strings.TrimSuffix(strings.Repeat(`{"label":"x"},`, 9), ",")+`]}]}`, "")),
			0, "more choices than"},
	} {
		s := newStandIn(t)
		if s.set(notesAsk, c.body); c.code != 0 {
			s.set(notesAsk, c.body, c.code)
		}
		m := s.open(80, 24)
		has(t, what, oneLine(hits(m, "w")), c.says, "ress a to attach", "a attach")
		m.stood()
		hits(m, "1", "2", "enter")
		nothing(t, what, s)
	}
}

// Nothing in a question reaches the terminal as a command to it, and nothing
// in it is hidden from the person who says yes.
func TestHiddenCharactersInAQuestionAreWrittenOut(t *testing.T) {
	evil := "echo ok\x1b[2J\x1b]52;c;Zm9v\x07 # \u202egnp.exe\u200b\r\u00a0end\u009b1m"
	raw, _ := json.Marshal(evil)
	in := string(raw)
	s := newStandIn(t)
	for what, q := range map[string]string{
		"a command": one("q1", "permission", "Bash", `{"command":`+in+`,`+in+`:`+in+`}`, `,"suggestions":[{"type":"addRules","rules":[{"toolName":`+in+`}],"behavior":"allow","destination":"session"}]`),
		"an option": one("q1", "ask", "AskUserQuestion", `{"questions":[{"question":`+in+`,"header":`+in+`,"options":[{"label":`+in+`,"description":`+in+`,"preview":`+in+`}]}]}`, ""),
		"a plan":    one("q1", "plan", "ExitPlanMode", `{"plan":`+in+`}`, ""),
	} {
		s.set(notesAsk, asks(q))
		m := s.open(100, 50)
		for _, keys := range [][]string{nil, {"1"}, {"w"}} {
			hits(m, keys...)
			for _, r := range strings.ReplaceAll(m.View(), "\x1b[", "") {
				if hidden(r) {
					t.Errorf("%s, after %q: %U reaches the terminal", what, keys, r)
				}
			}
			hasNot(t, what, m.View(), "\x1b[2J", "\x1b]")
		}
		has(t, what, hits(m), `\x1b[2J`, `\x1b]52`, `\u{202e}gnp`, `\u{200b}\x0d\xa0end\x9b1m`, "characters that cannot be seen")
		m.stood()
		hits(m, "1")
		_, sent := only(t, s)
		if what == "an option" && !reflect.DeepEqual(sent["answers"], map[string]any{evil: evil}) {
			t.Errorf("the answer is not the exact text: %q", sent["answers"])
		}
		hasNot(t, what+", answered", m.View(), "\x1b[2J", "\x1b]", "\u202e")
	}
}

func TestEveryQuestionFits(t *testing.T) {
	s := newStandIn(t)
	long := strings.Repeat("abcdefghi ", 40)
	for _, q := range []string{bash("q1", long, always), one("q2", "ask", "AskUserQuestion", strings.ReplaceAll(colourAsk, "Warm", long), ""),
		one("q3", "plan", "ExitPlanMode", `{"plan":"`+long+`"}`, "")} {
		s.set(notesAsk, asks(q))
		for _, size := range [][2]int{{60, 18}, {80, 24}, {200, 50}} {
			m := s.open(size[0], size[1])
			for _, keys := range [][]string{nil, {"1"}, {"w"}, {"pgdown"}, {"pgdown", "pgdown"}} {
				hits(m, keys...)
				m.stood()
				lines := strings.Split(m.View(), "\n")
				if len(lines) != size[1] {
					t.Errorf("%v: %d rows", size, len(lines))
				}
				for _, l := range lines {
					if lipgloss.Width(l) > size[0] {
						t.Errorf("%v: %d columns: %q", size, lipgloss.Width(l), l)
					}
				}
			}
		}
	}
}

func TestAskScreens(t *testing.T) {
	s := newStandIn(t)
	s.set("GET /v1/sessions", `{"sessions":[{"name":"notes","state":"attention","title":"Release notes"}]}`)
	since := func(q string) string {
		return q[:strings.Index(q, `"since":`)] + `"since":0,` + q[strings.Index(q, `"bound"`):]
	}
	for name, c := range map[string]struct {
		q    string
		w, h int
		keys []string
	}{
		"ask-permission-80x24": {since(bash("q1", "npm test -- --watch=false && npm run build", "")), 80, 24, []string{"w"}},
		"ask-colour-60x18":     {since(one("q1", "ask", "AskUserQuestion", colourAsk, "")), 60, 18, []string{"w"}},
		"ask-panel-80x24":      {since(bash("q1", "npm test -- --watch=false && npm run build", "")), 80, 24, []string{"1"}},
	} {
		s.set(notesAsk, asks(c.q))
		m := s.open(c.w, c.h)
		golden(t, name, hits(m, c.keys...))
	}
}

// An answer went out and no reply came. What is said next says so, whatever has
// become of the question.
func TestAfterALostReply(t *testing.T) {
	lose := func() (*standIn, *model) {
		s, m := asksNow(t, 80, 24, bash("q1", "echo old", ""))
		s.set("POST /v1/sessions/notes/questions/q1", awayAnswer, 502)
		has(t, "lost", hits(m, "1"), "the server did not answer", "echo old")
		only(t, s)
		return s, m
	}
	s, m := lose()
	s.set(notesAsk, asks(bash("q2", "echo new", "")))
	works(m, m.loadAsk(false))
	screen := hits(m)
	has(t, "another question", screen, "echo new", "Your answer to the one before was sent, but no reply came")
	hasNot(t, "another question", screen, "Nothing was sent")

	s, m = lose()
	s.set(notesAsk, asks())
	works(m, m.loadAsk(false))
	has(t, "over", hits(m), "Your answer was sent, but no reply to it came")

	// It still stands, and is answered again: the server has taken the first.
	s, m = lose()
	s.set("POST /v1/sessions/notes/questions/q1", `{"error":"gone","reason":"gone"}`, 409)
	m.stood()
	screen = hits(m, "1")
	has(t, "again", screen, "was sent, but no reply came")
	hasNot(t, "again", screen, "not sent")
}

func TestFromOneQuestionToTheNext(t *testing.T) {
	odd := one("q0", "riddle", "Sphinx", `{}`, "")
	// One session, and one of its questions is not for here.
	_, m := asksNow(t, 80, 24, odd+","+bash("q1", "echo one", "")+","+bash("q2", "echo two", ""))
	has(t, "the first", hits(m), "does not know this kind", "2 more after it", "tab next question")
	has(t, "the second", hits(m, "tab"), "echo one", "1 more after it")
	works(m, m.loadAsk(false)) // a poll leaves it there
	has(t, "after a poll", hits(m), "echo one", "1 more after it")
	screen := hits(m, "tab")
	has(t, "the third", screen, "echo two")
	hasNot(t, "the third", screen, "more after it")
	has(t, "around", hits(m, "tab"), "does not know this kind")

	// Two sessions: the other one is next, but not before all of this one that
	// is behind something that cannot be answered here.
	s := newStandIn(t)
	s.set("GET /v1/sessions", `{"sessions":[{"name":"docs","state":"attention"},{"name":"notes","state":"attention"}]}`)
	s.set("GET /v1/sessions/docs/questions", asks(odd, bash("d1", "echo docs", "")))
	s.set(notesAsk, asks(bash("q1", "echo notes", "")))
	m = s.open(80, 24)
	hits(m, "w")
	has(t, "docs", hits(m, "tab"), "echo docs")
	has(t, "notes", hits(m, "tab"), "echo notes")
	has(t, "docs again", hits(m, "tab"), "docs", "does not know this kind")
	nothing(t, "going around", s)
}

// Words of one's own can be taken back and set again, and going one part back
// begins with an empty line.
func TestOnesOwnWordsAgain(t *testing.T) {
	s, m := asksNow(t, 80, 24, one("q1", "ask", "AskUserQuestion", `{"questions":[{"question":"Which?","multiSelect":true,"options":[{"label":"A"}]}]}`, ""))
	hits(m, "2", "oval", "enter", "2")
	has(t, "off", hits(m), "2 [ ] Something else")
	has(t, "on again, with the words", hits(m, "2"), "oval")
	hits(m, "enter", "1", "enter")
	if _, sent := only(t, s); fmt.Sprint(sent["answers"]) != "map[Which?:[A oval]]" {
		t.Errorf("%v", sent["answers"])
	}
}

// In the list of sessions, beside one that waits for its person stands what it
// asks, as on Home, and not the last scrap of its screen.
func TestTheListOfSessionsShowsWhatIsAsked(t *testing.T) {
	m := opens(t, newBuddyCore(t).sock, 120, 30)
	m.scr = scrSessions
	scrap := []string{"2. Yes, and don't ask again fo"}
	m.data.sessions = []session{{Name: "notes", State: new("attention"), Preview: scrap}, {Name: "other", State: new("attention"), Preview: []string{"the end of a screen"}},
		{Name: "over", State: new("working"), Preview: []string{"writing the tests"}}}
	ask := asked{qs: []*card{newCard(question{ID: "q1", Kind: "permission", ToolName: "Bash", Bound: true, Input: json.RawMessage(`{"command":"git push\u001b[2J --tags"}`)})}}
	m.asks = map[string]asked{"notes": ask, "over": ask} // "over" went on: its question is old
	row := func(name string) string {
		for _, l := range strings.Split(ansi.Strip(m.View()), "\n") {
			if f := strings.Index(l, name); f >= 0 && f < 12 {
				return l
			}
		}
		return "no row"
	}
	if l := row("notes"); !strings.Contains(l, "git push") || strings.Contains(l, "ask again") || ansi.StringWidth(l) > 120 {
		t.Errorf("what it asks is not in %q", l)
	}
	if l := row("other"); !strings.Contains(l, "the end of a screen") {
		t.Errorf("a question that is not known: %q", l)
	}
	if l := row("over"); !strings.Contains(l, "writing the tests") || strings.Contains(l, "git push") {
		t.Errorf("one that went on: %q", l)
	}
}
