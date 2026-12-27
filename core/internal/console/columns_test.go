package console

import (
	"math/rand"
	"strconv"
	"strings"
	"testing"
	"time"
	"unicode/utf8"

	"github.com/charmbracelet/lipgloss"
	"github.com/charmbracelet/x/ansi"
)

// Terminals disagree on how wide some signs are. Whatever this one makes of
// them, everything else stands where it belongs, however often a line is written
// again, and no sign takes the screen over its edge.
func TestSignsOfAnUnsureWidth(t *testing.T) {
	const wide, tall, at = 60, 6, 40
	signs := []string{"⚠️", "✔️", "ℹ️", "1️⃣", "⌚︎", "🇫🇷", "👍🏽", "👩‍💻", "👨‍👩‍👧", "🏳️‍🌈", "👩🏽‍💻", "\U0001f3f4\U000e0067\U000e0062\U000e0065\U000e006e\U000e0067\U000e007f", "✅", "❌", "🖥", "🤖"}
	pictograph := func(r rune) bool { return r >= 0x1f000 || r >= 0x231a && r <= 0x2bff && lipgloss.Width(string(r)) == 2 }
	for what, columns := range map[string]func(r rune) int{
		"letter by letter": func(r rune) int { return lipgloss.Width(string(r)) },
		"a skin tone too": func(r rune) int {
			if r >= 0x1f3fb && r <= 0x1f3ff {
				return 2
			}
			return lipgloss.Width(string(r))
		},
		"no emoji are wide": func(r rune) int {
			if pictograph(r) {
				return 1
			}
			return lipgloss.Width(string(r))
		},
		"what joins has a column": func(r rune) int {
			if r == 0x200d || r == 0xfe0f || r == 0xfe0e || r == 0x20e3 {
				return 1
			}
			return lipgloss.Width(string(r))
		},
	} {
		r := rand.New(rand.NewSource(5))
		// A row of words and signs, as wide as the window or less, and the same one with marks where its signs are.
		row := func() (words, marked string) {
			for room := 1 + r.Intn(wide); ; {
				word := ansi.Truncate("abc漢é ●d", min(r.Intn(9), room), "")
				sign := signs[r.Intn(len(signs))]
				words, marked, room = words+word, marked+word, room-lipgloss.Width(word)
				if w := lipgloss.Width(sign); w <= room {
					words, marked, room = words+sign, marked+strings.Repeat("·", w), room-w
				} else {
					return words, marked
				}
			}
		}
		var screens, marks []string
		rows, twins := make([]string, tall), make([]string, tall)
		for range 40 {
			for y := range rows {
				if len(screens) > 0 && r.Intn(3) > 0 {
					continue
				}
				words, marked := row()
				if lipgloss.Width(words) <= at && r.Intn(3) > 0 {
					cells := someCells(r, 18)
					words, marked = line(words, at, cells), line(marked, at, cells)
				}
				rows[y], twins[y] = words, marked
			}
			screens, marks = append(screens, strings.Join(rows, "\n")), append(marks, strings.Join(twins, "\n"))
			for y := range rows {
				if a, b := lipgloss.Width(rows[y]), lipgloss.Width(twins[y]); a != b || a > wide {
					t.Fatalf("a row of %d columns, and %d with marks: %q", a, b, rows[y])
				}
			}
		}
		g := newGlass(t, wide, tall)
		g.wide = func(letter string) int {
			c, _ := utf8.DecodeRuneInString(letter)
			return columns(c)
		}
		p := runs(t, g, slides{all: screens})
		for i := range screens {
			if i > 0 {
				p.Send(nextSlide{})
			}
			want := newGlass(t, wide, tall)
			want.Write([]byte(strings.ReplaceAll(marks[i], "\n", "\r\n")))
			var wrong []string
			for end := time.Now().Add(2 * time.Second); ; time.Sleep(time.Millisecond) {
				if wrong = beside(g, want); len(wrong) == 0 {
					break
				}
				if time.Now().After(end) {
					t.Fatalf("%s, screen %d:\n%s", what, i, strings.Join(wrong, "\n"))
				}
			}
		}
	}
}

// beside are the cells of g that are not as in the other one, but for those that are marked there: these are a sign's.
func beside(g, marked *glass) (wrong []string) {
	g.mu.Lock()
	defer g.mu.Unlock()
	for y := range g.cells {
		for x, want := range marked.cells[y] {
			got := g.cells[y][x]
			if want.text == "·" {
				continue
			}
			if got.text == " " && want.text == " " {
				got.fg, want.fg = "", "" // a blank has only a ground
			}
			if got != want {
				wrong = append(wrong, strings.TrimSpace(strings.Join([]string{"row", strconv.Itoa(y), "column", strconv.Itoa(x), "has", got.text, got.fg, got.bg, "and not", want.text, want.fg, want.bg}, " ")))
			}
		}
	}
	return wrong[:min(len(wrong), 6)]
}

// The columns are said only beside such signs: any other line is written as it is.
func TestOtherLinesAreWrittenAsTheyAre(t *testing.T) {
	rows := []string{"  one", " ● idle  ▲ waits  ○ over", "  漢字 and 한글 and é", "  \x1b[1mbold\x1b[0m … ─ ❯ ✓", "  -> 1 2 3 # *", " keys"}
	screen := strings.Join(rows, "\n")
	g := newGlass(t, 60, len(rows))
	runs(t, g, slides{all: []string{screen}})
	comes(t, g, screen)
	g.mu.Lock()
	defer g.mu.Unlock()
	for _, row := range rows {
		if !strings.Contains(g.wrote.String(), "\n"+row+"\x1b[K") && !strings.Contains(g.wrote.String(), "\r"+row+"\x1b[K") {
			t.Errorf("%q is not written as it is: %q", row, g.wrote.String())
		}
	}
}
