package console

import (
	"fmt"
	"strconv"
	"strings"
	"sync"
	"testing"
	"unicode/utf8"

	"github.com/charmbracelet/lipgloss"
)

// glass is as much of a terminal as the console needs: what stands in each of its cells, in which colours, and which
// of them were written to. A sequence it does not know fails the test, as nothing may reach a terminal that is not meant to.
type glass struct {
	t       *testing.T
	mu      sync.Mutex
	w, h    int
	cells   [][]pane
	x, y    int
	look    pane
	wide    func(letter string) int // how many columns a letter has here: it goes letter by letter, as xterm does
	runs    bool                    // what is written over the edge goes on in the next row
	moves   bool                    // that may happen here, and the screen moves up at its end. Else it fails the test
	wrote   strings.Builder         // all of it
	bytes   int
	writes  int
	touched map[[2]int]bool
	seen    []string // the other private modes that were set and unset
}

type pane struct {
	text   string
	fg, bg string // as in the sequence that set them, without its 38; or 48;
	more   string // bold and the rest
}

func newGlass(t *testing.T, w, h int) *glass {
	g := &glass{t: t, w: w, h: h, wide: lipgloss.Width, runs: true, touched: map[[2]int]bool{}}
	for range h {
		g.cells = append(g.cells, blank(w))
	}
	return g
}

func blank(w int) []pane {
	row := make([]pane, w)
	for i := range row {
		row[i].text = " "
	}
	return row
}

func (g *glass) Read([]byte) (int, error) { select {} }

func (g *glass) Write(p []byte) (int, error) {
	g.mu.Lock()
	defer g.mu.Unlock()
	g.bytes += len(p)
	g.writes++
	g.wrote.Write(p)
	s := string(p)
	for s != "" {
		switch {
		case strings.HasPrefix(s, "\x1b["):
			end := strings.IndexFunc(s[2:], func(r rune) bool { return r >= 0x40 && r <= 0x7e }) + 2
			if end < 2 {
				g.t.Errorf("a sequence without an end: %q", s)
				return len(p), nil
			}
			g.does(s[2:end], s[end])
			s = s[end+1:]
		case strings.HasPrefix(s, "\x1b]2;huginn\x07"):
			s = strings.TrimPrefix(s, "\x1b]2;huginn\x07")
		case s[0] == '\r':
			g.x, s = 0, s[1:]
		case s[0] == '\n':
			s = s[1:]
			g.down()
		case s[0] < 0x20 || s[0] == 0x7f:
			g.t.Errorf("a control code reached the terminal: %q", s[:min(len(s), 40)])
			return len(p), nil
		default:
			r, n := utf8.DecodeRuneInString(s)
			g.puts(string(r))
			s = s[n:]
		}
	}
	return len(p), nil
}

func (g *glass) down() {
	if g.y < g.h-1 {
		g.y++
	} else if g.moves {
		g.cells = append(g.cells[1:], blank(g.w))
	}
}

func (g *glass) puts(ch string) {
	w := g.wide(ch)
	if g.runs && g.moves && g.x+w > g.w {
		g.x = 0
		g.down()
	}
	if !g.runs && g.x+w > g.w {
		if w > 1 {
			return
		}
		g.x = g.w - w
	}
	if g.x+w > g.w || g.y >= g.h {
		g.t.Errorf("%q is written at column %d of row %d, past the edge", ch, g.x, g.y)
		return
	}
	if row := g.cells[g.y]; w > 0 { // of a wide letter that is half written over nothing stays
		if row[g.x].text == "" {
			row[g.x-1].text = " "
		}
		if end := g.x + w; end < g.w && row[end].text == "" {
			row[end].text = " "
		}
	}
	at := g.look
	at.text = ch
	for i := range w {
		g.cells[g.y][g.x+i] = at
		g.touched[[2]int{g.y, g.x + i}] = true
		at.text = ""
	}
	g.x += w
}

func (g *glass) does(params string, final byte) {
	num := func(d int) int {
		if n, err := strconv.Atoi(params); err == nil {
			return n
		}
		return d
	}
	switch final {
	case 'm':
		g.colours(strings.Split(params, ";"))
	case 'C':
		g.x = min(g.x+num(1), g.w-1)
	case 'G':
		g.x = min(max(num(1), 1), g.w) - 1
	case 'H':
		row, col, _ := strings.Cut(params, ";")
		y, _ := strconv.Atoi(row)
		x, _ := strconv.Atoi(col)
		g.y, g.x = max(y-1, 0), max(x-1, 0)
	case 'K':
		from := g.x
		if params == "2" {
			from = 0
		}
		from = min(from, g.w-1)
		copy(g.cells[g.y][from:], blank(g.w-from))
	case 'J':
		if params != "2" {
			copy(g.cells[g.y][g.x:], blank(g.w-g.x))
		}
		for y := range g.cells {
			if params == "2" || y > g.y {
				g.cells[y] = blank(g.w)
			}
		}
	case 'h', 'l':
		if params == "?7" {
			g.runs = final == 'h'
			return
		}
		g.seen = append(g.seen, params+string(final))
	default:
		g.t.Errorf("a sequence nobody means: CSI %q %c", params, final)
	}
}

func (g *glass) colours(p []string) {
	for i := 0; i < len(p); i++ {
		switch v := p[i]; {
		case v == "" || v == "0":
			g.look = pane{}
		case v == "38" || v == "48":
			n := map[string]int{"5": 2, "2": 4}[p[i+1]]
			if n == 0 || i+n >= len(p) {
				g.t.Errorf("a colour nobody knows: %q", p)
				return
			}
			c := strings.Join(p[i+1:i+1+n], ";")
			if v == "38" {
				g.look.fg = c
			} else {
				g.look.bg = c
			}
			i += n
		case v == "39":
			g.look.fg = ""
		case v == "49":
			g.look.bg = ""
		case v == "1":
			g.look.more = "bold"
		default:
			g.t.Errorf("a look nobody knows: %q", p)
		}
	}
}

// shows is what a person sees: letters with their colour, and blocks as the two pixels of a cell, however they were written.
func (g *glass) shows() []string {
	g.mu.Lock()
	defer g.mu.Unlock()
	var all []string
	for _, row := range g.cells {
		var b strings.Builder
		for _, c := range row {
			switch c.text {
			case " ", "▀", "▄", "█":
				top, bottom := c.bg, c.bg
				if c.text == "▀" || c.text == "█" {
					top = c.fg
				}
				if c.text == "▄" || c.text == "█" {
					bottom = c.fg
				}
				if top == "" && bottom == "" {
					b.WriteByte(' ')
				} else {
					fmt.Fprintf(&b, "<%s|%s>", top, bottom)
				}
			default:
				fmt.Fprintf(&b, "%s{%s %s %s}", c.text, c.fg, c.bg, c.more)
			}
		}
		all = append(all, strings.TrimRight(b.String(), " "))
	}
	return all
}

// reads is what stands in its rows, without their looks.
func (g *glass) reads() (all []string) {
	g.mu.Lock()
	defer g.mu.Unlock()
	for _, row := range g.cells {
		var b strings.Builder
		for _, c := range row {
			b.WriteString(c.text)
		}
		all = append(all, strings.TrimRight(b.String(), " "))
	}
	return all
}

// written is glass of one row on which s was written.
func written(t *testing.T, w int, s string) *glass {
	t.Helper()
	g := newGlass(t, w, 1)
	g.Write([]byte(s))
	return g
}
