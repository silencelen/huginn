package console

import (
	"slices"
	"strings"

	"github.com/charmbracelet/lipgloss"
	"github.com/charmbracelet/x/ansi"
)

// Where the buddy goes. The console's screens are written without it, and it
// takes what they leave free at the right: no word is covered, and no line gets
// shorter or moves for it.

const (
	gap    = 2 // columns between words and the buddy
	margin = 2 // and between it and the edge of the window

	saidRows  = 3 // the most lines its words take
	saidLeast = 20
)

// saidWide are the lengths a line of its words can have: about as wide as it is, or wider where three such are not enough.
var saidWide = []int{30, 40}

// place is where the buddy is: a picture whose first column is column x, with its feet or its chin on row feet.
type place struct {
	p    *pictures
	clip string // what it does there all the time
	x    int
	feet int

	looks bool // over an edge
	other bool // goes back and forth with each new picture or place
}

// isHere: its picture is, and not only a guess at how large that is.
func (pl place) isHere() bool { return pl.p != nil && len(pl.p.frames) > 0 }

func (pl place) standing() standing { return standing{pl.p, pl.x, pl.feet} }

// outlined is a picture of this size with nothing in it, to find a place for one that is not here yet.
func outlined(wide, rows int) *pictures {
	return &pictures{size: wide, clips: map[string][]step{clipNow: {{}}}, reach: map[string][]span{clipNow: slices.Repeat([]span{{0, wide}}, rows)}}
}

// withFeet is outlined as p is, but with so many rows more at its feet, or fewer.
func (p *pictures) withFeet(more int) *pictures {
	reach := p.reach[clipNow]
	if len(reach) == 0 {
		reach = p.reach[clipEgg]
	}
	if more < 0 {
		reach = reach[min(-more, len(reach)-1):]
	} else {
		reach = slices.Concat(slices.Repeat(reach[:1], more), reach)
	}
	return &pictures{size: p.size, clips: map[string][]step{clipNow: {{}}}, reach: map[string][]span{clipNow: reach}}
}

// said is a line of its words, or its name.
type said struct {
	y, x int
	text string
}

// endsOf measures the screen: the column at which the words of each line end.
func endsOf(lines []string) []int {
	ends := make([]int, len(lines))
	for y, l := range lines {
		ends[y] = lipgloss.Width(strings.TrimRight(ansi.Strip(l), " "))
	}
	return ends
}

// placeOf finds the buddy a place on a screen whose lines end at these columns: all of it at the lower right, with its
// feet on row feet, or else looking over an edge, as low as that fits: the end of the screen, or a line whose words are
// under a third of its chin or more. False: there is no room for it.
func placeOf(ends []int, wide, feet int, stands, looks *pictures) (place, bool) {
	if stands == nil {
		return place{}, false
	}
	if pl, ok := stands.on(feet, ends, wide); ok {
		return pl, true
	}
	if looks == nil {
		return place{}, false
	}
	for y := feet; y > 0; y-- {
		if pl, ok := looks.on(y, ends, wide); ok {
			if chin := looks.reach[pl.clip][0]; y == feet || ends[y+1] > pl.x+chin.from+(chin.to-chin.from)/3 {
				pl.looks = true
				return pl, true
			}
		}
	}
	return place{}, false
}

// on is its place with its feet on this row. False: there are words in its way, or the window is too small.
func (p *pictures) on(feet int, ends []int, wide int) (place, bool) {
	clip := clipNow
	if len(p.clips[clip]) == 0 {
		clip = clipEgg
	}
	reach := p.reach[clip]
	if len(reach) == 0 {
		return place{}, false
	}
	pl := place{p: p, clip: clip, feet: feet}
	_, to := pl.sides()
	pl.x = wide - margin - to
	for r, s := range reach {
		if from, ok := room(ends, feet-r, feet-r); s.from < s.to && (!ok || from > pl.x+s.from) {
			return place{}, false
		}
	}
	return pl, true
}

// sides are the first column of its picture it ever fills there, and the one after its last.
func (pl place) sides() (from, to int) {
	from = pl.p.size
	for _, s := range pl.p.reach[pl.clip] {
		from, to = min(from, s.from), max(to, s.to)
	}
	return from, to
}

// room is where free columns begin on rows y up to, and with, last.
func room(ends []int, y, last int) (from int, ok bool) {
	from = margin
	for ; y <= last; y++ {
		if y < 1 {
			return 0, false
		}
		if ends[y] > 0 {
			from = max(from, ends[y]+gap)
		}
	}
	return from, true
}

// over are its words, in one to three short lines above its head: as few as there can be, and cut where there is not
// room for all of them.
func (pl place) over(text string, ends []int, wide int) []said {
	if text == "" {
		return nil
	}
	last := pl.feet - len(pl.p.reach[pl.clip])
	set := func(lines []string, from int) (all []said) {
		for i, l := range lines {
			lines[i] = strings.TrimSpace(l)
		}
		w := lipgloss.Width(strings.Join(lines, "\n"))
		left, right := pl.sides()
		x := max(from, min(pl.x+(left+right-w)/2, wide-margin-w))
		for i, l := range lines {
			all = append(all, said{last - len(lines) + 1 + i, x + (w-lipgloss.Width(l))/2, l})
		}
		return all
	}
	for _, w := range saidWide {
		for n := 1; n <= saidRows; n++ {
			from, ok := room(ends, last-n+1, last)
			if w = min(w, wide-margin-from); !ok || w < saidLeast {
				break
			}
			if lines := strings.Split(ansi.Wrap(text, w, ""), "\n"); len(lines) <= n {
				return set(lines, from)
			}
		}
	}
	for n := saidRows; n > 0; n-- {
		from, ok := room(ends, last-n+1, last)
		if w := min(saidWide[len(saidWide)-1], wide-margin-from); ok && w >= saidLeast {
			lines := strings.Split(ansi.Wrap(text, w-1, ""), "\n")
			lines = lines[:min(n, len(lines))]
			lines[len(lines)-1] = strings.TrimRight(lines[len(lines)-1], " .,") + "…"
			return set(lines, from)
		}
	}
	return nil
}

// paint puts a picture of the buddy at its place on the screen, and its words over it. Where a picture goes further than
// it does all the time, as when it hops, it is cut at whatever stands there.
func (pl place) paint(lines []string, f figure, words []said, style lipgloss.Style, wide int) []string {
	ends := endsOf(lines)
	lines = slices.Clone(lines)
	taken := map[int]bool{}
	for _, w := range words {
		lines[w.y] = pad(lines[w.y], w.x) + style.Render(w.text)
		taken[w.y] = true
	}
	rows := 0 // also those that only its hop gets to: a step writes nothing but cells then, and no line of words
	for _, spans := range pl.p.reach {
		rows = max(rows, len(spans))
	}
	for r := range rows {
		y := pl.feet - r
		from, ok := room(ends, y, y)
		if from = max(from, pl.x); !ok || taken[y] || from >= wide {
			continue
		}
		var row []cell
		if r < len(f) {
			row = f[r][min(from-pl.x, len(f[r])):min(wide-pl.x, len(f[r]))]
		}
		lines[y] = line(lines[y], from, row)
		if pl.other && strings.HasPrefix(lines[y], ansi.ResetAutoWrapMode) {
			// Said twice, it tells these lines from those before, and the screen is written anew (bubbletea's flush).
			lines[y] = ansi.ResetAutoWrapMode + lines[y]
		}
	}
	return lines
}
