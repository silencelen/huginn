package console

import (
	"math"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/charmbracelet/lipgloss"
	"github.com/charmbracelet/x/ansi"
	"github.com/lucasb-eyer/go-colorful"
	"github.com/mattn/go-runewidth"
	"github.com/muesli/termenv"
)

// The buddy's pictures in half blocks: a cell of the terminal is two of their
// pixels, one above the other, and what is see-through in a picture stays the
// terminal's own ground.
//
// A sheet is data from the server. What is wrong in one is left out, and only
// numbers made from its colours are ever written, never its own text.

// sheet is one as the server sends it (docs/reference/api.md, /v1/buddy/sheet).
type sheet struct {
	Key     string                 `json:"key"`
	Size    int                    `json:"size"`
	Palette map[string]string      `json:"palette"`
	Frames  [][]string             `json:"frames"`
	Clips   map[string][][]float64 `json:"clips"`
}

// most is how much of an answer is read for a sheet. What is longer comes to no end, and is none.
func (*sheet) most() int64 { return 256 << 10 }

// The clips a sheet can have, of those the console shows.
const (
	clipNow    = "now"     // the buddy, over and over
	clipEgg    = "waiting" // the egg, over and over
	clipPetted = "petted"  // its answer to a touch, once
	clipWalk   = "walk"    // on the move: the answer of one that looks over an edge, which has no other
)

const (
	stepLeast = 30 * time.Millisecond
	stepMost  = time.Minute

	// The largest sheet that is one. The server's have pictures of 32 by 32, some 20 of them in 40 colours, and as many steps.
	sizeMost     = 128
	picturesMost = 400
	inksMost     = 200
	stepsMost    = 600
)

// step is one of a clip: a picture, for how long, and by how many pixels it is moved.
type step struct {
	picture int
	long    time.Duration
	dx, dy  int
}

// ink is a colour as a sequence has it after its 38; or 48;. "" is none: the terminal's own.
type ink string

// cell is what one cell shows: two pixels, one above the other.
type cell struct{ top, bottom ink }

// figure is a picture in cells, row by row from its feet upwards.
type figure [][]cell

// span is the part of a row that something fills: from this column up to, and without, that one.
type span struct{ from, to int }

// pictures is a sheet that can be painted, in the colours this terminal has.
type pictures struct {
	key    string
	size   int
	frames [][]string
	inks   map[rune]ink
	clips  map[string][]step
	reach  map[string][]span // as far as the steps of a clip ever go, row by row from the feet upwards
	weight int               // in bytes, about
}

// newPictures makes a sheet ready to be painted. Nil: there is nothing in it, or too much.
func newPictures(s sheet, profile termenv.Profile) *pictures {
	if s.Size < 1 || s.Size > sizeMost || len(s.Frames) == 0 || len(s.Frames) > picturesMost || len(s.Palette) > inksMost {
		return nil
	}
	for _, steps := range s.Clips {
		if len(steps) > stepsMost {
			return nil
		}
	}
	p := &pictures{key: s.Key, size: s.Size, frames: s.Frames, inks: map[rune]ink{}, clips: map[string][]step{}, reach: map[string][]span{}}
	for letter, hex := range s.Palette {
		if r, n := utf8.DecodeRuneInString(letter); n > 0 && n == len(letter) {
			p.inks[r] = inkOf(hex, profile)
		}
	}
	for _, name := range []string{clipNow, clipEgg, clipPetted, clipWalk} {
		for _, n := range s.Clips[name] {
			if len(n) < 2 || n[0] < 0 || n[0] >= float64(len(s.Frames)) {
				continue
			}
			n = append(n[:len(n):len(n)], 0, 0)
			far := float64(s.Size)
			within := func(v float64) int { return int(min(max(v, -far), far)) }
			long := min(max(n[1], float64(stepLeast/time.Millisecond)), float64(stepMost/time.Millisecond))
			p.clips[name] = append(p.clips[name], step{int(n[0]), time.Duration(long) * time.Millisecond, within(n[2]), within(n[3])})
		}
		p.reach[name] = p.outline(name)
	}
	const anInk, aStep, aFrame, aRow = 64, 32, 24, 16 // a row without its letters
	p.weight = len(p.inks) * anInk
	for _, steps := range p.clips {
		p.weight += len(steps) * aStep
	}
	for _, frame := range p.frames {
		p.weight += aFrame
		for _, row := range frame {
			p.weight += aRow + len(row)
		}
	}
	return p
}

// figure is the picture of a step. It stands on the last row of its pixels but
// one, which is the lower half of the first row of cells; what is below that,
// or beside the picture, is cut.
func (p *pictures) figure(st step) figure {
	var f figure
	frame := p.frames[st.picture]
	for y, letters := range frame[:min(len(frame), p.size)] {
		up := p.size - 2 - y - st.dy
		x := st.dx - 1
		for _, r := range letters {
			if x++; x >= p.size {
				break
			}
			c := p.inks[r]
			if c == "" || up < 0 || x < 0 {
				continue
			}
			for len(f) <= up/2 {
				f = append(f, make([]cell, p.size))
			}
			if up%2 == 0 {
				f[up/2][x].bottom = c
			} else {
				f[up/2][x].top = c
			}
		}
	}
	return f
}

func (p *pictures) outline(clip string) []span {
	var all []span
	seen := map[step]bool{}
	for _, st := range p.clips[clip] {
		if st.long = 0; seen[st] {
			continue
		}
		seen[st] = true
		for r, row := range p.figure(st) {
			if r == len(all) {
				all = append(all, span{p.size, 0})
			}
			for x, c := range row {
				if c != (cell{}) {
					all[r] = span{min(all[r].from, x), max(all[r].to, x+1)}
				}
			}
		}
	}
	return all
}

// inkOf is `#rrggbb` in the colours of this terminal. Of `#rrggbbaa` what covers
// less than half is see-through, and so is anything that is not a colour.
func inkOf(hex string, profile termenv.Profile) ink {
	if len(hex) != 7 && len(hex) != 9 || hex[0] != '#' {
		return ""
	}
	n, err := strconv.ParseUint(hex[1:], 16, 64)
	if err != nil {
		return ""
	}
	if len(hex) == 9 {
		if n&0xff < 0x80 {
			return ""
		}
		n >>= 8
	}
	r, g, b := int(n>>16), int(n>>8&0xff), int(n&0xff)
	if profile == termenv.TrueColor {
		return ink("2;" + strconv.Itoa(r) + ";" + strconv.Itoa(g) + ";" + strconv.Itoa(b))
	}
	return ink("5;" + strconv.Itoa(nearest(r, g, b)))
}

// nearest is the one of the 256 colours that looks most like this one. The first
// 16 of them are whatever the person has made of them, so they are left out. By
// how colours look: by their numbers a dark brown would come out as olive.
func nearest(r, g, b int) int {
	of := func(r, g, b int) colorful.Color {
		return colorful.Color{R: float64(r) / 255, G: float64(g) / 255, B: float64(b) / 255}
	}
	want, best, least := of(r, g, b), 0, math.Inf(1)
	for n := 16; n < 256; n++ {
		c := of(8+10*(n-232), 8+10*(n-232), 8+10*(n-232))
		if n < 232 {
			steps := [6]int{0, 95, 135, 175, 215, 255}
			c = of(steps[(n-16)/36], steps[(n-16)/6%6], steps[(n-16)%6])
		}
		if d := want.DistanceLab(c); d < least {
			best, least = n, d
		}
	}
	return best
}

// brush writes cells one after the other, with a colour only where it changes.
type brush struct {
	strings.Builder
	fg, bg ink
}

func (b *brush) colours(fg, bg ink) {
	var codes []string
	for _, c := range []struct {
		was      *ink
		is       ink
		set, off string
	}{{&b.fg, fg, "38;", "39"}, {&b.bg, bg, "48;", "49"}} {
		if *c.was == c.is {
			continue
		}
		if *c.was = c.is; c.is == "" {
			codes = append(codes, c.off)
		} else {
			codes = append(codes, c.set+string(c.is))
		}
	}
	if len(codes) > 0 {
		b.WriteString("\x1b[" + strings.Join(codes, ";") + "m")
	}
}

// cost is how much there is to write before a block in these colours.
func (b *brush) cost(fg, bg ink) (n int) {
	if fg != b.fg {
		n += len(fg)
	}
	if bg != b.bg {
		n += len(bg)
	}
	return n
}

func (b *brush) cell(c cell) {
	switch {
	case c.top == c.bottom && c.top != "" && c.top == b.fg && c.top != b.bg:
		b.WriteString("█")
	case c.top == c.bottom:
		b.colours(b.fg, c.top)
		b.WriteByte(' ')
	case c.top == "" || c.bottom != "" && b.cost(c.bottom, c.top) < b.cost(c.top, c.bottom):
		b.colours(c.bottom, c.top)
		b.WriteString("▄")
	default:
		b.colours(c.top, c.bottom)
		b.WriteString("▀")
	}
}

// done leaves the terminal in its own colours.
func (b *brush) done() string {
	if b.fg != "" || b.bg != "" {
		b.WriteString(seam)
	}
	return b.String()
}

func painted(cells []cell) string {
	var b brush
	for _, c := range cells {
		b.cell(c)
	}
	return b.done()
}

// seam is between the words of a line and the buddy's cells in it: a reset, in
// the short form that nothing else in the console writes.
const seam = "\x1b[m"

// line is a line of the screen with cells of the buddy in it from column x on.
func line(text string, x int, cells []cell) string {
	for len(cells) > 0 && cells[len(cells)-1] == (cell{}) {
		cells = cells[:len(cells)-1]
	}
	return inRow(pad(text, x)+seam, painted(cells))
}

// inRow puts cells of the buddy behind what comes before them. A terminal can be
// set to draw blocks two columns wide, whatever the locale says. What has some in
// it would go over the window's edge there, and move all that follows. So wrapping
// is off for as long as it is: then only the buddy comes out wrong, and the words
// stay as they are.
func inRow(before, its string) string {
	if !strings.ContainsAny(its, "▀▄█") {
		return before + its
	}
	return ansi.ResetAutoWrapMode + before + its + ansi.SetAutoWrapMode
}

// widest is a terminal that draws every sign as wide as it may be.
var widest = runewidth.Condition{EastAsianWidth: true}

// patch is what to write over a line, from its start on, so that it becomes
// another one: only those cells of the buddy that change, so that its moving
// costs little and touches nothing else. False: they are not two lines with the
// same words beside a buddy, and the new one is to be written whole.
func patch(was, is string) (string, bool) {
	cut := func(l string) (words, its string, ok bool) {
		for strings.HasPrefix(l, ansi.ResetAutoWrapMode) {
			l = l[len(ansi.ResetAutoWrapMode):]
		}
		return strings.Cut(strings.TrimSuffix(l, ansi.SetAutoWrapMode), seam)
	}
	words, old, a := cut(was)
	same, now, b := cut(is)
	if !a || !b || words != same {
		return "", false
	}
	before, a := cellsOf(old)
	after, b := cellsOf(now)
	if !a || !b {
		return "", false
	}
	x := lipgloss.Width(words)
	from := x // where they differ
	for i := 0; i < min(len(before), len(after)) && before[i] == after[i]; i++ {
		from++
	}
	if from < widest.StringWidth(strings.TrimRight(ansi.Strip(words), " ")) {
		// On such a terminal words can stand there. So they are written too.
		return inRow(words+seam+ansi.EraseLineRight, painted(after)), true
	}
	return inRow("", change(before, after, x)), true
}

// change is what to write so that a row of cells, which begins far columns from here, becomes another one.
func change(was, is []cell, far int) string {
	var out brush
	for i := range max(len(was), len(is)) {
		var x, y cell
		if i < len(was) {
			x = was[i]
		}
		if i < len(is) {
			y = is[i]
		}
		if x == y {
			far++
			continue
		}
		if far > 0 {
			out.WriteString("\x1b[" + strconv.Itoa(far) + "C")
		}
		far = 0
		out.cell(y)
	}
	return out.done()
}

// bytes is about how much the terminal gets when this figure, which begins at
// column x of a window so many rows high, takes the place of that one.
func (f figure) bytes(was figure, x, rows int) (n int) {
	row := func(f figure, r int) []cell {
		if r < len(f) {
			return f[r]
		}
		return nil
	}
	for r := range max(len(f), len(was)) {
		n += len(inRow("", change(row(was, r), row(f, r), x)))
	}
	if n > 0 {
		n += 2 * rows // from row to row, down to the last
	}
	return n
}

// cellsOf reads cells back from what painted made of them. False: it is something else.
func cellsOf(s string) (cells []cell, ok bool) {
	var fg, bg ink
	for s != "" {
		r, n := utf8.DecodeRuneInString(s)
		switch r {
		case ' ':
			cells = append(cells, cell{bg, bg})
		case '█':
			cells = append(cells, cell{fg, fg})
		case '▀':
			cells = append(cells, cell{fg, bg})
		case '▄':
			cells = append(cells, cell{bg, fg})
		case '\x1b':
			codes, rest, found := strings.Cut(s[1:], "m")
			if codes, ok = strings.CutPrefix(codes, "["); !found || !ok {
				return nil, false
			}
			if fg, bg, ok = inksOf(codes, fg, bg); !ok {
				return nil, false
			}
			s, n = rest, 0
		default:
			return nil, false
		}
		s = s[n:]
	}
	return cells, true
}

// inksOf is what the colours are after a sequence with these codes.
func inksOf(codes string, fg, bg ink) (ink, ink, bool) {
	if codes == "" {
		return "", "", true
	}
	for part := strings.Split(codes, ";"); len(part) > 0; {
		n := 1
		set := &fg
		if part[0] == "48" || part[0] == "49" {
			set = &bg
		}
		switch {
		case part[0] == "39" || part[0] == "49":
			*set = ""
		case part[0] != "38" && part[0] != "48":
			return "", "", false
		case len(part) > 4 && part[1] == "2":
			n = 5
			*set = ink(strings.Join(part[1:n], ";"))
		case len(part) > 2 && part[1] == "5":
			n = 3
			*set = ink(strings.Join(part[1:n], ";"))
		default:
			return "", "", false
		}
		part = part[n:]
	}
	return fg, bg, true
}
