package console

import (
	"math/rand"
	"reflect"
	"strings"
	"testing"

	"github.com/charmbracelet/lipgloss"
	"github.com/muesli/termenv"
)

// block is a picture of 32 by 32 with a block in it that stands on its ground, from column [from] on, and with [top] more
// of it, ten wide, in its middle.
func block(from, wide, tall, top int) *pictures {
	s := sheet{Key: "block", Size: 32, Palette: map[string]string{"r": "#c80a14"}, Clips: map[string][][]float64{clipNow: {{0, 100}}}}
	rows := make([]string, 32)
	for y := range rows {
		switch up := 30 - y; {
		case up >= 0 && up < tall:
			rows[y] = strings.Repeat(".", from) + strings.Repeat("r", wide)
		case up >= tall && up < tall+top:
			rows[y] = strings.Repeat(".", from+wide/2-5) + strings.Repeat("r", 10)
		}
	}
	s.Frames = [][]string{rows}
	return newPictures(s, termenv.TrueColor)
}

// wordsOn is a screen of [tall] rows whose words end at these columns; the others are empty.
func wordsOn(tall int, ends map[int]int) []int {
	all := make([]int, tall)
	for y, x := range ends {
		all[y] = x
	}
	return all
}

func TestItStandsAtTheLowerRight(t *testing.T) {
	all, peek := block(2, 28, 26, 0), block(2, 28, 14, 0)
	pl, ok := placeOf(wordsOn(30, map[int]int{0: 98, 11: 60, 28: 64}), 100, 27, all, peek)
	if !ok || pl.p != all || pl.feet != 27 || pl.x+30 != 98 {
		t.Fatalf("got %+v, %v; want all of it with its feet on row 27, two columns from the edge", pl, ok)
	}
}

func TestItTakesNoRoomFromTheWords(t *testing.T) {
	all, peek := block(2, 28, 26, 0), block(2, 28, 14, 0) // 13 rows, and 7
	for _, c := range []struct {
		name string
		ends map[int]int
		wide int
		want *pictures
		feet int
	}{
		{"words right up to it", map[int]int{0: 98, 20: 68}, 100, all, 27},
		{"one column more", map[int]int{0: 98, 20: 69, 18: 90}, 100, peek, 27},
		{"above it there is room for anything", map[int]int{0: 98, 14: 98}, 100, all, 27},
		{"a long line in the way of all of it", map[int]int{0: 98, 15: 98}, 100, peek, 27},
		{"it looks over that line", map[int]int{0: 98, 15: 98, 24: 98}, 100, peek, 23},
		{"and is as low as it can be", map[int]int{0: 98, 9: 98, 17: 98, 24: 98}, 100, peek, 16},
		{"between lines that leave no room", map[int]int{0: 98, 6: 98, 12: 98, 18: 98, 24: 98}, 100, nil, 0},
		{"never on the first line", map[int]int{0: 0, 7: 98, 14: 98, 21: 98, 26: 98}, 100, nil, 0},
		{"on a window that is too narrow", nil, 28, nil, 0},
	} {
		pl, ok := placeOf(wordsOn(30, c.ends), c.wide, 27, all, peek)
		if ok != (c.want != nil) || ok && (pl.p != c.want || pl.feet != c.feet) {
			t.Errorf("%s: got feet on %d, %v (all of it: %v)", c.name, pl.feet, ok, pl.p == all)
		}
	}
	if _, ok := placeOf(wordsOn(30, map[int]int{15: 98}), 100, 27, all, nil); ok {
		t.Error("one that cannot look over an edge is there without room")
	}
	if _, ok := placeOf(wordsOn(30, nil), 100, 27, nil, nil); ok {
		t.Error("nobody is there")
	}
}

// Where it is narrow, words may come nearer.
func TestItsOwnShapeCounts(t *testing.T) {
	all := block(2, 28, 10, 16) // five rows, and eight more of ten columns in its middle
	pl, ok := placeOf(wordsOn(30, map[int]int{16: 77, 23: 68}), 100, 27, all, nil)
	if !ok || pl.feet != 27 {
		t.Fatalf("words beside its head are in its way: %+v %v", pl, ok)
	}
	if _, ok := placeOf(wordsOn(30, map[int]int{16: 78}), 100, 27, all, nil); ok {
		t.Fatal("words touch its head")
	}
}

// Its chin is on something: on a line with words under it, or on the keys.
func TestItDoesNotHangInTheAir(t *testing.T) {
	peek := block(2, 28, 10, 6) // five rows, and three
	// Going down, its head would come beside a line that is too long for its body, and under its chin there is nothing.
	ends := map[int]int{0: 98, 12: 75, 13: 60, 26: 98}
	pl, ok := placeOf(wordsOn(30, ends), 100, 27, block(2, 28, 28, 0), peek)
	if !ok || pl.feet != 25 {
		t.Fatalf("got %+v %v", pl, ok)
	}
	ends = map[int]int{0: 98, 9: 75, 12: 90, 17: 90, 22: 90, 26: 90}
	if pl, ok = placeOf(wordsOn(30, ends), 100, 27, block(2, 28, 28, 0), peek); ok && ends[pl.feet+1] < 80 {
		t.Fatalf("its chin is on nothing: %+v", pl)
	}
	// Words under a third of it are enough. The home of a window of 80 by 24 has no longer line for it.
	for end, want := range map[int]bool{80: true, 79: false} {
		pl, ok := placeOf(wordsOn(30, map[int]int{0: 98, 25: end, 26: 98}), 100, 27, block(2, 28, 28, 0), peek)
		if ok != want || ok && pl.feet != 24 {
			t.Errorf("words up to column %d under it, which goes from 70 to 98: %+v, %v", end, pl, ok)
		}
	}
}

func TestWhatItSaysStandsOverIt(t *testing.T) {
	pl := place{p: block(2, 28, 26, 0), clip: clipNow, x: 68, feet: 27}
	show := func(text string, ends map[int]int) (rows []int, all []string) {
		for _, w := range pl.over(text, wordsOn(30, ends), 100) {
			if lipgloss.Width(w.text)+w.x > 98 {
				t.Errorf("%q goes past the edge", w.text)
			}
			if e := wordsOn(30, ends)[w.y]; e > 0 && w.x < e+gap {
				t.Errorf("%q is on the words of row %d", w.text, w.y)
			}
			rows, all = append(rows, w.y), append(all, w.text)
		}
		return rows, all
	}
	long := "I would like to paint our house by night, with the lanterns in the tree and the old one who sleeps up there."
	for _, c := range []struct {
		name, text string
		ends       map[int]int
		rows       []int
		want       []string
	}{
		{"a short one", "Two green runs.", nil, []int{14}, []string{"Two green runs."}},
		{"two lines", "Two green runs before noon. I counted.", nil, []int{13, 14}, []string{"Two green runs before noon. I", "counted."}},
		{"four of them are three wider ones", long, nil, []int{12, 13, 14}, []string{"I would like to paint our house by", "night, with the lanterns in the tree and", "the old one who sleeps up there."}},
		{"two that are to be two", "One.\nTwo.", nil, []int{13, 14}, []string{"One.", "Two."}},
		{"and there is room for one", "One.\nTwo.", map[int]int{13: 98}, []int{14}, []string{"One…"}},
		{"nothing said", "", nil, nil, nil},
		{"one row is free", "Two green runs before noon. I counted.", map[int]int{13: 98}, []int{14}, []string{"Two green runs before noon. I counted."}},
		{"and it is too long for that", long, map[int]int{13: 98}, []int{14}, []string{"I would like to paint our house by…"}},
		{"none is free", long, map[int]int{14: 80}, nil, nil},
		{"words end at its left", "Two green runs before noon. I counted.", map[int]int{13: 70, 14: 70}, []int{13, 14}, []string{"Two green runs before", "noon. I counted."}},
	} {
		rows, got := show(c.text, c.ends)
		if !reflect.DeepEqual(rows, c.rows) || !reflect.DeepEqual(got, c.want) {
			t.Errorf("%s: on rows %v\n%q\nwant %v\n%q", c.name, rows, got, c.rows, c.want)
		}
	}
	// In the middle over it, or as near to that as the edge lets it.
	if w := pl.over("Hello.", wordsOn(30, nil), 100)[0]; w.x != 70+(28-6)/2 {
		t.Errorf("a short word begins at %d", w.x)
	}
}

// Whatever words a screen has and whatever shape the buddy: each of them is where it was, no line is longer than the
// window, and there are as many as before.
func TestItCoversNoWord(t *testing.T) {
	r := rand.New(rand.NewSource(11))
	there, looks, spoke := 0, 0, 0
	for range 500 {
		wide, tall := 60+r.Intn(80), 18+r.Intn(20)
		lines := make([]string, tall)
		for y := range lines {
			n := 0
			switch r.Intn(5) {
			case 0:
			case 1:
				n = r.Intn(wide)
			default:
				n = r.Intn(wide / 2)
			}
			lines[y] = "\x1b[38;2;1;2;3m" + strings.Repeat("w", n) + "\x1b[0m" + strings.Repeat(" ", r.Intn(wide-n+1))
		}
		feet := tall - 3
		from, w, h := r.Intn(6), 12+r.Intn(18), 4+2*r.Intn(12)
		all, peek := block(from, w, h, 2*r.Intn(3)), block(from, w, max(4, h/2), 0)
		pl, ok := placeOf(endsOf(lines), wide, feet, all, peek)
		if !ok {
			continue
		}
		there++
		if pl.p == peek {
			looks++
		}
		says := pl.over(strings.Repeat("some words ", r.Intn(12)), endsOf(lines), wide)
		if len(says) > 0 {
			spoke++
		}
		// A picture that is wider and higher than what it stood there as, such as a hop.
		hop := block(0, 32, 31, 0)
		got := pl.paint(lines, hop.figure(hop.clips[clipNow][0]), says, lipgloss.NewStyle(), wide)
		if len(got) != tall {
			t.Fatalf("%d lines of %d", len(got), tall)
		}
		for y := range lines {
			if got[y] == lines[y] {
				continue
			}
			before, after := newGlass(t, wide, 1), newGlass(t, wide, 1)
			before.Write([]byte(lines[y]))
			after.Write([]byte(got[y])) // fails on what goes past the edge
			for x, c := range before.cells[0] {
				if c.text != " " && after.cells[0][x] != c {
					t.Fatalf("row %d, column %d was %v and is %v:\n%q\n%q", y, x, c, after.cells[0][x], lines[y], got[y])
				}
			}
		}
	}
	if there < 60 || looks < 12 || spoke < 25 {
		t.Fatalf("it was there %d times, looked over an edge %d times, spoke %d times: this says little", there, looks, spoke)
	}
}
