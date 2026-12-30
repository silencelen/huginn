package console

import (
	"fmt"
	"slices"
	"strings"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/mattn/go-runewidth"
	"github.com/muesli/termenv"
)

// wideGlass is a terminal that is set to draw ambiguous characters two columns wide, blocks among them, while the locale
// says nothing of it. Many lines of the console go over its edge then, and on in the next row.
func wideGlass(t *testing.T, w, h int) *glass {
	east := runewidth.NewCondition()
	east.EastAsianWidth = true
	g := newGlass(t, w, h)
	g.wide, g.moves = func(letter string) int { return east.StringWidth(letter) }, true
	return g
}

// afresh is what such a terminal shows when this screen is the first it gets.
func afresh(t *testing.T, w, h int, screen string) *glass {
	t.Helper()
	g := wideGlass(t, w, h)
	runs(t, g, slides{all: []string{screen}})
	stands(t, g, screen)
	return g
}

// stands waits until the last line of this screen, the first one, is there. What a program writes as it starts is no screen
// yet, and whoever goes on at that skips one: when the one after it is like the one before, nothing is written any more.
func stands(t *testing.T, g *glass, screen string) {
	t.Helper()
	lines := strings.Split(strings.TrimRight(plain(screen), " \n"), "\n")
	for end := time.Now().Add(5 * time.Second); !strings.Contains(strings.Join(g.reads(), "\n"), lines[len(lines)-1]); time.Sleep(time.Millisecond) {
		if time.Now().After(end) {
			t.Fatalf("it does not show\n%s", plain(screen))
		}
	}
}

// next shows the screen after this one, and waits until it is written.
func next(t *testing.T, g *glass, p *tea.Program) {
	t.Helper()
	g.mu.Lock()
	was := g.writes
	g.mu.Unlock()
	p.Send(nextSlide{})
	for end := time.Now().Add(5 * time.Second); ; time.Sleep(time.Millisecond) {
		g.mu.Lock()
		is := g.writes
		g.mu.Unlock()
		if is > was {
			return
		}
		if time.Now().After(end) {
			t.Fatal("the next screen does not come")
		}
	}
}

// unread is the first of these lines that no row begins with, or "".
func unread(g *glass, lines []string) string {
	rows := g.reads()
	for _, l := range lines {
		if !slices.ContainsFunc(rows, func(row string) bool { return strings.HasPrefix(row, l) }) {
			return l
		}
	}
	return ""
}

// lies has it asleep: another picture, half as high.
func (c *buddyCore) lies(t *testing.T, m *model) {
	c.sheets["buddy"] = altered(t, "stands", func(s *sheet) {
		s.Key = "asleep"
		for i := range s.Frames {
			s.Frames[i] = slices.Concat(slices.Repeat([]string{strings.Repeat(".", s.Size)}, s.Size/2), s.Frames[i][s.Size/2:])
		}
	})
	c.looks("asleep", nil)
	goes(m, m.askBuddy())
}

// The buddy comes out wrong on such a terminal. But every word can be read as without it, also when it moves, hops, and
// lies down to sleep.
func TestWordsBesideWideBlocks(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	for _, c := range []struct {
		w, h int
		keys []string
	}{{95, 25, nil}, {96, 26, nil}, {100, 24, nil}, {100, 30, nil}, {120, 40, nil}, {80, 24, []string{"1"}}, {100, 30, []string{"1"}}} {
		core := newBuddyCore(t)
		m := opens(t, core.sock, c.w, c.h, c.keys...)
		bare := without(t, core, c.w, c.h, c.keys...)
		words := afresh(t, c.w, c.h, bare).reads()
		if c.keys == nil {
			rows := strings.Split(plain(bare), "\n")
			for i, name := range strings.Fields("sessions chats projects rounds devices usage archive settings core") {
				y := slices.IndexFunc(rows, func(row string) bool { return strings.Contains(row, fmt.Sprintf(" %d %s ", i+1, name)) })
				words = append(words, strings.TrimRight(rows[y], " "))
			}
		}
		screens := []string{m.View()}
		moves := func(n int) {
			for range n {
				clock.strikes(t, m)
				screens = append(screens, m.View())
			}
		}
		moves(4)
		types(m, "p")
		moves(8)
		core.lies(t, m)
		if pl, _ := m.buddyPlace(); pl.p == nil || pl.p.key != "asleep" {
			t.Fatalf("%dx%d %v: it does not sleep", c.w, c.h, c.keys)
		}
		screens = slices.Compact(append(screens, m.View()))
		g := wideGlass(t, c.w, c.h)
		p := runs(t, g, slides{all: screens})
		for i := range screens {
			if i > 0 {
				next(t, g, p)
			}
			for end := time.Now().Add(5 * time.Second); unread(g, words) != ""; time.Sleep(time.Millisecond) {
				if time.Now().After(end) {
					t.Fatalf("%dx%d %v, picture %d of %d: %q cannot be read:\n%s", c.w, c.h, c.keys, i, len(screens), unread(g, words), strings.Join(g.reads(), "\n"))
				}
			}
		}
	}
}

// Wrapping stays off to the end of its line, also behind a sign of an unsure width that is close to the edge.
func TestASignBesideWideBlocks(t *testing.T) {
	colours(t, termenv.TrueColor)
	const england = "\U0001f3f4\U000e0067\U000e0062\U000e0065\U000e006e\U000e0067\U000e007f"
	cells := slices.Repeat([]cell{{"5;1", "5;2"}}, 8)
	g := afresh(t, 60, 4, strings.Join([]string{"  one", line("  "+strings.Repeat("x", 45)+england, 51, cells), "  three", " keys"}, "\n"))
	if got := g.reads(); got[0] != "  one" || !strings.HasPrefix(got[1], "  "+strings.Repeat("x", 45)) || got[2] != "  three" || got[3] != " keys" {
		t.Errorf("the rows are\n%s", strings.Join(got, "\n"))
	}
}

// When it goes, nothing is left of it, whatever has happened on the screen meanwhile: the terminal shows what it would
// show of the last screen alone. So it does when it lies down to sleep, where it stood before.
func TestNothingIsLeftOfWideBlocks(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	for _, c := range []struct {
		w, h int
		keys []string
		how  string
	}{
		{100, 24, nil, "hidden"}, {100, 30, nil, "hidden"}, {80, 24, []string{"1"}, "hidden"}, {100, 30, []string{"1"}, "hidden"},
		{100, 24, nil, "another screen"}, {120, 40, nil, "another screen"}, {80, 24, []string{"1"}, "another screen"}, {100, 30, []string{"1"}, "another screen"},
		{80, 24, []string{"1"}, "no room"}, {100, 30, []string{"1"}, "no room"}, {120, 40, []string{"1"}, "no room"},
		{100, 24, nil, "asleep"}, {100, 30, nil, "asleep"}, {80, 24, []string{"1"}, "asleep"}, {120, 40, []string{"1"}, "asleep"},
	} {
		core := newBuddyCore(t)
		m := opens(t, core.sock, c.w, c.h, c.keys...)
		var screens []string
		for n := range 3 { // it moves, and other lines are written while it is there
			if n > 0 {
				core.many = 1 + n
				goes(m, m.fetch())
				m.say(fmt.Sprintf("Something has happened … · %d", n), true)
			}
			for range 3 {
				screens = append(screens, m.View())
				clock.strikes(t, m)
			}
			if _, ok := m.buddyPlace(); !ok {
				t.Fatalf("%dx%d %v: it is not there", c.w, c.h, c.keys)
			}
		}
		switch c.how {
		case "hidden": // the server shows it no more
			core.view = nil
			goes(m, m.askBuddy())
		case "no room": // beside so many
			core.many = 60
			core.looks("stands", nil)
			goes(m, m.fetch())
		case "another screen":
			types(m, "2")
		case "asleep":
			core.lies(t, m)
		}
		if pl, ok := m.buddyPlace(); ok != (c.how == "asleep") || ok && (pl.p == nil || pl.p.key != "asleep") {
			t.Fatalf("%dx%d %v, %s: it is there: %v", c.w, c.h, c.keys, c.how, ok)
		}
		screens = slices.Compact(append(screens, m.View()))
		g := wideGlass(t, c.w, c.h)
		p := runs(t, g, slides{all: screens})
		stands(t, g, screens[0])
		for range screens[1:] {
			next(t, g, p)
		}
		want := afresh(t, c.w, c.h, screens[len(screens)-1]).shows()
		for end := time.Now().Add(time.Second); !slices.Equal(g.shows(), want); time.Sleep(time.Millisecond) {
			if time.Now().After(end) {
				got := g.shows()
				y := 0
				for got[y] == want[y] {
					y++
				}
				t.Errorf("%dx%d %v, %s: row %d has\n%s\nand not\n%s", c.w, c.h, c.keys, c.how, y, got[y], want[y])
				break
			}
		}
	}
}
