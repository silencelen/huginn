package console

import (
	"encoding/json"
	"fmt"
	"strings"
	"sync"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/x/ansi"
	"github.com/muesli/termenv"
)

// These go through the program itself: what counts is when it writes to the
// terminal, and that a test with a model in its hands cannot say.

// watched is a model on which every message is looked at from inside, in the
// program's own turn.
type watched struct {
	*model
	look func(m *model, msg tea.Msg)
}

func (w watched) Update(msg tea.Msg) (tea.Model, tea.Cmd) {
	_, cmd := w.model.Update(msg)
	w.look(w.model, msg)
	return w, cmd
}

// slow is a terminal that takes nothing while it is held.
type slow struct {
	*glass
	hold sync.Mutex
}

func (s *slow) Write(p []byte) (int, error) {
	s.hold.Lock()
	defer s.hold.Unlock()
	return s.glass.Write(p)
}

func (g *glass) hasWritten(words string) bool {
	g.mu.Lock()
	defer g.mu.Unlock()
	return strings.Contains(ansi.Strip(g.wrote.String()), words)
}

// awaits waits for something that is sure to come.
func awaits(t *testing.T, what string, is func() bool) {
	t.Helper()
	for end := time.Now().Add(30 * time.Second); !is(); time.Sleep(2 * time.Millisecond) {
		if time.Now().After(end) {
			t.Fatalf("%s does not come", what)
		}
	}
}

func key(k string) tea.KeyMsg {
	if k == "pgdown" {
		return tea.KeyMsg{Type: tea.KeyPgDown}
	}
	return tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune(k)}
}

func manyLines(n int) string {
	var lines []string
	for i := range n {
		lines = append(lines, fmt.Sprintf("echo step-%03d", i))
	}
	return strings.Join(lines, "\n")
}

// Whatever keys come, and however fast: at the moment the page takes itself for
// read, every line of it has been written to the terminal.
func TestReadIsWhatWasWritten(t *testing.T) {
	const n = 100
	s := newStandIn(t)
	s.set(notesAsk, asks(bash("q1", manyLines(n), "")))
	m := s.open(80, 24)
	m.turn = writeFor
	g := newGlass(t, 80, 24)
	read := make(chan string, 1)
	p := runs(t, g, watched{m, func(m *model, _ tea.Msg) {
		if m.q.all && len(read) == 0 {
			missing := ""
			for i := range n {
				if line := fmt.Sprintf("step-%03d", i); !g.hasWritten(line) {
					missing += " " + line
				}
			}
			if !g.hasWritten("1  Yes, this once") {
				missing += " the choices"
			}
			read <- missing
		}
	}})
	p.Send(key("w"))
	awaits(t, "the question", func() bool { return g.hasWritten("step-000") })
	for end := time.Now().Add(30 * time.Second); len(read) == 0; {
		if time.Now().After(end) {
			t.Fatal("it is never read")
		}
		for range 7 { // seven at once, much faster than the screen is written
			p.Send(key("pgdown"))
		}
		time.Sleep(time.Millisecond)
	}
	if missing := <-read; missing != "" {
		t.Errorf("taken for read, and never written:%s", missing)
	}
	nothing(t, "nobody pressed a number", s)
}

// A machine with no time to spare: the renderer comes to a frame long after it
// was made. What it has not come to has not been read, however many keys came.
func TestALateRendererMakesNothingRead(t *testing.T) {
	const n = 60
	s := newStandIn(t)
	s.set(notesAsk, asks(bash("q1", manyLines(n), "")))
	m := s.open(80, 24)
	m.turn = writeFor
	g := newGlass(t, 80, 24)
	early := make(chan string, 1)
	p := runs(t, g, watched{m, func(m *model, _ tea.Msg) {
		for i := range min(m.q.seenTo-1, n) { // the first row is a heading
			if line := fmt.Sprintf("step-%03d", i); !g.hasWritten(line) && len(early) == 0 {
				early <- line
			}
		}
	}}, tea.WithFPS(2))
	p.Send(key("w"))
	awaits(t, "the question", func() bool { return g.hasWritten("step-000") })
	for range 12 {
		p.Send(key("pgdown"))
		time.Sleep(writeFor + 20*time.Millisecond)
	}
	select {
	case line := <-early:
		t.Errorf("%s is taken for read, and was not written yet", line)
	default:
	}
	nothing(t, "nobody pressed a number", s)
}

// A terminal at the end of a slow line: the frame with the question is still on
// its way when the number is pressed, and the time it takes is no time to read.
func TestASlowTerminalGivesNoTimeToRead(t *testing.T) {
	s := newStandIn(t)
	s.set(notesAsk, asks(bash("q1", "echo old", "")))
	m := s.open(80, 24)
	m.turn = writeFor
	g := &slow{glass: newGlass(t, 80, 24)}
	pressed := make(chan bool, 9)
	p := tea.NewProgram(watched{m, func(m *model, msg tea.Msg) {
		if k, ok := msg.(tea.KeyMsg); ok && k.String() == "1" {
			pressed <- m.q.sending
		}
	}}, append(m.onScreen(), tea.WithOutput(g), tea.WithInput(nil), tea.WithoutSignalHandler())...)
	over := make(chan error, 1)
	go func() { _, err := p.Run(); over <- err }()
	t.Cleanup(func() { p.Quit(); <-over })
	p.Send(tea.WindowSizeMsg{Width: 80, Height: 24})
	awaits(t, "the first screen", func() bool { return g.hasWritten("needs you") })
	g.hold.Lock()
	go func() { // both wait with the program, which may be at the terminal already
		p.Send(key("w"))
		p.Send(key("1"))
	}()
	time.Sleep(settleFor + calmFor)
	g.hold.Unlock()
	if <-pressed {
		t.Fatal("the number answered what had only just been written")
	}
	awaits(t, "the question", func() bool { return g.hasWritten("echo old") })
	nothing(t, "at once", s)
	time.Sleep(settleFor + 100*time.Millisecond)
	p.Send(key("1"))
	if !<-pressed {
		t.Error("now it has stood there long enough")
	}
}

// Another question comes while a number is held down, first under an answer and
// then by itself.
func TestANumberHeldDownWhileTheQuestionChanges(t *testing.T) {
	s := newStandIn(t)
	s.set(notesAsk, asks(bash("q1", "echo one", ""), bash("q2", "echo two", "")))
	m := s.open(80, 24)
	g := newGlass(t, 80, 24)
	p := runs(t, g, m)
	p.Send(key("w"))
	awaits(t, "the question", func() bool { return g.hasWritten("echo one") })
	time.Sleep(settleFor + 200*time.Millisecond)
	var sent []string
	for i := range 80 { // about as a keyboard repeats it
		p.Send(key("1"))
		if sent = append(sent, s.took()...); i == 40 {
			s.set(notesAsk, asks(bash("q3", "rm -r /srv/site", "")))
			p.Send(askTick{1})
		}
		time.Sleep(25 * time.Millisecond)
	}
	if len(sent) != 1 || !strings.HasPrefix(sent[0], "POST /v1/sessions/notes/questions/q1 ") {
		t.Errorf("sent %q, want one answer to the first", sent)
	}
	awaits(t, "the third", func() bool { return g.hasWritten("rm -r /srv/site") })
}

// The words that stand on the terminal are what the number answers: a mark that
// is not written yet is not sent with Enter.
func TestEnterSendsTheMarksThatAreWritten(t *testing.T) {
	s := newStandIn(t)
	s.set(notesAsk, asks(one("q1", "ask", "AskUserQuestion", `{"questions":[{"question":"Which?","multiSelect":true,"options":[{"label":"A"},{"label":"B"}]}]}`, "")))
	m := s.open(80, 24)
	hits(m, "w")
	m.stood()
	m.turn = time.Hour // nothing is written any more
	m.Update(key("1"))
	m.View()
	m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if m.View(); m.q.sending {
		t.Fatal("sent before the mark was on the terminal")
	}
	m.turn = 0
	m.stood()
	m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if !m.q.sending {
		t.Error("now it is there")
	}
}

// What is pasted answers nothing: neither as the terminal marks it, nor in the
// line for one's own words.
func TestAPasteAnswersNothing(t *testing.T) {
	s, m := asksNow(t, 80, 24, bash("q1", "echo", always))
	for _, what := range []string{"1\n", "1", "\n", "1\n1\n1\n", "4\r"} {
		m.stood()
		_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune(what), Paste: true})
		m.View()
		works(m, cmd)
		nothing(t, fmt.Sprintf("%q", what), s)
		hits(m, "1") // and what is typed right after it
		nothing(t, fmt.Sprintf("after %q", what), s)
	}
	m.stood()
	hits(m, "3")
	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune("use pnpm\n1\n"), Paste: true})
	works(m, cmd)
	nothing(t, "in the line", s)
	if m.input == nil {
		t.Fatal("the paste closed the line")
	}
	hits(m, "enter")
	if _, sent := only(t, s); sent["message"] != "use pnpm 1" {
		t.Errorf("%q", sent["message"])
	}

	// The same as bytes, read as the program reads them.
	s.set(notesAsk, asks(bash("q2", "echo two", "")))
	m = s.open(80, 24)
	m.turn = writeFor
	g := newGlass(t, 80, 24)
	in := make(typed, 4)
	seen := make(chan string, 16)
	p := tea.NewProgram(watched{m, func(m *model, msg tea.Msg) {
		if k, ok := msg.(tea.KeyMsg); ok {
			seen <- k.String()
		}
	}}, append(m.onScreen(), tea.WithOutput(g), tea.WithInput(in), tea.WithoutSignalHandler())...)
	over := make(chan error, 1)
	go func() { _, err := p.Run(); over <- err }()
	t.Cleanup(func() { p.Quit(); close(in); <-over })
	p.Send(tea.WindowSizeMsg{Width: 80, Height: 24})
	in <- "w"
	awaits(t, "the question", func() bool { return g.hasWritten("echo two") })
	time.Sleep(settleFor + 200*time.Millisecond)
	in <- "\x1b[200~1\n\x1b[201~"
	for <-seen != "[1\n]" {
	}
	time.Sleep(50 * time.Millisecond)
	nothing(t, "a paste in brackets", s)
}

// typed is a keyboard.
type typed chan string

func (in typed) Read(p []byte) (int, error) {
	s, ok := <-in
	if !ok {
		select {}
	}
	return copy(p, s), nil
}

// The wheel of a mouse comes as arrow keys (the console does not ask for more),
// several at once. It reads no further than what was written, and a number
// right after it is no answer. A mouse event itself does nothing.
func TestTheMouseAnswersNothing(t *testing.T) {
	s, m := asksNow(t, 80, 24, bash("q1", manyLines(60), ""))
	m.turn = time.Hour // nothing more is written
	for range 90 {
		m.Update(tea.KeyMsg{Type: tea.KeyDown})
		m.View()
	}
	if m.q.all || m.q.scroll > 24 {
		t.Errorf("turning the wheel once read as far as row %d, all of it: %v", m.q.scroll, m.q.all)
	}
	m.turn, m.beating = 0, false
	for !m.q.all {
		hits(m, "down", "down", "down")
	}
	hits(m, "1")
	nothing(t, "right after the wheel", s)
	m.stood()
	for _, b := range []tea.MouseButton{tea.MouseButtonLeft, tea.MouseButtonWheelDown, tea.MouseButtonWheelUp} {
		_, cmd := m.Update(tea.MouseMsg{X: 3, Y: 20, Button: b, Action: tea.MouseActionPress})
		works(m, cmd)
	}
	nothing(t, "a click", s)
}

// The buddy never stands over a question.
func TestTheBuddyLeavesTheQuestionAlone(t *testing.T) {
	colours(t, termenv.TrueColor)
	m := opens(t, newBuddyCore(t).sock, 120, 30)
	m.data.sessions = []session{{Name: "notes", State: new("attention")}}
	m.asks["notes"] = asked{qs: []*card{newCard(question{ID: "q1", Kind: "permission", ToolName: "Bash", Bound: true, Input: json.RawMessage(`{"command":"echo"}`)})}}
	if m.View() == m.text() {
		t.Fatal("it is not on Home either")
	}
	m.openAsk("notes")
	if v := m.View(); v != m.text() || !strings.Contains(v, "Yes, this once") {
		t.Errorf("something is over the question:\n%s", ansi.Strip(v))
	}
}

// Attaching hands the terminal to the session. The question that is there again
// afterwards has not been looked at, and the keys may have been for the session.
func TestBackFromTheSessionItStandsAnew(t *testing.T) {
	s, m := asksNow(t, 80, 24, bash("q1", "echo", ""))
	m.Update(done{text: "back from notes", left: &left{name: "notes"}})
	hits(m)
	m.View()
	hits(m, "1")
	nothing(t, "at once", s)
	m.stood()
	hits(m, "1")
	only(t, s)
}

// Letters that leave the page, or act, do nothing in the middle of a line that
// was meant for something else.
func TestTheRestOfALineLeavesThePageAlone(t *testing.T) {
	s, m := asksNow(t, 80, 24, bash("q1", "echo old", ""))
	hits(m, "3", "use")
	s.set(notesAsk, asks(bash("q2", "echo new", "")))
	works(m, m.loadAsk(false))
	for _, r := range " quick hacks: are ok? a1" {
		_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
		m.View()
		if works(m, cmd); m.scr != scrAsk || m.pal != nil || m.input != nil {
			t.Fatalf("%q led somewhere else", r)
		}
	}
	nothing(t, "typed for another question", s)
}
