package console

import (
	"encoding/json"
	"fmt"
	"strings"
	"testing"
	"unsafe"

	"github.com/muesli/termenv"
)

// altered is one of the sheets in testdata/buddy with something else in it.
func altered(t *testing.T, name string, change func(s *sheet)) string {
	t.Helper()
	var s sheet
	if err := json.Unmarshal([]byte(sheetBody(t, name)), &s); err != nil {
		t.Fatal(err)
	}
	change(&s)
	b, err := json.Marshal(s)
	if err != nil {
		t.Fatal(err)
	}
	return string(b)
}

// A sheet that is larger than any the server draws is none, and costs no more
// than reading so much of it.
func TestASheetThatIsTooLarge(t *testing.T) {
	colours(t, termenv.TrueColor)
	steps := func(n int) func(s *sheet) {
		return func(s *sheet) {
			now := s.Clips[clipNow]
			for len(now) < n {
				now = append(now, now[len(now)%4])
			}
			s.Clips[clipNow] = now[:n]
		}
	}
	inks := func(n int) func(s *sheet) {
		return func(s *sheet) {
			for i := 0; len(s.Palette) < n; i++ {
				s.Palette[string(rune(0x4e00+i))] = fmt.Sprintf("#%06x", i)
			}
		}
	}
	frames := func(n int) func(s *sheet) {
		return func(s *sheet) {
			for len(s.Frames) < n {
				s.Frames = append(s.Frames, s.Frames[0])
			}
		}
	}
	long := func(kb int) func(s *sheet) {
		return func(s *sheet) { s.Frames = append(s.Frames, []string{strings.Repeat(".", kb<<10)}) }
	}
	for _, c := range []struct {
		what   string
		change func(s *sheet)
		there  bool
	}{
		{"240 KB", long(225), true}, {"300 KB", long(300), false},
		{"600 steps", steps(600), true}, {"601 steps", steps(601), false},
		{"200 colours", inks(200), true}, {"201 colours", inks(201), false},
		{"100 pictures", frames(100), true}, {"401 pictures", func(s *sheet) {
			for i := range s.Frames {
				s.Frames[i] = s.Frames[i][:8] // so that it is no larger than others
			}
			frames(401)(s)
		}, false},
	} {
		core := newBuddyCore(t)
		core.sheets["buddy"] = altered(t, "stands", c.change)
		core.looks("stands", nil)
		m := opens(t, core.sock, 100, 30)
		if _, there := m.buddyPlace(); there != c.there {
			t.Errorf("a sheet with %s (%d KB) is shown: %v, want %v", c.what, len(core.sheets["buddy"])>>10, there, c.there)
		}
	}
}

// What it said is cut to what anybody reads before the console does anything with it.
func TestAVeryLongLine(t *testing.T) {
	colours(t, termenv.TrueColor)
	core := newBuddyCore(t)
	core.says(strings.Repeat("words and ü ", 200_000), 0)
	core.is("name", strings.Repeat("Pim", 200_000))
	m := opens(t, core.sock, 100, 30)
	lines := m.buddy.view.Lines
	if n := len([]rune(string(lines[len(lines)-1].Text))); n != 2000 {
		t.Errorf("%d letters of it are kept", n)
	}
	if got := plain(m.View()); !strings.Contains(got, "words and ü words and ü words") {
		t.Errorf("it does not say how it begins:\n%s", got)
	}
}

// The pictures of a long day are kept, but not without end, whatever it is that makes them large.
func TestWhatTheAlbumKeeps(t *testing.T) {
	colours(t, termenv.TrueColor)
	for what, change := range map[string]func(s *sheet){
		"rows": func(s *sheet) { s.Frames = append(s.Frames, []string{strings.Repeat(".", 220<<10)}) },
		"steps": func(s *sheet) {
			for _, clip := range []string{clipNow, clipEgg, clipPetted, clipWalk} {
				s.Clips[clip] = nil
				for i := range 600 {
					s.Clips[clip] = append(s.Clips[clip], []float64{float64(i % 5), 200})
				}
			}
		},
	} {
		core := newBuddyCore(t)
		m := opens(t, core.sock, 100, 30)
		large := altered(t, "stands", change)
		for i := range 64 {
			key := fmt.Sprint("large ", i)
			core.sheets["buddy"] = strings.Replace(large, `"key":"stands"`, `"key":"`+key+`"`, 1)
			core.looks(key, nil)
			goes(m, m.askBuddy())
			if got := m.buddy.shown.stands.key; got != key {
				t.Fatalf("%s is shown, want %s", got, key)
			}
		}
		n := 0
		for _, p := range m.buddy.album.held {
			for _, f := range p.frames {
				for _, row := range f {
					n += len(row) + int(unsafe.Sizeof(row))
				}
			}
			for _, c := range p.clips {
				n += len(c) * int(unsafe.Sizeof(c[0]))
			}
		}
		if n > 4<<20 {
			t.Errorf("large by its %s: %d KB are held", what, n>>10)
		} else if n < 2<<20 {
			t.Errorf("large by its %s: only %d KB are held, which says little", what, n>>10)
		}
	}
}
