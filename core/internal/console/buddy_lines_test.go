package console

import (
	"math/rand"
	"reflect"
	"strings"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
)

// slides shows one screen after the other.
type slides struct {
	all []string
	at  int
}

type nextSlide struct{}

func (s slides) Init() tea.Cmd { return nil }
func (s slides) View() string  { return s.all[s.at] }
func (s slides) Update(msg tea.Msg) (tea.Model, tea.Cmd) {
	if _, ok := msg.(nextSlide); ok {
		s.at++
	}
	return s, nil
}

// runs is a program whose terminal is g, as console.Run starts it.
func runs(t *testing.T, g *glass, m tea.Model, more ...tea.ProgramOption) *tea.Program {
	t.Helper()
	on := onScreen()
	switch m := m.(type) {
	case *model:
		m.turn, on = writeFor, m.onScreen()
	case watched:
		on = m.model.onScreen()
	}
	p := tea.NewProgram(m, append(append(on, tea.WithOutput(g), tea.WithInput(nil), tea.WithoutSignalHandler()), more...)...)
	over := make(chan error, 1)
	go func() { _, err := p.Run(); over <- err }()
	t.Cleanup(func() { p.Quit(); <-over })
	p.Send(tea.WindowSizeMsg{Width: g.w, Height: g.h})
	return p
}

// comes waits until the terminal shows this screen, and says what it shows when it does not.
func comes(t *testing.T, g *glass, screen string) {
	t.Helper()
	want := newGlass(t, g.w, g.h)
	want.Write([]byte(strings.ReplaceAll(screen, "\n", "\r\n")))
	for end := time.Now().Add(5 * time.Second); ; time.Sleep(2 * time.Millisecond) {
		got := g.shows()
		if reflect.DeepEqual(got, want.shows()) {
			return
		}
		if time.Now().After(end) {
			t.Fatalf("the terminal shows\n%s\nand not\n%s", strings.Join(got, "\n"), strings.Join(want.shows(), "\n"))
		}
	}
}

// Through the renderer itself: from one screen to the next only the buddy's cells are written, and the words beside
// it again only when they change. Whatever comes after what, the terminal shows what the last screen says.
func TestMovingWritesNothingElse(t *testing.T) {
	r := rand.New(rand.NewSource(3))
	const wide, tall, at = 60, 6, 40
	words := []string{"  one", "  \x1b[1;38;2;1;2;3mtwo\x1b[0m words", "", "  four", "  five", " keys"}
	all := []string{}
	moved := map[int]bool{} // the screens on which nothing but the buddy is new
	for i := range 60 {
		switch r.Intn(6) {
		case 0:
			words[r.Intn(len(words))] = "  " + strings.Repeat("x", r.Intn(30))
		default:
			moved[i] = i > 0
		}
		rows := make([]string, tall)
		for y := range rows {
			rows[y] = line(words[y], at, someCells(r, 18))
			if y == 0 {
				rows[y] = words[y]
			}
		}
		all = append(all, strings.Join(rows, "\n"))
	}
	g := newGlass(t, wide, tall)
	p := runs(t, g, slides{all: all})
	comes(t, g, all[0])
	for i := 1; i < len(all); i++ {
		g.mu.Lock()
		g.touched = map[[2]int]bool{}
		g.mu.Unlock()
		p.Send(nextSlide{})
		comes(t, g, all[i])
		g.mu.Lock()
		for c := range g.touched {
			if moved[i] && c[1] < at {
				t.Errorf("screen %d writes row %d, column %d again, where the words are", i, c[0], c[1])
			}
		}
		g.mu.Unlock()
	}
}
