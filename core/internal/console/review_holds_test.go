package console

import (
	"fmt"
	"math/rand"
	"regexp"
	"strings"
	"testing"

	tea "github.com/charmbracelet/bubbletea"
)

// Attacks that the question page stood: these are green.

// Whatever comes between (keys, other sizes, a server that goes away, a line
// at the bottom), a number answers only when every row has been in a frame.
func TestReviewEveryRowWasInAFrame(t *testing.T) {
	step := regexp.MustCompile(`step-\d\d\d`)
	r := rand.New(rand.NewSource(7))
	for range 25 {
		s := newStandIn(t)
		var lines []string
		n := 30 + r.Intn(60)
		for i := range n {
			lines = append(lines, fmt.Sprintf("echo step-%03d", i))
		}
		s.set(notesAsk, asks(bash("q1", strings.Join(lines, "\n"), always)))
		m := s.open(80, 24)
		seen := map[string]bool{}
		look := func() {
			for _, x := range step.FindAllString(hits(m), -1) {
				seen[x] = true
			}
		}
		hits(m, "w")
		look()
		for i := range 60 {
			switch r.Intn(9) {
			case 0:
				m.Update(tea.WindowSizeMsg{Width: 60 + r.Intn(100), Height: 18 + r.Intn(20)})
			case 1:
				m.Update(tea.WindowSizeMsg{Width: 30, Height: 9})
			case 2:
				m.say(strings.Repeat("words ", 40), false)
			case 3:
				s.goes(r.Intn(2) == 0)
				works(m, m.fetch())
			case 4:
				hits(m, "g")
			case 5:
				m.stood()
				hits(m, "3")
				look()
				if m.input != nil {
					hits(m, "esc")
				}
			default:
				hits(m, []string{"pgdown", "end", "down"}[r.Intn(3)])
			}
			look()
			if m.q.all {
				if len(seen) != n {
					t.Fatalf("after %d steps all is taken for read, with %d of %d rows seen", i, len(seen), n)
				}
				break
			}
			if m.scr != scrAsk {
				t.Fatalf("on screen %d", m.scr)
			}
		}
	}
}

// A key held down answers one question, never the next.
func TestReviewAHeldKey(t *testing.T) {
	s := newStandIn(t)
	s.set(notesAsk, asks(bash("q1", "echo one", ""), bash("q2", "echo two", ""), bash("q3", "echo three", "")))
	m := s.open(80, 24)
	hits(m, "w")
	m.stood()
	for range 60 {
		hits(m, "1")
	}
	if route, _ := only(t, s); !strings.HasSuffix(route, "/q1") {
		t.Error(route)
	}
}
