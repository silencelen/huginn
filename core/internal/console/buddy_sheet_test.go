package console

import (
	"encoding/json"
	"math/rand"
	"reflect"
	"strings"
	"testing"
	"time"

	"github.com/muesli/termenv"
)

const red, blue, white = ink("2;200;10;20"), ink("2;10;20;200"), ink("2;255;255;255")

// tiny is a sheet of four by four: a face on two feet, and the same looking down.
func tiny() sheet {
	return sheet{
		Key: "tiny", Size: 4, Palette: map[string]string{"r": "#c80a14", "b": "#0a14c8"},
		Frames: [][]string{{".rr.", "rbbr", ".r.r", "...."}, {"....", ".rr.", ".r.r", "...."}},
		Clips:  map[string][][]float64{"now": {{0, 500}, {1, 200, 0, -1}}, "petted": {{1, 90}}},
	}
}

// The feet are in the lower half of the lowest row, which is the first; the row of pixels under them is not painted.
func TestAPictureIsTwoPixelsToACell(t *testing.T) {
	p := newPictures(tiny(), termenv.TrueColor)
	got := p.figure(p.clips["now"][0])
	want := figure{
		{{red, ""}, {blue, red}, {blue, ""}, {red, red}},
		{{"", ""}, {"", red}, {"", red}, {"", ""}},
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("got  %q\nwant %q", got, want)
	}
	// A step that is one pixel higher.
	if got := p.figure(p.clips["now"][1]); !reflect.DeepEqual(got, figure{
		{{"", ""}, {red, ""}, {"", ""}, {red, ""}},
		{{"", ""}, {"", red}, {"", red}, {"", ""}},
	}) {
		t.Fatalf("moved up by one: %q", got)
	}
	if got, want := p.reach["now"], []span{{0, 4}, {1, 3}}; !reflect.DeepEqual(got, want) {
		t.Fatalf("it reaches %v, want %v", got, want)
	}
}

func TestStepsAreTakenAsTheyCome(t *testing.T) {
	p := newPictures(tiny(), termenv.TrueColor)
	if got, want := p.clips["now"], []step{{0, 500 * time.Millisecond, 0, 0}, {1, 200 * time.Millisecond, 0, -1}}; !reflect.DeepEqual(got, want) {
		t.Fatalf("got %v, want %v", got, want)
	}
}

// Whatever the server sends is data. What is wrong in a sheet is left out, and the rest of it is painted.
func TestASheetIsData(t *testing.T) {
	esc := "\x1b]0;x\x07"
	for name, change := range map[string]func(*sheet){
		"nothing":                 func(s *sheet) { *s = sheet{} },
		"no size":                 func(s *sheet) { s.Size = 0 },
		"a size below nothing":    func(s *sheet) { s.Size = -4 },
		"larger than its rows":    func(s *sheet) { s.Size = 9 },
		"smaller than its rows":   func(s *sheet) { s.Size = 2 },
		"a size out of all bound": func(s *sheet) { s.Size = 1 << 40 },
		"no pictures":             func(s *sheet) { s.Frames = nil },
		"an empty picture":        func(s *sheet) { s.Frames[0] = nil },
		"rows of any length":      func(s *sheet) { s.Frames[0] = []string{"", "rrrrrrrrrrrrrrrr", "r"} },
		"letters it does not have": func(s *sheet) {
			s.Frames[0] = []string{"xxxx", "\x1b[2J", "日本語字", "\xff\xfe\x00\x07"}
		},
		"a palette of anything": func(s *sheet) {
			s.Palette = map[string]string{"r": esc, "b": "#12\x1b[m", "": "#ffffff", "rr": "#ffffff", ".": "#fffff", "x": "red"}
		},
		"no palette":                  func(s *sheet) { s.Palette = nil },
		"no clips":                    func(s *sheet) { s.Clips = nil },
		"a picture that is not there": func(s *sheet) { s.Clips["now"] = [][]float64{{7, 100}, {-1, 100}, {1e300, 100}, {1, 100}} },
		"steps that say nothing":      func(s *sheet) { s.Clips["now"] = [][]float64{{}, {0}, nil} },
		"no time, or all of it":       func(s *sheet) { s.Clips["now"] = [][]float64{{0, -5}, {0, 0}, {1, 1e300}} },
		"moved out of sight": func(s *sheet) {
			s.Clips["now"] = [][]float64{{0, 100, 1e300, 0}, {0, 100, 0, -1e300}, {0, 100, -3, 1e9}}
		},
	} {
		for _, profile := range []termenv.Profile{termenv.TrueColor, termenv.ANSI256} {
			s := tiny()
			change(&s)
			p := newPictures(s, profile)
			if p == nil {
				continue
			}
			if got := len(p.reach["now"]); got > p.size {
				t.Errorf("%s: it is %d rows high", name, got)
			}
			for _, st := range p.clips["now"] {
				if st.long < 30*time.Millisecond || st.long > time.Minute {
					t.Errorf("%s: a step of %v", name, st.long)
				}
				for _, row := range p.figure(st) {
					g := written(t, 200, line("text", 10, row)) // fails on whatever is not a colour or a block
					if !strings.HasPrefix(g.shows()[0], "t{  }e{  }x{  }t{  }") {
						t.Errorf("%s: %q", name, g.shows()[0])
					}
				}
			}
		}
	}
	if p := newPictures(func() sheet { s := tiny(); s.Clips["now"][0][0] = 7; return s }(), termenv.TrueColor); len(p.clips["now"]) != 1 {
		t.Errorf("the step with a picture is left: %v", p.clips["now"])
	}
	if p := newPictures(func() sheet { s := tiny(); s.Size = 0; return s }(), termenv.TrueColor); p != nil {
		t.Errorf("a sheet without a size can be painted: %+v", p)
	}
}

// One that is not what a sheet is at all comes as an error or as nothing to paint.
func TestAnswersThatAreNoSheet(t *testing.T) {
	for _, body := range []string{`[]`, `"x"`, `{"size":"32"}`, `{"size":4,"frames":"x"}`, `{"size":4,"frames":[["rr"]],"clips":{"now":[["x",1]]}}`, `{"size":4,"frames":[[1,2]]}`, `{"palette":[1]}`} {
		var s sheet
		if err := json.Unmarshal([]byte(body), &s); err != nil {
			continue
		}
		if p := newPictures(s, termenv.TrueColor); p != nil && len(p.clips["now"]) > 0 {
			t.Errorf("%s can be painted: %+v", body, p)
		}
	}
}

func TestNeighboursOfOneColourShareItsCode(t *testing.T) {
	for _, c := range []struct {
		name  string
		cells []cell
		want  string
	}{
		{"nothing", []cell{{}, {}}, "  "},
		{"two halves", []cell{{red, blue}, {red, blue}, {red, blue}}, "\x1b[38;" + string(red) + ";48;" + string(blue) + "m▀▀▀\x1b[m"},
		{"the same the other way round", []cell{{red, blue}, {blue, red}}, "\x1b[38;" + string(red) + ";48;" + string(blue) + "m▀▄\x1b[m"},
		{"only the upper one", []cell{{red, ""}, {red, ""}}, "\x1b[38;" + string(red) + "m▀▀\x1b[m"},
		{"only the lower one", []cell{{"", red}, {"", red}}, "\x1b[38;" + string(red) + "m▄▄\x1b[m"},
		{"all of one colour", []cell{{red, red}, {red, red}}, "\x1b[48;" + string(red) + "m  \x1b[m"},
		{"its colour is at hand", []cell{{red, blue}, {red, red}, {blue, blue}}, "\x1b[38;" + string(red) + ";48;" + string(blue) + "m▀█ \x1b[m"},
		{"one of the two changes", []cell{{red, blue}, {white, blue}}, "\x1b[38;" + string(red) + ";48;" + string(blue) + "m▀\x1b[38;" + string(white) + "m▀\x1b[m"},
		{"and nothing again", []cell{{red, blue}, {}, {red, ""}}, "\x1b[38;" + string(red) + ";48;" + string(blue) + "m▀\x1b[49m ▀\x1b[m"},
	} {
		if got := painted(c.cells); got != c.want {
			t.Errorf("%s:\ngot  %q\nwant %q", c.name, got, c.want)
		}
	}
}

func TestIn256ColoursItIsTheNearestOfThem(t *testing.T) {
	for hex, want := range map[string]ink{
		"#ffffff": "5;231", "#000000": "5;16", "#5f87d7": "5;68", "#231d35": "5;234", "#ab7449": "5;137", "#9a70e4": "5;98",
	} {
		if got := inkOf(hex, termenv.ANSI256); got != want {
			t.Errorf("%s is %q, want %q", hex, got, want)
		}
	}
	for hex, want := range map[string]ink{"#ab7449": "2;171;116;73", "#ab7449ff": "2;171;116;73", "#ab744920": "", "#AB7449": "2;171;116;73", "ab7449": "", "#ab744": "", "#ab74 9": "", "#+b7449": ""} {
		if got := inkOf(hex, termenv.TrueColor); got != want {
			t.Errorf("%s is %q, want %q", hex, got, want)
		}
	}
}

func someCells(r *rand.Rand, n int) []cell {
	inks := []ink{"", "", red, blue, white, "5;17"}
	row := make([]cell, n)
	for i := range row {
		if i > 0 && r.Intn(3) > 0 {
			row[i] = row[i-1]
		} else {
			row[i] = cell{inks[r.Intn(len(inks))], inks[r.Intn(len(inks))]}
		}
	}
	return row
}

// What is written over a line makes the new one of it, is no longer than that, and touches nothing but the buddy.
func TestOnlyWhatIsNewInALineIsWritten(t *testing.T) {
	r := rand.New(rand.NewSource(7))
	text := "  \x1b[1;38;2;1;2;3m›\x1b[0m some words, 日本   "
	const at = 30
	for range 3000 {
		was, is := someCells(r, r.Intn(20)), someCells(r, r.Intn(20))
		if len(is) == len(was) && r.Intn(2) == 0 { // as from one step to the next: most of it stays
			copy(is, was)
			for range r.Intn(4) {
				if len(is) > 0 {
					is[r.Intn(len(is))] = someCells(r, 1)[0]
				}
			}
		}
		before, after := line(text, at, was), line(text, at, is)
		part, ok := patch(before, after)
		if !ok {
			t.Fatalf("not known again: %q to %q", before, after)
		}
		g := written(t, 60, before)
		if want := written(t, 60, before).shows(); len(want[0]) == 0 {
			t.Fatal("nothing was written")
		}
		g.x, g.touched = 0, map[[2]int]bool{}
		g.Write([]byte(part))
		if got, want := g.shows(), written(t, 60, after).shows(); !reflect.DeepEqual(got, want) {
			t.Fatalf("%q over %q\ngives %q\nwant  %q", part, before, got, want)
		}
		for c := range g.touched {
			i := c[1] - at
			if i < 0 {
				t.Fatalf("it touches column %d, where the words are: %q", c[1], part)
			}
			get := func(row []cell) cell {
				if i < len(row) {
					return row[i]
				}
				return cell{}
			}
			if get(was) == get(is) {
				t.Fatalf("it writes cell %d again, which is as it was: %q", i, part)
			}
		}
		if g.look != (pane{}) {
			t.Fatalf("it leaves a colour behind: %q", part)
		}
	}
}

func TestALineThatIsNotTheBuddysIsWrittenWhole(t *testing.T) {
	with := line("words", 8, []cell{{red, blue}})
	for _, c := range [][2]string{
		{"words", "words "},
		{"words", with},
		{with, "words"},
		{with, line("other", 8, []cell{{red, blue}})},
		{with, line("words", 9, []cell{{red, blue}})},
		{with, with + "\x1b[2J"},
		{with, with + "x"},
		{with, "words   \x1b[m\x1b[38;9;1m▀"},
		{with, "words   \x1b[m\x1b[38;2;1m▀"},
		{with, "words   \x1b[m\x1b[1m▀"},
	} {
		if part, ok := patch(c[0], c[1]); ok {
			t.Errorf("%q to %q is taken for the buddy's: %q", c[0], c[1], part)
		}
	}
}
