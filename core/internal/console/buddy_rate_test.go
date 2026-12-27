package console

import (
	"fmt"
	"reflect"
	"strings"
	"testing"
	"time"

	"github.com/muesli/termenv"
)

// hurried is a buddy that has another picture every 45 ms.
func hurried(t *testing.T) string {
	return altered(t, "stands", func(s *sheet) {
		s.Key, s.Clips[clipNow] = "hurried", nil
		for i := range 2 * len(s.Frames) {
			s.Clips[clipNow] = append(s.Clips[clipNow], []float64{float64(i % len(s.Frames)), 45})
		}
	})
}

// bytesFrom are those that the terminal gets when one screen follows another.
func bytesFrom(was, is string) (n int) {
	a, b := strings.Split(was, "\n"), strings.Split(is, "\n")
	for y := range b {
		if a[y] == b[y] {
			continue
		}
		part, ok := patch(a[y], b[y])
		if !ok {
			part = b[y] + "\x1b[K"
		}
		n += len(part + "\r\n")
	}
	return n
}

// The line takes so much of its moving and no more: steps are left out then, and
// it stays in time all the same.
func TestItsMovingKeepsToTheLine(t *testing.T) {
	const seconds = 30
	for _, c := range []struct {
		env  string
		most int // bytes a second
	}{{"", 6 << 10}, {"SSH_CONNECTION", 2 << 10}, {"SSH_TTY", 2 << 10}} {
		clock := colours(t, termenv.TrueColor)
		if c.env != "" {
			t.Setenv(c.env, "there")
		}
		core := newBuddyCore(t)
		core.sheets["buddy"] = hurried(t)
		core.looks("hurried", nil)
		m := opens(t, core.sock, 100, 30)
		steps := len(m.buddy.shown.stands.clips[clipNow])
		bytes, pictures, screen, begun := 0, 0, m.View(), clock.at
		for clock.at.Sub(begun) < seconds*time.Second {
			clock.strikes(t, m)
			if n := bytesFrom(screen, m.View()); n > 0 {
				bytes, pictures, screen = bytes+n, pictures+1, m.View()
			}
			if at, want := m.buddy.at, int(clock.at.Sub(begun)/(45*time.Millisecond))%steps; at != want {
				t.Fatalf("%s: after %v it is at step %d of its clip, want %d", c.env, clock.at.Sub(begun), at, want)
			}
		}
		if bytes > seconds*c.most+4<<10 {
			t.Errorf("%s: a hurried buddy is %d bytes a second", c.env, bytes/seconds)
		} else if bytes < seconds*c.most*2/3 {
			t.Errorf("%s: only %d bytes a second, %d pictures: there was time for more", c.env, bytes/seconds, pictures)
		}
	}
}

// However much there is still to pay, a touch is answered at once; and on another
// screen it is there at once, but does not move on before the line has all of it.
func TestAKeyDoesNotWaitForTheLine(t *testing.T) {
	clock := colours(t, termenv.TrueColor)
	t.Setenv("SSH_CONNECTION", "there")
	core := newBuddyCore(t)
	core.sheets["buddy"] = hurried(t)
	core.looks("hurried", nil)
	m := opens(t, core.sock, 100, 30)
	clock.strikes(t, m)
	was := m.View()
	types(m, "p")
	hop := m.buddy.shown.stands.clips[clipPetted]
	if _, head, _ := strings.Cut(line("", 0, m.buddy.shown.stands.figure(hop[0])[9]), seam); m.View() == was || !strings.Contains(m.View(), head) {
		t.Error("it does not answer a touch")
	}
	for range 40 {
		clock.strikes(t, m)
	}
	types(m, "1")
	home := without(t, core, 100, 30, "1")
	if blocks(m.View()) <= blocks(home) {
		t.Error("it is not there on the other screen")
	}
	// Some of these bytes are the words beside it, which nobody pays for, and it may be half a second ahead.
	if n := bytesFrom(home, m.View()); clock.waits[len(clock.waits)-1] < time.Duration(n)*time.Second/(2<<10)/3 {
		t.Errorf("all of it is %d bytes there, and the next step comes after %v", n, clock.waits[len(clock.waits)-1])
	}
}

// Over SSH it stands still sooner. Whoever pressed the key is there as long as elsewhere.
func TestHowLongItMovesAfterAKey(t *testing.T) {
	for _, c := range []struct {
		env   string
		since time.Duration
		moves bool
	}{
		{"", 31 * time.Second, true}, {"", 119 * time.Second, true}, {"", 121 * time.Second, false},
		{"SSH_CONNECTION", 29 * time.Second, true}, {"SSH_CONNECTION", 31 * time.Second, false},
		{"SSH_TTY", 29 * time.Second, true}, {"SSH_TTY", 31 * time.Second, false},
	} {
		clock := colours(t, termenv.TrueColor)
		if c.env != "" {
			t.Setenv(c.env, "there")
		}
		core := newBuddyCore(t)
		m := opens(t, core.sock, 100, 30)
		m.keyAt = time.Now().Add(-c.since)
		waits := len(clock.waits)
		clock.strikes(t, m)
		if moves := len(clock.waits) > waits; moves != c.moves {
			t.Errorf("%s: %v after a key it moves: %v, want %v", c.env, c.since, moves, c.moves)
		}
		core.heard()
		goes(m, m.fetch())
		want := []string{"GET ?client=terminal"}
		if c.since > 2*time.Minute {
			want = []string{"GET "}
		}
		if got := core.heard(); !reflect.DeepEqual(got, want) {
			t.Errorf("%s: %v after a key it says %q, want %q", c.env, c.since, got, want)
		}
	}
}

// A sheet that is all large pictures and short steps, as none of the server's is: the next step is found without painting all that are left out.
func TestTheNextStepIsFoundQuickly(t *testing.T) {
	colours(t, termenv.TrueColor)
	t.Setenv("SSH_CONNECTION", "there")
	core := newBuddyCore(t)
	m := opens(t, core.sock, 200, 100)
	s := sheet{Key: "large", Size: 128, Palette: map[string]string{}, Frames: make([][]string, 2), Clips: map[string][][]float64{}}
	for i := range 200 {
		s.Palette[string(rune(0x4e00+i))] = fmt.Sprintf("#%06x", 0x101010+i*70001)
	}
	for i := range s.Frames {
		for y := range 128 {
			var row strings.Builder
			for x := range 128 {
				row.WriteRune(rune(0x4e00 + (x*7+y*13+i*50)%200))
			}
			s.Frames[i] = append(s.Frames[i], row.String())
		}
	}
	for i := range 600 {
		s.Clips[clipNow] = append(s.Clips[clipNow], []float64{float64(i % 2), 30})
	}
	p := newPictures(s, termenv.TrueColor)
	m.buddy.shown, m.buddy.at, m.buddy.ticks = pair{stands: p}, 0, false
	if _, ok := m.buddyPlace(); !ok {
		t.Fatal("there is no room for it")
	}
	one := testing.AllocsPerRun(3, func() { p.figure(step{picture: 1}) })
	all := testing.AllocsPerRun(3, func() {
		m.buddy.drawn, m.buddy.free, m.buddy.ticks = drawn{}, time.Time{}, false
		m.Update(nil)
	})
	if all > 3000*one {
		t.Errorf("the next step is found with as much work as painting %.0f of them", all/one)
	}
}

// Whoever goes back and forth between its screens has the whole picture written every time. That is paid too, but it does
// not add up: a moment after the last key it moves again.
func TestGoingBackAndForthDoesNotAddUp(t *testing.T) {
	for _, c := range []struct {
		env  string
		most time.Duration
	}{{"", 2 * time.Second}, {"SSH_CONNECTION", 4 * time.Second}} {
		clock := colours(t, termenv.TrueColor)
		if c.env != "" {
			t.Setenv(c.env, "there")
		}
		core := newBuddyCore(t)
		m := opens(t, core.sock, 100, 30, "1")
		for range 50 {
			types(m, "2", "1")
		}
		if _, ok := m.buddyPlace(); !ok {
			t.Fatal("it is not there")
		}
		if wait := clock.waits[len(clock.waits)-1]; wait > c.most {
			t.Errorf("%s: its next step comes after %v", c.env, wait)
		}
	}
}
